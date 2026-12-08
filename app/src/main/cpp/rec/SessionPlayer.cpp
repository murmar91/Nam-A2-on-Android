#include "SessionPlayer.h"

#include <algorithm>
#include <chrono>
#include <cmath>
#include <cstring>

#include "../dsp/DspCommon.h"

namespace rec {

namespace {
inline int64_t chunkOf(int64_t frame) { return frame >= 0 ? frame / SessionPlayer::kChunk : -1; }
std::vector<void*>& graveyard() { static std::vector<void*> g; return g; } // layout non rilasciati da un audio bloccato
} // namespace

SessionPlayer::SessionPlayer() {
    mReader = std::thread([this] { readerLoop(); });
}

SessionPlayer::~SessionPlayer() {
    {
        std::lock_guard<std::mutex> lock(mReaderMutex);
        mStopReader = true;
    }
    mWake.notify_all();
    if (mReader.joinable()) mReader.join();
    delete mLayout.exchange(nullptr);
}

std::string SessionPlayer::setLayout(const std::vector<TrackSpec>& specs, int sampleRate, bool audioRunning) {
    if (static_cast<int>(specs.size()) > kMaxTracks) return "troppe tracce";
    auto L = std::make_unique<Layout>();
    L->rate = sampleRate;
    int reamp = -1;
    for (size_t i = 0; i < specs.size(); ++i) {
        auto t = std::make_unique<Track>();
        t->spec = specs[i];
        std::string err;
        if (!t->reader.open(specs[i].path, err)) return err;
        if (t->reader.sampleRate() != sampleRate) return "frequenza diversa in " + specs[i].path;
        t->channels = std::min(2, t->reader.channels());
        if (t->reader.channels() > 2) return "più di due canali in " + specs[i].path;
        t->fileFrames = t->reader.frames();
        t->gain.store(specs[i].gain);
        t->mute.store(specs[i].mute);
        for (auto& s : t->slots) s.data.reset(new std::atomic<float>[static_cast<size_t>(kChunk) * t->channels]);
        t->scratch.assign(static_cast<size_t>(kSubBlock) * t->channels, 0.0f);
        t->readBuf.assign(static_cast<size_t>(kChunk) * t->channels, 0.0f);
        L->length = std::max(L->length, specs[i].start - specs[i].latency + t->fileFrames);
        if (specs[i].reamp && reamp < 0) reamp = static_cast<int>(i);
        L->tracks.push_back(std::move(t));
    }
    mPubLength.store(L->length);
    mPubTracks.store(static_cast<int>(L->tracks.size()));
    mReamp.store(reamp);
    replace(L.release(), audioRunning);
    mWake.notify_all();
    return {};
}

void SessionPlayer::clear(bool audioRunning) {
    mPlayCmd.store(false);
    mReamp.store(-1);
    replace(nullptr, audioRunning);
    mPubLength.store(0);
    mPubTracks.store(0);
}

void SessionPlayer::replace(Layout* next, bool audioRunning) {
    Layout* old;
    {
        std::lock_guard<std::mutex> lock(mReaderMutex);
        old = mLayout.exchange(next, std::memory_order_seq_cst);
    }
    if (!old) return;
    if (audioRunning) {
        for (int i = 0; i < 1000 && mHold.load(std::memory_order_seq_cst) == old; ++i)
            std::this_thread::sleep_for(std::chrono::milliseconds(1));
        if (mHold.load(std::memory_order_seq_cst) == old) { graveyard().push_back(old); return; } // mai liberare sotto i piedi
    }
    delete old;
}

void SessionPlayer::setPlaying(bool play) noexcept {
    mPlayCmd.store(play, std::memory_order_relaxed);
    mWake.notify_all();
}

void SessionPlayer::seek(int64_t frame) noexcept {
    mSeekCmd.store(std::max<int64_t>(0, frame), std::memory_order_release);
    mWake.notify_all();
}

void SessionPlayer::setTrackGain(int i, float g) noexcept {
    std::lock_guard<std::mutex> lock(mReaderMutex); // il layout non cambia mentre lo tocchiamo
    if (Layout* L = mLayout.load()) if (i >= 0 && i < static_cast<int>(L->tracks.size())) L->tracks[i]->gain.store(g);
}

void SessionPlayer::setTrackMute(int i, bool m) noexcept {
    std::lock_guard<std::mutex> lock(mReaderMutex);
    if (Layout* L = mLayout.load()) if (i >= 0 && i < static_cast<int>(L->tracks.size())) L->tracks[i]->mute.store(m);
}

void SessionPlayer::getState(double* out, int n) const noexcept {
    double s[kNumSessionState] = {};
    s[kSsPosition] = static_cast<double>(mPubPos.load(std::memory_order_relaxed));
    s[kSsLength] = static_cast<double>(mPubLength.load(std::memory_order_relaxed));
    s[kSsPlaying] = mPlayCmd.load(std::memory_order_relaxed) ? 1.0 : 0.0;
    s[kSsBuffering] = mPubBuffering.load(std::memory_order_relaxed) ? 1.0 : 0.0;
    s[kSsUnderruns] = static_cast<double>(mUnderruns.load(std::memory_order_relaxed));
    s[kSsTracks] = static_cast<double>(mPubTracks.load(std::memory_order_relaxed));
    s[kSsRateMismatch] = mPubMismatch.load(std::memory_order_relaxed) ? 1.0 : 0.0;
    for (int i = 0; i < std::min(n, static_cast<int>(kNumSessionState)); ++i) out[i] = s[i];
}

// ------------------------------------------------------------------------------------------- lettura da disco

void SessionPlayer::readerLoop() {
    std::unique_lock<std::mutex> lock(mReaderMutex);
    while (!mStopReader) {
        if (Layout* L = mLayout.load()) {
            const int64_t seek = mSeekCmd.load(std::memory_order_acquire);
            const int64_t head = seek >= 0 ? seek : mPubPos.load(std::memory_order_relaxed);
            // un pezzo alla volta, rilasciando il lock fra uno e l'altro: mute/volume/layout restano reattivi
            if (fillOnce(*L, head)) { lock.unlock(); lock.lock(); continue; }
        }
        mWake.wait_for(lock, std::chrono::milliseconds(10));
    }
}

/// Carica il pezzo mancante più vicino alla testina (tutte le tracce, in ordine di distanza). true se ne ha caricato uno.
bool SessionPlayer::fillOnce(Layout& L, int64_t head) {
    const int64_t c0 = chunkOf(std::max<int64_t>(0, head));
    const int window = kSlots - 2; // due posti sempre liberi per la sostituzione
    for (int k = 0; k < window; ++k) {
        const int64_t c = c0 + k;
        for (auto& tp : L.tracks) {
            Track& t = *tp;
            bool present = false;
            for (auto& s : t.slots) if (s.chunk.load(std::memory_order_relaxed) == c) { present = true; break; }
            if (present) continue;
            Slot* victim = nullptr;
            for (auto& s : t.slots) {
                const int64_t sc = s.chunk.load(std::memory_order_relaxed);
                if (sc < c0 || sc >= c0 + window) { victim = &s; break; }
            }
            if (!victim) continue;
            const int64_t filePos = c * kChunk - t.spec.start + t.spec.latency;
            t.reader.read(filePos, kChunk, t.readBuf.data());
            // seqlock: chi legge confronta l'indice prima e dopo la copia
            victim->chunk.store(-1, std::memory_order_relaxed);
            std::atomic_thread_fence(std::memory_order_release);
            const size_t m = static_cast<size_t>(kChunk) * t.channels;
            for (size_t i = 0; i < m; ++i) victim->data[i].store(t.readBuf[i], std::memory_order_relaxed);
            victim->chunk.store(c, std::memory_order_release);
            return true;
        }
    }
    return false;
}

// ------------------------------------------------------------------------------------------- thread audio

SessionPlayer::Layout* SessionPlayer::acquire() noexcept {
    Layout* p = mLayout.load(std::memory_order_seq_cst);
    while (true) {
        mHold.store(p, std::memory_order_seq_cst);
        Layout* q = mLayout.load(std::memory_order_seq_cst);
        if (q == p) return p;
        p = q;
    }
}

bool SessionPlayer::fetch(Track& t, int64_t pos, int n) noexcept {
    const int ch = t.channels;
    int done = 0;
    while (done < n) {
        const int64_t f = pos + done;
        const int64_t c = chunkOf(f);
        const int off = static_cast<int>(f - c * kChunk);
        const int m = std::min(n - done, kChunk - off);
        Slot* s = nullptr;
        for (auto& sl : t.slots) if (sl.chunk.load(std::memory_order_acquire) == c) { s = &sl; break; }
        if (!s) return false;
        float* dst = t.scratch.data() + static_cast<size_t>(done) * ch;
        const std::atomic<float>* src = s->data.get() + static_cast<size_t>(off) * ch;
        for (int i = 0; i < m * ch; ++i) dst[i] = src[i].load(std::memory_order_relaxed);
        std::atomic_thread_fence(std::memory_order_acquire);
        if (s->chunk.load(std::memory_order_relaxed) != c) return false; // sovrascritto durante la copia
        done += m;
    }
    return true;
}

bool SessionPlayer::ready(Layout& L, int64_t pos, int n) noexcept {
    const int reamp = mReamp.load(std::memory_order_relaxed);
    const int64_t a = chunkOf(pos), b = chunkOf(pos + n - 1);
    for (size_t i = 0; i < L.tracks.size(); ++i) {
        Track& t = *L.tracks[i];
        if (t.mute.load(std::memory_order_relaxed) && static_cast<int>(i) != reamp) continue;
        for (int64_t c = a; c <= b; ++c) {
            bool ok = false;
            for (auto& s : t.slots) if (s.chunk.load(std::memory_order_acquire) == c) { ok = true; break; }
            if (!ok) return false;
        }
    }
    return true;
}

bool SessionPlayer::process(float* L, float* R, float* di, bool& hasDi, int64_t& blockStart, int n) noexcept {
    hasDi = false;
    std::memset(L, 0, sizeof(float) * n);
    std::memset(R, 0, sizeof(float) * n);
    Layout* lay = acquire();
    struct Release { std::atomic<Layout*>& h; ~Release() { h.store(nullptr, std::memory_order_release); } } rel{mHold};

    blockStart = mPos;
    const int64_t s = mSeekCmd.exchange(-1, std::memory_order_acq_rel);
    if (s >= 0) mPendingSeek = s;
    auto publish = [&](bool buffering) {
        mPubPos.store(mPendingSeek >= 0 ? mPendingSeek : mPos, std::memory_order_relaxed);
        mPubBuffering.store(buffering, std::memory_order_relaxed);
    };
    if (!lay) { mGain = 0.0f; if (mPendingSeek >= 0) { mPos = mPendingSeek; mPendingSeek = -1; } publish(false); return false; }
    const bool mismatch = std::fabs(mEngineRate.load(std::memory_order_relaxed) - lay->rate) > 1.0;
    mPubMismatch.store(mismatch, std::memory_order_relaxed);
    if (mismatch) { mGain = 0.0f; publish(false); return false; }

    const bool play = mPlayCmd.load(std::memory_order_relaxed);
    if (mGain <= 0.0f && mPendingSeek >= 0) { mPos = mPendingSeek; mPendingSeek = -1; }
    blockStart = mPos;
    const float target = (play && mPendingSeek < 0) ? 1.0f : 0.0f;
    if (mGain <= 0.0f && target <= 0.0f) { mAdvancing = false; publish(false); return false; }

    if (!ready(*lay, mPos, n)) {
        if (mAdvancing) mUnderruns.fetch_add(1, std::memory_order_relaxed);
        mGain = 0.0f; // si riparte con una breve dissolvenza
        mAdvancing = false;
        publish(play);
        return false;
    }

    const int reamp = mReamp.load(std::memory_order_relaxed);
    if (reamp >= 0 && di) std::memset(di, 0, sizeof(float) * n);
    const float step = 1.0f / (0.005f * static_cast<float>(lay->rate)); // dissolvenze di 5 ms
    float ramp[kSubBlock];
    for (int off = 0; off < n; off += kSubBlock) {
        const int m = std::min(kSubBlock, n - off);
        float g = mGain;
        for (int i = 0; i < m; ++i) {
            g = target > g ? std::min(target, g + step) : std::max(target, g - step);
            ramp[i] = g;
        }
        mGain = g;
        for (size_t k = 0; k < lay->tracks.size(); ++k) {
            Track& t = *lay->tracks[k];
            const bool isReamp = static_cast<int>(k) == reamp;
            const bool muted = t.mute.load(std::memory_order_relaxed);
            if (muted && !isReamp) continue;
            if (isReamp) hasDi = true;
            if (muted) continue; // DI silenziata: alla catena va silenzio
            if (!fetch(t, mPos + off, m)) { mUnderruns.fetch_add(1, std::memory_order_relaxed); continue; }
            const float gain = t.gain.load(std::memory_order_relaxed);
            const float* x = t.scratch.data();
            if (isReamp) {
                if (!di) continue;
                if (t.channels == 1) for (int i = 0; i < m; ++i) di[off + i] = x[i] * ramp[i];
                else for (int i = 0; i < m; ++i) di[off + i] = 0.5f * (x[2 * i] + x[2 * i + 1]) * ramp[i];
            } else if (t.channels == 1) {
                for (int i = 0; i < m; ++i) { const float v = x[i] * gain * ramp[i]; L[off + i] += v; R[off + i] += v; }
            } else {
                for (int i = 0; i < m; ++i) { L[off + i] += x[2 * i] * gain * ramp[i]; R[off + i] += x[2 * i + 1] * gain * ramp[i]; }
            }
        }
    }
    mPos += n;
    mAdvancing = true;
    if (!mExtend.load(std::memory_order_relaxed) && mPos >= lay->length && play) {
        mPlayCmd.store(false, std::memory_order_relaxed); // fine della sessione
    }
    publish(false);
    return true;
}

} // namespace rec

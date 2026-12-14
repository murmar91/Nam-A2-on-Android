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

int64_t SessionPlayer::xfadeFrames(int64_t a, int64_t b, int rate) noexcept {
    return std::max<int64_t>(0, std::min<int64_t>({static_cast<int64_t>(kXfadeSeconds * rate), a, (b - a) / 2}));
}

std::string SessionPlayer::setLayout(const std::vector<TrackSpec>& specs, int sampleRate, bool audioRunning) {
    if (static_cast<int>(specs.size()) > kMaxTracks) return "troppe tracce";
    auto L = std::make_unique<Layout>();
    L->rate = sampleRate;
    // tracce in uso: quelle con lo stesso file, inizio e latenza restano, con i pezzi già caricati (nessuna pausa)
    std::vector<std::shared_ptr<Track>> old;
    if (Layout* cur = mLayout.load(std::memory_order_acquire)) if (cur->rate == sampleRate) old = cur->tracks;
    // a sessione in corso una traccia nuova non deve fermare la testina mentre si carica
    const bool live = audioRunning && mPlayCmd.load(std::memory_order_relaxed);
    int reamp = -1;
    for (size_t i = 0; i < specs.size(); ++i) {
        const TrackSpec& sp = specs[i];
        std::shared_ptr<Track> t;
        for (auto& o : old) {
            if (o && o->spec.path == sp.path && o->spec.start == sp.start && o->spec.latency == sp.latency) {
                t = o;
                o.reset();
                break;
            }
        }
        if (!t) {
            t = std::make_shared<Track>();
            t->spec = sp;
            std::string err;
            if (!t->reader.open(sp.path, err)) return err;
            if (t->reader.sampleRate() != sampleRate) return "frequenza diversa in " + sp.path;
            if (t->reader.channels() > 2) return "più di due canali in " + sp.path;
            t->channels = std::min(2, t->reader.channels());
            t->fileFrames.store(t->reader.frames());
            for (auto& s : t->slots) s.data.reset(new std::atomic<float>[static_cast<size_t>(kChunk) * t->channels]);
            t->scratch.assign(static_cast<size_t>(kSubBlock) * t->channels, 0.0f);
            t->scratch2.assign(static_cast<size_t>(kSubBlock) * t->channels, 0.0f);
            t->readBuf.assign(static_cast<size_t>(kChunk) * t->channels, 0.0f);
            t->optional.store(live || sp.growing);
        } else if (sp.growing) {
            t->optional.store(true);
        }
        if (sp.growing) t->grew.store(true);
        t->gain.store(sp.gain);
        t->mute.store(sp.mute);
        t->growing.store(sp.growing);
        t->expect.store(sp.expectFrames);
        t->activeFrom.store(sp.activeFrom);
        t->fileFrom.store(std::max<int64_t>(0, sp.fileFrom));
        t->fileTo.store(sp.fileTo);
        const int64_t frames = std::min(std::max(t->fileFrames.load(), sp.expectFrames), sp.fileTo);
        L->length = std::max(L->length, sp.start - sp.latency + frames);
        if (sp.reamp && reamp < 0) reamp = static_cast<int>(i);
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

void SessionPlayer::setLoop(int64_t a, int64_t b, bool on) noexcept {
    // niente notify: si può chiamare anche dal thread audio (il lettore guarda il loop a ogni giro, ogni 10 ms al massimo)
    mLoopA.store(a, std::memory_order_relaxed);
    mLoopB.store(b, std::memory_order_relaxed);
    mLoopOn.store(on && a >= 0 && b - a >= kMinLoop, std::memory_order_relaxed);
    mLoopVersion.fetch_add(1, std::memory_order_release);
}

void SessionPlayer::startLoopFrom(int64_t pos, int64_t a, int64_t b) noexcept {
    setLoop(a, b, true);
    mSeekCmd.store(std::max<int64_t>(0, pos), std::memory_order_release);
    mPlayCmd.store(true, std::memory_order_relaxed);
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
    s[kSsLoops] = static_cast<double>(mPubLoops.load(std::memory_order_relaxed));
    s[kSsClock] = static_cast<double>(mPubClock.load(std::memory_order_relaxed));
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

/// Pezzi che servono, in ordine di distanza dalla testina: dritti, oppure fino a B e poi da A (con ciò che lo precede, per
/// la dissolvenza) se il loop è acceso e la testina ci arriverà.
int SessionPlayer::neededChunks(int64_t head, int rate, int64_t* out, int max) const noexcept {
    head = std::max<int64_t>(0, head);
    const int64_t a = mLoopA.load(std::memory_order_relaxed);
    const int64_t b = mLoopB.load(std::memory_order_relaxed);
    const bool loop = mLoopOn.load(std::memory_order_relaxed) && a >= 0 && b - a >= kMinLoop && head < b;
    int k = 0;
    int64_t c = chunkOf(head);
    if (!loop) {
        while (k < max) out[k++] = c++;
        return k;
    }
    const int64_t last = chunkOf(b - 1);
    while (k < max && c <= last) out[k++] = c++;
    for (int64_t ca = chunkOf(a - xfadeFrames(a, b, rate)); k < max && ca <= last; ++ca) {
        bool dup = false;
        for (int j = 0; j < k && !dup; ++j) dup = out[j] == ca;
        if (!dup) out[k++] = ca;
    }
    return k;
}

/// Il pezzo c si può caricare? Sempre, tranne in un file che cresce: lì solo se è già scritto per intero.
bool SessionPlayer::loadable(Track& t, int64_t c) {
    const int64_t begin = std::max(c * kChunk - t.spec.start + t.spec.latency, t.fileFrom.load(std::memory_order_relaxed));
    const int64_t end = std::min((c + 1) * kChunk - t.spec.start + t.spec.latency, t.fileTo.load(std::memory_order_relaxed));
    if (end <= 0 || end <= begin) return true; // niente del tratto del file in questo pezzo: silenzio
    int64_t have = t.fileFrames.load(std::memory_order_relaxed);
    if (end > have && t.grew.load(std::memory_order_relaxed)) {
        have = t.reader.refreshFrames();
        t.fileFrames.store(have, std::memory_order_relaxed);
    }
    if (!t.growing.load(std::memory_order_relaxed)) return true; // file finito: oltre la fine c'è silenzio
    if (end <= have) return true;
    const int64_t expect = t.expect.load(std::memory_order_relaxed);
    return expect > 0 && have >= expect;
}

bool SessionPlayer::hasChunk(const Track& t, int64_t c) const noexcept {
    if (c < 0) return true; // prima dell'inizio della sessione: silenzio
    for (const auto& s : t.slots) if (s.chunk.load(std::memory_order_acquire) == c) return true;
    return false;
}

/// Carica il pezzo mancante più vicino alla testina (tutte le tracce, in ordine di distanza). true se ne ha caricato uno.
bool SessionPlayer::fillOnce(Layout& L, int64_t head) {
    int64_t need[kSlots];
    const int window = kSlots - 2; // due posti sempre liberi per la sostituzione
    const int nn = neededChunks(head, L.rate, need, window);
    auto needed = [&](int64_t c) {
        for (int k = 0; k < nn; ++k) if (need[k] == c) return true;
        return false;
    };
    for (int k = 0; k < nn; ++k) {
        const int64_t c = need[k];
        for (auto& tp : L.tracks) {
            Track& t = *tp;
            if (hasChunk(t, c) || !loadable(t, c)) continue;
            Slot* victim = nullptr;
            for (auto& s : t.slots) {
                const int64_t sc = s.chunk.load(std::memory_order_relaxed);
                if (sc < 0 || !needed(sc)) { victim = &s; break; }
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
    // una traccia arrivata a sessione in corso diventa necessaria (ferma la testina se manca) quando ha tutto quello che serve
    for (auto& tp : L.tracks) {
        Track& t = *tp;
        if (!t.optional.load(std::memory_order_relaxed) || t.growing.load(std::memory_order_relaxed)) continue;
        bool all = true;
        for (int k = 0; k < nn && all; ++k) all = hasChunk(t, need[k]);
        if (all) t.optional.store(false, std::memory_order_relaxed);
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

bool SessionPlayer::fetch(Track& t, int64_t pos, int n, float* dst, bool lenient) noexcept {
    const int ch = t.channels;
    int done = 0;
    bool any = false;
    while (done < n) {
        const int64_t f = pos + done;
        if (f < 0) { // prima dell'inizio della sessione
            const int m = static_cast<int>(std::min<int64_t>(n - done, -f));
            std::memset(dst + static_cast<size_t>(done) * ch, 0, sizeof(float) * static_cast<size_t>(m) * ch);
            done += m;
            continue;
        }
        const int64_t c = chunkOf(f);
        const int off = static_cast<int>(f - c * kChunk);
        const int m = std::min(n - done, kChunk - off);
        Slot* s = nullptr;
        for (auto& sl : t.slots) if (sl.chunk.load(std::memory_order_acquire) == c) { s = &sl; break; }
        float* d = dst + static_cast<size_t>(done) * ch;
        bool ok = false;
        if (s) {
            const std::atomic<float>* src = s->data.get() + static_cast<size_t>(off) * ch;
            for (int i = 0; i < m * ch; ++i) d[i] = src[i].load(std::memory_order_relaxed);
            std::atomic_thread_fence(std::memory_order_acquire);
            ok = s->chunk.load(std::memory_order_relaxed) == c; // altrimenti sovrascritto durante la copia
        }
        if (!ok) {
            if (!lenient) return false;
            std::memset(d, 0, sizeof(float) * static_cast<size_t>(m) * ch);
        }
        any = any || ok;
        done += m;
    }
    return !lenient || any;
}

void SessionPlayer::clip(const Track& t, int64_t pos, int m, float* x) noexcept {
    const int64_t from = t.fileFrom.load(std::memory_order_relaxed);
    const int64_t to = t.fileTo.load(std::memory_order_relaxed);
    if (from <= 0 && to == std::numeric_limits<int64_t>::max()) return;
    const int64_t f0 = pos - t.spec.start + t.spec.latency; // frame del file del primo campione
    const int ch = t.channels;
    const int a = static_cast<int>(std::clamp<int64_t>(from - f0, 0, m));
    const int b = static_cast<int>(std::clamp<int64_t>(to == std::numeric_limits<int64_t>::max() ? m : to - f0, 0, m));
    if (a > 0) std::memset(x, 0, sizeof(float) * static_cast<size_t>(a) * ch);
    if (b < m) std::memset(x + static_cast<size_t>(b) * ch, 0, sizeof(float) * static_cast<size_t>(m - b) * ch);
}

/// La traccia ha suono per tutta la zona che precede A (altrimenti nella dissolvenza sfumerebbe verso il silenzio:
/// meglio un taglio netto, come quando A è all'inizio).
bool SessionPlayer::crossfades(const Track& t) const noexcept {
    return mX > 0 && (mA - mX) - t.spec.start + t.spec.latency >= t.fileFrom.load(std::memory_order_relaxed);
}

bool SessionPlayer::ready(Layout& L, const Run* runs, int nr, int64_t clock) noexcept {
    const int reamp = mReamp.load(std::memory_order_relaxed);
    const int64_t len = mB - mA;
    for (size_t i = 0; i < L.tracks.size(); ++i) {
        Track& t = *L.tracks[i];
        if (t.optional.load(std::memory_order_relaxed)) continue;
        if (t.mute.load(std::memory_order_relaxed) && static_cast<int>(i) != reamp) continue;
        const int64_t af = t.activeFrom.load(std::memory_order_relaxed);
        for (int r = 0; r < nr; ++r) {
            const Run& u = runs[r];
            if (af > clock + u.off + u.m - 1) continue; // non suona ancora
            for (int64_t c = chunkOf(u.pos); c <= chunkOf(u.pos + u.m - 1); ++c) if (!hasChunk(t, c)) return false;
            if (u.xf && crossfades(t))
                for (int64_t c = chunkOf(u.pos - len); c <= chunkOf(u.pos - len + u.m - 1); ++c) if (!hasChunk(t, c)) return false;
        }
    }
    return true;
}

void SessionPlayer::applyLoop(int rate) noexcept {
    const uint32_t v = mLoopVersion.load(std::memory_order_acquire);
    if (v == mSeenLoop) return;
    mSeenLoop = v;
    mA = mLoopA.load(std::memory_order_relaxed);
    mB = mLoopB.load(std::memory_order_relaxed);
    mLoop = mLoopOn.load(std::memory_order_relaxed) && mA >= 0 && mB - mA >= kMinLoop;
    mX = mLoop ? xfadeFrames(mA, mB, rate) : 0;
}

/// Divide il blocco in tratti continui: con il loop acceso, prima di B la dissolvenza, a B il salto ad A.
int SessionPlayer::planRuns(int64_t pos, int n, Run* runs, int& markAt, int& wraps, int64_t& endPos) const noexcept {
    int nr = 0, off = 0;
    markAt = -1;
    wraps = 0;
    while (off < n) {
        Run r;
        r.off = off;
        r.pos = pos;
        const bool inLoop = mLoop && pos < mB;
        if (inLoop && nr < kMaxRuns - 1) {
            const int64_t zone = mB - mX;
            if (pos < zone) {
                r.m = static_cast<int>(std::min<int64_t>(n - off, zone - pos));
            } else {
                r.m = static_cast<int>(std::min<int64_t>(n - off, mB - pos));
                r.xf = mX > 0;
            }
        } else {
            r.m = n - off; // dritto fino alla fine del blocco (anche nel caso assurdo di troppi giri in un blocco)
        }
        if (markAt < 0 && mLoop && mA >= pos && mA < pos + r.m) markAt = off + static_cast<int>(mA - pos);
        runs[nr++] = r;
        pos += r.m;
        off += r.m;
        if (inLoop && pos == mB) {
            pos = mA;
            ++wraps;
        }
    }
    endPos = pos;
    return nr;
}

bool SessionPlayer::process(float* L, float* R, float* di, bool& hasDi, BlockInfo& info, int n) noexcept {
    hasDi = false;
    std::memset(L, 0, sizeof(float) * n);
    std::memset(R, 0, sizeof(float) * n);
    Layout* lay = acquire();
    struct Release { std::atomic<Layout*>& h; ~Release() { h.store(nullptr, std::memory_order_release); } } rel{mHold};

    info = BlockInfo{};
    const int64_t s = mSeekCmd.exchange(-1, std::memory_order_acq_rel);
    if (s >= 0) mPendingSeek = s;
    auto publish = [&](bool buffering) {
        mPubPos.store(mPendingSeek >= 0 ? mPendingSeek : mPos, std::memory_order_relaxed);
        mPubBuffering.store(buffering, std::memory_order_relaxed);
        mPubClock.store(mClock, std::memory_order_relaxed);
        mPubLoops.store(mLoops, std::memory_order_relaxed);
    };
    info.start = mPos;
    info.clock = mClock;
    if (!lay) { mGain = 0.0f; if (mPendingSeek >= 0) { mPos = mPendingSeek; mPendingSeek = -1; } publish(false); return false; }
    const bool mismatch = std::fabs(mEngineRate.load(std::memory_order_relaxed) - lay->rate) > 1.0;
    mPubMismatch.store(mismatch, std::memory_order_relaxed);
    if (mismatch) { mGain = 0.0f; publish(false); return false; }
    applyLoop(lay->rate);

    const bool play = mPlayCmd.load(std::memory_order_relaxed);
    if (mGain <= 0.0f && mPendingSeek >= 0) { mPos = mPendingSeek; mPendingSeek = -1; }
    info.start = mPos;
    const float target = (play && mPendingSeek < 0) ? 1.0f : 0.0f;
    if (mGain <= 0.0f && target <= 0.0f) { mAdvancing = false; publish(false); return false; }

    Run runs[kMaxRuns];
    int markAt = -1, wraps = 0;
    int64_t endPos = mPos;
    const int nr = planRuns(mPos, n, runs, markAt, wraps, endPos);
    if (!ready(*lay, runs, nr, mClock)) {
        if (mAdvancing) mUnderruns.fetch_add(1, std::memory_order_relaxed);
        mGain = 0.0f; // si riparte con una breve dissolvenza
        mAdvancing = false;
        publish(play);
        return false;
    }

    const int reamp = mReamp.load(std::memory_order_relaxed);
    if (reamp >= 0 && di) std::memset(di, 0, sizeof(float) * n);
    const float step = 1.0f / (0.005f * static_cast<float>(lay->rate)); // dissolvenze di 5 ms
    const int64_t len = mB - mA;
    float ramp[kSubBlock];
    for (int ri = 0; ri < nr; ++ri) {
        const Run& r = runs[ri];
        for (int o = 0; o < r.m; o += kSubBlock) {
            const int m = std::min(kSubBlock, r.m - o);
            const int out = r.off + o;
            const int64_t q0 = r.pos + o;
            float g = mGain;
            for (int i = 0; i < m; ++i) {
                g = target > g ? std::min(target, g + step) : std::max(target, g - step);
                ramp[i] = g;
            }
            mGain = g;
            const int64_t clock0 = mClock + out;
            for (size_t k = 0; k < lay->tracks.size(); ++k) {
                Track& t = *lay->tracks[k];
                const bool isReamp = static_cast<int>(k) == reamp;
                const bool muted = t.mute.load(std::memory_order_relaxed);
                if (muted && !isReamp) continue;
                if (isReamp) hasDi = true;
                if (muted) continue; // DI silenziata: alla catena va silenzio
                const int64_t af = t.activeFrom.load(std::memory_order_relaxed);
                if (af > clock0 + m - 1) continue; // la take del giro in corso suona dal giro dopo
                const int from = af > clock0 ? static_cast<int>(af - clock0) : 0;
                const bool lenient = t.optional.load(std::memory_order_relaxed);
                if (!fetch(t, q0, m, t.scratch.data(), lenient)) {
                    if (!lenient) mUnderruns.fetch_add(1, std::memory_order_relaxed);
                    continue;
                }
                float* x = t.scratch.data();
                clip(t, q0, m, x);
                const int ch = t.channels;
                // prima di B: sfuma verso ciò che precede A, così a B si arriva esattamente su A (nessun click)
                if (r.xf && crossfades(t) && fetch(t, q0 - len, m, t.scratch2.data(), lenient)) {
                    clip(t, q0 - len, m, t.scratch2.data());
                    const float* y = t.scratch2.data();
                    const float inv = 1.0f / static_cast<float>(mX);
                    for (int i = 0; i < m; ++i) {
                        const float w = (static_cast<float>(q0 + i - (mB - mX)) + 0.5f) * inv;
                        for (int c = 0; c < ch; ++c) x[i * ch + c] += w * (y[i * ch + c] - x[i * ch + c]);
                    }
                }
                const float gain = t.gain.load(std::memory_order_relaxed);
                if (isReamp) {
                    if (!di) continue;
                    if (ch == 1) for (int i = from; i < m; ++i) di[out + i] = x[i] * ramp[i];
                    else for (int i = from; i < m; ++i) di[out + i] = 0.5f * (x[2 * i] + x[2 * i + 1]) * ramp[i];
                } else if (ch == 1) {
                    for (int i = from; i < m; ++i) { const float v = x[i] * gain * ramp[i]; L[out + i] += v; R[out + i] += v; }
                } else {
                    for (int i = from; i < m; ++i) { L[out + i] += x[2 * i] * gain * ramp[i]; R[out + i] += x[2 * i + 1] * gain * ramp[i]; }
                }
            }
        }
    }
    // metronomo: i battiti che la testina attraversa, anche al salto da B ad A
    if (mBeats.begin()) {
        const double rate = static_cast<double>(lay->rate);
        for (int ri = 0; ri < nr; ++ri) mBeats.span(static_cast<double>(runs[ri].pos) / rate, rate, runs[ri].m, runs[ri].off, info.clicks);
        mBeats.end();
        info.following = true;
    }
    mPos = endPos;
    mClock += n;
    mLoops += wraps;
    mAdvancing = true;
    info.markAt = markAt;
    info.advanced = true;
    if (!mExtend.load(std::memory_order_relaxed) && !(mLoop && mPos < mB) && mPos >= lay->length && play) {
        mPlayCmd.store(false, std::memory_order_relaxed); // fine della sessione
    }
    publish(false);
    return true;
}

} // namespace rec

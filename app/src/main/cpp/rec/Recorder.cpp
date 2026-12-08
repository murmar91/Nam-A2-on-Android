#include "Recorder.h"

#include <algorithm>
#include <chrono>
#include <cmath>

namespace rec {

namespace {
// ~10 s di margine: il disco può fermarsi per qualche istante senza perdere campioni
constexpr double kRingSeconds = 10.0;

float blockPeak(const float* x, int n) {
    float p = 0.0f;
    for (int i = 0; i < n; ++i) p = std::max(p, std::fabs(x[i]));
    return p;
}
void raise(std::atomic<float>& a, float v) {
    if (v > a.load(std::memory_order_relaxed)) a.store(v, std::memory_order_relaxed);
}
} // namespace

Recorder::~Recorder() { stop(false); }

Recorder::Result Recorder::stop(bool) {
    std::lock_guard<std::mutex> lock(mControl);
    return stopLocked();
}

std::string Recorder::start(const std::string& diPath, const std::string& wetPath, const std::string& basePath, int sampleRate,
                            bool waitSession, bool audioRunning) {
    std::lock_guard<std::mutex> lock(mControl);
    (void)audioRunning;
    if (mArmed.load() || mWriter.joinable()) stopLocked();
    if (sampleRate <= 0) return "frequenza non valida";
    struct Want { Stem* s; const std::string* path; int ch; };
    const Want wants[] = {{&mDi, &diPath, 1}, {&mWet, &wetPath, 2}, {&mBase, &basePath, 2}};
    bool any = false;
    for (const auto& w : wants) {
        w.s->on = !w.path->empty();
        w.s->channels = w.ch;
        w.s->peak.store(0.0f);
        if (!w.s->on) continue;
        any = true;
        w.s->ring.reset(static_cast<size_t>(kRingSeconds * sampleRate * w.ch));
        std::string err;
        if (!w.s->file.open(*w.path, w.ch, sampleRate, SampleFormat::Float32, err)) {
            for (const auto& u : wants) { u.s->file.close(); u.s->on = false; }
            return err;
        }
    }
    if (!any) return "nessuna traccia da registrare";
    mScratch.assign(1 << 16, 0.0f);
    mWaitSession = waitSession;
    mStarted.store(false);
    mFrames.store(0);
    mStartFrame.store(0);
    mStartMicros.store(0);
    mOverflow.store(0);
    mWriteError.store(false);
    mBaseMax.store(0.0f);
    {
        std::lock_guard<std::mutex> lock(mMutex);
        mStopWriter = false;
    }
    mWriter = std::thread([this] { writerLoop(); });
    mArmed.store(true, std::memory_order_seq_cst); // da qui il thread audio può scrivere
    return {};
}

Recorder::Result Recorder::stopLocked() {
    Result r;
    const bool wasArmed = mArmed.exchange(false, std::memory_order_seq_cst);
    // aspetta che il thread audio esca da un eventuale push() in corso (pochi ms al massimo)
    for (int i = 0; i < 500 && mInPush.load(std::memory_order_seq_cst); ++i)
        std::this_thread::sleep_for(std::chrono::milliseconds(1));
    if (mWriter.joinable()) {
        {
            std::lock_guard<std::mutex> lock(mMutex);
            mStopWriter = true;
        }
        mWake.notify_all();
        mWriter.join();
    }
    for (Stem* s : {&mDi, &mWet, &mBase}) {
        if (s->on && !s->file.close()) mWriteError.store(true);
        s->on = false;
    }
    if (!wasArmed && mFrames.load() == 0) return r;
    r.frames = mFrames.load();
    r.startFrame = mStartFrame.load();
    r.overflow = mOverflow.load();
    r.writeError = mWriteError.load();
    r.basePeak = mBaseMax.load();
    return r;
}

void Recorder::getState(double* out, int n) noexcept {
    double s[kNumRecorderState] = {};
    s[kRsArmed] = mArmed.load(std::memory_order_relaxed) ? 1.0 : 0.0;
    s[kRsStarted] = mStarted.load(std::memory_order_relaxed) ? 1.0 : 0.0;
    s[kRsFrames] = static_cast<double>(mFrames.load(std::memory_order_relaxed));
    s[kRsStartFrame] = static_cast<double>(mStartFrame.load(std::memory_order_relaxed));
    s[kRsDiPeak] = mDi.peak.exchange(0.0f);
    s[kRsWetPeak] = mWet.peak.exchange(0.0f);
    s[kRsBasePeak] = mBase.peak.exchange(0.0f);
    s[kRsOverflow] = static_cast<double>(mOverflow.load(std::memory_order_relaxed));
    s[kRsWriteError] = mWriteError.load(std::memory_order_relaxed) ? 1.0 : 0.0;
    s[kRsStartMicros] = static_cast<double>(mStartMicros.load(std::memory_order_relaxed));
    for (int i = 0; i < std::min(n, static_cast<int>(kNumRecorderState)); ++i) out[i] = s[i];
}

void Recorder::push(const float* di, const float* wetL, const float* wetR, const float* baseL, const float* baseR, int n,
                    int64_t sessionPos, bool sessionAdvancing) noexcept {
    mInPush.store(true, std::memory_order_seq_cst);
    if (!mArmed.load(std::memory_order_seq_cst) || n <= 0) { mInPush.store(false, std::memory_order_release); return; }
    if (!mStarted.load(std::memory_order_relaxed)) {
        if (mWaitSession && !sessionAdvancing) { mInPush.store(false, std::memory_order_release); return; }
        mStartFrame.store(mWaitSession ? sessionPos : 0, std::memory_order_relaxed);
        // stesso orologio di System.nanoTime() su Android (CLOCK_MONOTONIC): il video si allinea a questo istante
        mStartMicros.store(std::chrono::duration_cast<std::chrono::microseconds>(std::chrono::steady_clock::now().time_since_epoch()).count(),
                           std::memory_order_relaxed);
        mStarted.store(true, std::memory_order_relaxed);
    }
    // tutte le tracce o nessuna: restano allineate fra loro
    const size_t un = static_cast<size_t>(n);
    const bool fits = (!mDi.on || mDi.ring.freeSpace() >= un) && (!mWet.on || mWet.ring.freeSpace() >= 2 * un) &&
                      (!mBase.on || mBase.ring.freeSpace() >= 2 * un);
    if (!fits) {
        mOverflow.fetch_add(n, std::memory_order_relaxed);
    } else {
        if (mDi.on && di) { mDi.ring.write(di, un); raise(mDi.peak, blockPeak(di, n)); }
        if (mWet.on && wetL && wetR) {
            mWet.ring.writeStereo(wetL, wetR, un);
            raise(mWet.peak, std::max(blockPeak(wetL, n), blockPeak(wetR, n)));
        }
        if (mBase.on && baseL && baseR) {
            mBase.ring.writeStereo(baseL, baseR, un);
            const float p = std::max(blockPeak(baseL, n), blockPeak(baseR, n));
            raise(mBase.peak, p);
            raise(mBaseMax, p);
        }
        mFrames.fetch_add(n, std::memory_order_relaxed);
    }
    mInPush.store(false, std::memory_order_release);
}

void Recorder::drain(bool all) {
    for (Stem* s : {&mDi, &mWet, &mBase}) {
        if (!s->on) continue;
        // a blocchi di frame interi
        const size_t chunk = mScratch.size() - (mScratch.size() % static_cast<size_t>(s->channels));
        while (true) {
            size_t avail = s->ring.available();
            avail -= avail % static_cast<size_t>(s->channels);
            if (avail == 0) break;
            const size_t got = s->ring.read(mScratch.data(), std::min(avail, chunk));
            if (!s->file.write(mScratch.data(), static_cast<int64_t>(got / static_cast<size_t>(s->channels))))
                mWriteError.store(true, std::memory_order_relaxed);
            if (!all && got < chunk) break;
        }
    }
}

void Recorder::writerLoop() {
    auto lastHeader = std::chrono::steady_clock::now();
    while (true) {
        bool stopping;
        {
            std::unique_lock<std::mutex> lock(mMutex);
            mWake.wait_for(lock, std::chrono::milliseconds(40), [this] { return mStopWriter; });
            stopping = mStopWriter;
        }
        drain(stopping);
        const auto now = std::chrono::steady_clock::now();
        if (now - lastHeader > std::chrono::seconds(1)) {
            lastHeader = now;
            for (Stem* s : {&mDi, &mWet, &mBase})
                if (s->on && !s->file.updateHeader()) mWriteError.store(true, std::memory_order_relaxed);
        }
        if (stopping) break;
    }
}

} // namespace rec

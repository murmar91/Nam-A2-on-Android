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
int64_t nowMicros() {
    // stesso orologio di System.nanoTime() su Android (CLOCK_MONOTONIC): il video si allinea a questo istante
    return std::chrono::duration_cast<std::chrono::microseconds>(std::chrono::steady_clock::now().time_since_epoch()).count();
}
} // namespace

Recorder::~Recorder() { stop(false); }

Recorder::Result Recorder::stop(bool) {
    std::lock_guard<std::mutex> lock(mControl);
    return stopLocked();
}

/// Apre i file e azzera lo stato comune (chiamante: mControl preso, registratore fermo).
std::string Recorder::open(const std::string& diPath, const std::string& wetPath, const std::string& basePath, int sampleRate) {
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
        w.s->file.flush(); // intestazione subito sul disco: il lettore della sessione può aprire il file mentre cresce
    }
    if (!any) return "nessuna traccia da registrare";
    mScratch.assign(1 << 16, 0.0f);
    mStarted.store(false);
    mFrames.store(0);
    mStartFrame.store(0);
    mStartMicros.store(0);
    mOverflow.store(0);
    mWriteError.store(false);
    mBaseMax.store(0.0f);
    mBaseFrames.store(0);
    mPubPassLen.store(0);
    mPubPre.store(0);
    mStartClock.store(0);
    mPassDone.store(false);
    mHandoff.store(false);
    mPhase = Phase::Wait;
    mPassLen = mTail = mTailLeft = mPre = mAfterMark = 0;
    mPreW = mPreN = 0;
    mContinuous = mHanded = false;
    mPasses = 0;
    mPubPasses.store(0);
    return {};
}

int Recorder::passes(int64_t* bounds, int64_t* clocks, float* peaks, int max) const noexcept {
    const int n = std::min(max, mPubPasses.load(std::memory_order_acquire));
    for (int i = 0; i < n; ++i) {
        if (bounds) bounds[i] = mBounds[i].load(std::memory_order_relaxed);
        if (clocks) clocks[i] = mClocks[i].load(std::memory_order_relaxed);
        if (peaks) { peaks[2 * i] = mPeakDi[i].load(std::memory_order_relaxed); peaks[2 * i + 1] = mPeakWet[i].load(std::memory_order_relaxed); }
    }
    return n;
}

/// Un giro nuovo comincia qui (frame del file = frame scritti finora).
void Recorder::newPass(int64_t clock) noexcept {
    if (mPasses >= kMaxPasses) return; // oltre: l'ultimo giro continua a crescere
    mBounds[mPasses].store(mFrames.load(std::memory_order_relaxed), std::memory_order_relaxed);
    mClocks[mPasses].store(clock, std::memory_order_relaxed);
    mPeakDi[mPasses].store(0.0f, std::memory_order_relaxed);
    mPeakWet[mPasses].store(0.0f, std::memory_order_relaxed);
    ++mPasses;
    mPubPasses.store(mPasses, std::memory_order_release);
}

/// Picchi del giro in corso (per scartare i giri in cui non si è suonato).
void Recorder::notePeaks(const float* di, const float* wetL, const float* wetR, int from, int count) noexcept {
    if (mPasses <= 0 || count <= 0) return;
    const int i = mPasses - 1;
    if (mDi.on && di) raise(mPeakDi[i], blockPeak(di + from, count));
    if (mWet.on && wetL && wetR) raise(mPeakWet[i], std::max(blockPeak(wetL + from, count), blockPeak(wetR + from, count)));
}

std::string Recorder::start(const std::string& diPath, const std::string& wetPath, const std::string& basePath, int sampleRate,
                            bool waitSession, bool audioRunning) {
    std::lock_guard<std::mutex> lock(mControl);
    (void)audioRunning;
    if (mArmed.load() || mWriter.joinable()) stopLocked();
    const std::string err = open(diPath, wetPath, basePath, sampleRate);
    if (!err.empty()) return err;
    mWaitSession = waitSession;
    mSource = LoopSource::None;
    mFlushOften = false;
    {
        std::lock_guard<std::mutex> lock2(mMutex);
        mStopWriter = false;
    }
    mWriter = std::thread([this] { writerLoop(); });
    mArmed.store(true, std::memory_order_seq_cst); // da qui il thread audio può scrivere
    return {};
}

std::string Recorder::startLoop(const std::string& diPath, const std::string& wetPath, const std::string& basePath, int sampleRate,
                                LoopSource source, int64_t passFrames, int64_t tailFrames, bool continuous) {
    std::lock_guard<std::mutex> lock(mControl);
    if (mArmed.load() || mWriter.joinable()) stopLocked();
    if (source == LoopSource::None) return "giro del loop senza sorgente";
    if (source == LoopSource::Session && passFrames <= 0) return "loop non valido";
    const std::string err = open(diPath, wetPath, basePath, sampleRate);
    if (!err.empty()) return err;
    mWaitSession = source == LoopSource::Session;
    mSource = source;
    mPassLen = source == LoopSource::Session ? passFrames : 0;
    mTail = std::max<int64_t>(0, tailFrames);
    mContinuous = continuous;
    mPubPassLen.store(mPassLen);
    for (auto* v : {&mPreDi, &mPreWL, &mPreWR, &mPreBL, &mPreBR}) v->assign(kPreFrames, 0.0f);
    mFlushOften = true; // il giro suona dal giro dopo: i campioni devono arrivare sul file subito
    {
        std::lock_guard<std::mutex> lock2(mMutex);
        mStopWriter = false;
    }
    mWriter = std::thread([this] { writerLoop(); });
    mArmed.store(true, std::memory_order_seq_cst);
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
    r.baseFrames = mBaseFrames.load();
    r.preFrames = mPubPre.load();
    r.passFrames = mPubPassLen.load();
    r.startClock = mStartClock.load();
    r.passDone = mPassDone.load();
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
    s[kRsLoopSource] = static_cast<double>(static_cast<int>(mSource));
    s[kRsPassDone] = mPassDone.load(std::memory_order_relaxed) ? 1.0 : 0.0;
    s[kRsPreFrames] = static_cast<double>(mPubPre.load(std::memory_order_relaxed));
    s[kRsPassFrames] = static_cast<double>(mPubPassLen.load(std::memory_order_relaxed));
    s[kRsStartClock] = static_cast<double>(mStartClock.load(std::memory_order_relaxed));
    s[kRsHandoff] = mHandoff.load(std::memory_order_relaxed) ? 1.0 : 0.0;
    s[kRsBaseFrames] = static_cast<double>(mBaseFrames.load(std::memory_order_relaxed));
    for (int i = 0; i < std::min(n, static_cast<int>(kNumRecorderState)); ++i) out[i] = s[i];
}

int Recorder::push(const float* di, const float* wetL, const float* wetR, const float* baseL, const float* baseR, int n,
                   const PushInfo& info) noexcept {
    mInPush.store(true, std::memory_order_seq_cst);
    struct Leave { std::atomic<bool>& f; ~Leave() { f.store(false, std::memory_order_release); } } leave{mInPush};
    if (!mArmed.load(std::memory_order_seq_cst) || n <= 0) return -1;
    if (mSource != LoopSource::None) return pushLoop(di, wetL, wetR, baseL, baseR, n, info);
    if (!mStarted.load(std::memory_order_relaxed)) {
        if (mWaitSession && !info.sessionAdvancing) return -1;
        mStartFrame.store(mWaitSession ? info.sessionPos : 0, std::memory_order_relaxed);
        mStartMicros.store(nowMicros(), std::memory_order_relaxed);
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
            mBaseFrames.fetch_add(n, std::memory_order_relaxed);
        }
        mFrames.fetch_add(n, std::memory_order_relaxed);
    }
    return -1;
}

// ------------------------------------------------------------------------------------------- giro del loop

/// Tiene gli ultimi kPreFrames frame prima del segno (anello).
void Recorder::feedPre(const float* di, const float* wetL, const float* wetR, const float* baseL, const float* baseR, int from,
                       int count) noexcept {
    const int skip = std::max(0, count - kPreFrames);
    for (int i = from + skip; i < from + count; ++i) {
        const int j = mPreW;
        if (mDi.on && di) mPreDi[static_cast<size_t>(j)] = di[i];
        if (mWet.on && wetL && wetR) { mPreWL[static_cast<size_t>(j)] = wetL[i]; mPreWR[static_cast<size_t>(j)] = wetR[i]; }
        if (mBase.on && baseL && baseR) { mPreBL[static_cast<size_t>(j)] = baseL[i]; mPreBR[static_cast<size_t>(j)] = baseR[i]; }
        mPreW = (j + 1) % kPreFrames;
        if (mPreN < kPreFrames) ++mPreN;
    }
}

/// Scrive i frame [from, from+count) del blocco: DI e chitarra sempre, la base se withBase. false = disco indietro (persi).
bool Recorder::writeRange(const float* di, const float* wetL, const float* wetR, const float* baseL, const float* baseR, int from,
                          int count, bool withBase) noexcept {
    if (count <= 0) return true;
    const size_t un = static_cast<size_t>(count);
    const bool base = withBase && mBase.on && baseL && baseR;
    const bool fits = (!mDi.on || mDi.ring.freeSpace() >= un) && (!mWet.on || mWet.ring.freeSpace() >= 2 * un) &&
                      (!base || mBase.ring.freeSpace() >= 2 * un);
    if (!fits) {
        mOverflow.fetch_add(count, std::memory_order_relaxed);
        return false;
    }
    if (mDi.on && di) { mDi.ring.write(di + from, un); raise(mDi.peak, blockPeak(di + from, count)); }
    if (mWet.on && wetL && wetR) {
        mWet.ring.writeStereo(wetL + from, wetR + from, un);
        raise(mWet.peak, std::max(blockPeak(wetL + from, count), blockPeak(wetR + from, count)));
    }
    if (base) {
        mBase.ring.writeStereo(baseL + from, baseR + from, un);
        const float p = std::max(blockPeak(baseL + from, count), blockPeak(baseR + from, count));
        raise(mBase.peak, p);
        raise(mBaseMax, p);
        mBaseFrames.fetch_add(count, std::memory_order_relaxed);
    }
    mFrames.fetch_add(count, std::memory_order_relaxed);
    return true;
}

/// Scrive l'anello dei frame prima del segno (dal più vecchio), base compresa.
void Recorder::flushPre() noexcept {
    const int first = (mPreW - mPreN + kPreFrames) % kPreFrames;
    const int a = std::min(mPreN, kPreFrames - first);
    const int b = mPreN - a;
    const float* d = mPreDi.data();
    writeRange(d, mPreWL.data(), mPreWR.data(), mPreBL.data(), mPreBR.data(), first, a, true);
    writeRange(d, mPreWL.data(), mPreWR.data(), mPreBL.data(), mPreBR.data(), 0, b, true);
}

int Recorder::pushLoop(const float* di, const float* wetL, const float* wetR, const float* baseL, const float* baseR, int n,
                       const PushInfo& info) noexcept {
    const bool session = mSource == LoopSource::Session;
    if (mPhase == Phase::Done) return -1;
    // con la sessione (anche dopo il passaggio dal Player): la testina ferma = niente da registrare, l'allineamento resta
    if ((session || mHanded) && !info.sessionAdvancing) return -1;
    int from = 0;
    bool startedNow = false;
    if (mPhase == Phase::Wait) {
        if (info.mark < 0) { feedPre(di, wetL, wetR, baseL, baseR, 0, n); return -1; }
        feedPre(di, wetL, wetR, baseL, baseR, 0, info.mark);
        mPre = mPreN;
        mPubPre.store(mPre, std::memory_order_relaxed);
        mStartFrame.store(info.sessionPos + info.mark - mPre, std::memory_order_relaxed);
        mStartClock.store(info.clock + info.mark, std::memory_order_relaxed);
        mStartMicros.store(nowMicros(), std::memory_order_relaxed);
        flushPre();
        newPass(info.clock + info.mark);
        mStarted.store(true, std::memory_order_relaxed);
        mPhase = Phase::Pass;
        mAfterMark = 0;
        from = info.mark;
        startedNow = true;
    }
    // un altro ritorno ad A in questo blocco (dopo quello di partenza)
    const int mk = (!startedNow && info.mark >= from) ? info.mark : -1;
    int endAt = -1;
    auto write = [&](int a, int count, bool withBase) {
        writeRange(di, wetL, wetR, baseL, baseR, a, count, withBase);
        notePeaks(di, wetL, wetR, a, count);
    };
    if (mPhase == Phase::Pass && mContinuous) {
        const bool base = !session && !mHanded;
        if (mk >= 0) {
            write(from, mk - from, base);
            mAfterMark += mk - from;
            int64_t clock = info.clock + mk;
            if (!session && !mHanded) {
                // fine del primo giro del Player: la base si ferma qui, la sessione prende il posto del Player
                mPassLen = mAfterMark;
                mPubPassLen.store(mPassLen, std::memory_order_relaxed);
                mHandoff.store(true, std::memory_order_relaxed);
                mHanded = true;
                endAt = mk;
                clock = info.clock + mk - n; // la sessione parte al blocco dopo, già avanti di n - mk frame
            }
            newPass(clock);
            from = mk;
        }
        write(from, n - from, base && mk < 0);
        mAfterMark += n - from;
        return endAt;
    }
    if (session) {
        // il giro (B - A) e la coda della chitarra, poi basta
        const int64_t left = mPassLen + mTail - mAfterMark;
        const int m = static_cast<int>(std::min<int64_t>(n - from, left));
        write(from, m, false);
        mAfterMark += m;
        if (mAfterMark >= mPassLen + mTail) mPhase = Phase::Done;
    } else if (mPhase == Phase::Pass) {
        // il giro del Player finisce al prossimo ritorno ad A
        if (mk < 0) {
            write(from, n - from, true);
            mAfterMark += n - from;
        } else {
            write(from, mk - from, true);
            mAfterMark += mk - from;
            mPassLen = mAfterMark;
            mPubPassLen.store(mPassLen, std::memory_order_relaxed);
            mHandoff.store(true, std::memory_order_relaxed);
            mHanded = true;
            endAt = mk;
            mTailLeft = mTail;
            mPhase = Phase::Tail;
            from = mk;
        }
    }
    if (!session && mPhase == Phase::Tail) {
        const int m = static_cast<int>(std::min<int64_t>(n - from, mTailLeft));
        writeRange(di, wetL, wetR, baseL, baseR, from, m, false); // la coda appartiene al giro appena finito
        notePeaks(di, wetL, wetR, from, m);
        mTailLeft -= m;
        if (mTailLeft <= 0) mPhase = Phase::Done;
    }
    if (mPhase == Phase::Done) mPassDone.store(true, std::memory_order_relaxed);
    return endAt;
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
        if (mFlushOften && !s->file.flush()) mWriteError.store(true, std::memory_order_relaxed);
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

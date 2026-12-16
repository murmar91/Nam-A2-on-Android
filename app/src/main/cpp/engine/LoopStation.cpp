#include "LoopStation.h"

#include <algorithm>
#include <chrono>
#include <cmath>
#include <cstring>
#include <limits>
#include <new>

#include "../rec/WavFile.h"

namespace engine {

namespace {
constexpr auto rl = std::memory_order_relaxed;

inline int64_t wrapPos(int64_t x, int64_t len) noexcept {
    x %= len;
    return x < 0 ? x + len : x;
}

inline int blocksFor(int64_t frames) noexcept {
    return static_cast<int>((frames + LoopStation::kBlock - 1) / LoopStation::kBlock);
}
} // namespace

LoopStation::LoopStation() {
    for (auto& b : mBuf) b.blocks.assign(static_cast<size_t>(kMaxBlocks), nullptr);
    mRing.assign(static_cast<size_t>(2 * kRing), 0.0f);
    prepare(48000.0);
    mWorker = std::thread([this] { workerLoop(); });
}

LoopStation::~LoopStation() {
    {
        std::lock_guard<std::mutex> lk(mWorkerMutex);
        mStopWorker = true;
    }
    mWake.notify_all();
    if (mWorker.joinable()) mWorker.join();
    freeAll();
}

// =====================================================================================
//                                  THREAD DI CONTROLLO
// =====================================================================================

void LoopStation::prepare(double sampleRate) {
    const double sr = sampleRate > 0 ? sampleRate : 48000.0;
    if (sr != mRate && (mState != kEmpty || mLen > 0)) {
        clearAll();
        mFlagsFromControl.fetch_or(kFlagRateCleared, rl);
    }
    mRate = sr;
    mRateNow.store(sr, rl);
    mFade = std::max(16, static_cast<int>(std::lround(0.005 * sr)));
    mXfade = std::max(32, static_cast<int>(std::lround(0.010 * sr)));
    mStartFade = std::max(16, static_cast<int>(std::lround(0.003 * sr)));
    mPre.assign(static_cast<size_t>(2 * mXfade), 0.0f);
    mPreN = 0;
    std::fill(mRing.begin(), mRing.end(), 0.0f);
    mRingTotal = 0;
    publish();
}

void LoopStation::setOpen(bool open) {
    mOpen.store(open, rl);
    if (open) {
        // i primi 10 s del giro di base subito: REC può arrivare insieme all'apertura (tasto REC/PLAY a pagina chiusa)
        std::lock_guard<std::mutex> lk(mWorkerMutex);
        growLocked(mBuf[0], blocksFor(std::min<int64_t>(kMaxFrames, static_cast<int64_t>(10.0 * mRateNow.load(rl)))));
    }
    mWake.notify_one();
}

void LoopStation::setSettings(int mode, bool metronome, double bpm, int meter, bool countIn, bool clickOnLoop,
                              int64_t latencyFrames) noexcept {
    mMode.store(std::clamp(mode, 0, 2), rl);
    mMetroOn.store(metronome, rl);
    mBpm.store(std::clamp(bpm, 20.0, 400.0), rl);
    mMeter.store(std::clamp(meter, 1, 16), rl);
    mCountIn.store(countIn, rl);
    mClickOnLoop.store(clickOnLoop, rl);
    mLatency.store(std::clamp<int64_t>(latencyFrames, 0, kRing / 2), rl);
}

void LoopStation::command(int cmd, int64_t eventNs) noexcept {
    {
        std::lock_guard<std::mutex> lk(mQueueMutex);
        const uint32_t t = mQTail.load(rl);
        const uint32_t h = mQHead.load(std::memory_order_acquire);
        if (t - h >= static_cast<uint32_t>(kMaxQueue)) return; // coda piena: il comando si perde
        mQueue[t % kMaxQueue] = Command{cmd, eventNs};
        mQTail.store(t + 1, std::memory_order_release);
    }
    mWake.notify_one(); // il thread di servizio prepara la memoria del primo giro
}

void LoopStation::getState(double* out, int n) noexcept {
    double s[kNumLoopStationState] = {};
    s[kLsState] = mPubState.load(rl);
    s[kLsLength] = static_cast<double>(mPubLen.load(rl));
    s[kLsPosition] = static_cast<double>(mPubPos.load(rl));
    s[kLsRate] = mRate;
    s[kLsLayers] = mPubLayers.load(rl);
    s[kLsUndo] = mPubUndo.load(rl);
    s[kLsRecording] = mPubRecording.load(rl);
    s[kLsCountIn] = mPubCountIn.load(rl);
    s[kLsClosing] = static_cast<double>(mPubClosing.load(rl));
    s[kLsBars] = mPubBars.load(rl);
    s[kLsBpm] = mPubBpm.load(rl);
    s[kLsMeter] = mPubMeter.load(rl);
    s[kLsBeat] = mPubBeat.load(rl);
    s[kLsMemoryMb] = static_cast<double>(mAllocBytes.load(rl)) / (1024.0 * 1024.0);
    s[kLsFlags] = mPubFlags.load(rl) | mFlagsFromControl.load(rl);
    s[kLsInPeak] = mPubIn.exchange(0.0f, rl);
    s[kLsOutPeak] = mPubOut.exchange(0.0f, rl);
    s[kLsMaxFrames] = static_cast<double>(kMaxFrames);
    s[kLsLayerFrames] = static_cast<double>(mPubLayerFrames.load(rl));
    s[kLsClicking] = mPubClicking.load(rl) ? 1.0 : 0.0;
    for (int i = 0; i < n && i < kNumLoopStationState; ++i) out[i] = s[i];
}

std::string LoopStation::save(const std::string& path, bool audioRunning) {
    mFrozenSeen.store(false, std::memory_order_seq_cst);
    mFreeze.store(true, std::memory_order_seq_cst);
    if (audioRunning) {
        // il thread audio smette di cambiare il loop (comandi, somme dei layer) e ne fotografa lo stato
        for (int i = 0; i < 400 && !mFrozenSeen.load(std::memory_order_acquire); ++i)
            std::this_thread::sleep_for(std::chrono::milliseconds(2));
        if (!mFrozenSeen.load(std::memory_order_acquire)) {
            mFreeze.store(false, std::memory_order_seq_cst);
            return "il motore non risponde";
        }
    } else {
        // motore fermo: nessuno tocca lo stato
        mSnapOk = mLen > 0 && mBaseDone && !mCur.active() && !mPendingLayer && (mState == kPlay || mState == kStopped);
        mSnapLen = mLen;
        mSnapLast = mLast;
        mSnapMerge = mMerge;
        mSnapMerged = mMerged;
    }
    std::string err;
    if (!mSnapOk) {
        err = "loop in registrazione";
    } else {
        rec::WavWriter w;
        if (!w.open(path, 2, static_cast<int>(std::lround(mRate)), rec::SampleFormat::Float32, err)) {
            if (err.empty()) err = "file non scrivibile";
        } else {
            constexpr int kChunk = 4096;
            std::vector<float> buf(static_cast<size_t>(2 * kChunk));
            for (int64_t p0 = 0; p0 < mSnapLen && err.empty(); p0 += kChunk) {
                const int m = static_cast<int>(std::min<int64_t>(kChunk, mSnapLen - p0));
                for (int i = 0; i < m; ++i) {
                    float l, r;
                    sampleAt(p0 + i, mSnapMerge, mSnapMerged, mSnapLast, mSnapLast.undone ? 0.0f : 1.0f, l, r);
                    buf[static_cast<size_t>(2 * i)] = l;
                    buf[static_cast<size_t>(2 * i + 1)] = r;
                }
                if (!w.write(buf.data(), m)) err = "scrittura non riuscita (disco pieno?)";
            }
            if (!w.close() && err.empty()) err = "chiusura del file non riuscita";
        }
    }
    mFreeze.store(false, std::memory_order_seq_cst);
    return err;
}

void LoopStation::release(bool audioRunning) {
    std::lock_guard<std::mutex> lk(mWorkerMutex);
    if (mOpen.load(rl) || mPubState.load(std::memory_order_seq_cst) != kEmpty) return;
    if (mQHead.load(std::memory_order_seq_cst) != mQTail.load(std::memory_order_seq_cst)) return;
    // pagina chiusa e loop vuoto: il thread audio non tocca i blocchi; si aspetta solo un blocco eventualmente in corso
    for (auto& b : mBuf) b.count.store(0, std::memory_order_seq_cst);
    if (audioRunning) {
        for (int i = 0; i < 100000 && mInProcess.load(std::memory_order_seq_cst); ++i) std::this_thread::yield();
    }
    freeAll();
}

void LoopStation::freeAll() {
    for (auto& b : mBuf) {
        b.count.store(0, std::memory_order_seq_cst);
        for (float*& p : b.blocks) {
            delete[] p;
            p = nullptr;
        }
    }
    mAllocBytes.store(0, rl);
}

// =====================================================================================
//                                  THREAD DI SERVIZIO
// =====================================================================================

void LoopStation::growLocked(Buf& b, int want) {
    want = std::min(want, kMaxBlocks);
    for (int i = b.count.load(rl); i < want; ++i) {
        float* p = b.blocks[static_cast<size_t>(i)];
        if (!p) {
            p = new (std::nothrow) float[static_cast<size_t>(2 * kBlock)];
            if (!p) {
                mFlagsFromControl.fetch_or(kFlagNoMemory, rl);
                return;
            }
            std::memset(p, 0, sizeof(float) * static_cast<size_t>(2 * kBlock));
            b.blocks[static_cast<size_t>(i)] = p;
            mAllocBytes.fetch_add(static_cast<int64_t>(sizeof(float)) * 2 * kBlock, rl);
        }
        b.count.store(i + 1, std::memory_order_release);
    }
}

void LoopStation::workerLoop() {
    std::unique_lock<std::mutex> lk(mWorkerMutex);
    while (!mStopWorker) {
        mWake.wait_for(lk, std::chrono::milliseconds(40));
        if (mStopWorker) break;
        const bool active = mOpen.load(rl) || mPubState.load(rl) != kEmpty ||
                            mQHead.load(rl) != mQTail.load(std::memory_order_acquire);
        if (!active) continue;
        // giro di base: 10 s davanti alla testina di registrazione (si può partire appena si apre la pagina)
        const int64_t ahead = static_cast<int64_t>(10.0 * mRateNow.load(rl));
        const int64_t base = std::max<int64_t>(mPubRec.load(rl), mPubLen.load(rl));
        growLocked(mBuf[0], blocksFor(std::min(kMaxFrames, std::max<int64_t>(0, base) + ahead)));
        // i due buffer dei layer: lunghi quanto il loop
        const int64_t layer = mNeedLayer.load(rl);
        if (layer > 0) {
            growLocked(mBuf[1], blocksFor(layer));
            growLocked(mBuf[2], blocksFor(layer));
        }
    }
}

// =====================================================================================
//                                    THREAD AUDIO
// =====================================================================================

bool LoopStation::process(const float* inL, const float* inR, float* outL, float* outR, int n, int64_t nowNs,
                          Clicks& clicks) noexcept {
    clicks.clear();
    mClicking = false;
    mInProcess.store(true, std::memory_order_seq_cst);
    const bool open = mOpen.load(rl);
    const bool queued = mQHead.load(rl) != mQTail.load(std::memory_order_acquire);
    if (n <= 0 || (!open && mState == kEmpty && !queued && !mClearing)) {
        if (n > 0) {
            std::memset(outL, 0, sizeof(float) * static_cast<size_t>(n));
            std::memset(outR, 0, sizeof(float) * static_cast<size_t>(n));
        }
        mPubClicking.store(false, rl);
        mInProcess.store(false, std::memory_order_seq_cst);
        return false;
    }

    // storia dell'ingresso (anche questo blocco): ritardo degli eventi e ciò che precede l'inizio del giro
    mBlockRing = mRingTotal;
    float inPeak = 0.0f;
    for (int i = 0; i < n; ++i) {
        const size_t j = static_cast<size_t>((mRingTotal + i) % kRing);
        mRing[2 * j] = inL[i];
        mRing[2 * j + 1] = inR[i];
        inPeak = std::max(inPeak, std::max(std::fabs(inL[i]), std::fabs(inR[i])));
    }
    mRingTotal += n;
    mBaseLimit = std::min<int64_t>(kMaxFrames, static_cast<int64_t>(mBuf[0].count.load(std::memory_order_acquire)) * kBlock);
    mLayerBlocks = std::min(mBuf[1].count.load(std::memory_order_acquire), mBuf[2].count.load(std::memory_order_acquire));
    mClickOn = mClickOnLoop.load(rl);

    const bool frozen = mFreeze.load(std::memory_order_acquire);
    if (frozen) {
        // salvataggio in corso: niente comandi né somme dei layer; lo stato fotografato non cambia fino allo sgelo
        mSnapOk = mLen > 0 && mBaseDone && !mCur.active() && !mPendingLayer && (mState == kPlay || mState == kStopped);
        mSnapLen = mLen;
        mSnapLast = mLast;
        mSnapMerge = mMerge;
        mSnapMerged = mMerged;
        mFrozenSeen.store(true, std::memory_order_release);
    } else {
        const uint32_t tail = mQTail.load(std::memory_order_acquire);
        uint32_t head = mQHead.load(rl);
        while (head != tail) {
            const Command c = mQueue[head % kMaxQueue];
            ++head;
            mQHead.store(head, std::memory_order_release);
            runCommand(c, nowNs, n);
        }
        if (mPendingLayer && mState == kPlay && layersReady()) {
            mPendingLayer = false;
            startLayer();
        }
    }

    // volume del loop: rampa sul blocco
    const float levelTarget = mLevel.load(rl);
    const float levelStep = (levelTarget - mLevelNow) / static_cast<float>(n);

    int done = 0;
    while (done < n) {
        const int m = framesToEvent(n - done);
        renderSegment(inL, inR, outL, outR, done, m, clicks);
        done += m;
        handleEvents();
    }

    float outPeak = 0.0f;
    for (int i = 0; i < n; ++i) {
        const float g = mLevelNow + levelStep * static_cast<float>(i + 1);
        outL[i] *= g;
        outR[i] *= g;
        outPeak = std::max(outPeak, std::max(std::fabs(outL[i]), std::fabs(outR[i])));
    }
    mLevelNow = levelTarget;

    if (!frozen && mMerge.active()) mergeSome(std::max<int64_t>(16384, 64 * static_cast<int64_t>(n)));

    mInPeak = std::max(mInPeak, inPeak);
    mOutPeak = std::max(mOutPeak, outPeak);
    publish();
    mInProcess.store(false, std::memory_order_seq_cst);
    return outPeak > 0.0f;
}

void LoopStation::runCommand(const Command& c, int64_t nowNs, int n) noexcept {
    if (mClearing) clearAll(); // la dissolvenza di Cancella non aspetta il comando dopo
    int64_t late = 0;
    if (c.eventNs > 0 && nowNs > c.eventNs) late = std::llround(static_cast<double>(nowNs - c.eventNs) * mRate * 1e-9);
    late = std::clamp<int64_t>(late, 0, kRing - mXfade - n - 64);
    switch (c.cmd) {
    case kCmdRecPlay: recPlay(late, n); break;
    case kCmdStop: stop(true, late, n); break;
    case kCmdFinish: stop(false, late, n); break;
    case kCmdStopDiscard:
        // looper a 1 switch, doppio tocco (§7z47): il primo tocco ha aperto un overdub (o lo aspetta) che si scarta; uno
        // già chiuso dal primo tocco (nella sua coda) resta. Poi ferma come kCmdStop
        if (mState == kPlay) {
            mPendingLayer = false;
            if (mCur.active() && mCur.tail < 0) mCur = Layer{};
        }
        stop(true, late, n);
        break;
    case kCmdClear:
        mCur = Layer{};
        mPendingLayer = false;
        if (mGain > 0.0f && (mState == kPlay || mFadingOut)) {
            mState = kStopped;
            mFadingOut = true;
            mClearing = true;
        } else {
            clearAll();
        }
        break;
    case kCmdUndo:
        if (mState != kPlay && mState != kStopped) break;
        if (mPendingLayer) mPendingLayer = false;
        else if (mCur.active()) mCur = Layer{};
        else undoToggle();
        break;
    case kCmdUndoHold:
        // REC/PLAY tenuto: via il layer aperto da quella pressione e cancellato l'ultimo; una seconda tenuta non fa niente
        // (niente ripristino: c'è solo il pulsante della pagina)
        if (mState != kPlay && mState != kStopped) break;
        mPendingLayer = false;
        mCur = Layer{};
        if (mLast.active()) mLast.undone = true;
        break;
    default: break;
    }
}

void LoopStation::recPlay(int64_t late, int n) noexcept {
    switch (mState) {
    case kEmpty: startFirstPass(late, n); break;
    case kCountIn: clearAll(); break;
    case kRec:
        if (mCloseLen == 0) closeFirstPass(false, late, n);
        else mCloseToStop = false;
        break;
    case kPlay:
        if (mPendingLayer) mPendingLayer = false;
        else if (mCur.active()) { if (mCur.tail < 0) endLayer(); }
        else startLayer();
        break;
    case kStopped:
        if (mLen > 0) {
            if (mCur.active() && mCur.tail < 0) endLayer();
            beginPlay(0);
        }
        break;
    }
}

void LoopStation::stop(bool toStop, int64_t late, int n) noexcept {
    switch (mState) {
    case kEmpty: break;
    case kCountIn: clearAll(); break;
    case kRec:
        if (mCloseLen == 0) closeFirstPass(toStop, late, n);
        else mCloseToStop = toStop;
        break;
    case kPlay:
        mPendingLayer = false;
        if (mCur.active() && mCur.tail < 0) endLayer();
        if (toStop) {
            mState = kStopped;
            mFadingOut = true;
        }
        break;
    case kStopped: break;
    }
}

void LoopStation::startFirstPass(int64_t late, int n) noexcept {
    clearAll();
    mFlags &= ~(kFlagMaxLength | kFlagNoMemory);
    mFlagsFromControl.fetch_and(~(kFlagRateCleared | kFlagNoMemory), rl);
    mGrid = mMetroOn.load(rl);
    if (mGrid) {
        // sul metronomo: la griglia parte adesso (il primo clic si deve sentire); il giro comincia sul battere, dopo la
        // battuta di conteggio se c'è; la chitarra arriva in ritardo della latenza andata e ritorno
        mGridBpm = mBpm.load(rl);
        mGridMeter = mMeter.load(rl);
        mPeriod = mRate * 60.0 / mGridBpm;
        mOrigin = mCountIn.load(rl) ? static_cast<double>(std::llround(mPeriod * mGridMeter)) : 0.0;
        mGridT = 0.0;
        mRec = -(static_cast<int64_t>(mOrigin) + mLatency.load(rl));
        mState = mOrigin > 0.0 ? kCountIn : kRec;
        if (mRec == 0) notePre(mBlockRing);
    } else {
        // libero: il giro comincia all'istante della pressione (late frame fa), preso dalla storia dell'ingresso
        const int64_t start = mBlockRing - late;
        notePre(start);
        mRec = 0;
        mState = kRec;
        for (int64_t i = 0; i < late; ++i) {
            if (mRec >= mBaseLimit) break;
            const size_t j = static_cast<size_t>(((start + i) % kRing + kRing) % kRing);
            float* d = mBuf[0].at(mRec);
            d[0] = mRing[2 * j];
            d[1] = mRing[2 * j + 1];
            ++mRec;
        }
    }
    (void)n;
}

void LoopStation::closeFirstPass(bool toStop, int64_t late, int n) noexcept {
    (void)n;
    if (mGrid) {
        const double bar = mPeriod * mGridMeter;
        const double now = mGridT - mOrigin;          // tempo d'uscita dall'inizio del giro, all'inizio del blocco
        const double y = std::max(0.0, now - static_cast<double>(late)); // ... all'istante della pressione
        const int64_t kbar = static_cast<int64_t>(std::floor(y / bar));
        const double phase = y - static_cast<double>(kbar) * bar;
        if (kbar >= 1 && phase <= 0.5 * bar) {
            // poco dopo una battuta: il giro finisce lì e il loop suona già dal punto in cui sarebbe
            mLen = std::llround(static_cast<double>(kbar) * bar);
            mNeedLayer.store(mLen, rl);
            mCloseLen = 0;
            if (toStop) {
                mState = kStopped;
                mPos = 0;
            } else {
                beginPlay(wrapPos(std::llround(now) - mLen, mLen));
            }
        } else {
            // altrimenti a fine battuta: si continua a registrare fin lì
            mLen = std::llround(static_cast<double>(kbar + 1) * bar);
            mNeedLayer.store(mLen, rl);
            mCloseLen = mLen;
            mCloseToStop = toStop;
        }
    } else {
        const int64_t minLen = static_cast<int64_t>(0.2 * mRate);
        late = std::min(late, std::max<int64_t>(0, mRec - minLen));
        const int64_t len = mRec - late;
        if (len < minLen) return; // pressione doppia per sbaglio: si continua a registrare
        mLen = len;
        mNeedLayer.store(mLen, rl);
        mCloseLen = 0;
        if (toStop) {
            mState = kStopped;
            mPos = 0;
        } else {
            beginPlay(wrapPos(late, mLen));
        }
    }
    if (!mBaseDone && mRec >= mLen && mLen > 0) {
        bakeBaseSeam();
        mBaseDone = true;
    }
}

void LoopStation::beginPlay(int64_t pos) noexcept {
    mState = kPlay;
    mPos = pos;
    mFadingOut = false;
    mClearing = false;
}

bool LoopStation::layersReady() const noexcept {
    return mLen > 0 && mLayerBlocks >= blocksFor(mLen);
}

void LoopStation::startLayer() noexcept {
    if (!layersReady()) {
        mPendingLayer = true; // i buffer dei layer arrivano fra poco (thread di servizio)
        return;
    }
    if (mMerge.active()) finishMerge();
    const int mode = mMode.load(rl);
    Layer L;
    L.buf = mLast.buf == 1 ? 2 : 1;
    L.replace = mode == kModeReplace;
    L.oneShot = mode != kModeOverdub;
    L.start = wrapPos(mPos - mLatency.load(rl), mLen);
    L.written = 0;
    L.tail = -1;
    mCur = L;
}

void LoopStation::endLayer() noexcept {
    if (!mCur.active()) return;
    if (mCur.written == 0) {
        mCur = Layer{};
        return;
    }
    if (mCur.tail < 0) mCur.tail = mFade;
}

void LoopStation::commitLayer() noexcept {
    if (mLast.active()) {
        if (!mLast.undone) {
            // l'ultimo layer si somma al loop poco alla volta: il nuovo prende il suo posto (annullabile)
            if (mMerge.active()) finishMerge();
            mMerge = mLast;
            mMerged = 0;
            ++mMergedCount;
        }
    }
    mLast = mCur;
    mLast.tail = -1;
    mLast.undone = false;
    mLastGain = 1.0f; // si sentiva già mentre lo si registrava
    mCur = Layer{};
}

void LoopStation::undoToggle() noexcept {
    if (mLast.active()) mLast.undone = !mLast.undone;
}

int64_t LoopStation::arcOf(const Layer& L) const noexcept {
    return std::min(L.written, mLen);
}

float LoopStation::layerAlpha(const Layer& L, int64_t k) const noexcept {
    if (L.written >= mLen) return 1.0f;
    const int64_t arc = L.written;
    float a = 1.0f;
    if (k < mFade) a = static_cast<float>(k) / static_cast<float>(mFade);
    if (arc - k <= mFade) a = std::min(a, static_cast<float>(arc - 1 - k) / static_cast<float>(mFade));
    return std::max(0.0f, a);
}

void LoopStation::mixLayer(const Layer& L, int64_t p, int64_t fromK, float g, float& l, float& r) const noexcept {
    const int64_t k = wrapPos(p - L.start, mLen);
    if (k < fromK || k >= arcOf(L)) return;
    const float* b = mBuf[L.buf].at(p);
    if (L.replace) {
        // dentro il suo tratto il layer prende il posto di ciò che c'era (ai bordi una dissolvenza incrociata)
        const float a = layerAlpha(L, k);
        l += g * (b[0] - a * l);
        r += g * (b[1] - a * r);
    } else {
        l += g * b[0];
        r += g * b[1];
    }
}

void LoopStation::sampleAt(int64_t p, const Layer& merge, int64_t merged, const Layer& last, float lastGain, float& l,
                           float& r) const noexcept {
    const float* mp = mBuf[0].at(p);
    l = mp[0];
    r = mp[1];
    if (merge.active()) mixLayer(merge, p, merged, 1.0f, l, r);
    if (last.active() && lastGain > 0.0f) mixLayer(last, p, 0, lastGain, l, r);
}

void LoopStation::finishMerge() noexcept {
    mergeSome(std::numeric_limits<int64_t>::max() / 4);
}

void LoopStation::mergeSome(int64_t budget) noexcept {
    if (!mMerge.active() || mLen <= 0) return;
    const int64_t arc = arcOf(mMerge);
    const int64_t end = std::min(arc, mMerged + budget);
    int64_t p = wrapPos(mMerge.start + mMerged, mLen);
    const bool rep = mMerge.replace;
    for (int64_t k = mMerged; k < end; ++k) {
        float* m = mBuf[0].at(p);
        const float* b = mBuf[mMerge.buf].at(p);
        if (rep) {
            const float a = layerAlpha(mMerge, k);
            m[0] += b[0] - a * m[0];
            m[1] += b[1] - a * m[1];
        } else {
            m[0] += b[0];
            m[1] += b[1];
        }
        if (++p == mLen) p = 0;
    }
    mMerged = end;
    if (mMerged >= arc) mMerge = Layer{};
}

void LoopStation::clearAll() noexcept {
    mState = kEmpty;
    mLen = 0;
    mPos = 0;
    mRec = 0;
    mBaseDone = false;
    mCloseLen = 0;
    mCloseToStop = false;
    mGrid = false;
    mGridT = 0.0;
    mOrigin = 0.0;
    mCur = Layer{};
    mLast = Layer{};
    mMerge = Layer{};
    mMerged = 0;
    mMergedCount = 0;
    mPendingLayer = false;
    mFadingOut = false;
    mClearing = false;
    mGain = 0.0f;
    mLastGain = 1.0f;
    mNeedLayer.store(0, rl);
    mFlags &= ~kFlagMaxLength;
}

void LoopStation::notePre(int64_t ringIndex) noexcept {
    // i mXfade frame prima di ringIndex (zeri se la storia non arriva fin lì)
    for (int i = 0; i < mXfade; ++i) {
        const int64_t idx = ringIndex - mXfade + i;
        float l = 0.0f, r = 0.0f;
        if (idx >= 0 && idx < mRingTotal && idx >= mRingTotal - kRing) {
            const size_t j = static_cast<size_t>(idx % kRing);
            l = mRing[2 * j];
            r = mRing[2 * j + 1];
        }
        mPre[static_cast<size_t>(2 * i)] = l;
        mPre[static_cast<size_t>(2 * i + 1)] = r;
    }
    mPreN = mXfade;
}

void LoopStation::bakeBaseSeam() noexcept {
    // giunzione del giro di base: la fine sfuma verso ciò che precedeva l'inizio (che continua senza salti nell'inizio)
    const int64_t x = std::min<int64_t>(mPreN, mLen / 4);
    if (x <= 0) return;
    // con la testina già dentro la dissolvenza (loop cortissimo, latenza enorme) si lascia com'è
    if (mState == kPlay && mPos >= mLen - x) return;
    for (int64_t j = 0; j < x; ++j) {
        const float g = static_cast<float>(j + 1) / static_cast<float>(x);
        float* d = mBuf[0].at(mLen - x + j);
        const size_t s = static_cast<size_t>(mPreN - x + j);
        d[0] = d[0] * (1.0f - g) + mPre[2 * s] * g;
        d[1] = d[1] * (1.0f - g) + mPre[2 * s + 1] * g;
    }
}

int LoopStation::framesToEvent(int m) const noexcept {
    int64_t e = m;
    switch (mState) {
    case kCountIn:
        e = std::min<int64_t>(e, static_cast<int64_t>(std::ceil(mOrigin - mGridT)));
        break;
    case kRec:
        if (mCloseLen > 0) e = std::min<int64_t>(e, static_cast<int64_t>(std::ceil(mOrigin + static_cast<double>(mCloseLen) - mGridT)));
        if (mLen == 0 && mRec >= 0) e = std::min<int64_t>(e, mBaseLimit - mRec);
        break;
    case kPlay:
        e = std::min<int64_t>(e, mLen - mPos);
        break;
    case kStopped:
        if (mFadingOut) e = std::min<int64_t>(e, mLen - mPos);
        break;
    default: break;
    }
    if (mRec < 0) e = std::min<int64_t>(e, -mRec); // l'inizio del giro (ciò che lo precede si fotografa lì)
    if (mLen > 0 && !mBaseDone && mRec >= 0) e = std::min<int64_t>(e, mLen - mRec);
    if (mCur.active()) {
        if (mCur.tail > 0) e = std::min<int64_t>(e, mCur.tail);
        else if (mCur.tail < 0 && mCur.oneShot) e = std::min<int64_t>(e, mLen - mCur.written);
    }
    return static_cast<int>(std::clamp<int64_t>(e, 1, m));
}

void LoopStation::handleEvents() noexcept {
    if (mState == kCountIn && mGridT >= mOrigin) mState = kRec;
    if (mState == kRec && mCloseLen > 0 && mGridT - mOrigin >= static_cast<double>(mCloseLen)) {
        mCloseLen = 0;
        if (mCloseToStop) {
            mState = kStopped;
            mPos = 0;
        } else {
            beginPlay(0);
        }
    }
    if (mLen > 0 && !mBaseDone && mRec >= mLen) {
        bakeBaseSeam();
        mBaseDone = true;
    }
    if (mState == kRec && mLen == 0 && mRec >= mBaseLimit && mRec > 0) {
        // lunghezza massima (o memoria finita): il giro si chiude da solo e suona
        mFlags |= kFlagMaxLength;
        if (mGrid) {
            const double bar = mPeriod * mGridMeter;
            const double now = mGridT - mOrigin;
            const int64_t kbar = std::max<int64_t>(1, static_cast<int64_t>(std::floor((now - static_cast<double>(mLatency.load(rl))) / bar)));
            mLen = std::min<int64_t>(mRec, std::llround(static_cast<double>(kbar) * bar));
            mNeedLayer.store(mLen, rl);
            beginPlay(wrapPos(std::llround(now) - mLen, mLen));
        } else {
            mLen = mRec;
            mNeedLayer.store(mLen, rl);
            beginPlay(0);
        }
        if (mRec >= mLen) {
            bakeBaseSeam();
            mBaseDone = true;
        }
    }
    if (mCur.active()) {
        if (mCur.tail < 0 && mCur.oneShot && mCur.written >= mLen) mCur.tail = mFade;
        if (mCur.tail == 0) commitLayer();
    }
    if (mFadingOut && mGain <= 0.0f) {
        mFadingOut = false;
        mPos = 0;
        if (mClearing) clearAll();
    }
}

void LoopStation::writeBase(const float* inL, const float* inR, int off, int m) noexcept {
    for (int i = 0; i < m; ++i) {
        if (mRec >= 0 && (mLen == 0 || mRec < mLen)) {
            if (mRec == 0) notePre(mBlockRing + off + i);
            if (mRec < mBaseLimit) {
                float* d = mBuf[0].at(mRec);
                d[0] = inL[off + i];
                d[1] = inR[off + i];
            }
        }
        ++mRec;
    }
}

void LoopStation::writeLayer(const float* inL, const float* inR, int off, int m) noexcept {
    Layer& L = mCur;
    Buf& b = mBuf[L.buf];
    int64_t pos = wrapPos(L.start + L.written, mLen);
    for (int i = 0; i < m; ++i) {
        const int64_t w = L.written;
        float g = 1.0f;
        if (w < mFade) g = static_cast<float>(w) / static_cast<float>(mFade);
        if (L.tail > 0) {
            g = std::min(g, static_cast<float>(L.tail - 1) / static_cast<float>(mFade));
            --L.tail;
        }
        float* d = b.at(pos);
        const float l = inL[off + i] * g, r = inR[off + i] * g;
        if (w < mLen) {
            d[0] = l;
            d[1] = r;
        } else {
            d[0] += l;
            d[1] += r;
        }
        ++L.written;
        if (++pos == mLen) pos = 0;
        if (L.tail == 0) break; // la dissolvenza d'uscita è finita: il layer si chiude (framesToEvent ha tagliato qui)
    }
}

void LoopStation::addClicksGrid(double t0, int m, int off, Clicks& clicks) const noexcept {
    if (mPeriod <= 0.0) return;
    int64_t k = std::max<int64_t>(0, static_cast<int64_t>(std::floor(t0 / mPeriod)) - 1);
    for (;; ++k) {
        const double b = static_cast<double>(k) * mPeriod;
        if (b < t0) continue;
        if (b >= t0 + m) break;
        const int at = std::clamp(static_cast<int>(std::llround(b - t0)), 0, m - 1);
        clicks.add(off + at, k % mGridMeter == 0);
    }
}

void LoopStation::addClicksLoop(int64_t p0, int m, int off, Clicks& clicks) const noexcept {
    if (mPeriod <= 0.0) return;
    const int64_t beats = std::llround(static_cast<double>(mLen) / mPeriod);
    int64_t k = std::max<int64_t>(0, static_cast<int64_t>(std::floor(static_cast<double>(p0) / mPeriod)) - 1);
    for (; k < beats; ++k) {
        const int64_t b = std::llround(static_cast<double>(k) * mPeriod);
        if (b < p0) continue;
        if (b >= p0 + m) break;
        clicks.add(off + static_cast<int>(b - p0), k % mGridMeter == 0);
    }
}

void LoopStation::renderSegment(const float* inL, const float* inR, float* outL, float* outR, int off, int m,
                                Clicks& clicks) noexcept {
    float* oL = outL + off;
    float* oR = outR + off;
    const bool playing = mState == kPlay || (mState == kStopped && mFadingOut);
    if (!playing) {
        std::memset(oL, 0, sizeof(float) * static_cast<size_t>(m));
        std::memset(oR, 0, sizeof(float) * static_cast<size_t>(m));
    }

    // clic: sulla griglia mentre si conta e si registra il primo giro, poi sulle posizioni del loop
    if (mGrid && (mState == kCountIn || mState == kRec)) {
        addClicksGrid(mGridT, m, off, clicks);
        mClicking = true;
    } else if (mGrid && mState == kPlay && mClickOn) {
        addClicksLoop(mPos, m, off, clicks);
        mClicking = true;
    }

    // registrazione del giro di base (anche la coda dopo la chiusura, sul metronomo)
    if (mState == kCountIn || mState == kRec || (mLen > 0 && !mBaseDone)) writeBase(inL, inR, off, m);

    if (playing) {
        // la riproduzione legge prima di scrivere il layer: ciò che si registra adesso si sente dal giro dopo
        // Sostituisci: il loop tace finché il layer non è chiuso (anche durante la sua dissolvenza d'uscita)
        const bool muted = mState != kPlay || mClearing || (mCur.active() && mCur.replace);
        const float up = 1.0f / static_cast<float>(mStartFade);
        const float down = 1.0f / static_cast<float>(mXfade);
        const float lastTarget = mLast.active() && !mLast.undone ? 1.0f : 0.0f;
        int64_t p = mPos;
        const bool curAdd = mCur.active() && !mCur.replace;
        for (int i = 0; i < m; ++i) {
            mGain = muted ? std::max(0.0f, mGain - down) : std::min(1.0f, mGain + up);
            mLastGain = mLastGain < lastTarget ? std::min(lastTarget, mLastGain + down) : std::max(lastTarget, mLastGain - down);
            float l = 0.0f, r = 0.0f;
            if (mGain > 0.0f) {
                sampleAt(p, mMerge, mMerged, mLast, mLastGain, l, r);
                if (curAdd) {
                    const int64_t k = wrapPos(p - mCur.start, mLen);
                    if (k < mCur.written) {
                        const float* b = mBuf[mCur.buf].at(p);
                        l += b[0];
                        r += b[1];
                    }
                }
            }
            oL[i] = l * mGain;
            oR[i] = r * mGain;
            if (++p == mLen) p = 0;
        }
        mPos = p;
    }

    if (mCur.active() && mLen > 0) writeLayer(inL, inR, off, m);

    if (mState == kCountIn || mState == kRec) mGridT += m;
}

void LoopStation::publish() noexcept {
    mPubState.store(mClearing ? kEmpty : mState, rl);
    mPubLen.store(mLen, rl);
    mPubPos.store(mState == kRec || mState == kCountIn ? std::max<int64_t>(0, mRec) : mPos, rl);
    mPubRec.store(std::max<int64_t>(0, mRec), rl);
    int64_t closing = 0;
    if (mState == kRec && mCloseLen > 0) closing = std::max<int64_t>(0, std::llround(mOrigin + static_cast<double>(mCloseLen) - mGridT));
    mPubClosing.store(closing, rl);
    mPubLayers.store(mMergedCount + (mLast.active() && !mLast.undone ? 1 : 0), rl);
    mPubUndo.store(mLast.active() ? (mLast.undone ? 2 : 1) : 0, rl);
    int recording = 0;
    if (mCur.active() && mCur.tail < 0) recording = mCur.replace ? 3 : (mCur.oneShot ? 2 : 1);
    else if (mPendingLayer) recording = mMode.load(rl) == kModeReplace ? 3 : (mMode.load(rl) == kModeOnePass ? 2 : 1);
    mPubRecording.store(recording, rl);
    mPubLayerFrames.store(mCur.active() ? std::min(mCur.written, mLen) : 0, rl);
    int countIn = 0;
    if (mState == kCountIn && mPeriod > 0.0) countIn = std::max(1, mGridMeter - static_cast<int>(std::floor(mGridT / mPeriod)));
    mPubCountIn.store(countIn, rl);
    if (mGrid && mPeriod > 0.0) {
        const double bar = mPeriod * mGridMeter;
        mPubBars.store(mLen > 0 ? static_cast<int>(std::llround(static_cast<double>(mLen) / bar)) : 0, rl);
        mPubBpm.store(mGridBpm, rl);
        mPubMeter.store(mGridMeter, rl);
        double t = -1.0;
        if (mState == kCountIn) t = mGridT;
        else if (mState == kRec) t = mGridT - mOrigin;
        else if (mState == kPlay) t = static_cast<double>(mPos);
        mPubBeat.store(t >= 0.0 ? static_cast<int>(static_cast<int64_t>(std::floor(t / mPeriod)) % mGridMeter) : -1, rl);
    } else {
        mPubBars.store(0, rl);
        mPubBpm.store(0.0, rl);
        mPubMeter.store(mMeter.load(rl), rl);
        mPubBeat.store(-1, rl);
    }
    int flags = mFlags;
    if (mPendingLayer) flags |= kFlagOverdubWaiting;
    mPubFlags.store(flags, rl);
    mPubIn.store(std::max(mPubIn.load(rl), mInPeak), rl);
    mPubOut.store(std::max(mPubOut.load(rl), mOutPeak), rl);
    mInPeak = 0.0f;
    mOutPeak = 0.0f;
    mPubClicking.store(mClicking, rl);
}

} // namespace engine

// BackingPlayer.cpp — vedi BackingPlayer.h
#include "BackingPlayer.h"

#include <algorithm>
#include <cstring>
#include <chrono>
#include <cmath>
#include <thread>

#include "signalsmith-stretch.h"
#include "../dsp/DspCommon.h"

namespace player {

namespace {
constexpr double kFadeSeconds = 0.006;   // dissolvenza su salti/pausa
constexpr double kXfadeSeconds = 0.010;  // crossfade sulla giunzione del loop
constexpr double kMinLoopSeconds = 0.05;

/// Vista planare per Signalsmith (buffer[c][i]).
struct Planar {
    float* ch[2];
    float* operator[](int c) const noexcept { return ch[c]; }
};
} // namespace

BackingPlayer::BackingPlayer() = default;

BackingPlayer::~BackingPlayer() {
    delete mPending.exchange(nullptr);
    delete mRetired.exchange(nullptr);
    if (mLoading != mActive) delete mLoading;
    delete mActive;
}

void BackingPlayer::prepare(double sampleRate, int maxBlock) {
    std::lock_guard<std::mutex> lock(mMutex);
    mRate = sampleRate;
    mMaxBlock = std::max(64, maxBlock);
    mFadeStep = static_cast<float>(1.0 / (kFadeSeconds * sampleRate));

    // Lo stretcher lavora alla frequenza del motore; splitComputation distribuisce il calcolo FFT
    // su più callback (niente picchi di CPU che disturberebbero la catena chitarra).
    if (!mStretch) mStretch = std::make_unique<Stretch>();
    mStretch->presetDefault(2, static_cast<float>(sampleRate), true);

    // Dimensioni massime: rapporto file/uscita fino a 192k/44.1k, velocità fino a 1.5x.
    const double maxRatio = kMaxSpeed * 192000.0 / 44100.0;
    const size_t inMax = static_cast<size_t>(std::ceil(kSubBlock * maxRatio)) + 8;
    const size_t seekLen = static_cast<size_t>(mStretch->seekLength());
    const size_t srcMax = std::max(inMax + SincResampler::kTaps + 8, seekLen);
    mSrcL.assign(srcMax, 0.0f); mSrcR.assign(srcMax, 0.0f);
    mInL.assign(std::max(inMax, seekLen), 0.0f); mInR.assign(std::max(inMax, seekLen), 0.0f);
    mOutL.assign(kSubBlock, 0.0f); mOutR.assign(kSubBlock, 0.0f);

    // Pre-riscaldamento: i buffer interni di seek()/process() vengono allocati qui, non nel thread audio.
    Planar in{{mInL.data(), mInR.data()}}, out{{mOutL.data(), mOutR.data()}};
    mStretch->reset();
    mStretch->seek(in, static_cast<int>(seekLen), 1.0);
    for (int i = 0; i < 64; ++i) mStretch->process(in, static_cast<int>(inMax - 8), out, kSubBlock);
    mStretch->setTransposeSemitones(1.0f);
    mStretch->setTransposeSemitones(0.0f);
    mStretch->reset();

    if (mActive) mActive->resampler.design(mActive->sampleRate(), mRate);
    if (mLoading && mLoading != mActive) mLoading->resampler.design(mLoading->sampleRate(), mRate);
    mAppliedSemis = 1e9f; mAppliedSpeed = -1.0f; mAppliedSrcRate = 0.0;
    // Dopo un riavvio la riproduzione riparte dalla posizione corrente, in pausa.
    mPendingJump = -1;
    mPhase = Phase::Idle;
    mGain = 0.0f;
    mStretchMode = false;
    mPubPlaying = false;
}

void BackingPlayer::collectRetired() {
    delete mRetired.exchange(nullptr, std::memory_order_acq_rel);
}

void BackingPlayer::install(std::unique_ptr<TrackBuffer> track, bool audioRunning) {
    std::lock_guard<std::mutex> lock(mMutex);
    collectRetired();
    TrackBuffer* t = track.release();
    if (t) t->resampler.design(t->sampleRate(), mRate); // prima della pubblicazione al thread audio
    mPlayCmd.store(false, std::memory_order_relaxed);
    mSeekCmd.store(-1, std::memory_order_relaxed);
    mLoopOn.store(false, std::memory_order_relaxed);
    mLoopVersion.fetch_add(1, std::memory_order_relaxed);
    mPubPos.store(0, std::memory_order_relaxed);
    mPubAtEnd = false;

    if (audioRunning) {
        // Scambio lock-free: il thread audio prende mPending all'inizio della prossima callback.
        delete mPending.exchange(t, std::memory_order_acq_rel);
        const auto deadline = std::chrono::steady_clock::now() + std::chrono::seconds(1);
        while (mPending.load(std::memory_order_acquire) != nullptr && std::chrono::steady_clock::now() < deadline)
            std::this_thread::sleep_for(std::chrono::milliseconds(2));
        TrackBuffer* still = mPending.exchange(nullptr, std::memory_order_acq_rel);
        if (still) {
            // La callback non è partita (motore in arresto): scambio diretto.
            delete mActive;
            mActive = still;
            mPos = 0.0; mReadPos = 0; mPhase = Phase::Idle; mGain = 0.0f; mPendingJump = -1;
        }
        collectRetired();
    } else {
        delete mActive;
        mActive = t;
        mPos = 0.0; mReadPos = 0; mPhase = Phase::Idle; mGain = 0.0f; mPendingJump = -1;
        mStretchMode = false;
    }
    mLoading = t;
}

bool BackingPlayer::append(const int16_t* stereo, int64_t frames) {
    std::lock_guard<std::mutex> lock(mMutex);
    return mLoading ? mLoading->append(stereo, frames) : false;
}

void BackingPlayer::finish() {
    std::lock_guard<std::mutex> lock(mMutex);
    if (mLoading) mLoading->finish();
}

void BackingPlayer::seekSeconds(double s) noexcept {
    std::lock_guard<std::mutex> lock(mMutex);
    if (!mLoading) return;
    const int64_t f = static_cast<int64_t>(std::max(0.0, s) * mLoading->sampleRate());
    mSeekCmd.store(f, std::memory_order_release);
    mPubPos.store(f, std::memory_order_relaxed); // risposta immediata dell'interfaccia
    mPubAtEnd = false;
}

void BackingPlayer::setLoop(double aSec, double bSec, bool enabled) noexcept {
    std::lock_guard<std::mutex> lock(mMutex);
    const double sr = mLoading ? mLoading->sampleRate() : mRate;
    if (bSec < aSec) std::swap(aSec, bSec);
    mLoopA.store(static_cast<int64_t>(std::max(0.0, aSec) * sr), std::memory_order_relaxed);
    mLoopB.store(static_cast<int64_t>(std::max(0.0, bSec) * sr), std::memory_order_relaxed);
    mLoopOn.store(enabled && (bSec - aSec) >= kMinLoopSeconds, std::memory_order_relaxed);
    mLoopVersion.fetch_add(1, std::memory_order_release);
}

void BackingPlayer::setVolumeDb(float db) noexcept {
    mVolume.store(db <= -60.0f ? 0.0f : std::pow(10.0f, db / 20.0f), std::memory_order_relaxed);
}

void BackingPlayer::getState(double* out, int n) const noexcept {
    double s[kNumPlayerState] = {};
    {
        std::lock_guard<std::mutex> lock(mMutex);
        if (mLoading) {
            const double sr = mLoading->sampleRate();
            s[kPsPosition] = static_cast<double>(mPubPos.load(std::memory_order_relaxed)) / sr;
            s[kPsDuration] = static_cast<double>(mLoading->ready()) / sr;
            s[kPsComplete] = mLoading->complete() ? 1.0 : 0.0;
            s[kPsSourceRate] = sr;
            s[kPsLoaded] = 1.0;
        }
    }
    s[kPsPlaying] = mPubPlaying.load(std::memory_order_relaxed) ? 1.0 : 0.0;
    s[kPsStretchActive] = mPubStretch.load(std::memory_order_relaxed) ? 1.0 : 0.0;
    s[kPsAtEnd] = mPubAtEnd.load(std::memory_order_relaxed) ? 1.0 : 0.0;
    s[kPsBuffering] = mPubBuffering.load(std::memory_order_relaxed) ? 1.0 : 0.0;
    s[kPsLoopCount] = static_cast<double>(mPubLoops.load(std::memory_order_relaxed));
    for (int i = 0; i < std::min(n, static_cast<int>(kNumPlayerState)); ++i) out[i] = s[i];
}

// =====================================================================================================
// Thread audio
// =====================================================================================================

bool BackingPlayer::wantStretch() const noexcept {
    const float semis = mSemitones.load(std::memory_order_relaxed);
    const float speed = mSpeed.load(std::memory_order_relaxed);
    return std::fabs(semis) > 0.005f || std::fabs(speed - 1.0f) > 0.001f;
}

void BackingPlayer::updateStretchParams(bool force) noexcept {
    const float semis = std::clamp(mSemitones.load(std::memory_order_relaxed), -kMaxSemitones, kMaxSemitones);
    const float speed = std::clamp(mSpeed.load(std::memory_order_relaxed), kMinSpeed, kMaxSpeed);
    const double src = mActive->sampleRate();
    if (!force && semis == mAppliedSemis && speed == mAppliedSpeed && src == mAppliedSrcRate) return;
    mAppliedSemis = semis; mAppliedSpeed = speed; mAppliedSrcRate = src;
    mRatio = static_cast<double>(speed) * src / mRate;
    // Lo stretcher conserva la frequenza "per campione": con file e motore a frequenze diverse
    // si compensa con la trasposizione (src/mRate), poi si aggiungono i semitoni richiesti.
    const double factor = std::pow(2.0, semis / 12.0) * src / mRate;
    mStretch->setTransposeFactor(static_cast<float>(factor));
}

/// Campione alla posizione logica q: oltre B (loop attivo) la posizione si ripiega in [A,B) e negli
/// ultimi mXfade frame prima di B il segnale sfuma verso quello che precede A (giunzione senza click).
inline void BackingPlayer::readLogical(int64_t q, float& l, float& r) const noexcept {
    if (mLoop && q >= mB) q = mA + (q - mA) % (mB - mA);
    const int64_t ready = mActive->ready();
    auto raw = [&](int64_t p, float& a, float& b) {
        if (p < 0 || p >= ready) { a = b = 0.0f; return; }
        mActive->frame(p, a, b);
    };
    if (mLoop && mXfade > 0 && q >= mB - mXfade) {
        const float w = (static_cast<float>(q - (mB - mXfade)) + 0.5f) / static_cast<float>(mXfade);
        float l1, r1, l2, r2;
        raw(q, l1, r1);
        raw(q - (mB - mA), l2, r2);
        l = l1 + w * (l2 - l1);
        r = r1 + w * (r2 - r1);
        return;
    }
    raw(q, l, r);
}

void BackingPlayer::readRange(int64_t start, int count, float* l, float* r) const noexcept {
    for (int i = 0; i < count; ++i) readLogical(start + i, l[i], r[i]);
}

int64_t BackingPlayer::audiblePosition() const noexcept {
    if (!mStretchMode) return static_cast<int64_t>(mPos);
    // Lo stretcher è "avanti" di inputLatency in ingresso e "indietro" di outputLatency in uscita.
    // Durante il silenzio iniziale dopo un salto la posizione udibile è il punto di arrivo.
    if (mPhase == Phase::Mute) return mJumpTarget;
    int64_t p = mReadPos - mStretch->inputLatency() -
                static_cast<int64_t>(static_cast<double>(mStretch->outputLatency()) * mRatio);
    if (mLoop && p < mA && mReadPos >= mA && mReadPos < mA + (mReadPos - p)) p += (mB - mA);
    return std::max<int64_t>(0, p);
}

void BackingPlayer::jumpTo(int64_t target) noexcept {
    target = std::max<int64_t>(0, target);
    mJumpTarget = target;
    mAudPos = static_cast<double>(target);
    mAudAboveA = mLoop && target > mA; // partendo da A (o da prima) il primo campione su A è l'inizio di un giro
    mAtEndFlag = false;
    mStretchMode = wantStretch();
    if (mStretchMode) {
        updateStretchParams(true);
        // Ingresso fino a target + inputLatency: il "tempo di elaborazione" coincide con target.
        // L'uscita dei primi outputLatency frame contiene ancora il materiale precedente: la si scarta.
        const int len = mStretch->seekLength();
        const int64_t end = target + mStretch->inputLatency();
        readRange(end - len, len, mInL.data(), mInR.data());
        Planar in{{mInL.data(), mInR.data()}};
        mStretch->reset();
        mStretch->seek(in, len, mRatio);
        mReadPos = end;
        mInAcc = 0.0;
        mMuteLeft = mStretch->outputLatency();
    } else {
        mPos = static_cast<double>(target);
        mMuteLeft = 0;
    }
}

void BackingPlayer::renderPlain(float* outL, float* outR, int n) noexcept {
    const double src = mActive->sampleRate();
    if (src == mRate) { // stessa frequenza: copia diretta
        const int64_t p = static_cast<int64_t>(mPos);
        readRange(p, n, outL, outR);
        mPos = static_cast<double>(p + n);
        return;
    }
    const double step = src / mRate;
    const int64_t base = static_cast<int64_t>(std::floor(mPos)) - (SincResampler::kHalf - 1);
    const double endPos = mPos + step * (n - 1);
    const int count = static_cast<int>(static_cast<int64_t>(std::floor(endPos)) + SincResampler::kHalf - base + 1);
    readRange(base, count, mSrcL.data(), mSrcR.data());
    double x = mPos;
    for (int i = 0; i < n; ++i, x += step) {
        const double fl = std::floor(x);
        const int off = static_cast<int>(static_cast<int64_t>(fl) - (SincResampler::kHalf - 1) - base);
        const float frac = static_cast<float>(x - fl);
        outL[i] = mActive->resampler.interpolate(&mSrcL[static_cast<size_t>(off)], frac);
        outR[i] = mActive->resampler.interpolate(&mSrcR[static_cast<size_t>(off)], frac);
    }
    mPos += step * n;
}

void BackingPlayer::renderStretch(float* outL, float* outR, int n) noexcept {
    updateStretchParams(false);
    mInAcc += mRatio * n;
    const int inN = static_cast<int>(mInAcc);
    mInAcc -= inN;
    readRange(mReadPos, inN, mInL.data(), mInR.data());
    mReadPos += inN;
    Planar in{{mInL.data(), mInR.data()}}, out{{outL, outR}};
    mStretch->process(in, inN, out, n);
}

void BackingPlayer::renderBlock(float* outL, float* outR, int n) noexcept {
    if (mStretchMode) renderStretch(outL, outR, n);
    else renderPlain(outL, outR, n);
    // Ripiega le posizioni nel loop (la lettura logica è già periodica oltre B)
    if (mLoop) {
        const int64_t len = mB - mA;
        if (mStretchMode) { while (mReadPos >= mB) { mReadPos -= len; ++mLoops; } }
        else { while (mPos >= static_cast<double>(mB)) { mPos -= static_cast<double>(len); ++mLoops; } }
        mPubLoops.store(mLoops, std::memory_order_relaxed);
    }
}

void BackingPlayer::process(float* L, float* R, int n, float* baseL, float* baseR) noexcept {
    if (baseL && baseR) { std::memset(baseL, 0, sizeof(float) * n); std::memset(baseR, 0, sizeof(float) * n); }
    mMarkAt = -1;
    mClicks.clear();
    mFollowing = false;
    const bool beatsOn = mBeats.begin();
    struct EndBeats { engine::BeatList& b; bool on; ~EndBeats() { if (on) b.end(); } } endBeats{mBeats, beatsOn};
    // 1) Nuovo brano?
    if (TrackBuffer* p = mPending.exchange(nullptr, std::memory_order_acq_rel)) {
        TrackBuffer* old = mActive;
        mActive = p;
        // Lo slot dei ritirati è vuoto: il thread di controllo lo svuota prima e dopo ogni install.
        if (old) mRetired.store(old, std::memory_order_release);
        mPos = 0.0; mReadPos = 0; mPhase = Phase::Idle; mGain = 0.0f; mPendingJump = -1;
        mStretchMode = false; mAppliedSrcRate = 0.0; mAtEndFlag = false;
    }
    TrackBuffer* t = mActive;
    if (!t) { mPubPlaying.store(false, std::memory_order_relaxed); return; }

    // 2) Loop
    const uint32_t lv = mLoopVersion.load(std::memory_order_acquire);
    bool loopChanged = false;
    if (lv != mSeenLoopVersion) {
        mSeenLoopVersion = lv;
        loopChanged = true;
        mLoop = mLoopOn.load(std::memory_order_relaxed);
        mA = mLoopA.load(std::memory_order_relaxed);
        mB = mLoopB.load(std::memory_order_relaxed);
        if (mB - mA < 2) mLoop = false;
        mXfade = std::min<int64_t>({static_cast<int64_t>(kXfadeSeconds * t->sampleRate()), mA, (mB - mA) / 2});
        mAudAboveA = mAudPos > static_cast<double>(mA);
    }

    // 3) Comandi
    const int64_t seek = mSeekCmd.exchange(-1, std::memory_order_acq_rel);
    if (seek >= 0) mPendingJump = seek;
    const int64_t here = audiblePosition();
    if (loopChanged && mLoop && mPendingJump < 0 && (here >= mB || (mStretchMode && mReadPos >= mB)))
        mPendingJump = mA; // loop attivato con la testina oltre B: torna ad A
    const bool wantPlay = mPlayCmd.load(std::memory_order_relaxed);
    const bool modeChange = (mPhase != Phase::Idle) && (wantStretch() != mStretchMode);
    if (modeChange && mPendingJump < 0) mPendingJump = here;

    // 4) Macchina a stati
    const bool needSilence = mPendingJump >= 0 || !wantPlay;
    if (needSilence && (mPhase == Phase::Playing || mPhase == Phase::FadeIn)) mPhase = Phase::FadeOut;
    if (mPhase == Phase::FadeOut && mGain <= 0.0f) mPhase = Phase::Idle;
    if (mPhase == Phase::Mute && needSilence) mPhase = Phase::Idle;
    if (mPhase == Phase::Idle) {
        if (wantPlay) {
            if (mAtEndFlag && mPendingJump < 0) mPendingJump = 0; // play alla fine: ricomincia
            jumpTo(mPendingJump >= 0 ? mPendingJump : here);
            mPendingJump = -1;
            mPhase = mMuteLeft > 0 ? Phase::Mute : Phase::FadeIn;
        } else if (mPendingJump >= 0) {
            // In pausa: sposta solo la testina (lo stretcher viene posizionato al prossimo play)
            mStretchMode = false;
            mPos = static_cast<double>(mPendingJump);
            mPendingJump = -1;
            mAtEndFlag = false;
        }
    }

    // 5) Fine brano / attesa decodifica
    const int64_t ready = t->ready();
    const bool complete = t->complete();
    const int64_t lookAhead = mStretchMode ? (mReadPos + static_cast<int64_t>(mRatio * n) + 2)
                                           : static_cast<int64_t>(mPos + (t->sampleRate() / mRate) * n) + SincResampler::kHalf;
    const bool loopReady = mLoop && mB <= ready; // il loop è tutto decodificato
    const bool buffering = !complete && lookAhead > ready && !loopReady;
    mPubBuffering.store(buffering && mPhase != Phase::Idle, std::memory_order_relaxed);
    if (complete && mPhase != Phase::Idle && !(mLoop && audiblePosition() < mB) && audiblePosition() >= ready) {
        mAtEndFlag = true;
        mPlayCmd.store(false, std::memory_order_relaxed);
        mPhase = Phase::Idle;
        mGain = 0.0f;
        mPos = static_cast<double>(ready);
        mStretchMode = false;
    }
    mPubAtEnd.store(mAtEndFlag, std::memory_order_relaxed);

    const float vol = mVolume.load(std::memory_order_relaxed);
    if (mPhase == Phase::Idle || buffering) {
        mVolCurrent = vol;
        mPubPlaying.store(mPhase != Phase::Idle, std::memory_order_relaxed);
        mPubStretch.store(mStretchMode, std::memory_order_relaxed);
        if (mPhase == Phase::Idle) mPubPos.store(audiblePosition(), std::memory_order_relaxed);
        return;
    }

    // 6) Rendering in sotto-blocchi
    float peak = 0.0f;
    int done = 0;
    while (done < n) {
        const int m = std::min(n - done, kSubBlock);
        float* oL = mOutL.data();
        float* oR = mOutR.data();
        renderBlock(oL, oR, m);

        const float vInc = (vol - mVolCurrent) / static_cast<float>(m);
        // quanto avanza (in frame del file) ciò che si sente a ogni campione d'uscita
        const double adv = mStretchMode ? mRatio : t->sampleRate() / mRate;
        const double invSrc = 1.0 / t->sampleRate();
        const double beatStep = 4.0 * adv * invSrc + 1e-6;
        mFollowing = beatsOn;
        for (int i = 0; i < m; ++i) {
            if (mPhase != Phase::Mute) {
                if (mLoop && mAudPos >= static_cast<double>(mB)) {
                    mAudPos -= static_cast<double>(mB - mA);
                    mAudAboveA = true;
                    if (mMarkAt < 0) mMarkAt = done + i;
                } else if (mLoop && !mAudAboveA && mAudPos >= static_cast<double>(mA)) {
                    mAudAboveA = true;
                    if (mMarkAt < 0) mMarkAt = done + i;
                }
                if (beatsOn) mBeats.step(mAudPos * invSrc, beatStep, done + i, mClicks); // il metronomo sui battiti che si sentono
                mAudPos += adv;
            }
            // inviluppo: silenzio iniziale (stretch), dissolvenze
            float g;
            if (mPhase == Phase::Mute) {
                g = 0.0f;
                if (--mMuteLeft <= 0) { mMuteLeft = 0; mPhase = Phase::FadeIn; }
            } else if (mPhase == Phase::FadeIn) {
                mGain += mFadeStep;
                if (mGain >= 1.0f) { mGain = 1.0f; mPhase = Phase::Playing; }
                g = mGain;
            } else if (mPhase == Phase::FadeOut) {
                mGain -= mFadeStep;
                if (mGain <= 0.0f) mGain = 0.0f;
                g = mGain;
            } else {
                g = 1.0f;
            }
            mVolCurrent += vInc;
            g *= mVolCurrent;
            const float l = oL[i] * g, r = oR[i] * g;
            peak = std::max(peak, std::max(std::fabs(l), std::fabs(r)));
            if (baseL) { baseL[done + i] = l; baseR[done + i] = r; }
            L[done + i] = dsp::safetyClip(L[done + i] + l);
            R[done + i] = dsp::safetyClip(R[done + i] + r);
        }
        done += m;
    }
    if (mPhase == Phase::FadeOut && mGain <= 0.0f) mPhase = Phase::Idle;

    mPubPos.store(audiblePosition(), std::memory_order_relaxed);
    mPubPlaying.store(true, std::memory_order_relaxed);
    mPubStretch.store(mStretchMode, std::memory_order_relaxed);
    if (peak > mPeak.load(std::memory_order_relaxed)) mPeak.store(peak, std::memory_order_relaxed);
}

} // namespace player

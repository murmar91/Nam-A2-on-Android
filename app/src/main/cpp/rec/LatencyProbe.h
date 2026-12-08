// LatencyProbe.h — misura del ritardo reale uscita → ingresso (round-trip) con un collegamento di prova:
// l'uscita emette brevi clic, l'ingresso li riceve (cavo dall'uscita cuffie all'ingresso della scheda, oppure
// il microfono vicino all'altoparlante). Il ritardo misurato, in frame del motore, è proprio quello da
// togliere alle take registrate su una base: la chitarra arriva tardi di quanto ci mette il suono a uscire e
// a rientrare.
//
// Tutto nel thread audio, senza allocazioni: start() e i risultati via atomics.
#pragma once

#include <algorithm>
#include <atomic>
#include <cmath>
#include <cstdint>

namespace rec {

class LatencyProbe {
public:
    static constexpr int kClicks = 8;

    enum Status : int { kIdle = 0, kRunning = 1, kDone = 2, kFailed = 3 };

    // ---- qualsiasi thread ----
    void start() noexcept { mStartCmd.store(true, std::memory_order_release); }
    void cancel() noexcept { mCancelCmd.store(true, std::memory_order_release); }
    bool active() const noexcept { return mStatus.load(std::memory_order_relaxed) == kRunning || mStartCmd.load(std::memory_order_relaxed); }
    int status() const noexcept { return mStatus.load(std::memory_order_relaxed); }
    /// Mediana dei ritardi misurati (frame), clic ricevuti, dispersione (frame fra minimo e massimo).
    int64_t resultFrames() const noexcept { return mResult.load(std::memory_order_relaxed); }
    int detected() const noexcept { return mDetected.load(std::memory_order_relaxed); }
    int64_t spread() const noexcept { return mSpread.load(std::memory_order_relaxed); }

    // ---- thread audio ----
    /// in: ingresso mono dal vivo; L/R: uscita (sovrascritta con i clic finché la misura è in corso).
    /// Ritorna true se la misura è attiva (il chiamante non mette altro in uscita).
    bool process(const float* in, float* L, float* R, int n, double sampleRate) noexcept {
        if (mCancelCmd.exchange(false, std::memory_order_acq_rel) && mStatus.load() == kRunning) mStatus.store(kIdle);
        if (mStartCmd.exchange(false, std::memory_order_acq_rel)) begin(sampleRate);
        if (mStatus.load(std::memory_order_relaxed) != kRunning) return false;
        for (int i = 0; i < n; ++i) {
            const int64_t t = mTime + i;
            // uscita: clic = 1,5 ms di seno a 2 kHz con inviluppo Hann
            float y = 0.0f;
            const int64_t k = (t - mLead) / mPeriod, ph = (t - mLead) % mPeriod;
            if (t >= mLead && k < kClicks && ph < mClickLen) y = mTmpl[ph];
            L[i] = R[i] = y;
            // ingresso: rumore di fondo prima del primo clic, poi la prima soglia superata dopo ogni clic
            const float x = in[i];
            mHist[static_cast<size_t>(t) & kHistMask] = x;
            const float a = std::fabs(x);
            if (t < mLead) {
                if (t > mLead / 4) { mNoise += a * a; ++mNoiseN; }
            } else if (k < kClicks) {
                if (mThreshold < 0.0f) {
                    const float rms = mNoiseN > 0 ? std::sqrt(mNoise / static_cast<float>(mNoiseN)) : 0.0f;
                    mThreshold = std::max(0.02f, 8.0f * rms);
                }
                if (mPending < 0 && !mGot[k] && a > mThreshold && ph < mPeriod - 2 * mClickLen) {
                    mPending = static_cast<int>(k);
                    mCross = t;
                }
            }
            // la soglia dice "più o meno qui": la posizione esatta è il massimo della correlazione con il clic
            if (mPending >= 0 && t >= mCross + mClickLen + 8) {
                float best = -1.0f;
                int64_t bestTau = mCross;
                for (int64_t tau = mCross - mClickLen - 8; tau <= mCross + 8; ++tau) {
                    float c = 0.0f;
                    for (int64_t j = 0; j < mClickLen; ++j) c += mHist[static_cast<size_t>(tau + j) & kHistMask] * mTmpl[j];
                    c = std::fabs(c); // anche con la fase invertita
                    if (c > best) { best = c; bestTau = tau; }
                }
                mGot[mPending] = true;
                mDelay[mPending] = bestTau - (mLead + static_cast<int64_t>(mPending) * mPeriod);
                mPending = -1;
            }
        }
        mTime += n;
        if (mTime >= mLead + static_cast<int64_t>(kClicks) * mPeriod + mClickLen + 16 && mPending < 0) finish();
        return true;
    }

private:
    void begin(double sr) noexcept {
        mRate = static_cast<float>(sr);
        mTime = 0;
        mLead = static_cast<int64_t>(0.4 * sr);
        mPeriod = static_cast<int64_t>(0.5 * sr);   // fino a 500 ms di ritardo misurabile
        mClickLen = std::clamp<int64_t>(static_cast<int64_t>(0.0015 * sr), 16, kMaxClick);
        for (int64_t j = 0; j < mClickLen; ++j) {
            const float w = 0.5f - 0.5f * std::cos(6.2831853f * static_cast<float>(j) / static_cast<float>(mClickLen));
            mTmpl[j] = 0.5f * w * std::sin(6.2831853f * 2000.0f * static_cast<float>(j) / mRate);
        }
        for (float& h : mHist) h = 0.0f;
        mPending = -1;
        mNoise = 0.0f; mNoiseN = 0; mThreshold = -1.0f;
        for (int i = 0; i < kClicks; ++i) { mGot[i] = false; mDelay[i] = 0; }
        mDetected.store(0);
        mStatus.store(kRunning);
    }
    void finish() noexcept {
        int64_t d[kClicks];
        int m = 0;
        for (int i = 0; i < kClicks; ++i) if (mGot[i]) d[m++] = mDelay[i];
        mDetected.store(m);
        if (m < kClicks / 2) { mStatus.store(kFailed); return; }
        for (int i = 1; i < m; ++i) { // al più kClicks valori: ordinamento per inserzione (std::sort qui fa dare a GCC un falso allarme)
            const int64_t v = d[i];
            int j = i - 1;
            while (j >= 0 && d[j] > v) { d[j + 1] = d[j]; --j; }
            d[j + 1] = v;
        }
        mResult.store(d[m / 2]);
        mSpread.store(d[m - 1] - d[0]);
        // misure sparse = probabilmente rumore o rimbalzi: meglio dirlo che dare un numero sbagliato
        mStatus.store(d[m - 1] - d[0] > static_cast<int64_t>(0.004 * mRate) ? kFailed : kDone);
    }

    static constexpr int64_t kMaxClick = 240;
    static constexpr size_t kHistMask = 1023;
    float mTmpl[kMaxClick] = {};
    float mHist[kHistMask + 1] = {};
    int mPending = -1;
    int64_t mCross = 0;
    std::atomic<bool> mStartCmd{false}, mCancelCmd{false};
    std::atomic<int> mStatus{kIdle}, mDetected{0};
    std::atomic<int64_t> mResult{0}, mSpread{0};
    float mRate = 48000.0f;
    int64_t mTime = 0, mLead = 0, mPeriod = 1, mClickLen = 1;
    float mNoise = 0.0f, mThreshold = -1.0f;
    int64_t mNoiseN = 0;
    bool mGot[kClicks] = {};
    int64_t mDelay[kClicks] = {};
};

} // namespace rec

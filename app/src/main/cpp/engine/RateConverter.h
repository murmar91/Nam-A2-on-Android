// RateConverter.h — conversione di frequenza a rapporto fisso fra uno stream e il motore (thread audio: niente lock,
// niente malloc dopo prepare()).
//
// Perché serve. Su Android 14+ AAudio può aprire uno stream MMAP a una frequenza diversa da quella della scheda e
// convertire da solo (S24 + Zoom H4n o Tascam US-20x20 a 44,1 kHz: la scheda resta a 48 kHz, l'uscita viene convertita
// da AAudio e l'ingresso da Oboe). Con quella conversione il suono gracchiava, senza buchi né xrun misurabili. Il motore
// ora apre gli stream alla frequenza vera della scheda e, se l'utente ha scelto un'altra frequenza, converte qui: un solo
// filtro per verso, nostro, provato su PC (tests/host/bridge_tests.cpp).
//
// Come. Polifase esatto: il rapporto è razionale (44100/48000 = 147/160), la posizione avanza con numeratore e
// denominatore interi (nessun errore che si accumula), ogni fase ha la sua riga di coefficienti (sinc con finestra di
// Kaiser, 32 tap, taglio al 94 % della Nyquist più bassa: niente aliasing scendendo di frequenza). Ritardo: kHalf
// campioni d'ingresso (0,33 ms a 48 kHz).
#pragma once

#include <algorithm>
#include <cmath>
#include <cstdint>
#include <cstring>
#include <numeric>
#include <vector>

namespace engine {

class RateConverter {
public:
    static constexpr int kHalf = 16;
    static constexpr int kTaps = 2 * kHalf;
    static constexpr int kMaxChannels = 2;
    static constexpr int kMaxPhases = 1024;
    static constexpr double kMaxRatio = 2.0; // oltre (es. 96 -> 44,1 kHz) 32 tap non bastano: non si converte

    /// Vero se la conversione [inRate] -> [outRate] è gestita (anche quando le frequenze coincidono: nessuna conversione).
    static bool supported(int inRate, int outRate) {
        if (inRate <= 0 || outRate <= 0) return false;
        if (inRate == outRate) return true;
        const double r = static_cast<double>(inRate) / outRate;
        return r <= kMaxRatio && r >= 1.0 / kMaxRatio && outRate / std::gcd(inRate, outRate) <= kMaxPhases;
    }

    /// Thread di controllo (alloca). [maxIn]: massimo di frame d'ingresso per process(). Con frequenze uguali il
    /// convertitore resta spento (active() == false). Restituisce false se il rapporto non è gestito.
    bool prepare(int inRate, int outRate, int channels, int maxIn) {
        mActive = false;
        mInRate = inRate;
        mOutRate = outRate;
        if (!supported(inRate, outRate)) return false;
        if (inRate == outRate) return true;
        const int g = std::gcd(inRate, outRate);
        mNum = inRate / g; // frame d'ingresso per frame d'uscita = mNum / mDen
        mDen = outRate / g;
        mChannels = std::clamp(channels, 1, kMaxChannels);
        design(static_cast<double>(outRate) / inRate);
        mCapFrames = std::max(maxIn, 64) + 2 * kTaps;
        for (int c = 0; c < mChannels; ++c) mBuf[c].assign(static_cast<size_t>(mCapFrames), 0.0f);
        reset();
        mActive = true;
        return true;
    }

    bool active() const noexcept { return mActive; }
    int inRate() const noexcept { return mInRate; }
    int outRate() const noexcept { return mOutRate; }
    /// Ritardo aggiunto, in secondi.
    double delaySeconds() const noexcept { return mActive ? static_cast<double>(kHalf) / mInRate : 0.0; }

    /// Thread audio: storia azzerata (il primo campione d'uscita è centrato sul primo d'ingresso che arriverà).
    void reset() noexcept {
        for (int c = 0; c < mChannels; ++c) std::fill(mBuf[c].begin(), mBuf[c].end(), 0.0f);
        mCount = kHalf - 1; // zeri prima del primo campione vero
        mWhole = kHalf - 1;
        mPhase = 0;
    }

    /// Frame d'ingresso che mancano per poter produrre [nOut] frame d'uscita (0 se bastano quelli già ricevuti).
    int inputNeeded(int nOut) const noexcept {
        if (!mActive) return std::max(0, nOut); // nessuna conversione: un frame per frame
        if (nOut <= 0) return 0;
        const int64_t last = mWhole + (static_cast<int64_t>(mPhase) + static_cast<int64_t>(nOut - 1) * mNum) / mDen;
        const int64_t need = last + kHalf + 1 - mCount;
        return need > 0 ? static_cast<int>(need) : 0;
    }

    /// Thread audio. Aggiunge [nIn] frame (un puntatore per canale) e produce fino a [maxOut] frame d'uscita.
    /// Restituisce i frame prodotti. L'ingresso non ancora usato resta nella storia per la chiamata successiva.
    int process(const float* const* in, int nIn, float* const* out, int maxOut) noexcept {
        if (!mActive) return 0;
        int produced = 0, used = 0;
        for (;;) {
            // spazio nel buffer: si accoda quanto ci sta
            const int room = mCapFrames - mCount;
            const int take = std::min(room, nIn - used);
            if (take > 0) {
                for (int c = 0; c < mChannels; ++c) std::memcpy(&mBuf[c][static_cast<size_t>(mCount)], in[c] + used, sizeof(float) * take);
                mCount += take;
                used += take;
            }
            // uscite finché i campioni bastano
            while (produced < maxOut && mWhole + kHalf < mCount) {
                const float* h = &mTable[static_cast<size_t>(mPhase) * kTaps];
                const int s0 = mWhole - (kHalf - 1);
                for (int c = 0; c < mChannels; ++c) {
                    const float* x = &mBuf[c][static_cast<size_t>(s0)];
                    float acc = 0.0f;
                    for (int k = 0; k < kTaps; ++k) acc += x[k] * h[k];
                    out[c][produced] = acc;
                }
                ++produced;
                mPhase += mNum;
                mWhole += mPhase / mDen;
                mPhase %= mDen;
            }
            compact();
            if (used >= nIn) break;
            if (produced >= maxOut && mCount >= mCapFrames) break; // uscita piena e buffer pieno: il resto si perde (mai a regime)
        }
        return produced;
    }

private:
    /// Tiene solo la storia che serve ancora (kHalf - 1 campioni prima del prossimo centro).
    void compact() noexcept {
        const int drop = std::min(mWhole - (kHalf - 1), mCount);
        if (drop <= 0) return;
        for (int c = 0; c < mChannels; ++c) {
            float* b = mBuf[c].data();
            std::memmove(b, b + drop, sizeof(float) * static_cast<size_t>(mCount - drop));
        }
        mCount -= drop;
        mWhole -= drop;
    }

    /// Una riga di kTaps coefficienti per ciascuna delle mDen fasi. [outOverIn]: rapporto delle frequenze.
    void design(double outOverIn) {
        constexpr double beta = 7.5;
        const double fc = 0.47 * std::min(1.0, outOverIn); // taglio in cicli per campione d'ingresso (0,5 = Nyquist)
        mTable.assign(static_cast<size_t>(mDen) * kTaps, 0.0f);
        for (int p = 0; p < mDen; ++p) {
            const double frac = static_cast<double>(p) / mDen;
            double h[kTaps];
            double sum = 0.0;
            for (int k = 0; k < kTaps; ++k) {
                const double x = static_cast<double>(k - (kHalf - 1)) - frac; // distanza dal punto da calcolare
                const double a = 2.0 * fc * x;
                const double sinc = std::fabs(a) < 1e-12 ? 1.0 : std::sin(M_PI * a) / (M_PI * a);
                const double t = x / kHalf;
                const double w = std::fabs(t) >= 1.0 ? 0.0 : besselI0(beta * std::sqrt(1.0 - t * t)) / besselI0(beta);
                h[k] = sinc * w;
                sum += h[k];
            }
            float* row = &mTable[static_cast<size_t>(p) * kTaps];
            for (int k = 0; k < kTaps; ++k) row[k] = static_cast<float>(h[k] / sum); // guadagno in continua = 1
        }
    }

    static double besselI0(double x) {
        double sum = 1.0, term = 1.0;
        const double q = x * x / 4.0;
        for (int k = 1; k < 64; ++k) {
            term *= q / (static_cast<double>(k) * k);
            sum += term;
            if (term < sum * 1e-17) break;
        }
        return sum;
    }

    bool mActive = false;
    int mInRate = 0, mOutRate = 0;
    int mNum = 1, mDen = 1;
    int mChannels = 1;
    int mCapFrames = 0;
    std::vector<float> mBuf[kMaxChannels];
    std::vector<float> mTable;
    int mCount = 0;  // campioni nel buffer (indice relativo all'inizio del buffer)
    int mWhole = 0;  // parte intera della posizione del prossimo frame d'uscita (indice nel buffer)
    int mPhase = 0;  // parte frazionaria, in unità di 1/mDen
};

} // namespace engine

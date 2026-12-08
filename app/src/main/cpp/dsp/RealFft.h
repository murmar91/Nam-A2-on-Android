// RealFft.h — FFT di un segnale reale di N campioni (N potenza di 2) con una FFT complessa di N/2 punti.
//
//  * forward: X[k] = Σ x[n] e^{-i2πkn/N}, k = 0..N/2 (non scalata).
//  * inverse: dai bin 0..N/2 (spettro hermitiano) torna x con la scala 1/N: inverse(forward(x)) = x.
//  * Tavole precalcolate in init() (thread di controllo); forward/inverse senza allocazioni (thread audio).
//  * La FFT complessa è radix-2 iterativa con le rotazioni di ogni stadio contigue in memoria.
#pragma once

#include <cmath>
#include <utility>
#include <vector>

namespace dsp {

class RealFft {
public:
    void init(int n) {
        mN = n;
        mH = n / 2;
        mZr.assign(mH, 0.0f);
        mZi.assign(mH, 0.0f);
        // inversione dei bit per la FFT complessa di mH punti
        int bits = 0;
        while ((1 << bits) < mH) ++bits;
        mRev.assign(mH, 0);
        for (int i = 0; i < mH; ++i) {
            int r = 0;
            for (int b = 0; b < bits; ++b) if (i & (1 << b)) r |= 1 << (bits - 1 - b);
            mRev[i] = r;
        }
        // rotazioni per stadio: per lo stadio di lunghezza len servono len/2 valori e^{-i2πk/len}
        mTwR.clear(); mTwI.clear(); mStage.clear();
        for (int len = 2; len <= mH; len <<= 1) {
            mStage.push_back(static_cast<int>(mTwR.size()));
            for (int k = 0; k < len / 2; ++k) {
                const double a = -2.0 * 3.14159265358979323846 * k / len;
                mTwR.push_back(static_cast<float>(std::cos(a)));
                mTwI.push_back(static_cast<float>(std::sin(a)));
            }
        }
        // rotazioni della ricomposizione reale: e^{-i2πk/N}, k = 0..N/2
        mPr.assign(mH + 1, 0.0f);
        mPi.assign(mH + 1, 0.0f);
        for (int k = 0; k <= mH; ++k) {
            const double a = -2.0 * 3.14159265358979323846 * k / n;
            mPr[k] = static_cast<float>(std::cos(a));
            mPi[k] = static_cast<float>(std::sin(a));
        }
    }

    int size() const noexcept { return mN; }

    /// x: N campioni → re/im: N/2 + 1 bin.
    void forward(const float* x, float* re, float* im) noexcept {
        float* zr = mZr.data();
        float* zi = mZi.data();
        for (int i = 0; i < mH; ++i) { zr[i] = x[2 * i]; zi[i] = x[2 * i + 1]; }
        complexFft(zr, zi, false);
        // X[k] = Fe[k] + W^k Fo[k], Fe = (Z[k] + conj Z[h-k]) / 2, Fo = (Z[k] - conj Z[h-k]) / 2i
        re[0] = zr[0] + zi[0]; im[0] = 0.0f;
        re[mH] = zr[0] - zi[0]; im[mH] = 0.0f;
        for (int k = 1; k < mH; ++k) {
            const float ar = zr[k], ai = zi[k], br = zr[mH - k], bi = -zi[mH - k]; // b = conj Z[h-k]
            const float er = 0.5f * (ar + br), ei = 0.5f * (ai + bi);
            // (a - b) / 2i = (ai - bi)/2 - i (ar - br)/2
            const float orr = 0.5f * (ai - bi), oi = -0.5f * (ar - br);
            const float wr = mPr[k], wi = mPi[k];
            re[k] = er + (orr * wr - oi * wi);
            im[k] = ei + (orr * wi + oi * wr);
        }
    }

    /// re/im: N/2 + 1 bin (im[0] e im[N/2] ignorati) → x: N campioni, scala 1/N.
    void inverse(const float* re, const float* im, float* x) noexcept {
        float* zr = mZr.data();
        float* zi = mZi.data();
        // Fe = (X[k] + conj X[h-k]) / 2, Fo = W^-k (X[k] - conj X[h-k]) / 2, Z = Fe + i Fo
        for (int k = 0; k < mH; ++k) {
            const float ar = re[k], ai = k == 0 ? 0.0f : im[k];
            const float br = re[mH - k], bi = (k == 0) ? 0.0f : -im[mH - k];
            const float er = 0.5f * (ar + br), ei = 0.5f * (ai + bi);
            const float dr = 0.5f * (ar - br), di = 0.5f * (ai - bi);
            const float wr = mPr[k], wi = -mPi[k]; // W^-k
            const float orr = dr * wr - di * wi, oi = dr * wi + di * wr;
            zr[k] = er - oi;
            zi[k] = ei + orr;
        }
        complexFft(zr, zi, true);
        const float s = 1.0f / static_cast<float>(mH);
        for (int i = 0; i < mH; ++i) { x[2 * i] = zr[i] * s; x[2 * i + 1] = zi[i] * s; }
    }

private:
    void complexFft(float* re, float* im, bool inverse) noexcept {
        for (int i = 0; i < mH; ++i) {
            const int j = mRev[i];
            if (j > i) { std::swap(re[i], re[j]); std::swap(im[i], im[j]); }
        }
        const float sgn = inverse ? -1.0f : 1.0f;
        int st = 0;
        for (int len = 2; len <= mH; len <<= 1, ++st) {
            const int half = len >> 1;
            const float* twr = mTwR.data() + mStage[st];
            const float* twi = mTwI.data() + mStage[st];
            for (int base = 0; base < mH; base += len) {
                float* ar = re + base;
                float* ai = im + base;
                float* br = ar + half;
                float* bi = ai + half;
                for (int k = 0; k < half; ++k) {
                    const float wr = twr[k], wi = sgn * twi[k];
                    const float tr = br[k] * wr - bi[k] * wi;
                    const float ti = br[k] * wi + bi[k] * wr;
                    br[k] = ar[k] - tr; bi[k] = ai[k] - ti;
                    ar[k] += tr;        ai[k] += ti;
                }
            }
        }
    }

    int mN = 0, mH = 0;
    std::vector<float> mZr, mZi, mTwR, mTwI, mPr, mPi;
    std::vector<int> mRev, mStage;
};

} // namespace dsp

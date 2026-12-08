// Convolver.h — convoluzione a partizioni (IR mono) per i cabinet.
//
//  * Zero latenza: la prima partizione (kB campioni) si calcola nel tempo, campione per campione; le altre con FFT
//    (overlap-save) e arrivano già pronte quando servono, perché dipendono solo da blocchi di ingresso completi.
//  * Nessuna allocazione e nessun lock in process(): tutto si alloca in setIr() (thread di controllo).
//  * Costo: ~kB moltiplicazioni per campione + (partizioni × kB+1) prodotti complessi ogni kB campioni.
//    Un cabinet da 100 ms a 48 kHz sono 38 partizioni: trascurabile.
//  * Nessuna dipendenza da Android: provato anche sul PC (tests/host/ir_tests.cpp).
#pragma once

#include <algorithm>
#include <cmath>
#include <cstring>
#include <vector>

namespace dsp {

/// FFT complessa radix-2 in place, dimensione fissa (potenza di 2). Tavole precalcolate nel costruttore.
class Fft {
public:
    explicit Fft(int n = 2) { init(n); }
    void init(int n) {
        mN = n;
        mCos.assign(n / 2, 0.0f);
        mSin.assign(n / 2, 0.0f);
        for (int i = 0; i < n / 2; ++i) {
            const double a = -2.0 * 3.14159265358979323846 * i / n;
            mCos[i] = static_cast<float>(std::cos(a));
            mSin[i] = static_cast<float>(std::sin(a));
        }
        mRev.assign(n, 0);
        int bits = 0;
        while ((1 << bits) < n) ++bits;
        for (int i = 0; i < n; ++i) {
            int r = 0;
            for (int b = 0; b < bits; ++b) if (i & (1 << b)) r |= 1 << (bits - 1 - b);
            mRev[i] = r;
        }
    }
    int size() const { return mN; }

    /// Trasformata diretta (inverse=false) o inversa NON scalata (inverse=true: l'utente divide per N).
    void transform(float* re, float* im, bool inverse) const noexcept {
        for (int i = 0; i < mN; ++i) {
            const int j = mRev[i];
            if (j > i) { std::swap(re[i], re[j]); std::swap(im[i], im[j]); }
        }
        const float sgn = inverse ? -1.0f : 1.0f;
        for (int len = 2; len <= mN; len <<= 1) {
            const int half = len >> 1, step = mN / len;
            for (int base = 0; base < mN; base += len) {
                for (int k = 0; k < half; ++k) {
                    const float wr = mCos[k * step], wi = sgn * mSin[k * step];
                    const int a = base + k, b = a + half;
                    const float tr = re[b] * wr - im[b] * wi;
                    const float ti = re[b] * wi + im[b] * wr;
                    re[b] = re[a] - tr; im[b] = im[a] - ti;
                    re[a] += tr;        im[a] += ti;
                }
            }
        }
    }

private:
    int mN = 0;
    std::vector<float> mCos, mSin;
    std::vector<int> mRev;
};

class PartitionedConvolver {
public:
    /// Dimensione di una partizione = latenza algoritmica della parte FFT (coperta dalla prima partizione diretta).
    static constexpr int kB = 128;
    static constexpr int kN = 2 * kB; // dimensione FFT

    PartitionedConvolver() : mFft(kN) {}

    /// Thread di controllo: imposta la risposta all'impulso (len ≥ 1). Alloca tutto qui.
    void setIr(const float* h, int len) {
        if (len < 1) { h = nullptr; len = 0; }
        mLen = len;
        mParts = std::max(1, (len + kB - 1) / kB);
        mH0Rev.assign(kB, 0.0f);
        for (int m = 0; m < kB; ++m) {
            const int k = kB - 1 - m; // tap k in posizione invertita, così il prodotto scalare è contiguo
            mH0Rev[m] = (h && k < len) ? h[k] : 0.0f;
        }
        const int far = mParts - 1; // partizioni nel dominio della frequenza (1..P-1)
        mBins = kB + 1;
        mHf.assign(static_cast<size_t>(far) * 2 * mBins, 0.0f);
        mFdl.assign(static_cast<size_t>(far) * 2 * mBins, 0.0f);
        mAccRe.assign(kN, 0.0f);
        mAccIm.assign(kN, 0.0f);
        mXRe.assign(kN, 0.0f);
        mXIm.assign(kN, 0.0f);
        std::vector<float> re(kN), im(kN);
        for (int p = 1; p < mParts; ++p) {
            std::fill(re.begin(), re.end(), 0.0f);
            std::fill(im.begin(), im.end(), 0.0f);
            for (int i = 0; i < kB; ++i) {
                const int k = p * kB + i;
                re[i] = (h && k < len) ? h[k] : 0.0f;
            }
            mFft.transform(re.data(), im.data(), false);
            float* dst = mHf.data() + static_cast<size_t>(p - 1) * 2 * mBins;
            std::memcpy(dst, re.data(), sizeof(float) * mBins);
            std::memcpy(dst + mBins, im.data(), sizeof(float) * mBins);
        }
        mHist.assign(kB - 1 + kB, 0.0f);
        mIn.assign(kN, 0.0f);
        mLate.assign(kB, 0.0f);
        reset();
    }

    int length() const { return mLen; }
    int partitions() const { return mParts; }
    bool ready() const { return mLen > 0; }

    /// Azzera la memoria del filtro (non alloca). Da usare quando il filtro riparte dopo una pausa.
    void reset() noexcept {
        std::fill(mHist.begin(), mHist.end(), 0.0f);
        std::fill(mIn.begin(), mIn.end(), 0.0f);
        std::fill(mLate.begin(), mLate.end(), 0.0f);
        std::fill(mFdl.begin(), mFdl.end(), 0.0f);
        mPos = 0;
        mFdlNewest = 0;
    }

    /// Thread audio. in e out possono coincidere; n qualsiasi.
    void process(const float* in, float* out, int n) noexcept {
        if (mLen <= 0) { if (in != out) std::memcpy(out, in, sizeof(float) * n); return; }
        int done = 0;
        while (done < n) {
            const int piece = (mParts > 1) ? std::min(n - done, kB - mPos) : std::min(n - done, kB);
            // storia lineare: [ultimi kB-1 campioni | nuovi campioni]
            float* xh = mHist.data();
            std::memcpy(xh + (kB - 1), in + done, sizeof(float) * piece);
            const float* h = mH0Rev.data();
            for (int j = 0; j < piece; ++j) {
                // 4 somme parziali: il compilatore le vettorizza anche senza -ffast-math
                float a0 = 0.0f, a1 = 0.0f, a2 = 0.0f, a3 = 0.0f;
                const float* x = xh + j;
                for (int m = 0; m < kB; m += 4) {
                    a0 += h[m] * x[m];         a1 += h[m + 1] * x[m + 1];
                    a2 += h[m + 2] * x[m + 2]; a3 += h[m + 3] * x[m + 3];
                }
                out[done + j] = ((a0 + a1) + (a2 + a3)) + (mParts > 1 ? mLate[mPos + j] : 0.0f);
            }
            if (mParts > 1) std::memcpy(mIn.data() + kB + mPos, xh + (kB - 1), sizeof(float) * piece);
            std::memmove(xh, xh + piece, sizeof(float) * (kB - 1));
            done += piece;
            if (mParts > 1) {
                mPos += piece;
                if (mPos == kB) blockDone();
            }
        }
    }

private:
    /// Un blocco di ingresso è completo: lo si trasforma e si prepara la parte FFT del blocco di uscita seguente.
    void blockDone() noexcept {
        std::memcpy(mXRe.data(), mIn.data(), sizeof(float) * kN);
        std::fill(mXIm.begin(), mXIm.end(), 0.0f);
        mFft.transform(mXRe.data(), mXIm.data(), false);
        const int far = mParts - 1;
        mFdlNewest = (mFdlNewest + 1) % far;
        float* slot = mFdl.data() + static_cast<size_t>(mFdlNewest) * 2 * mBins;
        std::memcpy(slot, mXRe.data(), sizeof(float) * mBins);
        std::memcpy(slot + mBins, mXIm.data(), sizeof(float) * mBins);
        std::memcpy(mIn.data(), mIn.data() + kB, sizeof(float) * kB); // il blocco appena finito diventa il "precedente"

        float* ar = mAccRe.data();
        float* ai = mAccIm.data();
        std::fill(ar, ar + mBins, 0.0f);
        std::fill(ai, ai + mBins, 0.0f);
        for (int p = 1; p <= far; ++p) {
            const float* H = mHf.data() + static_cast<size_t>(p - 1) * 2 * mBins;
            const int s = ((mFdlNewest - (p - 1)) % far + far) % far;
            const float* X = mFdl.data() + static_cast<size_t>(s) * 2 * mBins;
            const float *hr = H, *hi = H + mBins, *xr = X, *xi = X + mBins;
            for (int b = 0; b < mBins; ++b) {
                ar[b] += hr[b] * xr[b] - hi[b] * xi[b];
                ai[b] += hr[b] * xi[b] + hi[b] * xr[b];
            }
        }
        // spettro completo per simmetria coniugata, poi trasformata inversa
        for (int b = 1; b < kB; ++b) { ar[kN - b] = ar[b]; ai[kN - b] = -ai[b]; }
        mFft.transform(ar, ai, true);
        const float scale = 1.0f / static_cast<float>(kN);
        for (int i = 0; i < kB; ++i) mLate[i] = ar[kB + i] * scale;
        mPos = 0;
    }

    Fft mFft;
    int mLen = 0, mParts = 1, mBins = kB + 1;
    int mPos = 0, mFdlNewest = 0;
    std::vector<float> mH0Rev, mHf, mFdl, mAccRe, mAccIm, mXRe, mXIm, mHist, mIn, mLate;
};

} // namespace dsp

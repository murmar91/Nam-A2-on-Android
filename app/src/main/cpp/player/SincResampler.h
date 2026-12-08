// SincResampler.h — interpolatore sinc finestrato (Kaiser) a tabella, per convertire la frequenza del
// brano (es. 44.1 kHz) in quella del motore (es. 48 kHz) quando pitch e velocità sono neutri.
// 48 tap, 256 fasi interpolate linearmente: SNR ~90 dB in banda, aliasing < -80 dB anche da 96 kHz.
#pragma once

#include <cmath>
#include <vector>

namespace player {

class SincResampler {
public:
    static constexpr int kTaps = 48;
    static constexpr int kHalf = kTaps / 2;
    static constexpr int kPhases = 256;

    /// Prepara la tabella per il rapporto sorgente/uscita (thread di controllo: alloca).
    void design(double srcRate, double dstRate) {
        // In decimazione il taglio scende alla Nyquist di uscita; margine per la banda di transizione.
        const double fc = 0.91 * std::min(1.0, dstRate / srcRate);
        const double beta = 8.6;
        mTable.assign(static_cast<size_t>(kPhases + 1) * kTaps, 0.0f);
        for (int ph = 0; ph <= kPhases; ++ph) {
            const double frac = static_cast<double>(ph) / kPhases;
            double sum = 0.0;
            float* row = &mTable[static_cast<size_t>(ph) * kTaps];
            for (int k = 0; k < kTaps; ++k) {
                const double x = static_cast<double>(k - kHalf + 1) - frac; // distanza dal punto da interpolare
                const double sinc = (std::fabs(x) < 1e-9) ? 1.0 : std::sin(M_PI * fc * x) / (M_PI * fc * x);
                const double t = x / static_cast<double>(kHalf);
                const double w = (std::fabs(t) >= 1.0) ? 0.0 : besselI0(beta * std::sqrt(1.0 - t * t)) / besselI0(beta);
                const double h = fc * sinc * w;
                row[k] = static_cast<float>(h);
                sum += h;
            }
            for (int k = 0; k < kTaps; ++k) row[k] = static_cast<float>(row[k] / sum); // guadagno DC = 1
        }
    }

    bool ready() const noexcept { return !mTable.empty(); }

    /// Interpola src[] (allineato in modo che src[0] sia il primo tap) con frazione frac in [0,1).
    inline float interpolate(const float* src, float frac) const noexcept {
        const float fp = frac * kPhases;
        int ip = static_cast<int>(fp);
        if (ip >= kPhases) ip = kPhases - 1;
        const float t = fp - static_cast<float>(ip);
        const float* a = &mTable[static_cast<size_t>(ip) * kTaps];
        const float* b = a + kTaps;
        float acc = 0.0f;
        for (int k = 0; k < kTaps; ++k) acc += src[k] * (a[k] + t * (b[k] - a[k]));
        return acc;
    }

private:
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

    std::vector<float> mTable;
};

} // namespace player

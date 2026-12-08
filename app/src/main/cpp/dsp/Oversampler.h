// Oversampler.h — sovracampionamento 4x (2 stadi 2x) con filtri half-band IIR polifase ellittici.
// Struttura allpass polifase (Valenzuela–Constantinides), la stessa usata da HIIR (L. de Soras).
// Coefficienti calcolati con il nostro generatore e verificati (tests/host: risposta e aliasing):
//   stadio 1 (fs -> 2fs): 10 coefficienti, banda di transizione 0.04, stopband < -118 dB
//   stadio 2 (2fs -> 4fs): 4 coefficienti, banda di transizione 0.255, stopband < -118 dB
// Serve alle distorsioni: senza, le armoniche oltre Nyquist si ripiegano nell'udibile (aliasing).
#pragma once

#include <vector>
#include "DspCommon.h"

namespace dsp {

template <int NC>
class HalfbandUp {
public:
    explicit HalfbandUp(const float (&c)[NC]) { for (int i = 0; i < NC; ++i) coef[i] = c[i]; clear(); }
    void clear() noexcept { for (int i = 0; i < NC; ++i) x[i] = y[i] = 0.0f; }
    /// 1 campione in ingresso -> 2 in uscita
    inline void process(float in, float& out0, float& out1) noexcept {
        float s0 = in, s1 = in;
        for (int i = 0; i + 1 < NC; i += 2) {
            const float t0 = (s0 - y[i]) * coef[i] + x[i];
            const float t1 = (s1 - y[i + 1]) * coef[i + 1] + x[i + 1];
            x[i] = s0; x[i + 1] = s1; y[i] = t0; y[i + 1] = t1;
            s0 = t0; s1 = t1;
        }
        if (NC & 1) {
            const int l = NC - 1;
            const float t0 = (s0 - y[l]) * coef[l] + x[l];
            x[l] = s0; y[l] = t0; s0 = t0;
        }
        out0 = s0; out1 = s1;
    }
private:
    float coef[NC]; float x[NC]; float y[NC];
};

template <int NC>
class HalfbandDown {
public:
    explicit HalfbandDown(const float (&c)[NC]) { for (int i = 0; i < NC; ++i) coef[i] = c[i]; clear(); }
    void clear() noexcept { for (int i = 0; i < NC; ++i) x[i] = y[i] = 0.0f; }
    /// 2 campioni in ingresso -> 1 in uscita
    inline float process(float in0, float in1) noexcept {
        float s0 = in1, s1 = in0;
        for (int i = 0; i + 1 < NC; i += 2) {
            const float t0 = (s0 - y[i]) * coef[i] + x[i];
            const float t1 = (s1 - y[i + 1]) * coef[i + 1] + x[i + 1];
            x[i] = s0; x[i + 1] = s1; y[i] = t0; y[i + 1] = t1;
            s0 = t0; s1 = t1;
        }
        if (NC & 1) {
            const int l = NC - 1;
            const float t0 = (s0 - y[l]) * coef[l] + x[l];
            x[l] = s0; y[l] = t0; s0 = t0;
        }
        return 0.5f * (s0 + s1);
    }
private:
    float coef[NC]; float x[NC]; float y[NC];
};

inline constexpr float kHb1[10] = {0.026872582f, 0.102119798f, 0.211864580f, 0.338965308f, 0.468227653f,
                                   0.589412495f, 0.697778131f, 0.793131253f, 0.878509053f, 0.959212530f};
inline constexpr float kHb2[4] = {0.041893992f, 0.168903482f, 0.390560773f, 0.743895748f};

/// Oversampling 4x: upsample(n) -> buffer di 4n campioni da elaborare -> downsample(n).
class Oversampler4x {
public:
    /// Ritardo di gruppo di upsample + downsample, in campioni alla frequenza nativa: misurato 5,0 fino a 4 kHz
    /// (sale oltre: 5,7 a 8 kHz). Serve a riallineare il segnale diretto quando si mescola con quello elaborato.
    static constexpr int kLatency = 5;

    Oversampler4x() : up1(kHb1), up2a(kHb2), down1(kHb1), down2(kHb2) {}

    void prepare(int maxBlock) { os.assign(static_cast<size_t>(maxBlock) * 4, 0.0f); clear(); }
    void clear() noexcept { up1.clear(); up2a.clear(); down1.clear(); down2.clear(); }

    float* upsample(const float* in, int n) noexcept {
        float* o = os.data();
        for (int i = 0; i < n; ++i) {
            float a, b;
            up1.process(in[i], a, b);
            up2a.process(a, o[4 * i + 0], o[4 * i + 1]);
            up2a.process(b, o[4 * i + 2], o[4 * i + 3]);
        }
        return o;
    }

    void downsample(float* out, int n) noexcept {
        const float* o = os.data();
        for (int i = 0; i < n; ++i) {
            const float a = down2.process(o[4 * i + 0], o[4 * i + 1]);
            const float b = down2.process(o[4 * i + 2], o[4 * i + 3]);
            out[i] = down1.process(a, b);
        }
    }

private:
    // Lo stadio 2 di upsampling elabora i due campioni intermedi in sequenza con lo stesso stato:
    // è corretto perché è un filtro unico che gira a 2fs.
    HalfbandUp<10> up1;
    HalfbandUp<4> up2a;
    HalfbandDown<10> down1;
    HalfbandDown<4> down2;
    std::vector<float> os;
};

} // namespace dsp

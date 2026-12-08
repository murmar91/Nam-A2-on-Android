// DspCommon.h — utility DSP condivise (header-only, real-time safe).
#pragma once

#include <algorithm>
#include <cmath>
#include <cstddef>
#include <cstdint>
#include <cstring>

namespace dsp {

constexpr float kPi = 3.14159265358979323846f;

inline float dbToGain(float db) noexcept { return std::exp(db * 0.11512925464970229f); } // ln(10)/20
inline float gainToDb(float g) noexcept { return 20.0f * std::log10(std::max(g, 1.0e-9f)); }

/// Coefficiente one-pole per una costante di tempo in millisecondi.
inline float onePoleCoef(float ms, float sampleRate) noexcept {
    if (ms <= 0.0f) return 0.0f;
    return std::exp(-1.0f / (0.001f * ms * sampleRate));
}

/// Rampa lineare per blocco: elimina lo "zipper noise" sui guadagni senza costo per-campione di exp().
struct GainRamp {
    float current = 1.0f;
    float target = 1.0f;

    void reset(float v) noexcept { current = target = v; }
    void setTarget(float v) noexcept { target = v; }
    bool isSteady() const noexcept { return current == target; }

    /// Moltiplica in-place il buffer per il guadagno (rampato se necessario).
    void apply(float* buf, int n) noexcept {
        if (current == target) {
            if (current == 1.0f) return;
            const float g = current;
            for (int i = 0; i < n; ++i) buf[i] *= g;
            return;
        }
        const float inc = (target - current) / static_cast<float>(n);
        float g = current;
        for (int i = 0; i < n; ++i) { g += inc; buf[i] *= g; }
        current = target;
    }
};

/// Stato di bypass morbido (crossfade dry/wet di ~1 blocco) per ogni effetto.
struct BypassRamp {
    float current = 0.0f;
    float target = 0.0f;

    void reset(bool on) noexcept { current = target = on ? 1.0f : 0.0f; }
    void set(bool on) noexcept { target = on ? 1.0f : 0.0f; }
    bool fullyOff() const noexcept { return current == 0.0f && target == 0.0f; }
    bool fullyOn() const noexcept { return current == 1.0f && target == 1.0f; }

    /// out = dry + (wet - dry) * ramp, aggiornando lo stato.
    void crossfade(const float* dry, float* wet, int n) noexcept {
        const float inc = (target - current) / static_cast<float>(n);
        float m = current;
        for (int i = 0; i < n; ++i) { m += inc; wet[i] = dry[i] + (wet[i] - dry[i]) * m; }
        current = target;
    }
};

/// Filtro DC (HPF one-pole ~10 Hz): le interfacce USB economiche spesso hanno offset DC.
struct DcBlocker {
    float x1 = 0.0f, y1 = 0.0f, r = 0.9987f;
    void prepare(float sampleRate) noexcept { r = 1.0f - (2.0f * kPi * 10.0f / sampleRate); x1 = y1 = 0.0f; }
    void process(float* buf, int n) noexcept {
        float lx = x1, ly = y1;
        for (int i = 0; i < n; ++i) {
            const float x = buf[i];
            ly = x - lx + r * ly;
            lx = x;
            buf[i] = ly;
        }
        x1 = lx; y1 = ly;
    }
};

/// Limitatore di sicurezza: trasparente sotto 0.9, saturazione morbida sopra (protegge orecchie e casse).
inline float safetyClip(float x) noexcept {
    const float a = std::fabs(x);
    if (a <= 0.9f) return x;
    const float over = a - 0.9f;
    const float y = 0.9f + 0.1f * (over / (0.1f + over)); // asintoto a 1.0
    return std::copysign(y, x);
}

inline float peakOf(const float* buf, int n) noexcept {
    float p = 0.0f;
    for (int i = 0; i < n; ++i) p = std::max(p, std::fabs(buf[i]));
    return p;
}

/// tanh razionale (Padé 7/6): errore < 1e-6 per |x| < 4.97, poi saturato a ±1. Molto più veloce di std::tanh.
inline float fastTanh(float x) noexcept {
    if (x > 4.97f) return 1.0f;
    if (x < -4.97f) return -1.0f;
    const float x2 = x * x;
    const float num = x * (135135.0f + x2 * (17325.0f + x2 * (378.0f + x2)));
    const float den = 135135.0f + x2 * (62370.0f + x2 * (3150.0f + 28.0f * x2));
    return num / den;
}

/// Interpolazione di Hermite a 4 punti (qualità "chorus/delay modulato" senza perdita di acuti della lineare).
inline float hermite(float xm1, float x0, float x1, float x2, float t) noexcept {
    const float c1 = 0.5f * (x1 - xm1);
    const float c2 = xm1 - 2.5f * x0 + 2.0f * x1 - 0.5f * x2;
    const float c3 = 0.5f * (x2 - xm1) + 1.5f * (x0 - x1);
    return ((c3 * t + c2) * t + c1) * t + x0;
}

inline size_t nextPow2(size_t v) noexcept {
    size_t p = 1;
    while (p < v) p <<= 1;
    return p;
}

/// Filtro one-pole (passa-basso e passa-alto) a costo minimo.
struct OnePole {
    float a = 0.0f, z = 0.0f;
    void setLowpass(float fc, float fs) noexcept { a = std::exp(-2.0f * kPi * std::min(fc, 0.49f * fs) / fs); }
    void clear() noexcept { z = 0.0f; }
    inline float lp(float x) noexcept { z = x + a * (z - x); return z; }
    inline float hp(float x) noexcept { z = x + a * (z - x); return x - z; }
};

/// LFO sinusoidale ricorsivo (rotazione complessa): nessuna sin() per campione.
/// Fasi aggiuntive si ottengono con sinAt(offset) senza ulteriori oscillatori.
struct SineLfo {
    float c = 1.0f, s = 0.0f, cw = 1.0f, sw = 0.0f;
    int renorm = 0;
    void setRate(float hz, float fs) noexcept {
        const float w = 2.0f * kPi * hz / fs;
        cw = std::cos(w); sw = std::sin(w);
    }
    void reset(float phase01 = 0.0f) noexcept { c = std::cos(2.0f * kPi * phase01); s = std::sin(2.0f * kPi * phase01); }
    inline void tick() noexcept {
        const float nc = c * cw - s * sw;
        s = s * cw + c * sw;
        c = nc;
        if (++renorm >= 1024) { // corregge la deriva numerica dell'ampiezza
            renorm = 0;
            const float g = 1.0f / std::sqrt(c * c + s * s);
            c *= g; s *= g;
        }
    }
    float sin() const noexcept { return s; }
    float cos() const noexcept { return c; }
    /// sin(theta + phi) con cos/sin dell'offset precalcolati
    float sinAt(float cphi, float sphi) const noexcept { return s * cphi + c * sphi; }
};

/// Generatore di rumore leggero (xorshift) per derive casuali (wow del nastro ecc.).
struct Noise {
    uint32_t state = 0x12345678u;
    inline float next() noexcept { // [-1, 1)
        state ^= state << 13; state ^= state >> 17; state ^= state << 5;
        return static_cast<float>(static_cast<int32_t>(state)) * (1.0f / 2147483648.0f);
    }
};

/// Crossfade dry/wet stereo con la stessa rampa su entrambi i canali.
inline void crossfadeStereo(BypassRamp& r, const float* dryL, const float* dryR, float* wetL, float* wetR, int n) noexcept {
    const float inc = (r.target - r.current) / static_cast<float>(n);
    float m = r.current;
    for (int i = 0; i < n; ++i) {
        m += inc;
        wetL[i] = dryL[i] + (wetL[i] - dryL[i]) * m;
        wetR[i] = dryR[i] + (wetR[i] - dryR[i]) * m;
    }
    r.current = r.target;
}

} // namespace dsp

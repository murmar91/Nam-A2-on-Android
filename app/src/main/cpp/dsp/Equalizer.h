// Equalizer.h — EQ a 3 bande (shelf bassi, peaking medi sweepabile, shelf alti).
// Biquad RBJ in forma Transposed Direct Form II: numericamente stabile in float32.
#pragma once

#include "DspCommon.h"

namespace dsp {

struct Biquad {
    float b0 = 1, b1 = 0, b2 = 0, a1 = 0, a2 = 0;
    float z1 = 0, z2 = 0;

    void clear() noexcept { z1 = z2 = 0.0f; }

    void process(float* buf, int n) noexcept {
        float s1 = z1, s2 = z2;
        const float B0 = b0, B1 = b1, B2 = b2, A1 = a1, A2 = a2;
        for (int i = 0; i < n; ++i) {
            const float x = buf[i];
            const float y = B0 * x + s1;
            s1 = B1 * x - A1 * y + s2;
            s2 = B2 * x - A2 * y;
            buf[i] = y;
        }
        z1 = s1; z2 = s2;
    }

    inline float tick(float x) noexcept {
        const float y = b0 * x + z1;
        z1 = b1 * x - a1 * y + z2;
        z2 = b2 * x - a2 * y;
        return y;
    }

    enum class Type { LowShelf, Peaking, HighShelf, LowPass, HighPass, BandPass };

    void design(Type type, float fs, float f0, float gainDb, float q) noexcept {
        const float A = std::pow(10.0f, gainDb / 40.0f);
        const float w0 = 2.0f * kPi * std::min(f0, 0.45f * fs) / fs;
        const float cw = std::cos(w0), sw = std::sin(w0);
        const float alpha = sw / (2.0f * q);
        float nb0, nb1, nb2, na0, na1, na2;
        switch (type) {
            case Type::LowPass:
                nb0 = (1 - cw) * 0.5f; nb1 = 1 - cw; nb2 = (1 - cw) * 0.5f;
                na0 = 1 + alpha; na1 = -2 * cw; na2 = 1 - alpha;
                break;
            case Type::HighPass:
                nb0 = (1 + cw) * 0.5f; nb1 = -(1 + cw); nb2 = (1 + cw) * 0.5f;
                na0 = 1 + alpha; na1 = -2 * cw; na2 = 1 - alpha;
                break;
            case Type::BandPass: // guadagno di picco 0 dB
                nb0 = alpha; nb1 = 0; nb2 = -alpha;
                na0 = 1 + alpha; na1 = -2 * cw; na2 = 1 - alpha;
                break;
            case Type::Peaking:
                nb0 = 1 + alpha * A; nb1 = -2 * cw; nb2 = 1 - alpha * A;
                na0 = 1 + alpha / A; na1 = -2 * cw; na2 = 1 - alpha / A;
                break;
            case Type::LowShelf: {
                const float sA = 2.0f * std::sqrt(A) * alpha;
                nb0 = A * ((A + 1) - (A - 1) * cw + sA);
                nb1 = 2 * A * ((A - 1) - (A + 1) * cw);
                nb2 = A * ((A + 1) - (A - 1) * cw - sA);
                na0 = (A + 1) + (A - 1) * cw + sA;
                na1 = -2 * ((A - 1) + (A + 1) * cw);
                na2 = (A + 1) + (A - 1) * cw - sA;
                break;
            }
            case Type::HighShelf:
            default: {
                const float sA = 2.0f * std::sqrt(A) * alpha;
                nb0 = A * ((A + 1) + (A - 1) * cw + sA);
                nb1 = -2 * A * ((A - 1) + (A + 1) * cw);
                nb2 = A * ((A + 1) + (A - 1) * cw - sA);
                na0 = (A + 1) - (A - 1) * cw + sA;
                na1 = 2 * ((A - 1) - (A + 1) * cw);
                na2 = (A + 1) - (A - 1) * cw - sA;
                break;
            }
        }
        const float inv = 1.0f / na0;
        b0 = nb0 * inv; b1 = nb1 * inv; b2 = nb2 * inv; a1 = na1 * inv; a2 = na2 * inv;
    }
};

class Equalizer {
public:
    void prepare(float sampleRate) noexcept {
        fs = sampleRate;
        lastBass = lastMid = lastMidHz = lastTreble = -9999.0f; // forza il ricalcolo
        low.clear(); mid.clear(); high.clear();
    }

    /// I coefficienti vengono ricalcolati SOLO quando un parametro cambia (sul thread audio,
    /// costo trascurabile: poche trig per blocco, zero allocazioni).
    void setParams(float bassDb, float midDb, float midHz, float trebleDb) noexcept {
        if (bassDb != lastBass) { low.design(Biquad::Type::LowShelf, fs, 120.0f, bassDb, 0.707f); lastBass = bassDb; }
        if (midDb != lastMid || midHz != lastMidHz) {
            mid.design(Biquad::Type::Peaking, fs, midHz, midDb, 0.8f);
            lastMid = midDb; lastMidHz = midHz;
        }
        if (trebleDb != lastTreble) { high.design(Biquad::Type::HighShelf, fs, 3200.0f, trebleDb, 0.707f); lastTreble = trebleDb; }
        flat = (bassDb == 0.0f && midDb == 0.0f && trebleDb == 0.0f);
    }

    void process(float* buf, int n) noexcept {
        if (flat) return; // tutto a 0 dB: nessun calcolo
        low.process(buf, n);
        mid.process(buf, n);
        high.process(buf, n);
    }

    void clear() noexcept { low.clear(); mid.clear(); high.clear(); }

private:
    float fs = 48000.0f;
    Biquad low, mid, high;
    float lastBass = 0, lastMid = 0, lastMidHz = 0, lastTreble = 0;
    bool flat = true;
};

} // namespace dsp

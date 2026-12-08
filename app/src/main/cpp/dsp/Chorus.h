// Chorus.h — modulazione a linea di ritardo, ingresso mono -> uscita stereo.
//   0 Chorus   : una voce per canale, LFO sfasati di 90° (stereo ampio), stile chorus BBD.
//   1 Ensemble : tre voci per canale a 120°, LFO lento + vibrato veloce leggero (stile "string ensemble").
//   2 Vibrato  : solo segnale modulato (variazione di intonazione), stesso LFO sui due canali.
// Lettura frazionaria con interpolazione di Hermite; LFO ricorsivi (nessuna sin() per campione).
#pragma once

#include <vector>
#include "DspCommon.h"

namespace dsp {

class Chorus {
public:
    enum Mode { kChorus = 0, kEnsemble, kVibrato, kNumModes };

    void prepare(float sampleRate) {
        fs = sampleRate;
        const size_t size = nextPow2(static_cast<size_t>(0.06f * fs) + 8); // 60 ms
        buf.assign(size, 0.0f);
        mask = size - 1;
        w = 0;
        slow.reset(0.0f); fast.reset(0.25f);
        wetLp[0].clear(); wetLp[1].clear();
        wetLp[0].setLowpass(9000.0f, fs); wetLp[1].setLowpass(9000.0f, fs);
        depthSm = 0.0f;
        lastRate = -1.0f;
    }

    void clear() noexcept { std::fill(buf.begin(), buf.end(), 0.0f); wetLp[0].clear(); wetLp[1].clear(); }

    void setParams(int m, float rateHz, float depth01, float mix01) noexcept {
        mode = std::clamp(m, 0, kNumModes - 1);
        if (rateHz != lastRate) {
            slow.setRate(std::clamp(rateHz, 0.05f, 10.0f), fs);
            fast.setRate(6.3f, fs);
            lastRate = rateHz;
        }
        depthTarget = std::clamp(depth01, 0.0f, 1.0f);
        mix = std::clamp(mix01, 0.0f, 1.0f);
    }

    /// in: mono. outL/outR: stereo (dry + wet secondo il modo).
    void process(const float* in, float* outL, float* outR, int n) noexcept {
        float* b = buf.data();
        const size_t m = mask;
        // Parametri per modo (in campioni)
        float base, swing;
        switch (mode) {
            case kEnsemble: base = 0.010f * fs; swing = 0.0028f * fs; break;
            case kVibrato:  base = 0.0035f * fs; swing = 0.0030f * fs; break;
            default:        base = 0.0075f * fs; swing = 0.0040f * fs; break;
        }
        const float fastSwing = 0.00018f * fs;
        // offset di fase precalcolati
        static const float c90 = 0.0f, s90 = 1.0f;
        static const float c120 = -0.5f, s120 = 0.8660254f, c240 = -0.5f, s240 = -0.8660254f;
        static const float c60 = 0.5f, s60 = 0.8660254f, c180 = -1.0f, s180 = 0.0f, c300 = 0.5f, s300 = -0.8660254f;

        const float dryGain = mode == kVibrato ? 1.0f - mix : 1.0f - 0.5f * mix;
        const float wetGain = mix;
        const float dInc = (depthTarget - depthSm) / static_cast<float>(n);
        float d = depthSm;

        for (int i = 0; i < n; ++i) {
            const float x = in[i];
            b[w] = x;
            d += dInc;
            const float sw = swing * d;
            float wl, wr;
            if (mode == kEnsemble) {
                const float f = fast.sin() * fastSwing * d;
                wl = (read(b, m, base + sw * slow.sin() + f) +
                      read(b, m, base + sw * slow.sinAt(c120, s120) + f) +
                      read(b, m, base + sw * slow.sinAt(c240, s240) + f)) * 0.4f;
                wr = (read(b, m, base + sw * slow.sinAt(c60, s60) - f) +
                      read(b, m, base + sw * slow.sinAt(c180, s180) - f) +
                      read(b, m, base + sw * slow.sinAt(c300, s300) - f)) * 0.4f;
            } else if (mode == kVibrato) {
                wl = wr = read(b, m, base + sw * slow.sin());
            } else {
                wl = read(b, m, base + sw * slow.sin());
                wr = read(b, m, base + sw * slow.sinAt(c90, s90));
            }
            slow.tick(); fast.tick();
            wl = wetLp[0].lp(wl); wr = wetLp[1].lp(wr);
            outL[i] = x * dryGain + wl * wetGain;
            outR[i] = x * dryGain + wr * wetGain;
            w = (w + 1) & m;
        }
        depthSm = depthTarget;
    }

private:
    inline float read(const float* b, size_t m, float delay) const noexcept {
        const float pos = static_cast<float>(w) - delay;
        const float fl = std::floor(pos);
        const float t = pos - fl;
        const size_t i0 = static_cast<size_t>(static_cast<long>(fl)) & m;
        return hermite(b[(i0 - 1) & m], b[i0], b[(i0 + 1) & m], b[(i0 + 2) & m], t);
    }

    float fs = 48000.0f;
    std::vector<float> buf;
    size_t mask = 0, w = 0;
    SineLfo slow, fast;
    OnePole wetLp[2];
    int mode = kChorus;
    float lastRate = -1.0f, depthTarget = 0.5f, depthSm = 0.0f, mix = 0.5f;
};

} // namespace dsp

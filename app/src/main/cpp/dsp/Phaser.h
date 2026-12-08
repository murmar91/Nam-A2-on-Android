// Phaser.h — phaser stereo a stadi allpass del primo ordine (4, 6, 8 o 12 stadi) con feedback.
// Sweep esponenziale (come un phaser a JFET/OTA), LFO del canale destro sfasato di 90°.
// I coefficienti si aggiornano ogni 16 campioni (lo sweep è lento: nessuna differenza udibile, CPU ridotta). Il conto dei
// 16 campioni prosegue fra una chiamata e l'altra: con blocchi da 89 (44,1 kHz) o da 1 il LFO va alla velocità giusta
// (prima ripartiva a ogni blocco e con 89 campioni correva l'8 % più veloce, con 1 campione 16 volte).
#pragma once

#include "DspCommon.h"

namespace dsp {

class Phaser {
public:
    static constexpr int kMaxStages = 12;
    static constexpr int kStageOptions[4] = {4, 6, 8, 12};

    void prepare(float sampleRate) noexcept {
        fs = sampleRate;
        lfo.reset(0.0f);
        lastRate = -1.0f;
        chunkLeft = 0;
        clear();
    }

    void clear() noexcept {
        for (auto& ch : st) for (auto& s : ch) s = {0.0f, 0.0f};
        fbState[0] = fbState[1] = 0.0f;
    }

    void setParams(int stagesIndex, float rateHz, float depth01, float feedback, float mix01) noexcept {
        stages = kStageOptions[std::clamp(stagesIndex, 0, 3)];
        if (rateHz != lastRate) {
            // il LFO avanza a blocchi di kChunk campioni
            lfo.setRate(std::clamp(rateHz, 0.02f, 8.0f) * static_cast<float>(kChunk), fs);
            lastRate = rateHz;
        }
        depth = std::clamp(depth01, 0.0f, 1.0f);
        fb = std::clamp(feedback, 0.0f, 0.9f);
        mix = std::clamp(mix01, 0.0f, 1.0f);
    }

    void process(float* L, float* R, int n) noexcept {
        const float octaves = 1.0f + 5.0f * depth; // ampiezza dello sweep
        const float fMin = 180.0f;
        int off = 0;
        while (off < n) {
            if (chunkLeft <= 0) { // nuovo passo del LFO ogni kChunk campioni di audio, a cavallo dei blocchi
                const float u[2] = {0.5f + 0.5f * lfo.sin(), 0.5f + 0.5f * lfo.cos()};
                lfo.tick();
                for (int c = 0; c < 2; ++c) {
                    const float f = std::min(fMin * std::exp2(octaves * u[c]), 0.42f * fs);
                    const float t = std::tan(kPi * f / fs);
                    coef[c] = (t - 1.0f) / (t + 1.0f);
                }
                chunkLeft = kChunk;
            }
            const int len = std::min(chunkLeft, n - off);
            processChannel(L + off, len, coef[0], 0);
            processChannel(R + off, len, coef[1], 1);
            off += len;
            chunkLeft -= len;
        }
    }

private:
    struct Stage { float x1, y1; };
    static constexpr int kChunk = 16;

    void processChannel(float* x, int n, float a, int c) noexcept {
        Stage* s = st[c];
        const int ns = stages;
        float last = fbState[c];
        const float dryG = 1.0f - mix, wetG = mix;
        for (int i = 0; i < n; ++i) {
            const float dry = x[i];
            float v = dry + fb * last;
            for (int k = 0; k < ns; ++k) { // H(z) = (a + z^-1) / (1 + a z^-1)
                const float y = a * (v - s[k].y1) + s[k].x1;
                s[k].x1 = v; s[k].y1 = y;
                v = y;
            }
            last = v;
            x[i] = dry * dryG + v * wetG;
        }
        fbState[c] = last;
    }

    float fs = 48000.0f;
    SineLfo lfo;
    Stage st[2][kMaxStages]{};
    float fbState[2] = {0.0f, 0.0f};
    float coef[2] = {0.0f, 0.0f}; // coefficienti allpass del passo corrente del LFO
    int chunkLeft = 0;            // campioni che mancano al prossimo passo del LFO
    int stages = 6;
    float lastRate = -1.0f, depth = 0.7f, fb = 0.3f, mix = 0.5f;
};

} // namespace dsp

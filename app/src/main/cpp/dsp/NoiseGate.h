// NoiseGate.h — gate con isteresi, hold e rilascio morbido. Va PRIMA del modello NAM:
// i modelli ad alto guadagno amplificano enormemente il rumore di fondo del pickup.
#pragma once

#include "DspCommon.h"

namespace dsp {

class NoiseGate {
public:
    void prepare(float sampleRate) noexcept {
        sr = sampleRate;
        envCoef = onePoleCoef(8.0f, sr);      // rivelatore di picco: decadimento ~8 ms
        attackCoef = onePoleCoef(0.5f, sr);   // apertura quasi istantanea (niente transienti tagliati)
        holdSamples = static_cast<int>(0.050f * sr);
        setRelease(80.0f);
        reset();
    }

    void reset() noexcept { env = 0.0f; gain = 0.0f; holdCount = 0; open = false; }

    void setThresholdDb(float db) noexcept {
        thOpen = dbToGain(db);
        thClose = dbToGain(db - 6.0f); // 6 dB di isteresi: evita il "chattering" sulle code delle note
    }
    void setRelease(float ms) noexcept { releaseCoef = onePoleCoef(ms, sr); }

    bool isOpen() const noexcept { return open; }

    /// Elabora in-place. Il ramo per-campione è economico (nessuna exp/log nel loop).
    void process(float* buf, int n) noexcept {
        float e = env, g = gain;
        int hold = holdCount;
        bool o = open;
        for (int i = 0; i < n; ++i) {
            const float a = std::fabs(buf[i]);
            e = a > e ? a : a + envCoef * (e - a);

            if (e > thOpen) { o = true; hold = holdSamples; }
            else if (o) {
                if (e < thClose) { if (hold > 0) --hold; else o = false; }
                else hold = holdSamples;
            }
            const float t = o ? 1.0f : 0.0f;
            const float c = o ? attackCoef : releaseCoef;
            g = t + c * (g - t);
            buf[i] *= g;
        }
        env = e; gain = g; holdCount = hold; open = o;
    }

private:
    float sr = 48000.0f;
    float env = 0.0f, gain = 0.0f;
    float envCoef = 0.0f, attackCoef = 0.0f, releaseCoef = 0.0f;
    float thOpen = 0.001f, thClose = 0.0005f;
    int holdSamples = 2400, holdCount = 0;
    bool open = false;
};

} // namespace dsp

// Boost.h — booster pre-ampli. Quattro voicing:
//   0 Clean  : guadagno piatto (spinge il modello NAM senza colorare)
//   1 Treble : taglio dei bassi stile treble booster anni '60 + leggera saturazione asimmetrica
//   2 Mid    : "gobba" sui medi (~800 Hz) con taglio di bassi e alti, tipico per stringere i suoni high-gain
//   3 Fat    : bassi e medio-bassi pieni, per single coil sottili
// Gira a frequenza nativa: la saturazione è leggera e il segnale va poi nel modello.
#pragma once

#include "DspCommon.h"
#include "Equalizer.h"

namespace dsp {

class Boost {
public:
    enum Type { kClean = 0, kTreble, kMid, kFat, kNumTypes };

    void prepare(float sampleRate) noexcept {
        fs = sampleRate;
        lastType = -1;
        gain.reset(1.0f);
        clear();
    }

    void clear() noexcept { f1.clear(); f2.clear(); f3.clear(); dc.prepare(fs); }

    void setParams(int type, float gainDb) noexcept {
        type = std::clamp(type, 0, kNumTypes - 1);
        if (type != lastType) {
            switch (type) {
                case kTreble:
                    f1.design(Biquad::Type::HighPass, fs, 450.0f, 0, 0.6f);   // pochissimi bassi
                    f2.design(Biquad::Type::HighShelf, fs, 2500.0f, 4.0f, 0.707f);
                    f3.design(Biquad::Type::LowPass, fs, 12000.0f, 0, 0.707f);
                    break;
                case kMid:
                    f1.design(Biquad::Type::HighPass, fs, 160.0f, 0, 0.707f);
                    f2.design(Biquad::Type::Peaking, fs, 800.0f, 7.0f, 0.7f);
                    f3.design(Biquad::Type::LowPass, fs, 5500.0f, 0, 0.707f);
                    break;
                case kFat:
                    f1.design(Biquad::Type::LowShelf, fs, 180.0f, 5.0f, 0.707f);
                    f2.design(Biquad::Type::Peaking, fs, 450.0f, 2.5f, 0.8f);
                    f3.design(Biquad::Type::LowPass, fs, 9000.0f, 0, 0.707f);
                    break;
                default: break;
            }
            f1.clear(); f2.clear(); f3.clear();
            lastType = type;
        }
        gain.setTarget(dbToGain(gainDb));
    }

    void process(float* buf, int n) noexcept {
        if (lastType != kClean) { f1.process(buf, n); f2.process(buf, n); f3.process(buf, n); }
        gain.apply(buf, n);
        if (lastType == kTreble) {
            // transistor al germanio: leggera asimmetria (armoniche pari) solo sui picchi
            for (int i = 0; i < n; ++i) {
                const float x = buf[i];
                buf[i] = x > 0.0f ? fastTanh(x * 1.1f) / 1.1f : fastTanh(x * 0.8f) / 0.8f;
            }
            dc.process(buf, n);
        } else {
            // headroom "da pedale a 18 V": trasparente sotto ~0.8, poi morbido
            for (int i = 0; i < n; ++i) {
                const float x = buf[i];
                if (std::fabs(x) > 0.8f) buf[i] = std::copysign(0.8f + 0.7f * fastTanh((std::fabs(x) - 0.8f) / 0.7f), x);
            }
        }
    }

private:
    float fs = 48000.0f;
    int lastType = -1;
    Biquad f1, f2, f3;
    GainRamp gain;
    DcBlocker dc;
};

} // namespace dsp

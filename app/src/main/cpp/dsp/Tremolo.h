// Tremolo.h — tremolo con tre modi e sette forme d'onda.
//
// Modi:
//   Classic   modulazione d'ampiezza (tremolo d'ampli): g = 1 − depth·(1 − u), u = LFO 0…1 (1 = volume pieno).
//   Harmonic  due bande divise a 700 Hz che si modulano in opposizione di fase (tremolo "brownface"): più vellutato,
//             il volume complessivo resta più costante e cambia soprattutto il colore.
//   Pan       auto-pan a potenza costante fra sinistra e destra (g_L² + g_R² costante nel ciclo, picco ≤ ingresso).
//
// Forme d'onda (u va sempre da 0 a 1; «duty» sposta il punto d'inversione e dà la larghezza dell'impulso):
//   Sine, Triangle, Soft square (tanh di un seno), Square, Slice (finestra aperta per «duty» del ciclo, con decadimento:
//   taglio ritmico «pizzicato»), Ramp up (crescendo che ricade di colpo: swell), Ramp down (attacco secco che decade: sega).
// «Smooth» addolcisce gli spigoli (attacco/rilascio) delle forme con salti: Soft square, Square, Slice, Ramp.
//
// Stereo: nel modo Classic/Harmonic l'LFO destro è sfasato di stereo·180°. Se il segnale è mono e il tremolo non ha
// bisogno di due canali (needsStereo() falso) si elabora in mono. L'accensione/spegnimento è una rampa della profondità
// (~8 ms): niente click e, a profondità zero, l'uscita è identica all'ingresso. Il LFO è per campione (nessun
// aggiornamento a blocchi): l'uscita non dipende dalla dimensione del blocco.
#pragma once

#include "DspCommon.h"

namespace dsp {

class Tremolo {
public:
    static constexpr int kNumModes = 3;
    static constexpr int kNumWaves = 7;
    enum Mode { kClassic = 0, kHarmonic = 1, kPan = 2 };
    enum Wave { kSine = 0, kTriangle, kSoftSquare, kSquare, kSlice, kRampUp, kRampDown };

    void prepare(float sampleRate) noexcept {
        fs = sampleRate;
        phase = 0.0f;
        splitA = 1.0f - std::exp(-2.0f * kPi * 700.0f / fs);
        depthCoef = 1.0f - onePoleCoef(8.0f, fs);
        lastRate = lastSmooth = -1.0f;
        clear();
        setParams(kClassic, kSine, 4.5f, 0.0f, 0.3f, 0.5f, 0.0f, false);
        depthSm = 0.0f;
    }

    void clear() noexcept {
        slew[0] = slew[1] = 1.0f;
        lp[0] = lp[1] = 0.0f;
        depthSm = 0.0f;
    }

    /// [active] = effetto acceso: la profondità sale/scende con una rampa invece di scattare.
    void setParams(int modeIdx, int waveIdx, float rateHz, float depth01, float smooth01, float duty01, float stereo01,
                   bool active) noexcept {
        mode = std::clamp(modeIdx, 0, kNumModes - 1);
        wave = std::clamp(waveIdx, 0, kNumWaves - 1);
        const float rate = std::clamp(rateHz, 0.05f, 25.0f);
        const float smooth = std::clamp(smooth01, 0.0f, 1.0f);
        if (rate != lastRate || smooth != lastSmooth) {
            lastRate = rate; lastSmooth = smooth;
            inc = rate / fs;
            // costante di tempo degli spigoli: da 0,4 ms (quasi netti, senza click) a un quarto del periodo
            const float tau = std::max(0.0004f, smooth * 0.25f / rate);
            slewCoef = 1.0f - std::exp(-1.0f / (tau * fs));
        }
        duty = std::clamp(duty01, 0.05f, 0.95f);
        offset = 0.5f * std::clamp(stereo01, 0.0f, 1.0f);
        depthTarget = active ? std::clamp(depth01, 0.0f, 1.0f) : 0.0f;
    }

    /// Serve due canali? (auto-pan, oppure canali sfasati)
    bool needsStereo() const noexcept { return mode == kPan || offset > 0.01f; }
    /// Spento e rampa finita: l'uscita è l'ingresso, si può non elaborare.
    bool idle() const noexcept { return depthTarget == 0.0f && depthSm < 1.0e-4f; }

    /// Segnale mono (modo Pan trattato come Classic: da usare solo se needsStereo() è falso).
    void processMono(float* x, int n) noexcept {
        for (int i = 0; i < n; ++i) {
            const float dep = stepDepth();
            const float u = lfo(0, phase);
            x[i] = applyAmp(0, x[i], dep, u);
            advance();
        }
    }

    void processStereo(float* L, float* R, int n) noexcept {
        for (int i = 0; i < n; ++i) {
            const float dep = stepDepth();
            const float uL = lfo(0, phase);
            if (mode == kPan) {
                // posizione −dep…+dep, potenza costante; k tiene il picco a 1 a ogni profondità (al centro il guadagno
                // è 1 con profondità 0 e scende fino a −3 dB con profondità 1): non supera mai l'ingresso
                const float theta = ((2.0f * uL - 1.0f) * dep + 1.0f) * (0.25f * kPi);
                const float k = 1.0f / std::cos((1.0f - dep) * (0.25f * kPi));
                L[i] *= k * std::cos(theta);
                R[i] *= k * std::sin(theta);
            } else {
                float ph = phase + offset;
                if (ph >= 1.0f) ph -= 1.0f;
                const float uR = offset > 0.0f ? lfo(1, ph) : uL;
                L[i] = applyAmp(0, L[i], dep, uL);
                R[i] = applyAmp(1, R[i], dep, uR);
            }
            advance();
        }
    }

private:
    float stepDepth() noexcept {
        depthSm += depthCoef * (depthTarget - depthSm);
        if (std::fabs(depthTarget - depthSm) < 1.0e-6f) depthSm = depthTarget;
        return depthSm;
    }
    void advance() noexcept { phase += inc; if (phase >= 1.0f) phase -= 1.0f; }

    float applyAmp(int ch, float x, float dep, float u) noexcept {
        if (mode == kHarmonic) {
            lp[ch] += splitA * (x - lp[ch]);
            const float low = lp[ch], high = x - low;
            return low * (1.0f - dep * (1.0f - u)) + high * (1.0f - dep * u);
        }
        return x * (1.0f - dep * (1.0f - u));
    }

    /// Fase → posizione del ciclo con il punto d'inversione in [duty]: il primo tratto occupa metà ciclo.
    float warp(float ph) const noexcept {
        return ph < duty ? 0.5f * ph / duty : 0.5f + 0.5f * (ph - duty) / (1.0f - duty);
    }

    float shape(float ph) const noexcept {
        switch (wave) {
            case kSine: return 0.5f - 0.5f * std::cos(2.0f * kPi * warp(ph));
            case kTriangle: { const float q = warp(ph); return q < 0.5f ? 2.0f * q : 2.0f - 2.0f * q; }
            case kSoftSquare: return 0.5f + 0.5f * std::tanh(3.0f * std::sin(2.0f * kPi * warp(ph))) * 1.00496f;
            case kSquare: return warp(ph) < 0.5f ? 1.0f : 0.0f;
            case kSlice: return ph < duty ? std::exp(-2.5f * ph / duty) : 0.0f;
            case kRampUp: return std::pow(ph, std::exp2(2.0f * (1.0f - 2.0f * duty)));
            default: return std::pow(1.0f - ph, std::exp2(2.0f * (1.0f - 2.0f * duty)));
        }
    }

    /// Una forma d'onda con spigoli passa dal limitatore di pendenza; seno e triangolo no (restano esatti).
    float lfo(int ch, float ph) noexcept {
        const float u = shape(ph);
        if (wave == kSine || wave == kTriangle) return u;
        slew[ch] += slewCoef * (u - slew[ch]);
        return std::clamp(slew[ch], 0.0f, 1.0f);
    }

    float fs = 48000.0f, inc = 0.0f, phase = 0.0f, offset = 0.0f, duty = 0.5f;
    float slewCoef = 1.0f, splitA = 0.0f, depthCoef = 0.0f, depthSm = 0.0f, depthTarget = 0.0f;
    float lastRate = -1.0f, lastSmooth = -1.0f;
    float slew[2] = {1.0f, 1.0f}, lp[2] = {0.0f, 0.0f};
    int mode = kClassic, wave = kSine;
};

} // namespace dsp

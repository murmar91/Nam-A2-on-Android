// Octaver.h — pitch shifter / octaver con cinque modi.
//
//   Poly     generatore d'ottave polifonico a banco di filtri (PolyOctave.h): −2, −1, diretto, +1, +2 con livelli
//            indipendenti, Detune sulle voci sopra, Attack polifonico, passa-basso risonante con Q e il pulito che può
//            passare da Attack e Filter. Niente grani: ogni parziale si sposta per conto suo, latenza di pochi ms.
//   Octave   OC-3 polifonico: −1 e −2 ottave + diretto, ogni corda suona (accordi compresi).
//   Classic  OC-2 monofonico: sub-ottave ad onda quadra generate da un divisore di frequenza (flip-flop) agganciato
//            alla nota, modulate dall'inviluppo: il suono sintetico "ruvido", va suonato nota per nota.
//   Drive    come Octave, ma le ottave passano da una saturazione (OC-3 Drive).
//   Shifter  una voce con trasposizione libera (±24 semitoni + Detune), mix diretto/trasposto.
//
// Octave, Drive e Shifter usano il pitch shifter a due testine con allineamento di fase (AlignedShifter.h): finestra
// più lunga per le ottave basse (servono più periodi) e più corta per quelle alte. Il segnale diretto non viene
// ritardato; le voci trasposte hanno una latenza di circa mezza finestra più 7 ms (25–47 ms), tipica di questa tecnica.
#pragma once

#include "DspCommon.h"
#include "AlignedShifter.h"
#include "PolyOctave.h"

namespace dsp {

class Octaver {
public:
    static constexpr int kNumModes = 5;
    enum Mode { kPoly = 0, kOctave = 1, kClassic = 2, kDrive = 3, kShifter = 4 };

    struct Settings {
        int mode = kPoly;
        float dry = 1.0f, m1 = 0.7f, m2 = 0.0f, p1 = 0.0f, p2 = 0.0f;   // livelli lineari 0…1
        float detuneCents = 0.0f, attack01 = 0.0f, filter01 = 1.0f, drive01 = 0.5f;
        float shiftSemis = 12.0f, shiftMix = 0.5f;
        float q01 = 0.0f;   // solo Poly: risonanza del filtro
        int dryFx = 0;      // solo Poly: il pulito passa da 0 niente · 1 Attack · 2 Filter · 3 Attack e Filter
    };

    void prepare(float sampleRate) {
        fs = sampleRate;
        dn2.prepare(fs, 80.0f); dn1.prepare(fs, 56.0f);
        shifter.prepare(fs, 56.0f);
        levelCoef = 1.0f - std::exp(-1.0f / (0.005f * fs));
        envAtk = 1.0f - std::exp(-1.0f / (0.001f * fs));
        envRel = 1.0f - std::exp(-1.0f / (0.030f * fs));
        slowRel = 1.0f - std::exp(-1.0f / (0.020f * fs));
        classic.prepare(fs);
        poly.prepare(fs);
        lastMode = -1;
        clear();
        set(Settings{});
        snapLevels();
    }

    void clear() noexcept {
        dn2.clear(); dn1.clear(); shifter.clear();
        classic.clear();
        poly.clear();
        fast = slow = 0.0f;
        f1 = f2 = 0.0f;
    }

    void set(const Settings& in) noexcept {
        s = in;
        s.mode = std::clamp(in.mode, 0, kNumModes - 1);
        if (s.mode != lastMode) { clear(); lastMode = s.mode; }
        if (s.mode == kPoly) {
            PolyOctave::Settings q;
            q.dry = in.dry; q.m2 = in.m2; q.m1 = in.m1; q.p1 = in.p1; q.p2 = in.p2;
            q.detuneCents = in.detuneCents; q.attack01 = in.attack01; q.filter01 = in.filter01; q.q01 = in.q01; q.dryFx = in.dryFx;
            poly.set(q);
            return;
        }
        const float det = std::exp2(std::clamp(in.detuneCents, -100.0f, 100.0f) / 1200.0f);
        dn2.setRatio(0.25f * det); dn1.setRatio(0.5f * det);
        shifter.setRatio(std::exp2(std::clamp(in.shiftSemis, -24.0f, 24.0f) / 12.0f) * det);
        tgt[0] = std::clamp(in.dry, 0.0f, 1.0f);
        tgt[1] = std::clamp(in.m1, 0.0f, 1.0f);
        tgt[2] = std::clamp(in.m2, 0.0f, 1.0f);
        tgt[3] = std::clamp(in.p1, 0.0f, 1.0f);
        tgt[4] = std::clamp(in.p2, 0.0f, 1.0f);
        tgt[5] = std::clamp(in.shiftMix, 0.0f, 1.0f);
        // Attack: da 10 ms a ~1,2 s (curva quadratica: la prima metà della manopola resta nei tempi musicali brevi)
        const float a = std::clamp(in.attack01, 0.0f, 1.0f);
        useAttack = a > 0.01f;
        slowAtk = 1.0f - std::exp(-1.0f / ((0.010f + 1.2f * a * a) * fs));
        // Filter: passa-basso a 2 poli sulle voci trasposte, da 250 Hz a 16 kHz; manopola al massimo = escluso
        const float f = std::clamp(in.filter01, 0.0f, 1.0f);
        useFilter = f < 0.99f;
        lpCoef = 1.0f - std::exp(-2.0f * kPi * std::min(250.0f * std::exp2(6.0f * f), 0.45f * fs) / fs);
        driveGain = 1.0f + 14.0f * std::clamp(in.drive01, 0.0f, 1.0f);
    }

    void process(float* x, int n) noexcept {
        if (s.mode == kPoly) { poly.process(x, n); return; }
        for (int i = 0; i < n; ++i) {
            for (int k = 0; k < 6; ++k) lv[k] += levelCoef * (tgt[k] - lv[k]);
            const float in = x[i];
            const float a = std::fabs(in);
            fast += (a > fast ? envAtk : envRel) * (a - fast);
            float wet = 0.0f;
            switch (s.mode) {
                case kOctave:
                case kDrive:
                    wet = lv[1] * dn1.process(in) + lv[2] * dn2.process(in);
                    break;
                case kClassic: {
                    float o1, o2;
                    classic.process(in, o1, o2);
                    wet = lv[1] * o1 + lv[2] * o2;
                    break;
                }
                default: // kShifter
                    wet = lv[5] * shifter.process(in);
                    break;
            }
            if (useAttack && s.mode != kClassic) {
                // inviluppo lento che insegue quello veloce: all'attacco di una nota le voci trasposte entrano gradualmente
                slow += (fast > slow ? slowAtk : slowRel) * (fast - slow);
                wet *= fast > 1.0e-5f ? std::min(1.0f, slow / fast) : 1.0f;
            }
            if (s.mode == kDrive) wet = std::tanh(driveGain * wet) * (1.0f / std::sqrt(driveGain));
            if (useFilter && s.mode != kClassic) {
                f1 += lpCoef * (wet - f1);
                f2 += lpCoef * (f1 - f2);
                wet = f2;
            }
            x[i] = lv[0] * in + wet;
        }
    }

private:
    /// Sub-ottave ad onda quadra agganciate alla nota (stile OC-2).
    struct Classic {
        void prepare(float fs) noexcept {
            trackCoef = 1.0f - std::exp(-2.0f * kPi * 900.0f / fs);
            atk = 1.0f - std::exp(-1.0f / (0.0005f * fs));
            rel = 1.0f - std::exp(-1.0f / (0.025f * fs));
            out1 = 1.0f - std::exp(-2.0f * kPi * 700.0f / fs);
            out2 = 1.0f - std::exp(-2.0f * kPi * 450.0f / fs);
            clear();
        }
        void clear() noexcept { t1 = t2 = env = 0.0f; hi = false; ff1 = ff2 = false; a1 = a2 = b1 = b2 = 0.0f; }
        void process(float x, float& o1, float& o2) noexcept {
            t1 += trackCoef * (x - t1);
            t2 += trackCoef * (t1 - t2);       // passa-basso 12 dB/ott. che isola la fondamentale
            const float a = std::fabs(t2);
            env += (a > env ? atk : rel) * (a - env);
            if (env < 0.002f) {                // sotto circa −54 dBFS: niente nota
                a1 += out1 * (0.0f - a1); a2 += out2 * (0.0f - a2);
                b1 += out1 * (a1 - b1);  b2 += out2 * (a2 - b2);
                hi = false; o1 = b1; o2 = b2;
                return;
            }
            const float thr = 0.15f * env;      // trigger di Schmitt: isteresi proporzionale al livello
            if (!hi && t2 > thr) {
                hi = true;
                ff1 = !ff1;                      // ogni passaggio per lo zero in salita: f/2
                if (!ff1) ff2 = !ff2;            // ogni due: f/4
            } else if (hi && t2 < -thr) {
                hi = false;
            }
            const float amp = 1.2f * env;
            a1 += out1 * ((ff1 ? amp : -amp) - a1);
            a2 += out2 * ((ff2 ? amp : -amp) - a2);
            b1 += out1 * (a1 - b1);
            b2 += out2 * (a2 - b2);
            o1 = b1; o2 = b2;
        }
        float trackCoef = 0, atk = 0, rel = 0, out1 = 0, out2 = 0;
        float t1 = 0, t2 = 0, env = 0, a1 = 0, a2 = 0, b1 = 0, b2 = 0;
        bool hi = false, ff1 = false, ff2 = false;
    };

    void snapLevels() noexcept { for (int k = 0; k < 6; ++k) lv[k] = tgt[k]; }

    float fs = 48000.0f;
    Settings s;
    int lastMode = -1;
    AlignedShifter dn2, dn1, shifter;
    Classic classic;
    PolyOctave poly;
    float tgt[6] = {1, 0.7f, 0, 0, 0, 0.5f}, lv[6] = {1, 0.7f, 0, 0, 0, 0.5f};
    float levelCoef = 0, envAtk = 0, envRel = 0, slowAtk = 0, slowRel = 0, lpCoef = 1.0f, driveGain = 1.0f;
    float fast = 0, slow = 0, f1 = 0, f2 = 0;
    bool useAttack = false, useFilter = false;
};

} // namespace dsp

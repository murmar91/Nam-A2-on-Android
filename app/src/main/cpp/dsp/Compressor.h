// Compressor.h — compressore feed-forward con due modalità:
//
//  SEMPLICE: ispirato ai compressori a pedale a circuito OTA. Due manopole:
//    Sustain (quanto schiaccia: soglia più bassa + rapporto più alto + rilascio più lungo) e Level.
//    Attacco rapido fisso, compensazione automatica del volume, "Blend" per la compressione parallela.
//
//  AVANZATA: Threshold, Ratio, Attack, Release, Knee, Makeup, Mix, filtro passa-alto sul sidechain
//    (evita che le corde basse "pompino" tutta la compressione).
//
// Rivelatore di picco nel dominio logaritmico con smoothing a ramo (attacco/rilascio sulla riduzione
// di guadagno), ginocchio morbido quadratico (Giannoulis, Massberg, Reiss, JAES 2012).
#pragma once

#include "DspCommon.h"
#include "Equalizer.h"

namespace dsp {

class Compressor {
public:
    struct Settings {
        float thresholdDb = -24.0f;
        float ratio = 4.0f;       // >= 1; >= 30 trattato come limitatore (infinito)
        float attackMs = 10.0f;
        float releaseMs = 150.0f;
        float kneeDb = 6.0f;
        float makeupDb = 0.0f;
        float mix = 1.0f;         // 0 = solo dry, 1 = solo compresso
        float scHpfHz = 60.0f;    // 0 = sidechain a banda piena
    };

    void prepare(float sampleRate) noexcept {
        fs = sampleRate;
        grDb = 0.0f;
        hpf.clear();
        last = Settings{};
        last.attackMs = last.releaseMs = last.scHpfHz = -1.0f; // forza il ricalcolo dei coefficienti
        setAdvanced(Settings{});
    }

    /// Modalità semplice. sustain 0..1, levelDb uscita, blend 0..1.
    void setSimple(float sustain, float levelDb, float blend) noexcept {
        sustain = std::clamp(sustain, 0.0f, 1.0f);
        Settings s;
        s.thresholdDb = -10.0f - 36.0f * sustain;   // più sustain = soglia più bassa
        s.ratio = 3.0f + 17.0f * sustain * sustain; // fino a ~20:1 (sensazione "squash")
        s.attackMs = 2.5f;                          // OTA veloce: nota tirata fuori subito
        s.releaseMs = 120.0f + 480.0f * sustain;    // coda lunga = sustain
        s.kneeDb = 10.0f;                           // ginocchio morbido, musicale
        s.scHpfHz = 50.0f;
        s.mix = blend;
        // Compensazione automatica: recupera ~70% della riduzione attesa su un livello tipico (-18 dBFS)
        s.makeupDb = 0.7f * staticReduction(-18.0f, s.thresholdDb, s.ratio, s.kneeDb) + levelDb;
        setAdvanced(s);
    }

    void setAdvanced(const Settings& s) noexcept {
        if (s.attackMs != last.attackMs) attCoef = onePoleCoef(std::max(0.05f, s.attackMs), fs);
        if (s.releaseMs != last.releaseMs) relCoef = onePoleCoef(std::max(5.0f, s.releaseMs), fs);
        if (s.scHpfHz != last.scHpfHz) {
            useHpf = s.scHpfHz > 20.0f;
            if (useHpf) hpf.design(Biquad::Type::HighPass, fs, s.scHpfHz, 0.0f, 0.707f);
        }
        thr = s.thresholdDb;
        slope = s.ratio >= 30.0f ? 1.0f : 1.0f - 1.0f / std::max(1.0f, s.ratio);
        knee = std::max(0.0f, s.kneeDb);
        makeupTarget = dbToGain(s.makeupDb);
        mixTarget = std::clamp(s.mix, 0.0f, 1.0f);
        last = s;
    }

    /// Mono, in-place.
    void process(float* buf, int n) noexcept {
        float gr = grDb, maxGr = 0.0f;
        const float t = thr, sl = slope, k = knee, halfK = 0.5f * knee;
        const float a = attCoef, r = relCoef;
        float mk = makeup, mx = mixCur;
        const float mkInc = (makeupTarget - mk) / static_cast<float>(n);
        const float mxInc = (mixTarget - mx) / static_cast<float>(n);

        for (int i = 0; i < n; ++i) {
            const float x = buf[i];
            const float sc = useHpf ? hpf.tick(x) : x;
            const float lvl = 20.0f * std::log10(std::fabs(sc) + 1.0e-9f);

            // Riduzione statica (dB, >= 0) con ginocchio morbido
            const float over = lvl - t;
            float target;
            if (over <= -halfK) target = 0.0f;
            else if (over >= halfK || k <= 0.0f) target = sl * over;
            else { const float q = over + halfK; target = sl * q * q / (2.0f * k); }

            // Smoothing a ramo: attacco quando la riduzione aumenta, rilascio quando diminuisce
            gr = target > gr ? target + a * (gr - target) : target + r * (gr - target);
            maxGr = std::max(maxGr, gr);

            mk += mkInc; mx += mxInc;
            const float g = std::exp2(-gr * 0.16609640474f) * mk; // 10^(-gr/20) = 2^(-gr*log2(10)/20)
            buf[i] = x + (x * g - x) * mx;
        }
        grDb = gr; makeup = makeupTarget; mixCur = mixTarget;
        meterGr = maxGr;
    }

    void clear() noexcept { grDb = 0.0f; hpf.clear(); }
    /// Riduzione di guadagno massima dell'ultimo blocco (dB) per il meter.
    float gainReductionDb() const noexcept { return meterGr; }

    static float staticReduction(float levelDb, float thrDb, float ratio, float kneeDb) noexcept {
        const float sl = ratio >= 30.0f ? 1.0f : 1.0f - 1.0f / std::max(1.0f, ratio);
        const float over = levelDb - thrDb, h = 0.5f * kneeDb;
        if (over <= -h) return 0.0f;
        if (over >= h || kneeDb <= 0.0f) return sl * over;
        const float q = over + h;
        return sl * q * q / (2.0f * kneeDb);
    }

private:
    float fs = 48000.0f;
    Biquad hpf;
    bool useHpf = true;
    Settings last;
    float thr = -24.0f, slope = 0.75f, knee = 6.0f;
    float attCoef = 0.0f, relCoef = 0.0f;
    float grDb = 0.0f, meterGr = 0.0f;
    float makeup = 1.0f, makeupTarget = 1.0f, mixCur = 1.0f, mixTarget = 1.0f;
};

} // namespace dsp

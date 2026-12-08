// DComp.h — "dComp": compressore a pedale con carattere, a tre manopole (Sustain, Level, Blend).
//
// È una ricostruzione da principi generali dei compressori a pedale a circuito OTA (non copia nessun
// prodotto): niente soglia né rapporto da regolare, il Sustain fa tutto. Ciò che lo distingue dal
// compressore "semplice":
//   - il rivelatore è un inseguitore di picco (nessuna ondulazione sulle note basse);
//   - la riduzione di guadagno ha DUE velocità in parallelo: un attacco veloce (3,5 ms) e uno lento (16 ms)
//     lasciano passare la botta della pennata per qualche millisecondo, poi la nota si "siede";
//   - rilascio a due velocità (55 ms e 260–680 ms): sale in fretta di una parte e poi si distende,
//     le note si allungano senza pompare;
//   - la sezione del guadagno satura in modo dolce e asimmetrico, tanto più quanto più comprime
//     (piccola distorsione di 2ª e 3ª armonica, mai fastidiosa);
//   - gli alti si ammorbidiscono leggermente quando la compressione è forte;
//   - il volume si compensa da solo (come nel pedale: più sustain, più guadagno in uscita).
// Mono, in-place, senza allocazioni.
#pragma once

#include "DspCommon.h"
#include "Equalizer.h"

namespace dsp {

class DComp {
public:
    void prepare(float sampleRate) noexcept {
        fs = sampleRate;
        detDecay = onePoleCoef(6.0f, fs);
        attF = onePoleCoef(3.5f, fs);
        attS = onePoleCoef(16.0f, fs);
        relF = onePoleCoef(55.0f, fs);
        hpf.design(Biquad::Type::HighPass, fs, 40.0f, 0.0f, 0.707f);
        clear();
        set(0.5f, 0.0f, 1.0f);
        makeup = makeupTarget;
        mixCur = mixTarget;
    }

    /// sustain 0..1, levelDb = livello di uscita, blend 0..1 (compressione parallela).
    void set(float sustain, float levelDb, float blend) noexcept {
        const float s = std::clamp(sustain, 0.0f, 1.0f);
        thr = -8.0f - 38.0f * s;
        ratio = 4.0f + 14.0f * s * std::sqrt(s);
        slope = 1.0f - 1.0f / ratio;
        relS = onePoleCoef(260.0f + 420.0f * s, fs);
        makeupTarget = dbToGain(0.9f * staticReduction(-18.0f) + levelDb); // come nel pedale: più Sustain, volume quasi invariato
        mixTarget = std::clamp(blend, 0.0f, 1.0f);
    }

    void process(float* buf, int n) noexcept {
        float gF = grF, gS = grS, maxGr = 0.0f, env = detEnv;
        float mk = makeup, mx = mixCur;
        const float mkInc = (makeupTarget - mk) / static_cast<float>(n);
        const float mxInc = (mixTarget - mx) / static_cast<float>(n);
        // timbro: gli alti scendono un poco con la compressione (aggiornato una volta per blocco)
        const float gnBlock = std::clamp((wF * grF + wS * grS) * (1.0f / 18.0f), 0.0f, 1.0f);
        const float lpCoef = std::exp(-2.0f * kPi * (14000.0f - 6000.0f * gnBlock) / fs);
        float lp = lpState, xPrev = dcX, yPrev = dcY;

        for (int i = 0; i < n; ++i) {
            const float x = buf[i];
            const float a = std::fabs(hpf.tick(x));
            env = std::max(a, env * detDecay);
            const float lvl = 20.0f * std::log10(env + 1.0e-9f);

            // riduzione statica (dB) con ginocchio morbido e largo
            const float over = lvl - thr;
            float target;
            if (over <= -halfKnee) target = 0.0f;
            else if (over >= halfKnee) target = slope * over;
            else { const float q = over + halfKnee; target = slope * q * q / (2.0f * kKnee); }

            gF = target > gF ? target + attF * (gF - target) : target + relF * (gF - target);
            gS = target > gS ? target + attS * (gS - target) : target + relS * (gS - target);
            const float gr = wF * gF + wS * gS;
            maxGr = std::max(maxGr, gr);

            // guadagno e compensazione, poi saturazione dolce e asimmetrica che cresce con la riduzione
            // (è lo stadio d'uscita: lavora al livello di uscita, quindi anche Level la spinge)
            mk += mkInc; mx += mxInc;
            const float gn = std::min(gr * (1.0f / 18.0f), 1.0f);
            const float k = 1.0f + 6.0f * gn;
            const float bias = 0.15f * gn;
            const float xg = x * std::exp2(-gr * 0.16609640474f) * mk;
            const float y = (std::tanh(k * xg + bias) - std::tanh(bias)) / k;
            // blocco della continua lasciata dall'asimmetria (≈ 4 Hz), poi alti ammorbiditi
            const float yd = y - xPrev + 0.9995f * yPrev;
            xPrev = y; yPrev = yd;
            lp = (1.0f - lpCoef) * yd + lpCoef * lp; // un polo: y[n] = (1-c)·x + c·y[n-1]
            buf[i] = x + (lp - x) * mx;
        }
        grF = gF; grS = gS; detEnv = env;
        makeup = makeupTarget; mixCur = mixTarget;
        lpState = lp; dcX = xPrev; dcY = yPrev;
        meterGr = maxGr;
    }

    void clear() noexcept {
        grF = grS = detEnv = lpState = dcX = dcY = 0.0f;
        meterGr = 0.0f;
        hpf.clear();
    }

    /// Riduzione di guadagno massima dell'ultimo blocco (dB) per il meter.
    float gainReductionDb() const noexcept { return meterGr; }

private:
    float staticReduction(float levelDb) const noexcept {
        const float over = levelDb - thr;
        if (over <= -halfKnee) return 0.0f;
        if (over >= halfKnee) return slope * over;
        const float q = over + halfKnee;
        return slope * q * q / (2.0f * kKnee);
    }

    static constexpr float kKnee = 18.0f, halfKnee = 9.0f;
    static constexpr float wF = 0.45f, wS = 0.55f;
    float fs = 48000.0f;
    Biquad hpf;
    float detDecay = 0.0f, attF = 0.0f, attS = 0.0f, relF = 0.0f, relS = 0.0f;
    float thr = -27.0f, ratio = 8.0f, slope = 0.875f;
    float grF = 0.0f, grS = 0.0f, detEnv = 0.0f, meterGr = 0.0f;
    float lpState = 0.0f, dcX = 0.0f, dcY = 0.0f;
    float makeup = 1.0f, makeupTarget = 1.0f, mixCur = 1.0f, mixTarget = 1.0f;
};

} // namespace dsp

// AlignedShifter.h — pitch shifter a due testine con allineamento di fase (stile WSOLA / SOLA).
//
// Come PitchShifter.h (linea di ritardo con due testine sfasate di mezzo ciclo e finestra sin²), ma ogni volta che una
// testina "salta" (nel punto in cui la sua finestra vale zero) si sceglie dove riatterrare: fra ±7 ms si cerca la
// posizione in cui la storia recente letta dalla testina coincide meglio (correlazione normalizzata) con quella
// dell'altra testina. Così per un suono periodico le due testine restano in fase e la dissolvenza non produce il
// battimento (modulazione d'ampiezza alla frequenza dei "grani") che un semplice crossfade ha sulle note tenute.
// Il ritardo medio è circa mezza finestra più 7 ms. Il costo della ricerca (decine di migliaia di moltiplicazioni
// per salto, alcune centinaia di salti al secondo al massimo) è trascurabile; nessuna allocazione dopo prepare().
#pragma once

#include <vector>
#include "DspCommon.h"

namespace dsp {

class AlignedShifter {
public:
    void prepare(float sampleRate, float windowMs) {
        fs = sampleRate;
        win = std::max(256.0f, windowMs * 0.001f * fs);
        search = static_cast<int>(0.007f * fs);
        corrLen = static_cast<int>(0.020f * fs);
        base = static_cast<float>(search + 2);
        const size_t need = static_cast<size_t>(base + win + search + corrLen) + 16;
        size_t size = 1;
        while (size < need) size <<= 1;
        buf.assign(size, 0.0f);
        mask = size - 1;
        clear();
        setRatio(2.0f);
    }

    void clear() noexcept {
        std::fill(buf.begin(), buf.end(), 0.0f);
        w = 0;
        ph[0] = 0.0f; ph[1] = 0.5f;
        delta[0] = delta[1] = 0.0f;
    }

    void setRatio(float r) noexcept { inc = (r - 1.0f) / win; }

    inline float process(float x) noexcept {
        buf[w] = x;
        const float y = head(0) + head(1);
        for (int h = 0; h < 2; ++h) {
            ph[h] += inc;
            if (ph[h] >= 1.0f) { ph[h] -= 1.0f; realign(h); }
            else if (ph[h] < 0.0f) { ph[h] += 1.0f; realign(h); }
        }
        w = (w + 1) & mask;
        return y;
    }

private:
    inline float delayOf(int h) const noexcept { return base + win * (1.0f - ph[h]) + delta[h]; }

    inline float head(int h) const noexcept {
        const float pos = static_cast<float>(w) - delayOf(h);
        const float fl = std::floor(pos);
        const float t = pos - fl;
        const long i = static_cast<long>(fl);
        const float y0 = buf[static_cast<size_t>(i - 1) & mask], y1 = buf[static_cast<size_t>(i) & mask];
        const float y2 = buf[static_cast<size_t>(i + 1) & mask], y3 = buf[static_cast<size_t>(i + 2) & mask];
        // interpolazione cubica di Hermite
        const float c1 = 0.5f * (y2 - y0), c2 = y0 - 2.5f * y1 + 2.0f * y2 - 0.5f * y3, c3 = 0.5f * (y3 - y0) + 1.5f * (y1 - y2);
        const float s = ((c3 * t + c2) * t + c1) * t + y1;
        const float g = 0.5f - 0.5f * std::cos(2.0f * kPi * ph[h]); // sin²(πp): le due testine sommano a 1
        return s * g;
    }

    /// La testina h è appena saltata (finestra a zero): sceglie lo scarto che la mette in fase con l'altra.
    void realign(int h) noexcept {
        const int o = 1 - h;
        const long ref = static_cast<long>(std::lround(static_cast<float>(w) - delayOf(o)));         // lettura dell'altra
        const long a0 = static_cast<long>(std::lround(static_cast<float>(w) - (base + win * (1.0f - ph[h])))); // lettura senza scarto
        const float* b = buf.data();
        constexpr int kStep = 4;
        auto score = [&](int d) noexcept {
            const long a = a0 - d;     // delay = base + … + d  →  lettura = a0 − d
            float sab = 0.0f, saa = 1.0e-9f;
            for (int k = 1; k <= corrLen; k += kStep) {
                const float va = b[static_cast<size_t>(a - k) & mask];
                const float vb = b[static_cast<size_t>(ref - k) & mask];
                sab += va * vb;
                saa += va * va;
            }
            return sab / std::sqrt(saa);
        };
        // ricerca grossolana (passo 3) e rifinitura ±2: un terzo del costo di una ricerca completa
        float best = -1.0e30f;
        int bestD = 0;
        for (int d = -search; d <= search; d += 3) {
            const float c = score(d);
            if (c > best) { best = c; bestD = d; }
        }
        const int center = bestD;
        for (int d = std::max(-search, center - 2); d <= std::min(search, center + 2); ++d) {
            if (d == center) continue;
            const float c = score(d);
            if (c > best) { best = c; bestD = d; }
        }
        delta[h] = static_cast<float>(bestD);
    }

    float fs = 48000.0f, win = 2880.0f, base = 0.0f, inc = 0.0f;
    int search = 336, corrLen = 960;
    float ph[2] = {0.0f, 0.5f}, delta[2] = {0.0f, 0.0f};
    std::vector<float> buf;
    size_t mask = 0, w = 0;
};

} // namespace dsp

// Drive.h — saturazioni/distorsioni con sovracampionamento 4x (anti-aliasing).
// Modelli "comportamentali" (filtri + curva di clipping), ispirati a circuiti classici:
//   0 Overdrive  : TRASPARENTE (riferimento: Timmy di Paul Cochrane). Saturazione a banda intera, senza filtri
//                  né gobba sulle medie: a tono centrale la risposta è piatta e identica a qualsiasi gain
//                  (guadagno unitario a piccolo segnale al minimo). Alzando il gain cresce solo la saturazione;
//                  il livello alla dinamica di riferimento (picco -12 dBFS) resta costante.
//   1 Distortion : op-amp ad alto guadagno con banda limitata dal guadagno + diodi verso massa (hard clip),
//                  filtro "tone" passa-basso a corsa ampia.
//   2 Fuzz       : stadio a transistor sbilanciato -> clipping asimmetrico, armoniche pari, "sputter".
//   3 Tube       : triodo: saturazione morbida asimmetrica, compressione progressiva.
//   4 Tape       : saturazione da nastro con enfasi/de-enfasi e "head bump" sui bassi.
// Solo la curva non lineare gira a 4x; filtri lineari a frequenza nativa (minimo costo CPU).
// Mix (dry/drive): il segnale pulito è ritardato come quello elaborato (Oversampler4x::kLatency), altrimenti
// mescolando i due si avrebbe un filtro a pettine (buchi da -12 dB a 4 kHz con Mix 50 %).
#pragma once

#include "DspCommon.h"
#include "Equalizer.h"
#include "Oversampler.h"

namespace dsp {

class Drive {
public:
    enum Type { kOverdrive = 0, kDistortion, kFuzz, kTube, kTape, kNumTypes };

    void prepare(float sampleRate, int maxBlock) {
        fs = sampleRate;
        os.prepare(maxBlock);
        clean.assign(static_cast<size_t>(maxBlock), 0.0f);
        lastType = -1; lastGain = lastTone = -1.0f;
        level.reset(1.0f);
        mixRamp.reset(1.0f);
        clear();
    }

    void clear() noexcept {
        os.clear(); pre1.clear(); pre2.clear(); post1.clear(); post2.clear();
        bw.clear(); dcOut.prepare(fs);
        std::fill(std::begin(dryRing), std::end(dryRing), 0.0f);
    }

    void setParams(int type, float gain01, float tone01, float levelDb, float mix) noexcept {
        type = std::clamp(type, 0, kNumTypes - 1);
        gain01 = std::clamp(gain01, 0.0f, 1.0f);
        tone01 = std::clamp(tone01, 0.0f, 1.0f);
        if (type != lastType || gain01 != lastGain || tone01 != lastTone) {
            configure(type, gain01, tone01);
            if (type != lastType) clear();
            lastType = type; lastGain = gain01; lastTone = tone01;
        }
        level.setTarget(dbToGain(levelDb) * makeup);
        mixRamp.setTarget(std::clamp(mix, 0.0f, 1.0f));
    }

    /// Mono, in-place. n <= maxBlock.
    void process(float* buf, int n) noexcept {
        float* c = clean.data();
        std::memcpy(c, buf, sizeof(float) * n);
        // il ramo elaborato passa dall'oversampler e arriva in ritardo: si ritarda uguale quello pulito (Mix)
        for (int i = 0; i < n; ++i) {
            dryRing[dryPos & kDryMask] = c[i];
            c[i] = dryRing[(dryPos - Oversampler4x::kLatency) & kDryMask];
            ++dryPos;
        }

        // --- pre-filtri (frequenza nativa) ---
        switch (lastType) {
            case kOverdrive: break; // trasparente: nessun filtro prima della curva
            case kDistortion: for (int i = 0; i < n; ++i) buf[i] = bw.lp(pre1.tick(buf[i])); break; // HPF + banda op-amp
            case kFuzz: for (int i = 0; i < n; ++i) buf[i] = pre1.tick(buf[i]); break;
            case kTube: for (int i = 0; i < n; ++i) buf[i] = pre2.tick(pre1.tick(buf[i])); break;
            case kTape: for (int i = 0; i < n; ++i) buf[i] = pre2.tick(pre1.tick(buf[i])); break;  // enfasi
            default: break;
        }

        // --- non linearità a 4x ---
        float* o = os.upsample(buf, n);
        const int m = n * 4;
        const float g = drive;
        switch (lastType) {
            case kOverdrive: // tanh simmetrica (nessuna continua); il livello è compensato in makeup
                for (int i = 0; i < m; ++i) o[i] = fastTanh(g * o[i]);
                break;
            case kDistortion:
                for (int i = 0; i < m; ++i) { // clipping "duro ma arrotondato": x / (1 + x^4)^(1/4)
                    const float x = g * o[i];
                    const float x2 = x * x;
                    o[i] = x / std::sqrt(std::sqrt(1.0f + x2 * x2));
                }
                break;
            case kFuzz: {
                const float b = fuzzBias;
                const float ref = fuzzShape(b);
                for (int i = 0; i < m; ++i) o[i] = fuzzShape(g * o[i] + b) - ref;
                break;
            }
            case kTube:
                for (int i = 0; i < m; ++i) { // asimmetrico: semionda negativa con più headroom
                    const float x = g * o[i];
                    o[i] = x >= 0.0f ? fastTanh(x) : 1.4f * fastTanh(x * (1.0f / 1.4f));
                }
                break;
            case kTape:
                for (int i = 0; i < m; ++i) { // morbida e simmetrica, leggermente "compressa"
                    const float x = g * o[i];
                    o[i] = fastTanh(x + 0.08f * x * x * x * (1.0f / (1.0f + x * x)));
                }
                break;
            default: break;
        }
        os.downsample(buf, n);

        // --- post-filtri, tono, livello ---
        switch (lastType) {
            case kOverdrive: // solo il tono (shelf sugli acuti): al centro non fa nulla
                for (int i = 0; i < n; ++i) buf[i] = post1.tick(buf[i]);
                break;
            case kTube:
            case kFuzz:
                dcOut.process(buf, n);
                for (int i = 0; i < n; ++i) buf[i] = post2.tick(post1.tick(buf[i]));
                break;
            default:
                for (int i = 0; i < n; ++i) buf[i] = post2.tick(post1.tick(buf[i]));
                break;
        }
        level.apply(buf, n);

        // Blend dry/wet (utile per il basso o per "parallel drive")
        if (!(mixRamp.isSteady() && mixRamp.current >= 1.0f)) {
            const float s = mixRamp.current, e = mixRamp.target;
            const float inc = (e - s) / static_cast<float>(n);
            float k = s;
            for (int i = 0; i < n; ++i) { k += inc; buf[i] = c[i] + (buf[i] - c[i]) * k; }
            mixRamp.current = e;
        }
    }

private:
    static inline float fuzzShape(float x) noexcept {
        // transistor: lato positivo morbido, lato negativo duro e più basso -> "sputtery", armoniche pari
        return x >= 0.0f ? fastTanh(1.2f * x) : 0.65f * fastTanh(2.6f * x);
    }

    void configure(int type, float g01, float tone) noexcept {
        const float refIn = 0.25f; // livello di riferimento per la compensazione del volume
        switch (type) {
            case kOverdrive: {
                // Guadagno 0..+30 dB sull'ingresso della curva. makeup = tanh(ref)/tanh(g·ref): 1 al minimo (guadagno
                // unitario a piccolo segnale), e dà sempre la stessa uscita (picco ≈ ref) a un ingresso di picco ref = -12 dBFS,
                // qualunque sia il gain; i suoni più deboli salgono (sustain), i picchi si comprimono.
                drive = dbToGain(kOdMaxGainDb * g01);
                makeup = fastTanh(refIn) / fastTanh(drive * refIn);
                // Tono: 0,5 = piatto. Sotto, acuti tagliati (fino a -14 dB); sopra, acuti alzati (fino a +8 dB).
                const float b = 2.0f * tone - 1.0f;
                post1.design(Biquad::Type::HighShelf, fs, 2500.0f, b >= 0.0f ? 8.0f * b : 14.0f * b, 0.707f);
                break;
            }
            case kDistortion: {
                drive = dbToGain(12.0f + 50.0f * g01);
                pre1.design(Biquad::Type::HighPass, fs, 80.0f, 0, 0.707f);
                bw.setLowpass(std::clamp(9.0e5f / drive, 1800.0f, 18000.0f), fs); // GBW dell'op-amp
                post1.design(Biquad::Type::LowPass, fs, 600.0f * std::pow(25.0f, tone), 0, 0.707f); // 600 Hz..15 kHz
                post2.design(Biquad::Type::HighPass, fs, 40.0f, 0, 0.707f);
                const float ref = drive * refIn;
                makeup = 0.45f / (ref / std::sqrt(std::sqrt(1.0f + ref * ref * ref * ref)));
                break;
            }
            case kFuzz: {
                drive = dbToGain(10.0f + 42.0f * g01);
                fuzzBias = 0.15f - 0.1f * g01; // più gain = punto di lavoro più "starved"
                pre1.design(Biquad::Type::HighPass, fs, 90.0f, 0, 0.707f);
                post1.design(Biquad::Type::LowPass, fs, 1500.0f * std::pow(6.0f, tone), 0, 0.707f); // 1.5..9 kHz
                post2.design(Biquad::Type::LowShelf, fs, 150.0f, 2.0f, 0.707f);
                makeup = 0.5f;
                break;
            }
            case kTube: {
                drive = dbToGain(4.0f + 34.0f * g01);
                pre1.design(Biquad::Type::HighPass, fs, 60.0f, 0, 0.707f);
                pre2.design(Biquad::Type::LowShelf, fs, 250.0f, -4.0f, 0.707f); // catodo by-passato parzialmente
                post1.design(Biquad::Type::LowPass, fs, 3000.0f * std::pow(5.0f, tone), 0, 0.707f); // 3..15 kHz
                post2.design(Biquad::Type::LowShelf, fs, 250.0f, 3.0f, 0.707f);
                makeup = 0.5f / fastTanh(drive * refIn);
                break;
            }
            case kTape:
            default: {
                drive = dbToGain(0.0f + 24.0f * g01);
                pre1.design(Biquad::Type::HighPass, fs, 30.0f, 0, 0.707f);
                pre2.design(Biquad::Type::HighShelf, fs, 3000.0f, 6.0f, 0.707f);  // enfasi di registrazione
                // de-enfasi in riproduzione: tone = 1 neutro, tone = 0 nastro consumato/scuro
                post1.design(Biquad::Type::HighShelf, fs, 3000.0f, -6.0f - 8.0f * (1.0f - tone), 0.707f);
                post2.design(Biquad::Type::LowShelf, fs, 90.0f, 2.5f, 1.0f); // head bump
                makeup = refIn / std::max(1.0e-3f, fastTanh(drive * refIn));
                break;
            }
        }
    }

    float fs = 48000.0f;
    Oversampler4x os;
    std::vector<float> clean;
    Biquad pre1, pre2, post1, post2;
    OnePole bw;
    DcBlocker dcOut;
    GainRamp level, mixRamp;
    int lastType = -1;
    float lastGain = -1.0f, lastTone = -1.0f;
    static constexpr float kOdMaxGainDb = 30.0f;
    static constexpr unsigned kDryMask = 15;       // anello da 16 campioni (>= kLatency + 1)
    float dryRing[kDryMask + 1] = {};
    unsigned dryPos = 0;
    float drive = 1.0f, makeup = 1.0f, fuzzBias = 0.1f;
};

} // namespace dsp

// AutoWah.h — wah automatico: filtro a variabili di stato (TPT) la cui frequenza è comandata da
//   Envelope  l'inviluppo del segnale (il filtro si apre sulla plettrata e si richiude: "quack" funk, Mu-Tron),
//   LFO       un oscillatore sinusoidale (wah che oscilla da solo),
//   Manual    solo la manopola Freq (la posizione del pedale; si può comandare con un pedale d'espressione MIDI).
// Tipo di filtro: passa-banda (wah classico), passa-basso ("yow"), passa-alto. «Range» è quanto si sposta dalla posizione
// di partenza «Freq», verso l'alto o (Direction = down) verso il basso. Voce Chitarra: 280 Hz…3,2 kHz; voce Basso:
// un'ottava sotto (140 Hz…1,6 kHz) e il passa-banda tiene la fondamentale. Andamento esponenziale (posizione ∝ ottave).
//
// Inviluppo (rifatto il 24/11: il primo, lineare in ampiezza, con Sens che spostava una soglia fissa e il rilascio
// esponenziale, teneva il filtro in cima per il 40-99 % del tempo oppure lo muoveva appena):
//  - picco del segnale su una finestra scorrevole [L, 2L] (L = 16 ms chitarra, 24 ms basso) con una discesa di
//    25/40 ms nei dB: sale subito e non ondula nemmeno col Si basso a 31 Hz;
//  - «livello»: lineare nei dB del picco su kWindowDb, con il tetto (il picco che apre del tutto) fissato da Sens, da
//    kTopDbSens0 a kTopDbSens1. Con l'ingresso calibrato dall'app (picco massimo −12 dBFS), a metà corsa una plettrata
//    forte apre del tutto e una leggera a metà;
//  - «accento»: quanto il picco supera il livello recente (fino a kAccentDb). Vale kAccentW della corsa e si spegne
//    con τ = Decay/3, così il filtro si riapre a ogni nota anche suonando legato e poi ridiscende al livello;
//  - Attack: costante di tempo della salita. Decay: tempo in cui il filtro torna del tutto alla partenza quando il
//    suono si ferma. La discesa è lineare in ottave, come negli envelope filter a fotoresistenza (Mu-Tron III).
// Volume: il picco del passa-banda cresce come √Q (girando il Q il volume resta quello), passa-basso e passa-alto a 1/√Q.
// Il coefficiente si aggiorna ogni 4 campioni; il conto prosegue fra i blocchi (uscita indipendente dalla dimensione del blocco).
#pragma once

#include "DspCommon.h"

namespace dsp {

class AutoWah {
public:
    static constexpr int kNumModes = 3, kNumTypes = 3, kNumVoices = 2;
    enum Mode { kEnvelope = 0, kLfo = 1, kManual = 2 };
    enum Type { kBandPass = 0, kLowPass = 1, kHighPass = 2 };
    enum Voice { kGuitar = 0, kBass = 1 };
    static constexpr float kFMin = 280.0f, kFMax = 3200.0f;            // voce Chitarra (Basso: metà)
    static constexpr float kWindowDb = 30.0f;                          // dinamica che fa percorrere tutto il Range
    static constexpr float kTopDbSens0 = -3.0f, kTopDbSens1 = -33.0f;  // picco (dBFS) che apre del tutto, Sens 0 e 1

    struct Settings {
        int mode = kEnvelope, type = kBandPass, voice = kGuitar;
        float freq01 = 0.3f, range01 = 0.7f, sens01 = 0.5f, q01 = 0.5f;
        float rateHz = 1.0f, attackMs = 5.0f, decayMs = 250.0f;
        bool down = false;
        float mix01 = 1.0f;
    };

    void prepare(float sampleRate) noexcept {
        fs = sampleRate;
        keep.setLowpass(kBassKeepHz, fs); // voce Basso: passa-basso fisso che tiene la fondamentale
        clear();
        set(Settings{});
        pos = 0.3f;
        updateCoefs();
    }

    void clear() noexcept {
        ic1 = ic2 = 0.0f;
        keep.clear();
        env = 0.0f; db = slowDb = -120.0f; curMax = prevMax = 0.0f; bucketPos = 0;
        phase = 0.0f; chunk = 0;
    }

    void set(const Settings& in) noexcept {
        s = in;
        s.mode = std::clamp(in.mode, 0, kNumModes - 1);
        s.type = std::clamp(in.type, 0, kNumTypes - 1);
        s.voice = std::clamp(in.voice, 0, kNumVoices - 1);
        q = 1.5f * std::pow(8.0f, std::clamp(in.q01, 0.0f, 1.0f)); // Q da 1,5 a 12
        k = 1.0f / q;
        const float dt = static_cast<float>(kChunk) / fs;           // secondi fra due aggiornamenti del filtro
        atkC = 1.0f - std::exp(-dt / (std::max(0.5f, in.attackMs) * 0.001f));
        relStep = dt / (std::max(5.0f, in.decayMs) * 0.001f);
        accC = 1.0f - std::exp(-dt / (std::max(5.0f, in.decayMs) * 0.001f * kAccentTau));
        topDb = kTopDbSens0 + (kTopDbSens1 - kTopDbSens0) * std::clamp(in.sens01, 0.0f, 1.0f);
        lfoInc = std::clamp(in.rateHz, 0.05f, 15.0f) / fs;
        mix = std::clamp(in.mix01, 0.0f, 1.0f);
        const bool bass = s.voice == kBass;
        bucketLen = std::max(1, static_cast<int>((bass ? kWinMsBass : kWinMsGuitar) * 0.001f * fs));
        dbRelC = 1.0f - std::exp(-dt / ((bass ? kDbRelMsBass : kDbRelMsGuitar) * 0.001f));
        fScale = bass ? 0.5f : 1.0f;
        // Manual: il pedale MIDI arriva a gradini (128 valori), si leviga di più
        smoothC = 1.0f - std::exp(-dt / (s.mode == kManual ? 0.015f : 0.0015f));
        norm = s.type == kBandPass ? kBpPeak * k * std::sqrt(q * (1.0f / kQRef)) : 1.0f / std::sqrt(q);
    }

    void process(float* x, int n) noexcept {
        for (int i = 0; i < n; ++i) {
            const float in = x[i];
            // massimo scorrevole su [L, 2L] campioni (due secchi da L): attacco immediato, nessuna ondulazione
            const float a = std::fabs(in);
            if (a > curMax) curMax = a;
            if (++bucketPos >= bucketLen) { prevMax = curMax; curMax = 0.0f; bucketPos = 0; }
            if (chunk == 0) control();
            if (++chunk >= kChunk) chunk = 0;
            phase += lfoInc; if (phase >= 1.0f) phase -= 1.0f;
            const float v3 = in - ic2;
            const float v1 = a1 * ic1 + a2 * v3;
            const float v2 = ic2 + a2 * ic1 + a3 * v3;
            ic1 = 2.0f * v1 - ic1;
            ic2 = 2.0f * v2 - ic2;
            // passa-basso fisso della voce Basso: del primo ordine, perché uno del secondo, in controfase col
            // passa-banda sotto la sua frequenza, scaverebbe un buco di 25-30 dB fra fondamentale e picco.
            // Sempre in moto: cambiando voce o tipo non riparte da uno stato vecchio.
            const float low = keep.lp(in);
            float wet;
            if (s.type == kBandPass) wet = v1 * norm + (s.voice == kBass ? low : 0.0f);
            else if (s.type == kLowPass) wet = v2 * norm;
            else wet = (in - k * v1 - v2) * norm;
            x[i] = in + mix * (wet - in);
        }
    }

    /// Posizione attuale del filtro 0…1 (per il test e per un eventuale indicatore).
    float position() const noexcept { return pos; }
    /// Frequenza centrale attuale (Hz).
    float centerHz() const noexcept { return fScale * kFMin * std::exp2(pos * kOctaves); }

private:
    static constexpr int kChunk = 4;
    static constexpr float kOctaves = 3.5145731f;  // log2(kFMax / kFMin)
    static constexpr float kQRef = 4.2426407f;     // Q a metà manopola: lì il picco del passa-banda è kBpPeak
    static constexpr float kBpPeak = 2.4f;         // +7,6 dB: in media il volume resta quello del pulito
    static constexpr float kBassKeepHz = 100.0f;
    static constexpr float kWinMsGuitar = 16.0f, kWinMsBass = 24.0f;    // finestra del picco: [L, 2L]
    static constexpr float kDbRelMsGuitar = 25.0f, kDbRelMsBass = 40.0f; // discesa del picco in dB
    static constexpr float kAccentDb = 8.0f;    // salto sul livello recente che vale l'accento pieno
    static constexpr float kAccentW = 0.6f;     // parte della corsa data dall'accento (il resto la dà il livello)
    static constexpr float kAccentTau = 1.0f / 3.0f; // l'accento si spegne con τ = Decay/3

    void control() noexcept {
        const float base = std::clamp(s.freq01, 0.0f, 1.0f), span = std::clamp(s.range01, 0.0f, 1.0f);
        const float dir = s.down ? -1.0f : 1.0f;
        float target;
        if (s.mode == kEnvelope) {
            const float pk = std::max(curMax, prevMax);
            const float dbIn = 6.0205999f * std::log2(std::max(pk, 1.0e-6f)); // 20·log10
            // sale subito, scende con un piccolo ritardo: riempie i buchi fra i picchi delle note basse
            if (dbIn > db) db = dbIn; else db += dbRelC * (dbIn - db);
            const float level = std::clamp(1.0f + (db - topDb) * (1.0f / kWindowDb), 0.0f, 1.0f);
            // accento sull'attacco: quanto il picco supera il livello recente (che non resta mai più di kAccentDb sotto)
            slowDb = std::max(slowDb, db - kAccentDb);
            slowDb += accC * (db - slowDb);
            const float acc = std::clamp((db - slowDb) * (1.0f / kAccentDb), 0.0f, 1.0f);
            const float u = level * ((1.0f - kAccentW) + kAccentW * acc);
            if (u > env) env += atkC * (u - env);
            else env = std::max(u, env - relStep);
            target = base + dir * span * env;
        } else if (s.mode == kLfo) {
            target = base + dir * span * (0.5f - 0.5f * std::cos(2.0f * kPi * phase));
        } else {
            target = base;
        }
        target = std::clamp(target, 0.0f, 1.0f);
        pos += smoothC * (target - pos);
        updateCoefs();
    }

    void updateCoefs() noexcept {
        const float f = fScale * kFMin * std::exp2(pos * kOctaves);
        const float g = std::tan(kPi * std::min(f, 0.45f * fs) / fs);
        a1 = 1.0f / (1.0f + g * (g + k));
        a2 = g * a1;
        a3 = g * a2;
    }

    float fs = 48000.0f;
    Settings s;
    float q = 4.0f, k = 0.25f, norm = 1.0f, mix = 1.0f, fScale = 1.0f;
    float atkC = 0, relStep = 0, accC = 0, topDb = -18.0f, lfoInc = 0, smoothC = 1.0f;
    float pos = 0.3f, phase = 0.0f, env = 0.0f, db = -120.0f, slowDb = -120.0f, dbRelC = 1.0f;
    float curMax = 0.0f, prevMax = 0.0f;
    int bucketPos = 0, bucketLen = 384;
    float a1 = 0, a2 = 0, a3 = 0, ic1 = 0, ic2 = 0;
    OnePole keep;
    int chunk = 0;
};

} // namespace dsp

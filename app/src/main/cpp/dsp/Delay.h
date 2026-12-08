// Delay.h — delay stereo multi-modello.
//   Modelli: 0 Digitale (pulito), 1 Analogico (BBD: ripetizioni scure e leggermente sature, lieve modulazione),
//            2 Nastro (wow & flutter, saturazione, bassi e alti attenuati), 3 Reverse (frammenti al contrario).
//   Opzioni: Ping-pong (rimbalzo L/R), Multi-testina (2-4 "testine" come gli echo a nastro), Shimmer
//            (pitch +12 nel feedback: ogni ripetizione sale di ottava), modulazione regolabile.
//   Ducking: le ripetizioni si abbassano mentre si suona e risalgono quando ci si ferma (ducked delay). Il rivelatore
//            guarda l'ingresso del delay; agisce solo sull'uscita delle ripetizioni, non sul feedback: quello che
//            era già nel buffer torna intero appena si smette di suonare.
//   Hold (7z20): l'ultimo giro del delay gira all'infinito, con l'ingresso chiuso (come il Repeat del TimeFactor e l'Hold
//            del Kemper). Nel giro la scrittura è una copia del loop letta alla posizione del tempo, senza filtri, saturazione
//            né shimmer: a riposo il tempo è un numero intero di campioni e la copia è identica bit per bit (Hermite con
//            frazione 0). Tempo «elastico»: muovendolo il loop si ricampiona e si piega come un nastro; «fermo»: il tempo nuovo
//            vale dal rilascio. Aggancio e rilascio con 30 ms di dissolvenza lineare (al più metà loop): niente click.
//   Tap tempo e suddivisioni sono gestiti dall'interfaccia, che imposta direttamente il tempo in ms.
//   Il filtro/saturazione è nel percorso di scrittura: ogni ripetizione si scurisce progressivamente.
#pragma once

#include <vector>
#include "DspCommon.h"
#include "PitchShifter.h"

namespace dsp {

class StereoDelay {
public:
    enum Model { kDigital = 0, kAnalog, kTape, kReverse, kNumModels };
    static constexpr float kMaxDelayMs = 2000.0f;
    static constexpr int kNumPatterns = 5;
    /// Dissolvenza dell'hold (aggancio e rilascio), al più metà del loop.
    static constexpr float kHoldFadeMs = 30.0f;
    /// Stato dell'hold riportato all'interfaccia.
    enum HoldState { kHoldOff = 0, kHoldOn = 1, kHoldReleasing = 2 };

    /// Alloca: solo a stream fermo.
    void prepare(float sampleRate) {
        fs = sampleRate;
        // Il reverse legge fino a 2x il tempo: buffer da 2 * max + margine
        const size_t size = nextPow2(static_cast<size_t>((2.0f * kMaxDelayMs + 100.0f) * 0.001f * fs));
        for (auto& l : lines) { l.buf.assign(size, 0.0f); }
        mask = size - 1;
        w = 0;
        smoothCoef = onePoleCoef(80.0f, fs);
        duckEnvAtt = onePoleCoef(1.0f, fs); duckEnvRel = onePoleCoef(80.0f, fs);
        duckAtt = onePoleCoef(6.0f, fs); duckAmtCoef = onePoleCoef(20.0f, fs);
        duckRel = onePoleCoef(duckRelMs * kDuckTauPerRecovery, fs);
        duckEnv = duckGr = duckAmtSm = 0.0f;
        dSm = targetDelay;
        lfoA.reset(0.0f); lfoWow.reset(0.3f); lfoFlut.reset(0.7f);
        for (auto& p : shifters) p.prepare(fs, 50.0f);
        lastModel = -1; lastTone = -1.0f;
        revPhase = 0.0; revLen[0] = revLen[1] = targetDelay;
        holdReq = false;
        clear();
    }

    void clear() noexcept {
        for (auto& l : lines) { std::fill(l.buf.begin(), l.buf.end(), 0.0f); l.hp.clear(); l.lp1.clear(); l.lp2.clear(); }
        for (auto& p : shifters) p.clear();
        drift = 0.0f;
        duckEnv = duckGr = 0.0f;
        clearPos = 0;
        snap = true;
        resetHold();
    }

    /// Azzeramento a rate (max "chunk" campioni per linea a chiamata): i buffer sono grandi (MB) e un
    /// memset unico potrebbe sforare il tempo di una callback. Ritorna true quando ha finito.
    bool clearIncremental(size_t chunk) noexcept {
        const size_t size = lines[0].buf.size();
        if (clearPos >= size) return true;
        const size_t end = std::min(size, clearPos + chunk);
        for (auto& l : lines) std::fill(l.buf.begin() + static_cast<long>(clearPos), l.buf.begin() + static_cast<long>(end), 0.0f);
        clearPos = end;
        if (clearPos >= size) {
            for (auto& l : lines) { l.hp.clear(); l.lp1.clear(); l.lp2.clear(); }
            for (auto& p : shifters) p.clear();
            snap = true;
            return true;
        }
        return false;
    }
    /// La coda è finita (blocco inattivo): il buffer si azzera a rate e l'hold, se c'era, finisce.
    void beginIncrementalClear() noexcept { clearPos = 0; resetHold(); }

    /// Hold: on = richiesta (il motore la passa una volta per blocco, prima di setParams). elastic = durante l'hold il tempo
    /// resta vivo e il loop si piega come un nastro; altrimenti il tempo nuovo vale dal rilascio (nel Reverse sempre fermo).
    void setHold(bool on, bool elastic) noexcept { holdReq = on; holdElastic = elastic; }
    /// kHoldOff, kHoldOn (anche durante l'aggancio) o kHoldReleasing.
    int holdState() const noexcept { return !holdLatched ? kHoldOff : (holdReq ? kHoldOn : kHoldReleasing); }
    /// Lunghezza del loop in campioni mentre l'hold è agganciato (0 altrimenti). Per i test.
    float holdLoopSamples() const noexcept {
        return !holdLatched ? 0.0f : (lastModel == kReverse ? static_cast<float>(holdLen) : dSm);
    }

    /// duck = 0..1 (quanto si abbassano le ripetizioni suonando, fino a -36 dB), duckReleaseMs = tempo con cui
    /// tornano (entro 3 dB, a ducking pieno) dopo la fine della nota: la costante di tempo è un 2,5-esimo.
    /// Durante l'hold valgono subito solo Ripetizioni (decide la coda al rilascio), Livello, Modulazione, ducking (che però
    /// resta sospeso) e, se elastico, il tempo; modello, ping-pong, multi-testina, tono e shimmer arrivano con la prima
    /// chiamata dopo il rilascio (il motore la fa a ogni blocco con i valori in uso).
    void setParams(int model, float timeMs, float feedback, float mix, float tone, float mod,
                   bool pingPong, bool multi, int pattern, float shimmer,
                   float duck = 0.0f, float duckReleaseMs = 400.0f) noexcept {
        const float td = std::clamp(timeMs, 5.0f, kMaxDelayMs) * 0.001f * fs;
        fb = std::clamp(feedback, 0.0f, 0.95f);
        wet = std::clamp(mix, 0.0f, 1.0f);
        modAmt = std::clamp(mod, 0.0f, 1.0f);
        duckAmt = std::clamp(duck, 0.0f, 1.0f);
        duckReleaseMs = std::clamp(duckReleaseMs, 50.0f, 3000.0f);
        if (duckReleaseMs != duckRelMs) { duckRelMs = duckReleaseMs; duckRel = onePoleCoef(duckRelMs * kDuckTauPerRecovery, fs); }
        if (holdLatched) {
            // tempo elastico: si piega il loop; arrotondato al campione, così a riposo la copia resta esatta
            if (holdElastic && lastModel != kReverse) targetDelay = std::round(td);
            return;
        }
        model = std::clamp(model, 0, kNumModels - 1);
        targetDelay = td;
        if (snap) { // prima attivazione: niente "glissato" dal tempo precedente
            dSm = targetDelay; revLen[0] = revLen[1] = targetDelay; revPhase = 0.0; wetCur = wet; snap = false;
        }
        pp = pingPong;
        shim = std::clamp(shimmer, 0.0f, 1.0f);
        if (multi) {
            static constexpr float kPat[kNumPatterns][4] = {
                {1.0f / 3.0f, 2.0f / 3.0f, 1.0f, 0}, // terzine
                {0.5f, 1.0f, 0, 0},                  // 1/2 + 1
                {0.25f, 0.75f, 1.0f, 0},             // "puntato"
                {0.5f, 0.75f, 1.0f, 0},
                {0.25f, 0.5f, 0.75f, 1.0f}};         // 4 testine
            static constexpr int kCount[kNumPatterns] = {3, 2, 3, 3, 4};
            const int p = std::clamp(pattern, 0, kNumPatterns - 1);
            numHeads = kCount[p];
            for (int h = 0; h < numHeads; ++h) heads[h] = kPat[p][h];
            headGain = numHeads == 2 ? 0.85f : 0.7f;
        } else {
            numHeads = 1; heads[0] = 1.0f; headGain = 1.0f;
        }
        if (model != lastModel || tone != lastTone) {
            configureFilters(model, std::clamp(tone, 0.0f, 1.0f));
            lastModel = model; lastTone = tone;
        }
        switch (model) {
            case kAnalog: lfoA.setRate(0.45f, fs); break;
            case kTape: lfoWow.setRate(0.55f, fs); lfoFlut.setRate(6.5f, fs); break;
            default: lfoA.setRate(0.8f, fs); break;
        }
    }

    /// Stereo in-place: aggiunge le ripetizioni. feed0/feed1 = rampa del segnale inviato al delay
    /// (a effetto spento l'ingresso si chiude ma le code continuano: "trails").
    void process(float* L, float* R, int n, float feed0, float feed1) noexcept {
        if (lastModel == kReverse) { processReverse(L, R, n, feed0, feed1); return; }

        float* a = lines[0].buf.data();
        float* b = lines[1].buf.data();
        const size_t m = mask;
        const float feedInc = (feed1 - feed0) / static_cast<float>(n);
        float feed = feed0;
        const float wetInc = (wet - wetCur) / static_cast<float>(n); // Livello in rampa: niente gradini sul loop dell'hold
        float wv = wetCur;
        const int model = lastModel;
        const float maxPos = static_cast<float>(m) - 4.0f;

        for (int i = 0; i < n; ++i) {
            holdTick();
            if (!holdLatched) {
                dSm = targetDelay + smoothCoef * (dSm - targetDelay);
            } else {
                // Durante l'hold lo scorrimento è uno scarto che decade fino a zero: il filtro classico in float si ferma a
                // qualche campione dal bersaglio (da 2 a 15 secondo il tempo) e la copia cadrebbe fra i campioni.
                if (targetDelay != holdTarget) { holdOff = dSm - targetDelay; holdTarget = targetDelay; }
                holdOff *= smoothCoef;
                if (std::fabs(holdOff) < 1.0e-3f) holdOff = 0.0f;
                dSm = targetDelay + holdOff;
            }
            const float mod = modulation(model);
            feed += feedInc;
            wv += wetInc;
            const float in = 0.5f * (L[i] + R[i]) * feed;
            const float dg = duckGain(L[i], R[i]); // guardare l'ingresso PRIMA di sommare le ripetizioni

            float wetA = 0.0f, wetB = 0.0f, lastA = 0.0f, lastB = 0.0f;
            for (int h = 0; h < numHeads; ++h) {
                const float pos = std::clamp(dSm * heads[h] + mod, 3.0f, maxPos);
                const float ta = read(a, m, pos);
                wetA += ta; lastA = ta;
                if (pp) { const float tb = read(b, m, pos); wetB += tb; lastB = tb; }
            }

            if (pp) {
                const float fa = shimmer(0, lastB), fbk = shimmer(1, lastA);
                float na = shape(lines[0], in + fb * fa, model);
                float nb = shape(lines[1], fb * fbk, model);
                if (holdLatched) { // copia incrociata: il rimbalzo L/R continua
                    na = holdMix(na, read(b, m, dSm));
                    nb = holdMix(nb, read(a, m, dSm));
                }
                a[w] = na; b[w] = nb;
                L[i] += wetA * headGain * wv * dg;
                R[i] += wetB * headGain * wv * dg;
            } else {
                float na = shape(lines[0], in + fb * shimmer(0, lastA), model);
                if (holdLatched) na = holdMix(na, read(a, m, dSm));
                a[w] = na;
                const float o = wetA * headGain * wv * dg;
                L[i] += o; R[i] += o;
            }
            w = (w + 1) & m;
        }
        wetCur = wet;
    }

private:
    struct Line { std::vector<float> buf; OnePole hp, lp1, lp2; };

    inline float read(const float* b, size_t m, float delay) const noexcept {
        const float pos = static_cast<float>(w) - delay;
        const float fl = std::floor(pos);
        const float t = pos - fl;
        const size_t i0 = static_cast<size_t>(static_cast<long>(fl)) & m;
        return hermite(b[(i0 - 1) & m], b[i0], b[(i0 + 1) & m], b[(i0 + 2) & m], t);
    }

    inline void resetHold() noexcept { holdLatched = false; holdX = 0.0f; holdOff = 0.0f; }

    /// Scrittura durante l'hold: dalla normale (ingresso + feedback) alla copia del loop. A dissolvenza finita è la copia
    /// esatta (senza il giro di arrotondamento di normal + 1·(copy − normal)).
    inline float holdMix(float normal, float copy) const noexcept { return holdX >= 1.0f ? copy : normal + holdX * (copy - normal); }

    /// Avanza l'hold di un campione: aggancio al primo campione con la richiesta, dissolvenze in entrata e in uscita.
    inline void holdTick() noexcept {
        if (holdReq && !holdLatched) {
            holdLatched = true;
            const float len = lastModel == kReverse ? revLen[0] : dSm;
            holdLen = static_cast<size_t>(std::max(2L, std::lround(len)));
            const float r = std::min(kHoldFadeMs * 0.001f * fs, 0.5f * static_cast<float>(holdLen));
            holdStep = r >= 1.0f ? 1.0f / r : 1.0f;
            // tempo intero: fermo resta qui fino al rilascio; elastico lo aggiorna setParams (arrotondato); nel Reverse le
            // finestre ripartono lunghe esattamente un loop
            targetDelay = static_cast<float>(holdLen);
            holdTarget = targetDelay;
            holdOff = dSm - targetDelay;
        }
        if (!holdLatched) return;
        if (holdReq) holdX = std::min(1.0f, holdX + holdStep);
        else {
            holdX = std::max(0.0f, holdX - holdStep);
            if (holdX <= 0.0f) resetHold(); // i parametri in attesa arrivano con il prossimo setParams
        }
    }

    inline float modulation(int model) noexcept {
        float v = 0.0f;
        switch (model) {
            case kAnalog: v = lfoA.sin() * (0.0010f * fs * modAmt); lfoA.tick(); break;
            case kTape: {
                drift = noise.next() * 0.02f + drift * 0.9996f; // deriva lenta casuale (deviazione ~±1)
                v = (lfoWow.sin() * 0.0022f + lfoFlut.sin() * 0.00022f + drift * 0.0008f) * fs * modAmt;
                lfoWow.tick(); lfoFlut.tick();
                break;
            }
            default:
                if (modAmt > 0.0f) { v = lfoA.sin() * (0.0006f * fs * modAmt); lfoA.tick(); }
                break;
        }
        return v;
    }

    /// Guadagno di ducking per questo campione (1 = nessuna riduzione). Rivelatore di picco sull'ingresso
    /// (attacco 1 ms, rilascio 80 ms) -> finestra -48…-34 dBFS -> stato 0..1 con attacco 6 ms e rilascio scelto
    /// dall'utente (tempo di recupero / 2,5) -> riduzione fino a 36 dB (kDuckNepers). A ducking spento non fa nulla e non costa nulla.
    /// Durante l'hold è sospeso (ci si suona sopra): la quantità scivola a zero in ~20 ms e torna al rilascio.
    inline float duckGain(float inL, float inR) noexcept {
        const float amt = (holdLatched && holdReq) ? 0.0f : duckAmt;
        duckAmtSm = amt + duckAmtCoef * (duckAmtSm - amt);
        if (duckAmtSm < 1.0e-4f) { duckEnv = duckGr = 0.0f; return 1.0f; }
        const float x = std::fabs(0.5f * (inL + inR));
        duckEnv = x + (x > duckEnv ? duckEnvAtt : duckEnvRel) * (duckEnv - x);
        float d = (duckEnv - kDuckLo) * (1.0f / (kDuckHi - kDuckLo));
        d = std::clamp(d, 0.0f, 1.0f);
        d = d * d * (3.0f - 2.0f * d);
        duckGr = d + (d > duckGr ? duckAtt : duckRel) * (duckGr - d);
        return std::exp(-kDuckNepers * duckAmtSm * duckGr);
    }

    inline float shimmer(int k, float x) noexcept {
        if (shim <= 0.001f) return x;
        return x + shim * (shifters[k].process(x) - x);
    }

    static inline float shape(Line& l, float x, int model) noexcept {
        float y = l.lp1.lp(l.hp.hp(x));
        switch (model) {
            case kAnalog: y = fastTanh(l.lp2.lp(y) * 1.2f) * (1.0f / 1.2f); break; // 12 dB/oct + BBD soft clip
            case kTape: y = fastTanh(y * 1.4f) * (1.0f / 1.4f); break;
            default: y = std::clamp(y, -2.0f, 2.0f); break;
        }
        return y;
    }

    void configureFilters(int model, float tone) noexcept {
        float lp, hp;
        switch (model) {
            case kAnalog: lp = 900.0f * std::exp2(tone * 2.7f); hp = 60.0f; break;   // 0.9..5.9 kHz
            case kTape: lp = 1500.0f * std::exp2(tone * 2.7f); hp = 140.0f; break;   // 1.5..9.7 kHz
            default: lp = 1500.0f * std::exp2(tone * 3.7f); hp = 30.0f; break;       // 1.5..19.5 kHz
        }
        for (auto& l : lines) {
            l.lp1.setLowpass(lp, fs); l.lp2.setLowpass(lp * 1.3f, fs);
            l.hp.setLowpass(hp, fs); // hp() usa lo stesso polo
        }
    }

    // Reverse: due testine che leggono all'indietro segmenti lunghi "time", con finestra sin^2.
    // Hold: copia intera del loop (holdLen campioni) e tempo fermo; le finestre si riallineano al loop al loro giro.
    void processReverse(float* L, float* R, int n, float feed0, float feed1) noexcept {
        float* a = lines[0].buf.data();
        const size_t m = mask;
        const float feedInc = (feed1 - feed0) / static_cast<float>(n);
        float feed = feed0;
        const float wetInc = (wet - wetCur) / static_cast<float>(n);
        float wv = wetCur;
        for (int i = 0; i < n; ++i) {
            holdTick();
            feed += feedInc;
            wv += wetInc;
            const float in = 0.5f * (L[i] + R[i]) * feed;
            const float dg = duckGain(L[i], R[i]);
            float out = 0.0f;
            for (int h = 0; h < 2; ++h) {
                double p = revPhase + 0.5 * h;
                if (p >= 1.0) p -= 1.0;
                // fase in double: in float l'accumulo arrotondava il passo (fino a ±0,03 %) e la lettura cadeva fra i campioni
                // con una frazione che girava lenta; sul loop fermo dell'hold gli acuti «respiravano». Così la frazione resta ferma.
                const float pos = static_cast<float>(3.0 + 2.0 * revLen[h] * p);
                const float pf = static_cast<float>(p);
                const float q = pf * (1.0f - pf);
                const float g = 16.0f * q / (5.0f - 4.0f * q);
                out += read(a, m, pos) * g * g;
            }
            const double prev = revPhase;
            revPhase += 1.0 / std::max(64.0, static_cast<double>(revLen[0]));
            if (revPhase >= 1.0) { revPhase -= 1.0; revLen[0] = targetDelay; }       // testina 0 riparte
            if (prev < 0.5 && revPhase >= 0.5) revLen[1] = targetDelay;              // testina 1 riparte
            float na = shape(lines[0], in + fb * shimmer(0, out), kDigital);
            if (holdLatched) na = holdMix(na, a[(w - holdLen) & m]);
            a[w] = na;
            const float o = out * wv * dg;
            L[i] += o; R[i] += o;
            w = (w + 1) & m;
        }
        wetCur = wet;
    }

    static constexpr float kDuckLo = 0.004f;                 // -48 dBFS: sotto, non si abbassa
    static constexpr float kDuckHi = 0.020f;                 // -34 dBFS: sopra, abbassamento pieno
    static constexpr float kDuckNepers = 4.1447f;            // 36 dB (ln10/20 · 36)
    static constexpr float kDuckTauPerRecovery = 0.4f;       // a ducking pieno si torna entro 3 dB dopo 2,5 costanti di tempo
    float duckAmt = 0.0f, duckAmtSm = 0.0f, duckEnv = 0.0f, duckGr = 0.0f, duckRelMs = 400.0f;
    float duckEnvAtt = 0.0f, duckEnvRel = 0.0f, duckAtt = 0.0f, duckRel = 0.0f, duckAmtCoef = 0.0f;
    float fs = 48000.0f;
    Line lines[2];
    PitchShifter shifters[2];
    size_t mask = 0, w = 0;
    float smoothCoef = 0.0f, dSm = 18000.0f, targetDelay = 18000.0f;
    float fb = 0.35f, wet = 0.3f, wetCur = 0.3f, modAmt = 0.3f, shim = 0.0f;
    bool pp = false;
    int numHeads = 1;
    float heads[4] = {1.0f, 0, 0, 0};
    float headGain = 1.0f;
    int lastModel = -1;
    float lastTone = -1.0f;
    SineLfo lfoA, lfoWow, lfoFlut;
    Noise noise;
    float drift = 0.0f;
    double revPhase = 0.0;
    float revLen[2] = {18000.0f, 18000.0f};
    size_t clearPos = 0;
    bool snap = true;
    // hold
    bool holdReq = false, holdElastic = true, holdLatched = false;
    float holdX = 0.0f, holdStep = 1.0f, holdTarget = 0.0f, holdOff = 0.0f;
    size_t holdLen = 18000;
};

} // namespace dsp

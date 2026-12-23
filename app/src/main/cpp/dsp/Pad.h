// Pad.h — congelamento («freeze») alla Electro-Harmonix Deep Freeze (progetto: DECISIONI 7z21).
//
// Il Pad prende l'ultima nota (o le ultime note) appena suonate, senza l'attacco della plettrata, e la tiene all'infinito.
// Non è un loop: è un congelamento SPETTRALE, quindi niente giunti, niente periodo, niente clic.
//
//   ingresso del blocco ─► anello degli ultimi ~2,7 s ─► (alla cattura) finestra di Hann da N campioni, due FFT sfalsate di
//                          N/8 ─► picchi con le loro regioni d'influenza e la frequenza istantanea di ognuno ─► uno «strato»
//   ingresso DI della catena ─► rivelatore d'attacchi (passa-alto 1,5 kHz, inviluppo veloce contro lento, 80 ms refrattari)
//   strati ─► sintesi: ogni N/4 campioni un fotogramma per voce; la fase di ogni picco avanza alla sua frequenza e i bin della
//             sua regione lo seguono con lo scarto di fase misurato (identity phase locking, Laroche–Dolson): ogni parziale
//             resta una sinusoide coerente. IFFT, finestra di Hann, sovrapposizione 4x (Σ w² = 1,5).
//
// N = 4096 a 44,1/48 kHz (85 ms), 8192 sopra i 50 kHz. Le fasi sono in double: lo stesso suono per ore.
//
// Scelte dell'implementazione (rispetto al progetto):
//  * Ogni strato è una VOCE con la sua IFFT e il suo inviluppo campione per campione: attacchi veloci (5 ms), rilasci e
//    dissolvenze indipendenti per strato. Le griglie dei fotogrammi delle voci sono sfalsate di N/16: le IFFT non cadono
//    nello stesso callback. Costo: una IFFT da N ogni N/4 campioni per strato (una IFFT da 4096 costa ~20–50 µs).
//  * La fase del picco è la fase vera della sinusoide al centro del fotogramma (ogni regione è normalizzata con la fase
//    del suo picco, corretta per lo scarto frazionario): due forme della stessa parziale si sommano in fase.
//  * Gliss: le parziali che scivolano si disegnano come «nucleo» (la trasformata esatta di una sinusoide con finestra di
//    Hann, alla frequenza frazionaria del momento) più il «residuo» della regione (regione − nucleo) spostato di bin interi.
//    All'inizio nucleo + residuo = la regione di partenza, alla fine = quella d'arrivo: nessun salto. Una nota nuova durante
//    la scivolata riparte da dove la parziale è arrivata (portamento come in un synth).
//  * Deterministico: comandi letti a inizio blocco, tutto il resto su una griglia fissa di N/16 campioni (lavoro delle
//    catture, fotogrammi, partenza delle voci): con gli stessi istanti dei comandi l'uscita non dipende dalla dimensione del
//    blocco. Niente thread a parte, niente allocazioni in process() (tutto in prepare()).
//
// Cattura senza attacco (la protezione di Cockerell): la finestra comincia almeno kExclude dopo l'ultimo attacco del DI; se
// si preme durante l'attacco la cattura aspetta la prima finestra pulita (≈ 0,13 s dalla plettrata); se si preme in ritardo
// (corde stoppate: finestra più di 30 dB sotto la nota) guarda indietro fino a 0,5 s. Memoria: media in potenza delle
// finestre pulite e non silenziose degli ultimi T secondi (fino a 2 s); la forma di ogni picco viene dalla finestra in cui era
// più forte.
//
// Ascolto: l'anello e il rivelatore girano quando il Pad è acceso, quando il motore dice che è sulla Board (anche spento),
// e durante una cattura. Altrimenti zero CPU: una pressione con il Pad nascosto cattura dalla pressione in poi (salta
// kExclude, poi la finestra: il suono entra ~0,13 s dopo).
#pragma once

#include <algorithm>
#include <array>
#include <atomic>
#include <cmath>
#include <cstdint>
#include <cstring>
#include <vector>

#include "DspCommon.h"
#include "RealFft.h"

namespace dsp {

class Pad {
public:
    /// Comandi dal thread dell'interfaccia (logica dei tocchi in Kotlin: PadLogic).
    enum Command : int {
        kCmdNone = 0,
        kCmdLatch = 1,    // cattura uno strato nuovo; gli strati di prima × Strati (letto ora)
        kCmdMoment = 2,   // cattura; quello che suonava si rilascia; il nuovo entra con l'attacco del Moment
        kCmdRelease = 3,  // rilascio del Moment: tutto sfuma col rilascio; le catture in attesa si annullano
        kCmdClear = 4,    // svuota: tutto sfuma in kClearFade, catture annullate, tenuta tolta
        kCmdUndo = 5,     // toglie l'ultimo strato e ridà il livello che aveva tolto agli altri
        kCmdHoldOn = 6,   // Auto: non accetta note nuove e tiene il congelato (anche il decadimento si ferma)
        kCmdHoldOff = 7,
    };
    enum Mode : int { kLatch = 0, kMoment = 1, kAuto = 2 };
    /// Stato per l'interfaccia (bit di flags()).
    enum Flag : int { kFlagCapturing = 1, kFlagFrozen = 2, kFlagHeld = 4, kFlagListening = 8 };

    struct Settings {
        int mode = kLatch;
        float dryDb = 0.0f;      // −60 = niente pulito (a Pad acceso)
        bool muteWhenOff = false; // a Pad spento il pulito non passa (7z51)
        float effectDb = 0.0f;   // −60 = niente congelato; 0 dB = il livello della nota catturata (l'app parte da −9: 7z21)
        float speed = 0.0f;      // 0..1: Strati (Latch), velocità (Moment), decadimento o attacco (Auto)
        float gliss = 0.0f;      // 0 spento … 1 = 4 s
        bool autoAttack = false; // Auto: Velocità = attacco (senza decadimento) invece del decadimento
        float sens = 0.5f;       // Auto: soglia d'attacco da −12 (0) a −48 dBFS (1)
        float memory = 0.0f;     // 0 = ultimo istante … 1 = ultimi 2 s
        float character = 0.15f; // 0 = fasi agganciate (fermo) … 1 = diffuso
        float tone = 0.5f;       // 0,5 = piatto; sotto scurisce, sopra schiarisce (sopra i 500 Hz)
    };

    // ---------------------------------------------------------------- costanti
    static constexpr int kMaxVoices = 10;      // 8 strati + 2 che sfumano
    static constexpr int kMaxLayers = 8;       // il nono strato fa sfumare il più vecchio
    static constexpr int kMaxPeaks = 192;      // parziali per cattura (le più forti)
    static constexpr int kMaxParts = 2 * kMaxPeaks; // in una scivolata: quelle di prima + quelle nuove
    static constexpr int kRegionHalf = 24;     // regione di un picco: al massimo ±24 bin
    static constexpr int kMaxMemWin = 32;      // finestre della Memoria (passo N: 2 s a 48 kHz = 24)
    static constexpr int kMaxJobs = 4;         // catture in coda
    static constexpr int kUnitsPerTick = 3;    // FFT della cattura per tick (N/16 campioni)
    static constexpr int kCmdQueue = 64;
    static constexpr float kExclude = 0.040f;  // la finestra comincia almeno 40 ms dopo un attacco
    static constexpr float kOnsetRatio = 6.0f; // attacco: potenza veloce (1 ms) sopra 6× la lenta (60 ms) del passa-alto
    static constexpr float kRefractory = 0.080f;
    static constexpr float kMaxWait = 0.5f;    // oltre: si prende la finestra più recente così com'è
    static constexpr float kLookback = 0.5f;
    static constexpr float kLatchAttack = 0.020f;
    static constexpr float kLayerRamp = 0.050f; // strati attenuati dalla pressione nuova
    static constexpr float kReplaceFade = 0.060f;
    static constexpr float kOldestFade = 0.100f;
    static constexpr float kClearFade = 0.200f;
    static constexpr float kUndoFade = 0.100f;
    static constexpr float kAutoDecayAttack = 0.020f;
    static constexpr float kDryRamp = 0.020f;
    static constexpr float kMinDb = -60.0f;    // Dry ed Effetto a −60 dB = spenti

    // ---------------------------------------------------------------- tarature (anche per i test e per l'interfaccia)
    /// Latch: guadagno degli strati di prima alla pressione (0 = il nuovo sostituisce).
    static float latchLayerGain(float speed) noexcept { const float g = std::clamp(speed, 0.0f, 1.0f); return g < 0.01f ? 0.0f : g; }
    /// Moment: attacco da 5 ms a 2 s, ~200 ms a metà corsa (come lo Slow del Freeze misurato da SOS).
    static float momentAttackSec(float speed) noexcept { return 0.005f * std::pow(400.0f, std::pow(std::clamp(speed, 0.0f, 1.0f), 0.7f)); }
    /// Moment: rilascio sempre più lento dell'attacco (×5), da 50 ms a 8 s (~1 s a metà corsa).
    static float momentReleaseSec(float speed) noexcept { return std::clamp(5.0f * momentAttackSec(speed), 0.05f, 8.0f); }
    /// Auto, decadimento: T60 da 0,15 a 20 s; al massimo non decade (≤ 0 = infinito).
    static float autoT60Sec(float speed) noexcept {
        const float s = std::clamp(speed, 0.0f, 1.0f);
        return s >= 0.995f ? -1.0f : 0.15f * std::pow(20.0f / 0.15f, s);
    }
    /// Auto, attacco: da 5 ms a 3 s, senza decadimento.
    static float autoAttackSec(float speed) noexcept { return 0.005f * std::pow(600.0f, std::clamp(speed, 0.0f, 1.0f)); }
    /// Gliss: 0 = spento, poi fino a 4 s (1 s a metà corsa).
    static float glissSec(float g) noexcept { const float x = std::clamp(g, 0.0f, 1.0f); return x < 0.01f ? 0.0f : std::max(0.03f, 4.0f * x * x); }
    /// Auto: soglia d'attacco sul DI calibrato (picco −12 dBFS), da −12 a −48 dBFS.
    static float sensThresholdDb(float sens) noexcept { return -12.0f - 36.0f * std::clamp(sens, 0.0f, 1.0f); }
    /// Memoria: 0 = una finestra sola (ultimo istante), poi fino a 2 s.
    static float memorySec(float m) noexcept { const float x = std::clamp(m, 0.0f, 1.0f); return x < 0.01f ? 0.0f : 2.0f * std::pow(x, 1.5f); }
    /// Tono: pendenza sopra i 500 Hz, da −6 dB/ottava (0) a +2 dB/ottava (1); 0,5 = piatto.
    static float toneSlopeDbOct(float tone) noexcept {
        const float t = std::clamp(tone, 0.0f, 1.0f);
        return t < 0.5f ? -12.0f * (0.5f - t) : 4.0f * (t - 0.5f);
    }
    /// Dimensione della FFT per la frequenza di lavoro.
    static int fftSizeFor(double sampleRate) noexcept { return sampleRate > 50000.0 ? 8192 : 4096; }

    // ---------------------------------------------------------------- thread di controllo
    /// Alloca tutto (stream fermo). Svuota: niente strati, niente catture.
    void prepare(double sampleRate) {
        fs = static_cast<float>(sampleRate);
        N = fftSizeFor(sampleRate);
        h = N / 2; H = N / 4; S = N / 16; D = N / 8;
        fft.init(N);
        win.assign(N, 0.0f);
        for (int i = 0; i < N; ++i) win[i] = 0.5f - 0.5f * std::cos(2.0f * kPi * static_cast<float>(i) / static_cast<float>(N));
        const size_t ringWanted = static_cast<size_t>(2.7 * sampleRate);
        ringSize = static_cast<int>(nextPow2(ringWanted));
        ringMask = ringSize - 1;
        ring.assign(ringSize, 0.0f);
        segCount = ringSize / S;
        segMask = segCount - 1;
        segE.assign(segCount, 0.0f);
        frame.assign(N, 0.0f);
        for (auto* v : {&re1, &im1, &re2, &im2, &mag, &powSum, &powMax, &tilt, &tiltLog, &yr, &yi}) v->assign(h + 1, 0.0f);
        argK.assign(h + 1, 0);
        cand.assign(h, 0);
        stage.parts.assign(kMaxPeaks, StagedPart{});
        stage.pr.assign(h + 1, 0.0f);
        stage.pi.assign(h + 1, 0.0f);
        for (int b = 0; b <= h; ++b) {
            const float f = static_cast<float>(b) * fs / static_cast<float>(N);
            tiltLog[b] = std::log2(std::max(f, 500.0f) / 500.0f);
            tilt[b] = 1.0f;
        }
        lastTone = 0.5f;
        for (auto& v : voices) {
            v.ola.assign(N, 0.0f);
            v.pr.assign(2 * (h + 1), 0.0f);
            v.pi.assign(2 * (h + 1), 0.0f);
            v.parts.assign(kMaxParts, Part{});
            v.drR.assign(h + 1, 1.0f);
            v.drI.assign(h + 1, 0.0f);
            v.drD.assign(h + 1, 0.0f);
        }
        // tempi in campioni
        exclude = static_cast<int64_t>(std::lround(kExclude * fs));
        refractory = static_cast<int64_t>(std::lround(kRefractory * fs));
        maxWait = static_cast<int64_t>(std::lround(kMaxWait * fs));
        lookback = static_cast<int64_t>(std::lround(kLookback * fs));
        ringMargin = static_cast<int64_t>(std::lround(0.2 * fs));
        // rivelatore d'attacchi: passa-alto di Butterworth a 1,5 kHz
        {
            const double w0 = 2.0 * 3.14159265358979323846 * 1500.0 / sampleRate;
            const double c = std::cos(w0), al = std::sin(w0) / (2.0 * 0.70710678);
            const double a0 = 1.0 + al;
            hb0 = static_cast<float>((1.0 + c) / 2.0 / a0); hb1 = static_cast<float>(-(1.0 + c) / a0); hb2 = hb0;
            ha1 = static_cast<float>(-2.0 * c / a0); ha2 = static_cast<float>((1.0 - al) / a0);
        }
        fastRel = std::exp(-1.0f / (0.001f * fs));
        slowCoef = std::exp(-1.0f / (0.060f * fs));
        peakRel = std::exp(-1.0f / (0.050f * fs));
        dryStep = 1.0f / std::max(1.0f, kDryRamp * fs);
        reset();
    }

    /// Svuota tutto (anche all'avvio del motore e a ogni cambio di frequenza).
    void reset() noexcept {
        now = 0;
        listening = false;
        ringValidFrom = 0;
        segAcc = 0.0f;
        std::fill(segE.begin(), segE.end(), 0.0f);
        resetDetector();
        onsetCount = 0;
        jobHead = jobTail = 0;
        anaStage = 0;
        armed = -1;
        held = false;
        for (auto& v : voices) killVoice(v);
        dryG = 1.0f;
        effG = 1.0f;
        effInit = false;
        lastCaptureEnd = -1;
        lastCaptureParts = 0;
        captures = 0;
        // coda dei comandi svuotata dal lato di chi legge (chi scrive può essere al lavoro: la coda resta coerente)
        cmdHead.store(cmdTail.load(std::memory_order_acquire), std::memory_order_release);
        layersOut.store(0, std::memory_order_relaxed);
        flagsOut.store(0, std::memory_order_relaxed);
    }

    // ---------------------------------------------------------------- qualsiasi thread
    /// Comando dal thread dell'interfaccia (un solo produttore). false se la coda è piena.
    bool push(int cmd) noexcept {
        const uint32_t t = cmdTail.load(std::memory_order_relaxed);
        if (t - cmdHead.load(std::memory_order_acquire) >= static_cast<uint32_t>(kCmdQueue)) return false;
        cmdBuf[t % kCmdQueue].store(static_cast<uint8_t>(cmd), std::memory_order_relaxed);
        cmdTail.store(t + 1, std::memory_order_release);
        return true;
    }
    bool hasCommands() const noexcept { return cmdHead.load(std::memory_order_relaxed) != cmdTail.load(std::memory_order_acquire); }
    /// Strati che suonano (senza quelli che stanno sfumando) e bit di stato: per l'interfaccia.
    int layers() const noexcept { return layersOut.load(std::memory_order_relaxed); }
    int flags() const noexcept { return flagsOut.load(std::memory_order_relaxed); }

    // ---------------------------------------------------------------- thread audio
    /// true se c'è qualcosa da fare anche a Pad spento e fuori dalla Board (voci, catture, comandi).
    bool busy() const noexcept { return activeVoices > 0 || jobHead != jobTail || armed >= 0 || anaStage != 0 || hasCommands(); }

    /// di: ingresso DI della catena (rivelatore d'attacchi). in: ingresso del blocco, mono (da (L+R)/2 se stereo).
    /// L/R: segnale da cui esce il pulito (stereo) — R == nullptr: mono, L è anche l'uscita. engaged = Pad acceso;
    /// onBoard = sulla Board (ascolta anche da spento). n ≤ qualunque (si lavora su una griglia fissa).
    void process(const float* di, const float* in, float* L, float* R, int n, const Settings& s, bool engaged, bool onBoard) noexcept {
        set = s;
        drainCommands();
        const bool wantListen = engaged || onBoard || jobHead != jobTail || armed >= 0 || anaStage != 0;
        if (wantListen && !listening) startListening();
        listening = wantListen;
        updateTone();
        autoOn = engaged && set.mode == kAuto && !held;
        autoThr = dbToGain(sensThresholdDb(set.sens));
        // guadagni: il pulito al livello Dry a Pad acceso (a Pad spento pieno, o chiuso con muteWhenOff); il congelato sempre al livello Effetto (anche le code)
        const float dryT = engaged ? (set.dryDb <= kMinDb + 0.01f ? 0.0f : dbToGain(set.dryDb)) : (set.muteWhenOff ? 0.0f : 1.0f);
        const float effT = set.effectDb <= kMinDb + 0.01f ? 0.0f : dbToGain(set.effectDb);
        if (!effInit) { effG = effT; effInit = true; }
        const float effStep = (effT - effG) / static_cast<float>(std::max(1, n));

        int i = 0;
        while (i < n) {
            const int phase = static_cast<int>(now & (S - 1));
            if (phase == 0) tick();
            const int len = std::min(n - i, S - phase);
            for (int j = i; j < i + len; ++j) {
                if (listening) listenSample(di[j], in[j]);
                float w = 0.0f;
                if (activeVoices > 0) w = voicesSample();
                ++now;
                // pulito (rampa di 20 ms) + congelato
                if (dryG != dryT) dryG = dryG < dryT ? std::min(dryT, dryG + dryStep) : std::max(dryT, dryG - dryStep);
                effG += effStep;
                const float wet = w * effG;
                if (R != nullptr) {
                    L[j] = L[j] * dryG + wet;
                    R[j] = R[j] * dryG + wet;
                } else {
                    L[j] = L[j] * dryG + wet;
                }
            }
            i += len;
        }
        effG = effT;
        publish();
    }

    // ---------------------------------------------------------------- per i test
    int64_t samplesSeen() const noexcept { return now; }
    int64_t lastCaptureWindowEnd() const noexcept { return lastCaptureEnd; } // fine della finestra principale dell'ultima cattura
    int lastCapturePartials() const noexcept { return lastCaptureParts; }
    int captureCount() const noexcept { return captures; }
    int onsetsSeen() const noexcept { return onsetCount; }
    int64_t lastOnsetTime() const noexcept { return onsetCount > 0 ? onsets[(onsetCount - 1) % kOnsetHist] : -1; }
    /// Gli ultimi attacchi visti (dal più vecchio), al massimo [max].
    int onsetTimes(int64_t* out, int max) const noexcept {
        const int n = std::min({onsetCount, kOnsetHist, max});
        for (int k = 0; k < n; ++k) out[k] = onsets[(onsetCount - n + k) % kOnsetHist];
        return n;
    }
    int fftSize() const noexcept { return N; }
    int voicesActive() const noexcept { return activeVoices; }
    bool isListening() const noexcept { return listening; }

private:
    // ================================================================ strutture
    /// Parziale di una cattura (uscita dell'analisi): regione nel pool della cattura, nucleo e fase all'istante ta.
    struct StagedPart {
        int lo = 0, len = 0, off = 0;
        float b0 = 0.0f, amp = 0.0f;
        double omega = 0.0, phase0 = 0.0;
        int64_t ta = 0; // inizio del fotogramma d'analisi
    };
    struct Staged {
        std::vector<StagedPart> parts;
        std::vector<float> pr, pi; // regioni normalizzate (fase vera 0 a n = 0)
        int count = 0;
        int used = 0;              // bin usati nel pool
    };

    enum PartMode : uint8_t { kSteady = 0, kMorph = 1, kDead = 2 };
    /// Parziale di una voce. Ferma: regione A × g. In un morph: nucleo (frequenza ω(s), ampiezza da amp0 a ampT) più il
    /// residuo di A (peso da rA0 a 0) e quello di T (peso da 0 a rT1), spostati di bin interi.
    struct Part {
        uint8_t mode = kDead;
        int aLo = 0, aLen = 0, aOff = 0; float aB0 = 0.0f, aAmp = 0.0f; // forma A
        int tLo = 0, tLen = 0, tOff = -1; float tB0 = 0.0f, tAmp = 0.0f; // forma T (tOff < 0: nessuna)
        double phase = 0.0;   // fase vera al CENTRO del prossimo fotogramma (n = N/2): nelle scivolate i fotogrammi
                              // sovrapposti seguono la stessa curva di fase dove la finestra pesa di più
        double w0 = 0.0, wT = 0.0;
        float g = 1.0f;       // guadagno (ferma)
        float amp0 = 0.0f, ampT = 0.0f, rA0 = 0.0f, rT1 = 0.0f;
    };

    enum EnvSeg : int { kEnvHold = 0, kEnvRamp = 1, kEnvExp = 2, kEnvDone = 3 };
    struct Env {
        float v = 0.0f;
        int seg = kEnvHold;
        float from = 0.0f, to = 0.0f;
        int pos = 0, len = 1;
        float coef = 1.0f;       // esponenziale (decadimento)
        bool decayAfter = false; // finito l'attacco: decadimento con coef
        void rampTo(float target, int samples, bool thenDecay = false) noexcept {
            from = v; to = target; pos = 0; len = std::max(1, samples); seg = kEnvRamp; decayAfter = thenDecay;
        }
        void hold(float x) noexcept { v = from = to = x; seg = kEnvHold; pos = 0; len = 1; decayAfter = false; }
        /// Un campione; heldDecay = decadimento sospeso (tenuta dell'Auto).
        inline float step(bool heldDecay) noexcept {
            switch (seg) {
                case kEnvRamp: {
                    ++pos;
                    if (pos >= len) {
                        v = to;
                        if (to <= 0.0f) seg = kEnvDone;
                        else seg = decayAfter ? kEnvExp : kEnvHold;
                    } else {
                        const float t = static_cast<float>(pos) / static_cast<float>(len);
                        v = from + (to - from) * (0.5f - 0.5f * std::cos(kPi * t));
                    }
                    break;
                }
                case kEnvExp:
                    if (!heldDecay) { v *= coef; if (v < 1.0e-3f) { v = 0.0f; seg = kEnvDone; } }
                    break;
                default: break;
            }
            return v;
        }
        bool done() const noexcept { return seg == kEnvDone; }
        bool fadingOut() const noexcept { return seg == kEnvDone || (seg == kEnvRamp && to <= 0.0f); }
    };

    struct Voice {
        bool active = false;   // suona
        bool armedStart = false; // in attesa del suo primo fotogramma
        int slot = 0;
        int64_t nextFrame = 0; // istante del prossimo fotogramma
        int64_t startTime = 0; // per l'ordine degli strati (il più nuovo ha l'istante più grande)
        int nParts = 0;
        std::vector<Part> parts;
        std::vector<float> pr, pi; // pool delle forme: due metà da h+1 (quella in uso e quella del morph)
        int poolHalf = 0;          // metà con le forme A
        int poolUsed[2] = {0, 0};
        std::vector<float> ola;    // somma dei fotogrammi, indicizzata con il tempo assoluto mod N
        Env env, lvl;
        float atten = 1.0f;        // guadagno che questo strato ha dato agli altri entrando (per «togli ultimo»)
        bool dying = false;
        // morph (Gliss)
        int morphPos = 0, morphLen = 0; // in fotogrammi
        // Carattere: rotazioni per bin
        std::vector<float> drR, drI, drD;
        uint32_t rng = 1;
        bool driftOn = false;
        int driftRenorm = 0;
        // avvio armato: cosa fare agli altri strati quando entra
        int armKind = 0;       // 0 fresca, 1 copia che scivola
        int armOthers = 0;     // 0 niente, 1 attenua (Strati), 2 sfumano (sostituisce), 3 rilascio (Moment)
        float armGain = 1.0f;  // Strati letto alla pressione
        int armSource = -1;    // voce copiata (copia che scivola)
    };

    struct Job {
        int kind = kLatch;
        float strati = 0.0f;
        float memory = 0.0f;
        int64_t tReq = 0;
        int64_t endWanted = 0;
        int64_t deadline = 0;
        bool lookbackOk = true; // Latch/Moment: si può guardare indietro
    };

    // ================================================================ comandi
    void drainCommands() noexcept {
        for (;;) {
            const uint32_t hd = cmdHead.load(std::memory_order_relaxed);
            if (hd == cmdTail.load(std::memory_order_acquire)) break;
            const int c = cmdBuf[hd % kCmdQueue].load(std::memory_order_relaxed);
            cmdHead.store(hd + 1, std::memory_order_release);
            command(c);
        }
    }

    void command(int c) noexcept {
        switch (c) {
            case kCmdLatch:
            case kCmdMoment: {
                Job j;
                j.kind = c == kCmdLatch ? kLatch : kMoment;
                j.strati = latchLayerGain(set.speed);
                j.memory = memorySec(set.memory);
                j.tReq = now;
                j.endWanted = alignUp(now);
                j.deadline = now + maxWait;
                j.lookbackOk = true;
                if (!listening) startListening(); // Pad nascosto: si comincia ad ascoltare adesso
                listening = true;
                enqueue(j);
                break;
            }
            case kCmdRelease:
                cancelCaptures(false);
                for (auto& v : voices) if (v.active && !v.dying) releaseVoice(v, secs(momentReleaseSec(set.speed)), true);
                break;
            case kCmdClear:
                cancelCaptures(true);
                held = false;
                for (auto& v : voices) if (v.active && !v.dying) releaseVoice(v, secs(kClearFade), false);
                break;
            case kCmdUndo: {
                Voice* nv = newestLayer();
                if (nv == nullptr) break;
                const float a = nv->atten;
                releaseVoice(*nv, secs(kUndoFade), false);
                if (a > 0.001f && a < 1.0f)
                    for (auto& v : voices) if (v.active && !v.dying && &v != nv)
                        v.lvl.rampTo(std::min(1.0f, v.lvl.to / a), secs(kLayerRamp));
                break;
            }
            case kCmdHoldOn:
                held = true;
                cancelAutoJobs();
                break;
            case kCmdHoldOff: held = false; break;
            default: break;
        }
    }

    // ================================================================ ascolto: anello, energie, attacchi
    void startListening() noexcept {
        ringValidFrom = now;
        segAcc = 0.0f;
        resetDetector();
    }
    void resetDetector() noexcept {
        hx1 = hx2 = hy1 = hy2 = 0.0f;
        fastEnv = slowEnv = peakEnv = 0.0f;
        lastTransient = -(int64_t{1} << 40);
        candidateAt = -1;
    }

    inline void listenSample(float d, float x) noexcept {
        ring[static_cast<size_t>(now & ringMask)] = x;
        segAcc += x * x;
        // passa-alto 1,5 kHz sul DI, inviluppo veloce (attacco istantaneo) contro lento
        const float y = hb0 * d + hb1 * hx1 + hb2 * hx2 - ha1 * hy1 - ha2 * hy2;
        hx2 = hx1; hx1 = d; hy2 = hy1; hy1 = y;
        // potenza del passa-alto: media veloce (1 ms) contro media lenta (60 ms). Una plettrata alza la veloce di colpo;
        // i battimenti delle armoniche di una nota che suona restano sotto la soglia (+12 dB)
        const float p = y * y;
        fastEnv = p + fastRel * (fastEnv - p);
        slowEnv = p + slowCoef * (slowEnv - p);
        const float ad = std::fabs(d);
        peakEnv = ad > peakEnv ? ad : peakEnv * peakRel;
        if (fastEnv > kOnsetRatio * slowEnv + 1.0e-8f && fastEnv > 4.0e-6f && now - lastTransient >= refractory) {
            lastTransient = now;
            onsets[onsetCount % kOnsetHist] = now;
            ++onsetCount;
            candidateAt = now; // per l'Auto: si guarda il livello per 10 ms
        }
        if (candidateAt >= 0) {
            if (peakEnv >= autoThr) {
                if (autoOn) autoTrigger(candidateAt);
                candidateAt = -1;
            } else if (now - candidateAt > static_cast<int64_t>(0.010f * fs)) {
                candidateAt = -1;
            }
        }
    }

    /// Ultimo attacco ≤ t (−∞ se nessuno nella memoria degli attacchi).
    int64_t onsetBefore(int64_t t) const noexcept {
        for (int k = 0; k < std::min(onsetCount, kOnsetHist); ++k) {
            const int64_t o = onsets[(onsetCount - 1 - k) % kOnsetHist];
            if (o <= t) return o;
        }
        return -(int64_t{1} << 40);
    }
    /// Un attacco dentro [a, b)?
    bool onsetIn(int64_t a, int64_t b) const noexcept {
        for (int k = 0; k < std::min(onsetCount, kOnsetHist); ++k) {
            const int64_t o = onsets[(onsetCount - 1 - k) % kOnsetHist];
            if (o < a) return false; // in ordine decrescente
            if (o < b) return true;
        }
        return false;
    }

    int64_t alignUp(int64_t t) const noexcept { return (t + S - 1) / S * S; }
    int64_t alignDown(int64_t t) const noexcept { return t / S * S; }
    int secs(float s) const noexcept { return std::max(1, static_cast<int>(std::lround(s * fs))); }

    /// Energia della finestra [e − N, e) (e sulla griglia dei tick, segmenti già chiusi).
    float windowEnergy(int64_t e) const noexcept {
        float sum = 0.0f;
        const int64_t k1 = e / S;
        for (int64_t k = k1 - N / S; k < k1; ++k) sum += segE[static_cast<size_t>(k & segMask)];
        return sum;
    }
    /// La finestra principale che finisce in e (con quella sfalsata di N/8 prima) sta nell'anello valido e non contiene
    /// attacchi (né la loro coda di kExclude).
    bool windowClean(int64_t e) const noexcept {
        const int64_t start = e - N - D;
        if (start < ringValidFrom + exclude) return false;
        if (start < now - ringSize + ringMargin) return false;
        return !onsetIn(start - exclude, e);
    }

    // ================================================================ catture
    void enqueue(const Job& j) noexcept {
        if (jobTail - jobHead >= kMaxJobs) return; // coda piena: la pressione si perde (quattro in attesa sono già tante)
        jobs[jobTail % kMaxJobs] = j;
        ++jobTail;
    }
    void cancelCaptures(bool alsoAuto) noexcept {
        (void)alsoAuto;
        jobHead = jobTail = 0;
        anaStage = 0;
        if (armed >= 0) { killVoice(voices[armed]); armed = -1; }
    }
    void cancelAutoJobs() noexcept {
        // la cattura in corso o in coda dell'Auto si annulla (le pressioni Latch/Moment restano)
        int keep = 0;
        Job tmp[kMaxJobs];
        bool headWasAuto = jobHead != jobTail && jobs[jobHead % kMaxJobs].kind == kAuto;
        for (uint32_t k = jobHead; k != jobTail; ++k) if (jobs[k % kMaxJobs].kind != kAuto) tmp[keep++] = jobs[k % kMaxJobs];
        jobHead = 0; jobTail = 0;
        for (int k = 0; k < keep; ++k) jobs[jobTail++ % kMaxJobs] = tmp[k];
        if (headWasAuto) anaStage = 0; // (una voce già armata entra comunque: è la nota di prima, catturata per intero)
    }
    /// Un attacco nuovo in Auto: la nota più nuova vince (la cattura dell'Auto in corso riparte).
    void autoTrigger(int64_t onset) noexcept {
        cancelAutoJobs();
        Job j;
        j.kind = kAuto;
        j.memory = 0.0f;
        j.tReq = onset;
        j.endWanted = alignUp(onset + exclude + N + D);
        j.deadline = onset + maxWait;
        j.lookbackOk = false;
        enqueue(j);
    }

    /// Un tick (ogni N/16 campioni, all'inizio del campione now): chiude il segmento, lavora sulla cattura, fa partire le
    /// voci armate e calcola i fotogrammi delle voci la cui griglia cade qui.
    void tick() noexcept {
        if (listening) {
            segE[static_cast<size_t>(((now / S) - 1) & segMask)] = segAcc;
            segAcc = 0.0f;
        }
        int units = kUnitsPerTick;
        while (units > 0 && armed < 0 && (anaStage != 0 || jobHead != jobTail)) {
            if (!analyze(units)) break;
        }
        for (int vi = 0; vi < kMaxVoices; ++vi) {
            Voice& v = voices[vi];
            if (v.armedStart && v.nextFrame == now) startArmed(vi);
            if (v.active && v.nextFrame == now) renderFrame(v);
        }
    }

    // ---- analisi a passi (determinismo: lavoro contato in FFT per tick)
    // anaStage: 0 nessuna, 1 attesa della finestra, 2 primo passaggio della Memoria, 3 picchi, 4 secondo passaggio, 5 fatta
    /// Lavora sulla cattura in testa; false se deve aspettare il prossimo tick.
    bool analyze(int& units) noexcept {
        Job& j = jobs[jobHead % kMaxJobs];
        if (anaStage == 0) { anaStage = 1; }
        if (anaStage == 1) {
            // finestra pulita: almeno kExclude dopo l'ultimo attacco e dopo l'inizio dell'ascolto
            int64_t need = j.endWanted;
            need = std::max(need, alignUp(ringValidFrom + exclude + N + D));
            const int64_t lo = onsetBefore(now);
            if (lo > -(int64_t{1} << 39)) need = std::max(need, alignUp(lo + exclude + N + D));
            int64_t end;
            if (now >= j.deadline && now >= alignUp(ringValidFrom + N + D)) end = alignDown(now); // troppo atteso: la più recente
            else if (now >= need) end = need;
            else return false;
            if (j.lookbackOk) end = lookbackEnd(end);
            mainEnd = end;
            // finestre della Memoria (passo N, tutte pulite e nell'anello valido; la principale c'è sempre)
            nWin = 0;
            winEnd[nWin++] = end;
            const int kMem = std::min(kMaxMemWin, 1 + static_cast<int>(j.memory * fs / static_cast<float>(N)));
            if (kMem > 1) {
                float eMax = windowEnergy(end);
                for (int k = 1; k < kMem; ++k) {
                    const int64_t e = end - static_cast<int64_t>(k) * N;
                    if (!windowClean(e)) continue;
                    eMax = std::max(eMax, windowEnergy(e));
                }
                for (int k = 1; k < kMem; ++k) {
                    const int64_t e = end - static_cast<int64_t>(k) * N;
                    if (!windowClean(e)) continue;
                    const float en = windowEnergy(e);
                    if (en < eMax * 1.0e-4f || en < 1.0e-9f * static_cast<float>(N)) continue; // silenziose
                    winEnd[nWin++] = e;
                }
            }
            anaK = 0;
            std::fill(powSum.begin(), powSum.end(), 0.0f);
            std::fill(powMax.begin(), powMax.end(), 0.0f);
            std::fill(argK.begin(), argK.end(), 0);
            anaStage = nWin > 1 ? 2 : 6;
            return true;
        }
        if (anaStage == 6) { // una finestra sola: la coppia di FFT
            if (units < 2) return false;
            pairAt(winEnd[0]);
            units -= 2;
            for (int b = 0; b <= h; ++b) mag[b] = std::sqrt(re2[b] * re2[b] + im2[b] * im2[b]);
            anaStage = 3;
            return true;
        }
        if (anaStage == 2) {
            // primo passaggio: potenza media e finestra più forte per ogni bin
            while (units > 0 && anaK < nWin) {
                windowed(winEnd[anaK], frame.data());
                fft.forward(frame.data(), re2.data(), im2.data());
                for (int b = 0; b <= h; ++b) {
                    const float p = re2[b] * re2[b] + im2[b] * im2[b];
                    powSum[b] += p;
                    if (p > powMax[b]) { powMax[b] = p; argK[b] = anaK; }
                }
                ++anaK; --units;
            }
            if (anaK < nWin) return false;
            const float inv = 1.0f / static_cast<float>(nWin);
            for (int b = 0; b <= h; ++b) mag[b] = std::sqrt(powSum[b] * inv);
            anaStage = 3;
            return true;
        }
        if (anaStage == 3) {
            pickPeaks();
            stage.count = 0;
            stage.used = 0;
            if (nWin == 1) {
                buildParts(-1, winEnd[0]);
                anaStage = 5;
            } else {
                passK = -1;
                anaStage = 4;
            }
            --units;
            return true;
        }
        if (anaStage == 4) {
            // secondo passaggio: per ogni finestra che è la più forte di qualche picco, la coppia di FFT e le sue parziali
            while (units >= 2) {
                int nextK = nWin;
                for (int p = 0; p < nPeaks; ++p) { const int k = argK[peakBin[p]]; if (k > passK && k < nextK) nextK = k; }
                if (nextK >= nWin) { anaStage = 5; return true; }
                pairAt(winEnd[nextK]);
                units -= 2;
                buildParts(nextK, winEnd[nextK]);
                passK = nextK;
            }
            return false;
        }
        if (anaStage == 5) {
            finishCapture(j);
            ++jobHead;
            anaStage = 0;
            return true;
        }
        return false;
    }

    /// Premuto in ritardo (corde già stoppate)? Se la finestra è più di 30 dB sotto la nota appena suonata, si guarda indietro
    /// fino a kLookback e si prende l'ultima finestra pulita entro 20 dB dalla nota.
    int64_t lookbackEnd(int64_t end) const noexcept {
        if (end - N - D < ringValidFrom) return end; // finestra non tutta nell'anello: niente da confrontare
        const float e0 = windowEnergy(end);
        // la nota appena suonata: la finestra più forte degli ultimi kLookback (anche con l'attacco dentro)
        float eRef = e0;
        for (int64_t e = end - S; e >= end - lookback && e - N >= ringValidFrom; e -= S) eRef = std::max(eRef, windowEnergy(e));
        if (e0 >= eRef * 1.0e-3f) return end;
        // l'ultima finestra pulita che suona ancora (entro 20 dB) e non sta già cadendo nello stop: l'ultimo quarto non più
        // di 12 dB sotto il primo (una nota che decade da sola perde pochi dB in 85 ms, una corda stoppata decine)
        for (int64_t e = end - S; e >= end - lookback; e -= S) {
            if (!windowClean(e)) continue;
            if (windowEnergy(e) < eRef * 1.0e-2f) continue;
            if (quarterEnergy(e, 3) < quarterEnergy(e, 0) * 0.063f) continue;
            return e;
        }
        return end;
    }
    /// Energia del quarto q (0 = il più vecchio) della finestra [e − N, e).
    float quarterEnergy(int64_t e, int q) const noexcept {
        const int per = N / S / 4;
        const int64_t k0 = e / S - N / S + q * per;
        float sum = 0.0f;
        for (int64_t k = k0; k < k0 + per; ++k) sum += segE[static_cast<size_t>(k & segMask)];
        return sum;
    }

    /// Copia con finestra di Hann la finestra di N campioni che finisce in e.
    void windowed(int64_t e, float* out) const noexcept {
        const int64_t s0 = e - N;
        for (int i = 0; i < N; ++i) out[i] = ring[static_cast<size_t>((s0 + i) & ringMask)] * win[i];
    }
    /// La coppia di FFT: X2 = finestra che finisce in e, X1 = la stessa N/8 prima (per la frequenza istantanea).
    void pairAt(int64_t e) noexcept {
        windowed(e - D, frame.data());
        fft.forward(frame.data(), re1.data(), im1.data());
        windowed(e, frame.data());
        fft.forward(frame.data(), re2.data(), im2.data());
    }

    /// Picchi su mag[]: massimi locali su ±2 bin, entro 70 dB dal più forte e sopra −100 dBFS; i kMaxPeaks più forti,
    /// poi in ordine di bin; regione di ognuno da un minimo all'altro (al massimo ±kRegionHalf).
    void pickPeaks() noexcept {
        float mx = 0.0f;
        for (int b = 1; b < h; ++b) mx = std::max(mx, mag[b]);
        const float thr = std::max(mx * 3.1623e-4f, 1.0e-5f * static_cast<float>(N) * 0.25f);
        int nc = 0;
        for (int b = 3; b < h - 3; ++b) {
            const float m = mag[b];
            if (m < thr) continue;
            if (m > mag[b - 1] && m >= mag[b + 1] && m >= mag[b - 2] && m >= mag[b + 2]) cand[nc++] = b;
        }
        if (nc > kMaxPeaks) {
            std::nth_element(cand.begin(), cand.begin() + kMaxPeaks, cand.begin() + nc,
                             [&](int a, int b) { return mag[a] > mag[b]; });
            nc = kMaxPeaks;
        }
        std::sort(cand.begin(), cand.begin() + nc);
        nPeaks = nc;
        for (int p = 0; p < nc; ++p) peakBin[p] = cand[p];
        // confini: il minimo fra due picchi vicini va alla regione di sinistra
        for (int p = 0; p < nc; ++p) {
            const int b = peakBin[p];
            int lo = std::max(1, b - kRegionHalf), hi = std::min(h - 1, b + kRegionHalf);
            if (p > 0) {
                const int a = peakBin[p - 1];
                int m = a + 1;
                for (int k = a + 1; k < b; ++k) if (mag[k] < mag[m]) m = k;
                lo = std::max(lo, m + 1);
            }
            if (p + 1 < nc) {
                const int c = peakBin[p + 1];
                int m = b + 1;
                for (int k = b + 1; k < c; ++k) if (mag[k] < mag[m]) m = k;
                hi = std::min(hi, m);
            }
            peakLo[p] = lo; peakHi[p] = hi;
        }
    }

    /// Nucleo: trasformata (con finestra di Hann periodica) di un esponenziale complesso a x bin dal centro, senza la
    /// fase lineare: W(x) = N sin(πx) / (2πx(1 − x²)) · e^{−iπx(N−1)/N}. Qui il modulo con segno.
    float kernelMag(float x) const noexcept {
        const float ax = std::fabs(x);
        if (ax < 1.0e-4f) return 0.5f * static_cast<float>(N);
        if (std::fabs(ax - 1.0f) < 1.0e-4f) return 0.25f * static_cast<float>(N);
        return static_cast<float>(N) * std::sin(kPi * x) / (2.0f * kPi * x * (1.0f - x * x));
    }

    /// Parziali dei picchi la cui finestra più forte è k (k < 0: finestra unica) dalla coppia di FFT appena calcolata.
    void buildParts(int k, int64_t e) noexcept {
        const int64_t ta = e - N;
        const double twoPi = 6.283185307179586;
        const float invN = 1.0f / static_cast<float>(N);
        const bool mem = k >= 0;
        for (int p = 0; p < nPeaks; ++p) {
            const int b = peakBin[p];
            if (mem && argK[b] != k) continue;
            if (stage.count >= kMaxPeaks) break;
            // frequenza istantanea dalla differenza di fase fra X1 e X2 (sfalsate di D)
            const double ph1 = std::atan2(static_cast<double>(im1[b]), static_cast<double>(re1[b]));
            const double ph2 = std::atan2(static_cast<double>(im2[b]), static_cast<double>(re2[b]));
            const double expect = twoPi * b * D / N;
            double dev = ph2 - ph1 - expect;
            dev -= twoPi * std::floor(dev / twoPi + 0.5);
            double omega = twoPi * b / N + dev / D;
            float b0 = static_cast<float>(omega * N / twoPi);
            if (!(std::fabs(b0 - static_cast<float>(b)) <= 1.0f)) { // stima strana (rumore, battimenti): interpolazione parabolica
                const float a = mag[b - 1], c = mag[b], d = mag[b + 1];
                const float den = a - 2.0f * c + d;
                const float off = std::fabs(den) > 1.0e-20f ? std::clamp(0.5f * (a - d) / den, -0.5f, 0.5f) : 0.0f;
                b0 = static_cast<float>(b) + off;
                omega = twoPi * b0 * invN;
            }
            // ampiezza della sinusoide e fase vera a n = 0 (la fase del bin meno quella del nucleo)
            const float x = static_cast<float>(b) - b0;
            const float magB = mem ? mag[b] : std::sqrt(re2[b] * re2[b] + im2[b] * im2[b]);
            const float km = std::max(1.0e-6f, std::fabs(kernelMag(x)));
            const float amp = 2.0f * magB / km;
            const double phi0 = ph2 + 3.14159265358979323846 * x * (N - 1) / N;
            const float cph = static_cast<float>(std::cos(-phi0)), sph = static_cast<float>(std::sin(-phi0));
            StagedPart& sp = stage.parts[stage.count];
            sp.lo = peakLo[p];
            sp.len = peakHi[p] - peakLo[p] + 1;
            sp.off = stage.used;
            if (sp.len <= 0 || stage.used + sp.len > h + 1) continue;
            for (int q = 0; q < sp.len; ++q) {
                const int bb = sp.lo + q;
                float r = re2[bb], i = im2[bb];
                if (mem) { // Memoria: modulo della media in potenza, fase della finestra più forte del picco
                    const float m0 = std::sqrt(r * r + i * i);
                    const float sc = m0 > 1.0e-20f ? mag[bb] / m0 : 0.0f;
                    r *= sc; i *= sc;
                }
                stage.pr[sp.off + q] = r * cph - i * sph;
                stage.pi[sp.off + q] = r * sph + i * cph;
            }
            stage.used += sp.len;
            sp.b0 = b0;
            sp.amp = amp;
            sp.omega = omega;
            sp.phase0 = phi0;
            sp.ta = ta;
            ++stage.count;
        }
    }

    // ---- fine della cattura: prepara la voce (o il morph) che entra al prossimo fotogramma della sua griglia
    void finishCapture(const Job& j) noexcept {
        lastCaptureEnd = mainEnd;
        lastCaptureParts = stage.count;
        ++captures;
        if (stage.count == 0) return; // niente da congelare (silenzio)
        const float gl = glissSec(set.gliss);
        Voice* src = newestLayer();
        const bool canGliss = gl > 0.0f && src != nullptr && j.kind != kMoment && src->nParts > 0;
        const bool replace = j.kind == kAuto || (j.kind == kLatch && j.strati <= 0.0f);
        if (canGliss && replace) {
            // il vecchio diventa il nuovo: la stessa voce scivola (fasi continue, nessun fotogramma da rifare)
            beginMorph(*src, gl, true);
            fadeOthers(src, secs(kReplaceFade));
            if (j.kind == kAuto) autoEnvelope(*src, true);
            else src->env.rampTo(1.0f, secs(kLatchAttack));
            src->lvl.rampTo(1.0f, secs(kLayerRamp));
            src->atten = 1.0f;
            return;
        }
        const int vi = allocVoice();
        if (vi < 0) return;
        Voice& v = voices[vi];
        v.armedStart = true;
        v.nextFrame = nextGrid(vi, now);
        v.armKind = 0;
        v.armSource = -1;
        v.armGain = j.strati;
        if (j.kind == kMoment) v.armOthers = 3;
        else if (replace) v.armOthers = 2;
        else v.armOthers = 1;
        v.atten = (j.kind == kLatch && !replace) ? j.strati : 1.0f;
        loadStaged(v, 0); // forme nella metà 0
        if (canGliss && !replace) { // Latch con strati: una copia del più nuovo scivola nel nuovo
            v.armKind = 1;
            v.armSource = static_cast<int>(src - voices.data());
        }
        // inviluppo
        v.env = Env{};
        v.lvl.hold(1.0f);
        if (j.kind == kMoment) v.env.rampTo(1.0f, secs(momentAttackSec(set.speed)));
        else if (j.kind == kAuto) autoEnvelope(v, false);
        else v.env.rampTo(1.0f, secs(kLatchAttack));
        v.morphLen = canGliss && !replace ? std::max(1, static_cast<int>(std::lround(gl * fs / H))) : 0;
        armed = vi;
    }

    void autoEnvelope(Voice& v, bool fromCurrent) noexcept {
        if (!fromCurrent) v.env.v = 0.0f;
        if (set.autoAttack) {
            v.env.rampTo(1.0f, secs(autoAttackSec(set.speed)), false);
        } else {
            const float t60 = autoT60Sec(set.speed);
            v.env.coef = t60 > 0.0f ? std::pow(10.0f, -3.0f / (t60 * fs)) : 1.0f;
            v.env.rampTo(1.0f, secs(kAutoDecayAttack), t60 > 0.0f);
        }
    }

    /// Il primo fotogramma di una voce armata: effetti sugli altri strati, eventuale copia che scivola, fotogrammi di
    /// rodaggio (i tre precedenti, con le fasi all'indietro: l'uscita è subito a regime) e il fotogramma di adesso.
    void startArmed(int vi) noexcept {
        Voice& v = voices[vi];
        v.armedStart = false;
        armed = -1;
        switch (v.armOthers) {
            case 1: // Latch con strati: gli altri × Strati
                for (auto& o : voices) if (o.active && !o.dying) {
                    const float t = o.lvl.to * v.armGain;
                    if (t < 1.0e-3f) releaseVoice(o, secs(kLayerRamp), false);
                    else o.lvl.rampTo(t, secs(kLayerRamp));
                }
                break;
            case 2: fadeOthers(nullptr, secs(kReplaceFade)); break;
            case 3:
                for (auto& o : voices) if (o.active && !o.dying) releaseVoice(o, secs(momentReleaseSec(set.speed)), true);
                break;
            default: break;
        }
        // troppi strati: il più vecchio sfuma
        int live = 0;
        for (auto& o : voices) if (o.active && !o.dying) ++live;
        if (live >= kMaxLayers) {
            Voice* oldest = nullptr;
            for (auto& o : voices) if (o.active && !o.dying && (oldest == nullptr || o.startTime < oldest->startTime)) oldest = &o;
            if (oldest) releaseVoice(*oldest, secs(kOldestFade), false);
        }
        if (v.armKind == 1 && v.armSource >= 0 && voices[v.armSource].active) {
            // la copia: le parziali del più nuovo (fasi portate a questo istante) scivolano verso quelle catturate
            Voice& s = voices[v.armSource];
            copyPartsForGlide(v, s);
        }
        v.active = true;
        v.dying = false;
        v.startTime = now;
        v.morphPos = 0;
        ++activeVoices;
        v.rng = 0x9E3779B9u ^ static_cast<uint32_t>(now) ^ (static_cast<uint32_t>(vi) << 24);
        resetDrift(v);
        // rodaggio: fotogrammi −3, −2, −1 (solo la parte da adesso in poi)
        for (int k = 3; k >= 1; --k) renderInto(v, -k);
        renderFrame(v);
    }

    /// Le forme della cattura nella metà [half] del pool della voce; parziali ferme, fase portata al prossimo fotogramma.
    void loadStaged(Voice& v, int half) noexcept {
        const int base = half * (h + 1);
        std::memcpy(v.pr.data() + base, stage.pr.data(), sizeof(float) * stage.used);
        std::memcpy(v.pi.data() + base, stage.pi.data(), sizeof(float) * stage.used);
        v.poolHalf = half;
        v.poolUsed[half] = stage.used;
        v.nParts = 0;
        for (int p = 0; p < stage.count; ++p) {
            const StagedPart& sp = stage.parts[p];
            Part& q = v.parts[v.nParts++];
            q = Part{};
            q.mode = kSteady;
            q.aLo = sp.lo; q.aLen = sp.len; q.aOff = base + sp.off; q.aB0 = sp.b0; q.aAmp = sp.amp;
            q.w0 = q.wT = sp.omega;
            q.g = 1.0f;
            q.phase = wrap(sp.phase0 + sp.omega * static_cast<double>(v.nextFrame + N / 2 - sp.ta));
        }
    }

    /// Copia che scivola (Latch con strati): le parziali catturate sono già nella voce (metà 0). Si spostano nella metà 1
    /// come bersagli; le parziali del più nuovo diventano le forme A.
    void copyPartsForGlide(Voice& v, const Voice& s) noexcept {
        // forme nuove → metà 1 (bersagli)
        const int nb = 1 - v.poolHalf;
        const int baseNew = nb * (h + 1);
        std::memcpy(v.pr.data() + baseNew, v.pr.data() + v.poolHalf * (h + 1), sizeof(float) * v.poolUsed[v.poolHalf]);
        std::memcpy(v.pi.data() + baseNew, v.pi.data() + v.poolHalf * (h + 1), sizeof(float) * v.poolUsed[v.poolHalf]);
        v.poolUsed[nb] = v.poolUsed[v.poolHalf];
        const int nNew = std::min(v.nParts, kMaxPeaks);
        for (int p = 0; p < nNew; ++p) {
            newTmp[p] = v.parts[p];
            newTmp[p].aOff += baseNew - v.poolHalf * (h + 1);
        }
        // forme A = quelle della sorgente (copiate nella metà della voce che si libera)
        const int baseA = v.poolHalf * (h + 1);
        int used = 0;
        v.nParts = 0;
        for (int p = 0; p < s.nParts && v.nParts < kMaxPeaks; ++p) {
            const Part& sp = s.parts[p];
            if (sp.mode == kDead) continue;
            Part q = currentState(s, sp);
            if (q.aLen > 0) {
                if (used + q.aLen > h + 1) continue;
                std::memcpy(v.pr.data() + baseA + used, s.pr.data() + q.aOff, sizeof(float) * q.aLen);
                std::memcpy(v.pi.data() + baseA + used, s.pi.data() + q.aOff, sizeof(float) * q.aLen);
                q.aOff = baseA + used;
                used += q.aLen;
            }
            // fase portata dal prossimo fotogramma della sorgente a quello della copia
            q.phase = wrap(q.phase + q.w0 * static_cast<double>(v.nextFrame - s.nextFrame));
            v.parts[v.nParts++] = q;
        }
        v.poolUsed[v.poolHalf] = used;
        matchAndMorph(v, newTmp.data(), nNew, nb, false);
    }

    /// Stato attuale di una parziale come forma A ferma o «nucleo + residuo A» (per ripartire da lì in un morph nuovo).
    Part currentState(const Voice& v, const Part& p) const noexcept {
        Part q = p;
        if (p.mode == kSteady) {
            q.amp0 = p.g * p.aAmp; q.rA0 = p.g; q.w0 = p.w0;
            return q;
        }
        const float s = morphS(v, v.morphPos);
        const double w = glideOmega(p, s);
        const float ampK = p.amp0 + (p.ampT - p.amp0) * s;
        const float rA = p.rA0 * (1.0f - s), rT = p.rT1 * s;
        q.mode = kMorph;
        q.w0 = q.wT = w;
        q.amp0 = q.ampT = ampK;
        if (p.tOff >= 0 && rT >= rA) { // forma dominante: quella d'arrivo
            q.aLo = p.tLo; q.aLen = p.tLen; q.aOff = p.tOff; q.aB0 = p.tB0; q.aAmp = p.tAmp;
            q.rA0 = rT;
        } else {
            q.rA0 = rA;
        }
        q.tOff = -1; q.rT1 = 0.0f;
        return q;
    }

    /// Il vecchio diventa il nuovo: la voce [v] scivola verso la cattura appena fatta.
    void beginMorph(Voice& v, float glSec, bool inPlace) noexcept {
        (void)inPlace;
        // stato attuale delle parziali (un morph in corso riparte da dove è arrivato)
        int n = 0;
        for (int p = 0; p < v.nParts; ++p) if (v.parts[p].mode != kDead) {
            Part q = currentState(v, v.parts[p]);
            v.parts[n++] = q;
        }
        v.nParts = n;
        // forme A ancora usate: se qualcuna sta nella metà libera (forma d'arrivo del morph di prima), le si sposta
        const int cur = v.poolHalf;
        const int other = 1 - cur;
        // compatta tutte le forme A nella metà «other»… no: la metà libera serve per la cattura nuova. Si compattano le forme
        // A nella metà cur (copia in un appoggio per non sovrascrivere quelle ancora da leggere).
        int used = 0;
        for (int p = 0; p < v.nParts; ++p) {
            Part& q = v.parts[p];
            if (q.aLen <= 0) continue;
            if (used + q.aLen > h + 1) { q.mode = kDead; continue; }
            std::memcpy(tmpR.data() + used, v.pr.data() + q.aOff, sizeof(float) * q.aLen);
            std::memcpy(tmpI.data() + used, v.pi.data() + q.aOff, sizeof(float) * q.aLen);
            q.aOff = cur * (h + 1) + used;
            used += q.aLen;
        }
        std::memcpy(v.pr.data() + cur * (h + 1), tmpR.data(), sizeof(float) * used);
        std::memcpy(v.pi.data() + cur * (h + 1), tmpI.data(), sizeof(float) * used);
        v.poolUsed[cur] = used;
        // cattura nuova → metà other
        const int baseNew = other * (h + 1);
        std::memcpy(v.pr.data() + baseNew, stage.pr.data(), sizeof(float) * stage.used);
        std::memcpy(v.pi.data() + baseNew, stage.pi.data(), sizeof(float) * stage.used);
        v.poolUsed[other] = stage.used;
        for (int p = 0; p < stage.count; ++p) {
            const StagedPart& sp = stage.parts[p];
            Part& q = newTmp[p];
            q = Part{};
            q.mode = kSteady;
            q.aLo = sp.lo; q.aLen = sp.len; q.aOff = baseNew + sp.off; q.aB0 = sp.b0; q.aAmp = sp.amp;
            q.w0 = q.wT = sp.omega; q.g = 1.0f;
            q.phase = wrap(sp.phase0 + sp.omega * static_cast<double>(v.nextFrame + N / 2 - sp.ta));
        }
        v.morphLen = std::max(1, static_cast<int>(std::lround(glSec * fs / H)));
        matchAndMorph(v, newTmp.data(), stage.count, other, true);
    }

    /// Accoppia le parziali attuali della voce (forme A) con quelle nuove [nw] (forme nella metà [newHalf]): intervallo
    /// dominante (correlazione in scala logaritmica, ±12 semitoni), poi per ogni parziale (dalla più forte) la nuova più
    /// vicina entro 0,6 semitoni dalla posizione trasposta. Accoppiate: scivolano. Le altre vecchie sfumano, le nuove entrano.
    void matchAndMorph(Voice& v, const Part* nw, int nNew, int newHalf, bool inPlace) noexcept {
        (void)newHalf; (void)inPlace;
        // intervallo dominante: istogramma a 1/8 di semitono
        std::fill(hist.begin(), hist.end(), 0.0f);
        const int topOld = std::min(v.nParts, 24), topNew = std::min(nNew, 24);
        selectTop(v.parts.data(), v.nParts, topOld, oldIdx.data(), true);
        selectTop(nw, nNew, topNew, newIdx.data(), false);
        for (int a = 0; a < topOld; ++a) {
            const Part& o = v.parts[oldIdx[a]];
            const float ao = std::max(0.0f, o.amp0 > 0.0f ? o.amp0 : o.g * o.aAmp);
            if (o.w0 <= 0.0) continue;
            for (int b = 0; b < topNew; ++b) {
                const Part& q = nw[newIdx[b]];
                if (q.w0 <= 0.0) continue;
                const float d = 12.0f * static_cast<float>(std::log2(q.w0 / o.w0));
                if (std::fabs(d) > 12.0625f) continue;
                const float wgt = std::sqrt(ao * q.aAmp);
                const float pos = (d + 12.0f) * 8.0f;
                const int c = static_cast<int>(std::lround(pos));
                for (int k = c - 1; k <= c + 1; ++k) {
                    if (k < 0 || k >= kHist) continue;
                    const float tri = std::max(0.0f, 1.0f - std::fabs(pos - static_cast<float>(k)));
                    hist[k] += wgt * tri;
                }
            }
        }
        int best = 96; // 0 semitoni
        for (int k = 0; k < kHist; ++k) {
            if (hist[k] > hist[best] * 1.0001f || (hist[k] >= hist[best] * 0.9999f && std::abs(k - 96) < std::abs(best - 96))) best = k;
        }
        const double ratio = std::pow(2.0, (best - 96) / 96.0); // 1/8 di semitono = 1/96 di ottava
        // accoppiamento (le vecchie dalla più forte)
        std::fill(newUsed.begin(), newUsed.begin() + nNew, 0);
        selectTop(v.parts.data(), v.nParts, v.nParts, oldIdx.data(), true);
        const double lowW = 2.0 * 3.14159265358979323846 * 40.0 / fs; // sotto i 40 Hz niente scivolate
        int out = v.nParts;
        for (int a = 0; a < v.nParts; ++a) {
            Part& o = v.parts[oldIdx[a]];
            int pick = -1;
            if (o.w0 > lowW) {
                const double target = o.w0 * ratio;
                double bestD = 0.05; // 0,6 semitoni in ottave
                for (int b = 0; b < nNew; ++b) {
                    if (newUsed[b] || nw[b].w0 <= lowW) continue;
                    const double dd = std::fabs(std::log2(nw[b].w0 / target));
                    if (dd < bestD || (dd <= bestD + 1e-9 && pick >= 0 && nw[b].aAmp > nw[pick].aAmp)) { bestD = dd; pick = b; }
                }
            }
            // da ferma (regione × g) a «nucleo + residuo A»
            if (o.mode == kSteady) { o.amp0 = o.g * o.aAmp; o.rA0 = o.g; }
            o.mode = kMorph;
            if (pick >= 0) {
                newUsed[pick] = 1;
                const Part& q = nw[pick];
                o.tLo = q.aLo; o.tLen = q.aLen; o.tOff = q.aOff; o.tB0 = q.aB0; o.tAmp = q.aAmp;
                o.wT = q.w0; o.ampT = q.aAmp; o.rT1 = 1.0f;
            } else { // sfuma
                o.tOff = -1; o.wT = o.w0; o.ampT = 0.0f; o.rT1 = 0.0f;
            }
        }
        // le nuove senza compagna entrano
        for (int b = 0; b < nNew && out < kMaxParts; ++b) {
            if (newUsed[b]) continue;
            const Part& q = nw[b];
            Part& o = v.parts[out++];
            o = Part{};
            o.mode = kMorph;
            o.aLen = 0; o.aOff = 0; o.rA0 = 0.0f;
            o.tLo = q.aLo; o.tLen = q.aLen; o.tOff = q.aOff; o.tB0 = q.aB0; o.tAmp = q.aAmp;
            o.w0 = o.wT = q.w0; o.amp0 = 0.0f; o.ampT = q.aAmp; o.rT1 = 1.0f;
            o.phase = q.phase;
        }
        v.nParts = out;
        v.morphPos = 0;
    }

    /// Indici delle [k] parziali più forti (per ampiezza del nucleo).
    void selectTop(const Part* ps, int n, int k, int* idx, bool current) const noexcept {
        for (int i = 0; i < n; ++i) idx[i] = i;
        auto ampOf = [&](int i) { const Part& p = ps[i]; return current ? (p.mode == kSteady ? p.g * p.aAmp : p.amp0) : p.aAmp; };
        if (k < n) std::partial_sort(idx, idx + k, idx + n, [&](int a, int b) { return ampOf(a) > ampOf(b); });
        else std::sort(idx, idx + n, [&](int a, int b) { return ampOf(a) > ampOf(b); });
    }

    // ================================================================ voci
    int allocVoice() noexcept {
        for (int i = 0; i < kMaxVoices; ++i) if (!voices[i].active && !voices[i].armedStart) { voices[i].slot = i; return i; }
        // nessuna libera: si ruba quella che sta sfumando più piano
        int best = -1;
        for (int i = 0; i < kMaxVoices; ++i) {
            const Voice& v = voices[i];
            if (!v.active || !v.dying) continue;
            if (best < 0 || v.env.v * v.lvl.v < voices[best].env.v * voices[best].lvl.v) best = i;
        }
        if (best >= 0) { killVoice(voices[best]); voices[best].slot = best; }
        return best;
    }
    /// Prossimo istante (≥ t) della griglia della voce vi: passo N/4, sfasata di (vi mod 4)·N/16.
    int64_t nextGrid(int vi, int64_t t) const noexcept {
        const int64_t off = static_cast<int64_t>(vi % 4) * S;
        int64_t k = (t - off + H - 1) / H;
        if (t - off < 0) k = 0;
        return k * H + off;
    }
    void killVoice(Voice& v) noexcept {
        if (v.active) --activeVoices;
        v.active = false;
        v.armedStart = false;
        v.dying = false;
        v.nParts = 0;
        v.morphLen = 0; v.morphPos = 0;
        std::fill(v.ola.begin(), v.ola.end(), 0.0f);
        v.env = Env{};
        v.lvl = Env{};
    }
    void releaseVoice(Voice& v, int samples, bool exponential) noexcept {
        v.dying = true;
        if (exponential) {
            // rilascio del Moment: −60 dB nel tempo del rilascio
            v.env.coef = std::pow(10.0f, -3.0f / static_cast<float>(samples));
            v.env.seg = kEnvExp;
            v.env.decayAfter = false;
            if (v.env.v <= 0.0f) v.env.seg = kEnvDone;
        } else {
            v.env.rampTo(0.0f, samples);
        }
    }
    void fadeOthers(const Voice* keep, int samples) noexcept {
        for (auto& o : voices) if (o.active && !o.dying && &o != keep) releaseVoice(o, samples, false);
    }
    Voice* newestLayer() noexcept {
        Voice* nv = nullptr;
        for (auto& v : voices) if (v.active && !v.dying && (nv == nullptr || v.startTime > nv->startTime)) nv = &v;
        return nv;
    }

    /// Un campione di tutte le voci (lettura della somma dei fotogrammi, inviluppo, livello). Libera quelle finite.
    inline float voicesSample() noexcept {
        float w = 0.0f;
        const size_t idx = static_cast<size_t>(now & (N - 1));
        for (auto& v : voices) {
            if (!v.active) continue;
            const float o = v.ola[idx];
            v.ola[idx] = 0.0f;
            const float e = v.env.step(held && !v.dying);
            const float l = v.lvl.step(false);
            w += o * e * l;
            if (v.env.done() || (v.lvl.done())) killVoice(v);
        }
        return w;
    }

    /// S del morph al fotogramma m (curva a S fra 0 e 1).
    float morphS(const Voice& v, int m) const noexcept {
        if (v.morphLen <= 0) return 1.0f;
        const float t = std::clamp(static_cast<float>(m) / static_cast<float>(v.morphLen), 0.0f, 1.0f);
        return 0.5f - 0.5f * std::cos(kPi * t);
    }
    static double glideOmega(const Part& p, float s) noexcept {
        if (p.wT == p.w0 || p.w0 <= 0.0 || p.wT <= 0.0) return p.w0 + (p.wT - p.w0) * s;
        return std::exp((1.0 - s) * std::log(p.w0) + s * std::log(p.wT));
    }
    static double wrap(double ph) noexcept {
        const double twoPi = 6.283185307179586;
        return ph - twoPi * std::floor(ph / twoPi + 0.5);
    }

    /// Fotogramma della voce all'istante nextFrame; poi avanza la griglia, le fasi e il morph.
    void renderFrame(Voice& v) noexcept {
        renderInto(v, 0);
        // avanza le fasi al prossimo fotogramma (trapezio fra la frequenza di adesso e quella del prossimo)
        const float s0 = morphS(v, v.morphPos), s1 = morphS(v, v.morphPos + 1);
        for (int p = 0; p < v.nParts; ++p) {
            Part& q = v.parts[p];
            if (q.mode == kDead) continue;
            double w0, w1;
            if (q.mode == kSteady) w0 = w1 = q.w0;
            else { w0 = glideOmega(q, s0); w1 = glideOmega(q, s1); }
            q.phase = wrap(q.phase + 0.5 * (w0 + w1) * H);
        }
        if (v.morphLen > 0) {
            ++v.morphPos;
            if (v.morphPos >= v.morphLen) finishMorph(v);
        }
        v.nextFrame += H;
        advanceDrift(v);
    }

    /// Fine del morph: chi ha un bersaglio diventa ferma sulla forma d'arrivo, chi sfumava sparisce.
    void finishMorph(Voice& v) noexcept {
        int n = 0;
        const int target = 1 - v.poolHalf;
        bool anyTarget = false;
        for (int p = 0; p < v.nParts; ++p) {
            Part q = v.parts[p];
            if (q.mode == kDead) continue;
            if (q.mode == kMorph) {
                if (q.tOff < 0 || q.rT1 <= 0.0f) continue; // sfumata
                q.mode = kSteady;
                q.aLo = q.tLo; q.aLen = q.tLen; q.aOff = q.tOff; q.aB0 = q.tB0; q.aAmp = q.tAmp;
                q.w0 = q.wT; q.g = 1.0f; q.tOff = -1;
                anyTarget = true;
            }
            v.parts[n++] = q;
        }
        v.nParts = n;
        v.morphLen = 0;
        v.morphPos = 0;
        if (anyTarget) v.poolHalf = target;
    }

    /// Somma nel fotogramma (k = 0: quello di adesso; k < 0: rodaggio, k fotogrammi prima, solo la parte da adesso in poi).
    void renderInto(Voice& v, int k) noexcept {
        float* Yr = yr.data();
        float* Yi = yi.data();
        std::fill(yr.begin(), yr.end(), 0.0f);
        std::fill(yi.begin(), yi.end(), 0.0f);
        const float s = morphS(v, v.morphPos);
        const double dt = static_cast<double>(k) * H;
        for (int p = 0; p < v.nParts; ++p) {
            const Part& q = v.parts[p];
            if (q.mode == kDead) continue;
            if (q.mode == kSteady) {
                const double ph = q.phase + q.w0 * (dt - 0.5 * N); // fase a n = 0
                const float c = static_cast<float>(std::cos(ph)) * q.g, sn = static_cast<float>(std::sin(ph)) * q.g;
                const float* ar = v.pr.data() + q.aOff;
                const float* ai = v.pi.data() + q.aOff;
                for (int j = 0; j < q.aLen; ++j) {
                    const int b = q.aLo + j;
                    Yr[b] += ar[j] * c - ai[j] * sn;
                    Yi[b] += ar[j] * sn + ai[j] * c;
                }
                continue;
            }
            // morph: nucleo alla frequenza di adesso + residui spostati di bin interi
            const double w = glideOmega(q, s);
            const double ph = q.phase + w * (dt - 0.5 * N); // fase a n = 0 (tangente al centro)
            const float c = static_cast<float>(std::cos(ph)), sn = static_cast<float>(std::sin(ph));
            const float pos = static_cast<float>(w * N / 6.283185307179586);
            const float ampK = q.amp0 + (q.ampT - q.amp0) * s;
            const float rA = q.rA0 * (1.0f - s), rT = q.rT1 * s;
            addKernel(pos, ampK, c, sn, 1.0f);
            if (rA > 0.0f && q.aLen > 0) {
                const int sh = static_cast<int>(std::lround(pos - q.aB0));
                addRegion(v, q.aLo + sh, q.aLen, q.aOff, rA * c, rA * sn);
                addKernel(q.aB0 + static_cast<float>(sh), q.aAmp * rA, c, sn, -1.0f);
            }
            if (rT > 0.0f && q.tOff >= 0) {
                const int sh = static_cast<int>(std::lround(pos - q.tB0));
                addRegion(v, q.tLo + sh, q.tLen, q.tOff, rT * c, rT * sn);
                addKernel(q.tB0 + static_cast<float>(sh), q.tAmp * rT, c, sn, -1.0f);
            }
        }
        Yr[0] = Yi[0] = 0.0f;
        Yr[h] = Yi[h] = 0.0f;
        // Carattere: deriva lenta e casuale di ogni bin
        if (v.driftOn) {
            for (int b = 1; b < h; ++b) {
                const float r = Yr[b], i = Yi[b];
                Yr[b] = r * v.drR[b] - i * v.drI[b];
                Yi[b] = r * v.drI[b] + i * v.drR[b];
            }
        }
        // Tono
        if (toneOn) for (int b = 1; b < h; ++b) { Yr[b] *= tilt[b]; Yi[b] *= tilt[b]; }
        fft.inverse(Yr, Yi, frame.data());
        // finestra di sintesi e somma (Σ w² = 1,5 con passo N/4)
        const int64_t t0 = v.nextFrame + static_cast<int64_t>(k) * H;
        const float norm = 1.0f / 1.5f;
        const int from = k < 0 ? -k * H : 0;
        float* ola = v.ola.data();
        for (int n = from; n < N; ++n) ola[static_cast<size_t>((t0 + n) & (N - 1))] += frame[n] * win[n] * norm;
    }

    inline void addRegion(const Voice& v, int lo, int len, int off, float c, float sn) noexcept {
        float* Yr = yr.data();
        float* Yi = yi.data();
        const float* ar = v.pr.data() + off;
        const float* ai = v.pi.data() + off;
        int j0 = 0, j1 = len;
        if (lo < 1) j0 = 1 - lo;
        if (lo + len > h) j1 = h - lo;
        for (int j = j0; j < j1; ++j) {
            const int b = lo + j;
            Yr[b] += ar[j] * c - ai[j] * sn;
            Yi[b] += ar[j] * sn + ai[j] * c;
        }
    }

    /// + sign · (amp/2) e^{iψ} W(b − pos) sui bin vicini a pos.
    inline void addKernel(float pos, float amp, float c, float sn, float sign) noexcept {
        if (amp == 0.0f) return;
        float* Yr = yr.data();
        float* Yi = yi.data();
        const int b0 = static_cast<int>(std::floor(pos));
        const float halfA = 0.5f * amp * sign;
        const float lin = -kPi * static_cast<float>(N - 1) / static_cast<float>(N);
        for (int b = b0 - 2; b <= b0 + 3; ++b) {
            if (b < 1 || b >= h) continue;
            const float x = static_cast<float>(b) - pos;
            const float m = kernelMag(x) * halfA;
            const float ang = lin * x;
            const float wr = m * std::cos(ang), wi = m * std::sin(ang);
            Yr[b] += wr * c - wi * sn;
            Yi[b] += wr * sn + wi * c;
        }
    }

    // ---- Carattere
    void resetDrift(Voice& v) noexcept {
        std::fill(v.drR.begin(), v.drR.end(), 1.0f);
        std::fill(v.drI.begin(), v.drI.end(), 0.0f);
        std::fill(v.drD.begin(), v.drD.end(), 0.0f);
        v.driftOn = false; // si accende al primo fotogramma se il Carattere è sopra zero
        v.driftRenorm = 0;
    }
    inline float rnd(Voice& v) noexcept {
        uint32_t x = v.rng; x ^= x << 13; x ^= x >> 17; x ^= x << 5; v.rng = x;
        return static_cast<float>(static_cast<int32_t>(x)) * (1.0f / 2147483648.0f);
    }
    void advanceDrift(Voice& v) noexcept {
        const float c = std::clamp(set.character, 0.0f, 1.0f);
        if (c <= 0.001f) { // a zero si torna alle fasi agganciate
            if (v.driftOn) { std::fill(v.drR.begin(), v.drR.end(), 1.0f); std::fill(v.drI.begin(), v.drI.end(), 0.0f); std::fill(v.drD.begin(), v.drD.end(), 0.0f); }
            v.driftOn = false;
            return;
        }
        v.driftOn = true;
        // deviazione di frequenza per bin: rumore filtrato (≈0,4 s), fino a ±3 Hz a Carattere 1
        const float sigma = 2.0f * kPi * 3.0f * static_cast<float>(H) / fs * c * c;
        const float a = std::exp(-static_cast<float>(H) / (0.4f * fs));
        const float drive = sigma * std::sqrt(std::max(0.0f, 1.0f - a * a)) * 1.732f; // rumore uniforme: varianza 1/3
        for (int b = 1; b < h; ++b) {
            float d = v.drD[b] * a + drive * rnd(v);
            v.drD[b] = d;
            // e^{id} ≈ (1 − d²/2, d − d³/6)
            const float cr = 1.0f - 0.5f * d * d, ci = d - d * d * d * (1.0f / 6.0f);
            const float r = v.drR[b], i = v.drI[b];
            v.drR[b] = r * cr - i * ci;
            v.drI[b] = r * ci + i * cr;
        }
        if (++v.driftRenorm >= 16) {
            v.driftRenorm = 0;
            for (int b = 1; b < h; ++b) {
                const float m = std::sqrt(v.drR[b] * v.drR[b] + v.drI[b] * v.drI[b]);
                if (m > 0.0f) { v.drR[b] /= m; v.drI[b] /= m; }
            }
        }
    }

    // ---- Tono
    void updateTone() noexcept {
        const float t = std::clamp(set.tone, 0.0f, 1.0f);
        toneOn = std::fabs(t - 0.5f) > 0.002f;
        if (t == lastTone) return;
        lastTone = t;
        const float k = toneSlopeDbOct(t) * 0.11512925464970229f; // dB → ln
        for (int b = 0; b <= h; ++b) tilt[b] = std::exp(k * tiltLog[b]);
    }

    void publish() noexcept {
        int live = 0;
        bool sounding = false;
        for (auto& v : voices) if (v.active) { sounding = true; if (!v.dying) ++live; }
        int f = 0;
        if (jobHead != jobTail || anaStage != 0 || armed >= 0) f |= kFlagCapturing;
        if (sounding) f |= kFlagFrozen;
        if (held) f |= kFlagHeld;
        if (listening) f |= kFlagListening;
        layersOut.store(live, std::memory_order_relaxed);
        flagsOut.store(f, std::memory_order_relaxed);
    }

    // ================================================================ dati
    float fs = 48000.0f;
    int N = 4096, h = 2048, H = 1024, S = 256, D = 512;
    RealFft fft;
    std::vector<float> win, frame;
    Settings set;
    int64_t now = 0;

    // ascolto
    bool listening = false;
    int64_t ringValidFrom = 0;
    std::vector<float> ring;
    int ringSize = 0, ringMask = 0;
    std::vector<float> segE;
    int segCount = 0, segMask = 0;
    float segAcc = 0.0f;
    int64_t exclude = 1920, refractory = 3840, maxWait = 24000, lookback = 24000, ringMargin = 9600;
    // rivelatore d'attacchi
    float hb0 = 0, hb1 = 0, hb2 = 0, ha1 = 0, ha2 = 0;
    float hx1 = 0, hx2 = 0, hy1 = 0, hy2 = 0;
    float fastEnv = 0, slowEnv = 0, peakEnv = 0, fastRel = 0.99f, slowCoef = 0.999f, peakRel = 0.999f;
    int64_t lastTransient = 0, candidateAt = -1;
    static constexpr int kOnsetHist = 64;
    std::array<int64_t, kOnsetHist> onsets{};
    int onsetCount = 0;
    bool autoOn = false;
    float autoThr = 0.03f;
    bool held = false;

    // catture
    std::array<Job, kMaxJobs> jobs{};
    uint32_t jobHead = 0, jobTail = 0;
    int anaStage = 0, anaK = 0, passK = -1, nWin = 0;
    int64_t mainEnd = 0;
    std::array<int64_t, kMaxMemWin> winEnd{};
    std::vector<float> re1, im1, re2, im2, mag, powSum, powMax;
    std::vector<int> argK, cand;
    int nPeaks = 0;
    std::array<int, kMaxPeaks> peakBin{}, peakLo{}, peakHi{};
    Staged stage;
    int armed = -1;
    int64_t lastCaptureEnd = -1;
    int lastCaptureParts = 0, captures = 0;

    // sintesi
    std::array<Voice, kMaxVoices> voices;
    int activeVoices = 0;
    std::vector<float> yr, yi, tilt, tiltLog;
    float lastTone = 0.5f;
    bool toneOn = false;
    // appoggi del morph (preallocati)
    static constexpr int kHist = 193;
    std::array<float, kHist> hist{};
    std::array<int, kMaxParts> oldIdx{}, newIdx{};
    std::array<uint8_t, kMaxPeaks> newUsed{};
    std::array<Part, kMaxPeaks> newTmp{};
    std::vector<float> tmpR = std::vector<float>(8193, 0.0f), tmpI = std::vector<float>(8193, 0.0f);

    // uscita
    float dryG = 1.0f, effG = 1.0f, dryStep = 0.001f;
    bool effInit = false;

    // comandi e stato per l'interfaccia
    std::array<std::atomic<uint8_t>, kCmdQueue> cmdBuf{};
    std::atomic<uint32_t> cmdHead{0}, cmdTail{0};
    std::atomic<int> layersOut{0}, flagsOut{0};
};

} // namespace dsp

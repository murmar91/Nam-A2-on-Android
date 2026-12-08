// EffectChain.h — catena di elaborazione completa, indipendente da Oboe/Android
// (compilabile e testabile anche su desktop, base per il futuro port iOS/macOS).
//
//  IN ─► DC ─► Input ─► [18 blocchi nell'ordine scelto dall'utente] ─► Master ─► Limiter ─► OUT L/R
//  Ordine predefinito della catena storica: Gate Comp Boost Drive NAM1 NAM2 EQ Chorus Phaser Delay Riverbero IR Pedale-NAM Tremolo Wah Pitch Rotary Pad
//  (l'app imposta all'avvio Block.DEFAULT_ORDER: Wah e Pitch davanti ai saturatori, il Pad dopo gli ampli, Tremolo e Rotary in coda).
//  Il Pad (freeze alla Deep Freeze) congela l'ultima nota senza attacco: pulito invariato (anche stereo), congelato mono uguale
//  sui due canali. Il congelato è uno stato, non un parametro: sopravvive ai cambi di preset come una coda.
//  Il pedale NAM è un modello parametrico (.pnam) con le manopole del pedale catturato; mono, come i NAM.
//  Il blocco IR è una risposta all'impulso libera (cassa, strumento acustico, riverbero): segue il segnale mono o stereo.
//
// Mono/stereo: il segnale resta mono finché un blocco stereo (Chorus, Phaser, Delay, Riverbero, Rotary) non lo
// rende stereo; un blocco mono (Gate, Comp, Boost, Drive, NAM, EQ) dopo un blocco stereo riceve la
// somma (L+R)/2, come un ampli vero dopo un delay stereo. I due NAM affiancati possono lavorare in
// serie (con blend "solo il primo ↔ primo→secondo") o in parallelo (blend "primo ↔ secondo").
// Il Rotary (Leslie) ha un solo ingresso, come il mobile vero: un segnale stereo davanti si somma; esce stereo (due microfoni).
// Cambiare l'ordine mentre si suona: breve dissolvenza (~5 ms) per non avere click.
//
// Effetti spenti = zero CPU. Delay e riverbero a effetto spento lasciano sfumare le code ("trails")
// e si fermano da soli quando la coda è sotto -100 dBFS.
#pragma once

#include <array>
#include <atomic>
#include <memory>
#include <string>
#include <vector>

#include "NamSlot.h"
#include "Handoff.h"
#include "../dsp/IrLoader.h"
#include "Params.h"
#include "../dsp/Boost.h"
#include "../dsp/Chorus.h"
#include "../dsp/Compressor.h"
#include "../dsp/DComp.h"
#include "../dsp/Delay.h"
#include "../dsp/Drive.h"
#include "../dsp/DspCommon.h"
#include "../dsp/Equalizer.h"
#include "../dsp/NoiseGate.h"
#include "../dsp/Phaser.h"
#include "../dsp/Tremolo.h"
#include "../dsp/ParamEq.h"
#include "../dsp/Octaver.h"
#include "../dsp/AutoWah.h"
#include "../dsp/Reverb.h"
#include "../dsp/Rotary.h"
#include "../dsp/Pad.h"

namespace engine {

class EffectChain {
public:
    /// Dimensione massima del sotto-blocco interno (NAM viene preparato con questo valore).
    static constexpr int kMaxBlock = 512;
    static constexpr int kNumSlots = 2;
    /// Le IR sono tre: una dopo ciascun modello e l'IR libera (blocco kBlkIr).
    static constexpr int kNumIrs = kNumSlots + 1;
    static constexpr int kIrFxSlot = kNumSlots;

    /// Filtro di una IR: la libera ha limite di lunghezza maggiore ed è stereo. lengthIndex = selettore di lunghezza
    /// (parametro irLenParam(irSlot): 0 naturale, poi 8192/4096/2048/1024 campioni a 48 kHz).
    static std::unique_ptr<dsp::IrFilter> buildIr(int irSlot, const dsp::IrSource& src, double rate, std::string& err, int lengthIndex = 0) {
        return irSlot == kIrFxSlot ? dsp::makeIrFilter(src, rate, err, dsp::kIrFxMaxSeconds, true, lengthIndex)
                                   : dsp::makeIrFilter(src, rate, err, dsp::kIrMaxSeconds, false, lengthIndex);
    }
    /// Cambio di IR (nuovo file o nuova lunghezza) mentre si suona: la nuova gira prima in parallelo per riempire la sua
    /// memoria (fino a kIrSwapWarmSeconds, o la sua lunghezza se è più corta) mentre si sente ancora la vecchia; poi
    /// dissolvenza incrociata di kIrSwapSeconds. Una cassa entra così già completa: niente click né transitorio.
    static constexpr double kIrSwapWarmSeconds = 0.1;
    static constexpr double kIrSwapSeconds = 0.02;

    /// Alloca tutto il necessario. SOLO a stream fermo.
    void prepare(double sampleRate, const ParamStore& params);

    /// Thread audio. in: mono, outL/outR: buffer separati. n arbitrario (spezzato in sotto-blocchi).
    void process(const float* in, float* outL, float* outR, int n, const ParamStore& params) noexcept;

    NamSlot& slot(int i) { return mSlots[i]; }
    /// IR (cabinet) dopo il modello i: consegna lock-free al thread audio come per i modelli. La IR sostituita resta in uso
    /// per kIrSwapSeconds (dissolvenza incrociata), poi il thread audio la restituisce e install() la libera.
    using IrHandoff = Handoff<dsp::IrFilter, true>;
    IrHandoff& ir(int i) { return mIr[i]; }
    /// Pedale NAM parametrico (blocco kBlkPnam): consegna lock-free al thread audio come per i modelli.
    Handoff<PnamVoice>& pedal() { return mPedal; }
    double sampleRate() const { return mSampleRate; }

    /// Ordine dei blocchi (qualsiasi thread, lock-free). false se non è una permutazione di 0..kNumBlocks-1.
    bool setOrder(const int* blocks, int n) noexcept;
    /// L'ordine viaggia fra i thread come un solo numero a 64 bit: l'indice della permutazione (codice di Lehmer), che
    /// basta fino a 20 blocchi (20! < 2^63). L'ordine identico (Gate, Comp, … nell'ordine degli indici) vale 0.
    static uint64_t packOrder(const int* blocks) noexcept;
    static void unpackOrder(uint64_t packed, int* blocks) noexcept;
    static uint64_t defaultOrder() noexcept;
    /// Ordine effettivamente in uso dal thread audio (per i test).
    uint64_t activeOrder() const noexcept { return mActiveOrder.load(std::memory_order_relaxed); }

    /// Pad (7z21): comando dal thread dell'interfaccia (dsp::Pad::Command), letto all'inizio del prossimo blocco. false se la
    /// coda è piena. Un solo thread che manda comandi.
    bool padCommand(int cmd) noexcept { return pad.push(cmd); }
    /// Il Pad è sulla Board (lo dice l'interfaccia; stato, non parametro): allora ascolta anche da spento, e FREEZE congela
    /// l'istante appena suonato. Fuori dalla Board e spento non fa niente (zero CPU) e cattura dalla pressione in poi.
    void setPadOnBoard(bool onBoard) noexcept { mPadOnBoard.store(onBoard, std::memory_order_relaxed); }
    bool padOnBoard() const noexcept { return mPadOnBoard.load(std::memory_order_relaxed); }
    /// Stato del Pad per l'interfaccia: strati che suonano e bit dsp::Pad::Flag.
    int padLayers() const noexcept { return pad.layers(); }
    int padFlags() const noexcept { return pad.flags(); }
    /// Hold del delay (7z20): richiesta e tempo elastico, da qualunque thread (lock-free); il thread audio li legge una volta
    /// per blocco. Non è un parametro: non va nei preset né nell'esportazione.
    void setDelayHold(bool on, bool elastic) noexcept {
        mDelayHoldElastic.store(elastic, std::memory_order_relaxed);
        mDelayHoldReq.store(on, std::memory_order_relaxed);
    }

    // Metering (letto dal thread UI)
    std::atomic<float> inputPeak{0.0f};
    std::atomic<float> outputPeak{0.0f};
    std::atomic<bool> gateOpen{false};
    std::atomic<float> compGainReductionDb{0.0f};
    /// Stato dell'hold del delay: 0 spento, 1 attivo, 2 in rilascio, 3 rifiutato (delay spento e già silenzioso, oppure coda
    /// finita: niente da tenere; resta 3 finché la richiesta non torna a zero).
    std::atomic<int> delayHoldState{0};

private:
    /// Stato "code": l'effetto continua a girare finché la coda non si è spenta.
    struct Tail {
        dsp::BypassRamp feed;   // rampa del segnale in ingresso all'effetto
        bool active = false;
        int quietSamples = 0;
        bool needsClear = false;
        float dryG = 1.0f, wetG = 1.0f; // guadagni correnti del bilanciamento chitarra/effetto
    };

    void processBlock(const float* in, float* outL, float* outR, int n) noexcept;
    void runBlock(int block, float* L, float* R, int n) noexcept;
    void toMono(const float* L, const float* R, int n) noexcept;
    dsp::Rotary::Settings rotarySettings() const noexcept;
    dsp::Pad::Settings padSettings() const noexcept;
    void toStereo(float* L, float* R, int n) noexcept;
    void runAmp(int k, int n) noexcept;
    /// Uscita "piena" del modello k (senza bypass) in out; r0/r1 = rampa di accensione nel blocco.
    bool ampWet(int k, const float* in, float* out, int n, float& r0, float& r1) noexcept;
    void runAmpPair(int first, int second, int n) noexcept;
    template <typename F> void mono(dsp::BypassRamp& by, int onId, int n, F&& fx) noexcept;
    template <typename F> void stereo(dsp::BypassRamp& by, int onId, float* L, float* R, int n, F&& fx) noexcept;
    /// Mix chitarra/effetto: uscita = dry*g_dry + (uscita - dry)*g_wet, con rampa; 0.5 = invariato.
    void blendTail(Tail& t, bool isOn, float blend, float* L, float* R, const float* dryL, const float* dryR, int n) noexcept;
    bool updateTail(Tail& t, int onId, const float* L, const float* R, const float* dryL, const float* dryR, int n) noexcept;
    /// IR s su L (e R se non nullo) → w (e wr). Subito dopo uno scambio anche la IR precedente gira: riscaldamento della nuova,
    /// poi dissolvenza (vedi kIrSwapWarmSeconds). wasRunning = la IR stava già suonando (altrimenti la precedente ha memoria vecchia).
    void irRun(int s, dsp::IrFilter* f, bool wasRunning, const float* L, const float* R, float* w, float* wr, int n) noexcept;

    double mSampleRate = 48000.0;
    std::array<NamSlot, kNumSlots> mSlots;
    std::array<IrHandoff, kNumIrs> mIr;
    std::array<const dsp::IrFilter*, kNumIrs> irSwapFrom{};  // IR precedente della dissolvenza in corso (nullptr = nessuna)
    std::array<int, kNumIrs> irSwapPos{};                    // < 0: riscaldamento della nuova; 0..irSwapLen: dissolvenza
    std::array<bool, kNumIrs> irSwapUsed{};                  // la precedente è servita in questo blocco
    int irSwapLen = 960, irSwapWarm = 4800;
    Handoff<PnamVoice> mPedal;
    dsp::BypassRamp pedalBy;
    dsp::GainRamp pedalIn, pedalOut;
    std::array<dsp::BypassRamp, kNumSlots> irBy;
    std::array<dsp::GainRamp, kNumSlots> irGain;
    // IR libera: quota di segnale con IR (mix × acceso) in rampa, livello, e se era ferma (memoria del filtro da azzerare)
    float irFxAmt = 0.0f;
    bool irFxWasOff = true;
    dsp::GainRamp irFxGain;
    std::array<float, kNumParams> p{};

    dsp::DcBlocker dc;
    dsp::NoiseGate gate;
    dsp::Compressor comp;
    dsp::DComp dcomp;
    int mCompModeLast = 0;
    dsp::Boost boost;
    dsp::Drive drive;
    dsp::Equalizer eq;
    dsp::Chorus chorus;
    dsp::Phaser phaser;
    dsp::Tremolo tremolo;
    dsp::ParamEq paramEq;
    dsp::Octaver pitch;
    dsp::AutoWah wah;
    dsp::Rotary rotary;
    float rotaryMixCur = 1.0f; // Mix del Rotary già raggiunto (si porta al nuovo valore lungo il blocco)
    dsp::Pad pad;
    std::atomic<bool> mPadOnBoard{false};
    int mEqModeLast = 0;
    dsp::StereoDelay delay;
    dsp::ReverbSuite reverb;

    dsp::GainRamp inGain, masterGain;
    std::array<dsp::GainRamp, kNumSlots> ampIn, ampOut;
    dsp::BypassRamp gateBy, compBy, boostBy, driveBy, eqBy, chorusBy, phaserBy, pitchBy, wahBy, rotaryBy;
    std::array<dsp::BypassRamp, kNumSlots> ampBy;
    Tail delayTail, reverbTail;
    // hold del delay: richiesta (UI), tempo elastico, fronte della richiesta e rifiuto (thread audio)
    std::atomic<bool> mDelayHoldReq{false}, mDelayHoldElastic{true};
    bool mHoldReqPrev = false, mHoldRefused = false;
    dsp::GainRamp serialBlend, parallelBlend; // blend dei due NAM affiancati

    // Ordine dei blocchi: richiesto (UI) e in uso (audio), come indice di permutazione (packOrder)
    std::atomic<uint64_t> mRequestedOrder{defaultOrder()};
    std::atomic<uint64_t> mActiveOrder{defaultOrder()};
    int mOrder[kNumBlocks] = {};
    int mOrderPhase = 0;           // 0 stabile, 1 dissolvenza in uscita, 2 in entrata
    float mOrderGain = 1.0f, mOrderStep = 1.0f / 240.0f;
    bool mStereo = false;          // stato del segnale durante processBlock

    // Buffer di lavoro pre-allocati (nessuna allocazione nel thread audio)
    std::vector<float> buf, dry, ampInBuf, ampOutBuf, dryL, dryR, pairIn, wetA, wetB, irBuf, irBufR, irOld, irOldR;
    std::vector<float> diBuf;      // ingresso DI della catena (dopo Input): rivelatore d'attacchi del Pad
    float inPeakHold = 0.0f, outPeakHold = 0.0f, grHold = 0.0f;
    int tailHoldSamples = 24000;
};

} // namespace engine

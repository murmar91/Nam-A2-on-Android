// EffectChain.h — catena di elaborazione completa, indipendente da Oboe/Android
// (compilabile e testabile anche su desktop, base per il futuro port iOS/macOS).
//
//  IN ─► DC ─► Input ─► [la fila: blocchi e segnaposti nell'ordine scelto dall'utente] ─► Master ─► Limiter ─► OUT L/R
//  Ordine predefinito della catena storica: Gate Comp Boost Drive NAM1 NAM2 EQ Chorus Phaser Delay Riverbero IR Pedale-NAM Tremolo Wah Pitch Rotary Pad
//  (l'app imposta all'avvio Block.DEFAULT_ORDER: Wah e Pitch davanti ai saturatori, il Pad dopo gli ampli, Tremolo e Rotary in coda).
//  Il Pad (freeze alla Deep Freeze) congela l'ultima nota senza attacco: pulito invariato (anche stereo), congelato mono uguale
//  sui due canali. Il congelato è uno stato, non un parametro: sopravvive ai cambi di preset come una coda.
//  Il pedale NAM è un modello parametrico (.pnam) con le manopole del pedale catturato; mono, come i NAM.
//  Il blocco IR è una risposta all'impulso libera (cassa, strumento acustico, riverbero): segue il segnale mono o stereo.
//
// Split (DECISIONI 7z31): ogni effetto ha due esemplari (blocchi 0…17 e kBlk2Base…), e la fila contiene tre segnaposti:
//   … [comune] SPLIT [lato sinistro] — B — [lato destro] MIX [comune, dopo il mixer] …
// Con lo split acceso i due lati ricevono lo stesso segnale (quello dopo la parte comune), girano uno dopo l'altro e il mixer
// li riunisce (livello, mono/stereo e pan per lato). Spento: suona la fila senza il lato destro. Gli effetti non cambiano: ogni
// esemplare ha le sue istanze e legge i suoi parametri (il secondo da kFx2Base, attraverso una «vista» con gli id del primo).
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
#include <mutex>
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
    /// Le IR sono quattro: una dopo ciascun modello e l'IR libera nei suoi due esemplari (blocchi kBlkIr e il suo secondo).
    static constexpr int kNumIrs = kNumSlots + 2;
    static constexpr int kIrFxSlot = kNumSlots;
    /// Slot della IR libera dell'esemplare inst (0 o 1).
    static constexpr int irFxSlot(int inst) noexcept { return kIrFxSlot + (inst == 0 ? 0 : 1); }

    /// Filtro di una IR: la libera ha limite di lunghezza maggiore ed è stereo. lengthIndex = selettore di lunghezza
    /// (parametro irLenParam(irSlot): 0 naturale, poi 8192/4096/2048/1024 campioni a 48 kHz).
    static std::unique_ptr<dsp::IrFilter> buildIr(int irSlot, const dsp::IrSource& src, double rate, std::string& err, int lengthIndex = 0) {
        return irSlot >= kIrFxSlot ? dsp::makeIrFilter(src, rate, err, dsp::kIrFxMaxSeconds, true, lengthIndex)
                                   : dsp::makeIrFilter(src, rate, err, dsp::kIrMaxSeconds, false, lengthIndex);
    }
    /// Cambio di IR (nuovo file o nuova lunghezza) mentre si suona: la nuova gira prima in parallelo per riempire la sua
    /// memoria (fino a kIrSwapWarmSeconds, o la sua lunghezza se è più corta) mentre si sente ancora la vecchia; poi
    /// dissolvenza incrociata di kIrSwapSeconds. Una cassa entra così già completa: niente click né transitorio.
    static constexpr double kIrSwapWarmSeconds = 0.1;
    static constexpr double kIrSwapSeconds = 0.02;

    /// La fila: tutti i kNumBlocksAll blocchi una volta e i tre segnaposti (kMarkSplit, kMarkRight, kMarkMix) in quest'ordine.
    static constexpr int kTopoSize = kNumBlocksAll + 3;
    struct Topology {
        int n = 0;
        int8_t item[kTopoSize] = {};
        bool split = false;
    };
    /// Fila predefinita: i blocchi nell'ordine degli indici, poi i segnaposti, split spento (suona come la catena di sempre).
    static Topology defaultTopology() noexcept;
    /// Fila da un ordine dei soli blocchi 0…kNumBlocks-1 (come prima dello split): secondi esemplari e segnaposti in coda.
    static Topology topologyFromOrder(const int* blocks) noexcept;
    /// true se items[0..n) è una fila valida (ogni blocco una volta, i tre segnaposti in ordine).
    static bool validTopology(const int* items, int n) noexcept;

    EffectChain();

    /// Alloca tutto il necessario. SOLO a stream fermo.
    void prepare(double sampleRate, const ParamStore& params);

    /// Thread audio. in: mono, outL/outR: buffer separati. n arbitrario (spezzato in sotto-blocchi).
    void process(const float* in, float* outL, float* outR, int n, const ParamStore& params) noexcept;

    NamSlot& slot(int i) { return mSlots[i]; }
    /// IR (cabinet) dopo il modello i: consegna lock-free al thread audio come per i modelli. La IR sostituita resta in uso
    /// per kIrSwapSeconds (dissolvenza incrociata), poi il thread audio la restituisce e install() la libera.
    using IrHandoff = Handoff<dsp::IrFilter, true>;
    IrHandoff& ir(int i) { return mIr[i]; }
    /// Pedale NAM parametrico dell'esemplare inst (blocco kBlkPnam o il suo secondo): consegna lock-free al thread audio.
    Handoff<PnamVoice>& pedal(int inst = 0) { return fx[inst == 0 ? 0 : 1].pedal; }
    double sampleRate() const { return mSampleRate; }

    /// Ordine dei soli blocchi 0…kNumBlocks-1 (qualsiasi thread, lock-free per il thread audio): diventa una fila senza split.
    /// false se non è una permutazione.
    bool setOrder(const int* blocks, int n) noexcept;
    /// La fila con lo split (qualsiasi thread). false se non è valida (validTopology).
    bool setTopology(const int* items, int n, bool split) noexcept;
    /// L'ultima fila chiesta (per l'esportazione).
    Topology requestedTopology() const;
    /// Fila in uso dal thread audio (per i test: leggerla mentre il thread audio gira non è sicuro).
    const Topology& activeTopology() const noexcept { return mTopoActive; }

    /// Pad (7z21): comando dal thread dell'interfaccia (dsp::Pad::Command), letto all'inizio del prossimo blocco. false se la
    /// coda è piena. Un solo thread che manda comandi.
    bool padCommand(int cmd) noexcept { return padCommand(0, cmd); }
    bool padCommand(int inst, int cmd) noexcept { return fx[inst == 0 ? 0 : 1].pad.push(cmd); }
    /// Il Pad è sulla Board (lo dice l'interfaccia; stato, non parametro): allora ascolta anche da spento, e FREEZE congela
    /// l'istante appena suonato. Fuori dalla Board e spento non fa niente (zero CPU) e cattura dalla pressione in poi.
    void setPadOnBoard(bool onBoard) noexcept { setPadOnBoard(0, onBoard); }
    void setPadOnBoard(int inst, bool onBoard) noexcept { fx[inst == 0 ? 0 : 1].padOnBoard.store(onBoard, std::memory_order_relaxed); }
    bool padOnBoard(int inst = 0) const noexcept { return fx[inst == 0 ? 0 : 1].padOnBoard.load(std::memory_order_relaxed); }
    /// Stato del Pad per l'interfaccia: strati che suonano e bit dsp::Pad::Flag.
    int padLayers(int inst = 0) const noexcept { return fx[inst == 0 ? 0 : 1].pad.layers(); }
    int padFlags(int inst = 0) const noexcept { return fx[inst == 0 ? 0 : 1].pad.flags(); }
    /// Hold del delay (7z20): richiesta e tempo elastico, da qualunque thread (lock-free); il thread audio li legge una volta
    /// per blocco. Non è un parametro: non va nei preset né nell'esportazione.
    void setDelayHold(bool on, bool elastic) noexcept { setDelayHold(0, on, elastic); }
    void setDelayHold(int inst, bool on, bool elastic) noexcept {
        FxSet& f = fx[inst == 0 ? 0 : 1];
        f.holdElastic.store(elastic, std::memory_order_relaxed);
        f.holdReq.store(on, std::memory_order_relaxed);
    }

    // Metering (letto dal thread UI)
    std::atomic<float> inputPeak{0.0f};
    std::atomic<float> outputPeak{0.0f};
    std::atomic<bool> gateOpen{false};
    std::atomic<float> compGainReductionDb{0.0f};
    /// Stato dell'hold del delay: 0 spento, 1 attivo, 2 in rilascio, 3 rifiutato (delay spento e già silenzioso, oppure coda
    /// finita: niente da tenere; resta 3 finché la richiesta non torna a zero). delayHoldState2: il secondo Delay.
    std::atomic<int> delayHoldState{0};
    std::atomic<int> delayHoldState2{0};

private:
    /// Stato "code": l'effetto continua a girare finché la coda non si è spenta.
    struct Tail {
        dsp::BypassRamp feed;   // rampa del segnale in ingresso all'effetto
        bool active = false;
        int quietSamples = 0;
        bool needsClear = false;
        float dryG = 1.0f, wetG = 1.0f; // guadagni correnti del bilanciamento chitarra/effetto
    };

    /// Le istanze degli effetti di un esemplare e il loro stato. I NAM non ci sono: restano due blocchi singoli.
    struct FxSet {
        dsp::NoiseGate gate;
        dsp::Compressor comp;
        dsp::DComp dcomp;
        int compModeLast = 0;
        dsp::Boost boost;
        dsp::Drive drive;
        dsp::Equalizer eq;
        dsp::ParamEq paramEq;
        int eqModeLast = 0;
        dsp::Chorus chorus;
        dsp::Phaser phaser;
        dsp::Tremolo tremolo;
        dsp::Octaver pitch;
        dsp::AutoWah wah;
        dsp::Rotary rotary;
        float rotaryMixCur = 1.0f; // Mix del Rotary già raggiunto (si porta al nuovo valore lungo il blocco)
        dsp::Pad pad;
        std::atomic<bool> padOnBoard{false};
        dsp::StereoDelay delay;
        dsp::ReverbSuite reverb;
        dsp::BypassRamp gateBy, compBy, boostBy, driveBy, eqBy, chorusBy, phaserBy, pitchBy, wahBy, rotaryBy, pedalBy;
        Handoff<PnamVoice> pedal;
        dsp::GainRamp pedalIn, pedalOut;
        Tail delayTail, reverbTail;
        // IR libera: quota di segnale con IR (mix × acceso) in rampa, livello, e se era ferma (memoria del filtro da azzerare)
        float irFxAmt = 0.0f;
        bool irFxWasOff = true;
        dsp::GainRamp irFxGain;
        // hold del delay: richiesta (UI), tempo elastico, fronte della richiesta e rifiuto (thread audio)
        std::atomic<bool> holdReq{false}, holdElastic{true};
        bool holdReqPrev = false, holdRefused = false;
    };

    void processBlock(const float* in, float* outL, float* outR, int n) noexcept;
    /// Gira i blocchi items[0..count): due NAM vicini lavorano in coppia (serie/parallelo).
    void runSeq(const int8_t* items, int count, float* L, float* R, int n) noexcept;
    void runBlock(int block, float* L, float* R, int n) noexcept;
    /// Il blocco b ricomincia da zero (code, linee di ritardo): rientra in una fila dopo esserne rimasto fuori.
    void resetBlock(int block) noexcept;
    /// Prende la fila nuova e ne ricava le sezioni (thread audio, o stream fermo). resetNew: i blocchi che rientrano nella
    /// fila ricominciano da zero (resetBlock).
    void adoptTopology(const Topology& t, bool resetNew) noexcept;
    /// Mixer dello split: lato sinistro (leftL/leftR, leftStereo) e lato destro (buf o L/R, rightStereo) → L/R stereo.
    void mixSides(bool leftStereo, bool rightStereo, float* L, float* R, int n) noexcept;
    void toMono(const float* L, const float* R, int n) noexcept;
    static dsp::Rotary::Settings rotarySettings(const float* q) noexcept;
    static dsp::Pad::Settings padSettings(const float* q) noexcept;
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
    /// Coefficienti del mixer per un lato (uscita L = cLL·l + cLR·r, uscita R = cRL·l + cRR·r) dai suoi parametri.
    static void sideTargets(float levelDb, bool stereo, float pan, float c[4]) noexcept;

    double mSampleRate = 48000.0;
    std::array<NamSlot, kNumSlots> mSlots;
    std::array<IrHandoff, kNumIrs> mIr;
    std::array<const dsp::IrFilter*, kNumIrs> irSwapFrom{};  // IR precedente della dissolvenza in corso (nullptr = nessuna)
    std::array<int, kNumIrs> irSwapPos{};                    // < 0: riscaldamento della nuova; 0..irSwapLen: dissolvenza
    std::array<bool, kNumIrs> irSwapUsed{};                  // la precedente è servita in questo blocco
    int irSwapLen = 960, irSwapWarm = 4800;
    std::array<dsp::BypassRamp, kNumSlots> irBy;
    std::array<dsp::GainRamp, kNumSlots> irGain;
    std::array<float, kNumParams> p{};
    /// «Vista» del secondo esemplare: come p, ma ai posti dei parametri di effetto i valori del secondo esemplare.
    std::array<float, kNumParams> p2{};
    /// Vista dei parametri del blocco che sta girando (p o p2).
    const float* P = nullptr;

    dsp::DcBlocker dc;
    std::array<FxSet, 2> fx;

    dsp::GainRamp inGain, masterGain;
    std::array<dsp::GainRamp, kNumSlots> ampIn, ampOut;
    std::array<dsp::BypassRamp, kNumSlots> ampBy;
    dsp::GainRamp serialBlend, parallelBlend; // blend dei due NAM affiancati

    // La fila: scritta dall'interfaccia in un triple buffer (tre copie, un indice atomico; bit 4 = nuova), presa dal thread
    // audio nel mezzo della dissolvenza.
    std::array<Topology, 3> mTopoSlots{};
    std::atomic<int> mTopoMid{1};
    int mTopoBack = 2;              // copia dello scrittore (sotto mTopoWrite)
    int mTopoFront = 0;             // copia del thread audio
    mutable std::mutex mTopoWrite;  // scrittori (interfaccia, test): uno alla volta
    Topology mTopoLast{};           // ultima scritta (sotto mTopoWrite)
    Topology mTopoActive{};         // in uso (thread audio)
    // sezioni della fila in uso: 0 comune prima dello split, 1 lato sinistro, 2 lato destro, 3 dopo il mixer
    int8_t mSec[4][kTopoSize] = {};
    int mSecN[4] = {};
    bool mSplitOn = false;
    bool mPadInBranch[2] = {false, false}; // Pad (primo, secondo) in un ramo dello split: per Solo pad
    bool mRan[kNumBlocksAll] = {};  // blocchi che giravano con la fila precedente
    int mOrderPhase = 0;            // 0 stabile, 1 dissolvenza in uscita, 2 in entrata
    float mOrderGain = 1.0f, mOrderStep = 1.0f / 240.0f;
    bool mStereo = false;           // stato del segnale durante processBlock
    // mixer: coefficienti correnti per lato (cLL, cLR, cRL, cRR)
    float mMixC[2][4] = {};
    bool mMixInit = false;

    // Buffer di lavoro pre-allocati (nessuna allocazione nel thread audio)
    std::vector<float> buf, dry, ampInBuf, ampOutBuf, dryL, dryR, pairIn, wetA, wetB, irBuf, irBufR, irOld, irOldR;
    std::vector<float> diBuf;      // ingresso DI della catena (dopo Input): rivelatore d'attacchi del Pad
    std::vector<float> splitIn, splitInR, leftL, leftR; // split: ingresso del lato destro e uscita del sinistro
    float inPeakHold = 0.0f, outPeakHold = 0.0f, grHold = 0.0f;
    int tailHoldSamples = 24000;
};

} // namespace engine

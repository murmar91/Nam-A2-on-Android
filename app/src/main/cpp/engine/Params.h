// Params.h — ID dei parametri condivisi con Kotlin (NativeEngine.kt -> object Param).
// ATTENZIONE: l'ordine deve restare identico a quello definito lato Kotlin. I nuovi parametri vanno
// sempre AGGIUNTI in fondo (le impostazioni salvate sono indicizzate per numero).
#pragma once

#include <array>
#include <atomic>
#include <cstdint>

namespace engine {

/// Parametri di un effetto (tutti tranne ingresso, master, ampli NAM e mixer dello split): ognuno ha un secondo esemplare
/// da kFx2Base in poi (split, DECISIONI 7z31). Il numero è verificato da uno static_assert più sotto.
inline constexpr int kFxParamCount = 154;

enum Param : int {
    kInputGainDb = 0,
    kGateOn,
    kGateThresholdDb,
    kGateReleaseMs,
    kAmp1On,
    kAmp1InDb,
    kAmp1OutDb,
    kAmp2On,
    kAmp2InDb,
    kAmp2OutDb,
    kAmpNormalize,
    kEqOn,
    kEqBassDb,
    kEqMidDb,
    kEqMidHz,
    kEqTrebleDb,
    kDelayOn,
    kDelayTimeMs,
    kDelayFeedback,
    kDelayMix,
    kReverbOn,
    kReverbSize,
    kReverbDamp,
    kReverbMix,
    kMasterDb,
    // ---- v0.2: compressore ----
    kCompOn,          // 25
    kCompMode,        // 0 = semplice, 1 = avanzato, 2 = dComp (stesse manopole del semplice)
    kCompSustain,
    kCompLevelDb,
    kCompThresholdDb,
    kCompRatio,
    kCompAttackMs,
    kCompReleaseMs,
    kCompKneeDb,
    kCompMakeupDb,
    kCompMix,
    kCompScHpfHz,
    // ---- boost / drive ----
    kBoostOn,         // 37
    kBoostType,
    kBoostGainDb,
    kDriveOn,         // 40
    kDriveType,
    kDriveGain,
    kDriveTone,
    kDriveLevelDb,
    kDriveMix,
    // ---- modulazioni ----
    kChorusOn,        // 46
    kChorusMode,
    kChorusRateHz,
    kChorusDepth,
    kChorusMix,
    kPhaserOn,        // 51
    kPhaserStages,    // indice: 0=4, 1=6, 2=8, 3=12 stadi
    kPhaserRateHz,
    kPhaserDepth,
    kPhaserFeedback,
    kPhaserMix,
    // ---- delay esteso ----
    kDelayModel,      // 57: 0 digitale, 1 analogico, 2 nastro, 3 reverse
    kDelayTone,
    kDelayMod,
    kDelayPingPong,
    kDelayMulti,
    kDelayPattern,
    kDelayShimmer,
    kDelaySubdiv,     // solo UI (tap tempo): 0 1/4, 1 1/8., 2 1/8, 3 1/4T, 4 1/16
    kDelayBpm,        // solo UI: ultimo tempo battuto (0 = libero)
    // ---- riverbero esteso ----
    kReverbType,      // 66: 0 room, 1 hall, 2 plate, 3 spring, 4 shimmer
    kReverbDecay,
    kReverbPredelayMs,
    kReverbShimmer,   // solo Shimmer: quanta coda passa dal pitch shifter (gli altri controlli dello Shimmer in coda, 170+)
    // ---- bilanciamento chitarra/effetto (0 = solo chitarra, 0.5 = com'è (dry pieno + effetto), 1 = solo effetto) ----
    kDelayBlend,      // 70
    kReverbBlend,
    // ---- due NAM vicini nella pedalboard: serie o parallelo ----
    kAmpRouting,      // 72: 0 = serie (primo → secondo), 1 = parallelo
    kAmpSerialBlend,  // 0 = solo il primo, 1 = primo → secondo (com'era)
    kAmpParallelBlend,// 0 = solo il primo, 0.5 = entrambi, 1 = solo il secondo
    // ---- IR (cabinet) dopo ciascun modello NAM ----
    kAmp1IrOn,        // 75
    kAmp1IrDb,        // livello dell'IR, dB
    kAmp2IrOn,
    kAmp2IrDb,
    // ---- IR libera: pedale a sé, spostabile ovunque nella catena (cassa, strumento acustico, riverbero a convoluzione) ----
    kIrFxOn,          // 79
    kIrFxMix,         // 0 = solo segnale originale, 1 = solo IR
    kIrFxLevelDb,     // livello dell'IR prima del mix, dB
    // ---- delay: ducking (le ripetizioni si abbassano mentre si suona) ----
    kDelayDuck,       // 82: 0 = spento, 1 = ripetizioni abbassate di 36 dB mentre si suona
    kDelayDuckRelease,// ms: tempo con cui le ripetizioni tornano (entro 3 dB) dopo l'ultima nota
    // ---- NAM parametrici (.pnam): pedale libero (blocco kBlkPnam) e valori grezzi delle manopole/interruttori del modello ----
    kPnamFxOn,        // 82
    kPnamFxInDb,      // ingresso del pedale, dB
    kPnamFxOutDb,     // uscita del pedale, dB
    // valori grezzi dei controlli (unità del modello: 0–10, indice di posizione…), 12 per modello: amp 1, amp 2, pedale.
    // Al caricamento il motore li porta ai predefiniti del modello; poi l'interfaccia ci scrive i suoi.
    kPnamAmp1C0,
    kPnamAmp1C1,
    kPnamAmp1C2,
    kPnamAmp1C3,
    kPnamAmp1C4,
    kPnamAmp1C5,
    kPnamAmp1C6,
    kPnamAmp1C7,
    kPnamAmp1C8,
    kPnamAmp1C9,
    kPnamAmp1C10,
    kPnamAmp1C11,
    kPnamAmp2C0,
    kPnamAmp2C1,
    kPnamAmp2C2,
    kPnamAmp2C3,
    kPnamAmp2C4,
    kPnamAmp2C5,
    kPnamAmp2C6,
    kPnamAmp2C7,
    kPnamAmp2C8,
    kPnamAmp2C9,
    kPnamAmp2C10,
    kPnamAmp2C11,
    kPnamFxC0,
    kPnamFxC1,
    kPnamFxC2,
    kPnamFxC3,
    kPnamFxC4,
    kPnamFxC5,
    kPnamFxC6,
    kPnamFxC7,
    kPnamFxC8,
    kPnamFxC9,
    kPnamFxC10,
    kPnamFxC11,
    // ---- tremolo (blocco aggiunto in coda) ----
    kTremoloOn,       // 121
    kTremoloMode,     // 0 Classic (ampiezza), 1 Harmonic (due bande in opposizione), 2 Pan (auto-pan)
    kTremoloWave,     // 0 sine, 1 triangle, 2 soft square, 3 square, 4 slice, 5 ramp up, 6 ramp down
    kTremoloRateHz,   // 0,1…20 Hz
    kTremoloDepth,    // 0…1
    kTremoloSmooth,   // 0…1: morbidezza degli spigoli (forme con salti)
    kTremoloDuty,     // 0…1: larghezza dell'impulso / simmetria (0,5 = simmetrico)
    kTremoloStereo,   // 0…1: sfasamento fra sinistra e destra (1 = 180°)
    // ---- equalizzatore parametrico (modo 1 del blocco EQ) ----
    kEqMode,          // 92: 0 = 3 bande (Bass/Mid/Treble), 1 = parametrico
    kEqHpfHz,         // passa-alto 12 dB/ott., 20 Hz = escluso
    kEqLpfHz,         // passa-basso 12 dB/ott., 20 kHz = escluso
    kEqLsHz,          // shelf bassi
    kEqLsDb,
    kEqP1Hz,          // campana 1
    kEqP1Db,
    kEqP1Q,
    kEqP2Hz,          // campana 2
    kEqP2Db,
    kEqP2Q,
    kEqHsHz,          // shelf alti
    kEqHsDb,
    kEqLevelDb,       // 105: livello d'uscita
    // ---- pitch shifter / octaver (blocco Pitch) ----
    kPitchOn,         // 106
    kPitchMode,       // 0 Poly (5 voci, banco di filtri), 1 Octave (OC-3), 2 Classic (OC-2 monofonico), 3 Drive, 4 Shifter
    kPitchDry,        // livello del segnale diretto 0…1
    kPitchM1,         // −1 ottava 0…1
    kPitchM2,         // −2 ottave 0…1
    kPitchP1,         // +1 ottava 0…1 (solo Poly)
    kPitchP2,         // +2 ottave 0…1 (solo Poly)
    kPitchDetune,     // centesimi, −50…50: Poly sulle voci +1 e +2, Shifter sulla voce trasposta
    kPitchAttack,     // 0…1: entrata graduale delle voci trasposte
    kPitchFilter,     // 0…1: passa-basso sulle voci trasposte (1 = aperto)
    kPitchDrive,      // 0…1: saturazione (modo Drive)
    kPitchShift,      // semitoni −24…24 (modo Shifter)
    kPitchShiftMix,   // 118: livello della voce trasposta (modo Shifter)
    // ---- wah automatico (blocco Wah) ----
    kWahOn,           // 119
    kWahMode,         // 0 Envelope, 1 LFO, 2 Manual
    kWahType,         // 0 passa-banda, 1 passa-basso, 2 passa-alto
    kWahFreq,         // 0…1: posizione di partenza (nel modo Manual: posizione del pedale)
    kWahRange,        // 0…1: escursione
    kWahSens,         // 0…1: sensibilità all'inviluppo
    kWahQ,            // 0…1: risonanza (Q 1,5…12)
    kWahRateHz,       // frequenza del LFO
    kWahAttackMs,     // attacco dell'inviluppo (costante di tempo, ms)
    kWahDecayMs,      // tempo in cui il filtro torna alla partenza (ms)
    kWahDirection,    // 0 sale, 1 scende
    kWahMix,          // 130
    // ---- lunghezza delle IR (selettore Nat./8192/4096/2048/1024, vedi dsp::kIrLengthSamples) ----
    kAmp1IrLen,       // 170: 0 naturale, 1 = 8192, 2 = 4096, 3 = 2048, 4 = 1024 campioni (contati a 48 kHz)
    kAmp2IrLen,
    kIrFxLen,         // 172: IR libera (pedale IR)
    // ---- wah: voce (aggiunta in coda) ----
    kWahVoice,        // 173: 0 chitarra (280 Hz…3,2 kHz), 1 basso (un'ottava sotto, il passa-banda tiene la fondamentale)
    // ---- rotary / Leslie (blocco kBlkRotary, in fondo alla catena) ----
    kRotaryOn,        // 174
    kRotarySpeed,     // 0 Slow, 1 Brake (rotori fermi), 2 Fast: i rotori ci arrivano con la loro inerzia
    kRotaryDrive,     // 0…1: ingresso della valvola da -18 a +24 dB (livello compensato)
    kRotaryVolumeDb,  // livello d'uscita, dB
    kRotaryBalance,   // 178: 0 solo drum, 0,5 entrambi, 1 solo horn
    // ---- pitch, modo Poly: risonanza del filtro e percorso del pulito (aggiunti in coda) ----
    kPitchQ,          // 179: 0…1 → Q 0,71…5,7 del passa-basso
    kPitchDryFx,      // 180: il pulito passa da 0 niente · 1 Attack · 2 Filter · 3 Attack e Filter
    // ---- riverbero Shimmer: controlli del tipo 4 (aggiunti in coda) ----
    kReverbSwellMs,   // 181: 0 = attacco naturale; fino a 2000 ms: l'attacco delle note entra piano nel riverbero (pad)
    kReverbInterval,  // 0 ottava, 1 ottava + quinta, 2 due ottave, 3 ottava sopra e sotto
    kReverbMod,       // 183: 0…1: modulazione lenta e casuale della coda (chorus)
    // ---- rotary: mix (aggiunto in coda) ----
    kRotaryMix,       // 184: 0…1 segnale com'era ↔ Leslie (1 = tutto Leslie, come prima)
    // ---- pad: freeze alla Deep Freeze (blocco kBlkPad, DECISIONI 7z21; aggiunti in coda) ----
    kPadOn,           // 185: acceso = «engaged» del pedale (FREEZE lo accende; il congelato è stato, non parametro)
    kPadMode,         // 0 Latch, 1 Moment, 2 Auto
    kPadDryDb,        // −60…0 dB: il pulito a Pad acceso (−60 = niente)
    kPadEffectDb,     // −60…+6 dB: il congelato (0 = il livello della nota catturata; −60 = niente; predefinito −9, 7z21)
    kPadSpeed,        // 0…1: Strati (Latch), velocità (Moment), decadimento o attacco (Auto)
    kPadGliss,        // 190: 0 spento … 1 = 4 s
    kPadAutoAttack,   // 0 = in Auto la Velocità è il decadimento, 1 = è l'attacco (senza decadimento)
    kPadSens,         // 0…1: soglia d'attacco dell'Auto da −12 a −48 dBFS
    kPadMemory,       // 0 = ultimo istante … 1 = ultimi 2 s
    kPadCharacter,    // 0 fermo (fasi agganciate) … 1 diffuso
    kPadTone,         // 195: 0,5 piatto; sotto scurisce, sopra schiarisce
    // ---- split: mixer dei due lati (DECISIONI 7z31; aggiunti in coda) ----
    kSplitLevelL,     // 196: livello del lato sinistro, dB (−40 = silenzio)
    kSplitStereoL,    // 1 stereo, 0 mono (il lato diventa (L+R)/2)
    kSplitPanL,       // −1 tutto a sinistra … 0 centro … +1 tutto a destra (bilanciamento)
    kSplitLevelR,     // 199: lato destro
    kSplitStereoR,
    kSplitPanR,       // 201
    // ---- secondi esemplari degli effetti: kFxParamCount parametri, nell'ordine dei primi (kFxParamIds) ----
    kFx2Base,         // 202
    kFx2End = kFx2Base + kFxParamCount, // 356: dopo il blocco dei secondi esemplari
    // ---- aggiunti dopo lo split, in coda per non spostare gli id già salvati (DECISIONI 7z32): ognuno col suo secondo
    //      esemplare subito dopo (kFxExtra) ----
    kPadSolo = kFx2End, // 356: Solo pad (Latch e Moment, split acceso, Pad in un ramo): a Pad acceso il suonato non passa
    kPadSolo2,          // 357: lo stesso per il Pad 2
    kPadMute,           // 358: Mute on bypass (Latch e Moment, Pad sulla Board): a Pad spento il suonato non passa
    kPadMute2,          // 359: lo stesso per il Pad 2
    kNumParams          // 360
};

/// Blocchi della pedalboard (stessi indici in Kotlin: object Block). L'ordine è libero; quello
/// predefinito è la catena storica: Gate Comp Boost Drive NAM1 NAM2 EQ Chorus Phaser Delay Riverbero IR Pedale-NAM Tremolo Wah Pitch Rotary Pad
/// (ma l'ordine che l'app imposta all'avvio è Block.DEFAULT_ORDER di Kotlin, con Wah e Pitch davanti ai saturatori, il Pad dopo gli ampli e
/// il Rotary in fondo).
enum Block : int {
    kBlkGate = 0,
    kBlkComp,
    kBlkBoost,
    kBlkDrive,
    kBlkNam1,
    kBlkNam2,
    kBlkEq,
    kBlkChorus,
    kBlkPhaser,
    kBlkDelay,
    kBlkReverb,
    kBlkIr,           // 11: IR libera (aggiunta in coda: gli ordini salvati prima hanno 11 blocchi)
    kBlkPnam,         // 12: pedale NAM parametrico (aggiunto in coda: gli ordini salvati prima hanno 12 blocchi)
    kBlkTremolo,      // 13: tremolo (aggiunto in coda: gli ordini salvati prima hanno 11, 12 o 13 blocchi)
    kBlkWah,          // 14: wah automatico
    kBlkPitch,        // 15: pitch shifter / octaver
    kBlkRotary,       // 16: altoparlante rotante (Leslie); l'ordine si scambia come numero di permutazione: fino a 20 blocchi
    kBlkPad,          // 17: pad (freeze alla Deep Freeze)
    kNumBlocks        // 18
};

/// Split (DECISIONI 7z31): ogni effetto ha un secondo esemplare, un blocco da kBlk2Base in poi nell'ordine di kFxKinds.
/// I NAM restano due blocchi singoli. Esemplare 0 = il blocco di sempre, esemplare 1 = il secondo.
inline constexpr int kNumFxKinds = 16;
inline constexpr int kFxKinds[kNumFxKinds] = {kBlkGate, kBlkComp, kBlkBoost, kBlkDrive, kBlkEq, kBlkChorus, kBlkPhaser, kBlkDelay,
                                              kBlkReverb, kBlkIr, kBlkPnam, kBlkTremolo, kBlkWah, kBlkPitch, kBlkRotary, kBlkPad};
inline constexpr int kBlk2Base = kNumBlocks;                   // 18
inline constexpr int kNumBlocksAll = kBlk2Base + kNumFxKinds;  // 34
/// Tipo del blocco b (l'id del primo esemplare) e suo esemplare (0 o 1).
inline constexpr int blockKind(int b) noexcept { return b >= kBlk2Base && b < kNumBlocksAll ? kFxKinds[b - kBlk2Base] : b; }
inline constexpr int blockInst(int b) noexcept { return b >= kBlk2Base && b < kNumBlocksAll ? 1 : 0; }
/// Blocco del secondo esemplare di un effetto (-1 per i NAM).
inline constexpr int block2Of(int kind) noexcept {
    for (int i = 0; i < kNumFxKinds; ++i) if (kFxKinds[i] == kind) return kBlk2Base + i;
    return -1;
}
/// Segnaposti della fila (non sono blocchi): inizio dello split, inizio del lato destro, mixer.
inline constexpr int kMarkSplit = 40;
inline constexpr int kMarkRight = 41;
inline constexpr int kMarkMix = 42;

/// Valori di default dei parametri con nome (devono coincidere con quelli dell'interfaccia). I secondi esemplari prendono
/// quelli dei primi (kParamDefaults, più sotto).
inline constexpr std::array<float, kFx2Base> kNamedParamDefaults = {
    0.0f,                                   // input gain
    1.0f, -60.0f, 80.0f,                    // gate
    1.0f, 0.0f, 0.0f,                       // amp1
    1.0f, 0.0f, 0.0f,                       // amp2
    1.0f,                                   // normalizzazione
    0.0f, 0.0f, 0.0f, 800.0f, 0.0f,         // eq
    0.0f, 380.0f, 0.35f, 0.30f,             // delay on/time/fb/mix
    0.0f, 0.50f, 0.50f, 0.25f,              // reverb on/size/damp/mix
    -6.0f,                                  // master
    0.0f, 0.0f, 0.5f, 0.0f,                 // comp on/mode/sustain/level
    -24.0f, 4.0f, 10.0f, 150.0f, 6.0f, 0.0f, 1.0f, 60.0f, // comp avanzato
    0.0f, 0.0f, 6.0f,                       // boost
    0.0f, 0.0f, 0.5f, 0.5f, 0.0f, 1.0f,     // drive
    0.0f, 0.0f, 0.8f, 0.5f, 0.5f,           // chorus
    0.0f, 1.0f, 0.5f, 0.7f, 0.3f, 0.5f,     // phaser
    1.0f, 0.5f, 0.3f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, // delay model..bpm
    1.0f, 0.5f, 20.0f, 0.5f,                // reverb type/decay/predelay/shimmer
    0.5f, 0.5f,                             // blend delay / riverbero
    0.0f, 1.0f, 0.5f,                       // NAM: serie, blend serie, blend parallelo
    1.0f, 0.0f, 1.0f, 0.0f,                 // IR dei due modelli: acceso (conta solo se caricata), livello
    0.0f, 1.0f, 0.0f,                       // IR libera: spenta, mix 100 %, 0 dB
    0.0f, 400.0f,                           // delay: ducking spento, recupero 400 ms
    0.0f, 0.0f, 0.0f,                       // pedale NAM parametrico: spento, 0 dB, 0 dB
    0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f,   // controlli amp 1
    0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f,   // controlli amp 2
    0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f,   // controlli pedale
    0.0f, 0.0f, 0.0f, 4.5f, 0.6f, 0.3f, 0.5f, 0.0f, // tremolo: on, modo, onda, rate, depth, smooth, duty, stereo
    0.0f, 20.0f, 20000.0f, 100.0f, 0.0f, 400.0f, 0.0f, 1.0f, 2500.0f, 0.0f, 1.0f, 5000.0f, 0.0f, 0.0f, // EQ parametrico
    0.0f, 0.0f, 1.0f, 0.7f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 1.0f, 0.5f, 12.0f, 0.5f, // pitch: on, modo, dry, m1, m2, p1, p2, detune, attack, filter, drive, shift, shift mix
    0.0f, 0.0f, 0.0f, 0.3f, 0.7f, 0.5f, 0.5f, 1.0f, 5.0f, 250.0f, 0.0f, 1.0f, // wah: on, modo, tipo, freq, range, sens, q, rate, attack, decay, direzione, mix
    0.0f, 0.0f, 0.0f,                       // lunghezza delle IR: naturale (amp 1, amp 2, IR libera)
    0.0f,                                   // wah: voce chitarra
    0.0f, 0.0f, 0.2f, 0.0f, 0.5f,           // rotary: on, Slow, drive, volume, balance al centro
    0.0f, 0.0f,                             // pitch Poly: Q minimo, pulito diretto
    250.0f, 0.0f, 0.3f,                     // shimmer: swell, intervallo, modulazione
    1.0f,                                   // rotary: mix 100 %
    0.0f, 1.0f, 0.0f, -9.0f, 0.0f, 0.0f, 0.0f, 0.5f, 0.0f, 0.15f, 0.5f, // pad: spento, Moment, Dry 0 dB, Effetto −9 dB (7z21: alla
                                            // pressione con Dry 0 il congelato si somma in fase alla nota: picco ≤ +3 dB), Strati 0,
                                            // Gliss spento, decadimento, Sensibilità a metà, Memoria minima, Carattere 0,15, Tono piatto
    0.0f, 1.0f, -1.0f, 0.0f, 1.0f, 1.0f     // mixer dello split: sinistro 0 dB stereo tutto a sinistra, destro 0 dB stereo tutto a destra
};

/// true se il parametro id appartiene a un effetto (ha un secondo esemplare). Restano fuori ingresso, master, ampli NAM (acceso,
/// livelli, IR, controlli parametrici, collegamento) e il mixer dello split.
inline constexpr bool isFxParam(int id) noexcept {
    if (id < 0 || id >= kSplitLevelL) return false;
    if (id >= kPnamAmp1C0 && id <= kPnamAmp2C11) return false;
    switch (id) {
        case kInputGainDb: case kMasterDb: case kAmpNormalize: case kAmpRouting: case kAmpSerialBlend: case kAmpParallelBlend:
        case kAmp1On: case kAmp1InDb: case kAmp1OutDb: case kAmp2On: case kAmp2InDb: case kAmp2OutDb:
        case kAmp1IrOn: case kAmp1IrDb: case kAmp2IrOn: case kAmp2IrDb: case kAmp1IrLen: case kAmp2IrLen:
            return false;
        default:
            return true;
    }
}

/// I parametri di effetto del primo esemplare, in ordine crescente: il secondo esemplare di kFxParamIds[r] è kFx2Base + r.
inline constexpr std::array<int16_t, kFxParamCount> kFxParamIds = [] {
    std::array<int16_t, kFxParamCount> a{};
    int n = 0;
    for (int i = 0; i < kSplitLevelL; ++i)
        if (isFxParam(i) && n < kFxParamCount) a[n++] = static_cast<int16_t>(i);
    return a;
}();
inline constexpr int countFxParams() noexcept {
    int n = 0;
    for (int i = 0; i < kSplitLevelL; ++i) n += isFxParam(i) ? 1 : 0;
    return n;
}
static_assert(countFxParams() == kFxParamCount, "kFxParamCount non corrisponde ai parametri di effetto");

/// Per ogni parametro con nome: il suo secondo esemplare, o -1.
inline constexpr std::array<int16_t, kFx2Base> kFx2Of = [] {
    std::array<int16_t, kFx2Base> a{};
    for (auto& x : a) x = -1;
    for (int r = 0; r < kFxParamCount; ++r) a[static_cast<size_t>(kFxParamIds[static_cast<size_t>(r)])] = static_cast<int16_t>(kFx2Base + r);
    return a;
}();
/// Parametri di effetto aggiunti in coda dopo lo split (7z32): {primo esemplare, secondo esemplare}. Partono spenti (0).
inline constexpr int kFxExtra[][2] = {{kPadSolo, kPadSolo2}, {kPadMute, kPadMute2}};

/// Secondo esemplare di un parametro di effetto (-1 se il parametro non è di un effetto).
inline constexpr int fx2Param(int id) noexcept {
    if (id >= 0 && id < kFx2Base) return kFx2Of[static_cast<size_t>(id)];
    for (const auto& e : kFxExtra) if (e[0] == id) return e[1];
    return -1;
}
/// Il parametro id (del primo esemplare) per l'esemplare inst.
inline constexpr int fxParam(int id, int inst) noexcept { return inst == 0 ? id : fx2Param(id); }

/// Interruttori acceso/spento dei 16 effetti (per il secondo esemplare partono tutti spenti).
inline constexpr int kFxOnParams[] = {kGateOn, kCompOn, kBoostOn, kDriveOn, kEqOn, kChorusOn, kPhaserOn, kDelayOn, kReverbOn,
                                      kIrFxOn, kPnamFxOn, kTremoloOn, kWahOn, kPitchOn, kRotaryOn, kPadOn};
inline constexpr bool isFxOnParam(int id) noexcept {
    for (int x : kFxOnParams) if (x == id) return true;
    return false;
}

/// Valori di default di tutti i parametri: i secondi esemplari partono come i primi, ma spenti (il Gate del primo è acceso).
inline constexpr std::array<float, kNumParams> kParamDefaults = [] {
    std::array<float, kNumParams> a{};
    for (int i = 0; i < kFx2Base; ++i) a[static_cast<size_t>(i)] = kNamedParamDefaults[static_cast<size_t>(i)];
    for (int r = 0; r < kFxParamCount; ++r) {
        const int id = kFxParamIds[static_cast<size_t>(r)];
        a[static_cast<size_t>(kFx2Base + r)] = isFxOnParam(id) ? 0.0f : kNamedParamDefaults[static_cast<size_t>(id)];
    }
    return a;
}();
static_assert(kParamDefaults.size() == kNumParams);

/// Controlli grezzi di un modello parametrico: 12 per istanza (0 = amp 1, 1 = amp 2, 2 = pedale libero, 3 = pedale libero 2).
inline constexpr int kPnamMaxControls = 12;
inline constexpr int kPnamInstances = 4;
inline constexpr int kPnamFxInstance = 2;
inline constexpr int kPnamFx2Instance = 3;
inline constexpr int pnamCtlBase(int instance) noexcept {
    return instance == kPnamFx2Instance ? fx2Param(kPnamFxC0) : kPnamAmp1C0 + instance * kPnamMaxControls;
}
static_assert(kPnamFxC11 == pnamCtlBase(kPnamFxInstance) + kPnamMaxControls - 1, "controlli parametrici contigui");
static_assert(fx2Param(kPnamFxC11) == pnamCtlBase(kPnamFx2Instance) + kPnamMaxControls - 1, "controlli del pedale 2 contigui");

/// Parametro del selettore di lunghezza dell'IR di indice irSlot (0, 1 = dopo i modelli; 2 = IR libera; 3 = IR libera 2).
inline constexpr int irLenParam(int irSlot) noexcept {
    return irSlot == 0 ? kAmp1IrLen : (irSlot == 1 ? kAmp2IrLen : (irSlot == 2 ? kIrFxLen : fx2Param(kIrFxLen)));
}

/// Parametri lock-free: scritti dal thread UI (JNI), letti una volta per blocco dal thread audio.
class ParamStore {
public:
    ParamStore() { for (int i = 0; i < kNumParams; ++i) values[i].store(kParamDefaults[i], std::memory_order_relaxed); }
    void set(int id, float v) noexcept { if (id >= 0 && id < kNumParams) values[id].store(v, std::memory_order_relaxed); }
    float get(int id) const noexcept { return values[id].load(std::memory_order_relaxed); }
    void snapshot(std::array<float, kNumParams>& out) const noexcept {
        for (int i = 0; i < kNumParams; ++i) out[i] = values[i].load(std::memory_order_relaxed);
    }
private:
    std::array<std::atomic<float>, kNumParams> values;
};

} // namespace engine

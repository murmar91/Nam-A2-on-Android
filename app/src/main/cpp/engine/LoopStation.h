// LoopStation.h — loop station a pedale (DECISIONI §7z43): un looper in memoria dentro il motore.
//
// Registra la chitarra elaborata (stereo, uscita della catena) e suona il loop in uscita, sopra la chitarra dal vivo: si
// possono cambiare preset e scene mentre il loop gira. Non passa dalla sessione di Studio (niente disco) e lo si può
// salvare come sessione ([save]).
//
//  * Primo giro: REC/PLAY registra, la pressione successiva chiude il giro e lo suona. Senza metronomo la lunghezza è il
//    tempo fra le due pressioni (misurato sugli istanti degli eventi: il ritardo del thread principale non conta). Col
//    metronomo il giro parte sul battere (dopo una battuta di conteggio, se richiesta) e finisce alla battuta più vicina
//    alla pressione: poco dopo una battuta si torna a quella (il loop suona dal punto giusto), altrimenti si finisce a
//    fine battuta. La registrazione è spostata della latenza andata e ritorno: la chitarra si allinea al clic che si sente.
//  * Poi una pressione apre un layer: Overdub (si somma, giro dopo giro, finché si ripreme), Un giro (overdub di un solo
//    giro) o Sostituisci (il loop tace e il giro nuovo prende il posto del vecchio dove si è suonato). Il layer è scritto
//    indietro della latenza andata e ritorno: si allinea a ciò che si sentiva suonando.
//  * Annulla e ripristina l'ultimo layer (un livello, come i looper a pedale): l'ultimo layer resta separato finché non ne
//    arriva un altro, poi si somma al loop poco alla volta nel thread audio. REC/PLAY tenuto (kCmdUndoHold) scarta il layer
//    aperto da quella stessa pressione e cancella l'ultimo, come sui looper che agiscono alla pressione; una seconda tenuta
//    non fa niente (il ripristino resta al pulsante della pagina, kCmdUndo).
//  * Stop (dissolvenza di 10 ms, si riparte dall'inizio), cancella, chiudi la registrazione e continua a suonare.
//  * Giunzioni senza click: il giro di base sfuma verso ciò che precedeva il suo inizio, i layer entrano e escono con 5 ms
//    di dissolvenza (l'uscita scrive ancora 5 ms che si sommano all'inizio sfumato: giunzione continua).
//
// Memoria: blocchi da 16384 frame (stereo float) allocati da un thread di servizio, mai nel thread audio: il giro di base
// cresce mentre si registra (fino a [kMaxFrames]); i due buffer dei layer hanno la lunghezza del loop.
//
// Thread: command/set*/getState/save/release dal thread di controllo; process solo dal thread audio (niente lock,
// allocazioni, I/O).
#pragma once

#include <atomic>
#include <condition_variable>
#include <cstdint>
#include <mutex>
#include <string>
#include <thread>
#include <vector>

#include "BeatList.h"

namespace engine {

enum LoopStationStateIndex : int {
    kLsState = 0,     // LoopStation::State
    kLsLength,        // frame del loop (0 = primo giro non ancora chiuso)
    kLsPosition,      // testina (frame); nel primo giro i frame registrati
    kLsRate,          // frequenza del loop
    kLsLayers,        // layer sopra il giro di base che si sentono
    kLsUndo,          // 0 niente, 1 si può annullare l'ultimo layer, 2 si può ripristinare
    kLsRecording,     // layer in registrazione: 0 nessuno, 1 overdub, 2 un giro, 3 sostituisci
    kLsCountIn,       // battiti di conteggio che mancano (0 = nessun conteggio)
    kLsClosing,       // frame alla fine del primo giro (chiusura a fine battuta), 0 = non in attesa
    kLsBars,          // battute del loop sul metronomo (0 = loop libero)
    kLsBpm,           // tempo del loop sul metronomo (0 = libero)
    kLsMeter,         // battiti per battuta
    kLsBeat,          // battito nella battuta (0 = battere), -1 = nessuno
    kLsMemoryMb,      // memoria allocata (MB)
    kLsFlags,         // bit: 1 lunghezza massima raggiunta, 2 memoria esaurita, 4 cancellato (frequenza cambiata), 8 overdub in attesa
    kLsInPeak,        // picco della chitarra registrata dall'ultima lettura
    kLsOutPeak,       // picco del loop in uscita dall'ultima lettura
    kLsMaxFrames,     // lunghezza massima del primo giro (frame)
    kLsLayerFrames,   // frame del layer in registrazione (progresso di Un giro e Sostituisci)
    kLsClicking,      // 1 = il clic della loop station suona (il metronomo dell'app tace)
    kNumLoopStationState
};

class LoopStation {
public:
    enum State : int { kEmpty = 0, kCountIn = 1, kRec = 2, kPlay = 3, kStopped = 4 };
    enum Mode : int { kModeOverdub = 0, kModeOnePass = 1, kModeReplace = 2 };
    enum Cmd : int {
        kCmdRecPlay = 1,   // REC/PLAY: registra / chiude il giro / apre o chiude un layer / dal fermo suona
        kCmdStop = 2,      // ferma (chiude prima il giro o il layer in corso)
        kCmdClear = 3,     // cancella tutto
        kCmdUndo = 4,      // a schermo: scarta il layer in corso, altrimenti annulla o ripristina l'ultimo
        kCmdUndoHold = 5,  // REC/PLAY tenuto: scarta il layer in corso, poi cancella l'ultimo (già cancellato: niente)
        kCmdFinish = 6,    // chiude giro o layer in corso e continua a suonare (uscita «lascia suonare»)
        kCmdStopDiscard = 7, // 1 switch, doppio tocco (§7z47): scarta l'overdub aperto dal primo tocco, poi ferma
    };
    enum Flag : int { kFlagMaxLength = 1, kFlagNoMemory = 2, kFlagRateCleared = 4, kFlagOverdubWaiting = 8 };

    static constexpr int kShift = 14;
    static constexpr int kBlock = 1 << kShift;              // frame per blocco
    static constexpr int64_t kMaxFrames = 180LL * 48000;    // 3 minuti a 48 kHz
    static constexpr int kMaxBlocks = static_cast<int>((kMaxFrames + kBlock - 1) / kBlock) + 1;
    static constexpr int kRing = 32768;                     // storia dell'ingresso (frame): ritardi degli eventi e dissolvenze
    static constexpr int kMaxQueue = 32;

    LoopStation();
    ~LoopStation();
    LoopStation(const LoopStation&) = delete;
    LoopStation& operator=(const LoopStation&) = delete;

    // ---- thread di controllo ----
    /// Frequenza del motore (audio fermo). Un loop registrato a un'altra frequenza si cancella (kFlagRateCleared).
    void prepare(double sampleRate);
    /// Pagina aperta: la storia dell'ingresso gira e il primo giro può partire subito.
    void setOpen(bool open);
    /// Impostazioni salvate della pagina; latencyFrames = andata e ritorno (allinea layer e giro sul metronomo).
    void setSettings(int mode, bool metronome, double bpm, int meter, bool countIn, bool clickOnLoop, int64_t latencyFrames) noexcept;
    /// Volume del loop in uscita (0..2).
    void setLevel(float level) noexcept { mLevel.store(level < 0 ? 0.0f : (level > 2.0f ? 2.0f : level), std::memory_order_relaxed); }
    /// Un comando; eventNs = istante dell'evento (orologio monotono, ns; 0 = adesso).
    void command(int cmd, int64_t eventNs) noexcept;
    void getState(double* out, int n) noexcept;
    /// Il loop come si sente in un WAV float stereo. Solo fermo o in riproduzione senza layer aperti. "" se ok.
    std::string save(const std::string& path, bool audioRunning);
    /// Libera la memoria (pagina chiusa e loop vuoto); [audioRunning] = il thread audio può essere dentro process.
    void release(bool audioRunning);
    double rate() const noexcept { return mRate; }

    // ---- thread audio ----
    /// in = chitarra elaborata; out = loop (sovrascritto); clicks = clic del metronomo della loop station nel blocco.
    /// Ritorna true se out contiene qualcosa da sommare.
    bool process(const float* inL, const float* inR, float* outL, float* outR, int n, int64_t nowNs, Clicks& clicks) noexcept;
    /// Il clic della loop station suona in questo blocco (thread audio, dopo process).
    bool clicking() const noexcept { return mClicking; }
    /// Sta registrando (conteggio, giro di base o layer): un buco nel suono resterebbe nel loop (thread audio).
    bool capturing() const noexcept { return mState == kCountIn || mState == kRec || mCur.active() || mPendingLayer; }

private:
    struct Buf {
        std::vector<float*> blocks;          // kMaxBlocks puntatori fissi: nessuna riallocazione mentre l'audio legge
        std::atomic<int> count{0};           // blocchi allocati (pubblicati dal thread di servizio)
        float* at(int64_t f) const noexcept { return blocks[static_cast<size_t>(f >> kShift)] + 2 * (f & (kBlock - 1)); }
    };
    struct Layer {
        int buf = -1;            // 1 o 2; -1 = nessuno
        bool replace = false;
        bool oneShot = false;    // finisce da solo dopo un giro (Un giro, Sostituisci)
        int64_t start = 0;       // prima posizione scritta
        int64_t written = 0;     // scritture fatte (oltre la lunghezza del loop = più giri, solo overdub)
        int64_t tail = -1;       // >= 0: dissolvenza d'uscita in corso, scritture che mancano
        bool undone = false;
        bool active() const noexcept { return buf >= 0; }
    };
    struct Command { int cmd; int64_t eventNs; };

    // thread audio
    void runCommand(const Command& c, int64_t nowNs, int n) noexcept;
    void recPlay(int64_t late, int n) noexcept;
    void stop(bool toStop, int64_t late, int n) noexcept;
    void startFirstPass(int64_t late, int n) noexcept;
    void closeFirstPass(bool toStop, int64_t late, int n) noexcept;
    void beginPlay(int64_t pos) noexcept;
    void startLayer() noexcept;
    void endLayer() noexcept;
    void commitLayer() noexcept;
    void finishMerge() noexcept;
    void mergeSome(int64_t budget) noexcept;
    void undoToggle() noexcept;
    void clearAll() noexcept;
    void renderSegment(const float* inL, const float* inR, float* outL, float* outR, int off, int m, Clicks& clicks) noexcept;
    void writeBase(const float* inL, const float* inR, int off, int m) noexcept;
    void writeLayer(const float* inL, const float* inR, int off, int m) noexcept;
    void bakeBaseSeam() noexcept;
    void notePre(int64_t ringIndex) noexcept;
    void addClicksGrid(double t0, int m, int off, Clicks& clicks) const noexcept;
    void addClicksLoop(int64_t p0, int m, int off, Clicks& clicks) const noexcept;
    int framesToEvent(int m) const noexcept;
    void handleEvents() noexcept;
    void publish() noexcept;
    float layerAlpha(const Layer& L, int64_t k) const noexcept;
    int64_t arcOf(const Layer& L) const noexcept;
    /// Somma il layer alla posizione p (dove k >= fromK) con il peso g (dissolvenza di annulla e ripristina).
    void mixLayer(const Layer& L, int64_t p, int64_t fromK, float g, float& l, float& r) const noexcept;
    /// Il loop alla posizione p: giro di base, layer che si sta sommando (dove non lo è ancora), ultimo layer con peso lastGain.
    void sampleAt(int64_t p, const Layer& merge, int64_t merged, const Layer& last, float lastGain, float& l, float& r) const noexcept;
    bool layersReady() const noexcept;

    // servizio
    void workerLoop();
    /// Con mWorkerMutex: porta il buffer ad almeno [want] blocchi.
    void growLocked(Buf& b, int want);
    void freeAll();

    Buf mBuf[3];                                  // 0 = giro di base e layer già sommati, 1 e 2 = layer
    std::vector<float> mRing;                     // storia dell'ingresso (stereo intercalato), kRing frame
    int64_t mRingTotal = 0;                       // frame scritti nella storia
    std::vector<float> mPre;                      // ciò che precede l'inizio del giro di base (dissolvenza della giunzione)
    int mPreN = 0;

    // impostazioni (qualsiasi thread)
    std::atomic<int> mMode{kModeOverdub};
    std::atomic<bool> mMetroOn{false}, mCountIn{true}, mClickOnLoop{true}, mOpen{false};
    std::atomic<double> mBpm{100.0};
    std::atomic<int> mMeter{4};
    std::atomic<int64_t> mLatency{0};
    std::atomic<float> mLevel{1.0f};

    // coda dei comandi (un produttore, protetto da mQueueMutex; consumatore = thread audio)
    std::mutex mQueueMutex;
    Command mQueue[kMaxQueue];
    std::atomic<uint32_t> mQHead{0}, mQTail{0};

    double mRate = 48000.0;
    std::atomic<double> mRateNow{48000.0};        // la stessa, per il thread di servizio
    int mFade = 240;      // 5 ms: ingresso e uscita dei layer
    int mXfade = 480;     // 10 ms: giunzione del giro di base, stop, silenzio di Sostituisci
    int mStartFade = 144; // 3 ms: partenza della riproduzione

    // stato del thread audio
    int64_t mBlockRing = 0;      // indice nella storia del primo frame del blocco
    int64_t mBaseLimit = 0;      // frame del giro di base allocati (letti a inizio blocco)
    int mLayerBlocks = 0;        // blocchi pronti in tutti e due i buffer dei layer
    bool mClickOn = true;
    State mState = kEmpty;
    int64_t mLen = 0, mPos = 0;
    int64_t mRec = 0;            // prossima posizione del giro di base (negativa = prima dell'inizio, si scarta)
    bool mBaseDone = false;
    int64_t mCloseLen = 0;       // chiusura a fine battuta: lunghezza (tempo d'uscita dall'inizio), 0 = no
    bool mCloseToStop = false;
    bool mGrid = false;          // loop sul metronomo
    double mPeriod = 0.0, mOrigin = 0.0, mGridT = 0.0;
    int mGridMeter = 4;
    double mGridBpm = 0.0;
    Layer mCur, mLast, mMerge;
    int64_t mMerged = 0;
    int mMergedCount = 0;        // layer già sommati (o che si stanno sommando) al giro di base
    bool mPendingLayer = false;  // overdub chiesto prima che i buffer dei layer fossero pronti
    float mGain = 0.0f;          // dissolvenze di partenza, stop e Sostituisci
    float mLastGain = 1.0f;      // peso dell'ultimo layer: annulla e ripristina sfumano in 10 ms
    float mLevelNow = 1.0f;
    bool mFadingOut = false;     // stop: la testina va avanti finché la dissolvenza non arriva a zero
    bool mClearing = false;      // cancella: dopo la dissolvenza si azzera tutto
    bool mClicking = false;
    int mFlags = 0;
    float mInPeak = 0.0f, mOutPeak = 0.0f;

    // pubblicati
    std::atomic<int> mPubState{kEmpty};
    std::atomic<int64_t> mPubLen{0}, mPubPos{0}, mPubRec{0}, mPubClosing{0}, mPubLayerFrames{0};
    std::atomic<int> mPubLayers{0}, mPubUndo{0}, mPubRecording{0}, mPubCountIn{0}, mPubBars{0}, mPubMeter{4}, mPubBeat{-1};
    std::atomic<double> mPubBpm{0.0};
    std::atomic<int> mPubFlags{0};
    std::atomic<float> mPubIn{0.0f}, mPubOut{0.0f};
    std::atomic<bool> mPubClicking{false};
    std::atomic<int> mFlagsFromControl{0};       // bit dal thread di controllo (frequenza cambiata)

    // sincronizzazione con il controllo (salvataggio, rilascio della memoria)
    std::atomic<bool> mInProcess{false};
    std::atomic<bool> mFreeze{false}, mFrozenSeen{false};
    // fotografia per il salvataggio (scritta dal thread audio prima di mFrozenSeen, letta dopo)
    bool mSnapOk = false;
    int64_t mSnapLen = 0, mSnapMerged = 0;
    Layer mSnapLast, mSnapMerge;

    // thread di servizio (memoria)
    std::thread mWorker;
    std::mutex mWorkerMutex;     // allocazione e rilascio dei blocchi
    std::condition_variable mWake;
    bool mStopWorker = false;
    std::atomic<int64_t> mNeedBase{0};   // frame del giro di base da avere allocati
    std::atomic<int64_t> mNeedLayer{0};  // frame per ciascun buffer dei layer
    std::atomic<int64_t> mAllocBytes{0};
};

} // namespace engine

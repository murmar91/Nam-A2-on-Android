// Recorder.h — registrazione dal motore audio: fino a tre tracce prese nello stesso istante della callback.
//   DI   = chitarra diretta (mono, ingresso grezzo prima della catena)
//   Wet  = chitarra elaborata (stereo, uscita della catena NAM + effetti)
//   Base = la base del player (stereo, dopo velocità/tonalità e volume)
// Il thread audio copia i campioni in code senza lock; un thread di scrittura li salva in WAV float a 32 bit
// e aggiorna l'intestazione ogni secondo (una chiusura improvvisa lascia un file leggibile).
//
// Con waitSession la registrazione parte solo quando la sessione (SessionPlayer) avanza davvero: così il primo
// campione registrato corrisponde esattamente alla posizione della sessione salvata in startFrame.
//
// Un giro del loop (startLoop, DECISIONI §7z38): si aspetta il segno della sorgente (la sessione o il Player arrivati su A),
// si scrivono anche gli ultimi kPreFrames frame che lo precedono (servono alla dissolvenza del loop), poi il giro e altri
// tailFrames di chitarra (arriva in ritardo di uscita + ingresso), e la registrazione si ferma da sola (kRsPassDone).
// Con il Player il giro finisce al ritorno successivo ad A: lì anche la base si ferma, e push() dice al motore il frame
// esatto in cui la sessione deve prendere il posto del Player.
// Overdub continuo (continuous): la registrazione non si ferma; ogni ritorno ad A apre un giro nuovo (come il sequencer di
// una groove box), di cui si pubblicano l'inizio nel file, l'orologio della sessione e i picchi. Dopo il passaggio dal Player
// i giri seguono il loop della sessione. Ogni giro diventa uno strato (un tratto dello stesso file) che suona dal giro dopo.
#pragma once

#include <atomic>
#include <condition_variable>
#include <cstdint>
#include <mutex>
#include <string>
#include <thread>

#include "SpscRing.h"
#include "WavFile.h"

namespace rec {

enum RecorderStateIndex : int {
    kRsArmed = 0,     // 1 = registrazione richiesta
    kRsStarted,       // 1 = il primo campione è stato scritto (con waitSession può tardare)
    kRsFrames,        // frame registrati
    kRsStartFrame,    // posizione della sessione del primo frame
    kRsDiPeak,        // picchi dall'ultima lettura (meter)
    kRsWetPeak,
    kRsBasePeak,
    kRsOverflow,      // frame persi perché il disco non teneva il passo (la registrazione è da rifare)
    kRsWriteError,    // 1 = scrittura su disco non riuscita (disco pieno?)
    kRsStartMicros,   // orologio monotono (µs) al primo blocco registrato: serve ad allineare il video
    kRsLoopSource,    // 0 = registrazione normale, 1 = un giro del loop della sessione, 2 = un giro del loop del Player
    kRsPassDone,      // 1 = il giro è registrato per intero: la take si può chiudere
    kRsPreFrames,     // frame registrati prima di A (all'inizio dei file)
    kRsPassFrames,    // lunghezza del giro (con il Player: misurata fra due ritorni ad A)
    kRsStartClock,    // orologio della sessione quando la testina era su A (giro della sessione)
    kRsHandoff,       // 1 = il loop del Player è passato alla sessione
    kRsBaseFrames,    // frame della base registrati
    kNumRecorderState
};

enum class LoopSource : int { None = 0, Session = 1, Player = 2 };

class Recorder {
public:
    Recorder() = default;
    ~Recorder();

    // ---- thread di controllo ----
    /// Percorsi vuoti = traccia non registrata. "" se ok.
    std::string start(const std::string& diPath, const std::string& wetPath, const std::string& basePath, int sampleRate,
                      bool waitSession, bool audioRunning);
    /// Un giro del loop. Sessione: passFrames = B - A, nessuna base. Player: la lunghezza si misura (passFrames ignorato).
    std::string startLoop(const std::string& diPath, const std::string& wetPath, const std::string& basePath, int sampleRate,
                          LoopSource source, int64_t passFrames, int64_t tailFrames, bool continuous = false);
    /// Giri iniziati finora (overdub continuo; anche 1 per il giro singolo): inizio nel file (frame), orologio della sessione
    /// su A (con il Player, il primo giro ha l'orologio della sessione quando partirà), picchi DI e chitarra. Ritorna il numero.
    int passes(int64_t* bounds, int64_t* clocks, float* peaks, int max) const noexcept;
    static constexpr int kMaxPasses = 256;
    struct Result {
        int64_t frames = 0;
        int64_t startFrame = 0;
        int64_t overflow = 0;
        bool writeError = false;
        float basePeak = 0.0f; // picco massimo della base (0 = la base non ha suonato)
        int64_t baseFrames = 0;
        int64_t preFrames = 0;
        int64_t passFrames = 0;
        int64_t startClock = 0;
        bool passDone = false;
    };
    Result stop(bool audioRunning);
    bool armed() const noexcept { return mArmed.load(std::memory_order_relaxed); }
    /// Il primo campione è stato scritto (thread audio).
    bool started() const noexcept { return mStarted.load(std::memory_order_relaxed); }
    void getState(double* out, int n) noexcept;
    /// Fissato a start/startLoop, prima di armare: si legge anche dal thread audio.
    LoopSource loopSource() const noexcept { return mSource; }

    // ---- thread audio ----
    /// Posizione della sessione, orologio, se la sessione è avanzata, e il frame del blocco in cui la sorgente del loop
    /// è su A (-1 nessuno).
    struct PushInfo {
        int64_t sessionPos = 0;
        int64_t clock = 0;
        bool sessionAdvancing = false;
        int mark = -1;
    };
    /// Ritorna il frame del blocco in cui il giro del Player è finito (-1 altrimenti).
    int push(const float* di, const float* wetL, const float* wetR, const float* baseL, const float* baseR, int n,
             const PushInfo& info) noexcept;
    void push(const float* di, const float* wetL, const float* wetR, const float* baseL, const float* baseR, int n,
              int64_t sessionPos, bool sessionAdvancing) noexcept {
        PushInfo p;
        p.sessionPos = sessionPos;
        p.sessionAdvancing = sessionAdvancing;
        push(di, wetL, wetR, baseL, baseR, n, p);
    }
    /// Thread audio, dopo il segno: frame prima di A all'inizio dei file e lunghezza del giro.
    int64_t preFrames() const noexcept { return mPre; }
    int64_t passFrames() const noexcept { return mPassLen; }
    /// Thread audio: il primo giro del Player è finito e la sessione ha preso il suo posto (i segni vengono dalla sessione).
    bool handedOff() const noexcept { return mHanded; }
    static constexpr int kPreFrames = 1024; // ~21 ms prima di A (la dissolvenza del loop ne usa 10)

private:
    Result stopLocked();
    void writerLoop();
    void drain(bool all);
    std::string open(const std::string& diPath, const std::string& wetPath, const std::string& basePath, int sampleRate);
    int pushLoop(const float* di, const float* wetL, const float* wetR, const float* baseL, const float* baseR, int n,
                 const PushInfo& info) noexcept;
    void feedPre(const float* di, const float* wetL, const float* wetR, const float* baseL, const float* baseR, int from, int count) noexcept;
    bool writeRange(const float* di, const float* wetL, const float* wetR, const float* baseL, const float* baseR, int from, int count,
                    bool withBase) noexcept;
    void flushPre() noexcept;
    void newPass(int64_t clock) noexcept;
    void notePeaks(const float* di, const float* wetL, const float* wetR, int from, int count) noexcept;

    struct Stem {
        bool on = false;
        int channels = 1;
        SpscRing ring;
        WavWriter file;
        std::atomic<float> peak{0.0f};
    };
    Stem mDi, mWet, mBase;

    std::atomic<bool> mArmed{false};
    std::atomic<bool> mInPush{false};
    std::atomic<bool> mStarted{false};
    std::atomic<int64_t> mFrames{0}, mStartFrame{0}, mOverflow{0}, mStartMicros{0};
    std::atomic<bool> mWriteError{false};
    std::atomic<float> mBaseMax{0.0f};
    bool mWaitSession = false;

    // giro del loop (fissati prima di armare; poi solo il thread audio, pubblicati negli atomici)
    enum class Phase { Wait, Pass, Tail, Done };
    LoopSource mSource = LoopSource::None;
    Phase mPhase = Phase::Wait;
    int64_t mPassLen = 0, mTail = 0, mTailLeft = 0, mPre = 0, mAfterMark = 0;
    std::vector<float> mPreDi, mPreWL, mPreWR, mPreBL, mPreBR;
    int mPreW = 0, mPreN = 0;
    bool mFlushOften = false;
    std::atomic<int64_t> mPubPassLen{0}, mPubPre{0}, mStartClock{0}, mBaseFrames{0};
    std::atomic<bool> mPassDone{false}, mHandoff{false};
    bool mContinuous = false, mHanded = false;
    int mPasses = 0;
    std::atomic<int> mPubPasses{0};
    std::atomic<int64_t> mBounds[kMaxPasses], mClocks[kMaxPasses];
    std::atomic<float> mPeakDi[kMaxPasses], mPeakWet[kMaxPasses];

    std::mutex mControl;  // start/stop da thread diversi (UI, servizio alla chiusura dalle recenti)
    std::thread mWriter;
    std::mutex mMutex;
    std::condition_variable mWake;
    bool mStopWriter = false;
    std::vector<float> mScratch;
};

} // namespace rec

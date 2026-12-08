// Recorder.h — registrazione dal motore audio: fino a tre tracce prese nello stesso istante della callback.
//   DI   = chitarra diretta (mono, ingresso grezzo prima della catena)
//   Wet  = chitarra elaborata (stereo, uscita della catena NAM + effetti)
//   Base = la base del player (stereo, dopo velocità/tonalità e volume)
// Il thread audio copia i campioni in code senza lock; un thread di scrittura li salva in WAV float a 32 bit
// e aggiorna l'intestazione ogni secondo (una chiusura improvvisa lascia un file leggibile).
//
// Con waitSession la registrazione parte solo quando la sessione (SessionPlayer) avanza davvero: così il primo
// campione registrato corrisponde esattamente alla posizione della sessione salvata in startFrame.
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
    kNumRecorderState
};

class Recorder {
public:
    Recorder() = default;
    ~Recorder();

    // ---- thread di controllo ----
    /// Percorsi vuoti = traccia non registrata. "" se ok.
    std::string start(const std::string& diPath, const std::string& wetPath, const std::string& basePath, int sampleRate,
                      bool waitSession, bool audioRunning);
    struct Result {
        int64_t frames = 0;
        int64_t startFrame = 0;
        int64_t overflow = 0;
        bool writeError = false;
        float basePeak = 0.0f; // picco massimo della base (0 = la base non ha suonato)
    };
    Result stop(bool audioRunning);
    bool armed() const noexcept { return mArmed.load(std::memory_order_relaxed); }
    void getState(double* out, int n) noexcept;

    // ---- thread audio ----
    void push(const float* di, const float* wetL, const float* wetR, const float* baseL, const float* baseR, int n,
              int64_t sessionPos, bool sessionAdvancing) noexcept;

private:
    Result stopLocked();
    void writerLoop();
    void drain(bool all);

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

    std::mutex mControl;  // start/stop da thread diversi (UI, servizio alla chiusura dalle recenti)
    std::thread mWriter;
    std::mutex mMutex;
    std::condition_variable mWake;
    bool mStopWriter = false;
    std::vector<float> mScratch;
};

} // namespace rec

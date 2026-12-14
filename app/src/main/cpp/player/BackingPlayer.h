// BackingPlayer.h — lettore di basi per il play-along, mixato nell'uscita del motore (dopo la catena chitarra).
//
// * Brano in RAM (TrackBuffer) riempito dal thread di decodifica anche durante la riproduzione.
// * Velocità/frequenza neutre: interpolatore sinc per la conversione di frequenza (costo minimo).
// * Pitch o velocità diversi: Signalsmith Stretch (MIT), alimentato in anticipo; ritardo nascosto
//   da un breve silenzio dopo ogni salto.
// * Salti, pausa e cambi di modalità con dissolvenza di ~6 ms: niente click.
// * Loop A-B preciso al campione con crossfade di 10 ms sul punto di giunzione.
//
// Thread: comandi (play, seek, loop, pitch, velocità, volume) via atomics da qualsiasi thread;
// install/append/finish dal thread di controllo; process() solo dal thread audio (no lock, no malloc).
#pragma once

#include "../engine/BeatList.h"
#include <atomic>
#include <cstdint>
#include <memory>
#include <mutex>
#include <vector>

#include "TrackBuffer.h"

namespace signalsmith { namespace stretch { template <typename Sample, class RandomEngine> struct SignalsmithStretch; } }

namespace player {

enum PlayerStateIndex : int {
    kPsPosition = 0,   // secondi (posizione udibile)
    kPsDuration,       // secondi (decodificati finora, o totale se completo)
    kPsPlaying,        // 1 = in riproduzione
    kPsComplete,       // 1 = decodifica terminata
    kPsSourceRate,     // Hz del file
    kPsStretchActive,  // 1 = pitch/velocità attivi
    kPsAtEnd,          // 1 = arrivato alla fine
    kPsBuffering,      // 1 = la riproduzione aspetta la decodifica
    kPsLoaded,         // 1 = c'è un brano
    kPsLoopCount,      // giri del loop A-B completati (cresce a ogni ritorno da B ad A; per l'allenamento progressivo)
    kNumPlayerState
};

class BackingPlayer {
public:
    BackingPlayer();
    ~BackingPlayer();

    // ---- thread di controllo (il chiamante garantisce che il thread audio sia fermo durante prepare) ----
    void prepare(double sampleRate, int maxBlock);
    /// Sostituisce il brano. [audioRunning] indica se la callback è attiva (scambio lock-free) o no (diretto).
    void install(std::unique_ptr<TrackBuffer> track, bool audioRunning);
    bool append(const int16_t* stereo, int64_t frames);   // sul brano installato per ultimo
    void finish();

    // ---- qualsiasi thread ----
    void setPlaying(bool play) noexcept { mPlayCmd.store(play, std::memory_order_relaxed); }
    void seekSeconds(double s) noexcept;
    void setLoop(double aSec, double bSec, bool enabled) noexcept;
    void setPitchSemitones(float semis) noexcept { mSemitones.store(semis, std::memory_order_relaxed); }
    void setSpeed(float speed) noexcept { mSpeed.store(speed, std::memory_order_relaxed); }
    void setVolumeDb(float db) noexcept;
    void getState(double* out, int n) const noexcept;
    float takePeak() noexcept { return mPeak.exchange(0.0f, std::memory_order_relaxed); }
    /// Thread audio, dopo process(): frame dell'ultimo blocco in cui si SENTE A (ritorno da B, arrivo da prima o partenza
    /// da A; -1 nessuno). Tiene conto del ritardo dello stretcher: serve a registrare un giro esatto del loop (§7z38).
    int markAt() const noexcept { return mMarkAt; }
    /// Battiti del brano per il metronomo (§7z39) e, dopo process(), quelli che si sono sentiti nel blocco.
    engine::BeatList& beats() noexcept { return mBeats; }
    const engine::Clicks& clicks() const noexcept { return mClicks; }
    /// Thread audio, dopo process(): il brano suonava e ha dei battiti (il metronomo li segue).
    bool following() const noexcept { return mFollowing; }

    // ---- thread audio ----
    /// Somma il brano a L/R (già usciti dalla catena) e applica la protezione dal clip sulla somma.
    /// baseL/baseR (facoltativi): ricevono la sola base, esattamente come viene sommata (per la registrazione).
    void process(float* L, float* R, int n, float* baseL = nullptr, float* baseR = nullptr) noexcept;

    static constexpr float kMinSpeed = 0.5f, kMaxSpeed = 1.5f, kMaxSemitones = 12.0f;

private:
    using Stretch = signalsmith::stretch::SignalsmithStretch<float, void>;
    enum class Phase { Idle, Mute, FadeIn, Playing, FadeOut };

    void renderBlock(float* outL, float* outR, int n) noexcept;
    void renderPlain(float* outL, float* outR, int n) noexcept;
    void renderStretch(float* outL, float* outR, int n) noexcept;
    void jumpTo(int64_t target) noexcept;           // eseguito a guadagno 0
    int64_t audiblePosition() const noexcept;
    inline void readLogical(int64_t q, float& l, float& r) const noexcept;
    void readRange(int64_t start, int count, float* l, float* r) const noexcept;
    bool wantStretch() const noexcept;
    void updateStretchParams(bool force) noexcept;
    void collectRetired();

    static constexpr int kSubBlock = 256;

    // configurazione (thread di controllo)
    mutable std::mutex mMutex;
    double mRate = 48000.0;
    int mMaxBlock = 512;
    TrackBuffer* mLoading = nullptr;                   // brano su cui scrive la decodifica

    // scambio del brano
    std::atomic<TrackBuffer*> mPending{nullptr};
    std::atomic<TrackBuffer*> mRetired{nullptr};
    TrackBuffer* mActive = nullptr;                    // proprietà del thread audio

    // comandi
    std::atomic<bool> mPlayCmd{false};
    std::atomic<int64_t> mSeekCmd{-1};
    std::atomic<int64_t> mLoopA{0}, mLoopB{0};
    std::atomic<bool> mLoopOn{false};
    std::atomic<uint32_t> mLoopVersion{0};
    std::atomic<float> mSemitones{0.0f}, mSpeed{1.0f}, mVolume{1.0f};

    // stato del thread audio
    Phase mPhase = Phase::Idle;
    bool mStretchMode = false;
    float mGain = 0.0f, mFadeStep = 1.0f / 288.0f;
    int64_t mMuteLeft = 0;
    int64_t mPendingJump = -1;
    int64_t mJumpTarget = 0;
    double mPos = 0.0;                 // posizione logica (modo semplice), in frame del file
    int64_t mReadPos = 0;              // posizione di lettura dello stretcher, in frame del file
    double mInAcc = 0.0;               // accumulatore frazionario dei frame d'ingresso
    double mRatio = 1.0;               // frame del file per frame d'uscita
    float mAppliedSemis = 1e9f, mAppliedSpeed = -1.0f;
    double mAppliedSrcRate = 0.0;
    int64_t mA = 0, mB = 0, mXfade = 0;
    bool mLoop = false;
    uint32_t mSeenLoopVersion = 0;
    float mVolCurrent = 1.0f;
    bool mAtEndFlag = false;

    std::unique_ptr<Stretch> mStretch;
    std::vector<float> mSrcL, mSrcR, mOutL, mOutR, mInL, mInR;

    // stato pubblicato per l'UI
    std::atomic<int64_t> mPubPos{0};
    std::atomic<bool> mPubPlaying{false}, mPubStretch{false}, mPubAtEnd{false}, mPubBuffering{false};
    std::atomic<int64_t> mPubLoops{0};
    int64_t mLoops = 0;                // giri del loop (thread audio)
    // posizione che si sente (frame del file, non ripiegata finché non passa B): dopo un salto è il punto d'arrivo al primo
    // campione udibile (lo stretcher è progettato così), poi avanza della velocità a ogni campione
    double mAudPos = 0.0;
    engine::BeatList mBeats;
    engine::Clicks mClicks;
    bool mFollowing = false;
    bool mAudAboveA = false;           // ha già passato A dopo l'ultimo salto
    int mMarkAt = -1;
    std::atomic<float> mPeak{0.0f};
};

} // namespace player

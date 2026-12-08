// SessionPlayer.h — riproduzione delle tracce di una sessione di registrazione (mini-DAW).
//
// Le tracce sono WAV su disco: un thread di lettura le carica a pezzi (chunk di 8192 frame) davanti alla testina,
// il thread audio li mixa senza mai toccare il disco. Ogni pezzo è indicizzato in tempo di sessione, quindi gli
// scostamenti di ogni traccia (inizio della take, compensazione della latenza) sono applicati in lettura.
// Se un pezzo non è pronto la testina si ferma (silenzio, "buffering") invece di andare fuori sincrono: il
// registratore usa proprio "la sessione avanza" per allineare le nuove take.
//
// Una traccia DI può essere "ri-amplificata": invece di finire nel mix va all'ingresso della catena al posto
// della chitarra dal vivo, così ampli ed effetti si possono cambiare dopo aver suonato.
//
// Thread: setLayout/clear dal thread di controllo; comandi (play, seek, volume, mute) da qualsiasi thread;
// process() solo dal thread audio (niente lock, niente allocazioni, niente I/O).
#pragma once

#include <atomic>
#include <condition_variable>
#include <cstdint>
#include <memory>
#include <mutex>
#include <string>
#include <thread>
#include <vector>

#include "WavFile.h"

namespace rec {

struct TrackSpec {
    std::string path;
    int64_t start = 0;    // posizione nella sessione del primo frame del file
    int64_t latency = 0;  // frame di ritardo da togliere (la take è stata suonata su ciò che si sentiva)
    float gain = 1.0f;
    bool mute = false;
    bool reamp = false;   // DI da mandare alla catena invece che al mix
};

enum SessionStateIndex : int {
    kSsPosition = 0,  // frame della sessione (testina)
    kSsLength,        // frame (fine della traccia più lunga)
    kSsPlaying,       // 1 = in riproduzione (anche se in attesa dei dati)
    kSsBuffering,     // 1 = in attesa del disco
    kSsUnderruns,     // pezzi arrivati in ritardo (diagnosi)
    kSsTracks,        // tracce nel layout
    kSsRateMismatch,  // 1 = la sessione ha una frequenza diversa da quella del motore: non suona
    kNumSessionState
};

class SessionPlayer {
public:
    static constexpr int kChunk = 8192;
    static constexpr int kSlots = 14;      // pezzi per traccia (~2,4 s a 48 kHz)
    static constexpr int kMaxTracks = 12;
    static constexpr int kSubBlock = 512;

    SessionPlayer();
    ~SessionPlayer();

    // ---- thread di controllo ----
    /// Sostituisce le tracce (testina invariata). "" se ok.
    std::string setLayout(const std::vector<TrackSpec>& tracks, int sampleRate, bool audioRunning);
    void clear(bool audioRunning);
    void setEngineRate(double sr) noexcept { mEngineRate.store(sr, std::memory_order_relaxed); }

    // ---- qualsiasi thread ----
    void setPlaying(bool play) noexcept;
    void seek(int64_t frame) noexcept;
    /// Durante una registrazione la testina può andare oltre la fine delle tracce.
    void setExtend(bool on) noexcept { mExtend.store(on, std::memory_order_relaxed); }
    void setTrackGain(int i, float g) noexcept;
    void setTrackMute(int i, bool m) noexcept;
    /// Traccia DI da ri-amplificare (-1 = nessuna).
    void setReamp(int i) noexcept { mReamp.store(i, std::memory_order_relaxed); }
    void getState(double* out, int n) const noexcept;

    // ---- thread audio ----
    /// L/R ricevono il mix delle tracce (sovrascritti). Se c'è una traccia da ri-amplificare e la sessione suona,
    /// di riceve la sua DI e hasDi = true. blockStart = posizione della sessione del primo frame del blocco.
    /// Ritorna true se la sessione è avanzata in questo blocco.
    bool process(float* L, float* R, float* di, bool& hasDi, int64_t& blockStart, int n) noexcept;

private:
    struct Slot {
        std::atomic<int64_t> chunk{-1};
        std::unique_ptr<std::atomic<float>[]> data;
    };
    struct Track {
        TrackSpec spec;
        int channels = 1;
        int64_t fileFrames = 0;
        WavReader reader;                 // solo thread di lettura
        std::atomic<float> gain{1.0f};
        std::atomic<bool> mute{false};
        Slot slots[kSlots];
        std::vector<float> scratch;       // thread audio: un sotto-blocco
        std::vector<float> readBuf;       // thread di lettura: un pezzo
    };
    struct Layout {
        std::vector<std::unique_ptr<Track>> tracks;
        int64_t length = 0;
        int rate = 48000;
    };

    void readerLoop();
    bool fillOnce(Layout& L, int64_t head);
    Layout* acquire() noexcept;
    void replace(Layout* next, bool audioRunning);
    /// Copia frame [pos, pos+n) della traccia in t.scratch; false se un pezzo manca.
    bool fetch(Track& t, int64_t pos, int n) noexcept;
    bool ready(Layout& L, int64_t pos, int n) noexcept;

    std::atomic<Layout*> mLayout{nullptr};
    std::atomic<Layout*> mHold{nullptr};     // layout in uso dal thread audio (puntatore di guardia)
    std::mutex mReaderMutex;                 // protegge il layout mentre il thread di lettura lo usa
    std::thread mReader;
    std::condition_variable mWake;
    bool mStopReader = false;

    std::atomic<double> mEngineRate{48000.0};
    std::atomic<bool> mPlayCmd{false}, mExtend{false};
    std::atomic<int64_t> mSeekCmd{-1};
    std::atomic<int> mReamp{-1};

    // stato del thread audio
    int64_t mPos = 0;
    float mGain = 0.0f;
    int64_t mPendingSeek = -1;
    bool mAdvancing = false;

    // pubblicato
    std::atomic<int64_t> mPubPos{0}, mPubLength{0};
    std::atomic<bool> mPubPlaying{false}, mPubBuffering{false}, mPubMismatch{false};
    std::atomic<int64_t> mUnderruns{0};
    std::atomic<int> mPubTracks{0};
};

} // namespace rec

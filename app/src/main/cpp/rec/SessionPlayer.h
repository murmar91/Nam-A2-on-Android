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
// Loop A-B (DECISIONI §7z38): arrivata a B la testina torna ad A senza fermarsi, con 10 ms di dissolvenza incrociata
// verso ciò che precede A (come il Player); il lettore carica in anticipo anche l'inizio del loop. Un orologio conta i
// frame suonati (non torna indietro con il loop): la take registrata su un giro entra nel layout mentre la si scrive
// ("growing", senza fermare le altre tracce) e suona dal giro dopo ("activeFrom"). Un nuovo layout riusa le tracce che
// non cambiano, con i pezzi già caricati: niente pause cambiando le tracce a sessione in corso.
//
// Thread: setLayout/clear dal thread di controllo; comandi (play, seek, volume, mute, loop) da qualsiasi thread;
// process() e startLoopFrom() solo dal thread audio (niente lock, niente allocazioni, niente I/O).
#pragma once

#include <atomic>
#include <condition_variable>
#include <cstdint>
#include <limits>
#include <memory>
#include <mutex>
#include <string>
#include <thread>
#include <vector>

#include "WavFile.h"
#include "../engine/BeatList.h"

namespace rec {

struct TrackSpec {
    std::string path;
    int64_t start = 0;    // posizione nella sessione del primo frame del file
    int64_t latency = 0;  // frame di ritardo da togliere (la take è stata suonata su ciò che si sentiva)
    float gain = 1.0f;
    bool mute = false;
    bool reamp = false;   // DI da mandare alla catena invece che al mix
    /// File ancora in scrittura: la lunghezza si rilegge dal file, si caricano solo pezzi già scritti per intero e la
    /// traccia non ferma mai la testina.
    bool growing = false;
    /// Lunghezza finale del file, se già nota (0 = non nota): raggiunta questa, anche l'ultimo pezzo si può caricare.
    int64_t expectFrames = 0;
    /// La traccia suona solo da questo istante dell'orologio della sessione (frame suonati); minimo = sempre.
    int64_t activeFrom = std::numeric_limits<int64_t>::min();
    /// Solo questo tratto del file (frame [fileFrom, fileTo)): gli strati dell'overdub continuo sono tratti dello stesso file.
    int64_t fileFrom = 0;
    int64_t fileTo = std::numeric_limits<int64_t>::max();
};

enum SessionStateIndex : int {
    kSsPosition = 0,  // frame della sessione (testina)
    kSsLength,        // frame (fine della traccia più lunga)
    kSsPlaying,       // 1 = in riproduzione (anche se in attesa dei dati)
    kSsBuffering,     // 1 = in attesa del disco
    kSsUnderruns,     // pezzi arrivati in ritardo (diagnosi)
    kSsTracks,        // tracce nel layout
    kSsRateMismatch,  // 1 = la sessione ha una frequenza diversa da quella del motore: non suona
    kSsLoops,         // giri del loop completati (cresce a ogni ritorno da B ad A)
    kSsClock,         // orologio: frame suonati da quando esiste il lettore (il loop non lo fa tornare indietro)
    kNumSessionState
};

class SessionPlayer {
public:
    static constexpr int kChunk = 8192;
    static constexpr int kSlots = 14;      // pezzi per traccia (~2,4 s a 48 kHz)
    static constexpr int kMaxTracks = 24;   // base e strati dell'overdub continuo
    static constexpr int kSubBlock = 512;
    static constexpr int kMaxRuns = 16;
    /// Loop più corto di così: non si gira (85 ms a 48 kHz; il loop più corto dell'interfaccia è molto più lungo).
    static constexpr int64_t kMinLoop = 4096;
    static constexpr double kXfadeSeconds = 0.010;

    /// Cosa è successo in un blocco (per il registratore).
    struct BlockInfo {
        int64_t start = 0;  // posizione della sessione del primo frame del blocco
        int64_t clock = 0;  // orologio al primo frame del blocco
        int markAt = -1;    // frame del blocco in cui la testina è su A (inizio di un giro: salto da B, arrivo da prima, partenza da A)
        bool advanced = false;
        bool following = false;  // la sessione è avanzata e ha battiti: il metronomo segue [clicks]
        engine::Clicks clicks;   // battiti raggiunti nel blocco (metronomo, §7z39)
    };

    SessionPlayer();
    ~SessionPlayer();

    // ---- thread di controllo ----
    /// Sostituisce le tracce (testina invariata). Le tracce con lo stesso file, inizio e latenza di quelle in uso restano
    /// quelle (con i pezzi caricati); le nuove, a sessione in corso, non fermano la testina finché non sono pronte. "" se ok.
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
    /// Loop A-B in frame di sessione; b - a < kMinLoop = spento. Con la testina già oltre B si arriva alla fine.
    void setLoop(int64_t a, int64_t b, bool on) noexcept;
    void getState(double* out, int n) const noexcept;
    /// Battiti della sessione per il metronomo (§7z39; secondi di sessione).
    engine::BeatList& beats() noexcept { return mBeats; }

    // ---- thread audio ----
    /// Dal blocco seguente: loop su [a, b) acceso e riproduzione da pos (passaggio dal Player alla sessione, §7z38).
    void startLoopFrom(int64_t pos, int64_t a, int64_t b) noexcept;
    /// L/R ricevono il mix delle tracce (sovrascritti). Se c'è una traccia da ri-amplificare e la sessione suona,
    /// di riceve la sua DI e hasDi = true. Ritorna true se la sessione è avanzata in questo blocco.
    bool process(float* L, float* R, float* di, bool& hasDi, BlockInfo& info, int n) noexcept;
    /// Come sopra; blockStart = posizione della sessione del primo frame del blocco.
    bool process(float* L, float* R, float* di, bool& hasDi, int64_t& blockStart, int n) noexcept {
        BlockInfo info;
        const bool adv = process(L, R, di, hasDi, info, n);
        blockStart = info.start;
        return adv;
    }

private:
    struct Slot {
        std::atomic<int64_t> chunk{-1};
        std::unique_ptr<std::atomic<float>[]> data;
    };
    struct Track {
        TrackSpec spec;                   // percorso, inizio e latenza non cambiano; il resto è negli atomici
        int channels = 1;
        std::atomic<int64_t> fileFrames{0};
        WavReader reader;                 // solo thread di lettura
        std::atomic<float> gain{1.0f};
        std::atomic<bool> mute{false};
        std::atomic<bool> growing{false};
        std::atomic<bool> grew{false};    // è stata un file in scrittura: la lunghezza si rilegge dal file
        std::atomic<bool> optional{false};// un pezzo mancante non ferma la testina (traccia nuova a sessione in corso, o che cresce)
        std::atomic<int64_t> expect{0};
        std::atomic<int64_t> activeFrom{std::numeric_limits<int64_t>::min()};
        std::atomic<int64_t> fileFrom{0}, fileTo{std::numeric_limits<int64_t>::max()}; // si possono cambiare dal vivo
        Slot slots[kSlots];
        std::vector<float> scratch;       // thread audio: un sotto-blocco
        std::vector<float> scratch2;      // thread audio: ciò che precede A, nella dissolvenza del loop
        std::vector<float> readBuf;       // thread di lettura: un pezzo
    };
    struct Layout {
        std::vector<std::shared_ptr<Track>> tracks;
        int64_t length = 0;
        int rate = 48000;
    };
    /// Un tratto continuo del blocco: frame [off, off+m) dell'uscita = posizioni [pos, pos+m); xf = nella dissolvenza prima di B.
    struct Run {
        int off = 0;
        int64_t pos = 0;
        int m = 0;
        bool xf = false;
    };

    void readerLoop();
    bool fillOnce(Layout& L, int64_t head);
    int neededChunks(int64_t head, int rate, int64_t* out, int max) const noexcept;
    bool loadable(Track& t, int64_t c);
    Layout* acquire() noexcept;
    void replace(Layout* next, bool audioRunning);
    /// Copia frame [pos, pos+n) della traccia in dst; false se un pezzo manca. Con lenient i pezzi mancanti diventano
    /// silenzio (tracce che non fermano la testina: si perde solo quel tratto) e si ritorna true se qualcosa c'era.
    bool fetch(Track& t, int64_t pos, int n, float* dst, bool lenient = false) noexcept;
    bool hasChunk(const Track& t, int64_t c) const noexcept;
    bool crossfades(const Track& t) const noexcept;
    /// Azzera in x (m frame dalla posizione pos) ciò che è fuori dal tratto del file della traccia.
    static void clip(const Track& t, int64_t pos, int m, float* x) noexcept;
    bool ready(Layout& L, const Run* runs, int nr, int64_t clock) noexcept;
    int planRuns(int64_t pos, int n, Run* runs, int& markAt, int& wraps, int64_t& endPos) const noexcept;
    void applyLoop(int rate) noexcept;
    static int64_t xfadeFrames(int64_t a, int64_t b, int rate) noexcept;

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
    std::atomic<int64_t> mLoopA{0}, mLoopB{0};
    std::atomic<bool> mLoopOn{false};
    std::atomic<uint32_t> mLoopVersion{0};

    // stato del thread audio
    int64_t mPos = 0;
    float mGain = 0.0f;
    int64_t mPendingSeek = -1;
    bool mAdvancing = false;
    int64_t mA = 0, mB = 0, mX = 0;          // loop in uso e dissolvenza (frame)
    bool mLoop = false;
    uint32_t mSeenLoop = 0;
    int64_t mClock = 0, mLoops = 0;

    engine::BeatList mBeats;

    // pubblicato
    std::atomic<int64_t> mPubPos{0}, mPubLength{0}, mPubClock{0}, mPubLoops{0};
    std::atomic<bool> mPubPlaying{false}, mPubBuffering{false}, mPubMismatch{false};
    std::atomic<int64_t> mUnderruns{0};
    std::atomic<int> mPubTracks{0};
};

} // namespace rec

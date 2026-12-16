#pragma once
// Scatola nera: ogni sessione audio lascia un file con quello che serve a capire un difetto il giorno dopo.
//
// Il registro del motore vive in memoria, e dopo le prove l'app si chiude: della sera del 15/12 (latenza cresciuta con la Zoom H4)
// i conti del driver USB non c'erano più. Qui un thread a bassa priorità scrive mentre si suona: gli eventi del driver
// (usbaudio/Trace.h), il registro del motore con le note dell'app, i blocchi accesi e spenti, una riga di numeri al minuto.
// L'app chiusa di colpo perde al più un paio di secondi. Non si accende e non si spegne: nasce e finisce con il motore.
//
// Ogni riga comincia con i millisecondi dall'avvio e una lettera: quelle di Trace.h, più
//   m  i numeri del minuto      d  una riga del registro del motore      b  blocco acceso (1) o spento (0)      e  note dell'app
#include <atomic>
#include <condition_variable>
#include <cstdint>
#include <cstdio>
#include <functional>
#include <mutex>
#include <string>
#include <thread>

namespace engine {

class BlackBox {
public:
    /// Chiamata ogni secondo dal thread della scatola (e un'ultima volta alla fine): aggiunge le sue righe, a capo compreso.
    using Sample = std::function<void(std::string& out, double nowMs, bool last)>;

    static constexpr size_t kMaxFile = 250 * 1024;   // oltre: solo i numeri e gli eventi che contano
    static constexpr int kMaxFiles = 40;             // sessioni tenute...
    static constexpr int64_t kMaxBytes = 1500 * 1024; // ...e spazio in tutto

    ~BlackBox() { end(); }
    /// Cartella dei file ("" = spenta). La crea se non c'è.
    void setDir(const std::string& dir);
    /// Comincia una sessione: startNs = istante dell'avvio (CLOCK_MONOTONIC) a cui si riferiscono i millisecondi.
    void begin(int64_t startNs, const std::string& title, Sample sample);
    /// Ultima lettura e chiusura del file. Chi la chiama deve aver già scritto le sue ultime righe di registro.
    void end();
    bool active() const noexcept { return mActive.load(std::memory_order_relaxed); }
    /// Una riga con questa lettera e l'istante di adesso. Da qualsiasi thread tranne quello audio; niente se non c'è una sessione.
    void note(char kind, const std::string& text);

private:
    void loop();
    void write(const std::string& text);
    void prune() const;
    double nowMs() const noexcept;

    std::string mDir;            // sotto mMutex, come il resto
    std::mutex mMutex;
    std::condition_variable mCv;
    std::string mPending;        // righe non ancora scritte
    std::thread mThread;
    std::atomic<bool> mActive{false};
    bool mStop = false;
    std::atomic<int64_t> mStartNs{0};
    Sample mSample;              // del thread della scatola fra begin() ed end()
    FILE* mFile = nullptr;       // idem
    size_t mWritten = 0;         // idem
};

} // namespace engine

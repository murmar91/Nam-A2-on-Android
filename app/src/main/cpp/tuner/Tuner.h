// Tuner.h — accordatore cromatico (una nota alla volta).
//
// Threading:
//  * thread audio: push() copia l'ingresso grezzo della chitarra in un ring buffer lock-free (solo store atomici);
//  * thread di analisi (interno, attivo solo quando l'accordatore è aperto): legge il ring, decima a ~24 kHz e
//    analizza ogni ~40 ms; non tocca mai il thread audio;
//  * thread UI: configurazione e lettura risultati (mutex condivisi solo con il thread di analisi).
//
// Cromatico: YIN (de Cheveigné & Kawahara 2002) con interpolazione parabolica sul minimo della funzione differenza,
//            poi frequenza della fondamentale misurata nello spettro attorno alla stima YIN; mediana su 3 analisi e
//            media esponenziale in scala logaritmica.
#pragma once

#include <atomic>
#include <condition_variable>
#include <cstdint>
#include <memory>
#include <mutex>
#include <thread>
#include <vector>

namespace tuner {

/// Campi di getState() (stessi indici in Kotlin: object TunerField).
enum TunerField : int {
    kTfMonoActive = 0,  // 1 = nota rilevata in questa analisi
    kTfMonoFreq,        // Hz (filtrata); 0 = mai rilevata
    kTfMonoConfidence,  // 0..1
    kTfMonoAge,         // secondi dall'ultima rilevazione (per tenere la lettura sullo schermo)
    kTfLevelDb,         // livello RMS dell'ingresso grezzo, dBFS
    kTfCount            // campi della lettura; dopo di loro la diagnosi (kTfDiagBase)
};

/// Diagnosi (dopo i campi della lettura): kTfDiagBase + campo.
enum TunerDiagField : int {
    kTdAnalyses = 0,  // analisi eseguite da quando l'accordatore è aperto
    kTdBufferSec,     // secondi di audio valido disponibili
    kTdSampleRate,    // frequenza dell'ingresso, Hz
    kTdAnalysisMs,    // durata dell'ultima analisi
    kTdRecord,        // registrazione per la diagnosi: -1 nessuna, 0..1 in corso, 1 pronta
    kTdCount
};

constexpr int kTfDiagBase = kTfCount;
constexpr int kNumTunerFields = kTfDiagBase + kTdCount;

class Tuner {
public:
    Tuner();
    ~Tuner();

    // ---- thread audio ----
    void push(const float* x, int n) noexcept;

    // ---- thread di controllo / UI ----
    void setSampleRate(double sr) noexcept { mSampleRate.store(sr, std::memory_order_relaxed); }
    void setEnabled(bool on);                          // avvia/ferma il thread di analisi
    bool enabled() const noexcept { return mEnabled.load(std::memory_order_relaxed); }
    void getState(float* out, int n);

    /// Solo per i test: abilita la cattura senza avviare il thread di analisi.
    void enableCaptureForTests() noexcept {
        mValidFrom.store(mWritePos.load(), std::memory_order_relaxed);
        mEnabled.store(true, std::memory_order_relaxed);
    }

    /// Una passata di analisi sul contenuto attuale del ring (usata dal thread interno e dai test).
    void analyzeOnce(double elapsedSeconds);

    // ---- registrazione per la diagnosi (thread UI): l'ingresso grezzo, esattamente come lo vede l'accordatore ----
    void startRecording(double seconds);
    /// Copia la registrazione completata in out (e la frequenza in rate); false se non è pronta.
    bool takeRecording(std::vector<float>& out, double& rate);

private:
    void worker();
    void ensureDecimator(double sr);
    int fetchDecimated(int outCount); // ultimi outCount campioni decimati in mDec; ritorna quanti validi
    void analyzeMono(double dt);
    double refineFundamental(const float* buf, int available, double fs, double yinFreq) const;
    void captureRecording();
    void clearResults(); // risultati «nessuna lettura» (all'apertura)

    // Ring buffer (potenza di 2): 2^18 campioni = 2,7 s a 96 kHz (5,5 s a 48 kHz). L'analisi ne usa al massimo ~0,3 s;
    // il resto è margine per la registrazione di diagnosi se il thread di analisi resta indietro.
    static constexpr uint32_t kRingSize = 1u << 18;
    std::unique_ptr<std::atomic<float>[]> mRing;
    std::atomic<uint64_t> mWritePos{0};
    std::atomic<uint64_t> mValidFrom{0}; // campioni precedenti all'apertura dell'accordatore = silenzio
    std::atomic<bool> mEnabled{false};
    std::atomic<double> mSampleRate{48000.0};

    // Configurazione (UI -> analisi)
    std::mutex mConfigMutex;
    bool mReset = true;

    // Risultati (analisi -> UI)
    std::mutex mResultMutex;
    float mResult[kNumTunerFields] = {};

    // Thread di analisi
    std::thread mThread;
    std::mutex mWakeMutex;
    std::condition_variable mWake;
    bool mStop = false;

    // Stato del solo thread di analisi
    double mDecRate = 0.0, mDecFor = 0.0;
    int mDecFactor = 1;
    std::vector<float> mFir, mRaw, mDec;
    std::vector<float> mYinD, mYinN;   // funzione differenza e sua versione normalizzata
    float mMonoHist[3] = {};
    int mMonoHistN = 0;
    float mMonoLogF = 0.0f;
    double mMonoAge = 999.0;
    float mMonoConf = 0.0f;
    bool mMonoActive = false;
    float mLevelDb = -120.0f;

    // Diagnosi (solo thread di analisi, pubblicata con i risultati)
    double mAnalyses = 0.0, mBufferSec = 0.0, mAnalysisMs = 0.0;

    // Registrazione (UI <-> thread di analisi)
    std::mutex mRecMutex;
    std::vector<float> mRec;
    size_t mRecFill = 0;
    uint64_t mRecRead = 0;
    bool mRecActive = false;
    double mRecRate = 0.0;
    float mRecProgress = -1.0f;
};

} // namespace tuner

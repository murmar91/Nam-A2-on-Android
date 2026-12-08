// NamSlot.h — uno "slot" per un modello NAM (A2 slimmable o A1 legacy).
//
// Concorrenza (il punto critico di un player real-time):
//  * il caricamento (parse JSON, costruzione rete, Reset/prewarm) avviene sul thread di controllo;
//  * il thread audio riceve il nuovo modello tramite un puntatore atomico "pending" e lo adotta
//    all'inizio del blocco successivo, senza lock né allocazioni;
//  * il vecchio modello viene distrutto dal thread di controllo SOLO dopo che il thread audio ha
//    confermato lo scambio (pending tornato a nullptr) => nessun use-after-free, nessun free in RT.
#pragma once

#include <atomic>
#include <memory>
#include <string>

#include "NAM/dsp.h"
#include "NAM/slimmable.h"
#include "PnamVoice.h"

namespace engine {

struct ModelInfo {
    std::string name;
    std::string architecture;
    double modelSampleRate = -1.0;
    bool slimmable = false;
    bool hasLoudness = false;
    float loudnessDb = 0.0f;
    bool lite = false;       // parametrico: rete Lite in uso
    bool parametric = false; // .pnam / .nam parametrico (PnamVoice): manopole e interruttori del modello
};

/// Oggetto immutabile visto dal thread audio.
struct LoadedModel {
    std::unique_ptr<nam::DSP> dsp;       // modello NAM normale (A1/A2)...
    std::unique_ptr<PnamVoice> pnam;     // ...oppure parametrico: esattamente uno dei due
    nam::SlimmableModel* slim = nullptr; // non-owning, stesso oggetto di dsp
    bool playable() const { return dsp != nullptr || pnam != nullptr; }
    float normGain = 1.0f;               // normalizzazione loudness verso -18 dB (come il plugin NAM)
    ModelInfo info;
};

class NamSlot {
public:
    NamSlot();
    ~NamSlot();

    // ---------------- thread di controllo (serializzato dal mutex dell'AudioEngine) ----------------

    /// Costruisce il modello da JSON (.nam normale o parametrico, riconosciuto dal contenuto). Non tocca il thread audio.
    /// slimSize < 0.5 = Lite (anche per i parametrici che la contengono).
    static std::unique_ptr<LoadedModel> build(const std::string& json, double sampleRate, int maxBlock,
                                              double slimSize, std::string& error);

    /// Pubblica il modello. Se audioRunning=false lo installa direttamente.
    /// Ritorna false se il thread audio non ha preso in carico il modello entro il timeout.
    bool install(std::unique_ptr<LoadedModel> model, bool audioRunning);

    /// Rimuove il modello dallo slot.
    bool clear(bool audioRunning);

    /// A2: 0.0 = Lite, 1.0 = Full. Thread-safe rispetto al thread audio (garantito da NAM Core).
    void setSlimSize(double size);
    double slimSize() const { return mSlimSize; }

    /// Reset a nuova frequenza/dimensione blocco (SOLO a stream fermo).
    void prepare(double sampleRate, int maxBlock);

    bool hasModel() const { return mOwned != nullptr; }
    const LoadedModel* model() const { return mOwned.get(); }
    ModelInfo info() const;

    // ---------------- thread audio ----------------

    /// Da chiamare a inizio blocco: adotta un eventuale modello in attesa. Lock-free, O(1).
    inline const LoadedModel* acquire() noexcept {
        if (mPending.load(std::memory_order_acquire) != nullptr) {
            LoadedModel* p = mPending.exchange(nullptr, std::memory_order_acq_rel);
            if (p != nullptr) mActive.store(p == kClearTag() ? nullptr : p, std::memory_order_relaxed);
        }
        return mActive.load(std::memory_order_relaxed);
    }

private:
    static LoadedModel* kClearTag() noexcept;
    bool publish(LoadedModel* p, bool audioRunning);

    std::unique_ptr<LoadedModel> mOwned;            // posseduto dal thread di controllo
    std::atomic<LoadedModel*> mPending{nullptr};    // control -> audio
    std::atomic<LoadedModel*> mActive{nullptr};     // usato dal thread audio
    double mSlimSize = 0.0;                         // default: A2-Lite (bassa latenza/CPU)
};

} // namespace engine

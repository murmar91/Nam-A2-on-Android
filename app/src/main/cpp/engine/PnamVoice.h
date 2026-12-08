// PnamVoice.h — un modello NAM parametrico (.pnam o .nam parametrico) pronto per il thread audio.
//
// Usato in due posti: dentro uno slot amp (LoadedModel::pnam, al posto di nam::DSP) e come pedale libero della pedalboard
// (blocco kBlkPnam, consegnato con Handoff). Il runtime è nella libreria condivisa pnamrt (pnam/PnamApi.h).
//
// Manopole e interruttori arrivano dal thread UI come valori grezzi nel ParamStore (unità del modello: 0–10, indice di posizione…).
//  * manopole: il thread audio le raggiunge a rampa (kKnobRampSec a fondo scala), così non ci sono scalini;
//  * interruttori: un cambio di posizione cambia il suono di colpo, quindi si fa un piccolo "duck" (esce a zero nel blocco,
//    il blocco dopo applica la posizione nuova ed entra);
//  * valori fuori intervallo o non finiti vengono portati nel range del modello prima di passare al runtime.
// Il livello d'uscita è Raw: normalizzazione e guadagni li gestisce l'app (come per i NAM normali).
#pragma once

#include <array>
#include <memory>
#include <string>
#include <vector>

#include "../pnam/PnamApi.h"

namespace engine {

class PnamVoice {
public:
    static constexpr int kMaxControls = 12;          // manopole + interruttori per modello (quelli oltre non si usano)
    static constexpr float kKnobRampSec = 0.020f;    // a fondo scala

    struct Spec {
        std::string name;
        float minimum = 0.0f, maximum = 1.0f, defaultValue = 0.0f;
        int positions = 0;                           // 0 = manopola, >0 = interruttore
        std::vector<std::string> positionNames;
        bool isSwitch() const { return positions > 0; }
    };

    /// Thread di controllo. nullptr + error se il file non è un parametrico valido.
    static std::unique_ptr<PnamVoice> create(const std::string& json, bool lite, int maxBlock, std::string& error);
    static bool sniff(const std::string& json) { return pnam_sniff(json.data(), json.size()) != 0; }
    ~PnamVoice();
    PnamVoice(const PnamVoice&) = delete;
    PnamVoice& operator=(const PnamVoice&) = delete;

    // ---- thread di controllo ----
    const std::vector<Spec>& specs() const { return mSpecs; }
    int controlCount() const { return static_cast<int>(mSpecs.size()); }
    bool hasLite() const { return mHasLite; }
    bool isLite() const { return mLite; }
    double modelRate() const { return mModelRate; }
    const std::string& name() const { return mName; }
    const std::string& gearType() const { return mGear; }
    bool hasLoudness() const { return mHasLoudness; }
    float loudnessDb() const { return mLoudnessDb; }
    const std::string& metadataJson() const { return mMetadata; }
    /// Reset della storia e riscaldamento: SOLO a stream fermo (o prima di consegnare il modello).
    void prepare(double sampleRate);

    // ---- thread audio ----
    /// in/out diversi (mono). targets: valori grezzi dei controlli nell'ordine dello Spec (almeno controlCount()).
    void process(const float* in, float* out, int n, const float* targets) noexcept;
    /// Valore corrente (dopo la rampa) del controllo i: per i test.
    float currentControl(int i) const noexcept { return mCur[static_cast<size_t>(i)]; }

private:
    PnamVoice() = default;
    bool apply(const std::array<float, kMaxControls>& v) noexcept;

    PnamModel* mModel = nullptr;
    std::vector<Spec> mSpecs;
    bool mHasLite = false, mLite = false, mHasLoudness = false;
    double mModelRate = 48000.0, mSampleRate = 48000.0;
    float mLoudnessDb = 0.0f;
    std::string mName, mGear, mMetadata;

    // stato del thread audio
    std::array<float, kMaxControls> mCur{}, mApplied{};
    bool mInited = false;
    enum class Duck { None, Out, In } mDuck = Duck::None;
};

} // namespace engine

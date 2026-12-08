#include "NamSlot.h"

#include <chrono>
#include <cmath>
#include <thread>

#include "NAM/dsp.h"
#include "NAM/get_dsp.h"
#include "NAM/slimmable.h"

namespace engine {

namespace {
constexpr float kTargetLoudnessDb = -18.0f; // stesso riferimento del plugin NAM ("Normalize")
constexpr auto kSwapTimeout = std::chrono::milliseconds(1000);

std::string readName(const nlohmann::json& j) {
    if (!j.contains("metadata") || !j["metadata"].is_object()) return {};
    const auto& m = j["metadata"];
    auto str = [&](const char* k) -> std::string {
        return (m.contains(k) && m[k].is_string()) ? m[k].get<std::string>() : std::string();
    };
    std::string name = str("name");
    if (name.empty()) {
        const std::string make = str("gear_make"), model = str("gear_model");
        name = make.empty() ? model : (model.empty() ? make : make + " " + model);
    }
    return name;
}
} // namespace

NamSlot::NamSlot() = default;

NamSlot::~NamSlot() {
    // L'AudioEngine garantisce che lo stream sia chiuso prima della distruzione.
    mActive.store(nullptr);
    mPending.store(nullptr);
}

LoadedModel* NamSlot::kClearTag() noexcept {
    static LoadedModel tag;
    return &tag;
}

std::unique_ptr<LoadedModel> NamSlot::build(const std::string& json, double sampleRate, int maxBlock,
                                            double slimSize, std::string& error) {
    try {
        const nlohmann::json j = nlohmann::json::parse(json);

        // La libreria NAM legge queste chiavi con operator[] su un json const: se mancano è comportamento indefinito
        // (letture fuori memoria, scoperte da AddressSanitizer). Un file troncato o non-.nam deve dare solo un errore.
        if (!j.is_object()) { error = "Il file non è un modello .nam (contenuto non leggibile)"; return nullptr; }
        for (const char* key : {"version", "architecture", "config", "weights"}) {
            if (!j.contains(key)) { error = std::string("Modello .nam incompleto o di un formato non supportato (manca \"") + key + "\")"; return nullptr; }
        }

        auto model = std::make_unique<LoadedModel>();
        if (PnamVoice::sniff(json)) { // NAM parametrico: runtime a parte (libreria pnamrt)
            model->pnam = PnamVoice::create(json, slimSize < 0.5, maxBlock, error);
            if (!model->pnam) return nullptr;
            model->pnam->prepare(sampleRate);
            model->info.parametric = true;
            model->info.lite = model->pnam->isLite();
            model->info.architecture = j.value("architecture", std::string("?"));
            model->info.name = model->pnam->name().empty() ? readName(j) : model->pnam->name();
            model->info.modelSampleRate = model->pnam->modelRate();
            model->info.slimmable = model->pnam->hasLite();
            if (model->pnam->hasLoudness()) {
                model->info.hasLoudness = true;
                model->info.loudnessDb = model->pnam->loudnessDb();
                model->normGain = std::pow(10.0f, (kTargetLoudnessDb - model->info.loudnessDb) / 20.0f);
            }
            return model;
        }
        model->info.architecture = j.value("architecture", std::string("?"));
        model->info.name = readName(j);
        model->info.modelSampleRate = nam::get_sample_rate_from_nam_file(j);

        nam::DspLoadOptions opts;
        opts.prewarm = false; // il prewarm avviene una sola volta, dopo aver scelto la dimensione
        model->dsp = nam::get_dsp(j, opts);
        if (!model->dsp) { error = "Modello non valido"; return nullptr; }

        model->slim = dynamic_cast<nam::SlimmableModel*>(model->dsp.get());
        model->info.slimmable = model->slim != nullptr;
        if (model->slim) model->slim->SetSlimmableSize(slimSize); // A2: Lite/Full

        model->dsp->SetPrewarmOnReset(true);
        model->dsp->Reset(sampleRate, maxBlock); // alloca buffer interni + prewarm (fuori dal thread audio)

        if (model->dsp->HasLoudness()) {
            model->info.hasLoudness = true;
            model->info.loudnessDb = static_cast<float>(model->dsp->GetLoudness());
            model->normGain = std::pow(10.0f, (kTargetLoudnessDb - model->info.loudnessDb) / 20.0f);
        }
        return model;
    } catch (const nlohmann::json::parse_error&) {
        error = "Il file non è un modello .nam (contenuto non leggibile)";
    } catch (const nlohmann::json::exception& e) {
        error = std::string("Modello .nam incompleto o di un formato non supportato (") + e.what() + ")";
    } catch (const std::exception& e) {
        error = std::string("Modello non supportato: ") + e.what();
    } catch (...) {
        error = "Errore sconosciuto durante il caricamento del modello";
    }
    return nullptr;
}

bool NamSlot::publish(LoadedModel* p, bool audioRunning) {
    if (!audioRunning) {
        mActive.store(p == kClearTag() ? nullptr : p, std::memory_order_release);
        return true;
    }
    mPending.store(p, std::memory_order_release);
    const auto deadline = std::chrono::steady_clock::now() + kSwapTimeout;
    while (mPending.load(std::memory_order_acquire) != nullptr) {
        if (std::chrono::steady_clock::now() > deadline) {
            // Il thread audio non risponde: ritiriamo la richiesta in modo atomico.
            LoadedModel* back = mPending.exchange(nullptr, std::memory_order_acq_rel);
            return back == nullptr; // nullptr => adottato proprio ora
        }
        std::this_thread::sleep_for(std::chrono::milliseconds(1));
    }
    return true;
}

bool NamSlot::install(std::unique_ptr<LoadedModel> model, bool audioRunning) {
    if (!model) return false;
    if (!publish(model.get(), audioRunning)) return false;
    mOwned = std::move(model); // il vecchio modello viene liberato qui, fuori dal thread audio
    return true;
}

bool NamSlot::clear(bool audioRunning) {
    if (!mOwned) return true;
    if (!publish(kClearTag(), audioRunning)) return false;
    mOwned.reset();
    return true;
}

void NamSlot::setSlimSize(double size) {
    mSlimSize = size; // un parametrico cambia dimensione ricostruendo il modello (AudioEngine::setModelSize)
    if (mOwned && mOwned->slim) mOwned->slim->SetSlimmableSize(size);
}

void NamSlot::prepare(double sampleRate, int maxBlock) {
    if (mOwned && mOwned->dsp) mOwned->dsp->Reset(sampleRate, maxBlock);
    if (mOwned && mOwned->pnam) mOwned->pnam->prepare(sampleRate);
}

ModelInfo NamSlot::info() const {
    return mOwned ? mOwned->info : ModelInfo{};
}

} // namespace engine

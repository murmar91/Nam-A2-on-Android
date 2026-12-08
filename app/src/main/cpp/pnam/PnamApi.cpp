#include "PnamApi.h"

#include <NeuralAudio/ParametricModel.h>

#include <algorithm>
#include <cstdio>
#include <cstring>
#include <memory>
#include <string>
#include <vector>

struct PnamModel {
    NeuralAudio::NeuralModelLoader loader;
    std::unique_ptr<NeuralAudio::NeuralModel> owner;
    NeuralAudio::ParametricModel* pm = nullptr;
    bool lite = false;
    std::string metadata = "{}";
    std::vector<float> scratch;
};

namespace {
void setErr(char* err, size_t cap, const std::string& msg) {
    if (err == nullptr || cap == 0) return;
    std::snprintf(err, cap, "%s", msg.c_str());
}
size_t copyStr(const std::string& s, char* out, size_t cap) {
    if (out != nullptr && cap > 0) {
        const size_t n = std::min(s.size(), cap - 1);
        std::memcpy(out, s.data(), n);
        out[n] = '\0';
    }
    return s.size() + 1;
}
bool isParametricArch(const std::string& a) {
    return a == "HyperA2" || a == "ParametricSlimmableContainer" || a == "HyperWaveNet" || a == "ConcatWaveNet" ||
           a == "ParametricOutputGain";
}
} // namespace

extern "C" {

int pnam_sniff(const char* json, size_t len) {
    if (json == nullptr) return 0;
    try {
        // Non si costruisce nulla: serve solo la chiave "architecture" (la prima ricorrenza a livello radice).
        const auto j = nlohmann::json::parse(json, json + len, nullptr, true, false);
        if (!j.is_object()) return 0;
        const auto it = j.find("architecture");
        return it != j.end() && it->is_string() && isParametricArch(it->get<std::string>()) ? 1 : 0;
    } catch (...) {
        return 0;
    }
}

PnamModel* pnam_create(const char* json, size_t len, int lite, int maxBlock, char* err, size_t errCap) {
    try {
        auto m = std::make_unique<PnamModel>();
        m->loader.SetDefaultMaxAudioBufferSize(std::max(1, maxBlock));
        m->loader.SetDefaultQualityScaleFactor(lite ? 0.5f : 1.0f);
        nlohmann::json j = nlohmann::json::parse(json, json + len);
        m->owner.reset(m->loader.CreateFromJson(j, ".pnam", false));
        m->pm = dynamic_cast<NeuralAudio::ParametricModel*>(m->owner.get());
        if (m->pm == nullptr) {
            setErr(err, errCap, "Il file non è un modello parametrico supportato");
            return nullptr;
        }
        // Livello: lo gestisce l'app (normalizzazione, ingresso, uscita). Il fork applica il suo solo in Calibrated/Normalized.
        m->pm->SetOutputMode(NeuralAudio::OutputMode::Raw);
        m->lite = lite != 0 && m->pm->HasQualityScaling();
        m->metadata = m->pm->GetMetadataJson().dump();
        m->pm->Prewarm();
        return m.release();
    } catch (const std::exception& e) {
        setErr(err, errCap, std::string("Modello parametrico non valido: ") + e.what());
    } catch (...) {
        setErr(err, errCap, "Errore sconosciuto nel caricamento del modello parametrico");
    }
    return nullptr;
}

void pnam_destroy(PnamModel* m) { delete m; }

void pnam_prepare(PnamModel* m) {
    if (m == nullptr) return;
    try { m->pm->Prewarm(); } catch (...) {}
}

double pnam_model_rate(const PnamModel* m) { return m != nullptr ? static_cast<double>(m->pm->GetSampleRate()) : 0.0; }
int pnam_has_lite(const PnamModel* m) { return m != nullptr && m->pm->HasQualityScaling() ? 1 : 0; }
int pnam_is_lite(const PnamModel* m) { return m != nullptr && m->lite ? 1 : 0; }

int pnam_control_count(const PnamModel* m) { return m != nullptr ? static_cast<int>(m->pm->GetControls().size()) : 0; }

int pnam_control_info(const PnamModel* m, int index, char* name, size_t nameCap, float* minimum, float* maximum,
                      float* defaultValue, int* positions) {
    if (m == nullptr || index < 0) return 0;
    const auto& c = m->pm->GetControls();
    if (static_cast<size_t>(index) >= c.size()) return 0;
    const auto& s = c[static_cast<size_t>(index)];
    copyStr(s.name, name, nameCap);
    if (minimum) *minimum = s.minimum;
    if (maximum) *maximum = s.maximum;
    if (defaultValue) *defaultValue = s.defaultValue;
    if (positions) *positions = static_cast<int>(s.positions.size());
    return 1;
}

int pnam_position_name(const PnamModel* m, int index, int position, char* out, size_t cap) {
    if (m == nullptr || index < 0 || position < 0) return 0;
    const auto& c = m->pm->GetControls();
    if (static_cast<size_t>(index) >= c.size()) return 0;
    const auto& s = c[static_cast<size_t>(index)];
    if (static_cast<size_t>(position) >= s.positions.size()) return 0;
    copyStr(s.positions[static_cast<size_t>(position)], out, cap);
    return 1;
}

size_t pnam_metadata_json(const PnamModel* m, char* buf, size_t cap) {
    if (m == nullptr) return 0;
    if (buf != nullptr && cap < m->metadata.size() + 1) return m->metadata.size() + 1; // mai troncato
    return copyStr(m->metadata, buf, cap);
}

int pnam_set_controls(PnamModel* m, const float* values, int count) {
    if (m == nullptr || values == nullptr || count < 0) return 0;
    try {
        m->pm->SetControlValues(std::span<const float>(values, static_cast<size_t>(count)));
        return 1;
    } catch (...) {
        return 0;
    }
}

void pnam_process(PnamModel* m, const float* in, float* out, int frames) {
    if (m == nullptr || frames <= 0) return;
    m->pm->Process(in, out, static_cast<size_t>(frames));
}

} // extern "C"

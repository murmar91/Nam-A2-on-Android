#include "PnamVoice.h"

#include <algorithm>
#include <cmath>
#include <cstring>

#include "json.hpp"

namespace engine {

std::unique_ptr<PnamVoice> PnamVoice::create(const std::string& json, bool lite, int maxBlock, std::string& error) {
    char err[256] = {};
    PnamModel* m = pnam_create(json.data(), json.size(), lite ? 1 : 0, maxBlock, err, sizeof(err));
    if (m == nullptr) {
        error = err[0] ? err : "Modello parametrico non valido";
        return nullptr;
    }
    std::unique_ptr<PnamVoice> v(new PnamVoice());
    v->mModel = m;
    v->mHasLite = pnam_has_lite(m) != 0;
    v->mLite = pnam_is_lite(m) != 0;
    v->mModelRate = pnam_model_rate(m);
    const int count = pnam_control_count(m);
    if (count <= 0) { error = "Il modello parametrico non ha controlli"; return nullptr; }
    if (count > kMaxControls) { error = "Il modello ha " + std::to_string(count) + " controlli: l'app ne gestisce al massimo " + std::to_string(kMaxControls); return nullptr; }
    for (int i = 0; i < count; ++i) {
        Spec s;
        char name[128] = {};
        if (!pnam_control_info(m, i, name, sizeof(name), &s.minimum, &s.maximum, &s.defaultValue, &s.positions)) { error = "Controlli del modello illeggibili"; return nullptr; }
        s.name = name;
        for (int p = 0; p < s.positions; ++p) {
            char pn[96] = {};
            pnam_position_name(m, i, p, pn, sizeof(pn));
            s.positionNames.emplace_back(pn);
        }
        v->mCur[static_cast<size_t>(i)] = s.defaultValue;
        v->mSpecs.push_back(std::move(s));
    }
    // metadati (nome, tipo di apparecchio, loudness)
    const size_t need = pnam_metadata_json(m, nullptr, 0);
    std::string meta(need, '\0');
    pnam_metadata_json(m, meta.data(), meta.size());
    meta.resize(std::strlen(meta.c_str()));
    v->mMetadata = meta;
    try {
        const auto md = nlohmann::json::parse(meta);
        auto str = [&](const char* k) -> std::string { return md.contains(k) && md[k].is_string() ? md[k].get<std::string>() : std::string(); };
        v->mName = str("name");
        if (v->mName.empty()) {
            const std::string make = str("gear_make"), model = str("gear_model");
            v->mName = make.empty() ? model : (model.empty() ? make : make + " " + model);
        }
        v->mGear = str("gear_type");
        if (md.contains("loudness") && md["loudness"].is_number()) {
            const double l = md["loudness"].get<double>();
            if (std::isfinite(l)) { v->mHasLoudness = true; v->mLoudnessDb = static_cast<float>(l); }
        }
    } catch (...) {}
    return v;
}

PnamVoice::~PnamVoice() { pnam_destroy(mModel); }

void PnamVoice::prepare(double sampleRate) {
    mSampleRate = sampleRate;
    pnam_prepare(mModel);
    mInited = false;
    mDuck = Duck::None;
}

bool PnamVoice::apply(const std::array<float, kMaxControls>& v) noexcept {
    if (!pnam_set_controls(mModel, v.data(), static_cast<int>(mSpecs.size()))) return false;
    mApplied = v;
    return true;
}

void PnamVoice::process(const float* in, float* out, int n, const float* targets) noexcept {
    const int count = static_cast<int>(mSpecs.size());
    // bersaglio: dentro l'intervallo del modello; interruttori = posizione intera
    std::array<float, kMaxControls> want{};
    for (int i = 0; i < count; ++i) {
        const Spec& s = mSpecs[static_cast<size_t>(i)];
        float t = targets[i];
        if (!std::isfinite(t)) t = s.defaultValue;
        if (s.isSwitch()) t = std::clamp(std::floor(t + 0.5f), 0.0f, static_cast<float>(s.positions - 1));
        else t = std::clamp(t, s.minimum, s.maximum);
        want[static_cast<size_t>(i)] = t;
    }

    if (!mInited) { // prima volta dopo la consegna: nessuna rampa, si parte dai valori scelti
        mCur = want;
        apply(mCur);
        mInited = true;
        mDuck = Duck::None;
    }

    // Seconda metà di un cambio di interruttore: posizione nuova applicata ora, il blocco entra da zero.
    bool fadeIn = false;
    if (mDuck == Duck::In) { apply(mCur); fadeIn = true; mDuck = Duck::None; }

    // manopole a rampa; interruttori: cambio rimandato al blocco dopo il duck
    bool changed = false, switchChanged = false;
    const float fs = static_cast<float>(mSampleRate > 0.0 ? mSampleRate : 48000.0);
    for (int i = 0; i < count; ++i) {
        const Spec& s = mSpecs[static_cast<size_t>(i)];
        float& c = mCur[static_cast<size_t>(i)];
        const float w = want[static_cast<size_t>(i)];
        if (c == w) continue;
        if (s.isSwitch()) { switchChanged = true; continue; }
        const float step = (s.maximum - s.minimum) * static_cast<float>(n) / (fs * kKnobRampSec);
        const float d = w - c;
        c = std::fabs(d) <= step ? w : c + (d > 0 ? step : -step);
        changed = true;
    }
    bool fadeOut = false;
    if (switchChanged && mDuck == Duck::None && !fadeIn) {
        // questo blocco esce a zero con la posizione vecchia; il prossimo applica la nuova
        for (int i = 0; i < count; ++i) if (mSpecs[static_cast<size_t>(i)].isSwitch()) mCur[static_cast<size_t>(i)] = want[static_cast<size_t>(i)];
        // le manopole sono già in mCur (rampa); il set completo avviene al blocco dopo
        fadeOut = true;
        mDuck = Duck::In;
        changed = false;
    }
    if (changed) {
        std::array<float, kMaxControls> v = mCur;
        for (int i = 0; i < count; ++i) if (mSpecs[static_cast<size_t>(i)].isSwitch()) v[static_cast<size_t>(i)] = mApplied[static_cast<size_t>(i)];
        apply(v);
    }

    pnam_process(mModel, in, out, n);

    if (fadeOut || fadeIn) {
        const float inv = 1.0f / static_cast<float>(n);
        for (int i = 0; i < n; ++i) {
            const float t = static_cast<float>(i + 1) * inv;
            out[i] *= fadeOut ? 1.0f - t : t;
        }
    }
    // rete impazzita (valori non finiti): meglio il silenzio che un fischio
    for (int i = 0; i < n; ++i) if (!std::isfinite(out[i])) out[i] = 0.0f;
}

} // namespace engine

#include "Renderer.h"

#include <algorithm>
#include <limits>
#include <cmath>
#include <cstdio>
#include <memory>
#include <vector>

#include "json.hpp"

#include "WavFile.h"
#include "../dsp/DspCommon.h"
#include "../engine/EffectChain.h"
#include "../engine/NamSlot.h"

namespace rec {

namespace {
struct In {
    std::unique_ptr<WavReader> reader;
    int64_t start = 0, latency = 0;
    int64_t from = 0, to = std::numeric_limits<int64_t>::max(); // tratto del file (strati dell'overdub continuo)
    float gain = 1.0f;
    bool reamp = false;
};
} // namespace

std::string renderSession(const std::string& jobJson, const ChainSpec& chain, std::atomic<float>& progress,
                          std::atomic<bool>& cancel) {
    progress.store(0.0f);
    nlohmann::json job;
    try {
        job = nlohmann::json::parse(jobJson);
    } catch (...) {
        return "descrizione dell'esportazione non valida";
    }
    const int rate = job.value("rate", 48000);
    const std::string outPath = job.value("out", std::string());
    const std::string fmtName = job.value("format", std::string("pcm24"));
    const int outCh = std::clamp(job.value("channels", 2), 1, 2);
    const bool clip = job.value("clip", true);
    const int64_t length = job.value("length", static_cast<int64_t>(0));
    const int64_t tail = static_cast<int64_t>(job.value("tail", 0.0) * rate);
    if (outPath.empty() || rate <= 0) return "destinazione non valida";
    const SampleFormat fmt = fmtName == "float32" ? SampleFormat::Float32 : (fmtName == "pcm16" ? SampleFormat::Pcm16 : SampleFormat::Pcm24);

    std::vector<In> ins;
    bool haveReamp = false;
    for (const auto& t : job.value("tracks", nlohmann::json::array())) {
        if (t.value("mute", false)) continue;
        In in;
        in.reader = std::make_unique<WavReader>();
        std::string err;
        const std::string path = t.value("path", std::string());
        if (!in.reader->open(path, err)) return err;
        if (in.reader->sampleRate() != rate) return "frequenza diversa in " + path;
        if (in.reader->channels() > 2) return "più di due canali in " + path;
        in.start = t.value("start", static_cast<int64_t>(0));
        in.latency = t.value("latency", static_cast<int64_t>(0));
        in.from = t.value("from", static_cast<int64_t>(0));
        if (t.contains("to")) in.to = t.value("to", static_cast<int64_t>(0));
        in.gain = t.value("gain", 1.0f);
        in.reamp = t.value("reamp", false) && !haveReamp; // una sola catena
        haveReamp = haveReamp || in.reamp;
        ins.push_back(std::move(in));
    }

    // Catena separata per la ri-amplificazione (parametri, ordine e modelli del suono attuale)
    std::unique_ptr<engine::ParamStore> params;
    std::unique_ptr<engine::EffectChain> fx;
    if (haveReamp) {
        params = std::make_unique<engine::ParamStore>();
        for (int i = 0; i < engine::kNumParams; ++i) params->set(i, chain.params[i]);
        fx = std::make_unique<engine::EffectChain>();
        if (chain.topoCount > 0 && !fx->setTopology(chain.topo, chain.topoCount, chain.split)) return "fila della catena non valida";
        fx->prepare(rate, *params); // a stream fermo la fila si adotta subito
        for (int s = 0; s < 2; ++s) {
            if (chain.modelJson[s].empty()) continue;
            std::string err;
            fx->slot(s).setSlimSize(chain.slim[s]);
            auto model = engine::NamSlot::build(chain.modelJson[s], rate, engine::EffectChain::kMaxBlock, chain.slim[s], err);
            if (!model) return "modello " + std::to_string(s + 1) + ": " + err;
            fx->slot(s).install(std::move(model), false);
        }
        for (int k = 0; k < 2; ++k) {
            if (chain.pedalJson[k].empty()) continue;
            std::string err;
            auto v = engine::PnamVoice::create(chain.pedalJson[k], chain.pedalSlim[k] < 0.5, engine::EffectChain::kMaxBlock, err);
            if (!v) return std::string("pedale NAM") + (k == 0 ? "" : " 2") + ": " + err;
            v->prepare(rate);
            fx->pedal(k).install(std::move(v), false);
        }
        for (int s = 0; s < engine::EffectChain::kNumIrs; ++s) {
            if (chain.ir[s].mono.empty()) continue;
            std::string err;
            auto f = engine::EffectChain::buildIr(s, chain.ir[s], rate, err, dsp::irLengthIndex(chain.params[engine::irLenParam(s)]));
            if (!f) return "IR " + (s >= engine::EffectChain::kIrFxSlot ? std::string(s == engine::EffectChain::kIrFxSlot ? "libera" : "libera 2")
                                                                         : std::to_string(s + 1)) + ": " + err;
            fx->ir(s).install(std::move(f), false);
        }
    }

    WavWriter out;
    {
        std::string err;
        if (!out.open(outPath, outCh, rate, fmt, err)) return err;
    }
    const int64_t total = std::max<int64_t>(0, length + tail);
    constexpr int B = 512;
    std::vector<float> buf(2 * B), L(B), R(B), di(B), wl(B), wr(B), inter(2 * B);
    for (int64_t pos = 0; pos < total; pos += B) {
        if (cancel.load(std::memory_order_relaxed)) {
            out.close();
            std::remove(outPath.c_str());
            return "annullato";
        }
        const int n = static_cast<int>(std::min<int64_t>(B, total - pos));
        std::fill(L.begin(), L.begin() + n, 0.0f);
        std::fill(R.begin(), R.begin() + n, 0.0f);
        for (auto& in : ins) {
            const int ch = in.reader->channels();
            const int64_t f0 = pos - in.start + in.latency;
            in.reader->read(f0, n, buf.data());
            {   // fuori dal tratto: silenzio
                const int a = static_cast<int>(std::clamp<int64_t>(in.from - f0, 0, n));
                const int b = static_cast<int>(std::clamp<int64_t>(in.to == std::numeric_limits<int64_t>::max() ? n : in.to - f0, 0, n));
                if (a > 0) std::fill(buf.begin(), buf.begin() + static_cast<long>(a) * ch, 0.0f);
                if (b < n) std::fill(buf.begin() + static_cast<long>(b) * ch, buf.begin() + static_cast<long>(n) * ch, 0.0f);
            }
            if (in.reamp) {
                for (int i = 0; i < n; ++i) di[i] = ch == 1 ? buf[i] : 0.5f * (buf[2 * i] + buf[2 * i + 1]);
                fx->process(di.data(), wl.data(), wr.data(), n, *params);
                for (int i = 0; i < n; ++i) { L[i] += wl[i] * in.gain; R[i] += wr[i] * in.gain; }
            } else if (ch == 1) {
                for (int i = 0; i < n; ++i) { const float v = buf[i] * in.gain; L[i] += v; R[i] += v; }
            } else {
                for (int i = 0; i < n; ++i) { L[i] += buf[2 * i] * in.gain; R[i] += buf[2 * i + 1] * in.gain; }
            }
        }
        if (outCh == 2) {
            for (int i = 0; i < n; ++i) {
                inter[2 * i] = clip ? dsp::safetyClip(L[i]) : L[i];
                inter[2 * i + 1] = clip ? dsp::safetyClip(R[i]) : R[i];
            }
        } else {
            for (int i = 0; i < n; ++i) { const float v = 0.5f * (L[i] + R[i]); inter[i] = clip ? dsp::safetyClip(v) : v; }
        }
        if (!out.write(inter.data(), n)) {
            out.close();
            std::remove(outPath.c_str());
            return "scrittura non riuscita (spazio esaurito?)";
        }
        progress.store(total > 0 ? static_cast<float>(pos + n) / static_cast<float>(total) : 1.0f, std::memory_order_relaxed);
    }
    if (!out.close()) return "chiusura del file non riuscita";
    progress.store(1.0f);
    return {};
}

} // namespace rec

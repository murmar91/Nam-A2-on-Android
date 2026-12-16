// Il motore vero (engine/AudioEngine.cpp: avvio, ponte d'ingresso, buffer automatico, deriva, statistiche) con una scheda
// simulata al posto di Oboe/AAudio: openStream() e gli stream sono finti, il tempo è simulato e le callback le chiama il test.
// Copre la parte che prima si provava solo sul telefono: ordine dei tentativi, esclusivo che fallisce, canali, xrun.
// ENGINE_VERBOSE=1 stampa il registro del motore.
#include <algorithm>
#include <atomic>
#include <chrono>
#include <cmath>
#include <cstdarg>
#include <cstdio>
#include <cstdlib>
#include <cstring> // prima di Oboe.h: FullDuplexStream.h usa memset senza includerlo
#include <ctime>
#include <filesystem>
#include <fstream>
#include <iterator>
#include <memory>
#include <random>
#include <string>
#include <thread>
#include <vector>

#include <oboe/Oboe.h>

#include "engine/AudioEngine.h"
#include "engine/DiagLog.h"
#include "FakeCard.h"
#include "FakeUsb.h"
#include "FakeUsbDescriptors.h"

static int fails = 0;
static bool verbose = false;
#define CHECK(c, ...)                                                  \
    do {                                                               \
        if (!(c)) {                                                    \
            std::printf("  FAIL %s:%d  %s  ", __FILE__, __LINE__, #c); \
            std::printf(__VA_ARGS__);                                  \
            std::printf("\n");                                         \
            ++fails;                                                   \
        }                                                              \
    } while (0)

extern "C" int __android_log_print(int, const char*, const char* fmt, ...) {
    if (!verbose) return 0;
    va_list ap;
    va_start(ap, fmt);
    std::vfprintf(stderr, fmt, ap);
    va_end(ap);
    std::fputc('\n', stderr);
    return 0;
}

// ------------------------------------------------------------------ scheda simulata
struct SimCard {
    std::vector<int> rates{44100, 48000};
    int maxInChannels = 2;
    int burstOut = 96, burstIn = 96;          // MMAP esclusivo
    int sharedBurstOut = 192, sharedBurstIn = 96;
    bool exclusiveOk = true;                  // il percorso MMAP esclusivo esiste
    bool exclusiveFailsInternal = false;      // ...ma l'apertura esclusiva fallisce con ErrorInternal (Xiaomi + EVO8)
    double ppmIn = 0.0;                       // l'ingresso va più veloce (+) dell'uscita
    int signalChannel = 0;                    // dove c'è la chitarra
    bool silent = false;
    int glitchEvery = 0;                      // > 0: uno scatto (+0,05) ogni tanti frame sulla chitarra (controllo del segnale)
    // Android 14+: la scheda può lavorare a una frequenza fissa (MMAP a 48 kHz) e AAudio converte da solo se si chiede
    // un'altra frequenza (S24 + H4n a 44,1 kHz). 0 = la scheda va alla frequenza chiesta.
    int hwRateOut = 0, hwRateIn = 0;
    bool reportsHw = true;                    // Android dice la frequenza vera (getHardwareSampleRate, Android 14+)
};

struct Sim {
    SimCard card;
    double t = 0.0;            // secondi simulati
    int opens = 0, exclusiveOpens = 0;
    int32_t xruns = 0;
    bool disconnectInput = false;
    float y1 = 0.0f, y2 = 0.0f; // ultimi campioni d'uscita (il controllo degli scatti continua fra due runFor)
    bool capturing = false;     // runFor tiene l'uscita (canale sinistro) in capture
    std::vector<float> capture;
} gSim;

class FakeStream : public oboe::AudioStream {
public:
    explicit FakeStream(const oboe::AudioStreamBuilder& b) : oboe::AudioStream(b) {}

    oboe::Result configure() {
        const SimCard& c = gSim.card;
        const bool in = getDirection() == oboe::Direction::Input;
        const int hw = in ? c.hwRateIn : c.hwRateOut;
        int rate = getSampleRate();
        if (rate == oboe::kUnspecified) rate = hw > 0 ? hw : 48000;
        bool ok = false;
        for (int r : c.rates) ok = ok || r == rate;
        if (!ok) return oboe::Result::ErrorInvalidRate;
        // scheda ferma a [hw]: lo stream si apre comunque alla frequenza chiesta e Android converte (lo dice, da Android 14)
        mHardwareSampleRate = c.reportsHw ? (hw > 0 ? hw : rate) : oboe::kUnspecified;
        if (getSharingMode() == oboe::SharingMode::Exclusive) {
            ++gSim.exclusiveOpens;
            if (c.exclusiveFailsInternal) return oboe::Result::ErrorInternal;
            if (!c.exclusiveOk) mSharingMode = oboe::SharingMode::Shared; // AAudio ripiega da solo sul condiviso
        }
        if (in && getChannelCount() > c.maxInChannels) return oboe::Result::ErrorInvalidFormat;
        mSampleRate = rate;
        const bool excl = mSharingMode == oboe::SharingMode::Exclusive;
        // 44,1 kHz: in MMAP l'uscita ha burst da 2 ms (89 frame), l'ingresso resta a 96 (H4n, Pocket Master)
        int burst = in ? (excl ? c.burstIn : c.sharedBurstIn) : (excl ? c.burstOut : c.sharedBurstOut);
        if (!in && excl && rate == 44100 && burst == 96) burst = 89;
        mFramesPerBurst = burst;
        mBufferCapacityInFrames = burst * 8;
        mBufferSizeInFrames = burst * 2;
        if (getDeviceId() == oboe::kUnspecified) mDeviceIds = {in ? 101 : 100};
        return oboe::Result::OK;
    }

    oboe::Result requestStart() override { mState = oboe::StreamState::Started; mStart = gSim.t; mConsumed = 0; return oboe::Result::OK; }
    oboe::Result requestPause() override { mState = oboe::StreamState::Paused; return oboe::Result::OK; }
    oboe::Result requestFlush() override { return oboe::Result::OK; }
    oboe::Result requestStop() override { mState = oboe::StreamState::Stopped; return oboe::Result::OK; }
    oboe::StreamState getState() override { return mState; }
    oboe::Result waitForStateChange(oboe::StreamState, oboe::StreamState* next, int64_t) override {
        if (next) *next = mState;
        return oboe::Result::OK;
    }
    oboe::ResultWithValue<int32_t> setBufferSizeInFrames(int32_t frames) override {
        mBufferSizeInFrames = std::clamp(frames, mFramesPerBurst, mBufferCapacityInFrames);
        return oboe::ResultWithValue<int32_t>(mBufferSizeInFrames);
    }
    oboe::ResultWithValue<int32_t> getXRunCount() override { return oboe::ResultWithValue<int32_t>(gSim.xruns); }
    bool isXRunCountSupported() const override { return true; }
    oboe::AudioApi getAudioApi() const override { return oboe::AudioApi::AAudio; }
    void updateFramesWritten() override {}
    void updateFramesRead() override {}
    oboe::ResultWithValue<double> calculateLatencyMillis() override {
        const double bursts = getDirection() == oboe::Direction::Output ? mBufferSizeInFrames + mFramesPerBurst : mFramesPerBurst;
        return oboe::ResultWithValue<double>(1000.0 * bursts / mSampleRate + 1.0);
    }
    oboe::ResultWithValue<oboe::FrameTimestamp> getTimestamp(clockid_t) override {
        oboe::FrameTimestamp ts{};
        ts.position = static_cast<int64_t>(std::max(0.0, gSim.t - mStart) * rate());
        ts.timestamp = static_cast<int64_t>(gSim.t * 1e9);
        return oboe::ResultWithValue<oboe::FrameTimestamp>(ts);
    }
    /// Ingresso: frame prodotti dal convertitore fino a ora, consegnati a blocchi interi.
    oboe::ResultWithValue<int32_t> read(void* buffer, int32_t numFrames, int64_t) override {
        if (gSim.disconnectInput) return oboe::ResultWithValue<int32_t>(oboe::Result::ErrorDisconnected);
        if (mState != oboe::StreamState::Started) return oboe::ResultWithValue<int32_t>(0);
        const int64_t produced = static_cast<int64_t>(std::max(0.0, gSim.t - mStart) * rate()) / mFramesPerBurst * mFramesPerBurst;
        const int32_t n = static_cast<int32_t>(std::min<int64_t>(numFrames, produced - mConsumed));
        auto* f = static_cast<float*>(buffer);
        const int ch = mChannelCount;
        for (int32_t i = 0; i < n; ++i) {
            const int64_t k = mConsumed + i;
            for (int c = 0; c < ch; ++c) {
                float v = 0.0f;
                if (!gSim.card.silent) {
                    if (c == gSim.card.signalChannel) {
                        v = 0.5f * static_cast<float>(std::sin(2.0 * M_PI * 440.0 * k / mSampleRate));
                        if (gSim.card.glitchEvery > 0 && k % gSim.card.glitchEvery == gSim.card.glitchEvery / 2) v += 0.05f;
                    }
                    else v = 0.01f * static_cast<float>(std::sin(2.0 * M_PI * 1000.0 * k / mSampleRate + c));
                }
                f[static_cast<size_t>(i) * ch + c] = v;
            }
        }
        mConsumed += n;
        return oboe::ResultWithValue<int32_t>(n);
    }
    double rate() const { return getDirection() == oboe::Direction::Input ? mSampleRate * (1.0 + gSim.card.ppmIn * 1e-6) : mSampleRate; }
    oboe::DataCallbackResult call(float* out, int frames) { return getDataCallback()->onAudioReady(this, out, frames); }

private:
    oboe::StreamState mState = oboe::StreamState::Open;
    double mStart = 0.0;
    int64_t mConsumed = 0;
};

static std::weak_ptr<FakeStream> gOut, gIn;

namespace oboe {
Result AudioStreamBuilder::openStream(std::shared_ptr<AudioStream>& stream) {
    ++gSim.opens;
    auto s = std::make_shared<FakeStream>(*this);
    const Result r = s->configure();
    if (r != Result::OK) return r;
    if (s->getDirection() == Direction::Output) gOut = s; else gIn = s;
    stream = s;
    return Result::OK;
}
bool OboeExtensions::isMMapUsed(AudioStream* s) { return s && s->getSharingMode() == SharingMode::Exclusive; }
} // namespace oboe

// ------------------------------------------------------------------ esecuzione
struct Run {
    int clicks = 0;
    oboe::DataCallbackResult last = oboe::DataCallbackResult::Continue;
};

/// Fa girare la callback d'uscita per [seconds] di tempo simulato (jitter di sveglia fino a [jitterMs]).
static Run runFor(double seconds, double jitterMs = 0.1, uint32_t seed = 7) {
    Run r;
    auto out = gOut.lock();
    if (!out) return r;
    std::mt19937 rng(seed);
    std::uniform_real_distribution<double> u(0.0, 1.0);
    const int burst = out->getFramesPerBurst();
    std::vector<float> buf(static_cast<size_t>(burst) * 2);
    const double end = gSim.t + seconds;
    double nominal = gSim.t;
    float& y1 = gSim.y1;
    float& y2 = gSim.y2;
    while (nominal < end) {
        gSim.t = std::max(gSim.t, nominal + u(rng) * jitterMs * 1e-3);
        r.last = out->call(buf.data(), burst);
        for (int i = 0; i < burst; ++i) {
            const float y = buf[static_cast<size_t>(i) * 2];
            if (gSim.capturing) gSim.capture.push_back(y);
            if (std::fabs(y - 2.0f * y1 + y2) > 0.02f) {
                ++r.clicks;
                if (verbose) std::fprintf(stderr, "scatto a %.4f s: %.4f %.4f %.4f\n", gSim.t, y2, y1, y);
            }
            y2 = y1;
            y1 = y;
        }
        if (r.last != oboe::DataCallbackResult::Continue) break;
        nominal += static_cast<double>(burst) / out->getSampleRate();
    }
    gSim.t = std::max(gSim.t, end);
    return r;
}

static std::vector<float> stats(engine::AudioEngine& e) {
    std::vector<float> s(engine::kNumStats);
    e.getStats(s.data(), engine::kNumStats);
    return s;
}

/// Frequenza (incroci dello zero in salita) e picco del canale sinistro catturato, dal campione [from] in poi.
static void toneOf(const std::vector<float>& x, size_t from, double rate, double& hz, float& peak) {
    int zc = 0;
    size_t first = 0, last = 0;
    peak = 0.0f;
    for (size_t i = from + 1; i < x.size(); ++i) {
        peak = std::max(peak, std::fabs(x[i]));
        if (x[i - 1] < 0.0f && x[i] >= 0.0f) {
            if (!zc) first = i;
            last = i;
            ++zc;
        }
    }
    hz = zc > 1 ? (zc - 1) * rate / static_cast<double>(last - first) : 0.0;
}

static engine::EngineConfig usbConfig(int rate = 48000) {
    engine::EngineConfig c;
    c.inputDeviceId = 0;
    c.outputDeviceId = 0;
    c.inputDeviceType = 11;
    c.outputDeviceType = 11;
    c.sampleRate = rate;
    c.inputChannelCount = 2;
    c.inputChannel = 0;
    c.bufferBursts = 0; // automatico
    return c;
}


/// WAV float 32 bit mono in memoria (per caricare IR nel motore come fa l'app).
static std::vector<uint8_t> floatWav(const std::vector<float>& x, int rate) {
    std::vector<uint8_t> v;
    auto u32 = [&](uint32_t a) { for (int i = 0; i < 4; ++i) v.push_back(static_cast<uint8_t>(a >> (8 * i))); };
    auto u16 = [&](uint16_t a) { v.push_back(static_cast<uint8_t>(a)); v.push_back(static_cast<uint8_t>(a >> 8)); };
    auto tag = [&](const char* t) { v.insert(v.end(), t, t + 4); };
    const uint32_t bytes = static_cast<uint32_t>(x.size() * 4);
    tag("RIFF"); u32(36 + bytes); tag("WAVE"); tag("fmt "); u32(16); u16(3); u16(1); u32(static_cast<uint32_t>(rate));
    u32(static_cast<uint32_t>(rate) * 4); u16(4); u16(32); tag("data"); u32(bytes);
    const auto* b = reinterpret_cast<const uint8_t*>(x.data());
    v.insert(v.end(), b, b + bytes);
    return v;
}
/// Valore numerico di una chiave in un JSON semplice ({"a":1,"b":2.5}); NaN se manca.
static double jsonNum(const std::string& j, const char* key) {
    const std::string k = std::string("\"") + key + "\":";
    const size_t p = j.find(k);
    return p == std::string::npos ? NAN : std::atof(j.c_str() + p + k.size());
}

static void quietChain(engine::AudioEngine& e) {
    e.setParam(engine::kGateOn, 0.0f);
    e.setParam(engine::kMasterDb, 0.0f);
}

int main() {
    const char* v = std::getenv("ENGINE_VERBOSE");
    verbose = v && v[0] == '1';
    std::printf("engine_tests\n");
    using engine::AudioEngine;

    // 1. scheda USB in MMAP a 48 kHz (S24 + H4n): primo tentativo, copia identica, nessun buco, latenza sensata
    {
        gSim = Sim{};
        auto eng = std::make_unique<AudioEngine>();
        quietChain(*eng);
        const std::string err = eng->start(usbConfig());
        CHECK(err.empty(), "avvio: %s", err.c_str());
        const Run r = runFor(8.0);
        auto s = stats(*eng);
        CHECK(s[engine::kStatState] == 1.0f, "stato %.0f", s[engine::kStatState]);
        CHECK(s[engine::kStatAttempt] == 1.0f, "tentativo %.0f (atteso 1: esclusivo)", s[engine::kStatAttempt]);
        CHECK(s[engine::kStatMmapOut] == 1.0f && s[engine::kStatMmapIn] == 1.0f, "MMAP %.0f/%.0f", s[engine::kStatMmapOut], s[engine::kStatMmapIn]);
        CHECK(s[engine::kStatInputUnderruns] == 0.0f, "%.0f buchi", s[engine::kStatInputUnderruns]);
        CHECK(s[engine::kStatBridgeState] == 1.0f, "ponte in stato %.0f (atteso: copia identica)", s[engine::kStatBridgeState]);
        CHECK(s[engine::kStatBufferAuto] == 1.0f && s[engine::kStatBufferFrames] == 192.0f, "buffer auto %.0f, %.0f frame",
              s[engine::kStatBufferAuto], s[engine::kStatBufferFrames]);
        CHECK(s[engine::kStatLatencyMs] > 3.0f && s[engine::kStatLatencyMs] < 15.0f, "latenza stimata %.1f ms", s[engine::kStatLatencyMs]);
        CHECK(s[engine::kStatInputSignal] == 1.0f && s[engine::kStatInputZeroMs] < 1.0f, "segnale %.0f, zero %.0f ms",
              s[engine::kStatInputSignal], s[engine::kStatInputZeroMs]);
        CHECK(s[engine::kStatInputFlow] > 95.0f && s[engine::kStatInputFlow] < 105.0f, "flusso %.0f %%", s[engine::kStatInputFlow]);
        CHECK(r.clicks <= 1, "%d scatti in uscita", r.clicks); // al più l'attacco della dissolvenza iniziale
        float pk[8];
        eng->takeChannelPeaks(pk, 8);
        CHECK(pk[0] > 0.49f && pk[0] < 0.51f && pk[1] < 0.02f, "picchi %.3f %.3f", pk[0], pk[1]);
        eng->stop();
        CHECK(stats(*eng)[engine::kStatState] == 0.0f, "dopo l'arresto stato %.0f", stats(*eng)[engine::kStatState]);
        // controllo del segnale: percorso pulito = nessun salto in nessun punto, nessun valore non valido
        const auto sr = eng->signalReport();
        CHECK(sr.rawJumps == 0 && sr.diJumps == 0 && sr.engineJumps == 0 && sr.outJumps == 0 && sr.nonFinite == 0,
              "salti %lld/%lld/%lld/%lld, non validi %lld (attesi tutti 0)", (long long)sr.rawJumps, (long long)sr.diJumps,
              (long long)sr.engineJumps, (long long)sr.outJumps, (long long)sr.nonFinite);
        CHECK(sr.callbacks > 3000 && sr.framesMin == 96 && sr.framesMax == 96 && sr.inXruns == 0 && sr.cpuMax > 0.0,
              "callback %lld da %d a %d frame, xrun d'ingresso %d, CPU massima %.3f", (long long)sr.callbacks, sr.framesMin,
              sr.framesMax, sr.inXruns, sr.cpuMax);
    }

    // 2. esclusivo che fallisce (ErrorInternal, Xiaomi + EVO8): si parte in condiviso; la volta dopo, con il tentativo
    //    ricordato, non si riprova l'esclusivo
    {
        gSim = Sim{};
        gSim.card.exclusiveFailsInternal = true;
        auto eng = std::make_unique<AudioEngine>();
        quietChain(*eng);
        std::string err = eng->start(usbConfig());
        CHECK(err.empty(), "avvio: %s", err.c_str());
        auto s = stats(*eng);
        const int attempt = static_cast<int>(s[engine::kStatAttempt]) - 1;
        CHECK(attempt == 2, "tentativo riuscito %d (atteso 2: condiviso)", attempt);
        CHECK(s[engine::kStatMmapOut] == 0.0f && s[engine::kStatExclusive] == 0.0f, "MMAP %.0f", s[engine::kStatMmapOut]);
        const Run r = runFor(6.0);
        s = stats(*eng);
        CHECK(s[engine::kStatInputUnderruns] == 0.0f, "condiviso 96/192: %.0f buchi", s[engine::kStatInputUnderruns]);
        CHECK(s[engine::kStatBufferFrames] == 384.0f, "buffer %.0f frame (atteso 2 burst da 192)", s[engine::kStatBufferFrames]);
        CHECK(r.clicks <= 1, "%d scatti", r.clicks);
        eng->stop();
        const int exclBefore = gSim.exclusiveOpens;
        engine::EngineConfig c = usbConfig();
        c.firstAttempt = attempt;
        err = eng->start(c);
        CHECK(err.empty(), "secondo avvio: %s", err.c_str());
        CHECK(gSim.exclusiveOpens == exclBefore, "l'esclusivo è stato riprovato (%d aperture)", gSim.exclusiveOpens - exclBefore);
        CHECK(stats(*eng)[engine::kStatAttempt] == 3.0f, "tentativo %.0f", stats(*eng)[engine::kStatAttempt]);
        eng->stop();
    }

    // 3. 44,1 kHz con blocchi diversi (uscita 89, ingresso 96) e clock della scheda separati (+60 ppm): niente buchi,
    //    deriva misurata dai timestamp
    {
        gSim = Sim{};
        gSim.card.rates = {44100};
        gSim.card.ppmIn = 60.0;
        auto eng = std::make_unique<AudioEngine>();
        quietChain(*eng);
        const std::string err = eng->start(usbConfig(44100));
        CHECK(err.empty(), "avvio: %s", err.c_str());
        runFor(12.0, 0.3);
        auto s = stats(*eng);
        const float und12 = s[engine::kStatInputUnderruns];
        const Run r = runFor(20.0, 0.3, 11);
        s = stats(*eng);
        CHECK(s[engine::kStatSampleRate] == 44100.0f && s[engine::kStatFramesPerBurst] == 89.0f && s[engine::kStatInputBurst] == 96.0f,
              "%.0f Hz, burst %.0f/%.0f", s[engine::kStatSampleRate], s[engine::kStatFramesPerBurst], s[engine::kStatInputBurst]);
        CHECK(s[engine::kStatInputUnderruns] == und12 && und12 == 0.0f, "buchi %.0f (a 12 s %.0f)", s[engine::kStatInputUnderruns], und12);
        CHECK(s[engine::kStatBridgeDriftSource] == 2.0f, "fonte della deriva %.0f (attesi i timestamp)", s[engine::kStatBridgeDriftSource]);
        CHECK(std::fabs(s[engine::kStatBridgeDrift] - 60.0f) < 8.0f, "deriva stimata %.1f ppm (vera 60)", s[engine::kStatBridgeDrift]);
        CHECK(s[engine::kStatBridgeSplices] == 0.0f, "%.0f tagli", s[engine::kStatBridgeSplices]);
        CHECK(r.clicks == 0, "%d scatti a regime", r.clicks);
        eng->stop();
    }

    // 4. buffer automatico: un grappolo di xrun -> un burst in più (non tre); con il buffer fisso non cambia nulla;
    //    una scelta fatta a motore acceso la applica il thread audio
    {
        gSim = Sim{};
        auto eng = std::make_unique<AudioEngine>();
        quietChain(*eng);
        CHECK(eng->start(usbConfig()).empty(), "avvio");
        runFor(2.0);
        gSim.xruns += 1;
        runFor(0.05);
        gSim.xruns += 2; // stesso grappolo
        runFor(0.1);
        auto s = stats(*eng);
        CHECK(s[engine::kStatBufferFrames] == 288.0f && s[engine::kStatBufferRaises] == 1.0f, "dopo il grappolo: %.0f frame, %.0f aumenti",
              s[engine::kStatBufferFrames], s[engine::kStatBufferRaises]);
        runFor(1.0);
        gSim.xruns += 1; // un altro più tardi
        runFor(0.2);
        s = stats(*eng);
        CHECK(s[engine::kStatBufferFrames] == 384.0f && s[engine::kStatBufferRaises] == 2.0f, "secondo grappolo: %.0f frame",
              s[engine::kStatBufferFrames]);
        eng->setBufferBursts(1); // l'utente sceglie 1 burst fisso
        runFor(0.2);
        gSim.xruns += 5;
        runFor(1.0);
        s = stats(*eng);
        CHECK(s[engine::kStatBufferFrames] == 96.0f && s[engine::kStatBufferAuto] == 0.0f, "fisso a 1: %.0f frame", s[engine::kStatBufferFrames]);
        eng->stop();
        // xrun nel primo secondo (assestamento): non contano
        gSim = Sim{};
        CHECK(eng->start(usbConfig()).empty(), "riavvio");
        runFor(0.3);
        gSim.xruns += 3;
        runFor(1.5);
        CHECK(stats(*eng)[engine::kStatBufferRaises] == 0.0f, "xrun all'avvio contati");
        eng->stop();
    }

    // 5. «Latenza minima» accesa a motore acceso: buffer automatico da 1 burst, margine d'ingresso 0, nessun buco
    {
        gSim = Sim{};
        auto eng = std::make_unique<AudioEngine>();
        quietChain(*eng);
        CHECK(eng->start(usbConfig()).empty(), "avvio");
        runFor(2.0);
        eng->setMinLatency(true);
        runFor(4.0);
        auto s = stats(*eng);
        CHECK(s[engine::kStatBufferFrames] == 96.0f, "buffer %.0f frame (atteso 1 burst)", s[engine::kStatBufferFrames]);
        CHECK(s[engine::kStatBridgeMargin] == 0.0f, "margine %.0f", s[engine::kStatBridgeMargin]);
        CHECK(s[engine::kStatInputUnderruns] == 0.0f, "%.0f buchi", s[engine::kStatInputUnderruns]);
        eng->stop();
        eng->setMinLatency(false);
    }

    // 6. scheda a 4 canali con la chitarra su IN3; poi una scheda a 2 canali con IN3 chiesto: ripiego su IN2
    {
        gSim = Sim{};
        gSim.card.maxInChannels = 4;
        gSim.card.signalChannel = 2;
        auto eng = std::make_unique<AudioEngine>();
        quietChain(*eng);
        engine::EngineConfig c = usbConfig();
        c.inputChannelCount = 4;
        c.inputChannel = 2;
        CHECK(eng->start(c).empty(), "avvio a 4 canali");
        runFor(3.0);
        auto s = stats(*eng);
        float pk[8];
        eng->takeChannelPeaks(pk, 8);
        CHECK(s[engine::kStatInputChannels] == 4.0f && s[engine::kStatInputChannelUsed] == 2.0f, "%.0f canali, uso %.0f",
              s[engine::kStatInputChannels], s[engine::kStatInputChannelUsed]);
        CHECK(pk[2] > 0.49f && pk[0] < 0.02f, "picchi %.3f %.3f %.3f %.3f", pk[0], pk[1], pk[2], pk[3]);
        CHECK(s[engine::kStatOutputPeak] > 0.3f, "uscita %.3f: il canale della chitarra non arriva", s[engine::kStatOutputPeak]);
        eng->stop();
        gSim.card.maxInChannels = 2;
        CHECK(eng->start(c).empty(), "avvio con canali che mancano");
        runFor(0.5);
        s = stats(*eng);
        CHECK(s[engine::kStatInputChannels] == 2.0f && s[engine::kStatInputChannelUsed] == 1.0f, "%.0f canali, uso %.0f",
              s[engine::kStatInputChannels], s[engine::kStatInputChannelUsed]);
        eng->stop();
    }

    // 7. ingresso muto (sistema che silenzia l'app, scheda che manda zeri): lo si vede dalle statistiche
    {
        gSim = Sim{};
        gSim.card.silent = true;
        auto eng = std::make_unique<AudioEngine>();
        CHECK(eng->start(usbConfig()).empty(), "avvio");
        runFor(4.0);
        auto s = stats(*eng);
        CHECK(s[engine::kStatInputSignal] == 0.0f && s[engine::kStatInputZeroMs] > 3900.0f, "segnale %.0f, zero %.0f ms",
              s[engine::kStatInputSignal], s[engine::kStatInputZeroMs]);
        eng->stop();
    }

    // 8. scheda staccata durante il suono: la callback si ferma e lo stato dice «scollegato»
    {
        gSim = Sim{};
        auto eng = std::make_unique<AudioEngine>();
        CHECK(eng->start(usbConfig()).empty(), "avvio");
        runFor(1.0);
        gSim.disconnectInput = true;
        const Run r = runFor(0.5);
        CHECK(r.last == oboe::DataCallbackResult::Stop, "la callback non si è fermata");
        CHECK(stats(*eng)[engine::kStatState] == 2.0f, "stato %.0f (atteso 2)", stats(*eng)[engine::kStatState]);
        eng->stop();
    }

    // 9. frequenza che la scheda non ha: i tentativi a frequenza fissa falliscono, parte quello «frequenza della scheda»
    {
        gSim = Sim{};
        gSim.card.rates = {48000};
        auto eng = std::make_unique<AudioEngine>();
        engine::EngineConfig c = usbConfig(44100);
        const std::string err = eng->start(c);
        CHECK(err.empty(), "avvio: %s", err.c_str());
        CHECK(stats(*eng)[engine::kStatSampleRate] == 48000.0f, "frequenza %.0f", stats(*eng)[engine::kStatSampleRate]);
        CHECK(stats(*eng)[engine::kStatAttempt] == 6.0f, "tentativo %.0f (atteso 6)", stats(*eng)[engine::kStatAttempt]);
        eng->stop();
    }

    // 10. S24 + H4n o Tascam a 44,1 kHz scelti a mano: la scheda resta a 48 kHz e Android convertirebbe (il gracchiare).
    //     Il motore riapre gli stream a 48 kHz, lavora a 44,1 e converte lui: la nota resta 440 Hz, niente scatti né buchi.
    {
        gSim = Sim{};
        gSim.card.hwRateOut = gSim.card.hwRateIn = 48000;
        auto eng = std::make_unique<AudioEngine>();
        quietChain(*eng);
        engine::EngineConfig c = usbConfig(44100);
        c.fixedRate = true;
        const std::string err = eng->start(c);
        CHECK(err.empty(), "avvio: %s", err.c_str());
        auto s = stats(*eng);
        CHECK(s[engine::kStatSampleRate] == 44100.0f, "motore a %.0f Hz (atteso 44100)", s[engine::kStatSampleRate]);
        CHECK(s[engine::kStatOutStreamRate] == 48000.0f && s[engine::kStatInStreamRate] == 48000.0f,
              "stream a %.0f/%.0f Hz (attesi 48000: niente conversione di Android)", s[engine::kStatOutStreamRate], s[engine::kStatInStreamRate]);
        CHECK(s[engine::kStatOutHwRate] == 48000.0f && s[engine::kStatFramesPerBurst] == 96.0f, "hardware %.0f Hz, burst %.0f",
              s[engine::kStatOutHwRate], s[engine::kStatFramesPerBurst]);
        CHECK(s[engine::kStatAttempt] == 1.0f, "tentativo %.0f (atteso 1: esclusivo)", s[engine::kStatAttempt]);
        runFor(2.0);
        gSim.capturing = true;
        const Run r = runFor(8.0, 0.3);
        gSim.capturing = false;
        s = stats(*eng);
        double hz = 0.0;
        float pk = 0.0f;
        toneOf(gSim.capture, 0, 48000.0, hz, pk);
        CHECK(std::fabs(hz - 440.0) < 0.05, "nota in uscita %.3f Hz (attesi 440: altrimenti la conversione sbaglia il passo)", hz);
        CHECK(pk > 0.48f && pk < 0.52f, "picco in uscita %.3f (atteso 0,5)", pk);
        CHECK(r.clicks == 0, "%d scatti a regime con la conversione", r.clicks);
        CHECK(s[engine::kStatInputUnderruns] == 0.0f && s[engine::kStatBridgeSplices] == 0.0f, "%.0f buchi, %.0f tagli",
              s[engine::kStatInputUnderruns], s[engine::kStatBridgeSplices]);
        CHECK(s[engine::kStatInputFlow] > 97.0f && s[engine::kStatInputFlow] < 103.0f, "flusso %.1f %%", s[engine::kStatInputFlow]);
        CHECK(std::fabs(s[engine::kStatBridgeDrift]) < 5.0f, "deriva %.1f ppm (nessuna: stessa scheda)", s[engine::kStatBridgeDrift]);
        CHECK(s[engine::kStatLatencyMs] > 3.0f && s[engine::kStatLatencyMs] < 16.0f, "latenza stimata %.1f ms", s[engine::kStatLatencyMs]);
        float pks[8];
        eng->takeChannelPeaks(pks, 8);
        CHECK(pks[0] > 0.49f && pks[0] < 0.51f, "meter IN1 %.3f", pks[0]);
        eng->stop();
        const auto sr = eng->signalReport();
        CHECK(sr.rawJumps == 0 && sr.diJumps == 0 && sr.engineJumps == 0 && sr.outJumps == 0 && sr.nonFinite == 0 && sr.over == 0,
              "con la conversione: salti %lld/%lld/%lld/%lld, non validi %lld, oltre 0 dBFS %lld (attesi tutti 0)",
              (long long)sr.rawJumps, (long long)sr.diJumps, (long long)sr.engineJumps, (long long)sr.outJumps,
              (long long)sr.nonFinite, (long long)sr.over);
    }

    // 11. stessa scheda, frequenza «Auto»: il motore segue la scheda (48 kHz), nessuna conversione, copia identica
    {
        gSim = Sim{};
        gSim.card.hwRateOut = gSim.card.hwRateIn = 48000;
        auto eng = std::make_unique<AudioEngine>();
        quietChain(*eng);
        CHECK(eng->start(usbConfig(44100)).empty(), "avvio");
        runFor(3.0);
        auto s = stats(*eng);
        CHECK(s[engine::kStatSampleRate] == 48000.0f && s[engine::kStatOutStreamRate] == 48000.0f, "motore %.0f Hz, scheda %.0f Hz",
              s[engine::kStatSampleRate], s[engine::kStatOutStreamRate]);
        CHECK(s[engine::kStatBridgeState] == 1.0f, "ponte in stato %.0f (atteso: copia identica)", s[engine::kStatBridgeState]);
        eng->stop();
    }

    // 12. Android che non dice la frequenza vera (prima di Android 14): come prima, lo stream resta a quella chiesta
    {
        gSim = Sim{};
        gSim.card.hwRateOut = gSim.card.hwRateIn = 48000;
        gSim.card.reportsHw = false;
        auto eng = std::make_unique<AudioEngine>();
        quietChain(*eng);
        engine::EngineConfig c = usbConfig(44100);
        c.fixedRate = true;
        CHECK(eng->start(c).empty(), "avvio");
        auto s = stats(*eng);
        CHECK(s[engine::kStatSampleRate] == 44100.0f && s[engine::kStatOutStreamRate] == 44100.0f && s[engine::kStatOutHwRate] == 0.0f,
              "motore %.0f Hz, stream %.0f Hz, hardware %.0f", s[engine::kStatSampleRate], s[engine::kStatOutStreamRate], s[engine::kStatOutHwRate]);
        eng->stop();
    }

    // 13. ingresso e uscita a frequenze diverse (prima: «frequenze diverse», tentativo scartato): l'ingresso si converte
    {
        gSim = Sim{};
        gSim.card.hwRateIn = 44100; // es. l'ingresso di un'altra scheda, fermo a 44,1 kHz
        auto eng = std::make_unique<AudioEngine>();
        quietChain(*eng);
        CHECK(eng->start(usbConfig(48000)).empty(), "avvio");
        auto s = stats(*eng);
        CHECK(s[engine::kStatSampleRate] == 48000.0f && s[engine::kStatInStreamRate] == 44100.0f && s[engine::kStatAttempt] == 1.0f,
              "motore %.0f Hz, ingresso %.0f Hz, tentativo %.0f", s[engine::kStatSampleRate], s[engine::kStatInStreamRate], s[engine::kStatAttempt]);
        runFor(2.0);
        gSim.capturing = true;
        const Run r = runFor(6.0, 0.3);
        gSim.capturing = false;
        double hz = 0.0;
        float pk = 0.0f;
        toneOf(gSim.capture, 0, 48000.0, hz, pk);
        s = stats(*eng);
        CHECK(std::fabs(hz - 440.0) < 0.05 && pk > 0.48f && pk < 0.52f, "nota %.3f Hz, picco %.3f", hz, pk);
        CHECK(r.clicks == 0 && s[engine::kStatInputUnderruns] == 0.0f, "%d scatti, %.0f buchi", r.clicks, s[engine::kStatInputUnderruns]);
        eng->stop();
    }

    // 14. conversione e clock separati insieme (+80 ppm): deriva misurata dai timestamp, niente buchi in 30 s
    {
        gSim = Sim{};
        gSim.card.hwRateOut = gSim.card.hwRateIn = 48000;
        gSim.card.ppmIn = 80.0;
        auto eng = std::make_unique<AudioEngine>();
        quietChain(*eng);
        engine::EngineConfig c = usbConfig(44100);
        c.fixedRate = true;
        CHECK(eng->start(c).empty(), "avvio");
        runFor(10.0, 0.3);
        const Run r = runFor(20.0, 0.3, 13);
        auto s = stats(*eng);
        CHECK(s[engine::kStatBridgeDriftSource] == 2.0f && std::fabs(s[engine::kStatBridgeDrift] - 80.0f) < 8.0f,
              "deriva %.1f ppm (vera 80), fonte %.0f", s[engine::kStatBridgeDrift], s[engine::kStatBridgeDriftSource]);
        CHECK(s[engine::kStatInputUnderruns] == 0.0f && r.clicks == 0, "%.0f buchi, %d scatti", s[engine::kStatInputUnderruns], r.clicks);
        eng->stop();
        // anche con la deriva compensata (interpolatore del ponte attivo) il controllo del segnale non vede salti
        const auto sr = eng->signalReport();
        CHECK(sr.diJumps == 0 && sr.engineJumps == 0 && sr.outJumps == 0, "deriva compensata: salti %lld/%lld/%lld (attesi 0)",
              (long long)sr.diJumps, (long long)sr.engineJumps, (long long)sr.outJumps);
    }

    // 15. controllo del segnale: scatti veri nell'ingresso della scheda (uno ogni 100 ms) si contano in tutti e quattro i
    //     punti, a 48 kHz e a 44,1 kHz con la conversione; nel registro la riga «Segnale» a fine sessione
    for (int rate : {48000, 44100}) {
        gSim = Sim{};
        gSim.card.hwRateOut = gSim.card.hwRateIn = 48000;
        gSim.card.glitchEvery = 4800;
        auto eng = std::make_unique<AudioEngine>();
        quietChain(*eng);
        engine::EngineConfig c = usbConfig(rate);
        c.fixedRate = true;
        CHECK(eng->start(c).empty(), "avvio a %d Hz", rate);
        runFor(10.0, 0.3);
        eng->stop();
        const auto sr = eng->signalReport();
        // ~100 scatti in 10 s; il ponte parte dopo la prova della scorta, quindi qualcuno in meno dopo l'ingresso
        CHECK(sr.rawJumps >= 95 && sr.rawJumps <= 101, "%d Hz: ingresso %lld salti (attesi ~100)", rate, (long long)sr.rawJumps);
        CHECK(sr.diJumps >= 90 && sr.diJumps <= sr.rawJumps, "%d Hz: chitarra nel motore %lld salti", rate, (long long)sr.diJumps);
        CHECK(sr.engineJumps >= 90 && sr.outJumps >= 90 && sr.outJumps <= sr.rawJumps, "%d Hz: uscita del motore %lld, verso la scheda %lld",
              rate, (long long)sr.engineJumps, (long long)sr.outJumps);
        CHECK(diag::dump().find("Segnale (salti al minuto)") != std::string::npos, "%d Hz: riga «Segnale» nel registro", rate);
    }

    // ---------------- scheda USB col driver dell'app (Tascam US-20x20 simulata: 20+20 canali, feedback sbagliato) ----------------
    struct UsbRun {
        std::vector<float> out; // canale 1 dell'uscita, come l'ha ricevuto la scheda
        std::vector<float> s;
        std::string err, status;
        float pk[8] = {};
    };
    auto usbRun = [&](int rate, int channel, double seconds, int64_t unplugAtUf, AudioEngine& eng) {
        UsbRun r;
        fake::Config fc;
        fc.clockRates = {44100, 48000, 88200, 96000, 176400, 192000};
        fc.ppm = 30;
        fc.feedbackPpm = 240; // come la scheda vera: col driver dell'app il feedback non conta
        fc.sineHz = 440.0;
        fc.sineChannel = channel;
        fc.holdAtUf = 4000; // il tempo simulato aspetta la fine di start()
        fc.freezeAtUf = static_cast<int64_t>(seconds * 8000) + 64;
        fc.unplugAtUf = unplugAtUf;
        const auto desc = fakeusb::tascamReal();
        auto* dev = new fake::Device(desc, fc);
        r.err = eng.usbOpen(std::unique_ptr<usbaudio::UsbTransport>(dev), desc.data(), desc.size(), nullptr);
        if (!r.err.empty()) return r;
        engine::EngineConfig c;
        c.usbDirect = true;
        c.sampleRate = rate;
        c.inputChannel = channel;
        r.err = eng.start(c);
        dev->release();
        if (!r.err.empty()) return r;
        dev->waitUntil(static_cast<int64_t>(seconds * 8000), 60000);
        for (int i = 0; i < 200 && dev->unplugged() && stats(eng)[engine::kStatState] != 2.0f; ++i)
            std::this_thread::sleep_for(std::chrono::milliseconds(10));
        r.s = stats(eng);
        r.status = eng.usbStatusText();
        eng.takeChannelPeaks(r.pk, 8);
        eng.stop();
        for (int v : dev->out0) r.out.push_back(static_cast<float>(v) / 1024.0f); // prima di usbClose: dev è del motore
        return r;
    };
    auto clicksAfter = [](const std::vector<float>& x, size_t from) {
        int n = 0;
        for (size_t i = std::max<size_t>(from, 2); i < x.size(); ++i)
            if (std::fabs(x[i] - 2.0f * x[i - 1] + x[i - 2]) > 0.02f) ++n;
        return n;
    };
    auto firstSound = [](const std::vector<float>& x) {
        size_t i = 0;
        while (i < x.size() && x[i] == 0.0f) ++i;
        return i;
    };
    {
        auto eng = std::make_unique<AudioEngine>();
        quietChain(*eng);
        engine::EngineConfig c;
        c.usbDirect = true;
        CHECK(!eng->start(c).empty(), "senza usbOpen l'avvio USB deve fallire");
        CHECK(eng->usbInfoJson().find("\"open\":false") != std::string::npos, "info senza scheda: %s", eng->usbInfoJson().c_str());

        const UsbRun r = usbRun(48000, 0, 6.0, -1, *eng);
        CHECK(r.err.empty(), "avvio col driver USB: %s", r.err.c_str());
        if (r.err.empty()) {
            const auto& s = r.s;
            CHECK(s[engine::kStatState] == 1.0f && s[engine::kStatUsbDirect] == 1.0f, "stato %.0f, driver USB %.0f", s[engine::kStatState],
                  s[engine::kStatUsbDirect]);
            CHECK(s[engine::kStatUsbStartErrno] == 0.0f, "avvio riuscito: errno %.0f", s[engine::kStatUsbStartErrno]);
            CHECK(s[engine::kStatSampleRate] == 48000.0f && s[engine::kStatInputChannels] == 20.0f, "%.0f Hz, %.0f canali",
                  s[engine::kStatSampleRate], s[engine::kStatInputChannels]);
            CHECK(s[engine::kStatXRuns] == 0.0f, "%.0f buchi o pacchetti persi", s[engine::kStatXRuns]);
            CHECK(s[engine::kStatLatencyMs] > 4.0f && s[engine::kStatLatencyMs] < 10.0f, "latenza USB %.1f ms", s[engine::kStatLatencyMs]);
            CHECK(s[engine::kStatInputSignal] == 1.0f && s[engine::kStatInputFlow] == 100.0f && s[engine::kStatInputZeroMs] < 1.0f,
                  "segnale %.0f, flusso %.0f, zero %.0f ms", s[engine::kStatInputSignal], s[engine::kStatInputFlow], s[engine::kStatInputZeroMs]);
            CHECK(r.pk[0] > 0.49f && r.pk[0] < 0.51f && r.pk[1] < 0.01f, "picchi IN1 %.3f, IN2 %.3f", r.pk[0], r.pk[1]);
            CHECK(r.status.find("in funzione") != std::string::npos, "stato a parole: %s", r.status.c_str());
            const size_t from = firstSound(r.out) + 4800; // dopo la dissolvenza d'avvio
            double hz = 0.0;
            float pk = 0.0f;
            toneOf(r.out, from, 48000.0, hz, pk);
            CHECK(std::fabs(hz - 440.0) < 0.05, "nota sulla scheda %.3f Hz (attesi 440)", hz);
            CHECK(pk > 0.48f && pk < 0.52f, "picco sulla scheda %.3f (atteso 0,5)", pk);
            CHECK(r.out.size() > 48000 * 5, "solo %zu campioni arrivati alla scheda", r.out.size());
            CHECK(clicksAfter(r.out, firstSound(r.out) + 960) == 0, "%d scatti verso la scheda", clicksAfter(r.out, firstSound(r.out) + 960));
            const auto sr = eng->signalReport();
            CHECK(sr.rawJumps == 0 && sr.diJumps == 0 && sr.engineJumps == 0 && sr.outJumps == 0 && sr.nonFinite == 0,
                  "salti %lld/%lld/%lld/%lld", (long long)sr.rawJumps, (long long)sr.diJumps, (long long)sr.engineJumps, (long long)sr.outJumps);
            CHECK(sr.framesMin == 48 && sr.framesMax <= 49, "callback da %d a %d frame (attesi 48: un URB da 1 ms)", sr.framesMin, sr.framesMax);
            const auto after = stats(*eng);
            CHECK(after[engine::kStatState] == 0.0f && after[engine::kStatUsbDirect] == 0.0f, "dopo l'arresto stato %.0f, USB %.0f",
                  after[engine::kStatState], after[engine::kStatUsbDirect]);
        }
        eng->usbClose();
        CHECK(eng->usbInfoJson().find("\"open\":false") != std::string::npos, "dopo usbClose: %s", eng->usbInfoJson().c_str());
        CHECK(diag::dump().find("Avviato col driver USB dell'app") != std::string::npos, "registro del motore");
        CHECK(diag::dump().find("USB: Avviato a 48000 Hz") != std::string::npos, "registro del driver nel registro del motore");
    }
    {
        // chitarra su IN3 a 44,1 kHz
        auto eng = std::make_unique<AudioEngine>();
        quietChain(*eng);
        const UsbRun r = usbRun(44100, 2, 4.0, -1, *eng);
        CHECK(r.err.empty(), "avvio USB a 44,1 kHz: %s", r.err.c_str());
        if (r.err.empty()) {
            CHECK(r.s[engine::kStatSampleRate] == 44100.0f && r.s[engine::kStatXRuns] == 0.0f, "%.0f Hz, %.0f buchi", r.s[engine::kStatSampleRate],
                  r.s[engine::kStatXRuns]);
            CHECK(r.pk[2] > 0.49f && r.pk[0] < 0.01f, "picchi IN3 %.3f, IN1 %.3f", r.pk[2], r.pk[0]);
            double hz = 0.0;
            float pk = 0.0f;
            toneOf(r.out, firstSound(r.out) + 4410, 44100.0, hz, pk);
            CHECK(std::fabs(hz - 440.0) < 0.05 && pk > 0.48f && pk < 0.52f, "IN3 sulla scheda: %.3f Hz, picco %.3f", hz, pk);
        }
        eng->usbClose();
    }
    {
        // Zoom H4n impostata a 44,1 kHz dal suo menu: accetta 48 kHz ma manda 44,1 (rapporto del telefono, 8/11/2026). Il
        // driver lo vede nei primi pacchetti e il motore riparte a 44,1: nota giusta, accordatore e IR alla frequenza vera
        auto eng = std::make_unique<AudioEngine>();
        quietChain(*eng);
        fake::Config fc;
        fc.highSpeed = false;
        fc.fixedRate = 44100;
        fc.ppm = 20;
        fc.sineHz = 440.0;
        // niente attesa del tempo simulato (holdAtUf): l'avvio fa due giri, il secondo deve trovare il tempo che corre
        fc.freezeAtUf = 60 * 8000 + 64;
        const auto desc = fakeusb::h4nLike(true);
        auto* dev = new fake::Device(desc, fc);
        CHECK(eng->usbOpen(std::unique_ptr<usbaudio::UsbTransport>(dev), desc.data(), desc.size(), nullptr).empty(), "apertura H4n");
        engine::EngineConfig c;
        c.usbDirect = true;
        c.sampleRate = 48000;
        const std::string err = eng->start(c);
        dev->release();
        CHECK(err.empty(), "H4n a 44,1 con 48 chiesti: avvio %s", err.c_str());
        if (err.empty()) {
            dev->waitUntil(8 * 8000, 60000);
            const auto s = stats(*eng);
            CHECK(s[engine::kStatSampleRate] == 44100.0f && s[engine::kStatState] == 1.0f, "motore a %.0f Hz (attesi 44100), stato %.0f",
                  s[engine::kStatSampleRate], s[engine::kStatState]);
            const std::string st = eng->usbStatusText();
            CHECK(st.find("misurata 4410") != std::string::npos, "stato USB con la frequenza misurata: %s", st.c_str());
            CHECK(st.find("Thread USB: ") != std::string::npos && st.find("Core del telefono: ") != std::string::npos,
                  "stato USB con il thread e i core: %s", st.c_str());
            CHECK(st.find("Arrivi dell'ingresso (URB da ") != std::string::npos && st.find("Arrivi dell'uscita (URB da ") != std::string::npos &&
                      st.find("Pacchetti d'ingresso: ") != std::string::npos,
                  "stato USB con gli arrivi degli URB e la forma dei pacchetti: %s", st.c_str());
            CHECK(st.find("Primi buchi d'uscita") == std::string::npos, "nessun buco, nessun elenco dei buchi");
            eng->stop();
            std::vector<float> out;
            for (int v : dev->out0) out.push_back(static_cast<float>(v) / 1024.0f);
            double hz = 0.0;
            float pk = 0.0f;
            toneOf(out, out.size() > 2 * 44100 ? out.size() - 2 * 44100 : 0, 44100.0, hz, pk); // gli ultimi 2 s: secondo giro
            CHECK(std::fabs(hz - 440.0) < 0.05 && pk > 0.48f && pk < 0.52f, "H4n: nota sulla scheda %.3f Hz, picco %.3f", hz, pk);
        }
        CHECK(diag::dump().find("riparto a 44100 Hz") != std::string::npos, "il registro dice perché riparte a 44,1 kHz");
        eng->usbClose();
    }
    {
        // ritardi degli URB (come il tablet Teclast con la Scarlett, 15/11/2026): il telefono "si blocca" per qualche
        // millisecondo ogni tanto. Il simulatore non riproduce il ritardo del solo ingresso (quello che vuota la scorta sul tablet):
        // l'elenco dei buchi si prova solo se capitano
        auto eng = std::make_unique<AudioEngine>();
        quietChain(*eng);
        fake::Config fc;
        fc.stallEvery = 40;
        fc.stallUf = 32; // 4 ms
        fc.freezeAtUf = 60 * 8000 + 64;
        const auto desc = fakeusb::tascamLike(true);
        auto* dev = new fake::Device(desc, fc);
        CHECK(eng->usbOpen(std::unique_ptr<usbaudio::UsbTransport>(dev), desc.data(), desc.size(), nullptr).empty(), "apertura Tascam (ritardi)");
        engine::EngineConfig c;
        c.usbDirect = true;
        c.sampleRate = 48000;
        c.usbUrbMicros = 1000;
        c.usbUrbCount = 4;
        const std::string err = eng->start(c);
        dev->release();
        CHECK(err.empty(), "avvio con ritardi: %s", err.c_str());
        if (err.empty()) {
            dev->waitUntil(8 * 8000, 60000);
            const std::string st = eng->usbStatusText();
            // il tempo della scheda simulata è virtuale: gli intervalli in tempo reale non dicono nulla, qui si controlla solo che
            // le righe ci siano e che, se il simulatore causa dei buchi, l'elenco li descriva
            CHECK(st.find("Arrivi dell'ingresso (URB da ") != std::string::npos && st.find("Pacchetti d'ingresso: ") != std::string::npos,
                  "righe degli arrivi: %s", st.c_str());
            eng->stop();
            const std::string log = diag::dump();
            CHECK(log.find("Arrivi dell'ingresso (URB da ") != std::string::npos, "il registro all'arresto ha gli arrivi");
            CHECK(log.find("Primo URB d'ingresso (") != std::string::npos, "il registro ha il primo URB d'ingresso");
            if (log.find("buchi d'uscita 0,") == std::string::npos)
                CHECK(log.find("Primi buchi d'uscita (secondo: scorta prima/frame mancanti") != std::string::npos,
                      "con buchi d'uscita il registro li elenca");
        }
        eng->usbClose();
    }
    {
        // tablet (SM-X205) con la Tascam: il controller USB rifiuta la coda da 12 URB con ENOSPC (rapporto del 9/11/2026).
        // Il motore riprova con 8, poi 6, e ricorda il limite: il secondo avvio parte al primo colpo
        auto eng = std::make_unique<AudioEngine>();
        quietChain(*eng);
        fake::Config fc;
        fc.maxQueuedUrbs = 6;
        fc.freezeAtUf = 100000LL * 8000; // largo: a PC carico il primo avvio arrivava alla fine e il secondo trovava la scheda ferma
        const auto desc = fakeusb::tascamLike(true);
        auto* dev = new fake::Device(desc, fc);
        CHECK(eng->usbOpen(std::unique_ptr<usbaudio::UsbTransport>(dev), desc.data(), desc.size(), nullptr).empty(), "apertura Tascam");
        engine::EngineConfig c;
        c.usbDirect = true;
        c.sampleRate = 48000;
        c.usbUrbMicros = 1000;
        c.usbUrbCount = 12;
        const std::string err = eng->start(c);
        dev->release();
        CHECK(err.empty(), "coda da 12 con limite a 6: avvio %s", err.c_str());
        const std::string log = diag::dump();
        CHECK(log.find("rifiuta 12 URB in coda") != std::string::npos && log.find("riprovo con 8") != std::string::npos &&
                  log.find("rifiuta 8 URB in coda") != std::string::npos && log.find("riprovo con 6") != std::string::npos,
              "il registro dice i tentativi 12 -> 8 -> 6");
        if (err.empty()) {
            dev->waitUntil(4 * 8000, 60000);
            CHECK(stats(*eng)[engine::kStatState] == 1.0f, "dopo i tentativi il motore gira");
            eng->stop();
            dev->release();
            const std::string again = eng->start(c);
            CHECK(again.empty(), "secondo avvio: %s", again.c_str());
            CHECK(diag::dump().rfind("riprovo con") == log.rfind("riprovo con"), "secondo avvio senza nuovi tentativi");
            eng->stop();
        }
        eng->usbClose();
    }
    {
        // controller USB che non ha memoria per un endpoint da più di 600 byte (musb: la riserva secondo il pacchetto
        // massimo dell'endpoint): il formato a 24 bit della scheda (1040 byte) è rifiutato con ENOSPC, quello a 16 bit
        // (520 byte) passa. Il motore riprova col formato più piccolo e lo ricorda
        auto eng = std::make_unique<AudioEngine>();
        quietChain(*eng);
        fake::Config fc;
        fc.maxEndpointPacket = 600;
        fc.freezeAtUf = 60 * 8000 + 64;
        const auto desc = fakeusb::tascamLike(true);
        auto* dev = new fake::Device(desc, fc);
        CHECK(eng->usbOpen(std::unique_ptr<usbaudio::UsbTransport>(dev), desc.data(), desc.size(), nullptr).empty(), "apertura Tascam (2)");
        engine::EngineConfig c;
        c.usbDirect = true;
        c.sampleRate = 48000;
        c.usbUrbMicros = 1000;
        c.usbUrbCount = 4;
        const std::string err = eng->start(c);
        dev->release();
        CHECK(err.empty(), "endpoint da 1040 byte rifiutato: avvio %s", err.c_str());
        CHECK(diag::dump().find("riprovo col formato più piccolo") != std::string::npos, "il registro dice che prova il formato più piccolo");
        if (err.empty()) {
            dev->waitUntil(4 * 8000, 60000);
            CHECK(stats(*eng)[engine::kStatState] == 1.0f, "col formato più piccolo il motore gira");
            CHECK(dev->altOf(1) == 2 && dev->altOf(2) == 2, "formato attivo: alt %d in ingresso e %d in uscita invece di 2", dev->altOf(1), dev->altOf(2));
            eng->stop();
        }
        eng->usbClose();
    }
    {
        // come il Galaxy Tab A8 con la Tascam vera: tutti i formati hanno endpoint da 1024 byte, nessuno passa. Dopo i
        // tentativi resta il messaggio chiaro, e il motore è spento (non «acceso» senza flusso)
        auto eng = std::make_unique<AudioEngine>();
        quietChain(*eng);
        fake::Config fc;
        fc.maxEndpointPacket = 600;
        fc.freezeAtUf = 60 * 8000 + 64;
        const auto desc = fakeusb::tascamReal();
        auto* dev = new fake::Device(desc, fc);
        CHECK(eng->usbOpen(std::unique_ptr<usbaudio::UsbTransport>(dev), desc.data(), desc.size(), nullptr).empty(), "apertura Tascam (3)");
        engine::EngineConfig c;
        c.usbDirect = true;
        c.sampleRate = 48000;
        c.usbUrbMicros = 8000; // il caso peggiore per il numero di tentativi (coda e URB da accorciare più volte)
        c.usbUrbCount = 32;
        const std::string err = eng->start(c);
        dev->release();
        CHECK(err.find("potrebbe non essere compatibile") != std::string::npos, "messaggio per il controller che non regge la scheda: %s", err.c_str());
        const auto s = stats(*eng);
        CHECK(s[engine::kStatState] == 0.0f && s[engine::kStatUsbDirect] == 0.0f, "dopo l'avvio fallito il motore è spento");
        // uscita pulita: l'app sa che è mancato lo spazio (ripiego su Android), interfacce a riposo, nessun flusso
        CHECK(s[engine::kStatUsbStartErrno] == static_cast<float>(ENOSPC), "errno dell'avvio %.0f invece di ENOSPC", s[engine::kStatUsbStartErrno]);
        CHECK(dev->altOf(1) == 0 && dev->altOf(2) == 0, "dopo l'ENOSPC interfacce a riposo: alt %d e %d", dev->altOf(1), dev->altOf(2));
        CHECK(dev->out0.empty() && dev->capturedFrames == 0, "dopo l'ENOSPC nessun dato è passato (%zu frame d'uscita)", dev->out0.size());
        CHECK(eng->usbStatusText().find("in funzione") == std::string::npos, "stato USB: %s", eng->usbStatusText().c_str());
        eng->usbClose();
    }
    {
        // cuffia USB con l'uscita a 44,1/48 kHz e il microfono solo a 16 kHz: il driver dell'app lavora su un clock solo,
        // senza conversioni, quindi non può usarla. Lo dice all'apertura: la scheda resta al driver di Android
        auto eng = std::make_unique<AudioEngine>();
        const auto desc = fakeusb::headsetLike({44100, 48000}, {16000});
        fake::Config fc;
        fc.highSpeed = false;
        const std::string err = eng->usbOpen(std::make_unique<fake::Device>(desc, fc), desc.data(), desc.size(), nullptr);
        CHECK(err.find("frequenza in comune") != std::string::npos, "cuffia col microfono a 16 kHz: %s", err.c_str());
        CHECK(eng->usbInfoJson().find("\"open\":false") != std::string::npos, "la scheda non resta aperta: %s", eng->usbInfoJson().c_str());
    }
    {
        // cuffia USB a 48 kHz: microfono mono (la chitarra su IN1), uscita stereo
        auto eng = std::make_unique<AudioEngine>();
        quietChain(*eng);
        const auto desc = fakeusb::headsetLike({44100, 48000}, {48000});
        fake::Config fc;
        fc.highSpeed = false;
        fc.sineHz = 440.0;
        fc.freezeAtUf = 60 * 8000 + 64;
        auto* dev = new fake::Device(desc, fc);
        CHECK(eng->usbOpen(std::unique_ptr<usbaudio::UsbTransport>(dev), desc.data(), desc.size(), nullptr).empty(), "apertura della cuffia");
        engine::EngineConfig c;
        c.usbDirect = true;
        c.sampleRate = 48000;
        c.inputChannel = 3; // scelta rimasta da un'altra scheda: la cuffia ha un canale solo
        const std::string err = eng->start(c);
        CHECK(err.empty(), "cuffia a 48 kHz: avvio %s", err.c_str());
        if (err.empty()) {
            dev->waitUntil(3 * 8000, 60000);
            const auto s = stats(*eng);
            CHECK(s[engine::kStatState] == 1.0f && s[engine::kStatInputChannels] == 1.0f, "cuffia: in funzione con %g canali d'ingresso", s[engine::kStatInputChannels]);
            CHECK(s[engine::kStatInputSignal] == 1.0f, "cuffia: il microfono arriva al motore");
            eng->stop();
        }
        eng->usbClose();
    }
    {
        // Teclast P40HD + Scarlett 6i6 (15/11): il controller del tablet salta un microframe d'ingresso ogni ~250 e la scheda
        // mette quell'audio nel pacchetto dopo. Prima: 1-2 buchi al secondo, 16 pacchetti stimati per buco. Ora la nota deve
        // arrivare alla scheda pulita, senza buchi né scatti, e la scheda deve ricevere esattamente i frame che manda
        auto eng = std::make_unique<AudioEngine>();
        quietChain(*eng);
        fake::Config fc;
        fc.capSkipEvery = 250;
        fc.sineHz = 440.0;
        fc.sineChannel = 0;
        fc.holdAtUf = 4000;
        fc.freezeAtUf = 8 * 8000 + 64;
        const auto desc = fakeusb::scarlettLike();
        auto* dev = new fake::Device(desc, fc);
        CHECK(eng->usbOpen(std::unique_ptr<usbaudio::UsbTransport>(dev), desc.data(), desc.size(), nullptr).empty(), "apertura Scarlett");
        engine::EngineConfig c;
        c.usbDirect = true;
        c.sampleRate = 48000;
        const std::string err = eng->start(c);
        dev->release();
        CHECK(err.empty(), "Scarlett con microframe saltati: avvio %s", err.c_str());
        if (err.empty()) {
            dev->waitUntil(8 * 8000, 60000);
            const auto s = stats(*eng);
            const std::string status = eng->usbStatusText();
            eng->stop();
            std::vector<float> out;
            for (int v : dev->out0) out.push_back(static_cast<float>(v) / 1024.0f);
            CHECK(s[engine::kStatState] == 1.0f && s[engine::kStatXRuns] == 0.0f, "Scarlett: stato %.0f, buchi o pacchetti persi %.0f",
                  s[engine::kStatState], s[engine::kStatXRuns]);
            const size_t from = firstSound(out) + 4800;
            double hz = 0.0;
            float pk = 0.0f;
            toneOf(out, from, 48000.0, hz, pk);
            CHECK(std::fabs(hz - 440.0) < 0.05 && pk > 0.48f && pk < 0.52f, "Scarlett: nota sulla scheda %.3f Hz, picco %.3f", hz, pk);
            CHECK(clicksAfter(out, firstSound(out) + 960) == 0, "Scarlett: %d scatti verso la scheda", clicksAfter(out, firstSound(out) + 960));
            CHECK(dev->levelMax - dev->levelMin < 16.0, "Scarlett: scorta della scheda variata di %.1f frame (frame in più o in meno)",
                  dev->levelMax - dev->levelMin);
            CHECK(status.find("pacchetti d'ingresso doppi abbinati") != std::string::npos, "Scarlett: il rapporto lo dice: %s", status.c_str());
        }
        eng->usbClose();
    }
    {
        // Teclast + Scarlett, 14 e 15/11: al primo avvio tutti i pacchetti d'ingresso saltati (EXDEV). Il motore deve partire
        // al primo comando (il driver riattiva l'interfaccia da solo), senza i 3 s d'attesa e senza l'errore all'utente
        auto eng = std::make_unique<AudioEngine>();
        quietChain(*eng);
        fake::Config fc;
        fc.capExdevActivations = 1;
        fc.freezeAtUf = 600 * 8000; // tempo simulato libero: i due avvii del driver devono vederlo correre...
        fc.pacedUfPerMs = 100;      // ...ma non più di 12,5 volte quello vero, anche col PC carico
        const auto desc = fakeusb::scarlettLike();
        auto* dev = new fake::Device(desc, fc);
        CHECK(eng->usbOpen(std::unique_ptr<usbaudio::UsbTransport>(dev), desc.data(), desc.size(), nullptr).empty(), "apertura Scarlett (EXDEV)");
        engine::EngineConfig c;
        c.usbDirect = true;
        c.sampleRate = 48000;
        const auto t0 = std::chrono::steady_clock::now();
        const std::string err = eng->start(c);
        const double ms = std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now() - t0).count();
        CHECK(err.empty(), "EXDEV al primo avvio: %s", err.c_str());
        CHECK(ms < 2500.0, "EXDEV al primo avvio: avvio in %.0f ms", ms);
        if (err.empty()) {
            CHECK(stats(*eng)[engine::kStatState] == 1.0f, "EXDEV al primo avvio: in funzione");
            eng->stop();
        }
        CHECK(diag::dump().find("riattivo l'interfaccia") != std::string::npos, "EXDEV al primo avvio: il registro lo dice");
        eng->usbClose();
    }
    {
        // EXDEV che non passa nemmeno riattivando l'interfaccia: messaggio chiaro, motore spento, errno per l'app
        auto eng = std::make_unique<AudioEngine>();
        quietChain(*eng);
        fake::Config fc;
        fc.capExdevActivations = 100;
        fc.freezeAtUf = 600 * 8000;
        fc.pacedUfPerMs = 100;
        const auto desc = fakeusb::scarlettLike();
        auto* dev = new fake::Device(desc, fc);
        CHECK(eng->usbOpen(std::unique_ptr<usbaudio::UsbTransport>(dev), desc.data(), desc.size(), nullptr).empty(), "apertura Scarlett (EXDEV sempre)");
        engine::EngineConfig c;
        c.usbDirect = true;
        c.sampleRate = 48000;
        const std::string err = eng->start(c);
        const auto s = stats(*eng);
        CHECK(err.find("non riceve l'audio dalla scheda") != std::string::npos && err.find("EXDEV") != std::string::npos,
              "EXDEV sempre: messaggio %s", err.c_str());
        CHECK(s[engine::kStatState] == 0.0f && s[engine::kStatUsbStartErrno] == static_cast<float>(EXDEV), "EXDEV sempre: stato %.0f, errno %.0f",
              s[engine::kStatState], s[engine::kStatUsbStartErrno]);
        CHECK(dev->altOf(1) == 0 && dev->altOf(2) == 0, "EXDEV sempre: interfacce a riposo");
        eng->usbClose();
    }
    {
        // la scheda passa a 44,1 kHz dal suo pannello a motore acceso (a 48 kHz): il driver interrompe il flusso (stato 2,
        // l'app riparte come per una scheda staccata) e il nuovo avvio parte a 44,1 kHz, con catena e accordatore giusti
        auto eng = std::make_unique<AudioEngine>();
        quietChain(*eng);
        fake::Config fc;
        fc.clockRates = {44100, 48000, 88200, 96000, 176400, 192000};
        fc.rateChangeAtUf = 16000;
        fc.rateChangeTo = 44100;
        fc.holdAtUf = 4000;
        fc.freezeAtUf = 600 * 8000;
        const auto desc = fakeusb::tascamReal();
        auto* dev = new fake::Device(desc, fc);
        CHECK(eng->usbOpen(std::unique_ptr<usbaudio::UsbTransport>(dev), desc.data(), desc.size(), nullptr).empty(), "apertura Tascam (frequenza)");
        engine::EngineConfig c;
        c.usbDirect = true;
        c.sampleRate = 48000;
        std::string err = eng->start(c);
        dev->release();
        CHECK(err.empty() && stats(*eng)[engine::kStatSampleRate] == 48000.0f, "frequenza cambiata: avvio a 48 kHz %s", err.c_str());
        bool interrupted = false;
        for (int i = 0; i < 600 && !interrupted && err.empty(); ++i) {
            std::this_thread::sleep_for(std::chrono::milliseconds(20));
            interrupted = stats(*eng)[engine::kStatState] == 2.0f;
        }
        CHECK(interrupted, "frequenza cambiata dalla scheda: stato 2");
        eng->stop();
        CHECK(diag::dump().find("passata a 44100 Hz") != std::string::npos, "frequenza cambiata: il registro lo dice");
        err = eng->start(c); // come fa l'app dopo lo stato 2
        CHECK(err.empty() && stats(*eng)[engine::kStatSampleRate] == 44100.0f, "frequenza cambiata: nuovo avvio a %.0f Hz %s",
              stats(*eng)[engine::kStatSampleRate], err.c_str());
        eng->stop();
        eng->usbClose();
    }
    {
        // la scheda smette di mandare audio a 2 s (frequenza cambiata dal suo pannello, clock esterno perso): dopo 3 s
        // senza ingresso il motore non resta «acceso ma muto», va in stato 2 e l'app lo tratta come una scheda staccata
        auto eng = std::make_unique<AudioEngine>();
        quietChain(*eng);
        fake::Config fc;
        fc.clockRates = {44100, 48000, 88200, 96000, 176400, 192000};
        fc.captureStopAtUf = 16000;
        fc.holdAtUf = 4000; // il tempo simulato aspetta la fine di start(): con il PC carico correrebbe oltre i 5 s prima
        fc.freezeAtUf = 60 * 8000 + 64;
        const auto desc = fakeusb::tascamReal();
        auto* dev = new fake::Device(desc, fc);
        CHECK(eng->usbOpen(std::unique_ptr<usbaudio::UsbTransport>(dev), desc.data(), desc.size(), nullptr).empty(), "apertura Tascam (4)");
        engine::EngineConfig c;
        c.usbDirect = true;
        c.sampleRate = 48000;
        const std::string err = eng->start(c);
        dev->release();
        CHECK(err.empty(), "ingresso che si ferma: avvio %s", err.c_str());
        if (err.empty()) {
            bool interrupted = false;
            for (int i = 0; i < 600 && !interrupted; ++i) {
                std::this_thread::sleep_for(std::chrono::milliseconds(50));
                interrupted = stats(*eng)[engine::kStatState] == 2.0f;
            }
            CHECK(interrupted, "ingresso fermo: stato 2 (a %lld microframe)", static_cast<long long>(dev->now()));
            eng->stop();
            CHECK(diag::dump().find("ha smesso di mandare audio") != std::string::npos, "il registro dice perché");
        }
        eng->usbClose();
    }
    {
        // scheda staccata a 2 s: stato 2 (l'app riparte), arresto e chiusura senza blocchi, poi il percorso Oboe come prima
        auto eng = std::make_unique<AudioEngine>();
        quietChain(*eng);
        const UsbRun r = usbRun(48000, 0, 3.0, 16000, *eng);
        CHECK(r.err.empty(), "avvio USB: %s", r.err.c_str());
        CHECK(r.s.size() == engine::kNumStats && r.s[engine::kStatState] == 2.0f, "scheda staccata: stato %.0f (atteso 2)",
              r.s.empty() ? -1.0f : r.s[engine::kStatState]);
        eng->usbClose();
        gSim = Sim{};
        CHECK(eng->start(usbConfig()).empty(), "dopo la scheda col driver dell'app, avvio con Oboe");
        runFor(1.0);
        const auto s = stats(*eng);
        CHECK(s[engine::kStatState] == 1.0f && s[engine::kStatUsbDirect] == 0.0f && s[engine::kStatAttempt] == 1.0f,
              "Oboe: stato %.0f, USB %.0f, tentativo %.0f", s[engine::kStatState], s[engine::kStatUsbDirect], s[engine::kStatAttempt]);
        eng->stop();
    }


    // Interruzioni del flusso USB (§7z45) col motore vero: coda che si allunga da sola e si vede nelle statistiche, niente
    // riallineamenti mentre si registra (take o loop station), coda ricordata ai riavvii, riepilogo per il registro dell'app
    {
        auto eng = std::make_unique<AudioEngine>();
        quietChain(*eng);
        const auto desc = fakeusb::h4Real();
        card::Config cc;
        cc.pauses = {{3, 5.2}, {10, 12}, {30, 12}};
        cc.endS = 600;
        auto* dev = new card::Device(desc, cc);
        CHECK(eng->usbOpen(std::unique_ptr<usbaudio::UsbTransport>(dev), desc.data(), desc.size(), nullptr).empty(), "apertura H4");
        CHECK(eng->takeUsbSession().empty(), "nessuna sessione da raccontare");
        engine::EngineConfig c;
        c.usbDirect = true;
        c.sampleRate = 48000;
        c.usbUrbMicros = 1000;
        c.usbUrbCount = 4;
        std::string err = eng->start(c);
        CHECK(err.empty(), "avvio: %s", err.c_str());
        CHECK(dev->runTo(2.9), "fino alla prima pausa");
        auto s = stats(*eng);
        CHECK(s[engine::kStatUsbInterruptions] == 0.0f && s[engine::kStatUsbQueueMs] == 4.0f && s[engine::kStatBufferFrames] == 192.0f, "coda %.0f ms, buffer %.0f",
              s[engine::kStatUsbQueueMs], s[engine::kStatBufferFrames]);
        const float lat0 = s[engine::kStatLatencyMs], path0 = s[engine::kStatUsbPathFrames];
        // pausa di 5,2 ms mentre si suona: interruzione di 3 ms, scheda riallineata, coda allungata
        CHECK(dev->runTo(4), "dopo la prima pausa");
        s = stats(*eng);
        CHECK(s[engine::kStatState] == 1.0f && s[engine::kStatUsbInterruptions] == 1.0f && s[engine::kStatUsbRealigns] == 1.0f, "stato %.0f, %.0f interruzioni, %.0f riallineamenti",
              s[engine::kStatState], s[engine::kStatUsbInterruptions], s[engine::kStatUsbRealigns]);
        const float queue = s[engine::kStatUsbQueueMs];
        CHECK(queue > 6.0f && queue < 10.0f && s[engine::kStatUsbQueueStartMs] == 4.0f, "coda %.0f ms", queue);
        CHECK(s[engine::kStatBufferFrames] == queue * 48 && s[engine::kStatUsbPathFrames] - path0 == (queue - 4) * 48, "buffer %.0f frame, percorso %.0f -> %.0f",
              s[engine::kStatBufferFrames], path0, s[engine::kStatUsbPathFrames]);
        CHECK(std::fabs(s[engine::kStatLatencyMs] - lat0 - (queue - 4)) < 1.1f, "latenza %.1f -> %.1f", lat0, s[engine::kStatLatencyMs]);
        CHECK(s[engine::kStatXRuns] >= 1.0f && s[engine::kStatUsbRealignMs] > 5.0f && s[engine::kStatUsbLongestGapMs] > 2.0f, "xrun %.0f, riallineata in %.0f ms",
              s[engine::kStatXRuns], s[engine::kStatUsbRealignMs]);
        CHECK(eng->takeUsbSession().empty(), "sessione ancora in corso");
        // registrazione in corso: la pausa di 12 ms sposta la latenza (si vede) ma niente buchi in più nella take
        const std::string wav = "/tmp/engine_tests_usb_take.wav";
        err = eng->recStart("", wav, "", false);
        CHECK(err.empty(), "registrazione: %s", err.c_str());
        CHECK(dev->runTo(20), "durante la registrazione");
        s = stats(*eng);
        CHECK(s[engine::kStatUsbInterruptions] == 2.0f && s[engine::kStatUsbRealigns] == 1.0f && s[engine::kStatUsbQueueMs] == queue, "%.0f interruzioni, %.0f riallineamenti, coda %.0f",
              s[engine::kStatUsbInterruptions], s[engine::kStatUsbRealigns], s[engine::kStatUsbQueueMs]);
        CHECK(s[engine::kStatLatencyMs] > lat0 + queue - 4 + 2, "latenza mostrata %.1f ms", s[engine::kStatLatencyMs]);
        CHECK(eng->usbStatusText().find("da riallineare") != std::string::npos, "stato: %s", eng->usbStatusText().c_str());
        eng->recStop();
        std::remove(wav.c_str());
        CHECK(dev->runTo(24), "dopo la registrazione");
        s = stats(*eng);
        CHECK(s[engine::kStatUsbRealigns] == 2.0f && s[engine::kStatUsbQueueMs] > queue, "finita la registrazione si riallinea (%.0f), coda %.0f ms", s[engine::kStatUsbRealigns],
              s[engine::kStatUsbQueueMs]);
        // loop station: mentre registra il giro niente buchi in più
        auto& ls = eng->loopStation();
        ls.setSettings(0, false, 100, 4, false, false, 0);
        ls.setOpen(true);
        double st[engine::kNumLoopStationState] = {};
        const double recState = static_cast<double>(static_cast<int>(engine::LoopStation::kRec));
        for (int i = 0; i < 200 && st[engine::kLsState] != recState; ++i) { // i blocchi di memoria li prepara un altro thread
            if (i % 20 == 0) ls.command(engine::LoopStation::kCmdRecPlay, 0);
            dev->runTo(24.1 + i * 0.02);
            std::this_thread::sleep_for(std::chrono::milliseconds(5));
            ls.getState(st, engine::kNumLoopStationState);
        }
        CHECK(st[engine::kLsState] == recState, "loop station in registrazione (stato %.0f)", st[engine::kLsState]);
        CHECK(dev->runTo(36), "durante il giro");
        s = stats(*eng);
        const float full = s[engine::kStatUsbQueueMs];
        CHECK(s[engine::kStatUsbRealigns] == 2.0f, "niente riallineamenti durante il giro (%.0f)", s[engine::kStatUsbRealigns]);
        ls.command(engine::LoopStation::kCmdFinish, 0);
        CHECK(dev->runTo(41), "giro chiuso");
        s = stats(*eng);
        CHECK(s[engine::kStatUsbRealigns] == (s[engine::kStatUsbInterruptions] >= 3.0f ? 3.0f : 2.0f), "poi sì: %.0f riallineamenti, %.0f interruzioni, coda %.0f", s[engine::kStatUsbRealigns],
              s[engine::kStatUsbInterruptions], full);
        ls.command(engine::LoopStation::kCmdClear, 0);
        const float last = s[engine::kStatUsbQueueMs];
        eng->stop();
        const std::string told = eng->takeUsbSession();
        CHECK(told.find("0:40, 48000 Hz, coda 4 -> ") != std::string::npos && told.find("interruzioni") != std::string::npos, "riepilogo: %s", told.c_str());
        CHECK(eng->takeUsbSession().empty(), "il riepilogo si dà una volta sola");
        // riavvio (frequenza, canale): la coda resta quella a cui era arrivata; con una scelta nuova del buffer vale la scelta
        dev->runFor(2);
        err = eng->start(c);
        CHECK(err.empty() && stats(*eng)[engine::kStatUsbQueueMs] == last, "riavvio con coda di %.0f ms invece di %.0f (%s)", stats(*eng)[engine::kStatUsbQueueMs], last, err.c_str());
        eng->stop();
        dev->runFor(2);
        err = eng->start(c);
        CHECK(err.empty() && stats(*eng)[engine::kStatUsbQueueMs] == last, "anche al secondo riavvio: %.0f ms", stats(*eng)[engine::kStatUsbQueueMs]);
        eng->stop();
        c.usbKeepQueue = false;
        dev->runFor(2);
        err = eng->start(c);
        CHECK(err.empty() && stats(*eng)[engine::kStatUsbQueueMs] == 4.0f, "scelta dell'utente: %.0f ms", stats(*eng)[engine::kStatUsbQueueMs]);
        eng->stop();
        eng->usbClose();
    }
    // Scatola nera (§7z46): ogni sessione lascia un file con gli eventi del driver, il registro del motore, i blocchi e i numeri
    {
        const std::string dir = "/tmp/engine_tests_scatola";
        std::filesystem::remove_all(dir);
        auto files = [&] {
            std::vector<std::string> v;
            if (std::filesystem::exists(dir))
                for (const auto& e : std::filesystem::directory_iterator(dir)) v.push_back(e.path().string());
            std::sort(v.begin(), v.end());
            return v;
        };
        auto text = [](const std::string& path) {
            std::ifstream f(path);
            return std::string(std::istreambuf_iterator<char>(f), {});
        };
        auto eng = std::make_unique<AudioEngine>();
        quietChain(*eng);
        eng->setParam(engine::kDelayOn, 1.0f);
        eng->setBoxDir(dir);
        const auto desc = fakeusb::h4Real();
        card::Config cc;
        cc.pauses = {{3, 2.6}, {5, 12}};
        cc.endS = 600;
        auto* dev = new card::Device(desc, cc);
        CHECK(eng->usbOpen(std::unique_ptr<usbaudio::UsbTransport>(dev), desc.data(), desc.size(), nullptr).empty(), "apertura per la scatola nera");
        CHECK(files().empty(), "a motore spento non scrive");
        eng->boxNote("persa");
        engine::EngineConfig c;
        c.usbDirect = true;
        c.sampleRate = 48000;
        c.usbUrbMicros = 1000;
        c.usbUrbCount = 4;
        CHECK(eng->start(c).empty(), "avvio con la scatola nera");
        CHECK(dev->runTo(8), "8 secondi");
        eng->setParam(engine::kDelayOn, 0.0f);
        eng->setParam(engine::kDelayOn, 0.0f); // già spento: niente riga
        eng->setParam(engine::fx2Param(engine::kReverbOn), 1.0f);
        eng->setParam(engine::kMasterDb, -3.0f); // non è un interruttore
        eng->boxNote("midi CC 0 = 127\nsu due righe");
        diag::log("[app] una nota qualsiasi");
        std::this_thread::sleep_for(std::chrono::milliseconds(2300)); // scrive mentre si suona: non serve arrestare
        CHECK(files().size() == 1 && text(files()[0]).find(" e midi CC 0 = 127 su due righe\n") != std::string::npos, "scritta mentre si suona");
        eng->stop();
        const auto v = files();
        const std::string t = v.size() == 1 ? text(v[0]) : std::string();
        CHECK(v.size() == 1, "%zu file", v.size());
        for (const char* want : {"# scatola nera 1 · ", "# driver USB dell'app · scheda 1686:", " Hz · coda 4 URB da 1.00 ms\n", "0.0 K 48000 u1.000 q4 s", " P 3.", " P 13.", " I i ", " S b q4>",
                                 " R ", "\n", " b accesi: ", " delay", " b delay 0\n", " b riverbero2 1\n", "una nota qualsiasi\n", "Avvio col driver USB dell'app", "Arresto richiesto", " F 0\n",
                                 " m cpu ", " coda 6.0 ", " int 2 rial 1 "})
            CHECK(t.find(want) != std::string::npos, "manca «%s» in:\n%s", want, t.c_str());
        CHECK(t.find("persa") == std::string::npos && t.find(" b delay 0") == t.rfind(" b delay 0"), "niente doppioni né righe di prima");
        eng->boxNote("persa");
        // un altro avvio, un altro file (o lo stesso, se è nello stesso secondo); il motore distrutto da acceso lo chiude
        dev->runFor(2);
        CHECK(eng->start(c).empty(), "secondo avvio con la scatola nera");
        eng.reset();
        std::string all;
        for (const auto& f : files()) all += text(f);
        size_t starts = 0;
        for (size_t at = all.find("# scatola nera 1"); at != std::string::npos; at = all.find("# scatola nera 1", at + 1)) ++starts;
        CHECK(starts == 2 && all.find("persa") == std::string::npos && all.rfind(" F 0\n") != std::string::npos, "%zu sessioni", starts);

        // da sola: le sessioni vecchie si cancellano, un file non cresce senza fine e quello che conta resta
        std::filesystem::remove_all(dir);
        std::filesystem::create_directory(dir);
        for (int i = 0; i < 60; ++i) {
            char name[64];
            std::snprintf(name, sizeof name, "%s/20200101-0000%02d.txt", dir.c_str(), i);
            std::ofstream(name) << "vecchia\n";
        }
        std::ofstream(dir + "/altro.bin") << "non si tocca";
        engine::BlackBox box;
        int samples = 0;
        bool ended = false;
        box.note('e', "senza sessione");
        box.setDir(dir);
        timespec ts{};
        clock_gettime(CLOCK_MONOTONIC, &ts);
        const int64_t now = ts.tv_sec * 1000000000LL + ts.tv_nsec;
        box.begin(now, "prova", [&](std::string& out, double, bool last) {
            ++samples;
            // ~350 KB al secondo di pause, poi altrettanto di note dell'app
            for (int i = 0; !last && i < 12000; ++i) out += samples == 1 ? "1.0 P 5.21 a 7>4 w4.90 r2.10\n" : "1.0 e midi CC 11 = 64 (canale 1)\n";
            if (last) out += "2.0 F 0\n";
            ended = last;
        });
        std::this_thread::sleep_for(std::chrono::milliseconds(3200));
        box.note('S', "in fondo");
        box.end();
        box.note('S', "dopo");
        const auto kept = files();
        CHECK(ended && samples >= 3 && kept.size() == static_cast<size_t>(engine::BlackBox::kMaxFiles) + 1, "%d letture, %zu file tenuti", samples, kept.size());
        CHECK(kept.back().find("altro.bin") != std::string::npos && kept.front().find("000021") != std::string::npos, "tenute le più recenti: da %s", kept.front().c_str());
        const std::string big = text(kept[kept.size() - 2]);
        constexpr size_t kNotesEnd = engine::BlackBox::kMaxFile + engine::BlackBox::kMaxFile / 2;
        CHECK(big.size() > kNotesEnd && big.size() < kNotesEnd + 1000, "%zu byte", big.size());
        CHECK(big.find("in fondo") != std::string::npos && big.find("2.0 F 0") != std::string::npos && big.find("dopo") == std::string::npos, "la fine c'è");
        std::filesystem::remove_all(dir);
    }
    {
        // il flusso si ferma da solo con la scheda ancora collegata: stato 2, e il registro dell'app saprà perché
        auto eng = std::make_unique<AudioEngine>();
        quietChain(*eng);
        const auto desc = fakeusb::h4Real();
        card::Config cc;
        cc.pauses = {{3, 12}};
        for (int i = 3; i < 20; ++i) cc.altErrno[i] = EPIPE;
        cc.endS = 600;
        auto* dev = new card::Device(desc, cc);
        CHECK(eng->usbOpen(std::unique_ptr<usbaudio::UsbTransport>(dev), desc.data(), desc.size(), nullptr).empty(), "apertura H4 (2)");
        engine::EngineConfig c;
        c.usbDirect = true;
        c.sampleRate = 48000;
        CHECK(eng->start(c).empty(), "avvio (2)");
        dev->release();
        for (int i = 0; i < 500 && stats(*eng)[engine::kStatState] != 2.0f; ++i) std::this_thread::sleep_for(std::chrono::milliseconds(10));
        const auto s = stats(*eng);
        CHECK(s[engine::kStatState] == 2.0f && s[engine::kStatUsbUnplugged] == 0.0f, "stato %.0f, staccata %.0f", s[engine::kStatState], s[engine::kStatUsbUnplugged]);
        eng->stop();
        const std::string told = eng->takeUsbSession();
        CHECK(told.find("si è fermata da sola") != std::string::npos && told.find("EPIPE") != std::string::npos, "riepilogo: %s", told.c_str());
        eng->usbClose();
    }

    // IR col motore acceso: caricamento, «seconda botta» tolta, selettore di lunghezza cambiato mentre suona (anche senza
    // modello caricato: la IR si adotta comunque e il comando non resta in attesa), nessuno scatto in uscita
    {
        gSim = Sim{};
        auto eng = std::make_unique<AudioEngine>();
        quietChain(*eng);
        CHECK(eng->start(usbConfig()).empty(), "avvio per le IR");
        // cassa sintetica (48 kHz, 700 ms) con una risposta isolata a 400 ms dopo il silenzio, come le Fender difettose
        std::vector<float> ir(33600, 0.0f);
        {
            std::mt19937 g(3); std::normal_distribution<float> d(0, 1);
            for (size_t i = 0; i < 9600; ++i) ir[i] = d(g) * std::exp(-static_cast<float>(i) / 700.0f);
            ir[0] += 3.0f;
            for (size_t i = 0; i < 4800; ++i) ir[19200 + i] = 0.004f * d(g) * std::exp(-static_cast<float>(i) / 1500.0f);
        }
        const auto wav = floatWav(ir, 48000);
        std::atomic<bool> done{false};
        std::atomic<int> clicks{0};
        std::thread audio([&] { while (!done.load()) clicks += runFor(0.05).clicks; });
        auto phase = [&](const char* what) { static int last = 0; const int c = clicks.load(); if (verbose) std::fprintf(stderr, "fase %s: %d scatti\n", what, c - last); last = c; };
        std::this_thread::sleep_for(std::chrono::milliseconds(50)); phase("prima");
        eng->setParam(engine::kIrFxOn, 1.0f);
        eng->setParam(engine::kIrFxMix, 1.0f);
        eng->setParam(engine::kIrFxLevelDb, -12.0f); // il seno da 0,5 nella IR di rumore non deve arrivare al limitatore
        const std::string e0 = eng->loadIr(engine::EffectChain::kIrFxSlot, wav.data(), wav.size());
        phase("carica IR libera");
        std::this_thread::sleep_for(std::chrono::milliseconds(50)); phase("dopo IR libera");
        // da qui si contano gli scatti: la prima IR che compare nel pedale mentre si suona entra come prima (rampa breve)
        const int startClicks = clicks.load();
        const std::string e1 = eng->loadIr(0, wav.data(), wav.size()); // nessun modello nello slot 1
        std::this_thread::sleep_for(std::chrono::milliseconds(50)); phase("carica IR 1");
        CHECK(e0.empty() && e1.empty(), "IR caricate col motore acceso: «%s» «%s»", e0.c_str(), e1.c_str());
        std::string info = eng->irInfoJson(engine::EffectChain::kIrFxSlot);
        CHECK(jsonNum(info, "echoCut") > 0.38 && jsonNum(info, "echoCut") < 0.40 && jsonNum(info, "lengthIndex") == 0.0,
              "seconda botta tolta da %.0f ms (attesa poco prima di 400): %s", jsonNum(info, "echoCut") * 1000, info.c_str());
        eng->setParam(engine::kIrFxLen, 4.0f);
        eng->setParam(engine::kAmp1IrLen, 1.0f);
        const auto t0 = std::chrono::steady_clock::now();
        const bool changed = eng->applyIrLengths();
        const double ms = std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now() - t0).count();
        std::this_thread::sleep_for(std::chrono::milliseconds(50)); phase("lunghezze 1024/8192");
        info = eng->irInfoJson(engine::EffectChain::kIrFxSlot);
        const std::string info1 = eng->irInfoJson(0);
        CHECK(changed && jsonNum(info, "samples") == 1024 && jsonNum(info, "lengthIndex") == 4 && jsonNum(info1, "samples") == 8192,
              "lunghezze cambiate mentre suona in %.0f ms: libera %.0f, dopo il modello %.0f campioni", ms,
              jsonNum(info, "samples"), jsonNum(info1, "samples"));
        CHECK(!eng->applyIrLengths(), "stessa lunghezza: nulla da rifare");
        eng->setParam(engine::kIrFxLen, 0.0f);
        CHECK(eng->applyIrLengths() && jsonNum(eng->irInfoJson(engine::EffectChain::kIrFxSlot), "samples") > 18000,
              "di nuovo naturale: %s", eng->irInfoJson(engine::EffectChain::kIrFxSlot).c_str());
        std::this_thread::sleep_for(std::chrono::milliseconds(50)); phase("di nuovo naturale");
        done.store(true);
        audio.join();
        CHECK(clicks.load() - startClicks == 0, "%d scatti con la IR 1 e i cambi di lunghezza", clicks.load() - startClicks);
        // a motore fermo il selettore vale lo stesso (si applica subito) e al riavvio la IR resta com'è
        eng->stop();
        eng->setParam(engine::kIrFxLen, 2.0f);
        CHECK(eng->applyIrLengths() && jsonNum(eng->irInfoJson(engine::EffectChain::kIrFxSlot), "samples") == 4096, "a motore fermo: 4096");
        CHECK(eng->start(usbConfig()).empty() && jsonNum(eng->irInfoJson(engine::EffectChain::kIrFxSlot), "samples") == 4096, "dopo il riavvio: 4096");
        runFor(0.2);
        eng->stop();
    }

    // 17. Pad (7z21): spento e fuori dalla Board non ascolta; sulla Board sì; FREEZE congela il seno della scheda (uno strato,
    //     al livello della nota × Effetto predefinito, −9 dB dal 3/12, senza scatti); «Svuota» lo toglie; un riavvio del motore
    //     svuota il congelato
    {
        gSim = Sim{};
        auto eng = std::make_unique<AudioEngine>();
        quietChain(*eng);
        CHECK(eng->start(usbConfig()).empty(), "avvio per il Pad");
        runFor(0.5);
        auto s = stats(*eng);
        CHECK(s[engine::kStatPadFlags] == 0.0f && s[engine::kStatPadLayers] == 0.0f, "Pad spento fuori dalla Board: flag %.0f, strati %.0f",
              s[engine::kStatPadFlags], s[engine::kStatPadLayers]);
        eng->setPadOnBoard(true);
        runFor(1.0);
        s = stats(*eng);
        CHECK((static_cast<int>(s[engine::kStatPadFlags]) & 8) != 0 && s[engine::kStatPadLayers] == 0.0f,
              "sulla Board ascolta anche da spento: flag %.0f", s[engine::kStatPadFlags]);
        // FREEZE (Latch) con il pulito a zero: esce solo il congelato del seno a 440 Hz
        eng->setParam(engine::kPadDryDb, -60.0f);
        eng->setParam(engine::kPadOn, 1.0f);
        CHECK(eng->padCommand(1), "comando Latch accettato");
        const Run r1 = runFor(0.5);
        s = stats(*eng);
        CHECK(s[engine::kStatPadLayers] == 1.0f && (static_cast<int>(s[engine::kStatPadFlags]) & 2) != 0,
              "dopo FREEZE: %.0f strati, flag %.0f", s[engine::kStatPadLayers], s[engine::kStatPadFlags]);
        gSim.capture.clear();
        gSim.capturing = true;
        const Run r2 = runFor(1.0);
        gSim.capturing = false;
        double hz = 0; float pk = 0;
        toneOf(gSim.capture, 0, s[engine::kStatSampleRate], hz, pk);
        // Effetto non toccato: il congelato esce al livello della nota (0,5) per il guadagno dell'Effetto predefinito
        const float effDb = engine::kParamDefaults[engine::kPadEffectDb], want = 0.5f * std::pow(10.0f, effDb / 20.0f);
        CHECK(std::fabs(hz - 440.0) < 0.5 && pk > 0.94f * want && pk < 1.06f * want && r1.clicks + r2.clicks == 0,
              "congelato %.2f Hz, picco %.3f (nota 0,5 con Effetto %+.1f dB = %.3f), scatti %d", hz, pk, effDb, want, r1.clicks + r2.clicks);
        // «Svuota» e Pad spento: in mezzo secondo niente più strati, e niente scatti nella dissolvenza
        eng->padCommand(4);
        eng->setParam(engine::kPadOn, 0.0f);
        const Run r3 = runFor(0.5);
        s = stats(*eng);
        CHECK(s[engine::kStatPadLayers] == 0.0f && (static_cast<int>(s[engine::kStatPadFlags]) & 2) == 0 && r3.clicks == 0,
              "dopo «Svuota»: %.0f strati, flag %.0f, scatti %d", s[engine::kStatPadLayers], s[engine::kStatPadFlags], r3.clicks);
        // un riavvio del motore svuota il congelato (lo stato non sopravvive a prepare)
        eng->setParam(engine::kPadOn, 1.0f);
        eng->padCommand(1);
        runFor(0.5);
        CHECK(stats(*eng)[engine::kStatPadLayers] == 1.0f, "di nuovo uno strato");
        eng->stop();
        CHECK(eng->start(usbConfig()).empty(), "riavvio");
        runFor(0.2);
        CHECK(stats(*eng)[engine::kStatPadLayers] == 0.0f, "dopo il riavvio: %.0f strati", stats(*eng)[engine::kStatPadLayers]);
        eng->stop();
    }

    if (verbose) std::fprintf(stderr, "%s\n", diag::dump().c_str());
    if (fails) { std::printf("engine_tests: %d ERRORI\n", fails); return 1; }
    std::printf("engine_tests: tutto ok\n");
    return 0;
}

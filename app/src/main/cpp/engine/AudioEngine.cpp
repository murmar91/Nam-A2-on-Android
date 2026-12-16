#include "AudioEngine.h"

#include <algorithm>
#include <cerrno>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <chrono>
#include <ctime>
#include <iterator>
#include <thread>
#include <unistd.h>

#include <android/log.h>

#include "NAM/get_dsp.h" // nlohmann::json

#include "../rec/Renderer.h"

#if defined(__x86_64__) || defined(__i386__)
#include <xmmintrin.h>
#endif

#include "DiagLog.h"
#include "LatencyPolicy.h"
#include "MmapPolicy.h"

#define LOG_TAG "NamA2Engine"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace engine {

namespace {

/// Denormali -> zero: le code di riverbero/delay e i filtri IIR producono numeri subnormali che su
/// alcune CPU costano 10-100x. Si imposta una volta per thread audio.
inline void enableFlushToZero() noexcept {
#if defined(__aarch64__)
    uint64_t fpcr;
    asm volatile("mrs %0, fpcr" : "=r"(fpcr));
    asm volatile("msr fpcr, %0" ::"r"(fpcr | (1ULL << 24)));
#elif defined(__x86_64__) || defined(__i386__)
    _mm_setcsr(_mm_getcsr() | 0x8040); // FTZ | DAZ
#endif
}

inline int64_t nowNanos() noexcept {
    timespec ts{};
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return static_cast<int64_t>(ts.tv_sec) * 1000000000LL + ts.tv_nsec;
}

} // namespace

// Adattatore: Oboe mantiene uno shared_ptr ai callback, l'engine resta proprietario di sé stesso.
struct AudioEngine::Callbacks : public oboe::AudioStreamDataCallback, public oboe::AudioStreamErrorCallback {
    explicit Callbacks(AudioEngine* e) : engine(e) {}
    oboe::DataCallbackResult onAudioReady(oboe::AudioStream* s, void* data, int32_t frames) override {
        return engine->onAudioReady(s, data, frames);
    }
    void onErrorAfterClose(oboe::AudioStream* s, oboe::Result r) override { engine->onErrorAfterClose(s, r); }
    AudioEngine* engine;
};

// Adattatore per il driver USB dell'app: la callback arriva dal suo thread (in tempo reale se Android lo concede).
struct AudioEngine::UsbCallback final : public usbaudio::AudioCallback {
    explicit UsbCallback(AudioEngine* e) : engine(e) {}
    void onAudio(const float* in, int inCh, float* out, int outCh, int frames) noexcept override {
        engine->onUsbAudio(in, inCh, out, outCh, frames);
    }
    bool mayInterrupt() noexcept override { return engine->usbMayInterrupt(); }
    AudioEngine* engine;
};

AudioEngine::AudioEngine() : mCallbacks(std::make_shared<Callbacks>(this)), mUsbCb(std::make_unique<UsbCallback>(this)) {
    mChain.prepare(mPreparedRate, mParams);
    mPlayer.prepare(mPreparedRate, 4096);
    mMetro.prepare(mPreparedRate);
    mLoopMetro.prepare(mPreparedRate);
    mLoopMetro.set(true, 120.0, 4, true, 0.6f, engine::Metronome::kClick, true);
    mStation.prepare(mPreparedRate);
}

void AudioEngine::playerBegin(double sourceRate) {
    std::lock_guard<std::timed_mutex> lock(mControlMutex); // nessuno start/stop durante lo scambio
    mPlayer.install(std::make_unique<player::TrackBuffer>(sourceRate), mRunning.load());
}

void AudioEngine::playerClear() {
    std::lock_guard<std::timed_mutex> lock(mControlMutex);
    mPlayer.install(nullptr, mRunning.load());
}

AudioEngine::~AudioEngine() {
    stop();
    mUsbDev.reset(); // restituisce la scheda USB ad Android
}

// Modi di apertura provati in ordine. Alcune schede USB (es. Zoom H4n, solo 44,1 kHz) o alcuni telefoni
// rifiutano il percorso esclusivo/MMAP o il preset "VoicePerformance", oppure l'apertura dell'ingresso USB
// sposta il routing e l'uscita appena aperta risulta "Disconnected" all'avvio: si chiude e si riprova.
// Il modo riuscito torna all'app (statistica kStatAttempt), che la volta dopo lo fa provare per primo.
struct AudioEngine::Attempt {
    const char* name;
    oboe::SharingMode sharingOut;
    oboe::SharingMode sharingIn;
    oboe::InputPreset preset;
    bool deviceRate; // true = frequenza scelta da Android (con conversione se serve)
    bool inputFirst; // true = apre e configura prima l'ingresso, poi l'uscita alla stessa frequenza
    bool systemRouting = false; // true = dispositivi "predefiniti": decide Android (come il registratore di sistema)
};

namespace {
using SM = oboe::SharingMode;
using IP = oboe::InputPreset;
// Indici stabili: l'app li ricorda (aggiungere in fondo). 0 e 1 chiedono l'esclusivo (vedi latency::mmapSkipMask).
const AudioEngine::Attempt kAttempts[] = {
    {"esclusivo (MMAP)", SM::Exclusive, SM::Exclusive, IP::VoicePerformance, false, false},
    {"uscita esclusiva, ingresso condiviso", SM::Exclusive, SM::Shared, IP::VoicePerformance, false, false},
    {"condiviso", SM::Shared, SM::Shared, IP::VoicePerformance, false, false},
    {"condiviso, prima l'ingresso", SM::Shared, SM::Shared, IP::VoicePerformance, false, true},
    {"condiviso, preset generico", SM::Shared, SM::Shared, IP::Generic, false, true},
    {"condiviso, frequenza della scheda", SM::Shared, SM::Shared, IP::Generic, true, true},
    {"instradamento di sistema", SM::Shared, SM::Shared, IP::Generic, true, true, true},
    {"instradamento di sistema, prima l'uscita", SM::Shared, SM::Shared, IP::Generic, true, false, true},
};
constexpr int kNumAttempts = static_cast<int>(sizeof(kAttempts) / sizeof(kAttempts[0]));
constexpr int kAttemptExclusive = 0, kAttemptExclusiveOut = 1;
} // namespace

namespace {
/// Azzera la fase di diagnosi all'uscita da un'operazione (anche con return anticipati).
struct StageGuard { ~StageGuard() { diag::setStage(nullptr); } };

/// Frequenza vera della scheda secondo Android (Android 14+), 0 se non la dice.
int32_t hardwareRate(oboe::AudioStream* s) {
    const int32_t h = s ? s->getHardwareSampleRate() : 0;
    return h > 0 ? h : 0;
}

/// Per il registro: " (scheda N Hz: converte Android)" se lo stream non lavora alla frequenza della scheda.
std::string hwNote(oboe::AudioStream* s) {
    const int32_t h = hardwareRate(s);
    if (h <= 0 || h == s->getSampleRate()) return {};
    return " (scheda " + std::to_string(h) + " Hz: converte Android)";
}

std::string busyMessage() {
    const std::string st = diag::stage();
    return "Il motore audio è ancora bloccato nell'operazione precedente" + (st.empty() ? std::string() : " (" + st + ")") +
           ". Chiudi e riapri l'app; se non basta, scollega la scheda e riavvia il telefono. "
           "Salva il rapporto di diagnosi (pagina Audio) e allegalo.";
}
} // namespace

std::string AudioEngine::start(const EngineConfig& cfg) {
    std::unique_lock<std::timed_mutex> lock(mControlMutex, std::defer_lock);
    if (!lock.try_lock_for(std::chrono::seconds(4))) {
        diag::log("Avvio rifiutato: motore occupato %s", diag::stage().c_str());
        return busyMessage();
    }
    if (mRunning.load()) { diag::log("Avvio richiesto ma il motore è già acceso"); return {}; }
    StageGuard guard;
    mBox.end(); // sessione finita da sola senza un arresto
    const uint64_t logMark = diag::count();
    if (cfg.usbDirect) {
        std::string err = startUsb(cfg);
        if (err.empty()) boxBegin(logMark);
        return err;
    }
    diag::log("Avvio richiesto: ingresso id %d (tipo %d), uscita id %d (tipo %d), %d Hz, %d canali (usa il %d), buffer %s",
              cfg.inputDeviceId, cfg.inputDeviceType, cfg.outputDeviceId, cfg.outputDeviceType, cfg.sampleRate, cfg.inputChannelCount,
              cfg.inputChannel + 1, cfg.bufferBursts > 0 ? (std::to_string(cfg.bufferBursts) + " burst").c_str() : "automatico");
    // Android 16+: se la piattaforma dice che l'esclusivo non c'è per questo tipo di scheda, non lo si chiede
    const int policyOut = mmapExclusivePolicy(cfg.outputDeviceType, false);
    const int policyIn = mmapExclusivePolicy(cfg.inputDeviceType, true);
    mPolicyOut = policyOut;
    mPolicyIn = policyIn;
    if (policyOut >= 0 || policyIn >= 0)
        diag::log("Politica MMAP esclusiva della piattaforma: uscita %s, ingresso %s", mmapPolicyName(policyOut), mmapPolicyName(policyIn));
    int order[kNumAttempts];
    const int count = latency::attemptOrder(cfg.firstAttempt, kNumAttempts,
                                            latency::mmapSkipMask(policyOut, policyIn, kAttemptExclusive, kAttemptExclusiveOut), order);
    if (cfg.firstAttempt >= 0 && cfg.firstAttempt < kNumAttempts && count > 0 && order[0] == cfg.firstAttempt)
        diag::log("Primo tentativo: %s (riuscito l'ultima volta con queste schede)", kAttempts[cfg.firstAttempt].name);
    mAttemptUsed = 0;
    std::string report;
    const bool strict = mStrictIn.load() || mStrictOut.load();
    int systemEvents = 0;
    bool lastWasSystem = false, stoppedForSystem = false;
    for (int k = 0; k < count; ++k) {
        const Attempt& at = kAttempts[order[k]];
        if (k > 0) std::this_thread::sleep_for(std::chrono::milliseconds(latency::pauseBeforeNextAttemptMs(lastWasSystem))); // lascia assestare il routing
        diag::log("Tentativo %d: %s", k + 1, at.name);
        const std::string err = startAttempt(cfg, at);
        if (err.empty()) {
            mAttemptUsed = order[k] + 1;
            mStartSystemEvents = systemEvents;
            if (k > 0) LOGI("Avviato al tentativo %d (%s). Precedenti: %s", k + 1, at.name, report.c_str());
            boxBegin(logMark);
            return {};
        }
        LOGE("Tentativo %s fallito: %s", at.name, err.c_str());
        diag::log("  fallito: %s", err.c_str());
        if (!report.empty()) report += "; ";
        report += std::string(at.name) + ": " + err;
        lastWasSystem = latency::isSystemEvent(err);
        if (lastWasSystem) ++systemEvents;
        if (latency::shouldStopStarting(strict, systemEvents)) {
            diag::log("Scheda USB: il sistema audio non risponde, mi fermo dopo %d tentativi", k + 1);
            stoppedForSystem = true;
            break;
        }
    }
    mStartSystemEvents = systemEvents;
    if (stoppedForSystem)
        return std::string(kSystemTag) + " Il sistema audio non riesce ad aprire la scheda USB. Tentativi — " + report;
    diag::log("Avvio non riuscito dopo tutti i tentativi");
    return "Avvio audio non riuscito. Tentativi — " + report;
}

std::string AudioEngine::startAttempt(const EngineConfig& cfg, const Attempt& at) {
    closeStreams();
    mConfig = cfg;
    mDisconnected = false;

    // L'ordine conta: su molte schede USB (e su alcuni Samsung) aprire il secondo stream riconfigura la scheda
    // e "stacca" il primo. Alcuni tentativi aprono quindi prima l'ingresso e poi l'uscita alla sua frequenza.
    auto openOutput = [&](int32_t rate) {
        oboe::AudioStreamBuilder ob;
        ob.setDirection(oboe::Direction::Output)
            ->setPerformanceMode(oboe::PerformanceMode::LowLatency)
            ->setSharingMode(at.sharingOut)
            ->setFormat(oboe::AudioFormat::Float)
            ->setFormatConversionAllowed(true)
            ->setChannelCount(oboe::ChannelCount::Stereo)
            ->setChannelConversionAllowed(true)
            ->setUsage(oboe::Usage::Media)
            ->setContentType(oboe::ContentType::Music)
            ->setDeviceId(at.systemRouting ? oboe::kUnspecified : cfg.outputDeviceId)
            ->setDataCallback(mCallbacks)
            ->setErrorCallback(mCallbacks)
            ->setSampleRateConversionQuality(oboe::SampleRateConversionQuality::None); // mai la conversione di Oboe
        if (rate > 0) ob.setSampleRate(rate); // 0 = frequenza decisa da Android
        diag::setStage("apertura dello stream di uscita");
        const oboe::Result res = ob.openStream(mOutput);
        if (res == oboe::Result::OK)
            diag::log("  uscita aperta: dispositivo %d, %d Hz%s, %d canali, %s, burst %d", mOutput->getDeviceId(), mOutput->getSampleRate(),
                      hwNote(mOutput.get()).c_str(), mOutput->getChannelCount(), oboe::convertToText(mOutput->getSharingMode()),
                      mOutput->getFramesPerBurst());
        else diag::log("  apertura uscita (dispositivo %d, %d Hz): %s", at.systemRouting ? 0 : cfg.outputDeviceId, rate, oboe::convertToText(res));
        return res;
    };
    // Ingresso letto in modo non bloccante dentro la callback di output (full-duplex).
    // Conversione di Oboe: solo dove Android non dice la frequenza vera della scheda (prima di Android 14), come prima.
    // Dove la dice, mai: se la scheda lavora a un'altra frequenza lo stream si riapre a quella e converte il motore.
    auto openInput = [&](int channels, int32_t rate, bool oboeConversion) {
        oboe::AudioStreamBuilder ib;
        ib.setDirection(oboe::Direction::Input)
            ->setPerformanceMode(oboe::PerformanceMode::LowLatency)
            ->setSharingMode(at.sharingIn)
            ->setFormat(oboe::AudioFormat::Float)
            ->setFormatConversionAllowed(true)
            ->setChannelCount(channels)
            ->setChannelConversionAllowed(true)
            ->setSampleRateConversionQuality(oboeConversion ? oboe::SampleRateConversionQuality::Medium
                                                            : oboe::SampleRateConversionQuality::None)
            ->setInputPreset(at.preset)
            ->setDeviceId(at.systemRouting ? oboe::kUnspecified : cfg.inputDeviceId);
        if (rate > 0) ib.setSampleRate(rate);
        diag::setStage("apertura dello stream di ingresso");
        const oboe::Result res = ib.openStream(mInput);
        if (res == oboe::Result::OK)
            diag::log("  ingresso aperto: dispositivo %d, %d Hz%s, %d canali, %s, burst %d", mInput->getDeviceId(), mInput->getSampleRate(),
                      hwNote(mInput.get()).c_str(), mInput->getChannelCount(), oboe::convertToText(mInput->getSharingMode()),
                      mInput->getFramesPerBurst());
        else diag::log("  apertura ingresso (dispositivo %d, %d canali, %d Hz): %s", at.systemRouting ? 0 : cfg.inputDeviceId, channels, rate,
                       oboe::convertToText(res));
        return res;
    };
    // Fino a 8 canali (schede con la chitarra su IN3/IN4...); se la scheda non li accetta: 2, poi 1
    const int wantCh = std::clamp(cfg.inputChannelCount, 1, InputBridge::kMaxChannels);
    auto openInputAnyCh = [&](int32_t rate, bool oboeConversion) {
        oboe::Result res = openInput(wantCh, rate, oboeConversion);
        if (res != oboe::Result::OK && wantCh > 2) res = openInput(2, rate, oboeConversion);
        if (res != oboe::Result::OK && wantCh >= 2) res = openInput(1, rate, oboeConversion);
        return res;
    };
    // Android 14+ dice a che frequenza lavora davvero la scheda. Se lo stream è stato aperto a un'altra (AAudio o Oboe
    // convertirebbero: S24 + H4n a 44,1 kHz, scheda ferma a 48 kHz, suono che gracchia) lo si riapre alla frequenza
    // della scheda: la conversione, se serve, la fa il motore. Se la riapertura non riesce si torna come prima.
    auto reopenOutputAtHardwareRate = [&]() -> oboe::Result {
        const int32_t hw = hardwareRate(mOutput.get());
        const int32_t asked = mOutput->getSampleRate();
        if (hw <= 0 || hw == asked) return oboe::Result::OK;
        diag::log("  la scheda d'uscita lavora a %d Hz: riapro l'uscita a %d Hz (nessuna conversione di Android)", hw, hw);
        mOutput->close();
        mOutput.reset();
        oboe::Result res = openOutput(hw);
        const int32_t hw2 = res == oboe::Result::OK ? hardwareRate(mOutput.get()) : 0;
        if (res == oboe::Result::OK && (hw2 <= 0 || hw2 == mOutput->getSampleRate())) return res;
        if (mOutput) { mOutput->close(); mOutput.reset(); }
        diag::log("  riapertura a %d Hz non riuscita: uscita a %d Hz come prima", hw, asked);
        return openOutput(asked);
    };
    auto reopenInputAtHardwareRate = [&]() -> oboe::Result {
        const int32_t hw = hardwareRate(mInput.get());
        const int32_t asked = mInput->getSampleRate();
        if (hw <= 0 || hw == asked) return oboe::Result::OK;
        const int ch = mInput->getChannelCount();
        diag::log("  la scheda d'ingresso lavora a %d Hz: riapro l'ingresso a %d Hz (nessuna conversione di Android o Oboe)", hw, hw);
        mInput->close();
        mInput.reset();
        oboe::Result res = openInput(ch, hw, false);
        const int32_t hw2 = res == oboe::Result::OK ? hardwareRate(mInput.get()) : 0;
        if (res == oboe::Result::OK && (hw2 <= 0 || hw2 == mInput->getSampleRate())) return res;
        if (mInput) { mInput->close(); mInput.reset(); }
        diag::log("  riapertura a %d Hz non riuscita: ingresso a %d Hz come prima", hw, asked);
        return openInput(ch, asked, true);
    };
    const int32_t wantRate = at.deviceRate ? 0 : cfg.sampleRate;

    oboe::Result r;
    if (at.inputFirst) {
        r = openInputAnyCh(wantRate, true);
        if (r == oboe::Result::OK) r = reopenInputAtHardwareRate();
        if (r != oboe::Result::OK) { closeStreams(); return std::string("apertura ingresso ") + oboe::convertToText(r); }
        r = openOutput(mInput->getSampleRate()); // stessa frequenza dell'ingresso: la scheda resta su un solo clock
        if (r != oboe::Result::OK) r = openOutput(0);
        if (r == oboe::Result::OK) r = reopenOutputAtHardwareRate();
        if (r != oboe::Result::OK) { closeStreams(); return std::string("apertura uscita ") + oboe::convertToText(r); }
    } else {
        r = openOutput(wantRate);
        if (r == oboe::Result::OK) r = reopenOutputAtHardwareRate();
        if (r != oboe::Result::OK) { closeStreams(); return std::string("apertura uscita ") + oboe::convertToText(r); }
        // dove Android dice la frequenza della scheda, l'ingresso si apre senza conversione di Oboe
        r = openInputAnyCh(mOutput->getSampleRate(), hardwareRate(mOutput.get()) <= 0);
        if (r == oboe::Result::OK) r = reopenInputAtHardwareRate();
        if (r != oboe::Result::OK) { closeStreams(); return std::string("apertura ingresso ") + oboe::convertToText(r); }
    }
    // Scheda USB scelta: se il sistema ha aperto un altro dispositivo (di solito il telefono, perché la scheda è sparita
    // dall'elenco) NON si parte: l'utente crederebbe di suonare con la scheda. Vale per ogni tentativo, anche "di sistema".
    if (mStrictOut.load() && cfg.outputDeviceId != 0 && mOutput->getDeviceId() != cfg.outputDeviceId) {
        const std::string e = "dispositivo di uscita diverso da quello scelto (scelto id " + std::to_string(cfg.outputDeviceId) +
                              ", aperto id " + std::to_string(mOutput->getDeviceId()) + ")";
        closeStreams();
        return e;
    }
    if (mStrictIn.load() && cfg.inputDeviceId != 0 && mInput->getDeviceId() != cfg.inputDeviceId) {
        const std::string e = "dispositivo di ingresso diverso da quello scelto (scelto id " + std::to_string(cfg.inputDeviceId) +
                              ", aperto id " + std::to_string(mInput->getDeviceId()) + ")";
        closeStreams();
        return e;
    }
    // Frequenza del motore: quella scelta dall'utente (convertendo noi se la scheda lavora a un'altra), altrimenti quella
    // della scheda. Gli stream restano alla loro frequenza: nessuna conversione di Android o di Oboe nel percorso.
    const int32_t outRate = mOutput->getSampleRate();
    const int32_t inRate = mInput->getSampleRate();
    int32_t sr = (cfg.fixedRate && cfg.sampleRate > 0) ? cfg.sampleRate : outRate;
    if (sr != outRate && (!RateConverter::supported(sr, outRate) || !RateConverter::supported(inRate, sr))) {
        diag::log("  conversione %d <-> %d Hz non gestita: il motore segue la scheda (%d Hz)", sr, outRate, outRate);
        sr = outRate;
    }
    if (!RateConverter::supported(inRate, sr)) {
        const std::string e = "frequenze diverse (ingresso " + std::to_string(inRate) + " Hz, uscita " + std::to_string(outRate) + " Hz)";
        closeStreams();
        return e;
    }
    mOutStreamRate = outRate;
    mInStreamRate = inRate;
    mInvDeviceRate = 1.0f / static_cast<float>(outRate);
    mOutChannels = mOutput->getChannelCount();
    const int32_t burst = mOutput->getFramesPerBurst();
    mOutBurst = std::max(1, burst);
    mInChannels = mInput->getChannelCount();
    mInputChannel = std::clamp(cfg.inputChannel, 0, mInChannels - 1);
    if (mInputChannel != cfg.inputChannel)
        diag::log("  la scheda ha dato %d canali d'ingresso: IN%d non c'è, uso IN%d", mInChannels, cfg.inputChannel + 1, mInputChannel + 1);
    mInputBurst = mInput->getFramesPerBurst();

    // Buffer d'uscita: fisso (scelta dell'utente) o automatico (parte basso e sale da solo con gli xrun)
    const bool minLat = mMinLatency.load();
    const int32_t req = std::max(0, cfg.bufferBursts);
    mBufRequest = req;
    mBufApplied = req;
    mBufMax = latency::autoMaxBursts(mOutput->getBufferCapacityInFrames(), mOutBurst);
    mAutoStart = latency::autoStartBursts(cfg.autoStartBursts, minLat);
    mBufBursts = req > 0 ? req : std::min(mAutoStart, mBufMax);
    {
        auto res = mOutput->setBufferSizeInFrames(mOutBurst * mBufBursts);
        if (!res) diag::log("  buffer di %d burst non accettato: %s", mBufBursts, oboe::convertToText(res.error()));
    }
    mXrunsSeen = 0;
    mFramesOut = 0;
    mFramesAtRaise = 0;
    mBufRaises = 0;

    // ---------------- Pre-allocazioni (mai nella callback) ----------------
    mMaxFrames = std::max({mOutput->getBufferCapacityInFrames(), mInput->getBufferCapacityInFrames(), 4096});
    mInInterleaved.assign(static_cast<size_t>(mMaxFrames) * mInChannels, 0.0f);
    mMono.assign(mMaxFrames, 0.0f);
    mLeft.assign(mMaxFrames, 0.0f);
    mRight.assign(mMaxFrames, 0.0f);
    for (auto* v : {&mSessL, &mSessR, &mReampDi, &mDiRec, &mWetL, &mWetR, &mBaseL, &mBaseR, &mLoopL, &mLoopR}) v->assign(mMaxFrames, 0.0f);
    // conversione fra la frequenza degli stream e quella del motore (spenta se coincidono)
    mInConv.prepare(inRate, sr, 1, mMaxFrames);
    mOutConv.prepare(sr, outRate, 2, mMaxFrames);
    mInMono.assign(mInConv.active() ? mMaxFrames : 0, 0.0f);
    mInConverted.assign(mInConv.active() ? 2 * static_cast<size_t>(mMaxFrames) + 64 : 0, 0.0f);
    mOutL.assign(mOutConv.active() ? mMaxFrames : 0, 0.0f);
    mOutR.assign(mOutConv.active() ? mMaxFrames : 0, 0.0f);

    preparePipeline(sr);

    // Ponte d'ingresso: scorta al minimo che serve (misurata), deriva dei clock compensata, buchi senza scatti
    BridgeSetup bs;
    bs.sampleRate = sr;
    bs.inChannels = mInChannels;
    bs.channel = mInputChannel;
    // blocchi visti dal ponte, alla frequenza del motore (con la conversione: 96 frame a 48 kHz = 88 a 44,1)
    bs.inBurst = inRate == sr ? mInputBurst : static_cast<int>(std::lround(static_cast<double>(mInputBurst) * sr / inRate));
    bs.outBurst = outRate == sr ? mOutBurst : static_cast<int>(std::lround(static_cast<double>(mOutBurst) * sr / outRate));
    bs.maxFrames = mMaxFrames;
    bs.initialMargin = minLat ? -1 : cfg.initialMargin;
    bs.minLatency = minLat;
    mBridge.prepare(bs);
    mInRate.reset();
    mOutRate.reset();

    mHintTried = false;
    mReprime = false;
    mCallbackCounter = 0;
    mFtzEnabled = false;
    mXRuns = 0;
    mCpuLoad = 0.0f;
    // controllo del segnale: ogni punto alla sua frequenza
    mChkRaw.reset(inRate);
    mChkDi.reset(sr);
    mChkEngine.reset(sr);
    mChkOut.reset(outRate);
    mCpuSum = mCpuPeak = 0.0;
    mCpuCount = mCpuOver = 0;
    mCbMin = mCbMax = 0;
    mSig.inXruns.store(-1, std::memory_order_relaxed);
    publishSignal(); // tutto a zero prima che parta il thread audio
    mLatencyMs = 0.0f;
    mOutLatencyMs = -1.0f;
    mInLatencyMs = -1.0f;
    mSampleRate = sr;
    mStatOutRate = outRate;
    mStatInRate = inRate;
    mStatOutHw = hardwareRate(mOutput.get());
    mStatInHw = hardwareRate(mInput.get());
    mFramesPerBurst = burst;
    mBufferFrames = mOutput->getBufferSizeInFrames();
    mExclusive = mOutput->getSharingMode() == oboe::SharingMode::Exclusive &&
                 mInput->getSharingMode() == oboe::SharingMode::Exclusive;
    mMmapOut = oboe::OboeExtensions::isMMapUsed(mOutput.get()) ? 1 : 0;
    mMmapIn = oboe::OboeExtensions::isMMapUsed(mInput.get()) ? 1 : 0;

    // ADPF: sessione nostra (PerfHint), aperta dal thread audio; quella di Oboe resta spenta (due sessioni sullo stesso thread no)
    mOutput->setPerformanceHintEnabled(false);

    mRunning = true; // prima dello start: la callback potrebbe partire subito
    diag::setStage("avvio dello stream di ingresso");
    r = mInput->requestStart();
    const char* stage = "avvio ingresso ";
    if (r == oboe::Result::OK) {
        diag::setStage("avvio dello stream di uscita");
        r = mOutput->requestStart();
        stage = "avvio uscita ";
    }
    if (r != oboe::Result::OK) {
        mRunning = false;
        closeStreams();
        return std::string(stage) + oboe::convertToText(r);
    }
    mActiveOut.store(mOutput.get());
    mActiveIn.store(mInput.get());
    LOGI("Avviato: %d Hz, burst %d/%d, buffer %d, in %d ch (usa %d), out %d ch, esclusivo=%d, mmap %d/%d",
         sr, burst, mInputBurst, mBufferFrames.load(), mInChannels, mInputChannel + 1, mOutChannels, mExclusive.load() ? 1 : 0,
         mMmapOut.load(), mMmapIn.load());
    diag::log("Avviato: %d Hz, burst uscita %d / ingresso %d, buffer %d (%s), ingresso %d canali (usa il %d), uscita %d canali, "
              "esclusivo=%d, MMAP uscita %s / ingresso %s, margine d'ingresso %d frame",
              sr, burst, mInputBurst, mBufferFrames.load(), mBufApplied > 0 ? "fisso" : "automatico", mInChannels, mInputChannel + 1,
              mOutChannels, mExclusive.load() ? 1 : 0, mMmapOut.load() ? "sì" : "no", mMmapIn.load() ? "sì" : "no", mBridge.margin());
    if (mInConv.active() || mOutConv.active())
        diag::log("  motore a %d Hz, scheda a %d Hz (uscita) / %d Hz (ingresso): conversione nel motore", sr, outRate, inRate);
    return {};
}

void AudioEngine::preparePipeline(double sr) {
    // prepare(): alloca/azzera le linee di ritardo e ri-prepara i modelli NAM alla frequenza effettiva (serve mMaxFrames)
    mChain.prepare(sr, mParams);
    mPlayer.prepare(sr, mMaxFrames);
    mMetro.prepare(sr);
    mLoopMetro.prepare(sr);
    mStation.prepare(sr); // un loop registrato a un'altra frequenza si cancella
    mTuner.setSampleRate(sr);
    mSession.setEngineRate(sr);
    mMuteStep = 1.0f / (0.010f * static_cast<float>(sr)); // dissolvenza del mute: 10 ms
    mPreparedRate = sr;
    rebuildIrs(sr);
    mInvSampleRate = 1.0f / static_cast<float>(sr);
}

// =====================================================================================
//                         SCHEDA USB COL DRIVER DELL'APP
// =====================================================================================

void AudioEngine::forwardUsbLog() {
    const std::string text = usbaudio::drainLog();
    size_t pos = 0;
    while (pos < text.size()) {
        size_t end = text.find('\n', pos);
        if (end == std::string::npos) end = text.size();
        if (end > pos) diag::log("USB: %s", text.substr(pos, end - pos).c_str());
        pos = end + 1;
    }
}

std::string AudioEngine::usbOpen(std::unique_ptr<usbaudio::UsbTransport> transport, const uint8_t* descriptors, size_t size,
                                 std::unique_ptr<usbaudio::LoopHost> host) {
    std::unique_lock<std::timed_mutex> lock(mControlMutex, std::defer_lock);
    if (!lock.try_lock_for(std::chrono::seconds(4))) return busyMessage();
    StageGuard guard;
    diag::setStage("apertura della scheda USB col driver dell'app");
    if (mUsbActive) stopLocked();
    mUsbDev.reset(); // una scheda alla volta: la precedente torna ad Android
    auto dev = std::make_unique<usbaudio::UsbAudioDevice>(std::move(transport));
    if (host) dev->setLoopHost(std::move(host));
    const std::string err = dev->open(descriptors, size);
    forwardUsbLog();
    if (!err.empty()) {
        diag::log("Scheda USB col driver dell'app: %s", err.c_str());
        return err;
    }
    // Con ingresso e uscita serve una frequenza che vada in tutte e due le direzioni (stesso clock, nessuna conversione):
    // una cuffia USB con l'uscita a 48 kHz e il microfono a 16 kHz non ce l'ha. Meglio dirlo subito: la scheda resta al
    // driver di Android, che converte.
    if (dev->sampleRates().empty()) {
        const bool both = dev->maxChannels(true) > 0 && dev->maxChannels(false) > 0;
        const std::string why = both ? "ingresso e uscita della scheda non hanno una frequenza in comune"
                                     : "la scheda non offre frequenze utilizzabili";
        forwardUsbLog();
        diag::log("Scheda USB col driver dell'app: %s", why.c_str());
        return why; // ~UsbAudioDevice restituisce le interfacce ad Android
    }
    forwardUsbLog();
    mUsbDev = std::move(dev);
    mUsbQueueLimit = 0;
    mUsbSmaller = false;
    mUsbGrownMs = 0.0;
    mUsbSessionOpen = false;
    diag::log("Scheda USB presa dal driver dell'app (Android non la vede finché resta aperta)");
    return {};
}

void AudioEngine::usbClose() {
    std::unique_lock<std::timed_mutex> lock(mControlMutex, std::defer_lock);
    if (!lock.try_lock_for(std::chrono::seconds(4))) {
        diag::log("Chiusura della scheda USB rinviata: motore occupato %s", diag::stage().c_str());
        return;
    }
    if (!mUsbDev) return;
    StageGuard guard;
    diag::setStage("chiusura della scheda USB");
    if (mUsbActive) stopLocked();
    mUsbDev.reset(); // close(): interfacce a riposo e restituite ad Android
    forwardUsbLog();
    diag::log("Scheda USB restituita ad Android");
}

std::string AudioEngine::usbInfoJson() {
    std::unique_lock<std::timed_mutex> lock(mControlMutex, std::defer_lock);
    nlohmann::json j;
    if (!lock.try_lock_for(std::chrono::seconds(4))) {
        j["open"] = false;
        j["busy"] = true;
        return j.dump();
    }
    j["open"] = mUsbDev != nullptr && mUsbDev->isOpen();
    if (mUsbDev && mUsbDev->isOpen()) {
        j["rates"] = mUsbDev->sampleRates();
        j["inChannels"] = mUsbDev->maxChannels(true);
        j["outChannels"] = mUsbDev->maxChannels(false);
        j["describe"] = mUsbDev->describe();
    }
    forwardUsbLog();
    return j.dump();
}

std::string AudioEngine::usbStatusText() {
    std::unique_lock<std::timed_mutex> lock(mControlMutex, std::try_to_lock);
    if (!lock.owns_lock()) return "occupata (avvio o arresto in corso)";
    if (!mUsbDev) return {};
    const usbaudio::Stats s = mUsbDev->stats();
    char b[512];
    if (s.state == 0 && s.sampleRate == 0) return "aperta, ferma";
    std::snprintf(b, sizeof b,
                  "%s, %u Hz, %d canali in / %d out, latenza USB %.1f ms, coda %d URB da %.2f ms, thread %s%s, buchi %llu, pacchetti persi "
                  "%llu in / %llu out, pausa massima %.1f ms, pause a rischio %llu",
                  s.state == 1 ? "in funzione" : (s.state == 2 ? "interrotta" : "ferma"), s.sampleRate, s.inChannels, s.outChannels,
                  s.latencyMs, s.urbCount, s.urbMs, s.hosted ? "di AAudio" : "del driver", s.realtime ? " in tempo reale" : " normale",
                  static_cast<unsigned long long>(s.underruns), static_cast<unsigned long long>(s.packetErrors),
                  static_cast<unsigned long long>(s.outPacketErrors), s.maxGapMs, static_cast<unsigned long long>(s.lateWakeups));
    std::string out = b;
    if (s.shiftMs > 0.0) {
        std::snprintf(b, sizeof b, ", scheda da riallineare (interruzioni per %.1f ms, già nella latenza)", s.shiftMs);
        out += b;
    }
    // frequenza vera della scheda: nei primi pacchetti e poi in tempo USB (frame per pacchetto)
    const double measured = s.usbRate > 0.0 ? s.usbRate : s.startRate;
    if (measured > 0.0) {
        std::snprintf(b, sizeof b, ", misurata %.0f Hz", measured);
        out += b;
    }
    const std::string ein = usbaudio::packetErrorText(s.inErrors), eout = usbaudio::packetErrorText(s.outErrors);
    if (!ein.empty() || !eout.empty())
        out += "\nErrori dei pacchetti: ingresso " + (ein.empty() ? std::string("nessuno") : ein) + "; uscita " +
               (eout.empty() ? std::string("nessuno") : eout);
    out += "\nThread USB: " + mUsbDev->threadReport();
    if (const std::string arr = mUsbDev->arrivalReport(); !arr.empty()) out += "\n" + arr;
    out += "\nCore del telefono: " + usbaudio::describeCores(mUsbDev->cpuCores());
    if (mUsbActive) out += "\nADPF: " + hintText();
    return out;
}

std::string AudioEngine::takeUsbSession() {
    std::unique_lock<std::timed_mutex> lock(mControlMutex, std::defer_lock);
    if (!lock.try_lock_for(std::chrono::milliseconds(500)) || !mUsbDev || !mUsbSessionOpen || mUsbActive) return {};
    mUsbSessionOpen = false;
    const usbaudio::Stats s = mUsbDev->stats();
    if (s.sampleRate == 0) return {};
    const auto secs = static_cast<long long>(std::max(s.framesIn, s.framesOut) / s.sampleRate);
    char b[640];
    std::snprintf(b, sizeof b,
                  "%lld:%02lld, %u Hz, coda %d -> %d URB da %.2f ms, latenza %.1f ms, interruzioni %llu (%.1f ms, la più lunga %.1f), "
                  "riallineamenti %llu (l'ultimo in %.0f ms), buchi %llu, scorta %d -> %d frame, pacchetti persi %llu/%llu, pausa massima %.1f ms, "
                  "pause 2-4 ms %llu, 4-8 ms %llu, 8-16 ms %llu, oltre %llu, CPU %.0f %%, thread %s, partito dopo %.0f ms",
                  secs / 60, secs % 60, s.sampleRate, s.urbCountStart, s.urbCount, s.urbMs, s.latencyMs, static_cast<unsigned long long>(s.interruptions), s.interruptedMs,
                  s.longestInterruptionMs, static_cast<unsigned long long>(s.realigns), s.realignMs, static_cast<unsigned long long>(s.underruns),
                  s.fifoTargetStart, s.fifoTarget, static_cast<unsigned long long>(s.packetErrors), static_cast<unsigned long long>(s.outPacketErrors),
                  s.maxGapMs, static_cast<unsigned long long>(s.pauses[0]), static_cast<unsigned long long>(s.pauses[1]),
                  static_cast<unsigned long long>(s.pauses[2]), static_cast<unsigned long long>(s.pauses[3]), 100.0 * static_cast<double>(s.cpuLoad),
                  s.realtime ? "in tempo reale" : "normale", s.startLateMs);
    std::string out = b;
    if (s.state == 2) {
        const std::string why = mUsbDev->lastError();
        out += " · si è fermata da sola: " + (why.empty() ? std::string("motivo sconosciuto") : why);
    }
    return out;
}

// ---------------- scatola nera ----------------

namespace {
/// Nome di un blocco dal suo interruttore ("" se il parametro non è un interruttore); "2" = secondo esemplare dello split.
std::string blockName(int id) {
    static constexpr const char* kNames[] = {"gate", "comp", "boost", "drive", "eq", "chorus", "phaser", "delay", "riverbero",
                                             "ir", "pedale-nam", "tremolo", "wah", "pitch", "rotary", "pad"};
    static_assert(std::size(kNames) == std::size(kFxOnParams));
    if (id == kAmp1On) return "nam1";
    if (id == kAmp2On) return "nam2";
    for (size_t i = 0; i < std::size(kFxOnParams); ++i) {
        if (id == kFxOnParams[i]) return kNames[i];
        if (id == fx2Param(kFxOnParams[i])) return std::string(kNames[i]) + "2";
    }
    return {};
}

double dbfs(float peak) { return peak > 1e-6f ? 20.0 * std::log10(static_cast<double>(peak)) : -120.0; }
} // namespace

void AudioEngine::boxBlock(int id, float value) noexcept {
    const bool on = value > 0.5f;
    if (id < 0 || id >= kNumParams || (mParams.get(id) > 0.5f) == on) return;
    if (const std::string name = blockName(id); !name.empty()) mBox.note('b', name + (on ? " 1" : " 0"));
}

void AudioEngine::boxBegin(uint64_t logMark) {
    mBoxMin = BoxMinute{};
    mBoxInPeak = 0.0f;
    mBoxUsb = mUsbActive;
    int64_t start = nowNanos();
    char title[128];
    if (mBoxUsb) {
        const usbaudio::Stats s = mUsbDev->stats();
        if (s.startNs <= start && start - s.startNs < 60000000000LL) start = s.startNs; // (nelle prove il driver ha un orologio suo)
        mBoxMin.thread = usbaudio::readThreadTimes(s.loopTid);
        mBoxMin.threadNs = nowNanos();
        const usbaudio::DeviceInfo& d = mUsbDev->info();
        std::snprintf(title, sizeof title, "driver USB dell'app · scheda %04x:%04x · %u Hz · coda %d URB da %.2f ms", d.vendorId, d.productId, s.sampleRate,
                      s.urbCount, s.urbMs);
    } else {
        std::snprintf(title, sizeof title, "driver di Android · %d Hz · buffer %d frame", mSampleRate.load(), mBufferFrames.load());
    }
    const std::string log = diag::since(logMark);
    mBox.begin(start, title, [this](std::string& out, double ms, bool last) { boxSample(out, ms, last); });
    for (size_t at = 0; at < log.size();) {
        const size_t nl = log.find('\n', at);
        mBox.note('d', log.substr(at, nl - at));
        at = nl + 1;
    }
    std::string on;
    for (int id = 0; id < kNumParams; ++id)
        if (mParams.get(id) > 0.5f)
            if (const std::string name = blockName(id); !name.empty()) on += " " + name;
    mBox.note('b', "accesi:" + (on.empty() ? std::string(" nessuno") : on));
}

/// Gli eventi del driver USB da un secondo all'altro e, una volta al minuto, i numeri di quel minuto. Solo letture senza lock
/// del motore: chi arresta tiene mControlMutex mentre aspetta questo thread.
void AudioEngine::boxSample(std::string& out, double nowMs, bool last) {
    BoxMinute& m = mBoxMin;
    const bool usb = mBoxUsb;
    if (usb) {
        out += mUsbDev->takeTrace();
        const int fifo = mUsbDev->stats().fifoFrames;
        m.fifoLo = m.fifoLo < 0 ? fifo : std::min(m.fifoLo, fifo);
        m.fifoHi = std::max(m.fifoHi, fifo);
    }
    const float lat = usb ? static_cast<float>(mUsbDev->stats().latencyMs) : mLatencyMs.load(std::memory_order_relaxed);
    m.latMax = std::max(m.latMax, lat);
    if (!last && nowMs - m.fromMs < 60000.0) return;
    // numeri del minuto: CPU media della callback, latenza adesso e più alta, salti nei quattro punti del percorso
    BoxMinute next;
    next.fromMs = nowMs;
    next.callbacks = mSig.callbacks.load(std::memory_order_relaxed);
    next.cpuSum = mSig.cpuSum.load(std::memory_order_relaxed);
    long long jumps[4];
    for (int i = 0; i < 4; ++i) {
        next.jumps[i] = mSig.jumps[i].load(std::memory_order_relaxed);
        jumps[i] = static_cast<long long>(std::max<int64_t>(0, next.jumps[i] - m.jumps[i]));
    }
    const int64_t calls = next.callbacks - m.callbacks;
    const double cpu = calls > 0 ? 100.0 * (next.cpuSum - m.cpuSum) / static_cast<double>(calls) : 0.0;
    char b[400];
    int n = std::snprintf(b, sizeof b, "%.1f m cpu %.0f/%.0f lat %.1f/%.1f salti %lld/%lld/%lld/%lld", nowMs, cpu,
                          100.0 * mSig.cpuMax.load(std::memory_order_relaxed), static_cast<double>(lat), static_cast<double>(m.latMax), jumps[0], jumps[1],
                          jumps[2], jumps[3]);
    if (usb) {
        const usbaudio::Stats s = mUsbDev->stats(), &p = m.usb;
        auto d = [](uint64_t now, uint64_t then) { return static_cast<unsigned long long>(now >= then ? now - then : 0); };
        n += std::snprintf(b + n, sizeof b - static_cast<size_t>(n),
                           " coda %.1f scorta %d-%d/%d pause %llu/%llu/%llu/%llu senzacore %llu int %llu rial %llu buchi %llu persi %llu/%llu liv %.0f",
                           s.urbCount * s.urbMs, m.fifoLo, m.fifoHi, s.fifoTarget, d(s.pauses[0], p.pauses[0]), d(s.pauses[1], p.pauses[1]),
                           d(s.pauses[2], p.pauses[2]), d(s.pauses[3], p.pauses[3]), d(s.pausesNoCore, p.pausesNoCore), d(s.interruptions, p.interruptions),
                           d(s.realigns, p.realigns), d(s.underruns, p.underruns), d(s.packetErrors, p.packetErrors), d(s.outPacketErrors, p.outPacketErrors),
                           dbfs(mBoxInPeak.exchange(0.0f, std::memory_order_relaxed)));
        next.usb = s;
        if (s.loopTid > 0) { // quanto ha girato e quanto ha aspettato un core il thread USB
            next.thread = usbaudio::readThreadTimes(s.loopTid);
            next.threadNs = nowNanos();
            const double span = static_cast<double>(next.threadNs - m.threadNs);
            if (next.thread.ok && m.thread.ok && span > 0.0)
                std::snprintf(b + n, sizeof b - static_cast<size_t>(n), " gira %.1f attende %.2f", 100.0 * static_cast<double>(next.thread.runNs - m.thread.runNs) / span,
                              100.0 * static_cast<double>(next.thread.waitNs - m.thread.waitNs) / span);
        }
    } else {
        next.xruns = mXRuns.load(std::memory_order_relaxed);
        next.underruns = mBridge.underruns();
        std::snprintf(b + n, sizeof b - static_cast<size_t>(n), " buffer %d xrun %d buchi %d margine %d deriva %.0f", mBufferFrames.load(std::memory_order_relaxed),
                      next.xruns - m.xruns, next.underruns - m.underruns, mBridge.margin(), static_cast<double>(mBridge.driftPpm()));
    }
    out += b;
    out += '\n';
    m = next;
}

std::string AudioEngine::startUsb(const EngineConfig& cfg) {
    closeStreams(); // niente stream Oboe aperti in parallelo
    mConfig = cfg;
    mDisconnected = false;
    mAttemptUsed = 0;
    mStartSystemEvents = 0;
    mUsbStartErrno = 0;
    if (!mUsbDev || !mUsbDev->isOpen()) return "Scheda USB non aperta (permesso USB?)";
    // frequenza: quella chiesta se la scheda la offre, altrimenti 48 kHz (i modelli NAM), altrimenti la più vicina
    const std::vector<uint32_t> rates = mUsbDev->sampleRates();
    if (rates.empty()) return "La scheda USB non offre frequenze utilizzabili";
    auto has = [&](uint32_t r) { return std::find(rates.begin(), rates.end(), r) != rates.end(); };
    uint32_t rate = cfg.sampleRate > 0 && has(static_cast<uint32_t>(cfg.sampleRate)) ? static_cast<uint32_t>(cfg.sampleRate)
                    : has(48000) ? 48000u
                                 : *std::min_element(rates.begin(), rates.end(), [](uint32_t a, uint32_t b) {
                                       return std::labs(static_cast<long>(a) - 48000) < std::labs(static_cast<long>(b) - 48000);
                                   });
    const int maxIn = std::max(1, mUsbDev->maxChannels(true));
    // buffer: il driver chiama la callback con al più kMaxCb frame (l'audio di un URB d'ingresso)
    constexpr int kMaxCb = 2048;
    usbaudio::StartOptions o;
    o.urbMicros = std::clamp(cfg.usbUrbMicros, 250, 8000);
    o.urbCount = std::clamp(cfg.usbUrbCount, 2, 32);
    {
        const usbaudio::Stats last = mUsbDev->stats(); // sessione precedente con questa scheda
        if (!cfg.usbKeepQueue) mUsbGrownMs = 0.0;
        else if (last.urbCount > last.urbCountStart) mUsbGrownMs = last.urbCount * last.urbMs;
        const int grown = static_cast<int>(std::lround(mUsbGrownMs * 1000.0 / o.urbMicros));
        if (grown > o.urbCount) {
            o.urbCount = std::min(grown, 32);
            diag::log("Coda del driver USB: %.0f ms invece di %.0f (allungata nella sessione precedente dopo un'interruzione del flusso)", mUsbGrownMs,
                      cfg.usbUrbMicros * cfg.usbUrbCount / 1000.0);
        }
    }
    // quello che il controller di questo telefono ha già rifiutato con questa scheda non si riprova
    if (mUsbQueueLimit > 0) o.maxUrbCount = mUsbQueueLimit;
    o.urbCount = std::min(o.urbCount, o.maxUrbCount);
    o.smallerFormat = mUsbSmaller;
    o.captureChannels = std::clamp(cfg.inputChannel, 0, maxIn - 1) + 1; // il formato più piccolo deve avere il canale della chitarra
    o.maxCallbackFrames = kMaxCb;

    // Più giri, per due motivi. 1) La scheda manda un'altra frequenza da quella chiesta (Zoom H4n impostata a 44,1 kHz dal
    // suo menu: accetta 48 kHz ma resta a 44,1): il driver lo misura nei primi pacchetti e rifiuta; si riparte a quella
    // vera, con catena, IR e accordatore preparati per lei (altrimenti suono e accordatore spostati del 9 %). 2) Il
    // controller USB del telefono non ha banda o memoria per il formato o per la coda (ENOSPC): vedi sotto.
    std::string err;
    int urbFrames = 0;
    bool rateRetried = false, microsStep = false;
    constexpr int kMaxRounds = 16;
    for (int round = 0;; ++round) {
        diag::log("Avvio col driver USB dell'app: %u Hz, chitarra su IN%d, URB da %.2f ms x %d", rate, cfg.inputChannel + 1,
                  o.urbMicros / 1000.0, o.urbCount);
        mMaxFrames = kMaxCb;
        mInChannels = maxIn;
        mOutChannels = std::max(1, mUsbDev->maxChannels(false));
        mInputChannel = std::clamp(cfg.inputChannel, 0, maxIn - 1);
        mMono.assign(mMaxFrames, 0.0f);
        mLeft.assign(mMaxFrames, 0.0f);
        mRight.assign(mMaxFrames, 0.0f);
        for (auto* v : {&mSessL, &mSessR, &mReampDi, &mDiRec, &mWetL, &mWetR, &mBaseL, &mBaseR, &mLoopL, &mLoopR}) v->assign(mMaxFrames, 0.0f);
        mInConv.prepare(rate, rate, 1, mMaxFrames); // spenti: la scheda lavora alla frequenza del motore
        mOutConv.prepare(rate, rate, 2, mMaxFrames);
        preparePipeline(rate);
        urbFrames = static_cast<int>(std::lround(rate * o.urbMicros / 1e6));
        mUsbRate = static_cast<int32_t>(rate);
        mUsbUrbFrames = std::max(1, urbFrames);
        mOutStreamRate = mInStreamRate = static_cast<int32_t>(rate);
        mInvDeviceRate = 1.0f / static_cast<float>(rate);

        // controlli e statistiche come nel percorso Oboe. ADPF si apre dopo l'avvio, dal thread di controllo col tid
        // del thread USB: aprirla nella prima callback (una chiamata di sistema da qualche millisecondo) fermava il
        // ciclo USB proprio mentre la coda degli URB era corta
        mHintTried = true;
        mCallbackCounter = 0;
        mFtzEnabled = false;
        mXRuns = 0;
        mCpuLoad = 0.0f;
        mChkRaw.reset(rate);
        mChkDi.reset(rate);
        mChkEngine.reset(rate);
        mChkOut.reset(rate);
        mCpuSum = mCpuPeak = 0.0;
        mCpuCount = mCpuOver = 0;
        mCbMin = mCbMax = 0;
        mSig.inXruns.store(-1, std::memory_order_relaxed);
        publishSignal();
        for (auto& p : mUsbPeak) p.store(0.0f, std::memory_order_relaxed);
        mUsbZeroMs = 0.0f;
        mUsbSignal = false;
        mUsbZeroRun = 0;
        mMuteGain = 0.0f; // la rampa del mute fa da dissolvenza in entrata (10 ms): niente colpo all'avvio
        mLatencyMs = 0.0f;
        mOutLatencyMs = -1.0f;
        mInLatencyMs = -1.0f;
        mSampleRate = static_cast<int32_t>(rate);
        mStatOutRate = mStatInRate = static_cast<int32_t>(rate);
        mStatOutHw = mStatInHw = static_cast<int32_t>(rate);
        mExclusive = false;
        mMmapOut = mMmapIn = 0;
        mBufRaises = 0;

        o.sampleRate = rate;
        mUsbActive = true;
        mUsbMode = true;
        mRunning = true; // prima dell'avvio: la callback parte subito
        diag::setStage("avvio della scheda USB col driver dell'app");
        err = mUsbDev->start(o, mUsbCb.get());
        forwardUsbLog();
        if (err.empty()) break;
        mRunning = false;
        mUsbActive = false;
        mUsbMode = false;
        const uint32_t real = mUsbDev->detectedRate();
        const bool again = round + 1 < kMaxRounds;
        // ENOSPC: il controller USB del telefono rifiuta il formato (xHCI: banda, all'attivazione) o gli URB (EHCI: banda;
        // musb: nessuna memoria abbastanza grande per l'endpoint). Si prova in ordine: il formato della scheda con
        // l'endpoint più piccolo, una coda più corta (8, 6, 4, 3 URB), URB più piccoli. Quello che funziona si ricorda
        // per la scheda aperta. Se la scheda ha solo endpoint grandi (Tascam US-20x20: 1024 byte in tutti i formati) e il
        // controller non li regge (Galaxy Tab A8), non c'è rimedio: nemmeno il driver di Android la avvia.
        if (again && mUsbDev->lastSubmitErrno() == ENOSPC) {
            if (!o.smallerFormat) {
                diag::log("Il controller USB del telefono rifiuta la scheda (nessuno spazio): riprovo col formato più piccolo della scheda");
                o.smallerFormat = true;
                mUsbSmaller = true;
                continue;
            }
            if (!microsStep && o.urbCount > 3) {
                const int next = std::max(3, o.urbCount > 8 ? 8 : o.urbCount > 6 ? 6 : o.urbCount > 4 ? 4 : 3);
                diag::log("Il controller USB del telefono rifiuta %d URB in coda (nessuno spazio): riprovo con %d", o.urbCount, next);
                o.urbCount = o.maxUrbCount = next;
                mUsbQueueLimit = next;
                continue;
            }
            if (o.urbMicros > 250) {
                // ultimo tentativo: URB più piccoli (meno pacchetti per URB), coda di circa 4 ms con più URB
                microsStep = true;
                o.urbMicros /= 2;
                o.urbCount = o.maxUrbCount = std::clamp(4000 / o.urbMicros, 4, 32);
                diag::log("Ancora nessuno spazio: riprovo con URB da %.2f ms x %d", o.urbMicros / 1000.0, o.urbCount);
                continue;
            }
        }
        if (again && !rateRetried && real > 0 && real != rate && has(real)) {
            rateRetried = true;
            diag::log("La scheda manda %u Hz invece dei %u chiesti (frequenza impostata sulla scheda): riparto a %u Hz", real, rate, real);
            rate = real;
            continue;
        }
        mHint.close();
        mUsbStartErrno = mUsbDev->lastStartAllMissed() ? EXDEV : mUsbDev->lastSubmitErrno(); // per l'app (ripiego su Android)
        if (mUsbDev->lastStartAllMissed())
            return "Il controller USB di questo dispositivo non riceve l'audio dalla scheda (pacchetti d'ingresso tutti saltati). "
                   "Ricollega la scheda, possibilmente senza hub; se non basta, questo dispositivo potrebbe non essere compatibile. (" +
                   err + ")";
        if (mUsbDev->lastSubmitErrno() == ENOSPC)
            return "Il controller USB di questo dispositivo non riesce ad avviare la scheda. Questo dispositivo potrebbe non essere compatibile. (" +
                   err + ")";
        return "Scheda USB: " + err;
    }
    mUsbSessionOpen = true;
    const usbaudio::Stats st = mUsbDev->stats();
    mInChannels = st.inChannels > 0 ? st.inChannels : maxIn;
    mOutChannels = st.outChannels > 0 ? st.outChannels : mOutChannels;
    mFramesPerBurst = urbFrames;
    mInputBurst = urbFrames;
    mBufferFrames = static_cast<int32_t>(std::lround(st.urbCount * st.urbMs * rate / 1000.0)); // da qui in poi lo dice getStats: può allungarsi
    if (const int tid = mUsbDev->loopTid(); tid > 0) mHint.open(static_cast<pid_t>(tid), latency::adpfTargetNanos(urbFrames, static_cast<int>(rate)));
    diag::log("Avviato col driver USB dell'app: %u Hz, %d canali in / %d out (chitarra su IN%d), latenza USB stimata %.1f ms, thread %s, "
              "ADPF %s",
              rate, mInChannels, mOutChannels, std::min(mInputChannel, mInChannels - 1) + 1, st.latencyMs,
              st.realtime ? "in tempo reale" : "normale", hintText().c_str());
    return {};
}

void AudioEngine::onUsbAudio(const float* in, int inCh, float* out, int outCh, int frames) noexcept {
    if (!mFtzEnabled) { enableFlushToZero(); mFtzEnabled = true; }
    const int64_t t0 = nowNanos();
    if (frames <= 0) return;
    constexpr auto rl = std::memory_order_relaxed;
    // livelli dei canali d'ingresso (fino a 8), come il ponte nel percorso Oboe
    if (in != nullptr && inCh > 0) {
        const int nc = std::min(inCh, InputBridge::kMaxChannels);
        float pk[InputBridge::kMaxChannels] = {};
        for (int i = 0; i < frames; ++i) {
            const float* f = in + static_cast<size_t>(i) * inCh;
            for (int c = 0; c < nc; ++c) pk[c] = std::max(pk[c], std::fabs(f[c]));
        }
        for (int c = 0; c < nc; ++c)
            if (pk[c] > mUsbPeak[c].load(rl)) mUsbPeak[c].store(pk[c], rl);
        if (const float g = pk[std::min(mInputChannel, nc - 1)]; g > mBoxInPeak.load(rl)) mBoxInPeak.store(g, rl);
    }
    const int ch = in != nullptr && inCh > 0 ? std::min(mInputChannel, inCh - 1) : 0;
    int done = 0;
    while (done < frames) {
        const int32_t n = std::min(frames - done, mMaxFrames);
        float* mono = mMono.data();
        if (in != nullptr && inCh > 0 && !mInputOff.load(rl)) { // «Nessuno»: ingresso scartato anche sulla scheda USB
            const float* src = in + static_cast<size_t>(done) * inCh + ch;
            for (int32_t i = 0; i < n; ++i) mono[i] = src[static_cast<size_t>(i) * inCh];
        } else {
            std::memset(mono, 0, sizeof(float) * n);
        }
        // ingresso muto? (lo legge InputCheck nell'app, come dal ponte)
        for (int32_t i = 0; i < n; ++i) {
            if (mono[i] != 0.0f) { mUsbZeroRun = 0; mUsbSignal.store(true, rl); }
            else ++mUsbZeroRun;
        }
        mChkRaw.observe(mono, n);
        processMono(n);
        checkEngineOut(n);
        mChkOut.observe(mLeft.data(), n);
        if (out != nullptr && outCh > 0) interleave(out + static_cast<size_t>(done) * outCh, mLeft.data(), mRight.data(), n, outCh);
        done += n;
    }
    mUsbZeroMs.store(static_cast<float>(1000.0 * static_cast<double>(mUsbZeroRun) / mUsbRate), rl);
    if ((++mCallbackCounter & 15u) == 0) publishSignal();
    // carico CPU come nel percorso Oboe: tempo speso / durata dell'audio della callback
    const float spent = static_cast<float>(nowNanos() - t0) * 1.0e-9f;
    const float load = spent / (static_cast<float>(frames) * mInvDeviceRate);
    const float prev = mCpuLoad.load(rl);
    mCpuLoad.store(load > prev ? load : prev + 0.05f * (load - prev), rl);
    mCpuSum += load;
    if (load > mCpuPeak) mCpuPeak = load;
    if (load > 1.0f) ++mCpuOver;
    if (mCpuCount++ == 0 || frames < mCbMin) mCbMin = frames;
    if (frames > mCbMax) mCbMax = frames;
    // ADPF (aperta da startUsb): durata riportata a un URB nominale; le callback corte dell'avvio non contano
    const int64_t hintNs = latency::adpfNormalizedNanos(nowNanos() - t0, mUsbUrbFrames, frames);
    if (hintNs > 0) mHint.report(hintNs);
}

void AudioEngine::stop() {
    std::unique_lock<std::timed_mutex> lock(mControlMutex, std::defer_lock);
    if (!lock.try_lock_for(std::chrono::seconds(4))) {
        diag::log("Arresto rinviato: motore occupato %s", diag::stage().c_str());
        return;
    }
    stopLocked();
}

void AudioEngine::stopLocked() {
    if (mUsbActive) {
        StageGuard guard;
        diag::log("Arresto richiesto (scheda USB col driver dell'app)");
        diag::setStage("arresto della scheda USB");
        if (mUsbDev) mUsbDev->stop(); // al ritorno la callback non è più in esecuzione
        mUsbActive = false;
        mUsbMode = false;
        mRunning = false;
        publishSignal();
        forwardUsbLog();
        diag::log("Segnale (salti al minuto): %s", signalText().c_str());
        diag::log("ADPF: %s", hintText().c_str());
        mBox.end();
        mHint.close();
        return;
    }
    if (!mOutput && !mInput) { mBox.end(); mRunning = false; return; }
    StageGuard guard;
    diag::log("Arresto richiesto");
    const auto t0 = std::chrono::steady_clock::now();
    diag::setStage("arresto dello stream di uscita");
    if (mOutput) mOutput->stop(); // bloccante: al ritorno la callback non è più in esecuzione
    diag::setStage("arresto dello stream di ingresso");
    if (mInput) mInput->stop();
    mRunning = false;
    diag::log("Sessione: buffer %d burst (%s, aumenti %d), margine d'ingresso %d frame, buchi d'ingresso %d, tagli %d, deriva %.0f ppm "
              "(fonte %d), xrun %d, ADPF %s", mBufBursts, mBufApplied > 0 ? "fisso" : "automatico", mBufRaises.load(), mBridge.margin(),
              mBridge.underruns(), mBridge.splices(), static_cast<double>(mBridge.driftPpm()), mBridge.driftSource(), mXRuns.load(),
              hintText().c_str());
    publishSignal(); // il thread audio è fermo: ultimi valori
    if (mInput) {
        auto xi = mInput->getXRunCount();
        mSig.inXruns.store(xi ? xi.value() : -1, std::memory_order_relaxed);
    }
    // dove nasce un difetto che i contatori del ponte non vedono: salti (scatti) nei quattro punti del percorso
    diag::log("Segnale (salti al minuto): %s", signalText().c_str());
    mBox.end();
    closeStreams();
    diag::log("Arresto completato in %.0f ms",
              std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now() - t0).count());
}

void AudioEngine::closeStreams() {
    mActiveOut.store(nullptr);
    mActiveIn.store(nullptr);
    if (mOutput) { diag::setStage("chiusura dello stream di uscita"); mOutput->close(); mOutput.reset(); }
    if (mInput) { diag::setStage("chiusura dello stream di ingresso"); mInput->close(); mInput.reset(); }
    mHint.close(); // dopo la chiusura degli stream: la callback non gira più e non può usare la sessione
}

std::string AudioEngine::loadModel(int slot, const std::string& json) {
    if (slot < 0 || slot >= EffectChain::kNumSlots) return "Slot non valido";
    std::lock_guard<std::timed_mutex> lock(mControlMutex);
    std::string err;
    auto model = NamSlot::build(json, mPreparedRate, EffectChain::kMaxBlock, mChain.slot(slot).slimSize(), err);
    if (!model) return err.empty() ? "Caricamento fallito" : err;
    const bool parametric = model->info.parametric;
    if (!mChain.slot(slot).install(std::move(model), mRunning.load()))
        return "Il thread audio non ha risposto (stream bloccato?)";
    mModelJson[slot] = json;
    if (parametric) resetPnamControls(slot, mChain.slot(slot).model()->pnam.get()); // manopole ai predefiniti del modello
    return {};
}

bool AudioEngine::clearModel(int slot) {
    if (slot < 0 || slot >= EffectChain::kNumSlots) return false;
    std::lock_guard<std::timed_mutex> lock(mControlMutex);
    mModelJson[slot].clear();
    return mChain.slot(slot).clear(mRunning.load());
}

std::string AudioEngine::loadIr(int slot, const uint8_t* data, size_t size) {
    if (slot < 0 || slot >= EffectChain::kNumIrs) return "Slot non valido";
    dsp::IrSource src;
    std::string err;
    if (!dsp::decodeWav(data, size, src, err)) return err;
    std::lock_guard<std::timed_mutex> lock(mControlMutex);
    const int len = irLengthWanted(slot);
    auto f = EffectChain::buildIr(slot, src, mPreparedRate, err, len); // ricampionamento e FFT qui, mai nel thread audio
    if (!f) return err.empty() ? "IR non valida" : err;
    if (!mChain.ir(slot).install(std::move(f), mRunning.load())) return "Il thread audio non ha risposto (stream bloccato?)";
    const dsp::IrFilter* cur = mChain.ir(slot).owned();
    char echo[64] = "";
    if (cur->echoCut > 0.0) std::snprintf(echo, sizeof(echo), ", seconda risposta isolata tolta da %.0f ms", cur->echoCut * 1000.0);
    diag::log("IR %s caricata: %.0f ms, %d campioni a %.0f Hz (file %.0f Hz, %d canali), lunghezza %s%s%s", slot >= EffectChain::kIrFxSlot ? (slot == EffectChain::kIrFxSlot ? "libera" : "libera 2") : std::to_string(slot + 1).c_str(),
              cur->seconds * 1000.0, cur->taps, mPreparedRate, cur->fileRate, cur->channels,
              len == 0 ? "naturale" : std::to_string(dsp::kIrLengthSamples[len]).c_str(),
              cur->truncated ? (", tagliata a " + std::to_string(static_cast<int>(cur->maxSeconds)) + " s").c_str() : "", echo);
    mIrSource[slot] = std::move(src);
    mIrRate[slot] = mPreparedRate;
    mIrLen[slot] = len;
    return {};
}

bool AudioEngine::clearIr(int slot) {
    if (slot < 0 || slot >= EffectChain::kNumIrs) return false;
    std::lock_guard<std::timed_mutex> lock(mControlMutex);
    mIrSource[slot] = dsp::IrSource{};
    return mChain.ir(slot).clear(mRunning.load());
}

void AudioEngine::rebuildIrs(double engineRate) {
    for (int s = 0; s < EffectChain::kNumIrs; ++s) {
        if (mIrSource[s].mono.empty()) continue;
        const int len = irLengthWanted(s);
        if (mChain.ir(s).has() && std::fabs(mIrRate[s] - engineRate) < 1e-6 && mIrLen[s] == len) continue; // già giusta
        std::string err;
        auto f = EffectChain::buildIr(s, mIrSource[s], engineRate, err, len);
        if (f) { mChain.ir(s).install(std::move(f), false); mIrRate[s] = engineRate; mIrLen[s] = len; }
        else diag::log("IR %d non rifatta a %.0f Hz: %s", s + 1, engineRate, err.c_str());
    }
}

bool AudioEngine::applyIrLengths() {
    std::lock_guard<std::timed_mutex> lock(mControlMutex); // come loadIr: si è nella coda dei comandi, aspettare va bene
    bool changed = false;
    for (int s = 0; s < EffectChain::kNumIrs; ++s) {
        if (mIrSource[s].mono.empty() || !mChain.ir(s).has()) continue;
        const int len = irLengthWanted(s);
        if (len == mIrLen[s]) continue;
        std::string err;
        auto f = EffectChain::buildIr(s, mIrSource[s], mPreparedRate, err, len); // stessa frequenza, nuova lunghezza
        if (!f) { diag::log("IR %d: lunghezza non cambiata: %s", s + 1, err.c_str()); continue; }
        if (!mChain.ir(s).install(std::move(f), mRunning.load())) { diag::log("IR %d: il thread audio non ha preso la nuova lunghezza", s + 1); continue; }
        mIrLen[s] = len;
        changed = true;
    }
    return changed;
}

std::string AudioEngine::irInfoJson(int slot) {
    if (slot < 0 || slot >= EffectChain::kNumIrs) return "{}";
    std::lock_guard<std::timed_mutex> lock(mControlMutex);
    const dsp::IrFilter* f = mChain.ir(slot).owned();
    if (!f) return "{}";
    nlohmann::json j;
    j["seconds"] = f->seconds;
    j["samples"] = f->taps;
    j["fileRate"] = f->fileRate;
    j["channels"] = f->channels;
    j["truncated"] = f->truncated;
    j["maxSeconds"] = f->maxSeconds;
    j["engineRate"] = mPreparedRate;
    j["lengthIndex"] = f->lengthIndex;
    j["echoCut"] = f->echoCut;
    return j.dump();
}

void AudioEngine::resetPnamControls(int instance, const PnamVoice* v) {
    if (v == nullptr) return;
    for (int i = 0; i < kPnamMaxControls; ++i)
        mParams.set(pnamCtlBase(instance) + i, i < v->controlCount() ? v->specs()[static_cast<size_t>(i)].defaultValue : 0.0f);
}

void AudioEngine::setModelSize(int slot, double size) {
    if (slot < 0 || slot >= EffectChain::kNumSlots) return;
    std::lock_guard<std::timed_mutex> lock(mControlMutex);
    NamSlot& s = mChain.slot(slot);
    s.setSlimSize(size);
    const LoadedModel* cur = s.model();
    if (cur != nullptr && cur->pnam && cur->pnam->hasLite() && cur->pnam->isLite() != (size < 0.5) && !mModelJson[slot].empty()) {
        // Un parametrico cambia Lite/Full solo da fermo: rete nuova (costruzione e riscaldamento qui) e consegna lock-free.
        std::string err;
        auto m = NamSlot::build(mModelJson[slot], mPreparedRate, EffectChain::kMaxBlock, size, err);
        if (!m) { diag::log("Cambio Lite/Full del modello parametrico %d non riuscito: %s", slot + 1, err.c_str()); return; }
        if (!s.install(std::move(m), mRunning.load())) diag::log("Cambio Lite/Full del modello parametrico %d: il thread audio non ha risposto", slot + 1);
    }
}

// ---------------- pedale NAM parametrico (due esemplari) ----------------
std::string AudioEngine::loadPedal(int inst, const std::string& json) {
    const int k = inst == 0 ? 0 : 1;
    std::lock_guard<std::timed_mutex> lock(mControlMutex);
    if (!PnamVoice::sniff(json)) return "Il pedale accetta solo modelli parametrici (.pnam)";
    std::string err;
    auto v = PnamVoice::create(json, mPedalSize[k] < 0.5, EffectChain::kMaxBlock, err);
    if (!v) return err.empty() ? "Caricamento fallito" : err;
    v->prepare(mPreparedRate);
    PnamVoice* raw = v.get();
    if (!mChain.pedal(k).install(std::move(v), mRunning.load())) return "Il thread audio non ha risposto (stream bloccato?)";
    mPedalJson[k] = json;
    resetPnamControls(k == 0 ? kPnamFxInstance : kPnamFx2Instance, raw);
    return {};
}

bool AudioEngine::clearPedal(int inst) {
    const int k = inst == 0 ? 0 : 1;
    std::lock_guard<std::timed_mutex> lock(mControlMutex);
    mPedalJson[k].clear();
    return mChain.pedal(k).clear(mRunning.load());
}

void AudioEngine::setPedalSize(int inst, double size) {
    const int k = inst == 0 ? 0 : 1;
    std::lock_guard<std::timed_mutex> lock(mControlMutex);
    mPedalSize[k] = size;
    const PnamVoice* cur = mChain.pedal(k).owned();
    if (cur == nullptr || !cur->hasLite() || cur->isLite() == (size < 0.5) || mPedalJson[k].empty()) return;
    std::string err;
    auto v = PnamVoice::create(mPedalJson[k], size < 0.5, EffectChain::kMaxBlock, err);
    if (!v) { diag::log("Cambio Lite/Full del pedale parametrico %d non riuscito: %s", k + 1, err.c_str()); return; }
    v->prepare(mPreparedRate);
    if (!mChain.pedal(k).install(std::move(v), mRunning.load())) diag::log("Cambio Lite/Full del pedale %d: il thread audio non ha risposto", k + 1);
}

namespace {
nlohmann::json pnamInfo(const PnamVoice& v) {
    nlohmann::json j;
    j["parametric"] = true;
    j["name"] = v.name();
    j["gearType"] = v.gearType();
    j["hasLite"] = v.hasLite();
    j["lite"] = v.isLite();
    j["sampleRate"] = v.modelRate();
    j["hasLoudness"] = v.hasLoudness();
    j["loudnessDb"] = v.loudnessDb();
    nlohmann::json cs = nlohmann::json::array();
    for (const auto& s : v.specs()) {
        nlohmann::json c;
        c["name"] = s.name;
        c["min"] = s.minimum;
        c["max"] = s.maximum;
        c["default"] = s.defaultValue;
        c["positions"] = s.positionNames; // vuoto = manopola continua
        cs.push_back(std::move(c));
    }
    j["controls"] = std::move(cs);
    return j;
}
} // namespace

std::string AudioEngine::pedalInfoJson(int inst) {
    std::lock_guard<std::timed_mutex> lock(mControlMutex);
    const PnamVoice* v = mChain.pedal(inst == 0 ? 0 : 1).owned();
    if (v == nullptr) return "{}";
    nlohmann::json j = pnamInfo(*v);
    j["engineRate"] = mPreparedRate;
    return j.dump();
}

void AudioEngine::setStrictDevices(bool input, bool output) noexcept {
    mStrictIn.store(input, std::memory_order_relaxed);
    mStrictOut.store(output, std::memory_order_relaxed);
}

void AudioEngine::setMinLatency(bool on) noexcept {
    const bool was = mMinLatency.exchange(on, std::memory_order_relaxed);
    if (was != on && mRunning.load()) mReprime.store(true, std::memory_order_relaxed);
}

void AudioEngine::takeChannelPeaks(float* out, int n) noexcept {
    const bool usb = mUsbMode.load(std::memory_order_relaxed);
    for (int c = 0; c < n; ++c) {
        if (c >= InputBridge::kMaxChannels) out[c] = 0.0f;
        else out[c] = usb ? mUsbPeak[c].exchange(0.0f, std::memory_order_relaxed) : mBridge.takePeak(c);
    }
}

std::string AudioEngine::hintText() const {
    const int st = mHint.status();
    if (st == 1) return "attivo (obiettivo " + std::to_string(mHint.targetNanos() / 1000) + " µs)";
    if (st == 0) return "non aperto";
    return "non disponibile (codice " + std::to_string(st) + ")";
}

void AudioEngine::setBufferBursts(int bursts) {
    // a motore acceso lo applica il thread audio (unico a chiamare setBufferSizeInFrames dopo l'avvio)
    mBufRequest.store(std::max(0, bursts), std::memory_order_relaxed);
}

std::string AudioEngine::modelInfoJson(int slot) {
    if (slot < 0 || slot >= EffectChain::kNumSlots) return "{}";
    std::lock_guard<std::timed_mutex> lock(mControlMutex);
    const NamSlot& s = mChain.slot(slot);
    if (!s.hasModel()) return "{}";
    const ModelInfo info = s.info();
    nlohmann::json j;
    j["name"] = info.name;
    j["architecture"] = info.architecture;
    j["sampleRate"] = info.modelSampleRate;
    j["slimmable"] = info.slimmable;
    j["hasLoudness"] = info.hasLoudness;
    j["loudnessDb"] = info.loudnessDb;
    j["size"] = s.slimSize();
    j["engineRate"] = mPreparedRate;
    if (info.parametric && s.model() != nullptr && s.model()->pnam) {
        const nlohmann::json pj = pnamInfo(*s.model()->pnam);
        for (auto it = pj.begin(); it != pj.end(); ++it) if (it.key() != "name" && it.key() != "sampleRate" && it.key() != "hasLoudness" && it.key() != "loudnessDb") j[it.key()] = it.value();
    }
    return j.dump();
}

void AudioEngine::getStats(float* out, int n) noexcept {
    float s[kNumStats] = {};
    s[kStatState] = mDisconnected.load() ? 2.0f : (mRunning.load() ? 1.0f : 0.0f);
    s[kStatSampleRate] = static_cast<float>(mSampleRate.load());
    s[kStatFramesPerBurst] = static_cast<float>(mFramesPerBurst.load());
    s[kStatBufferFrames] = static_cast<float>(mBufferFrames.load());
    s[kStatLatencyMs] = mLatencyMs.load();
    s[kStatBridgeMargin] = static_cast<float>(mBridge.margin());
    s[kStatAdpf] = static_cast<float>(mHint.status());
    s[kStatCpuLoad] = mCpuLoad.load();
    s[kStatXRuns] = static_cast<float>(mXRuns.load());
    s[kStatInputPeak] = mChain.inputPeak.exchange(0.0f);
    s[kStatOutputPeak] = mChain.outputPeak.exchange(0.0f);
    s[kStatGateOpen] = mChain.gateOpen.load() ? 1.0f : 0.0f;
    s[kStatInputUnderruns] = static_cast<float>(mBridge.underruns());
    s[kStatExclusive] = mExclusive.load() ? 1.0f : 0.0f;
    s[kStatInputChannels] = static_cast<float>(mInChannels);
    s[kStatCompGainReduction] = mChain.compGainReductionDb.exchange(0.0f);
    s[kStatPlayerPeak] = mPlayer.takePeak();
    s[kStatInputBurst] = static_cast<float>(mInputBurst);
    s[kStatBridgeState] = static_cast<float>(mBridge.state());
    s[kStatBridgeDrift] = mBridge.driftPpm();
    s[kStatBridgeDriftSource] = static_cast<float>(mBridge.driftSource());
    s[kStatBridgeDelay] = mBridge.delayFrames();
    s[kStatBridgeSplices] = static_cast<float>(mBridge.splices());
    s[kStatInputZeroMs] = mBridge.zeroMs();
    s[kStatInputSignal] = mBridge.hadSignal() ? 1.0f : 0.0f;
    s[kStatInputFlow] = mBridge.inputFlowPercent();
    s[kStatInputChannelUsed] = static_cast<float>(mInputChannel);
    s[kStatAttempt] = static_cast<float>(mAttemptUsed.load());
    s[kStatMmapOut] = static_cast<float>(mMmapOut.load());
    s[kStatMmapIn] = static_cast<float>(mMmapIn.load());
    s[kStatBufferAuto] = mBufRequest.load(std::memory_order_relaxed) == 0 ? 1.0f : 0.0f;
    s[kStatBufferRaises] = static_cast<float>(mBufRaises.load());
    s[kStatOutLatencyMs] = mOutLatencyMs.load();
    s[kStatInLatencyMs] = mInLatencyMs.load();
    s[kStatMmapPolicyOut] = static_cast<float>(mPolicyOut.load());
    s[kStatMmapPolicyIn] = static_cast<float>(mPolicyIn.load());
    s[kStatStartSystemEvents] = static_cast<float>(mStartSystemEvents.load());
    s[kStatUsbStartErrno] = static_cast<float>(mUsbStartErrno.load());
    s[kStatDelayHold] = static_cast<float>(mChain.delayHoldState.load(std::memory_order_relaxed));
    s[kStatPadLayers] = static_cast<float>(mChain.padLayers());
    s[kStatPadFlags] = static_cast<float>(mChain.padFlags());
    s[kStatDelayHold2] = static_cast<float>(mChain.delayHoldState2.load(std::memory_order_relaxed));
    s[kStatPadLayers2] = static_cast<float>(mChain.padLayers(1));
    s[kStatPadFlags2] = static_cast<float>(mChain.padFlags(1));
    s[kStatOutStreamRate] = static_cast<float>(mStatOutRate.load());
    s[kStatInStreamRate] = static_cast<float>(mStatInRate.load());
    s[kStatOutHwRate] = static_cast<float>(mStatOutHw.load());
    s[kStatInHwRate] = static_cast<float>(mStatInHw.load());
    if (mUsbMode.load(std::memory_order_relaxed)) {
        // scheda USB col driver dell'app: niente ponte né buffer di Oboe, i numeri vengono dal driver
        std::unique_lock<std::timed_mutex> lock(mControlMutex, std::try_to_lock); // mai attendere: l'UI chiede spesso
        if (lock.owns_lock() && mUsbDev) {
            const usbaudio::Stats u = mUsbDev->stats();
            if (u.state == 2) s[kStatState] = 2.0f; // scheda staccata o flusso interrotto: l'app riparte come per Oboe
            const double perMs = u.sampleRate / 1000.0, queueMs = u.urbCount * u.urbMs;
            s[kStatLatencyMs] = static_cast<float>(u.latencyMs);
            s[kStatBufferFrames] = static_cast<float>(std::lround(queueMs * perMs));
            s[kStatUsbInterruptions] = static_cast<float>(u.interruptions);
            s[kStatUsbLongestGapMs] = static_cast<float>(u.longestInterruptionMs);
            s[kStatUsbRealigns] = static_cast<float>(u.realigns);
            s[kStatUsbRealignMs] = static_cast<float>(u.realignMs);
            s[kStatUsbQueueMs] = static_cast<float>(queueMs);
            s[kStatUsbQueueStartMs] = static_cast<float>(u.urbCountStart * u.urbMs);
            s[kStatUsbPathFrames] = static_cast<float>(std::lround(queueMs * perMs) + u.fifoTarget);
            s[kStatUsbUnplugged] = u.unplugged ? 1.0f : 0.0f;
            s[kStatXRuns] = static_cast<float>(u.underruns + u.overruns + u.packetErrors + u.outPacketErrors + u.interruptions);
            s[kStatInputChannels] = static_cast<float>(u.inChannels);
            s[kStatUsbRealtime] = u.realtime ? 1.0f : 0.0f;
            s[kStatUsbPauses] = static_cast<float>(u.lateWakeups);
            s[kStatUsbMaxPauseMs] = static_cast<float>(u.maxGapMs);
            forwardUsbLog();
        }
        s[kStatUsbDirect] = 1.0f;
        s[kStatInputUnderruns] = 0.0f;
        s[kStatBridgeMargin] = 0.0f;
        s[kStatBridgeDelay] = 0.0f;
        s[kStatBridgeDrift] = 0.0f;
        s[kStatBridgeDriftSource] = 0.0f;
        s[kStatBridgeSplices] = 0.0f;
        s[kStatInputZeroMs] = mUsbZeroMs.load(std::memory_order_relaxed);
        s[kStatInputSignal] = mUsbSignal.load(std::memory_order_relaxed) ? 1.0f : 0.0f;
        s[kStatInputFlow] = 100.0f; // ingresso e uscita sono la stessa scheda: ogni callback porta l'ingresso
        s[kStatBufferAuto] = 0.0f;
    }
    std::memcpy(out, s, sizeof(float) * std::min(n, static_cast<int>(kNumStats)));
}

// =====================================================================================
//                                   THREAD AUDIO
// =====================================================================================
oboe::DataCallbackResult AudioEngine::onAudioReady(oboe::AudioStream* outStream, void* audioData,
                                                   int32_t numFrames) noexcept {
    if (!mFtzEnabled) { enableFlushToZero(); mFtzEnabled = true; }
    const int64_t t0 = nowNanos();

    auto* out = static_cast<float*>(audioData);
    oboe::AudioStream* in = mInput.get();
    const int32_t outCh = mOutChannels;
    mFramesOut += numFrames;

    // «Latenza minima» cambiata a motore acceso: nuova prova della scorta d'ingresso e, in automatico, buffer dal nuovo inizio
    if (mReprime.exchange(false, std::memory_order_relaxed)) {
        const bool on = mMinLatency.load(std::memory_order_relaxed);
        mBridge.setMinLatency(on);
        if (mBufApplied == 0) {
            mAutoStart = latency::autoStartBursts(0, on);
            setOutputBursts(outStream, std::min(mAutoStart, mBufMax));
            mFramesAtRaise = mFramesOut;
        }
    }
    // ADPF: la sessione si apre una volta, dal thread audio (tid giusto), mentre l'uscita è ancora in silenzio
    if (!mHintTried) {
        mHintTried = true;
        const int32_t b = mFramesPerBurst.load(std::memory_order_relaxed);
        mHint.open(gettid(), latency::adpfTargetNanos(b > 0 ? b : numFrames, mOutStreamRate)); // burst dello stream: sua frequenza
    }

    // 1. Tutto l'ingresso disponibile nel ponte. Lettura non bloccante (timeout 0): MAI attendere nel thread audio.
    for (int guard = 0; guard < 16; ++guard) {
        auto res = in->read(mInInterleaved.data(), mMaxFrames, 0);
        if (!res) {
            if (res.error() == oboe::Result::ErrorDisconnected) {
                // Scheda d'ingresso scollegata: fermiamo tutto, l'UI riavvia con i nuovi dispositivi.
                mRunning = false;
                mDisconnected = true;
                std::memset(out, 0, sizeof(float) * numFrames * outCh);
                return oboe::DataCallbackResult::Stop;
            }
            break;
        }
        const int32_t got = res.value();
        if (got <= 0) break;
        if (mInputOff.load(std::memory_order_relaxed))
            std::memset(mInInterleaved.data(), 0, sizeof(float) * static_cast<size_t>(got) * mInChannels);
        if (!mInConv.active()) {
            mChkRaw.observe(mInInterleaved.data() + mInputChannel, got, mInChannels);
            mBridge.push(mInInterleaved.data(), got);
        } else {
            // scheda a un'altra frequenza: livelli dai dati così come arrivano, chitarra convertita alla frequenza del motore
            mBridge.meter(mInInterleaved.data(), got);
            const float* src = mInInterleaved.data() + mInputChannel;
            float* mono = mInMono.data();
            for (int32_t i = 0; i < got; ++i) mono[i] = src[static_cast<size_t>(i) * mInChannels];
            mChkRaw.observe(mono, got);
            const float* convIn[1] = {mono};
            float* convOut[1] = {mInConverted.data()};
            const int made = mInConv.process(convIn, got, convOut, static_cast<int>(mInConverted.size()));
            mBridge.pushMono(mInConverted.data(), made);
        }
        if (got < mMaxFrames) break;
    }

    // 2. La chitarra esce dal ponte (sempre i campioni chiesti: silenzio con dissolvenza se l'ingresso manca) e va nella catena
    if (!mOutConv.active()) {
        int32_t done = 0;
        while (done < numFrames) {
            const int32_t n = std::min(numFrames - done, mMaxFrames);
            processBlock(n);
            checkEngineOut(n);
            mChkOut.observe(mLeft.data(), n); // senza conversione l'uscita verso la scheda è quella del motore
            interleave(out + static_cast<size_t>(done) * outCh, mLeft.data(), mRight.data(), n, outCh);
            done += n;
        }
    } else {
        // scheda a un'altra frequenza: il motore produce i frame che servono alla sua frequenza, il convertitore li porta
        // a quella dello stream (88 o 89 frame a 44,1 kHz per 96 a 48 kHz)
        int32_t done = 0;
        while (done < numFrames) {
            const int32_t dn = std::min(numFrames - done, mMaxFrames);
            int32_t need = mOutConv.inputNeeded(dn);
            int32_t made = 0;
            float* oL = mOutL.data();
            float* oR = mOutR.data();
            while (need > 0) {
                const int32_t n = std::min(need, mMaxFrames);
                processBlock(n);
                checkEngineOut(n);
                const float* convIn[2] = {mLeft.data(), mRight.data()};
                float* convOut[2] = {oL + made, oR + made};
                made += mOutConv.process(convIn, n, convOut, dn - made);
                need -= n;
            }
            if (made < dn) { // bastava la storia del convertitore
                const float* none[2] = {mLeft.data(), mRight.data()};
                float* convOut[2] = {oL + made, oR + made};
                made += mOutConv.process(none, 0, convOut, dn - made);
            }
            if (made < dn) { std::memset(oL + made, 0, sizeof(float) * (dn - made)); std::memset(oR + made, 0, sizeof(float) * (dn - made)); }
            mChkOut.process(oL, dn);
            mChkOut.nonFinite += sanitize(oR, dn);
            interleave(out + static_cast<size_t>(done) * outCh, oL, oR, dn, outCh);
            done += dn;
        }
    }

    // 3. Manutenzione periodica (ogni 16 callback): xrun e buffer automatico, deriva dai timestamp, latenza
    if ((++mCallbackCounter & 15u) == 0) maintenance(outStream, in);

    // Carico CPU = tempo speso / tempo disponibile (filtrato: sale subito, scende lentamente)
    const float spent = static_cast<float>(nowNanos() - t0) * 1.0e-9f;
    const float budget = static_cast<float>(numFrames) * mInvDeviceRate; // numFrames sono frame dello stream
    const float load = spent / budget;
    const float prev = mCpuLoad.load(std::memory_order_relaxed);
    mCpuLoad.store(load > prev ? load : prev + 0.05f * (load - prev), std::memory_order_relaxed);
    // per il riassunto della sessione: carico medio e massimo, callback oltre il tempo, frame per callback
    mCpuSum += load;
    if (load > mCpuPeak) mCpuPeak = load;
    if (load > 1.0f) ++mCpuOver;
    if (mCpuCount++ == 0 || numFrames < mCbMin) mCbMin = numFrames;
    if (numFrames > mCbMax) mCbMax = numFrames;
    // ADPF: durata del lavoro di questa callback, riportata a un burst intero
    const int64_t hintNs = latency::adpfNormalizedNanos(nowNanos() - t0, mFramesPerBurst.load(std::memory_order_relaxed), numFrames);
    if (hintNs > 0) mHint.report(hintNs);

    return oboe::DataCallbackResult::Continue;
}

void AudioEngine::processBlock(int32_t n) noexcept {
    mBridge.pull(mMono.data(), n);
    processMono(n);
}

void AudioEngine::processMono(int32_t n) noexcept {
    float* mono = mMono.data();
    mChkDi.process(mono, n); // la chitarra come entra nella catena, alla frequenza del motore

    if (!mProbe.process(mono, mLeft.data(), mRight.data(), n, mPreparedRate)) { // misura della latenza: solo clic
        const bool recording = mRecorder.armed();
        if (recording) std::memcpy(mDiRec.data(), mono, sizeof(float) * n); // DI = ingresso dal vivo
        // sessione della pagina Rec: tracce registrate (ed eventuale DI da ri-amplificare al posto dell'ingresso)
        bool hasDi = false;
        rec::SessionPlayer::BlockInfo si;
        const bool advanced = mSession.process(mSessL.data(), mSessR.data(), mReampDi.data(), hasDi, si, n);
        if (hasDi && !recording) std::memcpy(mono, mReampDi.data(), sizeof(float) * n);

        mTuner.push(mono, n); // accordatore: segnale grezzo, prima di guadagno ed effetti (no-op se chiuso)
        mChain.process(mono, mLeft.data(), mRight.data(), n, mParams);
        if (recording) {
            std::memcpy(mWetL.data(), mLeft.data(), sizeof(float) * n);
            std::memcpy(mWetR.data(), mRight.data(), sizeof(float) * n);
        }
        // loop station (§7z43): registra la chitarra elaborata, il loop si somma dopo (sopra base e sessione)
        engine::Clicks loopClicks;
        const int64_t nowNs = std::chrono::duration_cast<std::chrono::nanoseconds>(std::chrono::steady_clock::now().time_since_epoch()).count();
        const bool loopOut = mStation.process(mLeft.data(), mRight.data(), mLoopL.data(), mLoopR.data(), n, nowNs, loopClicks);
        const bool loopClick = mStation.clicking();
        // base del play-along, dopo la catena chitarra
        mPlayer.process(mLeft.data(), mRight.data(), n, recording ? mBaseL.data() : nullptr, recording ? mBaseR.data() : nullptr);
        if (advanced) {
            float* l = mLeft.data();
            float* r = mRight.data();
            for (int32_t i = 0; i < n; ++i) { l[i] = dsp::safetyClip(l[i] + mSessL[i]); r[i] = dsp::safetyClip(r[i] + mSessR[i]); }
        }
        if (loopOut) {
            float* l = mLeft.data();
            float* r = mRight.data();
            for (int32_t i = 0; i < n; ++i) { l[i] = dsp::safetyClip(l[i] + mLoopL[i]); r[i] = dsp::safetyClip(r[i] + mLoopR[i]); }
        }
        // battiti che il metronomo segue in questo blocco: della sessione o del brano che suonano (§7z39)
        const engine::Clicks* followed = si.following ? &si.clicks : mPlayer.following() ? &mPlayer.clicks() : nullptr;
        if (recording) {
            const rec::LoopSource src = mRecorder.loopSource();
            const bool wasStarted = mRecorder.started();
            rec::Recorder::PushInfo pi;
            pi.sessionPos = si.start;
            pi.clock = si.clock;
            pi.sessionAdvancing = advanced;
            // inizio di un giro: la sessione su A, oppure si sente A nel Player (§7z38)
            // (dopo il passaggio dal Player i giri dell'overdub continuo seguono la sessione)
            pi.mark = src == rec::LoopSource::Session || (src == rec::LoopSource::Player && mRecorder.handedOff()) ? si.markAt
                    : src == rec::LoopSource::Player ? mPlayer.markAt() : -1;
            const bool wasHanded = mRecorder.handedOff();
            const int end = mRecorder.push(mDiRec.data(), mWetL.data(), mWetR.data(), mBaseL.data(), mBaseR.data(), n, pi);
            if (!wasStarted && src == rec::LoopSource::None && mRecorder.started()) {
                // registrazione libera partita con questo blocco: dove cade il clic libero rispetto al primo campione
                const engine::Metronome::Phase ph = mMetro.phase();
                if (ph.valid && !(followed && mMetro.follows())) {
                    mRecMetroNext.store(ph.next, std::memory_order_relaxed);
                    mRecMetroBeat.store(ph.beat, std::memory_order_relaxed);
                    mRecMetroPeriod.store(ph.period, std::memory_order_relaxed);
                    mRecMetroMeter.store(ph.meter, std::memory_order_relaxed);
                    mRecMetroValid.store(true, std::memory_order_release);
                }
            }
            if (end >= 0 && src == rec::LoopSource::Player && !wasHanded) {
                // il giro del Player è registrato: dal blocco dopo suona la sessione (base del giro + take), in loop, dal punto
                // esatto in cui è il Player; il Player sfuma (dissolvenza incrociata di ~5 ms fra due suoni identici)
                const int64_t pre = mRecorder.preFrames();
                const int64_t len = mRecorder.passFrames();
                mSession.startLoopFrom(pre + (n - end), pre, pre + len);
                mPlayer.setPlaying(false);
            }
        }
        // metronomo (§7z39): sui battiti della sessione o del brano che suonano, altrimenti al suo tempo; solo in uscita.
        // Mentre la loop station batte il suo clic (sulla griglia del loop) quello dell'app tace
        {
            if (!loopClick) mMetro.process(mLeft.data(), mRight.data(), n, followed);
            mLoopMetro.process(mLeft.data(), mRight.data(), n, &loopClicks);
            if (mMetro.on() || loopClick) {
                float* l = mLeft.data();
                float* r = mRight.data();
                for (int32_t i = 0; i < n; ++i) { l[i] = dsp::safetyClip(l[i]); r[i] = dsp::safetyClip(r[i]); }
            }
        }
    }

    // Mute dell'uscita (accordatore) con rampa lineare: nessun click
    const float target = mOutputMuted.load(std::memory_order_relaxed) ? 0.0f : 1.0f;
    if (mMuteGain != target || target == 0.0f) {
        float g = mMuteGain;
        float* l = mLeft.data();
        float* r = mRight.data();
        for (int32_t i = 0; i < n; ++i) {
            g = target > g ? std::min(target, g + mMuteStep) : std::max(target, g - mMuteStep);
            l[i] *= g;
            r[i] *= g;
        }
        mMuteGain = g;
    }
}

void AudioEngine::checkEngineOut(int32_t n) noexcept {
    mChkEngine.process(mLeft.data(), n);
    mChkEngine.nonFinite += sanitize(mRight.data(), n);
}

int64_t AudioEngine::sanitize(float* x, int32_t n) noexcept {
    int64_t bad = 0;
    for (int32_t i = 0; i < n; ++i) {
        if (!std::isfinite(x[i])) { x[i] = 0.0f; ++bad; }
    }
    return bad;
}

void AudioEngine::publishSignal() noexcept {
    const SignalCheck* taps[4] = {&mChkRaw, &mChkDi, &mChkEngine, &mChkOut};
    constexpr auto rl = std::memory_order_relaxed;
    for (int i = 0; i < 4; ++i) {
        mSig.jumps[i].store(taps[i]->jumps, rl);
        mSig.frames[i].store(taps[i]->frames, rl);
        mSig.first[i].store(taps[i]->firstAt, rl);
        mSig.last[i].store(taps[i]->lastAt, rl);
        mSig.rate[i].store(taps[i]->rate(), rl);
    }
    mSig.nonFinite.store(mChkDi.nonFinite + mChkEngine.nonFinite + mChkOut.nonFinite, rl);
    mSig.over.store(mChkOut.over, rl);
    mSig.peak.store(mChkOut.peak, rl);
    mSig.callbacks.store(mCpuCount, rl);
    mSig.cpuSum.store(mCpuSum, rl);
    mSig.cpuMax.store(mCpuPeak, rl);
    mSig.cpuOver.store(mCpuOver, rl);
    mSig.cbMin.store(mCbMin, rl);
    mSig.cbMax.store(mCbMax, rl);
}

AudioEngine::SignalReport AudioEngine::signalReport() const noexcept {
    constexpr auto rl = std::memory_order_relaxed;
    SignalReport r;
    int64_t* jumps[4] = {&r.rawJumps, &r.diJumps, &r.engineJumps, &r.outJumps};
    double* perMin[4] = {&r.rawPerMin, &r.diPerMin, &r.enginePerMin, &r.outPerMin};
    for (int i = 0; i < 4; ++i) {
        const int64_t j = mSig.jumps[i].load(rl), f = mSig.frames[i].load(rl);
        const int64_t a = mSig.first[i].load(rl), z = mSig.last[i].load(rl);
        const double fs = mSig.rate[i].load(rl) > 0.0 ? mSig.rate[i].load(rl) : 48000.0;
        *jumps[i] = j;
        *perMin[i] = f > 0 ? 60.0 * fs * static_cast<double>(j) / static_cast<double>(f) : 0.0;
        r.firstSec[i] = a >= 0 ? static_cast<double>(a) / fs : -1.0;
        r.lastSec[i] = z >= 0 ? static_cast<double>(z) / fs : -1.0;
    }
    r.nonFinite = mSig.nonFinite.load(rl);
    r.over = mSig.over.load(rl);
    r.outPeak = mSig.peak.load(rl);
    r.callbacks = mSig.callbacks.load(rl);
    r.cpuAvg = r.callbacks > 0 ? mSig.cpuSum.load(rl) / static_cast<double>(r.callbacks) : 0.0;
    r.cpuMax = mSig.cpuMax.load(rl);
    r.cpuOver = mSig.cpuOver.load(rl);
    r.framesMin = mSig.cbMin.load(rl);
    r.framesMax = mSig.cbMax.load(rl);
    r.inXruns = mSig.inXruns.load(rl);
    return r;
}

std::string AudioEngine::signalText() const {
    const SignalReport s = signalReport();
    if (s.callbacks <= 0) return "";
    auto first = [&](int i) { return s.firstSec[i] >= 0.0 ? s.firstSec[i] : 0.0; };
    char b[640];
    std::snprintf(b, sizeof b,
                  "ingresso %.0f, chitarra nel motore %.0f, uscita del motore %.0f, verso la scheda %.0f (totali %lld/%lld/%lld/%lld, "
                  "primi a %.2f/%.2f/%.2f/%.2f s) · valori non validi %lld · oltre 0 dBFS %lld (picco %.2f) · CPU media %.0f %%, "
                  "massima %.0f %%, callback oltre il tempo %lld su %lld · xrun d'ingresso %d · callback da %d a %d frame",
                  s.rawPerMin, s.diPerMin, s.enginePerMin, s.outPerMin, static_cast<long long>(s.rawJumps),
                  static_cast<long long>(s.diJumps), static_cast<long long>(s.engineJumps), static_cast<long long>(s.outJumps),
                  first(0), first(1), first(2), first(3), static_cast<long long>(s.nonFinite), static_cast<long long>(s.over),
                  static_cast<double>(s.outPeak), 100.0 * s.cpuAvg, 100.0 * s.cpuMax, static_cast<long long>(s.cpuOver),
                  static_cast<long long>(s.callbacks), s.inXruns, s.framesMin, s.framesMax);
    return b;
}

void AudioEngine::interleave(float* dst, const float* l, const float* r, int32_t n, int32_t outCh) noexcept {
    if (outCh == 2) {
        for (int32_t i = 0; i < n; ++i) { dst[2 * i] = l[i]; dst[2 * i + 1] = r[i]; }
    } else if (outCh == 1) {
        for (int32_t i = 0; i < n; ++i) dst[i] = 0.5f * (l[i] + r[i]);
    } else {
        for (int32_t i = 0; i < n; ++i) {
            float* f = dst + static_cast<size_t>(i) * outCh;
            f[0] = l[i]; f[1] = r[i];
            for (int32_t c = 2; c < outCh; ++c) f[c] = 0.0f;
        }
    }
}

bool AudioEngine::setOutputBursts(oboe::AudioStream* out, int32_t bursts) noexcept {
    auto res = out->setBufferSizeInFrames(bursts * mOutBurst);
    if (!res) return false;
    mBufBursts = std::max(1, (res.value() + mOutBurst - 1) / mOutBurst);
    mBufferFrames.store(res.value(), std::memory_order_relaxed);
    return true;
}

void AudioEngine::maintenance(oboe::AudioStream* out, oboe::AudioStream* in) noexcept {
    const double rate = mOutStreamRate > 0 ? mOutStreamRate : 48000.0;  // frame dello stream d'uscita (xrun, buffer)
    const double inRate = mInStreamRate > 0 ? mInStreamRate : rate;
    // xrun e buffer: scelta cambiata a motore acceso, oppure in automatico un burst in più per ogni grappolo di xrun
    auto xr = out->getXRunCount();
    if (xr) {
        const int32_t x = xr.value();
        mXRuns.store(x, std::memory_order_relaxed);
        const int32_t req = mBufRequest.load(std::memory_order_relaxed);
        if (req != mBufApplied) {
            mBufApplied = req;
            if (req > 0) setOutputBursts(out, req);
            mFramesAtRaise = mFramesOut;
            mXrunsSeen = x;
        } else if (mBufApplied == 0) {
            const int msSinceStart = static_cast<int>(1000.0 * static_cast<double>(mFramesOut) / rate);
            const int msSinceRaise = static_cast<int>(1000.0 * static_cast<double>(mFramesOut - mFramesAtRaise) / rate);
            if (msSinceStart < latency::kAutoSettleMs) {
                mXrunsSeen = x; // assestamento: non conta
            } else if (x > mXrunsSeen) {
                // un burst in più; gli xrun dello stesso grappolo (entro la pausa minima) vengono solo contati
                const int32_t next = latency::autoBufferBursts(mBufBursts, mBufMax, true, msSinceRaise);
                if (next != mBufBursts && setOutputBursts(out, next)) {
                    mBufRaises.fetch_add(1, std::memory_order_relaxed);
                    mFramesAtRaise = mFramesOut;
                }
                mXrunsSeen = x;
            }
        } else {
            mXrunsSeen = x;
        }
    }
    publishSignal(); // controllo del segnale leggibile dagli altri thread (rapporto a motore acceso)
    // Deriva fra ingresso e uscita: timestamp dei due stream ogni 128 callback (la stima usa un campione ogni ~0,5 s)
    if ((mCallbackCounter & 127u) == 0) {
        // ogni stream con la sua frequenza nominale: con la conversione nel motore le due possono essere diverse
        auto ti = in->getTimestamp(CLOCK_MONOTONIC);
        if (ti) mInRate.add(ti.value().position, ti.value().timestamp, inRate);
        auto to = out->getTimestamp(CLOCK_MONOTONIC);
        if (to) mOutRate.add(to.value().position, to.value().timestamp, rate);
        const double ri = mInRate.rate(4.0) / inRate, ro = mOutRate.rate(4.0) / rate;
        mBridge.setDriftHint(ri > 0.0 && ro > 0.0 ? ri / ro - 1.0 : 0.0, ri > 0.0 && ro > 0.0);
    }
    // Latenza stimata: uscita + ingresso (timestamp, se il dispositivo li dà) + ritardo del ponte
    if ((mCallbackCounter & 255u) == 0) {
        auto lo = out->calculateLatencyMillis();
        auto li = in->calculateLatencyMillis();
        const float outMs = lo ? static_cast<float>(lo.value()) : -1.0f;
        const float inMs = li ? static_cast<float>(li.value()) : -1.0f;
        mOutLatencyMs.store(outMs, std::memory_order_relaxed);
        mInLatencyMs.store(inMs, std::memory_order_relaxed);
        const float bridgeMs = 1000.0f * mBridge.delayFrames() * mInvSampleRate;
        const float outPart = outMs >= 0.0f ? outMs : 1000.0f * static_cast<float>(mBufBursts * mOutBurst) / static_cast<float>(rate);
        const float inPart = inMs >= 0.0f ? inMs : 1000.0f * static_cast<float>(mInputBurst) / static_cast<float>(inRate);
        const float convMs = static_cast<float>(1000.0 * (mInConv.delaySeconds() + mOutConv.delaySeconds()));
        mLatencyMs.store(outPart + inPart + bridgeMs + convMs, std::memory_order_relaxed);
    }
}

// =====================================================================================
//                                   REGISTRAZIONE
// =====================================================================================
std::string AudioEngine::recStart(const std::string& diPath, const std::string& wetPath, const std::string& basePath, bool waitSession) {
    std::unique_lock<std::timed_mutex> lock(mControlMutex, std::defer_lock);
    if (!lock.try_lock_for(std::chrono::seconds(4))) return busyMessage();
    if (!mRunning.load()) return "Accendi l'audio per registrare.";
    if (waitSession) mSession.setReamp(-1); // in sovraincisione la catena serve alla chitarra dal vivo
    mRecMetroValid.store(false, std::memory_order_release);
    const std::string err = mRecorder.start(diPath, wetPath, basePath, static_cast<int>(mPreparedRate), waitSession, true);
    if (err.empty()) {
        mSession.setExtend(true);
        diag::log("Registrazione avviata (%s%s%s), %.0f Hz", diPath.empty() ? "" : "DI ", wetPath.empty() ? "" : "chitarra ",
                  basePath.empty() ? "" : "base", mPreparedRate);
    } else {
        diag::log("Registrazione non avviata: %s", err.c_str());
    }
    return err;
}

std::string AudioEngine::recStartLoop(const std::string& diPath, const std::string& wetPath, const std::string& basePath, int source,
                                      int64_t passFrames, int64_t tailFrames, bool continuous) {
    std::unique_lock<std::timed_mutex> lock(mControlMutex, std::defer_lock);
    if (!lock.try_lock_for(std::chrono::seconds(4))) return busyMessage();
    if (!mRunning.load()) return "Accendi l'audio per registrare.";
    const rec::LoopSource src = source == 2 ? rec::LoopSource::Player : rec::LoopSource::Session;
    if (src == rec::LoopSource::Session) mSession.setReamp(-1); // la catena serve alla chitarra dal vivo
    const std::string err =
        mRecorder.startLoop(diPath, wetPath, basePath, static_cast<int>(mPreparedRate), src, passFrames, tailFrames, continuous);
    if (err.empty()) {
        mSession.setExtend(true);
        diag::log("%s del loop in registrazione (%s, %.2f s), %.0f Hz", continuous ? "Overdub continuo" : "Giro",
                  src == rec::LoopSource::Player ? "Player" : "sessione", static_cast<double>(passFrames) / mPreparedRate, mPreparedRate);
    } else {
        diag::log("Giro del loop non avviato: %s", err.c_str());
    }
    return err;
}

rec::Recorder::Result AudioEngine::recStop() {
    const rec::Recorder::Result r = mRecorder.stop(mRunning.load());
    mSession.setExtend(false);
    if (r.frames > 0 || r.overflow > 0)
        diag::log("Registrazione fermata: %.1f s, %lld frame persi%s", static_cast<double>(r.frames) / mPreparedRate,
                  static_cast<long long>(r.overflow), r.writeError ? ", ERRORE DI SCRITTURA" : "");
    return r;
}

std::string AudioEngine::sessionSetLayout(const std::string& json) {
    std::vector<rec::TrackSpec> specs;
    int rate = 48000;
    try {
        const auto j = nlohmann::json::parse(json);
        rate = j.value("rate", 48000);
        for (const auto& t : j.value("tracks", nlohmann::json::array())) {
            rec::TrackSpec s;
            s.path = t.value("path", std::string());
            s.start = t.value("start", static_cast<int64_t>(0));
            s.latency = t.value("latency", static_cast<int64_t>(0));
            s.gain = t.value("gain", 1.0f);
            s.mute = t.value("mute", false);
            s.reamp = t.value("reamp", false);
            s.growing = t.value("growing", false);
            s.expectFrames = t.value("expect", static_cast<int64_t>(0));
            if (t.contains("activeFrom")) s.activeFrom = t.value("activeFrom", static_cast<int64_t>(0));
            s.fileFrom = t.value("from", static_cast<int64_t>(0));
            if (t.contains("to")) s.fileTo = t.value("to", static_cast<int64_t>(0));
            specs.push_back(std::move(s));
        }
    } catch (...) {
        return "descrizione della sessione non valida";
    }
    std::unique_lock<std::timed_mutex> lock(mControlMutex, std::defer_lock);
    if (!lock.try_lock_for(std::chrono::seconds(4))) return busyMessage();
    return mSession.setLayout(specs, rate, mRunning.load());
}

void AudioEngine::sessionClear() {
    std::unique_lock<std::timed_mutex> lock(mControlMutex, std::defer_lock);
    if (!lock.try_lock_for(std::chrono::seconds(4))) return;
    mSession.clear(mRunning.load());
}

std::string AudioEngine::render(const std::string& jobJson) {
    rec::ChainSpec cs;
    {
        std::unique_lock<std::timed_mutex> lock(mControlMutex, std::defer_lock);
        if (!lock.try_lock_for(std::chrono::seconds(4))) return busyMessage();
        mParams.snapshot(cs.params);
        const EffectChain::Topology topo = mChain.requestedTopology();
        cs.topoCount = topo.n;
        for (int i = 0; i < topo.n; ++i) cs.topo[i] = topo.item[i];
        cs.split = topo.split;
        for (int s = 0; s < EffectChain::kNumSlots; ++s) {
            if (mChain.slot(s).hasModel()) cs.modelJson[s] = mModelJson[s];
            cs.slim[s] = mChain.slot(s).slimSize();
            if (mChain.ir(s).has()) cs.ir[s] = mIrSource[s];
        }
        for (int k = 0; k < 2; ++k) {
            cs.pedalJson[k] = mChain.pedal(k).has() ? mPedalJson[k] : std::string();
            cs.pedalSlim[k] = mPedalSize[k];
            const int slot = EffectChain::irFxSlot(k);
            if (mChain.ir(slot).has()) cs.ir[slot] = mIrSource[slot];
        }
    }
    mRenderCancel.store(false);
    const auto t0 = std::chrono::steady_clock::now();
    const std::string err = rec::renderSession(jobJson, cs, mRenderProgress, mRenderCancel);
    diag::log("Esportazione %s in %.1f s%s%s", err.empty() ? "completata" : "non riuscita",
              std::chrono::duration<double>(std::chrono::steady_clock::now() - t0).count(), err.empty() ? "" : ": ", err.c_str());
    return err;
}

void AudioEngine::onErrorAfterClose(oboe::AudioStream* stream, oboe::Result error) noexcept {
    // Tipicamente ErrorDisconnected (scheda USB scollegata). L'UI rileva lo stato e riavvia.
    // Gli errori di stream già chiusi da noi (un tentativo d'apertura scartato) si ignorano.
    if (stream != mActiveOut.load() && stream != mActiveIn.load()) {
        diag::log("Errore su uno stream già scartato: %s", oboe::convertToText(error));
        return;
    }
    LOGE("Stream chiuso per errore: %s", oboe::convertToText(error));
    diag::log("Stream di %s chiuso dal sistema: %s", stream == mActiveOut.load() ? "uscita" : "ingresso", oboe::convertToText(error));
    mRunning = false;
    mDisconnected = true;
}

} // namespace engine

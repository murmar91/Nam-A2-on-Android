#include "AAudioHost.h"

#include <dlfcn.h>
#include <sched.h>

#include <algorithm>
#include <chrono>
#include <cstring>
#include <thread>

#include "UsbLog.h"

namespace usbaudio {

namespace {

#ifdef SCHED_RESET_ON_FORK
constexpr int kResetOnFork = SCHED_RESET_ON_FORK;
#else
constexpr int kResetOnFork = 0x40000000;
#endif

/// Funzioni di libaaudio.so prese a runtime: chiamarle direttamente renderebbe la libreria non caricabile su Android 7.
struct Api {
    aaudio_result_t (*createBuilder)(AAudioStreamBuilder**) = nullptr;
    void (*setDirection)(AAudioStreamBuilder*, aaudio_direction_t) = nullptr;
    void (*setPerformanceMode)(AAudioStreamBuilder*, aaudio_performance_mode_t) = nullptr;
    void (*setSharingMode)(AAudioStreamBuilder*, aaudio_sharing_mode_t) = nullptr;
    void (*setFormat)(AAudioStreamBuilder*, aaudio_format_t) = nullptr;
    void (*setChannelCount)(AAudioStreamBuilder*, int32_t) = nullptr;
    void (*setDataCallback)(AAudioStreamBuilder*, AAudioStream_dataCallback, void*) = nullptr;
    void (*setErrorCallback)(AAudioStreamBuilder*, AAudioStream_errorCallback, void*) = nullptr;
    void (*setDeviceId)(AAudioStreamBuilder*, int32_t) = nullptr;
    aaudio_result_t (*openStream)(AAudioStreamBuilder*, AAudioStream**) = nullptr;
    aaudio_result_t (*deleteBuilder)(AAudioStreamBuilder*) = nullptr;
    aaudio_result_t (*requestStart)(AAudioStream*) = nullptr;
    aaudio_result_t (*requestStop)(AAudioStream*) = nullptr;
    aaudio_result_t (*close)(AAudioStream*) = nullptr;
    int32_t (*getChannelCount)(AAudioStream*) = nullptr;
    aaudio_format_t (*getFormat)(AAudioStream*) = nullptr;
    aaudio_performance_mode_t (*getPerformanceMode)(AAudioStream*) = nullptr;
    int32_t (*getFramesPerBurst)(AAudioStream*) = nullptr;
    int32_t (*getSampleRate)(AAudioStream*) = nullptr;
    int32_t (*getDeviceId)(AAudioStream*) = nullptr;
    const char* (*resultText)(aaudio_result_t) = nullptr; // facoltativa
    bool ok = false;
};

template <typename F>
bool load(void* lib, const char* name, F& f) {
    f = reinterpret_cast<F>(dlsym(lib, name));
    return f != nullptr;
}

const Api& api() {
    static const Api a = [] {
        Api r;
        void* lib = dlopen("libaaudio.so", RTLD_NOW | RTLD_LOCAL); // non si chiude più: la usano le callback
        if (lib == nullptr) return r;
        r.ok = load(lib, "AAudio_createStreamBuilder", r.createBuilder) &&
               load(lib, "AAudioStreamBuilder_setDirection", r.setDirection) &&
               load(lib, "AAudioStreamBuilder_setPerformanceMode", r.setPerformanceMode) &&
               load(lib, "AAudioStreamBuilder_setSharingMode", r.setSharingMode) &&
               load(lib, "AAudioStreamBuilder_setFormat", r.setFormat) &&
               load(lib, "AAudioStreamBuilder_setChannelCount", r.setChannelCount) &&
               load(lib, "AAudioStreamBuilder_setDataCallback", r.setDataCallback) &&
               load(lib, "AAudioStreamBuilder_setErrorCallback", r.setErrorCallback) &&
               load(lib, "AAudioStreamBuilder_openStream", r.openStream) &&
               load(lib, "AAudioStreamBuilder_delete", r.deleteBuilder) &&
               load(lib, "AAudioStream_requestStart", r.requestStart) &&
               load(lib, "AAudioStream_requestStop", r.requestStop) &&
               load(lib, "AAudioStream_close", r.close) &&
               load(lib, "AAudioStream_getChannelCount", r.getChannelCount) &&
               load(lib, "AAudioStream_getFormat", r.getFormat) &&
               load(lib, "AAudioStream_getPerformanceMode", r.getPerformanceMode) &&
               load(lib, "AAudioStream_getFramesPerBurst", r.getFramesPerBurst) &&
               load(lib, "AAudioStream_getSampleRate", r.getSampleRate) &&
               load(lib, "AAudioStreamBuilder_setDeviceId", r.setDeviceId) && load(lib, "AAudioStream_getDeviceId", r.getDeviceId);
        load(lib, "AAudio_convertResultToText", r.resultText);
        return r;
    }();
    return a;
}

std::string text(aaudio_result_t r) {
    const Api& a = api();
    if (a.resultText != nullptr)
        if (const char* t = a.resultText(r); t != nullptr) return t;
    return "errore " + std::to_string(r);
}

/// Il thread chiamante è in tempo reale? (priorità in prio)
bool realtimeNow(int& prio) {
    const int policy = sched_getscheduler(0) & ~kResetOnFork;
    if (policy != SCHED_FIFO && policy != SCHED_RR) return false;
    sched_param sp{};
    sched_getparam(0, &sp);
    prio = sp.sched_priority;
    return true;
}

} // namespace

AAudioHost::~AAudioHost() { closeStream(); }

bool AAudioHost::run(std::function<void()> loop, std::string& why) {
    const Api& a = api();
    if (!a.ok) {
        why = "AAudio non disponibile (serve Android 8)";
        return false;
    }
    if (mDeviceId <= 0) {
        // senza un dispositivo Android manderebbe lo stream dove va la musica, cioè sulla scheda USB appena presa dal
        // driver (con la Zoom H4n faceva cadere il servizio audio): meglio un thread del driver
        why = "nessuna uscita del telefono per lo stream silenzioso";
        return false;
    }
    closeStream();
    AAudioStreamBuilder* b = nullptr;
    aaudio_result_t r = a.createBuilder(&b);
    if (r != AAUDIO_OK || b == nullptr) {
        why = "AAudio: " + text(r);
        return false;
    }
    a.setDirection(b, AAUDIO_DIRECTION_OUTPUT);
    a.setPerformanceMode(b, AAUDIO_PERFORMANCE_MODE_LOW_LATENCY); // percorso veloce: è quello che ha il thread in tempo reale
    a.setSharingMode(b, AAUDIO_SHARING_MODE_SHARED);              // senza dati il mixer suona silenzio
    a.setFormat(b, AAUDIO_FORMAT_PCM_FLOAT);
    a.setChannelCount(b, 2);
    a.setDeviceId(b, mDeviceId); // un'uscita del telefono, non la scheda USB (vedi AAudioHost.h)
    a.setDataCallback(b, &AAudioHost::onData, this);
    a.setErrorCallback(b, &AAudioHost::onError, this);
    r = a.openStream(b, &mStream);
    a.deleteBuilder(b);
    if (r != AAUDIO_OK || mStream == nullptr) {
        mStream = nullptr;
        why = "apertura dello stream AAudio: " + text(r);
        return false;
    }
    const int32_t channels = std::max<int32_t>(1, a.getChannelCount(mStream));
    const aaudio_format_t format = a.getFormat(mStream);
    // il buffer della callback si azzera: float (chiesto) o 16 bit; altro non dovrebbe capitare, si azzera il minimo
    mBytesPerFrame = static_cast<size_t>(channels) * (format == AAUDIO_FORMAT_PCM_FLOAT ? 4u : 2u);
    {
        std::lock_guard<std::mutex> lk(mLock);
        mLoop = std::move(loop);
        mState = State::Waiting;
        mPriority = 0;
    }
    r = a.requestStart(mStream);
    if (r != AAUDIO_OK) {
        {
            std::lock_guard<std::mutex> lk(mLock);
            mState = State::Abandoned;
        }
        closeStream();
        why = "avvio dello stream AAudio: " + text(r);
        return false;
    }
    std::unique_lock<std::mutex> lk(mLock);
    mCv.wait_for(lk, std::chrono::milliseconds(1500), [&] { return mState != State::Waiting; });
    if (mState == State::Running) {
        const int prio = mPriority;
        lk.unlock();
        const bool lowLatency = a.getPerformanceMode(mStream) == AAUDIO_PERFORMANCE_MODE_LOW_LATENCY;
        const int32_t dev = a.getDeviceId(mStream);
        const std::string where = dev == mDeviceId ? "dispositivo " + std::to_string(dev) + " del telefono"
                                                   : "dispositivo " + std::to_string(dev) + " invece di " + std::to_string(mDeviceId);
        logf("Thread USB prestato da AAudio: tempo reale, priorità %d (stream silenzioso, %s, %d Hz, burst %d frame%s)", prio,
             where.c_str(), a.getSampleRate(mStream), a.getFramesPerBurst(mStream), lowLatency ? ", bassa latenza" : "");
        return true;
    }
    const bool refused = mState == State::Refused;
    mState = State::Abandoned; // una callback in ritardo non deve più far partire il ciclo
    lk.unlock();
    closeStream();
    why = refused ? "Android non ha messo in tempo reale il thread di AAudio" : "nessuna callback di AAudio in 1,5 s";
    return false;
}

void AAudioHost::join() {
    {
        std::unique_lock<std::mutex> lk(mLock);
        mCv.wait(lk, [&] { return mState != State::Running; });
    }
    closeStream(); // la callback è uscita (o sta uscendo) con STOP: chiudere lo stream attende il suo thread
    std::lock_guard<std::mutex> lk(mLock);
    mState = State::Idle;
    mLoop = nullptr;
}

void AAudioHost::closeStream() {
    if (mStream == nullptr) return;
    const Api& a = api();
    a.requestStop(mStream);
    a.close(mStream);
    mStream = nullptr;
}

aaudio_data_callback_result_t AAudioHost::onData(AAudioStream*, void* user, void* data, int32_t frames) {
    auto* h = static_cast<AAudioHost*>(user);
    if (data != nullptr && frames > 0) std::memset(data, 0, static_cast<size_t>(frames) * h->mBytesPerFrame);
    {
        std::lock_guard<std::mutex> lk(h->mLock);
        if (h->mState != State::Waiting) return AAUDIO_CALLBACK_RESULT_STOP; // già usato, oppure run() ha rinunciato
    }
    // Android alza la priorità del thread quando crea la traccia veloce: può arrivare qualche millisecondo dopo
    int prio = 0;
    bool rt = realtimeNow(prio);
    for (int i = 0; i < 30 && !rt; ++i) {
        std::this_thread::sleep_for(std::chrono::milliseconds(10));
        rt = realtimeNow(prio);
    }
    {
        std::lock_guard<std::mutex> lk(h->mLock);
        if (h->mState != State::Waiting) return AAUDIO_CALLBACK_RESULT_STOP;
        h->mState = rt ? State::Running : State::Refused;
        h->mPriority = prio;
        h->mCv.notify_all();
        if (!rt) return AAUDIO_CALLBACK_RESULT_STOP;
    }
    h->mLoop(); // il ciclo del driver: torna quando il driver si ferma
    {
        std::lock_guard<std::mutex> lk(h->mLock);
        h->mState = State::Finished;
        h->mCv.notify_all();
    }
    return AAUDIO_CALLBACK_RESULT_STOP;
}

void AAudioHost::onError(AAudioStream*, void*, aaudio_result_t error) {
    // stream staccato (per esempio cuffie collegate): il ciclo del driver continua lo stesso nel thread della callback
    logf("AAudio: lo stream silenzioso segnala \"%s\" (il thread USB continua)", text(error).c_str());
}

} // namespace usbaudio

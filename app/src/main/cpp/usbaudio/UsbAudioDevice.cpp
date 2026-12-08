#include "UsbAudioDevice.h"

#include <algorithm>
#include <cerrno>
#include <chrono>
#include <cstdint>
#include <cmath>
#include <cstring>
#include <ctime>
#include <iterator>

#include <sched.h>
#include <sys/resource.h>
#include <sys/syscall.h>
#include <unistd.h>

#include "UacFormat.h"
#include "UsbLog.h"

namespace usbaudio {

namespace {

constexpr int kTagCapture = 1, kTagPlayback = 2, kTagFeedback = 3;
constexpr int kPauseWait = 0, kPauseSubmit = 1, kPauseWork = 2; // fase del ciclo in cui è passata una pausa del thread USB

// Richieste di classe audio
constexpr uint8_t kReqCur = 0x01;      // UAC2: CUR (lettura e scrittura); UAC1: SET_CUR
constexpr uint8_t kReqRange = 0x02;    // UAC2: RANGE
constexpr uint8_t kUac1GetCur = 0x81;  // UAC1: GET_CUR
constexpr uint16_t kSamFreq = 0x0100;  // CS_SAM_FREQ_CONTROL (UAC2) / SAMPLING_FREQ_CONTROL (UAC1), << 8
constexpr uint16_t kClockSelector = 0x0100;
constexpr uint8_t kInInterface = 0xA1, kOutInterface = 0x21, kInEndpoint = 0xA2, kOutEndpoint = 0x22;
constexpr unsigned kTimeoutMs = 1000;

#ifdef SCHED_RESET_ON_FORK
constexpr int kResetOnFork = SCHED_RESET_ON_FORK;
#else
constexpr int kResetOnFork = 0x40000000;
#endif

int64_t nowNs() noexcept {
    timespec ts{};
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return static_cast<int64_t>(ts.tv_sec) * 1000000000LL + ts.tv_nsec;
}

uint32_t le24(const uint8_t* p) { return p[0] | (p[1] << 8) | (static_cast<uint32_t>(p[2]) << 16); }
uint32_t le32(const uint8_t* p) { return le24(p) | (static_cast<uint32_t>(p[3]) << 24); }

/// URB tolto dal kernel (annullato, scheda staccata): non si rimanda.
bool cancelled(int status) noexcept {
    return status == -ENOENT || status == -ECONNRESET || status == -ESHUTDOWN || status == -ENODEV;
}

/// Nuovo invio di un URB rifiutato per un motivo passeggero (memoria del kernel, risorsa occupata): si riprova.
bool transientSubmitError(int r) noexcept { return r == -ENOMEM || r == -EAGAIN || r == -EBUSY || r == -EINTR; }

/// Richiesta di controllo fallita per uno stallo o un errore di trasmissione: può riuscire riprovando.
bool transientControlError(int r) noexcept {
    return r == -EPIPE || r == -EPROTO || r == -EILSEQ || r == -ETIMEDOUT || r == -ETIME;
}

const char* syncText(SyncMode m) {
    switch (m) {
    case SyncMode::Feedback: return "feedback della scheda";
    case SyncMode::Nominal: return "frequenza nominale";
    case SyncMode::Trimmed: return "nominale corretta sulla scorta";
    case SyncMode::Mirror: return "pacchetti d'ingresso (stesso clock della scheda)";
    default: return "nessuna uscita";
    }
}

pid_t currentTid() noexcept { return static_cast<pid_t>(syscall(SYS_gettid)); }

} // namespace

int packetErrorKind(int status) noexcept {
    switch (-status) {
    case EXDEV: return kErrMissed;
    case EPROTO:
    case EILSEQ: return kErrTransfer;
    case EOVERFLOW: return kErrOverflow;
    case ECOMM:
    case ENOSR: return kErrBandwidth;
    default: return kErrOther;
    }
}

std::string packetErrorText(const uint64_t* counts) {
    static const char* const kNames[kPacketErrorKinds] = {"saltati (EXDEV)", "trasmissione (EPROTO)", "troppi dati (EOVERFLOW)",
                                                          "banda (ECOMM)", "altri"};
    std::string out;
    for (int i = 0; i < kPacketErrorKinds; ++i)
        if (counts[i] > 0) out += (out.empty() ? "" : ", ") + std::string(kNames[i]) + " " + std::to_string(counts[i]);
    return out;
}

UsbAudioDevice::UsbAudioDevice(std::unique_ptr<UsbTransport> transport) : mUsb(std::move(transport)) {}

UsbAudioDevice::~UsbAudioDevice() { close(); }

void UsbAudioDevice::setLoopHost(std::unique_ptr<LoopHost> host) {
    std::lock_guard<std::mutex> lk(mControl);
    if (!mHostRunning) mHost = std::move(host);
}

// =====================================================================================
//                                 APERTURA E CHIUSURA
// =====================================================================================

std::string UsbAudioDevice::open(const uint8_t* descriptors, size_t size) {
    std::lock_guard<std::mutex> lk(mControl);
    if (mOpen) return {};
    const std::string err = parseDescriptors(descriptors, size, mInfo);
    if (!err.empty()) return err;
    mFn = mInfo.mainFunction();
    if (mFn < 0) {
        std::string why;
        for (const AudioFunction& f : mInfo.functions)
            for (const StreamAlt& a : f.alts)
                if (!a.supported && why.find(a.why) == std::string::npos) why += (why.empty() ? "" : "; ") + a.why;
        return "nessun flusso audio gestito dal driver" + (why.empty() ? std::string() : " (" + why + ")");
    }
    const AudioFunction& fn = function();
    mSpeed = mUsb->speed();
    if (mSpeed == UsbSpeed::Unknown) {
        mSpeed = guessSpeed();
        logf("Velocità USB non leggibile (kernel senza USBDEVFS_GET_SPEED): dai descrittori, %s", speedName(mSpeed));
    }
    mHs = microframes(mSpeed);
    std::vector<uint8_t> ifaces = fn.streamingInterfaces();
    ifaces.insert(ifaces.begin(), fn.controlInterface);
    for (uint8_t i : ifaces) {
        const int r = mUsb->claimInterface(i);
        if (r < 0) {
            for (auto it = mClaimed.rbegin(); it != mClaimed.rend(); ++it) mUsb->releaseInterface(*it);
            mClaimed.clear();
            return "interfaccia " + std::to_string(i) + " non disponibile: " + errText(r);
        }
        mClaimed.push_back(i);
    }
    restInterfaces();
    mOpen = true;
    logf("Scheda aperta, %s\n%s", speedName(mSpeed), usbaudio::describe(mInfo).c_str());
    mCores = readCpuCores();
    mFastMask = fastCoreMask(mCores);
    logf("Core del telefono: %s · thread USB %s", describeCores(mCores).c_str(),
         mFastMask != 0 ? ("sui core " + cpuListText(mFastMask)).c_str() : "su tutti i core (non si distinguono quelli veloci)");
    if (mSpeed == UsbSpeed::Super || mSpeed == UsbSpeed::SuperPlus)
        logf("Nota: collegata in USB 3. Se compaiono pacchetti con errore prova un cavo USB 2.0: la banda basta (anche "
             "20+20 canali a 96 kHz) e il collegamento è più robusto, soprattutto con adattatori OTG.");
    return {};
}

UsbSpeed UsbAudioDevice::guessSpeed() {
    // La velocità si legge con USBDEVFS_GET_SPEED, che manca nei kernel prima del 5.2 (telefoni usciti con Android 10 o
    // prima). Sbagliarla vuol dire contare i pacchetti 8 volte troppo o troppo poco. Indizi, dal più certo:
    if (mInfo.bcdUSB >= 0x0300) return UsbSpeed::Super; // i descrittori USB 3 si vedono solo in SuperSpeed
    if (mInfo.bcdUSB < 0x0200) return UsbSpeed::Full;   // scheda USB 1.1
    for (const AudioFunction& f : mInfo.functions)
        for (const StreamAlt& a : f.alts) {
            if (!a.data.present()) continue;
            // più transazioni per microframe, pacchetti oltre 1023 byte, intervalli diversi da 1: solo in alta velocità
            if (((a.data.maxPacketRaw >> 11) & 0x03) != 0 || (a.data.maxPacketRaw & 0x7ff) > 1023 || a.data.interval > 1)
                return UsbSpeed::High;
            // un pacchetto che non contiene un millisecondo di audio alla frequenza più bassa: pacchetti da 125 µs.
            // UAC2 non elenca le frequenze nei descrittori: si suppone la più bassa possibile (indizio debole ma sicuro)
            if (!a.supported) continue;
            uint32_t lowest = 8000;
            if (!a.rates.empty()) lowest = *std::min_element(a.rates.begin(), a.rates.end());
            else if (a.rateMax > 0) lowest = a.rateMin;
            if (static_cast<uint64_t>(a.data.maxPacketBytes()) < static_cast<uint64_t>(lowest / 1000) * static_cast<uint64_t>(a.frameBytes()))
                return UsbSpeed::High;
        }
    // il descrittore "device qualifier" lo ha solo una scheda capace dell'alta velocità (le altre rispondono con un errore)
    uint8_t q[10] = {};
    const int r = mUsb->control(0x80, 0x06, 0x0600, 0, q, sizeof q, kTimeoutMs);
    return r >= 10 && q[1] == 0x06 ? UsbSpeed::High : UsbSpeed::Full;
}

void UsbAudioDevice::close() {
    std::lock_guard<std::mutex> lk(mControl);
    stopLocked();
    if (!mOpen) return;
    restInterfaces();
    for (auto it = mClaimed.rbegin(); it != mClaimed.rend(); ++it) mUsb->releaseInterface(*it);
    mClaimed.clear();
    mOpen = false;
    logf("Scheda chiusa: interfacce restituite ad Android");
}

void UsbAudioDevice::restInterfaces() {
    if (mFn < 0) return;
    for (uint8_t i : function().streamingInterfaces()) mUsb->setInterface(i, 0);
}

std::string UsbAudioDevice::describe() const {
    if (mFn < 0) return {};
    return usbaudio::describe(mInfo) + "Collegamento: " + speedName(mSpeed) + "\n";
}

int UsbAudioDevice::maxChannels(bool capture) const {
    if (mFn < 0) return 0;
    int n = 0;
    for (const StreamAlt& a : function().alts)
        if (a.supported && a.capture == capture) n = std::max(n, static_cast<int>(a.channels));
    return n;
}

// =====================================================================================
//                                 FORMATI E FREQUENZA
// =====================================================================================

const StreamAlt* UsbAudioDevice::chooseAlt(bool capture, uint32_t rate) const {
    const StreamAlt* most = nullptr;  // più canali, poi più bit
    const StreamAlt* least = nullptr; // endpoint più piccolo fra quelli che bastano al chiamante, poi come sopra
    const int need = capture ? mNeedCapCh : 1;
    auto better = [](const StreamAlt& a, const StreamAlt* b, bool smallest) {
        if (b == nullptr) return true;
        if (smallest && a.data.maxPacketBytes() != b->data.maxPacketBytes()) return a.data.maxPacketBytes() < b->data.maxPacketBytes();
        if (a.channels != b->channels) return a.channels > b->channels;
        return a.bitResolution > b->bitResolution;
    };
    const uint64_t units = static_cast<uint64_t>(unitsPerSecond(mHs));
    for (const StreamAlt& a : function().alts) {
        if (!a.supported || a.capture != capture || !a.supportsRate(rate)) continue;
        // il pacchetto deve contenere almeno i frame nominali (arrotondati per eccesso)
        const int shift = intervalShift(a.data.interval, mHs);
        const uint64_t perPacket = ((static_cast<uint64_t>(rate) << shift) + units - 1) / units;
        if (perPacket * static_cast<uint64_t>(a.frameBytes()) > static_cast<uint64_t>(a.data.maxPacketBytes())) continue;
        if (better(a, most, false)) most = &a;
        if (a.channels >= need && better(a, least, true)) least = &a;
    }
    // il formato più piccolo solo se il controller del telefono ha rifiutato quello più grande (StartOptions::smallerFormat)
    return mSmallerFormat && least != nullptr ? least : most;
}

uint8_t UsbAudioDevice::clockFor(const StreamAlt& a) const {
    const AudioFunction& fn = function();
    if (const Terminal* t = fn.terminal(a.terminalLink); t != nullptr && t->clockId != 0) return t->clockId;
    for (const ClockEntity& c : fn.clocks)
        if (c.subtype == 0x0A) return c.id;
    return fn.clocks.empty() ? 0 : fn.clocks.front().id;
}

const ClockEntity* UsbAudioDevice::resolveClock(uint8_t id) {
    const AudioFunction& fn = function();
    for (int guard = 0; guard < 8; ++guard) {
        const ClockEntity* c = fn.clock(id);
        if (c == nullptr) return nullptr;
        if (c->subtype == 0x0A) return c;
        if (c->sources.empty()) return nullptr;
        if (c->subtype == 0x0B) { // selettore: si segue l'ingresso scelto
            uint8_t pin = 0;
            const int r = mUsb->control(kInInterface, kReqCur, kClockSelector, static_cast<uint16_t>((c->id << 8) | fn.controlInterface), &pin, 1,
                                        kTimeoutMs);
            id = (r == 1 && pin >= 1 && pin <= c->sources.size()) ? c->sources[pin - 1u] : c->sources[0];
        } else {
            id = c->sources[0];
        }
    }
    return nullptr;
}

std::vector<uint32_t> UsbAudioDevice::clockRates(uint8_t sourceId) {
    const AudioFunction& fn = function();
    const auto index = static_cast<uint16_t>((sourceId << 8) | fn.controlInterface);
    uint8_t head[2] = {0, 0};
    int r = mUsb->control(kInInterface, kReqRange, kSamFreq, index, head, 2, kTimeoutMs);
    if (r < 2) {
        logf("Clock %u: elenco delle frequenze non disponibile (%s)", sourceId, errText(r).c_str());
        return {};
    }
    const int n = head[0] | (head[1] << 8);
    if (n <= 0 || n > 64) return {};
    std::vector<uint8_t> buf(2 + 12 * static_cast<size_t>(n));
    r = mUsb->control(kInInterface, kReqRange, kSamFreq, index, buf.data(), static_cast<uint16_t>(buf.size()), kTimeoutMs);
    if (r < 2) return {};
    std::vector<uint32_t> rates;
    for (int i = 0; i < n && 2 + 12 * i + 12 <= r; ++i) {
        const uint8_t* s = buf.data() + 2 + 12 * i;
        const uint32_t lo = le32(s), hi = le32(s + 4), res = le32(s + 8);
        if (lo == hi) {
            rates.push_back(lo);
        } else {
            for (uint32_t s2 : kStandardRates)
                if (s2 >= lo && s2 <= hi && (res == 0 || (s2 - lo) % res == 0)) rates.push_back(s2);
        }
    }
    return rates;
}

bool UsbAudioDevice::setClockRate(uint8_t clockId, uint32_t rate, std::string& error) {
    const ClockEntity* c = resolveClock(clockId);
    if (c == nullptr) {
        error = "clock " + std::to_string(clockId) + " della scheda non trovato";
        return false;
    }
    const auto index = static_cast<uint16_t>((c->id << 8) | function().controlInterface);
    uint8_t cur[4] = {};
    int r = mUsb->control(kInInterface, kReqCur, kSamFreq, index, cur, 4, kTimeoutMs);
    if (r == 4 && le32(cur) == rate) return true;
    if ((c->controls & 0x03) != 0x03) {
        if (r != 4) {
            // clock fisso che non dice la sua frequenza: si prosegue (con l'ingresso, la misura dei primi pacchetti dice quella vera)
            logf("Clock %u: frequenza non leggibile (%s) né programmabile: proseguo a %u Hz", c->id, errText(r).c_str(), rate);
            return true;
        }
        error = "la frequenza del clock della scheda non si può cambiare (ora " + std::to_string(le32(cur)) + " Hz)";
        return false;
    }
    uint8_t v[4] = {static_cast<uint8_t>(rate), static_cast<uint8_t>(rate >> 8), static_cast<uint8_t>(rate >> 16), static_cast<uint8_t>(rate >> 24)};
    r = mUsb->control(kOutInterface, kReqCur, kSamFreq, index, v, 4, kTimeoutMs);
    if (r != 4) {
        error = "la scheda non accetta " + std::to_string(rate) + " Hz: " + errText(r);
        return false;
    }
    // alcune schede impiegano qualche millisecondo ad agganciare il nuovo clock
    for (int i = 0; i < 10; ++i) {
        r = mUsb->control(kInInterface, kReqCur, kSamFreq, index, cur, 4, kTimeoutMs);
        if (r == 4 && le32(cur) == rate) {
            logf("Clock %u impostato a %u Hz", c->id, rate);
            return true;
        }
        if (r != 4) break; // la lettura non funziona: si tiene buona la scrittura
        std::this_thread::sleep_for(std::chrono::milliseconds(20));
    }
    if (r != 4) {
        logf("Clock %u: impostato a %u Hz (la scheda non permette di rileggerlo)", c->id, rate);
        return true;
    }
    // qualche scheda accetta la frequenza ma continua a riportare quella di prima: come snd-usb-audio si prosegue. Con
    // l'ingresso, la misura dei primi pacchetti dice a che frequenza lavora davvero (e il chiamante riparte a quella)
    logf("Clock %u: la scheda riporta %u Hz dopo la richiesta di %u Hz: proseguo", c->id, le32(cur), rate);
    return true;
}

bool UsbAudioDevice::setEndpointRate(uint8_t endpoint, uint32_t rate) {
    uint8_t v[3] = {static_cast<uint8_t>(rate), static_cast<uint8_t>(rate >> 8), static_cast<uint8_t>(rate >> 16)};
    int r = mUsb->control(kOutEndpoint, kReqCur, kSamFreq, endpoint, v, 3, kTimeoutMs);
    if (r != 3) {
        logf("UAC1: impostazione di %u Hz sull'endpoint 0x%02x: %s", rate, endpoint, errText(r).c_str());
        return false;
    }
    uint8_t cur[3] = {};
    r = mUsb->control(kInEndpoint, kUac1GetCur, kSamFreq, endpoint, cur, 3, kTimeoutMs);
    if (r == 3 && le24(cur) != rate) {
        logf("UAC1: l'endpoint 0x%02x riporta %u Hz invece di %u", endpoint, le24(cur), rate);
        return false;
    }
    return true;
}

std::vector<uint32_t> UsbAudioDevice::sampleRates() {
    std::lock_guard<std::mutex> lk(mControl);
    std::vector<uint32_t> out;
    if (!mOpen) return out;
    const AudioFunction& fn = function();
    if (fn.uacVersion >= 2) {
        std::vector<uint8_t> seen;
        for (const StreamAlt& a : fn.alts) {
            if (!a.supported) continue;
            const ClockEntity* c = resolveClock(clockFor(a));
            if (c == nullptr || std::find(seen.begin(), seen.end(), c->id) != seen.end()) continue;
            seen.push_back(c->id);
            const std::vector<uint32_t> r = clockRates(c->id);
            out.insert(out.end(), r.begin(), r.end());
        }
        if (out.empty()) { // la scheda non dà l'elenco: si provano le frequenze standard (start() verifica sul clock)
            logf("Il clock non dà l'elenco delle frequenze: propongo quelle standard");
            out.assign(std::begin(kStandardRates), std::end(kStandardRates));
        }
    } else {
        for (const StreamAlt& a : fn.alts) {
            if (!a.supported) continue;
            if (!a.rates.empty()) {
                out.insert(out.end(), a.rates.begin(), a.rates.end());
            } else if (a.rateMax > 0) {
                for (uint32_t s : kStandardRates)
                    if (s >= a.rateMin && s <= a.rateMax) out.push_back(s);
            }
        }
    }
    std::sort(out.begin(), out.end());
    out.erase(std::unique(out.begin(), out.end()), out.end());
    // scheda con ingresso e uscita: solo le frequenze che vanno in tutte e due le direzioni (una cuffia USB con l'uscita a
    // 48 kHz e il microfono a 16 kHz non ne ha: partirebbe senza ingresso). Con una direzione sola, le sue.
    const bool both = fn.has(true) && fn.has(false);
    out.erase(std::remove_if(out.begin(), out.end(),
                             [&](uint32_t r) {
                                 const bool in = chooseAlt(true, r) != nullptr, pb = chooseAlt(false, r) != nullptr;
                                 return both ? !(in && pb) : !(in || pb);
                             }),
              out.end());
    return out;
}

uint32_t UsbAudioDevice::currentSampleRate() {
    std::lock_guard<std::mutex> lk(mControl);
    if (!mOpen) return 0;
    const AudioFunction& fn = function();
    for (const StreamAlt& a : fn.alts) {
        if (!a.supported) continue;
        if (fn.uacVersion >= 2) {
            const ClockEntity* c = resolveClock(clockFor(a));
            if (c == nullptr) continue;
            uint8_t cur[4] = {};
            if (mUsb->control(kInInterface, kReqCur, kSamFreq, static_cast<uint16_t>((c->id << 8) | fn.controlInterface), cur, 4, kTimeoutMs) == 4)
                return le32(cur);
        } else if (a.uac1FreqControl) {
            uint8_t cur[3] = {};
            if (mUsb->control(kInEndpoint, kUac1GetCur, kSamFreq, a.data.address, cur, 3, kTimeoutMs) == 3) return le24(cur);
        }
    }
    return 0;
}

// =====================================================================================
//                                 AVVIO E ARRESTO
// =====================================================================================

void UsbAudioDevice::setupStream(Stream& s, const StreamAlt* a, const StartOptions& o) const {
    s.alt = a;
    if (a == nullptr) return;
    s.endpoint = a->data.address;
    s.shift = intervalShift(a->data.interval, mHs);
    s.packetBytes = a->data.maxPacketBytes();
    s.frameBytes = a->frameBytes();
    s.maxFrames = s.packetBytes / s.frameBytes;
    const int packetUs = (mHs ? 125 : 1000) << s.shift;
    s.packetsPerUrb = std::clamp((o.urbMicros + packetUs / 2) / packetUs, 1, kMaxIsoPackets);
    s.urbMs = s.packetsPerUrb * packetUs / 1000.0;
}

void UsbAudioDevice::setupFeedback(Stream& s, const StreamAlt* a, const StartOptions& o) const {
    s.alt = a;
    if (a == nullptr || !a->feedback.present()) { s.alt = nullptr; return; }
    s.endpoint = a->feedback.address;
    s.shift = intervalShift(a->feedback.interval, mHs);
    s.packetBytes = std::max(3, a->feedback.maxPacketBytes());
    const int packetUs = (mHs ? 125 : 1000) << s.shift;
    s.packetsPerUrb = std::clamp(o.urbMicros / packetUs, 1, kMaxIsoPackets);
    s.urbMs = s.packetsPerUrb * packetUs / 1000.0;
}

bool UsbAudioDevice::allocUrbs(Stream& s, int count, int tag) {
    if (!s.active()) return true;
    s.urbs = std::vector<IsoUrb>(static_cast<size_t>(count)); // dimensione fissa: il trasporto tiene puntatori agli elementi
    s.buffers.assign(static_cast<size_t>(count), std::vector<uint8_t>());
    for (size_t i = 0; i < s.urbs.size(); ++i) {
        IsoUrb& u = s.urbs[i];
        s.buffers[i].assign(static_cast<size_t>(s.packetBytes) * static_cast<size_t>(s.packetsPerUrb), 0);
        u.endpoint = s.endpoint;
        u.buffer = s.buffers[i].data();
        u.bufferSize = static_cast<int>(s.buffers[i].size());
        u.numPackets = s.packetsPerUrb;
        u.tag = tag;
        if (mUsb->prepareUrb(u) < 0) return false;
    }
    return true;
}

void UsbAudioDevice::freeStreams() {
    for (Stream* s : {&mCap, &mPb, &mFb}) {
        for (IsoUrb& u : s->urbs) mUsb->releaseUrb(u);
        *s = Stream{};
    }
}

std::string UsbAudioDevice::start(const StartOptions& o, AudioCallback* cb) {
    std::lock_guard<std::mutex> lk(mControl);
    std::string err = startLocked(o, cb);
    if (!err.empty() && mAllMissed && o.restartOnAllMissed) {
        // primo avvio con tutti i pacchetti d'ingresso saltati dal controller (EXDEV): visto due volte sul Teclast con la
        // Scarlett, e il secondo avvio andava. Si riparte da capo: interfacce a riposo, una pausa, frequenza e formato di nuovo
        logf("Tutti i pacchetti d'ingresso tornano saltati (EXDEV): riattivo l'interfaccia e riprovo");
        std::this_thread::sleep_for(std::chrono::milliseconds(100));
        err = startLocked(o, cb);
    }
    return err;
}

std::string UsbAudioDevice::startLocked(const StartOptions& o, AudioCallback* cb) {
    mAllMissed = false;
    if (!mOpen) return "scheda non aperta";
    if (mRunning.load()) return "il driver è già avviato";
    if (mThread.joinable() || mHostRunning) stopLocked(); // sessione precedente finita da sola (scheda staccata o errore)

    const AudioFunction& fn = function();
    const uint32_t rate = o.sampleRate;
    mSubmitErrno = 0;
    mDetectedRate = 0;
    mSmallerFormat = o.smallerFormat;
    mNeedCapCh = std::max(1, o.captureChannels);
    const StreamAlt* cap = o.capture ? chooseAlt(true, rate) : nullptr;
    const StreamAlt* pb = o.playback ? chooseAlt(false, rate) : nullptr;
    if (o.capture && cap == nullptr && fn.has(true)) logf("Ingresso: nessun formato della scheda funziona a %u Hz", rate);
    if (o.playback && pb == nullptr && fn.has(false)) logf("Uscita: nessun formato della scheda funziona a %u Hz", rate);
    if (cap == nullptr && pb == nullptr) return "la scheda non ha flussi audio utilizzabili a " + std::to_string(rate) + " Hz";

    // 1. interfacce a riposo, 2. frequenza sul clock (UAC2), 3. formato, 4. frequenza sugli endpoint (UAC1)
    restInterfaces();
    std::string err;
    if (fn.uacVersion >= 2) {
        std::vector<uint8_t> done;
        for (const StreamAlt* a : {cap, pb}) {
            if (a == nullptr) continue;
            const uint8_t clk = clockFor(*a);
            if (clk == 0 || std::find(done.begin(), done.end(), clk) != done.end()) continue;
            if (!setClockRate(clk, rate, err)) return err;
            done.push_back(clk);
        }
    }
    for (const StreamAlt* a : {cap, pb}) {
        if (a == nullptr) continue;
        int r = mUsb->setInterface(a->interfaceNumber, a->altSetting);
        // Stallo o errore di trasmissione passeggero (Zoom H4n sul Galaxy Tab A8: EPIPE al primo avvio, bene a quello dopo):
        // si riprova due volte. La banda che manca (ENOSPC) o la scheda staccata (ENODEV) non cambiano riprovando.
        for (int i = 1; i <= 2 && transientControlError(r); ++i) {
            logf("Interfaccia %d alt %d: %s, riprovo (%d)", a->interfaceNumber, a->altSetting, errText(r).c_str(), i);
            std::this_thread::sleep_for(std::chrono::milliseconds(50 * i));
            r = mUsb->setInterface(a->interfaceNumber, a->altSetting);
        }
        if (r < 0) {
            mSubmitErrno = -r; // xHCI controlla qui la banda (ENOSPC): il chiamante può riprovare col formato più piccolo
            restInterfaces();
            return "la scheda non accetta il formato (interfaccia " + std::to_string(a->interfaceNumber) + " alt " +
                   std::to_string(a->altSetting) + "): " + errText(r);
        }
    }
    if (fn.uacVersion == 1)
        for (const StreamAlt* a : {cap, pb})
            if (a != nullptr && a->uac1FreqControl) setEndpointRate(a->data.address, rate);

    // flussi e buffer del thread USB
    mRate = rate;
    mCb = cb;
    mMaxCb = std::clamp(o.maxCallbackFrames, 16, 8192);
    mUrbCount = std::clamp(o.urbCount, 2, 32);
    setupStream(mCap, cap, o);
    setupStream(mPb, pb, o);
    setupFeedback(mFb, pb, o);
    {
        // URB più lunghi di quelli chiesti (piena velocità: un pacchetto dura 1 ms, quindi 0,5 ms x 8 diventerebbe 1 ms x 8,
        // il doppio della latenza voluta): si tiene la durata della coda chiesta, con meno URB
        const double askedMs = o.urbMicros / 1000.0, urbMs = mPb.active() ? mPb.urbMs : mCap.urbMs;
        if (urbMs > askedMs * 1.01)
            mUrbCount = std::clamp(static_cast<int>(askedMs * mUrbCount / urbMs + 0.5), std::min(3, mUrbCount), mUrbCount);
    }
    mInCh = cap != nullptr ? cap->channels : 0;
    mOutCh = pb != nullptr ? pb->channels : 0;
    mDuplex = cap != nullptr && pb != nullptr;
    // Duplex: l'ingresso è il riferimento (stesso clock della scheda). Il feedback esplicito non si usa: se la scheda
    // sbaglia il valore (Tascam), seguirlo vuota o riempie la scorta fra ingresso e uscita.
    if (pb == nullptr) mSync = SyncMode::None;
    else if (!mDuplex) mSync = mFb.active() ? SyncMode::Feedback : SyncMode::Nominal;
    else if (mCap.shift == mPb.shift) mSync = SyncMode::Mirror;
    else mSync = SyncMode::Trimmed;

    const int capFrames = mCap.active() ? mCap.maxFrames * mCap.packetsPerUrb : 0;
    const int pbFrames = mPb.active() ? mPb.maxFrames * mPb.packetsPerUrb : 0;
    mInBuf.assign(static_cast<size_t>(std::max(capFrames, 1)) * static_cast<size_t>(std::max(mInCh, 1)), 0.0f);
    mCbOut.assign(static_cast<size_t>(mMaxCb) * static_cast<size_t>(std::max(mOutCh, 1)), 0.0f);
    mPbBuf.assign(static_cast<size_t>(std::max(pbFrames, 1)) * static_cast<size_t>(std::max(mOutCh, 1)), 0.0f);
    mPbFrames.assign(static_cast<size_t>(std::max(mPb.packetsPerUrb, 1)), 0);

    const uint32_t nominal = nominalQ16(rate, mHs);
    mNominal.reset(rate, mHs, mPb.shift);
    mQ16.reset();
    mFeedback.reset(nominal, nominal + nominal / 2);
    const auto units = static_cast<uint64_t>(unitsPerSecond(mHs));
    auto urbFrames = [&](const Stream& s) {
        return s.active() ? static_cast<int>(((static_cast<uint64_t>(rate) * static_cast<uint64_t>(s.packetsPerUrb)) << s.shift) / units) : 0;
    };
    const int fPb = urbFrames(mPb), fCap = urbFrames(mCap);
    if (mDuplex) {
        // scorta dopo i primi URB d'uscita: un URB d'uscita più metà del più lungo dei due (ordine dei completamenti)
        mFifoTarget = fPb + std::max(fPb, fCap) / 2 + 4;
        mFifoHighExtra = 2 * (fPb + fCap) + 16;
        mFifoHigh = mFifoTarget + mFifoHighExtra;
        // Scorta adattiva: un buco vuol dire che l'ingresso è arrivato in ritardo rispetto all'uscita più di quanto la scorta
        // coprisse (controller o kernel che consegnano gli URB d'ingresso tardi o a gruppi). A ogni buco sale di mezzo URB
        // d'uscita (almeno 0,5 ms, al più 2 ms per passo), fino a 8 ms. Non dipende dalla coda degli URB, che protegge solo
        // dalle pause del thread. Senza buchi resta quella di sempre
        mFifoTargetStart = mFifoTarget;
        mFifoTargetStep = std::clamp(fPb / 2, static_cast<int>(rate / 2000), std::max(1, static_cast<int>(rate / 500)));
        mFifoTargetMax = std::max(mFifoTarget, static_cast<int>(static_cast<uint64_t>(rate) * 8 / 1000));
        mFifo.prepare(std::max(4096, 4 * (mFifoTargetMax + mFifoHighExtra + fPb + fCap)), mOutCh);
        mFifo.write(nullptr, mFifoTarget); // l'uscita la legge solo quando arrivano i primi frame d'ingresso
    } else {
        mFifoTarget = mFifoHigh = mFifoTargetStart = mFifoTargetStep = mFifoTargetMax = mFifoHighExtra = 0;
        mFifo.prepare(1, 1);
    }
    mFifoTargetNow = mFifoTarget;
    {
        // pacchetti d'ingresso con l'audio di più (micro)frame: da 1,5 volte il nominale in su (mai con un clock normale,
        // che sposta i pacchetti di un frame)
        mPktNominal = static_cast<double>(static_cast<uint64_t>(rate) << mCap.shift) / static_cast<double>(units);
        const int ceilPkt = static_cast<int>(std::ceil(mPktNominal));
        mSplitAt = mCap.active() && mPktNominal >= 2.0 ? ceilPkt + std::max(2, ceilPkt / 2) : 0;
        // un microframe saltato sposta l'ingresso di un intervallo rispetto all'uscita: i pacchetti stimati arrivano tutti
        // insieme (un URB d'uscita intero) quando lo spostamento arriva a un URB, i pacchetti doppi uno alla volta prima
        mMatchSpan = mPb.active() ? unitsPerSecond(mHs) >> mPb.shift : 0;
        mLoanHead = mLoanCount = mCreditHead = mCreditCount = 0;
        mShortfall = 0;
        mExcessRem = 0.0;
        mOutPkSeq = 0;
        // livello della scorta controllato su finestre di ~16 ms d'uscita: frame persi senza errore se resta più basso del
        // riferimento di più di un pacchetto per due finestre di fila
        mWinLen = mPb.active() ? std::max(8, static_cast<int>(std::ceil(16.0 / std::max(0.125, mPb.urbMs)))) : 0;
        mConcealThreshold = fCap + ceilPkt + 2;
        mConcealMax = fCap;
        resetWatch();
    }
    mTrimDeadband = 2 + fPb / 16;
    mLevelAvg = mLevelRef = 0.0;
    mLevelCount = mTrimCooldown = 0;
    mMirror.assign(static_cast<size_t>(std::max(64, 4 * mUrbCount * std::max(mCap.packetsPerUrb, 1))), 0);
    mMirrorHead = mMirrorCount = mMirrorCarry = 0;
    mCapNominal.reset(rate, mHs, mCap.shift);
    mInputLive = false;
    for (auto* c : {&mFramesIn, &mFramesOut, &mUnderruns, &mOverruns, &mPacketErrors, &mSubmitErrors, &mTrims, &mOutPacketErrors,
                    &mMirrorMisses, &mLateWakeups, &mMergedPackets, &mConceals, &mConcealedFrames, &mTargetRaises})
        c->store(0);
    for (auto* d : {&mMeasuredRate, &mUsbRate, &mFeedbackHz, &mFeedbackMinHz, &mFeedbackMaxHz, &mMaxGapMs}) d->store(0.0);
    for (auto& p : mPauses) p.store(0);
    for (auto& p : mPausePhase) p.store(0);
    mPauseMigrated = 0;
    mPauseAfterAffinity = 0;
    mLastCpu = -1;
    mAffinityJustApplied = false;
    mMaxGapPhase = -1;
    mMaxGapAtS = 0.0;
    for (auto& d : mArr)
        for (auto& c : d) c.store(0);
    for (int i = 0; i < 2; ++i) {
        mArrMaxMs[i].store(0.0);
        mArrMaxAtS[i].store(0.0);
        mLastDoneNs[i] = 0;
    }
    for (auto* c : {&mPktTotal, &mPktEmpty, &mPktShort, &mPktLong, &mEmptyRunMax}) c->store(0);
    mPktMaxFrames = 0;
    mEmptyRun = 0;
    mHoleN = 0;
    mCapUrbsSeen = 0;
    mFirstUrbLogged = false;
    mFirstUrbReady = false;
    mFirstFramesUrbs = 0;
    for (auto& e : mInErr) e.store(0);
    for (auto& e : mOutErr) e.store(0);
    for (auto& c : mOnCpu) c.store(0);
    mPinMask = o.pinFastCores ? mFastMask : 0;
    mPinned = false;
    mPinErrno = 0;
    mLoopTid = 0;
    mLoopStartNs = 0;
    mEarlyRate = 0.0;
    mIdleUnits = 0;
    mIdleLimit = o.stallTimeoutMs > 0 ? static_cast<int64_t>(unitsPerSecond(mHs)) * o.stallTimeoutMs / 1000 : 0;
    mEarlySkip = unitsPerSecond(mHs) * 16 / 1000;  // i primi 16 ms d'ingresso non contano (partenza della scheda)
    mEarlyWindow = unitsPerSecond(mHs) * 48 / 1000; // poi 48 ms bastano: 44,1 e 48 kHz differiscono di quasi il 9 %
    mEarlyUnits = mEarlyFrames = 0;
    mEarlyDone = false;
    mRateWinUnits = mRateWinFrames = 0;
    mRateOffWins = 0;
    mCheckRate = o.checkRate;
    mRtPriority = 0;
    mRealtime = false;
    mHosted = false;
    mFifoMin = mFifoMax = -1;
    mFifoLevel = mFifo.size();
    mWarm = false;
    mStreamUnits = 0;
    mCbNs = mMaxGapNs = mRateBaseNs = 0;
    mTotalFrames = mRateBaseFrames = mUsbFrames = mUsbPackets = 0;
    mFbMin = mFbMax = 0;
    mFifoMinL = mFifoMaxL = -1;
    {
        // pausa del thread oltre la quale la coda degli URB è quasi vuota (un URB ancora in volo)
        const double urbMs = mPb.active() ? mPb.urbMs : mCap.urbMs;
        mLateGapNs = static_cast<int64_t>(std::max((mUrbCount - 1) * urbMs, 1.5 * urbMs) * 1e6);
    }
    mCpu = 0.0f;
    mFirstData = false;
    mFirstFrames = false;
    mStartPackets = 0;
    mStartMissed = 0;
    {
        std::lock_guard<std::mutex> g(mStatLock);
        mEndTimes = ThreadTimes{};
        mEndNs = 0;
        mSession.startRate = 0.0;
        mSession.pinMask = mPinMask;
        mSession.rate = rate;
        mSession.inCh = mInCh;
        mSession.outCh = mOutCh;
        mSession.fifoTarget = mFifoTarget;
        mSession.sync = mSync;
        mSession.fixedLatencyMs = (mCap.active() ? mCap.urbMs : 0.0) + (mPb.active() ? mUrbCount * mPb.urbMs : 0.0);
        mSession.capUrbMs = mCap.urbMs;
        mSession.pbUrbMs = mPb.urbMs;
        mSession.capPacketMs = 1000.0 * static_cast<double>(1 << mCap.shift) / static_cast<double>(unitsPerSecond(mHs));
    }

    // il feedback ha tanti URB quanti i dati: un blocco del telefono non deve svuotare nemmeno la sua coda
    if (!allocUrbs(mCap, mUrbCount, kTagCapture) || !allocUrbs(mPb, mUrbCount, kTagPlayback) || !allocUrbs(mFb, mUrbCount, kTagFeedback)) {
        freeStreams();
        restInterfaces();
        return "memoria per gli URB non disponibile";
    }
    const std::string submitErr = submitAll();
    if (!submitErr.empty()) {
        // gli URB già accettati si annullano e si raccolgono qui: niente thread (né stream di AAudio) per un avvio fallito
        drainRejected();
        stopLocked();
        mState = 0;
        return submitErr;
    }
    mState = 1;
    mRunning = true;
    startLoop(o);
    // la scheda deve rispondere entro il tempo concesso
    const int waitSteps = std::max(1, o.firstDataTimeoutMs / 10);
    for (int i = 0; i < waitSteps && !mFirstData.load() && mState.load() == 1; ++i)
        std::this_thread::sleep_for(std::chrono::milliseconds(10));
    if (mState.load() != 1 || !mFirstData.load())
        return failedStart("la scheda non trasmette (nessun pacchetto in " + std::to_string(o.firstDataTimeoutMs) + " ms)");
    // con l'ingresso devono arrivare anche i primi frame: una scheda che manda solo pacchetti vuoti (clock esterno senza
    // segnale, formato che non le va) lascerebbe il chiamante acceso ma fermo, perché la callback parte dai frame d'ingresso
    if (mCap.active()) {
        const int frameSteps = std::max(1, o.firstFramesTimeoutMs / 10);
        // solo pacchetti saltati (EXDEV) per allMissedMs: il controller non serve l'endpoint, aspettare non cambia niente
        const uint64_t missedLimit =
            o.allMissedMs > 0 ? std::max<uint64_t>(1, static_cast<uint64_t>(unitsPerSecond(mHs) >> mCap.shift) * static_cast<uint64_t>(o.allMissedMs) / 1000)
                              : 0;
        for (int i = 0; i < frameSteps && !mFirstFrames.load() && mState.load() == 1; ++i) {
            const uint64_t seen = mStartPackets.load(), missed = mStartMissed.load();
            if (missedLimit > 0 && seen >= missedLimit && missed == seen && !mFirstFrames.load()) {
                mAllMissed = true;
                return failedStart("la scheda non manda audio dall'ingresso: " + std::to_string(missed) +
                                   " pacchetti, tutti saltati dal controller USB (EXDEV)");
            }
            std::this_thread::sleep_for(std::chrono::milliseconds(10));
        }
        if (mState.load() != 1 || !mFirstFrames.load()) {
            uint64_t in[kPacketErrorKinds];
            for (int i = 0; i < kPacketErrorKinds; ++i) in[i] = mInErr[i].load();
            const std::string errs = packetErrorText(in);
            return failedStart("la scheda non manda audio dall'ingresso: in " + std::to_string(o.firstFramesTimeoutMs) +
                               " ms solo pacchetti vuoti" + (errs.empty() ? std::string() : " o con errore (" + errs + ")"));
        }
    }
    logFirstUrb();
    // la frequenza che la scheda manda davvero: qualche scheda UAC1 (Zoom H4n) accetta la richiesta ma resta a quella
    // del suo menu. Il motore lavorerebbe a 48 kHz con l'audio a 44,1: suono, IR e accordatore spostati del 9 %
    if (o.checkRate && mCap.active()) {
        for (int i = 0; i < 80 && mEarlyRate.load() <= 0.0 && mState.load() == 1; ++i)
            std::this_thread::sleep_for(std::chrono::milliseconds(5));
        const double seen = mEarlyRate.load();
        {
            std::lock_guard<std::mutex> g(mStatLock);
            mSession.startRate = seen;
        }
        const uint32_t real = seen > 0.0 ? standardRateNear(seen, 0.006) : 0;
        if (real != 0 && real != rate) {
            logf("La scheda manda %u Hz (misurati %.0f) anche se le è stato chiesto %u Hz: la frequenza la decide la scheda "
                 "(dal suo menu)", real, seen, rate);
            stopLocked();
            mState = 0;
            mDetectedRate = real;
            return "la scheda manda " + std::to_string(real) + " Hz invece di " + std::to_string(rate);
        }
    }
    if (mState.load() != 1) return failedStart("la scheda non trasmette"); // flusso interrotto durante l'avvio
    // il thread USB ha già ricevuto i primi URB, quindi ha già fissato la sua priorità
    const std::string thread = std::string(mHostRunning ? std::string("thread di ") + mHost->name() : std::string("thread del driver")) +
                               (mRealtime.load() ? ", tempo reale (priorità " + std::to_string(mRtPriority.load()) + ")"
                                                 : ", nice " + std::to_string(mNice.load()));
    const std::string cores = mPinMask == 0 ? std::string()
                              : mPinned.load() ? ", core " + cpuListText(mPinMask)
                                               : ", core " + cpuListText(mPinMask) + " rifiutati (errore " + std::to_string(mPinErrno.load()) + ")";
    logf("Avviato a %u Hz: ingresso %s, uscita %s, URB %.2f ms x %d, sincronizzazione: %s, scorta %d frame, %s%s", rate,
         cap != nullptr ? (std::to_string(cap->channels) + " canali (interfaccia " + std::to_string(cap->interfaceNumber) + " alt " +
                           std::to_string(cap->altSetting) + ")").c_str()
                        : "spento",
         pb != nullptr ? (std::to_string(pb->channels) + " canali (interfaccia " + std::to_string(pb->interfaceNumber) + " alt " +
                          std::to_string(pb->altSetting) + ")").c_str()
                       : "spenta",
         mPb.active() ? mPb.urbMs : mCap.urbMs, mUrbCount, syncText(mSync), mFifoTargetNow.load(), thread.c_str(), cores.c_str());
    return {};
}

/// Thread di controllo: nel registro com'è tornato il primo URB d'ingresso e dopo quanti URB sono arrivati i primi frame.
void UsbAudioDevice::logFirstUrb() {
    if (!mFirstUrbReady.load(std::memory_order_acquire)) return;
    mFirstUrbReady.store(false, std::memory_order_relaxed); // una volta per avvio
    std::string t;
    for (int i = 0; i < mFirstUrbPackets && i < kFirstUrbShown; ++i) {
        char b[48];
        std::snprintf(b, sizeof b, "%s%d:%s/%u B", i ? ", " : "", i, mFirstUrbStatus[i] == 0 ? "ok" : errText(mFirstUrbStatus[i]).c_str(),
                      static_cast<unsigned>(mFirstUrbBytes[i]));
        t += b;
    }
    logf("Primo URB d'ingresso (%d pacchetti), i primi: %s", mFirstUrbPackets, t.c_str());
    if (const int n = mFirstFramesUrbs.load(std::memory_order_relaxed); n > 0) logf("Ingresso: primi frame dopo %d URB d'ingresso", n);
}

/// Avvio non riuscito dopo la partenza del thread USB: lo ferma e dice perché (il motivo del thread, se c'è, altrimenti `what`).
std::string UsbAudioDevice::failedStart(const std::string& what) {
    logFirstUrb();
    std::string why;
    {
        std::lock_guard<std::mutex> g(mUrbLock);
        why = mLastError;
    }
    stopLocked();
    mState = 0;
    return why.empty() ? what : "la scheda non trasmette: " + why;
}

/// Invio iniziale rifiutato a metà: annulla gli URB già accettati e li raccoglie (thread di controllo, niente thread USB).
void UsbAudioDevice::drainRejected() {
    {
        std::lock_guard<std::mutex> g(mUrbLock);
        mStopping = true;
        for (Stream* s : {&mCap, &mPb, &mFb})
            for (IsoUrb& u : s->urbs)
                if (u.submitted) mUsb->discard(u);
    }
    for (;;) {
        {
            std::lock_guard<std::mutex> g(mUrbLock);
            if (mInFlight <= 0) break;
        }
        IsoUrb* u = nullptr;
        if (mWaitStartNs == 0) mWaitStartNs = nowNs();
        const int r = mUsb->reap(u);
        if (r == -EINTR || r == -EAGAIN) continue;
        std::lock_guard<std::mutex> g(mUrbLock);
        if (r < 0 || u == nullptr) { // scheda staccata nel frattempo: non c'è più niente da raccogliere
            for (Stream* s : {&mCap, &mPb, &mFb})
                for (IsoUrb& x : s->urbs) x.submitted = false;
            mInFlight = 0;
            break;
        }
        u->submitted = false;
        --mInFlight;
    }
}

/// Dal thread USB: il flusso non serve più a niente (ingresso fermo). Annulla gli URB: il ciclo esce da solo, stato 2.
void UsbAudioDevice::abortFromLoop(const std::string& why) {
    std::lock_guard<std::mutex> g(mUrbLock);
    if (mStopping || mAborting) return;
    mAborting = true;
    if (mLastError.empty()) mLastError = why;
    for (Stream* s : {&mCap, &mPb, &mFb})
        for (IsoUrb& u : s->urbs)
            if (u.submitted) mUsb->discard(u);
}

void UsbAudioDevice::startLoop(const StartOptions& o) {
    mHostRunning = false;
    if (o.useLoopHost && mHost != nullptr) {
        std::string why;
        if (mHost->run([this] { threadMain(); }, why)) {
            mHostRunning = true;
            mHosted = true;
            return;
        }
        logf("Thread USB sul thread di %s non disponibile (%s): uso un thread del driver", mHost->name(), why.c_str());
    }
    mThread = std::thread(&UsbAudioDevice::threadMain, this);
}

std::string UsbAudioDevice::submitAll() {
    std::lock_guard<std::mutex> g(mUrbLock);
    mStopping = false;
    mAborting = false;
    mInFlight = 0;
    mRetryCount = mRetryRounds = 0;
    mLastError.clear();
    auto send = [&](IsoUrb& u, const char* what) -> std::string {
        const int r = mUsb->submit(u);
        if (r < 0) {
            mSubmitErrno = -r;
            return std::string("la scheda rifiuta il flusso ") + what + ": " + errText(r) + " (URB " +
                   std::to_string(mInFlight + 1) + " dopo " + std::to_string(mInFlight) + " accettati, " + std::to_string(mUrbCount) +
                   " in coda per direzione)";
        }
        u.submitted = true;
        ++mInFlight;
        return {};
    };
    for (IsoUrb& u : mFb.urbs) {
        for (int i = 0; i < u.numPackets; ++i) u.packets[i] = IsoPacket{static_cast<uint32_t>(mFb.packetBytes), 0, 0};
        if (std::string e = send(u, "di feedback"); !e.empty()) return e;
    }
    for (IsoUrb& u : mCap.urbs) {
        for (int i = 0; i < u.numPackets; ++i) u.packets[i] = IsoPacket{static_cast<uint32_t>(mCap.packetBytes), 0, 0};
        if (std::string e = send(u, "d'ingresso"); !e.empty()) return e;
    }
    for (IsoUrb& u : mPb.urbs) {
        fillPlayback(u, true); // silenzio: il thread USB non è ancora partito
        if (std::string e = send(u, "d'uscita"); !e.empty()) return e;
    }
    mInFlightStat.store(mInFlight, std::memory_order_relaxed);
    return {};
}

/// Sotto mUrbLock: rimanda gli URB il cui invio è fallito per un errore passeggero. Con l'arresto in corso li toglie; dopo
/// ~200 giri di fila senza riuscire li dà per persi (il flusso continua con la coda più corta, o si ferma se non resta niente).
/// true se restano solo URB da rimandare (niente da aspettare dal kernel).
bool UsbAudioDevice::retrySubmits() {
    if (mRetryCount == 0) return false;
    if (mStopping || mAborting) {
        mInFlight -= mRetryCount;
        mRetryCount = 0;
        return false;
    }
    int kept = 0, lastErr = 0;
    for (int i = 0; i < mRetryCount; ++i) {
        IsoUrb* u = mRetry[i];
        const int r = mUsb->submit(*u);
        if (r == 0) {
            u->submitted = true;
        } else {
            mRetry[kept++] = u;
            lastErr = r;
        }
    }
    mRetryCount = kept;
    if (kept == 0) {
        mRetryRounds = 0;
        return false;
    }
    if (++mRetryRounds > 200) {
        mInFlight -= kept;
        mRetryCount = 0;
        mRetryRounds = 0;
        if (mLastError.empty()) mLastError = "nuovo invio di un URB rifiutato: " + errText(lastErr);
        return false;
    }
    return kept >= mInFlight;
}

void UsbAudioDevice::stop() {
    std::lock_guard<std::mutex> lk(mControl);
    stopLocked();
}

void UsbAudioDevice::stopLocked() {
    if (mThread.joinable() || mHostRunning) {
        {
            std::lock_guard<std::mutex> g(mUrbLock);
            mStopping = true;
            for (Stream* s : {&mCap, &mPb, &mFb})
                for (IsoUrb& u : s->urbs)
                    if (u.submitted) mUsb->discard(u);
        }
        if (mHostRunning) {
            mHost->join(); // il ciclo esce da solo: gli URB annullati tornano tutti
            mHostRunning = false;
        } else {
            mThread.join();
        }
        logf("Fermato: ingresso %llu frame, uscita %llu frame, buchi d'uscita %llu, eccessi %llu, pacchetti con errore %llu in "
             "e %llu out, invii rifiutati %llu, correzioni %llu, pacchetti stimati %llu, pausa massima %.1f ms, pause a rischio %llu",
             static_cast<unsigned long long>(mFramesIn.load()), static_cast<unsigned long long>(mFramesOut.load()),
             static_cast<unsigned long long>(mUnderruns.load()), static_cast<unsigned long long>(mOverruns.load()),
             static_cast<unsigned long long>(mPacketErrors.load()), static_cast<unsigned long long>(mOutPacketErrors.load()),
             static_cast<unsigned long long>(mSubmitErrors.load()), static_cast<unsigned long long>(mTrims.load()),
             static_cast<unsigned long long>(mMirrorMisses.load()), mMaxGapMs.load(),
             static_cast<unsigned long long>(mLateWakeups.load()));
        if (mTargetRaises.load() > 0 || mMergedPackets.load() > 0 || mConceals.load() > 0)
            logf("Scorta del duplex %d frame (partita da %d, %llu aumenti dopo un buco); pacchetti d'ingresso doppi abbinati a uno stimato %llu; "
                 "frame d'ingresso persi senza errore, sostituiti dal silenzio: %llu volte, %llu frame",
                 mFifoTargetNow.load(), mFifoTargetStart, static_cast<unsigned long long>(mTargetRaises.load()),
                 static_cast<unsigned long long>(mMergedPackets.load()), static_cast<unsigned long long>(mConceals.load()),
                 static_cast<unsigned long long>(mConcealedFrames.load()));
        uint64_t in[kPacketErrorKinds], out[kPacketErrorKinds];
        for (int i = 0; i < kPacketErrorKinds; ++i) {
            in[i] = mInErr[i].load();
            out[i] = mOutErr[i].load();
        }
        const std::string ein = packetErrorText(in), eout = packetErrorText(out);
        if (!ein.empty() || !eout.empty())
            logf("Errori dei pacchetti: ingresso %s; uscita %s", ein.empty() ? "nessuno" : ein.c_str(), eout.empty() ? "nessuno" : eout.c_str());
        logf("Thread USB: %s", threadReport().c_str());
        const std::string arr = arrivalReport();
        for (size_t at = 0; at < arr.size();) {
            const size_t nl = arr.find('\n', at);
            const size_t end = nl == std::string::npos ? arr.size() : nl;
            if (end > at) logf("%s", arr.substr(at, end - at).c_str());
            at = end + 1;
        }
    }
    mRunning = false;
    if (mOpen)
        for (const Stream* s : {&mCap, &mPb})
            if (s->alt != nullptr) mUsb->setInterface(s->alt->interfaceNumber, 0);
    freeStreams();
    if (mState.load() == 1) mState = 0;
    mCb = nullptr;
}

Stats UsbAudioDevice::stats() const {
    Stats s;
    Session ses;
    {
        std::lock_guard<std::mutex> g(mStatLock);
        ses = mSession;
    }
    constexpr auto rl = std::memory_order_relaxed;
    s.state = mState.load(rl);
    s.sampleRate = ses.rate;
    s.inChannels = ses.inCh;
    s.outChannels = ses.outCh;
    s.framesIn = mFramesIn.load(rl);
    s.framesOut = mFramesOut.load(rl);
    s.measuredRate = mMeasuredRate.load(rl);
    s.usbRate = mUsbRate.load(rl);
    s.feedbackRate = mFeedbackHz.load(rl);
    s.feedbackMin = mFeedbackMinHz.load(rl);
    s.feedbackMax = mFeedbackMaxHz.load(rl);
    s.fifoFrames = mFifoLevel.load(rl);
    s.fifoTarget = mFifoTargetNow.load(rl);
    s.fifoTargetStart = ses.fifoTarget;
    s.targetRaises = mTargetRaises.load(rl);
    s.mergedPackets = mMergedPackets.load(rl);
    s.conceals = mConceals.load(rl);
    s.concealedFrames = mConcealedFrames.load(rl);
    s.fifoMin = mFifoMin.load(rl);
    s.fifoMax = mFifoMax.load(rl);
    s.underruns = mUnderruns.load(rl);
    s.overruns = mOverruns.load(rl);
    s.packetErrors = mPacketErrors.load(rl);
    s.submitErrors = mSubmitErrors.load(rl);
    s.urbsInFlight = mInFlightStat.load(rl);
    s.trims = mTrims.load(rl);
    s.outPacketErrors = mOutPacketErrors.load(rl);
    s.mirrorMisses = mMirrorMisses.load(rl);
    s.maxGapMs = mMaxGapMs.load(rl);
    s.lateWakeups = mLateWakeups.load(rl);
    for (int i = 0; i < 4; ++i) s.pauses[i] = mPauses[i].load(rl);
    s.hosted = mHosted.load(rl);
    s.rtPriority = mRtPriority.load(rl);
    for (int i = 0; i < kPacketErrorKinds; ++i) {
        s.inErrors[i] = mInErr[i].load(rl);
        s.outErrors[i] = mOutErr[i].load(rl);
    }
    for (int i = 0; i < kMaxCpus; ++i) s.onCpu[i] = mOnCpu[i].load(rl);
    s.fastMask = ses.pinMask;
    s.pinned = mPinned.load(rl);
    s.loopTid = mLoopTid.load(rl);
    s.startRate = ses.startRate;
    s.latencyMs = ses.fixedLatencyMs + (ses.rate > 0 && ses.fifoTarget > 0 ? 1000.0 * s.fifoFrames / ses.rate : 0.0);
    s.cpuLoad = mCpu.load(rl);
    s.nice = mNice.load(rl);
    s.realtime = mRealtime.load(rl);
    s.sync = ses.sync;
    s.speed = mSpeed;
    return s;
}

// =====================================================================================
//                                     THREAD USB
// =====================================================================================

void UsbAudioDevice::raisePriority() {
    const auto tid = static_cast<pid_t>(syscall(SYS_gettid));
    const int policy = sched_getscheduler(0) & ~kResetOnFork;
    if (policy == SCHED_FIFO || policy == SCHED_RR) {
        // thread prestato da AAudio: il sistema l'ha già messo in tempo reale, non si tocca
        sched_param sp{};
        sched_getparam(0, &sp);
        mRealtime = true;
        mRtPriority = sp.sched_priority;
        mNice = getpriority(PRIO_PROCESS, static_cast<id_t>(tid));
        return;
    }
    errno = 0;
    if (setpriority(PRIO_PROCESS, static_cast<id_t>(tid), -19) == 0) mNice = -19;
    else mNice = getpriority(PRIO_PROCESS, static_cast<id_t>(tid));
    sched_param sp{};
    sp.sched_priority = 2;
    const bool rt = sched_setscheduler(0, SCHED_FIFO, &sp) == 0; // di solito negato alle app: si prova
    mRealtime = rt;
    mRtPriority = rt ? 2 : 0;
}

void UsbAudioDevice::applyAffinity() noexcept {
    if (mPinMask == 0) return;
    cpu_set_t set;
    CPU_ZERO(&set);
    for (int i = 0; i < kMaxCpus && i < CPU_SETSIZE; ++i)
        if ((mPinMask & (uint64_t{1} << i)) != 0) CPU_SET(i, &set);
    // fuori dal cpuset dell'app (app in secondo piano: core piccoli) il kernel rifiuta: si riprova al secondo dopo
    if (sched_setaffinity(0, sizeof set, &set) == 0) {
        mPinned.store(true, std::memory_order_relaxed);
    } else {
        mPinned.store(false, std::memory_order_relaxed);
        mPinErrno.store(errno, std::memory_order_relaxed);
    }
}

std::string UsbAudioDevice::threadReport() const {
    Session ses;
    ThreadTimes end;
    int64_t endNs = 0;
    {
        std::lock_guard<std::mutex> g(mStatLock);
        ses = mSession;
        end = mEndTimes;
        endNs = mEndNs;
    }
    std::string out;
    if (ses.pinMask == 0) out = "core non fissati";
    else out = "core " + cpuListText(ses.pinMask) + (mPinned.load() ? " (fissati)" : " (rifiutati, errore " + std::to_string(mPinErrno.load()) + ")");
    // dove ha girato: i core con almeno l'1 % delle callback, dal più usato
    uint64_t total = 0;
    std::vector<std::pair<uint64_t, int>> used;
    for (int i = 0; i < kMaxCpus; ++i) {
        const uint64_t n = mOnCpu[i].load(std::memory_order_relaxed);
        total += n;
        if (n > 0) used.emplace_back(n, i);
    }
    if (total > 0) {
        std::sort(used.begin(), used.end(), [](const auto& a, const auto& b) { return a.first > b.first; });
        out += ", ha girato su";
        int shown = 0;
        for (const auto& [n, cpu] : used) {
            const int pct = static_cast<int>((100 * n + total / 2) / total);
            if (pct < 1 || shown == 6) break;
            out += " cpu" + std::to_string(cpu) + " " + std::to_string(pct) + " %";
            ++shown;
        }
    }
    // tempo in esecuzione e in attesa di un core, cambi di contesto forzati: dal kernel
    const int tid = mLoopTid.load();
    const int64_t t0 = mLoopStartNs.load();
    ThreadTimes t = end;
    int64_t t1 = endNs;
    if (!t.ok && tid > 0) {
        t = readThreadTimes(tid);
        t1 = nowNs();
    }
    if (t.ok && t0 > 0 && t1 > t0) {
        const double span = static_cast<double>(t1 - t0);
        char b[160];
        std::snprintf(b, sizeof b, ", in esecuzione %.1f %%, in attesa di un core %.1f %%, %.0f cambi forzati al secondo",
                      100.0 * static_cast<double>(t.runNs) / span, 100.0 * static_cast<double>(t.waitNs) / span,
                      static_cast<double>(t.involuntary) * 1e9 / span);
        out += b;
    }
    // pause del thread di almeno 2 ms: quante, in quale fase del ciclo, e quando la più lunga
    uint64_t pauses = 0;
    for (const auto& p : mPauses) pauses += p.load(std::memory_order_relaxed);
    if (pauses > 0) {
        static const char* const kPhase[3] = {"attesa degli URB", "invio", "elaborazione"};
        char b[240];
        std::snprintf(b, sizeof b, ", pause oltre 2 ms: %llu (%llu in attesa degli URB, %llu nell'invio, %llu nell'elaborazione)",
                      static_cast<unsigned long long>(pauses), static_cast<unsigned long long>(mPausePhase[kPauseWait].load()),
                      static_cast<unsigned long long>(mPausePhase[kPauseSubmit].load()),
                      static_cast<unsigned long long>(mPausePhase[kPauseWork].load()));
        out += b;
        const uint64_t migrated = mPauseMigrated.load(), afterAffinity = mPauseAfterAffinity.load();
        if (migrated > 0 || afterAffinity > 0) {
            std::snprintf(b, sizeof b, "; %llu ripartite su un altro core, %llu subito dopo la richiesta dei core veloci",
                          static_cast<unsigned long long>(migrated), static_cast<unsigned long long>(afterAffinity));
            out += b;
        }
        const int phase = mMaxGapPhase.load();
        if (phase >= 0 && phase < 3) {
            std::snprintf(b, sizeof b, ", la più lunga di %.1f ms al secondo %.0f (%s)", mMaxGapMs.load(), mMaxGapAtS.load(), kPhase[phase]);
            out += b;
        }
    }
    return out;
}

std::string UsbAudioDevice::arrivalReport() const {
    static const char* const kDir[2] = {"ingresso", "uscita"};
    Session ses; // la durata degli URB resta quella della sessione anche dopo l'arresto (il rapporto si chiede anche a motore fermo)
    {
        std::lock_guard<std::mutex> g(mStatLock);
        ses = mSession;
    }
    std::string out;
    char b[400];
    for (int d = 0; d < 2; ++d) {
        uint64_t n[kArrBuckets], tot = 0;
        for (int i = 0; i < kArrBuckets; ++i) tot += n[i] = mArr[d][i].load(std::memory_order_relaxed);
        if (tot == 0) continue;
        const double urbMs = d == 0 ? ses.capUrbMs : ses.pbUrbMs;
        std::snprintf(b, sizeof b,
                      "%sArrivi dell'%s (URB da %.2f ms): a gruppi %llu, normali %llu, in ritardo di 1,5-2,5 URB %llu, di 2,5-4 URB %llu, di oltre 4 URB %llu, il più lungo %.1f ms al secondo %.0f",
                      out.empty() ? "" : "\n", kDir[d], urbMs, static_cast<unsigned long long>(n[0]), static_cast<unsigned long long>(n[1]),
                      static_cast<unsigned long long>(n[2]), static_cast<unsigned long long>(n[3]), static_cast<unsigned long long>(n[4]),
                      mArrMaxMs[d].load(), mArrMaxAtS[d].load());
        out += b;
    }
    const uint64_t pk = mPktTotal.load();
    if (pk > 0) {
        const double pktMs = ses.capPacketMs;
        const uint64_t run = mEmptyRunMax.load();
        std::snprintf(b, sizeof b,
                      "%sPacchetti d'ingresso: %llu, vuoti %llu, più corti del nominale %llu, più lunghi %llu, il più grande di %d frame, la serie di vuoti più lunga di %llu (%.2f ms)",
                      out.empty() ? "" : "\n", static_cast<unsigned long long>(pk), static_cast<unsigned long long>(mPktEmpty.load()),
                      static_cast<unsigned long long>(mPktShort.load()), static_cast<unsigned long long>(mPktLong.load()), mPktMaxFrames.load(),
                      static_cast<unsigned long long>(run), static_cast<double>(run) * pktMs);
        out += b;
    }
    // rimedi ai controller che saltano microframe o consegnano tardi: scorta salita, pacchetti doppi abbinati, silenzi
    const uint64_t raises = mTargetRaises.load(), merged = mMergedPackets.load(), conceals = mConceals.load();
    if (raises > 0 || merged > 0 || conceals > 0) {
        const double rate = ses.rate > 0 ? static_cast<double>(ses.rate) : 48000.0;
        std::snprintf(b, sizeof b,
                      "%sScorta del duplex %d frame (%.1f ms, partita da %d, %llu aumenti dopo un buco), pacchetti d'ingresso doppi abbinati a "
                      "uno stimato %llu, frame d'ingresso persi senza errore sostituiti dal silenzio %llu volte (%llu frame)",
                      out.empty() ? "" : "\n", mFifoTargetNow.load(), 1000.0 * mFifoTargetNow.load() / rate, ses.fifoTarget,
                      static_cast<unsigned long long>(raises), static_cast<unsigned long long>(merged), static_cast<unsigned long long>(conceals),
                      static_cast<unsigned long long>(mConcealedFrames.load()));
        out += b;
    }
    const int holes = std::min(mHoleN.load(std::memory_order_acquire), kHoleLog);
    if (holes > 0) {
        out += (out.empty() ? "" : "\n");
        out += "Primi buchi d'uscita (secondo: scorta prima/frame mancanti, ultimo URB d'ingresso da / d'uscita da, pacchetti senza copia dal buco prima):";
        uint64_t prevMisses = 0;
        for (int i = 0; i < holes; ++i) {
            const HoleEvent& h = mHoles[i];
            std::snprintf(b, sizeof b, "\n  %.1f: %d/%d, %.1f ms / %.1f ms, %llu", h.atS, h.level, h.missing, h.sinceInMs, h.sinceOutMs,
                          static_cast<unsigned long long>(h.misses - prevMisses));
            prevMisses = h.misses;
            out += b;
        }
    }
    return out;
}

void UsbAudioDevice::setError(const std::string& e) {
    std::lock_guard<std::mutex> g(mUrbLock);
    if (mLastError.empty()) mLastError = e;
}

void UsbAudioDevice::threadMain() {
    raisePriority();
    const pid_t tid = currentTid();
    mLoopTid.store(static_cast<int>(tid), std::memory_order_relaxed);
    applyAffinity();
    // i tempi del thread in /proc partono dalla sua nascita: si sottraggono quelli di prima del ciclo (AAudio)
    const ThreadTimes before = readThreadTimes(static_cast<int>(tid));
    mLoopStartNs.store(nowNs(), std::memory_order_relaxed);
    mMeasureT0 = mLastReapNs = nowNs();
    mWaitStartNs = mSubmitNs = 0;
    for (;;) {
        bool onlyRetries = false;
        {
            std::lock_guard<std::mutex> g(mUrbLock);
            onlyRetries = retrySubmits();
            mInFlightStat.store(mInFlight - mRetryCount, std::memory_order_relaxed);
            if (mInFlight <= 0) break;
        }
        if (onlyRetries) { // niente in volo da aspettare: si riprova fra un attimo
            std::this_thread::sleep_for(std::chrono::milliseconds(1));
            continue;
        }
        IsoUrb* u = nullptr;
        if (mWaitStartNs == 0) mWaitStartNs = nowNs();
        const int r = mUsb->reap(u);
        if (r == -EINTR || r == -EAGAIN) continue;
        if (r < 0 || u == nullptr) {
            std::lock_guard<std::mutex> g(mUrbLock);
            if (!mStopping && mLastError.empty()) mLastError = r == -ENODEV ? "scheda scollegata" : "attesa degli URB: " + errText(r);
            for (Stream* s : {&mCap, &mPb, &mFb})
                for (IsoUrb& x : s->urbs) x.submitted = false;
            mInFlight = 0;
            mRetryCount = 0;
            break;
        }
        // pause del thread (telefono che lo sospende, interrupt in ritardo): se superano la coda degli URB, il flusso
        // USB resta senza dati per qualche millisecondo
        const int64_t now = nowNs();
        if (mWarm) {
            const int64_t gap = now - mLastReapNs;
            // dove è passata la pausa: in attesa di un URB (il kernel non ne consegna o non sveglia il thread), negli invii
            // (il kernel alloca a ogni invio) o nel resto (callback del chiamante compresa)
            const int64_t wait = now - mWaitStartNs, work = gap - wait - mSubmitNs;
            const int phase = wait >= mSubmitNs && wait >= work ? kPauseWait : mSubmitNs >= work ? kPauseSubmit : kPauseWork;
            if (gap > mMaxGapNs) {
                mMaxGapNs = gap;
                mMaxGapMs.store(static_cast<double>(gap) / 1e6, std::memory_order_relaxed);
                mMaxGapPhase.store(phase, std::memory_order_relaxed);
                mMaxGapAtS.store(static_cast<double>(now - mLoopStartNs.load(std::memory_order_relaxed)) / 1e9, std::memory_order_relaxed);
            }
            if (gap >= mLateGapNs) mLateWakeups.fetch_add(1, std::memory_order_relaxed);
            if (gap >= 2000000) {
                const int bucket = gap < 4000000 ? 0 : gap < 8000000 ? 1 : gap < 16000000 ? 2 : 3;
                mPauses[bucket].fetch_add(1, std::memory_order_relaxed);
                mPausePhase[phase].fetch_add(1, std::memory_order_relaxed);
                // il thread riparte su un altro core (il sistema l'ha spostato) o la pausa segue la richiesta di affinità?
                const int cpu = sched_getcpu();
                if (mLastCpu >= 0 && cpu >= 0 && cpu != mLastCpu) mPauseMigrated.fetch_add(1, std::memory_order_relaxed);
                if (mAffinityJustApplied) mPauseAfterAffinity.fetch_add(1, std::memory_order_relaxed);
            }
        }
        mLastReapNs = now;
        mSubmitNs = 0;
        mAffinityJustApplied = false;
        handleUrb(*u);
        mWaitStartNs = 0;
    }
    bool stopping = false;
    std::string why;
    {
        std::lock_guard<std::mutex> g(mUrbLock);
        stopping = mStopping;
        why = mLastError;
    }
    {
        ThreadTimes t = readThreadTimes(static_cast<int>(tid));
        if (t.ok && before.ok) {
            t.runNs -= before.runNs;
            t.waitNs -= before.waitNs;
            t.voluntary -= before.voluntary;
            t.involuntary -= before.involuntary;
        }
        std::lock_guard<std::mutex> g(mStatLock);
        mEndTimes = t;
        mEndNs = nowNs();
    }
    if (!stopping) {
        mState = 2;
        logf("Flusso interrotto: %s", why.empty() ? "nessun URB attivo" : why.c_str());
    }
    mLoopTid.store(0, std::memory_order_relaxed);
    mRunning = false;
}

void UsbAudioDevice::handleUrb(IsoUrb& u) {
    const bool dead = cancelled(u.status);
    bool stopping = false;
    {
        std::lock_guard<std::mutex> g(mUrbLock);
        stopping = mStopping;
    }
    if (!dead && !stopping) {
        mFirstData.store(true, std::memory_order_relaxed);
        if (mWarm && (u.tag == kTagCapture || u.tag == kTagPlayback)) noteArrival(u.tag == kTagCapture ? 0 : 1);
        switch (u.tag) {
        case kTagCapture: onCapture(u); break;
        case kTagPlayback: fillPlayback(u, false); break;
        case kTagFeedback: onFeedback(u); break;
        default: break;
        }
    }
    std::lock_guard<std::mutex> g(mUrbLock);
    if (mStopping || mAborting || dead) {
        if (dead && !mStopping && mLastError.empty())
            mLastError = u.status == -ENODEV ? std::string("scheda scollegata") : "URB terminato: " + errText(u.status);
        u.submitted = false;
        --mInFlight;
        return;
    }
    const int64_t t0 = nowNs();
    const int r = mUsb->submit(u);
    mSubmitNs += nowNs() - t0;
    if (r < 0) {
        u.submitted = false;
        mSubmitErrors.fetch_add(1, std::memory_order_relaxed);
        if (transientSubmitError(r) && mRetryCount < kMaxRetry) {
            mRetry[mRetryCount++] = &u; // resta in coda: si rimanda al prossimo giro (prima andava perso per sempre)
            return;
        }
        --mInFlight;
        if (mLastError.empty()) mLastError = "nuovo invio di un URB rifiutato: " + errText(r);
    }
}

/// Intervallo fra due completamenti dello stesso verso, in multipli della durata dell'URB: dice se il kernel li consegna a
/// gruppi o in ritardo, e per quale dei due versi (un ingresso in ritardo con l'uscita puntuale vuota la scorta del duplex).
void UsbAudioDevice::noteArrival(int dir) {
    const int64_t now = nowNs();
    const int64_t prev = mLastDoneNs[dir];
    mLastDoneNs[dir] = now;
    if (prev == 0) return;
    const double urbMs = (dir == 0 ? mCap.urbMs : mPb.urbMs);
    if (urbMs <= 0.0) return;
    const double ms = static_cast<double>(now - prev) / 1e6, x = ms / urbMs;
    const int b = x < 0.25 ? 0 : x < 1.5 ? 1 : x < 2.5 ? 2 : x < 4.0 ? 3 : 4;
    mArr[dir][b].fetch_add(1, std::memory_order_relaxed);
    if (ms > mArrMaxMs[dir].load(std::memory_order_relaxed)) {
        mArrMaxMs[dir].store(ms, std::memory_order_relaxed);
        mArrMaxAtS[dir].store(static_cast<double>(now - mLoopStartNs.load(std::memory_order_relaxed)) / 1e9, std::memory_order_relaxed);
    }
}

void UsbAudioDevice::onCapture(IsoUrb& u) {
    const StreamAlt& a = *mCap.alt;
    float* dst = mInBuf.data();
    int frames = 0;
    size_t offset = 0;
    const bool mirror = mSync == SyncMode::Mirror;
    bool stalled = false;
    if (!mFirstUrbLogged) { // il primo URB d'ingresso tornato: com'è partita la scheda (il registro lo scrive start())
        mFirstUrbLogged = true;
        mFirstUrbPackets = u.numPackets;
        for (int i = 0; i < u.numPackets && i < kFirstUrbShown; ++i) {
            mFirstUrbStatus[i] = u.packets[i].status;
            mFirstUrbBytes[i] = u.packets[i].actualLength;
        }
        mFirstUrbReady.store(true, std::memory_order_release);
    }
    const bool wasLive = mInputLive;
    for (int i = 0; i < u.numPackets; ++i) {
        IsoPacket& p = u.packets[i];
        const int expected = mCapNominal.next();
        if (!mInputLive) { // avvio: quanti pacchetti, e quanti saltati dal controller (start() smette presto se lo sono tutti)
            mStartPackets.fetch_add(1, std::memory_order_relaxed);
            if (p.status == -EXDEV) mStartMissed.fetch_add(1, std::memory_order_relaxed);
        }
        float* at = dst + static_cast<size_t>(frames) * mInCh;
        int f = 0;
        if (p.status == 0) {
            f = std::min(static_cast<int>(p.actualLength) / mCap.frameBytes, mCap.maxFrames);
            if (f > 0) {
                decodeSamples(u.buffer + offset, at, static_cast<size_t>(f) * mInCh, a.subslotSize, a.isFloat);
                if (!mInputLive) {
                    mInputLive = true; // l'uscita parte dal primo pacchetto con dei frame (all'avvio arrivano pacchetti vuoti)
                    mFirstFrames.store(true, std::memory_order_relaxed);
                }
                mIdleUnits = 0;
            }
            if (mWarm) {
                mUsbFrames += static_cast<uint64_t>(f);
                ++mUsbPackets;
                // forma dei pacchetti: vuoti, più corti o più lunghi del nominale (il controller li unisce o li perde?)
                mPktTotal.fetch_add(1, std::memory_order_relaxed);
                if (f == 0) {
                    mPktEmpty.fetch_add(1, std::memory_order_relaxed);
                    if (++mEmptyRun > mEmptyRunMax.load(std::memory_order_relaxed)) mEmptyRunMax.store(mEmptyRun, std::memory_order_relaxed);
                } else {
                    mEmptyRun = 0;
                    if (f < expected - 1) mPktShort.fetch_add(1, std::memory_order_relaxed);
                    else if (f > expected + 1) mPktLong.fetch_add(1, std::memory_order_relaxed);
                    if (f > mPktMaxFrames.load(std::memory_order_relaxed)) mPktMaxFrames.store(f, std::memory_order_relaxed);
                }
            }
            if (mInputLive && !mEarlyDone) { // frequenza vera dei primi pacchetti (controllo in start())
                const int units = 1 << mCap.shift;
                if (mEarlySkip > 0) {
                    mEarlySkip -= units;
                } else {
                    mEarlyUnits += units;
                    mEarlyFrames += f;
                    if (mEarlyUnits >= mEarlyWindow) {
                        mEarlyRate.store(static_cast<double>(mEarlyFrames) * unitsPerSecond(mHs) / static_cast<double>(mEarlyUnits),
                                         std::memory_order_relaxed);
                        mEarlyDone = true;
                    }
                }
            }
        } else {
            mPacketErrors.fetch_add(1, std::memory_order_relaxed);
            mInErr[packetErrorKind(static_cast<int>(p.status))].fetch_add(1, std::memory_order_relaxed);
            // pacchetto perso: silenzio della durata attesa. Il tempo resta allineato e i conti della scorta tornano
            if (mInputLive) {
                f = std::min(expected, mCap.maxFrames);
                std::memset(at, 0, sizeof(float) * static_cast<size_t>(f) * mInCh);
            }
        }
        // ingresso che non manda più frame (frequenza cambiata sulla scheda, clock esterno perso, scheda in standby): la
        // callback non parte più e il chiamante resterebbe acceso ma muto. Dopo stallTimeoutMs il flusso è interrotto
        if (mInputLive && mIdleLimit > 0 && (p.status != 0 || p.actualLength == 0)) {
            mIdleUnits += 1 << mCap.shift;
            stalled = stalled || mIdleUnits >= mIdleLimit;
        }
        frames += f;
        if (mirror && mInputLive) pushMirrorPacket(f);
        offset += p.length; // regola di usbfs: offset dai byte chiesti, non da quelli arrivati
        p.length = static_cast<uint32_t>(mCap.packetBytes);
        p.actualLength = 0;
        p.status = 0;
    }
    if (!wasLive) {
        ++mCapUrbsSeen;
        if (mInputLive) mFirstFramesUrbs.store(mCapUrbsSeen, std::memory_order_relaxed);
    }
    mFramesIn.fetch_add(static_cast<uint64_t>(frames), std::memory_order_relaxed);
    if (mWarm && mUsbPackets > 0)
        mUsbRate.store(static_cast<double>(mUsbFrames) / static_cast<double>(mUsbPackets) *
                           static_cast<double>(unitsPerSecond(mHs) >> mCap.shift),
                       std::memory_order_relaxed);
    streamTime(u.numPackets << mCap.shift);
    if (frames > 0) runCallback(frames);
    if (mCheckRate && mWarm && mInputLive && !stalled) {
        // la scheda è passata a un'altra frequenza (dal suo pannello, Zoom H4n e simili): l'audio arriverebbe al motore alla
        // velocità sbagliata (9 % fra 44,1 e 48 kHz: suono, IR, accordatore). Due finestre di 250 ms a un'altra frequenza
        // standard (entro lo 0,6 %): flusso interrotto con la frequenza nuova; l'app riparte e start() la riconosce
        mRateWinUnits += static_cast<int64_t>(u.numPackets) << mCap.shift;
        mRateWinFrames += frames;
        if (mRateWinUnits >= unitsPerSecond(mHs) / 4) {
            const double hz = static_cast<double>(mRateWinFrames) * unitsPerSecond(mHs) / static_cast<double>(mRateWinUnits);
            const uint32_t near = standardRateNear(hz, 0.006);
            mRateOffWins = near != 0 && near != mRate ? mRateOffWins + 1 : 0;
            mRateWinUnits = mRateWinFrames = 0;
            if (mRateOffWins >= 2) {
                mDetectedRate.store(near, std::memory_order_relaxed);
                abortFromLoop("la scheda è passata a " + std::to_string(near) + " Hz (dal suo pannello?): riparto a quella frequenza");
                return;
            }
        }
    }
    if (stalled) abortFromLoop("la scheda ha smesso di mandare audio (ingresso fermo da " + std::to_string(mIdleLimit / unitsPerSecond(mHs)) + " s)");
}

void UsbAudioDevice::runCallback(int frames) {
    const int64_t t0 = nowNs();
    int done = 0;
    while (done < frames) {
        const int n = std::min(frames - done, mMaxCb);
        const float* in = mInBuf.data() + static_cast<size_t>(done) * mInCh;
        if (mDuplex) {
            float* out = mCbOut.data();
            std::memset(out, 0, sizeof(float) * static_cast<size_t>(n) * mOutCh);
            if (mCb != nullptr) mCb->onAudio(in, mInCh, out, mOutCh, n);
            if (mFifo.write(out, n) < n) mOverruns.fetch_add(1, std::memory_order_relaxed);
        } else if (mCb != nullptr) {
            mCb->onAudio(in, mInCh, nullptr, 0, n);
        }
        done += n;
    }
    if (mDuplex) {
        noteFifo(); // punto più alto della scorta
        // troppa scorta (blocco del telefono recuperato, clock diversi): si torna al livello giusto
        const int level = mFifo.size();
        if (level > mFifoHigh) {
            mFifo.read(nullptr, level - mFifoTarget);
            mOverruns.fetch_add(1, std::memory_order_relaxed);
            mLevelCount = 0;
            resetWatch(); // scorta tagliata apposta: il controllo del livello riparte da qui (non sono frame d'ingresso persi)
            mFifoLevel.store(mFifo.size(), std::memory_order_relaxed);
        }
    }
    measure(frames, nowNs() - t0);
}

void UsbAudioDevice::noteFifo() noexcept {
    const int level = mFifo.size();
    mFifoLevel.store(level, std::memory_order_relaxed);
    if (!mWarm) return;
    if (mFifoMinL < 0 || level < mFifoMinL) {
        mFifoMinL = level;
        mFifoMin.store(level, std::memory_order_relaxed);
    }
    if (level > mFifoMaxL) {
        mFifoMaxL = level;
        mFifoMax.store(level, std::memory_order_relaxed);
    }
}

void UsbAudioDevice::pushMirror(int frames) noexcept {
    const int cap = static_cast<int>(mMirror.size());
    if (cap == 0) return;
    if (mMirrorCount == cap) { // l'uscita è ferma da troppo: si perde il pacchetto più vecchio
        mMirrorHead = (mMirrorHead + 1) % cap;
        --mMirrorCount;
    }
    mMirror[static_cast<size_t>((mMirrorHead + mMirrorCount) % cap)] = static_cast<uint16_t>(std::clamp(frames, 0, 65535));
    ++mMirrorCount;
}

/// Un pacchetto d'ingresso per la coda dello specchio. Quando il controller del telefono salta un microframe d'ingresso, la
/// scheda mette quell'audio nel pacchetto dopo (doppio) e l'uscita, che ha un pacchetto in più, ne stima uno: copiando anche
/// il doppio, verso la scheda andrebbero frame in più e la scorta si vuoterebbe (Teclast + Scarlett: un buco ogni 16
/// pacchetti stimati). Pacchetto doppio e pacchetto stimato si abbinano: l'eccesso del primo paga i frame del secondo.
/// Se il pacchetto doppio arriva prima della stima, resta un credito che la stima consuma. Senza un pacchetto stimato
/// vicino (la scheda ha solo spostato dei frame da un pacchetto vuoto, o anche l'uscita ha saltato lo stesso microframe)
/// il credito scade e il pacchetto doppio si copia com'è, come prima.
void UsbAudioDevice::pushMirrorPacket(int frames) noexcept {
    const int nominal = static_cast<int>(std::lround(mPktNominal));
    if (mSplitAt > 0 && frames < nominal - 1) { // pacchetto corto: i suoi frame arrivano col prossimo, che non è "doppio"
        mShortfall += nominal - frames;
    } else if (mSplitAt > 0 && frames >= mSplitAt) {
        expirePending();
        // frame del microframe saltato: oltre quelli di un pacchetto nominale (con il resto frazionario, che a 44,1 kHz conta)
        const double exact = static_cast<double>(frames) - mPktNominal + mExcessRem;
        int excess = static_cast<int>(std::lround(exact));
        mExcessRem = exact - excess;
        const int deferred = std::min(std::max(excess, 0), mShortfall);
        excess -= deferred;
        mShortfall = 0;
        while (excess > 0 && mLoanCount > 0) {
            Pending& l = mLoans[mLoanHead];
            const int pay = std::min(excess, l.frames);
            l.frames -= pay;
            excess -= pay;
            frames -= pay;
            if (l.frames <= 0) {
                mLoanHead = (mLoanHead + 1) % kPendingMax;
                --mLoanCount;
            }
            mMergedPackets.fetch_add(1, std::memory_order_relaxed);
        }
        if (excess > 0) {
            if (mCreditCount == kPendingMax) { // il più vecchio non si usa più
                mCreditHead = (mCreditHead + 1) % kPendingMax;
                --mCreditCount;
            }
            mCredits[(mCreditHead + mCreditCount) % kPendingMax] = Pending{mOutPkSeq, excess};
            ++mCreditCount;
        }
    } else {
        mShortfall = 0;
    }
    pushMirror(frames);
}

/// Pacchetto d'uscita senza un pacchetto d'ingresso da copiare: il nominale, meno un eventuale credito di un pacchetto
/// d'ingresso doppio già copiato. Quello che si manda resta un prestito che un pacchetto doppio può pagare.
int UsbAudioDevice::estimatePacket(int nominal) noexcept {
    expirePending();
    int f = nominal;
    while (f > 0 && mCreditCount > 0) {
        Pending& c = mCredits[mCreditHead];
        const int use = std::min(f, c.frames);
        c.frames -= use;
        f -= use;
        if (c.frames <= 0) {
            mCreditHead = (mCreditHead + 1) % kPendingMax;
            --mCreditCount;
        }
        mMergedPackets.fetch_add(1, std::memory_order_relaxed);
    }
    if (f > 0 && mSplitAt > 0) {
        if (mLoanCount == kPendingMax) { // il più vecchio non si paga più
            mLoanHead = (mLoanHead + 1) % kPendingMax;
            --mLoanCount;
        }
        mLoans[(mLoanHead + mLoanCount) % kPendingMax] = Pending{mOutPkSeq, f};
        ++mLoanCount;
    }
    return f;
}

void UsbAudioDevice::expirePending() noexcept {
    while (mLoanCount > 0 && mOutPkSeq - mLoans[mLoanHead].seq > mMatchSpan) {
        mLoanHead = (mLoanHead + 1) % kPendingMax;
        --mLoanCount;
    }
    while (mCreditCount > 0 && mOutPkSeq - mCredits[mCreditHead].seq > mMatchSpan) {
        mCreditHead = (mCreditHead + 1) % kPendingMax;
        --mCreditCount;
    }
}

void UsbAudioDevice::resetWatch() noexcept {
    mWinCount = 0;
    mWinMin = INT32_MAX;
    mPrevWinMin = -1;
    mLevelRefMin = -1;
    mRefWindows = 0;
}

/// Specchio (SyncMode::Mirror): ogni frame d'uscita è un frame d'ingresso, quindi la scorta non si sposta. Se scende e resta
/// giù, dei frame d'ingresso sono andati persi senza errore (microframe saltato dal controller, la scheda ha buttato l'audio):
/// l'uscita verso la scheda resta giusta, ma la scorta finirebbe in un buco. Si mette silenzio della durata persa, come per
/// un pacchetto tornato con errore.
/// Il livello letto prima di ogni uscita oscilla di un URB d'ingresso secondo l'ordine dei completamenti, e quando
/// l'ingresso ha meno pacchetti dell'uscita (microframe saltati) quell'ordine scorre: la soglia sta oltre un URB d'ingresso
/// più un pacchetto. Minimo su finestre di ~16 ms; riferimento: il più alto dei minimi delle prime 4 finestre; silenzio solo
/// se due finestre di fila restano sotto (un ingresso solo in ritardo torna su nella finestra dopo).
void UsbAudioDevice::watchLevel(int level) noexcept {
    if (mWinLen <= 0 || !mWarm) return;
    if (level < mWinMin) mWinMin = level;
    if (++mWinCount < mWinLen) return;
    const int m = mWinMin;
    mWinCount = 0;
    mWinMin = INT32_MAX;
    if (mRefWindows < 4) {
        mLevelRefMin = mRefWindows == 0 ? m : std::max(mLevelRefMin, m);
        ++mRefWindows;
        mPrevWinMin = m;
        return;
    }
    const int high = std::max(m, mPrevWinMin);
    mPrevWinMin = m;
    const int floor = mLevelRefMin - mConcealThreshold;
    if (high < floor) {
        // si torna a metà della fascia in cui il livello oscilla (riferimento meno mezzo URB d'ingresso)
        const int add = std::clamp(mLevelRefMin - mConcealMax / 2 - high, 1, mConcealMax);
        conceal(add);
        mPrevWinMin = m + add;
    }
}

/// Frame d'ingresso persi: silenzio al loro posto, attraverso la callback (il chiamante resta allineato al clock della scheda
/// e la sua uscita continua, invece di un buco nella scorta).
void UsbAudioDevice::conceal(int frames) noexcept {
    const int capacity = static_cast<int>(mInBuf.size()) / std::max(mInCh, 1);
    frames = std::min(frames, capacity);
    if (frames <= 0) return;
    std::memset(mInBuf.data(), 0, sizeof(float) * static_cast<size_t>(frames) * static_cast<size_t>(std::max(mInCh, 1)));
    mConceals.fetch_add(1, std::memory_order_relaxed);
    mConcealedFrames.fetch_add(static_cast<uint64_t>(frames), std::memory_order_relaxed);
    runCallback(frames);
}

/// Dopo un buco: scorta più alta di un passo (fino al massimo) e controllo del livello da capo.
void UsbAudioDevice::raiseTarget() noexcept {
    if (mFifoTarget < mFifoTargetMax) {
        mFifoTarget = std::min(mFifoTarget + mFifoTargetStep, mFifoTargetMax);
        mFifoHigh = mFifoTarget + mFifoHighExtra;
        mFifoTargetNow.store(mFifoTarget, std::memory_order_relaxed);
        mTargetRaises.fetch_add(1, std::memory_order_relaxed);
    }
    resetWatch();
}

int UsbAudioDevice::trimStep(int level) {
    // livello medio della scorta, misurato a ogni URB d'uscita prima della lettura
    mLevelAvg = mLevelCount == 0 ? level : mLevelAvg + 0.1 * (level - mLevelAvg);
    ++mLevelCount;
    constexpr int kWarmup = 300;
    if (mLevelCount < kWarmup) return 0;
    if (mLevelCount == kWarmup) {
        mLevelRef = mLevelAvg;
        return 0;
    }
    if (mTrimCooldown > 0) {
        --mTrimCooldown;
        return 0;
    }
    const double err = mLevelAvg - mLevelRef;
    if (err > mTrimDeadband || err < -mTrimDeadband) {
        mTrimCooldown = 8;
        mTrims.fetch_add(1, std::memory_order_relaxed);
        return err > 0 ? 1 : -1;
    }
    return 0;
}

void UsbAudioDevice::fillPlayback(IsoUrb& u, bool initial) {
    const StreamAlt& a = *mPb.alt;
    const int n = u.numPackets;
    if (!initial) {
        int bad = 0;
        for (int i = 0; i < n; ++i)
            if (u.packets[i].status != 0) {
                ++bad;
                mOutErr[packetErrorKind(static_cast<int>(u.packets[i].status))].fetch_add(1, std::memory_order_relaxed);
            }
        if (bad > 0) mOutPacketErrors.fetch_add(static_cast<uint64_t>(bad), std::memory_order_relaxed);
    }
    // in duplex l'uscita legge la scorta dai primi frame d'ingresso in poi; prima manda silenzio di durata nominale
    const bool live = !initial && (!mDuplex || mInputLive);
    const bool mirror = live && mSync == SyncMode::Mirror;
    const uint32_t fb = mSync == SyncMode::Feedback ? mFeedback.current : 0;
    int total = 0;
    for (int i = 0; i < n; ++i) {
        int f;
        if (mirror && mMirrorCount > 0) {
            f = mMirror[static_cast<size_t>(mMirrorHead)];
            mMirrorHead = (mMirrorHead + 1) % static_cast<int>(mMirror.size());
            --mMirrorCount;
        } else {
            f = fb != 0 ? mQ16.next(fb, mPb.shift) : mNominal.next();
            if (mirror) {
                mMirrorMisses.fetch_add(1, std::memory_order_relaxed);
                f = estimatePacket(f);
            }
        }
        if (mirror) ++mOutPkSeq;
        if (mirror) { // un pacchetto d'ingresso più grande del massimo d'uscita: il resto va nei successivi
            f += mMirrorCarry;
            mMirrorCarry = 0;
        }
        if (f > mPb.maxFrames) {
            if (mirror) mMirrorCarry = f - mPb.maxFrames;
            f = mPb.maxFrames;
        }
        mPbFrames[static_cast<size_t>(i)] = f;
        total += f;
    }
    if (live && mSync == SyncMode::Trimmed) {
        // Mirror non ne ha bisogno: ogni frame d'uscita è un frame d'ingresso, la scorta non si sposta
        const int step = trimStep(mFifo.size());
        int& last = mPbFrames[static_cast<size_t>(n - 1)];
        if (step != 0 && last + step >= 0 && last + step <= mPb.maxFrames) {
            last += step;
            total += step;
        }
    }
    float* src = mPbBuf.data();
    if (mDuplex) {
        if (live) {
            if (mSync == SyncMode::Mirror) watchLevel(mFifo.size());
            const int levelBefore = mFifo.size();
            const int got = mFifo.read(src, total);
            noteFifo(); // punto più basso della scorta
            if (got < total) {
                const int n0 = mHoleN.load(std::memory_order_relaxed);
                if (n0 < kHoleLog) { // i primi buchi uno per uno: quanto era in ritardo l'ingresso e quanto l'uscita
                    const int64_t now = nowNs();
                    HoleEvent& h = mHoles[n0];
                    h.atS = static_cast<double>(now - mLoopStartNs.load(std::memory_order_relaxed)) / 1e9;
                    h.level = levelBefore;
                    h.missing = total - got;
                    h.sinceInMs = mLastDoneNs[0] ? static_cast<double>(now - mLastDoneNs[0]) / 1e6 : -1.0;
                    h.sinceOutMs = mLastDoneNs[1] ? static_cast<double>(now - mLastDoneNs[1]) / 1e6 : -1.0;
                    h.misses = mMirrorMisses.load(std::memory_order_relaxed);
                    mHoleN.store(n0 + 1, std::memory_order_release);
                }
                std::memset(src + static_cast<size_t>(got) * mOutCh, 0, sizeof(float) * static_cast<size_t>(total - got) * mOutCh);
                mUnderruns.fetch_add(1, std::memory_order_relaxed);
                raiseTarget();                     // scorta adattiva: il ritardo visto non deve fare un altro buco
                mFifo.write(nullptr, mFifoTarget); // scorta ricostruita: un attimo di silenzio, poi di nuovo pulito
                mLevelCount = 0;
                mFifoLevel.store(mFifo.size(), std::memory_order_relaxed);
            }
        } else {
            std::memset(src, 0, sizeof(float) * static_cast<size_t>(total) * mOutCh);
        }
    } else {
        std::memset(src, 0, sizeof(float) * static_cast<size_t>(total) * mOutCh);
        if (mCb != nullptr && !initial) {
            const int64_t t0 = nowNs();
            for (int done = 0; done < total;) {
                const int k = std::min(total - done, mMaxCb);
                mCb->onAudio(nullptr, 0, src + static_cast<size_t>(done) * mOutCh, mOutCh, k);
                done += k;
            }
            if (!mCap.active()) measure(total, nowNs() - t0);
        }
    }
    size_t offset = 0;
    int fo = 0;
    for (int i = 0; i < n; ++i) {
        const int f = mPbFrames[static_cast<size_t>(i)];
        encodeSamples(src + static_cast<size_t>(fo) * mOutCh, u.buffer + offset, static_cast<size_t>(f) * mOutCh, a.subslotSize, a.isFloat);
        IsoPacket& p = u.packets[i];
        p.length = static_cast<uint32_t>(f * mPb.frameBytes);
        p.actualLength = 0;
        p.status = 0;
        offset += p.length;
        fo += f;
    }
    mFramesOut.fetch_add(static_cast<uint64_t>(total), std::memory_order_relaxed);
    if (!initial && !mCap.active()) streamTime(n << mPb.shift);
}

void UsbAudioDevice::onFeedback(IsoUrb& u) {
    size_t offset = 0;
    for (int i = 0; i < u.numPackets; ++i) {
        IsoPacket& p = u.packets[i];
        if (p.status == 0 && p.actualLength >= 3 && mFeedback.decode(u.buffer + offset, static_cast<int>(p.actualLength))) {
            const uint32_t q = mFeedback.current;
            const double hzPerQ = static_cast<double>(unitsPerSecond(mHs)) / 65536.0;
            mFeedbackHz.store(q * hzPerQ, std::memory_order_relaxed);
            if (mWarm) {
                if (mFbMin == 0 || q < mFbMin) {
                    mFbMin = q;
                    mFeedbackMinHz.store(q * hzPerQ, std::memory_order_relaxed);
                }
                if (q > mFbMax) {
                    mFbMax = q;
                    mFeedbackMaxHz.store(q * hzPerQ, std::memory_order_relaxed);
                }
            }
        }
        offset += p.length;
        p.length = static_cast<uint32_t>(mFb.packetBytes);
        p.actualLength = 0;
        p.status = 0;
    }
}

void UsbAudioDevice::measure(int frames, int64_t callbackNs) {
    mTotalFrames += static_cast<uint64_t>(frames);
    mCbNs += callbackNs;
    const int cpu = sched_getcpu(); // dove gira il thread USB (una chiamata al kernel per callback: trascurabile)
    if (cpu >= 0 && cpu < kMaxCpus) mOnCpu[cpu].fetch_add(1, std::memory_order_relaxed);
    mLastCpu = cpu;
    const int64_t now = nowNs();
    const int64_t dt = now - mMeasureT0;
    if (dt < 1000000000LL) return;
    applyAffinity(); // ogni secondo: Android rimette tutti i core quando l'app cambia gruppo (primo piano, sfondo)
    mAffinityJustApplied = mPinMask != 0;
    mCpu.store(static_cast<float>(static_cast<double>(mCbNs) / static_cast<double>(dt)), std::memory_order_relaxed);
    mMeasureT0 = now;
    mCbNs = 0;
    // frequenza media dal primo secondo in poi (la partenza non conta): su qualche minuto è precisa a pochi ppm
    if (mRateBaseNs == 0) {
        mRateBaseNs = now;
        mRateBaseFrames = mTotalFrames;
    } else {
        mMeasuredRate.store(static_cast<double>(mTotalFrames - mRateBaseFrames) * 1e9 / static_cast<double>(now - mRateBaseNs),
                            std::memory_order_relaxed);
    }
}

void UsbAudioDevice::streamTime(int units) noexcept {
    // primo secondo di flusso (in tempo USB): la partenza, coi pacchetti vuoti e i primi URB, non entra nelle misure
    if (mWarm) return;
    mStreamUnits += units;
    if (mStreamUnits >= unitsPerSecond(mHs)) mWarm = true;
}

} // namespace usbaudio

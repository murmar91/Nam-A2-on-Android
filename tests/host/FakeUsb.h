// FakeUsb.h — scheda USB audio simulata per i test su PC, in tempo virtuale (microframe da 125 µs).
//
// Fa quello che fa il kernel con usbfs: mette in fila gli URB di ogni endpoint uno dopo l'altro (URB_ISO_ASAP), li
// completa in ordine di tempo, mette i dati del pacchetto i all'offset somma delle lunghezze chieste dei precedenti.
// La scheda ha il suo clock (deriva in ppm): l'ingresso asincrono manda i frame che il clock produce, l'uscita
// asincrona li consuma allo stesso ritmo (si misura quanto si allontana la sua scorta), il feedback dice la frequenza
// vera. Il segnale d'ingresso è una rampa intera riconoscibile: in uscita si controlla che arrivi identica.
#pragma once

#include <algorithm>
#include <cerrno>
#include <chrono>
#include <cmath>
#include <condition_variable>
#include <cstdint>
#include <deque>
#include <map>
#include <mutex>
#include <set>
#include <vector>

#include "usbaudio/UacDescriptors.h"
#include "usbaudio/UacFormat.h"
#include "usbaudio/UsbTransport.h"

namespace fake {

struct Config {
    bool highSpeed = true;
    double ppm = 0.0;                // clock della scheda rispetto al telefono (endpoint asincroni)
    bool captureFollowsHost = false; // ingresso sincrono/adattivo: agganciato al SOF del telefono, frequenza esatta
    uint32_t fixedRate = 0;          // > 0: la scheda lavora sempre a questa frequenza, qualunque cosa le si chieda (come la
                                     // Zoom H4n impostata dal suo menu); la lettura della frequenza dice quella chiesta
    int feedbackShift = 0;           // valore di feedback spostato di n bit (3 = per frame invece che per microframe)
    double feedbackPpm = 0.0;        // errore del valore di feedback rispetto al clock vero (Tascam US-20x20: ~+240)
    int64_t captureSilentUf = 0;     // l'ingresso manda pacchetti vuoti fino a quel microframe (scheda che parte)
    int captureErrorEvery = 0;       // un pacchetto d'ingresso ogni N torna con un errore (dati persi)
    double sineHz = 0.0;             // > 0: sul canale sineChannel una sinusoide d'ampiezza 0,5, sugli altri silenzio
    int sineChannel = 0;             // (aggiunta per i test dell'app: il simulatore del driver ha solo la rampa)
    int maxEndpointPacket = 0;       // > 0: un endpoint dati col pacchetto massimo (del descrittore) oltre tanti byte non si
                                     // può usare: -ENOSPC all'invio (controller musb: nessuna memoria abbastanza grande)
    int maxAltPacket = 0;            // > 0: un formato con l'endpoint dati oltre tanti byte non si attiva: -ENOSPC a
                                     // SET_INTERFACE (controller xHCI: banda del bus insufficiente)
    bool staleClockRead = false;     // la scheda cambia frequenza ma continua a riportare quella di prima
    bool speedUnknown = false;       // kernel senza USBDEVFS_GET_SPEED: la velocità va dedotta
    bool noQualifier = false;        // ...e la scheda non risponde nemmeno al descrittore "device qualifier"
    int64_t captureStopAtUf = -1;    // da quel microframe l'ingresso manda solo pacchetti vuoti (scheda che si ferma)
    int maxQueuedUrbs = 0;           // > 0: più URB in volo di tanti sullo stesso endpoint -> -ENOSPC (controller USB piccolo, tablet)
    int setInterfaceStalls = 0;      // le prime N richieste di un formato (alt diverso da 0) vanno in stallo: -EPIPE
    int64_t sleepAtUf = -1;          // >= 0: passato questo microframe il thread USB resta fermo una volta, in tempo reale...
    int sleepMs = 0;                 // ...per tanti millisecondi...
    int sleepIn = 0;                 // ...1 = dentro l'attesa di un URB, 2 = dentro l'invio di un URB
    int stallEvery = 0;              // ogni N reap il telefono "si blocca"...
    int stallUf = 0;                 // ...per tanti microframe
    int64_t unplugAtUf = -1;         // scheda staccata a quel microframe
    int64_t holdAtUf = -1;           // il tempo virtuale si ferma qui finché il test non chiama release()
    int64_t freezeAtUf = -1;         // ...e qui per sempre (fine del test): ogni prova dura uguale, qualunque sia il PC
    int pacedUfPerMs = 0;            // > 0: il tempo simulato corre al più di tanti microframe per millisecondo vero (per le
                                     // prove senza holdAtUf, che devono veder correre il tempo durante start(): col PC carico
                                     // il tempo libero correva fino alla fine della prova prima del secondo avvio)
    std::vector<uint32_t> clockRates{44100, 48000, 88200, 96000};

    // ---- guasti di controller e kernel diversi da quelli dell'S24 (tablet con musb/dwc2, SoC lenti, kernel vecchi) ----
    int capLateEvery = 0;            // un URB d'ingresso ogni N torna in ritardo: dati presi in tempo, consegna tardi...
    int capLateUf = 0;               // ...di tanti microframe. Il kernel consegna in ordine: gli URB dopo, sullo stesso
                                     // endpoint, tornano insieme a lui (a gruppi)
    int pbLateEvery = 0, pbLateUf = 0; // lo stesso per l'uscita
    int jitterUf = 0;                // ogni URB torna con un ritardo casuale di 0..N microframe (sempre in ordine)
    uint32_t jitterSeed = 1;
    int capSkipEvery = 0;            // il controller salta un (micro)frame d'ingresso ogni N pacchetti: quel pacchetto dura il
                                     // doppio e porta i frame di tutti e due (la scheda li accumula)...
    bool capSkipLoses = false;       // ...oppure solo quelli del secondo (la scheda butta quelli del primo: dati persi)
    int pbSkipEvery = 0;             // il controller salta un (micro)frame d'uscita ogni N pacchetti (pacchetto in ritardo)
    int capEmptyEvery = 0;           // un pacchetto d'ingresso ogni N torna vuoto (stato 0): i suoi frame vanno nel successivo
    int capExdevActivations = 0;     // le prime N attivazioni del formato d'ingresso: tutti i pacchetti tornano con -EXDEV
                                     // (primo avvio sul Teclast, 14 e 15/11: si sistema solo riattivando l'interfaccia)
    int64_t submitFailAtUf = -1;     // da quel microframe ogni nuovo invio di URB fallisce con -submitFailErrno...
    int submitFailErrno = 0;         // ...(ESHUTDOWN: controller spento; EPIPE; ENOSPC; ENODEV)...
    int submitFailCount = 0;         // ...solo per tanti invii (> 0: errore passeggero, poi gli invii tornano a riuscire)
    int64_t shutdownAtUf = -1;       // da quel microframe gli URB tornano con -ESHUTDOWN e gli invii falliscono (host spento)
    int64_t rateChangeAtUf = -1;     // la scheda passa da sola a rateChangeTo (cambio dal suo pannello)...
    uint32_t rateChangeTo = 0;
};

/// Rampa d'ingresso: valore intero del frame k sul canale c (in float: v / 1024, esatto in 16, 24 e 32 bit).
inline int signal(int64_t k, int ch) { return static_cast<int>((k + ch * 37) % 1000) - 500; }

class Device final : public usbaudio::UsbTransport {
public:
    Device(std::vector<uint8_t> desc, Config cfg) : mDesc(std::move(desc)), mCfg(std::move(cfg)) {
        usbaudio::parseDescriptors(mDesc.data(), mDesc.size(), mInfo);
        mRand = mCfg.jitterSeed;
    }

    // ---- risultati (da leggere a motore fermo) ----
    std::vector<int> out0;                 // canale 0 dell'uscita, in interi (x * 1024)
    int64_t badPackets = 0;                // pacchetti d'uscita troppo grandi o non multipli di un frame
    int64_t captureOverflow = 0;           // frame d'ingresso che non stavano nel pacchetto chiesto
    int64_t gaps = 0;                      // code di URB rimaste vuote (buchi nel flusso)
    int64_t capturedFrames = 0;            // frame d'ingresso mandati dalla scheda
    int64_t lostFrames = 0;                // frame d'ingresso nei pacchetti tornati con errore o buttati dalla scheda
    int64_t lateUrbs = 0, skippedUnits = 0, emptyPackets = 0, exdevPackets = 0; // guasti iniettati
    int capActivations = 0;                // attivazioni del formato d'ingresso (alt diverso da 0)
    double levelMin = 1e9, levelMax = -1e9; // scorta dell'uscita asincrona della scheda, dopo 1 s
    int64_t pbFramesAfterWarmup = 0, pbUfAfterWarmup = 0;
    uint32_t rate = 48000;
    std::map<int, int> alt;                // alt setting attivi
    int claims = 0, releases = 0;

    const uint8_t* descriptors() const { return mDesc.data(); }
    size_t descriptorSize() const { return mDesc.size(); }

    /// Attende che il tempo virtuale arrivi a `uf` (o che la scheda sia staccata). false se scade il tempo reale.
    bool waitUntil(int64_t uf, int timeoutMs) {
        std::unique_lock<std::mutex> lk(mMutex);
        return mTimeCv.wait_for(lk, std::chrono::milliseconds(timeoutMs), [&] { return mNow >= uf || mUnplugged; });
    }
    int64_t now() {
        std::lock_guard<std::mutex> lk(mMutex);
        return mNow;
    }
    /// Fa ripartire il tempo virtuale fermo a Config::holdAtUf.
    void release() {
        std::lock_guard<std::mutex> lk(mMutex);
        mReleased = true;
        mCv.notify_all();
    }
    bool unplugged() {
        std::lock_guard<std::mutex> lk(mMutex);
        return mUnplugged;
    }
    int altOf(int iface) {
        std::lock_guard<std::mutex> lk(mMutex);
        auto it = alt.find(iface);
        return it == alt.end() ? -1 : it->second;
    }

    // ---- UsbTransport ----
    int control(uint8_t type, uint8_t req, uint16_t value, uint16_t /*index*/, uint8_t* data, uint16_t length, unsigned) override {
        std::lock_guard<std::mutex> lk(mMutex);
        if (mUnplugged) return -ENODEV;
        if (type == 0x80 && req == 0x06 && value == 0x0600) { // device qualifier: solo le schede capaci dell'alta velocità
            if (!mCfg.highSpeed || mCfg.noQualifier || length < 10) return -EPIPE;
            const uint8_t q[10] = {10, 6, 0x00, 0x02, 0xEF, 2, 1, 64, 1, 0};
            std::copy(q, q + 10, data);
            return 10;
        }
        if (value != 0x0100) return -EPIPE;
        if (type == 0xA1 && req == 0x01 && length >= 4) { put32(data, mCfg.staleClockRead ? mReported : rate); return 4; }
        if (type == 0x21 && req == 0x01 && length >= 4) {
            const uint32_t r = data[0] | (data[1] << 8) | (data[2] << 16) | (static_cast<uint32_t>(data[3]) << 24);
            if (std::find(mCfg.clockRates.begin(), mCfg.clockRates.end(), r) == mCfg.clockRates.end()) return -EPIPE;
            if (!mRateChanged) rate = r; // dopo il cambio dal pannello la scheda resta lì, qualunque cosa le si chieda
            return 4;
        }
        if (type == 0xA1 && req == 0x02) {
            std::vector<uint8_t> b(2 + 12 * mCfg.clockRates.size());
            b[0] = static_cast<uint8_t>(mCfg.clockRates.size());
            for (size_t i = 0; i < mCfg.clockRates.size(); ++i) {
                put32(&b[2 + 12 * i], mCfg.clockRates[i]);
                put32(&b[6 + 12 * i], mCfg.clockRates[i]);
                put32(&b[10 + 12 * i], 0);
            }
            const size_t n = std::min<size_t>(length, b.size());
            std::copy(b.begin(), b.begin() + static_cast<long>(n), data);
            return static_cast<int>(n);
        }
        if (type == 0x22 && req == 0x01 && length >= 3) {
            if (!mRateChanged) rate = data[0] | (data[1] << 8) | (data[2] << 16);
            return 3;
        }
        if (type == 0xA2 && req == 0x81 && length >= 3) {
            data[0] = static_cast<uint8_t>(rate); data[1] = static_cast<uint8_t>(rate >> 8); data[2] = static_cast<uint8_t>(rate >> 16);
            return 3;
        }
        return -EPIPE;
    }
    int claimInterface(int i) override { // già nostra: il kernel non fa niente
        if (mOwned.insert(i).second) ++claims;
        return 0;
    }
    int releaseInterface(int i) override {
        mOwned.erase(i);
        ++releases;
        return 0;
    }
    int setInterface(int iface, int a) override {
        std::lock_guard<std::mutex> lk(mMutex);
        if (mUnplugged) return -ENODEV;
        if (a != 0 && mStalls < mCfg.setInterfaceStalls) {
            ++mStalls;
            return -EPIPE;
        }
        if (mCfg.maxAltPacket > 0 && a != 0)
            for (const auto& fn : mInfo.functions)
                for (const auto& s : fn.alts)
                    if (s.interfaceNumber == iface && s.altSetting == a && s.data.maxPacketBytes() > mCfg.maxAltPacket) return -ENOSPC;
        alt[iface] = a;
        // nuovo formato: code degli endpoint vuote, flussi che ripartono da capo
        mNextFree.clear();
        mLastDone.clear();
        for (const auto& fn : mInfo.functions)
            for (const auto& s : fn.alts)
                if (s.interfaceNumber == iface) {
                    if (s.capture) {
                        mCapT0 = -1;
                        mCapSent = 0;
                        if (a != 0 && s.altSetting == a) ++capActivations;
                    } else {
                        mPbT0 = -1;
                        mReceived = 0;
                    }
                }
        return 0;
    }
    usbaudio::UsbSpeed speed() override {
        if (mCfg.speedUnknown) return usbaudio::UsbSpeed::Unknown;
        return mCfg.highSpeed ? usbaudio::UsbSpeed::High : usbaudio::UsbSpeed::Full;
    }
    int prepareUrb(usbaudio::IsoUrb&) override { return 0; }
    void releaseUrb(usbaudio::IsoUrb&) override {}

    int submit(usbaudio::IsoUrb& u) override {
        std::unique_lock<std::mutex> lk(mMutex);
        if (mUnplugged) return -ENODEV;
        if (mCfg.shutdownAtUf >= 0 && mNow >= mCfg.shutdownAtUf) return -ESHUTDOWN;
        if (mCfg.submitFailAtUf >= 0 && mNow >= mCfg.submitFailAtUf && (mCfg.submitFailCount <= 0 || mSubmitFails < mCfg.submitFailCount)) {
            ++mSubmitFails;
            return -mCfg.submitFailErrno;
        }
        if (mCfg.sleepIn == 2) realPause(lk);
        Role r = find(u.endpoint);
        if (r.alt == nullptr) return -EINVAL;
        if (u.numPackets < 1 || u.numPackets > usbaudio::kMaxIsoPackets) return -EINVAL;
        const usbaudio::EndpointInfo& ep = r.kind == 3 ? r.alt->feedback : r.alt->data;
        // come usbfs: un pacchetto ogni 2^(bInterval - 1) microframe (alta velocità) o frame (piena velocità)
        const int upp = (mCfg.highSpeed ? 1 : 8) << std::clamp(ep.interval - 1, 0, 10);
        int64_t total = 0;
        for (int i = 0; i < u.numPackets; ++i) total += u.packets[i].length;
        if (total > u.bufferSize) return -EINVAL;
        if (mCfg.maxEndpointPacket > 0 && r.kind != 3 && ep.maxPacketBytes() > mCfg.maxEndpointPacket) return -ENOSPC;
        if (mCfg.maxQueuedUrbs > 0) {
            int queued = 0;
            for (const Pending& q : mPending)
                if (q.urb->endpoint == u.endpoint) ++queued;
            if (queued >= mCfg.maxQueuedUrbs) return -ENOSPC;
        }
        int64_t& next = mNextFree[u.endpoint];
        const int64_t earliest = mNow + 1;
        if (next < earliest) {
            if (next > 0) ++gaps;
            next = earliest;
        }
        Pending p{&u, r.alt, r.kind, upp, next, next, 0, mSeq++, {}};
        // durata di ogni pacchetto: un (micro)frame saltato dal controller lo allunga di un intervallo
        p.mode.assign(static_cast<size_t>(u.numPackets), 0);
        for (int i = 0; i < u.numPackets; ++i) {
            int units = upp;
            if (r.kind == 1 && mCfg.capSkipEvery > 0 && ++mCapSkipSeq % mCfg.capSkipEvery == 0) {
                p.mode[static_cast<size_t>(i)] = mCfg.capSkipLoses ? 2 : 1;
                units += upp;
            } else if (r.kind == 1 && mCfg.capEmptyEvery > 0 && ++mCapEmptySeq % mCfg.capEmptyEvery == 0) {
                p.mode[static_cast<size_t>(i)] = 3;
            } else if (r.kind == 2 && mCfg.pbSkipEvery > 0 && ++mPbSkipSeq % mCfg.pbSkipEvery == 0) {
                p.mode[static_cast<size_t>(i)] = 1;
                units += upp;
            }
            p.end += units;
        }
        next = p.end;
        // consegna: in ritardo (un URB ogni N), con jitter, ma sempre in ordine sullo stesso endpoint
        p.done = p.end;
        if (r.kind == 1 && mCfg.capLateEvery > 0 && ++mCapLateSeq % mCfg.capLateEvery == 0) { p.done += mCfg.capLateUf; ++lateUrbs; }
        if (r.kind == 2 && mCfg.pbLateEvery > 0 && ++mPbLateSeq % mCfg.pbLateEvery == 0) { p.done += mCfg.pbLateUf; ++lateUrbs; }
        if (mCfg.jitterUf > 0) {
            mRand = mRand * 1664525u + 1013904223u;
            p.done += static_cast<int64_t>((mRand >> 8) % static_cast<uint32_t>(mCfg.jitterUf + 1));
        }
        int64_t& last = mLastDone[u.endpoint];
        p.done = std::max(p.done, last);
        last = p.done;
        mPending.push_back(p);
        mCv.notify_all();
        return 0;
    }

    int submitFails() {
        std::lock_guard<std::mutex> lk(mMutex);
        return mSubmitFails;
    }

    /// I tempi del flusso in tempo virtuale: una pausa del PC non è un'interruzione (stallEvery e i ritardi iniettati sì).
    int64_t timeNs() noexcept override {
        std::lock_guard<std::mutex> lk(mMutex);
        return mNow * 125000;
    }

    int discard(usbaudio::IsoUrb& u) override {
        std::lock_guard<std::mutex> lk(mMutex);
        for (auto it = mPending.begin(); it != mPending.end(); ++it) {
            if (it->urb != &u) continue;
            u.status = -ENOENT;
            for (int i = 0; i < u.numPackets; ++i) u.packets[i].actualLength = 0;
            mReady.push_back(&u);
            mPending.erase(it);
            mCv.notify_all();
            return 0;
        }
        return -EINVAL;
    }

    int reap(usbaudio::IsoUrb*& out) override {
        std::unique_lock<std::mutex> lk(mMutex);
        for (;;) {
            if (!mReady.empty()) {
                out = mReady.front();
                mReady.pop_front();
                return 0;
            }
            if (mUnplugged) return -ENODEV;
            if (mPending.empty()) {
                if (mCv.wait_for(lk, std::chrono::seconds(5)) == std::cv_status::timeout) return -ETIMEDOUT;
                continue;
            }
            if (mCfg.stallEvery > 0 && ++mReaps % mCfg.stallEvery == 0) mNow += mCfg.stallUf;
            auto it = std::min_element(mPending.begin(), mPending.end(),
                                       [](const Pending& a, const Pending& b) { return a.done != b.done ? a.done < b.done : a.seq < b.seq; });
            if (mCfg.holdAtUf >= 0 && !mReleased && it->done > mCfg.holdAtUf) {
                // il test non ha ancora finito l'avvio: il tempo virtuale non deve correre avanti
                if (mCv.wait_for(lk, std::chrono::seconds(10)) == std::cv_status::timeout) mReleased = true;
                continue;
            }
            if (mCfg.pacedUfPerMs > 0) {
                const auto ms = std::chrono::duration_cast<std::chrono::milliseconds>(std::chrono::steady_clock::now() - mPaceT0).count();
                if (it->done > static_cast<int64_t>(ms) * mCfg.pacedUfPerMs) {
                    mCv.wait_for(lk, std::chrono::milliseconds(1));
                    continue;
                }
            }
            if (mCfg.freezeAtUf >= 0 && it->done > mCfg.freezeAtUf) {
                // fine della prova: gli URB restano in volo finché l'arresto non li annulla (discard)
                mCv.wait_for(lk, std::chrono::milliseconds(50));
                continue;
            }
            if (mCfg.unplugAtUf >= 0 && std::max(mNow, it->done) >= mCfg.unplugAtUf) {
                mUnplugged = true; // come il kernel: prima tornano tutti gli URB con un errore, poi -ENODEV
                for (const Pending& q : mPending) {
                    q.urb->status = -ENODEV;
                    for (int i = 0; i < q.urb->numPackets; ++i) q.urb->packets[i].actualLength = 0;
                    mReady.push_back(q.urb);
                }
                mPending.clear();
                mTimeCv.notify_all();
                continue;
            }
            if (mCfg.shutdownAtUf >= 0 && std::max(mNow, it->done) >= mCfg.shutdownAtUf) {
                // controller spento (cavo, alimentazione, sospensione): gli URB tornano con -ESHUTDOWN, la scheda resta
                mNow = std::max(mNow, mCfg.shutdownAtUf);
                for (const Pending& q : mPending) {
                    q.urb->status = -ESHUTDOWN;
                    for (int i = 0; i < q.urb->numPackets; ++i) q.urb->packets[i].actualLength = 0;
                    mReady.push_back(q.urb);
                }
                mPending.clear();
                mTimeCv.notify_all();
                continue;
            }
            const Pending p = *it;
            mPending.erase(it);
            mNow = std::max(mNow, p.done);
            if (mCfg.rateChangeAtUf >= 0 && mNow >= mCfg.rateChangeAtUf && mCfg.rateChangeTo != 0 && rate != mCfg.rateChangeTo && !mRateChanged) {
                // la scheda passa a un'altra frequenza: i suoi flussi ripartono da lì (frame contati da capo)
                mRateChanged = true;
                rate = mCfg.rateChangeTo;
                mCapT0 = -1;
                mCapSent = 0;
                mPbT0 = -1;
                mReceived = 0;
            }
            execute(p);
            mTimeCv.notify_all();
            if (mCfg.sleepIn == 1) realPause(lk); // l'URB è pronto ma il thread non viene svegliato
            out = p.urb;
            return 0;
        }
    }

private:
    struct Role {
        const usbaudio::StreamAlt* alt = nullptr;
        int kind = 0; // 1 ingresso, 2 uscita, 3 feedback
    };
    struct Pending {
        usbaudio::IsoUrb* urb;
        const usbaudio::StreamAlt* alt;
        int kind;
        int upp;      // microframe per pacchetto
        int64_t start, end;
        int64_t done; // consegna (>= end: ritardi iniettati)
        uint64_t seq;
        std::vector<uint8_t> mode; // per pacchetto: 0 normale, 1 (micro)frame saltato (dati uniti), 2 saltato (dati persi), 3 vuoto
    };

    static void put32(uint8_t* p, uint32_t v) {
        p[0] = static_cast<uint8_t>(v); p[1] = static_cast<uint8_t>(v >> 8); p[2] = static_cast<uint8_t>(v >> 16); p[3] = static_cast<uint8_t>(v >> 24);
    }

    /// Il thread USB resta fermo una volta, in tempo reale (Config::sleepAtUf): il driver la vede come una pausa.
    void realPause(std::unique_lock<std::mutex>& lk) {
        if (mSlept || mCfg.sleepAtUf < 0 || mNow < mCfg.sleepAtUf) return;
        mSlept = true;
        lk.unlock();
        std::this_thread::sleep_for(std::chrono::milliseconds(mCfg.sleepMs));
        lk.lock();
    }

    Role find(uint8_t address) const {
        for (const auto& fn : mInfo.functions)
            for (const auto& a : fn.alts) {
                auto it = alt.find(a.interfaceNumber);
                if (it == alt.end() || it->second != a.altSetting) continue;
                if (a.data.address == address) return {&a, a.capture ? 1 : 2};
                if (a.feedback.address == address) return {&a, 3};
            }
        return {};
    }

    double baseRate() const { return mCfg.fixedRate > 0 ? mCfg.fixedRate : rate; }
    double trueRate() const { return baseRate() * (1.0 + mCfg.ppm * 1e-6); }

    int64_t captureFrames(int64_t t) const {
        const int64_t dt = t - mCapT0;
        if (mCfg.captureFollowsHost) return static_cast<int64_t>(baseRate()) * dt / 8000;
        return static_cast<int64_t>(std::floor(trueRate() * static_cast<double>(dt) / 8000.0));
    }

    void execute(const Pending& p) {
        usbaudio::IsoUrb& u = *p.urb;
        u.status = 0;
        size_t offset = 0;
        int64_t t = p.start;
        const bool exdev = p.kind == 1 && capActivations <= mCfg.capExdevActivations;
        for (int i = 0; i < u.numPackets; ++i) {
            usbaudio::IsoPacket& pk = u.packets[i];
            const int mode = p.mode.empty() ? 0 : p.mode[static_cast<size_t>(i)];
            const int units = mode == 1 || mode == 2 ? 2 * p.upp : p.upp;
            if (mode == 1 || mode == 2) ++skippedUnits;
            pk.status = 0;
            if (exdev) {
                // formato attivato male (primo avvio sul Teclast): il controller non serve nessun pacchetto
                pk.status = -EXDEV;
                pk.actualLength = 0;
                ++exdevPackets;
            } else if (p.kind == 1) {
                capturePacket(*p.alt, u.buffer + offset, pk, t, units, mode);
            } else if (p.kind == 2) {
                playbackPacket(*p.alt, u.buffer + offset, pk, t, units);
            } else {
                feedbackPacket(u.buffer + offset, pk);
            }
            offset += pk.length;
            t += units;
        }
    }

    void capturePacket(const usbaudio::StreamAlt& a, uint8_t* buf, usbaudio::IsoPacket& pk, int64_t t, int upp, int mode = 0) {
        if (t < mCfg.captureSilentUf || (mCfg.captureStopAtUf >= 0 && t >= mCfg.captureStopAtUf)) {
            pk.actualLength = 0;
            return;
        }
        if (mCapT0 < 0) {
            mCapT0 = t;
            mCapSent = 0;
            mCapNextT = t;
        }
        if (t != mCapNextT) { // coda degli URB rimasta vuota: l'audio di quell'intervallo la scheda non l'ha potuto mandare
            const int64_t f = captureFrames(t);
            if (f > mCapSent) mCapSent = f;
        }
        mCapNextT = t + upp;
        if (mode == 2) { // (micro)frame saltato: la scheda butta l'audio del primo intervallo
            const int64_t drop = captureFrames(t + upp / 2) - mCapSent;
            lostFrames += drop;
            mCapSent += drop;
        }
        const int64_t f0 = mCapSent, f1 = captureFrames(t + upp);
        int frames = static_cast<int>(f1 - f0);
        if (mode == 3) { // pacchetto vuoto: i frame restano alla scheda e partono col pacchetto dopo
            pk.actualLength = 0;
            ++emptyPackets;
            return;
        }
        if (mCfg.captureErrorEvery > 0 && ++mCapPackets % mCfg.captureErrorEvery == 0) {
            pk.status = -EXDEV; // come il kernel per un pacchetto isocrono perso
            pk.actualLength = 0;
            lostFrames += frames;
            mCapSent = f1;
            return;
        }
        const int maxF = static_cast<int>(pk.length) / a.frameBytes();
        if (frames > maxF) { captureOverflow += frames - maxF; frames = maxF; }
        mCapSent = f1;
        mTmp.assign(static_cast<size_t>(frames) * a.channels, 0.0f);
        if (mCfg.sineHz > 0.0) {
            const double w = 2.0 * M_PI * mCfg.sineHz / baseRate();
            for (int j = 0; j < frames; ++j)
                if (mCfg.sineChannel < a.channels)
                    mTmp[static_cast<size_t>(j) * a.channels + mCfg.sineChannel] = static_cast<float>(0.5 * std::sin(w * static_cast<double>(f0 + j)));
        } else {
            for (int j = 0; j < frames; ++j)
                for (int c = 0; c < a.channels; ++c) mTmp[static_cast<size_t>(j) * a.channels + c] = static_cast<float>(signal(f0 + j, c)) / 1024.0f;
        }
        usbaudio::encodeSamples(mTmp.data(), buf, mTmp.size(), a.subslotSize, a.isFloat);
        pk.actualLength = static_cast<uint32_t>(frames * a.frameBytes());
        capturedFrames += frames;
    }

    void playbackPacket(const usbaudio::StreamAlt& a, uint8_t* buf, usbaudio::IsoPacket& pk, int64_t t, int upp) {
        if (pk.length % a.frameBytes() != 0 || static_cast<int>(pk.length) > a.data.maxPacketBytes()) ++badPackets;
        const int frames = static_cast<int>(pk.length) / a.frameBytes();
        mTmp.assign(static_cast<size_t>(frames) * a.channels, 0.0f);
        usbaudio::decodeSamples(buf, mTmp.data(), mTmp.size(), a.subslotSize, a.isFloat);
        for (int j = 0; j < frames; ++j) out0.push_back(static_cast<int>(std::lrint(mTmp[static_cast<size_t>(j) * a.channels] * 1024.0)));
        pk.actualLength = pk.length;
        if (mPbT0 < 0) mPbT0 = t;
        mReceived += frames;
        const double consumed = trueRate() * static_cast<double>(t + upp - mPbT0) / 8000.0;
        const double level = static_cast<double>(mReceived) - consumed;
        if (t - mPbT0 >= 8000) { // dopo un secondo
            levelMin = std::min(levelMin, level);
            levelMax = std::max(levelMax, level);
            pbFramesAfterWarmup += frames;
            pbUfAfterWarmup += upp;
        }
    }

    void feedbackPacket(uint8_t* buf, usbaudio::IsoPacket& pk) {
        uint32_t v;
        uint32_t bytes;
        const double said = trueRate() * (1.0 + mCfg.feedbackPpm * 1e-6);
        if (mCfg.highSpeed) {
            v = static_cast<uint32_t>(std::llround(said / 8000.0 * 65536.0)) << mCfg.feedbackShift;
            bytes = 4;
        } else {
            v = static_cast<uint32_t>(std::llround(said / 1000.0 * 16384.0)); // 10.14 per frame
            bytes = 3;
        }
        bytes = std::min(bytes, pk.length);
        for (uint32_t i = 0; i < bytes; ++i) buf[i] = static_cast<uint8_t>(v >> (8 * i));
        pk.actualLength = bytes;
    }

    std::vector<uint8_t> mDesc;
    Config mCfg;
    usbaudio::DeviceInfo mInfo;
    std::set<int> mOwned; // interfacce prese
    std::mutex mMutex;
    std::condition_variable mCv, mTimeCv;
    std::vector<Pending> mPending;
    std::deque<usbaudio::IsoUrb*> mReady;
    std::map<uint8_t, int64_t> mNextFree;
    int64_t mNow = 0;
    uint64_t mSeq = 0;
    int64_t mReaps = 0;
    int64_t mCapPackets = 0;
    bool mUnplugged = false;
    bool mReleased = false;
    bool mSlept = false;
    int mStalls = 0;
    int mSubmitFails = 0;
    bool mRateChanged = false;
    std::chrono::steady_clock::time_point mPaceT0 = std::chrono::steady_clock::now();
    std::map<uint8_t, int64_t> mLastDone; // ultima consegna per endpoint (in ordine)
    int64_t mCapSent = 0;                 // frame d'ingresso già mandati (o buttati) dall'inizio del flusso
    int64_t mCapNextT = 0;                // inizio atteso del prossimo pacchetto d'ingresso (altrimenti la coda era vuota)
    int64_t mCapSkipSeq = 0, mCapEmptySeq = 0, mPbSkipSeq = 0, mCapLateSeq = 0, mPbLateSeq = 0;
    uint32_t mRand = 1;
    int64_t mCapT0 = -1, mPbT0 = -1;
    int64_t mReceived = 0;
    uint32_t mReported = 48000; // con staleClockRead: la frequenza che la scheda riporta (quella iniziale)
    std::vector<float> mTmp;
};

} // namespace fake

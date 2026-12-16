// FakeCard.h — scheda USB simulata coi suoi buffer interni, in tempo virtuale: misura la latenza vera, non quella stimata.
//
// FakeUsb.h butta l'audio dei momenti in cui il bus è fermo e non ha il buffer d'uscita della scheda: lì un'interruzione
// del flusso non lascia tracce. Una scheda vera invece continua a prendere audio (e lo conserva finché ci sta, poi lo manda
// con pacchetti più grandi) e a suonare quello che ha (poi tace, e riparte quando ha di nuovo una riserva): dopo
// un'interruzione la latenza può restare più alta finché i flussi non ripartono (Zoom H4 in sala prove, 15/12/2026).
//
// Il convertitore d'ingresso produce i suoi frame a ogni (micro)frame, sempre; quello d'uscita li consuma, con o senza
// pacchetti. Ogni frame porta il suo numero (canali 0 e 1), quindi si legge quando è stato preso quello che sta suonando.
// I suoi buffer si svuotano con SET_INTERFACE, come a ogni avvio (o no: flushOnAlt). Anche le pause del thread USB, il tempo della callback
// (spend()) e le richieste di controllo passano in tempo virtuale: ogni prova dà sempre lo stesso risultato.
#pragma once

#include <algorithm>
#include <cerrno>
#include <chrono>
#include <cmath>
#include <condition_variable>
#include <cstdint>
#include <deque>
#include <functional>
#include <map>
#include <mutex>
#include <set>
#include <random>
#include <thread>
#include <utility>
#include <vector>

#include "usbaudio/UacDescriptors.h"
#include "usbaudio/UacFormat.h"
#include "usbaudio/UsbTransport.h"

namespace card {

constexpr int64_t kMs = 1000000; // ns

struct Pause {
    double atS;  // da questo secondo, al primo URB ricevuto...
    double ms;   // ...il thread USB resta fermo tanto
};

struct Config {
    bool highSpeed = false;
    uint32_t rate = 48000;
    // ---- buffer della scheda ----
    double keepMs = 1000;         // audio d'ingresso che conserva mentre nessuno lo legge (0 = butta quello del buco)
    bool fullResets = false;      // buffer d'ingresso pieno: lo butta tutto e ricomincia (false: perde solo il più vecchio)
    double primeMs = 2;           // riserva d'uscita con cui comincia a suonare dopo l'attivazione del formato...
    double reprimeMs = -1;        // ...e dopo essere rimasta senza audio (< 0: come primeMs)
    double outCapMs = 100;        // riserva più grande che tiene: il resto lo butta
    bool flushOnAlt = true;       // SET_INTERFACE svuota i suoi buffer; false: continua a prendere e a suonare come se niente fosse
    bool captureFromAlt = false;  // prende audio già dall'attivazione del formato (di solito: dal primo pacchetto chiesto)
    double lockMs = 0;            // dopo l'attivazione manda pacchetti vuoti per tanto (aggancio del clock)...
    double lockLaterMs = -1;      // ...e dalla seconda attivazione dell'ingresso in poi (< 0: come lockMs)
    double controlMs = 1.5;       // durata di ogni richiesta di controllo, SET_INTERFACE compreso
    // ---- telefono ----
    std::vector<Pause> pauses;    // pause del thread USB, in ordine di tempo
    double randomPerMin = 0;      // più pause a caso: quante al minuto, di almeno randomMin ms...
    double randomMin = 3, randomMean = 1.5, randomMax = 24; // ...più una coda esponenziale, fino a randomMax
    unsigned seed = 1;
    double jitterUs = 0;          // ritardo casuale di ogni risveglio del thread
    // ---- guasti ----
    int queueLimit = 0;           // > 0: più URB di tanti sullo stesso endpoint -> -ENOSPC
    std::map<int, int> altErrno;  // errore (positivo) alla N-esima attivazione di un formato (alt diverso da 0), da 1
    int unplugAtAlt = 0;          // scheda staccata alla N-esima attivazione
    double unplugAtS = -1;        // scheda staccata a questo secondo
    double resetAtS = -1;         // a questo secondo il collegamento cede: pacchetti con errore e URB rifiutati, finché comeBack()
    int realControlUs = 0;        // SET_INTERFACE dura anche tanto tempo vero (gare fra arresto e riallineamento)
    double waveFromS = 1e9, waveToS = 1e9; // canale 0 dell'uscita come lo riceve la scheda, fra questi due istanti (wave)
    double holdS = 1;             // il tempo virtuale si ferma qui finché il test non chiama release() o runTo() (avvio finito)
    double endS = 10;             // fine della prova: il tempo virtuale si ferma qui
};

class Device final : public usbaudio::UsbTransport {
public:
    Device(std::vector<uint8_t> desc, Config c) : mDesc(std::move(desc)), mCfg(std::move(c)), mRng(mCfg.seed) {
        usbaudio::parseDescriptors(mDesc.data(), mDesc.size(), mInfo);
        mUnitNs = mCfg.highSpeed ? 125000 : 1000000;
        mEndNs = static_cast<int64_t>(mCfg.endS * 1e9);
        mHoldNs = static_cast<int64_t>(mCfg.holdS * 1e9);
        scheduleRandom();
    }

    const uint8_t* descriptors() const { return mDesc.data(); }
    size_t descriptorSize() const { return mDesc.size(); }

    // ---- risultati (a tempo fermo: waitEnd(), o dopo stop()) ----
    struct Point {
        double atMs;    // istante
        double realMs;  // età del suono che esce: istante in cui suona meno istante in cui è stato preso
        double shownMs; // latenza che mostrava il driver in quel momento
    };
    struct Hole { double atMs, ms; }; // uscita muta, dopo il primo suono
    std::vector<Point> points;   // uno per millisecondo suonato
    std::vector<Hole> holes;
    int activations = 0;         // formati attivati (alt diverso da 0): 2 per avvio o riallineamento (ingresso e uscita)
    int busGaps = 0;             // volte in cui l'uscita è rimasta senza URB in coda
    double busGapMs = 0;
    int64_t catchUps = 0;        // pacchetti d'ingresso più grandi del normale (recuperano audio conservato)
    int64_t droppedOut = 0;      // frame d'uscita che non stavano nella scheda
    int pausesDone = 0;
    std::vector<float> wave;     // vedi Config::waveFromS
    std::map<int, int> alt;

    /// Latenza che il driver mostra adesso: la chiede la scheda a ogni pacchetto d'uscita.
    void setShown(std::function<double()> f) { mShown = std::move(f); }
    /// Tempo della callback (o qualunque lavoro del thread USB).
    void spend(double ms) {
        std::lock_guard<std::mutex> lk(mMutex);
        mNow += static_cast<int64_t>(ms * 1e6);
    }
    double nowMs() {
        std::lock_guard<std::mutex> lk(mMutex);
        return static_cast<double>(mNow) / 1e6;
    }
    /// L'avvio è finito: il tempo virtuale può passare Config::holdS e corre fino alla fine.
    void release() {
        std::lock_guard<std::mutex> lk(mMutex);
        mHoldNs = INT64_MAX;
        mCv.notify_all();
    }
    /// Collegamento ceduto (Config::resetAtS): il telefono ha resettato la scheda e l'ha ridata al suo driver. È di nuovo lì, ma le
    /// interfacce non sono più di chi le aveva: ogni comando torna EBUSY finché non le richiede.
    void comeBack() {
        std::lock_guard<std::mutex> lk(mMutex);
        mDown = false;
        mCfg.resetAtS = -1;
        alt.clear();
        mNextFree.clear();
        for (const auto& fn : mInfo.functions) {
            mTaken.insert(fn.controlInterface);
            for (const auto& a : fn.alts) mTaken.insert(a.interfaceNumber);
        }
    }
    /// Il tempo virtuale può correre ancora per tanti secondi (un altro avvio dopo runTo()).
    void runFor(double s) {
        std::lock_guard<std::mutex> lk(mMutex);
        mHoldNs = mNow + static_cast<int64_t>(s * 1e9);
        mCv.notify_all();
    }
    /// Il tempo virtuale arriva a questo secondo e lì si ferma (poi runTo() o release() lo fanno ripartire). false se scade il tempo reale.
    bool runTo(double s, int timeoutMs = 60000) {
        std::unique_lock<std::mutex> lk(mMutex);
        mHoldNs = static_cast<int64_t>(s * 1e9);
        mHeld = false;
        mCv.notify_all();
        return mEndCv.wait_for(lk, std::chrono::milliseconds(timeoutMs), [&] { return mHeld || mUnplugged; }) && mHeld;
    }
    /// Attende la fine della prova (o che il flusso si fermi prima: `alive` diventa falso). false se scade il tempo reale.
    bool waitEnd(const std::function<bool()>& alive, int timeoutMs = 120000) {
        std::unique_lock<std::mutex> lk(mMutex);
        for (int t = 0; t < timeoutMs; t += 10) {
            if (mFrozen) return true;
            lk.unlock();
            const bool on = alive();
            lk.lock();
            if (!on) return false;
            mEndCv.wait_for(lk, std::chrono::milliseconds(10));
        }
        return mFrozen;
    }
    /// Valore di mezzo della latenza vera (o di quella mostrata) fra due istanti (s); -1 se non ha suonato niente.
    double median(bool real, double fromS, double toS) const {
        std::vector<double> v;
        for (const Point& p : points)
            if (p.atMs >= fromS * 1000 && p.atMs < toS * 1000) v.push_back(real ? p.realMs : p.shownMs);
        if (v.empty()) return -1.0;
        std::nth_element(v.begin(), v.begin() + static_cast<long>(v.size() / 2), v.end());
        return v[v.size() / 2];
    }
    /// Millisecondi (su tutta la prova, da fromS) in cui la latenza vera superava quella mostrata di più di tolMs.
    double hiddenMs(double tolMs, double fromS = 0) const {
        double n = 0;
        for (const Point& p : points) n += p.atMs >= fromS * 1000 && p.realMs > p.shownMs + tolMs ? 1 : 0;
        return n;
    }
    double holeMs() const {
        double n = 0;
        for (const Hole& h : holes) n += h.ms;
        return n;
    }

    // ---- UsbTransport ----
    int64_t timeNs() noexcept override {
        std::lock_guard<std::mutex> lk(mMutex);
        return mNow;
    }
    void waitNs(int64_t ns) override { spend(static_cast<double>(ns) / 1e6); }
    int control(uint8_t type, uint8_t req, uint16_t value, uint16_t index, uint8_t* data, uint16_t length, unsigned) override {
        std::lock_guard<std::mutex> lk(mMutex);
        if (mUnplugged || mDown) return -ENODEV;
        if ((type & 0x1F) == 1 && mTaken.count(index & 0xFF) > 0) return -EBUSY; // richiesta a un'interfaccia
        if (value != 0x0100) return -EPIPE;
        mNow += static_cast<int64_t>(mCfg.controlMs * 1e6);
        const uint32_t r = mCfg.rate;
        if (type == 0x22 && req == 0x01 && length >= 3) return 3;                                  // UAC1: frequenza sull'endpoint
        if (type == 0xA2 && req == 0x81 && length >= 3) { put(data, r, 3); return 3; }
        if (type == 0xA1 && req == 0x01 && length >= 4) { put(data, r, 4); return 4; }              // UAC2: clock
        if (type == 0x21 && req == 0x01 && length >= 4) return 4;
        if (type == 0xA1 && req == 0x02) {                                                         // UAC2: una frequenza sola
            uint8_t b[14] = {1, 0};
            put(b + 2, r, 4);
            put(b + 6, r, 4);
            int n = 0;
            for (; n < 14 && n < length; ++n) data[n] = b[n];
            return n;
        }
        return -EPIPE;
    }
    int claimInterface(int i) override {
        std::lock_guard<std::mutex> lk(mMutex);
        if (mUnplugged || mDown) return -ENODEV;
        mTaken.erase(i);
        return 0;
    }
    int releaseInterface(int) override { return 0; }
    int setInterface(int iface, int a) override {
        if (mCfg.realControlUs > 0) std::this_thread::sleep_for(std::chrono::microseconds(mCfg.realControlUs));
        std::lock_guard<std::mutex> lk(mMutex);
        if (mUnplugged || mDown) return -ENODEV;
        if (mTaken.count(iface) > 0) return -EBUSY;
        mNow += static_cast<int64_t>(mCfg.controlMs * 1e6);
        playUntil(mNow / mUnitNs); // quello che ha in pancia continua a uscire
        if (a != 0) {
            ++activations;
            if (mCfg.unplugAtAlt > 0 && activations >= mCfg.unplugAtAlt) {
                mUnplugged = true;
                return -ENODEV;
            }
            if (auto it = mCfg.altErrno.find(activations); it != mCfg.altErrno.end()) return -it->second;
        }
        alt[iface] = a;
        for (const auto& fn : mInfo.functions)
            for (const auto& s : fn.alts)
                if (s.interfaceNumber == iface) {
                    mNextFree.erase(s.data.address);
                    if (s.feedback.present()) mNextFree.erase(s.feedback.address);
                    if (s.capture) {
                        if (mCfg.flushOnAlt) mAdcRead = mCfg.captureFromAlt && a != 0 ? produced(mNow / mUnitNs) : -1;
                        mCapOnUnit = mNow / mUnitNs;
                        if (a != 0 && s.altSetting == a) mLock = mCapOn++ > 0 && mCfg.lockLaterMs >= 0 ? mCfg.lockLaterMs : mCfg.lockMs;
                    } else if (mCfg.flushOnAlt) {
                        mOut.clear();
                        mPlaying = mEverPlayed = false;
                    }
                }
        return 0;
    }
    usbaudio::UsbSpeed speed() override { return mCfg.highSpeed ? usbaudio::UsbSpeed::High : usbaudio::UsbSpeed::Full; }
    int prepareUrb(usbaudio::IsoUrb&) override { return 0; }
    void releaseUrb(usbaudio::IsoUrb&) override {}

    int submit(usbaudio::IsoUrb& u) override {
        std::lock_guard<std::mutex> lk(mMutex);
        if (mUnplugged || mDown) return -ENODEV;
        const Role r = find(u.endpoint);
        if (r.alt == nullptr) return -EINVAL; // formato a riposo: l'endpoint non c'è
        if (mTaken.count(r.alt->interfaceNumber) > 0) return -EBUSY;
        if (mCfg.queueLimit > 0) {
            int queued = 0;
            for (const Pending& p : mPending) queued += p.urb->endpoint == u.endpoint ? 1 : 0;
            if (queued >= mCfg.queueLimit) return -ENOSPC;
        }
        const int step = 1 << std::clamp((r.kind == 3 ? r.alt->feedback.interval : r.alt->data.interval) - 1, 0, 10);
        int64_t& next = mNextFree[u.endpoint];
        const int64_t earliest = mNow / mUnitNs + (mCfg.highSpeed ? 8 : 2); // il controller non parte dal (micro)frame in corso
        if (next < earliest) {
            if (next > 0 && r.kind == 2) {
                ++busGaps;
                busGapMs += static_cast<double>((earliest - next) * mUnitNs) / 1e6;
            }
            next = earliest;
        }
        Pending p{&u, r.alt, r.kind, step, next, 0, mSeq++};
        next += static_cast<int64_t>(u.numPackets) * step;
        p.done = next * mUnitNs + 40000;
        mPending.push_back(p);
        mCv.notify_all();
        return 0;
    }
    int discard(usbaudio::IsoUrb& u) override {
        std::lock_guard<std::mutex> lk(mMutex);
        for (auto it = mPending.begin(); it != mPending.end(); ++it) {
            if (it->urb != &u) continue;
            cancel(u, -ENOENT);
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
            if (mUnplugged || (mDown && mPending.empty())) return -ENODEV;
            if (mPending.empty()) {
                if (mCv.wait_for(lk, std::chrono::seconds(5)) == std::cv_status::timeout) return -ETIMEDOUT;
                continue;
            }
            auto it = std::min_element(mPending.begin(), mPending.end(),
                                       [](const Pending& a, const Pending& b) { return a.done != b.done ? a.done < b.done : a.seq < b.seq; });
            if (it->done > mHoldNs) {
                mHeld = true;
                mEndCv.notify_all();
                mCv.wait_for(lk, std::chrono::milliseconds(10));
                continue;
            }
            if (mCfg.unplugAtS >= 0 && std::max(mNow, it->done) >= static_cast<int64_t>(mCfg.unplugAtS * 1e9)) {
                mUnplugged = true; // come il kernel: prima tornano gli URB con un errore, poi -ENODEV
                for (const Pending& p : mPending) cancel(*p.urb, -ENODEV);
                mPending.clear();
                continue;
            }
            if (mCfg.resetAtS >= 0 && !mDown && std::max(mNow, it->done) >= static_cast<int64_t>(mCfg.resetAtS * 1e9)) {
                mDown = true; // gli URB in volo tornano con gli errori nei pacchetti, i nuovi non si possono più mandare
                for (const Pending& p : mPending) {
                    for (int i = 0; i < p.urb->numPackets; ++i) p.urb->packets[i].status = -EPROTO;
                    cancel(*p.urb, 0);
                }
                mPending.clear();
                continue;
            }
            if (it->done > mEndNs) { // fine della prova: gli URB restano in volo finché l'arresto non li annulla
                mFrozen = true;
                mEndCv.notify_all();
                mCv.wait_for(lk, std::chrono::milliseconds(10));
                continue;
            }
            mNow = std::max(mNow, it->done);
            if (mCfg.jitterUs > 0) mNow += static_cast<int64_t>(std::uniform_real_distribution<double>(0, mCfg.jitterUs)(mRng) * 1000);
            applyPauses();
            const Pending p = *it;
            mPending.erase(it);
            execute(p);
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
        int kind, step;
        int64_t unit; // (micro)frame del primo pacchetto
        int64_t done; // ns
        uint64_t seq;
    };
    static constexpr int64_t kSilence = -1;

    static void put(uint8_t* p, uint32_t v, int bytes) {
        for (int i = 0; i < bytes; ++i) p[i] = static_cast<uint8_t>(v >> (8 * i));
    }
    /// Frame passati per i convertitori dall'inizio dei tempi al (micro)frame u.
    int64_t produced(int64_t u) const { return static_cast<int64_t>(mCfg.rate) * u / (mCfg.highSpeed ? 8000 : 1000); }
    int64_t framesOf(double ms) const { return static_cast<int64_t>(ms * mCfg.rate / 1000.0 + 0.5); }

    void cancel(usbaudio::IsoUrb& u, int status) {
        u.status = status;
        for (int i = 0; i < u.numPackets; ++i) u.packets[i].actualLength = 0;
        mReady.push_back(&u);
    }
    Role find(uint8_t address) const {
        for (const auto& fn : mInfo.functions)
            for (const auto& a : fn.alts) {
                auto it = alt.find(a.interfaceNumber);
                if (it == alt.end() || it->second != a.altSetting) continue;
                if (a.data.address == address) return {&a, a.capture ? 1 : 2};
                if (a.feedback.present() && a.feedback.address == address) return {&a, 3};
            }
        return {};
    }

    void scheduleRandom() {
        if (mCfg.randomPerMin <= 0) return;
        std::exponential_distribution<double> wait(mCfg.randomPerMin / 60e9);
        mNextRandom = std::max<int64_t>(mNow, 2000 * kMs) + static_cast<int64_t>(wait(mRng)); // il primo secondo è dell'avvio
    }
    void applyPauses() {
        double ms = 0;
        if (mNextPause < mCfg.pauses.size() && mNow >= static_cast<int64_t>(mCfg.pauses[mNextPause].atS * 1e9)) ms = mCfg.pauses[mNextPause++].ms;
        else if (mCfg.randomPerMin > 0 && mNow >= mNextRandom) {
            ms = std::min(mCfg.randomMax, mCfg.randomMin + std::exponential_distribution<double>(1.0 / mCfg.randomMean)(mRng));
            scheduleRandom();
        }
        if (ms <= 0) return;
        mNow += static_cast<int64_t>(ms * 1e6);
        ++pausesDone;
    }

    /// Il convertitore d'uscita fino al (micro)frame u.
    void playUntil(int64_t u) {
        for (; mDacUnit < u; ++mDacUnit) {
            const int64_t at = produced(mDacUnit), need = produced(mDacUnit + 1) - at;
            const double riserva = mEverPlayed && mCfg.reprimeMs >= 0 ? mCfg.reprimeMs : mCfg.primeMs;
            if (!mPlaying && static_cast<int64_t>(mOut.size()) >= std::max(need, framesOf(riserva))) mPlaying = mEverPlayed = true;
            int64_t first = kSilence;
            if (mPlaying) {
                if (static_cast<int64_t>(mOut.size()) < need) mPlaying = false;
                else {
                    first = mOut.front();
                    mOut.erase(mOut.begin(), mOut.begin() + static_cast<long>(need));
                }
            }
            if (mDacUnit * mUnitNs >= mEndNs) continue; // prova finita: quello che succede con l'arresto non conta
            const double ms = static_cast<double>(mDacUnit * mUnitNs) / 1e6, dur = static_cast<double>(mUnitNs) / 1e6;
            if (first == kSilence) {
                if (mHeard) {
                    if (!holes.empty() && holes.back().atMs + holes.back().ms >= ms - dur / 2) holes.back().ms += dur;
                    else holes.push_back({ms, dur});
                }
                continue;
            }
            const double age = static_cast<double>(at - first) * 1000.0 / mCfg.rate;
            if (age < 0 || age > 500) continue; // frame dentro una sfumatura: il numero non si legge
            mHeard = true;
            if (mCfg.highSpeed && mDacUnit % 8 != 0) continue;
            points.push_back({ms, age, mShownNow});
        }
    }

    void execute(const Pending& p) {
        usbaudio::IsoUrb& u = *p.urb;
        u.status = 0;
        size_t offset = 0;
        for (int i = 0; i < u.numPackets; ++i) {
            usbaudio::IsoPacket& pk = u.packets[i];
            const int64_t unit = p.unit + static_cast<int64_t>(i) * p.step;
            pk.status = 0;
            if (p.kind == 1) capture(*p.alt, u.buffer + offset, pk, unit);
            else if (p.kind == 2) playback(*p.alt, u.buffer + offset, pk, unit);
            else {
                const uint32_t v = static_cast<uint32_t>(std::llround(mCfg.rate / 8000.0 * 65536.0));
                pk.actualLength = std::min<uint32_t>(pk.length, 4);
                put(u.buffer + offset, v, static_cast<int>(pk.actualLength));
            }
            offset += pk.length;
        }
    }

    void capture(const usbaudio::StreamAlt& a, uint8_t* buf, usbaudio::IsoPacket& pk, int64_t unit) {
        if (static_cast<double>((unit - mCapOnUnit) * mUnitNs) < mLock * 1e6) {
            pk.actualLength = 0;
            mAdcRead = -1;
            return;
        }
        const int64_t have = produced(unit), nominal = have - produced(unit - 1);
        if (mAdcRead < 0) mAdcRead = have - nominal;
        const int64_t keep = framesOf(mCfg.keepMs) + nominal + 1;
        if (have - mAdcRead > keep) mAdcRead = mCfg.fullResets ? have - nominal : have - keep;
        const int maxFrames = static_cast<int>(pk.length) / a.frameBytes();
        const int n = static_cast<int>(std::min<int64_t>(maxFrames, have - mAdcRead));
        if (n > nominal + 1) ++catchUps;
        mTmp.assign(static_cast<size_t>(n) * a.channels, 0.0f);
        for (int j = 0; j < n; ++j) {
            const int64_t k = mAdcRead + j;
            mTmp[static_cast<size_t>(j) * a.channels] = static_cast<float>(k % 30000 - 15000) / 32768.0f;
            mTmp[static_cast<size_t>(j) * a.channels + 1] = static_cast<float>(k / 30000 - 15000) / 32768.0f;
        }
        mAdcRead += n;
        usbaudio::encodeSamples(mTmp.data(), buf, mTmp.size(), a.subslotSize, a.isFloat);
        pk.actualLength = static_cast<uint32_t>(n * a.frameBytes());
    }

    void playback(const usbaudio::StreamAlt& a, const uint8_t* buf, usbaudio::IsoPacket& pk, int64_t unit) {
        playUntil(unit);
        if (mShown) mShownNow = mShown();
        const int n = static_cast<int>(pk.length) / a.frameBytes();
        mTmp.assign(static_cast<size_t>(n) * a.channels, 0.0f);
        usbaudio::decodeSamples(buf, mTmp.data(), mTmp.size(), a.subslotSize, a.isFloat);
        if (const double s = static_cast<double>(unit * mUnitNs) / 1e9; s >= mCfg.waveFromS && s < mCfg.waveToS)
            for (int j = 0; j < n; ++j) wave.push_back(mTmp[static_cast<size_t>(j) * a.channels]);
        for (int j = 0; j < n; ++j) {
            const auto c0 = static_cast<int64_t>(std::lrint(mTmp[static_cast<size_t>(j) * a.channels] * 32768.0f));
            const auto c1 = static_cast<int64_t>(std::lrint(mTmp[static_cast<size_t>(j) * a.channels + 1] * 32768.0f));
            if (static_cast<int64_t>(mOut.size()) >= framesOf(mCfg.outCapMs)) ++droppedOut;
            else mOut.push_back(c1 == 0 ? kSilence : (c1 + 15000) * 30000 + c0 + 15000);
        }
        pk.actualLength = pk.length;
    }

    std::vector<uint8_t> mDesc;
    Config mCfg;
    usbaudio::DeviceInfo mInfo;
    std::mt19937 mRng;
    std::function<double()> mShown;
    std::mutex mMutex;
    std::condition_variable mCv, mEndCv;
    std::vector<Pending> mPending;
    std::deque<usbaudio::IsoUrb*> mReady;
    std::map<uint8_t, int64_t> mNextFree; // primo (micro)frame libero di ogni endpoint
    std::vector<float> mTmp;
    int64_t mUnitNs = 1000000, mNow = 10 * kMs, mEndNs = 0, mHoldNs = 0, mNextRandom = 0;
    uint64_t mSeq = 0;
    size_t mNextPause = 0;
    bool mFrozen = false, mUnplugged = false, mHeld = false;
    bool mDown = false;     // collegamento ceduto (resetAtS)
    std::set<int> mTaken;   // interfacce che il telefono ha ridato al suo driver
    // scheda
    int64_t mAdcRead = -1, mCapOnUnit = 0; // primo frame non ancora mandato; attivazione dell'ingresso
    double mLock = 0;
    int mCapOn = 0;
    std::deque<int64_t> mOut;              // frame da suonare (il loro numero, o kSilence)
    int64_t mDacUnit = 0;
    bool mPlaying = false, mEverPlayed = false, mHeard = false;
    double mShownNow = 0;
};

} // namespace card

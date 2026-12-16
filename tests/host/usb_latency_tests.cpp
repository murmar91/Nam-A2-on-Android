// Latenza vera del driver USB dell'app dopo un'interruzione del flusso (docs/DECISIONI.md §7z45): driver vero, scheda simulata coi
// suoi buffer interni (FakeCard.h), tempo virtuale. La latenza si legge dai campioni che escono, non dalla stima.
#include <cmath>
#include <cstdio>
#include <memory>
#include <string>
#include <thread>
#include <vector>

#include "FakeCard.h"
#include "FakeUsbDescriptors.h"
#include "usbaudio/StreamGap.h"
#include "usbaudio/UsbAudioDevice.h"
#include "usbaudio/UsbLog.h"

using namespace usbaudio;

static int checks = 0, fails = 0;
#define CHECK(c, ...)                                                       \
    do {                                                                    \
        ++checks;                                                           \
        if (!(c)) {                                                         \
            std::printf("  FAIL %s:%d  %s  ", __FILE__, __LINE__, #c);      \
            std::printf(__VA_ARGS__);                                       \
            std::printf("\n");                                              \
            ++fails;                                                        \
        }                                                                   \
    } while (0)

static constexpr int64_t kMs = 1000000;

// ------------------------------------------------------------------ regole (StreamGap.h)

static void testClock() {
    constexpr int64_t U = kMs;
    auto run = [&](UrbClock& c, int64_t& t, int n, int64_t late) { // n arrivi puntuali, consegnati con un ritardo fisso
        UrbClock::Shift s;
        for (int i = 0; i < n; ++i) {
            t += U;
            if (const UrbClock::Shift x = c.arrived(t + late); x.ns > 0) s = x;
            CHECK(c.holeNs(t + late) == 0, "nessun buco da puntuali");
        }
        return s;
    };
    {
        UrbClock c;
        c.reset(1.0, 4);
        int64_t t = 5 * U;
        run(c, t, 100, 40000);
        // un URB in ritardo entro la coda: nessuna interruzione; oltre: di quanto supera i tre URB rimasti
        t += U;
        c.arrived(t + 40000 + 2900000);
        CHECK(c.lateNs(t + 40000 + 2900000) == 2900000, "ritardo %lld", static_cast<long long>(c.lateNs(t + 40000 + 2900000)));
        CHECK(c.holeNs(t + 40000 + 2900000) == 0, "2,9 ms con 4 URB da 1 ms: la coda non è finita");
        t += U;
        c.arrived(t + 40000 + 7000000);
        CHECK(c.holeNs(t + 40000 + 7000000) == 4000000, "7 ms: bus fermo 4 ms, non %lld", static_cast<long long>(c.holeNs(t + 40000 + 7000000)));
    }
    {
        // dopo un'interruzione contata: il resto misurato dagli arrivi (il bus riparte 1 ms dopo l'invio)
        UrbClock c;
        c.reset(1.0, 4);
        int64_t t = 0;
        run(c, t, 64, 0);
        t += U;
        c.arrived(t + 7 * U);
        const int64_t hole = c.holeNs(t + 7 * U);
        c.restart(hole);
        for (int i = 0; i < 3; ++i) { t += U; c.arrived(std::max(t, t - (i + 1) * U + 7 * U)); } // gli altri URB già finiti
        t += 5 * U; // 4 ms visti + 1 ms di ripartenza
        const UrbClock::Shift s = run(c, t, 40, 0);
        CHECK(s.counted && std::llabs(s.ns - U) < 1000, "resto dell'interruzione %lld ns invece di 1 ms", static_cast<long long>(s.ns));
        CHECK(run(c, t, 200, 0).ns == 0, "poi più niente");
    }
    {
        // spostamento che il thread non ha visto: serve che gli arrivi restino indietro per tre finestre
        UrbClock c;
        c.reset(1.0, 4);
        int64_t t = 0;
        run(c, t, 64, 0);
        CHECK(run(c, t, 20, 900000).ns == 0 && run(c, t, 60, 0).ns == 0, "20 ms di consegne lente non sono un'interruzione");
        t += U;
        const UrbClock::Shift s = run(c, t, 80, 0);
        CHECK(!s.counted && s.ns == U, "bus fermo 1 ms: %lld", static_cast<long long>(s.ns));
    }
    {
        // deriva fra i due orologi (200 ppm) e consegne irregolari per dieci minuti: mai un falso allarme
        UrbClock c;
        c.reset(1.0, 4);
        unsigned r = 1;
        int alarms = 0;
        for (int64_t i = 1; i <= 600000; ++i) {
            r = r * 1664525u + 1013904223u;
            const int64_t now = i * U + i * 200 + static_cast<int64_t>((r >> 8) % 1500000);
            alarms += c.arrived(now).ns > 0 || c.holeNs(now) > 500000 ? 1 : 0;
        }
        CHECK(alarms == 0, "%d falsi allarmi", alarms);
    }
}

static void testQueueRule() {
    auto ms = [](double x) { return static_cast<int64_t>(x * 1e6); };
    CHECK(queueAfterPause(4, ms(3.5), 1.0, 12) == 6, "pausa 3,5 ms: %d", queueAfterPause(4, ms(3.5), 1.0, 12));
    CHECK(queueAfterPause(4, ms(7.2), 1.0, 12) == 10, "pausa 7,2 ms: %d", queueAfterPause(4, ms(7.2), 1.0, 12));
    CHECK(queueAfterPause(8, ms(7.2), 1.0, 12) == 10, "da 8");
    CHECK(queueAfterPause(10, ms(7.2), 1.0, 12) == 11, "sempre almeno uno in più");
    CHECK(queueAfterPause(4, ms(24.3), 1.0, 12) == 6, "una pausa che nemmeno 12 ms reggono: solo due in più");
    CHECK(queueAfterPause(11, ms(24.3), 1.0, 12) == 12 && queueAfterPause(12, ms(5), 1.0, 12) == 12, "mai oltre il massimo");
    CHECK(queueAfterPause(4, ms(10.5), 1.0, 12) == 12, "una pausa che la coda più lunga regge appena: subito quella");
    CHECK(queueAfterPause(4, ms(500), 1.0, 12) == 4, "app congelata per mezzo secondo: la coda non c'entra");
    CHECK(queueAfterPause(8, ms(4.2), 0.5, 24) == 13, "URB da 0,5 ms: %d", queueAfterPause(8, ms(4.2), 0.5, 24));
    // la coda nuova regge davvero la pausa vista
    for (double p = 3; p < 10; p += 0.1) {
        const int n = queueAfterPause(4, ms(p), 1.0, 12);
        CHECK((n - 1) * 1.0 >= p + 0.5, "pausa %.1f ms con %d URB", p, n);
    }
}

static void testPolicy() {
    using A = RealignPolicy::Action;
    constexpr int64_t S = 1000 * kMs;
    {
        RealignPolicy p;
        int64_t t = 10 * S;
        CHECK(p.hole(0, t, 5 * kMs, 8 * kMs) && p.atHole(t, true, false), "interruzione lunga: subito");
        CHECK(!p.hole(1, t + kMs, 4 * kMs, 7 * kMs) && p.pendingNs() == 5 * kMs, "la stessa pausa vista dall'uscita non si somma");
        CHECK(!p.hole(1, t + 60 * kMs, 2 * kMs, 0, RealignPolicy::kSameLateNs) && p.pendingNs() == 6 * kMs && p.eventNs() == 6 * kMs && p.lateNs() == 8 * kMs,
              "il resto misurato dopo si somma al suo verso: %lld", static_cast<long long>(p.pendingNs()));
        CHECK(!p.atHole(t, false, false), "non mentre si registra");
        p.realigned(t + 15 * kMs, false);
        p.restarted(15 * kMs);
        CHECK(p.pendingNs() == 0 && p.poll(t + S, kMs, true, true, false) == A::None, "fatto: niente in sospeso");
        // un'altra subito dopo: si aspetta, poi al primo silenzio
        t += S;
        p.hole(0, t, 6 * kMs, 9 * kMs);
        CHECK(!p.atHole(t, true, false), "appena riallineata: non di nuovo subito");
        A a = A::None;
        int64_t at = 0;
        for (int64_t i = 1; i < 10000 && a == A::None; ++i) a = p.poll(at = t + i * kMs, kMs, i > 1500, true, false);
        CHECK(a == A::Now && at - t > 1500 * kMs && at - t < 1600 * kMs, "al silenzio, dopo %lld ms", static_cast<long long>((at - t) / kMs));
    }
    {
        RealignPolicy p; // piccola, e si suona senza mai smettere: non si fa; due piccole insieme sì, con la sfumatura
        p.hole(1, 10 * S, 2 * kMs, 5 * kMs);
        CHECK(!p.atHole(10 * S, true, false), "2 ms: non subito");
        bool any = false;
        for (int64_t i = 1; i < 60000; ++i) any = any || p.poll(10 * S + i * kMs, kMs, false, true, false) != A::None;
        CHECK(!any, "2 ms: non vale un buco nel suono");
        p.hole(1, 80 * S, 2 * kMs, 5 * kMs);
        CHECK(p.pendingNs() == 4 * kMs && p.atHole(80 * S, true, false), "con la seconda sì");
    }
    {
        RealignPolicy p; // registrazione in corso per un minuto, senza silenzi: si riallinea qualche secondo dopo la fine
        p.hole(0, 10 * S, 5 * kMs, 8 * kMs);
        A a = A::None;
        int64_t i = 1;
        for (; i < 100000 && a == A::None; ++i) a = p.poll(10 * S + i * kMs, kMs, false, i > 60000, false);
        CHECK(a == A::AfterFade && i > 62900 && i < 63100, "dopo %lld ms", static_cast<long long>(i));
    }
    {
        RealignPolicy p; // scheda lenta a ripartire: mai mentre si suona
        p.realigned(5 * S, false);
        p.restarted(400 * kMs);
        p.hole(0, 60 * S, 20 * kMs, 23 * kMs);
        CHECK(!p.atHole(60 * S, true, false), "scheda lenta: non nel mezzo di una nota");
        A a = A::None;
        for (int64_t i = 1; i < 20000 && a == A::None; ++i) a = p.poll(60 * S + i * kMs, kMs, false, true, false);
        CHECK(a == A::None, "nemmeno con la sfumatura");
        for (int64_t i = 20000; i < 20100 && a == A::None; ++i) a = p.poll(60 * S + i * kMs, kMs, true, true, false);
        CHECK(a == A::Now, "nel silenzio sì");
    }
    {
        RealignPolicy p; // coda già al massimo e interruzioni continue: sempre più di rado (10, 20, 40, 60 s)
        int64_t t = 10 * S, last = 0;
        std::vector<int64_t> gaps;
        for (int i = 0; i < 400; ++i, t += S / 2) {
            p.hole(0, t, 5 * kMs, 20 * kMs);
            if (!p.atHole(t, true, true)) continue;
            p.realigned(t, true);
            if (last) gaps.push_back((t - last) / S);
            last = t;
        }
        CHECK(gaps.size() >= 4 && gaps[0] == 10 && gaps[1] == 20 && gaps[2] == 40 && gaps[3] == 60, "%zu intervalli, il primo %lld s", gaps.size(),
              static_cast<long long>(gaps.empty() ? 0 : gaps[0]));
    }
}

// ------------------------------------------------------------------ driver + scheda

/// La chitarra passa com'è; in certi intervalli l'uscita tace, o si registra (il driver non può togliere l'audio).
struct Player final : AudioCallback {
    card::Device* dev = nullptr;
    double cbMs = 0.13;                          // durata della callback, in tempo virtuale
    double quietFrom = 1e9, quietTo = 1e9, quietEvery = 0, quietFor = 0; // silenzi (s): uno, o periodici
    double recFrom = 1e9, recTo = 1e9;
    float level = 0;                             // > 0: uscita costante invece della chitarra
    long calls = 0;
    bool quiet(double s) const { return (s >= quietFrom && s < quietTo) || (quietEvery > 0 && std::fmod(s, quietEvery) < quietFor); }
    void onAudio(const float* in, int inCh, float* out, int outCh, int n) noexcept override {
        ++calls;
        if (in != nullptr && out != nullptr && !quiet(dev->nowMs() / 1000))
            for (int i = 0; i < n; ++i)
                for (int c = 0; c < outCh; ++c) out[i * outCh + c] = level > 0 ? level : in[i * inCh + std::min(c, 1)];
        dev->spend(cbMs);
    }
    bool mayInterrupt() noexcept override {
        const double s = dev->nowMs() / 1000;
        return !(s >= recFrom && s < recTo);
    }
};

/// Come AAudioHost: il ciclo parte `lateMs` dopo che gli URB sono stati mandati.
struct LateHost final : LoopHost {
    card::Device* dev = nullptr;
    double lateMs = 0;
    int runs = 0;
    std::thread thread;
    bool run(std::function<void()> loop, std::string&) override {
        ++runs;
        dev->spend(lateMs);
        thread = std::thread(std::move(loop));
        return true;
    }
    void join() override { if (thread.joinable()) thread.join(); }
    const char* name() const override { return "prova"; }
};

struct Setup {
    card::Config card;
    Player player;
    int urbMicros = 1000, urbCount = 4;
    double lateMs = -1; // >= 0: LoopHost in ritardo
    bool realign = true;
    bool capture = true;
    int maxUrbCount = 32;
    double stopAtMs = -1; // arresto in questo istante invece che alla fine
};

struct Result {
    std::string startError, lastError, report, log;
    Stats st;
    bool ended = false;
    std::unique_ptr<UsbAudioDevice> ua; // tiene viva la scheda
    card::Device* dev = nullptr;
    int hostRuns = 0;
    double shown(double a, double b) const { return dev->median(false, a, b); }
    double real(double a, double b) const { return dev->median(true, a, b); }
};

static StartOptions options(const Setup& s) {
    StartOptions o;
    o.sampleRate = s.card.rate;
    o.urbMicros = s.urbMicros;
    o.urbCount = s.urbCount;
    o.maxUrbCount = s.maxUrbCount;
    o.realign = s.realign;
    o.playback = true;
    o.capture = s.capture;
    o.maxCallbackFrames = 2048;
    o.pinFastCores = false;
    o.checkRate = false; // il tempo virtuale corre durante start(): la frequenza la provano gli altri test
    o.firstDataTimeoutMs = o.firstFramesTimeoutMs = 10000; // PC carico
    return o;
}

static Result run(Setup& s) {
    Result r;
    const auto desc = s.card.highSpeed ? fakeusb::tascamLike(true) : fakeusb::h4Real();
    r.dev = new card::Device(desc, s.card);
    s.player.dev = r.dev;
    r.ua = std::make_unique<UsbAudioDevice>(std::unique_ptr<UsbTransport>(r.dev));
    LateHost* host = nullptr;
    if (s.lateMs >= 0) {
        auto h = std::make_unique<LateHost>();
        host = h.get();
        h->dev = r.dev;
        h->lateMs = s.lateMs;
        r.ua->setLoopHost(std::move(h));
    }
    drainLog();
    r.startError = r.ua->open(desc.data(), desc.size());
    if (!r.startError.empty()) return r;
    UsbAudioDevice& ua = *r.ua;
    r.dev->setShown([&ua] { return ua.stats().latencyMs; });
    r.startError = ua.start(options(s), &s.player);
    r.dev->release();
    if (host != nullptr) r.hostRuns = host->runs;
    if (r.startError.empty()) {
        if (s.stopAtMs >= 0) {
            while (r.dev->nowMs() < s.stopAtMs && ua.stats().state == 1) std::this_thread::yield();
        } else {
            r.ended = r.dev->waitEnd([&] { return ua.stats().state == 1; });
        }
        r.st = ua.stats();
        r.lastError = ua.lastError();
        ua.stop();
        r.report = ua.arrivalReport();
    }
    r.log = drainLog();
    r.dev->setShown(nullptr);
    return r;
}

/// Le schede che si possono incontrare: cosa fanno dell'audio che nessuno legge, con quanta riserva ripartono, e se la
/// riattivazione dei formati le svuota.
struct CardKind { const char* name; double keep; bool resets; double reprime; bool flush; };
static const CardKind kCards[] = {
    {"conserva tutto", 1000, false, -1, true}, {"conserva 10 ms", 10, false, -1, true}, {"conserva 10 ms, poi butta tutto", 10, true, -1, true},
    {"butta l'audio del buco", 0, false, -1, true}, {"riparte con più riserva", 5, false, 12, true}, {"conserva 30 ms e non si svuota mai", 30, false, -1, false},
};
static void use(card::Config& c, const CardKind& k) { c.keepMs = k.keep; c.fullResets = k.resets; c.reprimeMs = k.reprime; c.flushOnAlt = k.flush; }

static void testCleanStart() {
    for (int count : {4, 8, 12})
        for (uint32_t rate : {48000u, 44100u})
            for (bool hs : {false, true}) {
                Setup s;
                s.card.highSpeed = hs;
                s.card.rate = rate;
                s.urbCount = count;
                s.card.endS = 5;
                Result r = run(s);
                CHECK(r.startError.empty() && r.ended, "avvio: %s", r.startError.c_str());
                // alta velocità: il controllore parte un millisecondo dopo, non due
                CHECK(std::fabs(r.real(1, 5) - r.shown(1, 5)) < 1.6, "%s %u Hz x%d: vera %.1f, mostrata %.1f", hs ? "HS" : "FS", rate, count, r.real(1, 5),
                      r.shown(1, 5));
                CHECK(r.st.interruptions == 0 && r.st.realigns == 0 && r.dev->busGaps == 0, "nessuna interruzione");
                CHECK(r.dev->activations == 2 && r.st.urbCount == count, "formati attivati una volta per verso (%d), coda %d", r.dev->activations, r.st.urbCount);
            }
}

static void testLateThread() {
    // Il thread di AAudio arriva decine di ms dopo i primi URB: senza rimedio la scheda che conserva l'audio parte già in ritardo
    for (const CardKind& k : kCards)
        for (double late : {2.0, 60.0, 250.0}) {
            Setup s;
            use(s.card, k);
            s.lateMs = late;
            s.card.endS = 5;
            Result r = run(s);
            CHECK(r.startError.empty() && r.ended && r.hostRuns == 1, "avvio: %s", r.startError.c_str());
            CHECK(std::fabs(r.real(0.5, 5) - r.shown(0.5, 5)) < 1.1, "%s, thread dopo %.0f ms: vera %.1f, mostrata %.1f", k.name, late, r.real(0.5, 5),
                  r.shown(0.5, 5));
            CHECK(r.st.realigns == 0 && r.st.urbCount == 4, "la riattivazione dell'avvio non è un riallineamento (%llu), coda %d",
                  static_cast<unsigned long long>(r.st.realigns), r.st.urbCount);
            CHECK(r.dev->activations == (late > 4 ? 4 : 2), "%d attivazioni", r.dev->activations);
            CHECK((r.st.startLateMs > 0) == (late > 4) && (r.log.find("flussi riattivati prima di cominciare") != std::string::npos) == (late > 4),
                  "ritardo %.1f ms nel registro", r.st.startLateMs);
        }
    for (const CardKind& k : kCards) { // senza riallineamento (scheda che non lo sopporta): l'audio arretrato si butta lo stesso
        if (k.keep > 60 || k.reprime > 0) continue; // di più non si aspetta; la riserva della scheda la cambia solo la riattivazione
        Setup s;
        use(s.card, k);
        s.lateMs = 60;
        s.realign = false;
        s.card.endS = 5;
        Result r = run(s);
        CHECK(std::fabs(r.real(1, 5) - r.shown(1, 5)) < 1.1 && r.st.interruptions == 0 && r.dev->activations == 2, "%s: vera %.1f, mostrata %.1f", k.name, r.real(1, 5),
              r.shown(1, 5));
    }
}

static void testInterruption() {
    for (const CardKind& k : kCards)
        for (bool hs : {false, true})
            for (double pause : {5.0, 7.2, 12.0, 24.0}) {
                if (hs && k.keep < 10) continue; // alta velocità: bastano le schede che conservano l'audio (prove più lunghe)
                Setup s;
                use(s.card, k);
                s.card.highSpeed = hs;
                s.card.pauses = {{5, pause}};
                s.card.endS = 12;
                s.player.cbMs = 0.13;
                Setup off = s;
                off.realign = false;
                Result r = run(s);
                CHECK(r.startError.empty() && r.ended && r.st.state == 1, "avvio: %s %s", r.startError.c_str(), r.lastError.c_str());
                const double base = r.real(1, 4.9) - r.shown(1, 4.9); // scarto dell'avvio: i buffer della scheda a regime
                CHECK(r.st.interruptions == 1 && r.st.realigns == 1, "%s, pausa %.1f: %llu interruzioni, %llu riallineamenti", k.name, pause,
                      static_cast<unsigned long long>(r.st.interruptions), static_cast<unsigned long long>(r.st.realigns));
                CHECK(std::fabs(r.real(5.2, 12) - r.shown(5.2, 12) - base) < 1.1, "%s %s, pausa %.1f ms: vera %.1f, mostrata %.1f (scarto all'avvio %.1f)", hs ? "HS" : "FS",
                      k.name, pause, r.real(5.2, 12), r.shown(5.2, 12), base);
                CHECK(r.st.urbCount == (pause < 10 ? queueAfterPause(4, static_cast<int64_t>((pause + 0.14) * 1e6), 1.0, 12) : 6), "coda %d dopo una pausa di %.1f ms",
                      r.st.urbCount, pause);
                CHECK(std::fabs(r.shown(6, 12) - r.shown(1, 4.9) - (r.st.urbCount - 4)) < 0.6, "la latenza mostrata comprende la coda più lunga: %.1f -> %.1f",
                      r.shown(1, 4.9), r.shown(6, 12));
                CHECK(std::fabs(r.st.longestInterruptionMs - (pause - 3)) < 2.2, "interruzione di %.1f ms con una pausa di %.1f", r.st.longestInterruptionMs, pause);
                // una scheda che non si svuota deve prima smaltire l'audio arretrato: il silenzio dura di più
                CHECK(r.dev->holeMs() < (k.flush ? pause + 30 : 2 * pause + 45), "%s: silenzio in tutto %.0f ms con una pausa di %.1f", k.name, r.dev->holeMs(), pause);
                CHECK(r.st.realignMs > 5 && r.st.realignMs < (k.flush ? 21 : 50), "%s: riallineata in %.1f ms", k.name, r.st.realignMs);
                CHECK(r.report.find("Interruzioni del flusso: 1") != std::string::npos, "rapporto: %s", r.report.c_str());
                if (!k.resets && k.keep >= 10 && !hs) { // il difetto: senza riallineamento la latenza resta più alta
                    Result q = run(off);
                    const double want = std::min(pause - 3, k.keep) - 1.5;
                    CHECK(q.real(11, 12) - q.real(1, 4.9) > want, "simulazione, %s, pausa %.1f: vera %.1f -> %.1f", k.name, pause, q.real(1, 4.9), q.real(11, 12));
                    CHECK(q.st.realigns == 0 && q.shown(11, 12) > q.shown(1, 4.9) + want, "almeno si vede: %.1f", q.shown(11, 12));
                }
            }
}

static void testRehearsal() {
    // sala prove: 14 minuti con le pause viste l'11/11 (5-6 al minuto, 3-7,2 ms) più una da 24 ms ogni 4 minuti
    for (const CardKind& k : kCards) {
        Setup s;
        use(s.card, k);
        s.card.randomPerMin = 5.8;
        s.card.randomMax = 7.2;
        for (double t = 240; t < 840; t += 240) s.card.pauses.push_back({t, 24});
        s.card.endS = 840;
        Result r = run(s);
        CHECK(r.ended && r.st.state == 1, "flusso vivo: %s", r.lastError.c_str());
        CHECK(r.dev->hiddenMs(2.1, 1) < 200, "%s: latenza vera oltre quella mostrata per %.0f ms", k.name, r.dev->hiddenMs(2.1, 1));
        CHECK(r.real(800, 840) < 16.6 && std::fabs(r.real(800, 840) - r.shown(800, 840)) < 1.1, "%s: alla fine vera %.1f, mostrata %.1f", k.name, r.real(800, 840),
              r.shown(800, 840));
        CHECK(r.st.interruptions <= 8 && r.st.realigns <= 8, "%llu interruzioni su %d pause", static_cast<unsigned long long>(r.st.interruptions), r.dev->pausesDone);
        CHECK(r.dev->holeMs() < 350, "silenzi in tutto %.0f ms", r.dev->holeMs());
        CHECK(r.st.underruns == 0, "%llu buchi", static_cast<unsigned long long>(r.st.underruns));
    }
}

static void testSmall() {
    // 1-2 ms di interruzione mentre si suona: nessun buco in più; si sistema alla prima pausa della musica
    Setup s;
    s.card.pauses = {{5, 3.4}};
    s.player.quietFrom = 9;
    s.player.quietTo = 10;
    s.card.endS = 14;
    Result r = run(s);
    CHECK(r.st.interruptions == 1 && r.st.realigns == 1 && r.st.urbCount > 4, "%llu riallineamenti, coda %d", static_cast<unsigned long long>(r.st.realigns), r.st.urbCount);
    CHECK(r.shown(6, 8.9) > r.shown(1, 4.9) + 1.5, "in attesa la stima lo dice: %.1f -> %.1f", r.shown(1, 4.9), r.shown(6, 8.9));
    CHECK(std::fabs(r.real(10.5, 14) - r.shown(10.5, 14)) < 1.1, "poi vera %.1f, mostrata %.1f", r.real(10.5, 14), r.shown(10.5, 14));
    for (const auto& h : r.dev->holes) CHECK(h.atMs < 5100 || (h.atMs > 8990 && h.atMs < 10100), "silenzio di %.0f ms a %.0f ms", h.ms, h.atMs);
}

static void testRecording() {
    // durante una registrazione niente buchi in più; alla fine si riallinea, con una sfumatura se non c'è silenzio
    Setup s;
    s.card.pauses = {{5, 12}};
    s.player.recFrom = 2;
    s.player.recTo = 20;
    s.player.level = 0.5f;
    s.card.waveFromS = 19;
    s.card.waveToS = 26;
    s.card.endS = 28;
    Result r = run(s);
    CHECK(r.st.interruptions == 1 && r.st.realigns == 1, "%llu riallineamenti", static_cast<unsigned long long>(r.st.realigns));
    CHECK(r.dev->activations == 4, "%d attivazioni", r.dev->activations);
    // la scheda riceve: 0,5 costante, discesa fino a zero, silenzio, salita fino a 0,5. Mai un gradino
    const auto& w = r.dev->wave;
    float step = 0;
    size_t firstQuiet = 0, quiet = 0;
    for (size_t i = 1; i < w.size(); ++i) {
        step = std::max(step, std::fabs(w[i] - w[i - 1]));
        if (w[i] == 0.0f) { if (quiet++ == 0) firstQuiet = i; }
    }
    CHECK(step < 0.006f && quiet > 100, "gradino più alto %.4f, %zu frame muti", static_cast<double>(step), quiet);
    const double at = 19 + static_cast<double>(firstQuiet) / 48000;
    CHECK(at > 22.9 && at < 23.2, "riallineata al secondo %.2f, tre secondi dopo la fine della registrazione", at);
    CHECK(std::fabs(w.front() - 0.5f) < 0.001f && std::fabs(w.back() - 0.5f) < 0.001f, "poi il livello torna quello: %.3f", static_cast<double>(w.back()));
}

static void testHeldBuffers() {
    // riallineamento rimandato (registrazione in corso) con una scheda che non si svuota: prima deve uscire l'audio in più
    for (const CardKind& k : kCards)
        for (double pause : {8.0, 24.0}) {
            Setup s;
            use(s.card, k);
            s.lateMs = 60;
            s.card.pauses = {{5, pause}};
            s.player.recFrom = 2;
            s.player.recTo = 10;
            s.card.endS = 20;
            Result r = run(s);
            CHECK(r.st.interruptions == 1 && r.st.realigns == 1, "%s, pausa %.0f: %llu riallineamenti", k.name, pause, static_cast<unsigned long long>(r.st.realigns));
            CHECK(std::fabs(r.real(14, 20) - r.shown(14, 20)) < 1.1, "%s, pausa %.0f in registrazione: vera %.1f, mostrata %.1f", k.name, pause, r.real(14, 20), r.shown(14, 20));
        }
}

// ------------------------------------------------------------------ diagnosi: prova della scheda e scatola nera

static void testMeter() {
    auto feed = [](BacklogMeter& m, std::initializer_list<int> v) { // pacchetti fino a «regolare»: quanti ne ha presi
        int n = 0;
        for (int f : v) {
            ++n;
            if (m.packet(f)) return n;
        }
        return -n;
    };
    BacklogMeter m;
    m.start(48, 1);
    CHECK(feed(m, {0, 0, 0, 48, 48}) == 5 && m.extraFrames() == 0, "vuoti all'avvio, poi normale");
    m.start(48, 1);
    CHECK(feed(m, {20, 48, 48}) == 2 && m.extraFrames() == 0, "primo pacchetto a metà");
    m.start(48, 1);
    CHECK(feed(m, {96, 96, 96, 96, 96, 48, 48, 48}) == 8 && m.extraFrames() == 5 * 48, "cinque doppi: %.0f frame in più", m.extraFrames());
    m.start(48, 1);
    CHECK(feed(m, {96, 0, 96, 0}) == 2 && m.extraFrames() == 0, "un pacchetto sì e uno no non è arretrato");
    m.start(44.1, 1);
    CHECK(feed(m, {88, 88, 88, 89, 44, 44}) == 6 && std::fabs(m.extraFrames() - 176.6) < 1.5, "44,1 kHz: %.1f frame in più", m.extraFrames());
    m.start(6, 0.125); // alta velocità: 2 ms sono 16 pacchetti
    int n = 0;
    while (!m.packet(n < 80 ? 12 : 6)) ++n;
    CHECK(n == 95 && m.extraFrames() == 480, "alta velocità: regolare al pacchetto %d, %.0f frame in più", n, m.extraFrames());
    m.start(48, 1);
    n = 1;
    while (!m.packet(96)) ++n;
    CHECK(n == 60, "dopo 60 ms si comincia comunque: %d", n);
}

static void testProbe() {
    // ogni accensione dice da sola se la scheda conserva l'audio che nessuno legge, e se la riattivazione la svuota
    struct Want { double kept, left; };
    const Want want[] = {{57, 0}, {10, 0}, {0, 0}, {0, 0}, {5, 0}, {30, 15}};
    for (size_t i = 0; i < std::size(kCards); ++i)
        for (bool hs : {false, true}) {
            Setup s;
            use(s.card, kCards[i]);
            s.card.highSpeed = hs;
            s.lateMs = 60;
            s.card.endS = 3;
            Result r = run(s);
            CHECK(r.startError.empty() && std::fabs(r.st.probeHoleMs - 56) < 1, "%s: bus fermo per %.1f ms", kCards[i].name, r.st.probeHoleMs);
            CHECK(std::fabs(r.st.keptMs - want[i].kept) < 3, "%s %s: conserva %.1f ms", hs ? "HS" : "FS", kCards[i].name, r.st.keptMs);
            CHECK(want[i].left > 0 ? r.st.leftoverMs > 5 : r.st.leftoverMs == 0, "%s %s: dopo la riattivazione %.1f ms", hs ? "HS" : "FS", kCards[i].name, r.st.leftoverMs);
            const char* text = want[i].kept > 0 ? "(lo conserva" : "(non lo conserva)";
            CHECK(r.log.find(text) != std::string::npos && r.report.find(text) != std::string::npos, "nel registro e nel rapporto: %s", r.log.c_str());
            CHECK(r.dev->activations == 4 && r.st.interruptions == 0 && r.st.realigns == 0, "%d attivazioni, %llu interruzioni", r.dev->activations,
                  static_cast<unsigned long long>(r.st.interruptions));
        }
    Setup s; // scheda che all'inizio manda solo pacchetti vuoti: non si sa, e si parte lo stesso
    s.lateMs = 60;
    s.card.lockMs = 300;
    s.card.endS = 3;
    Result r = run(s);
    CHECK(r.startError.empty() && r.st.keptMs < 0 && r.log.find("non ha mandato audio") != std::string::npos, "conserva %.1f: %s", r.st.keptMs, r.log.c_str());
    Setup q; // thread puntuale: niente prova, niente da dire
    q.card.endS = 2;
    Result p = run(q);
    CHECK(p.st.probeHoleMs == 0 && p.st.keptMs < 0 && p.report.find("Prova della scheda") == std::string::npos, "prova non fatta: %s", p.report.c_str());
}

/// Le righe della scatola nera con una certa lettera.
static std::vector<std::string> lines(const std::string& text, char kind) {
    std::vector<std::string> out;
    for (size_t at = 0; at < text.size();) {
        const size_t nl = text.find('\n', at), sp = text.find(' ', at);
        if (sp != std::string::npos && sp + 1 < nl && text[sp + 1] == kind) out.push_back(text.substr(at, nl - at));
        at = nl + 1;
    }
    return out;
}

static void testTrace() {
    Setup s; // una pausa piccola, una entro la coda, una lunga: tutto quello che serve a ripetere la serata
    s.lateMs = 60;
    s.card.pauses = {{5, 2.6}, {8, 7.2}, {12, 24}};
    s.card.endS = 15;
    Result r = run(s);
    const std::string t = r.ua->takeTrace();
    const auto k = lines(t, 'K'), probe = lines(t, 'T'), p = lines(t, 'P'), hole = lines(t, 'I'), drain = lines(t, 'S'), back = lines(t, 'R'), end = lines(t, 'F');
    CHECK(k.size() == 1 && k[0] == "0.0 K 48000 u1.000 q4 s76", "avvio: %s", k.empty() ? "manca" : k[0].c_str());
    CHECK(probe.size() == 1 && probe[0].find(" T b56") != std::string::npos, "prova: %s", probe.empty() ? "manca" : probe[0].c_str());
    CHECK(p.size() == 3, "%zu pause scritte: %s", p.size(), t.c_str());
    if (p.size() == 3) {
        double at = 0, gap = 0;
        char phase = 0;
        for (int i = 0; i < 3; ++i) {
            const int got = std::sscanf(p[static_cast<size_t>(i)].c_str(), "%lf P %lf %c", &at, &gap, &phase);
            const double want = s.card.pauses[static_cast<size_t>(i)].ms, when = s.card.pauses[static_cast<size_t>(i)].atS * 1000 + want;
            CHECK(got == 3 && gap > want && gap < want + 1.3 && std::fabs(at - when) < 40, "pausa %d: %s", i, p[static_cast<size_t>(i)].c_str());
        }
    }
    CHECK(hole.size() >= 2 && drain.size() == 3 && back.size() == 3, "%zu interruzioni, %zu svuotamenti, %zu riattivazioni: %s", hole.size(), drain.size(), back.size(), t.c_str());
    if (drain.size() == 3)
        CHECK(drain[0].find(" S a q4>4") != std::string::npos && drain[1].find(" S b q4>10") != std::string::npos && drain[2].find(" S b q10>12") != std::string::npos,
              "code: %s, %s, %s", drain[0].c_str(), drain[1].c_str(), drain[2].c_str());
    CHECK(end.size() == 1 && end[0].find(" F 0") != std::string::npos, "fine: %s", end.empty() ? "manca" : end[0].c_str());
    CHECK(r.ua->takeTrace().empty(), "letta una volta, non si ripete");
    double last = -1;
    for (size_t at = 0; at < t.size(); at = t.find('\n', at) + 1) {
        const double ms = std::atof(t.c_str() + at);
        CHECK(ms >= last, "in ordine di tempo: %.1f dopo %.1f", ms, last);
        last = ms;
    }
    Setup o = s; // a flussi non riattivati si conta l'audio arretrato: 4 ms di bus fermo, 4 ms in più (se la scheda li conserva)
    o.realign = false;
    o.card.pauses = {{5, 7}};
    Result a = run(o);
    const auto extra = lines(a.ua->takeTrace(), 'A');
    CHECK(extra.size() == 1 && std::fabs(std::atof(extra[0].c_str() + extra[0].find(" A ") + 3) - a.st.longestInterruptionMs) < 1.1, "arretrato: %s, interruzione %.1f",
          extra.empty() ? "manca" : extra[0].c_str(), a.st.longestInterruptionMs);
    o.card.keepMs = 0;
    Result b = run(o);
    const auto none = lines(b.ua->takeTrace(), 'A');
    CHECK(none.size() == 1 && std::fabs(std::atof(none[0].c_str() + none[0].find(" A ") + 3)) < 0.1, "scheda che non conserva: %s", none.empty() ? "manca" : none[0].c_str());
    Setup u; // scheda staccata: si vede
    u.card.unplugAtS = 4;
    u.card.endS = 6;
    Result q = run(u);
    const auto gone = lines(q.ua->takeTrace(), 'F');
    CHECK(gone.size() == 1 && gone[0].find(" F 1") != std::string::npos, "staccata: %s", gone.empty() ? "manca" : gone[0].c_str());
    auto full = std::make_unique<Trace>(); // nessuno legge: si tengono i primi e si contano gli altri
    TraceEvent e;
    for (int i = 0; i < 3000; ++i) full->push({i, 'P'});
    int n = 0;
    while (full->pop(e)) CHECK(e.ns == n++, "in ordine");
    CHECK(n == static_cast<int>(Trace::kSize) && full->takeLost() == 3000 - Trace::kSize, "%d tenuti", n);
}

static void testFailures() {
    for (bool hs : {false, true}) {
        Setup s; // Tascam in USB 3 (16/12): il collegamento cede, il telefono resetta la scheda e la ridà al suo driver senza dire
        s.card.highSpeed = hs; // che è stata staccata. Si riparte con la stessa scheda, senza riaprirla
        s.lateMs = 60;
        s.card.resetAtS = 5;
        s.card.endS = 15;
        Result r = run(s);
        CHECK(!r.ended && r.st.state == 2 && r.st.unplugged && r.st.packetErrors > 0, "stato %d, %llu errori: %s", r.st.state,
              static_cast<unsigned long long>(r.st.packetErrors), r.lastError.c_str());
        CHECK(!r.ua->start(options(s), &s.player).empty(), "finché non torna non parte");
        r.dev->comeBack();
        UsbAudioDevice& ua = *r.ua;
        r.dev->setShown([&ua] { return ua.stats().latencyMs; });
        const double back = r.dev->nowMs() / 1000;
        const std::string err = ua.start(options(s), &s.player);
        CHECK(err.empty(), "di nuovo: %s", err.c_str());
        CHECK(err.empty() && r.dev->waitEnd([&] { return ua.stats().state == 1; }), "fino alla fine");
        ua.stop();
        CHECK(std::fabs(r.real(back + 1, 15) - r.shown(back + 1, 15)) < 1.1 && r.real(back + 1, 15) < 8, "vera %.1f, mostrata %.1f", r.real(back + 1, 15), r.shown(back + 1, 15));
        r.dev->setShown(nullptr);
        drainLog();
    }
    {
        Setup s; // lo stallo passeggero della H4n (EPIPE) alla riattivazione: si riprova
        s.card.pauses = {{5, 12}};
        s.card.altErrno = {{3, EPIPE}};
        s.card.endS = 9;
        Result r = run(s);
        CHECK(r.ended && r.st.state == 1 && r.st.realigns == 1, "stato %d, %s", r.st.state, r.lastError.c_str());
        CHECK(std::fabs(r.real(6, 9) - r.shown(6, 9)) < 1.1, "vera %.1f, mostrata %.1f", r.real(6, 9), r.shown(6, 9));
    }
    {
        Setup s; // la scheda non accetta più il formato: il flusso si ferma col motivo, senza restare appeso
        s.card.pauses = {{5, 12}};
        for (int i = 3; i < 20; ++i) s.card.altErrno[i] = EPIPE;
        s.card.endS = 9;
        Result r = run(s);
        CHECK(!r.ended && r.st.state == 2 && r.lastError.find("EPIPE") != std::string::npos, "stato %d: %s", r.st.state, r.lastError.c_str());
    }
    {
        Setup s; // il controller non regge una coda più lunga: si riparte con quella di prima, e non si riprova ad allungarla
        s.card.pauses = {{5, 7}, {20, 7}};
        s.card.queueLimit = 5;
        s.card.endS = 30;
        Result r = run(s);
        CHECK(r.ended && r.st.state == 1 && r.st.urbCount == 4 && r.st.realigns == 2, "stato %d, coda %d, %llu riallineamenti: %s", r.st.state, r.st.urbCount,
              static_cast<unsigned long long>(r.st.realigns), r.lastError.c_str());
        CHECK(std::fabs(r.real(21, 30) - r.shown(21, 30)) < 1.1, "vera %.1f, mostrata %.1f", r.real(21, 30), r.shown(21, 30));
    }
    {
        Setup s; // il limite già noto al chiamante
        s.card.pauses = {{5, 7}};
        s.maxUrbCount = 6;
        s.card.endS = 9;
        Result r = run(s);
        CHECK(r.st.urbCount == 6, "coda %d, massimo 6", r.st.urbCount);
    }
    {
        Setup s; // scheda staccata proprio durante il riallineamento
        s.card.pauses = {{5, 12}};
        s.card.unplugAtAlt = 3;
        s.card.endS = 9;
        Result r = run(s);
        CHECK(!r.ended && r.st.state == 2 && r.st.unplugged && r.lastError.find("sparita dal bus") != std::string::npos, "stato %d: %s", r.st.state, r.lastError.c_str());
    }
    {
        Setup s; // riattivata, ma non manda più audio: dopo 1,5 s ci si arrende (l'app riavvia da capo)
        s.card.pauses = {{5, 12}};
        s.card.lockLaterMs = 1e9;
        s.card.endS = 20;
        Result r = run(s);
        CHECK(!r.ended && r.st.state == 2 && r.lastError.find("non manda più audio") != std::string::npos, "stato %d: %s", r.st.state, r.lastError.c_str());
        CHECK(r.dev->nowMs() < 7500, "dopo %.0f ms", r.dev->nowMs() - 5000);
    }
    {
        Setup s; // scheda che non sopporta la riattivazione (nemmeno all'avvio, col thread in ritardo): parte lo stesso, come una
        s.lateMs = 60; // volta, e dopo un'interruzione non si riprova a toccarla: la latenza mostrata dice quanto può essere spostata
        for (int i = 3; i <= 6; ++i) s.card.altErrno[i] = EPIPE;
        s.card.pauses = {{5, 12}};
        s.card.endS = 12;
        Result r = run(s);
        CHECK(r.startError.empty() && r.hostRuns == 2 && r.log.find("riprovo senza") != std::string::npos, "avvio: %s", r.startError.c_str());
        CHECK(r.ended && r.st.state == 1 && r.st.interruptions >= 1 && r.st.realigns == 0 && r.dev->activations == 8, "stato %d, %llu riallineamenti, %d attivazioni", r.st.state,
              static_cast<unsigned long long>(r.st.realigns), r.dev->activations);
        CHECK(r.shown(11, 12) > r.shown(1, 4.9) + 8, "si vede: %.1f -> %.1f", r.shown(1, 4.9), r.shown(11, 12));
    }
    {
        Setup s; // scheda lenta a ripartire (400 ms): all'avvio si vede, poi solo nel silenzio
        s.lateMs = 60;
        s.card.lockMs = 400;
        s.card.pauses = {{5, 12}};
        s.player.quietFrom = 9;
        s.player.quietTo = 11;
        s.card.endS = 15;
        Result r = run(s);
        CHECK(r.ended && r.st.realigns == 1 && r.st.realignMs > 350, "%llu riallineamenti, in %.0f ms", static_cast<unsigned long long>(r.st.realigns), r.st.realignMs);
        for (const auto& h : r.dev->holes) CHECK(h.atMs < 5100 || h.atMs > 8990, "silenzio di %.0f ms a %.0f ms", h.ms, h.atMs);
        CHECK(std::fabs(r.real(12, 15) - r.shown(12, 15)) < 1.1, "vera %.1f, mostrata %.1f", r.real(12, 15), r.shown(12, 15));
    }
    // arresto in qualunque momento del riallineamento: mai un blocco, mai uno stato sbagliato
    int inside = 0;
    for (int i = 0; i < 60; ++i) {
        Setup s;
        s.card.pauses = {{1.5, 12}};
        s.card.realControlUs = 300;
        s.card.endS = 1e6; // il tempo virtuale corre: non deve finire prima del riavvio
        s.stopAtMs = 1505 + i * 0.5;
        Result r = run(s);
        inside += r.st.realigns == 0 && r.dev->activations > 2 ? 1 : 0;
        CHECK(r.startError.empty() && r.st.state == 1 && r.ua->stats().state == 0 && !r.ua->running(), "arresto a %.1f ms: stato %d", s.stopAtMs, r.ua->stats().state);
        StartOptions o; // e si può ripartire
        o.firstDataTimeoutMs = o.firstFramesTimeoutMs = 10000;
        o.checkRate = false;
        const std::string e = r.ua->start(o, &s.player);
        CHECK(e.empty(), "riavvio: %s", e.c_str());
        r.ua->stop();
    }
    CHECK(inside >= 5, "solo %d arresti durante la riattivazione", inside);
}

static void testNoFalseAlarms() {
    for (int count : {4, 8}) {
        Setup s; // pause entro la coda, risvegli irregolari, callback pesante: dieci minuti senza toccare niente
        s.urbCount = count;
        s.card.randomPerMin = 60;
        s.card.randomMin = count == 4 ? 0.3 : 1;
        s.card.randomMean = 0.3;
        s.card.randomMax = count == 4 ? 1.0 : 4.5;
        s.card.jitterUs = 200;
        s.player.cbMs = 0.45;
        s.player.quietEvery = 7; // e silenzi: un riallineamento in sospeso si farebbe qui
        s.player.quietFor = 1;
        s.card.endS = 600;
        Result r = run(s);
        CHECK(r.dev->pausesDone > 400 && r.st.interruptions == 0 && r.st.realigns == 0 && r.dev->activations == 2 && r.st.urbCount == count,
              "coda %d: %llu interruzioni, %llu riallineamenti, coda finale %d", count, static_cast<unsigned long long>(r.st.interruptions),
              static_cast<unsigned long long>(r.st.realigns), r.st.urbCount);
        CHECK(r.dev->busGaps == 0, "%d volte senza URB", r.dev->busGaps);
    }
    Setup s; // telefono che non ce la fa (callback più lunga dell'audio): si riallinea di rado, non a ripetizione
    s.player.cbMs = 1.15;
    s.card.endS = 120;
    Result r = run(s);
    CHECK(r.st.interruptions >= 1 && r.st.realigns >= 2 && r.st.realigns <= 8 && r.st.urbCount == 12, "%llu interruzioni, %llu riallineamenti, coda %d",
          static_cast<unsigned long long>(r.st.interruptions), static_cast<unsigned long long>(r.st.realigns), r.st.urbCount);
    Setup o; // solo uscita: si conta, ma non c'è un'andata e ritorno da riallineare
    o.capture = false;
    o.card.pauses = {{5, 12}};
    o.card.endS = 9;
    Result q = run(o);
    CHECK(q.st.interruptions == 1 && q.st.realigns == 0 && q.st.shiftMs == 0 && q.dev->activations == 1, "solo uscita: %llu interruzioni, %llu riallineamenti",
          static_cast<unsigned long long>(q.st.interruptions), static_cast<unsigned long long>(q.st.realigns));
}

int main() {
    testClock();
    testQueueRule();
    testPolicy();
    testCleanStart();
    testLateThread();
    testInterruption();
    testRehearsal();
    testSmall();
    testRecording();
    testHeldBuffers();
    testMeter();
    testProbe();
    testTrace();
    testFailures();
    testNoFalseAlarms();
    std::printf("usb_latency_tests: %d controlli, %d falliti\n", checks, fails);
    return fails == 0 ? 0 : 1;
}

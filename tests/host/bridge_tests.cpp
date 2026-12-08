// Ponte d'ingresso (engine/InputBridge.h) con schede simulate: blocchi uguali e diversi, percorso condiviso con jitter,
// deriva dei clock, blocchi grandi, fermi del sistema, callback di dimensione variabile, più canali, silenzio digitale.
// BRIDGE_SEED=n cambia i casi casuali; BRIDGE_VERBOSE=1 stampa i dettagli di ogni scenario.
#include <algorithm>
#include <chrono>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <random>
#include <vector>

#include "engine/InputBridge.h"
#include "engine/RateConverter.h"
#include "engine/SignalCheck.h"

using engine::BridgeSetup;
using engine::InputBridge;

static int fails = 0;
static bool verbose = false;
#define CHECK(c, ...)                                                       \
    do {                                                                    \
        if (!(c)) {                                                         \
            std::printf("  FAIL %s:%d  %s  ", __FILE__, __LINE__, #c);      \
            std::printf(__VA_ARGS__);                                       \
            std::printf("\n");                                              \
            ++fails;                                                        \
        }                                                                   \
    } while (0)

struct Scenario {
    const char* name = "";
    double fs = 48000;
    double ppm = 0;            // l'ingresso va più veloce (+) o più lento (-) dell'uscita
    int inBurst = 96, outBurst = 96;
    double inJitterMs = 0.05;  // ritardo casuale (>= 0) con cui un blocco d'ingresso diventa disponibile
    double outJitterMs = 0.05; // ritardo casuale della sveglia della callback d'uscita
    double inPhaseMs = 0.3;    // sfasamento fra i blocchi d'ingresso e le callback
    double seconds = 20;
    double warm = 4;           // secondi di assestamento esclusi dai controlli «a regime»
    bool minLatency = false;
    int initialMargin = -1;
    int outVariable = 0;                   // > 0: callback di dimensione casuale in [outBurst - v, outBurst + v]
    double outStallAt = -1, outStallMs = 0; // l'uscita si ferma (il sistema non chiama la callback)
    double inStallAt = -1, inStallMs = 0;   // l'ingresso si ferma (i blocchi arrivano tutti insieme dopo)
    int inChannels = 1, channel = 0;
    bool silentInput = false;
    bool noInput = false;
    double tone = 440.0;
    int timestamps = 1;        // 1: timestamp dei due stream (come AAudio), 0: nessuno, 2: timestamp d'ingresso sbagliati (+500 ppm)
    double tsJitterUs = 20;    // rumore dei timestamp
};

struct Result {
    int underruns = 0, underrunsAfterWarm = 0, splices = 0, splicesAfterWarm = 0;
    int clicks = 0;            // salti nella forma d'onda (seconda differenza troppo grande)
    int clicksAfterWarm = 0;
    double meanDepthMs = 0;    // scorta media al momento della lettura (frame disponibili), in ms
    double maxDepthMs = 0;
    double ratioPpm = 0, expectedPpm = 0; // deriva stimata dal ponte / vera
    int finalState = 0, finalMargin = 0;
    bool exactCopy = false;    // in copia identica l'uscita è l'ingresso ritardato, campione per campione
    float zeroMs = 0, flow = 0;
    bool hadSignal = false;
    int driftSource = 0;
    float peaks[InputBridge::kMaxChannels] = {};
    double cpuNsPerFrame = 0;
};

static inline double inputSample(const Scenario& s, int64_t i, int c) {
    if (s.silentInput) return 0.0;
    if (c != s.channel) return c == 0 ? 0.0 : 0.05 * std::sin(2.0 * M_PI * 1000.0 * i / s.fs + c); // altri canali: debole
    return 0.5 * std::sin(2.0 * M_PI * s.tone * static_cast<double>(i) / s.fs);
}

static Result run(const Scenario& s, uint32_t seed) {
    std::mt19937 rng(seed);
    std::uniform_real_distribution<double> u01(0.0, 1.0);
    const double fsIn = s.fs * (1.0 + s.ppm * 1e-6);

    InputBridge br;
    BridgeSetup set;
    set.sampleRate = static_cast<int>(s.fs);
    set.inChannels = s.inChannels;
    set.channel = s.channel;
    set.inBurst = s.inBurst;
    set.outBurst = s.outBurst;
    set.maxFrames = 4096;
    set.minLatency = s.minLatency;
    set.initialMargin = s.initialMargin;
    br.prepare(set);

    Result r;
    r.expectedPpm = s.ppm;
    std::vector<float> chunk(static_cast<size_t>(s.inBurst) * s.inChannels);
    std::vector<float> out(4096);
    int64_t nextChunk = 0;       // prossimo blocco d'ingresso da consegnare
    double lastInAvail = 0.0;    // gli arrivi non tornano indietro nel tempo
    double tOut = 0.0;           // tempo nominale della prossima callback
    double lastCb = 0.0;
    int64_t outIndex = 0;
    float y1 = 0.0f, y2 = 0.0f;
    double depthSum = 0.0;
    int64_t depthN = 0;
    bool warmed = false;
    int underrunsAtWarm = 0, splicesAtWarm = 0;
    // controllo della copia identica nell'ultimo secondo
    bool exact = true;
    int64_t exactChecked = 0;
    double cpuNs = 0.0;
    int64_t cpuFrames = 0;
    engine::RateTracker inRate, outRate; // come nel motore: timestamp dei due stream ogni 16 callback
    std::vector<float> sent;             // canale della chitarra, come consegnato al ponte
    sent.reserve(static_cast<size_t>(s.seconds * fsIn) + 4096);
    std::normal_distribution<double> tsNoise(0.0, s.tsJitterUs * 1e-6);
    int64_t callbacks = 0;

    while (tOut < s.seconds) {
        int n = s.outBurst;
        if (s.outVariable > 0) n = std::max(16, s.outBurst - s.outVariable + static_cast<int>(u01(rng) * (2 * s.outVariable + 1)));
        double tcb = tOut + u01(rng) * s.outJitterMs * 1e-3;
        if (s.outStallAt >= 0 && tcb >= s.outStallAt && tcb < s.outStallAt + s.outStallMs * 1e-3) tcb = s.outStallAt + s.outStallMs * 1e-3;
        tcb = std::max(tcb, lastCb);
        lastCb = tcb;

        // ingresso arrivato fino a questo istante
        if (!s.noInput) {
            for (;;) {
                const double nominal = static_cast<double>(nextChunk + 1) * s.inBurst / fsIn + s.inPhaseMs * 1e-3;
                double avail = nominal + u01(rng) * s.inJitterMs * 1e-3;
                if (s.inStallAt >= 0 && nominal >= s.inStallAt && nominal < s.inStallAt + s.inStallMs * 1e-3)
                    avail = s.inStallAt + s.inStallMs * 1e-3;
                avail = std::max(avail, lastInAvail);
                if (avail > tcb) break;
                lastInAvail = avail;
                const int64_t base = nextChunk * s.inBurst;
                for (int i = 0; i < s.inBurst; ++i)
                    for (int c = 0; c < s.inChannels; ++c) {
                        const float v = static_cast<float>(inputSample(s, base + i, c));
                        chunk[static_cast<size_t>(i) * s.inChannels + c] = v;
                        if (c == s.channel) sent.push_back(v); // campioni esatti consegnati (con -ffast-math il seno ricalcolato può differire)
                    }
                br.push(chunk.data(), s.inBurst);
                ++nextChunk;
            }
        }
        if (!warmed && tcb >= s.warm) {
            warmed = true;
            underrunsAtWarm = br.underruns();
            splicesAtWarm = br.splices();
        }
        if (s.timestamps > 0 && (++callbacks & 15) == 0) {
            // timestamp: posizione del convertitore all'istante t (ingresso: frame catturati; uscita: frame presentati)
            const double t = tcb;
            const double inFs = s.timestamps == 2 ? fsIn * 1.0005 : fsIn;
            const int64_t pin = static_cast<int64_t>(std::max(0.0, (t - s.inPhaseMs * 1e-3)) * inFs);
            const int64_t pout = static_cast<int64_t>(t * s.fs);
            inRate.add(pin, static_cast<int64_t>((t + tsNoise(rng)) * 1e9), s.fs);
            outRate.add(pout, static_cast<int64_t>((t + tsNoise(rng)) * 1e9), s.fs);
            const double ri = inRate.rate(4.0), ro = outRate.rate(4.0); // come nel motore
            br.setDriftHint(ri > 0 && ro > 0 ? ri / ro - 1.0 : 0.0, ri > 0 && ro > 0);
        }
        const int64_t depth = br.written() - br.readPosition();
        if (warmed) { depthSum += static_cast<double>(depth); ++depthN; r.maxDepthMs = std::max(r.maxDepthMs, 1000.0 * depth / s.fs); }
        const int64_t readBefore = br.readPosition();
        const bool lockedBefore = br.state() == InputBridge::kLocked && br.fraction() == 0.0;
        const auto c0 = std::chrono::steady_clock::now();
        br.pull(out.data(), n);
        cpuNs += std::chrono::duration<double, std::nano>(std::chrono::steady_clock::now() - c0).count();
        cpuFrames += n;

        for (int i = 0; i < n; ++i) {
            const float y = out[i];
            const float d2 = y - 2.0f * y1 + y2;
            // un seno a 440 Hz e ampiezza 0,5 ha |d2| < 0,002: oltre 0,012 è uno scatto
            if (outIndex >= 2 && std::fabs(d2) > 0.012f) {
                ++r.clicks;
                if (warmed) ++r.clicksAfterWarm;
            }
            y2 = y1;
            y1 = y;
            ++outIndex;
        }
        // copia identica: se la callback è partita agganciata e non c'è stato altro, l'uscita è l'ingresso
        if (tcb > s.seconds - 1.0 && lockedBefore && br.state() == InputBridge::kLocked && br.readPosition() == readBefore + n) {
            for (int i = 0; i < n; ++i) {
                const int64_t k = readBefore + i;
                if (k < 0 || k >= static_cast<int64_t>(sent.size()) || out[i] != sent[static_cast<size_t>(k)]) exact = false;
            }
            exactChecked += n;
        }
        tOut += static_cast<double>(n) / s.fs;
    }
    r.underruns = br.underruns();
    r.underrunsAfterWarm = br.underruns() - underrunsAtWarm;
    r.splices = br.splices();
    r.splicesAfterWarm = br.splices() - splicesAtWarm;
    r.meanDepthMs = depthN > 0 ? 1000.0 * depthSum / depthN / s.fs : 0.0;
    r.ratioPpm = br.driftPpm();
    r.finalState = br.state();
    r.finalMargin = br.margin();
    r.exactCopy = exact && exactChecked > static_cast<int64_t>(s.fs * 0.5);
    r.zeroMs = br.zeroMs();
    r.flow = br.inputFlowPercent();
    r.hadSignal = br.hadSignal();
    r.driftSource = br.driftSource();
    for (int c = 0; c < InputBridge::kMaxChannels; ++c) r.peaks[c] = br.takePeak(c);
    r.cpuNsPerFrame = cpuFrames > 0 ? cpuNs / cpuFrames : 0.0;
    if (verbose)
        std::printf("    [%s] buchi %d (a regime %d), tagli %d (a regime %d), scatti %d (a regime %d), scorta media %.2f ms (max %.2f), "
                    "deriva %.0f ppm (attesa %.0f, fonte %d), stato %d, margine %d, copia identica %d, %.1f ns/frame\n",
                    s.name, r.underruns, r.underrunsAfterWarm, r.splices, r.splicesAfterWarm, r.clicks, r.clicksAfterWarm, r.meanDepthMs,
                    r.maxDepthMs, r.ratioPpm, r.expectedPpm, r.driftSource, r.finalState, r.finalMargin, r.exactCopy ? 1 : 0, r.cpuNsPerFrame);
    return r;
}

/// Profondità media della coda d'ingresso del vecchio motore (cuscinetto in frame, vedi 702e7cc): per confronto.
static double oldDepthMs(const Scenario& s) {
    const int cushion = s.inBurst == s.outBurst ? s.outBurst : s.inBurst + s.outBurst;
    return 1000.0 * (cushion + s.outBurst) / s.fs;
}

static void kernelTests() {
    engine::DriftKernel k;
    k.design();
    // frazione 0: impulso (copia identica)
    std::vector<float> x(64);
    for (int i = 0; i < 64; ++i) x[i] = static_cast<float>(std::sin(0.37 * i) + 0.1 * i);
    bool exact = true;
    for (int i = 10; i < 50; ++i) if (k.interp(&x[i], 0.0) != x[i]) exact = false;
    CHECK(exact, "con frazione 0 l'interpolatore deve restituire il campione");
    // risposta in frequenza: ampiezza di un seno interpolato a frazioni diverse (48 kHz)
    double worst = 0.0, worstF = 0.0;
    for (double f : {100.0, 1000.0, 5000.0, 10000.0, 14000.0, 16000.0}) {
        for (double frac : {0.125, 0.25, 0.5, 0.75}) {
            const int N = 4096;
            std::vector<float> s(N);
            for (int i = 0; i < N; ++i) s[i] = static_cast<float>(std::sin(2.0 * M_PI * f * i / 48000.0));
            double num = 0.0, den = 0.0;
            for (int i = 32; i < N - 32; ++i) {
                const double y = k.interp(&s[i], frac);
                const double want = std::sin(2.0 * M_PI * f * (i + frac) / 48000.0);
                num += (y - want) * (y - want);
                den += want * want;
            }
            const double errDb = 20.0 * std::log10(std::sqrt(num / den) + 1e-12);
            if (errDb > worst || worstF == 0.0) { worst = errDb; worstF = f; }
            // errore (ampiezza + fase) almeno 40 dB sotto il segnale fino a 10 kHz, 30 dB fino a 16 kHz
            const double limit = f <= 10000.0 ? -40.0 : -30.0;
            CHECK(errDb < limit, "interpolatore: errore %.1f dB a %.0f Hz, frazione %.3f", errDb, f, frac);
        }
    }
    if (verbose) std::printf("    interpolatore: errore peggiore %.1f dB (a %.0f Hz)\n", worst, worstF);
}

// Conversione di frequenza del motore (scheda a 48 kHz, motore a 44,1 e ritorno): un'onda sinusoidale dentro, la stessa
// onda fuori alla frequenza nuova. Errore misurato contro l'onda ideale, con il ritardo noto del convertitore.
static double toneErrorDb(int inRate, int outRate, double hz, double amp, int chunkSeed, double* gainDb = nullptr) {
    engine::RateConverter rc;
    if (!rc.prepare(inRate, outRate, 1, 4096)) return 999.0;
    std::mt19937 g(static_cast<uint32_t>(chunkSeed));
    std::uniform_int_distribution<int> chunk(1, 300);
    const int nIn = inRate * 2;
    std::vector<float> in(static_cast<size_t>(nIn)), out(static_cast<size_t>(outRate) * 3);
    for (int i = 0; i < nIn; ++i) in[static_cast<size_t>(i)] = static_cast<float>(amp * std::sin(2.0 * M_PI * hz * i / inRate));
    int used = 0, made = 0;
    while (used < nIn) {
        const int n = std::min(chunkSeed ? chunk(g) : 256, nIn - used);
        const float* src[1] = {in.data() + used};
        float* dst[1] = {out.data() + made};
        made += rc.process(src, n, dst, static_cast<int>(out.size()) - made);
        used += n;
    }
    // l'uscita k corrisponde all'istante k / outRate (primo campione d'uscita centrato sul primo d'ingresso)
    double err = 0.0, ref = 0.0, num = 0.0, den = 0.0;
    const int from = outRate / 10, to = made - outRate / 10;
    for (int k = from; k < to; ++k) {
        const double ideal = amp * std::sin(2.0 * M_PI * hz * k / outRate);
        err += (out[static_cast<size_t>(k)] - ideal) * (out[static_cast<size_t>(k)] - ideal);
        ref += ideal * ideal;
        num += out[static_cast<size_t>(k)] * ideal;
        den += ideal * ideal;
    }
    if (gainDb) *gainDb = 20.0 * std::log10(num / den);
    return 10.0 * std::log10(err / ref + 1e-30);
}

static void rateConverterTests() {
    using engine::RateConverter;
    // 1. frequenze uguali: spento (il motore non tocca i campioni)
    {
        RateConverter rc;
        CHECK(rc.prepare(48000, 48000, 2, 4096) && !rc.active() && rc.inputNeeded(96) == 96, "48 -> 48: deve restare spento");
        CHECK(!RateConverter::supported(96000, 44100) && RateConverter::supported(44100, 48000) && RateConverter::supported(48000, 96000),
              "rapporti gestiti");
    }
    // 2. nota esatta e livello: 440 Hz e 5 kHz nei due versi, a blocchi casuali; errore contro l'onda ideale
    for (auto [a, b] : {std::pair<int, int>{48000, 44100}, std::pair<int, int>{44100, 48000}}) {
        for (double hz : {440.0, 5000.0, 15000.0}) {
            double gain = 0.0;
            const double e = toneErrorDb(a, b, hz, 0.5, 7, &gain);
            const double limit = hz < 10000.0 ? -70.0 : -40.0;
            CHECK(e < limit && std::fabs(gain) < (hz < 10000.0 ? 0.01 : 0.2),
                  "%d -> %d Hz, nota %.0f Hz: errore %.1f dB (limite %.0f), guadagno %+.3f dB", a, b, hz, e, limit, gain);
            if (verbose) std::printf("  %d -> %d, %.0f Hz: errore %.1f dB, guadagno %+.4f dB\n", a, b, hz, e, gain);
        }
    }
    // 3. scendendo di frequenza l'aliasing è attenuato: 23 kHz a 48 kHz finirebbe a 21,1 kHz in un motore a 44,1.
    //    Da 48 a 44,1 kHz tutto ciò che ripiega cade sopra i 20 kHz (non udibile): basta un'attenuazione moderata.
    {
        RateConverter rc;
        rc.prepare(48000, 44100, 1, 4096);
        std::vector<float> in(48000), out(48000);
        for (int i = 0; i < 48000; ++i) in[static_cast<size_t>(i)] = static_cast<float>(0.5 * std::sin(2.0 * M_PI * 23000.0 * i / 48000.0));
        const float* src[1] = {in.data()};
        float* dst[1] = {out.data()};
        const int made = rc.process(src, 48000, dst, 48000);
        double e = 0.0;
        for (int k = 4410; k < made - 4410; ++k) e += out[static_cast<size_t>(k)] * out[static_cast<size_t>(k)];
        const double db = 10.0 * std::log10(e / (made - 8820) / 0.125 + 1e-30);
        CHECK(db < -25.0, "48 -> 44,1 kHz: un tono a 23 kHz ripiega a %.1f dB (atteso < -25)", db);
    }
    // 4. a blocchi qualsiasi il risultato è identico a quello in un colpo solo (stato fra le chiamate corretto)
    {
        const double e1 = toneErrorDb(48000, 44100, 1234.5, 0.5, 0), e2 = toneErrorDb(48000, 44100, 1234.5, 0.5, 99);
        CHECK(std::fabs(e1 - e2) < 1e-6, "blocchi diversi, risultato diverso: %.3f / %.3f dB", e1, e2);
    }
    // 5. inputNeeded è esatto: dando proprio quei frame si ottengono proprio n uscite (come nella callback d'uscita)
    {
        RateConverter rc;
        rc.prepare(44100, 48000, 2, 4096);
        std::mt19937 g(3);
        std::uniform_int_distribution<int> nOut(1, 400);
        std::vector<float> l(4096, 0.25f), r(4096, -0.25f), ol(4096), orr(4096);
        bool exact = true;
        int64_t totalIn = 0, totalOut = 0;
        for (int it = 0; it < 5000 && exact; ++it) {
            const int n = nOut(g);
            const int need = rc.inputNeeded(n);
            const float* src[2] = {l.data(), r.data()};
            float* dst[2] = {ol.data(), orr.data()};
            const int made = rc.process(src, need, dst, n);
            exact = made == n; // esattamente n uscite (il minimo lo controlla il blocco sotto)
            totalIn += need;
            totalOut += made;
        }
        const double ratio = static_cast<double>(totalIn) / static_cast<double>(totalOut);
        CHECK(exact && std::fabs(ratio - 44100.0 / 48000.0) < 1e-4, "inputNeeded non esatto (rapporto %.6f)", ratio);
        // minimo: con un frame in meno di quanti ne chiede inputNeeded le uscite sono meno di n
        RateConverter a, b;
        a.prepare(48000, 44100, 1, 4096);
        bool minimal = true;
        std::vector<float> x(4096, 0.1f), y(4096);
        for (int it = 0; it < 2000 && minimal; ++it) {
            const int n = nOut(g);
            const int need = a.inputNeeded(n);
            b = a; // stessa storia
            const float* src[1] = {x.data()};
            float* dst[1] = {y.data()};
            if (need > 0) minimal = b.process(src, need - 1, dst, n) < n;
            a.process(src, need, dst, n);
        }
        CHECK(minimal, "inputNeeded chiede più frame del necessario");
        CHECK(std::fabs(ol[0] - 0.25f) < 1e-4f && std::fabs(orr[0] + 0.25f) < 1e-4f, "livello continuo %.5f / %.5f", ol[0], orr[0]);
    }
}

// Controllo del segnale (diagnosi del gracchiare): niente salti su segnali puliti, ogni scatto contato una volta
static void signalCheckTests() {
    std::printf("\n[Controllo del segnale]\n");
    using engine::SignalCheck;
    const double fs = 44100.0;
    const int n = static_cast<int>(fs * 4);
    auto sine = [&](double f, float a) {
        std::vector<float> x(static_cast<size_t>(n));
        for (int i = 0; i < n; ++i) x[i] = a * static_cast<float>(std::sin(2.0 * M_PI * f * i / fs));
        return x;
    };
    {
        // sinusoidi pulite, gravi e acute, forti e deboli: nessun salto
        int worst = 0;
        for (double f : {82.0, 440.0, 2500.0, 9000.0})
            for (float a : {0.9f, 0.05f}) {
                SignalCheck c; c.reset(fs);
                auto x = sine(f, a);
                c.observe(x.data(), n);
                worst = std::max(worst, static_cast<int>(c.jumps));
            }
        CHECK(worst == 0, "sinusoidi pulite: %d salti (attesi 0)", worst);
    }
    {
        // corda pizzicata (attacco netto, armoniche, decadimento) più rumore di fondo: pochi salti, solo agli attacchi
        std::vector<float> x(static_cast<size_t>(n), 0.0f);
        std::mt19937 g(4); std::normal_distribution<float> nd(0.0f, 1.0f);
        const double notes[] = {82.41, 110.0, 146.83, 196.0, 246.94, 329.63, 98.0, 130.81};
        for (int k = 0, t0 = 0; t0 < n; ++k, t0 += static_cast<int>(fs / 2)) {
            for (int i = t0; i < n; ++i) {
                const double t = (i - t0) / fs;
                double s = 0.0;
                for (int h = 1; h <= 12; ++h) s += std::sin(2.0 * M_PI * notes[k % 8] * h * t) / h;
                x[static_cast<size_t>(i)] += static_cast<float>(0.2 * std::exp(-3.0 * t) * s);
            }
        }
        for (auto& v : x) v += 3e-4f * nd(g);
        SignalCheck c; c.reset(fs);
        c.observe(x.data(), n);
        CHECK(c.jumps <= 16, "chitarra pulita: %lld salti in 4 s con 8 pennate (al più uno o due per attacco)", static_cast<long long>(c.jumps));
    }
    {
        // scatti veri: un campione spostato ogni 100 ms (anche piccolo, -40 dBFS) si conta, una volta sola
        // (dopo i primi 250 ms, che non contano: l'avvio del ponte)
        auto x = sine(440.0, 0.3f);
        int glitches = 0;
        for (int i = static_cast<int>(0.3 * fs); i < n; i += 4410) { x[static_cast<size_t>(i)] += 0.01f; ++glitches; }
        SignalCheck c; c.reset(fs);
        c.observe(x.data(), n);
        CHECK(c.jumps == glitches, "scatti: %lld contati su %d", static_cast<long long>(c.jumps), glitches);
        // blocchi ripetuti o saltati (campioni fuori posto): ogni discontinuità si vede
        auto y = sine(440.0, 0.3f);
        int jumpsMade = 0;
        for (int i = 3000; i + 89 < n; i += 8820) { std::copy(y.begin() + i + 89, y.begin() + std::min(n, i + 178), y.begin() + i); ++jumpsMade; }
        SignalCheck d; d.reset(fs);
        d.observe(y.data(), n);
        CHECK(d.jumps >= jumpsMade, "blocchi saltati: %lld contati su %d", static_cast<long long>(d.jumps), jumpsMade);
    }
    {
        // valori non validi: tolti (diventano 0) e contati; il picco e i campioni oltre 0 dBFS si vedono
        std::vector<float> x = {0.1f, std::nanf(""), 0.2f, INFINITY, -1.5f, 0.0f};
        SignalCheck c; c.reset(fs);
        c.process(x.data(), static_cast<int>(x.size()));
        CHECK(c.nonFinite == 2 && x[1] == 0.0f && x[3] == 0.0f, "non validi: %lld (attesi 2, tolti)", static_cast<long long>(c.nonFinite));
        CHECK(c.over == 1 && std::fabs(c.peak - 1.5f) < 1e-6f, "oltre 0 dBFS %lld, picco %.2f", static_cast<long long>(c.over), c.peak);
        // letti a passo 2 (dati interleaved)
        std::vector<float> st(2 * 1000);
        for (int i = 0; i < 1000; ++i) { st[2 * i] = 0.3f * std::sin(0.05f * i); st[2 * i + 1] = (i % 2) ? 1.0f : -1.0f; }
        SignalCheck e; e.reset(fs);
        e.observe(st.data(), 1000, 2);
        CHECK(e.jumps == 0 && e.frames == 1000, "interleaved: %lld salti su %lld frame (l'altro canale non conta)",
              static_cast<long long>(e.jumps), static_cast<long long>(e.frames));
    }
}

int main() {
    const char* v = std::getenv("BRIDGE_VERBOSE");
    verbose = v && v[0] == '1';
    const char* seedEnv = std::getenv("BRIDGE_SEED");
    const uint32_t seed = seedEnv ? static_cast<uint32_t>(std::strtoul(seedEnv, nullptr, 10)) : 12345u;
    std::printf("bridge_tests (seme %u)\n", seed);

    kernelTests();
    rateConverterTests();
    signalCheckTests();

    // 1. MMAP a 48 kHz, stesso clock, blocchi uguali (S24 + H4n): nessun buco, copia identica, latenza come prima
    //    (+0,17 ms: i campioni tenuti per l'interpolatore, così la deriva si compensa senza salti)
    {
        Scenario s; s.name = "MMAP 48k 96/96";
        const Result r = run(s, seed);
        CHECK(r.underruns == 0, "%s: %d buchi", s.name, r.underruns);
        CHECK(r.clicks == 0, "%s: %d scatti", s.name, r.clicks);
        CHECK(r.finalState == InputBridge::kLocked, "%s: stato finale %d (atteso: copia identica)", s.name, r.finalState);
        CHECK(r.exactCopy, "%s: l'uscita non è la copia identica dell'ingresso", s.name);
        CHECK(r.meanDepthMs <= oldDepthMs(s) + 0.2, "%s: scorta %.2f ms (prima %.2f)", s.name, r.meanDepthMs, oldDepthMs(s));
    }
    // 1b. stessa scheda in «Latenza minima»: scorta più bassa di prima, al massimo un buco per trovare il margine
    {
        Scenario s; s.name = "MMAP 48k 96/96 latenza minima"; s.minLatency = true;
        const Result r = run(s, seed);
        CHECK(r.underrunsAfterWarm == 0, "%s: %d buchi a regime", s.name, r.underrunsAfterWarm);
        CHECK(r.underruns <= 2, "%s: %d buchi", s.name, r.underruns);
        CHECK(r.meanDepthMs < oldDepthMs(s) - 0.5, "%s: scorta %.2f ms (prima %.2f)", s.name, r.meanDepthMs, oldDepthMs(s));
    }
    // 2. 44,1 kHz con blocchi diversi (H4n e Pocket Master: ingresso 96, uscita 89): nessun buco a regime
    for (bool minLat : {false, true}) {
        Scenario s; s.name = minLat ? "44,1k 96/89 latenza minima" : "44,1k 96/89"; s.fs = 44100; s.inBurst = 96; s.outBurst = 89;
        s.inJitterMs = 0.2; s.outJitterMs = 0.2; s.minLatency = minLat;
        const Result r = run(s, seed);
        CHECK(r.underrunsAfterWarm == 0, "%s: %d buchi a regime", s.name, r.underrunsAfterWarm);
        CHECK(r.underruns <= (minLat ? 4 : 0), "%s: %d buchi", s.name, r.underruns);
        CHECK(r.clicksAfterWarm == 0, "%s: %d scatti a regime", s.name, r.clicksAfterWarm);
        if (!minLat) CHECK(r.meanDepthMs <= oldDepthMs(s), "%s: scorta %.2f ms (prima %.2f)", s.name, r.meanDepthMs, oldDepthMs(s));
    }
    // 3. percorso condiviso (Xiaomi + EVO8: ingresso 96, uscita 192) con jitter di 1 ms
    for (bool minLat : {false, true}) {
        Scenario s; s.name = minLat ? "condiviso 96/192 jitter 1 ms, latenza minima" : "condiviso 96/192 jitter 1 ms";
        s.inBurst = 96; s.outBurst = 192; s.inJitterMs = 1.0; s.outJitterMs = 1.0; s.minLatency = minLat; s.seconds = 30;
        const Result r = run(s, seed);
        CHECK(r.underrunsAfterWarm == 0, "%s: %d buchi a regime", s.name, r.underrunsAfterWarm);
        CHECK(r.underruns <= (minLat ? 6 : 1), "%s: %d buchi", s.name, r.underruns);
        CHECK(r.clicksAfterWarm == 0, "%s: %d scatti a regime", s.name, r.clicksAfterWarm);
    }
    // 4. deriva dei clock (ingresso e uscita su dispositivi diversi, schede con clock separati): compensata senza buchi né
    //    tagli. Con i timestamp la stima è precisa in pochi secondi; senza, si conta sui frame (dopo 20 s).
    for (int ts : {1, 0}) {
        for (double ppm : {50.0, 300.0, -300.0, 1000.0, -1000.0}) {
            Scenario s; s.name = ts ? "deriva (timestamp)" : "deriva (conteggio)"; s.ppm = ppm; s.timestamps = ts;
            s.seconds = ts ? 40 : 70; s.warm = ts ? 10 : 30;
            const Result r = run(s, seed);
            CHECK(r.underrunsAfterWarm == 0, "%s %.0f ppm: %d buchi a regime", s.name, ppm, r.underrunsAfterWarm);
            CHECK(r.underruns == 0 || (ts == 0 && r.underruns <= 2), "%s %.0f ppm: %d buchi", s.name, ppm, r.underruns);
            CHECK(r.splicesAfterWarm == 0, "%s %.0f ppm: %d tagli a regime", s.name, ppm, r.splicesAfterWarm);
            CHECK(r.clicksAfterWarm == 0, "%s %.0f ppm: %d scatti a regime", s.name, ppm, r.clicksAfterWarm);
            CHECK(std::fabs(r.ratioPpm - ppm) < (ts ? 10.0 : 60.0), "%s %.0f ppm: stimata %.0f ppm", s.name, ppm, r.ratioPpm);
            CHECK(r.driftSource == (ts ? InputBridge::kDriftTimestamps : InputBridge::kDriftCount), "%s: fonte %d", s.name, r.driftSource);
            CHECK(r.meanDepthMs < oldDepthMs(s) + 1.0, "%s %.0f ppm: scorta %.2f ms", s.name, ppm, r.meanDepthMs);
        }
    }
    // 4b. timestamp sbagliati (velocità d'ingresso +500 ppm): il conteggio dei frame li smentisce e si usa quello
    {
        Scenario s; s.name = "timestamp sbagliati"; s.ppm = 100; s.timestamps = 2; s.seconds = 70; s.warm = 30;
        const Result r = run(s, seed);
        CHECK(r.underruns == 0, "%s: %d buchi", s.name, r.underruns);
        CHECK(r.driftSource == InputBridge::kDriftCount, "%s: fonte %d (atteso il conteggio)", s.name, r.driftSource);
        CHECK(std::fabs(r.ratioPpm - 100.0) < 60.0, "%s: stimata %.0f ppm", s.name, r.ratioPpm);
    }
    // 5. ingresso a blocchi grandi (percorso classico: 480 frame = 10 ms) e uscita a 96
    {
        Scenario s; s.name = "ingresso a blocchi da 10 ms"; s.inBurst = 480; s.outBurst = 96; s.inJitterMs = 1.0;
        const Result r = run(s, seed);
        CHECK(r.underrunsAfterWarm == 0, "%s: %d buchi a regime", s.name, r.underrunsAfterWarm);
        CHECK(r.underruns <= 1, "%s: %d buchi", s.name, r.underruns);
        CHECK(r.clicksAfterWarm == 0, "%s: %d scatti a regime", s.name, r.clicksAfterWarm);
    }
    // 6. l'uscita si ferma 40 ms (sistema occupato): l'ingresso si accumula, poi si torna alla scorta giusta senza scatti
    {
        Scenario s; s.name = "uscita ferma 40 ms"; s.outStallAt = 8.0; s.outStallMs = 40;
        const Result r = run(s, seed);
        CHECK(r.underruns == 0, "%s: %d buchi", s.name, r.underruns);
        CHECK(r.clicks == 0, "%s: %d scatti", s.name, r.clicks);
        CHECK(r.splices <= 1, "%s: %d tagli", s.name, r.splices);
        CHECK(r.meanDepthMs < oldDepthMs(s) + 1.5, "%s: scorta %.2f ms", s.name, r.meanDepthMs);
    }
    // 7. l'ingresso si ferma 20 ms: un buco (con dissolvenza), poi si riparte e non ce ne sono altri
    {
        Scenario s; s.name = "ingresso fermo 20 ms"; s.inStallAt = 8.0; s.inStallMs = 20; s.warm = 10;
        const Result r = run(s, seed);
        CHECK(r.underruns >= 1 && r.underruns <= 2, "%s: %d buchi", s.name, r.underruns);
        CHECK(r.underrunsAfterWarm == 0, "%s: %d buchi dopo la ripartenza", s.name, r.underrunsAfterWarm);
        CHECK(r.clicksAfterWarm == 0, "%s: %d scatti dopo la ripartenza", s.name, r.clicksAfterWarm);
    }
    // 8. callback di dimensione variabile (percorso classico)
    {
        Scenario s; s.name = "callback variabili"; s.outBurst = 128; s.outVariable = 64; s.inBurst = 96; s.inJitterMs = 0.5;
        const Result r = run(s, seed);
        CHECK(r.underrunsAfterWarm == 0, "%s: %d buchi a regime", s.name, r.underrunsAfterWarm);
        CHECK(r.clicksAfterWarm == 0, "%s: %d scatti a regime", s.name, r.clicksAfterWarm);
    }
    // 9. scheda a 4 canali, chitarra su IN3: si legge il canale giusto, livelli di tutti i canali
    {
        Scenario s; s.name = "4 canali, IN3"; s.inChannels = 4; s.channel = 2; s.seconds = 6; s.warm = 2;
        const Result r = run(s, seed);
        CHECK(r.underruns == 0, "%s: %d buchi", s.name, r.underruns);
        CHECK(r.exactCopy, "%s: l'uscita non è il canale 3", s.name);
        CHECK(r.peaks[2] > 0.49f && r.peaks[2] < 0.51f, "%s: picco IN3 %.3f", s.name, r.peaks[2]);
        CHECK(r.peaks[0] == 0.0f && r.peaks[1] > 0.04f && r.peaks[3] > 0.04f, "%s: picchi %.3f %.3f %.3f", s.name, r.peaks[0], r.peaks[1], r.peaks[3]);
        CHECK(r.hadSignal && r.zeroMs < 1.0f, "%s: segnale %d, zero %.1f ms", s.name, r.hadSignal, r.zeroMs);
    }
    // 10. silenzio digitale (sistema che silenzia l'app, scheda muta): lo si vede subito
    {
        Scenario s; s.name = "silenzio digitale"; s.silentInput = true; s.seconds = 5; s.warm = 1;
        const Result r = run(s, seed);
        CHECK(!r.hadSignal, "%s: segnale visto", s.name);
        CHECK(r.zeroMs > 4500.0f, "%s: zero per %.0f ms", s.name, r.zeroMs);
        CHECK(r.flow > 95.0f && r.flow < 105.0f, "%s: flusso %.0f %%", s.name, r.flow);
    }
    // 11. ingresso che non arriva per niente: uscita muta, flusso 0 %
    {
        Scenario s; s.name = "nessun ingresso"; s.noInput = true; s.seconds = 3; s.warm = 1;
        const Result r = run(s, seed);
        CHECK(r.clicks == 0, "%s: %d scatti", s.name, r.clicks);
        CHECK(r.flow < 1.0f, "%s: flusso %.0f %%", s.name, r.flow);
    }
    // 12. margine appreso nelle sessioni precedenti: si parte da lì
    {
        Scenario s; s.name = "margine appreso"; s.initialMargin = 150; s.seconds = 6; s.warm = 2;
        const Result r = run(s, seed);
        CHECK(r.finalMargin == 150, "%s: margine %d", s.name, r.finalMargin);
        CHECK(r.underruns == 0, "%s: %d buchi", s.name, r.underruns);
    }
    // 13. più semi casuali sui casi difficili (44,1 kHz e condiviso), per non fidarsi di un caso fortunato
    {
        int worst44 = 0, worstShared = 0;
        for (uint32_t k = 1; k <= 8; ++k) {
            Scenario a; a.name = "44,1k"; a.fs = 44100; a.inBurst = 96; a.outBurst = 89; a.inJitterMs = 0.3; a.outJitterMs = 0.3; a.seconds = 15;
            Scenario b; b.name = "condiviso"; b.inBurst = 96; b.outBurst = 192; b.inJitterMs = 1.0; b.outJitterMs = 1.0; b.seconds = 15;
            a.inPhaseMs = 0.1 * k; b.inPhaseMs = 0.37 * k;
            worst44 = std::max(worst44, run(a, seed + k).underrunsAfterWarm);
            worstShared = std::max(worstShared, run(b, seed + 100 + k).underrunsAfterWarm);
        }
        CHECK(worst44 == 0, "44,1 kHz su 8 semi: fino a %d buchi a regime", worst44);
        CHECK(worstShared == 0, "condiviso su 8 semi: fino a %d buchi a regime", worstShared);
    }
    // costo: il ponte deve restare trascurabile rispetto ai modelli (meno di 30 ns per campione anche in correzione)
    {
        Scenario s; s.name = "costo"; s.ppm = 500; s.seconds = 10; s.warm = 5;
        const Result r = run(s, seed);
        std::printf("  costo del ponte in correzione: %.1f ns per campione\n", r.cpuNsPerFrame);
        CHECK(r.cpuNsPerFrame < 500.0, "costo %.1f ns per campione", r.cpuNsPerFrame); // largo: anche con i sanitizer
    }

    if (fails) { std::printf("bridge_tests: %d ERRORI\n", fails); return 1; }
    std::printf("bridge_tests: tutto ok\n");
    return 0;
}

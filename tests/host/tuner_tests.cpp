// tuner_tests.cpp — precisione dell'accordatore cromatico su corde sintetiche (parziali inarmoniche, decadimento,
// rumore). Il riferimento "vero" di una corda è la frequenza della sua fondamentale (1ª parziale), come per un
// accordatore cromatico o stroboscopico.
#include <algorithm>
#include <atomic>
#include <chrono>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <new>
#include <random>
#include <thread>
#include <vector>

#include "tuner/Tuner.h"

static std::atomic<bool> gTrackAlloc{false};
static std::atomic<long> gAllocs{0};
void* operator new(size_t n) {
    if (gTrackAlloc.load(std::memory_order_relaxed)) gAllocs.fetch_add(1);
    if (void* p = std::malloc(n ? n : 1)) return p;
    throw std::bad_alloc();
}
void operator delete(void* p) noexcept { std::free(p); }
void operator delete(void* p, size_t) noexcept { std::free(p); }
void* operator new[](size_t n) { return operator new(n); }
void operator delete[](void* p) noexcept { std::free(p); }
void operator delete[](void* p, size_t) noexcept { std::free(p); }

using namespace tuner;

#if defined(__SANITIZE_ADDRESS__) || defined(__SANITIZE_THREAD__)
static constexpr bool kSanitized = true;
#elif defined(__has_feature)
#if __has_feature(address_sanitizer) || __has_feature(thread_sanitizer)
static constexpr bool kSanitized = true;
#else
static constexpr bool kSanitized = false;
#endif
#else
static constexpr bool kSanitized = false;
#endif

static int gFail = 0;
#define CHECK(cond, ...) do { if (cond) { std::printf("  ok   "); } else { std::printf("  FAIL "); ++gFail; } \
    std::printf(__VA_ARGS__); std::printf("\n"); } while (0)

static constexpr double kPi = 3.14159265358979323846;
static double hz(double midi, double a4 = 440.0) { return a4 * std::exp2((midi - 69.0) / 12.0); }

/// Corda pizzicata sintetica: parziali n·f·sqrt(1+B n²) con spettro da pizzico (posizione p), decadimento
/// più rapido sulle armoniche alte, fase casuale. Ritorna la frequenza della 1ª parziale.
struct PluckedString {
    double f = 110.0, B = 1e-4, amp = 0.3, onset = 0.0, pluckPos = 0.18, decay = 1.2;
    // Scarto della sola fondamentale rispetto alla serie delle armoniche (cent). Sulle corde vere misurate la
    // fondamentale del Mi basso stava ~6 cent sotto quanto direbbero 2ª-5ª armonica.
    double h1Cents = 0.0;
    int partials = 14;
    std::vector<double> ph;
    double fundamental() const { return f * std::sqrt(1.0 + B) * std::exp2(h1Cents / 1200.0); }
    void init(std::mt19937& rng) {
        std::uniform_real_distribution<double> u(0.0, 2.0 * kPi);
        ph.resize(partials);
        for (auto& p : ph) p = u(rng);
    }
    double operator()(double t) const {
        if (t < onset) return 0.0;
        const double tt = t - onset;
        double s = 0.0;
        for (int n = 1; n <= partials; ++n) {
            const double fn = n * f * std::sqrt(1.0 + B * n * n) * (n == 1 ? std::exp2(h1Cents / 1200.0) : 1.0);
            if (fn > 10000.0) break;
            const double a = std::abs(std::sin(n * kPi * pluckPos)) / (n * 0.8 + 0.2);
            s += a * std::exp(-decay * (1.0 + 0.35 * n) * tt) * std::sin(2.0 * kPi * fn * tt + ph[n - 1]);
        }
        return amp * s * std::min(1.0, tt / 0.003); // attacco di 3 ms
    }
};

/// Alimenta il tuner come farebbe il thread audio e lancia un'analisi ogni 40 ms di audio.
template <typename F>
static void feed(Tuner& t, double sr, double seconds, F sig, double t0 = 0.0) {
    const int block = 192;
    const int total = static_cast<int>(seconds * sr);
    std::vector<float> buf(block);
    double nextAnalysis = 0.04;
    for (int done = 0; done < total; done += block) {
        for (int i = 0; i < block; ++i) buf[i] = static_cast<float>(sig(t0 + (done + i) / sr));
        t.push(buf.data(), block);
        const double now = (done + block) / sr;
        if (now >= nextAnalysis) { t.analyzeOnce(0.04); nextAnalysis += 0.04; }
    }
}

static std::vector<float> state(Tuner& t) {
    std::vector<float> s(kNumTunerFields);
    t.getState(s.data(), kNumTunerFields);
    return s;
}

static void enableNoThread(Tuner& t);

int main() {
    const unsigned baseSeed = std::getenv("TUNER_SEED") ? std::atoi(std::getenv("TUNER_SEED")) : 1234;
    std::mt19937 rng(baseSeed);
    // Ogni gruppo di prove ha i suoi casi casuali, indipendenti dagli altri: aggiungere o togliere un gruppo non cambia
    // le prove degli altri (FNV-1a sul nome: stesso risultato su qualsiasi compilatore).
    auto reseed = [&](const char* name) {
        unsigned h = 2166136261u;
        for (const char* c = name; *c; ++c) { h ^= static_cast<unsigned char>(*c); h *= 16777619u; }
        rng.seed(baseSeed ^ h);
    };
    // TUNER_ONLY_THREADS=1: solo le prove dei thread (per ThreadSanitizer: le prove di precisione non servono e sono 20 volte più lente)
    const bool onlyThreads = std::getenv("TUNER_ONLY_THREADS") != nullptr;
    if (!onlyThreads) {
    std::printf("== Cromatico (YIN): corde reali con inarmonicità, varie frequenze e scarti ==\n");
    reseed("Cromatico (YIN): corde reali con inarmonicità, varie frequenze e scarti");
    {
        const double rates[] = {48000.0, 44100.0, 96000.0};
        const double notes[] = {23, 28, 33, 40, 45, 50, 55, 59, 64, 69, 76, 84, 88};
        const double detunes[] = {-37.0, -8.0, 0.0, 3.3, 21.0};
        for (double sr : rates) {
            double maxErr = 0.0, maxErrHigh = 0.0;
            int misses = 0;
            for (double n : notes) for (double dc : detunes) {
                Tuner t;
                t.setSampleRate(sr);
                enableNoThread(t);
                PluckedString s;
                s.f = hz(n + dc / 100.0);
                s.B = n < 40 ? 3e-5 : (n < 55 ? 8e-5 : 1.2e-4);
                s.amp = 0.25;
                s.init(rng);
                std::normal_distribution<double> noise(0.0, 0.0003); // rumore ~ -70 dBFS
                feed(t, sr, 0.6, [&](double tt) { return s(tt) + noise(rng); });
                auto st = state(t);
                if (st[kTfMonoActive] < 0.5f) { ++misses; continue; }
                const double err = std::abs(1200.0 * std::log2(st[kTfMonoFreq] / s.fundamental()));
                if (n >= 84) maxErrHigh = std::max(maxErrHigh, err); else maxErr = std::max(maxErr, err);
            }
            CHECK(misses == 0, "%.1f kHz: tutte le note rilevate (%d mancate)", sr / 1000.0, misses);
            CHECK(maxErr < 1.0, "%.1f kHz: errore massimo %.2f cent da B0 a A4..E5 (limite 1)", sr / 1000.0, maxErr);
            CHECK(maxErrHigh < 2.0, "%.1f kHz: errore massimo %.2f cent su C6..E6 (limite 2)", sr / 1000.0, maxErrHigh);
        }
    }

    std::printf("== Cromatico: errore tipico in accordatura chitarra (corde a vuoto, 48 kHz) ==\n");
    reseed("Cromatico: errore tipico in accordatura chitarra (corde a vuoto, 48 kHz)");
    {
        const double strings[] = {40, 45, 50, 55, 59, 64};
        double sum = 0.0, mx = 0.0;
        int cnt = 0;
        for (int rep = 0; rep < 5; ++rep) for (double n : strings) {
            Tuner t; t.setSampleRate(48000.0); enableNoThread(t);
            PluckedString s; s.f = hz(n + (rep - 2) * 0.031); s.B = n < 55 ? 8e-5 : 1.2e-4; s.init(rng);
            feed(t, 48000.0, 0.8, s);
            auto st = state(t);
            const double err = std::abs(1200.0 * std::log2(st[kTfMonoFreq] / s.fundamental()));
            sum += err; mx = std::max(mx, err); ++cnt;
        }
        CHECK(mx < 0.5, "errore medio %.3f cent, massimo %.3f cent (limite 0,5)", sum / cnt, mx);
    }

    std::printf("== Cromatico: silenzio, rumore e tenuta della lettura ==\n");
    reseed("Cromatico: silenzio, rumore e tenuta della lettura");
    {
        Tuner t; t.setSampleRate(48000.0); enableNoThread(t);
        std::normal_distribution<double> noise(0.0, 0.0002);
        feed(t, 48000.0, 0.5, [&](double) { return noise(rng); });
        auto st = state(t);
        CHECK(st[kTfMonoActive] < 0.5f, "solo rumore a -74 dBFS: nessuna nota (livello %.1f dBFS)", st[kTfLevelDb]);
        PluckedString s; s.f = hz(45); s.init(rng);
        feed(t, 48000.0, 0.4, s);
        st = state(t);
        CHECK(st[kTfMonoActive] > 0.5f && std::abs(1200.0 * std::log2(st[kTfMonoFreq] / s.fundamental())) < 1.0,
              "A2 dopo il rumore: %.3f Hz (atteso %.3f)", st[kTfMonoFreq], s.fundamental());
        feed(t, 48000.0, 1.0, [](double) { return 0.0; });
        st = state(t);
        CHECK(st[kTfMonoActive] < 0.5f && st[kTfMonoAge] > 0.8f && st[kTfMonoFreq] > 100.0f,
              "dopo 1 s di silenzio: lettura mantenuta (%.2f Hz), età %.2f s", st[kTfMonoFreq], st[kTfMonoAge]);
        // Cambio nota rapido: la lettura deve saltare subito, senza scivolare
        PluckedString s2; s2.f = hz(52); s2.init(rng);
        feed(t, 48000.0, 0.25, s2);
        st = state(t);
        CHECK(std::abs(1200.0 * std::log2(st[kTfMonoFreq] / s2.fundamental())) < 1.5,
              "nuova nota (E3) dopo 0,25 s: %.3f Hz (atteso %.3f)", st[kTfMonoFreq], s2.fundamental());
    }

    std::printf("== Registrazione per la diagnosi ==\n");
    reseed("Registrazione per la diagnosi");
    {
        Tuner t; t.setSampleRate(48000.0); enableNoThread(t);
        t.startRecording(1.0);
        auto sig = [](double tt) { return 0.25 * std::sin(2.0 * kPi * 196.0 * tt) + 0.01 * std::sin(2.0 * kPi * 3.0 * tt); };
        feed(t, 48000.0, 1.3, sig);
        auto st = state(t);
        std::vector<float> rec;
        double rate = 0.0;
        const bool ok = t.takeRecording(rec, rate);
        double maxErr = 0.0;
        if (ok) for (size_t i = 0; i < rec.size(); ++i) maxErr = std::max(maxErr, static_cast<double>(std::abs(rec[i] - static_cast<float>(sig(i / 48000.0)))));
        CHECK(st[kTfDiagBase + kTdRecord] >= 1.0f, "stato \"pronta\" dopo 1 s (%.2f)", st[kTfDiagBase + kTdRecord]);
        CHECK(ok && rec.size() == 48000 && rate == 48000.0 && maxErr == 0.0,
              "1 s registrato: %zu campioni a %.0f Hz, identici all'ingresso (errore %.2g)", rec.size(), rate, maxErr);
        std::vector<float> again;
        CHECK(!t.takeRecording(again, rate), "presa una sola volta");
        auto st2 = state(t);
        CHECK(st2[kTfDiagBase + kTdAnalyses] > 20.0f && st2[kTfDiagBase + kTdSampleRate] == 48000.0f && st2[kTfDiagBase + kTdBufferSec] > 0.25f,
              "diagnosi: %.0f analisi, %.0f Hz, %.2f s di audio", st2[kTfDiagBase + kTdAnalyses], st2[kTfDiagBase + kTdSampleRate],
              st2[kTfDiagBase + kTdBufferSec]);
    }

    }

    std::printf("== Thread audio: push senza allocazioni ==\n");
    reseed("Thread audio: push senza allocazioni");
    {
        Tuner t; t.setSampleRate(48000.0); enableNoThread(t);
        std::vector<float> buf(256, 0.1f);
        gAllocs = 0; gTrackAlloc = true;
        for (int i = 0; i < 2000; ++i) t.push(buf.data(), 256);
        gTrackAlloc = false;
        CHECK(gAllocs.load() == 0, "push(): %ld allocazioni", gAllocs.load());
    }

    std::printf("== Concorrenza: thread audio + thread di analisi + UI ==\n");
    reseed("Concorrenza: thread audio + thread di analisi + UI");
    {
        Tuner t; t.setSampleRate(48000.0);
        std::atomic<bool> stop{false};
        std::thread audio([&] {
            std::vector<float> buf(192);
            PluckedString s; s.f = hz(45); std::mt19937 r(7); s.init(r);
            double tt = 0;
            while (!stop.load()) {
                for (int i = 0; i < 192; ++i) { buf[i] = static_cast<float>(s(std::fmod(tt, 1.0))); tt += 1.0 / 48000.0; }
                t.push(buf.data(), 192);
                std::this_thread::sleep_for(std::chrono::microseconds(500));
            }
        });
        for (int k = 0; k < 6; ++k) {
            t.setEnabled(true);
            for (int j = 0; j < 10; ++j) {
                if (j == 2) t.startRecording(1.0);        // registrazione di diagnosi mentre l'analisi gira
                if (j == 8) { std::vector<float> rec; double rate; (void)t.takeRecording(rec, rate); }
                auto st = state(t);
                (void)st;
                std::this_thread::sleep_for(std::chrono::milliseconds(15));
            }
            t.setEnabled(false);
        }
        stop = true;
        audio.join();
        CHECK(true, "6 cicli apri/chiudi con letture dello stato e registrazione senza blocchi");
    }

    if (!onlyThreads) {
    std::printf("== CPU del thread di analisi (48 kHz) ==\n");
    reseed("CPU del thread di analisi (48 kHz)");
    {
        Tuner t; t.setSampleRate(48000.0); enableNoThread(t);
        PluckedString s; s.f = hz(45); s.init(rng);
        feed(t, 48000.0, 1.5, s);
        const int reps = 50;
        const auto a = std::chrono::steady_clock::now();
        for (int i = 0; i < reps; ++i) t.analyzeOnce(0.04);
        const double ms = std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now() - a).count() / reps;
        if (kSanitized) std::printf("  info cromatico: %.2f ms per analisi (sanitizer: tempi non significativi)\n", ms);
        else CHECK(ms < 4.0, "cromatico: %.2f ms per analisi ogni 40 ms = %.1f%% di un core", ms, ms / 40.0 * 100.0);
    }

    }

    std::printf(gFail ? "\n%d TEST FALLITI\n" : "\nTUTTI I TEST DELL'ACCORDATORE SUPERATI\n", gFail);
    return gFail ? 1 : 0;
}

// Abilita la scrittura nel ring senza avviare il thread interno: i test lanciano le analisi in modo deterministico.
static void enableNoThread(Tuner& t) { t.enableCaptureForTests(); }

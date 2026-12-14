// analyzer_tests.cpp — analisi del brano del Player (BPM, battiti, battere, tonalità, accordatura) su brani sintetici.
#include <algorithm>
#include <chrono>
#include <cmath>
#include <cstdio>
#include <random>
#include <vector>

#include "player/TrackAnalyzer.h"

using player::TrackAnalysis;
using player::TrackAnalyzer;

static int gFail = 0;
#define CHECK(cond, ...) do { if (cond) { std::printf("  ok   "); } else { std::printf("  FAIL "); ++gFail; } \
    std::printf(__VA_ARGS__); std::printf("\n"); } while (0)

static const char* kNames[12] = {"Do", "Do#", "Re", "Mib", "Mi", "Fa", "Fa#", "Sol", "Lab", "La", "Sib", "Si"};

/// Brano sintetico mono (copiato su L e R alla consegna).
struct Synth {
    double sr;
    std::vector<float> x;
    std::mt19937 rng{1234};
    Synth(double rate, double seconds) : sr(rate), x(static_cast<size_t>(rate * seconds), 0.0f) {}

    void add(double t0, double dur, auto&& f) {
        const int64_t a = static_cast<int64_t>(t0 * sr), n = static_cast<int64_t>(dur * sr);
        for (int64_t i = 0; i < n && a + i < static_cast<int64_t>(x.size()); ++i)
            if (a + i >= 0) x[static_cast<size_t>(a + i)] += static_cast<float>(f(i / sr));
    }
    /// Nota con armoniche 1/h (tipo sega), attacco 10 ms, rilascio 40 ms.
    void note(double t0, double dur, double f, double amp, int harm = 6) {
        add(t0, dur, [&](double t) {
            double env = std::min(1.0, t / 0.01) * std::min(1.0, (dur - t) / 0.04) * std::exp(-t * 0.4);
            double s = 0.0;
            for (int h = 1; h <= harm; ++h) if (f * h < sr * 0.45) s += std::sin(2 * M_PI * f * h * t) / h;
            return amp * env * s;
        });
    }
    void kick(double t0, double amp) {
        double ph = 0.0;
        add(t0, 0.25, [&](double t) {
            ph += 2 * M_PI * (48.0 + 90.0 * std::exp(-t / 0.03)) / sr;
            return amp * std::exp(-t / 0.12) * std::sin(ph);
        });
    }
    void snare(double t0, double amp) {
        std::uniform_real_distribution<double> u(-1, 1);
        add(t0, 0.2, [&](double t) { return amp * (std::exp(-t / 0.07) * u(rng) * 0.7 + std::exp(-t / 0.05) * std::sin(2 * M_PI * 190 * t) * 0.5); });
    }
    void hat(double t0, double amp) {
        std::uniform_real_distribution<double> u(-1, 1);
        double prev = 0.0;
        add(t0, 0.06, [&](double t) { const double n = u(rng); const double d = n - prev; prev = n; return amp * std::exp(-t / 0.018) * d * 0.5; });
    }
    void click(double t0, double amp) {
        add(t0, 0.02, [&](double t) { return amp * std::exp(-t / 0.003) * std::sin(2 * M_PI * 2000 * t); });
    }
    void noise(double amp) {
        std::normal_distribution<double> g(0, 1);
        for (auto& v : x) v += static_cast<float>(amp * g(rng));
    }
};

struct Chord { int root; bool minor; };

/// Gruppo: cassa su 1 e 3, rullante su 2 e 4, charleston in ottavi, basso sulla fondamentale a ogni battito,
/// accordo tenuto per una battuta. Battiti da t = intro.
static Synth band(double sr, double bpm, const std::vector<Chord>& prog, int bars, double cents, double intro, std::vector<double>* truth,
                  double snare = 0.3) {
    const double p = 60.0 / bpm;
    Synth s(sr, intro + bars * 4 * p + 1.5);
    const double tune = std::pow(2.0, cents / 1200.0);
    auto hz = [&](int midi) { return 440.0 * std::pow(2.0, (midi - 69) / 12.0) * tune; };
    for (int bar = 0; bar < bars; ++bar) {
        const Chord c = prog[static_cast<size_t>(bar) % prog.size()];
        const double t0 = intro + bar * 4 * p;
        const int r = 60 + c.root;               // ottava centrale
        for (int m : {r, r + (c.minor ? 3 : 4), r + 7}) s.note(t0, 4 * p - 0.02, hz(m >= 67 ? m - 12 : m), 0.07);
        for (int b = 0; b < 4; ++b) {
            const double tb = t0 + b * p;
            if (truth) truth->push_back(tb);
            s.note(tb, p * 0.9, hz(36 + c.root), 0.16, 4);
            if (b % 2 == 0) s.kick(tb, 0.5); else s.snare(tb, snare);
            s.hat(tb, 0.12);
            s.hat(tb + p / 2, 0.08);
        }
    }
    return s;
}

static TrackAnalysis analyze(const Synth& s, double* ms = nullptr) {
    TrackAnalyzer an;
    const auto t0 = std::chrono::steady_clock::now();
    an.begin(s.sr);
    std::vector<int16_t> buf;
    const size_t chunk = 16384;
    for (size_t i = 0; i < s.x.size(); i += chunk) {
        const size_t n = std::min(chunk, s.x.size() - i);
        buf.resize(n * 2);
        for (size_t k = 0; k < n; ++k) {
            const auto v = static_cast<int16_t>(std::lround(std::clamp(s.x[i + k], -1.0f, 1.0f) * 32767.0f));
            buf[2 * k] = v; buf[2 * k + 1] = v;
        }
        an.append(buf.data(), static_cast<int64_t>(n));
    }
    TrackAnalysis r = an.finish();
    if (ms) *ms = std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now() - t0).count();
    return r;
}

/// Errore dei battiti trovati rispetto a quelli veri (solo quelli interni): media con segno e massimo assoluto, s.
static void beatError(const TrackAnalysis& r, const std::vector<double>& truth, double& mean, double& worst, int& missed) {
    mean = 0.0; worst = 0.0; missed = 0;
    int n = 0;
    for (size_t i = 2; i + 2 < truth.size(); ++i) {
        double best = 1e9;
        for (double b : r.beats) if (std::fabs(b - truth[i]) < std::fabs(best)) best = b - truth[i];
        if (std::fabs(best) > 0.07) { ++missed; continue; }
        mean += best; ++n;
        worst = std::max(worst, std::fabs(best));
    }
    if (n) mean /= n;
}

/// Indice del battito trovato più vicino a t.
static int nearestBeat(const TrackAnalysis& r, double t) {
    int bi = -1;
    double bd = 1e9;
    for (size_t i = 0; i < r.beats.size(); ++i) if (std::fabs(r.beats[i] - t) < bd) { bd = std::fabs(r.beats[i] - t); bi = static_cast<int>(i); }
    return bi;
}

static void bandCase(const char* name, double sr, double bpm, const std::vector<Chord>& prog, int bars, double cents,
                     int keyTonic, bool keyMinor) {
    std::printf("-- %s: %.0f BPM, %.1f kHz, %+.0f cent\n", name, bpm, sr / 1000, cents);
    std::vector<double> truth;
    const Synth s = band(sr, bpm, prog, bars, cents, 0.8, &truth);
    double ms = 0;
    const TrackAnalysis r = analyze(s, &ms);
    CHECK(r.ok, "analisi riuscita (%.1f s di brano in %.0f ms)", r.seconds, ms);
    CHECK(std::fabs(r.bpm - bpm) < 0.6, "BPM %.2f (vero %.0f), fiducia %.2f", r.bpm, bpm, r.bpmConfidence);
    double mean, worst; int missed;
    beatError(r, truth, mean, worst, missed);
    CHECK(missed == 0 && worst < 0.025, "battiti: %zu trovati, scarto medio %+.1f ms, massimo %.1f ms, mancati %d",
          r.beats.size(), mean * 1000, worst * 1000, missed);
    const int i8 = nearestBeat(r, truth[8 * 4]); // inizio della nona battuta
    CHECK(i8 >= 0 && ((i8 - r.downbeat4) % 4 + 4) % 4 == 0, "battere 4/4: fase %d (battito %d sul primo tempo)", r.downbeat4, i8);
    CHECK(r.keyTonic == keyTonic && r.keyMinor == keyMinor, "tonalità %s %s (attesa %s %s), fiducia %.2f, seconda %s %s",
          r.keyTonic >= 0 ? kNames[r.keyTonic] : "?", r.keyMinor ? "min" : "magg", kNames[keyTonic], keyMinor ? "min" : "magg",
          r.keyConfidence, r.altTonic >= 0 ? kNames[r.altTonic] : "?", r.altMinor ? "min" : "magg");
    CHECK(std::fabs(r.tuningCents - cents) < 3.0 && r.tuningConfidence > 0.5, "accordatura %+.1f cent (vera %+.0f), fiducia %.2f",
          r.tuningCents, cents, r.tuningConfidence);
}

int main() {
    std::printf("== Analisi del brano ==\n");

    // 1) Clic regolari: tempo e posizione dei battiti
    {
        std::printf("-- clic a 131 BPM, 44,1 kHz\n");
        const double bpm = 131.0, p = 60.0 / bpm;
        Synth s(44100, 40);
        std::vector<double> truth;
        for (double t = 1.0; t < 39.0; t += p) { s.click(t, 0.6); truth.push_back(t); }
        const TrackAnalysis r = analyze(s);
        CHECK(std::fabs(r.bpm - bpm) < 0.3, "BPM %.2f (vero 131), fiducia %.2f", r.bpm, r.bpmConfidence);
        double mean, worst; int missed;
        beatError(r, truth, mean, worst, missed);
        CHECK(missed == 0 && worst < 0.015, "battiti: scarto medio %+.1f ms, massimo %.1f ms, mancati %d", mean * 1000, worst * 1000, missed);
        CHECK(r.bpmConfidence > 0.5, "clic: fiducia alta (%.2f)", r.bpmConfidence);
    }

    // 2) Gruppi sintetici: tempo, battiti, battere, tonalità e accordatura
    const std::vector<Chord> gMajor = {{7, false}, {2, false}, {4, true}, {0, false}};   // Sol Re Mim Do (I V vi IV)
    const std::vector<Chord> aMinor = {{9, true}, {2, true}, {4, false}, {9, true}};     // Lam Rem Mi Lam (i iv V i)
    const std::vector<Chord> eMajor = {{4, false}, {9, false}, {11, false}, {4, false}}; // Mi La Si Mi
    const std::vector<Chord> fMinor = {{5, true}, {10, true}, {0, false}, {5, true}};    // Fam Sibm Do Fam
    bandCase("Sol maggiore", 44100, 128, gMajor, 24, 0.0, 7, false);
    bandCase("La minore crescente", 48000, 96, aMinor, 20, 20.0, 9, true);
    bandCase("Mi maggiore calante", 22050, 150, eMajor, 28, -12.0, 4, false);
    bandCase("Fa minore a 432 Hz", 44100, 110, fMinor, 24, -31.8, 5, true);

    // 3) Ballata lenta con gli ottavi: il tempo può uscire raddoppiato (si corregge con ×½ nell'app)
    {
        std::printf("-- ballata a 72 BPM\n");
        const TrackAnalysis r = analyze(band(44100, 72, gMajor, 14, 0.0, 0.5, nullptr));
        const bool same = std::fabs(r.bpm - 72) < 0.6, dbl = std::fabs(r.bpm - 144) < 1.2;
        CHECK(same || dbl, "BPM %.2f (72 o il doppio)", r.bpm);
    }

    // 3b) Livello metrico: rapporti misurati sui casi tipici (per tarare le soglie)
    {
        std::printf("-- livello metrico (rapporto fra il mezzo del battito e il battito; fra battiti alterni)\n");
        for (double bpm : {72.0, 96.0, 131.0, 150.0, 175.0, 150.0 + 1000.0, 85.0 + 1000.0, 130.0 + 1000.0}) {
            const bool loudSnare = bpm > 1000.0; // rullante forte quanto la cassa
            if (loudSnare) bpm -= 1000.0;
            const Synth s = band(44100, bpm, gMajor, 16, 0.0, 0.5, nullptr, loudSnare ? (bpm == 130.0 ? 1.0 : 0.6) : 0.3);
            TrackAnalyzer an;
            an.begin(s.sr);
            std::vector<int16_t> buf(s.x.size() * 2);
            for (size_t k = 0; k < s.x.size(); ++k) buf[2 * k] = buf[2 * k + 1] = static_cast<int16_t>(std::lround(std::clamp(s.x[k], -1.0f, 1.0f) * 32767.0f));
            an.append(buf.data(), static_cast<int64_t>(s.x.size()));
            const TrackAnalysis r = an.finish();
            CHECK(std::fabs(r.bpm - bpm) < 0.8, "%.0f BPM%s: trovato %.2f (mezzo/battito %.2f, alterni %.2f)", bpm,
                  loudSnare ? " (rullante forte)" : "", r.bpm, r.metricMid, r.metricAlt);
        }
    }

    // 3c) Tempo che deriva (prova dal vivo): da 118 a 126 BPM
    {
        std::printf("-- tempo che deriva da 118 a 126 BPM\n");
        Synth s(44100, 70);
        std::vector<double> truth;
        double t = 1.0;
        const int n = 128;
        for (int k = 0; k < n; ++k) {
            truth.push_back(t);
            if (k % 2 == 0) s.kick(t, 0.5); else s.snare(t, 0.35);
            const double p = 60.0 / (118.0 + 8.0 * k / n);
            s.hat(t, 0.1); s.hat(t + p / 2, 0.07);
            if (k % 4 == 0) for (int m : {55, 59, 62}) s.note(t, 4 * p, 440.0 * std::pow(2.0, (m - 69) / 12.0), 0.06);
            t += p;
        }
        const TrackAnalysis r = analyze(s);
        double mean, worst; int missed;
        beatError(r, truth, mean, worst, missed);
        CHECK(r.bpm > 119 && r.bpm < 125, "BPM medio %.2f (fra 118 e 126)", r.bpm);
        CHECK(missed == 0 && worst < 0.03, "battiti seguiti: massimo %.1f ms, mancati %d", worst * 1000, missed);
    }

    // 4) Rumore e silenzio
    {
        std::printf("-- rumore e silenzio\n");
        Synth n(44100, 30);
        n.noise(0.2);
        const TrackAnalysis r = analyze(n);
        CHECK(r.ok && r.bpmConfidence < 0.2, "rumore: fiducia del tempo bassa (%.2f, %.1f BPM)", r.bpmConfidence, r.bpm);
        CHECK(r.keyConfidence < 0.5, "rumore: fiducia della tonalità bassa (%.2f)", r.keyConfidence);
        CHECK(r.tuningConfidence < 0.3, "rumore: fiducia dell'accordatura bassa (%.2f)", r.tuningConfidence);
        Synth z(44100, 20);
        const TrackAnalysis q = analyze(z);
        CHECK(!q.ok && q.beats.empty(), "silenzio: nessun risultato");
        Synth c(44100, 1.5);
        c.click(0.2, 0.5);
        CHECK(!analyze(c).ok, "brano di 1,5 s: troppo corto");
    }

    // 5) Durata tipica: 5 minuti a 44,1 kHz
    {
        std::printf("-- 5 minuti\n");
        const Synth s = band(44100, 120, gMajor, 150, 0.0, 0.5, nullptr);
        double ms = 0;
        const TrackAnalysis r = analyze(s, &ms);
        CHECK(r.ok && std::fabs(r.bpm - 120) < 0.5, "BPM %.2f, %zu battiti", r.bpm, r.beats.size());
        std::printf("       tempo di calcolo %.0f ms per %.0f s di audio (%.1f%% del tempo reale su questo PC)\n", ms, r.seconds, ms / 10 / r.seconds);
        CHECK(ms < 0.02 * r.seconds * 1000, "sotto il 2%% del tempo reale");
    }

    std::printf(gFail ? "\n%d FALLITI\n" : "\nTutti superati\n", gFail);
    return gFail ? 1 : 0;
}

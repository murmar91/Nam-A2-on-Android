// dsp_tests.cpp — test numerici degli effetti e della catena, eseguibili su PC (Linux/macOS/Windows).
// Non richiedono Android: verificano correttezza, stabilità e carico CPU prima di provare sul telefono.
//   ./dsp_tests [percorso/modello_A2.nam]
#include <algorithm>
#include <atomic>
#include <new>
#include <chrono>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <fstream>
#include <functional>
#include <random>
#include <sstream>
#include <string>
#include <thread>
#include <vector>

#include "dsp/Boost.h"
#include "dsp/Chorus.h"
#include "dsp/Compressor.h"
#include "dsp/DComp.h"
#include "dsp/Delay.h"
#include "dsp/Drive.h"
#include "dsp/Oversampler.h"
#include "dsp/Phaser.h"
#include "dsp/Tremolo.h"
#include "dsp/ParamEq.h"
#include "dsp/Octaver.h"
#include "dsp/AutoWah.h"
#include "dsp/PitchShifter.h"
#include "dsp/Reverb.h"
#include "dsp/Rotary.h"
#include "dsp/Pad.h"
#include "dsp/RealFft.h"
#include "engine/EffectChain.h"

using namespace dsp;

// Allocazioni contate (per controllare che un process() non allochi). Sostituisce new/delete di tutto il programma.
static std::atomic<long> gAllocs{0};
void* operator new(std::size_t n) { ++gAllocs; if (void* p = std::malloc(n ? n : 1)) return p; throw std::bad_alloc(); }
void* operator new[](std::size_t n) { ++gAllocs; if (void* p = std::malloc(n ? n : 1)) return p; throw std::bad_alloc(); }
void operator delete(void* p) noexcept { std::free(p); }
void operator delete[](void* p) noexcept { std::free(p); }
void operator delete(void* p, std::size_t) noexcept { std::free(p); }
void operator delete[](void* p, std::size_t) noexcept { std::free(p); }

static int gFailures = 0;
#define CHECK(cond, ...)                                                    \
    do {                                                                    \
        if (cond) { printf("  ok   "); printf(__VA_ARGS__); printf("\n"); } \
        else { printf("  FAIL "); printf(__VA_ARGS__); printf("\n"); ++gFailures; } \
    } while (0)

static constexpr float kFs = 48000.0f;

static std::vector<float> sine(float hz, float amp, int n, float fs = kFs) {
    std::vector<float> v(n);
    for (int i = 0; i < n; ++i) v[i] = amp * std::sin(2.0f * kPi * hz * i / fs);
    return v;
}
static std::vector<float> noise(int n, float amp, unsigned seed = 1) {
    std::mt19937 r(seed); std::uniform_real_distribution<float> u(-amp, amp);
    std::vector<float> v(n); for (auto& x : v) x = u(r); return v;
}
static double goertzelDb(const float* x, int n, double hz, double fs = kFs) { // ampiezza (dBFS) di una componente
    const double w = 2 * M_PI * hz / fs, c = 2 * std::cos(w);
    double s1 = 0, s2 = 0;
    for (int i = 0; i < n; ++i) { // finestra di Hann per limitare la dispersione
        const double win = 0.5 - 0.5 * std::cos(2 * M_PI * i / (n - 1));
        const double s = x[i] * win + c * s1 - s2; s2 = s1; s1 = s;
    }
    const double re = s1 - s2 * std::cos(w), im = s2 * std::sin(w);
    return 20 * std::log10(std::sqrt(re * re + im * im) * 4.0 / n + 1e-12);
}
static float peak(const std::vector<float>& v, int from = 0, int to = -1) {
    if (to < 0) to = static_cast<int>(v.size());
    float p = 0; for (int i = from; i < to; ++i) p = std::max(p, std::fabs(v[i])); return p;
}
static double rmsDb(const float* x, int n) { double e = 0; for (int i = 0; i < n; ++i) e += x[i] * x[i]; return 10 * std::log10(e / n + 1e-20); }
static bool finiteAll(const std::vector<float>& v) { for (float x : v) if (!std::isfinite(x)) return false; return true; }

// Elabora un segnale mono a blocchi da 128 con una lambda in-place.
static void blocks(std::vector<float>& v, const std::function<void(float*, int)>& f, int bs = 128) {
    for (size_t o = 0; o < v.size(); o += bs) f(v.data() + o, static_cast<int>(std::min<size_t>(bs, v.size() - o)));
}

// ------------------------------------------------------------------------------------------------------
static void testOversampler() {
    printf("\n[Oversampler 4x]\n");
    Oversampler4x os; os.prepare(128);
    auto x = sine(1000, 0.5f, 48000);
    std::vector<float> y(x.size());
    for (size_t o = 0; o < x.size(); o += 128) { os.upsample(x.data() + o, 128); os.downsample(y.data() + o, 128); }
    const double g = goertzelDb(y.data() + 8000, 32768, 1000) - goertzelDb(x.data() + 8000, 32768, 1000);
    CHECK(std::fabs(g) < 0.05, "passabanda 1 kHz: guadagno %.4f dB", g);
    const double g18 = [&] { auto s = sine(18000, 0.5f, 48000); std::vector<float> o2(s.size()); Oversampler4x o; o.prepare(128);
        for (size_t k = 0; k < s.size(); k += 128) { o.upsample(s.data() + k, 128); o.downsample(o2.data() + k, 128); }
        return goertzelDb(o2.data() + 8000, 32768, 18000) - goertzelDb(s.data() + 8000, 32768, 18000); }();
    CHECK(std::fabs(g18) < 0.5, "passabanda 18 kHz: guadagno %.3f dB", g18);
    {   // ritardo di gruppo = kLatency (serve al Mix del Drive): fase a 1 kHz ± 20 Hz
        auto phase = [&](double hz) {
            Oversampler4x o; o.prepare(128); const int n = 32768; std::vector<float> a(n), b(n);
            for (int i = 0; i < n; ++i) a[i] = std::sin(2.0 * M_PI * hz * i / kFs);
            for (int k = 0; k < n; k += 128) { o.upsample(a.data() + k, 128); o.downsample(b.data() + k, 128); }
            double re = 0, im = 0, rx = 0, ix = 0;
            for (int i = 8192; i < n - 1024; ++i) { const double w = 2.0 * M_PI * hz * i / kFs; re += b[i] * std::cos(w); im += b[i] * std::sin(w); rx += a[i] * std::cos(w); ix += a[i] * std::sin(w); }
            return std::atan2(im, re) - std::atan2(ix, rx);
        };
        double d = phase(1020.0) - phase(980.0); while (d > M_PI) d -= 2 * M_PI; while (d < -M_PI) d += 2 * M_PI;
        const double delay = d / (2.0 * M_PI * 40.0) * kFs;
        CHECK(std::fabs(std::fabs(delay) - Oversampler4x::kLatency) < 0.25, "ritardo di gruppo a 1 kHz: %.2f campioni (kLatency = %d)", std::fabs(delay), Oversampler4x::kLatency);
    }
}

static void testDriveAliasing() {
    printf("\n[Drive: aliasing con/senza oversampling]\n");
    // 5.5 kHz in distorsione pesante: le armoniche dispari 3,5,7.. (16.5k, 27.5k, 38.5k, ...) oltre Nyquist
    // si ripiegano su frequenze NON armoniche. Misuriamo il ripiegamento di 27.5k -> 20.5k e 38.5k -> 9.5k.
    const float f0 = 5500.0f;
    auto x = sine(f0, 0.5f, 65536);
    Drive d; d.prepare(kFs, 128);
    d.setParams(Drive::kDistortion, 1.0f, 1.0f, 0.0f, 1.0f);
    blocks(x, [&](float* b, int n) { d.process(b, n); });
    const double fund = goertzelDb(x.data() + 16384, 32768, f0);
    const double a1 = goertzelDb(x.data() + 16384, 32768, 48000 - 27500.0) - fund;
    const double a2 = goertzelDb(x.data() + 16384, 32768, 48000 - 38500.0) - fund;
    // riferimento: stesso clipper senza oversampling
    auto r = sine(f0, 0.5f, 65536);
    const float g = dbToGain(62.0f);
    for (auto& v : r) { const float u = g * v; v = u / std::sqrt(std::sqrt(1.0f + u * u * u * u)); }
    const double rf = goertzelDb(r.data() + 16384, 32768, f0);
    const double r1 = goertzelDb(r.data() + 16384, 32768, 20500) - rf;
    const double r2 = goertzelDb(r.data() + 16384, 32768, 9500) - rf;
    printf("       senza OS: alias 20.5k %.1f dB, 9.5k %.1f dB | con OS 4x: %.1f dB, %.1f dB\n", r1, r2, a1, a2);
    CHECK(a1 < r1 - 15 && a2 < r2 - 15, "oversampling riduce l'aliasing di almeno 15 dB");
    for (int t = 0; t < Drive::kNumTypes; ++t) {
        auto s = sine(110, 0.8f, 48000);
        Drive dd; dd.prepare(kFs, 128); dd.setParams(t, 1.0f, 0.5f, 0.0f, 1.0f);
        blocks(s, [&](float* b, int n) { dd.process(b, n); });
        CHECK(finiteAll(s) && peak(s) < 4.0f, "tipo %d: uscita finita, picco %.2f", t, peak(s));
    }
}


// Ampiezza (lineare) di una sinusoide a frequenza nota, con finestra di Hann.
static double ampAt(const float* x, int n, double hz, double fs = kFs) {
    return std::pow(10.0, goertzelDb(x, n, hz, fs) / 20.0);
}

static void testOverdriveTransparent() {
    printf("\n[Overdrive trasparente (riferimento: Timmy)]\n");
    constexpr int N = 32768 + 8192, SKIP = 8192, M = 32768;
    // guadagno (dB) a una sinusoide di picco levelDb dBFS, dopo il transitorio
    auto gainDb = [&](float gain01, float tone01, double hz, float levelDb, float mix = 1.0f) {
        Drive d; d.prepare(kFs, 128);
        d.setParams(Drive::kOverdrive, gain01, tone01, 0.0f, mix);
        const float a = dbToGain(levelDb);
        auto x = sine(static_cast<float>(hz), a, N);
        blocks(x, [&](float* b, int n) { d.process(b, n); });
        return goertzelDb(x.data() + SKIP, M, hz) - 20.0 * std::log10(a / 1.0) - (goertzelDb(sine(static_cast<float>(hz), 1.0f, N).data() + SKIP, M, hz));
    };
    const double freqs[] = {50, 100, 200, 400, 800, 1600, 3200, 6400, 12000, 16000};
    const float gains[] = {0.0f, 0.25f, 0.5f, 0.75f, 1.0f};

    // 1) A tono centrale la risposta a piccolo segnale è piatta, a OGNI gain, e identica da un gain all'altro.
    double worstSpread = 0, worstUnity = 0;
    for (float g : gains) {
        double lo = 1e9, hi = -1e9;
        for (double f : freqs) { const double v = gainDb(g, 0.5f, f, -50.0f); lo = std::min(lo, v); hi = std::max(hi, v); }
        worstSpread = std::max(worstSpread, hi - lo);
        if (g == 0.0f) worstUnity = std::max(std::fabs(lo), std::fabs(hi));
        printf("       gain %.2f: risposta %+.2f…%+.2f dB da 50 Hz a 16 kHz\n", g, lo, hi);
    }
    CHECK(worstSpread < 0.3, "tono neutro: risposta piatta (±0,15 dB da 50 Hz a 16 kHz) a ogni gain: scarto massimo %.2f dB", worstSpread);
    CHECK(worstUnity < 0.15, "gain al minimo, tono neutro: guadagno unitario (scarto %.2f dB)", worstUnity);

    // 2) Il gain aggiunge saturazione senza spostare il livello di riferimento (picco -12 dBFS): ±2,5 dB.
    {
        double lo = 1e9, hi = -1e9;
        for (float g : gains) {
            const double v = gainDb(g, 0.5f, 400.0, -12.0f);
            lo = std::min(lo, v); hi = std::max(hi, v);
        }
        CHECK(lo > -1.0 && hi < 2.5, "livello a -12 dBFS: da %+.2f a %+.2f dB su tutta la corsa del gain", lo, hi);
    }

    // 3) La distorsione cresce con il gain (3ª armonica di 220 Hz a -12 dBFS) e al minimo è quasi pulito.
    {
        double prev = -200.0; bool inc = true; double h3min = 0;
        for (float g : gains) {
            Drive d; d.prepare(kFs, 128); d.setParams(Drive::kOverdrive, g, 0.5f, 0.0f, 1.0f);
            auto x = sine(220.0f, dbToGain(-12.0f), N);
            blocks(x, [&](float* b, int n) { d.process(b, n); });
            const double h3 = goertzelDb(x.data() + SKIP, M, 660.0) - goertzelDb(x.data() + SKIP, M, 220.0);
            printf("       gain %.2f: 3ª armonica %.1f dB sotto la fondamentale\n", g, -h3);
            if (g == 0.0f) h3min = h3;
            if (h3 <= prev + 0.5) inc = false;
            prev = h3;
        }
        CHECK(inc, "la saturazione (3ª armonica) cresce a ogni passo del gain");
        CHECK(h3min < -38.0, "gain al minimo: quasi pulito (3ª armonica a %.1f dB)", h3min);
    }

    // 4) Il timbro dello strumento non cambia con il gain: stessa risposta a piccolo segnale (punto 1) e, per una nota
    //    vera (fondamentale + armoniche decrescenti), le prime armoniche mantengono i rapporti reciproci.
    {
        auto note = [&](float gain01) {
            Drive d; d.prepare(kFs, 128); d.setParams(Drive::kOverdrive, gain01, 0.5f, 0.0f, 1.0f);
            std::vector<float> x(N, 0.0f);
            for (int h = 1; h <= 12; ++h) { // corda: ampiezze 1/h; picco ≈ -48 dBFS (suono debole: la curva resta lineare)
                auto t = sine(110.0f * h, dbToGain(-48.0f) / static_cast<float>(h) * 0.5f, N);
                for (int i = 0; i < N; ++i) x[i] += t[i];
            }
            blocks(x, [&](float* b, int n) { d.process(b, n); });
            std::vector<double> lv; for (int h = 1; h <= 8; ++h) lv.push_back(goertzelDb(x.data() + SKIP, M, 110.0 * h));
            return lv;
        };
        const auto a = note(0.0f), b = note(0.5f), c = note(1.0f);
        double worst = 0;
        for (size_t h = 1; h < a.size(); ++h) {
            worst = std::max(worst, std::fabs((b[h] - b[0]) - (a[h] - a[0])));
            worst = std::max(worst, std::fabs((c[h] - c[0]) - (a[h] - a[0])));
        }
        CHECK(worst < 0.5, "nota debole (-48 dBFS): rapporti fra le prime 8 armoniche invariati a gain 0 / 0,5 / 1 (scarto %.2f dB)", worst);
    }

    // 5) Tono: 0,5 piatto; sotto, acuti tagliati; sopra, acuti alzati; i bassi non si toccano.
    {
        const double lowC = gainDb(0.0f, 0.0f, 100, -50.0f), lowH = gainDb(0.0f, 1.0f, 100, -50.0f);
        const double hiC = gainDb(0.0f, 0.0f, 8000, -50.0f), hiH = gainDb(0.0f, 1.0f, 8000, -50.0f);
        printf("       tono 0 / 1: 100 Hz %+.2f / %+.2f dB, 8 kHz %+.2f / %+.2f dB\n", lowC, lowH, hiC, hiH);
        CHECK(hiC < -6.0 && hiH > 4.0, "tono: 8 kHz scende sotto -6 dB a 0 e sale oltre +4 dB a 1");
        CHECK(std::fabs(lowC) < 0.7 && std::fabs(lowH) < 0.7, "tono: i bassi (100 Hz) restano dove sono");
    }

    // 6) Nessuna continua; aliasing contenuto anche a gain massimo.
    {
        Drive d; d.prepare(kFs, 128); d.setParams(Drive::kOverdrive, 1.0f, 0.5f, 0.0f, 1.0f);
        const float f0 = 5500.0f;
        auto x = sine(f0, dbToGain(-12.0f), 65536);
        blocks(x, [&](float* b, int n) { d.process(b, n); });
        double mean = 0; for (int i = 16384; i < 65536; ++i) mean += x[i]; mean /= (65536 - 16384);
        const double fund = goertzelDb(x.data() + 16384, 32768, f0);
        const double a1 = goertzelDb(x.data() + 16384, 32768, 48000 - 27500.0) - fund;
        const double a2 = goertzelDb(x.data() + 16384, 32768, 48000 - 38500.0) - fund;
        printf("       gain massimo, 5,5 kHz: alias 20,5k %.1f dB, 9,5k %.1f dB, continua %.2e\n", a1, a2, mean);
        CHECK(std::fabs(mean) < 1.0e-4, "nessuna componente continua (media %.1e)", mean);
        CHECK(a1 < -45.0 && a2 < -45.0, "aliasing a gain massimo sotto -45 dB (%.1f / %.1f)", a1, a2);
    }
    // 6b) Mix parziale: il segnale pulito è allineato a quello elaborato, quindi a gain minimo Mix 50 % resta piatto (niente pettine).
    {
        double worst = 0;
        for (double f : {100.0, 1000.0, 4000.0, 8000.0}) worst = std::max(worst, std::fabs(gainDb(0.0f, 0.5f, f, -50.0f, 0.5f)));
        CHECK(worst < 0.3, "Mix 50%% a gain minimo: piatto da 100 Hz a 8 kHz (scarto %.2f dB; senza allineamento -12 dB a 4 kHz)", worst);
    }
    // 7) Stabilità con rumore e gain/tono a caso.
    {
        std::mt19937 g(9); std::uniform_real_distribution<float> u(0, 1);
        Drive d; d.prepare(kFs, 128); bool ok = true;
        for (int k = 0; k < 200 && ok; ++k) {
            d.setParams(Drive::kOverdrive, u(g), u(g), -24.0f + 36.0f * u(g), u(g));
            auto x = noise(128, 1.0f, 100 + k);
            d.process(x.data(), 128);
            ok = finiteAll(x) && peak(x) < 8.0f;
        }
        CHECK(ok, "200 combinazioni casuali di gain/tono/livello/mix: uscita sempre finita e limitata");
    }
}

static void testDelayDuck() {
    printf("\n[Delay: ducking]\n");
    auto run = [&](int model, float ms, float fb, float duck, float relMs, std::vector<float>& L, std::vector<float>& R, int bs = 128, bool pp = false) {
        StereoDelay d; d.prepare(kFs);
        d.setParams(model, ms, fb, 1.0f, 1.0f, 0.0f, pp, false, 0, 0.0f, duck, relMs);
        for (int o = 0; o < static_cast<int>(L.size()); o += bs) {
            const int n = std::min<int>(bs, static_cast<int>(L.size()) - o);
            d.process(L.data() + o, R.data() + o, n, 1.0f, 1.0f);
        }
    };
    const int N = 48000 * 4;
    // chitarra: nota continua di 220 Hz a -16 dBFS per 1,2 s, poi silenzio
    auto playing = [&](std::vector<float>& L, std::vector<float>& R) {
        L = sine(220.0f, dbToGain(-16.0f), N); for (int i = 57600; i < N; ++i) L[i] = 0.0f; R = L;
    };
    auto wetRms = [&](const std::vector<float>& withFx, const std::vector<float>& dry, int a, int b) {
        std::vector<float> w(b - a); for (int i = a; i < b; ++i) w[i - a] = withFx[i] - dry[i];
        return rmsDb(w.data(), b - a);
    };
    std::vector<float> g0, g1; playing(g0, g1);
    const std::vector<float> dry = g0;

    std::vector<float> aL, aR, bL, bR, cL, cR;
    playing(aL, aR); run(StereoDelay::kDigital, 250, 0.5f, 0.0f, 300, aL, aR);
    playing(bL, bR); run(StereoDelay::kDigital, 250, 0.5f, 1.0f, 300, bL, bR);
    playing(cL, cR); run(StereoDelay::kDigital, 250, 0.5f, 0.5f, 300, cL, cR);
    // 1) Suonando (da 0,5 a 1,1 s) le ripetizioni scendono: ~36 dB a fondo scala, ~18 dB a metà.
    {
        const double off = wetRms(aL, dry, 24000, 52800), full = wetRms(bL, dry, 24000, 52800), half = wetRms(cL, dry, 24000, 52800);
        printf("       ripetizioni suonando: spento %.1f dBFS, duck 100%% %.1f, duck 50%% %.1f\n", off, full, half);
        CHECK(off - full > 30.0 && off - full < 40.0, "duck 100%%: ripetizioni abbassate di %.1f dB mentre si suona", off - full);
        CHECK(off - half > 12.0 && off - half < 24.0, "duck 50%%: ripetizioni abbassate di %.1f dB", off - half);
    }
    // 2) Smettendo di suonare le ripetizioni tornano (il feedback non viene intaccato): dopo 2,5 s il resto è identico.
    {
        const double offTail = wetRms(aL, dry, 57600 + 24000, 57600 + 48000);
        const double offLate = wetRms(aL, dry, 57600 + 48000, 57600 + 72000), fullLate = wetRms(bL, dry, 57600 + 48000, 57600 + 72000);
        printf("       dopo l'ultima nota (1…1,5 s): spento %.1f dBFS, duck 100%% %.1f dBFS\n", offLate, fullLate);
        CHECK(std::fabs(offLate - fullLate) < 3.0, "a nota finita (recupero 300 ms) le ripetizioni sono tornate entro 3 dB un secondo dopo (scarto %.1f dB)", std::fabs(offLate - fullLate));
        std::vector<float> d(N - 57600 - 100000); for (size_t i = 0; i < d.size(); ++i) d[i] = bL[57600 + 100000 + i] - aL[57600 + 100000 + i];
        const double diff = rmsDb(d.data(), static_cast<int>(d.size()));
        CHECK(diff < offTail - 40.0, "code identiche con e senza ducking dopo il recupero (scarto %.1f dB sotto le ripetizioni)", offTail - diff);
    }
    // 3) Una nota breve: l'eco che arriva presto è abbassato, quello che arriva tardi torna (recupero 300 ms).
    {
        auto burst = [&](std::vector<float>& L, std::vector<float>& R) {
            L = sine(220.0f, dbToGain(-12.0f), N); for (int i = 4800; i < N; ++i) L[i] = 0.0f; R = L; // 100 ms
        };
        std::vector<float> e0L, e0R, e1L, e1R, f0L, f0R, f1L, f1R;
        burst(e0L, e0R); run(StereoDelay::kDigital, 200, 0.0f, 0.0f, 300, e0L, e0R);
        burst(e1L, e1R); run(StereoDelay::kDigital, 200, 0.0f, 1.0f, 300, e1L, e1R);
        burst(f0L, f0R); run(StereoDelay::kDigital, 900, 0.0f, 0.0f, 300, f0L, f0R);
        burst(f1L, f1R); run(StereoDelay::kDigital, 900, 0.0f, 1.0f, 300, f1L, f1R);
        const double early = peak(e1L, 9600, 14400) / peak(e0L, 9600, 14400);   // eco a 200 ms (100 ms dopo la nota)
        const double late = peak(f1L, 43200, 48000) / peak(f0L, 43200, 48000);  // eco a 900 ms
        printf("       eco a 200 ms: %.1f dB; eco a 900 ms: %.1f dB (rispetto a senza ducking)\n", 20 * std::log10(early), 20 * std::log10(late));
        CHECK(early < 0.1, "eco ravvicinato (100 ms dopo la nota): abbassato di oltre 20 dB");
        CHECK(late > 0.7, "eco tardivo (800 ms dopo la nota, recupero 300 ms): torna entro 3 dB (%.1f dB)", 20 * std::log10(late));
    }
    // 4) Tempo di recupero: più lungo = eco più basso alla stessa distanza.
    {
        auto echoAt = [&](float relMs) {
            std::vector<float> L = sine(220.0f, dbToGain(-12.0f), N), R; for (int i = 4800; i < N; ++i) L[i] = 0.0f; R = L;
            run(StereoDelay::kDigital, 500, 0.0f, 1.0f, relMs, L, R);
            return peak(L, 28800, 33600);
        };
        const float a = echoAt(150.0f), b = echoAt(600.0f), c = echoAt(1500.0f);
        CHECK(a > b && b > c, "recupero 150 / 600 / 1500 ms: eco a 500 ms sempre più basso (%.3f > %.3f > %.3f)", a, b, c);
    }
    // 5) Ducking spento = nessun effetto; blocchi di qualsiasi dimensione danno lo stesso risultato.
    {
        std::vector<float> xL, xR, yL, yR, zL, zR;
        playing(xL, xR); run(StereoDelay::kAnalog, 333, 0.5f, 0.0f, 300, xL, xR);
        playing(yL, yR); { StereoDelay d; d.prepare(kFs); d.setParams(StereoDelay::kAnalog, 333, 0.5f, 1.0f, 1.0f, 0.0f, false, false, 0, 0.0f);
            for (int o = 0; o < N; o += 128) d.process(yL.data() + o, yR.data() + o, 128, 1.0f, 1.0f); }
        double m = 0; for (int i = 0; i < N; ++i) m = std::max<double>(m, std::fabs(xL[i] - yL[i]));
        CHECK(m < 1.0e-4, "ducking a 0: uscita identica a prima (tolleranza -80 dB: l'aritmetica float cambia da una CPU all'altra) (scarto massimo %.1e)", m);
        playing(zL, zR); run(StereoDelay::kDigital, 250, 0.5f, 0.7f, 300, zL, zR, 128);
        playing(yL, yR); run(StereoDelay::kDigital, 250, 0.5f, 0.7f, 300, yL, yR, 1);
        double m2 = 0; for (int i = 0; i < N; ++i) m2 = std::max<double>(m2, std::fabs(zL[i] - yL[i]));
        CHECK(m2 < 1.0e-5, "blocchi da 128 e da 1 campione: stesso risultato (scarto %.1e)", m2);
    }
    // 6) Vale per tutti i modelli (reverse compreso), ping-pong incluso, e resta stabile.
    for (int m = 0; m < StereoDelay::kNumModels; ++m) {
        std::vector<float> oL, oR, dL, dR; playing(oL, oR); playing(dL, dR);
        run(m, 300, 0.6f, 0.0f, 300, oL, oR, 128, m == 1);
        run(m, 300, 0.6f, 1.0f, 300, dL, dR, 128, m == 1);
        const double off = wetRms(oL, dry, 24000, 52800), on = wetRms(dL, dry, 24000, 52800);
        CHECK(finiteAll(dL) && finiteAll(dR) && on < off - 15.0, "modello %d: ripetizioni abbassate di %.1f dB suonando, uscita finita", m, off - on);
    }
    {   // rumore forte e ducking al massimo: niente NaN, niente picchi
        auto L = noise(48000 * 6, 0.7f, 3), R = L;
        run(StereoDelay::kTape, 420, 0.95f, 1.0f, 100, L, R);
        CHECK(finiteAll(L) && peak(L) < 8.0f, "rumore + ducking 100%% + feedback 95%%: stabile (picco %.2f)", peak(L));
    }
}

static void testCompressor() {
    printf("\n[Compressore]\n");
    Compressor::Settings s; s.thresholdDb = -20; s.ratio = 4; s.kneeDb = 0; s.attackMs = 1; s.releaseMs = 800; s.scHpfHz = 0; s.mix = 1;
    double worst = 0;
    for (float lvl : {-40.f, -30.f, -20.f, -10.f, -3.f}) {
        Compressor c; c.prepare(kFs); c.setAdvanced(s);
        auto x = sine(1000, dbToGain(lvl), 48000);
        blocks(x, [&](float* b, int n) { c.process(b, n); });
        const double out = 20 * std::log10(peak(x, 36000));
        const double expected = lvl > -20 ? -20 + (lvl + 20) / 4.0 : lvl;
        worst = std::max(worst, std::fabs(out - expected));
    }
    CHECK(worst < 0.6, "curva statica 4:1 a -20 dB: errore massimo %.2f dB", worst);

    s.kneeDb = 12; double prev = 1e9; bool mono = true;
    for (float lvl = -40; lvl <= 0; lvl += 2) { // ginocchio morbido: curva continua e crescente
        Compressor c; c.prepare(kFs); c.setAdvanced(s);
        auto x = sine(1000, dbToGain(lvl), 24000);
        blocks(x, [&](float* b, int n) { c.process(b, n); });
        const double out = 20 * std::log10(peak(x, 18000));
        if (prev < 1e8 && out <= prev) mono = false;
        prev = out;
    }
    CHECK(mono, "ginocchio morbido: uscita monotona crescente");

    // attacco: con 10 ms la riduzione arriva al ~63% del target in ~10 ms
    {
        Compressor c; c.prepare(kFs); s.kneeDb = 0; s.attackMs = 10; c.setAdvanced(s);
        std::vector<float> x(4800, 0.0f); for (int i = 0; i < 4800; ++i) x[i] = (i & 1) ? 0.5f : -0.5f; // -6 dBFS
        std::vector<float> gr;
        blocks(x, [&](float* b, int n) { c.process(b, n); gr.push_back(c.gainReductionDb()); }, 48);
        const double target = (14.0 * 0.75); // (-6 - -20) * (1 - 1/4)
        const double at10 = gr[9]; // dopo 10 blocchi da 1 ms
        CHECK(at10 > 0.5 * target && at10 < 0.75 * target, "attacco 10 ms: GR a 10 ms = %.1f dB (target %.1f)", at10, target);
    }
    // modalità semplice: più sustain = più compressione
    double grPrev = -1; bool inc = true;
    for (float su : {0.0f, 0.25f, 0.5f, 0.75f, 1.0f}) {
        Compressor c; c.prepare(kFs); c.setSimple(su, 0.0f, 1.0f);
        auto x = sine(220, dbToGain(-12), 24000);
        blocks(x, [&](float* b, int n) { c.process(b, n); });
        const double g = c.gainReductionDb();
        if (g <= grPrev) inc = false;
        grPrev = g;
    }
    CHECK(inc, "Semplice: riduzione crescente con il Sustain (max %.1f dB)", grPrev);
    {
        Compressor c; c.prepare(kFs); c.setSimple(0.5f, 0.0f, 0.5f);
        auto x = sine(220, dbToGain(-12), 24000);
        blocks(x, [&](float* b, int n) { c.process(b, n); });
        CHECK(finiteAll(x), "Semplice con blend 50%%: uscita finita");
    }
}

static void testDComp() {
    printf("\n[dComp]\n");
    auto run = [](DComp& c, std::vector<float>& x, std::vector<float>* gr = nullptr) {
        for (size_t i = 0; i + 48 <= x.size(); i += 48) { c.process(&x[i], 48); if (gr) gr->push_back(c.gainReductionDb()); }
    };
    // più Sustain = più compressione
    double prev = -1; bool inc = true;
    for (float su : {0.0f, 0.25f, 0.5f, 0.75f, 1.0f}) {
        DComp c; c.prepare(kFs); c.set(su, 0.0f, 1.0f);
        auto x = sine(220, dbToGain(-12), 24000);
        run(c, x);
        const double g = c.gainReductionDb();
        if (g <= prev) inc = false;
        prev = g;
    }
    CHECK(inc, "riduzione crescente con il Sustain (max %.1f dB)", prev);
    // casi estremi: sempre finito e limitato
    {
        bool ok = true; float mx = 0;
        for (float su : {0.0f, 1.0f}) for (float lv : {-12.0f, 12.0f}) for (float bl : {0.0f, 1.0f}) {
            DComp c; c.prepare(kFs); c.set(su, lv, bl);
            auto x = noise(48000, 1.0f, 5);
            for (size_t i = 0; i < 24000; ++i) x[i] = (i / 200) % 2 ? 1.0f : -1.0f; // onde quadre al massimo
            run(c, x);
            for (float v : x) { if (!std::isfinite(v)) ok = false; mx = std::max(mx, std::fabs(v)); }
        }
        CHECK(ok && mx < 8.0f, "ingressi al massimo, Level ±12 dB, blend 0/1: uscita finita (picco %.2f)", mx);
    }
    // la botta della pennata passa: dopo 3 ms la riduzione è ancora lontana dal regime, più che nel semplice
    {
        auto onset = [&](bool d) {
            std::vector<float> x(48 * 600, 0.0f);
            const auto s = sine(220, dbToGain(-10), 48 * 500);
            for (int i = 0; i < 48 * 500; ++i) x[48 * 20 + i] = s[i];
            std::vector<float> gr;
            if (d) { DComp c; c.prepare(kFs); c.set(0.8f, 0.0f, 1.0f); run(c, x, &gr); }
            else { Compressor c; c.prepare(kFs); c.setSimple(0.8f, 0.0f, 1.0f); blocks(x, [&](float* b, int n) { c.process(b, n); gr.push_back(c.gainReductionDb()); }, 48); }
            return gr[22] / gr[400]; // 3° millisecondo dopo l'attacco / regime
        };
        const double d = onset(true), s = onset(false);
        CHECK(d < 0.5 && d < s - 0.1, "botta: a 3 ms dComp ha il %.0f%% della riduzione (semplice %.0f%%)", 100 * d, 100 * s);
    }
    // rilascio a due velocità
    {
        DComp c; c.prepare(kFs); c.set(0.8f, 0.0f, 1.0f);
        std::vector<float> x(48 * 2000, 0.0f);
        const auto s = sine(220, dbToGain(-10), 19200); // 0,4 s
        for (int i = 0; i < 19200; ++i) x[i] = s[i];
        std::vector<float> gr;
        run(c, x, &gr);
        const double g0 = gr[399], g50 = gr[399 + 50], g400 = gr[399 + 400], g1200 = gr[399 + 1200];
        CHECK(g50 / g0 > 0.45 && g50 / g0 < 0.85, "rilascio: dopo 50 ms resta il %.0f%% (rapido, ma non tutto)", 100 * g50 / g0);
        CHECK(g400 / g0 > 0.12 && g400 / g0 < 0.5, "rilascio: dopo 400 ms resta il %.0f%% (coda lenta)", 100 * g400 / g0);
        CHECK(g1200 / g0 < 0.12, "rilascio: dopo 1,2 s resta il %.0f%%", 100 * g1200 / g0);
    }
    // saturazione: cresce con la compressione ma resta discreta
    {
        auto thd = [&](float su) {
            DComp c; c.prepare(kFs); c.set(su, 0.0f, 1.0f);
            auto x = sine(220, dbToGain(-12), 48000);
            run(c, x);
            const float* t = x.data() + 24000; // ultimo mezzo secondo
            const double f = goertzelDb(t, 24000, 220), h = std::max(goertzelDb(t, 24000, 440), goertzelDb(t, 24000, 660));
            return h - f;
        };
        const double lo = thd(0.0f), hi = thd(1.0f);
        CHECK(hi > lo + 6.0 && hi < -15.0, "armoniche: %.1f dBc con Sustain 0, %.1f dBc con Sustain 1", lo, hi);
    }
    // la compensazione tiene il volume vicino: Sustain 0 e 1 a -18 dBFS non differiscono troppo
    {
        auto lvl = [&](float su) {
            DComp c; c.prepare(kFs); c.set(su, 0.0f, 1.0f);
            auto x = sine(220, dbToGain(-18), 48000);
            run(c, x);
            return rmsDb(x.data() + 24000, 24000);
        };
        const double a = lvl(0.0f), b = lvl(1.0f);
        CHECK(std::fabs(a - b) < 4.0, "volume a Sustain 0 / 1: %.1f / %.1f dB", a, b);
    }
}

static void testPitchShifter() {
    printf("\n[Pitch shifter +12]\n");
    PitchShifter ps; ps.prepare(kFs, 60.0f); ps.setRatio(2.0f);
    auto x = sine(220, 0.5f, 48000);
    for (auto& v : x) v = ps.process(v);
    int zc = 0; for (int i = 24001; i < 48000; ++i) if ((x[i - 1] < 0) != (x[i] < 0)) ++zc;
    const double hz = zc; // 0.5 s => attraversamenti/s / 2 = zc
    const double f = goertzelDb(x.data() + 8000, 32768, 220);
    CHECK(std::fabs(hz / 440.0 - 1.0) < 0.05 && f < -40, "220 Hz -> %.0f Hz (atteso 440, tolleranza 5%%), residuo a 220 Hz %.0f dB", hz, f);
}

static void testDelay() {
    printf("\n[Delay]\n");
    const int N = 48000 * 2;
    auto run = [&](int model, float ms, float fb, bool pp, bool multi, int pattern, float shim, std::vector<float>& L, std::vector<float>& R) {
        StereoDelay d; d.prepare(kFs);
        d.setParams(model, ms, fb, 1.0f, 1.0f, 0.0f, pp, multi, pattern, shim);
        for (int o = 0; o < static_cast<int>(L.size()); o += 128) {
            const int n = std::min<int>(128, static_cast<int>(L.size()) - o);
            d.process(L.data() + o, R.data() + o, n, 1.0f, 1.0f);
        }
    };
    {   // digitale, impulso: primo eco a 250 ms
        std::vector<float> L(N, 0), R(N, 0); L[0] = R[0] = 1.0f;
        run(StereoDelay::kDigital, 250, 0.0f, false, false, 0, 0, L, R);
        int at = 1; for (int i = 1; i < N; ++i) if (std::fabs(L[i]) > std::fabs(L[at])) at = i;
        CHECK(std::abs(at - 12000) <= 3, "eco digitale a 250 ms: campione %d (atteso 12000)", at);
    }
    {   // multi-testina 1/3 + 2/3 + 1 su 600 ms
        std::vector<float> L(N, 0), R(N, 0); L[0] = R[0] = 1.0f;
        run(StereoDelay::kDigital, 600, 0.0f, false, true, 0, 0, L, R);
        auto near = [&](int c) { float p = 0; for (int i = c - 4; i <= c + 4; ++i) p = std::max(p, std::fabs(L[i])); return p; };
        CHECK(near(9600) > 0.3f && near(19200) > 0.3f && near(28800) > 0.3f, "multi-testina: echi a 200/400/600 ms");
    }
    {   // ping-pong: 1° eco a sinistra, 2° a destra
        std::vector<float> L(N, 0), R(N, 0); L[0] = R[0] = 1.0f;
        run(StereoDelay::kDigital, 300, 0.7f, true, false, 0, 0, L, R);
        auto pk = [&](std::vector<float>& v, int c) { float p = 0; for (int i = c - 4; i <= c + 4; ++i) p = std::max(p, std::fabs(v[i])); return p; };
        CHECK(pk(L, 14400) > 0.3f && pk(R, 14400) < 0.01f && pk(R, 28800) > 0.2f && pk(L, 28800) < 0.01f,
              "ping-pong: L a 300 ms, R a 600 ms");
    }
    for (int m = 0; m < StereoDelay::kNumModels; ++m) {  // stabilità a feedback massimo + shimmer
        auto L = noise(48000 * 12, 0.5f), R = L;
        for (int i = 48000; i < static_cast<int>(L.size()); ++i) L[i] = R[i] = 0; // 1 s di rumore poi silenzio
        run(m, 420, 0.95f, m == 1, m == 2, 4, 1.0f, L, R);
        CHECK(finiteAll(L) && finiteAll(R) && peak(L) < 8.0f, "modello %d con fb 95%% + shimmer: stabile (picco %.2f)", m, peak(L));
    }
    {   // reverse: produce audio, niente click enormi. Si misura il bagnato, non la somma: 330 Hz in 400 ms sono 132 periodi
        // interi, e con la fase delle finestre esatta (7z20) il rovescio si somma al pulito sempre nella stessa fase.
        const auto x = sine(330, 0.5f, N);
        auto L = x, R = L;
        run(StereoDelay::kReverse, 400, 0.3f, false, false, 0, 0, L, R);
        std::vector<float> wet(N); for (int i = 0; i < N; ++i) wet[i] = L[i] - x[i];
        CHECK(finiteAll(L) && peak(wet, 24000) > 0.3f && peak(L) < 3.0f, "reverse: bagnato presente (picco %.2f) e uscita limitata (picco %.2f)",
              peak(wet, 24000), peak(L));
    }
}

// --------------------------------------------------------------------------------------- delay hold (7z20)

/// Accordo di Sol tenuto (G3 B3 D4, 8 armoniche leggermente inarmoniche, picco ~ -12 dBFS) per `sec` secondi, muto da `until`.
static std::vector<float> holdChord(float sec, float until = 1.0e9f) {
    const int n = static_cast<int>(sec * kFs);
    std::vector<float> x(n, 0.0f);
    const double f0[3] = {196.0, 246.94, 293.66};
    for (int i = 0; i < n; ++i) {
        const double t = i / double(kFs);
        if (t >= until) break;
        double v = 0;
        for (int s = 0; s < 3; ++s)
            for (int k = 1; k <= 8; ++k) v += std::sin(2 * M_PI * f0[s] * k * (1 + 0.0004 * k * k) * t + 0.7 * k + s) / k;
        x[i] = static_cast<float>(0.25 / 4.5 * v * std::min(1.0, t / 0.005));
    }
    return x;
}

/// Il delay a blocchi di `bs`, spezzati agli istanti di `cuts` (così un evento cade allo stesso campione con qualunque
/// dimensione di blocco); `ctl` imposta hold e parametri all'inizio di ogni blocco, come il motore. Ritorna il bagnato.
static void holdProcess(StereoDelay& d, const std::vector<float>& in, std::vector<float>& wetL, std::vector<float>& wetR,
                        std::vector<int> cuts, int bs, const std::function<void(StereoDelay&, int)>& ctl) {
    const int N = static_cast<int>(in.size());
    std::vector<float> L = in, R = in;
    std::sort(cuts.begin(), cuts.end());
    size_t c = 0;
    for (int o = 0; o < N;) {
        int n = std::min(bs, N - o);
        while (c < cuts.size() && cuts[c] <= o) ++c;
        if (c < cuts.size() && cuts[c] < o + n) n = cuts[c] - o;
        ctl(d, o);
        d.process(L.data() + o, R.data() + o, n, 1.0f, 1.0f);
        o += n;
    }
    wetL.resize(N); wetR.resize(N);
    for (int i = 0; i < N; ++i) { wetL[i] = L[i] - in[i]; wetR[i] = R[i] - in[i]; }
}

/// Passa-alto RBJ a 3 kHz (energia degli acuti).
static std::vector<float> hpf3k(const std::vector<float>& x) {
    const double w0 = 2 * M_PI * 3000.0 / kFs, al = std::sin(w0) / (2 * 0.7071), cw = std::cos(w0), a0 = 1 + al;
    const double b0 = (1 + cw) / 2 / a0, b1 = -(1 + cw) / a0, b2 = b0, a1 = -2 * cw / a0, a2 = (1 - al) / a0;
    std::vector<float> y(x.size()); double x1 = 0, x2 = 0, y1 = 0, y2 = 0;
    for (size_t i = 0; i < x.size(); ++i) { const double v = b0 * x[i] + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2; x2 = x1; x1 = x[i]; y2 = y1; y1 = v; y[i] = float(v); }
    return y;
}

/// Picco della differenza seconda in [a, b) rispetto al suo 99,9° percentile (dB): un click spicca di 15-20 dB.
static double clickCrestDb(const std::vector<float>& w, int a, int b) {
    std::vector<double> d2;
    for (int i = std::max(a, 2); i < b; ++i) d2.push_back(std::fabs(double(w[i]) - 2.0 * w[i - 1] + w[i - 2]));
    std::vector<double> q = d2;
    const size_t k = static_cast<size_t>(q.size() * 0.999);
    std::nth_element(q.begin(), q.begin() + k, q.end());
    return 20 * std::log10(*std::max_element(d2.begin(), d2.end()) / (q[k] + 1e-20));
}

static void testDelayHold() {
    printf("\n[Delay: hold]\n");
    const float ms = 437.3f;                       // 20 990,4 campioni: frazionario apposta
    const int eng = static_cast<int>(2 * kFs);     // hold dopo 2 s (l'accordo suona ancora)
    struct Cfg { const char* name; int model; float tone, mod; bool pp, multi; };
    const Cfg cfgs[] = {
        {"digitale, tono max", StereoDelay::kDigital, 1.0f, 0.0f, false, false},
        {"digitale, mod 30%", StereoDelay::kDigital, 0.5f, 0.3f, false, false},
        {"analogico", StereoDelay::kAnalog, 0.5f, 0.3f, false, false},
        {"nastro", StereoDelay::kTape, 0.5f, 0.3f, false, false},
        {"reverse", StereoDelay::kReverse, 0.5f, 0.0f, false, false},
        {"ping-pong", StereoDelay::kDigital, 0.5f, 0.3f, true, false},
        {"nastro, 4 testine", StereoDelay::kTape, 0.5f, 0.3f, false, true},
    };
    // 1) Il loop non si consuma: 60 s di hold, livello e acuti del primo e dell'ultimo giro.
    for (const Cfg& c : cfgs) {
        const auto in = holdChord(62.0f, 3.0f);
        StereoDelay d; d.prepare(kFs);
        std::vector<float> wl, wr;
        float loop = 0.0f;
        holdProcess(d, in, wl, wr, {eng}, 128, [&](StereoDelay& x, int o) {
            x.setHold(o >= eng, true);
            x.setParams(c.model, ms, 0.4f, 1.0f, c.tone, c.mod, c.pp, c.multi, 4, 0.0f);
            if (o >= eng) loop = x.holdLoopSamples();
        });
        const int P = static_cast<int>(std::lround(loop));
        // ping-pong: il loop passa da L a R a ogni giro (il rimbalzo continua), quindi si misura su due giri
        const int W = c.pp ? 2 * P : P;
        const int a = eng + 3 * P, b = static_cast<int>(in.size()) - W;
        double worst = 0, worstHf = 0;
        for (const auto* w : {&wl, &wr}) {
            if (w == &wr && !c.pp) continue;
            const auto h = hpf3k(*w);
            worst = std::max(worst, std::fabs(rmsDb(w->data() + b, W) - rmsDb(w->data() + a, W)));
            worstHf = std::max(worstHf, std::fabs(rmsDb(h.data() + b, W) - rmsDb(h.data() + a, W)));
        }
        CHECK(P == 20990 && worst < 0.1 && worstHf < 0.3 && finiteAll(wl) && finiteAll(wr),
              "%-18s loop %d campioni; in 60 s livello %.3f dB, acuti oltre 3 kHz %.3f dB", c.name, P, worst, worstHf);
        // 2) Niente click: né al giunto (passa in uscita un giro dopo l'aggancio) né nel resto del loop. Un click spicca di
        //    15-20 dB; il wow/flutter del nastro da solo arriva a ~5 dB anche senza hold.
        CHECK(clickCrestDb(wl, eng + P - 2400, eng + 3 * P) < 6.0 && clickCrestDb(wl, b - 2 * P, b) < 6.0,
              "%-18s nessun click all'aggancio e al giunto (cresta %.1f dB; nel loop %.1f dB)", c.name,
              clickCrestDb(wl, eng + P - 2400, eng + 3 * P), clickCrestDb(wl, b - 2 * P, b));
    }
    // 3) Digitale senza modulazione: a riposo la copia è esatta, l'uscita si ripete identica a ogni giro.
    {
        const auto in = holdChord(12.0f, 3.0f);
        StereoDelay d; d.prepare(kFs);
        std::vector<float> wl, wr;
        holdProcess(d, in, wl, wr, {eng}, 128, [&](StereoDelay& x, int o) {
            x.setHold(o >= eng, true);
            x.setParams(StereoDelay::kDigital, ms, 0.4f, 1.0f, 1.0f, 0.0f, false, false, 0, 0.0f);
        });
        const int P = 20990, N = static_cast<int>(in.size());
        double m = 0; for (int i = N - 2 * P; i < N; ++i) m = std::max(m, std::fabs(double(wl[i]) - wl[i - P]));
        CHECK(m == 0.0, "copia esatta: ogni giro identico bit per bit al precedente (scarto massimo %.1e)", m);
    }
    // 4) Rilascio: nessuno scatto, poi il loop cala con le Ripetizioni (40 %% ≈ -8 dB a giro); lo stato passa da 1 a 2 a 0.
    {
        const auto in = holdChord(16.0f, 3.0f);
        const int rel = static_cast<int>(10 * kFs);
        StereoDelay d; d.prepare(kFs);
        std::vector<float> wl, wr;
        int st0 = -1, st1 = -1, st2 = -1, st3 = -1;
        holdProcess(d, in, wl, wr, {eng, rel, rel + 480, rel + 4800}, 128, [&](StereoDelay& x, int o) {
            if (o == eng - 128 * 4) st0 = x.holdState();
            x.setHold(o >= eng && o < rel, true);
            x.setParams(StereoDelay::kDigital, ms, 0.4f, 1.0f, 0.5f, 0.0f, false, false, 0, 0.0f);
            if (o == rel - 128 * 8) st1 = x.holdState();
            if (o == rel + 480) st2 = x.holdState();
            if (o == rel + 4800) st3 = x.holdState();
        });
        const int P = 20990;
        const double held = rmsDb(wl.data() + rel - P, P), after = rmsDb(wl.data() + rel + P + 2000, P - 4000);
        CHECK(st0 == 0 && st1 == 1 && st2 == 2 && st3 == 0, "stato dell'hold: %d prima, %d tenuto, %d in rilascio, %d dopo", st0, st1, st2, st3);
        CHECK(clickCrestDb(wl, rel - 2400, rel + 9600) < 3.0, "rilascio senza scatti (cresta %.1f dB)", clickCrestDb(wl, rel - 2400, rel + 9600));
        CHECK(held - after > 5.0 && held - after < 12.0, "dopo il rilascio il loop cala con le Ripetizioni: %.1f dB al primo giro", held - after);
    }
    // 5) Tempo elastico (come il TimeFactor): 437,3 -> 300 ms durante l'hold, il loop si assesta esatto e resta intero.
    //    Tempo fermo: il loop resta lungo com'era.
    for (int elastic = 0; elastic < 2; ++elastic) {
        const auto in = holdChord(40.0f, 3.0f);
        StereoDelay d; d.prepare(kFs);
        std::vector<float> wl, wr;
        float loopAt8 = 0, loopEnd = 0;
        holdProcess(d, in, wl, wr, {eng}, 128, [&](StereoDelay& x, int o) {
            x.setHold(o >= eng, elastic == 1);
            x.setParams(StereoDelay::kDigital, o < 4 * kFs ? ms : 300.0f, 0.4f, 1.0f, 1.0f, 0.0f, false, false, 0, 0.0f);
            if (o / 128 == static_cast<int>(8 * kFs) / 128) loopAt8 = x.holdLoopSamples();
            loopEnd = x.holdLoopSamples();
        });
        if (elastic) {
            const int P = 14400, a = static_cast<int>(10 * kFs), b = static_cast<int>(in.size()) - P;
            const double drift = std::fabs(rmsDb(wl.data() + b, P) - rmsDb(wl.data() + a, P));
            double m = 0; for (int i = b; i < b + P; ++i) m = std::max(m, std::fabs(double(wl[i]) - wl[i - P]));
            CHECK(loopAt8 == 14400.0f && loopEnd == 14400.0f && drift < 0.05 && m == 0.0,
                  "tempo elastico 437,3 -> 300 ms: loop di %.4f campioni, poi stabile (%.3f dB in 30 s, giri identici: %s)", loopEnd, drift, m == 0.0 ? "sì" : "no");
            CHECK(clickCrestDb(wl, static_cast<int>(3.9 * kFs), static_cast<int>(6 * kFs)) < 6.0,
                  "il loop si piega senza click (cresta %.1f dB)", clickCrestDb(wl, static_cast<int>(3.9 * kFs), static_cast<int>(6 * kFs)));
        } else {
            CHECK(loopAt8 == 20990.0f && loopEnd == 20990.0f, "tempo fermo: il loop resta di %.1f campioni (il tempo nuovo vale dal rilascio)", loopEnd);
        }
    }
    // 6) Ducking sospeso: suonando sopra il loop (ducking 100 %%) il loop non si abbassa.
    {
        std::vector<double> lev;
        for (float until : {3.0f, 20.0f}) {
            const auto in = holdChord(14.0f, until);
            StereoDelay d; d.prepare(kFs);
            std::vector<float> wl, wr;
            holdProcess(d, in, wl, wr, {eng}, 128, [&](StereoDelay& x, int o) {
                x.setHold(o >= eng, true);
                x.setParams(StereoDelay::kDigital, ms, 0.4f, 1.0f, 1.0f, 0.0f, false, false, 0, 0.0f, 1.0f, 400.0f);
            });
            lev.push_back(rmsDb(wl.data() + static_cast<int>(8 * kFs), static_cast<int>(4 * kFs)));
        }
        CHECK(std::fabs(lev[0] - lev[1]) < 0.1, "ducking sospeso durante l'hold: suonando sopra il loop resta a %.2f dB (scarto %.3f dB)", lev[1], std::fabs(lev[0] - lev[1]));
    }
    // 7) Modello, ping-pong e testine arrivano al rilascio: acceso il ping-pong durante l'hold, L e R restano uguali.
    {
        const auto in = holdChord(12.0f, 3.0f);
        const int rel = static_cast<int>(8 * kFs);
        StereoDelay d; d.prepare(kFs);
        std::vector<float> wl, wr;
        holdProcess(d, in, wl, wr, {eng, rel}, 128, [&](StereoDelay& x, int o) {
            x.setHold(o >= eng && o < rel, true);
            x.setParams(StereoDelay::kDigital, ms, 0.4f, 1.0f, 1.0f, 0.0f, o >= 4 * kFs, false, 0, 0.0f);
        });
        double same = 0; for (int i = static_cast<int>(4 * kFs); i < rel; ++i) same = std::max(same, std::fabs(double(wl[i]) - wr[i]));
        double after = 0; for (int i = rel + 2 * 20990; i < rel + 4 * 20990; ++i) after = std::max(after, std::fabs(double(wl[i]) - wr[i]));
        CHECK(same == 0.0 && after > 1e-3, "ping-pong acceso durante l'hold: arriva al rilascio (L = R in hold, poi diversi: %.3f)", after);
    }
    // 8) Blocchi da 128, 89 e 1 campione: stessa uscita (hold, cambio di tempo elastico, rilascio agli stessi istanti).
    {
        const auto in = holdChord(9.0f, 3.0f);
        const int chg = static_cast<int>(4 * kFs), rel = static_cast<int>(6 * kFs);
        std::vector<float> ref;
        double worst = 0;
        for (int bs : {128, 89, 1}) {
            StereoDelay d; d.prepare(kFs);
            std::vector<float> wl, wr;
            holdProcess(d, in, wl, wr, {eng, chg, rel}, bs, [&](StereoDelay& x, int o) {
                x.setHold(o >= eng && o < rel, true);
                x.setParams(StereoDelay::kTape, o < chg ? ms : 350.0f, 0.5f, 0.8f, 0.5f, 0.3f, true, false, 0, 0.0f);
            });
            if (ref.empty()) ref = wl;
            else for (size_t i = 0; i < wl.size(); ++i) worst = std::max(worst, std::fabs(double(wl[i]) - ref[i]));
        }
        CHECK(worst < 1e-6, "blocchi da 128 / 89 / 1 campione: stessa uscita (scarto %.1e)", worst);
    }
    // 9) Stabilità ai valori estremi: Ripetizioni 95 %%, shimmer, ping-pong e testine: il loop non cresce.
    for (int m = 0; m < StereoDelay::kNumModels; ++m) {
        auto in = noise(static_cast<int>(32 * kFs), 0.5f, 9);
        for (size_t i = static_cast<size_t>(kFs); i < in.size(); ++i) in[i] = 0.0f; // 1 s di rumore poi silenzio
        StereoDelay d; d.prepare(kFs);
        std::vector<float> wl, wr;
        const int on = static_cast<int>(0.9 * kFs);
        holdProcess(d, in, wl, wr, {on}, 128, [&](StereoDelay& x, int o) {
            x.setHold(o >= on, true);
            x.setParams(m, 420, 0.95f, 1.0f, 1.0f, 1.0f, m == 1, m == 2, 4, 1.0f);
        });
        // il loop non cresce: picco degli ultimi 4 s rispetto ai primi 4 s dell'hold (dopo l'aggancio)
        const int N = static_cast<int>(in.size()), s4 = static_cast<int>(4 * kFs);
        const float early = std::max(peak(wl, on + static_cast<int>(kFs), on + static_cast<int>(kFs) + s4), peak(wr, on + static_cast<int>(kFs), on + static_cast<int>(kFs) + s4));
        const float late = std::max(peak(wl, N - s4), peak(wr, N - s4));
        CHECK(finiteAll(wl) && finiteAll(wr) && late <= early * 1.02f + 1e-4f && late < 2.0f,
              "modello %d, Ripetizioni 95%% + shimmer, 30 s di hold: stabile (picco %.3f all'inizio, %.3f alla fine)", m, early, late);
    }
}

/// Hold nella catena: rifiuto con il delay spento e silenzioso, loop che continua a delay spento, rilascio e silenzio finale.
static void testDelayHoldChain() {
    using namespace engine;
    printf("\n[Delay: hold nella catena]\n");
    const double fs = 48000;
    {
        ParamStore q; EffectChain c; c.prepare(fs, q);
        q.set(kGateOn, 0); q.set(kDelayOn, 0);
        std::vector<float> x(9600, 0.0f), l(9600), r(9600);
        c.setDelayHold(true, true);
        for (int o = 0; o < 4800; o += 96) c.process(x.data() + o, l.data() + o, r.data() + o, 96, q);
        const int refused = c.delayHoldState.load();
        q.set(kDelayOn, 1); // riacceso con la richiesta ancora alta: niente aggancio a sorpresa
        for (int o = 4800; o < 9600; o += 96) c.process(x.data() + o, l.data() + o, r.data() + o, 96, q);
        const int stillRefused = c.delayHoldState.load();
        c.setDelayHold(false, true);
        c.process(x.data(), l.data(), r.data(), 96, q);
        CHECK(refused == 3 && stillRefused == 3 && c.delayHoldState.load() == 0,
              "delay spento e silenzioso: hold rifiutato (%d), anche riaccendendolo (%d); richiesta tolta: %d", refused, stillRefused, c.delayHoldState.load());
    }
    {
        ParamStore q; EffectChain c; c.prepare(fs, q);
        q.set(kGateOn, 0); q.set(kDelayOn, 1); q.set(kDelayFeedback, 0.4f); q.set(kDelayModel, 0); q.set(kDelayTimeMs, 300.0f);
        q.set(kDelayMix, 0.5f);
        const int N = static_cast<int>(24 * fs);
        std::vector<float> x(N, 0.0f), l(N), r(N);
        for (int i = 0; i < static_cast<int>(1.5 * fs); ++i) x[i] = 0.2f * std::sin(2 * M_PI * 220.0 * i / fs);
        int stOff = -1, stRel = -1, stAfter = -1;
        for (int o = 0; o < N; o += 96) {
            if (o == static_cast<int>(1.2 * fs) / 96 * 96) c.setDelayHold(true, true);
            if (o == static_cast<int>(3 * fs) / 96 * 96) q.set(kDelayOn, 0);           // delay spento: il loop continua
            if (o == static_cast<int>(10 * fs) / 96 * 96) { stOff = c.delayHoldState.load(); c.setDelayHold(false, true); }
            c.process(x.data() + o, l.data() + o, r.data() + o, 96, q);
            if (o == static_cast<int>(10 * fs) / 96 * 96) stRel = c.delayHoldState.load();
            if (o == static_cast<int>(11 * fs) / 96 * 96) stAfter = c.delayHoldState.load();
        }
        const double held = rmsDb(l.data() + static_cast<int>(8 * fs), static_cast<int>(fs));
        const float last = peak(l, N - 4800);
        CHECK(stOff == 1 && held > -40.0, "delay spento durante l'hold: il loop continua (stato %d, %.1f dBFS a 8 s)", stOff, held);
        CHECK(stRel == 2 && stAfter == 0 && last < 1e-6f, "rilascio: stato %d poi %d, la coda cala e il blocco si ferma (ultimo picco %.1e)", stRel, stAfter, last);
    }
}

static void testReverbs() {
    printf("\n[Riverberi]\n");
    const char* names[] = {"Room", "Hall", "Plate", "Spring", "Shimmer"};
    double levels[ReverbSuite::kNumTypes] = {};
    for (int t = 0; t < ReverbSuite::kNumTypes; ++t) {
        ReverbSuite rv; rv.prepare(kFs, 128);
        rv.setParams(t, 0.5f, 0.5f, 0.5f, 0.0f, 1.0f, 0.5f, 0.0f); // Swell 0: lo Shimmer misurato senza ammorbidire l'attacco
        // 0.5 s di rumore poi silenzio: livello del wet e decadimento
        const int N = 48000 * 8;
        auto L = noise(N, 0.25f, 7); for (int i = 24000; i < N; ++i) L[i] = 0;
        auto in = L; auto R = L;
        for (int o = 0; o < N; o += 128) rv.process(L.data() + o, R.data() + o, 128, 1.0f, 1.0f);
        std::vector<float> wet(N); for (int i = 0; i < N; ++i) wet[i] = L[i] - in[i];
        const double lvl = rmsDb(wet.data() + 4800, 19200) - rmsDb(in.data() + 4800, 19200);
        // RT60 grezzo: tempo per scendere di 30 dB dopo la fine del rumore (x2)
        const double ref = rmsDb(wet.data() + 24000, 2400);
        double rt = -1;
        for (int o = 24000; o + 2400 < N; o += 1200) if (rmsDb(wet.data() + o, 2400) < ref - 30) { rt = 2.0 * (o - 24000) / kFs; break; }
        CHECK(finiteAll(L) && finiteAll(R), "%-7s livello wet %+.1f dB, RT60 stimato %.2f s", names[t], lvl, rt);
        levels[t] = lvl;
    }
    CHECK(std::fabs(levels[ReverbSuite::kShimmer] - levels[ReverbSuite::kHall]) < 1.5, "Shimmer allineato a Hall (%.1f / %.1f dB)",
          levels[ReverbSuite::kShimmer], levels[ReverbSuite::kHall]);
    for (int t = 0; t < ReverbSuite::kNumTypes; ++t) {  // stabilità ai valori estremi
        ReverbSuite rv; rv.prepare(kFs, 128);
        rv.setParams(t, 1.0f, 1.0f, 0.0f, 250.0f, 1.0f, 1.0f);
        const int N = 48000 * 30;
        auto L = noise(N, 0.5f, 3); for (int i = 48000 * 2; i < N; ++i) L[i] = 0;
        auto R = L;
        for (int o = 0; o < N; o += 128) rv.process(L.data() + o, R.data() + o, 128, 1.0f, 1.0f);
        const float late = peak(L, N - 48000);
        CHECK(finiteAll(L) && peak(L) < 6.0f && late < peak(L, 0, 48000 * 3), "%-7s size/decay max + shimmer max, 30 s: stabile (picco %.2f, ultimo s %.3f)",
              names[t], peak(L), late);
    }
}

// ------------------------------------------------------------------------------------------- shimmer

/// Inviluppo RMS (finestre di 2 ms) normalizzato: energia della modulazione fra 4 e 60 Hz (dB). Un pitch shifter a
/// testine con finestre sbagliate "trema" al ritmo dei grani (picchi fra 10 e 40 Hz).
static double envelopeFlutterDb(const std::vector<float>& y, int from, int to) {
    std::vector<double> env;
    for (int o = from; o + 96 <= to; o += 96) { double e = 0; for (int i = 0; i < 96; ++i) e += double(y[o + i]) * y[o + i]; env.push_back(std::sqrt(e / 96)); }
    double m = 0; for (double v : env) m += v; m /= env.size();
    for (double& v : env) v = v / m - 1.0;
    const int M = static_cast<int>(env.size()); double pw = 0;
    for (double f = 4; f <= 60; f += 0.25) {
        double re = 0, im = 0;
        for (int i = 0; i < M; ++i) { re += env[i] * std::cos(2 * M_PI * f * i / 500.0); im += env[i] * std::sin(2 * M_PI * f * i / 500.0); }
        pw += (re * re + im * im) / (double(M) * M);
    }
    return 10 * std::log10(pw + 1e-20);
}

/// Wet stereo (mono in, ingresso già pronto) dello Shimmer con i controlli dati.
static void shimmerWet(const std::vector<float>& in, std::vector<float>& L, std::vector<float>& R, float size, float decay, float damp,
                       float amount, float swellMs, int interval, float mod, int bs = 128) {
    ReverbSuite rv; rv.prepare(kFs, 128);
    rv.setParams(ReverbSuite::kShimmer, size, decay, damp, 0.0f, 1.0f, amount, swellMs, interval, mod);
    L = in; R = in;
    for (size_t o = 0; o < L.size(); o += bs) rv.process(L.data() + o, R.data() + o, static_cast<int>(std::min<size_t>(bs, L.size() - o)), 1.0f, 1.0f);
    for (size_t i = 0; i < in.size(); ++i) { L[i] -= in[i]; R[i] -= in[i]; }
}

static void testShimmer() {
    printf("\n[Shimmer: pitch shifter e pad]\n");
    const int N = 48000 * 6;
    // ---- pitch shifter da solo ----
    std::vector<float> chord(N);
    for (int i = 0; i < N; ++i) {
        const float t = i / kFs;
        chord[i] = 0.3f * (std::sin(2 * kPi * 330 * t) + 0.6f * std::sin(2 * kPi * 495 * t + 1) + 0.4f * std::sin(2 * kPi * 660 * t + 2));
    }
    std::vector<float> band = noise(N, 1.0f, 11);
    { float lp = 0, hp = 0; for (float& v : band) { lp += 0.25f * (v - lp); hp += 0.03f * (lp - hp); v = lp - hp; } }
    for (int sig = 0; sig < 2; ++sig) {
        const auto& x = sig == 0 ? chord : band;
        GrainShifter g; g.prepare(kFs, 2.0f, 100.0f, 7); g.setGrain(100.0f); g.setRatio(2.0f); g.setAgcTime(200.0f);
        PitchShifter old; old.prepare(kFs, 70.0f); old.setRatio(2.0f);
        std::vector<float> y(N), yo(N); for (int i = 0; i < N; ++i) { y[i] = g.process(x[i]); yo[i] = old.process(x[i]); }
        const double fl = envelopeFlutterDb(y, 48000, N), flOld = envelopeFlutterDb(yo, 48000, N);
        double ex = 0, ey = 0; for (int i = 48000; i < N; ++i) { ex += double(x[i]) * x[i]; ey += double(y[i]) * y[i]; }
        const double gain = 10 * std::log10(ey / ex);
        CHECK(fl < flOld - 8.0 && fl < (sig == 0 ? -35.0 : -25.0), "%s: niente tremolio a ritmo di grano (%.1f dB; shifter del delay %.1f dB)",
              sig == 0 ? "accordo tenuto" : "rumore a banda", fl, flOld);
        CHECK(std::fabs(gain) < 1.0, "%s: potenza conservata (%+.2f dB)", sig == 0 ? "accordo tenuto" : "rumore a banda", gain);
    }
    {   // intonazione: +12, +19, -12 (il seno trasposto domina tutto il resto)
        const float ratios[3] = {2.0f, std::exp2(19.0f / 12.0f), 0.5f};
        for (float r : ratios) {
            auto x = sine(440, 0.4f, N);
            GrainShifter g; g.prepare(kFs, 3.0f, 100.0f, 3); g.setGrain(100.0f); g.setRatio(r);
            std::vector<float> y(N); for (int i = 0; i < N; ++i) y[i] = g.process(x[i]);
            const double want = goertzelDb(y.data() + 96000, 65536, 440.0 * r);
            double other = -200; for (double f : {440.0, 440.0 * r * 0.5, 440.0 * r * 1.5, 440.0 * r * 2.0}) if (std::fabs(f - 440.0 * r) > 10) other = std::max(other, goertzelDb(y.data() + 96000, 65536, f));
            CHECK(want > other + 30.0, "rapporto %.3f: %.0f Hz %.1f dB, altre righe al massimo %.1f dB", r, 440.0 * r, want, other);
        }
    }
    // ---- riverbero ----
    std::vector<float> L, R;
    {   // l'ottava nasce dentro la coda e cresce con Shimmer; senza shimmer non c'è
        std::vector<float> x(N, 0.0f); for (int i = 0; i < 24000; ++i) x[i] = 0.3f * std::sin(2 * kPi * 440 * i / kFs);
        double oct[3]; const float amt[3] = {0.0f, 0.5f, 1.0f};
        for (int k = 0; k < 3; ++k) {
            shimmerWet(x, L, R, 0.7f, 0.7f, 0.4f, amt[k], 0.0f, 0, 0.3f);
            oct[k] = goertzelDb(L.data() + 72000, 48000, 880) - goertzelDb(L.data() + 72000, 48000, 440);
        }
        printf("       ottava rispetto alla fondamentale a 1,5…2,5 s: Shimmer 0 / 50 / 100 %%: %+.1f / %+.1f / %+.1f dB\n", oct[0], oct[1], oct[2]);
        CHECK(oct[0] < -40.0 && oct[1] > -15.0 && oct[2] > oct[1] + 3.0, "ottava solo con lo shimmer, e cresce con la quantità");
        // primi 30 ms: niente (la prima linea è più lunga, l'ingresso è diffuso), niente ottava subito
        double e30 = 0, ein = 0; for (int i = 0; i < 1440; ++i) e30 += double(L[i]) * L[i];
        for (int i = 0; i < 24000; ++i) ein += double(x[i]) * x[i];
        CHECK(10 * std::log10(e30 / 1440 / (ein / 24000) + 1e-20) < -40.0, "nessun eco netto nei primi 30 ms");
    }
    {   // lo shimmer non allunga e non accorcia troppo la coda (la rete conserva l'energia)
        auto x = noise(N * 2, 0.25f, 5); for (int i = 24000; i < N * 2; ++i) x[i] = 0;
        auto rt = [&](float amt) {
            shimmerWet(x, L, R, 0.5f, 0.5f, 0.5f, amt, 0.0f, 0, 0.3f);
            std::vector<double> e(L.size() + 1, 0.0); for (int i = static_cast<int>(L.size()) - 1; i >= 24000; --i) e[i] = e[i + 1] + double(L[i]) * L[i];
            double t5 = -1, t35 = -1;
            for (size_t i = 24000; i < L.size(); ++i) { const double d = 10 * std::log10(e[i] / e[24000] + 1e-30); if (t5 < 0 && d < -5) t5 = i / kFs; if (d < -35) { t35 = i / kFs; break; } }
            return 2.0 * (t35 - t5);
        };
        const double r0 = rt(0.0f), r1 = rt(1.0f);
        CHECK(r1 > 0.6 * r0 && r1 < 1.25 * r0, "RT60 senza / con shimmer al massimo: %.2f / %.2f s", r0, r1);
    }
    {   // Swell: l'attacco della pennata (picco 4 volte la nota, 40 ms) non entra nel riverbero, la nota tenuta sì
        std::vector<float> x(48000 * 5, 0.0f);
        for (size_t i = 0; i < x.size(); ++i) {
            const float t = i / kFs;
            x[i] = 0.15f * (1.0f + 3.0f * std::exp(-t / 0.04f)) * (std::sin(2 * kPi * 196 * t) + 0.5f * std::sin(2 * kPi * 392 * t));
        }
        auto band = [&](const std::vector<float>& w, double a, double b) { double e = 0; const int i0 = int(a * kFs), i1 = int(b * kFs); for (int i = i0; i < i1; ++i) e += double(w[i]) * w[i]; return 10 * std::log10(e / (i1 - i0) + 1e-30); };
        shimmerWet(x, L, R, 0.7f, 0.7f, 0.4f, 0.5f, 0.0f, 0, 0.3f);
        const double a0 = band(L, 0.05, 0.25), s0 = band(L, 3.5, 5.0);
        shimmerWet(x, L, R, 0.7f, 0.7f, 0.4f, 0.5f, 900.0f, 0, 0.3f);
        const double a1 = band(L, 0.05, 0.25), s1 = band(L, 3.5, 5.0);
        printf("       wet 50…250 ms / 3,5…5 s (nota tenuta): Swell 0 %.1f / %.1f dB, Swell 900 ms %.1f / %.1f dB\n", a0, s0, a1, s1);
        CHECK(a1 < a0 - 8.0 && std::fabs(s1 - s0) < 2.5, "Swell: attacco nel riverbero %.1f dB più basso, nota tenuta %+.1f dB", a0 - a1, s1 - s0);
    }
    {   // stereo decorrelato, blocchi diversi = stessa uscita
        auto x = noise(48000 * 2, 0.3f, 9); for (int i = 12000; i < 48000 * 2; ++i) x[i] = 0;
        std::vector<float> a, b, c, d;
        shimmerWet(x, a, b, 0.6f, 0.6f, 0.4f, 0.7f, 250.0f, 0, 0.3f, 128);
        shimmerWet(x, c, d, 0.6f, 0.6f, 0.4f, 0.7f, 250.0f, 0, 0.3f, 89);
        double sl = 0, sr = 0, slr = 0, m = 0;
        for (size_t i = 0; i < a.size(); ++i) { sl += double(a[i]) * a[i]; sr += double(b[i]) * b[i]; slr += double(a[i]) * b[i]; m = std::max<double>(m, std::fabs(a[i] - c[i])); }
        CHECK(std::fabs(slr / std::sqrt(sl * sr)) < 0.2, "L e R decorrelati (%.2f)", slr / std::sqrt(sl * sr));
        CHECK(m < 1.0e-6, "blocchi da 128 e da 89 campioni: stessa uscita (scarto %.1e)", m);
    }
    {   // tutti gli intervalli al massimo, a lungo: stabile e si spegne
        for (int iv = 0; iv < ShimmerReverb::kNumIntervals; ++iv) {
            auto x = noise(48000 * 30, 0.6f, 3 + iv); for (int i = 48000 * 4; i < 48000 * 30; ++i) x[i] = 0;
            shimmerWet(x, L, R, 1.0f, 1.0f, 0.0f, 1.0f, 0.0f, iv, 1.0f);
            const float late = peak(L, 48000 * 29);
            CHECK(finiteAll(L) && finiteAll(R) && peak(L) < 4.0f && late < 0.5f * peak(L, 0, 48000 * 5),
                  "intervallo %d, tutto al massimo, 30 s: stabile (picco %.2f, ultimo s %.3f)", iv, peak(L), late);
        }
    }
    {   // cambiare Size, intervallo e Swell mentre suona: nessun click (salto fra campioni come a parametri fermi)
        auto x = noise(48000 * 6, 0.2f, 21);
        auto maxStep = [&](bool sweep) {
            ReverbSuite rv; rv.prepare(kFs, 128);
            std::vector<float> a = x, b = x; float worst = 0, prev = 0;
            for (size_t o = 0; o < a.size(); o += 128) {
                const float t = static_cast<float>(o) / kFs;
                const float size = sweep ? 0.5f + 0.5f * std::sin(t * 2.0f) : 0.5f;
                const int iv = sweep ? static_cast<int>(t) % 4 : 0;
                rv.setParams(ReverbSuite::kShimmer, size, 0.6f, 0.4f, 0.0f, 1.0f, 0.6f, sweep ? 100.0f * (static_cast<int>(t * 2) % 5) : 0.0f, iv, 0.3f);
                rv.process(a.data() + o, b.data() + o, 128, 1.0f, 1.0f);
                for (size_t i = o; i < o + 128; ++i) { const float w = a[i] - x[i]; if (o > 48000) worst = std::max(worst, std::fabs(w - prev)); prev = w; }
            }
            return worst;
        };
        const float st = maxStep(false), sw = maxStep(true);
        CHECK(sw < 1.5f * st, "Size/intervallo/Swell mossi mentre suona: salto massimo %.4f (fermi %.4f)", sw, st);
    }
}


static void testSpringRealism() {
    printf("\n[Spring: realismo]\n");
    auto ir = [&](float size, float decay, float damp, int bs, std::vector<float>& L, std::vector<float>& R, int N) {
        ReverbSuite rv; rv.prepare(kFs, 128);
        rv.setParams(ReverbSuite::kSpring, size, decay, damp, 0.0f, 1.0f, 0.0f);
        L.assign(N, 0.0f); R.assign(N, 0.0f); L[0] = R[0] = 1.0f;
        for (int o = 0; o < N; o += bs) rv.process(L.data() + o, R.data() + o, std::min(bs, N - o), 1.0f, 1.0f);
        L[0] -= 1.0f; R[0] -= 1.0f;
    };
    std::vector<float> L, R;
    const int N = 48000 * 3;
    ir(0.5f, 0.5f, 0.5f, 128, L, R, N);
    // 1) Chirp: il primo arrivo parte dagli acuti e scende ai bassi (centroide spettrale che cala nel tempo).
    int t0 = 0; while (t0 < N && std::fabs(L[t0]) < 1.0e-3f) ++t0;
    auto centroid = [&](int from) {
        double num = 0, den = 0;
        for (double f = 120.0; f < 9000.0; f *= 1.1) {
            const double a = std::pow(10.0, goertzelDb(L.data() + from, 480, f) / 20.0);
            num += a * a * f; den += a * a;
        }
        return num / den;
    };
    const double c0 = centroid(t0), c1 = centroid(t0 + 960), c2 = centroid(t0 + 1920);
    printf("       primo arrivo a %.1f ms; centroide spettrale +0 / +20 / +40 ms: %.0f / %.0f / %.0f Hz\n", 1000.0 * t0 / kFs, c0, c1, c2);
    CHECK(t0 > 0.020 * kFs && t0 < 0.040 * kFs, "tempo di transito: primo arrivo a %.1f ms (20…40 ms)", 1000.0 * t0 / kFs);
    CHECK(c0 > c1 && c1 > c2 && c2 < 0.5 * c0, "chirp discendente: il centroide cala nel tempo (%.0f -> %.0f -> %.0f Hz)", c0, c1, c2);
    // 2) Niente fila di eco: oltre il primo arrivo nessuna finestra di 5 ms è molto sotto la media dei vicini (±50 ms).
    //    Il vecchio modello aveva click ogni 33 ms con silenzio a -120 dB nel mezzo (buchi di decine di dB).
    {
        std::vector<double> e; for (int a = 0; a + 240 <= 48000; a += 240) { double q = 0; for (int i = 0; i < 240; ++i) q += double(L[a + i]) * L[a + i]; e.push_back(q + 1.0e-30); }
        double worst = 0;
        for (int k = 20; k + 10 < static_cast<int>(e.size()); ++k) {   // da 100 ms
            double m = 0; int c = 0; for (int j = -10; j <= 10; ++j) if (j != 0) { m += e[k + j]; ++c; }
            worst = std::min(worst, 10.0 * std::log10(e[k] / (m / c)));
        }
        printf("       inviluppo 100…1000 ms: buco locale più profondo %.1f dB\n", worst);
        CHECK(worst > -12.0, "niente eco isolati: dopo 100 ms nessun buco locale oltre -12 dB (%.1f dB)", worst);
    }
    // 3) Stereo decorrelato (molle diverse a sinistra e a destra).
    {
        double sl = 0, sr = 0, slr = 0; for (int i = 0; i < N; ++i) { sl += L[i] * L[i]; sr += R[i] * R[i]; slr += L[i] * R[i]; }
        const double corr = slr / std::sqrt(sl * sr + 1e-30);
        CHECK(std::fabs(corr) < 0.3, "L e R decorrelati (correlazione %.2f)", corr);
    }
    // 4) Banda da molla: pochi bassi sotto 80 Hz e quasi niente sopra 8 kHz rispetto alle medie.
    {
        auto bandE = [&](double lo, double hi) { double e = 0; for (double f = lo; f < hi; f *= 1.05) { const double a = std::pow(10.0, goertzelDb(L.data(), 24000, f) / 20.0); e += a * a; } return 10.0 * std::log10(e + 1e-30); };
        const double mid = bandE(400, 800), low = bandE(40, 80), hi = bandE(8000, 16000);
        printf("       banda (0…0,5 s): 40-80 Hz %+.1f, 8-16 kHz %+.1f dB rispetto a 400-800 Hz\n", low - mid, hi - mid);
        CHECK(low < mid - 10.0 && hi < mid - 15.0, "banda: bassi e acuti estremi attenuati (%.1f / %.1f dB)", low - mid, hi - mid);
    }
    // 5) Decadimento: cresce con Decay, in un intervallo plausibile per una molla (0,5…5 s a -60 dB).
    {
        double rt[3]; const float dec[3] = {0.1f, 0.5f, 0.95f};
        for (int k = 0; k < 3; ++k) {
            std::vector<float> a, b; ir(0.5f, dec[k], 0.5f, 128, a, b, 48000 * 10);
            std::vector<double> e(a.size() + 1, 0.0); for (int i = static_cast<int>(a.size()) - 1; i >= 0; --i) e[i] = e[i + 1] + double(a[i]) * a[i];
            double t5 = -1, t35 = -1; for (size_t i = 0; i < a.size(); ++i) { const double d = 10.0 * std::log10(e[i] / e[0]); if (t5 < 0 && d < -5) t5 = i / kFs; if (d < -35) { t35 = i / kFs; break; } }
            rt[k] = 2.0 * (t35 - t5);
        }
        printf("       RT60 a Decay 0,1 / 0,5 / 0,95: %.2f / %.2f / %.2f s\n", rt[0], rt[1], rt[2]);
        CHECK(rt[0] < rt[1] && rt[1] < rt[2] && rt[0] > 0.4 && rt[2] < 5.0, "decadimento crescente con Decay e plausibile (%.2f / %.2f / %.2f s)", rt[0], rt[1], rt[2]);
    }
    // 6) Stessi risultati con blocchi diversi (89 = callback a 44,1 kHz).
    {
        std::vector<float> a, b, c, d; ir(0.4f, 0.6f, 0.3f, 128, a, b, 48000); ir(0.4f, 0.6f, 0.3f, 89, c, d, 48000);
        double m = 0; for (int i = 0; i < 48000; ++i) m = std::max<double>(m, std::fabs(a[i] - c[i]));
        CHECK(m < 1.0e-6, "blocchi da 128 e da 89 campioni: stessa uscita (scarto %.1e)", m);
    }
    // 7) Size cambia il transito (molla più lunga = primo arrivo più tardi).
    {
        std::vector<float> a, b, c, d; ir(0.0f, 0.5f, 0.5f, 128, a, b, 48000); ir(1.0f, 0.5f, 0.5f, 128, c, d, 48000);
        int ta = 0; while (ta < 48000 && std::fabs(a[ta]) < 1.0e-3f) ++ta;
        int tc = 0; while (tc < 48000 && std::fabs(c[tc]) < 1.0e-3f) ++tc;
        CHECK(tc > ta + 0.006 * kFs, "Size: transito %.1f ms (piccola) -> %.1f ms (grande)", 1000.0 * ta / kFs, 1000.0 * tc / kFs);
    }
    // 8) Rumore + parametri estremi, a lungo: finito, limitato.
    {
        std::vector<float> n1 = noise(48000 * 20, 0.8f, 5), n2 = n1;
        ReverbSuite rv; rv.prepare(kFs, 128); rv.setParams(ReverbSuite::kSpring, 1.0f, 1.0f, 0.0f, 0.0f, 1.0f, 0.0f);
        for (size_t o = 0; o < n1.size(); o += 128) rv.process(n1.data() + o, n2.data() + o, 128, 1.0f, 1.0f);
        CHECK(finiteAll(n1) && peak(n1) < 6.0f, "rumore forte, Size/Decay al massimo, 20 s: stabile (picco %.2f)", peak(n1));
    }
}

// ---------------------------------------------------------------------------------------- tremolo

/// Inviluppo (guadagno) di un tremolo applicato a un tono costante: uscita/ingresso a ogni campione (ingresso = 1).
struct TremoloRun { std::vector<float> L, R; };
static TremoloRun runTremolo(int mode, int wave, float rate, float depth, float smooth, float duty, float stereo,
                             float seconds, bool useStereo, int bs = 128, float fs = kFs) {
    Tremolo t; t.prepare(fs);
    t.setParams(mode, wave, rate, depth, smooth, duty, stereo, true);
    const int n = static_cast<int>(seconds * fs);
    TremoloRun r; r.L.assign(n, 1.0f); r.R.assign(n, 1.0f);
    for (int o = 0; o < n; o += bs) {
        const int len = std::min(bs, n - o);
        if (useStereo) t.processStereo(r.L.data() + o, r.R.data() + o, len);
        else t.processMono(r.L.data() + o, len);
    }
    return r;
}

static double fractionAbove(const std::vector<float>& g, float th, int from) {
    int c = 0, total = 0;
    for (size_t i = from; i < g.size(); ++i, ++total) c += g[i] > th ? 1 : 0;
    return total ? static_cast<double>(c) / total : 0.0;
}
static int upCrossings(const std::vector<float>& g, float th, int from) {
    int c = 0;
    for (size_t i = from + 1; i < g.size(); ++i) c += (g[i - 1] <= th && g[i] > th) ? 1 : 0;
    return c;
}
static double correlation(const std::vector<float>& a, const std::vector<float>& b, int from) {
    double ma = 0, mb = 0; int n = 0;
    for (size_t i = from; i < a.size(); ++i, ++n) { ma += a[i]; mb += b[i]; }
    ma /= n; mb /= n;
    double sab = 0, saa = 0, sbb = 0;
    for (size_t i = from; i < a.size(); ++i) { sab += (a[i] - ma) * (b[i] - mb); saa += (a[i] - ma) * (a[i] - ma); sbb += (b[i] - mb) * (b[i] - mb); }
    return sab / std::sqrt(saa * sbb + 1e-30);
}

static void testTremolo() {
    printf("\n[Tremolo]\n");
    const int skip = 4800; // 100 ms: rampa della profondità
    // profondità zero: uscita identica all'ingresso, per ogni modo e ogni onda
    {
        double worst = 0;
        for (int m = 0; m < Tremolo::kNumModes; ++m)
            for (int w = 0; w < Tremolo::kNumWaves; ++w) {
                auto x = sine(300.0f, 0.5f, 24000);
                auto y = x, yr = x;
                Tremolo t; t.prepare(kFs); t.setParams(m, w, 6.0f, 0.0f, 0.3f, 0.5f, 0.5f, true);
                t.processStereo(y.data(), yr.data(), static_cast<int>(y.size()));
                for (size_t i = 0; i < x.size(); ++i) worst = std::max(worst, (double)std::max(std::fabs(y[i] - x[i]), std::fabs(yr[i] - x[i])));
            }
        CHECK(worst < 1e-6, "profondità 0: identico all'ingresso in tutti i modi e onde (differenza %.2e)", worst);
    }
    // seno, profondità 1, 5 Hz: tra 0 e 1, 5 cicli al secondo
    {
        auto r = runTremolo(Tremolo::kClassic, Tremolo::kSine, 5.0f, 1.0f, 0.3f, 0.5f, 0.0f, 3.0f, false);
        const float mn = *std::min_element(r.L.begin() + skip, r.L.end()), mx = *std::max_element(r.L.begin() + skip, r.L.end());
        const double cycles = upCrossings(r.L, 0.5f, skip) / (3.0 - skip / kFs);
        CHECK(mn < 0.01f && mx > 0.99f && std::fabs(cycles - 5.0) < 0.3, "seno: guadagno %.3f…%.3f, %.2f cicli/s (atteso 5)", mn, mx, cycles);
    }
    // profondità 0,5: il guadagno minimo è 0,5
    {
        auto r = runTremolo(Tremolo::kClassic, Tremolo::kTriangle, 4.0f, 0.5f, 0.0f, 0.5f, 0.0f, 3.0f, false);
        const float mn = *std::min_element(r.L.begin() + skip, r.L.end()), mx = *std::max_element(r.L.begin() + skip, r.L.end());
        CHECK(std::fabs(mn - 0.5f) < 0.01f && mx > 0.995f, "triangolo, profondità 0,5: guadagno %.3f…%.3f", mn, mx);
    }
    // quadra: bimodale con spigoli netti; «duty» regola la durata del livello alto; «smooth» allarga gli spigoli
    {
        auto sharp = runTremolo(Tremolo::kClassic, Tremolo::kSquare, 4.0f, 1.0f, 0.0f, 0.5f, 0.0f, 4.0f, false);
        const double mid = fractionAbove(sharp.L, 0.1f, skip) - fractionAbove(sharp.L, 0.9f, skip);
        CHECK(mid < 0.03, "quadra netta: solo %.1f %% del tempo a livelli intermedi", mid * 100);
        auto soft = runTremolo(Tremolo::kClassic, Tremolo::kSquare, 4.0f, 1.0f, 1.0f, 0.5f, 0.0f, 4.0f, false);
        const double mid2 = fractionAbove(soft.L, 0.1f, skip) - fractionAbove(soft.L, 0.9f, skip);
        CHECK(mid2 > 0.3 && mid2 > 10 * mid, "quadra con smooth al massimo: %.1f %% a livelli intermedi", mid2 * 100);
        for (float d : {0.25f, 0.5f, 0.75f}) {
            auto r = runTremolo(Tremolo::kClassic, Tremolo::kSquare, 4.0f, 1.0f, 0.0f, d, 0.0f, 4.0f, false);
            const double hi = fractionAbove(r.L, 0.5f, skip);
            CHECK(std::fabs(hi - d) < 0.03, "quadra duty %.2f: livello alto per il %.1f %% del ciclo", d, hi * 100);
        }
    }
    // slice: finestra aperta per «duty» del ciclo, con decadimento, poi silenzio
    {
        const float rate = 2.0f;
        auto r = runTremolo(Tremolo::kClassic, Tremolo::kSlice, rate, 1.0f, 0.0f, 0.3f, 0.0f, 4.0f, false);
        const int period = static_cast<int>(kFs / rate);
        const int base = 2 * period; // un ciclo intero dopo l'avvio
        const float early = r.L[base + static_cast<int>(0.05f * period)], late = r.L[base + static_cast<int>(0.27f * period)];
        const float closed = r.L[base + static_cast<int>(0.6f * period)];
        CHECK(early > 0.5f && late < early && late > 0.0f && closed < 0.01f,
              "slice: aperto %.2f → %.2f a fine finestra, chiuso %.3f", early, late, closed);
    }
    // rampe: crescendo (up) e decrescendo (down), monotone dentro il ciclo
    {
        for (int w : {Tremolo::kRampUp, Tremolo::kRampDown}) {
            auto r = runTremolo(Tremolo::kClassic, w, 2.0f, 1.0f, 0.0f, 0.5f, 0.0f, 4.0f, false);
            const int period = static_cast<int>(kFs / 2.0f);
            const int base = 2 * period + 200;
            bool mono = true; float prev = r.L[base];
            for (int i = 1; i < period - 600; ++i) {
                const float v = r.L[base + i];
                if (w == Tremolo::kRampUp ? v < prev - 1e-4f : v > prev + 1e-4f) mono = false;
                prev = v;
            }
            CHECK(mono, "rampa %s: monotona nel ciclo", w == Tremolo::kRampUp ? "up" : "down");
        }
    }
    // duty sposta il punto d'inversione del seno (asimmetria): tempo sopra metà ≠ 50 %
    {
        auto r = runTremolo(Tremolo::kClassic, Tremolo::kSine, 3.0f, 1.0f, 0.0f, 0.2f, 0.0f, 4.0f, false);
        const double hi = fractionAbove(r.L, 0.5f, skip);
        CHECK(std::fabs(hi - 0.5) < 0.03, "seno duty 0,2: metà ciclo alta/bassa mantiene il 50 %% (%.1f %%)", hi * 100);
    }
    // stereo: sfasamento 1 = L e R in opposizione; 0 = identici
    {
        auto opp = runTremolo(Tremolo::kClassic, Tremolo::kSine, 4.0f, 1.0f, 0.3f, 0.5f, 1.0f, 3.0f, true);
        auto same = runTremolo(Tremolo::kClassic, Tremolo::kSine, 4.0f, 1.0f, 0.3f, 0.5f, 0.0f, 3.0f, true);
        const double c1 = correlation(opp.L, opp.R, skip);
        double diff = 0; for (size_t i = 0; i < same.L.size(); ++i) diff = std::max(diff, (double)std::fabs(same.L[i] - same.R[i]));
        CHECK(c1 < -0.98 && diff < 1e-7, "stereo: correlazione L/R %.3f con sfasamento 1, differenza %.1e a 0", c1, diff);
    }
    // auto-pan: potenza costante e canali alternati
    {
        auto r = runTremolo(Tremolo::kPan, Tremolo::kSine, 2.0f, 1.0f, 0.3f, 0.5f, 0.0f, 3.0f, true);
        double worst = 0;
        for (size_t i = skip; i < r.L.size(); ++i) worst = std::max(worst, (double)std::fabs(r.L[i] * r.L[i] + r.R[i] * r.R[i] - 1.0f));
        const double c = correlation(r.L, r.R, skip);
        CHECK(worst < 1e-3 && c < -0.9 && peak(r.L) <= 1.001f && peak(r.R) <= 1.001f,
              "pan: L²+R² costante (scarto %.1e), correlazione L/R %.2f, picco %.3f", worst, c, peak(r.L));
        auto half = runTremolo(Tremolo::kPan, Tremolo::kSine, 2.0f, 0.0f, 0.3f, 0.5f, 0.0f, 1.0f, true);
        double dev = 0; for (size_t i = 0; i < half.L.size(); ++i) dev = std::max(dev, (double)std::max(std::fabs(half.L[i] - 1.0f), std::fabs(half.R[i] - 1.0f)));
        CHECK(dev < 1e-5, "pan con profondità 0: guadagno 1 su entrambi i canali (scarto %.1e)", dev);
    }
    // armonico: basse e alte in opposizione; il volume complessivo resta più costante del classico
    {
        auto lo = sine(150.0f, 0.5f, 48000 * 3), hi = sine(4000.0f, 0.5f, 48000 * 3);
        auto env = [&](std::vector<float> x, int mode) {
            Tremolo t; t.prepare(kFs); t.setParams(mode, Tremolo::kSine, 3.0f, 1.0f, 0.3f, 0.5f, 0.0f, true);
            blocks(x, [&](float* p, int n) { t.processMono(p, n); });
            std::vector<float> e(x.size() / 480);
            for (size_t k = 0; k < e.size(); ++k) { float m = 0; for (int i = 0; i < 480; ++i) m = std::max(m, std::fabs(x[k * 480 + i])); e[k] = m; }
            return e;
        };
        const auto eLo = env(lo, Tremolo::kHarmonic), eHi = env(hi, Tremolo::kHarmonic);
        const double c = correlation(eLo, eHi, 10);
        CHECK(c < -0.9, "armonico: inviluppo basse/alte in opposizione (correlazione %.2f)", c);
        const auto cLo = env(lo, Tremolo::kClassic), cHi = env(hi, Tremolo::kClassic);
        CHECK(correlation(cLo, cHi, 10) > 0.98, "classico: basse e alte modulate insieme");
    }
    // uscita indipendente dalla dimensione del blocco (LFO per campione) e stabile
    {
        for (int m = 0; m < Tremolo::kNumModes; ++m)
            for (int w = 0; w < Tremolo::kNumWaves; ++w) {
                auto a = runTremolo(m, w, 7.3f, 0.8f, 0.4f, 0.35f, 0.6f, 1.0f, true, 128, 44100.0f);
                auto b = runTremolo(m, w, 7.3f, 0.8f, 0.4f, 0.35f, 0.6f, 1.0f, true, 89, 44100.0f);
                auto c = runTremolo(m, w, 7.3f, 0.8f, 0.4f, 0.35f, 0.6f, 1.0f, true, 1, 44100.0f);
                double worst = 0;
                for (size_t i = 0; i < a.L.size(); ++i)
                    worst = std::max({worst, (double)std::fabs(a.L[i] - b.L[i]), (double)std::fabs(a.R[i] - c.R[i])});
                CHECK(worst < 1e-6 && finiteAll(a.L) && finiteAll(a.R) && peak(a.L) <= 1.001f && peak(a.R) <= 1.001f,
                      "modo %d onda %d: blocchi 128/89/1 uguali (differenza %.1e), picco %.2f", m, w, worst, peak(a.L));
            }
    }
    // accensione e spegnimento senza click; spento a riposo = nessuna elaborazione
    {
        Tremolo t; t.prepare(kFs);
        t.setParams(Tremolo::kClassic, Tremolo::kSquare, 5.0f, 1.0f, 0.0f, 0.5f, 0.0f, true);
        std::vector<float> x(4800, 1.0f);
        t.processMono(x.data(), 4800);
        float maxStep = 0; for (size_t i = 1; i < x.size(); ++i) maxStep = std::max(maxStep, std::fabs(x[i] - x[i - 1]));
        CHECK(x[0] > 0.9f && maxStep < 0.2f, "accensione con onda quadra: primo campione %.3f, salto massimo %.3f", x[0], maxStep);
        t.setParams(Tremolo::kClassic, Tremolo::kSquare, 5.0f, 1.0f, 0.0f, 0.5f, 0.0f, false);
        std::vector<float> y(48000, 1.0f);
        t.processMono(y.data(), 48000);
        CHECK(t.idle() && y.back() == 1.0f, "spegnimento: a rampa finita l'effetto è inattivo e l'uscita è pulita");
    }
}

// ---------------------------------------------------------------------------------------- EQ parametrico, Pitch, Wah

/// Guadagno (dB) di un processo mono su un seno a [hz]: ampiezza d'uscita / ampiezza d'ingresso a regime.
static double gainDbAt(const std::function<void(float*, int)>& proc, double hz, float amp = 0.1f, int total = 48000) {
    auto x = sine(static_cast<float>(hz), amp, total);
    auto y = x;
    blocks(y, proc);
    return goertzelDb(y.data() + total - 16384, 16384, hz) - goertzelDb(x.data() + total - 16384, 16384, hz);
}

static void testParamEq() {
    printf("\n[EQ parametrico]\n");
    using dsp::ParamEq;
    auto make = [](const ParamEq::Settings& st) { auto e = std::make_shared<ParamEq>(); e->prepare(kFs); e->setParams(st);
        return [e](float* p, int n) { e->process(p, n); }; };
    {   // piatto: identico
        ParamEq e; e.prepare(kFs); e.setParams(ParamEq::Settings{});
        auto x = noise(9600, 0.3f); auto y = x; blocks(y, [&](float* p, int n) { e.process(p, n); });
        double worst = 0; for (size_t i = 0; i < x.size(); ++i) worst = std::max(worst, (double)std::fabs(x[i] - y[i]));
        CHECK(e.isFlat() && worst == 0.0, "impostazioni piatte: uscita identica all'ingresso, nessun calcolo");
    }
    {   // campana: +9 dB a 1 kHz con Q 2; fuori banda quasi 0
        ParamEq::Settings st; st.p1Hz = 1000; st.p1Db = 9; st.p1Q = 2;
        auto f = make(st);
        const double g0 = gainDbAt(f, 1000), gLo = gainDbAt(make(st), 100), gHi = gainDbAt(make(st), 10000);
        CHECK(std::fabs(g0 - 9.0) < 0.3 && std::fabs(gLo) < 0.5 && std::fabs(gHi) < 0.8, "campana +9 dB a 1 kHz: %.2f dB al centro, %.2f a 100 Hz, %.2f a 10 kHz", g0, gLo, gHi);
        ParamEq::Settings nq = st; nq.p1Q = 8;
        const double bw = gainDbAt(make(nq), 1200);
        const double bw2 = gainDbAt(make(st), 1200);
        CHECK(bw < bw2 - 3.0, "Q più alto = campana più stretta (a 1,2 kHz: %.1f dB con Q 8, %.1f dB con Q 2)", bw, bw2);
    }
    {   // taglio: la campana a −12 dB scava
        ParamEq::Settings st; st.p2Hz = 800; st.p2Db = -12; st.p2Q = 1.5f;
        const double g = gainDbAt(make(st), 800);
        CHECK(std::fabs(g + 12.0) < 0.4, "campana −12 dB a 800 Hz: %.2f dB", g);
    }
    {   // shelf
        ParamEq::Settings st; st.lsHz = 150; st.lsDb = 8; st.hsHz = 4000; st.hsDb = -6;
        const double lo = gainDbAt(make(st), 30), mid = gainDbAt(make(st), 900), hi = gainDbAt(make(st), 14000);
        CHECK(std::fabs(lo - 8.0) < 0.8 && std::fabs(mid) < 0.8 && std::fabs(hi + 6.0) < 0.8, "shelf: bassi %.2f dB (8), medi %.2f dB (0), alti %.2f dB (−6)", lo, mid, hi);
    }
    {   // passa-alto e passa-basso: −3 dB alla frequenza di taglio, 12 dB/ott. sotto/sopra
        ParamEq::Settings st; st.hpfHz = 200; st.lpfHz = 5000;
        const double hc = gainDbAt(make(st), 200), h2 = gainDbAt(make(st), 100), lc = gainDbAt(make(st), 5000), l2 = gainDbAt(make(st), 10000), mid = gainDbAt(make(st), 1000);
        CHECK(std::fabs(hc + 3.0) < 0.7 && h2 < -11.0 && h2 > -14.5 && std::fabs(lc + 3.0) < 0.9 && l2 < -11.0 && std::fabs(mid) < 0.5,
              "HPF 200 Hz / LPF 5 kHz: %.2f e %.2f dB ai tagli, %.1f dB un'ottava sotto l'HPF, %.1f un'ottava sopra l'LPF, %.2f a 1 kHz", hc, lc, h2, l2, mid);
    }
    {   // livello d'uscita
        ParamEq::Settings st; st.levelDb = -6;
        const double g = gainDbAt(make(st), 440);
        CHECK(std::fabs(g + 6.0) < 0.1, "livello −6 dB: %.2f dB", g);
    }
    {   // blocchi diversi = stessa uscita; parametri mossi mentre suona: niente valori impazziti
        ParamEq::Settings st; st.hpfHz = 120; st.lsDb = 5; st.p1Db = 7; st.p1Q = 3; st.p2Db = -9; st.hsDb = 4; st.lpfHz = 8000; // (livello 0 dB: la rampa del livello dipende dal blocco)
        auto run = [&](int bs) { auto e = std::make_shared<ParamEq>(); e->prepare(kFs); e->setParams(st); auto x = noise(24000, 0.3f, 3); blocks(x, [&](float* p, int n) { e->process(p, n); }, bs); return x; };
        const auto a = run(128), b = run(37);
        double worst = 0; for (size_t i = 0; i < a.size(); ++i) worst = std::max(worst, (double)std::fabs(a[i] - b[i]));
        ParamEq e; e.prepare(kFs); auto x = noise(96000, 0.3f, 9); std::mt19937 rng(5); std::uniform_real_distribution<float> u(0, 1);
        for (size_t o = 0; o < x.size(); o += 128) {
            ParamEq::Settings q; q.hpfHz = 10 + u(rng) * 990; q.lpfHz = 1000 + u(rng) * 21000; q.lsHz = 40 + u(rng) * 360; q.lsDb = -15 + u(rng) * 30;
            q.p1Hz = 50 + u(rng) * 11950; q.p1Db = -15 + u(rng) * 30; q.p1Q = 0.2f + u(rng) * 11.8f; q.p2Hz = 50 + u(rng) * 11950; q.p2Db = -15 + u(rng) * 30; q.p2Q = 0.2f + u(rng) * 11.8f;
            q.hsHz = 1500 + u(rng) * 10500; q.hsDb = -15 + u(rng) * 30; q.levelDb = -12 + u(rng) * 24;
            e.setParams(q); e.process(x.data() + o, std::min<int>(128, (int)(x.size() - o)));
        }
        CHECK(worst < 1e-5 && finiteAll(x) && peak(x) < 200.0f, "blocchi 128/37 uguali (%.1e); parametri casuali ogni blocco: stabile (picco %.1f)", worst, peak(x));
    }
}

/// Frequenza dominante (Hz) fra [lo, hi] con passo [step], cercando il massimo di Goertzel.
static double dominantHz(const std::vector<float>& y, int from, int len, double lo, double hi, double step = 0.25) {
    double best = lo, bv = -1e9;
    for (double f = lo; f <= hi; f += step) { const double v = goertzelDb(y.data() + from, len, f); if (v > bv) { bv = v; best = f; } }
    return best;
}

static std::vector<float> runOctaver(const dsp::Octaver::Settings& st, const std::vector<float>& in, int bs = 128) {
    dsp::Octaver o; o.prepare(kFs); o.set(st);
    auto y = in; blocks(y, [&](float* p, int n) { o.set(st); o.process(p, n); }, bs);
    return y;
}

// nota pizzicata additiva per l'octaver: armoniche 1/k con decadimento crescente, attacco di 2 ms
static std::vector<float> octPluck(float f0, float amp, float dur, float fs = kFs, unsigned seed = 1) {
    std::vector<float> v(static_cast<size_t>(dur * fs), 0.0f);
    std::mt19937 rng(seed + static_cast<unsigned>(f0)); std::uniform_real_distribution<float> u(0.0f, 2.0f * kPi);
    for (int k = 1; k <= 14 && k * f0 < 0.45f * fs; ++k) {
        const float ph = u(rng), ak = amp / k, dk = 1.2f + 0.7f * k;
        for (size_t i = 0; i < v.size(); ++i) { const float t = i / fs; v[i] += ak * std::exp(-dk * t) * std::sin(2.0f * kPi * f0 * k * t + ph); }
    }
    for (size_t i = 0; i < v.size() && i < static_cast<size_t>(0.002f * fs); ++i) v[i] *= i / (0.002f * fs);
    return v;
}

static void testOctaver() {
    printf("\n[Pitch / Octaver]\n");
    using dsp::Octaver;
    const int N = 48000 * 2, T0 = 48000, L = 32768;
    auto in = sine(220.0f, 0.3f, N);
    struct V { const char* name; float Octaver::Settings::*lvl; double r; };
    const V vs[] = {{"−2 ott.", &Octaver::Settings::m2, 0.25}, {"−1 ott.", &Octaver::Settings::m1, 0.5},
                    {"+1 ott.", &Octaver::Settings::p1, 2.0}, {"+2 ott.", &Octaver::Settings::p2, 4.0}};
    auto only = [&](const V& v) { Octaver::Settings st; st.mode = Octaver::kPoly; st.dry = 0; st.m1 = st.m2 = st.p1 = st.p2 = 0; st.*(v.lvl) = 1.0f; return st; };
    const double inDb = goertzelDb(in.data() + T0, L, 220.0);
    {   // Poly: ogni voce al suo posto, al livello dell'ingresso, e solo quella
        for (const auto& v : vs) {
            auto y = runOctaver(only(v), in);
            const double hz = 220.0 * v.r;
            const double dom = dominantHz(y, T0, L, hz * 0.8, hz * 1.25);
            const double on = goertzelDb(y.data() + T0, L, dom), at220 = goertzelDb(y.data() + T0, L, 220.0);
            CHECK(std::fabs(dom - hz) < hz * 0.003 && std::fabs(on - inDb) < 1.5 && on > at220 + 30.0 && finiteAll(y),
                  "Poly %s: %.1f Hz (attesa %.0f), %+.1f dB rispetto all'ingresso, %.1f dB sopra i 220 Hz", v.name, dom, hz, on - inDb, on - at220);
        }
        Octaver::Settings all; all.mode = Octaver::kPoly; all.dry = 1; all.m1 = all.m2 = all.p1 = all.p2 = 0.5f;
        auto y = runOctaver(all, in);
        bool five = true; double lv[5]; const double hz[5] = {55, 110, 220, 440, 880};
        for (int k = 0; k < 5; ++k) { lv[k] = goertzelDb(y.data() + T0, L, hz[k]); if (std::fabs(lv[k] - (k == 2 ? inDb : inDb - 6.0)) > 2.0) five = false; }
        CHECK(five && finiteAll(y) && peak(y, T0) < 1.2f, "Poly con tutte le voci: 55/110/220/440/880 Hz ai livelli giusti (%.0f %.0f %.0f %.0f %.0f dBFS)", lv[0], lv[1], lv[2], lv[3], lv[4]);
    }
    {   // risposta piatta: sinusoidi da 100 Hz a 1,5 kHz (+2 fino a 800 Hz), livello della voce entro ±1,5 dB
        for (const auto& v : vs) {
            double lo = 1e9, hi = -1e9;
            // −2 da 140 Hz: sotto i 35 Hz d'uscita il passa-alto a 20 Hz delle voci comincia a togliere
            const double fTop = v.r > 3 ? 800.0 : 1500.0, fBot = v.r < 0.3 ? 140.0 : 100.0;
            for (double f = fBot; f <= fTop; f *= 1.19) {
                auto x = sine(static_cast<float>(f), 0.25f, 30000);
                auto y = runOctaver(only(v), x);
                const double d = goertzelDb(y.data() + 14000, 16000, f * v.r) - goertzelDb(x.data() + 14000, 16000, f);
                lo = std::min(lo, d); hi = std::max(hi, d);
            }
            CHECK(lo > -1.5 && hi < 1.5, "Poly %s: risposta da %.0f Hz a %.0f Hz fra %+.2f e %+.2f dB", v.name, fBot, fTop, lo, hi);
        }
    }
    {   // accordo di due note: ogni nota scende e sale di un'ottava per conto suo
        auto chord = sine(196.0f, 0.15f, N); auto c2 = sine(247.0f, 0.15f, N); for (int i = 0; i < N; ++i) chord[i] += c2[i];
        auto ydn = runOctaver(only(vs[1]), chord), yup = runOctaver(only(vs[2]), chord);
        const double a = goertzelDb(ydn.data() + T0, L, 98.0), b = goertzelDb(ydn.data() + T0, L, 123.5);
        const double c = goertzelDb(yup.data() + T0, L, 392.0), d = goertzelDb(yup.data() + T0, L, 494.0);
        const double ref = goertzelDb(chord.data() + T0, L, 196.0);
        CHECK(std::fabs(a - ref) < 2.0 && std::fabs(b - ref) < 2.0 && std::fabs(c - ref) < 2.0 && std::fabs(d - ref) < 2.0,
              "Poly su un accordo di due note: −1 a %+.1f/%+.1f dB, +1 a %+.1f/%+.1f dB dall'ingresso", a - ref, b - ref, c - ref, d - ref);
    }
    {   // ottave sotto: livello uguale da una nota all'altra anche dopo tante note (aggancio dei segni fra le bande)
        const int notes = 16, step = 24000;
        std::vector<float> x(static_cast<size_t>(step * (notes + 1)), 0.0f);
        std::mt19937 rng(5);
        std::vector<float> f0(notes);
        for (int i = 0; i < notes; ++i) {
            f0[i] = 82.41f * std::exp2(static_cast<float>(rng() % 24) / 12.0f);
            auto n = octPluck(f0[i], 0.3f, (x.size() - i * step) / kFs, kFs, static_cast<unsigned>(i));
            for (size_t j = 0; j < n.size() && i * step + j < x.size(); ++j) x[i * step + j] += n[j];
        }
        for (int vi : {0, 1}) {
            auto y = runOctaver(only(vs[vi]), x);
            double sum = 0, sum2 = 0, mn = 1e9, mx = -1e9;
            for (int i = 0; i < notes; ++i) {
                const int a = i * step + 6000, len = 14000;
                const double d = rmsDb(y.data() + a, len) - rmsDb(x.data() + a, len);
                sum += d; sum2 += d * d; mn = std::min(mn, d); mx = std::max(mx, d);
            }
            const double mean = sum / notes, sd = std::sqrt(std::max(0.0, sum2 / notes - mean * mean));
            CHECK(sd < (vi == 0 ? 1.2 : 0.6) && mn > -4.5, "Poly %s su 16 note di fila: livello medio %+.1f dB, deviazione %.2f dB (%+.1f…%+.1f)", vs[vi].name, mean, sd, mn, mx);
        }
    }
    {   // latenza: una sinusoide che si accende arriva a −6 dB del livello finale entro (−1) 12 ms e (+1) 25 ms a 330 Hz
        for (int vi : {1, 2}) {
            std::vector<float> x(48000 * 1, 0.0f);
            for (int i = 4800; i < 48000; ++i) x[i] = 0.25f * std::sin(2.0f * kPi * 330.0f * (i - 4800) / kFs);
            auto y = runOctaver(only(vs[vi]), x, 1);
            const int win = static_cast<int>(kFs / (330.0 * vs[vi].r));
            std::vector<double> e(y.size(), 0.0); double acc = 0;
            for (size_t i = 0; i < y.size(); ++i) { acc += y[i] * y[i]; if (i >= (size_t)win) acc -= y[i - win] * y[i - win]; e[i] = std::sqrt(std::max(acc, 0.0) / win); }
            const double fin = e.back(); int t6 = -1;
            for (size_t i = 4800; i < e.size(); ++i) if (e[i] >= 0.5 * fin) { t6 = static_cast<int>(i) - 4800 - win / 2; break; }
            const double ms = 1000.0 * t6 / kFs;
            CHECK(t6 >= 0 && ms < (vi == 1 ? 12.0 : 25.0), "Poly %s: a −6 dB in %.1f ms (330 Hz)", vs[vi].name, ms);
        }
    }
    {   // Detune: solo sulle voci sopra, intonato al centesimo, senza ondeggiare
        Octaver::Settings st = only(vs[2]); st.detuneCents = 15.0f;
        auto x = sine(330.0f, 0.25f, N);
        auto y = runOctaver(st, x);
        const double want = 660.0 * std::exp2(15.0 / 1200.0);
        const double dom = dominantHz(y, T0, L, want - 6, want + 6, 0.05);
        double lo = 1e9, hi = -1e9;
        for (int i = T0; i + 960 < N; i += 480) { const double l = rmsDb(y.data() + i, 960); lo = std::min(lo, l); hi = std::max(hi, l); }
        Octaver::Settings sd = only(vs[1]); sd.detuneCents = 15.0f;
        auto yd = runOctaver(sd, x);
        const double domD = dominantHz(yd, T0, L, 160, 170, 0.05);
        CHECK(std::fabs(1200.0 * std::log2(dom / want)) < 2.0 && hi - lo < 1.0 && std::fabs(domD - 165.0) < 0.1,
              "Detune +15 ¢: +1 a %.2f Hz (atteso %.2f), ondulazione %.2f dB; −1 resta a %.2f Hz", dom, want, hi - lo, domD);
    }
    {   // Attack polifonico: una nota tenuta resta piena, la nota che arriva dopo entra piano
        std::vector<float> x(48000 * 3, 0.0f);
        for (size_t i = 0; i < x.size(); ++i) {
            x[i] = 0.15f * std::sin(2.0f * kPi * 196.0f * i / kFs);
            if (i >= 72000) x[i] += 0.15f * std::sin(2.0f * kPi * 330.0f * (i - 72000) / kFs);
        }
        Octaver::Settings st = only(vs[2]); st.attack01 = 0.5f;   // ~0,3 s
        auto y = runOctaver(st, x);
        const double heldBefore = goertzelDb(y.data() + 48000, 16384, 392.0), heldAfter = goertzelDb(y.data() + 72000 + 2400, 8192, 392.0);
        const double newEarly = goertzelDb(y.data() + 72000 + 2400, 8192, 660.0), newLate = goertzelDb(y.data() + 140000 - 8192, 8192, 660.0);
        CHECK(std::fabs(heldAfter - heldBefore) < 1.5 && newEarly < newLate - 8.0,
              "Attack polifonico: la nota tenuta resta a %+.1f dB, quella nuova entra da %.1f a %.1f dB", heldAfter - heldBefore, newEarly, newLate);
    }
    {   // Filter: toglie gli acuti delle voci; il Q alza la risposta vicino al taglio
        auto hi = sine(1000.0f, 0.3f, N);
        Octaver::Settings st = only(vs[3]);
        auto open = runOctaver(st, hi);
        st.filter01 = 0.0f;
        auto closed = runOctaver(st, hi);
        const double a = goertzelDb(open.data() + T0, L, 4000.0), b = goertzelDb(closed.data() + T0, L, 4000.0);
        CHECK(b < a - 25.0, "Filter chiuso: voce a 4 kHz abbassata di %.1f dB", a - b);
        // taglio a 1 kHz (filter01 = log2(4)/6): +1 di una sinusoide a 500 Hz → 1 kHz, Q 0 contro Q 1
        Octaver::Settings q0 = only(vs[2]); q0.filter01 = 2.0f / 6.0f; q0.q01 = 0.0f;
        Octaver::Settings q1 = q0; q1.q01 = 1.0f;
        auto x = sine(500.0f, 0.25f, N);
        const double g0 = goertzelDb(runOctaver(q0, x).data() + T0, L, 1000.0), g1 = goertzelDb(runOctaver(q1, x).data() + T0, L, 1000.0);
        CHECK(g1 > g0 + 6.0, "Q al massimo: al taglio %+.1f dB rispetto a Q minimo", g1 - g0);
    }
    {   // Dry FX: con le voci a zero il pulito esce identico; scelto «Filter» passa dal filtro, «Attack» entra piano
        auto x = noise(30000, 0.3f, 9);
        Octaver::Settings st; st.mode = Octaver::kPoly; st.dry = 1; st.m1 = st.m2 = st.p1 = st.p2 = 0; st.filter01 = 0.2f; st.attack01 = 0.6f;
        auto y = runOctaver(st, x);
        double diff = 0; for (size_t i = 0; i < x.size(); ++i) diff = std::max(diff, (double)std::fabs(y[i] - x[i]));
        st.dryFx = 2;
        auto yf = runOctaver(st, sine(4000.0f, 0.25f, N));
        const double cut = goertzelDb(yf.data() + T0, L, 4000.0) - goertzelDb(sine(4000.0f, 0.25f, N).data() + T0, L, 4000.0);
        std::vector<float> note(48000, 0.0f); for (int i = 4800; i < 48000; ++i) note[i] = 0.25f * std::sin(2.0f * kPi * 330.0f * i / kFs);
        Octaver::Settings sa = st; sa.dryFx = 1; sa.filter01 = 1.0f;
        auto ya = runOctaver(sa, note);
        const double early = rmsDb(ya.data() + 4800 + 480, 2400), late = rmsDb(ya.data() + 40000, 4800);
        CHECK(diff == 0.0 && cut < -20.0 && early < late - 6.0,
              "Dry FX: pulito identico (differenza %.1e), dal filtro %.1f dB a 4 kHz, dall'attack %.1f dB nei primi 60 ms", diff, cut, early - late);
    }
    {   // 44,1 kHz: stesse frequenze; silenzio in, silenzio fuori
        const float fs = 44100.0f;
        Octaver o; o.prepare(fs);
        Octaver::Settings st; st.mode = Octaver::kPoly; st.dry = 0; st.m1 = 1; st.p1 = 1;
        auto x = sine(196.0f, 0.25f, 44100 * 2, fs);
        blocks(x, [&](float* p, int n) { o.set(st); o.process(p, n); }, 89);
        const double dn = goertzelDb(x.data() + 44100, 32768, 98.0, fs), up = goertzelDb(x.data() + 44100, 32768, 392.0, fs);
        const double ref = goertzelDb(sine(196.0f, 0.25f, 44100 * 2, fs).data() + 44100, 32768, 196.0, fs);
        Octaver::Settings all = st; all.m2 = all.p2 = 1; all.dry = 1;
        auto z = std::vector<float>(48000, 0.0f);
        auto yz = runOctaver(all, z);
        CHECK(std::fabs(dn - ref) < 1.5 && std::fabs(up - ref) < 1.5 && peak(yz) == 0.0f,
              "Poly a 44,1 kHz: −1 %+.1f dB, +1 %+.1f dB; silenzio → silenzio", dn - ref, up - ref);
    }
    {   // OC-3 (Octave): −1/−2 ottave + diretto, accordo polifonico
        Octaver::Settings st; st.mode = Octaver::kOctave; st.dry = 0; st.m1 = 1; st.m2 = 0;
        auto chord = sine(196.0f, 0.15f, N); auto c2 = sine(247.0f, 0.15f, N); for (int i = 0; i < N; ++i) chord[i] += c2[i];
        auto y = runOctaver(st, chord);
        const double a = goertzelDb(y.data() + T0, L, 98.0), b = goertzelDb(y.data() + T0, L, 123.5);
        CHECK(a > -30.0 && b > -30.0 && finiteAll(y), "Octave su un accordo di due note: entrambe scendono di un'ottava (%.1f e %.1f dBFS)", a, b);
    }
    {   // Classic: sub-ottave quadre monofoniche
        Octaver::Settings st; st.mode = Octaver::kClassic; st.dry = 0; st.m1 = 1; st.m2 = 0;
        auto y = runOctaver(st, in);
        const double f = dominantHz(y, T0, L, 90, 130), p = goertzelDb(y.data() + T0, L, f), d = goertzelDb(y.data() + T0, L, 220.0);
        Octaver::Settings s2 = st; s2.m1 = 0; s2.m2 = 1;
        auto y2 = runOctaver(s2, in);
        const double f2 = dominantHz(y2, T0, L, 45, 70), p2 = goertzelDb(y2.data() + T0, L, f2);
        CHECK(std::fabs(f - 110.0) < 2.0 && p > d + 6.0 && p > -26.0 && std::fabs(f2 - 55.0) < 2.0 && p2 > -30.0,
              "Classic: ottava giù a %.1f Hz (%.1f dBFS), due ottave giù a %.1f Hz (%.1f dBFS)", f, p, f2, p2);
        auto silence = std::vector<float>(48000, 0.0f);
        auto ys = runOctaver(st, silence);
        CHECK(peak(ys) == 0.0f, "Classic: silenzio in, silenzio fuori");
    }
    {   // Drive: ottave saturate, livello limitato
        Octaver::Settings st; st.mode = Octaver::kDrive; st.dry = 0; st.m1 = 1; st.drive01 = 1.0f;
        auto y = runOctaver(st, in);
        Octaver::Settings cl = st; cl.mode = Octaver::kOctave;
        auto yc = runOctaver(cl, in);
        const double h3 = goertzelDb(y.data() + T0, L, 330.0) - goertzelDb(y.data() + T0, L, 110.0);
        const double h3c = goertzelDb(yc.data() + T0, L, 330.0) - goertzelDb(yc.data() + T0, L, 110.0);
        CHECK(finiteAll(y) && peak(y, T0) < 1.0f && h3 > h3c + 6.0, "Drive: terza armonica %.1f dB (Octave pulito %.1f dB), picco %.2f", h3, h3c, peak(y, T0));
    }
    {   // Shifter: +7 semitoni, −5 semitoni e detune
        struct S { float semis, cents; } cs[] = {{7, 0}, {-5, 0}, {12, 0}, {0, 50}};
        for (auto c : cs) {
            Octaver::Settings st; st.mode = Octaver::kShifter; st.dry = 0; st.shiftSemis = c.semis; st.detuneCents = c.cents; st.shiftMix = 1.0f;
            auto y = runOctaver(st, in);
            const double want = 220.0 * std::pow(2.0, c.semis / 12.0 + c.cents / 1200.0);
            const double dom = dominantHz(y, T0, L, want * 0.85, want * 1.18);
            CHECK(std::fabs(dom - want) < want * 0.008, "Shifter %+0.f semitoni %+0.f cent: %.2f Hz (atteso %.2f)", c.semis, c.cents, dom, want);
        }
    }
    {   // Attack (Octave): con attacco lungo le voci trasposte entrano piano dopo l'inizio della nota
        auto note = sine(220.0f, 0.3f, 48000 * 4); for (int i = 0; i < 24000; ++i) note[i] = 0.0f; // 0,5 s di silenzio, poi la nota
        Octaver::Settings st; st.mode = Octaver::kOctave; st.dry = 0; st.m1 = 1;
        auto fast = runOctaver(st, note);
        st.attack01 = 1.0f;
        auto slowAtk = runOctaver(st, note);
        auto lvl = [&](const std::vector<float>& v, int t) { return rmsDb(v.data() + 24000 + t, 4800); };
        const double fastEarly = lvl(fast, 4800), slowEarly = lvl(slowAtk, 4800), slowLate = lvl(slowAtk, 120000), fastLate = lvl(fast, 120000);
        CHECK(slowEarly < fastEarly - 10.0 && std::fabs(slowLate - fastLate) < 3.0,
              "Attack (Octave): dopo 100–200 ms %.1f dB contro %.1f dB senza attacco; a regime %.1f contro %.1f dB", slowEarly, fastEarly, slowLate, fastLate);
    }
    {   // blocchi di dimensioni diverse = stessa uscita; tutti i modi finiti e limitati con rumore e parametri estremi
        double worst = 0;
        for (int m = 0; m < Octaver::kNumModes; ++m) {
            Octaver::Settings st; st.mode = m; st.dry = 0.8f; st.m1 = 0.9f; st.m2 = 0.6f; st.p1 = 0.7f; st.p2 = 0.5f; st.attack01 = 0.3f; st.filter01 = 0.6f; st.drive01 = 0.7f; st.shiftSemis = -9; st.detuneCents = 17;
            st.q01 = 0.8f; st.dryFx = 3;
            auto a = runOctaver(st, noise(30000, 0.4f, 21), 128), b = runOctaver(st, noise(30000, 0.4f, 21), 89), c = runOctaver(st, noise(30000, 0.4f, 21), 1);
            for (size_t i = 0; i < a.size(); ++i) worst = std::max({worst, (double)std::fabs(a[i] - b[i]), (double)std::fabs(a[i] - c[i])});
            CHECK(finiteAll(a) && peak(a) < 8.0f, "modo %d con rumore: finito, picco %.2f", m, peak(a));
        }
        CHECK(worst < 1e-5, "blocchi 128/89/1: uscita uguale in tutti i modi (differenza %.1e)", worst);
    }
    {   // CPU del modo Poly con tutte le voci, detune, attack e filtro
        Octaver o; o.prepare(kFs);
        Octaver::Settings st; st.mode = Octaver::kPoly; st.dry = 1; st.m1 = st.m2 = st.p1 = st.p2 = 0.5f; st.detuneCents = 8; st.attack01 = 0.3f; st.filter01 = 0.7f; st.q01 = 0.4f;
        auto x = noise(48000 * 5, 0.3f, 4);
        const auto t0 = std::chrono::steady_clock::now();
        blocks(x, [&](float* p, int n) { o.set(st); o.process(p, n); }, 128);
        const double sec = std::chrono::duration<double>(std::chrono::steady_clock::now() - t0).count();
        // solo misurato, come gli altri carichi: con ASan/UBSan (CI) il codice gira molte volte più lento
        CHECK(finiteAll(x), "Poly, tutte le voci: %.2f %% di un core", 100.0 * sec / 5.0);
    }
}

static void testAutoWah() {
    printf("\n[Wah]\n");
    using dsp::AutoWah;
    auto run = [&](const AutoWah::Settings& st, std::vector<float> x, int bs = 128) { AutoWah w; w.prepare(kFs); w.set(st); blocks(x, [&](float* p, int n) { w.set(st); w.process(p, n); }, bs); return x; };
    // posizione del filtro campione per campione (si aggiorna ogni 4 campioni)
    auto track = [&](const AutoWah::Settings& st, const std::vector<float>& x) {
        AutoWah w; w.prepare(kFs); w.set(st); std::vector<float> y(x), pos(x.size());
        for (size_t i = 0; i < x.size(); ++i) { w.process(&y[i], 1); pos[i] = w.position(); }
        return pos;
    };
    // nota pizzicata: armoniche con decadimento a due stadi (come le corde vere), stop dopo dur secondi
    auto pluck = [&](float f0, float amp, float dur, float total) {
        std::vector<float> v(static_cast<size_t>(total * kFs), 0.0f);
        for (size_t i = 0; i < v.size(); ++i) {
            const float t = i / kFs; if (t > dur + 0.02f) break;
            float y = 0.0f;
            for (int k = 1; k <= 12; ++k) y += std::sin(2.0f * kPi * f0 * k * t) / k * std::exp(-t * (2.0f + 3.0f * k));
            const float stop = t < dur ? 1.0f : std::max(0.0f, 1.0f - (t - dur) / 0.02f);
            v[i] = amp * 0.6f * y * (0.5f + 0.5f * std::exp(-t / 0.05f)) * stop;
        }
        return v;
    };
    {   // manuale: la frequenza centrale del passa-banda segue Freq (280 Hz … 3,2 kHz; voce Basso un'ottava sotto)
        for (int voice : {0, 1}) for (float pos : {0.0f, 0.5f, 1.0f}) {
            AutoWah::Settings st; st.mode = AutoWah::kManual; st.type = AutoWah::kBandPass; st.freq01 = pos; st.q01 = 0.5f; st.voice = voice;
            const double want = (voice ? 140.0 : 280.0) * std::pow(3200.0 / 280.0, pos);
            double bestF = 0, bestG = -1e9;
            for (double f = 100; f < 5000; f *= 1.03) {
                auto y = run(st, sine((float)f, 0.1f, 24000));
                double g = goertzelDb(y.data() + 12000, 8192, f) - goertzelDb(sine((float)f, 0.1f, 24000).data() + 12000, 8192, f);
                if (voice == 1 && f < want * 0.6) g = -1e9; // sotto c'è la fondamentale tenuta dalla voce Basso
                if (g > bestG) { bestG = g; bestF = f; }
            }
            // +7,6 dB = kBpPeak a Q medio; con la voce Basso in basso si somma la fondamentale tenuta (fino a +1,5 dB)
            CHECK(std::fabs(bestF / want - 1.0) < 0.07 && bestG > 6.6 && bestG < (voice ? 9.6 : 8.6), "Manual, %s, Freq %.1f: picco a %.0f Hz (atteso %.0f), %.1f dB",
                  voice ? "basso" : "chitarra", pos, bestF, want, bestG);
        }
    }
    {   // tipi: passa-basso lascia i bassi, passa-alto gli acuti
        AutoWah::Settings st; st.mode = AutoWah::kManual; st.freq01 = 0.5f; st.q01 = 0.2f;
        auto g = [&](int type, double hz) { st.type = type; auto x = sine((float)hz, 0.1f, 24000); auto y = run(st, x); return goertzelDb(y.data() + 12000, 8192, hz) - goertzelDb(x.data() + 12000, 8192, hz); };
        const double lpA = g(AutoWah::kLowPass, 150), lpB = g(AutoWah::kLowPass, 6000), hpA = g(AutoWah::kHighPass, 150), hpB = g(AutoWah::kHighPass, 6000);
        CHECK(lpA > lpB + 25.0 && hpB > hpA + 25.0, "passa-basso: %.1f dB a 150 Hz, %.1f dB a 6 kHz; passa-alto: %.1f e %.1f dB", lpA, lpB, hpA, hpB);
    }
    {   // passa-banda: girando il Q il volume (rumore a banda larga) resta quello; la voce Basso tiene la fondamentale
        double lo = 1e9, hi = -1e9;
        for (float q : {0.0f, 0.5f, 1.0f}) {
            AutoWah::Settings st; st.mode = AutoWah::kManual; st.freq01 = 0.5f; st.q01 = q;
            auto x = noise(48000, 0.3f, 5); auto y = run(st, x);
            const double d = rmsDb(y.data() + 4800, 43200) - rmsDb(x.data() + 4800, 43200);
            lo = std::min(lo, d); hi = std::max(hi, d);
        }
        auto fund = [&](int voice) {
            AutoWah::Settings st; st.mode = AutoWah::kManual; st.freq01 = 0.5f; st.voice = voice;
            auto x = sine(41.2f, 0.2f, 48000); auto y = run(st, x);
            return goertzelDb(y.data() + 16000, 16384, 41.2) - goertzelDb(x.data() + 16000, 16384, 41.2);
        };
        const double fb = fund(1), fg = fund(0);
        CHECK(hi - lo < 2.0 && fb > -3.0 && fg < -20.0, "passa-banda: volume col Q fra %.1f e %.1f dB; Mi basso (41 Hz) %.1f dB con voce Basso, %.1f dB con Chitarra",
              lo, hi, fb, fg);
    }
    {   // inviluppo: suonare forte apre il filtro (più acuti) rispetto a suonare piano; direzione giù lo chiude
        auto centroid = [&](const AutoWah::Settings& st, float amp) {
            auto x = noise(48000, amp, 7); auto y = run(st, x);
            double lo = 0, hi = 0;
            for (double f = 200; f < 700; f *= 1.2) lo += std::pow(10.0, goertzelDb(y.data() + 20000, 16384, f) / 10.0);
            for (double f = 1500; f < 3000; f *= 1.2) hi += std::pow(10.0, goertzelDb(y.data() + 20000, 16384, f) / 10.0);
            return 10.0 * std::log10(hi / lo);
        };
        AutoWah::Settings st; st.mode = AutoWah::kEnvelope; st.type = AutoWah::kBandPass; st.freq01 = 0.1f; st.range01 = 0.9f; st.sens01 = 0.5f;
        const double loud = centroid(st, 0.5f), soft = centroid(st, 0.01f);
        st.down = true; st.freq01 = 0.9f;
        const double loudDown = centroid(st, 0.5f), softDown = centroid(st, 0.01f);
        CHECK(loud > soft + 6.0 && loudDown < softDown - 6.0, "inviluppo: forte/piano = %.1f/%.1f dB (su), %.1f/%.1f dB (giù) di rapporto acuti/medio-bassi", loud, soft, loudDown, softDown);
    }
    {   // reattività: la plettrata apre subito, l'accento ridiscende al livello, a suono fermo torna giù in Decay
        AutoWah::Settings st; st.freq01 = 0.3f; st.range01 = 0.7f; st.sens01 = 0.5f; st.attackMs = 5.0f; st.decayMs = 200.0f;
        std::vector<float> x = sine(220.0f, 0.25f, 48000); // −12 dBFS, il picco della calibrazione d'ingresso
        x.resize(96000, 0.0f);
        const auto pos = track(st, x);
        const float at30 = *std::max_element(pos.begin(), pos.begin() + 1440);
        const float hold = pos[47000];                       // dopo 1 s di nota ferma: solo il livello
        const float want = 0.3f + 0.7f * 0.4f;               // livello pieno × (1 − peso dell'accento)
        int back = -1;                                       // campioni dopo lo stop per tornare alla partenza
        for (size_t i = 48000; i < pos.size(); ++i) if (pos[i] < 0.31f) { back = static_cast<int>(i) - 48000; break; }
        CHECK(at30 > 0.85f && std::fabs(hold - want) < 0.04f && back > 0 && back < 0.35f * kFs,
              "apre in 30 ms fino a %.2f, nota tenuta %.2f (atteso %.2f), torna giù %.0f ms dopo lo stop (Decay 200)", at30, hold, want, back * 1000.0f / kFs);
    }
    {   // dinamica e Sens: plettrate da −42 a −18 dBFS danno aperture crescenti (a Sens 0,5 da −18 in su è tutto aperto);
        // più Sens apre di più la stessa nota
        AutoWah::Settings st; st.freq01 = 0.0f; st.range01 = 1.0f; st.sens01 = 0.5f;
        auto peakPos = [&](const AutoWah::Settings& s2, float amp) { auto p = track(s2, pluck(196.0f, amp, 0.4f, 0.6f)); return *std::max_element(p.begin(), p.end()); };
        float prev = -1.0f; bool rising = true; char buf[96]; std::string txt;
        for (float db : {-42.0f, -36.0f, -30.0f, -24.0f, -18.0f}) {
            const float p = peakPos(st, dbToGain(db));
            rising = rising && p > prev + 0.04f; prev = p;
            std::snprintf(buf, sizeof buf, "%s%.0f dB→%.2f", txt.empty() ? "" : ", ", db, p); txt += buf;
        }
        AutoWah::Settings lo = st, hi = st; lo.sens01 = 0.2f; hi.sens01 = 0.8f;
        const float pLo = peakPos(lo, dbToGain(-24.0f)), pHi = peakPos(hi, dbToGain(-24.0f));
        const float pTop = peakPos(st, dbToGain(-12.0f));
        CHECK(rising && pTop > prev - 0.02f && pHi > pLo + 0.25f, "aperture per dinamica: %s, −12 dB→%.2f; nota a −24 dBFS con Sens 0,2/0,8: %.2f/%.2f",
              txt.c_str(), pTop, pLo, pHi);
    }
    {   // legato: note attaccate allo stesso volume, ognuna riapre il filtro (prima restava in cima o quasi fermo)
        AutoWah::Settings st; st.decayMs = 250.0f;
        std::vector<float> x;
        const float notes[] = {330.0f, 392.0f, 440.0f, 494.0f, 587.0f, 494.0f, 440.0f, 392.0f};
        for (float f : notes) { auto n = pluck(f, dbToGain(-18.0f), 0.15f, 0.15f); x.insert(x.end(), n.begin(), n.end()); }
        const auto pos = track(st, x);
        float worst = 1.0f;
        for (int k = 1; k < 8; ++k) {
            const size_t s0 = static_cast<size_t>(k * 0.15f * kFs);
            const float before = pos[s0 - 1], top = *std::max_element(pos.begin() + s0, pos.begin() + s0 + 2400);
            worst = std::min(worst, top - before);
        }
        CHECK(worst > 0.12f, "legato a sedicesimi (100 bpm): ogni nota riapre il filtro di almeno %.2f (minimo richiesto 0,12)", worst);
    }
    {   // nessuna ondulazione: Mi basso (41 Hz) tenuto, con voce Basso e anche con Chitarra
        std::vector<float> x(96000);
        for (size_t i = 0; i < x.size(); ++i) { const float t = i / kFs; x[i] = 0.2f * (std::sin(2 * kPi * 41.2f * t) + 0.5f * std::sin(2 * kPi * 82.4f * t + 0.7f)) * std::exp(-t); }
        for (int voice : {1, 0}) {
            AutoWah::Settings st; st.voice = voice; st.decayMs = 60.0f; st.attackMs = 2.0f;
            const auto pos = track(st, x);
            double worst = 0;  // escursione picco-picco su finestre di 50 ms, tolta la discesa lenta della nota
            for (size_t o = 24000; o + 2400 < 90000; o += 2400) {
                const auto [mn, mx] = std::minmax_element(pos.begin() + o, pos.begin() + o + 2400);
                worst = std::max(worst, (double)(*mx - *mn) - std::fabs(pos[o + 2399] - pos[o]));
            }
            const double cents = worst * 1200.0 * std::log2(3200.0 / 280.0);
            CHECK(cents < (voice ? 10.0 : 25.0), "Mi basso tenuto, voce %s: ondulazione del filtro %.1f cent picco-picco", voice ? "Basso" : "Chitarra", cents);
        }
    }
    {   // LFO: la posizione oscilla alla frequenza richiesta
        AutoWah::Settings st; st.mode = AutoWah::kLfo; st.rateHz = 2.0f; st.freq01 = 0.2f; st.range01 = 0.6f;
        AutoWah w; w.prepare(kFs); w.set(st);
        std::vector<float> x(48000, 0.1f), pos;
        for (size_t o = 0; o < x.size(); o += 4) { w.process(x.data() + o, 4); pos.push_back(w.position()); }
        int ups = 0; const float mid = 0.5f * (*std::min_element(pos.begin() + 1000, pos.end()) + *std::max_element(pos.begin() + 1000, pos.end()));
        for (size_t i = 1001; i < pos.size(); ++i) ups += (pos[i - 1] <= mid && pos[i] > mid) ? 1 : 0;
        const float mn = *std::min_element(pos.begin() + 1000, pos.end()), mx = *std::max_element(pos.begin() + 1000, pos.end());
        CHECK(ups >= 1 && ups <= 2 && mn < 0.3f && mx > 0.7f, "LFO 2 Hz: posizione %.2f…%.2f, %d cicli completi nell'ultimo mezzo secondo", mn, mx, ups);
    }
    {   // mix 0 = trasparente; blocchi diversi = stessa uscita; stabile con tutti i parametri estremi
        AutoWah::Settings st; st.mix01 = 0.0f;
        auto x = noise(9600, 0.3f); auto y = run(st, x);
        double worst = 0; for (size_t i = 0; i < x.size(); ++i) worst = std::max(worst, (double)std::fabs(x[i] - y[i]));
        CHECK(worst < 1e-7, "mix 0: identico all'ingresso (%.1e)", worst);
        double diff = 0; bool ok = true;
        for (int v = 0; v < 2; ++v) for (int m = 0; m < 3; ++m) for (int t = 0; t < 3; ++t) {
            AutoWah::Settings q; q.voice = v; q.mode = m; q.type = t; q.q01 = 1.0f; q.sens01 = 1.0f; q.range01 = 1.0f; q.freq01 = 0.5f; q.rateHz = 9.0f; q.attackMs = 1.0f;
            auto a = run(q, noise(30000, 0.5f, 4), 128), b = run(q, noise(30000, 0.5f, 4), 37);
            for (size_t i = 0; i < a.size(); ++i) diff = std::max(diff, (double)std::fabs(a[i] - b[i]));
            ok = ok && finiteAll(a) && peak(a) < 20.0f;
        }
        CHECK(ok && diff < 1e-5, "tutti i modi, i tipi e le voci: finiti e limitati, blocchi 128/37 uguali (%.1e)", diff);
    }
}

// ---------------------------------------------------------------------------------------- rotary (Leslie)

struct RotaryRun { std::vector<float> L, R; };
/// Rotary con impostazioni fisse; [startSpeed] = velocità di regime dei rotori all'inizio (-1 = la stessa di s.speed).
static RotaryRun runRotary(const std::vector<float>& x, const Rotary::Settings& s, int startSpeed = -1, int bs = 128, float fs = kFs) {
    Rotary r; r.prepare(fs, 512);
    r.set(s); r.resetMotion(startSpeed < 0 ? s.speed : startSpeed); r.clear();
    RotaryRun o; o.L.assign(x.size(), 0.0f); o.R.assign(x.size(), 0.0f);
    for (size_t i = 0; i < x.size(); i += bs) {
        const int n = static_cast<int>(std::min<size_t>(bs, x.size() - i));
        r.process(x.data() + i, o.L.data() + i, o.R.data() + i, n);
    }
    return o;
}
static Rotary::Settings rotarySet(int speed, float drive = 0.0f, float balance = 0.5f, float volumeDb = 0.0f) {
    Rotary::Settings s; s.speed = speed; s.drive01 = drive; s.balance01 = balance; s.volumeDb = volumeDb; return s;
}
/// Potenza di una componente (Goertzel con finestra di Hann) su x[from, from + n).
static double tonePower(const std::vector<float>& x, int from, int n, double hz, double fs = kFs) {
    const double w = 2 * M_PI * hz / fs, c = 2 * std::cos(w);
    double s1 = 0, s2 = 0;
    for (int i = 0; i < n; ++i) {
        const double win = 0.5 - 0.5 * std::cos(2 * M_PI * i / (n - 1));
        const double s = x[from + i] * win + c * s1 - s2; s2 = s1; s1 = s;
    }
    const double re = s1 - s2 * std::cos(w), im = s2 * std::sin(w);
    return re * re + im * im;
}
/// Inviluppo: valore efficace (dB) su finestre di [win] campioni da [from].
static std::vector<float> envelopeDb(const std::vector<float>& y, int from, int win) {
    std::vector<float> e;
    for (size_t i = from; i + win <= y.size(); i += win) e.push_back(static_cast<float>(rmsDb(y.data() + i, win)));
    return e;
}
/// Ritardo (in finestre) del massimo dell'autocorrelazione dell'inviluppo fra [minLag] e [maxLag].
static int envelopePeriod(const std::vector<float>& e, int minLag, int maxLag) {
    double mean = 0; for (float v : e) mean += v; mean /= e.size();
    int best = minLag; double bestC = -1e30;
    for (int lag = minLag; lag <= maxLag; ++lag) {
        double c = 0; for (size_t i = lag; i < e.size(); ++i) c += (e[i] - mean) * (e[i - lag] - mean);
        if (c > bestC) { bestC = c; best = lag; }
    }
    return best;
}
/// Accordi di corde pizzicate (Karplus-Strong) con una «cassa» 80 Hz – 5 kHz: un segnale da chitarra dopo ampli e IR.
static std::vector<float> pluckedChords(int seconds) {
    const int N = static_cast<int>(kFs) * seconds;
    std::vector<float> y(N, 0.0f);
    const float chords[4][4] = {{82.4f, 123.5f, 164.8f, 207.7f}, {110.0f, 164.8f, 220.0f, 277.2f},
                                {146.8f, 220.0f, 293.7f, 370.0f}, {98.0f, 146.8f, 196.0f, 246.9f}};
    std::mt19937 g(1); std::uniform_real_distribution<float> u(-1, 1);
    for (int beat = 0; beat * 12000 < N; ++beat) {
        const float* ch = chords[(beat / 4) % 4];
        for (int s = 0; s < 4; ++s) {
            const int L = static_cast<int>(kFs / ch[s]);
            std::vector<float> buf(L); for (auto& v : buf) v = 0.3f * u(g);
            const int start = beat * 12000 + s * 300; float prev = 0;
            for (int i = 0; i < 24000 && start + i < N; ++i) { const int k = i % L; const float v = buf[k]; buf[k] = 0.498f * (v + prev); prev = v; y[start + i] += v; }
        }
    }
    Biquad hp, lp, pk;
    hp.design(Biquad::Type::HighPass, kFs, 80, 0, 0.7f); lp.design(Biquad::Type::LowPass, kFs, 5000, 0, 0.7f); pk.design(Biquad::Type::Peaking, kFs, 2000, 4, 1.0f);
    float m = 0; for (auto& v : y) { v = pk.tick(lp.tick(hp.tick(v))); m = std::max(m, std::fabs(v)); }
    for (auto& v : y) v *= 0.4f / m; // picco -8 dBFS
    return y;
}

static void testRotary() {
    printf("\n[Rotary (Leslie)]\n");
    // --- velocità di regime, inerzia (tromba leggera, tamburo pesante) e Brake che li ferma davvero ---
    {
        Rotary r; r.prepare(kFs, 512);
        r.set(rotarySet(Rotary::kSlow)); r.resetMotion(Rotary::kSlow); r.clear();
        CHECK(r.hornHz() == Rotary::kHornSlowHz && r.drumHz() == Rotary::kDrumSlowHz, "Slow: tromba %.2f Hz, tamburo %.2f Hz", r.hornHz(), r.drumHz());
        std::vector<float> z(480, 0.0f), L(480), R(480);
        auto until = [&](const std::function<bool()>& done, int maxBlocks) {
            for (int b = 0; b < maxBlocks; ++b) { r.process(z.data(), L.data(), R.data(), 480); if (done()) return (b + 1) * 0.01; }
            return -1.0;
        };
        r.set(rotarySet(Rotary::kFast));
        const float h90 = Rotary::kHornSlowHz + 0.9f * (Rotary::kHornFastHz - Rotary::kHornSlowHz);
        const float d90 = Rotary::kDrumSlowHz + 0.9f * (Rotary::kDrumFastHz - Rotary::kDrumSlowHz);
        const double tHorn = until([&] { return r.hornHz() >= h90; }, 1000);
        r.set(rotarySet(Rotary::kSlow)); r.resetMotion(Rotary::kSlow); r.set(rotarySet(Rotary::kFast));
        const double tDrum = until([&] { return r.drumHz() >= d90; }, 1000);
        until([] { return false; }, 600);
        CHECK(tHorn > 0.3 && tHorn < 1.2 && tDrum > 2.0 && tDrum < 5.0 && r.hornHz() == Rotary::kHornFastHz && r.drumHz() == Rotary::kDrumFastHz,
              "Slow → Fast: tromba al 90 %% in %.2f s, tamburo in %.2f s; poi %.2f / %.2f Hz", tHorn, tDrum, r.hornHz(), r.drumHz());
        r.set(rotarySet(Rotary::kSlow));
        const double hDown = until([&] { return r.hornHz() <= Rotary::kHornSlowHz + 0.1f * (Rotary::kHornFastHz - Rotary::kHornSlowHz); }, 1000);
        r.set(rotarySet(Rotary::kFast)); r.resetMotion(Rotary::kFast); r.set(rotarySet(Rotary::kSlow));
        const double dDown = until([&] { return r.drumHz() <= Rotary::kDrumSlowHz + 0.1f * (Rotary::kDrumFastHz - Rotary::kDrumSlowHz); }, 1000);
        CHECK(hDown > 0.4 && hDown < 2.0 && dDown > hDown && dDown < 5.0, "Fast → Slow: tromba al 90 %% in %.2f s, tamburo in %.2f s", hDown, dDown);
        r.set(rotarySet(Rotary::kFast)); r.resetMotion(Rotary::kFast); r.set(rotarySet(Rotary::kBrake));
        const double hStop = until([&] { return r.hornHz() == 0.0f; }, 1000);
        r.set(rotarySet(Rotary::kFast)); r.resetMotion(Rotary::kFast); r.set(rotarySet(Rotary::kBrake));
        const double dStop = until([&] { return r.drumHz() == 0.0f; }, 1000);
        CHECK(hStop > 0.5 && hStop < 2.5 && dStop > hStop && dStop < 6.0, "Fast → Brake: tromba ferma in %.2f s, tamburo in %.2f s", hStop, dStop);
    }
    // --- Doppler: spettro di un seno a 3 kHz sulla tromba. Fermo = una riga sola; in moto l'energia si allarga, ma mai
    //     oltre lo spostamento massimo della bocca (r·ω/c), più le bande laterali della modulazione d'ampiezza ---
    {
        const int N = static_cast<int>(kFs) * 3, from = static_cast<int>(kFs), M = N - from;
        const auto x = sine(3000.0f, 0.25f, N);
        double core[3] = {}, beyond[3] = {}, limit[3] = {};
        for (int sp = 0; sp < 3; ++sp) {
            const auto o = runRotary(x, rotarySet(sp, 0.0f, 1.0f));
            const double rot = sp == Rotary::kFast ? Rotary::kHornFastHz : (sp == Rotary::kSlow ? Rotary::kHornSlowHz : 0.0);
            limit[sp] = 3000.0 * Rotary::kHornRadius * 2 * M_PI * rot / Rotary::kSoundSpeed;
            double tot = 0;
            for (double f = 3000 - 120; f <= 3000 + 120; f += 0.5) {
                const double pw = tonePower(o.L, from, M, f);
                tot += pw;
                if (std::fabs(f - 3000) <= 1.0) core[sp] += pw;
                if (std::fabs(f - 3000) > 1.15 * limit[sp] + 3 * rot + 2) beyond[sp] += pw;
            }
            core[sp] /= tot; beyond[sp] /= tot;
        }
        CHECK(core[1] > 0.999, "Brake: il seno resta un seno (%.2f %% dell'energia entro ±1 Hz)", 100 * core[1]);
        CHECK(core[2] < 0.3 && beyond[2] < 5e-4 && limit[2] > 45 && limit[2] < 60,
              "Fast: spostamento d'intonazione fino a ±%.0f Hz (±%.1f %%): entro ±1 Hz solo %.1f %%, oltre il limite %.3f %%",
              limit[2], 100 * limit[2] / 3000, 100 * core[2], 100 * beyond[2]);
        CHECK(core[0] < 0.6 && core[0] > core[2] && beyond[0] < 5e-4, "Slow: modulazione più lenta e stretta (entro ±1 Hz %.1f %%, oltre ±%.1f Hz %.3f %%)",
              100 * core[0], limit[0], 100 * beyond[0]);
    }
    // --- modulazione d'ampiezza: profonda e alla velocità di ogni rotore; ferma in Brake ---
    {
        const int N = static_cast<int>(kFs) * 4, from = static_cast<int>(kFs), win = 240; // finestre da 5 ms (periodi interi)
        const auto hornIn = sine(2000.0f, 0.25f, N), drumIn = sine(200.0f, 0.25f, N);
        const auto horn = runRotary(hornIn, rotarySet(Rotary::kFast, 0.0f, 1.0f));
        const auto drum = runRotary(drumIn, rotarySet(Rotary::kFast, 0.0f, 0.0f));
        const auto stop = runRotary(hornIn, rotarySet(Rotary::kBrake, 0.0f, 1.0f));
        const auto eh = envelopeDb(horn.L, from, win), ed = envelopeDb(drum.L, from, win), es = envelopeDb(stop.L, from, win);
        auto range = [](const std::vector<float>& e) { return *std::max_element(e.begin(), e.end()) - *std::min_element(e.begin(), e.end()); };
        const double ph = envelopePeriod(eh, 20, 48) * win / kFs, pd = envelopePeriod(ed, 20, 48) * win / kFs; // 100…240 ms
        CHECK(range(eh) > 8.0 && std::fabs(ph - 1.0 / Rotary::kHornFastHz) < 0.008,
              "tromba a Fast: inviluppo di %.1f dB, periodo %.3f s (un giro: %.3f s)", range(eh), ph, 1.0 / Rotary::kHornFastHz);
        CHECK(range(ed) > 3.0 && std::fabs(pd - 1.0 / Rotary::kDrumFastHz) < 0.008,
              "tamburo a Fast: inviluppo di %.1f dB, periodo %.3f s (un giro: %.3f s)", range(ed), pd, 1.0 / Rotary::kDrumFastHz);
        CHECK(range(es) < 0.05, "Brake: inviluppo fermo (%.3f dB)", range(es));
    }
    // --- Balance: 0 solo tamburo (bassi), 1 solo tromba (acuti), 0,5 entrambi pieni; 0,25 = tromba a metà ---
    {
        const int N = static_cast<int>(kFs) * 2, from = static_cast<int>(kFs);
        const auto hiIn = sine(3000.0f, 0.25f, N), loIn = sine(150.0f, 0.25f, N);
        // (rotori fermi: si misura la somma dei due microfoni, così la direzione in cui la tromba si è fermata non conta)
        auto lvl = [&](const std::vector<float>& x, float bal) {
            const auto o = runRotary(x, rotarySet(Rotary::kBrake, 0.0f, bal));
            std::vector<float> m(o.L.size()); for (size_t i = 0; i < m.size(); ++i) m[i] = 0.5f * (o.L[i] + o.R[i]);
            return rmsDb(m.data() + from, N - from);
        };
        const double in = rmsDb(hiIn.data() + from, N - from);
        const double hi0 = lvl(hiIn, 0.0f), hi5 = lvl(hiIn, 0.5f), hi25 = lvl(hiIn, 0.25f), lo1 = lvl(loIn, 1.0f), lo5 = lvl(loIn, 0.5f), lo75 = lvl(loIn, 0.75f);
        CHECK(hi0 - in < -40 && lo1 - in < -40 && hi5 - in > -12 && lo5 - in > -12,
              "Balance agli estremi: 3 kHz col solo tamburo %.0f dB, 150 Hz con la sola tromba %.0f dB (al centro %.1f / %.1f dB)", hi0 - in, lo1 - in, hi5 - in, lo5 - in);
        CHECK(std::fabs(hi5 - hi25 - 6.02) < 0.3 && std::fabs(lo5 - lo75 - 6.02) < 0.3, "Balance 0,25 / 0,75: l'altro rotore a metà (%.2f / %.2f dB)", hi5 - hi25, lo5 - lo75);
    }
    // --- Drive (stadio valvolare da solo): pulito al minimo, saturo al massimo, stesso valore efficace al riferimento ---
    {
        auto pre = [&](float drive, float amp, double& thd, double& gainDb) {
            const int N = static_cast<int>(kFs) * 2, from = static_cast<int>(kFs);
            const auto x = sine(500.0f, amp, N);
            std::vector<float> y(x.size());
            RotaryPreamp a; a.prepare(kFs, 512); a.set(drive); a.clear();
            for (int o = 0; o < N; o += 128) a.process(x.data() + o, y.data() + o, std::min(128, N - o));
            double h = 0; for (int k = 2; k <= 9; ++k) h += tonePower(y, from, N - from, 500.0 * k);
            thd = 10 * std::log10(h / tonePower(y, from, N - from, 500.0));
            gainDb = rmsDb(y.data() + from, N - from) - rmsDb(x.data() + from, N - from);
        };
        double t0, g0, t0s, g0s, t1, g1, t1s, g1s, tm, gm;
        pre(0.0f, 0.5f, t0, g0); pre(0.0f, 0.01f, t0s, g0s); pre(1.0f, 0.25f, t1, g1); pre(1.0f, 0.02f, t1s, g1s); pre(0.5f, 0.25f, tm, gm);
        CHECK(t0 < -40 && std::fabs(g0) < 0.2 && std::fabs(g0s) < 0.1, "Drive 0: THD %.1f dB a -6 dBFS, guadagno %+.2f dB (segnali piccoli %+.2f dB)", t0, g0, g0s);
        CHECK(t1 > -14 && tm < -20 && t1 > tm && std::fabs(g1) < 0.2 && std::fabs(gm) < 0.2,
              "Drive 1: THD %.1f dB (Drive 0,5: %.1f dB); seno a -12 dBFS sempre allo stesso livello (%+.2f / %+.2f dB)", t1, tm, g1, gm);
        CHECK(g1s > 7.5, "Drive 1: i suoni deboli salgono (compressione da ampli spinto): %+.1f dB a -34 dBFS", g1s);
    }
    // --- Volume, livello con la chitarra, stereo ---
    {
        const auto g = pluckedChords(8);
        const int from = static_cast<int>(kFs), n = static_cast<int>(g.size()) - from;
        const double in = rmsDb(g.data() + from, n);
        for (int sp : {Rotary::kSlow, Rotary::kFast}) {
            Rotary::Settings s = rotarySet(sp); s.drive01 = Rotary::Settings{}.drive01;
            const auto o = runRotary(g, s);
            const double l = rmsDb(o.L.data() + from, n) - in, r = rmsDb(o.R.data() + from, n) - in;
            const double c = correlation(o.L, o.R, from);
            // due microfoni sulla tromba a 120°: stereo largo ma mai in opposizione
            CHECK(std::fabs(l) < 1.0 && std::fabs(r) < 1.0 && c > 0.05 && c < 0.9,
                  "accordi di chitarra, %s: livello %+.2f / %+.2f dB rispetto all'ingresso, correlazione L/R %.2f", sp == Rotary::kFast ? "Fast" : "Slow", l, r, c);
        }
        const auto a = runRotary(g, rotarySet(Rotary::kSlow)), b = runRotary(g, rotarySet(Rotary::kSlow, 0.0f, 0.5f, 6.0f));
        const double dv = rmsDb(b.L.data() + from, n) - rmsDb(a.L.data() + from, n);
        CHECK(std::fabs(dv - 6.0) < 0.05, "Volume +6 dB: %+.2f dB", dv);
    }
    // --- latenza: un impulso arriva entro ~1 ms (percorso diretto), niente prima ---
    {
        std::vector<float> x(4800, 0.0f); x[200] = 1.0f;
        int first = -1, peakAt = 0; float pk = 0;
        for (int sp : {Rotary::kBrake, Rotary::kFast}) {
            const auto o = runRotary(x, rotarySet(sp));
            for (int i = 0; i < 4800; ++i) {
                const float v = std::max(std::fabs(o.L[i]), std::fabs(o.R[i]));
                if (first < 0 && v > 1e-3f) first = i;
                if (v > pk) { pk = v; peakAt = i; }
            }
        }
        CHECK(first >= 200 && first - 200 < 48 && peakAt - 200 < 72, "impulso: primo suono dopo %.2f ms, picco dopo %.2f ms", (first - 200) / 48.0, (peakAt - 200) / 48.0);
    }
    // --- uscita indipendente dalla dimensione del blocco (anche durante l'accelerazione) e stabile ---
    {
        const auto x = noise(static_cast<int>(44100 * 1.5), 0.3f, 4);
        const Rotary::Settings s = rotarySet(Rotary::kFast, 0.6f, 0.4f, 3.0f);
        const auto a = runRotary(x, s, Rotary::kSlow, 128, 44100.0f), b = runRotary(x, s, Rotary::kSlow, 89, 44100.0f), c = runRotary(x, s, Rotary::kSlow, 1, 44100.0f);
        double worst = 0;
        for (size_t i = 0; i < x.size(); ++i) worst = std::max({worst, (double)std::fabs(a.L[i] - b.L[i]), (double)std::fabs(a.R[i] - c.R[i])});
        CHECK(worst < 1e-6 && finiteAll(a.L) && finiteAll(a.R), "blocchi da 128/89/1 a 44,1 kHz durante l'accelerazione: uscite uguali (%.1e)", worst);
    }
    {
        std::mt19937 rng(11); std::uniform_real_distribution<float> u(0, 1);
        bool ok = true; float pkMax = 0;
        for (float fs : {44100.0f, 48000.0f, 96000.0f}) {
            Rotary r; r.prepare(fs, 512);
            const auto x = noise(static_cast<int>(fs * 6), 0.9f, 8);
            std::vector<float> L(x.size()), R(x.size());
            for (size_t o = 0; o < x.size(); o += 256) {
                if ((o / 256) % 40 == 0) r.set(rotarySet(static_cast<int>(u(rng) * 3), u(rng), u(rng), -24.0f + 36.0f * u(rng)));
                const int n = static_cast<int>(std::min<size_t>(256, x.size() - o));
                r.process(x.data() + o, L.data() + o, R.data() + o, n);
            }
            ok = ok && finiteAll(L) && finiteAll(R);
            pkMax = std::max({pkMax, peak(L), peak(R)});
        }
        CHECK(ok && pkMax < 20.0f, "44,1 / 48 / 96 kHz, parametri casuali (velocità, Drive, Balance, Volume fino a +12 dB), rumore a 0,9: uscita finita (picco %.2f)", pkMax);
        Rotary r; r.prepare(kFs, 512); r.set(rotarySet(Rotary::kFast, 1.0f)); r.clear();
        std::vector<float> z(48000, 0.0f), L(z.size()), R(z.size());
        r.process(z.data(), L.data(), R.data(), 512);
        bool silent = true; for (int i = 0; i < 512; ++i) silent = silent && L[i] == 0.0f && R[i] == 0.0f;
        CHECK(silent, "silenzio dopo la pulizia: uscita esattamente zero (niente rumore né valori sporchi)");
    }
}

static void testModulation() {
    printf("\n[Chorus / Phaser / Boost]\n");
    for (int m = 0; m < Chorus::kNumModes; ++m) {
        Chorus c; c.prepare(kFs); c.setParams(m, 1.5f, 1.0f, 1.0f);
        auto x = sine(440, 0.5f, 48000); std::vector<float> L(x.size()), R(x.size());
        for (size_t o = 0; o < x.size(); o += 128) c.process(x.data() + o, L.data() + o, R.data() + o, 128);
        double diff = 0; for (size_t i = 0; i < L.size(); ++i) diff = std::max(diff, (double)std::fabs(L[i] - R[i]));
        CHECK(finiteAll(L) && peak(L) < 1.5f, "chorus modo %d: picco %.2f, differenza L/R %.2f", m, peak(L), diff);
    }
    for (int st = 0; st < 4; ++st) {
        Phaser ph; ph.prepare(kFs); ph.setParams(st, 0.5f, 1.0f, 0.9f, 0.5f);
        auto L = noise(48000 * 4, 0.3f), R = L;
        for (size_t o = 0; o < L.size(); o += 128) ph.process(L.data() + o, R.data() + o, 128);
        CHECK(finiteAll(L) && peak(L) < 2.0f, "phaser %d stadi, feedback 0.9: stabile (picco %.2f)", Phaser::kStageOptions[st], peak(L));
    }
    {   // phaser statico (rate quasi zero): deve creare un notch profondo
        Phaser ph; ph.prepare(kFs); ph.setParams(0, 0.02f, 0.0f, 0.0f, 0.5f);
        auto x = sine(1, 0, 10); (void)x;
        double minG = 0;
        for (float f = 100; f < 8000; f *= 1.05f) {
            Phaser q; q.prepare(kFs); q.setParams(0, 0.02f, 0.0f, 0.0f, 0.5f);
            auto L = sine(f, 0.5f, 9600), R = L;
            for (size_t o = 0; o < L.size(); o += 128) q.process(L.data() + o, R.data() + o, 128);
            minG = std::min(minG, 20 * std::log10(peak(L, 4800) / 0.5));
        }
        CHECK(minG < -20, "phaser: notch di %.1f dB", minG);
    }
    {   // phaser a blocchi qualsiasi (89 = callback a 44,1 kHz, 1, 37): stessa uscita che a blocchi da 96 (prima il LFO
        // ripartiva a ogni blocco e con 89 campioni correva l'8 % più veloce)
        auto runPh = [&](int bs) {
            Phaser ph; ph.prepare(44100.0f); ph.setParams(2, 1.0f, 0.8f, 0.5f, 0.5f);
            auto L = noise(44100 * 2, 0.3f, 4), R = L;
            for (size_t o = 0; o < L.size(); o += static_cast<size_t>(bs)) {
                const int n = static_cast<int>(std::min<size_t>(static_cast<size_t>(bs), L.size() - o));
                ph.process(L.data() + o, R.data() + o, n);
            }
            return L;
        };
        const auto ref = runPh(96);
        double worst = 0.0;
        for (int bs : {89, 1, 37, 128}) {
            const auto y = runPh(bs);
            for (size_t i = 0; i < y.size(); ++i) worst = std::max(worst, static_cast<double>(std::fabs(y[i] - ref[i])));
        }
        CHECK(worst < 1e-6, "phaser: uscita diversa con blocchi diversi (differenza %.2e)", worst);
    }
    for (int t = 0; t < Boost::kNumTypes; ++t) {
        Boost b; b.prepare(kFs); b.setParams(t, 12.0f);
        auto x = sine(1000, dbToGain(-30), 24000);
        blocks(x, [&](float* p, int n) { b.process(p, n); });
        CHECK(finiteAll(x), "boost tipo %d +12 dB @1 kHz: guadagno %.1f dB", t, 20 * std::log10(peak(x, 12000) / dbToGain(-30)));
    }
}

// ------------------------------------------- catena completa -------------------------------------------
static std::string readFile(const char* p) { std::ifstream f(p); std::stringstream s; s << f.rdbuf(); return s.str(); }

static void testChain(const char* modelPath) {
    using namespace engine;
    printf("\n[Catena completa]\n");
    const double fs = 48000;
    ParamStore ps;
    EffectChain chain; chain.prepare(fs, ps);
    bool haveModel = false;
    if (modelPath) {
        const std::string json = readFile(modelPath);
        std::string err;
        for (int s = 0; s < 2; ++s) {
            auto m = NamSlot::build(json, fs, EffectChain::kMaxBlock, 0.0, err);
            if (m) { chain.slot(s).install(std::move(m), false); haveModel = true; }
            else printf("  (modello non caricato: %s)\n", err.c_str());
        }
    }
    for (int id : {kGateOn, kCompOn, kBoostOn, kDriveOn, kEqOn, kChorusOn, kPhaserOn, kDelayOn, kReverbOn, kTremoloOn, kWahOn, kPitchOn, kRotaryOn}) ps.set(id, 1);
    ps.set(kDelayMulti, 1); ps.set(kDelayPingPong, 1); ps.set(kDelayModel, 2); ps.set(kDelayShimmer, 0.3f);
    ps.set(kReverbType, 4); ps.set(kChorusMode, 1); ps.set(kPhaserStages, 3); ps.set(kCompMode, 2); ps.set(kRotarySpeed, 2);

    const int N = 48000 * 6;
    auto in = noise(N, 0.2f, 11);
    std::vector<float> L(N), R(N);
    auto bench = [&](const char* label) {
        auto t0 = std::chrono::steady_clock::now();
        for (int o = 0; o < N; o += 96) chain.process(in.data() + o, L.data() + o, R.data() + o, std::min(96, N - o), ps);
        const double el = std::chrono::duration<double>(std::chrono::steady_clock::now() - t0).count();
        const double load = 100.0 * el / (N / fs);
        printf("       %-48s carico %5.1f%% di un core\n", label, load);
        return finiteAll(L) && finiteAll(R) && peak(L) <= 1.0f;
    };
    CHECK(bench(haveModel ? "TUTTI gli effetti + 2x A2-Lite" : "TUTTI gli effetti (senza NAM)"), "catena completa: uscita finita e <= 0 dBFS");
    if (haveModel) {
        chain.slot(0).setSlimSize(1.0); chain.slot(1).setSlimSize(1.0);
        CHECK(bench("TUTTI gli effetti + 2x A2-Full"), "catena completa con A2-Full");
        chain.slot(0).setSlimSize(0.0); chain.slot(1).setSlimSize(0.0);
    }
    {
        // IR libera al massimo (2 s, rumore con coda esponenziale) in coda alla catena stereo con tutti gli effetti accesi
        dsp::IrSource src; src.rate = fs; src.mono.resize(static_cast<size_t>(fs * 3));
        std::mt19937 g(5); std::uniform_real_distribution<float> d(-1, 1);
        for (size_t i = 0; i < src.mono.size(); ++i) src.mono[i] = d(g) * std::exp(-3.0f * static_cast<float>(i) / static_cast<float>(fs));
        std::string err;
        auto f = EffectChain::buildIr(EffectChain::kIrFxSlot, src, fs, err);
        if (f) {
            CHECK(f->truncated && f->seconds <= dsp::kIrFxMaxSeconds + 1e-6, "IR libera: tagliata a %.1f s", f->seconds);
            chain.ir(EffectChain::kIrFxSlot).install(std::move(f), false);
            ps.set(kIrFxOn, 1.0f); ps.set(kIrFxMix, 0.3f);
            CHECK(bench("TUTTI gli effetti + IR libera 2 s stereo"), "catena completa con IR libera");
            ps.set(kIrFxOn, 0.0f);
        } else printf("  (IR libera di prova non costruita: %s)\n", err.c_str());
    }
    for (int id : {kAmp1On, kAmp2On}) ps.set(id, 0);
    CHECK(bench("solo effetti (NAM spenti)"), "solo effetti");
    for (int id : {kGateOn, kCompOn, kBoostOn, kDriveOn, kEqOn, kChorusOn, kPhaserOn, kDelayOn, kReverbOn, kTremoloOn, kWahOn, kPitchOn, kRotaryOn}) ps.set(id, 0);
    bench("tutto spento");

    // Code: spegnendo il delay le ripetizioni continuano, poi l'effetto si ferma da solo
    {
        ParamStore q; EffectChain c; c.prepare(fs, q);
        q.set(kGateOn, 0); q.set(kDelayOn, 1); q.set(kDelayFeedback, 0.5f); q.set(kDelayModel, 0);
        q.set(kDelayTimeMs, 100.0f);
        std::vector<float> x(48000 * 3, 0.0f); x[200] = 0.5f;
        std::vector<float> l(x.size()), r(x.size());
        for (int o = 0; o < 288; o += 96) c.process(x.data() + o, l.data() + o, r.data() + o, 96, q);
        q.set(kDelayOn, 0); // spento subito dopo l'impulso
        for (int o = 288; o < static_cast<int>(x.size()); o += 96) c.process(x.data() + o, l.data() + o, r.data() + o, 96, q);
        const float echo1 = peak(l, 200 + 4800 - 30, 200 + 4800 + 60), echo3 = peak(l, 200 + 14400 - 30, 200 + 14400 + 60);
        const float last = peak(l, static_cast<int>(l.size()) - 4800);
        CHECK(echo1 > 0.02f && echo3 > 0.003f && last < 1e-6f,
              "trails: echi dopo lo spegnimento (1° %.3f, 3° %.4f), poi silenzio totale", echo1, echo3);
    }

    // Mix chitarra/effetto: 0 = solo chitarra, 0.5 = com'è, 1 = solo effetto (delay e riverbero)
    for (int fxKind = 0; fxKind < 2; ++fxKind) {
        const int onId = fxKind == 0 ? kDelayOn : kReverbOn, blendId = fxKind == 0 ? kDelayBlend : kReverbBlend;
        auto run = [&](float blend, float& direct, float& wet, bool& finite) {
            ParamStore q; EffectChain c; c.prepare(fs, q);
            q.set(kGateOn, 0); q.set(onId, 1); q.set(blendId, blend);
            q.set(kDelayTimeMs, 100.0f); q.set(kDelayFeedback, 0.0f); q.set(kDelayMix, 1.0f); q.set(kReverbMix, 1.0f);
            std::vector<float> x(48000, 0.0f); x[200] = 0.5f;
            std::vector<float> l(x.size()), r(x.size());
            for (int o = 0; o < 48000; o += 96) c.process(x.data() + o, l.data() + o, r.data() + o, 96, q);
            direct = peak(l, 190, 260);
            wet = peak(l, 4800 + 100, 24000);
            finite = finiteAll(l) && finiteAll(r);
        };
        float d0, w0, d5, w5, d1, w1; bool f0, f5, f1;
        run(0.0f, d0, w0, f0); run(0.5f, d5, w5, f5); run(1.0f, d1, w1, f1);
        CHECK(f0 && f5 && f1 && d0 > 0.9f * d5 && w0 < 0.001f * w5 + 1e-7f && d1 < 0.001f * d5 + 1e-7f && w1 > 0.9f * w5,
              "mix %s: sinistra %.4f/%.5f, centro %.4f/%.4f, destra %.5f/%.4f (diretto/effetto)",
              fxKind == 0 ? "delay" : "riverbero", d0, w0, d5, w5, d1, w1);
    }

    // ---- file sbagliato scelto come modello: messaggio comprensibile (prima il testo tecnico di nlohmann, in inglese) ----
    {
        std::string err;
        auto m = NamSlot::build(std::string("RIFF\x24\x00\x00\x00WAVEfmt "), fs, EffectChain::kMaxBlock, 0.0, err);
        CHECK(!m && err.find("non è un modello .nam") != std::string::npos, "WAV scelto come modello: \"%s\"", err.c_str());
        err.clear();
        auto m2 = NamSlot::build("{\"version\":\"0.5.4\"}", fs, EffectChain::kMaxBlock, 0.0, err);
        CHECK(!m2 && !err.empty(), "JSON senza architettura: rifiutato (\"%s\")", err.c_str());
    }

    // ---- IR libera (pedale IR): spenta = nessun cambiamento, un impulso = trasparente, mix e livello, mono e stereo ----
    {
        auto runFx = [&](bool chorusOn, bool withIr, float on, float mix, float db, const std::vector<float>& taps,
                         std::vector<float>& oL, std::vector<float>& oR) {
            ParamStore q; EffectChain c;
            c.prepare(fs, q);
            std::string err;
            if (withIr) {
                dsp::IrSource src; src.rate = fs; src.mono = taps;
                auto f = EffectChain::buildIr(EffectChain::kIrFxSlot, src, fs, err);
                if (!f) { printf("  (IR libera non costruita: %s)\n", err.c_str()); return false; }
                c.ir(EffectChain::kIrFxSlot).install(std::move(f), false);
            }
            q.set(kGateOn, 0); q.set(kMasterDb, 0.0f);
            q.set(kChorusOn, chorusOn ? 1.0f : 0.0f); q.set(kChorusMix, 0.5f);
            q.set(kIrFxOn, on); q.set(kIrFxMix, mix); q.set(kIrFxLevelDb, db);
            c.prepare(fs, q);
            auto x = sine(1000, 0.05f, 24000);
            oL.assign(x.size(), 0.0f); oR.assign(x.size(), 0.0f);
            for (int o = 0; o < 24000; o += 96) c.process(x.data() + o, oL.data() + o, oR.data() + o, 96, q);
            return true;
        };
        const std::vector<float> one = {1.0f};
        std::vector<float> two(201, 0.0f); two[0] = 1.0f; two[200] = 1.0f; // due impulsi a 200 campioni, energia unitaria dopo la preparazione
        std::vector<float> b1, b2, a1, a2;
        // mono
        if (runFx(false, false, 0, 1, 0, one, b1, b2) && runFx(false, true, 1, 1, 0, one, a1, a2)) {
            double e = 0.0; for (size_t i = 0; i < b1.size(); ++i) e = std::max(e, (double)std::fabs(b1[i] - a1[i]));
            CHECK(e < 1e-5, "IR libera a un solo impulso = trasparente (errore %.2e)", e);
        }
        std::vector<float> off1, off2;
        if (runFx(false, true, 0, 1, 0, two, off1, off2)) {
            double e = 0.0; for (size_t i = 0; i < b1.size(); ++i) e = std::max(e, (double)std::fabs(b1[i] - off1[i]));
            CHECK(e == 0.0, "IR libera spenta (caricata): nessun cambiamento (errore %.2e)", e);
        }
        std::vector<float> m1, m2, h1, h2;
        if (runFx(false, true, 1, 1, 0, two, m1, m2) && runFx(false, true, 1, 0.5f, 0, two, h1, h2)) {
            const float g = 0.70710678f;
            double e1 = 0.0, e2 = 0.0;
            for (size_t i = 1000; i < b1.size(); ++i) { // dopo l'assestamento
                const float wet = g * (b1[i] + b1[i - 200]);
                e1 = std::max(e1, (double)std::fabs(m1[i] - wet));
                e2 = std::max(e2, (double)std::fabs(h1[i] - (b1[i] + 0.5f * (wet - b1[i]))));
            }
            CHECK(e1 < 1e-4, "IR libera mix 100%%: uscita = IR applicata al segnale (errore %.2e)", e1);
            CHECK(e2 < 1e-4, "IR libera mix 50%%: metà segnale, metà IR (errore %.2e)", e2);
        }
        std::vector<float> l1, l2;
        if (runFx(false, true, 1, 1, 6.0f, one, l1, l2)) {
            double pk = 0.0, pb = 0.0; for (size_t i = 2000; i < b1.size(); ++i) { pk = std::max(pk, (double)std::fabs(l1[i])); pb = std::max(pb, (double)std::fabs(b1[i])); }
            CHECK(pk / pb > 1.95 && pk / pb < 2.05, "IR libera +6 dB: ampiezza doppia (x%.3f)", pk / pb);
        }
        // stereo (il chorus rende il segnale stereo con L ≠ R): i due canali passano nella stessa IR, ciascuno per conto suo
        std::vector<float> sb1, sb2, sa1, sa2, st1, st2;
        if (runFx(true, false, 0, 1, 0, one, sb1, sb2) && runFx(true, true, 1, 1, 0, one, sa1, sa2) && runFx(true, true, 1, 1, 0, two, st1, st2)) {
            double diff = 0.0, e = 0.0, et = 0.0;
            const float g = 0.70710678f;
            for (size_t i = 1000; i < sb1.size(); ++i) {
                diff = std::max(diff, (double)std::fabs(sb1[i] - sb2[i]));
                e = std::max(e, (double)std::max(std::fabs(sb1[i] - sa1[i]), std::fabs(sb2[i] - sa2[i])));
                et = std::max(et, (double)std::max(std::fabs(st1[i] - g * (sb1[i] + sb1[i - 200])), std::fabs(st2[i] - g * (sb2[i] + sb2[i - 200]))));
            }
            CHECK(diff > 1e-3, "(prova stereo) il chorus rende L e R diversi (%.2e)", diff);
            CHECK(e < 1e-5, "IR libera stereo, un impulso: L e R invariati (errore %.2e)", e);
            CHECK(et < 1e-4, "IR libera stereo: ogni canale passa nella IR da solo (errore %.2e)", et);
        }
        // tolta mentre suona: nessun problema, torna trasparente
        {
            ParamStore q; EffectChain c; c.prepare(fs, q);
            std::string err; dsp::IrSource src; src.rate = fs; src.mono = two;
            c.ir(EffectChain::kIrFxSlot).install(EffectChain::buildIr(EffectChain::kIrFxSlot, src, fs, err), false);
            q.set(kGateOn, 0); q.set(kIrFxOn, 1.0f); c.prepare(fs, q);
            auto x = sine(1000, 0.05f, 9600); std::vector<float> L(x.size()), R(x.size());
            for (int o = 0; o < 4800; o += 96) c.process(x.data() + o, L.data() + o, R.data() + o, 96, q);
            c.ir(EffectChain::kIrFxSlot).clear(false);
            for (int o = 4800; o < 9600; o += 96) c.process(x.data() + o, L.data() + o, R.data() + o, 96, q);
            bool finite = true; for (float v : L) if (!std::isfinite(v)) finite = false;
            CHECK(finite, "IR libera tolta mentre suona: nessun valore anomalo");
        }
    }

    // ---- IR (cabinet) dopo il modello: stesso livello con un impulso, nessun ritardo aggiunto, livello e interruttore ----
    {
        const std::string lin = std::string("{\"version\":\"0.5.4\",\"architecture\":\"Linear\",\"config\":{\"receptive_field\":1,\"bias\":false},"
                                           "\"weights\":[0.5],\"sample_rate\":48000}");
        auto run = [&](bool withIr, float irOn, float irDb, const std::vector<float>& taps, std::vector<float>& outL) {
            ParamStore q; EffectChain c;
            c.prepare(fs, q);
            std::string err;
            auto m = NamSlot::build(lin, fs, EffectChain::kMaxBlock, 0.0, err);
            if (!m) { printf("  (modello lineare non costruito: %s)\n", err.c_str()); return false; }
            c.slot(0).install(std::move(m), false);
            if (withIr) {
                dsp::IrSource src; src.rate = fs; src.mono = taps;
                auto f = dsp::makeIrFilter(src, fs, err);
                if (!f) { printf("  (IR non costruita: %s)\n", err.c_str()); return false; }
                c.ir(0).install(std::move(f), false);
            }
            q.set(kGateOn, 0); q.set(kMasterDb, 0.0f);
            q.set(kAmp1IrOn, irOn); q.set(kAmp1IrDb, irDb);
            c.prepare(fs, q); // rilegge i parametri (le IR installate restano)
            auto x = sine(1000, 0.05f, 24000);
            std::vector<float> r(x.size());
            outL.assign(x.size(), 0.0f);
            for (int o = 0; o < 24000; o += 96) c.process(x.data() + o, outL.data() + o, r.data() + o, 96, q);
            return true;
        };
        std::vector<float> base, same, loud, off, tw;
        const std::vector<float> one = {1.0f};
        std::vector<float> two(300, 0.0f); two[0] = 1.0f; two[299] = 0.5f;
        if (run(false, 1, 0, one, base) && run(true, 1, 0, one, same) && run(true, 1, 6.0f, one, loud) &&
            run(true, 0, 0, one, off) && run(true, 1, 0, two, tw)) {
            double e = 0.0, eo = 0.0;
            for (size_t i = 0; i < base.size(); ++i) { e = std::max(e, (double)std::fabs(base[i] - same[i])); eo = std::max(eo, (double)std::fabs(base[i] - off[i])); }
            CHECK(e < 1e-5, "IR a un solo impulso = nessun cambiamento e nessun ritardo: errore massimo %.2e", e);
            CHECK(eo < 1e-6, "IR spenta = nessun cambiamento: errore %.2e", eo);
            const float gl = peak(loud, 19200) / std::max(1e-9f, peak(base, 19200));
            CHECK(std::fabs(gl - 2.0f) < 0.05f, "livello IR +6 dB: x%.3f (atteso 2)", gl);
            CHECK(finiteAll(tw) && peak(tw, 19200) > 0.01f, "IR a più impulsi: segnale presente e finito");
        }
    }

    // ---- IR: cambio di lunghezza mentre si suona (thread audio attivo) = dissolvenza incrociata, niente click ----
    // Una nota tenuta (seno) passa nel modello lineare e nell'IR; mentre suona si cambia lunghezza 3 volte (Nat. → 1024 → Nat. → 4096).
    // Click = salto della derivata seconda molto sopra quella del seno. Vale per l'IR dopo il modello e per il pedale IR.
    {
        const std::string lin = std::string("{\"version\":\"0.5.4\",\"architecture\":\"Linear\",\"config\":{\"receptive_field\":1,\"bias\":false},"
                                           "\"weights\":[0.5],\"sample_rate\":48000}");
        dsp::IrSource src; src.rate = fs; src.mono.resize(static_cast<size_t>(fs * 0.4));
        {
            std::mt19937 g(9); std::normal_distribution<float> d(0, 1); float lp = 0;
            for (size_t i = 0; i < src.mono.size(); ++i) { lp = 0.7f * lp + 0.3f * d(g); src.mono[i] = lp * std::exp(-static_cast<float>(i) / (0.02f * static_cast<float>(fs))); }
            src.mono[0] += 4.0f;
        }
        for (int irSlot : {0, EffectChain::kIrFxSlot}) {
            ParamStore q; EffectChain c;
            c.prepare(fs, q);
            std::string err;
            auto m = NamSlot::build(lin, fs, EffectChain::kMaxBlock, 0.0, err);
            if (!m) { printf("  (modello lineare non costruito: %s)\n", err.c_str()); break; }
            c.slot(0).install(std::move(m), false);
            c.ir(irSlot).install(EffectChain::buildIr(irSlot, src, fs, err, 0), false);
            q.set(kGateOn, 0); q.set(kMasterDb, 0.0f);
            if (irSlot == EffectChain::kIrFxSlot) { q.set(kAmp1IrOn, 0); q.set(kIrFxOn, 1); q.set(kIrFxMix, 1); }
            c.prepare(fs, q);
            const int N = static_cast<int>(fs * 2.4);
            const auto x = sine(220, 0.2f, N);
            std::vector<float> L(N), R(N);
            std::atomic<int> pos{0};
            std::thread audio([&] {
                for (int o = 0; o < N; o += 96) { c.process(x.data() + o, L.data() + o, R.data() + o, std::min(96, N - o), q); pos.store(o + 96); }
            });
            const int lens[] = {4, 0, 2};
            const double when[] = {0.6, 1.2, 1.8};
            bool installed = true;
            for (int i = 0; i < 3; ++i) {
                while (pos.load() < static_cast<int>(when[i] * fs)) std::this_thread::yield();
                auto f = EffectChain::buildIr(irSlot, src, fs, err, lens[i]);
                installed = installed && f && c.ir(irSlot).install(std::move(f), true);
            }
            audio.join();
            CHECK(installed && c.ir(irSlot).owned()->lengthIndex == 2, "IR %s: 3 cambi di lunghezza consegnati col thread audio attivo",
                  irSlot == 0 ? "dopo il modello" : "libera");
            auto d2max = [&](int a, int b) { float mx = 0; for (int i = std::max(a, 2); i < b; ++i) mx = std::max(mx, std::fabs(L[i] - 2 * L[i - 1] + L[i - 2])); return mx; };
            const float steady = d2max(static_cast<int>(0.3 * fs), static_cast<int>(0.55 * fs));
            const float swaps = d2max(static_cast<int>(0.58 * fs), N);
            CHECK(finiteAll(L) && steady > 0 && swaps < 2.0f * steady,
                  "IR %s: nessun click nei cambi (derivata seconda %.2e, a regime %.2e)", irSlot == 0 ? "dopo il modello" : "libera", swaps, steady);
            const float lvl = peak(L, static_cast<int>(2.2 * fs)) / std::max(1e-9f, peak(L, static_cast<int>(0.3 * fs), static_cast<int>(0.55 * fs)));
            CHECK(std::fabs(lvl - 1.0f) < 0.25f, "IR %s: livello simile con 4096 e naturale (x%.2f)", irSlot == 0 ? "dopo il modello" : "libera", lvl);
        }
    }

    // ---- Tremolo nella catena: mono resta mono, auto-pan lo rende stereo, spostabile, spento = trasparente ----
    {
        auto run = [&](ParamStore& q, EffectChain& c, std::vector<float>& l, std::vector<float>& r) {
            auto x = sine(1000, 0.2f, 48000);
            l.assign(x.size(), 0.0f); r.assign(x.size(), 0.0f);
            for (size_t o = 0; o < x.size(); o += 96) c.process(x.data() + o, l.data() + o, r.data() + o, 96, q);
        };
        auto envMinMax = [&](const std::vector<float>& v) {
            float mn = 1e9f, mx = 0;
            for (size_t i = 24000; i + 480 < v.size(); i += 480) { float m = 0; for (int k = 0; k < 480; ++k) m = std::max(m, std::fabs(v[i + k])); mn = std::min(mn, m); mx = std::max(mx, m); }
            return std::make_pair(mn, mx);
        };
        ParamStore q; EffectChain c; c.prepare(48000.0, q);
        q.set(kGateOn, 0); q.set(kMasterDb, 0.0f);
        std::vector<float> l0, r0; run(q, c, l0, r0);
        const float base = peak(l0, 24000);
        q.set(kTremoloOn, 1); q.set(kTremoloDepth, 1.0f); q.set(kTremoloRateHz, 4.0f); q.set(kTremoloWave, 0);
        std::vector<float> l, r; run(q, c, l, r);
        auto mm = envMinMax(l);
        double lrDiff = 0; for (size_t i = 0; i < l.size(); ++i) lrDiff = std::max(lrDiff, (double)std::fabs(l[i] - r[i]));
        CHECK(mm.first < 0.1f * base && mm.second > 0.95f * base && lrDiff < 1e-6,
              "catena, tremolo classico: inviluppo %.3f…%.3f (segnale %.3f), L=R (differenza %.1e)", mm.first, mm.second, base, lrDiff);
        q.set(kTremoloMode, 2);
        run(q, c, l, r);
        lrDiff = 0; for (size_t i = 24000; i < l.size(); ++i) lrDiff = std::max(lrDiff, (double)std::fabs(l[i] - r[i]));
        CHECK(lrDiff > 0.05, "catena, auto-pan: i due canali differiscono (%.3f)", lrDiff);
        q.set(kTremoloMode, 0); q.set(kTremoloStereo, 1.0f);
        run(q, c, l, r);
        lrDiff = 0; for (size_t i = 24000; i < l.size(); ++i) lrDiff = std::max(lrDiff, (double)std::fabs(l[i] - r[i]));
        CHECK(lrDiff > 0.05, "catena, tremolo con L/R sfasati: canali diversi (%.3f)", lrDiff);
        q.set(kTremoloOn, 0); q.set(kTremoloStereo, 0.0f);
        run(q, c, l, r); run(q, c, l, r); // seconda passata: rampa conclusa
        double dev = 0; for (size_t i = 24000; i < l.size(); ++i) dev = std::max(dev, (double)std::fabs(l[i] - l0[i]));
        CHECK(dev < 1e-5, "catena, tremolo spento: segnale invariato (scarto %.1e)", dev);
    }

    // ---- Rotary nella catena: in fondo, mono → stereo, livello invariato, spento = trasparente, niente click ----
    {
        const auto x = pluckedChords(4);
        const int N = static_cast<int>(x.size());
        auto run = [&](ParamStore& q, EffectChain& c, std::vector<float>& l, std::vector<float>& r, int from = 0, int to = -1) {
            if (to < 0) to = N;
            for (int o = from; o < to; o += 96) c.process(x.data() + o, l.data() + o, r.data() + o, std::min(96, to - o), q);
        };
        ParamStore q; EffectChain c; c.prepare(fs, q);
        q.set(kGateOn, 0); q.set(kMasterDb, 0.0f);
        std::vector<float> l0(N), r0(N); run(q, c, l0, r0);
        q.set(kRotaryOn, 1); q.set(kRotarySpeed, 2);
        ParamStore q2; for (int id = 0; id < kNumParams; ++id) q2.set(id, q.get(id));
        EffectChain c2; c2.prepare(fs, q2); // acceso dall'inizio: rotori già a Fast
        std::vector<float> l1(N), r1(N); run(q2, c2, l1, r1);
        double lr = 0; for (int i = 0; i < N; ++i) lr = std::max(lr, (double)std::fabs(l1[i] - r1[i]));
        const int from = static_cast<int>(fs);
        const double dl = rmsDb(l1.data() + from, N - from) - rmsDb(l0.data() + from, N - from);
        const double dr = rmsDb(r1.data() + from, N - from) - rmsDb(l0.data() + from, N - from);
        CHECK(lr > 0.01 && std::fabs(dl) < 1.0 && std::fabs(dr) < 1.0 && finiteAll(l1) && finiteAll(r1),
              "catena, Rotary a Fast: ingresso mono → due microfoni diversi (%.3f), livello %+.2f / %+.2f dB", lr, dl, dr);
        // Mix: 100 % (predefinito) è il Leslie intero; 0 % è il segnale com'era; a metà è la somma dei due
        {
            CHECK(q.get(kRotaryMix) == 1.0f, "catena, Rotary: Mix predefinito 100 %%");
            auto withMix = [&](float m, std::vector<float>& l, std::vector<float>& r) {
                ParamStore qm; for (int id = 0; id < kNumParams; ++id) qm.set(id, q.get(id));
                qm.set(kRotaryMix, m);
                EffectChain cm; cm.prepare(fs, qm); run(qm, cm, l, r);
            };
            std::vector<float> lm0(N), rm0(N), lm5(N), rm5(N);
            withMix(0.0f, lm0, rm0); withMix(0.5f, lm5, rm5);
            double d0 = 0, d5 = 0;
            for (int i = from; i < N; ++i) { // `l0` parte con il gate che si apre: si confronta dopo un secondo
                d0 = std::max(d0, (double)std::max(std::fabs(lm0[i] - l0[i]), std::fabs(rm0[i] - l0[i])));
                d5 = std::max(d5, (double)std::max(std::fabs(lm5[i] - 0.5f * (l0[i] + l1[i])), std::fabs(rm5[i] - 0.5f * (l0[i] + r1[i]))));
            }
            CHECK(d0 < 1e-6 && d5 < 1e-5 && finiteAll(lm5) && finiteAll(rm5),
                  "catena, Rotary Mix 0 %% = segnale com'era (%.1e), 50 %% = media dei due (%.1e)", d0, d5);
        }
        // accensione e spegnimento mentre si suona: niente salti oltre quelli del segnale
        std::vector<float> l2(N), r2(N);
        ParamStore q3; for (int id = 0; id < kNumParams; ++id) q3.set(id, q.get(id));
        q3.set(kRotaryOn, 0);
        EffectChain c3; c3.prepare(fs, q3);
        const int on1 = 96 * 250, off1 = 96 * 750;
        run(q3, c3, l2, r2, 0, on1);
        q3.set(kRotaryOn, 1); run(q3, c3, l2, r2, on1, off1);
        q3.set(kRotaryOn, 0); run(q3, c3, l2, r2, off1, N);
        auto jump = [&](int a, int b) { float m = 0; for (int i = a; i < b; ++i) m = std::max({m, std::fabs(l2[i] - l2[i - 1]), std::fabs(r2[i] - r2[i - 1])}); return m; };
        const float normal = std::max(jump(on1 - 9600, on1 - 96), jump(off1 - 9600, off1 - 96));
        const float sw = std::max(jump(on1 - 96, on1 + 960), jump(off1 - 96, off1 + 960));
        CHECK(sw <= 1.5f * normal + 1e-4f, "catena, Rotary acceso e spento mentre si suona: salto massimo %.4f (normale %.4f)", sw, normal);
        double dev = 0; for (int i = off1 + 960; i < N; ++i) dev = std::max(dev, (double)std::max(std::fabs(l2[i] - l0[i]), std::fabs(r2[i] - r0[i])));
        CHECK(dev == 0.0, "catena, Rotary spento: segnale identico a prima (scarto %.1e)", dev);
        // davanti c'è un effetto stereo (chorus): il Rotary riceve la somma, esce stereo, tutto finito
        ParamStore q4; for (int id = 0; id < kNumParams; ++id) q4.set(id, q.get(id));
        q4.set(kChorusOn, 1); q4.set(kChorusMix, 0.5f);
        EffectChain c4; c4.prepare(fs, q4);
        std::vector<float> l4(N), r4(N); run(q4, c4, l4, r4);
        CHECK(finiteAll(l4) && finiteAll(r4) && peak(l4) <= 1.0f && peak(l4, from) > 0.01f, "catena, chorus stereo → Rotary: uscita finita e presente");
    }

    // ---- la fila (split, 7z31): valida solo con ogni blocco una volta e i tre segnaposti in ordine ----
    {
        std::mt19937 rng(3);
        bool ok = true;
        for (int it = 0; it < 2000 && ok; ++it) {
            std::vector<int> f;
            for (int b = 0; b < kNumBlocksAll; ++b) f.push_back(b);
            std::shuffle(f.begin(), f.end(), rng);
            // segnaposti in posizioni casuali ma in ordine
            std::vector<int> pos = {static_cast<int>(rng() % 35), static_cast<int>(rng() % 36), static_cast<int>(rng() % 37)};
            std::sort(pos.begin(), pos.end());
            f.insert(f.begin() + std::min<int>(pos[0], static_cast<int>(f.size())), kMarkSplit);
            f.insert(f.begin() + std::min<int>(std::max(pos[1], pos[0] + 1), static_cast<int>(f.size())), kMarkRight);
            f.insert(f.begin() + std::min<int>(std::max(pos[2], pos[1] + 2), static_cast<int>(f.size())), kMarkMix);
            ok = ok && EffectChain::validTopology(f.data(), static_cast<int>(f.size()));
        }
        std::vector<int> base;
        for (int b = 0; b < kNumBlocksAll; ++b) base.push_back(b);
        auto with = [&](std::vector<int> marks) { std::vector<int> v = base; for (int m : marks) v.push_back(m); return v; };
        auto good = with({kMarkSplit, kMarkRight, kMarkMix});
        auto swapped = with({kMarkRight, kMarkSplit, kMarkMix});
        auto missing = with({kMarkSplit, kMarkMix});
        auto dup = good; dup[0] = 1;
        const bool rejects = !EffectChain::validTopology(swapped.data(), static_cast<int>(swapped.size())) &&
                             !EffectChain::validTopology(missing.data(), static_cast<int>(missing.size())) &&
                             !EffectChain::validTopology(dup.data(), static_cast<int>(dup.size())) &&
                             !EffectChain::validTopology(good.data(), 10);
        EffectChain c0;
        const auto d = EffectChain::defaultTopology();
        bool defOk = d.n == EffectChain::kTopoSize && !d.split;
        for (int i = 0; i < kNumBlocksAll; ++i) defOk = defOk && d.item[i] == i;
        CHECK(ok && rejects && defOk && c0.setTopology(good.data(), static_cast<int>(good.size()), true),
              "fila dello split: 2000 file casuali valide, segnaposti scambiati/mancanti, doppioni e lunghezza sbagliata rifiutati; "
              "predefinita = blocchi in ordine e split spento");
    }

    // ---- Pedalboard: ordine dei blocchi e due NAM in serie/parallelo ----
    {
        // modelli lineari di prova: NAM 1 = ×0,5, NAM 2 = ×3 (risposta esatta, nessun prewarm)
        auto linear = [](float g) {
            return std::string("{\"version\":\"0.5.4\",\"architecture\":\"Linear\",\"config\":{\"receptive_field\":1,\"bias\":false},"
                               "\"weights\":[") + std::to_string(g) + "],\"sample_rate\":48000}";
        };
        auto makeChain = [&](ParamStore& q, EffectChain& c) {
            c.prepare(fs, q);
            std::string err;
            auto m1 = NamSlot::build(linear(0.5f), fs, EffectChain::kMaxBlock, 0.0, err);
            auto m2 = NamSlot::build(linear(3.0f), fs, EffectChain::kMaxBlock, 0.0, err);
            if (!m1 || !m2) { printf("  (modello lineare non costruito: %s)\n", err.c_str()); return false; }
            c.slot(0).install(std::move(m1), false); c.slot(1).install(std::move(m2), false);
            q.set(kGateOn, 0); q.set(kMasterDb, 0.0f);
            return true;
        };
        // guadagno a regime con un seno a 1 kHz (ultimi 4800 campioni)
        auto gainOf = [&](ParamStore& q, EffectChain& c) {
            auto x = sine(1000, 0.05f, 24000);
            std::vector<float> l(x.size()), r(x.size());
            for (int o = 0; o < 24000; o += 96) c.process(x.data() + o, l.data() + o, r.data() + o, 96, q);
            return peak(l, 19200) / 0.05f;
        };
        // gli elenchi scritti a mano hanno 15 blocchi: il pedale pNAM (kBlkPnam), il Rotary e il Pad in coda
        auto setOrd = [](EffectChain& c, std::vector<int> o) {
            if (o.size() == kNumBlocks - 3) { o.push_back(kBlkPnam); o.push_back(kBlkRotary); o.push_back(kBlkPad); }
            return c.setOrder(o.data(), static_cast<int>(o.size()));
        };

        ParamStore q; EffectChain c;
        if (makeChain(q, c)) {
            const float serie = gainOf(q, c);
            q.set(kAmpSerialBlend, 0.0f); const float solo1 = gainOf(q, c);
            q.set(kAmpSerialBlend, 0.5f); const float half = gainOf(q, c);
            CHECK(std::fabs(serie - 1.5f) < 0.01f && std::fabs(solo1 - 0.5f) < 0.01f && std::fabs(half - 1.0f) < 0.01f,
                  "NAM in serie: blend 1 = %.3f (atteso 1,5), blend 0 = %.3f (0,5), blend 0,5 = %.3f (1,0)", serie, solo1, half);
            q.set(kAmpRouting, 1);
            q.set(kAmpParallelBlend, 0.0f); const float pA = gainOf(q, c);
            q.set(kAmpParallelBlend, 1.0f); const float pB = gainOf(q, c);
            q.set(kAmpParallelBlend, 0.5f); const float pAB = gainOf(q, c);
            const float expAB = std::sqrt(0.5f) * (0.5f + 3.0f);
            CHECK(std::fabs(pA - 0.5f) < 0.01f && std::fabs(pB - 3.0f) < 0.02f && std::fabs(pAB - expAB) < 0.02f,
                  "NAM in parallelo: solo 1 = %.3f, solo 2 = %.3f, centro = %.3f (atteso %.3f)", pA, pB, pAB, expAB);
            q.set(kAmp2On, 0); const float pOnly1 = gainOf(q, c);
            q.set(kAmp2On, 1); q.set(kAmp1On, 0); const float pOnly2 = gainOf(q, c);
            q.set(kAmp1On, 1);
            CHECK(std::fabs(pOnly1 - 0.5f) < 0.01f && std::fabs(pOnly2 - 3.0f) < 0.02f,
                  "parallelo con un NAM spento: passa solo l'altro a pieno livello (%.3f / %.3f)", pOnly1, pOnly2);
            // ordine invertito: NAM 2 → NAM 1 in serie; blend 0 = solo il primo (ora NAM 2)
            q.set(kAmpRouting, 0); q.set(kAmpSerialBlend, 0.0f);
            const bool okOrd = setOrd(c, {0, 1, 2, 3, kBlkNam2, kBlkNam1, 6, 7, 8, 9, 10, kBlkIr, kBlkTremolo, kBlkWah, kBlkPitch});
            const float inv = gainOf(q, c);
            CHECK(okOrd && std::fabs(inv - 3.0f) < 0.02f, "ordine NAM 2 → NAM 1: blend 0 = solo NAM 2 (%.3f)", inv);
            // NAM separati (EQ in mezzo): niente blend, sempre in serie
            q.set(kAmpRouting, 1);
            setOrd(c, {0, 1, 2, 3, kBlkNam1, kBlkEq, kBlkNam2, 7, 8, 9, 10, kBlkIr, kBlkTremolo, kBlkWah, kBlkPitch});
            const float sep = gainOf(q, c);
            CHECK(std::fabs(sep - 1.5f) < 0.01f, "NAM non affiancati: sempre in serie (%.3f)", sep);
            CHECK(!setOrd(c, {0, 0, 2, 3, 4, 5, 6, 7, 8, 9, 10, kBlkIr}) && !setOrd(c, {0, 1, 2}),
                  "ordine non valido (duplicati o lunghezza sbagliata) rifiutato");
        }

        // Riordino mentre suona: dissolvenza senza salti, poi l'ordine nuovo è attivo
        {
            ParamStore q2; EffectChain c2; c2.prepare(fs, q2);
            q2.set(kGateOn, 0); q2.set(kMasterDb, 0.0f); q2.set(kDelayOn, 1); q2.set(kDriveOn, 1);
            auto x = sine(220, 0.2f, 48000);
            std::vector<float> l(x.size()), r(x.size());
            for (int o = 0; o < 24000; o += 96) c2.process(x.data() + o, l.data() + o, r.data() + o, 96, q2);
            // delay prima del drive: l'eco entra nella saturazione
            const bool ok = setOrd(c2, {0, 1, 2, kBlkDelay, kBlkDrive, 4, 5, 6, 7, 8, 10, kBlkIr, kBlkTremolo, kBlkWah, kBlkPitch});
            for (int o = 24000; o < 48000; o += 96) c2.process(x.data() + o, l.data() + o, r.data() + o, 96, q2);
            float maxJump = 0; // salto massimo campione-campione intorno al cambio
            for (int i = 23900; i < 25000; ++i) maxJump = std::max(maxJump, std::fabs(l[i] - l[i - 1]));
            float ref = 0; for (int i = 20000; i < 23900; ++i) ref = std::max(ref, std::fabs(l[i] - l[i - 1]));
            const auto& ordNow = c2.activeTopology().item;
            CHECK(ok && ordNow[3] == kBlkDelay && ordNow[4] == kBlkDrive && maxJump <= 1.5f * ref + 1e-4f && finiteAll(l),
                  "riordino mentre suona: ordine adottato, nessun click (salto max %.4f, normale %.4f)", maxJump, ref);
        }

        // Blocchi mono dopo blocchi stereo: somma (L+R)/2 e uscita sempre finita, per ogni ordine casuale
        {
            std::mt19937 rng(7);
            bool fin = true;
            ParamStore q3; EffectChain c3; c3.prepare(fs, q3);
            for (int id : {kCompOn, kBoostOn, kDriveOn, kEqOn, kChorusOn, kPhaserOn, kDelayOn, kReverbOn}) q3.set(id, 1);
            q3.set(kDelayPingPong, 1);
            auto x = noise(9600, 0.2f, 5);
            std::vector<float> l(x.size()), r(x.size());
            for (int it = 0; it < 60 && fin; ++it) {
                std::vector<int> o(kNumBlocks);
                for (int i = 0; i < kNumBlocks; ++i) o[i] = i;
                std::shuffle(o.begin(), o.end(), rng);
                setOrd(c3, o);
                for (int k = 0; k < 9600; k += 96) c3.process(x.data() + k, l.data() + k, r.data() + k, 96, q3);
                fin = finiteAll(l) && finiteAll(r) && peak(l) <= 1.0f && peak(r) <= 1.0f;
            }
            CHECK(fin, "60 ordini casuali della pedalboard: uscita finita e limitata");
        }
    }

    // Fuzz: parametri casuali, accensioni/spegnimenti continui
    {
        std::mt19937 rng(42); std::uniform_real_distribution<float> u(0, 1);
        bool ok = true;
        for (int it = 0; it < 400; ++it) {
            for (int id = 0; id < kNumParams; ++id) {
                if (u(rng) < 0.15f) {
                    float v = kParamDefaults[id];
                    switch (id) {
                        case kDelayTimeMs: v = 5 + u(rng) * 1995; break;
                        case kDelayFeedback: v = u(rng); break;
                        case kCompRatio: v = 1 + u(rng) * 30; break;
                        case kCompThresholdDb: v = -60 + u(rng) * 60; break;
                        case kCompAttackMs: v = u(rng) * 100; break;
                        case kCompReleaseMs: v = 5 + u(rng) * 2000; break;
                        case kReverbPredelayMs: v = u(rng) * 250; break;
                        case kChorusRateHz: case kPhaserRateHz: v = u(rng) * 8; break;
                        case kEqMidHz: v = 250 + u(rng) * 2750; break;
                        case kMasterDb: case kInputGainDb: v = -10 + u(rng) * 20; break;
                        default:
                            if (kParamDefaults[id] == 0.0f || kParamDefaults[id] == 1.0f) v = std::floor(u(rng) * 5.0f) * (u(rng) < 0.5f ? 1.0f : 0.25f);
                            else v = kParamDefaults[id] * (0.5f + u(rng));
                    }
                    ps.set(id, v);
                }
            }
            for (int o = 0; o < 4800; o += 96) chain.process(in.data() + o, L.data() + o, R.data() + o, 96, ps);
            for (int i = 0; i < 4800; ++i) if (!std::isfinite(L[i]) || std::fabs(L[i]) > 1.0f) { ok = false; break; }
            if (!ok) { printf("       fallito all'iterazione %d\n", it); break; }
        }
        CHECK(ok, "fuzz: 400 combinazioni casuali di parametri, uscita sempre finita e limitata");
    }
}

// ---------------------------------------------------------------------------------------------------------------------
// Pad (freeze alla Deep Freeze, DECISIONI 7z21)
namespace padtest {
// Corda pizzicata sintetica: parziali appena inarmoniche (B = 1e-4), decadimento a due stadi più rapido negli acuti, e una
// plettrata di rumore di 5 ms (larga banda: è quella che il Pad non deve congelare).
static void pluck(std::vector<float>& v, float t0, float f0, float amp, float dur, unsigned seed, float fs = kFs, float noiseAmp = 1.0f) {
    std::mt19937 rng(seed); std::uniform_real_distribution<float> u(0, 2 * kPi), un(-1, 1);
    const int a = static_cast<int>(t0 * fs), n = static_cast<int>(dur * fs);
    for (int k = 1; k <= 30 && k * f0 < 0.45f * fs; ++k) {
        const float fk = f0 * k * std::sqrt(1 + 1e-4f * k * k);
        const float ph = u(rng), ak = amp / k, d1 = 3.0f + 0.4f * k, d2 = 0.6f + 0.15f * k;
        for (int i = 0; i < n && a + i < static_cast<int>(v.size()); ++i) {
            const float t = i / fs;
            v[a + i] += ak * (0.6f * std::exp(-d1 * t) + 0.4f * std::exp(-d2 * t)) * std::sin(2 * kPi * fk * t + ph);
        }
    }
    for (int i = 0; i < static_cast<int>(0.005f * fs) && a + i < static_cast<int>(v.size()); ++i)
        v[a + i] += noiseAmp * amp * 0.8f * un(rng) * (1 - i / (0.005f * fs));
}
struct Cmd { int at; int cmd; };
// Elabora [in] (ingresso del blocco e DI insieme) e restituisce SOLO il congelato (il pulito parte da zero).
// engageAt ≥ 0: il Pad si accende a quell'istante (prima spento).
static std::vector<float> run(Pad& p, const std::vector<float>& in, const Pad::Settings& s, std::vector<Cmd> cmds, int bs = 128,
                              bool engaged = true, bool board = true, int engageAt = -1) {
    std::vector<float> out(in.size(), 0.0f), L(bs);
    size_t ci = 0;
    for (size_t o = 0; o < in.size(); o += bs) {
        const int n = static_cast<int>(std::min<size_t>(bs, in.size() - o));
        while (ci < cmds.size() && cmds[ci].at <= static_cast<int>(o)) p.push(cmds[ci++].cmd);
        std::fill(L.begin(), L.end(), 0.0f);
        const bool eng = engageAt >= 0 ? static_cast<int>(o) >= engageAt : engaged;
        p.process(in.data() + o, in.data() + o, L.data(), nullptr, n, s, eng, board);
        std::copy(L.begin(), L.begin() + n, out.begin() + o);
    }
    return out;
}
// Come run(), ma con il Pad sulla Board e acceso e l'uscita vera: il pulito (l'ingresso) × Dry più il congelato.
static std::vector<float> runMix(Pad& p, const std::vector<float>& in, const Pad::Settings& s, std::vector<Cmd> cmds, int bs = 128) {
    std::vector<float> out(in);
    size_t ci = 0;
    for (size_t o = 0; o < in.size(); o += bs) {
        const int n = static_cast<int>(std::min<size_t>(bs, in.size() - o));
        while (ci < cmds.size() && cmds[ci].at <= static_cast<int>(o)) p.push(cmds[ci++].cmd);
        p.process(in.data() + o, in.data() + o, out.data() + o, nullptr, n, s, true, true);
    }
    return out;
}
static double rmsAt(const std::vector<float>& x, double t, double dur, float fs = kFs) {
    const int a = static_cast<int>(t * fs), n = static_cast<int>(dur * fs);
    double e = 0; for (int i = a; i < a + n; ++i) e += double(x[i]) * x[i];
    return 10 * std::log10(e / n + 1e-20);
}
// frequenza dagli zero crossing (con interpolazione lineare) in [t, t + dur)
static double zcHz(const std::vector<float>& x, double t, double dur, float fs = kFs) {
    const int a = static_cast<int>(t * fs), b = a + static_cast<int>(dur * fs);
    double first = -1, last = 0; int c = 0;
    for (int i = a + 1; i < b; ++i) if (x[i - 1] < 0 && x[i] >= 0) { const double z = (i - 1) + x[i - 1] / (x[i - 1] - x[i]); if (first < 0) first = z; last = z; ++c; }
    return c > 1 ? (c - 1) / ((last - first) / fs) : 0.0;
}
// frequenza di una componente vicina ad [approx]: demodulazione complessa su due finestre distanti [gap] secondi
static double toneHz(const std::vector<float>& x, double t0, double gap, double approx, float fs = kFs) {
    auto ph = [&](double t) {
        const int a = static_cast<int>(t * fs), n = static_cast<int>(0.2 * fs);
        double re = 0, im = 0;
        for (int i = a; i < a + n; ++i) {
            const double w = 0.5 - 0.5 * std::cos(2 * M_PI * (i - a) / n), arg = 2 * M_PI * approx * i / fs;
            re += x[i] * w * std::cos(arg); im -= x[i] * w * std::sin(arg);
        }
        return std::atan2(im, re);
    };
    double d = ph(t0 + gap) - ph(t0);
    d -= 2 * M_PI * std::floor(d / (2 * M_PI) + 0.5);
    return approx + d / (2 * M_PI * gap);
}
// massimo della differenza seconda (i clic la fanno esplodere)
static double d2max(const std::vector<float>& x, double t0, double t1, float fs = kFs) {
    double m = 0;
    for (int i = static_cast<int>(t0 * fs) + 2; i < static_cast<int>(t1 * fs); ++i) m = std::max(m, double(std::fabs(x[i] - 2 * x[i - 1] + x[i - 2])));
    return m;
}
// energia sopra 4 kHz (passa-alto del 4° ordine) della finestra di Hann [t0, t0 + dur)
struct Hp { // passa-alto RBJ
    double b0, b1, b2, a1, a2, x1 = 0, x2 = 0, y1 = 0, y2 = 0;
    Hp(double fc, double q, double fs) {
        const double w0 = 2 * M_PI * fc / fs, c = std::cos(w0), al = std::sin(w0) / (2 * q), a0 = 1 + al;
        b0 = (1 + c) / 2 / a0; b1 = -(1 + c) / a0; b2 = b0; a1 = -2 * c / a0; a2 = (1 - al) / a0;
    }
    double operator()(double x) { const double y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2; x2 = x1; x1 = x; y2 = y1; y1 = y; return y; }
};
static double hfDb(const std::vector<float>& x, double t0, double dur, float fs = kFs) {
    Hp a(4000, 0.5412, fs), b(4000, 1.3066, fs); // Butterworth del 4° ordine
    const int i0 = static_cast<int>(t0 * fs), n = static_cast<int>(dur * fs);
    double e = 0;
    for (int i = std::max(0, i0 - 4800); i < i0 + n; ++i) {
        const double y = b(a(x[i]));
        if (i >= i0) { const double w = 0.5 - 0.5 * std::cos(2 * M_PI * (i - i0) / n); e += (y * w) * (y * w); }
    }
    return 10 * std::log10(e / n + 1e-20);
}
} // namespace padtest

static void testPad() {
    using namespace padtest;
    printf("\n[Pad (freeze alla Deep Freeze)]\n");
    // --- FFT reale contro la DFT diretta ---
    {
        RealFft f; f.init(256);
        std::vector<float> x = noise(256, 1.0f, 3), re(129), im(129), y(256);
        f.forward(x.data(), re.data(), im.data());
        double err = 0;
        for (int k = 0; k <= 128; ++k) {
            double sr = 0, si = 0;
            for (int n = 0; n < 256; ++n) { sr += x[n] * std::cos(-2 * M_PI * k * n / 256); si += x[n] * std::sin(-2 * M_PI * k * n / 256); }
            err = std::max(err, std::max(std::fabs(sr - re[k]), std::fabs(si - im[k])));
        }
        f.inverse(re.data(), im.data(), y.data());
        double e2 = 0; for (int n = 0; n < 256; ++n) e2 = std::max(e2, double(std::fabs(y[n] - x[n])));
        CHECK(err < 1e-4 && e2 < 1e-5, "FFT reale: scarto dalla DFT %.1e, andata e ritorno %.1e", err, e2);
    }
    // --- tarature ---
    CHECK(std::fabs(Pad::momentAttackSec(0.5f) - 0.2f) < 0.01f && std::fabs(Pad::momentReleaseSec(0.5f) - 1.0f) < 0.05f &&
          std::fabs(Pad::momentAttackSec(0.0f) - 0.005f) < 1e-4f && std::fabs(Pad::momentAttackSec(1.0f) - 2.0f) < 0.01f &&
          Pad::momentReleaseSec(0.0f) == 0.05f && Pad::momentReleaseSec(1.0f) == 8.0f,
          "Moment: attacco 5 ms / %.0f ms / %.1f s, rilascio %.0f ms / %.2f s / %.0f s",
          1000 * Pad::momentAttackSec(0.5f), Pad::momentAttackSec(1.0f), 1000 * Pad::momentReleaseSec(0.0f), Pad::momentReleaseSec(0.5f), Pad::momentReleaseSec(1.0f));
    CHECK(Pad::autoT60Sec(1.0f) < 0 && std::fabs(Pad::autoT60Sec(0.0f) - 0.15f) < 1e-3f && Pad::glissSec(0.0f) == 0.0f &&
          std::fabs(Pad::glissSec(0.5f) - 1.0f) < 1e-3f && Pad::sensThresholdDb(0.0f) == -12.0f && Pad::sensThresholdDb(1.0f) == -48.0f &&
          Pad::memorySec(1.0f) == 2.0f && Pad::toneSlopeDbOct(0.5f) == 0.0f,
          "Auto T60 0,15 s … ∞, Gliss 1 s a metà, soglia −12 … −48 dBFS, Memoria 2 s, Tono piatto a metà");

    // --- seno congelato: livello, intonazione, 60 s costanti ---
    // (Pad::Settings parte da Effetto 0 dB = il livello della nota: le prove di fedeltà misurano lì. L'app parte da −9 dB,
    //  kParamDefaults: provato più sotto, «picco alla pressione con i predefiniti».)
    for (float fs : {44100.0f, 48000.0f, 96000.0f}) {
        Pad pad; pad.prepare(fs);
        Pad::Settings s; s.character = 0.0f;
        const float f0 = 220.0f, amp = 0.25f;
        const int total = static_cast<int>(fs * (fs == 48000.0f ? 62.0f : 4.0f));
        std::vector<float> in(total, 0.0f);
        for (int i = 0; i < static_cast<int>(fs * 1.0f); ++i) in[i] = amp * std::sin(2 * kPi * f0 * i / fs);
        const int press = static_cast<int>(fs * 0.8f) / 128 * 128;
        const std::vector<float> o = run(pad, in, s, {{press, Pad::kCmdLatch}});
        const double lvl = rmsAt(o, 2.0, 1.0, fs), want = 20 * std::log10(amp / std::sqrt(2.0));
        const double hz = zcHz(o, 2.0, 1.5, fs), cents = 1200 * std::log2(hz / f0);
        double mn = 1e9, mx = -1e9;
        for (double t = 1.5; t + 0.05 < total / fs; t += 0.05) { const double r = rmsAt(o, t, 0.05, fs); mn = std::min(mn, r); mx = std::max(mx, r); }
        CHECK(std::fabs(lvl - want) < 0.1 && std::fabs(cents) < 1.0 && mx - mn < 0.2 && pad.fftSize() == Pad::fftSizeFor(fs),
              "%.1f kHz (N = %d): congelato %.2f dB (nota %.2f), intonazione %+.3f cent, escursione %.3f dB in %.0f s",
              fs / 1000, pad.fftSize(), lvl, want, cents, mx - mn, total / fs - 1.5);
    }

    // --- corda pizzicata: attacco escluso, fedeltà delle armoniche, intonazione, nessun clic ---
    {
        const int total = static_cast<int>(kFs * 5);
        std::vector<float> in(total, 0.0f);
        pluck(in, 0.5f, 196.0f, 0.3f, 4.5f, 3);
        Pad::Settings s; s.character = 0.0f;
        Pad early; early.prepare(kFs);
        const std::vector<float> o1 = run(early, in, s, {{static_cast<int>(0.505f * kFs) / 128 * 128, Pad::kCmdLatch}});
        const int64_t end1 = early.lastCaptureWindowEnd();
        const int N = early.fftSize();
        const double winStart = (end1 - N - N / 8) / kFs;
        CHECK(early.onsetsSeen() == 1 && winStart >= 0.5 + Pad::kExclude - 0.002 && winStart < 0.56,
              "pressione 5 ms dopo la plettrata: la cattura aspetta, finestra da %.3f s (plettrata 0,500 s, + %.0f ms)", winStart, 1000 * Pad::kExclude);
        // congelato contro la nota nella stessa finestra (Hann): armoniche entro ±1 dB, acuti come la parte che suona
        const double wa = (end1 - N) / kFs, wl = N / kFs;
        double worst = 0;
        for (int k = 1; k <= 6; ++k) {
            const double fk = 196.0 * k * std::sqrt(1 + 1e-4 * k * k);
            const double a = goertzelDb(in.data() + static_cast<int>(wa * kFs), N, fk);
            const double b = goertzelDb(o1.data() + static_cast<int>(3.0 * kFs), static_cast<int>(kFs), fk);
            worst = std::max(worst, std::fabs(a - b));
        }
        const double hfNote = hfDb(in, wa, wl), hfFrozen = hfDb(o1, 3.0, wl), hfAttack = hfDb(in, 0.5 - wl / 2, wl); // plettrata al centro
        const double want = 196.0 * std::sqrt(1 + 1e-4), f1 = toneHz(o1, 2.0, 2.0, want);
        CHECK(worst < 1.0 && std::fabs(hfFrozen - hfNote) < 2.0 && hfAttack - hfFrozen > 6.0 && std::fabs(1200 * std::log2(f1 / want)) < 1.0,
              "fedeltà: armoniche 1–6 entro %.2f dB; sopra 4 kHz congelato %.1f dB, nota %.1f dB, con la plettrata %.1f dB; %+.2f cent",
              worst, hfFrozen, hfNote, hfAttack, 1200 * std::log2(f1 / want));
        // pressione 300 ms dopo: stessa cosa, finestra dove si è premuto
        Pad late; late.prepare(kFs);
        const std::vector<float> o2 = run(late, in, s, {{static_cast<int>(0.8f * kFs) / 128 * 128, Pad::kCmdLatch}});
        const double wa2 = (late.lastCaptureWindowEnd() - N) / kFs;
        CHECK(std::fabs(hfDb(o2, 3.0, wl) - hfDb(in, wa2, wl)) < 2.0 && std::fabs(late.lastCaptureWindowEnd() / kFs - 0.8) < 0.006,
              "pressione 300 ms dopo: finestra fino a %.3f s, sopra 4 kHz congelato %.1f dB, nota %.1f dB",
              late.lastCaptureWindowEnd() / kFs, hfDb(o2, 3.0, wl), hfDb(in, wa2, wl));
        // ingresso: quando il congelato arriva a −20 dB dal regime; nessun clic (differenza seconda come a regime)
        const double reg = rmsAt(o1, 3.0, 0.5);
        double tIn = 0.5; while (tIn < 2.0 && rmsAt(o1, tIn, 0.005) < reg - 20) tIn += 0.001;
        const double clickIn = d2max(o1, 0.5, 1.0), steady = d2max(o1, 3.0, 4.0);
        CHECK(tIn < 0.7 && clickIn < 2.5 * steady, "il congelato entra a %.3f s (%.0f ms dopo la plettrata); differenza seconda all'ingresso %.4f, a regime %.4f",
              tIn, 1000 * (tIn - 0.5), clickIn, steady);
    }

    // --- premuto in ritardo (corde stoppate): guarda indietro ---
    {
        std::vector<float> in(static_cast<int>(kFs * 4), 0.0f);
        pluck(in, 0.5f, 220.0f, 0.3f, 0.7f, 5);
        for (int i = static_cast<int>(1.15 * kFs); i < static_cast<int>(1.2 * kFs); ++i) in[i] *= 1.0f - (i - 1.15f * kFs) / (0.05f * kFs);
        Pad p; p.prepare(kFs); Pad::Settings s; s.character = 0.0f;
        const std::vector<float> o = run(p, in, s, {{static_cast<int>(1.5f * kFs) / 128 * 128, Pad::kCmdLatch}});
        const double e = p.lastCaptureWindowEnd() / kFs, lvl = rmsAt(o, 3.0, 0.5), note = rmsAt(in, 1.0, 0.1);
        CHECK(e < 1.2 && e > 1.0 && lvl > note - 4.0, "pressione a 1,5 s, corde stoppate a 1,15 s: finestra fino a %.3f s, congelato %.1f dB (nota a 1 s %.1f dB)", e, lvl, note);
    }

    // --- Pad nascosto: niente lavoro da spento; dalla pressione: salta la plettrata, entra entro ~0,16 s ---
    {
        std::vector<float> in(static_cast<int>(kFs * 4), 0.0f);
        pluck(in, 0.2f, 220.0f, 0.3f, 3.5f, 7);
        pluck(in, 0.99f, 293.7f, 0.3f, 3.0f, 8); // plettrata 10 ms prima della pressione: non va congelata
        Pad p; p.prepare(kFs); Pad::Settings s; s.character = 0.0f;
        // spento e fuori dalla Board: non ascolta, uscita = ingresso bit per bit
        std::vector<float> L(in.begin(), in.begin() + 48000), Lin = L;
        for (int o = 0; o < 48000; o += 128) p.process(in.data() + o, in.data() + o, L.data() + o, nullptr, 128, s, false, false);
        CHECK(!p.isListening() && L == Lin, "spento e fuori dalla Board: non ascolta (anello fermo), uscita identica all'ingresso");
        Pad q; q.prepare(kFs);
        const int press = static_cast<int>(1.0f * kFs) / 128 * 128;
        const std::vector<float> o = run(q, in, s, {{press, Pad::kCmdLatch}}, 128, false, false, press);
        const double ws = (q.lastCaptureWindowEnd() - q.fftSize() - q.fftSize() / 8) / kFs;
        const double reg = rmsAt(o, 3.0, 0.5);
        double tIn = press / kFs; while (tIn < 2.0 && rmsAt(o, tIn, 0.005) < reg - 20) tIn += 0.001;
        CHECK(ws >= press / kFs + Pad::kExclude - 1e-3 && tIn - press / kFs < 0.17 && reg > -40,
              "nascosto: pressione a %.3f s, finestra da %.3f s, il congelato entra %.0f ms dopo la pressione (%.1f dB)", press / kFs, ws, 1000 * (tIn - press / kFs), reg);
        // Moment da nascosto: un tocco più corto della cattura non congela niente
        Pad m; m.prepare(kFs);
        Pad::Settings sm = s; sm.mode = Pad::kMoment;
        const std::vector<float> om = run(m, in, sm, {{press, Pad::kCmdMoment}, {press + 3840, Pad::kCmdRelease}}, 128, false, false, press);
        CHECK(peak(om) == 0.0f && m.captureCount() == 0, "Moment da nascosto, tocco di 80 ms: niente congelato (picco %.1e)", peak(om));
    }

    // --- silenzio: silenzio esatto; spento e dissolto: identico bit per bit ---
    {
        std::vector<float> z(static_cast<int>(kFs * 2), 0.0f);
        Pad p; p.prepare(kFs); Pad::Settings s;
        const std::vector<float> o = run(p, z, s, {{12800, Pad::kCmdLatch}, {25600, Pad::kCmdLatch}});
        CHECK(peak(o) == 0.0f && p.lastCapturePartials() == 0, "silenzio dentro, silenzio esatto fuori (catture senza parziali: %d)", p.captureCount());
        std::vector<float> in(static_cast<int>(kFs * 3), 0.0f);
        pluck(in, 0.2f, 220.0f, 0.3f, 2.5f, 9);
        Pad q; q.prepare(kFs);
        std::vector<float> L = in, out(in.size());
        const int press = 19200, clear = 48000;
        for (int o = 0; o < static_cast<int>(in.size()); o += 128) {
            if (o == press) q.push(Pad::kCmdLatch);
            if (o == clear) q.push(Pad::kCmdClear);
            const bool eng = o >= press && o < clear;
            q.process(in.data() + o, in.data() + o, L.data() + o, nullptr, 128, s, eng, true);
        }
        const int settled = clear + static_cast<int>((Pad::kClearFade + 0.05f) * kFs);
        bool same = true; for (int i = settled; i < static_cast<int>(in.size()); ++i) same &= L[i] == in[i];
        CHECK(same && q.voicesActive() == 0, "dopo «Svuota» e lo spegnimento: uscita identica all'ingresso bit per bit da %.2f s", settled / kFs);
    }

    // --- strati: Strati 0 / 0,5 / 1; il nono strato toglie il primo; «togli ultimo» ridà il livello ---
    {
        auto tone = [](std::vector<float>& v, double t0, double t1, double hz) { for (int i = static_cast<int>(t0 * kFs); i < static_cast<int>(t1 * kFs); ++i) v[i] += 0.2f * std::sin(2 * M_PI * hz * i / kFs); };
        for (float st : {0.0f, 0.5f, 1.0f}) {
            std::vector<float> in(static_cast<int>(kFs * 5), 0.0f);
            tone(in, 0.2, 1.0, 220); tone(in, 1.2, 2.0, 277.2); tone(in, 2.2, 3.0, 329.6);
            Pad p; p.prepare(kFs); Pad::Settings s; s.speed = st; s.character = 0.0f;
            const std::vector<float> o = run(p, in, s, {{38400, Pad::kCmdLatch}, {86400, Pad::kCmdLatch}, {134400, Pad::kCmdLatch}});
            const double a = goertzelDb(o.data() + 192000, 24000, 220), b = goertzelDb(o.data() + 192000, 24000, 277.2), c = goertzelDb(o.data() + 192000, 24000, 329.6);
            const double ref = 20 * std::log10(0.2);
            bool ok;
            if (st == 0.0f) ok = a < ref - 40 && b < ref - 40 && std::fabs(c - ref) < 0.3 && p.layers() == 1;
            else if (st == 0.5f) ok = std::fabs(a - (ref - 12.04)) < 0.5 && std::fabs(b - (ref - 6.02)) < 0.5 && std::fabs(c - ref) < 0.3 && p.layers() == 3;
            else ok = std::fabs(a - ref) < 0.3 && std::fabs(b - ref) < 0.3 && std::fabs(c - ref) < 0.3 && p.layers() == 3;
            CHECK(ok, "Strati %.1f: 220 Hz %.1f dB, 277 Hz %.1f dB, 330 Hz %.1f dB (nota %.1f dB), strati %d", st, a, b, c, ref, p.layers());
        }
        // nove strati con Strati 1: il primo sfuma, ne restano 8; «togli ultimo» toglie il nono
        std::vector<float> in(static_cast<int>(kFs * 12), 0.0f);
        std::vector<Cmd> cmds;
        for (int k = 0; k < 9; ++k) { tone(in, 0.2 + k, 0.9 + k, 220 * std::pow(2.0, k / 12.0)); cmds.push_back({static_cast<int>((0.8 + k) * kFs) / 128 * 128, Pad::kCmdLatch}); }
        Pad p; p.prepare(kFs); Pad::Settings s; s.speed = 1.0f; s.character = 0.0f;
        std::vector<Cmd> c2 = cmds; c2.push_back({static_cast<int>(10.5 * kFs) / 128 * 128, Pad::kCmdUndo});
        const std::vector<float> o = run(p, in, s, c2);
        const double first = goertzelDb(o.data() + static_cast<int>(10.0 * kFs), 19200, 220), second = goertzelDb(o.data() + static_cast<int>(10.0 * kFs), 19200, 220 * std::pow(2.0, 1 / 12.0));
        const double ninth = goertzelDb(o.data() + static_cast<int>(11.2 * kFs), 19200, 220 * std::pow(2.0, 8 / 12.0));
        CHECK(first < -60 && std::fabs(second - 20 * std::log10(0.2)) < 0.5 && ninth < -60 && p.layers() == 7,
              "nove strati: il primo sparisce (%.0f dB), il secondo resta (%.1f dB); «togli ultimo» toglie il nono (%.0f dB), ne restano %d", first, second, ninth, p.layers());
        // «togli ultimo» ridà il livello tolto dalla pressione (Strati 0,5)
        std::vector<float> in2(static_cast<int>(kFs * 4), 0.0f);
        tone(in2, 0.2, 1.0, 220); tone(in2, 1.2, 2.0, 330);
        Pad u; u.prepare(kFs); Pad::Settings su; su.speed = 0.5f; su.character = 0.0f;
        const std::vector<float> ou = run(u, in2, su, {{38400, Pad::kCmdLatch}, {86400, Pad::kCmdLatch}, {124800, Pad::kCmdUndo}});
        const double back = goertzelDb(ou.data() + static_cast<int>(3.2 * kFs), 24000, 220), gone = goertzelDb(ou.data() + static_cast<int>(3.2 * kFs), 24000, 330);
        CHECK(std::fabs(back - 20 * std::log10(0.2)) < 0.3 && gone < -60, "«togli ultimo» con Strati 0,5: il primo torna a %.1f dB, il secondo sparisce (%.0f dB)", back, gone);
    }

    // --- Moment: attacco e rilascio dalla Velocità ---
    {
        std::vector<float> in(static_cast<int>(kFs * 6), 0.0f);
        for (int i = static_cast<int>(0.1 * kFs); i < static_cast<int>(1.0 * kFs); ++i) in[i] = 0.2f * std::sin(2 * M_PI * 220 * i / kFs);
        Pad p; p.prepare(kFs); Pad::Settings s; s.mode = Pad::kMoment; s.speed = 0.5f; s.character = 0.0f;
        const int press = 38400, rel = 144000;
        const std::vector<float> o = run(p, in, s, {{press, Pad::kCmdMoment}, {rel, Pad::kCmdRelease}});
        const double reg = rmsAt(o, 2.0, 0.2);
        double t90 = press / kFs; while (rmsAt(o, t90, 0.005) < reg - 1) t90 += 0.001;
        double t60 = rel / kFs; while (t60 < 5.9 && rmsAt(o, t60, 0.005) > reg - 60) t60 += 0.005;
        CHECK(t90 - press / kFs > 0.15 && t90 - press / kFs < 0.3 && t60 - rel / kFs > 0.8 && t60 - rel / kFs < 1.2 && p.voicesActive() == 0,
              "Moment a metà corsa: sale in %.0f ms (attacco 200 ms), −60 dB in %.2f s dal rilascio (1 s)", 1000 * (t90 - press / kFs), t60 - rel / kFs);
    }

    // --- Gliss: 220 → 330 Hz in 1 s, monotono, arriva giusto, livello costante, nessun clic ---
    {
        std::vector<float> in(static_cast<int>(kFs * 6), 0.0f);
        for (int i = static_cast<int>(0.2 * kFs); i < static_cast<int>(1.2 * kFs); ++i) in[i] = 0.2f * std::sin(2 * M_PI * 220 * i / kFs) + 0.1f * std::sin(2 * M_PI * 440 * i / kFs);
        for (int i = static_cast<int>(2.0 * kFs); i < static_cast<int>(3.0 * kFs); ++i) in[i] = 0.2f * std::sin(2 * M_PI * 330 * i / kFs) + 0.1f * std::sin(2 * M_PI * 660 * i / kFs);
        Pad p; p.prepare(kFs); Pad::Settings s; s.gliss = 0.5f; s.character = 0.0f;
        const std::vector<float> o = run(p, in, s, {{48000, Pad::kCmdLatch}, {134400, Pad::kCmdLatch}});
        bool mono = true; double prev = 0, tStart = -1, tEnd = -1;
        for (double t = 2.6; t < 4.5; t += 0.02) {
            const double f = zcHz(o, t, 0.04);
            if (f < prev - 0.5) mono = false;
            if (tStart < 0 && f > 221) tStart = t;
            if (tEnd < 0 && f > 329) tEnd = t;
            prev = f;
        }
        const double fin = zcHz(o, 4.6, 1.0);
        double lmin = 1e9, lmax = -1e9; for (double t = 2.6; t < 4.5; t += 0.05) { const double r = rmsAt(o, t, 0.05); lmin = std::min(lmin, r); lmax = std::max(lmax, r); }
        CHECK(mono && tEnd - tStart > 0.6 && tEnd - tStart < 1.2 && std::fabs(1200 * std::log2(fin / 330)) < 1.0 && lmax - lmin < 1.0 && d2max(o, 2.6, 4.5) < 2.0 * d2max(o, 4.6, 5.6),
              "Gliss a metà: da 220 a 330 Hz in %.2f s, monotono %s, arriva a %+.2f cent, livello entro %.2f dB, clic %.5f (regime %.5f)",
              tEnd - tStart, mono ? "sì" : "no", 1200 * std::log2(fin / 330), lmax - lmin, d2max(o, 2.6, 4.5), d2max(o, 4.6, 5.6));
    }

    // --- Auto: 28 note e accordi, tre sensibilità; tenuta; niente falsi attacchi su note tenute ---
    {
        const int nNotes = 28;
        std::vector<float> in(static_cast<int>(kFs * (1.0 + 0.6 * nNotes + 2)), 0.0f);
        std::vector<float> peakDb(nNotes);
        for (int k = 0; k < nNotes; ++k) {
            const float lev = std::pow(10.0f, (-14.0f - 1.0f * k) / 20.0f), t = 1.0f + 0.6f * k, f = 110.0f * std::pow(2.0f, (k * 5 % 24) / 12.0f);
            pluck(in, t, f, lev, 1.2f, 100 + k);
            if (k % 3 == 0) { pluck(in, t + 0.005f, f * 1.26f, lev * 0.8f, 1.2f, 200 + k, kFs, 0.5f); pluck(in, t + 0.01f, f * 1.5f, lev * 0.7f, 1.2f, 300 + k, kFs, 0.5f); }
            float pk = 0; for (int i = static_cast<int>(t * kFs); i < static_cast<int>((t + 0.1f) * kFs); ++i) pk = std::max(pk, std::fabs(in[i]));
            peakDb[k] = 20 * std::log10(pk);
        }
        for (float sens : {0.0f, 0.5f, 1.0f}) {
            Pad p; p.prepare(kFs); Pad::Settings s; s.mode = Pad::kAuto; s.sens = sens; s.speed = 1.0f;
            run(p, in, s, {});
            int above = 0; for (float d : peakDb) above += d >= Pad::sensThresholdDb(sens);
            CHECK(p.onsetsSeen() == nNotes && std::abs(p.captureCount() - above) <= 2,
                  "Auto, Sensibilità %.1f (soglia %.0f dBFS): %d catture, %d note sopra soglia, %d attacchi su %d", sens, Pad::sensThresholdDb(sens), p.captureCount(), above, p.onsetsSeen(), nNotes);
        }
        std::vector<float> held(static_cast<int>(kFs * 26), 0.0f);
        for (int k = 0; k < 6; ++k) pluck(held, 0.5f + 4.0f * k, 82.4f * std::pow(2.0f, k * 7 / 12.0f), 0.3f, 3.9f, 400 + k, kFs, k % 2 ? 0.3f : 1.0f);
        std::vector<float> trem(static_cast<int>(kFs * 6), 0.0f);
        pluck(trem, 0.5f, 196.0f, 0.3f, 5.5f, 77); pluck(trem, 0.505f, 246.9f, 0.3f, 5.5f, 78, kFs, 0.5f); pluck(trem, 0.51f, 293.7f, 0.3f, 5.5f, 79, kFs, 0.5f);
        for (size_t i = 0; i < trem.size(); ++i) trem[i] *= 1.0f + 0.5f * std::sin(2 * M_PI * 6.0 * i / kFs);
        Pad a; a.prepare(kFs); Pad b; b.prepare(kFs); Pad::Settings s; s.mode = Pad::kAuto; s.sens = 1.0f;
        run(a, held, s, {}); run(b, trem, s, {});
        CHECK(a.onsetsSeen() == 6 && b.onsetsSeen() == 1, "niente falsi attacchi: 6 note tenute 4 s → %d attacchi; accordo con tremolo a 6 Hz → %d", a.onsetsSeen(), b.onsetsSeen());
        // tenuta: la nota suonata durante la tenuta non entra
        std::vector<float> in2(static_cast<int>(kFs * 4), 0.0f);
        for (int k = 0; k < 4; ++k) pluck(in2, 1.0f + 0.6f * k, 196.0f * std::pow(2.0f, k * 2 / 12.0f), 0.25f, 0.6f, 50 + k);
        Pad h; h.prepare(kFs);
        run(h, in2, s, {{static_cast<int>(1.9f * kFs) / 128 * 128, Pad::kCmdHoldOn}, {static_cast<int>(2.5f * kFs) / 128 * 128, Pad::kCmdHoldOff}});
        CHECK(h.captureCount() == 3, "tenuta (Auto): %d catture su 4 note, quella suonata durante la tenuta resta fuori", h.captureCount());
    }

    // --- picco alla pressione con i predefiniti dell'app (7z21) ---
    // Pad sulla Board e acceso, Dry ed Effetto predefiniti (0 dB e −9 dB). FREEZE mentre la nota suona: il congelato entra in
    // fase con la nota (stessa frequenza, fase continua) e per un attimo i due si sommano in ampiezza (con Effetto 0 dB fino a
    // +6 dB), poi la nota decade e resta il congelato. Picco = massimo RMS su 50 ms nei 300 ms dopo la pressione, rispetto al
    // solo pulito nella stessa finestra: entro +3 dB. Tappeto = solo congelato a 2 s dalla pressione, rispetto alla nota alla
    // pressione: non sotto −12 dB. Cmaj7 pennato (C3 G3 B3 E4, 12 ms fra le corde) e nota singola, Latch e Moment, pressione a
    // 0,3 / 0,8 / 1,5 s dalla plettrata.
    {
        Pad::Settings s;
        s.dryDb = engine::kParamDefaults[engine::kPadDryDb];
        s.effectDb = engine::kParamDefaults[engine::kPadEffectDb];
        s.speed = engine::kParamDefaults[engine::kPadSpeed];
        s.gliss = engine::kParamDefaults[engine::kPadGliss];
        s.memory = engine::kParamDefaults[engine::kPadMemory];
        s.character = engine::kParamDefaults[engine::kPadCharacter];
        s.tone = engine::kParamDefaults[engine::kPadTone];
        std::vector<float> chord(static_cast<int>(kFs * 5), 0.0f), note(static_cast<int>(kFs * 5), 0.0f);
        const float fc[4] = {130.81f, 196.0f, 246.94f, 329.63f};
        for (int k = 0; k < 4; ++k) pluck(chord, 0.5f + 0.012f * k, fc[k], 0.15f, 4.5f, 11 + k, kFs, k == 0 ? 1.0f : 0.5f);
        pluck(note, 0.5f, 196.0f, 0.3f, 4.5f, 3);
        const double W = 0.05;
        // picco (dB sul pulito) e tappeto (dB sulla nota alla pressione) di una pressione a [P]
        auto measure = [&](const std::vector<float>& in, const Pad::Settings& st, int cmd, int P, double& peakDb, double& floorDb) {
            Pad a; a.prepare(kFs); Pad b; b.prepare(kFs);
            const std::vector<float> out = runMix(a, in, st, {{P, cmd}}), wet = run(b, in, st, {{P, cmd}});
            const double t0 = P / kFs;
            double top = -1e9; peakDb = 0;
            for (double t = t0; t + W <= t0 + 0.3 + 1e-9; t += 0.01) {
                const double o = rmsAt(out, t, W);
                if (o > top) { top = o; peakDb = o - rmsAt(in, t, W); }
            }
            floorDb = rmsAt(wet, t0 + 2.0, W) - rmsAt(in, t0, W);
        };
        double worst[2] = {-1e9, -1e9}, flMin = 1e9, flMax = -1e9, worst0 = -1e9;
        for (int sig = 0; sig < 2; ++sig)
            for (int mode : {Pad::kLatch, Pad::kMoment})
                for (float dt : {0.3f, 0.8f, 1.5f}) {
                    Pad::Settings st = s; st.mode = mode;
                    const int cmd = mode == Pad::kLatch ? Pad::kCmdLatch : Pad::kCmdMoment;
                    const int P = static_cast<int>((0.5f + dt) * kFs) / 128 * 128;
                    double pk, fl;
                    measure(sig == 0 ? chord : note, st, cmd, P, pk, fl);
                    worst[sig] = std::max(worst[sig], pk); flMin = std::min(flMin, fl); flMax = std::max(flMax, fl);
                    if (dt == 0.3f && mode == Pad::kLatch) { // lo stesso caso con Effetto 0 dB: il picco di prima
                        Pad::Settings z = st; z.effectDb = 0.0f;
                        double pk0, fl0; measure(sig == 0 ? chord : note, z, cmd, P, pk0, fl0);
                        worst0 = std::max(worst0, pk0);
                    }
                }
        CHECK(std::max(worst[0], worst[1]) <= 3.0 && flMin >= -12.0 && worst0 > 6.0,
              "predefiniti (Dry %+.0f dB, Effetto %+.1f dB): picco alla pressione al massimo %+.2f dB sul pulito (accordo %+.2f, nota %+.2f; "
              "limite +3), tappeto da %+.1f a %+.1f dB dalla nota (limite −12); con Effetto 0 dB il picco era %+.2f dB",
              s.dryDb, s.effectDb, std::max(worst[0], worst[1]), worst[0], worst[1], flMin, flMax, worst0);
    }

    // --- determinismo (blocchi 128 / 89 / 1, comandi agli stessi campioni), zero allocazioni, CPU ---
    {
        std::vector<float> in(static_cast<int>(kFs * 8), 0.0f);
        pluck(in, 0.3f, 196.0f, 0.3f, 3.0f, 3); pluck(in, 2.6f, 293.7f, 0.3f, 3.0f, 4); pluck(in, 4.9f, 246.9f, 0.3f, 3.0f, 9);
        Pad::Settings s; s.character = 0.4f; s.gliss = 0.5f; s.speed = 0.5f; s.tone = 0.3f; s.memory = 0.3f;
        const int step = 128 * 89; // istanti che sono inizio blocco per tutte e tre le dimensioni
        std::vector<Cmd> cmds = {{step * 6, Pad::kCmdLatch}, {step * 14, Pad::kCmdLatch}, {step * 24, Pad::kCmdLatch}, {step * 28, Pad::kCmdUndo}};
        Pad a; a.prepare(kFs); Pad b; b.prepare(kFs); Pad c; c.prepare(kFs);
        const long before = gAllocs.load();
        const auto t0 = std::chrono::steady_clock::now();
        const std::vector<float> oa = run(a, in, s, cmds, 128);
        const double sec = std::chrono::duration<double>(std::chrono::steady_clock::now() - t0).count();
        const std::vector<float> ob = run(b, in, s, cmds, 89);
        const std::vector<float> oc = run(c, in, s, cmds, 1);
        double dab = 0, dac = 0; for (size_t i = 0; i < oa.size(); ++i) { dab = std::max(dab, double(std::fabs(oa[i] - ob[i]))); dac = std::max(dac, double(std::fabs(oa[i] - oc[i]))); }
        CHECK(dab == 0.0 && dac == 0.0 && peak(oa) > 0.01f, "blocchi 128 / 89 / 1 con strati, Gliss, Memoria, Carattere e Tono: uscite identiche (scarto %.0e / %.0e)", dab, dac);
        // allocazioni: solo quelle dei vettori del test (3 run × 2 vettori), nessuna nel Pad
        Pad z; z.prepare(kFs);
        std::vector<float> L(128), small(in.begin(), in.begin() + 192000);
        const long b2 = gAllocs.load();
        for (int o = 0; o < 192000; o += 128) {
            if (o == 38400) z.push(Pad::kCmdLatch);
            if (o == 96000) z.push(Pad::kCmdLatch);
            if (o == 140800) z.push(Pad::kCmdUndo);
            z.process(small.data() + o, small.data() + o, L.data(), nullptr, 128, s, true, true);
        }
        CHECK(gAllocs.load() == b2, "nessuna allocazione in process() (catture, strati, Gliss, togli ultimo): %ld", gAllocs.load() - b2);
        (void)before;
        // CPU: 8 strati con Carattere e Tono
        std::vector<float> in8(static_cast<int>(kFs * 8), 0.0f);
        std::vector<Cmd> c8;
        for (int k = 0; k < 8; ++k) { pluck(in8, 0.2f + 0.6f * k, 110.0f * std::pow(2.0f, k / 12.0f), 0.2f, 1.0f, 10 + k); c8.push_back({static_cast<int>((0.6f + 0.6f * k) * kFs) / 128 * 128, Pad::kCmdLatch}); }
        Pad e; e.prepare(kFs); Pad::Settings s8; s8.speed = 1.0f; s8.character = 0.5f; s8.tone = 0.3f;
        const auto t1 = std::chrono::steady_clock::now();
        run(e, in8, s8, c8, 128);
        const double s8sec = std::chrono::duration<double>(std::chrono::steady_clock::now() - t1).count();
        // solo misurato, come gli altri carichi: con ASan/UBSan (CI) il codice gira molte volte più lento
        CHECK(e.layers() == 8, "CPU (questo PC): un congelato con Memoria e Gliss %.2f %% del tempo reale; 8 strati con Carattere %.2f %%",
              100 * sec / 8.0, 100 * s8sec / 8.0);
    }
}

// ------------------------------------------------------------------------------------------------------
// Split (DECISIONI 7z31): fila con i segnaposti, secondo esemplare degli effetti, mixer dei due lati.
static void testSplit() {
    using namespace engine;
    printf("\n[Split: due lati, secondi esemplari, mixer]\n");
    const double fs = kFs;
    // fila: prima dello split, lato sinistro, lato destro, dopo il mixer; i blocchi non citati vanno in fondo (spenti)
    auto topo = [](std::vector<int> pre, std::vector<int> left, std::vector<int> right, std::vector<int> post) {
        bool used[kNumBlocksAll] = {};
        for (auto* v : {&pre, &left, &right, &post}) for (int b : *v) used[b] = true;
        std::vector<int> f = pre;
        f.push_back(kMarkSplit);
        f.insert(f.end(), left.begin(), left.end());
        f.push_back(kMarkRight);
        f.insert(f.end(), right.begin(), right.end());
        f.push_back(kMarkMix);
        f.insert(f.end(), post.begin(), post.end());
        for (int b = 0; b < kNumBlocksAll; ++b) if (!used[b]) f.push_back(b);
        return f;
    };
    auto run = [&](EffectChain& c, ParamStore& q, const std::vector<float>& x, std::vector<float>& l, std::vector<float>& r) {
        l.assign(x.size(), 0.0f); r.assign(x.size(), 0.0f);
        for (size_t o = 0; o + 96 <= x.size(); o += 96) c.process(x.data() + o, l.data() + o, r.data() + o, 96, q);
    };
    auto quiet = [](ParamStore& q) { // niente gate (acceso di serie) nei due esemplari, master a 0 dB
        q.set(kGateOn, 0); q.set(fx2Param(kGateOn), 0); q.set(kMasterDb, 0.0f);
    };

    // 1. due lati uguali (secondo esemplare con gli stessi valori), mixer predefinito: identico bit per bit a senza split
    {
        ParamStore q; quiet(q);
        for (int id : {kCompOn, kDriveOn, kEqOn, kChorusOn, kPhaserOn, kDelayOn, kReverbOn, kTremoloOn}) { q.set(id, 1); q.set(fx2Param(id), 1); }
        q.set(kTremoloStereo, 0.5f); q.set(fx2Param(kTremoloStereo), 0.5f);
        q.set(kDelayTimeMs, 150.0f); q.set(fx2Param(kDelayTimeMs), 150.0f);
        const auto f = topo({kBlkComp, kBlkDrive},
                            {kBlkEq, kBlkChorus, kBlkPhaser, kBlkDelay, kBlkReverb, kBlkTremolo},
                            {block2Of(kBlkEq), block2Of(kBlkChorus), block2Of(kBlkPhaser), block2Of(kBlkDelay), block2Of(kBlkReverb),
                             block2Of(kBlkTremolo)}, {});
        EffectChain ref; // stessa fila con lo split spento: suona solo il lato sinistro, nello stesso ordine
        ref.setTopology(f.data(), static_cast<int>(f.size()), false);
        ref.prepare(fs, q);
        EffectChain sp;
        const bool set = sp.setTopology(f.data(), static_cast<int>(f.size()), true);
        sp.prepare(fs, q);
        auto x = sine(330, 0.2f, 48000);
        std::vector<float> l0, r0, l1, r1;
        run(ref, q, x, l0, r0);
        run(sp, q, x, l1, r1);
        float d = 0;
        for (size_t i = 0; i < x.size(); ++i) d = std::max(d, std::max(std::fabs(l0[i] - l1[i]), std::fabs(r0[i] - r1[i])));
        CHECK(set && d == 0.0f && peak(l1, 24000) > 0.05f && finiteAll(l1) && finiteAll(r1),
              "split con due lati uguali e mixer predefinito (sinistro tutto a L, destro tutto a R): identico a senza split (diff. max %g)", d);
    }

    // 2. mixer: livello, mono/stereo, pan (bilanciamento: −3 dB a metà corsa sul lato opposto)
    {
        ParamStore q; quiet(q);
        EffectChain c;
        const auto f = topo({}, {}, {}, {});
        c.setTopology(f.data(), static_cast<int>(f.size()), true);
        c.prepare(fs, q);
        auto x = sine(1000, 0.1f, 9600);
        std::vector<float> l, r;
        auto gains = [&](float& gl, float& gr) { run(c, q, x, l, r); gl = peak(l, 4800) / 0.1f; gr = peak(r, 4800) / 0.1f; };
        float a, b, cM, dM, e, g, h, k;
        gains(a, b);                                          // predefinito: L = R = ingresso
        q.set(kSplitStereoL, 0); q.set(kSplitPanL, 0.0f);     // sinistro mono al centro: va anche a destra
        gains(cM, dM);
        q.set(kSplitLevelR, -40.0f); q.set(kSplitPanL, 0.5f); // destro muto, sinistro a metà verso destra
        gains(e, g);
        q.set(kSplitLevelL, -6.0f);
        gains(h, k);
        const float c45 = std::cos(0.25f * kPi), m6 = std::pow(10.0f, -6.0f / 20.0f);
        CHECK(std::fabs(a - 1) < 0.01f && std::fabs(b - 1) < 0.01f && std::fabs(cM - 1) < 0.01f && std::fabs(dM - 2) < 0.02f &&
              std::fabs(e - c45) < 0.01f && std::fabs(g - 1) < 0.01f && std::fabs(h - c45 * m6) < 0.01f && std::fabs(k - m6) < 0.01f,
              "mixer: predefinito %.3f/%.3f; sinistro mono al centro %.3f/%.3f (1/2); pan 0,5 %.3f/%.3f (0,707/1); −6 dB %.3f/%.3f",
              a, b, cM, dM, e, g, h, k);
    }

    // 3. il secondo esemplare legge i suoi parametri; split spento: il lato destro non suona
    {
        ParamStore q; quiet(q);
        const int eq2 = block2Of(kBlkEq);
        q.set(fx2Param(kEqOn), 1); q.set(fx2Param(kEqMode), 1); q.set(fx2Param(kEqLevelDb), 12.0f); // EQ 2: +12 dB piatto
        EffectChain c;
        const auto f = topo({}, {}, {eq2}, {});
        c.setTopology(f.data(), static_cast<int>(f.size()), true);
        c.prepare(fs, q);
        auto x = sine(1000, 0.05f, 9600);
        std::vector<float> l, r;
        run(c, q, x, l, r);
        const float onL = peak(l, 4800) / 0.05f, onR = peak(r, 4800) / 0.05f;
        EffectChain off;
        off.setTopology(f.data(), static_cast<int>(f.size()), false);
        off.prepare(fs, q);
        run(off, q, x, l, r);
        const float offL = peak(l, 4800) / 0.05f, offR = peak(r, 4800) / 0.05f;
        const float g12 = std::pow(10.0f, 12.0f / 20.0f);
        CHECK(std::fabs(onL - 1) < 0.01f && std::fabs(onR - g12) < 0.05f && std::fabs(offL - 1) < 0.01f && std::fabs(offR - 1) < 0.01f,
              "EQ 2 (+12 dB) a destra: L %.3f, R %.3f (atteso %.3f); split spento: %.3f/%.3f (il lato destro non suona)",
              onL, onR, g12, offL, offR);
    }

    // 4. NAM: uno per lato (Dual) e coppia solo dentro lo stesso lato
    {
        auto linear = [](float g) {
            return std::string("{\"version\":\"0.5.4\",\"architecture\":\"Linear\",\"config\":{\"receptive_field\":1,\"bias\":false},"
                               "\"weights\":[") + std::to_string(g) + "],\"sample_rate\":48000}";
        };
        ParamStore q; quiet(q);
        auto build = [&](EffectChain& c, const std::vector<int>& f) {
            c.setTopology(f.data(), static_cast<int>(f.size()), true);
            c.prepare(fs, q);
            std::string err;
            auto m1 = NamSlot::build(linear(0.5f), fs, EffectChain::kMaxBlock, 0.0, err);
            auto m2 = NamSlot::build(linear(3.0f), fs, EffectChain::kMaxBlock, 0.0, err);
            if (!m1 || !m2) return false;
            c.slot(0).install(std::move(m1), false); c.slot(1).install(std::move(m2), false);
            return true;
        };
        auto x = sine(1000, 0.05f, 9600);
        std::vector<float> l, r;
        EffectChain dual, pair;
        const bool ok1 = build(dual, topo({}, {kBlkNam1}, {kBlkNam2}, {}));
        run(dual, q, x, l, r);
        const float dL = peak(l, 4800) / 0.05f, dR = peak(r, 4800) / 0.05f;
        const bool ok2 = build(pair, topo({}, {kBlkNam1, kBlkNam2}, {}, {}));
        run(pair, q, x, l, r);
        const float pL = peak(l, 4800) / 0.05f, pR = peak(r, 4800) / 0.05f;
        CHECK(ok1 && ok2 && std::fabs(dL - 0.5f) < 0.01f && std::fabs(dR - 3.0f) < 0.02f && std::fabs(pL - 1.5f) < 0.01f &&
                  std::fabs(pR - 1.0f) < 0.01f,
              "NAM 1 a sinistra e NAM 2 a destra: %.3f/%.3f (0,5/3); i due nello stesso lato in serie: %.3f, lato vuoto %.3f",
              dL, dR, pL, pR);
    }

    // 5. due Delay indipendenti: 100 ms a sinistra, 250 ms a destra
    {
        ParamStore q; quiet(q);
        q.set(kDelayOn, 1); q.set(kDelayTimeMs, 100.0f); q.set(kDelayModel, 0);
        q.set(fx2Param(kDelayOn), 1); q.set(fx2Param(kDelayTimeMs), 250.0f); q.set(fx2Param(kDelayModel), 0);
        EffectChain c;
        const auto f = topo({}, {kBlkDelay}, {block2Of(kBlkDelay)}, {});
        c.setTopology(f.data(), static_cast<int>(f.size()), true);
        c.prepare(fs, q);
        std::vector<float> x(24000, 0.0f);
        for (int i = 0; i < 48; ++i) x[i] = 0.5f; // impulso breve
        std::vector<float> l, r;
        run(c, q, x, l, r);
        const float l100 = peak(l, 4500, 5300), l250 = peak(l, 11700, 12500), r100 = peak(r, 4500, 5300), r250 = peak(r, 11700, 12500);
        CHECK(l100 > 0.02f && r250 > 0.02f && l250 < 0.2f * l100 && r100 < 0.2f * r250,
              "Delay a sinistra 100 ms (eco %.3f, a 250 ms %.4f), Delay 2 a destra 250 ms (eco %.3f, a 100 ms %.4f)", l100, l250, r250, r100);
    }

    // 6. hold e stato del secondo Delay separati dal primo
    {
        ParamStore q; quiet(q);
        EffectChain c; c.prepare(fs, q);
        std::vector<float> x(960, 0.0f), l, r;
        c.setDelayHold(1, true, true);
        run(c, q, x, l, r);
        const int s1 = c.delayHoldState.load(), s2 = c.delayHoldState2.load();
        c.setDelayHold(1, false, true);
        run(c, q, x, l, r);
        CHECK(s1 == 0 && s2 == 3 && c.delayHoldState2.load() == 0,
              "hold chiesto al Delay 2 spento e silenzioso: rifiutato solo lì (stato 1 = %d, stato 2 = %d)", s1, s2);
    }

    // 7. accendere e spegnere lo split mentre si suona: dissolvenza, niente click; nessuna allocazione nel thread audio
    {
        ParamStore q; quiet(q); q.set(kDelayOn, 1); q.set(fx2Param(kDelayOn), 1);
        EffectChain c; c.prepare(fs, q);
        const auto f = topo({}, {kBlkDelay}, {block2Of(kBlkDelay)}, {});
        auto x = sine(220, 0.2f, 48000);
        std::vector<float> l(x.size()), r(x.size());
        auto span = [&](int from, int to) { // blocchi da 96, l'ultimo accorciato: mai oltre la fine dei vettori
            for (int o = from; o < to; o += 96) c.process(x.data() + o, l.data() + o, r.data() + o, std::min(96, to - o), q);
        };
        span(0, 16000);
        const long a0 = gAllocs.load();
        const bool ok = c.setTopology(f.data(), static_cast<int>(f.size()), true);
        const long a1 = gAllocs.load();
        span(16000, 32000);
        c.setTopology(f.data(), static_cast<int>(f.size()), false);
        span(32000, 48000);
        const long a2 = gAllocs.load();
        float maxJump = 0, ref = 0;
        for (int i = 15900; i < 17200; ++i) maxJump = std::max(maxJump, std::fabs(l[i] - l[i - 1]));
        for (int i = 31900; i < 33200; ++i) maxJump = std::max(maxJump, std::fabs(l[i] - l[i - 1]));
        for (int i = 12000; i < 15900; ++i) ref = std::max(ref, std::fabs(l[i] - l[i - 1]));
        CHECK(ok && c.activeTopology().split == false && maxJump <= 1.5f * ref + 1e-4f && finiteAll(l) && finiteAll(r) &&
                  a1 == a0 && a2 == a1,
              "split acceso e spento mentre suona: nessun click (salto max %.4f, normale %.4f), nessuna allocazione (%ld)",
              maxJump, ref, a2 - a0);
    }
}


// Solo pad (7z32): con lo split acceso e il Pad in un ramo, in Latch o Moment, a Pad acceso il suonato non passa da quel lato
// (resta il pad); a Pad spento passa. Non conta in Auto, con lo split spento né con il Pad nella parte comune.
static void testPadSolo() {
    using namespace engine;
    printf("\n[Solo pad]\n");
    auto topo = [](std::vector<int> pre, std::vector<int> left, std::vector<int> right, std::vector<int> post) {
        bool used[kNumBlocksAll] = {};
        for (auto* v : {&pre, &left, &right, &post}) for (int b : *v) used[b] = true;
        std::vector<int> f = pre;
        f.push_back(kMarkSplit);
        f.insert(f.end(), left.begin(), left.end());
        f.push_back(kMarkRight);
        f.insert(f.end(), right.begin(), right.end());
        f.push_back(kMarkMix);
        f.insert(f.end(), post.begin(), post.end());
        for (int b = 0; b < kNumBlocksAll; ++b) if (!used[b]) f.push_back(b);
        return f;
    };
    // livello (dB) dei canali L e R nell'ultimo quarto di secondo: col mixer di serie il lato sinistro è tutto a L, il destro a R
    auto level = [&](const std::vector<int>& f, bool split, auto setup) {
        ParamStore q;
        q.set(kGateOn, 0); q.set(fx2Param(kGateOn), 0); q.set(kMasterDb, 0.0f);
        setup(q);
        EffectChain c;
        c.setTopology(f.data(), static_cast<int>(f.size()), split);
        c.prepare(kFs, q);
        auto x = sine(220, 0.2f, 48000);
        std::vector<float> l(x.size(), 0.0f), r(x.size(), 0.0f);
        for (size_t o = 0; o + 96 <= x.size(); o += 96) c.process(x.data() + o, l.data() + o, r.data() + o, 96, q);
        const int tail = 12000;
        return std::make_pair(rmsDb(l.data() + l.size() - tail, tail), rmsDb(r.data() + r.size() - tail, tail));
    };
    const auto left = topo({}, {kBlkPad}, {}, {});
    auto padOn = [](ParamStore& q) { q.set(kPadOn, 1); q.set(kPadMode, 0); }; // Latch, acceso, niente catture: il pad tace
    const auto plain = level(left, true, [&](ParamStore& q) { padOn(q); });
    const auto solo = level(left, true, [&](ParamStore& q) { padOn(q); q.set(kPadSolo, 1); });
    CHECK(plain.first > -25 && solo.first < -80 && solo.second > -25,
          "Solo pad in Latch, Pad acceso nel ramo L: il suonato non passa da L (%.0f dB invece di %.0f), R invariato (%.0f dB)",
          solo.first, plain.first, solo.second);
    const auto moment = level(left, true, [&](ParamStore& q) { padOn(q); q.set(kPadMode, 1); q.set(kPadSolo, 1); });
    CHECK(moment.first < -80, "Solo pad in Moment, Pad acceso: niente suonato da L (%.0f dB)", moment.first);
    const auto autoMode = level(left, true, [&](ParamStore& q) { padOn(q); q.set(kPadMode, 2); q.set(kPadSolo, 1); });
    CHECK(autoMode.first > -25, "Solo pad e Auto si escludono: in Auto il suonato passa (%.0f dB)", autoMode.first);
    const auto padOff = level(left, true, [&](ParamStore& q) { q.set(kPadSolo, 1); });
    CHECK(padOff.first > -25, "Solo pad con il Pad spento: il suonato passa (%.0f dB)", padOff.first);
    const auto noSplit = level(left, false, [&](ParamStore& q) { padOn(q); q.set(kPadSolo, 1); });
    CHECK(noSplit.first > -25 && noSplit.second > -25, "split spento: Solo pad non conta (%.0f / %.0f dB)", noSplit.first, noSplit.second);
    const auto common = level(topo({kBlkPad}, {}, {}, {}), true, [&](ParamStore& q) { padOn(q); q.set(kPadSolo, 1); });
    CHECK(common.first > -25 && common.second > -25, "Pad nella parte comune: Solo pad non conta (%.0f / %.0f dB)",
          common.first, common.second);
    const auto pad2 = level(topo({}, {}, {block2Of(kBlkPad)}, {}), true, [&](ParamStore& q) {
        q.set(fx2Param(kPadOn), 1); q.set(fx2Param(kPadSolo), 1);
    });
    CHECK(fx2Param(kPadSolo) == kPadSolo2 && pad2.second < -80 && pad2.first > -25,
          "Pad 2 nel ramo R con il suo Solo pad: R senza suonato (%.0f dB), L invariato (%.0f dB)", pad2.second, pad2.first);
}

// Mute on bypass (7z51): Latch o Moment, Pad sulla Board: a Pad spento il suonato non passa; a Pad acceso come sempre.
static void testPadMute() {
    using namespace engine;
    printf("\n[Mute on bypass]\n");
    // livello (dB) dell'uscita in due tratti: a Pad spento, poi dopo la pressione (Pad acceso e SUSTAIN)
    auto run = [](int mode, bool mute, bool onBoard, float effectDb) {
        ParamStore q;
        q.set(kGateOn, 0); q.set(kMasterDb, 0.0f);
        q.set(kPadMode, static_cast<float>(mode)); q.set(kPadEffectDb, effectDb); q.set(kPadMute, mute ? 1.0f : 0.0f);
        EffectChain c;
        c.prepare(kFs, q);
        c.setPadOnBoard(onBoard);
        auto x = sine(220, 0.2f, 72000);
        std::vector<float> l(x.size(), 0.0f), r(x.size(), 0.0f);
        for (size_t o = 0; o + 96 <= x.size(); o += 96) {
            if (o == 24000) { q.set(kPadOn, 1); c.padCommand(mode == 1 ? dsp::Pad::kCmdMoment : dsp::Pad::kCmdLatch); }
            if (o == 48000) q.set(kPadOn, 0);
            c.process(x.data() + o, l.data() + o, r.data() + o, 96, q);
        }
        return std::array<double, 3>{rmsDb(l.data() + 12000, 12000), rmsDb(l.data() + 36000, 12000), rmsDb(l.data() + 66000, 6000)};
    };
    for (int mode : {0, 1}) {
        const auto v = run(mode, true, true, -60.0f); // Effetto spento: si sente solo il pulito
        CHECK(v[0] < -80 && v[1] > -25 && v[2] < -80, "%s: spento %.0f dB, premuto %.0f dB, rilasciato %.0f dB",
              mode == 0 ? "Latch" : "Moment", v[0], v[1], v[2]);
    }
    const auto wet = run(0, true, true, 0.0f);
    CHECK(wet[0] < -80 && wet[1] > -25, "il congelato si cattura anche con l'ingresso chiuso (premuto %.0f dB)", wet[1]);
    CHECK(run(2, true, true, -60.0f)[0] > -25, "in Auto non vale: il suonato passa");
    CHECK(run(0, false, true, -60.0f)[0] > -25, "interruttore spento: il suonato passa");
    CHECK(run(0, true, false, -60.0f)[0] > -25, "Pad fuori dalla Board: il suonato passa");
    CHECK(fx2Param(kPadMute) == kPadMute2, "il Pad 2 ha il suo interruttore");
}

int main(int argc, char** argv) {
    testOversampler();
    testDriveAliasing();
    testOverdriveTransparent();
    testCompressor();
    testDComp();
    testPitchShifter();
    testDelay();
    testDelayDuck();
    testDelayHold();
    testDelayHoldChain();
    testReverbs();
    testShimmer();
    testSpringRealism();
    testModulation();
    testTremolo();
    testParamEq();
    testOctaver();
    testAutoWah();
    testRotary();
    testPad();
    testChain(argc > 1 ? argv[1] : nullptr);
    testSplit();
    testPadSolo();
    testPadMute();
    printf("\n%s (%d fallimenti)\n", gFailures == 0 ? "TUTTI I TEST SUPERATI" : "CI SONO FALLIMENTI", gFailures);
    return gFailures == 0 ? 0 : 1;
}

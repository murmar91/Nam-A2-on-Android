// player_tests.cpp — test numerici del player play-along (gira su PC, anche con sanitizer).
#include <algorithm>
#include <atomic>
#include <chrono>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <new>
#include <thread>
#include <vector>

#include "player/BackingPlayer.h"

// ---------------------------------------------------------------- contatore di allocazioni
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

using player::BackingPlayer;
using player::TrackBuffer;

static int gFail = 0;
#define CHECK(cond, ...) do { if (cond) { std::printf("  ok   "); } else { std::printf("  FAIL "); ++gFail; } \
    std::printf(__VA_ARGS__); std::printf("\n"); } while (0)

static constexpr double kEngine = 48000.0;
static constexpr int kBlock = 192;

/// Brano sintetico: funzione f(t) -> campione, stereo identico.
template <typename F>
static std::unique_ptr<TrackBuffer> makeTrack(double rate, double seconds, F f) {
    auto t = std::make_unique<TrackBuffer>(rate);
    const int64_t n = static_cast<int64_t>(rate * seconds);
    std::vector<int16_t> buf(static_cast<size_t>(n) * 2);
    for (int64_t i = 0; i < n; ++i) {
        const double v = f(static_cast<double>(i) / rate);
        const auto s = static_cast<int16_t>(std::lround(std::clamp(v, -1.0, 1.0) * 32767.0));
        buf[2 * i] = s; buf[2 * i + 1] = s;
    }
    t->append(buf.data(), n);
    t->finish();
    return t;
}

/// Esegue il player per [seconds] e restituisce il canale sinistro.
static std::vector<float> run(BackingPlayer& p, double seconds) {
    const int total = static_cast<int>(seconds * kEngine);
    std::vector<float> out;
    out.reserve(static_cast<size_t>(total));
    float L[kBlock], R[kBlock];
    for (int done = 0; done < total; done += kBlock) {
        std::fill(L, L + kBlock, 0.0f); std::fill(R, R + kBlock, 0.0f);
        p.process(L, R, kBlock);
        out.insert(out.end(), L, L + kBlock);
    }
    return out;
}

static double state(BackingPlayer& p, int idx) { double s[player::kNumPlayerState]; p.getState(s, player::kNumPlayerState); return s[idx]; }

/// Ampiezza della componente a f (Hz) su x[from, from+len).
static double toneAmp(const std::vector<float>& x, size_t from, size_t len, double f) {
    double re = 0, im = 0;
    for (size_t i = 0; i < len; ++i) {
        const double w = 0.5 - 0.5 * std::cos(2 * M_PI * i / (len - 1));
        re += x[from + i] * w * std::cos(2 * M_PI * f * i / kEngine);
        im += x[from + i] * w * std::sin(2 * M_PI * f * i / kEngine);
    }
    return 2.0 * std::sqrt(re * re + im * im) / (0.5 * len);
}

/// Frequenza dominante (ricerca a passi di 1 Hz attorno a una stima).
static double peakFreq(const std::vector<float>& x, size_t from, size_t len, double lo, double hi) {
    double best = lo, bestA = 0;
    for (double f = lo; f <= hi; f += 1.0) { const double a = toneAmp(x, from, len, f); if (a > bestA) { bestA = a; best = f; } }
    return best;
}

/// Massimo salto campione-campione (rilevatore di click).
static double maxStep(const std::vector<float>& x, size_t from, size_t to) {
    double m = 0;
    for (size_t i = from + 1; i < to && i < x.size(); ++i) m = std::max(m, static_cast<double>(std::fabs(x[i] - x[i - 1])));
    return m;
}

static double snrDb(const std::vector<float>& x, size_t from, size_t len, double f, double amp) {
    // stima il residuo togliendo la sinusoide di miglior adattamento (fase/ampiezza via proiezione)
    double c = 0, s = 0, cc = 0, ss = 0;
    for (size_t i = 0; i < len; ++i) {
        const double ph = 2 * M_PI * f * static_cast<double>(i) / kEngine;
        c += x[from + i] * std::cos(ph); s += x[from + i] * std::sin(ph);
        cc += std::cos(ph) * std::cos(ph); ss += std::sin(ph) * std::sin(ph);
    }
    const double a = c / cc, b = s / ss;
    double err = 0, sig = 0;
    for (size_t i = 0; i < len; ++i) {
        const double ph = 2 * M_PI * f * static_cast<double>(i) / kEngine;
        const double fit = a * std::cos(ph) + b * std::sin(ph);
        err += (x[from + i] - fit) * (x[from + i] - fit);
        sig += fit * fit;
    }
    (void)amp;
    return 10.0 * std::log10(sig / std::max(err, 1e-30));
}

int main() {
    std::printf("== Player play-along ==\n");

    // 1) Stessa frequenza: copia esatta
    {
        BackingPlayer p; p.prepare(kEngine, 4096);
        p.install(makeTrack(48000, 3, [](double t) { return 0.5 * std::sin(2 * M_PI * 1000 * t); }), false);
        p.setPlaying(true);
        auto y = run(p, 1.0);
        double err = 0;
        for (size_t i = 2000; i < 40000; ++i) {
            const double ref = std::lround(0.5 * std::sin(2 * M_PI * 1000 * (i / kEngine)) * 32767.0) / 32768.0;
            err = std::max(err, std::fabs(y[i] - ref));
        }
        CHECK(err < 1e-6, "48k->48k bit-exact dopo la dissolvenza (errore max %.2e)", err);
    }

    // 2) Resampler 44.1k -> 48k: qualità
    {
        BackingPlayer p; p.prepare(kEngine, 4096);
        p.install(makeTrack(44100, 3, [](double t) { return 0.5 * std::sin(2 * M_PI * 1000 * t); }), false);
        p.setPlaying(true);
        auto y = run(p, 1.5);
        const double snr = snrDb(y, 10000, 48000, 1000, 0.5);
        CHECK(snr > 85.0, "44.1k->48k, 1 kHz: SNR %.1f dB (> 85)", snr);
        auto pp = BackingPlayer(); (void)pp;
        BackingPlayer q; q.prepare(kEngine, 4096);
        q.install(makeTrack(44100, 3, [](double t) { return 0.5 * std::sin(2 * M_PI * 15000 * t); }), false);
        q.setPlaying(true);
        auto z = run(q, 1.5);
        const double snr2 = snrDb(z, 10000, 48000, 15000, 0.5);
        CHECK(snr2 > 70.0, "44.1k->48k, 15 kHz: SNR %.1f dB (> 70)", snr2);
        BackingPlayer d; d.prepare(kEngine, 4096);
        d.install(makeTrack(96000, 3, [](double t) { return 0.5 * std::sin(2 * M_PI * 30000 * t); }), false);
        d.setPlaying(true);
        auto w = run(d, 1.5);
        double rms = 0; for (size_t i = 10000; i < 58000; ++i) rms += w[i] * w[i];
        rms = std::sqrt(rms / 48000);
        CHECK(20 * std::log10(rms / 0.3536) < -80, "96k->48k: 30 kHz (oltre Nyquist) attenuato a %.1f dB", 20 * std::log10(rms / 0.3536 + 1e-12));
    }

    // 3) Salti, pausa e ripresa senza click
    {
        BackingPlayer p; p.prepare(kEngine, 4096);
        p.install(makeTrack(48000, 20, [](double t) { return 0.6 * std::sin(2 * M_PI * 220 * t); }), false);
        p.setPlaying(true);
        std::vector<float> all = run(p, 0.5);
        p.seekSeconds(7.3123); auto a = run(p, 0.3); all.insert(all.end(), a.begin(), a.end());
        p.setPlaying(false); auto b = run(p, 0.2); all.insert(all.end(), b.begin(), b.end());
        p.setPlaying(true); auto c = run(p, 0.3); all.insert(all.end(), c.begin(), c.end());
        const double natural = 0.6 * 2 * M_PI * 220 / kEngine;
        const double m = maxStep(all, 0, all.size());
        CHECK(m < natural * 1.6, "salto/pausa/ripresa: salto max %.4f (sinusoide %.4f) -> nessun click", m, natural);
        CHECK(std::fabs(state(p, player::kPsPosition) - (7.3123 + 0.6)) < 0.03, "posizione dopo salto+ripresa %.3f s (attesa ~%.3f)", state(p, player::kPsPosition), 7.3123 + 0.6);
    }

    // 4) Loop A-B: periodo esatto e giunzione senza click
    {
        BackingPlayer p; p.prepare(kEngine, 4096);
        // rampa di frequenza: ogni punto del brano è diverso (una giunzione sbagliata si vedrebbe)
        p.install(makeTrack(44100, 30, [](double t) { return 0.5 * std::sin(2 * M_PI * (200 * t + 10 * t * t)); }), false);
        p.setLoop(2.0, 3.25, true);
        p.seekSeconds(1.5);
        p.setPlaying(true);
        auto y = run(p, 6.0);
        const double maxF = 200 + 20 * 3.25;
        const double natural = 0.5 * 2 * M_PI * maxF / kEngine;
        CHECK(maxStep(y, 2000, y.size()) < natural * 1.8, "loop A-B 2.00-3.25 s: salto max %.4f (limite %.4f)", maxStep(y, 2000, y.size()), natural * 1.8);
        // Periodicità: l'uscita si ripete ogni 1.25 s esatti (dopo il primo giro)
        const size_t per = static_cast<size_t>(1.25 * kEngine);
        double diff = 0;
        for (size_t i = static_cast<size_t>(2.0 * kEngine); i < static_cast<size_t>(3.0 * kEngine); ++i) diff = std::max(diff, static_cast<double>(std::fabs(y[i] - y[i + per])));
        CHECK(diff < 2e-3, "loop: ripetizione identica ogni 1.25 s (diff max %.2e)", diff);
        const double pos = state(p, player::kPsPosition);
        CHECK(pos >= 2.0 && pos < 3.25, "posizione dentro il loop: %.3f s", pos);
        CHECK(state(p, player::kPsLoopCount) == 4.0, "giri del loop contati: %.0f (attesi 4 in 6 s)", state(p, player::kPsLoopCount));
        // con lo stretcher (velocità 0,8): i giri si contano sulla lettura, un po' in anticipo sull'ascolto
        BackingPlayer q; q.prepare(kEngine, 4096);
        q.install(makeTrack(44100, 30, [](double t) { return 0.5 * std::sin(2 * M_PI * 220 * t); }), false);
        q.setLoop(2.0, 3.25, true);
        q.seekSeconds(1.5);
        q.setSpeed(0.8f);
        q.setPlaying(true);
        run(q, 6.0);
        const double loops = state(q, player::kPsLoopCount);
        CHECK(loops >= 3.0 && loops <= 4.0, "giri del loop a velocità 0,8: %.0f (3 o 4)", loops);
    }

    // 5) Pitch shift +12 / -5 semitoni (stretch) con file a 44.1 kHz
    {
        for (float semis : {12.0f, -5.0f}) {
            BackingPlayer p; p.prepare(kEngine, 4096);
            p.install(makeTrack(44100, 10, [](double t) { return 0.5 * std::sin(2 * M_PI * 440 * t); }), false);
            p.setPitchSemitones(semis);
            p.setPlaying(true);
            auto y = run(p, 1.0);
            const double p1 = state(p, player::kPsPosition);
            auto y2 = run(p, 1.0);
            y.insert(y.end(), y2.begin(), y2.end());
            const double p2 = state(p, player::kPsPosition);
            const double want = 440.0 * std::pow(2.0, semis / 12.0);
            const double f = peakFreq(y, 48000, 32768, want * 0.9, want * 1.1);
            CHECK(std::fabs(f / want - 1.0) < 0.004, "pitch %+.0f semitoni: %.1f Hz (atteso %.1f)", semis, f, want);
            CHECK(std::fabs((p2 - p1) - 1.0) < 0.01, "  velocità invariata: +%.3f s di brano in 1 s", p2 - p1);
            CHECK(p1 > 0.85 && p1 < 0.95, "  avvio: %.0f ms di silenzio iniziale (latenza dello stretcher)", (1.0 - p1) * 1000);
        }
    }

    // 6) Velocità 0.75x senza cambio di intonazione + allineamento del salto
    {
        BackingPlayer p; p.prepare(kEngine, 4096);
        // brano a segmenti: 0-5 s a 300 Hz, 5-10 s a 600 Hz
        p.install(makeTrack(44100, 10, [](double t) { return 0.5 * std::sin(2 * M_PI * (t < 5 ? 300 : 600) * t); }), false);
        p.setSpeed(0.75f);
        p.seekSeconds(5.2);
        p.setPlaying(true);
        auto y = run(p, 1.0);
        const double p1 = state(p, player::kPsPosition);
        auto y2 = run(p, 1.0);
        y.insert(y.end(), y2.begin(), y2.end());
        const double p2 = state(p, player::kPsPosition);
        const double f = peakFreq(y, 9600, 16384, 250, 700);
        CHECK(std::fabs(f - 600) < 3, "velocità 0.75x dopo salto a 5.2 s: %.1f Hz (atteso 600, intonazione invariata)", f);
        CHECK(std::fabs((p2 - p1) - 0.75) < 0.01, "  +%.3f s di brano in 1 s (atteso 0.750)", p2 - p1);
        // primo campione udibile: deve essere il punto di arrivo del salto (5.2 s), non prima
        size_t first = 0; while (first < y.size() && std::fabs(y[first]) < 1e-3) ++first;
        CHECK(p1 > 5.2 + 0.6 && p1 < 5.2 + 0.75, "  allineamento: posizione %.3f s dopo 1 s (primo suono a %.0f ms)", p1, first * 1000.0 / kEngine);
        const double natural = 0.5 * 2 * M_PI * 600 / kEngine;
        CHECK(maxStep(y, 0, y.size()) < natural * 2.0, "  ingresso nel modo stretch senza click (salto max %.4f)", maxStep(y, 0, y.size()));
    }

    // 7) Fine brano, ripartenza, decodifica in corso
    {
        BackingPlayer p; p.prepare(kEngine, 4096);
        p.install(makeTrack(48000, 1.0, [](double t) { return 0.3 * std::sin(2 * M_PI * 500 * t); }), false);
        p.setPlaying(true);
        run(p, 1.5);
        CHECK(state(p, player::kPsAtEnd) == 1.0 && state(p, player::kPsPlaying) == 0.0, "fine brano: si ferma e segnala la fine");
        p.setPlaying(true);
        run(p, 0.2);
        CHECK(state(p, player::kPsPosition) < 0.3 && state(p, player::kPsPlaying) == 1.0, "play alla fine: riparte dall'inizio (%.3f s)", state(p, player::kPsPosition));

        BackingPlayer q; q.prepare(kEngine, 4096);
        auto t = std::make_unique<TrackBuffer>(48000.0);
        TrackBuffer* raw = t.get();
        q.install(std::move(t), false);
        std::vector<int16_t> chunk(48000 * 2, 1000);
        q.append(chunk.data(), 24000); // 0.5 s
        q.setPlaying(true);
        run(q, 1.0);
        CHECK(state(q, player::kPsBuffering) == 1.0 && std::fabs(state(q, player::kPsPosition) - 0.5) < 0.02,
              "decodifica in corso: attende a %.3f s senza leggere oltre", state(q, player::kPsPosition));
        q.append(chunk.data(), 48000);
        q.finish();
        run(q, 0.5);
        CHECK(state(q, player::kPsBuffering) == 0.0 && state(q, player::kPsPosition) > 0.9, "riprende quando arrivano i dati (%.3f s)", state(q, player::kPsPosition));
        (void)raw;
    }

    // 8) Nessuna allocazione nel thread audio (tutti i modi, salti, loop, cambi di pitch/velocità)
    {
        BackingPlayer p; p.prepare(kEngine, 4096);
        p.install(makeTrack(44100, 30, [](double t) { return 0.4 * std::sin(2 * M_PI * 330 * t); }), false);
        float L[kBlock], R[kBlock];
        gAllocs = 0; gTrackAlloc = true;
        p.setPlaying(true);
        for (int i = 0; i < 3000; ++i) {
            if (i == 300) p.setPitchSemitones(3);
            if (i == 600) p.seekSeconds(12.0);
            if (i == 900) p.setSpeed(0.6f);
            if (i == 1200) p.setLoop(13.0, 14.0, true);
            if (i == 1500) p.setPitchSemitones(-7);
            if (i == 1800) { p.setPitchSemitones(0); p.setSpeed(1.0f); }
            if (i == 2100) p.setPlaying(false);
            if (i == 2200) p.setPlaying(true);
            if (i == 2500) p.setLoop(0, 0, false);
            std::fill(L, L + kBlock, 0.0f); std::fill(R, R + kBlock, 0.0f);
            p.process(L, R, kBlock);
        }
        gTrackAlloc = false;
        CHECK(gAllocs.load() == 0, "process(): %ld allocazioni (attese 0)", gAllocs.load());
    }

    // 9) Scambio del brano con il thread audio attivo
    {
        BackingPlayer p; p.prepare(kEngine, 4096);
        std::atomic<bool> stop{false};
        std::thread audio([&] {
            float L[kBlock], R[kBlock];
            while (!stop) { std::fill(L, L + kBlock, 0.f); std::fill(R, R + kBlock, 0.f); p.process(L, R, kBlock); std::this_thread::sleep_for(std::chrono::microseconds(200)); }
        });
        for (int k = 0; k < 20; ++k) {
            p.install(makeTrack(k % 2 ? 44100 : 48000, 2, [](double t) { return 0.2 * std::sin(2 * M_PI * 440 * t); }), true);
            p.setPitchSemitones(k % 3 == 0 ? 2.0f : 0.0f);
            p.setPlaying(true);
            std::this_thread::sleep_for(std::chrono::milliseconds(5));
        }
        stop = true; audio.join();
        CHECK(state(p, player::kPsLoaded) == 1.0, "20 scambi di brano con il thread audio attivo");
    }

    // 10) CPU
    {
        auto bench = [](float semis, float speed, double src) {
            BackingPlayer p; p.prepare(kEngine, 4096);
            p.install(makeTrack(src, 40, [](double t) { return 0.3 * std::sin(2 * M_PI * 440 * t) + 0.2 * std::sin(2 * M_PI * 1234 * t); }), false);
            p.setPitchSemitones(semis); p.setSpeed(speed); p.setPlaying(true);
            float L[kBlock], R[kBlock];
            const int blocks = static_cast<int>(20.0 * kEngine / kBlock);
            std::vector<double> per;
            per.reserve(static_cast<size_t>(blocks));
            const auto t0 = std::chrono::steady_clock::now();
            for (int i = 0; i < blocks; ++i) {
                const auto b0 = std::chrono::steady_clock::now();
                p.process(L, R, kBlock);
                per.push_back(std::chrono::duration<double>(std::chrono::steady_clock::now() - b0).count());
            }
            const double s = std::chrono::duration<double>(std::chrono::steady_clock::now() - t0).count();
            std::sort(per.begin(), per.end());
            // p99: il massimo assoluto su PC/VM condivisi è dominato dal sistema operativo
            std::printf("  CPU  pitch %+.0f, velocità %.2f, file %.1f kHz: %.2f %% di un core (blocco p99 %.0f%% del tempo di blocco)\n",
                        semis, speed, src / 1000, 100.0 * s / 20.0, 100.0 * per[per.size() * 99 / 100] / (kBlock / kEngine));
        };
        bench(0, 1.0f, 48000);
        bench(0, 1.0f, 44100);
        bench(3, 1.0f, 44100);
        bench(0, 0.75f, 44100);
        bench(-12, 0.5f, 44100);
    }

    std::printf(gFail ? "\n%d TEST FALLITI\n" : "\nTutti i test del player superati\n", gFail);
    return gFail ? 1 : 0;
}

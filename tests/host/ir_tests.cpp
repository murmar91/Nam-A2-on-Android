// Convoluzione a partizioni, lettura WAV, ricampionamento e preparazione delle IR (dsp/Convolver.h, dsp/IrLoader.h).
#include <algorithm>
#include <atomic>
#include <chrono>
#include <cmath>
#include <cstring>
#include <thread>
#include <cstdio>
#include <cstdlib>
#include <random>
#include <vector>

#include "dsp/IrLoader.h"
#include "engine/Handoff.h"

static int fails = 0;
#define CHECK(c) do { if (!(c)) { std::printf("  FAIL %s:%d  %s\n", __FILE__, __LINE__, #c); ++fails; } } while (0)
#define CHECKF(c, ...) do { if (!(c)) { std::printf("  FAIL %s:%d  ", __FILE__, __LINE__); std::printf(__VA_ARGS__); std::printf("\n"); ++fails; } } while (0)

static std::vector<float> noise(int n, unsigned seed, float amp = 1.0f) {
    std::mt19937 g(seed);
    std::uniform_real_distribution<float> d(-amp, amp);
    std::vector<float> v(n);
    for (auto& x : v) x = d(g);
    return v;
}

/// Riferimento: convoluzione diretta in double.
static std::vector<float> directConv(const std::vector<float>& x, const std::vector<float>& h) {
    std::vector<float> y(x.size(), 0.0f);
    for (size_t n = 0; n < x.size(); ++n) {
        double acc = 0.0;
        for (size_t k = 0; k < h.size() && k <= n; ++k) acc += static_cast<double>(h[k]) * x[n - k];
        y[n] = static_cast<float>(acc);
    }
    return y;
}

/// Passa x nel convolutore a blocchi di dimensioni variabili.
static std::vector<float> runChunks(dsp::PartitionedConvolver& c, const std::vector<float>& x, unsigned seed, bool inPlace = false) {
    std::vector<float> y(x.size(), 0.0f);
    std::mt19937 g(seed);
    size_t pos = 0;
    while (pos < x.size()) {
        const int want = 1 + static_cast<int>(g() % 600);
        const int n = static_cast<int>(std::min<size_t>(want, x.size() - pos));
        if (inPlace) {
            std::vector<float> tmp(x.begin() + static_cast<long>(pos), x.begin() + static_cast<long>(pos) + n);
            c.process(tmp.data(), tmp.data(), n);
            std::copy(tmp.begin(), tmp.end(), y.begin() + static_cast<long>(pos));
        } else {
            c.process(x.data() + pos, y.data() + pos, n);
        }
        pos += static_cast<size_t>(n);
    }
    return y;
}

static double maxErr(const std::vector<float>& a, const std::vector<float>& b) {
    double e = 0.0;
    for (size_t i = 0; i < a.size(); ++i) e = std::max(e, static_cast<double>(std::fabs(a[i] - b[i])));
    return e;
}

// ---- WAV in memoria ----
static void put32(std::vector<uint8_t>& v, uint32_t x) { for (int i = 0; i < 4; ++i) v.push_back(static_cast<uint8_t>(x >> (8 * i))); }
static void put16(std::vector<uint8_t>& v, uint16_t x) { v.push_back(static_cast<uint8_t>(x)); v.push_back(static_cast<uint8_t>(x >> 8)); }
static void tag(std::vector<uint8_t>& v, const char* t) { for (int i = 0; i < 4; ++i) v.push_back(static_cast<uint8_t>(t[i])); }

/// interleaved: valori in [-1,1]. fmtTag 1 = PCM, 3 = float, 0xFFFE = extensible (con sottoformato sub).
static std::vector<uint8_t> makeWav(const std::vector<float>& inter, int channels, int rate, int bits, int fmtTag, int sub = 0) {
    std::vector<uint8_t> data;
    for (float f : inter) {
        if (fmtTag == 3 || sub == 3) {
            if (bits == 32) { uint8_t b[4]; std::memcpy(b, &f, 4); data.insert(data.end(), b, b + 4); }
            else { double d = f; uint8_t b[8]; std::memcpy(b, &d, 8); data.insert(data.end(), b, b + 8); }
        } else if (bits == 8) {
            data.push_back(static_cast<uint8_t>(std::lround(f * 127.0) + 128));
        } else if (bits == 16) {
            put16(data, static_cast<uint16_t>(static_cast<int16_t>(std::lround(f * 32767.0))));
        } else if (bits == 24) {
            const int32_t x = static_cast<int32_t>(std::lround(f * 8388607.0));
            data.push_back(static_cast<uint8_t>(x)); data.push_back(static_cast<uint8_t>(x >> 8)); data.push_back(static_cast<uint8_t>(x >> 16));
        } else {
            put32(data, static_cast<uint32_t>(static_cast<int32_t>(std::lround(f * 2147483647.0))));
        }
    }
    std::vector<uint8_t> v;
    tag(v, "RIFF"); put32(v, 0); tag(v, "WAVE");
    tag(v, "fmt ");
    const bool ext = fmtTag == 0xFFFE;
    put32(v, ext ? 40 : 16);
    put16(v, static_cast<uint16_t>(fmtTag)); put16(v, static_cast<uint16_t>(channels)); put32(v, static_cast<uint32_t>(rate));
    put32(v, static_cast<uint32_t>(rate * channels * bits / 8)); put16(v, static_cast<uint16_t>(channels * bits / 8)); put16(v, static_cast<uint16_t>(bits));
    if (ext) {
        put16(v, 22); put16(v, static_cast<uint16_t>(bits)); put32(v, 0);
        put16(v, static_cast<uint16_t>(sub)); for (int i = 0; i < 14; ++i) v.push_back(0); // GUID: i primi 2 byte sono il formato
    }
    tag(v, "LIST"); put32(v, 4); tag(v, "INFO"); // un chunk in mezzo da saltare
    tag(v, "data"); put32(v, static_cast<uint32_t>(data.size()));
    v.insert(v.end(), data.begin(), data.end());
    return v;
}


// ---- IR sintetiche per il selettore di lunghezza e la «seconda botta» ----

/// Rumore che decade di 60 dB in rt60 secondi (coda di cassa, stanza o riverbero), con eventuale passa-basso a un polo.
static std::vector<float> decay(int n, double rate, double rt60, unsigned seed, float amp = 1.0f, double lowpassHz = 0.0) {
    std::mt19937 g(seed);
    std::normal_distribution<float> d(0.0f, 1.0f);
    std::vector<float> v(n);
    const double k = std::log(1000.0) / (rt60 * rate); // ampiezza: -60 dB in rt60
    const float a = lowpassHz > 0 ? static_cast<float>(std::exp(-2.0 * 3.14159265358979 * lowpassHz / rate)) : 0.0f;
    float lp = 0.0f;
    for (int i = 0; i < n; ++i) {
        lp = a * lp + (1.0f - a) * d(g);
        v[i] = amp * lp * static_cast<float>(std::exp(-k * i));
    }
    return v;
}
static void addAt(std::vector<float>& dst, const std::vector<float>& src, size_t at, float gain = 1.0f) {
    for (size_t i = 0; i < src.size() && at + i < dst.size(); ++i) dst[at + i] += gain * src[i];
}
static double energy(const std::vector<float>& v) {
    double e = 0.0;
    for (float x : v) e += static_cast<double>(x) * x;
    return e;
}
/// Rumore di fondo costante a floorDb sotto 1 (dither, rumore della misura).
static void addFloor(std::vector<float>& v, double floorDb, unsigned seed) {
    std::mt19937 g(seed);
    std::normal_distribution<float> d(0.0f, static_cast<float>(std::pow(10.0, floorDb / 20.0)));
    for (float& x : v) x += d(g);
}

/// prepareTaps com'era prima del selettore e del taglio della seconda botta: riferimento per «le IR vere non cambiano».
static bool prepareTapsBefore(const dsp::IrSource& src, double engineRate, dsp::PreparedIr& out, double maxSeconds) {
    float peak = 0.0f;
    for (float v : src.mono) peak = std::max(peak, std::fabs(v));
    if (!(peak > 1e-9f)) return false;
    size_t start = 0;
    while (start + 1 < src.mono.size() && std::fabs(src.mono[start]) < peak * 1e-3f) ++start;
    const size_t keepIn = static_cast<size_t>(std::ceil(maxSeconds * src.rate)) + 64;
    const size_t end = std::min(src.mono.size(), start + keepIn);
    std::vector<float> cut(src.mono.begin() + static_cast<long>(start), src.mono.begin() + static_cast<long>(end));
    std::vector<float> h = dsp::resample(cut, src.rate, engineRate);
    const size_t maxN = static_cast<size_t>(std::floor(maxSeconds * engineRate));
    out.truncated = (end - start) < (src.mono.size() - start) || h.size() > maxN;
    if (h.size() > maxN) h.resize(maxN);
    if (out.truncated) {
        const size_t fade = std::min(h.size(), std::max<size_t>(64, h.size() / 10));
        for (size_t i = 0; i < fade; ++i) {
            const double g = 0.5 * (1.0 + std::cos(3.14159265358979323846 * static_cast<double>(i + 1) / static_cast<double>(fade)));
            h[h.size() - fade + i] *= static_cast<float>(g);
        }
    }
    double e = 0.0;
    for (float v : h) e += static_cast<double>(v) * v;
    if (!(e > 1e-24)) return false;
    const float g = static_cast<float>(1.0 / std::sqrt(e));
    for (float& v : h) v *= g;
    out.seconds = static_cast<double>(h.size()) / engineRate;
    out.taps = std::move(h);
    return true;
}

/// IR come le Fender difettose: corpo di cassa che si spegne, silenzio, poi una risposta isolata (bassi) a burstMs.
/// ratioDb = energia della botta rispetto al corpo. Restituisce il campione d'inizio della botta in *burstAt.
static std::vector<float> defectIr(double rate, double totalMs, double bodyRt60, double burstMs, double ratioDb, double floorDb,
                                   unsigned seed, size_t* burstAt) {
    const int n = static_cast<int>(totalMs * rate / 1000.0);
    std::vector<float> v(n, 0.0f);
    std::vector<float> body = decay(static_cast<int>(rate * bodyRt60 * 2.2), rate, bodyRt60, seed, 1.0f, 6000.0);
    body[0] += 3.0f; // picco iniziale come in una IR vera
    addAt(v, body, 0);
    const size_t at = static_cast<size_t>(burstMs * rate / 1000.0);
    std::vector<float> burst = decay(static_cast<int>(rate * 0.15), rate, 0.07, seed + 1, 1.0f, 400.0);
    const double g = std::sqrt(std::pow(10.0, ratioDb / 10.0) * energy(body) / energy(burst));
    addAt(v, burst, at, static_cast<float>(g));
    if (floorDb > -200) addFloor(v, floorDb, seed + 2);
    *burstAt = at;
    return v;
}

int main() {
    // IR_ONLY_THREADS=1: solo la consegna col thread audio (per ThreadSanitizer in CI, dove il resto sarebbe lento)
    const bool onlyThreads = std::getenv("IR_ONLY_THREADS") != nullptr;
    if (!onlyThreads) {
    // ---------- convoluzione a partizioni = convoluzione diretta ----------
    {
        const int lengths[] = {1, 2, 50, 127, 128, 129, 255, 256, 257, 300, 1000, 4096, 9000};
        for (int len : lengths) {
            const auto h = noise(len, 100 + len, 0.3f);
            const auto x = noise(7000, 7 + len, 1.0f);
            dsp::PartitionedConvolver c;
            c.setIr(h.data(), len);
            const auto ref = directConv(x, h);
            const auto got = runChunks(c, x, 31 + len);
            double peak = 0.0;
            for (float v : ref) peak = std::max(peak, static_cast<double>(std::fabs(v)));
            const double err = maxErr(ref, got);
            CHECKF(err < 2e-4 * std::max(1.0, peak), "lunghezza %d: errore %.2e (picco %.2f)", len, err, peak);
        }
    }
    // stesso risultato sul posto (in == out) e dopo reset()
    {
        const auto h = noise(700, 5, 0.2f);
        const auto x = noise(5000, 6);
        dsp::PartitionedConvolver c;
        c.setIr(h.data(), 700);
        const auto a = runChunks(c, x, 1);
        c.reset();
        const auto b = runChunks(c, x, 2, true);
        CHECKF(maxErr(a, b) < 1e-4, "reset/sul posto: errore %.2e", maxErr(a, b));
    }
    // zero latenza: IR = impulso unitario → uscita identica; impulso ritardato di 500 → ritardo esatto
    {
        const auto x = noise(3000, 9);
        dsp::PartitionedConvolver c;
        const float one = 1.0f;
        c.setIr(&one, 1);
        CHECKF(maxErr(runChunks(c, x, 3), x) < 1e-6, "impulso unitario");

        std::vector<float> d(501, 0.0f);
        d[500] = 1.0f;
        dsp::PartitionedConvolver c2;
        c2.setIr(d.data(), 501);
        const auto y = runChunks(c2, x, 4);
        double e = 0.0;
        for (size_t i = 0; i < x.size(); ++i) e = std::max(e, static_cast<double>(std::fabs(y[i] - (i >= 500 ? x[i - 500] : 0.0f))));
        CHECKF(e < 1e-4, "ritardo di 500 campioni: errore %.2e", e);
    }
    // una IR vuota lascia passare il segnale
    {
        dsp::PartitionedConvolver c;
        const auto x = noise(100, 1);
        std::vector<float> y(100);
        c.process(x.data(), y.data(), 100);
        CHECK(maxErr(x, y) == 0.0);
    }
    // costo: 1 s di IR a 48 kHz, 20 s di audio
    {
        const auto h = noise(48000, 11, 0.01f);
        const auto x = noise(48000 * 20, 12);
        dsp::PartitionedConvolver c;
        c.setIr(h.data(), 48000);
        std::vector<float> y(x.size());
        const auto t0 = std::chrono::steady_clock::now();
        for (size_t p = 0; p < x.size(); p += 96) c.process(x.data() + p, y.data() + p, 96);
        const double s = std::chrono::duration<double>(std::chrono::steady_clock::now() - t0).count();
        std::printf("  costo: 1 s di IR, 20 s di audio in blocchi da 96 → %.2f s (%.1f %% di un core)\n", s, 100.0 * s / 20.0);
        CHECKF(s < 20.0, "troppo lento");
    }

    // ---------- lettura WAV ----------
    {
        const std::vector<float> st = {0.5f, -0.5f, 0.25f, 0.75f, -1.0f, 1.0f}; // 3 frame stereo
        dsp::IrSource s;
        std::string err;
        CHECK(dsp::decodeWav(makeWav(st, 2, 44100, 16, 1).data(), makeWav(st, 2, 44100, 16, 1).size(), s, err));
        CHECK(s.mono.size() == 3 && s.channels == 2 && s.rate == 44100.0);
        CHECK(std::fabs(s.mono[0] - 0.0f) < 1e-3 && std::fabs(s.mono[1] - 0.5f) < 1e-3 && std::fabs(s.mono[2] - 0.0f) < 1e-3);

        const std::vector<float> m = {0.1f, -0.2f, 0.3f, 0.9f};
        for (int bits : {8, 16, 24, 32}) {
            const auto w = makeWav(m, 1, 48000, bits, 1);
            dsp::IrSource t;
            CHECKF(dsp::decodeWav(w.data(), w.size(), t, err), "PCM %d bit: %s", bits, err.c_str());
            const double tol = bits == 8 ? 0.02 : 1e-3;
            for (size_t i = 0; i < m.size() && t.mono.size() == m.size(); ++i) CHECKF(std::fabs(t.mono[i] - m[i]) < tol, "PCM %d bit campione %zu", bits, i);
        }
        for (int bits : {32, 64}) {
            const auto w = makeWav(m, 1, 96000, bits, 3);
            dsp::IrSource t;
            CHECKF(dsp::decodeWav(w.data(), w.size(), t, err), "float %d bit", bits);
            CHECK(t.mono.size() == 4 && t.rate == 96000.0 && std::fabs(t.mono[3] - 0.9f) < 1e-6);
        }
        {
            const auto w = makeWav(m, 1, 48000, 32, 0xFFFE, 3); // extensible con sottoformato float
            dsp::IrSource t;
            CHECK(dsp::decodeWav(w.data(), w.size(), t, err) && t.mono.size() == 4 && std::fabs(t.mono[1] + 0.2f) < 1e-6);
            const auto w2 = makeWav(m, 1, 48000, 24, 0xFFFE, 1); // extensible PCM 24 bit
            CHECK(dsp::decodeWav(w2.data(), w2.size(), t, err) && t.mono.size() == 4 && std::fabs(t.mono[3] - 0.9f) < 1e-3);
        }
        {   // file interrotto: la dimensione dichiarata supera quella presente
            auto w = makeWav(m, 1, 48000, 16, 1);
            w.resize(w.size() - 2);
            dsp::IrSource t;
            CHECK(dsp::decodeWav(w.data(), w.size(), t, err) && t.mono.size() == 3);
        }
        const uint8_t junk[64] = {1, 2, 3};
        CHECK(!dsp::decodeWav(junk, sizeof junk, s, err) && !err.empty());
        const auto wbad = makeWav(m, 1, 48000, 16, 2); // ADPCM: non supportato
        CHECK(!dsp::decodeWav(wbad.data(), wbad.size(), s, err));
        const auto wrate = makeWav(m, 1, 100, 16, 1);
        CHECK(!dsp::decodeWav(wrate.data(), wrate.size(), s, err));
        // «._nome.wav» di macOS (AppleDouble): rifiutato con un messaggio che spiega cosa caricare
        std::vector<uint8_t> apple(4096, 0);
        apple[0] = 0x00; apple[1] = 0x05; apple[2] = 0x16; apple[3] = 0x07; apple[4] = 0x00; apple[5] = 0x02;
        std::memcpy(apple.data() + 8, "Mac OS X        ", 16);
        CHECK(!dsp::decodeWav(apple.data(), apple.size(), s, err) && err.find("macOS") != std::string::npos);
    }

    // ---------- IR lunga (cabinet con coda di 730 ms, 275 partizioni): un click non produce un secondo picco ----------
    {
        const double rate = 48000.0;
        dsp::IrSource src;
        src.rate = rate;
        src.mono.assign(35100, 0.0f);
        src.mono[35] = 1.0f;
        for (size_t i = 36; i < src.mono.size(); ++i) src.mono[i] = 0.3f * std::exp(-static_cast<double>(i - 35) / 300.0) * std::sin(0.4 * static_cast<double>(i));
        std::string err;
        auto f = dsp::makeIrFilter(src, rate, err);
        CHECK(f != nullptr && f->conv.partitions() >= 270);
        if (f) {
            const int N = static_cast<int>(rate * 2);
            std::vector<float> x(N, 0.0f), y(N, 0.0f);
            x[1000] = 1.0f;
            for (int pos = 0; pos < N; pos += 96) f->conv.process(x.data() + pos, y.data() + pos, std::min(96, N - pos));
            double peak = 0.0;
            for (float v : y) peak = std::max(peak, static_cast<double>(std::fabs(v)));
            double later = 0.0; // dopo 100 ms dal click la risposta vera è sotto −80 dB: un eco si vedrebbe subito
            for (int i = 1000 + 4800; i < N; ++i) later = std::max(later, static_cast<double>(std::fabs(y[i])));
            CHECKF(later < peak * 1e-3, "eco dopo il click: %.1f dB", 20.0 * std::log10(later / peak));
        }
    }

    // ---------- ricampionamento ----------
    {
        const double pi = 3.14159265358979323846;
        for (const auto& [from, to] : {std::pair<double, double>{44100, 48000}, {96000, 48000}, {48000, 44100}, {48000, 96000}}) {
            std::vector<float> x(static_cast<size_t>(from * 0.2));
            for (size_t i = 0; i < x.size(); ++i) x[i] = static_cast<float>(std::sin(2.0 * pi * 1000.0 * static_cast<double>(i) / from));
            const auto y = dsp::resample(x, from, to);
            CHECKF(std::fabs(static_cast<double>(y.size()) - static_cast<double>(x.size()) * to / from) <= 1.0, "%.0f→%.0f: lunghezza", from, to);
            double e = 0.0;
            for (size_t i = y.size() / 4; i < 3 * y.size() / 4; ++i)
                e = std::max(e, std::fabs(static_cast<double>(y[i]) - std::sin(2.0 * pi * 1000.0 * static_cast<double>(i) / to)));
            CHECKF(e < 2e-3, "%.0f→%.0f: errore della sinusoide %.2e", from, to, e);
        }
        // abbassando la frequenza, un tono sopra il nuovo Nyquist non deve passare (anti-alias)
        std::vector<float> hi(9600);
        for (size_t i = 0; i < hi.size(); ++i) hi[i] = static_cast<float>(std::sin(2.0 * pi * 30000.0 * static_cast<double>(i) / 96000.0));
        const auto lo = dsp::resample(hi, 96000, 48000);
        double pk = 0.0;
        for (size_t i = lo.size() / 4; i < 3 * lo.size() / 4; ++i) pk = std::max(pk, static_cast<double>(std::fabs(lo[i])));
        CHECKF(pk < 0.02, "tono a 30 kHz dopo il dimezzamento: %.3f", pk);
    }

    // ---------- preparazione ----------
    {
        std::string err;
        dsp::IrSource s;
        s.rate = 48000;
        s.mono.assign(2000, 0.0f);
        s.mono[300] = 1.0f; s.mono[310] = 0.5f; s.mono[900] = -0.25f;
        dsp::PreparedIr p;
        CHECK(dsp::prepareTaps(s, 48000, p, err));
        CHECKF(std::fabs(p.taps[0]) > 0.1f, "silenzio iniziale tolto: primo tap %.3f", p.taps[0]);
        double e = 0.0;
        for (float v : p.taps) e += static_cast<double>(v) * v;
        CHECKF(std::fabs(e - 1.0) < 1e-4, "energia unitaria: %.5f", e);
        CHECK(!p.truncated);

        dsp::IrSource lng;
        lng.rate = 48000;
        lng.mono = noise(48000 * 3, 2, 0.1f);
        dsp::PreparedIr q;
        CHECK(dsp::prepareTaps(lng, 48000, q, err));
        CHECK(q.truncated && q.taps.size() == 48000);
        CHECKF(std::fabs(q.taps.back()) < 0.05f * std::fabs(q.taps[q.taps.size() / 2]) + 1e-3f, "dissolvenza in coda");

        dsp::IrSource z;
        z.mono.assign(100, 0.0f);
        CHECK(!dsp::prepareTaps(z, 48000, p, err) && !err.empty());

        // dallo stesso suono a frequenze diverse la lunghezza in secondi resta uguale
        dsp::IrSource a = s;
        a.rate = 96000;
        a.mono.assign(4000, 0.0f);
        a.mono[600] = 1.0f; a.mono[1800] = -0.25f;
        dsp::PreparedIr r;
        CHECK(dsp::prepareTaps(a, 48000, r, err));
        CHECKF(std::fabs(r.seconds - (4000.0 - 600.0) / 2.0 / 48000.0) < 0.002, "lunghezza dopo il ricampionamento: %.4f s", r.seconds);

        auto f = dsp::makeIrFilter(s, 48000, err);
        CHECK(f && f->taps == static_cast<int>(p.taps.size()) && f->conv.ready());
    }

    // ---------- consegna al thread audio (senza thread audio: installa subito) ----------
    {
        engine::Handoff<int> h;
        CHECK(h.acquire() == nullptr && !h.has());
        CHECK(h.install(std::make_unique<int>(7), false));
        CHECK(h.acquire() && *h.acquire() == 7 && h.has());
        CHECK(h.install(std::make_unique<int>(9), false) && *h.acquire() == 9);
        CHECK(h.clear(false) && h.acquire() == nullptr && !h.has());
    }


    // ---------- selettore di lunghezza: Nat./8192/4096/2048/1024 campioni a 48 kHz (durata fissa) ----------
    {
        std::string err;
        for (double fileRate : {44100.0, 48000.0, 96000.0}) {
            dsp::IrSource s; s.rate = fileRate; s.mono = decay(static_cast<int>(fileRate * 0.6), fileRate, 0.25, 21);
            for (double engineRate : {44100.0, 48000.0}) {
                dsp::PreparedIr nat, ref;
                CHECK(dsp::prepareTaps(s, engineRate, nat, err) && prepareTapsBefore(s, engineRate, ref, dsp::kIrMaxSeconds));
                CHECKF(nat.taps == ref.taps && nat.echoCut == 0.0, "naturale = come prima (file %.0f, motore %.0f)", fileRate, engineRate);
                for (int k = 1; k < dsp::kIrLengthChoices; ++k) {
                    auto f = dsp::makeIrFilter(s, engineRate, err, dsp::kIrMaxSeconds, false, k);
                    const int want = static_cast<int>(std::floor(dsp::kIrLengthSamples[k] / 48000.0 * engineRate));
                    CHECKF(f && f->taps == want && f->lengthIndex == k && !f->truncated,
                           "lunghezza %d: %d campioni a %.0f Hz (attesi %d)", dsp::kIrLengthSamples[k], f ? f->taps : -1, engineRate, want);
                    // stessa durata a ogni frequenza del motore
                    CHECKF(f && std::fabs(f->seconds - dsp::kIrLengthSamples[k] / 48000.0) < 1.0 / engineRate + 1e-9, "durata %.4f s", f ? f->seconds : 0.0);
                }
            }
        }
        // a 48 kHz con un file a 48 kHz: i primi campioni sono quelli della IR intera (stessa forma, solo la coda sfuma)
        dsp::IrSource s; s.rate = 48000; s.mono = decay(48000, 48000, 0.3, 22);
        dsp::PreparedIr full, cut;
        CHECK(dsp::prepareTaps(s, 48000, full, err) && dsp::prepareTaps(s, 48000, cut, err, dsp::kIrMaxSeconds, dsp::irLengthSeconds(4)));
        CHECK(cut.taps.size() == 1024 && cut.truncated);
        double ratio = cut.taps[0] / full.taps[0], worst = 0.0;
        for (size_t i = 0; i < 900; ++i) worst = std::max(worst, std::fabs(cut.taps[i] - ratio * full.taps[i]));
        CHECKF(worst < 1e-5, "1024: prima della dissolvenza è la stessa IR (scarto %.2e)", worst);
        CHECK(std::fabs(cut.taps[1023]) < 1e-3f * std::fabs(cut.taps[0]) + 1e-6f); // finisce sfumata, niente gradino
        CHECK(dsp::irLengthIndex(0.0f) == 0 && dsp::irLengthIndex(2.0f) == 2 && dsp::irLengthIndex(9.0f) == 4 && dsp::irLengthIndex(-1.0f) == 0);
        // la IR libera (2 s): stesso selettore
        auto fx = dsp::makeIrFilter(s, 48000, err, dsp::kIrFxMaxSeconds, true, 1);
        CHECK(fx && fx->taps == 8192 && fx->convR.ready());
    }

    // ---------- «seconda botta» isolata (IR Fender con eco): tolta, il resto identico ----------
    {
        std::string err;
        struct Case { const char* name; double rate, totalMs, rt60, burstMs, ratioDb, floorDb; };
        const Case cases[] = {
            {"come Deluxe Reverb Oxford 44,1", 44100, 731, 0.035, 582, -40, -125},
            {"come Deluxe Reverb Oxford 48", 48000, 731, 0.035, 582, -40, -125},
            {"come Brownface More Mids", 44100, 429, 0.030, 171, -47, -105},
            {"come Brownface Less Mids", 44100, 429, 0.030, 171, -58, -105},
            {"botta debole, senza rumore", 48000, 900, 0.040, 400, -70, -300},
        };
        for (const Case& c : cases) {
            size_t at = 0;
            dsp::IrSource s; s.rate = c.rate; s.mono = defectIr(c.rate, c.totalMs, c.rt60, c.burstMs, c.ratioDb, c.floorDb, 31, &at);
            const size_t cutAt = dsp::lateBurstStart(s.mono.data(), s.mono.size(), s.rate);
            CHECKF(cutAt < at && cutAt + static_cast<size_t>(0.012 * c.rate) >= at, "%s: taglio a %.1f ms (botta a %.1f ms)", c.name,
                   cutAt * 1000.0 / c.rate, at * 1000.0 / c.rate);
            for (double engineRate : {44100.0, 48000.0}) {
                dsp::PreparedIr p, ref;
                CHECK(dsp::prepareTaps(s, engineRate, p, err));
                CHECKF(p.echoCut > 0.0 && std::fabs(p.echoCut - cutAt / c.rate) < 1e-9, "%s: echoCut %.3f s", c.name, p.echoCut);
                CHECKF(p.seconds < c.burstMs / 1000.0 && !p.truncated, "%s: IR finisce prima della botta (%.0f ms)", c.name, p.seconds * 1000);
                // la parte tenuta è esattamente la IR di prima, tagliata dove comincia la botta
                dsp::IrSource head = s; head.mono.resize(cutAt);
                CHECK(prepareTapsBefore(head, engineRate, ref, dsp::kIrMaxSeconds));
                CHECKF(p.taps == ref.taps, "%s: parte tenuta identica (motore %.0f)", c.name, engineRate);
            }
            // con un selettore più corto della botta il taglio non serve e non cambia nulla
            dsp::PreparedIr a, b;
            CHECK(dsp::prepareTaps(s, 48000, a, err, dsp::kIrMaxSeconds, dsp::irLengthSeconds(1)));
            if (c.burstMs > 180) { CHECK(a.echoCut == 0.0 && a.taps.size() == 8192); }
        }
        // un convolutore con la IR tolta della botta: dopo la fine della risposta l'uscita resta in silenzio (niente ripetizione)
        size_t at = 0;
        dsp::IrSource s; s.rate = 48000; s.mono = defectIr(48000, 731, 0.035, 582, -40, -125, 32, &at);
        auto f = dsp::makeIrFilter(s, 48000, err);
        CHECK(f && f->echoCut > 0.5 && f->echoCut < 0.582);
        std::vector<float> x(48000, 0.0f), y(48000);
        x[0] = 1.0f;
        f->conv.process(x.data(), y.data(), 48000);
        double late = 0.0, all = 0.0;
        for (size_t i = 0; i < y.size(); ++i) { all += double(y[i]) * y[i]; if (i >= at) late += double(y[i]) * y[i]; }
        CHECKF(late == 0.0, "nessuna energia dopo %.0f ms (%.2e)", at / 48.0, late / all);
    }

    // ---------- IR vere lunghe (riverberi, stanze, corpi acustici, eco volute): identiche a prima, campione per campione ----------
    {
        int checked = 0, changed = 0;
        // full = confronto completo con prepareTaps di prima (lento: ricampionamento); altrimenti solo il rilevatore sul tratto
        // usato con i due limiti (1 s dopo i modelli, 2 s per la IR libera): se non trova nulla il percorso è quello di prima
        auto same = [&](const char* what, const dsp::IrSource& s, bool full = true) {
            size_t start = 0;
            float peak = 0.0f;
            for (float v : s.mono) peak = std::max(peak, std::fabs(v));
            while (start + 1 < s.mono.size() && std::fabs(s.mono[start]) < peak * 1e-3f) ++start;
            for (double maxS : {dsp::kIrMaxSeconds, dsp::kIrFxMaxSeconds}) {
                const size_t n = std::min(s.mono.size() - start, static_cast<size_t>(std::ceil(maxS * s.rate)) + 64);
                ++checked;
                bool ok = dsp::lateBurstStart(s.mono.data() + start, n, s.rate) == n;
                if (ok && full) {
                    for (double engineRate : {44100.0, 48000.0}) {
                        if (engineRate != s.rate && !(checked % 4 == 0)) continue; // il ricampionamento solo ogni tanto
                        dsp::PreparedIr p, ref; std::string err;
                        ok = ok && dsp::prepareTaps(s, engineRate, p, err, maxS) && prepareTapsBefore(s, engineRate, ref, maxS) &&
                             p.taps == ref.taps && p.echoCut == 0.0 && p.truncated == ref.truncated;
                    }
                }
                if (!ok) {
                    ++changed;
                    std::printf("  FAIL IR vera cambiata: %s (limite %.0f s): taglio a %.1f ms\n", what, maxS,
                                dsp::lateBurstStart(s.mono.data() + start, n, s.rate) * 1000.0 / s.rate);
                }
            }
        };
        char name[160];
        // riverberi e stanze: varie code, con e senza rumore di fondo
        for (double rate : {44100.0, 48000.0}) {
            for (double rt : {0.25, 0.6, 1.2, 2.5, 4.0}) {
                for (double floorDb : {-300.0, -120.0, -90.0, -60.0}) {
                    dsp::IrSource s; s.rate = rate; s.mono = decay(static_cast<int>(rate * std::min(3.0, rt * 1.5)), rate, rt, 40, 1.0f, 8000.0);
                    s.mono[0] += 2.0f;
                    if (floorDb > -200) addFloor(s.mono, floorDb, 41);
                    std::snprintf(name, sizeof(name), "riverbero RT60 %.2f s, fondo %.0f dB, %.0f Hz", rt, floorDb, rate);
                    same(name, s);
                }
            }
        }
        // riverbero con pre-delay in silenzio digitale dopo il suono diretto (il caso più vicino alla botta), anche molto basso
        for (double pre : {20.0, 50.0, 100.0, 170.0, 300.0}) {
            for (double wetDb : {10.0, 0.0, -10.0, -20.0, -25.0, -32.0}) {
                for (bool cabDry : {false, true}) {
                    const double rate = 48000;
                    dsp::IrSource s; s.rate = rate; s.mono.assign(static_cast<size_t>(rate * 2.5), 0.0f);
                    std::vector<float> dry = cabDry ? decay(static_cast<int>(rate * 0.012), rate, 0.004, 42, 1.0f, 5000.0) : std::vector<float>{1.0f};
                    dry[0] += 1.0f;
                    addAt(s.mono, dry, 0);
                    std::vector<float> wet = decay(static_cast<int>(rate * 2.2), rate, 1.4, 43, 1.0f, 7000.0);
                    addAt(s.mono, wet, static_cast<size_t>(pre * rate / 1000.0), static_cast<float>(std::sqrt(std::pow(10.0, wetDb / 10.0) * energy(dry) / energy(wet))));
                    std::snprintf(name, sizeof(name), "pre-delay %.0f ms, riverbero %+.0f dB, %s", pre, wetDb, cabDry ? "cassa" : "impulso");
                    same(name, s);
                }
            }
        }
        // eco volute: slapback e delay a più ripetizioni, separati da silenzio
        for (double gapMs : {80.0, 120.0, 250.0, 400.0}) {
            for (double fbDb : {-3.0, -6.0, -12.0, -20.0}) {
                const double rate = 48000;
                dsp::IrSource s; s.rate = rate; s.mono.assign(static_cast<size_t>(rate * 2.0), 0.0f);
                std::vector<float> cab = decay(static_cast<int>(rate * 0.05), rate, 0.012, 44, 1.0f, 6000.0);
                cab[0] += 2.0f;
                for (int r = 0; r < 6; ++r) addAt(s.mono, cab, static_cast<size_t>(r * gapMs * rate / 1000.0), static_cast<float>(std::pow(10.0, r * fbDb / 20.0)));
                std::snprintf(name, sizeof(name), "eco ogni %.0f ms, ripetizioni %+.0f dB", gapMs, fbDb);
                same(name, s);
            }
        }
        // casi difficili trovati con lo stress test (milioni di IR casuali, fuori dalla CI): ripetizioni a cavallo dei 30 ms,
        // code ripidissime (la finestra da 5 ms vede l'attacco in due punti), fondo appena sotto -90 dB
        for (double gapMs : {29.6, 30.4, 31.0, 41.0, 42.0, 44.0, 46.0, 33.0}) {
            for (double fbDb : {-6.8, -8.4, -14.4, -14.7, -16.3, -22.5, -25.0}) {
                for (double rt : {0.005, 0.013, 0.025, 0.035}) {
                    for (double rate : {44100.0, 48000.0, 96000.0}) {
                        dsp::IrSource s; s.rate = rate; s.mono.assign(static_cast<size_t>(rate * 1.2), 0.0f);
                        std::vector<float> cab = decay(static_cast<int>(rate * 0.08), rate, rt, 45, 1.0f, 6000.0);
                        cab[0] += 2.0f;
                        for (int r = 0; r < 30; ++r) addAt(s.mono, cab, static_cast<size_t>(r * gapMs * rate / 1000.0), static_cast<float>(std::pow(10.0, r * fbDb / 20.0)));
                        if (fbDb < -20) addFloor(s.mono, -91.0, 46);
                        std::snprintf(name, sizeof(name), "eco ogni %.1f ms, %+.1f dB, coda %.3f s, %.0f Hz", gapMs, fbDb, rt, rate);
                        same(name, s, false);
                    }
                }
            }
        }
        // casse con code rumorose (deconvoluzione), corpo di chitarra acustica (modi smorzati), IR a fase lineare (pre-ringing)
        for (unsigned seed = 50; seed < 60; ++seed) {
            const double rate = seed % 2 ? 44100.0 : 48000.0;
            dsp::IrSource s; s.rate = rate; s.mono = decay(static_cast<int>(rate * 0.5), rate, 0.08, seed, 1.0f, 6000.0);
            s.mono[0] += 3.0f;
            addFloor(s.mono, -70.0 - 3.0 * (seed - 50), seed);
            same("cassa con coda rumorosa", s);
        }
        {
            const double rate = 48000;
            dsp::IrSource s; s.rate = rate; s.mono.assign(static_cast<size_t>(rate * 1.2), 0.0f);
            const double modes[][3] = {{98, 0.8, 1.0}, {196, 0.6, 0.7}, {220, 0.5, 0.5}, {410, 0.35, 0.4}, {980, 0.2, 0.3}, {2300, 0.08, 0.2}};
            for (size_t i = 0; i < s.mono.size(); ++i)
                for (const auto& m : modes) s.mono[i] += static_cast<float>(m[2] * std::exp(-6.9 * i / (m[1] * rate)) * std::sin(2 * 3.14159265358979 * m[0] * i / rate));
            same("corpo di chitarra acustica", s);
            dsp::IrSource lin; lin.rate = rate; lin.mono.assign(4096, 0.0f);
            for (int i = 0; i < 4096; ++i) {
                const double t = i - 2048.0, a = 2 * 3.14159265358979 * 4000.0 / rate * t;
                lin.mono[static_cast<size_t>(i)] = static_cast<float>((t == 0 ? 1.0 : std::sin(a) / a) * (0.42 + 0.5 * std::cos(3.14159265358979 * t / 2048) + 0.08 * std::cos(2 * 3.14159265358979 * t / 2048)));
            }
            same("fase lineare (pre-ringing)", lin);
        }
        // e a caso: 300 riverberi/stanze/eco con parametri casuali
        std::mt19937 g(77);
        std::uniform_real_distribution<double> u(0.0, 1.0);
        for (int k = 0; k < 300; ++k) {
            const double rate = u(g) < 0.5 ? 44100.0 : 48000.0;
            dsp::IrSource s; s.rate = rate; s.mono.assign(static_cast<size_t>(rate * (0.3 + 2.5 * u(g))), 0.0f);
            std::vector<float> dry = decay(static_cast<int>(rate * 0.2), rate, 0.01 + 0.1 * u(g), 1000 + k, 1.0f, 3000 + 6000 * u(g));
            dry[0] += 2.0f;
            addAt(s.mono, dry, 0);
            const double wetDb = -32.0 + 40.0 * u(g);
            std::vector<float> wet = decay(static_cast<int>(s.mono.size()), rate, 0.2 + 3.0 * u(g), 2000 + k, 1.0f, 2000 + 8000 * u(g));
            addAt(s.mono, wet, static_cast<size_t>(u(g) * 0.3 * rate), static_cast<float>(std::sqrt(std::pow(10.0, wetDb / 10.0) * energy(dry) / energy(wet))));
            if (u(g) < 0.7) addFloor(s.mono, -130.0 + 70.0 * u(g), 3000 + k);
            same("casuale", s, false);
        }
        for (int k = 0; k < 100; ++k) { // eco casuali: ripetizioni da -1 a -30 dB l'una, distanza 40–500 ms
            const double rate = u(g) < 0.5 ? 44100.0 : 48000.0;
            dsp::IrSource s; s.rate = rate; s.mono.assign(static_cast<size_t>(rate * 2.0), 0.0f);
            std::vector<float> cab = decay(static_cast<int>(rate * 0.06), rate, 0.005 + 0.02 * u(g), 5000 + k, 1.0f, 6000.0);
            cab[0] += 2.0f;
            const double gapMs = 40 + 460 * u(g), fbDb = -1.0 - 29.0 * u(g);
            for (int r = 0; r < 12; ++r) addAt(s.mono, cab, static_cast<size_t>(r * gapMs * rate / 1000.0), static_cast<float>(std::pow(10.0, r * fbDb / 20.0)));
            const bool fl = u(g) < 0.5; const double floorDb = -140.0 + 40.0 * u(g);
            if (fl) addFloor(s.mono, floorDb, 6000 + k);
            std::snprintf(name, sizeof(name), "eco casuale: ogni %.0f ms, %+.1f dB, fondo %s %.0f dB, %.0f Hz", gapMs, fbDb, fl ? "si" : "no", floorDb, rate);
            same(name, s, false);
        }
        CHECKF(changed == 0, "IR vere cambiate: %d su %d", changed, checked);
        std::printf("  IR vere lunghe controllate: %d, identiche a prima: %d\n", checked, checked - changed);

        // e il contrario: 100 IR difettose casuali (botta da -36 a -70 dB dopo il silenzio) vengono tutte ripulite
        int found = 0;
        for (int k = 0; k < 100; ++k) {
            size_t at = 0;
            const double rate = u(g) < 0.5 ? 44100.0 : 48000.0;
            const double burstMs = 160 + 500 * u(g);
            auto v = defectIr(rate, burstMs + 200, 0.02 + 0.02 * u(g), burstMs, -36.0 - 34.0 * u(g), u(g) < 0.5 ? -300.0 : -110.0 - 20.0 * u(g), 4000 + k, &at);
            const size_t c = dsp::lateBurstStart(v.data(), v.size(), rate);
            if (c < at && c + static_cast<size_t>(0.012 * rate) >= at) ++found;
        }
        CHECKF(found == 100, "IR difettose ripulite: %d su 100", found);
    }

    } // fine dei test senza thread

    // ---------- consegna con la IR precedente ancora in uso (dissolvenza incrociata), con un thread audio vero ----------
    {
        struct Obj { int id; std::atomic<int>* alive; Obj(int i, std::atomic<int>* a) : id(i), alive(a) { ++*alive; } ~Obj() { --*alive; } };
        std::atomic<int> alive{0};
        engine::Handoff<Obj, true> h;
        CHECK(h.install(std::make_unique<Obj>(0, &alive), false) && h.previous() == nullptr);
        std::atomic<bool> stop{false};
        std::atomic<long> blocks{0};
        std::atomic<int> bad{0};
        std::thread audio([&] {
            int hold = 0, lastId = -1;
            while (!stop.load()) {
                Obj* cur = h.acquire();
                if (cur && cur->id < lastId) ++bad; // mai un oggetto più vecchio di quello già adottato
                if (cur) lastId = cur->id;
                if (Obj* old = h.previous()) {
                    if (old->id >= (cur ? cur->id : 0)) ++bad; // la precedente è davvero la precedente
                    volatile int touch = old->id; (void)touch; // la si usa (ASan/TSan: deve essere ancora viva)
                    if (++hold >= 5) { h.donePrevious(); hold = 0; } // «dissolvenza» di 5 blocchi
                }
                blocks.fetch_add(1);
                std::this_thread::sleep_for(std::chrono::microseconds(200));
            }
            h.donePrevious();
        });
        int okInstalls = 0;
        for (int i = 1; i <= 40; ++i) okInstalls += h.install(std::make_unique<Obj>(i, &alive), true) ? 1 : 0;
        CHECK(okInstalls == 40);
        CHECK(h.clear(true));
        stop.store(true);
        audio.join();
        CHECKF(bad.load() == 0 && alive.load() == 0, "consegna con precedente: errori %d, oggetti vivi %d", bad.load(), alive.load());
        // senza thread audio: subito, nessuna precedente
        CHECK(h.install(std::make_unique<Obj>(100, &alive), false) && h.previous() == nullptr && h.acquire()->id == 100);
        CHECK(h.clear(false) && alive.load() == 0);
    }

    std::printf(fails ? "ir_tests: %d errori\n" : "ir_tests: tutti superati\n", fails);
    return fails ? 1 : 0;
}

// rec_tests.cpp — test della registrazione (WAV, registratore, sessione, misura della latenza, esportazione).
// Gira su PC, anche con AddressSanitizer/UBSan e ThreadSanitizer.
#include <algorithm>
#include <atomic>
#include <chrono>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <filesystem>
#include <new>
#include <random>
#include <string>
#include <thread>
#include <vector>

#include <unistd.h>

#include "engine/EffectChain.h"
#include "rec/LatencyProbe.h"
#include "rec/Recorder.h"
#include "rec/Renderer.h"
#include "rec/SessionPlayer.h"
#include "rec/WavFile.h"

// ---------------------------------------------------------------- contatore di allocazioni (thread audio)
static thread_local bool tTrackAlloc = false;
static std::atomic<long> gAllocs{0};
void* operator new(size_t n) {
    if (tTrackAlloc) gAllocs.fetch_add(1);
    if (void* p = std::malloc(n ? n : 1)) return p;
    throw std::bad_alloc();
}
void operator delete(void* p) noexcept { std::free(p); }
void operator delete(void* p, size_t) noexcept { std::free(p); }
void* operator new[](size_t n) { return operator new(n); }
void operator delete[](void* p) noexcept { std::free(p); }
void operator delete[](void* p, size_t) noexcept { std::free(p); }

static int gFail = 0;
#define CHECK(cond, ...) do { if (cond) { std::printf("  ok   "); } else { std::printf("  FAIL "); ++gFail; } \
    std::printf(__VA_ARGS__); std::printf("\n"); } while (0)

namespace fs = std::filesystem;
static fs::path gDir;
static std::string path(const char* name) { return (gDir / name).string(); }

/// Segnale di prova riconoscibile per posizione: valore diverso per ogni frame (nessuna ambiguità di allineamento).
// In double: con argomenti fino a ~5000 rad il seno in float cambia di ~2e-4 a seconda di come il compilatore contrae/vettorizza
// (FMA, GCC diversi): scrittore e verifica devono calcolare lo stesso numero.
static float sig(int64_t f, int ch = 0) { return static_cast<float>(0.4 * std::sin(0.0137 * static_cast<double>(f) + 1.3 * ch) + 0.0001 * static_cast<double>(f % 97)); }

static void writeWav(const std::string& p, int ch, int rate, int64_t frames, int64_t offset, rec::SampleFormat fmt = rec::SampleFormat::Float32) {
    rec::WavWriter w;
    std::string err;
    w.open(p, ch, rate, fmt, err);
    std::vector<float> buf(static_cast<size_t>(frames) * ch);
    for (int64_t i = 0; i < frames; ++i) for (int c = 0; c < ch; ++c) buf[static_cast<size_t>(i * ch + c)] = sig(i + offset, c);
    w.write(buf.data(), frames);
    w.close();
}

// ======================================================================================== WAV
static void testWav() {
    std::printf("\n[WAV]\n");
    for (auto fmt : {rec::SampleFormat::Float32, rec::SampleFormat::Pcm24, rec::SampleFormat::Pcm16}) {
        const char* name = fmt == rec::SampleFormat::Float32 ? "float32" : (fmt == rec::SampleFormat::Pcm24 ? "pcm24" : "pcm16");
        const std::string p = path("rt.wav");
        writeWav(p, 2, 48000, 10000, 0, fmt);
        rec::WavReader r;
        std::string err;
        const bool ok = r.open(p, err);
        CHECK(ok && r.frames() == 10000 && r.channels() == 2 && r.sampleRate() == 48000, "%s: intestazione (%lld frame)", name, (long long)r.frames());
        std::vector<float> b(2 * 300);
        r.read(-100, 300, b.data()); // 100 frame di silenzio prima dell'inizio
        double maxErr = 0.0;
        bool silence = true;
        for (int i = 0; i < 100; ++i) silence = silence && b[2 * i] == 0.0f && b[2 * i + 1] == 0.0f;
        for (int i = 100; i < 300; ++i) for (int c = 0; c < 2; ++c) maxErr = std::max(maxErr, (double)std::fabs(b[2 * i + c] - sig(i - 100, c)));
        const double tol = fmt == rec::SampleFormat::Float32 ? 1e-6 : (fmt == rec::SampleFormat::Pcm24 ? 2e-7 : 4e-5);
        CHECK(silence && maxErr <= tol, "%s: lettura con posizione negativa, errore %.2g", name, maxErr);
        r.read(9900, 300, b.data()); // oltre la fine: silenzio
        bool tail = true;
        for (int i = 100; i < 300; ++i) tail = tail && b[2 * i] == 0.0f;
        CHECK(tail && std::fabs(b[0] - sig(9900, 0)) <= tol, "%s: lettura oltre la fine", name);
    }
    // registrazione interrotta: dimensioni nell'intestazione a zero (il processo è stato ucciso prima dell'aggiornamento)
    {
        const std::string p = path("broken.wav");
        writeWav(p, 1, 44100, 5000, 0);
        FILE* f = std::fopen(p.c_str(), "r+b");
        const unsigned char zero[4] = {0, 0, 0, 0};
        std::fseek(f, 4, SEEK_SET); std::fwrite(zero, 1, 4, f);
        std::fseek(f, 52, SEEK_SET); std::fwrite(zero, 1, 4, f); // dimensione del chunk data (float: intestazione da 56)
        std::fclose(f);
        // e un frame scritto a metà in coda
        f = std::fopen(p.c_str(), "ab"); std::fwrite(zero, 1, 2, f); std::fclose(f);
        rec::WavReader r;
        std::string err;
        CHECK(r.open(p, err) && r.frames() == 5000, "WAV senza dimensioni: letto dalla lunghezza del file (%lld frame)", (long long)r.frames());
        r.close();
        const int64_t fixed = rec::repairWav(p);
        rec::WavReader r2;
        CHECK(fixed == 5000 && r2.open(p, err) && r2.frames() == 5000, "riparazione dell'intestazione: %lld frame", (long long)fixed);
    }
    {
        const std::string p = path("pk.wav");
        writeWav(p, 1, 48000, 48000, 0);
        const auto pk = rec::wavPeaks(p, 480);
        float mx = 0; for (float v : pk) mx = std::max(mx, v);
        CHECK(pk.size() == 100 && mx > 0.39f && mx < 0.42f, "picchi: %zu valori, massimo %.3f", pk.size(), mx);
    }
}

// ======================================================================================== registratore
static void testRecorder() {
    std::printf("\n[Registratore]\n");
    rec::Recorder r;
    const std::string di = path("t_di.wav"), wet = path("t_wet.wav"), base = path("t_base.wav");
    std::string err = r.start(di, wet, base, 48000, true, true);
    CHECK(err.empty(), "avvio con tre tracce %s", err.c_str());
    constexpr int B = 192;
    const int blocks = 2000; // 8 s
    std::atomic<long> allocs{0};
    auto nowMicros = [] {
        return std::chrono::duration_cast<std::chrono::microseconds>(std::chrono::steady_clock::now().time_since_epoch()).count();
    };
    const int64_t us0 = nowMicros();
    std::thread audio([&] {
        tTrackAlloc = true;
        float d[B], wl[B], wr[B], bl[B], br[B];
        int64_t pos = 1000; // la sessione parte da 1000 ma avanza solo dal blocco 5
        for (int k = 0; k < blocks; ++k) {
            const bool adv = k >= 5;
            for (int i = 0; i < B; ++i) {
                const int64_t f = pos + i;
                d[i] = sig(f); wl[i] = sig(f, 1); wr[i] = sig(f, 2); bl[i] = 0.5f * sig(f, 3); br[i] = 0.5f * sig(f, 4);
            }
            r.push(d, wl, wr, bl, br, B, pos, adv);
            if (adv) pos += B;
            if (k % 50 == 0) std::this_thread::sleep_for(std::chrono::milliseconds(1));
        }
        tTrackAlloc = false;
    });
    audio.join();
    const int64_t us1 = nowMicros();
    double rs[rec::kNumRecorderState] = {};
    r.getState(rs, rec::kNumRecorderState);
    CHECK(rs[rec::kRsStartMicros] >= static_cast<double>(us0) && rs[rec::kRsStartMicros] <= static_cast<double>(us1),
          "istante di partenza (orologio monotono) %.0f fra %lld e %lld", rs[rec::kRsStartMicros], (long long)us0, (long long)us1);
    const auto res = r.stop(true);
    CHECK(res.frames == (blocks - 5) * B && res.startFrame == 1000 && res.overflow == 0 && !res.writeError,
          "frame %lld (attesi %d), inizio %lld, persi %lld", (long long)res.frames, (blocks - 5) * B, (long long)res.startFrame, (long long)res.overflow);
    CHECK(gAllocs.load() == 0, "nessuna allocazione nel thread audio (%ld)", gAllocs.load());
    CHECK(res.basePeak > 0.19f && res.basePeak < 0.21f, "picco della base %.3f", res.basePeak);
    rec::WavReader a, b, c;
    std::string e;
    const bool ok = a.open(di, e) && b.open(wet, e) && c.open(base, e);
    CHECK(ok && a.frames() == res.frames && b.frames() == res.frames && c.frames() == res.frames && a.channels() == 1 && b.channels() == 2,
          "tre file della stessa lunghezza");
    std::vector<float> x(2 * 1000);
    double err1 = 0;
    for (int64_t at : {int64_t(0), int64_t(123456), res.frames - 1000}) {
        a.read(at, 1000, x.data());
        for (int i = 0; i < 1000; ++i) err1 = std::max(err1, (double)std::fabs(x[i] - sig(1000 + at + i)));
        b.read(at, 1000, x.data());
        for (int i = 0; i < 1000; ++i) err1 = std::max(err1, (double)std::fabs(x[2 * i + 1] - sig(1000 + at + i, 2)));
        c.read(at, 1000, x.data());
        for (int i = 0; i < 1000; ++i) err1 = std::max(err1, (double)std::fabs(x[2 * i] - 0.5f * sig(1000 + at + i, 3)));
    }
    CHECK(err1 < 1e-6, "contenuto identico e allineato fra le tracce (errore %.2g)", err1);
    // senza attesa della sessione: parte subito, inizio 0
    err = r.start(path("q_di.wav"), "", "", 48000, false, false);
    float d[64] = {};
    r.push(d, nullptr, nullptr, nullptr, nullptr, 64, 777, false);
    const auto r2 = r.stop(false);
    CHECK(err.empty() && r2.frames == 64 && r2.startFrame == 0, "registrazione rapida: parte subito (%lld frame)", (long long)r2.frames);
}

// ======================================================================================== sessione
struct Run {
    std::vector<float> L, R, di;
    std::vector<int64_t> starts;
    int advanced = 0, idle = 0;
};

/// Simula il thread audio: chiama process finché non ha raccolto 'want' frame avanzati (o scade il tempo).
static Run run(rec::SessionPlayer& sp, int want, int B = 256) {
    Run out;
    std::vector<float> L(B), R(B), di(B);
    const auto t0 = std::chrono::steady_clock::now();
    while (static_cast<int>(out.L.size()) < want && std::chrono::steady_clock::now() - t0 < std::chrono::seconds(10)) {
        bool hasDi = false;
        int64_t start = 0;
        tTrackAlloc = true;
        const bool adv = sp.process(L.data(), R.data(), di.data(), hasDi, start, B);
        tTrackAlloc = false;
        // ritmo di ~4 volte il tempo reale: il thread di lettura deve stare al passo come sul telefono
        std::this_thread::sleep_for(std::chrono::microseconds(B * 1000000 / 48000 / 4));
        if (adv) {
            ++out.advanced;
            out.starts.push_back(start);
            out.L.insert(out.L.end(), L.begin(), L.end());
            out.R.insert(out.R.end(), R.begin(), R.end());
            if (hasDi) out.di.insert(out.di.end(), di.begin(), di.end());
        } else {
            ++out.idle;
            std::this_thread::sleep_for(std::chrono::microseconds(500));
        }
    }
    return out;
}

static void testSession() {
    std::printf("\n[Sessione]\n");
    const int rate = 48000;
    // base stereo da 0; take mono che inizia a 30000 suonata con 480 frame di latenza
    writeWav(path("s_base.wav"), 2, rate, 200000, 0);
    writeWav(path("s_take.wav"), 1, rate, 60000, 1000000); // contenuto riconoscibile diverso dalla base
    std::vector<rec::TrackSpec> specs(2);
    specs[0].path = path("s_base.wav");
    specs[1].path = path("s_take.wav"); specs[1].start = 30000; specs[1].latency = 480; specs[1].gain = 0.5f;
    rec::SessionPlayer sp;
    sp.setEngineRate(rate);
    std::string err = sp.setLayout(specs, rate, false);
    double st[rec::kNumSessionState];
    sp.getState(st, rec::kNumSessionState);
    CHECK(err.empty() && st[rec::kSsLength] == 200000 && st[rec::kSsTracks] == 2, "layout: lunghezza %.0f frame %s", st[rec::kSsLength], err.c_str());

    gAllocs = 0;
    sp.setPlaying(true);
    Run a = run(sp, 120000);
    bool contiguous = !a.starts.empty() && a.starts[0] == 0;
    for (size_t i = 1; i < a.starts.size(); ++i) contiguous = contiguous && a.starts[i] == a.starts[i - 1] + 256;
    CHECK(contiguous, "la testina parte da 0 e avanza senza buchi (%d blocchi, %d in attesa)", a.advanced, a.idle);
    double stu[rec::kNumSessionState];
    sp.getState(stu, rec::kNumSessionState);
    CHECK(stu[rec::kSsUnderruns] == 0, "nessun pezzo in ritardo durante la riproduzione (%.0f)", stu[rec::kSsUnderruns]);
    CHECK(gAllocs.load() == 0, "nessuna allocazione nel thread audio");
    // dopo la dissolvenza iniziale (5 ms): base + take*0.5 allineata (frame di sessione s -> frame di file s-30000+480)
    double maxErr = 0;
    for (int64_t s = 1000; s < 120000; ++s) {
        float exp = sig(s, 0);
        const int64_t f = s - 30000 + 480;
        if (f >= 0 && f < 60000) exp += 0.5f * sig(1000000 + f);
        maxErr = std::max(maxErr, (double)std::fabs(a.L[s] - exp));
    }
    CHECK(maxErr < 1e-6, "mix allineato: base + take con inizio e latenza (errore %.2g)", maxErr);

    // salto
    sp.seek(150000);
    Run b = run(sp, 20000);
    // i primi blocchi possono essere la dissolvenza in uscita prima del salto
    size_t k = 0;
    while (k < b.starts.size() && b.starts[k] != 150000) ++k;
    CHECK(k < b.starts.size() && k <= 3, "salto: la testina arriva a 150000 (dopo %zu blocchi di dissolvenza)", k);
    double e2 = 0;
    if (k < b.starts.size()) for (int i = 400; i < 4000; ++i) e2 = std::max(e2, (double)std::fabs(b.L[k * 256 + i] - sig(150000 + i, 0)));
    CHECK(e2 < 1e-6, "dopo il salto il contenuto è quello giusto (errore %.2g)", e2);

    // mute e ri-amplificazione: la take va alla DI, non al mix
    sp.seek(30000);
    sp.setReamp(1);
    Run c = run(sp, 30000);
    k = 0;
    while (k < c.starts.size() && c.starts[k] != 30000) ++k;
    double e3 = 0, e4 = 0;
    bool haveDi = c.di.size() == c.L.size();
    if (k < c.starts.size() && haveDi) {
        for (int i = 1000; i < 20000; ++i) {
            e3 = std::max(e3, (double)std::fabs(c.L[k * 256 + i] - sig(30000 + i, 0)));
            e4 = std::max(e4, (double)std::fabs(c.di[k * 256 + i] - sig(1000000 + 480 + i)));
        }
    }
    CHECK(haveDi && e3 < 1e-6 && e4 < 1e-6, "ri-amplificazione: la DI (senza volume) esce a parte, il mix ha solo la base (%.2g / %.2g)", e3, e4);
    sp.setReamp(-1);
    sp.setTrackMute(0, true);
    sp.seek(100000);
    Run d = run(sp, 12000);
    double e5 = 0;
    for (size_t i = 2000; i < d.L.size(); ++i) e5 = std::max(e5, (double)std::fabs(d.L[i]));
    CHECK(e5 < 1e-6, "base silenziata (dopo la take: silenzio, %.2g)", e5);
    sp.setTrackMute(0, false);

    // fine della sessione: si ferma da sola
    sp.seek(199000);
    run(sp, 1024);
    {
        float l[256], r[256], dd[256]; bool h; int64_t s0;
        for (int i = 0; i < 40; ++i) { sp.process(l, r, dd, h, s0, 256); std::this_thread::sleep_for(std::chrono::microseconds(300)); }
    }
    sp.getState(st, rec::kNumSessionState);
    CHECK(st[rec::kSsPlaying] == 0.0, "alla fine la riproduzione si ferma");

    // frequenza diversa dal motore: non suona
    sp.setEngineRate(44100);
    sp.setPlaying(true);
    float L[64], R[64], di[64];
    bool hasDi; int64_t bs;
    const bool adv = sp.process(L, R, di, hasDi, bs, 64);
    sp.getState(st, rec::kNumSessionState);
    CHECK(!adv && st[rec::kSsRateMismatch] == 1.0, "frequenza della sessione diversa dal motore: silenzio e avviso");
    sp.setPlaying(false);
    sp.setEngineRate(rate);

    // cambio di layout mentre il "thread audio" gira
    std::atomic<bool> go{true};
    std::thread audio([&] {
        std::vector<float> l(128), r(128), dd(128);
        while (go.load()) { bool h; int64_t s; sp.process(l.data(), r.data(), dd.data(), h, s, 128); std::this_thread::sleep_for(std::chrono::microseconds(200)); }
    });
    sp.setPlaying(true);
    bool allOk = true;
    for (int i = 0; i < 20; ++i) {
        allOk = allOk && sp.setLayout(i % 2 ? specs : std::vector<rec::TrackSpec>{specs[0]}, rate, true).empty();
        std::this_thread::sleep_for(std::chrono::milliseconds(3));
    }
    sp.clear(true);
    go = false;
    audio.join();
    CHECK(allOk, "20 cambi di layout con l'audio in funzione");
}

// ======================================================================================== latenza
static void testProbe() {
    std::printf("\n[Misura della latenza]\n");
    for (auto [delay, g] : {std::pair<int, float>{137, 0.7f}, {960, 0.7f}, {3000, 0.7f}, {501, -0.08f}}) { // anche debole e invertito
        rec::LatencyProbe p;
        p.start();
        std::vector<float> line(static_cast<size_t>(delay) + 512, 0.0f); // linea di ritardo uscita -> ingresso
        std::mt19937 rng(1);
        std::normal_distribution<float> noise(0.0f, 0.002f);
        int64_t t = 0;
        std::vector<float> out(48000 * 6), in(48000 * 6);
        constexpr int B = 96;
        float L[B], R[B], I[B];
        int guard = 0;
        while ((p.active() || t == 0) && guard++ < 100000) {
            for (int i = 0; i < B; ++i) {
                const int64_t k = t + i - delay;
                I[i] = (k >= 0 && k < static_cast<int64_t>(out.size()) ? g * out[static_cast<size_t>(k)] : 0.0f) + noise(rng);
            }
            p.process(I, L, R, B, 48000.0);
            for (int i = 0; i < B; ++i) if (t + i < static_cast<int64_t>(out.size())) out[static_cast<size_t>(t + i)] = L[i];
            t += B;
        }
        CHECK(p.status() == rec::LatencyProbe::kDone && std::llabs(p.resultFrames() - delay) <= 1,
              "ritardo %d frame (guadagno %+.2f): misurato %lld (clic ricevuti %d, dispersione %lld)", delay, g, (long long)p.resultFrames(), p.detected(), (long long)p.spread());
    }
    rec::LatencyProbe q;
    q.start();
    float L[128], R[128], I[128] = {};
    for (int k = 0; k < 4000 && (q.active()); ++k) q.process(I, L, R, 128, 48000.0);
    CHECK(q.status() == rec::LatencyProbe::kFailed, "senza collegamento: misura non riuscita (nessun numero inventato)");
}

// ======================================================================================== esportazione
static std::string job(const std::string& out, const std::string& fmt, const std::string& tracks, int64_t length, double tail = 0.0, bool clip = false) {
    char head[512];
    std::snprintf(head, sizeof(head), "{\"rate\":48000,\"out\":\"%s\",\"format\":\"%s\",\"channels\":2,\"length\":%lld,\"tail\":%g,\"clip\":%s,\"tracks\":[",
                  out.c_str(), fmt.c_str(), (long long)length, tail, clip ? "true" : "false");
    return std::string(head) + tracks + "]}";
}

static void testRender() {
    std::printf("\n[Esportazione]\n");
    rec::ChainSpec cs;
    for (int i = 0; i < engine::kNumParams; ++i) cs.params[i] = engine::kParamDefaults[i];
    for (int i = 0; i < engine::kNumBlocks; ++i) cs.order[i] = i;
    std::atomic<float> prog{0};
    std::atomic<bool> cancel{false};
    const std::string tracks = "{\"path\":\"" + path("s_base.wav") + "\",\"start\":0,\"latency\":0,\"gain\":1.0},"
                               "{\"path\":\"" + path("s_take.wav") + "\",\"start\":30000,\"latency\":480,\"gain\":0.5}";
    std::string err = rec::renderSession(job(path("mix.wav"), "float32", tracks, 200000), cs, prog, cancel);
    rec::WavReader r;
    std::string e;
    const bool ok = err.empty() && r.open(path("mix.wav"), e);
    CHECK(ok && r.frames() == 200000 && prog.load() == 1.0f, "mix float: %lld frame %s", (long long)r.frames(), err.c_str());
    std::vector<float> x(2 * 200000);
    if (ok) r.read(0, 200000, x.data());
    double maxErr = 0;
    for (int64_t s = 0; s < 200000; ++s) {
        float exp = sig(s, 0);
        const int64_t f = s - 30000 + 480;
        if (f >= 0 && f < 60000) exp += 0.5f * sig(1000000 + f);
        maxErr = std::max(maxErr, (double)std::fabs(x[2 * s] - exp));
    }
    CHECK(maxErr < 1e-6, "mix identico a quello della riproduzione (errore %.2g)", maxErr);

    // ri-amplificazione: la take passa da una catena separata e coincide con la stessa catena usata a mano
    cs.params[engine::kDelayOn] = 1.0f;
    cs.params[engine::kReverbOn] = 1.0f;
    const std::string re = "{\"path\":\"" + path("s_take.wav") + "\",\"start\":0,\"latency\":0,\"gain\":1.0,\"reamp\":true}";
    err = rec::renderSession(job(path("reamp.wav"), "float32", re, 60000, 1.0), cs, prog, cancel);
    rec::WavReader r2;
    const bool ok2 = err.empty() && r2.open(path("reamp.wav"), e);
    CHECK(ok2 && r2.frames() == 60000 + 48000, "ri-amplificata con 1 s di coda: %lld frame %s", (long long)r2.frames(), err.c_str());
    engine::ParamStore ps;
    for (int i = 0; i < engine::kNumParams; ++i) ps.set(i, cs.params[i]);
    auto chain = std::make_unique<engine::EffectChain>();
    chain->prepare(48000, ps);
    rec::WavReader src;
    src.open(path("s_take.wav"), e);
    std::vector<float> in(512), l(512), rr(512), y(2 * 512);
    double e2 = 0, tailEnergy = 0;
    for (int64_t pos = 0; pos < 60000 + 48000; pos += 512) {
        const int n = static_cast<int>(std::min<int64_t>(512, 60000 + 48000 - pos));
        src.read(pos, n, in.data());
        chain->process(in.data(), l.data(), rr.data(), n, ps);
        if (ok2) r2.read(pos, n, y.data());
        for (int i = 0; i < n; ++i) {
            e2 = std::max(e2, (double)std::fabs(y[2 * i] - l[i]) + std::fabs(y[2 * i + 1] - rr[i]));
            if (pos > 60000) tailEnergy += y[2 * i] * y[2 * i];
        }
    }
    CHECK(e2 < 1e-6 && tailEnergy > 1e-3, "uguale alla catena dal vivo con gli stessi parametri (errore %.2g), coda presente", e2);

    // 24 bit e annullamento
    err = rec::renderSession(job(path("mix24.wav"), "pcm24", tracks, 200000, 0.0, true), cs, prog, cancel);
    rec::WavReader r3;
    CHECK(err.empty() && r3.open(path("mix24.wav"), e) && r3.frames() == 200000, "WAV 24 bit");
    cancel = true;
    err = rec::renderSession(job(path("cancel.wav"), "pcm24", tracks, 200000), cs, prog, cancel);
    CHECK(err == "annullato" && !fs::exists(path("cancel.wav")), "annullamento: nessun file lasciato a metà");
}

int main() {
    gDir = fs::temp_directory_path() / ("namrec_" + std::to_string(::getpid()));
    fs::create_directories(gDir);
    testWav();
    testRecorder();
    testSession();
    testProbe();
    testRender();
    fs::remove_all(gDir);
    std::printf(gFail ? "\n%d TEST FALLITI\n" : "\nTutti i test della registrazione superati\n", gFail);
    return gFail ? 1 : 0;
}

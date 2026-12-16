// station_tests.cpp — loop station (DECISIONI §7z43): primo giro libero o sul metronomo (conteggio, aggancio alla battuta
// più vicina, latenza), istanti degli eventi, overdub, un giro, sostituisci, annulla e ripristina (anche col tasto tenuto),
// somma dei layer nel thread audio, stop, cancella, salvataggio, memoria. Gira su PC, anche con AddressSanitizer/UBSan.
#include <algorithm>
#include <atomic>
#include <chrono>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <filesystem>
#include <functional>
#include <new>
#include <string>
#include <thread>
#include <vector>

#include <unistd.h>

#include "engine/LoopStation.h"
#include "rec/WavFile.h"

// ---------------------------------------------------------------- contatore di allocazioni (thread audio)
static thread_local bool tTrackAlloc = false;
static std::atomic<long> gAllocs{0};
void* operator new(size_t n) {
    if (tTrackAlloc) gAllocs.fetch_add(1);
    if (void* p = std::malloc(n ? n : 1)) return p;
    throw std::bad_alloc();
}
void* operator new(size_t n, const std::nothrow_t&) noexcept {
    if (tTrackAlloc) gAllocs.fetch_add(1);
    return std::malloc(n ? n : 1);
}
void operator delete(void* p) noexcept { std::free(p); }
void operator delete(void* p, size_t) noexcept { std::free(p); }
void* operator new[](size_t n) { return operator new(n); }
void* operator new[](size_t n, const std::nothrow_t& t) noexcept { return operator new(n, t); }
void operator delete[](void* p) noexcept { std::free(p); }
void operator delete[](void* p, size_t) noexcept { std::free(p); }

static int gFail = 0;
#define CHECK(cond, ...) do { if (cond) { std::printf("  ok   "); } else { std::printf("  FAIL "); ++gFail; } \
    std::printf(__VA_ARGS__); std::printf("\n"); } while (0)

using engine::LoopStation;
static constexpr int kRate = 48000;
static constexpr int kN = 128;          // frame per blocco
static constexpr int kFade = 240;       // 5 ms a 48 kHz
static constexpr int kX = 480;          // 10 ms
static constexpr int kStart = 144;      // 3 ms

/// Segnali riconoscibili per frame assoluto (A = chitarra del giro di base, B e C = layer).
static float sigA(int64_t f, int ch) { return static_cast<float>(0.3 * std::sin(0.0137 * static_cast<double>(f) + 0.7 * ch)); }
static float sigB(int64_t f, int ch) { return static_cast<float>(0.2 * std::sin(0.0291 * static_cast<double>(f) + 1.1 * ch + 0.3)); }
static float sigC(int64_t f, int ch) { return static_cast<float>(0.15 * std::sin(0.0047 * static_cast<double>(f) + 0.4 * ch + 2.0)); }

static int64_t mod(int64_t x, int64_t m) { x %= m; return x < 0 ? x + m : x; }

/// Banco di prova: blocchi da kN frame, ingresso scelto per frame assoluto, uscita e clic registrati.
struct Rig {
    LoopStation st;
    int64_t frame = 0;
    std::vector<float> outL, outR;
    std::vector<int64_t> clicks;
    std::vector<bool> accents;
    std::function<float(int64_t, int)> input = sigA;

    Rig() { st.prepare(kRate); }
    static int64_t ns(int64_t f) { return 1000000000LL + f * 1000000000LL / kRate; }
    void cmd(int c, int64_t lateFrames = 0) { st.command(c, ns(frame) - lateFrames * 1000000000LL / kRate); }
    void run(int64_t frames) {
        float iL[kN], iR[kN], oL[kN], oR[kN];
        int64_t done = 0;
        while (done < frames) {
            const int m = static_cast<int>(std::min<int64_t>(kN, frames - done));
            for (int i = 0; i < m; ++i) { iL[i] = input(frame + i, 0); iR[i] = input(frame + i, 1); }
            engine::Clicks c;
            tTrackAlloc = true;
            st.process(iL, iR, oL, oR, m, ns(frame), c);
            tTrackAlloc = false;
            for (int i = 0; i < m; ++i) { outL.push_back(oL[i]); outR.push_back(oR[i]); }
            for (int i = 0; i < c.n; ++i) { clicks.push_back(frame + c.at[i]); accents.push_back(c.accent[i]); }
            frame += m;
            done += m;
        }
    }
    double state(int i) { double s[engine::kNumLoopStationState]; st.getState(s, engine::kNumLoopStationState); return s[i]; }
    int stateOf() { return static_cast<int>(state(engine::kLsState)); }
    /// I buffer dei layer arrivano dal thread di servizio.
    void waitLayers() { std::this_thread::sleep_for(std::chrono::milliseconds(250)); }
};

/// Giro di base atteso: frame [first, first+len) dell'ingresso, con la fine sfumata verso i kX frame prima di first.
static std::vector<float> expectedBase(const std::function<float(int64_t, int)>& in, int64_t first, int64_t len, int ch) {
    std::vector<float> m(static_cast<size_t>(len));
    for (int64_t x = 0; x < len; ++x) m[static_cast<size_t>(x)] = in(first + x, ch);
    const int64_t x0 = std::min<int64_t>(kX, len / 4);
    for (int64_t j = 0; j < x0; ++j) {
        const float g = static_cast<float>(j + 1) / static_cast<float>(x0);
        float& d = m[static_cast<size_t>(len - x0 + j)];
        d = d * (1.0f - g) + in(first - x0 + j, ch) * g;
    }
    return m;
}

/// Layer atteso: scritture n = 0..written-1 a partire da start, con ingresso e uscita sfumati (la coda di kFade compresa).
static std::vector<float> expectedLayer(const std::function<float(int64_t, int)>& in, int64_t firstFrame, int64_t start,
                                        int64_t core, int64_t len, int ch) {
    std::vector<float> b(static_cast<size_t>(len), 0.0f);
    const int64_t total = core + kFade;
    for (int64_t n = 0; n < total; ++n) {
        float g = n < kFade ? static_cast<float>(n) / kFade : 1.0f;
        if (n >= core) g = std::min(g, static_cast<float>(total - n - 1) / kFade);
        const float v = in(firstFrame + n, ch) * g;
        float& d = b[static_cast<size_t>(mod(start + n, len))];
        if (n < len) d = v; else d += v;
    }
    return b;
}

static double maxErr(const std::vector<float>& got, int64_t from, const std::function<float(int64_t)>& want, int64_t count) {
    double e = 0.0;
    for (int64_t i = 0; i < count; ++i) e = std::max(e, std::fabs(static_cast<double>(got[static_cast<size_t>(from + i)]) - want(from + i)));
    return e;
}

// ---------------------------------------------------------------- primo giro libero
static void testFreeLoop() {
    std::printf("\n[primo giro libero]\n");
    Rig r;
    r.st.setSettings(LoopStation::kModeOverdub, false, 120, 4, true, true, 0);
    r.st.setOpen(true);
    r.run(4096);
    const int64_t f1 = r.frame;
    r.cmd(LoopStation::kCmdRecPlay);
    r.run(48000 + 64);
    CHECK(r.stateOf() == LoopStation::kRec, "REC: registra");
    const int64_t f2 = r.frame;
    r.cmd(LoopStation::kCmdRecPlay);
    r.run(3 * 48064);
    const int64_t L = static_cast<int64_t>(r.state(engine::kLsLength));
    CHECK(L == f2 - f1, "lunghezza = tempo fra le due pressioni (%lld, attesi %lld)", (long long)L, (long long)(f2 - f1));
    CHECK(r.stateOf() == LoopStation::kPlay, "suona");
    const auto mL = expectedBase(sigA, f1, L, 0), mR = expectedBase(sigA, f1, L, 1);
    double e = maxErr(r.outL, f2 + kStart, [&](int64_t f) { return mL[static_cast<size_t>(mod(f - f2, L))]; }, 3 * L - kStart);
    e = std::max(e, maxErr(r.outR, f2 + kStart, [&](int64_t f) { return mR[static_cast<size_t>(mod(f - f2, L))]; }, 3 * L - kStart));
    CHECK(e < 1e-6, "il loop è ciò che si è suonato, con la fine sfumata verso l'inizio (errore %.2g)", e);
    double before = 0.0;
    for (int64_t f = 0; f < f2; ++f) before = std::max(before, static_cast<double>(std::fabs(r.outL[static_cast<size_t>(f)])));
    CHECK(before == 0.0, "nessun suono prima della chiusura");
    // giunzione: nessun salto più grande di quelli del segnale
    double jump = 0.0;
    for (int k = 1; k <= 2; ++k) {
        const int64_t w = f2 + k * L;
        for (int64_t f = w - 4; f < w + 4; ++f)
            jump = std::max(jump, std::fabs(static_cast<double>(r.outL[static_cast<size_t>(f)]) - r.outL[static_cast<size_t>(f - 1)]));
    }
    CHECK(jump < 0.3 * 0.0137 * 1.5, "giunzione senza click (salto %.4f)", jump);
    CHECK(r.clicks.empty(), "senza metronomo nessun clic");
    CHECK(gAllocs.load() == 0, "nessuna allocazione nel thread audio (%ld)", gAllocs.load());
}

// ---------------------------------------------------------------- istanti degli eventi
static void testEventTimes() {
    std::printf("\n[istanti degli eventi: il ritardo del thread principale non cambia il giro]\n");
    Rig r;
    r.st.setSettings(LoopStation::kModeOverdub, false, 120, 4, true, true, 0);
    r.st.setOpen(true);
    r.run(8192);
    const int64_t f1 = r.frame;
    r.cmd(LoopStation::kCmdRecPlay, 2000); // premuto 2000 frame fa
    r.run(60032);
    const int64_t f2 = r.frame;
    r.cmd(LoopStation::kCmdRecPlay, 3000);
    r.run(2 * 60000);
    const int64_t L = static_cast<int64_t>(r.state(engine::kLsLength));
    const int64_t want = (f2 - 3000) - (f1 - 2000);
    CHECK(L == want, "lunghezza fra gli istanti delle pressioni (%lld, attesi %lld)", (long long)L, (long long)want);
    const auto mL = expectedBase(sigA, f1 - 2000, L, 0);
    // dalla chiusura il loop suona dal punto in cui sarebbe stato: 3000 frame dopo l'inizio
    const double e = maxErr(r.outL, f2 + kStart, [&](int64_t f) { return mL[static_cast<size_t>(mod(f - f2 + 3000, L))]; }, 2 * L - kStart - 100);
    CHECK(e < 1e-6, "il giro comincia all'istante della prima pressione e suona dal punto giusto (errore %.2g)", e);
    // doppia pressione per sbaglio: il giro non si chiude
    Rig q;
    q.st.setSettings(LoopStation::kModeOverdub, false, 120, 4, true, true, 0);
    q.st.setOpen(true);
    q.run(1024);
    q.cmd(LoopStation::kCmdRecPlay);
    q.run(2048);
    q.cmd(LoopStation::kCmdRecPlay);
    q.run(256);
    CHECK(q.stateOf() == LoopStation::kRec && q.state(engine::kLsLength) == 0, "giro più corto di 0,2 s: si continua a registrare");
}

// ---------------------------------------------------------------- metronomo
static void testMetronomeSnapBack() {
    std::printf("\n[metronomo: conteggio, battuta appena passata]\n");
    Rig r;
    r.st.setSettings(LoopStation::kModeOverdub, true, 120, 4, true, true, 0); // 24000 frame a battito, 96000 a battuta
    r.st.setOpen(true);
    r.run(1024);
    const int64_t f1 = r.frame;
    r.cmd(LoopStation::kCmdRecPlay);
    r.run(128);
    CHECK(r.stateOf() == LoopStation::kCountIn && r.state(engine::kLsCountIn) == 4, "conteggio: 4 battiti");
    r.run(96000 + 2 * 96000 + 9984 - 128);
    const int64_t fc = r.frame;
    CHECK(r.stateOf() == LoopStation::kRec, "dopo il conteggio registra");
    r.cmd(LoopStation::kCmdRecPlay); // 9984 frame dopo la terza battuta: si torna a quella
    r.run(2 * 192000 + 1000);
    const int64_t L = static_cast<int64_t>(r.state(engine::kLsLength));
    CHECK(L == 192000 && r.state(engine::kLsBars) == 2, "due battute (%lld frame)", (long long)L);
    const auto mL = expectedBase(sigA, f1 + 96000, L, 0);
    const double e = maxErr(r.outL, fc + kStart, [&](int64_t f) { return mL[static_cast<size_t>(mod(f - fc + 9984, L))]; }, 2 * L - kStart);
    CHECK(e < 1e-6, "il loop suona già dal punto della pressione (errore %.2g)", e);
    // clic: ogni 24000 frame dall'inizio del conteggio, senza buchi né doppioni al passaggio al loop
    bool ok = !r.clicks.empty();
    for (size_t i = 0; i < r.clicks.size(); ++i) {
        if (r.clicks[i] != f1 + static_cast<int64_t>(i) * 24000) ok = false;
        if (r.accents[i] != (i % 4 == 0)) ok = false;
    }
    CHECK(ok && r.clicks.size() >= 20, "clic su ogni battito, accento sul battere (%zu clic)", r.clicks.size());
    CHECK(r.state(engine::kLsClicking) == 1, "il clic della loop station suona (quello dell'app tace)");
    r.st.setSettings(LoopStation::kModeOverdub, true, 120, 4, true, false, 0);
    const size_t n0 = r.clicks.size();
    r.run(96000);
    CHECK(r.clicks.size() == n0, "«clic anche sul loop» spento: niente clic mentre suona");
}

static void testMetronomeSnapForward() {
    std::printf("\n[metronomo: senza conteggio, a fine battuta, con la latenza]\n");
    Rig r;
    const int64_t lat = 256;
    r.st.setSettings(LoopStation::kModeOverdub, true, 120, 4, false, true, lat);
    r.st.setOpen(true);
    r.run(2048);
    const int64_t f1 = r.frame;
    r.cmd(LoopStation::kCmdRecPlay);
    r.run(96000 + 60032); // oltre metà della seconda battuta: si finisce a fine battuta
    r.cmd(LoopStation::kCmdRecPlay);
    r.run(128);
    CHECK(r.stateOf() == LoopStation::kRec && r.state(engine::kLsClosing) > 0, "aspetta la fine della battuta");
    r.run(192000 + 2 * 192000);
    const int64_t L = static_cast<int64_t>(r.state(engine::kLsLength));
    CHECK(L == 192000, "due battute (%lld)", (long long)L);
    const int64_t fp = f1 + L; // la riproduzione parte esattamente sul battere
    double silent = 0.0;
    for (int64_t f = f1; f < fp; ++f) silent = std::max(silent, static_cast<double>(std::fabs(r.outL[static_cast<size_t>(f)])));
    CHECK(silent == 0.0, "nessun suono prima del battere");
    // giro allineato al clic: la chitarra arriva lat frame dopo
    const auto mL = expectedBase(sigA, f1 + lat, L, 0);
    const double e = maxErr(r.outL, fp + kStart, [&](int64_t f) { return mL[static_cast<size_t>(mod(f - fp, L))]; }, 2 * L - kStart);
    CHECK(e < 1e-6, "suona dal battere, giro spostato della latenza (errore %.2g)", e);
}

// ---------------------------------------------------------------- layer
/// Loop libero di L frame da f1 (pronto a suonare); ritorna l'inizio della riproduzione.
static int64_t makeLoop(Rig& r, int64_t len, int64_t lat, int mode) {
    r.st.setSettings(mode, false, 120, 4, true, true, lat);
    r.st.setOpen(true);
    r.run(2048);
    r.cmd(LoopStation::kCmdRecPlay);
    r.run(len);
    r.cmd(LoopStation::kCmdRecPlay);
    r.run(kN);
    r.waitLayers();
    return r.frame - kN;
}

static void testOverdubUndo() {
    std::printf("\n[overdub su più giri, annulla e ripristina]\n");
    Rig r;
    const int64_t lat = 200;
    const int64_t f2 = makeLoop(r, 48000, lat, LoopStation::kModeOverdub);
    const int64_t L = static_cast<int64_t>(r.state(engine::kLsLength));
    const int64_t f1 = f2 - L;
    r.run(10000);
    r.input = sigB;
    const int64_t fo = r.frame;
    const int64_t start = mod(fo - f2 - lat, L); // scritto indietro della latenza
    r.cmd(LoopStation::kCmdRecPlay);
    r.run(128);
    CHECK(r.state(engine::kLsRecording) == 1, "overdub in corso");
    r.run(L + L / 2 - 128);
    const int64_t fe = r.frame;
    r.cmd(LoopStation::kCmdRecPlay);
    r.run(2048);
    r.input = [](int64_t, int) { return 0.0f; };
    r.run(3 * L);
    CHECK(r.state(engine::kLsRecording) == 0 && r.state(engine::kLsLayers) == 1 && r.state(engine::kLsUndo) == 1, "un layer, annullabile");
    const auto mL = expectedBase(sigA, f1, L, 0);
    const auto bL = expectedLayer(sigB, fo, start, fe - fo, L, 0);
    const int64_t from = fe + 4096;
    double e = maxErr(r.outL, from, [&](int64_t f) { const size_t p = static_cast<size_t>(mod(f - f2, L)); return mL[p] + bL[p]; }, 2 * L);
    CHECK(e < 2e-6, "giro di base + overdub (un giro e mezzo, sfumato ai bordi) (errore %.2g)", e);
    // durante l'overdub: dal secondo giro si sente ciò che si è registrato nel primo
    const int64_t mid = fo + L + 5000;
    double e2 = 0.0;
    for (int64_t f = mid; f < mid + 4000; ++f) {
        const size_t p = static_cast<size_t>(mod(f - f2, L));
        const int64_t k = mod(static_cast<int64_t>(p) - start, L);
        const float first = sigB(fo + k, 0) * (k < kFade ? static_cast<float>(k) / kFade : 1.0f);
        e2 = std::max(e2, std::fabs(static_cast<double>(r.outL[static_cast<size_t>(f)]) - (mL[p] + first)));
    }
    CHECK(e2 < 2e-6, "nel secondo giro si sente il primo (errore %.2g)", e2);

    r.cmd(LoopStation::kCmdUndo);
    r.run(L + 1000);
    CHECK(r.state(engine::kLsUndo) == 2 && r.state(engine::kLsLayers) == 0, "annullato: si può ripristinare");
    const int64_t u = r.frame - L;
    e = maxErr(r.outL, u, [&](int64_t f) { return mL[static_cast<size_t>(mod(f - f2, L))]; }, L - 1000);
    CHECK(e < 1e-6, "annulla: solo il giro di base (errore %.2g)", e);
    r.cmd(LoopStation::kCmdUndo);
    r.run(L + 1000);
    const int64_t v = r.frame - L;
    e = maxErr(r.outL, v, [&](int64_t f) { const size_t p = static_cast<size_t>(mod(f - f2, L)); return mL[p] + bL[p]; }, L - 1000);
    CHECK(e < 2e-6 && r.state(engine::kLsUndo) == 1, "ripristina: di nuovo con l'overdub (errore %.2g)", e);
    // dissolvenza di annulla: nessun salto
    r.cmd(LoopStation::kCmdUndo);
    const int64_t fu = r.frame;
    r.run(2048);
    double jump = 0.0;
    for (int64_t f = fu; f < fu + 1024; ++f)
        jump = std::max(jump, std::fabs(static_cast<double>(r.outL[static_cast<size_t>(f)]) - r.outL[static_cast<size_t>(f - 1)]));
    CHECK(jump < 0.02, "annulla sfuma in 10 ms (salto %.4f)", jump);
    CHECK(gAllocs.load() == 0, "nessuna allocazione nel thread audio (%ld)", gAllocs.load());
}

static void testMergeAndHold() {
    std::printf("\n[secondo layer: il primo si somma nel thread audio; REC/PLAY tenuto]\n");
    Rig r;
    const int64_t f2 = makeLoop(r, 40000, 0, LoopStation::kModeOverdub);
    const int64_t L = static_cast<int64_t>(r.state(engine::kLsLength));
    const int64_t f1 = f2 - L;
    // layer 1: mezzo giro di B
    r.input = sigB;
    const int64_t fo1 = r.frame;
    r.cmd(LoopStation::kCmdRecPlay);
    r.run(L / 2);
    const int64_t fe1 = r.frame;
    r.cmd(LoopStation::kCmdRecPlay);
    r.run(512); // la dissolvenza d'uscita scrive ancora 5 ms di chitarra
    r.input = [](int64_t, int) { return 0.0f; };
    r.run(L);
    // layer 2: un quarto di giro di C
    r.input = sigC;
    const int64_t fo2 = r.frame;
    r.cmd(LoopStation::kCmdRecPlay);
    r.run(L / 4);
    const int64_t fe2 = r.frame;
    r.cmd(LoopStation::kCmdRecPlay);
    r.run(512);
    r.input = [](int64_t, int) { return 0.0f; };
    const int64_t fm = r.frame;
    r.run(2 * L);
    const auto mL = expectedBase(sigA, f1, L, 0);
    const auto b1 = expectedLayer(sigB, fo1, mod(fo1 - f2, L), fe1 - fo1, L, 0);
    const auto b2 = expectedLayer(sigC, fo2, mod(fo2 - f2, L), fe2 - fo2, L, 0);
    const double e = maxErr(r.outL, fm + 512, [&](int64_t f) { const size_t p = static_cast<size_t>(mod(f - f2, L)); return mL[p] + b1[p] + b2[p]; }, 2 * L - 512);
    CHECK(e < 3e-6, "base + layer 1 (sommato al loop mentre suona) + layer 2 (errore %.2g)", e);
    CHECK(r.state(engine::kLsLayers) == 2 && r.state(engine::kLsUndo) == 1, "due layer");

    // REC/PLAY tenuto: la pressione apre un overdub, la tenuta lo scarta e annulla l'ultimo layer (il 2)
    r.input = sigB;
    r.cmd(LoopStation::kCmdRecPlay);
    r.run(24000);
    r.cmd(LoopStation::kCmdUndoHold);
    r.input = [](int64_t, int) { return 0.0f; };
    r.run(L + 2048);
    CHECK(r.state(engine::kLsRecording) == 0 && r.state(engine::kLsUndo) == 2 && r.state(engine::kLsLayers) == 1,
          "tenuto: niente overdub, layer 2 annullato");
    const int64_t from = r.frame - L;
    const double e2 = maxErr(r.outL, from, [&](int64_t f) { const size_t p = static_cast<size_t>(mod(f - f2, L)); return mL[p] + b1[p]; }, L);
    CHECK(e2 < 3e-6, "si sente base + layer 1 (errore %.2g)", e2);
    // ancora tenuto: non fa niente (l'overdub aperto dalla pressione si scarta, il layer 2 resta cancellato)
    r.cmd(LoopStation::kCmdRecPlay);
    r.run(12000);
    r.cmd(LoopStation::kCmdUndoHold);
    r.run(L + 2048);
    const int64_t from2 = r.frame - L;
    const double e3 = maxErr(r.outL, from2, [&](int64_t f) { const size_t p = static_cast<size_t>(mod(f - f2, L)); return mL[p] + b1[p]; }, L);
    CHECK(e3 < 3e-6 && r.state(engine::kLsUndo) == 2 && r.state(engine::kLsLayers) == 1 && r.state(engine::kLsRecording) == 0,
          "tenuto di nuovo: niente, il layer 2 resta cancellato (errore %.2g)", e3);
    // il pulsante della pagina lo ripristina
    r.cmd(LoopStation::kCmdUndo);
    r.run(L + 2048);
    const int64_t from3 = r.frame - L;
    const double e4 = maxErr(r.outL, from3, [&](int64_t f) { const size_t p = static_cast<size_t>(mod(f - f2, L)); return mL[p] + b1[p] + b2[p]; }, L);
    CHECK(e4 < 3e-6 && r.state(engine::kLsUndo) == 1, "Ripristina dalla pagina: layer 2 di nuovo (errore %.2g)", e4);

    // salvataggio: il loop come si sente
    const std::string path = (std::filesystem::temp_directory_path() / ("station_" + std::to_string(getpid()) + ".wav")).string();
    const std::string err = r.st.save(path, false);
    CHECK(err.empty(), "salvato (%s)", err.c_str());
    rec::WavReader rd;
    std::string rerr;
    bool ok = rd.open(path, rerr) && rd.frames() == L && rd.channels() == 2;
    std::vector<float> data(static_cast<size_t>(2 * L));
    if (ok) rd.read(0, L, data.data());
    double es = 0.0;
    if (ok) for (int64_t p = 0; p < L; ++p) es = std::max(es, std::fabs(static_cast<double>(data[static_cast<size_t>(2 * p)]) - (mL[static_cast<size_t>(p)] + b1[static_cast<size_t>(p)] + b2[static_cast<size_t>(p)])));
    CHECK(ok && es < 3e-6, "il WAV è il loop con i suoi layer (%lld frame, errore %.2g)", (long long)rd.frames(), es);
    std::filesystem::remove(path);
}

static void testOnePassReplace() {
    std::printf("\n[un giro e sostituisci]\n");
    Rig r;
    const int64_t f2 = makeLoop(r, 30000, 0, LoopStation::kModeOnePass);
    const int64_t L = static_cast<int64_t>(r.state(engine::kLsLength));
    const int64_t f1 = f2 - L;
    r.input = sigB;
    const int64_t fo = r.frame;
    r.cmd(LoopStation::kCmdRecPlay);
    r.run(L + 2 * kN);
    CHECK(r.state(engine::kLsRecording) == 0 && r.state(engine::kLsLayers) == 1, "Un giro: si chiude da solo dopo un giro");
    r.input = [](int64_t, int) { return 0.0f; };
    r.run(2 * L);
    const auto mL = expectedBase(sigA, f1, L, 0);
    const auto bL = expectedLayer(sigB, fo, mod(fo - f2, L), L, L, 0);
    double e = maxErr(r.outL, r.frame - L, [&](int64_t f) { const size_t p = static_cast<size_t>(mod(f - f2, L)); return mL[p] + bL[p]; }, L);
    CHECK(e < 2e-6, "base + un giro esatto, giunzione sfumata (errore %.2g)", e);

    // Sostituisci: il loop tace mentre si suona, poi c'è solo il giro nuovo
    r.st.setSettings(LoopStation::kModeReplace, false, 120, 4, true, true, 0);
    r.input = sigC;
    const int64_t fr = r.frame;
    r.cmd(LoopStation::kCmdRecPlay);
    r.run(128);
    CHECK(r.state(engine::kLsRecording) == 3, "sostituisci in corso");
    r.run(L + 2 * kN);
    double quiet = 0.0;
    for (int64_t f = fr + kX + kN; f < fr + L; ++f) quiet = std::max(quiet, static_cast<double>(std::fabs(r.outL[static_cast<size_t>(f)])));
    CHECK(quiet == 0.0, "il loop tace mentre si sostituisce");
    CHECK(r.state(engine::kLsRecording) == 0 && r.state(engine::kLsLayers) == 2, "si chiude da solo dopo un giro");
    r.input = [](int64_t, int) { return 0.0f; };
    r.run(2 * L);
    const auto cL = expectedLayer(sigC, fr, mod(fr - f2, L), L, L, 0);
    e = maxErr(r.outL, r.frame - L, [&](int64_t f) { return cL[static_cast<size_t>(mod(f - f2, L))]; }, L);
    CHECK(e < 2e-6, "si sente solo il giro nuovo (errore %.2g)", e);
    r.cmd(LoopStation::kCmdUndo);
    r.run(L + 2048);
    e = maxErr(r.outL, r.frame - L, [&](int64_t f) { const size_t p = static_cast<size_t>(mod(f - f2, L)); return mL[p] + bL[p]; }, L);
    CHECK(e < 3e-6, "annulla sostituisci: torna il loop di prima (errore %.2g)", e);
}

static void testStopClearMemory() {
    std::printf("\n[stop, ripartenza, cancella, memoria, frequenza]\n");
    Rig r;
    const int64_t f2 = makeLoop(r, 24000, 0, LoopStation::kModeOverdub);
    const int64_t L = static_cast<int64_t>(r.state(engine::kLsLength));
    const int64_t f1 = f2 - L;
    r.run(5000);
    const int64_t fs = r.frame;
    r.cmd(LoopStation::kCmdStop);
    r.run(4096);
    double tail = 0.0;
    for (int64_t f = fs + kX + 1; f < r.frame; ++f) tail = std::max(tail, static_cast<double>(std::fabs(r.outL[static_cast<size_t>(f)])));
    CHECK(r.stateOf() == LoopStation::kStopped && tail == 0.0, "stop: silenzio dopo 10 ms");
    const int64_t fp = r.frame;
    r.cmd(LoopStation::kCmdRecPlay);
    r.run(L);
    const auto mL = expectedBase(sigA, f1, L, 0);
    const double e = maxErr(r.outL, fp + kStart, [&](int64_t f) { return mL[static_cast<size_t>(f - fp)]; }, L - kStart);
    CHECK(e < 1e-6, "REC/PLAY dal fermo: riparte dall'inizio (errore %.2g)", e);
    CHECK(r.state(engine::kLsMemoryMb) > 1.0, "memoria in uso: %.1f MB", r.state(engine::kLsMemoryMb));
    r.cmd(LoopStation::kCmdClear);
    r.run(2048);
    CHECK(r.stateOf() == LoopStation::kEmpty && r.state(engine::kLsLength) == 0, "cancella: vuoto");
    r.st.setOpen(false);
    r.run(256);
    r.st.release(false);
    CHECK(r.state(engine::kLsMemoryMb) == 0.0, "pagina chiusa e loop vuoto: memoria liberata");
    // un loop registrato a un'altra frequenza si cancella
    Rig q;
    makeLoop(q, 24000, 0, LoopStation::kModeOverdub);
    q.st.prepare(44100);
    CHECK(q.stateOf() == LoopStation::kEmpty && (static_cast<int>(q.state(engine::kLsFlags)) & LoopStation::kFlagRateCleared),
          "frequenza cambiata: loop cancellato e segnalato");
    // uscita «lascia suonare»: chiude la registrazione e continua
    Rig w;
    w.st.setSettings(LoopStation::kModeOverdub, false, 120, 4, true, true, 0);
    w.st.setOpen(true);
    w.run(1024);
    w.cmd(LoopStation::kCmdRecPlay);
    w.run(30000);
    w.cmd(LoopStation::kCmdFinish);
    w.run(1024);
    CHECK(w.stateOf() == LoopStation::kPlay && w.state(engine::kLsLength) == 30000, "Finish: il giro si chiude e suona");
}

// ---------------------------------------------------------------- looper a 1 switch: doppio tocco = stop (§7z47)
static void testStopDiscard() {
    std::printf("\n[1 switch: doppio tocco = stop, l'overdub aperto dal primo tocco si scarta]\n");
    Rig r;
    const int64_t f2 = makeLoop(r, 24000, 0, LoopStation::kModeOverdub);
    const int64_t L = static_cast<int64_t>(r.state(engine::kLsLength));
    const int64_t f1 = f2 - L;
    r.run(5000);
    r.input = sigB;
    r.cmd(LoopStation::kCmdRecPlay); // primo tocco: apre un overdub
    r.run(14400);                    // 0,3 s
    CHECK(r.state(engine::kLsRecording) == 1, "il primo tocco apre l'overdub");
    r.cmd(LoopStation::kCmdStopDiscard); // secondo tocco
    r.run(4096);
    CHECK(r.stateOf() == LoopStation::kStopped && r.state(engine::kLsRecording) == 0 && r.state(engine::kLsLayers) == 0 &&
          r.state(engine::kLsUndo) == 0, "fermo, overdub scartato (niente layer, niente da annullare)");
    r.input = [](int64_t, int) { return 0.0f; };
    const int64_t fp = r.frame;
    r.cmd(LoopStation::kCmdRecPlay);
    r.run(L);
    const auto mL = expectedBase(sigA, f1, L, 0);
    const double e = maxErr(r.outL, fp + kStart, [&](int64_t f) { return mL[static_cast<size_t>(f - fp)]; }, L - kStart);
    CHECK(e < 1e-6, "ripartito: solo il giro di base (errore %.2g)", e);

    // un overdub chiuso dal primo tocco resta: lo stop lo trova nella coda
    r.input = sigC;
    r.cmd(LoopStation::kCmdRecPlay);
    r.run(L / 2);
    r.cmd(LoopStation::kCmdRecPlay); // primo tocco: chiude l'overdub
    r.run(kN);
    r.cmd(LoopStation::kCmdStopDiscard); // secondo tocco subito dopo
    r.run(4096);
    CHECK(r.stateOf() == LoopStation::kStopped && r.state(engine::kLsLayers) == 1 && r.state(engine::kLsUndo) == 1,
          "overdub chiuso dal primo tocco: resta (un layer)");

    // sul primo giro fa come stop: chiude il giro e ferma
    Rig q;
    q.st.setSettings(LoopStation::kModeOverdub, false, 120, 4, true, true, 0);
    q.st.setOpen(true);
    q.run(1024);
    q.cmd(LoopStation::kCmdRecPlay);
    q.run(30000);
    q.cmd(LoopStation::kCmdStopDiscard);
    q.run(4096);
    CHECK(q.stateOf() == LoopStation::kStopped && q.state(engine::kLsLength) == 30000, "primo giro: chiuso e fermo");
    CHECK(gAllocs.load() == 0, "nessuna allocazione nel thread audio (%ld)", gAllocs.load());
}

int main() {
    std::printf("station_tests: loop station (DECISIONI §7z43, §7z47)\n");
    testFreeLoop();
    testEventTimes();
    testMetronomeSnapBack();
    testMetronomeSnapForward();
    testOverdubUndo();
    testMergeAndHold();
    testOnePassReplace();
    testStopClearMemory();
    testStopDiscard();
    std::printf("\n%s (%d errori)\n", gFail ? "FALLITO" : "TUTTO OK", gFail);
    return gFail ? 1 : 0;
}

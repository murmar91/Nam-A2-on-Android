// loop_tests.cpp — loop della sessione e giri registrati (DECISIONI §7z38): la testina gira su A-B senza pause, la take
// che cresce suona dal giro dopo, il registratore prende un giro esatto (sessione o Player) e la sessione prende il posto
// del Player senza buchi. Gira su PC, anche con AddressSanitizer/UBSan.
#include <algorithm>
#include <atomic>
#include <chrono>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <filesystem>
#include <limits>
#include <new>
#include <string>
#include <thread>
#include <vector>

#include <unistd.h>

#include "engine/Metronome.h"
#include "player/BackingPlayer.h"
#include "rec/Recorder.h"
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

static constexpr int kRate = 48000;

/// Segnale riconoscibile per posizione (in double: scrittore e verifica calcolano lo stesso numero).
static float sig(int64_t f, int ch = 0) {
    return static_cast<float>(0.4 * std::sin(0.0137 * static_cast<double>(f) + 1.3 * ch) + 0.0001 * static_cast<double>(f % 97));
}

static void writeWav(const std::string& p, int ch, int64_t frames, int64_t offset) {
    rec::WavWriter w;
    std::string err;
    w.open(p, ch, kRate, rec::SampleFormat::Float32, err);
    std::vector<float> buf(static_cast<size_t>(frames) * ch);
    for (int64_t i = 0; i < frames; ++i) for (int c = 0; c < ch; ++c) buf[static_cast<size_t>(i * ch + c)] = sig(i + offset, c);
    w.write(buf.data(), frames);
    w.close();
}

static void pace(int frames) { std::this_thread::sleep_for(std::chrono::microseconds(frames * 1000000 / kRate / 4)); }

/// Posizioni della testina con il loop: dopo B si torna ad A.
struct LoopWalk {
    int64_t a, b, x;
    int64_t q;
    int64_t next() { const int64_t v = q; if (++q == b) q = a; return v; }
    /// Peso verso ciò che precede A (0 fuori dalla dissolvenza).
    double w(int64_t pos) const { return (x > 0 && pos >= b - x && pos < b) ? (static_cast<double>(pos - (b - x)) + 0.5) / static_cast<double>(x) : 0.0; }
};

// ======================================================================================== loop della sessione
static void testSessionLoop() {
    std::printf("\n[Loop della sessione]\n");
    writeWav(path("l_base.wav"), 2, 240000, 0);
    std::vector<rec::TrackSpec> specs(1);
    specs[0].path = path("l_base.wav");
    rec::SessionPlayer sp;
    sp.setEngineRate(kRate);
    CHECK(sp.setLayout(specs, kRate, false).empty(), "layout con la base");
    const int64_t A = 60000, B = 100000, X = 480; // 10 ms a 48 kHz
    sp.setLoop(A, B, true);
    sp.seek(90000);
    sp.setPlaying(true);

    const int Bk = 256;
    std::vector<float> L(Bk), R(Bk), di(Bk), outL;
    std::vector<int> marks;   // indice assoluto (nell'uscita) dei frame su A
    std::vector<int64_t> starts;
    int idle = 0;
    gAllocs = 0;
    int64_t clockFirst = -1, clockLast = 0;
    const auto t0 = std::chrono::steady_clock::now();
    while (outL.size() < 140000 && std::chrono::steady_clock::now() - t0 < std::chrono::seconds(10)) {
        bool hasDi = false;
        rec::SessionPlayer::BlockInfo info;
        tTrackAlloc = true;
        const bool adv = sp.process(L.data(), R.data(), di.data(), hasDi, info, Bk);
        tTrackAlloc = false;
        pace(Bk);
        if (!adv) { ++idle; std::this_thread::sleep_for(std::chrono::microseconds(500)); continue; }
        if (clockFirst < 0) clockFirst = info.clock;
        clockLast = info.clock + Bk;
        if (info.markAt >= 0) marks.push_back(static_cast<int>(outL.size()) + info.markAt);
        starts.push_back(info.start);
        outL.insert(outL.end(), L.begin(), L.end());
    }
    double st[rec::kNumSessionState];
    sp.getState(st, rec::kNumSessionState);
    // atteso: 90000 → B, poi A → B tre volte, con la dissolvenza verso ciò che precede A negli ultimi X frame
    LoopWalk lw{A, B, X, 90000};
    double maxErr = 0;
    std::vector<int> expMarks;
    for (size_t i = 0; i < outL.size(); ++i) {
        const int64_t q = lw.next();
        if (q == A) expMarks.push_back(static_cast<int>(i));
        const double w = lw.w(q);
        const double e = (1 - w) * sig(q, 0) + w * sig(q - (B - A), 0);
        if (i >= 300) maxErr = std::max(maxErr, std::fabs(outL[i] - e));
    }
    CHECK(idle <= 1, "nessuna pausa al ritorno da B ad A (%d blocchi fermi, solo la partenza)", idle);
    CHECK(maxErr < 1e-6, "contenuto: dritto fino a B, poi da A, dissolvenza di 10 ms prima di B (errore %.2g)", maxErr);
    CHECK(marks == expMarks && marks.size() >= 3, "segno su A a ogni giro, al frame esatto (%zu segni)", marks.size());
    CHECK(st[rec::kSsLoops] == static_cast<double>(expMarks.size()), "giri contati: %.0f", st[rec::kSsLoops]);
    CHECK(clockLast - clockFirst == static_cast<int64_t>(outL.size()), "l'orologio conta i frame suonati senza tornare indietro");
    CHECK(st[rec::kSsUnderruns] == 0, "nessun pezzo in ritardo: l'inizio del loop era già caricato (%.0f)", st[rec::kSsUnderruns]);
    CHECK(gAllocs.load() == 0, "nessuna allocazione nel thread audio (%ld)", gAllocs.load());
    // salto massimo fra due campioni: come nel segnale (nessun click a B)
    double step = 0, sigStep = 0;
    for (size_t i = 300; i + 1 < outL.size(); ++i) step = std::max(step, (double)std::fabs(outL[i + 1] - outL[i]));
    for (int64_t f = 0; f < 200000; ++f) sigStep = std::max(sigStep, (double)std::fabs(sig(f + 1) - sig(f)));
    CHECK(step < sigStep * 1.6 + 0.02, "nessun click al punto di giunzione (salto %.4f, segnale %.4f)", step, sigStep);

    // loop con A all'inizio: niente da cui sfumare, taglio netto
    sp.setPlaying(false);
    for (int i = 0; i < 4; ++i) { bool h; int64_t s0; sp.process(L.data(), R.data(), di.data(), h, s0, Bk); }
    sp.setLoop(0, 20000, true);
    sp.seek(15000);
    sp.setPlaying(true);
    std::vector<float> o2;
    for (int guard = 0; o2.size() < 30000 && guard < 4000; ++guard) {
        bool h; int64_t s0;
        if (sp.process(L.data(), R.data(), di.data(), h, s0, Bk)) o2.insert(o2.end(), L.begin(), L.end());
        else std::this_thread::sleep_for(std::chrono::microseconds(300));
        pace(Bk);
    }
    LoopWalk l2{0, 20000, 0, 15000};
    double e2 = 0;
    for (size_t i = 0; i < o2.size(); ++i) { const int64_t q = l2.next(); if (i >= 300) e2 = std::max(e2, (double)std::fabs(o2[i] - sig(q))); }
    CHECK(e2 < 1e-6, "A all'inizio della sessione: giro senza dissolvenza (errore %.2g)", e2);
    sp.setPlaying(false);
}

// ======================================================================================== tracce a sessione in corso
static void testLiveLayout() {
    std::printf("\n[Tracce cambiate a sessione in corso]\n");
    writeWav(path("v_base.wav"), 2, 240000, 0);
    writeWav(path("v_take.wav"), 1, 240000, 1000000);
    std::vector<rec::TrackSpec> base(1);
    base[0].path = path("v_base.wav");
    rec::SessionPlayer sp;
    sp.setEngineRate(kRate);
    sp.setLayout(base, kRate, true);
    sp.setLoop(40000, 140000, true);
    sp.seek(40000);
    sp.setPlaying(true);
    const int Bk = 256;
    std::vector<float> L(Bk), R(Bk), di(Bk);
    auto runBlocks = [&](int blocks, int& idle, std::vector<float>* out = nullptr, std::vector<int64_t>* pos = nullptr) {
        for (int i = 0; i < blocks; ++i) {
            bool h = false;
            rec::SessionPlayer::BlockInfo info;
            if (!sp.process(L.data(), R.data(), di.data(), h, info, Bk)) ++idle;
            else {
                if (out) out->insert(out->end(), L.begin(), L.end());
                if (pos) pos->push_back(info.start);
            }
            pace(Bk);
        }
    };
    int idle = 0;
    runBlocks(60, idle); // partenza
    idle = 0;
    // stesso layout: le tracce restano quelle (nessun pezzo da ricaricare)
    for (int k = 0; k < 5; ++k) { sp.setLayout(base, kRate, true); runBlocks(8, idle); }
    CHECK(idle == 0, "stesso layout 5 volte a sessione in corso: nessuna pausa (%d)", idle);
    // una take in più: la base continua, la take arriva appena caricata
    std::vector<rec::TrackSpec> two = base;
    two.push_back(rec::TrackSpec{});
    two[1].path = path("v_take.wav");
    two[1].start = 0;
    two[1].latency = 0;
    sp.setLayout(two, kRate, true);
    std::vector<float> out;
    std::vector<int64_t> pos;
    runBlocks(200, idle, &out, &pos);
    CHECK(idle == 0, "take aggiunta a sessione in corso: la testina non si ferma (%d)", idle);
    // dopo ~0,3 s la take suona con la base
    double e = 0;
    for (size_t b = 60; b < pos.size(); ++b)
        for (int i = 0; i < Bk; ++i) {
            const int64_t q = pos[b] + i;
            if (q >= 140000 - 480) continue; // dissolvenza del loop
            e = std::max(e, (double)std::fabs(out[b * Bk + i] - (sig(q) + sig(1000000 + q))));
        }
    CHECK(e < 1e-6, "la take nuova suona allineata con la base (errore %.2g)", e);
    double st[rec::kNumSessionState];
    sp.getState(st, rec::kNumSessionState);
    CHECK(st[rec::kSsUnderruns] == 0, "nessun pezzo in ritardo contato (%.0f)", st[rec::kSsUnderruns]);
    sp.setPlaying(false);
}

// ======================================================================================== take che cresce
static void testGrowingTake() {
    std::printf("\n[Take registrata sul giro: suona dal giro dopo]\n");
    writeWav(path("g_base.wav"), 2, 240000, 0);
    const int64_t A = 50000, B = 98000, len = B - A, X = 480, pre = 1024, lat = 480;
    const int64_t expect = pre + len + lat;
    rec::WavWriter w;
    std::string err;
    w.open(path("g_take.wav"), 1, kRate, rec::SampleFormat::Float32, err);
    w.flush();
    int64_t written = 0;
    auto writeTo = [&](int64_t upto) {
        upto = std::min(upto, expect);
        std::vector<float> buf;
        while (written < upto) buf.push_back(sig(1000000 + written++));
        if (!buf.empty()) { w.write(buf.data(), static_cast<int64_t>(buf.size())); w.flush(); }
    };
    writeTo(pre); // i frame prima di A
    rec::SessionPlayer sp;
    sp.setEngineRate(kRate);
    double st[rec::kNumSessionState];
    sp.getState(st, rec::kNumSessionState);
    const int64_t clock0 = static_cast<int64_t>(st[rec::kSsClock]);
    std::vector<rec::TrackSpec> specs(2);
    specs[0].path = path("g_base.wav");
    specs[1].path = path("g_take.wav");
    specs[1].start = A - pre;
    specs[1].latency = lat;
    specs[1].growing = true;
    specs[1].expectFrames = expect;
    specs[1].activeFrom = clock0 + len; // dal giro dopo
    CHECK(sp.setLayout(specs, kRate, true).empty(), "layout con la take ancora vuota");
    sp.setLoop(A, B, true);
    sp.seek(A);
    sp.setPlaying(true);
    const int Bk = 256;
    std::vector<float> L(Bk), R(Bk), di(Bk), out;
    int idle = 0;
    int64_t played = 0;
    while (out.size() < static_cast<size_t>(3 * len)) {
        bool h = false;
        rec::SessionPlayer::BlockInfo info;
        const bool adv = sp.process(L.data(), R.data(), di.data(), h, info, Bk);
        if (adv) { out.insert(out.end(), L.begin(), L.end()); played += Bk; }
        else { ++idle; if (idle > 2000) break; }
        // il "registratore": la chitarra del giro arriva in ritardo di lat, scritta mentre si suona
        writeTo(pre + played);
        pace(Bk);
    }
    w.close();
    LoopWalk lw{A, B, X, A};
    double e1 = 0, e2 = 0;
    for (size_t i = 0; i < out.size(); ++i) {
        const int64_t q = lw.next();
        const double wq = lw.w(q);
        double e = (1 - wq) * sig(q) + wq * sig(q - len);
        const bool pass2 = static_cast<int64_t>(i) >= len;
        if (pass2) {
            auto take = [&](int64_t p) { const int64_t k = p - (A - pre) + lat; return (k >= 0 && k < expect) ? (double)sig(1000000 + k) : 0.0; };
            e += (1 - wq) * take(q) + wq * take(q - len);
        }
        const double d = std::fabs(out[i] - e);
        if (i >= 300) (pass2 ? e2 : e1) = std::max(pass2 ? e2 : e1, d);
    }
    CHECK(idle <= 1, "la take che cresce non ferma la testina (%d blocchi fermi)", idle);
    CHECK(e1 < 1e-6, "primo giro: solo la base (la take si sta registrando) (errore %.2g)", e1);
    CHECK(e2 < 1e-6, "dal secondo giro la take suona, allineata e con la sua dissolvenza (errore %.2g)", e2);
    sp.setPlaying(false);
}

// ======================================================================================== registratore: un giro
static std::vector<float> readAll(const std::string& p, int& ch) {
    rec::WavReader r;
    std::string err;
    std::vector<float> v;
    if (!r.open(p, err)) { ch = 0; return v; }
    ch = r.channels();
    v.resize(static_cast<size_t>(r.frames()) * ch);
    r.read(0, r.frames(), v.data());
    return v;
}

static void testRecorderPass() {
    std::printf("\n[Registratore: un giro del loop della sessione]\n");
    rec::Recorder rc;
    const int64_t A = 8000, len = 20000, tail = 300;
    std::string err = rc.startLoop(path("p_di.wav"), path("p_wet.wav"), "", kRate, rec::LoopSource::Session, len, tail);
    CHECK(err.empty(), "giro armato %s", err.c_str());
    const int Bk = 256;
    std::vector<float> di(Bk), wl(Bk), wr(Bk);
    int64_t g = 0, pos = 5000, clock = 777;
    int markBlock = -1;
    gAllocs = 0;
    for (int b = 0; b < 400; ++b) {
        const bool stall = b == 30; // un blocco in cui la sessione aspetta il disco: non si registra
        for (int i = 0; i < Bk; ++i) { di[i] = sig(g + i); wl[i] = sig(g + i, 1); wr[i] = sig(g + i, 2); }
        rec::Recorder::PushInfo pi;
        pi.sessionPos = pos;
        pi.clock = clock;
        pi.sessionAdvancing = !stall;
        pi.mark = (!stall && A >= pos && A < pos + Bk) ? static_cast<int>(A - pos) : -1;
        if (pi.mark >= 0) markBlock = b;
        tTrackAlloc = true;
        rc.push(di.data(), wl.data(), wr.data(), nullptr, nullptr, Bk, pi);
        tTrackAlloc = false;
        if (!stall) { g += Bk; pos += Bk; clock += Bk; }
        double s[rec::kNumRecorderState];
        rc.getState(s, rec::kNumRecorderState);
        if (s[rec::kRsPassDone] > 0.5) break;
        if (b % 20 == 0) std::this_thread::sleep_for(std::chrono::milliseconds(2));
    }
    const rec::Recorder::Result r = rc.stop(true);
    const int64_t markG = A - 5000; // frame del segnale in cui la sessione era su A
    CHECK(r.passDone && r.frames == 1024 + len + tail && r.preFrames == 1024,
          "giro completo: %lld frame = 1024 prima di A + giro + coda della chitarra", (long long)r.frames);
    CHECK(r.startFrame == A - 1024 && r.startClock == 777 + markG, "inizio %lld (A - 1024), orologio su A %lld",
          (long long)r.startFrame, (long long)r.startClock);
    CHECK(markBlock >= 0 && gAllocs.load() == 0, "nessuna allocazione nel thread audio (%ld)", gAllocs.load());
    int ch = 0;
    const std::vector<float> d = readAll(path("p_di.wav"), ch);
    double e = 0;
    for (size_t k = 0; k < d.size(); ++k) e = std::max(e, (double)std::fabs(d[k] - sig(markG - 1024 + static_cast<int64_t>(k))));
    CHECK(ch == 1 && static_cast<int64_t>(d.size()) == r.frames && e < 1e-7, "DI: dal frame A - 1024, senza il blocco di attesa (errore %.2g)", e);
    const std::vector<float> wv = readAll(path("p_wet.wav"), ch);
    double e2 = 0;
    for (size_t k = 0; k * 2 + 1 < wv.size(); ++k) {
        const int64_t f = markG - 1024 + static_cast<int64_t>(k);
        e2 = std::max(e2, (double)std::max(std::fabs(wv[2 * k] - sig(f, 1)), std::fabs(wv[2 * k + 1] - sig(f, 2))));
    }
    CHECK(ch == 2 && e2 < 1e-7, "chitarra stereo allineata alla DI (errore %.2g)", e2);

    // il segno arriva presto: meno di 1024 frame prima di A
    rec::Recorder r2;
    r2.startLoop(path("q_di.wav"), "", "", kRate, rec::LoopSource::Session, 9000, 0);
    for (int b = 0; b < 60; ++b) {
        for (int i = 0; i < Bk; ++i) di[i] = sig(i + b * Bk);
        rec::Recorder::PushInfo pi;
        pi.sessionPos = 1000 + b * Bk;
        pi.sessionAdvancing = true;
        pi.mark = b == 1 ? 100 : -1;
        r2.push(di.data(), nullptr, nullptr, nullptr, nullptr, Bk, pi);
    }
    const rec::Recorder::Result q = r2.stop(true);
    CHECK(q.preFrames == Bk + 100 && q.frames == Bk + 100 + 9000 && q.startFrame == 1000, "segno vicino all'inizio: %lld frame prima di A",
          (long long)q.preFrames);
}

static void testRecorderPlayerPass() {
    std::printf("\n[Registratore: un giro del loop del Player]\n");
    rec::Recorder rc;
    const int64_t tail = 480;
    std::string err = rc.startLoop(path("y_di.wav"), path("y_wet.wav"), path("y_base.wav"), kRate, rec::LoopSource::Player, 0, tail);
    CHECK(err.empty(), "giro armato %s", err.c_str());
    const int Bk = 256;
    std::vector<float> di(Bk), wl(Bk), wr(Bk), bl(Bk), br(Bk);
    const int64_t startG = 3 * Bk + 50, len = 30000, endG = startG + len;
    int endAt = -1, endBlock = -1;
    for (int b = 0; b < 200; ++b) {
        const int64_t g0 = static_cast<int64_t>(b) * Bk;
        for (int i = 0; i < Bk; ++i) { di[i] = sig(g0 + i); wl[i] = wr[i] = sig(g0 + i, 1); bl[i] = br[i] = sig(g0 + i, 2); }
        rec::Recorder::PushInfo pi;
        pi.sessionAdvancing = true; // dopo il passaggio suona la sessione
        pi.mark = (startG >= g0 && startG < g0 + Bk) ? static_cast<int>(startG - g0) : (endG >= g0 && endG < g0 + Bk) ? static_cast<int>(endG - g0) : -1;
        const int e = rc.push(di.data(), wl.data(), wr.data(), bl.data(), br.data(), Bk, pi);
        if (e >= 0) { endAt = e; endBlock = b; }
    }
    double s[rec::kNumRecorderState];
    rc.getState(s, rec::kNumRecorderState);
    const rec::Recorder::Result r = rc.stop(true);
    CHECK(endBlock >= 0 && static_cast<int64_t>(endBlock) * Bk + endAt == endG && s[rec::kRsHandoff] > 0.5,
          "fine del giro al ritorno ad A: frame %d del blocco %d", endAt, endBlock);
    CHECK(r.passFrames == len && r.preFrames == startG && r.baseFrames == startG + len, "giro di %lld frame, base %lld (con i frame prima di A)",
          (long long)r.passFrames, (long long)r.baseFrames);
    CHECK(r.passDone && r.frames == startG + len + tail, "DI e chitarra continuano per la coda: %lld frame", (long long)r.frames);
    int ch = 0;
    const std::vector<float> bv = readAll(path("y_base.wav"), ch);
    double e = 0;
    for (size_t k = 0; k * 2 < bv.size(); ++k) e = std::max(e, (double)std::fabs(bv[2 * k] - sig(static_cast<int64_t>(k), 2)));
    CHECK(static_cast<int64_t>(bv.size()) == 2 * (startG + len) && e < 1e-7, "base: dall'inizio fino al ritorno ad A, esatta (errore %.2g)", e);
}

// ======================================================================================== dal Player alla sessione
template <typename F>
static std::unique_ptr<player::TrackBuffer> makeTrack(double rate, double seconds, F f) {
    auto t = std::make_unique<player::TrackBuffer>(rate);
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

static double song(double t) { return 0.3 * std::sin(2 * M_PI * 220 * t) + 0.2 * std::sin(2 * M_PI * 331.7 * t + 0.4); }
static float guitar(int64_t g) { return static_cast<float>(0.1 * std::sin(2 * M_PI * 550.0 * static_cast<double>(g) / kRate)); }

static void testHandoff() {
    std::printf("\n[Dal loop del Player alla sessione, senza buchi]\n");
    const int Bk = 256;
    // riferimento: lo stesso Player che continua a girare
    player::BackingPlayer ref, p;
    for (auto* x : {&ref, &p}) {
        x->prepare(kRate, 4096);
        x->install(makeTrack(kRate, 6, song), false);
        x->setLoop(1.0, 3.0, true);
        x->seekSeconds(0.5); // pre-roll di mezzo secondo
        x->setPlaying(true);
    }
    rec::Recorder rc;
    const int64_t lat = 480;
    std::string err = rc.startLoop(path("h_di.wav"), path("h_wet.wav"), path("h_base.wav"), kRate, rec::LoopSource::Player, 0, lat);
    rec::SessionPlayer sp;
    sp.setEngineRate(kRate);
    std::vector<rec::TrackSpec> specs(2);
    specs[0].path = path("h_base.wav");
    specs[0].growing = true;
    specs[1].path = path("h_wet.wav");
    specs[1].latency = lat;
    specs[1].growing = true;
    err += sp.setLayout(specs, kRate, true);
    sp.seek(0);
    CHECK(err.empty(), "giro armato sul Player, sessione pronta con i file che crescono %s", err.c_str());

    std::vector<float> L(Bk), R(Bk), sL(Bk), sR(Bk), sDi(Bk), bL(Bk), bR(Bk), di(Bk), wL(Bk), wR(Bk), rL(Bk), rR(Bk);
    std::vector<float> out, refOut;
    std::vector<int64_t> sessPos; // posizione della sessione per frame (-1 = suona il Player)
    int handoffs = 0;
    int64_t g = 0, loopEnd = std::numeric_limits<int64_t>::max(), loopLen = 0;
    const int64_t total = static_cast<int64_t>(6.6 * kRate);
    while (g < total) {
        bool hasDi = false;
        rec::SessionPlayer::BlockInfo si;
        const bool adv = sp.process(sL.data(), sR.data(), sDi.data(), hasDi, si, Bk);
        std::fill(L.begin(), L.end(), 0.0f); std::fill(R.begin(), R.end(), 0.0f);
        p.process(L.data(), R.data(), Bk, bL.data(), bR.data());
        std::fill(rL.begin(), rL.end(), 0.0f); std::fill(rR.begin(), rR.end(), 0.0f);
        ref.process(rL.data(), rR.data(), Bk);
        for (int i = 0; i < Bk; ++i) { di[i] = guitar(g + i); wL[i] = wR[i] = guitar(g + i); }
        if (rc.armed()) {
            rec::Recorder::PushInfo pi;
            pi.sessionPos = si.start;
            pi.clock = si.clock;
            pi.sessionAdvancing = adv;
            pi.mark = p.markAt();
            const int end = rc.push(di.data(), wL.data(), wR.data(), bL.data(), bR.data(), Bk, pi);
            if (end >= 0) {
                sp.startLoopFrom(rc.preFrames() + (Bk - end), rc.preFrames(), rc.preFrames() + rc.passFrames());
                p.setPlaying(false);
                ++handoffs;
                // come l'app dopo il passaggio: le lunghezze finali dei file
                specs[0].expectFrames = rc.preFrames() + rc.passFrames();
                specs[1].expectFrames = rc.preFrames() + rc.passFrames() + lat;
                sp.setLayout(specs, kRate, true);
                loopEnd = rc.preFrames() + rc.passFrames();
                loopLen = rc.passFrames();
            }
            double s[rec::kNumRecorderState];
            rc.getState(s, rec::kNumRecorderState);
            if (s[rec::kRsPassDone] > 0.5) rc.stop(true);
        }
        for (int i = 0; i < Bk; ++i) {
            out.push_back(L[i] + (adv ? sL[i] : 0.0f));
            refOut.push_back(rL[i]);
            int64_t q = si.start + i;
            if (q >= loopEnd) q -= loopLen;
            sessPos.push_back(adv ? q : -1);
        }
        g += Bk;
        pace(Bk);
    }
    const rec::Recorder::Result r = rc.stop(true);
    (void)r;
    double st[rec::kNumSessionState];
    sp.getState(st, rec::kNumSessionState);
    CHECK(handoffs == 1, "un solo passaggio dal Player alla sessione (%d)", handoffs);
    // il giro è lungo esattamente 2 s (Player a velocità 1: il segno è esatto)
    rec::WavReader br;
    std::string e2;
    br.open(path("h_base.wav"), e2);
    const int64_t pre = 1024, len = 2 * kRate;
    CHECK(br.frames() == pre + len, "base del giro: %lld frame (1024 prima di A + 2 s)", (long long)br.frames());
    // dopo il passaggio, la sessione (base del giro) suona come il Player che avrebbe continuato, più la take della chitarra
    // (che si sente in anticipo della latenza: è stata suonata su ciò che si sentiva)
    size_t first = 0;
    while (first < sessPos.size() && sessPos[first] < 0) ++first;
    const int64_t markG = static_cast<int64_t>(0.5 * kRate); // A si sente dopo mezzo secondo di pre-roll
    double maxErr = 0, maxStep = 0;
    int compared = 0;
    for (size_t i = first + 400; i < out.size(); ++i) {
        const int64_t q = sessPos[i];
        if (q < 0) continue;
        // fuori dalle dissolvenze dei due loop (quella del Player è già nella base; la sessione ne aggiunge una sua)
        const int64_t inPass = q - pre;
        if (inPass >= len - 600 || inPass < 0) continue;
        const double take = guitar(markG - pre + q + lat);
        const double d = std::fabs(out[i] - (refOut[i] + take));
        if (d > 1e-3 && std::getenv("DBG")) { static int c = 0; if (c++ < 5) std::printf("    i=%zu (first %zu) q=%lld out=%.4f ref=%.4f take=%.4f\n", i, first, (long long)q, out[i], refOut[i], take); }
        maxErr = std::max(maxErr, d);
        ++compared;
    }
    for (size_t i = first > 2000 ? first - 2000 : 0; i + 1 < out.size(); ++i) maxStep = std::max(maxStep, (double)std::fabs(out[i + 1] - out[i]));
    CHECK(compared > 150000 && maxErr < 2e-4, "dopo il passaggio: base del giro come il Player + take allineata (errore %.2g su %d frame)", maxErr,
          compared);
    CHECK(maxStep < 0.08, "nessun click al passaggio né ai giri della sessione (salto massimo %.4f)", maxStep);
    CHECK(st[rec::kSsLoops] >= 1, "la sessione gira in loop (%.0f giri)", st[rec::kSsLoops]);
}

// ======================================================================================== overdub continuo
/// Strato del giro i: tratto [bound - pre, bound + len + lat) del file continuo, messo sul loop, suona dal giro dopo.
static rec::TrackSpec layerSpec(const std::string& file, int64_t A, int64_t len, int64_t lat, int64_t bound, int64_t clock, bool now = false) {
    rec::TrackSpec t;
    t.path = file;
    t.start = A - bound;
    t.latency = lat;
    t.growing = true;
    t.fileFrom = std::max<int64_t>(0, bound - rec::Recorder::kPreFrames);
    t.fileTo = bound + len + lat;
    t.activeFrom = now ? std::numeric_limits<int64_t>::min() : clock + len;
    return t;
}

static void testContinuousOverdub() {
    std::printf("\n[Overdub continuo sul loop della sessione]\n");
    writeWav(path("c_base.wav"), 2, 240000, 0);
    const int64_t A = 40000, B = 88000, len = B - A, lat = 480, X = 480;
    rec::SessionPlayer sp;
    sp.setEngineRate(kRate);
    std::vector<rec::TrackSpec> specs(1);
    specs[0].path = path("c_base.wav");
    sp.setLayout(specs, kRate, true);
    sp.setLoop(A, B, true);
    sp.seek(A - 3000); // pre-roll
    sp.setPlaying(true);
    rec::Recorder rc;
    std::string err = rc.startLoop(path("c_di.wav"), path("c_wet.wav"), "", kRate, rec::LoopSource::Session, len, lat, true);
    CHECK(err.empty(), "overdub continuo armato %s", err.c_str());
    const int Bk = 256;
    std::vector<float> L(Bk), R(Bk), di(Bk), sdi(Bk), wl(Bk), wr(Bk), out;
    std::vector<int64_t> qs;
    int64_t g = 0;   // frame dell'ingresso (chitarra)
    int64_t g0 = -1; // ingresso del primo frame del file
    int idle = 0, known = 0;
    int64_t bounds[64], clocks[64];
    float peaks[128];
    while (out.size() < static_cast<size_t>(4 * len + 3000)) {
        bool h = false;
        rec::SessionPlayer::BlockInfo si;
        const bool adv = sp.process(L.data(), R.data(), sdi.data(), h, si, Bk);
        if (!adv) { ++idle; if (idle > 3000) break; pace(Bk); continue; }
        // si suona nei giri 0 e 2, il giro 1 è vuoto (la chitarra resta in silenzio)
        for (int i = 0; i < Bk; ++i) {
            di[i] = wl[i] = wr[i] = sig(2000000 + g + i);
        }
        rec::Recorder::PushInfo pi;
        pi.sessionPos = si.start;
        pi.clock = si.clock;
        pi.sessionAdvancing = adv;
        pi.mark = si.markAt;
        if (g0 < 0 && si.markAt >= 0) g0 = g + si.markAt - 1024;
        rc.push(di.data(), wl.data(), wr.data(), nullptr, nullptr, Bk, pi);
        g += Bk;
        for (int i = 0; i < Bk; ++i) { out.push_back(L[i]); qs.push_back(si.start + i >= B ? si.start + i - len : si.start + i); }
        // come l'app: a ogni giro nuovo, uno strato in più nel layout
        const int n = rc.passes(bounds, clocks, peaks, 64);
        if (n > known) {
            for (int i = known; i < n; ++i) specs.push_back(layerSpec(path("c_wet.wav"), A, len, lat, bounds[i], clocks[i]));
            known = n;
            CHECK(sp.setLayout(specs, kRate, true).empty(), "giro %d: strato aggiunto (inizio nel file %lld)", n, (long long)bounds[n - 1]);
        }
        pace(Bk);
    }
    const rec::Recorder::Result r = rc.stop(true);
    CHECK(idle <= 1, "nessuna pausa mentre gli strati si aggiungono (%d blocchi fermi)", idle);
    CHECK(known >= 4 && bounds[0] == 1024 && bounds[1] == 1024 + len && bounds[2] == 1024 + 2 * len,
          "giri consecutivi nello stesso file: %lld, %lld, %lld", (long long)bounds[0], (long long)bounds[1], (long long)bounds[2]);
    CHECK(clocks[1] - clocks[0] == len && clocks[2] - clocks[1] == len, "orologio su A a ogni giro (distanza = giro)");
    CHECK(r.frames >= 1024 + 3 * len, "registrazione continua: %lld frame", (long long)r.frames);
    // atteso: base + gli strati dei giri già finiti (lo strato i suona dal giro i+1), ognuno con la sua dissolvenza
    auto content = [&](int64_t f) { return (double)sig(2000000 + g0 + f); };
    double maxErr = 0;
    int checkedPass3 = 0;
    LoopWalk lw{A, B, X, 0};
    for (size_t k = 0; k < out.size(); ++k) {
        const int64_t q = qs[k];
        // giro in corso: quanti A sono passati prima di questo frame
        const double w = lw.w(q);
        double e = (1 - w) * sig(q) + w * sig(q - len);
        // indice del giro dal numero di frame suonati da A la prima volta
        const int64_t fromA = static_cast<int64_t>(k) - 3000;
        const int cur = fromA < 0 ? -1 : static_cast<int>(fromA / len);
        for (int i = 0; i < known && i < cur; ++i) {
            auto layer = [&](int64_t p) {
                const int64_t f = p - (A - bounds[i]) + lat;
                return (f >= std::max<int64_t>(0, bounds[i] - 1024) && f < bounds[i] + len + lat) ? content(f) : 0.0;
            };
            e += (1 - w) * layer(q) + w * layer(q - len);
        }
        if (k >= 300 && std::fabs(out[k] - e) > 1e-3 && std::getenv("DBG")) { static int c = 0; if (c++ < 5) std::printf("    k=%zu q=%lld cur=%d out=%.4f exp=%.4f\n", k, (long long)q, cur, out[k], e); }
        if (k >= 300) maxErr = std::max(maxErr, std::fabs(out[k] - e));
        if (cur == 3) ++checkedPass3;
    }
    CHECK(maxErr < 1e-5 && checkedPass3 > 0, "ogni giro suona tutti gli strati dei giri prima, allineati (errore %.2g)", maxErr);
    CHECK(peaks[0] > 0.3f && peaks[1] > 0.3f, "picchi del giro pubblicati (DI %.2f, chitarra %.2f)", peaks[0], peaks[1]);
    sp.setPlaying(false);
}

static void testContinuousFromPlayer() {
    std::printf("\n[Overdub continuo partendo dal loop del Player]\n");
    const int Bk = 256;
    player::BackingPlayer p;
    p.prepare(kRate, 4096);
    p.install(makeTrack(kRate, 6, song), false);
    p.setLoop(1.0, 2.0, true);
    p.seekSeconds(0.6);
    p.setPlaying(true);
    rec::Recorder rc;
    const int64_t lat = 480;
    std::string err = rc.startLoop(path("k_di.wav"), path("k_wet.wav"), path("k_base.wav"), kRate, rec::LoopSource::Player, 0, lat, true);
    rec::SessionPlayer sp;
    sp.setEngineRate(kRate);
    std::vector<rec::TrackSpec> specs(1);
    specs[0].path = path("k_base.wav");
    specs[0].growing = true;
    err += sp.setLayout(specs, kRate, true);
    sp.seek(0);
    CHECK(err.empty(), "armato %s", err.c_str());
    std::vector<float> L(Bk), R(Bk), sL(Bk), sR(Bk), sDi(Bk), bL(Bk), bR(Bk), di(Bk), wL(Bk), wR(Bk);
    std::vector<int64_t> sessMarkClocks;
    int handoffs = 0, known = 0, idleAfter = 0;
    bool handed = false;
    int64_t bounds[64], clocks[64];
    float peaks[128];
    int64_t len = 0;
    for (int64_t g = 0; g < static_cast<int64_t>(6.0 * kRate); g += Bk) {
        bool hasDi = false;
        rec::SessionPlayer::BlockInfo si;
        const bool adv = sp.process(sL.data(), sR.data(), sDi.data(), hasDi, si, Bk);
        if (handed && !adv) ++idleAfter;
        if (adv && si.markAt >= 0) sessMarkClocks.push_back(si.clock + si.markAt);
        std::fill(L.begin(), L.end(), 0.0f); std::fill(R.begin(), R.end(), 0.0f);
        p.process(L.data(), R.data(), Bk, bL.data(), bR.data());
        for (int i = 0; i < Bk; ++i) di[i] = wL[i] = wR[i] = guitar(g + i);
        rec::Recorder::PushInfo pi;
        pi.sessionPos = si.start;
        pi.clock = si.clock;
        pi.sessionAdvancing = adv;
        pi.mark = rc.handedOff() ? si.markAt : p.markAt();
        const bool was = rc.handedOff();
        const int end = rc.push(di.data(), wL.data(), wR.data(), bL.data(), bR.data(), Bk, pi);
        if (end >= 0 && !was) {
            len = rc.passFrames();
            sp.startLoopFrom(rc.preFrames() + (Bk - end), rc.preFrames(), rc.preFrames() + len);
            p.setPlaying(false);
            ++handoffs;
            handed = true;
        }
        const int n = rc.passes(bounds, clocks, peaks, 64);
        if (n > known) {
            for (int i = known; i < n; ++i) {
                // il primo giro (quello del Player) suona subito con la sessione; gli altri dal giro dopo
                if (i == 0) specs.push_back(layerSpec(path("k_wet.wav"), 1024, 48000, lat, bounds[0], 0, true));
                else specs.push_back(layerSpec(path("k_wet.wav"), 1024, len, lat, bounds[i], clocks[i]));
            }
            known = n;
            sp.setLayout(specs, kRate, true);
        }
        pace(Bk);
    }
    rc.stop(true);
    CHECK(handoffs == 1 && len == kRate, "passaggio alla sessione dopo il primo giro (%lld frame)", (long long)len);
    CHECK(known >= 4 && bounds[1] == 1024 + len && bounds[2] == 1024 + 2 * len, "i giri continuano con la sessione: %d giri", known);
    // l'orologio "virtuale" del secondo giro: il ritorno ad A della sessione arriva esattamente un giro dopo
    bool clocksOk = sessMarkClocks.size() >= 2;
    for (int i = 1; i < known - 1 && i - 1 < static_cast<int>(sessMarkClocks.size()); ++i) clocksOk = clocksOk && sessMarkClocks[i - 1] == clocks[i] + len;
    CHECK(clocksOk, "orologio su A di ogni giro: il giro dopo comincia esattamente una lunghezza dopo");
    CHECK(idleAfter <= 1, "dopo il passaggio la sessione non si ferma mai (%d)", idleAfter);
}

// ======================================================================================== segni del Player
static void testPlayerMarks() {
    std::printf("\n[Player: si sente A]\n");
    const int Bk = 192;
    struct Case { double rate; float speed; const char* name; };
    for (const Case c : {Case{48000, 1.0f, "48 kHz, velocità 1"}, Case{44100, 1.0f, "44,1 kHz, velocità 1"}, Case{48000, 0.8f, "48 kHz, velocità 0,8"}}) {
        player::BackingPlayer p;
        p.prepare(kRate, 4096);
        p.install(makeTrack(c.rate, 8, song), false);
        p.setSpeed(c.speed);
        p.setLoop(1.0, 2.5, true);
        p.seekSeconds(0.75);
        p.setPlaying(true);
        std::vector<int64_t> marks;
        float L[Bk], R[Bk];
        for (int64_t g = 0; g < static_cast<int64_t>(8 * kRate); g += Bk) {
            std::fill(L, L + Bk, 0.0f); std::fill(R, R + Bk, 0.0f);
            p.process(L, R, Bk);
            if (p.markAt() >= 0) marks.push_back(g + p.markAt());
        }
        const double period = 1.5 * kRate / c.speed;
        double worst = 0;
        for (size_t i = 1; i < marks.size(); ++i) worst = std::max(worst, std::fabs(static_cast<double>(marks[i] - marks[i - 1]) - period));
        CHECK(marks.size() >= 3 && worst <= 1.5, "%s: un segno a ogni giro, distanza = giro (scarto %.2f frame, %zu segni)", c.name, worst, marks.size());
        // il primo: dopo 0,25 s di pre-roll (più il silenzio iniziale dello stretcher)
        if (c.speed == 1.0f && !marks.empty()) CHECK(std::llabs(marks[0] - static_cast<int64_t>(0.25 * kRate)) <= 1, "%s: primo segno dopo il pre-roll (%lld)", c.name, (long long)marks[0]);
    }
}

// ======================================================================================== metronomo (§7z39)
/// Inizi dei clic in un segnale (primo campione dopo almeno 2000 di silenzio), e il loro picco.
static void onsets(const std::vector<float>& x, std::vector<int64_t>& at, std::vector<float>& peak) {
    int64_t quiet = 1 << 30;
    for (size_t i = 0; i < x.size(); ++i) {
        if (std::fabs(x[i]) > 1e-7f) {
            if (quiet >= 2000) {
                at.push_back(static_cast<int64_t>(i) - 1); // il primo campione del clic vale 0 (attacco)
                float p = 0;
                for (size_t k = i; k < std::min(x.size(), i + 600); ++k) p = std::max(p, std::fabs(x[k]));
                peak.push_back(p);
            }
            quiet = 0;
        } else ++quiet;
    }
}

static void testMetronome() {
    std::printf("\n[Metronomo]\n");
    const int Bk = 256;
    {   // libero: 120 BPM in 4/4, un clic ogni mezzo secondo, accento ogni quattro
        engine::Metronome m;
        m.prepare(kRate);
        m.set(true, 120.0, 4, true, 1.0f, engine::Metronome::kClick, true);
        std::vector<float> out, L(Bk), R(Bk);
        gAllocs = 0;
        for (int b = 0; b < 1000; ++b) {
            std::fill(L.begin(), L.end(), 0.0f); std::fill(R.begin(), R.end(), 0.0f);
            tTrackAlloc = true;
            m.process(L.data(), R.data(), Bk, nullptr);
            tTrackAlloc = false;
            out.insert(out.end(), L.begin(), L.end());
        }
        std::vector<int64_t> at;
        std::vector<float> pk;
        onsets(out, at, pk);
        bool even = at.size() >= 9;
        for (size_t i = 0; i < at.size(); ++i) even = even && at[i] == static_cast<int64_t>(i) * 24000;
        CHECK(even, "libero a 120 BPM: un clic ogni 24000 frame, il primo subito (%zu clic)", at.size());
        bool acc = pk.size() >= 8;
        for (size_t i = 0; i < pk.size(); ++i) acc = acc && ((i % 4 == 0) ? pk[i] > 0.55f : (pk[i] > 0.3f && pk[i] < 0.45f));
        CHECK(acc, "accento sul primo battito della battuta (%.2f contro %.2f)", pk.empty() ? 0.f : pk[0], pk.size() > 1 ? pk[1] : 0.f);
        CHECK(gAllocs.load() == 0, "nessuna allocazione nel thread audio (%ld)", gAllocs.load());
        m.set(false, 120.0, 4, true, 1.0f, 0, true);
        std::fill(L.begin(), L.end(), 0.0f);
        for (int b = 0; b < 200; ++b) m.process(L.data(), R.data(), Bk, nullptr);
        float tail = 0;
        for (float x : L) tail = std::max(tail, std::fabs(x));
        CHECK(tail == 0.0f, "spento: silenzio");
    }
    // battiti del brano: ogni mezzo secondo da 0,25 s
    std::vector<double> beats;
    for (int k = 0; k < 40; ++k) beats.push_back(0.25 + 0.5 * k);
    struct Case { double rate; float speed; bool loop; const char* name; };
    for (const Case c : {Case{48000, 1.0f, false, "brano a velocità 1"}, Case{44100, 1.0f, false, "brano a 44,1 kHz"},
                         Case{48000, 0.8f, false, "brano a velocità 0,8 (stretch)"}, Case{48000, 1.0f, true, "brano in loop da 1 a 2 s"}}) {
        player::BackingPlayer p;
        p.prepare(kRate, 4096);
        p.install(makeTrack(c.rate, 12, song), false);
        p.setSpeed(c.speed);
        if (c.loop) p.setLoop(1.0, 2.0, true);
        p.beats().set(beats, 0, 4, false);
        p.setPlaying(true);
        std::vector<int64_t> at;
        int accents = 0;
        float L[Bk], R[Bk];
        for (int64_t g = 0; g < static_cast<int64_t>(6 * kRate); g += Bk) {
            std::fill(L, L + Bk, 0.0f); std::fill(R, R + Bk, 0.0f);
            p.process(L, R, Bk);
            if (p.following()) for (int i = 0; i < p.clicks().n; ++i) { at.push_back(g + p.clicks().at[i]); accents += p.clicks().accent[i]; }
        }
        const double spacing = 0.5 * kRate / c.speed;
        double worst = 0;
        for (size_t i = 1; i < at.size(); ++i) worst = std::max(worst, std::fabs(static_cast<double>(at[i] - at[i - 1]) - spacing));
        const bool first = c.speed != 1.0f || std::llabs(at.empty() ? -1 : at[0] - static_cast<int64_t>(0.25 * kRate)) <= 1;
        CHECK(at.size() >= 8 && worst <= 2.0 && first, "%s: un clic su ogni battito che si sente (scarto %.1f frame, %zu clic)", c.name, worst,
              at.size());
        if (!c.loop) CHECK(accents * 4 >= static_cast<int>(at.size()) - 4 && accents * 4 <= static_cast<int>(at.size()) + 4, "%s: accento ogni 4 (%d su %zu)", c.name, accents, at.size());
    }
    {   // battiti della sessione, anche al salto da B ad A
        writeWav(path("m_base.wav"), 2, 300000, 0);
        rec::SessionPlayer sp;
        sp.setEngineRate(kRate);
        std::vector<rec::TrackSpec> specs(1);
        specs[0].path = path("m_base.wav");
        sp.setLayout(specs, kRate, false);
        sp.beats().set(beats, 0, 4, false);
        sp.setLoop(48000, 144000, true); // da 1 a 3 s
        sp.seek(0);
        sp.setPlaying(true);
        std::vector<float> L(Bk), R(Bk), di(Bk);
        std::vector<int64_t> at;
        int64_t g = 0;
        for (int guard = 0; g < 7 * kRate && guard < 20000; ++guard) {
            bool h = false;
            rec::SessionPlayer::BlockInfo info;
            if (sp.process(L.data(), R.data(), di.data(), h, info, Bk)) {
                if (info.following) for (int i = 0; i < info.clicks.n; ++i) at.push_back(g + info.clicks.at[i]);
                g += Bk;
            } else std::this_thread::sleep_for(std::chrono::microseconds(300));
            pace(Bk);
        }
        double worst = 0;
        for (size_t i = 1; i < at.size(); ++i) worst = std::max(worst, std::fabs(static_cast<double>(at[i] - at[i - 1]) - 24000.0));
        CHECK(at.size() >= 12 && worst <= 1.0 && !at.empty() && at[0] == 12000, "sessione in loop: clic regolari anche ai giri (scarto %.1f, %zu clic)", worst,
              at.size());
        sp.setPlaying(false);
    }
    {   // loop sul metronomo: battiti sui frame, B su un battito; al salto un clic solo (quello in A)
        const double rate = kRate, beat = 60.0 / 97.0; // un tempo che non cade sui frame
        std::vector<double> mb;
        for (int k = 0; k <= 4 * 4; ++k) mb.push_back(std::round(k * beat * rate) / rate);
        const int64_t A = static_cast<int64_t>(std::llround(4 * beat * rate)), B = static_cast<int64_t>(std::llround(12 * beat * rate));
        writeWav(path("m_empty.wav"), 2, 10, 0);
        rec::SessionPlayer sp;
        sp.setEngineRate(kRate);
        std::vector<rec::TrackSpec> none;
        sp.setLayout(none, kRate, false); // sessione senza tracce: il loop suona lo stesso (solo il metronomo)
        sp.beats().set(mb, 0, 4, false);
        sp.setLoop(A, B, true);
        sp.seek(0);
        sp.setPlaying(true);
        std::vector<float> L(Bk), R(Bk), di(Bk);
        std::vector<int64_t> at;
        std::vector<bool> acc;
        int64_t g = 0, firstMark = -1;
        for (int guard = 0; g < 14 * kRate && guard < 40000; ++guard) {
            bool h = false;
            rec::SessionPlayer::BlockInfo info;
            if (sp.process(L.data(), R.data(), di.data(), h, info, Bk)) {
                if (info.following) for (int i = 0; i < info.clicks.n; ++i) { at.push_back(g + info.clicks.at[i]); acc.push_back(info.clicks.accent[i]); }
                if (firstMark < 0 && info.markAt >= 0) firstMark = g + info.markAt;
                g += Bk;
            } else std::this_thread::sleep_for(std::chrono::microseconds(300));
        }
        double worst = 0;
        for (size_t i = 1; i < at.size(); ++i) worst = std::max(worst, std::fabs(static_cast<double>(at[i] - at[i - 1]) - beat * rate));
        bool bars = !acc.empty();
        for (size_t i = 0; i < acc.size(); ++i) bars = bars && acc[i] == (i % 4 == 0);
        CHECK(at.size() >= 20 && worst <= 1.0 && at[0] == 0, "loop sul metronomo senza tracce: conteggio e giri senza doppi clic (scarto %.1f frame, %zu clic)",
              worst, at.size());
        CHECK(bars, "loop sul metronomo: accento sul primo battito di ogni battuta, anche dopo il salto");
        CHECK(firstMark == A, "dopo la battuta di conteggio la registrazione parte in A (segno al frame %lld, A %lld)", (long long)firstMark, (long long)A);
        sp.setPlaying(false);
    }
    {   // seguendo un lettore senza battiti per un po' (o oltre l'ultimo), poi di nuovo libero: nessuna raffica di clic
        engine::Metronome m;
        m.prepare(kRate);
        m.set(true, 120.0, 4, true, 1.0f, engine::Metronome::kClick, true);
        engine::Clicks none;
        std::vector<float> out, L(Bk), R(Bk);
        for (int b = 0; b < 1200; ++b) {
            std::fill(L.begin(), L.end(), 0.0f); std::fill(R.begin(), R.end(), 0.0f);
            m.process(L.data(), R.data(), Bk, (b >= 100 && b < 700) ? &none : nullptr);
            out.insert(out.end(), L.begin(), L.end());
        }
        std::vector<int64_t> at;
        std::vector<float> pk;
        onsets(out, at, pk);
        bool steady = at.size() >= 6;
        float top = 0;
        for (size_t i = 0; i < at.size(); ++i) {
            steady = steady && at[i] % 24000 == 0 && (at[i] < 100 * Bk || at[i] >= 700 * Bk);
            top = std::max(top, pk[i]);
        }
        CHECK(steady && top < 0.65f, "tornando libero il tempo continua, senza raffiche (%zu clic, picco %.2f)", at.size(), top);
        // phase(): dove cadrà il prossimo clic, prima di suonare il blocco
        engine::Metronome f;
        f.prepare(kRate);
        f.set(true, 97.0, 3, true, 1.0f, engine::Metronome::kClick, true);
        for (int b = 0; b < 37; ++b) { std::fill(L.begin(), L.end(), 0.0f); f.process(L.data(), R.data(), Bk, nullptr); }
        const engine::Metronome::Phase ph = f.phase();
        out.clear();
        for (int b = 0; b < 200; ++b) {
            std::fill(L.begin(), L.end(), 0.0f); std::fill(R.begin(), R.end(), 0.0f);
            f.process(L.data(), R.data(), Bk, nullptr);
            out.insert(out.end(), L.begin(), L.end());
        }
        at.clear(); pk.clear();
        onsets(out, at, pk);
        const bool accentNext = ph.beat % ph.meter == 0;
        CHECK(ph.valid && !at.empty() && std::llabs(at[0] - static_cast<int64_t>(ph.next)) <= 1 && std::fabs(ph.period - kRate * 60.0 / 97.0) < 1e-6 &&
                  (accentNext ? pk[0] > 0.55f : pk[0] < 0.45f),
              "phase(): il prossimo clic al frame %.0f (sentito a %lld), accento %d", ph.next, at.empty() ? -1LL : (long long)at[0], accentNext ? 1 : 0);
        f.set(false, 97.0, 3, true, 1.0f, 0, true);
        CHECK(!f.phase().valid, "phase(): spento, non valida");
    }
    {   // il metronomo suona i clic trovati dal lettore, nel frame giusto
        engine::Metronome m;
        m.prepare(kRate);
        m.set(true, 120.0, 4, true, 1.0f, engine::Metronome::kWood, true);
        engine::Clicks c;
        std::vector<float> out, L(Bk), R(Bk);
        for (int b = 0; b < 200; ++b) {
            std::fill(L.begin(), L.end(), 0.0f); std::fill(R.begin(), R.end(), 0.0f);
            c.clear();
            if (b == 10) c.add(100, true);
            if (b == 50) c.add(7, false);
            m.process(L.data(), R.data(), Bk, &c);
            out.insert(out.end(), L.begin(), L.end());
        }
        std::vector<int64_t> at;
        std::vector<float> pk;
        onsets(out, at, pk);
        CHECK(at.size() == 2 && at[0] == 10 * Bk + 100 && at[1] == 50 * Bk + 7, "segue i battiti del lettore: clic ai frame %lld e %lld",
              at.empty() ? -1LL : (long long)at[0], at.size() > 1 ? (long long)at[1] : -1LL);
        // senza «segui»: i battiti del lettore non contano, il clic va al suo tempo
        engine::Metronome f;
        f.prepare(kRate);
        f.set(true, 120.0, 4, true, 1.0f, engine::Metronome::kHat, false);
        out.clear();
        for (int b = 0; b < 200; ++b) {
            std::fill(L.begin(), L.end(), 0.0f); std::fill(R.begin(), R.end(), 0.0f);
            c.clear();
            if (b == 10) c.add(100, true);
            f.process(L.data(), R.data(), Bk, &c);
            out.insert(out.end(), L.begin(), L.end());
        }
        at.clear(); pk.clear();
        onsets(out, at, pk);
        bool free = at.size() >= 3;
        for (size_t i = 0; i < at.size(); ++i) free = free && at[i] == static_cast<int64_t>(i) * 24000;
        CHECK(free, "senza seguire il lettore: al suo tempo (%zu clic)", at.size());
    }
}

int main() {
    gDir = fs::temp_directory_path() / ("nama2_loop_tests_" + std::to_string(getpid()));
    fs::create_directories(gDir);
    testSessionLoop();
    testLiveLayout();
    testGrowingTake();
    testRecorderPass();
    testRecorderPlayerPass();
    testHandoff();
    testContinuousOverdub();
    testContinuousFromPlayer();
    testPlayerMarks();
    testMetronome();
    fs::remove_all(gDir);
    if (gFail == 0) std::printf("\nTutti i test del loop superati\n");
    else std::printf("\n%d test del loop FALLITI\n", gFail);
    return gFail == 0 ? 0 : 1;
}

// pnam_tests.cpp — NAM parametrici (.pnam e .nam parametrici) nel motore: modelli veri, controlli, rampe, interruttori,
// Lite/Full, pedale libero, slot amp, assenza di allocazioni nel thread audio.
//   ./pnam_tests <cartella dei modelli parametrici> <cartella fixture NeuralAudio/Tests/fixtures> [modello_A2.nam]
// I modelli parametrici usati qui sono di terzi e NON sono nel repository (le loro licenze non ne permettono la
// distribuzione): «Marshall 1987X Reissue - Lite CPU_parametric.nam» (NAMTRIX), «Analogman King Of Tone v4 HiGain OD.pnam»
// e «TTS Corn G2.pnam». Per eseguire la prova procurateli dai rispettivi autori e mettili in una cartella.
#include <atomic>
#include <chrono>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <fstream>
#include <new>
#include <sstream>
#include <string>
#include <vector>

#include "engine/EffectChain.h"
#include "engine/PnamVoice.h"

// ---- conteggio delle allocazioni nel "thread audio" (qui: il thread di prova, mentre gAudioPhase è acceso) ----
static std::atomic<bool> gAudioPhase{false};
static std::atomic<long> gAllocs{0};
void* operator new(size_t n) {
    if (gAudioPhase.load(std::memory_order_relaxed)) gAllocs.fetch_add(1, std::memory_order_relaxed);
    void* p = std::malloc(n ? n : 1);
    if (!p) throw std::bad_alloc();
    return p;
}
void* operator new[](size_t n) { return operator new(n); }
void operator delete(void* p) noexcept { std::free(p); }
void operator delete[](void* p) noexcept { std::free(p); }
void operator delete(void* p, size_t) noexcept { std::free(p); }
void operator delete[](void* p, size_t) noexcept { std::free(p); }

static int gFailures = 0;
#define CHECK(cond, ...)                                                    \
    do {                                                                    \
        if (cond) { printf("  ok   "); printf(__VA_ARGS__); printf("\n"); } \
        else { printf("  FAIL "); printf(__VA_ARGS__); printf("\n"); ++gFailures; } \
    } while (0)

using namespace engine;
static constexpr double kFs = 48000.0;

static std::string slurp(const std::string& path) {
    std::ifstream f(path, std::ios::binary);
    std::stringstream ss; ss << f.rdbuf();
    return ss.str();
}
static std::vector<float> guitar(int n, double phase0 = 0.0) { // sinusoide con inviluppo, tipo nota di chitarra
    std::vector<float> v(static_cast<size_t>(n));
    for (int i = 0; i < n; ++i) {
        const double t = i / kFs + phase0;
        v[static_cast<size_t>(i)] = static_cast<float>(0.25 * std::sin(2 * M_PI * 196.0 * t) * (0.6 + 0.4 * std::sin(2 * M_PI * 3.0 * t)));
    }
    return v;
}
static double rms(const float* x, int n) { double s = 0; for (int i = 0; i < n; ++i) s += double(x[i]) * x[i]; return std::sqrt(s / std::max(1, n)); }
static bool allFinite(const std::vector<float>& v) { for (float x : v) if (!std::isfinite(x)) return false; return true; }

// elabora `blocks` blocchi da `B` frame con un modello parametrico singolo; ritorna l'uscita
static std::vector<float> run(PnamVoice& v, const std::vector<float>& in, int B, const float* targets, std::vector<float>* maxJump = nullptr) {
    std::vector<float> out(in.size());
    for (size_t i = 0; i + B <= in.size(); i += B) v.process(in.data() + i, out.data() + i, B, targets);
    (void)maxJump;
    return out;
}

int main(int argc, char** argv) {
    if (argc < 3) { printf("uso: pnam_tests <cartella dei modelli parametrici> <fixtures> [A2.nam]\n"); return 2; }
    const std::string dir = argv[1], fix = argv[2];
    const std::string marshall = slurp(dir + "/Marshall 1987X Reissue - Lite CPU_parametric.nam");
    const std::string king = slurp(dir + "/Analogman King Of Tone v4 HiGain OD.pnam");
    const std::string corn = slurp(dir + "/TTS Corn G2.pnam");
    const std::string sw = slurp(fix + "/switch_a2.nam");
    CHECK(!marshall.empty() && !king.empty() && !corn.empty() && !sw.empty(), "file di prova letti");

    printf("== riconoscimento\n");
    CHECK(PnamVoice::sniff(marshall) && PnamVoice::sniff(king) && PnamVoice::sniff(corn) && PnamVoice::sniff(sw), "i modelli parametrici sono riconosciuti dal contenuto");
    if (argc > 3) {
        const std::string a2 = slurp(argv[3]);
        CHECK(!a2.empty() && !PnamVoice::sniff(a2), "A2.nam normale NON è parametrico");
        std::string err;
        auto m = NamSlot::build(a2, kFs, EffectChain::kMaxBlock, 0.0, err);
        CHECK(m && m->dsp && !m->pnam && !m->info.parametric, "A2.nam normale passa dal percorso di sempre");
    }
    CHECK(!PnamVoice::sniff("") && !PnamVoice::sniff("{") && !PnamVoice::sniff("[1,2]") && !PnamVoice::sniff("{\"architecture\":\"WaveNet\"}"), "testi non validi o non parametrici: no");
    {
        std::string err;
        auto v = PnamVoice::create(king.substr(0, king.size() / 2), true, 512, err);
        CHECK(!v && !err.empty(), "file troncato: errore chiaro (\"%.60s\")", err.c_str());
        auto w = PnamVoice::create("{\"architecture\":\"HyperA2\",\"version\":\"1.0.0\",\"config\":{},\"weights\":[]}", true, 512, err);
        CHECK(!w, "file parametrico vuoto/corrotto: errore, nessun crash");
    }

    printf("== modelli veri: controlli e metadati\n");
    std::string err;
    auto m = PnamVoice::create(marshall, true, 512, err);
    CHECK(m != nullptr, "Marshall Lite CPU caricato %s", err.c_str());
    if (!m) return 1;
    CHECK(m->controlCount() == 6, "Marshall: 6 manopole (%d)", m->controlCount());
    CHECK(!m->hasLite(), "Marshall Lite CPU ha una sola rete");
    CHECK(m->specs()[0].name == "Presence" && m->specs()[5].name == "Volume II (Normal)", "nomi: %s … %s", m->specs()[0].name.c_str(), m->specs()[5].name.c_str());
    CHECK(m->specs()[0].minimum == 0.0f && m->specs()[0].maximum == 10.0f && m->specs()[0].defaultValue == 5.0f, "intervallo 0–10, predefinito 5");
    auto k = PnamVoice::create(king, true, 512, err);
    auto kf = PnamVoice::create(king, false, 512, err);
    auto c = PnamVoice::create(corn, true, 512, err);
    CHECK(k && kf && c, "King Of Tone (Lite e Full) e Corn G2 caricati");
    if (!k || !kf || !c) return 1;
    CHECK(k->controlCount() == 3 && k->specs()[0].name == "Drive" && k->hasLite() && k->isLite() && !kf->isLite(), "King Of Tone: Drive/Tone/Volume, Lite e Full");
    CHECK(c->controlCount() == 3 && c->specs()[2].name == "Sustain" && c->hasLite(), "Corn G2: Volume/Tone/Sustain");
    CHECK(k->name().find("King Of Tone") != std::string::npos && k->gearType() == "pedal", "nome \"%s\", tipo %s", k->name().c_str(), k->gearType().c_str());
    CHECK(k->hasLoudness(), "il King Of Tone ha la loudness (%.1f dB)", k->loudnessDb());

    printf("== segnale\n");
    const int N = 48000 * 2, B = 96;
    const auto in = guitar(N);
    k->prepare(kFs);
    float t5[PnamVoice::kMaxControls] = {5, 5, 5};
    auto o = run(*k, in, B, t5);
    CHECK(allFinite(o) && rms(o.data() + 24000, 24000) > 1e-4, "King Of Tone suona: RMS %.4f", rms(o.data() + 24000, 24000));
    float tlo[PnamVoice::kMaxControls] = {0, 5, 5}, thi[PnamVoice::kMaxControls] = {10, 5, 5};
    k->prepare(kFs); auto olo = run(*k, in, B, tlo);
    k->prepare(kFs); auto ohi = run(*k, in, B, thi);
    const double rlo = rms(olo.data() + 24000, 24000), rhi = rms(ohi.data() + 24000, 24000);
    CHECK(std::fabs(rlo - rhi) > 0.05 * std::max(rlo, rhi), "la manopola Drive cambia il suono: RMS %.4f (0) contro %.4f (10)", rlo, rhi);
    // Lite e Full: reti diverse, stesso carattere
    kf->prepare(kFs); auto of = run(*kf, in, B, t5);
    const double rl = rms(o.data() + 24000, 24000), rf = rms(of.data() + 24000, 24000);
    CHECK(allFinite(of) && rl > 0 && rf > 0 && std::fabs(20 * std::log10(rl / rf)) < 6.0, "Lite e Full a livello simile (%.1f dB di scarto)", 20 * std::log10(rl / rf));
    // blocchi di ogni dimensione: stesso risultato (il runtime spezza da solo)
    {
        k->prepare(kFs); auto a = run(*k, in, 96, t5);
        k->prepare(kFs); auto b = run(*k, std::vector<float>(in.begin(), in.begin() + 47872), 128, t5); // 47872 = 374×128
        double d = 0; for (size_t i = 9600; i < 47872; ++i) d = std::max(d, double(std::fabs(a[i] - b[i])));
        CHECK(d < 1e-4, "blocchi da 96 e da 128: stessa uscita dopo la rampa dei controlli (scarto massimo %.2g)", d);
    }

    printf("== manopole: rampa e valori non validi\n");
    {
        k->prepare(kFs);
        float a[PnamVoice::kMaxControls] = {0, 5, 5};
        std::vector<float> out(B);
        k->process(in.data(), out.data(), B, a);
        float b[PnamVoice::kMaxControls] = {10, 5, 5};
        k->process(in.data(), out.data(), B, b);
        const float after1 = k->currentControl(0);
        CHECK(after1 > 0.0f && after1 < 2.0f, "dopo un blocco la manopola è a %.2f, non a 10 (rampa)", after1);
        int blocks = 1;
        while (k->currentControl(0) < 10.0f && blocks < 100) { k->process(in.data(), out.data(), B, b); ++blocks; }
        CHECK(blocks >= 8 && blocks <= 14, "rampa completa in %d blocchi (≈ %.0f ms)", blocks, 1000.0 * blocks * B / kFs);
        float bad[PnamVoice::kMaxControls] = {NAN, 99.0f, -4.0f};
        k->process(in.data(), out.data(), B, bad);
        bool ok = true; for (int i = 0; i < B; ++i) ok = ok && std::isfinite(out[i]);
        CHECK(ok && k->currentControl(1) <= 10.0f && k->currentControl(2) >= 0.0f, "valori NaN/fuori intervallo: portati nel range, uscita finita");
    }

    printf("== interruttori (fixture sintetica 3 interruttori + 2 manopole)\n");
    {
        auto s = PnamVoice::create(sw, false, 512, err);
        CHECK(s != nullptr, "fixture caricata %s", err.c_str());
        if (s) {
            int switches = 0; for (const auto& sp : s->specs()) switches += sp.isSwitch();
            CHECK(switches == 3 && s->controlCount() == 5, "3 interruttori e 2 manopole (%d/%d)", switches, s->controlCount());
            float t[PnamVoice::kMaxControls];
            for (int i = 0; i < s->controlCount(); ++i) t[i] = s->specs()[static_cast<size_t>(i)].defaultValue;
            s->prepare(kFs);
            std::vector<float> out(B), inb = guitar(B);
            for (int b = 0; b < 40; ++b) s->process(inb.data(), out.data(), B, t);
            int sidx = -1; for (int i = 0; i < s->controlCount(); ++i) if (s->specs()[static_cast<size_t>(i)].isSwitch()) { sidx = i; break; }
            t[sidx] = std::fmin(t[sidx] + 1.0f, float(s->specs()[static_cast<size_t>(sidx)].positions - 1));
            if (t[sidx] == s->currentControl(sidx)) t[sidx] = 0.0f;
            s->process(inb.data(), out.data(), B, t); // blocco 1: esce a zero con la posizione vecchia
            CHECK(std::fabs(out[B - 1]) < 1e-4f * 0 + 0.02f && s->currentControl(sidx) == t[sidx], "cambio di posizione: il blocco esce a zero (ultimo campione %.4f)", out[B - 1]);
            s->process(inb.data(), out.data(), B, t); // blocco 2: posizione nuova, entra da zero
            CHECK(std::fabs(out[0]) < 0.05f, "il blocco dopo entra da zero (primo campione %.4f)", out[0]);
            bool fin = true; for (int b = 0; b < 40; ++b) { s->process(inb.data(), out.data(), B, t); for (float x : out) fin = fin && std::isfinite(x); }
            CHECK(fin, "dopo il cambio il suono prosegue pulito");
        }
    }

    printf("== slot amp con un parametrico\n");
    {
        auto chain = std::make_unique<EffectChain>();
        ParamStore ps;
        std::string e2;
        auto lm = NamSlot::build(marshall, kFs, EffectChain::kMaxBlock, 0.0, e2);
        CHECK(lm && lm->pnam && lm->info.parametric && lm->playable(), "NamSlot::build riconosce il Marshall (%s)", e2.c_str());
        if (!lm) return 1;
        CHECK(lm->info.name.find("Marshall") != std::string::npos, "nome \"%s\"", lm->info.name.c_str());
        chain->prepare(kFs, ps);
        for (int i = 0; i < 6; ++i) ps.set(pnamCtlBase(0) + i, lm->pnam->specs()[static_cast<size_t>(i)].defaultValue);
        chain->slot(0).install(std::move(lm), false);
        ps.set(kAmp1On, 1.0f); ps.set(kGateOn, 0.0f); ps.set(kMasterDb, 0.0f);
        std::vector<float> L(B), R(B);
        const auto sig = guitar(48000);
        std::vector<float> outAll;
        for (size_t i = 0; i + B <= sig.size(); i += B) { chain->process(sig.data() + i, L.data(), R.data(), B, ps); outAll.insert(outAll.end(), L.begin(), L.end()); }
        CHECK(allFinite(outAll) && rms(outAll.data() + 24000, 12000) > 1e-4, "la catena suona col Marshall: RMS %.4f", rms(outAll.data() + 24000, 12000));
        // manopole del modello mosse dal ParamStore (Volume I)
        ps.set(pnamCtlBase(0) + 4, 10.0f);
        std::vector<float> outHi;
        for (size_t i = 0; i + B <= sig.size(); i += B) { chain->process(sig.data() + i, L.data(), R.data(), B, ps); outHi.insert(outHi.end(), L.begin(), L.end()); }
        double dv = 0, rr = rms(outAll.data() + 24000, 12000);
        for (size_t i = 24000; i < 36000; ++i) dv += std::fabs(outHi[i] - outAll[i]);
        dv /= 12000;
        CHECK(dv > 0.05 * rr, "Volume I a 10 cambia il suono (scarto medio %.4f su RMS %.4f; RMS %.4f → %.4f)", dv, rr, rr, rms(outHi.data() + 24000, 12000));
        // slot spento: come una catena senza modello, bit per bit
        auto build = [&](bool withModel, ParamStore& q) {
            auto c2 = std::make_unique<EffectChain>();
            q.set(kGateOn, 0.0f); q.set(kMasterDb, 0.0f); q.set(kAmp1On, 0.0f);
            c2->prepare(kFs, q);
            if (withModel) { std::string ee; c2->slot(0).install(NamSlot::build(marshall, kFs, EffectChain::kMaxBlock, 0.0, ee), false); }
            return c2;
        };
        ParamStore qa, qb;
        auto ca = build(true, qa), cb = build(false, qb);
        std::vector<float> La(B), Ra(B), Lb(B), Rb(B);
        double d = 0;
        for (size_t i = 0; i + B <= sig.size(); i += B) {
            ca->process(sig.data() + i, La.data(), Ra.data(), B, qa);
            cb->process(sig.data() + i, Lb.data(), Rb.data(), B, qb);
            for (int j = 0; j < B; ++j) d = std::max(d, double(std::fabs(La[j] - Lb[j])));
        }
        CHECK(d == 0.0, "amp parametrico spento: uscita identica a una catena senza modello (scarto %.2g)", d);
    }

    printf("== pedale libero\n");
    {
        auto chain = std::make_unique<EffectChain>(), ref = std::make_unique<EffectChain>();
        ParamStore ps, psRef;
        for (ParamStore* q : {&ps, &psRef}) { q->set(kGateOn, 0.0f); q->set(kMasterDb, 0.0f); }
        chain->prepare(kFs, ps); ref->prepare(kFs, psRef);
        const auto sig = guitar(48000);
        std::vector<float> L(B), R(B);
        // ultima passata di `passes` completa; la catena di riferimento non ha mai avuto il pedale
        auto runOn = [&](EffectChain& c, ParamStore& q, int passes) { std::vector<float> o; for (int pass = 0; pass < passes; ++pass) for (size_t i = 0; i + B <= sig.size(); i += B) { c.process(sig.data() + i, L.data(), R.data(), B, q); if (pass == passes - 1) o.insert(o.end(), L.begin(), L.end()); } return o; };
        auto runChain = [&](int passes) { return runOn(*chain, ps, passes); };
        const auto base = runOn(*ref, psRef, 1);
        auto pv = PnamVoice::create(king, true, EffectChain::kMaxBlock, err);
        pv->prepare(kFs);
        for (int i = 0; i < 3; ++i) ps.set(pnamCtlBase(kPnamFxInstance) + i, pv->specs()[static_cast<size_t>(i)].defaultValue);
        chain->pedal().install(std::move(pv), false);
        const auto offOut = runChain(1);
        double d = 0; for (size_t i = 0; i < base.size(); ++i) d = std::max(d, double(std::fabs(base[i] - offOut[i])));
        CHECK(d == 0.0, "pedale caricato ma spento: uscita identica bit per bit");
        ps.set(kPnamFxOn, 1.0f);
        const auto onOut = runChain(2);
        CHECK(allFinite(onOut) && rms(onOut.data() + 24000, 12000) > 1e-4, "pedale acceso suona: RMS %.4f", rms(onOut.data() + 24000, 12000));
        double dd = 0; for (size_t i = 24000; i < 36000; ++i) dd = std::max(dd, double(std::fabs(base[i] - onOut[i])));
        CHECK(dd > 0.01, "il pedale cambia il suono (scarto massimo %.3f)", dd);
        ps.set(pnamCtlBase(kPnamFxInstance) + 0, 10.0f); // Drive al massimo
        const auto hi = runChain(2);
        CHECK(allFinite(hi) && std::fabs(rms(hi.data() + 24000, 12000) - rms(onOut.data() + 24000, 12000)) > 0.01 * rms(onOut.data() + 24000, 12000), "Drive del pedale mosso dal ParamStore");
        ps.set(kPnamFxOn, 0.0f);
        const auto back = runChain(3);
        const auto baseBack = runOn(*ref, psRef, 5);
        double e = 0; for (size_t i = 0; i < base.size(); ++i) e = std::max(e, double(std::fabs(baseBack[i] - back[i])));
        CHECK(e < 1e-6, "pedale spento di nuovo: segnale originale (scarto %.2g)", e);
        // stereo a monte: il blocco mono riceve la somma, nessun crash
        ps.set(kPnamFxOn, 1.0f); ps.set(kDelayOn, 1.0f);
        const int order[kNumBlocks] = {kBlkGate, kBlkComp, kBlkBoost, kBlkDrive, kBlkNam1, kBlkNam2, kBlkEq, kBlkChorus, kBlkPhaser,
                                       kBlkDelay, kBlkReverb, kBlkPnam, kBlkIr, kBlkTremolo, kBlkWah, kBlkPitch, kBlkRotary, kBlkPad};
        const bool ordered = chain->setOrder(order, kNumBlocks);
        const auto st = runChain(2);
        CHECK(ordered && allFinite(st), "pedale dopo un effetto stereo: ordine accettato, uscita finita");
        chain->pedal().clear(false);
        CHECK(!chain->pedal().has(), "pedale svuotato");
    }

    printf("== allocazioni nel thread audio\n");
    {
        auto chain = std::make_unique<EffectChain>();
        ParamStore ps;
        ps.set(kGateOn, 0.0f); ps.set(kAmp1On, 1.0f); ps.set(kPnamFxOn, 1.0f);
        chain->prepare(kFs, ps);
        std::string e3;
        auto lm = NamSlot::build(marshall, kFs, EffectChain::kMaxBlock, 0.0, e3);
        auto pv = PnamVoice::create(corn, true, EffectChain::kMaxBlock, e3);
        chain->slot(0).install(std::move(lm), false);
        chain->pedal().install(std::move(pv), false);
        for (int i = 0; i < 6; ++i) ps.set(pnamCtlBase(0) + i, 5.0f);
        for (int i = 0; i < 3; ++i) ps.set(pnamCtlBase(kPnamFxInstance) + i, 5.0f);
        const auto sig = guitar(48000);
        std::vector<float> L(B), R(B);
        for (size_t i = 0; i + B <= 24000; i += B) chain->process(sig.data() + i, L.data(), R.data(), B, ps); // riscaldamento
        gAllocs = 0; gAudioPhase = true;
        for (size_t i = 0; i + B <= sig.size(); i += B) {
            // manopole che si muovono di continuo: caso peggiore per le allocazioni
            const float x = 5.0f + 5.0f * std::sin(i * 0.0007f);
            for (int j = 0; j < 6; ++j) ps.set(pnamCtlBase(0) + j, x);
            for (int j = 0; j < 3; ++j) ps.set(pnamCtlBase(kPnamFxInstance) + j, 10.0f - x);
            chain->process(sig.data() + i, L.data(), R.data(), B, ps);
        }
        gAudioPhase = false;
        CHECK(gAllocs.load() == 0, "zero allocazioni mentre due parametrici suonano con le manopole in movimento (%ld)", gAllocs.load());
    }

    printf("== CPU (1 core del PC di prova, blocchi da %d, 48 kHz)\n", B);
    {
        auto bench = [&](PnamVoice& v, bool moving) {
            v.prepare(kFs);
            std::vector<float> o(B);
            const auto sig = guitar(B);
            float t[PnamVoice::kMaxControls];
            for (int i = 0; i < v.controlCount(); ++i) t[i] = v.specs()[static_cast<size_t>(i)].defaultValue;
            for (int i = 0; i < 200; ++i) v.process(sig.data(), o.data(), B, t);
            const int blocks = 4000;
            const auto t0 = std::chrono::steady_clock::now();
            for (int b = 0; b < blocks; ++b) {
                if (moving) for (int i = 0; i < v.controlCount(); ++i) { const auto& s = v.specs()[static_cast<size_t>(i)]; if (!s.isSwitch()) t[i] = s.minimum + (s.maximum - s.minimum) * (0.5f + 0.5f * std::sin(b * 0.02f + i)); }
                v.process(sig.data(), o.data(), B, t);
            }
            const double sec = std::chrono::duration<double>(std::chrono::steady_clock::now() - t0).count();
            return 100.0 * sec / (blocks * B / kFs);
        };
        printf("       King Of Tone Lite %.1f %%  (manopole in movimento %.1f %%)\n", bench(*k, false), bench(*k, true));
        printf("       King Of Tone Full %.1f %%  (manopole in movimento %.1f %%)\n", bench(*kf, false), bench(*kf, true));
        printf("       Corn G2 Lite      %.1f %%  (manopole in movimento %.1f %%)\n", bench(*c, false), bench(*c, true));
        printf("       Marshall Lite CPU %.1f %%  (manopole in movimento %.1f %%)\n", bench(*m, false), bench(*m, true));
        CHECK(bench(*k, true) < 40.0, "King Of Tone Lite con manopole in movimento sotto il 40 %% di un core");
    }

    printf("\n%s (%d errori)\n", gFailures == 0 ? "TUTTO OK" : "CI SONO ERRORI", gFailures);
    return gFailures == 0 ? 0 : 1;
}

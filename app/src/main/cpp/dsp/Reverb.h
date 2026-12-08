// Reverb.h — riverberi algoritmici stereo, scritti da zero:
//   0 Room    : FDN 8 linee, linee corte, diffusione rapida.
//   1 Hall    : FDN 8 linee lunghe, modulate (niente "metallico"), code lunghe.
//   2 Plate   : topologia "figure-of-eight" di J. Dattorro (JAES 1997, "Effect Design part 1").
//   3 Spring  : quattro molle simulate: guide d'onda con allpass dispersivi (il "boing"/chirp discendente).
//   4 Shimmer : riverbero "da pad" con le ottave che nascono dentro la coda (ShimmerReverb.h).
// Parametri comuni: Size, Decay, Damping (smorzamento acuti), Pre-delay, Level; solo Shimmer: quantità, Swell,
// intervallo, modulazione.
// Matrice di feedback Householder (O(N), senza moltiplicazioni di matrice), smorzamento per linea
// calibrato sul tempo di decadimento RT60.
#pragma once

#include <array>
#include <cstring>
#include <vector>
#include "DspCommon.h"
#include "Equalizer.h"
#include "ShimmerReverb.h"

namespace dsp {

/// Linea di ritardo semplice a potenza di 2.
struct DelayLine {
    std::vector<float> buf;
    size_t mask = 0, w = 0;
    void allocate(size_t minLen) { const size_t s = nextPow2(minLen + 4); buf.assign(s, 0.0f); mask = s - 1; w = 0; }
    void clear() noexcept { std::fill(buf.begin(), buf.end(), 0.0f); }
    inline void push(float x) noexcept { buf[w] = x; w = (w + 1) & mask; }
    /// valore scritto "d" campioni fa (d >= 1)
    inline float tap(size_t d) const noexcept { return buf[(w - d) & mask]; }
    inline float tapFrac(float d) const noexcept {
        const size_t di = static_cast<size_t>(d);
        const float t = d - static_cast<float>(di);
        const float a = buf[(w - di) & mask], b = buf[(w - di - 1) & mask];
        return a + t * (b - a);
    }
};

/// Allpass di Schroeder con ritardo D: w = x - g*d; y = d + g*w.
struct Allpass {
    DelayLine line;
    size_t len = 1;
    float g = 0.5f;
    void allocate(size_t maxLen) { line.allocate(maxLen); }
    void clear() noexcept { line.clear(); }
    inline float process(float x) noexcept {
        const float d = line.tap(len);
        const float v = x - g * d;
        line.push(v);
        return d + g * v;
    }
    inline float processMod(float x, float delay) noexcept {
        const float d = line.tapFrac(delay);
        const float v = x - g * d;
        line.push(v);
        return d + g * v;
    }
};

// ========================================= FDN (Room / Hall) =========================================
class FdnReverb {
public:
    static constexpr int N = 8;

    void prepare(float sampleRate) {
        fs = sampleRate;
        const size_t maxLen = static_cast<size_t>(0.0811f * 1.45f * fs + 0.003f * fs) + 8;
        for (auto& l : lines) l.allocate(maxLen);
        for (auto& a : diff) a.allocate(static_cast<size_t>(0.011f * 1.45f * fs) + 4);
        lfo.reset(0.0f);
        lfo.setRate(0.6f, fs);
        clear();
    }

    void clear() noexcept {
        for (auto& l : lines) l.clear();
        for (auto& a : diff) a.clear();
        for (auto& d : damp) d.clear();
    }

    void configure(bool hall, float size01, float decay01, float damp01) noexcept {
        static constexpr float kRoom[N] = {9.1f, 11.7f, 14.3f, 16.9f, 19.7f, 22.9f, 26.3f, 29.9f};
        static constexpr float kHall[N] = {31.3f, 37.9f, 43.7f, 50.3f, 57.1f, 64.9f, 72.7f, 81.1f};
        static constexpr float kDiffRoom[4] = {1.1f, 1.9f, 3.1f, 4.3f};
        static constexpr float kDiffHall[4] = {2.9f, 4.7f, 7.3f, 10.9f};
        const float scale = 0.6f + 0.85f * std::clamp(size01, 0.0f, 1.0f);
        const float d = std::clamp(decay01, 0.0f, 1.0f);
        const float rt60 = hall ? 0.9f + 7.0f * d * std::sqrt(d) : 0.25f + 2.2f * d * std::sqrt(d);
        const float fc = 16000.0f * std::exp2(-3.5f * std::clamp(damp01, 0.0f, 1.0f));
        for (int i = 0; i < N; ++i) {
            const float ms = (hall ? kHall[i] : kRoom[i]) * scale;
            len[i] = std::max(8.0f, ms * 0.001f * fs);
            gain[i] = std::pow(10.0f, -3.0f * len[i] / (rt60 * fs));
            damp[i].setLowpass(fc, fs);
        }
        for (int i = 0; i < 4; ++i) {
            diff[i].len = static_cast<size_t>((hall ? kDiffHall[i] : kDiffRoom[i]) * scale * 0.001f * fs) + 1;
            diff[i].g = hall ? 0.7f : 0.62f;
        }
        modDepth = (hall ? 0.0012f : 0.0004f) * fs;
    }

    void process(const float* in, float* outL, float* outR, int n) noexcept {
        static constexpr float kIn[N] = {1, -1, 1, 1, -1, 1, -1, -1};
        static constexpr float kL[N] = {1, -1, 1, -1, 1, -1, 1, -1};
        static constexpr float kR[N] = {1, 1, -1, -1, 1, 1, -1, -1};
        const float inGain = 0.3535534f; // 1/sqrt(8)
        const float outGain = 0.3535534f;

        for (int s = 0; s < n; ++s) {
            float x = in[s];
            for (auto& a : diff) x = a.process(x);

            const float m1 = lfo.sin() * modDepth, m2 = lfo.cos() * modDepth;
            lfo.tick();

            float y[N];
            float sum = 0.0f;
            for (int i = 0; i < N; ++i) {
                float dl = len[i];
                if (i == 2) dl += m1;
                else if (i == 6) dl += m2;
                const float v = (i == 2 || i == 6) ? lines[i].tapFrac(dl) : lines[i].tap(static_cast<size_t>(dl));
                y[i] = damp[i].lp(v) * gain[i];
                sum += y[i];
            }

            const float h = sum * (2.0f / N); // Householder: f = y - (2/N) * sum(y)
            float l = 0.0f, r = 0.0f;
            const float inj = x * inGain;
            for (int i = 0; i < N; ++i) {
                lines[i].push(y[i] - h + kIn[i] * inj);
                l += kL[i] * y[i];
                r += kR[i] * y[i];
            }
            outL[s] = l * outGain;
            outR[s] = r * outGain;
        }
    }

private:
    float fs = 48000.0f;
    std::array<DelayLine, N> lines;
    std::array<Allpass, 4> diff;
    std::array<OnePole, N> damp;
    float len[N] = {}, gain[N] = {};
    float modDepth = 0.0f;
    SineLfo lfo;
};

// ======================================== Plate (Dattorro) ========================================
class PlateReverb {
public:
    void prepare(float sampleRate) {
        fs = sampleRate;
        k = fs / 29761.0f;
        const float maxScale = 1.25f;
        auto L = [&](float n, float s) { return static_cast<size_t>(n * k * s) + 40; };
        inAp[0].allocate(L(142, 1)); inAp[1].allocate(L(107, 1)); inAp[2].allocate(L(379, 1)); inAp[3].allocate(L(277, 1));
        modAp[0].allocate(L(672 + 32, maxScale)); modAp[1].allocate(L(908 + 32, maxScale));
        del1[0].allocate(L(4453, maxScale)); del1[1].allocate(L(4217, maxScale));
        ap2[0].allocate(L(1800, maxScale)); ap2[1].allocate(L(2656, maxScale));
        del2[0].allocate(L(3720, maxScale)); del2[1].allocate(L(3163, maxScale));
        lfo.reset(0.0f);
        lfo.setRate(0.9f, fs);
        clear();
    }

    void clear() noexcept {
        for (auto* a : {&inAp[0], &inAp[1], &inAp[2], &inAp[3], &modAp[0], &modAp[1], &ap2[0], &ap2[1]}) a->clear();
        for (auto* d : {&del1[0], &del1[1], &del2[0], &del2[1]}) d->clear();
        bwState = 0.0f; dampState[0] = dampState[1] = 0.0f; tankOut[0] = tankOut[1] = 0.0f;
    }

    void configure(float size01, float decay01, float damp01) noexcept {
        s = 0.6f + 0.6f * std::clamp(size01, 0.0f, 1.0f);
        decay = 0.25f + 0.70f * std::clamp(decay01, 0.0f, 1.0f); // fino a 0.95
        dampC = 0.05f + 0.8f * std::clamp(damp01, 0.0f, 1.0f);
        const size_t in[4] = {142, 107, 379, 277};
        for (int i = 0; i < 4; ++i) { inAp[i].len = static_cast<size_t>(in[i] * k); inAp[i].g = i < 2 ? 0.75f : 0.625f; }
        modLen[0] = 672.0f * k * s; modLen[1] = 908.0f * k * s;
        modAp[0].g = modAp[1].g = -0.7f;
        d1[0] = static_cast<size_t>(4453 * k * s); d1[1] = static_cast<size_t>(4217 * k * s);
        ap2[0].len = static_cast<size_t>(1800 * k * s); ap2[1].len = static_cast<size_t>(2656 * k * s);
        ap2[0].g = ap2[1].g = std::clamp(decay + 0.15f, 0.25f, 0.5f);
        d2[0] = static_cast<size_t>(3720 * k * s); d2[1] = static_cast<size_t>(3163 * k * s);
        excursion = 16.0f * k;
    }

    void process(const float* in, float* outL, float* outR, int n) noexcept {
        const float ts = k * s; // scala dei tap di uscita
        auto T = [ts](float v) { return static_cast<size_t>(v * ts) + 1; };
        const size_t tL[7] = {T(266), T(2974), T(1913), T(1996), T(1990), T(187), T(1066)};
        const size_t tR[7] = {T(353), T(3627), T(1228), T(2673), T(2111), T(335), T(121)};
        for (int i = 0; i < n; ++i) {
            bwState = in[i] + 0.0005f * (bwState - in[i]); // "bandwidth" 0.9995
            float x = bwState;
            for (auto& a : inAp) x = a.process(x);

            const float m0 = lfo.sin() * excursion, m1 = lfo.cos() * excursion;
            lfo.tick();

            for (int c = 0; c < 2; ++c) {
                float v = x + decay * tankOut[1 - c];
                v = modAp[c].processMod(v, modLen[c] + (c == 0 ? m0 : m1));
                del1[c].push(v);
                float d = del1[c].tap(d1[c]);
                dampState[c] = d + dampC * (dampState[c] - d);
                d = ap2[c].process(dampState[c] * decay);
                del2[c].push(d);
                tankOut[c] = del2[c].tap(d2[c]);
            }

            // Tap di uscita (Dattorro, tabella 2), canale sinistro e destro decorrelati
            outL[i] = 0.6f * (del1[1].tap(tL[0]) + del1[1].tap(tL[1]) - ap2[1].line.tap(tL[2]) + del2[1].tap(tL[3])
                              - del1[0].tap(tL[4]) - ap2[0].line.tap(tL[5]) - del2[0].tap(tL[6]));
            outR[i] = 0.6f * (del1[0].tap(tR[0]) + del1[0].tap(tR[1]) - ap2[0].line.tap(tR[2]) + del2[0].tap(tR[3])
                              - del1[1].tap(tR[4]) - ap2[1].line.tap(tR[5]) - del2[1].tap(tR[6]));
        }
    }

private:
    float fs = 48000.0f, k = 1.0f, s = 1.0f;
    Allpass inAp[4], modAp[2], ap2[2];
    DelayLine del1[2], del2[2];
    size_t d1[2] = {1, 1}, d2[2] = {1, 1};
    float modLen[2] = {1, 1}, excursion = 16.0f;
    float decay = 0.5f, dampC = 0.3f;
    float bwState = 0.0f, dampState[2] = {0, 0}, tankOut[2] = {0, 0};
    SineLfo lfo;
};

// ============================================ Spring ============================================
// Riverbero a molla. Una molla vera è un mezzo DISPERSIVO: sotto circa 4-5 kHz le frequenze basse viaggiano più
// piano delle alte, quindi un impulso non torna come un eco ma come un "chirp" discendente (il "boing" / "drip");
// ogni passaggio avanti e indietro lo allarga ancora. Il vecchio modello (due anelli da 33 e 40 ms con 16 allpass
// quasi senza dispersione) dava invece una fila di click netti ogni 33 ms: un delay, non una molla.
//
// Modello (guida d'onda con allpass dispersivi: Abel, Berners, Costello, Smith 2006; Välimäki, Parker, Abel 2010):
//   per ogni molla:  ingresso -> catena A -> ritardo A -> [USCITA = captatore] -> catena B -> ritardo B
//                    -> perdite (passa-basso + passa-alto) -> guadagno -> di nuovo all'ingresso.
//   Catena = N allpass del primo ordine "allungati" H(z) = (a + z^-K) / (1 + a z^-K) con a < 0: il ritardo di gruppo
//   vale K(1+|a|)/(1-|a|) campioni a bassa frequenza e scende a K(1-|a|)/(1+|a|) a fs/(2K) (K = 5: 4,8 kHz a 48 kHz,
//   la "frequenza di taglio" della dispersione). L'uscita è presa dopo un solo passaggio (l'altra estremità della
//   molla), il resto è la riflessione: il secondo arrivo ha attraversato la dispersione tre volte.
//   Quattro molle di lunghezza e dispersione diverse (a corsia, in parallelo, calcolate insieme):
//   L = molle 0 + 2, R = molle 1 + 3.
class SpringReverb {
public:
    static constexpr int kLanes = 4;      // molle
    static constexpr int kStages = 56;    // allpass per catena (due catene per molla)
    static constexpr int kStretch = 5;    // K: la dispersione arriva fino a fs/(2K)

    void prepare(float sampleRate) {
        fs = sampleRate;
        for (auto& l : delA) l.allocate(static_cast<size_t>(0.075f * fs));
        for (auto& l : delB) l.allocate(static_cast<size_t>(0.075f * fs));
        clear();
    }

    void clear() noexcept {
        for (auto& l : delA) l.clear();
        for (auto& l : delB) l.clear();
        std::memset(wA, 0, sizeof(wA)); std::memset(wB, 0, sizeof(wB));
        pos = 0;
        for (int l = 0; l < kLanes; ++l) { fb[l] = 0.0f; lp[l].clear(); hp[l].clear(); }
        inHp.clear(); inLp1.clear(); inLp2.clear();
    }

    void configure(float size01, float decay01, float damp01) noexcept {
        size01 = std::clamp(size01, 0.0f, 1.0f); decay01 = std::clamp(decay01, 0.0f, 1.0f); damp01 = std::clamp(damp01, 0.0f, 1.0f);
        const float scale = 0.8f + 0.45f * size01;                    // molla più lunga: transito e dispersione maggiori
        // il passa-alto e il passa-basso nell'anello accorciano il decadimento reale: compensati (misurati 0,6 / 2,0 / 3,5 s)
        const float rt60 = (0.8f + 3.2f * decay01) * (1.15f + 0.35f * decay01);
        static constexpr float kMs[kLanes] = {29.0f, 33.5f, 37.5f, 42.0f};          // tempo di transito ad alta frequenza
        static constexpr float kA[kLanes] = {-0.58f, -0.61f, -0.64f, -0.60f};      // dispersione (|a| maggiore = più chirp)
        const float aScale = 0.93f + 0.14f * size01;
        for (int l = 0; l < kLanes; ++l) {
            a[l] = std::clamp(kA[l] * aScale, -0.8f, -0.3f);
            const size_t len = std::max<size_t>(8, static_cast<size_t>(kMs[l] * scale * 0.001f * fs));
            lenA[l] = lenB[l] = len;
            // un giro = andata + ritorno (+ ~30 ms di dispersione sulle medie): perdita per giro per avere l'RT60 voluto
            const float round = 2.0f * kMs[l] * scale * 0.001f + 0.030f;
            g[l] = std::pow(10.0f, -3.0f * round / rt60);
            lp[l].setLowpass(6000.0f * std::exp2(-1.3f * damp01), fs);      // 6…2,4 kHz
            hp[l].setLowpass(180.0f, fs);                                   // i bassi si perdono a ogni giro
        }
        inHp.setLowpass(150.0f, fs);
        inLp1.setLowpass(5200.0f, fs); inLp2.setLowpass(5200.0f, fs);       // il trasduttore taglia sopra ~5 kHz
    }

    void process(const float* in, float* outL, float* outR, int n) noexcept {
        for (int i = 0; i < n; ++i) {
            const float x = 0.35f * inLp2.lp(inLp1.lp(inHp.hp(in[i])));
            float v[kLanes];
            for (int l = 0; l < kLanes; ++l) v[l] = x + fb[l];
            // catena A (andata): lo stato è lo stesso indice per tutti gli stadi (stesso allungamento)
            for (int k = 0; k < kStages; ++k) {
                float* w = wA[k][pos];
                for (int l = 0; l < kLanes; ++l) { const float y = a[l] * v[l] + w[l]; w[l] = v[l] - a[l] * y; v[l] = y; }
            }
            float tap[kLanes];
            for (int l = 0; l < kLanes; ++l) { delA[l].push(v[l]); tap[l] = delA[l].tap(lenA[l]); v[l] = tap[l]; }
            // catena B (ritorno dopo la riflessione)
            for (int k = 0; k < kStages; ++k) {
                float* w = wB[k][pos];
                for (int l = 0; l < kLanes; ++l) { const float y = a[l] * v[l] + w[l]; w[l] = v[l] - a[l] * y; v[l] = y; }
            }
            for (int l = 0; l < kLanes; ++l) {
                delB[l].push(v[l]);
                fb[l] = g[l] * hp[l].hp(lp[l].lp(delB[l].tap(lenB[l])));
            }
            pos = (pos + 1 == kStretch) ? 0 : pos + 1;
            outL[i] = tap[0] + tap[2];
            outR[i] = tap[1] + tap[3];
        }
    }

private:
    float fs = 48000.0f;
    float wA[kStages][kStretch][kLanes];
    float wB[kStages][kStretch][kLanes];
    int pos = 0;
    DelayLine delA[kLanes], delB[kLanes];
    size_t lenA[kLanes] = {8, 8, 8, 8}, lenB[kLanes] = {8, 8, 8, 8};
    OnePole lp[kLanes], hp[kLanes], inHp, inLp1, inLp2;
    float a[kLanes] = {-0.6f, -0.6f, -0.6f, -0.6f}, g[kLanes] = {0.5f, 0.5f, 0.5f, 0.5f}, fb[kLanes] = {0, 0, 0, 0};
};

// ===================================== contenitore con pre-delay =====================================
class ReverbSuite {
public:
    enum Type { kRoom = 0, kHall, kPlate, kSpring, kShimmer, kNumTypes };

    void prepare(float sampleRate, int maxBlock) {
        fs = sampleRate;
        pre.allocate(static_cast<size_t>(0.3f * fs));
        mono.assign(static_cast<size_t>(maxBlock), 0.0f);
        wl.assign(static_cast<size_t>(maxBlock), 0.0f);
        wr.assign(static_cast<size_t>(maxBlock), 0.0f);
        fdn.prepare(fs); plate.prepare(fs); spring.prepare(fs); shimmer.prepare(fs);
        lastType = -1; lastSize = lastDecay = lastDamp = -1.0f;
        level.reset(0.0f);
    }

    void clear() noexcept { pre.clear(); fdn.clear(); plate.clear(); spring.clear(); shimmer.clear(); }

    /// shimmerAmt, swellMs, interval, mod: solo per il tipo Shimmer (valori predefiniti = quelli dei parametri).
    void setParams(int type, float size, float decay, float damp, float predelayMs, float mix, float shimmerAmt,
                   float swellMs = 250.0f, int interval = 0, float mod = 0.3f) noexcept {
        type = std::clamp(type, 0, kNumTypes - 1);
        const bool typeChanged = type != lastType;
        if (type == kShimmer) shimmer.setControls(shimmerAmt, swellMs, interval, mod);
        if (typeChanged || size != lastSize || decay != lastDecay || damp != lastDamp) {
            switch (type) {
                case kRoom: fdn.configure(false, size, decay, damp); break;
                case kHall: fdn.configure(true, size, decay, damp); break;
                case kShimmer: shimmer.configure(size, decay, damp); break;
                case kPlate: plate.configure(size, decay, damp); break;
                case kSpring: spring.configure(size, decay, damp); break;
                default: break;
            }
            lastType = type; lastSize = size; lastDecay = decay; lastDamp = damp;
        }
        if (typeChanged) clear(); // dopo configure: le rampe interne partono già dai valori nuovi
        preLen = static_cast<size_t>(std::clamp(predelayMs, 0.0f, 250.0f) * 0.001f * fs) + 1;
        // normalizzazione di livello fra i tipi (misurata con rumore rosa, vedi tests)
        static constexpr float kNorm[kNumTypes] = {1.29f, 1.40f, 0.33f, 1.30f, 1.30f};
        level.setTarget(std::clamp(mix, 0.0f, 1.0f) * kNorm[type]);
    }

    /// Stereo in-place (dry + riverbero). feed0/feed1: rampa d'ingresso (code "trails" a effetto spento).
    void process(float* L, float* R, int n, float feed0, float feed1) noexcept {
        float* m = mono.data();
        const float inc = (feed1 - feed0) / static_cast<float>(n);
        float f = feed0;
        for (int i = 0; i < n; ++i) {
            f += inc;
            pre.push(0.5f * (L[i] + R[i]) * f);
            m[i] = pre.tap(preLen);
        }
        switch (lastType) {
            case kPlate: plate.process(m, wl.data(), wr.data(), n); break;
            case kSpring: spring.process(m, wl.data(), wr.data(), n); break;
            case kShimmer: shimmer.process(m, wl.data(), wr.data(), n); break;
            default: fdn.process(m, wl.data(), wr.data(), n); break;
        }
        const float g0 = level.current, g1 = level.target;
        const float gi = (g1 - g0) / static_cast<float>(n);
        float g = g0;
        for (int i = 0; i < n; ++i) { g += gi; L[i] += g * wl[i]; R[i] += g * wr[i]; }
        level.current = g1;
    }

private:
    float fs = 48000.0f;
    DelayLine pre;
    size_t preLen = 1;
    std::vector<float> mono, wl, wr;
    FdnReverb fdn;
    PlateReverb plate;
    SpringReverb spring;
    ShimmerReverb shimmer;
    GainRamp level;
    int lastType = -1;
    float lastSize = -1, lastDecay = -1, lastDamp = -1;
};

} // namespace dsp

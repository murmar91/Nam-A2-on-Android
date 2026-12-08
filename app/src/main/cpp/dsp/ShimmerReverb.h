// ShimmerReverb.h — riverbero shimmer "da pad": coda lunga, densa e morbida, con le ottave che nascono piano dentro
// la coda invece di sentirsi come un pitch shifter attaccato al riverbero.
//
// Il vecchio Shimmer (Hall FDN + pitch shifter a due testine sull'uscita, segnale trasposto saturato con tanh e
// re-iniettato uguale in tutte le linee) aveva tre difetti udibili:
//   - si sentivano le testine: finestre sin² su testine scorrelate danno un buco di -3 dB a ogni incrocio, cioè un
//     tremolio fisso a ~14 Hz, e un pettine fisso fra le due testine;
//   - l'attacco delle note tornava quasi subito un'ottava sopra: il pitch shifter leggeva le prime riflessioni, ancora
//     rade, e il risultato entrava uguale in tutte le linee (trasposizione "a eco", non dentro la coda);
//   - la tanh nel feedback sporcava la coda (intermodulazione) proprio quando lo shimmer era alto.
//
// Idee prese dalla documentazione pubblica dei riverberi "da pad":
//   - Valhalla (ValhallaShimmer, S. Costello): diffusori in cascata, coefficienti 0,5…0,62 = attacco che "sboccia";
//     modulazione casuale; passa-alto e passa-basso DENTRO il feedback; colore scuro contro l'aliasing dello shift.
//   - Eventide (Space / H9 Shimmer): due trasposizioni A e B nel feedback, il classico è "appena sopra e appena sotto
//     1200 cent"; la quantità di pitch nella coda ("Pitch Decay"); decadimento a bande nel percorso di feedback.
//   - Strymon (BigSky / NightSky): le voci sono create dal segnale già riverberato e si rigenerano nel nucleo; Bloom
//     (diffusione che cresce lentamente) e Swell (il riverbero cresce dietro la nota).
//
// Struttura:
//   ingresso → passa-alto 100 Hz / passa-basso → SWELL (rilevatore di transitori: l'attacco della pennata non entra
//   nel riverbero, la nota sì) → 4 diffusori + 2 diffusori "bloom" → rete di feedback a 8 linee:
//   lettura di Hermite modulata in modo casuale e lento (niente LFO periodico), un allpass dentro ogni linea,
//   decadimento a tre bande per linea (bassi più corti, acuti secondo Smorzamento, calibrati per ogni lunghezza),
//   matrice di Hadamard 8×8 (ortogonale: ogni linea va in tutte).
//   SHIMMER: in 4 delle 8 linee la banda sopra ~220 Hz viene in parte SOSTITUITA (non sommata) dalla sua versione
//   trasposta: y = basso + c·alto + s·shift(alto), con c² + s² = 1. Il pitch shifter conserva la potenza (guadagno
//   automatico lento) e la matrice è ortogonale: l'energia per giro non cresce mai. Lo shimmer quindi non allunga né
//   destabilizza la coda, non serve nessuna saturazione, e le ottave salgono giro dopo giro come nei riverberi a
//   "regen". Un limitatore lento sull'energia della rete resta solo come protezione (non interviene nell'uso normale).
//
// Pitch shifter (GrainShifter): 4 testine con finestre di Hann sfasate di 1/4: sia la somma delle ampiezze sia quella
// delle potenze sono costanti, quindi nessun tremolio a ritmo di grano né con note tenute né con code diffuse. Grani
// lunghi (90–130 ms, diversi per ogni voce: i ritmi di grano non coincidono mai) e, a ogni grano nuovo, il punto di
// partenza scelto per correlazione con la testina precedente ("deglitch", come gli Harmonizer Eventide): le note
// tenute restano lisce; nelle code diffuse la scelta resta di fatto casuale (niente pettine fisso).
#pragma once

#include <array>
#include <cstdint>
#include <vector>
#include "DspCommon.h"
#include "Equalizer.h"

namespace dsp {

/// Linea di ritardo con lettura frazionaria di Hermite (4 punti). Ritardo in campioni, >= 2.
struct FracLine {
    std::vector<float> buf;
    size_t mask = 0, w = 0;
    void allocate(size_t minLen) { const size_t s = nextPow2(minLen + 8); buf.assign(s, 0.0f); mask = s - 1; w = 0; }
    void clear() noexcept { std::fill(buf.begin(), buf.end(), 0.0f); w = 0; }
    inline void push(float x) noexcept { buf[w] = x; w = (w + 1) & mask; }
    /// valore scritto d campioni fa (d >= 1, intero)
    inline float at(size_t d) const noexcept { return buf[(w - d) & mask]; }
    inline float read(float d) const noexcept {
        const size_t di = static_cast<size_t>(d);
        const float t = d - static_cast<float>(di);
        const size_t i0 = (w - di) & mask;
        return hermite(buf[(i0 + 1) & mask], buf[i0], buf[(i0 - 1) & mask], buf[(i0 - 2) & mask], t);
    }
};

/// Pitch shifter granulare a 4 testine per il feedback dello shimmer (vedi l'intestazione del file).
class GrainShifter {
public:
    static constexpr int kHeads = 4;

    /// maxRatio: trasposizione massima che si userà (4 = +24 semitoni), maxGrainMs: grano più lungo.
    void prepare(float sampleRate, float maxRatio, float maxGrainMs, uint32_t seed) {
        fs = sampleRate;
        rs = std::max(1, static_cast<int>(fs / 24000.0f));          // passo delle correlazioni (2 a 48 kHz)
        jitMax = std::floor(0.008f * fs);                             // ricerca del punto di partenza: 8 ms
        corrStep = 5 * rs;                                            // kCorrLen punti: finestra di ~10 ms
        const float maxGrain = maxGrainMs * 0.001f * fs;
        const float span = std::max(maxRatio - 1.0f, 0.5f) * maxGrain;
        line.allocate(static_cast<size_t>(kBase + jitMax + span + kCorrLen * corrStep + 16));
        seed0 = seed;
        setGrain(100.0f);
        setRatio(2.0f);
        clear();
    }

    void setGrain(float ms) noexcept { grain = std::max(256.0f, ms * 0.001f * fs); inc = 1.0f / grain; }
    /// Applicato da ogni testina al grano successivo: nessun salto a metà grano.
    void setRatio(float r) noexcept { ratio = std::clamp(r, 0.25f, 4.01f); }

    void clear() noexcept {
        line.clear();
        rng.state = seed0;
        master = 0.0f;
        for (int k = 0; k < kHeads; ++k) {
            ph[k] = 0.25f * static_cast<float>(k);
            const float span = std::fabs(ratio - 1.0f) * grain;
            if (ratio >= 1.0f) { d0[k] = kBase + span; dd[k] = -span; } else { d0[k] = kBase; dd[k] = span; }
        }
        eIn = eOut = 0.0f; agc = 0.7f; agcCount = 0;
    }

    inline float process(float x) noexcept {
        line.push(x);
        float y = 0.0f;
        // una sola fase: le testine restano sfasate di 1/4 esatto anche dopo ore (somma delle finestre costante)
        master += inc;
        if (master >= 1.0f) master -= 1.0f;
        for (int k = 0; k < kHeads; ++k) {
            float p = master + 0.25f * static_cast<float>(k);
            if (p >= 1.0f) p -= 1.0f;
            const bool wrapped = p < ph[k];
            ph[k] = p;
            if (wrapped) startGrain(k);
            // finestra di Hann sin²(pi p) da tabella (interpolata)
            const float fi = p * static_cast<float>(kWin);
            const int wi = static_cast<int>(fi);
            const float wv = win()[wi] + (fi - static_cast<float>(wi)) * (win()[wi + 1] - win()[wi]);
            y += wv * line.read(d0[k] + dd[k] * p);
        }
        // guadagno automatico lento (~200 ms): la potenza d'uscita segue quella d'ingresso, qualunque sia la coerenza
        // fra le testine (testine in fase: somma delle ampiezze 2; scorrelate: somma delle potenze 1,5)
        eIn += aE * (x * x - eIn);
        eOut += aE * (y * y - eOut);
        if (++agcCount >= 16) {
            agcCount = 0;
            if (eIn > 1.0e-12f && eOut > 1.0e-12f) {
                const float target = std::clamp(std::sqrt(eIn / eOut), 0.4f, 1.0f);
                agc += 0.06f * (target - agc);
            }
        }
        return y * agc;
    }

    void setAgcTime(float ms) noexcept { aE = 1.0f - std::exp(-1.0f / (0.001f * ms * fs)); }

private:
    static constexpr float kBase = 3.0f;   // ritardo minimo (Hermite legge un campione più recente)
    static constexpr int kWin = 512;
    static constexpr int kCorrLen = 48;

    static const float* win() noexcept {
        static const std::array<float, kWin + 2> t = [] {
            std::array<float, kWin + 2> a{};
            for (int i = 0; i <= kWin + 1; ++i) { const double v = std::sin(3.14159265358979323846 * std::min(i, kWin) / kWin); a[i] = static_cast<float>(v * v); }
            return a;
        }();
        return t.data();
    }

    /// Nuovo grano per la testina k: trasposizione e punto di partenza (correlazione con la testina precedente).
    void startGrain(int k) noexcept {
        const float r = ratio;
        const float span = std::fabs(r - 1.0f) * grain;
        const float first = r >= 1.0f ? kBase + span : kBase;       // ritardo iniziale senza spostamento
        const int nb = (k + 1) & (kHeads - 1);                      // la testina partita un quarto di grano fa
        const float dn = d0[nb] + dd[nb] * ph[nb];
        const size_t dnI = static_cast<size_t>(dn + 0.5f);
        float ref[kCorrLen];                                         // ciò che sta leggendo la testina vicina
        float energy = 0.0f;
        for (int m = 0; m < kCorrLen; ++m) { ref[m] = line.at(dnI + static_cast<size_t>(m * corrStep)); energy += ref[m] * ref[m]; }
        auto corr = [&](int j) noexcept {
            const size_t dI = static_cast<size_t>(first + static_cast<float>(j) + 0.5f);
            float acc = 0.0f;
            for (int m = 0; m < kCorrLen; ++m) acc += ref[m] * line.at(dI + static_cast<size_t>(m * corrStep));
            return acc;
        };
        // ricerca grossolana (ogni 4·rs campioni) e poi fine attorno al migliore (ogni campione a 48 kHz)
        const int jMax = static_cast<int>(jitMax), coarse = 4 * rs, fine = std::max(1, rs / 2);
        int bestJ = 0;
        float best = -1.0e30f;
        for (int j = 0; j <= jMax; j += coarse) { const float a = corr(j); if (a > best) { best = a; bestJ = j; } }
        const int lo = std::max(0, bestJ - coarse + fine), hi = std::min(jMax, bestJ + coarse - fine);
        for (int j = lo; j <= hi; j += fine) { const float a = corr(j); if (a > best) { best = a; bestJ = j; } }
        float start = static_cast<float>(bestJ);
        // silenzio o materiale senza periodicità: un punto a caso (nessun pettine fisso fra i grani)
        if (energy < 1.0e-14f || best < 0.05f * energy) start = std::floor((0.5f + 0.5f * rng.next()) * jitMax);
        d0[k] = first + start;
        dd[k] = r >= 1.0f ? -span : span;
    }

    float fs = 48000.0f, grain = 4800.0f, inc = 1.0f / 4800.0f, ratio = 2.0f, jitMax = 384.0f, master = 0.0f;
    int rs = 2, corrStep = 10;
    FracLine line;
    float ph[kHeads] = {}, d0[kHeads] = {}, dd[kHeads] = {};
    float eIn = 0.0f, eOut = 0.0f, agc = 0.7f, aE = 1.0e-4f;
    int agcCount = 0;
    uint32_t seed0 = 1;
    Noise rng;
};

/// Shimmer "da pad" (vedi l'intestazione del file). Ingresso mono, uscita stereo.
class ShimmerReverb {
public:
    static constexpr int N = 8;
    static constexpr int kShift = 4;            // linee con pitch shifter
    static constexpr int kNumIntervals = 4;     // 0 ottava · 1 ottava + quinta · 2 due ottave · 3 ottava su e giù

    void prepare(float sampleRate) {
        fs = sampleRate;
        const size_t maxLine = static_cast<size_t>((kLineMs[N - 1] * kMaxScale + 2.5f) * 0.001f * fs) + 8;
        for (auto& l : lines) l.allocate(maxLine);
        for (int i = 0; i < N; ++i) { inner[i].allocate(static_cast<size_t>(kInnerMs[i] * 0.001f * fs) + 4); inner[i].len = static_cast<size_t>(kInnerMs[i] * 0.001f * fs); inner[i].g = 0.5f; }
        for (int i = 0; i < 4; ++i) { diff[i].allocate(static_cast<size_t>(kDiffMs[i] * 0.001f * fs) + 4); diff[i].len = static_cast<size_t>(kDiffMs[i] * 0.001f * fs); diff[i].g = kDiffG[i]; }
        for (int i = 0; i < 2; ++i) { bloom[i].allocate(static_cast<size_t>(kBloomMs[i] * 0.001f * fs) + 4); bloom[i].len = static_cast<size_t>(kBloomMs[i] * 0.001f * fs); }
        for (int j = 0; j < kShift; ++j) {
            float maxRatio = 1.0f;   // la memoria di ogni voce basta per la trasposizione più alta che può avere
            for (const auto& iv : kCents) maxRatio = std::max(maxRatio, std::exp2(std::fabs(iv[j]) / 1200.0f));
            shifter[j].prepare(fs, maxRatio, kGrainMs[j], 0x9E3779B9u * static_cast<uint32_t>(j + 1));
            shifter[j].setGrain(kGrainMs[j]);
            shifter[j].setAgcTime(200.0f);
        }
        split.fill(OnePole{}); preLp.fill(OnePole{});
        for (auto& s : split) s.setLowpass(220.0f, fs);
        inHp.setLowpass(100.0f, fs);
        aSplitLo = std::exp(-2.0f * kPi * 250.0f / fs);
        relEnv = std::exp(-1.0f / (0.25f * fs));
        aPw = 1.0f - std::exp(-1.0f / (0.010f * fs));
        gsSmooth = std::exp(-1.0f / (0.006f * fs));
        govA = 1.0f - std::exp(-1.0f / (0.05f * fs));
        for (int i = 0; i < N; ++i) modInc[i] = kModRate[i] / fs;
        configure(0.5f, 0.5f, 0.5f);
        setControls(0.5f, 250.0f, 0, 0.3f);
        clear();
    }

    void clear() noexcept {
        for (auto& l : lines) l.clear();
        for (auto& a : inner) a.clear();
        for (auto& a : diff) a.clear();
        for (auto& a : bloom) a.clear();
        for (auto& s : shifter) s.clear();
        for (int i = 0; i < N; ++i) { zHf[i] = 0.0f; zLo[i] = 0.0f; }
        for (auto& s : split) s.clear();
        for (auto& s : preLp) s.clear();
        for (auto& b : postLp) b.clear();
        inHp.clear(); inLp.clear();
        envF = envS = pw = 0.0f; gs = 1.0f; gov = 1.0f; govE = 0.0f;
        modRng.state = 0x2545F491u;
        for (int i = 0; i < N; ++i) { mA[i] = 0.0f; mB[i] = 0.0f; mT[i] = 0.0f; }
        // nessuna rampa dopo una pulizia: i valori correnti sono già quelli voluti
        cur = tgt;
        for (int i = 0; i < N; ++i) lenCur[i] = lenTgt[i];
    }

    /// Size / Decay / Smorzamento (come gli altri riverberi).
    void configure(float size01, float decay01, float damp01) noexcept {
        size01 = std::clamp(size01, 0.0f, 1.0f); decay01 = std::clamp(decay01, 0.0f, 1.0f); damp01 = std::clamp(damp01, 0.0f, 1.0f);
        const float scale = 0.55f + (kMaxScale - 0.55f) * size01;
        // 2…30 s (50 % ≈ 7 s, 75 % ≈ 16 s): code da pad. Il vecchio shimmer sommava energia nel feedback e la sua coda
        // durava ~2 volte il Decay nominale; qui la durata è esattamente quella scelta, quindi la scala è più lunga.
        rt60 = 2.0f + 28.0f * decay01 * decay01 * std::sqrt(decay01);
        // acuti: mensola con angolo fc (6 → 1,7 kHz) e durata degli acuti = RT·hfRatio (50 % → 12 %), come i "High Cut"
        // nel feedback dei riverberi da pad: la coda si scurisce mentre decade, le ottave che salgono non friggono
        const float hfRatio = 0.5f * std::exp2(-2.0f * damp01);
        const float loRatio = 0.65f;                                       // i bassi durano meno: niente rimbombo nei pad
        aShelf = std::exp(-2.0f * kPi * 6000.0f * std::exp2(-1.8f * damp01) / fs);
        float avg = 0.0f;
        for (int i = 0; i < N; ++i) {
            lenTgt[i] = kLineMs[i] * scale * 0.001f * fs;
            const float loop = lenTgt[i] + static_cast<float>(inner[i].len);   // l'allpass aggiunge in media il suo ritardo
            avg += loop;
            const float g = std::pow(10.0f, -3.0f * loop / (rt60 * fs));
            const float gHf = std::pow(10.0f, -3.0f * loop / (rt60 * hfRatio * fs));
            const float gLo = std::pow(10.0f, -3.0f * loop / (rt60 * loRatio * fs));
            tgt.g[i] = g;
            tgt.b[i] = gHf;                                                  // guadagno per giro sopra l'angolo della mensola
            tgt.kLo[i] = 1.0f - gLo / g;
        }
        loopAvg = avg / static_cast<float>(N);
        inLp.setLowpass(10000.0f * std::exp2(-1.0f * damp01), fs);
        for (int j = 0; j < kShift; ++j) postLp[j].design(Biquad::Type::LowPass, fs, 9500.0f * std::exp2(-1.4f * damp01), 0.0f, 0.707f);
        damp = damp01;
        updateShimmerGain();
        updateIntervals();
    }

    /// Shimmer 0…1, Swell in ms (0 = attacco naturale), intervallo 0…3, modulazione 0…1.
    void setControls(float shimmer01, float swellMs, int interval, float mod01) noexcept {
        shimmer01 = std::clamp(shimmer01, 0.0f, 1.0f);
        swellMs = std::clamp(swellMs, 0.0f, 2000.0f);
        interval = std::clamp(interval, 0, kNumIntervals - 1);
        mod01 = std::clamp(mod01, 0.0f, 1.0f);
        if (shimmer01 != lastShimmer) { lastShimmer = shimmer01; updateShimmerGain(); }
        if (interval != lastInterval) { lastInterval = interval; updateIntervals(); }
        if (swellMs != lastSwell) {
            lastSwell = swellMs;
            swellOn = swellMs > 0.5f;
            // con la zona morta il guadagno arriva a 1 quando l'inviluppo lento è a metà: costante = Swell / ln 2
            attEnv = swellOn ? std::exp(-1.0f / (0.001f * 1.4427f * swellMs * fs)) : 0.0f;
            tgt.bloomG = 0.5f + 0.15f * std::min(1.0f, swellMs / 700.0f);    // swell lungo: la diffusione "sboccia" di più
        }
        // escursione del ritardo 0…2·mod: fino a 2 ms (circa ±7 cent a Modulazione 100 %)
        if (mod01 != lastMod) { lastMod = mod01; tgt.mod = (0.05f + 0.95f * mod01) * 0.001f * fs; }
    }

    void process(const float* in, float* outL, float* outR, int n) noexcept {
        if (n <= 0) return;
        // parametri: rampa per blocco (~50 ms); lunghezze delle linee: rampa per campione (~250 ms, "glide" senza click)
        const float a = 1.0f - std::exp(-static_cast<float>(n) / (0.05f * fs));
        const float aL = 1.0f - std::exp(-static_cast<float>(n) / (0.25f * fs));
        for (int i = 0; i < N; ++i) {
            cur.g[i] += a * (tgt.g[i] - cur.g[i]);
            cur.b[i] += a * (tgt.b[i] - cur.b[i]);
            cur.kLo[i] += a * (tgt.kLo[i] - cur.kLo[i]);
        }
        cur.s += a * (tgt.s - cur.s);
        cur.mod += a * (tgt.mod - cur.mod);
        cur.bloomG += a * (tgt.bloomG - cur.bloomG);
        const float c = std::sqrt(std::max(0.0f, 1.0f - cur.s * cur.s));
        const float s = cur.s;
        float lenStep[N];
        for (int i = 0; i < N; ++i) {
            const float next = lenCur[i] + aL * (lenTgt[i] - lenCur[i]);
            lenStep[i] = (next - lenCur[i]) / static_cast<float>(n);
        }
        bloom[0].g = bloom[1].g = cur.bloomG;
        const float depth = cur.mod;

        static constexpr float kIn[N] = {1, 1, -1, 1, -1, -1, 1, -1};
        static constexpr float kL[N] = {1, -1, 1, 1, -1, 1, -1, -1};
        static constexpr float kR[N] = {1, 1, 1, -1, 1, -1, -1, -1};
        static constexpr int kShiftLine[kShift] = {1, 3, 5, 7};
        constexpr float kNorm8 = 0.35355339f; // 1/sqrt(8)

        for (int t = 0; t < n; ++t) {
            // ---- ingresso: banda, swell, diffusione ----
            float x = inHp.hp(in[t]);
            x = inLp.lp(x);
            if (swellOn) {
                // potenza media (10 ms), poi due inviluppi: veloce (sale subito) e lento (sale col tempo di Swell), stessi
                // rilasci. Il rapporto abbassa l'attacco della nota e lascia passare la parte tenuta. Zona morta di 3 dB:
                // i battimenti fra le note di un accordo (pochi dB) non abbassano nulla, una pennata (10–20 dB sopra la
                // nota) sì; a regime il guadagno vale 1 anche con suoni ricchi o rumorosi.
                pw += aPw * (x * x - pw);
                envF = pw > envF ? pw : pw + relEnv * (envF - pw);
                envS = pw > envS ? pw + attEnv * (envS - pw) : pw + relEnv * (envS - pw);
                const float gt = std::sqrt(std::min(1.0f, 2.0f * envS / (envF + 1.0e-12f)));
                gs = gt + gsSmooth * (gs - gt);
                x *= gs;
            }
            for (auto& d : diff) x = d.process(x);
            for (auto& b : bloom) x = b.process(x);

            // ---- rete: letture modulate ----
            float y[N];
            float yOutL = 0.0f, yOutR = 0.0f, energy = 0.0f;
            for (int i = 0; i < N; ++i) {
                // modulazione casuale lenta: punti a caso raccordati con smoothstep (derivata continua)
                mT[i] += modInc[i];
                if (mT[i] >= 1.0f) { mT[i] -= 1.0f; mA[i] = mB[i]; mB[i] = modRng.next(); }
                const float u = mT[i] * mT[i] * (3.0f - 2.0f * mT[i]);
                const float m = mA[i] + (mB[i] - mA[i]) * u;
                lenCur[i] += lenStep[i];
                const float d = std::max(4.0f, lenCur[i] + depth * (1.0f + m));
                float v = lines[i].read(d);
                v = inner[i].process(v);
                // decadimento a tre bande (filtri complementari del primo ordine: |H| <= g, sempre stabile):
                // sotto 250 Hz g·(1-kLo), in mezzo g, sopra l'angolo della mensola gHf
                zHf[i] = v + aShelf * (zHf[i] - v);
                zLo[i] = zHf[i] + aSplitLo * (zLo[i] - zHf[i]);
                const float yi = cur.g[i] * (zHf[i] - cur.kLo[i] * zLo[i]) + cur.b[i] * (v - zHf[i]);
                y[i] = yi;
                yOutL += kL[i] * yi;
                yOutR += kR[i] * yi;
                energy += yi * yi;
            }
            outL[t] = yOutL * kNorm8;
            outR[t] = yOutR * kNorm8;

            // ---- shimmer: una parte della banda alta di 4 linee sostituita dalla sua trasposizione ----
            //      (gli shifter girano sempre: riaccendendo lo shimmer non esce materiale vecchio)
            for (int j = 0; j < kShift; ++j) {
                const int i = kShiftLine[j];
                const float hi = y[i] - split[j].lp(y[i]);
                const float sh = postLp[j].tick(shifter[j].process(preLp[j].lp(hi)));
                y[i] += (c - 1.0f) * hi + s * sh;
            }

            // ---- protezione: limitatore lento sull'energia della rete (fuori dall'uso normale) ----
            govE += govA * (energy - govE);
            const float gGov = govE > kGovThr ? std::sqrt(kGovThr / govE) : 1.0f;
            gov += 0.002f * (gGov - gov);

            // ---- matrice di Hadamard 8x8 (ortogonale) + ingresso ----
            hadamard8(y);
            const float inj = x * kNorm8;
            for (int i = 0; i < N; ++i) lines[i].push(y[i] * kNorm8 * gov + kIn[i] * inj);
        }
    }

private:
    static constexpr float kMaxScale = 1.5f;
    static constexpr float kLineMs[N] = {37.3f, 42.9f, 49.1f, 55.7f, 63.1f, 71.3f, 80.9f, 91.7f};
    static constexpr float kInnerMs[N] = {3.3f, 4.7f, 5.9f, 7.3f, 8.1f, 9.7f, 11.3f, 12.9f};
    static constexpr float kDiffMs[4] = {2.3f, 3.7f, 5.9f, 8.9f};
    static constexpr float kDiffG[4] = {0.72f, 0.72f, 0.64f, 0.64f};
    static constexpr float kBloomMs[2] = {14.3f, 21.7f};
    static constexpr float kGrainMs[kShift] = {97.0f, 113.0f, 89.0f, 127.0f};
    static constexpr float kModRate[N] = {1.41f, 1.13f, 1.87f, 0.97f, 1.61f, 1.29f, 2.03f, 1.07f}; // punti al secondo
    static constexpr float kGovThr = 8.0f * 4.0f;   // ~6 dB sopra il massimo misurato con rumore forte e Decay 100 %

    /// Trasposizioni (cent) delle 4 voci per ogni intervallo: A sulle linee 1 e 5, B sulle linee 3 e 7. Le voci
    /// gemelle stanno appena sopra e appena sotto l'intervallo (Eventide: "just above and below 1200c"), ma solo di
    /// 1 cent: le voci non restano mai in fase fra loro, e il battimento (< 2 Hz anche a 3 kHz) non si sente come
    /// tremolio. Il movimento "chorus" lo dà la Modulazione, regolabile (misurato: ±3 cent raddoppiavano il tremolio
    /// dell'inviluppo sopra 1 kHz).
    static constexpr float kCents[kNumIntervals][kShift] = {
        {1199.0f, 1201.0f, 1200.5f, 1199.5f},       // ottava
        {1199.0f, 1901.0f, 1201.0f, 1899.0f},       // ottava + quinta
        {1199.0f, 2401.0f, 1201.0f, 2399.0f},       // due ottave
        {1199.0f, -1199.0f, 1201.0f, -1201.0f},     // ottava sopra e sotto (organo)
    };

    struct Smoothed {
        float g[N] = {}, b[N] = {}, kLo[N] = {};
        float s = 0.0f, mod = 0.0f, bloomG = 0.5f;
    };

    void updateShimmerGain() noexcept {
        // Quantità = quante volte al secondo, in media, l'energia della coda passa dal pitch shifter (0…1,6 /s:
        // a 50 % circa 0,2 /s, cioè l'ottava cresce piano dentro la coda). Per giro della rete (loopAvg campioni) la
        // frazione trasposta è q; le linee con shifter sono 4 su 8: s² = 2q.
        const float a = std::max(0.0f, lastShimmer);
        const float perSec = 1.6f * a * a * a;
        const float q = 1.0f - std::exp(-perSec * loopAvg / fs);
        tgt.s = std::sqrt(std::min(0.9f, 2.0f * q));
    }

    void updateIntervals() noexcept {
        for (int j = 0; j < kShift; ++j) {
            const float r = std::exp2(kCents[std::max(0, lastInterval)][j] / 1200.0f);
            shifter[j].setRatio(r);
            // prima dello shift: niente contenuto oltre ~0,2 fs/r (eviterebbe l'aliasing dopo la trasposizione)
            preLp[j].setLowpass(std::min(7000.0f * std::exp2(-0.8f * damp), 0.2f * fs / std::max(1.0f, r)), fs);
        }
    }

    static inline void hadamard8(float* v) noexcept {
        for (int h = 1; h < N; h <<= 1)
            for (int i = 0; i < N; i += 2 * h)
                for (int j = i; j < i + h; ++j) { const float p = v[j], q = v[j + h]; v[j] = p + q; v[j + h] = p - q; }
    }

    /// Allpass di Schroeder (stessa forma di Reverb.h, coefficiente modificabile a caldo).
    struct Ap {
        std::vector<float> buf; size_t mask = 0, w = 0, len = 1; float g = 0.5f;
        void allocate(size_t minLen) { const size_t s = nextPow2(minLen + 4); buf.assign(s, 0.0f); mask = s - 1; w = 0; }
        void clear() noexcept { std::fill(buf.begin(), buf.end(), 0.0f); w = 0; }
        inline float process(float x) noexcept {
            const float d = buf[(w - len) & mask];
            const float v = x - g * d;
            buf[w] = v; w = (w + 1) & mask;
            return d + g * v;
        }
    };

    float fs = 48000.0f;
    std::array<FracLine, N> lines;
    std::array<Ap, N> inner;
    std::array<Ap, 4> diff;
    std::array<Ap, 2> bloom;
    std::array<GrainShifter, kShift> shifter;
    std::array<OnePole, kShift> split, preLp;
    std::array<Biquad, kShift> postLp;
    OnePole inHp, inLp;
    float zHf[N] = {}, zLo[N] = {};
    float aSplitLo = 0.97f, aShelf = 0.5f;
    float lenTgt[N] = {}, lenCur[N] = {};
    Smoothed tgt, cur;
    float rt60 = 5.0f, loopAvg = 3000.0f, damp = 0.5f;
    // swell
    bool swellOn = true;
    float pw = 0.0f, aPw = 0.0f, envF = 0.0f, envS = 0.0f, gs = 1.0f, attEnv = 0.0f, relEnv = 0.0f, gsSmooth = 0.0f;
    // protezione
    float gov = 1.0f, govE = 0.0f, govA = 0.0f;
    // modulazione
    Noise modRng;
    float mA[N] = {}, mB[N] = {}, mT[N] = {}, modInc[N] = {};
    // ultimi controlli
    float lastShimmer = -1.0f, lastSwell = -1.0f, lastMod = -1.0f;
    int lastInterval = -1;
};

} // namespace dsp

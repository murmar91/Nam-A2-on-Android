// PolyOctave.h — generatore d'ottave polifonico a banco di filtri (modo «Poly» del blocco Pitch).
//
// È la tecnica dei generatori d'ottava polifonici a bassa latenza (ERB-PS2: E. Thuillier, O. Lähdeoja, V. Välimäki,
// «Real-time polyphonic octave doubling for the guitar», 2016). Niente grani né finestre:
//  1. il segnale, decimato a ~11–12 kHz, passa da un banco di ~80 passa-banda complessi molto sovrapposti (36 Hz…~2,4 kHz,
//     più stretti in basso): ogni banda isola una parziale e ne dà ampiezza e fase istantanee (segnale analitico);
//  2. in ogni banda si moltiplica la fase (×2 = +1 ottava, ×4 = +2) o la si divide (÷2 = −1, ÷4 = −2) lasciando
//     l'ampiezza com'è, e le bande si sommano. Ogni parziale si sposta per conto suo, quindi gli accordi funzionano; la
//     latenza è quella dei filtri: le ottave sotto arrivano a −6 dB in 6–13 ms, quelle sopra in 14–29 ms (note acute → gravi);
//  3. dividere la fase vuol dire scegliere fra due radici (quattro per −2). Ogni banda segue la propria (cambia segno a
//     ogni giro di fase) e le bande ai lati di una parziale si agganciano a quella più forte: una parziale vista da più
//     bande si somma invece di cancellarsi a caso (senza l'aggancio il livello delle ottave sotto cambia da nota a nota);
//  4. come nel POG2: Detune sulle voci sopra (spostamento di frequenza proporzionale in ogni banda), Attack polifonico
//     (ogni banda entra piano per conto suo), passa-basso risonante con Q, e il pulito che può passare da Attack e Filter.
//
// Costo: ~80 bande a ~12 kHz, cicli senza salti sui vettori delle bande (il compilatore li vettorizza), nessuna
// allocazione dopo prepare(). Uscita identica con blocchi di qualunque dimensione.
#pragma once

#include <array>
#include <complex>
#include <vector>
#include "DspCommon.h"

namespace dsp {

class PolyOctave {
public:
    static constexpr int kMaxBands = 128;
    static constexpr double kPiD = 3.14159265358979323846;
    static constexpr int kLockEvery = 2;   // aggancio dei segni ogni 2 campioni decimati (~6 kHz)

    /// Disposizione del banco: fissa nell'app, i test la variano.
    struct Config {
        float fLo = 36.0f;                 // centro della banda più bassa (Hz)
        float fHi = 2400.0f;               // centro più alto (limitato anche a 0,205 × la frequenza decimata)
        float spacingA = 13.0f;            // distanza fra due centri: a + b·f (Hz): ~14 Hz in basso, ~50 Hz a 2,4 kHz
        float spacingB = 0.0165f;
        float overlap = 2.0f;              // larghezza (−3 dB) / distanza fra i centri: 2 = risposta piatta
        bool lock = true;                  // aggancio dei segni delle ottave sotto fra bande vicine
        float sameFrac = 0.12f;            // «stessa parziale» se le frequenze istantanee distano meno di questo × la distanza
    };

    struct Settings {
        float dry = 1.0f, m2 = 0.0f, m1 = 0.0f, p1 = 0.0f, p2 = 0.0f; // livelli lineari 0…1
        float detuneCents = 0.0f;          // sulle voci +1 e +2 (come nel POG2), −100…100
        float attack01 = 0.0f;             // le voci entrano piano a ogni nota, banda per banda: 10 ms … ~1,2 s
        float filter01 = 1.0f;             // passa-basso risonante sulle voci: 250 Hz…16 kHz, 1 = escluso
        float q01 = 0.0f;                  // risonanza: Q 0,71 … 5,7
        int dryFx = 0;                     // il pulito passa da: 0 niente · 1 Attack · 2 Filter · 3 Attack e Filter
    };

    enum DryFx { kDryClean = 0, kDryAttack = 1, kDryFilter = 2, kDryBoth = 3 };

    void prepare(float sampleRate) { prepare(sampleRate, Config{}); }

    void prepare(float sampleRate, const Config& c) {
        fs = sampleRate;
        cfg = c;
        D = std::max(1, static_cast<int>(std::lround(fs / 12000.0f)));
        fsd = fs / static_cast<float>(D);
        // decimazione e interpolazione: FIR a fase lineare (sinc con finestra di Kaiser), polifase
        if (D > 1) {
            designLowpass(hDec, 8 * D, 0.5 / D, 7.0, 1.0);
            designLowpass(hInt, 18 * D, 0.5 / D, 7.0, static_cast<double>(D));
        } else {
            hDec.assign(1, 1.0f);
            hInt.assign(1, 1.0f);
        }
        nDec = static_cast<int>(hDec.size());
        nTap = static_cast<int>(hInt.size()) / D;        // prese per fase
        hPoly.assign(static_cast<size_t>(D) * nTap, 0.0f);
        for (int p = 0; p < D; ++p)
            for (int j = 0; j < nTap; ++j) hPoly[static_cast<size_t>(p) * nTap + j] = hInt[static_cast<size_t>(p + j * D)];
        decBuf.assign(static_cast<size_t>(2 * nDec), 0.0f);
        intBuf.assign(static_cast<size_t>(2 * nTap), 0.0f);
        designBank();
        // costanti di tempo
        levelCoef = 1.0f - std::exp(-1.0f / (0.005f * fsd));
        dryCoef = 1.0f - std::exp(-1.0f / (0.005f * fs));
        slewCoef = 1.0f - std::exp(-1.0f / (0.0015f * fsd));
        relCoef = 1.0f - std::exp(-1.0f / (0.015f * fsd));
        envAtk = 1.0f - std::exp(-1.0f / (0.001f * fs));
        envRel = 1.0f - std::exp(-1.0f / (0.030f * fs));
        dryRel = 1.0f - std::exp(-1.0f / (0.020f * fs));
        // passa-alto 20 Hz sulle voci (le ottave sotto delle note gravi scendono sotto l'udibile: solo energia sprecata)
        hpB = rbjHighpass(20.0, fsd);
        lastDetune = 1.0e9f;
        lastFilter = lastQ = -1.0f;
        clear();
        set(Settings{});
        snap();
    }

    void clear() noexcept {
        std::fill(decBuf.begin(), decBuf.end(), 0.0f);
        std::fill(intBuf.begin(), intBuf.end(), 0.0f);
        dw = 0; iw = 0; phase = 0; lockCount = 0;
        for (int k = 0; k < kMaxBands; ++k) {
            s1r[k] = s1i[k] = s2r[k] = s2i[k] = 0.0f;
            zr[k] = zi[k] = vr[k] = vi[k] = 0.0f;
            zip[k] = 0.0f; h1ip[k] = 0.0f; sg1[k] = 1.0f; sg2[k] = 1.0f;
            l1[k] = 1.0f; l2r[k] = 1.0f; l2i[k] = 0.0f; g1[k] = 1.0f; g2r[k] = 1.0f; g2i[k] = 0.0f;
            env[k] = 0.0f; rotr[k] = 1.0f; roti[k] = 0.0f;
            mag[k] = 0.0f; h1r[k] = 1.0f; h1i[k] = 0.0f; h2r[k] = 1.0f; h2i[k] = 0.0f;
        }
        hp1 = hp2 = 0.0f;
        wf1 = wf2 = df1 = df2 = 0.0f;
        fast = slow = 0.0f;
    }

    void set(const Settings& in) noexcept {
        tgt[0] = std::clamp(in.m2, 0.0f, 1.0f) * normDn2;
        tgt[1] = std::clamp(in.m1, 0.0f, 1.0f) * normDn1;
        tgt[2] = std::clamp(in.p1, 0.0f, 1.0f) * normUp1;
        tgt[3] = std::clamp(in.p2, 0.0f, 1.0f) * normUp2;
        dryTgt = std::clamp(in.dry, 0.0f, 1.0f);
        const int fx = std::clamp(in.dryFx, 0, 3);
        dryAtkTgt = (fx == kDryAttack || fx == kDryBoth) ? 1.0f : 0.0f;
        dryFiltTgt = (fx == kDryFilter || fx == kDryBoth) ? 1.0f : 0.0f;
        // Attack: da 10 ms a ~1,2 s (curva quadratica, come negli altri modi)
        const float a = std::clamp(in.attack01, 0.0f, 1.0f);
        useAttack = a > 0.01f;
        atkCoef = 1.0f - std::exp(-1.0f / ((0.010f + 1.2f * a * a) * fsd));
        dryAtkCoef = 1.0f - std::exp(-1.0f / ((0.010f + 1.2f * a * a) * fs));
        // Detune: spostamento proporzionale alla frequenza di ogni banda (+1 → 2·f·δ, +2 → 4·f·δ)
        const float cents = std::clamp(in.detuneCents, -100.0f, 100.0f);
        if (cents != lastDetune) {
            lastDetune = cents;
            useDetune = std::fabs(cents) > 0.05f;
            const double delta = useDetune ? std::exp2(cents / 1200.0) - 1.0 : 0.0;
            // ogni banda ruota alla velocità giusta per il suo centro; le bande che vedono la stessa parziale seguono
            // poi la rotazione del picco (lockBands), così l'intera parziale si sposta di 2·f·δ
            for (int k = 0; k < nb; ++k) {
                const double w = 2.0 * kPiD * 2.0 * center[k] * delta / fsd;
                stepr[k] = static_cast<float>(std::cos(w));
                stepi[k] = static_cast<float>(std::sin(w));
            }
            for (int k = 0; k < nb; ++k) { rotr[k] = 1.0f; roti[k] = 0.0f; }   // ripartono insieme: restano in fase
        }
        // Filter: passa-basso a variabile di stato (TPT) a 2 poli con Q, 250 Hz…16 kHz; manopola al massimo = escluso
        const float f = std::clamp(in.filter01, 0.0f, 1.0f), q = std::clamp(in.q01, 0.0f, 1.0f);
        useFilter = f < 0.99f;
        if (f != lastFilter || q != lastQ) {
            lastFilter = f; lastQ = q;
            const float fc = std::min(250.0f * std::exp2(6.0f * f), 0.45f * fs);
            const float Q = 0.7071f * std::pow(8.0f, q);
            const float g = std::tan(kPi * fc / fs), k = 1.0f / Q;
            sa1 = 1.0f / (1.0f + g * (g + k)); sa2 = g * sa1; sa3 = g * sa2;
            filtGain = std::pow(0.7071f / Q, 0.35f);   // a Q alto il picco sale meno del Q (−6 dB nel passante al massimo)
        }
    }

    void process(float* x, int n) noexcept {
        for (int i = 0; i < n; ++i) {
            const float in = x[i];
            // ---- voci trasposte: decimazione → banco → interpolazione ----
            float wet;
            if (D == 1) {
                wet = bankStep(in);
            } else {
                decBuf[static_cast<size_t>(dw)] = in;
                decBuf[static_cast<size_t>(dw + nDec)] = in;
                dw = (dw + 1 == nDec) ? 0 : dw + 1;
                if (phase == 0) {
                    const float* b = decBuf.data() + dw;                // ultimi nDec campioni, dal più vecchio
                    float acc = 0.0f;
                    for (int j = 0; j < nDec; ++j) acc += hDec[static_cast<size_t>(j)] * b[j];
                    const float wd = bankStep(acc);
                    intBuf[static_cast<size_t>(iw)] = wd;
                    intBuf[static_cast<size_t>(iw + nTap)] = wd;
                    iw = (iw + 1 == nTap) ? 0 : iw + 1;
                }
                const float* b = intBuf.data() + iw;                    // dal più vecchio al più recente
                const float* h = hPoly.data() + static_cast<size_t>(phase) * nTap;
                float acc = 0.0f;
                for (int j = 0; j < nTap; ++j) acc += h[j] * b[nTap - 1 - j];
                wet = acc;
                phase = (phase + 1 == D) ? 0 : phase + 1;
            }
            // ---- filtro sulle voci ----
            if (useFilter) wet = svf(wet, wf1, wf2) * filtGain;
            // ---- pulito: Attack (inviluppo largo) e Filter se scelti ----
            dryLv += dryCoef * (dryTgt - dryLv);
            dryAtk += dryCoef * (dryAtkTgt - dryAtk);
            dryFilt += dryCoef * (dryFiltTgt - dryFilt);
            float d = in;
            if (dryAtk > 1.0e-4f && useAttack) {
                const float a = std::fabs(in);
                fast += (a > fast ? envAtk : envRel) * (a - fast);
                slow += (fast > slow ? dryAtkCoef : dryRel) * (fast - slow);
                const float g = fast > 1.0e-5f ? std::min(1.0f, slow / fast) : 1.0f;
                d *= 1.0f + dryAtk * (g - 1.0f);
            }
            if (dryFilt > 1.0e-4f || useFilter) {
                const float df = svf(d, df1, df2) * filtGain;          // gira sempre col filtro acceso: niente salti
                if (dryFilt > 1.0e-4f && useFilter) d += dryFilt * (df - d);
            }
            x[i] = dryLv * d + wet;
        }
    }

    // ---- per i test e per la documentazione ----
    int bands() const noexcept { return nb; }
    int decimation() const noexcept { return D; }
    float centerHz(int k) const noexcept { return center[k]; }
    float bandwidthHz(int k) const noexcept { return width[k]; }
    /// Ritardo di gruppo (ms) della banda k al suo centro, decimazione e interpolazione comprese.
    double bandDelayMs(int k) const {
        const double w = 2.0 * kPiD * center[k] / fsd, dw2 = 1.0e-4;
        const double gd = -(std::arg(response(k, w + dw2) / response(k, w - dw2))) / (2.0 * dw2); // campioni decimati
        return 1000.0 * (gd / fsd + 0.5 * (nDec - 1 + static_cast<int>(hInt.size()) - 1) / fs);
    }
    /// Risposta della voce (rapporto r = 0,25, 0,5, 2, 4) a una sinusoide di frequenza f, normalizzata (1 = livello giusto).
    double voiceGain(double r, double f) const {
        const double w = 2.0 * kPiD * f / fsd;
        std::complex<double> acc = 0.0;
        for (int k = 0; k < nb; ++k) {
            const std::complex<double> H = response(k, w);
            const double wk = r > 3 ? wUp2[k] : r > 1 ? wUp1[k] : wDn[k];
            acc += wk * std::abs(H) * std::polar(1.0, r * std::arg(H));
        }
        const double nrm = r > 3 ? normUp2 : r > 1 ? normUp1 : r > 0.3 ? normDn1 : normDn2;
        return 0.5 * std::abs(acc) * nrm;   // il filtro complesso tiene solo la frequenza positiva: |z| = A/2
    }

private:
    // ------------------------------------------------------------------------------------------------------------
    /// Un campione decimato: banco di filtri, voci, somma.
    float bankStep(float x) noexcept {
        for (int v = 0; v < 4; ++v) lv[v] += levelCoef * (tgt[v] - lv[v]);
        const bool needDn = lv[0] + lv[1] > 1.0e-7f || tgt[0] + tgt[1] > 0.0f;
        const bool needDn2 = lv[0] > 1.0e-7f || tgt[0] > 0.0f;
        const int N = nb;
        // Passo A: filtri complessi, ampiezza, rotazione in un campione
        for (int k = 0; k < N; ++k) {
            const float yr = s2r[k] + d0[k] * x, yi = s2i[k];
            const float n2r = s1r[k] + d1r[k] * x - (c1r[k] * yr - c1i[k] * yi);
            const float n2i = s1i[k] + d1i[k] * x - (c1r[k] * yi + c1i[k] * yr);
            s1r[k] = d2r[k] * x - (c2r[k] * yr - c2i[k] * yi);
            s1i[k] = d2i[k] * x - (c2r[k] * yi + c2i[k] * yr);
            s2r[k] = n2r; s2i[k] = n2i;
            // rotazione in un campione (frequenza istantanea): z · conj(z del campione prima)
            vr[k] = yr * zr[k] + yi * zi[k];
            vi[k] = yi * zr[k] - yr * zi[k];
            zr[k] = yr; zi[k] = yi;
            const float m2 = yr * yr + yi * yi;
            const float inv = 1.0f / std::sqrt(m2 + 1.0e-30f);
            iv[k] = inv;
            mag[k] = m2 * inv;   // 0 esatto nel silenzio: silenzio in, silenzio fuori
        }
        if (needDn) {
            // radici con il segno seguito da ogni banda: la radice cambia segno quando il segnale attraversa il
            // semiasse reale negativo (un giro di fase); radice principale = direzione di (|z| + Re z, Im z)
            float* __restrict pzip = zip;
            float* __restrict ps1 = sg1;
            float* __restrict ps2 = sg2;
            float* __restrict ph1r = h1r;
            float* __restrict ph1i = h1i;
            float* __restrict ph1p = h1ip;
            float* __restrict ph2r = h2r;
            float* __restrict ph2i = h2i;
            const float* __restrict pzr = zr;
            const float* __restrict pzi = zi;
            const float* __restrict pm = mag;
            for (int k = 0; k < N; ++k) {
                const float yr = pzr[k], yi = pzi[k];
                // segno che cambia = Re z < 0 e Im z che cambia segno (scritto senza salti: il ciclo si vettorizza)
                const float f1 = (yr < 0.0f ? 1.0f : 0.0f) * (yi * pzip[k] < 0.0f ? 2.0f : 0.0f);
                pzip[k] = yi;
                const float s1 = ps1[k] * (1.0f - f1);
                ps1[k] = s1;
                const float a0 = pm[k] + yr, ar = a0 > 0.0f ? a0 : 0.0f;   // (niente fmax: non si vettorizza)
                const float ainv = s1 / std::sqrt(ar * ar + yi * yi + 1.0e-30f);
                const float ur = ar * ainv, ui = yi * ainv;
                ph1r[k] = ur; ph1i[k] = ui;
                // −2: radice della radice, stesso procedimento sul fasore di −1
                const float f2 = (ur < 0.0f ? 1.0f : 0.0f) * (ui * ph1p[k] < 0.0f ? 2.0f : 0.0f);
                ph1p[k] = ui;
                const float s2 = ps2[k] * (1.0f - f2);
                ps2[k] = s2;
                const float b0 = 1.0f + ur, br = b0 > 0.0f ? b0 : 0.0f;
                const float binv = s2 / std::sqrt(br * br + ui * ui + 1.0e-30f);
                ph2r[k] = br * binv; ph2i[k] = ui * binv;
            }
        }
        if ((needDn || useDetune) && ++lockCount >= kLockEvery) { lockCount = 0; lockBands(needDn && cfg.lock, needDn2); }
        // Passo B: inviluppi, rotazioni, somma delle voci (senza salti: Attack spento = inviluppo istantaneo,
        // Detune spento = rotazione ferma)
        float up1 = 0.0f, up2 = 0.0f, dn1 = 0.0f, dn2 = 0.0f;
        const float aC = useAttack ? atkCoef : 1.0f, rC = useAttack ? relCoef : 1.0f;
        for (int k = 0; k < N; ++k) {
            const float yr = zr[k], yi = zi[k], inv = iv[k], m = mag[k];
            const float e = env[k] + (m > env[k] ? aC : rC) * (m - env[k]);
            env[k] = e;
            const float gr = e * inv, ga = gr < 1.0f ? gr : 1.0f;
            // +1: z²/|z|   +2: z⁴/|z|³, ruotati dal detune (il +2 al doppio)
            const float u1r = (yr * yr - yi * yi) * inv, u1i = 2.0f * yr * yi * inv;
            const float u2r = (u1r * u1r - u1i * u1i) * inv, u2i = 2.0f * u1r * u1i * inv;
            const float pr = rotr[k], pi = roti[k];
            float nr = pr * stepr[k] - pi * stepi[k], ni = pr * stepi[k] + pi * stepr[k];
            const float corr = 1.5f - 0.5f * (nr * nr + ni * ni);   // resta di modulo 1
            nr *= corr; ni *= corr;
            rotr[k] = nr; roti[k] = ni;
            const float q2r = nr * nr - ni * ni, q2i = 2.0f * nr * ni;
            up1 += wUp1[k] * ga * (u1r * nr - u1i * ni);
            up2 += wUp2[k] * ga * (u2r * q2r - u2i * q2i);
            // −1 e −2: ampiezza della banda × radice agganciata (il cambio di segno si dissolve in ~1,5 ms)
            const float g1n = g1[k] + slewCoef * (l1[k] - g1[k]);
            const float g2rn = g2r[k] + slewCoef * (l2r[k] - g2r[k]);
            const float g2in = g2i[k] + slewCoef * (l2i[k] - g2i[k]);
            g1[k] = g1n; g2r[k] = g2rn; g2i[k] = g2in;
            const float a = wDn[k] * ga * m;
            dn1 += a * h1r[k] * g1n;
            dn2 += a * (h2r[k] * g2rn - h2i[k] * g2in);
        }
        if (!needDn) dn1 = dn2 = 0.0f;
        else if (!needDn2) dn2 = 0.0f;
        float wet = lv[0] * dn2 + lv[1] * dn1 + lv[2] * up1 + lv[3] * up2;
        // passa-alto 20 Hz (biquad RBJ, forma diretta trasposta)
        const float y = hpB[0] * wet + hp1;
        hp1 = hpB[1] * wet - hpB[3] * y + hp2;
        hp2 = hpB[2] * wet - hpB[4] * y;
        return y;
    }

    /// Le bande che non sono un massimo locale si agganciano alla vicina più forte, se vedono la stessa parziale:
    ///  - prendono il segno (o la rotazione, per −2) che le mette in fase con lei (ottave sotto);
    ///  - seguono la sua rotazione del detune, così tutte le bande di una parziale si spostano insieme e non battono
    ///    fra loro (con una rotazione per banda il livello del +1 ondeggiava di 7–13 dB).
    /// In salita prima, poi in discesa: le catene arrivano fino al picco nell'ordine giusto.
    void lockBands(bool signs, bool quarter) noexcept {
        const int N = nb;
        const bool det = useDetune;
        auto lockTo = [&](int k, int n) noexcept {
            // solo se le due bande vedono la stessa parziale: stessa frequenza istantanea (entro sameFrac della distanza
            // fra i centri). Negli accordi due bande vicine spesso tengono parziali diverse: agganciarle faceva cambiare
            // segno di continuo (al ritmo della differenza di frequenza) e sporcava le ottave sotto
            const float cr = vr[k] * vr[n] + vi[k] * vi[n], ci = vi[k] * vr[n] - vr[k] * vi[n];
            if (!(cr > 0.0f) || std::fabs(ci) > tolSame[k] * cr) return;
            if (det) {   // rotazione del detune: si avvicina a quella della vicina (~0,5 ms), senza salti
                float rr = rotr[k] + 0.35f * (rotr[n] - rotr[k]), ri = roti[k] + 0.35f * (roti[n] - roti[k]);
                const float nrm = 1.0f / std::sqrt(rr * rr + ri * ri + 1.0e-30f);
                rotr[k] = rr * nrm; roti[k] = ri * nrm;
            }
            if (!signs) return;
            const float dot = (h1r[k] * h1r[n] + h1i[k] * h1i[n]) * l1[k] * l1[n];
            if (dot < -0.25f) l1[k] = -l1[k];
            if (quarter) {
                // H2 = l2 · h2; w = h2_k · conj(H2_n)
                const float Hr = l2r[n] * h2r[n] - l2i[n] * h2i[n], Hi = l2r[n] * h2i[n] + l2i[n] * h2r[n];
                const float a = h2r[k] * Hr + h2i[k] * Hi, b = h2i[k] * Hr - h2r[k] * Hi;
                const float cur = l2r[k] * a - l2i[k] * b;   // Re(l2 · w)
                float br = 1.0f, bi = 0.0f, best = a;          // candidati: 1, −1, j, −j → a, −a, −b, b
                if (-a > best) { best = -a; br = -1.0f; bi = 0.0f; }
                if (-b > best) { best = -b; br = 0.0f; bi = 1.0f; }
                if (b > best) { best = b; br = 0.0f; bi = -1.0f; }
                if (best - cur > 0.35f) { l2r[k] = br; l2i[k] = bi; }
            }
        };
        for (int k = 1; k < N; ++k) {
            const float left = mag[k - 1], right = k + 1 < N ? mag[k + 1] : 0.0f;
            if (left > mag[k] && left >= right) lockTo(k, k - 1);
        }
        for (int k = N - 2; k >= 0; --k) {
            const float left = k > 0 ? mag[k - 1] : 0.0f, right = mag[k + 1];
            if (right > mag[k] && right > left) lockTo(k, k + 1);
        }
    }

    inline float svf(float v0, float& ic1, float& ic2) const noexcept {
        const float v3 = v0 - ic2;
        const float v1 = sa1 * ic1 + sa2 * v3;
        const float v2 = ic2 + sa2 * ic1 + sa3 * v3;
        ic1 = 2.0f * v1 - ic1;
        ic2 = 2.0f * v2 - ic2;
        return v2;
    }

    /// Risposta in frequenza (complessa) della banda k alla pulsazione w (radianti per campione decimato).
    std::complex<double> response(int k, double w) const {
        const std::complex<double> e1 = std::polar(1.0, -w), e2 = std::polar(1.0, -2.0 * w);
        const std::complex<double> num = static_cast<double>(d0[k]) + std::complex<double>(d1r[k], d1i[k]) * e1 +
                                         std::complex<double>(d2r[k], d2i[k]) * e2;
        const std::complex<double> den = 1.0 + std::complex<double>(c1r[k], c1i[k]) * e1 + std::complex<double>(c2r[k], c2i[k]) * e2;
        return num / den;
    }

    /// Centri, larghezze, coefficienti, pesi delle voci e normalizzazioni.
    void designBank() {
        const double a = cfg.spacingA, b = cfg.spacingB;
        const double top = std::min<double>(cfg.fHi, 0.205 * fsd);
        nb = 0;
        for (int n = 0; n < kMaxBands; ++n) {
            const double f = (cfg.fLo + a / b) * std::exp(b * n) - a / b;   // distanza fra i centri = a + b·f
            if (f > top) break;
            const double bw = cfg.overlap * (a + b * f);
            center[nb] = static_cast<float>(f);
            width[nb] = static_cast<float>(bw);
            // passa-basso RBJ (Butterworth, Q = 1/√2) con taglio bw/2, traslato attorno a f (Noga, «Complex band-pass
            // filters for analytic signal generation»): z⁻¹ → e^{jω₀} z⁻¹
            const double w0 = kPiD * bw / fsd, cw = std::cos(w0), al = std::sin(w0) / std::sqrt(2.0);
            const double a0 = 1.0 + al, g = (1.0 - cw) / (2.0 * a0);
            const std::complex<double> e1 = std::polar(1.0, 2.0 * kPiD * f / fsd), e2 = e1 * e1;
            const std::complex<double> dd1 = e1 * (2.0 * g), dd2 = e2 * g, cc1 = e1 * (-2.0 * cw / a0), cc2 = e2 * ((1.0 - al) / a0);
            d0[nb] = static_cast<float>(g);
            d1r[nb] = static_cast<float>(dd1.real()); d1i[nb] = static_cast<float>(dd1.imag());
            d2r[nb] = static_cast<float>(dd2.real()); d2i[nb] = static_cast<float>(dd2.imag());
            c1r[nb] = static_cast<float>(cc1.real()); c1i[nb] = static_cast<float>(cc1.imag());
            c2r[nb] = static_cast<float>(cc2.real()); c2i[nb] = static_cast<float>(cc2.imag());
            tolSame[nb] = static_cast<float>(std::tan(2.0 * kPiD * cfg.sameFrac * (a + b * f) / fsd));
            ++nb;
        }
        // pesi: ogni voce si ferma prima che la sua uscita arrivi vicino a metà della frequenza decimata
        auto taper = [](double f, double f0, double f1) {
            if (f <= f0) return 1.0;
            if (f >= f1) return 0.0;
            return 0.5 + 0.5 * std::cos(kPiD * (f - f0) / (f1 - f0));
        };
        for (int k = 0; k < kMaxBands; ++k) { wUp1[k] = wUp2[k] = wDn[k] = 0.0f; }
        for (int k = 0; k < nb; ++k) {
            const double f = center[k];
            wUp2[k] = static_cast<float>(taper(f, 0.072 * fsd, 0.098 * fsd));     // +2: uscita sotto ~0,39 fs/2
            // +1: solo una banda su due. Con la fase raddoppiata le bande lontane dalla parziale (che la vedono con la
            // fase dei fianchi, ±180° → ±360°) si sommano in fase fra loro e contro quelle vicine: con tutte le bande la
            // risposta ondeggiava di ±8 dB; a passo doppio le bande si toccano a −3 dB, dove i ±90° raddoppiati coincidono
            wUp1[k] = (k % 2 == 0) ? static_cast<float>(taper(f, 0.150 * fsd, 0.196 * fsd)) : 0.0f;
            wDn[k] = static_cast<float>(taper(f, 0.165 * fsd, 0.205 * fsd));      // −1, −2: solo un bordo morbido
        }
        // normalizzazione: livello medio di una sinusoide nella zona piena di ogni voce = 1
        normDn2 = normDn1 = normUp1 = normUp2 = 1.0f;
        auto avg = [&](double r, double f0, double f1) {
            double acc = 0.0; const int M = 64;
            for (int i = 0; i < M; ++i) acc += voiceGain(r, f0 * std::pow(f1 / f0, (i + 0.5) / M));
            return acc / M;
        };
        const double lo = std::max(80.0, 2.0 * cfg.fLo);
        normDn2 = static_cast<float>(1.0 / avg(0.25, lo, 0.15 * fsd));
        normDn1 = static_cast<float>(1.0 / avg(0.5, lo, 0.15 * fsd));
        normUp1 = static_cast<float>(1.0 / avg(2.0, lo, 0.14 * fsd));
        normUp2 = static_cast<float>(1.0 / avg(4.0, lo, 0.065 * fsd));
        for (int k = 0; k < nb; ++k) { stepr[k] = 1.0f; stepi[k] = 0.0f; }
    }

    /// Passa-basso FIR a fase lineare: sinc con finestra di Kaiser; fc in cicli per campione, guadagno in continua.
    static void designLowpass(std::vector<float>& h, int n, double fc, double beta, double gain) {
        h.assign(static_cast<size_t>(n), 0.0f);
        std::vector<double> t(static_cast<size_t>(n));
        const double mid = 0.5 * (n - 1), i0b = besselI0(beta);
        double sum = 0.0;
        for (int i = 0; i < n; ++i) {
            const double x = i - mid;
            const double sinc = x == 0.0 ? 2.0 * fc : std::sin(2.0 * kPiD * fc * x) / (kPiD * x);
            const double r = x / (mid + 0.5);
            const double win = besselI0(beta * std::sqrt(std::max(0.0, 1.0 - r * r))) / i0b;
            t[static_cast<size_t>(i)] = sinc * win;
            sum += t[static_cast<size_t>(i)];
        }
        for (int i = 0; i < n; ++i) h[static_cast<size_t>(i)] = static_cast<float>(t[static_cast<size_t>(i)] * gain / sum);
    }
    static double besselI0(double x) {
        double s = 1.0, term = 1.0;
        for (int k = 1; k < 40; ++k) { term *= (x / (2.0 * k)) * (x / (2.0 * k)); s += term; if (term < 1e-12 * s) break; }
        return s;
    }
    static std::array<float, 5> rbjHighpass(double f, double sr) {
        const double w0 = 2.0 * kPiD * f / sr, cw = std::cos(w0), al = std::sin(w0) / std::sqrt(2.0), a0 = 1.0 + al;
        return {static_cast<float>((1.0 + cw) / 2.0 / a0), static_cast<float>(-(1.0 + cw) / a0), static_cast<float>((1.0 + cw) / 2.0 / a0),
                static_cast<float>(-2.0 * cw / a0), static_cast<float>((1.0 - al) / a0)};
    }

    void snap() noexcept {
        for (int v = 0; v < 4; ++v) lv[v] = tgt[v];
        dryLv = dryTgt; dryAtk = dryAtkTgt; dryFilt = dryFiltTgt;
    }

    float fs = 48000.0f, fsd = 12000.0f;
    int D = 4;
    Config cfg;
    // multirate
    std::vector<float> hDec, hInt, hPoly, decBuf, intBuf;
    int nDec = 1, nTap = 1, dw = 0, iw = 0, phase = 0;
    // banco (struttura di array: un elemento per banda)
    int nb = 0, lockCount = 0;
    float center[kMaxBands] = {}, width[kMaxBands] = {};
    float d0[kMaxBands] = {}, d1r[kMaxBands] = {}, d1i[kMaxBands] = {}, d2r[kMaxBands] = {}, d2i[kMaxBands] = {};
    float c1r[kMaxBands] = {}, c1i[kMaxBands] = {}, c2r[kMaxBands] = {}, c2i[kMaxBands] = {};
    float s1r[kMaxBands] = {}, s1i[kMaxBands] = {}, s2r[kMaxBands] = {}, s2i[kMaxBands] = {};
    float zr[kMaxBands] = {}, zi[kMaxBands] = {}, iv[kMaxBands] = {}, mag[kMaxBands] = {}, vr[kMaxBands] = {}, vi[kMaxBands] = {};
    float tolSame[kMaxBands] = {};
    float zip[kMaxBands] = {}, h1ip[kMaxBands] = {}, sg1[kMaxBands] = {}, sg2[kMaxBands] = {};
    float h1r[kMaxBands] = {}, h1i[kMaxBands] = {}, h2r[kMaxBands] = {}, h2i[kMaxBands] = {};
    float l1[kMaxBands] = {}, l2r[kMaxBands] = {}, l2i[kMaxBands] = {}, g1[kMaxBands] = {}, g2r[kMaxBands] = {}, g2i[kMaxBands] = {};
    float env[kMaxBands] = {}, rotr[kMaxBands] = {}, roti[kMaxBands] = {}, stepr[kMaxBands] = {}, stepi[kMaxBands] = {};
    float wUp1[kMaxBands] = {}, wUp2[kMaxBands] = {}, wDn[kMaxBands] = {};
    float normDn2 = 1, normDn1 = 1, normUp1 = 1, normUp2 = 1;
    // livelli e controlli
    float tgt[4] = {}, lv[4] = {};
    float dryTgt = 1, dryLv = 1, dryAtkTgt = 0, dryAtk = 0, dryFiltTgt = 0, dryFilt = 0;
    float levelCoef = 0, dryCoef = 0, slewCoef = 0, relCoef = 0, atkCoef = 0, dryAtkCoef = 0, envAtk = 0, envRel = 0, dryRel = 0;
    bool useAttack = false, useDetune = false, useFilter = false;
    float lastDetune = 1.0e9f, lastFilter = -1.0f, lastQ = -1.0f;
    float sa1 = 1, sa2 = 0, sa3 = 0, filtGain = 1;
    float wf1 = 0, wf2 = 0, df1 = 0, df2 = 0, fast = 0, slow = 0;
    std::array<float, 5> hpB{};
    float hp1 = 0, hp2 = 0;
};

} // namespace dsp

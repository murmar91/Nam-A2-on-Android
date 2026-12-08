// Rotary.h — simulazione di un altoparlante rotante (tipo Leslie 122/147), da mettere in fondo alla catena.
//
//   ingresso mono ─► Drive (stadio valvolare: curva asimmetrica a 4x, livello compensato) ─► crossover LR4 a 800 Hz
//        ├─► acuti ─► tromba (horn) ─► linea di ritardo ─► 4 percorsi per microfono: diretto, pannello dietro,
//        │                                                pannello di lato, pavimento
//        └─► bassi ─► tamburo (drum) ─► linea di ritardo ─► 3 percorsi per microfono: diretto, dietro, pavimento
//   uscita L/R = tromba·g_horn + tamburo·g_drum (Balance), poi Volume. Due microfoni: stereo anche con ingresso mono.
//
// Ogni percorso parte dalla bocca della tromba (o dall'apertura del tamburo), o dalla sua immagine allo specchio per le
// riflessioni, che gira su un cerchio; distanza e direzione verso il microfono danno:
//   - Doppler: il ritardo è la lunghezza del percorso / velocità del suono (lettura frazionaria). La tromba che si
//     avvicina sale d'intonazione, quella che si allontana scende: al massimo ±1,7 % a Fast (±30 cent). Il riflesso del
//     pannello dietro gira al contrario (immagine allo specchio): diretto e riflesso battono fra loro, il «vortice».
//   - ampiezza e timbro: la tromba irradia un fascio, più stretto sugli acuti. Rivolta al microfono è piena e brillante,
//     girata dall'altra parte arriva più bassa e scura (due bande, sotto e sopra ~2,2 kHz, con direttività diverse).
//     Il tamburo irradia più largo: soprattutto modulazione d'ampiezza, poco Doppler.
// Velocità: Slow 0,80 Hz (tromba) / 0,67 Hz (tamburo), Fast 6,75 / 5,70 Hz, Brake = si fermano. Inerzia: la tromba,
// leggera, cambia velocità in circa un secondo; il tamburo, pesante, in 3–4 secondi (costanti diverse per accelerare e
// rallentare, più un piccolo attrito costante che li ferma davvero in Brake). Tromba e tamburo girano in versi opposti; una
// lieve irregolarità della velocità (cinghia) evita un disegno perfettamente periodico.
// Drive: ingresso della valvola da -18 a +24 dB. Al minimo è quasi lineare (guadagno 1 ai segnali piccoli); salendo satura
// in modo asimmetrico (armoniche pari, poi dispari), con l'uscita compensata: un seno di picco -12 dBFS esce con lo stesso
// valore efficace a qualunque Drive (i suoni deboli salgono, i forti si comprimono, come un ampli spinto).
// Balance: 0 solo tamburo, 0,5 entrambi pieni (come il mobile), 1 solo tromba.
//
// Costo: la geometria (distanze, direzioni, guadagni) si calcola ogni kControl campioni e in mezzo ritardi e guadagni si
// interpolano linearmente: la rotazione è lenta (≤ 7 giri al secondo), l'errore sul ritardo è sotto 1/1000 di campione.
// La tromba si legge con l'interpolazione di Hermite; il tamburo, che porta solo bassi (< 800 Hz), con quella lineare.
// Tutto avviene su una griglia fissa di campioni: con parametri fermi l'uscita non dipende dalla dimensione del blocco.
// Latenza: 5 campioni dell'oversampler + il percorso diretto (da 2 campioni, tromba vicina al microfono, a ~1 ms).
#pragma once

#include <vector>

#include "DspCommon.h"
#include "Equalizer.h"
#include "Oversampler.h"

namespace dsp {

/// Stadio valvolare del Rotary (anche da solo, per i test). Mono, sovracampionato 4x.
class RotaryPreamp {
public:
    static constexpr float kRef = 0.25f;      // -12 dBFS: picco del seno di riferimento della compensazione
    static constexpr float kMinDb = -18.0f;   // Drive 0: ingresso della curva (quasi lineare)
    static constexpr float kMaxDb = 24.0f;    // Drive 1

    void prepare(float sampleRate, int maxBlock) {
        fs = sampleRate;
        os.prepare(maxBlock);
        smooth = 1.0f - std::exp(-1.0f / (0.02f * fs)); // 20 ms
        biasOut = fastTanh(kBias); // con la stessa tanh della curva: shape(0) vale 0 esatto (silenzio = silenzio)
        last = -1.0f;
        set(0.0f);
        clear();
    }
    void clear() noexcept { os.clear(); dc.prepare(fs); k = kT; c = cT; }

    void set(float drive01) noexcept {
        const float d = std::clamp(drive01, 0.0f, 1.0f);
        if (d == last) return;
        last = d;
        kT = dbToGain(kMinDb + (kMaxDb - kMinDb) * d);
        cT = compensation(kT);
    }

    /// Guadagno d'uscita perché un seno di picco kRef esca con lo stesso valore efficace (senza la continua, che il filtro
    /// toglie) a qualunque Drive: il volume resta quello, sale solo la saturazione. Ai segnali piccoli, a Drive 0, vale ~1.
    float compensation(float k) const noexcept {
        constexpr int kPoints = 64;
        double sum = 0.0, sum2 = 0.0;
        for (int i = 0; i < kPoints; ++i) {
            const double y = shape(k * kRef * std::sin(2.0f * kPi * (static_cast<float>(i) + 0.5f) / kPoints));
            sum += y; sum2 += y * y;
        }
        const double mean = sum / kPoints;
        const double ac = std::sqrt(std::max(1.0e-20, sum2 / kPoints - mean * mean));
        return static_cast<float>(kRef * 0.70710678 / ac);
    }

    /// Valvola: tanh spostata (punto di lavoro non al centro) → semionde diverse, armoniche pari. shape(0) = 0.
    inline float shape(float u) const noexcept { return fastTanh(u + kBias) - biasOut; }

    /// in → out (n <= maxBlock; possono coincidere).
    void process(const float* in, float* out, int n) noexcept {
        float* o = os.upsample(in, n);
        for (int i = 0; i < n; ++i) {
            k += smooth * (kT - k);
            c += smooth * (cT - c);
            float* q = o + 4 * i;
            q[0] = c * shape(k * q[0]); q[1] = c * shape(k * q[1]);
            q[2] = c * shape(k * q[2]); q[3] = c * shape(k * q[3]);
        }
        os.downsample(out, n);
        dc.process(out, n); // la curva asimmetrica produce un po' di continua
    }

private:
    static constexpr float kBias = 0.25f;
    float fs = 48000.0f, smooth = 0.001f, last = -1.0f, biasOut = 0.24491866f;
    float k = 1.0f, kT = 1.0f, c = 1.0f, cT = 1.0f;
    Oversampler4x os;
    DcBlocker dc;
};

class Rotary {
public:
    enum Speed { kSlow = 0, kBrake = 1, kFast = 2, kNumSpeeds };

    struct Settings {
        int speed = kSlow;       // 0 Slow (chorale), 1 Brake (fermo), 2 Fast (tremolo)
        float drive01 = 0.2f;    // 0…1: ingresso della valvola da -18 a +24 dB
        float volumeDb = 0.0f;   // livello d'uscita
        float balance01 = 0.5f;  // 0 solo drum · 0,5 entrambi · 1 solo horn
    };

    // ---- velocità di regime (giri al secondo) e inerzia (costanti di tempo in s, attrito in Hz/s) ----
    static constexpr float kHornSlowHz = 0.80f, kHornFastHz = 6.75f;
    static constexpr float kDrumSlowHz = 0.67f, kDrumFastHz = 5.70f;
    static constexpr float kHornUpTau = 0.32f, kHornDownTau = 0.55f, kHornFriction = 0.6f;
    static constexpr float kDrumUpTau = 1.90f, kDrumDownTau = 1.20f, kDrumFriction = 0.25f;

    // ---- geometria (metri) ----
    static constexpr float kSoundSpeed = 343.0f;
    static constexpr float kHornRadius = 0.14f;   // bocca della tromba dall'asse
    static constexpr float kDrumRadius = 0.08f;   // apertura del tamburo (sorgente equivalente: il Doppler è piccolo)
    static constexpr float kMicDistance = 0.80f;  // microfoni dall'asse dei rotori
    static constexpr float kHornMicDeg = 60.0f;   // microfoni della tromba a ±60° dal fronte (120° fra loro)
    static constexpr float kDrumMicDeg = 35.0f;   // microfoni del tamburo a ±35°
    static constexpr float kRearWall = 0.25f;     // pannello dietro (y = -0,25)
    static constexpr float kSideWall = 0.35f;     // pannelli di lato della tromba (x = ±0,35)
    static constexpr float kHornHeight = 0.95f;   // tromba e suoi microfoni da terra: riflesso del pavimento
    static constexpr float kDrumHeight = 0.35f;
    static constexpr float kCrossoverHz = 800.0f;
    /// Guadagno fisso d'uscita: con la chitarra (accordi dopo ampli e cassa) e l'organo il livello medio resta quello
    /// dell'ingresso (misurato: -1,2…-1,6 dB senza; Balance al centro, Drive al predefinito).
    static constexpr float kOutputTrimDb = 1.3f;

    /// Campioni fra due calcoli della geometria (vedi in testa).
    static constexpr int kControl = 16;

    void prepare(float sampleRate, int maxBlock) {
        fs = sampleRate;
        pre.prepare(sampleRate, maxBlock);
        amp.assign(static_cast<size_t>(maxBlock), 0.0f);
        buildTaps();
        // linee di ritardo: il percorso più lungo (riflesso del pavimento) + margine per l'interpolazione
        const size_t size = nextPow2(static_cast<size_t>(maxDelay) + 8);
        hornBuf.assign(2 * size, 0.0f); // basse e alte della tromba affiancate (una sola lettura di memoria per percorso)
        drumBuf.assign(size, 0.0f);
        mask = size - 1;
        w = 0;

        for (Biquad* b : {&xLp1, &xLp2}) b->design(Biquad::Type::LowPass, fs, kCrossoverHz, 0.0f, 0.70710678f);
        for (Biquad* b : {&xHp1, &xHp2}) b->design(Biquad::Type::HighPass, fs, kCrossoverHz, 0.0f, 0.70710678f);
        hornLp.design(Biquad::Type::LowPass, fs, 7000.0f, 0.0f, 0.65f);       // banda del driver a tromba
        drumHp.design(Biquad::Type::HighPass, fs, 45.0f, 0.0f, 0.70710678f);  // woofer da 15" in mobile
        hornSplit.setLowpass(2200.0f, fs);                                     // sotto: fascio largo, sopra: stretto

        const float period = static_cast<float>(kControl) / fs;
        auto rotor = [&](Rotor& r, float upTau, float downTau, float fric, float dir, float phase, uint32_t seed, float wobble) {
            r.aUp = 1.0f - std::exp(-period / upTau);
            r.aDown = 1.0f - std::exp(-period / downTau);
            r.fric = fric * period;
            r.dir = dir;
            r.c = std::cos(phase); r.s = std::sin(phase);
            r.noise.state = seed;
            r.wobA = 1.0f - std::exp(-2.0f * kPi * 0.7f * period); // irregolarità sotto ~0,7 Hz
            // rumore uniforme (varianza 1/3) dopo due poli uguali di coefficiente a piccolo: varianza ≈ a/4 · 1/3
            const float sigma = std::sqrt(1.0f / 3.0f) * 0.5f * std::sqrt(r.wobA);
            r.wobScale = wobble / std::max(1.0e-9f, sigma); // [wobble] = scarto tipico della velocità (frazione)
            r.wob1 = r.wob2 = 0.0f;
            r.renorm = 0;
        };
        rotor(horn, kHornUpTau, kHornDownTau, kHornFriction, 1.0f, 0.0f, 0x9E3779B9u, 0.005f);
        rotor(drum, kDrumUpTau, kDrumDownTau, kDrumFriction, -1.0f, 0.5f * kPi, 0x7F4A7C15u, 0.003f);
        radPerHz = 2.0f * kPi * period;

        smoothA = 1.0f - std::exp(-1.0f / (0.02f * fs)); // 20 ms
        resetMotion(kSlow);
        cfg = Settings{};
        applyTargets();
        clear();
    }

    /// Memoria audio (linee, filtri) azzerata; rotori invariati. Da chiamare quando l'effetto riparte dopo essere stato spento.
    void clear() noexcept {
        std::fill(hornBuf.begin(), hornBuf.end(), 0.0f);
        std::fill(drumBuf.begin(), drumBuf.end(), 0.0f);
        pre.clear();
        for (Biquad* b : {&xLp1, &xLp2, &xHp1, &xHp2, &hornLp, &drumHp}) b->clear();
        hornSplit.clear();
        hornG = hornGT; drumG = drumGT; vol = volT;
        control(true);
    }

    /// Rotori già alla velocità di regime di [speed] (avvio del motore: niente rampa iniziale).
    void resetMotion(int speed) noexcept {
        const int sp = std::clamp(speed, 0, kNumSpeeds - 1);
        horn.hz = horn.target = targetHz(sp, true);
        drum.hz = drum.target = targetHz(sp, false);
    }

    void set(const Settings& s) noexcept {
        cfg = s;
        cfg.speed = std::clamp(s.speed, 0, kNumSpeeds - 1);
        applyTargets();
    }

    float hornHz() const noexcept { return horn.hz; }
    float drumHz() const noexcept { return drum.hz; }

    /// in: mono (n <= maxBlock). outL/outR: stereo, buffer distinti da [in] o coincidenti con uno dei due.
    void process(const float* in, float* outL, float* outR, int n) noexcept {
        pre.process(in, amp.data(), n);
        const float* x = amp.data();
        float* hb = hornBuf.data();
        float* db = drumBuf.data();
        for (int i = 0; i < n; ++i) {
            if (ctlLeft == 0) control(false);
            --ctlLeft;

            // crossover Linkwitz-Riley del 4° ordine: le due uscite sommate danno un passa-tutto (niente buchi a 800 Hz)
            const float s = x[i];
            const float lo = xLp2.tick(xLp1.tick(s));
            const float hi = xHp2.tick(xHp1.tick(s));
            const float h = hornLp.tick(hi);
            const float hLow = hornSplit.lp(h);
            hb[2 * w] = hLow;
            hb[2 * w + 1] = h - hLow;
            db[w] = drumHp.tick(lo);

            float hs[2] = {0.0f, 0.0f}, ds[2] = {0.0f, 0.0f};
            for (int k = 0; k < kHornPaths; ++k) {
                HornPath& p = hp[k];
                p.delay += p.dDelay; p.gLo += p.dgLo; p.gHi += p.dgHi;
                const int di = static_cast<int>(p.delay);
                const float t = 1.0f - (p.delay - static_cast<float>(di));
                // pesi di Hermite (4 punti) calcolati una volta per le due bande
                const float t2 = t * t, t3 = t2 * t;
                const float wm1 = -0.5f * t3 + t2 - 0.5f * t;
                const float w0 = 1.5f * t3 - 2.5f * t2 + 1.0f;
                const float w1 = -1.5f * t3 + 2.0f * t2 + 0.5f * t;
                const float w2 = 0.5f * t3 - 0.5f * t2;
                const size_t i0 = w - static_cast<size_t>(di) - 1;
                const float* a = hb + 2 * ((i0 - 1) & mask);
                const float* b = hb + 2 * (i0 & mask);
                const float* c = hb + 2 * ((i0 + 1) & mask);
                const float* d = hb + 2 * ((i0 + 2) & mask);
                const float lo2 = wm1 * a[0] + w0 * b[0] + w1 * c[0] + w2 * d[0];
                const float hi2 = wm1 * a[1] + w0 * b[1] + w1 * c[1] + w2 * d[1];
                hs[k / kHornTaps] += p.gLo * lo2 + p.gHi * hi2;
            }
            for (int k = 0; k < kDrumPaths; ++k) {
                DrumPath& p = dp[k];
                p.delay += p.dDelay; p.g += p.dg;
                const int di = static_cast<int>(p.delay);
                const float fr = p.delay - static_cast<float>(di);
                const float newer = db[(w - static_cast<size_t>(di)) & mask];
                const float older = db[(w - static_cast<size_t>(di) - 1) & mask];
                ds[k / kDrumTaps] += p.g * (newer + (older - newer) * fr);
            }

            hornG += smoothA * (hornGT - hornG);
            drumG += smoothA * (drumGT - drumG);
            vol += smoothA * (volT - vol);
            outL[i] = vol * (hornG * hs[0] + drumG * ds[0]);
            outR[i] = vol * (hornG * hs[1] + drumG * ds[1]);
            w = (w + 1) & mask;
        }
    }

private:
    static constexpr int kHornTaps = 4, kDrumTaps = 3;          // percorsi per microfono
    static constexpr int kHornPaths = 2 * kHornTaps, kDrumPaths = 2 * kDrumTaps;
    static constexpr float kMinDelay = 2.0f; // campioni: Hermite legge un campione più recente del punto richiesto

    /// Percorso dalla sorgente (o dalla sua immagine) al microfono. Posizione della sorgente (ax + bx·c, ay + by·s),
    /// direzione del fascio (ux·c, uy·s), dislivello h. Si tengono le parti costanti: px = mic.x − ax, py = mic.y − ay.
    struct Tap {
        float px = 0, py = 0, bx = 0, by = 0, ux = 1, uy = 1, h2 = 0;
        float gain = 1.0f;   // attenuazione del percorso × normalizzazione
        float hiAbs = 1.0f;  // quanto restano gli acuti (le riflessioni li perdono)
    };
    /// Stato interpolato di un percorso: ritardo (campioni) e guadagni, con il passo per campione fino al prossimo calcolo.
    struct HornPath { float delay = kMinDelay, dDelay = 0, gLo = 0, dgLo = 0, gHi = 0, dgHi = 0; };
    struct DrumPath { float delay = kMinDelay, dDelay = 0, g = 0, dg = 0; };

    struct Rotor {
        float hz = 0.0f, target = 0.0f;
        float c = 1.0f, s = 0.0f, dir = 1.0f;
        float aUp = 0.0f, aDown = 0.0f, fric = 0.0f;
        float wobA = 0.0f, wobScale = 0.0f, wob1 = 0.0f, wob2 = 0.0f;
        Noise noise;
        int renorm = 0;

        /// Un periodo di controllo: velocità (inerzia del primo ordine + attrito costante: arriva, e si ferma, in un tempo
        /// finito) e angolo. [radPerHz] = radianti per periodo a 1 giro al secondo.
        inline void step(float radPerHz) noexcept {
            const float diff = target - hz;
            if (diff != 0.0f) {
                float nh = hz + (diff > 0.0f ? aUp * diff + fric : aDown * diff - fric);
                if ((diff > 0.0f && nh > target) || (diff < 0.0f && nh < target)) nh = target;
                hz = nh;
            }
            wob1 += wobA * (noise.next() - wob1);
            wob2 += wobA * (wob1 - wob2);
            const float ang = dir * radPerHz * hz * (1.0f + wobScale * wob2);
            // rotazione di ang radianti (al massimo ~0,015: Taylor fino al quarto ordine, errore < 1e-11 per passo)
            const float a2 = ang * ang;
            const float ca = 1.0f - 0.5f * a2 * (1.0f - a2 * (1.0f / 12.0f)), sa = ang * (1.0f - a2 * (1.0f / 6.0f));
            const float nc = c * ca - s * sa;
            s = s * ca + c * sa;
            c = nc;
            if (++renorm >= 64) {
                renorm = 0;
                const float g = 1.0f / std::sqrt(c * c + s * s);
                c *= g; s *= g;
            }
        }
    };

    static float targetHz(int speed, bool isHorn) noexcept {
        switch (speed) {
            case kFast: return isHorn ? kHornFastHz : kDrumFastHz;
            case kBrake: return 0.0f;
            default: return isHorn ? kHornSlowHz : kDrumSlowHz;
        }
    }

    void applyTargets() noexcept {
        horn.target = targetHz(cfg.speed, true);
        drum.target = targetHz(cfg.speed, false);
        const float b = std::clamp(cfg.balance01, 0.0f, 1.0f);
        hornGT = std::min(1.0f, 2.0f * b);
        drumGT = std::min(1.0f, 2.0f * (1.0f - b));
        volT = dbToGain(std::clamp(cfg.volumeDb, -60.0f, 24.0f) + kOutputTrimDb);
        pre.set(cfg.drive01);
    }

    // direttività: guadagno minimo (bocca girata dall'altra parte) della banda bassa e alta della tromba e del tamburo
    static constexpr float kHornLoFloor = 0.30f;  // -10,5 dB
    static constexpr float kHornHiFloor = 0.08f;  // -22 dB, e fascio più stretto (β²)
    static constexpr float kDrumFloor = 0.40f;    // -8 dB
    static constexpr float kHornHiTiltDb = -2.0f; // acuti della tromba in media un po' sotto i medi (il suono del mobile)

    static inline void geometry(const Tap& p, float c, float s, float& d, float& beta) noexcept {
        const float vx = p.px - p.bx * c, vy = p.py - p.by * s;
        const float d2 = vx * vx + vy * vy + p.h2;
        const float inv = 1.0f / std::sqrt(d2);
        d = d2 * inv;
        beta = 0.5f + 0.5f * (p.ux * c * vx + p.uy * s * vy) * inv; // 1 = bocca rivolta al microfono
    }

    /// Ogni kControl campioni: un passo dei rotori e i valori dei percorsi per il loro nuovo angolo, raggiunti con una
    /// rampa lineare nei kControl campioni seguenti. [snap] = valori subito (avvio, ripartenza).
    void control(bool snap) noexcept {
        if (!snap) { horn.step(radPerHz); drum.step(radPerHz); }
        const float inv = snap ? 0.0f : 1.0f / static_cast<float>(kControl);
        for (int k = 0; k < kHornPaths; ++k) {
            const Tap& t = hornTaps[k];
            float d, beta;
            geometry(t, horn.c, horn.s, d, beta);
            const float g = t.gain / d;
            const float delay = (d - hornD0) * samplesPerMeter + kMinDelay;
            const float gLo = g * (kHornLoFloor + (1.0f - kHornLoFloor) * beta);
            const float gHi = g * hiGain * t.hiAbs * (kHornHiFloor + (1.0f - kHornHiFloor) * beta * beta);
            HornPath& p = hp[k];
            if (snap) { p.delay = delay; p.gLo = gLo; p.gHi = gHi; p.dDelay = p.dgLo = p.dgHi = 0.0f; }
            else { p.dDelay = (delay - p.delay) * inv; p.dgLo = (gLo - p.gLo) * inv; p.dgHi = (gHi - p.gHi) * inv; }
        }
        for (int k = 0; k < kDrumPaths; ++k) {
            const Tap& t = drumTaps[k];
            float d, beta;
            geometry(t, drum.c, drum.s, d, beta);
            const float delay = (d - drumD0) * samplesPerMeter + kMinDelay;
            const float g = t.gain / d * (kDrumFloor + (1.0f - kDrumFloor) * beta);
            DrumPath& p = dp[k];
            if (snap) { p.delay = delay; p.g = g; p.dDelay = p.dg = 0.0f; }
            else { p.dDelay = (delay - p.delay) * inv; p.dg = (g - p.g) * inv; }
        }
        ctlLeft = kControl;
    }

    /// Percorsi di un microfono a [deg] gradi dal fronte (negativo = sinistra). Le immagini allo specchio rovesciano il verso
    /// di rotazione e la direzione del fascio; il riflesso del pavimento ha la stessa rotazione con un dislivello.
    static void micTaps(Tap* t, bool isHorn, float deg, float r, float height) noexcept {
        const float a = deg * (kPi / 180.0f);
        const float mx = kMicDistance * std::sin(a), my = kMicDistance * std::cos(a);
        auto make = [&](float ax, float ay, float bx, float by, float ux, float uy, float h, float gain, float hiAbs) {
            Tap p; p.px = mx - ax; p.py = my - ay; p.bx = bx; p.by = by; p.ux = ux; p.uy = uy; p.h2 = h * h;
            p.gain = gain; p.hiAbs = hiAbs; return p;
        };
        t[0] = make(0.0f, 0.0f, r, r, 1.0f, 1.0f, 0.0f, 1.0f, 1.0f);                                   // diretto
        t[1] = make(0.0f, -2.0f * kRearWall, r, -r, 1.0f, -1.0f, 0.0f, isHorn ? 0.55f : 0.35f, 0.6f);  // pannello dietro
        if (isHorn) {
            // pannello del lato opposto al microfono: il suono rimbalza e torna verso di lui
            const float wall = deg < 0.0f ? kSideWall : -kSideWall;
            t[2] = make(2.0f * wall, 0.0f, -r, r, -1.0f, 1.0f, 0.0f, 0.40f, 0.5f);
            t[3] = make(0.0f, 0.0f, r, r, 1.0f, 1.0f, 2.0f * height, 0.35f, 0.4f);                     // pavimento
        } else {
            t[2] = make(0.0f, 0.0f, r, r, 1.0f, 1.0f, 2.0f * height, 0.30f, 1.0f);                     // pavimento
        }
    }

    void buildTaps() noexcept {
        samplesPerMeter = fs / kSoundSpeed;
        micTaps(hornTaps, true, -kHornMicDeg, kHornRadius, kHornHeight);
        micTaps(hornTaps + kHornTaps, true, kHornMicDeg, kHornRadius, kHornHeight);
        micTaps(drumTaps, false, -kDrumMicDeg, kDrumRadius, kDrumHeight);
        micTaps(drumTaps + kDrumTaps, false, kDrumMicDeg, kDrumRadius, kDrumHeight);
        // percorso più corto = diretto con la sorgente nel punto più vicino: lì il ritardo vale kMinDelay
        hornD0 = kMicDistance - kHornRadius;
        drumD0 = kMicDistance - kDrumRadius;

        // Normalizzazione: potenza media su un giro (somma delle potenze dei percorsi) = 1 per ogni microfono e banda
        // (sui segnali larghi i percorsi a ritardi diversi si sommano in potenza). Gli acuti della tromba restano
        // kHornHiTiltDb sotto i medi. Intanto si trova il ritardo più lungo.
        maxDelay = 0.0f;
        constexpr int kSteps = 720;
        hiGain = 1.0f;
        auto normalize = [&](Tap* taps, int count, bool isHorn, float d0) {
            double pLo = 0.0, pHi = 0.0;
            for (int step = 0; step < kSteps; ++step) {
                const float ang = 2.0f * kPi * static_cast<float>(step) / kSteps;
                const float c = std::cos(ang), s = std::sin(ang);
                for (int k = 0; k < count; ++k) {
                    float d, beta;
                    geometry(taps[k], c, s, d, beta);
                    maxDelay = std::max(maxDelay, (d - d0) * samplesPerMeter + kMinDelay + 1.0f);
                    const float g = taps[k].gain / d;
                    const float gLo = isHorn ? kHornLoFloor + (1.0f - kHornLoFloor) * beta : kDrumFloor + (1.0f - kDrumFloor) * beta;
                    pLo += static_cast<double>(g * gLo) * (g * gLo);
                    if (isHorn) {
                        const float gHi = (kHornHiFloor + (1.0f - kHornHiFloor) * beta * beta) * taps[k].hiAbs;
                        pHi += static_cast<double>(g * gHi) * (g * gHi);
                    }
                }
            }
            const float nLo = static_cast<float>(1.0 / std::sqrt(pLo / kSteps));
            for (int k = 0; k < count; ++k) taps[k].gain *= nLo;
            return isHorn ? static_cast<float>(std::sqrt(pLo / pHi)) : 1.0f; // acuti/medi dopo la normalizzazione
        };
        const float hiL = normalize(hornTaps, kHornTaps, true, hornD0);
        const float hiR = normalize(hornTaps + kHornTaps, kHornTaps, true, hornD0);
        normalize(drumTaps, kDrumTaps, false, drumD0);
        normalize(drumTaps + kDrumTaps, kDrumTaps, false, drumD0);
        hiGain = 0.5f * (hiL + hiR) * dbToGain(kHornHiTiltDb); // i due microfoni sono simmetrici: stesso valore
    }

    float fs = 48000.0f, radPerHz = 0.0f, samplesPerMeter = 140.0f;
    RotaryPreamp pre;
    std::vector<float> amp;
    Biquad xLp1, xLp2, xHp1, xHp2, hornLp, drumHp;
    OnePole hornSplit;
    std::vector<float> hornBuf, drumBuf;
    size_t mask = 0, w = 0;
    int ctlLeft = 0;
    Rotor horn, drum;
    Tap hornTaps[kHornPaths], drumTaps[kDrumPaths];  // prima i percorsi del microfono sinistro, poi del destro
    HornPath hp[kHornPaths];
    DrumPath dp[kDrumPaths];
    float hornD0 = 0.66f, drumD0 = 0.72f, maxDelay = 0.0f, hiGain = 1.0f;
    Settings cfg;
    float smoothA = 0.001f;
    float hornG = 1.0f, hornGT = 1.0f, drumG = 1.0f, drumGT = 1.0f, vol = 1.0f, volT = 1.0f;
};

} // namespace dsp

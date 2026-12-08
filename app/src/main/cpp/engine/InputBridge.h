// InputBridge.h — ponte fra lo stream d'ingresso e la callback d'uscita (thread audio: niente lock, niente malloc).
//
// Perché serve. L'uscita guida la callback e l'ingresso si legge senza attendere. Fra i due ci sono:
//  * blocchi diversi: 44,1 kHz con ingresso a 96 frame e uscita a 89 (H4n, Pocket Master), oppure percorso condiviso con
//    ingresso a 96 e uscita a 192 (Xiaomi + EVO8): la scorta d'ingresso oscilla di un blocco e con poca scorta compaiono buchi;
//  * jitter: nel percorso condiviso (telefoni senza MMAP) i blocchi arrivano in ritardo o a gruppi;
//  * deriva dei clock: ingresso e uscita su dispositivi diversi, o schede con clock separati, vanno a velocità appena
//    diverse (20-500 ppm). Con blocchi interi la deriva non si vede finché la fase non «scavalca» un blocco: allora la scorta
//    cala di colpo di un blocco. Prima si buttavano via blocchi interi (scatto, e la scorta scendeva sotto il minimo) o si
//    avevano buchi periodici (H4n a 48 kHz: un buco ogni ~40 s, cioè circa 50 ppm).
//
// Come funziona.
//  1. Ogni callback legge TUTTO l'ingresso disponibile in un anello mono (il canale della chitarra) e misura i livelli
//     di ogni canale e il silenzio digitale. Se la scheda lavora a un'altra frequenza del motore (es. scheda a 48 kHz,
//     motore a 44,1), il motore converte prima il canale della chitarra (RateConverter.h) e lo passa con pushMono():
//     da qui in poi tutto è alla frequenza del motore.
//  2. Avvio in silenzio: svuotamento, poi una «prova» di qualche decina di ms in cui si consuma come se si suonasse e si
//     misura la scorta minima; il punto di lettura si sposta in modo che la scorta minima sia il margine voluto.
//  3. La deriva si stima dai timestamp dei due stream (RateTracker, pochi ppm in 8 s) o, se mancano, contando i frame su
//     tempi lunghi; la lettura va alla stessa velocità dell'ingresso con un interpolatore sinc (correzioni di qualche decimo
//     per mille: inudibili). Senza deriva la lettura resta «agganciata»: copia identica dei campioni, nessun filtro.
//  4. La scorta minima si controlla su finestre di ~250 ms: se esce dalla fascia [margine, margine + banda] una piccola
//     correzione di velocità (al massimo 2 per mille) la riporta dentro.
//  5. Buco vero (l'ingresso non è arrivato in tempo): dissolvenza breve invece dello scatto, margine aumentato di un passo,
//     ripartenza con dissolvenza.
//  6. Eccesso grande (dopo un blocco del sistema): taglio con dissolvenza incrociata fino al margine.
//
// Latenza: oltre al margine si tengono kHalf campioni (0,17 ms a 48 kHz) per l'interpolatore, così il passaggio fra
// copia e correzione è continuo. Tutto è provato su PC con schede simulate (tests/host/bridge_tests.cpp).
#pragma once

#include <algorithm>
#include <atomic>
#include <cmath>
#include <cstdint>
#include <cstring>
#include <vector>

namespace engine {

/// Interpolatore sinc (finestra di Kaiser) a fase frazionaria, per le piccole correzioni di velocità del ponte.
/// Con frazione 0 il nucleo è un impulso: l'uscita è identica all'ingresso.
class DriftKernel {
public:
    static constexpr int kHalf = 8;            // campioni dopo il punto (prima: kHalf - 1)
    static constexpr int kTaps = 2 * kHalf;
    static constexpr int kPhases = 256;

    /// Thread di controllo (alloca).
    void design() {
        constexpr double beta = 6.0;
        mTable.assign(static_cast<size_t>(kPhases + 1) * kTaps, 0.0f);
        for (int p = 0; p <= kPhases; ++p) {
            const double frac = static_cast<double>(p) / kPhases;
            double h[kTaps];
            double sum = 0.0;
            for (int k = 0; k < kTaps; ++k) {
                const double x = static_cast<double>(k - kHalf + 1) - frac; // distanza dal punto da interpolare
                const double sinc = std::fabs(x) < 1e-12 ? 1.0 : std::sin(M_PI * x) / (M_PI * x);
                const double t = x / kHalf;
                const double w = std::fabs(t) >= 1.0 ? 0.0 : besselI0(beta * std::sqrt(1.0 - t * t)) / besselI0(beta);
                h[k] = sinc * w;
                sum += h[k];
            }
            float* row = &mTable[static_cast<size_t>(p) * kTaps];
            for (int k = 0; k < kTaps; ++k) row[k] = static_cast<float>(h[k] / sum); // guadagno in continua = 1
        }
    }
    bool ready() const noexcept { return !mTable.empty(); }

    /// [x] punta al campione centrale; legge x[-kHalf+1 .. kHalf]. [frac] in [0, 1).
    inline float interp(const float* x, double frac) const noexcept {
        const double fp = frac * kPhases;
        int ip = static_cast<int>(fp);
        if (ip >= kPhases) ip = kPhases - 1;
        if (ip < 0) ip = 0;
        const float t = static_cast<float>(fp - ip);
        const float* a = &mTable[static_cast<size_t>(ip) * kTaps];
        const float* b = a + kTaps;
        const float* s = x - (kHalf - 1);
        float acc = 0.0f;
        for (int k = 0; k < kTaps; ++k) acc += s[k] * (a[k] + t * (b[k] - a[k]));
        return acc;
    }

private:
    static double besselI0(double x) {
        double sum = 1.0, term = 1.0;
        const double q = x * x / 4.0;
        for (int k = 1; k < 64; ++k) {
            term *= q / (static_cast<double>(k) * k);
            sum += term;
            if (term < sum * 1e-17) break;
        }
        return sum;
    }
    std::vector<float> mTable;
};

/// Velocità reale di uno stream (frame al secondo) dai suoi timestamp (posizione, istante CLOCK_MONOTONIC in ns).
/// Tiene un campione ogni ~0,5 s per 16 s e misura la pendenza sul tratto più lungo disponibile: con timestamp precisi a
/// 20 µs l'errore resta sotto i 5 ppm dopo 8 s. Un salto della posizione (stream riavviato, timestamp sbagliato) azzera.
class RateTracker {
public:
    static constexpr int kSlots = 33;
    void reset() noexcept { mCount = 0; mHead = 0; }
    void add(int64_t position, int64_t timeNs, double nominalRate) noexcept {
        if (timeNs <= 0 || nominalRate <= 0.0) return;
        if (mCount > 0) {
            const Sample& last = mSamples[(mHead + kSlots - 1) % kSlots];
            const double dt = static_cast<double>(timeNs - last.t) * 1e-9;
            if (dt < 0.0 || position < last.p) { reset(); }
            else if (dt < kSpacing) return; // un campione ogni ~0,5 s
            else {
                const double r = static_cast<double>(position - last.p) / dt;
                if (std::fabs(r / nominalRate - 1.0) > 0.01) reset(); // salto: non è deriva
            }
        }
        mSamples[mHead] = {position, timeNs};
        mHead = (mHead + 1) % kSlots;
        if (mCount < kSlots) ++mCount;
    }
    /// Frame al secondo, oppure 0 se il tratto misurato è più corto di [minSeconds].
    double rate(double minSeconds) const noexcept {
        if (mCount < 2) return 0.0;
        const Sample& newest = mSamples[(mHead + kSlots - 1) % kSlots];
        const Sample& oldest = mSamples[(mHead + kSlots - mCount) % kSlots];
        const double dt = static_cast<double>(newest.t - oldest.t) * 1e-9;
        if (dt < minSeconds) return 0.0;
        return static_cast<double>(newest.p - oldest.p) / dt;
    }
    double spanSeconds() const noexcept {
        if (mCount < 2) return 0.0;
        const Sample& newest = mSamples[(mHead + kSlots - 1) % kSlots];
        const Sample& oldest = mSamples[(mHead + kSlots - mCount) % kSlots];
        return static_cast<double>(newest.t - oldest.t) * 1e-9;
    }

private:
    static constexpr double kSpacing = 0.5;
    struct Sample { int64_t p; int64_t t; };
    Sample mSamples[kSlots] = {};
    int mCount = 0, mHead = 0;
};

struct BridgeSetup {
    int sampleRate = 48000;
    int inChannels = 1;      // canali interleaved dei dati passati a push() (1..8, oltre si ignorano)
    int channel = 0;         // canale della chitarra (0 = IN1)
    int inBurst = 0;         // burst dichiarato dallo stream d'ingresso (0 = sconosciuto)
    int outBurst = 96;       // burst d'uscita (dimensione tipica della callback)
    int maxFrames = 4096;    // massimo di frame per pull()
    int initialMargin = -1;  // frame; < 0 = predefinito della modalità (appreso dall'app nelle sessioni precedenti)
    bool minLatency = false; // margine iniziale 0 (sale da solo se compaiono buchi)
};

class InputBridge {
public:
    static constexpr int kMaxChannels = 8;
    static constexpr int kHalf = DriftKernel::kHalf;
    enum State : int { kPriming = 0, kLocked = 1, kTracking = 2 };
    enum DriftSource : int { kDriftNone = 0, kDriftCount = 1, kDriftTimestamps = 2 };

    // =============================== thread di controllo ===============================
    void prepare(const BridgeSetup& s) {
        mSetup = s;
        mSetup.inChannels = std::max(1, s.inChannels);
        mSetup.channel = std::clamp(s.channel, 0, mSetup.inChannels - 1);
        mSetup.outBurst = std::max(1, s.outBurst);
        mSetup.maxFrames = std::max(s.maxFrames, mSetup.outBurst);
        const double fs = std::max(8000, s.sampleRate);
        mFs = fs;
        const int inB = s.inBurst > 0 ? s.inBurst : mSetup.outBurst;
        const int big = std::max(inB, mSetup.outBurst);
        int cap = 16384;
        while (cap < 8 * big + 4 * mSetup.maxFrames) cap *= 2;
        mCap = cap;
        mMask = cap - 1;
        mBuf.assign(static_cast<size_t>(cap) + 2 * DriftKernel::kTaps, 0.0f);
        if (!mKernel.ready()) mKernel.design();

        mFade = std::clamp(static_cast<int>(std::lround(0.002 * fs)), 16, 256);
        mBand = std::clamp(static_cast<int>(std::lround(0.0005 * fs)), 16, 64);
        mWindow = std::max(static_cast<int>(std::lround(0.25 * fs)), 8 * big);
        mLearnFrames = std::max(static_cast<int>(std::lround(0.06 * fs)), 4 * mSetup.outBurst);
        mRelearnFrames = std::max(static_cast<int>(std::lround(0.01 * fs)), 2 * mSetup.outBurst);
        mStep = std::clamp(std::min(inB, mSetup.outBurst) / 2, 24, static_cast<int>(std::lround(0.002 * fs)));
        mMarginMax = std::max(static_cast<int>(std::lround(0.015 * fs)), 2 * big);
        mSpliceAbove = std::max(2 * big, static_cast<int>(std::lround(0.004 * fs)));
        mDefaultMargin = defaultMarginFor(s.minLatency, inB);
        mMarginStart = s.initialMargin >= 0 ? std::min(s.initialMargin, mMarginMax) : mDefaultMargin;
        mKp = 1.0 / fs; // 1 frame di errore -> 1/fs: la scorta torna nella fascia con costante di tempo di 1 s
        mCountMinFrames = static_cast<int64_t>(20.0 * fs);
        resetCounters();
        restart(true);
    }

    /// Margine iniziale predefinito per la modalità scelta (frame).
    int defaultMargin() const noexcept { return mDefaultMargin; }

    // ================================= thread audio =================================
    /// Ricomincia da capo (svuotamento + prova), es. dopo il cambio di «Latenza minima». Nessuna allocazione.
    /// La stima della deriva resta: è una proprietà delle schede, non della scorta.
    void restart(bool drain) noexcept {
        mState = kPriming;
        mDrainLeft = drain ? kDrainCallbacks : 0;
        mLearnTarget = drain ? mLearnFrames : mRelearnFrames;
        mLearnStarted = false;
        mLearned = 0;
        mLearnPulls = 0;
        mLearnMin = INT64_MAX;
        mRatio = 1.0;
        mFrac = 0.0;
        mSnapping = false;
        mInBand = 0;
        mGain = 0.0f;
        mSplicePending = 0;
        resetWindow();
        if (drain) mMargin = mMarginStart;
        publish();
    }

    /// «Latenza minima» cambiata a motore acceso: margine iniziale della nuova modalità e nuova prova.
    /// Solo dal thread audio (il motore la inoltra con un atomico).
    void setMinLatency(bool on) noexcept {
        const int inB = mSetup.inBurst > 0 ? mSetup.inBurst : mSetup.outBurst;
        mSetup.minLatency = on;
        mDefaultMargin = defaultMarginFor(on, inB);
        mMarginStart = mDefaultMargin;
        restart(true);
    }

    /// Deriva misurata dai timestamp dei due stream (velocità d'ingresso / velocità d'uscita - 1). Thread audio.
    void setDriftHint(double drift, bool valid) noexcept {
        mHintValid = valid && std::fabs(drift) < kHintMax && !mHintRejected;
        if (mHintValid) mHint = drift;
    }

    /// Dati letti dallo stream d'ingresso (interleaved, inChannels canali) alla frequenza del motore.
    void push(const float* x, int frames) noexcept {
        if (frames <= 0 || mBuf.empty()) return;
        const int ch = mSetup.inChannels;
        // un blocco più grande dell'anello: si tengono solo gli ultimi campioni
        const int keep = mCap - 4 * DriftKernel::kTaps;
        if (frames > keep) {
            x += static_cast<size_t>(frames - keep) * ch;
            mOverflowFrames += frames - keep;
            mPushedTotal += frames - keep;
            frames = keep;
        }
        meter(x, frames);
        writeGuitar(x + mSetup.channel, frames, ch);
    }

    /// Solo i livelli di ogni canale (meter), dai dati dello stream così come arrivano (interleaved, inChannels canali).
    /// Con la conversione di frequenza il motore chiama questa sui dati grezzi e pushMono() sulla chitarra convertita.
    void meter(const float* x, int frames) noexcept {
        if (frames <= 0) return;
        const int ch = mSetup.inChannels;
        const int nc = std::min(ch, kMaxChannels);
        float pk[kMaxChannels] = {};
        for (int i = 0; i < frames; ++i) {
            const float* f = x + static_cast<size_t>(i) * ch;
            for (int c = 0; c < nc; ++c) {
                const float a = std::fabs(f[c]);
                if (a > pk[c]) pk[c] = a;
            }
        }
        for (int c = 0; c < nc; ++c) {
            const float prev = mPeak[c].load(std::memory_order_relaxed);
            if (pk[c] > prev) mPeak[c].store(pk[c], std::memory_order_relaxed);
        }
    }

    /// Campioni della chitarra già alla frequenza del motore (un canale).
    void pushMono(const float* x, int frames) noexcept {
        if (frames <= 0 || mBuf.empty()) return;
        const int keep = mCap - 4 * DriftKernel::kTaps;
        if (frames > keep) {
            x += frames - keep;
            mOverflowFrames += frames - keep;
            mPushedTotal += frames - keep;
            frames = keep;
        }
        writeGuitar(x, frames, 1);
    }

    /// Produce sempre [n] campioni mono (la chitarra).
    void pull(float* out, int n) noexcept {
        if (n <= 0) return;
        if (mBuf.empty()) { std::memset(out, 0, sizeof(float) * n); return; }
        mPulledTotal += n;
        if (mState == kPriming) { prime(out, n); publish(); return; }

        const int64_t avail = mWrite - mRead;
        const int64_t slack = avail - need(n);
        if (slack < 0) { underrun(out, n, avail); publish(); return; }
        observe(slack);
        render(out, n, slack);
        mWinFrames += n;
        if (mWinFrames >= mWindow) control();
        publish();
    }

    // ============================== statistiche (qualsiasi thread) ==============================
    int state() const noexcept { return mStatState.load(std::memory_order_relaxed); }
    int margin() const noexcept { return mStatMargin.load(std::memory_order_relaxed); }
    /// Deriva stimata fra ingresso e uscita in ppm (positivo = l'ingresso arriva più veloce dell'uscita).
    float driftPpm() const noexcept { return mStatPpm.load(std::memory_order_relaxed); }
    /// Da dove viene la stima della deriva (DriftSource).
    int driftSource() const noexcept { return mStatSource.load(std::memory_order_relaxed); }
    /// Ritardo medio aggiunto dal ponte (frame): scorta media + campioni dell'interpolatore.
    float delayFrames() const noexcept { return mStatDelay.load(std::memory_order_relaxed); }
    int underruns() const noexcept { return mStatUnderruns.load(std::memory_order_relaxed); }
    int splices() const noexcept { return mStatSplices.load(std::memory_order_relaxed); }
    /// Picco di ogni canale dall'ultima lettura (la lettura azzera).
    float takePeak(int c) noexcept { return (c >= 0 && c < kMaxChannels) ? mPeak[c].exchange(0.0f, std::memory_order_relaxed) : 0.0f; }
    /// Millisecondi consecutivi di zero digitale sul canale della chitarra (fino ad ora).
    float zeroMs() const noexcept { return mStatZeroMs.load(std::memory_order_relaxed); }
    bool hadSignal() const noexcept { return mStatSignal.load(std::memory_order_relaxed); }
    /// Frame d'ingresso ricevuti / frame d'uscita prodotti dall'avvio, in percentuale (100 = l'ingresso arriva tutto).
    float inputFlowPercent() const noexcept { return mStatFlow.load(std::memory_order_relaxed); }

    // per i test
    int64_t readPosition() const noexcept { return mRead; }
    double fraction() const noexcept { return mFrac; }
    double ratio() const noexcept { return mRatio; }
    int64_t written() const noexcept { return mWrite; }
    int64_t overflowFrames() const noexcept { return mOverflowFrames; }
    int bandFrames() const noexcept { return mBand; }

private:
    static constexpr int kDrainCallbacks = 4;
    static constexpr int kMinLearnPulls = 3;
    static constexpr double kPMax = 2e-3;        // correzione di posizione massima: 2 per mille (3,5 cent)
    static constexpr double kHintMax = 1.2e-3;   // timestamp: oltre 1200 ppm non è deriva di quarzi (timestamp sbagliati)
    static constexpr double kDriftMax = 3e-3;    // conteggio dei frame: oltre non è deriva
    static constexpr double kLockBelow = 1.5e-5; // sotto questa deriva stimata si torna alla copia identica...
    static constexpr double kTrackAbove = 2.5e-5;// ...e sopra questa si comincia a correggere (isteresi: niente andirivieni)
    static constexpr double kSnapRate = 5e-5;    // velocità con cui la fase frazionaria torna a zero
    static constexpr double kSnapEps = 5e-3;

    /// Margine predefinito, sopra la scorta minima misurata (che comprende già l'andamento dei blocchi).
    /// Normale: copre un «gradino» (il blocco più piccolo fra ingresso e uscita, al massimo ~2 ms), cioè la stessa scorta
    /// del vecchio cuscinetto di un burst con blocchi uguali. «Latenza minima»: zero, e sale da solo a passi se servono.
    int defaultMarginFor(bool minLatency, int inBurst) const noexcept {
        if (minLatency) return 0;
        const int b = std::min({inBurst, mSetup.outBurst, static_cast<int>(std::lround(0.002 * mFs))});
        return std::max(0, b - mBand / 2);
    }

    void resetCounters() noexcept {
        mWrite = 0;
        mRead = 0;
        mUnderruns = 0;
        mSplices = 0;
        mZeroRun = 0;
        mHadSignal = false;
        mPushedTotal = 0;
        mPulledTotal = 0;
        mOverflowFrames = 0;
        mCountRef = false;
        mHintValid = false;
        mHintRejected = false;
        mHint = 0.0;
        mDrift = 0.0;
        mSource = kDriftNone;
        for (auto& p : mPeak) p.store(0.0f, std::memory_order_relaxed);
        std::fill(mBuf.begin(), mBuf.end(), 0.0f);
    }

    void resetWindow() noexcept {
        mWinFrames = 0;
        mWinMin = INT64_MAX;
        mPrevWinMin = INT64_MAX;
        mWinSum = 0.0;
        mWinCount = 0;
    }

    /// Scrive la chitarra nell'anello ([stride] = canali dei dati), con silenzio digitale e conteggi.
    void writeGuitar(const float* v, int frames, int stride) noexcept {
        int64_t zero = mZeroRun;
        bool signal = false;
        for (int i = 0; i < frames; ++i) {
            const float s = v[static_cast<size_t>(i) * stride];
            if (s == 0.0f) ++zero;
            else { zero = 0; signal = true; }
            write(mWrite + i, s);
        }
        mWrite += frames;
        mZeroRun = zero;
        if (signal) mHadSignal = true;
        mPushedTotal += frames;
        // il lettore non deve chiedere campioni già sovrascritti (succede solo se l'uscita si blocca per secondi)
        const int64_t oldest = mWrite - (mCap - 2 * DriftKernel::kTaps);
        if (mRead - (kHalf - 1) < oldest) {
            mOverflowFrames += oldest - (mRead - (kHalf - 1));
            mRead = oldest + (kHalf - 1);
            mFrac = 0.0;
        }
    }

    inline void write(int64_t a, float v) noexcept {
        const int j = static_cast<int>(a & mMask);
        constexpr int T = DriftKernel::kTaps;
        mBuf[static_cast<size_t>(j) + T] = v;
        if (j < T) mBuf[static_cast<size_t>(j) + T + mCap] = v;
        else if (j >= mCap - T) mBuf[static_cast<size_t>(j) + T - mCap] = v;
    }
    inline const float* at(int64_t a) const noexcept { return &mBuf[static_cast<size_t>(a & mMask) + DriftKernel::kTaps]; }
    inline float sample(int64_t a, double frac) const noexcept {
        return frac == 0.0 ? *at(a) : mKernel.interp(at(a), frac);
    }

    /// Frame d'ingresso (dal punto di lettura) necessari per produrre n campioni, compresi quelli dell'interpolatore.
    inline int64_t need(int n) const noexcept {
        return static_cast<int64_t>(std::floor(mFrac + (n - 1) * mRatio)) + kHalf + 1;
    }

    inline void observe(int64_t slack) noexcept {
        if (slack < mWinMin) mWinMin = slack;
        mWinSum += static_cast<double>(slack);
        ++mWinCount;
    }

    void prime(float* out, int n) noexcept {
        std::memset(out, 0, sizeof(float) * n);
        const int64_t avail = mWrite - mRead;
        if (mDrainLeft > 0) { // ingresso «vecchio», accumulato prima che l'uscita partisse: via
            --mDrainLeft;
            mRead = mWrite;
            return;
        }
        // Fine della prova: il punto di lettura va dove la scorta minima vale margine + metà banda
        if (mLearnStarted && mLearned >= mLearnTarget && mLearnPulls >= kMinLearnPulls) {
            const int64_t target = mMargin + mBand / 2;
            int64_t delta = mLearnMin - target; // > 0: troppa scorta (si salta), < 0: poca (si torna indietro)
            if (delta < 0) { // si torna indietro solo fin dove l'anello ha ancora i campioni
                const int64_t oldest = mWrite - (mCap - 4 * DriftKernel::kTaps);
                delta = -std::min<int64_t>(-delta, std::max<int64_t>(0, mRead - (kHalf - 1) - oldest));
            }
            mRead += delta;
            mState = kLocked;
            mRatio = 1.0;
            mFrac = 0.0;
            mGain = 0.0f; // dissolvenza in entrata
            resetWindow();
            if (!mCountRef) { // riferimento per la stima della deriva contando i frame
                mCountRef = true;
                mCountW0 = mWrite;
                mCountP0 = mPulledTotal;
            }
            const int64_t slack = (mWrite - mRead) - need(n); // questa callback suona già, se c'è abbastanza ingresso
            if (slack >= 0) {
                observe(slack);
                render(out, n, slack);
                mWinFrames += n;
            }
            return;
        }
        // Prova: si consuma come a regime, in silenzio, misurando la scorta minima
        const int64_t slack = avail - (n + kHalf);
        if (slack >= 0) {
            mLearnStarted = true;
            mRead += n;
            mLearned += n;
            ++mLearnPulls;
            if (slack < mLearnMin) mLearnMin = slack;
        } else if (mLearnStarted) {
            // con questo andamento dei blocchi la scorta va sotto zero: lo si ricorda (si tornerà indietro)
            if (slack < mLearnMin) mLearnMin = slack;
            mLearned += n;
        }
    }

    void underrun(float* out, int n, int64_t avail) noexcept {
        // si suona quello che c'è (copia, senza interpolatore) con una dissolvenza in uscita, poi silenzio
        if (mFrac >= 0.5) { ++mRead; --avail; }
        mFrac = 0.0;
        const int k = static_cast<int>(std::clamp<int64_t>(avail, 0, n));
        for (int i = 0; i < k; ++i) out[i] = *at(mRead + i);
        applyGain(out, k);
        const int f = std::min(k, mFade);
        for (int i = 0; i < f; ++i) out[k - f + i] *= static_cast<float>(f - 1 - i) / static_cast<float>(f);
        if (k < n) std::memset(out + k, 0, sizeof(float) * (n - k));
        mRead += k;
        ++mUnderruns;
        mMargin = std::min(mMargin + mStep, mMarginMax);
        restart(false);
    }

    void render(float* out, int n, int64_t slack) noexcept {
        // taglio dell'eccesso con dissolvenza incrociata (dopo un blocco del sistema)
        if (mSplicePending > 0) {
            const int64_t d = std::min<int64_t>(mSplicePending, slack - (mMargin + mBand / 2));
            mSplicePending = 0;
            if (d > 0) {
                const int x = std::min(n, mFade);
                double fr = mFrac;
                int64_t a = mRead;
                for (int i = 0; i < x; ++i) { // coseno rialzato: nessuno spigolo all'inizio e alla fine
                    const float g = 0.5f - 0.5f * std::cos(static_cast<float>(M_PI) * static_cast<float>(i + 1) / static_cast<float>(x + 1));
                    out[i] = (1.0f - g) * sample(a, fr) + g * sample(a + d, fr);
                    advance(a, fr);
                }
                mRead = a + d;
                mFrac = fr;
                renderPlain(out + x, n - x);
                ++mSplices;
                resetWindow(); // la scorta è cambiata: si ricomincia a misurare
                applyGain(out, n);
                return;
            }
        }
        renderPlain(out, n);
        applyGain(out, n);
    }

    inline void advance(int64_t& a, double& fr) const noexcept {
        fr += mRatio;
        const double fl = std::floor(fr);
        a += static_cast<int64_t>(fl);
        fr -= fl;
    }

    void renderPlain(float* out, int n) noexcept {
        if (n <= 0) return;
        if (mState == kLocked) { // copia identica
            const int j = static_cast<int>(mRead & mMask);
            const int first = std::min(n, mCap - j);
            std::memcpy(out, &mBuf[static_cast<size_t>(j) + DriftKernel::kTaps], sizeof(float) * first);
            if (first < n) std::memcpy(out + first, &mBuf[DriftKernel::kTaps], sizeof(float) * (n - first));
            mRead += n;
            return;
        }
        int64_t a = mRead;
        double fr = mFrac;
        for (int i = 0; i < n; ++i) {
            out[i] = sample(a, fr);
            advance(a, fr);
        }
        mRead = a;
        mFrac = fr;
        // ritorno alla copia identica: la fase frazionaria si è riportata a zero
        if (mSnapping && (mFrac < kSnapEps || mFrac > 1.0 - kSnapEps)) {
            if (mFrac > 0.5) ++mRead;
            mFrac = 0.0;
            mRatio = 1.0;
            mSnapping = false;
            mState = kLocked;
        }
    }

    void applyGain(float* out, int n) noexcept {
        if (mGain >= 1.0f) return;
        const float step = 1.0f / static_cast<float>(mFade);
        float g = mGain;
        for (int i = 0; i < n; ++i) {
            g = std::min(1.0f, g + step);
            out[i] *= g;
        }
        mGain = g;
    }

    /// Stima della deriva: timestamp se ci sono, altrimenti conteggio dei frame su almeno 20 s (errore ~ blocchi / frame).
    void updateDrift() noexcept {
        double countDrift = 0.0;
        bool countValid = false;
        if (mCountRef) {
            const int64_t pulled = mPulledTotal - mCountP0;
            if (pulled >= mCountMinFrames) {
                const double err = 2.0 * std::max(mSetup.inBurst, mSetup.outBurst) / static_cast<double>(pulled);
                countDrift = static_cast<double>(mWrite - mCountW0) / static_cast<double>(pulled) - 1.0;
                countValid = err < 1.5e-4 && std::fabs(countDrift) < kDriftMax;
                // timestamp in disaccordo con il conteggio (oltre l'errore del conteggio): non ci si fida dei timestamp
                if (countValid && mHintValid && std::fabs(mHint - countDrift) > err + 1e-4) { mHintValid = false; mHintRejected = true; }
            }
        }
        if (mHintValid) { mDrift = mHint; mSource = kDriftTimestamps; }
        else if (countValid) { mDrift = countDrift; mSource = kDriftCount; }
        else { mDrift = 0.0; mSource = kDriftNone; }
    }

    /// Fine finestra: deriva aggiornata, poi la scorta minima (ultime due finestre) contro la fascia [margine, margine+banda].
    void control() noexcept {
        const int64_t m = std::min(mWinMin, mPrevWinMin);
        mLastWinMean = mWinCount > 0 ? mWinSum / mWinCount : 0.0;
        mPrevWinMin = mWinMin;
        mWinMin = INT64_MAX;
        mWinFrames = 0;
        mWinSum = 0.0;
        mWinCount = 0;
        updateDrift();
        if (m == INT64_MAX) return;
        const int64_t lo = mMargin;
        const int64_t hi = static_cast<int64_t>(mMargin) + mBand;
        if (m > hi + mSpliceAbove) { // troppa scorta (il sistema si è fermato e l'ingresso si è accumulato): taglio
            mSplicePending = m - (static_cast<int64_t>(mMargin) + mBand / 2);
            return;
        }
        double e = 0.0;
        if (m < lo) e = static_cast<double>(m - lo);
        else if (m > hi) e = static_cast<double>(m - hi);
        const bool drifting = std::fabs(mDrift) >= (mState == kTracking ? kLockBelow : kTrackAbove);
        if (e != 0.0 || drifting) {
            const double p = std::clamp((e < 0.0 ? 2.0 * mKp : mKp) * e, -kPMax, kPMax); // scorta che manca: si reagisce prima
            mRatio = 1.0 + mDrift + p;
            mState = kTracking;
            mSnapping = false;
            mInBand = e == 0.0 ? mInBand + 1 : 0;
            return;
        }
        ++mInBand;
        if (!mSnapping) mRatio = 1.0 + mDrift; // la correzione di posizione è finita
        if (mState == kTracking && mInBand >= 2 && !mSnapping) {
            // nessuna deriva e scorta nella fascia: si torna alla copia identica appena la fase frazionaria è a zero
            const bool forward = m > static_cast<int64_t>(mMargin) + mBand / 2; // un po' di scorta in più: si accelera
            mRatio = 1.0 + (forward ? kSnapRate : -kSnapRate);
            mSnapping = true;
        }
    }

    void publish() noexcept {
        mStatState.store(mState, std::memory_order_relaxed);
        mStatMargin.store(mMargin, std::memory_order_relaxed);
        mStatPpm.store(static_cast<float>(mDrift * 1e6), std::memory_order_relaxed);
        mStatSource.store(mSource, std::memory_order_relaxed);
        if (mState != kPriming) mStatDelay.store(static_cast<float>(mLastWinMean + kHalf), std::memory_order_relaxed);
        mStatUnderruns.store(mUnderruns, std::memory_order_relaxed);
        mStatSplices.store(mSplices, std::memory_order_relaxed);
        mStatZeroMs.store(static_cast<float>(1000.0 * static_cast<double>(std::min<int64_t>(mZeroRun, int64_t{1} << 40)) / mFs),
                          std::memory_order_relaxed);
        mStatSignal.store(mHadSignal, std::memory_order_relaxed);
        mStatFlow.store(mPulledTotal > 0 ? static_cast<float>(100.0 * static_cast<double>(mPushedTotal) / static_cast<double>(mPulledTotal)) : 0.0f,
                        std::memory_order_relaxed);
    }

    BridgeSetup mSetup;
    DriftKernel mKernel;
    std::vector<float> mBuf;
    int mCap = 0, mMask = 0;
    double mFs = 48000.0;

    // parametri derivati
    int mFade = 96, mBand = 24, mWindow = 12000, mLearnFrames = 2880, mRelearnFrames = 480;
    int mStep = 48, mMarginMax = 720, mSpliceAbove = 192, mDefaultMargin = 96, mMarginStart = 96;
    double mKp = 1.0 / 48000.0;
    int64_t mCountMinFrames = 960000;

    // stato (solo thread audio dopo prepare)
    int64_t mWrite = 0;   // frame scritti dall'avvio
    int64_t mRead = 0;    // prossimo campione centrale da leggere
    double mFrac = 0.0;   // fase frazionaria del punto di lettura
    double mRatio = 1.0;  // frame d'ingresso consumati per frame d'uscita
    double mDrift = 0.0;  // deriva usata (timestamp o conteggio)
    int mSource = kDriftNone;
    bool mHintValid = false, mHintRejected = false;
    double mHint = 0.0;
    bool mCountRef = false;
    int64_t mCountW0 = 0, mCountP0 = 0;
    bool mSnapping = false;
    int mInBand = 0;
    int mState = kPriming;
    int mMargin = 96;
    float mGain = 0.0f;
    int64_t mSplicePending = 0;
    int mDrainLeft = 0, mLearnTarget = 0, mLearnPulls = 0;
    bool mLearnStarted = false;
    int64_t mLearned = 0, mLearnMin = INT64_MAX;
    int mWinFrames = 0;
    int64_t mWinMin = INT64_MAX, mPrevWinMin = INT64_MAX;
    double mWinSum = 0.0, mLastWinMean = 0.0;
    int mWinCount = 0;
    int mUnderruns = 0, mSplices = 0;
    int64_t mZeroRun = 0;
    bool mHadSignal = false;
    int64_t mPushedTotal = 0, mPulledTotal = 0, mOverflowFrames = 0;

    // pubblicate
    std::atomic<float> mPeak[kMaxChannels] = {};
    std::atomic<int> mStatState{kPriming}, mStatMargin{0}, mStatUnderruns{0}, mStatSplices{0}, mStatSource{kDriftNone};
    std::atomic<float> mStatPpm{0.0f}, mStatDelay{0.0f}, mStatZeroMs{0.0f}, mStatFlow{0.0f};
    std::atomic<bool> mStatSignal{false};
};

} // namespace engine

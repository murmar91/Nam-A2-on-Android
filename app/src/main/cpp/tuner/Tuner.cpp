// Tuner.cpp — vedi Tuner.h.
#include "Tuner.h"

#include <algorithm>
#include <chrono>
#include <cmath>
#include <cstring>

namespace tuner {

namespace {
constexpr double kPi = 3.14159265358979323846;
constexpr double kTargetRate = 24000.0; // frequenza di analisi dopo la decimazione
constexpr float kMinLevelDb = -72.0f;   // sotto questo livello RMS non si analizza
constexpr double kMinFreq = 27.0, kMaxFreq = 1400.0; // da B0 (basso 5 corde) a ~F6
constexpr float kYinThreshold = 0.15f, kYinReject = 0.40f;

inline float dbOf(double a) { return a > 1e-12 ? static_cast<float>(20.0 * std::log10(a)) : -240.0f; }
} // namespace

Tuner::Tuner() : mRing(new std::atomic<float>[kRingSize]) {
    for (uint32_t i = 0; i < kRingSize; ++i) mRing[i].store(0.0f, std::memory_order_relaxed);
    for (int i = 0; i < kNumTunerFields; ++i) mResult[i] = 0.0f;
    mResult[kTfDiagBase + kTdRecord] = -1.0f;
    mResult[kTfMonoAge] = 999.0f;
    mResult[kTfLevelDb] = -120.0f;
}

Tuner::~Tuner() { setEnabled(false); }

// ------------------------------------------------------------------------------------ thread audio

void Tuner::push(const float* x, int n) noexcept {
    if (!mEnabled.load(std::memory_order_relaxed)) return;
    const uint64_t w = mWritePos.load(std::memory_order_relaxed); // unico scrittore
    for (int i = 0; i < n; ++i) mRing[(w + static_cast<uint64_t>(i)) & (kRingSize - 1)].store(x[i], std::memory_order_relaxed);
    mWritePos.store(w + static_cast<uint64_t>(n), std::memory_order_release);
}

// ------------------------------------------------------------------------------------ controllo

void Tuner::setEnabled(bool on) {
    if (on) {
        if (mThread.joinable()) return;
        {
            std::lock_guard<std::mutex> lk(mConfigMutex);
            mReset = true;
        }
        mValidFrom.store(mWritePos.load(std::memory_order_acquire), std::memory_order_relaxed);
        clearResults(); // niente letture della sessione precedente fino alla prima analisi
        mEnabled.store(true, std::memory_order_relaxed);
        {
            std::lock_guard<std::mutex> lk(mWakeMutex);
            mStop = false;
        }
        mThread = std::thread(&Tuner::worker, this);
    } else {
        mEnabled.store(false, std::memory_order_relaxed);
        if (!mThread.joinable()) return;
        {
            std::lock_guard<std::mutex> lk(mWakeMutex);
            mStop = true;
        }
        mWake.notify_all();
        mThread.join();
    }
}

void Tuner::clearResults() {
    std::lock_guard<std::mutex> lk(mResultMutex);
    mResult[kTfMonoActive] = 0.0f;
    mResult[kTfMonoFreq] = 0.0f;
    mResult[kTfMonoConfidence] = 0.0f;
    mResult[kTfMonoAge] = 999.0f;
    mResult[kTfLevelDb] = -120.0f;
}

void Tuner::getState(float* out, int n) {
    std::lock_guard<std::mutex> lk(mResultMutex);
    std::memcpy(out, mResult, sizeof(float) * static_cast<size_t>(std::clamp(n, 0, static_cast<int>(kNumTunerFields))));
}

void Tuner::worker() {
    auto last = std::chrono::steady_clock::now();
    std::unique_lock<std::mutex> lk(mWakeMutex);
    while (!mStop) {
        lk.unlock();
        const auto now = std::chrono::steady_clock::now();
        analyzeOnce(std::chrono::duration<double>(now - last).count());
        last = now;
        lk.lock();
        mWake.wait_for(lk, std::chrono::milliseconds(40), [this] { return mStop; });
    }
}

// ------------------------------------------------------------------------------------ analisi

void Tuner::ensureDecimator(double sr) {
    if (sr == mDecFor) return;
    mDecFor = sr;
    mDecFactor = std::max(1, static_cast<int>(std::lround(sr / kTargetRate)));
    mDecRate = sr / mDecFactor;
    mFir.clear();
    if (mDecFactor > 1) {
        // Passa-basso FIR (sinc finestrata Blackman), taglio a 0,42 della nuova frequenza: le fondamentali
        // (< 1,4 kHz) e le prime armoniche restano intatte, l'aliasing finisce sopra la banda analizzata.
        const int taps = 24 * mDecFactor + 1;
        const double fc = 0.42 / mDecFactor;
        mFir.resize(taps);
        double sum = 0.0;
        for (int k = 0; k < taps; ++k) {
            const double m = k - (taps - 1) * 0.5;
            const double sinc = m == 0.0 ? 2.0 * fc : std::sin(2.0 * kPi * fc * m) / (kPi * m);
            const double w = 0.42 - 0.5 * std::cos(2.0 * kPi * k / (taps - 1)) + 0.08 * std::cos(4.0 * kPi * k / (taps - 1));
            mFir[k] = static_cast<float>(sinc * w);
            sum += sinc * w;
        }
        for (auto& h : mFir) h = static_cast<float>(h / sum);
    }
    mMonoHistN = 0;
}

int Tuner::fetchDecimated(int outCount) {
    const int D = mDecFactor;
    const int taps = static_cast<int>(mFir.size());
    const int rawCount = outCount * D + std::max(0, taps - 1);
    if (static_cast<int>(mRaw.size()) < rawCount) mRaw.resize(rawCount);
    if (static_cast<int>(mDec.size()) < outCount) mDec.resize(outCount);

    const uint64_t w = mWritePos.load(std::memory_order_acquire);
    const uint64_t from = mValidFrom.load(std::memory_order_relaxed);
    const int64_t start = static_cast<int64_t>(w) - rawCount;
    for (int i = 0; i < rawCount; ++i) {
        const int64_t p = start + i;
        mRaw[i] = (p < 0 || static_cast<uint64_t>(p) < from) ? 0.0f
                                                              : mRing[static_cast<uint64_t>(p) & (kRingSize - 1)].load(std::memory_order_relaxed);
    }
    if (D == 1) std::memcpy(mDec.data(), mRaw.data(), sizeof(float) * outCount);
    else {
        const float* h = mFir.data();
        for (int j = 0; j < outCount; ++j) {
            const float* x = mRaw.data() + static_cast<size_t>(j) * D;
            float acc = 0.0f;
            for (int k = 0; k < taps; ++k) acc += h[k] * x[k];
            mDec[j] = acc;
        }
    }
    const int64_t validRaw = static_cast<int64_t>(w - std::min(w, from)) - std::max(0, taps - 1);
    return static_cast<int>(std::clamp<int64_t>(validRaw / D, 0, outCount));
}

void Tuner::analyzeOnce(double dt) {
    const auto t0 = std::chrono::steady_clock::now();
    captureRecording();
    bool reset;
    {
        std::lock_guard<std::mutex> lk(mConfigMutex);
        reset = mReset;
        mReset = false;
    }
    if (reset) {
        mAnalyses = 0.0;
        mMonoHistN = 0;
        mMonoActive = false;
        mMonoAge = 999.0;
        mMonoLogF = 0.0f;
    }
    ensureDecimator(mSampleRate.load(std::memory_order_relaxed));

    analyzeMono(dt);
    mAnalyses += 1.0;
    mAnalysisMs = std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now() - t0).count();

    std::lock_guard<std::mutex> lk(mResultMutex);
    mResult[kTfMonoActive] = mMonoActive ? 1.0f : 0.0f;
    mResult[kTfMonoFreq] = mMonoLogF != 0.0f ? std::exp2(mMonoLogF) : 0.0f;
    mResult[kTfMonoConfidence] = mMonoConf;
    mResult[kTfMonoAge] = static_cast<float>(std::min(mMonoAge, 999.0));
    mResult[kTfLevelDb] = mLevelDb;
    float* d = mResult + kTfDiagBase;
    d[kTdAnalyses] = static_cast<float>(mAnalyses);
    d[kTdBufferSec] = static_cast<float>(mBufferSec);
    d[kTdSampleRate] = static_cast<float>(mSampleRate.load(std::memory_order_relaxed));
    d[kTdAnalysisMs] = static_cast<float>(mAnalysisMs);
    d[kTdRecord] = mRecProgress;
}

// ------------------------------------------------------------------------------------ registrazione per la diagnosi

void Tuner::startRecording(double seconds) {
    const double sr = mSampleRate.load(std::memory_order_relaxed);
    const size_t n = static_cast<size_t>(std::clamp(seconds, 1.0, 30.0) * sr);
    std::lock_guard<std::mutex> lk(mRecMutex);
    mRec.assign(n, 0.0f); // allocazione qui (thread UI), mai nel thread di analisi
    mRecFill = 0;
    mRecRead = mWritePos.load(std::memory_order_acquire);
    mRecRate = sr;
    mRecActive = true;
}

void Tuner::captureRecording() {
    std::lock_guard<std::mutex> lk(mRecMutex);
    if (!mRecActive) {
        mRecProgress = mRecFill > 0 ? 1.0f : -1.0f;
        return;
    }
    const uint64_t w = mWritePos.load(std::memory_order_acquire);
    // Se l'analisi fosse rimasta indietro più del ring, si riparte dai campioni ancora presenti
    const uint64_t oldest = w > kRingSize - 4096 ? w - (kRingSize - 4096) : 0;
    for (uint64_t p = std::max(mRecRead, oldest); p < w && mRecFill < mRec.size(); ++p)
        mRec[mRecFill++] = mRing[p & (kRingSize - 1)].load(std::memory_order_relaxed);
    mRecRead = w;
    if (mRecFill >= mRec.size()) mRecActive = false;
    mRecProgress = mRecActive ? static_cast<float>(mRecFill) / static_cast<float>(std::max<size_t>(1, mRec.size())) : 1.0f;
}

bool Tuner::takeRecording(std::vector<float>& out, double& rate) {
    std::lock_guard<std::mutex> lk(mRecMutex);
    if (mRecActive || mRecFill == 0) return false;
    out.assign(mRec.begin(), mRec.begin() + static_cast<std::ptrdiff_t>(mRecFill));
    rate = mRecRate;
    mRec.clear();
    mRec.shrink_to_fit();
    mRecFill = 0;
    mRecProgress = -1.0f;
    return true;
}

// Magnitudine della DFT (finestra Hann) degli ultimi L campioni alla frequenza f (non vincolata ai bin).
static double dftMag(const float* x, int L, double f, double fs) {
    const double w = 2.0 * kPi * f / fs;
    const double cw = std::cos(w), sw = std::sin(w);
    const double ch = std::cos(2.0 * kPi / L), sh = std::sin(2.0 * kPi / L);
    double re = 0.0, im = 0.0;
    double pr = 1.0, pi = 0.0;              // e^{-i w j}
    double hr = std::cos(kPi / L), hi = std::sin(kPi / L); // e^{i 2π (j+0.5)/L} per la finestra
    for (int j = 0; j < L; ++j) {
        const double win = 0.5 - 0.5 * hr;
        const double v = win * x[j];
        re += v * pr;
        im += v * pi;
        const double npr = pr * cw + pi * sw;
        pi = pi * cw - pr * sw;
        pr = npr;
        const double nhr = hr * ch - hi * sh;
        hi = hi * ch + hr * sh;
        hr = nhr;
    }
    return std::sqrt(re * re + im * im);
}

double Tuner::refineFundamental(const float* buf, int available, double fs, double fy) const {
    // Finestra di almeno 8 periodi (risolve la fondamentale dalla 2ª armonica), fra 0,12 e 0,30 s
    const int L = std::min(available, static_cast<int>(std::clamp(8.0 / fy, 0.12, 0.30) * fs));
    if (L < 64) return fy;
    const float* x = buf + (available - L);
    // Fondamentale debole (raro su chitarra elettrica): si usa la 2ª armonica
    const double m1 = dftMag(x, L, fy, fs), m2 = dftMag(x, L, 2.0 * fy, fs);
    const int h = (m1 >= 0.15 * m2 || 2.0 * fy > 0.45 * fs) ? 1 : 2;
    double fc = h * fy;
    double step = 0.5 * fs / L; // mezzo bin
    for (int it = 0; it < 4; ++it) {
        const double a = std::log(dftMag(x, L, fc - step, fs) + 1e-30);
        const double b = std::log(dftMag(x, L, fc, fs) + 1e-30);
        const double c = std::log(dftMag(x, L, fc + step, fs) + 1e-30);
        const double den = a - 2.0 * b + c;
        double d = den < 0.0 ? 0.5 * (a - c) / den : (a > c ? -1.0 : 1.0);
        d = std::clamp(d, -1.0, 1.0);
        fc += d * step;
        step *= 0.35;
    }
    const double f = fc / h;
    return std::abs(1200.0 * std::log2(f / fy)) < 30.0 ? f : fy;
}

// ---- cromatico (YIN) ----

void Tuner::analyzeMono(double dt) {
    const double fs = mDecRate;
    const int maxLag = static_cast<int>(std::ceil(fs / kMinFreq)) + 2;
    const int minLag = std::max(2, static_cast<int>(std::floor(fs / kMaxFreq)));
    const int W = static_cast<int>(std::lround(0.08 * fs));
    const int total = W + maxLag + 1;
    const int refineMax = static_cast<int>(0.30 * fs); // finestra massima del raffinamento spettrale
    const int fetched = std::max(total, refineMax);
    const int valid = fetchDecimated(fetched);
    mBufferSec = valid / fs;
    const float* x = mDec.data() + (fetched - total);

    // Livello sugli ultimi W campioni
    double e = 0.0;
    for (int j = total - W; j < total; ++j) e += static_cast<double>(x[j]) * x[j];
    mLevelDb = dbOf(std::sqrt(e / W));

    bool found = false;
    double freq = 0.0;
    float conf = 0.0f;
    if (valid >= total && mLevelDb > kMinLevelDb) {
        if (static_cast<int>(mYinD.size()) < maxLag + 1) mYinD.resize(maxLag + 1);
        float* d = mYinD.data();
        d[0] = 0.0f;
        for (int tau = 1; tau <= maxLag; ++tau) {
            const float* a = x;
            const float* b = x + tau;
            float acc = 0.0f;
            for (int j = 0; j < W; ++j) { const float v = a[j] - b[j]; acc += v * v; }
            d[tau] = acc;
        }
        // Differenza media cumulativa normalizzata (CMNDF)
        if (static_cast<int>(mYinN.size()) < maxLag + 1) mYinN.resize(maxLag + 1);
        float* norm = mYinN.data();
        norm[0] = 1.0f;
        double cum = 0.0;
        for (int tau = 1; tau <= maxLag; ++tau) {
            cum += d[tau];
            norm[tau] = cum > 0.0 ? static_cast<float>(d[tau] * tau / cum) : 1.0f;
        }
        int best = -1, tauSel = -1;
        float bestVal = 1e9f;
        for (int tau = minLag; tau < maxLag; ++tau) {
            if (norm[tau] < kYinThreshold) {
                while (tau + 1 < maxLag && norm[tau + 1] < norm[tau]) ++tau;
                tauSel = tau;
                break;
            }
            if (norm[tau] < bestVal) { bestVal = norm[tau]; best = tau; }
        }
        if (tauSel < 0 && best >= 0 && bestVal < kYinReject) tauSel = best;
        if (tauSel > minLag && tauSel < maxLag) {
            // Interpolazione parabolica sulla funzione differenza (non normalizzata): minimo sub-campione
            const double a = d[tauSel - 1], b = d[tauSel], cc = d[tauSel + 1];
            const double den = a - 2.0 * b + cc;
            double delta = den > 0.0 ? 0.5 * (a - cc) / den : 0.0;
            delta = std::clamp(delta, -1.0, 1.0);
            const double period = tauSel + delta;
            freq = fs / period;
            conf = std::clamp(1.0f - norm[tauSel], 0.0f, 1.0f);
            found = freq >= kMinFreq * 0.97 && freq <= kMaxFreq * 1.03;
            // Il periodo YIN risente di tutte le parziali, che su una corda reale sono crescenti (inarmonicità):
            // la lettura finale è la frequenza della fondamentale, misurata nello spettro attorno alla stima YIN.
            // (i campioni validi sono gli ULTIMI del buffer: subito dopo l'apertura i primi sono ancora zeri)
            if (found) {
                const int avail = std::min(valid, fetched);
                freq = refineFundamental(mDec.data() + (fetched - avail), avail, fs, freq);
            }
        }
    }

    if (!found) {
        mMonoActive = false;
        mMonoHistN = 0;
        mMonoAge += dt;
        return;
    }
    // Mediana sulle ultime 3 analisi (elimina errori d'ottava isolati) + media esponenziale in log2
    const float lf = static_cast<float>(std::log2(freq));
    if (mMonoHistN < 3) mMonoHist[mMonoHistN++] = lf;
    else { mMonoHist[0] = mMonoHist[1]; mMonoHist[1] = mMonoHist[2]; mMonoHist[2] = lf; }
    float med = lf;
    if (mMonoHistN == 3) {
        float s[3] = {mMonoHist[0], mMonoHist[1], mMonoHist[2]};
        std::sort(s, s + 3);
        med = s[1];
    }
    // Nota nuova (scarto > 30 cent): si salta subito; altrimenti filtro.
    if (!mMonoActive && mMonoAge > 0.3) mMonoLogF = lf;
    else if (std::abs(med - mMonoLogF) * 1200.0f > 30.0f) {
        if (std::abs(lf - med) * 1200.0f < 30.0f) mMonoLogF = med; // la nuova nota è confermata
    } else mMonoLogF += 0.35f * (med - mMonoLogF);
    mMonoActive = true;
    mMonoAge = 0.0;
    mMonoConf = conf;
}

} // namespace tuner

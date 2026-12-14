// TrackAnalyzer.cpp — vedi TrackAnalyzer.h
#include "TrackAnalyzer.h"

#include <algorithm>
#include <cmath>
#include <numeric>

namespace player {

namespace {
constexpr double kPi = 3.14159265358979323846;
constexpr float kLogGain = 1000.0f;          // log(1 + 1000·|X|): logaritmico sopra ~−60 dB, lineare sotto
constexpr double kLowBandHz = 150.0;         // inviluppo dei bassi (cassa): sotto 150 Hz
constexpr double kChromaMinHz = 50.0, kChromaMaxHz = 2500.0;
constexpr double kTuneMinHz = 150.0, kTuneMaxHz = 2500.0;
constexpr double kBassMaxHz = 250.0;
constexpr float kPeakRel = 0.01f;            // picchi fino a 40 dB sotto il più forte della finestra…
constexpr float kPeakFloor = 1e-4f;          // …e sopra −80 dBFS
constexpr double kTightness = 100.0;         // quanto i battiti restano vicini al periodo (librosa: 100)
constexpr double kBeatOffsetSec = 0.0;       // ritocco fisso dei battiti (misurato con i clic dei test)

std::vector<float> hann(int n) {
    std::vector<float> w(static_cast<size_t>(n));
    for (int i = 0; i < n; ++i) w[static_cast<size_t>(i)] = static_cast<float>(0.5 - 0.5 * std::cos(2.0 * kPi * i / n));
    return w;
}

double median(std::vector<double> v) {
    if (v.empty()) return 0.0;
    const size_t m = v.size() / 2;
    std::nth_element(v.begin(), v.begin() + static_cast<long>(m), v.end());
    double x = v[m];
    if (v.size() % 2 == 0) {
        std::nth_element(v.begin(), v.begin() + static_cast<long>(m - 1), v.end());
        x = 0.5 * (x + v[m - 1]);
    }
    return x;
}

/// Inviluppo degli attacchi senza la sua media lenta (finestra ±0,5 s), solo la parte positiva.
std::vector<double> highPassed(const std::vector<float>& onset, double fps) {
    const int n = static_cast<int>(onset.size());
    const int h = std::max(1, static_cast<int>(std::lround(fps * 0.5)));
    std::vector<double> ps(static_cast<size_t>(n) + 1, 0.0);
    for (int i = 0; i < n; ++i) ps[static_cast<size_t>(i) + 1] = ps[static_cast<size_t>(i)] + onset[static_cast<size_t>(i)];
    std::vector<double> x(static_cast<size_t>(n));
    for (int t = 0; t < n; ++t) {
        const int a = std::max(0, t - h), b = std::min(n, t + h + 1);
        const double m = (ps[static_cast<size_t>(b)] - ps[static_cast<size_t>(a)]) / (b - a);
        x[static_cast<size_t>(t)] = std::max(0.0, onset[static_cast<size_t>(t)] - m);
    }
    return x;
}

/// Correlazione di Pearson fra il cromagramma e il profilo ruotato sulla tonica.
double pearson(const std::array<double, 12>& c, const std::array<double, 12>& prof, int tonic) {
    double mc = 0, mp = 0;
    for (int i = 0; i < 12; ++i) { mc += c[static_cast<size_t>(i)]; mp += prof[static_cast<size_t>(i)]; }
    mc /= 12; mp /= 12;
    double sxy = 0, sxx = 0, syy = 0;
    for (int i = 0; i < 12; ++i) {
        const double x = c[static_cast<size_t>(i)] - mc;
        const double y = prof[static_cast<size_t>((i - tonic + 12) % 12)] - mp;
        sxy += x * y; sxx += x * x; syy += y * y;
    }
    return (sxx > 0 && syy > 0) ? sxy / std::sqrt(sxx * syy) : 0.0;
}
} // namespace

// Krumhansl–Kessler (1982) e Temperley (2001, corpus Kostka–Payne): tonica = indice 0.
const std::array<double, 12> kKeyMajorKK = {6.35, 2.23, 3.48, 2.33, 4.38, 4.09, 2.52, 5.19, 2.39, 3.66, 2.29, 2.88};
const std::array<double, 12> kKeyMinorKK = {6.33, 2.68, 3.52, 5.38, 2.60, 3.53, 2.54, 4.75, 3.98, 2.69, 3.34, 3.17};
const std::array<double, 12> kKeyMajorTemperley = {0.748, 0.060, 0.488, 0.082, 0.670, 0.460, 0.096, 0.715, 0.104, 0.366, 0.057, 0.400};
const std::array<double, 12> kKeyMinorTemperley = {0.712, 0.084, 0.474, 0.618, 0.049, 0.460, 0.105, 0.747, 0.404, 0.067, 0.133, 0.330};

std::vector<double> packAnalysis(const TrackAnalysis& r) {
    std::vector<double> v(static_cast<size_t>(kAnHeader) + r.beats.size(), 0.0);
    v[kAnOk] = r.ok ? 1.0 : 0.0;
    v[kAnSeconds] = r.seconds;
    v[kAnBpm] = r.bpm;
    v[kAnBpmConfidence] = r.bpmConfidence;
    v[kAnDownbeat4] = r.downbeat4;
    v[kAnDownbeat3] = r.downbeat3;
    v[kAnKeyTonic] = r.keyTonic;
    v[kAnKeyMinor] = r.keyMinor ? 1.0 : 0.0;
    v[kAnKeyConfidence] = r.keyConfidence;
    v[kAnAltTonic] = r.altTonic;
    v[kAnAltMinor] = r.altMinor ? 1.0 : 0.0;
    v[kAnTuningCents] = r.tuningCents;
    v[kAnTuningConfidence] = r.tuningConfidence;
    v[kAnBeatCount] = static_cast<double>(r.beats.size());
    std::copy(r.beats.begin(), r.beats.end(), v.begin() + kAnHeader);
    return v;
}

// =====================================================================================================
// Ingresso
// =====================================================================================================

void TrackAnalyzer::begin(double sampleRate) {
    mSr = sampleRate > 1000.0 ? sampleRate : 44100.0;
    mDec = std::max(1, static_cast<int>(std::lround(mSr / kTargetRate)));
    mAr = mSr / mDec;
    // filtro triangolare (due medie mobili di mDec campioni): somma dei pesi = 1
    const int taps = 2 * mDec - 1;
    mDecWeights.assign(static_cast<size_t>(taps), 0.0f);
    for (int j = 0; j < taps; ++j)
        mDecWeights[static_cast<size_t>(j)] = static_cast<float>(std::min(j + 1, taps - j)) / static_cast<float>(mDec * mDec);
    mDecHist.assign(static_cast<size_t>(taps), 0.0f);
    mDecPos = 0; mDecPhase = 0; mDecIn = 0;

    mRing.assign(kRing, 0.0f);
    mWritten = 0;
    mNextOnsetEnd = kOnsetN;
    mNextChromaEnd = kChromaN;
    if (mFftO.size() != kOnsetN) mFftO.init(kOnsetN);
    if (mFftC.size() != kChromaN) mFftC.init(kChromaN);
    mWinO = hann(kOnsetN);
    mWinC = hann(kChromaN);
    mScaleO = 2.0f / std::accumulate(mWinO.begin(), mWinO.end(), 0.0f);
    mScaleC = 2.0f / std::accumulate(mWinC.begin(), mWinC.end(), 0.0f);
    mFrame.assign(kChromaN, 0.0f);
    mRe.assign(kChromaN / 2 + 1, 0.0f);
    mIm.assign(kChromaN / 2 + 1, 0.0f);
    mMag.assign(kChromaN / 2 + 1, 0.0f);
    mPrevLog.assign(static_cast<size_t>(kOnsetLag) * (kOnsetN / 2 + 1), 0.0f);
    mOnsetCount = 0;
    mOnset.clear(); mOnsetLow.clear(); mChroma.clear();
    mOnset.reserve(40000); mOnsetLow.reserve(40000); mChroma.reserve(4000);
    mFine.fill(0.0); mBass.fill(0.0); mTune.fill(0.0);
    mSumSq = 0.0;
    mSamples = 0;
}

void TrackAnalyzer::append(const int16_t* stereo, int64_t frames) {
    if (mRing.empty() || stereo == nullptr) return;
    constexpr float k = 1.0f / 65536.0f; // (l + r) / 2 / 32768
    const int taps = static_cast<int>(mDecHist.size());
    for (int64_t i = 0; i < frames; ++i) {
        const float m = (static_cast<float>(stereo[2 * i]) + static_cast<float>(stereo[2 * i + 1])) * k;
        mSumSq += static_cast<double>(m) * m;
        ++mSamples;
        if (mDec == 1) { push(m); continue; }
        mDecHist[static_cast<size_t>(mDecPos)] = m;
        if (++mDecPos == taps) mDecPos = 0;
        ++mDecIn;
        if (++mDecPhase == mDec) {
            mDecPhase = 0;
            // mDecPos punta al campione più vecchio
            float acc = 0.0f;
            int p = mDecPos;
            for (int j = 0; j < taps; ++j) {
                acc += mDecWeights[static_cast<size_t>(j)] * mDecHist[static_cast<size_t>(p)];
                if (++p == taps) p = 0;
            }
            push(acc);
        }
    }
}

void TrackAnalyzer::push(float x) {
    mRing[static_cast<size_t>(mWritten & (kRing - 1))] = x;
    ++mWritten;
    if (mWritten == mNextOnsetEnd) { onsetFrame(); mNextOnsetEnd += kOnsetHop; }
    if (mWritten == mNextChromaEnd) { chromaFrame(); mNextChromaEnd += kChromaHop; }
}

void TrackAnalyzer::onsetFrame() {
    const int64_t start = mWritten - kOnsetN;
    for (int i = 0; i < kOnsetN; ++i)
        mFrame[static_cast<size_t>(i)] = mRing[static_cast<size_t>((start + i) & (kRing - 1))] * mWinO[static_cast<size_t>(i)];
    mFftO.forward(mFrame.data(), mRe.data(), mIm.data());
    constexpr int bins = kOnsetN / 2 + 1;
    // spettro di kOnsetLag frame fa (sovrapposizione 50 %), con un massimo su 3 bin: il vibrato non conta come attacco
    float* prev = &mPrevLog[static_cast<size_t>(mOnsetCount % kOnsetLag) * bins];
    const int lowMax = std::max(1, static_cast<int>(kLowBandHz * kOnsetN / mAr));
    float flux = 0.0f, fluxLow = 0.0f;
    for (int kb = 0; kb < bins; ++kb) {
        const float re = mRe[static_cast<size_t>(kb)], im = mIm[static_cast<size_t>(kb)];
        mMag[static_cast<size_t>(kb)] = std::log1p(kLogGain * mScaleO * std::sqrt(re * re + im * im));
    }
    if (mOnsetCount >= kOnsetLag) {
        for (int kb = 1; kb < bins - 1; ++kb) {
            const float ref = std::max({prev[kb - 1], prev[kb], prev[kb + 1]});
            const float d = mMag[static_cast<size_t>(kb)] - ref;
            if (d > 0.0f) {
                flux += d;
                if (kb <= lowMax) fluxLow += d;
            }
        }
    }
    std::copy(mMag.begin(), mMag.begin() + bins, prev);
    ++mOnsetCount;
    mOnset.push_back(flux);
    mOnsetLow.push_back(fluxLow);
}

void TrackAnalyzer::chromaFrame() {
    const int64_t start = mWritten - kChromaN;
    for (int i = 0; i < kChromaN; ++i)
        mFrame[static_cast<size_t>(i)] = mRing[static_cast<size_t>((start + i) & (kRing - 1))] * mWinC[static_cast<size_t>(i)];
    mFftC.forward(mFrame.data(), mRe.data(), mIm.data());
    const double binHz = mAr / kChromaN;
    const int kmin = std::max(2, static_cast<int>(std::ceil(kChromaMinHz / binHz)));
    const int kmax = std::min(kChromaN / 2 - 2, static_cast<int>(kChromaMaxHz / binHz));
    float top = 0.0f;
    for (int kb = kmin - 2; kb <= kmax + 2; ++kb) {
        const float re = mRe[static_cast<size_t>(kb)], im = mIm[static_cast<size_t>(kb)];
        const float m = mScaleC * std::sqrt(re * re + im * im);
        mMag[static_cast<size_t>(kb)] = m;
        if (kb >= kmin && kb <= kmax) top = std::max(top, m);
    }
    std::array<float, 12> frame{};
    const float thr = std::max(kPeakFloor, top * kPeakRel);
    if (top > kPeakFloor) {
        for (int kb = kmin; kb <= kmax; ++kb) {
            const float c = mMag[static_cast<size_t>(kb)];
            if (c <= thr || c <= mMag[static_cast<size_t>(kb) - 1] || c < mMag[static_cast<size_t>(kb) + 1] ||
                c <= mMag[static_cast<size_t>(kb) - 2] || c < mMag[static_cast<size_t>(kb) + 2]) continue;
            // posizione e ampiezza del picco: parabola sui logaritmi dei tre bin
            const double a = std::log(mMag[static_cast<size_t>(kb) - 1] + 1e-12), b = std::log(c + 1e-12),
                         g = std::log(mMag[static_cast<size_t>(kb) + 1] + 1e-12);
            const double den = a - 2.0 * b + g;
            const double delta = den < 0.0 ? std::clamp(0.5 * (a - g) / den, -0.5, 0.5) : 0.0;
            const double f = (kb + delta) * binHz;
            const double amp = std::exp(b - 0.25 * (a - g) * delta);
            const double midi = 69.0 + 12.0 * std::log2(f / 440.0);
            const double near = std::round(midi);
            const double dev = midi - near; // −0,5..0,5 semitoni
            const double w = std::sqrt(amp);
            if (f >= kTuneMinHz && f <= kTuneMaxHz) {
                const double fw = std::clamp((f - kTuneMinHz) / kTuneMinHz, 0.0, 1.0); // bassi meno precisi
                int bin = static_cast<int>(std::floor((dev + 0.5) * 100.0));
                bin = std::clamp(bin, 0, 99);
                mTune[static_cast<size_t>(bin)] += w * (0.25 + 0.75 * fw);
            }
            // cromagramma fine del brano: 10 cent per classe, la classe 0 centrata sul Do
            const double pos = std::fmod(midi * 10.0 + 0.5 + 1200.0 * 10.0, 120.0);
            mFine[static_cast<size_t>(std::clamp(static_cast<int>(pos), 0, 119))] += w;
            // cromagramma della finestra (griglia del La 440, pesi morbidi verso il confine fra due classi)
            const int pc = ((static_cast<int>(near) % 12) + 12) % 12;
            const double soft = std::cos(kPi * dev);
            frame[static_cast<size_t>(pc)] += static_cast<float>(amp * soft * soft);
            if (f <= kBassMaxHz) mBass[static_cast<size_t>(pc)] += w * soft * soft;
        }
    }
    mChroma.push_back(frame);
}

// =====================================================================================================
// Parti pure
// =====================================================================================================

double TrackAnalyzer::estimateTempo(const std::vector<float>& onset, double fps, double& conf) {
    conf = 0.0;
    const int n = static_cast<int>(onset.size());
    if (n < static_cast<int>(fps * 6.0)) return 0.0;
    std::vector<double> x = highPassed(onset, fps);
    double mean = 0.0;
    for (double v : x) mean += v;
    mean /= n;
    for (double& v : x) v -= mean;
    const int tmin = std::max(2, static_cast<int>(std::floor(60.0 * fps / kMaxBpm)));
    const int tmax = std::min(n / 2, static_cast<int>(std::ceil(60.0 * fps / kMinBpm)) + 1);
    if (tmax <= tmin + 2) return 0.0;
    std::vector<double> r(static_cast<size_t>(tmax) + 2, 0.0);
    for (int tau = 0; tau <= tmax + 1; ++tau) {
        if (tau > 0 && tau < tmin - 1) continue;
        double s = 0.0;
        for (int t = 0; t + tau < n; ++t) s += x[static_cast<size_t>(t)] * x[static_cast<size_t>(t + tau)];
        r[static_cast<size_t>(tau)] = s / (n - tau);
    }
    if (r[0] <= 0.0) return 0.0;
    // preferenza morbida per i tempi "da contare" (log-normale attorno a 120 BPM, deviazione 1 ottava)
    int best = -1;
    double bestScore = -1e300;
    for (int tau = tmin; tau <= tmax; ++tau) {
        const double bpm = 60.0 * fps / tau;
        const double z = std::log2(bpm / 120.0);
        const double score = r[static_cast<size_t>(tau)] * std::exp(-0.5 * z * z);
        if (score > bestScore) { bestScore = score; best = tau; }
    }
    if (best < 0 || r[static_cast<size_t>(best)] <= 0.0) return 0.0;
    double tf = best;
    if (best > tmin && best < tmax) {
        const double a = r[static_cast<size_t>(best) - 1], b = r[static_cast<size_t>(best)], c = r[static_cast<size_t>(best) + 1];
        const double den = a - 2.0 * b + c;
        if (den < 0.0) tf = best + std::clamp(0.5 * (a - c) / den, -0.5, 0.5);
    }
    conf = std::clamp(r[static_cast<size_t>(best)] / r[0], 0.0, 1.0);
    return 60.0 * fps / tf;
}

std::vector<double> TrackAnalyzer::trackBeats(const std::vector<float>& onset, double fps, double period) {
    std::vector<double> out;
    const int n = static_cast<int>(onset.size());
    if (n < 8 || !(period > 2.0)) return out;
    std::vector<double> x = highPassed(onset, fps);
    double ss = 0.0;
    for (double v : x) ss += v * v;
    const double sd = std::sqrt(ss / n);
    if (sd <= 0.0) return out;
    for (double& v : x) v /= sd;
    // punteggio locale: attacchi lisciati con una gaussiana larga un trentaduesimo del periodo
    const int hw = static_cast<int>(std::ceil(period));
    std::vector<double> kern(static_cast<size_t>(2 * hw + 1));
    for (int i = -hw; i <= hw; ++i) {
        const double z = i * 32.0 / period;
        kern[static_cast<size_t>(i + hw)] = std::exp(-0.5 * z * z);
    }
    std::vector<double> local(static_cast<size_t>(n), 0.0);
    for (int t = 0; t < n; ++t) {
        double s = 0.0;
        for (int i = -hw; i <= hw; ++i) {
            const int u = t + i;
            if (u >= 0 && u < n) s += x[static_cast<size_t>(u)] * kern[static_cast<size_t>(i + hw)];
        }
        local[static_cast<size_t>(t)] = s;
    }
    // programmazione dinamica (Ellis 2007): ogni battito guarda al precedente fra mezzo e due periodi
    const int lo = std::max(1, static_cast<int>(std::lround(period / 2.0)));
    const int hi = static_cast<int>(std::lround(period * 2.0));
    std::vector<double> pen(static_cast<size_t>(hi) + 1, 0.0);
    for (int d = lo; d <= hi; ++d) {
        const double l = std::log(d / period);
        pen[static_cast<size_t>(d)] = -kTightness * l * l;
    }
    std::vector<double> cum(static_cast<size_t>(n), 0.0);
    std::vector<int> back(static_cast<size_t>(n), -1);
    const double thresh = 0.01 * *std::max_element(local.begin(), local.end());
    bool first = true;
    for (int t = 0; t < n; ++t) {
        double best = -1e300;
        int bi = -1;
        for (int d = lo; d <= hi && t - d >= 0; ++d) {
            const double s = cum[static_cast<size_t>(t - d)] + pen[static_cast<size_t>(d)];
            if (s > best) { best = s; bi = t - d; }
        }
        cum[static_cast<size_t>(t)] = local[static_cast<size_t>(t)] + (bi >= 0 ? best : 0.0);
        if (first && local[static_cast<size_t>(t)] < thresh) back[static_cast<size_t>(t)] = -1;
        else { back[static_cast<size_t>(t)] = bi; first = false; }
    }
    // ultimo battito: l'ultimo massimo locale del punteggio cumulato sopra metà della mediana dei massimi
    std::vector<double> maxes;
    for (int t = 1; t < n - 1; ++t)
        if (cum[static_cast<size_t>(t)] > cum[static_cast<size_t>(t) - 1] && cum[static_cast<size_t>(t)] >= cum[static_cast<size_t>(t) + 1])
            maxes.push_back(cum[static_cast<size_t>(t)]);
    if (maxes.empty()) return out;
    const double med = median(maxes);
    int last = -1;
    for (int t = n - 2; t >= 1; --t) {
        const double c = cum[static_cast<size_t>(t)];
        if (c > cum[static_cast<size_t>(t) - 1] && c >= cum[static_cast<size_t>(t) + 1] && 2.0 * c > med) { last = t; break; }
    }
    if (last < 0) return out;
    std::vector<int> beats;
    for (int b = last; b >= 0; b = back[static_cast<size_t>(b)]) {
        beats.push_back(b);
        if (back[static_cast<size_t>(b)] >= b) break;
    }
    std::reverse(beats.begin(), beats.end());
    // via i battiti deboli all'inizio e alla fine (silenzio, coda): sotto metà del valore efficace
    if (beats.size() > 4) {
        const int nb = static_cast<int>(beats.size());
        const double w[5] = {0.0, 0.5, 1.0, 0.5, 0.0};
        std::vector<double> sm(static_cast<size_t>(nb), 0.0);
        double rms = 0.0;
        for (int i = 0; i < nb; ++i) {
            double s = 0.0;
            for (int j = -2; j <= 2; ++j) {
                const int u = i + j;
                if (u >= 0 && u < nb) s += w[j + 2] * local[static_cast<size_t>(beats[static_cast<size_t>(u)])];
            }
            sm[static_cast<size_t>(i)] = s;
            rms += s * s;
        }
        rms = std::sqrt(rms / nb);
        int a = 0, b = nb - 1;
        while (a < nb && sm[static_cast<size_t>(a)] <= 0.5 * rms) ++a;
        while (b > a && sm[static_cast<size_t>(b)] <= 0.5 * rms) --b;
        if (a <= b) beats = std::vector<int>(beats.begin() + a, beats.begin() + b + 1);
    }
    // posizione fine: parabola sul punteggio locale
    out.reserve(beats.size());
    for (int b : beats) {
        double pos = b;
        if (b > 0 && b < n - 1) {
            const double a = local[static_cast<size_t>(b) - 1], c0 = local[static_cast<size_t>(b)], c = local[static_cast<size_t>(b) + 1];
            const double den = a - 2.0 * c0 + c;
            if (den < 0.0 && c0 >= a && c0 >= c) pos += std::clamp(0.5 * (a - c) / den, -0.5, 0.5);
        }
        out.push_back(pos);
    }
    return out;
}

double TrackAnalyzer::metricalFactor(const std::vector<float>& onset, double fps, const std::vector<double>& beatFrames,
                                     double bpm, double* midRatio, double* altRatio) {
    const int nb = static_cast<int>(beatFrames.size());
    if (midRatio) *midRatio = 0.0;
    if (altRatio) *altRatio = 1.0;
    if (nb < 8) return 1.0;
    const std::vector<double> x = highPassed(onset, fps);
    const int n = static_cast<int>(x.size());
    auto strength = [&](double f) {
        const int c = static_cast<int>(std::lround(f));
        double m = 0.0;
        for (int u = c - 2; u <= c + 2; ++u) if (u >= 0 && u < n) m = std::max(m, x[static_cast<size_t>(u)]);
        return m;
    };
    double on = 0.0, mid = 0.0, even = 0.0, odd = 0.0;
    int ne = 0, no = 0;
    for (int i = 0; i < nb; ++i) {
        const double s = strength(beatFrames[static_cast<size_t>(i)]);
        on += s;
        (i % 2 == 0 ? even : odd) += s;
        (i % 2 == 0 ? ne : no) += 1;
        if (i + 1 < nb) mid += strength(0.5 * (beatFrames[static_cast<size_t>(i)] + beatFrames[static_cast<size_t>(i) + 1]));
    }
    on /= nb;
    mid /= (nb - 1);
    even /= std::max(1, ne);
    odd /= std::max(1, no);
    const double mr = on > 0.0 ? mid / on : 0.0;
    const double ar = std::max(even, odd) > 0.0 ? std::min(even, odd) / std::max(even, odd) : 1.0;
    if (midRatio) *midRatio = mr;
    if (altRatio) *altRatio = ar;
    // La maggior parte della musica sta fra 80 e 160 BPM: sotto gli 80 basta poco per raddoppiare, sopra serve che i
    // battiti siano tutti uguali (solo cassa: il rullante cade a metà) e che a metà ci sia un colpo forte.
    if (bpm * 2.0 <= 200.0 && ((bpm < 80.0 && mr > 0.18) || (bpm < 100.0 && mr > 0.4 && ar > 0.8) || (mr > 0.7 && ar > 0.8)))
        return 2.0;
    // battiti alterni molto deboli: sono gli ottavi (charleston), il battito vero è uno sì e uno no. Una cassa molto più
    // piano del rullante (o il contrario) dà rapporti attorno a 0,35-0,5: per questo la soglia è bassa.
    if (ar < 0.22 && bpm >= 120.0 && bpm * 0.5 >= 60.0) return 0.5;
    return 1.0;
}

int TrackAnalyzer::estimateKey(const std::array<double, 12>& chroma, bool& minor, double& conf, int& alt, bool& altMinor) {
    minor = false; conf = 0.0; alt = -1; altMinor = false;
    double sum = 0.0, mx = 0.0;
    for (double v : chroma) { sum += v; mx = std::max(mx, v); }
    if (sum <= 0.0 || mx <= sum / 12.0 * 1.05) return -1; // piatto: nessuna tonalità
    double r1 = -2.0, r2 = -2.0;
    int k1 = -1, k2 = -1;
    for (int key = 0; key < 24; ++key) {
        const int tonic = key % 12;
        const bool mi = key >= 12;
        const double r = 0.5 * (pearson(chroma, mi ? kKeyMinorKK : kKeyMajorKK, tonic) +
                                pearson(chroma, mi ? kKeyMinorTemperley : kKeyMajorTemperley, tonic));
        if (r > r1) { r2 = r1; k2 = k1; r1 = r; k1 = key; }
        else if (r > r2) { r2 = r; k2 = key; }
    }
    if (k1 < 0 || r1 <= 0.0) return -1;
    minor = k1 >= 12;
    if (k2 >= 0) { alt = k2 % 12; altMinor = k2 >= 12; }
    // sicura se la prima ipotesi è netta e somiglia davvero a un profilo
    conf = std::clamp((r1 - r2) / 0.12, 0.0, 1.0) * std::clamp((r1 - 0.3) / 0.4, 0.0, 1.0);
    return k1 % 12;
}

double TrackAnalyzer::estimateTuning(const std::array<double, 100>& hist, double& conf) {
    conf = 0.0;
    double total = 0.0;
    for (double v : hist) total += v;
    if (total <= 0.0) return 0.0;
    // lisciatura circolare (gaussiana, 3 cent) e moda
    std::array<double, 100> sm{};
    for (int i = 0; i < 100; ++i) {
        double s = 0.0;
        for (int j = -9; j <= 9; ++j) s += hist[static_cast<size_t>((i + j + 100) % 100)] * std::exp(-0.5 * (j / 3.0) * (j / 3.0));
        sm[static_cast<size_t>(i)] = s;
    }
    const int mode = static_cast<int>(std::max_element(sm.begin(), sm.end()) - sm.begin());
    // media pesata entro ±8 cent dalla moda (le armoniche 5 e 7 stanno più in là)
    double sw = 0.0, sx = 0.0, near = 0.0;
    for (int j = -12; j <= 12; ++j) {
        const double v = hist[static_cast<size_t>((mode + j + 100) % 100)];
        near += v;
        if (std::abs(j) <= 8) { sw += v; sx += v * j; }
    }
    double cents = (mode - 49.5) + (sw > 0.0 ? sx / sw : 0.0);
    if (cents >= 50.0) cents -= 100.0;
    if (cents < -50.0) cents += 100.0;
    const double frac = near / total; // a caso sarebbe 0,25
    conf = std::clamp((frac - 0.3) / 0.4, 0.0, 1.0);
    return cents;
}

// =====================================================================================================
// Fine brano
// =====================================================================================================

TrackAnalysis TrackAnalyzer::finish() {
    TrackAnalysis r;
    r.seconds = mSamples / mSr;
    const bool audible = mSamples > 0 && mSumSq / static_cast<double>(mSamples) > 1e-8; // sopra −80 dBFS efficaci
    if (r.seconds < 3.0 || !audible) {
        clear();
        return r;
    }
    r.ok = true;

    // accordatura
    double tconf = 0.0;
    r.tuningCents = estimateTuning(mTune, tconf);
    double tw = 0.0;
    for (double v : mTune) tw += v;
    r.tuningConfidence = tw > 1e-3 ? tconf : 0.0;

    // tonalità: cromagramma fine riportato sulla griglia del brano (accordatura), più i bassi
    const int shift = static_cast<int>(std::lround(r.tuningCents / 10.0));
    std::array<double, 12> chroma{};
    double cs = 0.0, bs = 0.0;
    for (int pc = 0; pc < 12; ++pc) {
        for (int j = -5; j <= 4; ++j) chroma[static_cast<size_t>(pc)] += mFine[static_cast<size_t>((pc * 10 + shift + j + 240) % 120)];
        cs += chroma[static_cast<size_t>(pc)];
        bs += mBass[static_cast<size_t>(pc)];
    }
    if (cs > 0.0) {
        for (int pc = 0; pc < 12; ++pc) {
            chroma[static_cast<size_t>(pc)] /= cs;
            if (bs > 0.0) chroma[static_cast<size_t>(pc)] += 0.5 * mBass[static_cast<size_t>(pc)] / bs;
        }
        r.keyTonic = estimateKey(chroma, r.keyMinor, r.keyConfidence, r.altTonic, r.altMinor);
    }

    // tempo e battiti
    const double fps = onsetFps();
    double conf = 0.0;
    double bpm0 = estimateTempo(mOnset, fps, conf);
    if (bpm0 > 0.0) {
        std::vector<double> bf = trackBeats(mOnset, fps, 60.0 * fps / bpm0);
        // metà o doppio? (cassa e rullante alternati spingono l'autocorrelazione verso la metà)
        const double factor = metricalFactor(mOnset, fps, bf, bpm0, &r.metricMid, &r.metricAlt);
        if (factor != 1.0) {
            bpm0 *= factor;
            bf = trackBeats(mOnset, fps, 60.0 * fps / bpm0);
        }
        r.beats.reserve(bf.size());
        for (double b : bf) r.beats.push_back((b * kOnsetHop + kOnsetN * 0.5) / mAr + kBeatOffsetSec);
        // tempo medio dagli intervalli fra i battiti (scartati quelli lontani dalla mediana: pause, cambi)
        std::vector<double> ibi;
        for (size_t i = 1; i < r.beats.size(); ++i) ibi.push_back(r.beats[i] - r.beats[i - 1]);
        const double med = median(ibi);
        double s = 0.0;
        int cnt = 0;
        for (double v : ibi) if (std::fabs(v - med) <= 0.12 * med) { s += v; ++cnt; }
        r.bpm = (cnt >= 4 && s > 0.0) ? 60.0 * cnt / s : bpm0;
        r.bpmConfidence = conf;

        // battere: cassa (bassi) e cambi d'accordo sui battiti
        const int nb = static_cast<int>(r.beats.size());
        if (nb >= 8 && !mChroma.empty()) {
            std::vector<double> low(static_cast<size_t>(nb), 0.0), chg(static_cast<size_t>(nb), 0.0);
            const int no = static_cast<int>(mOnsetLow.size());
            const int nc = static_cast<int>(mChroma.size());
            auto chromaAt = [&](double t0, double t1) {
                std::array<double, 12> c{};
                // finestra j centrata in (j·passo + N/2) / frequenza
                const int j0 = static_cast<int>(std::ceil((t0 * mAr - kChromaN * 0.5) / kChromaHop));
                const int j1 = static_cast<int>(std::floor((t1 * mAr - kChromaN * 0.5) / kChromaHop));
                int used = 0;
                for (int j = std::max(0, j0); j <= std::min(nc - 1, j1); ++j, ++used)
                    for (int p = 0; p < 12; ++p) c[static_cast<size_t>(p)] += mChroma[static_cast<size_t>(j)][static_cast<size_t>(p)];
                if (used == 0) {
                    const int j = std::clamp(static_cast<int>(std::lround(((t0 + t1) * 0.5 * mAr - kChromaN * 0.5) / kChromaHop)), 0, nc - 1);
                    for (int p = 0; p < 12; ++p) c[static_cast<size_t>(p)] = mChroma[static_cast<size_t>(j)][static_cast<size_t>(p)];
                }
                return c;
            };
            for (int i = 0; i < nb; ++i) {
                const int f = static_cast<int>(std::lround(bf[static_cast<size_t>(i)]));
                double m = 0.0;
                for (int u = f - 1; u <= f + 1; ++u) if (u >= 0 && u < no) m = std::max(m, static_cast<double>(mOnsetLow[static_cast<size_t>(u)]));
                low[static_cast<size_t>(i)] = m;
                const double t = r.beats[static_cast<size_t>(i)];
                const double tp = i > 0 ? r.beats[static_cast<size_t>(i) - 1] : t - med;
                const double tn = i + 1 < nb ? r.beats[static_cast<size_t>(i) + 1] : t + med;
                const auto a = chromaAt(tp, t), b = chromaAt(t, tn);
                double ab = 0.0, aa = 0.0, bb = 0.0;
                for (int p = 0; p < 12; ++p) {
                    ab += a[static_cast<size_t>(p)] * b[static_cast<size_t>(p)];
                    aa += a[static_cast<size_t>(p)] * a[static_cast<size_t>(p)];
                    bb += b[static_cast<size_t>(p)] * b[static_cast<size_t>(p)];
                }
                chg[static_cast<size_t>(i)] = (aa > 0.0 && bb > 0.0) ? 1.0 - ab / std::sqrt(aa * bb) : 0.0;
            }
            auto normalize = [](std::vector<double>& v) {
                double m = 0.0;
                for (double x : v) m += x;
                m /= static_cast<double>(v.size());
                if (m > 0.0) for (double& x : v) x /= m;
            };
            normalize(low);
            normalize(chg);
            for (int meter : {3, 4}) {
                int bestPhase = 0;
                double bestScore = -1.0;
                for (int ph = 0; ph < meter; ++ph) {
                    double s2 = 0.0;
                    int c2 = 0;
                    for (int i = ph; i < nb; i += meter) { s2 += 0.6 * low[static_cast<size_t>(i)] + chg[static_cast<size_t>(i)]; ++c2; }
                    if (c2 > 0 && s2 / c2 > bestScore) { bestScore = s2 / c2; bestPhase = ph; }
                }
                (meter == 4 ? r.downbeat4 : r.downbeat3) = bestPhase;
            }
        }
    }

    clear(); // memoria di lavoro liberata: resta solo il risultato
    return r;
}

void TrackAnalyzer::clear() {
    std::vector<float>().swap(mOnset);
    std::vector<float>().swap(mOnsetLow);
    std::vector<std::array<float, 12>>().swap(mChroma);
    std::vector<float>().swap(mRing);
}

} // namespace player

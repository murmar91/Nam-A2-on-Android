#include "Metronome.h"

#include <algorithm>
#include <cmath>

namespace engine {

namespace {
constexpr double kPi = 3.14159265358979323846;
} // namespace

void Metronome::prepare(double sampleRate) {
    mRate = sampleRate > 0 ? sampleRate : 48000.0;
    const int len = static_cast<int>(0.06 * mRate);
    uint32_t seed = 12345u;
    for (int s = 0; s < kNumSounds; ++s) {
        for (int a = 0; a < 2; ++a) {
            std::vector<float>& v = mBuf[s][a];
            v.assign(static_cast<size_t>(len), 0.0f);
            double hp = 0.0, prev = 0.0;
            for (int i = 0; i < len; ++i) {
                const double t = i / mRate;
                const double attack = std::min(1.0, t / 0.0005); // 0,5 ms: niente scatto all'inizio
                double x;
                switch (s) {
                case kClick: { // tono breve, più alto sull'accento
                    const double f = a ? 1600.0 : 1100.0;
                    x = std::sin(2 * kPi * f * t) * std::exp(-t / 0.008);
                    break;
                }
                case kWood: { // legnetto: due parziali inarmoniche
                    const double f = a ? 1050.0 : 820.0;
                    x = (0.7 * std::sin(2 * kPi * f * t) + 0.3 * std::sin(2 * kPi * f * 2.76 * t)) * std::exp(-t / 0.012);
                    break;
                }
                default: { // charleston: rumore filtrato in alto
                    seed = seed * 1664525u + 1013904223u;
                    const double nz = static_cast<double>(seed >> 8) / 8388608.0 - 1.0;
                    hp = 0.85 * (hp + nz - prev);
                    prev = nz;
                    x = hp * std::exp(-t / (a ? 0.025 : 0.015));
                    break;
                }
                }
                v[static_cast<size_t>(i)] = static_cast<float>(x * attack);
            }
            // picco: 1 sull'accento, 0,7 sugli altri battiti
            float peak = 0.0f;
            for (float x : v) peak = std::max(peak, std::fabs(x));
            const float g = peak > 0 ? (a ? 1.0f : 0.7f) / peak : 0.0f;
            for (float& x : v) x *= g;
        }
    }
    for (auto& vc : mVoice) vc = Voice{};
    mWasOn = false;
}

void Metronome::set(bool on, double bpm, int meter, bool accent, float volume, int sound, bool follow) noexcept {
    mFollow.store(follow, std::memory_order_relaxed);
    mBpm.store(std::clamp(bpm, 20.0, 400.0), std::memory_order_relaxed);
    mMeter.store(std::clamp(meter, 1, 16), std::memory_order_relaxed);
    mAccent.store(accent, std::memory_order_relaxed);
    mVolume.store(std::clamp(volume, 0.0f, 1.0f), std::memory_order_relaxed);
    mSound.store(std::clamp(sound, 0, kNumSounds - 1), std::memory_order_relaxed);
    mOn.store(on, std::memory_order_relaxed);
}

Metronome::Phase Metronome::phase() const noexcept {
    Phase p;
    if (!mOn.load(std::memory_order_relaxed) || mBuf[0][0].empty()) return p;
    p.valid = true;
    p.period = mRate * 60.0 / mBpm.load(std::memory_order_relaxed);
    p.meter = mMeter.load(std::memory_order_relaxed);
    if (mWasOn) { p.next = mNext; p.beat = mBeat; } // altrimenti si accende in questo blocco: il primo clic subito, accentato
    return p;
}

void Metronome::process(float* L, float* R, int n, const Clicks* followed) noexcept {
    const bool on = mOn.load(std::memory_order_relaxed);
    if (!mFollow.load(std::memory_order_relaxed)) followed = nullptr;
    Clicks own;
    const Clicks* c = nullptr;
    if (on && !mBuf[0][0].empty()) {
        const double period = mRate * 60.0 / mBpm.load(std::memory_order_relaxed);
        const int meter = mMeter.load(std::memory_order_relaxed);
        const bool accent = mAccent.load(std::memory_order_relaxed);
        if (!mWasOn) { mWasOn = true; mNext = 0.0; mBeat = 0; } // acceso: il primo clic subito, accentato
        if (followed) {
            c = followed;
            // il tempo libero riparte dall'ultimo battito sentito: fermando il brano il clic continua senza scarti
            if (followed->n > 0) {
                for (int i = 0; i < followed->n; ++i) mBeat = followed->accent[i] ? 1 : mBeat + 1;
                mNext = followed->at[followed->n - 1] + period - n;
            } else {
                mNext -= n;
            }
            // senza battiti per un po' (o dopo l'ultimo) il tempo libero va avanti da solo: tornando liberi, nessuna raffica
            while (mNext < 0.0) { mNext += period; ++mBeat; }
        } else {
            while (mNext < n) {
                own.add(std::max(0, static_cast<int>(mNext)), accent && mBeat % meter == 0);
                ++mBeat;
                mNext += period;
            }
            mNext -= n;
            c = &own;
        }
    } else {
        mWasOn = false;
    }
    if (c) {
        const int s = mSound.load(std::memory_order_relaxed);
        const bool accent = mAccent.load(std::memory_order_relaxed);
        for (int i = 0; i < c->n; ++i) {
            const std::vector<float>& b = mBuf[s][c->accent[i] && accent ? 1 : 0];
            Voice& v = mVoice[mNextVoice];
            mNextVoice = (mNextVoice + 1) % kVoices;
            v.buf = b.data();
            v.len = static_cast<int>(b.size());
            v.pos = 0;
            v.start = std::clamp(c->at[i], 0, n - 1);
        }
    }
    const float vol = mVolume.load(std::memory_order_relaxed);
    const float g = 0.6f * vol * vol; // al massimo -4,4 dBFS: si sente senza coprire la chitarra
    for (auto& v : mVoice) {
        if (!v.buf || v.pos >= v.len) continue;
        const int from = v.start;
        v.start = 0;
        const int m = std::min(n - from, v.len - v.pos);
        for (int i = 0; i < m; ++i) {
            const float x = v.buf[v.pos + i] * g;
            L[from + i] += x;
            R[from + i] += x;
        }
        v.pos += m;
    }
}

} // namespace engine

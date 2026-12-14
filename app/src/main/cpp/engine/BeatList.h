// BeatList.h — battiti seguiti dal metronomo (DECISIONI §7z39), solo header: lo usano il Player e la sessione.
#pragma once

#include <algorithm>
#include <atomic>
#include <chrono>
#include <cmath>
#include <cstdint>
#include <thread>
#include <vector>

namespace engine {

/// Clic di un blocco: frame e accento (primo battito della battuta).
struct Clicks {
    static constexpr int kMax = 16;
    int n = 0;
    int at[kMax] = {};
    bool accent[kMax] = {};
    void clear() noexcept { n = 0; }
    void add(int offset, bool acc) noexcept {
        if (n < kMax) { at[n] = offset; accent[n] = acc; ++n; }
    }
};

/// Battiti (secondi, crescenti), indice del primo battere e battiti per battuta.
class BeatList {
public:
    BeatList() = default;
    ~BeatList() { delete mData.exchange(nullptr); }
    BeatList(const BeatList&) = delete;
    BeatList& operator=(const BeatList&) = delete;

    /// Thread di controllo. Elenco vuoto = nessun battito (il metronomo resta libero).
    void set(const std::vector<double>& seconds, int downbeat, int meter, bool audioRunning);

    // ---- thread audio ----
    /// Prende l'elenco per il blocco; false se non c'è.
    bool begin() noexcept;
    void end() noexcept;
    /// Il frame [offset] si sente alla posizione [sec]: segna i battiti raggiunti. Un passo più lungo di [maxStep] (o
    /// all'indietro) è un salto: si riparte dal primo battito non ancora passato, senza raffiche di clic.
    void step(double sec, double maxStep, int offset, Clicks& out) noexcept;
    /// Tratto continuo: i frame [offset, offset+m) si sentono alle posizioni sec0 + i/rate. Un battito va nel frame più
    /// vicino: uno che cade a meno di mezzo frame dalla fine di un tratto seguito da un salto (B del loop) non si sente due
    /// volte con quello in A.
    void span(double sec0, double rate, int m, int offset, Clicks& out) noexcept;

private:
    struct Data {
        std::vector<double> b;
        int downbeat = 0;
        int meter = 4;
    };
    bool accentOf(size_t i) const noexcept;
    void seekTo(double sec) noexcept;

    std::atomic<Data*> mData{nullptr};
    std::atomic<Data*> mHold{nullptr};
    std::atomic<uint32_t> mVersion{0};
    Data* mCur = nullptr;       // thread audio, durante il blocco
    uint32_t mSeenVersion = 0;  // se l'elenco cambia, il cursore si riposiziona
    size_t mCursor = 0;
    double mLast = -1e300;
};

inline void BeatList::set(const std::vector<double>& seconds, int downbeat, int meter, bool audioRunning) {
    Data* next = nullptr;
    if (!seconds.empty()) {
        next = new Data;
        next->b = seconds;
        std::sort(next->b.begin(), next->b.end());
        next->meter = std::max(1, meter);
        next->downbeat = ((downbeat % next->meter) + next->meter) % next->meter;
    }
    Data* old = mData.exchange(next, std::memory_order_seq_cst);
    mVersion.fetch_add(1, std::memory_order_release);
    if (!old) return;
    if (audioRunning) {
        for (int i = 0; i < 1000 && mHold.load(std::memory_order_seq_cst) == old; ++i)
            std::this_thread::sleep_for(std::chrono::milliseconds(1));
        if (mHold.load(std::memory_order_seq_cst) == old) return; // l'audio è fermo dentro un blocco: meglio perderlo che liberarlo sotto i piedi
    }
    delete old;
}

inline bool BeatList::begin() noexcept {
    Data* p = mData.load(std::memory_order_seq_cst);
    while (true) {
        mHold.store(p, std::memory_order_seq_cst);
        Data* q = mData.load(std::memory_order_seq_cst);
        if (q == p) break;
        p = q;
    }
    const uint32_t v = mVersion.load(std::memory_order_acquire);
    if (v != mSeenVersion) { mSeenVersion = v; mCursor = 0; mLast = -1e300; }
    mCur = p;
    if (!p) mHold.store(nullptr, std::memory_order_release);
    return p != nullptr;
}

inline void BeatList::end() noexcept {
    mCur = nullptr;
    mHold.store(nullptr, std::memory_order_release);
}

inline bool BeatList::accentOf(size_t i) const noexcept {
    const int64_t k = static_cast<int64_t>(i) - mCur->downbeat;
    return ((k % mCur->meter) + mCur->meter) % mCur->meter == 0;
}

inline void BeatList::seekTo(double sec) noexcept {
    const auto& b = mCur->b;
    mCursor = static_cast<size_t>(std::lower_bound(b.begin(), b.end(), sec - 1e-9) - b.begin());
}

inline void BeatList::step(double sec, double maxStep, int offset, Clicks& out) noexcept {
    if (!mCur) return;
    if (sec < mLast - 1e-9 || sec > mLast + maxStep) seekTo(sec);
    const auto& b = mCur->b;
    while (mCursor < b.size() && b[mCursor] <= sec + 1e-9) { out.add(offset, accentOf(mCursor)); ++mCursor; }
    mLast = sec;
}

inline void BeatList::span(double sec0, double rate, int m, int offset, Clicks& out) noexcept {
    if (!mCur || m <= 0 || rate <= 0) return;
    const double fr = 1.0 / rate;
    if (sec0 < mLast - 1e-9 || sec0 > mLast + 2.0 * fr) seekTo(sec0 - 0.5 * fr);
    const auto& b = mCur->b;
    while (mCursor < b.size()) {
        const double k = std::round((b[mCursor] - sec0) * rate);
        if (k >= m) break;
        out.add(offset + std::max(0, static_cast<int>(k)), accentOf(mCursor));
        ++mCursor;
    }
    mLast = sec0 + (m - 1) * fr;
}

} // namespace engine

// SpscRing.h — coda circolare di float, un solo produttore (thread audio) e un solo consumatore (thread di
// scrittura). Senza lock e senza allocazioni dopo reset(): gli indici sono atomici, i dati vengono pubblicati
// con release/acquire.
#pragma once

#include <algorithm>
#include <atomic>
#include <cstddef>
#include <cstdint>
#include <vector>

namespace rec {

class SpscRing {
public:
    /// Solo a produttore e consumatore fermi. capacity viene arrotondata alla potenza di 2 superiore.
    void reset(size_t capacity) {
        size_t c = 1;
        while (c < capacity) c <<= 1;
        mData.assign(c, 0.0f);
        mMask = c - 1;
        mWrite.store(0, std::memory_order_relaxed);
        mRead.store(0, std::memory_order_relaxed);
    }
    size_t capacity() const { return mData.size(); }

    // ---- produttore ----
    size_t freeSpace() const noexcept {
        return mData.size() - static_cast<size_t>(mWrite.load(std::memory_order_relaxed) - mRead.load(std::memory_order_acquire));
    }
    /// Scrive n campioni (il chiamante ha verificato lo spazio).
    void write(const float* x, size_t n) noexcept {
        uint64_t w = mWrite.load(std::memory_order_relaxed);
        for (size_t i = 0; i < n; ++i) mData[static_cast<size_t>(w + i) & mMask] = x[i];
        mWrite.store(w + n, std::memory_order_release);
    }
    /// Scrive n frame stereo intercalando L e R (2n campioni).
    void writeStereo(const float* l, const float* r, size_t n) noexcept {
        uint64_t w = mWrite.load(std::memory_order_relaxed);
        for (size_t i = 0; i < n; ++i) {
            mData[static_cast<size_t>(w + 2 * i) & mMask] = l[i];
            mData[static_cast<size_t>(w + 2 * i + 1) & mMask] = r[i];
        }
        mWrite.store(w + 2 * n, std::memory_order_release);
    }

    // ---- consumatore ----
    size_t available() const noexcept {
        return static_cast<size_t>(mWrite.load(std::memory_order_acquire) - mRead.load(std::memory_order_relaxed));
    }
    /// Legge fino a max campioni; ritorna quanti.
    size_t read(float* out, size_t max) noexcept {
        const uint64_t r = mRead.load(std::memory_order_relaxed);
        const size_t n = std::min(max, available());
        for (size_t i = 0; i < n; ++i) out[i] = mData[static_cast<size_t>(r + i) & mMask];
        mRead.store(r + n, std::memory_order_release);
        return n;
    }

private:
    std::vector<float> mData;
    size_t mMask = 0;
    std::atomic<uint64_t> mWrite{0}, mRead{0};
};

} // namespace rec

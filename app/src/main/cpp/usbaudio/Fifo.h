// Fifo.h — coda di frame float interleaved fra ingresso e uscita. La usa un solo thread (il thread USB scrive e legge).
#pragma once

#include <algorithm>
#include <cstddef>
#include <cstring>
#include <vector>

namespace usbaudio {

class FrameFifo {
public:
    void prepare(int capacityFrames, int channels) {
        mCh = std::max(1, channels);
        mCap = std::max(1, capacityFrames);
        mBuf.assign(static_cast<size_t>(mCap) * static_cast<size_t>(mCh), 0.0f);
        mRead = mWrite = mCount = 0;
    }
    int size() const noexcept { return mCount; }
    int capacity() const noexcept { return mCap; }
    int space() const noexcept { return mCap - mCount; }
    void clear() noexcept { mRead = mWrite = mCount = 0; }

    /// Scrive fino a `frames` frame (src == nullptr: silenzio). Ritorna quanti ne ha scritti.
    int write(const float* src, int frames) noexcept {
        const int n = std::max(0, std::min(frames, space()));
        int done = 0;
        while (done < n) {
            const int chunk = std::min(n - done, mCap - mWrite);
            float* dst = mBuf.data() + static_cast<size_t>(mWrite) * mCh;
            const size_t bytes = sizeof(float) * static_cast<size_t>(chunk) * mCh;
            if (src != nullptr) std::memcpy(dst, src + static_cast<size_t>(done) * mCh, bytes);
            else std::memset(dst, 0, bytes);
            mWrite = (mWrite + chunk) % mCap;
            done += chunk;
        }
        mCount += n;
        return n;
    }

    /// Legge fino a `frames` frame (dst == nullptr: li scarta). Ritorna quanti ne ha letti.
    int read(float* dst, int frames) noexcept {
        const int n = std::max(0, std::min(frames, mCount));
        int done = 0;
        while (done < n) {
            const int chunk = std::min(n - done, mCap - mRead);
            if (dst != nullptr)
                std::memcpy(dst + static_cast<size_t>(done) * mCh, mBuf.data() + static_cast<size_t>(mRead) * mCh,
                            sizeof(float) * static_cast<size_t>(chunk) * mCh);
            mRead = (mRead + chunk) % mCap;
            done += chunk;
        }
        mCount -= n;
        return n;
    }

private:
    std::vector<float> mBuf;
    int mCh = 1, mCap = 1, mRead = 0, mWrite = 0, mCount = 0;
};

} // namespace usbaudio

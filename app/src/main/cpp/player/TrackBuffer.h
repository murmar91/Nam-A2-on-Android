// TrackBuffer.h — audio decodificato del brano (PCM 16 bit stereo interleaved) a blocchi di 65536 frame.
//
// Il thread di decodifica aggiunge blocchi mentre il thread audio legge: i frame < ready() sono
// pubblicati con memory_order_release e quindi leggibili senza lock. La memoria cresce con il
// brano (nessuna stima della durata richiesta) e non viene mai riallocata durante la lettura.
#pragma once

#include <algorithm>
#include <atomic>
#include <cstdint>
#include <cstring>
#include <memory>
#include <vector>

#include "SincResampler.h"

namespace player {

class TrackBuffer {
public:
    static constexpr int kChunkShift = 16;
    static constexpr int64_t kChunkFrames = int64_t{1} << kChunkShift;
    static constexpr int64_t kChunkMask = kChunkFrames - 1;
    static constexpr double kMaxSeconds = 20.0 * 60.0; // limite di memoria (~230 MB a 48 kHz)

    explicit TrackBuffer(double sampleRate)
        : mRate(sampleRate),
          mMaxFrames(static_cast<int64_t>(sampleRate * kMaxSeconds)),
          mChunks(static_cast<size_t>((mMaxFrames + kChunkFrames - 1) >> kChunkShift)) {}

    /// Tabella del resampler (frequenza del file -> frequenza del motore), preparata prima della pubblicazione.
    SincResampler resampler;

    double sampleRate() const noexcept { return mRate; }
    int64_t maxFrames() const noexcept { return mMaxFrames; }

    /// Thread di decodifica. Ritorna false se il brano supera il limite di durata.
    bool append(const int16_t* stereo, int64_t frames) {
        int64_t w = mWritten;
        if (w + frames > mMaxFrames) return false;
        while (frames > 0) {
            const size_t c = static_cast<size_t>(w >> kChunkShift);
            if (!mChunks[c]) mChunks[c].reset(new int16_t[static_cast<size_t>(kChunkFrames) * 2]());
            const int64_t off = w & kChunkMask;
            const int64_t take = std::min<int64_t>(frames, kChunkFrames - off);
            std::memcpy(mChunks[c].get() + off * 2, stereo, static_cast<size_t>(take) * 2 * sizeof(int16_t));
            stereo += take * 2;
            frames -= take;
            w += take;
        }
        mWritten = w;
        mReady.store(w, std::memory_order_release);
        return true;
    }

    void finish() noexcept { mComplete.store(true, std::memory_order_release); }

    int64_t ready() const noexcept { return mReady.load(std::memory_order_acquire); }
    bool complete() const noexcept { return mComplete.load(std::memory_order_acquire); }

    /// Thread audio: frame p (0 <= p < ready()) convertito in float.
    inline void frame(int64_t p, float& l, float& r) const noexcept {
        const int16_t* s = mChunks[static_cast<size_t>(p >> kChunkShift)].get() + (p & kChunkMask) * 2;
        constexpr float k = 1.0f / 32768.0f;
        l = static_cast<float>(s[0]) * k;
        r = static_cast<float>(s[1]) * k;
    }

private:
    const double mRate;
    const int64_t mMaxFrames;
    std::vector<std::unique_ptr<int16_t[]>> mChunks; // dimensione fissa: nessuna riallocazione
    int64_t mWritten = 0;                            // solo thread di decodifica
    std::atomic<int64_t> mReady{0};
    std::atomic<bool> mComplete{false};
};

} // namespace player

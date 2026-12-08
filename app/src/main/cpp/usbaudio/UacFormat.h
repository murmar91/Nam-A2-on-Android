// UacFormat.h — conversione fra i campioni della scheda (little endian, interi con segno allineati in alto, o float 32)
// e float [-1, 1] interleaved.
#pragma once

#include <cmath>
#include <cstddef>
#include <cstdint>
#include <cstring>

namespace usbaudio {

/// NaN a zero, il resto limitato a [-1, 1].
inline float clampSample(float x) noexcept {
    if (!(x == x)) return 0.0f;
    return x > 1.0f ? 1.0f : (x < -1.0f ? -1.0f : x);
}

inline void decodeSamples(const uint8_t* src, float* dst, size_t count, int bytes, bool isFloat) noexcept {
    switch (bytes) {
    case 2:
        for (size_t i = 0; i < count; ++i, src += 2) {
            const auto v = static_cast<int16_t>(static_cast<uint16_t>(src[0] | (src[1] << 8)));
            dst[i] = static_cast<float>(v) * (1.0f / 32768.0f);
        }
        break;
    case 3:
        for (size_t i = 0; i < count; ++i, src += 3) {
            const uint32_t u = (static_cast<uint32_t>(src[0]) << 8) | (static_cast<uint32_t>(src[1]) << 16) |
                               (static_cast<uint32_t>(src[2]) << 24);
            dst[i] = static_cast<float>(static_cast<int32_t>(u)) * (1.0f / 2147483648.0f);
        }
        break;
    case 4:
        if (isFloat) {
            std::memcpy(dst, src, count * sizeof(float)); // ARM e x86 sono little endian come l'USB
        } else {
            for (size_t i = 0; i < count; ++i, src += 4) {
                const uint32_t u = static_cast<uint32_t>(src[0]) | (static_cast<uint32_t>(src[1]) << 8) |
                                   (static_cast<uint32_t>(src[2]) << 16) | (static_cast<uint32_t>(src[3]) << 24);
                dst[i] = static_cast<float>(static_cast<int32_t>(u)) * (1.0f / 2147483648.0f);
            }
        }
        break;
    default:
        std::memset(dst, 0, count * sizeof(float));
        break;
    }
}

inline void encodeSamples(const float* src, uint8_t* dst, size_t count, int bytes, bool isFloat) noexcept {
    switch (bytes) {
    case 2:
        for (size_t i = 0; i < count; ++i, dst += 2) {
            const auto u = static_cast<uint32_t>(static_cast<int32_t>(std::lrintf(clampSample(src[i]) * 32767.0f)));
            dst[0] = static_cast<uint8_t>(u);
            dst[1] = static_cast<uint8_t>(u >> 8);
        }
        break;
    case 3:
        for (size_t i = 0; i < count; ++i, dst += 3) {
            const auto u = static_cast<uint32_t>(static_cast<int32_t>(std::lrintf(clampSample(src[i]) * 8388607.0f)));
            dst[0] = static_cast<uint8_t>(u);
            dst[1] = static_cast<uint8_t>(u >> 8);
            dst[2] = static_cast<uint8_t>(u >> 16);
        }
        break;
    case 4:
        if (isFloat) {
            for (size_t i = 0; i < count; ++i, dst += 4) {
                const float y = clampSample(src[i]);
                std::memcpy(dst, &y, sizeof y);
            }
        } else {
            for (size_t i = 0; i < count; ++i, dst += 4) {
                const auto u = static_cast<uint32_t>(static_cast<int32_t>(std::lrint(static_cast<double>(clampSample(src[i])) * 2147483647.0)));
                dst[0] = static_cast<uint8_t>(u);
                dst[1] = static_cast<uint8_t>(u >> 8);
                dst[2] = static_cast<uint8_t>(u >> 16);
                dst[3] = static_cast<uint8_t>(u >> 24);
            }
        }
        break;
    default:
        std::memset(dst, 0, count * static_cast<size_t>(bytes > 0 ? bytes : 0));
        break;
    }
}

} // namespace usbaudio

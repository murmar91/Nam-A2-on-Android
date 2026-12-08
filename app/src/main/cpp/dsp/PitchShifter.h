// PitchShifter.h — pitch shifter a due testine con crossfade (tecnica "delay-line" granulare).
// Leggero e senza latenza aggiuntiva significativa: ideale dentro un feedback (shimmer), dove le piccole
// imperfezioni vengono "lavate" da delay e riverbero. Rapporto 2.0 = +12 semitoni.
#pragma once

#include <vector>
#include "DspCommon.h"

namespace dsp {

class PitchShifter {
public:
    void prepare(float sampleRate, float windowMs = 60.0f) {
        fs = sampleRate;
        win = std::max(64.0f, windowMs * 0.001f * fs);
        const size_t size = nextPow2(static_cast<size_t>(win) + 16);
        buf.assign(size, 0.0f);
        mask = size - 1;
        w = 0; phase = 0.0f;
        setRatio(2.0f);
    }

    void clear() noexcept { std::fill(buf.begin(), buf.end(), 0.0f); phase = 0.0f; }

    void setRatio(float r) noexcept { inc = (r - 1.0f) / win; }

    inline float process(float x) noexcept {
        float* b = buf.data();
        b[w] = x;
        // Due testine sfasate di mezzo ciclo; il ritardo cala (pitch up) da win a ~0 e poi salta.
        float p0 = phase, p1 = phase + 0.5f;
        if (p1 >= 1.0f) p1 -= 1.0f;
        const float y = readHead(b, p0) + readHead(b, p1);
        phase += inc;
        if (phase >= 1.0f) phase -= 1.0f;
        if (phase < 0.0f) phase += 1.0f;
        w = (w + 1) & mask;
        return y;
    }

private:
    inline float readHead(const float* b, float p) const noexcept {
        const float delay = 2.0f + win * (1.0f - p);
        const float pos = static_cast<float>(w) - delay;
        const float fl = std::floor(pos);
        const float t = pos - fl;
        const size_t i0 = static_cast<size_t>(static_cast<long>(fl)) & mask;
        const float s = b[i0] + t * (b[(i0 + 1) & mask] - b[i0]);
        // finestra sin^2 (le due testine sommano sempre a 1)
        const float q = p * (1.0f - p);
        const float g = 16.0f * q / (5.0f - 4.0f * q); // sin(pi*p), approssimazione di Bhaskara (err < 0.2%)
        return s * g * g;
    }

    float fs = 48000.0f, win = 2880.0f, phase = 0.0f, inc = 0.0f;
    std::vector<float> buf;
    size_t mask = 0, w = 0;
};

} // namespace dsp

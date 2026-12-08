// UacTiming.h — tempi dell'USB isocrono: (micro)frame, frame audio per pacchetto, valori di feedback.
// Le formule sono quelle del driver Linux snd-usb-audio (sound/usb/endpoint.c).
#pragma once

#include <climits>
#include <cstdint>

namespace usbaudio {

enum class UsbSpeed : int { Unknown = 0, Low = 1, Full = 2, High = 3, Wireless = 4, Super = 5, SuperPlus = 6 };

/// Alta velocità e superiori: microframe da 125 µs; piena velocità: frame da 1 ms.
inline bool microframes(UsbSpeed s) noexcept {
    return s == UsbSpeed::High || s == UsbSpeed::Wireless || s == UsbSpeed::Super || s == UsbSpeed::SuperPlus;
}

inline const char* speedName(UsbSpeed s) noexcept {
    switch (s) {
    case UsbSpeed::Low: return "USB 1.1 bassa velocità";
    case UsbSpeed::Full: return "USB 1.1 piena velocità (12 Mbit/s)";
    case UsbSpeed::High: return "USB 2.0 alta velocità (480 Mbit/s)";
    case UsbSpeed::Wireless: return "USB wireless";
    case UsbSpeed::Super: return "USB 3 SuperSpeed";
    case UsbSpeed::SuperPlus: return "USB 3 SuperSpeed+";
    default: return "sconosciuta";
    }
}

/// (Micro)frame al secondo.
inline int unitsPerSecond(bool hs) noexcept { return hs ? 8000 : 1000; }

/// Frequenze standard (quelle che si provano quando la scheda non dà l'elenco, e quelle riconosciute nelle misure).
constexpr uint32_t kStandardRates[] = {8000, 11025, 16000, 22050, 24000, 32000, 44100, 48000, 64000,
                                       88200, 96000, 176400, 192000, 352800, 384000};

/// Frequenza standard entro tolerance (frazione, 0,006 = 0,6 %) da una misura in Hz; 0 se nessuna è così vicina.
inline uint32_t standardRateNear(double hz, double tolerance) noexcept {
    for (uint32_t r : kStandardRates) {
        const double d = hz - static_cast<double>(r);
        if ((d < 0 ? -d : d) <= tolerance * static_cast<double>(r)) return r;
    }
    return 0;
}

/// Pacchetti ogni 2^n (micro)frame. Con usbfs lo decide il kernel dal descrittore dell'endpoint, a ogni velocità:
/// 2^(bInterval - 1) frame (piena velocità) o microframe (alta velocità); un bInterval non valido (0, oltre 16) il
/// kernel lo corregge a 8 ms. Il driver deve contare i pacchetti allo stesso modo (snd-usb-audio invece sceglie lui
/// l'intervallo, e per questo ignora i valori strani).
inline int intervalShift(uint8_t bInterval, bool hs) noexcept {
    int b = bInterval;
    if (b < 1 || b > 16) b = hs ? 7 : 4;
    return b - 1 > 10 ? 10 : b - 1;
}

/// Frequenza in Q16.16 frame per (micro)frame.
inline uint32_t nominalQ16(uint32_t rate, bool hs) noexcept {
    const uint64_t r = rate;
    return static_cast<uint32_t>(hs ? ((r << 10) + 62) / 125 : ((r << 13) + 62) / 125);
}

/// Frame per pacchetto alla frequenza nominale, esatti nel lungo periodo (44100 Hz = 44,1 frame per ms: 9 da 44 e 1 da 45).
struct NominalSizer {
    uint64_t acc = 0;
    uint64_t rate = 0;
    uint64_t units = 1000;
    int shift = 0;
    void reset(uint32_t sampleRate, bool hs, int intervalShiftValue) noexcept {
        acc = 0;
        rate = sampleRate;
        units = static_cast<uint64_t>(unitsPerSecond(hs));
        shift = intervalShiftValue;
    }
    int next() noexcept {
        acc += rate << shift;
        const uint64_t f = acc / units;
        acc -= f * units;
        return static_cast<int>(f);
    }
};

/// Frame per pacchetto da una frequenza Q16.16 per (micro)frame (quella misurata dalla scheda e mandata col feedback).
struct Q16Sizer {
    uint64_t phase = 0; // 64 bit: con pacchetti lunghi (bInterval fino a 11) e frequenze alte i 32 bit traboccano
    void reset() noexcept { phase = 0; }
    int next(uint32_t freqQ16, int shift) noexcept {
        phase = (phase & 0xffffu) + (static_cast<uint64_t>(freqQ16) << shift);
        return static_cast<int>(phase >> 16);
    }
};

/// Valori dell'endpoint di feedback. Lo standard vuole 10.14 per frame (piena velocità) e 16.16 per microframe (alta
/// velocità), ma molte schede usano altri formati: come snd-usb-audio, il formato si ricava dal primo valore
/// spostandolo finché non è vicino a quello nominale (-25 % .. +50 %).
struct FeedbackDecoder {
    uint32_t nominal = 0;       // Q16.16 per (micro)frame
    uint32_t maximum = 0;
    int shift = INT_MIN;        // INT_MIN = formato ancora da riconoscere
    uint32_t current = 0;       // ultimo valore valido, Q16.16 per (micro)frame (0 = nessuno)
    uint32_t accepted = 0, rejected = 0;

    void reset(uint32_t nominalQ16, uint32_t maximumQ16) noexcept {
        nominal = nominalQ16;
        maximum = maximumQ16;
        shift = INT_MIN;
        current = 0;
        accepted = rejected = 0;
    }

    bool decode(const uint8_t* b, int len) noexcept {
        if (len < 3 || nominal == 0) return false;
        uint32_t f = static_cast<uint32_t>(b[0]) | (static_cast<uint32_t>(b[1]) << 8) | (static_cast<uint32_t>(b[2]) << 16);
        if (len >= 4) f |= static_cast<uint32_t>(b[3]) << 24;
        f &= len == 3 ? 0x00ffffffu : 0x0fffffffu;
        if (f == 0) return false;
        if (shift == INT_MIN) {
            int s = 0;
            while (f < nominal - nominal / 4 && s < 16) { f <<= 1; ++s; }
            while (f > nominal + nominal / 2 && s > -16) { f >>= 1; --s; }
            shift = s;
        } else if (shift >= 0) {
            f <<= shift;
        } else {
            f >>= -shift;
        }
        if (f >= nominal - nominal / 8 && f <= maximum) {
            current = f;
            ++accepted;
            return true;
        }
        shift = INT_MIN; // forse il formato era sbagliato: si riconosce di nuovo al prossimo valore
        ++rejected;
        return false;
    }
};

} // namespace usbaudio

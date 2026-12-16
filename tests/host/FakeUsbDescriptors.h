// FakeUsbDescriptors.h — descrittori USB di prova (dai test del driver): Tascam US-20x20
// (UAC2, alta velocità, 20+20 canali, feedback) e Zoom H4n (UAC1, piena velocità).
#pragma once

#include <cstdint>
#include <initializer_list>
#include <vector>

namespace fakeusb {

using Bytes = std::vector<uint8_t>;

struct DescBuilder {
    Bytes b;
    size_t configPos = 0;
    void raw(std::initializer_list<int> v) { for (int x : v) b.push_back(static_cast<uint8_t>(x)); }
    void put16(int v) { raw({v & 0xff, (v >> 8) & 0xff}); }
    void device(int bcd, int vid, int pid) {
        raw({18, 1});
        put16(bcd);
        raw({0xEF, 2, 1, 64});
        put16(vid);
        put16(pid);
        put16(0x0100);
        raw({1, 2, 3, 1});
    }
    void config(int ifaces) {
        configPos = b.size();
        raw({9, 2, 0, 0, ifaces, 1, 0, 0x80, 0xFA});
    }
    void iface(int num, int alt, int eps, int cls, int sub, int proto) { raw({9, 4, num, alt, eps, cls, sub, proto, 0}); }
    void endpoint(int addr, int attr, int maxp, int interval, bool uac1 = false) {
        raw({uac1 ? 9 : 7, 5, addr, attr});
        put16(maxp);
        raw({interval});
        if (uac1) raw({0, 0});
    }
    Bytes finish() {
        const int total = static_cast<int>(b.size() - configPos);
        b[configPos + 2] = static_cast<uint8_t>(total & 0xff);
        b[configPos + 3] = static_cast<uint8_t>(total >> 8);
        return b;
    }
};

struct TascamDesc {
    bool feedback = true;
    int sub1 = 4, bits1 = 24, maxp1 = (1 << 11) | 520; // alt 1: 20 canali
    int ch2 = 20, sub2 = 2, bits2 = 16, maxp2 = 520;   // alt 2
    int capInterval = 1;                              // bInterval dell'ingresso (l'uscita ha 1)
};

/// Scheda come la Tascam US-20x20 in modalità class compliant: UAC2, ingresso asincrono 0x83, uscita asincrona 0x07 con
/// feedback 0x85 (bInterval 4), più una funzione MIDI separata. I formati dei due alt si scelgono con TascamDesc.
Bytes tascam(const TascamDesc& o) {
    DescBuilder d;
    d.device(0x0210, 0x0644, 0x8053);
    d.config(5);
    d.raw({8, 0x0B, 0, 3, 1, 0, 0x20, 0});
    d.iface(0, 0, 0, 1, 1, 0x20);
    d.raw({9, 0x24, 1, 0, 2, 8, 0x40, 0, 0});
    d.raw({8, 0x24, 0x0A, 1, 3, 3, 0, 0});
    d.raw({17, 0x24, 2, 2, 0x01, 0x01, 0, 1, 20, 0, 0, 0, 0, 0, 0, 0, 0});
    d.raw({12, 0x24, 3, 3, 0x01, 0x03, 0, 2, 1, 0, 0, 0});
    d.raw({17, 0x24, 2, 4, 0x01, 0x02, 0, 1, 20, 0, 0, 0, 0, 0, 0, 0, 0});
    d.raw({12, 0x24, 3, 5, 0x01, 0x01, 0, 4, 1, 0, 0, 0});
    d.iface(1, 0, 0, 1, 2, 0x20);
    d.iface(1, 1, 1, 1, 2, 0x20);
    d.raw({16, 0x24, 1, 5, 0, 1, 1, 0, 0, 0, 20, 0, 0, 0, 0, 0});
    d.raw({6, 0x24, 2, 1, o.sub1, o.bits1});
    d.endpoint(0x83, 0x05, o.maxp1, o.capInterval);
    d.raw({8, 0x25, 1, 0, 0, 0, 0, 0});
    d.iface(1, 2, 1, 1, 2, 0x20);
    d.raw({16, 0x24, 1, 5, 0, 1, 1, 0, 0, 0, o.ch2, 0, 0, 0, 0, 0});
    d.raw({6, 0x24, 2, 1, o.sub2, o.bits2});
    d.endpoint(0x83, 0x05, o.maxp2, o.capInterval);
    d.raw({8, 0x25, 1, 0, 0, 0, 0, 0});
    d.iface(2, 0, 0, 1, 2, 0x20);
    d.iface(2, 1, o.feedback ? 2 : 1, 1, 2, 0x20);
    d.raw({16, 0x24, 1, 2, 0, 1, 1, 0, 0, 0, 20, 0, 0, 0, 0, 0});
    d.raw({6, 0x24, 2, 1, o.sub1, o.bits1});
    d.endpoint(0x07, 0x05, o.maxp1, 1);
    d.raw({8, 0x25, 1, 0, 0, 0, 0, 0});
    if (o.feedback) d.endpoint(0x85, 0x11, 4, 4);
    d.iface(2, 2, o.feedback ? 2 : 1, 1, 2, 0x20);
    d.raw({16, 0x24, 1, 2, 0, 1, 1, 0, 0, 0, o.ch2, 0, 0, 0, 0, 0});
    d.raw({6, 0x24, 2, 1, o.sub2, o.bits2});
    d.endpoint(0x07, 0x05, o.maxp2, 1);
    d.raw({8, 0x25, 1, 0, 0, 0, 0, 0});
    if (o.feedback) d.endpoint(0x85, 0x11, 4, 4);
    d.raw({8, 0x0B, 3, 2, 1, 1, 0, 0});
    d.iface(3, 0, 0, 1, 1, 0);
    d.raw({9, 0x24, 1, 0, 1, 9, 0, 1, 4});
    d.iface(4, 0, 2, 1, 3, 0);
    d.raw({7, 0x24, 1, 0, 1, 0x41, 0});
    d.endpoint(0x02, 0x02, 512, 0);
    d.endpoint(0x81, 0x02, 512, 0);
    return d.finish();
}

/// 20 canali a 24 bit in 4 byte (alt 1) o 16 bit (alt 2).
Bytes tascamLike(bool feedback = true) {
    TascamDesc o;
    o.feedback = feedback;
    return tascam(o);
}

/// Come la US-20x20 vera (log del telefono, 7/11/2026): 24 bit in 3 byte, pacchetti da 1024 byte, alt 2 a 12 canali
/// per 176,4 e 192 kHz.
Bytes tascamReal(int capInterval = 1) {
    TascamDesc o;
    o.sub1 = 3;
    o.maxp1 = 1024;
    o.ch2 = 12;
    o.sub2 = 3;
    o.bits2 = 24;
    o.maxp2 = 1024;
    o.capInterval = capInterval;
    return tascam(o);
}

const std::vector<uint32_t> kTascamRates{44100, 48000, 88200, 96000, 176400, 192000};

/// Come la Zoom H4n: UAC1 piena velocità, 2 canali a 16 bit, 44,1 o 48 kHz impostati sull'endpoint,
/// uscita adattiva 0x01, ingresso 0x82 sincrono (agganciato al telefono) o asincrono.
Bytes h4nLike(bool asyncCapture) {
    DescBuilder d;
    d.device(0x0200, 0x1686, 0x0045);
    d.config(3);
    d.iface(0, 0, 0, 1, 1, 0);
    d.raw({10, 0x24, 1, 0, 1, 0x40, 0, 2, 1, 2});
    d.raw({12, 0x24, 2, 1, 0x01, 0x01, 0, 2, 3, 0, 0, 0});
    d.raw({9, 0x24, 3, 2, 0x01, 0x03, 0, 1, 0});
    d.raw({12, 0x24, 2, 3, 0x01, 0x02, 0, 2, 3, 0, 0, 0});
    d.raw({9, 0x24, 3, 4, 0x01, 0x01, 0, 3, 0});
    d.iface(1, 0, 0, 1, 2, 0);
    d.iface(1, 1, 1, 1, 2, 0);
    d.raw({7, 0x24, 1, 1, 1, 0x01, 0x00});
    d.raw({14, 0x24, 2, 1, 2, 2, 16, 2, 0x44, 0xAC, 0x00, 0x80, 0xBB, 0x00});
    d.endpoint(0x01, 0x09, 196, 1, true);
    d.raw({7, 0x25, 1, 1, 0, 0, 0});
    d.iface(2, 0, 0, 1, 2, 0);
    d.iface(2, 1, 1, 1, 2, 0);
    d.raw({7, 0x24, 1, 4, 1, 0x01, 0x00});
    d.raw({14, 0x24, 2, 1, 2, 2, 16, 2, 0x44, 0xAC, 0x00, 0x80, 0xBB, 0x00});
    d.endpoint(0x82, asyncCapture ? 0x05 : 0x0D, 196, 1, true);
    d.raw({7, 0x25, 1, 1, 0, 0, 0});
    return d.finish();
}

/// La Zoom H4 vera (descrittori letti dal telefono, 7/11/2026): come h4nLike, ma l'ingresso 0x85 è asincrono, l'uscita 0x05
/// adattiva e i pacchetti arrivano a 384 byte (96 frame): il doppio di un millisecondo di audio, quindi può recuperare.
inline Bytes h4Real() {
    DescBuilder d;
    d.device(0x0101, 0x1686, 0x0045);
    d.config(3);
    d.iface(0, 0, 0, 1, 1, 0);
    d.raw({10, 0x24, 1, 0, 1, 0x40, 0, 2, 1, 2});
    d.raw({12, 0x24, 2, 1, 0x01, 0x01, 0, 2, 3, 0, 0, 0});
    d.raw({9, 0x24, 3, 2, 0x01, 0x03, 0, 1, 0});
    d.raw({12, 0x24, 2, 3, 0x01, 0x02, 0, 2, 3, 0, 0, 0});
    d.raw({9, 0x24, 3, 4, 0x01, 0x01, 0, 3, 0});
    d.iface(1, 0, 0, 1, 2, 0);
    d.iface(1, 1, 1, 1, 2, 0);
    d.raw({7, 0x24, 1, 1, 1, 0x01, 0x00});
    d.raw({14, 0x24, 2, 1, 2, 2, 16, 2, 0x44, 0xAC, 0x00, 0x80, 0xBB, 0x00});
    d.endpoint(0x05, 0x09, 384, 1, true);
    d.raw({7, 0x25, 1, 1, 0, 0, 0});
    d.iface(2, 0, 0, 1, 2, 0);
    d.iface(2, 1, 1, 1, 2, 0);
    d.raw({7, 0x24, 1, 4, 1, 0x01, 0x00});
    d.raw({14, 0x24, 2, 1, 2, 2, 16, 2, 0x44, 0xAC, 0x00, 0x80, 0xBB, 0x00});
    d.endpoint(0x85, 0x05, 384, 1, true);
    d.raw({7, 0x25, 1, 1, 0, 0, 0});
    return d.finish();
}

/// Cuffia o adattatore USB con microfono (UAC1, piena velocità): uscita stereo 0x01 adattiva, microfono mono 0x82
/// asincrono, ognuno con le sue frequenze (spesso il microfono ne ha una sola, più bassa).
Bytes headsetLike(const std::vector<uint32_t>& pbRates, const std::vector<uint32_t>& capRates) {
    DescBuilder d;
    auto format = [&](int channels, const std::vector<uint32_t>& rates) {
        d.raw({8 + 3 * static_cast<int>(rates.size()), 0x24, 2, 1, channels, 2, 16, static_cast<int>(rates.size())});
        for (uint32_t r : rates) d.raw({static_cast<int>(r & 0xff), static_cast<int>((r >> 8) & 0xff), static_cast<int>((r >> 16) & 0xff)});
    };
    d.device(0x0200, 0x0d8c, 0x0014);
    d.config(3);
    d.iface(0, 0, 0, 1, 1, 0);
    d.raw({10, 0x24, 1, 0, 1, 0x40, 0, 2, 1, 2});
    d.raw({12, 0x24, 2, 1, 0x01, 0x01, 0, 2, 3, 0, 0, 0});
    d.raw({9, 0x24, 3, 2, 0x02, 0x03, 0, 1, 0});
    d.raw({12, 0x24, 2, 3, 0x01, 0x02, 0, 1, 0, 0, 0, 0});
    d.raw({9, 0x24, 3, 4, 0x01, 0x01, 0, 3, 0});
    d.iface(1, 0, 0, 1, 2, 0);
    d.iface(1, 1, 1, 1, 2, 0);
    d.raw({7, 0x24, 1, 1, 1, 0x01, 0x00});
    format(2, pbRates);
    d.endpoint(0x01, 0x09, 196, 1, true);
    d.raw({7, 0x25, 1, 1, 0, 0, 0});
    d.iface(2, 0, 0, 1, 2, 0);
    d.iface(2, 1, 1, 1, 2, 0);
    d.raw({7, 0x24, 1, 4, 1, 0x01, 0x00});
    format(1, capRates);
    d.endpoint(0x82, 0x05, 100, 1, true);
    d.raw({7, 0x25, 1, 1, 0, 0, 0});
    return d.finish();
}

/// Come una Focusrite Scarlett 6i6 (2a gen.): UAC2 alta velocità, 6 canali per verso a 24 bit in 4 byte, ingresso 0x82 e
/// uscita 0x01 asincroni con feedback implicito (nessun endpoint di feedback), un solo clock programmabile.
inline Bytes scarlettLike(int channels = 6, int maxp = 600) {
    DescBuilder d;
    d.device(0x0200, 0x1235, 0x8012);
    d.config(3);
    d.raw({8, 0x0B, 0, 3, 1, 0, 0x20, 0});
    d.iface(0, 0, 0, 1, 1, 0x20);
    d.raw({9, 0x24, 1, 0, 2, 8, 0x40, 0, 0});
    d.raw({8, 0x24, 0x0A, 0x29, 3, 7, 0, 0});
    d.raw({17, 0x24, 2, 2, 0x01, 0x01, 0, 0x29, channels, 0, 0, 0, 0, 0, 0, 0, 0});
    d.raw({12, 0x24, 3, 3, 0x01, 0x03, 0, 2, 0x29, 0, 0, 0});
    d.raw({17, 0x24, 2, 4, 0x01, 0x02, 0, 0x29, channels, 0, 0, 0, 0, 0, 0, 0, 0});
    d.raw({12, 0x24, 3, 5, 0x01, 0x01, 0, 4, 0x29, 0, 0, 0});
    d.iface(1, 0, 0, 1, 2, 0x20);
    d.iface(1, 1, 1, 1, 2, 0x20);
    d.raw({16, 0x24, 1, 2, 0, 1, 1, 0, 0, 0, channels, 0, 0, 0, 0, 0});
    d.raw({6, 0x24, 2, 1, 4, 24});
    d.endpoint(0x01, 0x05, maxp, 1);
    d.raw({8, 0x25, 1, 0, 0, 0, 0, 0});
    d.iface(2, 0, 0, 1, 2, 0x20);
    d.iface(2, 1, 1, 1, 2, 0x20);
    d.raw({16, 0x24, 1, 5, 0, 1, 1, 0, 0, 0, channels, 0, 0, 0, 0, 0});
    d.raw({6, 0x24, 2, 1, 4, 24});
    d.endpoint(0x82, 0x25, maxp, 1);
    d.raw({8, 0x25, 1, 0, 0, 0, 0, 0});
    return d.finish();
}

} // namespace fakeusb

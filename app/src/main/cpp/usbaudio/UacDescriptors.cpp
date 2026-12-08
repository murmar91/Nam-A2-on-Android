#include "UacDescriptors.h"

#include <algorithm>
#include <cstdio>

namespace usbaudio {

namespace {

inline uint16_t le16(const uint8_t* p) { return static_cast<uint16_t>(p[0] | (p[1] << 8)); }
inline uint32_t le24(const uint8_t* p) { return p[0] | (p[1] << 8) | (static_cast<uint32_t>(p[2]) << 16); }
inline uint32_t le32(const uint8_t* p) { return le24(p) | (static_cast<uint32_t>(p[3]) << 24); }

constexpr uint8_t kDescDevice = 0x01, kDescConfig = 0x02, kDescInterface = 0x04, kDescEndpoint = 0x05;
constexpr uint8_t kCsInterface = 0x24, kCsEndpoint = 0x25;
constexpr uint8_t kClassAudio = 0x01, kSubControl = 0x01, kSubStreaming = 0x02;

void parseControl(AudioFunction& fn, const uint8_t* p, uint8_t len) {
    const uint8_t sub = p[2];
    const bool v2 = fn.uacVersion >= 2;
    switch (sub) {
    case 0x02: { // INPUT_TERMINAL
        Terminal t;
        t.input = true;
        if (v2 && len >= 17) {
            t.id = p[3]; t.type = le16(p + 4); t.clockId = p[7]; t.channels = p[8];
        } else if (!v2 && len >= 12) {
            t.id = p[3]; t.type = le16(p + 4); t.channels = p[7];
        } else {
            return;
        }
        fn.terminals.push_back(t);
        break;
    }
    case 0x03: { // OUTPUT_TERMINAL
        Terminal t;
        if (v2 && len >= 12) {
            t.id = p[3]; t.type = le16(p + 4); t.clockId = p[8];
        } else if (!v2 && len >= 9) {
            t.id = p[3]; t.type = le16(p + 4);
        } else {
            return;
        }
        fn.terminals.push_back(t);
        break;
    }
    case 0x0A: // CLOCK_SOURCE (solo UAC2; in UAC1 0x0A non esiste)
        if (v2 && len >= 8) {
            ClockEntity c;
            c.id = p[3]; c.subtype = sub; c.attributes = p[4]; c.controls = p[5];
            fn.clocks.push_back(c);
        }
        break;
    case 0x0B: // CLOCK_SELECTOR
        if (v2 && len >= 5) {
            ClockEntity c;
            c.id = p[3]; c.subtype = sub;
            const uint8_t n = p[4];
            for (uint8_t i = 0; i < n && 5u + i < len; ++i) c.sources.push_back(p[5 + i]);
            if (5u + n < len) c.controls = p[5 + n];
            fn.clocks.push_back(c);
        }
        break;
    case 0x0C: // CLOCK_MULTIPLIER
        if (v2 && len >= 6) {
            ClockEntity c;
            c.id = p[3]; c.subtype = sub; c.controls = p[5];
            c.sources.push_back(p[4]);
            fn.clocks.push_back(c);
        }
        break;
    default:
        break;
    }
}

void parseStreaming(const AudioFunction& fn, StreamAlt& a, const uint8_t* p, uint8_t len) {
    const uint8_t sub = p[2];
    const bool v2 = fn.uacVersion >= 2;
    if (sub == 0x01) { // AS_GENERAL
        if (v2 && len >= 16) {
            a.terminalLink = p[3];
            a.formatType = p[5];
            const uint32_t formats = le32(p + 6);
            a.pcm = (formats & 0x01u) != 0;
            a.isFloat = !a.pcm && (formats & 0x04u) != 0;
            a.channels = p[10];
        } else if (!v2 && len >= 7) {
            a.terminalLink = p[3];
            const uint16_t tag = le16(p + 5);
            a.pcm = tag == 0x0001;
            a.isFloat = tag == 0x0003;
        }
    } else if (sub == 0x02) { // FORMAT_TYPE
        if (v2 && len >= 6) {
            a.formatType = p[3];
            a.subslotSize = p[4];
            a.bitResolution = p[5];
        } else if (!v2 && len >= 8) {
            a.formatType = p[3];
            a.channels = p[4];
            a.subslotSize = p[5];
            a.bitResolution = p[6];
            const uint8_t n = p[7];
            if (n == 0) {
                if (len >= 14) { a.rateMin = le24(p + 8); a.rateMax = le24(p + 11); }
            } else {
                for (uint8_t i = 0; i < n && 8u + 3u * i + 3u <= len; ++i) a.rates.push_back(le24(p + 8 + 3 * i));
            }
        }
    }
}

void finalize(const AudioFunction& fn, StreamAlt& a) {
    a.supported = false;
    if (fn.uacVersion >= 3) { a.why = "USB Audio Class 3 non gestita"; return; }
    if (!a.data.present()) { a.why = "nessun endpoint dati"; return; }
    if (!a.data.isochronous()) { a.why = "endpoint non isocrono"; return; }
    if (a.formatType != 1) { a.why = "formato non di tipo I"; return; }
    if (!a.pcm && !a.isFloat) { a.why = "formato non PCM"; return; }
    if (a.channels == 0) { a.why = "nessun canale"; return; }
    if (a.isFloat ? a.subslotSize != 4 : (a.subslotSize < 2 || a.subslotSize > 4)) {
        a.why = "campioni da " + std::to_string(a.subslotSize) + " byte";
        return;
    }
    if (a.data.maxPacketBytes() < a.frameBytes()) { a.why = "pacchetto più piccolo di un frame"; return; }
    a.supported = true;
    a.why.clear();
}

const char* syncName(SyncType s) {
    switch (s) {
    case SyncType::Async: return "asincrono";
    case SyncType::Adaptive: return "adattivo";
    case SyncType::Sync: return "sincrono";
    default: return "senza sincronizzazione";
    }
}

const char* clockKind(uint8_t attributes) {
    switch (attributes & 0x03) {
    case 0: return "esterno";
    case 1: return "interno fisso";
    case 2: return "interno variabile";
    default: return "interno programmabile";
    }
}

} // namespace

bool StreamAlt::supportsRate(uint32_t rate) const noexcept {
    if (!rates.empty()) return std::find(rates.begin(), rates.end(), rate) != rates.end();
    if (rateMax > 0) return rate >= rateMin && rate <= rateMax;
    return true;
}

const ClockEntity* AudioFunction::clock(uint8_t id) const noexcept {
    for (const ClockEntity& c : clocks)
        if (c.id == id) return &c;
    return nullptr;
}

const Terminal* AudioFunction::terminal(uint8_t id) const noexcept {
    for (const Terminal& t : terminals)
        if (t.id == id) return &t;
    return nullptr;
}

std::vector<uint8_t> AudioFunction::streamingInterfaces() const {
    std::vector<uint8_t> v;
    for (const StreamAlt& a : alts)
        if (std::find(v.begin(), v.end(), a.interfaceNumber) == v.end()) v.push_back(a.interfaceNumber);
    return v;
}

bool AudioFunction::has(bool capture) const noexcept {
    for (const StreamAlt& a : alts)
        if (a.supported && a.capture == capture) return true;
    return false;
}

int DeviceInfo::mainFunction() const noexcept {
    for (size_t i = 0; i < functions.size(); ++i)
        if (functions[i].has(true) || functions[i].has(false)) return static_cast<int>(i);
    return -1;
}

std::string parseDescriptors(const uint8_t* d, size_t size, DeviceInfo& out) {
    out = DeviceInfo{};
    if (d == nullptr || size < 18) return "descrittori assenti o troppo corti";
    int iface = -1, ifClass = -1, ifSub = -1;
    int fnIndex = -1;   // funzione corrente: l'ultimo AudioControl visto
    int altIndex = -1;  // alt setting corrente (se ha endpoint)
    int lastEp = 0;     // 1 = l'ultimo endpoint era quello dei dati (per il CS_ENDPOINT che segue)
    size_t pos = 0;
    bool stop = false;
    while (!stop && pos + 2 <= size) {
        const uint8_t len = d[pos];
        if (len < 2 || pos + len > size) break; // troncato: si tiene quello letto fin qui
        const uint8_t type = d[pos + 1];
        const uint8_t* p = d + pos;
        switch (type) {
        case kDescDevice:
            if (len >= 12) { out.bcdUSB = le16(p + 2); out.vendorId = le16(p + 8); out.productId = le16(p + 10); }
            break;
        case kDescConfig:
            if (++out.configurations > 1) stop = true; // solo la prima configurazione
            break;
        case kDescInterface:
            if (len < 9) break;
            iface = p[2];
            ifClass = p[5];
            ifSub = p[6];
            altIndex = -1;
            lastEp = 0;
            if (ifClass == kClassAudio && ifSub == kSubControl) {
                if (p[3] == 0) {
                    AudioFunction f;
                    f.uacVersion = p[7] == 0x20 ? 2 : (p[7] == 0x30 ? 3 : 1);
                    f.controlInterface = static_cast<uint8_t>(iface);
                    out.functions.push_back(std::move(f));
                    fnIndex = static_cast<int>(out.functions.size()) - 1;
                }
            } else if (ifClass == kClassAudio && ifSub == kSubStreaming && fnIndex >= 0 && p[4] > 0) {
                StreamAlt a;
                a.interfaceNumber = static_cast<uint8_t>(iface);
                a.altSetting = p[3];
                auto& alts = out.functions[static_cast<size_t>(fnIndex)].alts;
                alts.push_back(std::move(a));
                altIndex = static_cast<int>(alts.size()) - 1;
            }
            break;
        case kCsInterface:
            if (fnIndex < 0 || len < 3) break;
            {
                AudioFunction& fn = out.functions[static_cast<size_t>(fnIndex)];
                if (ifClass == kClassAudio && ifSub == kSubControl && iface == fn.controlInterface) parseControl(fn, p, len);
                else if (ifClass == kClassAudio && ifSub == kSubStreaming && altIndex >= 0)
                    parseStreaming(fn, fn.alts[static_cast<size_t>(altIndex)], p, len);
            }
            break;
        case kDescEndpoint:
            if (len >= 7 && fnIndex >= 0 && altIndex >= 0) {
                StreamAlt& a = out.functions[static_cast<size_t>(fnIndex)].alts[static_cast<size_t>(altIndex)];
                EndpointInfo ep;
                ep.address = p[2];
                ep.attributes = p[3];
                ep.maxPacketRaw = le16(p + 4);
                ep.interval = p[6];
                if (len >= 9) { ep.refresh = p[7]; ep.synchAddress = p[8]; }
                if (!ep.isochronous()) { lastEp = 0; break; }
                // feedback: dichiarato come tale, oppure il secondo endpoint dell'alt (UAC1 lo collega con bSynchAddress)
                if (ep.usage() == 1 || a.data.present()) {
                    a.feedback = ep;
                    lastEp = 2;
                } else {
                    a.data = ep;
                    a.capture = ep.in();
                    lastEp = 1;
                }
            }
            break;
        case kCsEndpoint:
            if (len >= 4 && lastEp == 1 && p[2] == 0x01 && fnIndex >= 0 && altIndex >= 0) {
                AudioFunction& fn = out.functions[static_cast<size_t>(fnIndex)];
                if (fn.uacVersion == 1) fn.alts[static_cast<size_t>(altIndex)].uac1FreqControl = (p[3] & 0x01) != 0;
            }
            break;
        default:
            break;
        }
        pos += len;
    }
    for (AudioFunction& fn : out.functions)
        for (StreamAlt& a : fn.alts) finalize(fn, a);
    if (out.functions.empty()) return "nessuna interfaccia USB Audio";
    return {};
}

std::string describe(const DeviceInfo& info) {
    std::string s;
    char b[320];
    std::snprintf(b, sizeof b, "Scheda %04x:%04x, USB %x.%02x%s\n", info.vendorId, info.productId, info.bcdUSB >> 8, info.bcdUSB & 0xff,
                  info.configurations > 1 ? " (più configurazioni: uso la prima)" : "");
    s += b;
    for (const AudioFunction& fn : info.functions) {
        if (fn.alts.empty()) continue; // es. il controllo del MIDI
        std::snprintf(b, sizeof b, "Funzione audio UAC%d, controllo sull'interfaccia %u\n", fn.uacVersion, fn.controlInterface);
        s += b;
        for (const ClockEntity& c : fn.clocks) {
            if (c.subtype == 0x0A)
                std::snprintf(b, sizeof b, "  clock %u: sorgente %s, frequenza %s\n", c.id, clockKind(c.attributes),
                              (c.controls & 0x03) == 0x03 ? "programmabile" : ((c.controls & 0x03) == 0x01 ? "solo lettura" : "fissa"));
            else if (c.subtype == 0x0B)
                std::snprintf(b, sizeof b, "  clock %u: selettore con %zu ingressi\n", c.id, c.sources.size());
            else
                std::snprintf(b, sizeof b, "  clock %u: moltiplicatore\n", c.id);
            s += b;
        }
        for (const StreamAlt& a : fn.alts) {
            std::snprintf(b, sizeof b, "  %s: interfaccia %u alt %u, %u canali, %u bit in %u byte%s, EP 0x%02x %s, max %d B, bInterval %u",
                          a.capture ? "ingresso" : "uscita", a.interfaceNumber, a.altSetting, a.channels, a.bitResolution, a.subslotSize,
                          a.isFloat ? " float" : "", a.data.address, syncName(a.data.sync()), a.data.maxPacketBytes(), a.data.interval);
            s += b;
            if (a.feedback.present()) {
                std::snprintf(b, sizeof b, ", feedback EP 0x%02x (bInterval %u)", a.feedback.address, a.feedback.interval);
                s += b;
            }
            if (!a.rates.empty()) {
                s += ", frequenze";
                for (uint32_t r : a.rates) s += " " + std::to_string(r);
            } else if (a.rateMax > 0) {
                s += ", frequenze " + std::to_string(a.rateMin) + "-" + std::to_string(a.rateMax);
            }
            if (!a.supported) s += " [non gestito: " + a.why + "]";
            s += "\n";
        }
    }
    return s;
}

} // namespace usbaudio

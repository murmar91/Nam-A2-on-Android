// UacDescriptors.h — lettura dei descrittori USB Audio Class 1.0 e 2.0: solo quello che serve allo streaming
// (clock, terminali, formati degli alt setting, endpoint isocroni e di feedback).
#pragma once

#include <cstddef>
#include <cstdint>
#include <string>
#include <vector>

namespace usbaudio {

enum class SyncType : uint8_t { None = 0, Async = 1, Adaptive = 2, Sync = 3 };

struct EndpointInfo {
    uint8_t address = 0;        // 0 = assente
    uint8_t attributes = 0;
    uint16_t maxPacketRaw = 0;
    uint8_t interval = 0;
    uint8_t refresh = 0;        // UAC1: bRefresh (endpoint di feedback)
    uint8_t synchAddress = 0;   // UAC1: bSynchAddress

    bool present() const noexcept { return address != 0; }
    bool in() const noexcept { return (address & 0x80) != 0; }
    bool isochronous() const noexcept { return (attributes & 0x03) == 0x01; }
    SyncType sync() const noexcept { return static_cast<SyncType>((attributes >> 2) & 0x03); }
    /// 0 dati, 1 feedback, 2 dati usati anche come feedback implicito
    uint8_t usage() const noexcept { return (attributes >> 4) & 0x03; }
    /// Byte massimi per pacchetto: in alta velocità fino a 3 transazioni per microframe (bit 11-12).
    int maxPacketBytes() const noexcept { return (maxPacketRaw & 0x7ff) * (1 + ((maxPacketRaw >> 11) & 0x03)); }
};

struct ClockEntity {
    uint8_t id = 0;
    uint8_t subtype = 0;            // 0x0A sorgente, 0x0B selettore, 0x0C moltiplicatore
    uint8_t attributes = 0;         // sorgente: 0 esterno, 1 interno fisso, 2 interno variabile, 3 interno programmabile
    uint8_t controls = 0;           // sorgente: bit 0-1 frequenza (1 sola lettura, 3 programmabile)
    std::vector<uint8_t> sources;   // selettore: ingressi (pin 1..n); moltiplicatore: la sorgente
};

struct Terminal {
    uint8_t id = 0;
    uint16_t type = 0;
    bool input = false;             // Input Terminal (true) o Output Terminal
    uint8_t clockId = 0;            // UAC2: bCSourceID
    uint8_t channels = 0;           // Input Terminal
};

struct StreamAlt {
    uint8_t interfaceNumber = 0;
    uint8_t altSetting = 0;
    uint8_t terminalLink = 0;
    bool capture = false;           // endpoint dati IN: dalla scheda al telefono
    bool pcm = false, isFloat = false;
    uint8_t formatType = 0;
    uint8_t channels = 0;
    uint8_t subslotSize = 0;        // byte per campione
    uint8_t bitResolution = 0;
    std::vector<uint32_t> rates;    // UAC1: frequenze elencate
    uint32_t rateMin = 0, rateMax = 0; // UAC1: intervallo continuo
    bool uac1FreqControl = false;   // UAC1: la frequenza si imposta sull'endpoint
    EndpointInfo data, feedback;
    bool supported = false;         // formato ed endpoint gestiti dal driver
    std::string why;                // perché non è gestito

    int frameBytes() const noexcept { return channels * subslotSize; }
    /// UAC1: frequenza in elenco o nell'intervallo; UAC2: sempre (decide il clock della scheda).
    bool supportsRate(uint32_t rate) const noexcept;
    bool hasFeedback() const noexcept { return feedback.present(); }
};

struct AudioFunction {
    int uacVersion = 1;             // 1, 2 (3 non gestito)
    uint8_t controlInterface = 0;
    std::vector<ClockEntity> clocks;
    std::vector<Terminal> terminals;
    std::vector<StreamAlt> alts;    // alt setting con endpoint (gli alt 0 "a riposo" non compaiono)

    const ClockEntity* clock(uint8_t id) const noexcept;
    const Terminal* terminal(uint8_t id) const noexcept;
    std::vector<uint8_t> streamingInterfaces() const;
    /// Almeno un formato gestito nella direzione indicata.
    bool has(bool capture) const noexcept;
};

struct DeviceInfo {
    uint16_t bcdUSB = 0, vendorId = 0, productId = 0;
    int configurations = 0;
    std::vector<AudioFunction> functions;
    /// Funzione da usare: la prima con almeno un formato gestito; -1 se nessuna.
    int mainFunction() const noexcept;
};

/// "" se ok, altrimenti il motivo. I descrittori sono quelli di UsbDeviceConnection.getRawDescriptors()
/// (descrittore del dispositivo seguito dalla configurazione; si legge solo la prima configurazione).
std::string parseDescriptors(const uint8_t* data, size_t size, DeviceInfo& out);

/// Descrizione leggibile, una riga per elemento (registro e app di prova).
std::string describe(const DeviceInfo& info);

} // namespace usbaudio

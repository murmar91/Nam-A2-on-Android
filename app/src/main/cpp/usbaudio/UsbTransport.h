// UsbTransport.h — accesso al dispositivo USB. Sul telefono: usbfs (UsbfsTransport, ioctl sul file descriptor di
// UsbDeviceConnection). Nei test su PC: una scheda simulata in tempo virtuale.
#pragma once

#include <chrono>
#include <cstdint>
#include <ctime>
#include <thread>

#include "UacTiming.h"

namespace usbaudio {

constexpr int kMaxIsoPackets = 128; // limite di usbfs per URB isocrono

struct IsoPacket {
    uint32_t length = 0;        // byte chiesti (IN) o da inviare (OUT)
    uint32_t actualLength = 0;  // byte arrivati o inviati
    int32_t status = 0;         // 0 o -errno
};

/// URB isocrono. Regola di usbfs: i dati del pacchetto i stanno nel buffer all'offset uguale alla somma delle `length`
/// dei pacchetti precedenti (anche in ingresso, dove un pacchetto può arrivare più corto: restano dei buchi).
struct IsoUrb {
    uint8_t endpoint = 0;
    uint8_t* buffer = nullptr;
    int bufferSize = 0;
    int numPackets = 0;
    IsoPacket packets[kMaxIsoPackets];
    int32_t status = 0;
    // del motore
    int tag = 0;
    bool submitted = false;
    // del trasporto
    void* impl = nullptr;
};

class UsbTransport {
public:
    virtual ~UsbTransport() = default;
    /// Byte trasferiti o -errno.
    virtual int control(uint8_t requestType, uint8_t request, uint16_t value, uint16_t index, uint8_t* data, uint16_t length,
                        unsigned timeoutMs) = 0;
    /// 0 o -errno. Se l'interfaccia è del driver audio del kernel, la stacca (come claimInterface(force) di Android).
    virtual int claimInterface(int iface) = 0;
    /// 0 o -errno. Restituisce l'interfaccia al kernel (Android può riusare la scheda).
    virtual int releaseInterface(int iface) = 0;
    virtual int setInterface(int iface, int alt) = 0;
    virtual UsbSpeed speed() = 0;
    /// Strutture del trasporto per l'URB (prima dell'avvio, mai nel thread audio).
    virtual int prepareUrb(IsoUrb& urb) = 0;
    virtual void releaseUrb(IsoUrb& urb) = 0;
    /// 0 o -errno.
    virtual int submit(IsoUrb& urb) = 0;
    /// 0 o -errno (-EINVAL se l'URB è già completato).
    virtual int discard(IsoUrb& urb) = 0;
    /// Bloccante: attende un URB completato (o annullato). 0 o -errno (-ENODEV: scheda scollegata).
    virtual int reap(IsoUrb*& urb) = 0;
    /// Orologio dei tempi del flusso (ns, monotono): quello del telefono; con le schede simulate il loro tempo virtuale.
    virtual int64_t timeNs() noexcept {
        timespec ts{};
        clock_gettime(CLOCK_MONOTONIC, &ts);
        return static_cast<int64_t>(ts.tv_sec) * 1000000000LL + ts.tv_nsec;
    }
    /// Attesa sullo stesso orologio.
    virtual void waitNs(int64_t ns) { std::this_thread::sleep_for(std::chrono::nanoseconds(ns)); }
};

} // namespace usbaudio

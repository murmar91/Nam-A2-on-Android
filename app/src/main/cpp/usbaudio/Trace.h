// Trace.h — scatola nera del thread USB: gli eventi che servono a capire un difetto il giorno dopo, ciascuno col suo istante.
// Il thread USB li mette in una coda senza lock; chi registra la svuota quando vuole (UsbAudioDevice::takeTrace()).
//
// Una riga per evento: millisecondi dall'avvio, una lettera, i dati (tempi in ms). Le legge scripts/scatola_usb.py, e
// tests/host/usb_replay.cpp le ripete contro una scheda simulata.
//   K avvio             48000 u1.000 q4 s76          frequenza, durata degli URB, quanti in coda, scorta (frame)
//   T prova della scheda b62.0 a20.0                  bus fermo per tanto prima di cominciare; audio arretrato che ha mandato (a- = niente audio)
//   P pausa del thread  5.21 a 7>4 w4.90 r2.10       durata; fase (a attesa degli URB, i invio, e elaborazione); core prima>dopo;
//                                                    tempo passato pronto ma senza un core (w- = non si sa); ritardo dell'URB sul bus
//   I interruzione      u 2.30 r5.30                 verso (i ingresso, u uscita), bus fermo per tanto, ritardo dell'URB
//   A arretrato         2.00                         audio in più arrivato dopo un'interruzione, a flussi non riattivati
//   S coda svuotata     b q4>8 2.30                  perché (a avvio, b buco nel suono, z silenzio, f sfumatura), coda prima>dopo, spostamento
//   R flussi riattivati 17.2 q8 a0.00                silenzio fra vecchi e nuovi, coda, audio arretrato buttato via
//   B buco d'uscita     35/48                        frame nella scorta / frame mancanti
//   E errori            i 0 x12                      verso (x invio di un URB), tipo (PacketErrorKind, o errno), quanti
//   M scorta alzata     124                          frame
//   C silenzio          48                           frame d'ingresso persi dalla scheda, sostituiti
//   N minuto            -3                           frame arrivati in più o in meno del normale nell'ultimo minuto
//   F fine              0                            0 arresto chiesto, 1 scheda sparita dal bus, 2 altro motivo (è nel registro)
#pragma once

#include <atomic>
#include <cstdint>
#include <cstdio>
#include <string>

namespace usbaudio {

struct TraceEvent {
    int64_t ns = 0;
    char kind = 0;
    char tag = 0;        // fase, verso o motivo
    int16_t a = 0, b = 0;
    float x = 0.0f, y = 0.0f, z = 0.0f;
};

/// Coda a un produttore (il thread USB; l'avvio, prima che il thread parta) e un consumatore. Piena: l'evento si perde e si conta.
class Trace {
public:
    static constexpr uint32_t kSize = 2048;

    void push(const TraceEvent& e) noexcept {
        const uint32_t w = mWrite.load(std::memory_order_relaxed);
        if (w - mRead.load(std::memory_order_acquire) >= kSize) {
            mLost.fetch_add(1, std::memory_order_relaxed);
            return;
        }
        mRing[w % kSize] = e;
        mWrite.store(w + 1, std::memory_order_release);
    }
    bool pop(TraceEvent& e) noexcept {
        const uint32_t r = mRead.load(std::memory_order_relaxed);
        if (r == mWrite.load(std::memory_order_acquire)) return false;
        e = mRing[r % kSize];
        mRead.store(r + 1, std::memory_order_release);
        return true;
    }
    uint32_t takeLost() noexcept { return mLost.exchange(0, std::memory_order_relaxed); }

private:
    TraceEvent mRing[kSize];
    std::atomic<uint32_t> mWrite{0}, mRead{0}, mLost{0};
};

/// Una riga (senza a capo); base = istante dell'avvio.
inline std::string traceLine(const TraceEvent& e, int64_t base) {
    char b[128], w[24] = "w-";
    const double x = static_cast<double>(e.x), y = static_cast<double>(e.y), z = static_cast<double>(e.z);
    int n = std::snprintf(b, sizeof b, "%.1f %c ", static_cast<double>(e.ns - base) / 1e6, e.kind);
    char* p = b + n;
    const size_t left = sizeof b - static_cast<size_t>(n);
    switch (e.kind) {
    case 'K': std::snprintf(p, left, "%.0f u%.3f q%d s%d", x, y, e.a, e.b); break;
    case 'T':
        if (y < 0.0) std::snprintf(p, left, "b%.1f a-", x);
        else std::snprintf(p, left, "b%.1f a%.2f", x, y);
        break;
    case 'P':
        if (y >= 0.0) std::snprintf(w, sizeof w, "w%.2f", y);
        std::snprintf(p, left, "%.2f %c %d>%d %s r%.2f", x, e.tag, e.a, e.b, w, z);
        break;
    case 'I': std::snprintf(p, left, "%c %.2f r%.2f", e.tag, x, y); break;
    case 'S': std::snprintf(p, left, "%c q%d>%d %.2f", e.tag, e.a, e.b, x); break;
    case 'R': std::snprintf(p, left, "%.1f q%d a%.2f", x, e.a, y); break;
    case 'B': std::snprintf(p, left, "%d/%d", e.a, e.b); break;
    case 'E': std::snprintf(p, left, "%c %d x%d", e.tag, e.a, e.b); break;
    case 'A': std::snprintf(p, left, "%.2f", x); break;
    default: std::snprintf(p, left, "%d", e.a); break;
    }
    return b;
}

} // namespace usbaudio

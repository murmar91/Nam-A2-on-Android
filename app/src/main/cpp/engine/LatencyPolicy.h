// LatencyPolicy.h — decisioni pure del motore (testate su PC, nessuna dipendenza Android): buffer d'uscita automatico,
// bersaglio ADPF, ordine e arresto dei tentativi d'avvio.
//
// La scorta d'ingresso (il vecchio «cuscinetto») non è più qui: la gestisce InputBridge, che la misura e la adatta da solo.
#pragma once

#include <algorithm>
#include <cstdint>
#include <string>

namespace engine::latency {

// ---- Buffer d'uscita «Auto» ----
// Il buffer d'uscita (in burst) decide quanto lavoro anticipato c'è fra l'app e la scheda: poco = latenza bassa ma uno
// scatto (xrun) ogni volta che il telefono è lento a chiamare la callback. In «Auto» si parte basso e si sale di un burst
// quando compaiono xrun: ogni telefono trova il suo valore da solo (e l'app lo ricorda per la volta dopo).

/// Burst iniziali in Auto: quelli appresi nelle sessioni precedenti, altrimenti 2 (1 in «Latenza minima»).
inline int autoStartBursts(int learned, bool minLatency) noexcept {
    if (minLatency) return 1;
    return learned > 0 ? std::clamp(learned, 1, 8) : 2;
}

/// Massimo in Auto: 6 burst (12 ms a 48 kHz con burst 96, 24 ms con 192), mai oltre la capacità dello stream.
inline int autoMaxBursts(int capacityFrames, int burstFrames) noexcept {
    if (burstFrames <= 0) return 1;
    return std::clamp(capacityFrames / burstFrames, 1, 6);
}

/// Pausa minima fra due aumenti: gli xrun arrivano a grappoli, un solo burst in più per grappolo.
constexpr int kAutoRaiseHoldoffMs = 300;
/// Nel primo secondo dopo l'avvio gli xrun non contano (assestamento di ADPF e delle cache).
constexpr int kAutoSettleMs = 1000;

/// Nuovi burst in Auto: uno in più se sono comparsi xrun e l'ultimo aumento è abbastanza lontano.
inline int autoBufferBursts(int current, int maxBursts, bool newXruns, int msSinceLastRaise) noexcept {
    if (!newXruns || msSinceLastRaise < kAutoRaiseHoldoffMs) return current;
    return std::min(current + 1, std::max(current, maxBursts));
}

// ---- ADPF ----

/// Frazione del tempo di un burst data come obiettivo ad ADPF: il sistema porta la CPU a finire il lavoro in metà tempo,
/// così resta margine per i picchi (con l'obiettivo pieno la CPU può restare lenta finché la callback non è già al limite).
constexpr double kAdpfTargetFraction = 0.5;

/// Obiettivo di durata del lavoro per ADPF (ns): metà del tempo del burst, almeno 200 µs.
inline int64_t adpfTargetNanos(int burstFrames, int sampleRate) noexcept {
    if (burstFrames <= 0 || sampleRate <= 0) return 1'000'000;
    const double period = 1.0e9 * burstFrames / sampleRate;
    return std::max<int64_t>(200'000, static_cast<int64_t>(period * kAdpfTargetFraction));
}

/// Durata riportata ad ADPF, riportata a un burst intero (come fa Oboe); < 0 = callback troppo corta, non riportare.
inline int64_t adpfNormalizedNanos(int64_t spentNanos, int burstFrames, int numFrames) noexcept {
    if (numFrames <= 0 || burstFrames <= 0) return -1;
    const double scaler = static_cast<double>(burstFrames) / numFrames;
    if (scaler >= 2.0) return -1;
    return static_cast<int64_t>(spentNanos * scaler);
}

// ---- Avvio ----
// I modi d'apertura si provano in ordine (vedi AudioEngine::start). Ogni scheda + telefono ha il suo modo che funziona:
// l'app ricorda quello riuscito e la volta dopo lo prova per primo (un esclusivo che fallisce dopo 4 s, come su Xiaomi +
// EVO8, non si ripete a ogni avvio).

/// Ordine dei tentativi: prima [first] (riuscito l'ultima volta, -1 = nessuno), poi gli altri nell'ordine solito, saltando
/// quelli con il bit acceso in [skipMask]. Scrive in [order] (almeno [count] posti) e ritorna quanti sono.
inline int attemptOrder(int first, int count, uint32_t skipMask, int* order) noexcept {
    int n = 0;
    const auto skip = [skipMask](int i) { return i < 32 && ((skipMask >> i) & 1u) != 0; };
    if (first >= 0 && first < count && !skip(first)) order[n++] = first;
    for (int i = 0; i < count; ++i)
        if (i != first && !skip(i)) order[n++] = i;
    return n;
}

/// Politica MMAP esclusiva di Android 16+ per il tipo di scheda (AAudio_getPlatformMMapExclusivePolicy): 1 = mai.
constexpr int kMmapPolicyNever = 1;

/// Tentativi da saltare secondo la politica MMAP: [exclusiveBoth] (bit del tentativo esclusivo in entrambe le direzioni)
/// se l'esclusivo non c'è né in uscita né in ingresso, [exclusiveOut] (esclusivo solo in uscita) se non c'è in uscita.
/// Valori < 0 = politica sconosciuta (Android < 16): non si salta niente.
inline uint32_t mmapSkipMask(int policyOut, int policyIn, int exclusiveBoth, int exclusiveOut) noexcept {
    uint32_t m = 0;
    if (policyOut == kMmapPolicyNever && policyIn == kMmapPolicyNever) m |= 1u << exclusiveBoth;
    if (policyOut == kMmapPolicyNever) m |= 1u << exclusiveOut;
    return m;
}

// ---- Avvio con una scheda USB scelta ("stretto") ----
// Se il servizio audio di Android si blocca, ogni tentativo può farlo crollare di nuovo e, peggio, il sistema può
// ripiegare su microfono e altoparlante del telefono mentre l'utente crede di suonare con la scheda. Quindi, con una
// scheda USB scelta: (1) uno stream aperto su un dispositivo diverso da quello scelto è un fallimento; (2) dopo
// kStopAfterSystemEvents eventi «di sistema» si smette di provare e si dice la cosa chiara all'utente.

/// Eventi di sistema (ErrorDisconnected o dispositivo diverso da quello scelto) dopo i quali ci si ferma.
constexpr int kStopAfterSystemEvents = 2;

/// true = con scheda scelta (strict) l'avvio si ferma qui invece di provare gli altri tentativi.
inline bool shouldStopStarting(bool strict, int systemEvents) noexcept { return strict && systemEvents >= kStopAfterSystemEvents; }

/// Pausa prima del tentativo successivo (ms): più lunga dopo un evento di sistema, perché il servizio audio riparta.
inline int pauseBeforeNextAttemptMs(bool lastWasSystemEvent) noexcept { return lastWasSystemEvent ? 1500 : 250; }

/// Testo dell'errore di un tentativo di avvio: è un evento di sistema?
inline bool isSystemEvent(const std::string& error) noexcept {
    return error.find("ErrorDisconnected") != std::string::npos || error.find("diverso da quello scelto") != std::string::npos;
}

} // namespace engine::latency

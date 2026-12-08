// Decisioni pure del motore (engine/LatencyPolicy.h): buffer automatico, ADPF, tentativi d'avvio.
#include <cstdio>
#include <cstdlib>
#include "engine/LatencyPolicy.h"

using namespace engine::latency;

static int fails = 0;
#define CHECK(c) do { if (!(c)) { std::printf("  FAIL %s:%d  %s\n", __FILE__, __LINE__, #c); ++fails; } } while (0)

int main() {
    // buffer d'uscita «Auto»: si parte dal valore appreso (o 2), da 1 in «Latenza minima»
    CHECK(autoStartBursts(0, false) == 2);
    CHECK(autoStartBursts(3, false) == 3);
    CHECK(autoStartBursts(12, false) == 8);      // un valore appreso assurdo resta nei limiti
    CHECK(autoStartBursts(0, true) == 1);
    CHECK(autoStartBursts(4, true) == 1);        // «Latenza minima» riparte sempre dal minimo
    // massimo: 6 burst, mai oltre la capacità dello stream
    CHECK(autoMaxBursts(4096, 96) == 6);
    CHECK(autoMaxBursts(384, 96) == 4);
    CHECK(autoMaxBursts(96, 96) == 1);
    CHECK(autoMaxBursts(1000, 0) == 1);
    // si sale di un burst per grappolo di xrun, con una pausa minima fra due aumenti, fino al massimo
    CHECK(autoBufferBursts(2, 6, false, 10000) == 2);        // nessun xrun nuovo
    CHECK(autoBufferBursts(2, 6, true, 10000) == 3);
    CHECK(autoBufferBursts(2, 6, true, kAutoRaiseHoldoffMs - 1) == 2); // stesso grappolo
    CHECK(autoBufferBursts(6, 6, true, 10000) == 6);         // già al massimo
    CHECK(autoBufferBursts(7, 6, true, 10000) == 7);         // sopra il massimo (scelta appresa): non si scende da soli

    // ordine dei tentativi d'avvio: quello riuscito l'ultima volta per primo, poi gli altri; quelli inutili saltati
    {
        int o[8];
        int n = attemptOrder(-1, 8, 0, o);
        CHECK(n == 8 && o[0] == 0 && o[7] == 7);
        n = attemptOrder(2, 8, 0, o);
        CHECK(n == 8 && o[0] == 2 && o[1] == 0 && o[2] == 1 && o[3] == 3);
        n = attemptOrder(7, 8, 0, o);
        CHECK(n == 8 && o[0] == 7 && o[1] == 0 && o[7] == 6);
        n = attemptOrder(9, 8, 0, o);                 // indice non valido (versione vecchia): ordine solito
        CHECK(n == 8 && o[0] == 0);
        n = attemptOrder(-1, 8, 0b11u, o);            // esclusivi saltati
        CHECK(n == 6 && o[0] == 2);
        n = attemptOrder(0, 8, 0b11u, o);             // ricordato un esclusivo ma ora è da saltare
        CHECK(n == 6 && o[0] == 2);
    }
    // politica MMAP di Android 16: si salta l'esclusivo solo se la piattaforma dice «mai»
    CHECK(mmapSkipMask(-1, -1, 0, 1) == 0u);          // Android < 16: politica sconosciuta
    CHECK(mmapSkipMask(2, 2, 0, 1) == 0u);            // AUTO
    CHECK(mmapSkipMask(1, 1, 0, 1) == 0b11u);         // mai in entrambe le direzioni
    CHECK(mmapSkipMask(1, 2, 0, 1) == 0b10u);         // mai in uscita: l'esclusivo solo in uscita non serve
    CHECK(mmapSkipMask(2, 1, 0, 1) == 0u);            // mai in ingresso: l'uscita esclusiva serve ancora

    // obiettivo ADPF: metà del burst (96 frame a 48 kHz = 2 ms -> 1 ms), mai sotto 200 µs
    CHECK(adpfTargetNanos(96, 48000) == 1'000'000);
    CHECK(adpfTargetNanos(192, 48000) == 2'000'000);
    CHECK(adpfTargetNanos(16, 48000) == 200'000);   // 0,33 ms * 0,5 = 167 µs -> 200 µs
    CHECK(adpfTargetNanos(0, 48000) == 1'000'000);  // dati non validi: valore di sicurezza
    CHECK(adpfTargetNanos(96, 0) == 1'000'000);

    // durata riportata a un burst intero; callback troppo corte (<= metà burst) scartate
    CHECK(adpfNormalizedNanos(500'000, 96, 96) == 500'000);
    CHECK(adpfNormalizedNanos(250'000, 96, 64) == 375'000);
    CHECK(adpfNormalizedNanos(250'000, 96, 48) == -1);   // fattore 2,0: scartata (come Oboe)
    CHECK(adpfNormalizedNanos(250'000, 96, 40) == -1);   // 96/40 = 2,4 >= 2
    CHECK(adpfNormalizedNanos(250'000, 96, 0) == -1);
    CHECK(adpfNormalizedNanos(700'000, 96, 192) == 350'000);

    // avvio con scheda USB scelta: ci si ferma al secondo evento di sistema, solo in modo «stretto»
    CHECK(!shouldStopStarting(true, 0));
    CHECK(!shouldStopStarting(true, 1));
    CHECK(shouldStopStarting(true, 2));
    CHECK(shouldStopStarting(true, 5));
    CHECK(!shouldStopStarting(false, 5));        // dispositivi del telefono: tutti i tentativi come prima
    CHECK(pauseBeforeNextAttemptMs(false) == 250);
    CHECK(pauseBeforeNextAttemptMs(true) == 1500);
    CHECK(isSystemEvent("avvio uscita ErrorDisconnected"));
    CHECK(isSystemEvent("avvio ingresso ErrorDisconnected"));
    CHECK(isSystemEvent("dispositivo di uscita diverso da quello scelto (scelto id 27, aperto id 3)"));
    CHECK(!isSystemEvent("apertura uscita ErrorInvalidFormat"));
    CHECK(!isSystemEvent("frequenze diverse (ingresso 44100 Hz, uscita 48000 Hz)")); // altro errore: si continua
    CHECK(!isSystemEvent(""));

    std::printf(fails ? "latency_tests: %d FALLITI\n" : "latency_tests: tutti superati\n", fails);
    return fails ? 1 : 0;
}

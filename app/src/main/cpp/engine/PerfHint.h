// PerfHint.h — sessione ADPF (APerformanceHint) per il thread audio, caricata a runtime da libandroid.so.
//
// Perché non quella di Oboe: Oboe dà come obiettivo l'intero tempo del burst e non dice se la sessione si è aperta.
// Qui l'obiettivo è scelto da noi (vedi LatencyPolicy.h) e lo stato è leggibile (statistiche e rapporto di diagnosi).
// L'API esiste da Android 13 (API 33); prima la sessione non si apre e tutto resta com'era.
#pragma once

#include <atomic>
#include <cstdint>
#include <sys/types.h>

namespace engine {

class PerfHint {
public:
    /// Apre la sessione per il thread [tid]: va chiamata DAL thread audio (tid giusto), durante i blocchi di avvio.
    /// Ritorna 0 se ok, altrimenti un codice negativo (-1000... libreria o funzioni mancanti, -1 sessione rifiutata).
    int open(pid_t tid, int64_t targetNanos) noexcept;
    /// Durata effettiva dell'ultima callback (ns). Non fa nulla se la sessione non è aperta.
    void report(int64_t actualNanos) noexcept;
    /// Dal thread di controllo, dopo aver fermato gli stream.
    void close() noexcept;

    bool isOpen() const noexcept { return mSession.load(std::memory_order_acquire) != nullptr; }
    /// 0 = non tentata, 1 = attiva, < 0 = codice d'errore di open().
    int status() const noexcept { return mStatus.load(std::memory_order_relaxed); }
    int64_t targetNanos() const noexcept { return mTarget.load(std::memory_order_relaxed); }

private:
    std::atomic<void*> mSession{nullptr};
    std::atomic<int> mStatus{0};
    std::atomic<int64_t> mTarget{0};
};

} // namespace engine

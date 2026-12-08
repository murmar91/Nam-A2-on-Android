#pragma once
// Registro di diagnosi del motore: le operazioni di controllo (apertura/avvio/arresto degli stream,
// errori, scollegamenti) con l'ora, più la "fase" corrente di un'operazione che potrebbe bloccarsi.
// Mai usato dal thread audio. L'app lo include nel rapporto di diagnosi.
#include <string>

namespace diag {

/// Aggiunge una riga (printf) al registro e a logcat.
void log(const char* fmt, ...) __attribute__((format(printf, 1, 2)));

/// Tutte le righe (le più vecchie oltre il limite vengono scartate).
std::string dump();

/// Fase dell'operazione in corso: stringa letterale (statica) oppure nullptr = nessuna.
void setStage(const char* literal);

/// "fase (da N,N s)" oppure stringa vuota se non c'è un'operazione in corso. Senza lock.
std::string stage();

} // namespace diag

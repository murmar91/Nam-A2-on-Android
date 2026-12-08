// UsbLog.h — registro del driver: va su logcat (tag "UsbAudio") e in un testo che l'app legge con drainLog().
#pragma once

#include <string>

namespace usbaudio {

/// Una riga di registro. Usa un mutex e alloca: solo per eventi ed errori, mai nel percorso audio normale.
void logf(const char* fmt, ...) __attribute__((format(printf, 1, 2)));

/// Testo accumulato dall'ultima chiamata (al massimo ~64 KB: oltre si perdono le righe più vecchie).
std::string drainLog();

/// Errore leggibile da un valore -errno: "-19 ENODEV (No such device)".
std::string errText(int negErrno);

} // namespace usbaudio

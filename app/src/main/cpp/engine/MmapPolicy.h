// MmapPolicy.h — politica MMAP esclusiva della piattaforma per un tipo di dispositivo (Android 16+), caricata a runtime.
//
// AAudio_getPlatformMMapExclusivePolicy (API 36) dice se il percorso a latenza minima (MMAP esclusivo) esiste per le
// schede USB, le cuffie, il microfono... Sulle versioni precedenti la funzione non c'è e la risposta è -1 (sconosciuta):
// si prova comunque, come prima. Serve al rapporto di diagnosi e a non tentare un esclusivo che la piattaforma esclude.
#pragma once

#include <cstdint>

namespace engine {

/// [deviceType] = AudioDeviceInfo.TYPE_* (stessi valori di AAudio_DeviceType). Ritorna -1 se non disponibile,
/// altrimenti 0 non specificata, 1 mai, 2 automatica, 3 sempre.
int mmapExclusivePolicy(int32_t deviceType, bool input) noexcept;

/// Testo breve per il registro: "mai", "auto", "sempre", "?".
const char* mmapPolicyName(int policy) noexcept;

} // namespace engine

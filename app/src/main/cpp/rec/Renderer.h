// Renderer.h — esportazione di una sessione: mix (o singola traccia) calcolato fuori dal tempo reale, su un
// thread normale, con una COPIA della catena (stessi parametri, ordine e modelli NAM) per le take ri-amplificate.
// Il motore dal vivo non viene toccato: si può esportare mentre si suona.
#pragma once

#include <array>
#include <atomic>
#include <string>

#include "../dsp/IrLoader.h"
#include "../engine/Params.h"

namespace rec {

struct ChainSpec {
    std::array<float, engine::kNumParams> params{};
    int order[engine::kNumBlocks] = {};
    std::string modelJson[2];
    double slim[2] = {0.0, 0.0};
    std::string pedalJson;  // pedale NAM parametrico (vuoto = nessuno)
    double pedalSlim = 0.0;
    dsp::IrSource ir[3]; // IR dopo ciascun modello e, al terzo posto, l'IR libera (vuota = nessuna)
};

/// jobJson: {"rate","out","format":"pcm24|pcm16|float32","channels":1|2,"length","tail","clip",
///           "tracks":[{"path","start","latency","gain","mute","reamp"}]}
/// Ritorna "" se ok, altrimenti il messaggio d'errore ("annullato" se cancel è diventato true).
std::string renderSession(const std::string& jobJson, const ChainSpec& chain, std::atomic<float>& progress,
                          std::atomic<bool>& cancel);

} // namespace rec

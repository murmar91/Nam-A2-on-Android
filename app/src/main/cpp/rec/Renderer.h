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
    /// La fila (EffectChain::Topology): blocchi dei due esemplari e segnaposti; topoCount 0 = fila predefinita.
    int topo[engine::kNumBlocksAll + 3] = {};
    int topoCount = 0;
    bool split = false;
    std::string modelJson[2];
    double slim[2] = {0.0, 0.0};
    std::string pedalJson[2];  // pedali NAM parametrici dei due esemplari (vuoto = nessuno)
    double pedalSlim[2] = {0.0, 0.0};
    dsp::IrSource ir[4]; // IR dopo ciascun modello, poi l'IR libera e il suo secondo esemplare (vuota = nessuna)
};

/// jobJson: {"rate","out","format":"pcm24|pcm16|float32","channels":1|2,"length","tail","clip",
///           "tracks":[{"path","start","latency","gain","mute","reamp"}]}
/// Ritorna "" se ok, altrimenti il messaggio d'errore ("annullato" se cancel è diventato true).
std::string renderSession(const std::string& jobJson, const ChainSpec& chain, std::atomic<float>& progress,
                          std::atomic<bool>& cancel);

} // namespace rec

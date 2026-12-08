// IrLoader.h — dal file .wav di una IR al filtro pronto per il motore (mono).
//
//  decodeWav()  : WAV in memoria (PCM 8/16/24/32, float 32/64, anche WAVE_FORMAT_EXTENSIBLE) → mono (media dei canali)
//  resample()   : sinc con finestra di Blackman, alla frequenza del motore (qualità fuori dal thread audio)
//  prepareTaps(): toglie il silenzio iniziale, toglie un'eventuale «seconda botta» isolata (lateBurstStart), limita la
//                 lunghezza (selettore Nat./8192…1024 o limite massimo, con dissolvenza in coda), porta a energia unitaria
//  makeIrFilter(): tutto insieme + convolutore
// Nessuna dipendenza da Android: provato anche sul PC (tests/host/ir_tests.cpp).
#pragma once

#include <algorithm>
#include <cmath>
#include <cstdint>
#include <cstring>
#include <memory>
#include <string>
#include <vector>

#include "Convolver.h"

namespace dsp {

/// IR così com'è nel file: mono (media dei canali), frequenza del file.
struct IrSource {
    std::vector<float> mono;
    double rate = 48000.0;
    int channels = 1;
};

/// Lunghezza massima usata dal motore (oltre si taglia con una dissolvenza). Un cabinet vero ha 20–300 ms.
constexpr double kIrMaxSeconds = 1.0;
/// Lunghezza massima della IR libera (pedale IR): code di riverbero e casse acustiche sono più lunghe di un cabinet.
/// Costo ~ proporzionale alla lunghezza (e raddoppia con il segnale stereo): 2 s restano leggeri.
constexpr double kIrFxMaxSeconds = 2.0;

/// Selettore di lunghezza delle IR (pagina Amp e pedale IR): 0 = naturale, poi le lunghezze più diffuse.
/// I campioni si contano a 48 kHz, cioè la durata è fissa (8192 = 170,7 ms) anche con il motore a 44,1 kHz.
constexpr int kIrLengthChoices = 5;
constexpr int kIrLengthSamples[kIrLengthChoices] = {0, 8192, 4096, 2048, 1024};
constexpr double kIrLengthRefRate = 48000.0;

/// Valore del parametro (0..4) → indice valido del selettore.
inline int irLengthIndex(float v) {
    if (!(v > 0.0f)) return 0;
    return std::min(kIrLengthChoices - 1, static_cast<int>(std::lround(v)));
}
/// Durata imposta dal selettore, in secondi (0 = naturale: nessun taglio).
inline double irLengthSeconds(int index) {
    return (index <= 0 || index >= kIrLengthChoices) ? 0.0 : kIrLengthSamples[index] / kIrLengthRefRate;
}

/// «Seconda botta»: alcuni file (visto con IR fatte con IR Maker) hanno, dopo che la risposta si è spenta, un pezzo di risposta
/// isolato centinaia di ms più avanti, che si sente come una ripetizione (Deluxe Reverb Oxford: a 582 ms, dopo 340 ms a −110 dB).
/// Restituisce il campione da cui tagliare, oppure n se non c'è. Livelli: RMS su 5 ms, misurato ogni millisecondo (finestre che
/// scorrono: il risultato non dipende da dove cade una ripetizione), in dB sotto il picco del file.
/// «Ritorno» = un punto che risale di oltre 10 dB sopra il massimo dei 25 ms precedenti (o di quanto c'è prima, all'inizio).
/// Si guarda SOLO il primo ritorno della IR, e si taglia (5 ms prima) solo se:
///  0. è ad almeno 30 ms dall'inizio (prima è il corpo della IR: pre-ringing, riflessioni, eco ravvicinate);
///  a. nei 5 ms seguenti (attacco intero) risale di oltre 20 dB (il margine fra 10 e 20 dB assorbe le differenze fra una
///     ripetizione e l'altra di un'eco);
///  b. quei 25 ms erano tutti sotto −90 dB: la risposta si era già spenta del tutto (le IR registrate hanno un rumore di
///     fondo più alto: le loro code non arrivano qui; Brownface −97/−101 dB, Oxford −136 dB);
///  c. da lì alla fine c'è meno di 1/3000 (−35 dB) dell'energia che c'è prima (Oxford −40 dB, Brownface −47/−58 dB).
/// Altrimenti la IR non si tocca, nemmeno più avanti: se il primo ritorno ha energia vera (pre-delay di un riverbero, prima
/// ripetizione di un'eco voluta) anche quelli dopo fanno parte della IR. Una IR vera (cassa, stanza, corpo acustico, riverbero
/// anche con pre-delay, eco voluta) non torna su dopo essersi spenta, oppure lo fa con energia paragonabile: resta identica,
/// campione per campione.
inline size_t lateBurstStart(const float* x, size_t n, double rate) {
    const size_t hop = std::max<size_t>(1, static_cast<size_t>(std::lround(rate * 0.001)));
    const size_t win = 5 * hop;
    if (n < 40 * hop) return n;
    double peak = 0.0;
    for (size_t i = 0; i < n; ++i) peak = std::max(peak, static_cast<double>(std::fabs(x[i])));
    if (!(peak > 0.0)) return n;
    // energia di ogni tratto da 1 ms sommata direttamente (non come differenza di somme cumulative: a −150 dB sarebbe solo
    // arrotondamento), poi finestre da 5 ms = 5 tratti consecutivi
    const size_t slices = n / hop;
    std::vector<double> e1(slices, 0.0);
    for (size_t k = 0; k < slices; ++k)
        for (size_t i = k * hop; i < (k + 1) * hop; ++i) e1[k] += static_cast<double>(x[i]) * x[i];
    const size_t points = slices - 4;
    std::vector<double> db(points);
    const double norm = 1.0 / (peak * peak * static_cast<double>(win));
    for (size_t k = 0; k < points; ++k) db[k] = 10.0 * std::log10((e1[k] + e1[k + 1] + e1[k + 2] + e1[k + 3] + e1[k + 4]) * norm + 1e-30);
    for (size_t k = 5; k < points; ++k) {
        double before = -1e300; // finestre tutte dentro i 25 ms che precedono la finestra k (senza sovrapporsi)
        for (size_t j = k >= 25 ? k - 25 : 0; j + 5 <= k; ++j) before = std::max(before, db[j]);
        if (db[k] - before <= 10.0) continue; // non è un ritorno: la risposta continua o si spegne
        if (k < 30) return n;                 // primo ritorno dentro i primi 30 ms: fa parte della IR
        // primo ritorno: il suo livello pieno è il massimo dei 5 ms seguenti (quando la finestra copre tutto l'attacco)
        double top = db[k];
        for (size_t j = k + 1; j < std::min(points, k + 6); ++j) top = std::max(top, db[j]);
        if (top - before <= 20.0 || before > -90.0) return n; // primo ritorno, ma non da silenzio: eco o riflessione voluta
        const size_t cut = (k - 5) * hop;     // ancora dentro il silenzio che precede la botta
        double eBefore = 0.0, eAfter = 0.0;
        for (size_t i = 0; i < cut; ++i) eBefore += static_cast<double>(x[i]) * x[i];
        for (size_t i = cut; i < n; ++i) eAfter += static_cast<double>(x[i]) * x[i];
        return eAfter <= 3.1623e-4 * eBefore ? cut : n; // −35 dB; primo ritorno con energia vera: la IR è fatta così
    }
    return n;
}

namespace irdetail {
inline uint32_t u32(const uint8_t* p) { return p[0] | (p[1] << 8) | (p[2] << 16) | (static_cast<uint32_t>(p[3]) << 24); }
inline uint16_t u16(const uint8_t* p) { return static_cast<uint16_t>(p[0] | (p[1] << 8)); }
} // namespace irdetail

inline bool decodeWav(const uint8_t* d, size_t size, IrSource& out, std::string& err) {
    using namespace irdetail;
    // «._nome.wav» di macOS (AppleDouble, 00 05 16 07): metadati del file vero, copiati su chiavette e zip. Non contiene audio.
    if (size >= 4 && d[0] == 0x00 && d[1] == 0x05 && d[2] == 0x16 && d[3] == 0x07) {
        err = "File di sistema macOS (._), non è la IR: carica il file con lo stesso nome senza «._»";
        return false;
    }
    if (size < 44 || std::memcmp(d, "RIFF", 4) != 0 || std::memcmp(d + 8, "WAVE", 4) != 0) {
        err = "Non è un file WAV";
        return false;
    }
    int fmtTag = 0, channels = 0, bits = 0;
    uint32_t rate = 0;
    const uint8_t* data = nullptr;
    size_t dataBytes = 0;
    size_t pos = 12;
    while (pos + 8 <= size) {
        const uint32_t len = u32(d + pos + 4);
        const uint8_t* body = d + pos + 8;
        const size_t avail = size - (pos + 8);
        if (std::memcmp(d + pos, "fmt ", 4) == 0 && len >= 16 && avail >= 16) {
            fmtTag = u16(body);
            channels = u16(body + 2);
            rate = u32(body + 4);
            bits = u16(body + 14);
            if (fmtTag == 0xFFFE && len >= 26 && avail >= 26) fmtTag = u16(body + 24); // sottoformato dell'extensible
        } else if (std::memcmp(d + pos, "data", 4) == 0) {
            data = body;
            dataBytes = std::min<size_t>(len, avail); // file interrotto o con dimensione provvisoria: si legge ciò che c'è
            break;
        }
        pos += 8 + static_cast<size_t>(len) + (len & 1u);
    }
    if (!data || channels < 1) { err = "WAV senza dati audio"; return false; }
    if (rate < 8000 || rate > 384000) { err = "Frequenza del file non valida"; return false; }
    const bool isFloat = fmtTag == 3;
    if (!(fmtTag == 1 || fmtTag == 3) || !(isFloat ? (bits == 32 || bits == 64) : (bits == 8 || bits == 16 || bits == 24 || bits == 32))) {
        err = "Formato WAV non supportato (servono PCM 8/16/24/32 bit o float)";
        return false;
    }
    const size_t bytes = bits / 8;
    const size_t frames = dataBytes / (bytes * channels);
    if (frames < 1) { err = "WAV vuoto"; return false; }
    if (frames > (1u << 24)) { err = "File troppo lungo per essere una IR"; return false; }

    out.mono.assign(frames, 0.0f);
    out.rate = rate;
    out.channels = channels;
    for (size_t i = 0; i < frames; ++i) {
        double sum = 0.0;
        for (int c = 0; c < channels; ++c) {
            const uint8_t* s = data + (i * channels + c) * bytes;
            double v;
            if (isFloat) {
                if (bits == 32) { float f; std::memcpy(&f, s, 4); v = f; }
                else { double f; std::memcpy(&f, s, 8); v = f; }
            } else if (bits == 8) {
                v = (static_cast<int>(s[0]) - 128) / 128.0;
            } else if (bits == 16) {
                v = static_cast<int16_t>(u16(s)) / 32768.0;
            } else if (bits == 24) {
                int32_t x = s[0] | (s[1] << 8) | (s[2] << 16);
                if (x & 0x800000) x |= ~0xFFFFFF;
                v = x / 8388608.0;
            } else {
                v = static_cast<int32_t>(u32(s)) / 2147483648.0;
            }
            if (!std::isfinite(v)) v = 0.0;
            sum += v;
        }
        out.mono[i] = static_cast<float>(sum / channels);
    }
    return true;
}

/// Ricampionamento sinc (Blackman, 16 lobi per lato). Per from > to filtra sotto il nuovo Nyquist.
inline std::vector<float> resample(const std::vector<float>& x, double from, double to) {
    if (x.empty() || std::fabs(from - to) < 1e-6) return x;
    const double ratio = to / from;
    const size_t outN = std::max<size_t>(1, static_cast<size_t>(std::llround(static_cast<double>(x.size()) * ratio)));
    const double cut = std::min(1.0, ratio);
    const double halfW = 16.0 / cut; // semi-larghezza in campioni d'ingresso
    const double pi = 3.14159265358979323846;
    std::vector<float> y(outN, 0.0f);
    for (size_t i = 0; i < outN; ++i) {
        const double t = static_cast<double>(i) / ratio;
        const long lo = std::max<long>(0, static_cast<long>(std::ceil(t - halfW)));
        const long hi = std::min<long>(static_cast<long>(x.size()) - 1, static_cast<long>(std::floor(t + halfW)));
        double acc = 0.0;
        for (long j = lo; j <= hi; ++j) {
            const double dx = static_cast<double>(j) - t;
            const double u = dx / halfW; // -1..1
            const double w = 0.42 + 0.5 * std::cos(pi * u) + 0.08 * std::cos(2.0 * pi * u);
            const double a = pi * cut * dx;
            const double s = std::fabs(a) < 1e-9 ? 1.0 : std::sin(a) / a;
            acc += x[static_cast<size_t>(j)] * cut * s * w;
        }
        y[i] = static_cast<float>(acc);
    }
    return y;
}

struct PreparedIr {
    std::vector<float> taps;
    bool truncated = false; // tagliata (selettore o limite massimo): dissolvenza sulla coda
    double seconds = 0.0;
    double echoCut = 0.0;   // > 0: tolta una «seconda botta» isolata; secondi dall'inizio della IR (vedi lateBurstStart)
};

/// Silenzio iniziale tolto, «seconda botta» tolta, lunghezza limitata (con dissolvenza), energia unitaria (livello simile all'IR spenta).
/// lengthSeconds > 0: durata scelta col selettore (irLengthSeconds); 0 = naturale (solo il limite maxSeconds).
inline bool prepareTaps(const IrSource& src, double engineRate, PreparedIr& out, std::string& err, double maxSeconds = kIrMaxSeconds,
                        double lengthSeconds = 0.0) {
    if (src.mono.empty()) { err = "IR vuota"; return false; }
    float peak = 0.0f;
    for (float v : src.mono) peak = std::max(peak, std::fabs(v));
    if (!(peak > 1e-9f)) { err = "IR vuota (solo silenzio)"; return false; }
    if (lengthSeconds > 0.0) maxSeconds = std::min(maxSeconds, lengthSeconds);

    size_t start = 0;
    while (start + 1 < src.mono.size() && std::fabs(src.mono[start]) < peak * 1e-3f) ++start; // oltre -60 dB sotto il picco
    const size_t keepIn = static_cast<size_t>(std::ceil(maxSeconds * src.rate)) + 64; // un po' più del necessario: il filtro sinc ha bisogno di contorno
    const size_t limitEnd = std::min(src.mono.size(), start + keepIn);
    // seconda botta nel tratto che si userebbe: se c'è si taglia lì (la parte prima resta identica), altrimenti nulla cambia
    const size_t burst = lateBurstStart(src.mono.data() + start, limitEnd - start, src.rate);
    const size_t end = start + burst;
    out.echoCut = end < limitEnd ? static_cast<double>(burst) / src.rate : 0.0;
    IrSource cut;
    cut.rate = src.rate;
    cut.channels = src.channels;
    cut.mono.assign(src.mono.begin() + static_cast<long>(start), src.mono.begin() + static_cast<long>(end));

    std::vector<float> h = resample(cut.mono, src.rate, engineRate);
    const size_t maxN = static_cast<size_t>(std::floor(maxSeconds * engineRate));
    out.truncated = (out.echoCut == 0.0 && (end - start) < (src.mono.size() - start)) || h.size() > maxN;
    if (h.size() > maxN) h.resize(maxN);
    if (out.truncated) { // dissolvenza (coseno) sull'ultimo decimo, almeno 64 campioni
        const size_t fade = std::min(h.size(), std::max<size_t>(64, h.size() / 10));
        for (size_t i = 0; i < fade; ++i) {
            const double g = 0.5 * (1.0 + std::cos(3.14159265358979323846 * static_cast<double>(i + 1) / static_cast<double>(fade)));
            h[h.size() - fade + i] *= static_cast<float>(g);
        }
    }
    double e = 0.0;
    for (float v : h) e += static_cast<double>(v) * v;
    if (!(e > 1e-24)) { err = "IR vuota (solo silenzio)"; return false; }
    const float g = static_cast<float>(1.0 / std::sqrt(e));
    for (float& v : h) v *= g;
    out.seconds = static_cast<double>(h.size()) / engineRate;
    out.taps = std::move(h);
    return true;
}

/// Filtro pronto per il thread audio (costruito nel thread di controllo).
struct IrFilter {
    PartitionedConvolver conv;
    PartitionedConvolver convR; // solo con stereo = true: secondo canale della stessa IR
    double maxSeconds = kIrMaxSeconds;
    int taps = 0;
    double seconds = 0.0;
    bool truncated = false;     // tagliata dal limite massimo (non dal selettore)
    double fileRate = 0.0;
    int channels = 1;
    int lengthIndex = 0;        // posizione del selettore con cui è stata costruita (0 = naturale)
    double echoCut = 0.0;       // > 0: «seconda botta» tolta, secondi dall'inizio
};

/// lengthIndex: posizione del selettore di lunghezza (0 = naturale, poi 8192/4096/2048/1024 campioni a 48 kHz).
inline std::unique_ptr<IrFilter> makeIrFilter(const IrSource& src, double engineRate, std::string& err,
                                              double maxSeconds = kIrMaxSeconds, bool stereo = false, int lengthIndex = 0) {
    PreparedIr p;
    if (lengthIndex < 0 || lengthIndex >= kIrLengthChoices) lengthIndex = 0;
    if (!prepareTaps(src, engineRate, p, err, maxSeconds, irLengthSeconds(lengthIndex))) return nullptr;
    auto f = std::make_unique<IrFilter>();
    f->maxSeconds = maxSeconds;
    f->conv.setIr(p.taps.data(), static_cast<int>(p.taps.size()));
    if (stereo) f->convR.setIr(p.taps.data(), static_cast<int>(p.taps.size()));
    f->taps = static_cast<int>(p.taps.size());
    f->seconds = p.seconds;
    f->truncated = p.truncated && lengthIndex == 0;
    f->fileRate = src.rate;
    f->channels = src.channels;
    f->lengthIndex = lengthIndex;
    f->echoCut = p.echoCut;
    return f;
}

} // namespace dsp

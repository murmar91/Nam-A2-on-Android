// TrackAnalyzer.h — analisi del brano del Player: tempo (BPM), battiti e battute, tonalità, accordatura.
//
// Riceve lo stesso PCM della decodifica (16 bit stereo, a blocchi, alla frequenza del file), lo porta a mono a ~11 kHz
// e ne ricava, mentre la decodifica procede:
//  * l'inviluppo degli attacchi (flusso spettrale positivo su ampiezze logaritmiche, finestra 46 ms, passo 11,6 ms),
//    anche solo sotto i 150 Hz (cassa e basso);
//  * i picchi dello spettro (finestra 0,37 s, passo 93 ms): scarto di ogni picco dal semitono più vicino del La 440
//    (istogramma dell'accordatura), cromagramma fine (10 cent) del brano e cromagramma di ogni finestra.
// A fine brano (finish, da un thread di lavoro):
//  * tempo dall'autocorrelazione dell'inviluppo, con una preferenza morbida per ~120 BPM (come librosa);
//  * battiti con la programmazione dinamica di Ellis (2007), poi tempo medio dagli intervalli fra i battiti;
//  * battere (primo tempo della battuta) dalla cassa e dai cambi d'accordo, per 4/4 e 3/4;
//  * accordatura dalla moda dell'istogramma (le armoniche 5 e 7, a −14 e −31 cent, formano gruppi a parte);
//  * tonalità dalla correlazione del cromagramma, corretto con l'accordatura, con i profili di Krumhansl e Temperley.
//
// Nessun thread proprio, nessuna allocazione per campione: append dal thread di decodifica, finish da un altro thread
// ma mai insieme (il chiamante li mette in fila). Mai dalla callback audio.
#pragma once

#include <array>
#include <cstdint>
#include <vector>

#include "../dsp/RealFft.h"

namespace player {

struct TrackAnalysis {
    bool ok = false;               // false: brano troppo corto o muto
    double seconds = 0.0;          // durata analizzata
    double bpm = 0.0;              // tempo medio; 0 = non trovato
    double bpmConfidence = 0.0;    // 0..1 (regolarità degli attacchi al periodo trovato)
    std::vector<double> beats;     // istanti dei battiti nel brano, s
    int downbeat4 = 0;             // 4/4: indice in beats (0..3) del primo battere
    int downbeat3 = 0;             // 3/4: indice in beats (0..2) del primo battere
    int keyTonic = -1;             // 0 = Do … 11 = Si; -1 = non trovata
    bool keyMinor = false;
    double keyConfidence = 0.0;    // 0..1
    int altTonic = -1;             // seconda ipotesi (spesso la relativa)
    bool altMinor = false;
    double tuningCents = 0.0;      // scarto del brano dal La 440, −50..+50 (+13 = 13 cent crescente)
    double tuningConfidence = 0.0; // 0..1
    double metricMid = 0.0;        // diagnosi: colpi a metà fra due battiti / colpi sui battiti (prima della correzione)
    double metricAlt = 1.0;        // diagnosi: battiti alterni deboli / forti (prima della correzione)
};

/// Risultato impacchettato per Kotlin (NativeEngine.nativeAnalyzerFinish, AnalysisField): intestazione, poi i battiti.
enum AnalysisIndex : int {
    kAnOk = 0,          // 1 = analisi riuscita
    kAnSeconds,         // durata analizzata, s
    kAnBpm,             // 0 = tempo non trovato
    kAnBpmConfidence,
    kAnDownbeat4,       // indice del primo battere in 4/4 (0..3)
    kAnDownbeat3,       // in 3/4 (0..2)
    kAnKeyTonic,        // 0 = Do … 11 = Si; -1 = non trovata
    kAnKeyMinor,        // 1 = minore
    kAnKeyConfidence,
    kAnAltTonic,
    kAnAltMinor,
    kAnTuningCents,
    kAnTuningConfidence,
    kAnBeatCount,       // numero dei battiti che seguono l'intestazione
    kAnHeader
};

std::vector<double> packAnalysis(const TrackAnalysis& r);

class TrackAnalyzer {
public:
    static constexpr double kTargetRate = 11025.0;
    static constexpr int kOnsetN = 512, kOnsetHop = 128, kOnsetLag = 2;
    static constexpr int kChromaN = 4096, kChromaHop = 1024;
    static constexpr double kMinBpm = 40.0, kMaxBpm = 240.0;

    /// Nuovo brano (azzera tutto). sampleRate = frequenza del file.
    void begin(double sampleRate);
    /// PCM stereo interleaved alla frequenza del file.
    void append(const int16_t* stereo, int64_t frames);
    /// Calcola i risultati e libera la memoria di lavoro. Dopo finish serve un nuovo begin.
    TrackAnalysis finish();
    /// Libera la memoria di lavoro senza calcolare niente (analisi annullata).
    void clear();

    double analysisRate() const noexcept { return mAr; }
    double onsetFps() const noexcept { return mAr / kOnsetHop; }

    // ---- parti pure, pubbliche per i test ----
    /// Tempo dall'inviluppo degli attacchi (fps = frame al secondo). conf: 0..1.
    static double estimateTempo(const std::vector<float>& onset, double fps, double& conf);
    /// Battiti (indici di frame, con la parte frazionaria) per il periodo dato, in frame.
    static std::vector<double> trackBeats(const std::vector<float>& onset, double fps, double periodFrames);
    /// Livello metrico: 2 = fra due battiti c'è un colpo forte quanto i battiti (il tempo vero è il doppio);
    /// 0,5 = un battito sì e uno no è debole (contati anche gli ottavi: il tempo vero è la metà); altrimenti 1.
    static double metricalFactor(const std::vector<float>& onset, double fps, const std::vector<double>& beatFrames,
                                 double bpm, double* midRatio = nullptr, double* altRatio = nullptr);
    /// Tonalità dal cromagramma (12 classi, Do = 0). Restituisce tonica 0..11 o -1; minor/conf/seconda ipotesi.
    static int estimateKey(const std::array<double, 12>& chroma, bool& minor, double& conf, int& alt, bool& altMinor);
    /// Accordatura dall'istogramma circolare degli scarti (100 classi da un cent, la prima a −50 cent).
    static double estimateTuning(const std::array<double, 100>& hist, double& conf);

private:
    void push(float x);
    void onsetFrame();
    void chromaFrame();

    double mSr = 44100.0, mAr = kTargetRate;
    int mDec = 1;                                  // fattore di decimazione
    std::vector<float> mDecWeights, mDecHist;      // filtro triangolare anti-alias (2·mDec − 1 prese)
    int mDecPos = 0, mDecPhase = 0;
    int64_t mDecIn = 0;

    static constexpr int kRing = 8192;             // potenza di 2, >= kChromaN
    std::vector<float> mRing;
    int64_t mWritten = 0;
    int64_t mNextOnsetEnd = kOnsetN, mNextChromaEnd = kChromaN;

    dsp::RealFft mFftO, mFftC;
    std::vector<float> mWinO, mWinC, mFrame, mRe, mIm, mMag;
    std::vector<float> mPrevLog;                   // kOnsetLag spettri logaritmici precedenti
    int mOnsetCount = 0;
    float mScaleO = 1.0f, mScaleC = 1.0f;

    std::vector<float> mOnset, mOnsetLow;          // un valore per frame (passo kOnsetHop)
    std::vector<std::array<float, 12>> mChroma;    // un cromagramma per finestra lunga (passo kChromaHop)
    std::array<double, 120> mFine{};               // cromagramma fine del brano (10 cent per classe, Do = 0)
    std::array<double, 12> mBass{};                // classi dei picchi sotto i 250 Hz
    std::array<double, 100> mTune{};               // scarti dal semitono più vicino, un cent per classe
    double mSumSq = 0.0;                           // energia (per riconoscere il silenzio)
    int64_t mSamples = 0;
};

/// Profili delle tonalità (maggiore e minore, tonica = indice 0).
extern const std::array<double, 12> kKeyMajorKK, kKeyMinorKK, kKeyMajorTemperley, kKeyMinorTemperley;

} // namespace player

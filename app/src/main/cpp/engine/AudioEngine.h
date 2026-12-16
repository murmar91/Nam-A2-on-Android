// AudioEngine.h — motore full-duplex a bassa latenza basato su Oboe (AAudio, MMAP quando disponibile).
//
// Modello di threading:
//  * thread audio (SCHED_FIFO, creato da AAudio): onAudioReady() — niente lock, niente malloc, niente log;
//  * thread di controllo (UI/IO via JNI): start/stop/load, serializzati da mControlMutex;
//  * parametri e statistiche: atomics lock-free.
//
// Lo stream di OUTPUT guida la callback; l'INPUT viene letto in modo non bloccante nella stessa callback
// (schema "full-duplex" raccomandato da Google per la minima latenza round-trip). Fra i due c'è InputBridge, che tiene la
// scorta d'ingresso al minimo che serve e compensa blocchi diversi, jitter e deriva dei clock.
//
// Secondo percorso: scheda USB col driver dell'app (usbaudio/, per le schede che Android non vede, come la Tascam
// US-20x20). Niente Oboe: il driver chiama onUsbAudio() con ingresso e uscita della stessa scheda, sullo stesso clock,
// dal suo thread in tempo reale. Niente ponte né conversioni: la chitarra va diretta nella stessa elaborazione.
#pragma once

#include <atomic>
#include <cstring> // prima di Oboe.h: FullDuplexStream.h usa memset senza includerlo
#include <memory>
#include <mutex>
#include <string>
#include <vector>

#include <oboe/Oboe.h>

#include "LoopStation.h"
#include "Metronome.h"
#include "EffectChain.h"
#include "Params.h"
#include "../player/BackingPlayer.h"
#include "../rec/LatencyProbe.h"
#include "BlackBox.h"
#include "../rec/Recorder.h"
#include "../rec/SessionPlayer.h"
#include "../tuner/Tuner.h"
#include "InputBridge.h"
#include "PerfHint.h"
#include "RateConverter.h"
#include "SignalCheck.h"
#include "../usbaudio/UsbAudioDevice.h"
#include "../usbaudio/UsbLog.h"

namespace engine {

struct EngineConfig {
    int32_t inputDeviceId = 0;      // 0 = predefinito di sistema
    int32_t outputDeviceId = 0;
    int32_t inputDeviceType = 0;    // AudioDeviceInfo.TYPE_* (0 = sconosciuto): politica MMAP di Android 16
    int32_t outputDeviceType = 0;
    int32_t sampleRate = 48000;     // frequenza nativa scelta lato Kotlin (48 kHz = rate dei modelli NAM)
    bool fixedRate = false;         // true: frequenza scelta dall'utente, il motore la usa anche se la scheda lavora a
                                    // un'altra (converte lui); false: il motore segue la frequenza vera della scheda
    int32_t inputChannelCount = 1;  // canali richiesti alla scheda (1..8)
    int32_t inputChannel = 0;       // canale su cui è collegata la chitarra (0 = IN1 ... 7 = IN8)
    int32_t bufferBursts = 0;       // buffer di uscita in "burst": > 0 fisso, 0 = automatico (sale da solo con gli xrun)
    int32_t autoStartBursts = 0;    // automatico: burst iniziali appresi (0 = predefinito, vedi latency::autoStartBursts)
    int32_t firstAttempt = -1;      // modo d'avvio da provare per primo (quello riuscito l'ultima volta), -1 = ordine solito
    int32_t initialMargin = -1;     // margine del ponte d'ingresso appreso (frame), -1 = predefinito
    // scheda USB col driver dell'app (usbOpen() prima): i campi dei dispositivi Android non contano
    bool usbDirect = false;
    int32_t usbUrbMicros = 1000;    // audio per URB
    int32_t usbUrbCount = 4;        // URB in volo per direzione: la coda (qui 4 ms) regge le pause del telefono
    bool usbKeepQueue = true;       // se nella sessione prima il driver l'ha allungata da solo si riparte da quella lunghezza; false:
                                    // l'utente ha appena scelto il buffer, vale la sua scelta
};

enum StatIndex : int {
    kStatState = 0,         // 0 = fermo, 1 = in esecuzione, 2 = dispositivo disconnesso
    kStatSampleRate,
    kStatFramesPerBurst,
    kStatBufferFrames,
    kStatLatencyMs,         // stima round-trip
    kStatCpuLoad,           // 0..1 (frazione del tempo disponibile per callback)
    kStatXRuns,
    kStatInputPeak,
    kStatOutputPeak,
    kStatGateOpen,
    kStatInputUnderruns,
    kStatExclusive,         // 1 se entrambi gli stream sono in modalità esclusiva (MMAP)
    kStatInputChannels,
    kStatCompGainReduction, // dB (>= 0)
    kStatPlayerPeak,        // picco della base del player
    kStatBridgeMargin,      // margine del ponte d'ingresso (frame) sopra la scorta minima misurata
    kStatAdpf,              // sessione ADPF: 0 non tentata, 1 attiva, < 0 errore (vedi PerfHint)
    kStatInputBurst,        // burst dello stream d'ingresso
    kStatBridgeState,       // 0 avvio/prova, 1 copia identica, 2 correzione di velocità (InputBridge::State)
    kStatBridgeDrift,       // deriva stimata fra ingresso e uscita (ppm)
    kStatBridgeDriftSource, // 0 nessuna stima, 1 conteggio dei frame, 2 timestamp
    kStatBridgeDelay,       // ritardo medio aggiunto dal ponte (frame)
    kStatBridgeSplices,     // tagli dell'eccesso (dopo un blocco del sistema)
    kStatInputZeroMs,       // ms consecutivi di zero digitale sul canale della chitarra
    kStatInputSignal,       // 1 se dall'avvio è arrivato almeno un campione diverso da zero
    kStatInputFlow,         // frame d'ingresso ricevuti / frame d'uscita, in % (100 = l'ingresso arriva tutto)
    kStatInputChannelUsed,  // canale usato davvero (0 = IN1), dopo eventuali ripieghi sul numero di canali
    kStatAttempt,           // modo d'avvio riuscito (indice + 1; 0 = nessuno)
    kStatMmapOut,           // 1 se l'uscita usa davvero MMAP
    kStatMmapIn,            // 1 se l'ingresso usa davvero MMAP
    kStatBufferAuto,        // 1 se il buffer d'uscita è automatico
    kStatBufferRaises,      // aumenti automatici del buffer in questa sessione
    kStatOutLatencyMs,      // latenza dello stream d'uscita (timestamp), -1 se non disponibile
    kStatInLatencyMs,       // latenza dello stream d'ingresso (timestamp), -1 se non disponibile
    kStatMmapPolicyOut,     // politica MMAP esclusiva di Android 16 per la scheda d'uscita (-1 sconosciuta, 1 mai, 2 auto, 3 sempre)
    kStatMmapPolicyIn,
    kStatStartSystemEvents, // eventi «di sistema» (scheda sparita, ErrorDisconnected) durante l'ultimo avvio
    kStatOutStreamRate,     // frequenza dello stream d'uscita (quella della scheda; il motore converte se è diversa)
    kStatInStreamRate,      // frequenza dello stream d'ingresso
    kStatOutHwRate,         // frequenza dell'hardware secondo Android (Android 14+, 0 se non la dice)
    kStatInHwRate,
    kStatUsbDirect,         // 1 se il motore usa la scheda USB col driver dell'app
    kStatUsbRealtime,       // 1 se il thread USB è in tempo reale (prestato da AAudio)
    kStatUsbPauses,         // pause del thread USB che hanno quasi vuotato la coda degli URB
    kStatUsbMaxPauseMs,     // pausa più lunga del thread USB (ms)
    kStatUsbStartErrno,     // errno con cui il controller USB ha rifiutato l'ultimo avvio col driver dell'app (28 = ENOSPC, 18 = EXDEV su tutti i pacchetti), 0 se nessuno
    kStatDelayHold,         // hold del delay: 0 spento, 1 attivo, 2 in rilascio, 3 rifiutato (niente da tenere)
    kStatPadLayers,         // Pad: strati che suonano (senza quelli che stanno sfumando)
    kStatPadFlags,          // Pad: 1 cattura in corso, 2 congelato che suona, 4 tenuta (Auto), 8 in ascolto (dsp::Pad::Flag)
    kStatDelayHold2,        // split (7z31): gli stessi tre per il secondo esemplare di Delay e Pad
    kStatPadLayers2,
    kStatPadFlags2,
    // scheda USB col driver dell'app: interruzioni del flusso e coda degli URB, che il driver allunga da solo (§7z45)
    kStatUsbInterruptions,  // volte in cui il flusso sul bus si è interrotto (thread USB fermo più a lungo della coda)
    kStatUsbLongestGapMs,   // interruzione più lunga (ms)
    kStatUsbRealigns,       // riallineamenti della scheda dopo un'interruzione (la latenza torna quella dell'avvio)
    kStatUsbRealignMs,      // durata dell'ultimo (ms senza audio)
    kStatUsbQueueMs,        // coda degli URB adesso (ms)
    kStatUsbQueueStartMs,   // coda all'avvio (ms)
    kStatUsbPathFrames,     // coda + scorta del duplex (frame): la parte della latenza che il driver può cambiare da solo
    kStatUsbUnplugged,      // stato 2 perché la scheda non c'è più (0: il flusso si è fermato con la scheda ancora collegata)
    kNumStats
};

class AudioEngine {
public:
    AudioEngine();
    ~AudioEngine();

    // ---- thread di controllo ----
    std::string start(const EngineConfig& cfg);           // "" se ok, altrimenti messaggio d'errore
    void stop();
    std::string loadModel(int slot, const std::string& json); // "" se ok
    bool clearModel(int slot);
    /// IR (cabinet) mono dopo il modello `slot`: file WAV in memoria. "" se ok. Si rifà da sola se cambia la frequenza del motore.
    std::string loadIr(int slot, const uint8_t* data, size_t size);
    bool clearIr(int slot);
    /// Rifà le IR caricate la cui lunghezza (selettore, parametri kAmp1IrLen/kAmp2IrLen/kIrFxLen) non è quella con cui sono
    /// costruite. Thread di controllo (coda dei comandi): ricampionamento e FFT qui, mai nel thread audio. true se ne ha rifatta qualcuna.
    bool applyIrLengths();
    std::string irInfoJson(int slot);
    void setModelSize(int slot, double size);             // A2: 0 = Lite, 1 = Full (anche per i parametrici che hanno la Lite: ricostruisce la rete)
    /// Pedale NAM parametrico (blocco kBlkPnam, inst 0, o il suo secondo esemplare, inst 1): carica un .pnam / .nam parametrico
    /// dal contenuto del file. "" se ok.
    std::string loadPedal(const std::string& json) { return loadPedal(0, json); }
    std::string loadPedal(int inst, const std::string& json);
    bool clearPedal() { return clearPedal(0); }
    bool clearPedal(int inst);
    std::string pedalInfoJson() { return pedalInfoJson(0); }
    std::string pedalInfoJson(int inst);
    void setPedalSize(double size) { setPedalSize(0, size); } // 0 = Lite, 1 = Full
    void setPedalSize(int inst, double size);
    std::string modelInfoJson(int slot);
    /// Buffer d'uscita: > 0 burst fissi, 0 automatico. A motore acceso lo applica il thread audio (nessuna attesa).
    void setBufferBursts(int bursts);
    /// «Latenza minima»: margine d'ingresso da zero e buffer automatico da 1 burst; entrambi salgono da soli se servono.
    /// Vale subito anche a motore acceso (qualche decina di ms di silenzio per rifare la prova della scorta).
    void setMinLatency(bool on) noexcept;
    /// «Ingresso: nessuno»: lo stream d'ingresso resta aperto (clock e ponte come sempre) ma il segnale è scartato: niente feedback.
    void setInputOff(bool off) noexcept { mInputOff.store(off, std::memory_order_relaxed); }
    /// Picchi di ogni canale d'ingresso dall'ultima lettura (la lettura azzera); n <= InputBridge::kMaxChannels.
    void takeChannelPeaks(float* out, int n) noexcept;
    // ---- scheda USB col driver dell'app ----
    /// Prende la scheda: trasporto sul file descriptor di UsbDeviceConnection e descrittori grezzi. "" se ok. Finché resta
    /// aperta Android non la vede (né l'app per altri usi né le altre app). host: thread in tempo reale per il ciclo USB
    /// (AAudioHost), facoltativo. Se ce n'era già una aperta, prima la restituisce.
    std::string usbOpen(std::unique_ptr<usbaudio::UsbTransport> transport, const uint8_t* descriptors, size_t size,
                        std::unique_ptr<usbaudio::LoopHost> host);
    /// Ferma il motore se usa la scheda e la restituisce ad Android.
    void usbClose();
    /// {"open":true,"rates":[...],"inChannels":20,"outChannels":20,"describe":"..."}, oppure {"open":false}.
    std::string usbInfoJson();
    /// Stato del driver a parole (pagina Audio e rapporto); "" se la scheda non è aperta.
    std::string usbStatusText();
    /// Dopo l'arresto, prima di usbClose(): una riga con la sessione appena finita del driver USB per il registro salvato
    /// dell'app (durata, coda, latenza, interruzioni, riallineamenti, buchi, pause, CPU, perché si è fermata). Una volta per
    /// sessione: "" se già data, o se il driver non ha suonato.
    std::string takeUsbSession();
    /// Scatola nera (BlackBox.h): cartella dei file delle sessioni, e una riga dell'app (preset, temperatura, schermo...) in quella in corso.
    void setBoxDir(const std::string& dir) { mBox.setDir(dir); }
    void boxNote(const std::string& text) { mBox.note('e', text); }

    /// Scheda USB scelta in ingresso/uscita: l'avvio non ripiega in silenzio su un altro dispositivo e non insiste
    /// quando il sistema audio non risponde (vedi LatencyPolicy.h). Vale dal prossimo start().
    void setStrictDevices(bool input, bool output) noexcept;
    /// Inizio dell'errore di start() quando il sistema audio di Android non risponde con la scheda USB scelta.
    static constexpr const char* kSystemTag = "[SISTEMA-AUDIO]";
    /// Stato della sessione ADPF a parole (per il registro e il rapporto di diagnosi).
    std::string hintText() const;
    /// Controllo del segnale della sessione (salti nei quattro punti, valori non validi, CPU). A fine sessione va nel
    /// registro; da leggere a motore fermo o nei test (i contatori sono del thread audio).
    struct SignalReport {
        double rawPerMin = 0, diPerMin = 0, enginePerMin = 0, outPerMin = 0; // salti al minuto
        int64_t rawJumps = 0, diJumps = 0, engineJumps = 0, outJumps = 0;
        double firstSec[4] = {-1, -1, -1, -1}, lastSec[4] = {-1, -1, -1, -1}; // primo e ultimo salto (s dall'avvio) nei 4 punti
        int64_t nonFinite = 0, over = 0;  // valori non validi (tolti), campioni oltre 0 dBFS verso la scheda
        float outPeak = 0.0f;
        double cpuAvg = 0, cpuMax = 0;    // carico della callback (1 = tutto il tempo disponibile)
        int64_t cpuOver = 0, callbacks = 0;
        int32_t framesMin = 0, framesMax = 0, inXruns = -1;
    };
    SignalReport signalReport() const noexcept;
    /// Lo stesso a parole ("" se il motore non ha mai suonato). A motore acceso è una lettura indicativa (senza lock).
    std::string signalText() const;

    // ---- qualsiasi thread (lock-free) ----
    void setParam(int id, float value) noexcept {
        if (mBox.active()) boxBlock(id, value);
        mParams.set(id, value);
    }
    /// Ordine dei blocchi della pedalboard (permutazione di engine::Block). false se non valido.
    bool setChainOrder(const int* blocks, int n) noexcept { return mChain.setOrder(blocks, n); }
    /// Fila con lo split (7z31): blocchi di entrambi gli esemplari e i segnaposti kMarkSplit, kMarkRight, kMarkMix. false se
    /// non valida (EffectChain::validTopology).
    bool setChainTopology(const int* items, int n, bool split) noexcept { return mChain.setTopology(items, n, split); }
    /// Pad (7z21): comandi della logica dei tocchi (dsp::Pad::Command) e «Pad sulla Board» (ascolta anche da spento).
    /// inst: esemplare del Pad (0 il primo, 1 il secondo).
    bool padCommand(int cmd) noexcept { return mChain.padCommand(cmd); }
    bool padCommand(int inst, int cmd) noexcept { return mChain.padCommand(inst, cmd); }
    void setPadOnBoard(bool onBoard) noexcept { mChain.setPadOnBoard(onBoard); }
    void setPadOnBoard(int inst, bool onBoard) noexcept { mChain.setPadOnBoard(inst, onBoard); }
    void getStats(float* out, int n) noexcept;

    // ---- player per il play-along ----
    /// Nuovo brano alla frequenza del file: sostituisce il precedente (in pausa, posizione 0).
    void playerBegin(double sourceRate);
    void playerClear();
    player::BackingPlayer& player() noexcept { return mPlayer; }

    // ---- accordatore ----
    tuner::Tuner& tuner() noexcept { return mTuner; }
    /// Silenzia l'uscita (chitarra e base) con una dissolvenza di ~10 ms, es. durante l'accordatura.
    void setOutputMuted(bool muted) noexcept { mOutputMuted.store(muted, std::memory_order_relaxed); }
    /// Hold del delay (7z20): loop infinito delle ripetizioni; elastic = il tempo resta vivo durante l'hold. Lock-free.
    void setDelayHold(bool on, bool elastic) noexcept { mChain.setDelayHold(on, elastic); }
    void setDelayHold(int inst, bool on, bool elastic) noexcept { mChain.setDelayHold(inst, on, elastic); }

    // ---- registrazione (pagina Rec) ----
    /// Percorsi vuoti = traccia non registrata. waitSession: parte quando la sessione avanza (sovraincisione).
    std::string recStart(const std::string& diPath, const std::string& wetPath, const std::string& basePath, bool waitSession);
    /// Un giro del loop (§7z38): source 1 = loop della sessione (passFrames = B - A), 2 = loop del Player (la sessione
    /// prende il suo posto alla fine del giro). tailFrames = ritardo della chitarra da registrare dopo B.
    std::string recStartLoop(const std::string& diPath, const std::string& wetPath, const std::string& basePath, int source,
                             int64_t passFrames, int64_t tailFrames, bool continuous);
    // ---- loop station (§7z43) ----
    engine::LoopStation& loopStation() noexcept { return mStation; }
    /// Clic della loop station: volume, suono e accento del metronomo dell'app.
    void setLoopClick(float volume, int sound, bool accent) noexcept { mLoopMetro.set(true, 120.0, 4, accent, volume, sound, true); }
    bool running() const noexcept { return mRunning.load(); }

    /// Metronomo (§7z39): acceso, tempo libero, battiti per battuta, accento, volume 0..1, suono, sui battiti del lettore.
    void setMetronome(bool on, double bpm, int meter, bool accent, float volume, int sound, bool follow) noexcept {
        mMetro.set(on, bpm, meter, accent, volume, sound, follow);
    }
    /// Il metronomo libero alla partenza dell'ultima registrazione libera (§7z39): [0] valido, [1] frame dal primo campione
    /// al prossimo battito, [2] numero di quel battito (accento se multiplo di [4]), [3] periodo in frame, [4] battiti per battuta.
    void recMetronome(double* out) const noexcept {
        const bool ok = mRecMetroValid.load(std::memory_order_acquire);
        out[0] = ok ? 1.0 : 0.0;
        out[1] = mRecMetroNext.load(std::memory_order_relaxed);
        out[2] = static_cast<double>(mRecMetroBeat.load(std::memory_order_relaxed));
        out[3] = mRecMetroPeriod.load(std::memory_order_relaxed);
        out[4] = mRecMetroMeter.load(std::memory_order_relaxed);
    }
    /// Battiti (secondi) del brano nel Player e della sessione: il metronomo li segue quando suonano.
    void setPlayerBeats(const std::vector<double>& s, int downbeat, int meter) { mPlayer.beats().set(s, downbeat, meter, mRunning.load()); }
    void setSessionBeats(const std::vector<double>& s, int downbeat, int meter) { mSession.beats().set(s, downbeat, meter, mRunning.load()); }
    /// Giri dell'overdub continuo (vedi rec::Recorder::passes).
    int recPasses(int64_t* bounds, int64_t* clocks, float* peaks, int max) const noexcept { return mRecorder.passes(bounds, clocks, peaks, max); }
    rec::Recorder::Result recStop();
    rec::Recorder& recorder() noexcept { return mRecorder; }
    /// {"rate":48000,"tracks":[{"path","start","latency","gain","mute","reamp"}]}; "" se ok.
    std::string sessionSetLayout(const std::string& json);
    void sessionClear();
    rec::SessionPlayer& session() noexcept { return mSession; }
    rec::LatencyProbe& latencyProbe() noexcept { return mProbe; }
    /// Esportazione (thread chiamante, bloccante): vedi rec::renderSession. Usa una copia della catena attuale.
    std::string render(const std::string& jobJson);
    float renderProgress() const noexcept { return mRenderProgress.load(std::memory_order_relaxed); }
    void renderCancel() noexcept { mRenderCancel.store(true, std::memory_order_relaxed); }
    /// Frequenza del motore (quella dell'ultimo avvio).
    int sampleRate() const noexcept { return static_cast<int>(mPreparedRate); }

    /// Un modo di apertura degli stream (vedi kAttempts in AudioEngine.cpp).
    struct Attempt;

private:
    struct Callbacks;
    struct UsbCallback;
    std::string startAttempt(const EngineConfig& cfg, const Attempt& at);
    std::string startUsb(const EngineConfig& cfg);
    void stopLocked();
    void preparePipeline(double sr);  // catena, player, accordatore, sessione, IR, controlli: comune ai due percorsi
    void boxBegin(uint64_t logMark);  // motore avviato: comincia il file della sessione, con le righe di registro da logMark in poi
    void boxSample(std::string& out, double nowMs, bool last); // thread della scatola, ogni secondo
    void boxBlock(int id, float value) noexcept; // blocco acceso o spento
    void forwardUsbLog();             // registro del driver USB nel registro del motore (thread di controllo)
    void onUsbAudio(const float* in, int inCh, float* out, int outCh, int frames) noexcept; // thread USB
    /// Thread USB: il driver può togliere l'audio per qualche decina di ms (riallineare la scheda)? Non mentre si registra.
    bool usbMayInterrupt() const noexcept { return !mRecorder.armed() && !mStation.capturing() && !mProbe.active(); }
    void processMono(int32_t n) noexcept; // thread audio: la chitarra in mMono attraverso la catena, in mLeft/mRight
    void maintenance(oboe::AudioStream* out, oboe::AudioStream* in) noexcept; // thread audio, ogni 16 callback
    bool setOutputBursts(oboe::AudioStream* out, int32_t bursts) noexcept;     // thread audio
    oboe::DataCallbackResult onAudioReady(oboe::AudioStream* stream, void* audioData, int32_t numFrames) noexcept;
    void processBlock(int32_t n) noexcept; // thread audio: n frame dal ponte attraverso la catena, in mLeft/mRight
    static void interleave(float* dst, const float* l, const float* r, int32_t n, int32_t outCh) noexcept;
    void checkEngineOut(int32_t n) noexcept;                 // controllo (e pulizia) dell'uscita del motore, L e R
    static int64_t sanitize(float* x, int32_t n) noexcept;   // NaN e infiniti a zero; ritorna quanti erano
    void onErrorAfterClose(oboe::AudioStream* stream, oboe::Result error) noexcept;
    void closeStreams();

    std::shared_ptr<Callbacks> mCallbacks;
    std::shared_ptr<oboe::AudioStream> mInput, mOutput;
    // scheda USB col driver dell'app
    std::unique_ptr<usbaudio::UsbAudioDevice> mUsbDev;
    std::unique_ptr<UsbCallback> mUsbCb;
    bool mUsbActive = false;                          // sotto mControlMutex: il motore suona sulla scheda USB
    std::atomic<bool> mUsbMode{false};                // lo stesso, per getStats e i picchi
    std::atomic<float> mUsbPeak[InputBridge::kMaxChannels] = {};
    std::atomic<float> mUsbZeroMs{0.0f};
    std::atomic<bool> mUsbSignal{false};
    int64_t mUsbZeroRun = 0;                          // thread USB: campioni consecutivi a zero sul canale della chitarra
    int32_t mUsbRate = 48000;
    bool mUsbSmaller = false;                         // formato più piccolo accettato dal controller (vedi startUsb)
    int mUsbQueueLimit = 0;                           // URB in coda massimi accettati dal controller con la scheda aperta (0 = nessun limite noto)
    // coda che il driver ha allungato da solo dopo un'interruzione: con la stessa scheda e la stessa scelta del buffer un
    // riavvio (frequenza, canale) riparte da lì invece di rifare gli stessi buchi
    double mUsbGrownMs = 0.0;
    bool mUsbSessionOpen = false;                     // sessione ancora da raccontare (takeUsbSession)
    int32_t mUsbUrbFrames = 48;                       // frame di un URB nominale (durate riportate ad ADPF)

    // scatola nera: comincia quando il motore è avviato e finisce prima che driver e stream spariscano (boxSample li legge)
    struct BoxMinute {
        double fromMs = 0.0;
        float latMax = 0.0f;
        int fifoLo = -1, fifoHi = -1;
        usbaudio::Stats usb;              // conti all'inizio del minuto
        usbaudio::ThreadTimes thread;
        int64_t threadNs = 0;
        int64_t jumps[4] = {0, 0, 0, 0}, callbacks = 0;
        double cpuSum = 0.0;
        int xruns = 0, underruns = 0;
    } mBoxMin;                                        // del thread della scatola
    bool mBoxUsb = false;                             // sessione sul driver USB dell'app (fisso fra boxBegin() e la fine)
    std::atomic<float> mBoxInPeak{0.0f};              // picco della chitarra in questo minuto
    BlackBox mBox;
    std::timed_mutex mControlMutex; // a tempo: un'operazione bloccata nel sistema non blocca per sempre le successive
    EngineConfig mConfig;
    ParamStore mParams;
    EffectChain mChain;
    player::BackingPlayer mPlayer;
    tuner::Tuner mTuner;
    rec::Recorder mRecorder;
    rec::SessionPlayer mSession;
    engine::Metronome mMetro;
    engine::LoopStation mStation;   // loop station (§7z43): il loop in uscita, sopra la chitarra
    engine::Metronome mLoopMetro;   // il suo clic: segue la griglia del loop (il metronomo dell'app intanto tace)
    std::atomic<bool> mRecMetroValid{false};
    std::atomic<double> mRecMetroNext{0.0};
    std::atomic<int64_t> mRecMetroBeat{0};
    std::atomic<double> mRecMetroPeriod{0.0};
    std::atomic<int> mRecMetroMeter{4};
    rec::LatencyProbe mProbe;
    std::string mModelJson[EffectChain::kNumSlots]; // per la catena separata dell'esportazione
    void resetPnamControls(int instance, const PnamVoice* v);
    std::string mPedalJson[2];                       // pedali NAM parametrici (due esemplari): contenuto del file (esportazione, Lite/Full)
    double mPedalSize[2] = {0.0, 0.0};
    dsp::IrSource mIrSource[EffectChain::kNumIrs]; // IR come nel file: si ricostruisce se cambia la frequenza
    double mIrRate[EffectChain::kNumIrs] = {};  // frequenza per cui è costruito il filtro di ciascuna IR
    int mIrLen[EffectChain::kNumIrs] = {};      // posizione del selettore con cui è costruito il filtro
    void rebuildIrs(double engineRate); // sotto mControlMutex, a stream fermo
    int irLengthWanted(int slot) const { return dsp::irLengthIndex(mParams.get(irLenParam(slot))); }
    std::atomic<float> mRenderProgress{0.0f};
    std::atomic<bool> mRenderCancel{false};
    double mPreparedRate = 48000.0;
    std::atomic<bool> mOutputMuted{false};
    float mMuteGain = 1.0f, mMuteStep = 1.0f / 480.0f; // gain corrente e passo per campione (thread audio)

    // Buffer pre-allocati per la callback
    std::vector<float> mInInterleaved, mMono, mLeft, mRight;
    std::vector<float> mSessL, mSessR, mReampDi, mDiRec, mWetL, mWetR, mBaseL, mBaseR; // registrazione e sessione
    std::vector<float> mLoopL, mLoopR; // uscita della loop station
    int32_t mMaxFrames = 0;
    int32_t mInChannels = 1, mOutChannels = 2, mInputChannel = 0;
    int32_t mInputBurst = 0;
    InputBridge mBridge;           // ingresso -> callback d'uscita (scorta, deriva, buchi)
    RateTracker mInRate, mOutRate; // velocità reali dei due stream dai timestamp (deriva)
    // Frequenza del motore diversa da quella della scheda: conversione nostra, mai quella di Android o di Oboe
    RateConverter mInConv;         // ingresso: frequenza dello stream -> frequenza del motore (solo la chitarra)
    RateConverter mOutConv;        // uscita: frequenza del motore -> frequenza dello stream (L e R)
    std::vector<float> mInMono, mInConverted, mOutL, mOutR;
    int32_t mOutStreamRate = 48000, mInStreamRate = 48000;
    float mInvDeviceRate = 1.0f / 48000.0f; // per il carico CPU: la callback dura numFrames / frequenza dello stream
    // Controllo del segnale (thread audio): ingresso grezzo, chitarra nel motore, uscita del motore, uscita verso la scheda
    SignalCheck mChkRaw, mChkDi, mChkEngine, mChkOut;
    double mCpuSum = 0.0, mCpuPeak = 0.0;
    int64_t mCpuCount = 0, mCpuOver = 0;
    int32_t mCbMin = 0, mCbMax = 0;
    // copia per gli altri thread (rapporto, test): la scrive il thread audio ogni 16 callback e il controllo all'arresto
    struct SignalShared {
        std::atomic<int64_t> jumps[4], frames[4], first[4], last[4];
        std::atomic<int64_t> nonFinite{0}, over{0}, callbacks{0}, cpuOver{0};
        std::atomic<double> cpuSum{0.0}, cpuMax{0.0}, rate[4];
        std::atomic<float> peak{0.0f};
        std::atomic<int32_t> cbMin{0}, cbMax{0}, inXruns{-1};
    } mSig;
    void publishSignal() noexcept;
    bool mHintTried = false;       // la sessione ADPF si apre una volta per avvio, dal thread audio
    uint32_t mCallbackCounter = 0;
    bool mFtzEnabled = false;
    float mInvSampleRate = 1.0f / 48000.0f;
    // buffer d'uscita (solo thread audio dopo l'avvio; il controllo chiede con mBufRequest)
    int32_t mBufApplied = 0;       // 0 automatico, > 0 burst fissi
    int32_t mBufBursts = 2;        // burst in uso
    int32_t mBufMax = 6;
    int32_t mAutoStart = 2;
    int32_t mXrunsSeen = 0;
    int64_t mFramesOut = 0, mFramesAtRaise = 0; // frame d'uscita dall'avvio e all'ultimo aumento del buffer
    int32_t mOutBurst = 96;

    // Stato condiviso con l'UI
    std::atomic<bool> mRunning{false};
    std::atomic<bool> mDisconnected{false};
    std::atomic<float> mCpuLoad{0.0f};
    std::atomic<float> mLatencyMs{0.0f};
    std::atomic<int32_t> mXRuns{0};
    std::atomic<bool> mMinLatency{false};
    std::atomic<bool> mInputOff{false};
    std::atomic<bool> mStrictIn{false}, mStrictOut{false};
    std::atomic<bool> mReprime{false};   // dal controllo al thread audio: «Latenza minima» cambiata, rifare la prova
    std::atomic<int32_t> mBufRequest{0}; // dal controllo al thread audio: 0 automatico, > 0 burst fissi
    std::atomic<int32_t> mBufRaises{0};
    std::atomic<float> mOutLatencyMs{-1.0f}, mInLatencyMs{-1.0f};
    std::atomic<int32_t> mAttemptUsed{0}, mStartSystemEvents{0};
    std::atomic<int32_t> mUsbStartErrno{0};          // kStatUsbStartErrno
    std::atomic<int32_t> mMmapOut{0}, mMmapIn{0}, mPolicyOut{-1}, mPolicyIn{-1};
    PerfHint mHint;
    std::atomic<int32_t> mBufferFrames{0};
    std::atomic<int32_t> mFramesPerBurst{0};
    std::atomic<int32_t> mSampleRate{0};
    std::atomic<int32_t> mStatOutRate{0}, mStatInRate{0}, mStatOutHw{0}, mStatInHw{0};
    std::atomic<bool> mExclusive{false};
    std::atomic<oboe::AudioStream*> mActiveOut{nullptr}, mActiveIn{nullptr}; // stream avviati con successo
};

} // namespace engine

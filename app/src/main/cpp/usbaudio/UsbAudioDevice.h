// UsbAudioDevice.h — driver USB audio in userspace (USB Audio Class 1.0 e 2.0) sopra usbfs: niente root, niente
// sistema audio di Android (audioserver, AAudio, MMAP). Stessa idea del driver di Audio Evolution Mobile e di libusb.
//
// Come funziona:
//  * l'app ottiene da Android il permesso USB e il file descriptor del dispositivo (UsbDeviceConnection);
//  * il driver prende le interfacce audio (staccando snd-usb-audio), imposta la frequenza sul clock della scheda
//    (UAC2) o sugli endpoint (UAC1), attiva gli alt setting e manda URB isocroni con le ioctl di usbfs;
//  * un solo thread ("thread USB", priorità alta) riceve gli URB completati: decodifica l'ingresso, chiama la callback
//    dell'app, mette l'uscita in una scorta e riempie gli URB d'uscita. Ingresso e uscita sono sullo stesso clock
//    (quello della scheda): niente conversioni né derive da compensare, a differenza di due stream di Android;
//  * quanti frame mandare per pacchetto lo dice la scheda. Con ingresso e uscita insieme ogni pacchetto d'uscita
//    porta tanti frame quanti ne ha portati un pacchetto d'ingresso (come il "feedback implicito" di Linux): stesso
//    clock, niente derive, e niente fiducia nel valore di feedback (quello della Tascam US-20x20 chiede ~240 ppm in
//    più del vero e svuota la scorta). Solo uscita: endpoint di feedback (asincroni) o frequenza nominale;
//  * se il thread USB resta fermo più a lungo della coda, il flusso sul bus si interrompe e i buffer dentro la scheda non
//    sono più al livello di prima: la latenza resterebbe più alta senza che si veda. Il driver se ne accorge dai tempi
//    degli URB, riattiva i flussi (la scheda riparte come a un avvio) e allunga la coda (vedi StreamGap.h e relaunch()).
//
// Threading: open/close/start/stop dal thread di controllo (serializzati); stats() da qualsiasi thread.
#pragma once

#include <atomic>
#include <cstdint>
#include <functional>
#include <memory>
#include <mutex>
#include <string>
#include <thread>
#include <vector>

#include "CpuCores.h"
#include "Fifo.h"
#include "StreamGap.h"
#include "Trace.h"
#include "UacDescriptors.h"
#include "UacTiming.h"
#include "UsbTransport.h"

namespace usbaudio {

class AudioCallback {
public:
    virtual ~AudioCallback() = default;
    /// Thread USB (priorità alta): niente lock, allocazioni, log o attese.
    /// input: inChannels canali interleaved, nullptr se l'ingresso non è attivo.
    /// output: outChannels canali interleaved già azzerati, nullptr se l'uscita non è attiva.
    /// frames cambia da una chiamata all'altra (di solito l'audio di un URB: ~1 ms).
    virtual void onAudio(const float* input, int inChannels, float* output, int outChannels, int frames) noexcept = 0;
    /// Thread USB, senza attese: il driver può togliere l'audio per qualche decina di ms adesso, per riallineare la scheda
    /// dopo un'interruzione del flusso? false mentre si registra: il buco resterebbe nella registrazione.
    virtual bool mayInterrupt() noexcept { return true; }
};

/// Dove gira il ciclo del thread USB. Senza: un std::thread del driver a priorità alta (nice -19), che il telefono può
/// comunque lasciare fermo per qualche millisecondo. Su Android c'è AAudioHost: il thread della callback di uno stream
/// AAudio a bassa latenza, che il sistema mette in tempo reale (SCHED_FIFO) perché è un thread audio; un'app non può
/// chiederlo per un thread suo.
class LoopHost {
public:
    virtual ~LoopHost() = default;
    /// Esegue loop() su un thread suo; ritorna quando loop() è partito. false (con il motivo) se non ci riesce: il
    /// driver usa allora un thread proprio, quindi loop() non deve partire più.
    virtual bool run(std::function<void()> loop, std::string& why) = 0;
    /// Attende la fine di loop() (il driver l'ha già fatto uscire) e libera quello che serviva.
    virtual void join() = 0;
    virtual const char* name() const = 0;
};

struct StartOptions {
    uint32_t sampleRate = 48000;
    bool capture = true;
    bool playback = true;
    int urbMicros = 1000;       // audio per URB (µs): meno = latenza più bassa, più risvegli del thread
    int urbCount = 4;           // URB in volo per direzione: più = più margine contro i ritardi del telefono
    int maxCallbackFrames = 1024;
    int firstDataTimeoutMs = 1500; // la scheda deve mandare i primi pacchetti entro questo tempo (dopo un cambio di
                                   // frequenza qualche scheda ci mette un po' ad agganciare il clock)
    int firstFramesTimeoutMs = 3000; // con l'ingresso: entro questo tempo devono arrivare anche i primi frame (non solo
                                     // pacchetti vuoti). Se no start() rifiuta: la callback parte dai frame d'ingresso,
                                     // e il chiamante resterebbe acceso ma fermo
    int stallTimeoutMs = 3000;     // in funzione: ingresso senza frame per questo tempo = flusso interrotto (0 = mai)
    int captureChannels = 1;       // canali d'ingresso che servono al chiamante (conta con smallerFormat)
    bool useLoopHost = true;       // ciclo USB sul LoopHost (thread in tempo reale), se c'è
    bool pinFastCores = true;      // thread USB solo sui core veloci del telefono (vedi CpuCores.h), se si distinguono
    bool smallerFormat = false;    // sceglie il formato con l'endpoint più piccolo (fra quelli con almeno captureChannels
                                   // canali in ingresso) invece di quello con più canali: meno banda USB e meno memoria
                                   // del controller, che le riserva secondo il pacchetto massimo dell'endpoint
    int allMissedMs = 250;         // con l'ingresso: se per tanto tempo tornano solo pacchetti saltati (EXDEV) e nessun frame,
                                   // l'avvio si ferma subito invece di aspettare firstFramesTimeoutMs (0 = mai)...
    bool restartOnAllMissed = true; // ...e si riprova una volta, riattivando l'interfaccia (Teclast + Scarlett, 14 e 15/11)
    bool checkRate = true;         // con l'ingresso: la frequenza che la scheda manda davvero deve essere quella chiesta, all'avvio
                                   // e poi a flusso avviato (cambiata dal pannello della scheda: flusso interrotto, detectedRate())
                                   // (qualche scheda UAC1 tiene quella del suo menu). Se no start() rifiuta e
                                   // detectedRate() dice quella vera: il chiamante riparte a quella
    bool realign = true;           // con ingresso e uscita: dopo un'interruzione del flusso i formati si riattivano, così la
                                   // latenza dentro la scheda torna quella dell'avvio (qualche decina di ms senza audio)...
    double maxQueueMs = 12.0;      // ...e la coda si allunga quanto serve a reggere la pausa vista, fino a tanti ms...
    int maxUrbCount = 32;          // ...e a tanti URB (quelli che il controller del telefono accetta)
};

/// Errori dei pacchetti isocroni, per tipo (codici del kernel: xHCI e EHCI).
enum PacketErrorKind : int {
    kErrMissed = 0,    // -EXDEV: pacchetto saltato (il controller non ha fatto in tempo, URB arrivato tardi)
    kErrTransfer = 1,  // -EPROTO, -EILSEQ: errore di trasmissione (cavo, adattatore, collegamento)
    kErrOverflow = 2,  // -EOVERFLOW: la scheda ha mandato più dati del pacchetto
    kErrBandwidth = 3, // -ECOMM, -ENOSR: banda del bus o buffer del controller
    kErrOther = 4,
    kPacketErrorKinds = 5
};
int packetErrorKind(int status) noexcept;
/// "saltati (EXDEV) 200, trasmissione (EPROTO) 45": "" se nessuno.
std::string packetErrorText(const uint64_t* counts);

enum class SyncMode : int {
    None = 0,      // nessuna uscita
    Feedback = 1,  // frame per pacchetto dall'endpoint di feedback della scheda
    Nominal = 2,   // frequenza nominale esatta (schede adattive/sincrone, solo uscita)
    Trimmed = 3,   // nominale corretta di un frame ogni tanto per tenere ferma la scorta (ingresso col clock della scheda)
    Mirror = 4,    // ogni pacchetto d'uscita porta i frame di un pacchetto d'ingresso (pacchetti di pari durata)
};

struct Stats {
    int state = 0;              // 0 fermo, 1 in esecuzione, 2 interrotto (scheda staccata o errore)
    uint32_t sampleRate = 0;
    int inChannels = 0, outChannels = 0;
    uint64_t framesIn = 0, framesOut = 0;
    double measuredRate = 0.0;  // Hz dell'ingresso in tempo del telefono, media dal secondo 1 (0 = non ancora)
    double usbRate = 0.0;       // Hz dell'ingresso in tempo USB: frame per pacchetto x pacchetti al secondo
    double feedbackRate = 0.0;  // Hz secondo l'endpoint di feedback (0 = nessuno)
    double feedbackMin = 0.0, feedbackMax = 0.0; // dal secondo 1
    int fifoFrames = 0, fifoTarget = 0;
    int fifoMin = -1, fifoMax = -1; // scorta più bassa e più alta dal secondo 1 (-1 = non ancora)
    uint64_t underruns = 0, overruns = 0, packetErrors = 0, submitErrors = 0, trims = 0;
    int urbsInFlight = 0;         // URB inviati e non ancora tornati (la coda intera: urbCount per flusso)
    uint64_t outPacketErrors = 0; // pacchetti d'uscita tornati con un errore
    uint64_t mirrorMisses = 0;    // pacchetti d'uscita senza un pacchetto d'ingresso da copiare (si usa il nominale)
    uint64_t mergedPackets = 0;   // pacchetti d'ingresso con l'audio di più (micro)frame, abbinati a un pacchetto d'uscita
                                  // stimato (il controller ha saltato un microframe d'ingresso): frame contati una volta sola
    uint64_t conceals = 0, concealedFrames = 0; // frame d'ingresso persi senza errore (scorta scesa e rimasta giù): silenzio al loro posto
    int fifoTargetStart = 0;      // scorta del duplex all'avvio (fifoTarget è quella di adesso: sale a ogni buco)
    uint64_t targetRaises = 0;    // aumenti della scorta dopo un buco
    double maxGapMs = 0.0;        // pausa più lunga del thread USB fra due URB ricevuti, dal secondo 1
    uint64_t lateWakeups = 0;     // pause così lunghe da vuotare quasi la coda degli URB (rischio di buco nel flusso)
    uint64_t pauses[4] = {0, 0, 0, 0}; // pause del thread USB di 2-4, 4-8, 8-16 e oltre 16 ms
    bool hosted = false;          // il ciclo gira sul LoopHost (per esempio il thread di AAudio)
    int rtPriority = 0;           // priorità SCHED_FIFO/RR del thread USB (0 = non in tempo reale)
    uint64_t inErrors[kPacketErrorKinds] = {}, outErrors[kPacketErrorKinds] = {}; // per tipo (PacketErrorKind)
    uint64_t onCpu[kMaxCpus] = {}; // callback per core su cui girava il thread USB
    uint64_t fastMask = 0;        // core veloci scelti per il thread USB (0 = thread non fissato)
    bool pinned = false;          // l'ultima richiesta di affinità ai core veloci è riuscita
    int loopTid = 0;              // tid del thread USB (per ADPF e per i suoi tempi in /proc)
    double startRate = 0.0;       // frequenza misurata nei primi 50 ms d'ingresso (0 = non misurata)
    double latencyMs = 0.0;     // stima del percorso USB andata e ritorno (senza i convertitori della scheda), comprese le
                                // interruzioni non ancora riallineate (shiftMs)
    int urbCount = 0, urbCountStart = 0; // URB in coda per direzione: adesso e all'avvio
    double urbMs = 0.0;         // durata di un URB
    uint64_t interruptions = 0; // volte in cui il bus è rimasto fermo (thread USB fermo più a lungo della coda)...
    double interruptedMs = 0.0, longestInterruptionMs = 0.0; // ...in tutto, e la più lunga
    uint64_t realigns = 0;      // riallineamenti della scheda dopo un'interruzione
    double realignMs = 0.0;     // durata dell'ultimo: dalla fine dei flussi vecchi ai primi frame dei nuovi
    double shiftMs = 0.0;       // interruzioni non ancora riallineate: di tanto può essere più alta la latenza vera
    double startLateMs = 0.0;   // thread USB partito tanto dopo i primi URB (stream di AAudio da aprire): flussi riattivati prima di cominciare
    int64_t startNs = 0;        // istante dell'avvio (orologio del flusso), a cui si riferiscono le righe di takeTrace()
    double probeHoleMs = 0.0;   // prova della scheda all'avvio: il bus era fermo da tanto quando si è ricominciato a leggerla (0 = non fatta)...
    double keptMs = -1.0;       // ...e tanto audio arretrato ha mandato: 0 = non conserva quello che nessuno legge (-1 = niente audio)
    double leftoverMs = 0.0;    // audio arretrato arrivato dopo l'ultima riattivazione dei flussi (e buttato): 0 = la scheda si svuota
    uint64_t pausesNoCore = 0;  // pause di almeno 2 ms passate quasi tutte col thread pronto a girare ma senza un core
    bool unplugged = false;     // stato 2 perché la scheda è sparita dal bus: staccata, o un collegamento che ha ceduto (in quel caso
                                // il telefono la resetta e la ritrova da solo: basta riavviare). false: si è fermato il flusso
    float cpuLoad = 0.0f;       // tempo nella callback / tempo reale
    int nice = 0;               // priorità ottenuta dal thread USB
    bool realtime = false;      // SCHED_FIFO ottenuto
    SyncMode sync = SyncMode::None;
    UsbSpeed speed = UsbSpeed::Unknown;
};

class UsbAudioDevice {
public:
    explicit UsbAudioDevice(std::unique_ptr<UsbTransport> transport);
    ~UsbAudioDevice();
    /// Thread su cui far girare il ciclo USB (prima di start()). Senza, un thread del driver.
    void setLoopHost(std::unique_ptr<LoopHost> host);
    UsbAudioDevice(const UsbAudioDevice&) = delete;
    UsbAudioDevice& operator=(const UsbAudioDevice&) = delete;

    /// Legge i descrittori (UsbDeviceConnection.getRawDescriptors) e prende le interfacce audio. "" se ok.
    std::string open(const uint8_t* descriptors, size_t size);
    /// Ferma, rimette le interfacce a riposo e le restituisce ad Android.
    void close();
    bool isOpen() const noexcept { return mOpen; }
    const DeviceInfo& info() const noexcept { return mInfo; }
    std::string describe() const;
    /// Canali massimi fra i formati gestiti in quella direzione (0 se nessuno).
    int maxChannels(bool capture) const;
    /// Frequenze che la scheda dichiara e che almeno un formato riesce a trasportare.
    std::vector<uint32_t> sampleRates();
    /// Frequenza attuale secondo la scheda (0 se non la dice).
    uint32_t currentSampleRate();
    /// "" se ok. La callback deve restare valida fino a stop().
    std::string start(const StartOptions& options, AudioCallback* callback);
    void stop();
    bool running() const noexcept { return mRunning.load(std::memory_order_relaxed); }
    Stats stats() const;
    /// Dopo uno start() rifiutato perché la scheda manda un'altra frequenza: quella (0 = nessun rifiuto del genere).
    uint32_t detectedRate() const noexcept { return mDetectedRate.load(std::memory_order_relaxed); }
    /// Errno (positivo) con cui il controller USB ha rifiutato l'ultimo avvio (attivazione del formato o invio degli
    /// URB), 0 se non è successo. ENOSPC = banda o risorse del controller del telefono insufficienti: il chiamante può
    /// riprovare con un formato più piccolo o una coda più corta.
    int lastSubmitErrno() const noexcept { return mSubmitErrno.load(std::memory_order_relaxed); }
    /// L'ultimo avvio è fallito perché dall'ingresso tornavano solo pacchetti saltati dal controller (EXDEV), anche dopo
    /// aver riattivato l'interfaccia: il controller del telefono non serve l'endpoint (thread di controllo).
    bool lastStartAllMissed() const noexcept { return mAllMissed; }
    /// Perché il flusso si è interrotto o l'avvio è fallito ("" se niente).
    std::string lastError();
    /// tid del thread USB mentre gira (0 se fermo): per aprire ADPF dal thread di controllo.
    int loopTid() const noexcept { return mLoopTid.load(std::memory_order_relaxed); }
    /// Core del telefono letti all'apertura (vuoto se non leggibili).
    const std::vector<CpuCore>& cpuCores() const noexcept { return mCores; }
    /// Il thread USB a parole: core scelti, dove ha girato, tempo in esecuzione e in attesa, cambi forzati.
    std::string threadReport() const;
    /// Come arrivano gli URB e i pacchetti (righe separate da '\n'; "" se non c'è ancora niente): intervalli fra i completamenti di
    /// ingresso e uscita in multipli della durata dell'URB, forma dei pacchetti d'ingresso, primi buchi d'uscita con i ritardi.
    std::string arrivalReport() const;
    /// Scatola nera: gli eventi del thread USB dall'ultima chiamata, uno per riga (formato in Trace.h). Da un thread qualsiasi,
    /// anche a flusso fermo; una volta al secondo basta.
    std::string takeTrace();
    int inputChannels() const noexcept { return mInCh; }
    int outputChannels() const noexcept { return mOutCh; }

private:
    struct Stream {
        const StreamAlt* alt = nullptr;
        uint8_t endpoint = 0;
        int shift = 0;          // pacchetti ogni 2^shift (micro)frame
        int packetsPerUrb = 0;
        int packetBytes = 0;    // byte massimi per pacchetto
        int frameBytes = 0;
        int maxFrames = 0;      // frame massimi per pacchetto
        double urbMs = 0.0;
        std::vector<IsoUrb> urbs;
        std::vector<std::vector<uint8_t>> buffers;
        bool active() const noexcept { return endpoint != 0; }
    };
    struct Session {            // copia per stats(), protetta da mStatLock
        uint32_t rate = 0;
        int inCh = 0, outCh = 0, fifoTarget = 0;
        double fixedLatencyMs = 0.0;
        SyncMode sync = SyncMode::None;
        double startRate = 0.0;  // frequenza dei primi pacchetti d'ingresso
        uint64_t pinMask = 0;    // core del thread USB in questa sessione (0 = non fissato)
        double capUrbMs = 0.0, pbUrbMs = 0.0, capPacketMs = 0.0; // per arrivalReport() anche a flusso fermo
        int urbCountStart = 0;
        int64_t startNs = 0;
    };

    const AudioFunction& function() const { return mInfo.functions[static_cast<size_t>(mFn)]; }
    const StreamAlt* chooseAlt(bool capture, uint32_t rate) const;
    uint8_t clockFor(const StreamAlt& alt) const;
    const ClockEntity* resolveClock(uint8_t id);
    std::vector<uint32_t> clockRates(uint8_t sourceId);
    bool setClockRate(uint8_t clockId, uint32_t rate, std::string& error);
    bool setEndpointRate(uint8_t endpoint, uint32_t rate);
    void setupStream(Stream& s, const StreamAlt* alt, const StartOptions& o) const;
    void setupFeedback(Stream& s, const StreamAlt* alt, const StartOptions& o) const;
    bool allocUrbs(Stream& s, int count, int tag);
    void freeStreams();
    std::string submitAll();
    int submitQueue(const char*& what); // sotto mUrbLock
    std::string cardText() const;
    void setQueue(int count);
    void resetFlow() noexcept;
    void startLoop(const StartOptions& o);
    void drainRejected();
    void abortFromLoop(const std::string& why);
    UsbSpeed guessSpeed();
    std::string failedStart(const std::string& what);
    std::string startLocked(const StartOptions& options, AudioCallback* callback);
    void stopLocked();
    void restInterfaces();

    // thread USB
    void threadMain();
    void handleUrb(IsoUrb& u);
    void onCapture(IsoUrb& u);
    void noteArrival(int dir);
    void onFeedback(IsoUrb& u);
    void fillPlayback(IsoUrb& u, bool initial);
    void runCallback(int frames);
    int trimStep(int fifoLevel);
    void measure(int frames, int64_t callbackNs);
    void noteFifo() noexcept;
    void streamTime(int units) noexcept;
    void pushMirror(int frames) noexcept;
    void pushMirrorPacket(int frames) noexcept;
    int estimatePacket(int nominal) noexcept;
    void expirePending() noexcept;
    void watchLevel(int level) noexcept;
    void conceal(int frames) noexcept;
    void raiseTarget() noexcept;
    void resetWatch() noexcept;
    void noteHole(int dir, int64_t now, int64_t holeNs, int64_t lateNs, int64_t sameNs) noexcept;
    void pollRealign() noexcept;
    void startDrain(char why) noexcept;
    void probeCard(IsoUrb& u) noexcept;
    void goLive() noexcept;
    void trace(char kind, char tag = 0, int a = 0, int b = 0, double x = 0.0, double y = 0.0, double z = 0.0) noexcept;
    void tracePause(int64_t now, int dir) noexcept;
    void traceErrors(bool flush) noexcept;
    int reactivate();
    bool relaunch();
    void raisePriority();
    void applyAffinity() noexcept;
    void setError(const std::string& e);
    void noteLost(int error, const std::string& what); // sotto mUrbLock
    bool retrySubmits();        // sotto mUrbLock

    std::unique_ptr<UsbTransport> mUsb;
    DeviceInfo mInfo;
    int mFn = -1;
    UsbSpeed mSpeed = UsbSpeed::Unknown;
    bool mHs = false;
    bool mOpen = false;
    std::vector<int> mClaimed;
    std::vector<CpuCore> mCores; // letti all'apertura
    uint64_t mFastMask = 0;      // core veloci (0 = non si distinguono)

    std::mutex mControl;        // open/close/start/stop
    std::mutex mUrbLock;        // invio e annullamento degli URB
    bool mStopping = false;     // sotto mUrbLock
    bool mAborting = false;     // sotto mUrbLock: il thread USB ha interrotto il flusso (ingresso fermo)
    int mInFlight = 0;          // sotto mUrbLock (compresi quelli da rimandare)
    // URB il cui nuovo invio è fallito per un errore passeggero (memoria del kernel): si rimandano ai giri successivi
    static constexpr int kMaxRetry = 3 * 32;
    IsoUrb* mRetry[kMaxRetry] = {}; // sotto mUrbLock
    int mRetryCount = 0, mRetryRounds = 0; // sotto mUrbLock
    std::atomic<int> mInFlightStat{0};
    std::string mLastError;     // sotto mUrbLock
    std::thread mThread;
    std::unique_ptr<LoopHost> mHost;
    bool mHostRunning = false;  // il ciclo gira su mHost (non su mThread)
    std::atomic<bool> mRunning{false};
    std::atomic<int> mState{0};
    std::atomic<bool> mFirstData{false};
    std::atomic<bool> mFirstFrames{false}; // l'ingresso ha mandato i primi frame
    std::atomic<uint64_t> mStartPackets{0}, mStartMissed{0}; // pacchetti d'ingresso prima dei primi frame, e quanti saltati (EXDEV)
    bool mAllMissed = false;    // l'ultimo avvio è fallito perché tornavano solo pacchetti saltati

    mutable std::mutex mStatLock;
    Session mSession;

    Stream mCap, mPb, mFb;
    AudioCallback* mCb = nullptr;
    uint32_t mRate = 0;
    int mInCh = 0, mOutCh = 0, mMaxCb = 1024, mUrbCount = 0;
    bool mDuplex = false;
    SyncMode mSync = SyncMode::None;

    // solo thread USB (dopo l'avvio)
    std::vector<float> mInBuf, mCbOut, mPbBuf;
    std::vector<int> mPbFrames;
    FrameFifo mFifo;
    int mFifoTarget = 0, mFifoHigh = 0;
    NominalSizer mNominal;
    Q16Sizer mQ16;
    FeedbackDecoder mFeedback;
    double mLevelAvg = 0.0, mLevelRef = 0.0;
    int mLevelCount = 0, mTrimCooldown = 0, mTrimDeadband = 2;
    // SyncMode::Mirror: frame dei pacchetti d'ingresso ancora da copiare sull'uscita (coda circolare)
    std::vector<uint16_t> mMirror;
    int mMirrorHead = 0, mMirrorCount = 0, mMirrorCarry = 0;
    NominalSizer mCapNominal;   // frame attesi per pacchetto d'ingresso (al posto di un pacchetto con errore)
    // scorta adattiva del duplex: sale di un passo a ogni buco, fino a un massimo (indipendente dalla coda degli URB)
    int mFifoTargetStart = 0, mFifoTargetStep = 0, mFifoTargetMax = 0, mFifoHighExtra = 0;
    // pacchetti d'ingresso con l'audio di più (micro)frame (da mSplitAt frame) e pacchetti d'uscita stimati: si abbinano
    // entro mMatchSpan pacchetti d'uscita (1 s), in qualunque ordine arrivino, così ogni frame va alla scheda una volta sola
    struct Pending { int64_t seq; int frames; };
    static constexpr int kPendingMax = 256;
    Pending mLoans[kPendingMax] = {};   // pacchetti d'uscita stimati (frame mandati senza un pacchetto d'ingresso)
    Pending mCredits[kPendingMax] = {}; // frame in più di un pacchetto d'ingresso doppio già copiati sull'uscita
    int mLoanHead = 0, mLoanCount = 0, mCreditHead = 0, mCreditCount = 0;
    int64_t mOutPkSeq = 0;              // pacchetti d'uscita riempiti dallo specchio
    int mSplitAt = 0, mMatchSpan = 0;
    int mShortfall = 0;                 // frame mancanti nei pacchetti d'ingresso corti appena passati (li porta il pacchetto dopo)
    double mExcessRem = 0.0;            // resto frazionario dell'eccesso dei pacchetti doppi (44,1 kHz: 5,5125 frame per microframe)
    // interruzioni del flusso e riallineamento della scheda (StreamGap.h, relaunch())
    UrbClock mClock[2];                 // tempi degli URB d'ingresso [0] e d'uscita [1]
    RealignPolicy mPolicy;
    bool mRealignOn = false;            // ingresso e uscita, e StartOptions::realign
    bool mDraining = false;             // gli URB che tornano non si rimandano: quando non resta niente in volo si riallinea
    bool mRestarting = false;           // flussi riattivati, primi frame non ancora arrivati
    int mMaxUrbs = 0, mNextCount = 0, mPrevCount = 0; // coda più lunga permessa; coda dopo il riallineamento, e prima
    int mRelaunchTries = 0;
    int64_t mQueuedNs = 0;              // invio dei primi URB (avvio)
    int64_t mDrainedNs = 0;             // da quando non c'è più niente in volo
    int64_t mRestartUnits = 0;          // (micro)frame d'ingresso dalla riattivazione, senza frame
    int mFadeLen = 0, mFadeOut = 0, mFadeIn = 0; // sfumature intorno a un riallineamento (frame che mancano)
    bool mFadeDone = false;             // l'ultimo URB d'uscita riempito finisce in silenzio: da qui si svuota la coda
    float mOutPeak = 0.0f;              // picco dell'uscita dell'ultima callback (solo con un riallineamento in sospeso)
    double mPktNominal = 0.0;
    // livello della scorta (SyncMode::Mirror): minimo su finestre di ~16 ms, riferimento, soglia e massimo del silenzio
    int mWinLen = 0, mWinCount = 0, mWinMin = 0, mPrevWinMin = -1, mLevelRefMin = -1, mRefWindows = 0;
    int mConcealThreshold = 0, mConcealMax = 0;
    bool mInputLive = false;    // l'ingresso è partito (con l'uscita: dal primo pacchetto regolare): da qui l'uscita legge la scorta
    // audio arretrato della scheda (StreamGap.h, BacklogMeter) e prova all'avvio
    BacklogMeter mMeter;
    bool mSettled = false;      // ingresso regolare: si comincia dal prossimo URB
    int mSkipUrbs = 0;          // URB d'ingresso tornati da prima dell'interruzione dell'avvio: non contano
    bool mCardHolds = false;    // la riattivazione dei formati non svuota i buffer di questa scheda...
    int64_t mHoldNs = 0;        // ...quindi prima di riattivarli si aspetta che l'audio in più sia uscito
    bool mProbing = false;      // avvio in ritardo: si guarda cosa manda la scheda dopo il buco, poi si riattivano i flussi
    int mSurplusLeft = 0;       // pacchetti ancora da contare dopo un'interruzione, a flussi non riattivati...
    double mSurplus = 0.0;      // ...e frame in più del normale fin qui
    double mMinuteFrames = 0.0; // frame in più o in meno del normale in questo minuto di flusso
    int64_t mMinuteUnits = 0;
    // misure
    int64_t mMeasureT0 = 0, mCbNs = 0, mLastReapNs = 0, mLateGapNs = 0, mMaxGapNs = 0;
    int64_t mRateBaseNs = 0;
    int64_t mWaitStartNs = 0, mSubmitNs = 0; // dove passa il tempo fra due URB ricevuti: inizio dell'attesa, tempo negli invii
    uint64_t mTotalFrames = 0, mRateBaseFrames = 0, mUsbFrames = 0, mUsbPackets = 0;
    int64_t mStreamUnits = 0;   // (micro)frame di flusso dall'avvio, fino al primo secondo
    bool mWarm = false;         // passato il primo secondo di flusso: si raccolgono minimi, massimi e frequenze
    uint32_t mFbMin = 0, mFbMax = 0;
    int mFifoMinL = -1, mFifoMaxL = -1;
    // frequenza vera dei primi pacchetti d'ingresso (dopo i primi 16 ms): controllo all'avvio
    int64_t mEarlySkip = 0, mEarlyUnits = 0, mEarlyWindow = 0, mEarlyFrames = 0;
    bool mEarlyDone = false;
    // frequenza dell'ingresso a flusso avviato, su finestre di 250 ms di tempo USB (la scheda può cambiarla dal suo pannello)
    int64_t mRateWinUnits = 0, mRateWinFrames = 0;
    int mRateOffWins = 0;
    bool mCheckRate = true;     // StartOptions::checkRate (vale anche a flusso avviato)
    uint64_t mPinMask = 0;       // core su cui fissare il thread USB in questa sessione (0 = no)

    // scatola nera (Trace.h)
    Trace mTrace;
    std::mutex mTraceLock;      // solo chi legge
    int64_t mTraceBase = 0;     // sotto mTraceLock: istante dell'avvio a cui si riferiscono le righe
    RunQueueWait mQueueWait;    // solo thread USB, come il resto
    int64_t mQueueWaitNs = -1;  // ultima lettura, ogni 16 URB d'ingresso
    int mQueueWaitTick = 0;
    int64_t mTraceReapNs = 0;   // URB ricevuto prima di questo (orologio del flusso)
    struct PauseSeen { bool on = false; int64_t gapNs = 0, waitNs = -1; int phase = 0, from = -1, to = -1; } mPauseSeen;
    int mPausesTraced = 0;
    int mErrSeen[2][kPacketErrorKinds] = {}; // errori dei pacchetti non ancora scritti
    int64_t mErrTraceNs = 0;

    // statistiche (lette da altri thread)
    std::atomic<uint64_t> mFramesIn{0}, mFramesOut{0}, mUnderruns{0}, mOverruns{0}, mPacketErrors{0}, mSubmitErrors{0}, mTrims{0};
    std::atomic<uint64_t> mOutPacketErrors{0}, mMirrorMisses{0}, mLateWakeups{0};
    std::atomic<uint64_t> mMergedPackets{0}, mConceals{0}, mConcealedFrames{0}, mTargetRaises{0};
    std::atomic<int> mFifoTargetNow{0};
    std::atomic<int> mUrbsNow{0};
    std::atomic<uint64_t> mInterruptions{0}, mRealigns{0};
    std::atomic<int64_t> mInterruptedNs{0}, mLongestHoleNs{0}, mShiftNs{0};
    std::atomic<double> mRealignMs{0.0}, mStartLateMs{0.0};
    std::atomic<double> mProbeHoleMs{0.0}, mKeptMs{-1.0}, mLeftoverMs{0.0};
    std::atomic<uint64_t> mPausesNoCore{0};
    std::atomic<bool> mUnplugged{false};
    bool mNoRealign = false;    // sotto mControl: con questa scheda aperta la riattivazione dei flussi fa fallire l'avvio (vedi start())
    std::atomic<uint64_t> mPauses[4] = {{0}, {0}, {0}, {0}};
    // pause di almeno 2 ms per fase (PausePhase): attesa degli URB, invio, elaborazione; e la più lunga: fase e secondo
    std::atomic<uint64_t> mPausePhase[3] = {{0}, {0}, {0}};
    std::atomic<int> mMaxGapPhase{-1};
    // pause di almeno 2 ms con il thread su un altro core alla ripresa, e subito dopo la richiesta di affinità (ogni secondo)
    std::atomic<uint64_t> mPauseMigrated{0}, mPauseAfterAffinity{0};
    int mLastCpu = -1;            // solo thread USB: core dell'ultima callback
    bool mAffinityJustApplied = false; // solo thread USB
    std::atomic<double> mMaxGapAtS{0.0};
    std::atomic<bool> mHosted{false};
    std::atomic<int> mRtPriority{0};
    std::atomic<uint64_t> mInErr[kPacketErrorKinds] = {}, mOutErr[kPacketErrorKinds] = {};
    std::atomic<uint64_t> mOnCpu[kMaxCpus] = {};
    std::atomic<bool> mPinned{false};
    std::atomic<int> mPinErrno{0};
    std::atomic<int> mLoopTid{0};
    std::atomic<int64_t> mLoopStartNs{0};
    std::atomic<double> mEarlyRate{0.0};
    std::atomic<uint32_t> mDetectedRate{0};
    std::atomic<int> mSubmitErrno{0};
    bool mSmallerFormat = false;
    int mNeedCapCh = 1;          // canali d'ingresso che servono al chiamante (scelta del formato più piccolo)
    int64_t mIdleUnits = 0, mIdleLimit = 0; // thread USB: (micro)frame d'ingresso senza frame, e limite (0 = nessuno)
    ThreadTimes mEndTimes;       // sotto mStatLock: tempi del thread USB alla fine del ciclo
    int64_t mEndNs = 0;          // sotto mStatLock
    std::atomic<double> mMeasuredRate{0.0}, mUsbRate{0.0}, mFeedbackHz{0.0}, mFeedbackMinHz{0.0}, mFeedbackMaxHz{0.0}, mMaxGapMs{0.0};
    std::atomic<int> mFifoLevel{0}, mFifoMin{-1}, mFifoMax{-1};
    std::atomic<float> mCpu{0.0f};
    std::atomic<int> mNice{0};
    std::atomic<bool> mRealtime{false};

    // arrivi (thread USB scrive, gli altri leggono): intervalli fra due completamenti dello stesso verso, in multipli dell'URB
    static constexpr int kArrBuckets = 5;   // a gruppi (< 0,25), normali (< 1,5), 1,5-2,5, 2,5-4, oltre 4
    static constexpr int kHoleLog = 20;     // primi buchi d'uscita descritti uno per uno
    struct HoleEvent {
        double atS = 0.0;                   // secondo del flusso
        int level = 0, missing = 0;         // scorta prima della lettura, frame che mancavano
        double sinceInMs = 0.0, sinceOutMs = 0.0; // dall'ultimo URB d'ingresso e dall'ultimo d'uscita completati
        uint64_t misses = 0;                // pacchetti senza copia fino a quel momento
    };
    std::atomic<uint64_t> mArr[2][kArrBuckets] = {};  // [0] ingresso, [1] uscita
    std::atomic<double> mArrMaxMs[2] = {{0.0}, {0.0}}, mArrMaxAtS[2] = {{0.0}, {0.0}};
    int64_t mLastDoneNs[2] = {0, 0};        // solo thread USB
    std::atomic<uint64_t> mPktTotal{0}, mPktEmpty{0}, mPktShort{0}, mPktLong{0};
    std::atomic<int> mPktMaxFrames{0};
    std::atomic<uint64_t> mEmptyRunMax{0};  // la serie più lunga di pacchetti d'ingresso vuoti (dopo l'avvio)
    uint64_t mEmptyRun = 0;                 // solo thread USB
    std::atomic<int> mHoleN{0};
    HoleEvent mHoles[kHoleLog];
    int mCapUrbsSeen = 0;                   // solo thread USB: URB d'ingresso tornati fino ai primi frame
    bool mFirstUrbLogged = false;           // solo thread USB
    // primo URB d'ingresso (stato e byte dei primi pacchetti) e URB fino ai primi frame: li scrive il thread USB, il registro
    // lo fa start() dal thread di controllo (niente log né allocazioni nel thread USB)
    static constexpr int kFirstUrbShown = 8;
    int mFirstUrbPackets = 0;
    int32_t mFirstUrbStatus[kFirstUrbShown] = {};
    uint32_t mFirstUrbBytes[kFirstUrbShown] = {};
    std::atomic<bool> mFirstUrbReady{false};
    std::atomic<int> mFirstFramesUrbs{0};
    void logFirstUrb();
};

} // namespace usbaudio

package org.nama2.android

/**
 * Ponte JNI verso il motore audio C++ (libnamplayer.so).
 * Tutte le funzioni sono thread-safe; start/stop/load possono bloccare per qualche centinaio
 * di ms e vanno chiamate fuori dal main thread (coroutine su Dispatchers.Default/IO).
 */
/** La coda unica dei comandi al motore (che è unico per il processo): vedi [EngineQueue]. I risultati tornano sul thread principale. */
object EngineCommands {
    val queue: EngineQueue by lazy {
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        EngineQueue(deliver = { main.post(it) })
    }
}

object NativeEngine {
    /** Inizio dell'errore di nativeStart quando il sistema audio di Android non risponde con la scheda USB scelta. */
    const val SYSTEM_TAG = "[SISTEMA-AUDIO]"
    /** Inizio del messaggio «motore occupato» (busyMessage() in AudioEngine.cpp): non è un errore della scheda. */
    const val BUSY_PREFIX = "Il motore audio è ancora bloccato"

    init {
        System.loadLibrary("namplayer")
    }

    /** Ritorna "" se ok, altrimenti un messaggio d'errore. */
    external fun nativeStart(
        inputDeviceId: Int,
        outputDeviceId: Int,
        inputDeviceType: Int,      // AudioDeviceInfo.TYPE_* (0 = sconosciuto): politica MMAP di Android 16
        outputDeviceType: Int,
        sampleRate: Int,
        inputChannelCount: Int,    // 1..8
        inputChannel: Int,         // 0 = IN1 ... 7 = IN8
        bufferBursts: Int,         // > 0 fisso, 0 = automatico
        autoStartBursts: Int,      // automatico: burst iniziali appresi (0 = predefinito)
        firstAttempt: Int,         // modo d'avvio da provare per primo (-1 = ordine solito)
        initialMargin: Int,        // margine d'ingresso appreso in frame (-1 = predefinito)
        fixedRate: Boolean,        // true: frequenza scelta dall'utente, il motore la tiene anche se la scheda lavora a
                                   // un'altra (converte lui); false: il motore segue la frequenza vera della scheda
    ): String

    // ---------------- scheda USB col driver dell'app (cpp/usbaudio) ----------------
    /**
     * Prende la scheda: fd e descrittori di UsbDeviceConnection (la connessione resta aperta finché serve). [hostDevice]:
     * id dell'altoparlante del telefono, dove il driver apre lo stream silenzioso che gli presta il thread in tempo reale
     * (0 = lo sceglie Android, cioè la scheda USB stessa: da evitare). "" se ok.
     */
    external fun nativeUsbOpen(fd: Int, descriptors: ByteArray, hostDevice: Int): String
    /** Ferma il motore se usa la scheda e la restituisce ad Android. */
    external fun nativeUsbClose()
    /** {"open":true,"rates":[...],"inChannels":20,"outChannels":20,"describe":"..."} oppure {"open":false}. */
    external fun nativeUsbInfo(): String
    /** Stato del driver a parole ("" se nessuna scheda aperta). */
    external fun nativeUsbStatus(): String
    /**
     * Sessione del driver appena finita, in una riga per il registro salvato (durata, coda, interruzioni, pause, perché si è
     * fermata): dopo [nativeStop] e prima di [nativeUsbClose], una volta sola per sessione ("" se già data o se non c'è).
     */
    external fun nativeUsbSession(): String
    /**
     * Avvio sulla scheda aperta: frequenza, canale della chitarra (0 = IN1), audio per URB (µs), URB in coda. [keepQueue]: se
     * nella sessione prima il driver ha allungato la coda da solo (interruzioni del flusso) si riparte da quella lunghezza;
     * false dopo una scelta dell'utente. "" se ok.
     */
    external fun nativeStartUsb(sampleRate: Int, inputChannel: Int, urbMicros: Int, urbCount: Int, keepQueue: Boolean): String

    /** Picchi di ogni canale d'ingresso dall'ultima lettura (la lettura azzera), fino a 8 canali. */
    external fun nativeGetChannelPeaks(out: FloatArray)

    external fun nativeStop()

    /** Registro di diagnosi del motore (aperture/avvii/arresti degli stream, errori), con l'ora. */
    external fun nativeDiagLog(): String
    /** Controllo del segnale della sessione: salti al minuto in ingresso, nel motore e verso la scheda, CPU ("" se mai acceso). */
    external fun nativeSignalText(): String
    /** Operazione del motore in corso e da quanto, "" se nessuna (senza lock: risponde anche se il motore è bloccato). */
    external fun nativeDiagStage(): String
    /** Aggiunge una riga dell'app al registro del motore (un'unica sequenza di eventi). */
    external fun nativeDiagNote(text: String)
    /** Scatola nera (§7z46): cartella dei file, uno per sessione audio. Il motore ci scrive da solo mentre è acceso. */
    external fun nativeBlackBoxDir(dir: String)
    /** Aggiunge una riga dell'app, con l'istante, alla sessione in corso (niente se il motore è spento). Non dal thread audio. */
    external fun nativeBlackBoxNote(text: String)
    external fun nativeSetParam(id: Int, value: Float)

    /** Ordine dei blocchi della pedalboard: permutazione di [Block] ([Block.COUNT] valori). false se non valido. */
    external fun nativeSetChainOrder(order: IntArray): Boolean

    /** Split (7z31): la fila di [Block.TOPO_SIZE] voci: i blocchi dei due esemplari ([Block.ALL]) e i segnaposti
     *  [Block.MARK_SPLIT], [Block.MARK_RIGHT], [Block.MARK_MIX] in quest'ordine. [split] = lato destro e mixer attivi (spento:
     *  suona tutto tranne il lato destro, in fila). Dissolvenza di 5 ms nel motore. false se la fila non è valida. */
    external fun nativeSetChainTopology(items: IntArray, split: Boolean): Boolean

    /** Pad (7z21): comando della logica dei tocchi ([org.nama2.android.pad.PadCmd]), letto dal motore all'inizio del prossimo
     *  blocco. false se la coda del motore è piena. */
    external fun nativePadCommand(cmd: Int): Boolean

    /** Il Pad è sulla Board: il motore ascolta anche a Pad spento (FREEZE congela l'istante appena suonato). Fuori dalla
     *  Board e spento non fa niente: una pressione cattura dalla pressione in poi. */
    external fun nativeSetPadOnBoard(onBoard: Boolean)

    /** Come [nativePadCommand] e [nativeSetPadOnBoard], per l'esemplare [inst] del Pad (0 = primo, 1 = secondo, 7z31). */
    external fun nativePadCommandAt(inst: Int, cmd: Int): Boolean
    external fun nativeSetPadOnBoardAt(inst: Int, onBoard: Boolean)

    /** Contenuto del file .nam (JSON). Ritorna "" se ok, altrimenti l'errore. */
    external fun nativeLoadModel(slot: Int, data: ByteArray): String
    external fun nativeClearModel(slot: Int): Boolean

    /** A2: 0.0 = Lite, 1.0 = Full. Ignorato per i modelli A1 non "slimmable". */
    external fun nativeSetModelSize(slot: Int, size: Float)
    external fun nativeModelInfo(slot: Int): String
    /** Pedale NAM parametrico (.pnam / .nam parametrico): contenuto JSON. "" se ok, altrimenti il motivo. */
    external fun nativeLoadPedal(data: ByteArray): String
    external fun nativeClearPedal(): Boolean
    /** JSON: name, gearType, hasLite, lite, controls[{name,min,max,default,positions[]}] … ("" se vuoto). */
    external fun nativePedalInfo(): String
    /** 0.0 = Lite, 1.0 = Full (solo se il modello ha entrambe le reti). */
    external fun nativeSetPedalSize(size: Float)
    /** Come le quattro qui sopra, per l'esemplare [inst] del pedale NAM parametrico (0 = primo, 1 = secondo, 7z31). */
    external fun nativeLoadPedalAt(inst: Int, data: ByteArray): String
    external fun nativeClearPedalAt(inst: Int): Boolean
    external fun nativePedalInfoAt(inst: Int): String
    external fun nativeSetPedalSizeAt(inst: Int, size: Float)
    external fun nativeSetBufferBursts(bursts: Int)
    /** «Latenza minima»: senza cuscinetto d'ingresso quando si può (rimesso da solo se compaiono buchi). Vale subito. */
    external fun nativeSetMinLatency(on: Boolean)
    /** «Ingresso: nessuno»: il segnale d'ingresso viene scartato (microfono del telefono senza feedback). */
    external fun nativeSetInputOff(off: Boolean)
    /** IR (cabinet) mono dopo il modello: file WAV in memoria. "" se ok, altrimenti il motivo. */
    external fun nativeLoadIr(slot: Int, data: ByteArray): String
    external fun nativeClearIr(slot: Int): Boolean
    external fun nativeIrInfo(slot: Int): String
    /** Rifà le IR caricate la cui lunghezza non è quella del selettore (Param.IR_LEN_IDS). Solo dalla coda dei comandi. true = cambiata almeno una. */
    external fun nativeApplyIrLengths(): Boolean
    /** Scheda USB scelta in ingresso/uscita: niente ripiego in silenzio sul telefono, stop se il sistema audio non risponde. */
    external fun nativeSetStrictDevices(input: Boolean, output: Boolean)
    external fun nativeGetStats(out: FloatArray)

    // ---------------- player play-along (vedi cpp/player/BackingPlayer.h) ----------------
    /** Nuovo brano alla frequenza del file: sostituisce il precedente (in pausa, posizione 0). */
    external fun nativePlayerBegin(sourceRate: Int)
    /** PCM 16 bit stereo interleaved. false = superata la durata massima (20 minuti). */
    external fun nativePlayerAppend(pcm: ShortArray, frames: Int): Boolean
    external fun nativePlayerFinish()
    external fun nativePlayerClear()
    external fun nativePlayerSetPlaying(play: Boolean)
    external fun nativePlayerSeek(seconds: Double)
    external fun nativePlayerSetLoop(a: Double, b: Double, enabled: Boolean)
    /** Semitoni (anche frazionari: i centesimi sono semitoni/100), -12..+12. */
    external fun nativePlayerSetPitch(semitones: Float)
    /** 0.5..1.5 (1 = originale). Pitch 0 e velocità 1 = nessuno stretch, CPU minima. */
    external fun nativePlayerSetSpeed(speed: Float)
    external fun nativePlayerSetVolume(db: Float)
    external fun nativePlayerGetState(out: DoubleArray)

    // ---------------- analisi del brano: BPM, battiti, tonalità, accordatura (vedi cpp/player/TrackAnalyzer.h) ----------------
    /** Nuova analisi alla frequenza del file (scarta quella in corso). Dal thread di decodifica. */
    external fun nativeAnalyzerBegin(sourceRate: Int)
    /** Lo stesso PCM 16 bit stereo della decodifica. */
    external fun nativeAnalyzerAppend(pcm: ShortArray, frames: Int)
    /** Risultato (indici in [AnalysisField], poi i battiti in secondi); null = nessuna analisi in corso. Mai dal thread principale. */
    external fun nativeAnalyzerFinish(): DoubleArray?
    /** Annulla l'analisi in corso e ne libera la memoria. */
    external fun nativeAnalyzerCancel()

    // ---------------- accordatore (vedi cpp/tuner/Tuner.h) ----------------
    /** Avvia/ferma l'analisi (thread dedicato, nessun costo quando chiuso). L'audio deve essere attivo. */
    external fun nativeTunerSetEnabled(on: Boolean)
    /** Lettura cromatica e diagnosi (indici in [TunerField]); il La4 di riferimento si applica in Kotlin. */
    external fun nativeTunerGetState(out: FloatArray)
    /** Registra l'ingresso dell'accordatore per [seconds] secondi (diagnosi); lo stato è in TunerField.D_RECORD. */
    external fun nativeTunerStartRecording(seconds: Float)
    /** La registrazione completata (campioni alla frequenza D_SAMPLE_RATE), oppure null se non è pronta. */
    external fun nativeTunerTakeRecording(): FloatArray?
    /** Silenzia l'uscita (chitarra e base) con dissolvenza di 10 ms. */
    external fun nativeSetOutputMuted(muted: Boolean)
    /**
     * Hold del delay (7z20): l'ultimo giro del delay gira all'infinito con l'ingresso chiuso. [elastic] = durante l'hold il tempo
     * resta vivo e il loop si piega come un nastro (altrimenti il tempo nuovo vale dal rilascio). Lock-free. Lo stato vero
     * torna in [Stat.DELAY_HOLD].
     */
    external fun nativeSetDelayHold(on: Boolean, elastic: Boolean)
    /** Come [nativeSetDelayHold], per l'esemplare [inst] del Delay (0 = primo, 1 = secondo: stato in [Stat.DELAY_HOLD2]). */
    external fun nativeSetDelayHoldAt(inst: Int, on: Boolean, elastic: Boolean)

    // ---- registrazione (pagina Rec) ----
    /** Percorsi vuoti = traccia non registrata; [waitSession] = parte quando la sessione avanza. "" se ok. */
    external fun nativeRecStart(diPath: String, wetPath: String, basePath: String, waitSession: Boolean): String
    /**
     * Un giro del loop (§7z38): [source] 1 = loop della sessione ([passFrames] = B - A), 2 = loop del Player (alla fine del
     * primo giro la sessione prende il suo posto); [tailFrames] = ritardo della chitarra; [continuous] = overdub continuo
     * (ogni ritorno ad A apre un giro nuovo, fino allo stop). "" se ok.
     */
    external fun nativeRecStartLoop(
        diPath: String, wetPath: String, basePath: String, source: Int, passFrames: Long, tailFrames: Long, continuous: Boolean,
    ): String
    /** Giri iniziati: inizio nel file, orologio della sessione su A, picchi (DI e chitarra alternati). Ritorna quanti. */
    external fun nativeRecPasses(bounds: LongArray, clocks: LongArray, peaks: FloatArray): Int
    /**
     * out (10): frame registrati, frame d'inizio nella sessione, frame persi, errore di scrittura, picco della base, frame
     * della base, frame prima di A, lunghezza del giro, orologio su A, giro completo.
     */
    external fun nativeRecStop(out: DoubleArray)
    external fun nativeRecGetState(out: DoubleArray)
    /** {"rate","tracks":[{"path","start","latency","gain","mute","reamp","growing","expect","activeFrom","from","to"}]}; "" se ok. */
    external fun nativeSessionSetLayout(json: String): String
    external fun nativeSessionClear()
    external fun nativeSessionSetPlaying(play: Boolean)
    external fun nativeSessionSeek(frame: Long)
    external fun nativeSessionSetTrack(index: Int, gain: Float, mute: Boolean)
    external fun nativeSessionSetReamp(index: Int)
    /**
     * Metronomo (§7z39): acceso, tempo libero (BPM), battiti per battuta, accento, volume 0..1, suono (0 clic, 1 legno,
     * 2 charleston), [follow] = sui battiti del brano o della sessione che suonano.
     */
    external fun nativeMetronome(on: Boolean, bpm: Double, meter: Int, accent: Boolean, volume: Float, sound: Int, follow: Boolean)

    // ---- loop station (§7z43) ----
    /** Pagina della loop station aperta: la storia dell'ingresso gira e i primi 10 s del giro sono pronti. */
    external fun nativeLoopStationOpen(open: Boolean)
    /**
     * Impostazioni: [mode] 0 overdub, 1 un giro, 2 sostituisci; metronomo, BPM, battiti per battuta, battuta di conteggio,
     * clic anche sul loop, latenza andata e ritorno (frame), volume del loop; clic con volume, suono e accento del metronomo.
     */
    external fun nativeLoopStationSettings(
        mode: Int, metronome: Boolean, bpm: Double, meter: Int, countIn: Boolean, clickOnLoop: Boolean, latency: Long, level: Float,
        clickVolume: Float, clickSound: Int, clickAccent: Boolean,
    )
    /** Comando [LoopCmd] con l'istante dell'evento ([System.nanoTime], 0 = adesso). */
    external fun nativeLoopStationCommand(cmd: Int, eventNanos: Long)
    /** Stato: indici in [LoopStat]. */
    external fun nativeLoopStationState(out: DoubleArray)
    /** Il loop come si sente in un WAV float stereo; "" se salvato. */
    external fun nativeLoopStationSave(path: String): String
    /** Pagina chiusa e loop vuoto: libera la memoria. */
    external fun nativeLoopStationRelease()
    /** Il metronomo libero alla partenza dell'ultima registrazione libera: valido, prossimo battito (frame), numero, periodo, battiti per battuta. */
    external fun nativeRecMetronome(out: DoubleArray)
    /** Battiti del brano nel Player (secondi del brano) per il metronomo; vuoto = nessuno. */
    external fun nativePlayerSetBeats(beats: DoubleArray, downbeat: Int, meter: Int)
    /** Battiti della sessione (secondi di sessione) per il metronomo; vuoto = nessuno. */
    external fun nativeSessionSetBeats(beats: DoubleArray, downbeat: Int, meter: Int)
    /** Loop A-B della sessione in frame (§7z38). */
    external fun nativeSessionSetLoop(a: Long, b: Long, on: Boolean)
    external fun nativeSessionGetState(out: DoubleArray)
    external fun nativeLatencyProbeStart()
    external fun nativeLatencyProbeCancel()
    /** out (4): stato (0 fermo, 1 in corso, 2 fatto, 3 non riuscito), ritardo in frame, clic ricevuti, dispersione. */
    external fun nativeLatencyProbeState(out: DoubleArray)
    /** Esportazione: bloccante, da un thread in background. "" se ok, "annullato" se interrotta. */
    external fun nativeRender(job: String): String
    external fun nativeRenderProgress(): Float
    external fun nativeRenderCancel()
    external fun nativeWavPeaks(path: String, bucketFrames: Int): FloatArray?
    /** Picchi (primi n) e valori efficaci (altri n) ogni [bucketFrames] frame del tratto [from, to) (to < 0 = fino alla fine). */
    external fun nativeWavLevels(path: String, bucketFrames: Int, from: Long, to: Long): FloatArray?
    /** Tempo, battiti, tonalità e accordatura di un WAV (vedi [AnalysisField]); null se non leggibile. */
    external fun nativeAnalyzeWav(path: String): DoubleArray?
    external fun nativeWavRepair(path: String): Long
    external fun nativeEngineRate(): Int
}

/** Indici di [NativeEngine.nativeRecGetState] (vedi RecorderStateIndex in rec/Recorder.h). */
object RecStat {
    const val ARMED = 0
    const val STARTED = 1
    const val FRAMES = 2
    const val START_FRAME = 3
    const val DI_PEAK = 4
    const val WET_PEAK = 5
    const val BASE_PEAK = 6
    const val OVERFLOW = 7
    const val WRITE_ERROR = 8
    const val START_MICROS = 9
    const val LOOP_SOURCE = 10
    const val PASS_DONE = 11
    const val PRE_FRAMES = 12
    const val PASS_FRAMES = 13
    const val START_CLOCK = 14
    const val HANDOFF = 15
    const val BASE_FRAMES = 16
    const val COUNT = 17
}

/** Indici di [NativeEngine.nativeLoopStationState] (vedi LoopStationStateIndex in engine/LoopStation.h). */
object LoopStat {
    const val STATE = 0
    const val LENGTH = 1
    const val POSITION = 2
    const val RATE = 3
    const val LAYERS = 4
    const val UNDO = 5
    const val RECORDING = 6
    const val COUNT_IN = 7
    const val CLOSING = 8
    const val BARS = 9
    const val BPM = 10
    const val METER = 11
    const val BEAT = 12
    const val MEMORY_MB = 13
    const val FLAGS = 14
    const val IN_PEAK = 15
    const val OUT_PEAK = 16
    const val MAX_FRAMES = 17
    const val LAYER_FRAMES = 18
    const val CLICKING = 19
    const val COUNT = 20
}

/** Comandi della loop station: DEVONO coincidere con engine::LoopStation::Cmd. */
object LoopCmd {
    const val REC_PLAY = 1
    const val STOP = 2
    const val CLEAR = 3
    const val UNDO = 4
    const val UNDO_HOLD = 5
    const val FINISH = 6
    /** Looper a 1 switch, doppio tocco (§7z47): scarta l'overdub aperto dal primo tocco, poi ferma. */
    const val STOP_DISCARD = 7
}

/** Indici di [NativeEngine.nativeSessionGetState] (vedi SessionStateIndex in rec/SessionPlayer.h). */
object SessionStat {
    const val POSITION = 0
    const val LENGTH = 1
    const val PLAYING = 2
    const val BUFFERING = 3
    const val UNDERRUNS = 4
    const val TRACKS = 5
    const val RATE_MISMATCH = 6
    const val LOOPS = 7
    const val CLOCK = 8
    const val COUNT = 9
}

/** Indice dell'IR libera nelle funzioni sulle IR (0 e 1 sono quelle dopo i modelli): engine::EffectChain::kIrFxSlot. */
const val IR_FX_SLOT = 2
/** IR del secondo esemplare del pedale IR (split, 7z31). */
const val IR_FX2_SLOT = 3

/** Il pedale NAM parametrico (blocco Block.PNAM) è lo "slot" 3 nelle funzioni di caricamento, libreria e TONE3000. */
const val PNAM_FX_SLOT = 3
/** Il secondo esemplare del pedale NAM parametrico (split, 7z31) nelle stesse funzioni. */
const val PNAM_FX2_SLOT = 4

/** Blocchi della pedalboard: DEVONO coincidere con engine::Block in Params.h (verificato da check_params.py). */
object Block {
    const val GATE = 0
    const val COMP = 1
    const val BOOST = 2
    const val DRIVE = 3
    const val NAM1 = 4
    const val NAM2 = 5
    const val EQ = 6
    const val CHORUS = 7
    const val PHASER = 8
    const val DELAY = 9
    const val REVERB = 10
    const val IR = 11                  // IR libera: aggiunta in coda (gli ordini salvati prima hanno 11 blocchi)
    const val PNAM = 12                // pedale NAM parametrico: in coda (gli ordini salvati prima hanno 12 blocchi)
    const val TREMOLO = 13             // tremolo: aggiunto in coda (gli ordini salvati prima hanno 11, 12 o 13 blocchi)
    const val WAH = 14                 // wah automatico: nuovo, in testa alla catena (davanti ai saturatori)
    const val PITCH = 15               // pitch shifter / octaver: nuovo, davanti ai saturatori
    const val ROTARY = 16              // altoparlante rotante (Leslie): in fondo alla catena
    const val PAD = 17                 // pad (freeze alla Deep Freeze, 7z21): dopo gli ampli, prima delle modulazioni
    const val COUNT = 18               // blocchi del primo esemplare (ordini salvati prima dello split: permutazioni di questi)

    // ---- split (7z31): secondi esemplari degli effetti e segnaposti della fila (come in Params.h) ----
    /** Effetti con un secondo esemplare, nell'ordine dei blocchi 2 (kFxKinds): il secondo di FX_KINDS[i] è [B2_BASE] + i. */
    val FX_KINDS: List<Int> = listOf(GATE, COMP, BOOST, DRIVE, EQ, CHORUS, PHASER, DELAY, REVERB, IR, PNAM, TREMOLO, WAH, PITCH, ROTARY, PAD)
    const val B2_BASE = 18             // kBlk2Base: primo blocco del secondo esemplare
    const val ALL = 34                 // kNumBlocksAll: blocchi dei due esemplari
    const val MARK_SPLIT = 40          // segnaposto dello split: prima = comune, dopo = lato sinistro
    const val MARK_RIGHT = 41          // inizio del lato destro
    const val MARK_MIX = 42            // mixer: dopo = comune ai due lati
    const val TOPO_SIZE = 37           // voci della fila: ALL + 3 segnaposti
    /** Tipo di effetto del blocco b (il blocco del primo esemplare). */
    fun kindOf(b: Int): Int = if (b in B2_BASE until ALL) FX_KINDS[b - B2_BASE] else b
    /** Esemplare del blocco b: 0 primo, 1 secondo. */
    fun instOf(b: Int): Int = if (b in B2_BASE until ALL) 1 else 0
    /** Blocco del secondo esemplare dell'effetto kind (−1 se non ne ha: NAM 1, NAM 2). */
    fun secondOf(kind: Int): Int = FX_KINDS.indexOf(kind).let { if (it < 0) -1 else B2_BASE + it }

    /**
     * Ordine predefinito (dal 2/12, l'impostazione di partenza scelta dall'autore): Gate Pitch Boost Comp Wah Drive Pedale-NAM
     * NAM1 EQ NAM2 Pad Phaser Chorus Tremolo Delay Riverbero Rotary IR. Vale per l'app appena installata, per i suoni di serie e
     * per «Ordine predefinito» nella vista Setup; chi ha già un ordine salvato lo tiene. Con l'EQ fra i due NAM, NAM 1 e
     * NAM 2 non sono affiancati: serie/parallelo compare quando li si mette vicini. Il Pad sta dopo gli ampli e prima delle
     * modulazioni: congela il suono dell'ampli, e chorus, delay e riverbero lo animano.
     * Gli indici dei blocchi (le costanti sopra) non cambiano mai: solo la posizione predefinita.
     */
    val DEFAULT_ORDER: List<Int> = listOf(GATE, PITCH, BOOST, COMP, WAH, DRIVE, PNAM, NAM1, EQ, NAM2, PAD, PHASER, CHORUS, TREMOLO, DELAY, REVERB, ROTARY, IR)

    /**
     * Ordine predefinito fino all'1/12 (Gate Comp Wah Pitch Boost Drive NAM1 NAM2 EQ Chorus Phaser Delay Riverbero IR
     * Pedale-NAM Tremolo Rotary). Serve solo ad aggiornare gli ordini salvati dalle versioni vecchie ([upgrade]): ogni blocco
     * che allora mancava va dopo quello che lo precedeva qui, come è sempre successo.
     */
    private val UPGRADE_ORDER: List<Int> = listOf(GATE, COMP, WAH, PITCH, BOOST, DRIVE, NAM1, NAM2, EQ, CHORUS, PHASER, DELAY, REVERB, IR, PNAM, TREMOLO, ROTARY)

    /** Blocchi che un ordine salvato prima di loro riceve in fondo alla catena (non dopo il loro predecessore). */
    private val ADDED_AT_END = setOf(ROTARY)

    /** Blocchi che un ordine salvato prima di loro riceve subito dopo l'ultimo ampli (NAM 1 o NAM 2, il più avanti). */
    private val ADDED_AFTER_AMPS = setOf(PAD)

    fun isNam(b: Int) = b == NAM1 || b == NAM2

    /** true se [order] è una permutazione valida di tutti i blocchi. */
    fun isValid(order: List<Int>) = order.size == COUNT && order.toSet() == (0 until COUNT).toSet()

    /**
     * Ordine salvato → ordine valido. Gli ordini delle versioni precedenti hanno 11 blocchi (senza IR libera), 12 (senza
     * tremolo), 13 (senza wah e pitch), 16 (senza rotary) o 17 (senza pad): ogni blocco mancante si inserisce subito dopo
     * quello che lo precedeva nell'ordine predefinito di allora ([UPGRADE_ORDER]; spento, quindi il suono non cambia: Wah e
     * Pitch finiscono dopo il compressore, davanti ai saturatori, IR e tremolo in coda), il Rotary in fondo alla catena
     * dovunque sia il tremolo, il Pad subito dopo l'ultimo ampli. null se non è un ordine riconoscibile.
     */
    fun upgrade(order: List<Int>): List<Int>? {
        if (isValid(order)) return order
        if (order.size !in 11 until COUNT || order.toSet() != (0 until order.size).toSet()) return null
        val result = order.toMutableList()
        for (b in order.size until COUNT) {
            if (b in ADDED_AT_END) { result.add(b); continue }
            if (b in ADDED_AFTER_AMPS) {
                val at = maxOf(result.indexOf(NAM1), result.indexOf(NAM2))
                result.add(if (at >= 0) at + 1 else result.size, b)
                continue
            }
            val pred = UPGRADE_ORDER[UPGRADE_ORDER.indexOf(b) - 1]
            val at = result.indexOf(pred)
            result.add(if (at >= 0) at + 1 else result.size, b)
        }
        return result
    }
}

/** Indici di [NativeEngine.nativeTunerGetState] (vedi TunerField e TunerDiagField in Tuner.h). */
object TunerField {
    const val MONO_ACTIVE = 0
    const val MONO_FREQ = 1
    const val MONO_CONFIDENCE = 2
    const val MONO_AGE = 3
    const val LEVEL_DB = 4
    const val DIAG_BASE = 5
    const val D_ANALYSES = 0
    const val D_BUFFER_SEC = 1
    const val D_SAMPLE_RATE = 2
    const val D_ANALYSIS_MS = 3
    const val D_RECORD = 4          // -1 nessuna registrazione, 0..1 in corso, 1 pronta
    const val D_COUNT = 5
    const val COUNT = DIAG_BASE + D_COUNT
}

/** Indici dell'array di [NativeEngine.nativePlayerGetState] (vedi PlayerStateIndex in BackingPlayer.h). */
object PlayerStat {
    const val POSITION = 0      // s
    const val DURATION = 1      // s decodificati (o totali se COMPLETE)
    const val PLAYING = 2
    const val COMPLETE = 3
    const val SOURCE_RATE = 4
    const val STRETCH = 5
    const val AT_END = 6
    const val BUFFERING = 7
    const val LOADED = 8
    const val LOOP_COUNT = 9    // giri del loop A-B completati (cresce a ogni ritorno da B ad A)
    const val COUNT = 10
}

/** Indici dell'array di [NativeEngine.nativeAnalyzerFinish] (vedi AnalysisIndex in TrackAnalyzer.h); dopo HEADER i battiti. */
object AnalysisField {
    const val OK = 0
    const val SECONDS = 1
    const val BPM = 2
    const val BPM_CONFIDENCE = 3
    const val DOWNBEAT4 = 4
    const val DOWNBEAT3 = 5
    const val KEY_TONIC = 6
    const val KEY_MINOR = 7
    const val KEY_CONFIDENCE = 8
    const val ALT_TONIC = 9
    const val ALT_MINOR = 10
    const val TUNING_CENTS = 11
    const val TUNING_CONFIDENCE = 12
    const val BEAT_COUNT = 13
    const val HEADER = 14
}

/** Indici dell'array restituito da [NativeEngine.nativeGetStats] (vedi AudioEngine.h). */
/** Stato della sessione ADPF (Stat.ADPF) in parole brevi. */
fun adpfText(code: Int): String = when {
    code == 1 -> "attivo"
    code == 0 -> T.s(R.string.not_open)
    else -> T.s(R.string.unavailable_0, code)
}

object Stat {
    const val STATE = 0            // 0 fermo, 1 attivo, 2 disconnesso
    const val SAMPLE_RATE = 1
    const val FRAMES_PER_BURST = 2
    const val BUFFER_FRAMES = 3
    const val LATENCY_MS = 4
    const val CPU_LOAD = 5
    const val XRUNS = 6
    const val INPUT_PEAK = 7
    const val OUTPUT_PEAK = 8
    const val GATE_OPEN = 9
    const val INPUT_UNDERRUNS = 10
    const val EXCLUSIVE = 11
    const val INPUT_CHANNELS = 12
    const val COMP_GR = 13         // riduzione di guadagno del compressore (dB)
    const val PLAYER_PEAK = 14     // picco della base del player
    const val BRIDGE_MARGIN = 15   // margine del ponte d'ingresso (frame) sopra la scorta minima misurata
    const val ADPF = 16            // sessione ADPF: 1 attiva, 0 non tentata, < 0 errore
    const val INPUT_BURST = 17
    const val BRIDGE_STATE = 18    // 0 avvio/prova, 1 copia identica, 2 correzione di velocità
    const val BRIDGE_DRIFT = 19    // deriva stimata fra ingresso e uscita (ppm)
    const val BRIDGE_DRIFT_SOURCE = 20 // 0 nessuna, 1 conteggio dei frame, 2 timestamp
    const val BRIDGE_DELAY = 21    // ritardo medio del ponte (frame)
    const val BRIDGE_SPLICES = 22
    const val INPUT_ZERO_MS = 23   // ms consecutivi di zero digitale sul canale della chitarra
    const val INPUT_SIGNAL = 24    // 1 se è arrivato almeno un campione diverso da zero
    const val INPUT_FLOW = 25      // % dei frame d'ingresso arrivati rispetto all'uscita
    const val INPUT_CHANNEL_USED = 26
    const val ATTEMPT = 27         // modo d'avvio riuscito (indice + 1; 0 = nessuno)
    const val MMAP_OUT = 28
    const val MMAP_IN = 29
    const val BUFFER_AUTO = 30
    const val BUFFER_RAISES = 31
    const val OUT_LATENCY_MS = 32  // -1 = non disponibile
    const val IN_LATENCY_MS = 33
    const val MMAP_POLICY_OUT = 34 // Android 16: -1 sconosciuta, 0 non specificata, 1 mai, 2 auto, 3 sempre
    const val MMAP_POLICY_IN = 35
    const val START_SYSTEM_EVENTS = 36
    const val OUT_STREAM_RATE = 37 // frequenza dello stream d'uscita = della scheda (il motore converte se diversa)
    const val IN_STREAM_RATE = 38
    const val OUT_HW_RATE = 39     // frequenza dell'hardware secondo Android (14+), 0 se non la dice
    const val IN_HW_RATE = 40
    const val USB_DIRECT = 41      // 1 = scheda USB col driver dell'app (niente Oboe)
    const val USB_REALTIME = 42    // 1 = thread USB in tempo reale
    const val USB_PAUSES = 43      // pause del thread USB che hanno quasi vuotato la coda
    const val USB_MAX_PAUSE_MS = 44
    const val USB_START_ERRNO = 45 // errno con cui il controller USB ha rifiutato l'ultimo avvio col driver dell'app (28 = ENOSPC, 18 = EXDEV)
    const val DELAY_HOLD = 46      // hold del delay: 0 spento, 1 attivo, 2 in rilascio, 3 rifiutato (niente da tenere)
    const val PAD_LAYERS = 47      // Pad: strati che suonano (senza quelli che stanno sfumando)
    const val PAD_FLAGS = 48       // Pad: bit di org.nama2.android.pad.PadFlag (cattura, congelato, tenuta, ascolto)
    const val DELAY_HOLD2 = 49     // split (7z31): gli stessi tre per il secondo esemplare di Delay e Pad
    const val PAD_LAYERS2 = 50
    const val PAD_FLAGS2 = 51
    const val USB_INTERRUPTIONS = 52 // driver USB dell'app: volte in cui il flusso sul bus si è interrotto (§7z45)
    const val USB_LONGEST_GAP_MS = 53 // la più lunga (ms)
    const val USB_REALIGNS = 54    // riallineamenti della scheda dopo un'interruzione
    const val USB_REALIGN_MS = 55  // durata dell'ultimo (ms senza audio)
    const val USB_QUEUE_MS = 56    // coda degli URB adesso: il driver la allunga da solo dopo un'interruzione
    const val USB_QUEUE_START_MS = 57 // coda all'avvio
    const val USB_PATH_FRAMES = 58 // coda + scorta (frame): la parte della latenza che il driver cambia da solo
    const val USB_UNPLUGGED = 59   // stato 2 perché la scheda non c'è più (0 = si è fermato il flusso, la scheda è ancora collegata)
    const val COUNT = 60
}

/**
 * ID parametri: DEVONO coincidere con l'enum in cpp/engine/Params.h.
 * I nuovi parametri vanno sempre aggiunti in fondo (le impostazioni salvate usano l'indice).
 * La coerenza con il C++ è verificata da tests/check_params.py (anche in CI).
 */
object Param {
    const val INPUT_GAIN_DB = 0
    const val GATE_ON = 1
    const val GATE_THRESHOLD_DB = 2
    const val GATE_RELEASE_MS = 3
    const val AMP1_ON = 4
    const val AMP1_IN_DB = 5
    const val AMP1_OUT_DB = 6
    const val AMP2_ON = 7
    const val AMP2_IN_DB = 8
    const val AMP2_OUT_DB = 9
    const val AMP_NORMALIZE = 10
    const val EQ_ON = 11
    const val EQ_BASS_DB = 12
    const val EQ_MID_DB = 13
    const val EQ_MID_HZ = 14
    const val EQ_TREBLE_DB = 15
    const val DELAY_ON = 16
    const val DELAY_TIME_MS = 17
    const val DELAY_FEEDBACK = 18
    const val DELAY_MIX = 19
    const val REVERB_ON = 20
    const val REVERB_SIZE = 21
    const val REVERB_DAMP = 22
    const val REVERB_MIX = 23
    const val MASTER_DB = 24
    const val COMP_ON = 25
    const val COMP_MODE = 26
    const val COMP_SUSTAIN = 27
    const val COMP_LEVEL_DB = 28
    const val COMP_THRESHOLD_DB = 29
    const val COMP_RATIO = 30
    const val COMP_ATTACK_MS = 31
    const val COMP_RELEASE_MS = 32
    const val COMP_KNEE_DB = 33
    const val COMP_MAKEUP_DB = 34
    const val COMP_MIX = 35
    const val COMP_SC_HPF_HZ = 36
    const val BOOST_ON = 37
    const val BOOST_TYPE = 38
    const val BOOST_GAIN_DB = 39
    const val DRIVE_ON = 40
    const val DRIVE_TYPE = 41
    const val DRIVE_GAIN = 42
    const val DRIVE_TONE = 43
    const val DRIVE_LEVEL_DB = 44
    const val DRIVE_MIX = 45
    const val CHORUS_ON = 46
    const val CHORUS_MODE = 47
    const val CHORUS_RATE_HZ = 48
    const val CHORUS_DEPTH = 49
    const val CHORUS_MIX = 50
    const val PHASER_ON = 51
    const val PHASER_STAGES = 52
    const val PHASER_RATE_HZ = 53
    const val PHASER_DEPTH = 54
    const val PHASER_FEEDBACK = 55
    const val PHASER_MIX = 56
    const val DELAY_MODEL = 57
    const val DELAY_TONE = 58
    const val DELAY_MOD = 59
    const val DELAY_PING_PONG = 60
    const val DELAY_MULTI = 61
    const val DELAY_PATTERN = 62
    const val DELAY_SHIMMER = 63
    const val DELAY_SUBDIV = 64     // solo UI
    const val DELAY_BPM = 65        // solo UI
    const val REVERB_TYPE = 66
    const val REVERB_DECAY = 67
    const val REVERB_PREDELAY_MS = 68
    const val REVERB_SHIMMER = 69
    const val DELAY_BLEND = 70      // 0 solo chitarra · 0,5 com'era · 1 solo effetto
    const val REVERB_BLEND = 71
    const val AMP_ROUTING = 72          // NAM affiancati: 0 serie, 1 parallelo
    const val AMP_SERIAL_BLEND = 73     // non più regolabile: sempre 1 (primo → secondo)
    const val AMP_PARALLEL_BLEND = 74   // 0 solo il primo · 0,5 entrambi · 1 solo il secondo
    const val AMP1_IR_ON = 75           // IR (cabinet) dopo il modello 1: acceso (conta solo se caricata)
    const val AMP1_IR_DB = 76           // livello dell'IR
    const val AMP2_IR_ON = 77
    const val AMP2_IR_DB = 78
    const val IR_FX_ON = 79             // IR libera (pedale IR spostabile): acceso (conta solo se caricata)
    const val IR_FX_MIX = 80            // 0 solo il segnale originale · 1 solo IR
    const val IR_FX_LEVEL_DB = 81       // livello dell'IR prima del mix
    const val DELAY_DUCK = 82           // ducking: 0 spento · 1 ripetizioni abbassate di 36 dB mentre si suona
    const val DELAY_DUCK_RELEASE = 83   // ms: dopo l'ultima nota, tempo perché le ripetizioni tornino (entro 3 dB)
    // ---- NAM parametrici (.pnam) ----
    const val PNAM_FX_ON = 84           // pedale libero (blocco Block.PNAM): acceso
    const val PNAM_FX_IN_DB = 85
    const val PNAM_FX_OUT_DB = 86
    // 12 valori grezzi per istanza (unità del modello: 0–10, indice di posizione…): amp 1, amp 2, pedale libero
    const val PNAM_AMP1_C0 = 87
    const val PNAM_AMP1_C1 = 88
    const val PNAM_AMP1_C2 = 89
    const val PNAM_AMP1_C3 = 90
    const val PNAM_AMP1_C4 = 91
    const val PNAM_AMP1_C5 = 92
    const val PNAM_AMP1_C6 = 93
    const val PNAM_AMP1_C7 = 94
    const val PNAM_AMP1_C8 = 95
    const val PNAM_AMP1_C9 = 96
    const val PNAM_AMP1_C10 = 97
    const val PNAM_AMP1_C11 = 98
    const val PNAM_AMP2_C0 = 99
    const val PNAM_AMP2_C1 = 100
    const val PNAM_AMP2_C2 = 101
    const val PNAM_AMP2_C3 = 102
    const val PNAM_AMP2_C4 = 103
    const val PNAM_AMP2_C5 = 104
    const val PNAM_AMP2_C6 = 105
    const val PNAM_AMP2_C7 = 106
    const val PNAM_AMP2_C8 = 107
    const val PNAM_AMP2_C9 = 108
    const val PNAM_AMP2_C10 = 109
    const val PNAM_AMP2_C11 = 110
    const val PNAM_FX_C0 = 111
    const val PNAM_FX_C1 = 112
    const val PNAM_FX_C2 = 113
    const val PNAM_FX_C3 = 114
    const val PNAM_FX_C4 = 115
    const val PNAM_FX_C5 = 116
    const val PNAM_FX_C6 = 117
    const val PNAM_FX_C7 = 118
    const val PNAM_FX_C8 = 119
    const val PNAM_FX_C9 = 120
    const val PNAM_FX_C10 = 121
    const val PNAM_FX_C11 = 122
    const val PNAM_MAX_CONTROLS = 12
    // tremolo (blocco Block.TREMOLO)
    const val TREMOLO_ON = 123
    const val TREMOLO_MODE = 124         // 0 Classic · 1 Harmonic · 2 Pan
    const val TREMOLO_WAVE = 125         // 0 sine · 1 triangle · 2 soft square · 3 square · 4 slice · 5 ramp up · 6 ramp down
    const val TREMOLO_RATE_HZ = 126
    const val TREMOLO_DEPTH = 127
    const val TREMOLO_SMOOTH = 128       // morbidezza degli spigoli (onde con salti)
    const val TREMOLO_DUTY = 129         // larghezza dell'impulso / simmetria
    const val TREMOLO_STEREO = 130       // sfasamento L/R, 1 = 180°
    // EQ parametrico (modo 1 del blocco EQ)
    const val EQ_MODE = 131              // 0 = 3 bande · 1 = parametrico
    const val EQ_HPF_HZ = 132            // passa-alto, 20 Hz = escluso
    const val EQ_LPF_HZ = 133            // passa-basso, 20 kHz = escluso
    const val EQ_LS_HZ = 134
    const val EQ_LS_DB = 135
    const val EQ_P1_HZ = 136
    const val EQ_P1_DB = 137
    const val EQ_P1_Q = 138
    const val EQ_P2_HZ = 139
    const val EQ_P2_DB = 140
    const val EQ_P2_Q = 141
    const val EQ_HS_HZ = 142
    const val EQ_HS_DB = 143
    const val EQ_LEVEL_DB = 144
    // Pitch shifter / octaver
    const val PITCH_ON = 145
    const val PITCH_MODE = 146          // 0 Poly (banco di filtri) · 1 Octave (OC-3) · 2 Classic (OC-2) · 3 Drive · 4 Shifter
    const val PITCH_DRY = 147
    const val PITCH_M1 = 148            // −1 ottava
    const val PITCH_M2 = 149            // −2 ottave
    const val PITCH_P1 = 150            // +1 ottava (solo Poly)
    const val PITCH_P2 = 151            // +2 ottave (solo Poly)
    const val PITCH_DETUNE = 152        // centesimi, −50…50 (Poly: sulle voci +1 e +2)
    const val PITCH_ATTACK = 153
    const val PITCH_FILTER = 154
    const val PITCH_DRIVE = 155
    const val PITCH_SHIFT = 156         // semitoni, −24…24 (modo Shifter)
    const val PITCH_SHIFT_MIX = 157
    // Wah automatico
    const val WAH_ON = 158
    const val WAH_MODE = 159            // 0 Envelope · 1 LFO · 2 Manual
    const val WAH_TYPE = 160            // 0 passa-banda · 1 passa-basso · 2 passa-alto
    const val WAH_FREQ = 161            // posizione di partenza (nel modo Manual: il pedale)
    const val WAH_RANGE = 162
    const val WAH_SENS = 163
    const val WAH_Q = 164
    const val WAH_RATE_HZ = 165
    const val WAH_ATTACK_MS = 166
    const val WAH_DECAY_MS = 167
    const val WAH_DIRECTION = 168       // 0 sale · 1 scende
    const val WAH_MIX = 169
    // lunghezza delle IR (selettore Nat. · 8192 · 4096 · 2048 · 1024 campioni, contati a 48 kHz): 0 = naturale
    const val AMP1_IR_LEN = 170
    const val AMP2_IR_LEN = 171
    const val IR_FX_LEN = 172
    // Wah: voce (aggiunta in coda)
    const val WAH_VOICE = 173           // 0 chitarra · 1 basso (un'ottava sotto, il passa-banda tiene la fondamentale)
    // Rotary / Leslie (blocco Block.ROTARY)
    const val ROTARY_ON = 174
    const val ROTARY_SPEED = 175        // 0 Slow · 1 Brake (rotori fermi) · 2 Fast: i rotori ci arrivano con la loro inerzia
    const val ROTARY_DRIVE = 176        // 0…1: ingresso della valvola da -18 a +24 dB (livello compensato)
    const val ROTARY_VOLUME_DB = 177    // livello d'uscita
    const val ROTARY_BALANCE = 178      // 0 solo drum · 0,5 entrambi · 1 solo horn
    // Pitch, modo Poly: risonanza del filtro e percorso del pulito (aggiunti in coda)
    const val PITCH_Q = 179             // 0…1 → Q 0,71…5,7
    const val PITCH_DRY_FX = 180        // il pulito passa da: 0 niente · 1 Attack · 2 Filter · 3 Attack e Filter
    // Riverbero Shimmer (tipo 4): controlli in più
    const val REVERB_SWELL_MS = 181     // 0 = attacco naturale · fino a 2000 ms: l'attacco delle note entra piano nel riverbero (pad)
    const val REVERB_INTERVAL = 182     // 0 ottava · 1 ottava + quinta · 2 due ottave · 3 ottava sopra e sotto
    const val REVERB_MOD = 183          // modulazione lenta e casuale della coda (chorus)
    // Rotary: mix
    const val ROTARY_MIX = 184          // 0…1: segnale com'era ↔ Leslie (1 = tutto Leslie)
    // Pad: freeze alla Deep Freeze (7z21). Il congelato è uno stato, non un parametro: non va nei preset
    const val PAD_ON = 185              // acceso = «engaged» del pedale (FREEZE lo accende)
    const val PAD_MODE = 186            // 0 Latch, 1 Moment, 2 Auto
    const val PAD_DRY_DB = 187          // −60…0 dB: il pulito a Pad acceso (−60 = niente)
    const val PAD_EFFECT_DB = 188       // −60…+6 dB: il congelato (0 = il livello della nota catturata; predefinito −9, 7z21)
    const val PAD_SPEED = 189           // 0…1: Strati (Latch), velocità (Moment), decadimento o attacco (Auto)
    const val PAD_GLISS = 190           // 0 spento … 1 = 4 s
    const val PAD_AUTO_ATTACK = 191     // 0 = in Auto la Velocità è il decadimento, 1 = è l'attacco
    const val PAD_SENS = 192            // 0…1: soglia d'attacco dell'Auto da −12 a −48 dBFS
    const val PAD_MEMORY = 193          // 0 = ultimo istante … 1 = ultimi 2 s
    const val PAD_CHARACTER = 194       // 0 fermo … 1 diffuso
    const val PAD_TONE = 195            // 0,5 piatto
    // Split (7z31): mixer dei due lati
    const val SPLIT_LEVEL_L = 196       // dB: −40 = silenzio
    const val SPLIT_STEREO_L = 197      // 1 stereo, 0 mono (somma dei due canali)
    const val SPLIT_PAN_L = 198         // −1 tutto a sinistra … +1 tutto a destra (bilanciamento: il lato verso cui si va resta a 0 dB)
    const val SPLIT_LEVEL_R = 199
    const val SPLIT_STEREO_R = 200
    const val SPLIT_PAN_R = 201
    // Secondi esemplari degli effetti: FX_COUNT parametri da FX2_BASE, nell'ordine di FX_IDS (nomi in ParamNames: «…_2»)
    const val FX2_BASE = 202
    const val FX_COUNT = 154
    const val FX2_END = 356             // FX2_BASE + FX_COUNT: dopo il blocco dei secondi esemplari
    // Aggiunti dopo lo split, in coda per non spostare gli id già salvati (7z32): ognuno col suo secondo esemplare subito dopo
    const val PAD_SOLO = 356            // Solo pad (Latch e Moment, split acceso, Pad in un ramo): a Pad acceso il suonato non passa
    const val PAD_MUTE = 358            // Mute on bypass (Latch e Moment, Pad sulla Board): a Pad spento il suonato non passa
    const val COUNT = 360

    /** Parametri del selettore di lunghezza: cambiarne uno fa rifare al motore le IR caricate ([NativeEngine.nativeApplyIrLengths]). */
    val IR_LEN_IDS by lazy { intArrayOf(AMP1_IR_LEN, AMP2_IR_LEN, IR_FX_LEN, fx2(IR_FX_LEN)) }
    /** Lunghezze del selettore dopo «Nat.» (posizioni 1..4), in campioni a 48 kHz: come dsp::kIrLengthSamples. */
    val IR_LEN_SAMPLES = intArrayOf(8192, 4096, 2048, 1024)
    /** Parametro del selettore di lunghezza della IR di indice [irSlot] (0, 1 = dopo i modelli; [IR_FX_SLOT] = pedale IR,
     *  [IR_FX2_SLOT] = il suo secondo esemplare). */
    fun irLen(irSlot: Int) = when (irSlot) { 0 -> AMP1_IR_LEN; 1 -> AMP2_IR_LEN; IR_FX2_SLOT -> fx2(IR_FX_LEN); else -> IR_FX_LEN }

    /** Id del controllo [i] dell'istanza [instance]: 0 = amp 1, 1 = amp 2, 2 = pedale libero, 3 = il suo secondo esemplare. */
    fun pnamControl(instance: Int, i: Int) =
        if (instance == 3) fx2(PNAM_FX_C0) + i else PNAM_AMP1_C0 + instance * PNAM_MAX_CONTROLS + i

    /**
     * true se il parametro appartiene a un effetto e ha quindi un secondo esemplare (isFxParam in Params.h). Restano fuori
     * ingresso, master, ampli NAM (acceso, livelli, IR, controlli parametrici, collegamento) e il mixer dello split.
     */
    fun isFxParam(id: Int): Boolean {
        if (id < 0 || id >= SPLIT_LEVEL_L) return false
        if (id in PNAM_AMP1_C0..PNAM_AMP2_C11) return false
        return when (id) {
            INPUT_GAIN_DB, MASTER_DB, AMP_NORMALIZE, AMP_ROUTING, AMP_SERIAL_BLEND, AMP_PARALLEL_BLEND,
            AMP1_ON, AMP1_IN_DB, AMP1_OUT_DB, AMP2_ON, AMP2_IN_DB, AMP2_OUT_DB,
            AMP1_IR_ON, AMP1_IR_DB, AMP2_IR_ON, AMP2_IR_DB, AMP1_IR_LEN, AMP2_IR_LEN -> false
            else -> true
        }
    }

    /** I parametri di effetto del primo esemplare, in ordine crescente: il secondo esemplare di FX_IDS[r] è FX2_BASE + r. */
    val FX_IDS: IntArray = (0 until SPLIT_LEVEL_L).filter { isFxParam(it) }.toIntArray()
    private val FX2_OF: IntArray = IntArray(FX2_BASE) { -1 }.also { a -> FX_IDS.forEachIndexed { r, id -> a[id] = FX2_BASE + r } }

    /** Id del secondo esemplare del parametro [id] del primo (−1 se [id] non è di un effetto). */
    fun fx2(id: Int): Int = when {
        id in 0 until FX2_BASE -> FX2_OF[id]
        id in FX_EXTRA -> id + 1
        else -> -1
    }
    /** Id del parametro [id] (del primo esemplare) nell'esemplare [inst]: 0 = primo, 1 = secondo. */
    fun fx(id: Int, inst: Int): Int = if (inst == 0) id else fx2(id)
    /** Il parametro del primo esemplare corrispondente a [id] ([id] stesso se non è di un secondo esemplare). */
    fun fx1(id: Int): Int = when {
        id in FX2_BASE until FX2_END -> FX_IDS[id - FX2_BASE]
        id - 1 in FX_EXTRA -> id - 1
        else -> id
    }
    /** Esemplare a cui appartiene il parametro [id]: 1 per i secondi esemplari, altrimenti 0. */
    fun instOf(id: Int): Int = if (fx1(id) != id) 1 else 0

    /** Parametri di effetto aggiunti in coda dopo lo split (kFxExtra in Params.h): il secondo esemplare è l'id subito dopo. */
    val FX_EXTRA: IntArray = intArrayOf(PAD_SOLO, PAD_MUTE)

    /** Interruttori acceso/spento degli effetti (kFxOnParams): nel secondo esemplare partono spenti. */
    val FX_ON_IDS: IntArray = intArrayOf(GATE_ON, COMP_ON, BOOST_ON, DRIVE_ON, EQ_ON, CHORUS_ON, PHASER_ON, DELAY_ON, REVERB_ON,
                                         IR_FX_ON, PNAM_FX_ON, TREMOLO_ON, WAH_ON, PITCH_ON, ROTARY_ON, PAD_ON)

    /** Default dei parametri con nome (0 until FX2_BASE): identici a kNamedParamDefaults in Params.h. */
    private val NAMED_DEFAULTS = floatArrayOf(
        0f,                                   // input gain
        1f, -60f, 80f,                        // gate
        1f, 0f, 0f,                           // amp1
        1f, 0f, 0f,                           // amp2
        1f,                                   // normalizzazione
        0f, 0f, 0f, 800f, 0f,                 // eq
        0f, 380f, 0.35f, 0.30f,               // delay on/time/fb/mix
        0f, 0.5f, 0.5f, 0.25f,                // reverb on/size/damp/mix
        -6f,                                  // master
        0f, 0f, 0.5f, 0f,                     // comp on/mode/sustain/level
        -24f, 4f, 10f, 150f, 6f, 0f, 1f, 60f, // comp avanzato
        0f, 0f, 6f,                           // boost
        0f, 0f, 0.5f, 0.5f, 0f, 1f,           // drive
        0f, 0f, 0.8f, 0.5f, 0.5f,             // chorus
        0f, 1f, 0.5f, 0.7f, 0.3f, 0.5f,       // phaser
        1f, 0.5f, 0.3f, 0f, 0f, 0f, 0f, 0f, 0f, // delay model..bpm
        1f, 0.5f, 20f, 0.5f,                  // reverb type/decay/predelay/shimmer
        0.5f, 0.5f,                           // blend delay / riverbero
        0f, 1f, 0.5f,                         // NAM: serie, blend serie, blend parallelo
        1f, 0f, 1f, 0f,                       // IR dei due modelli: acceso, livello
        0f, 1f, 0f,                           // IR libera: spenta, mix 100 %, 0 dB
        0f, 400f,                             // delay: ducking spento, recupero 400 ms
        0f, 0f, 0f,                           // pedale NAM parametrico: spento, 0 dB, 0 dB
        0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, // controlli grezzi amp 1
        0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, // controlli grezzi amp 2
        0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, // controlli grezzi pedale
        0f, 0f, 0f, 4.5f, 0.6f, 0.3f, 0.5f, 0f, // tremolo: on, modo, onda, rate, depth, smooth, duty, stereo
        0f, 20f, 20000f, 100f, 0f, 400f, 0f, 1f, 2500f, 0f, 1f, 5000f, 0f, 0f, // EQ parametrico
        0f, 0f, 1f, 0.7f, 0f, 0f, 0f, 0f, 0f, 1f, 0.5f, 12f, 0.5f, // pitch: on, modo, dry, m1, m2, p1, p2, detune, attack, filter, drive, shift, shift mix
        0f, 0f, 0f, 0.3f, 0.7f, 0.5f, 0.5f, 1f, 5f, 250f, 0f, 1f, // wah: on, modo, tipo, freq, range, sens, q, rate, attack, decay, direzione, mix
        0f, 0f, 0f,                           // lunghezza delle IR: naturale (amp 1, amp 2, pedale IR)
        0f,                                   // wah: voce chitarra
        0f, 0f, 0.2f, 0f, 0.5f,               // rotary: on, Slow, drive, volume, balance al centro
        0f, 0f,                               // pitch Poly: Q minimo, pulito diretto
        250f, 0f, 0.3f,                       // shimmer: swell, intervallo, modulazione
        1f,                                   // rotary: mix 100 %
        0f, 1f, 0f, -9f, 0f, 0f, 0f, 0.5f, 0f, 0.15f, 0.5f, // pad: spento, Moment, Dry 0 dB, Effetto −9 dB (7z21: alla pressione
                                              // con Dry 0 il congelato si somma in fase alla nota: picco ≤ +3 dB), Strati 0,
                                              // Gliss spento, decadimento, Sensibilità a metà, Memoria minima, Carattere 0,15, Tono piatto
        0f, 1f, -1f, 0f, 1f, 1f,              // mixer dello split: sinistro 0 dB stereo tutto a sinistra, destro 0 dB stereo tutto a destra
    )

    /** Default di tutti i parametri (kParamDefaults in Params.h): i secondi esemplari come i primi, ma spenti. */
    val DEFAULTS: FloatArray = FloatArray(COUNT) { id ->
        when {
            id < FX2_BASE -> NAMED_DEFAULTS[id]
            id >= FX2_END -> 0f // aggiunti in coda (Solo pad, Mute on bypass): spenti
            FX_IDS[id - FX2_BASE] in FX_ON_IDS -> 0f
            else -> NAMED_DEFAULTS[FX_IDS[id - FX2_BASE]]
        }
    }
}

/** Descrizione di uno slider per l'interfaccia. */
data class SliderSpec(
    val id: Int,
    val label: String,
    val min: Float,
    val max: Float,
    val format: (Float) -> String,
)

private val dB: (Float) -> String = { "%+.1f dB".format(it) }
private val pct: (Float) -> String = { "${(it * 100).toInt()} %" }
/** Bilanciamento chitarra/effetto: sinistra solo chitarra, centro com'è, destra solo effetto. */
private val blend: (Float) -> String = { v ->
    when {
        v <= 0.02f -> T.s(R.string.guitar_only)
        v >= 0.98f -> T.s(R.string.effect_only)
        kotlin.math.abs(v - 0.5f) < 0.02f -> T.s(R.string.center)
        v < 0.5f -> "◄ ${((0.5f - v) * 200).toInt()} %"
        else -> "${((v - 0.5f) * 200).toInt()} % ►"
    }
}
private val ms: (Float) -> String = { if (it >= 100f) "%.0f ms".format(it) else "%.1f ms".format(it) }
/** Balance del Rotary: quota della tromba (H) e del tamburo (D), 100 = pieno, come Balance usa i due rotori. */
private val hornDrum: (Float) -> String = { v ->
    val h = Math.round(minOf(1f, 2f * v) * 100f)
    val d = Math.round(minOf(1f, 2f * (1f - v)) * 100f)
    when { h == 0 -> "Drum"; d == 0 -> "Horn"; else -> "H $h · D $d" }
}
private val hz: (Float) -> String = { "%.2f Hz".format(it) }
/** Livello del Pad: −60 dB vale «niente» (−∞). */
private val padDb: (Float) -> String = { if (it <= -59.9f) "−∞ dB" else "%+.1f dB".format(it) }
/** Tempo: millisecondi sotto il secondo, poi secondi. */
private fun secText(s: Float): String = if (s < 1f) "%.0f ms".format(s * 1000f) else "%.1f s".format(s)
private val eqHz: (Float) -> String = { if (it >= 1000f) "%.2f kHz".format(it / 1000f) else "%.0f Hz".format(it) }

object Specs {
    val inputGain get() = SliderSpec(Param.INPUT_GAIN_DB, T.s(R.string.input_gain), -24f, 24f, dB)
    val gateThreshold get() = SliderSpec(Param.GATE_THRESHOLD_DB, T.s(R.string.threshold), -90f, -20f) { "%.0f dB".format(it) }
    val gateRelease get() = SliderSpec(Param.GATE_RELEASE_MS, T.s(R.string.release), 10f, 500f) { "%.0f ms".format(it) }
    fun ampIn(slot: Int) = SliderSpec(if (slot == 0) Param.AMP1_IN_DB else Param.AMP2_IN_DB, T.s(R.string.drive_model_input), -20f, 20f, dB)
    val irFxMix get() = SliderSpec(Param.IR_FX_MIX, T.s(R.string.ir_mix), 0f, 1f, pct)
    val pnamFxIn get() = SliderSpec(Param.PNAM_FX_IN_DB, T.s(R.string.input), -18f, 18f, dB)
    val pnamFxOut get() = SliderSpec(Param.PNAM_FX_OUT_DB, T.s(R.string.output), -18f, 18f, dB)
    val irFxLevel get() = SliderSpec(Param.IR_FX_LEVEL_DB, T.s(R.string.ir_level), -24f, 12f, dB)
    fun irLevel(slot: Int) = SliderSpec(if (slot == 0) Param.AMP1_IR_DB else Param.AMP2_IR_DB, T.s(R.string.ir_level), -12f, 12f, dB)
    fun ampOut(slot: Int) = SliderSpec(if (slot == 0) Param.AMP1_OUT_DB else Param.AMP2_OUT_DB, T.s(R.string.volume_model_output), -40f, 20f, dB)
    val eqBass get() = SliderSpec(Param.EQ_BASS_DB, T.s(R.string.bass_120_hz), -12f, 12f, dB)
    val eqMid get() = SliderSpec(Param.EQ_MID_DB, T.s(R.string.mids), -12f, 12f, dB)
    val eqMidHz get() = SliderSpec(Param.EQ_MID_HZ, T.s(R.string.mid_frequency), 250f, 3000f) { "%.0f Hz".format(it) }
    val eqTreble get() = SliderSpec(Param.EQ_TREBLE_DB, T.s(R.string.treble_3_2_khz), -12f, 12f, dB)

    // Compressore
    val compSustain get() = SliderSpec(Param.COMP_SUSTAIN, "Sustain", 0f, 1f, pct)
    val compLevel get() = SliderSpec(Param.COMP_LEVEL_DB, "Level", -12f, 12f, dB)
    val compBlend get() = SliderSpec(Param.COMP_MIX, "Blend (dry/comp)", 0f, 1f, pct)
    val compThreshold get() = SliderSpec(Param.COMP_THRESHOLD_DB, "Threshold", -60f, 0f) { "%.1f dB".format(it) }
    val compRatio get() = SliderSpec(Param.COMP_RATIO, "Ratio", 1f, 30f) { if (it >= 29.5f) "∞ : 1" else "%.1f : 1".format(it) }
    val compAttack get() = SliderSpec(Param.COMP_ATTACK_MS, "Attack", 0.1f, 100f, ms)
    val compRelease get() = SliderSpec(Param.COMP_RELEASE_MS, "Release", 10f, 2000f) { "%.0f ms".format(it) }
    val compKnee get() = SliderSpec(Param.COMP_KNEE_DB, "Knee", 0f, 24f) { "%.1f dB".format(it) }
    val compMakeup get() = SliderSpec(Param.COMP_MAKEUP_DB, "Makeup", -12f, 24f, dB)
    val compMix get() = SliderSpec(Param.COMP_MIX, T.s(R.string.mix_parallel), 0f, 1f, pct)
    val compScHpf get() = SliderSpec(Param.COMP_SC_HPF_HZ, "Sidechain HPF", 0f, 300f) { if (it < 20f) "off" else "%.0f Hz".format(it) }

    // Boost / Drive
    val boostGain get() = SliderSpec(Param.BOOST_GAIN_DB, "Boost", 0f, 20f, dB)
    val driveGain get() = SliderSpec(Param.DRIVE_GAIN, "Gain", 0f, 1f, pct)
    val driveTone get() = SliderSpec(Param.DRIVE_TONE, "Tone", 0f, 1f, pct)
    val driveLevel get() = SliderSpec(Param.DRIVE_LEVEL_DB, "Level", -24f, 12f, dB)
    val driveMix get() = SliderSpec(Param.DRIVE_MIX, "Mix (dry/drive)", 0f, 1f, pct)

    // Modulazioni
    val chorusRate get() = SliderSpec(Param.CHORUS_RATE_HZ, "Rate", 0.05f, 8f, hz)
    val chorusDepth get() = SliderSpec(Param.CHORUS_DEPTH, "Depth", 0f, 1f, pct)
    val chorusMix get() = SliderSpec(Param.CHORUS_MIX, "Mix", 0f, 1f, pct)
    val phaserRate get() = SliderSpec(Param.PHASER_RATE_HZ, "Rate", 0.02f, 6f, hz)
    val phaserDepth get() = SliderSpec(Param.PHASER_DEPTH, "Depth", 0f, 1f, pct)
    val phaserFeedback get() = SliderSpec(Param.PHASER_FEEDBACK, "Feedback", 0f, 0.9f, pct)
    val phaserMix get() = SliderSpec(Param.PHASER_MIX, "Mix", 0f, 1f, pct)
    // EQ parametrico
    val eqHpf get() = SliderSpec(Param.EQ_HPF_HZ, "Low cut", 20f, 500f) { if (it <= 22f) "off" else "%.0f Hz".format(it) }
    val eqLpf get() = SliderSpec(Param.EQ_LPF_HZ, "High cut", 1000f, 20000f) { if (it >= 19000f) "off" else if (it >= 10000f) "%.1f kHz".format(it / 1000f) else "%.0f Hz".format(it) }
    val eqLsHz get() = SliderSpec(Param.EQ_LS_HZ, "Low shelf Hz", 30f, 600f) { "%.0f Hz".format(it) }
    val eqLsDb get() = SliderSpec(Param.EQ_LS_DB, "Low shelf", -15f, 15f, dB)
    val eqP1Hz get() = SliderSpec(Param.EQ_P1_HZ, "Band 1 Hz", 50f, 12000f, eqHz)
    val eqP1Db get() = SliderSpec(Param.EQ_P1_DB, "Band 1", -15f, 15f, dB)
    val eqP1Q get() = SliderSpec(Param.EQ_P1_Q, "Band 1 Q", 0.2f, 12f) { "%.2f".format(it) }
    val eqP2Hz get() = SliderSpec(Param.EQ_P2_HZ, "Band 2 Hz", 50f, 12000f, eqHz)
    val eqP2Db get() = SliderSpec(Param.EQ_P2_DB, "Band 2", -15f, 15f, dB)
    val eqP2Q get() = SliderSpec(Param.EQ_P2_Q, "Band 2 Q", 0.2f, 12f) { "%.2f".format(it) }
    val eqHsHz get() = SliderSpec(Param.EQ_HS_HZ, "High shelf Hz", 600f, 16000f, eqHz)
    val eqHsDb get() = SliderSpec(Param.EQ_HS_DB, "High shelf", -15f, 15f, dB)
    val eqLevel get() = SliderSpec(Param.EQ_LEVEL_DB, "Level", -12f, 12f, dB)
    // Pitch / octaver
    val pitchDry get() = SliderSpec(Param.PITCH_DRY, "Dry", 0f, 1f, pct)
    val pitchM1 get() = SliderSpec(Param.PITCH_M1, "−1 oct", 0f, 1f, pct)
    val pitchM2 get() = SliderSpec(Param.PITCH_M2, "−2 oct", 0f, 1f, pct)
    val pitchP1 get() = SliderSpec(Param.PITCH_P1, "+1 oct", 0f, 1f, pct)
    val pitchP2 get() = SliderSpec(Param.PITCH_P2, "+2 oct", 0f, 1f, pct)
    val pitchDetune get() = SliderSpec(Param.PITCH_DETUNE, "Detune", -50f, 50f) { "%+.0f ¢".format(it) }
    val pitchAttack get() = SliderSpec(Param.PITCH_ATTACK, "Attack", 0f, 1f, pct)
    val pitchFilter get() = SliderSpec(Param.PITCH_FILTER, "Filter", 0f, 1f, pct)
    /** Risonanza del filtro del modo Poly: mostra il Q vero (0,71…5,7, come nel motore). */
    val pitchQ get() = SliderSpec(Param.PITCH_Q, "Q", 0f, 1f) { "%.1f".format(0.7071 * Math.pow(8.0, it.toDouble())) }
    val pitchDrive get() = SliderSpec(Param.PITCH_DRIVE, "Drive", 0f, 1f, pct)
    val pitchShift get() = SliderSpec(Param.PITCH_SHIFT, "Shift", -24f, 24f) { "%+.0f st".format(it) }
    val pitchShiftMix get() = SliderSpec(Param.PITCH_SHIFT_MIX, "Shifted", 0f, 1f, pct)
    // Wah automatico
    val wahFreq get() = SliderSpec(Param.WAH_FREQ, "Freq", 0f, 1f, pct)
    val wahRange get() = SliderSpec(Param.WAH_RANGE, "Range", 0f, 1f, pct)
    val wahSens get() = SliderSpec(Param.WAH_SENS, "Sens", 0f, 1f, pct)
    val wahQ get() = SliderSpec(Param.WAH_Q, "Q", 0f, 1f, pct)
    val wahRate get() = SliderSpec(Param.WAH_RATE_HZ, "Rate", 0.05f, 15f, hz)
    val wahAttack get() = SliderSpec(Param.WAH_ATTACK_MS, "Attack", 1f, 100f, ms)
    val wahDecay get() = SliderSpec(Param.WAH_DECAY_MS, "Decay", 20f, 1000f) { "%.0f ms".format(it) }
    val wahMix get() = SliderSpec(Param.WAH_MIX, "Mix", 0f, 1f, pct)
    val tremoloRate get() = SliderSpec(Param.TREMOLO_RATE_HZ, "Rate", 0.1f, 20f, hz)
    val tremoloDepth get() = SliderSpec(Param.TREMOLO_DEPTH, "Depth", 0f, 1f, pct)
    val tremoloSmooth get() = SliderSpec(Param.TREMOLO_SMOOTH, "Smooth", 0f, 1f, pct)
    val tremoloDuty get() = SliderSpec(Param.TREMOLO_DUTY, "Pulse width", 0.05f, 0.95f, pct)
    val tremoloStereo get() = SliderSpec(Param.TREMOLO_STEREO, "L/R phase", 0f, 1f) { "${(it * 180).toInt()}°" }
    // Rotary (Leslie)
    val rotaryDrive get() = SliderSpec(Param.ROTARY_DRIVE, "Drive", 0f, 1f, pct)
    val rotaryVolume get() = SliderSpec(Param.ROTARY_VOLUME_DB, "Volume", -24f, 12f, dB)
    val rotaryBalance get() = SliderSpec(Param.ROTARY_BALANCE, "Horn/Drum", 0f, 1f, hornDrum)
    val rotaryMix get() = SliderSpec(Param.ROTARY_MIX, "Mix", 0f, 1f, pct)
    /** La velocità come «manopola» solo per il MIDI (la pagina ha i tre pulsanti): 0 Slow, 1 Brake, 2 Fast. Un tasto che
     *  manda 0/127 alterna Slow e Fast, un pedale d'espressione passa per Brake a metà corsa. */
    val rotarySpeed get() = SliderSpec(Param.ROTARY_SPEED, T.s(R.string.rotary_speed), 0f, 2f) { Choices.rotarySpeed[Math.round(it).coerceIn(0, 2)] }
    // Pad (freeze): le scale come in dsp/Pad.h (PadMath)
    val padDry get() = SliderSpec(Param.PAD_DRY_DB, "Dry", -60f, 0f, padDb)
    val padEffect get() = SliderSpec(Param.PAD_EFFECT_DB, T.s(R.string.pad_effect), -60f, 6f, padDb)
    /** La manopola Velocità/Strati cambia nome e scala col modo, come sul pedale. */
    fun padSpeed(mode: Int, autoAttack: Boolean) = when {
        mode == org.nama2.android.pad.PadMode.LATCH -> SliderSpec(Param.PAD_SPEED, T.s(R.string.pad_layers), 0f, 1f) { v ->
            val g = org.nama2.android.pad.PadMath.latchLayerGain(v)
            if (g <= 0f) T.s(R.string.pad_layers_replace) else "%.0f dB".format(20f * kotlin.math.log10(g))
        }
        mode == org.nama2.android.pad.PadMode.MOMENT -> SliderSpec(Param.PAD_SPEED, T.s(R.string.pad_speed), 0f, 1f) { v ->
            "${secText(org.nama2.android.pad.PadMath.momentAttackSec(v))} · ${secText(org.nama2.android.pad.PadMath.momentReleaseSec(v))}"
        }
        autoAttack -> SliderSpec(Param.PAD_SPEED, T.s(R.string.pad_attack), 0f, 1f) { v -> secText(org.nama2.android.pad.PadMath.autoAttackSec(v)) }
        else -> SliderSpec(Param.PAD_SPEED, T.s(R.string.pad_decay), 0f, 1f) { v ->
            val t = org.nama2.android.pad.PadMath.autoT60Sec(v)
            if (t < 0f) "∞" else secText(t)
        }
    }
    /** Per il pedale d'espressione: la stessa manopola senza il significato del modo. */
    val padSpeedAny get() = SliderSpec(Param.PAD_SPEED, T.s(R.string.pad_speed_layers), 0f, 1f, pct)
    val padGliss get() = SliderSpec(Param.PAD_GLISS, "Gliss", 0f, 1f) { v ->
        val t = org.nama2.android.pad.PadMath.glissSec(v)
        if (t <= 0f) T.s(R.string.off) else secText(t)
    }
    val padSens get() = SliderSpec(Param.PAD_SENS, T.s(R.string.pad_sensitivity), 0f, 1f) { v ->
        "%.0f dBFS".format(org.nama2.android.pad.PadMath.sensThresholdDb(v))
    }
    val padMemory get() = SliderSpec(Param.PAD_MEMORY, T.s(R.string.pad_memory), 0f, 1f) { v ->
        val t = org.nama2.android.pad.PadMath.memorySec(v)
        if (t <= 0f) T.s(R.string.pad_memory_instant) else secText(t)
    }
    val padCharacter get() = SliderSpec(Param.PAD_CHARACTER, T.s(R.string.pad_character), 0f, 1f, pct)
    val padTone get() = SliderSpec(Param.PAD_TONE, T.s(R.string.pad_tone), 0f, 1f) { v ->
        val d = org.nama2.android.pad.PadMath.toneSlopeDbOct(v)
        if (kotlin.math.abs(d) < 0.05f) T.s(R.string.pad_tone_flat) else "%+.1f dB/oct".format(d)
    }

    // Delay
    val delayTime get() = SliderSpec(Param.DELAY_TIME_MS, T.s(R.string.time), 20f, 2000f) { "%.0f ms".format(it) }
    val delayFeedback get() = SliderSpec(Param.DELAY_FEEDBACK, T.s(R.string.repeats), 0f, 0.95f, pct)
    val delayMix get() = SliderSpec(Param.DELAY_MIX, T.s(R.string.level), 0f, 1f, pct)
    val delayBlend get() = SliderSpec(Param.DELAY_BLEND, "Mix", 0f, 1f, blend)
    val delayTone get() = SliderSpec(Param.DELAY_TONE, T.s(R.string.repeat_tone), 0f, 1f, pct)
    val delayMod get() = SliderSpec(Param.DELAY_MOD, T.s(R.string.modulation), 0f, 1f, pct)
    val delayShimmer get() = SliderSpec(Param.DELAY_SHIMMER, T.s(R.string.shimmer_12_in_feedback), 0f, 1f, pct)
    val delayDuck get() = SliderSpec(Param.DELAY_DUCK, T.s(R.string.ducking), 0f, 1f, pct)
    val delayDuckRelease get() = SliderSpec(Param.DELAY_DUCK_RELEASE, T.s(R.string.duck_recovery), 100f, 2000f) { "%.0f ms".format(it) }

    // Riverbero
    val reverbSize get() = SliderSpec(Param.REVERB_SIZE, T.s(R.string.size), 0f, 1f, pct)
    val reverbDecay get() = SliderSpec(Param.REVERB_DECAY, T.s(R.string.decay), 0f, 1f, pct)
    val reverbDamp get() = SliderSpec(Param.REVERB_DAMP, T.s(R.string.high_damping), 0f, 1f, pct)
    val reverbPredelay get() = SliderSpec(Param.REVERB_PREDELAY_MS, "Pre-delay", 0f, 250f) { "%.0f ms".format(it) }
    val reverbMix get() = SliderSpec(Param.REVERB_MIX, T.s(R.string.level), 0f, 1f, pct)
    val reverbBlend get() = SliderSpec(Param.REVERB_BLEND, "Mix", 0f, 1f, blend)
    val reverbShimmer get() = SliderSpec(Param.REVERB_SHIMMER, "Shimmer", 0f, 1f, pct)
    val reverbSwell get() = SliderSpec(Param.REVERB_SWELL_MS, "Swell", 0f, 2000f) { if (it < 1f) T.s(R.string.off) else "%.0f ms".format(it) }
    val reverbMod get() = SliderSpec(Param.REVERB_MOD, T.s(R.string.modulation), 0f, 1f, pct)

    // Due NAM affiancati
    val ampSerialBlend get() = SliderSpec(Param.AMP_SERIAL_BLEND, T.s(R.string.blend_series), 0f, 1f) { v ->
        when { v <= 0.02f -> T.s(R.string.first_only); v >= 0.98f -> T.s(R.string.first_second); else -> "${(v * 100).toInt()} %" }
    }
    val ampParallelBlend get() = SliderSpec(Param.AMP_PARALLEL_BLEND, T.s(R.string.blend_parallel), 0f, 1f) { v ->
        when {
            v <= 0.02f -> T.s(R.string.first_only); v >= 0.98f -> T.s(R.string.second_only)
            else -> "${((1f - v) * 100).toInt()} / ${(v * 100).toInt()}"
        }
    }
    /** Blend del parallelo con i nomi dei due NAM: tutto a sinistra = il primo, tutto a destra = il secondo, al centro 50 / 50. */
    fun ampParallelBlendNamed(first: String, second: String) = SliderSpec(Param.AMP_PARALLEL_BLEND, T.s(R.string.blend_parallel), 0f, 1f) { v ->
        when {
            v <= 0.02f -> T.s(R.string.blend_all_left, first); v >= 0.98f -> T.s(R.string.blend_all_right, second)
            else -> "${((1f - v) * 100).toInt()} / ${(v * 100).toInt()}"
        }
    }

    val master get() = SliderSpec(Param.MASTER_DB, "Master", -40f, 12f, dB)

    // Tutte le manopole (per il pedale d'espressione MIDI)
    private var allLocale: java.util.Locale? = null
    private var allCache: List<SliderSpec> = emptyList()

    /** Le etichette seguono la lingua corrente: l'elenco si rifà solo se la lingua cambia. */
    val all: List<SliderSpec>
        get() {
            val l = java.util.Locale.getDefault()
            if (allLocale != l || allCache.isEmpty()) { allCache = buildAll(); allLocale = l }
            return allCache
        }

    private fun buildAll(): List<SliderSpec> =
        listOf(
            inputGain, gateThreshold, gateRelease, ampIn(0), ampOut(0), ampIn(1), ampOut(1),
            compSustain, compLevel, compBlend, compThreshold, compRatio, compAttack, compRelease, compKnee, compMakeup, compScHpf,
            boostGain, driveGain, driveTone, driveLevel, driveMix,
            eqBass, eqMid, eqMidHz, eqTreble,
            chorusRate, chorusDepth, chorusMix, phaserRate, phaserDepth, phaserFeedback, phaserMix,
            tremoloRate, tremoloDepth, tremoloSmooth, tremoloDuty, tremoloStereo,
            rotarySpeed, rotaryDrive, rotaryVolume, rotaryBalance, rotaryMix,
            padEffect, padGliss, padSpeedAny, padDry, padCharacter, padTone,
            eqHpf, eqLpf, eqLsHz, eqLsDb, eqP1Hz, eqP1Db, eqP1Q, eqP2Hz, eqP2Db, eqP2Q, eqHsHz, eqHsDb, eqLevel,
            pitchDry, pitchM1, pitchM2, pitchP1, pitchP2, pitchDetune, pitchAttack, pitchFilter, pitchQ, pitchDrive, pitchShift, pitchShiftMix,
            wahFreq, wahRange, wahSens, wahQ, wahRate, wahAttack, wahDecay, wahMix,
            delayTime, delayFeedback, delayMix, delayBlend, delayTone, delayMod, delayShimmer, delayDuck, delayDuckRelease,
            reverbSize, reverbDecay, reverbDamp, reverbPredelay, reverbMix, reverbBlend, reverbShimmer, reverbSwell, reverbMod,
            ampParallelBlend, master, pnamFxIn, pnamFxOut,
        )

    /** Prima manopola che comanda il parametro (il mix del compressore ha due etichette). */
    fun byId(id: Int): SliderSpec? = all.firstOrNull { it.id == id }
}

/** Etichette delle scelte discrete (l'indice è il valore inviato al motore). */
object Choices {
    /** L'ordine è l'indice salvato nei preset: 0 semplice, 1 avanzato, 2 dComp. */
    val compMode get() = listOf(T.s(R.string.simple), T.s(R.string.advanced), "dComp")
    val boostType get() = listOf("Clean", "Treble", "Mid", "Fat")
    val driveType get() = listOf("Overdrive", "Distortion", "Fuzz", "Tube", "Tape")
    val chorusMode get() = listOf("Chorus", "Ensemble", "Vibrato")
    val eqMode get() = listOf("3 bands", "Parametric")
    val pitchMode get() = listOf("Poly", "Octave", "Classic", "Drive", "Shifter")
    /** Modo Poly: da dove passa il pulito (0 diretto, 1 Attack, 2 Filter, 3 entrambi). */
    val pitchDryFx get() = listOf(T.s(R.string.pitch_dryfx_clean), T.s(R.string.pitch_dryfx_attack), T.s(R.string.pitch_dryfx_filter), T.s(R.string.pitch_dryfx_both))
    val wahMode get() = listOf("Envelope", "LFO", "Manual")
    val wahType get() = listOf("Band-pass", "Low-pass", "High-pass")
    val wahDirection get() = listOf("Up", "Down")
    /** Voce del wah: 0 chitarra, 1 basso. */
    val wahVoice get() = listOf(T.s(R.string.cat_guitar), T.s(R.string.cat_bass))
    val tremoloMode get() = listOf("Classic", "Harmonic", "Pan")
    val tremoloWave get() = listOf("Sine", "Triangle", "Soft square", "Square", "Slice", "Ramp up", "Ramp down")
    /** Le forme con spigoli, sulle quali «Smooth» ha effetto (seno e triangolo sono già morbidi). */
    fun tremoloWaveHasEdges(wave: Int) = wave >= 2
    /** Frequenza (Hz) di una suddivisione a [bpm] battiti al minuto: lo stesso tempo e le stesse suddivisioni del delay. */
    fun tremoloSyncRate(bpm: Float, subdiv: Int): Float =
        (bpm / (60f * delaySubdivFactor[subdiv.coerceIn(0, delaySubdivFactor.lastIndex)])).coerceIn(0.1f, 20f)
    val phaserStages get() = listOf(T.s(R.string.s_4_stages), T.s(R.string.s_6_stages), T.s(R.string.s_8_stages), T.s(R.string.s_12_stages))
    val delayModel get() = listOf(T.s(R.string.digital), T.s(R.string.analog), T.s(R.string.tape), "Reverse")
    val delayPattern get() = listOf("1/3 · 2/3 · 1", "1/2 · 1", "1/4 · 3/4 · 1", "1/2 · 3/4 · 1", T.s(R.string.s_4_heads))
    val delaySubdiv get() = listOf("1/4", "1/8 ·", "1/8", "1/4 T", "1/16")
    /** Fattore rispetto alla semiminima per ogni suddivisione. */
    val delaySubdivFactor = floatArrayOf(1f, 0.75f, 0.5f, 2f / 3f, 0.25f)
    /** Tempo del delay (ms) a [bpm] (> 0) con la suddivisione [subdiv]: fuori scala si dimezza, poi 20–2000 ms. */
    fun delayTimeMs(bpm: Float, subdiv: Int): Float {
        var t = 60000f / bpm * delaySubdivFactor[subdiv.coerceIn(0, delaySubdivFactor.lastIndex)]
        while (t > 2000f) t /= 2f // fuori scala: metà tempo
        return t.coerceIn(20f, 2000f)
    }
    val reverbType get() = listOf("Room", "Hall", "Plate", "Spring", "Shimmer")
    /** Modo del Pad (l'indice è il valore del parametro): come il tasto Mode del Deep Freeze (verde, arancione, rosso). */
    val padMode get() = listOf("Latch", "Moment", "Auto")
    /** Velocità del Rotary, per valore del parametro: 0 Slow, 1 Brake, 2 Fast. */
    val rotarySpeed get() = listOf("Slow", "Brake", "Fast")
    /** Ordine dei pulsanti nella pagina: Fast · Brake · Slow, con Brake in mezzo come nel selettore a tre posizioni. */
    val rotarySpeedButtons = listOf(2, 1, 0)
    /** Prossima velocità per il tasto MIDI «Rotary veloce/lento»: Fast ↔ Slow; da Brake riparte veloce. */
    fun rotaryToggled(speed: Int) = if (speed == 2) 0 else 2
    /** Intervallo delle voci dello Shimmer (l'indice è il valore inviato al motore). */
    val reverbInterval get() = listOf(
        T.s(R.string.shimmer_octave), T.s(R.string.shimmer_octave_fifth), T.s(R.string.shimmer_two_octaves), T.s(R.string.shimmer_up_down),
    )
}

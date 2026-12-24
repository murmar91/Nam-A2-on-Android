package org.nama2.android.ui

import org.nama2.android.AudioDev
import org.nama2.android.SlotState
import org.nama2.android.midi.MidiController
import org.nama2.android.playalong.PlayerController
import org.nama2.android.rig.Preset
import org.nama2.android.rig.PresetKind
import org.nama2.android.tuner.TunerController

/**
 * Contratto tra l'interfaccia Compose e la logica dell'Activity (motore, permessi, file).
 * Le proprietà sono sostenute da stati Compose: leggerle durante la composizione basta per
 * ricomporre quando cambiano.
 */
interface PlayerHost {
    val params: List<Float>
    val running: Boolean
    /** L'app è visibile (fra onStart e onStop): i cicli che leggono il motore per l'interfaccia girano solo allora. */
    val foreground: Boolean
    val busy: Boolean
    val stats: FloatArray
    val inLevel: Float
    val outLevel: Float
    val grLevel: Float
    val inputs: List<AudioDev>
    val outputs: List<AudioDev>
    val inputDev: AudioDev
    val outputDev: AudioDev
    val inputChannel: Int
    /** Livello di ogni canale d'ingresso (IN1…) a motore acceso, per vedere dove arriva la chitarra. */
    val channelLevels: List<Float>
    val bufferBursts: Int
    /** Buffer d'uscita automatico: parte basso e sale da solo con gli xrun (ricordato per scheda). */
    val bufferAuto: Boolean
    /** «Latenza minima»: buffer da 1 burst e margine d'ingresso zero; salgono da soli se compaiono scatti o buchi. */
    val minLatency: Boolean
    /** Il motore audio si accende da solo all'apertura dell'app. */
    val autoStart: Boolean
    /** Frequenza scelta dall'utente: 0 = automatica, altrimenti 44100 o 48000 (se la scheda la supporta). */
    val sampleRatePref: Int
    /** Driver USB dell'app anche per le schede che Android vede (per quelle che non vede si usa sempre). */
    val usbDriverAll: Boolean
    /** Scheda aperta col driver dell'app, a parole (null = nessuna). */
    val usbDriverStatus: String?
    val hasMicPermission: Boolean
    val slots: List<SlotState>
    /** IR libera (pedale IR): ha solo la parte IR di [SlotState]. Indice 2 nelle funzioni sulle IR ([IR_FX_SLOT]). */
    val irFx: SlotState
    /** Pedale NAM parametrico: file, informazioni e controlli ([PNAM_FX_SLOT] nelle funzioni sui modelli). */
    val pnamFx: SlotState
    val skin: Skin
    /** Modalità Live invece della modalità Setup. */
    val easy: Boolean
    var message: String?
    var showSettingsDialog: Boolean
    /** Rapporto dettagliato di un avvio audio fallito (finestra con "Copia"). */
    var errorDetail: String?
    /** Operazione del motore che non risponde (avvio/arresto bloccato nel sistema audio); null = nessuna. */
    var engineStuck: String?
    val player: PlayerController
    /** Registrazione (pagina Rec e tasto Rec del Player). */
    val recorder: org.nama2.android.rec.RecordingController
    /** Loop station (§7z43): pagina sopra le altre, tasti MIDI LOOP e REC/PLAY. */
    val loopStation: org.nama2.android.loop.LoopStation
    val tuner: TunerController
    /** Accordatore aperto (anche da un tasto MIDI). */
    var tunerOpen: Boolean
    /** Slot (0/1) per cui è aperta la finestra TONE3000; -1 = chiusa. */
    var tone3000Slot: Int
    /** Pagina con cui si apre la finestra TONE3000 (ricerca di modelli NAM o di IR). */
    var tone3000Url: String
    val midi: MidiController

    // ---- pedalboard ----
    /** Ordine dei blocchi (vedi org.nama2.android.Block). */
    val chainOrder: List<Int>
    fun moveBlock(block: Int, delta: Int)
    fun applyOrder(order: List<Int>)
    fun resetChainOrder()

    // ---- split (7z31) ----
    /** IR libera 2 ([org.nama2.android.IR_FX2_SLOT]) e pedale NAM 2 ([org.nama2.android.PNAM_FX2_SLOT]). */
    val irFx2: SlotState
    val pnamFx2: SlotState
    /** FREEZE del Pad e hold del Delay dell'esemplare [inst] (0 primo, 1 secondo). */
    fun padPressAt(inst: Int)
    fun padReleaseAt(inst: Int)
    fun padClearAt(inst: Int)
    fun padUndoAt(inst: Int)
    val delayHold2: Boolean
    fun delayHoldPressAt(inst: Int)
    fun delayHoldReleaseAt(inst: Int)
    /** Fila della catena con i secondi esemplari degli effetti e i segnaposti dello split, più l'interruttore. */
    val topology: org.nama2.android.rig.Topology
    fun applyTopology(t: org.nama2.android.rig.Topology)
    /** Accende o spegne lo split (alla prima accensione dispone i due lati). */
    fun setSplit(on: Boolean)
    /** Mette sulla Board il secondo esemplare [block] (blocco [org.nama2.android.Block.B2_BASE]…). */
    /** Mette [block] in fondo al ramo [section] (split) o, a split spento, dopo il suo primo esemplare, e lo accende. */
    fun addSecond(block: Int, section: Int = org.nama2.android.rig.Topology.RIGHT)
    /** Copia le impostazioni dell'effetto [kind] dall'esemplare [from] (0 o 1) all'altro. */
    fun copyEffect(kind: Int, from: Int)
    /** Tap e tempo del Delay dell'esemplare [inst]. */
    fun tapTempoAt(inst: Int)
    fun applyTempoAt(inst: Int)
    /** Preset di un effetto per l'esemplare [inst]: i preset sono gli stessi per i due esemplari. */
    fun savePresetAt(inst: Int, kind: PresetKind, name: String, block: Int, replaceId: String?)
    fun loadPresetAt(inst: Int, p: Preset)

    /** Blocchi tolti dalla catena in Riordina (spenti e non mostrati nella Board). */
    val hiddenBlocks: Set<Int>
    fun setBlockPresent(block: Int, present: Boolean)
    fun toggleBlock(block: Int)

    // ---- pad (freeze alla Deep Freeze, DECISIONI 7z21) ----
    /** Il footswitch FREEZE (pulsante della pagina Pad, barra in Live): pressione e rilascio vanno alla logica dei tocchi
     *  (PadLogic), che segue il modo del Pad. Strati e stato del motore: stats[Stat.PAD_LAYERS], stats[Stat.PAD_FLAGS]. */
    fun padPress()
    fun padRelease()
    /** «Svuota»: il congelato sfuma, il Pad resta com'è. */
    fun padClear()
    /** «Togli ultimo»: toglie l'ultimo strato. */
    fun padUndo()
    /** Pagina del Pad aperta sopra tutto (tocco sul ❄ della barra in alto, quando il Pad suona fuori dalla Board). */
    var padOpen: Boolean

    /** Tutorial aperto sopra tutto: da solo al primo accesso, anche dopo un aggiornamento, poi da Impostazioni (§7z57). */
    var tutorialOpen: Boolean
    /** Già chiuso o saltato una volta: finché è false il tutorial si apre da solo e mostra «Salta». */
    val tutorialSeen: Boolean
    /** Chiude (o salta) il tutorial: da solo non si apre più. */
    fun closeTutorial()

    // ---- modalità Live ----
    val live: org.nama2.android.rig.LiveSetup

    // ---- scene del preset (2/12) ----
    /** Scene del suono attuale: ognuna è un suono completo del preset globale. */
    val scenes: org.nama2.android.rig.SceneSet
    /** Cambia a ogni modifica delle scene (scelta, aggiunta, nome, «Tutte le scene»…): per ricomporre. */
    val scenesVersion: Int
    fun selectScene(index: Int)
    /** Aggiunge una copia della scena che si sente e la sceglie. */
    fun addScene()
    fun removeScene(index: Int)
    fun moveScene(from: Int, to: Int)
    /** Nome (vuoto = solo il numero) e colore. */
    fun editScene(index: Int, name: String?, color: Int)
    /** Le modifiche sullo schermo valgono per tutte le scene (non i tasti MIDI). */
    fun setSceneEditAll(on: Boolean)

    // ---- vista Performance (2/12) ----
    /** Pedaliera configurata, modalità e assegnazioni dei tasti (separate da quelle generali). */
    val perf: org.nama2.android.midi.PerformanceSetup
    /** Cambia a ogni modifica di [perf] (per ricomporre). */
    val perfVersion: Int
    /** Cambia a ogni cambio di modalità fatto col piede (la pagina lo mostra in grande). */
    val perfModeSwitches: Int
    /** Dopo una modifica di [perf]: salva e aggiorna i tasti. */
    fun perfChanged()
    /** Pagina Performance aperta o chiusa: aperta, i tasti fanno solo quello che mostra. */
    fun setPerformanceOpen(open: Boolean)

    // ---- preset ----
    /** Cambia a ogni salvataggio/cancellazione (per ricomporre le liste). */
    val presetsVersion: Int
    val activeGlobalId: String?
    fun presets(kind: PresetKind, block: Int = -1): List<Preset>
    /** [replaceId] != null: sovrascrive quel preset mantenendone nome e posizione. */
    fun savePreset(kind: PresetKind, name: String, block: Int = -1, replaceId: String? = null)
    fun loadPreset(p: Preset)
    fun deletePreset(p: Preset)
    fun renamePreset(p: Preset, name: String)
    /** Sposta [p] di [delta] posti nell'elenco: quelli in mezzo scorrono di uno (il numero è il Program Change). */
    fun movePreset(p: Preset, delta: Int)
    fun stepPreset(delta: Int)
    fun scanBluetoothMidi()

    fun poll()
    fun setParam(id: Int, value: Float)
    fun togglePower()
    fun requestMic()
    fun openAppSettings()
    fun selectInput(d: AudioDev)
    fun selectOutput(d: AudioDev)
    fun selectChannel(ch: Int)
    fun selectBufferBursts(b: Int)
    fun selectBufferAuto()
    fun selectMinLatency(on: Boolean)
    fun selectAutoStart(on: Boolean)
    fun selectUsbDriverAll(on: Boolean)
    fun selectSampleRate(rate: Int)
    fun pickModel(slot: Int)
    /** Salva un modello scaricato (nome originale, contenuto) e lo carica sullo slot. */
    fun importModel(slot: Int, fileName: String, bytes: ByteArray, categories: Set<org.nama2.android.tone.LibCategory> = emptySet(), image: ByteArray? = null)
    /** Salva una IR scaricata nella libreria e, se lo slot ha un modello, la carica. */
    fun importIr(slot: Int, fileName: String, bytes: ByteArray, categories: Set<org.nama2.android.tone.LibCategory> = emptySet(), image: ByteArray? = null)
    /** Profilo con più file (zip di TONE3000): tutti salvati in una cartella della libreria col nome del profilo; il primo modello si carica sullo slot. */
    fun importProfile(slot: Int, folder: String, files: List<org.nama2.android.tone.NamFile>, categories: Set<org.nama2.android.tone.LibCategory> = emptySet(), image: ByteArray? = null)
    /** Assegna (o toglie, se vuoto) le categorie strumento a file o cartelle della libreria. */
    fun setLibraryCategories(items: List<org.nama2.android.tone.LibItem>, categories: Set<org.nama2.android.tone.LibCategory>)
    /** Rinomina una cartella della libreria; i preset e i file in uso continuano a trovare i file. false se non è stato possibile. */
    fun renameLibraryGroup(ir: Boolean, group: String, newName: String): Boolean

    // ---- backup completo ----
    /** Esportazione o ripristino in corso. */
    val backupBusy: Boolean
    /** Scelto un file di backup: chiede come ripristinarlo (unisci o sostituisci). */
    var backupAsk: Boolean
    /** Ripristino finito: l'app va riaperta per usare i dati nuovi. */
    var backupDone: Boolean
    fun exportBackup()
    fun importBackup()
    fun restoreBackup(replace: Boolean)
    fun closeAfterBackup()
    /** Toglie dalla libreria tutti i file di una cartella. */
    fun deleteGroupFromLibrary(items: List<org.nama2.android.tone.LibItem>): Boolean
    /** Libreria: copie dei modelli ([ir] = false) o delle IR caricati, i più recenti per primi. */
    fun libraryItems(ir: Boolean): List<org.nama2.android.tone.LibItem>
    fun loadFromLibrary(slot: Int, ir: Boolean, item: org.nama2.android.tone.LibItem)
    /** Toglie il file dalla libreria. I preset che lo citano non lo troveranno più. */
    fun deleteFromLibrary(item: org.nama2.android.tone.LibItem): Boolean
    fun pickAudio()
    /** Salva la registrazione di diagnosi dell'accordatore (chiede dove). */
    fun saveTunerRecording()
    /** Rapporto di diagnosi (registri del motore e dell'app, dispositivi, logcat): chiede dove salvarlo. */
    fun saveDiagnosticReport()
    /** Apre la posta con il rapporto di diagnosi già allegato, indirizzato al supporto. */
    fun sendDiagnosticReport()
    /** Chiude l'app e il suo processo (libera un motore bloccato). */
    fun closeApp()
    fun clearSlot(slot: Int)
    /** IR (cabinet) mono dopo il modello: scelta del file .wav e rimozione. */
    fun pickIr(slot: Int)
    fun clearIr(slot: Int)
    fun setSlotSize(slot: Int, full: Boolean)
    fun tapTempo()
    fun applyTempo()

    // ---- hold del delay (7z20) ----
    /** Hold attivo: l'ultimo giro del delay gira all'infinito con l'ingresso chiuso. */
    val delayHold: Boolean
    /** Tempo «elastico» durante l'hold (come il TimeFactor): muovendolo il loop si piega; spento, il tempo nuovo vale dal rilascio. */
    val delayHoldElastic: Boolean
    /** Parametri del Delay di un preset o di una scena caricati durante l'hold, in attesa del rilascio. */
    val delayHoldPending: Boolean
    /** Pulsante HOLD a schermo (logica Auto): pressione e rilascio. */
    fun delayHoldPress()
    fun delayHoldRelease()
    fun chooseDelayHoldElastic(on: Boolean)

    fun chooseSkin(skin: Skin)
    fun chooseEasy(easy: Boolean)
    /** Barre di Android chiare o scure; [hidden] = nascoste (in orizzontale), tornano con uno strappo dal bordo. */
    fun applySystemBars(night: Boolean, hidden: Boolean = false)
}

/** Il blocco compare nella catena: non tolto in Riordina, oppure acceso (un preset l'ha riacceso). */
fun PlayerHost.isBlockPresent(block: Int): Boolean =
    block !in hiddenBlocks || params[org.nama2.android.rig.Blocks.def(block).onParam] > 0.5f

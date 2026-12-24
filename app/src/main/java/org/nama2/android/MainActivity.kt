package org.nama2.android

import android.Manifest
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Color
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.OpenableColumns
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import org.nama2.android.audio.InputCheck
import org.nama2.android.audio.InputProblem
import org.nama2.android.audio.SessionOutcome
import org.nama2.android.audio.StartMemory
import org.nama2.android.audio.StartProfile
import org.nama2.android.audio.UsbAudioCheck
import org.nama2.android.audio.UsbDriver
import org.nama2.android.audio.UsbFlowLog
import org.nama2.android.audio.UsbIface
import org.nama2.android.audio.UsbInfo
import org.nama2.android.audio.UsbProblem
import org.nama2.android.diag.AppLog
import org.nama2.android.diag.BlackBox
import org.nama2.android.midi.MidiActionKind
import org.nama2.android.midi.MidiController
import org.nama2.android.midi.PerformanceSetup
import org.nama2.android.midi.MidiTarget
import org.nama2.android.pad.PadLogic
import org.nama2.android.pad.PadTarget
import org.nama2.android.playalong.PlayerController
import org.nama2.android.rig.Blocks
import org.nama2.android.rig.DelayParamDeferral
import org.nama2.android.rig.HoldKey
import org.nama2.android.rig.HoldMode
import org.nama2.android.rig.MiniJson
import org.nama2.android.rig.Preset
import org.nama2.android.rig.FactorySounds
import org.nama2.android.rig.FactoryEffects
import org.nama2.android.rig.PresetNames
import org.nama2.android.tone.LibItem
import org.nama2.android.tone.LibKind
import org.nama2.android.tone.Library
import org.nama2.android.rig.PresetKind
import org.nama2.android.rig.PresetStore
import org.nama2.android.rig.Topology
import org.nama2.android.rig.Rig
import org.nama2.android.rig.RigHost
import org.nama2.android.rig.SceneSet
import org.nama2.android.tuner.TunerController
import org.nama2.android.ui.KnobMath
import org.nama2.android.ui.NamApp
import org.nama2.android.ui.Skin
import org.nama2.android.ui.PlayerHost
import org.nama2.android.ui.isBlockPresent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/** Stato osservabile di uno slot modello. */
class SlotState {
    var fileName by mutableStateOf<String?>(null)
    var info by mutableStateOf("")
    var slimmable by mutableStateOf(false)
    var full by mutableStateOf(false)
    var loading by mutableStateOf(false)
    /** Il profilo ha già la cassa (gear_type = amp_cab): la IR non serve. */
    var hasCab by mutableStateOf(false)
    // IR (cabinet) dopo il modello
    var irName by mutableStateOf<String?>(null)
    var irInfo by mutableStateOf("")
    var irLoading by mutableStateOf(false)
    // NAM parametrico (.pnam): controlli letti dal file; null per un NAM normale
    var pnam by mutableStateOf<org.nama2.android.rig.PnamInfo?>(null)
}

/**
 * Activity: possiede motore, permessi, file e preferenze. L'interfaccia (Jetpack Compose,
 * package org.nama2.android.ui) vede solo il contratto [PlayerHost].
 */
class MainActivity : ComponentActivity(), PlayerHost, RigHost, MidiTarget {

    private lateinit var audioManager: AudioManager
    override val irFx = SlotState()
    override val pnamFx = SlotState()
    /** Secondi esemplari dello split (7z31): IR libera 2 ([IR_FX2_SLOT]) e pedale NAM 2 ([PNAM_FX2_SLOT]). */
    override val irFx2 = SlotState()
    override val pnamFx2 = SlotState()
    /** Stato del modello dello slot: 0..1 = NAM 1/2, [PNAM_FX_SLOT] = pedale parametrico. */
    private fun modelState(slot: Int): SlotState = when (slot) { PNAM_FX_SLOT -> pnamFx; PNAM_FX2_SLOT -> pnamFx2; else -> slots[slot] }
    private fun isPedalSlot(slot: Int) = slot == PNAM_FX_SLOT || slot == PNAM_FX2_SLOT
    /** Esemplare del pedale NAM nel motore (0 primo, 1 secondo). */
    private fun pedalInst(slot: Int) = if (slot == PNAM_FX2_SLOT) 1 else 0
    /** Stato della IR dell'indice dato: 0..1 dopo i modelli, [IR_FX_SLOT] = IR libera. */
    private fun irState(slot: Int): SlotState = when (slot) { IR_FX_SLOT -> irFx; IR_FX2_SLOT -> irFx2; else -> slots[slot] }
    private lateinit var prefs: SharedPreferences

    // ------------------------------- stato dell'interfaccia -------------------------------
    override val params = mutableStateListOf<Float>()
    override var running by mutableStateOf(false)
    override var foreground by mutableStateOf(true)
    override var busy by mutableStateOf(false)
    override var message by mutableStateOf<String?>(null)

    // Hold del delay (7z20): stato dell'interfaccia (uno solo per pulsante e tasti MIDI), tasto a schermo, parametri del Delay
    // in attesa del rilascio. Il motore conferma o rifiuta in Stat.DELAY_HOLD.
    // In sola lettura: un setter di «delayHold» (setDelayHold(Z)V) si scontrerebbe nel bytecode con setDelayHold() di MidiTarget.
    override val delayHold: Boolean get() = holdActive
    private var holdActive by mutableStateOf(false)
    override var delayHoldElastic by mutableStateOf(true); private set
    override var delayHoldPending by mutableStateOf(false); private set
    private val holdKeyScreen = HoldKey()
    private val delayDeferral = DelayParamDeferral(Blocks.def(Block.DELAY).params.toSet())
    /** Si sta applicando un preset o una scena: durante l'hold i parametri del Delay aspettano il rilascio. */
    private var applyingSet = false
    /** Letture di fila con l'hold acceso nell'interfaccia e spento nel motore (riavvio, coda finita). */
    private var holdZeroPolls = 0
    /** Hold del Delay 2 (split, 7z31): stesso tasto Auto; i parametri di preset e scene entrano subito (niente attesa). */
    override val delayHold2: Boolean get() = hold2Active
    private var hold2Active by mutableStateOf(false)
    private val holdKey2 = HoldKey()
    private var hold2ZeroPolls = 0
    private val PAD2_ON = Param.fx2(Param.PAD_ON)
    private val PAD2_MODE = Param.fx2(Param.PAD_MODE)
    private val PAD2_SOLO = Param.fx2(Param.PAD_SOLO)
    private val PAD2_MUTE = Param.fx2(Param.PAD_MUTE)
    private val DELAY2_ON = Param.fx2(Param.DELAY_ON)
    override var stats by mutableStateOf(FloatArray(Stat.COUNT))
    override var inLevel by mutableFloatStateOf(0f)
    override var outLevel by mutableFloatStateOf(0f)
    override var grLevel by mutableFloatStateOf(0f)
    override var inputs by mutableStateOf(listOf(AudioDevices.SYSTEM_DEFAULT))
    override var outputs by mutableStateOf(listOf(AudioDevices.SYSTEM_DEFAULT))
    override var inputDev by mutableStateOf(AudioDevices.SYSTEM_DEFAULT)
    override var outputDev by mutableStateOf(AudioDevices.SYSTEM_DEFAULT)
    override var inputChannel by mutableIntStateOf(0)
    override var bufferBursts by mutableIntStateOf(2)
    override var minLatency by mutableStateOf(false)
    override var sampleRatePref by mutableStateOf(0)
    /** Il motore si accende da solo all'apertura dell'app (§7z56). */
    override var autoStart by mutableStateOf(false)
    override var usbDriverAll by mutableStateOf(true)
    override var usbDriverStatus by mutableStateOf<String?>(null)
    /** Buffer d'uscita automatico: parte basso e sale da solo con gli xrun (l'app ricorda il valore per scheda). */
    override var bufferAuto by mutableStateOf(true)
    /** Livello di ogni canale d'ingresso (IN1…), per vedere dove arriva la chitarra. */
    override var channelLevels by mutableStateOf<List<Float>>(emptyList())
    override var hasMicPermission by mutableStateOf(false)
    override var showSettingsDialog by mutableStateOf(false)
    override var errorDetail by mutableStateOf<String?>(null)
    override var engineStuck by mutableStateOf<String?>(null)
    private var startedAt = 0L      // per riconoscere una disconnessione subito dopo l'avvio
    private var autoRetries = 0
    private var lastUsbAddedAt = 0L // scheda USB appena collegata: un distacco subito dopo è il passaggio, non un guasto
    /** Dispositivi già presenti quando si registra [deviceCallback]: Android li ripete subito, ma non sono collegamenti nuovi. */
    private var devicesAtStart: Set<Int> = emptySet()

    /**
     * Sessione del motore: del processo, come il motore nativo e il driver USB dell'app ([UsbDriver.ofProcess], §7z49).
     * Android ricrea l'Activity con il motore acceso (pedale Bluetooth che fa anche da tastiera, lingua dell'app, carattere…):
     * tenuti qui, i dispositivi dell'avvio restano quelli veri e la nuova Activity non riavvia il motore su un altro percorso.
     * Prima, con la scheda presa dal driver dell'app, ripartiva su USB-Audio di Android, che non la vede: 10-16 s senza suono.
     */
    private object EngineSession {
        var runningIn = 0
        var runningOut = 0
        var runningRate = 0
        var runningUsb = false
    }
    // dispositivi, frequenza e tipo con cui il motore è partito
    private var runningIn by EngineSession::runningIn
    private var runningOut by EngineSession::runningOut
    private var runningRate by EngineSession::runningRate
    private var runningUsb by EngineSession::runningUsb
    private var sessionKey: String? = null // chiave di StartMemory della sessione in corso
    private var sessionStartedAt = 0L
    private var learnedRaises = 0
    private var learnedUnderruns = 0
    private var inputWarned = false        // avviso d'ingresso muto già dato in questa sessione
    private val channelPeakHold = FloatArray(8) // picchi recenti per canale (avviso «la chitarra è su INx»)
    private var usbCheckAt = 0L
    private lateinit var usbDriver: UsbDriver // scheda USB col driver dell'app (cpp/usbaudio)
    private var usbQueue: Pair<Int, Int>? = null // coda degli URB chiesta all'ultimo avvio col driver dell'app (UsbDriver.queueFor)
    private var usbKeepQueue = true              // false: l'utente ha appena scelto il buffer, vale quello (non la coda allungata dal driver)
    private val usbFlowLog = UsbFlowLog()
    private val usbRestarts = ArrayList<Long>()  // riavvii automatici recenti (UsbDriver.mayRestart)
    private var usbOpening = false
    private var usbReceiverOn = false
    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val dev: UsbDevice? = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
            else @Suppress("DEPRECATION") intent.getParcelableExtra<UsbDevice>(UsbManager.EXTRA_DEVICE)
            when (intent.action) {
                UsbDriver.ACTION_PERMISSION -> {
                    val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                    AppLog.log("USB: permesso per ${dev?.let { usbDriver.name(it) } ?: "?"} " + if (granted) "concesso" else "negato")
                    if (granted) considerUsbDriver() else dev?.let { message = T.s(R.string.usb_driver_denied_0, usbDriver.name(it)) }
                }
                UsbManager.ACTION_USB_DEVICE_ATTACHED -> {
                    AppLog.log("USB: collegato ${dev?.let { usbDriver.name(it) } ?: "?"}")
                    usbDriver.audioCards() // da adesso conta il tempo dal collegamento
                    lifecycleScope.launch { delay(4_500); considerUsbDriver() } // Android ha avuto il tempo di registrarla
                }
                UsbManager.ACTION_USB_DEVICE_DETACHED -> dev?.let { onUsbDetached(it) }
            }
        }
    }
    private val usbFirstSeen = HashMap<String, Long>()
    private val usbWarned = HashSet<String>()
    private var pendingRestart: Job? = null
    override var skin by mutableStateOf(Skin.CLASSIC_M)
    override var easy by mutableStateOf(false)
    /** Split (7z31): la fila della catena (secondi esemplari e segnaposti compresi) e l'interruttore dello split. */
    override var topology by mutableStateOf(Topology.DEFAULT)
        private set
    /** I 18 blocchi del primo esemplare in ordine di fila: le schermate che conoscono solo quelli, i preset di prima. */
    override val chainOrder: List<Int> get() = topology.order18
    /** Blocchi tolti dalla catena con un tocco in Riordina: spenti e non mostrati nella Board. */
    private var hiddenState by mutableStateOf<Set<Int>>(emptySet())
    override var hiddenBlocks: Set<Int>
        get() = hiddenState
        set(v) {
            hiddenState = v
            // il Pad sulla Board ascolta anche da spento (FREEZE congela l'istante appena suonato); fuori, zero CPU
            NativeEngine.nativeSetPadOnBoard(Block.PAD !in v)
            NativeEngine.nativeSetPadOnBoardAt(1, Block.secondOf(Block.PAD) !in v) // Pad 2 dello split (7z31)
        }
    /** Pedali grandi e scene della modalità Live. */
    override val live: org.nama2.android.rig.LiveSetup by lazy {
        org.nama2.android.rig.LiveSetup({ prefs.getString("live_setup", null) }) { prefs.edit().putString("live_setup", it).apply() }
    }
    /** Scene del suono attuale, dentro il preset globale (vedi [SceneSet]). */
    override val scenes = SceneSet()
    override var scenesVersion by mutableIntStateOf(0)
    /** Modifica dell'utente in corso ([setParam]): con «Tutte le scene» vale per tutte. */
    private var userEdit = false
    /** Azione di un tasto MIDI in corso: vale sempre e solo per la scena che si sente. */
    private var midiAction = false
    /**
     * Il FREEZE accende o spegne il Pad: è uno stato da esibizione, non entra nella scena (7z21). La scena tiene il Pad come
     * l'ha salvato; cambiando scena il Pad prende il valore della scena e il congelato continua come una coda.
     */
    private var padSwitching = false
    /** Pedaliera della vista Performance: tasti, modalità, assegnazioni (vedi [PerformanceSetup]). */
    override val perf = PerformanceSetup()
    override var perfVersion by mutableIntStateOf(0)
    /** Cambi di modalità fatti col piede: la pagina Performance mostra in grande quella nuova. */
    override var perfModeSwitches by mutableIntStateOf(0)
    override var presetsVersion by mutableIntStateOf(0)
    override var activeGlobalId by mutableStateOf<String?>(null)
    override var tunerOpen by mutableStateOf(false)
    override var padOpen by mutableStateOf(false)
    override var tutorialOpen by mutableStateOf(false)
    override var tutorialSeen by mutableStateOf(false)
        private set
    override var tone3000Slot by mutableIntStateOf(-1)
    override var tone3000Url by mutableStateOf(org.nama2.android.tone.ModelDownload.START_URL)
    override val slots = List(2) { SlotState() }

    /** Player per il play-along (creato in onCreate, dopo le preferenze). */
    override val tuner: TunerController by lazy { TunerController(prefs) }

    /** Regole della pedalboard (memoria per tipo delle saturazioni, preset). */
    private val rig by lazy { Rig(this) }

    /**
     * Footswitch FREEZE del Pad (7z21): la stessa logica per il pulsante sullo schermo e per il MIDI. Accende e spegne il Pad
     * da sé (senza la dissolvenza dello «spento a mano», e senza toccare le scene: il congelato è uno stato da esibizione).
     */
    private val padLogic by lazy {
        PadLogic(object : PadTarget {
            override fun padCommand(cmd: Int) { NativeEngine.nativePadCommand(cmd) }
            override fun padIsOn() = params[Param.PAD_ON] > 0.5f
            // acceso e spento dal FREEZE non entrano nella scena (vedi [padSwitching])
            override fun setPadOn(on: Boolean) {
                padSwitching = true
                try { rig.setParam(Param.PAD_ON, if (on) 1f else 0f) } finally { padSwitching = false }
            }
            override fun padMode() = Math.round(params[Param.PAD_MODE]).coerceIn(0, 2)
        })
    }
    /** Il FREEZE del Pad 2 (split, 7z31): la stessa logica del primo, sul secondo esemplare. */
    private val padLogic2 by lazy {
        PadLogic(object : PadTarget {
            override fun padCommand(cmd: Int) { NativeEngine.nativePadCommandAt(1, cmd) }
            override fun padIsOn() = params[Param.fx2(Param.PAD_ON)] > 0.5f
            override fun setPadOn(on: Boolean) {
                padSwitching = true
                try { rig.setParam(Param.fx2(Param.PAD_ON), if (on) 1f else 0f) } finally { padSwitching = false }
            }
            override fun padMode() = Math.round(params[Param.fx2(Param.PAD_MODE)]).coerceIn(0, 2)
        })
    }
    private fun padLogicAt(inst: Int) = if (inst == 0) padLogic else padLogic2

    private val presetStore by lazy { PresetStore(File(filesDir, "presets")) }

    /** Copie dei modelli e delle IR caricati (memoria dell'app): i preset le ritrovano sempre. Vedi [Library]. */
    private val library by lazy {
        Library(File(filesDir, "library"), mapOf(LibKind.MODEL to listOf(File(filesDir, "tone3000"), File(filesDir, "factory"))))
    }
    override val midi: MidiController by lazy { MidiController(this, prefs, midiTarget) { message = it } }

    /**
     * Le azioni dei tasti MIDI: le stesse dello schermo, ma valgono sempre e solo per la scena che si sente, anche con
     * «Tutte le scene» acceso (sul palco un tasto non deve riscrivere le altre scene).
     */
    private val midiTarget: MidiTarget = object : MidiTarget {
        private fun asMidi(f: () -> Unit) {
            val was = midiAction
            midiAction = true
            try { f() } finally { midiAction = was }
        }
        override fun toggleBlock(block: Int) = asMidi { this@MainActivity.toggleBlock(block) }
        override fun setBlockOn(block: Int, on: Boolean) = asMidi { this@MainActivity.setBlockOn(block, on) }
        override fun tapTempo() = asMidi { this@MainActivity.tapTempo() }
        override fun setParamFraction(param: Int, fraction: Float) = asMidi { this@MainActivity.setParamFraction(param, fraction) }
        override fun stepPreset(delta: Int) = asMidi { this@MainActivity.stepPreset(delta) }
        override fun selectGlobalPreset(index: Int) = asMidi { this@MainActivity.selectGlobalPreset(index) }
        override fun selectSlot(index: Int) = asMidi { this@MainActivity.selectSlot(index) }
        override fun slotIsScene(): Boolean = this@MainActivity.slotIsScene()
        override fun selectMappedSlot(index: Int) = asMidi { this@MainActivity.selectMappedSlot(index) }
        override fun toggleTuner() = asMidi { this@MainActivity.toggleTuner() }
        override fun stepScene(delta: Int) = asMidi { this@MainActivity.stepScene(delta) }
        override fun toggleRotarySpeed() = asMidi { this@MainActivity.toggleRotarySpeed() }
        override fun setRotaryFast(fast: Boolean) = asMidi { this@MainActivity.setRotaryFast(fast) }
        override fun delayHoldOn(): Boolean = this@MainActivity.delayHoldOn()
        override fun setDelayHold(on: Boolean) = asMidi { this@MainActivity.setDelayHold(on) }
        override fun nextPerformanceMode() = asMidi { this@MainActivity.nextPerformanceMode() }
        override fun padPress(nowMs: Long, hasRelease: Boolean) = asMidi { this@MainActivity.padPress(nowMs, hasRelease) }
        override fun padRelease(nowMs: Long) = asMidi { this@MainActivity.padRelease(nowMs) }
        override fun padClear() = asMidi { this@MainActivity.padClear() }
        override fun padUndo() = asMidi { this@MainActivity.padUndo() }
        // split (7z31): le azioni con stato verso l'esemplare scelto nell'assegnazione
        override fun padPressAt(inst: Int, nowMs: Long, hasRelease: Boolean) = asMidi { this@MainActivity.padPressAt(inst, nowMs, hasRelease) }
        override fun padReleaseAt(inst: Int, nowMs: Long) = asMidi { this@MainActivity.padReleaseAt(inst, nowMs) }
        override fun padClearAt(inst: Int) = asMidi { this@MainActivity.padClearAt(inst) }
        override fun padUndoAt(inst: Int) = asMidi { this@MainActivity.padUndoAt(inst) }
        override fun delayHoldOnAt(inst: Int): Boolean = this@MainActivity.delayHoldOnAt(inst)
        override fun setDelayHoldAt(inst: Int, on: Boolean) = asMidi { this@MainActivity.setDelayHoldAt(inst, on) }
        override fun tapTempoAt(inst: Int) = asMidi { this@MainActivity.tapTempoAt(inst) }
        override fun toggleRotarySpeedAt(inst: Int) = asMidi { this@MainActivity.toggleRotarySpeedAt(inst) }
        override fun setRotaryFastAt(inst: Int, fast: Boolean) = asMidi { this@MainActivity.setRotaryFastAt(inst, fast) }
        // loop station (§7z43): l'istante d'arrivo del messaggio misura il giro, non il thread principale
        override fun loopKeyPress(nowMs: Long, hasRelease: Boolean) = asMidi { loopStation.midiLoopPress(nowMs, hasRelease, midi.eventNanos) }
        override fun loopKeyRelease(nowMs: Long) = asMidi { loopStation.midiLoopRelease(nowMs) }
        override fun loopRecPress(nowMs: Long, hasRelease: Boolean) = asMidi { loopStation.midiRecPress(nowMs, hasRelease, midi.eventNanos) }
        override fun loopRecRelease(nowMs: Long) = asMidi { loopStation.midiRecRelease(nowMs) }
        // §7z47: switch di STOP della pagina e looper a 1 switch (senza pagina)
        override fun loopStopPress(nowMs: Long, hasRelease: Boolean) = asMidi { loopStation.midiStopPress(nowMs, hasRelease, midi.eventNanos) }
        override fun loopStopRelease(nowMs: Long) = asMidi { loopStation.midiStopRelease(nowMs) }
        override fun loopOnePress(nowMs: Long, hasRelease: Boolean) = asMidi { loopStation.midiOnePress(nowMs, hasRelease, midi.eventNanos) }
        override fun loopOneRelease(nowMs: Long) = asMidi { loopStation.midiOneRelease(nowMs) }
    }

    override val player: PlayerController by lazy {
        PlayerController(
            context = this, scope = lifecycleScope, prefs = prefs,
            ensureEngine = { if (!running && !busy) startEngine() },
            isEngineRunning = { running },
            onMessage = { message = it },
        )
    }

    /** Loop station (§7z43): il loop è nel motore; qui impostazioni, tasti MIDI e pagina. */
    override val loopStation: org.nama2.android.loop.LoopStation by lazy {
        org.nama2.android.loop.LoopStation(
            prefs, recorder, holdMs = { midi.holdMs }, engineRunning = { running },
            ensureEngine = { if (!running && !busy) startEngine() }, message = { message = it },
            pedalKeys = { perf.keys },
            // i tasti LOOP e del looper a 1 switch (§7z47): mai REC/PLAY né STOP
            loopTriggers = {
                (midi.mapper.mappings + perf.modes.flatMap { it.mappings })
                    .filter { it.action == org.nama2.android.midi.MidiActionKind.LOOP_STATION || it.action == org.nama2.android.midi.MidiActionKind.LOOP_ONE }
                    .map { it.trigger }
            },
            onOpenChange = { midi.loopStationOpenChanged(it) },
        ).also { ls ->
            midi.loopRecSwitch = { if (ls.isOpen) ls.recSwitch() else null }
            midi.loopStopSwitch = { if (ls.isOpen) ls.stopSwitch() else null }
        }
    }

    /** Pagina Rec: sessioni, take, ri-amplificazione, esportazione. */
    override val recorder: org.nama2.android.rec.RecordingController by lazy {
        org.nama2.android.rec.RecordingController(this, prefs, player, recHost, videoRecorder)
    }
    /** Ripresa video (CameraX) della pagina Rec: senza audio, il suono è quello del motore. */
    private val videoRecorder: org.nama2.android.rec.VideoRecorder by lazy {
        org.nama2.android.rec.VideoRecorder(this, prefs, { message = it }, { cameraPermissionLauncher.launch(Manifest.permission.CAMERA) })
    }
    private val recHost = object : org.nama2.android.rec.RecHost {
        override val engineRunning: Boolean get() = running
        override val estimatedLatencyMs: Float get() = stats.getOrElse(Stat.LATENCY_MS) { 0f }
        override val usbPathFrames: Int get() = stats.getOrElse(Stat.USB_PATH_FRAMES) { 0f }.toInt()
        override val outputName: String get() = outputDev.name
        override fun message(text: String) { message = text }
        override fun saveExport(temp: File, suggestedName: String, mime: String) {
            pendingExport = listOf(temp to suggestedName)
            if (mime == "audio/mp4") exportSaverM4a.launch(suggestedName) else exportSaverWav.launch(suggestedName)
        }
        override fun saveExportFolder(files: List<Pair<File, String>>) {
            pendingExport = files
            exportFolder.launch(null)
        }
    }
    private val tapTimes = ArrayList<Long>()

    private var startAfterPermission = false
    private var pickerSlot = 0

    // ------------------------------- permessi e file picker -------------------------------

    /** RECORD_AUDIO: su Android l'ingresso di una scheda USB passa dallo stesso permesso del microfono. */
    private val micPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            hasMicPermission = granted
            when {
                granted && startAfterPermission -> startEngine()
                !granted && !shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO) ->
                    showSettingsDialog = true // negato in modo permanente: serve passare dalle Impostazioni
                !granted -> message = T.s(R.string.without_audio_permission_interface_inp)
            }
            startAfterPermission = false
        }

    /** Fotocamera: solo per filmare nella pagina Rec (il video non porta con sé il microfono). */
    private val cameraPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted -> videoRecorder.permissionResult(granted) }

    /** Bluetooth (ricerca e collegamento dei controller MIDI). */
    private val btPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
            if (res.values.all { it }) { midi.start(canUseBluetooth = true); midi.startScan() }
            else message = T.s(R.string.without_bluetooth_permission_midi_cont)
        }

    /** Storage Access Framework: nessun permesso di archiviazione necessario. */
    private val modelPicker =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
            if (uri != null) loadModelFromUri(pickerSlot, uri, persist = true, announce = true)
        }

    private var irPickerSlot = 0
    private val irPicker =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
            if (uri != null) loadIrFromUri(irPickerSlot, uri, persist = true)
        }

    /** Registrazione di diagnosi dell'accordatore: l'utente sceglie dove salvarla (SAF, nessun permesso). */
    private var pendingWav: ByteArray? = null
    private val wavSaver =
        registerForActivityResult(ActivityResultContracts.CreateDocument("audio/wav")) { uri: Uri? ->
            val bytes = pendingWav
            pendingWav = null
            if (uri == null || bytes == null) return@registerForActivityResult
            lifecycleScope.launch {
                val ok = withContext(Dispatchers.IO) {
                    runCatching { contentResolver.openOutputStream(uri)?.use { it.write(bytes) } != null }.getOrDefault(false)
                }
                message = if (ok) "Registrazione salvata: allegala alla chat per la diagnosi" else "Impossibile salvare la registrazione"
            }
        }

    /** Esportazioni della pagina Rec: file già pronti in cache, copiati dove sceglie l'utente (SAF). */
    private var pendingExport: List<Pair<File, String>>? = null

    private fun copyExport(uri: Uri?) {
        val files = pendingExport
        pendingExport = null
        if (files == null) return
        if (uri == null) { files.forEach { it.first.delete() }; message = T.s(R.string.export_not_saved); return }
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    contentResolver.openOutputStream(uri)?.use { out -> files[0].first.inputStream().use { it.copyTo(out, 1 shl 16) } } != null
                }.getOrDefault(false).also { files.forEach { it.first.delete() } }
            }
            message = if (ok) T.s(R.string.export_saved) else T.s(R.string.couldnt_save_export)
        }
    }

    // ------------------------------- backup completo -------------------------------

    override var backupBusy by mutableStateOf(false)
    override var backupAsk by mutableStateOf(false)
    override var backupDone by mutableStateOf(false)
    private var pendingBackup: Uri? = null
    @Volatile private var skipSavePrefs = false

    private val backupSaver = registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { runBackupExport(it) }
    private val backupOpener = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) { pendingBackup = uri; backupAsk = true }
    }

    private fun presetTexts(): Map<String, String> =
        PresetKind.entries.mapNotNull { k ->
            File(filesDir, "presets/${k.key}.json").takeIf { it.exists() }?.let { f -> runCatching { k.key to f.readText() }.getOrNull() }
        }.toMap()

    override fun exportBackup() {
        if (backupBusy) return
        val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmm", java.util.Locale.US).format(java.util.Date())
        backupSaver.launch("NAM-A2-backup-$stamp.zip")
    }

    private fun runBackupExport(uri: Uri?) {
        if (uri == null) return
        savePrefs() // lo stato di adesso, non quello dell'ultima chiusura
        val prefsNow = prefs.all
        val presets = presetTexts()
        backupBusy = true
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val out = contentResolver.openOutputStream(uri) ?: throw java.io.IOException("openOutputStream")
                    out.use {
                        org.nama2.android.backup.Backup.export(
                            java.io.BufferedOutputStream(it), prefsNow, presets, library, appVersion(),
                            java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", java.util.Locale.US).format(java.util.Date()),
                        ) { s -> Uri.parse(s).takeIf { u -> u.scheme == "file" }?.path?.let { p -> File(p) } }
                    }
                }
            }
            backupBusy = false
            result.onSuccess { message = T.s(R.string.backup_saved_0, it.models + it.irs, it.presets) }
                .onFailure { message = T.s(R.string.backup_failed_0, it.message ?: it.javaClass.simpleName) }
        }
    }

    override fun importBackup() {
        if (!backupBusy) backupOpener.launch(arrayOf("application/zip", "application/octet-stream", "*/*"))
    }

    override fun restoreBackup(replace: Boolean) {
        val uri = pendingBackup
        pendingBackup = null
        backupAsk = false
        if (uri == null || backupBusy) return
        backupBusy = true
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val input = contentResolver.openInputStream(uri) ?: throw java.io.IOException("openInputStream")
                    val res = input.use {
                        org.nama2.android.backup.Backup.restore(java.io.BufferedInputStream(it), library, presetTexts(), replace) { f -> Uri.fromFile(f).toString() }
                    }
                    val dir = File(filesDir, "presets").apply { mkdirs() }
                    for ((k, text) in res.presets) {
                        val tmp = File(dir, "$k.json.tmp"); val f = File(dir, "$k.json")
                        tmp.writeText(text)
                        if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
                    }
                    if (replace) {
                        skipSavePrefs = true // all'uscita non si riscrive lo stato vecchio sopra quello ripristinato
                        val e = prefs.edit()
                        res.removePrefs.forEach { e.remove(it) }
                        for ((k, v) in res.prefs) when (v) {
                            is Int -> e.putInt(k, v); is Float -> e.putFloat(k, v); is Boolean -> e.putBoolean(k, v); is String -> e.putString(k, v)
                        }
                        e.commit()
                    }
                    res
                }
            }
            backupBusy = false
            result.onSuccess { backupDone = true }.onFailure {
                message = when ((it as? org.nama2.android.backup.Backup.BackupException)?.reason) {
                    org.nama2.android.backup.Backup.Reason.NOT_A_BACKUP, org.nama2.android.backup.Backup.Reason.CORRUPT -> T.s(R.string.backup_invalid)
                    org.nama2.android.backup.Backup.Reason.TOO_NEW -> T.s(R.string.backup_too_new)
                    else -> T.s(R.string.backup_failed_0, it.message ?: it.javaClass.simpleName)
                }
            }
        }
    }

    override fun closeAfterBackup() { finishAffinity() }

    private val exportSaverWav = registerForActivityResult(ActivityResultContracts.CreateDocument("audio/wav")) { copyExport(it) }
    private val exportSaverM4a = registerForActivityResult(ActivityResultContracts.CreateDocument("audio/mp4")) { copyExport(it) }
    private val exportFolder =
        registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree: Uri? ->
            val files = pendingExport
            pendingExport = null
            if (files == null) return@registerForActivityResult
            if (tree == null) { files.forEach { it.first.delete() }; message = T.s(R.string.export_not_saved); return@registerForActivityResult }
            lifecycleScope.launch {
                val saved = withContext(Dispatchers.IO) {
                    var n = 0
                    runCatching {
                        val parent = android.provider.DocumentsContract.buildDocumentUriUsingTree(
                            tree, android.provider.DocumentsContract.getTreeDocumentId(tree),
                        )
                        for ((f, name) in files) {
                            val mime = if (name.endsWith(".m4a")) "audio/mp4" else "audio/wav"
                            val doc = android.provider.DocumentsContract.createDocument(contentResolver, parent, mime, name) ?: continue
                            contentResolver.openOutputStream(doc)?.use { out -> f.inputStream().use { it.copyTo(out, 1 shl 16) } }
                            n++
                        }
                    }
                    files.forEach { it.first.delete() }
                    n
                }
                message = if (saved == files.size) T.s(R.string.s_0_tracks_saved, saved) else T.s(R.string.saved_0_1_tracks, saved, files.size)
            }
        }

    /** Rapporto di diagnosi (testo): l'utente sceglie dove salvarlo e lo allega alla chat. */
    private var pendingReport: String? = null
    private val reportSaver =
        registerForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri: Uri? ->
            val text = pendingReport
            pendingReport = null
            if (uri == null || text == null) return@registerForActivityResult
            lifecycleScope.launch {
                val ok = withContext(Dispatchers.IO) {
                    runCatching { contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray()) } != null }.getOrDefault(false)
                }
                message = if (ok) T.s(R.string.report_saved_attach_chat) else T.s(R.string.couldnt_save_report)
            }
        }

    /** Brani per il play-along: qualsiasi audio (SAF, nessun permesso di archiviazione). */
    private val audioPicker =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
            if (uri != null) player.open(uri)
        }

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
            AppLog.log("Dispositivi audio collegati: " + addedDevices.joinToString { describeDevice(it) })
            // alla registrazione del callback Android ripete i dispositivi già presenti (anche dopo un'Activity ricreata):
            // non sono schede appena collegate (§7z49)
            val usbAdded = addedDevices.any { it.type in DeviceTypes.USB && it.id !in devicesAtStart }
            if (usbAdded) lastUsbAddedAt = SystemClock.elapsedRealtime()
            refreshDevices(autoSelectUsb = !running || usbAdded)
            // Motore acceso sul telefono e scheda USB appena collegata: si passa alla scheda. Prima l'interfaccia la mostrava
            // scelta ma il suono restava sul telefono, oppure Android staccava gli stream e compariva «scollegato».
            if (usbAdded && (running || busy) && (inputDev.id != runningIn || outputDev.id != runningOut)) {
                AppLog.log("Scheda USB collegata con il motore acceso: riavvio su ${outputDev.name}")
                if (busy) restartQueued = true // un avvio in corso con i dispositivi di prima: si rifà appena finisce
                else {
                    // nessun avviso al collegamento (solo nel rapporto): disturbava a ogni cuffia o scheda
                    AppLog.log("Passaggio alla scheda collegata: ${outputDev.name}")
                    restartEngine()
                }
            }
        }
        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
            AppLog.log("Dispositivi audio scollegati: " + removedDevices.joinToString { describeDevice(it) })
            refreshDevices(autoSelectUsb = false)
        }
    }


    // ------------------------------------- ciclo di vita -------------------------------------

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppLog.init(filesDir)
        BlackBox.init(this, appBuild())
        AppLog.log("App aperta: versione ${appBuild()}, ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}" +
            (if (savedInstanceState != null) " (ricreata dal sistema)" else ""))
        AppLog.interruptedOp?.let { AppLog.log("ATTENZIONE: l'esecuzione precedente è finita durante: $it") }
        AppLog.log("Uscite precedenti del processo:\n" + exitReasonsText())
        audioManager = getSystemService(AUDIO_SERVICE) as AudioManager
        prefs = getSharedPreferences("nam_a2_player", MODE_PRIVATE)
        // tutorial (§7z57): al primo accesso si apre da solo, anche a chi aggiorna, finché non lo si chiude o salta una volta
        tutorialSeen = prefs.getBoolean("tutorial_seen", false)
        tutorialOpen = !tutorialSeen
        usbDriver = UsbDriver.ofProcess(this) // uno per processo (§7z49): in un'Activity ricreata la scheda aperta resta sua
        usbDriverAll = prefs.getBoolean("usb_driver_all", true)

        // Skin: la scelta salvata ("skin" = indice di Skin), alla prima installazione Classic M. Minimal e Notte non si
        // scelgono più (§7z29): chi le usava, anche col vecchio booleano skin_night, parte con Classic M. Il valore salvato
        // non si riscrive: se le due skin tornassero nella scelta, ognuno ritroverebbe la sua.
        skin = Skin.fromId(prefs.getInt("skin", Skin.CLASSIC_M.ordinal))

        // Ripristina e invia al motore tutti i parametri salvati
        for (i in 0 until Param.COUNT) {
            // il blend in serie non esiste più: valore fisso 1 anche se una versione precedente ne aveva salvato un altro
            val v = if (i == Param.AMP_SERIAL_BLEND) Param.DEFAULTS[i] else prefs.getFloat("p_$i", Param.DEFAULTS[i])
            params.add(v)
            NativeEngine.nativeSetParam(i, v)
        }
        @Suppress("UNCHECKED_CAST")
        rig.restoreMemories(MiniJson.parse(prefs.getString("type_mem", null) ?: "") as? Map<String, Any?>)
        // scene del suono attuale, anche non ancora salvate: l'app si riapre sulla stessa scena
        if (!scenes.loadWork(prefs.getString("scenes_work", null))) scenes.reset { params[it] }
        scenes.syncActive { params[it] }
        // pedaliera della vista Performance
        perf.load(prefs.getString("perf_setup", null))
        pushPerf()
        // fila dello split (7z31); prima c'era solo l'ordine dei 18 blocchi: secondi esemplari in fondo, split spento
        // (se l'ordine salvato non è quello della fila, per esempio dopo il ripristino di un backup di prima, vale l'ordine)
        val savedOrder = Blocks.parseOrder(prefs.getString("chain_order", null)) ?: Block.DEFAULT_ORDER
        topology = Topology.parse(prefs.getString("chain_topo", null), prefs.getBoolean("split_on", false))
            ?.takeIf { it.order18 == savedOrder } ?: Topology.fromOrder(savedOrder)
        NativeEngine.nativeSetChainTopology(topology.items.toIntArray(), topology.split)
        // prima volta con questa versione: visibili i blocchi di base, più quelli già accesi. I blocchi nati dopo l'elenco
        // salvato (il Pad, 2/12) restano fuori dalla Board, come in un'app appena installata: si aggiungono dalla vista Setup
        // (il Pad sulla Board ascolta di continuo e in Live mostra la barra FREEZE)
        // i secondi esemplari dello split (7z31) nascono fuori dalla Board, salvo quelli già accesi
        val knownBlocks = prefs.getInt("hidden_blocks_count", Block.PAD).coerceIn(0, Block.ALL)
        hiddenBlocks = prefs.getString("hidden_blocks", null)?.let { t -> t.split(',').mapNotNull { it.trim().toIntOrNull() }.filter { it in 0 until Block.ALL }.toSet() + (knownBlocks until Block.ALL) }
            ?: ((0 until Block.COUNT).filter { it !in org.nama2.android.rig.LiveSetup.DEFAULT_PRESENT && params[Blocks.def(it).onParam] <= 0.5f } +
                (Block.B2_BASE until Block.ALL).filter { params[Blocks.def(it).onParam] <= 0.5f }).toSet()
        saveHiddenBlocks()
        activeGlobalId = prefs.getString("active_global", null)
        prefs.edit().remove("active_board").apply()
        bufferBursts = prefs.getInt("buffer_bursts", 2)
        bufferAuto = prefs.getBoolean("buffer_auto", true) // da questa versione il buffer è automatico, salvo scelta fissa
        minLatency = prefs.getBoolean("min_latency", false)
        sampleRatePref = prefs.getInt("sample_rate_pref", 0)
        inputChannel = prefs.getInt("input_channel", 0)
        pnamFx.full = prefs.getBoolean("slot_full_$PNAM_FX_SLOT", false)
        pnamFx2.full = prefs.getBoolean("slot_full_$PNAM_FX2_SLOT", false)
        slots.forEachIndexed { i, s -> s.full = prefs.getBoolean("slot_full_$i", false) } // default A2-Lite: bassa CPU e latenza
        // fuori dal thread principale: aspetta il motore, che potrebbe essere occupato (Activity ricreata durante un avvio)
        slots.forEachIndexed { i, s -> val v = if (s.full) 1f else 0f; EngineCommands.queue.submit("dimensione modello ${i + 1}", op = { NativeEngine.nativeSetModelSize(i, v) }) }
        // Activity ricreata dal sistema con il processo vivo: il motore (unico per il processo) può essere ancora acceso
        syncRunningWithEngine()

        hasMicPermission = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        devicesAtStart = audioManager.getDevices(AudioManager.GET_DEVICES_ALL).map { it.id }.toSet()
        audioManager.registerAudioDeviceCallback(deviceCallback, Handler(Looper.getMainLooper()))
        updateUsbStatus() // Activity ricreata con la scheda aperta col driver dell'app: lo stato torna nella pagina Audio
        refreshDevices(autoSelectUsb = true)
        registerUsbReceiver()
        usbDriver.audioCards() // schede già collegate: il driver dell'app parte dopo 4 s se Android non le registra
        watchAudioMode()

        installFactorySounds()
        installFactoryEffects()
        installMattfigPack()

        // Ricarica i modelli usati l'ultima volta
        prefs.getString("model_uri_$PNAM_FX_SLOT", null)?.let { loadModelFromUri(PNAM_FX_SLOT, Uri.parse(it), persist = false) }
        prefs.getString("model_uri_$PNAM_FX2_SLOT", null)?.let { loadModelFromUri(PNAM_FX2_SLOT, Uri.parse(it), persist = false) }
        for (slot in 0..1) {
            prefs.getString("model_uri_$slot", null)?.let { loadModelFromUri(slot, Uri.parse(it), persist = false) }
            prefs.getString("ir_uri_$slot", null)?.let { loadIrFromUri(slot, Uri.parse(it), persist = false) }
        }
        prefs.getString("ir_uri_$IR_FX_SLOT", null)?.let { loadIrFromUri(IR_FX_SLOT, Uri.parse(it), persist = false) }
        prefs.getString("ir_uri_$IR_FX2_SLOT", null)?.let { loadIrFromUri(IR_FX2_SLOT, Uri.parse(it), persist = false) }

        player.poll() // crea il player (ricarica l'ultimo brano) e legge lo stato iniziale
        midi.start(canUseBluetooth = hasBluetoothPermission()) // controller USB + ultimo Bluetooth
        usbDriver.setMidiSink(midi) // la presa MIDI della scheda col driver dell'app (§7z50)

        easy = prefs.getBoolean("easy", false)
        delayHoldElastic = prefs.getBoolean("delay_hold_elastic", true)
        AppLog.interruptedOp?.let {
            message = "L'ultima volta l'app si è chiusa durante: $it. In caso di problemi inviaci il rapporto (pagina Audio)."
        }
        applySystemBars(skin.dark, resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE)
        setContent { NamApp(this) }
        autoStartEngine(fresh = savedInstanceState == null)
    }

    override fun onStart() {
        super.onStart()
        foreground = true
        AppLog.log("App in primo piano (motore ${if (running) "acceso" else "spento"})")
        val why = restartOnForeground
        if (why != null && !inCall(audioManager.mode) && !running && !busy) restartAfterPause(why)
    }

    override fun onStop() {
        AppLog.log("App in secondo piano (motore ${if (running) "acceso" else "spento"})")
        foreground = false
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        // L'utente potrebbe aver concesso il permesso dalle Impostazioni
        hasMicPermission = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        runCatching { videoRecorder.refreshPermission() }
    }

    /** I tocchi finiscono nella scatola nera: ridisegnare lo schermo è lavoro per il telefono, e le pause dell'audio vanno spiegate. */
    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        if (running && ev.actionMasked == android.view.MotionEvent.ACTION_DOWN) BlackBox.note("tocco")
        return super.dispatchTouchEvent(ev)
    }

    override fun onPause() {
        super.onPause()
        if (!skipSavePrefs) savePrefs()
    }

    /** Scrive nelle preferenze lo stato attuale (valori degli effetti, ordine, memorie). Non dopo un ripristino del backup. */
    private fun savePrefs() {
        val e = prefs.edit()
        params.forEachIndexed { i, v -> e.putFloat("p_$i", v) }
        e.putString("type_mem", MiniJson.write(rig.memoriesJson()))
        e.putString("scenes_work", scenes.workJson())
        e.putString("chain_order", Blocks.formatOrder(chainOrder))
        e.putString("chain_topo", topology.format()).putBoolean("split_on", topology.split)
        e.putBoolean("min_latency", minLatency).putInt("buffer_bursts", bufferBursts).putBoolean("buffer_auto", bufferAuto)
            .putInt("input_channel", inputChannel).apply()
    }

    override fun onDestroy() {
        audioManager.unregisterAudioDeviceCallback(deviceCallback)
        if (usbReceiverOn) { runCatching { unregisterReceiver(usbReceiver) }; usbReceiverOn = false }
        unwatchAudioMode()
        // Il controller MIDI appartiene a questa Activity (comanda lei): va chiuso anche quando viene ricreata (lingua
        // dell'app, carattere…), altrimenti il vecchio resterebbe collegato e in attesa del Bluetooth accanto al nuovo.
        usbDriver.setMidiSink(null) // il driver è del processo: la presa MIDI passerà al controller della nuova Activity
        runCatching { midi.stop() }
        AppLog.log("Chiusura dell'Activity (definitiva: $isFinishing, motore ${if (running) "acceso" else "spento"})")
        // Il motore nativo è un singleton: lo fermiamo solo se l'utente chiude davvero l'app. Mai sul thread
        // principale: se il sistema audio non risponde, l'arresto potrebbe bloccarsi (e l'app andrebbe in ANR).
        if (isFinishing) {
            runCatching { recorder.onEngineStopping() } // le take in corso vengono chiuse e salvate
            runCatching { videoRecorder.release() }
            AppLog.beginOp("arresto alla chiusura dell'app")
            val stopper = Thread {
                NativeEngine.nativeStop()
                UsbDriver.logSession("app chiusa")
                usbDriver.closeNow() // la scheda col driver dell'app torna ad Android
                AppLog.endOp()
                AppLog.log("Motore fermato alla chiusura")
            }
            stopper.start()
            // Si aspetta (al massimo 2,5 s, sotto la soglia ANR) che gli stream siano chiusi: se il processo
            // venisse terminato a metà, la scheda USB resterebbe occupata e la riapertura si bloccherebbe.
            runCatching { stopper.join(2_500) }
        }
        super.onDestroy()
    }

    // ------------------------------- implementazione di PlayerHost -------------------------------

    /** Chiamata ~10 Hz dalla UI: statistiche e meter dal motore (lock-free). */
    override fun poll() {
        val buf = FloatArray(Stat.COUNT)
        NativeEngine.nativeGetStats(buf)
        stats = buf
        inLevel = max(buf[Stat.INPUT_PEAK], inLevel * 0.75f)
        outLevel = max(buf[Stat.OUTPUT_PEAK], outLevel * 0.75f)
        grLevel = max(buf[Stat.COMP_GR], grLevel * 0.8f)
        player.level = max(buf[Stat.PLAYER_PEAK], player.level * 0.75f)
        player.poll()
        recorder.poll()
        if (running && !busy && buf[Stat.STATE] == 2f) onDeviceDisconnected()
        else if (running && !busy && buf[Stat.STATE] == 0f) onEngineStoppedOutside()
        if (delayHold) {
            // 3 = rifiutato (delay spento e muto, o coda finita); 0 più volte di fila = motore riavviato o fermo
            val hs = buf[Stat.DELAY_HOLD].toInt()
            when {
                hs == 3 -> endDelayHoldFromEngine(refused = true)
                hs == 0 && (!running || ++holdZeroPolls >= 3) -> endDelayHoldFromEngine(refused = false)
                hs != 0 -> holdZeroPolls = 0
            }
        }
        if (hold2Active) {
            val hs = buf[Stat.DELAY_HOLD2].toInt()
            when {
                hs == 3 -> endDelayHold2FromEngine(refused = true)
                hs == 0 && (!running || ++hold2ZeroPolls >= 3) -> endDelayHold2FromEngine(refused = false)
                hs != 0 -> hold2ZeroPolls = 0
            }
        }
        if (running) {
            val pk = FloatArray(8)
            NativeEngine.nativeGetChannelPeaks(pk)
            for (c in 0 until 8) channelPeakHold[c] = max(pk[c], channelPeakHold[c] * 0.97f) // memoria di ~3 s
            val n = buf[Stat.INPUT_CHANNELS].toInt().coerceIn(1, 8)
            channelLevels = List(n) { c -> max(pk[c], channelLevels.getOrElse(c) { 0f } * 0.75f) }
            checkInput(buf)
            learnFromStats(buf)
            if (buf[Stat.USB_DIRECT] > 0.5f) usbFlowLog.line(SystemClock.elapsedRealtime(), buf)?.let { AppLog.log(it) }
            BlackBox.environment(this, SystemClock.elapsedRealtime(), foreground)
        } else {
            BlackBox.idle()
            if (channelLevels.isNotEmpty()) channelLevels = emptyList()
        }
        val now = SystemClock.elapsedRealtime()
        if (now - usbCheckAt > 3000) { usbCheckAt = now; checkUsb() }
    }

    // ------------------------------- ingresso muto, schede non riconosciute -------------------------------

    /**
     * Ingresso che non porta niente (rapporti del 6/11: Xiaomi + EVO8 con solo zeri, Cube Baby su S24): si dice una volta per
     * sessione il motivo più probabile invece di lasciare l'utente davanti a un'app «accesa» e muta. Regole in [InputCheck].
     */
    private fun checkInput(s: FloatArray) {
        if (inputWarned || busy || inputDev.id == AudioDevices.NONE_ID) return // «Nessuno»: il silenzio è voluto
        val zeroMs = s[Stat.INPUT_ZERO_MS]
        val silenced = zeroMs >= InputCheck.ZERO_MS && silencedBySystem(s) // la domanda ad Android solo quando serve
        val d = InputCheck.diagnose(SystemClock.elapsedRealtime() - startedAt, zeroMs, s[Stat.INPUT_FLOW], silenced,
            channelPeakHold, s[Stat.INPUT_CHANNEL_USED].toInt())
        if (d.problem == InputProblem.NONE) return
        inputWarned = true
        AppLog.log("Ingresso: ${d.problem} (canale ${d.channel + 1}, zero ${zeroMs.toInt()} ms, flusso ${s[Stat.INPUT_FLOW].toInt()} %)")
        message = when (d.problem) {
            InputProblem.NO_DATA -> T.s(R.string.input_no_data)
            InputProblem.SILENCED_BY_SYSTEM -> T.s(R.string.input_silenced_by_android)
            InputProblem.OTHER_CHANNEL -> T.s(R.string.input_signal_on_in_0, d.channel + 1)
            InputProblem.ALL_ZERO -> T.s(R.string.input_all_zero)
            InputProblem.NONE -> null
        }
    }

    /**
     * Android sta silenziando la nostra cattura: un'altra app usa il microfono (assistente, chiamata, registrazione dello
     * schermo) o l'accesso al microfono è spento. Le configurazioni delle registrazioni attive dicono la sorgente e se il
     * client è silenziato; la nostra sorgente dipende dal modo d'avvio (VOICE_PERFORMANCE nei primi quattro, MIC negli altri).
     */
    private fun silencedBySystem(s: FloatArray): Boolean = runCatching {
        val source = if (s[Stat.ATTEMPT].toInt() in 1..4) 10 else 1 // MediaRecorder.AudioSource.VOICE_PERFORMANCE / MIC
        audioManager.activeRecordingConfigurations.any { it.isClientSilenced && it.clientAudioSource == source }
    }.getOrDefault(false)

    /** Dispositivi USB collegati con le loro interfacce (nessun permesso: solo descrittori già letti da Android). */
    private fun usbDevicesInfo(): List<UsbInfo> = runCatching {
        val um = getSystemService(USB_SERVICE) as android.hardware.usb.UsbManager
        um.deviceList.values.map { d ->
            UsbInfo(
                runCatching { d.productName }.getOrNull() ?: d.deviceName, d.vendorId, d.productId,
                (0 until d.interfaceCount).map { i ->
                    val f = d.getInterface(i)
                    var ins = 0
                    var outs = 0
                    for (e in 0 until f.endpointCount) {
                        if (f.getEndpoint(e).direction == android.hardware.usb.UsbConstants.USB_DIR_IN) ins++ else outs++
                    }
                    UsbIface(f.interfaceClass, f.interfaceSubclass, f.interfaceProtocol, ins, outs)
                },
            )
        }
    }.getOrDefault(emptyList())

    /** Opzioni sviluppatore › «Disattiva routing audio USB» (null = non leggibile su questo telefono). */
    private fun usbRoutingDisabled(): Boolean? =
        runCatching { Settings.Secure.getInt(contentResolver, "usb_audio_automatic_routing_disabled", 0) == 1 }.getOrNull()

    /**
     * Scheda collegata via USB ma assente fra i dispositivi audio di Android: il problema è prima dell'app (corrente,
     * modalità della scheda, impostazione di Android) e si dice quale. Android registra la scheda qualche istante dopo il
     * collegamento: si avvisa solo se dopo 4 s non c'è ancora, e una volta per scheda.
     */
    private fun checkUsb() {
        considerUsbDriver()
        if (usbDriver.isOpen || usbOpening) return // la scheda la usa il driver dell'app: Android non la vede apposta
        val devs = usbDevicesInfo()
        val now = SystemClock.elapsedRealtime()
        usbFirstSeen.keys.retainAll(devs.map { it.key }.toSet())
        for (d in devs) usbFirstSeen.putIfAbsent(d.key, now)
        if (devs.isEmpty()) { usbWarned.clear(); return }
        val registered = (inputs + outputs).any { it.isUsb }
        val (problem, dev) = UsbAudioCheck.check(devs, registered, usbRoutingDisabled())
        if (problem == UsbProblem.NONE || dev == null) return
        if (now - (usbFirstSeen[dev.key] ?: now) < 4000) return
        if (!usbWarned.add(dev.key + problem)) return
        AppLog.log("USB: $problem · ${UsbAudioCheck.describe(dev)}")
        message = when (problem) {
            UsbProblem.NOT_REGISTERED -> T.s(R.string.usb_not_registered_0, dev.name)
            UsbProblem.ROUTING_DISABLED -> T.s(R.string.usb_routing_disabled_0, dev.name)
            UsbProblem.VENDOR_MODE -> T.s(R.string.usb_vendor_mode_0, dev.name)
            UsbProblem.NONE -> null
        }
    }

    // ------------------------------- memoria per scheda (StartMemory) -------------------------------

    private val memoryStamp by lazy {
        val code = runCatching { packageManager.getPackageInfo(packageName, 0).longVersionCode }.getOrDefault(0L)
        "$code-${Build.FINGERPRINT.hashCode()}"
    }

    private fun loadProfile(key: String): StartProfile = StartMemory.decode(prefs.getString(key, null), memoryStamp) ?: StartProfile()

    private fun saveProfile(key: String, p: StartProfile) {
        prefs.edit().putString(key, StartMemory.encode(p, memoryStamp)).apply()
    }

    private fun outcome(s: FloatArray, seconds: Double) = SessionOutcome(
        attempt = s[Stat.ATTEMPT].toInt() - 1,
        systemEvents = s[Stat.START_SYSTEM_EVENTS].toInt(),
        bufferAuto = s[Stat.BUFFER_AUTO] > 0.5f,
        minLatency = minLatency,
        bursts = if (s[Stat.FRAMES_PER_BURST] > 0f) (s[Stat.BUFFER_FRAMES] / s[Stat.FRAMES_PER_BURST]).roundToInt() else 0,
        raises = s[Stat.BUFFER_RAISES].toInt(),
        margin = s[Stat.BRIDGE_MARGIN].toInt(),
        underruns = s[Stat.INPUT_UNDERRUNS].toInt(),
        seconds = seconds,
    )

    /** A motore acceso: un buffer alzato o un margine aumentato si ricordano subito (anche se poi l'app viene chiusa). */
    private fun learnFromStats(s: FloatArray) {
        val key = sessionKey ?: return
        val raises = s[Stat.BUFFER_RAISES].toInt()
        val und = s[Stat.INPUT_UNDERRUNS].toInt()
        if (raises == learnedRaises && und == learnedUnderruns) return
        learnedRaises = raises
        learnedUnderruns = und
        saveProfile(key, StartMemory.afterSession(loadProfile(key), outcome(s, seconds = 0.0)))
    }

    /** Fine sessione: quello che si è imparato su queste schede (modo d'avvio, buffer, margine) resta per la prossima volta. */
    private fun endSession() {
        val key = sessionKey ?: return
        sessionKey = null
        val s = FloatArray(Stat.COUNT).also { NativeEngine.nativeGetStats(it) }
        val secs = (SystemClock.elapsedRealtime() - sessionStartedAt) / 1000.0
        val p = StartMemory.afterSession(loadProfile(key), outcome(s, secs))
        saveProfile(key, p)
        AppLog.log("Fine sessione (${secs.roundToInt()} s): buffer ${outcome(s, secs).bursts} burst, aumenti ${s[Stat.BUFFER_RAISES].toInt()}, " +
            "margine ${s[Stat.BRIDGE_MARGIN].toInt()} frame, buchi ${s[Stat.INPUT_UNDERRUNS].toInt()}; ricordo: modo ${p.attempt + 1}, " +
            "buffer ${p.bursts}, margine ${p.margin}")
    }

    /**
     * Il motore si è fermato senza passare dall'interfaccia: dopo qualche minuto in secondo piano Android ferma il
     * servizio di guardia, che chiude gli stream (vedi EngineGuardService). Prima l'interfaccia restava su «acceso»
     * senza suono; ora lo dice e, se l'utente l'aveva acceso, riparte da solo appena si torna nell'app.
     */
    private fun onEngineStoppedOutside() {
        running = false
        AppLog.log("Motore fermato fuori dall'interfaccia (app in secondo piano: servizio fermato dal sistema)")
        runCatching { recorder.onEngineStopping() } // una take in corso è già chiusa: qui si salva nella sessione
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) restartAfterPause(stoppedBySystem)
        else restartOnForeground = stoppedBySystem
    }

    /** Allinea l'interfaccia al motore nativo (che sopravvive alla ricreazione dell'Activity). */
    private fun syncRunningWithEngine() {
        val st = FloatArray(Stat.COUNT)
        NativeEngine.nativeGetStats(st) // senza lock
        if (st[Stat.STATE] == 1f) {
            running = true
            startedAt = SystemClock.elapsedRealtime() - 60_000 // non è un avvio appena fatto: niente tentativi automatici
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            AppLog.log("Motore già acceso: interfaccia allineata")
        }
    }

    /**
     * Modifica dell'utente: il cambio di tipo di una saturazione passa dalla memoria per tipo. Il Delay spento a mano (pedale,
     * MIDI, pagina) termina l'hold: niente suono infinito a pedale spento. Una scena che lo spegne no (decisione 7z20).
     * Il Pad spento a mano (riquadro, interruttore della pagina, MIDI on/off, blocco tolto dalla catena) fa sfumare il congelato.
     */
    override fun setParam(id: Int, value: Float) {
        if (id == Param.DELAY_ON && value <= 0.5f && delayHold && !applyingSet) setDelayHold(false)
        if (id == Param.PAD_ON && value <= 0.5f && params[Param.PAD_ON] > 0.5f) padLogic.onManualSwitch(false)
        // i secondi esemplari dello split (7z31): Pad 2 spento a mano, Delay 2 spento durante l'hold
        if (id == PAD2_ON && value <= 0.5f && params[PAD2_ON] > 0.5f) padLogic2.onManualSwitch(false)
        if (id == DELAY2_ON && value <= 0.5f && hold2Active && !applyingSet) setDelayHold2(false)
        // Solo pad (7z32) e Mute on bypass (7z51) si escludono con Auto: scegliendo Auto gli switch si spengono
        if ((id == Param.PAD_MODE || id == PAD2_MODE) && Math.round(value) == org.nama2.android.pad.PadMode.AUTO) {
            val off = if (id == Param.PAD_MODE) listOf(Param.PAD_SOLO, Param.PAD_MUTE) else listOf(PAD2_SOLO, PAD2_MUTE)
            off.forEach { if (params[it] > 0.5f) setParam(it, 0f) }
        }
        val was = userEdit
        userEdit = true
        try { rig.setParam(id, value) } finally { userEdit = was }
    }

    override fun param(id: Int): Float = params[id]

    override fun setParamRaw(id: Int, value: Float) {
        if (id !in 0 until Param.COUNT) return
        val changed = params[id] != value
        params[id] = value
        // la scena che si sente resta uguale ai valori (anche a quelli del Delay che aspettano il rilascio dell'hold); con
        // «Tutte le scene» una modifica fatta sullo schermo va in tutte
        if (!padSwitching && scenes.note(id, value, all = userEdit && !midiAction && scenes.editAll)) scenesVersion++
        if (delayHold && delayDeferral.covers(id)) {
            // hold attivo: il Delay di un preset o di una scena entra al rilascio (il loop non si piega né cambia volume);
            // una manopola toccata a mano vale subito e il valore in attesa non serve più
            if (applyingSet) {
                if (changed) { delayDeferral.hold(id, value); delayHoldPending = true } // uguale: il motore ce l'ha già
                return
            }
            delayDeferral.forget(id); delayHoldPending = !delayDeferral.isEmpty
        }
        NativeEngine.nativeSetParam(id, value) // lock-free: sicuro dal main thread
        if (changed && id in Param.IR_LEN_IDS) applyIrLengths()
    }

    /**
     * Selettore di lunghezza delle IR: il motore rifà le IR caricate (ricampionamento e FFT nella coda dei comandi, mai nel
     * thread audio; mentre si suona passa dalla vecchia alla nuova con una dissolvenza). Con onceKey più cambi ravvicinati
     * (preset, backup) diventano un solo comando, che legge la scelta più recente.
     */
    private fun applyIrLengths() {
        EngineCommands.queue.submit("lunghezza IR", onceKey = "ir_len", op = { NativeEngine.nativeApplyIrLengths() }) { r ->
            if (r.getOrDefault(false)) for (slot in 0..IR_FX2_SLOT) if (irState(slot).irName != null) refreshIrInfo(slot)
        }
    }

    // ------------------------------------- pedalboard -------------------------------------

    override fun currentOrder(): List<Int> = chainOrder

    /** Ordine dei 18 blocchi del primo esemplare: prende i loro posti nella fila (segnaposti e secondi esemplari restano fermi). */
    override fun applyOrder(order: List<Int>) {
        if (!Block.isValid(order)) return
        if (order == chainOrder) return
        applyTopology(topology.reorder(order) ?: Topology.fromOrder(order))
    }

    override fun currentTopology(): Topology = topology

    override fun applyTopology(t: Topology) {
        if (t == topology) return
        topology = t
        NativeEngine.nativeSetChainTopology(t.items.toIntArray(), t.split) // dissolvenza di 5 ms nel motore: niente click
        prefs.edit().putString("chain_topo", t.format()).putBoolean("split_on", t.split)
            .putString("chain_order", Blocks.formatOrder(t.order18)).apply()
    }

    /** La prima accensione dispone i lati (split davanti al primo NAM, l'altro NAM a destra); dopo cambia solo l'interruttore. */
    override fun setSplit(on: Boolean) {
        if (on == topology.split) return
        applyTopology(if (on) topology.switchedOn { b -> isBlockPresent(b) } else topology.withSplit(false))
        message = T.s(if (on) R.string.split_on_msg else R.string.split_off_msg)
    }

    /** Un secondo esemplare entra nella Board: in fondo al lato destro con lo split acceso, altrimenti subito dopo il primo. */
    override fun addSecond(block: Int, section: Int) {
        if (block !in 0 until Block.ALL || Block.kindOf(block) !in Block.FX_KINDS) return
        val t = topology
        val placed = if (t.split) t.toSectionEnd(block, section) else if (block >= Block.B2_BASE) t.placeAfter(block, Block.kindOf(block)) else null
        placed?.let { applyTopology(it) }
        setBlockPresent(block, true)
    }

    /** «Copia su …»: le impostazioni dell'effetto [kind] dall'esemplare [from] all'altro (non l'interruttore, non il MIDI). */
    override fun copyEffect(kind: Int, from: Int) {
        val d = Blocks.def(kind)
        val to = 1 - from
        // prima il tipo (le saturazioni ricordano i valori per tipo), poi il resto: vincono i valori copiati
        val ids = (d.params - d.onParam).sortedBy { if (it == d.typeParam) 0 else 1 }
        val was = userEdit
        userEdit = true
        try { for (id in ids) rig.setParam(Param.fx(id, to), params[Param.fx(id, from)]) } finally { userEdit = was }
        // IR libera e pedale NAM: anche il file (il pedale rimette i suoi valori dopo il caricamento: poi entrano quelli copiati)
        when (kind) {
            Block.IR -> {
                val a = if (from == 0) IR_FX_SLOT else IR_FX2_SLOT
                val b = if (from == 0) IR_FX2_SLOT else IR_FX_SLOT
                val uri = prefs.getString("ir_uri_$a", null)
                if (uri != null) loadIrFromUri(b, Uri.parse(uri), persist = true) else if (irState(b).irName != null) clearIr(b)
            }
            Block.PNAM -> {
                val a = if (from == 0) PNAM_FX_SLOT else PNAM_FX2_SLOT
                val b = if (from == 0) PNAM_FX2_SLOT else PNAM_FX_SLOT
                val uri = prefs.getString("model_uri_$a", null)
                if (uri != null) {
                    pendingPedalCopy[b] = (0 until Param.PNAM_MAX_CONTROLS).map { params[Param.pnamControl(pedalControls(a), it)] }
                    loadModelFromUri(b, Uri.parse(uri), persist = true)
                } else if (modelState(b).fileName != null) clearSlot(b)
            }
        }
        message = T.s(R.string.copied_to_0, Blocks.def(if (to == 0) kind else Block.secondOf(kind)).name)
    }

    /** Controlli del pedale NAM copiati con «Copia su…» mentre il file si carica: entrano dopo i valori di serie del file. */
    private val pendingPedalCopy = HashMap<Int, List<Float>>()

    /** Istanza dei controlli (Param.pnamControl) del pedale NAM dello slot [slot]. */
    private fun pedalControls(slot: Int) =
        if (slot == PNAM_FX2_SLOT) org.nama2.android.rig.PnamInfo.PEDAL2_INSTANCE else org.nama2.android.rig.PnamInfo.PEDAL_INSTANCE

    override fun moveBlock(block: Int, delta: Int) = applyOrder(Blocks.move(chainOrder, block, delta))

    /** «Ordine predefinito»: la catena di serie, split spento (i secondi esemplari restano dove sono sulla Board o fuori). */
    override fun resetChainOrder() = applyTopology(Topology.DEFAULT)

    override fun setBlockPresent(block: Int, present: Boolean) {
        if (block !in 0 until Block.ALL) return
        hiddenBlocks = if (present) hiddenBlocks - block else hiddenBlocks + block
        if (!present) setParam(Blocks.def(block).onParam, 0f) // un blocco tolto non suona
        saveHiddenBlocks()
    }

    /** Con l'elenco anche quanti blocchi esistevano: un aggiornamento che ne aggiunge uno nuovo lo lascia fuori dalla Board. */
    private fun saveHiddenBlocks() {
        prefs.edit().putString("hidden_blocks", hiddenBlocks.sorted().joinToString(",")).putInt("hidden_blocks_count", Block.ALL).apply()
    }

    override fun modelsSnapshot(): List<Map<String, Any?>> = (0..1).mapNotNull { slot ->
        val uri = prefs.getString("model_uri_$slot", null) ?: return@mapNotNull null
        mapOf("slot" to slot, "uri" to uri, "name" to slots[slot].fileName, "full" to slots[slot].full,
            "irUri" to prefs.getString("ir_uri_$slot", null), "irName" to slots[slot].irName)
    } + listOfNotNull(
        // IR libera: voce con slot 2 e solo la parte IR
        prefs.getString("ir_uri_$IR_FX_SLOT", null)?.let { mapOf("slot" to IR_FX_SLOT, "irUri" to it, "irName" to irFx.irName) },
        // IR libera 2 (split): slot 3
        prefs.getString("ir_uri_$IR_FX2_SLOT", null)?.let { mapOf("slot" to IR_FX2_SLOT, "irUri" to it, "irName" to irFx2.irName) },
    )

    /**
     * Suoni di serie (modalità Easy): copia il modello A2 incluso e crea tre preset globali che lo usano. Una volta sola.
     * Con l'app vuota (nessun preset, nessun modello) li carica subito; se c'è già qualcosa (aggiornamento, prove fatte)
     * li aggiunge soltanto all'elenco, senza toccare il suono attuale. Chi li ha cancellati non li ritrova.
     */
    private fun installFactorySounds() {
        if (prefs.getBoolean("factory_v2", false)) return
        prefs.edit().putBoolean("factory_v1", true).putBoolean("factory_v2", true).apply()
        val dir = File(filesDir, "factory")
        val file = File(dir, FactorySounds.FILE_NAME)
        if (file.exists()) return // già installati in passato: se li hai tolti dall'elenco non tornano
        val fresh = presetStore.list(PresetKind.GLOBAL).isEmpty() && prefs.getString("model_uri_0", null) == null &&
            prefs.getString("model_uri_1", null) == null
        try {
            dir.mkdirs()
            assets.open(FactorySounds.ASSET).use { src -> file.outputStream().use { dst -> src.copyTo(dst) } }
            val list = FactorySounds.presets(Uri.fromFile(file).toString())
            list.forEach { presetStore.save(it) }
            presetsVersion++
            if (fresh) {
                rig.apply(list[0], scenes) // parametri, modello e scene (si carica come ogni altro)
                markActive(list[0])
                // app appena installata: nella catena solo i blocchi dell'impostazione di partenza (2/12); gli altri si
                // rimettono dalla vista Setup della Board
                hiddenBlocks = (0 until Block.COUNT).toSet() - org.nama2.android.rig.LiveSetup.DEFAULT_PRESENT
                saveHiddenBlocks()
            }
        } catch (e: Exception) {
            AppLog.log("Suoni di serie non installati: ${e.message}")
        }
    }

    /**
     * «mattfig pack»: profili di mattfig e preset globali inclusi nell'app. Solo AGGIUNGE: i file vanno nella Libreria
     * (cartella per ampli, tag «mattfig pack»; lo stesso contenuto non si duplica, uno diverso con lo stesso nome prende un
     * numero), i preset in fondo all'elenco con id fissi, e il suono attuale non cambia. Ogni profilo e ogni preset si offre
     * una volta sola: chi li toglie non li ritrova, chi li ha modificati li tiene (un preset con lo stesso id non si sostituisce).
     * Un preset del pacchetto cambiato da un aggiornamento e mai toccato prende i valori nuovi, al suo posto nell'elenco.
     */
    private fun installMattfigPack() {
        lifecycleScope.launch {
            val offered = prefs.getStringSet("mattfig_offered", emptySet())!!.toMutableSet()
            val saved = withContext(Dispatchers.IO) {
                val files = HashMap<String, File>() // percorso nel pacchetto → file nella Libreria
                try {
                    val index = org.nama2.android.rig.MattfigPack.parse(
                        assets.open(org.nama2.android.rig.MattfigPack.INDEX).use { it.readBytes().toString(Charsets.UTF_8) },
                    ) ?: return@withContext null
                    val present = library.list(LibKind.MODEL)
                    for (pr in index.profiles) {
                        if (pr.key in offered) {
                            present.firstOrNull { it.group == pr.folder && it.name == pr.name }?.let { files[pr.path] = it.file }
                            continue
                        }
                        val bytes = assets.open(org.nama2.android.rig.MattfigPack.ASSET_DIR + "/" + pr.path).use { it.readBytes() }
                        files[pr.path] = library.save(LibKind.MODEL, pr.name, bytes, pr.folder, pr.categories)
                        offered += pr.key
                    }
                    index to files
                } catch (e: Exception) {
                    AppLog.log("mattfig pack non installato del tutto: ${e.message}")
                    null
                }
            }
            if (saved == null) { prefs.edit().putStringSet("mattfig_offered", offered).apply(); return@launch }
            val (index, files) = saved
            var added = 0
            for (pp in index.presets) {
                val stored = presetStore.get(PresetKind.GLOBAL, pp.id)
                if (stored != null && pp.renews(stored)) {
                    val f = files[pp.modelPath] ?: continue // profilo tolto dalla Libreria: resta il preset di prima
                    presetStore.save(org.nama2.android.rig.MattfigPack.toPreset(pp, Uri.fromFile(f).toString(), f.name))
                    added++
                    offered += pp.key
                    continue
                }
                if (pp.key in offered) continue
                val file = files[pp.modelPath] ?: continue // profilo non disponibile: si riprova alla prossima apertura
                if (stored == null) {
                    presetStore.save(org.nama2.android.rig.MattfigPack.toPreset(pp, Uri.fromFile(file).toString(), file.name))
                    added++
                }
                offered += pp.key
            }
            prefs.edit().putStringSet("mattfig_offered", offered).apply()
            // nomi sempre in inglese (§7z54), anche ai preset ritoccati e ai suoni di serie. Dopo il giro qui sopra, che riconosce
            // le copie intatte dal nome di allora
            val renamed = presetStore.renameAll(PresetKind.GLOBAL, PresetNames::english)
            if (added > 0 || renamed) presetsVersion++
        }
    }

    /**
     * Preset di effetto di serie (delay Edge/Gilmour/assolo ducked, phaser, chorus, compressore, tremolo, riverbero, ecc.).
     * Si ricordano gli id già offerti: un aggiornamento aggiunge solo i preset nuovi, e chi ne ha cancellato uno non lo
     * ritrova. Il suono attuale non viene toccato.
     */
    private fun installFactoryEffects() {
        // preset di serie rinnovati da un aggiornamento: le copie mai toccate prendono nome e valori nuovi
        try {
            var renewed = false
            for (id in FactoryEffects.upgradableIds) {
                val stored = presetStore.get(PresetKind.EFFECT, id) ?: continue
                FactoryEffects.upgraded(stored)?.let { presetStore.save(it); renewed = true }
            }
            // nomi sempre in inglese (§7z54): valori e posto non cambiano
            if (presetStore.renameAll(PresetKind.EFFECT, PresetNames::english)) renewed = true
            if (renewed) presetsVersion++
        } catch (e: Exception) {
            AppLog.log("Preset di effetto di serie non aggiornati: ${e.message}")
        }
        val offered = prefs.getStringSet("factory_fx_ids", emptySet())!!.toMutableSet()
        val fresh = FactoryEffects.presets().filter { it.id !in offered }
        if (fresh.isEmpty()) return
        try {
            for (p in fresh) {
                if (presetStore.get(PresetKind.EFFECT, p.id) == null) presetStore.save(p)
                offered += p.id
            }
            prefs.edit().putStringSet("factory_fx_ids", offered).apply()
            presetsVersion++
        } catch (e: Exception) {
            AppLog.log("Preset di effetto di serie non installati: ${e.message}")
        }
    }

    /** Modelli di un preset globale: si ricarica solo ciò che cambia (cambio preset rapido). */
    override fun applyModels(models: List<Map<String, Any?>>) {
        for (slot in 0..1) {
            val m = models.firstOrNull { (it["slot"] as? Number)?.toInt() == slot }
            val uri = (m?.get("uri") as? String)?.let { resolveUri(it) }
            // IR del preset: caricata, cambiata o tolta (anche se il preset non ha il modello)
            val irUri = (m?.get("irUri") as? String)?.let { resolveUri(it) }
            if (irUri == null) {
                if (slots[slot].irName != null) clearIr(slot)
            } else if (irUri != prefs.getString("ir_uri_$slot", null) || slots[slot].irName == null) {
                loadIrFromUri(slot, Uri.parse(irUri), persist = true)
            }
            if (uri == null) {
                if (slots[slot].fileName != null) clearSlot(slot)
                continue
            }
            (m["full"] as? Boolean)?.let { setSlotSize(slot, it) }
            if (uri != prefs.getString("model_uri_$slot", null) || slots[slot].fileName == null) {
                loadModelFromUri(slot, Uri.parse(uri), persist = true)
            }
        }
        // IR libere del preset (la 2 è quella dello split): caricate, cambiate o tolte
        for (fxSlot in listOf(IR_FX_SLOT, IR_FX2_SLOT)) {
            val st = irState(fxSlot)
            val fxUri = (models.firstOrNull { (it["slot"] as? Number)?.toInt() == fxSlot }?.get("irUri") as? String)?.let { resolveUri(it) }
            if (fxUri == null) {
                if (st.irName != null) clearIr(fxSlot)
            } else if (fxUri != prefs.getString("ir_uri_$fxSlot", null) || st.irName == null) {
                loadIrFromUri(fxSlot, Uri.parse(fxUri), persist = true)
            }
        }
    }

    // --------------------------------------- preset ---------------------------------------

    override fun presets(kind: PresetKind, block: Int): List<Preset> {
        presetsVersion // lettura dello stato: la UI si aggiorna dopo ogni modifica
        return presetStore.list(kind, block)
    }

    override fun savePreset(kind: PresetKind, name: String, block: Int, replaceId: String?) {
        val old = replaceId?.let { presetStore.get(kind, it) }
        // preset globale: tutte le scene (la prima è quella di partenza)
        val sc = scenes.takeIf { kind == PresetKind.GLOBAL }
        val p = if (old != null) rig.capture(kind, old.name, block, old.id, sc) else rig.capture(kind, name, block, scenes = sc)
        presetStore.save(p)
        markActive(p)
        presetsVersion++
        message = (if (old != null) T.s(R.string.updated) else T.s(R.string.saved)) + p.name +
            if (sc != null && sc.size > 1) T.s(R.string.with_scenes_0, sc.size) else ""
    }

    /** Preset di un effetto per il suo secondo esemplare (split): stessi preset del primo, valori nell'altro esemplare. */
    override fun savePresetAt(inst: Int, kind: PresetKind, name: String, block: Int, replaceId: String?) {
        if (inst == 0 || kind != PresetKind.EFFECT) return savePreset(kind, name, block, replaceId)
        val old = replaceId?.let { presetStore.get(kind, it) }
        val p = if (old != null) rig.capture(kind, old.name, block, old.id, inst = inst) else rig.capture(kind, name, block, inst = inst)
        presetStore.save(p)
        markActive(p)
        presetsVersion++
        message = (if (old != null) T.s(R.string.updated) else T.s(R.string.saved)) + p.name
    }

    override fun loadPresetAt(inst: Int, p: Preset) {
        if (inst == 0 || p.kind != PresetKind.EFFECT) return loadPreset(p)
        BlackBox.note("preset ${p.kind.label}")
        val was = userEdit
        userEdit = true
        try { applying { rig.apply(p, inst = inst) } } finally { userEdit = was }
        markActive(p)
        message = "${p.kind.label}: ${p.name}"
    }

    override fun loadPreset(p: Preset) {
        BlackBox.note("preset ${p.kind.label}")
        if (p.kind == PresetKind.GLOBAL) {
            applying { rig.apply(p, scenes) } // le sue scene, dalla prima
            scenesVersion++
        } else {
            // preset di un effetto: è una modifica dell'utente (con «Tutte le scene» va in tutte)
            val was = userEdit
            userEdit = true
            try { applying { rig.apply(p) } } finally { userEdit = was }
        }
        markActive(p)
        message = "${p.kind.label}: ${p.name}"
    }

    override fun deletePreset(p: Preset) {
        presetStore.delete(p.kind, p.id)
        if (activeGlobalId == p.id) markActive(null, PresetKind.GLOBAL)
        presetsVersion++
    }

    override fun renamePreset(p: Preset, name: String) { presetStore.rename(p.kind, p.id, name); presetsVersion++ }

    override fun movePreset(p: Preset, delta: Int) { presetStore.move(p.kind, p.id, delta); presetsVersion++ }

    private fun markActive(p: Preset?, kind: PresetKind = p?.kind ?: PresetKind.EFFECT) {
        when (kind) {
            PresetKind.GLOBAL -> { activeGlobalId = p?.id; prefs.edit().putString("active_global", p?.id).apply() }
            PresetKind.EFFECT -> {}
        }
    }

    // ----------------------------------------- MIDI -----------------------------------------

    private fun hasBluetoothPermission(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
            checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED &&
                checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED
        else checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    override fun scanBluetoothMidi() {
        val adapter = (getSystemService(BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
        if (adapter == null) { message = T.s(R.string.this_phone_has_no_bluetooth); return }
        if (hasBluetoothPermission()) { midi.start(canUseBluetooth = true); midi.startScan(); return }
        btPermissionLauncher.launch(
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
                arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
            else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        )
    }

    // acceso/spento entra nella scena che si sente come ogni altro valore ([setParamRaw])
    override fun toggleBlock(block: Int) {
        val on = Blocks.def(block).onParam
        setParam(on, if (params[on] > 0.5f) 0f else 1f)
    }

    override fun setBlockOn(block: Int, on: Boolean) {
        setParam(Blocks.def(block).onParam, if (on) 1f else 0f)
    }

    // ----------------------------------------- vista Performance -----------------------------------------

    /** Assegnazioni della modalità in uso al controller MIDI (usate solo con la pagina Performance aperta). */
    private fun pushPerf() {
        midi.setPerformanceMappings(perf.mappings(), perf.modeHoldMs, perf.veryLongMs, perf.keys)
    }

    override fun perfChanged() {
        prefs.edit().putString("perf_setup", perf.toJson()).apply()
        pushPerf()
        perfVersion++
    }

    override fun setPerformanceOpen(open: Boolean) = midi.setPerformanceView(open)

    /** Tasto della modalità tenuto 3 s: la modalità successiva (dopo l'ultima la prima). */
    override fun nextPerformanceMode() {
        if (perf.modes.size <= 1) return
        perf.nextMode()
        perfChanged()
        perfModeSwitches++
        AppLog.log("Performance: modalità ${perf.current + 1} (${perf.modeName(perf.current)})")
    }

    // ----------------------------------------- scene -----------------------------------------

    /** Parametri mossi da un pedale d'espressione: un cambio di scena non li tocca, conta la posizione del piede. */
    private fun expressionParams(): Set<Int> =
        midi.mappings.filter { it.action == MidiActionKind.EXPRESSION && it.target >= 0 }.map { it.target }.toSet()

    /** Scrive nel motore i valori di una scena (solo quelli che cambiano: niente si ricarica). */
    private fun applySceneValues(changes: List<Pair<Int, Float>>) {
        // durante l'hold del delay i parametri del Delay della scena aspettano il rilascio (7z20)
        applying { for ((id, v) in changes) setParamRaw(id, v) }
        scenesVersion++
    }

    override fun selectScene(index: Int) {
        val ch = scenes.select(index, { params[it] }, expressionParams())
            ?: run { message = T.s(R.string.scene_0_missing, index + 1); return }
        applySceneValues(ch)
    }

    /** Tasto MIDI «Scena successiva / precedente»: dopo l'ultima si torna alla prima. */
    override fun stepScene(delta: Int) {
        if (scenes.size <= 1) { message = T.s(R.string.only_one_scene); return }
        selectScene(Math.floorMod(scenes.active + delta, scenes.size))
    }

    override fun addScene() {
        if (scenes.add { params[it] } < 0) { message = T.s(R.string.scenes_max_0, SceneSet.MAX); return }
        scenesVersion++
    }

    override fun removeScene(index: Int) {
        val ch = scenes.remove(index, { params[it] }, expressionParams())
        if (ch == null) { if (scenes.size <= 1) message = T.s(R.string.scene_last_needed); return }
        applySceneValues(ch)
    }

    override fun moveScene(from: Int, to: Int) { scenes.move(from, to); scenesVersion++ }

    override fun editScene(index: Int, name: String?, color: Int) { scenes.edit(index, name, color); scenesVersion++ }

    override fun setSceneEditAll(on: Boolean) { scenes.editAll = on; scenesVersion++ }


    /** Applica un preset o una scena: durante l'hold i parametri del Delay aspettano il rilascio. */
    private inline fun applying(block: () -> Unit) {
        val was = applyingSet
        applyingSet = true
        try { block() } finally { applyingSet = was }
    }

    // ----------------------------------------- hold del delay (7z20) -----------------------------------------

    override fun delayHoldOn(): Boolean = delayHold

    /** Accende o spegne l'hold (pulsante, tasti MIDI). Al rilascio arrivano i parametri del Delay rimasti in attesa. */
    override fun setDelayHold(on: Boolean) {
        if (on == delayHold) return
        if (on && !running) { message = T.s(R.string.delay_hold_engine_off); holdKeyScreen.reset(); midi.resetHoldKeys(); return }
        holdActive = on
        holdZeroPolls = 0
        NativeEngine.nativeSetDelayHold(on, delayHoldElastic)
        AppLog.log("Delay hold " + if (on) "acceso" else "spento")
        message = T.s(if (on) R.string.delay_hold_on else R.string.delay_hold_off)
        if (!on) {
            holdKeyScreen.reset()
            midi.resetHoldKeys()
            flushDelayDeferral()
        }
    }

    /** Parametri del Delay arrivati da un preset o da una scena durante l'hold: al motore adesso, nell'ordine di arrivo. */
    private fun flushDelayDeferral() {
        for ((id, v) in delayDeferral.drain()) NativeEngine.nativeSetParam(id, v)
        delayHoldPending = false
    }

    /** L'hold è finito nel motore (rifiuto, coda finita, riavvio): l'interfaccia si allinea senza ricomandarlo. */
    private fun endDelayHoldFromEngine(refused: Boolean) {
        holdActive = false
        holdZeroPolls = 0
        NativeEngine.nativeSetDelayHold(false, delayHoldElastic) // rimette a zero la richiesta (il rifiuto vale fino a lì)
        holdKeyScreen.reset()
        midi.resetHoldKeys()
        flushDelayDeferral()
        if (refused) message = T.s(R.string.delay_hold_nothing)
        AppLog.log("Delay hold finito dal motore" + if (refused) " (niente da tenere)" else "")
    }

    override fun delayHoldPress() {
        val next = holdKeyScreen.press(HoldMode.AUTO, delayHold, SystemClock.uptimeMillis())
        if (next != delayHold) setDelayHold(next)
    }

    override fun delayHoldRelease() {
        val next = holdKeyScreen.release(HoldMode.AUTO, delayHold, SystemClock.uptimeMillis())
        if (next != delayHold) setDelayHold(next)
    }

    override fun chooseDelayHoldElastic(on: Boolean) {
        delayHoldElastic = on
        prefs.edit().putBoolean("delay_hold_elastic", on).apply()
        if (delayHold) NativeEngine.nativeSetDelayHold(true, on)
        if (hold2Active) NativeEngine.nativeSetDelayHoldAt(1, true, on)
    }

    private fun setDelayHold2(on: Boolean) {
        if (on == hold2Active) return
        if (on && !running) { message = T.s(R.string.delay_hold_engine_off); holdKey2.reset(); return }
        hold2Active = on
        hold2ZeroPolls = 0
        NativeEngine.nativeSetDelayHoldAt(1, on, delayHoldElastic)
        AppLog.log("Delay 2 hold " + if (on) "acceso" else "spento")
        message = T.s(if (on) R.string.delay_hold_on else R.string.delay_hold_off)
        if (!on) holdKey2.reset()
    }

    private fun endDelayHold2FromEngine(refused: Boolean) {
        hold2Active = false
        hold2ZeroPolls = 0
        NativeEngine.nativeSetDelayHoldAt(1, false, delayHoldElastic)
        holdKey2.reset()
        if (refused) message = T.s(R.string.delay_hold_nothing)
    }

    override fun delayHoldPressAt(inst: Int) {
        if (inst == 0) return delayHoldPress()
        val next = holdKey2.press(HoldMode.AUTO, hold2Active, SystemClock.uptimeMillis())
        if (next != hold2Active) setDelayHold2(next)
    }

    override fun delayHoldReleaseAt(inst: Int) {
        if (inst == 0) return delayHoldRelease()
        val next = holdKey2.release(HoldMode.AUTO, hold2Active, SystemClock.uptimeMillis())
        if (next != hold2Active) setDelayHold2(next)
    }

    /** Program Change non assegnati: nella pagina Scene della modalità Live scelgono la scena, altrimenti il preset. */
    override fun selectSlot(index: Int) {
        if (slotIsScene()) selectScene(index) else selectGlobalPreset(index)
    }

    override fun slotIsScene(): Boolean = easy && live.scenePage

    /**
     * Tasto appreso su una scena: sempre quella scena del preset, da qualunque pagina e in tutte e due le modalità (le scene
     * stanno nel preset dal 2/12).
     */
    override fun selectMappedSlot(index: Int) = selectScene(index)

    override fun setParamFraction(param: Int, fraction: Float) {
        val spec = Specs.byId(param) ?: return
        val log = KnobMath.useLog(spec.min, spec.max)
        setParam(param, KnobMath.fromFraction(fraction.coerceIn(0f, 1f), spec.min, spec.max, log))
    }

    override fun stepPreset(delta: Int) {
        val list = presetStore.list(PresetKind.GLOBAL)
        if (list.isEmpty()) { message = T.s(R.string.no_global_preset_saved); return }
        val cur = list.indexOfFirst { it.id == activeGlobalId }
        val next = if (cur < 0) (if (delta > 0) 0 else list.lastIndex) else Math.floorMod(cur + delta, list.size)
        loadPreset(list[next])
    }

    override fun selectGlobalPreset(index: Int) {
        val list = presetStore.list(PresetKind.GLOBAL)
        list.getOrNull(index)?.let { loadPreset(it) } ?: run { message = T.s(R.string.program_change_0_no_preset, index + 1) }
    }

    override fun toggleTuner() { tunerOpen = !tunerOpen }

    /** Tasto MIDI «Rotary veloce/lento»: Fast ↔ Slow (da Brake riparte Fast). I rotori ci arrivano con la loro inerzia. */
    override fun toggleRotarySpeed() {
        setParam(Param.ROTARY_SPEED, Choices.rotaryToggled(Math.round(params[Param.ROTARY_SPEED])).toFloat())
    }

    override fun setRotaryFast(fast: Boolean) = setParam(Param.ROTARY_SPEED, if (fast) 2f else 0f)

    // split (7z31): Leslie, FREEZE e hold del secondo esemplare (azioni MIDI e Performance)
    override fun toggleRotarySpeedAt(inst: Int) {
        val id = Param.fx(Param.ROTARY_SPEED, inst)
        setParam(id, Choices.rotaryToggled(Math.round(params[id])).toFloat())
    }
    override fun setRotaryFastAt(inst: Int, fast: Boolean) = setParam(Param.fx(Param.ROTARY_SPEED, inst), if (fast) 2f else 0f)
    override fun padPressAt(inst: Int, nowMs: Long, hasRelease: Boolean) = padLogicAt(inst).press(nowMs, hasRelease)
    override fun padReleaseAt(inst: Int, nowMs: Long) = padLogicAt(inst).release(nowMs)
    override fun delayHoldOnAt(inst: Int): Boolean = if (inst == 0) delayHoldOn() else hold2Active
    override fun setDelayHoldAt(inst: Int, on: Boolean) = if (inst == 0) setDelayHold(on) else setDelayHold2(on)

    // Pad: pulsante FREEZE dello schermo (sempre con il rilascio) e azioni MIDI
    override fun padPress() = padLogic.press(SystemClock.uptimeMillis(), hasRelease = true)
    override fun padRelease() = padLogic.release(SystemClock.uptimeMillis())
    override fun padPress(nowMs: Long, hasRelease: Boolean) = padLogic.press(nowMs, hasRelease)
    override fun padRelease(nowMs: Long) = padLogic.release(nowMs)
    override fun padClear() = padLogic.clear()
    override fun padUndo() = padLogic.undo()
    override fun padPressAt(inst: Int) = padLogicAt(inst).press(SystemClock.uptimeMillis(), hasRelease = true)
    override fun padReleaseAt(inst: Int) = padLogicAt(inst).release(SystemClock.uptimeMillis())
    override fun padClearAt(inst: Int) = padLogicAt(inst).clear()
    override fun padUndoAt(inst: Int) = padLogicAt(inst).undo()

    override fun togglePower() { if (running) stopEngine() else startEngine() }

    override fun requestMic() = requestMic(startAfter = false)

    override fun openAppSettings() {
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
    }

    override fun selectInput(d: AudioDev) {
        inputDev = d
        prefs.edit().putString("input_dev", d.name).apply() // per nome: l'id cambia a ogni collegamento
        restartEngine()
    }
    override fun selectOutput(d: AudioDev) {
        outputDev = d
        prefs.edit().putString("output_dev", d.name).apply()
        restartEngine()
    }
    override fun selectChannel(ch: Int) {
        inputChannel = ch
        prefs.edit().putInt("input_channel", ch).apply() // subito, non solo alla chiusura
        scheduleRestart()
    }

    override fun selectBufferBursts(b: Int) {
        if (b == bufferBursts && !bufferAuto) return
        bufferBursts = b
        bufferAuto = false
        prefs.edit().putInt("buffer_bursts", b).putBoolean("buffer_auto", false).apply()
        pushBufferBursts()
        usbBufferChanged()
    }

    override fun selectBufferAuto() {
        if (bufferAuto) return
        bufferAuto = true
        prefs.edit().putBoolean("buffer_auto", true).apply()
        pushBufferBursts()
        usbBufferChanged()
    }

    /**
     * Buffer o «Latenza minima» cambiati: col driver USB dell'app la coda degli URB si decide all'avvio, quindi a motore
     * acceso si riparte (prima la scelta restava senza effetto fino al riavvio seguente). Vale la scelta dell'utente anche se
     * intanto il driver aveva allungato la coda da solo: in quel caso si riparte anche se la coda chiesta è la stessa.
     */
    private fun usbBufferChanged() {
        usbKeepQueue = false
        if (!running || runningOut != UsbDriver.ID) return
        if (UsbDriver.queueNeedsRestart(UsbDriver.queueFor(bufferAuto, bufferBursts, minLatency), usbQueue, stats[Stat.USB_QUEUE_MS])) scheduleRestart()
    }

    /**
     * Buffer nel motore fuori dal thread principale: aspetta il motore, che durante un avvio lento (o bloccato nel
     * sistema) può non rispondere per secondi → ANR. Ogni invio legge il valore più recente, quindi tocchi rapidi in
     * sequenza finiscono sempre sull'ultima scelta.
     */
    private fun pushBufferBursts() {
        // «applica la scelta attuale»: se ce n'è già uno in attesa non ne serve un altro, leggerà il valore più recente
        EngineCommands.queue.submit("buffer", "bursts", { NativeEngine.nativeSetBufferBursts(effectiveBursts()) })
    }

    /**
     * Burst da chiedere al motore: 0 = automatico (anche in «Latenza minima», che parte da 1 burst e sale da solo se servono),
     * altrimenti la scelta fissa dell'utente (1-4), che torna quando «Latenza minima» si spegne.
     */
    private fun effectiveBursts(): Int = if (minLatency || bufferAuto) 0 else bufferBursts

    override fun selectSampleRate(rate: Int) {
        if (rate == sampleRatePref) return
        sampleRatePref = rate
        prefs.edit().putInt("sample_rate_pref", rate).apply()
        scheduleRestart()
    }

    override fun selectAutoStart(on: Boolean) {
        autoStart = on
        prefs.edit().putBoolean("auto_start", on).apply()
    }

    /**
     * Accensione da sola (§7z56): solo ad app appena aperta e col permesso già dato, dopo un attimo perché le schede USB si
     * presentino. Non dopo un'esecuzione finita male, e non dal microfono alla cassa del telefono (fischierebbe).
     */
    private fun autoStartEngine(fresh: Boolean) {
        autoStart = prefs.getBoolean("auto_start", false)
        if (!autoStart || !fresh || running || !hasMicPermission || AppLog.interruptedOp != null) return
        lifecycleScope.launch {
            delay(900)
            val speaker = !outputDev.isUsb && (outputDev.id == 0 || outputDev.type == android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
            val microphone = !inputDev.isUsb && inputDev.id != AudioDevices.NONE_ID
            if (speaker && microphone) AppLog.log("Accensione da sola: niente, solo microfono e cassa del telefono")
            else if (foreground && !running && !busy) startEngine()
        }
    }

    override fun selectMinLatency(on: Boolean) {
        if (on == minLatency) return
        minLatency = on
        prefs.edit().putBoolean("min_latency", on).apply()
        NativeEngine.nativeSetMinLatency(on) // senza lock
        pushBufferBursts()
        usbBufferChanged()
    }

    override fun pickModel(slot: Int) {
        pickerSlot = slot
        modelPicker.launch(arrayOf("*/*"))
    }

    /**
     * Modello scaricato da TONE3000 (o da un altro sito): salvato nella memoria dell'app, in una
     * cartella per contenuto, così i preset globali che lo citano continuano a trovarlo.
     */
    override fun importModel(slot: Int, fileName: String, bytes: ByteArray, categories: Set<org.nama2.android.tone.LibCategory>, image: ByteArray?) {
        lifecycleScope.launch {
            val file = withContext(Dispatchers.IO) {
                runCatching {
                    // le catture scaricate per il pedale parametrico finiscono anche nella categoria «Pedali»
                    library.save(LibKind.MODEL, fileName, bytes, categories = if (isPedalSlot(slot)) categories + org.nama2.android.tone.LibCategory.PEDAL else categories, image = image)
                }.getOrNull()
            }
            if (file == null) { message = T.s(R.string.couldnt_save_downloaded_model); return@launch }
            loadModelFromUri(slot, Uri.fromFile(file), persist = true, announce = true)
        }
    }

    override fun importProfile(slot: Int, folder: String, files: List<org.nama2.android.tone.NamFile>, categories: Set<org.nama2.android.tone.LibCategory>, image: ByteArray?) {
        lifecycleScope.launch {
            val saved = withContext(Dispatchers.IO) {
                files.map { f ->
                    f to runCatching { library.save(if (f.ir) LibKind.IR else LibKind.MODEL, f.name, f.bytes, folder, categories, image) }.getOrNull()
                }
            }
            val ok = saved.filter { it.second != null }
            if (ok.isEmpty()) { message = T.s(R.string.couldnt_save_downloaded_model); return@launch }
            val models = ok.count { !it.first.ir }
            val irs = ok.count { it.first.ir }
            val first = ok.firstOrNull { !it.first.ir }?.second
            val shown = library.safeFolder(folder)
            message = if (irs > 0) T.s(R.string.profile_saved_models_irs_0_1_2, shown, models, irs) else T.s(R.string.profile_saved_models_0_1, shown, models)
            if (first != null) loadModelFromUri(slot, Uri.fromFile(first), persist = true, announce = true)
        }
    }

    /** IR scaricata (per esempio da TONE3000): sempre salvata nella libreria; si carica subito se lo slot ha un modello. */
    override fun importIr(slot: Int, fileName: String, bytes: ByteArray, categories: Set<org.nama2.android.tone.LibCategory>, image: ByteArray?) {
        lifecycleScope.launch {
            val file = withContext(Dispatchers.IO) { runCatching { library.save(LibKind.IR, fileName, bytes, categories = categories, image = image) }.getOrNull() }
            if (file == null) { message = T.s(R.string.couldnt_save_downloaded_model); return@launch }
            if (slot < IR_FX_SLOT && slots[slot].fileName == null) { message = T.s(R.string.ir_saved_library_load_model_first); return@launch }
            loadIrFromUri(slot, Uri.fromFile(file), persist = true)
        }
    }

    override fun saveTunerRecording() {
        tuner.recordingReady = false
        val (samples, rate) = tuner.takeRecording() ?: run { message = T.s(R.string.recording_not_available); return }
        val version = runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull() ?: "?"
        val comment = "NAM A2 on Android $version · accordatore cromatico" +
            " · La4 ${tuner.a4.roundToInt()} Hz · ingresso ${inputDev.name} IN${inputChannel + 1}" +
            " · $rate Hz · Android ${Build.VERSION.RELEASE} ${Build.MANUFACTURER} ${Build.MODEL}"
        pendingWav = org.nama2.android.tuner.WavWriter.float32(samples, rate, comment)
        val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.ROOT).format(java.util.Date())
        wavSaver.launch("accordatore-$stamp.wav")
    }

    override fun pickAudio() {
        audioPicker.launch(arrayOf("audio/*", "application/ogg"))
    }

    override fun chooseEasy(easy: Boolean) {
        this.easy = easy
        prefs.edit().putBoolean("easy", easy).apply()
    }

    override fun closeTutorial() {
        tutorialOpen = false
        tutorialSeen = true
        prefs.edit().putBoolean("tutorial_seen", true).apply()
    }

    override fun chooseSkin(skin: Skin) {
        this.skin = skin
        prefs.edit().putInt("skin", skin.ordinal).apply()
    }

    /** Barre di sistema trasparenti con icone chiare/scure in base alla skin. */
    override fun applySystemBars(night: Boolean, hidden: Boolean) {
        val style = if (night) SystemBarStyle.dark(Color.TRANSPARENT)
        else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
        // in orizzontale le barre di Android spariscono e tornano per un attimo con uno strappo dal bordo (§7z56)
        androidx.core.view.WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            val bars = androidx.core.view.WindowInsetsCompat.Type.systemBars()
            if (hidden) hide(bars) else show(bars)
        }
    }

    // ---------------------------------------- azioni ----------------------------------------

    private fun requestMic(startAfter: Boolean) {
        startAfterPermission = startAfter
        micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
    }

    private suspend fun doStart(): String {
        if (outputDev.id == UsbDriver.ID || inputDev.id == UsbDriver.ID) return doStartUsbDriver()
        val outDev = outputDev
        val chosenIn = coherentInput(inputDev, outDev)
        if (chosenIn.id != inputDev.id) {
            inputDev = chosenIn
            AppLog.log("Ingresso impostato su: ${chosenIn.name}") // senza avviso a schermo
        }
        // «Nessuno»: lo stream si apre sul predefinito di sistema e il motore ne scarta il segnale
        val inputOff = chosenIn.id == AudioDevices.NONE_ID
        val inDev = if (inputOff) AudioDevices.SYSTEM_DEFAULT else chosenIn
        val sampleRate = AudioDevices.chooseSampleRate(audioManager, inDev, outDev, sampleRatePref)
        val channel = inputChannel.coerceIn(0, AudioDevices.selectableChannels(inDev) - 1)
        val inChannels = AudioDevices.channelsToOpen(inDev, channel)
        // il servizio chiude gli stream se l'app viene tolta dalle recenti (vedi EngineGuardService)
        runCatching { startService(Intent(this, EngineGuardService::class.java)) }
        val minLat = minLatency
        // quanto imparato con queste schede: il modo d'avvio che funziona, il buffer e il margine che servono
        val key = StartMemory.key(inDev.name, outDev.name, sampleRate)
        val prof = loadProfile(key)
        val learnBuffer = !minLat && bufferAuto
        if (prof != StartProfile()) AppLog.log("Avvio con quanto appreso: modo ${prof.attempt + 1}, buffer ${prof.bursts}, margine ${prof.margin}")
        val bursts = effectiveBursts()
        // 44,1 o 48 kHz scelti a mano: il motore li tiene anche se la scheda lavora a un'altra frequenza (converte lui)
        val fixedRate = sampleRatePref > 0 && sampleRate == sampleRatePref
        val err = EngineCommands.queue.await("avvio") {
            NativeEngine.nativeSetMinLatency(minLat)
            NativeEngine.nativeSetInputOff(inputOff)
            NativeEngine.nativeSetStrictDevices(inDev.isUsb, outDev.isUsb)
            NativeEngine.nativeStart(
                inDev.id, outDev.id, inDev.type, outDev.type, sampleRate, inChannels, channel, bursts,
                if (learnBuffer) prof.bursts else 0, prof.attempt, if (minLat) -1 else prof.margin, fixedRate,
            )
        }
        if (err.isEmpty()) {
            val s = FloatArray(Stat.COUNT).also { NativeEngine.nativeGetStats(it) }
            runningIn = chosenIn.id
            runningOut = outDev.id
            runningRate = s[Stat.SAMPLE_RATE].toInt()
            runningUsb = inDev.isUsb || outDev.isUsb
            sessionKey = key
            sessionStartedAt = SystemClock.elapsedRealtime()
            learnedRaises = 0
            learnedUnderruns = 0
            inputWarned = false
            channelPeakHold.fill(0f)
            saveProfile(key, StartMemory.afterStart(prof, s[Stat.ATTEMPT].toInt() - 1, s[Stat.START_SYSTEM_EVENTS].toInt()))
        } else if (prof.attempt >= 0) {
            saveProfile(key, prof.copy(attempt = -1)) // il modo ricordato non basta più: la prossima volta, ordine solito
        }
        return err
    }

    /**
     * Avvio sulla scheda col driver dell'app: ingresso e uscita sono la stessa scheda, niente Oboe. Niente memoria per scheda
     * (StartMemory): non ci sono modi d'avvio né buffer automatico da imparare; la coda degli URB viene dalle scelte del buffer.
     */
    private suspend fun doStartUsbDriver(): String {
        val info = usbDriver.info ?: return T.s(R.string.usb_driver_cant_open)
        val inDev = usbDriver.audioDev(input = true) ?: return T.s(R.string.usb_driver_cant_open)
        val outDev = usbDriver.audioDev(input = false) ?: return T.s(R.string.usb_driver_cant_open)
        val inputOff = inputDev.id == AudioDevices.NONE_ID // «Nessuno»: la scheda parte, il segnale d'ingresso si scarta
        inputDev = if (inputOff) AudioDevices.NONE else inDev
        outputDev = outDev
        val rate = UsbDriver.pickRate(info.rates, sampleRatePref)
        val channel = inputChannel.coerceIn(0, AudioDevices.selectableChannels(inDev) - 1)
        val (micros, count) = UsbDriver.queueFor(bufferAuto, bufferBursts, minLatency)
        runCatching { startService(Intent(this, EngineGuardService::class.java)) }
        val keepQueue = usbKeepQueue
        val err = EngineCommands.queue.await("avvio sulla scheda USB") {
            NativeEngine.nativeSetInputOff(inputOff)
            NativeEngine.nativeStartUsb(rate, channel, micros, count, keepQueue)
        }
        if (err.isEmpty()) {
            val s = FloatArray(Stat.COUNT).also { NativeEngine.nativeGetStats(it) }
            runningIn = if (inputOff) AudioDevices.NONE_ID else UsbDriver.ID
            runningOut = UsbDriver.ID
            runningRate = s[Stat.SAMPLE_RATE].toInt()
            runningUsb = true
            sessionKey = null
            sessionStartedAt = SystemClock.elapsedRealtime()
            inputWarned = false
            channelPeakHold.fill(0f)
            usbQueue = micros to count
            usbKeepQueue = true
            usbFlowLog.reset()
            AppLog.log("Avviato col driver USB dell'app: ${runningRate} Hz, IN${channel + 1}, URB da $micros µs x $count, coda " +
                "%.1f ms, latenza ~%.1f ms".format(java.util.Locale.ROOT, s[Stat.USB_QUEUE_MS], s[Stat.LATENCY_MS]))
            return ""
        }
        return if (err.startsWith(NativeEngine.BUSY_PREFIX)) err else usbFallbackToAndroid(err)
    }

    /**
     * Il driver dell'app non è riuscito ad avviare la scheda: la si restituisce ad Android e, se Android la registra con
     * ingresso e uscita, si prova col suo driver. Riuscito: la scheda resta ad Android finché non la si ricollega (o non si
     * riaccende «per tutte le schede»). Non riuscito: resta l'errore del driver dell'app, che al prossimo controllo la
     * riprende (così una scheda che Android non vede, come la Tascam US-20x20, non resta senza driver).
     */
    private suspend fun usbFallbackToAndroid(err: String): String {
        val card = usbDriver.device ?: return err
        val name = usbDriver.name(card)
        // il controller del telefono non ha spazio per la scheda: col driver di Android l'ingresso di solito non arriva
        val noRoom = FloatArray(Stat.COUNT).also { NativeEngine.nativeGetStats(it) }[Stat.USB_START_ERRNO].toInt() == UsbDriver.ENOSPC
        AppLog.log("USB: il driver dell'app non avvia $name ($err): provo col driver di Android")
        usbDriver.markFailed(card, final = true) // niente riapertura automatica mentre si prova
        usbDriver.close()
        updateUsbStatus()
        var listed = false
        for (i in 0 until 6) { // Android registra di nuovo la scheda in un secondo o due
            delay(500)
            refreshDevices(autoSelectUsb = true)
            listed = inputDev.isUsb && outputDev.isUsb && inputDev.id != UsbDriver.ID && outputDev.id != UsbDriver.ID
            if (listed) break
        }
        if (!listed) {
            AppLog.log("USB: Android non registra $name con ingresso e uscita: resta al driver dell'app")
            usbDriver.clearFailed(card)
            return err
        }
        val second = doStart()
        if (second.isEmpty() && !fallbackInputWorks(noRoom, name)) {
            doStop() // acceso e muto no: resta il messaggio sul controller che non regge la scheda
            usbDriver.clearFailed(card)
            return err
        }
        if (second.isEmpty()) {
            AppLog.log("USB: $name avviata col driver di Android")
            message = T.s(R.string.usb_driver_fallback_0, name)
            return ""
        }
        AppLog.log("USB: nemmeno il driver di Android avvia $name: $second")
        usbDriver.clearFailed(card)
        return err
    }

    /** Dopo il ripiego sul driver di Android: l'ingresso manda dati? Vedi [UsbDriver.fallbackInputVerdict]. */
    private suspend fun fallbackInputWorks(noRoom: Boolean, name: String): Boolean {
        val t0 = SystemClock.elapsedRealtime()
        while (true) {
            val s = FloatArray(Stat.COUNT).also { NativeEngine.nativeGetStats(it) }
            val waited = SystemClock.elapsedRealtime() - t0
            when (UsbDriver.fallbackInputVerdict(noRoom, waited, s[Stat.INPUT_FLOW], s[Stat.INPUT_SIGNAL] > 0.5f)) {
                true -> return true
                false -> {
                    AppLog.log("USB: col driver di Android l'ingresso di $name non manda dati (flusso ${s[Stat.INPUT_FLOW].toInt()} % " +
                        "dopo ${waited / 1000} s): il controller del telefono non regge la scheda, fermo il motore")
                    return false
                }
                null -> delay(500)
            }
        }
    }

    private fun registerUsbReceiver() {
        val f = IntentFilter().apply {
            addAction(UsbDriver.ACTION_PERMISSION)
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }
        // risposta al permesso (nostro PendingIntent) e collegamenti (di sistema): niente da altre app
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(usbReceiver, f, RECEIVER_NOT_EXPORTED) else registerReceiver(usbReceiver, f)
        usbReceiverOn = true
    }

    private fun updateUsbStatus() {
        val d = usbDriver.device
        val i = usbDriver.info
        usbDriverStatus = if (d != null && i != null) T.s(R.string.usb_driver_status_0_1_2, usbDriver.name(d), i.inChannels, i.outChannels) else null
    }

    /**
     * Driver USB dell'app: da solo per una scheda audio che Android non registra (4 s dopo il collegamento), per qualsiasi
     * scheda audio se l'utente l'ha scelto. Chiede il permesso, apre la scheda e la mette nei menu dei dispositivi; con il
     * motore acceso ci si sposta sulla scheda. Chiamata dal controllo periodico delle schede USB e dagli eventi USB.
     */
    private fun considerUsbDriver() {
        if (usbDriver.isOpen || usbOpening || busy) return
        val androidSees = (inputs + outputs).any { it.isUsb && it.id != UsbDriver.ID }
        // non le schede su cui il driver dell'app ha già fallito (restano ad Android) né, se Android le gestisce, quelle con
        // soli ingressi o sole uscite (vedi UsbDriver.shouldUse)
        val card = usbDriver.audioCards().firstOrNull {
            !usbDriver.hasFailed(it) && UsbDriver.shouldUse(usbDriverAll, androidSees, usbDriver.connectedFor(it), UsbDriver.isDuplex(it))
        } ?: return
        if (!usbDriver.hasPermission(card)) {
            // la finestra di Android «consentire l'accesso al dispositivo USB?» solo con l'app aperta davanti all'utente:
            // a schermo spento o in un'altra app non deve comparire (si riprova al ritorno nell'app)
            if (!lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) return
            if (usbDriver.requestPermission(card)) {
                AppLog.log("USB: chiedo il permesso per ${usbDriver.name(card)} (driver dell'app)")
                message = T.s(R.string.usb_driver_permission_0, usbDriver.name(card))
            }
            return
        }
        usbOpening = true
        val name = usbDriver.name(card)
        if (running) {
            // stream di Android sulla scheda: cadrebbero comunque quando il driver dell'app la prende
            launchEngineOp("passaggio al driver USB dell'app") {
                doStop()
                val err = usbDriver.open(card)
                afterUsbOpen(card, name, err)
                if (err.isNotEmpty()) { // la scheda è tornata ad Android, che la registra di nuovo in un secondo o due
                    delay(1_500)
                    refreshDevices(autoSelectUsb = true)
                }
                doStart()
            }
        } else {
            lifecycleScope.launch { afterUsbOpen(card, name, usbDriver.open(card)) }
        }
    }

    private fun afterUsbOpen(card: UsbDevice, name: String, err: String) {
        usbOpening = false
        if (err.isNotEmpty()) {
            // dopo qualche tentativo la scheda resta al driver di Android: senza questo conto il controllo periodico
            // riproverebbe ogni 3 secondi, per sempre
            usbDriver.markFailed(card)
            val giveUp = usbDriver.hasFailed(card)
            AppLog.log("USB: $name non aperta col driver dell'app" + (if (giveUp) " (resta ad Android)" else " (riprovo)") + ": $err")
            if (giveUp) message = T.s(R.string.usb_driver_failed_0, err)
        } else {
            AppLog.log("USB: $name aperta col driver dell'app · " + (usbDriver.info?.let { "${it.inChannels} ingressi, ${it.outChannels} uscite, ${it.rates.joinToString("/")} Hz" } ?: ""))
            message = T.s(R.string.usb_driver_opened_0, name)
        }
        updateUsbStatus()
        refreshDevices(autoSelectUsb = true)
    }

    private fun onUsbDetached(d: UsbDevice) {
        if (usbDriver.device?.deviceName != d.deviceName) return
        AppLog.log("USB: ${usbDriver.name(d)} scollegata (driver dell'app)")
        if (running && !busy && (runningIn == UsbDriver.ID || runningOut == UsbDriver.ID)) onDeviceDisconnected(detached = true)
        lifecycleScope.launch {
            usbDriver.close()
            updateUsbStatus()
            refreshDevices(autoSelectUsb = false)
        }
    }

    override fun selectUsbDriverAll(on: Boolean) {
        usbDriverAll = on
        prefs.edit().putBoolean("usb_driver_all", on).apply()
        AppLog.log("Driver USB dell'app per tutte le schede: " + if (on) "sì" else "no")
        // riacceso: si riprova anche con le schede fallite e si richiede il permesso anche se prima era stato negato
        if (on) { usbDriver.clearFailed(); usbDriver.forgetAsked(); considerUsbDriver(); return }
        // spento: la scheda torna ad Android; se Android non la registra, il driver dell'app la riprende dopo 4 s
        if (!usbDriver.isOpen) return
        val wasOn = running && (runningIn == UsbDriver.ID || runningOut == UsbDriver.ID)
        if (wasOn) launchEngineOp("ritorno al driver di Android") {
            doStop()
            usbDriver.close()
            updateUsbStatus()
            delay(1_500) // Android registra di nuovo la scheda
            refreshDevices(autoSelectUsb = true)
            doStart()
        } else lifecycleScope.launch {
            usbDriver.close()
            updateUsbStatus()
            refreshDevices(autoSelectUsb = true)
        }
    }

    /**
     * Avvio con un solo nuovo tentativo se il sistema audio di Android si è bloccato con la scheda USB: si salva subito
     * il registro (la prova che serve a capire), si attende che il sistema riparta, si rilegge la scheda per nome e si riprova.
     */
    private suspend fun doStartResilient(): String {
        val first = doStart()
        if (!first.startsWith(NativeEngine.SYSTEM_TAG)) return first
        AppLog.log("Il sistema audio non risponde con la scheda USB: salvo il registro e riprovo una volta")
        dumpEngineLog("prima anomalia")
        saveAnomalyLogcat()
        kotlinx.coroutines.delay(2_500)
        refreshDevices(autoSelectUsb = true)
        val second = doStart()
        if (second.isNotEmpty()) { dumpEngineLog("seconda anomalia"); saveAnomalyLogcat() }
        return second
    }

    private fun anomalyFile() = java.io.File(filesDir, "logcat-anomalia.txt")

    /** Istantanea del logcat del processo al primo guasto: l'avvio successivo (dopo riavvio, kill) non la troverebbe più. */
    private suspend fun saveAnomalyLogcat() = withContext(Dispatchers.IO) {
        runCatching {
            val stamp = java.text.SimpleDateFormat("dd/MM HH:mm:ss", java.util.Locale.ROOT).format(java.util.Date())
            anomalyFile().appendText("=== $stamp ===\n" + ownLogcat().takeLast(60_000) + "\n")
            if (anomalyFile().length() > 150_000) anomalyFile().writeText(anomalyFile().readText().takeLast(100_000))
        }
    }

    /** Come è finito il processo precedente (crash, ANR, chiuso dal sistema...): Android 11+. */
    private fun exitReasonsText(): String {
        if (Build.VERSION.SDK_INT < 30) return "non disponibile (serve Android 11)"
        return runCatching {
            val am = getSystemService(ACTIVITY_SERVICE) as android.app.ActivityManager
            val fmt = java.text.SimpleDateFormat("dd/MM HH:mm:ss", java.util.Locale.ROOT)
            am.getHistoricalProcessExitReasons(packageName, 0, 6).joinToString("\n") {
                "${fmt.format(java.util.Date(it.timestamp))} · motivo ${it.reason} · ${it.description ?: "-"} · importanza ${it.importance}"
            }.ifEmpty { "nessuna" }
        }.getOrElse { "non leggibile: ${it.message}" }
    }

    private suspend fun doStop(): Unit {
        recorder.onEngineStopping() // take salvata prima che il motore si fermi
        endSession()
        EngineCommands.queue.await("arresto") {
            NativeEngine.nativeStop()
            UsbDriver.logSession("arresto") // qui, prima di un'eventuale chiusura della scheda già in coda
        }
    }

    /** Dopo questo tempo senza risposta un avvio/arresto è considerato bloccato e lo si dice all'utente. */
    private val stuckAfterMs = 12_000L

    /** Sorveglia un'operazione del motore: se non finisce in tempo apre la finestra "motore bloccato". */
    private fun watchdog(label: String): Job = lifecycleScope.launch {
        delay(stuckAfterMs)
        val stage = runCatching { NativeEngine.nativeDiagStage() }.getOrDefault("")
        val what = stage.ifEmpty { label }
        AppLog.log("BLOCCO: $label non risponde da ${stuckAfterMs / 1000} s (fase: $what)")
        dumpEngineLog("blocco")
        engineStuck = what
    }

    /** Copia nel file di diagnosi il registro del motore: sopravvive anche se l'app viene poi chiusa. */
    private fun dumpEngineLog(reason: String) {
        val text = runCatching { NativeEngine.nativeDiagLog() }.getOrDefault("").trim().takeLast(8_000)
        if (text.isNotEmpty()) AppLog.log("--- registro del motore ($reason) ---\n$text\n--- fine ---")
    }

    private fun launchEngineOp(label: String = "avvio audio", op: suspend () -> String) {
        if (busy) return
        busy = true
        AppLog.log("Richiesta: $label (ingresso ${inputDev.name} id ${inputDev.id}, uscita ${outputDev.name} id ${outputDev.id})")
        AppLog.beginOp(label)
        val t0 = SystemClock.elapsedRealtime()
        val dog = watchdog(label)
        lifecycleScope.launch {
            val err = op()
            dog.cancel()
            AppLog.endOp()
            engineStuck = null
            AppLog.log("$label: " + (if (err.isEmpty()) "riuscito" else "ERRORE $err") + " in ${SystemClock.elapsedRealtime() - t0} ms")
            running = err.isEmpty()
            if (running) {
                startedAt = SystemClock.elapsedRealtime()
                window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) // niente standby mentre si suona
                for (s in 0..1) { refreshSlotInfo(s); if (slots[s].irName != null) refreshIrInfo(s) } // la frequenza effettiva può essere cambiata
                if (irFx.irName != null) refreshIrInfo(IR_FX_SLOT)
                if (irFx2.irName != null) refreshIrInfo(IR_FX2_SLOT)
                pushBufferBursts() // una scelta fatta mentre l'avvio era in corso
            } else {
                // Rapporto completo (tentativi + dati della scheda) in una finestra copiabile
                errorDetail = err + "\n\n" + deviceReport()
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
            busy = false
            // un cambio di canale/ingresso arrivato mentre il motore era occupato: si applica adesso
            if (restartQueued) { restartQueued = false; restartEngine() }
        }
    }

    private fun startEngine() {
        if (!hasMicPermission) { requestMic(startAfter = true); return }
        if (inCall(audioManager.mode)) {
            // aprire la scheda adesso la contenderebbe alla chiamata: si parte da soli quando finisce
            pausedForCall = true
            AppLog.log("Avvio rimandato: ${modeName(audioManager.mode)} in corso")
            message = T.s(R.string.call_in_progress_audio_starts)
            return
        }
        autoRetries = 0
        launchEngineOp { doStartResilient() }
    }

    // ------------------------------- chiamate (modalità audio del telefono) -------------------------------

    /*
     * Una scheda USB come la Zoom H4 si presenta come "cuffia USB": quando arriva una chiamata (anche WhatsApp o
     * simili) Android sposta lì suoneria e conversazione. Se l'app la tiene aperta in esclusiva (MMAP) il sistema
     * audio va in conflitto: l'arresto impiega 10 s, la scheda sparisce dall'elenco e torna solo riavviando il
     * telefono (rapporto del 28/10 19:15). Quindi: appena la modalità audio esce da "normale" si chiudono gli
     * stream, e alla fine della chiamata si riparte da soli. La modalità si legge senza permessi.
     */
    private var pausedForCall = false
    private var lastAudioMode = AudioManager.MODE_NORMAL
    private var modeListener: AudioManager.OnModeChangedListener? = null
    private var modePoll: Job? = null

    private fun inCall(mode: Int) = mode != AudioManager.MODE_NORMAL && mode != AudioManager.MODE_INVALID && mode != AudioManager.MODE_CURRENT

    private fun modeName(mode: Int) = when (mode) {
        AudioManager.MODE_NORMAL -> "normale"
        AudioManager.MODE_RINGTONE -> "squillo"
        AudioManager.MODE_IN_CALL -> "chiamata"
        AudioManager.MODE_IN_COMMUNICATION -> "chiamata via app (VoIP)"
        4 -> "filtro chiamate"
        5 -> "chiamata reindirizzata"
        6 -> "comunicazione reindirizzata"
        else -> "modalità $mode"
    }

    private fun watchAudioMode() {
        lastAudioMode = audioManager.mode
        if (lastAudioMode != AudioManager.MODE_NORMAL) AppLog.log("Modalità audio all'apertura: ${modeName(lastAudioMode)}")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val l = AudioManager.OnModeChangedListener { m -> onAudioModeChanged(m) }
            runCatching { audioManager.addOnModeChangedListener(mainExecutor, l); modeListener = l }
                .onFailure { AppLog.log("Ascolto della modalità audio non disponibile: $it") }
        }
        // anche come rete di sicurezza sulle versioni nuove: un controllo leggero ogni 300 ms
        modePoll = lifecycleScope.launch {
            while (true) {
                delay(300)
                val m = audioManager.mode
                if (m != lastAudioMode) onAudioModeChanged(m)
            }
        }
    }

    /** Motivo di un riavvio da fare quando l'utente torna nell'app (in secondo piano Android non apre l'ingresso). */
    private var restartOnForeground: String? = null

    private fun restartAfterPause(why: String) {
        restartOnForeground = null
        AppLog.log("$why: riavvio del motore")
        message = T.s(R.string.s_0_audio_restarted, why)
        refreshDevices(autoSelectUsb = true)
        startEngine()
    }

    private val stoppedBySystem get() = T.s(R.string.android_had_stopped_audio_in)

    private fun unwatchAudioMode() {
        modeListener?.let { l -> runCatching { audioManager.removeOnModeChangedListener(l) } }
        modeListener = null
        modePoll?.cancel()
        modePoll = null
    }

    private fun onAudioModeChanged(mode: Int) {
        if (mode == lastAudioMode) return
        val was = lastAudioMode
        lastAudioMode = mode
        AppLog.log("Modalità audio del telefono: ${modeName(was)} → ${modeName(mode)} (motore ${if (running) "acceso" else "spento"})")
        if (inCall(mode)) {
            if ((running || busy) && !pausedForCall) { // anche un avvio in corso: lo si ferma appena finisce
                pausedForCall = true
                AppLog.log("Chiamata: arresto del motore per liberare la scheda audio")
                message = T.s(R.string.call_audio_stopped_so_interface)
                lifecycleScope.launch {
                    while (busy) delay(100) // un avvio/arresto in corso finisce prima
                    if (running) stopEngine()
                }
            }
        } else if (!inCall(mode) && pausedForCall) {
            lifecycleScope.launch {
                delay(1500) // il sistema rimette a posto l'instradamento
                if (inCall(audioManager.mode) || !pausedForCall) return@launch
                pausedForCall = false
                while (busy) delay(100)
                if (running) return@launch
                // in secondo piano Android non lascia aprire il microfono (l'ingresso della scheda): si riparte
                // quando l'utente torna nell'app
                if (lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) restartAfterPause(T.s(R.string.call_ended))
                else { restartOnForeground = "Chiamata finita"; AppLog.log("Fine chiamata: riavvio al ritorno nell'app") }
            }
        }
    }

    /** Riavvio chiesto mentre un'operazione del motore era in corso (prima si perdeva: es. canale IN2 scelto durante l'avvio). */
    private var restartQueued = false

    private fun restartEngine() {
        pendingRestart?.cancel()
        pendingRestart = null
        if (busy) { restartQueued = true; return }
        if (!running) return
        launchEngineOp("riavvio audio") {
            val wasUsb = runningUsb
            val wasRate = runningRate
            doStop()
            // Scheda USB e frequenza diversa: la scheda deve riagganciare il suo clock e riaprirla subito può staccarla dal bus
            // (H4n, 6/11: sparita dopo un 44,1 -> 48 kHz fatto in 2 s, tornata solo ricollegando il cavo). Si aspetta un poco.
            val newRate = AudioDevices.chooseSampleRate(audioManager, coherentInput(inputDev, outputDev).takeIf { it.id != AudioDevices.NONE_ID } ?: AudioDevices.SYSTEM_DEFAULT, outputDev, sampleRatePref)
            if (wasUsb && wasRate > 0 && newRate != wasRate) {
                AppLog.log("Cambio di frequenza con la scheda USB ($wasRate -> $newRate Hz): pausa di 1,5 s")
                delay(1500)
            }
            doStart()
        }
    }

    /** Riavvio dopo una scelta che si cambia spesso più volte di fila (frequenza, canale): si aspetta che l'utente smetta. */
    private fun scheduleRestart() {
        pendingRestart?.cancel()
        pendingRestart = lifecycleScope.launch {
            delay(600)
            pendingRestart = null
            restartEngine()
        }
    }

    private fun stopEngine() {
        if (busy) return
        busy = true
        AppLog.log("Richiesta: arresto audio")
        AppLog.beginOp("arresto audio")
        val t0 = SystemClock.elapsedRealtime()
        val dog = watchdog("arresto audio")
        lifecycleScope.launch {
            doStop()
            dog.cancel()
            AppLog.endOp()
            engineStuck = null
            AppLog.log("Arresto audio completato in ${SystemClock.elapsedRealtime() - t0} ms")
            running = false
            restartQueued = false // motore spento: le nuove scelte valgono al prossimo avvio
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            busy = false
        }
    }

    private fun onDeviceDisconnected(detached: Boolean = false) {
        // Subito dopo l'avvio una scheda USB può "staccarsi" perché Android la riconfigura (ingresso + uscita):
        // si riprova da soli un paio di volte prima di dichiararla scollegata.
        val now = SystemClock.elapsedRealtime()
        val early = now - startedAt < 4000 || now - lastUsbAddedAt < 4000 // dopo l'avvio o una scheda appena collegata
        if (early && autoRetries < 2 && !inCall(audioManager.mode)) {
            autoRetries++
            running = false
            refreshDevices(autoSelectUsb = true)
            AppLog.log("Scheda staccata subito dopo l'avvio: nuovo tentativo automatico $autoRetries")
            dumpEngineLog("scheda staccata")
            launchEngineOp("riavvio automatico") { doStop(); kotlinx.coroutines.delay(400); doStart() }
            return
        }
        if (!detached && restartUsbStream(now)) return
        running = false
        recorder.onEngineStopping()
        AppLog.log("Dispositivo audio scollegato mentre il motore era acceso")
        message = T.s(R.string.audio_device_disconnected_reconnect_in)
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        lifecycleScope.launch { doStop() }
        refreshDevices(autoSelectUsb = true)
    }

    /**
     * Driver USB dell'app: il flusso si è fermato. Se la scheda è ancora lì si riparte da soli, al più [UsbDriver.MAX_RESTARTS]
     * volte al minuto: in concerto nessuno guarda lo schermo. Anche se è sparita dal bus: quando il collegamento cede (Tascam in
     * USB 3, 16/12) il telefono la resetta e la ritrova in meno di un secondo, senza dire che è stata staccata; se l'hanno
     * staccata davvero l'avviso di Android arriva subito e chiude la scheda. false = niente da fare qui, vale la strada solita
     * (scheda scollegata).
     */
    private fun restartUsbStream(now: Long): Boolean {
        if (runningOut != UsbDriver.ID || !usbDriver.isOpen || inCall(audioManager.mode)) return false
        if (!UsbDriver.mayRestart(now, usbRestarts)) return false
        usbRestarts += now
        running = false
        val lost = stats[Stat.USB_UNPLUGGED] > 0.5f
        AppLog.log(if (lost) "La scheda USB è sparita dal bus: se non l'hanno staccata riparto da solo" else "Il flusso USB si è fermato: riparto da solo")
        message = T.s(R.string.usb_stream_restarting)
        lifecycleScope.launch {
            doStop()
            delay(1_000)
            if (running || busy) return@launch // riacceso a mano nel frattempo
            if (usbDriver.isOpen && usbDriver.isAttached && outputDev.id == UsbDriver.ID) launchEngineOp("riavvio della scheda USB") {
                val err = doStart()
                if (err.isEmpty() && lost) {
                    AppLog.log("Il collegamento USB era caduto e si è ripreso (cavo, adattatore o alimentazione della scheda)")
                    message = T.s(R.string.usb_link_dropped)
                }
                err
            }
            else {
                message = T.s(R.string.audio_device_disconnected_reconnect_in)
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }
        return true
    }

    private fun mmapPolicyText(p: Int): String = when (p) { 0 -> "non specificata"; 1 -> "mai"; 2 -> "auto"; 3 -> "sempre"; else -> "?" }

    private fun appVersion(): String =
        runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull() ?: "?"

    /** Con il numero della build (quello dell'esecuzione della CI su GitHub): il nome della versione non cambia quasi mai. */
    private fun appBuild(): String =
        "${appVersion()} (build ${runCatching { packageManager.getPackageInfo(packageName, 0).longVersionCode }.getOrNull() ?: "?"})"

    private fun describeDevice(d: AudioDeviceInfo): String = buildString {
        append(d.productName).append(" [").append(AudioDevices.typeName(d.type)).append(", id ").append(d.id)
        append(if (d.isSource) ", ingresso" else "").append(if (d.isSink) ", uscita" else "")
        if (d.sampleRates.isNotEmpty()) append(", ").append(d.sampleRates.joinToString("/")).append(" Hz")
        if (d.channelCounts.isNotEmpty()) append(", canali ").append(d.channelCounts.joinToString("/"))
        append("]")
    }

    /** Righe di logcat di questo processo (un'app può leggere i propri log senza permessi). */
    private fun ownLogcat(): String = runCatching {
        val p = Runtime.getRuntime().exec(arrayOf("logcat", "-d", "-v", "threadtime", "-t", "2000", "--pid", android.os.Process.myPid().toString()))
        val text = p.inputStream.bufferedReader().use { it.readText() }
        p.waitFor()
        text
    }.getOrElse { "logcat non disponibile: ${it.message}" }

    /**
     * Chip, kernel e controller USB del telefono, per le schede che si comportano diversamente da un telefono all'altro
     * (il sospetto sul controller USB di alcuni tablet). Tutto in sola lettura: ciò che Android non lascia leggere resta "?".
     */
    private fun chipAndUsbHostInfo(): String {
        fun read(path: String): String? = runCatching { File(path).readText().trim().takeIf { it.isNotEmpty() } }.getOrNull()
        val soc = if (Build.VERSION.SDK_INT >= 31) "${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}".trim() else ""
        val chip = listOf(soc, Build.HARDWARE, Build.BOARD).filter { it.isNotBlank() && it != "unknown" }.distinct().joinToString(" / ")
        val kernel = System.getProperty("os.version") ?: "?"
        val udc = runCatching { File("/sys/class/udc").list()?.sorted()?.joinToString(", ") }.getOrNull()?.takeIf { it.isNotEmpty() } ?: "?"
        val roots = runCatching { File("/sys/bus/usb/devices").list()?.filter { it.startsWith("usb") }?.sorted() }.getOrNull().orEmpty()
        val host = roots.mapNotNull { r ->
            val prod = read("/sys/bus/usb/devices/$r/product") ?: return@mapNotNull null
            "$r: $prod" + (read("/sys/bus/usb/devices/$r/manufacturer")?.let { " ($it)" } ?: "")
        }.joinToString("; ").ifEmpty { "?" }
        return "chip ${chip.ifEmpty { "?" }}, kernel $kernel, controller in modo dispositivo (udc) $udc, radici USB $host"
    }

    /** Rapporto completo per la diagnosi: app, telefono, schede audio, stato del motore, registri. */
    private fun buildDiagnosticReport(): String = buildString {
        val now = java.text.SimpleDateFormat("dd/MM/yyyy HH:mm:ss", java.util.Locale.ROOT).format(java.util.Date())
        appendLine("NAM A2 on Android ${appBuild()} · rapporto di diagnosi · $now")
        appendLine("Telefono: ${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE}), Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        appendLine("Chip e USB: ${chipAndUsbHostInfo()}")
        appendLine("Motore: ${if (running) "acceso" else "spento"}${if (busy) ", operazione in corso" else ""}")
        runCatching { NativeEngine.nativeDiagStage() }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { appendLine("Operazione del motore in corso: $it") }
        engineStuck?.let { appendLine("Motore bloccato in: $it") }
        val s = stats
        appendLine("Statistiche: ${s[Stat.SAMPLE_RATE].toInt()} Hz, burst ${s[Stat.FRAMES_PER_BURST].toInt()}, buffer ${s[Stat.BUFFER_FRAMES].toInt()}, " +
            "esclusivo ${s[Stat.EXCLUSIVE] > 0.5f}, xrun ${s[Stat.XRUNS].toInt()}, stato ${s[Stat.STATE].toInt()}")
        appendLine("Frequenze: motore ${s[Stat.SAMPLE_RATE].toInt()} Hz · stream uscita ${s[Stat.OUT_STREAM_RATE].toInt()} / ingresso ${s[Stat.IN_STREAM_RATE].toInt()} Hz · " +
            "hardware secondo Android ${s[Stat.OUT_HW_RATE].toInt()} / ${s[Stat.IN_HW_RATE].toInt()} Hz (0 = non lo dice)" +
            (if (s[Stat.OUT_STREAM_RATE] > 0f && (s[Stat.OUT_STREAM_RATE] != s[Stat.SAMPLE_RATE] || s[Stat.IN_STREAM_RATE] != s[Stat.SAMPLE_RATE])) " · conversione nel motore" else ""))
        appendLine("Buffer scelto:${if (bufferAuto) "automatico" else "$bufferBursts burst"} · canale IN${inputChannel + 1} · permesso audio: $hasMicPermission")
        appendLine("Latenza minima: ${if (minLatency) "sì" else "no"} · buffer ${if (s[Stat.BUFFER_AUTO] > 0.5f) "automatico" else "fisso"}, aumenti ${s[Stat.BUFFER_RAISES].toInt()} · ADPF ${adpfText(s[Stat.ADPF].toInt())} · carico CPU ${(s[Stat.CPU_LOAD] * 100).toInt()} %")
        appendLine("Avvio: modo ${s[Stat.ATTEMPT].toInt()}, eventi di sistema ${s[Stat.START_SYSTEM_EVENTS].toInt()} · MMAP uscita ${s[Stat.MMAP_OUT].toInt()} ingresso ${s[Stat.MMAP_IN].toInt()} · " +
            "politica MMAP esclusiva (Android 16) uscita ${mmapPolicyText(s[Stat.MMAP_POLICY_OUT].toInt())} ingresso ${mmapPolicyText(s[Stat.MMAP_POLICY_IN].toInt())}")
        appendLine("Latenza stimata ${"%.1f".format(s[Stat.LATENCY_MS])} ms (uscita ${"%.1f".format(s[Stat.OUT_LATENCY_MS])}, ingresso ${"%.1f".format(s[Stat.IN_LATENCY_MS])}, " +
            "ponte ${"%.1f".format(1000f * s[Stat.BRIDGE_DELAY] / max(1f, s[Stat.SAMPLE_RATE]))}) · burst d'ingresso ${s[Stat.INPUT_BURST].toInt()}")
        appendLine("Ponte d'ingresso: stato ${s[Stat.BRIDGE_STATE].toInt()}, margine ${s[Stat.BRIDGE_MARGIN].toInt()} frame, buchi ${s[Stat.INPUT_UNDERRUNS].toInt()}, tagli ${s[Stat.BRIDGE_SPLICES].toInt()}, " +
            "deriva ${"%.1f".format(s[Stat.BRIDGE_DRIFT])} ppm (fonte ${s[Stat.BRIDGE_DRIFT_SOURCE].toInt()}), flusso ${s[Stat.INPUT_FLOW].roundToInt()} %, " +
            "zero digitale ${s[Stat.INPUT_ZERO_MS].roundToInt()} ms, segnale ${if (s[Stat.INPUT_SIGNAL] > 0.5f) "sì" else "no"}")
        // dove nasce un difetto che i contatori non vedono (sessione in corso; quelle finite sono nel registro del motore)
        runCatching { NativeEngine.nativeSignalText() }.getOrNull()?.takeIf { it.isNotEmpty() }?.let {
            appendLine("Segnale (salti al minuto, ${if (running) "sessione in corso" else "ultima sessione"}): $it")
        }
        appendLine("Canali d'ingresso: ${s[Stat.INPUT_CHANNELS].toInt()} (usa IN${s[Stat.INPUT_CHANNEL_USED].toInt() + 1}) · picchi recenti " +
            channelPeakHold.take(s[Stat.INPUT_CHANNELS].toInt().coerceIn(1, 8)).joinToString(" ") { "%.3f".format(it) } +
            " · Android silenzia l'app: ${silencedBySystem(s)}")
        appendLine("Appreso per queste schede: " + (sessionKey?.let { loadProfile(it).toString() } ?: "-"))
        appendLine()
        appendLine("== USB ==")
        val usb = usbDevicesInfo()
        if (usb.isEmpty()) appendLine("nessun dispositivo USB")
        usb.forEach { appendLine(UsbAudioCheck.describe(it)) }
        appendLine("Routing audio USB disattivato (Opzioni sviluppatore): ${usbRoutingDisabled() ?: "non leggibile"}")
        appendLine("Registrazioni attive: " + runCatching {
            audioManager.activeRecordingConfigurations.joinToString { "sorgente ${it.clientAudioSource}${if (it.isClientSilenced) " SILENZIATA" else ""}" }
                .ifEmpty { "nessuna" }
        }.getOrDefault("?"))
        appendLine()
        appendLine(deviceReport())
        appendLine()
        appendLine("== Tutti i dispositivi audio ==")
        audioManager.getDevices(AudioManager.GET_DEVICES_ALL).forEach { appendLine(describeDevice(it)) }
        appendLine()
        append(runCatching { midi.diagnosticText() }.getOrElse { "== MIDI ==\nerrore: $it\n" })
        appendLine()
        appendLine("== Accordatore ==")
        appendLine("Cromatico · La4 ${tuner.a4.roundToInt()} Hz")
        appendLine()
        appendLine("== Registro del motore (questa esecuzione) ==")
        append(runCatching { NativeEngine.nativeDiagLog() }.getOrDefault("(non disponibile)"))
        appendLine()
        appendLine("== Registro dell'app (anche le esecuzioni precedenti) ==")
        append(AppLog.fileText().takeLast(120_000))
        appendLine()
        appendLine("== Scatola nera (sessioni audio, dalla più recente) ==")
        append(BlackBox.report())
        appendLine()
        appendLine("== Uscite precedenti del processo (Android 11+) ==")
        appendLine(exitReasonsText())
        appendLine()
        appendLine("== logcat salvato alla prima anomalia di avvio ==")
        appendLine(runCatching { anomalyFile().takeIf { it.exists() }?.readText() }.getOrNull() ?: "nessuna anomalia registrata")
        appendLine()
        appendLine("== logcat del processo ==")
        append(ownLogcat().takeLast(200_000))
    }

    override fun saveDiagnosticReport() {
        AppLog.log("Rapporto di diagnosi richiesto")
        lifecycleScope.launch {
            pendingReport = withContext(Dispatchers.IO) { buildDiagnosticReport() }
            val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.ROOT).format(java.util.Date())
            reportSaver.launch("diagnostica-namA2-$stamp.txt")
        }
    }

    /**
     * Condivide il rapporto di diagnosi (posta o altra app): il file va in `cache/reports` e si allega con un FileProvider
     * (nessun permesso di archiviazione). Nessun destinatario predefinito: l'utente sceglie l'app, a chi mandarlo e se spedirlo.
     */
    override fun sendDiagnosticReport() {
        AppLog.log("Rapporto di diagnosi: condivisione")
        lifecycleScope.launch {
            val file = withContext(Dispatchers.IO) {
                runCatching {
                    val dir = File(cacheDir, "reports").apply { mkdirs() }
                    dir.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 24 * 3600 * 1000L }?.forEach { it.delete() }
                    val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.ROOT).format(java.util.Date())
                    File(dir, "diagnostica-namA2-$stamp.txt").also { it.writeText(buildDiagnosticReport()) }
                }.getOrNull()
            }
            if (file == null) { message = T.s(R.string.couldnt_save_report); return@launch }
            val uri = androidx.core.content.FileProvider.getUriForFile(this@MainActivity, "$packageName.reports", file)
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, T.s(R.string.report_email_subject, appVersion()))
                putExtra(Intent.EXTRA_TEXT, T.s(R.string.report_email_body))
                putExtra(Intent.EXTRA_STREAM, uri)
                clipData = android.content.ClipData.newRawUri("", uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            try {
                startActivity(Intent.createChooser(send, T.s(R.string.send_report)))
            } catch (e: android.content.ActivityNotFoundException) {
                message = T.s(R.string.no_email_app_use_save_report)
            }
        }
    }

    /** Chiude davvero l'app (processo compreso): l'unico modo di liberare un'operazione del motore bloccata nel sistema. */
    override fun closeApp() {
        AppLog.log("Chiusura forzata dall'utente (motore bloccato: ${engineStuck ?: "no"})")
        finishAndRemoveTask()
        android.os.Process.killProcess(android.os.Process.myPid())
    }

    /** Dati utili per la diagnosi di un avvio fallito. */
    private fun deviceReport(): String = buildString {
        fun d(label: String, dev: AudioDev) = append(label).append(": ").append(dev.name)
            .append(" (id ").append(dev.id).append(", frequenze ")
            .append(if (dev.sampleRates.isEmpty()) "qualsiasi" else dev.sampleRates.joinToString("/"))
            .append(", canali ").append(if (dev.channelCounts.isEmpty()) "qualsiasi" else dev.channelCounts.joinToString("/"))
            .append(")\n")
        d("Ingresso", inputDev)
        d("Uscita", outputDev)
        append("Ingressi disponibili: ").append(inputs.joinToString { "${it.name} (id ${it.id})" }).append("\n")
        append("Uscite disponibili: ").append(outputs.joinToString { "${it.name} (id ${it.id})" }).append("\n")
        append("Frequenza richiesta: ").append(AudioDevices.chooseSampleRate(audioManager, inputDev, outputDev, sampleRatePref)).append(" Hz (scelta: ").append(if (sampleRatePref == 0) "automatica" else "$sampleRatePref Hz").append(")\n")
        append("Frequenza nativa del telefono: ").append(audioManager.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE) ?: "?").append(" Hz\n")
        append("Driver USB dell'app: ").append(
            if (usbDriver.isOpen) (usbDriverStatus ?: "aperto") + " · " + runCatching { NativeEngine.nativeUsbStatus() }.getOrDefault("?")
            else if (usbDriverAll) "non in uso (scelto per tutte le schede)" else "non in uso",
        ).append("\n")
        usbDriver.info?.describe?.takeIf { it.isNotBlank() }?.let { append(it.trimEnd()).append("\n") }
        usbDriver.midiText()?.let { append("Presa MIDI della scheda: ").append(it).append("\n") }
        append("Modalità audio del telefono: ").append(modeName(audioManager.mode)).append(if (pausedForCall) " (motore fermato per la chiamata)" else "").append("\n")
        append(runCatching { recorder.diagnosticText() }.getOrDefault("Registrazione: ?")).append("\n")
        append("Telefono: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
            .append(", Android ").append(Build.VERSION.RELEASE).append(" (API ").append(Build.VERSION.SDK_INT).append(")")
    }

    private fun refreshDevices(autoSelectUsb: Boolean) {
        inputs = listOf(AudioDevices.NONE) + AudioDevices.list(audioManager, inputs = true) + listOfNotNull(usbDriver.audioDev(input = true))
        outputs = AudioDevices.list(audioManager, inputs = false) + listOfNotNull(usbDriver.audioDev(input = false))
        // Ordine: la scelta salvata dall'utente (per nome: l'id cambia a ogni collegamento), poi una scheda USB
        // collegata (preferita anche al microfono interno), poi la scelta corrente, infine il predefinito.
        fun pick(list: List<AudioDev>, current: AudioDev, savedKey: String): AudioDev {
            val saved = prefs.getString(savedKey, null)
            return list.firstOrNull { saved != null && it.name == saved && it.id != 0 }
                ?: (if (autoSelectUsb) list.firstOrNull { it.id == UsbDriver.ID } ?: list.firstOrNull { it.isUsb } else null)
                ?: list.firstOrNull { it.id == current.id }
                ?: (if (saved == AudioDevices.SYSTEM_DEFAULT.name) AudioDevices.SYSTEM_DEFAULT else null)
                ?: list.firstOrNull { it.isUsb }
                ?: AudioDevices.SYSTEM_DEFAULT
        }
        outputDev = pick(outputs, outputDev, "output_dev")
        val saved = prefs.getString("input_dev", null)
        // scheda audio nativa di Android (microfono e casse integrati) e nessuna scelta salvata: ingresso «Nessuno»
        val nativeOut = !outputDev.isUsb && (outputDev.id == 0 || outputDev.type == android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
        inputDev = if (saved == null && nativeOut && !autoSelectUsb) AudioDevices.NONE else pick(inputs, inputDev, "input_dev")
    }

    /**
     * Uscita USB con ingresso non USB (es. microfono interno): molti telefoni (Samsung compresi) rifiutano la
     * combinazione e chiudono gli stream ("Disconnected"). Si usa l'ingresso della stessa scheda o, se Android
     * non lo elenca, il "predefinito di sistema", che con una scheda USB collegata viene instradato su di essa.
     */
    private fun coherentInput(inDev: AudioDev, outDev: AudioDev): AudioDev {
        if (inDev.id == AudioDevices.NONE_ID) return inDev // «Nessuno» vale anche con una scheda USB
        if (!outDev.isUsb || inDev.isUsb) return inDev
        val usbIn = inputs.firstOrNull { it.isUsb && it.name.substringBefore(" · ") == outDev.name.substringBefore(" · ") }
            ?: inputs.firstOrNull { it.isUsb }
        return usbIn ?: AudioDevices.SYSTEM_DEFAULT
    }

    private fun loadModelFromUri(slot: Int, uri: Uri, persist: Boolean, announce: Boolean = false) {
        val s = modelState(slot)
        val isPedal = isPedalSlot(slot)
        s.loading = true
        lifecycleScope.launch {
            var kept: Uri? = null // copia nella libreria dell'app, se il file veniva da fuori
            var cab = false // il file dice di avere già la cassa
            val error = withContext(Dispatchers.IO) {
                try {
                    val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: return@withContext T.s(R.string.cant_open_file)
                    if (bytes.size > 64 * 1024 * 1024) return@withContext T.s(R.string.file_too_large_be_nam)
                    if (!isPedal) cab = org.nama2.android.rig.NamGear.hasCab(bytes)
                    EngineText.localize(EngineCommands.queue.await(if (isPedal) "carica pedale NAM" else "carica modello ${slot + 1}") {
                        if (isPedal) NativeEngine.nativeLoadPedalAt(pedalInst(slot), bytes) else NativeEngine.nativeLoadModel(slot, bytes)
                    }).also { // parse + costruzione rete + prewarm (fuori dal thread audio)
                        if (it.isEmpty()) kept = keepCopy(LibKind.MODEL, uri, bytes)
                    }
                } catch (e: Exception) {
                    e.message ?: T.s(R.string.read_error)
                }
            }
            s.loading = false
            if (error.isEmpty()) {
                val stored = kept ?: uri
                if (kept != null || persist) {
                    // il file è nella libreria dell'app: il permesso sul file di origine non serve più
                    if (kept == null) runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                    prefs.edit().putString("model_uri_$slot", stored.toString()).apply()
                }
                s.fileName = displayName(stored)
                s.hasCab = cab
                if (cab && announce && slot in 0..1) {
                    // la IR non serve: si spegne da sola (si può riaccendere) e un avviso dice perché
                    setParam(if (slot == 0) Param.AMP1_IR_ON else Param.AMP2_IR_ON, 0f)
                    android.widget.Toast.makeText(this@MainActivity, T.s(R.string.cab_included_ir_off), android.widget.Toast.LENGTH_SHORT).show()
                }
                if (isPedal && s.full) EngineCommands.queue.submit("dimensione pedale NAM", op = { NativeEngine.nativeSetPedalSizeAt(pedalInst(slot), 1f) })
                refreshSlotInfo(slot)
            } else {
                message = if (isPedal) T.s(R.string.nam_pedal_error, error) else T.s(R.string.slot_0_1, slot + 1, error)
                if (!persist) prefs.edit().remove("model_uri_$slot").apply()
            }
        }
    }

    override fun clearSlot(slot: Int) {
        lifecycleScope.launch {
            EngineCommands.queue.await("svuota modello ${slot + 1}") { if (isPedalSlot(slot)) NativeEngine.nativeClearPedalAt(pedalInst(slot)) else NativeEngine.nativeClearModel(slot) }
            prefs.edit().remove("model_uri_$slot").apply()
            modelState(slot).apply { fileName = null; info = ""; slimmable = false; pnam = null; hasCab = false }
        }
    }

    override fun setSlotSize(slot: Int, full: Boolean) {
        val s = modelState(slot)
        if (s.full == full) return
        s.full = full
        prefs.edit().putBoolean("slot_full_$slot", full).apply()
        // Il cambio Lite/Full ri-prepara la sotto-rete: si fa fuori dal main thread
        val v = if (full) 1f else 0f
        EngineCommands.queue.submit("dimensione modello ${slot + 1}", op = {
            if (isPedalSlot(slot)) NativeEngine.nativeSetPedalSizeAt(pedalInst(slot), v) else NativeEngine.nativeSetModelSize(slot, v)
        })
    }

    override fun pickIr(slot: Int) {
        irPickerSlot = slot
        irPicker.launch(arrayOf("audio/x-wav", "audio/wav", "audio/*", "application/octet-stream"))
    }

    private fun loadIrFromUri(slot: Int, uri: Uri, persist: Boolean) {
        val s = irState(slot)
        s.irLoading = true
        lifecycleScope.launch {
            var kept: Uri? = null
            val error = withContext(Dispatchers.IO) {
                try {
                    val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: return@withContext T.s(R.string.cant_open_file)
                    if (bytes.size > 64 * 1024 * 1024) return@withContext T.s(R.string.file_too_large_be_ir)
                    EngineText.localize(EngineCommands.queue.await("carica IR ${slot + 1}") { NativeEngine.nativeLoadIr(slot, bytes) }).also { // lettura, ricampionamento e FFT fuori dal thread audio
                        if (it.isEmpty()) kept = keepCopy(LibKind.IR, uri, bytes)
                    }
                } catch (e: Exception) {
                    e.message ?: T.s(R.string.read_error)
                }
            }
            s.irLoading = false
            if (error.isEmpty()) {
                val stored = kept ?: uri
                if (kept != null || persist) {
                    if (kept == null) runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                    prefs.edit().putString("ir_uri_$slot", stored.toString()).apply()
                }
                s.irName = displayName(stored)
                refreshIrInfo(slot)
            } else {
                message = if (slot >= IR_FX_SLOT) T.s(R.string.ir_pedal_0, error) else T.s(R.string.ir_for_model_0_1, slot + 1, error)
                if (!persist) prefs.edit().remove("ir_uri_$slot").apply()
            }
        }
    }

    override fun clearIr(slot: Int) {
        lifecycleScope.launch {
            EngineCommands.queue.await("svuota IR ${slot + 1}") { NativeEngine.nativeClearIr(slot) }
            prefs.edit().remove("ir_uri_$slot").apply()
            irState(slot).apply { irName = null; irInfo = "" }
        }
    }

    private fun refreshIrInfo(slot: Int) {
        lifecycleScope.launch {
            val json = EngineCommands.queue.await("info IR ${slot + 1}") { NativeEngine.nativeIrInfo(slot) }
            val o = runCatching { JSONObject(json) }.getOrNull() ?: return@launch
            if (!o.has("seconds")) return@launch
            val parts = mutableListOf<String>()
            parts += "%.0f ms".format(o.optDouble("seconds") * 1000.0)
            val fileRate = o.optDouble("fileRate", 0.0)
            val engineRate = o.optDouble("engineRate", 0.0)
            // «44,1 → 48,0 kHz» = ricampionata; una sola frequenza = il file è già a quella del motore
            if (fileRate > 0) parts += if (abs(fileRate - engineRate) > 1.0 && engineRate > 0) "%.1f → %.1f kHz".format(fileRate / 1000.0, engineRate / 1000.0)
            else "%.1f kHz".format(fileRate / 1000.0)
            if (o.optInt("channels", 1) > 1) parts += T.s(R.string.stereo_mono)
            if (o.optBoolean("truncated")) parts += T.s(R.string.cut_0_s, "%.0f".format(o.optDouble("maxSeconds", 1.0)))
            if (o.optDouble("echoCut", 0.0) > 0.0) parts += T.s(R.string.ir_echo_removed)
            irState(slot).irInfo = parts.joinToString(" · ")
        }
    }

    /**
     * Manopole di un NAM parametrico appena caricato: gli stessi valori di prima se è lo stesso modello, altrimenti i predefiniti
     * del file. Il motore li porta già ai predefiniti; qui si riportano quelli dell'utente (e si aggiorna lo specchio dell'interfaccia).
     */
    private fun applyPnamDefaults(instance: Int, info: org.nama2.android.rig.PnamInfo) {
        val same = prefs.getString("pnam_name_$instance", null) == info.name
        val prev = if (same) info.controls.indices.map { params[Param.pnamControl(instance, it)] } else null
        val vals = org.nama2.android.rig.PnamInfo.initialValues(info.controls, prev)
        vals.forEachIndexed { i, v -> setParamRaw(Param.pnamControl(instance, i), v) }
        for (i in vals.size until Param.PNAM_MAX_CONTROLS) setParamRaw(Param.pnamControl(instance, i), 0f)
        prefs.edit().putString("pnam_name_$instance", info.name).apply()
    }

    private fun refreshSlotInfo(slot: Int) {
        lifecycleScope.launch {
            val json = EngineCommands.queue.await("info modello ${slot + 1}") {
                if (isPedalSlot(slot)) NativeEngine.nativePedalInfoAt(pedalInst(slot)) else NativeEngine.nativeModelInfo(slot)
            }
            val o = runCatching { JSONObject(json) }.getOrNull() ?: return@launch
            val pn = org.nama2.android.rig.PnamInfo.parse(json)
            if (!o.has("architecture") && pn == null) return@launch
            val s = modelState(slot)
            s.pnam = pn
            if (pn != null) applyPnamDefaults(if (isPedalSlot(slot)) pedalControls(slot) else slot, pn)
            // «Copia su…» del pedale NAM: i valori copiati vincono su quelli di serie del file appena caricato
            pendingPedalCopy.remove(slot)?.let { v -> v.forEachIndexed { i, x -> setParamRaw(Param.pnamControl(pedalControls(slot), i), x) } }
            s.slimmable = o.optBoolean("slimmable") || (pn?.hasLite == true)
            val parts = mutableListOf<String>()
            // il nome scritto nel modello si mostra solo se dice qualcosa in più di quello del file, che si legge appena sopra
            o.optString("name").takeIf { it.isNotBlank() && !org.nama2.android.tone.LibNames.repeats(it, s.fileName) }?.let { parts += it }
            if (pn != null) parts += T.s(R.string.pnam_parametric, pn.controls.size.toString())
            // se il modello è «slimmable» l'app mostra da sola la scelta Lite/Full; qui si scrive solo la dimensione fissa
            if (!s.slimmable) parts += T.s(R.string.s_0_fixed_size, o.optString("architecture"))
            val modelRate = o.optDouble("sampleRate", -1.0)
            if (modelRate > 0) parts += "${modelRate.toInt()} Hz"
            if (o.optBoolean("hasLoudness")) parts += "loudness %.1f dB".format(o.optDouble("loudnessDb"))
            val engineRate = o.optDouble("engineRate", 0.0)
            if (modelRate > 0 && engineRate > 0 && abs(modelRate - engineRate) > 1.0) {
                parts += T.s(R.string.engine_runs_at_0_hz, engineRate.toInt())
            }
            s.info = parts.joinToString(" · ")
        }
    }

    /**
     * Copia il file nella libreria dell'app se non c'è già. Restituisce l'indirizzo della copia, oppure null se il file
     * era già nella memoria dell'app o la copia non è riuscita (allora si resta sul file di origine).
     */
    private fun keepCopy(kind: LibKind, uri: Uri, bytes: ByteArray): Uri? {
        if (uri.scheme == "file" && uri.path?.let { library.owns(File(it)) } == true) return null
        val copy = runCatching { Uri.fromFile(library.save(kind, displayName(uri), bytes)) }.getOrNull() ?: return null
        // i preset salvati prima citano ancora l'indirizzo di origine: da ora portano alla copia (anche se il permesso è scaduto)
        prefs.edit().putString("alias:$uri", copy.toString()).apply()
        return copy
    }

    /** Indirizzo da usare per un file citato da un preset: la copia nella libreria, se c'è. */
    private fun resolveUri(uri: String): String = prefs.getString("alias:$uri", null) ?: uri

    override fun libraryItems(ir: Boolean): List<LibItem> = library.list(if (ir) LibKind.IR else LibKind.MODEL)

    override fun loadFromLibrary(slot: Int, ir: Boolean, item: LibItem) {
        val u = Uri.fromFile(item.file)
        if (ir) loadIrFromUri(slot, u, persist = true) else loadModelFromUri(slot, u, persist = true, announce = true)
    }

    override fun deleteFromLibrary(item: LibItem): Boolean = library.delete(item)

    override fun setLibraryCategories(items: List<LibItem>, categories: Set<org.nama2.android.tone.LibCategory>) {
        library.setCategories(items.map { it.file }, categories)
    }

    override fun renameLibraryGroup(ir: Boolean, group: String, newName: String): Boolean {
        val r = library.renameGroup(if (ir) LibKind.IR else LibKind.MODEL, group, newName) ?: return false
        val moved = r.second.entries.associate { Uri.fromFile(it.key).toString() to Uri.fromFile(it.value).toString() }
        if (moved.isNotEmpty()) {
            // chi citava i vecchi indirizzi (modelli e IR in uso, alias dei preset) passa ai nuovi; i vecchi restano come alias
            val e = prefs.edit()
            for ((k, v) in prefs.all) if (v is String && v in moved) e.putString(k, moved[v])
            for ((old, new) in moved) e.putString("alias:$old", new)
            e.apply()
        }
        return true
    }

    override fun deleteGroupFromLibrary(items: List<LibItem>): Boolean = library.deleteGroup(items)

    private fun displayName(uri: Uri): String =
        runCatching {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull() ?: uri.lastPathSegment ?: "modello.nam"

    // ------------------------------------- tap tempo -------------------------------------

    /** Media degli ultimi intervalli (max 4); una pausa > 2 s ricomincia il conteggio. */
    override fun tapTempo() = tapTempoAt(0)

    /** Tap del Delay dell'esemplare [inst] (0 primo, 1 secondo: split, 7z31). */
    override fun tapTempoAt(inst: Int) {
        val now = SystemClock.uptimeMillis()
        if (tapTimes.isNotEmpty() && now - tapTimes.last() > 2000) tapTimes.clear()
        tapTimes.add(now)
        if (tapTimes.size > 5) tapTimes.removeAt(0)
        if (tapTimes.size < 2) return
        val beatMs = (tapTimes.last() - tapTimes.first()).toFloat() / (tapTimes.size - 1)
        setParam(Param.fx(Param.DELAY_BPM, inst), (60000f / beatMs).coerceIn(30f, 300f))
        applyTempoAt(inst)
    }

    /** Tempo del delay = durata della semiminima x suddivisione. */
    override fun applyTempo() = applyTempoAt(0)

    override fun applyTempoAt(inst: Int) {
        val bpm = params[Param.fx(Param.DELAY_BPM, inst)]
        if (bpm <= 0f) return
        setParam(Param.fx(Param.DELAY_TIME_MS, inst), Choices.delayTimeMs(bpm, params[Param.fx(Param.DELAY_SUBDIV, inst)].roundToInt()))
    }

}

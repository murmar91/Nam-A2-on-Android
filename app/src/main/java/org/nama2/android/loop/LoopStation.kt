package org.nama2.android.loop

import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.nama2.android.LoopCmd
import org.nama2.android.LoopStat
import org.nama2.android.NativeEngine
import org.nama2.android.R
import org.nama2.android.T
import org.nama2.android.midi.MidiTrigger
import org.nama2.android.midi.PedalKey
import org.nama2.android.midi.triggerJson
import org.nama2.android.midi.triggerOf
import org.nama2.android.rec.RecordingController
import org.nama2.android.rig.MiniJson
import kotlin.concurrent.thread

/**
 * Loop station (DECISIONI §7z43): un looper a pedale. L'audio è tutto nel motore (engine/LoopStation): qui le impostazioni
 * salvate della pagina, i tasti MIDI ([LoopKeys]: LOOP, REC/PLAY e STOP, §7z47), il looper a 1 switch che lavora senza
 * aprire la pagina ([OneSwitchKeys], §7z47), lo stato per la pagina e il salvataggio come sessione di Studio.
 *
 * Le impostazioni si cambiano solo dal telefono e restano. Tempo, battiti per battuta, suono e volume del clic sono quelli
 * del metronomo dell'app ([RecordingController.metronome]).
 */
class LoopStation(
    private val prefs: SharedPreferences,
    private val recorder: RecordingController,
    /** Soglia della pressione lunga del MIDI (ms). */
    private val holdMs: () -> Long,
    private val engineRunning: () -> Boolean,
    /** Accende il motore se è spento (la loop station ne ha bisogno). */
    private val ensureEngine: () -> Unit,
    private val message: (String) -> Unit,
    /** I tasti della pedaliera (configurazione della Performance), nell'ordine A, B, C… */
    private val pedalKeys: () -> List<PedalKey> = { emptyList() },
    /** I messaggi dei tasti LOOP (assegnazioni generali e della Performance): lo switch di REC/PLAY non è mai uno di questi. */
    private val loopTriggers: () -> List<MidiTrigger> = { emptyList() },
    /** La pagina si apre o si chiude (il MIDI rilascia i tasti tenuti: lo switch di REC/PLAY cambia funzione). */
    private val onOpenChange: (Boolean) -> Unit = {},
) {
    companion object {
        const val EMPTY = 0
        const val COUNT_IN = 1
        const val REC = 2
        const val PLAY = 3
        const val STOPPED = 4

        const val MODE_OVERDUB = 0
        const val MODE_ONE_PASS = 1
        const val MODE_REPLACE = 2

        const val FLAG_MAX_LENGTH = 1
        const val FLAG_NO_MEMORY = 2
        const val FLAG_RATE_CLEARED = 4
        const val FLAG_OVERDUB_WAITING = 8

        const val LEVEL_MAX = 1.5f

        private const val K_MODE = "ls_mode"
        private const val K_METRO = "ls_metro"
        private const val K_COUNT_IN = "ls_countin"
        private const val K_EXIT_KEEP = "ls_exit_keep"
        private const val K_UNDO_HOLD = "ls_undo_hold"
        private const val K_CLICK_LOOP = "ls_click_loop"
        private const val K_LEVEL = "ls_level"
        private const val K_REC_KEY = "ls_rec_key"
        /** Switch di STOP: il tasto scelto, oppure [STOP_NONE]; senza la chiave, il predefinito. */
        private const val K_STOP_KEY = "ls_stop_key"
        private const val STOP_NONE = "none"
        private const val POLL_OPEN_MS = 40L
        private const val POLL_CLOSED_MS = 250L
        /** Looper a 1 switch: dopo l'ultimo tocco, il motore resta pronto almeno tanto anche a loop vuoto. */
        private const val ARM_GRACE_MS = 1500L
    }

    private val main = Handler(Looper.getMainLooper())
    private val keys = LoopKeys()
    private val one = OneSwitchKeys()

    // ---- impostazioni salvate (solo dal telefono) ----
    /** Nuova pressione dopo il primo giro: [MODE_OVERDUB], [MODE_ONE_PASS] o [MODE_REPLACE]. */
    var mode by mutableIntStateOf(prefs.getInt(K_MODE, MODE_OVERDUB).coerceIn(0, 2)); private set
    /** Metronomo: primo giro sul battere e fine alla battuta più vicina. */
    var metronome by mutableStateOf(prefs.getBoolean(K_METRO, false)); private set
    /** Una battuta di conteggio prima del primo giro (col metronomo). */
    var countIn by mutableStateOf(prefs.getBoolean(K_COUNT_IN, true)); private set
    /** LOOP tenuto per uscire: il loop continua a suonare (altrimenti si ferma). */
    var exitKeepsPlaying by mutableStateOf(prefs.getBoolean(K_EXIT_KEEP, false)); private set
    /** REC/PLAY hold 1 s: cancella l'ultimo overdub (una seconda tenuta non fa niente; Ripristina è sulla pagina). */
    var undoHold by mutableStateOf(prefs.getBoolean(K_UNDO_HOLD, true)); private set
    /** Il clic continua anche mentre il loop suona (col metronomo). */
    var clickOnLoop by mutableStateOf(prefs.getBoolean(K_CLICK_LOOP, true)); private set
    /** Volume del loop in uscita (0..[LEVEL_MAX]). */
    var level by mutableFloatStateOf(prefs.getFloat(K_LEVEL, 1f).coerceIn(0f, LEVEL_MAX)); private set
    /** Switch di REC/PLAY scelto (null = predefinito: il primo tasto della pedaliera, il secondo se il primo è LOOP). */
    var recKey by mutableStateOf(readKey(prefs.getString(K_REC_KEY, null))); private set
    /** Switch di STOP scelto (§7z47; null = predefinito: il primo tasto libero della pedaliera). */
    var stopKey by mutableStateOf(prefs.getString(K_STOP_KEY, null).takeIf { it != STOP_NONE }?.let { readKey(it) }); private set
    /** Nessuno switch di STOP. */
    var stopNone by mutableStateOf(prefs.getString(K_STOP_KEY, null) == STOP_NONE); private set

    // ---- pagina ----
    var isOpen by mutableStateOf(false); private set
    var saving by mutableStateOf(false); private set

    // ---- stato del motore (letto a ogni giro di poll) ----
    var state by mutableIntStateOf(EMPTY); private set
    var lengthFrames by mutableLongStateOf(0L); private set
    var position by mutableLongStateOf(0L); private set
    var rate by mutableIntStateOf(48000); private set
    var layers by mutableIntStateOf(0); private set
    /** 0 niente, 1 si può annullare l'ultimo layer, 2 si può ripristinare. */
    var undo by mutableIntStateOf(0); private set
    /** Layer in registrazione: 0 nessuno, 1 overdub, 2 un giro, 3 sostituisci. */
    var recording by mutableIntStateOf(0); private set
    var countInLeft by mutableIntStateOf(0); private set
    var closingFrames by mutableLongStateOf(0L); private set
    var bars by mutableIntStateOf(0); private set
    var loopBpm by mutableDoubleStateOf(0.0); private set
    var loopMeter by mutableIntStateOf(4); private set
    var beat by mutableIntStateOf(-1); private set
    var memoryMb by mutableFloatStateOf(0f); private set
    var flags by mutableIntStateOf(0); private set
    var inLevel by mutableFloatStateOf(0f); private set
    var outLevel by mutableFloatStateOf(0f); private set
    var layerFrames by mutableLongStateOf(0L); private set
    var maxFrames by mutableLongStateOf(180L * 48000L); private set

    /** C'è un loop (che suona, è fermo o si sta registrando): la barra in alto lo mostra anche a pagina chiusa. */
    val active: Boolean get() = state != EMPTY
    val seconds: Double get() = if (rate > 0) lengthFrames.toDouble() / rate else 0.0

    private val buf = DoubleArray(LoopStat.COUNT)
    private var polling = false
    private var released = true
    private var shownFlags = 0

    /** Looper a 1 switch a pagina chiusa: il motore della loop station è pronto (memoria dei primi 10 s). */
    private var armed = false
    private var armedAt = 0L
    /** La pagina si è aperta su un loop del looper a 1 switch: uscendo continua a suonare. */
    private var openedOnOne = false

    // ================================================================================ pagina

    /** Apre la pagina (dal tasto LOOP, da REC/PLAY a pagina chiusa o dal telefono). */
    fun open() {
        ensureEngine()
        push()
        if (!isOpen) {
            isOpen = true
            released = false
            // il loop del looper a 1 switch vive fuori dalla pagina: guardarlo non lo ferma
            openedOnOne = armed && state != EMPTY
            NativeEngine.nativeLoopStationOpen(true)
            onOpenChange(true)
        }
        startPolling()
    }

    /** Il loop continua uscendo: per l'impostazione, o perché la pagina si è aperta su un loop del looper a 1 switch. */
    private val keepOnExit: Boolean get() = exitKeepsPlaying || openedOnOne

    /**
     * Esce dalla pagina: chiude la registrazione in corso, poi il loop si ferma o continua secondo [exitKeepsPlaying]. Anche
     * il ✕ della pagina e il cambio di pagina dalla barra di navigazione.
     */
    fun exit() {
        if (!isOpen) return
        if (engineRunning()) {
            push()
            NativeEngine.nativeLoopStationCommand(if (keepOnExit) LoopCmd.FINISH else LoopCmd.STOP, System.nanoTime())
        }
        isOpen = false
        openedOnOne = false
        keys.releaseAll()
        NativeEngine.nativeLoopStationOpen(false)
        onOpenChange(false)
        startPolling()
    }

    // ================================================================================ comandi (pagina e tasti)

    fun recPlay(eventNanos: Long = System.nanoTime()) {
        if (!isOpen) open()
        command(LoopCmd.REC_PLAY, eventNanos)
    }

    fun stop(eventNanos: Long = System.nanoTime()) = command(LoopCmd.STOP, eventNanos)
    fun clear() = command(LoopCmd.CLEAR, 0L)
    /** Pulsante a schermo: scarta l'overdub in corso, altrimenti annulla o ripristina l'ultimo. */
    fun undoLast() = command(LoopCmd.UNDO, 0L)

    private fun command(cmd: Int, eventNanos: Long) {
        if (!engineRunning()) {
            ensureEngine()
            message(T.s(R.string.loop_engine_off))
            return
        }
        push() // tempo, latenza e clic possono essere cambiati altrove (metronomo, misura della latenza)
        NativeEngine.nativeLoopStationCommand(cmd, eventNanos)
        startPolling()
    }

    // ================================================================================ tasti MIDI

    /** Tasto LOOP giù; [eventNanos] = istante d'arrivo del messaggio (0 = adesso). */
    fun midiLoopPress(nowMs: Long, hasRelease: Boolean, eventNanos: Long) {
        keys.holdMs = holdMs()
        perform(keys.loopPress(nowMs, hasRelease, isOpen, keepOnExit, idle = state == EMPTY || state == STOPPED), eventNanos)
    }

    fun midiLoopRelease(nowMs: Long) = perform(keys.loopRelease(nowMs), 0L)

    /** Switch di REC/PLAY giù (arriva solo a pagina aperta: chiusa, lo switch fa la sua funzione normale). */
    fun midiRecPress(nowMs: Long, hasRelease: Boolean, eventNanos: Long) {
        keys.holdMs = holdMs()
        perform(keys.recPress(nowMs, hasRelease, undoHold), eventNanos)
    }

    fun midiRecRelease(nowMs: Long) = perform(keys.recRelease(nowMs), 0L)

    /** Switch di STOP giù (§7z47; arriva solo a pagina aperta): ferma subito, tenuto cancella. */
    fun midiStopPress(nowMs: Long, hasRelease: Boolean, eventNanos: Long) {
        keys.holdMs = holdMs()
        perform(keys.stopPress(nowMs, hasRelease), eventNanos)
    }

    fun midiStopRelease(nowMs: Long) = perform(keys.stopRelease(nowMs), 0L)

    /**
     * Looper a 1 switch (§7z47): il tasto del MIDI learn fa da looper restando nella pagina in cui si è, con le impostazioni
     * salvate della loop station. A pagina chiusa il motore della loop station si prepara al primo tocco e torna a riposo
     * quando il loop è vuoto.
     */
    fun midiOnePress(nowMs: Long, hasRelease: Boolean, eventNanos: Long) {
        if (!engineRunning()) {
            ensureEngine()
            message(T.s(R.string.loop_engine_off))
            return
        }
        poll() // lo stato di adesso, non quello dell'ultimo giro di poll: decide che cosa fa il tocco
        if (!isOpen) arm()
        one.holdMs = maxOf(LoopKeys.UNDO_HOLD_MIN_MS, holdMs())
        perform(one.press(nowMs, hasRelease, state, undoHold), eventNanos, openPage = false)
    }

    fun midiOneRelease(nowMs: Long) = perform(one.release(nowMs), 0L)

    private fun arm() {
        armed = true
        armedAt = SystemClock.uptimeMillis()
        released = false
        push()
        NativeEngine.nativeLoopStationOpen(true) // anche se già pronto: un'uscita dalla pagina lo chiude
        startPolling()
    }

    private val tickRunnable = Runnable {
        val now = SystemClock.uptimeMillis()
        perform(keys.tick(now) + one.tick(now), 0L)
    }

    private fun perform(acts: List<LoopAct>, eventNanos: Long, openPage: Boolean = true) {
        val ns = if (eventNanos > 0L) eventNanos else System.nanoTime()
        for (a in acts) when (a) {
            LoopAct.OPEN -> open()
            LoopAct.STOP -> stop(ns)
            LoopAct.CLEAR -> clear()
            LoopAct.EXIT -> exit()
            // dal looper a 1 switch la pagina non si apre
            LoopAct.REC_PLAY -> if (openPage) recPlay(ns) else command(LoopCmd.REC_PLAY, ns)
            LoopAct.UNDO_HOLD -> command(LoopCmd.UNDO_HOLD, 0L)
            LoopAct.STOP_DISCARD -> command(LoopCmd.STOP_DISCARD, ns)
        }
        main.removeCallbacks(tickRunnable)
        val next = listOfNotNull(keys.nextTickAt(), one.nextTickAt()).minOrNull()
        next?.let { at -> main.postDelayed(tickRunnable, (at - SystemClock.uptimeMillis()).coerceAtLeast(0L) + 5L) }
    }

    // ================================================================================ impostazioni

    fun chooseMode(m: Int) { mode = m.coerceIn(0, 2); prefs.edit().putInt(K_MODE, mode).apply(); push() }
    fun chooseMetronome(on: Boolean) { metronome = on; prefs.edit().putBoolean(K_METRO, on).apply(); push() }
    fun chooseCountIn(on: Boolean) { countIn = on; prefs.edit().putBoolean(K_COUNT_IN, on).apply(); push() }
    fun chooseExitKeepsPlaying(on: Boolean) { exitKeepsPlaying = on; prefs.edit().putBoolean(K_EXIT_KEEP, on).apply() }
    fun chooseUndoHold(on: Boolean) { undoHold = on; prefs.edit().putBoolean(K_UNDO_HOLD, on).apply() }
    fun chooseClickOnLoop(on: Boolean) { clickOnLoop = on; prefs.edit().putBoolean(K_CLICK_LOOP, on).apply(); push() }

    /** Switch di REC/PLAY: un tasto della pedaliera o uno imparato; null = predefinito. Se era lo switch di STOP, STOP torna al predefinito. */
    fun chooseRecKey(k: PedalKey?) {
        recKey = k
        val e = prefs.edit()
        if (k == null) e.remove(K_REC_KEY) else e.putString(K_REC_KEY, keyJson(k))
        val s = stopKey
        if (k != null && s != null && LoopSwitches.sameKey(s.trigger, k.trigger)) { stopKey = null; e.remove(K_STOP_KEY) }
        e.apply()
    }

    /**
     * Switch di STOP (§7z47): un tasto della pedaliera o uno imparato; null = predefinito. Se era lo switch di REC/PLAY,
     * REC/PLAY torna al predefinito (che lascia stare lo STOP scelto).
     */
    fun chooseStopKey(k: PedalKey?) {
        stopKey = k
        stopNone = false
        val e = prefs.edit()
        if (k == null) e.remove(K_STOP_KEY) else e.putString(K_STOP_KEY, keyJson(k))
        val r = recKey
        if (k != null && r != null && LoopSwitches.sameKey(r.trigger, k.trigger)) { recKey = null; e.remove(K_REC_KEY) }
        e.apply()
    }

    /** Nessuno switch di STOP (§7z47). */
    fun chooseNoStop() {
        stopKey = null
        stopNone = true
        prefs.edit().putString(K_STOP_KEY, STOP_NONE).apply()
    }

    /** Lo switch che adesso fa REC/PLAY a pagina aperta (null = nessuno: pedaliera non configurata e niente imparato). */
    fun recSwitch(): PedalKey? = LoopSwitches.recSwitch(recKey, pedalKeys(), loopTriggers(), stopKey.takeIf { !stopNone })

    /** Lo switch che adesso fa STOP a pagina aperta (§7z47; null = nessuno). */
    fun stopSwitch(): PedalKey? = LoopSwitches.stopSwitch(stopKey, stopNone, pedalKeys(), loopTriggers(), recSwitch())

    private fun keyJson(k: PedalKey): String = MiniJson.write(linkedMapOf("t" to triggerJson(k.trigger), "rel" to k.release))

    @Suppress("UNCHECKED_CAST")
    private fun readKey(json: String?): PedalKey? {
        val m = json?.let { runCatching { MiniJson.parse(it) }.getOrNull() } as? Map<String, Any?> ?: return null
        val t = triggerOf(m["t"] as? Map<String, Any?>) ?: return null
        return PedalKey(t, m["rel"] as? Boolean ?: true)
    }

    /** [save] = fine del trascinamento: il valore si ricorda. */
    fun chooseLevel(v: Float, save: Boolean) {
        level = v.coerceIn(0f, LEVEL_MAX)
        if (save) prefs.edit().putFloat(K_LEVEL, level).apply()
        push()
    }

    /** Impostazioni nel motore (atomici: si può chiamare spesso). */
    fun push() {
        val met = recorder.metronome
        NativeEngine.nativeLoopStationSettings(
            mode, metronome, met.bpm.toDouble(), met.meter, countIn, clickOnLoop, recorder.roundTripFrames(), level,
            met.volume, met.sound, met.accent,
        )
    }

    // ================================================================================ salvataggio come sessione

    /** Il loop come si sente diventa una sessione di Studio (una take, loop A-B acceso, battiti del metronomo). */
    fun saveAsSession() {
        if (saving) return
        if (lengthFrames <= 0L || (state != PLAY && state != STOPPED) || recording != 0) {
            message(T.s(R.string.loop_save_busy))
            return
        }
        saving = true
        val now = System.currentTimeMillis()
        val file = recorder.loopSessionFile(now)
        val frames = lengthFrames
        val r = rate
        val bpm = loopBpm
        val meter = loopMeter
        thread(name = "loop-station-save") {
            val err = runCatching { NativeEngine.nativeLoopStationSave(file.absolutePath) }.getOrElse { it.message ?: "?" }
            main.post {
                saving = false
                if (err.isEmpty()) {
                    val s = recorder.addLoopSession(now, frames, r, bpm, meter)
                    message(T.s(R.string.loop_saved_0, s.name))
                } else {
                    recorder.discardLoopSession(now)
                    message(T.s(R.string.loop_save_failed_0, err))
                }
            }
        }
    }

    // ================================================================================ stato

    private val pollRunnable = object : Runnable {
        override fun run() {
            poll()
            // looper a 1 switch: loop vuoto a pagina chiusa (cancellato, o tocco senza seguito) e il motore torna a riposo
            if (armed && !isOpen && state == EMPTY && SystemClock.uptimeMillis() - armedAt > ARM_GRACE_MS) {
                armed = false
                NativeEngine.nativeLoopStationOpen(false)
            }
            if (isOpen || state != EMPTY || armed) main.postDelayed(this, if (isOpen) POLL_OPEN_MS else POLL_CLOSED_MS)
            else {
                polling = false
                // pagina chiusa e loop vuoto: la memoria del motore torna al sistema
                if (!released) { released = true; NativeEngine.nativeLoopStationRelease() }
            }
        }
    }

    private fun startPolling() {
        if (polling) { if (isOpen) { main.removeCallbacks(pollRunnable); main.post(pollRunnable) }; return }
        polling = true
        main.post(pollRunnable)
    }

    private fun poll() {
        NativeEngine.nativeLoopStationState(buf)
        state = buf[LoopStat.STATE].toInt()
        lengthFrames = buf[LoopStat.LENGTH].toLong()
        position = buf[LoopStat.POSITION].toLong()
        rate = buf[LoopStat.RATE].toInt().coerceAtLeast(1)
        layers = buf[LoopStat.LAYERS].toInt()
        undo = buf[LoopStat.UNDO].toInt()
        recording = buf[LoopStat.RECORDING].toInt()
        countInLeft = buf[LoopStat.COUNT_IN].toInt()
        closingFrames = buf[LoopStat.CLOSING].toLong()
        bars = buf[LoopStat.BARS].toInt()
        loopBpm = buf[LoopStat.BPM]
        loopMeter = buf[LoopStat.METER].toInt()
        beat = buf[LoopStat.BEAT].toInt()
        memoryMb = buf[LoopStat.MEMORY_MB].toFloat()
        flags = buf[LoopStat.FLAGS].toInt()
        inLevel = buf[LoopStat.IN_PEAK].toFloat()
        outLevel = buf[LoopStat.OUT_PEAK].toFloat()
        layerFrames = buf[LoopStat.LAYER_FRAMES].toLong()
        maxFrames = buf[LoopStat.MAX_FRAMES].toLong()
        // avvisi una volta sola, finché la condizione resta
        val fresh = flags and shownFlags.inv()
        if (fresh and FLAG_MAX_LENGTH != 0) message(T.s(R.string.loop_max_length))
        if (fresh and FLAG_NO_MEMORY != 0) message(T.s(R.string.loop_no_memory))
        if (fresh and FLAG_RATE_CLEARED != 0) message(T.s(R.string.loop_rate_cleared))
        shownFlags = flags and (FLAG_MAX_LENGTH or FLAG_NO_MEMORY or FLAG_RATE_CLEARED)
    }

    // in fondo: usa pollRunnable, che deve essere già inizializzato
    init {
        // l'attività rinasce col motore che continua (servizio in primo piano): la pagina riparte chiusa, il loop resta
        NativeEngine.nativeLoopStationOpen(false)
        poll()
        if (active) { released = false; startPolling() }
    }
}

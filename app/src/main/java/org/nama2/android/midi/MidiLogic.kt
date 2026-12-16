package org.nama2.android.midi

import org.nama2.android.rig.HoldKey
import org.nama2.android.rig.HoldMode
import org.nama2.android.rig.MiniJson
import org.nama2.android.rig.bool
import org.nama2.android.rig.float
import org.nama2.android.rig.int
import org.nama2.android.rig.list
import org.nama2.android.rig.str
import org.nama2.android.R
import org.nama2.android.T

// Kotlin puro (nessuna API Android): decodifica dei messaggi e regole di assegnazione, testabili sul PC.

/** Messaggio MIDI di canale già decodificato. [channel] 0..15. */
sealed class MidiEvent {
    abstract val channel: Int
    data class Control(override val channel: Int, val number: Int, val value: Int) : MidiEvent()
    data class Program(override val channel: Int, val program: Int) : MidiEvent()
    data class Note(override val channel: Int, val note: Int, val velocity: Int) : MidiEvent() // velocity 0 = rilascio

    fun describe(): String = when (this) {
        is Control -> T.s(R.string.cc_0_1_channel_2, number, value, channel + 1)
        is Program -> T.s(R.string.program_change_0_channel_1, program + 1, channel + 1)
        is Note -> T.s(R.string.note_0_1_channel_2, note, if (velocity > 0) T.s(R.string.note_pressed) else T.s(R.string.note_released), channel + 1)
    }

    /** Il tasto (o il pedale) che l'ha mandato. */
    fun trigger(): MidiTrigger = when (this) {
        is Control -> MidiTrigger(TriggerKind.CC, number, channel)
        is Program -> MidiTrigger(TriggerKind.PROGRAM, program, channel)
        is Note -> MidiTrigger(TriggerKind.NOTE, note, channel)
    }
}

/**
 * Decodifica di un flusso MIDI (USB o Bluetooth LE già convertito da Android): running status,
 * più messaggi per pacchetto, messaggi real-time intercalati e SysEx ignorati.
 */
class MidiParser {
    private var status = 0
    private val data = IntArray(2)
    private var count = 0
    private var inSysex = false

    fun feed(bytes: ByteArray, offset: Int, length: Int, out: (MidiEvent) -> Unit) {
        val end = (offset + length).coerceAtMost(bytes.size)
        for (i in offset.coerceAtLeast(0) until end) byte(bytes[i].toInt() and 0xFF, out)
    }

    private fun byte(b: Int, out: (MidiEvent) -> Unit) {
        when {
            b >= 0xF8 -> return                       // real-time (clock, start…): non interrompe nulla
            b == 0xF0 -> { inSysex = true; status = 0; return }
            b == 0xF7 -> { inSysex = false; return }
            b >= 0xF0 -> { status = 0; inSysex = false; return } // comuni di sistema: annullano il running status
            b >= 0x80 -> { status = b; count = 0; inSysex = false; return }
        }
        if (inSysex || status == 0) return
        data[count++] = b
        val type = status and 0xF0
        val ch = status and 0x0F
        val needed = if (type == 0xC0 || type == 0xD0) 1 else 2
        if (count < needed) return
        count = 0 // running status: il prossimo dato riusa lo stesso stato
        when (type) {
            0xB0 -> out(MidiEvent.Control(ch, data[0], data[1]))
            0xC0 -> out(MidiEvent.Program(ch, data[0]))
            0x90 -> out(MidiEvent.Note(ch, data[0], data[1]))
            0x80 -> out(MidiEvent.Note(ch, data[0], 0))
            else -> {}
        }
    }
}

/** Tipo di messaggio che fa scattare un'assegnazione. */
enum class TriggerKind { CC, NOTE, PROGRAM }

/**
 * Sorgente di un'assegnazione: un CC, una nota o un Program Change, su un canale (o tutti = -1).
 * Program Change: molte pedaliere mandano solo quelli (la M-Vave Chocolate nel modo di fabbrica: A–D = PC del gruppo),
 * un messaggio per pressione, senza valore né rilascio.
 */
data class MidiTrigger(val kind: TriggerKind, val number: Int, val channel: Int) {
    val isNote: Boolean get() = kind == TriggerKind.NOTE
    val isProgram: Boolean get() = kind == TriggerKind.PROGRAM

    fun matches(e: MidiEvent): Boolean = (channel < 0 || e.channel == channel) && when (e) {
        is MidiEvent.Control -> kind == TriggerKind.CC && e.number == number
        is MidiEvent.Note -> kind == TriggerKind.NOTE && e.note == number
        is MidiEvent.Program -> kind == TriggerKind.PROGRAM && e.program == number
    }

    /** «CC 20», «Nota 60», «PC 3» (Program Change contati da 1, come nel resto dell'app), più il canale. */
    fun label(): String = when (kind) {
        TriggerKind.CC -> "CC $number"
        TriggerKind.NOTE -> T.s(R.string.note_0, number)
        TriggerKind.PROGRAM -> "PC ${number + 1}"
    } + if (channel < 0) T.s(R.string.all_channels) else T.s(R.string.channel_0, channel + 1)
}

/** Cosa fa un'assegnazione. */
enum class MidiActionKind(
    val key: String, val label: String, val continuous: Boolean = false,
    /** Attivo solo mentre il tasto è premuto (serve il rilascio: solo CC e note di tasti momentanei). */
    val momentary: Boolean = false,
    /** false = presente nel menu ma non ancora utilizzabile. */
    val ready: Boolean = true,
    /**
     * Segue pressione e rilascio del tasto a modo suo (MIDI hold, hold del delay): non passa dalla pressione lunga, e sullo
     * stesso tasto la pressione lunga non c'è.
     */
    val ownsKey: Boolean = momentary,
    /** Solo nella vista Performance (la mette la configurazione della pedaliera): non compare nel MIDI learn. */
    val perfOnly: Boolean = false,
) {
    TOGGLE_BLOCK("toggle", T.s(R.string.toggle_effect)),
    TAP_TEMPO("tap", T.s(R.string.delay_tap_tempo)),
    EXPRESSION("expr", T.s(R.string.expression_pedal), continuous = true),
    PRESET_NEXT("next", T.s(R.string.next_preset)),
    PRESET_PREV("prev", T.s(R.string.previous_preset)),
    /** Scene del preset: la successiva o la precedente (dopo l'ultima si torna alla prima). */
    SCENE_NEXT("scenenext", T.s(R.string.next_scene)),
    SCENE_PREV("sceneprev", T.s(R.string.previous_scene)),
    TUNER("tuner", T.s(R.string.tuner)),
    /**
     * Sceglie la scena [MidiMapping.target] del preset, da qualunque pagina e in tutte e due le modalità (le scene stanno nel
     * preset dal 2/12). Si impara toccando una scena nella pagina Scene della modalità Live.
     */
    SELECT_SLOT("slot", T.s(R.string.scene_or_preset)),
    /** Rotary: alterna Fast e Slow (da Brake riparte Fast); col modo «segue il valore» ≥ 64 Fast, < 64 Slow. */
    ROTARY_SPEED("rotary", T.s(R.string.rotary_speed_toggle)),
    /** Pad: il footswitch FREEZE. Pressione, tenuta e doppio tocco seguono il MODO del Pad (Latch, Moment, Auto), come il tasto
     *  Mode del Deep Freeze: lo stesso tasto fa Latch in un preset e Auto in un altro. Moment e tenuta in Auto vogliono un
     *  tasto che mandi il rilascio (CC 127/0 o nota); con un Program Change o un tasto «a ogni messaggio» il Moment fa come
     *  il Latch. Accende il Pad da solo: non serve un'assegnazione on/off. Segue il tasto a modo suo: sullo stesso
     *  tasto niente pressione lunga (7z19). */
    PAD_FREEZE("padfreeze", T.s(R.string.midi_pad_freeze), ownsKey = true),
    /** Pad: svuota (il congelato sfuma, il Pad resta com'è). */
    PAD_CLEAR("padclear", T.s(R.string.midi_pad_clear)),
    /** Pad: toglie l'ultimo strato (come il tocco a metà corsa del Gamechanger Plus). */
    PAD_UNDO("padundo", T.s(R.string.midi_pad_undo)),
    /** Pedale [MidiMapping.target] acceso finché il tasto è premuto, spento al rilascio. */
    BLOCK_HOLD("blockhold", T.s(R.string.pedal_on_midi_hold), momentary = true),
    /** Leslie: Fast finché il tasto è premuto, Slow al rilascio. */
    ROTARY_HOLD("rotaryhold", T.s(R.string.leslie_fast_slow_midi_hold), momentary = true),
    /**
     * Hold del delay (7z20, «DLY hold – MIDI hold»): l'ultimo giro gira all'infinito. Con un tasto momentaneo vale
     * [MidiMapping.holdMode] (Auto, Momentaneo, Fisso); con un Program Change, un tasto a levetta o «sempre 127» ogni messaggio
     * accende o spegne (come il Repeat del TimeFactor); col modo «segue il valore» ≥ 64 acceso, < 64 spento. Usa pressione e
     * rilascio a modo suo: sullo stesso tasto niente pressione lunga.
     */
    DELAY_HOLD("delayhold", T.s(R.string.dly_hold_midi_hold), ownsKey = true),
    /**
     * Loop station (§7z43), tasto LOOP: a pagina chiusa la apre; aperta, tocco = stop, doppio tocco = cancella, tenuto =
     * esci (il loop si ferma o continua secondo l'impostazione). La logica dei tocchi è LoopKeys; segue il tasto a modo suo:
     * sullo stesso tasto niente pressione lunga.
     */
    LOOP_STATION("loopstation", T.s(R.string.midi_loop_station), ownsKey = true),
    /**
     * Looper a 1 switch (§7z47): il tasto fa da looper senza aprire la pagina della loop station, con le sue impostazioni
     * salvate. Tocco = rec, play, overdub; doppio tocco = stop; tenuto = cancella l'ultimo overdub (a loop fermo, il loop).
     * La logica è OneSwitchKeys; come LOOP segue il tasto a modo suo: sullo stesso tasto niente pressione lunga.
     */
    LOOP_ONE("loopone", T.s(R.string.midi_loop_one), ownsKey = true),
    /** Shimmer solo finché il tasto è premuto: da implementare (presente nel menu, non attivo). */
    SHIMMER_HOLD("shimmerhold", T.s(R.string.shimmer_midi_hold), momentary = true, ready = false),
    /**
     * Vista Performance: il tasto della modalità tenuto [MidiMapper.modeHoldMs] (3 s) passa alla modalità successiva. Sullo
     * stesso tasto breve e lunga restano: la breve prima di [MidiMapper.holdMs], la lunga al rilascio prima dei 3 s.
     */
    MODE_NEXT("modenext", T.s(R.string.next_mode), perfOnly = true),
    /**
     * Vista Performance, tap tempo a tasto (7z27): il tasto che lo fa scattare diventa il tasto del tap tempo del delay (ogni
     * pressione batte, subito) finché non si preme un altro tasto, che lo chiude e basta. Pensato per la lunga o la molto
     * lunga: il resto del tempo il tasto fa la sua breve. Si sceglie nella Performance, non nel MIDI learn.
     */
    TAP_MODE("tapmode", T.s(R.string.tap_mode), perfOnly = true),
    ;

    companion object { fun of(key: String?) = entries.firstOrNull { it.key == key } }
}

/** Come un tasto comanda un'azione on/off. */
enum class SwitchMode(val key: String, val label: String) {
    /** Tasto momentaneo (127 alla pressione, 0 al rilascio): agisce alla pressione. */
    PRESS("press", T.s(R.string.on_every_press)),
    /** Ogni messaggio agisce (tasti a levetta 127/0 alternati o che inviano sempre 127). */
    EVERY("every", T.s(R.string.on_every_message)),
    /** Il valore decide lo stato: ≥ 64 acceso, < 64 spento (sincronizza i LED del controller). */
    FOLLOW("follow", T.s(R.string.follows_value_64_on)),
    ;

    companion object { fun of(key: String?) = entries.firstOrNull { it.key == key } }
}

/**
 * Un'assegnazione. [target] = blocco (TOGGLE_BLOCK) o parametro (EXPRESSION).
 * Espressione: [min]/[max] frazione della corsa del parametro (0..1), [invert] per pedali al contrario.
 * Hold del delay: [holdMode] = come lo comanda un tasto momentaneo (JSON «holdMode», scritto solo per DELAY_HOLD).
 * [hold]: scatta con la pressione lunga del tasto (solo CC e note di tasti momentanei: serve il rilascio); il modo non conta.
 * [veryLong]: con [hold], la pressione molto lunga (vista Performance, 7z27; JSON «veryLong», scritto solo se vero).
 */
data class MidiMapping(
    val trigger: MidiTrigger,
    val action: MidiActionKind,
    val target: Int = -1,
    val mode: SwitchMode = SwitchMode.PRESS,
    val min: Float = 0f,
    val max: Float = 1f,
    val invert: Boolean = false,
    val holdMode: HoldMode = HoldMode.AUTO,
    val hold: Boolean = false,
    val veryLong: Boolean = false,
) {
    fun toJson(): Map<String, Any?> = linkedMapOf<String, Any?>(
        "note" to trigger.isNote, "pc" to trigger.isProgram, "num" to trigger.number, "ch" to trigger.channel,
        "action" to action.key, "target" to target, "mode" to mode.key,
        "min" to min.toDouble(), "max" to max.toDouble(), "invert" to invert, "hold" to hold,
    ).also {
        if (action == MidiActionKind.DELAY_HOLD) it["holdMode"] = holdMode.key
        if (veryLong) it["veryLong"] = true
    }

    companion object {
        fun fromJson(m: Map<String, Any?>): MidiMapping? {
            val action = MidiActionKind.of(m.str("action"))?.takeIf { it.ready } ?: return null
            val num = m.int("num", -1)
            if (num !in 0..127) return null
            // "pc" dal 1/12; prima c'erano solo CC e note
            val kind = when {
                m.bool("pc", false) -> TriggerKind.PROGRAM
                m.bool("note", false) -> TriggerKind.NOTE
                else -> TriggerKind.CC
            }
            if (kind == TriggerKind.PROGRAM && (action.continuous || action.momentary)) return null // espressione e «hold» vogliono un CC o una nota
            // "hold" dal 2/12; un Program Change non ha il rilascio, il pedale d'espressione non è un tasto
            val hold = m.bool("hold", false) && kind != TriggerKind.PROGRAM && !action.continuous && !action.ownsKey
            return MidiMapping(
                MidiTrigger(kind, num, m.int("ch", -1).coerceIn(-1, 15)),
                action, m.int("target", -1),
                when {
                    kind == TriggerKind.PROGRAM -> SwitchMode.EVERY
                    hold -> SwitchMode.PRESS
                    else -> SwitchMode.of(m.str("mode")) ?: SwitchMode.PRESS
                },
                m.float("min", 0f).coerceIn(0f, 1f), m.float("max", 1f).coerceIn(0f, 1f), m.bool("invert", false),
                HoldMode.of(m.str("holdMode")) ?: HoldMode.AUTO,
                hold,
                hold && m.bool("veryLong", false),
            )
        }
    }
}

/** Che cosa ha fatto un messaggio: si mostra dopo «Ultimo messaggio» e va nel rapporto di diagnosi. */
sealed class MidiOutcome {
    /** Preso dall'apprendimento (MIDI learn). */
    data object Learn : MidiOutcome()
    /**
     * Messaggio del tasto di un'assegnazione (anche il rilascio di un tasto che agisce alla pressione). Con
     * [MidiMapping.hold] è la pressione lunga, scattata alla soglia ([MidiMapper.tick]) o al rilascio dopo la soglia.
     */
    data class Assigned(val mapping: MidiMapping) : MidiOutcome()
    /** Premuto un tasto che ha anche la pressione lunga: si aspetta il rilascio (breve) o la soglia (lunga). */
    data class Held(val trigger: MidiTrigger) : MidiOutcome()
    /** Rilasciato prima della soglia un tasto che ha solo la pressione lunga: niente. */
    data class NoShort(val trigger: MidiTrigger) : MidiOutcome()
    /** Rilascio di un tasto tenuto mentre arrivava un altro tasto (combinazione o tasto premuto per sbaglio): niente. */
    data class Cancelled(val trigger: MidiTrigger) : MidiOutcome()
    /** Tasto della modalità senza la lunga, rilasciato dopo la soglia della lunga ma prima dei 3 s: niente. */
    data class ModeAborted(val trigger: MidiTrigger) : MidiOutcome()
    /** Tasto con la molto lunga e senza la lunga, rilasciato fra la soglia della lunga e quella della molto lunga: niente. */
    data class VeryLongAborted(val trigger: MidiTrigger) : MidiOutcome()
    /** Un altro tasto ha chiuso il tap tempo a tasto ([MidiActionKind.TAP_MODE]); anche il suo rilascio non fa niente. */
    data class TapEnded(val trigger: MidiTrigger) : MidiOutcome()
    /** Program Change non assegnato: preset globale [index] o, nella pagina Scene della modalità Live, scena [index]. */
    data class Slot(val index: Int, val scene: Boolean) : MidiOutcome()
    /** Program Change non assegnato con «Program Change → preset globali» spento (o su un altro canale). */
    data object ProgramOff : MidiOutcome()
    /** Tasto senza assegnazione. */
    data object Unassigned : MidiOutcome()
    /** Switch di REC/PLAY della loop station aperta (§7z43): la sua funzione normale è sospesa. */
    /** Lo switch di REC/PLAY o, con [stop], quello di STOP della loop station aperta (§7z43, §7z47). */
    data class LoopSwitch(val trigger: MidiTrigger, val stop: Boolean = false) : MidiOutcome()
}

/** Le azioni che il MIDI può comandare nell'app. */
interface MidiTarget {
    fun toggleBlock(block: Int)
    fun setBlockOn(block: Int, on: Boolean)
    fun tapTempo()
    /** Frazione 0..1 della corsa del parametro (stessa scala della manopola). */
    fun setParamFraction(param: Int, fraction: Float)
    fun stepPreset(delta: Int)
    fun selectGlobalPreset(index: Int)
    /** Scena o preset numero [index] per un Program Change non assegnato (dipende dalla pagina aperta). */
    fun selectSlot(index: Int) = selectGlobalPreset(index)
    /** true se [selectSlot] ora sceglie una scena (pagina Scene della modalità Live): solo per dire che cosa ha fatto. */
    fun slotIsScene(): Boolean = false
    /** Tasto assegnato a una scena ([MidiActionKind.SELECT_SLOT]): sempre quella scena del preset, da qualunque pagina. */
    fun selectMappedSlot(index: Int) = selectSlot(index)
    fun toggleTuner()
    /** Scena del preset successiva (+1) o precedente (-1). */
    fun stepScene(delta: Int) {}
    /** Vista Performance: modalità successiva (tasto della modalità tenuto 3 s). */
    fun nextPerformanceMode() {}
    /** Rotary: velocità opposta (Fast ↔ Slow; da Brake, Fast). */
    fun toggleRotarySpeed() {}
    /** Rotary: Fast (true) o Slow (false), per i tasti con il LED che segue il valore. */
    fun setRotaryFast(fast: Boolean) {}
    /** Pad: footswitch FREEZE giù (la logica dei tocchi è PadLogic). [hasRelease] = arriverà anche il rilascio. */
    fun padPress(nowMs: Long, hasRelease: Boolean) {}
    /** Pad: footswitch FREEZE su (anche per un controller scollegato col tasto giù). */
    fun padRelease(nowMs: Long) {}
    fun padClear() {}
    fun padUndo() {}
    /** Loop station (§7z43): tasto LOOP giù e su; [hasRelease] = arriverà anche il rilascio. La logica dei tocchi è LoopKeys. */
    fun loopKeyPress(nowMs: Long, hasRelease: Boolean) {}
    fun loopKeyRelease(nowMs: Long) {}
    /**
     * Loop station: switch di REC/PLAY giù e su. Non è un'assegnazione: è lo switch scelto nella pagina della loop station,
     * che mentre è aperta fa solo questo (lo instrada [MidiController], prima delle assegnazioni).
     */
    fun loopRecPress(nowMs: Long, hasRelease: Boolean) {}
    fun loopRecRelease(nowMs: Long) {}
    /** Loop station: switch di STOP giù e su (§7z47), come quello di REC/PLAY: scelto nella pagina, vale mentre è aperta. */
    fun loopStopPress(nowMs: Long, hasRelease: Boolean) {}
    fun loopStopRelease(nowMs: Long) {}
    /** Looper a 1 switch (§7z47): tasto giù e su; [hasRelease] = arriverà anche il rilascio. La logica è OneSwitchKeys. */
    fun loopOnePress(nowMs: Long, hasRelease: Boolean) {}
    fun loopOneRelease(nowMs: Long) {}

    // split (7z31): le stesse azioni per il secondo esemplare (inst 1). Di serie vale solo il primo
    fun padPressAt(inst: Int, nowMs: Long, hasRelease: Boolean) { if (inst == 0) padPress(nowMs, hasRelease) }
    fun padReleaseAt(inst: Int, nowMs: Long) { if (inst == 0) padRelease(nowMs) }
    fun padClearAt(inst: Int) { if (inst == 0) padClear() }
    fun padUndoAt(inst: Int) { if (inst == 0) padUndo() }
    fun delayHoldOnAt(inst: Int): Boolean = if (inst == 0) delayHoldOn() else false
    fun setDelayHoldAt(inst: Int, on: Boolean) { if (inst == 0) setDelayHold(on) }
    fun tapTempoAt(inst: Int) { if (inst == 0) tapTempo() }
    fun toggleRotarySpeedAt(inst: Int) { if (inst == 0) toggleRotarySpeed() }
    fun setRotaryFastAt(inst: Int, fast: Boolean) { if (inst == 0) setRotaryFast(fast) }
    /** Hold del delay attivo (lo stato è uno solo per tutti i tasti e per il pulsante a schermo). */
    fun delayHoldOn(): Boolean = false
    /** Accende o spegne l'hold del delay. */
    fun setDelayHold(on: Boolean) {}
}

/**
 * Regole: assegnazioni (CC, nota o Program Change) → azioni, Program Change non assegnati → preset globale,
 * apprendimento ("MIDI learn"). Un tasto assegnato fa solo la sua azione: un Program Change assegnato non sceglie
 * anche il preset. Il tempo è passato dall'esterno ([nowMs]) per rendere tutto deterministico nei test.
 *
 * Pressione lunga ([MidiMapping.hold]): solo tasti momentanei che mandano CC o note (127 alla pressione, 0 al rilascio),
 * perché serve il rilascio per sapere quanto è stato tenuto. Un tasto ha al massimo un'azione breve e una lunga. Se ha la
 * lunga, la breve scatta al rilascio prima della soglia [holdMs] e la lunga alla soglia, senza aspettare il rilascio; se
 * ha solo la breve agisce alla pressione come prima, senza ritardo. Un altro tasto che arriva mentre se ne tiene uno
 * annulla quello tenuto (combinazioni come A+B, tasti premuti per sbaglio); il pedale d'espressione no.
 *
 * Pressione molto lunga ([MidiMapping.veryLong], vista Performance, 7z27): sullo stesso tasto breve, lunga e molto lunga. La
 * molto lunga scatta a [veryLongAt] senza aspettare il rilascio; la lunga allora aspetta il rilascio (fra [holdMs] e
 * [veryLongAt]), come sul tasto della modalità.
 */
class MidiMapper(private val target: MidiTarget) {
    val mappings = ArrayList<MidiMapping>()
    var programChangeEnabled = true
    /** -1 = tutti i canali. */
    var programChannel = -1
    /** Soglia della pressione lunga. */
    var holdMs = HOLD_DEFAULT_MS
        set(v) { field = v.coerceIn(HOLD_MIN_MS, HOLD_MAX_MS) }
    /** Vista Performance: quanto tenere il tasto della modalità ([MidiActionKind.MODE_NEXT]). */
    var modeHoldMs = MODE_HOLD_DEFAULT_MS
        set(v) { field = v.coerceIn(MODE_HOLD_CHOICES_MS.first(), MODE_HOLD_CHOICES_MS.last()) }
    /** Vista Performance: soglia scelta della pressione molto lunga; quella vera è [veryLongAt]. */
    var veryLongMs = VERY_LONG_DEFAULT_MS
        set(v) { field = v.coerceIn(VERY_LONG_CHOICES_MS.first(), VERY_LONG_CHOICES_MS.last()) }
    /** Quando scatta la molto lunga: almeno [VERY_LONG_GAP_MS] dopo la lunga, che se no non avrebbe spazio. */
    val veryLongAt: Long get() = veryLongAt(holdMs, veryLongMs)

    /**
     * Tasti della pedaliera (vista Performance) e se mandano il rilascio: dicono che cos'è una pressione e quali messaggi
     * chiudono il tap tempo a tasto (il pedale d'espressione no). Vuota, per le assegnazioni generali: lo dicono le assegnazioni.
     */
    val pedalKeys = HashMap<MidiTrigger, Boolean>()
    /** Tap tempo a tasto acceso ([MidiActionKind.TAP_MODE]): il tasto che batte il tempo; null = spento. */
    var tapKey: MidiTrigger? = null
        private set
    /** Tasti che hanno chiuso il tap tempo: il loro rilascio non fa niente (un «finché premuto» si spegnerebbe). */
    private val swallow = HashSet<MidiTrigger>()

    private val lastPress = HashMap<MidiTrigger, Long>()
    /** Tasti di «PAD freeze» premuti e non ancora rilasciati. */
    /** Tasti FREEZE premuti, con l'esemplare del Pad a cui vanno (split, 7z31). */
    private val padHeld = HashMap<MidiTrigger, Int>()
    /** Tasti LOOP della loop station giù (per il rilascio). */
    private val loopHeld = HashSet<MidiTrigger>()
    /** Tasti del looper a 1 switch giù (per il rilascio). */
    private val loopOneHeld = HashSet<MidiTrigger>()
    /** Esemplare del Delay a cui va il tap tempo a tasto ([MidiActionKind.TAP_MODE]). */
    private var tapInst = 0
    /** Tasti dell'hold del delay: la pressione in corso di ognuno (vedi [HoldKey]). */
    private val holdKeys = HashMap<MidiTrigger, HoldKey>()

    /** Tasto con la pressione lunga tenuto premuto: da quando, se la lunga è già scattata, se è stato annullato. */
    private class Press(val at: Long) {
        var longDone = false
        var cancelled = false
    }
    private val held = HashMap<MidiTrigger, Press>()
    /** Azioni «hold» con il tasto premuto adesso: se il controller sparisce vanno rilasciate, il rilascio non arriva. */
    private val momentaryDown = HashMap<MidiTrigger, MidiMapping>()

    // --- apprendimento ---
    /** [hold]: si impara la pressione lunga del tasto. [holdMode]: comportamento del tasto per l'hold del delay. */
    class Learn(val action: MidiActionKind, val target: Int, val hold: Boolean = false, val holdMode: HoldMode = HoldMode.AUTO) {
        /** Serve il rilascio: pressione lunga o azione «hold». */
        val needsRelease: Boolean get() = hold || action.momentary
    }
    var learning: Learn? = null
        private set
    private var learnTrigger: MidiTrigger? = null
    private var learnDeadline = 0L
    /** Il tasto in attesa ha mandato solo valori bassi (CC < 64, nota rilasciata): nessuna pressione vista. */
    private var learnLow = false
    /** Chiamata quando un'assegnazione è stata appresa (per aggiornare l'interfaccia e salvare). */
    var onLearned: ((MidiMapping) -> Unit)? = null
    /** Trigger ricevuto durante l'apprendimento, in attesa di capire se il tasto è momentaneo. */
    val pendingTrigger: MidiTrigger? get() = learnTrigger
    /**
     * Il tasto in attesa ha mandato solo un valore basso: tasto che manda sempre lo stesso valore basso (alcune pedaliere a
     * CC mandano «CC n = 0» a ogni pressione) o un rilascio. Non c'è niente da rilasciare: si aspetta e basta.
     */
    val pendingLow: Boolean get() = learnTrigger != null && learnLow
    /** Apprendimento della pressione lunga: tasto premuto che non ha mandato il rilascio (a levetta). L'ascolto continua. */
    var learnNoRelease: MidiTrigger? = null
        private set
    /** Tasto premuto durante l'apprendimento che non può avere questa azione: ha già l'altra fra «hold» e pressione lunga. */
    var learnConflict: MidiTrigger? = null
        private set
    /** Quanto si aspetta il rilascio durante l'apprendimento: chi impara la pressione lunga di solito tiene premuto. */
    val learnWaitMs: Long get() = if (learning?.needsRelease == true) LEARN_HOLD_RELEASE_MS else LEARN_RELEASE_MS

    fun startLearn(action: MidiActionKind, target: Int, hold: Boolean = false, holdMode: HoldMode = HoldMode.AUTO) {
        if (!action.ready) return
        learning = Learn(action, target, hold && !action.continuous && !action.ownsKey, holdMode)
        learnTrigger = null; learnLow = false; learnNoRelease = null; learnConflict = null
        held.clear() // un tasto tenuto adesso non deve scattare a metà apprendimento
    }

    fun cancelLearn() { learning = null; learnTrigger = null; learnLow = false; learnNoRelease = null; learnConflict = null }

    /**
     * Controller scollegato: i rilasci non arriveranno. I tasti tenuti non fanno niente (niente pressione lunga), le azioni
     * «hold» si spengono, i tasti di «PAD freeze» ancora giù valgono come rilasciati (il Moment non resta congelato).
     */
    fun releaseAll(nowMs: Long) {
        held.clear()
        tapKey = null
        swallow.clear()
        releaseMomentary(nowMs)
    }

    /**
     * Le azioni che seguono un tasto ancora premuto si rilasciano: le «hold» si spengono, «PAD freeze» vale come rilasciato.
     * Serve anche al cambio di modalità della Performance, dopo il quale il rilascio non troverebbe più l'assegnazione.
     */
    fun releaseMomentary(nowMs: Long) {
        val down = momentaryDown.values.toList()
        momentaryDown.clear()
        down.forEach { applyMomentary(it, false) }
        if (loopHeld.isNotEmpty()) {
            loopHeld.clear()
            target.loopKeyRelease(nowMs)
        }
        if (loopOneHeld.isNotEmpty()) {
            loopOneHeld.clear()
            target.loopOneRelease(nowMs)
        }
        if (padHeld.isEmpty()) return
        val insts = padHeld.values.toSet()
        padHeld.clear()
        insts.forEach { target.padReleaseAt(it, nowMs) }
    }

    /** Il tasto della modalità ([MidiActionKind.MODE_NEXT]) tenuto premuto: da quando (per la barra dei 3 s), null = no. */
    fun modeKeyHeldSince(): Long? {
        for ((t, p) in held) {
            if (p.cancelled || p.longDone) continue
            if (mappings.any { it.trigger == t && it.action == MidiActionKind.MODE_NEXT }) return p.at
        }
        return null
    }

    /** Tasto con la molto lunga tenuto premuto (non quello della modalità): quale e da quando, per la barra; null = no. */
    fun veryLongHeld(): Pair<MidiTrigger, Long>? {
        for ((t, p) in held) {
            if (p.cancelled || p.longDone) continue
            if (mappings.any { it.trigger == t && it.veryLong } && mappings.none { it.trigger == t && it.action == MidiActionKind.MODE_NEXT }) {
                return t to p.at
            }
        }
        return null
    }

    /** Chiude il tap tempo a tasto (pulsante sullo schermo, modifica della configurazione). */
    fun endTapMode() { tapKey = null }

    /** Tap tempo a tasto, riquadro toccato sullo schermo: quello del tasto batte il tempo, un altro lo chiude. */
    fun touchTap(t: MidiTrigger, nowMs: Long) {
        val tk = tapKey ?: return
        if (t != tk) { tapKey = null; return }
        if (!repeated(t, nowMs)) target.tapTempoAt(tapInst)
    }

    /** Un'azione toccata sullo schermo (riquadri della Performance): come il tasto, con l'anti-rimbalzo. */
    fun perform(m: MidiMapping, nowMs: Long) = act(m, nowMs)

    /** Riquadro tenuto sullo schermo per un'azione che segue il tasto (MIDI hold, DLY hold): pressione e rilascio. */
    fun touchOwn(m: MidiMapping, down: Boolean, nowMs: Long) {
        val ch = m.trigger.channel.coerceAtLeast(0)
        val e = when (m.trigger.kind) {
            TriggerKind.CC -> MidiEvent.Control(ch, m.trigger.number, if (down) 127 else 0)
            TriggerKind.NOTE -> MidiEvent.Note(ch, m.trigger.number, if (down) 100 else 0)
            TriggerKind.PROGRAM -> if (down) MidiEvent.Program(ch, m.trigger.number) else return
        }
        run(m, e, nowMs)
    }

    /** true se il tasto ha un'azione sulla pressione lunga. */
    fun hasHold(t: MidiTrigger): Boolean = mappings.any { it.hold && it.trigger == t }

    /**
     * Da chiamare con un timer: [learnWaitMs] dopo una pressione durante l'apprendimento, [holdMs] dopo la pressione di un
     * tasto con la pressione lunga ([MidiOutcome.Held]). Restituisce l'esito se è scattata una pressione lunga.
     */
    fun tick(nowMs: Long): MidiOutcome? {
        learnTick(nowMs)
        var out: MidiOutcome? = null
        for ((t, p) in held.entries.toList()) {
            if (p.cancelled || p.longDone) continue
            val modeMap = mappings.firstOrNull { it.trigger == t && it.action == MidiActionKind.MODE_NEXT }
            val veryLongs = mappings.filter { it.trigger == t && it.veryLong }
            // tasto della modalità: la lunga aspetta il rilascio, la modalità cambia ai 3 s senza aspettarlo. Tasto con la
            // molto lunga: la lunga aspetta il rilascio, la molto lunga scatta alla sua soglia. Gli altri: la lunga alla soglia.
            val (atMs, fire) = when {
                modeMap != null -> modeHoldMs to listOf(modeMap)
                veryLongs.isNotEmpty() -> veryLongAt to veryLongs
                else -> holdMs to mappings.filter { it.hold && it.trigger == t }
            }
            if (nowMs - p.at < atMs) continue
            p.longDone = true
            fire.forEach { act(it, nowMs) }
            if (out == null && fire.isNotEmpty()) out = MidiOutcome.Assigned(fire.first())
        }
        return out
    }

    private fun learnTick(nowMs: Long) {
        val t = learnTrigger ?: return
        val l = learning ?: return
        if (nowMs < learnDeadline) return
        // a levetta o «sempre 0»: la pressione lunga e il «finché premuto» non si riconoscono
        if (l.needsRelease) { learnTrigger = null; learnLow = false; learnNoRelease = t; return }
        if (learnLow && mappings.any { it.trigger == t && (it.hold || it.mode == SwitchMode.PRESS) }) {
            // tasto già noto come momentaneo (ha la lunga o una breve «a ogni pressione»): un rilascio da solo (era tenuto
            // quando è partito l'ascolto) non è una pressione. Si aspetta la pressione vera.
            learnTrigger = null; learnLow = false
            return
        }
        // nessun rilascio: levetta, «sempre 127» o «sempre 0» (a ogni messaggio); ma un tasto che ha già la pressione
        // lunga è momentaneo, tenuto a lungo
        finishLearn(t, if (!learnLow && hasHold(t)) SwitchMode.PRESS else SwitchMode.EVERY)
    }

    private fun finishLearn(t: MidiTrigger, mode: SwitchMode) {
        val l = learning ?: return
        val hold = l.hold && !t.isProgram
        // «hold» (acceso finché premuto) e pressione lunga sullo stesso tasto non si combinano: la lunga scatterebbe
        // mentre il hold è già in azione. L'ascolto continua, l'utente sceglie un altro tasto.
        if ((hold && mappings.any { it.trigger == t && it.action.ownsKey }) ||
            (l.action.ownsKey && mappings.any { it.trigger == t && it.hold })) {
            learnTrigger = null; learnLow = false; learnConflict = t
            return
        }
        val m = MidiMapping(t, l.action, l.target, if (hold || l.action.momentary) SwitchMode.PRESS else mode, holdMode = l.holdMode, hold = hold)
        // un tasto fa una cosa sola per pressione: al massimo una breve e una lunga (la molto lunga resta)
        mappings.removeAll { it.trigger == t && it.hold == hold && !it.veryLong }
        if (hold) {
            // il rilascio ha mostrato che il tasto è momentaneo: una breve presa per «a ogni messaggio» scatterebbe due volte
            for (i in mappings.indices) {
                val o = mappings[i]
                if (o.trigger == t && !o.hold && o.mode == SwitchMode.EVERY) mappings[i] = o.copy(mode = SwitchMode.PRESS)
            }
        }
        mappings.add(m)
        learning = null; learnTrigger = null; learnLow = false; learnNoRelease = null; learnConflict = null
        onLearned?.invoke(m)
    }

    fun handle(e: MidiEvent, nowMs: Long): MidiOutcome {
        val l = learning
        if (l != null) { learnStep(l, e, nowMs); return MidiOutcome.Learn }
        tapStep(e, nowMs)?.let { return it }

        cancelHeldBy(e)
        val hits = mappings.filter { it.trigger.matches(e) } // copia: un'azione non cambia l'elenco che si sta scorrendo
        if (hits.isNotEmpty()) {
            val outcomes = hits.map { it.trigger }.distinct().map { t ->
                val all = hits.filter { it.trigger == t }
                // «hold» (acceso finché premuto): segue il tasto, pressione e rilascio, senza passare dalla pressione lunga
                val momentary = all.filter { it.action.ownsKey }
                momentary.forEach { run(it, e, nowMs) }
                val forKey = all - momentary.toSet()
                when {
                    forKey.isEmpty() -> MidiOutcome.Assigned(momentary.first())
                    !t.isProgram && forKey.any { it.hold || it.action == MidiActionKind.MODE_NEXT } -> gesture(t, forKey, e, nowMs)
                    else -> { forKey.forEach { run(it, e, nowMs) }; MidiOutcome.Assigned(forKey.first()) }
                }
            }
            return outcomes.first()
        }
        if (e !is MidiEvent.Program) return MidiOutcome.Unassigned
        if (!programChangeEnabled || (programChannel >= 0 && e.channel != programChannel)) return MidiOutcome.ProgramOff
        val scene = target.slotIsScene()
        target.selectSlot(e.program)
        return MidiOutcome.Slot(e.program, scene)
    }

    /**
     * Tap tempo a tasto: il tasto del tap batte il tempo a ogni pressione (i suoi rilasci non fanno niente); la pressione di un
     * altro tasto lo chiude e basta, e il suo rilascio poi non fa niente. Il pedale d'espressione resta com'è. null = il
     * messaggio va avanti come sempre.
     */
    private fun tapStep(e: MidiEvent, nowMs: Long): MidiOutcome? {
        if (tapKey == null && swallow.isEmpty()) return null
        if (mappings.any { it.action.continuous && it.trigger.matches(e) }) return null
        val t = e.trigger()
        if (pedalKeys.isNotEmpty() && t !in pedalKeys) return null // non è un tasto della pedaliera
        val press = isPress(t, e)
        if (swallow.remove(t) && !press) return MidiOutcome.TapEnded(t)
        val tk = tapKey ?: return null
        if (t == tk) {
            if (press && !repeated(t, nowMs)) target.tapTempoAt(tapInst)
            return MidiOutcome.Assigned(MidiMapping(t, MidiActionKind.TAP_TEMPO, mode = if (hasRelease(t)) SwitchMode.PRESS else SwitchMode.EVERY))
        }
        if (!press) return null // rilascio di un tasto premuto prima: come sempre
        tapKey = null
        if (hasRelease(t)) swallow.add(t)
        return MidiOutcome.TapEnded(t)
    }

    /** Il tasto manda il rilascio: un valore basso è il rilascio e non una pressione. */
    private fun hasRelease(t: MidiTrigger): Boolean =
        !t.isProgram && (pedalKeys[t] ?: mappings.any { it.trigger == t && it.mode != SwitchMode.EVERY })

    /** Pressione: valore alto, nota suonata, Program Change; per i tasti senza rilascio ogni messaggio. */
    private fun isPress(t: MidiTrigger, e: MidiEvent): Boolean = when (e) {
        is MidiEvent.Program -> true
        is MidiEvent.Control -> e.value >= 64 || !hasRelease(t)
        is MidiEvent.Note -> e.velocity > 0 || !hasRelease(t)
    }

    /** Un messaggio di un altro tasto annulla i tasti tenuti con la pressione lunga; il pedale d'espressione no. */
    private fun cancelHeldBy(e: MidiEvent) {
        if (held.isEmpty()) return
        if (mappings.any { it.action.continuous && it.trigger.matches(e) }) return
        for ((t, p) in held) if (!t.matches(e) && !p.longDone) p.cancelled = true
    }

    /**
     * Tasto con la pressione lunga: breve al rilascio prima della soglia, lunga alla soglia ([tick]) o al rilascio dopo. Con
     * la molto lunga (o sul tasto della modalità) la lunga al rilascio, la molto lunga alla sua soglia o al rilascio dopo.
     */
    private fun gesture(t: MidiTrigger, maps: List<MidiMapping>, e: MidiEvent, nowMs: Long): MidiOutcome {
        // CC: ≥ 64 premuto, < 64 rilasciato; nota: qualunque velocity è una pressione, 0 (o note off) il rilascio
        val pressed = when (e) { is MidiEvent.Control -> e.value >= 64; is MidiEvent.Note -> e.velocity > 0; is MidiEvent.Program -> true }
        val modeMap = maps.firstOrNull { it.action == MidiActionKind.MODE_NEXT }
        val veryLongs = maps.filter { it.veryLong }
        val longs = maps.filter { it.hold && !it.veryLong && it.action != MidiActionKind.MODE_NEXT }
        val shorts = maps.filter { !it.hold && it.action != MidiActionKind.MODE_NEXT }
        if (pressed) {
            val p = held[t]
            // entro 60 ms è la stessa pressione ripetuta dal Bluetooth (se intanto è stata annullata, resta annullata);
            // dopo è una pressione nuova, anche se il rilascio di prima si è perso
            if (p == null || nowMs - p.at >= DEBOUNCE_MS) held[t] = Press(nowMs)
            return MidiOutcome.Held(t)
        }
        // rilascio senza pressione (tasto premuto prima di collegarsi, rilascio ripetuto): niente
        val p = held.remove(t)
            ?: return MidiOutcome.Assigned(shorts.firstOrNull() ?: longs.firstOrNull() ?: veryLongs.firstOrNull() ?: maps.first())
        val d = nowMs - p.at
        return when {
            p.cancelled -> MidiOutcome.Cancelled(t)
            p.longDone -> MidiOutcome.Assigned(modeMap ?: veryLongs.firstOrNull() ?: longs.firstOrNull() ?: maps.first())
            // il timer non è arrivato in tempo: conta quanto è stato tenuto davvero
            modeMap != null && d >= modeHoldMs -> { act(modeMap, nowMs); MidiOutcome.Assigned(modeMap) }
            veryLongs.isNotEmpty() && d >= veryLongAt -> { veryLongs.forEach { act(it, nowMs) }; MidiOutcome.Assigned(veryLongs.first()) }
            d >= holdMs && longs.isNotEmpty() -> { longs.forEach { act(it, nowMs) }; MidiOutcome.Assigned(longs.first()) }
            // tasto della modalità senza la lunga, tenuto un po' ma non 3 s: né breve né modalità
            d >= holdMs && modeMap != null -> MidiOutcome.ModeAborted(t)
            // tasto con la molto lunga e senza la lunga, tenuto un po' ma non abbastanza: né breve né molto lunga
            d >= holdMs && veryLongs.isNotEmpty() -> MidiOutcome.VeryLongAborted(t)
            shorts.isEmpty() -> MidiOutcome.NoShort(t)
            else -> { shorts.forEach { act(it, nowMs) }; MidiOutcome.Assigned(shorts.first()) }
        }
    }

    private fun learnStep(l: Learn, e: MidiEvent, nowMs: Long) {
        val (t, value) = when (e) {
            is MidiEvent.Control -> MidiTrigger(TriggerKind.CC, e.number, e.channel) to e.value
            is MidiEvent.Note -> MidiTrigger(TriggerKind.NOTE, e.note, e.channel) to e.velocity
            is MidiEvent.Program -> {
                // Un Program Change per pressione, senza rilascio: assegnato subito. Non se lo stesso tasto ha già mandato
                // un CC o una nota (vince il primo messaggio), non per il pedale d'espressione, che è un CC, e non per la
                // pressione lunga, che senza rilascio non si riconosce.
                if (learnTrigger == null && !l.action.continuous && !l.needsRelease) {
                    finishLearn(MidiTrigger(TriggerKind.PROGRAM, e.program, e.channel), SwitchMode.EVERY)
                }
                return
            }
        }
        if (l.action.continuous) {
            if (!t.isNote) finishLearn(t, SwitchMode.PRESS) // il pedale d'espressione è sempre un CC
            return
        }
        val pending = learnTrigger
        val high = value >= 64
        if (pending == null || (t != pending && (high || learnLow))) {
            // Primo messaggio di un tasto (o un altro tasto). Basso (CC < 64, nota rilasciata): il rilascio di un tasto già
            // premuto, oppure un tasto che manda sempre un valore basso (alcune pedaliere a CC mandano «CC n = 0» a ogni
            // pressione). Si aspetta: se arriva la pressione è un tasto come gli altri, se non arriva niente il tasto
            // scatta a ogni messaggio, come un Program Change.
            learnTrigger = t; learnDeadline = nowMs + learnWaitMs; learnLow = !high
            learnNoRelease = null; learnConflict = null
            return
        }
        if (t != pending) return // un rilascio di un altro tasto mentre si aspetta questo: niente
        if (learnLow) {
            // dopo il valore basso arriva quello alto: tasto a levetta o momentaneo, l'attesa riparte da questa pressione
            if (high) { learnLow = false; learnDeadline = nowMs + learnWaitMs }
            return
        }
        if (!high) finishLearn(t, SwitchMode.PRESS) // rilascio = tasto momentaneo
    }

    private fun run(m: MidiMapping, e: MidiEvent, nowMs: Long) {
        val value = when (e) { is MidiEvent.Control -> e.value; is MidiEvent.Note -> e.velocity; is MidiEvent.Program -> 127 }
        if (m.action == MidiActionKind.EXPRESSION) {
            if (m.target < 0 || e is MidiEvent.Program) return
            var f = value / 127f
            if (m.invert) f = 1f - f
            target.setParamFraction(m.target, (m.min + (m.max - m.min) * f).coerceIn(0f, 1f))
            return
        }
        if (m.action == MidiActionKind.PAD_FREEZE) { runPadFreeze(m, value >= 64, nowMs); return }
        if (m.action == MidiActionKind.LOOP_STATION) { runLoopKey(m, value >= 64, nowMs); return }
        if (m.action == MidiActionKind.LOOP_ONE) { runLoopOne(m, value >= 64, nowMs); return }
        if (m.action == MidiActionKind.DELAY_HOLD) { runHold(m, value, nowMs); return }
        val pressed = value >= 64
        if (m.action.momentary) {
            if (pressed) momentaryDown[m.trigger] = m else momentaryDown.remove(m.trigger)
            applyMomentary(m, pressed)
            return
        }
        // Program Change: ogni messaggio è una pressione, il modo del tasto non conta
        when (if (m.trigger.isProgram) SwitchMode.EVERY else m.mode) {
            SwitchMode.FOLLOW -> {
                if (m.action == MidiActionKind.TOGGLE_BLOCK) { target.setBlockOn(m.target, pressed); return }
                if (m.action == MidiActionKind.ROTARY_SPEED) { target.setRotaryFastAt(instOf(m), pressed); return }
                if (!pressed) return // le altre azioni non hanno uno stato: agiscono al valore alto
            }
            SwitchMode.PRESS -> if (!pressed) return
            SwitchMode.EVERY -> {}
        }
        act(m, nowMs)
    }

    /** Azioni «hold»: acceso (premuto) o spento (rilasciato). Quelle non ancora pronte non fanno niente. */
    private fun applyMomentary(m: MidiMapping, down: Boolean) {
        when (m.action) {
            MidiActionKind.BLOCK_HOLD -> if (m.target >= 0) target.setBlockOn(m.target, down)
            MidiActionKind.ROTARY_HOLD -> target.setRotaryFastAt(instOf(m), down)
            else -> {}
        }
    }

    /** L'azione di un tasto (non il pedale d'espressione), con l'anti-rimbalzo. */
    private fun act(m: MidiMapping, nowMs: Long) {
        // anti-rimbalzo: messaggi doppi ravvicinati (alcuni controller Bluetooth li ripetono)
        val last = lastPress[m.trigger]
        if (last != null && nowMs - last < DEBOUNCE_MS) return
        lastPress[m.trigger] = nowMs
        when (m.action) {
            MidiActionKind.TOGGLE_BLOCK -> target.toggleBlock(m.target)
            MidiActionKind.TAP_TEMPO -> target.tapTempoAt(instOf(m))
            MidiActionKind.PRESET_NEXT -> target.stepPreset(1)
            MidiActionKind.PRESET_PREV -> target.stepPreset(-1)
            MidiActionKind.SCENE_NEXT -> target.stepScene(1)
            MidiActionKind.SCENE_PREV -> target.stepScene(-1)
            MidiActionKind.MODE_NEXT -> target.nextPerformanceMode()
            MidiActionKind.TUNER -> target.toggleTuner()
            MidiActionKind.SELECT_SLOT -> if (m.target >= 0) target.selectMappedSlot(m.target)
            MidiActionKind.ROTARY_SPEED -> target.toggleRotarySpeedAt(instOf(m))
            MidiActionKind.PAD_CLEAR -> target.padClearAt(instOf(m))
            MidiActionKind.PAD_UNDO -> target.padUndoAt(instOf(m))
            MidiActionKind.TAP_MODE -> {
                // da qui il tasto batte il tempo; la sua pressione in corso (lunga o molto lunga) è finita
                tapKey = m.trigger
                tapInst = instOf(m)
                held.remove(m.trigger)
                swallow.remove(m.trigger)
            }
            MidiActionKind.EXPRESSION, MidiActionKind.PAD_FREEZE, MidiActionKind.BLOCK_HOLD, MidiActionKind.ROTARY_HOLD,
            MidiActionKind.DELAY_HOLD, MidiActionKind.SHIMMER_HOLD, MidiActionKind.LOOP_STATION, MidiActionKind.LOOP_ONE -> {}
        }
    }

    /**
     * «PAD freeze»: il tasto fa da footswitch. Con il rilascio (tasto momentaneo, o «segue il valore» a levetta: ≥ 64 giù,
     * < 64 su) pressione e rilascio vanno alla logica dei tocchi; un doppione della pressione (Bluetooth) e un rilascio senza
     * pressione si ignorano. Program Change e tasti «a ogni messaggio»: ogni messaggio è una pressione senza rilascio.
     */
    private fun runPadFreeze(m: MidiMapping, high: Boolean, nowMs: Long) {
        val noRelease = m.trigger.isProgram || m.mode == SwitchMode.EVERY
        if (noRelease || high) {
            if (!noRelease && m.trigger in padHeld) return // la stessa pressione ripetuta
            val last = lastPress[m.trigger]
            if (last != null && nowMs - last < DEBOUNCE_MS) return
            lastPress[m.trigger] = nowMs
            if (!noRelease) padHeld[m.trigger] = instOf(m)
            target.padPressAt(instOf(m), nowMs, hasRelease = !noRelease)
            return
        }
        padHeld.remove(m.trigger)?.let { target.padReleaseAt(it, nowMs) }
    }

    /**
     * Tasto LOOP della loop station: come «PAD freeze», pressione e rilascio vanno alla logica dei tocchi (LoopKeys, nell'app);
     * un doppione della pressione (Bluetooth) e un rilascio senza pressione si ignorano. Program Change e tasti «a ogni
     * messaggio»: ogni messaggio è una pressione senza rilascio.
     */
    private fun runLoopKey(m: MidiMapping, high: Boolean, nowMs: Long) {
        val noRelease = m.trigger.isProgram || m.mode == SwitchMode.EVERY
        if (noRelease || high) {
            if (!noRelease && m.trigger in loopHeld) return // la stessa pressione ripetuta
            val last = lastPress[m.trigger]
            if (last != null && nowMs - last < DEBOUNCE_MS) return
            lastPress[m.trigger] = nowMs
            if (!noRelease) loopHeld += m.trigger
            target.loopKeyPress(nowMs, hasRelease = !noRelease)
            return
        }
        if (loopHeld.remove(m.trigger)) target.loopKeyRelease(nowMs)
    }

    /** Tasto del looper a 1 switch (§7z47): come il tasto LOOP, pressione e rilascio vanno alla logica dei tocchi. */
    private fun runLoopOne(m: MidiMapping, high: Boolean, nowMs: Long) {
        val noRelease = m.trigger.isProgram || m.mode == SwitchMode.EVERY
        if (noRelease || high) {
            if (!noRelease && m.trigger in loopOneHeld) return // la stessa pressione ripetuta
            val last = lastPress[m.trigger]
            if (last != null && nowMs - last < DEBOUNCE_MS) return
            lastPress[m.trigger] = nowMs
            if (!noRelease) loopOneHeld += m.trigger
            target.loopOnePress(nowMs, hasRelease = !noRelease)
            return
        }
        if (loopOneHeld.remove(m.trigger)) target.loopOneRelease(nowMs)
    }

    /**
     * Hold del delay. Tasto momentaneo: pressione e rilascio secondo [MidiMapping.holdMode], sempre alla pressione (niente
     * attesa). Program Change, tasti a levetta e «sempre 127» non hanno un rilascio: ogni messaggio accende o spegne.
     * «Segue il valore»: ≥ 64 acceso, < 64 spento. Le pressioni ripetute entro [DEBOUNCE_MS] (Bluetooth) contano una volta.
     */
    private fun runHold(m: MidiMapping, value: Int, nowMs: Long) {
        val pressed = value >= 64
        val inst = instOf(m)
        val on = target.delayHoldOnAt(inst)
        if (m.trigger.isProgram || m.mode == SwitchMode.EVERY) {
            if (!repeated(m.trigger, nowMs)) target.setDelayHoldAt(inst, !on)
            return
        }
        if (m.mode == SwitchMode.FOLLOW) {
            if (pressed != on) target.setDelayHoldAt(inst, pressed)
            return
        }
        val key = holdKeys.getOrPut(m.trigger) { HoldKey() }
        val next = if (pressed) {
            if (repeated(m.trigger, nowMs)) return
            key.press(m.holdMode, on, nowMs)
        } else key.release(m.holdMode, on, nowMs)
        if (next != on) target.setDelayHoldAt(inst, next)
    }

    /**
     * Esemplare a cui va un'azione con stato (FREEZE, svuota e togli strato del Pad, hold e tap del Delay, Leslie): il bersaglio
     * è il blocco del secondo esemplare (split, 7z31) oppure no (-1 o il primo: le assegnazioni di prima).
     */
    private fun instOf(m: MidiMapping): Int = if (m.target in org.nama2.android.Block.B2_BASE until org.nama2.android.Block.ALL) 1 else 0

    /** Pressione ripetuta subito (alcuni controller Bluetooth mandano due volte lo stesso messaggio). */
    private fun repeated(t: MidiTrigger, nowMs: Long): Boolean {
        val last = lastPress[t]
        if (last != null && nowMs - last < DEBOUNCE_MS) return true
        lastPress[t] = nowMs
        return false
    }

    /**
     * Controller scollegato: i tasti dell'hold ancora premuti valgono come rilasciati (in Momentaneo l'hold si spegne, in Auto
     * conta la durata), così non resta acceso un hold che nessuno tiene.
     */
    fun releaseHeld(nowMs: Long) {
        for (m in mappings) {
            if (m.action != MidiActionKind.DELAY_HOLD) continue
            val key = holdKeys[m.trigger]?.takeIf { it.held } ?: continue
            val on = target.delayHoldOnAt(instOf(m))
            val next = key.release(m.holdMode, on, nowMs)
            if (next != on) target.setDelayHoldAt(instOf(m), next)
        }
    }

    /** L'hold è finito da fuori (delay spento a mano, motore fermo): le pressioni in corso non contano più. */
    fun resetHoldKeys() = holdKeys.values.forEach { it.reset() }

    // --- persistenza ---
    fun toJson(): String = MiniJson.write(
        mapOf(
            "pc" to programChangeEnabled, "pcCh" to programChannel, "holdMs" to holdMs,
            "maps" to mappings.map { it.toJson() },
        ),
    )

    fun loadJson(text: String?) {
        mappings.clear()
        held.clear()
        momentaryDown.clear()
        @Suppress("UNCHECKED_CAST")
        val m = MiniJson.parse(text ?: return) as? Map<String, Any?> ?: return
        programChangeEnabled = m.bool("pc", true)
        programChannel = m.int("pcCh", -1).coerceIn(-1, 15)
        holdMs = m.int("holdMs", HOLD_DEFAULT_MS.toInt()).toLong()
        @Suppress("UNCHECKED_CAST")
        m.list("maps")?.forEach { e -> (e as? Map<String, Any?>)?.let(MidiMapping::fromJson)?.let { mappings.add(it) } }
        // un tasto con un «hold» non ha la pressione lunga (file modificato a mano o di una versione diversa)
        mappings.removeAll { x -> x.hold && mappings.any { it.trigger == x.trigger && it.action.ownsKey } }
    }

    companion object {
        /** Entro questo tempo un rilascio durante l'apprendimento indica un tasto momentaneo. */
        const val LEARN_RELEASE_MS = 1500L
        /** Apprendimento della pressione lunga: attesa del rilascio (il tasto si tiene premuto quanto si vuole). */
        const val LEARN_HOLD_RELEASE_MS = 5000L
        const val DEBOUNCE_MS = 60L
        /** Soglia della pressione lunga: predefinita e limiti. */
        const val HOLD_DEFAULT_MS = 500L
        const val HOLD_MIN_MS = 250L
        const val HOLD_MAX_MS = 2000L
        /** Soglie proposte nella pagina MIDI. */
        val HOLD_CHOICES_MS = longArrayOf(300L, 400L, 500L, 700L, 1000L)
        /** Tasto della modalità (vista Performance): tenuto tanto passa alla modalità successiva. */
        const val MODE_HOLD_DEFAULT_MS = 3000L
        val MODE_HOLD_CHOICES_MS = longArrayOf(2000L, 3000L, 4000L)
        /** Pressione molto lunga (vista Performance): soglia predefinita e scelte. */
        const val VERY_LONG_DEFAULT_MS = 1000L
        val VERY_LONG_CHOICES_MS = longArrayOf(1000L, 1500L, 2000L)
        /** Spazio minimo per la lunga, fra la sua soglia e quella della molto lunga. */
        const val VERY_LONG_GAP_MS = 500L

        /** Quando scatta la molto lunga con la lunga a [holdMs]: la soglia scelta, ma almeno [VERY_LONG_GAP_MS] dopo la lunga. */
        fun veryLongAt(holdMs: Long, veryLongMs: Long): Long = maxOf(veryLongMs, holdMs + VERY_LONG_GAP_MS)
    }
}

package org.nama2.android.midi

import org.nama2.android.Param
import org.nama2.android.R
import org.nama2.android.T
import org.nama2.android.rig.HoldMode
import org.nama2.android.rig.MiniJson
import org.nama2.android.rig.bool
import org.nama2.android.rig.int
import org.nama2.android.rig.list
import org.nama2.android.rig.obj
import org.nama2.android.rig.str

// Vista Performance (2/12): configurazione della pedaliera, modalità e assegnazioni dei tasti. Kotlin puro, testato con JUnit.

/**
 * Un tasto della pedaliera, riconosciuto dalla configurazione ([PedalScan]). [release]: manda il rilascio (tasto momentaneo a
 * CC o nota), quindi può avere breve, lunga, momentaneo e il cambio di modalità; senza rilascio (Program Change, tasto a
 * levetta) solo la breve (e l'hold del delay, che lì accende e spegne a ogni pressione).
 */
data class PedalKey(val trigger: MidiTrigger, val release: Boolean) {
    /** Come il tasto comanda un'azione on/off: momentaneo alla pressione, senza rilascio a ogni messaggio. */
    val switchMode: SwitchMode get() = if (release) SwitchMode.PRESS else SwitchMode.EVERY

    companion object {
        /** A, B, C… come sulle pedaliere. */
        fun letter(index: Int): String = if (index in 0..25) ('A' + index).toString() else "${index + 1}"
    }
}

internal fun triggerJson(t: MidiTrigger): Map<String, Any?> =
    linkedMapOf("note" to t.isNote, "pc" to t.isProgram, "num" to t.number, "ch" to t.channel)

internal fun triggerOf(m: Map<String, Any?>?): MidiTrigger? {
    if (m == null) return null
    val num = m.int("num", -1)
    if (num !in 0..127) return null
    val kind = when {
        m.bool("pc", false) -> TriggerKind.PROGRAM
        m.bool("note", false) -> TriggerKind.NOTE
        else -> TriggerKind.CC
    }
    return MidiTrigger(kind, num, m.int("ch", -1).coerceIn(-1, 15))
}

/**
 * Configurazione della pedaliera: si premono e si rilasciano i tasti uno alla volta, da sinistra a destra. Il MIDI non dice
 * quanti tasti ha una pedaliera: ogni tasto nuovo entra nell'elenco nell'ordine in cui arriva (A, B, C…). Il primo messaggio
 * dice che cosa manda (CC, nota, Program Change); il messaggio opposto entro [RELEASE_MS] dalla pressione che è momentaneo
 * (CC 127 e poi 0, nota premuta e rilasciata). Un CC con almeno [EXPRESSION_VALUES] valori diversi è il pedale d'espressione.
 */
class PedalScan {
    class Found internal constructor(val trigger: MidiTrigger) {
        /** Ha mandato il rilascio subito dopo la pressione: tasto momentaneo. */
        var release = false
            internal set
        internal var downAt = -1L
    }

    private val found = ArrayList<Found>()
    val keys: List<Found> get() = found

    /** Pedale d'espressione (un CC che manda tanti valori), se è stato mosso. */
    var expression: MidiTrigger? = null
        private set

    /** Ultimo tasto toccato (indice in [keys]) per illuminarlo; -1 = nessuno (o il pedale). */
    var last = -1
        private set

    private val ccValues = HashMap<MidiTrigger, MutableSet<Int>>()

    /** Un messaggio della pedaliera; true se qualcosa è cambiato (elenco, tasto illuminato). */
    fun feed(e: MidiEvent, nowMs: Long): Boolean {
        val (t, down) = when (e) {
            is MidiEvent.Control -> MidiTrigger(TriggerKind.CC, e.number, e.channel) to (e.value >= 64)
            is MidiEvent.Note -> MidiTrigger(TriggerKind.NOTE, e.note, e.channel) to (e.velocity > 0)
            is MidiEvent.Program -> MidiTrigger(TriggerKind.PROGRAM, e.program, e.channel) to true
        }
        if (e is MidiEvent.Control) {
            if (t == expression) return false
            val vals = ccValues.getOrPut(t) { HashSet() }
            vals.add(e.value)
            if (vals.size >= EXPRESSION_VALUES) {
                // tanti valori diversi: è il pedale d'espressione, anche se il primo messaggio l'aveva fatto sembrare un tasto
                found.removeAll { it.trigger == t }
                expression = t
                last = -1
                return true
            }
        }
        val i = found.indexOfFirst { it.trigger == t }
        if (i < 0) {
            if (found.size >= MAX_KEYS) return false
            val f = Found(t)
            if (down) f.downAt = nowMs
            found.add(f)
            last = found.lastIndex
            return true
        }
        val f = found[i]
        last = i
        if (down) {
            f.downAt = nowMs
            return true
        }
        // il messaggio opposto poco dopo la pressione è il rilascio: tasto momentaneo. Più tardi è la seconda pressione di un
        // tasto a levetta (127 e 0 alternati), che il rilascio non lo manda.
        if (f.downAt >= 0 && nowMs - f.downAt <= RELEASE_MS && !t.isProgram) f.release = true
        f.downAt = -1
        return true
    }

    /** I tasti trovati, nell'ordine. */
    fun result(): List<PedalKey> = found.map { PedalKey(it.trigger, it.release) }

    companion object {
        const val MAX_KEYS = 12
        /** Come il MIDI learn: entro 1,5 s il rilascio, oltre è un tasto a levetta. */
        const val RELEASE_MS = 1500L
        const val EXPRESSION_VALUES = 4
    }
}

/**
 * Gesto di un tasto. [VERY_LONG]: pressione molto lunga (7z27), non sul tasto della modalità (la sua è il cambio di modalità).
 * [OWN]: azione che segue il tasto a modo suo (MIDI hold, DLY hold): esclude breve, lunga e molto lunga.
 */
enum class PerfGesture { SHORT, LONG, VERY_LONG, OWN }

/** Che cosa fa un tasto in una modalità. */
class KeyFunctions(val short: MidiMapping?, val long: MidiMapping?, val veryLong: MidiMapping?, val own: MidiMapping?) {
    val isEmpty: Boolean get() = short == null && long == null && veryLong == null && own == null
}

/** Esito di una modifica della configurazione. */
enum class PerfResult {
    OK,
    /** Lunga, molto lunga e momentaneo vogliono un tasto che mandi il rilascio. */
    NEEDS_RELEASE,
    /** Il tasto della modalità non può avere un momentaneo (o un DLY hold): la pressione di 3 s lo terrebbe acceso. */
    MODE_KEY,
    /** Il tasto della modalità non ha la molto lunga: tenuto a lungo cambia modalità. */
    MODE_KEY_VERY_LONG,
    INVALID,
}

/**
 * La pedaliera della vista Performance: i tasti nell'ordine (A, B, C…), il pedale d'espressione, le modalità e, per ogni
 * modalità e ogni tasto, breve, lunga o un'azione che segue il tasto ([PerfGesture]). Separata dalle assegnazioni generali:
 * nella Performance valgono solo queste (un tasto non configurato non fa niente), fuori solo quelle generali.
 *
 * Il tasto della modalità ([modeKey], uguale in tutte le modalità) tenuto [modeHoldMs] passa alla modalità successiva; sullo
 * stesso tasto breve e lunga restano (la lunga al rilascio prima dei 3 s). Gli altri tasti con il rilascio possono avere anche
 * la molto lunga, tenuti [veryLongMs] (7z27): breve, lunga e molto lunga, tre azioni per tasto. Il pedale d'espressione ha lo
 * stesso parametro in tutte le modalità.
 */
class PerformanceSetup {
    class Mode internal constructor(name: String?) {
        var name: String? = name
            internal set
        internal val maps = ArrayList<MidiMapping>()
        val mappings: List<MidiMapping> get() = maps
    }

    private val keyList = ArrayList<PedalKey>()
    val keys: List<PedalKey> get() = keyList

    var expression: MidiTrigger? = null
        private set

    /** Parametro mosso dal pedale d'espressione, -1 = nessuno. */
    var expressionTarget = -1
        private set

    /** Indice in [keys] del tasto che cambia modalità, -1 = nessuno. */
    var modeKey = -1
        private set

    var modeHoldMs = MidiMapper.MODE_HOLD_DEFAULT_MS
        set(v) { field = v.coerceIn(MidiMapper.MODE_HOLD_CHOICES_MS.first(), MidiMapper.MODE_HOLD_CHOICES_MS.last()) }

    /** Pressione molto lunga: dopo quanto, uguale per tutti i tasti. Scatta davvero a [MidiMapper.veryLongAt]. */
    var veryLongMs = MidiMapper.VERY_LONG_DEFAULT_MS
        set(v) { field = v.coerceIn(MidiMapper.VERY_LONG_CHOICES_MS.first(), MidiMapper.VERY_LONG_CHOICES_MS.last()) }

    private val modeList = ArrayList<Mode>()
    val modes: List<Mode> get() = modeList

    /** Modalità in uso (indice in [modes]). */
    var current = 0
        private set

    /** La pedaliera è stata configurata. */
    val configured: Boolean get() = keyList.isNotEmpty()

    fun modeName(index: Int): String = modeList.getOrNull(index)?.name ?: T.s(R.string.mode_0, index + 1)

    /**
     * Profilo della pedaliera dalla configurazione. Rifatta con la stessa pedaliera, le assegnazioni restano (si ritrovano dal
     * messaggio del tasto); quelle dei tasti spariti si tolgono. La prima volta: una modalità con le scene 1, 2, 3… sui tasti.
     */
    fun setProfile(newKeys: List<PedalKey>, expr: MidiTrigger?) {
        val oldModeTrigger = keyList.getOrNull(modeKey)?.trigger
        keyList.clear()
        for (k in newKeys) if (keyList.size < PedalScan.MAX_KEYS && keyList.none { it.trigger == k.trigger }) keyList.add(k)
        if (expr != expression) expressionTarget = -1
        expression = expr
        if (modeList.isEmpty()) {
            val m = Mode(null)
            keyList.forEachIndexed { i, k ->
                if (i < org.nama2.android.rig.SceneSet.MAX) m.maps.add(MidiMapping(k.trigger, MidiActionKind.SELECT_SLOT, i, k.switchMode))
            }
            modeList.add(m)
            current = 0
        } else for (m in modeList) clean(m)
        modeKey = oldModeTrigger?.let { t -> keyList.indexOfFirst { it.trigger == t && it.release } } ?: -1
        dropModeKeyConflicts()
    }

    /** Il tasto della modalità non ha momentanei né la molto lunga (tenuto a lungo cambia modalità). */
    private fun dropModeKeyConflicts() {
        val k = keyList.getOrNull(modeKey) ?: return
        modeList.forEach { m -> m.maps.removeAll { it.trigger == k.trigger && (it.action.ownsKey || it.veryLong) } }
    }

    /** Toglie le assegnazioni che i tasti di adesso non possono avere. */
    private fun clean(m: Mode) {
        val byTrigger = keyList.associateBy { it.trigger }
        val keep = ArrayList<MidiMapping>()
        for (x in m.maps) {
            val k = byTrigger[x.trigger] ?: continue
            if (!k.release && (x.hold || x.action.momentary)) continue // senza rilascio: niente lunga, molto lunga, momentaneo
            // il cambio di modalità lo mette [mappings]; il tap tempo a tasto, solo della Performance, sì
            if (!x.action.ready || x.action == MidiActionKind.MODE_NEXT || x.action.continuous) continue
            keep.add(if (x.action.ownsKey || !x.hold) x.copy(mode = k.switchMode) else x.copy(mode = SwitchMode.PRESS))
        }
        m.maps.clear()
        m.maps.addAll(keep)
    }

    /** Che cosa fa il tasto [key] nella modalità [mode]. */
    fun functions(key: Int, mode: Int = current): KeyFunctions {
        val t = keyList.getOrNull(key)?.trigger
        val maps = modeList.getOrNull(mode)?.maps
        if (t == null || maps == null) return KeyFunctions(null, null, null, null)
        return KeyFunctions(
            maps.firstOrNull { it.trigger == t && !it.hold && !it.action.ownsKey },
            maps.firstOrNull { it.trigger == t && it.hold && !it.veryLong },
            maps.firstOrNull { it.trigger == t && it.veryLong },
            maps.firstOrNull { it.trigger == t && it.action.ownsKey },
        )
    }

    /**
     * Assegna al tasto [key] della modalità [mode] l'azione per il gesto [gesture]. Un'azione che segue il tasto (MIDI hold,
     * DLY hold) toglie breve, lunga e molto lunga, e viceversa.
     */
    fun assign(
        mode: Int, key: Int, gesture: PerfGesture, action: MidiActionKind, target: Int = -1, holdMode: HoldMode = HoldMode.AUTO,
    ): PerfResult {
        val k = keyList.getOrNull(key) ?: return PerfResult.INVALID
        val m = modeList.getOrNull(mode) ?: return PerfResult.INVALID
        // il cambio di modalità si sceglie come tasto della modalità; il tap tempo a tasto, solo della Performance, sì
        if (!action.ready || action == MidiActionKind.MODE_NEXT || action.continuous) return PerfResult.INVALID
        val g = when {
            action.ownsKey -> PerfGesture.OWN
            gesture == PerfGesture.OWN -> return PerfResult.INVALID
            else -> gesture
        }
        val long = g == PerfGesture.LONG || g == PerfGesture.VERY_LONG
        if (long && !k.release) return PerfResult.NEEDS_RELEASE
        if (g == PerfGesture.OWN && action.momentary && !k.release) return PerfResult.NEEDS_RELEASE
        if (g == PerfGesture.OWN && key == modeKey) return PerfResult.MODE_KEY
        if (g == PerfGesture.VERY_LONG && key == modeKey) return PerfResult.MODE_KEY_VERY_LONG
        val t = k.trigger
        when (g) {
            PerfGesture.SHORT -> m.maps.removeAll { it.trigger == t && !it.hold }
            PerfGesture.LONG -> m.maps.removeAll { it.trigger == t && ((it.hold && !it.veryLong) || it.action.ownsKey) }
            PerfGesture.VERY_LONG -> m.maps.removeAll { it.trigger == t && (it.veryLong || it.action.ownsKey) }
            PerfGesture.OWN -> m.maps.removeAll { it.trigger == t }
        }
        val sm = if (long) SwitchMode.PRESS else k.switchMode
        m.maps.add(MidiMapping(t, action, target, sm, holdMode = holdMode, hold = long, veryLong = g == PerfGesture.VERY_LONG))
        return PerfResult.OK
    }

    fun clear(mode: Int, key: Int, gesture: PerfGesture) {
        val t = keyList.getOrNull(key)?.trigger ?: return
        val m = modeList.getOrNull(mode) ?: return
        m.maps.removeAll {
            it.trigger == t && when (gesture) {
                PerfGesture.SHORT -> !it.hold && !it.action.ownsKey
                PerfGesture.LONG -> it.hold && !it.veryLong
                PerfGesture.VERY_LONG -> it.veryLong
                PerfGesture.OWN -> it.action.ownsKey
            }
        }
    }

    /**
     * Tasto della modalità ([key] = -1: nessuno). Serve il rilascio, e su quel tasto, in nessuna modalità, né un momentaneo né
     * la molto lunga.
     */
    fun setModeKey(key: Int): PerfResult {
        if (key < 0) { modeKey = -1; return PerfResult.OK }
        val k = keyList.getOrNull(key) ?: return PerfResult.INVALID
        if (!k.release) return PerfResult.NEEDS_RELEASE
        if (modeList.any { m -> m.maps.any { it.trigger == k.trigger && it.action.ownsKey } }) return PerfResult.MODE_KEY
        if (modeList.any { m -> m.maps.any { it.trigger == k.trigger && it.veryLong } }) return PerfResult.MODE_KEY_VERY_LONG
        modeKey = key
        return PerfResult.OK
    }

    fun setExpressionTarget(param: Int) {
        expressionTarget = if (expression != null && param in 0 until Param.COUNT) param else -1
    }

    // ---- modalità ----
    fun selectMode(index: Int) { if (index in modeList.indices) current = index }

    /** Modalità successiva (dopo l'ultima la prima); restituisce quella nuova. */
    fun nextMode(): Int {
        if (modeList.isNotEmpty()) current = (current + 1) % modeList.size
        return current
    }

    /** Aggiunge una modalità vuota e la sceglie; -1 se sono già [MAX_MODES]. */
    fun addMode(): Int {
        if (modeList.size >= MAX_MODES || keyList.isEmpty()) return -1
        modeList.add(Mode(null))
        current = modeList.lastIndex
        return current
    }

    /** Toglie una modalità (non l'ultima rimasta). */
    fun removeMode(index: Int): Boolean {
        if (index !in modeList.indices || modeList.size <= 1) return false
        modeList.removeAt(index)
        if (index < current || current > modeList.lastIndex) current--
        current = current.coerceIn(0, modeList.lastIndex)
        return true
    }

    fun renameMode(index: Int, name: String?) {
        modeList.getOrNull(index)?.name = name?.trim()?.take(NAME_MAX)?.ifEmpty { null }
    }

    /**
     * Le assegnazioni per i tasti, adesso: quelle della modalità in uso, il cambio di modalità sul tasto scelto (se le modalità
     * sono più di una) e il pedale d'espressione.
     */
    fun mappings(): List<MidiMapping> {
        val out = ArrayList<MidiMapping>(modeList.getOrNull(current)?.maps ?: emptyList())
        val mk = keyList.getOrNull(modeKey)
        if (mk != null && mk.release && modeList.size > 1) out.add(MidiMapping(mk.trigger, MidiActionKind.MODE_NEXT, -1, SwitchMode.PRESS))
        val ex = expression
        if (ex != null && expressionTarget >= 0) out.add(MidiMapping(ex, MidiActionKind.EXPRESSION, expressionTarget, SwitchMode.PRESS))
        return out
    }

    /** Dimentica la pedaliera (la configurazione si rifà da capo). */
    fun reset() {
        keyList.clear(); modeList.clear()
        expression = null; expressionTarget = -1; modeKey = -1; current = 0
        modeHoldMs = MidiMapper.MODE_HOLD_DEFAULT_MS
        veryLongMs = MidiMapper.VERY_LONG_DEFAULT_MS
    }

    // ---- salvataggio ----
    fun toJson(): String = MiniJson.write(
        linkedMapOf(
            "keys" to keyList.map { linkedMapOf("t" to triggerJson(it.trigger), "r" to it.release) },
            "expr" to expression?.let { triggerJson(it) },
            "exprTarget" to expressionTarget,
            "modeKey" to modeKey,
            "modeHoldMs" to modeHoldMs,
            "veryLongMs" to veryLongMs,
            "current" to current,
            "modes" to modeList.map { m -> linkedMapOf("n" to m.name, "maps" to m.maps.map { it.toJson() }) },
        ),
    )

    fun load(text: String?) {
        reset()
        @Suppress("UNCHECKED_CAST")
        val m = text?.let { runCatching { MiniJson.parse(it) }.getOrNull() } as? Map<String, Any?> ?: return
        m.list("keys")?.forEach { e ->
            @Suppress("UNCHECKED_CAST")
            val km = e as? Map<String, Any?> ?: return@forEach
            val t = triggerOf(km.obj("t")) ?: return@forEach
            if (keyList.size < PedalScan.MAX_KEYS && keyList.none { it.trigger == t }) keyList.add(PedalKey(t, km.bool("r", false) && !t.isProgram))
        }
        if (keyList.isEmpty()) return
        expression = triggerOf(m.obj("expr"))?.takeIf { it.kind == TriggerKind.CC && keyList.none { k -> k.trigger == it } }
        setExpressionTarget(m.int("exprTarget", -1))
        modeHoldMs = m.int("modeHoldMs", MidiMapper.MODE_HOLD_DEFAULT_MS.toInt()).toLong()
        veryLongMs = m.int("veryLongMs", MidiMapper.VERY_LONG_DEFAULT_MS.toInt()).toLong() // dal 5/12
        m.list("modes")?.take(MAX_MODES)?.forEach { e ->
            @Suppress("UNCHECKED_CAST")
            val mm = e as? Map<String, Any?> ?: return@forEach
            val mode = Mode(mm.str("n")?.trim()?.take(NAME_MAX)?.ifEmpty { null })
            mm.list("maps")?.forEach { x ->
                @Suppress("UNCHECKED_CAST")
                (x as? Map<String, Any?>)?.let(MidiMapping::fromJson)?.let { mode.maps.add(it) }
            }
            clean(mode)
            modeList.add(mode)
        }
        if (modeList.isEmpty()) modeList.add(Mode(null))
        current = m.int("current", 0).coerceIn(0, modeList.lastIndex)
        val mk = m.int("modeKey", -1)
        modeKey = if (mk in keyList.indices && keyList[mk].release) mk else -1
        dropModeKeyConflicts()
    }

    companion object {
        const val MAX_MODES = 8
        const val NAME_MAX = 20
    }
}

package org.nama2.android.loop

import org.nama2.android.midi.MidiEvent
import org.nama2.android.midi.MidiTrigger
import org.nama2.android.midi.PedalKey

/** Cosa fa la loop station dopo un evento di uno dei suoi tasti. */
enum class LoopAct {
    OPEN, STOP, CLEAR, EXIT, REC_PLAY, UNDO_HOLD,
    /** Looper a 1 switch, doppio tocco (§7z47): l'overdub aperto dal primo tocco si scarta, poi stop. */
    STOP_DISCARD,
}

/**
 * I due tasti della loop station (DECISIONI §7z43), uguali per tutti i controller; il tempo arriva da fuori (millisecondi
 * monotoni): la logica è pura e si prova con JUnit.
 *
 *  * LOOP, a pagina chiusa: la apre (la stessa pressione non fa altro). A pagina aperta: tocco = stop, doppio tocco (entro
 *    [doubleTapMs] fra le due pressioni) = cancella, tenuto [holdMs] = esci. Con l'uscita che ferma il loop lo stop è alla
 *    pressione (e la tenuta esce anche); con l'uscita che lascia suonare lo stop aspetta il rilascio, perché la tenuta non
 *    deve fermare niente. Un tasto senza rilascio (Program Change, «a ogni messaggio»): tocco = stop; a loop fermo o vuoto,
 *    se non arriva un secondo tocco, esci.
 *  * REC/PLAY: agisce subito alla pressione; tenuto [undoHoldMs] (se richiesto) = cancella l'ultimo overdub (il motore
 *    scarta prima l'overdub aperto da quella pressione, come sui looper che agiscono alla pressione); una seconda tenuta non
 *    fa niente.
 *  * STOP (§7z47, terzo switch facoltativo): tocco = stop, subito alla pressione; tenuto [undoHoldMs] = cancella il loop
 *    (come il pedale STOP dei Boss).
 */
class LoopKeys(private val doubleTapMs: Long = DOUBLE_TAP_MS) {
    companion object {
        const val DOUBLE_TAP_MS = 400L
        /** REC/PLAY tenuto per cancellare l'ultimo overdub: almeno un secondo, un piede appoggiato un attimo di più non cancella niente. */
        const val UNDO_HOLD_MIN_MS = 1000L
        private const val NEVER = Long.MIN_VALUE / 4
    }

    /** Soglia della pressione lunga del MIDI (uscita). */
    var holdMs: Long = 500L
    val undoHoldMs: Long get() = maxOf(UNDO_HOLD_MIN_MS, holdMs)

    private var loopDown = NEVER
    private var loopConsumed = false
    private var loopHoldFired = false
    private var loopKeep = false
    private var lastTapAt = NEVER
    private var pendingExitAt = NEVER

    private var recDown = NEVER
    private var recUndo = false
    private var recHoldFired = false

    private var stopDown = NEVER
    private var stopHoldFired = false

    /**
     * LOOP giù. [open] = pagina aperta; [keepPlaying] = l'uscita lascia suonare il loop; [idle] = loop fermo o vuoto (per i
     * tasti senza rilascio, dove il tocco a loop fermo esce).
     */
    fun loopPress(now: Long, hasRelease: Boolean, open: Boolean, keepPlaying: Boolean, idle: Boolean): List<LoopAct> {
        pendingExitAt = NEVER
        if (!open) {
            loopDown = if (hasRelease) now else NEVER
            loopConsumed = true
            lastTapAt = NEVER
            return listOf(LoopAct.OPEN)
        }
        if (now - lastTapAt <= doubleTapMs) {
            // secondo tocco: cancella (il primo ha già fermato); la sua tenuta e il suo rilascio non fanno altro
            lastTapAt = NEVER
            loopDown = if (hasRelease) now else NEVER
            loopConsumed = true
            return listOf(LoopAct.CLEAR)
        }
        lastTapAt = now
        if (!hasRelease) {
            loopDown = NEVER
            if (idle) { pendingExitAt = now + doubleTapMs; return emptyList() }
            return listOf(LoopAct.STOP)
        }
        loopDown = now
        loopConsumed = false
        loopHoldFired = false
        loopKeep = keepPlaying
        return if (keepPlaying) emptyList() else listOf(LoopAct.STOP)
    }

    /** LOOP su. */
    fun loopRelease(now: Long): List<LoopAct> {
        if (loopDown == NEVER) return emptyList()
        val down = loopDown
        loopDown = NEVER
        if (loopConsumed || loopHoldFired) return emptyList()
        return if (loopKeep && now - down < holdMs) listOf(LoopAct.STOP) else emptyList()
    }

    /** REC/PLAY giù. [undoHold] = la tenuta annulla l'ultimo overdub (impostazione). */
    fun recPress(now: Long, hasRelease: Boolean, undoHold: Boolean): List<LoopAct> {
        recDown = if (hasRelease) now else NEVER
        recUndo = undoHold && hasRelease
        recHoldFired = false
        return listOf(LoopAct.REC_PLAY)
    }

    /** REC/PLAY su. */
    fun recRelease(@Suppress("UNUSED_PARAMETER") now: Long): List<LoopAct> {
        recDown = NEVER
        return emptyList()
    }

    /** STOP giù (§7z47): ferma subito; tenuto cancella. */
    fun stopPress(now: Long, hasRelease: Boolean): List<LoopAct> {
        stopDown = if (hasRelease) now else NEVER
        stopHoldFired = false
        return listOf(LoopAct.STOP)
    }

    /** STOP su. */
    fun stopRelease(@Suppress("UNUSED_PARAMETER") now: Long): List<LoopAct> {
        stopDown = NEVER
        return emptyList()
    }

    /** Soglie di tempo (tenute, uscita dopo un tocco senza rilascio): da chiamare quando dice [nextTickAt]. */
    fun tick(now: Long): List<LoopAct> {
        val out = ArrayList<LoopAct>(2)
        if (loopDown != NEVER && !loopConsumed && !loopHoldFired && now - loopDown >= holdMs) {
            loopHoldFired = true
            lastTapAt = NEVER // una tenuta non è il primo tocco di un doppio
            out += LoopAct.EXIT
        }
        if (recDown != NEVER && recUndo && !recHoldFired && now - recDown >= undoHoldMs) {
            recHoldFired = true
            out += LoopAct.UNDO_HOLD
        }
        if (stopDown != NEVER && !stopHoldFired && now - stopDown >= undoHoldMs) {
            stopHoldFired = true
            out += LoopAct.CLEAR
        }
        if (pendingExitAt != NEVER && now >= pendingExitAt) {
            pendingExitAt = NEVER
            lastTapAt = NEVER
            out += LoopAct.EXIT
        }
        return out
    }

    /** Il prossimo istante in cui [tick] può avere qualcosa da fare (null = nessuno). */
    fun nextTickAt(): Long? {
        var t = Long.MAX_VALUE
        if (loopDown != NEVER && !loopConsumed && !loopHoldFired) t = minOf(t, loopDown + holdMs)
        if (recDown != NEVER && recUndo && !recHoldFired) t = minOf(t, recDown + undoHoldMs)
        if (stopDown != NEVER && !stopHoldFired) t = minOf(t, stopDown + undoHoldMs)
        if (pendingExitAt != NEVER) t = minOf(t, pendingExitAt)
        return t.takeIf { it != Long.MAX_VALUE }
    }

    /** Controller scollegato col tasto giù: niente tenute in sospeso. */
    fun releaseAll() {
        loopDown = NEVER
        recDown = NEVER
        stopDown = NEVER
        pendingExitAt = NEVER
    }
}

/**
 * Looper a 1 switch (DECISIONI §7z47): un tasto assegnato col MIDI learn fa da looper senza aprire la pagina, con le
 * impostazioni salvate della loop station. Come Ditto e Boss RC-1, tutto alla pressione:
 *
 *  * tocco = REC/PLAY (registra, chiude il giro, apre o chiude un overdub, dal fermo suona);
 *  * doppio tocco (entro [doubleTapMs] fra le pressioni) = stop: l'overdub aperto dal primo tocco si scarta; se il primo
 *    tocco aveva fatto partire il primo giro (o il conteggio), si cancella: una pressione doppia per sbaglio non lascia niente;
 *  * tenuto [holdMs] dopo un tocco che ha aperto un overdub = cancella l'ultimo overdub (se richiesto, come REC/PLAY);
 *    dopo un tocco a loop fermo (che lo fa ripartire) = cancella il loop; doppio tocco e tenuto = ferma e cancella;
 *  * tasto senza rilascio (Program Change, «a ogni messaggio»): solo tocco e doppio tocco.
 *
 * Lo stato del loop prima del tocco arriva da fuori (costanti di [LoopStation]).
 */
class OneSwitchKeys(private val doubleTapMs: Long = LoopKeys.DOUBLE_TAP_MS) {
    companion object {
        private const val NEVER = Long.MIN_VALUE / 4
    }

    /** Tenuta che annulla o cancella: almeno un secondo, come per REC/PLAY. */
    var holdMs: Long = LoopKeys.UNDO_HOLD_MIN_MS

    private var down = NEVER
    private var holdAct: LoopAct? = null
    private var holdFired = false
    private var lastTapAt = NEVER
    private var lastTapState = LoopStation.EMPTY

    /** Tasto giù; [state] = stato del loop prima della pressione; [undoHold] = la tenuta cancella l'ultimo overdub. */
    fun press(now: Long, hasRelease: Boolean, state: Int, undoHold: Boolean): List<LoopAct> {
        down = if (hasRelease) now else NEVER
        holdFired = false
        if (now - lastTapAt <= doubleTapMs) {
            // secondo tocco: stop. Se il primo ha fatto partire il primo giro (o il conteggio), il giro si cancella
            val first = lastTapState
            lastTapAt = NEVER
            holdAct = LoopAct.CLEAR // doppio tocco e tenuto: ferma e cancella
            return listOf(if (first == LoopStation.EMPTY || first == LoopStation.COUNT_IN) LoopAct.CLEAR else LoopAct.STOP_DISCARD)
        }
        lastTapAt = now
        lastTapState = state
        holdAct = when (state) {
            LoopStation.STOPPED -> LoopAct.CLEAR
            LoopStation.PLAY -> if (undoHold) LoopAct.UNDO_HOLD else null
            else -> null
        }
        return listOf(LoopAct.REC_PLAY)
    }

    /** Tasto su. */
    fun release(@Suppress("UNUSED_PARAMETER") now: Long): List<LoopAct> {
        down = NEVER
        return emptyList()
    }

    /** La tenuta: da chiamare quando dice [nextTickAt]. */
    fun tick(now: Long): List<LoopAct> {
        val act = holdAct
        if (down == NEVER || holdFired || act == null || now - down < holdMs) return emptyList()
        holdFired = true
        lastTapAt = NEVER // una tenuta non è il primo tocco di un doppio
        return listOf(act)
    }

    fun nextTickAt(): Long? = if (down != NEVER && !holdFired && holdAct != null) down + holdMs else null

    /** Controller scollegato col tasto giù: niente tenute in sospeso. */
    fun releaseAll() {
        down = NEVER
    }
}

/**
 * Gli switch di REC/PLAY e di STOP (DECISIONI §7z43, §7z47): mentre la loop station è aperta fanno solo quello, perdono la
 * loro funzione normale (che torna uscendo). Si scelgono nella pagina fra i tasti della pedaliera (A, B, C…, dalla
 * configurazione della Performance) o premendoli («Impara»). Senza una scelta REC/PLAY è il primo tasto, il secondo se il
 * primo è il tasto LOOP; STOP il primo libero. Mai il tasto LOOP né quello del looper a 1 switch.
 */
object LoopSwitches {
    /** Lo stesso tasto: stesso messaggio e numero, canale uguale o «tutti» da una delle due parti. */
    fun sameKey(a: MidiTrigger, b: MidiTrigger): Boolean =
        a.kind == b.kind && a.number == b.number && (a.channel < 0 || b.channel < 0 || a.channel == b.channel)

    /**
     * Lo switch di REC/PLAY: [chosen] (scelta salvata, null = predefinito) se non è un tasto LOOP, altrimenti il primo tasto
     * di [keys] che non è un tasto LOOP ([loopTriggers]). Se la scelta è un tasto della pedaliera, vale quello che la
     * pedaliera sa del rilascio.
     */
    fun recSwitch(
        chosen: PedalKey?, keys: List<PedalKey>, loopTriggers: Collection<MidiTrigger>, stopChosen: PedalKey? = null,
    ): PedalKey? {
        fun isLoop(t: MidiTrigger) = loopTriggers.any { sameKey(it, t) }
        if (chosen != null && !isLoop(chosen.trigger)) return keys.firstOrNull { sameKey(it.trigger, chosen.trigger) } ?: chosen
        // il predefinito lascia stare lo switch scelto per STOP
        return keys.firstOrNull { !isLoop(it.trigger) && (stopChosen == null || !sameKey(stopChosen.trigger, it.trigger)) }
    }

    /**
     * Lo switch di STOP (§7z47), facoltativo: [none] = nessuno; [chosen] se non è un tasto LOOP né lo switch di REC/PLAY
     * ([rec]); senza scelta il primo tasto della pedaliera che non è né l'uno né l'altro (con due soli tasti, nessuno).
     */
    fun stopSwitch(
        chosen: PedalKey?, none: Boolean, keys: List<PedalKey>, loopTriggers: Collection<MidiTrigger>, rec: PedalKey?,
    ): PedalKey? {
        if (none) return null
        fun taken(t: MidiTrigger) = loopTriggers.any { sameKey(it, t) } || (rec != null && sameKey(rec.trigger, t))
        if (chosen != null && !taken(chosen.trigger)) return keys.firstOrNull { sameKey(it.trigger, chosen.trigger) } ?: chosen
        return keys.firstOrNull { !taken(it.trigger) }
    }
}

/**
 * I messaggi dello switch di REC/PLAY mentre la loop station è aperta, prima di qualsiasi assegnazione: pressione e rilascio
 * (tasto momentaneo), una pressione per messaggio (Program Change, levette), doppioni del Bluetooth e rilasci senza pressione
 * scartati.
 */
class LoopSwitchRouter {
    sealed interface Out {
        /** Pressione; [hasRelease] = arriverà anche il rilascio (la tenuta annulla). */
        data class Press(val hasRelease: Boolean) : Out
        data object Release : Out
        /** Del tasto, ma da scartare (doppione, rilascio senza pressione). */
        data object Ignored : Out
    }

    companion object {
        /** Come il MIDI learn: due pressioni più vicine sono un doppione (Bluetooth). */
        const val DEBOUNCE_MS = 60L
        private const val NEVER = Long.MIN_VALUE / 4
    }

    private var down = false
    private var lastPress = NEVER

    /** Che cosa fa il messaggio [e] sullo switch [key]; null = non è lo switch. */
    fun route(e: MidiEvent, key: PedalKey, now: Long): Out? {
        if (!key.trigger.matches(e)) return null
        val high = when (e) {
            is MidiEvent.Control -> e.value >= 64
            is MidiEvent.Note -> e.velocity > 0
            is MidiEvent.Program -> true
        }
        if (!key.release || e is MidiEvent.Program) {
            if (now - lastPress < DEBOUNCE_MS) return Out.Ignored
            lastPress = now
            return Out.Press(hasRelease = false)
        }
        if (high) {
            if (down || now - lastPress < DEBOUNCE_MS) return Out.Ignored
            down = true
            lastPress = now
            return Out.Press(hasRelease = true)
        }
        if (!down) return Out.Ignored
        down = false
        return Out.Release
    }

    /** Pagina chiusa o switch cambiato: niente pressioni in sospeso. */
    fun reset() {
        down = false
        lastPress = NEVER
    }
}

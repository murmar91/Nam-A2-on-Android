package org.nama2.android.pad

import kotlin.math.pow

/** Comandi per il motore: DEVONO coincidere con dsp::Pad::Command in Pad.h. */
object PadCmd {
    const val LATCH = 1     // cattura uno strato nuovo; gli strati di prima × Strati (letto ora)
    const val MOMENT = 2    // cattura; il nuovo entra con l'attacco del Moment, quello di prima si rilascia
    const val RELEASE = 3   // rilascio del Moment: tutto sfuma col rilascio; le catture in attesa si annullano
    const val CLEAR = 4     // svuota: tutto sfuma in 0,2 s
    const val UNDO = 5      // toglie l'ultimo strato e ridà il livello che aveva tolto agli altri
    const val HOLD_ON = 6   // Auto: non accetta note nuove e tiene il congelato
    const val HOLD_OFF = 7
}

/** Modo del Pad (valore di Param.PAD_MODE), come il tasto Mode del Deep Freeze. */
object PadMode {
    const val LATCH = 0
    const val MOMENT = 1
    const val AUTO = 2
}

/** Bit di Stat.PAD_FLAGS: come dsp::Pad::Flag. */
object PadFlag {
    const val CAPTURING = 1
    const val FROZEN = 2
    const val HELD = 4
    const val LISTENING = 8
}

/** Le scale delle manopole: le stesse funzioni di dsp::Pad (Pad.h), per scrivere i valori nella pagina. */
object PadMath {
    fun latchLayerGain(speed: Float): Float { val g = speed.coerceIn(0f, 1f); return if (g < 0.01f) 0f else g }
    fun momentAttackSec(speed: Float): Float = 0.005f * 400f.pow(speed.coerceIn(0f, 1f).pow(0.7f))
    fun momentReleaseSec(speed: Float): Float = (5f * momentAttackSec(speed)).coerceIn(0.05f, 8f)
    /** −1 = infinito (al massimo non decade). */
    fun autoT60Sec(speed: Float): Float { val s = speed.coerceIn(0f, 1f); return if (s >= 0.995f) -1f else 0.15f * (20f / 0.15f).pow(s) }
    fun autoAttackSec(speed: Float): Float = 0.005f * 600f.pow(speed.coerceIn(0f, 1f))
    fun glissSec(g: Float): Float { val x = g.coerceIn(0f, 1f); return if (x < 0.01f) 0f else maxOf(0.03f, 4f * x * x) }
    fun sensThresholdDb(sens: Float): Float = -12f - 36f * sens.coerceIn(0f, 1f)
    fun memorySec(m: Float): Float { val x = m.coerceIn(0f, 1f); return if (x < 0.01f) 0f else 2f * x.pow(1.5f) }
    fun toneSlopeDbOct(tone: Float): Float { val t = tone.coerceIn(0f, 1f); return if (t < 0.5f) -12f * (0.5f - t) else 4f * (t - 0.5f) }
}

/** Ciò che la logica dei tocchi muove: i comandi del motore, l'acceso/spento del Pad e il suo modo. */
interface PadTarget {
    fun padCommand(cmd: Int)
    fun padIsOn(): Boolean
    /** Acceso/spento del Pad da parte della logica: senza la dissolvenza dello «spento a mano» (i comandi li manda lei). */
    fun setPadOn(on: Boolean)
    fun padMode(): Int
}

/**
 * Il footswitch FREEZE (DECISIONI 7z21), uguale per il pulsante sullo schermo e per il MIDI: pressione, tenuta e doppio tocco
 * seguono il MODO del Pad (parametro del preset), come il tasto Mode del Deep Freeze; l'assegnazione MIDI non sceglie niente.
 *
 *  * Latch: pressione = congela (e accende il Pad); doppio tocco (entro [doubleTapMs]) = svuota e spegne.
 *  * Moment: tenuto = congela; rilascio = sfuma col rilascio e spegne. Con un tasto senza rilascio (Program Change, tasto a
 *    levetta a ogni messaggio) fa come il Latch.
 *  * Auto: pressione a Pad spento = accende (riconosce le note da sé); a Pad acceso, tenuto = non accetta note nuove e tiene il
 *    congelato (anche il decadimento si ferma), rilascio = riprende; doppio tocco = svuota e spegne. La tenuta vuole un tasto
 *    col rilascio.
 *
 * Come sul pedale, il primo tocco del doppio ha già fatto il suo effetto. Il tempo arriva da fuori (millisecondi monotoni):
 * la logica è pura e si prova con JUnit.
 */
class PadLogic(private val target: PadTarget, private val doubleTapMs: Long = DOUBLE_TAP_MS) {
    companion object {
        const val DOUBLE_TAP_MS = 350L
        private const val NEVER = Long.MIN_VALUE / 4
    }

    private var lastPressMs = NEVER
    private var pressed = false
    private var pressMode = PadMode.LATCH
    private var holdSent = false

    /** true fra una pressione (con rilascio) e il suo rilascio. */
    val isPressed: Boolean get() = pressed

    /** Tasto giù. [hasRelease]: arriverà anche il rilascio (schermo, nota MIDI, CC 127/0); false per un Program Change. */
    fun press(nowMs: Long, hasRelease: Boolean = true) {
        if (pressed) release(nowMs) // il rilascio di prima non è mai arrivato: si chiude adesso
        val mode = target.padMode()
        val double = nowMs - lastPressMs <= doubleTapMs
        lastPressMs = nowMs
        pressMode = mode
        holdSent = false
        pressed = hasRelease
        when {
            mode == PadMode.MOMENT && hasRelease -> {
                if (!target.padIsOn()) target.setPadOn(true)
                target.padCommand(PadCmd.MOMENT)
            }
            mode == PadMode.AUTO -> {
                when {
                    double -> clearAndOff()
                    !target.padIsOn() -> target.setPadOn(true)
                    hasRelease -> { target.padCommand(PadCmd.HOLD_ON); holdSent = true }
                }
            }
            else -> { // Latch, o Moment senza rilascio
                if (double && target.padIsOn()) clearAndOff()
                else {
                    if (!target.padIsOn()) target.setPadOn(true)
                    target.padCommand(PadCmd.LATCH)
                }
            }
        }
    }

    /** Tasto su. Senza una pressione in corso non fa niente (rilasci doppi, tasto premuto prima di collegarsi). */
    fun release(@Suppress("UNUSED_PARAMETER") nowMs: Long) {
        if (!pressed) return
        pressed = false
        when (pressMode) {
            PadMode.MOMENT -> {
                target.padCommand(PadCmd.RELEASE)
                target.setPadOn(false)
            }
            PadMode.AUTO -> if (holdSent) { target.padCommand(PadCmd.HOLD_OFF); holdSent = false }
        }
    }

    /** Controller scollegato o dito uscito dal pulsante col tasto giù: vale come rilascio. */
    fun releaseAll(nowMs: Long) = release(nowMs)

    /** «Svuota» (pulsante della pagina, azione MIDI): il congelato sfuma, il Pad resta com'era (pronto per la prossima). */
    fun clear() {
        target.padCommand(PadCmd.CLEAR)
        if (holdSent) holdSent = false
    }

    /** «Togli ultimo» (pulsante della pagina, azione MIDI): come il tocco a metà corsa del Gamechanger Plus. */
    fun undo() = target.padCommand(PadCmd.UNDO)

    /**
     * Il Pad acceso o spento a mano (tocco sul riquadro, interruttore della pagina, azione MIDI on/off del blocco). Spento: il
     * congelato sfuma («spegnere a mano il Pad lo sfuma»). I cambi di preset e di scena NON passano di qui: il congelato
     * continua come una coda.
     */
    fun onManualSwitch(on: Boolean) {
        if (on) return
        pressed = false
        holdSent = false
        target.padCommand(PadCmd.CLEAR)
    }

    private fun clearAndOff() {
        target.padCommand(PadCmd.CLEAR)
        target.setPadOn(false)
        pressed = false
        holdSent = false
        lastPressMs = NEVER // un terzo tocco veloce riparte da capo
    }
}

package org.nama2.android.rig

import org.nama2.android.R
import org.nama2.android.T

// Hold del delay (7z20): regole dei tasti e dei parametri in attesa. Kotlin puro (nessuna API Android), testabile sul PC.

/** Come un tasto (pulsante HOLD a schermo o tasto MIDI momentaneo) comanda l'hold del delay. */
enum class HoldMode(val key: String, private val labelRes: Int) {
    /** Come i tasti effetto del Kemper: alla pressione parte; rilasciato prima della soglia resta acceso, tenuto oltre si
     *  spegne al rilascio; una pressione con l'hold acceso lo spegne. */
    AUTO("auto", R.string.hold_mode_auto),
    /** Acceso finché il tasto è premuto. */
    MOMENT("moment", R.string.hold_mode_moment),
    /** Come il pulsante Repeat del TimeFactor: ogni pressione accende o spegne, il rilascio non conta. */
    LATCH("latch", R.string.hold_mode_latch);

    /** Nome nella lingua corrente (letto a ogni uso). */
    val label: String get() = T.s(labelRes)

    /** Il modo successivo (tasto ⇄ dell'assegnazione). */
    fun next(): HoldMode = entries[(ordinal + 1) % entries.size]

    companion object { fun of(key: String?) = entries.firstOrNull { it.key == key } }
}

/**
 * Un tasto dell'hold: dalla pressione e dal rilascio, con il tempo passato dall'esterno, ricava lo stato voluto. Lo stato
 * dell'hold è uno solo (il delay è uno) e lo tiene chi chiama: ogni tasto ricorda solo la sua pressione in corso, così un
 * tasto MIDI e il pulsante a schermo si possono alternare.
 */
class HoldKey {
    /** Istante della pressione che ha acceso l'hold (Auto, Momentaneo); -1 = nessuna. */
    private var downAt = -1L

    /** Pressione: nuovo stato dell'hold, dato quello attuale [on]. Agisce subito (nessun ritardo). */
    fun press(mode: HoldMode, on: Boolean, nowMs: Long): Boolean = when (mode) {
        HoldMode.LATCH -> { downAt = -1L; !on }
        HoldMode.MOMENT -> { downAt = nowMs; true }
        HoldMode.AUTO -> if (on) { downAt = -1L; false } else { downAt = nowMs; true }
    }

    /**
     * Rilascio: nuovo stato. Senza una pressione che abbia acceso l'hold (Fisso, oppure Auto che con questa pressione l'ha
     * spento) non cambia niente; anche un rilascio ripetuto (Bluetooth) non fa niente.
     */
    fun release(mode: HoldMode, on: Boolean, nowMs: Long, thresholdMs: Long = AUTO_THRESHOLD_MS): Boolean {
        val d = downAt
        downAt = -1L
        if (d < 0) return on
        return when (mode) {
            HoldMode.LATCH -> on
            HoldMode.MOMENT -> false
            HoldMode.AUTO -> if (nowMs - d >= thresholdMs) false else on
        }
    }

    /** C'è una pressione in corso che ha acceso l'hold (il suo rilascio può spegnerlo). */
    val held: Boolean get() = downAt >= 0

    /** L'hold è finito per un altro motivo (delay spento a mano, motore fermo, rifiuto): la pressione in corso non conta più. */
    fun reset() { downAt = -1L }

    companion object {
        /** Soglia della pressione lunga in Auto: 0,5 s, come la pressione lunga dei tasti MIDI. */
        const val AUTO_THRESHOLD_MS = 500L
    }
}

/**
 * Parametri del Delay che arrivano da un preset o da una scena mentre l'hold è attivo: aspettano il rilascio, così il preset
 * nuovo non piega il loop (tempo elastico) né ne cambia il volume. Quelli toccati a mano vanno subito al motore.
 */
class DelayParamDeferral(private val ids: Set<Int>) {
    private val pending = LinkedHashMap<Int, Float>()

    fun covers(id: Int): Boolean = id in ids

    /** Valore arrivato da un preset o da una scena: si tiene da parte (l'ultimo vince). */
    fun hold(id: Int, value: Float) { pending[id] = value }

    /** Valore toccato a mano: va subito al motore, quello in attesa non serve più. */
    fun forget(id: Int) { pending.remove(id) }

    val isEmpty: Boolean get() = pending.isEmpty()

    /** Al rilascio: i valori da mandare al motore, nell'ordine in cui sono arrivati; poi l'elenco si svuota. */
    fun drain(): List<Pair<Int, Float>> = pending.map { it.key to it.value }.also { pending.clear() }
}

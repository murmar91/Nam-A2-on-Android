package org.nama2.android.rig

import kotlin.math.roundToInt

/**
 * Elenco riordinato col dito (§7z52): i conti dei posti, con righe tutte uguali su una o più colonne (da sinistra a destra,
 * dall'alto in basso). Kotlin puro: provato nei test.
 */
object DragSlots {
    /**
     * Posto (da 0 a [count] − 1) più vicino alla riga sollevata, che ha l'angolo in alto a sinistra in [x], [y] contati dal
     * primo posto. [pitchX] e [pitchY] = distanza fra un posto e il successivo, spazio compreso.
     */
    fun slotAt(x: Float, y: Float, pitchX: Float, pitchY: Float, columns: Int, count: Int): Int {
        if (count <= 0 || columns <= 0 || pitchX <= 0f || pitchY <= 0f) return 0
        val row = (y / pitchY).roundToInt().coerceIn(0, (count - 1) / columns)
        val col = (x / pitchX).roundToInt().coerceIn(0, columns - 1)
        return (row * columns + col).coerceIn(0, count - 1)
    }

    /** Posto in cui si vede la riga [i] mentre quella partita da [from] sta per andare in [to]: le righe in mezzo si fanno largo. */
    fun shownAt(i: Int, from: Int, to: Int): Int = when {
        i == from -> to
        i in (from + 1)..to -> i - 1
        i in to until from -> i + 1
        else -> i
    }
}

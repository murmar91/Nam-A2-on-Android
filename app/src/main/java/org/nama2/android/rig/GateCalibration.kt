package org.nama2.android.rig

import kotlin.math.log10
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Regolazione automatica della soglia del Gate. Si misura il picco massimo del rumore di fondo (dopo il guadagno
 * d'ingresso, prima del gate) mentre l'utente sta fermo e si porta la soglia 5 dB sopra: è ciò che si fa a mano
 * ("il rumore compare a −80, metto il gate a −75"). Funzioni pure: provate nei test.
 */
object GateCalibration {
    const val MARGIN_DB = 5f
    const val MIN_DB = -90f
    const val MAX_DB = -20f
    /** Un rumore di fondo sopra questo livello non è rumore: si stava suonando o l'ingresso è saturo. */
    const val TOO_LOUD_DB = -45f
    /** Attesa prima di misurare (i meter hanno ancora in coda il segnale precedente) e durata della misura. */
    const val SETTLE_MS = 1000
    const val MEASURE_MS = 3000
    const val STEP_MS = 50

    /** Picco lineare (0..1) in dBFS; il silenzio assoluto vale −120. */
    fun peakDb(peak: Float): Float = 20f * log10(max(peak, 1e-6f))

    /** La misura è plausibile come rumore di fondo? */
    fun isNoise(peak: Float): Boolean = peakDb(peak) <= TOO_LOUD_DB

    /** Soglia da impostare per un rumore di fondo con picco [peak]: +5 dB, arrotondata al dB, nei limiti della manopola. */
    fun threshold(peak: Float): Float = (peakDb(peak) + MARGIN_DB).roundToInt().toFloat().coerceIn(MIN_DB, MAX_DB)
}

package org.nama2.android

import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min

/**
 * Logica pura dell'indicatore di ingresso e della procedura guidata. Il picco misurato dal motore è DOPO il gain di ingresso:
 * per questo la correzione è relativa («alza/abbassa di X dB») e vale qualunque sia il gain attuale.
 */
object InputLevel {
    enum class Zone { SILENT, LOW, GOOD, HOT, CLIP }

    const val TARGET_DB = -12f      // picco consigliato dopo il gain
    const val SILENT_DB = -50f      // sotto: nessun segnale utile
    const val LOW_DB = -24f         // sotto: ingresso basso
    const val HOT_DB = -6f          // sopra: ingresso alto
    const val CLIP_PEAK = 0.98f     // da qui in su: clip
    const val CLIP_HOLD_MS = 2000L
    const val PEAK_HOLD_MS = 1500L
    const val GAIN_MIN = -24f
    const val GAIN_MAX = 24f
    const val LISTEN_MS = 5000L

    fun db(peak: Float): Float = 20f * log10(max(peak, 1e-6f))

    fun zone(peak: Float): Zone {
        if (peak >= CLIP_PEAK) return Zone.CLIP
        val d = db(peak)
        return when {
            d < SILENT_DB -> Zone.SILENT
            d < LOW_DB -> Zone.LOW
            d <= HOT_DB -> Zone.GOOD
            else -> Zone.HOT
        }
    }

    /** Frazione 0..1 sulla barra (scala −60..0 dB). */
    fun fraction(peak: Float): Float = ((db(peak) + 60f) / 60f).coerceIn(0f, 1f)

    /** Gain di ingresso nuovo perché il picco misurato [peak] arrivi a [TARGET_DB]; null se non c'è segnale. */
    fun suggestedGainDb(peak: Float, currentGainDb: Float): Float? {
        if (zone(peak) == Zone.SILENT) return null
        val g = currentGainDb + (TARGET_DB - db(peak))
        return g.coerceIn(GAIN_MIN, GAIN_MAX)
    }

    /** Raccoglie il picco massimo durante l'ascolto della procedura guidata. */
    class Listener {
        var maxPeak = 0f; private set
        var elapsedMs = 0L; private set
        val done get() = elapsedMs >= LISTEN_MS
        val progress get() = (elapsedMs.toFloat() / LISTEN_MS).coerceIn(0f, 1f)
        fun feed(peak: Float, dtMs: Long) {
            if (done) return
            maxPeak = max(maxPeak, peak)
            elapsedMs = min(LISTEN_MS, elapsedMs + dtMs)
        }
    }

    /** LED clip e picco massimo che restano per un po' dopo l'evento. */
    class Holder {
        var clipUntil = 0L; private set
        var peakHold = 0f; private set
        private var peakAt = 0L
        fun update(peak: Float, nowMs: Long) {
            if (peak >= CLIP_PEAK) clipUntil = nowMs + CLIP_HOLD_MS
            if (peak >= peakHold || nowMs - peakAt > PEAK_HOLD_MS) { peakHold = peak; peakAt = nowMs }
        }
        fun clipping(nowMs: Long) = nowMs < clipUntil
    }
}

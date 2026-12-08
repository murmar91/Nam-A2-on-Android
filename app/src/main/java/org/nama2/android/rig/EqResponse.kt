package org.nama2.android.rig

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Risposta in frequenza dell'EQ parametrico (stesse formule RBJ del motore: ParamEq.h), per disegnare la curva.
 * Solo matematica, nessuna dipendenza da Android: si prova con i test sull'host.
 */
object EqResponse {
    /** Impostazioni dell'EQ (stessi valori e stessi limiti del motore). */
    class Settings(
        val hpfHz: Float = 20f, val lpfHz: Float = 20000f,
        val lsHz: Float = 100f, val lsDb: Float = 0f,
        val p1Hz: Float = 400f, val p1Db: Float = 0f, val p1Q: Float = 1f,
        val p2Hz: Float = 2500f, val p2Db: Float = 0f, val p2Q: Float = 1f,
        val hsHz: Float = 5000f, val hsDb: Float = 0f,
        val levelDb: Float = 0f,
    )

    private const val FS = 48000.0

    /** Modulo (dB) di un biquad normalizzato (b0,b1,b2 / 1,a1,a2) alla frequenza [hz]. */
    private fun magDb(b0: Double, b1: Double, b2: Double, a1: Double, a2: Double, hz: Double): Double {
        val w = 2.0 * PI * hz / FS
        val c1 = cos(w); val s1 = sin(w); val c2 = cos(2 * w); val s2 = sin(2 * w)
        val nr = b0 + b1 * c1 + b2 * c2; val ni = -(b1 * s1 + b2 * s2)
        val dr = 1.0 + a1 * c1 + a2 * c2; val di = -(a1 * s1 + a2 * s2)
        val num = nr * nr + ni * ni; val den = dr * dr + di * di
        return 10.0 * log10(max(num / den, 1e-20))
    }

    private fun section(type: Int, f0: Double, db: Double, q: Double, hz: Double): Double {
        val a = 10.0.pow(db / 40.0)
        val w0 = 2.0 * PI * min(f0, FS * 0.45) / FS
        val cw = cos(w0); val sw = sin(w0)
        val alpha = sw / (2.0 * q)
        val b0: Double; val b1: Double; val b2: Double; val a0: Double; val a1: Double; val a2: Double
        when (type) {
            0 -> { // peaking
                b0 = 1 + alpha * a; b1 = -2 * cw; b2 = 1 - alpha * a
                a0 = 1 + alpha / a; a1 = -2 * cw; a2 = 1 - alpha / a
            }
            1 -> { // low shelf (S = 1)
                val beta = 2 * sqrt(a) * sw / sqrt(2.0)
                b0 = a * ((a + 1) - (a - 1) * cw + beta); b1 = 2 * a * ((a - 1) - (a + 1) * cw)
                b2 = a * ((a + 1) - (a - 1) * cw - beta)
                a0 = (a + 1) + (a - 1) * cw + beta; a1 = -2 * ((a - 1) + (a + 1) * cw); a2 = (a + 1) + (a - 1) * cw - beta
            }
            2 -> { // high shelf (S = 1)
                val beta = 2 * sqrt(a) * sw / sqrt(2.0)
                b0 = a * ((a + 1) + (a - 1) * cw + beta); b1 = -2 * a * ((a - 1) + (a + 1) * cw)
                b2 = a * ((a + 1) + (a - 1) * cw - beta)
                a0 = (a + 1) - (a - 1) * cw + beta; a1 = 2 * ((a - 1) - (a + 1) * cw); a2 = (a + 1) - (a - 1) * cw - beta
            }
            3 -> { // passa-alto
                b0 = (1 + cw) / 2; b1 = -(1 + cw); b2 = (1 + cw) / 2
                a0 = 1 + alpha; a1 = -2 * cw; a2 = 1 - alpha
            }
            else -> { // passa-basso
                b0 = (1 - cw) / 2; b1 = 1 - cw; b2 = (1 - cw) / 2
                a0 = 1 + alpha; a1 = -2 * cw; a2 = 1 - alpha
            }
        }
        return magDb(b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0, hz)
    }

    /** Guadagno totale in dB alla frequenza [hz] (sezioni piatte e filtri esclusi non contano, come nel motore). */
    fun gainDb(s: Settings, hz: Float): Float {
        val f = hz.toDouble()
        var g = 0.0
        if (s.hpfHz > 22f) g += section(3, s.hpfHz.toDouble(), 0.0, 0.7071, f)
        if (s.lpfHz < 19000f) g += section(4, s.lpfHz.toDouble(), 0.0, 0.7071, f)
        if (kotlin.math.abs(s.lsDb) >= 0.05f) g += section(1, s.lsHz.toDouble(), s.lsDb.toDouble(), 0.7071, f)
        if (kotlin.math.abs(s.p1Db) >= 0.05f) g += section(0, s.p1Hz.toDouble(), s.p1Db.toDouble(), s.p1Q.coerceIn(0.2f, 12f).toDouble(), f)
        if (kotlin.math.abs(s.p2Db) >= 0.05f) g += section(0, s.p2Hz.toDouble(), s.p2Db.toDouble(), s.p2Q.coerceIn(0.2f, 12f).toDouble(), f)
        if (kotlin.math.abs(s.hsDb) >= 0.05f) g += section(2, s.hsHz.toDouble(), s.hsDb.toDouble(), 0.7071, f)
        return (g + s.levelDb.coerceIn(-24f, 24f)).toFloat()
    }

    /** [n] punti della curva, equispaziati in scala logaritmica da 20 Hz a 20 kHz. */
    fun curve(s: Settings, n: Int = 96): FloatArray =
        FloatArray(n) { i -> gainDb(s, 20f * 1000f.pow(i / (n - 1f))) }
}

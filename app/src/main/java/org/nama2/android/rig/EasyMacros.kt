package org.nama2.android.rig

import org.nama2.android.Param
import org.nama2.android.R
import org.nama2.android.T

/**
 * Le tre manopole della modalità Easy: parole semplici al posto dei parametri.
 *
 *  - Grinta  = guadagno d'ingresso dei modelli NAM (più alto = più distorto)
 *  - Tono    = bilanciamento dell'equalizzatore: verso destra più alti e meno bassi
 *  - Volume  = livello di uscita generale (master)
 *
 * Le manopole non hanno uno stato proprio: leggono i parametri veri (quindi cambiando preset si
 * spostano da sole) e quando si girano li scrivono. Funzioni pure, provate nei test.
 */
object EasyMacros {
    const val GRINTA = 0
    const val TONO = 1
    const val VOLUME = 2

    const val COUNT = 3

    val names get() = listOf(T.s(R.string.grit), T.s(R.string.tone), "Volume")

    private const val DRIVE_MIN = -20f
    private const val DRIVE_MAX = 20f
    private const val EQ_MAX = 12f
    private const val MASTER_MIN = -40f
    private const val MASTER_MAX = 12f

    private fun frac(v: Float, min: Float, max: Float) = ((v - min) / (max - min)).coerceIn(0f, 1f)
    private fun lerp(f: Float, min: Float, max: Float) = min + f.coerceIn(0f, 1f) * (max - min)

    /** Il NAM che si sente: il primo se è acceso o se lo è anche l'altro spento; altrimenti il secondo. */
    private fun mainAmpInput(p: (Int) -> Float): Int =
        if (p(Param.AMP1_ON) > 0.5f || p(Param.AMP2_ON) <= 0.5f) Param.AMP1_IN_DB else Param.AMP2_IN_DB

    /** Posizione 0…1 della manopola [macro] secondo i parametri correnti. */
    fun fraction(macro: Int, p: (Int) -> Float, amp: Int = -1): Float = when (macro) {
        GRINTA -> frac(p(if (amp == 0) Param.AMP1_IN_DB else if (amp == 1) Param.AMP2_IN_DB else mainAmpInput(p)), DRIVE_MIN, DRIVE_MAX)
        TONO -> frac(p(Param.EQ_TREBLE_DB), -EQ_MAX, EQ_MAX)
        else -> frac(p(Param.MASTER_DB), MASTER_MIN, MASTER_MAX)
    }

    /** Parametri da scrivere (id, valore) quando la manopola [macro] va alla posizione [fraction]. */
    fun changes(macro: Int, fraction: Float, amp: Int = -1): List<Pair<Int, Float>> = when (macro) {
        GRINTA -> {
            val db = lerp(fraction, DRIVE_MIN, DRIVE_MAX)
            // [amp] 0 o 1: il drive di quel solo NAM (pagina Rig con due ampli); -1: entrambi
            when (amp) {
                0 -> listOf(Param.AMP1_IN_DB to db)
                1 -> listOf(Param.AMP2_IN_DB to db)
                else -> listOf(Param.AMP1_IN_DB to db, Param.AMP2_IN_DB to db)
            }
        }
        TONO -> {
            val x = lerp(fraction, -EQ_MAX, EQ_MAX)
            // acuti su, bassi giù (metà) e viceversa; l'EQ si accende da solo
            listOf(Param.EQ_ON to 1f, Param.EQ_TREBLE_DB to x, Param.EQ_BASS_DB to -x / 2f)
        }
        else -> listOf(Param.MASTER_DB to lerp(fraction, MASTER_MIN, MASTER_MAX))
    }

    /** Testo sulla scala 0…10 con una cifra decimale e la virgola. */
    fun scaleText(fraction: Float): String =
        "%.1f".format(java.util.Locale.ROOT, fraction.coerceIn(0f, 1f) * 10f).replace('.', ',')
}

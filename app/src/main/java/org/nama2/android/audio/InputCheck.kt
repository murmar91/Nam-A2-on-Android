package org.nama2.android.audio

/**
 * Perché dall'ingresso non arriva niente. Dai rapporti del 6/11: Xiaomi + EVO8 (il sistema passava solo zeri all'app) e
 * Cube Baby su S24 (flusso aperto, segnale assente). Il motore misura il silenzio digitale sul canale della chitarra, se
 * l'ingresso arriva davvero (flusso) e i picchi di ogni canale; Android dice se sta silenziando l'app
 * (AudioRecordingConfiguration.isClientSilenced). Qui si decide cosa dire all'utente. Kotlin puro: InputCheckTest.
 */
enum class InputProblem {
    NONE,
    /** Lo stream d'ingresso non consegna dati (scheda che non trasmette, percorso USB bloccato). */
    NO_DATA,
    /** Android silenzia l'app: un'altra app usa il microfono (assistente, chiamata, registrazione dello schermo) o
     *  l'accesso al microfono è spento nelle impostazioni rapide. */
    SILENCED_BY_SYSTEM,
    /** Il canale scelto è muto ma un altro canale ha segnale: la chitarra è sull'altro ingresso. */
    OTHER_CHANNEL,
    /** Arrivano solo zeri, su tutti i canali: la scheda non manda audio (modalità USB, guadagno, porta sbagliata). */
    ALL_ZERO,
}

data class InputDiagnosis(val problem: InputProblem, val channel: Int = -1)

object InputCheck {
    /** Prima di questo tempo non si giudica (avvio, prova della scorta). */
    const val SETTLE_MS = 3000L
    /** Silenzio digitale consecutivo oltre il quale l'ingresso è «muto». Un ingresso vero ha sempre un po' di rumore. */
    const val ZERO_MS = 3000f
    /** Picco oltre il quale un altro canale «ha segnale» (circa -50 dBFS). */
    const val OTHER_PEAK = 0.003f

    fun diagnose(
        runningMs: Long,
        zeroMs: Float,
        flowPercent: Float,
        silencedBySystem: Boolean,
        peaks: FloatArray,
        used: Int,
    ): InputDiagnosis {
        if (runningMs < SETTLE_MS) return InputDiagnosis(InputProblem.NONE)
        if (flowPercent < 50f) return InputDiagnosis(InputProblem.NO_DATA)
        if (silencedBySystem) return InputDiagnosis(InputProblem.SILENCED_BY_SYSTEM)
        if (zeroMs < ZERO_MS) return InputDiagnosis(InputProblem.NONE)
        var best = -1
        for (c in peaks.indices) if (c != used && peaks[c] > OTHER_PEAK && (best < 0 || peaks[c] > peaks[best])) best = c
        return if (best >= 0) InputDiagnosis(InputProblem.OTHER_CHANNEL, best) else InputDiagnosis(InputProblem.ALL_ZERO)
    }
}

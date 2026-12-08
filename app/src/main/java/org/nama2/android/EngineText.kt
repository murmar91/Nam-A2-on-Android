package org.nama2.android

/**
 * Il motore C++ risponde con messaggi d'errore in italiano (sono anche nel rapporto di diagnosi, che resta in italiano).
 * Qui i messaggi che l'utente può vedere diventano testi della lingua corrente; quelli sconosciuti passano così come sono.
 */
object EngineText {
    private val exact = mapOf(
        "Modello non valido" to R.string.engine_invalid_model,
        "Il file non è un modello .nam (contenuto non leggibile)" to R.string.engine_not_nam_file,
        "Errore sconosciuto durante il caricamento del modello" to R.string.engine_unknown_load_error,
        "Slot non valido" to R.string.engine_invalid_slot,
        "Il thread audio non ha risposto (stream bloccato?)" to R.string.engine_audio_thread_silent,
        "IR non valida" to R.string.engine_invalid_ir,
        "File vuoto" to R.string.engine_empty_file,
        "Non è un file WAV" to R.string.engine_not_wav,
        "File di sistema macOS (._), non è la IR: carica il file con lo stesso nome senza «._»" to R.string.engine_apple_double,
        "WAV senza dati audio" to R.string.engine_wav_no_audio,
        "Frequenza del file non valida" to R.string.engine_bad_rate,
        "Formato WAV non supportato (servono PCM 8/16/24/32 bit o float)" to R.string.engine_wav_format,
        "WAV vuoto" to R.string.engine_wav_empty,
        "File troppo lungo per essere una IR" to R.string.engine_ir_too_long,
        "IR vuota" to R.string.engine_ir_empty,
        "IR vuota (solo silenzio)" to R.string.engine_ir_silent,
    )

    /** Messaggi con una coda tecnica (il testo dell'eccezione): si traduce l'inizio e si tiene la coda. */
    private val prefixed = listOf(
        "Modello .nam incompleto o di un formato non supportato (" to R.string.engine_model_incomplete_0,
        "Modello non supportato: " to R.string.engine_model_unsupported_0,
    )

    fun localize(message: String): String {
        exact[message]?.let { return T.s(it) }
        for ((prefix, res) in prefixed) if (message.startsWith(prefix)) return T.s(res, message.removePrefix(prefix))
        return message
    }
}

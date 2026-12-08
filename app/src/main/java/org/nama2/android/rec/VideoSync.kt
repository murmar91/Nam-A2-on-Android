package org.nama2.android.rec

import kotlin.math.roundToLong

/**
 * Sincronia fra video e suono. Il suono è quello del motore (base + chitarra come si sente in cuffia), non il
 * microfono della camera: i due flussi hanno orologi diversi e si allineano con questi numeri.
 *
 * Tutto sullo stesso orologio monotono: [System.nanoTime] per la camera, l'orologio del thread audio per il primo
 * campione registrato (microsecondi, [org.nama2.android.RecStat.START_MICROS]).
 *
 * Il primo campione del mix corrisponde al momento in cui il musicista lo ha SENTITO: primo blocco + ritardo di
 * uscita. Il ritardo di uscita è stimato come metà del ritardo totale della take (uscita + ingresso). Fra l'evento
 * di partenza della camera e il primo fotogramma ripreso passa [PIPELINE_MS]. Ciò che resta (dipende dal telefono)
 * si ritocca una volta sola dalla finestra del video ([VideoSettings.nudgeMs]).
 */
object VideoSync {
    /** Ritardo tipico fra l'evento «registrazione partita» della camera e il primo fotogramma (ms). */
    const val PIPELINE_MS = 80.0

    /** Ms dall'inizio del video al primo campione audio, dai due orologi (> 0: l'audio parte dopo il video). */
    fun rawLeadMs(audioStartMicros: Long, videoStartNanos: Long): Double = audioStartMicros / 1000.0 - videoStartNanos / 1_000_000.0

    /**
     * Quanto dopo l'inizio del video deve cominciare il suono (ms): positivo = si aggiunge silenzio davanti,
     * negativo = si toglie l'inizio del suono. [nudgeMs] > 0 = suono più tardi.
     */
    fun audioDelayMs(rawLeadMs: Double, latencyFrames: Long, rate: Int, nudgeMs: Int): Double {
        val outputMs = if (rate > 0) latencyFrames * 1000.0 / rate / 2.0 else 0.0
        return rawLeadMs + outputMs + PIPELINE_MS + nudgeMs
    }

    /** Silenzio da mettere davanti al suono, o frame da togliere dal suo inizio. */
    data class Cut(val padFrames: Long, val skipFrames: Long)

    fun cut(delayMs: Double, rate: Int): Cut {
        val f = (delayMs * rate / 1000.0).roundToLong()
        return if (f >= 0) Cut(f, 0L) else Cut(0L, -f)
    }

    /** Passo dei tasti − e + della sincronia (ms). */
    const val NUDGE_STEP_MS = 5

    /** Limita la messa a punto a ±500 ms. */
    fun clampNudge(ms: Int): Int = ms.coerceIn(-500, 500)
}

/**
 * Rotazione scelta dall'utente, in quarti di giro in senso orario (0..3), da sommare a quella con cui la camera ha
 * ripreso. Il video non viene ricodificato: cambia solo l'indicazione di orientamento del file.
 */
object VideoTurn {
    fun normalize(turns: Int): Int = ((turns % 4) + 4) % 4
    fun degrees(turns: Int): Int = normalize(turns) * 90

    /** Orientamento da scrivere nel file (0, 90, 180, 270): rotazione della camera + quella dell'utente. */
    fun total(cameraRotation: Int, turns: Int): Int = (((cameraRotation % 360) + 360) % 360 + degrees(turns)) % 360
}

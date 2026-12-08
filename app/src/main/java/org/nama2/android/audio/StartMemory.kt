package org.nama2.android.audio

/**
 * Quello che l'app ha imparato su una coppia di schede (ingresso + uscita, a una frequenza): il modo d'avvio che funziona,
 * i burst del buffer automatico e il margine del ponte d'ingresso.
 *
 * Perché: ogni telefono + scheda ha il suo comportamento. Su Xiaomi + Audient EVO8 l'esclusivo fallisce dopo 4 s a ogni
 * avvio; su un telefono lento il buffer deve stare a 3 burst; una scheda con jitter vuole più margine. Ricordandolo, la
 * volta dopo si parte subito giusti invece di ripetere tentativi e scatti. Kotlin puro: provato in StartMemoryTest.
 *
 * Vale per questa versione dell'app e di Android ([stamp]): dopo un aggiornamento si riparte da zero.
 */
data class StartProfile(
    /** Indice del modo d'avvio riuscito (AudioEngine kAttempts); -1 = nessuno. */
    val attempt: Int = -1,
    /** Burst del buffer automatico; 0 = predefinito. */
    val bursts: Int = 0,
    /** Margine del ponte d'ingresso (frame); -1 = predefinito. */
    val margin: Int = -1,
    /** Sessioni lunghe senza aumenti di buffer né buchi: dopo [StartMemory.CLEAN_TO_RELAX] si riprova un po' più in basso. */
    val clean: Int = 0,
)

/** Esito di una sessione (dall'avvio all'arresto), dalle statistiche del motore. */
data class SessionOutcome(
    val attempt: Int,         // indice del modo riuscito (-1 = sconosciuto)
    val systemEvents: Int,    // eventi «di sistema» durante l'avvio (scheda sparita e ricomparsa...)
    val bufferAuto: Boolean,
    val minLatency: Boolean,
    val bursts: Int,          // burst del buffer alla fine
    val raises: Int,          // aumenti automatici del buffer
    val margin: Int,          // margine del ponte alla fine
    val underruns: Int,       // buchi d'ingresso
    val seconds: Double,
)

object StartMemory {
    /** Sessioni pulite (lunghe, senza aumenti né buchi) dopo le quali si prova a scendere di un gradino. */
    const val CLEAN_TO_RELAX = 3
    /** Una sessione conta come pulita solo se è durata almeno tanto. */
    const val CLEAN_MIN_SECONDS = 60.0

    fun key(inName: String, outName: String, rate: Int): String = "start|$inName|$outName|$rate"

    fun encode(p: StartProfile, stamp: String): String = "v1;$stamp;${p.attempt};${p.bursts};${p.margin};${p.clean}"

    /** null se manca, è illeggibile o è di un'altra versione dell'app o di Android. */
    fun decode(s: String?, stamp: String): StartProfile? {
        if (s.isNullOrEmpty()) return null
        val f = s.split(';')
        if (f.size != 6 || f[0] != "v1" || f[1] != stamp) return null
        val n = f.drop(2).map { it.toIntOrNull() ?: return null }
        return StartProfile(
            attempt = n[0].coerceIn(-1, 31),
            bursts = n[1].coerceIn(0, 8),
            margin = n[2].coerceIn(-1, 4096),
            clean = n[3].coerceIn(0, 100),
        )
    }

    /** Appena avviato: si ricorda il modo riuscito, ma solo se l'avvio è stato pulito (nessuna scheda sparita a metà). */
    fun afterStart(prev: StartProfile, attempt: Int, systemEvents: Int): StartProfile =
        if (attempt >= 0 && systemEvents == 0) prev.copy(attempt = attempt) else prev

    /**
     * Fine sessione. Buffer e margine si imparano solo nella modalità normale (in «Latenza minima» si riparte sempre dal
     * minimo, e con il buffer fisso decide l'utente): salgono subito se sono serviti, scendono di un gradino dopo
     * [CLEAN_TO_RELAX] sessioni lunghe senza problemi (così un telefono che ha avuto una giornata storta non resta lento).
     */
    fun afterSession(prev: StartProfile, o: SessionOutcome): StartProfile {
        var p = afterStart(prev, o.attempt, o.systemEvents)
        if (o.minLatency) return p
        val learnBuffer = o.bufferAuto
        if (learnBuffer && o.raises > 0) p = p.copy(bursts = o.bursts.coerceIn(1, 8), clean = 0)
        if (o.underruns > 0) p = p.copy(margin = o.margin.coerceAtLeast(0), clean = 0)
        val troubled = (learnBuffer && o.raises > 0) || o.underruns > 0
        if (!troubled && o.seconds >= CLEAN_MIN_SECONDS) {
            val clean = p.clean + 1
            p = if (clean >= CLEAN_TO_RELAX) {
                p.copy(
                    bursts = if (learnBuffer && p.bursts > 2) p.bursts - 1 else p.bursts,
                    margin = if (p.margin > 0) p.margin * 3 / 4 else p.margin,
                    clean = 0,
                )
            } else p.copy(clean = clean)
        }
        return p
    }
}

package org.nama2.android.midi

import java.util.Locale
import java.util.UUID

// Kotlin puro (nessuna API Android): elenco dei dispositivi Bluetooth LE, testi del registro, limite delle ricerche.
// Testato sul PC (BleMidiLogicTest).

/**
 * Dispositivo Bluetooth LE per la pagina MIDI: visto dalla ricerca, associato al telefono (impostazioni Bluetooth)
 * o già collegato al telefono. [midi]: annuncia il servizio BLE-MIDI (o Android lo ricorda, se associato).
 * [order]: ordine di arrivo. L'elenco resta fermo mentre arrivano altri risultati: ordinato per segnale, le righe
 * salterebbero sotto il dito.
 */
data class BleMidiDevice(
    val name: String,
    val address: String,
    val midi: Boolean = false,
    val bonded: Boolean = false,
    val linked: Boolean = false,
    val rssi: Int? = null,
    val order: Int = 0,
) {
    /** In cima all'elenco e mai nascosto: MIDI dichiarato, associato o già collegato al telefono. */
    val primary: Boolean get() = midi || bonded || linked
}

object BleMidiLogic {
    /** Servizio GATT standard del MIDI su Bluetooth LE e la sua caratteristica dati. */
    val MIDI_SERVICE: UUID = UUID.fromString("03B80E5A-EDE8-4B33-A751-6CE34EC4C700")
    val MIDI_IO: UUID = UUID.fromString("7772E5DB-3868-4112-A1A9-F2669D106BF3")

    /** Altri dispositivi (senza MIDI dichiarato, né associati) mostrati al massimo. */
    const val MAX_OTHERS = 8

    /** Limite di attesa di un collegamento chiesto dall'utente (il dispositivo non risponde). */
    const val LINK_TIMEOUT_MS = 15_000L

    // Esiti che non vengono da Android (gli stati di Android sono ≥ 0).
    const val ERR_TIMEOUT = -1
    const val ERR_NO_GATT = -2
    const val ERR_DISCOVERY = -3
    const val ERR_OPEN = -4
    const val ERR_PORT = -5
    const val ERR_API = -6

    private val HINTS = listOf(
        "midi", "foot", "pedal", "chocolate", "m-vave", "mvave", "cuvave",
        "airstep", "blueboard", "irig", "widi", "switch", "controller",
    )

    /** Nome che fa pensare a un controller MIDI: serve solo a ordinare e a scegliere i nomi da scrivere nel rapporto. */
    fun looksLikeController(name: String): Boolean {
        val n = name.lowercase(Locale.ROOT)
        return HINTS.any { it in n }
    }

    /** Un nome vero vince su uno vuoto o sull'indirizzo; fra due nomi veri resta il primo (la riga non cambia nome). */
    fun betterName(old: String, new: String?, address: String): String {
        val oldReal = old.isNotBlank() && !old.equals(address, ignoreCase = true)
        val candidate = new?.trim().orEmpty()
        val newReal = candidate.isNotEmpty() && !candidate.equals(address, ignoreCase = true)
        return if (!oldReal && newReal) candidate else old
    }

    /** Unisce due avvistamenti dello stesso dispositivo (l'ordine resta quello del primo). */
    fun merge(old: BleMidiDevice?, new: BleMidiDevice): BleMidiDevice =
        if (old == null) new else old.copy(
            name = betterName(old.name, new.name, old.address),
            midi = old.midi || new.midi,
            bonded = old.bonded || new.bonded,
            linked = old.linked || new.linked,
            rssi = new.rssi ?: old.rssi,
        )

    /**
     * Elenco da mostrare: prima chi annuncia il MIDI, poi associati o collegati al telefono, poi al massimo
     * [maxOthers] altri dispositivi con un nome (prima quelli dal nome «da pedaliera»). In ogni gruppo l'ordine di arrivo.
     */
    fun sorted(all: Collection<BleMidiDevice>, maxOthers: Int = MAX_OTHERS): List<BleMidiDevice> {
        val primary = all.filter { it.primary }
            .sortedWith(compareBy<BleMidiDevice>({ if (it.midi) 0 else 1 }, { it.order }))
        val others = all.filter { !it.primary }
            .sortedWith(compareBy<BleMidiDevice>({ if (looksLikeController(it.name)) 0 else 1 }, { it.order }))
            .take(maxOthers)
        return primary + others
    }

    /** Indirizzo accorciato per registro e rapporto: «…:EE:FF». */
    fun mask(address: String): String {
        val parts = address.split(':')
        return if (parts.size == 6) "…:" + parts.takeLast(2).joinToString(":") else address
    }

    /**
     * Una riga per il registro. Il nome compare solo se il dispositivo annuncia il MIDI o se dal nome sembra un
     * controller: i nomi degli altri dispositivi vicini (cuffie, orologi di altre persone…) non vanno nel rapporto.
     */
    fun describeForLog(d: BleMidiDevice): String {
        val name = if (d.midi || looksLikeController(d.name)) "«${d.name}»" else "(altro)"
        val flags = listOfNotNull(
            if (d.midi) "MIDI" else null,
            if (d.bonded) "associato" else null,
            if (d.linked) "collegato al telefono" else null,
        ).joinToString("+")
        return "$name ${mask(d.address)}" + (d.rssi?.let { " $it dBm" } ?: " non visto") +
            if (flags.isNotEmpty()) " $flags" else ""
    }

    /** Riassunto di una ricerca per il registro. */
    fun scanSummary(all: Collection<BleMidiDevice>, unnamed: Int, seconds: Long): String {
        val primary = all.filter { it.primary }
        val others = all.filter { !it.primary }
        val likely = others.filter { looksLikeController(it.name) }
        return buildString {
            append("ricerca finita in $seconds s: MIDI ${all.count { it.midi }}")
            if (primary.isNotEmpty()) append(" · in elenco: " + primary.joinToString(", ") { describeForLog(it) })
            append(" · altri con nome ${others.size}")
            if (likely.isNotEmpty()) append(" (dal nome forse controller: " + likely.joinToString(", ") { describeForLog(it) } + ")")
            append(" · senza nome $unnamed")
        }
    }

    /** Servizio GATT abbreviato: «180A» per quelli standard, «MIDI», gli altri con le prime 8 cifre. */
    fun shortUuid(u: UUID): String {
        if (u == MIDI_SERVICE) return "MIDI"
        val s = u.toString().lowercase(Locale.ROOT)
        return if (s.startsWith("0000") && s.endsWith("-0000-1000-8000-00805f9b34fb")) s.substring(4, 8).uppercase(Locale.ROOT)
        else s.substring(0, 8).uppercase(Locale.ROOT) + "…"
    }

    /** Esito di un collegamento GATT (codici del Bluetooth, di Android e nostri) per il registro. */
    fun gattStatusText(status: Int): String = when (status) {
        0 -> "ok"
        5 -> "autenticazione insufficiente (5): serve l'associazione"
        8 -> "collegamento perso: il dispositivo non risponde più (8)"
        15 -> "cifratura insufficiente (15): serve l'associazione"
        19 -> "chiuso dal dispositivo (19)"
        22 -> "chiuso dal telefono (22)"
        34 -> "il dispositivo non risponde (34)"
        62 -> "collegamento non stabilito (62)"
        133 -> "errore generico (133): spento, lontano o già collegato a un altro telefono, tablet o app"
        147 -> "tempo scaduto (147)"
        256 -> "annullato (256)"
        257 -> "errore GATT (257)"
        ERR_TIMEOUT -> "nessuna risposta entro ${LINK_TIMEOUT_MS / 1000} s"
        ERR_NO_GATT -> "Android non ha avviato il collegamento"
        ERR_DISCOVERY -> "ricerca dei servizi non avviata"
        ERR_OPEN -> "Android non ha aperto il dispositivo MIDI"
        ERR_PORT -> "porta MIDI non apribile"
        ERR_API -> "permesso Bluetooth mancante o errore di Android"
        else -> "stato $status"
    }

    /** Errore di una ricerca (ScanCallback.SCAN_FAILED_*) per il registro. */
    fun scanErrorText(code: Int): String = when (code) {
        1 -> "già in corso (1)"
        2 -> "registrazione non riuscita (2): spegnere e riaccendere il Bluetooth"
        3 -> "errore interno (3)"
        4 -> "non supportata (4)"
        5 -> "risorse hardware esaurite (5)"
        6 -> "ricerche troppo frequenti (6)"
        else -> "errore $code"
    }

    /**
     * Android blocca in silenzio (nessun risultato, nessun errore sui telefoni più vecchi) la sesta ricerca avviata
     * entro 30 s dalla prima delle cinque precedenti. Qui si conta lo stesso: meglio dire «aspetta» che non trovare nulla.
     */
    class ScanThrottle(private val max: Int = 5, private val windowMs: Long = 30_000L) {
        private val starts = ArrayDeque<Long>()

        /** Millisecondi da aspettare prima di poter avviare una ricerca (0 = subito). */
        fun waitMs(now: Long): Long {
            prune(now)
            return if (starts.size < max) 0L else (starts.first() + windowMs - now).coerceAtLeast(1L)
        }

        fun record(now: Long) {
            prune(now)
            starts.addLast(now)
        }

        private fun prune(now: Long) {
            while (starts.isNotEmpty() && now - starts.first() >= windowMs) starts.removeFirst()
        }
    }
}

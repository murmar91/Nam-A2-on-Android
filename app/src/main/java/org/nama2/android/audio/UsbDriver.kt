package org.nama2.android.audio

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.SystemClock
import org.nama2.android.AudioDev
import org.nama2.android.EngineCommands
import org.nama2.android.NativeEngine
import org.nama2.android.R
import org.nama2.android.Stat
import org.nama2.android.T
import org.nama2.android.diag.AppLog
import org.nama2.android.rig.MiniJson

/**
 * Scheda USB col driver dell'app (cpp/usbaudio): per le schede audio che Android non vede (Tascam US-20x20) o, se l'utente
 * lo sceglie, per tutte. L'app chiede il permesso USB, apre la scheda e passa al motore il file descriptor e i descrittori
 * grezzi; finché resta aperta Android non la vede (né le altre app). Nei menu dei dispositivi compare come ingresso e uscita
 * «<nome> · driver dell'app» (id [ID]). Le chiamate al motore passano dalla coda dei comandi, come avvio e arresto.
 */
class UsbDriver(context: Context) {
    data class Info(val rates: List<Int>, val inChannels: Int, val outChannels: Int, val describe: String)

    private val app = context.applicationContext
    private val usb = app.getSystemService(Context.USB_SERVICE) as UsbManager
    private var connection: UsbDeviceConnection? = null
    private val asked = HashSet<String>()            // permesso chiesto una volta per scheda finché l'app resta aperta
    private val firstSeen = HashMap<String, Long>()  // da quando è collegata ogni scheda (Android la registra dopo qualche istante)
    private val failures = HashMap<String, Int>()    // tentativi falliti del driver dell'app per scheda (vedi markFailed)

    /** Scheda aperta col driver dell'app (null = nessuna). */
    var device: UsbDevice? = null
        private set
    var info: Info? = null
        private set
    val isOpen: Boolean get() = device != null
    /** Android la dà ancora collegata? Un collegamento che cede non sempre fa arrivare l'avviso di distacco. */
    val isAttached: Boolean get() = device?.let { d -> runCatching { d.deviceName in usb.deviceList }.getOrDefault(true) } ?: false

    /** Presa MIDI IN della scheda aperta, letta dall'app finché la scheda resta al driver (§7z50); null se non ne ha. */
    @Volatile private var midiIn: UsbMidiIn? = null
    /** Controller MIDI dell'Activity in uso; null fra una distrutta e la nuova (il driver è del processo, §7z49). */
    @Volatile private var midiSink: UsbMidiSink? = null
    /** Presa e controller cambiano da thread diversi (Activity, coda del motore, chiusura dell'app). */
    private val midiLock = Any()

    /** L'Activity aggancia il suo controller MIDI (null quando viene distrutta): una presa già aperta passa a quello nuovo. */
    fun setMidiSink(sink: UsbMidiSink?) {
        synchronized(midiLock) {
            val old = midiSink
            midiSink = sink
            val port = midiIn ?: return
            if (old != null && old !== sink) old.usbMidiClosed(port.name)
            port.receiver = sink?.usbMidiOpened(port.name, port.usbDevice)
        }
    }

    /** Presa MIDI per il rapporto di diagnosi; null se la scheda aperta non ne ha o se nessuna scheda è aperta. */
    fun midiText(): String? = midiIn?.let { "${it.name} · ${it.describe()}" }

    private fun startMidi(c: UsbDeviceConnection, d: UsbDevice) {
        val port = UsbMidiIn.open(c, d, "${name(d)} · ${T.s(R.string.app_usb_driver)}") ?: return
        synchronized(midiLock) {
            midiIn = port
            port.receiver = midiSink?.usbMidiOpened(port.name, port.usbDevice)
        }
    }

    /**
     * Prima dell'audio: con l'interfaccia MIDI restituita per prima, quando il motore restituisce quella di controllo il
     * kernel rifà la scheda intera, presa MIDI compresa (restituita dopo, resterebbe senza driver fino al ricollegamento).
     */
    private fun stopMidi() {
        synchronized(midiLock) {
            val port = midiIn ?: return
            midiIn = null
            port.receiver = null
            port.close()
            midiSink?.usbMidiClosed(port.name)
        }
    }

    /** Schede audio collegate (interfaccia audio streaming), con l'istante in cui sono comparse. */
    fun audioCards(): List<UsbDevice> {
        val now = SystemClock.elapsedRealtime()
        val cards = runCatching { usb.deviceList.values.filter { isAudio(it) } }.getOrNull() ?: return emptyList()
        // scheda scollegata: si dimentica tutto di lei (ricollegata, il permesso si richiede e il driver ci riprova)
        val names = cards.map { it.deviceName }.toSet()
        firstSeen.keys.retainAll(names)
        asked.retainAll(names)
        failures.keys.retainAll(names)
        for (c in cards) firstSeen.putIfAbsent(c.deviceName, now)
        return cards
    }

    /**
     * Il driver dell'app non è riuscito con questa scheda. Dopo [MAX_TRIES] aperture fallite di fila (la prima può fallire
     * per caso, subito dopo il collegamento), o subito se [final] (avvio fallito: la scheda passa al driver di Android),
     * la scheda resta ad Android finché non la si ricollega o non si riaccende «per tutte le schede». Senza, il controllo
     * periodico riproverebbe ogni 3 secondi, staccando ogni volta la scheda da Android e ripetendo il messaggio d'errore.
     */
    fun markFailed(d: UsbDevice, final: Boolean = false) {
        failures[d.deviceName] = if (final) MAX_TRIES else (failures[d.deviceName] ?: 0) + 1
    }

    fun hasFailed(d: UsbDevice): Boolean = (failures[d.deviceName] ?: 0) >= MAX_TRIES

    fun clearFailed(d: UsbDevice) { failures.remove(d.deviceName) }

    fun clearFailed() = failures.clear()

    /** Il permesso negato si richiede di nuovo (l'utente ha riacceso il driver dell'app: senza, servirebbe ricollegare la scheda). */
    fun forgetAsked() = asked.clear()

    /** Millisecondi da quando la scheda è collegata (per quanto ne sa l'app). */
    fun connectedFor(d: UsbDevice): Long = SystemClock.elapsedRealtime() - (firstSeen[d.deviceName] ?: SystemClock.elapsedRealtime())

    fun name(d: UsbDevice): String =
        runCatching { d.productName }.getOrNull()?.takeIf { it.isNotBlank() } ?: "USB %04x:%04x".format(d.vendorId, d.productId)

    fun hasPermission(d: UsbDevice): Boolean = runCatching { usb.hasPermission(d) }.getOrDefault(false)

    /** Chiede il permesso (una volta per scheda). La risposta arriva come broadcast [ACTION_PERMISSION]. false se già chiesto. */
    fun requestPermission(d: UsbDevice): Boolean {
        if (!asked.add(d.deviceName)) return false
        // Android 12+: il PendingIntent deve essere mutabile (Android ci aggiunge la risposta) ed esplicito (il pacchetto)
        val flags = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
        val pi = PendingIntent.getBroadcast(app, 0, Intent(ACTION_PERMISSION).setPackage(app.packageName), flags)
        return runCatching { usb.requestPermission(d, pi); true }.getOrDefault(false)
    }

    /**
     * Un'uscita del telefono (id di AudioDeviceInfo): l'altoparlante o, se il dispositivo non lo elenca, l'auricolare. Lì il
     * driver apre lo stream silenzioso che gli presta il thread in tempo reale. Senza un dispositivo Android lo manderebbe
     * sulla scheda USB appena presa dal driver (con la Zoom H4n l'avvio di quello stream faceva cadere il servizio audio di
     * Android): se non c'è nessuna uscita del telefono (0) il driver rinuncia al prestito e usa un thread suo.
     */
    private fun phoneSpeakerId(): Int = runCatching {
        val am = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val outs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        val pick = outs.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
            ?: outs.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER_SAFE }
            ?: outs.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE }
        pick?.id ?: 0
    }.getOrDefault(0)

    /** Apre la scheda e la passa al motore. "" se ok, altrimenti il motivo. */
    suspend fun open(d: UsbDevice): String {
        close()
        val c = runCatching { usb.openDevice(d) }.getOrNull() ?: return T.s(R.string.usb_driver_cant_open)
        val desc = c.rawDescriptors
        if (desc == null) {
            c.close()
            return T.s(R.string.usb_driver_cant_open)
        }
        val host = phoneSpeakerId()
        val err = EngineCommands.queue.await("scheda USB: apertura") { NativeEngine.nativeUsbOpen(c.fileDescriptor, desc, host) }
        if (err.isNotEmpty()) {
            c.close()
            return err
        }
        failures.remove(d.deviceName)
        connection = c
        device = d
        info = parseInfo(EngineCommands.queue.await("scheda USB: dati") { NativeEngine.nativeUsbInfo() })
        startMidi(c, d) // la presa MIDI della scheda: Android l'ha persa insieme all'audio (§7z50)
        return ""
    }

    /** Ferma il motore se la usa e la restituisce ad Android. */
    suspend fun close() {
        if (connection == null && device == null) return
        EngineCommands.queue.await("scheda USB: chiusura") { stopMidi(); NativeEngine.nativeUsbClose() }
        runCatching { connection?.close() }
        connection = null
        device = null
        info = null
    }

    /**
     * Chiusura senza coroutine (fine dell'app): il motore restituisce la scheda, poi si chiude la connessione. Sincronizzata:
     * alla rimozione dalle recenti la chiamano insieme l'Activity e [org.nama2.android.EngineGuardService] (§7z49).
     */
    @Synchronized
    fun closeNow() {
        if (connection == null && device == null) return
        runCatching { stopMidi() }
        runCatching { NativeEngine.nativeUsbClose() }
        runCatching { connection?.close() }
        connection = null
        device = null
        info = null
    }

    /** Ingresso o uscita «<nome> · driver dell'app» per i menu (null se la scheda non è aperta). */
    fun audioDev(input: Boolean): AudioDev? {
        val d = device ?: return null
        val i = info ?: return null
        return virtualDev(name(d), i, input)
    }

    companion object {
        /**
         * Il driver del processo (§7z49), come il motore nativo: sopravvive a un'Activity ricreata (pedale Bluetooth che fa da
         * tastiera, lingua dell'app, carattere…). La nuova Activity ritrova la scheda aperta: resta nei menu e non si riapre
         * (riaprirla toglierebbe le interfacce al motore che la sta usando).
         */
        @Volatile private var process: UsbDriver? = null

        fun ofProcess(context: Context): UsbDriver =
            process ?: synchronized(this) { process ?: UsbDriver(context).also { process = it } }

        /** App tolta dalle recenti: la scheda torna ad Android e il driver del processo non la crede più aperta. */
        fun releaseProcess() {
            process?.closeNow()
            runCatching { NativeEngine.nativeUsbClose() } // comunque: nessuna scheda resta al motore
        }

        const val ID = -100   // id dei dispositivi «driver dell'app» (Android usa id positivi, 0 = predefinito di sistema)
        const val TYPE = 1000 // non è un tipo di Android
        const val ACTION_PERMISSION = "org.nama2.android.USB_PERMISSION"
        const val MAX_TRIES = 3 // aperture fallite di fila dopo le quali la scheda resta ad Android
        /** errno di Linux «nessuno spazio» (banda o memoria del controller USB), come lo riporta Stat.USB_START_ERRNO. */
        const val ENOSPC = 28
        /** Ripiego sul driver di Android dopo un ENOSPC: quanto aspettare che l'ingresso mandi dati prima di arrendersi. */
        const val FALLBACK_INPUT_WAIT_MS = 6_000L

        /**
         * Ripiego sul driver di Android dopo che il controller USB del telefono ha rifiutato la scheda per mancanza di spazio
         * (Galaxy Tab A8 + Tascam US-20x20, 11/11): Android apre gli stream, ma il controller non serve l'endpoint
         * d'ingresso e il motore resterebbe acceso e muto. true = l'ingresso funziona (si resta col driver di Android),
         * false = niente dopo [FALLBACK_INPUT_WAIT_MS] (si ferma e resta il messaggio sul controller), null = aspettare.
         * Solo dopo un ENOSPC: una scheda con l'ingresso lento ad aprirsi (Cube Baby, 5 s) non va fermata per questo.
         */
        fun fallbackInputVerdict(noRoom: Boolean, waitedMs: Long, flowPercent: Float, signal: Boolean): Boolean? = when {
            !noRoom -> true
            flowPercent >= 50f || signal -> true
            waitedMs >= FALLBACK_INPUT_WAIT_MS -> false
            else -> null
        }

        /** Una scheda audio: almeno un'interfaccia audio streaming (classe 1, sottoclasse 2). */
        fun isAudio(d: UsbDevice): Boolean = (0 until d.interfaceCount).any {
            val f = d.getInterface(it)
            f.interfaceClass == 1 && f.interfaceSubclass == 2
        }

        fun virtualDev(name: String, i: Info, input: Boolean): AudioDev =
            AudioDev(ID, "$name · ${T.s(R.string.app_usb_driver)}", true, i.rates,
                listOf((if (input) i.inChannels else i.outChannels).coerceAtLeast(1)), TYPE)

        /**
         * La scheda ha sia ingressi sia uscite audio? Si vede dagli endpoint isocroni dei suoi formati: un formato con un
         * endpoint verso la scheda è un'uscita (può avere anche quello di feedback, che entra), uno con soli endpoint in
         * entrata è un ingresso. Un microfono USB, un cavo per chitarra o un DAC per cuffie hanno una direzione sola.
         */
        fun isDuplex(d: UsbDevice): Boolean {
            var input = false
            var output = false
            for (i in 0 until d.interfaceCount) {
                val f = d.getInterface(i)
                if (f.interfaceClass != 1 || f.interfaceSubclass != 2) continue
                val iso = (0 until f.endpointCount).map { f.getEndpoint(it) }.filter { it.type == UsbConstants.USB_ENDPOINT_XFER_ISOC }
                if (iso.any { it.direction == UsbConstants.USB_DIR_OUT }) output = true
                else if (iso.isNotEmpty()) input = true
            }
            return input && output
        }

        /**
         * Si usa il driver dell'app? Se l'utente l'ha scelto per tutte le schede, per quelle con ingressi e uscite: il driver
         * lavora con una scheda sola, quindi con un microfono USB non ci sarebbe uscita e con un DAC non ci sarebbe la
         * chitarra, mentre col driver di Android si combinano col telefono o con un'altra scheda. Altrimenti (e per qualsiasi
         * scheda) solo se Android non la registra dopo 4 s dal collegamento (prima potrebbe ancora farlo).
         */
        fun shouldUse(always: Boolean, androidSeesUsb: Boolean, connectedMs: Long, duplex: Boolean = true): Boolean =
            (always && duplex) || (!androidSeesUsb && connectedMs >= 4000)

        /** Frequenza: quella scelta dall'utente se la scheda la offre, poi 48 kHz (i modelli NAM), poi la più vicina. */
        fun pickRate(rates: List<Int>, preferred: Int): Int = when {
            rates.isEmpty() -> 48000
            preferred > 0 && preferred in rates -> preferred
            48000 in rates -> 48000
            else -> rates.minBy { kotlin.math.abs(it - 48000) }
        }

        /**
         * Riepilogo della sessione del driver appena finita nel registro salvato, che resta anche dopo la chiusura dell'app:
         * coda, latenza, interruzioni, pause, perché si è fermata. Dopo l'arresto del motore e prima di restituire la scheda;
         * scrive una volta sola per sessione.
         */
        fun logSession(why: String) {
            val text = runCatching { NativeEngine.nativeUsbSession() }.getOrDefault("")
            if (text.isNotEmpty()) AppLog.log("Fine sessione USB ($why): $text")
        }

        /** Riavvii automatici dopo che il flusso si è fermato con la scheda ancora collegata: al più tanti in [RESTART_WINDOW_MS]. */
        const val MAX_RESTARTS = 2
        const val RESTART_WINDOW_MS = 60_000L

        /** [recent] = istanti dei riavvii automatici già fatti (si tolgono quelli vecchi). true = si può riprovare. */
        fun mayRestart(now: Long, recent: MutableList<Long>): Boolean {
            recent.removeAll { now - it >= RESTART_WINDOW_MS }
            return recent.size < MAX_RESTARTS
        }

        /**
         * Coda degli URB (µs per URB, URB in coda) dalle scelte del buffer. Regge le pause del telefono quanto dura la coda;
         * a pari durata, URB più piccoli abbassano la latenza. Galaxy S24 + Tascam (7/11): pulito con 4 ms di coda, non con 3.
         * È la coda di partenza: dopo un'interruzione del flusso il driver la allunga da solo, fino a 12 ms (§7z45).
         */
        fun queueFor(bufferAuto: Boolean, bursts: Int, minLatency: Boolean): Pair<Int, Int> = when {
            minLatency -> 500 to 8            // 4 ms di coda con URB da 0,5 ms: ~1,5 ms di latenza in meno
            bufferAuto || bursts <= 2 -> 1000 to 4
            bursts == 3 -> 1000 to 8
            else -> 1000 to 12
        }

        /**
         * Buffer scelto a motore acceso: si riparte? Sì se la coda è un'altra da quella dell'ultimo avvio ([started]), o se il
         * driver l'ha allungata da solo ([queueMs], quella di adesso): scegliere un buffer la riporta a quella chiesta.
         */
        fun queueNeedsRestart(asked: Pair<Int, Int>, started: Pair<Int, Int>?, queueMs: Float): Boolean =
            asked != started || queueMs > asked.first * asked.second / 1000f + 0.1f

        fun parseInfo(json: String): Info? {
            val m = runCatching { MiniJson.parse(json) }.getOrNull() as? Map<*, *> ?: return null
            if (m["open"] != true) return null
            val rates = (m["rates"] as? List<*>)?.mapNotNull { (it as? Number)?.toInt() } ?: emptyList()
            return Info(rates, (m["inChannels"] as? Number)?.toInt() ?: 2, (m["outChannels"] as? Number)?.toInt() ?: 2,
                m["describe"] as? String ?: "")
        }
    }
}

/**
 * Interruzioni del flusso USB e rimedi del driver (scheda riallineata, coda più lunga), per il registro salvato: una riga
 * quando cambia qualcosa, al più una ogni [MIN_GAP_MS]; dopo le prime [FULL_LINES], una ogni [LATER_GAP_MS] (un telefono in
 * difficoltà riempirebbe il registro e ne caccerebbe il resto). Il conto completo è nel riepilogo di fine sessione
 * ([UsbDriver.logSession]).
 */
class UsbFlowLog {
    private var gaps = 0
    private var realigns = 0
    private var lines = 0
    private var at: Long? = null

    /** Motore avviato: anche i conti del driver ripartono da zero. */
    fun reset() {
        gaps = 0
        realigns = 0
        lines = 0
        at = null
    }

    /** La riga da scrivere, o null se non c'è niente di nuovo (o se l'ultima è troppo recente). */
    fun line(now: Long, s: FloatArray): String? {
        val g = s[Stat.USB_INTERRUPTIONS].toInt()
        val r = s[Stat.USB_REALIGNS].toInt()
        if (g == gaps && r == realigns) return null
        at?.let { if (now - it < (if (lines < FULL_LINES) MIN_GAP_MS else LATER_GAP_MS)) return null }
        gaps = g
        realigns = r
        lines++
        at = now
        val ms = { x: Float -> "%.1f".format(java.util.Locale.ROOT, x) }
        return "USB: flusso interrotto $g volte dall'avvio (la più lunga ${ms(s[Stat.USB_LONGEST_GAP_MS])} ms), scheda riallineata $r volte" +
            (if (r > 0) " (l'ultima in ${s[Stat.USB_REALIGN_MS].toInt()} ms)" else "") +
            ", coda ${ms(s[Stat.USB_QUEUE_START_MS])} -> ${ms(s[Stat.USB_QUEUE_MS])} ms, latenza ~${ms(s[Stat.LATENCY_MS])} ms"
    }

    companion object {
        const val MIN_GAP_MS = 5_000L
        const val FULL_LINES = 6
        const val LATER_GAP_MS = 60_000L
    }
}

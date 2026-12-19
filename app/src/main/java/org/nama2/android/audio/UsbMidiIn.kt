package org.nama2.android.audio

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.media.midi.MidiReceiver
import android.os.Process
import android.os.SystemClock
import org.nama2.android.diag.AppLog

/** Chi riceve la presa MIDI di una scheda col driver dell'app: il controller MIDI dell'Activity in uso (§7z50). */
interface UsbMidiSink {
    /**
     * Presa aperta: il ricevitore dei suoi messaggi, chiamato dal thread di lettura come quelli delle porte di Android.
     * [usbDevice] è il nome USB della scheda ([UsbDevice.getDeviceName]): la sua porta MIDI di Android ora è muta.
     */
    fun usbMidiOpened(name: String, usbDevice: String): MidiReceiver
    /** Presa chiusa (scheda restituita o staccata, app chiusa). Da qualsiasi thread. */
    fun usbMidiClosed(name: String)
}

/**
 * Presa MIDI IN di una scheda presa dal driver USB dell'app (§7z50). Per prendere la scheda il driver stacca snd-usb-audio
 * dall'interfaccia di controllo e il kernel chiude tutta la scheda ALSA, porta MIDI compresa: Android continua a elencare il
 * dispositivo MIDI ma non riceve più niente (una pedaliera sulla presa a 5 poli della UR22mkII non arrivava all'app). Qui
 * l'interfaccia MIDI Streaming si prende con la stessa connessione e il suo endpoint IN si legge da un thread con
 * bulkTransfer: sincrono, quindi fuori dalla coda degli URB che il driver audio raccoglie sullo stesso file (con UsbRequest
 * il driver potrebbe raccogliere i nostri).
 */
class UsbMidiIn private constructor(
    private val connection: UsbDeviceConnection,
    private val intf: UsbInterface,
    private val endpoint: UsbEndpoint,
    val name: String,
    /** Nome USB della scheda ([UsbDevice.getDeviceName]). */
    val usbDevice: String,
) {
    /** Dove vanno i messaggi; null = scartati (per un attimo, fra un'Activity distrutta e la nuova). */
    @Volatile var receiver: MidiReceiver? = null
    @Volatile private var running = true
    /** Pacchetti USB arrivati con almeno un messaggio (rapporto di diagnosi). Li scrive solo il thread di lettura. */
    @Volatile var packets = 0L
        private set
    private val thread = Thread({ loop() }, "usb-midi-in").apply { isDaemon = true }

    private fun loop() {
        runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO) } // un tasto della pedaliera non aspetta
        // una lettura per pacchetto USB: con un buffer più grande un pacchetto pieno aspetterebbe il successivo
        val size = endpoint.maxPacketSize.coerceIn(4, 1024)
        val buf = ByteArray(size)
        val midi = ByteArray(size)
        var quick = 0    // errori subito, di fila
        var reclaims = 0 // interfaccia ripresa dopo una serie di errori
        while (running) {
            val t0 = SystemClock.uptimeMillis()
            val n = connection.bulkTransfer(endpoint, buf, size, READ_TIMEOUT_MS)
            if (!running) break
            if (n > 0) {
                quick = 0
                val m = UsbMidi.toBytes(buf, n, midi)
                if (m > 0) {
                    packets++
                    receiver?.let { r -> runCatching { r.send(midi, 0, m, System.nanoTime()) } }
                }
            } else if (n < 0 && SystemClock.uptimeMillis() - t0 < READ_TIMEOUT_MS / 2) {
                // errore subito, non attesa finita (scheda staccata, interfaccia persa): niente giro a vuoto
                quick++
                if (quick == RECLAIM_AFTER && reclaims < MAX_RECLAIMS) {
                    // un collegamento che cede può far resettare la scheda e ridarla al kernel senza che risulti staccata
                    // (Tascam in USB 3, 16/12): il motore si riprende le sue interfacce al prossimo avvio, qui la presa
                    reclaims++
                    val ok = runCatching { connection.claimInterface(intf, true) }.getOrDefault(false)
                    AppLog.log("MIDI: presa di $name, errori di lettura: interfaccia ${if (ok) "ripresa" else "non ripresa"}")
                    if (ok) {
                        quick = 0
                        if (intf.alternateSetting != 0) runCatching { connection.setInterface(intf) }
                    }
                }
                if (quick >= MAX_QUICK_ERRORS) {
                    AppLog.log("MIDI: lettura della presa di $name ferma dopo $quick errori di fila")
                    break
                }
                SystemClock.sleep(50)
            } else quick = 0
        }
    }

    fun describe(): String = "interfaccia ${intf.id}, endpoint 0x%02x, pacchetti $packets".format(endpoint.address)

    /** Ferma la lettura (al più [READ_TIMEOUT_MS] di attesa) e restituisce l'interfaccia al kernel. Non dal main thread. */
    fun close() {
        running = false
        if (Thread.currentThread() !== thread) runCatching { thread.join(READ_TIMEOUT_MS + 100L) }
        runCatching { connection.releaseInterface(intf) }
    }

    companion object {
        private const val READ_TIMEOUT_MS = 200
        private const val MAX_QUICK_ERRORS = 20
        private const val RECLAIM_AFTER = 10
        private const val MAX_RECLAIMS = 3

        /** Interfaccia MIDI Streaming (classe audio, sottoclasse 3) con un endpoint d'ingresso bulk o interrupt; null se manca. */
        fun find(d: UsbDevice): Pair<UsbInterface, UsbEndpoint>? {
            for (i in 0 until d.interfaceCount) {
                val f = d.getInterface(i)
                if (f.interfaceClass != UsbConstants.USB_CLASS_AUDIO || f.interfaceSubclass != 3) continue
                val ep = (0 until f.endpointCount).map { f.getEndpoint(it) }.firstOrNull {
                    it.direction == UsbConstants.USB_DIR_IN &&
                        (it.type == UsbConstants.USB_ENDPOINT_XFER_BULK || it.type == UsbConstants.USB_ENDPOINT_XFER_INT)
                } ?: continue
                return f to ep
            }
            return null
        }

        /**
         * Prende l'interfaccia MIDI della scheda già aperta dal driver e avvia la lettura. null se la scheda non ha una presa
         * MIDI IN o se l'interfaccia non si prende: allora la presa resta muta, come prima.
         */
        fun open(c: UsbDeviceConnection, d: UsbDevice, name: String): UsbMidiIn? {
            val (f, ep) = find(d) ?: return null
            if (!runCatching { c.claimInterface(f, true) }.getOrDefault(false)) {
                AppLog.log("MIDI: interfaccia ${f.id} di $name non disponibile: la presa MIDI della scheda resta muta")
                return null
            }
            if (f.alternateSetting != 0) runCatching { c.setInterface(f) } // l'endpoint sta su un'impostazione alternativa
            AppLog.log("MIDI: presa MIDI di $name letta dal driver dell'app (interfaccia ${f.id}, endpoint 0x%02x)".format(ep.address))
            return UsbMidiIn(c, f, ep, name, d.deviceName).also { it.thread.start() }
        }
    }
}

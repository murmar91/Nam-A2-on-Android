package org.nama2.android.audio

/**
 * Schede collegate via USB che Android non offre come scheda audio. Senza permessi l'app vede i dispositivi USB e le loro
 * interfacce (classe, sottoclasse, protocollo, endpoint): basta per capire se è una scheda audio, di che versione (UAC 1/2/3)
 * e se registra e/o suona. Se una scheda audio è collegata ma fra i dispositivi audio di Android non c'è nessuna scheda
 * USB, il problema è prima dell'app: corrente, modalità della scheda, impostazione di Android. Kotlin puro: UsbAudioCheckTest.
 */
data class UsbIface(val cls: Int, val subclass: Int, val protocol: Int, val inEndpoints: Int, val outEndpoints: Int)

data class UsbInfo(val name: String, val vendorId: Int, val productId: Int, val ifaces: List<UsbIface>) {
    val key: String get() = "%04x:%04x".format(vendorId, productId)
}

enum class UsbProblem {
    NONE,
    /** Scheda audio USB collegata, ma Android non la registra come dispositivo audio. */
    NOT_REGISTERED,
    /** Il dispositivo USB ha solo interfacce del produttore: è in una modalità non «class compliant». */
    VENDOR_MODE,
    /** «Disattiva routing audio USB» è attivo nelle Opzioni sviluppatore. */
    ROUTING_DISABLED,
}

object UsbAudioCheck {
    private const val CLASS_AUDIO = 1
    private const val SUB_CONTROL = 1
    private const val SUB_STREAMING = 2
    private const val SUB_MIDI = 3
    private const val CLASS_VENDOR = 0xFF

    /** Scheda audio: ha un'interfaccia di streaming audio (le pedaliere MIDI hanno il controllo audio ma solo streaming MIDI). */
    fun isAudio(d: UsbInfo): Boolean = d.ifaces.any { it.cls == CLASS_AUDIO && it.subclass == SUB_STREAMING }

    /** Solo MIDI (pedaliere, tastiere): non è una scheda audio. */
    fun isMidiOnly(d: UsbInfo): Boolean = !isAudio(d) && d.ifaces.any { it.cls == CLASS_AUDIO && it.subclass == SUB_MIDI }

    /** Versione dell'USB Audio Class dal protocollo dell'interfaccia (0x00 = 1, 0x20 = 2, 0x30 = 3); 0 se non audio. */
    fun uacVersion(d: UsbInfo): Int {
        val p = d.ifaces.firstOrNull { it.cls == CLASS_AUDIO && it.subclass == SUB_CONTROL }?.protocol
            ?: d.ifaces.firstOrNull { it.cls == CLASS_AUDIO && it.subclass == SUB_STREAMING }?.protocol
            ?: return 0
        return when (p) { 0x20 -> 2; 0x30 -> 3; else -> 1 }
    }

    /** Ingresso (la scheda manda audio al telefono): endpoint IN su un'interfaccia di streaming. */
    fun hasCapture(d: UsbInfo): Boolean = d.ifaces.any { it.cls == CLASS_AUDIO && it.subclass == SUB_STREAMING && it.inEndpoints > 0 }

    fun hasPlayback(d: UsbInfo): Boolean = d.ifaces.any { it.cls == CLASS_AUDIO && it.subclass == SUB_STREAMING && it.outEndpoints > 0 }

    fun vendorOnly(d: UsbInfo): Boolean = !isAudio(d) && d.ifaces.isNotEmpty() && d.ifaces.all { it.cls == CLASS_VENDOR || it.cls == 0 }

    /** Riga per il rapporto di diagnosi. */
    fun describe(d: UsbInfo): String = buildString {
        append(d.name.ifBlank { "?" }).append(" [").append(d.key).append("] ")
        when {
            isAudio(d) -> {
                append("audio UAC").append(uacVersion(d))
                append(if (hasCapture(d)) ", ingresso" else ", senza ingresso")
                append(if (hasPlayback(d)) ", uscita" else ", senza uscita")
            }
            isMidiOnly(d) -> append("solo MIDI")
            vendorOnly(d) -> append("solo interfacce del produttore (non class compliant)")
            else -> append("non audio (classi ").append(d.ifaces.map { it.cls }.distinct().joinToString("/")).append(")")
        }
    }

    /**
     * Cosa segnalare. [usbAudioRegistered]: fra i dispositivi audio di Android c'è almeno una scheda USB (o dock).
     * [routingDisabled]: l'impostazione «Disattiva routing audio USB» (null = non leggibile).
     * Ritorna il problema e la scheda a cui si riferisce.
     */
    fun check(devices: List<UsbInfo>, usbAudioRegistered: Boolean, routingDisabled: Boolean?): Pair<UsbProblem, UsbInfo?> {
        if (usbAudioRegistered) return UsbProblem.NONE to null
        val audio = devices.firstOrNull { isAudio(it) }
        if (audio != null) return (if (routingDisabled == true) UsbProblem.ROUTING_DISABLED else UsbProblem.NOT_REGISTERED) to audio
        val vendor = devices.firstOrNull { vendorOnly(it) }
        if (vendor != null) return UsbProblem.VENDOR_MODE to vendor
        return UsbProblem.NONE to null
    }
}

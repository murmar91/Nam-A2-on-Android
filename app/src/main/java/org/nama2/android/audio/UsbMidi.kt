package org.nama2.android.audio

/**
 * Pacchetti USB-MIDI 1.0 → byte MIDI (§7z50). Ogni pacchetto è di 4 byte: il primo porta il cavo (la presa della scheda,
 * nibble alto) e il Code Index Number (nibble basso), che dice quanti dei 3 byte seguenti appartengono al messaggio. Le prese
 * non si distinguono: i messaggi arrivano tutti insieme, come da una porta MIDI di Android. Kotlin puro, testato in
 * `UsbMidiTest`.
 */
object UsbMidi {
    /** Byte validi per ogni Code Index Number. 0 e 1 sono riservati: si scartano, come i pacchetti di riempimento a zero. */
    private val SIZE = intArrayOf(0, 0, 2, 3, 3, 1, 2, 3, 3, 3, 3, 3, 2, 2, 3, 1)

    /**
     * Converte i primi [length] byte di [packets] (solo pacchetti interi: un avanzo sotto i 4 byte si scarta) e scrive i
     * byte MIDI in [out], al più `out.size`. Restituisce quanti byte ha scritto: ne bastano 3 ogni 4 ricevuti.
     */
    fun toBytes(packets: ByteArray, length: Int, out: ByteArray): Int {
        var n = 0
        var i = 0
        val last = length.coerceAtMost(packets.size) - 4
        while (i <= last) {
            val size = SIZE[packets[i].toInt() and 0x0F]
            for (k in 1..size) if (n < out.size) out[n++] = packets[i + k]
            i += 4
        }
        return n
    }
}

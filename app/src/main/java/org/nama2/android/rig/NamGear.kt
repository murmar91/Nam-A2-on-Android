package org.nama2.android.rig

/**
 * Cosa dice il file .nam di se stesso: il campo «gear_type» dei metadati.
 * «amp_cab» = testata con cassa inclusa (la IR non serve), «amp» = solo testata (serve la IR).
 * Se il campo manca (o il file è enorme) non si decide nulla. Funzione pura: provata nei test.
 * Due profili di mattfig si dichiarano al contrario: per loro vale [CORRECTED] (§7z53).
 */
object NamGear {
    private const val MAX_BYTES = 16 * 1024 * 1024
    private val GEAR = Regex("\"gear_type\"\\s*:\\s*\"([^\"]*)\"")
    private val T3K_ID = Regex("\"t3k_id\"\\s*:\\s*\"?(\\d+)")

    /**
     * File col «gear_type» sbagliato, riconosciuti dall'id TONE3000: lo spettro dice il contrario (una cassa toglie 15-40 dB
     * sopra gli 8 kHz). «RMonster MG DI» si dice con cassa ed è una testata; «Stealth Ch2 MG 412-2» si dice testata e ha la cassa.
     */
    private val CORRECTED = mapOf("427152" to "amp", "581486" to "amp_cab")

    fun gearType(bytes: ByteArray): String? {
        if (bytes.size > MAX_BYTES) return null
        val text = String(bytes, Charsets.ISO_8859_1)
        T3K_ID.find(text)?.let { CORRECTED[it.groupValues[1]] }?.let { return it }
        return GEAR.find(text)?.groupValues?.get(1)?.trim()?.lowercase()
    }

    /** Il profilo ha già la cassa: lo dice il file («amp_cab»), non il nome. */
    fun hasCab(bytes: ByteArray): Boolean = gearType(bytes) == "amp_cab"
}

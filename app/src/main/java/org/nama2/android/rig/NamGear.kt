package org.nama2.android.rig

/**
 * Cosa dice il file .nam di se stesso: il campo «gear_type» dei metadati.
 * «amp_cab» = testata con cassa inclusa (la IR non serve), «amp» = solo testata (serve la IR).
 * Se il campo manca (o il file è enorme) non si decide nulla. Funzione pura: provata nei test.
 */
object NamGear {
    private const val MAX_BYTES = 16 * 1024 * 1024
    private val GEAR = Regex("\"gear_type\"\\s*:\\s*\"([^\"]*)\"")

    fun gearType(bytes: ByteArray): String? {
        if (bytes.size > MAX_BYTES) return null
        return GEAR.find(String(bytes, Charsets.ISO_8859_1))?.groupValues?.get(1)?.trim()?.lowercase()
    }

    /** Il profilo ha già la cassa: lo dice il file («amp_cab»), non il nome. */
    fun hasCab(bytes: ByteArray): Boolean = gearType(bytes) == "amp_cab"
}

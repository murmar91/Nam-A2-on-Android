package org.nama2.android.tuner

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * WAV mono a 32 bit float (formato 3): conserva l'ingresso esattamente com'era, anche a livelli molto bassi
 * (a 16 bit una chitarra a −60 dB perderebbe metà della risoluzione). [comment] finisce nel chunk LIST/INFO (ICMT).
 */
object WavWriter {
    fun float32(samples: FloatArray, sampleRate: Int, comment: String? = null): ByteArray {
        val text = comment?.toByteArray(Charsets.UTF_8)
        // ICMT: testo + terminatore, poi riempimento a lunghezza pari
        val icmtSize = if (text != null) text.size + 1 else 0
        val icmtPadded = icmtSize + (icmtSize and 1)
        val listSize = if (text != null) 4 + 8 + icmtPadded else 0 // "INFO" + intestazione ICMT + testo
        val dataSize = samples.size * 4
        val riffSize = 4 + (8 + 16) + (8 + 4) + (if (text != null) 8 + listSize else 0) + (8 + dataSize)
        val b = ByteBuffer.allocate(8 + riffSize).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray(Charsets.US_ASCII)).putInt(riffSize).put("WAVE".toByteArray(Charsets.US_ASCII))
        b.put("fmt ".toByteArray(Charsets.US_ASCII)).putInt(16)
            .putShort(3).putShort(1).putInt(sampleRate).putInt(sampleRate * 4).putShort(4).putShort(32)
        b.put("fact".toByteArray(Charsets.US_ASCII)).putInt(4).putInt(samples.size)
        if (text != null) {
            b.put("LIST".toByteArray(Charsets.US_ASCII)).putInt(listSize).put("INFO".toByteArray(Charsets.US_ASCII))
            b.put("ICMT".toByteArray(Charsets.US_ASCII)).putInt(icmtSize).put(text).put(0)
            if (icmtSize and 1 == 1) b.put(0)
        }
        b.put("data".toByteArray(Charsets.US_ASCII)).putInt(dataSize)
        for (v in samples) b.putFloat(v)
        return b.array()
    }
}

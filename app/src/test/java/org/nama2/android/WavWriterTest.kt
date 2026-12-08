package org.nama2.android

import org.nama2.android.tuner.WavWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** WAV della registrazione di diagnosi dell'accordatore: intestazione, commento, campioni identici. */
class WavWriterTest {
    private fun tag(b: ByteArray, at: Int) = String(b, at, 4, Charsets.US_ASCII)

    @Test
    fun headerAndSamples() {
        val x = FloatArray(1001) { (it - 500) / 500f * 0.001f }
        for (comment in listOf(null, "abc", "abcd")) { // commento assente, di lunghezza dispari e pari
            val b = WavWriter.float32(x, 48000, comment)
            val bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
            assertEquals("RIFF", tag(b, 0))
            assertEquals(b.size - 8, bb.getInt(4))
            assertEquals("WAVE", tag(b, 8))
            assertEquals("fmt ", tag(b, 12))
            assertEquals(3, bb.getShort(20).toInt()) // IEEE float
            assertEquals(1, bb.getShort(22).toInt())
            assertEquals(48000, bb.getInt(24))
            assertEquals(32, bb.getShort(34).toInt())
            // scorre i chunk fino a "data"
            var p = 12
            var data = -1
            var icmt: String? = null
            while (p + 8 <= b.size) {
                val id = tag(b, p)
                val size = bb.getInt(p + 4)
                if (id == "data") { data = p + 8; assertEquals(x.size * 4, size); break }
                if (id == "LIST") icmt = String(b, p + 8 + 4 + 8, bb.getInt(p + 8 + 4 + 4) - 1, Charsets.UTF_8)
                p += 8 + size + (size and 1)
            }
            assertTrue("chunk data trovato", data > 0)
            assertEquals(comment, icmt)
            for (i in x.indices) assertEquals(x[i], bb.getFloat(data + 4 * i), 0f)
        }
    }
}

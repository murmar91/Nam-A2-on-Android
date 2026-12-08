package org.nama2.android

import org.nama2.android.tone.ModelDownload
import org.nama2.android.tone.ModelImportException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Import dei modelli scaricati da TONE3000: nomi, .nam singolo, zip, contenuti non validi. */
class ModelDownloadTest {

    private val nam = """{"version":"0.5.4","architecture":"WaveNet","config":{},"weights":[0.1,0.2]}""".toByteArray()

    private fun zip(vararg entries: Pair<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            for ((n, b) in entries) { z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() }
        }
        return out.toByteArray()
    }

    private fun rejected(block: () -> Unit): String =
        try { block(); fail("doveva essere rifiutato"); "" } catch (e: ModelImportException) { e.message ?: "" }

    @Test
    fun fileNameFromHeadersAndUrl() {
        assertEquals("Marshall JCM.nam", ModelDownload.fileName("attachment; filename=\"Marshall JCM.nam\"", "https://x/y"))
        assertEquals("Fender è.nam", ModelDownload.fileName("attachment; filename*=UTF-8''Fender%20%C3%A8.nam", "https://x/y"))
        assertEquals("amp.nam", ModelDownload.fileName(null, "https://cdn.example.com/files/amp.nam?token=abc#x"))
        assertEquals("Mesa 1.nam", ModelDownload.fileName("", "https://cdn.example.com/Mesa%201.nam"))
        assertEquals("modello.nam", ModelDownload.fileName(null, "https://cdn.example.com/"))
    }

    @Test
    fun safeNameBlocksPathsAndAddsExtension() {
        assertEquals("passwd.nam", ModelDownload.safeName("../../etc/passwd"))
        assertEquals("a_b.nam", ModelDownload.safeName("a:b"))
        assertEquals("rig.nam", ModelDownload.safeName(".rig"))
        assertEquals("x.NAM", ModelDownload.safeName("x.NAM"))
        assertEquals("King Of Tone.nam", ModelDownload.safeName("King Of Tone.pnam"))
        assertTrue(ModelDownload.safeName("a".repeat(300)).length <= 84)
    }

    @Test
    fun singleNamFile() {
        val r = ModelDownload.extract(nam, "Amp.nam")
        assertEquals(1, r.size)
        assertEquals("Amp.nam", r[0].name)
        assertEquals(nam.size, r[0].bytes.size)
    }

    @Test
    fun namWithBomAndLeadingSpace() {
        val b = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte(), ' '.code.toByte(), '\n'.code.toByte()) + nam
        assertEquals(1, ModelDownload.extract(b, "x").size)
    }

    @Test
    fun zipWithSeveralModelsKeepsOnlyNamSorted() {
        val z = zip("Pack/b clean.nam" to nam, "readme.txt" to "ciao".toByteArray(), "Pack/a crunch.nam" to nam, "Pack/" to ByteArray(0))
        val r = ModelDownload.extract(z, "pack.zip")
        assertEquals(listOf("a crunch.nam", "b clean.nam"), r.map { it.name })
    }

    @Test
    fun zipWithoutNamIsRejected() {
        val m = rejected { ModelDownload.extract(zip("a.txt" to "x".toByteArray()), "p.zip") }
        // nei test sul PC T.s restituisce il nome della risorsa, quindi il confronto non dipende dalla lingua
        assertTrue(m.contains("archive_contains_no_nam_files"))
    }

    @Test
    fun invalidContentIsRejected() {
        assertTrue(rejected { ModelDownload.extract("<html>login</html>".toByteArray(), "x.nam") }.contains("downloaded_file_not_nam_model"))
        assertTrue(rejected { ModelDownload.extract(ByteArray(0), "x.nam") }.contains("downloaded_file_empty"))
    }

    @Test
    fun onlyHttpsIsFetched() {
        assertTrue(rejected { ModelDownload.fetch("http://example.com/a.nam", null, { null }, null) }.contains("https"))
        assertTrue(rejected { ModelDownload.fetch("file:///etc/passwd", null, { null }, null) }.contains("https"))
    }

    @Test
    fun redirectsOnlyToHttpsAndCookiesStayWithTheirHost() {
        val page = "https://www.tone3000.com/tones/123"
        assertEquals("https://cdn.example.com/a.nam?sig=1", ModelDownload.redirectTarget(page, "https://cdn.example.com/a.nam?sig=1"))
        assertEquals("https://www.tone3000.com/files/a.nam", ModelDownload.redirectTarget(page, "/files/a.nam")) // relativo
        assertEquals(null, ModelDownload.redirectTarget(page, "http://cdn.example.com/a.nam"))                 // niente http
        assertEquals(null, ModelDownload.redirectTarget(page, "intent://x"))
        assertEquals(null, ModelDownload.redirectTarget(page, null))
        assertEquals(null, ModelDownload.redirectTarget(page, "  "))
        assertTrue(ModelDownload.sameHost(page, "https://WWW.tone3000.com/x"))
        assertTrue(!ModelDownload.sameHost(page, "https://cdn.example.com/x"))
        assertTrue(!ModelDownload.sameHost(page, "https://tone3000.com.evil.example/x"))
    }

    @Test
    fun wavDownloadIsAnIrNotAModel() {
        val wav = "RIFF".toByteArray() + byteArrayOf(36, 0, 0, 0) + "WAVEfmt ".toByteArray() + ByteArray(40)
        val f = ModelDownload.extract(wav, "Cab 4x12.wav")
        assertEquals(1, f.size)
        assertTrue(f[0].ir)
    }

    @Test
    fun profileNameDropsExtensions() {
        assertEquals("Fender Bassman 59", ModelDownload.profileName("Fender Bassman 59.zip"))
        assertEquals("amp", ModelDownload.profileName("amp.zip.nam"))
        assertEquals("profilo", ModelDownload.profileName(".zip"))
    }

    @Test
    fun zipKeepsNamAndWavButSkipsJunk() {
        val wav = "RIFF....WAVEfmt ".toByteArray(Charsets.ISO_8859_1)
        val z = zip("P/b.nam" to nam, "P/a.nam" to nam, "P/cab 4x12.wav" to wav, "__MACOSX/P/._a.nam" to nam, "P/.hidden.nam" to nam, "P/readme.txt" to "x".toByteArray())
        val r = ModelDownload.extract(z, "P.zip")
        assertEquals(listOf("a.nam", "b.nam", "cab 4x12.wav"), r.map { it.name })
        assertEquals(listOf(false, false, true), r.map { it.ir })
    }
}

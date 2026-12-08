package org.nama2.android.tone

import java.io.ByteArrayInputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URLDecoder
import java.util.zip.ZipInputStream
import org.nama2.android.R
import org.nama2.android.T

/** Errore con un messaggio già pronto da mostrare all'utente. */
class ModelImportException(message: String) : Exception(message)

/** Un modello .nam pronto da caricare. */
class NamFile(val name: String, val bytes: ByteArray, val ir: Boolean = false)


/**
 * Logica pura (nessuna dipendenza Android) per importare modelli scaricati dal browser integrato:
 * nome del file, scarico https con i cookie della sessione, riconoscimento .nam / .zip.
 */
object ModelDownload {
    const val START_URL = "https://www.tone3000.com/"
    /** Ricerca già filtrata sui modelli NAM / sulle IR (pulsanti TONE3000 della pagina Amp). */
    const val NAM_URL = "https://www.tone3000.com/search?format=nam"
    const val IR_URL = "https://www.tone3000.com/search?format=ir"

    /** Limite di un modello (come per il caricamento da file). */
    const val MAX_BYTES = 64 * 1024 * 1024

    private const val MAX_ZIP_TOTAL = 160L * 1024 * 1024
    private const val MAX_ZIP_ENTRIES = 2000

    /** Nome sicuro: solo lettere, cifre e . _ ( ) - ; niente percorsi; estensione .nam. */
    fun safeName(raw: String?): String {
        var n = (raw ?: "").substringAfterLast('/').substringAfterLast('\\').trim()
        n = n.map { if (it.isLetterOrDigit() || it in "._()- ") it else '_' }.joinToString("").trim().trimStart('.')
        if (n.length > 80) n = n.take(80)
        if (n.isEmpty()) n = "modello"
        // un .pnam (NAM parametrico) è JSON come un .nam e il motore lo riconosce dal contenuto: si conserva come .nam
        if (n.endsWith(".pnam", ignoreCase = true)) n = n.dropLast(5) + ".nam"
        if (!n.endsWith(".nam", ignoreCase = true)) n += ".nam"
        return n
    }

    /** Nome della cartella di un profilo: il nome dello zip (o del file) senza estensioni. */
    fun profileName(raw: String?): String {
        var n = (raw ?: "").substringAfterLast('/').substringAfterLast('\\').trim()
        while (true) {
            val low = n.lowercase()
            val ext = listOf(".zip", ".pnam", ".nam", ".wav").firstOrNull { low.endsWith(it) } ?: break
            n = n.dropLast(ext.length).trimEnd()
        }
        return n.ifEmpty { "profilo" }
    }

    /** Nome sicuro di una IR: come [safeName] ma con estensione .wav. */
    fun safeIrName(raw: String?): String {
        val n = safeName(raw).removeSuffix(".nam").removeSuffix(".NAM")
        return if (n.endsWith(".wav", ignoreCase = true)) n else "$n.wav"
    }

    /** Nome del file da Content-Disposition (filename* e filename) oppure dall'ultimo pezzo dell'URL. */
    fun fileName(contentDisposition: String?, url: String?): String {
        val cd = contentDisposition.orEmpty()
        val star = Regex("""filename\*\s*=\s*[^']*'[^']*'([^;]+)""", RegexOption.IGNORE_CASE).find(cd)?.groupValues?.get(1)
        val plain = Regex("""filename\s*=\s*"?([^";]+)"?""", RegexOption.IGNORE_CASE).find(cd)?.groupValues?.get(1)
        val raw = star?.let { decode(it.trim()) } ?: plain?.trim()
            ?: url?.substringBefore('#')?.substringBefore('?')?.substringAfterLast('/')?.let { decode(it) }
        return safeName(raw)
    }

    private fun decode(s: String): String = runCatching { URLDecoder.decode(s.replace("+", "%2B"), "UTF-8") }.getOrDefault(s)

    private fun isZip(b: ByteArray) = b.size > 4 && b[0] == 'P'.code.toByte() && b[1] == 'K'.code.toByte() && b[2].toInt() == 3 && b[3].toInt() == 4

    private fun isWav(b: ByteArray) = b.size > 12 && String(b, 0, 4, Charsets.ISO_8859_1) == "RIFF" && String(b, 8, 4, Charsets.ISO_8859_1) == "WAVE"

    /** Un file .nam è JSON: il primo carattere utile è "{". */
    private fun isJson(b: ByteArray): Boolean {
        var i = 0
        if (b.size >= 3 && b[0] == 0xEF.toByte() && b[1] == 0xBB.toByte() && b[2] == 0xBF.toByte()) i = 3
        while (i < b.size && (b[i] == ' '.code.toByte() || b[i] == '\n'.code.toByte() || b[i] == '\r'.code.toByte() || b[i] == '\t'.code.toByte())) i++
        return i < b.size && b[i] == '{'.code.toByte()
    }

    /**
     * Dal contenuto scaricato ai modelli .nam: un file singolo, oppure tutti i .nam di uno zip
     * (ordinati per nome). Lancia [ModelImportException] se non c'è nulla di valido.
     */
    fun extract(bytes: ByteArray, name: String): List<NamFile> {
        if (bytes.isEmpty()) throw ModelImportException(T.s(R.string.downloaded_file_empty))
        if (isZip(bytes)) {
            val out = ArrayList<NamFile>()
            var total = 0L
            var entries = 0
            try {
                ZipInputStream(ByteArrayInputStream(bytes)).use { zin ->
                    while (true) {
                        val e = zin.nextEntry ?: break
                        if (++entries > MAX_ZIP_ENTRIES) throw ModelImportException(T.s(R.string.archive_with_too_many_files))
                        val isNam = e.name.endsWith(".nam", ignoreCase = true) || e.name.endsWith(".pnam", ignoreCase = true)
                        val isIr = e.name.endsWith(".wav", ignoreCase = true)
                        if (e.isDirectory || e.name.substringAfterLast('/').startsWith(".") || e.name.startsWith("__MACOSX") || !(isNam || isIr)) continue
                        val buf = java.io.ByteArrayOutputStream()
                        val chunk = ByteArray(64 * 1024)
                        while (true) {
                            val n = zin.read(chunk)
                            if (n < 0) break
                            buf.write(chunk, 0, n)
                            total += n
                            if (buf.size() > MAX_BYTES || total > MAX_ZIP_TOTAL) throw ModelImportException(T.s(R.string.archive_too_large))
                        }
                        if (isNam) out += NamFile(safeName(e.name), buf.toByteArray())
                        else out += NamFile(safeIrName(e.name), buf.toByteArray(), ir = true)
                    }
                }
            } catch (e: IOException) {
                throw ModelImportException(T.s(R.string.unreadable_zip_archive))
            }
            if (out.isEmpty()) throw ModelImportException(T.s(R.string.archive_contains_no_nam_files))
            return out.sortedWith(compareBy<NamFile> { it.ir }.thenBy { it.name.lowercase() })
        }
        if (isWav(bytes)) {
            // una IR (cabinet) scaricata dallo stesso sito: si salva nella libreria delle IR
            if (bytes.size > MAX_BYTES) throw ModelImportException(T.s(R.string.file_too_large_be_ir))
            return listOf(NamFile(name, bytes, ir = true))
        }
        if (bytes.size > MAX_BYTES) throw ModelImportException(T.s(R.string.file_too_large_be_nam))
        if (!isJson(bytes)) throw ModelImportException(T.s(R.string.downloaded_file_not_nam_model))
        return listOf(NamFile(safeName(name), bytes))
    }

    private const val MAX_REDIRECTS = 5

    /** Destinazione di un reindirizzamento (anche relativa), solo https; null = da rifiutare. */
    fun redirectTarget(current: String, location: String?): String? {
        if (location.isNullOrBlank()) return null
        val next = runCatching { java.net.URI(current).resolve(location.trim()) }.getOrNull() ?: return null
        if (next.scheme?.lowercase() != "https" || next.host.isNullOrEmpty()) return null
        return next.toString()
    }

    fun sameHost(a: String, b: String): Boolean =
        runCatching { java.net.URI(a).host.equals(java.net.URI(b).host, ignoreCase = true) }.getOrDefault(false)

    /**
     * Scarica [url] (solo https) con la stessa sessione del browser integrato. I reindirizzamenti si seguono a mano:
     * a ogni passo i cookie sono quelli che il browser manderebbe a QUELL'indirizzo ([cookieFor], regole di dominio
     * del browser) e il [referer] resta sullo stesso host. Prima la connessione rimandava gli stessi cookie del sito
     * anche agli host di destinazione (CDN o altri siti). Rispetta il limite di dimensione.
     */
    fun fetch(url: String, userAgent: String?, cookieFor: (String) -> String?, referer: String?): ByteArray {
        if (!url.startsWith("https://", ignoreCase = true)) throw ModelImportException(T.s(R.string.unsafe_download_https_required))
        var current = url
        for (hop in 0..MAX_REDIRECTS) {
            val c = java.net.URI(current).toURL().openConnection() as HttpURLConnection
            try {
                c.connectTimeout = 15_000
                c.readTimeout = 30_000
                c.instanceFollowRedirects = false
                userAgent?.let { c.setRequestProperty("User-Agent", it) }
                runCatching { cookieFor(current) }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { c.setRequestProperty("Cookie", it) }
                if (!referer.isNullOrEmpty() && sameHost(referer, current)) c.setRequestProperty("Referer", referer)
                val code = c.responseCode
                if (code in 300..399 && code != 304) {
                    current = redirectTarget(current, c.getHeaderField("Location"))
                        ?: throw ModelImportException(T.s(R.string.unsafe_download_site_redirects_non))
                    continue
                }
                if (code == 401 || code == 403) throw ModelImportException(T.s(R.string.site_refused_download_try_again))
                if (code !in 200..299) throw ModelImportException(T.s(R.string.download_failed_http_0, code))
                if (c.contentLengthLong > MAX_ZIP_TOTAL) throw ModelImportException(T.s(R.string.file_too_large))
                val out = java.io.ByteArrayOutputStream()
                c.inputStream.use { ins ->
                    val chunk = ByteArray(64 * 1024)
                    while (true) {
                        val n = ins.read(chunk)
                        if (n < 0) break
                        out.write(chunk, 0, n)
                        if (out.size() > MAX_ZIP_TOTAL) throw ModelImportException(T.s(R.string.file_too_large))
                    }
                }
                return out.toByteArray()
            } catch (e: ModelImportException) {
                throw e
            } catch (e: IOException) {
                throw ModelImportException(T.s(R.string.connection_failed_0, e.message ?: T.s(R.string.network_error)))
            } finally {
                c.disconnect()
            }
        }
        throw ModelImportException(T.s(R.string.download_failed_too_many_redirects))
    }
}

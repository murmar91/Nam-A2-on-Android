package org.nama2.android.playalong

import android.content.Context
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.nama2.android.R
import org.nama2.android.T
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.stream.AudioTrackType
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfo
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Basi da YouTube per la versione open source: l'audio del video viene scaricato in un file e passa dal Player come un
 * brano importato (tonalità, velocità, forma d'onda, loop A-B, mix prima del master).
 *
 * Per ottenere l'indirizzo dello stream audio si usa NewPipeExtractor (GPLv3): è il motivo per cui questa copia del
 * progetto è GPLv3 e questa funzione non c'è nella versione per lo store. Il regolamento di YouTube non consente di
 * scaricarne i contenuti: da usare per materiale proprio (per esempio le registrazioni della propria band).
 */
object YouTubeAudio {

    class Saved(val id: String, val title: String, val bytes: Long)

    /** [file] null = errore, descritto in [error]. */
    class Fetched(val file: File?, val title: String, val error: String?)

    private const val UA = "Mozilla/5.0 (Windows NT 10.0; rv:128.0) Gecko/20100101 Firefox/128.0"
    private const val CHUNK = 1L shl 20 // 1 MiB a richiesta: YouTube rallenta gli scarichi in un colpo solo

    @Volatile private var ready = false

    private fun ensureInit() {
        if (ready) return
        synchronized(this) {
            if (!ready) { NewPipe.init(Http); ready = true }
        }
    }

    private fun savedDir(ctx: Context) = File(ctx.filesDir, "youtube")
    private fun cacheDir(ctx: Context) = File(ctx.cacheDir, "youtube")

    private fun audioFile(dir: File, id: String): File? =
        dir.listFiles { f -> f.isFile && f.name.startsWith("$id.") && !f.name.endsWith(".part") && !f.name.endsWith(".title") }
            ?.firstOrNull { it.length() > 0 }

    private fun titleFile(dir: File, id: String) = File(dir, "$id.title")

    private fun readTitle(dir: File, id: String): String =
        runCatching { titleFile(dir, id).readText().trim() }.getOrNull()?.takeIf { it.isNotEmpty() } ?: "YouTube $id"

    /** Basi salvate nell'app (con «Salva una copia»), le più recenti per prime. */
    fun saved(ctx: Context): List<Saved> {
        val dir = savedDir(ctx)
        val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".title") } ?: return emptyList()
        return files.sortedByDescending { it.lastModified() }.mapNotNull { t ->
            val id = t.name.removeSuffix(".title")
            if (!YouTubeAudioPick.isSafeId(id)) return@mapNotNull null
            val audio = audioFile(dir, id) ?: return@mapNotNull null
            Saved(id, readTitle(dir, id), audio.length())
        }
    }

    fun deleteSaved(ctx: Context, id: String) {
        if (!YouTubeAudioPick.isSafeId(id)) return
        val dir = savedDir(ctx)
        dir.listFiles { f -> f.name.startsWith("$id.") }?.forEach { it.delete() }
    }

    /**
     * Porta in un file l'audio del video [id]: se c'è già (salvato o in cache) non usa la rete. Con [save] il file va
     * nella memoria dell'app (resta finché non lo si elimina), altrimenti nella cache (si tiene solo l'ultimo).
     * Da chiamare su un thread di I/O; cancellabile; [onProgress] riceve 0..100.
     */
    suspend fun fetch(ctx: Context, id: String, save: Boolean, onProgress: (Int) -> Unit): Fetched {
        if (!YouTubeAudioPick.isSafeId(id)) return Fetched(null, "", T.s(R.string.youtube_link_not_valid))
        val saveDir = savedDir(ctx).also { it.mkdirs() }
        val tmpDir = cacheDir(ctx).also { it.mkdirs() }
        audioFile(saveDir, id)?.let { return Fetched(it, readTitle(saveDir, id), null) }
        audioFile(tmpDir, id)?.let { cached ->
            if (!save) return Fetched(cached, readTitle(tmpDir, id), null)
            // era solo in cache e ora la si vuole tenere
            val title = readTitle(tmpDir, id)
            val dest = File(saveDir, cached.name)
            if (cached.renameTo(dest)) {
                runCatching { titleFile(saveDir, id).writeText(title) }
                titleFile(tmpDir, id).delete()
                return Fetched(dest, title, null)
            }
        }
        try {
            ensureInit()
            val info = StreamInfo.getInfo(ServiceList.YouTube, "https://www.youtube.com/watch?v=$id")
            val streams = info.audioStreams
            val pick = YouTubeAudioPick.best(streams.mapIndexed { i, s ->
                YouTubeAudioPick.Candidate(
                    index = i,
                    bitrateKbps = s.averageBitrate,
                    suffix = s.format?.suffix?.lowercase(),
                    progressive = s.isUrl && s.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP,
                    original = s.audioTrackType == null || s.audioTrackType == AudioTrackType.ORIGINAL,
                )
            }) ?: return Fetched(null, "", T.s(R.string.youtube_no_audio_stream))
            val stream = streams[pick]
            val title = info.name?.takeIf { it.isNotBlank() } ?: "YouTube $id"
            val dir = if (save) saveDir else tmpDir
            if (!save) tmpDir.listFiles()?.forEach { it.delete() } // in cache solo l'ultimo
            val dest = File(dir, "$id.${stream.format?.suffix?.lowercase() ?: "m4a"}")
            val total = stream.itagItem?.contentLength?.takeIf { it > 0 } ?: YouTubeAudioPick.contentLength(stream.content) ?: -1L
            download(stream.content, total, dest, onProgress)
            runCatching { titleFile(dir, id).writeText(title) }
            return Fetched(dest, title, null)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: ContentNotAvailableException) {
            return Fetched(null, "", T.s(R.string.youtube_video_not_available))
        } catch (e: ReCaptchaException) {
            return Fetched(null, "", T.s(R.string.youtube_asks_verification))
        } catch (e: IOException) {
            return Fetched(null, "", T.s(R.string.youtube_network_error, e.message ?: e.javaClass.simpleName))
        } catch (e: Exception) {
            return Fetched(null, "", T.s(R.string.youtube_extractor_failed, e.javaClass.simpleName + (e.message?.let { ": " + it.take(120) } ?: "")))
        }
    }

    // ------------------------------------------------------------------------------------ scarico

    /** Scarica a pezzi da 1 MiB in `dest.part`, poi rinomina: un file a metà non viene mai scambiato per un brano. */
    private suspend fun download(url: String, total0: Long, dest: File, onProgress: (Int) -> Unit) {
        val part = File(dest.path + ".part")
        part.delete()
        var total = total0
        var pos = 0L
        var asQuery = true // prima il parametro range= nell'indirizzo (come fa NewPipe), poi l'intestazione Range
        try {
            part.outputStream().buffered().use { out ->
                while (total <= 0 || pos < total) {
                    currentCoroutineContext().ensureActive()
                    val end = YouTubeAudioPick.rangeEnd(pos, CHUNK, total)
                    val got = try {
                        getRange(url, pos, end, asQuery)
                    } catch (e: IOException) {
                        if (pos == 0L && asQuery) { asQuery = false; getRange(url, pos, end, false) } else throw e
                    }
                    if (got.isEmpty()) break
                    out.write(got)
                    pos += got.size
                    if (!asQuery && pos == got.size.toLong() && got.size > CHUNK) { total = pos; break } // risposta intera (Range ignorato)
                    if (total <= 0 && got.size < CHUNK) break
                    if (total > 0) onProgress((pos * 100 / total).toInt().coerceIn(0, 100))
                }
            }
            if (pos == 0L) throw IOException("0 byte")
            if (!part.renameTo(dest)) throw IOException("rename")
            onProgress(100)
        } finally {
            part.delete()
        }
    }

    private fun getRange(url: String, from: Long, to: Long, asQuery: Boolean): ByteArray {
        val full = if (asQuery) url + (if ('?' in url) "&" else "?") + "range=$from-$to" else url
        require(full.startsWith("https://")) { "solo https" }
        val c = URL(full).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15_000
            c.readTimeout = 30_000
            c.setRequestProperty("User-Agent", UA)
            c.setRequestProperty("Origin", "https://www.youtube.com")
            c.setRequestProperty("Referer", "https://www.youtube.com/")
            if (!asQuery) c.setRequestProperty("Range", "bytes=$from-$to")
            val code = c.responseCode
            if (code != 200 && code != 206) throw IOException("HTTP $code")
            return c.inputStream.use { it.readBytes() }
        } finally {
            c.disconnect()
        }
    }

    // ------------------------------------------------------------------------------------ rete di NewPipeExtractor

    /** Il downloader richiesto da NewPipeExtractor, con HttpURLConnection (nessuna libreria in più). */
    private object Http : Downloader() {
        override fun execute(request: Request): Response {
            val c = URL(request.url()).openConnection() as HttpURLConnection
            try {
                c.connectTimeout = 15_000
                c.readTimeout = 30_000
                c.instanceFollowRedirects = true
                c.requestMethod = request.httpMethod()
                c.setRequestProperty("User-Agent", UA)
                for ((k, values) in request.headers()) {
                    values.forEachIndexed { i, v -> if (i == 0) c.setRequestProperty(k, v) else c.addRequestProperty(k, v) }
                }
                val body = request.dataToSend()
                if (body != null) {
                    c.doOutput = true
                    c.setFixedLengthStreamingMode(body.size)
                    c.outputStream.use { it.write(body) }
                }
                val code = c.responseCode
                if (code == 429) throw ReCaptchaException("reCAPTCHA richiesto", request.url())
                val text = (if (code >= 400) c.errorStream else c.inputStream)?.use { it.readBytes().toString(Charsets.UTF_8) } ?: ""
                val headers = HashMap<String, List<String>>()
                for ((k, v) in c.headerFields) if (k != null) headers[k] = v
                return Response(code, c.responseMessage ?: "", headers, text, c.url.toString())
            } finally {
                c.disconnect()
            }
        }
    }
}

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

    class Saved(val id: String, val title: String, val bytes: Long, val hasVideo: Boolean)

    /** [file] null = errore, descritto in [error]. [video]: immagini (senza audio) se richieste e scaricate; [videoError] se no. */
    class Fetched(val file: File?, val title: String, val error: String?, val video: File? = null, val videoError: String? = null)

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

    private fun isData(f: File) = f.isFile && !f.name.endsWith(".part") && !f.name.endsWith(".title") && f.length() > 0

    /** L'audio ha nome `<id>.m4a`, le immagini `<id>_v.mp4`: due famiglie, mai confuse. */
    private fun audioFile(dir: File, id: String): File? = dir.listFiles { f -> isData(f) && f.name.startsWith("$id.") }?.firstOrNull()
    private fun videoFile(dir: File, id: String): File? = dir.listFiles { f -> isData(f) && f.name.startsWith("${id}_v.") }?.firstOrNull()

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
            val video = videoFile(dir, id)
            Saved(id, readTitle(dir, id), audio.length() + (video?.length() ?: 0L), video != null)
        }
    }

    fun deleteSaved(ctx: Context, id: String) {
        if (!YouTubeAudioPick.isSafeId(id)) return
        savedDir(ctx).listFiles { f -> f.name.startsWith("$id.") || f.name.startsWith("${id}_v.") }?.forEach { it.delete() }
    }

    /** Sposta nella memoria dell'app un file che era solo in cache (con il titolo). */
    private fun keep(file: File?, id: String, saveDir: File, tmpDir: File): File? {
        if (file == null || file.parentFile != tmpDir) return file
        val dest = File(saveDir, file.name)
        if (!file.renameTo(dest)) return file
        val title = titleFile(tmpDir, id)
        if (title.exists()) { runCatching { title.copyTo(titleFile(saveDir, id), overwrite = true) }; title.delete() }
        return dest
    }

    /**
     * Porta in file l'audio del video [id] e, con [withVideo], anche le sue immagini (stream senza audio, al massimo
     * 360p, da mostrare mute): ciò che c'è già (salvato o in cache) non usa la rete. Con [save] i file vanno nella
     * memoria dell'app (restano finché non si eliminano), altrimenti nella cache (si tiene solo l'ultimo video).
     * Le immagini sono facoltative: se non si scaricano l'audio resta valido ([Fetched.videoError]).
     * Da chiamare su un thread di I/O; cancellabile; [onProgress] riceve (fase 0 = audio, 1 = video; 0..100).
     */
    suspend fun fetch(ctx: Context, id: String, save: Boolean, withVideo: Boolean, onProgress: (phase: Int, pct: Int) -> Unit): Fetched {
        if (!YouTubeAudioPick.isSafeId(id)) return Fetched(null, "", T.s(R.string.youtube_link_not_valid))
        val saveDir = savedDir(ctx).also { it.mkdirs() }
        val tmpDir = cacheDir(ctx).also { it.mkdirs() }
        var audio = audioFile(saveDir, id) ?: audioFile(tmpDir, id)
        var video = if (withVideo) (videoFile(saveDir, id) ?: videoFile(tmpDir, id)) else null
        if (save) { audio = keep(audio, id, saveDir, tmpDir); video = keep(video, id, saveDir, tmpDir) }
        if (audio != null && (!withVideo || video != null)) {
            return Fetched(audio, readTitle(audio.parentFile ?: saveDir, id), null, video)
        }
        try {
            ensureInit()
            val info = StreamInfo.getInfo(ServiceList.YouTube, "https://www.youtube.com/watch?v=$id")
            val title = audio?.let { readTitle(it.parentFile ?: saveDir, id) } ?: info.name?.takeIf { it.isNotBlank() } ?: "YouTube $id"
            val dir = if (save) saveDir else tmpDir
            if (!save) tmpDir.listFiles()?.forEach { if (!it.name.startsWith(id)) it.delete() } // in cache solo l'ultimo
            if (audio == null) {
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
                val dest = File(dir, "$id.${stream.format?.suffix?.lowercase() ?: "m4a"}")
                val total = stream.itagItem?.contentLength?.takeIf { it > 0 } ?: YouTubeAudioPick.contentLength(stream.content) ?: -1L
                download(stream.content, total, dest) { onProgress(0, it) }
                audio = dest
            }
            runCatching { titleFile(dir, id).writeText(title) }
            var videoError: String? = null
            if (withVideo && video == null) {
                try {
                    val vs = info.videoOnlyStreams
                    val vpick = YouTubeAudioPick.bestVideo(vs.mapIndexed { i, s ->
                        YouTubeAudioPick.VideoCandidate(
                            index = i,
                            height = s.height,
                            suffix = s.format?.suffix?.lowercase(),
                            progressive = s.isUrl && s.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP,
                            videoOnly = s.isVideoOnly,
                        )
                    })
                    if (vpick == null) videoError = T.s(R.string.youtube_no_video_stream)
                    else {
                        val v = vs[vpick]
                        val dest = File(dir, "${id}_v.${v.format?.suffix?.lowercase() ?: "mp4"}")
                        val total = v.itagItem?.contentLength?.takeIf { it > 0 } ?: YouTubeAudioPick.contentLength(v.content) ?: -1L
                        download(v.content, total, dest) { onProgress(1, it) }
                        video = dest
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    videoError = T.s(R.string.youtube_video_failed, e.message ?: e.javaClass.simpleName)
                }
            }
            return Fetched(audio, title, null, video, videoError)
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

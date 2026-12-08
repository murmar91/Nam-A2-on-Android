package org.nama2.android.rec

import android.content.ContentValues
import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import android.provider.MediaStore
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import org.nama2.android.R
import org.nama2.android.T

/**
 * Unisce il video ripreso dalla camera (senza audio) e il suono AAC fatto dal motore in un solo MP4.
 * Il video NON viene ricodificato: i suoi campioni passano com'erano, quindi la qualità è quella della ripresa e
 * il lavoro dura pochi secondi. Il ritardo del suono è già dentro il file AAC (silenzio davanti o inizio tolto).
 */
object VideoMuxer {
    private const val BUFFER_BYTES = 16 * 1024 * 1024 // un fotogramma 4K intero (chiave) sta largo

    private fun findTrack(x: MediaExtractor, prefix: String): Int {
        for (i in 0 until x.trackCount) {
            val mime = x.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith(prefix)) return i
        }
        return -1
    }

    /** Rotazione (0, 90, 180, 270) con cui la camera ha ripreso: va ripetuta nel file finale. */
    private fun rotationOf(video: File): Int {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(video.absolutePath)
            r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
        } catch (e: Exception) {
            0
        } finally {
            runCatching { r.release() }
        }
    }

    /** [turns]: quarti di giro in senso orario da aggiungere alla rotazione della ripresa (solo l'orientamento del file). */
    fun mux(video: File, audio: File, out: File, turns: Int = 0, progress: (Float) -> Unit = {}) {
        val vx = MediaExtractor()
        val ax = MediaExtractor()
        val muxer = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var started = false
        try {
            vx.setDataSource(video.absolutePath)
            ax.setDataSource(audio.absolutePath)
            val vt = findTrack(vx, "video/")
            val at = findTrack(ax, "audio/")
            if (vt < 0) throw IOException(T.s(R.string.video_file_has_no_pictures))
            if (at < 0) throw IOException(T.s(R.string.sound_wasnt_prepared))
            vx.selectTrack(vt)
            ax.selectTrack(at)
            val rotation = VideoTurn.total(rotationOf(video), turns)
            if (rotation != 0) muxer.setOrientationHint(rotation)
            val duration = runCatching { vx.getTrackFormat(vt).getLong(MediaFormat.KEY_DURATION) }.getOrDefault(0L)
            val vOut = muxer.addTrack(vx.getTrackFormat(vt))
            val aOut = muxer.addTrack(ax.getTrackFormat(at))
            muxer.start()
            started = true

            val buf = ByteBuffer.allocateDirect(BUFFER_BYTES)
            val info = MediaCodec.BufferInfo()
            val v0 = vx.sampleTime.coerceAtLeast(0L) // il primo fotogramma è l'istante zero del video
            while (true) {
                val vTime = vx.sampleTime
                val aTime = ax.sampleTime
                if (vTime < 0 && aTime < 0) break
                // sempre il campione più vecchio dei due: il file esce intrecciato come un video normale
                val useVideo = aTime < 0 || (vTime >= 0 && vTime - v0 <= aTime)
                val ex = if (useVideo) vx else ax
                buf.clear()
                val n = ex.readSampleData(buf, 0)
                if (n < 0) { ex.advance(); continue }
                val t = if (useVideo) vTime - v0 else aTime
                val key = ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0
                info.set(0, n, t, if (key) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                muxer.writeSampleData(if (useVideo) vOut else aOut, buf, info)
                ex.advance()
                if (duration > 0) progress((t.toFloat() / duration).coerceIn(0f, 1f))
            }
        } finally {
            runCatching { vx.release() }
            runCatching { ax.release() }
            if (started) runCatching { muxer.stop() }
            runCatching { muxer.release() }
        }
        progress(1f)
    }
}

/** Salvataggio del video finito nella raccolta Film del telefono (si vede nella Galleria), senza permessi. */
object VideoStore {
    const val FOLDER = "Movies/NamA2OnAndroid"

    /** Copia [file] in Film/NamA2OnAndroid come [displayName] (con .mp4). Restituisce l'indirizzo, o null se non riesce. */
    fun saveToMovies(context: Context, file: File, displayName: String): Uri? {
        val resolver = context.contentResolver
        val name = if (displayName.endsWith(".mp4")) displayName else "$displayName.mp4"
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, name)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, FOLDER)
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: return null
        return try {
            resolver.openOutputStream(uri)?.use { o -> file.inputStream().use { it.copyTo(o, 1 shl 16) } } ?: throw IOException(T.s(R.string.file_cant_be_opened))
            values.clear()
            values.put(MediaStore.Video.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            uri
        } catch (e: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            null
        }
    }
}

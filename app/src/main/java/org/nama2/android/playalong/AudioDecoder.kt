package org.nama2.android.playalong

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import org.nama2.android.R
import org.nama2.android.T

/**
 * Decodifica un file audio con i codec di sistema (MediaExtractor + MediaCodec): MP3, AAC/M4A, WAV,
 * FLAC, OGG Vorbis, Opus su tutti i dispositivi; altri formati (ALAC, AMR…) se il telefono li supporta.
 * Converte in PCM 16 bit stereo e lo consegna a blocchi; calcola intanto i picchi per la forma d'onda.
 */
class AudioDecoder(private val context: Context) {

    class Info(val mime: String, val sampleRate: Int, val channels: Int, val durationSec: Double?)

    interface Sink {
        /** Prima dei dati: frequenza e formato del flusso decodificato. */
        fun onStart(info: Info)
        /** PCM stereo interleaved; false = interrompi (es. durata massima superata). */
        fun onPcm(pcm: ShortArray, frames: Int): Boolean
        /** Picchi aggiornati (chiamato ogni ~0,5 s di audio decodificato e alla fine). */
        fun onPeaks(peaks: Waveform)
    }

    /** Ritorna "" se ok, altrimenti un messaggio d'errore per l'utente. Cancellabile (coroutine). */
    suspend fun decode(uri: Uri, sink: Sink): String {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(context, uri, null)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: return T.s(R.string.file_contains_no_audio)
            extractor.selectTrack(track)
            val inFormat = extractor.getTrackFormat(track)
            val mime = inFormat.getString(MediaFormat.KEY_MIME) ?: return T.s(R.string.file_contains_no_audio)
            val durationSec = if (inFormat.containsKey(MediaFormat.KEY_DURATION))
                inFormat.getLong(MediaFormat.KEY_DURATION) / 1e6 else null

            codec = try {
                MediaCodec.createDecoderByType(mime)
            } catch (e: Exception) {
                return T.s(R.string.format_not_supported_by_this, mime)
            }
            codec.configure(inFormat, null, null, 0)
            codec.start()

            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var started = false
            var rate = inFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = inFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var encoding = AudioFormat.ENCODING_PCM_16BIT

            val chunkFrames = 16384
            val chunk = ShortArray(chunkFrames * 2)
            var filled = 0
            var peaks: WaveformBuilder? = null
            var sinceUpdate = 0L
            var stopped = false

            fun flush(): Boolean {
                if (filled == 0) return true
                val ok = sink.onPcm(chunk, filled)
                filled = 0
                return ok
            }

            fun begin() {
                if (started) return
                started = true
                peaks = WaveformBuilder(rate, durationSec)
                sink.onStart(Info(mime, rate, channels, durationSec))
            }

            while (!outputDone && !stopped) {
                currentCoroutineContext().ensureActive()
                if (!inputDone) {
                    val idx = codec.dequeueInputBuffer(5_000)
                    if (idx >= 0) {
                        val buf = codec.getInputBuffer(idx) ?: throw IllegalStateException(T.s(R.string.input_buffer_missing))
                        val size = extractor.readSampleData(buf, 0)
                        if (size < 0) {
                            codec.queueInputBuffer(idx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(idx, 0, size, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val out = codec.dequeueOutputBuffer(info, 5_000)
                when {
                    out == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val f = codec.outputFormat
                        rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        encoding = if (f.containsKey(MediaFormat.KEY_PCM_ENCODING))
                            f.getInteger(MediaFormat.KEY_PCM_ENCODING) else AudioFormat.ENCODING_PCM_16BIT
                        begin()
                    }
                    out >= 0 -> {
                        begin()
                        val buf = codec.getOutputBuffer(out) ?: throw IllegalStateException(T.s(R.string.output_buffer_missing))
                        buf.position(info.offset)
                        buf.limit(info.offset + info.size)
                        buf.order(ByteOrder.LITTLE_ENDIAN)
                        val bytesPerSample = when (encoding) {
                            AudioFormat.ENCODING_PCM_8BIT -> 1
                            AudioFormat.ENCODING_PCM_FLOAT, AudioFormat.ENCODING_PCM_32BIT -> 4
                            AudioFormat.ENCODING_PCM_24BIT_PACKED -> 3
                            else -> 2
                        }
                        val ch = max(1, channels)
                        val frames = info.size / (bytesPerSample * ch)
                        for (i in 0 until frames) {
                            var l = 0f
                            var r = 0f
                            for (c in 0 until ch) {
                                val v = readSample(buf, encoding)
                                if (c == 0) l = v else if (c == 1) r = v
                            }
                            if (ch == 1) r = l
                            chunk[2 * filled] = toShort(l)
                            chunk[2 * filled + 1] = toShort(r)
                            peaks!!.add(l, r)
                            if (++filled == chunkFrames && !flush()) { stopped = true; break }
                        }
                        codec.releaseOutputBuffer(out, false)
                        sinceUpdate += frames
                        if (sinceUpdate >= rate / 2) {
                            sinceUpdate = 0
                            peaks?.let { sink.onPeaks(it.snapshot()) }
                        }
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                    }
                }
            }
            if (!stopped) flush()
            if (!started) return T.s(R.string.no_audio_decoded)
            peaks?.let { sink.onPeaks(it.snapshot()) }
            return if (stopped) T.s(R.string.track_too_long_first_20) else ""
        } catch (e: CancellationException) {
            throw e // nuovo brano scelto: non è un errore (CancellationException è anche una IllegalStateException)
        } catch (e: SecurityException) {
            // permesso sul file perso (file spostato, app di origine aggiornata o disinstallata): prima l'app si chiudeva
            // a ogni avvio, perché il brano salvato si riapre da solo
            return T.s(R.string.track_no_longer_accessible_open)
        } catch (e: IllegalArgumentException) {
            return T.s(R.string.unreadable_file)
        } catch (e: java.io.IOException) {
            return T.s(R.string.cant_open_file)
        } catch (e: IllegalStateException) {
            return T.s(R.string.audio_decoder_error)
        } catch (e: RuntimeException) {
            return T.s(R.string.error_while_reading_track)
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            extractor.release()
        }
    }

    private fun readSample(buf: java.nio.ByteBuffer, encoding: Int): Float = when (encoding) {
        AudioFormat.ENCODING_PCM_FLOAT -> buf.getFloat()
        AudioFormat.ENCODING_PCM_8BIT -> ((buf.get().toInt() and 0xFF) - 128) / 128f
        AudioFormat.ENCODING_PCM_24BIT_PACKED -> {
            val b0 = buf.get().toInt() and 0xFF
            val b1 = buf.get().toInt() and 0xFF
            val b2 = buf.get().toInt()
            ((b2 shl 16) or (b1 shl 8) or b0) / 8388608f
        }
        AudioFormat.ENCODING_PCM_32BIT -> buf.getInt() / 2147483648f
        else -> buf.getShort() / 32768f
    }

    private fun toShort(v: Float): Short = (v * 32767f).roundToInt().coerceIn(-32768, 32767).toShort()
}

/**
 * Forma d'onda: picco (0..1) e valore efficace (RMS) ogni [bucketSec] secondi. La scala del disegno ([levels]) si calcola
 * una volta sul brano intero: livello tipico delle parti forti e delle parti piano (DECISIONI §7z37).
 */
class Waveform(val peaks: FloatArray, val count: Int, val bucketSec: Double, val rms: FloatArray = FloatArray(0)) {
    val durationSec: Double get() = count * bucketSec

    /** Picco massimo nell'intervallo di tempo [t0, t1). */
    fun peak(t0: Double, t1: Double): Float {
        if (count == 0) return 0f
        val a = (t0 / bucketSec).toInt().coerceIn(0, count - 1)
        val b = (t1 / bucketSec).toInt().coerceIn(a + 1, count)
        var m = 0f
        for (i in a until b) if (peaks[i] > m) m = peaks[i]
        return m
    }

    /** Valore efficace nell'intervallo [t0, t1) (media dell'energia dei blocchi). Senza RMS: il picco. */
    fun rms(t0: Double, t1: Double): Float {
        if (count == 0) return 0f
        if (rms.size < count) return peak(t0, t1)
        val a = (t0 / bucketSec).toInt().coerceIn(0, count - 1)
        val b = (t1 / bucketSec).toInt().coerceIn(a + 1, count)
        var e = 0.0
        for (i in a until b) e += rms[i].toDouble() * rms[i]
        return kotlin.math.sqrt(e / (b - a)).toFloat()
    }

    /** Scala del disegno, calcolata una volta per istantanea. */
    val levels: WaveLevels by lazy { WaveLevels.of(if (rms.size >= count) rms else peaks, count) }

    companion object {
        val EMPTY = Waveform(FloatArray(0), 0, 0.01)
    }
}

/**
 * Scala in dB della forma d'onda, calcolata prima sul brano intero: il livello tipico delle parti forti ([hiDb], 95°
 * percentile del valore efficace) arriva al 75 % dell'altezza, lasciando spazio sopra; il fondo ([loDb]) dipende dalle parti
 * piano del brano (5° percentile, fra 24 e 48 dB sotto). Così un brano masterizzato forte non diventa una striscia piatta
 * che sembra tagliata, e uno registrato piano si vede lo stesso.
 */
class WaveLevels(val loDb: Float, val hiDb: Float) {
    /** Altezza (0..1 della mezza altezza) di un'ampiezza lineare. */
    fun height(v: Float): Float {
        if (v <= 1e-6f) return 0f
        val db = 20f * kotlin.math.log10(v)
        return ((db - loDb) / (hiDb - loDb) * TYPICAL).coerceIn(0f, 1f)
    }

    companion object {
        const val TYPICAL = 0.75f
        val DEFAULT = WaveLevels(-42f, -12f)

        /** Dai valori efficaci dei blocchi (lineari): istogramma in dB da −100 a 0, mezzo dB per classe. */
        fun of(values: FloatArray, count: Int): WaveLevels {
            val hist = IntArray(200)
            var n = 0
            for (i in 0 until min(count, values.size)) {
                val v = values[i]
                if (v < 1e-5f) continue // silenzio digitale: non conta
                val db = 20f * kotlin.math.log10(v)
                hist[((db + 100f) * 2f).toInt().coerceIn(0, 199)]++
                n++
            }
            if (n < 50) return DEFAULT
            fun percentile(p: Float): Float {
                val target = (n * p).toInt()
                var acc = 0
                for (k in 0 until 200) { acc += hist[k]; if (acc > target) return k / 2f - 100f + 0.25f }
                return 0f
            }
            val hi = percentile(0.95f).coerceIn(-60f, 0f)
            val lo = (percentile(0.05f) - 6f).coerceIn(hi - 48f, hi - 24f)
            return WaveLevels(lo, hi)
        }
    }
}

/** Accumula picco ed energia a blocchi di 10 ms. */
private class WaveformBuilder(private val rate: Int, durationSec: Double?) {
    private val bucketFrames = max(1, rate / 100)
    private var data = FloatArray(((durationSec ?: 300.0) * 100).toInt() + 16)
    private var energy = FloatArray(data.size)
    private var count = 0
    private var inBucket = 0
    private var cur = 0f
    private var sum = 0.0

    fun add(l: Float, r: Float) {
        val v = max(abs(l), abs(r))
        if (v > cur) cur = v
        sum += 0.5 * (l.toDouble() * l + r.toDouble() * r)
        if (++inBucket == bucketFrames) {
            if (count == data.size) { data = data.copyOf(data.size * 2); energy = energy.copyOf(data.size) }
            data[count] = cur
            energy[count] = kotlin.math.sqrt(sum / bucketFrames).toFloat()
            count++
            cur = 0f
            sum = 0.0
            inBucket = 0
        }
    }

    fun snapshot() = Waveform(data.copyOf(count), count, bucketFrames.toDouble() / rate, energy.copyOf(count))
}

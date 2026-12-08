package org.nama2.android.rec

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.nama2.android.R
import org.nama2.android.T

/**
 * Da WAV (float 32 bit, come lo scrive l'esportazione) a M4A AAC-LC con il codificatore di Android: nessuna libreria
 * in più, nessuna licenza da aggiungere. 256 kbit/s in stereo, 160 in mono.
 */
object M4aEncoder {
    private class Wav(val channels: Int, val rate: Int, val dataOffset: Long, val dataBytes: Long, val isFloat: Boolean, val bits: Int)

    private fun parse(f: File): Wav {
        FileInputStream(f).use { s ->
            val head = ByteArray(12)
            if (s.read(head) != 12 || String(head, 0, 4, Charsets.US_ASCII) != "RIFF") throw IOException(T.s(R.string.invalid_wav))
            var pos = 12L
            var ch = 0; var rate = 0; var bits = 0; var float = false
            val c = ByteArray(8)
            while (true) {
                if (s.read(c) != 8) throw IOException(T.s(R.string.incomplete_wav))
                val id = String(c, 0, 4, Charsets.US_ASCII)
                val len = ByteBuffer.wrap(c, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL
                pos += 8
                if (id == "data") {
                    val bytes = if (len == 0L || pos + len > f.length()) f.length() - pos else len
                    return Wav(ch, rate, pos, bytes, float, bits)
                }
                val pad = len and 1
                if (id == "fmt ") {
                    val fm = ByteArray(len.toInt())
                    if (s.read(fm) != fm.size) throw IOException(T.s(R.string.incomplete_wav))
                    val b = ByteBuffer.wrap(fm).order(ByteOrder.LITTLE_ENDIAN)
                    float = b.getShort(0).toInt() == 3
                    ch = b.getShort(2).toInt()
                    rate = b.getInt(4)
                    bits = b.getShort(14).toInt()
                    if (pad == 1L) s.skip(1)
                } else {
                    s.skip(len + pad)
                }
                pos += len + pad
            }
        }
    }

    /**
     * [skipFrames]: frame da saltare all'inizio del WAV; [maxFrames]: al massimo quanti frame leggerne;
     * [padFrames]: frame di silenzio messi PRIMA del suono (per il video: il suono parte dopo il primo fotogramma).
     */
    fun encode(
        wav: File, out: File,
        skipFrames: Long = 0L, maxFrames: Long = Long.MAX_VALUE, padFrames: Long = 0L,
        progress: (Float) -> Unit,
    ) {
        val w = parse(wav)
        if (!(w.isFloat && w.bits == 32) && w.bits != 16) throw IOException(T.s(R.string.format_not_supported_for_m4a))
        val bytesPerIn = w.bits / 8
        val bytesPerFrame = bytesPerIn * w.channels
        val skip = skipFrames.coerceAtLeast(0L)
        val pad = padFrames.coerceAtLeast(0L)
        val available = (w.dataBytes / bytesPerFrame - skip).coerceAtLeast(0L)
        val readFrames = minOf(available, maxFrames.coerceAtLeast(0L))
        val totalFrames = pad + readFrames
        val fmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, w.rate, w.channels)
        fmt.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
        fmt.setInteger(MediaFormat.KEY_BIT_RATE, if (w.channels == 2) 256_000 else 160_000)
        fmt.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        codec.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()
        val muxer = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var track = -1
        var muxing = false
        val input = BufferedInputStream(FileInputStream(wav), 1 shl 16)
        try {
            var toSkip = w.dataOffset + skip * bytesPerFrame
            while (toSkip > 0) {
                val n = input.skip(toSkip)
                if (n <= 0) throw IOException(T.s(R.string.incomplete_wav))
                toSkip -= n
            }
            val info = MediaCodec.BufferInfo()
            var framesIn = 0L
            var inputDone = false
            var outputDone = false
            val raw = ByteArray(4096 * bytesPerIn * w.channels)
            while (!outputDone) {
                if (!inputDone) {
                    val idx = codec.dequeueInputBuffer(10_000)
                    if (idx >= 0) {
                        val buf = codec.getInputBuffer(idx) ?: throw IOException(T.s(R.string.encoder_without_buffer))
                        buf.clear()
                        val perBuffer = minOf(buf.capacity() / (2 * w.channels), raw.size / (bytesPerIn * w.channels)).toLong()
                        val want = minOf(perBuffer, totalFrames - framesIn).toInt()
                        // prima il silenzio richiesto, poi il suono letto dal file
                        val silent = minOf(want.toLong(), (pad - framesIn).coerceAtLeast(0L)).toInt()
                        val fromFile = want - silent
                        var got = 0
                        val bytesWanted = fromFile * bytesPerFrame
                        while (got < bytesWanted) {
                            val r = input.read(raw, got, bytesWanted - got)
                            if (r <= 0) break
                            got += r
                        }
                        val frames = silent + got / bytesPerFrame
                        val src = ByteBuffer.wrap(raw, 0, got).order(ByteOrder.LITTLE_ENDIAN)
                        buf.order(ByteOrder.LITTLE_ENDIAN)
                        for (i in 0 until silent * w.channels) buf.putShort(0)
                        for (i in 0 until (got / bytesPerFrame) * w.channels) {
                            val v = if (bytesPerIn == 4) src.getFloat(i * 4) else src.getShort(i * 2) / 32768f
                            val c = (v.coerceIn(-1f, 1f) * 32767f).toInt()
                            buf.putShort(c.toShort())
                        }
                        val pts = framesIn * 1_000_000L / w.rate
                        framesIn += frames
                        val eos = frames == 0 || framesIn >= totalFrames
                        codec.queueInputBuffer(idx, 0, frames * 2 * w.channels, pts, if (eos) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                        if (eos) inputDone = true
                        if (totalFrames > 0) progress((framesIn.toFloat() / totalFrames).coerceIn(0f, 1f))
                    }
                }
                val o = codec.dequeueOutputBuffer(info, 10_000)
                when {
                    o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        track = muxer.addTrack(codec.outputFormat)
                        muxer.start()
                        muxing = true
                    }
                    o >= 0 -> {
                        val ob = codec.getOutputBuffer(o)
                        if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                        if (info.size > 0 && muxing && ob != null) {
                            ob.position(info.offset)
                            ob.limit(info.offset + info.size)
                            muxer.writeSampleData(track, ob, info)
                        }
                        codec.releaseOutputBuffer(o, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                    }
                }
            }
        } finally {
            input.close()
            runCatching { codec.stop() }
            codec.release()
            if (muxing) runCatching { muxer.stop() }
            muxer.release()
        }
    }
}

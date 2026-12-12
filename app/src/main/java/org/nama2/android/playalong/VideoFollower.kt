package org.nama2.android.playalong

import android.content.Context
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.view.Surface
import android.view.TextureView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import java.io.File
import kotlin.math.abs

/**
 * Mostra le immagini (mute) di una base da YouTube al passo del motore del Player: il tempo vero è quello del motore
 * (posizione, velocità, salti, loop A-B); questo lettore lo segue e si riallinea quando se ne discosta. Il suono non
 * passa da qui (volume 0): è solo l'audio elaborato dal Player (tonalità, velocità).
 */
class VideoFollower(private val file: File) : TextureView.SurfaceTextureListener {
    /** Larghezza / altezza delle immagini, per dare alla vista la forma giusta (16:9 finché non si sa). */
    var ratio by mutableFloatStateOf(16f / 9f); private set

    private var player: MediaPlayer? = null
    private var surface: Surface? = null
    private var ready = false
    private var lastSpeed = 0f
    private var lastSeekMs = 0L

    fun createView(ctx: Context): TextureView = TextureView(ctx).also { it.surfaceTextureListener = this }

    override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
        surface = Surface(st)
        open()
    }

    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) {}
    override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
        release()
        return true
    }

    private fun open() {
        release(keepSurface = true)
        val p = MediaPlayer()
        player = p
        try {
            p.setSurface(surface)
            p.setVolume(0f, 0f)
            p.setDataSource(file.path)
            p.setOnVideoSizeChangedListener { _, w, h -> if (w > 0 && h > 0) ratio = w.toFloat() / h }
            p.setOnPreparedListener { ready = true }
            p.setOnErrorListener { _, _, _ -> ready = false; true }
            p.prepareAsync()
        } catch (e: Exception) {
            ready = false
        }
    }

    /**
     * Da chiamare ~10 volte al secondo con lo stato del motore. [playing]: il motore sta davvero suonando (non in
     * attesa di dati). Il video riparte dalla posizione del motore e si riallinea se la differenza supera 0,25 s
     * (non più di una volta ogni 0,8 s: un salto all'indietro costa un po' al decodificatore).
     */
    fun sync(positionSec: Double, playing: Boolean, speed: Float) {
        val p = player ?: return
        if (!ready) return
        try {
            val target = (positionSec * 1000).toInt().coerceAtLeast(0)
            val now = System.currentTimeMillis()
            val drift = abs(p.currentPosition - target)
            if (playing) {
                if (!p.isPlaying) {
                    p.playbackParams = PlaybackParams().setSpeed(speed)
                    lastSpeed = speed
                    p.seekTo(target.toLong(), MediaPlayer.SEEK_CLOSEST)
                    lastSeekMs = now
                    p.start()
                } else {
                    if (speed != lastSpeed) { p.playbackParams = PlaybackParams().setSpeed(speed); lastSpeed = speed }
                    if (drift > 250 && now - lastSeekMs > 800) { p.seekTo(target.toLong(), MediaPlayer.SEEK_CLOSEST); lastSeekMs = now }
                }
            } else {
                if (p.isPlaying) p.pause()
                if (drift > 40 && now - lastSeekMs > 150) { p.seekTo(target.toLong(), MediaPlayer.SEEK_CLOSEST); lastSeekMs = now }
            }
        } catch (e: IllegalStateException) {
            ready = false
        }
    }

    fun release(keepSurface: Boolean = false) {
        ready = false
        player?.let { runCatching { it.setOnPreparedListener(null); it.release() } }
        player = null
        if (!keepSurface) { surface?.release(); surface = null }
    }
}

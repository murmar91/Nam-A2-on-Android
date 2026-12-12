package org.nama2.android.playalong

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.nama2.android.NativeEngine
import org.nama2.android.PlayerStat
import org.nama2.android.R
import org.nama2.android.T
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min

/**
 * Stato e comandi del player per il play-along. Gli stati sono Compose: la UI li legge direttamente.
 * L'audio vero e proprio è nel motore nativo (BackingPlayer), mixato dopo la catena della chitarra.
 */
class PlayerController(
    private val context: Context,
    private val scope: CoroutineScope,
    private val prefs: SharedPreferences,
    /** Avvia il motore audio se è fermo (il player suona dentro la callback del motore). */
    private val ensureEngine: () -> Unit,
    private val isEngineRunning: () -> Boolean,
    private val onMessage: (String) -> Unit,
) {
    // ----- brano -----
    var fileName by mutableStateOf<String?>(null); private set
    var formatInfo by mutableStateOf(""); private set
    var loading by mutableStateOf(false); private set
    var waveform by mutableStateOf(Waveform.EMPTY); private set
    var expectedDuration by mutableDoubleStateOf(0.0); private set
    /** Immagini del video (senza audio) della base da YouTube, da mostrare mute al passo del motore; null = nessun video. */
    var videoFile by mutableStateOf<java.io.File?>(null); private set

    // ----- trasporto (aggiornati da poll) -----
    var position by mutableDoubleStateOf(0.0); private set
    var duration by mutableDoubleStateOf(0.0); private set
    var complete by mutableStateOf(false); private set
    var playingNative by mutableStateOf(false); private set
    var stretchActive by mutableStateOf(false); private set
    var buffering by mutableStateOf(false); private set
    var level by mutableFloatStateOf(0f)

    /** Riproduzione richiesta dall'utente (resta vera mentre il motore si avvia). */
    var wantPlay by mutableStateOf(false); private set
    val playing: Boolean get() = wantPlay && isEngineRunning()

    // ----- loop A-B -----
    var loopA by mutableStateOf<Double?>(null); private set
    var loopB by mutableStateOf<Double?>(null); private set
    var loopOn by mutableStateOf(false); private set

    // ----- impostazioni (salvate) -----
    var skipStep by mutableIntStateOf(prefs.getInt("pl_skip", 5)); private set
    var preroll by mutableIntStateOf(prefs.getInt("pl_preroll", 0)); private set
    var semitones by mutableIntStateOf(0); private set
    var cents by mutableIntStateOf(0); private set
    var speed by mutableFloatStateOf(1f); private set
    var volumeDb by mutableFloatStateOf(prefs.getFloat("pl_volume", -6f)); private set

    private var decodeJob: Job? = null
    private val stateBuf = DoubleArray(PlayerStat.COUNT)
    private val decoder = AudioDecoder(context)

    init {
        NativeEngine.nativePlayerSetVolume(volumeDb)
        prefs.getString("pl_uri", null)?.let { open(Uri.parse(it), persist = false, name = prefs.getString("pl_name", null), video = prefs.getString("pl_video", null)?.let { p -> java.io.File(p).takeIf { f -> f.length() > 0 } }) }
    }

    // ------------------------------------------------------------------ caricamento

    /** [name]: titolo da mostrare quando il file non ne ha uno (basi da YouTube); null = nome del file. */
    fun open(uri: Uri, persist: Boolean = true, name: String? = null, video: java.io.File? = null) = launchLoad { loadFrom(uri, persist, name, video) }

    /**
     * Base da YouTube nel motore (solo versione open source): scarica l'audio del video e lo apre come un brano importato.
     * [save] = tieni una copia nella memoria dell'app (altrimenti solo cache). [link] può anche essere l'ID del video.
     * [withVideo] = scarica anche le immagini (mute) e mostrale insieme alla forma d'onda.
     */
    fun openYouTube(link: String, save: Boolean, withVideo: Boolean = false) {
        val id = YouTubeLink.videoId(link) ?: return
        launchLoad {
            loading = true
            wantPlay = false
            NativeEngine.nativePlayerSetPlaying(false)
            loopA = null; loopB = null; loopOn = false
            waveform = Waveform.EMPTY
            videoFile = null
            fileName = "YouTube"
            formatInfo = T.s(R.string.youtube_fetching)
            val got = withContext(Dispatchers.IO) {
                YouTubeAudio.fetch(context, id, save, withVideo) { phase, pct ->
                    scope.launch { formatInfo = T.s(if (phase == 0) R.string.youtube_downloading else R.string.youtube_downloading_video, pct) }
                }
            }
            val file = got.file
            if (file == null) {
                loading = false
                fileName = null; formatInfo = ""
                onMessage(got.error ?: "")
                return@launchLoad
            }
            got.videoError?.let { onMessage(it) }
            loadFrom(Uri.fromFile(file), persist = true, name = got.title, video = got.video)
        }
    }

    /** Un solo caricamento alla volta: il nuovo annulla il precedente (e ne aspetta la fine). */
    private fun launchLoad(block: suspend () -> Unit) {
        val previous = decodeJob
        decodeJob = scope.launch {
            previous?.cancel()
            previous?.join()
            block()
        }
    }

    private suspend fun loadFrom(uri: Uri, persist: Boolean, name: String?, video: java.io.File? = null) {
        loading = true
        videoFile = video
        wantPlay = false
        loopA = null; loopB = null; loopOn = false
        waveform = Waveform.EMPTY
        fileName = name ?: displayName(uri)
        formatInfo = ""
        val error = withContext(Dispatchers.IO) {
            decoder.decode(uri, object : AudioDecoder.Sink {
                override fun onStart(info: AudioDecoder.Info) {
                    NativeEngine.nativePlayerBegin(info.sampleRate)
                    applyPitchSpeed()
                    val kind = info.mime.substringAfter("audio/").uppercase()
                        .replace("MPEG", "MP3").replace("MP4A-LATM", "AAC").replace("RAW", "WAV")
                    scope.launch {
                        expectedDuration = info.durationSec ?: 0.0
                        formatInfo = "$kind · ${"%.1f".format(info.sampleRate / 1000.0)} kHz" +
                            (if (info.channels == 1) " · mono" else "")
                    }
                }
                override fun onPcm(pcm: ShortArray, frames: Int) = NativeEngine.nativePlayerAppend(pcm, frames)
                override fun onPeaks(peaks: Waveform) { scope.launch { waveform = peaks } }
            })
        }
        NativeEngine.nativePlayerFinish()
        loading = false
        if (error.isNotEmpty()) onMessage(error)
        if (persist && error.isEmpty()) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            prefs.edit().putString("pl_uri", uri.toString()).putString("pl_name", name).putString("pl_video", video?.path).apply()
        } else if (!persist && error.isNotEmpty() && waveform.count == 0) {
            prefs.edit().remove("pl_uri").remove("pl_name").remove("pl_video").apply()
            fileName = null
            videoFile = null
        }
    }

    fun close() {
        // Mai sul thread principale: lo scambio del brano aspetta il motore, che durante un avvio lento (o bloccato nel
        // sistema) può non rispondere per secondi → ANR. Stessa coda delle aperture: un brano aperto subito dopo non
        // viene cancellato da questa chiusura in ritardo.
        val previous = decodeJob
        decodeJob = scope.launch {
            previous?.cancel()
            previous?.join()
            withContext(Dispatchers.Default) { NativeEngine.nativePlayerClear() }
        }
        wantPlay = false
        fileName = null; formatInfo = ""; waveform = Waveform.EMPTY; videoFile = null
        loopA = null; loopB = null; loopOn = false
        prefs.edit().remove("pl_uri").remove("pl_name").remove("pl_video").apply()
    }

    private fun displayName(uri: Uri): String =
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull() ?: uri.lastPathSegment ?: "brano"

    // ------------------------------------------------------------------ trasporto

    /** Chiamata ~30 volte al secondo dalla schermata del player (e a 10 Hz dal resto dell'app). */
    fun poll() {
        NativeEngine.nativePlayerGetState(stateBuf)
        position = stateBuf[PlayerStat.POSITION]
        duration = stateBuf[PlayerStat.DURATION]
        complete = stateBuf[PlayerStat.COMPLETE] > 0.5
        playingNative = stateBuf[PlayerStat.PLAYING] > 0.5
        stretchActive = stateBuf[PlayerStat.STRETCH] > 0.5
        buffering = stateBuf[PlayerStat.BUFFERING] > 0.5
        if (stateBuf[PlayerStat.AT_END] > 0.5 && wantPlay) wantPlay = false
    }

    /** Durata da mostrare: quella vera a decodifica finita, altrimenti la stima del file. */
    val totalDuration: Double get() = if (complete) duration else max(duration, expectedDuration)

    fun togglePlay() = setPlaying(!wantPlay)

    fun setPlaying(play: Boolean) {
        if (fileName == null) return
        wantPlay = play
        if (play) ensureEngine()
        NativeEngine.nativePlayerSetPlaying(play)
    }

    fun seek(seconds: Double) {
        val t = seconds.coerceIn(0.0, max(0.0, totalDuration))
        position = t
        NativeEngine.nativePlayerSeek(t)
    }

    fun skip(direction: Int) = seek(position + direction * skipStep)

    fun chooseSkipStep(s: Int) { skipStep = s; prefs.edit().putInt("pl_skip", s).apply() }
    fun choosePreroll(s: Int) { preroll = s; prefs.edit().putInt("pl_preroll", s).apply() }

    // ------------------------------------------------------------------ loop A-B

    fun markA() { loopA = position; fixOrder(); pushLoop() }
    fun markB() { loopB = position; fixOrder(); if (loopA != null) loopOn = true; pushLoop() }

    fun setA(t: Double) { loopA = t.coerceIn(0.0, totalDuration); fixOrder(); pushLoop() }
    fun setB(t: Double) { loopB = t.coerceIn(0.0, totalDuration); fixOrder(); pushLoop() }

    fun toggleLoop() {
        if (loopA == null || loopB == null) return
        loopOn = !loopOn
        pushLoop()
        if (loopOn && (position < loopA!! - preroll - 0.05 || position >= loopB!!)) goToA()
    }

    /** Ritocco fine dei marker (per esempio ±0,05 s). */
    fun nudgeA(dt: Double) { loopA?.let { setA(it + dt) } }
    fun nudgeB(dt: Double) { loopB?.let { setB(it + dt) } }

    fun clearLoop() { loopA = null; loopB = null; loopOn = false; pushLoop() }

    /** Torna all'inizio del loop, con il pre-roll scelto (per avere il tempo di entrare). */
    fun goToA() { loopA?.let { seek(max(0.0, it - preroll)) } }

    private fun fixOrder() {
        val a = loopA; val b = loopB
        if (a != null && b != null && b < a) { loopA = b; loopB = a }
        if (loopA != null && loopB != null && loopB!! - loopA!! < 0.05) loopOn = false
    }

    private fun pushLoop() {
        val a = loopA ?: 0.0
        val b = loopB ?: 0.0
        NativeEngine.nativePlayerSetLoop(min(a, b), max(a, b), loopOn && loopA != null && loopB != null)
    }

    // ------------------------------------------------------------------ pitch, velocità, volume

    fun chooseSemitones(s: Int) { semitones = s.coerceIn(-12, 12); applyPitchSpeed() }
    fun chooseCents(c: Int) { cents = c.coerceIn(-50, 50); applyPitchSpeed() }
    fun chooseSpeed(v: Float) { speed = ((v * 100f).toInt() / 100f).coerceIn(0.5f, 1.5f); applyPitchSpeed() }
    fun chooseVolume(db: Float) {
        volumeDb = db.coerceIn(-40f, 6f)
        NativeEngine.nativePlayerSetVolume(volumeDb)
        prefs.edit().putFloat("pl_volume", volumeDb).apply()
    }

    private fun applyPitchSpeed() {
        NativeEngine.nativePlayerSetPitch(semitones + cents / 100f)
        NativeEngine.nativePlayerSetSpeed(speed)
    }
}

/** 83.4 -> "1:23.4" */
fun formatTime(t: Double, tenths: Boolean = true): String {
    val s = max(0.0, t)
    val m = (s / 60).toInt()
    val sec = s - m * 60
    return if (tenths) "%d:%04.1f".format(m, sec) else "%d:%02d".format(m, sec.toInt())
}

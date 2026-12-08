package org.nama2.android.rec

import android.Manifest
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Handler
import android.os.Looper
import android.util.Range
import androidx.activity.ComponentActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.util.concurrent.Executors
import org.nama2.android.R
import org.nama2.android.T

/**
 * Ripresa video con la camera del telefono (CameraX), SENZA audio: il suono del video è quello del motore
 * (base + chitarra, come in cuffia), che [RecordingController] registra a parte e poi unisce al video.
 *
 * La camera si accende solo quando serve: con l'anteprima della pagina Rec aperta o durante una ripresa.
 * Durante la ripresa non si cambia mai la configurazione (si fermerebbe).
 */
class VideoRecorder(
    private val activity: ComponentActivity,
    private val prefs: SharedPreferences,
    private val message: (String) -> Unit,
    private val requestPermission: () -> Unit,
) {
    /** Esito di una ripresa: [file] è usabile solo se [ok]. */
    class Outcome(val file: File, val ok: Boolean, val reason: String?)

    var settings by mutableStateOf(VideoSettings.decode(prefs.getString(KEY, null))); private set
    var hasPermission by mutableStateOf(false); private set
    var qualities by mutableStateOf<List<VideoQuality>>(emptyList()); private set
    var fpsOptions by mutableStateOf(listOf(30)); private set
    var hasFront by mutableStateOf(true); private set
    var hasBack by mutableStateOf(true); private set
    var cameraReady by mutableStateOf(false); private set
    /** true dalla richiesta di partenza fino alla chiusura del file. */
    var filming by mutableStateOf(false); private set
    var status by mutableStateOf(""); private set

    private val main = Handler(Looper.getMainLooper())
    private val mainExecutor = activity.mainExecutor
    // i callback della camera arrivano su un thread proprio: l'orologio si legge subito, senza aspettare la UI
    private val callbackExecutor = Executors.newSingleThreadExecutor { r -> Thread(r, "video-events") }
    private var provider: ProcessCameraProvider? = null
    private var preview: Preview? = null
    private var videoCapture: VideoCapture<Recorder>? = null
    private var previewView: PreviewView? = null
    private var recording: Recording? = null
    private var startFired = false
    private var binding = false
    private var attemptKey: String? = null
    private val waiting = ArrayList<(Boolean) -> Unit>()

    init {
        refreshPermission()
    }

    // ============================================================================ permesso e scelte

    fun refreshPermission() {
        val granted = activity.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        val changed = granted != hasPermission
        hasPermission = granted
        probeCameras()
        if (changed && granted && settings.enabled && previewView != null) bind()
    }

    fun permissionResult(granted: Boolean) {
        hasPermission = granted
        if (!granted) { message(T.s(R.string.without_camera_permission_filming_isnt)); return }
        if (settings.enabled && previewView != null) bind()
    }

    private fun save(s: VideoSettings) {
        settings = s
        prefs.edit().putString(KEY, s.encode()).apply()
    }

    fun askPermission() = requestPermission()

    fun setEnabled(on: Boolean) {
        if (filming || on == settings.enabled) return
        save(settings.copy(enabled = on))
        if (on) {
            if (!hasPermission) requestPermission() else if (previewView != null) bind()
        } else {
            unbind()
        }
    }

    fun setFront(front: Boolean) = restructure { it.copy(front = front) }
    fun setQuality(q: VideoQuality) = restructure { it.copy(quality = q) }
    fun setFps(fps: Int) = restructure { it.copy(fps = fps) }

    /** Messa a punto della sincronia (ms, + = suono più tardi): vale anche durante la ripresa, si applica al montaggio. */
    fun setNudge(ms: Int) = save(settings.copy(nudgeMs = VideoSync.clampNudge(ms)))

    /** Rotazione del video a quarti di giro (0..3, orario): solo anteprima e indicazione di orientamento, la camera non si riavvia. */
    fun setTurns(turns: Int) {
        if (filming) return
        save(settings.copy(turns = VideoTurn.normalize(turns)))
    }

    private fun restructure(f: (VideoSettings) -> VideoSettings) {
        if (filming) return
        save(f(settings))
        probeCameras()
        if (settings.enabled && hasPermission && previewView != null) bind()
    }

    // ============================================================================ camere disponibili

    /** Camere presenti e frame rate offerti da quella scelta (senza aprire la camera: non serve il permesso). */
    private fun probeCameras() {
        try {
            val cm = activity.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val want = if (settings.front) CameraCharacteristics.LENS_FACING_FRONT else CameraCharacteristics.LENS_FACING_BACK
            var front = false
            var back = false
            val ranges = ArrayList<Pair<Int, Int>>()
            for (id in cm.cameraIdList) {
                val ch = cm.getCameraCharacteristics(id)
                val facing = ch.get(CameraCharacteristics.LENS_FACING)
                if (facing == CameraCharacteristics.LENS_FACING_FRONT) front = true
                if (facing == CameraCharacteristics.LENS_FACING_BACK) back = true
                if (facing == want) ch.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)?.forEach { ranges += it.lower to it.upper }
            }
            hasFront = front
            hasBack = back
            fpsOptions = VideoSettings.fpsOptions(ranges)
        } catch (e: Exception) {
            // elenco camere non leggibile: restano i valori di prima
        }
    }

    // ============================================================================ camera e anteprima

    fun attachPreview(v: PreviewView) {
        previewView = v
        // ripresa in corso (anteprima spostata a schermo intero e ritorno): la camera resta com'è, cambia solo la vista
        if (filming) { preview?.setSurfaceProvider(v.surfaceProvider); return }
        if (settings.enabled && hasPermission) bind()
    }

    fun detachPreview(v: PreviewView) {
        if (previewView !== v) return
        previewView = null
        if (!filming) unbind()
    }

    private fun unbind() {
        if (filming) return
        runCatching { provider?.unbindAll() }
        preview = null
        videoCapture = null
        cameraReady = false
        attemptKey = null
    }

    /** Ciò che serve alla camera collegata: se non è cambiato niente non si ricollega (sarebbe un lampo sull'anteprima). */
    private fun desiredKey(): String =
        "${settings.front}|${settings.quality}|${settings.fps}|${fpsOptions.size}|${previewView?.let { System.identityHashCode(it) }}"

    /** Collega la camera (anteprima se c'è la vista). [done] riceve true se è pronta per riprendere. */
    private fun bind(done: ((Boolean) -> Unit)? = null) {
        if (filming) { done?.invoke(videoCapture != null); return }
        if (!settings.enabled || !hasPermission) { done?.invoke(false); return }
        if (cameraReady && videoCapture != null && !binding && attemptKey == desiredKey()) { done?.invoke(true); return }
        if (done != null) waiting += done
        if (binding) return
        binding = true
        val future = ProcessCameraProvider.getInstance(activity)
        future.addListener({
            val p = try { future.get() } catch (e: Exception) { null }
            binding = false
            val ok = p != null && doBind(p)
            val cbs = ArrayList(waiting)
            waiting.clear()
            cbs.forEach { it(ok) }
            // una scelta cambiata mentre si collegava: si ricollega con quella nuova
            if (!filming && settings.enabled && hasPermission && attemptKey != desiredKey()) bind()
        }, mainExecutor)
    }

    private fun doBind(p: ProcessCameraProvider): Boolean {
        provider = p
        probeCameras()
        attemptKey = desiredKey()
        val facing = if (settings.front) CameraSelector.LENS_FACING_FRONT else CameraSelector.LENS_FACING_BACK
        val selector = CameraSelector.Builder().requireLensFacing(facing).build()
        if (!p.hasCamera(selector)) {
            cameraReady = false
            status = if (settings.front) T.s(R.string.this_phone_has_no_front) else T.s(R.string.this_phone_has_no_rear)
            return false
        }
        val info = selector.filter(p.availableCameraInfos).firstOrNull()
        val supported = (if (info != null) QualitySelector.getSupportedQualities(info) else emptyList()).mapNotNull { q ->
            when (q) {
                Quality.UHD -> VideoQuality.UHD
                Quality.FHD -> VideoQuality.FHD
                Quality.HD -> VideoQuality.HD
                else -> null
            }
        }
        qualities = supported
        val chosen = settings.effectiveQuality(supported)
        if (chosen == null) { cameraReady = false; status = T.s(R.string.camera_doesnt_offer_usable_video); return false }
        val cxQuality = when (chosen) { VideoQuality.UHD -> Quality.UHD; VideoQuality.FHD -> Quality.FHD; VideoQuality.HD -> Quality.HD }
        val fps = settings.effectiveFps(fpsOptions)
        val recorder = Recorder.Builder()
            .setQualitySelector(QualitySelector.from(cxQuality, FallbackStrategy.lowerQualityOrHigherThan(cxQuality)))
            .build()
        val capture = VideoCapture.Builder(recorder).setTargetFrameRate(Range(fps, fps)).build()
        val view = previewView
        val pre = if (view != null) Preview.Builder().build().also { it.setSurfaceProvider(view.surfaceProvider) } else null
        return try {
            p.unbindAll()
            if (pre != null) p.bindToLifecycle(activity, selector, pre, capture) else p.bindToLifecycle(activity, selector, capture)
            preview = pre
            videoCapture = capture
            cameraReady = true
            status = ""
            true
        } catch (e: Exception) {
            cameraReady = false
            status = T.s(R.string.camera_not_available) + (e.message ?: e.javaClass.simpleName)
            false
        }
    }

    // ============================================================================ ripresa

    @Suppress("DEPRECATION")
    private fun displayRotation(): Int = activity.windowManager.defaultDisplay.rotation

    /**
     * Avvia la ripresa su [file]. [onStarted] riceve l'istante (System.nanoTime) in cui la camera ha confermato la
     * partenza; [onEnded] arriva una volta sola, alla chiusura del file (anche se la ripresa non è mai partita).
     */
    fun start(file: File, onStarted: (Long) -> Unit, onEnded: (Outcome) -> Unit) {
        if (filming) { onEnded(Outcome(file, false, T.s(R.string.filming_already_in_progress))); return }
        if (!settings.enabled || !hasPermission) { onEnded(Outcome(file, false, T.s(R.string.camera_not_available_2))); return }
        bind { ok ->
            val capture = videoCapture
            if (!ok || capture == null) { onEnded(Outcome(file, false, status.ifEmpty { T.s(R.string.camera_not_ready) })); return@bind }
            file.delete()
            filming = true
            startFired = false
            capture.targetRotation = displayRotation() // l'orientamento del telefono in questo momento
            val pending = capture.output.prepareRecording(activity, FileOutputOptions.Builder(file).build())
            recording = pending.start(callbackExecutor) { ev ->
                when (ev) {
                    is VideoRecordEvent.Start -> {
                        val t = System.nanoTime()
                        main.post {
                            if (!startFired) { startFired = true; onStarted(t) }
                        }
                    }
                    is VideoRecordEvent.Finalize -> {
                        val err = ev.error
                        main.post {
                            filming = false
                            recording = null
                            onEnded(outcomeOf(file, err))
                            if (previewView == null) unbind() // partita da fuori dalla pagina Rec: la camera si spegne
                        }
                    }
                    else -> {}
                }
            }
            // la camera deve confermare entro pochi secondi, altrimenti si rinuncia
            main.postDelayed({ if (filming && !startFired) { recording?.stop() } }, START_TIMEOUT_MS)
        }
    }

    private fun outcomeOf(file: File, error: Int): Outcome {
        val usable = file.exists() && file.length() > 1024
        return when {
            usable && (error == VideoRecordEvent.Finalize.ERROR_NONE || error == VideoRecordEvent.Finalize.ERROR_SOURCE_INACTIVE) -> Outcome(file, true, null)
            error == VideoRecordEvent.Finalize.ERROR_INSUFFICIENT_STORAGE -> Outcome(file, false, T.s(R.string.out_space))
            error == VideoRecordEvent.Finalize.ERROR_NO_VALID_DATA -> Outcome(file, false, T.s(R.string.camera_produced_no_pictures))
            else -> Outcome(file, false, T.s(R.string.camera_error_0, error))
        }
    }

    /** Ferma la ripresa: la chiusura del file arriva dopo, con [start]'s onEnded. */
    fun stop() {
        recording?.stop()
    }

    fun release() {
        runCatching { recording?.stop() }
        recording = null
        filming = false
        unbind()
    }

    companion object {
        private const val KEY = "video_settings"
        private const val START_TIMEOUT_MS = 5_000L
    }
}

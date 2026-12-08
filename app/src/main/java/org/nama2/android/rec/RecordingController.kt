package org.nama2.android.rec

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.nama2.android.NativeEngine
import org.nama2.android.RecStat
import org.nama2.android.SessionStat
import org.nama2.android.playalong.PlayerController
import org.nama2.android.playalong.Waveform
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import org.nama2.android.R
import org.nama2.android.T

/** Ciò che il registratore chiede all'app (motore, dispositivo d'uscita, salvataggio dei file). */
interface RecHost {
    val engineRunning: Boolean
    /** Latenza stimata dal sistema (ms), dalle statistiche del motore. */
    val estimatedLatencyMs: Float
    /** Nome del dispositivo d'uscita attuale: la latenza misurata vale per quella scheda. */
    val outputName: String
    fun message(text: String)
    /** Chiede dove salvare un file già pronto ([temp]) e ve lo copia; [mime] audio/wav o audio/mp4. */
    fun saveExport(temp: File, suggestedName: String, mime: String)
    /** Chiede una cartella e vi copia i file pronti (tracce separate). */
    fun saveExportFolder(files: List<Pair<File, String>>)
}

/**
 * Pagina Rec: sessioni, take, registrazione, riproduzione, ri-amplificazione, misura della latenza, esportazione.
 * Stati Compose letti direttamente dalla UI; l'audio è tutto nel motore nativo (Recorder e SessionPlayer).
 *
 * File: filesDir/rec/<id>/session.json + base.wav + <take>_di.wav + <take>_wet.wav (WAV float a 32 bit).
 */
class RecordingController(
    private val context: Context,
    private val prefs: SharedPreferences,
    private val player: PlayerController,
    private val host: RecHost,
    val video: VideoRecorder,
) {
    /** Comandi al motore con mutex: sul thread unico della coda, mai sul principale. */
    private val engineQ = org.nama2.android.EngineCommands.queue
    private val root = File(context.filesDir, "rec").apply { mkdirs() }
    private val main = Handler(Looper.getMainLooper())

    var sessions by mutableStateOf<List<Session>>(emptyList()); private set
    var session by mutableStateOf<Session?>(null); private set

    // ---- stato del motore (aggiornato da poll) ----
    var recording by mutableStateOf(false); private set
    var recStarted by mutableStateOf(false); private set
    var recSeconds by mutableDoubleStateOf(0.0); private set
    var diLevel by mutableFloatStateOf(0f); private set
    var wetLevel by mutableFloatStateOf(0f); private set
    var position by mutableDoubleStateOf(0.0); private set
    var playing by mutableStateOf(false); private set
    var buffering by mutableStateOf(false); private set
    var rateMismatch by mutableStateOf(false); private set
    var lostFrames by mutableStateOf(0L); private set
    var writeError by mutableStateOf(false); private set
    /** La take in corso suona sopra la sessione (sovraincisione) invece che sulla base del player. */
    var overdub by mutableStateOf(false); private set

    // ---- esportazione ----
    var exporting by mutableStateOf(false); private set
    var exportProgress by mutableFloatStateOf(0f); private set
    var exportLabel by mutableStateOf(""); private set

    // ---- misura della latenza ----
    var probing by mutableStateOf(false); private set
    var latencyVersion by mutableIntStateOf(0); private set

    /** Forme d'onda per file (100 valori al secondo), calcolate in background. */
    var waveforms by mutableStateOf<Map<String, Waveform>>(emptyMap()); private set
    private val waveLoading = HashSet<String>()

    // ---- video: ripresa insieme alla take, poi montaggio con il suono del motore ----
    /** La camera sta partendo (la registrazione audio comincia appena conferma). */
    var videoStarting by mutableStateOf(false); private set
    /** La partenza audio è nella coda del motore e non ha ancora risposto (non si lancia un'altra e lo Stop la annulla). */
    var audioStarting by mutableStateOf(false); private set
    private var startCancelled = false
    /** Take appena registrata con video: la pagina Rec propone di guardarlo e salvarlo. */
    var videoOffer by mutableStateOf<String?>(null)
    /** Take il cui video è aperto nella finestra. */
    var videoTake by mutableStateOf<Take?>(null); private set
    var videoBuilding by mutableStateOf(false); private set
    var videoProgress by mutableFloatStateOf(0f); private set
    var videoFile by mutableStateOf<File?>(null); private set
    /** Quarti di giro già dentro [videoFile] (la finestra mostra la differenza finché il nuovo montaggio non è pronto). */
    var videoFileTurns by mutableIntStateOf(0); private set
    var videoError by mutableStateOf<String?>(null); private set
    private class PendingVideo(val sessionId: String, val takeId: String, val rawLeadMs: Double, val turns: Int)
    private val tmpVideo = File(root, "video_rec.mp4")
    private var videoStartNs = 0L
    private var filmThisTake = false
    private var videoDiscard = false
    private var pendingTakeVideo: PendingVideo? = null
    private var earlyVideo: VideoRecorder.Outcome? = null
    private var mixCache: Pair<String, File>? = null
    private var aacCache: Pair<String, File>? = null
    private var videoSeq = 0
    private val savedVideos = HashMap<File, android.net.Uri>()

    private val recBuf = DoubleArray(RecStat.COUNT)
    private val sesBuf = DoubleArray(SessionStat.COUNT)
    private val probeBuf = DoubleArray(4)
    private var layoutTracks: List<LayoutTrack> = emptyList()
    private var layoutKey: String? = null
    private var recTakeId: String? = null
    private var recWithBase = false
    private var startedPlayer = false

    init {
        tmpVideo.delete() // ripresa rimasta a metà (app chiusa di colpo): non è recuperabile
        loadAll()
        val cur = prefs.getString("rec_current", null)
        session = sessions.firstOrNull { it.id == cur } ?: sessions.firstOrNull()
        pushLayout() // forme d'onda e motore pronti per la sessione aperta
    }

    // ================================================================================ sessioni

    private fun dirOf(s: Session) = File(root, s.id)
    fun dirPath(s: Session): String = dirOf(s).absolutePath

    private fun loadAll() {
        val list = ArrayList<Session>()
        var recovered = 0
        root.listFiles()?.filter { it.isDirectory }?.forEach { d ->
            val f = File(d, Sessions.FILE)
            val s = runCatching { Sessions.fromJson(f.readText()) }.getOrNull() ?: return@forEach
            val fixed = recover(s, d)
            if (fixed !== s) { recovered++; write(fixed) }
            list += fixed
        }
        sessions = list.sortedByDescending { it.created }
        if (recovered > 0) main.post { host.message(T.s(R.string.recovered_interrupted_recording)) }
    }

    /** Take rimaste "in registrazione" (app chiusa di colpo): intestazioni riparate, lunghezza dal file. */
    private fun recover(s: Session, d: File): Session {
        if (s.takes.none { it.recording } && !(s.base == null && File(d, "base.wav").exists())) return s
        var out = s
        out = out.copy(takes = out.takes.mapNotNull { t ->
            if (!t.recording) return@mapNotNull t
            val di = t.di?.let { NativeEngine.nativeWavRepair(File(d, it).absolutePath) } ?: -1L
            val wet = t.wet?.let { NativeEngine.nativeWavRepair(File(d, it).absolutePath) } ?: -1L
            val frames = max(di, wet)
            if (frames <= 0) { t.di?.let { File(d, it).delete() }; t.wet?.let { File(d, it).delete() }; null }
            else t.copy(frames = frames, start = max(0L, t.start), recording = false)
        })
        if (out.base == null && File(d, "base.wav").exists()) {
            val frames = NativeEngine.nativeWavRepair(File(d, "base.wav").absolutePath)
            out = if (frames > 0) out.copy(base = BaseTrack("base.wav", frames)) else { File(d, "base.wav").delete(); out }
        }
        return out
    }

    private fun write(s: Session) {
        val d = dirOf(s).apply { mkdirs() }
        val tmp = File(d, Sessions.FILE + ".tmp")
        runCatching { tmp.writeText(Sessions.toJson(s)); tmp.renameTo(File(d, Sessions.FILE)) }
            .onFailure { host.message(T.s(R.string.session_not_saved_0, it.message)) }
    }

    /** Aggiorna la sessione corrente (memoria + disco + elenco). */
    private fun update(s: Session, relayout: Boolean = false) {
        session = s
        sessions = (listOf(s) + sessions.filter { it.id != s.id }).sortedByDescending { it.created }
        write(s)
        if (relayout) pushLayout(force = true)
    }

    fun newSession(): Session {
        stopTransport()
        val now = System.currentTimeMillis()
        val name = T.s(R.string.recording) + SimpleDateFormat("d MMM HH:mm", Locale.ITALIAN).format(Date(now))
        val rate = engineRate()
        val s = Session(id = "s$now", name = name, created = now, rate = rate)
        update(s)
        select(s.id)
        return s
    }

    fun select(id: String) {
        if (recording) return
        stopTransport()
        session = sessions.firstOrNull { it.id == id } ?: return
        prefs.edit().putString("rec_current", id).apply()
        layoutKey = null
        NativeEngine.nativeSessionSeek(0)
        pushLayout()
    }

    fun rename(name: String) { session?.let { update(it.copy(name = name.trim().ifEmpty { it.name })) } }

    fun deleteSession(id: String) {
        if (recording && session?.id == id) return
        val s = sessions.firstOrNull { it.id == id } ?: return
        if (session?.id == id) { stopTransport(); engineQ.submit("svuota sessione", op = { NativeEngine.nativeSessionClear() }); layoutKey = null }
        dirOf(s).deleteRecursively()
        sessions = sessions.filter { it.id != id }
        if (session?.id == id) {
            session = sessions.firstOrNull()
            session?.let { prefs.edit().putString("rec_current", it.id).apply(); pushLayout() }
        }
    }

    private fun engineRate(): Int = NativeEngine.nativeEngineRate().takeIf { it > 0 } ?: 48000

    // ================================================================================ layout nel motore

    /** Passa al motore le tracce della sessione corrente (solo se sono cambiate, o con [force]). */
    private fun pushLayout(force: Boolean = false, allowReamp: Boolean = true) {
        val s = session ?: run { engineQ.submit("svuota sessione", op = { NativeEngine.nativeSessionClear() }); layoutTracks = emptyList(); layoutKey = null; return }
        val tracks = Sessions.layout(s, dirPath(s), allowReamp)
        val json = Sessions.layoutJson(s.rate, tracks)
        if (!force && json == layoutKey) return
        // sul thread del motore (prende il mutex di controllo); l'esito torna qui. L'ordine con avvio/arresto è quello delle chiamate.
        engineQ.submit("layout sessione", op = { NativeEngine.nativeSessionSetLayout(json) }) { r ->
            val err = r.getOrElse { it.message ?: "" }
            if (err.isNotEmpty()) host.message(T.s(R.string.session_0, err))
        }
        layoutTracks = tracks
        layoutKey = json
        tracks.forEach { t -> t.path.let { loadWave(it) } }
    }

    private fun indexOf(takeId: String?): Int = layoutTracks.indexOfFirst { it.takeId == takeId }

    // ================================================================================ stato

    /** ~30 volte al secondo dalla pagina Rec, ~10 dal resto dell'app. */
    fun poll() {
        NativeEngine.nativeRecGetState(recBuf)
        recording = recBuf[RecStat.ARMED] > 0.5
        recStarted = recBuf[RecStat.STARTED] > 0.5
        val rate = (session?.rate ?: engineRate()).toDouble()
        recSeconds = recBuf[RecStat.FRAMES] / rate
        diLevel = recBuf[RecStat.DI_PEAK].toFloat()
        wetLevel = recBuf[RecStat.WET_PEAK].toFloat()
        lostFrames = recBuf[RecStat.OVERFLOW].toLong()
        writeError = recBuf[RecStat.WRITE_ERROR] > 0.5
        NativeEngine.nativeSessionGetState(sesBuf)
        position = sesBuf[SessionStat.POSITION] / rate
        playing = sesBuf[SessionStat.PLAYING] > 0.5
        buffering = sesBuf[SessionStat.BUFFERING] > 0.5
        rateMismatch = sesBuf[SessionStat.RATE_MISMATCH] > 0.5
        if (recording && (writeError || context.filesDir.usableSpace < MIN_FREE_BYTES / 4)) {
            stopRecording()
            host.message(if (writeError) T.s(R.string.recording_stopped_write_failed) else T.s(R.string.recording_stopped_space_almost_full))
        }
        if (probing) pollProbe()
    }

    val lengthSeconds: Double get() = max(session?.lengthSeconds ?: 0.0, if (recording && overdub) position else 0.0)

    // ================================================================================ registrazione

    /**
     * Rec. Sessione vuota (o [newFromPlayer]): prima take sulla base del Player, se c'è un brano (base registrata
     * insieme alla chitarra). Sessione con tracce: sovraincisione dalla posizione attuale, sentendo la sessione.
     * Con il video acceso parte prima la camera e, quando conferma, la registrazione audio.
     */
    fun startRecording(newFromPlayer: Boolean = false) {
        if (recording || videoStarting || audioStarting) return
        if (!host.engineRunning) { host.message(T.s(R.string.turn_on_audio_record)); return }
        if (exporting || videoBuilding) { host.message(T.s(R.string.wait_for_export_finish)); return }
        if (context.filesDir.usableSpace < MIN_FREE_BYTES) { host.message(T.s(R.string.space_almost_full_free_at)); return }
        val rate = engineRate()
        filmThisTake = false
        pendingTakeVideo = null
        earlyVideo = null
        if (video.settings.enabled) {
            if (!video.hasPermission) { host.message(T.s(R.string.allow_camera_film)); video.askPermission(); return }
            videoStarting = true
            videoDiscard = false
            earlyVideo = null
            video.start(
                tmpVideo,
                onStarted = { t ->
                    videoStarting = false
                    videoStartNs = t
                    filmThisTake = true
                    beginAudio(newFromPlayer) { ok -> if (!ok) dropVideo() }
                },
                onEnded = { out -> onVideoEnded(out) },
            )
            return
        }
        beginAudio(newFromPlayer) { }
    }

    /** La parte audio della partenza; [done] riceve false se non è partita (il video, se c'è, va scartato). La partenza vera passa dalla coda del motore. */
    private fun beginAudio(newFromPlayer: Boolean, done: (Boolean) -> Unit) {
        if (!host.engineRunning) { done(false); return }
        val rate = engineRate()
        var s = session
        // ogni registrazione va su una sessione nuova: mai sopra quella appena registrata (si riusa solo una sessione ancora vuota)
        if (newFromPlayer || s == null || !s.isEmpty) s = newSession()
        if (!s.isEmpty && s.rate != rate) {
            host.message(T.s(R.string.session_at_0_audio_now, khz(s.rate), khz(rate)))
            done(false); return
        }
        if (s.isEmpty && s.rate != rate) s = s.copy(rate = rate).also { update(it) }
        val now = System.currentTimeMillis()
        val id = "t$now"
        overdub = !s.isEmpty
        // inizio previsto (il motore lo conferma al campione): serve solo a recuperare una take interrotta
        val expectedStart = if (overdub) (position * rate).roundToLong() else 0L
        val take = Take(
            id = id, name = Sessions.nextTakeName(s), di = "${id}_di.wav", wet = "${id}_wet.wav",
            start = expectedStart, frames = 0, latency = latencyFrames(rate), created = now, recording = true,
        )
        val d = dirOf(s).apply { mkdirs() }
        recWithBase = !overdub && player.fileName != null
        val basePath = if (recWithBase) File(d, "base.wav").absolutePath else ""
        if (overdub) {
            // si sente la sessione (senza ri-amplificazione: la catena serve alla chitarra dal vivo); il player tace
            player.setPlaying(false)
            pushLayout(force = true, allowReamp = false)
        } else {
            NativeEngine.nativeSessionSetPlaying(false)
        }
        update(s.copy(takes = s.takes + take))
        val diPath = File(d, take.di!!).absolutePath
        val wetPath = File(d, take.wet!!).absolutePath
        val over = overdub
        audioStarting = true
        startCancelled = false
        // il layout (se sovraincisione) è già in coda prima di questo comando: l'ordine è garantito. Il thread principale non aspetta.
        engineQ.submit("avvio registrazione", op = { NativeEngine.nativeRecStart(diPath, wetPath, basePath, over) }) { r ->
            audioStarting = false
            val err = r.getOrElse { it.message ?: "?" }
            if (err.isNotEmpty()) {
                update(s)
                File(diPath).delete(); File(wetPath).delete()
                host.message(err)
                done(false)
            } else {
                recTakeId = id
                recording = true
                if (over) NativeEngine.nativeSessionSetPlaying(true)
                else if (recWithBase && !player.playing) { player.setPlaying(true); startedPlayer = true } else startedPlayer = false
                done(true)
                // Stop (o spegnimento del motore) arrivato mentre la partenza era in coda: la take parte e si chiude subito, salvata come le altre
                if (startCancelled) { startCancelled = false; stopRecording() }
            }
        }
    }

    fun stopRecording() {
        if (audioStarting) { startCancelled = true; return }
        if (recTakeId == null && !recording) return
        val out = DoubleArray(5)
        NativeEngine.nativeRecStop(out)
        NativeEngine.nativeRecGetState(recBuf)
        val audioStartMicros = recBuf[RecStat.START_MICROS].toLong()
        recording = false
        val frames = out[0].toLong()
        val start = out[1].toLong()
        val lost = out[2].toLong()
        val basePeak = out[4]
        if (overdub) NativeEngine.nativeSessionSetPlaying(false)
        if (startedPlayer) { player.setPlaying(false); startedPlayer = false }
        val s = session
        val id = recTakeId
        recTakeId = null
        if (s == null || id == null) { dropVideo(); return }
        val d = dirOf(s)
        val take = s.takes.firstOrNull { it.id == id }
        if (take == null) { dropVideo(); return }
        if (frames <= 0) {
            take.di?.let { File(d, it).delete() }; take.wet?.let { File(d, it).delete() }
            if (recWithBase) File(d, "base.wav").delete()
            update(s.copy(takes = s.takes.filter { it.id != id }), relayout = true)
            dropVideo()
            host.message(T.s(R.string.nothing_recorded))
            return
        }
        var next = s.withTake(take.copy(frames = frames, start = start, lost = lost, recording = false))
        if (recWithBase) {
            next = if (basePeak > 1e-5) {
                next.copy(
                    base = BaseTrack(
                        "base.wav", frames, player.fileName, player.speed, player.semitones, player.cents,
                    ),
                )
            } else {
                File(d, "base.wav").delete() // la base non ha suonato: niente traccia vuota
                next
            }
        }
        recWithBase = false
        // la nuova take ripulisce la cache delle forme d'onda per i suoi file
        waveforms = waveforms - listOf("${d.absolutePath}/${take.di}", "${d.absolutePath}/${take.wet}", "${d.absolutePath}/base.wav")
        update(next, relayout = true)
        host.message(
            if (lost > 0) T.s(R.string.recording_saved_but_disk_couldnt)
            else T.s(R.string.s_0_saved_1, take.name, formatSec(frames.toDouble() / s.rate)) + if (filmThisTake) T.s(R.string.closing_video) else "",
        )
        if (filmThisTake) {
            pendingTakeVideo = PendingVideo(s.id, id, VideoSync.rawLeadMs(audioStartMicros, videoStartNs), video.settings.turns)
            val early = earlyVideo
            earlyVideo = null
            if (early != null) finishVideo(early)
            else {
                video.stop()
                // se la camera non chiude il file entro 15 s la take resta senza video
                main.postDelayed({
                    if (pendingTakeVideo?.takeId == id) {
                        pendingTakeVideo = null
                        filmThisTake = false
                        host.message(T.s(R.string.video_didnt_close_take_stays))
                    }
                }, 15_000L)
            }
        }
    }

    fun toggleRecording() = if (recording || audioStarting) stopRecording() else startRecording()

    /** Il motore sta per fermarsi (spegnimento, chiamata, chiusura): si salva tutto. */
    fun onEngineStopping() {
        if (videoStarting) { videoStarting = false; dropVideo() }
        if (audioStarting) startCancelled = true
        if (recording) stopRecording()
        stopTransport()
        if (probing) { NativeEngine.nativeLatencyProbeCancel(); probing = false }
    }

    private fun latencyFrames(rate: Int): Long =
        Sessions.latencyFrames(measuredLatency(rate), host.estimatedLatencyMs, rate)

    // ================================================================================ riproduzione

    fun togglePlay() {
        if (recording) return
        val s = session ?: return
        if (s.isEmpty) return
        if (playing) { NativeEngine.nativeSessionSetPlaying(false); return }
        if (!host.engineRunning) { host.message(T.s(R.string.turn_on_audio_listen)); return }
        if (s.rate != engineRate()) { host.message(T.s(R.string.session_at_0_audio_now_2, khz(s.rate), khz(engineRate()))); return }
        player.setPlaying(false) // la base della sessione è già registrata: niente doppioni
        pushLayout()
        if (position >= s.lengthSeconds - 0.05) seek(0.0)
        NativeEngine.nativeSessionSetPlaying(true)
    }

    fun seek(seconds: Double) {
        val s = session ?: return
        val t = seconds.coerceIn(0.0, max(0.0, s.lengthSeconds))
        position = t
        NativeEngine.nativeSessionSeek((t * s.rate).roundToLong())
    }

    fun skip(sec: Double) = seek(position + sec)

    /**
     * Torna all'inizio: della sessione, oppure della base del Player (con un loop A-B, all'inizio della zona A).
     * Non durante la registrazione.
     */
    fun restart() {
        if (recording) return
        val s = session
        if (s != null && !s.isEmpty) seek(0.0)
        else if (player.fileName != null) { if (player.loopA != null && player.loopB != null) player.goToA() else player.seek(0.0) }
    }

    private fun stopTransport() { NativeEngine.nativeSessionSetPlaying(false) }

    // ================================================================================ tracce

    fun setTakeGain(id: String, gain: Float) = editTake(id) { it.copy(gain = gain.coerceIn(0f, 2f)) }
    fun toggleTakeMute(id: String) = editTake(id) { it.copy(mute = !it.mute) }
    fun renameTake(id: String, name: String) = editTake(id, live = false) { it.copy(name = name.trim().ifEmpty { it.name }) }

    /** Solo questa take (le altre zittite); di nuovo = tutte attive. */
    fun soloTake(id: String) {
        val s = session ?: return
        val already = s.takes.all { (it.id == id) != it.mute }
        val next = s.copy(takes = s.takes.map { it.copy(mute = if (already) false else it.id != id) })
        update(next)
        next.takes.forEach { applyTrack(it.id, it.gain, it.mute) }
    }

    fun setBaseGain(gain: Float) { val s = session ?: return; val b = s.base ?: return; update(s.copy(base = b.copy(gain = gain.coerceIn(0f, 2f)))); applyTrack(null, gain, b.mute) }
    fun toggleBaseMute() { val s = session ?: return; val b = s.base ?: return; update(s.copy(base = b.copy(mute = !b.mute))); applyTrack(null, b.gain, !b.mute) }

    private fun editTake(id: String, live: Boolean = true, f: (Take) -> Take) {
        val s = session ?: return
        val t = s.takes.firstOrNull { it.id == id } ?: return
        val n = f(t)
        update(s.withTake(n))
        if (live) applyTrack(id, n.gain, n.mute)
    }

    private fun applyTrack(takeId: String?, gain: Float, mute: Boolean) {
        val i = indexOf(takeId)
        if (i >= 0) NativeEngine.nativeSessionSetTrack(i, gain, mute)
    }

    fun deleteTake(id: String) {
        if (recording) return
        val s = session ?: return
        val t = s.takes.firstOrNull { it.id == id } ?: return
        stopTransport()
        val d = dirOf(s)
        t.di?.let { File(d, it).delete() }; t.wet?.let { File(d, it).delete() }; t.video?.let { File(d, it).delete() }
        if (videoTake?.id == id) closeVideo()
        update(s.copy(takes = s.takes.filter { it.id != id }, reamp = s.reamp.takeIf { it != id }), relayout = true)
    }

    fun deleteBase() {
        if (recording) return
        val s = session ?: return
        val b = s.base ?: return
        stopTransport()
        File(dirOf(s), b.file).delete()
        update(s.copy(base = null), relayout = true)
    }

    /** Ri-amplifica la take (la sua DI passa dall'ampli e dagli effetti attuali); di nuovo = torna la registrata. */
    fun toggleReamp(id: String) {
        val s = session ?: return
        val next = s.copy(reamp = if (s.reamp == id) null else id)
        update(next, relayout = true)
        if (next.reamp != null) host.message(T.s(R.string.clean_guitar_goes_through_current))
    }

    fun nudgeAlign(deltaMs: Float) {
        val s = session ?: return
        update(s.copy(alignMs = ((s.alignMs + deltaMs) * 10f).roundToInt() / 10f), relayout = true)
    }

    // ================================================================================ video

    /** Scarta la ripresa in corso (o già finita) di questa take: la registrazione audio non è partita o è vuota. */
    private fun dropVideo() {
        val early = earlyVideo
        earlyVideo = null
        filmThisTake = false
        pendingTakeVideo = null
        if (early != null) { early.file.delete(); return }
        if (video.filming) { videoDiscard = true; video.stop() }
    }

    /** La camera ha chiuso il file (dopo lo stop, oppure di sua iniziativa). */
    private fun onVideoEnded(out: VideoRecorder.Outcome) {
        when {
            videoDiscard -> { videoDiscard = false; filmThisTake = false; videoStarting = false; out.file.delete() }
            pendingTakeVideo != null -> finishVideo(out) // il caso normale: dopo lo stop
            recording -> {
                // la camera si è fermata (app in secondo piano, spazio finito…): si ferma anche l'audio e la take si chiude col video avuto
                earlyVideo = out
                stopRecording()
                host.message(T.s(R.string.filming_was_interrupted_recording_stop))
            }
            videoStarting -> {
                videoStarting = false
                filmThisTake = false
                out.file.delete()
                host.message(T.s(R.string.camera_didnt_start_0, out.reason ?: "errore"))
            }
            else -> out.file.delete()
        }
    }

    /** Aggiorna una sessione senza cambiare quella aperta nella pagina. */
    private fun commit(s: Session) {
        if (session?.id == s.id) update(s)
        else { write(s); sessions = sessions.map { if (it.id == s.id) s else it } }
    }

    /** Il video è pronto: lo si sposta nella cartella della sessione e lo si lega alla take. */
    private fun finishVideo(out: VideoRecorder.Outcome) {
        val pv = pendingTakeVideo
        pendingTakeVideo = null
        filmThisTake = false
        if (pv == null) { out.file.delete(); return }
        if (!out.ok) { out.file.delete(); host.message(T.s(R.string.take_saved_but_without_video, out.reason ?: "errore")); return }
        val s = sessions.firstOrNull { it.id == pv.sessionId }
        val t = s?.takes?.firstOrNull { it.id == pv.takeId }
        if (s == null || t == null) { out.file.delete(); return }
        val name = "${pv.takeId}_video.mp4"
        val dest = File(dirOf(s), name)
        val moved = out.file.renameTo(dest) || runCatching { out.file.copyTo(dest, overwrite = true); out.file.delete(); true }.getOrDefault(false)
        if (!moved) { out.file.delete(); host.message(T.s(R.string.video_not_saved)); return }
        commit(s.withTake(t.copy(video = name, videoLeadMs = pv.rawLeadMs, videoTurns = pv.turns)))
        videoOffer = pv.takeId
        host.message(T.s(R.string.s_0_saved_with_video, t.name))
    }

    /** Apre il video di una take: prepara il file con il suono del motore (mix attuale della sessione) e lo mostra. */
    fun openVideo(takeId: String) {
        val s = session ?: return
        val t = s.takes.firstOrNull { it.id == takeId }
        val f = t?.video?.let { File(dirOf(s), it) }
        if (t == null || f == null || !f.exists()) { host.message(T.s(R.string.video_not_found)); videoOffer = null; return }
        videoOffer = null
        videoTake = t
        videoFile = null
        videoError = null
        buildVideo()
    }

    fun closeVideo() {
        videoOffer = null
        if (videoBuilding) { videoDirty = false; NativeEngine.nativeRenderCancel() }
        videoTake = null
        videoFile = null
        videoError = null
        if (!videoBuilding) cleanVideoCache()
    }

    private fun cleanVideoCache() {
        File(context.cacheDir, "video").deleteRecursively()
        mixCache = null
        aacCache = null
        savedVideos.clear()
    }

    /** La messa a punto della sincronia è cambiata: si rifà il montaggio (il mix è già pronto, dura pochi secondi). */
    fun setVideoNudge(ms: Int) {
        video.setNudge(ms)
        if (videoTake != null) buildVideo()
    }

    /**
     * Ruota il video a quarti di giro (orario): si ricorda nella take. Con [rebuild] si rifà subito il montaggio (senza
     * ricalcolare il suono); la finestra del video lo evita e rielabora una sola volta, quando si salva o si condivide.
     */
    fun setVideoTurns(turns: Int, rebuild: Boolean = true) {
        val s = session ?: return
        val t = videoTake ?: return
        val n = VideoTurn.normalize(turns)
        if (n == t.videoTurns) return
        val moved = t.copy(videoTurns = n)
        videoTake = moved
        commit(s.withTake(moved))
        if (rebuild) buildVideo()
    }

    private var videoDirty = false
    /** Salvataggio richiesto mentre il montaggio con la nuova rotazione era ancora da fare: parte appena è pronto (true = condividi). */
    private var pendingSave: Boolean? = null

    /** Mix della sessione + video → un solo MP4 in cache. Il video passa com'è; il suono è quello registrato dal motore. */
    private fun buildVideo() {
        val s = session ?: return
        val t = videoTake ?: return
        if (videoBuilding) { videoDirty = true; return }
        if (recording || exporting) { videoError = T.s(R.string.wait_for_other_operation_finish); return }
        val vfile = File(dirOf(s), t.video ?: return)
        videoBuilding = true
        videoDirty = false
        videoProgress = 0f
        videoError = null
        val nudge = video.settings.nudgeMs
        val dir = dirPath(s)
        val work = File(context.cacheDir, "video").apply { mkdirs() }
        val seq = ++videoSeq
        thread(name = "rec-video") {
            var result: File? = null
            var error: String? = null
            try {
                // la rotazione non cambia il suono: non entra nella chiave del mix
                val key = t.id + "/" + Sessions.toJson(s.copy(takes = s.takes.map { it.copy(videoTurns = 0) })).hashCode()
                var mix = mixCache?.takeIf { it.first == key && it.second.exists() }?.second
                if (mix == null) {
                    val raw = File(work, "mix.wav")
                    raw.delete()
                    val json = Sessions.renderJson(s, dir, raw.absolutePath, Sessions.Content.MIX, "float32")
                    val poller = thread(name = "rec-progress") {
                        while (true) {
                            val p = NativeEngine.nativeRenderProgress()
                            main.post { videoProgress = 0.5f * p }
                            try { Thread.sleep(150) } catch (e: InterruptedException) { break }
                        }
                    }
                    val err = NativeEngine.nativeRender(json)
                    poller.interrupt()
                    if (err.isNotEmpty()) throw IOException(err)
                    mix = raw
                    mixCache = key to raw
                }
                // dove comincia il suono rispetto al primo fotogramma: silenzio davanti, o inizio del suono tolto
                val delay = VideoSync.audioDelayMs(t.videoLeadMs, t.latency, s.rate, nudge)
                val cut = VideoSync.cut(delay, s.rate)
                // il suono AAC si rifà solo se cambia qualcosa del suono (non con la sola rotazione)
                val aacKey = "$key|${cut.padFrames}|${cut.skipFrames}"
                var aac = aacCache?.takeIf { it.first == aacKey && it.second.exists() }?.second
                if (aac == null) {
                    val enc = File(work, "mix.m4a")
                    enc.delete()
                    M4aEncoder.encode(
                        mix, enc,
                        skipFrames = t.start + cut.skipFrames, maxFrames = (t.frames - cut.skipFrames).coerceAtLeast(0L), padFrames = cut.padFrames,
                    ) { p -> main.post { videoProgress = 0.5f + 0.3f * p } }
                    aac = enc
                    aacCache = aacKey to enc
                }
                val out = File(work, "video_$seq.mp4")
                out.delete()
                VideoMuxer.mux(vfile, aac, out, t.videoTurns) { p -> main.post { videoProgress = 0.8f + 0.2f * p } }
                result = out
            } catch (e: Exception) {
                error = e.message ?: e.toString()
            }
            main.post {
                videoBuilding = false
                val shown = videoTake
                if (shown == null) { result?.delete(); cleanVideoCache(); return@post }
                if (shown.id != t.id) { result?.delete(); buildVideo(); return@post } // nel frattempo si è aperto un altro video
                if (result != null) {
                    videoFile?.takeIf { it != result }?.let { old -> savedVideos.remove(old); old.delete() }
                    videoFile = result
                    videoFileTurns = t.videoTurns
                    videoError = null
                } else {
                    videoError = if (error == "annullato") null else T.s(R.string.video_not_prepared_0, error)
                    pendingSave = null
                }
                if (videoDirty) buildVideo()
                else pendingSave?.let { pendingSave = null; if (result != null) saveVideo(it) }
            }
        }
    }

    /** Salva il video in Film/NamA2OnAndroid (visibile nella Galleria) e, con [share], apre la condivisione. */
    fun saveVideo(share: Boolean, turns: Int? = null) {
        val t = videoTake ?: return
        if (turns != null) {
            val n = VideoTurn.normalize(turns)
            if (n != t.videoTurns) setVideoTurns(n, rebuild = false)
            // il file pronto ha un'altra rotazione: si rielabora UNA volta e si salva appena è pronto
            if (n != videoFileTurns) { pendingSave = share; buildVideo(); return }
        }
        val f = videoFile ?: return
        val s = session ?: return
        val name = Sessions.safeFileName(s.name + " - " + t.name)
        thread(name = "rec-video-save") {
            val uri = savedVideos[f] ?: VideoStore.saveToMovies(context, f, name)
            main.post {
                if (uri == null) { host.message(T.s(R.string.couldnt_save_video)); return@post }
                if (savedVideos[f] == null) host.message(T.s(R.string.video_saved_in_movies_folder))
                savedVideos[f] = uri
                if (share) {
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "video/mp4"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    runCatching { context.startActivity(Intent.createChooser(send, T.s(R.string.share_video))) }
                        .onFailure { host.message(T.s(R.string.no_app_share_with)) }
                }
            }
        }
    }

    // ================================================================================ forme d'onda

    private fun loadWave(path: String) {
        if (waveforms.containsKey(path) || !waveLoading.add(path)) return
        val rate = session?.rate ?: 48000
        thread(name = "rec-peaks") {
            val p = NativeEngine.nativeWavPeaks(path, max(1, rate / 100))
            main.post {
                waveLoading.remove(path)
                if (p != null) waveforms = waveforms + (path to Waveform(p, p.size, 0.01))
            }
        }
    }

    fun waveFor(s: Session, file: String?): Waveform? = file?.let { waveforms["${dirPath(s)}/$it"] }

    // ================================================================================ latenza

    private fun latencyKey(rate: Int) = "rec_lat_${host.outputName}_$rate"

    /** Ritardo misurato con la prova del clic per la scheda attuale (frame), o null. */
    fun measuredLatency(rate: Int = engineRate()): Long? = prefs.getLong(latencyKey(rate), -1L).takeIf { it >= 0 }

    /** Latenza che verrà usata per la prossima take (ms) e da dove viene. */
    fun latencyInfo(): Pair<Float, Boolean> {
        latencyVersion // dipendenza Compose
        val rate = engineRate()
        val m = measuredLatency(rate)
        return if (m != null) (m * 1000f / rate) to true else host.estimatedLatencyMs to false
    }

    fun startProbe() {
        if (!host.engineRunning) { host.message(T.s(R.string.turn_on_audio_measure)); return }
        if (recording || playing) return
        player.setPlaying(false)
        NativeEngine.nativeLatencyProbeStart()
        probing = true
    }

    fun cancelProbe() { NativeEngine.nativeLatencyProbeCancel(); probing = false }

    fun forgetMeasuredLatency() { prefs.edit().remove(latencyKey(engineRate())).apply(); latencyVersion++ }

    private fun pollProbe() {
        NativeEngine.nativeLatencyProbeState(probeBuf)
        when (probeBuf[0].toInt()) {
            2 -> {
                probing = false
                val rate = engineRate()
                val frames = probeBuf[1].toLong()
                prefs.edit().putLong(latencyKey(rate), frames).apply()
                latencyVersion++
                host.message(T.s(R.string.measured_latency_0_ms_1, "%.1f".format(frames * 1000.0 / rate), host.outputName))
            }
            3 -> {
                probing = false
                host.message(
                    if (probeBuf[2] < 4) T.s(R.string.no_click_received_connect_output)
                    else T.s(R.string.unstable_measurement_try_again_with),
                )
            }
            0 -> probing = false
        }
    }

    // ================================================================================ esportazione

    enum class Format(val label: String, val ext: String, val mime: String) { WAV("WAV 24 bit", "wav", "audio/wav"), M4A("M4A (AAC)", "m4a", "audio/mp4") }

    /** [content]: cosa esportare; [stems] = tracce separate (base, chitarre, DI) in una cartella. */
    fun export(content: Sessions.Content, format: Format, stems: Boolean = false) {
        val s = session ?: return
        if (exporting || recording || videoBuilding) return
        if (s.isEmpty) { host.message(T.s(R.string.empty_session)); return }
        exporting = true
        exportProgress = 0f
        val dir = dirPath(s)
        val tmpDir = File(context.cacheDir, "export").apply { deleteRecursively(); mkdirs() }
        val baseName = Sessions.safeFileName(s.name)
        thread(name = "rec-export") {
            val results = ArrayList<Pair<File, String>>()
            var error: String? = null
            try {
                val jobs = ArrayList<Triple<Sessions.Content, String?, String>>() // contenuto, take, nome
                if (!stems) {
                    val suffix = when (content) { Sessions.Content.MIX -> ""; Sessions.Content.GUITAR -> T.s(R.string.guitar); Sessions.Content.BASE -> T.s(R.string.backing_3); Sessions.Content.DI -> " - DI" }
                    jobs += Triple(content, null, baseName + suffix)
                } else {
                    if (s.base != null) jobs += Triple(Sessions.Content.BASE, null, T.s(R.string.s_0_backing, baseName))
                    for (t in s.takes.filter { !it.recording }) {
                        jobs += Triple(Sessions.Content.GUITAR, t.id, "$baseName - ${Sessions.safeFileName(t.name)}")
                        if (t.di != null) jobs += Triple(Sessions.Content.DI, t.id, "$baseName - ${Sessions.safeFileName(t.name)} DI")
                    }
                }
                for ((k, job) in jobs.withIndex()) {
                    val (c, takeId, name) = job
                    main.post { exportLabel = if (jobs.size > 1) "${k + 1} di ${jobs.size}: $name" else name }
                    // una take alla volta: le altre zittite
                    val one = if (takeId != null && c == Sessions.Content.GUITAR) s.copy(takes = s.takes.map { it.copy(mute = it.id != takeId) }) else s
                    val raw = File(tmpDir, "r$k.wav")
                    val fmt = if (format == Format.WAV) "pcm24" else "float32"
                    val json = Sessions.renderJson(one, dir, raw.absolutePath, c, fmt, takeId, channels = if (c == Sessions.Content.DI) 1 else 2)
                    val poller = thread(name = "rec-progress") {
                        while (true) {
                            val p = NativeEngine.nativeRenderProgress()
                            main.post { exportProgress = ((k + p * if (format == Format.M4A) 0.6f else 1f) / jobs.size).coerceIn(0f, 1f) }
                            try { Thread.sleep(150) } catch (e: InterruptedException) { break }
                        }
                    }
                    val err = NativeEngine.nativeRender(json)
                    poller.interrupt()
                    if (err.isNotEmpty()) { error = err; break }
                    val file = if (format == Format.M4A) {
                        val m4a = File(tmpDir, "r$k.m4a")
                        M4aEncoder.encode(raw, m4a) { p -> main.post { exportProgress = ((k + 0.6f + 0.4f * p) / jobs.size).coerceIn(0f, 1f) } }
                        raw.delete()
                        m4a
                    } else raw
                    results += file to "$name.${format.ext}"
                }
            } catch (e: Exception) {
                error = e.message ?: e.toString()
            }
            main.post {
                exporting = false
                exportLabel = ""
                val err = error
                when {
                    err == "annullato" -> { tmpDir.deleteRecursively(); host.message(T.s(R.string.export_cancelled)) }
                    err != null -> { tmpDir.deleteRecursively(); host.message(T.s(R.string.export_failed_0, err)) }
                    results.size == 1 -> host.saveExport(results[0].first, results[0].second, format.mime)
                    else -> host.saveExportFolder(results)
                }
            }
        }
    }

    fun cancelExport() = NativeEngine.nativeRenderCancel()

    /** Riepilogo per il rapporto di diagnosi. */
    fun diagnosticText(): String = buildString {
        val s = session
        append("Registrazione: ").append(if (recording) "in corso" else "ferma")
        append(", sessioni ").append(sessions.size)
        if (s != null) append(", corrente «").append(s.name).append("» ").append(khz(s.rate)).append(", take ").append(s.takes.size)
            .append(if (s.base != null) ", base" else "").append(", lunghezza ").append(formatSec(s.lengthSeconds))
        val (ms, measured) = latencyInfo()
        append(", latenza ").append("%.1f".format(ms)).append(" ms ").append(if (measured) "misurata" else "stimata")
        append(", spazio libero ").append(context.filesDir.usableSpace / (1024 * 1024)).append(" MB")
        val v = video.settings
        append("\nVideo: ").append(if (v.enabled) "acceso" else "spento").append(", ").append(if (v.front) "frontale" else "posteriore")
            .append(", ").append(v.quality.label).append(" ").append(v.fps).append(" fps, sincronia ").append(v.nudgeMs).append(" ms")
            .append(", camera ").append(if (!video.hasPermission) "senza permesso" else if (video.cameraReady) "pronta" else "spenta")
    }

    companion object {
        const val MIN_FREE_BYTES = 300L * 1024 * 1024
        fun khz(rate: Int): String = if (rate % 1000 == 0) "${rate / 1000} kHz" else "%.1f kHz".format(rate / 1000f)
        fun formatSec(sec: Double): String {
            val t = sec.roundToLong().coerceAtLeast(0)
            return "%d:%02d".format(t / 60, t % 60)
        }
    }
}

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
import org.nama2.android.diag.AppLog
import org.nama2.android.playalong.BeatGrid
import org.nama2.android.playalong.Metronome
import org.nama2.android.playalong.PlayerController
import org.nama2.android.playalong.SavedLoop
import org.nama2.android.playalong.TrackAnalysis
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
    /** Col driver USB dell'app: coda e scorta del driver adesso (frame), che fanno parte della latenza e possono cambiare. 0 altrimenti. */
    val usbPathFrames: Int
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

    /** Metronomo (§7z39): segue la sessione o il brano che suonano; il loop sul metronomo parte da qui. */
    val metronome = Metronome(prefs)

    // ---- loop della sessione e giri registrati sul loop (DECISIONI §7z38) ----
    /** Il loop della sessione per la scheda Loop. */
    val sessionLoop: SessionLoop by lazy { SessionLoop(this, player) }
    /** Battiti della base della sessione aperta (loop a battute); null = non noti. */
    var sessionGrid by mutableStateOf<BeatGrid?>(null); private set
    private var gridFor: String? = null
    private val gridTried = HashSet<String>()
    /** Rec con un loop acceso: 0 = un giro e basta, 1 = overdub continuo (un giro dopo l'altro, ognuno uno strato). */
    var loopRecMode by mutableIntStateOf(prefs.getInt("rec_loop_mode", 0)); private set
    /** Registrazione su un loop: in attesa di A; giro in registrazione (1, 2, …; 0 = nessuno); strati tenuti finora. */
    var loopWaiting by mutableStateOf(false); private set
    var loopPass by mutableIntStateOf(0); private set
    var loopLayers by mutableIntStateOf(0); private set
    private var job: LoopJob? = null
    /** Si sta registrando sul loop (in attesa di A, un giro o l'overdub continuo): la barra del loop mostra giro e layer. */
    val loopRecording: Boolean get() = recording && job != null
    private val passBounds = LongArray(256)
    private val passClocks = LongArray(256)
    private val passPeaks = FloatArray(512)

    /**
     * Registrazione su un loop in corso: un file DI e uno di chitarra per tutti i giri; ogni giro è uno strato (una take che
     * usa il suo tratto dei file). Dal Player: la base è il giro del brano, poi la sessione prende il posto del Player.
     */
    private class LoopJob(
        val sessionId: String,
        val fromPlayer: Boolean,
        val continuous: Boolean,
        val group: String,
        val di: String,
        val wet: String,
        val latency: Long,
        var loopA: Long,
        var loopLen: Long,
        val songA: Double,
        val songB: Double,
        val speed: Float,
        val semitones: Int,
        val cents: Int,
        val source: String?,
        val songGrid: BeatGrid?,
        /** Loop sul metronomo (§7z39): se non resta niente la sessione torna vuota. */
        val metronome: Boolean,
    ) {
        /** Take di ogni giro (null = giro vuoto, scartato). */
        val layers = ArrayList<String?>()
        val clocks = ArrayList<Long>()
        var handedOff = false
    }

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
            else t.copy(frames = frames, start = if (t.isLayer || t.group != null) t.start else max(0L, t.start), recording = false)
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
        val name = T.s(R.string.recording) + SimpleDateFormat("d MMM HH:mm", Locale.getDefault()).format(Date(now))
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
        pushSessionLoop(s)
        ensureGrid(s)
        val j = job?.takeIf { it.sessionId == s.id }
        val tracks = Sessions.layout(s, dirPath(s), allowReamp && j == null) + jobTracks(s, j)
        val json = Sessions.layoutJson(s.rate, tracks)
        if (!force && json == layoutKey) return
        // sul thread del motore (prende il mutex di controllo); l'esito torna qui. L'ordine con avvio/arresto è quello delle chiamate.
        engineQ.submit("layout sessione", op = { NativeEngine.nativeSessionSetLayout(json) }) { r ->
            val err = r.getOrElse { it.message ?: "" }
            if (err.isNotEmpty()) host.message(T.s(R.string.session_0, err))
        }
        layoutTracks = tracks
        layoutKey = json
        // strati del loop: solo il loro tratto del file; i file ancora in scrittura dopo
        tracks.forEach { t -> if (!t.growing) loadWave(t.path, t.fileFrom, if (t.fileTo > 0) t.fileTo else -1L) }
    }

    /**
     * Tracce della registrazione sul loop in corso: la base del giro del Player (finché non è nella sessione) e gli strati
     * ancora in scrittura, che suonano dal giro dopo il loro (il primo giro del Player suona subito con la sessione).
     */
    private fun jobTracks(s: Session, j: LoopJob?): List<LayoutTrack> {
        if (j == null) return emptyList()
        val dir = dirPath(s)
        val out = ArrayList<LayoutTrack>()
        if (j.fromPlayer && s.base == null) out += LayoutTrack(null, "$dir/base.wav", 0, 0, 1f, false, false, growing = true)
        val align = s.alignFrames()
        for ((i, id) in j.layers.withIndex()) {
            val t = s.takes.firstOrNull { it.id == id } ?: continue
            if (!t.recording) continue // giro chiuso: è nel layout normale
            val lat = t.latency + align
            val range = if (t.isLayer) Sessions.layerRange(t, lat) else max(0L, t.segStart - Sessions.PRE_FRAMES) to 0L
            val active = if (j.fromPlayer && i == 0) null else j.clocks[i] + j.loopLen
            out += LayoutTrack(t.id, "$dir/${t.wet}", t.start, lat, t.gain, t.mute, false, growing = true, activeFrom = active,
                fileFrom = range.first, fileTo = range.second)
        }
        return out
    }

    private fun pushSessionLoop(s: Session) {
        // durante il primo giro dal Player il loop della sessione lo decide il motore, al passaggio
        if (job?.let { it.fromPlayer && !it.handedOff && it.sessionId == s.id } == true) return
        NativeEngine.nativeSessionSetLoop(s.loopA, s.loopB, s.loopOn && s.hasLoop)
    }

    private fun trackCount(s: Session): Int = (if (s.base != null) 1 else 0) + s.takes.size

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
        if (job != null && recording) pollLoop()
        followMetronome()
    }

    /** Il metronomo prende il tempo della sessione (se si vede e se ne conoscono i battiti) o del brano. */
    private fun followMetronome() {
        val s = session
        val sg = sessionGrid
        val pg = player.grid
        when {
            s != null && !s.isEmpty && !playerPass ->
                if (sg != null && sg.bpm > 0) metronome.follow(sg.bpm, sg.meter, always = s.grid?.metronome == true) else metronome.follow(0.0, 0)
            pg != null && player.targetBpm > 0 -> metronome.follow(player.targetBpm, pg.meter)
            else -> metronome.follow(0.0, 0)
        }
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
        val target = if (newFromPlayer) 0 else loopTarget()
        if (target != 0) { beginLoop(target); return }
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
        if (job != null) { stopLoopRecording(); return }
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
        // registrazione libera con il clic: i battiti del metronomo diventano quelli della sessione, così suona a tempo
        // anche riascoltando e il loop si aggancia alle battute (§7z39)
        if (!recWithBase && !overdub && next.grid == null) {
            val m = DoubleArray(5)
            NativeEngine.nativeRecMetronome(m)
            if (m[0] > 0.5) Sessions.metronomeGrid(m[1], m[2].toLong(), m[3], m[4].toInt(), frames, s.rate)?.let { next = next.copy(grid = it) }
        }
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

    /** Latenza andata e ritorno in frame alla frequenza del motore (misurata o stimata): la usa anche la loop station. */
    fun roundTripFrames(): Long = latencyFrames(engineRate())

    // ================================================================================ loop station (§7z43)

    /** Il WAV di una sessione nuova col loop della loop station ([now] = istante della sessione, anche il suo id). */
    fun loopSessionFile(now: Long): File = File(File(root, "s$now").apply { mkdirs() }, Sessions.LOOP_FILE)

    /**
     * Il loop è scritto in [loopSessionFile]: una sessione nuova con il loop come take (solo la chitarra elaborata, già
     * allineata), loop A-B acceso su tutto il giro e, se era sul metronomo, i suoi battiti (il clic li segue). Non diventa la
     * sessione corrente: si apre da Studio.
     */
    fun addLoopSession(now: Long, frames: Long, rate: Int, bpm: Double, meter: Int): Session {
        val s = Sessions.loopSession(now, T.s(R.string.loop_session_name_0, SimpleDateFormat("d MMM HH:mm", Locale.getDefault()).format(Date(now))),
            T.s(R.string.loop_take_name), frames, rate, bpm, meter)
        write(s)
        sessions = (listOf(s) + sessions.filter { it.id != s.id }).sortedByDescending { it.created }
        return s
    }

    /** Salvataggio del loop non riuscito: via la cartella. */
    fun discardLoopSession(now: Long) { File(root, "s$now").deleteRecursively() }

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
        val a = sessionLoop.loopA
        val b = sessionLoop.loopB
        if (s.loopOn && a != null && b != null && (position < a - sessionLoop.prerollSeconds() - 0.05 || position >= b)) sessionLoop.goToA()
        else if (position >= s.lengthSeconds - 0.05) seek(0.0)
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
        if (s != null && !s.isEmpty) { if (s.loopOn && s.hasLoop) sessionLoop.goToA() else seek(0.0) }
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
        val s = session ?: return
        val t = s.takes.firstOrNull { it.id == id } ?: return
        // durante l'overdub continuo si possono togliere gli strati già chiusi; per il resto, non mentre si registra
        if (recording && (t.recording || !t.isLayer)) return
        if (!t.isLayer) stopTransport() // uno strato del loop si toglie al volo: il loop continua
        removeTake(s, t)
    }

    /** Toglie la take (e i suoi file, se nessun'altra take li usa: gli strati dello stesso overdub li condividono). */
    private fun removeTake(s: Session, t: Take) {
        val d = dirOf(s)
        val inUse = Sessions.filesInUse(s, t.id)
        listOfNotNull(t.di, t.wet, t.video).filter { it !in inUse }.forEach { File(d, it).delete() }
        if (videoTake?.id == t.id) closeVideo()
        update(s.copy(takes = s.takes.filter { it.id != t.id }, reamp = s.reamp.takeIf { it != t.id }), relayout = true)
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

    private fun waveKey(path: String, from: Long, to: Long) = if (from <= 0L && to < 0L) path else "$path#$from-$to"

    /** Picchi e valori efficaci (la stessa scala dell'onda del Player, §7z38): del file intero o di un tratto (strato del loop). */
    private fun loadWave(path: String, from: Long = 0L, to: Long = -1L) {
        val key = waveKey(path, from, to)
        if (waveforms.containsKey(key) || !waveLoading.add(key)) return
        val rate = session?.rate ?: 48000
        thread(name = "rec-peaks") {
            val v = NativeEngine.nativeWavLevels(path, max(1, rate / 100), from, to)
            main.post {
                waveLoading.remove(key)
                if (v != null) {
                    val n = v.size / 2
                    waveforms = waveforms + (key to Waveform(v.copyOfRange(0, n), n, 0.01, v.copyOfRange(n, 2 * n)))
                }
            }
        }
    }

    fun waveFor(s: Session, file: String?): Waveform? = file?.let { waveforms["${dirPath(s)}/$it"] }

    /** Onda di una take: del suo tratto, se è uno strato del loop (comincia [Sessions.layerRange] frame dopo l'inizio del file). */
    fun waveFor(s: Session, t: Take, file: String?): Waveform? {
        if (file == null) return null
        if (!t.isLayer) return waveFor(s, file)
        val (a, b) = Sessions.layerRange(t, t.latency + s.alignFrames())
        return waveforms[waveKey("${dirPath(s)}/$file", a, b)]
    }

    // ================================================================================ loop della sessione (§7z38)

    /** Mette A e B (secondi; null = marker tolto) e accende o spegne il loop della sessione. */
    internal fun applySessionLoop(a: Double?, b: Double?, on: Boolean, live: Boolean = false) {
        val s = session ?: return
        val r = s.rate
        val next = s.copy(
            loopA = a?.let { (it * r).roundToLong() } ?: -1L, loopB = b?.let { (it * r).roundToLong() } ?: -1L,
            loopOn = on && a != null && b != null,
        )
        pushSessionLoop(next)
        if (!live) { update(next); return }
        // trascinando un marker: subito nel motore e nella pagina, sul disco quando ci si ferma
        session = next
        sessions = sessions.map { if (it.id == next.id) next else it }
        main.removeCallbacks(saveLoopLater)
        main.postDelayed(saveLoopLater, 400L)
    }

    private val saveLoopLater = Runnable { session?.let { write(it) } }

    /** Si sta registrando il primo giro dal loop del Player (la pagina mostra ancora il brano). */
    var playerPass by mutableStateOf(false); private set

    internal fun setSessionLoops(list: List<SavedLoop>) { session?.let { update(it.copy(loops = list)) } }

    fun chooseLoopRecMode(m: Int) { loopRecMode = m.coerceIn(0, 1); prefs.edit().putInt("rec_loop_mode", loopRecMode).apply() }

    /** Battiti della sessione: quelli salvati, oppure (una volta) dall'analisi della base registrata. */
    private fun ensureGrid(s: Session) {
        val key = "${s.id}:${s.grid?.beats?.size ?: 0}:${s.base?.file}"
        if (gridFor == key) return
        gridFor = key
        sessionGrid = s.grid?.let { BeatGrid(it.beats.toDoubleArray(), it.meter, it.downbeat) }
        val g = sessionGrid
        engineQ.submit("battiti della sessione", op = {
            NativeEngine.nativeSessionSetBeats(g?.beats ?: DoubleArray(0), g?.downbeat ?: 0, g?.meter ?: 4)
        })
        if (s.grid == null && s.base != null && !recording && gridTried.add(s.id)) analyzeBase(s)
    }

    private fun analyzeBase(s: Session) {
        val base = s.base ?: return
        val path = File(dirOf(s), base.file).absolutePath
        thread(name = "analisi base", isDaemon = true) {
            val g = runCatching { NativeEngine.nativeAnalyzeWav(path) }.getOrNull()
                ?.let { TrackAnalysis.parse(it) }?.let { BeatGrid.of(it, 1.0, 4, null) }
            main.post {
                val cur = sessions.firstOrNull { it.id == s.id } ?: return@post
                if (g == null || cur.grid != null) return@post
                val next = cur.copy(grid = SessionGrid(g.beats.toList(), g.meter, g.downbeat))
                if (session?.id == next.id) { gridFor = null; update(next); ensureGrid(next) }
                else { write(next); sessions = sessions.map { if (it.id == next.id) next else it } }
            }
        }
    }

    /** Battiti del brano nel giro registrato dal Player, in secondi di sessione (la base comincia [pre] frame prima di A). */
    private fun mapGrid(j: LoopJob, pre: Long, rate: Int): SessionGrid? {
        val g = j.songGrid ?: return null
        val sp = j.speed.toDouble().takeIf { it > 0 } ?: return null
        val off = pre.toDouble() / rate
        val i0 = g.nearest(j.songA) - 1
        val i1 = g.nearest(j.songB) + 1
        if (i1 - i0 < 2) return null
        val beats = (i0..i1).map { (g.time(it) - j.songA) / sp + off }
        val firstDown = (i0..i1).firstOrNull { g.isDownbeat(it) } ?: i0
        return SessionGrid(beats, g.meter, firstDown - i0)
    }

    // ================================================================================ giri registrati sul loop (§7z38)

    /** Rec su un loop: 1 = il loop della sessione aperta, 2 = il loop del brano nel Player, 0 = registrazione normale. */
    private fun loopTarget(): Int {
        val s = session
        if (s != null && !s.isEmpty && s.loopOn && s.hasLoop) return 1
        val a = player.loopA
        val b = player.loopB
        if (player.fileName != null && player.loopOn && a != null && b != null && b - a >= 0.25) return 2
        if (metronomeLoopAvailable && metronome.loopBars > 0) return 3
        return 0
    }

    /** Senza brano e senza niente di registrato, Rec può partire da un loop sul metronomo (§7z39). */
    val metronomeLoopAvailable: Boolean get() = player.fileName == null && session?.isEmpty != false

    /**
     * Loop sul metronomo (§7z39): sessione nuova, senza tracce, con una battuta di conteggio prima di A e poi [Metronome.loopBars]
     * battute al tempo del metronomo; i battiti sono quelli del metronomo.
     */
    private fun metronomeLoopSession(): Session {
        val rate = engineRate()
        val beat = 60.0 * rate / metronome.bpm
        val m = metronome.meter
        val bars = metronome.loopBars
        // battiti sui frame: B cade esattamente su un battito, al salto si sente solo quello in A
        fun frame(k: Int) = (k * beat).roundToLong()
        val beats = (0..(bars + 2) * m).map { frame(it).toDouble() / rate }
        val cur = session
        val base = if (cur != null && cur.isEmpty) cur else newSession()
        val s = base.copy(
            rate = rate, loopA = frame(m), loopB = frame((bars + 1) * m), loopOn = true,
            grid = SessionGrid(beats, m, 0, metronome = true),
        )
        metronome.ensureOn()
        update(s)
        gridFor = null
        pushLayout(force = true)
        return s
    }

    /**
     * Parte la registrazione sul loop: si aspetta A (dopo il pre-roll, o al prossimo giro se il loop sta già suonando), poi
     * un giro (o un giro dopo l'altro, con l'overdub continuo). Il loop non si ferma mai.
     */
    private fun beginLoop(asked: Int) {
        if (!host.engineRunning) return
        val rate = engineRate()
        val fromMetronome = asked == 3
        if (fromMetronome) metronomeLoopSession()
        val target = if (fromMetronome) 1 else asked
        val fromPlayer = target == 2
        var s = session
        if (fromPlayer) {
            // dal brano: una sessione nuova, come ogni registrazione dal Player
            if (s == null || !s.isEmpty) s = newSession()
            if (s.rate != rate) s = s.copy(rate = rate).also { update(it) }
        } else {
            if (s == null) return
            if (s.rate != rate) { host.message(T.s(R.string.session_at_0_audio_now, khz(s.rate), khz(rate))); return }
            if (trackCount(s) >= Sessions.MAX_TRACKS) { host.message(T.s(R.string.loop_too_many_tracks, Sessions.MAX_TRACKS)); return }
        }
        if (video.settings.enabled) host.message(T.s(R.string.loop_rec_no_video))
        val now = System.currentTimeMillis()
        val group = "t$now"
        val d = dirOf(s).apply { mkdirs() }
        val lat = latencyFrames(rate)
        val tail = max(0L, lat + s.alignFrames()) + Sessions.TAIL_MARGIN
        val j = LoopJob(
            s.id, fromPlayer, loopRecMode == 1, group, "${group}_di.wav", "${group}_wet.wav", lat,
            loopA = if (fromPlayer) 0L else s.loopA, loopLen = if (fromPlayer) 0L else s.loopB - s.loopA,
            songA = player.loopA ?: 0.0, songB = player.loopB ?: 0.0, speed = player.speed, semitones = player.semitones,
            cents = player.cents, source = player.fileName, songGrid = player.grid, metronome = fromMetronome,
        )
        val diPath = File(d, j.di).absolutePath
        val wetPath = File(d, j.wet).absolutePath
        val basePath = if (fromPlayer) File(d, "base.wav").absolutePath else ""
        overdub = !fromPlayer
        recWithBase = false
        startedPlayer = false
        if (fromPlayer) NativeEngine.nativeSessionSetPlaying(false) else player.setPlaying(false)
        job = j
        playerPass = fromPlayer
        loopWaiting = true
        loopPass = 0
        loopLayers = 0
        audioStarting = true
        startCancelled = false
        // la catena serve alla chitarra dal vivo: niente ri-amplificazione mentre si registra
        if (!fromPlayer) pushLayout(force = true, allowReamp = false)
        val source = if (fromPlayer) 2 else 1
        val passFrames = j.loopLen
        val continuous = j.continuous
        engineQ.submit("avvio giro del loop", op = { NativeEngine.nativeRecStartLoop(diPath, wetPath, basePath, source, passFrames, tail, continuous) }) { r ->
            audioStarting = false
            val err = r.getOrElse { it.message ?: "?" }
            if (err.isNotEmpty()) {
                job = null
                playerPass = false
                loopWaiting = false
                File(diPath).delete(); File(wetPath).delete(); if (fromPlayer) File(basePath).delete()
                host.message(err)
                pushLayout(force = true)
                return@submit
            }
            recording = true
            if (fromPlayer) {
                // la sessione aspetta con la base che cresce: alla fine del primo giro prende il posto del Player
                NativeEngine.nativeSessionSeek(0)
                pushLayout(force = true, allowReamp = false)
                if (!player.playing) { player.goToA(); player.setPlaying(true) }
            } else if (fromMetronome) {
                // loop sul metronomo: la sessione è nuova, parte da 0 con una battuta di conteggio prima di A
                seek(0.0)
                NativeEngine.nativeSessionSetPlaying(true)
            } else if (!playing) {
                sessionLoop.goToA()
                NativeEngine.nativeSessionSetPlaying(true)
            }
            if (startCancelled) { startCancelled = false; stopRecording() }
        }
    }

    /** ~30 volte al secondo durante la registrazione sul loop: passaggio dal Player, giri nuovi, giro singolo finito. */
    private fun pollLoop() {
        val j = job ?: return
        var cur = sessions.firstOrNull { it.id == j.sessionId } ?: return
        var changed = false
        if (j.fromPlayer && !j.handedOff && recBuf[RecStat.HANDOFF] > 0.5) { cur = onHandoff(j, cur); changed = true }
        val n = NativeEngine.nativeRecPasses(passBounds, passClocks, passPeaks)
        if (n > j.layers.size) {
            for (i in j.layers.size until n) {
                if (i >= 1) cur = closePass(j, cur, i - 1)
                cur = openPass(j, cur, i) ?: run { if (changed) update(cur); stopRecording(); return }
            }
            changed = true
            loopWaiting = false
            loopPass = n
        }
        if (changed) { update(cur); pushLayout(force = true, allowReamp = false) }
        if (!j.continuous && recBuf[RecStat.PASS_DONE] > 0.5) stopRecording()
    }

    /** Il giro [i] è cominciato: uno strato in più, che suona dal giro dopo. null = troppe tracce. */
    private fun openPass(j: LoopJob, s: Session, i: Int): Session? {
        if (trackCount(s) >= Sessions.MAX_TRACKS) { host.message(T.s(R.string.loop_too_many_tracks, Sessions.MAX_TRACKS)); return null }
        val bound = passBounds[i]
        if (i == 0 && j.fromPlayer) j.loopA = bound // la base comincia [bound] frame prima di A
        val id = if (i == 0) j.group else "${j.group}_${i + 1}"
        val t = Take(
            id = id, name = Sessions.nextTakeName(s), di = j.di, wet = j.wet,
            start = j.loopA - bound, frames = 0, latency = j.latency, created = System.currentTimeMillis() + i, recording = true,
            segStart = bound, segLen = j.loopLen, group = j.group,
        )
        j.layers += id
        j.clocks += passClocks[i]
        return s.copy(takes = s.takes + t)
    }

    /** Il giro [i] è finito: si tiene (strato completo) o, se non si è suonato, si scarta. */
    private fun closePass(j: LoopJob, s: Session, i: Int): Session {
        val id = j.layers.getOrNull(i) ?: return s
        val t = s.takes.firstOrNull { it.id == id } ?: return s
        val silent = passPeaks[2 * i] < SILENT_DI && passPeaks[2 * i + 1] < SILENT_WET
        if (silent) {
            j.layers[i] = null
            return s.copy(takes = s.takes.filter { it.id != id })
        }
        loopLayers++
        return s.withTake(t.copy(recording = false, segLen = j.loopLen, frames = t.segStart + j.loopLen + t.latency))
    }

    /** Fine del primo giro del Player: la base è il giro registrato, la sessione suona in loop al suo posto. */
    private fun onHandoff(j: LoopJob, s: Session): Session {
        j.handedOff = true
        playerPass = false
        val pre = recBuf[RecStat.PRE_FRAMES].toLong()
        val len = recBuf[RecStat.PASS_FRAMES].toLong()
        j.loopA = pre
        j.loopLen = len
        player.setPlaying(false) // il motore l'ha già fermato: si allinea lo stato
        val base = BaseTrack("base.wav", pre + len, j.source, j.speed, j.semitones, j.cents)
        val takes = s.takes.map { if (it.group == j.group && it.segLen == 0L) it.copy(segLen = len) else it }
        return s.copy(base = base, takes = takes, loopA = pre, loopB = pre + len, loopOn = true, grid = mapGrid(j, pre, s.rate) ?: s.grid)
    }

    /** Stop (o giro singolo finito): gli strati si chiudono, il loop continua a suonare. */
    private fun stopLoopRecording() {
        val j = job ?: return
        NativeEngine.nativeRecGetState(recBuf)
        val handed = recBuf[RecStat.HANDOFF] > 0.5
        val out = DoubleArray(10)
        NativeEngine.nativeRecStop(out)
        recording = false
        job = null
        playerPass = false
        loopWaiting = false
        loopPass = 0
        val frames = out[0].toLong()
        val lost = out[2].toLong()
        val basePeak = out[4]
        val baseFrames = out[5].toLong()
        var s = sessions.firstOrNull { it.id == j.sessionId } ?: return
        val d = dirOf(s)
        if (j.fromPlayer && handed && !j.handedOff) { recBuf[RecStat.PRE_FRAMES] = out[6]; recBuf[RecStat.PASS_FRAMES] = out[7]; s = onHandoff(j, s) }
        val n = NativeEngine.nativeRecPasses(passBounds, passClocks, passPeaks)
        for (i in j.layers.size until n) {
            if (i >= 1) s = closePass(j, s, i - 1)
            s = openPass(j, s, i) ?: break
        }
        if (j.fromPlayer && !j.handedOff) {
            // fermato prima della fine del primo giro: una take normale sulla base registrata fin lì
            s = s.copy(takes = s.takes.map { if (it.group == j.group) it.copy(recording = false, frames = frames, segLen = 0L, segStart = 0L, start = 0L, lost = lost) else it })
            s = if (basePeak > 1e-5 && baseFrames > 0) s.copy(base = BaseTrack("base.wav", baseFrames, j.source, j.speed, j.semitones, j.cents))
            else { File(d, "base.wav").delete(); s }
        } else if (j.layers.isNotEmpty()) {
            s = closePass(j, s, j.layers.lastIndex)
        }
        s = s.copy(takes = s.takes.map { if (it.group == j.group && it.recording) it.copy(recording = false, lost = lost) else it })
        if (s.takes.none { it.group == j.group }) { File(d, j.di).delete(); File(d, j.wet).delete() }
        // forme d'onda dei file del loop: da ricaricare per intero
        val dir = d.absolutePath
        waveforms = waveforms.filterKeys { k -> !k.startsWith("$dir/${j.di}") && !k.startsWith("$dir/${j.wet}") && !k.startsWith("$dir/base.wav") }
        update(s, relayout = true)
        val kept = s.takes.count { it.group == j.group }
        // loop sul metronomo senza niente di suonato: la sessione torna vuota (Rec ripartirà dal conteggio)
        if (j.metronome && !s.hasTracks) {
            gridFor = null
            update(s.copy(loopA = -1L, loopB = -1L, loopOn = false, loops = emptyList(), grid = null), relayout = true)
            host.message(T.s(R.string.loop_nothing_played))
            return
        }
        host.message(
            when {
                lost > 0 -> T.s(R.string.recording_saved_but_disk_couldnt)
                kept == 0 && j.fromPlayer && s.base != null -> T.s(R.string.loop_base_only)
                kept == 0 -> T.s(R.string.loop_nothing_played)
                j.continuous -> T.s(R.string.loop_overdub_done, kept)
                else -> T.s(R.string.loop_pass_saved, s.takes.last { it.group == j.group }.name)
            },
        )
    }

    /** Toglie l'ultimo strato registrato sul loop (anche durante l'overdub continuo: i giri già chiusi). */
    fun undoLastLayer() {
        val s = session ?: return
        val t = s.takes.filter { it.isLayer && !it.recording }.maxByOrNull { it.created } ?: return
        removeTake(s, t)
        if (job != null) loopLayers = max(0, loopLayers - 1)
        host.message(T.s(R.string.loop_layer_removed, t.name))
    }

    /** C'è uno strato del loop da togliere. */
    val canUndoLayer: Boolean get() = session?.takes?.any { it.isLayer && !it.recording } == true

    // ================================================================================ latenza

    private fun latencyKey(rate: Int) = "rec_lat_${host.outputName}_$rate"
    /** Coda e scorta del driver USB al momento della misura (vedi [Sessions.measuredNow]). */
    private fun latencyPathKey(rate: Int) = latencyKey(rate) + "_coda"

    /** Ritardo misurato con la prova del clic per la scheda attuale (frame), riportato alla coda del driver USB di adesso, o null. */
    fun measuredLatency(rate: Int = engineRate()): Long? {
        val measured = prefs.getLong(latencyKey(rate), -1L).takeIf { it >= 0 } ?: return null
        return Sessions.measuredNow(measured, prefs.getInt(latencyPathKey(rate), 0), host.usbPathFrames)
    }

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

    fun forgetMeasuredLatency() {
        prefs.edit().remove(latencyKey(engineRate())).remove(latencyPathKey(engineRate())).apply()
        latencyVersion++
    }

    private fun pollProbe() {
        NativeEngine.nativeLatencyProbeState(probeBuf)
        when (probeBuf[0].toInt()) {
            2 -> {
                probing = false
                val rate = engineRate()
                val frames = probeBuf[1].toLong()
                prefs.edit().putLong(latencyKey(rate), frames).putInt(latencyPathKey(rate), host.usbPathFrames).apply()
                latencyVersion++
                // la latenza vera accanto a quella mostrata: se un giorno non vanno d'accordo, il rapporto lo dice
                AppLog.log("Latenza misurata col cavo: %.1f ms (mostrata %.1f)".format(Locale.ROOT, frames * 1000.0 / rate, host.estimatedLatencyMs))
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
        if (!s.hasTracks) { host.message(T.s(R.string.empty_session)); return }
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
        /** Sotto questi picchi un giro dell'overdub è vuoto (non si è suonato): non diventa uno strato. */
        const val SILENT_DI = 0.003f
        const val SILENT_WET = 0.01f
        const val MIN_FREE_BYTES = 300L * 1024 * 1024
        fun khz(rate: Int): String = if (rate % 1000 == 0) "${rate / 1000} kHz" else "%.1f kHz".format(rate / 1000f)
        fun formatSec(sec: Double): String {
            val t = sec.roundToLong().coerceAtLeast(0)
            return "%d:%02d".format(t / 60, t % 60)
        }
    }
}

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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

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
    /** Secondi di pre-roll prima di A; [PREROLL_BAR] = una battuta (col tempo del brano). */
    var preroll by mutableIntStateOf(prefs.getInt("pl_preroll", 0)); private set
    var semitones by mutableIntStateOf(0); private set
    var cents by mutableIntStateOf(0); private set
    var speed by mutableFloatStateOf(1f); private set
    var volumeDb by mutableFloatStateOf(prefs.getFloat("pl_volume", -6f)); private set
    /**
     * Snap alla griglia (§7z44): 0 = spento, altrimenti la nota (1 = la battuta, 2, 4, 8, 16). Testina, A e B si fermano solo
     * sulle sue linee e − + saltano da una linea all'altra; vale anche per la sessione di Studio. Serve il tempo del brano.
     */
    var snapDiv by mutableIntStateOf(prefs.getInt("pl_snap_div", 0).takeIf { it in GridSnap.DIVISIONS } ?: 0); private set

    // ----- analisi del brano: tempo, battiti, tonalità, accordatura (DECISIONI §7z37) -----
    var analysis by mutableStateOf<TrackAnalysis?>(null); private set
    var analyzing by mutableStateOf(false); private set
    /** Impostazioni del brano aperto, ricordate per brano (tonalità, velocità, correzioni del tempo, loop salvati). */
    var song by mutableStateOf(SongPrefs()); private set
    /** Battiti e battute con le correzioni dell'utente; null = tempo non trovato. */
    var grid by mutableStateOf<BeatGrid?>(null); private set
    private var songKey: String? = null
    private var saveJob: Job? = null

    // ----- allenamento progressivo (velocità che sale a ogni giro del loop) -----
    var trainerStart by mutableIntStateOf(prefs.getInt("pl_tr_start", 70)); private set
    var trainerEnd by mutableIntStateOf(prefs.getInt("pl_tr_end", 100)); private set
    var trainerStep by mutableIntStateOf(prefs.getInt("pl_tr_step", 5)); private set
    var trainerEvery by mutableIntStateOf(prefs.getInt("pl_tr_every", 2)); private set
    /** Allenamento in corso; null = spento. */
    var trainer by mutableStateOf<SpeedTrainer?>(null); private set
    /** Giri contati dall'allenamento (per ridisegnare). */
    var trainerLoops by mutableIntStateOf(0); private set
    private var loopCount = -1.0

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
            resetSong()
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
        resetSong()
        val title = name ?: displayName(uri)
        fileName = title
        formatInfo = ""
        val error = withContext(Dispatchers.IO) {
            decoder.decode(uri, object : AudioDecoder.Sink {
                override fun onStart(info: AudioDecoder.Info) {
                    NativeEngine.nativePlayerBegin(info.sampleRate)
                    NativeEngine.nativeAnalyzerBegin(info.sampleRate)
                    // impostazioni di questo brano (tonalità, intonazione, velocità…): subito nel motore, prima di suonare
                    val key = SongPrefs.key(title, info.durationSec ?: 0.0)
                    val saved = SongPrefs.fromJson(prefs.getString(key, null))
                    NativeEngine.nativePlayerSetPitch(saved.semitones + saved.cents / 100f)
                    NativeEngine.nativePlayerSetSpeed(saved.speed)
                    val kind = info.mime.substringAfter("audio/").uppercase()
                        .replace("MPEG", "MP3").replace("MP4A-LATM", "AAC").replace("RAW", "WAV")
                    scope.launch {
                        songKey = key
                        song = saved
                        semitones = saved.semitones; cents = saved.cents; speed = saved.speed
                        analyzing = true
                        expectedDuration = info.durationSec ?: 0.0
                        formatInfo = "$kind · ${"%.1f".format(info.sampleRate / 1000.0)} kHz" +
                            (if (info.channels == 1) " · mono" else "")
                    }
                }
                override fun onPcm(pcm: ShortArray, frames: Int): Boolean {
                    val ok = NativeEngine.nativePlayerAppend(pcm, frames)
                    NativeEngine.nativeAnalyzerAppend(pcm, frames)
                    return ok
                }
                override fun onPeaks(peaks: Waveform) { scope.launch { waveform = peaks } }
            })
        }
        NativeEngine.nativePlayerFinish()
        loading = false
        // tempo, battiti, tonalità e accordatura: a decodifica finita, fuori dal thread principale (qualche decimo di secondo)
        val result = withContext(Dispatchers.Default) { TrackAnalysis.parse(NativeEngine.nativeAnalyzerFinish()) }
        analysis = result
        analyzing = false
        rebuildGrid()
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
            withContext(Dispatchers.Default) { NativeEngine.nativePlayerClear(); NativeEngine.nativeAnalyzerCancel() }
        }
        wantPlay = false
        fileName = null; formatInfo = ""; waveform = Waveform.EMPTY; videoFile = null
        loopA = null; loopB = null; loopOn = false
        resetSong()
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
        // giri del loop: l'allenamento progressivo alza la velocità ogni N giri
        val loops = stateBuf[PlayerStat.LOOP_COUNT]
        val t = trainer
        if (t != null && loopCount >= 0 && loops > loopCount) {
            var next: Int? = null
            repeat(min(8, (loops - loopCount).toInt())) { t.onLoop()?.let { next = it } }
            next?.let { setSpeedInternal(it / 100f, save = false) }
            trainerLoops = t.loops
        }
        loopCount = loops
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

    /** − e +: con lo snap di linea in linea della griglia, altrimenti dei secondi scelti. */
    fun skip(direction: Int) {
        val g = grid
        if (snapDiv > 0 && g != null) {
            val tol = if (playingNative) GridSnap.playingTolerance(g, snapDiv) else 0.0
            seek(if (direction < 0) GridSnap.previous(g, snapDiv, position, tol) else GridSnap.next(g, snapDiv, position, tol))
        } else seek(position + direction * skipStep)
    }

    fun chooseSkipStep(s: Int) { skipStep = s; prefs.edit().putInt("pl_skip", s).apply() }
    fun choosePreroll(s: Int) { preroll = s; prefs.edit().putInt("pl_preroll", s).apply() }

    // ------------------------------------------------------------------ loop A-B

    /** [t] sulla linea più vicina della griglia, se lo snap è acceso e c'è il tempo. */
    fun snapped(t: Double): Double {
        val g = grid
        return if (snapDiv > 0 && g != null) GridSnap.nearest(g, snapDiv, t) else t
    }

    /** La testina portata col dito (tocco, trascinamento, «Vai qui»): con lo snap si ferma sulle linee. */
    fun seekSnapped(t: Double) = seek(snapped(t))

    fun markA() { loopA = snapped(position).coerceIn(0.0, totalDuration); fixOrder(); pushLoop() }
    fun markB() { loopB = snapped(position).coerceIn(0.0, totalDuration); fixOrder(); if (loopA != null) loopOn = true; pushLoop() }

    /** [exact] = senza aggancio ai battiti (ritocchi fini). */
    fun setA(t: Double, exact: Boolean = false) { loopA = (if (exact) t else snapped(t)).coerceIn(0.0, totalDuration); fixOrder(); pushLoop() }
    fun setB(t: Double, exact: Boolean = false) { loopB = (if (exact) t else snapped(t)).coerceIn(0.0, totalDuration); fixOrder(); pushLoop() }

    fun chooseSnapDiv(div: Int) {
        snapDiv = if (div in GridSnap.DIVISIONS) div else 0
        prefs.edit().putInt("pl_snap_div", snapDiv).remove("pl_snap").apply()
    }

    /** Loop di [bars] battute dalla battuta di A (o di dove si è), acceso. */
    fun loopBars(bars: Int) {
        val g = grid ?: return
        val (a, b) = LoopMath.bars(g, loopA ?: position, bars)
        applyLoop(a.coerceAtLeast(0.0), b.coerceAtMost(totalDuration), on = true)
    }

    /** Sposta il loop avanti (+1) o indietro (-1) della sua lunghezza (la frase successiva o precedente). */
    fun shiftLoop(dir: Int) {
        val a = loopA ?: return
        val b = loopB ?: return
        val (na, nb) = LoopMath.shift(grid, a, b, dir)
        if (LoopMath.valid(na, nb, totalDuration)) applyLoop(na, nb, on = loopOn, jump = true)
    }

    private fun applyLoop(a: Double, b: Double, on: Boolean, jump: Boolean = false) {
        loopA = a; loopB = b; loopOn = on
        fixOrder()
        pushLoop()
        if (loopOn && (jump || position < a - prerollSeconds() - 0.05 || position >= b)) goToA()
    }

    fun toggleLoop() {
        if (loopA == null || loopB == null) return
        loopOn = !loopOn
        pushLoop()
        if (loopOn && (position < loopA!! - prerollSeconds() - 0.05 || position >= loopB!!)) goToA()
        if (!loopOn) stopTrainer()
    }

    /** Ritocco fine dei marker (per esempio ±0,05 s): senza snap. */
    fun nudgeA(dt: Double) { loopA?.let { setA(it + dt, exact = true) } }
    fun nudgeB(dt: Double) { loopB?.let { setB(it + dt, exact = true) } }

    fun clearLoop() { loopA = null; loopB = null; loopOn = false; pushLoop(); stopTrainer() }

    /** Secondi di pre-roll: quelli scelti, oppure una battuta al tempo del brano (2 s se il tempo non c'è). */
    fun prerollSeconds(): Double = if (preroll == PREROLL_BAR) grid?.let { barSeconds(it.bpm, it.meter) } ?: 2.0 else preroll.toDouble()

    /** Torna all'inizio del loop, con il pre-roll scelto (per avere il tempo di entrare). */
    fun goToA() { loopA?.let { seek(max(0.0, it - prerollSeconds())) } }

    // ------------------------------------------------------------------ loop salvati (per brano)

    /** Salva il loop A-B con un nome. */
    fun saveLoop(name: String) {
        val a = loopA ?: return
        val b = loopB ?: return
        if (song.loops.size >= SongPrefs.MAX_LOOPS) return
        updateSong(song.copy(loops = song.loops + SavedLoop(name.trim().ifEmpty { defaultLoopName() }, min(a, b), max(a, b))))
    }

    /** Nome proposto per un loop nuovo: le battute (con la griglia) o «Loop N». */
    fun defaultLoopName(): String {
        val g = grid
        val a = loopA
        val b = loopB
        if (g != null && a != null && b != null) {
            val ia = g.onBeat(a)
            val ib = g.onBeat(b)
            if (ia != null && ib != null && g.isDownbeat(ia) && g.isDownbeat(ib)) return T.s(R.string.loop_bars_name, g.bar(ia), g.bar(ib) - 1)
        }
        return T.s(R.string.loop_n_name, song.loops.size + 1)
    }

    fun recallLoop(i: Int) {
        val l = song.loops.getOrNull(i) ?: return
        applyLoop(l.a, min(l.b, totalDuration), on = true, jump = true)
    }

    fun renameLoop(i: Int, name: String) {
        val l = song.loops.getOrNull(i) ?: return
        val n = name.trim().ifEmpty { return }
        updateSong(song.copy(loops = song.loops.toMutableList().also { it[i] = SavedLoop(n, l.a, l.b) }))
    }

    /** Il loop salvato prende gli A e B attuali. */
    fun overwriteLoop(i: Int) {
        val l = song.loops.getOrNull(i) ?: return
        val a = loopA ?: return
        val b = loopB ?: return
        updateSong(song.copy(loops = song.loops.toMutableList().also { it[i] = SavedLoop(l.name, min(a, b), max(a, b)) }))
    }

    fun deleteLoop(i: Int) {
        if (i !in song.loops.indices) return
        updateSong(song.copy(loops = song.loops.toMutableList().also { it.removeAt(i) }))
    }

    // ------------------------------------------------------------------ tempo del brano

    /** Tempo del brano originale (BPM) con la correzione doppio/metà; 0 = non trovato. */
    val bpm: Double get() = analysis?.takeIf { it.hasTempo }?.let { it.bpm * song.bpmFactor } ?: 0.0
    /** Tempo che si sente (BPM) con la velocità scelta. */
    val targetBpm: Double get() = bpm * speed

    /** Velocità per sentire il brano a [v] BPM. */
    fun chooseTargetBpm(v: Double) { if (bpm > 0) chooseSpeed(speedForBpm(v, bpm)) }

    /** −/+: un BPM (o un punto percentuale se il tempo non c'è). */
    fun stepTempo(dir: Int) {
        if (bpm > 0) chooseTargetBpm(stepBpm(targetBpm, dir)) else chooseSpeed(roundSpeed(speed + dir * 0.01f))
    }

    /** Tempo trovato raddoppiato (2), dimezzato (0,5) o com'era (1). */
    fun chooseBpmFactor(f: Double) { updateSong(song.copy(bpmFactor = f)); rebuildGrid() }

    /** Battiti per battuta: 3 o 4. */
    fun chooseMeter(m: Int) { updateSong(song.copy(meter = if (m == 3) 3 else 4)); rebuildGrid() }

    /** Il battito più vicino alla testina diventa il primo della battuta. */
    fun downbeatHere() {
        val g = grid ?: return
        updateSong(song.copy(downbeatAt = g.time(g.nearest(position))))
        rebuildGrid()
    }

    /** Toglie le correzioni del tempo (doppio/metà, battute, battere). */
    fun resetTempoFixes() { updateSong(song.copy(bpmFactor = 1.0, meter = 4, downbeatAt = null)); rebuildGrid() }

    private fun rebuildGrid() {
        val a = analysis
        grid = if (a == null) null else BeatGrid.of(a, song.bpmFactor, song.meter, song.downbeatAt)
        pushBeats()
    }

    /** I battiti del brano al motore: il metronomo li segue mentre il brano suona (§7z39). */
    private fun pushBeats() {
        val g = grid
        org.nama2.android.EngineCommands.queue.submit("battiti del brano", op = {
            NativeEngine.nativePlayerSetBeats(g?.beats ?: DoubleArray(0), g?.downbeat ?: 0, g?.meter ?: 4)
        })
    }

    // ------------------------------------------------------------------ allenamento progressivo

    fun chooseTrainer(start: Int = trainerStart, end: Int = trainerEnd, step: Int = trainerStep, every: Int = trainerEvery) {
        trainerStart = start; trainerEnd = max(start, end); trainerStep = step; trainerEvery = every
        prefs.edit().putInt("pl_tr_start", trainerStart).putInt("pl_tr_end", trainerEnd)
            .putInt("pl_tr_step", trainerStep).putInt("pl_tr_every", trainerEvery).apply()
    }

    /** Parte dal loop A-B a [trainerStart] %, accende il loop e suona. */
    fun startTrainer() {
        if (loopA == null || loopB == null) return
        val t = SpeedTrainer(trainerStart, trainerEnd, trainerStep, trainerEvery)
        trainer = t
        trainerLoops = 0
        loopCount = -1.0
        setSpeedInternal(t.speedPct / 100f, save = false)
        loopOn = true
        pushLoop()
        goToA()
        setPlaying(true)
    }

    fun stopTrainer() { trainer = null; trainerLoops = 0 }

    // ------------------------------------------------------------------ impostazioni del brano

    /** Nuovo brano o brano chiuso: via analisi, impostazioni e allenamento (l'analisi nativa la azzera il brano nuovo). */
    private fun resetSong() {
        analysis = null; analyzing = false; grid = null
        pushBeats()
        song = SongPrefs(); songKey = null
        stopTrainer()
    }

    private fun updateSong(next: SongPrefs) {
        song = next
        val key = songKey ?: return
        // salvataggio raggruppato: girando una manopola non si scrive a ogni passo
        saveJob?.cancel()
        saveJob = scope.launch {
            delay(400)
            val json = next.takeUnless { it.isDefault }?.toJson()
            prefs.edit().apply { if (json == null) remove(key) else putString(key, json) }.apply()
        }
    }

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

    fun chooseSemitones(s: Int) { semitones = s.coerceIn(-12, 12); applyPitchSpeed(); updateSong(song.copy(semitones = semitones)) }
    fun chooseCents(c: Int) { cents = c.coerceIn(-50, 50); applyPitchSpeed(); updateSong(song.copy(cents = cents)) }
    /** Velocità scelta a mano: ferma l'allenamento progressivo. */
    fun chooseSpeed(v: Float) { stopTrainer(); setSpeedInternal(v) }

    /** [save] false: velocità dell'allenamento, che non diventa quella ricordata per il brano. */
    private fun setSpeedInternal(v: Float, save: Boolean = true) {
        speed = roundSpeed(v).coerceIn(0.5f, 1.5f)
        applyPitchSpeed()
        if (save) updateSong(song.copy(speed = speed))
    }

    /** Porta il brano a La 440: intonazione opposta allo scarto trovato dall'analisi. */
    fun tuneTo440() {
        val a = analysis?.takeIf { it.hasTuning } ?: return
        chooseCents(-a.tuningCents.roundToInt())
    }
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

/** Valore di [PlayerController.preroll] per «una battuta». */
const val PREROLL_BAR = -1

/** 83.4 -> "1:23.4" */
fun formatTime(t: Double, tenths: Boolean = true): String {
    val s = max(0.0, t)
    val m = (s / 60).toInt()
    val sec = s - m * 60
    return if (tenths) "%d:%04.1f".format(m, sec) else "%d:%02d".format(m, sec.toInt())
}

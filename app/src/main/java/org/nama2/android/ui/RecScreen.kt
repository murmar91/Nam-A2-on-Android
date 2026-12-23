package org.nama2.android.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.width
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.camera.view.PreviewView
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import android.widget.MediaController
import android.widget.VideoView
import org.nama2.android.rec.VideoQuality
import org.nama2.android.rec.VideoTurn
import org.nama2.android.rec.VideoRecorder
import org.nama2.android.playalong.GridSnap
import org.nama2.android.playalong.formatTime
import org.nama2.android.playalong.PlayerLoop
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.runtime.Stable
import androidx.compose.ui.platform.LocalDensity
import org.nama2.android.rec.RecordingController
import org.nama2.android.rec.Session
import org.nama2.android.rec.Sessions
import org.nama2.android.rec.Take
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import org.nama2.android.R
import org.nama2.android.T

/** Riga della timeline: una traccia con la sua forma d'onda in tempo di sessione. */
/**
 * Una corsia della timeline: [offsetSec] = istante della sessione del primo campione dell'onda; si disegna solo fra
 * [fromSec] e [toSec] (gli strati del loop suonano solo nel loro giro, §7z38).
 */
private class LaneInfo(
    val label: String, val take: org.nama2.android.rec.Take?, val file: String?, val offsetSec: Double, val muted: Boolean, val reamp: Boolean,
    val fromSec: Double = Double.NEGATIVE_INFINITY, val toSec: Double = Double.POSITIVE_INFINITY,
)

private fun lanes(s: Session): List<LaneInfo> = buildList {
    s.base?.let { add(LaneInfo(T.s(R.string.backing), null, it.file, 0.0, it.mute, false)) }
    val align = s.alignFrames()
    for (t in s.takes) {
        if (t.recording) continue
        val reamp = s.reamp == t.id && t.di != null
        val file = if (reamp) t.di else (t.wet ?: t.di)
        val lat = t.latency + align
        if (t.isLayer) {
            // l'onda del tratto del file comincia al frame from; il giro va da A (start + segStart) a B
            val (from, _) = org.nama2.android.rec.Sessions.layerRange(t, lat)
            val a = (t.start + t.segStart).toDouble() / s.rate
            add(LaneInfo(t.name, t, file, (t.start - lat + from).toDouble() / s.rate, t.mute, reamp, a, a + t.segLen.toDouble() / s.rate))
        } else add(LaneInfo(t.name, t, file, (t.start - lat).toDouble() / s.rate, t.mute, reamp))
    }
}

internal fun gainText(g: Float): String = if (g <= 0.001f) "−∞ dB" else {
    val db = 20f * log10(g)
    (if (db >= 0.05f) "+" else if (db <= -0.05f) "−" else "") + "%.1f dB".format(kotlin.math.abs(db)).replace('.', ',')
}

internal fun ms(v: Float) = "%.1f ms".format(v).replace('.', ',')

/** Lo spazio di un tempo fino a 99 minuti («00:00,0»): il tempo che scorre non sposta quello che gli sta accanto. */
internal val TIME_RESERVE: String get() = digitsToZero(formatTime(5999.9))

/** Le finestre di Studio aperte: le stesse in verticale e in orizzontale. */
@Stable
internal class StudioUi {
    var load by mutableStateOf(false)
    var youTube by mutableStateOf(false)
    var sessions by mutableStateOf(false)
    var export by mutableStateOf(false)
    var probe by mutableStateOf(false)
    var renamingSession by mutableStateOf(false)
    var renaming by mutableStateOf<Take?>(null)
    var deleting by mutableStateOf<Take?>(null)
    var deletingBase by mutableStateOf(false)
    var fullPreview by mutableStateOf(false)
}

@Composable
internal fun StudioDialogs(host: PlayerHost, ui: StudioUi) {
    val rc = host.recorder
    val pc = host.player
    val s = rc.session
    if (ui.load) LoadDialog(
        onAudio = { ui.load = false; host.pickAudio() },
        onYouTube = { ui.load = false; ui.youTube = true },
        onDismiss = { ui.load = false },
    )
    // l'audio del video passa dal motore come un brano importato (tonalità, velocità, onda, loop)
    if (ui.youTube) YouTubeLinkDialog(
        onOpen = { link, save, video -> pc.openYouTube(link, save, video); ui.youTube = false },
        onOpenSaved = { id, hasVideo -> pc.openYouTube(id, true, hasVideo); ui.youTube = false },
        onDismiss = { ui.youTube = false },
    )
    if (ui.fullPreview) FullscreenPreview(host, rc) { ui.fullPreview = false }
    if (rc.videoTake != null) VideoDialog(rc, onDismiss = { rc.closeVideo() })
    if (ui.sessions) SessionsDialog(rc, onDismiss = { ui.sessions = false })
    if (ui.export) ExportDialog(rc, onDismiss = { ui.export = false })
    if (ui.probe) ProbeDialog(rc, onDismiss = { if (rc.probing) rc.cancelProbe(); ui.probe = false })
    ui.renaming?.let { t -> NameDialog(T.s(R.string.take_name), t.name, { rc.renameTake(t.id, it); ui.renaming = null }, { ui.renaming = null }) }
    if (ui.renamingSession && s != null) NameDialog(T.s(R.string.session_name), s.name, { rc.rename(it); ui.renamingSession = false }, { ui.renamingSession = false })
    ui.deleting?.let { t ->
        ConfirmDialog(T.s(R.string.delete_0, t.name), T.s(R.string.take_deleted_from_phone_direct), T.s(R.string.delete),
            { rc.deleteTake(t.id); ui.deleting = null }, { ui.deleting = null })
    }
    if (ui.deletingBase) ConfirmDialog(T.s(R.string.delete_backing_track), T.s(R.string.recorded_backing_track_deleted_takes), T.s(R.string.delete),
        { rc.deleteBase(); ui.deletingBase = false }, { ui.deletingBase = false })
}

/** Che cosa comandano − ■ Rec Play +: la sessione se ha tracce, altrimenti la base caricata (come nel vecchio Player). */
internal class StudioTransport(private val host: PlayerHost) {
    private val rc get() = host.recorder
    private val pc get() = host.player
    private val session: Boolean get() = rc.session?.isEmpty == false
    private val hasBase: Boolean get() = pc.fileName != null
    val canMove: Boolean get() = (session || hasBase) && !rc.recording
    val playing: Boolean get() = !rc.recording && (if (session) rc.playing else pc.playing)
    val canPlay: Boolean get() = !rc.recording && (if (session) host.running else hasBase)
    val canRecord: Boolean get() = host.running && !rc.exporting && !rc.videoStarting && !rc.videoBuilding
    val playText: String get() = T.s(if (playing) R.string.pause else R.string.listen)
    val recordText: String get() = T.s(if (rc.recording) R.string.stop_recording else R.string.record)

    fun togglePlay() = if (session) rc.togglePlay() else pc.togglePlay()
    fun skip(dir: Int) = if (session) rc.sessionLoop.skip(dir) else pc.skip(dir)

    /** Il salto di − e +: secondi, o la nota dello snap (§7z44). */
    fun skipText(dir: Int): String {
        val grid = if (session) rc.sessionGrid else pc.grid
        return if (pc.snapDiv > 0 && grid != null) T.s(if (dir < 0) R.string.skip_back_grid_0 else R.string.skip_forward_grid_0, GridSnap.label(pc.snapDiv))
        else T.s(if (dir < 0) R.string.skip_back_0_s else R.string.skip_forward_0_s, pc.skipStep)
    }
}

/** Che cosa sta facendo Studio, a parole («Registrazione 0:12 sopra la sessione», «In riproduzione»…); vuoto = niente. */
internal fun studioStatus(host: PlayerHost): String {
    val rc = host.recorder
    val s = rc.session
    return when {
        !host.running -> T.s(R.string.audio_off_turn_on_record)
        rc.videoStarting -> T.s(R.string.starting_camera)
        rc.recording && rc.loopWaiting -> T.s(R.string.loop_rec_waiting)
        rc.recording && rc.loopPass > 0 && rc.loopRecMode == 1 -> T.s(R.string.loop_rec_overdub_pass, rc.loopPass, rc.loopLayers)
        rc.recording && rc.loopPass > 0 -> T.s(R.string.loop_rec_pass)
        rc.recording && !rc.recStarted -> T.s(R.string.rec_waiting_for_session)
        rc.recording -> T.s(R.string.recording_0, formatTime(rc.recSeconds, false)) + (if (rc.overdub) T.s(R.string.over_session) else if (host.player.fileName != null) T.s(R.string.with_player_backing_track) else "") +
            (if (rc.video.filming) T.s(R.string.video) else "")
        rc.rateMismatch -> T.s(R.string.session_has_different_sample_rate)
        rc.buffering -> T.s(R.string.waiting_for_disk)
        rc.playing -> T.s(R.string.playing) + (s?.reamp?.let { id -> s.takes.firstOrNull { it.id == id }?.let { T.s(R.string.s_0_goes_through_amp, it.name) } } ?: "")
        else -> ""
    }
}

/** «3 take · base Blues.mp3 · 4:13» sotto il nome della sessione. */
internal fun studioNote(rc: RecordingController): String {
    val s = rc.session ?: return T.s(R.string.press_rec_start)
    return buildString {
        append(if (s.takes.isEmpty()) T.s(R.string.no_takes) else if (s.takes.size == 1) T.s(R.string.s_1_take) else T.s(R.string.s_0_takes, s.takes.size))
        s.base?.let { append(T.s(R.string.backing_2)).append(it.source ?: "registrata") }
        append(" · ").append(RecordingController.formatSec(rc.lengthSeconds))
    }
}

/** «da 0:09 · 4:02», o «Layer del loop · 0:18». */
internal fun takeNote(s: Session, t: Take): String =
    if (t.isLayer) T.s(R.string.loop_layer_subtitle, RecordingController.formatSec(t.segLen.toDouble() / s.rate))
    else "da ${formatTime(t.start.toDouble() / s.rate, false)} · ${RecordingController.formatSec(t.frames.toDouble() / s.rate)}"

/** Una sola take accesa fra tante: è in Solo. */
internal fun isSolo(s: Session, t: Take): Boolean = s.takes.count { !it.mute } == 1 && !t.mute && s.takes.size > 1

/** Anteprima della camera: doppio tocco = schermo intero (l'audio non si interrompe). */
@Composable
internal fun VideoPreview(rc: RecordingController, ui: StudioUi, modifier: Modifier) {
    val v = rc.video
    Box(modifier.clip(RoundedCornerShape(14.dp))) {
        if (!ui.fullPreview) CameraPreview(v, v.settings.turns, Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures(onDoubleTap = { ui.fullPreview = true }) })
        // avvisi della ripresa sopra l'anteprima, che ha l'altezza fissa: comparendo non spostano i comandi sotto
        if (v.filming || v.status.isNotEmpty()) {
            Column(
                Modifier.align(Alignment.BottomStart).fillMaxWidth().background(Color.Black.copy(alpha = 0.6f))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                if (v.filming) NeuText(T.s(R.string.recording_video_stay_on_this), size = 12, color = RecRed)
                if (v.status.isNotEmpty()) NeuText(v.status, size = 12, color = RecRed)
            }
        }
    }
}

/** Rotazione, camera, qualità e fotogrammi al secondo della ripresa. */
@Composable
internal fun VideoOptions(rc: RecordingController) {
    val v = rc.video
    val st = v.settings
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        NeuButton(T.s(R.string.rotate_90), { v.setTurns(st.turns + 1) }, enabled = !v.filming && !rc.videoStarting)
        NeuText(T.s(R.string.rotation) + VideoTurn.degrees(st.turns) + "°", size = 13, alpha = 0.75f, maxLines = 1)
    }
    val cams = buildList { if (v.hasBack) add(false); if (v.hasFront) add(true) }
    if (cams.size > 1) {
        NeuSubTitle(T.s(R.string.camera))
        NeuChoiceRow(cams.map { if (it) T.s(R.string.front) else T.s(R.string.rear) }, cams.indexOf(st.front), { v.setFront(cams[it]) })
    }
    NeuSubTitle(T.s(R.string.quality_frame_rate))
    val qs = VideoQuality.entries.filter { it in v.qualities }.ifEmpty { VideoQuality.entries.toList() }
    NeuChoiceRow(qs.map { it.label }, qs.indexOf(st.effectiveQuality(qs)), { v.setQuality(qs[it]) })
    val fpsList = v.fpsOptions
    NeuChoiceRow(fpsList.map { "$it fps" }, fpsList.indexOf(st.effectiveFps(fpsList)), { v.setFps(fpsList[it]) })
}

/** Pagina Studio in verticale: registrazione, sessioni con più take, ri-amplificazione e esportazione. */
@Composable
fun RecScreen(host: PlayerHost, modifier: Modifier = Modifier) {
    val rc = host.recorder
    // solo con l'app visibile: in secondo piano la registrazione la segue già il ciclo dell'app (10 Hz, a motore acceso)
    val visible = host.foreground
    LaunchedEffect(rc, visible) { while (isActive && visible) { rc.poll(); delay(33) } }
    val ui = remember { StudioUi() }
    // scheda Video a scomparsa (chiusa all'apertura della pagina; si apre da sola accendendo il video)
    var videoOpen by rememberSaveable { mutableStateOf(false) }
    var span by rememberSaveable { mutableDoubleStateOf(0.0) } // secondi visibili nella timeline (0 = tutto), zoom a due dita
    val pc = host.player
    val s = rc.session
    // la sessione si vede quando ha tracce (non durante il primo giro registrato dal loop del Player: lì si guarda il brano)
    val sessionView = s != null && !s.isEmpty && !rc.playerPass
    // schede Tempo/Tonalità/Loop (-1 = chiuse) e loop della sessione aperto o chiuso: con il Loop aperto compaiono anche le
    // tre righe fra l'onda e Play/Rec (tempi e zoom, A B ⟳ ‹‹ ››, Bars e Un giro/Overdub), §7z42
    var practiceTab by rememberSaveable { mutableIntStateOf(-1) }
    var sessionLoopOpen by rememberSaveable { mutableStateOf(false) }
    val loopShown = if (sessionView) sessionLoopOpen else practiceTab == 2 && pc.fileName != null
    var free by remember(s?.id) { mutableStateOf<Double?>(null) } // vista della timeline ferma dove l'hai messa
    StudioDialogs(host, ui)
    // la base (Player) si muove con la stessa fluidità della sessione
    LaunchedEffect(pc, visible) { while (isActive && visible) { pc.poll(); delay(33) } }

    val header: @Composable () -> Unit = {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f).clickable(enabled = s != null && !rc.recording) { ui.renamingSession = true }) {
                NeuCardTitle(s?.name ?: T.s(R.string.no_session), maxLines = 1)
                NeuMeta(studioNote(rc))
            }
            NeuButton(T.s(R.string.load), { ui.load = true }, enabled = !rc.recording)
            NeuButton(T.s(R.string.sessions), { ui.sessions = true }, enabled = !rc.recording)
            // loop station (§7z43): si apre anche da qui, oltre che dal tasto LOOP
            NeuIconButton(NavKind.LOOP, { host.loopStation.open() }, size = 44.dp, description = T.s(R.string.loop_station))
        }
    }
    val status: @Composable () -> Unit = {
        val t = LocalNeu.current
        val text = studioStatus(host)
        // tempo a sinistra in uno spazio fisso, stato a destra nello spazio che resta: il tempo che scorre non sposta lo
        // stato, e uno stato lungo non schiaccia il tempo (prima poteva mandarlo a capo e far saltare la pagina)
        // con la sola base (nessuna take) il tempo sta già, grande, sotto la forma d'onda
        val baseOnly = !rc.recording && (s == null || s.isEmpty) && host.player.fileName != null
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            // il tempo qui quando la riga dei tempi sotto l'onda è nascosta (Loop chiuso) o non c'è la sola base
            if (!baseOnly || !loopShown) {
                NeuText(formatTime(if (baseOnly) pc.position else rc.position), size = 13, weight = FontWeight.Medium, maxLines = 1, reserve = listOf(TIME_RESERVE))
            }
            NeuText(
                text, Modifier.weight(1f), size = 12, maxLines = 1, textAlign = TextAlign.End,
                color = if (rc.recording) RecRed else t.ink, alpha = if (rc.recording) 1f else 0.7f,
            )
        }
    }
    val transport: @Composable () -> Unit = {
        val tr = remember(host) { StudioTransport(host) }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            // − ■ Rec Play + (§7z42): solo − e + (i secondi del salto non ci stavano e finivano in puntini), il salto lo dice
            // TalkBack; il quadrato (ricomincia) fra − e Rec. Con lo snap acceso (§7z44) − e + vanno di linea in linea
            NeuButton(
                "\u2212", { tr.skip(-1) }, Modifier.width(64.dp).semantics { contentDescription = tr.skipText(-1) },
                enabled = tr.canMove, textSize = 22, height = 44.dp,
            )
            NeuIconButton(NavKind.RESTART, { rc.restart() }, size = 48.dp, description = T.s(R.string.restart_from_start), enabled = tr.canMove)
            NeuIconButton(
                if (rc.recording) NavKind.STOP else NavKind.REC, { rc.toggleRecording() }, size = 64.dp, description = tr.recordText,
                active = rc.recording, enabled = tr.canRecord,
            )
            NeuIconButton(
                if (tr.playing) NavKind.PAUSE else NavKind.PLAY, { tr.togglePlay() }, size = 56.dp, description = tr.playText,
                active = tr.playing, enabled = tr.canPlay,
            )
            NeuButton(
                "+", { tr.skip(1) }, Modifier.width(64.dp).semantics { contentDescription = tr.skipText(1) },
                enabled = tr.canMove, textSize = 22, height = 44.dp,
            )
        }
    }
    val meters: @Composable () -> Unit = {
        // sempre presenti, spenti finché non si registra: premendo Rec (e Stop) quello che sta sotto non si sposta
        Column(Modifier.padding(horizontal = 4.dp).alpha(if (rc.recording) 1f else 0.4f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            NeuMeter("DI", rc.diLevel, host.running && rc.recording)
            NeuMeter(T.s(R.string.gtr), rc.wetLevel, host.running && rc.recording)
        }
    }
    // il brano su cui si registra, con ✕ per chiuderlo (§7z41: dentro l'onda)
    val songLine: @Composable () -> Unit = {
        host.player.fileName?.let { name ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NeuText(T.s(R.string.rec_on_backing, name), Modifier.weight(1f).padding(start = 4.dp), size = 12, alpha = 0.7f, maxLines = 1)
                SmallButton("\u2715", T.s(R.string.close_backing), enabled = !rc.recording, size = 30.dp) { host.player.close() }
            }
        }
    }
    // immagini mute della base da YouTube (se scaricate), al passo del motore
    val ytVideo: @Composable () -> Unit = { YouTubeVideoView(host.player) }
    // onda (o tracce della sessione) col nome del brano, e la riga dei tempi e dello zoom (§7z41)
    val timeline: @Composable (Dp) -> Unit = { h ->
        NeuWell(Modifier.fillMaxWidth()) {
            if (!sessionView) {
                Column(Modifier.fillMaxWidth().padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    // con una base caricata: la forma d'onda del brano, da scorrere col dito come nel Player
                    if (host.player.fileName != null) {
                        songLine()
                        WaveformDeck(host.player, span, { span = it }, h, showTimes = loopShown)
                    } else {
                        Row(Modifier.fillMaxWidth().padding(6.dp), horizontalArrangement = Arrangement.Center) {
                            NeuButton(T.s(R.string.load), { ui.load = true }, enabled = !rc.recording)
                        }
                    }
                }
            } else if (s != null) {
                Column(Modifier.fillMaxWidth().padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Timeline(rc, s, h, span, { span = it }, free, { free = it })
                    if (loopShown) TimesZoomRow(rc.position, max(rc.lengthSeconds, 1.0), rc.sessionGrid, true, span, { span = it }, free, { free = it })
                }
            }
        }
    }
    // barra del loop (§7z41): sul loop della sessione se si vede la sessione, altrimenti su quello del brano
    val playerLoop = remember(pc) { PlayerLoop(pc) }
    val hasLoopBar = sessionView || pc.fileName != null
    val loopBar: @Composable () -> Unit = {
        if (hasLoopBar && loopShown) LoopBar(if (sessionView) rc.sessionLoop else playerLoop, rc, editable = !rc.recording)
    }
    val tracks: @Composable () -> Unit = {
        if (s != null) {
            s.base?.let { b ->
                TrackCard(
                    title = T.s(R.string.backing), subtitle = (b.source ?: "registrata") + baseExtras(b), muted = b.mute, gain = b.gain,
                    onMute = { rc.toggleBaseMute() }, onGain = { rc.setBaseGain(it) }, onDelete = { ui.deletingBase = true }, enabled = !rc.recording,
                )
            }
            for (t in s.takes.filter { !it.recording }) {
                TrackCard(
                    title = t.name,
                    subtitle = takeNote(s, t) + T.s(R.string.delay_0, ms(t.latency * 1000f / s.rate)) + if (t.lost > 0) T.s(R.string.dropped_samples) else "",
                    muted = t.mute, gain = t.gain, onMute = { rc.toggleTakeMute(t.id) }, onGain = { rc.setTakeGain(t.id, it) },
                    onDelete = { ui.deleting = t }, onRename = { ui.renaming = t }, enabled = !rc.recording || t.isLayer,
                    solo = isSolo(s, t), onSolo = { rc.soloTake(t.id) },
                    reamp = s.reamp == t.id, onReamp = if (t.di != null) ({ rc.toggleReamp(t.id) }) else null,
                    onVideo = if (t.video != null) ({ rc.openVideo(t.id) }) else null,
                )
            }
        }
    }
    val latency: @Composable () -> Unit = {
        val (msVal, measured) = rc.latencyInfo()
        NeuWell(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Column(Modifier.weight(1f)) {
                        NeuCardTitle(T.s(R.string.delay_compensation))
                        NeuText(ms(msVal) + if (measured) T.s(R.string.measured) else T.s(R.string.estimated_by_system), size = 14, weight = FontWeight.Medium, maxLines = 1)
                    }
                    NeuButton(T.s(R.string.measure), { ui.probe = true }, enabled = host.running && !rc.recording && !rc.playing)
                }
                if (s != null && !s.isEmpty) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        NeuSubTitle(T.s(R.string.session_touch_up), Modifier.weight(1f))
                        SmallButton("−", T.s(R.string.guitar_later_by_1_ms), enabled = !rc.recording) { rc.nudgeAlign(-1f) }
                        Box(Modifier.width(72.dp), contentAlignment = Alignment.Center) {
                            NeuText(
                                (if (s.alignMs > 0) "+" else "") + ms(s.alignMs), size = 13, maxLines = 1, textAlign = TextAlign.End,
                                reserve = listOf(digitsToZero("+" + ms(99.9f)), digitsToZero(ms(-99.9f))),
                            )
                        }
                        SmallButton("+", T.s(R.string.guitar_earlier_by_1_ms), enabled = !rc.recording) { rc.nudgeAlign(1f) }
                    }
                }
            }
        }
    }
    val offer: @Composable () -> Unit = {
        val id = rc.videoOffer
        val take = id?.let { i -> s?.takes?.firstOrNull { it.id == i } }
        if (take != null && !rc.recording) {
            NeuWell(Modifier.fillMaxWidth()) {
                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Column(Modifier.weight(1f)) {
                        NeuCardTitle(T.s(R.string.s_0_has_video, take.name), maxLines = 1)
                        NeuMeta(T.s(R.string.watch_with_backing_guitar_save))
                    }
                    NeuButton(T.s(R.string.watch), { rc.openVideo(take.id) }, primary = true)
                    SmallButton("✕", T.s(R.string.later)) { rc.videoOffer = null }
                }
            }
        }
    }
    val videoPanel: @Composable () -> Unit = {
        val v = rc.video
        val st = v.settings
        NeuWell(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                // a scheda chiusa la camera non mostra l'anteprima (e resta spenta), ma Rec riprende lo stesso; gli avvisi
                // della ripresa, che stanno sopra l'anteprima, a scheda chiusa vanno nella riga sotto il nome
                val warn = st.enabled && v.status.isNotEmpty() && !videoOpen
                NeuFoldHeader(
                    "Video", videoOpen && st.enabled, { videoOpen = !videoOpen },
                    summary = when {
                        warn -> v.status
                        st.enabled -> T.s(R.string.rec_also_captures_picture)
                        else -> T.s(R.string.off_audio_only)
                    },
                    summaryColor = if (warn) RecRed else null,
                    foldable = st.enabled,
                ) {
                    NeuChip(
                        if (st.enabled) T.s(R.string.on) else T.s(R.string.off), st.enabled,
                        { val on = !st.enabled; v.setEnabled(on); if (on) videoOpen = true },
                        reserve = listOf(T.s(R.string.on), T.s(R.string.off)),
                    )
                }
                if (st.enabled && videoOpen) {
                    if (!v.hasPermission) {
                        NeuText(T.s(R.string.camera_permission_required_phones_micr), size = 12, alpha = 0.7f)
                        NeuButton(T.s(R.string.allow_camera), { v.askPermission() }, Modifier.fillMaxWidth(), primary = true)
                    } else {
                        VideoPreview(rc, ui, Modifier.fillMaxWidth().height(240.dp))
                        VideoOptions(rc)
                    }
                }
            }
        }
    }
    // studio sul brano: schede Tempo, Tonalità e Loop (§7z37)
    val practice: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (sessionView) SessionLoopPanel(rc, sessionLoopOpen) { sessionLoopOpen = it }
            else if (pc.fileName != null) PracticePanel(pc, rc, practiceTab) { practiceTab = it }
            MetronomeCard(rc)
        }
    }
    val options: @Composable () -> Unit = {
        NeuButton(T.s(R.string.new_label), { rc.newSession() }, Modifier.fillMaxWidth(), enabled = !rc.recording && s?.isEmpty != true)
    }
    val export: @Composable () -> Unit = {
        if (rc.exporting) {
            NeuWell(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    NeuCardTitle(T.s(R.string.export_0, (rc.exportProgress * 100).roundToInt()), maxLines = 1)
                    NeuBar(rc.exportProgress, Modifier.fillMaxWidth())
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        NeuText(rc.exportLabel, Modifier.weight(1f), size = 12, alpha = 0.7f, maxLines = 1)
                        NeuButton(T.s(R.string.cancel), { rc.cancelExport() })
                    }
                }
            }
        } else {
            NeuButton(T.s(R.string.export), { ui.export = true }, Modifier.fillMaxWidth(), enabled = s != null && s.hasTracks && !rc.recording, primary = true)
        }
    }
    // §7z41: onda, barra del loop e Play/Rec stanno insieme e restano fermi; il resto scorre sotto
    // le immagini mute della base da YouTube stanno in cima a quello che scorre (la parte fissa resta all'onda e al loop)
    val rest: @Composable () -> Unit = { ytVideo(); status(); meters(); practice(); offer(); tracks(); videoPanel(); options(); export(); latency() }
    BoxWithConstraints(modifier.fillMaxSize()) {
        // parte fissa: intestazione, onda, barra del loop, trasporto (circa 300 dp più l'onda); sotto almeno 140 dp per il
        // resto, altrimenti (schermi bassi) scorre tutto insieme come prima
        // con i caratteri ingranditi la parte fissa cresce: la stima cresce con loro (meglio scorrere tutto che schiacciare)
        val fs = LocalDensity.current.fontScale.coerceAtLeast(1f)
        // su un telefono stretto (o coi caratteri grandi) la seconda riga della barra va a capo: 40 dp in più
        val wraps = maxWidth < 360.dp || fs > 1.05f
        // con il tempo del brano o della sessione la barra ha anche la riga dello snap (§7z44): 40 dp
        val snapRow = (if (sessionView) rc.sessionGrid else pc.grid) != null
        val loopRows = (if (wraps) 352 else 312) + (if (snapRow) 40 else 0)
        val fixedBase = ((if (!hasLoopBar) 220 else if (!loopShown) 184 else loopRows) * fs).dp
        val wave = (maxHeight - fixedBase - 180.dp).coerceIn(100.dp, 150.dp)
        val fixed = maxHeight - fixedBase - wave >= 140.dp
        if (fixed) {
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { header(); timeline(wave); loopBar(); transport() }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) { rest() }
            }
        } else {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                header(); timeline(150.dp); loopBar(); transport(); rest()
            }
        }
    }
}

internal fun baseExtras(b: org.nama2.android.rec.BaseTrack): String = buildString {
    if (b.speed != 1f) append(" · ${(b.speed * 100).roundToInt()} %")
    if (b.semitones != 0 || b.cents != 0) append(" · ${if (b.semitones > 0) "+" else ""}${b.semitones} st")
}

// ------------------------------------------------------------------------------------ timeline

/** Le tracce che la timeline disegna, una per riga. */
internal fun laneCount(s: Session): Int = (if (s.base != null) 1 else 0) + s.takes.count { !it.recording }

/** Numeri delle battute e tetti di A e B sopra le tracce: in orizzontale stanno fermi mentre le tracce scorrono (§7z56). */
@Composable
internal fun TimelineHead(rc: RecordingController, span: Double, free: Double?, modifier: Modifier = Modifier) {
    val t = LocalNeu.current
    val (w0, w1) = window(max(rc.lengthSeconds, 1.0), rc.position, span, free)
    val lc = rc.sessionLoop
    val size1 = wd.of(13f, 15f)
    val label = remember { android.graphics.Paint().apply { isAntiAlias = true } }
    val flag = remember { android.graphics.Paint().apply { isAntiAlias = true; textAlign = android.graphics.Paint.Align.CENTER; isFakeBoldText = true } }
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val vis = w1 - w0
        fun x(time: Double) = ((time - w0) / vis * w).toFloat()
        val a = lc.loopA
        val b = lc.loopB
        if (a != null && b != null) {
            val xa = x(min(a, b)).coerceIn(0f, w)
            val xb = x(max(a, b)).coerceIn(0f, w)
            drawRect(if (lc.loopOn) t.primarySoft else t.ink.copy(alpha = 0.08f), Offset(xa, 0f), Size(xb - xa, h))
        }
        val g = rc.sessionGrid
        if (g != null && g.period > 0) {
            val every = barLineStep(g.period * g.meter, vis, w, (size1 * 3.4f).dp.toPx())
            label.textSize = size1.sp.toPx()
            label.color = t.ink.copy(alpha = 0.75f).toArgb()
            val i0 = g.nearest(w0) - 1
            val i1 = g.nearest(w1) + 1
            if (i1 - i0 < 20000) for (i in i0..i1) {
                if (!g.isDownbeat(i) || Math.floorMod(g.bar(i) - 1, every) != 0) continue
                val xb = x(g.time(i))
                if (xb < 0f || xb > w - size1.dp.toPx() * 2) continue
                if (listOf(a, b).any { it != null && abs(x(it) - xb) < size1.dp.toPx() * 2.4f }) continue // sotto c'è la lettera di A o B
                drawContext.canvas.nativeCanvas.drawText(g.bar(i).toString(), xb + 3.dp.toPx(), h - 5.dp.toPx(), label)
            }
        }
        for ((tm, start) in listOf(a to true, b to false)) {
            if (tm == null) continue
            val xm = x(tm)
            if (xm < -20f || xm > w + 20f) continue
            drawLoopMarker(xm, h, start, if (start) "A" else "B", false, t.primary, t.bg, flag, 1.2f)
        }
        val xp = x(rc.position)
        if (xp in 0f..w) drawRect(if (rc.recording) RecRed else t.ink, Offset(xp - 1f, 0f), Size(2.dp.toPx(), h))
    }
}

/**
 * Le tracce della sessione in tempo, con il loop, la testina e i gesti. Con [rowH] ogni traccia ha la sua altezza fissa e le
 * righe distano [rowGap] (in orizzontale, di fianco ai comandi di ogni traccia; numeri e lettere stanno in [TimelineHead]).
 */
@Composable
internal fun Timeline(
    rc: RecordingController, s: Session, height: Dp, span: Double, onSpan: (Double) -> Unit, free: Double?, onFree: (Double?) -> Unit,
    rowH: Dp? = null, rowGap: Dp = 0.dp,
) {
    val t = LocalNeu.current
    val ls = lanes(s)
    val total = max(rc.lengthSeconds, 1.0)
    val (w0, w1) = window(total, rc.position, span, free)
    val lc = rc.sessionLoop
    val winRef by rememberUpdatedState(w0 to w1)
    val totalRef by rememberUpdatedState(total)
    val freeRef by rememberUpdatedState(free)
    val onFreeRef by rememberUpdatedState(onFree)
    val onSpanRef by rememberUpdatedState(onSpan)
    val recRef by rememberUpdatedState(rc.recording)
    var dragging by remember { mutableIntStateOf(0) } // 0 = niente, 1 = A, 2 = B, 3 = testina, 4 = scorrimento della vista
    val flag = remember { android.graphics.Paint().apply { isAntiAlias = true; textAlign = android.graphics.Paint.Align.CENTER; isFakeBoldText = true } }
    val label = remember { android.graphics.Paint().apply { isAntiAlias = true } }

    // vista ferma e sessione che suona: quando la testina esce a destra la vista gira pagina
    LaunchedEffect(Unit) {
        var prev = rc.position
        while (isActive) {
            delay(50)
            val pos = rc.position
            val (a, b) = winRef
            if (freeRef != null && dragging == 0 && rc.playing && prev in a..b && pos > b) onFreeRef(pos - (b - a) * 0.1)
            prev = pos
        }
    }
    Canvas(
        Modifier
            .fillMaxWidth()
            .height(height)
            .semantics { contentDescription = T.s(R.string.session_timeline_0_tracks, ls.size) }
            .pinchZoomAt { z, fx ->
                val (a, b) = winRef
                val (ns, st) = zoomAround(totalRef, a, b, z, fx)
                onSpanRef(ns)
                onFreeRef(if (ns <= 0.0) null else st)
            }
            .pointerInput(Unit) {
                detectTapGestures { o ->
                    if (recRef) return@detectTapGestures
                    val (a, b) = winRef
                    if (b - a < totalRef - 0.001 && freeRef == null) onFreeRef(a) // ingrandita: la vista resta dov'è
                    lc.seekSnapped(a + (b - a) * (o.x / size.width).coerceIn(0f, 1f)) // con lo snap sulle linee (§7z44)
                }
            }
            .pointerInput(Unit) {
                val grab = 28.dp.toPx()
                fun xOf(time: Double): Float { val (a, b) = winRef; return ((time - a) / (b - a) * size.width).toFloat() }
                fun timeAt(x: Float): Double { val (a, b) = winRef; return a + (b - a) * (x / size.width).coerceIn(0f, 1f) }
                val start: (Offset) -> Unit = { o ->
                    val (a, b) = winRef
                    val zoomed = b - a < totalRef - 0.001
                    val da = lc.loopA?.let { abs(o.x - xOf(it)) } ?: Float.MAX_VALUE
                    val db = lc.loopB?.let { abs(o.x - xOf(it)) } ?: Float.MAX_VALUE
                    val dp = abs(o.x - xOf(rc.position))
                    dragging = when {
                        recRef -> if (zoomed) 4 else 0 // mentre si registra: si guarda soltanto
                        minOf(da, db, dp) > grab -> if (zoomed) 4 else 3
                        da <= db && da <= dp -> 1
                        db <= dp -> 2
                        else -> 3
                    }
                    if (zoomed && freeRef == null) onFreeRef(a)
                }
                val move: (Float, Float) -> Unit = { at, by ->
                    when (dragging) {
                        1 -> lc.setA(timeAt(at))
                        2 -> lc.setB(timeAt(at))
                        3 -> lc.seekSnapped(timeAt(at))
                        4 -> {
                            val (a, b) = winRef
                            val vis = b - a
                            onFreeRef((a - by / size.width * vis).coerceIn(0.0, max(0.0, totalRef - vis)))
                        }
                    }
                }
                val end: () -> Unit = { dragging = 0 }
                // con le righe fisse la timeline sta in un elenco che scorre in verticale: qui solo i gesti di lato
                if (rowH != null) detectHorizontalDragGestures(start, end, end) { c, by -> c.consume(); move(c.position.x, by) }
                else detectDragGestures(start, end, end) { c, by -> c.consume(); move(c.position.x, by.x) }
            },
    ) {
        val w = size.width
        val pad = if (rowH == null) 6.dp.toPx() else 0f
        val n = max(1, ls.size)
        val laneH = rowH?.toPx() ?: ((size.height - 2 * pad) / n)
        val stride = laneH + if (rowH == null) 0f else rowGap.toPx()
        val vis = w1 - w0
        fun x(time: Double) = ((time - w0) / vis * w).toFloat()
        if (rowH != null) for (i in ls.indices) drawRoundRect(t.track, Offset(0f, i * stride), Size(w, laneH), CornerRadius(8.dp.toPx()))
        // zona del loop
        val a = lc.loopA
        val b = lc.loopB
        if (a != null && b != null) {
            val xa = x(min(a, b)).coerceIn(0f, w)
            val xb = x(max(a, b)).coerceIn(0f, w)
            drawRect(if (lc.loopOn) t.primarySoft else t.ink.copy(alpha = 0.08f), Offset(xa, 0f), Size(xb - xa, size.height))
        }
        // battute (dietro alle onde)
        val g = rc.sessionGrid
        if (g != null && g.period > 0) {
            val every = barLineStep(g.period * g.meter, vis, w, 22.dp.toPx())
            val labels = rowH == null && (every * g.period * g.meter / vis * w).toFloat() >= 26.dp.toPx()
            label.textSize = 9.sp.toPx()
            label.color = t.ink.copy(alpha = 0.5f).toArgb()
            val i0 = g.nearest(w0) - 1
            val i1 = g.nearest(w1) + 1
            if (i1 - i0 < 20000) for (i in i0..i1) {
                if (!g.isDownbeat(i) || Math.floorMod(g.bar(i) - 1, every) != 0) continue
                val xb = x(g.time(i))
                if (xb < -1f || xb > w + 1f) continue
                drawLine(t.ink.copy(alpha = 0.22f), Offset(xb, 0f), Offset(xb, size.height), 1.dp.toPx())
                if (labels) drawContext.canvas.nativeCanvas.drawText(g.bar(i).toString(), xb + 3.dp.toPx(), 10.sp.toPx(), label)
            }
        }
        // corsie: valore efficace in scala calcolata sulla traccia intera (come il Player)
        val step = 1.dp.toPx()
        ls.forEachIndexed { i, lane ->
            val y0 = pad + i * stride
            val mid = y0 + laneH / 2f
            val half = laneH * 0.45f
            val wave = if (lane.take != null) rc.waveFor(s, lane.take, lane.file) else rc.waveFor(s, lane.file)
            val color = when {
                lane.reamp -> t.primary
                lane.muted -> t.ink.copy(alpha = 0.18f)
                lane.take == null -> t.ink.copy(alpha = 0.45f)
                else -> t.primary.copy(alpha = 0.75f)
            }
            if (rowH == null) drawRect(t.ink.copy(alpha = 0.04f), Offset(0f, y0 + 1), Size(w, laneH - 2))
            if (wave != null && wave.count > 0) {
                val lv = wave.levels
                var px = max(0f, if (lane.fromSec.isFinite()) x(lane.fromSec) else 0f)
                val pxEnd = min(w, if (lane.toSec.isFinite()) x(lane.toSec) else w)
                while (px < pxEnd) {
                    val ts0 = w0 + vis * (px / w) - lane.offsetSec
                    val ts1 = w0 + vis * ((px + step) / w) - lane.offsetSec
                    if (ts1 > 0 && ts0 < wave.durationSec) {
                        val rm = lv.height(wave.rms(max(0.0, ts0), ts1)) * half
                        if (rm > 0.3f) drawLine(color, Offset(px + step / 2, mid - rm), Offset(px + step / 2, mid + rm), step)
                    }
                    px += step
                }
            }
        }
        // marker A/B: la linea e il tetto ad angolo verso l'interno del loop, la lettera sotto il tetto (§7z41)
        for ((tm, sel, name) in listOf(Triple(a, 1, "A"), Triple(b, 2, "B"))) {
            if (tm == null) continue
            val xm = x(tm)
            if (xm < -20f || xm > w + 20f) continue
            if (rowH != null) drawLine(t.primary, Offset(xm, 0f), Offset(xm, size.height), (if (dragging == sel) 3.dp else 2.dp).toPx())
            else drawLoopMarker(xm, size.height, sel == 1, name, dragging == sel, t.primary, t.bg, flag)
        }
        // testina (rossa mentre si registra)
        val xp = x(rc.position)
        if (xp in 0f..w) {
            drawRect(if (rc.recording) RecRed else t.ink, Offset(xp - 1f, 0f), Size(2.dp.toPx(), size.height))
            drawCircle(if (rc.recording) RecRed else t.ink, if (dragging == 3) 7.dp.toPx() else 5.dp.toPx(), Offset(xp, size.height - 5.dp.toPx()))
        }
    }
}

// ------------------------------------------------------------------------------------ video

/** Anteprima della camera: la camera si accende finché la vista è in pagina (o per tutta la ripresa). */
@Composable
private fun CameraPreview(video: VideoRecorder, turns: Int, modifier: Modifier = Modifier) {
    val holder = remember { arrayOfNulls<PreviewView>(1) }
    // [turns] quarti di giro orari: con 1 o 3 la vista ha larghezza e altezza scambiate, così una volta ruotata sta nel riquadro
    androidx.compose.foundation.layout.BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val sideways = turns % 2 != 0
        AndroidView(
            factory = { ctx ->
                PreviewView(ctx).apply {
                    implementationMode = PreviewView.ImplementationMode.COMPATIBLE // si ritaglia e scorre come una vista normale
                    scaleType = PreviewView.ScaleType.FIT_CENTER
                    keepScreenOn = true
                }.also { holder[0] = it; video.attachPreview(it) }
            },
            modifier = (if (sideways) Modifier.requiredSize(maxHeight, maxWidth) else Modifier.fillMaxSize())
                .graphicsLayer { rotationZ = turns * 90f },
        )
    }
    DisposableEffect(video) { onDispose { holder[0]?.let { video.detachPreview(it) }; holder[0] = null } }
}

/**
 * Anteprima a schermo intero (doppio tocco sull'anteprima). Audio e ripresa non si fermano: cambia solo la vista.
 * Sotto: riavvio (quadrato; con un loop A-B torna all'inizio della zona) e Rec/Stop. Per scorrere la traccia
 * liberamente si esce dallo schermo intero (doppio tocco o ✕).
 */
@Composable
private fun FullscreenPreview(host: PlayerHost, rc: RecordingController, onClose: () -> Unit) {
    val v = rc.video
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            CameraPreview(v, v.settings.turns, Modifier.fillMaxSize())
            Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures(onDoubleTap = { onClose() }) })
            // in alto: chiusura e comandi della traccia in ascolto (la sessione se ha tracce, altrimenti la base del Player)
            val pl = host.player
            val sessionMode = rc.session?.isEmpty == false
            val hasTrack = sessionMode || pl.fileName != null
            val isPlaying = if (sessionMode) rc.playing else pl.playing
            val canMove = !rc.recording && hasTrack
            Column(
                Modifier.align(Alignment.TopCenter).fillMaxWidth().statusBarsPadding().padding(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    NeuIconButton(NavKind.CLOSE, onClose, size = 44.dp, description = T.s(R.string.close))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    NeuButton("−2 s", { if (sessionMode) rc.skip(-2.0) else pl.seek(pl.position - 2.0) }, Modifier.width(60.dp), enabled = canMove)
                    NeuIconButton(
                        NavKind.PLAY, { if (!isPlaying) { if (sessionMode) rc.togglePlay() else pl.setPlaying(true) } }, size = 48.dp,
                        description = T.s(R.string.play), enabled = canMove, active = isPlaying && canMove,
                    )
                    NeuIconButton(
                        NavKind.PAUSE, { if (isPlaying) { if (sessionMode) rc.togglePlay() else pl.setPlaying(false) } }, size = 48.dp,
                        description = T.s(R.string.pause), enabled = canMove,
                    )
                    NeuIconButton(NavKind.RESTART, { rc.restart() }, size = 48.dp, description = T.s(R.string.restart_from_start), enabled = canMove)
                    NeuButton("+2 s", { if (sessionMode) rc.skip(2.0) else pl.seek(pl.position + 2.0) }, Modifier.width(60.dp), enabled = canMove)
                }
            }
            Column(
                Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                NeuText(
                    formatTime(if (rc.recording) rc.recSeconds else if (rc.session?.isEmpty != false && host.player.fileName != null) host.player.position else rc.position), size = 18, weight = FontWeight.SemiBold,
                    color = if (rc.recording) RecRed else Color.White, maxLines = 1, textAlign = TextAlign.End, reserve = listOf(TIME_RESERVE),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    NeuIconButton(
                        if (rc.recording) NavKind.STOP else NavKind.REC, { rc.toggleRecording() }, size = 72.dp,
                        description = if (rc.recording) T.s(R.string.stop_recording) else T.s(R.string.record), active = rc.recording,
                        enabled = host.running && !rc.exporting && !rc.videoStarting && !rc.videoBuilding,
                    )
                }
            }
        }
    }
}

@Composable
private fun VideoDialog(rc: RecordingController, onDismiss: () -> Unit) {
    val take = rc.videoTake ?: return
    val saved = rc.video.settings.nudgeMs
    var nudge by remember(take.id) { mutableStateOf(saved) }
    // la messa a punto rifà il montaggio dopo una breve pausa (il mix è già pronto: pochi secondi)
    LaunchedEffect(nudge) {
        if (nudge != rc.video.settings.nudgeMs) { delay(700); rc.setVideoNudge(nudge) }
    }
    // rotazione: si sceglie guardando l'anteprima (nessuna elaborazione); il file si rifà una volta sola, al salvataggio
    var turns by remember(take.id) { mutableStateOf(take.videoTurns) }
    val close = { if (turns != rc.videoTake?.videoTurns) rc.setVideoTurns(turns, rebuild = false); onDismiss() }
    val file = rc.videoFile
    AlertDialog(
        onDismissRequest = close,
        title = { DialogTitle(T.s(R.string.video_0, take.name)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                // l'anteprima ha sempre il suo posto (nera finché il video non è pronto) e la preparazione e gli errori stanno
                // sopra di lei: rifacendo il montaggio (sincronia) rotazione e sincronia sotto non si spostano sotto il dito
                androidx.compose.foundation.layout.BoxWithConstraints(
                    Modifier.fillMaxWidth().height(260.dp).clip(RoundedCornerShape(8.dp)).background(Color.Black),
                    contentAlignment = Alignment.Center,
                ) {
                    if (file != null && file.exists()) {
                        // il file pronto ha la sua rotazione: l'anteprima lo gira della differenza fino alla scelta
                        val extra = VideoTurn.normalize(turns - rc.videoFileTurns)
                        androidx.compose.runtime.key(file.path) {
                            AndroidView(
                                factory = { ctx ->
                                    VideoView(ctx).apply {
                                        val mc = MediaController(ctx)
                                        mc.setAnchorView(this)
                                        setMediaController(mc)
                                        setVideoPath(file.absolutePath)
                                        start()
                                    }
                                },
                                modifier = (if (extra % 2 != 0) Modifier.requiredSize(maxHeight, maxWidth) else Modifier.fillMaxSize())
                                    .graphicsLayer { rotationZ = extra * 90f },
                            )
                        }
                    }
                    val error = rc.videoError
                    if (rc.videoBuilding || error != null) {
                        Column(
                            Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color.Black.copy(alpha = 0.6f)).padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            if (rc.videoBuilding) {
                                NeuLabel(T.s(R.string.preparing_video_0, (rc.videoProgress * 100).roundToInt()), alpha = 0.9f, color = Color.White)
                                NeuBar(rc.videoProgress, Modifier.fillMaxWidth())
                            }
                            if (error != null) NeuText(error, size = 12, color = RecRed)
                        }
                    }
                }
                NeuSubTitle(T.s(R.string.image_rotation))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    NeuButton(T.s(R.string.rotate_90), { turns = VideoTurn.normalize(turns + 1) })
                    Box(Modifier.width(52.dp), contentAlignment = Alignment.Center) {
                        NeuText(VideoTurn.degrees(turns).toString() + "°", size = 14, maxLines = 1, textAlign = TextAlign.End, reserve = listOf("000°"))
                    }
                    NeuButton("0", { turns = 0 }, Modifier.width(52.dp))
                }
                NeuText(
                    T.s(R.string.rotate_until_picture_upright_up) +
                        T.s(R.string.video_prepared_once_with_chosen),
                    size = 11, alpha = 0.6f,
                )
                NeuSubTitle(T.s(R.string.sound_picture_sync))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SmallButton("−", T.s(R.string.sound_earlier_by_5_ms)) { nudge = org.nama2.android.rec.VideoSync.clampNudge(nudge - org.nama2.android.rec.VideoSync.NUDGE_STEP_MS) }
                    Box(Modifier.width(84.dp), contentAlignment = Alignment.Center) {
                        NeuText(
                            (if (nudge > 0) "+" else "") + "$nudge ms", size = 14, maxLines = 1, textAlign = TextAlign.End,
                            reserve = listOf("+000 ms", "-000 ms"),
                        )
                    }
                    SmallButton("+", T.s(R.string.sound_later_by_5_ms)) { nudge = org.nama2.android.rec.VideoSync.clampNudge(nudge + org.nama2.android.rec.VideoSync.NUDGE_STEP_MS) }
                    NeuButton("0", { nudge = 0 }, Modifier.width(52.dp))
                }
                NeuText(
                    T.s(R.string.if_sound_arrives_before_picture) +
                        T.s(R.string.value_remembered_for_next_videos),
                    size = 11, alpha = 0.6f,
                )
            }
        },
        confirmButton = { TextButton(onClick = { rc.saveVideo(false, turns) }, enabled = file != null && !rc.videoBuilding) { Text(T.s(R.string.save_movies)) } },
        dismissButton = {
            Row {
                TextButton(onClick = { rc.saveVideo(true, turns) }, enabled = file != null && !rc.videoBuilding) { Text(T.s(R.string.share)) }
                TextButton(onClick = close) { Text(T.s(R.string.close)) }
            }
        },
    )
}

// ------------------------------------------------------------------------------------ tracce

@Composable
private fun TrackCard(
    title: String,
    subtitle: String,
    muted: Boolean,
    gain: Float,
    onMute: () -> Unit,
    onGain: (Float) -> Unit,
    onDelete: () -> Unit,
    enabled: Boolean,
    onRename: (() -> Unit)? = null,
    solo: Boolean = false,
    onSolo: (() -> Unit)? = null,
    reamp: Boolean = false,
    onReamp: (() -> Unit)? = null,
    onVideo: (() -> Unit)? = null,
) {
    var preview by remember { mutableStateOf<Float?>(null) }
    NeuWell(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f).clickable(enabled = enabled && onRename != null) { onRename?.invoke() }) {
                    NeuText(title, size = 14, weight = FontWeight.SemiBold, maxLines = 1, alpha = if (muted) 0.5f else 1f)
                    NeuMeta(subtitle)
                }
                NeuChip("M", muted, onMute)
                if (onSolo != null) NeuChip("Solo", solo, onSolo)
                if (onReamp != null) NeuChip(T.s(R.string.chip_amp), reamp, { if (enabled) onReamp() })
                if (onVideo != null) NeuChip("Video", false, { if (enabled) onVideo() })
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NeuSlider(
                    fraction = (preview ?: gain) / 2f,
                    onPreview = { preview = it * 2f; onGain(it * 2f) },
                    onCommit = { preview = null; onGain(it * 2f) },
                    modifier = Modifier.weight(1f), description = T.s(R.string.volume_0, title), valueText = gainText(preview ?: gain),
                )
                NeuText(gainText(preview ?: gain), size = 12, maxLines = 1, modifier = Modifier.width(62.dp), textAlign = TextAlign.End)
                SmallButton("✕", T.s(R.string.delete_0_2, title), enabled = enabled, onClick = onDelete)
            }
        }
    }
}

// ------------------------------------------------------------------------------------ finestre

@Composable
private fun SessionsDialog(rc: RecordingController, onDismiss: () -> Unit) {
    var confirm by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { DialogTitle(T.s(R.string.sessions)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (rc.sessions.isEmpty()) Text(T.s(R.string.no_sessions_recorded))
                for (s in rc.sessions) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Column(Modifier.weight(1f).clickable { rc.select(s.id); onDismiss() }) {
                            NeuText(s.name, size = 14, weight = if (s.id == rc.session?.id) FontWeight.Bold else FontWeight.Medium, maxLines = 1)
                            NeuMeta(T.s(R.string.takes_0_1, s.takes.size, RecordingController.formatSec(s.lengthSeconds)) + if (s.base != null) T.s(R.string.with_backing) else "")
                        }
                        if (confirm == s.id) TextButton(onClick = { rc.deleteSession(s.id); confirm = null }) { Text(T.s(R.string.delete)) }
                        else SmallButton("✕", T.s(R.string.delete_0_2, s.name)) { confirm = s.id }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { rc.newSession(); onDismiss() }) { Text(T.s(R.string.new_session)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(T.s(R.string.close)) } },
    )
}

@Composable
private fun ExportDialog(rc: RecordingController, onDismiss: () -> Unit) {
    val s = rc.session ?: return
    val contents = buildList {
        add(T.s(R.string.full_mix) to Sessions.Content.MIX)
        add(T.s(R.string.guitar_only) to Sessions.Content.GUITAR)
        if (s.base != null) add(T.s(R.string.backing_only) to Sessions.Content.BASE)
        add(T.s(R.string.direct_guitar_di) to Sessions.Content.DI)
        add(T.s(R.string.separate_tracks) to null)
    }
    var c by remember { mutableStateOf(0) }
    var f by remember { mutableStateOf(0) }
    val formats = RecordingController.Format.entries
    val describe = { content: Sessions.Content?, format: RecordingController.Format ->
        when (content) {
            null -> T.s(R.string.backing_each_take_its_direct)
            Sessions.Content.DI -> T.s(R.string.clean_guitar_without_amp_or)
            else -> T.s(R.string.as_sounds_now_volumes_mutes)
        } + if (format == RecordingController.Format.M4A) T.s(R.string.m4a_compressed_opens_anywhere) else T.s(R.string.wav_lossless_for_working_on)
    }
    // la spiegazione ha lo spazio della più lunga: scegliendo contenuto e formato la finestra non cambia misura (e i chip
    // non si spostano sotto il dito)
    val allDescriptions = contents.flatMap { (_, content) -> formats.map { describe(content, it) } }.distinct()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { DialogTitle(T.s(R.string.export_2)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                NeuSubTitle(T.s(R.string.content))
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    contents.forEachIndexed { i, (label, _) -> NeuChip(label, i == c, { c = i }, Modifier.fillMaxWidth()) }
                }
                NeuSubTitle(T.s(R.string.format))
                NeuChoiceRow(formats.map { it.label }, f, { f = it })
                NeuText(
                    describe(contents[c].second, formats[f]), size = 12, alpha = 0.7f,
                    reserve = allDescriptions, reserveAlign = Alignment.TopStart,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val (_, content) = contents[c]
                rc.export(content ?: Sessions.Content.MIX, formats[f], stems = content == null)
                onDismiss()
            }) { Text(T.s(R.string.export_2)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(T.s(R.string.cancel)) } },
    )
}

@Composable
private fun ProbeDialog(rc: RecordingController, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { DialogTitle(T.s(R.string.delay_measurement)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    T.s(R.string.connect_interfaces_headphone_output_it) +
                        T.s(R.string.close_speaker_app_emits_8),
                )
                Text(T.s(R.string.during_measurement_guitar_backing_are))
                // le due righe dello stato hanno sempre il loro posto: misurando e dopo la misura la finestra non cambia misura
                Text(T.s(R.string.measuring), Modifier.shownIf(rc.probing))
                val last = rc.measuredLatency()?.let { T.s(R.string.last_measurement_for_this_interface, ms(rc.latencyInfo().first)) }
                Reserve(
                    ghosts = { Text(T.s(R.string.last_measurement_for_this_interface, digitsToZero(ms(999.9f))), Modifier.clearAndSetSemantics { }) },
                    alignment = Alignment.TopStart,
                ) { Text(last ?: "") }
            }
        },
        confirmButton = {
            // «Misura» e «Ferma» nello stesso spazio: i pulsanti accanto non si spostano
            TextButton(onClick = { if (rc.probing) rc.cancelProbe() else rc.startProbe() }) {
                Reserve(
                    ghosts = { listOf(T.s(R.string.stop), T.s(R.string.measure)).forEach { Text(it, Modifier.clearAndSetSemantics { }) } },
                    alignment = Alignment.Center,
                ) { Text(if (rc.probing) T.s(R.string.stop) else T.s(R.string.measure)) }
            }
        },
        dismissButton = {
            Row {
                if (!rc.probing && rc.measuredLatency() != null) TextButton(onClick = { rc.forgetMeasuredLatency() }) { Text(T.s(R.string.use_estimate)) }
                TextButton(onClick = onDismiss) { Text(T.s(R.string.close)) }
            }
        },
    )
}

@Composable
internal fun NameDialog(title: String, initial: String, onOk: (String) -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { DialogTitle(title) },
        text = { OutlinedTextField(value = text, onValueChange = { text = it.take(60) }, singleLine = true, modifier = Modifier.fillMaxWidth()) },
        confirmButton = { TextButton(onClick = { onOk(text) }, enabled = text.isNotBlank()) { Text("OK") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(T.s(R.string.cancel)) } },
    )
}

@Composable
private fun ConfirmDialog(title: String, text: String, ok: String, onOk: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { DialogTitle(title) },
        text = { Text(text) },
        confirmButton = { TextButton(onClick = onOk) { Text(ok) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(T.s(R.string.cancel)) } },
    )
}

/** Cosa caricare come base: una traccia audio del telefono o un video di YouTube. */
@Composable
private fun LoadDialog(onAudio: () -> Unit, onYouTube: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { DialogTitle(T.s(R.string.load)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                NeuButton(T.s(R.string.audio_track), onAudio, Modifier.fillMaxWidth(), primary = true)
                NeuButton("YouTube", onYouTube, Modifier.fillMaxWidth())
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(T.s(R.string.cancel)) } },
    )
}

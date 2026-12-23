package org.nama2.android.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.nama2.android.R
import org.nama2.android.T
import org.nama2.android.playalong.BeatGrid
import org.nama2.android.playalong.GridSnap
import org.nama2.android.playalong.LoopControl
import org.nama2.android.playalong.MusicKeys
import org.nama2.android.playalong.PREROLL_BAR
import org.nama2.android.playalong.PlayerController
import org.nama2.android.playalong.PlayerLoop
import org.nama2.android.playalong.SpeedTrainer
import org.nama2.android.playalong.formatTime
import org.nama2.android.rec.RecordingController
import org.nama2.android.rec.Session
import org.nama2.android.rec.Take
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

/*
 * Studio in orizzontale (§7z56): con un brano l'onda, il loop, il trasporto e i pannelli Tempo, Tonalità e Loop; con una
 * sessione le tracce coi loro comandi di fianco alle onde. Sul telefono e sul tablet piccolo i pannelli sono schede; quello
 * che nel disegno non c'è (video, metronomo, volume della base, latenza) si apre dal ⋯ in un riquadro a destra.
 */

/** Quello che copre una parte della pagina. */
private enum class StudioExtra { NONE, VIDEO, VOLUME, METRONOME, LATENCY, LOOP }

/** La parte di onda che si vede: ampiezza in secondi (0 = tutta) e inizio, se è ferma dove l'hai messa. */
private class WaveView(val span: Double, val onSpan: (Double) -> Unit, val free: Double?, val onFree: (Double?) -> Unit)

@Composable
internal fun WideStudio(host: PlayerHost, onPresets: () -> Unit) {
    val rc = host.recorder
    val pc = host.player
    // solo con l'app visibile, come in verticale
    val visible = host.foreground
    LaunchedEffect(rc, visible) { while (isActive && visible) { rc.poll(); delay(33) } }
    val ui = remember { StudioUi() }
    var extra by rememberSaveable { mutableStateOf(StudioExtra.NONE) }
    StudioDialogs(host, ui)
    LaunchedEffect(pc, visible) { while (isActive && visible) { pc.poll(); delay(33) } }
    val s = rc.session
    // la sessione si vede quando ha tracce (non durante il primo giro registrato dal loop del Player: lì si guarda il brano)
    val session = s?.takeIf { !it.isEmpty && !rc.playerPass }
    WidePage(host, { StudioPlate(host, ui, session != null) { extra = it } }) {
        if (extra == StudioExtra.VIDEO) {
            VideoPage(host, ui) { extra = StudioExtra.NONE }
            return@WidePage
        }
        if (session != null) SessionView(host, ui, session) { extra = it } else SongView(host, ui) { extra = it }
        if (extra != StudioExtra.NONE) StudioSheet(host, ui, extra) { extra = StudioExtra.NONE }
        StudioNotices(host)
    }
}

// ------------------------------------------------------------------------------------------
// Targa
// ------------------------------------------------------------------------------------------

@Composable
private fun RowScope.StudioPlate(host: PlayerHost, ui: StudioUi, sessionView: Boolean, onExtra: (StudioExtra) -> Unit) {
    val d = wd
    val roomy = !d.phone && !d.small
    val rc = host.recorder
    val pc = host.player
    val s = rc.session
    val idle = !rc.recording
    val canExport = s != null && s.hasTracks && idle && !rc.exporting
    val videoOn = rc.video.settings.enabled
    val videoText = { on: Boolean -> "Video: " + T.s(if (on) R.string.on else R.string.off).lowercase() }
    PlatePower(host)
    if (!(d.phone && host.easy)) PlateTuner(host)
    PlateSignals(host, loop = false)
    // che cosa sta facendo; sul tablet, con la sessione, sta di fianco al trasporto
    val doing = if (roomy && sessionView) "" else studioStatus(host)
    PlateTitle(
        s?.name ?: T.s(R.string.no_session), doing.ifEmpty { studioNote(rc) },
        Modifier.clip(RoundedCornerShape(8.dp)).clickable(enabled = s != null && idle, onClickLabel = T.s(R.string.rename)) { ui.renamingSession = true },
    )
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(d.of(7.dp, 8.dp))) {
        if (roomy && !sessionView) PlateText(videoText(videoOn), { onExtra(StudioExtra.VIDEO) }, reserve = listOf(videoText(true), videoText(false)))
        if (roomy || !sessionView) PlateText(T.s(R.string.load), { ui.load = true }, enabled = idle)
        PlateText(T.s(R.string.sessions), { ui.sessions = true }, enabled = idle)
        if (roomy && sessionView) PlateText(T.s(R.string.new_label), { rc.newSession() }, enabled = idle)
        if (sessionView) PlateText(T.s(R.string.export), { ui.export = true }, enabled = canExport)
        Box {
            var menu by remember { mutableStateOf(false) }
            PlateGlyph(NavKind.DOTS, T.s(R.string.more_options), { menu = true })
            val items = buildList {
                if (!roomy || sessionView) add(WMenuItem(videoText(videoOn)) { onExtra(StudioExtra.VIDEO) })
                if (!roomy) {
                    if (sessionView) {
                        add(WMenuItem(T.s(R.string.load), enabled = idle) { ui.load = true })
                        add(WMenuItem(T.s(R.string.session_loop_title)) { onExtra(StudioExtra.LOOP) })
                    } else if (pc.fileName != null) add(WMenuItem(T.s(R.string.backing_volume)) { onExtra(StudioExtra.VOLUME) })
                    if (sessionView || pc.fileName != null) add(WMenuItem(T.s(R.string.metronome)) { onExtra(StudioExtra.METRONOME) })
                }
                if (!roomy || !sessionView) {
                    add(WMenuItem(T.s(R.string.delay_compensation)) { onExtra(StudioExtra.LATENCY) })
                    add(WMenuItem(T.s(R.string.new_session), enabled = idle && s?.isEmpty != true) { rc.newSession() })
                }
                if (!sessionView) add(WMenuItem(T.s(R.string.export), enabled = canExport) { ui.export = true })
                if (!roomy && !sessionView && pc.fileName != null) add(WMenuItem(T.s(R.string.close_backing), enabled = idle) { pc.close() })
                if (!roomy && sessionView) add(WMenuItem(T.s(R.string.loop_station)) { host.loopStation.open() })
            }
            WMenu(menu, items) { menu = false }
        }
        if (roomy || !sessionView) PlateGlyph(NavKind.LOOP, T.s(R.string.loop_station), { host.loopStation.open() }, selected = host.loopStation.active)
        if (roomy) Spacer(Modifier.width(4.dp))
        PlateMode(host)
    }
    if (!d.phone) PlateCpu(host)
}

// ------------------------------------------------------------------------------------------
// Pezzi comuni: tempi, trasporto, zoom, loop
// ------------------------------------------------------------------------------------------

/** Il tempo da mostrare: del brano se si suona solo su quello, altrimenti della sessione (o di quello che si registra). */
private fun shownPosition(host: PlayerHost): Double {
    val rc = host.recorder
    return if (!rc.recording && rc.session?.isEmpty != false && host.player.fileName != null) host.player.position else rc.position
}

/** Tempo trascorso, con battuta e battito. [grid] = i battiti del brano o della sessione. */
@Composable
private fun ElapsedTime(host: PlayerHost, grid: BeatGrid?, total: Double, right: Boolean = false) {
    val d = wd
    val pos = shownPosition(host)
    Column(Modifier.widthIn(min = d.of(62.dp, 118.dp, 90.dp)), horizontalAlignment = if (right) Alignment.End else Alignment.Start) {
        val size = d.of(20f, 28f, 23f)
        WText(
            formatTime(pos), size, weight = FontWeight.Bold, line = size * 1.15f, color = if (host.recorder.recording) RecRed else LocalNeu.current.ink,
            align = if (right) TextAlign.End else TextAlign.Start, reserve = listOf(digitsToZero(formatTime(max(total, pos)))),
        )
        WMeta(beatText(grid, pos), reserve = listOf("000 · 0"), align = if (right) TextAlign.End else TextAlign.Start)
    }
}

/** Quanto manca e quanto dura in tutto. */
@Composable
private fun RemainingTime(host: PlayerHost, total: Double, right: Boolean) {
    val d = wd
    Column(Modifier.widthIn(min = d.of(62.dp, 118.dp, 90.dp)), horizontalAlignment = if (right) Alignment.End else Alignment.Start) {
        val size = d.of(18f, 28f, 21f)
        WText(
            "−" + formatTime(max(0.0, total - shownPosition(host))), size, weight = FontWeight.SemiBold, line = d.of(24f, 31f, 27f),
            color = LocalNeu.current.ink2, align = if (right) TextAlign.End else TextAlign.Start, reserve = listOf("−" + digitsToZero(formatTime(total))),
        )
        WMeta(formatTime(total))
    }
}

/** − ■ Rec Play +. [tight] = più piccoli, sotto le tracce della sessione sul telefono. */
@Composable
private fun TransportKeys(host: PlayerHost, tight: Boolean = false) {
    val d = wd
    val rc = host.recorder
    val tr = remember(host) { StudioTransport(host) }
    val stepW = d.of(if (tight) 42.dp else 44.dp, 68.dp, 54.dp)
    val stepH = d.of(42.dp, 50.dp, 46.dp)
    val sign = d.of(22f, 26f, 24f)
    val stop = d.of(if (tight) 42.dp else 44.dp, 52.dp, 48.dp)
    val rec = d.of(if (tight) 46.dp else 56.dp, 66.dp, 60.dp)
    val play = d.of(if (tight) 46.dp else 50.dp, 60.dp, 54.dp)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(d.of(if (tight) 6.dp else 7.dp, 14.dp, 9.dp))) {
        WBtn("−", { tr.skip(-1) }, Modifier.width(stepW), height = stepH, hPad = 0.dp, size = sign, enabled = tr.canMove, description = tr.skipText(-1))
        WRound(NavKind.RESTART, T.s(R.string.restart_from_start), { rc.restart() }, size = stop, enabled = tr.canMove)
        WRound(
            if (rc.recording) NavKind.STOP else NavKind.REC, tr.recordText, { rc.toggleRecording() }, size = rec, icon = rec * 0.5f,
            active = rc.recording, enabled = tr.canRecord,
        )
        WRound(
            if (tr.playing) NavKind.PAUSE else NavKind.PLAY, tr.playText, { tr.togglePlay() }, size = play, icon = play * 0.5f, active = tr.playing,
            enabled = tr.canPlay,
        )
        WBtn("+", { tr.skip(1) }, Modifier.width(stepW), height = stepH, hPad = 0.dp, size = sign, enabled = tr.canMove, description = tr.skipText(1))
    }
}

/** Zoom dell'onda: − +, tutto, e «Segui» acceso finché la vista va dietro alla testina. */
@Composable
private fun ZoomKeys(v: WaveView, position: Double, total: Double, enabled: Boolean, all: Boolean) {
    val d = wd
    val w = Modifier.width(d.of(44.dp, 52.dp, 48.dp))
    val h = d.of(36.dp, 44.dp, 42.dp)
    val sign = d.of(19f, 23f, 21f)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(d.of(8.dp, 7.dp))) {
        WBtn(
            "−", { zoomView(position, total, v.span, v.free, 0.5f, v.onSpan, v.onFree) }, w, height = h, hPad = 0.dp, size = sign,
            enabled = enabled && v.span > 0.0, description = T.s(R.string.zoom_out),
        )
        WBtn(
            "+", { zoomView(position, total, v.span, v.free, 2f, v.onSpan, v.onFree) }, w, height = h, hPad = 0.dp, size = sign,
            enabled = enabled && total > 4.0, description = T.s(R.string.zoom_in),
        )
        if (all) WSmall(T.s(R.string.wave_all), { v.onSpan(0.0); v.onFree(null) }, enabled = enabled && v.span > 0.0)
        WMini(T.s(R.string.wave_follow), v.free == null, { v.onFree(null) }, enabled = enabled, size = d.of(15f, 16f))
    }
}

/** A, B, il loop acceso o spento e, con [shift], ‹‹ ›› per spostarlo. */
@Composable
private fun LoopKeys(lc: LoopControl, editable: Boolean, shift: Boolean = true) {
    val d = wd
    val a = lc.loopA != null
    val b = lc.loopB != null
    val has = lc.hasContent && editable
    val w = d.of(42.dp, 52.dp, 48.dp)
    val h = d.of(40.dp, 44.dp)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(d.of(if (shift) 3.dp else 6.dp, 6.dp))) {
        MarkerButton(true, a, { lc.markA() }, has, h, T.s(R.string.loop_mark_a), w, d.of(25.dp, 30.dp, 27.dp))
        MarkerButton(false, b, { lc.markB() }, has, h, T.s(R.string.loop_mark_b), w, d.of(25.dp, 30.dp, 27.dp))
        WRound(NavKind.LOOP, "Loop A-B", { lc.toggleLoop() }, size = h, icon = d.of(19.dp, 21.dp), active = lc.loopOn, enabled = a && b && editable)
        if (shift) {
            val sw = Modifier.width(d.of(40.dp, 50.dp, 46.dp))
            WBtn("‹‹", { lc.shiftLoop(-1) }, sw, height = h, hPad = 0.dp, size = d.of(20f, 22f), enabled = a && b && editable, description = T.s(R.string.loop_shift_back))
            WBtn("››", { lc.shiftLoop(1) }, sw, height = h, hPad = 0.dp, size = d.of(20f, 22f), enabled = a && b && editable, description = T.s(R.string.loop_shift_fwd))
        }
    }
}

private fun snapNames(): List<String> = listOf(T.s(R.string.loop_snap_off)) + GridSnap.DIVISIONS.map { GridSnap.label(it) }

private fun snapIndex(lc: LoopControl): Int = if (lc.snapDiv == 0) 0 else GridSnap.DIVISIONS.indexOf(lc.snapDiv) + 1

private fun chooseSnap(lc: LoopControl, i: Int) = lc.chooseSnapDiv(if (i <= 0) 0 else GridSnap.DIVISIONS[i - 1])

private fun barsIndex(lc: LoopControl): Int = loopBarsOf(lc)?.let { LoopBarChoices.indexOf(it) } ?: -1

@Composable
private fun SnapDrop(lc: LoopControl, enabled: Boolean) =
    WDrop(T.s(R.string.loop_snap_label), snapNames(), snapIndex(lc), { chooseSnap(lc, it) }, enabled = enabled, hPad = wd.of(7.dp, 13.dp))

/** Registrando sul loop: il giro, i layer, e togliere l'ultimo senza fermare. */
@Composable
private fun RowScope.LoopRecRow(rc: RecordingController) {
    Box(Modifier.size(10.dp).background(RecRed, CircleShape))
    WText(loopRecText(rc), wd.of(16f, 18f), Modifier.weight(1f).padding(horizontal = 10.dp), FontWeight.Bold, RecRed)
    WSmall(T.s(R.string.loop_undo_layer), { rc.undoLastLayer() }, enabled = rc.canUndoLayer, hPad = 14.dp)
}

/** La riga del loop sotto l'onda: sul telefono battute e snap sono tendine, sul tablet c'è tutto in vista. */
@Composable
private fun LoopRow(lc: LoopControl, rc: RecordingController) {
    val d = wd
    val editable = !rc.recording
    val has = lc.hasContent && editable
    Row(Modifier.fillMaxWidth().height(d.of(40.dp, 46.dp, 44.dp)), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        if (rc.loopRecording) LoopRecRow(rc)
        else {
            LoopKeys(lc, editable)
            if (!d.phone && !d.small) LoopChoices(lc, rc, has, editable)
            else if (lc.grid != null) {
                WDrop(
                    T.s(R.string.loop_bars_label), LoopBarChoices.map { "$it" }, barsIndex(lc), { lc.loopBars(LoopBarChoices[it]) }, enabled = has,
                    hPad = d.of(7.dp, 13.dp),
                )
                SnapDrop(lc, editable)
            }
        }
    }
}

/** Battute, snap e Un giro / Overdub in vista, divisi da un filo. */
@Composable
private fun LoopChoices(lc: LoopControl, rc: RecordingController, has: Boolean, editable: Boolean) {
    val hair = LocalNeu.current.hair
    if (lc.grid != null) {
        Box(Modifier.size(1.dp, 28.dp).background(hair))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            WLabel(T.s(R.string.loop_bars_label))
            Row(Modifier.alpha(if (has) 1f else 0.45f)) {
                WMinis(LoopBarChoices.map { "$it" }, barsIndex(lc), { if (has) lc.loopBars(LoopBarChoices[it]) }, width = 44.dp)
            }
        }
        Box(Modifier.size(1.dp, 28.dp).background(hair))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            WLabel(T.s(R.string.loop_snap_label))
            Row(Modifier.alpha(if (editable) 1f else 0.45f)) {
                WMinis(snapNames(), snapIndex(lc), { if (editable) chooseSnap(lc, it) }, width = 47.dp)
            }
        }
        Box(Modifier.size(1.dp, 28.dp).background(hair))
    }
    RecModeKeys(rc)
}

/** Che cosa fa Rec sul loop: un giro solo, o overdub continuo. */
@Composable
private fun RecModeKeys(rc: RecordingController, fill: Boolean = false) = Row(Modifier.alpha(if (rc.recording) 0.45f else 1f)) {
    WMinis(
        listOf(T.s(R.string.loop_rec_one), T.s(R.string.loop_bar_overdub)), rc.loopRecMode, { if (!rc.recording) rc.chooseLoopRecMode(it) },
        if (fill) Modifier.fillMaxWidth() else Modifier, hPad = 10.dp, fill = fill,
    )
}

/** I loop salvati e «Salva»: un tocco richiama, un secondo tocco su quello in uso apre le sue opzioni. */
@Composable
private fun SavedLoops(lc: LoopControl, editable: Boolean, modifier: Modifier = Modifier, height: Dp = wd.miniH) {
    val a = lc.loopA
    val b = lc.loopB
    var naming by remember { mutableStateOf(false) }
    var renaming by remember { mutableIntStateOf(-1) }
    if (naming) NameDialog(T.s(R.string.loop_name), lc.defaultLoopName(), { lc.saveLoop(it); naming = false }, { naming = false })
    lc.savedLoops.getOrNull(renaming)?.let { l -> NameDialog(T.s(R.string.rename), l.name, { lc.renameLoop(renaming, it); renaming = -1 }, { renaming = -1 }) }
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(wd.of(4.dp, 7.dp))) {
        WScrollRow(Modifier.weight(1f), gap = wd.of(4.dp, 7.dp)) {
            lc.savedLoops.forEachIndexed { i, l ->
                val current = a != null && b != null && abs(a - l.a) < 0.005 && abs(b - l.b) < 0.005
                var menu by remember { mutableStateOf(false) }
                Box {
                    WMini(l.name, current, { if (current) menu = true else lc.recallLoop(i) }, height = height, enabled = editable)
                    WMenu(
                        menu, listOfNotNull(
                            WMenuItem(T.s(R.string.rename)) { renaming = i },
                            if (a != null && b != null) WMenuItem(T.s(R.string.loop_take_ab)) { lc.overwriteLoop(i) } else null,
                            WMenuItem(T.s(R.string.delete), danger = true) { lc.deleteLoop(i) },
                        ),
                    ) { menu = false }
                }
            }
        }
        WSmall(
            T.s(R.string.save), { naming = true }, height = height, enabled = a != null && b != null && editable && lc.savedLoops.size < lc.maxSavedLoops,
            hPad = wd.of(12.dp, 15.dp),
        )
    }
}

/** «1:13,5 → 1:31,8», e con [bars] anche quanto è lungo in battute (o in secondi, senza tempo). */
private fun loopRange(lc: LoopControl, bars: Boolean): String {
    val a = lc.loopA
    val b = lc.loopB
    if (a == null && b == null) return T.s(R.string.press_b_while_listening)
    val range = "${a?.let { formatTime(it) } ?: "—"} → ${b?.let { formatTime(it) } ?: "—"}"
    if (!bars || a == null || b == null) return range
    val n = loopBarsOf(lc)
    return range + " · " + (if (n == null) "%.1f s".format(abs(b - a)) else if (n == 1) T.s(R.string.one_bar) else T.s(R.string.n_bars, n))
}

@Composable
private fun RowScope.NudgeKeys(lc: LoopControl, editable: Boolean) {
    val a = lc.loopA != null && editable
    val b = lc.loopB != null && editable
    val h = wd.of(38.dp, 44.dp, 42.dp)
    val size = wd.of(15f, 17f, 16f)
    WSmall("A ‹", { lc.nudgeA(-0.05) }, Modifier.weight(1f), a, height = h, size = size, hPad = 0.dp, description = T.s(R.string.nudge_a_back))
    WSmall("A ›", { lc.nudgeA(0.05) }, Modifier.weight(1f), a, height = h, size = size, hPad = 0.dp, description = T.s(R.string.nudge_a_forward))
    WSmall("B ‹", { lc.nudgeB(-0.05) }, Modifier.weight(1f), b, height = h, size = size, hPad = 0.dp, description = T.s(R.string.nudge_b_back))
    WSmall("B ›", { lc.nudgeB(0.05) }, Modifier.weight(1f), b, height = h, size = size, hPad = 0.dp, description = T.s(R.string.nudge_b_forward))
}

private fun prerollNames(): List<String> = Prerolls.map { if (it == 0) "No" else if (it == PREROLL_BAR) T.s(R.string.one_bar) else "$it s" }

// ------------------------------------------------------------------------------------------
// Con un brano (o senza niente)
// ------------------------------------------------------------------------------------------

@Composable
private fun SongView(host: PlayerHost, ui: StudioUi, onExtra: (StudioExtra) -> Unit) {
    val d = wd
    val pc = host.player
    val rc = host.recorder
    var span by rememberSaveable { mutableDoubleStateOf(0.0) }
    var free by remember(pc.fileName) { mutableStateOf<Double?>(null) }
    val view = WaveView(span, { span = it }, free, { free = it })
    val lc = remember(pc) { PlayerLoop(pc) }
    val has = pc.fileName != null
    val total = pc.totalDuration
    // le immagini mute della base da YouTube stanno di fianco all'onda, al passo del motore; «Video» le nasconde
    val film = pc.videoFile != null
    var images by rememberSaveable { mutableStateOf(true) }
    val filmKey: @Composable () -> Unit = { if (film) WMini("Video", images, { images = !images }, size = d.of(15f, 16f)) }
    val wave: @Composable (Modifier) -> Unit = { m ->
        BoxWithConstraints(m.fillMaxWidth()) {
            val w = maxWidth
            val h = maxHeight
            if (has) Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(d.gap)) {
                if (film && images) YouTubeVideoView(pc, Modifier.heightIn(max = h).widthIn(max = w * 0.6f), fit = true)
                Box(Modifier.weight(1f)) { WaveformView(pc, span, { span = it }, free, { free = it }, h) }
            } else Box(Modifier.fillMaxSize().wTrack(), contentAlignment = Alignment.Center) {
                WBtn(T.s(R.string.load), { ui.load = true }, primary = true, enabled = !rc.recording)
            }
        }
    }
    if (d.phone || d.small) {
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(d.gap)) {
            Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(d.of(8.dp, 12.dp))) {
                Row(Modifier.fillMaxWidth().height(d.of(36.dp, 42.dp)), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    WText(pc.fileName ?: T.s(R.string.no_track), d.of(16f, 18f), Modifier.weight(1f).padding(start = 2.dp), FontWeight.Bold)
                    filmKey()
                    ZoomKeys(view, pc.position, total, has, all = false)
                }
                wave(Modifier.weight(1f))
                LoopRow(lc, rc)
                Row(Modifier.fillMaxWidth().height(d.of(60.dp, 66.dp)), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    ElapsedTime(host, pc.grid, total)
                    TransportKeys(host)
                    RemainingTime(host, total, right = true)
                }
            }
            Column(Modifier.width(d.of(230.dp, 300.dp)).fillMaxHeight().wPanel()) {
                if (has) SongTabs(pc, rc, lc) else MetronomePanel(rc)
            }
        }
        return
    }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.fillMaxWidth().weight(1f).wPanel().padding(horizontal = 14.dp, vertical = 8.dp)) {
            Row(Modifier.fillMaxWidth().height(46.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    WText(
                        pc.fileName?.let { T.s(R.string.rec_on_backing, it) } ?: T.s(R.string.no_track), 18f, Modifier.weight(1f, fill = false), FontWeight.Bold,
                    )
                    if (has) WRound(NavKind.CLOSE, T.s(R.string.close_backing), { pc.close() }, size = 40.dp, enabled = !rc.recording)
                }
                filmKey()
                ZoomKeys(view, pc.position, total, has, all = true)
                Row(Modifier.weight(1f), Arrangement.End, Alignment.CenterVertically) {
                    if (has) {
                        WLabel(T.s(R.string.backing_volume))
                        BackingSlider(pc, Modifier.padding(horizontal = 10.dp).width(180.dp))
                        WText(backingDbText(pc.volumeDb), 17f, align = TextAlign.End, reserve = listOf("−40,0 dB"))
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            wave(Modifier.weight(1f))
            Spacer(Modifier.height(2.dp))
            LoopRow(lc, rc)
        }
        TabletTransport(host, pc.grid, total) {
            val m = rc.metronome
            Row(
                Modifier.width(312.dp).height(66.dp).wPanel().padding(start = 18.dp, end = 14.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(Modifier.weight(1f).clickable(onClickLabel = T.s(R.string.metronome_more), role = Role.Button) { onExtra(StudioExtra.METRONOME) }) {
                    WText(T.s(R.string.metronome), 18f, weight = FontWeight.Bold)
                    WMeta("${metronomeBpm(rc).roundToInt()} BPM · " + metronomeDetail(rc), size = 15f)
                }
                WSwitch(m.on, T.s(R.string.metronome), { m.toggle() })
            }
        }
        Row(Modifier.fillMaxWidth().height(354.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (has) {
                TempoPanel(pc, Modifier.width(346.dp))
                KeyPanel(pc, Modifier.width(346.dp))
                LoopPanel(pc, lc, rc, Modifier.weight(1f))
            } else {
                Column(Modifier.weight(1f).fillMaxHeight().wPanel()) { MetronomePanel(rc) }
                LatencyPanel(host, ui, Modifier.width(404.dp))
            }
        }
    }
}

/** Livelli, tempi e trasporto del tablet; [end] = quello che sta a destra. */
@Composable
private fun TabletTransport(host: PlayerHost, grid: BeatGrid?, total: Double, end: @Composable () -> Unit) {
    val rc = host.recorder
    Row(Modifier.fillMaxWidth().height(68.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        // sempre presenti, spenti finché non si registra
        Column(Modifier.width(164.dp).alpha(if (rc.recording) 1f else 0.6f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            RecLevel("DI", rc.diLevel, host.running && rc.recording)
            RecLevel(T.s(R.string.gtr), rc.wetLevel, host.running && rc.recording)
        }
        ElapsedTime(host, grid, total, right = true)
        TransportKeys(host)
        RemainingTime(host, total, right = false)
        end()
    }
}

@Composable
private fun RecLevel(name: String, peak: Float, on: Boolean) {
    val db = 20f * log10(max(peak, 1e-6f))
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        WLabel(name, Modifier.width(46.dp))
        NeuBar(if (on) ((db + 60f) / 60f).coerceIn(0f, 1f) else 0f, Modifier.weight(1f), 13.dp, clip = on && peak >= 0.98f)
        WText(if (on && peak > 1e-5f) "%.0f".format(db).replace('-', '−') else "—", 16f, Modifier.width(32.dp), align = TextAlign.End)
    }
}

@Composable
private fun BackingSlider(pc: PlayerController, modifier: Modifier) = NeuSlider(
    fraction = (pc.volumeDb + 40f) / 46f, onPreview = { pc.chooseVolume(-40f + it * 46f) }, onCommit = { pc.chooseVolume(-40f + it * 46f) },
    modifier = modifier, description = T.s(R.string.backing_volume), valueText = backingDbText(pc.volumeDb),
)

// ------------------------------------------------------------------------------------ Tempo, Tonalità, Loop: i comandi

@Composable
private fun TempoStepper(pc: PlayerController) {
    val known = pc.bpm > 0
    WStepper(
        if (known) bpmText(pc.targetBpm) else speedPctText(pc.speed),
        if (known) factorText(pc.speed) + " · " + speedPctText(pc.speed) else T.s(if (pc.analyzing || pc.loading) R.string.analyzing_track else R.string.tempo_not_found),
        "−", "+", T.s(R.string.tempo_down), T.s(R.string.tempo_up), { pc.stepTempo(-1) }, { pc.stepTempo(1) }, noteLines = if (known) 1 else 2,
    )
}

@Composable
private fun SpeedSlider(pc: PlayerController) = NeuSlider(
    fraction = pc.speed - 0.5f, onPreview = { pc.chooseSpeed(0.5f + it) }, onCommit = { pc.chooseSpeed(0.5f + it) }, modifier = Modifier.fillMaxWidth(),
    description = T.s(R.string.speed), valueText = speedPctText(pc.speed),
)

private val BpmFactors = listOf(0.5, 1.0, 2.0)

@Composable
private fun FactorKeys(pc: PlayerController, width: Dp, gap: Dp) =
    WMinis(listOf("½×", "1×", "2×"), BpmFactors.indexOf(pc.song.bpmFactor).coerceAtLeast(1), { pc.chooseBpmFactor(BpmFactors[it]) }, width = width, gap = gap)

@Composable
private fun MeterKeys(pc: PlayerController, width: Dp, gap: Dp) =
    WMinis(listOf("3/4", "4/4"), if (pc.song.meter == 3) 0 else 1, { pc.chooseMeter(if (it == 0) 3 else 4) }, width = width, gap = gap)

@Composable
private fun KeyStepper(pc: PlayerController, long: Boolean) {
    val a = pc.analysis
    val key = a?.takeIf { it.hasKey }
    val now = key?.let { MusicKeys.transposed(it.keyTonic, pc.semitones) }
    WStepper(
        if (key != null && now != null) MusicKeys.symbol(now, key.keyMinor) else semitonesText(pc.semitones),
        when {
            key == null || now == null -> T.s(if (pc.analyzing || pc.loading) R.string.analyzing_track else R.string.key_not_found)
            long -> keyLongName(now, key.keyMinor) + " · " + semitonesText(pc.semitones)
            else -> T.s(if (abs(pc.semitones) == 1) R.string.semitones_one_0 else R.string.semitones_0, semitonesText(pc.semitones).substringBefore(' '))
        },
        "♭", "♯", T.s(R.string.semitone_down), T.s(R.string.semitone_up),
        { pc.chooseSemitones(pc.semitones - 1) }, { pc.chooseSemitones(pc.semitones + 1) }, noteLines = if (key != null) 1 else 2,
    )
}

@Composable
private fun CentStepper(pc: PlayerController, long: Boolean) {
    val tuning = pc.analysis?.takeIf { it.hasTuning }?.tuningCents
    WStepper(
        centsShiftText(pc.cents),
        if (tuning == null) "" else T.s(if (long) R.string.heard_reference else R.string.heard_reference_short, "%.1f".format(MusicKeys.referenceHz(tuning + pc.cents))),
        "♭", "♯", T.s(R.string.cent_down), T.s(R.string.cent_up), { pc.chooseCents(pc.cents - 1) }, { pc.chooseCents(pc.cents + 1) },
    )
}

/** A che accordatura è il brano e «Porta a 440». */
@Composable
private fun TuningRow(pc: PlayerController) {
    val a = pc.analysis ?: return
    val tuning = a.takeIf { it.hasTuning }?.tuningCents
    if (tuning == null) {
        WMeta(T.s(R.string.tuning_not_found), maxLines = 2)
        return
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        WMeta(T.s(R.string.track_tuning, centsDecimalText(tuning), "%.1f".format(MusicKeys.referenceHz(tuning))), Modifier.weight(1f), maxLines = 3)
        WSmall(T.s(R.string.tune_to_440), { pc.tuneTo440() }, primary = true, enabled = pc.cents != -tuning.roundToInt(), hPad = 13.dp)
    }
}

/** Tonalità incerta: le due possibili. */
@Composable
private fun KeyDoubt(pc: PlayerController) {
    val key = pc.analysis?.takeIf { it.hasKey && it.keyConfidence < 0.35 && it.altTonic in 0..11 } ?: return
    WMeta(
        T.s(
            R.string.key_uncertain, MusicKeys.symbol(MusicKeys.transposed(key.keyTonic, pc.semitones), key.keyMinor),
            MusicKeys.symbol(MusicKeys.transposed(key.altTonic, pc.semitones), key.altMinor),
        ),
        maxLines = 2,
    )
}

/** Le quattro scelte dell'allenamento progressivo, in [columns] colonne. */
@Composable
private fun TrainerDrops(pc: PlayerController, columns: Int) {
    class Item(val label: String, val options: List<Int>, val value: Int, val text: (Int) -> String, val pick: (Int) -> Unit)
    val items = listOf(
        Item(T.s(R.string.trainer_from), SpeedTrainer.STARTS, pc.trainerStart, { "$it %" }) { pc.chooseTrainer(start = it) },
        Item(T.s(R.string.trainer_to), SpeedTrainer.ENDS, pc.trainerEnd, { "$it %" }) { pc.chooseTrainer(end = it) },
        Item(T.s(R.string.trainer_step), SpeedTrainer.STEPS, pc.trainerStep, { "+$it %" }) { pc.chooseTrainer(step = it) },
        Item(T.s(R.string.trainer_every), SpeedTrainer.EVERY, pc.trainerEvery, { "$it" }) { pc.chooseTrainer(every = it) },
    )
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items.chunked(columns).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                row.forEach { x ->
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        WMeta(x.label)
                        WDrop(x.label, x.options.map(x.text), x.options.indexOf(x.value), { x.pick(x.options[it]) }, Modifier.fillMaxWidth(), showLabel = false, spread = true)
                    }
                }
            }
        }
    }
}

/** Titolo dell'allenamento, a che giro è, e «Avvia»/«Ferma». */
@Composable
private fun TrainerHead(pc: PlayerController) {
    val tr = pc.trainer
    @Suppress("UNUSED_VARIABLE") val loops = pc.trainerLoops // ridisegna a ogni giro
    val ready = pc.loopA != null && pc.loopB != null
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f)) {
            WSub(T.s(R.string.speed_trainer), size = wd.of(15f, 20f, 17f))
            val note = when {
                tr != null -> T.s(R.string.trainer_status, tr.loops + 1) + " · ${tr.speedPct} %" +
                    (if (pc.bpm > 0) " · " + bpmText(pc.bpm * tr.speedPct / 100.0) else "") + (if (tr.done) " · " + T.s(R.string.trainer_done) else "")
                !ready -> T.s(R.string.trainer_needs_loop)
                else -> ""
            }
            if (note.isNotEmpty()) WMeta(note, maxLines = if (wd.phone) 2 else 1)
        }
        val words = listOf(T.s(R.string.trainer_start), T.s(R.string.trainer_stop))
        WBtn(
            if (tr == null) words[0] else words[1], { if (tr == null) pc.startTrainer() else pc.stopTrainer() }, primary = tr == null,
            enabled = ready || tr != null, height = wd.of(38.dp, 44.dp, 42.dp), reserve = words,
        )
    }
}

/** Rec sul loop: un giro o overdub, con la spiegazione, e togliere l'ultimo layer. */
@Composable
private fun LoopRecPart(rc: RecordingController) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.weight(1f)) { RecModeKeys(rc, fill = true) }
        WInfo("Rec", T.s(R.string.loop_rec_one) + ": " + T.s(R.string.loop_rec_one_hint) + "\n\n" + T.s(R.string.loop_rec_overdub) + ": " + T.s(R.string.loop_rec_overdub_hint))
    }
    if (rc.canUndoLayer && !rc.recording) WSmall(T.s(R.string.loop_undo_layer), { rc.undoLastLayer() }, Modifier.fillMaxWidth())
}

// ------------------------------------------------------------------------------------ telefono e tablet piccolo: schede

@Composable
private fun ColumnScope.SongTabs(pc: PlayerController, rc: RecordingController, lc: LoopControl) {
    val d = wd
    var tab by rememberSaveable { mutableIntStateOf(0) }
    Box(Modifier.padding(start = 9.dp, end = 9.dp, top = 8.dp)) {
        WTabs(
            listOf(WTab(T.s(R.string.tab_tempo), weight = 5f), WTab(T.s(R.string.key), weight = 7f), WTab("Loop", weight = 4.4f)), tab, { tab = it },
            Modifier.fillMaxWidth(), height = d.of(42.dp, 46.dp), size = d.of(17f, 19f), spacing = 0.02f,
        )
    }
    val editable = !rc.recording
    key(tab) {
        when (tab) {
            0 -> TabBody({ if (pc.analysis?.hasTempo == true) WSmall(T.s(R.string.downbeat_here), { pc.downbeatHere() }, Modifier.fillMaxWidth()) }) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    WMeta(if (pc.bpm > 0) T.s(R.string.track_bpm, "%.1f".format(pc.bpm)) else "", Modifier.weight(1f))
                    WSmall(T.s(R.string.original), { pc.chooseSpeed(1f) }, enabled = pc.speed != 1f)
                }
                TempoStepper(pc)
                SpeedSlider(pc)
                if (pc.analysis?.hasTempo == true) Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                    FactorKeys(pc, d.of(36.dp, 46.dp), 4.dp)
                    MeterKeys(pc, d.of(39.dp, 48.dp), 4.dp)
                }
            }
            1 -> TabBody({ KeyDoubt(pc); TuningRow(pc) }) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    WLabel(T.s(R.string.transpose), Modifier.weight(1f))
                    WSmall(T.s(R.string.original), { pc.chooseSemitones(0); pc.chooseCents(0) }, enabled = pc.semitones != 0 || pc.cents != 0)
                }
                KeyStepper(pc, long = false)
                WLabel(T.s(R.string.tuning))
                CentStepper(pc, long = false)
            }
            else -> TabBody({
                LoopRecPart(rc)
                WSmall(T.s(R.string.clear), { lc.clearLoop() }, Modifier.fillMaxWidth(), enabled = editable && (lc.loopA != null || lc.loopB != null))
                TrainerHead(pc)
                TrainerDrops(pc, 2)
            }) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    WMeta(loopRange(lc, bars = false), Modifier.weight(1f), color = LocalNeu.current.ink, maxLines = 2)
                    WSmall(T.s(R.string.go), { lc.goToA() }, enabled = editable && lc.loopA != null)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) { NudgeKeys(lc, editable) }
                WDrop("Pre-roll", prerollNames(), Prerolls.indexOf(lc.preroll).coerceAtLeast(0), { lc.choosePreroll(Prerolls[it]) }, Modifier.fillMaxWidth(), hPad = 11.dp, spread = true)
                SavedLoops(lc, editable, Modifier.fillMaxWidth())
            }
        }
    }
}

/** Una scheda: [main] riempie l'altezza come nel disegno, [more] viene dopo, scorrendo. */
@Composable
private fun ColumnScope.TabBody(more: @Composable ColumnScope.() -> Unit, main: @Composable ColumnScope.() -> Unit) {
    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
        val h = maxHeight
        val state = rememberScrollState()
        WScroll(Modifier.fillMaxSize(), gap = 12.dp, padding = PaddingValues(start = 9.dp, end = 9.dp, top = 9.dp, bottom = 10.dp), state = state, fade = 9.dp) {
            Column(Modifier.fillMaxWidth().heightIn(min = (h - 19.dp).coerceAtLeast(0.dp)), verticalArrangement = Arrangement.SpaceBetween, content = main)
            more()
        }
        WScrollbar(state, Modifier.align(Alignment.CenterEnd).padding(end = 3.dp))
    }
}

/** Senza brano: il metronomo, da cui può partire anche un loop di battute. */
@Composable
private fun ColumnScope.MetronomePanel(rc: RecordingController) {
    val m = rc.metronome
    val side = wd.of(12.dp, 18.dp, 14.dp)
    Row(Modifier.fillMaxWidth().padding(start = side, end = side, top = side), verticalAlignment = Alignment.CenterVertically) {
        WCard(T.s(R.string.metronome), Modifier.weight(1f))
        WSwitch(m.on, T.s(R.string.metronome), { m.toggle() })
    }
    WScroll(Modifier.weight(1f).fillMaxWidth(), gap = 12.dp, padding = PaddingValues(horizontal = side, vertical = 10.dp)) { MetronomeControls(rc, more = true) }
}

// ------------------------------------------------------------------------------------ tablet: tre pannelli

@Composable
private fun StudioPanel(modifier: Modifier, title: String, end: @Composable () -> Unit, content: @Composable ColumnScope.() -> Unit) = Column(
    modifier.fillMaxHeight().wPanel().padding(start = 18.dp, end = 18.dp, top = 14.dp, bottom = 16.dp), verticalArrangement = Arrangement.SpaceBetween,
) {
    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        WCard(title, Modifier.weight(1f))
        end()
    }
    content()
}

@Composable
private fun TempoPanel(pc: PlayerController, modifier: Modifier) =
    StudioPanel(modifier, T.s(R.string.tab_tempo), { if (pc.bpm > 0) WMeta(T.s(R.string.track_bpm, "%.1f".format(pc.bpm))) }) {
        TempoStepper(pc)
        SpeedSlider(pc)
        val tempo = pc.analysis?.hasTempo == true
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            if (tempo) FactorKeys(pc, 50.dp, 6.dp) else Spacer(Modifier)
            WSmall(T.s(R.string.original), { pc.chooseSpeed(1f) }, enabled = pc.speed != 1f, hPad = 17.dp, size = 17f)
        }
        if (tempo) Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            MeterKeys(pc, 54.dp, 6.dp)
            WSmall(T.s(R.string.downbeat_here), { pc.downbeatHere() }, hPad = 17.dp, size = 17f)
        }
    }

@Composable
private fun KeyPanel(pc: PlayerController, modifier: Modifier) = StudioPanel(
    modifier, T.s(R.string.key),
    { WSmall(T.s(R.string.original), { pc.chooseSemitones(0); pc.chooseCents(0) }, enabled = pc.semitones != 0 || pc.cents != 0, hPad = 17.dp, size = 17f) },
) {
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        WLabel(T.s(R.string.transpose))
        KeyStepper(pc, long = true)
        KeyDoubt(pc)
    }
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        WLabel(T.s(R.string.tuning))
        CentStepper(pc, long = true)
    }
    TuningRow(pc)
}

@Composable
private fun LoopPanel(pc: PlayerController, lc: LoopControl, rc: RecordingController, modifier: Modifier) {
    val editable = !rc.recording
    val any = lc.loopA != null || lc.loopB != null
    StudioPanel(modifier, "Loop", {
        WMeta(loopRange(lc, bars = true), color = LocalNeu.current.ink)
        WRound(NavKind.CLOSE, T.s(R.string.clear), { lc.clearLoop() }, size = 40.dp, enabled = editable && any)
    }) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            NudgeKeys(lc, editable)
            WSmall(T.s(R.string.go), { lc.goToA() }, enabled = editable && lc.loopA != null, hPad = 15.dp, size = 17f)
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            WLabel("Pre-roll", Modifier.weight(1f))
            WMinis(prerollNames(), Prerolls.indexOf(lc.preroll).coerceAtLeast(0), { lc.choosePreroll(Prerolls[it]) }, hPad = 11.dp)
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            WSub(T.s(R.string.saved_loops))
            if (lc.savedLoops.isEmpty()) WInfo(T.s(R.string.saved_loops), T.s(R.string.no_saved_loops))
            SavedLoops(lc, editable, Modifier.weight(1f))
        }
        TrainerHead(pc)
        TrainerDrops(pc, 4)
    }
}

// ------------------------------------------------------------------------------------------
// Con una sessione: tracce
// ------------------------------------------------------------------------------------------

/** Una traccia della sessione: la base ([take] null) o una take. */
private class Track(private val host: PlayerHost, private val ui: StudioUi, private val s: Session, val take: Take?) {
    private val rc get() = host.recorder
    private val base get() = s.base
    val id: String get() = take?.id ?: "base"
    val name: String get() = take?.name ?: T.s(R.string.backing)
    val muted: Boolean get() = take?.mute ?: (base?.mute == true)
    val gain: Float get() = take?.gain ?: base?.gain ?: 1f
    val solo: Boolean get() = take != null && isSolo(s, take)
    val reamp: Boolean get() = take != null && s.reamp == take.id
    val canReamp: Boolean get() = take?.di != null
    val hasVideo: Boolean get() = take?.video != null
    /** Mentre si registra si toccano solo i layer già chiusi del loop. */
    val editable: Boolean get() = !rc.recording || take?.isLayer == true

    val longNote: String
        get() = if (take == null) base?.let { (it.source ?: "registrata") + baseExtras(it) }.orEmpty()
        else takeNote(s, take) + (if (hasVideo) T.s(R.string.video) else "") + (if (take.lost > 0) T.s(R.string.dropped_samples) else "")
    val shortNote: String
        get() = when {
            take == null -> base?.let { b -> baseExtras(b).removePrefix(" · ").ifEmpty { b.source ?: "registrata" } }.orEmpty()
            take.isLayer -> "layer"
            else -> RecordingController.formatSec(take.frames.toDouble() / s.rate)
        }

    fun toggleMute() { if (take == null) rc.toggleBaseMute() else rc.toggleTakeMute(take.id) }
    fun toggleSolo() { take?.let { rc.soloTake(it.id) } }
    fun toggleReamp() { if (take != null && editable) rc.toggleReamp(take.id) }
    fun openVideo() { if (take != null && editable) rc.openVideo(take.id) }
    fun volume(g: Float) { if (take == null) rc.setBaseGain(g) else rc.setTakeGain(take.id, g) }
    fun rename() { if (editable) take?.let { ui.renaming = it } }
    fun delete() { if (!editable) return; if (take == null) ui.deletingBase = true else ui.deleting = take }
}

private fun tracksOf(host: PlayerHost, ui: StudioUi, s: Session): List<Track> =
    listOfNotNull(if (s.base != null) Track(host, ui, s, null) else null) + s.takes.filter { !it.recording }.map { Track(host, ui, s, it) }

@Composable
private fun SessionView(host: PlayerHost, ui: StudioUi, s: Session, onExtra: (StudioExtra) -> Unit) {
    val d = wd
    val rc = host.recorder
    var span by rememberSaveable { mutableDoubleStateOf(0.0) }
    var free by remember(s.id) { mutableStateOf<Double?>(null) }
    var picked by rememberSaveable(s.id) { mutableStateOf("") }
    val view = WaveView(span, { span = it }, free, { free = it })
    val lc = rc.sessionLoop
    val total = max(rc.lengthSeconds, 1.0)
    val tracks = tracksOf(host, ui, s)
    if (d.phone || d.small) {
        val current = tracks.firstOrNull { it.id == picked } ?: tracks.firstOrNull { it.reamp } ?: tracks.lastOrNull()
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(d.of(5.dp, 9.dp))) {
            TrackArea(rc, s, tracks, view, total, Modifier.weight(1f)) { tr -> TrackRow(tr, tr.id == current?.id) { picked = tr.id } }
            if (rc.loopRecording) Row(
                Modifier.fillMaxWidth().height(d.of(46.dp, 56.dp)).wPanel(14.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically,
            ) { LoopRecRow(rc) }
            else if (current != null) PickedTrack(current)
            Row(Modifier.fillMaxWidth().height(d.of(46.dp, 60.dp)), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                LoopKeys(lc, !rc.recording, shift = false)
                ElapsedTime(host, rc.sessionGrid, total)
                TransportKeys(host, tight = true)
                RemainingTime(host, total, right = true)
                if (lc.grid != null) SnapDrop(lc, !rc.recording)
            }
        }
        return
    }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.fillMaxWidth().weight(1f).wPanel().padding(horizontal = 14.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            TrackArea(rc, s, tracks, view, total, Modifier.weight(1f)) { TrackCardWide(it) }
            LoopRow(lc, rc)
        }
        TabletTransport(host, rc.sessionGrid, total) {
            // «In riproduzione» e, sotto, che cosa passa dall'ampli
            val status = studioStatus(host)
            Column(Modifier.width(312.dp), horizontalAlignment = Alignment.End) {
                WText(status.substringBefore(" · "), 18f, weight = FontWeight.Bold, color = if (rc.recording) RecRed else LocalNeu.current.ink)
                WMeta(status.substringAfter(" · ", ""))
            }
        }
        Row(Modifier.fillMaxWidth().height(162.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            val a = lc.loopA
            val b = lc.loopB
            SmallPanel(T.s(R.string.session_loop_title), Modifier.weight(1f), {
                WSwitch(lc.loopOn, T.s(R.string.session_loop_title), { lc.toggleLoop() }, enabled = a != null && b != null && !rc.recording)
            }) {
                WText(
                    if (a != null && b != null) formatTime(a) + " – " + formatTime(b) + " · " + T.s(if (lc.loopOn) R.string.on else R.string.off) else T.s(R.string.session_loop_none),
                    17f, Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = T.s(R.string.loop_menu)) { onExtra(StudioExtra.LOOP) },
                    FontWeight.SemiBold, if (lc.loopOn) LocalNeu.current.primary else LocalNeu.current.ink,
                )
                SavedLoops(lc, !rc.recording, Modifier.fillMaxWidth(), height = 46.dp)
            }
            val m = rc.metronome
            SmallPanel(T.s(R.string.metronome), Modifier.weight(1f), { WSwitch(m.on, T.s(R.string.metronome), { m.toggle() }) }) {
                WText("${metronomeBpm(rc).roundToInt()} BPM · " + metronomeDetail(rc), 17f, weight = FontWeight.SemiBold)
                Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                    WBtn(T.s(R.string.metronome_tap), { m.tap() }, enabled = !m.following, height = 46.dp)
                    WBtn(T.s(R.string.metronome_more), { onExtra(StudioExtra.METRONOME) }, height = 46.dp)
                }
            }
            LatencyPanel(host, ui, Modifier.width(404.dp))
        }
    }
}

/** Le tracce: comandi a sinistra e onde a destra, che scorrono insieme; sopra, ferme, le battute e le lettere di A e B. */
@Composable
private fun TrackArea(
    rc: RecordingController, s: Session, tracks: List<Track>, v: WaveView, total: Double, modifier: Modifier, row: @Composable (Track) -> Unit,
) {
    val d = wd
    val roomy = !d.phone && !d.small
    val left = d.of(176.dp, 446.dp, 220.dp)
    val rowH = d.of(38.dp, 80.dp, 48.dp)
    val gap = d.of(4.dp, 5.dp)
    val between = d.of(8.dp, 12.dp, 9.dp)
    val scroll = rememberScrollState()
    Column(modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().height(d.of(22.dp, 51.dp, 26.dp)), horizontalArrangement = Arrangement.spacedBy(between), verticalAlignment = Alignment.Bottom) {
            Box(Modifier.width(left).fillMaxHeight(), contentAlignment = if (roomy) Alignment.TopStart else Alignment.CenterStart) {
                if (roomy) ZoomKeys(v, rc.position, total, true, all = true)
                else if (v.span > 0.0) Row(Modifier.fillMaxSize()) {
                    // ingrandita con due dita: si torna indietro da qui
                    WLink(T.s(R.string.wave_all), Modifier.weight(1f)) { v.onSpan(0.0); v.onFree(null) }
                    if (v.free != null) WLink(T.s(R.string.wave_follow), Modifier.weight(1f)) { v.onFree(null) }
                }
            }
            TimelineHead(rc, v.span, v.free, Modifier.weight(1f).height(d.of(22.dp, 33.dp, 26.dp)))
        }
        Row(
            Modifier.weight(1f).fillMaxWidth().fadeScroll(scroll, vertical = true, size = 14.dp).verticalScroll(scroll),
            horizontalArrangement = Arrangement.spacedBy(between),
        ) {
            Column(Modifier.width(left), verticalArrangement = Arrangement.spacedBy(gap)) {
                tracks.forEach { tr -> key(tr.id) { Box(Modifier.fillMaxWidth().height(rowH)) { row(tr) } } }
            }
            val n = laneCount(s)
            if (n > 0) Box(Modifier.weight(1f)) {
                Timeline(rc, s, rowH * n + gap * (n - 1), v.span, v.onSpan, v.free, v.onFree, rowH = rowH, rowGap = gap)
            }
        }
    }
}

@Composable
private fun WLink(text: String, modifier: Modifier, onClick: () -> Unit) = Box(
    modifier.fillMaxHeight().clickable(role = Role.Button, onClick = onClick).padding(start = 10.dp), contentAlignment = Alignment.CenterStart,
) { WMeta(text, color = LocalNeu.current.primary) }

/** Tasto di una traccia (M, S, Ampli…). */
@Composable
private fun TrackKey(text: String, on: Boolean, description: String, onClick: () -> Unit, height: Dp, width: Dp? = null, radius: Dp = height / 2, enabled: Boolean = true) {
    val t = LocalNeu.current
    WPill(
        onClick, if (width != null) Modifier.width(width) else Modifier, height, radius, if (width != null) 0.dp else 12.dp, selected = on, enabled = enabled,
        description = description, state = T.s(if (on) R.string.on else R.string.off), role = Role.Switch,
    ) { WKeyText(text, wd.of(15f, 16f), on, if (on) t.primary else t.ink) }
}

/** Una traccia sul telefono: nome, Solo e Muto; toccando il nome i suoi comandi vanno nella striscia sotto. */
@Composable
private fun TrackRow(tr: Track, picked: Boolean, onPick: () -> Unit) {
    val d = wd
    val t = LocalNeu.current
    val shape = RoundedCornerShape(9.dp)
    Row(
        Modifier.fillMaxSize().wWell(9.dp).then(if (picked) Modifier.border(2.dp, t.primary, shape) else Modifier).padding(end = 3.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Column(
            Modifier.weight(1f).fillMaxHeight().clip(shape).selectable(picked, role = Role.Tab, onClick = onPick).padding(start = 10.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            WText(tr.name, d.of(16f, 17f), weight = FontWeight.Bold, color = if (picked) t.primary else t.ink, line = d.of(17f, 20f))
            WText(tr.shortNote, d.of(13f, 15f), color = t.ink2, line = d.of(14f, 18f))
        }
        val h = d.of(36.dp, 42.dp)
        if (tr.take != null) TrackKey("S", tr.solo, T.s(R.string.solo_0, tr.name), { tr.toggleSolo() }, h, 40.dp, 10.dp)
        TrackKey("M", tr.muted, T.s(R.string.mute_0, tr.name), { tr.toggleMute() }, h, 40.dp, 10.dp)
    }
}

/** I comandi della traccia scelta sul telefono. */
@Composable
private fun PickedTrack(tr: Track) {
    val d = wd
    val h = d.of(36.dp, 42.dp)
    Row(
        Modifier.fillMaxWidth().height(d.of(46.dp, 56.dp)).wPanel(14.dp).padding(start = 14.dp, end = 5.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        WText(
            tr.name, 16f, Modifier.widthIn(max = 160.dp).clickable(enabled = tr.take != null && tr.editable, onClickLabel = T.s(R.string.rename)) { tr.rename() },
            FontWeight.Bold, LocalNeu.current.primary,
        )
        if (tr.canReamp) TrackKey(T.s(R.string.chip_amp), tr.reamp, T.s(R.string.amp_0, tr.name), { tr.toggleReamp() }, h, enabled = tr.editable)
        if (tr.hasVideo) WSmall("Video", { tr.openVideo() }, height = h, hPad = 13.dp, size = 15f, enabled = tr.editable)
        WLabel("Volume", Modifier.padding(start = 4.dp))
        TrackVolume(tr, Modifier.weight(1f), d.of(15f, 16f), 62.dp)
        WRound(NavKind.TRASH, T.s(R.string.delete_0_2, tr.name), { tr.delete() }, size = d.of(38.dp, 44.dp), icon = 19.dp, enabled = tr.editable)
    }
}

/** Cursore del volume e i suoi dB. */
@Composable
private fun RowScope.TrackVolume(tr: Track, modifier: Modifier, size: Float, width: Dp) {
    var preview by remember(tr.id) { mutableStateOf<Float?>(null) }
    val g = preview ?: tr.gain
    NeuSlider(
        fraction = g / 2f, onPreview = { preview = it * 2f; tr.volume(it * 2f) }, onCommit = { preview = null; tr.volume(it * 2f) }, modifier = modifier,
        description = T.s(R.string.volume_0, tr.name), valueText = gainText(g),
    )
    WText(gainText(g), size, Modifier.width(width), FontWeight.SemiBold, align = TextAlign.End)
}

/** Una traccia sul tablet, con tutti i suoi comandi. */
@Composable
private fun TrackCardWide(tr: Track) {
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxSize().wWell(12.dp).padding(start = 13.dp, end = 2.dp, top = 5.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.SpaceBetween) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                WText(tr.name, 18f, Modifier.weight(1f, fill = false), FontWeight.Bold, line = 24f)
                WMeta(tr.longNote, Modifier.weight(1f))
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (tr.canReamp) TrackKey(T.s(R.string.chip_amp), tr.reamp, T.s(R.string.amp_0, tr.name), { tr.toggleReamp() }, 42.dp, enabled = tr.editable)
                if (tr.take != null) TrackKey("Solo", tr.solo, T.s(R.string.solo_0, tr.name), { tr.toggleSolo() }, 42.dp)
                TrackKey("M", tr.muted, T.s(R.string.mute_0, tr.name), { tr.toggleMute() }, 42.dp, 44.dp)
                TrackVolume(tr, Modifier.weight(1f).padding(start = 4.dp), 16f, 66.dp)
            }
        }
        Box {
            Box(
                Modifier.width(44.dp).fillMaxHeight().clip(RoundedCornerShape(12.dp))
                    .clickable(role = Role.Button, onClickLabel = T.s(R.string.more_options)) { menu = true }
                    .semantics { contentDescription = T.s(R.string.more_options_0, tr.name) },
                contentAlignment = Alignment.Center,
            ) { NavIcon(NavKind.MORE, Modifier.size(25.dp), LocalNeu.current.secondary) }
            WMenu(
                menu, listOfNotNull(
                    if (tr.hasVideo) WMenuItem("Video", enabled = tr.editable) { tr.openVideo() } else null,
                    if (tr.take != null) WMenuItem(T.s(R.string.rename), enabled = tr.editable) { tr.rename() } else null,
                    WMenuItem(T.s(R.string.delete), enabled = tr.editable) { tr.delete() },
                ),
            ) { menu = false }
        }
    }
}

/** Riquadro basso del tablet: titolo, una riga, comandi. */
@Composable
private fun SmallPanel(title: String, modifier: Modifier, end: @Composable () -> Unit, content: @Composable ColumnScope.() -> Unit) = Column(
    modifier.fillMaxHeight().wPanel().padding(start = 18.dp, end = 18.dp, top = 13.dp, bottom = 15.dp), verticalArrangement = Arrangement.SpaceBetween,
) {
    Row(Modifier.fillMaxWidth().heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        WCard(title, Modifier.weight(1f), size = 24f)
        end()
    }
    content()
}

@Composable
private fun LatencyPanel(host: PlayerHost, ui: StudioUi, modifier: Modifier) =
    SmallPanel(T.s(R.string.delay_compensation), modifier, { MeasureKey(host, ui) }) { LatencyRows(host) }

@Composable
private fun MeasureKey(host: PlayerHost, ui: StudioUi) {
    val rc = host.recorder
    WSmall(T.s(R.string.measure), { ui.probe = true }, enabled = host.running && !rc.recording && !rc.playing, hPad = 17.dp, height = 42.dp, size = wd.btnText)
}

/** Il ritardo tolto alle take e il ritocco della sessione. */
@Composable
private fun LatencyRows(host: PlayerHost) {
    val rc = host.recorder
    val s = rc.session
    val d = wd
    val (msVal, measured) = rc.latencyInfo()
    WText(ms(msVal) + T.s(if (measured) R.string.measured else R.string.estimated_by_system), d.of(16f, 17f), weight = FontWeight.SemiBold)
    if (s != null && !s.isEmpty) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        val b = d.of(42.dp, 46.dp)
        WText(T.s(R.string.session_touch_up), d.of(15f, 17f), Modifier.weight(1f))
        WBtn("−", { rc.nudgeAlign(-1f) }, Modifier.width(b), height = b, hPad = 0.dp, size = 23f, enabled = !rc.recording, description = T.s(R.string.guitar_later_by_1_ms))
        WText(
            (if (s.alignMs > 0) "+" else "") + ms(s.alignMs), d.of(15f, 17f), align = TextAlign.Center,
            reserve = listOf(digitsToZero("+" + ms(99.9f)), digitsToZero(ms(-99.9f))),
        )
        WBtn("+", { rc.nudgeAlign(1f) }, Modifier.width(b), height = b, hPad = 0.dp, size = 23f, enabled = !rc.recording, description = T.s(R.string.guitar_earlier_by_1_ms))
    }
}

// ------------------------------------------------------------------------------------------
// Riquadro a destra, avvisi, video
// ------------------------------------------------------------------------------------------

/** Quello che si apre dal ⋯, in un riquadro a destra. */
@Composable
private fun BoxScope.StudioSheet(host: PlayerHost, ui: StudioUi, extra: StudioExtra, onClose: () -> Unit) {
    val rc = host.recorder
    val pc = host.player
    val title = T.s(
        when (extra) {
            StudioExtra.VOLUME -> R.string.backing_volume
            StudioExtra.METRONOME -> R.string.metronome
            StudioExtra.LATENCY -> R.string.delay_compensation
            else -> R.string.session_loop_title
        }
    )
    WSheet(title, onClose, head = {
        when (extra) {
            StudioExtra.METRONOME -> WSwitch(rc.metronome.on, title, { rc.metronome.toggle() })
            StudioExtra.LATENCY -> MeasureKey(host, ui)
            StudioExtra.LOOP -> WInfo(title, T.s(R.string.session_loop_hint))
            else -> {}
        }
    }) {
        when (extra) {
            StudioExtra.VOLUME -> {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    BackingSlider(pc, Modifier.weight(1f))
                    WText(backingDbText(pc.volumeDb), wd.of(16f, 17f), align = TextAlign.End, reserve = listOf("−40,0 dB"))
                }
                WHair()
                RecLevel("DI", rc.diLevel, host.running && rc.recording)
                RecLevel(T.s(R.string.gtr), rc.wetLevel, host.running && rc.recording)
            }
            StudioExtra.METRONOME -> MetronomeControls(rc, more = true)
            StudioExtra.LATENCY -> LatencyRows(host)
            else -> {
                LoopTab(rc.sessionLoop, null, null, editable = !rc.recording)
                LoopRecPart(rc)
            }
        }
    }
}

/** Avvisi sopra la pagina: l'esportazione in corso, e il video appena girato. */
@Composable
private fun BoxScope.StudioNotices(host: PlayerHost) {
    val d = wd
    val rc = host.recorder
    val box = Modifier.align(Alignment.TopCenter).width(d.of(430.dp, 620.dp, 520.dp)).wPanel().border(1.dp, LocalNeu.current.edge, RoundedCornerShape(d.panelR))
        .padding(horizontal = 16.dp, vertical = 12.dp)
    if (rc.exporting) {
        Row(box, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                WText(T.s(R.string.export_0, (rc.exportProgress * 100).roundToInt()), d.of(16f, 18f), weight = FontWeight.Bold)
                NeuBar(rc.exportProgress, Modifier.fillMaxWidth())
                WMeta(rc.exportLabel)
            }
            WBtn(T.s(R.string.cancel), { rc.cancelExport() })
        }
        return
    }
    val take = rc.videoOffer?.let { id -> rc.session?.takes?.firstOrNull { it.id == id } }
    if (take != null && !rc.recording) Row(box, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            WText(T.s(R.string.s_0_has_video, take.name), d.of(16f, 18f), weight = FontWeight.Bold)
            WMeta(T.s(R.string.watch_with_backing_guitar_save), maxLines = 2)
        }
        WBtn(T.s(R.string.watch), { rc.openVideo(take.id) }, primary = true)
        WRound(NavKind.CLOSE, T.s(R.string.later), { rc.videoOffer = null })
    }
}

/** La ripresa: anteprima grande e trasporto a sinistra, le scelte della camera a destra. */
@Composable
private fun VideoPage(host: PlayerHost, ui: StudioUi, onClose: () -> Unit) {
    val d = wd
    val rc = host.recorder
    val v = rc.video
    val on = v.settings.enabled
    BackHandler(onBack = onClose)
    val session = rc.session?.isEmpty == false && !rc.playerPass
    val total = if (session) max(rc.lengthSeconds, 1.0) else host.player.totalDuration
    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(d.gap)) {
        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.weight(1f).fillMaxWidth().wTrack(), contentAlignment = Alignment.Center) {
                when {
                    !on -> WMeta(T.s(R.string.off_audio_only))
                    v.hasPermission -> VideoPreview(rc, ui, Modifier.fillMaxSize())
                    else -> Column(Modifier.widthIn(max = 420.dp).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        WText(T.s(R.string.camera_permission_required_phones_micr), d.base, maxLines = 4, align = TextAlign.Center)
                        WBtn(T.s(R.string.allow_camera), { v.askPermission() }, primary = true)
                    }
                }
            }
            Row(Modifier.fillMaxWidth().height(d.of(60.dp, 68.dp)), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                ElapsedTime(host, if (session) rc.sessionGrid else host.player.grid, total)
                TransportKeys(host)
                RemainingTime(host, total, right = true)
            }
        }
        Column(Modifier.width(d.of(260.dp, 420.dp, 320.dp)).fillMaxHeight().wPanel()) {
            Row(
                Modifier.fillMaxWidth().padding(start = 14.dp, end = 8.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                WCard("Video", Modifier.weight(1f))
                WSwitch(on, "Video", { v.setEnabled(it) })
                WRound(NavKind.CLOSE, T.s(R.string.close), onClose)
            }
            WScroll(Modifier.weight(1f).fillMaxWidth(), gap = 12.dp, padding = PaddingValues(horizontal = 14.dp, vertical = 12.dp)) {
                if (on && v.hasPermission) VideoOptions(rc)
            }
        }
    }
}

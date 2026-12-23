package org.nama2.android.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateZoom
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.clickable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import org.nama2.android.playalong.BeatGrid
import org.nama2.android.playalong.LoopControl
import org.nama2.android.playalong.MusicKeys
import org.nama2.android.playalong.PREROLL_BAR
import org.nama2.android.playalong.PlayerController
import org.nama2.android.playalong.PlayerLoop
import org.nama2.android.rec.RecordingController
import org.nama2.android.playalong.SpeedTrainer
import org.nama2.android.playalong.formatTime
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import org.nama2.android.R
import org.nama2.android.T

internal val SkipSteps = listOf(1, 3, 5, 10)

/**
 * Finestra visibile: intera (span 0), oppure [span] secondi: centrati sulla testina (si segue il brano) oppure, con
 * [free], che iniziano a quell'istante (scorrimento libero: la finestra resta dov'è anche se il brano suona).
 */
internal fun window(total: Double, pos: Double, span: Double, free: Double? = null): Pair<Double, Double> {
    if (span <= 0.0 || total <= span) return 0.0 to max(total, 0.001)
    val start = (free ?: (pos - span / 2)).coerceIn(0.0, total - span)
    return start to start + span
}

/** Nuova ampiezza della finestra dopo un pizzico di fattore [z] (>1 = ingrandisce). 0 = tutto il brano. Minimo 1 s. */
internal fun zoomedSpan(total: Double, visible: Double, z: Float): Double {
    if (total <= 4.0) return 0.0
    val next = visible / z
    return if (next >= total * 0.98) 0.0 else next.coerceAtLeast(1.0)
}

/**
 * Zoom che tiene fermo l'istante sotto il punto [fx] (0..1 della larghezza): il suono che guardi resta lì mentre
 * ingrandisci. Restituisce (nuova ampiezza, nuovo inizio della finestra); ampiezza 0 = tutto il brano.
 */
internal fun zoomAround(total: Double, w0: Double, w1: Double, z: Float, fx: Float): Pair<Double, Double> {
    val ns = zoomedSpan(total, w1 - w0, z)
    if (ns <= 0.0) return 0.0 to 0.0
    val anchor = w0 + (w1 - w0) * fx
    return ns to (anchor - ns * fx).coerceIn(0.0, max(0.0, total - ns))
}

/** Passo dei segni del righello: il più piccolo "tondo" che li tiene a almeno [minPx] l'uno dall'altro. */
internal fun rulerStep(span: Double, widthPx: Float, minPx: Float): Double {
    val steps = doubleArrayOf(0.1, 0.2, 0.5, 1.0, 2.0, 5.0, 10.0, 15.0, 30.0, 60.0, 120.0, 300.0, 600.0, 1200.0)
    for (st in steps) if (st / span * widthPx >= minPx) return st
    return steps.last()
}

/** Zoom con due dita (pizzico): consuma i gesti a due dita, così tocco e trascinamento a un dito restano com'erano. */
@Composable
internal fun Modifier.pinchZoom(onZoom: (Float) -> Unit): Modifier = pinchZoomAt { z, _ -> onZoom(z) }

/** Come [pinchZoom], ma dice anche dove sono le dita (0..1 della larghezza): lo zoom può restare lì. */
@Composable
internal fun Modifier.pinchZoomAt(onZoom: (zoom: Float, centerFraction: Float) -> Unit): Modifier {
    val cb by rememberUpdatedState(onZoom)
    return pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            do {
                val ev = awaitPointerEvent(PointerEventPass.Initial)
                if (ev.changes.count { it.pressed } >= 2) {
                    val z = ev.calculateZoom()
                    val c = ev.calculateCentroid()
                    if (z != 1f && z.isFinite() && c.x.isFinite()) cb(z, (c.x / size.width).coerceIn(0f, 1f))
                    ev.changes.forEach { it.consume() }
                }
            } while (ev.changes.any { it.pressed })
        }
    }
}

/** Ogni quante battute una linea: la più fitta che le tiene ad almeno [minPx] l'una dall'altra (1, 2, 4, 8…). */
internal fun barLineStep(barSec: Double, span: Double, widthPx: Float, minPx: Float): Int {
    if (barSec <= 0.0 || span <= 0.0) return Int.MAX_VALUE
    var k = 1
    while (k < 1024 && k * barSec / span * widthPx < minPx) k *= 2
    return k
}

/** Battito in corso a [t]: l'ultimo a t o prima (con 30 ms di tolleranza). */
internal fun beatAt(g: org.nama2.android.playalong.BeatGrid, t: Double): Int {
    val i = g.nearest(t)
    return if (g.time(i) > t + 0.03) i - 1 else i
}

@Composable
internal fun WaveformView(
    pc: PlayerController, span: Double, onSpan: (Double) -> Unit, free: Double?, onFree: (Double?) -> Unit,
    height: Dp, modifier: Modifier = Modifier,
) {
    val t = LocalNeu.current
    val wf = pc.waveform
    val total = pc.totalDuration
    val (w0, w1) = window(total, pc.position, span, free)
    val pcRef by rememberUpdatedState(pc)
    val winRef by rememberUpdatedState(w0 to w1)
    val totalRef by rememberUpdatedState(total)
    val freeRef by rememberUpdatedState(free)
    val onFreeRef by rememberUpdatedState(onFree)
    val onSpanRef by rememberUpdatedState(onSpan)
    var dragging by remember { mutableIntStateOf(0) } // 0 = niente, 1 = A, 2 = B, 3 = testina, 4 = scorrimento della vista
    var menuAt by remember { mutableStateOf<Offset?>(null) }
    var menuTime by remember { mutableStateOf(0.0) }
    val density = LocalDensity.current
    val label = remember { android.graphics.Paint().apply { isAntiAlias = true } }
    val flag = remember { android.graphics.Paint().apply { isAntiAlias = true; textAlign = android.graphics.Paint.Align.CENTER; isFakeBoldText = true } }
    // in orizzontale il fondo sta solo dietro l'onda (il righello sotto) e le scritte sono più grandi (§7z56)
    val wide = LocalWide.current
    val barText = wide?.of(13f, 15f) ?: 9f
    val timeText = wide?.of(13f, 15f) ?: 10f

    // in scorrimento libero, quando il brano suona e la testina esce a destra la vista gira pagina (senza questo la
    // testina scomparirebbe); se invece sei tu a scorrere altrove non ti riporta indietro
    LaunchedEffect(Unit) {
        var prev = pcRef.position
        while (isActive) {
            delay(50)
            val pos = pcRef.position
            val (a, b) = winRef
            if (freeRef != null && dragging == 0 && pcRef.playingNative && prev in a..b && pos > b) onFreeRef(pos - (b - a) * 0.1)
            prev = pos
        }
    }

    Box(
        modifier
            .fillMaxWidth()
            .height(height)
            .then(if (wide != null) Modifier else Modifier.background(t.bg, RoundedCornerShape(18.dp)).neuSunken(18.dp))
            .semantics { contentDescription = T.s(R.string.waveform_tap_seek_drag_b) }
            .pinchZoomAt { z, fx ->
                val (a, b) = winRef
                val (ns, start) = zoomAround(totalRef, a, b, z, fx)
                onSpanRef(ns)
                onFreeRef(if (ns <= 0.0) null else start)
            }
            .pointerInput(Unit) {
                fun timeAt(x: Float): Double { val (a, b) = winRef; return a + (b - a) * (x / size.width).coerceIn(0f, 1f) }
                detectTapGestures(
                    onTap = { o ->
                        val (a, b) = winRef
                        if (b - a < totalRef - 0.001 && freeRef == null) onFreeRef(a) // ingrandita: la vista resta dov'è
                        pcRef.seekSnapped(timeAt(o.x)) // con lo snap sulle linee della griglia (§7z44)
                    },
                    onLongPress = { o ->
                        val (a, b) = winRef
                        if (b - a < totalRef - 0.001 && freeRef == null) onFreeRef(a)
                        menuTime = timeAt(o.x)
                        menuAt = o
                    },
                )
            }
            .pointerInput(Unit) {
                val grab = 28.dp.toPx()
                fun xOf(time: Double): Float { val (a, b) = winRef; return ((time - a) / (b - a) * size.width).toFloat() }
                fun timeAt(x: Float): Double { val (a, b) = winRef; return a + (b - a) * (x / size.width).coerceIn(0f, 1f) }
                detectDragGestures(
                    onDragStart = { o ->
                        val p = pcRef
                        val (a, b) = winRef
                        val zoomed = b - a < totalRef - 0.001
                        val da = p.loopA?.let { abs(o.x - xOf(it)) } ?: Float.MAX_VALUE
                        val db = p.loopB?.let { abs(o.x - xOf(it)) } ?: Float.MAX_VALUE
                        val dp = abs(o.x - xOf(p.position))
                        dragging = when {
                            minOf(da, db, dp) > grab -> if (zoomed) 4 else 3
                            da <= db && da <= dp -> 1
                            db <= dp -> 2
                            else -> 3
                        }
                        if (zoomed && freeRef == null) onFreeRef(a) // la vista si ferma mentre trascini: niente rincorse
                    },
                    onDragEnd = { dragging = 0 },
                    onDragCancel = { dragging = 0 },
                    onDrag = { c, drag ->
                        c.consume()
                        when (dragging) {
                            1 -> pcRef.setA(timeAt(c.position.x))
                            2 -> pcRef.setB(timeAt(c.position.x))
                            3 -> pcRef.seekSnapped(timeAt(c.position.x))
                            4 -> {
                                val (a, b) = winRef
                                val vis = b - a
                                onFreeRef((a - drag.x / size.width * vis).coerceIn(0.0, max(0.0, totalRef - vis)))
                            }
                        }
                    },
                )
            },
    ) {
        Canvas(if (wide != null) Modifier.fillMaxSize() else Modifier.fillMaxSize().padding(horizontal = 6.dp, vertical = 6.dp)) {
            val w = size.width
            val h = size.height
            val ruler = (if (wide != null) 20.dp else 16.dp).toPx()
            val wh = h - ruler // altezza della forma d'onda; sotto, il righello dei tempi
            val mid = wh / 2f
            val span = w1 - w0
            fun x(time: Double) = ((time - w0) / span * w).toFloat()
            if (wh <= 0f) return@Canvas
            if (wide != null) drawRoundRect(t.track, Offset.Zero, Size(w, wh), CornerRadius(10.dp.toPx()))

            // zona del loop
            val a = pc.loopA
            val b = pc.loopB
            if (a != null && b != null) {
                val xa = x(min(a, b)).coerceIn(0f, w)
                val xb = x(max(a, b)).coerceIn(0f, w)
                drawRect(if (pc.loopOn) t.primarySoft else t.ink.copy(alpha = 0.08f), Offset(xa, 0f), Size(xb - xa, if (wide != null) wh else h))
            }
            // battute e battiti (dietro all'onda): i battiti quando c'è posto, le battute sempre (una ogni 1, 2, 4… battute)
            val g = pc.grid
            if (g != null && g.period > 0) {
                val pxBeat = (g.period / span * w).toFloat()
                val beats = pxBeat >= 7.dp.toPx()
                val every = barLineStep(g.period * g.meter, span, w, 22.dp.toPx())
                val labels = (every * g.period * g.meter / span * w).toFloat() >= (barText * 2.9f).dp.toPx()
                label.textSize = barText.sp.toPx()
                label.color = t.ink.copy(alpha = if (wide != null) 0.75f else 0.5f).toArgb()
                val i0 = g.nearest(w0) - 1
                val i1 = g.nearest(w1) + 1
                if (i1 - i0 < 20000) for (i in i0..i1) {
                    val bar = g.isDownbeat(i)
                    if (!bar && !beats) continue
                    if (bar && Math.floorMod(g.bar(i) - 1, every) != 0 && !beats) continue
                    val xb = x(g.time(i))
                    if (xb < -1f || xb > w + 1f) continue
                    drawLine(
                        t.ink.copy(alpha = if (bar) 0.26f else 0.1f), Offset(xb, if (bar) 0f else wh * 0.18f), Offset(xb, if (bar) wh else wh * 0.82f),
                        if (bar) 1.dp.toPx() else 0.75.dp.toPx(),
                    )
                    if (bar && labels && Math.floorMod(g.bar(i) - 1, every) == 0) {
                        drawContext.canvas.nativeCanvas.drawText(g.bar(i).toString(), xb + 3.dp.toPx(), (barText * 1.1f).sp.toPx(), label)
                    }
                }
            }
            // loop salvati: un filo sotto l'onda
            for (l in pc.song.loops) {
                val xa = x(l.a).coerceIn(0f, w)
                val xb = x(l.b).coerceIn(0f, w)
                if (xb - xa < 1f) continue
                drawRoundRect(t.primary.copy(alpha = 0.45f), Offset(xa, wh - 4.dp.toPx()), Size(xb - xa, 3.dp.toPx()), CornerRadius(1.5.dp.toPx()))
            }
            // forma d'onda: una colonna per dp col valore efficace, in scala calcolata prima sul brano intero. I picchi (più
            // chiari) solo da vicino (al massimo 40 ms per colonna): da lontano un brano limitato li ha tutti uguali e sembrerebbe
            // tagliato
            val step = 1.dp.toPx()
            val half = wh / 2f - 2f
            val lv = wf.levels
            val played = x(pc.position)
            val decoded = x(wf.durationSec).coerceIn(0f, w)
            val showPeaks = span / (w / step) <= 4 * wf.bucketSec
            drawLine(t.ink.copy(alpha = 0.18f), Offset(0f, mid), Offset(decoded, mid), 1f)
            var px = 0f
            while (px < w) {
                val t0 = w0 + span * (px / w)
                val t1 = w0 + span * ((px + step) / w)
                if (t0 >= wf.durationSec) break
                val pk = if (showPeaks) lv.height(wf.peak(t0, t1)) * half else 0f
                val rm = lv.height(wf.rms(t0, t1)) * half
                val cx = px + step / 2
                val base = if (px <= played) t.primary else t.ink
                if (showPeaks && pk > rm + 0.5f) drawLine(base.copy(alpha = if (px <= played) 0.35f else 0.25f), Offset(cx, mid - pk), Offset(cx, mid + pk), step)
                if (rm > 0.3f) drawLine(base.copy(alpha = if (px <= played) 0.95f else 0.68f), Offset(cx, mid - rm), Offset(cx, mid + rm), step)
                px += step
            }
            // righello dei tempi
            val st = rulerStep(span, w, (timeText * 6.4f).dp.toPx())
            label.textSize = timeText.sp.toPx()
            label.color = t.ink.copy(alpha = if (wide != null) 0.8f else 0.65f).toArgb()
            var tick = kotlin.math.ceil(w0 / st) * st
            while (tick <= w1) {
                val xt = x(tick)
                drawLine(t.ink.copy(alpha = 0.35f), Offset(xt, wh + 1.dp.toPx()), Offset(xt, wh + 6.dp.toPx()), 1.dp.toPx())
                drawContext.canvas.nativeCanvas.drawText(formatTime(tick, tenths = st < 1.0), xt + 3.dp.toPx(), h - 2.dp.toPx(), label)
                tick += st
            }
            // marker A/B: la linea e il tetto ad angolo verso l'interno del loop, la lettera sotto il tetto (§7z41)
            for ((tm, sel, name) in listOf(Triple(a, 1, "A"), Triple(b, 2, "B"))) {
                if (tm == null) continue
                val xm = x(tm)
                if (xm < -20f || xm > w + 20f) continue
                drawLoopMarker(xm, wh, sel == 1, name, dragging == sel, t.primary, t.bg, flag, if (wide != null) 1.3f else 1f)
            }
            // testina, con una maniglia in basso
            if (played in 0f..w) {
                drawLine(t.ink, Offset(played, 0f), Offset(played, wh), 2.dp.toPx(), StrokeCap.Round)
                drawCircle(t.ink, if (dragging == 3) 8.dp.toPx() else 6.dp.toPx(), Offset(played, wh))
            }
        }
        if (wf.count == 0) {
            NeuText(
                if (pc.loading) T.s(R.string.decoding) else T.s(R.string.open_track_see_waveform),
                Modifier.align(Alignment.Center), size = 13, alpha = 0.6f,
            )
        }
        // tenendo premuto: cosa fare in quel punto
        menuAt?.let { at ->
            DropdownMenu(
                expanded = true, onDismissRequest = { menuAt = null },
                offset = with(density) { DpOffset(at.x.toDp(), at.y.toDp() - height) },
            ) {
                // A, B e «Vai» con lo snap finiscono sulla linea più vicina (§7z44): il menu dice quella; il battere invece va
                // proprio dove si è premuto
                val ts = formatTime(pcRef.snapped(menuTime))
                DropdownMenuItem(text = { Text(T.s(R.string.wave_set_a_here, ts)) }, onClick = { pcRef.setA(menuTime); menuAt = null })
                DropdownMenuItem(text = { Text(T.s(R.string.wave_set_b_here, ts)) }, onClick = { pcRef.setB(menuTime); menuAt = null })
                DropdownMenuItem(text = { Text(T.s(R.string.wave_go_here, ts)) }, onClick = { pcRef.seekSnapped(menuTime); menuAt = null })
                if (pcRef.grid != null) DropdownMenuItem(
                    text = { Text(T.s(R.string.downbeat_here)) },
                    onClick = { pcRef.seek(menuTime); pcRef.downbeatHere(); menuAt = null },
                )
            }
        }
    }
}

// ------------------------------------------------------------------------------------------------------------------
// Studio sul brano: schede Tempo, Tonalità, Loop (DECISIONI §7z37). Ogni scheda mostra il suo valore e apre i suoi comandi.
// ------------------------------------------------------------------------------------------------------------------

internal fun semitonesText(st: Int) = if (st == 0) "0 st" else "%+d st".format(st).replace('-', '\u2212')
internal fun centsShiftText(ct: Int) = if (ct == 0) "0 ct" else "%+d ct".format(ct).replace('-', '\u2212')
internal fun centsDecimalText(c: Double) = "%+.0f ct".format(c).replace('-', '\u2212')
internal fun backingDbText(db: Float) = "%+.1f dB".format(db).replace('-', '\u2212')
internal fun speedPctText(speed: Float): String {
    val p = speed * 100f
    return if (abs(p - p.roundToInt()) < 0.05f) "${p.roundToInt()} %" else "%.1f %%".format(p)
}
internal fun factorText(speed: Float) = "%.2f\u00d7".format(speed)
internal fun bpmText(v: Double) = "${v.roundToInt()} BPM"

/** Nome per esteso della tonalità nella lingua dell'app: «La minore», «E♭ major». */
internal fun keyLongName(tonic: Int, minor: Boolean): String {
    val names = T.s(if (minor) R.string.note_names_minor else R.string.note_names_major).split(',')
    val n = names.getOrNull(MusicKeys.pc(tonic, 0)) ?: MusicKeys.symbol(tonic, false)
    return T.s(if (minor) R.string.key_minor else R.string.key_major, n.trim())
}

/** Le tre schede (Tempo, Tonalità, Loop) con il pannello di quella scelta, e il volume della base. */
@Composable
internal fun PracticePanel(pc: PlayerController, rc: RecordingController?, tab: Int, onTab: (Int) -> Unit) {
    // schede a scomparsa: -1 = tutte chiuse; toccando il nome si apre, toccando quella aperta si chiude (§7z40). La scheda
    // aperta la tiene Studio: con «Loop» compaiono anche le righe del loop sotto l'onda (§7z42)
    val toggle = { i: Int -> onTab(if (tab == i) -1 else i) }
    val a = pc.analysis
    val tempoValue = if (pc.bpm > 0) bpmText(pc.targetBpm) else speedPctText(pc.speed)
    val key = a?.takeIf { it.hasKey }
    val keyValue = if (key != null) MusicKeys.symbol(MusicKeys.transposed(key.keyTonic, pc.semitones), key.keyMinor) else semitonesText(pc.semitones)
    val loopValue = if (pc.loopA != null && pc.loopB != null) "A\u2013B" else "\u2014"
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PracticeTab(tempoValue, T.s(R.string.tab_tempo), tab == 0, { toggle(0) }, Modifier.weight(1f))
            PracticeTab(keyValue, T.s(R.string.key), tab == 1, { toggle(1) }, Modifier.weight(1f))
            PracticeTab(loopValue, "Loop", tab == 2, { toggle(2) }, Modifier.weight(1f), lit = pc.loopOn)
        }
        if (tab >= 0) {
            NeuWell(Modifier.fillMaxWidth()) {
                Box(Modifier.padding(14.dp)) {
                    when (tab) {
                        0 -> TempoTab(pc)
                        1 -> KeyTab(pc)
                        else -> LoopTab(remember(pc) { PlayerLoop(pc) }, rc, pc, editable = rc?.recording != true)
                    }
                }
            }
        }
        BackingVolumeRow(pc)
    }
}

/**
 * Il loop della sessione registrata (§7z38): la stessa scheda Loop, su base e take già registrate. Tempo e tonalità sono
 * quelli della registrazione.
 */
@Composable
internal fun SessionLoopPanel(rc: RecordingController, open: Boolean, onOpen: (Boolean) -> Unit) {
    val lc = rc.sessionLoop
    // a scomparsa (§7z40): chiusa mostra i punti A e B e se il loop è acceso; aperta mostra anche le righe del loop sotto
    // l'onda (§7z42)
    val a = lc.loopA
    val b = lc.loopB
    NeuWell(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            NeuFoldHeader(
                T.s(R.string.session_loop_title), open, { onOpen(!open) },
                summary = if (open) null
                else if (a != null && b != null) formatTime(a) + " \u2013 " + formatTime(b) + " \u00b7 " + T.s(if (lc.loopOn) R.string.on else R.string.off)
                else T.s(R.string.session_loop_none),
                summaryColor = if (lc.loopOn) LocalNeu.current.primary else null,
            )
            if (open) {
                NeuText(T.s(R.string.session_loop_hint), size = 12, alpha = 0.6f)
                LoopTab(lc, rc, null, editable = !rc.recording)
            }
        }
    }
}

@Composable
private fun PracticeTab(value: String, label: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier, lit: Boolean = false) {
    val t = LocalNeu.current
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier
            .height(66.dp)
            .then(
                if (selected) Modifier.background(t.bg, shape).neuSunken(16.dp, small = true)
                else Modifier.neuSurface(16.dp, small = true, pad = true, border = true)
            )
            .clickable(role = Role.Tab, onClick = onClick)
            .semantics { this.selected = selected }
            .padding(horizontal = 6.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        NeuText(value, size = 20, weight = FontWeight.Bold, color = if (selected || lit) t.primary else t.ink, maxLines = 1, textAlign = TextAlign.Center)
        // la solita freccia: la scheda si apre e si chiude toccandola
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            NeuLabel(label, alpha = if (selected) 0.9f else 0.65f, textAlign = TextAlign.Center)
            NeuText(if (selected) "▴" else "▾", size = 11, alpha = 0.55f)
        }
    }
}

/** Pressione che ripete [onStep] finché dura (dopo 0,45 s, ogni 90 ms); per TalkBack è un pulsante con [description]. */
@Composable
internal fun Modifier.repeatPress(enabled: Boolean, description: String, onStep: () -> Unit): Modifier {
    val step by rememberUpdatedState(onStep)
    val scope = rememberCoroutineScope()
    return semantics {
        contentDescription = description
        role = Role.Button
        if (enabled) onClick { step(); true } else disabled()
    }.pointerInput(enabled) {
        if (!enabled) return@pointerInput
        detectTapGestures(onPress = {
            step()
            val job = scope.launch { delay(450); while (isActive) { step(); delay(90) } }
            tryAwaitRelease()
            job.cancel()
        })
    }
}

/** Pulsante −/+ che ripete tenendolo premuto. */
@Composable
private fun RepeatButton(text: String, onStep: () -> Unit, description: String, enabled: Boolean, modifier: Modifier = Modifier) {
    val h = LocalWide.current?.of(46.dp, 54.dp, 48.dp) ?: 56.dp
    Box(
        modifier.alpha(if (enabled) 1f else 0.45f).height(h).neuSurface(h / 2, small = true, pad = true, border = true)
            .repeatPress(enabled, description, onStep),
        contentAlignment = Alignment.Center,
    ) { NeuText(text, size = 22, weight = FontWeight.Bold, maxLines = 1) }
}

/** − valore + : il valore grande al centro, sotto una riga di dettaglio. */
@Composable
internal fun Stepper(
    minus: String, plus: String, onMinus: () -> Unit, onPlus: () -> Unit, minusDesc: String, plusDesc: String, enabled: Boolean,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        RepeatButton(minus, onMinus, minusDesc, enabled, Modifier.width(64.dp))
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, content = content)
        RepeatButton(plus, onPlus, plusDesc, enabled, Modifier.width(64.dp))
    }
}

@Composable
private fun TempoTab(pc: PlayerController) {
    val a = pc.analysis
    val has = pc.fileName != null
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Stepper("\u2212", "+", { pc.stepTempo(-1) }, { pc.stepTempo(1) }, T.s(R.string.tempo_down), T.s(R.string.tempo_up), has) {
            if (pc.bpm > 0) {
                NeuText(bpmText(pc.targetBpm), size = 26, weight = FontWeight.Bold, maxLines = 1, textAlign = TextAlign.Center)
                NeuText(factorText(pc.speed) + "  \u00b7  " + speedPctText(pc.speed), size = 12, alpha = 0.7f, maxLines = 1, textAlign = TextAlign.Center)
            } else {
                NeuText(speedPctText(pc.speed), size = 26, weight = FontWeight.Bold, maxLines = 1, textAlign = TextAlign.Center)
                NeuText(
                    T.s(if (pc.analyzing || pc.loading) R.string.analyzing_track else R.string.tempo_not_found), size = 12, alpha = 0.6f,
                    maxLines = 2, textAlign = TextAlign.Center,
                )
            }
        }
        NeuSlider(
            fraction = pc.speed - 0.5f, onPreview = { pc.chooseSpeed(0.5f + it) }, onCommit = { pc.chooseSpeed(0.5f + it) },
            modifier = Modifier.fillMaxWidth(), enabled = has, description = T.s(R.string.speed), valueText = speedPctText(pc.speed),
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            NeuButton(T.s(R.string.original), { pc.chooseSpeed(1f) }, enabled = has && pc.speed != 1f)
            if (a != null && pc.bpm > 0) NeuText(T.s(R.string.track_bpm, "%.1f".format(pc.bpm)), Modifier.weight(1f), size = 13, alpha = 0.75f, maxLines = 1, textAlign = TextAlign.End)
        }
        if (a != null && a.hasTempo) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                NeuLabel(T.s(R.string.tab_tempo), Modifier.width(80.dp))
                val factors = listOf(0.5, 1.0, 2.0)
                NeuMiniChoice(listOf("\u00bd\u00d7", "1\u00d7", "2\u00d7"), factors.indexOf(pc.song.bpmFactor).coerceAtLeast(1), { pc.chooseBpmFactor(factors[it]) })
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                NeuLabel(T.s(R.string.beats_per_bar), Modifier.width(80.dp))
                NeuMiniChoice(listOf("3/4", "4/4"), if (pc.song.meter == 3) 0 else 1, { pc.chooseMeter(if (it == 0) 3 else 4) })
                Box(Modifier.weight(1f))
                NeuButton(T.s(R.string.downbeat_here), { pc.downbeatHere() }, height = 36.dp)
            }
        }
    }
}

@Composable
private fun KeyTab(pc: PlayerController) {
    val a = pc.analysis
    val has = pc.fileName != null
    val key = a?.takeIf { it.hasKey }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        NeuLabel(T.s(R.string.transpose))
        Stepper("\u266d", "\u266f", { pc.chooseSemitones(pc.semitones - 1) }, { pc.chooseSemitones(pc.semitones + 1) },
            T.s(R.string.semitone_down), T.s(R.string.semitone_up), has) {
            if (key != null) {
                val now = MusicKeys.transposed(key.keyTonic, pc.semitones)
                NeuText(MusicKeys.symbol(now, key.keyMinor), size = 26, weight = FontWeight.Bold, maxLines = 1, textAlign = TextAlign.Center)
                NeuText(keyLongName(now, key.keyMinor) + "  \u00b7  " + semitonesText(pc.semitones), size = 12, alpha = 0.7f, maxLines = 1, textAlign = TextAlign.Center)
            } else {
                NeuText(semitonesText(pc.semitones), size = 26, weight = FontWeight.Bold, maxLines = 1, textAlign = TextAlign.Center)
                NeuText(
                    T.s(if (pc.analyzing || pc.loading) R.string.analyzing_track else R.string.key_not_found), size = 12, alpha = 0.6f,
                    maxLines = 1, textAlign = TextAlign.Center,
                )
            }
        }
        if (key != null && key.keyConfidence < 0.35 && key.altTonic in 0..11) {
            NeuText(
                T.s(R.string.key_uncertain, MusicKeys.symbol(MusicKeys.transposed(key.keyTonic, pc.semitones), key.keyMinor),
                    MusicKeys.symbol(MusicKeys.transposed(key.altTonic, pc.semitones), key.altMinor)),
                size = 12, alpha = 0.6f,
            )
        }
        NeuLabel(T.s(R.string.tuning))
        val tuning = a?.takeIf { it.hasTuning }?.tuningCents
        Stepper("\u266d", "\u266f", { pc.chooseCents(pc.cents - 1) }, { pc.chooseCents(pc.cents + 1) },
            T.s(R.string.cent_down), T.s(R.string.cent_up), has) {
            NeuText(centsShiftText(pc.cents), size = 24, weight = FontWeight.Bold, maxLines = 1, textAlign = TextAlign.Center)
            if (tuning != null) NeuText(
                T.s(R.string.heard_reference, "%.1f".format(MusicKeys.referenceHz(tuning + pc.cents))), size = 12, alpha = 0.7f,
                maxLines = 1, textAlign = TextAlign.Center,
            )
        }
        if (tuning != null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                NeuText(
                    T.s(R.string.track_tuning, centsDecimalText(tuning), "%.1f".format(MusicKeys.referenceHz(tuning))),
                    Modifier.weight(1f), size = 13, alpha = 0.8f, maxLines = 2,
                )
                NeuButton(T.s(R.string.tune_to_440), { pc.tuneTo440() }, primary = true, enabled = pc.cents != -tuning.roundToInt())
            }
        } else if (a != null) NeuText(T.s(R.string.tuning_not_found), size = 12, alpha = 0.6f)
        NeuButton(T.s(R.string.original), { pc.chooseSemitones(0); pc.chooseCents(0) }, enabled = has && (pc.semitones != 0 || pc.cents != 0))
    }
}

internal val Prerolls = listOf(0, 1, 2, 4, PREROLL_BAR)

@Composable
internal fun LoopTab(lc: LoopControl, rc: RecordingController?, trainer: PlayerController?, editable: Boolean) {
    val has = lc.hasContent && editable
    val a = lc.loopA
    val b = lc.loopB
    val both = a != null && b != null && editable
    var naming by remember { mutableStateOf(false) }
    var menuFor by remember { mutableStateOf<Int?>(null) }
    var renaming by remember { mutableStateOf<Int?>(null) }
    if (naming) NameDialog(T.s(R.string.loop_name), lc.defaultLoopName(), { lc.saveLoop(it); naming = false }, { naming = false })
    renaming?.let { i ->
        lc.savedLoops.getOrNull(i)?.let { l -> NameDialog(T.s(R.string.rename), l.name, { lc.renameLoop(i, it); renaming = null }, { renaming = null }) }
    }
    val bars = loopBarsOf(lc)
    // A, B, acceso/spento, ‹‹ ››, battute e Rec nel loop stanno nella barra del loop sotto l'onda (§7z41): qui i ritocchi
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            NeuText(
                when {
                    a == null && b == null -> T.s(R.string.press_b_while_listening)
                    else -> "${a?.let { formatTime(it) } ?: "\u2014"} \u2192 ${b?.let { formatTime(it) } ?: "\u2014"}" +
                        if (a != null && b != null) "  \u00b7  " + (bars?.let { if (it == 1) T.s(R.string.one_bar) else T.s(R.string.n_bars, it) }
                            ?: "%.1f s".format(abs(b - a))) else ""
                },
                Modifier.weight(1f), size = 13, maxLines = 2,
            )
            NeuButton("\u2715", { lc.clearLoop() }, Modifier.width(52.dp).semantics { contentDescription = T.s(R.string.clear) }, enabled = editable && (a != null || b != null))
        }
        // ritocco fine dei marker, 50 ms alla volta (con la vista ingrandita si trascinano; qui si aggiusta)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NeuButton("A \u2039", { lc.nudgeA(-0.05) }, Modifier.weight(1f), enabled = editable && a != null)
            NeuButton("A \u203A", { lc.nudgeA(0.05) }, Modifier.weight(1f), enabled = editable && a != null)
            NeuButton("B \u2039", { lc.nudgeB(-0.05) }, Modifier.weight(1f), enabled = editable && b != null)
            NeuButton("B \u203A", { lc.nudgeB(0.05) }, Modifier.weight(1f), enabled = editable && b != null)
        }
        // lo snap alla griglia sta nella barra del loop, sotto Bars (§7z44): qui resta «Vai» ad A
        NeuButton(T.s(R.string.go), { lc.goToA() }, enabled = editable && a != null)
        // etichetta sopra: con «1 battuta» le cinque scelte occupano tutta la larghezza di un telefono
        NeuLabel("Pre-roll")
        // «1 battuta» col tempo del brano; senza tempo vale 2 s
        NeuChoiceRow(
            Prerolls.map { if (it == 0) "No" else if (it == PREROLL_BAR) T.s(R.string.one_bar) else "$it s" },
            Prerolls.indexOf(lc.preroll).coerceAtLeast(0), { lc.choosePreroll(Prerolls[it]) },
        )

        // loop salvati con il brano
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            NeuSubTitle(T.s(R.string.saved_loops), Modifier.weight(1f))
            NeuButton(T.s(R.string.save), { naming = true }, enabled = both && lc.savedLoops.size < lc.maxSavedLoops, height = 36.dp)
        }
        if (lc.savedLoops.isEmpty()) NeuText(T.s(R.string.no_saved_loops), size = 12, alpha = 0.6f)
        lc.savedLoops.forEachIndexed { i, l ->
            val current = a != null && b != null && abs(a - l.a) < 0.005 && abs(b - l.b) < 0.005
            Row(
                Modifier.fillMaxWidth().clickable(enabled = editable) { lc.recallLoop(i) }.padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    NeuText(l.name, size = 14, weight = if (current) FontWeight.Bold else FontWeight.Medium,
                        color = if (current) LocalNeu.current.primary else LocalNeu.current.ink, maxLines = 1)
                    NeuText("${formatTime(l.a)} \u2192 ${formatTime(l.b)}", size = 11, alpha = 0.6f, maxLines = 1)
                }
                Box {
                    NeuButton("\u22ef", { menuFor = i }, Modifier.semantics { contentDescription = T.s(R.string.loop_menu) }, height = 36.dp)
                    DropdownMenu(expanded = menuFor == i, onDismissRequest = { menuFor = null }) {
                        DropdownMenuItem(text = { Text(T.s(R.string.rename)) }, onClick = { menuFor = null; renaming = i })
                        if (both) DropdownMenuItem(text = { Text(T.s(R.string.loop_take_ab)) }, onClick = { menuFor = null; lc.overwriteLoop(i) })
                        DropdownMenuItem(text = { Text(T.s(R.string.delete)) }, onClick = { menuFor = null; lc.deleteLoop(i) })
                    }
                }
            }
        }

        // Rec nel loop (§7z38): un giro o l'overdub continuo si scelgono nella barra del loop; qui la spiegazione e, a
        // registrazione finita, togliere l'ultimo layer (durante l'overdub è nella barra)
        if (rc != null) {
            NeuText(T.s(if (rc.loopRecMode == 0) R.string.loop_rec_one_hint else R.string.loop_rec_overdub_hint), size = 12, alpha = 0.6f)
            if (rc.canUndoLayer && !rc.recording) NeuButton(T.s(R.string.loop_undo_layer), { rc.undoLastLayer() })
        }

        if (trainer != null) TrainerSection(trainer)
    }
}

@Composable
private fun TrainerSection(pc: PlayerController) {
    val tr = pc.trainer
    @Suppress("UNUSED_VARIABLE") val loops = pc.trainerLoops // ridisegna a ogni giro
    val canStart = pc.loopA != null && pc.loopB != null
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        NeuSubTitle(T.s(R.string.speed_trainer))
        @Composable
        fun line(label: String, options: List<Int>, value: Int, text: (Int) -> String, onPick: (Int) -> Unit) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                NeuLabel(label, Modifier.width(96.dp))
                NeuMiniChoice(options.map(text), options.indexOf(value), { onPick(options[it]) })
            }
        }
        line(T.s(R.string.trainer_from), SpeedTrainer.STARTS, pc.trainerStart, { "$it %" }) { pc.chooseTrainer(start = it) }
        line(T.s(R.string.trainer_to), SpeedTrainer.ENDS, pc.trainerEnd, { "$it %" }) { pc.chooseTrainer(end = it) }
        line(T.s(R.string.trainer_step), SpeedTrainer.STEPS, pc.trainerStep, { "+$it %" }) { pc.chooseTrainer(step = it) }
        line(T.s(R.string.trainer_every), SpeedTrainer.EVERY, pc.trainerEvery, { "$it" }) { pc.chooseTrainer(every = it) }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            NeuButton(
                T.s(if (tr == null) R.string.trainer_start else R.string.trainer_stop), { if (tr == null) pc.startTrainer() else pc.stopTrainer() },
                enabled = canStart || tr != null, primary = tr == null,
                reserve = listOf(T.s(R.string.trainer_start), T.s(R.string.trainer_stop)),
            )
            NeuText(
                when {
                    tr != null -> T.s(R.string.trainer_status, tr.loops + 1) + "  \u00b7  " + "${tr.speedPct} %" +
                        (if (pc.bpm > 0) "  \u00b7  " + bpmText(pc.bpm * tr.speedPct / 100.0) else "") +
                        (if (tr.done) "  \u00b7  " + T.s(R.string.trainer_done) else "")
                    !canStart -> T.s(R.string.trainer_needs_loop)
                    else -> ""
                },
                Modifier.weight(1f), size = 12, alpha = 0.75f, maxLines = 2,
            )
        }
    }
}

@Composable
internal fun BackingVolumeRow(pc: PlayerController) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        NeuLabel(T.s(R.string.backing_volume))
        NeuSlider(
            fraction = (pc.volumeDb + 40f) / 46f, onPreview = { pc.chooseVolume(-40f + it * 46f) }, onCommit = { pc.chooseVolume(-40f + it * 46f) },
            modifier = Modifier.weight(1f), description = T.s(R.string.backing_volume), valueText = backingDbText(pc.volumeDb),
        )
        NeuText(backingDbText(pc.volumeDb), size = 13, maxLines = 1, reserve = listOf("\u221240,0 dB"))
    }
}

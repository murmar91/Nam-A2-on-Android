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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.runtime.saveable.rememberSaveable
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
import org.nama2.android.playalong.PlayerController
import org.nama2.android.playalong.formatTime
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import org.nama2.android.R
import org.nama2.android.T

internal val SkipSteps = listOf(1, 3, 5, 10)
private val Prerolls = listOf(0, 1, 2, 4)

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

/**
 * Forma d'onda con barra dello zoom. Un dito: tocco = vai lì; trascinamento = scorre la vista (a vista intera sposta la
 * testina); i marker A/B e la testina si afferrano e si trascinano; tenendo premuto su un punto si sceglie «A qui»,
 * «B qui» o «vai qui». Due dita = zoom sul punto che guardi. La vista resta dove l'hai messa finché non tocchi «Segui».
 */
@Composable
internal fun WaveformPanel(pc: PlayerController, span: Double, onSpan: (Double) -> Unit, height: Dp, modifier: Modifier = Modifier) {
    var free by remember(pc.fileName) { mutableStateOf<Double?>(null) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        WaveformView(pc, span, onSpan, free, { free = it }, height)
        WaveformZoomBar(pc, span, onSpan, free) { free = it }
    }
}

@Composable
private fun WaveformZoomBar(pc: PlayerController, span: Double, onSpan: (Double) -> Unit, free: Double?, onFree: (Double?) -> Unit) {
    val has = pc.fileName != null
    val total = pc.totalDuration
    fun zoom(z: Float) {
        val (w0, w1) = window(total, pc.position, span, free)
        val fx = if (pc.position in w0..w1) ((pc.position - w0) / (w1 - w0)).toFloat() else 0.5f
        val (ns, start) = zoomAround(total, w0, w1, z, fx)
        onSpan(ns)
        onFree(if (ns <= 0.0) null else if (free != null) start else null)
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        NeuButton("\u2212", { zoom(0.5f) }, Modifier.weight(1f), enabled = has && span > 0.0)
        NeuButton("+", { zoom(2f) }, Modifier.weight(1f), enabled = has && total > 4.0)
        NeuButton(T.s(R.string.wave_all), { onSpan(0.0); onFree(null) }, Modifier.weight(1.4f), enabled = has && span > 0.0)
        NeuButton(T.s(R.string.wave_follow), { onFree(null) }, Modifier.weight(1.4f), enabled = has && free != null && span > 0.0, primary = free != null)
    }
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
    // scala: il picco più alto del brano riempie l'altezza (i brani registrati piano si vedono lo stesso)
    val gain = remember(wf) {
        var m = 0f
        for (i in 0 until wf.count) if (wf.peaks[i] > m) m = wf.peaks[i]
        if (m <= 0.02f) 1f else (1f / m).coerceAtMost(8f)
    }
    val label = remember { android.graphics.Paint().apply { isAntiAlias = true } }
    val flag = remember { android.graphics.Paint().apply { isAntiAlias = true; textAlign = android.graphics.Paint.Align.CENTER; isFakeBoldText = true } }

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
            .background(t.bg, RoundedCornerShape(18.dp))
            .neuSunken(18.dp)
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
                        pcRef.seek(timeAt(o.x))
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
                            3 -> pcRef.seek(timeAt(c.position.x))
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
        Canvas(Modifier.fillMaxSize().padding(horizontal = 6.dp, vertical = 6.dp)) {
            val w = size.width
            val h = size.height
            val ruler = 16.dp.toPx()
            val wh = h - ruler // altezza della forma d'onda; sotto, il righello dei tempi
            val mid = wh / 2f
            val span = w1 - w0
            fun x(time: Double) = ((time - w0) / span * w).toFloat()

            // zona del loop
            val a = pc.loopA
            val b = pc.loopB
            if (a != null && b != null) {
                val xa = x(min(a, b)).coerceIn(0f, w)
                val xb = x(max(a, b)).coerceIn(0f, w)
                drawRect(if (pc.loopOn) t.primarySoft else t.ink.copy(alpha = 0.08f), Offset(xa, 0f), Size(xb - xa, h))
            }
            // forma d'onda: una barra ogni 3 px
            val step = 3.dp.toPx()
            val bar = 2.dp.toPx()
            val played = x(pc.position)
            var px = 0f
            while (px < w) {
                val t0 = w0 + span * (px / w)
                val t1 = w0 + span * ((px + step) / w)
                val inside = t0 < wf.durationSec
                val pk = if (inside) wf.peak(t0, t1) else 0f
                // scala "morbida": le parti piano restano visibili
                val v = kotlin.math.sqrt((pk * gain).coerceIn(0f, 1f)).coerceIn(0.03f, 1f) * (wh / 2f - 2f)
                val col = if (px <= played) t.primary else t.ink.copy(alpha = if (inside) 0.6f else 0.1f)
                drawLine(col, Offset(px + bar / 2, mid - v), Offset(px + bar / 2, mid + v), bar, StrokeCap.Round)
                px += step
            }
            // righello dei tempi
            val st = rulerStep(span, w, 64.dp.toPx())
            label.textSize = 10.sp.toPx()
            label.color = t.ink.copy(alpha = 0.65f).toArgb()
            var tick = kotlin.math.ceil(w0 / st) * st
            while (tick <= w1) {
                val xt = x(tick)
                drawLine(t.ink.copy(alpha = 0.35f), Offset(xt, wh + 1.dp.toPx()), Offset(xt, wh + 6.dp.toPx()), 1.dp.toPx())
                drawContext.canvas.nativeCanvas.drawText(formatTime(tick, tenths = st < 1.0), xt + 3.dp.toPx(), h - 2.dp.toPx(), label)
                tick += st
            }
            // marker A/B con la loro bandierina
            flag.textSize = 11.sp.toPx()
            flag.color = t.bg.toArgb()
            for ((tm, sel, name) in listOf(Triple(a, 1, "A"), Triple(b, 2, "B"))) {
                if (tm == null) continue
                val xm = x(tm)
                if (xm < -20f || xm > w + 20f) continue
                drawLine(t.primary, Offset(xm, 0f), Offset(xm, wh), 2.dp.toPx())
                val fw = if (dragging == sel) 24.dp.toPx() else 20.dp.toPx()
                val fh = if (dragging == sel) 20.dp.toPx() else 17.dp.toPx()
                drawRoundRect(t.primary, Offset(xm - fw / 2, 0f), Size(fw, fh), CornerRadius(4.dp.toPx()))
                drawContext.canvas.nativeCanvas.drawText(name, xm, fh - 4.dp.toPx(), flag)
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
                val ts = formatTime(menuTime)
                DropdownMenuItem(text = { Text(T.s(R.string.wave_set_a_here, ts)) }, onClick = { pcRef.setA(menuTime); menuAt = null })
                DropdownMenuItem(text = { Text(T.s(R.string.wave_set_b_here, ts)) }, onClick = { pcRef.setB(menuTime); menuAt = null })
                DropdownMenuItem(text = { Text(T.s(R.string.wave_go_here, ts)) }, onClick = { pcRef.seek(menuTime); menuAt = null })
            }
        }
    }
}

@Composable
internal fun LoopPanel(pc: PlayerController) {
    val has = pc.fileName != null
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            NeuButton("A", { pc.markA() }, Modifier.width(52.dp), enabled = has, primary = pc.loopA != null)
            NeuButton("B", { pc.markB() }, Modifier.width(52.dp), enabled = has, primary = pc.loopB != null)
            NeuIconButton(NavKind.LOOP, { pc.toggleLoop() }, size = 44.dp, description = "Loop A-B",
                active = pc.loopOn, enabled = pc.loopA != null && pc.loopB != null)
            Column(Modifier.weight(1f)) {
                NeuLabel("Loop A-B")
                NeuText(
                    when {
                        pc.loopA == null && pc.loopB == null -> T.s(R.string.press_b_while_listening)
                        else -> "${pc.loopA?.let { formatTime(it) } ?: "—"} → ${pc.loopB?.let { formatTime(it) } ?: "—"}"
                    },
                    size = 13, maxLines = 1,
                )
            }
        }
        // ritocco fine dei marker, 50 ms alla volta (con la vista ingrandita si trascinano; qui si aggiusta)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NeuButton("A \u2039", { pc.nudgeA(-0.05) }, Modifier.weight(1f), enabled = pc.loopA != null)
            NeuButton("A \u203A", { pc.nudgeA(0.05) }, Modifier.weight(1f), enabled = pc.loopA != null)
            NeuButton("B \u2039", { pc.nudgeB(-0.05) }, Modifier.weight(1f), enabled = pc.loopB != null)
            NeuButton("B \u203A", { pc.nudgeB(0.05) }, Modifier.weight(1f), enabled = pc.loopB != null)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            NeuButton(T.s(R.string.go), { pc.goToA() }, enabled = pc.loopA != null)
            NeuButton(T.s(R.string.clear), { pc.clearLoop() }, enabled = pc.loopA != null || pc.loopB != null)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            NeuLabel("Pre-roll", Modifier.padding(start = 4.dp, end = 10.dp))
            NeuChoiceRow(Prerolls.map { if (it == 0) "No" else "$it s" }, Prerolls.indexOf(pc.preroll).coerceAtLeast(0), { pc.choosePreroll(Prerolls[it]) })
        }
    }
}

private fun semitonesText(st: Int) = if (st == 0) "0 st" else "%+d st".format(st)
private fun centsShiftText(ct: Int) = if (ct == 0) "0 ct" else "%+d ct".format(ct)
private fun speedText(speed: Float) = "${(speed * 100).roundToInt()} %"
private fun backingDbText(db: Float) = "%+.1f dB".format(db)

@Composable
internal fun PitchSpeedKnobs(pc: PlayerController, size: Dp) {
    // spazio fisso sotto ogni manopola (la scritta più lunga che può mostrare): girandone una le altre non si spostano
    val reserves = remember(java.util.Locale.getDefault()) {
        listOf(
            valueTemplates(-12f, 12f, false) { semitonesText(it.roundToInt()) },
            valueTemplates(-50f, 50f, false) { centsShiftText(it.roundToInt()) },
            valueTemplates(0.5f, 1.5f, false) { speedText(it) },
            valueTemplates(-40f, 6f, false) { backingDbText(it) },
        )
    }
    KnobRowFlow {
        NeuKnob(
            label = T.s(R.string.key), valueText = semitonesText(pc.semitones),
            fraction = (pc.semitones + 12) / 24f, onFraction = { pc.chooseSemitones((it * 24f - 12f).roundToInt()) },
            size = size, onReset = { pc.chooseSemitones(0) }, valueReserve = reserves[0],
        )
        NeuKnob(
            label = T.s(R.string.tuning), valueText = centsShiftText(pc.cents),
            fraction = (pc.cents + 50) / 100f, onFraction = { pc.chooseCents((it * 100f - 50f).roundToInt()) },
            size = size, onReset = { pc.chooseCents(0) }, valueReserve = reserves[1],
        )
        NeuKnob(
            label = T.s(R.string.speed), valueText = speedText(pc.speed),
            fraction = pc.speed - 0.5f, onFraction = { pc.chooseSpeed(0.5f + it) },
            size = size, onReset = { pc.chooseSpeed(1f) }, valueReserve = reserves[2],
        )
        NeuKnob(
            label = T.s(R.string.backing_volume), valueText = backingDbText(pc.volumeDb),
            fraction = (pc.volumeDb + 40f) / 46f, onFraction = { pc.chooseVolume(-40f + it * 46f) },
            size = size, onReset = { pc.chooseVolume(-6f) }, valueReserve = reserves[3],
        )
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun KnobRowFlow(content: @Composable () -> Unit) {
    androidx.compose.foundation.layout.FlowRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) { content() }
}

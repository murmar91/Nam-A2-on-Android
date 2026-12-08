package org.nama2.android.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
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

/** Finestra visibile: intera (span 0), oppure [span] secondi centrati sulla testina. */
internal fun window(total: Double, pos: Double, span: Double): Pair<Double, Double> {
    if (span <= 0.0 || total <= span) return 0.0 to max(total, 0.001)
    val start = (pos - span / 2).coerceIn(0.0, total - span)
    return start to start + span
}

/** Nuova ampiezza della finestra dopo un pizzico di fattore [z] (>1 = ingrandisce). 0 = tutto il brano. */
internal fun zoomedSpan(total: Double, visible: Double, z: Float): Double {
    if (total <= 4.0) return 0.0
    val next = visible / z
    return if (next >= total * 0.98) 0.0 else next.coerceAtLeast(2.0)
}

/** Zoom con due dita (pizzico): consuma i gesti a due dita, così tocco e trascinamento a un dito restano com'erano. */
@Composable
internal fun Modifier.pinchZoom(onZoom: (Float) -> Unit): Modifier {
    val cb by rememberUpdatedState(onZoom)
    return pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            do {
                val ev = awaitPointerEvent(PointerEventPass.Initial)
                if (ev.changes.count { it.pressed } >= 2) {
                    val z = ev.calculateZoom()
                    if (z != 1f && z.isFinite()) cb(z)
                    ev.changes.forEach { it.consume() }
                }
            } while (ev.changes.any { it.pressed })
        }
    }
}

/**
 * Forma d'onda con zona A-B, parte già suonata, testina. Tocco = salto; i marker A e B si trascinano.
 */
@Composable
internal fun WaveformView(pc: PlayerController, span: Double, onSpan: (Double) -> Unit, height: Dp, modifier: Modifier = Modifier) {
    val t = LocalNeu.current
    val wf = pc.waveform
    val total = pc.totalDuration
    val (w0, w1) = window(total, pc.position, span)
    val pcRef by rememberUpdatedState(pc)
    val winRef by rememberUpdatedState(w0 to w1)
    var dragging by remember { mutableIntStateOf(0) } // 0 = niente, 1 = A, 2 = B, 3 = testina

    Box(
        modifier
            .fillMaxWidth()
            .height(height)
            .background(t.bg, RoundedCornerShape(18.dp))
            .neuSunken(18.dp)
            .semantics { contentDescription = T.s(R.string.waveform_tap_seek_drag_b) }
            .pinchZoom { z -> onSpan(zoomedSpan(total, w1 - w0, z)) }
            .pointerInput(Unit) {
                detectTapGestures(onTap = { o ->
                    val (a, b) = winRef
                    pcRef.seek(a + (b - a) * (o.x / size.width))
                })
            }
            .pointerInput(Unit) {
                val grab = 24.dp.toPx()
                fun timeAt(x: Float): Double { val (a, b) = winRef; return a + (b - a) * (x / size.width).coerceIn(0f, 1f) }
                fun xOf(time: Double): Float { val (a, b) = winRef; return ((time - a) / (b - a) * size.width).toFloat() }
                detectDragGestures(
                    onDragStart = { o ->
                        val p = pcRef
                        dragging = when {
                            p.loopA != null && abs(o.x - xOf(p.loopA!!)) < grab -> 1
                            p.loopB != null && abs(o.x - xOf(p.loopB!!)) < grab -> 2
                            else -> 3
                        }
                    },
                    onDragEnd = { dragging = 0 },
                    onDragCancel = { dragging = 0 },
                    onDrag = { c, _ ->
                        c.consume()
                        val time = timeAt(c.position.x)
                        when (dragging) {
                            1 -> pcRef.setA(time)
                            2 -> pcRef.setB(time)
                            3 -> pcRef.seek(time)
                        }
                    },
                )
            },
    ) {
        Canvas(Modifier.fillMaxSize().padding(horizontal = 6.dp, vertical = 8.dp)) {
            val w = size.width
            val h = size.height
            val mid = h / 2f
            val span = w1 - w0
            fun x(time: Double) = ((time - w0) / span * w).toFloat()

            // zona del loop
            val a = pc.loopA
            val b = pc.loopB
            if (a != null && b != null) {
                val xa = x(min(a, b)).coerceIn(0f, w)
                val xb = x(max(a, b)).coerceIn(0f, w)
                drawRect(if (pc.loopOn) t.primarySoft else t.ink.copy(alpha = 0.06f), Offset(xa, 0f), Size(xb - xa, h))
            }
            // forma d'onda: una barra ogni 3 px
            val step = 3.dp.toPx()
            val bar = 2.dp.toPx()
            val played = x(pc.position)
            var px = 0f
            while (px < w) {
                val t0 = w0 + span * (px / w)
                val t1 = w0 + span * ((px + step) / w)
                val pk = if (t0 < wf.durationSec) wf.peak(t0, t1) else 0f
                // scala "morbida": le parti piano restano visibili
                val v = kotlin.math.sqrt(pk).coerceIn(0.02f, 1f) * (h / 2f - 2f)
                val col = if (px <= played) t.primary else t.ink.copy(alpha = if (t0 < wf.durationSec) 0.35f else 0.1f)
                drawLine(col, Offset(px + bar / 2, mid - v), Offset(px + bar / 2, mid + v), bar, StrokeCap.Round)
                px += step
            }
            // marker A/B
            for ((tm, sel) in listOf(a to 1, b to 2)) {
                if (tm == null) continue
                val xm = x(tm)
                if (xm < 0f || xm > w) continue
                drawLine(t.primary, Offset(xm, 0f), Offset(xm, h), 2.dp.toPx())
                drawCircle(t.primary, if (dragging == sel) 7.dp.toPx() else 5.dp.toPx(), Offset(xm, 5.dp.toPx()))
            }
            // testina
            if (played in 0f..w) drawLine(t.ink, Offset(played, 0f), Offset(played, h), 2.dp.toPx(), StrokeCap.Round)
        }
        if (wf.count == 0) {
            NeuText(
                if (pc.loading) T.s(R.string.decoding) else T.s(R.string.open_track_see_waveform),
                Modifier.align(Alignment.Center), size = 13, alpha = 0.6f,
            )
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

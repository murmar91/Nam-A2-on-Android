package org.nama2.android.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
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
import org.nama2.android.playalong.PlayerController
import org.nama2.android.playalong.formatTime
import org.nama2.android.rec.RecordingController
import kotlin.math.max

/**
 * Marker A o B sull'onda e sulle tracce (§7z41): la linea verticale fino in fondo e, in alto, una casella con il tetto ad
 * angolo retto verso l'interno del loop (A verso destra, B verso sinistra) e la lettera sotto il tetto. [big] = mentre lo
 * si trascina, [k] = ingrandimento della casella.
 */
internal fun androidx.compose.ui.graphics.drawscope.DrawScope.drawLoopMarker(
    xm: Float, bottom: Float, start: Boolean, name: String, big: Boolean, color: Color, back: Color, paint: android.graphics.Paint, k: Float = 1f,
) {
    val sw = (if (big) 3f else 2f) * density
    val bw = (if (big) 22f else 18f) * density * k
    val bh = (if (big) 20f else 17f) * density * k
    val dir = if (start) 1f else -1f
    drawLine(color, Offset(xm, 0f), Offset(xm, bottom), sw)
    // la casella, scura sotto la lettera perché si legga sopra l'onda
    drawRect(back.copy(alpha = 0.85f), Offset(if (start) xm else xm - bw, 0f), androidx.compose.ui.geometry.Size(bw, bh))
    drawLine(color, Offset(xm, sw / 2), Offset(xm + dir * bw, sw / 2), sw * 1.2f, StrokeCap.Square)
    paint.textSize = 11.5f * density * fontScale * k
    paint.color = android.graphics.Color.argb((color.alpha * 255).toInt(), (color.red * 255).toInt(), (color.green * 255).toInt(), (color.blue * 255).toInt())
    paint.textAlign = android.graphics.Paint.Align.CENTER
    drawContext.canvas.nativeCanvas.drawText(name, xm + dir * bw / 2, bh - 3.5f * density * k, paint)
}

/** Lunghezze del loop in battute che si scelgono con un tocco. */
internal val LoopBarChoices = listOf(1, 2, 4, 8, 16)

/** Battute del loop, se A e B stanno su due battere; altrimenti null. */
internal fun loopBarsOf(lc: LoopControl): Int? {
    val g = lc.grid ?: return null
    val a = lc.loopA ?: return null
    val b = lc.loopB ?: return null
    val ia = g.onBeat(a) ?: return null
    val ib = g.onBeat(b) ?: return null
    return if (ib > ia && g.isDownbeat(ia) && (ib - ia) % g.meter == 0) (ib - ia) / g.meter else null
}

/**
 * Il segno di A o di B (§7z41): una linea verticale e una orizzontale ad angolo retto e la lettera sotto il tetto. A: il
 * tetto va verso destra (il loop comincia lì); B: verso sinistra (finisce lì).
 */
@Composable
internal fun LoopMarkerIcon(start: Boolean, color: Color, modifier: Modifier = Modifier, size: Dp = 26.dp) {
    Box(modifier.size(size)) {
        Canvas(Modifier.matchParentSize()) {
            val sw = 2.2.dp.toPx()
            val m = 3.dp.toPx()
            val top = m + sw / 2
            val xv = if (start) m + sw / 2 else this.size.width - m - sw / 2
            val xr = if (start) this.size.width - m else m
            drawLine(color, Offset(xv, top), Offset(xv, this.size.height - m), sw, StrokeCap.Square)
            drawLine(color, Offset(xv, top), Offset(xr, top), sw, StrokeCap.Square)
        }
        NeuText(
            if (start) "A" else "B",
            Modifier.align(if (start) Alignment.BottomEnd else Alignment.BottomStart)
                .padding(start = if (start) 0.dp else 4.dp, end = if (start) 4.dp else 0.dp, bottom = 1.dp),
            size = 14, weight = FontWeight.Bold, color = color, maxLines = 1,
        )
    }
}

/** Pulsante in rilievo con il segno di A o di B. */
@Composable
internal fun MarkerButton(start: Boolean, lit: Boolean, onClick: () -> Unit, enabled: Boolean, height: Dp, description: String, width: Dp = 48.dp, icon: Dp = 26.dp) {
    val t = LocalNeu.current
    Box(
        Modifier
            .alpha(if (enabled) 1f else 0.45f)
            .width(width)
            .height(height)
            .neuSurface(height / 2, small = true, pad = true, border = true)
            .clickable(enabled = enabled, role = Role.Button, onClickLabel = description, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        LoopMarkerIcon(start, if (lit) t.primary else t.ink, size = icon)
    }
}

/** Battuta e battito in corso, «37 · 3»; vuoto prima del primo battito o senza tempo. */
internal fun beatText(grid: BeatGrid?, position: Double): String {
    if (grid == null || position < grid.time(0) - 0.03) return ""
    val i = beatAt(grid, position)
    return "${grid.bar(i)} · ${Math.floorMod(i - grid.downbeat, grid.meter) + 1}"
}

/** Ingrandisce ([z] sopra 1) o rimpicciolisce la vista dell'onda attorno alla testina, se si vede, altrimenti al centro. */
internal fun zoomView(position: Double, total: Double, span: Double, free: Double?, z: Float, onSpan: (Double) -> Unit, onFree: (Double?) -> Unit) {
    val (w0, w1) = window(total, position, span, free)
    val fx = if (position in w0..w1) ((position - w0) / (w1 - w0)).toFloat() else 0.5f
    val (ns, start) = zoomAround(total, w0, w1, z, fx)
    onSpan(ns)
    onFree(if (ns <= 0.0) null else if (free != null) start else null)
}

/** Che cosa succede registrando sul loop: il giro, i layer. */
internal fun loopRecText(rc: RecordingController): String = when {
    rc.loopWaiting -> T.s(R.string.loop_rec_waiting)
    rc.loopRecMode == 1 && rc.loopPass > 0 -> T.s(R.string.loop_bar_pass_layers, rc.loopPass, rc.loopLayers)
    else -> T.s(R.string.loop_rec_pass)
}

/** Scelta piccola e bassa (battute, Un giro / Overdub): incavata se scelta, come i chip. */
@Composable
internal fun MiniChip(text: String, selected: Boolean, onClick: () -> Unit, height: Dp, modifier: Modifier = Modifier, enabled: Boolean = true, hPadding: Dp = 0.dp, description: String? = null) {
    val t = LocalNeu.current
    val shape = RoundedCornerShape(height / 2)
    Box(
        modifier
            .alpha(if (enabled) 1f else 0.45f)
            .height(height)
            .then(
                if (selected) Modifier.background(t.bg, shape).neuSunken(height / 2, small = true)
                else Modifier.neuSurface(height / 2, small = true, pad = true, border = true)
            )
            .clickable(enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .semantics { this.selected = selected; if (description != null) contentDescription = description }
            .padding(horizontal = hPadding),
        contentAlignment = Alignment.Center,
    ) {
        NeuText(text, size = 12, weight = if (selected) FontWeight.Bold else FontWeight.Medium, color = if (selected) t.primary else t.ink, maxLines = 1)
    }
}

/**
 * La barra del loop nella parte fissa di Studio, subito sotto l'onda (§7z41): A e B mentre suona, loop acceso o spento,
 * ‹‹ ›› per spostarlo; sotto, loop di 1–16 battute da dove sei e che cosa fa Rec (un giro o overdub continuo). Mentre si
 * registra sul loop il loop resta fermo e la seconda riga dice il giro e i layer, con «Togli l'ultimo layer». Con il tempo
 * del brano o della sessione, l'ultima riga è lo snap alla griglia (§7z44).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LoopBar(lc: LoopControl, rc: RecordingController, editable: Boolean) {
    val t = LocalNeu.current
    val h1 = 44.dp
    val h2 = 32.dp
    val a = lc.loopA
    val b = lc.loopB
    val has = lc.hasContent && editable
    val both = a != null && b != null && editable
    val bars = loopBarsOf(lc)
    Column(Modifier.fillMaxWidth().semantics { contentDescription = "Loop" }, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            MarkerButton(true, a != null, { lc.markA() }, has, h1, T.s(R.string.loop_mark_a))
            MarkerButton(false, b != null, { lc.markB() }, has, h1, T.s(R.string.loop_mark_b))
            NeuIconButton(NavKind.LOOP, { lc.toggleLoop() }, size = h1, description = "Loop A-B", active = lc.loopOn, enabled = both)
            Box(Modifier.width(1.dp).height(28.dp).background(t.ink.copy(alpha = 0.16f)))
            NeuButton(
                "‹‹", { lc.shiftLoop(-1) }, Modifier.weight(1f).semantics { contentDescription = T.s(R.string.loop_shift_back) },
                enabled = both, height = h1, textSize = 15, hPadding = 0.dp,
            )
            NeuButton(
                "››", { lc.shiftLoop(1) }, Modifier.weight(1f).semantics { contentDescription = T.s(R.string.loop_shift_fwd) },
                enabled = both, height = h1, textSize = 15, hPadding = 0.dp,
            )
        }
        if (rc.loopRecording) {
            // in registrazione: il giro, i layer, e togliere l'ultimo senza fermare
            val status = loopRecText(rc)
            Row(Modifier.fillMaxWidth().height(h2), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.size(9.dp).background(RecRed, RoundedCornerShape(5.dp)))
                NeuText(status, Modifier.weight(1f), size = 13, weight = FontWeight.Bold, color = RecRed, maxLines = 1)
                NeuButton(T.s(R.string.loop_undo_layer), { rc.undoLastLayer() }, enabled = rc.canUndoLayer, height = h2, textSize = 12, hPadding = 12.dp)
            }
        } else {
            // battute a sinistra, Un giro / Overdub a destra; se la riga non basta (telefoni stretti, caratteri grandi)
            // Un giro / Overdub va a capo invece di schiacciare i numeri
            val recMode: @Composable () -> Unit = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    MiniChip(T.s(R.string.loop_rec_one), rc.loopRecMode == 0, { rc.chooseLoopRecMode(0) }, h2, enabled = !rc.recording, hPadding = 8.dp)
                    MiniChip(T.s(R.string.loop_bar_overdub), rc.loopRecMode == 1, { rc.chooseLoopRecMode(1) }, h2, enabled = !rc.recording, hPadding = 8.dp)
                }
            }
            if (lc.grid != null) {
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    // battute: il loop di N battute dalla battuta di A (o da quella in cui sei); acceso = lunghezza del loop
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        NeuLabel(T.s(R.string.loop_bars_label), Modifier.padding(end = 2.dp))
                        LoopBarChoices.forEach { n ->
                            MiniChip(
                                "$n", bars == n, { lc.loopBars(n) }, h2, Modifier.width(30.dp), enabled = has,
                                description = if (n == 1) T.s(R.string.one_bar) else T.s(R.string.n_bars, n),
                            )
                        }
                    }
                    recMode()
                }
            } else {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { recMode() }
            }
        }
        // snap alla griglia (§7z44), subito sotto Bars / Overdub: Off o la nota. Testina, A e B si fermano solo sulle sue
        // linee e − + saltano da una linea all'altra. Frazioni e non figure: «1/16» sta in un chip stretto e si legge anche
        // senza conoscere le note
        if (lc.grid != null) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                NeuLabel(T.s(R.string.loop_snap_label), Modifier.padding(end = 2.dp))
                MiniChip(
                    T.s(R.string.loop_snap_off), lc.snapDiv == 0, { lc.chooseSnapDiv(0) }, h2, Modifier.width(38.dp),
                    enabled = editable, description = T.s(R.string.loop_snap_off_desc),
                )
                GridSnap.DIVISIONS.forEach { d ->
                    val name = GridSnap.label(d)
                    MiniChip(
                        name, lc.snapDiv == d, { lc.chooseSnapDiv(d) }, h2, Modifier.width(38.dp),
                        enabled = editable, description = T.s(R.string.loop_snap_to_0, name),
                    )
                }
            }
        }
    }
}

/**
 * Tempi e zoom in una riga (§7z41): trascorso (con battuta e battito sotto), − + Tutto Segui, tempo che manca. Prende il
 * posto di TimesRow e ZoomBar nella parte fissa di Studio.
 */
@Composable
internal fun TimesZoomRow(
    position: Double, total: Double, grid: BeatGrid?, has: Boolean, span: Double, onSpan: (Double) -> Unit,
    free: Double?, onFree: (Double?) -> Unit,
) {
    fun zoom(z: Float) = zoomView(position, total, span, free, z, onSpan, onFree)
    val reserve = remember { listOf(digitsToZero(formatTime(5999.9))) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Column {
            NeuText(formatTime(position), size = 15, weight = FontWeight.SemiBold, maxLines = 1, reserve = reserve)
            NeuText(beatText(grid, position), size = 11, alpha = 0.65f, maxLines = 1, reserve = listOf("000 · 0"))
        }
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
            NeuButton(
                "−", { zoom(0.5f) }, Modifier.width(34.dp).semantics { contentDescription = T.s(R.string.zoom_out) },
                enabled = has && span > 0.0, height = 32.dp, textSize = 16, hPadding = 0.dp,
            )
            NeuButton(
                "+", { zoom(2f) }, Modifier.width(34.dp).semantics { contentDescription = T.s(R.string.zoom_in) },
                enabled = has && total > 4.0, height = 32.dp, textSize = 16, hPadding = 0.dp,
            )
            NeuButton(T.s(R.string.wave_all), { onSpan(0.0); onFree(null) }, enabled = has && span > 0.0, height = 32.dp, textSize = 13, hPadding = 10.dp)
            NeuButton(
                T.s(R.string.wave_follow), { onFree(null) }, enabled = has && free != null && span > 0.0, primary = free != null,
                height = 32.dp, textSize = 13, hPadding = 10.dp,
            )
        }
        NeuText(
            "−" + formatTime(max(0.0, total - position)), size = 15, weight = FontWeight.SemiBold, alpha = 0.6f,
            maxLines = 1, reserve = reserve, textAlign = TextAlign.End,
        )
    }
}

/** L'onda del brano per la parte fissa di Studio: onda e, col Loop aperto, la riga dei tempi e dello zoom (§7z41, §7z42). */
@Composable
internal fun WaveformDeck(pc: PlayerController, span: Double, onSpan: (Double) -> Unit, height: Dp, showTimes: Boolean = true) {
    var free by remember(pc.fileName) { mutableStateOf<Double?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        WaveformView(pc, span, onSpan, free, { free = it }, height)
        if (showTimes) TimesZoomRow(pc.position, pc.totalDuration, pc.grid, pc.fileName != null, span, onSpan, free) { free = it }
    }
}

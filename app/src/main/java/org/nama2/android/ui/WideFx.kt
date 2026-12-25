package org.nama2.android.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import org.nama2.android.Choices
import org.nama2.android.Param
import org.nama2.android.R
import org.nama2.android.T
import org.nama2.android.rig.Blocks
import kotlin.math.max
import kotlin.math.roundToInt

/*
 * Controlli di un pedale in orizzontale (§7z56): a sinistra nome, preset, interruttore e scelte, a destra le manopole nel
 * colore del pedale (§7z55), grandi quanto il riquadro permette. Le pagine degli effetti sono quelle di sempre (FxScreens).
 */

/** Dove si raccolgono le spiegazioni della pagina di un effetto: in orizzontale le apre la «i» accanto al nome. */
internal val LocalFxHints = staticCompositionLocalOf<SnapshotStateList<String>?> { null }

/** Preset di un effetto aperti: l'host (dell'esemplare giusto) e il blocco. */
internal class FxPresets(val host: PlayerHost, val block: Int)

/** Quello che copre la pagina in uso nell'interfaccia orizzontale: i global preset o i preset di un effetto. */
@Stable
internal class WideState {
    var presets by mutableStateOf(false)
    var fx by mutableStateOf<FxPresets?>(null)

    fun close() { presets = false; fx = null }
}

internal val LocalWideState = staticCompositionLocalOf<WideState?> { null }

/** Comandi in fila che vanno a capo da soli; con [stretch] ogni riga riempie la larghezza. */
@Composable
internal fun WFlow(
    modifier: Modifier = Modifier, gap: Dp = wd.of(4.dp, 9.dp, 5.dp), line: Dp = wd.of(6.dp, 9.dp, 7.dp), stretch: Boolean = false,
    content: @Composable () -> Unit,
) = Layout(content, modifier.fillMaxWidth()) { list, c ->
    val g = gap.roundToPx()
    val l = line.roundToPx()
    val room = if (c.hasBoundedWidth) c.maxWidth else Int.MAX_VALUE / 4
    val want = list.map { it.maxIntrinsicWidth(Constraints.Infinity).coerceAtMost(room) }
    val rows = mutableListOf<List<Int>>()
    var row = mutableListOf<Int>()
    var used = 0
    want.forEachIndexed { i, w ->
        val need = if (row.isEmpty()) w else used + g + w
        if (row.isNotEmpty() && need > room) {
            rows += row
            row = mutableListOf(i)
            used = w
        } else {
            row += i
            used = need
        }
    }
    if (row.isNotEmpty()) rows += row
    val placed = rows.map { r ->
        val taken = r.sumOf { want[it] } + g * (r.size - 1)
        val extra = if (stretch && c.hasBoundedWidth) (room - taken).coerceAtLeast(0) / r.size else 0
        r.map { list[it].measure(Constraints(minWidth = want[it] + extra, maxWidth = want[it] + extra)) }
    }
    val heights = placed.map { r -> r.maxOf { it.height } }
    val width = if (c.hasBoundedWidth) c.maxWidth else placed.maxOfOrNull { r -> r.sumOf { it.width } + g * (r.size - 1) } ?: 0
    layout(width, heights.sum() + l * (heights.size - 1).coerceAtLeast(0)) {
        var y = 0
        placed.forEachIndexed { k, r ->
            var x = 0
            r.forEach { p ->
                p.placeRelative(x, y + (heights[k] - p.height) / 2)
                x += p.width + g
            }
            y += heights[k] + l
        }
    }
}

/** Una scelta fra tante: sul telefono riempie la riga, sul tablet ogni voce è larga quanto la sua scritta. */
@Composable
internal fun WChoices(options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    val roomy = !wd.phone && !wd.small
    WFlow(stretch = !roomy) {
        options.forEachIndexed { i, s ->
            if (roomy) WChip(s, i == selected, { onSelect(i) }) else WMini(s, i == selected, { onSelect(i) }, hPad = wd.of(4.dp, 5.dp))
        }
    }
}

/** Barretta che dice dove si è in una colonna che scorre; niente se ci sta tutta. */
@Composable
internal fun WScrollbar(state: ScrollState, modifier: Modifier = Modifier) {
    val color = LocalNeu.current.secondary.copy(alpha = 0.5f)
    Canvas(modifier.width(wd.of(3.dp, 4.dp)).fillMaxHeight().padding(vertical = 5.dp)) {
        val max = state.maxValue
        val view = state.viewportSize
        if (max <= 0 || max == Int.MAX_VALUE || view <= 0) return@Canvas
        val h = (size.height * view / (view + max)).coerceAtLeast(20.dp.toPx())
        val y = (size.height - h) * state.value / max
        drawRoundRect(color, Offset(0f, y), Size(size.width, h), CornerRadius(size.width / 2f, size.width / 2f))
    }
}

/**
 * La pagina di un effetto nel riquadro dei controlli: [left] le scelte, [knobs] le manopole. [block] = il blocco dei preset (del
 * primo esemplare), [shown] = quello nella catena, [copyTo] = l'altro esemplare, se c'è.
 */
@Composable
internal fun WideFxFrame(
    host: PlayerHost,
    name: String,
    on: Boolean,
    onParam: Int?,
    block: Int?,
    shown: Int?,
    copyTo: Int?,
    left: @Composable ColumnScope.() -> Unit,
    knobs: @Composable () -> Unit,
) {
    val d = wd
    val t = LocalNeu.current
    val roomy = !d.phone && !d.small
    val hints = remember(name) { mutableStateListOf<String>() }
    val state = LocalWideState.current
    val openPresets: (() -> Unit)? = if (block != null && state != null) ({ state.fx = FxPresets(host, block) }) else null
    val scroll = rememberScrollState()
    Row(
        Modifier.fillMaxSize().padding(
            start = d.of(12.dp, 22.dp, 15.dp), top = d.of(7.dp, 13.dp, 11.dp), end = d.of(7.dp, 13.dp, 11.dp), bottom = d.of(7.dp, 13.dp, 11.dp),
        ),
        horizontalArrangement = Arrangement.spacedBy(d.of(7.dp, 20.dp, 9.dp)),
    ) {
        CompositionLocalProvider(LocalFxHints provides hints) {
            Column(
                (if (roomy) Modifier.width(488.dp) else Modifier.weight(1f)).fillMaxHeight().fadeScroll(scroll, vertical = true).verticalScroll(scroll)
                    .padding(start = 2.dp, top = 1.dp, end = 5.dp, bottom = d.of(14.dp, 10.dp, 16.dp)),
                verticalArrangement = Arrangement.spacedBy(d.of(7.dp, 14.dp, 9.dp)),
            ) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = d.of(36.dp, 48.dp, 42.dp)), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(d.of(8.dp, 12.dp, 10.dp)),
                ) {
                    BoxWithConstraints(Modifier.weight(1f)) {
                        WTitle(name, size = fitText(name.uppercase(), maxWidth, d.of(32f, 48f, 36f), 15f, FontWeight.Black, NeuFonts.stencil, 0.02f))
                    }
                    if (hints.isNotEmpty()) WInfo(name, hints.joinToString("\n\n"))
                    if (openPresets != null) {
                        if (roomy) WChip("Preset", false, openPresets) else WMini("Preset", false, openPresets, hPad = 12.dp, size = d.of(15f, 16f, 15.5f))
                    }
                    if (onParam != null) {
                        if (roomy) WLabel(T.s(if (on) R.string.on else R.string.off), align = TextAlign.End, reserve = listOf(T.s(R.string.on), T.s(R.string.off)))
                        WSwitch(on, name, { host.setParam(onParam, if (it) 1f else 0f) })
                    }
                }
                if (block != null && copyTo != null) {
                    WMini(T.s(R.string.copy_to_0, Blocks.shownName(copyTo, host.topology)), false, { host.copyEffect(block, host.inst) }, hPad = 12.dp)
                }
                left()
            }
        }
        if (!roomy) WScrollbar(scroll)
        val enamelName = shown?.let { LocalPedalEnamel.current(it) }
        val area = if (roomy) Modifier.weight(1f) else Modifier.width(d.of(346.dp, 492.dp))
        val c = if (enamelName != null && t.skin.classic) panelColors(t.skin, enamelName, on) else null
        val r = pedalRadius(t)
        val shape = RoundedCornerShape(r)
        BoxWithConstraints(
            area.fillMaxHeight().then(
                if (c == null) Modifier.wWell(r)
                else Modifier.neuRaised(r, small = true, fill = c.mid)
                    .background(Brush.verticalGradient(0f to c.top, 0.22f to c.mid, 0.60f to c.mid, 1f to c.bottom), shape)
                    .border(1.5.dp, Color.Black, shape)
            ),
            contentAlignment = Alignment.Center,
        ) {
            val side = d.of(3.dp, 6.dp, 4.dp)
            val room = DpSize(maxWidth - side * 2, maxHeight - 6.dp)
            CompositionLocalProvider(
                LocalNeu provides if (c == null) t else t.copy(ink = c.ink, primary = c.ink, secondary = c.ink, title = c.ink),
                LocalKnobPanel provides if (c == null) null else on,
                LocalKnobArea provides room,
            ) {
                val inner = rememberScrollState()
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = side, vertical = 3.dp).fadeScroll(inner, vertical = true, size = 14.dp).verticalScroll(inner),
                ) { knobs() }
            }
        }
    }
}

/** TAP, HOLD, tempo, suddivisione e i due interruttori del delay, compatti. */
@Composable
internal fun ColumnScope.WideDelayControls(host: PlayerHost, multi: Boolean) {
    val d = wd
    val t = LocalNeu.current
    val roomy = !d.phone && !d.small
    val h = d.of(38.dp, 50.dp, 44.dp)
    val bpm = host.params[Param.DELAY_BPM]
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(d.of(7.dp, 12.dp, 8.dp))) {
        WBtn("TAP", { host.tapTempo() }, Modifier.width(d.of(66.dp, 112.dp, 78.dp)), primary = true, height = h, hPad = 0.dp)
        HoldButton(host, Modifier.width(d.of(72.dp, 112.dp, 82.dp)), h)
        if (!roomy) Spacer(Modifier.weight(1f))
        WText(
            if (bpm > 0f) "%.1f BPM".format(bpm) else T.s(R.string.free_tempo), d.of(18f, 23f, 20f), weight = FontWeight.SemiBold,
            color = if (bpm > 0f) t.primary else t.ink2, align = TextAlign.End, reserve = listOf("000,0 BPM"),
        )
    }
    val now = host.params[Param.DELAY_SUBDIV].roundToInt().coerceIn(0, Choices.delaySubdiv.lastIndex)
    val choose: (Int) -> Unit = { host.setParam(Param.DELAY_SUBDIV, it.toFloat()); host.applyTempo() }
    if (roomy) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        WSub(T.s(R.string.subdivision))
        WMinis(Choices.delaySubdiv, now, choose, gap = 7.dp)
    } else WMinis(Choices.delaySubdiv, now, choose, Modifier.fillMaxWidth(), gap = 4.dp, fill = true)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(d.of(7.dp, 12.dp, 8.dp))) {
        val ping = T.s(R.string.ping_pong_l_r_bounce)
        val small = d.of(15f, 17f, 16f)
        WText(ping, small, Modifier.weight(1f), FontWeight.Medium, line = small * 1.13f, maxLines = 2)
        WSwitch(host.params[Param.DELAY_PING_PONG] > 0.5f, ping, { host.setParam(Param.DELAY_PING_PONG, if (it) 1f else 0f) })
        val heads = T.s(R.string.multi_head)
        WText(heads, small, Modifier.padding(start = 4.dp).then(if (roomy) Modifier else Modifier.width(d.of(52.dp, 60.dp))), FontWeight.Medium, line = small * 1.13f, maxLines = 2)
        WSwitch(multi, heads, { host.setParam(Param.DELAY_MULTI, if (it) 1f else 0f) })
    }
}

package org.nama2.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.key
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import org.nama2.android.SliderSpec
import org.nama2.android.rig.Blocks
import kotlin.math.max

// ------------------------------------------------------------------------------------------
// Pannello delle manopole nel colore del pedale (DECISIONI §7z55)
// ------------------------------------------------------------------------------------------

/** Dentro un [KnobPanel] o un pannello della pagina Amp: vero = acceso, falso = spento. Null fuori dal pannello (skin non classiche). */
val LocalKnobPanel = staticCompositionLocalOf<Boolean?> { null }

/** Nome con cui si cerca lo smalto di un blocco ([enamel]): la Live lo cambia per i pedali che lì hanno un altro colore. */
val LocalPedalEnamel = staticCompositionLocalOf<(Int) -> String> { { Blocks.def(it).name } }

/** Colori del pannello: dall'alto in basso e le scritte. */
class PanelColors(val top: Color, val mid: Color, val bottom: Color, val ink: Color)

/** Miscela sui valori sRGB, come nel disegno (il lerp di Compose passa da Oklab e scurisce di più). */
internal fun mix(a: Color, b: Color, t: Float) = Color(
    red = a.red + (b.red - a.red) * t, green = a.green + (b.green - a.green) * t, blue = a.blue + (b.blue - a.blue) * t,
)

/**
 * Smalto del pannello per il pedale [name]. Acceso: lo stesso colore del riquadro della Board, con le scritte scure sugli
 * smalti chiari e bianche sugli altri. Spento: lo smalto molto scurito e le scritte crema. Il contrasto resta sopra 4,5:1.
 */
internal fun panelColors(skin: Skin, name: String, on: Boolean): PanelColors {
    val (base, fg) = enamel(skin, name)
    if (!on) {
        val body = mix(base, Color.Black, 0.58f)
        return PanelColors(mix(body, Color.White, 0.07f), body, mix(body, Color.Black, 0.18f), Color(0xFFF7F1E0))
    }
    val darkInk = fg.red < 0.5f
    return PanelColors(
        mix(base, Color.White, 0.14f), base, mix(base, Color.Black, if (darkInk) 0.10f else 0.18f), if (darkInk) fg else Color.White,
    )
}

/** Un colore della manopola a luce bassa (pedale spento): metà luminosità, un po' meno saturo. */
internal fun lowLight(c: Color): Color {
    val l = 0.213f * c.red + 0.715f * c.green + 0.072f * c.blue
    fun ch(v: Float) = ((l + (v - l) * 0.85f) * 0.5f).coerceIn(0f, 1f)
    return Color(ch(c.red), ch(c.green), ch(c.blue), c.alpha)
}

/**
 * Il pannello smaltato attorno alle manopole di un effetto: stesso colore, bordo e raggio del pedale [name]. Le scritte dentro
 * prendono l'inchiostro del pannello. Nelle skin non classiche il pannello non c'è: solo le manopole.
 */
@Composable
fun KnobPanel(name: String, on: Boolean, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val t = LocalNeu.current
    if (!t.skin.classic) {
        Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) { content() }
        return
    }
    val c = panelColors(t.skin, name, on)
    val r = if (t.skin == Skin.CLASSIC_M) 12.dp else 8.dp
    val shape = RoundedCornerShape(r)
    CompositionLocalProvider(
        LocalNeu provides t.copy(ink = c.ink, primary = c.ink, secondary = c.ink, title = c.ink),
        LocalKnobPanel provides on,
    ) {
        Column(
            modifier
                .padding(start = 2.dp, end = 2.dp, top = 2.dp, bottom = 8.dp) // aria per l'ombra: chi scorre taglia sopra e sotto
                .fillMaxWidth()
                .neuRaised(r, small = !on, fill = c.mid)
                .background(Brush.verticalGradient(0f to c.top, 0.22f to c.mid, 0.60f to c.mid, 1f to c.bottom), shape)
                .border(1.5.dp, Color.Black, shape)
                .padding(horizontal = 6.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) { content() }
    }
}

// ------------------------------------------------------------------------------------------
// Righe di manopole
// ------------------------------------------------------------------------------------------

/** Quante manopole per riga: fino a 4 su una riga, poi 3+2, 3+3, 4+3, 4+4, 3+3+3; oltre, righe da 4 il più pari possibile. */
fun knobRows(count: Int): List<Int> {
    if (count <= 0) return emptyList()
    val most = when {
        count <= 4 -> count
        count == 5 || count == 6 || count == 9 -> 3
        else -> 4
    }
    val lines = (count + most - 1) / most
    return List(lines) { i -> count / lines + if (i < count % lines) 1 else 0 }
}

/** Spazio delle manopole nel riquadro dell'interfaccia orizzontale (§7z56); null in verticale. */
val LocalKnobArea = compositionLocalOf<DpSize?> { null }

/** Quante manopole per riga in orizzontale: fino a 5, righe il più pari possibile (9 = 5+4). */
fun wideKnobRows(count: Int): List<Int> {
    if (count <= 0) return emptyList()
    val lines = (count + 4) / 5
    return List(lines) { i -> count / lines + if (i < count % lines) 1 else 0 }
}

/** In orizzontale le manopole sono grandi quanto permette il riquadro, fra una misura minima (poi si scorre) e una massima. */
fun wideKnobSize(d: WideDims, rows: List<Int>, area: DpSize): Dp {
    val texts = (d.knobValueLine + d.knobLabelLine).dp + d.of(8.dp, 18.dp, 6.dp)
    val high = area.height / rows.size.coerceAtLeast(1) - texts
    val wide = area.width / (rows.maxOrNull() ?: 1).coerceAtLeast(1) - d.of(8.dp, 16.dp, 14.dp)
    return minOf(high, wide).coerceIn(d.of(54.dp, 72.dp, 60.dp), d.of(100.dp, 140.dp, 112.dp))
}

/** Dimensione di una manopola in base alle righe del pannello. */
fun knobSize(rows: List<Int>): Dp {
    val widest = rows.maxOrNull() ?: 1
    return when {
        widest >= 4 -> 72.dp
        rows.size > 1 -> 80.dp
        widest == 3 -> 96.dp
        else -> 104.dp
    }
}

/** Posto di una manopola nella sua riga: da [x], largo [w]. */
class KnobSlot(val x: Int, val w: Int)

/**
 * Posti di una riga larga [width] divisa in [cols] colonne uguali; una riga più corta sta al centro. Se una scritta non entra
 * nella sua colonna ([want] = larghezza che serve a ogni manopola) la riga si ridivide secondo il bisogno, così le scritte non
 * si accavallano; se non basta nemmeno così, si stringono le più larghe.
 */
fun knobSlots(want: List<Int>, cols: Int, width: Int): List<KnobSlot> {
    val n = want.size
    if (n == 0) return emptyList()
    val cell = width / max(cols, n)
    if (want.all { it <= cell }) {
        val from = (width - cell * n) / 2
        return List(n) { KnobSlot(from + cell * it, cell) }
    }
    var left = width
    var cap = Int.MAX_VALUE
    want.sorted().forEachIndexed { i, w ->
        if (cap == Int.MAX_VALUE) {
            val share = left / (n - i)
            if (w <= share) left -= w else cap = share
        }
    }
    val widths = want.map { minOf(it, cap) }
    val extra = max(0, width - widths.sum()) / n
    var x = 0
    return widths.map { w -> KnobSlot(x, w + extra).also { x += w + extra } }
}

/** Le manopole di una [KnobGrid], nell'ordine in cui si vedono. */
class KnobSet(private val host: PlayerHost) {
    internal class Item(val id: Any, val content: @Composable (Dp) -> Unit)

    internal val items = mutableListOf<Item>()

    fun knob(spec: SliderSpec, enabled: Boolean = true, onUserChange: () -> Unit = {}) =
        item(spec.id) { size -> ParamKnob(host, spec, size = size, enabled = enabled, onUserChange = onUserChange) }

    /** Una manopola qualsiasi (quelle dichiarate nel file di un NAM parametrico). */
    fun item(id: Any, content: @Composable (Dp) -> Unit) {
        items += Item(id, content)
    }
}

/**
 * Manopole su righe fisse, in colonne uguali. [rows] dice quante per riga (di norma [knobRows], in orizzontale
 * [wideKnobRows]); con [spread] ogni riga si divide in tante colonne quante ne ha (le terne dell'EQ parametrico sotto una riga
 * da quattro). In orizzontale le righe si dividono l'altezza del riquadro ([LocalKnobArea]).
 */
@Composable
fun KnobGrid(
    host: PlayerHost,
    modifier: Modifier = Modifier,
    rows: ((Int) -> List<Int>)? = null,
    spread: Boolean = false,
    fill: KnobSet.() -> Unit,
) {
    val items = KnobSet(host).apply(fill).items
    val area = LocalKnobArea.current
    val dims = LocalWide.current
    val plan = when {
        rows != null -> rows(items.size)
        area != null -> wideKnobRows(items.size)
        else -> knobRows(items.size)
    }
    val size = if (area != null && dims != null) wideKnobSize(dims, plan, area) else knobSize(plan)
    Layout(
        content = { items.forEach { k -> key(k.id) { k.content(size) } } },
        modifier = modifier.fillMaxWidth(),
    ) { knobs, constraints ->
        val gap = 3.dp.roundToPx() // aria minima fra due scritte vicine
        val between = 12.dp.roundToPx()
        val want = knobs.map { it.maxIntrinsicWidth(Constraints.Infinity) + gap }
        // in una riga che scorre di lato la larghezza è libera: quella che serve
        val width = if (constraints.hasBoundedWidth) constraints.maxWidth else (want.maxOrNull() ?: 0) * (plan.maxOrNull() ?: 1)
        val widest = plan.maxOrNull() ?: 1
        var from = 0
        val lines = plan.map { n ->
            val slots = knobSlots(want.subList(from, from + n), if (spread) n else widest, width)
            val placed = slots.mapIndexed { i, s -> knobs[from + i].measure(Constraints(maxWidth = s.w)) to s }
            from += n
            placed
        }
        val heights = lines.map { l -> l.maxOfOrNull { it.first.height } ?: 0 }
        val room = area?.height?.roundToPx() ?: 0
        val share = if (room >= heights.sum()) (room - heights.sum()) / (lines.size + 1) else -1
        val total = if (share >= 0) room else heights.sum() + between * max(0, lines.size - 1)
        layout(width, total.coerceIn(constraints.minHeight, constraints.maxHeight)) {
            var y = max(0, share)
            lines.forEachIndexed { r, l ->
                l.forEach { (p, s) -> p.placeRelative(s.x + (s.w - p.width) / 2, y) }
                y += heights[r] + if (share >= 0) share else between
            }
        }
    }
}

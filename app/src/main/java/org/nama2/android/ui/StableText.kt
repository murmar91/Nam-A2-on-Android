package org.nama2.android.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.sp

/*
 * Testi che cambiano senza spostare niente (DECISIONI §7z26).
 *
 * 1. Cifre tutte larghe uguali: «tnum» nei font che le hanno (Inter, Barlow); per gli altri [DigitCells] dà a ogni cifra
 *    lo spazio della più larga. Un «1» al posto di un «8» non sposta più le cifre accanto.
 * 2. Spazio riservato ([Reserve]): un valore occupa sempre il posto della scritta più lunga che può mostrare, così una riga
 *    centrata o una fila di manopole non si ridistribuisce quando il numero cambia.
 */

/** Cifre tabellari: stessa larghezza per ogni cifra, nei font che le hanno. */
const val TABULAR = "tnum"

/**
 * Cifre a celle fisse anche con i font senza cifre tabellari: ogni cifra (e ogni segno + − - davanti a una cifra) riceve la
 * spaziatura che le manca per occupare la larghezza della più larga, metà prima e metà dopo (così fa Android con la
 * spaziatura delle lettere). Con i font che hanno «tnum» le cifre misurano già tutte uguale e il testo resta com'è.
 * Le larghezze si misurano una volta per font, corpo e peso.
 */
@Stable
class DigitCells(private val measurer: TextMeasurer, private val density: Density) {
    private class Widths(val digits: FloatArray, val signs: FloatArray) {
        val digit: Float = digits.maxOrNull() ?: 0f
        val sign: Float = signs.maxOrNull() ?: 0f
        val uniform: Boolean = digit - (digits.minOrNull() ?: 0f) < 0.3f && sign - (signs.minOrNull() ?: 0f) < 0.3f
    }

    private data class Key(val family: FontFamily?, val size: Float, val weight: Int)

    private val cache = HashMap<Key, Widths>()

    private fun widths(style: TextStyle): Widths {
        val size = if (style.fontSize.isSp) style.fontSize.value else 14f
        val weight = style.fontWeight ?: FontWeight.Normal
        return cache.getOrPut(Key(style.fontFamily, size, weight.weight)) {
            val probe = TextStyle(fontFamily = style.fontFamily, fontSize = size.sp, fontWeight = weight, fontFeatureSettings = TABULAR)
            // dieci copie: la larghezza intera di dieci caratteri divisa per dieci ha l'errore di un decimo di pixel
            fun w(c: Char): Float = measurer.measure(c.toString().repeat(10), probe, softWrap = false, maxLines = 1).size.width / 10f
            Widths(FloatArray(10) { w('0' + it) }, floatArrayOf(w('+'), w('−'), w('-')))
        }
    }

    /** Il testo con le cifre a celle fisse; null se non serve niente (nessuna cifra, o cifre già tutte uguali). */
    fun cells(text: String, style: TextStyle): AnnotatedString? {
        if (text.none { it in '0'..'9' }) return null
        val w = widths(style)
        if (w.uniform) return null
        val size = if (style.fontSize.isSp) style.fontSize.value else 14f
        val ls = style.letterSpacing
        val baseSp = when {
            ls.isSp -> ls.value
            ls.isEm -> ls.value * size
            else -> 0f
        }
        val b = AnnotatedString.Builder(text)
        for (i in text.indices) {
            val c = text[i]
            val beforeDigit = text.getOrNull(i + 1)?.let { it in '0'..'9' } == true
            val extra = when {
                c in '0'..'9' -> w.digit - w.digits[c - '0']
                c == '−' -> w.sign - w.signs[1]
                c == '+' && beforeDigit -> w.sign - w.signs[0]
                c == '-' && beforeDigit -> w.sign - w.signs[2]
                else -> 0f
            }
            if (extra > 0.3f) {
                val extraSp = with(density) { extra.toSp() }.value
                b.addStyle(SpanStyle(letterSpacing = (baseSp + extraSp).sp), i, i + 1)
            }
        }
        return b.toAnnotatedString()
    }
}

/** Le celle delle cifre del tema in uso (null fuori da [NeuTheme]: il testo resta com'è). */
val LocalDigitCells = staticCompositionLocalOf<DigitCells?> { null }

/**
 * Spazio riservato: misura anche [ghosts] (le scritte più larghe o più alte che quel posto può mostrare; non si disegnano e
 * TalkBack non le legge) e occupa sempre lo spazio della più grande. [content] ci sta dentro con [alignment]. Con [grow]
 * false lo spazio resta quello di [ghosts] anche per un testo imprevisto più lungo: il testo sborda (a sinistra, se è
 * allineato a destra) ma niente intorno si sposta.
 */
@Composable
fun Reserve(
    ghosts: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    alignment: Alignment = Alignment.CenterStart,
    grow: Boolean = true,
    content: @Composable () -> Unit,
) {
    Layout(contents = listOf(content, ghosts), modifier = modifier) { (main, ghost), constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val g = ghost.map { it.measure(loose) }
        val m = main.map { it.measure(loose) }
        var w = g.maxOfOrNull { it.width } ?: 0
        var h = g.maxOfOrNull { it.height } ?: 0
        if (grow || g.isEmpty()) {
            w = maxOf(w, m.maxOfOrNull { it.width } ?: 0)
            h = maxOf(h, m.maxOfOrNull { it.height } ?: 0)
        }
        w = w.coerceIn(constraints.minWidth, constraints.maxWidth)
        h = h.coerceIn(constraints.minHeight, constraints.maxHeight)
        layout(w, h) {
            m.forEach { p -> p.place(alignment.align(IntSize(p.width, p.height), IntSize(w, h), layoutDirection)) }
        }
    }
}

/** Nascosto ma presente: occupa il suo posto (niente salti quando compare) e TalkBack non lo legge. */
fun Modifier.shownIf(visible: Boolean): Modifier = if (visible) this else this.alpha(0f).clearAndSetSemantics { }

/** Dove sta un testo nel suo spazio riservato: i numeri a destra (le unità restano ferme), le parole al centro. */
internal fun reserveAlignment(textAlign: TextAlign?): Alignment = when (textAlign) {
    TextAlign.End, TextAlign.Right -> Alignment.CenterEnd
    TextAlign.Center -> Alignment.Center
    else -> Alignment.CenterStart
}

/** Ogni cifra diventa «0»: la sagoma di un numero, per riservargli lo spazio («−12,3 dB» → «−00,0 dB»). */
fun digitsToZero(s: String): String = buildString(s.length) { s.forEach { append(if (it in '0'..'9') '0' else it) } }

/**
 * Le scritte più lunghe che una manopola può mostrare, da [min] a [max] (scala logaritmica con [log]): 49 valori, le cifre
 * come «0», le tre più lunghe. Servono a riservare lo spazio sotto la manopola.
 */
fun valueTemplates(min: Float, max: Float, log: Boolean, format: (Float) -> String): List<String> {
    val seen = LinkedHashSet<String>()
    for (k in 0..48) seen.add(digitsToZero(format(KnobMath.fromFraction(k / 48f, min, max, log))))
    return seen.sortedByDescending { it.length }.take(3)
}

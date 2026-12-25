@file:OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)

package org.nama2.android.ui

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import kotlin.math.ln
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max
import org.nama2.android.R
import org.nama2.android.T

/** Rosso di clip/errore (uguale in entrambe le skin). */
val ClipRed = Color(0xFFE05050)

// ------------------------------------------------------------------------------------------
// Testo
// ------------------------------------------------------------------------------------------

/**
 * Testo con le cifre a celle fisse ([DigitCells]): lo usano [NeuText] e [NeuLabel], anche per le scritte fantasma di
 * [Reserve], così lo spazio riservato è misurato esattamente come il testo che ci va dentro.
 */
@Composable
internal fun CellText(
    text: String,
    modifier: Modifier,
    color: Color,
    style: TextStyle,
    maxLines: Int,
    minLines: Int,
    textAlign: TextAlign?,
    softWrap: Boolean,
) {
    val cells = LocalDigitCells.current?.cells(text, style)
    if (cells == null) {
        Text(
            text, modifier = modifier, color = color, style = style, textAlign = textAlign, softWrap = softWrap,
            maxLines = maxLines, minLines = minLines, overflow = TextOverflow.Ellipsis,
        )
    } else {
        Text(
            cells, modifier = modifier, color = color, style = style, textAlign = textAlign, softWrap = softWrap,
            maxLines = maxLines, minLines = minLines, overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Etichetta piccola in maiuscolo (Big Shoulders a corpo ottico 14): solo per manopole, meter, «CPU», ON/OFF e simili.
 * I titoli hanno i loro componenti ([NeuSection], [NeuCardTitle], [NeuSubTitle]), le righe informative [NeuMeta].
 * Con [reserve] occupa sempre lo spazio della più lunga di quelle scritte ([Reserve]); [textAlign] dice dove sta il testo.
 */
@Composable
fun NeuLabel(
    text: String,
    modifier: Modifier = Modifier,
    alpha: Float = 0.82f,
    color: Color = LocalNeu.current.ink,
    textAlign: TextAlign? = null,
    reserve: List<String> = emptyList(),
) {
    val d = LocalWide.current
    val style = LocalTextStyle.current.merge(
        TextStyle(
            fontFamily = NeuFonts.condensed, fontSize = (d?.label ?: 13.5f).sp, lineHeight = (d?.labelLine ?: 16f).sp, fontWeight = FontWeight.Bold,
            letterSpacing = 0.05.em, fontFeatureSettings = TABULAR,
        )
    )
    val ink = color.copy(alpha = alpha)
    if (reserve.isEmpty()) {
        CellText(text.uppercase(), modifier, ink, style, 1, 1, textAlign, true)
        return
    }
    Reserve(
        ghosts = { reserve.forEach { CellText(it.uppercase(), Modifier.clearAndSetSemantics { }, ink, style, 1, 1, textAlign, true) } },
        modifier = modifier,
        alignment = reserveAlignment(textAlign),
    ) { CellText(text.uppercase(), Modifier, ink, style, 1, 1, textAlign, true) }
}

/**
 * Testo dell'interfaccia. Cifre tabellari sempre. Con [reserve] occupa sempre lo spazio della più grande di quelle scritte
 * (anche su più righe): un valore che cambia non sposta niente intorno. Dentro lo spazio il testo sta secondo [textAlign]
 * (o [reserveAlign]); con [grow] false lo spazio non si allarga nemmeno per un testo imprevisto più lungo.
 */
@Composable
fun NeuText(
    text: String,
    modifier: Modifier = Modifier,
    size: Int = 14,
    weight: FontWeight = FontWeight.Normal,
    alpha: Float = 1f,
    color: Color = LocalNeu.current.ink,
    maxLines: Int = Int.MAX_VALUE,
    textAlign: TextAlign? = null,
    minLines: Int = 1,
    reserve: List<String> = emptyList(),
    grow: Boolean = true,
    reserveAlign: Alignment? = null,
    softWrap: Boolean = true,
) {
    val px = LocalWide.current?.text(size) ?: size.toFloat() // in orizzontale mai sotto la misura minima del disegno
    val style = LocalTextStyle.current.merge(
        TextStyle(
            fontFamily = NeuFonts.sans, fontSize = px.sp, fontWeight = weight, lineHeight = (px * 1.35f).sp,
            fontFeatureSettings = TABULAR,
        )
    )
    val ink = color.copy(alpha = alpha)
    if (reserve.isEmpty()) {
        CellText(text, modifier, ink, style, maxLines, minLines, textAlign, softWrap)
        return
    }
    Reserve(
        ghosts = { reserve.forEach { CellText(it, Modifier.clearAndSetSemantics { }, ink, style, maxLines, minLines, textAlign, softWrap) } },
        modifier = modifier,
        alignment = reserveAlign ?: reserveAlignment(textAlign),
        grow = grow,
    ) { CellText(text, Modifier, ink, style, maxLines, minLines, textAlign, softWrap) }
}

// ------------------------------------------------------------------------------------------
// Titoli «Palco» (DECISIONI §7z30): Big Shoulders alti e stretti, in maiuscolo; i titoli di pagina e di sezione nel colore
// della skin (LocalNeu.title: oro in Classic M, alluminio in Classic F). Gerarchia: pagina › sezione › scheda › sottosezione,
// poi il testo (Atkinson Hyperlegible Next) e le etichette piccole ([NeuLabel]).
// ------------------------------------------------------------------------------------------

/** Stile di un titolo in maiuscolo: [family] Big Shoulders, corpo [size] sp, spaziatura [spacing] em. */
@Composable
private fun titleStyle(family: androidx.compose.ui.text.font.FontFamily, size: Float, lineHeight: Float, weight: FontWeight, spacing: Float): TextStyle =
    LocalTextStyle.current.merge(
        TextStyle(
            fontFamily = family, fontSize = size.sp, lineHeight = lineHeight.sp, fontWeight = weight,
            letterSpacing = spacing.em, fontFeatureSettings = TABULAR,
        )
    )

/**
 * Titolo di una pagina (nome dell'effetto, Accordatore, Libreria, Performance) e dei dialoghi: Big Shoulders Stencil, come
 * le scritte a spruzzo sui flight case. [size] 40 in verticale; più piccolo dove lo spazio è stretto.
 */
@Composable
fun NeuPageTitle(
    text: String,
    modifier: Modifier = Modifier,
    size: Int = 40,
    color: Color = LocalNeu.current.title,
    maxLines: Int = 1,
    textAlign: TextAlign? = null,
) {
    val style = titleStyle(NeuFonts.stencil, size.toFloat(), size * 1.1f, FontWeight.Black, 0.02f)
    CellText(text.uppercase(), modifier.semantics { heading() }, color, style, maxLines, 1, textAlign, true)
}

/** Titolo di un dialogo (al posto del testo Material): lo stesso stencil dei titoli di pagina, più piccolo, su più righe. */
@Composable
fun DialogTitle(text: String) {
    NeuPageTitle(text, size = 28, maxLines = 3)
}

/**
 * Titolo di una sezione della pagina («Ingresso», «Frequenza di campionamento», «Suddivisione»): grande, nel colore della
 * skin. [topGap] = aria in più sopra, così il titolo sta attaccato a quello che introduce; 0 se sta in una riga con altro.
 */
@Composable
fun NeuSection(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = LocalNeu.current.title,
    topGap: Dp = 6.dp,
    textAlign: TextAlign? = null,
    maxLines: Int = 2,
) {
    val px = LocalWide.current?.section ?: 25f
    val style = titleStyle(NeuFonts.display, px, px * 1.08f, FontWeight.ExtraBold, 0.035f)
    CellText(text.uppercase(), modifier.padding(top = topGap).semantics { heading() }, color, style, maxLines, 1, textAlign, true)
}

/** Titolo di una scheda (dentro un riquadro: «Controller MIDI», «Backup», «Modello NAM 1»): un passo sotto la sezione. */
@Composable
fun NeuCardTitle(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = LocalNeu.current.ink,
    maxLines: Int = 2,
) {
    val px = LocalWide.current?.card ?: 21f
    val style = titleStyle(NeuFonts.display, px, px * 1.1f, FontWeight.ExtraBold, 0.035f)
    CellText(text.uppercase(), modifier.semantics { heading() }, color, style, maxLines, 1, null, true)
}

/** Sottosezione dentro una scheda («Assegnazioni», «IR (cabinet)», «Formato»). */
@Composable
fun NeuSubTitle(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = LocalNeu.current.secondary,
    maxLines: Int = 2,
) {
    val px = LocalWide.current?.sub ?: 16f
    val style = titleStyle(NeuFonts.heading, px, px * 1.13f, FontWeight.Bold, 0.06f)
    CellText(text.uppercase(), modifier.padding(top = 2.dp).semantics { heading() }, color, style, maxLines, 1, null, true)
}

/** Riga informativa sotto un nome («Preset 1 di 3», «MP3 · 44,1 kHz · stereo»): testo normale, non un'etichetta. */
@Composable
fun NeuMeta(
    text: String,
    modifier: Modifier = Modifier,
    alpha: Float = 0.75f,
    color: Color = LocalNeu.current.ink,
    maxLines: Int = 1,
    textAlign: TextAlign? = null,
    reserve: List<String> = emptyList(),
) {
    NeuText(
        text, modifier, size = 13, weight = FontWeight.Medium, alpha = alpha, color = color, maxLines = maxLines,
        textAlign = textAlign, reserve = reserve,
    )
}

/** Nome di un pedale o di un modello nei riquadri della Board e della Live (Big Shoulders a corpo ottico 36). */
@Composable
fun NeuTileName(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = LocalNeu.current.ink,
    alpha: Float = 1f,
    size: Int = 19,
) {
    val style = titleStyle(NeuFonts.heading, size.toFloat(), size + 1f, FontWeight.ExtraBold, 0.04f)
    CellText(text.uppercase(), modifier, color.copy(alpha = alpha), style, 1, 1, null, true)
}

/**
 * Nome del suono o della scena in primo piano (preset globale, scena): Big Shoulders come i titoli, ma con le minuscole
 * del nome scelto da chi suona. Con [reserve] occupa sempre lo spazio della più grande di quelle scritte.
 */
@Composable
fun NeuName(
    text: String,
    modifier: Modifier = Modifier,
    size: Int = 20,
    color: Color = LocalNeu.current.title,
    maxLines: Int = 1,
    textAlign: TextAlign? = null,
    reserve: List<String> = emptyList(),
    lineHeight: Float = size * 1.15f,
) {
    val style = titleStyle(NeuFonts.heading, size.toFloat(), lineHeight, FontWeight.ExtraBold, 0.02f)
    if (reserve.isEmpty()) {
        CellText(text, modifier, color, style, maxLines, 1, textAlign, true)
        return
    }
    Reserve(
        ghosts = { reserve.forEach { CellText(it, Modifier.clearAndSetSemantics { }, color, style, maxLines, 1, textAlign, true) } },
        modifier = modifier,
        alignment = reserveAlignment(textAlign),
    ) { CellText(text, Modifier, color, style, maxLines, 1, textAlign, true) }
}

/**
 * Stato del motore sotto la barra in alto, su una striscia di nastro (come le etichette sul palco), con la spia: accesa =
 * motore in funzione. Fermo: «MOTORE FERMO» in maiuscolo; in funzione i dati (kHz, ms) restano com'è giusto scriverli.
 */
@Composable
fun NeuStatus(text: String, running: Boolean, modifier: Modifier = Modifier) {
    val t = LocalNeu.current
    val style = titleStyle(NeuFonts.condensed, 14f, 16f, FontWeight.ExtraBold, if (running) 0.04f else 0.08f)
    Row(
        modifier
            .height(24.dp)
            .background(t.tape, RoundedCornerShape(2.dp))
            .padding(start = 7.dp, end = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Led(running, size = 10.dp)
        CellText(if (running) text else text.uppercase(), Modifier, t.tapeInk, style, 1, 1, null, false)
    }
}

/** Stile della scritta della voce di navigazione scelta (anche per misurare se ci sta accanto all'icona). */
fun navLabelStyle(): TextStyle = TextStyle(
    fontFamily = NeuFonts.condensed, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.06.em,
)

// ------------------------------------------------------------------------------------------
// LED, interruttori, pulsanti, chip
// ------------------------------------------------------------------------------------------

@Composable
fun Led(on: Boolean, modifier: Modifier = Modifier, size: Dp = 8.dp) {
    val t = LocalNeu.current
    Canvas(modifier.size(size)) {
        val r = this.size.minDimension / 2f
        // spia schiacciata a zero dal contenitore: niente da disegnare (RadialGradient vuole un raggio > 0, §7z49)
        if (r <= 0f) return@Canvas
        if (t.skin.classic) {
            // gioiello: anello cromato, anello nero, cupola a sfera (rossa se accesa)
            val core = r * 0.68f
            val hi = Offset(center.x - core * 0.3f, center.y - core * 0.35f)
            drawCircle(Color(0xFF8D8F8C), r)
            drawCircle(Color(0xFF0C0A07), r * 0.86f)
            if (on) {
                drawIntoCanvas { c ->
                    c.nativeCanvas.glowCircle(center.x, center.y, core, t.flash.toArgb(), t.glow.toArgb(), 10.dp.toPx() * 0.8f)
                }
                drawCircle(Brush.radialGradient(listOf(Color(0xFFFFC2B6), t.flash, Color(0xFF7E1610)), hi, core * 1.5f), core)
            } else {
                drawCircle(Brush.radialGradient(listOf(Color(0xFF6A3B36), t.led, Color(0xFF1C0B09)), hi, core * 1.5f), core)
            }
        } else if (on) {
            drawIntoCanvas { c ->
                c.nativeCanvas.glowCircle(center.x, center.y, r, t.flash.toArgb(), t.glow.toArgb(), 14.dp.toPx() * 0.8f)
            }
        } else {
            drawCircle(t.led, r)
        }
    }
}

/** Interruttore neumorfico: binario incavato, pomello in rilievo che diventa verde se acceso. */
@Composable
fun NeuSwitch(checked: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    if (LocalWide.current != null) {
        WSwitch(checked, null, onChange, modifier, enabled)
        return
    }
    val t = LocalNeu.current
    val thumbX by animateDpAsState(if (checked) 24.dp else 0.dp, label = "switch")
    Box(
        modifier
            .alpha(if (enabled) 1f else 0.4f)
            .size(width = 54.dp, height = 30.dp)
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onChange)
            .background(t.bg, RoundedCornerShape(15.dp))
            .neuSunken(15.dp, small = true)
            .padding(3.dp),
    ) {
        Box(
            Modifier
                .offset(x = thumbX)
                .size(24.dp)
                .neuSurface(12.dp, small = true, pad = !checked, color = if (checked) t.primary else null)
                .background(
                    if (checked) Brush.linearGradient(listOf(t.flash, t.primary))
                    else Brush.linearGradient(listOf(t.padTop, t.padBottom)),
                    CircleShape,
                ),
        )
    }
}

/**
 * Intestazione di una scheda a scomparsa (Studio: Loop, Metronomo, Video): toccando il nome si apre o si chiude, con la
 * solita freccia ▾/▴ a destra. [summary] = riga sotto il nome (es. il tempo a scheda chiusa); [trailing] (interruttore o
 * chip) resta fuori dal tocco e sempre a portata di mano. [foldable] false = niente da aprire: niente freccia né tocco.
 */
@Composable
fun NeuFoldHeader(
    title: String,
    open: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    summary: String? = null,
    summaryColor: Color? = null,
    foldable: Boolean = true,
    trailing: @Composable () -> Unit = {},
) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            Modifier
                .weight(1f)
                .then(
                    if (foldable) Modifier
                        .clickable(role = Role.Button, onClickLabel = T.s(if (open) R.string.close else R.string.open)) { onToggle() }
                        .semantics { stateDescription = T.s(if (open) R.string.fold_expanded else R.string.fold_collapsed) }
                    else Modifier
                )
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.weight(1f)) {
                NeuCardTitle(title, maxLines = 1)
                if (summary != null) {
                    NeuText(summary, size = 14, weight = FontWeight.Medium, maxLines = 1, color = summaryColor ?: LocalNeu.current.ink)
                }
            }
            if (foldable) NeuText(if (open) "▴" else "▾", size = 16, alpha = 0.6f)
        }
        trailing()
    }
}

@Composable
fun NeuSwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier, caption: String? = null) {
    if (LocalWide.current != null) {
        WSwitchRow(label, checked, onChange, modifier, info = caption)
        return
    }
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            NeuText(label, size = 14, weight = FontWeight.Medium)
            if (caption != null) NeuText(caption, size = 12, alpha = 0.6f)
        }
        NeuSwitch(checked, onChange)
    }
}

/**
 * Pulsante pillola in rilievo. [primary] = testo verde (azione principale). Con [reserve] (le altre scritte che il pulsante
 * può avere, es. «Caricamento…») resta largo come la più lunga: cambiando scritta non sposta i pulsanti accanto.
 */
@Composable
fun NeuButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    primary: Boolean = false,
    height: Dp = 44.dp,
    reserve: List<String> = emptyList(),
    textSize: Int = 14,
    hPadding: Dp = 20.dp,
) {
    LocalWide.current?.let { d ->
        // in orizzontale le misure del disegno: 44 è il pulsante normale, i più bassi diventano quelli piccoli
        WBtn(
            text, onClick, modifier, primary, enabled = enabled, height = if (height >= 44.dp) height.coerceAtLeast(d.btnH) else d.miniH,
            hPad = hPadding.coerceAtMost(d.btnPad), size = if (height >= 44.dp) d.btnText else d.miniText, reserve = reserve,
        )
        return
    }
    val t = LocalNeu.current
    Box(
        modifier
            .alpha(if (enabled) 1f else 0.45f)
            .height(height)
            .neuSurface(height / 2, small = true, pad = true, border = true)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = hPadding),
        contentAlignment = Alignment.Center,
    ) {
        NeuText(
            text, size = textSize, weight = FontWeight.Bold, color = if (primary) t.primary else t.ink, maxLines = 1,
            reserve = reserve, reserveAlign = Alignment.Center,
        )
    }
}

/**
 * Scritta di un chip: la scelta passa in semigrassetto, ma lo spazio è sempre quello del semigrassetto (e delle scritte di
 * [reserve]): scegliere un chip, anche dal MIDI o con una scena, non cambia la sua larghezza e non sposta quelli accanto.
 */
@Composable
private fun ChipText(text: String, selected: Boolean, size: Int, color: Color, reserve: List<String>) {
    Reserve(
        ghosts = {
            (reserve + text).distinct().forEach {
                NeuText(it, Modifier.clearAndSetSemantics { }, size = size, weight = FontWeight.SemiBold, maxLines = 1)
            }
        },
        alignment = Alignment.Center,
    ) {
        NeuText(text, size = size, weight = if (selected) FontWeight.SemiBold else FontWeight.Medium, color = color, maxLines = 1)
    }
}

/** Chip di scelta: selezionato = incavato con testo verde; altrimenti in rilievo. [reserve]: le altre scritte che può avere. */
@Composable
fun NeuChip(
    text: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, reserve: List<String> = emptyList(),
    sidePadding: Dp = 14.dp,
) {
    if (LocalWide.current != null) {
        WChip(text, selected, onClick, modifier, hPad = sidePadding.coerceAtMost(wd.chipPad), reserve = reserve)
        return
    }
    val t = LocalNeu.current
    val shape = RoundedCornerShape(18.dp)
    Box(
        modifier
            .height(36.dp)
            .then(
                if (selected) Modifier.background(t.bg, shape).neuSunken(18.dp, small = true)
                else Modifier.neuSurface(18.dp, small = true, pad = true, border = true)
            )
            .clickable(role = Role.RadioButton, onClick = onClick)
            .semantics { stateDescription = T.s(if (selected) R.string.selected else R.string.not_selected) }
            .padding(horizontal = sidePadding),
        contentAlignment = Alignment.Center,
    ) {
        ChipText(text, selected, 13, if (selected) t.primary else t.ink, reserve)
    }
}

/** Selettore piccolo a chip bassi (es. lunghezza della IR), scorrevole se lo spazio non basta. */
@Composable
fun NeuMiniChoice(options: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    if (LocalWide.current != null) {
        WMinis(options, selected, onSelect, modifier.horizontalScroll(rememberScrollState()).padding(2.dp))
        return
    }
    val t = LocalNeu.current
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier.horizontalScroll(rememberScrollState()).padding(vertical = 2.dp, horizontal = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        options.forEachIndexed { i, label ->
            val sel = i == selected
            Box(
                Modifier
                    .height(28.dp)
                    .then(
                        if (sel) Modifier.background(t.bg, shape).neuSunken(12.dp, small = true)
                        else Modifier.neuSurface(12.dp, small = true, pad = true, border = true)
                    )
                    .clickable(role = Role.RadioButton) { onSelect(i) }
                    .semantics { stateDescription = T.s(if (sel) R.string.selected else R.string.not_selected) }
                    .padding(horizontal = 9.dp),
                contentAlignment = Alignment.Center,
            ) {
                ChipText(label, sel, 11, if (sel) t.primary else t.ink, emptyList())
            }
        }
    }
}

/** Riga scorrevole di chip per un parametro discreto. */
@Composable
fun NeuChoiceRow(options: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    val wide = LocalWide.current != null
    Row(
        modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = if (wide) 2.dp else 4.dp, horizontal = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(if (wide) 8.dp else 10.dp),
    ) {
        options.forEachIndexed { i, label -> NeuChip(label, selected == i, { onSelect(i) }) }
    }
}

// ------------------------------------------------------------------------------------------
// Pannelli, tile
// ------------------------------------------------------------------------------------------

/** Pannello in rilievo (barre, schede). */
@Composable
fun NeuPanel(modifier: Modifier = Modifier, radius: Dp = 26.dp, content: @Composable BoxScope.() -> Unit) {
    Box(modifier.neuSurface(LocalWide.current?.let { radius.coerceAtMost(it.panelR) } ?: radius), content = content)
}

/** Pannello incassato (aree secondarie: curva, descrizioni). */
@Composable
fun NeuWell(modifier: Modifier = Modifier, radius: Dp = 22.dp, content: @Composable BoxScope.() -> Unit) {
    val t = LocalNeu.current
    Box(modifier.background(t.surfaceVar, RoundedCornerShape(LocalWide.current?.let { radius.coerceAtMost(it.wellR) } ?: radius)), content = content)
}

/**
 * Pannello metallico delle skin classiche (oro con filetto crema / alluminio spazzolato): il testo
 * dentro usa l'inchiostro scuro del pannello. Nelle altre skin è un normale [NeuPanel].
 */
@Composable
fun SkinPlate(modifier: Modifier = Modifier, radius: Dp = 26.dp, content: @Composable BoxScope.() -> Unit) {
    val t = LocalNeu.current
    if (!t.skin.classic) {
        NeuPanel(modifier, radius, content)
        return
    }
    val r = if (t.skin == Skin.CLASSIC_M) 8.dp else 6.dp
    val shape = RoundedCornerShape(r)
    Box(
        modifier
            .neuRaised(r, small = true, fill = t.plateMid)
            .background(Brush.verticalGradient(listOf(t.plateTop, t.plateMid, t.plateBottom)), shape)
            .border(1.5.dp, t.pipe, shape),
    ) {
        CompositionLocalProvider(LocalNeu provides t.copy(ink = t.plateInk, primary = t.plateInk, title = t.plateInk)) { content() }
    }
}

/** Smalto e testo di ogni pedale nelle skin classiche (stessi colori dei disegni). */
@Suppress("UNUSED_PARAMETER")
internal fun enamel(skin: Skin, name: String): Pair<Color, Color> {
    val n = name.lowercase()
    val kind = when {
        n.startsWith("gate") -> 0
        n.startsWith("comp") -> 1
        n.startsWith("boost") -> 2
        n.startsWith("drive") -> 3
        n.startsWith("nam param") -> 5   // NAM parametrico (pedale): stesso smalto di prima, non quello degli ampli
        n.startsWith("nam") -> 4
        n.startsWith("eq") -> 5
        n.startsWith("chorus") -> 6
        n.startsWith("phaser") -> 7
        n.startsWith("tremolo") -> 10
        n.startsWith("wah") -> 11
        n.startsWith("pitch") -> 12
        n.startsWith("rotary") -> 13
        n.startsWith("delay") -> 8
        n.startsWith("reverb") || n.startsWith("riverb") -> 9
        else -> 5
    }
    val dark = Color(0xFF15110A)
    val light = Color(0xFFF3ECD8)
    // Stessa tavolozza in Classic M e Classic F ([skin] non cambia i colori).
    return when (kind) {
        0 -> Color(0xFF6F7275) to light   // gate: grigio
        1 -> Color(0xFFE07B1A) to dark    // compressore: arancione
        2 -> Color(0xFF9A2F27) to light   // boost: rosso
        3 -> Color(0xFF2F7D33) to light   // drive: verde
        // NAM: oro in Classic M; in Classic F alluminio spazzolato, come la targa in alto
        4 -> if (skin == Skin.CLASSIC_F) Color(0xFFBCBFBD) to Color(0xFF0E0E0F) else Color(0xFFCAA24F) to dark
        6 -> Color(0xFF2A9D8F) to dark    // chorus: turchese
        7 -> Color(0xFF6B3F9E) to light   // phaser: viola
        8 -> Color(0xFFF2E8CC) to dark    // delay: bianco crema
        9 -> Color(0xFF7DB4DA) to dark    // riverbero: azzurro
        10 -> Color(0xFF8C5A2B) to light  // tremolo: marrone (tweed)
        11 -> Color(0xFFC9302C) to light  // wah: rosso cromato
        12 -> Color(0xFF2B5FA8) to light  // pitch/octaver: blu
        13 -> Color(0xFF4E3424) to light  // rotary: noce scuro, come il mobile di un Leslie
        else -> Color(0xFFB9B6AB) to dark // EQ e altri: grigio chiaro
    }
}

/** Corpo smaltato di un pedale/tile nelle skin classiche; [on] spento = smalto spento. */
@Composable
internal fun Modifier.enamelBody(name: String, on: Boolean): Modifier {
    val t = LocalNeu.current
    val (base, _) = enamel(t.skin, name)
    val body = if (on) base else lerp(base, Color.Black, 0.28f)
    val r = if (t.skin == Skin.CLASSIC_M) 12.dp else 8.dp
    val shape = RoundedCornerShape(r)
    // gli amp di Classic F hanno gli stessi toni della targa in alto (plateTop/Mid/Bottom)
    val plate = t.skin == Skin.CLASSIC_F && name.lowercase().startsWith("nam")
    val shades = if (plate) listOf(t.plateTop, t.plateMid, t.plateBottom).map { if (on) it else lerp(it, Color.Black, 0.28f) }
    else listOf(lerp(body, Color.White, 0.14f), body, lerp(body, Color.Black, 0.18f))
    return this
        .neuRaised(r, small = !on, fill = body)
        .background(Brush.verticalGradient(shades), shape)
        .border(1.5.dp, Color.Black, shape)
}

// ------------------------------------------------------------------------------------------
// Meter
// ------------------------------------------------------------------------------------------

/** Barra incavata con riempimento sfumato. [fraction] 0..1. [color] sostituisce lo sfumato; [marker] = tacca del picco massimo (0..1). */
@Composable
fun NeuBar(
    fraction: Float, modifier: Modifier = Modifier, height: Dp = 10.dp, clip: Boolean = false,
    color: Color? = null, marker: Float? = null,
) {
    val t = LocalNeu.current
    Box(
        modifier
            .height(height)
            .background(t.bg, RoundedCornerShape(50))
            .neuSunken(height / 2, small = true)
            .padding(2.dp),
    ) {
        Box(
            Modifier
                .fillMaxHeight()
                .fillMaxWidth(fraction.coerceIn(0f, 1f))
                .background(
                    if (clip) Brush.horizontalGradient(listOf(ClipRed, ClipRed))
                    else if (color != null) Brush.horizontalGradient(listOf(color, color))
                    else Brush.horizontalGradient(listOf(t.primary, t.flash)),
                    RoundedCornerShape(50),
                ),
        )
        if (marker != null && marker > 0.01f) {
            Box(Modifier.fillMaxHeight().fillMaxWidth(marker.coerceIn(0f, 1f))) {
                Box(Modifier.align(Alignment.CenterEnd).width(2.dp).fillMaxHeight().background(t.ink.copy(alpha = 0.85f)))
            }
        }
    }
}

/** Meter di picco IN/OUT con valore in dB (scala -60..0 dB). */
@Composable
fun NeuMeter(label: String, peak: Float, running: Boolean, modifier: Modifier = Modifier, barHeight: Dp = 10.dp) {
    val db = 20f * log10(max(peak, 1e-6f))
    val frac = if (running) ((db + 60f) / 60f).coerceIn(0f, 1f) else 0f
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        NeuLabel(label, Modifier.width(30.dp))
        NeuBar(frac, Modifier.weight(1f), barHeight, clip = peak >= 0.98f)
        NeuText(
            if (running && peak > 1e-5f) "%.0f dB".format(db) else "−∞",
            Modifier.width(46.dp), size = 12, textAlign = TextAlign.End, maxLines = 1,
        )
    }
}

// ------------------------------------------------------------------------------------------
// Manopola
// ------------------------------------------------------------------------------------------

/**
 * Manopola neumorfica: anello incavato con arco del valore (270°), pomello in rilievo con tacca.
 * Si regola trascinando in verticale; doppio tocco = valore predefinito.
 * L'accessibilità espone il valore e supporta le azioni di regolazione dei servizi (TalkBack).
 */
@Composable
fun NeuKnob(
    label: String,
    valueText: String,
    fraction: Float,
    onFraction: (Float) -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 84.dp,
    enabled: Boolean = true,
    onReset: (() -> Unit)? = null,
    showText: Boolean = true,
    /** Le scritte più lunghe che [valueText] può avere ([valueTemplates]): la manopola resta larga uguale mentre gira. */
    valueReserve: List<String> = emptyList(),
) {
    val t = LocalNeu.current
    val fracRef by rememberUpdatedState(fraction)
    val onFracRef by rememberUpdatedState(onFraction)
    val resetRef by rememberUpdatedState(onReset)
    val f = fraction.coerceIn(0f, 1f)
    // nel pannello colorato (§7z55) a pedale spento la manopola resta piena ma a luce bassa; la trasparenza resta per quelle
    // escluse una per una a pedale acceso, e fuori dal pannello
    val panel = LocalKnobPanel.current
    val low = !enabled && panel == false
    fun lit(c: Color) = if (low) lowLight(c) else c

    Column(
        modifier.alpha(if (enabled || low) 1f else if (panel == true) 0.45f else 0.4f),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(LocalWide.current?.of(1.dp, 2.dp, 0.dp) ?: 4.dp),
    ) {
        Box(
            Modifier
                .size(size)
                .semantics {
                    contentDescription = label
                    stateDescription = valueText
                    // con l'intervallo TalkBack la tratta come un cursore: scorrimento su/giù per regolarla (20 passi)
                    progressBarRangeInfo = ProgressBarRangeInfo(f, 0f..1f, steps = 19)
                    if (enabled) setProgress { target -> onFracRef(target.coerceIn(0f, 1f)); true }
                }
                .pointerInput(enabled) {
                    if (!enabled) return@pointerInput
                    var acc = 0f
                    val travel = 190.dp.toPx() // corsa per l'intera scala
                    detectVerticalDragGestures(
                        onDragStart = { acc = fracRef },
                        onVerticalDrag = { change, dy ->
                            change.consume()
                            acc = (acc - dy / travel).coerceIn(0f, 1f)
                            onFracRef(acc)
                        },
                    )
                }
                .pointerInput(enabled) {
                    if (!enabled) return@pointerInput
                    detectTapGestures(onDoubleTap = { resetRef?.invoke() })
                },
            contentAlignment = Alignment.Center,
        ) {
            if (t.skin.classic) {
                // scala 0-10, pomello scuro con indice e cappuccio metallico
                val m = t.skin == Skin.CLASSIC_M
                Canvas(Modifier.fillMaxSize()) {
                    val s = this.size.minDimension
                    if (s <= 0f) return@Canvas // manopola schiacciata a zero: niente pomello a raggio 0 (vedi Led, §7z49)
                    val c = center
                    val rOuter = s / 2f - 1.dp.toPx()
                    for (i in 0..10) {
                        val a = Math.toRadians((-135.0 + 27.0 * i) - 90.0)
                        val len = if (i % 5 == 0) 7.dp.toPx() else 5.dp.toPx()
                        drawLine(
                            t.ink.copy(alpha = if (panel == null) 0.85f else if (low) 0.5f else 0.9f),
                            Offset(c.x + (rOuter - len) * Math.cos(a).toFloat(), c.y + (rOuter - len) * Math.sin(a).toFloat()),
                            Offset(c.x + rOuter * Math.cos(a).toFloat(), c.y + rOuter * Math.sin(a).toFloat()),
                            strokeWidth = 1.7.dp.toPx(), cap = StrokeCap.Round,
                        )
                    }
                    val body = s * 0.30f
                    drawCircle(Color.Black, body + 2.dp.toPx())
                    drawCircle(
                        Brush.radialGradient(
                            listOf(if (m) Color(0xFF54493B) else Color(0xFF4C4E4E), if (m) Color(0xFF1D1913) else Color(0xFF1B1C1C), Color(0xFF080808)).map { lit(it) },
                            Offset(c.x - body * 0.3f, c.y - body * 0.4f), body * 1.7f,
                        ),
                        body,
                    )
                    rotate(degrees = -135f + 270f * f, pivot = c) {
                        drawRoundRect(
                            lit(if (m) Color(0xFFF3ECD8) else Color.White),
                            topLeft = Offset(c.x - 1.5.dp.toPx(), c.y - body + 3.dp.toPx()),
                            size = Size(3.dp.toPx(), body * 0.5f),
                            cornerRadius = CornerRadiusOf(1.5.dp.toPx()),
                        )
                    }
                    val metal = if (m) listOf(Color(0xFFECD08A), Color(0xFFA98233), Color(0xFFECD08A), Color(0xFFA98233), Color(0xFFECD08A))
                    else listOf(Color(0xFFFAFAFA), Color(0xFF8A8D8B), Color(0xFFFAFAFA), Color(0xFF8A8D8B), Color(0xFFFAFAFA))
                    drawCircle(Brush.sweepGradient(metal.map { lit(it) }, c), s * 0.14f)
                    drawCircle(Color.Black.copy(alpha = 0.35f), s * 0.14f, style = Stroke(1.dp.toPx()))
                }
            } else {
            // anello incavato con traccia e arco del valore
            Box(Modifier.fillMaxSize().background(t.bg, CircleShape).neuSunken(size / 2))
            Canvas(Modifier.fillMaxSize()) {
                val stroke = this.size.minDimension * 0.1f
                val d = this.size.minDimension - stroke
                val tl = Offset(stroke / 2f, stroke / 2f)
                drawArc(t.led, 135f, 270f, false, tl, Size(d, d), style = Stroke(stroke, cap = StrokeCap.Butt))
                if (f > 0.002f) drawArc(t.primary, 135f, 270f * f, false, tl, Size(d, d), style = Stroke(stroke, cap = StrokeCap.Butt))
            }
            // pomello
            Box(Modifier.size(size * 0.8f).neuSurface(size, small = true, pad = true, border = true)) {
                Canvas(Modifier.fillMaxSize()) {
                    val s = this.size.minDimension / 80f // la tacca è disegnata per un pomello da 80
                    rotate(degrees = -135f + 270f * f, pivot = center) {
                        drawRoundRect(
                            t.primary,
                            topLeft = Offset(center.x - 2f * s, 8f * s),
                            size = Size(4f * s, 15f * s),
                            cornerRadius = CornerRadiusOf(2f * s),
                        )
                    }
                }
            }
            }
        }
        val d = LocalWide.current
        if (showText && d != null) {
            WText(
                valueText, d.knobValue, weight = FontWeight.SemiBold, line = d.knobValueLine, align = TextAlign.Center, reserve = valueReserve,
            )
            WLabel(label, size = d.knobLabel, line = d.knobLabelLine, spacing = if (d.small) 0.03f else 0.05f)
        } else if (showText) {
            // valore nello spazio della scritta più lunga: la colonna non si allarga e le manopole accanto non si spostano
            NeuText(
                valueText, size = 15, weight = if (panel == null) FontWeight.Medium else FontWeight.SemiBold, maxLines = 1,
                textAlign = TextAlign.Center, reserve = valueReserve,
            )
            NeuLabel(label, alpha = if (panel == null) 0.82f else 1f)
        }
    }
}

@Suppress("FunctionName")
private fun CornerRadiusOf(r: Float) = CornerRadius(r, r)

/** Mappa valore↔frazione: lineare, oppure logaritmica per intervalli molto ampi (tempi, frequenze). */
object KnobMath {
    fun useLog(min: Float, max: Float) = min > 0f && max / min >= 20f

    fun toFraction(v: Float, min: Float, max: Float, log: Boolean): Float =
        if (log) ((ln(v.coerceIn(min, max)) - ln(min)) / (ln(max) - ln(min)))
        else (v - min) / (max - min)

    fun fromFraction(f: Float, min: Float, max: Float, log: Boolean): Float =
        if (log) exp(ln(min) + f * (ln(max) - ln(min))) else min + f * (max - min)
}

/** Etichetta corta per le manopole, ricavata dall'etichetta estesa dello slider. */
fun knobLabel(label: String): String = when (label) {
    T.s(R.string.input_gain) -> T.s(R.string.input)
    T.s(R.string.mid_frequency) -> T.s(R.string.mid_freq)
    T.s(R.string.high_damping) -> T.s(R.string.damp)
    T.s(R.string.repeat_tone) -> T.s(R.string.tone)
    else -> label.substringBefore(" (").trim()
}

/** Manopola collegata a un parametro del motore. */
@Composable
fun ParamKnob(
    host: PlayerHost,
    spec: org.nama2.android.SliderSpec,
    modifier: Modifier = Modifier,
    size: Dp = 84.dp,
    enabled: Boolean = true,
    onUserChange: () -> Unit = {},
    onDoubleTap: (() -> Unit)? = null, // al posto del ritorno al valore predefinito
) {
    val v = host.params[spec.id]
    val log = KnobMath.useLog(spec.min, spec.max)
    // le scritte che la manopola può mostrare (si rifanno se cambia il parametro, la lingua o il formato)
    val reserve = remember(spec.id, spec.label, spec.min, spec.max, spec.format(spec.min), spec.format(spec.max)) {
        valueTemplates(spec.min, spec.max, log, spec.format)
    }
    NeuKnob(
        label = knobLabel(spec.label),
        valueText = spec.format(v),
        valueReserve = reserve,
        fraction = KnobMath.toFraction(v, spec.min, spec.max, log),
        onFraction = { f ->
            host.setParam(spec.id, KnobMath.fromFraction(f, spec.min, spec.max, log))
            onUserChange()
        },
        modifier = modifier,
        size = size,
        enabled = enabled,
        onReset = onDoubleTap?.let { f -> { f(); onUserChange() } } ?: {
            host.setParam(spec.id, org.nama2.android.Param.DEFAULTS[spec.id])
            onUserChange()
        },
    )
}

// ------------------------------------------------------------------------------------------
// Icone (disegnate, senza dipendenze) e navigazione
// ------------------------------------------------------------------------------------------

enum class NavKind {
    RIG, SCENE, EDIT, MIDI, TRASH, PLUS, CHECK, CHEVRON_UP, SNAPSHOT, AMP, FX, PLAYER, STUDIO, AUDIO, POWER, PLAY, PAUSE, LOOP, TUNER, CLOSE, REC,
    STOP, RESTART, MORE, CHEVRON_DOWN, PREV, NEXT, MUTED, SEARCH, TAG, SWAP, DOTS, VIDEO
}

/** Rosso della registrazione (uguale in tutte le skin: è un segnale, non un colore del tema). */
val RecRed = Color(0xFFE5484D)

/** Icone su griglia 24x24, tratto 2, stesse forme del design. */
@Composable
fun NavIcon(kind: NavKind, modifier: Modifier = Modifier, color: Color = LocalNeu.current.ink) {
    Canvas(modifier.size(22.dp)) {
        val s = size.minDimension / 24f
        val st = Stroke(2f * s, cap = StrokeCap.Round)
        fun line(x1: Float, y1: Float, x2: Float, y2: Float) =
            drawLine(color, Offset(x1 * s, y1 * s), Offset(x2 * s, y2 * s), 2f * s, StrokeCap.Round)
        when (kind) {
            NavKind.RIG -> {
                for ((x, y) in listOf(3f to 3f, 13.5f to 3f, 3f to 13.5f, 13.5f to 13.5f)) {
                    drawRoundRect(color, Offset(x * s, y * s), Size(7.5f * s, 7.5f * s), CornerRadius(2f * s, 2f * s), st)
                }
            }
            NavKind.AMP -> {
                drawRoundRect(color, Offset(3f * s, 5f * s), Size(18f * s, 14f * s), CornerRadius(3f * s, 3f * s), st)
                drawCircle(color, 3f * s, Offset(9f * s, 12f * s), style = st)
                line(15f, 10f, 18f, 10f); line(15f, 14f, 18f, 14f)
            }
            NavKind.FX -> {
                for ((x, cy) in listOf(6f to 9f, 12f to 15f, 18f to 7f)) {
                    line(x, 4f, x, 20f)
                    drawCircle(color, 2.2f * s, Offset(x * s, cy * s))
                }
            }
            NavKind.AUDIO -> {
                // altoparlante con due onde
                val sp = androidx.compose.ui.graphics.Path().apply {
                    moveTo(4f * s, 9.5f * s); lineTo(8f * s, 9.5f * s); lineTo(13.5f * s, 5f * s)
                    lineTo(13.5f * s, 19f * s); lineTo(8f * s, 14.5f * s); lineTo(4f * s, 14.5f * s); close()
                }
                drawPath(sp, color, style = Stroke(2f * s, cap = StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round))
                drawArc(color, -50f, 100f, false, Offset(12f * s, 8f * s), Size(8f * s, 8f * s), style = st)
                drawArc(color, -55f, 110f, false, Offset(8f * s, 4f * s), Size(16f * s, 16f * s), style = st)
            }
            NavKind.STUDIO -> {
                // forma d'onda con pallino di registrazione
                for ((x, h) in listOf(3f to 4f, 7f to 10f, 11f to 16f, 15f to 8f)) line(x, 12f - h / 2f, x, 12f + h / 2f)
                drawCircle(RecRed.copy(alpha = color.alpha), 3.4f * s, Offset(19f * s, 18f * s))
            }
            NavKind.PLAYER -> {
                // forma d'onda stilizzata
                for ((x, h) in listOf(4f to 4f, 8f to 10f, 12f to 16f, 16f to 8f, 20f to 5f)) line(x, 12f - h / 2f, x, 12f + h / 2f)
            }
            NavKind.PLAY -> {
                val p = androidx.compose.ui.graphics.Path().apply {
                    moveTo(7f * s, 4.5f * s); lineTo(19f * s, 12f * s); lineTo(7f * s, 19.5f * s); close()
                }
                drawPath(p, color)
            }
            NavKind.PAUSE -> {
                drawRoundRect(color, Offset(6f * s, 5f * s), Size(4.2f * s, 14f * s), CornerRadius(1.2f * s, 1.2f * s))
                drawRoundRect(color, Offset(13.8f * s, 5f * s), Size(4.2f * s, 14f * s), CornerRadius(1.2f * s, 1.2f * s))
            }
            NavKind.LOOP -> {
                drawArc(color, 200f, 250f, false, Offset(4f * s, 4f * s), Size(16f * s, 16f * s), style = st)
                line(18.5f, 4.5f, 19.6f, 9.2f); line(19.6f, 9.2f, 15f, 9.8f)
            }
            NavKind.TUNER -> {
                // diapason: due rebbi uniti da un arco, gambo
                line(8f, 3f, 8f, 11f); line(16f, 3f, 16f, 11f)
                drawArc(color, 0f, 180f, false, Offset(8f * s, 7f * s), Size(8f * s, 8f * s), style = st)
                line(12f, 15f, 12f, 21f)
            }
            NavKind.CLOSE -> { line(6f, 6f, 18f, 18f); line(18f, 6f, 6f, 18f) }
            NavKind.REC -> {
                // anello + punto rosso (il punto resta rosso anche nella barra di navigazione)
                drawCircle(color, 9f * s, Offset(12f * s, 12f * s), style = st)
                drawCircle(RecRed.copy(alpha = color.alpha), 5f * s, Offset(12f * s, 12f * s))
            }
            NavKind.STOP -> drawRoundRect(RecRed.copy(alpha = color.alpha), Offset(6f * s, 6f * s), Size(12f * s, 12f * s), CornerRadius(2f * s, 2f * s))
            NavKind.RESTART -> drawRoundRect(color, Offset(6f * s, 6f * s), Size(12f * s, 12f * s), CornerRadius(2f * s, 2f * s))
            NavKind.MORE -> for (y in listOf(5f, 12f, 19f)) drawCircle(color, 2.1f * s, Offset(12f * s, y * s))
            NavKind.POWER -> {
                line(12f, 3f, 12f, 11f)
                // arco di 270° da in alto a sinistra a in alto a destra passando dal basso
                drawArc(color, 224.5f, -270f, false, Offset(4f * s, 4.41f * s), Size(16f * s, 16f * s), style = st)
            }
            NavKind.SCENE -> {
                // due riquadri sovrapposti: le scene come istantanee della pedalboard
                drawRoundRect(color, Offset(7.5f * s, 3f * s), Size(13.5f * s, 13.5f * s), CornerRadius(2.5f * s, 2.5f * s), st)
                drawRoundRect(color, Offset(3f * s, 7.5f * s), Size(13.5f * s, 13.5f * s), CornerRadius(2.5f * s, 2.5f * s), st)
            }
            // matita e presa MIDI: gli stessi simboli dell'app di finger drumming
            NavKind.EDIT -> {
                drawLine(color, Offset(5.3f * s, 18.7f * s), Offset(17.8f * s, 6.2f * s), 4.5f * s, StrokeCap.Round)
                line(4.3f, 21.6f, 12f, 21.6f)
            }
            NavKind.MIDI -> {
                drawCircle(color, 9.6f * s, Offset(12f * s, 12f * s), style = st)
                for (k in 0..4) {
                    val a = Math.PI * (1.0 + k / 4.0)
                    drawCircle(color, 1.1f * s, Offset((12f + kotlin.math.cos(a).toFloat() * 5.3f) * s, (12f + kotlin.math.sin(a).toFloat() * 5.3f + 1f) * s))
                }
            }
            NavKind.TRASH -> {
                line(4f, 6.5f, 20f, 6.5f)
                line(9.5f, 3.5f, 14.5f, 3.5f)
                drawRoundRect(color, Offset(6f * s, 6.5f * s), Size(12f * s, 14f * s), CornerRadius(2f * s, 2f * s), st)
                line(10f, 10.5f, 10f, 16.5f); line(14f, 10.5f, 14f, 16.5f)
            }
            NavKind.PLUS -> { line(12f, 5f, 12f, 19f); line(5f, 12f, 19f, 12f) }
            NavKind.CHECK -> { line(4.5f, 12.5f, 9.5f, 17.5f); line(9.5f, 17.5f, 19.5f, 6.5f) }
            NavKind.CHEVRON_UP -> { line(5.3f, 15f, 12f, 8.5f); line(12f, 8.5f, 18.7f, 15f) }
            NavKind.CHEVRON_DOWN -> { line(5.3f, 9f, 12f, 15.5f); line(12f, 15.5f, 18.7f, 9f) }
            NavKind.PREV, NavKind.NEXT -> {
                // triangolo pieno: preset o suono precedente e successivo
                val back = kind == NavKind.PREV
                val p = androidx.compose.ui.graphics.Path().apply {
                    moveTo((if (back) 18f else 6f) * s, 3.4f * s); lineTo((if (back) 18f else 6f) * s, 20.6f * s)
                    lineTo((if (back) 4f else 20f) * s, 12f * s); close()
                }
                drawPath(p, color)
            }
            NavKind.MUTED -> {
                val sp = androidx.compose.ui.graphics.Path().apply {
                    moveTo(4f * s, 9.5f * s); lineTo(8f * s, 9.5f * s); lineTo(13.5f * s, 5f * s)
                    lineTo(13.5f * s, 19f * s); lineTo(8f * s, 14.5f * s); lineTo(4f * s, 14.5f * s); close()
                }
                drawPath(sp, color, style = Stroke(2f * s, cap = StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round))
                line(17f, 9.5f, 22f, 14.5f); line(22f, 9.5f, 17f, 14.5f)
            }
            NavKind.SEARCH -> { drawCircle(color, 6.5f * s, Offset(10.5f * s, 10.5f * s), style = st); line(15.5f, 15.5f, 21f, 21f) }
            NavKind.TAG -> {
                val p = androidx.compose.ui.graphics.Path().apply {
                    moveTo(3.5f * s, 4.5f * s); lineTo(3.5f * s, 11.7f * s); lineTo(12.8f * s, 21f * s); lineTo(20.5f * s, 13.3f * s)
                    lineTo(11.2f * s, 4f * s); close()
                }
                drawPath(p, color, style = Stroke(2f * s, cap = StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round))
                drawCircle(color, 1.4f * s, Offset(8f * s, 9f * s))
            }
            NavKind.SWAP -> {
                line(3f, 8f, 19f, 8f); line(15.5f, 4.5f, 19f, 8f); line(19f, 8f, 15.5f, 11.5f)
                line(21f, 16f, 5f, 16f); line(8.5f, 12.5f, 5f, 16f); line(5f, 16f, 8.5f, 19.5f)
            }
            NavKind.DOTS -> for (x in listOf(5f, 12f, 19f)) drawCircle(color, 2.1f * s, Offset(x * s, 12f * s))
            NavKind.VIDEO -> {
                drawRoundRect(color, Offset(2.5f * s, 6f * s), Size(12.5f * s, 12f * s), CornerRadius(2.5f * s, 2.5f * s), st)
                line(15f, 10.8f, 21.2f, 7.2f); line(21.2f, 7.2f, 21.2f, 16.8f); line(21.2f, 16.8f, 15f, 13.2f)
            }
            NavKind.SNAPSHOT -> { // macchina fotografica
                drawRoundRect(color, Offset(3f * s, 7f * s), Size(18f * s, 12.5f * s), CornerRadius(2.5f * s, 2.5f * s), st)
                line(8.5f, 7f, 10f, 4.5f); line(10f, 4.5f, 14f, 4.5f); line(14f, 4.5f, 15.5f, 7f)
                drawCircle(color, 3.4f * s, Offset(12f * s, 13.2f * s), style = st)
            }
        }
    }
}

/** Voce di navigazione: attiva = pillola verde con alone; inattiva = icona attenuata. */
@Composable
fun NavItem(
    kind: NavKind,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    showLabel: Boolean,
) {
    val t = LocalNeu.current
    val shape = RoundedCornerShape(24.dp)
    Row(
        modifier
            .then(
                if (selected) Modifier.background(t.primaryNav, shape).border(1.dp, t.primary.copy(alpha = 0.25f), shape)
                else Modifier
            )
            .clickable(role = Role.Tab, onClick = onClick)
            .semantics { contentDescription = label; stateDescription = if (selected) T.s(R.string.selected) else "" }
            .padding(horizontal = if (selected && showLabel) 16.dp else 0.dp)
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
    ) {
        NavIcon(kind, color = if (selected) t.primary else t.ink.copy(alpha = 0.6f))
        if (selected && showLabel) Text(label.uppercase(), color = t.ink, style = navLabelStyle(), maxLines = 1, softWrap = false)
    }
}


/**
 * Slider neumorfico: binario incavato con riempimento, cursore in rilievo.
 * Durante il trascinamento chiama [onPreview]; al rilascio [onCommit] (es. un solo salto audio).
 */
@Composable
fun NeuSlider(
    fraction: Float,
    onPreview: (Float) -> Unit,
    onCommit: (Float) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    description: String = "",
    valueText: String = "",
) {
    val t = LocalNeu.current
    val d = LocalWide.current
    val knob = d?.of(26.dp, 32.dp) ?: 26.dp
    val f = fraction.coerceIn(0f, 1f)
    val onPreviewRef by rememberUpdatedState(onPreview)
    val onCommitRef by rememberUpdatedState(onCommit)
    androidx.compose.foundation.layout.BoxWithConstraints(
        modifier
            .alpha(if (enabled) 1f else 0.45f)
            .height(d?.of(38.dp, 44.dp) ?: 36.dp)
            .semantics {
                contentDescription = description
                stateDescription = valueText
                progressBarRangeInfo = ProgressBarRangeInfo(f, 0f..1f, steps = 19)
                if (enabled) setProgress { v -> onCommitRef(v.coerceIn(0f, 1f)); true }
            }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                var last = 0f
                detectHorizontalDragGestures(
                    onDragStart = { o -> last = (o.x / size.width).coerceIn(0f, 1f); onPreviewRef(last) },
                    onDragEnd = { onCommitRef(last) },
                    onDragCancel = { onCommitRef(last) },
                    onHorizontalDrag = { c, _ -> c.consume(); last = (c.position.x / size.width).coerceIn(0f, 1f); onPreviewRef(last) },
                )
            }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                detectTapGestures(onTap = { o -> onCommitRef((o.x / size.width).coerceIn(0f, 1f)) })
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        val w = maxWidth
        NeuBar(f, Modifier.fillMaxWidth(), height = 12.dp)
        Box(
            Modifier
                .offset(x = (w - knob) * f)
                .size(knob)
                .neuSurface(knob / 2, small = true, pad = true, border = true),
            contentAlignment = Alignment.Center,
        ) { Box(Modifier.size(if (d == null) 8.dp else knob * 0.36f).background(t.primary, CircleShape)) }
    }
}

/** Pulsante tondo con icona (trasporto). */
@Composable
fun NeuIconButton(
    kind: NavKind,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 56.dp,
    description: String,
    active: Boolean = false,
    enabled: Boolean = true,
) {
    val t = LocalNeu.current
    Box(
        modifier
            .alpha(if (enabled) 1f else 0.45f)
            .size(size)
            .then(
                if (active) Modifier.background(t.bg, CircleShape).neuSunken(size / 2)
                else Modifier.neuSurface(size / 2, small = true, pad = true, border = true)
            )
            .clickable(enabled = enabled, role = Role.Button, onClickLabel = description, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        NavIcon(kind, Modifier.size(size * 0.42f), color = if (active) t.primary else t.ink)
    }
}

package org.nama2.android.ui

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import org.nama2.android.R
import org.nama2.android.T
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.isActive

/*
 * Interfaccia in orizzontale (DECISIONI §7z56): misure e mattoni comuni. I disegni sono tre, telefono 780×360, tablet piccolo
 * 960×600 e tablet 1280×800: [WideFit] sceglie quello giusto e lo ingrandisce in proporzione allo schermo vero, così le
 * pagine si scrivono con i numeri del disegno. Il verticale non passa da qui.
 */

/** Il disegno di partenza. */
enum class WideForm { PHONE, SMALL, TABLET }

/** Disegno e ingrandimento per una finestra di [w]×[h] dp. */
class WideFit(val form: WideForm, val scale: Float) {
    companion object {
        fun of(w: Float, h: Float): WideFit {
            fun fit(bw: Float, bh: Float) = min(w / bw, h / bh)
            val tablet = fit(1280f, 800f)
            val small = fit(960f, 600f)
            return when {
                tablet >= 0.84f -> WideFit(WideForm.TABLET, tablet)
                h >= 480f && small >= 0.75f -> WideFit(WideForm.SMALL, small)
                else -> WideFit(WideForm.PHONE, fit(780f, 360f).coerceAtLeast(0.4f))
            }
        }
    }
}

/** Le misure di un disegno, in dp e sp del disegno. */
@Immutable
class WideDims(val form: WideForm) {
    val phone: Boolean get() = form == WideForm.PHONE
    val small: Boolean get() = form == WideForm.SMALL

    /** Il valore di questo formato: telefono, tablet, tablet piccolo (come il tablet se non detto). */
    fun <T> of(phone: T, tablet: T, small: T = tablet): T = when (form) {
        WideForm.PHONE -> phone
        WideForm.SMALL -> small
        WideForm.TABLET -> tablet
    }

    /** Il corpo di un testo scritto per il verticale: mai sotto 13 sul telefono e 15 sul tablet. */
    fun text(size: Int): Float = when (form) {
        WideForm.PHONE -> if (size <= 14) max(13f, size + 1f) else size.toFloat()
        WideForm.SMALL -> max(15f, size * 1.13f)
        WideForm.TABLET -> max(15f, size * 1.2f)
    }

    // testi: corpo e altezza della riga
    val base = of(15f, 17f, 16f)
    val label = of(14f, 17f, 15f)
    val labelLine = of(16f, 20f, 17f)
    val section = of(23f, 30f)
    val card = of(20f, 26f)
    val sub = of(16f, 20f, 18f)
    val title = of(31f, 48f, 38f)
    val meta = of(14f, 16f)
    val metaLine = of(17f, 21f)
    val knobValue = of(15f, 19f, 16f)
    val knobValueLine = of(17f, 25f, 18f)
    val knobLabel = of(13f, 17f, 15f)
    val knobLabelLine = of(15f, 20f, 17f)

    // comandi: altezza, corpo, aria ai lati
    val btnH = of(40.dp, 48.dp, 44.dp)
    val btnText = of(15f, 17f, 16f)
    val btnPad = of(14.dp, 20.dp, 18.dp)
    val chipH = of(40.dp, 46.dp, 44.dp)
    val chipText = of(15f, 17f, 16f)
    val chipPad = of(13.dp, 17.dp, 14.dp)
    val miniH = of(36.dp, 44.dp, 42.dp)
    val miniText = of(14f, 16f, 15.5f)
    val miniPad = of(10.dp, 13.dp, 10.dp)
    val switchW = of(54.dp, 66.dp, 60.dp)
    val switchH = of(32.dp, 38.dp, 36.dp)
    val info = of(36.dp, 40.dp)
    val roundBtn = of(40.dp, 44.dp)

    // riquadri e distanze
    val panelR = of(16.dp, 22.dp)
    val wellR = of(12.dp, 16.dp)
    val trackR = of(12.dp, 14.dp)
    val gap = of(8.dp, 14.dp, 10.dp)
    val sideW = of(80.dp, 104.dp, 92.dp)
    val plateH = of(48.dp, 60.dp, 52.dp)
}

private val PhoneDims = WideDims(WideForm.PHONE)

/** Le misure dell'interfaccia orizzontale; null in verticale (i componenti restano come sono sempre stati). */
val LocalWide = staticCompositionLocalOf<WideDims?> { null }

/** I colori della pagina: dentro la targa e i pedali, che cambiano inchiostro, i menu a tendina tornano a questi. */
internal val LocalPageNeu = staticCompositionLocalOf<NeuTokens?> { null }

/** Le misure del formato in uso, dentro una pagina orizzontale. */
internal val wd: WideDims
    @Composable @ReadOnlyComposable get() = LocalWide.current ?: PhoneDims

/**
 * Radice orizzontale: sceglie il disegno per la finestra (senza contare la tastiera) e lo ingrandisce cambiando la densità.
 * Il carattere di sistema ingrandito vale fino al 110 %: i testi sono già grandi e crescono con lo schermo.
 */
@Composable
internal fun WideRoot(content: @Composable () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val base = LocalDensity.current
        val fit = WideFit.of(maxWidth.value, maxHeight.value)
        val dims = remember(fit.form) { WideDims(fit.form) }
        val density = Density(base.density * fit.scale, base.fontScale.coerceIn(0.85f, 1.1f))
        val t = LocalNeu.current.let { if (it.skin == Skin.CLASSIC_M) it.copy(edge = Color(0xFF4A4232)) else it }
        CompositionLocalProvider(
            LocalDensity provides density,
            LocalWide provides dims,
            LocalNeu provides t,
            LocalPageNeu provides t,
            content = content,
        )
    }
}

// ------------------------------------------------------------------------------------------
// Colori dei disegni che i token non hanno
// ------------------------------------------------------------------------------------------

/** Inchiostro attenuato, ma pieno (senza trasparenza): righe informative e voci non scelte. */
internal val NeuTokens.ink2: Color
    get() = when (skin) {
        Skin.CLASSIC_M -> Color(0xFFC9BEA2)
        Skin.CLASSIC_F -> Color(0xFFC2C5C3)
        else -> ink.copy(alpha = 0.75f)
    }

/** Fondo quasi nero dei binari (schede, catena, onda). */
internal val NeuTokens.track: Color
    get() = when (skin) {
        Skin.CLASSIC_M -> Color(0xFF0D0B08)
        Skin.CLASSIC_F -> Color(0xFF050506)
        else -> bg
    }

/** Velo della voce scelta, e il suo filetto. */
internal val NeuTokens.wash: Color get() = primary.copy(alpha = if (skin == Skin.CLASSIC_F) 0.13f else 0.15f)
internal val NeuTokens.washEdge: Color get() = primary.copy(alpha = 0.45f)

/** Filo che divide due parti di un riquadro. */
internal val NeuTokens.hair: Color get() = ink.copy(alpha = 0.16f)

/** Verde «intonata» dell'accordatore (uguale in tutte le skin). */
internal val TuneGreen = Color(0xFF5FD36B)

// ------------------------------------------------------------------------------------------
// Testi
// ------------------------------------------------------------------------------------------

/** Testo con corpo e riga del disegno. Con [reserve] occupa sempre lo spazio della più grande di quelle scritte. */
@Composable
internal fun WText(
    text: String,
    size: Float,
    modifier: Modifier = Modifier,
    weight: FontWeight = FontWeight.Normal,
    color: Color = LocalNeu.current.ink,
    line: Float = size * 1.3f,
    maxLines: Int = 1,
    align: TextAlign? = null,
    reserve: List<String> = emptyList(),
    family: FontFamily = NeuFonts.sans,
    spacing: Float = 0f,
    softWrap: Boolean = maxLines > 1,
) {
    val style = wStyle(size, line, weight, family, spacing)
    if (reserve.isEmpty()) {
        CellText(text, modifier, color, style, maxLines, 1, align, softWrap)
        return
    }
    Reserve(
        ghosts = { reserve.forEach { CellText(it, Modifier.clearAndSetSemantics { }, color, style, maxLines, 1, align, softWrap) } },
        modifier = modifier,
        alignment = reserveAlignment(align),
    ) { CellText(text, Modifier, color, style, maxLines, 1, align, softWrap) }
}

@Composable
internal fun wStyle(size: Float, line: Float, weight: FontWeight, family: FontFamily = NeuFonts.sans, spacing: Float = 0f): TextStyle =
    LocalTextStyle.current.merge(
        TextStyle(
            fontFamily = family, fontSize = size.sp, lineHeight = line.sp, fontWeight = weight, letterSpacing = spacing.em,
            fontFeatureSettings = TABULAR,
        )
    )

/** Etichetta piccola in maiuscolo (manopole, meter, CPU). */
@Composable
internal fun WLabel(
    text: String,
    modifier: Modifier = Modifier,
    size: Float = wd.label,
    line: Float = size * 1.17f,
    color: Color = LocalNeu.current.ink,
    align: TextAlign? = null,
    reserve: List<String> = emptyList(),
    spacing: Float = 0.05f,
    maxLines: Int = 1,
) = WText(
    text.uppercase(), size, modifier, FontWeight.Bold, color, line, maxLines, align, reserve.map { it.uppercase() },
    NeuFonts.condensed, spacing,
)

/** Titolo di sezione, nel colore della skin. */
@Composable
internal fun WSection(text: String, modifier: Modifier = Modifier, size: Float = wd.section, color: Color = LocalNeu.current.title) =
    WText(text.uppercase(), size, modifier.semantics { heading() }, FontWeight.ExtraBold, color, size * 1.1f, family = NeuFonts.display, spacing = 0.035f)

/** Titolo di un riquadro. */
@Composable
internal fun WCard(
    text: String, modifier: Modifier = Modifier, size: Float = wd.card, color: Color = LocalNeu.current.ink, maxLines: Int = 1,
) = WText(text.uppercase(), size, modifier.semantics { heading() }, FontWeight.ExtraBold, color, size * 1.12f, maxLines, family = NeuFonts.display, spacing = 0.035f)

/** Sottotitolo dentro un riquadro. */
@Composable
internal fun WSub(
    text: String, modifier: Modifier = Modifier, size: Float = wd.sub, color: Color = LocalNeu.current.secondary, align: TextAlign? = null,
) = WText(text.uppercase(), size, modifier.semantics { heading() }, FontWeight.Bold, color, size * 1.16f, align = align, family = NeuFonts.heading, spacing = 0.05f)

/** Titolo di pagina, a mascherina. */
@Composable
internal fun WTitle(text: String, modifier: Modifier = Modifier, size: Float = wd.title, color: Color = LocalNeu.current.title) =
    WText(text.uppercase(), size, modifier.semantics { heading() }, FontWeight.Black, color, size * 1.04f, family = NeuFonts.stencil, spacing = 0.02f)

/** Riga informativa. */
@Composable
internal fun WMeta(
    text: String, modifier: Modifier = Modifier, size: Float = wd.meta, color: Color = LocalNeu.current.ink2, maxLines: Int = 1,
    align: TextAlign? = null, reserve: List<String> = emptyList(), line: Float = size * 1.25f,
) = WText(text, size, modifier, FontWeight.Medium, color, line, maxLines, align, reserve)

/** Nome di un pedale (maiuscolo). */
@Composable
internal fun WTile(
    text: String, size: Float, modifier: Modifier = Modifier, color: Color = LocalNeu.current.ink, spacing: Float = 0.035f,
    line: Float = size * 1.08f, align: TextAlign? = null,
) = WText(text.uppercase(), size, modifier, FontWeight.ExtraBold, color, line, align = align, family = NeuFonts.heading, spacing = spacing)

/** Nome di un preset o di una scena (come l'ha scritto chi suona). */
@Composable
internal fun WName(
    text: String, size: Float, modifier: Modifier = Modifier, color: Color = LocalNeu.current.title, line: Float = size,
    maxLines: Int = 1, align: TextAlign? = null,
) = WText(text, size, modifier, FontWeight.ExtraBold, color, line, maxLines, align, family = NeuFonts.heading, spacing = 0.02f)

/** Il corpo più grande fra [min] e [max] con cui [text] sta su una riga larga [width]. */
@Composable
internal fun fitText(
    text: String, width: Dp, max: Float, min: Float, weight: FontWeight = FontWeight.ExtraBold,
    family: FontFamily = NeuFonts.heading, spacing: Float = 0.035f,
): Float {
    val measurer = rememberTextMeasurer()
    val room = with(LocalDensity.current) { width.toPx() }
    val style = wStyle(max, max, weight, family, spacing)
    return remember(text, room, max, min, weight, family) {
        val w = measurer.measure(text, style, softWrap = false, maxLines = 1).size.width
        if (w <= room || w == 0) max else (max * room / w).coerceIn(min, max)
    }
}

/** Un passo di [fitLines]: il corpo e su quante righe. */
@Immutable
internal data class TextFit(val size: Float, val lines: Int)

/**
 * Il primo dei passi [steps] con cui [text] entra intero in [width]; se non basta nessuno l'ultimo, e il testo finisce coi puntini.
 * Per i nomi dei file e dei preset, che possono essere lunghi: prima grande su una riga, poi più piccolo su due (§7z58).
 */
@Composable
internal fun fitLines(
    text: String, width: Dp, steps: List<TextFit>, weight: FontWeight = FontWeight.Bold, family: FontFamily = NeuFonts.sans, spacing: Float = 0f,
): TextFit {
    val measurer = rememberTextMeasurer()
    val digits = LocalDigitCells.current
    val room = with(LocalDensity.current) { width.roundToPx() }.coerceAtLeast(1)
    val base = wStyle(14f, 14f, weight, family, spacing)
    return remember(text, room, steps, base) {
        steps.firstOrNull { step ->
            val style = base.copy(fontSize = step.size.sp, lineHeight = (step.size * 1.2f).sp)
            // si misura il testo com'è disegnato, con le cifre a celle fisse ([CellText])
            val shown = digits?.cells(text, style) ?: AnnotatedString(text)
            measurer.measure(shown, style, constraints = Constraints(maxWidth = room)).lineCount <= step.lines
        } ?: steps.last()
    }
}

// ------------------------------------------------------------------------------------------
// Riquadri
// ------------------------------------------------------------------------------------------

@Composable
internal fun Modifier.wPanel(radius: Dp = wd.panelR): Modifier = neuSurface(radius)

@Composable
internal fun Modifier.wWell(radius: Dp = wd.wellR): Modifier = background(LocalNeu.current.surfaceVar, RoundedCornerShape(radius))

@Composable
internal fun Modifier.wTrack(radius: Dp = wd.trackR): Modifier =
    background(LocalNeu.current.track, RoundedCornerShape(radius)).neuSunken(radius, small = true)

/** Dentro un pannello di metallo o smaltato: i comandi scuri (pulsanti, interruttori, scelte) tornano ai colori della pagina. */
@Composable
internal fun PageInk(content: @Composable () -> Unit) {
    val page = LocalPageNeu.current
    if (page == null) content() else CompositionLocalProvider(LocalNeu provides page, content = content)
}

/** Filo orizzontale. */
@Composable
internal fun WHair(modifier: Modifier = Modifier) = Box(modifier.fillMaxWidth().height(1.dp).background(LocalNeu.current.hair))

/** Sfuma il lato dove un elenco continua: a destra e a sinistra, o sotto e sopra con [vertical]. */
internal fun Modifier.fadeScroll(state: ScrollableState, vertical: Boolean = false, size: Dp = 22.dp): Modifier =
    graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
        drawContent()
        val e = size.toPx()
        val len = if (vertical) this.size.height else this.size.width
        if (e <= 0f || len <= e * 2) return@drawWithContent
        val on = Color.Black
        if (state.canScrollForward) {
            if (vertical) drawRect(Brush.verticalGradient(listOf(on, Color.Transparent), len - e, len), Offset(0f, len - e), Size(this.size.width, e), blendMode = BlendMode.DstIn)
            else drawRect(Brush.horizontalGradient(listOf(on, Color.Transparent), len - e, len), Offset(len - e, 0f), Size(e, this.size.height), blendMode = BlendMode.DstIn)
        }
        if (state.canScrollBackward) {
            if (vertical) drawRect(Brush.verticalGradient(listOf(Color.Transparent, on), 0f, e), Offset.Zero, Size(this.size.width, e), blendMode = BlendMode.DstIn)
            else drawRect(Brush.horizontalGradient(listOf(Color.Transparent, on), 0f, e), Offset.Zero, Size(e, this.size.height), blendMode = BlendMode.DstIn)
        }
    }

/** Colonna che scorre, sfumata dove continua. */
@Composable
internal fun WScroll(
    modifier: Modifier = Modifier,
    gap: Dp = 0.dp,
    padding: PaddingValues = PaddingValues(0.dp),
    state: ScrollState = rememberScrollState(),
    align: Alignment.Horizontal = Alignment.Start,
    fade: Dp = 22.dp,
    content: @Composable ColumnScope.() -> Unit,
) = Column(
    modifier.fadeScroll(state, vertical = true, size = fade).verticalScroll(state).padding(padding),
    verticalArrangement = Arrangement.spacedBy(gap), horizontalAlignment = align, content = content,
)

/** Riga che scorre di lato, sfumata dove continua. */
@Composable
internal fun WScrollRow(
    modifier: Modifier = Modifier,
    gap: Dp = 8.dp,
    padding: PaddingValues = PaddingValues(horizontal = 2.dp, vertical = 2.dp),
    state: ScrollState = rememberScrollState(),
    content: @Composable RowScope.() -> Unit,
) = Row(
    modifier.fadeScroll(state).horizontalScroll(state).padding(padding),
    horizontalArrangement = Arrangement.spacedBy(gap), verticalAlignment = Alignment.CenterVertically, content = content,
)

// ------------------------------------------------------------------------------------------
// Comandi
// ------------------------------------------------------------------------------------------

/** Fondo di un comando: in rilievo, oppure incavato col filetto del colore principale se è scelto. */
@Composable
internal fun Modifier.wKey(selected: Boolean, radius: Dp): Modifier {
    val t = LocalNeu.current
    val shape = RoundedCornerShape(radius)
    return if (selected) background(t.bg, shape).neuSunken(radius, small = true).border(1.dp, t.washEdge, shape)
    else neuSurface(radius, small = true, pad = true, border = true)
}

/** Comando a pillola con dentro quello che serve (scritte, spie, frecce). */
@Composable
internal fun WPill(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = wd.chipH,
    radius: Dp = height / 2,
    hPad: Dp = wd.chipPad,
    selected: Boolean = false,
    enabled: Boolean = true,
    description: String? = null,
    state: String? = null,
    role: Role = Role.Button,
    gap: Dp = 8.dp,
    fill: Color? = null,
    stroke: Color? = null,
    strokeWidth: Dp = 2.dp,
    content: @Composable RowScope.() -> Unit,
) {
    val shape = RoundedCornerShape(radius)
    Row(
        modifier
            .alpha(if (enabled) 1f else 0.45f)
            .height(height)
            .then(
                if (fill != null) Modifier.background(fill, shape).then(if (stroke != null) Modifier.border(strokeWidth, stroke, shape) else Modifier)
                else Modifier.wKey(selected, radius)
            )
            .clip(shape)
            .clickable(enabled = enabled, role = role, onClickLabel = description, onClick = onClick)
            .semantics {
                if (description != null) contentDescription = description
                if (state != null) stateDescription = state
            }
            .padding(horizontal = hPad),
        horizontalArrangement = Arrangement.spacedBy(gap, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

/** Scritta di un comando: scelto va in grassetto, ma lo spazio è sempre quello del grassetto e delle scritte di [reserve]. */
@Composable
internal fun WKeyText(
    text: String, size: Float, selected: Boolean = false, color: Color = LocalNeu.current.ink, weight: FontWeight = FontWeight.SemiBold,
    reserve: List<String> = emptyList(),
) = Reserve(
    ghosts = {
        (reserve + text).distinct().forEach { WText(it, size, Modifier.clearAndSetSemantics { }, FontWeight.Bold, align = TextAlign.Center) }
    },
    alignment = Alignment.Center,
) { WText(text, size, weight = if (selected) FontWeight.Bold else weight, color = color, align = TextAlign.Center) }

/** Pulsante. [primary] = scritta nel colore principale. */
@Composable
internal fun WBtn(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    selected: Boolean = false,
    enabled: Boolean = true,
    height: Dp = wd.btnH,
    hPad: Dp = wd.btnPad,
    size: Float = wd.btnText,
    color: Color? = null,
    description: String? = null,
    reserve: List<String> = emptyList(),
) {
    val t = LocalNeu.current
    WPill(onClick, modifier, height, hPad = hPad, selected = selected, enabled = enabled, description = description) {
        WKeyText(text, size, true, color ?: if (primary || selected) t.primary else t.ink, reserve = reserve)
    }
}

/** Pulsante piccolo («Originale», «Salva»), alto come le scelte piccole. */
@Composable
internal fun WSmall(
    text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, primary: Boolean = false, description: String? = null,
    hPad: Dp = wd.miniPad, height: Dp = wd.miniH, size: Float = wd.miniText,
) = WBtn(text, onClick, modifier, primary, enabled = enabled, height = height, hPad = hPad, size = size, description = description)

/** Scelta (una fra tante, o acceso/spento da sola). */
@Composable
internal fun WChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = wd.chipH,
    hPad: Dp = wd.chipPad,
    size: Float = wd.chipText,
    enabled: Boolean = true,
    description: String? = null,
    reserve: List<String> = emptyList(),
) {
    val t = LocalNeu.current
    WPill(
        onClick, modifier, height, hPad = hPad, selected = selected, enabled = enabled, description = description,
        state = T.s(if (selected) R.string.chip_selected else R.string.not_selected), role = Role.RadioButton,
    ) { WKeyText(text, size, selected, if (selected) t.primary else t.ink, reserve = reserve) }
}

/** Scelta piccola. */
@Composable
internal fun WMini(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = wd.miniH,
    hPad: Dp = wd.miniPad,
    size: Float = wd.miniText,
    enabled: Boolean = true,
    description: String? = null,
    reserve: List<String> = emptyList(),
) = WChip(text, selected, onClick, modifier, height, hPad, size, enabled, description, reserve)

/** Riga di scelte piccole tutte larghe uguali ([width]) o quanto la scritta. */
@Composable
internal fun WMinis(
    options: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier, width: Dp? = null, gap: Dp = 5.dp,
    hPad: Dp = wd.miniPad, height: Dp = wd.miniH, size: Float = wd.miniText, fill: Boolean = false,
) = Row(modifier, horizontalArrangement = Arrangement.spacedBy(gap), verticalAlignment = Alignment.CenterVertically) {
    options.forEachIndexed { i, s ->
        WMini(
            s, i == selected, { onSelect(i) }, if (fill) Modifier.weight(1f) else if (width != null) Modifier.width(width) else Modifier,
            height, if (fill || width != null) 0.dp else hPad, size,
        )
    }
}

/** Pulsante tondo con un'icona. */
@Composable
internal fun WRound(
    kind: NavKind,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = wd.roundBtn,
    icon: Dp = size * 0.45f,
    active: Boolean = false,
    enabled: Boolean = true,
    color: Color? = null,
    radius: Dp = size / 2,
) {
    val t = LocalNeu.current
    val shape = RoundedCornerShape(radius)
    Box(
        modifier
            .alpha(if (enabled) 1f else 0.45f)
            .size(size)
            .wKey(active, radius)
            .clip(shape)
            .clickable(enabled = enabled, role = Role.Button, onClickLabel = description, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) { NavIcon(kind, Modifier.size(icon), color ?: if (active) t.primary else t.ink) }
}

/** Interruttore. */
@Composable
internal fun WSwitch(checked: Boolean, description: String?, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val t = LocalNeu.current
    val w = wd.switchW
    val h = wd.switchH
    val thumb = h - 6.dp
    val x by animateDpAsState(if (checked) w - thumb - 6.dp else 0.dp, label = "wswitch")
    Box(
        modifier
            .alpha(if (enabled) 1f else 0.45f)
            .size(w, h)
            .toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onChange)
            .then(if (description == null) Modifier else Modifier.semantics { contentDescription = description })
            .background(t.bg, RoundedCornerShape(h / 2))
            .neuSunken(h / 2, small = true)
            .border(1.dp, t.edge, RoundedCornerShape(h / 2))
            .padding(3.dp),
    ) {
        Box(
            Modifier.offset(x = x).size(thumb).background(
                Brush.linearGradient(if (checked) listOf(t.flash, t.primary) else listOf(Color(0xFF8A8272), Color(0xFF57503F))), CircleShape,
            ),
        )
    }
}

/** Scritta e interruttore, con la «i» in mezzo se c'è una spiegazione lunga. */
@Composable
internal fun WSwitchRow(
    text: String, checked: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier, info: String? = null,
    size: Float = wd.of(16f, 17f, 16f), enabled: Boolean = true,
) = Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    WText(text, size, Modifier.weight(1f), FontWeight.Medium, line = size * 1.2f, maxLines = 2)
    if (info != null) WInfo(text, info)
    WSwitch(checked, text, onChange, enabled = enabled)
}

/** «i»: apre la spiegazione lunga. */
@Composable
internal fun WInfo(title: String, text: String, modifier: Modifier = Modifier) {
    val t = LocalNeu.current
    var open by remember { mutableStateOf(false) }
    Box(
        modifier
            .size(wd.info)
            .border(1.5.dp, t.ink2, CircleShape)
            .clip(CircleShape)
            .clickable(role = Role.Button) { open = true }
            .semantics { contentDescription = T.s(R.string.info_0, title) },
        contentAlignment = Alignment.Center,
    ) { WText("i", wd.of(16f, 18f), weight = FontWeight.Bold) }
    if (open) AlertDialog(
        onDismissRequest = { open = false },
        title = { DialogTitle(title) },
        text = { Text(text, Modifier.verticalScroll(rememberScrollState())) },
        confirmButton = { TextButton(onClick = { open = false }) { Text(T.s(R.string.close)) } },
    )
}

/** Una voce di [WTabs]: nome e, accanto, una scritta piccola. Con [wrap] la scritta lunga va su due righe invece di finire coi puntini. */
internal class WTab(val name: String, val small: String = "", val weight: Float = 1f, val wrap: Boolean = false)

/** Schede: binario incavato, la scelta è una targhetta di metallo. */
@Composable
internal fun WTabs(
    tabs: List<WTab>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier, height: Dp = 42.dp, size: Float = 19f,
    spacing: Float = 0.04f, smallReserve: List<String> = emptyList(),
) = Row(
    modifier.height(height).wTrack(12.dp).padding(3.dp), horizontalArrangement = Arrangement.spacedBy(4.dp),
) {
    tabs.forEachIndexed { i, tab ->
        WTabKey(tab, i == selected, { onSelect(i) }, Modifier.weight(tab.weight).fillMaxHeight(), size, spacing, smallReserve = smallReserve)
    }
}

/**
 * Scelta fra poche voci corte, sullo stesso binario delle schede: si vede subito qual è quella scelta anche sopra un pannello di
 * metallo (§7z58). [weights] = larghezze relative; con [stacked] le voci stanno una sopra l'altra, alte [height] ognuna.
 */
@Composable
internal fun WSegments(
    options: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier, height: Dp = wd.miniH,
    size: Float = wd.of(16f, 20f, 18f), weights: List<Float> = emptyList(), stacked: Boolean = false,
) {
    val item: @Composable (Int, String, Modifier) -> Unit = { i, s, m ->
        WTabKey(WTab(s), i == selected, { onSelect(i) }, m, size, 0f, role = Role.RadioButton, pad = 0.dp)
    }
    if (stacked) Column(modifier.wTrack(12.dp).padding(3.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        options.forEachIndexed { i, s -> item(i, s, Modifier.fillMaxWidth().height(height)) }
    } else Row(modifier.height(height).wTrack(12.dp).padding(3.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        options.forEachIndexed { i, s -> item(i, s, Modifier.weight(weights.getOrElse(i) { 1f }).fillMaxHeight()) }
    }
}

/** Una targhetta del binario: di metallo quella scelta. */
@Composable
private fun WTabKey(
    tab: WTab, selected: Boolean, onClick: () -> Unit, modifier: Modifier, size: Float, spacing: Float, role: Role = Role.Tab, pad: Dp = 5.dp,
    smallReserve: List<String> = emptyList(),
) {
    val t = LocalNeu.current
    val shape = RoundedCornerShape(9.dp)
    Row(
        modifier
            .then(if (selected) Modifier.wMetal(shape) else Modifier)
            .clip(shape)
            .selectable(selected, role = role, onClick = onClick)
            .padding(horizontal = pad),
        horizontalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val ink = if (selected && t.skin.classic) t.plateInk else t.ink
        val soft = if (selected) ink else t.ink2
        WTile(tab.name, size, color = ink, spacing = spacing)
        if (tab.small.isNotEmpty()) {
            if (tab.wrap) BoxWithConstraints(Modifier.weight(1f, fill = false)) {
                val fit = fitLines(tab.small, maxWidth, SmallSteps, FontWeight.SemiBold)
                WText(tab.small, fit.size, weight = FontWeight.SemiBold, color = soft, line = fit.size * 1.12f, maxLines = fit.lines)
            } else WText(tab.small, 14f, Modifier.weight(1f, fill = false), FontWeight.SemiBold, soft, reserve = smallReserve)
        }
    }
}

private val SmallSteps = listOf(TextFit(14f, 1), TextFit(13f, 2))

/** Metallo della targa (oro o alluminio). */
@Composable
internal fun Modifier.wMetal(shape: Shape): Modifier {
    val t = LocalNeu.current
    return background(
        if (t.skin.classic) Brush.verticalGradient(0f to t.plateTop, 0.5f to t.plateMid, 1f to t.plateBottom)
        else Brush.verticalGradient(listOf(t.padTop, t.padBottom)),
        shape,
    )
}

/** Tendina: scritta piccola, valore scelto e freccia; il tocco apre l'elenco. */
@Composable
internal fun WDrop(
    label: String,
    options: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = wd.of(38.dp, 44.dp),
    hPad: Dp = wd.of(8.dp, 13.dp),
    size: Float = wd.of(15f, 17f, 16f),
    showLabel: Boolean = true,
    spread: Boolean = false,
    enabled: Boolean = true,
) {
    val t = LocalNeu.current
    var open by remember { mutableStateOf(false) }
    val value = options.getOrNull(selected) ?: "—"
    Box(modifier) {
        WPill(
            { open = true }, if (spread) Modifier.fillMaxWidth() else Modifier, height, hPad = hPad, gap = 5.dp, enabled = enabled,
            description = "$label: $value",
        ) {
            if (showLabel) WText(label, size, weight = FontWeight.SemiBold, color = t.ink2)
            if (spread && showLabel) Spacer(Modifier.weight(1f))
            WText(
                value, size, if (spread && !showLabel) Modifier.weight(1f) else Modifier, FontWeight.Bold, if (showLabel) t.primary else t.ink,
                align = if (spread) TextAlign.Start else TextAlign.Center, reserve = if (spread) emptyList() else options,
            )
            WArrow()
        }
        val page = LocalPageNeu.current ?: t
        DropdownMenu(open, { open = false }, containerColor = page.surfaceVar) {
            options.forEachIndexed { i, s ->
                DropdownMenuItem(
                    text = { Text(s, fontWeight = if (i == selected) FontWeight.Bold else FontWeight.Normal, color = if (i == selected) page.primary else page.ink) },
                    onClick = { open = false; onSelect(i) },
                )
            }
        }
    }
}

/** Freccina delle tendine. */
@Composable
internal fun WArrow(width: Dp = 12.dp, color: Color = LocalNeu.current.ink) = Canvas(Modifier.size(width, width * 0.64f)) {
    val s = size.width / 14f
    val p = Path().apply { moveTo(2f * s, 2f * s); lineTo(7f * s, 7f * s); lineTo(12f * s, 2f * s) }
    drawPath(p, color, style = Stroke(2.2f * s, cap = StrokeCap.Round, join = StrokeJoin.Round))
}

/** Menu a tendina aperto da un pulsante: righe di testo; [danger] = rossa e chiede conferma con un secondo tocco. */
internal class WMenuItem(val text: String, val danger: Boolean = false, val enabled: Boolean = true, val onClick: () -> Unit)

@Composable
internal fun WMenu(open: Boolean, items: List<WMenuItem>, onClose: () -> Unit) {
    val t = LocalPageNeu.current ?: LocalNeu.current
    var sure by remember(open) { mutableIntStateOf(-1) }
    DropdownMenu(open, onClose, containerColor = t.surfaceVar) {
        items.forEachIndexed { i, it ->
            DropdownMenuItem(
                text = { Text(if (it.danger && sure == i) T.s(R.string.tap_again_delete_line) else it.text, color = if (it.danger) RecRed else t.ink) },
                enabled = it.enabled,
                onClick = { if (it.danger && sure != i) sure = i else { onClose(); it.onClick() } },
            )
        }
    }
}

/** Numero grande fra due pulsanti che ripetono tenendoli premuti (più lento / più veloce, bemolle / diesis…). */
@Composable
internal fun WStepper(
    value: String,
    note: String,
    minus: String,
    plus: String,
    minusLabel: String,
    plusLabel: String,
    onMinus: () -> Unit,
    onPlus: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    btnW: Dp = wd.of(54.dp, 64.dp, 56.dp),
    btnH: Dp = wd.of(46.dp, 54.dp, 48.dp),
    size: Float = wd.of(22f, 28f, 24f),
    noteReserve: List<String> = emptyList(),
    noteLines: Int = 1,
) = Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(wd.of(6.dp, 10.dp))) {
    @Composable
    fun stepKey(text: String, label: String, onStep: () -> Unit) = Box(
        Modifier.alpha(if (enabled) 1f else 0.45f).size(btnW, btnH).wKey(false, btnH / 2).repeatPress(enabled, label, onStep),
        contentAlignment = Alignment.Center,
    ) { WText(text, wd.of(23f, 26f), weight = FontWeight.Bold) }
    stepKey(minus, minusLabel, onMinus)
    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
        WText(value, size, weight = FontWeight.Bold, line = size * 1.14f, align = TextAlign.Center)
        if (note.isNotEmpty() || noteReserve.isNotEmpty()) WMeta(note, align = TextAlign.Center, reserve = noteReserve, maxLines = noteLines)
    }
    stepKey(plus, plusLabel, onPlus)
}

/** Manopola col valore e il nome di fianco (targhe degli ampli della Live, blend). */
@Composable
internal fun WSideKnob(
    label: String, value: String, fraction: Float, onFraction: (Float) -> Unit, onReset: () -> Unit, size: Dp, valueSize: Float,
    labelSize: Float, modifier: Modifier = Modifier, enabled: Boolean = true, reserve: List<String> = emptyList(),
) = Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
    NeuKnob(label, value, fraction, onFraction, size = size, enabled = enabled, onReset = onReset, showText = false)
    Column {
        WText(value, valueSize, weight = FontWeight.Bold, line = valueSize * 1.1f, reserve = reserve)
        WLabel(label, size = labelSize, spacing = 0.02f)
    }
}

// ------------------------------------------------------------------------------------------
// Pedali
// ------------------------------------------------------------------------------------------

/** Colori di un pedale: smalto sfumato e scritte; spento = molto scurito con scritte crema. */
internal fun pedalColors(t: NeuTokens, name: String, on: Boolean): PanelColors {
    val (base, fg) = enamel(t.skin, name)
    val metal = t.skin == Skin.CLASSIC_F && name.lowercase().let { it.startsWith("nam") && !it.startsWith("nam param") }
    val dark = fg.red < 0.5f
    val ink = if (dark) Color(0xFF15110A) else Color.White
    if (on) return if (metal) PanelColors(t.plateTop, t.plateMid, t.plateBottom, t.plateInk)
    else PanelColors(mix(base, Color.White, 0.14f), base, mix(base, Color.Black, 0.18f), ink)
    val body = mix(base, Color.Black, 0.58f)
    return PanelColors(mix(body, Color.White, 0.07f), body, mix(body, Color.Black, 0.20f), Color(0xFFF7F1E0))
}

/** Raggio degli angoli di un pedale nella skin in uso. */
internal fun pedalRadius(t: NeuTokens, m: Dp = 12.dp, f: Dp = 8.dp): Dp = if (t.skin == Skin.CLASSIC_F) f else m

/** Corpo smaltato: ombra, sfumatura, bordo nero; [ring] = anello chiaro attorno al pedale scelto. */
@Composable
internal fun Modifier.wEnamel(c: PanelColors, radius: Dp, stroke: Dp = 1.5.dp, ring: Dp = 0.dp, edge: Color = Color.Black): Modifier {
    val t = LocalNeu.current
    val shape = RoundedCornerShape(radius)
    return this
        .then(
            if (ring <= 0.dp) Modifier.neuRaised(radius, small = true, fill = c.mid)
            else Modifier.drawBehind {
                // fuori dal pedale: prima uno stacco nel colore del fondo, poi l'anello nel colore delle scritte
                val gap = if (ring > 5.dp) 3.dp.toPx() else 2.dp.toPx()
                val out = ring.toPx()
                val r = radius.toPx()
                drawRoundRect(t.ink, Offset(-out, -out), Size(size.width + out * 2, size.height + out * 2), CornerRadius(r + out, r + out))
                drawRoundRect(t.bg, Offset(-gap, -gap), Size(size.width + gap * 2, size.height + gap * 2), CornerRadius(r + gap, r + gap))
            }
        )
        .background(Brush.verticalGradient(0f to c.top, 0.22f to c.mid, 0.55f to c.mid, 1f to c.bottom), shape)
        .border(stroke, edge, shape)
}

/** Cupola cromata. */
@Composable
internal fun WDome(size: Dp, modifier: Modifier = Modifier) = Canvas(modifier.size(size)) {
    val r = this.size.minDimension / 2f
    val inner = r - 2.dp.toPx()
    if (inner <= 0f) return@Canvas // niente sfumatura a raggio zero (§7z49)
    drawCircle(Color.Black.copy(alpha = 0.35f), r, Offset(center.x, center.y + 2.dp.toPx()))
    drawCircle(Color(0xFF1A1712), r)
    drawCircle(
        Brush.radialGradient(
            0f to Color.White, 0.28f to Color(0xFFD4D4CE), 0.62f to Color(0xFF7D7F7C), 1f to Color(0xFF3D3E3C),
            center = Offset(this.size.width * 0.38f, this.size.height * 0.30f), radius = inner * 1.55f,
        ),
        inner,
    )
}

/** Targhetta nera con la spia e ON/OFF. */
@Composable
internal fun WState(on: Boolean, height: Dp, led: Dp, size: Float, modifier: Modifier = Modifier, gap: Dp = 6.dp, start: Dp = 5.dp, end: Dp = 9.dp) = Row(
    modifier.height(height).background(Color(0xFF14110C), RoundedCornerShape(height / 2)).padding(start = start, end = end),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(gap),
) {
    Led(on, size = led)
    WLabel(if (on) "ON" else "OFF", size = size, color = Color(0xFFF3ECD8), align = TextAlign.Center, reserve = listOf("ON", "OFF"))
}

/** Un pedale grande della catena. Solo disegno: i tocchi li gestisce chi lo contiene ([DragRow]). */
@Composable
internal fun WPedal(name: String, enamelName: String, kind: String, value: String, on: Boolean, current: Boolean, modifier: Modifier, width: Dp) {
    val d = wd
    val t = LocalNeu.current
    val c = pedalColors(t, enamelName, on)
    Box(modifier.wEnamel(c, pedalRadius(t), ring = if (current) 6.dp else 0.dp)) {
        Column(
            Modifier.fillMaxSize().padding(start = 3.dp, end = 3.dp, top = 9.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            WState(
                on, d.of(24.dp, 27.dp, 24.dp), d.of(14.dp, 15.dp), d.of(14f, 16f, 15f), Modifier.padding(bottom = d.of(4.dp, 5.dp, 3.dp)),
                gap = d.of(6.dp, 7.dp), start = d.of(5.dp, 6.dp), end = d.of(9.dp, 11.dp, 9.dp),
            )
            val size = fitText(name.uppercase(), width - 6.dp, 24f, 13f)
            WTile(name, size, color = c.ink, line = 26f)
            WText(kind, d.of(14f, 15f), weight = FontWeight.SemiBold, color = c.ink, line = d.of(17f, 18f))
            WText(value, 15f, weight = FontWeight.Bold, color = c.ink, line = d.of(17f, 18f), maxLines = 2, align = TextAlign.Center, spacing = -0.01f)
        }
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(d.of(58.dp, 62.dp, 56.dp)), contentAlignment = Alignment.Center) {
            WDome(d.of(44.dp, 46.dp, 44.dp))
        }
    }
}

/** Altezza della zona della cupola: lì il tocco accende e spegne, sopra apre i controlli. */
internal val WideDims.pedalFoot: Dp get() = of(58.dp, 62.dp, 56.dp)

/** Un pedale piccolo della catena stretta in alto (controlli di un pedale sul telefono). */
@Composable
internal fun WMiniPedal(name: String, enamelName: String, on: Boolean, current: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val t = LocalNeu.current
    val c = pedalColors(t, enamelName, on)
    val r = 9.dp
    Column(
        modifier
            .size(55.dp, 46.dp)
            .wEnamel(c, r, ring = if (current) 4.5.dp else 0.dp)
            .clip(RoundedCornerShape(r))
            .clickable(role = Role.Button, onClick = onClick)
            .semantics {
                contentDescription = name
                stateDescription = T.s(if (on) R.string.on else R.string.off)
                selected = current
            },
        verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically), horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Led(on, size = 11.dp)
        val size = fitText(name.uppercase(), 51.dp, 15.5f, 9f, family = NeuFonts.condensed, spacing = 0.01f)
        WText(name.uppercase(), size, weight = FontWeight.ExtraBold, color = c.ink, line = 17f, family = NeuFonts.condensed, spacing = 0.01f)
    }
}

/** Un pedale della Live: targhetta, nome grande, cupola. Solo disegno. */
@Composable
internal fun WLivePedal(name: String, enamelName: String, on: Boolean, modifier: Modifier = Modifier) {
    val d = wd
    val t = LocalNeu.current
    val c = pedalColors(t, enamelName, on)
    BoxWithConstraints(
        modifier
            .wEnamel(c, pedalRadius(t, d.of(12.dp, 14.dp), d.of(8.dp, 10.dp)), stroke = 2.dp)
            .semantics { contentDescription = name; stateDescription = T.s(if (on) R.string.on else R.string.off) },
    ) {
        val tight = maxHeight < d.of(96.dp, 150.dp, 120.dp)
        Column(
            Modifier.fillMaxSize().padding(horizontal = d.of(2.dp, 6.dp, 3.dp), vertical = d.of(7.dp, 14.dp, 10.dp)),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.SpaceBetween,
        ) {
            WState(
                on, d.of(24.dp, 36.dp, 28.dp), d.of(14.dp, 21.dp, 16.dp), d.of(14f, 21f, 17f),
                gap = d.of(6.dp, 9.dp, 7.dp), start = d.of(5.dp, 9.dp, 6.dp), end = d.of(9.dp, 16.dp, 12.dp),
            )
            val size = fitText(name.uppercase(), this@BoxWithConstraints.maxWidth - d.of(8.dp, 20.dp, 12.dp), d.of(24f, 37f, 29f), 12f, spacing = 0.02f)
            WTile(name, size, color = c.ink, spacing = 0.02f)
            if (!tight) WDome(d.of(34.dp, 62.dp, 50.dp))
        }
    }
}

/** Targa di un ampli (metallo della skin), nella Live e nella pagina Amp; spento = molto scurito. */
@Composable
internal fun WAmpPlate(
    on: Boolean, modifier: Modifier = Modifier, hPad: Dp = wd.of(10.dp, 18.dp, 14.dp), vPad: Dp = wd.of(6.dp, 10.dp, 7.dp),
    arrangement: Arrangement.Vertical = Arrangement.SpaceBetween, content: @Composable ColumnScope.() -> Unit,
) {
    val t = LocalNeu.current
    val c = pedalColors(t, "NAM", on)
    val r = pedalRadius(t, wd.of(11.dp, 10.dp), wd.of(9.dp, 8.dp))
    CompositionLocalProvider(LocalNeu provides t.copy(ink = c.ink, primary = c.ink, title = c.ink, secondary = c.ink)) {
        Column(
            modifier.wEnamel(c, r, edge = if (on) t.pipe else Color.Black).padding(horizontal = hPad, vertical = vPad),
            verticalArrangement = arrangement, content = content,
        )
    }
}

// ------------------------------------------------------------------------------------------
// Fila di riquadri che si spostano
// ------------------------------------------------------------------------------------------

/**
 * Fila di riquadri larghi uguali che si spostano di lato: tenuto premuto un riquadro si solleva e segue il dito, gli altri gli
 * fanno posto; al rilascio [onMove] dice da dove a dove. Il tocco arriva a [onTap] col punto toccato. Vicino ai bordi di
 * [viewport] (la parte visibile, nelle coordinate della finestra) la fila [scroll] scorre da sola. Per TalkBack: [main] è il
 * tocco, [actions] le azioni in più (gli spostamenti ci sono sempre).
 */
@Composable
internal fun DragRow(
    count: Int,
    keyOf: (Int) -> Any,
    width: Dp,
    height: Dp,
    gap: Dp,
    onMove: (from: Int, to: Int) -> Unit,
    canMove: (from: Int, to: Int) -> Boolean,
    onTap: (index: Int, at: Offset, size: IntSize) -> Unit,
    label: (Int) -> String,
    main: (Int) -> Pair<String, () -> Unit>,
    actions: (Int) -> List<Pair<String, () -> Unit>>,
    modifier: Modifier = Modifier,
    scroll: ScrollState? = null,
    viewport: () -> Rect = { Rect.Zero },
    tile: @Composable (Int) -> Unit,
) {
    val density = LocalDensity.current
    val step = with(density) { (width + gap).toPx() }
    val edge = with(density) { 36.dp.toPx() }
    val keys = List(count) { keyOf(it) }
    val curKeys by rememberUpdatedState(keys)
    val curMove by rememberUpdatedState(onMove)
    val curCan by rememberUpdatedState(canMove)
    val curTap by rememberUpdatedState(onTap)
    var dragged by remember { mutableStateOf<Any?>(null) }
    var dx by remember { mutableFloatStateOf(0f) }
    var finger by remember { mutableFloatStateOf(0f) }
    // un tocco lungo diventato trascinamento non vale anche come tocco
    val times = remember { longArrayOf(0L, 0L) }

    fun target(): Int {
        val from = curKeys.indexOf(dragged)
        if (from < 0) return -1
        val to = (from + (dx / step).roundToInt()).coerceIn(0, curKeys.lastIndex)
        return if (to == from || curCan(from, to)) to else from
    }

    if (scroll != null && dragged != null) LaunchedEffect(Unit) {
        while (isActive) {
            withFrameNanos { }
            val v = viewport()
            if (v.width <= 0f) continue
            val speed = when {
                finger > v.right - edge -> (finger - v.right + edge) / 4f
                finger < v.left + edge -> (finger - v.left - edge) / 4f
                else -> 0f
            }
            if (speed != 0f) dx += scroll.scrollBy(speed.coerceIn(-28f, 28f))
        }
    }

    val from = if (dragged == null) -1 else keys.indexOf(dragged)
    // si ricompone solo quando cambia il posto d'arrivo, non a ogni movimento del dito
    val to by remember(step) { derivedStateOf { if (dragged == null) -1 else target() } }
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(gap)) {
        keys.forEachIndexed { i, k ->
            key(k) {
                val lifted = i == from
                val shift = when {
                    from < 0 || lifted -> 0f
                    i in (from + 1)..to -> -step
                    i in to until from -> step
                    else -> 0f
                }
                // solo mentre si trascina i vicini scivolano: al rilascio l'ordine è già quello nuovo
                val moved by animateFloatAsState(shift, if (from >= 0) tween(130) else snap(), label = "posto")
                val origin = remember { floatArrayOf(0f) }
                Box(
                    Modifier
                        .size(width, height)
                        .zIndex(if (lifted) 1f else 0f)
                        .onGloballyPositioned { origin[0] = it.positionInRoot().x }
                        .graphicsLayer {
                            translationX = if (lifted) dx else if (from >= 0) moved else 0f
                            val s = if (lifted) 1.05f else 1f
                            scaleX = s; scaleY = s
                        }
                        .pointerInput(k) {
                            detectTapGestures(
                                onPress = { times[0] = System.nanoTime() },
                                onTap = { at ->
                                    val j = curKeys.indexOf(k)
                                    if (j >= 0 && times[1] < times[0]) curTap(j, at, size)
                                },
                            )
                        }
                        .pointerInput(k) {
                            detectDragGesturesAfterLongPress(
                                onDragStart = { at -> times[1] = System.nanoTime(); dx = 0f; finger = origin[0] + at.x; dragged = k },
                                onDrag = { change, by -> change.consume(); dx += by.x; finger += by.x },
                                onDragEnd = {
                                    val f = curKeys.indexOf(k)
                                    val dest = target()
                                    dragged = null; dx = 0f
                                    if (f >= 0 && dest >= 0 && dest != f) curMove(f, dest)
                                },
                                onDragCancel = { dragged = null; dx = 0f },
                            )
                        }
                        .semantics(mergeDescendants = true) {
                            contentDescription = label(i)
                            role = Role.Button
                            val (name, run) = main(i)
                            onClick(name) { run(); true }
                            customActions = actions(i).map { (text, act) -> CustomAccessibilityAction(text) { act(); true } } +
                                listOfNotNull(
                                    if (i > 0 && canMove(i, i - 1)) CustomAccessibilityAction(T.s(R.string.move_0_toward_input, label(i))) { onMove(i, i - 1); true } else null,
                                    if (i < count - 1 && canMove(i, i + 1)) CustomAccessibilityAction(T.s(R.string.move_0_toward_output, label(i))) { onMove(i, i + 1); true } else null,
                                )
                        },
                ) { tile(i) }
            }
        }
    }
}

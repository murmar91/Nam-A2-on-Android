package org.nama2.android.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import org.nama2.android.Block
import org.nama2.android.Param
import org.nama2.android.R
import org.nama2.android.Specs
import org.nama2.android.T
import org.nama2.android.rig.Blocks
import org.nama2.android.rig.PresetKind
import org.nama2.android.tone.LibItem
import org.nama2.android.tone.LibNames
import org.nama2.android.tone.ModelDownload
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/*
 * Amp in orizzontale (§7z56, colori §7z58): modello e IR di ogni NAM, ognuno nel suo pannello di metallo come i pedali NAM della Board e
 * le targhe della Live: oro in Classic M, alluminio in Classic F, molto scurito se è spento. Sul tablet i due NAM stanno affiancati,
 * sul telefono e sul tablet piccolo si scelgono con le schede; il collegamento sta sotto, sul telefono in una scheda sua. La libreria
 * si apre al posto della pagina e resta aperta mentre si provano i file.
 */

/** La pagina Amp. [slot] = il NAM scelto (telefono e tablet piccolo). */
@Composable
internal fun WideAmp(host: PlayerHost, slot: Int, onSlot: (Int) -> Unit, onPresets: () -> Unit, plate: (@Composable RowScope.() -> Unit)? = null) {
    val d = wd
    val roomy = !d.phone && !d.small
    // libreria aperta: -1 = no, altrimenti lo slot, con [libraryIr] per le IR
    var library by rememberSaveable { mutableIntStateOf(-1) }
    var libraryIr by rememberSaveable { mutableStateOf(false) }
    val openLibrary: (Int, Boolean) -> Unit = { s, ir -> library = s; libraryIr = ir; onSlot(s) }
    val state = LocalWideState.current
    val covered = state?.presets == true && !d.phone
    val inLibrary = library >= 0 && !covered
    val main: @Composable RowScope.() -> Unit = { PlateMain(host, onPresets) }
    val alone = d.phone && inLibrary // sul telefono la libreria prende tutto lo schermo
    WidePage(host, if (alone) null else plate ?: main, nav = !alone) {
        if (covered) {
            PresetPage(host, PresetKind.GLOBAL, -1, if (d.small) 2 else 3, { state.presets = false })
            return@WidePage
        }
        if (inLibrary) {
            BackHandler { library = -1 }
            LibraryPage(host, library, libraryIr, { library = it; onSlot(it) }, { library = -1 })
            return@WidePage
        }
        if (roomy) {
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    for (s in 0..1) Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        ModelPanel(host, s, Modifier.fillMaxWidth().weight(1f), { openLibrary(s, false) })
                        IrPanel(host, s, Modifier.fillMaxWidth().weight(1f), { openLibrary(s, true) })
                    }
                }
                LinkRow(host, Modifier.fillMaxWidth().height(96.dp))
            }
            return@WidePage
        }
        var link by rememberSaveable { mutableStateOf(false) }
        val open = if (link && d.phone) LINK_TAB else slot
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(d.of(8.dp, 10.dp))) {
            // il nome del file accompagna solo il NAM che non si vede: quello aperto ce l'ha intero nel suo pannello
            val nams = listOf(0, 1).map { WTab("NAM ${it + 1}", if (it == open) "" else fileTitle(host.slots[it].fileName) ?: T.s(R.string.empty), wrap = true) }
            WTabs(
                if (d.phone) nams + WTab(T.s(R.string.amp_link), weight = 0.62f) else nams, open,
                { if (it == LINK_TAB) link = true else { link = false; onSlot(it) } }, Modifier.fillMaxWidth(), height = d.of(44.dp, 50.dp), size = 20f,
            )
            if (open == LINK_TAB) LinkRow(host, Modifier.fillMaxWidth().weight(1f))
            else Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(d.gap)) {
                key(slot) {
                    ModelPanel(host, slot, Modifier.weight(1.25f).fillMaxHeight(), { openLibrary(slot, false) })
                    IrPanel(host, slot, Modifier.weight(1f).fillMaxHeight(), { openLibrary(slot, true) })
                }
            }
            if (!d.phone) LinkRow(host, Modifier.fillMaxWidth().height(92.dp))
        }
    }
}

/** La scheda del collegamento, dopo NAM 1 e NAM 2 (solo telefono). */
private const val LINK_TAB = 2

/** Serie e parallelo si scelgono solo con i due NAM vicini nella catena e senza split. */
private fun linkable(host: PlayerHost) = !host.topology.split && Blocks.namAdjacent(host.chainOrder)

/** Il nome di un file come nell'elenco della Libreria: senza estensione, con gli spazi al posto dei trattini bassi. */
private fun fileTitle(name: String?): String? = name?.let { LibNames.clean(it) }

private fun ampOn(host: PlayerHost, slot: Int) = host.params[if (slot == 0) Param.AMP1_ON else Param.AMP2_ON] > 0.5f

/** La IR suona: caricata e accesa. */
private fun irOn(host: PlayerHost, slot: Int) = host.slots[slot].irName != null && host.params[if (slot == 0) Param.AMP1_IR_ON else Param.AMP2_IR_ON] > 0.5f

// ------------------------------------------------------------------------------------------
// Mattoni dei pannelli
// ------------------------------------------------------------------------------------------

/** Il pannello di un NAM o della sua IR: la targa degli ampli della Live, con le manopole che si spengono come nei pedali (§7z55). */
@Composable
private fun AmpPanel(
    on: Boolean, modifier: Modifier, arrangement: Arrangement.Vertical = Arrangement.SpaceBetween, vPad: Dp = wd.of(7.dp, 11.dp, 12.dp),
    content: @Composable ColumnScope.() -> Unit,
) = CompositionLocalProvider(LocalKnobPanel provides on) { WAmpPlate(on, modifier, vPad = vPad, arrangement = arrangement, content = content) }

// Corpi con cui si prova il nome del file: grande su una riga, poi più piccolo su due o tre, sempre intero
private val PhoneNames = listOf(TextFit(18f, 1), TextFit(17f, 2), TextFit(16f, 2), TextFit(15f, 2), TextFit(14f, 2), TextFit(13f, 3))
private val SmallNames = listOf(TextFit(21f, 1), TextFit(19f, 2), TextFit(17f, 2), TextFit(16f, 2), TextFit(15f, 3))
private val TabletNames = listOf(TextFit(22f, 1), TextFit(20f, 1), TextFit(18f, 1), TextFit(17f, 2), TextFit(16f, 2), TextFit(15f, 2))
private val SideNames = listOf(TextFit(18f, 1), TextFit(16f, 2), TextFit(15f, 2), TextFit(14f, 3), TextFit(13f, 3))

/**
 * In cima a un pannello: che cos'è, il nome del file, l'interruttore e la riga dei dati. Con [stacked] (colonna stretta) il nome sta
 * sotto l'interruttore e prende tutta la larghezza. Dentro un pannello va con `weight(1f, fill = false)`: i comandi sotto tengono la
 * loro altezza e, se il posto è poco, è la riga dei dati a finire coi puntini.
 */
@Composable
private fun AmpHead(
    title: String, name: String, info: String, loaded: Boolean, switch: (@Composable () -> Unit)?, modifier: Modifier = Modifier, stacked: Boolean = false,
) {
    val d = wd
    val gap = d.of(8.dp, 12.dp, 10.dp)
    val face = if (loaded) FontWeight.Bold else FontWeight.SemiBold
    // alto come il nome su due righe: così pulsanti e manopole dei due pannelli affiancati restano in fila
    val least = if (stacked) 0.dp else with(LocalDensity.current) { d.of(78f, 71f, 88f).sp.toDp() }
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val width = maxWidth
        val steps = if (stacked) SideNames else d.of(PhoneNames, TabletNames, SmallNames)
        val fit = fitLines(name, if (stacked || switch == null) width else width - d.switchW - gap, steps, face)
        val file: @Composable () -> Unit = {
            WText(name, fit.size, weight = face, line = fit.size * if (fit.lines > 1) 1.18f else 1.3f, maxLines = fit.lines)
        }
        Column(Modifier.fillMaxWidth().heightIn(min = least)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap), verticalAlignment = if (stacked) Alignment.CenterVertically else Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    if (stacked) WCard(title, size = d.of(21f, 23f)) else WLabel(title, size = d.of(14.5f, 18f, 16.5f))
                    if (!stacked) file()
                }
                if (switch != null) PageInk(switch)
            }
            if (stacked) file()
            if (info.isNotEmpty()) {
                val size = fitText(info, width - 2.dp, d.of(14f, 16f, 15.5f), d.of(13f, 15f), FontWeight.SemiBold, NeuFonts.sans, 0f)
                val line = with(LocalDensity.current) { (size * 1.28f).sp.toDp() }
                WText(info, size, Modifier.ifRoom(line), FontWeight.SemiBold, line = size * 1.2f, maxLines = 2)
            }
        }
    }
}

/** Una riga in più che si vede solo se c'è posto per almeno [line] in altezza, invece di uscire tagliata a metà. */
private fun Modifier.ifRoom(line: Dp) = layout { text, room ->
    if (room.maxHeight < line.roundToPx()) layout(0, 0) { }
    else {
        val p = text.measure(room)
        layout(p.width, p.height) { p.place(0, 0) }
    }
}

/** L'aria che resta sempre fra una parte e l'altra di un pannello; quella che avanza si divide in parti uguali. */
private val WideDims.air: Dp get() = of(5.dp, 4.dp, 5.dp)

/** Un pulsante dei file (carica, libreria, TONE3000, rimuovi). */
private class AmpKey(val text: String, val enabled: Boolean, val primary: Boolean = false, val onClick: () -> Unit)

/** I pulsanti dei file, due per riga e tutti larghi uguali ([width], o metà della colonna se null): nessuna scritta finisce coi puntini. */
@Composable
private fun AmpKeys(keys: List<AmpKey>, width: Dp?) = PageInk {
    val d = wd
    val gap = d.of(6.dp, 8.dp)
    val top = d.of(14f, 17f, 15.5f)
    Column(verticalArrangement = Arrangement.spacedBy(gap)) {
        keys.chunked(2).forEach { row ->
            Row(if (width == null) Modifier.fillMaxWidth() else Modifier, horizontalArrangement = Arrangement.spacedBy(gap)) {
                row.forEach { k ->
                    val size = if (width == null) top else fitText(k.text, width - 6.dp, top, 11f, FontWeight.Bold, NeuFonts.sans, 0f)
                    WBtn(k.text, k.onClick, if (width == null) Modifier.weight(1f) else Modifier.width(width), k.primary, enabled = k.enabled, hPad = 2.dp, size = size)
                }
            }
        }
    }
}

/** I pulsanti dei file con le manopole accanto, o sotto nella colonna stretta ([narrow]). [knobs] riceve la misura delle manopole. */
@Composable
private fun AmpControls(keys: List<AmpKey>, narrow: Boolean, knobs: @Composable (Dp) -> Unit) {
    val d = wd
    if (narrow) {
        AmpKeys(keys, null)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceAround) { knobs(100.dp) }
    } else Row(Modifier.fillMaxWidth().padding(top = d.air), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        AmpKeys(keys, d.of(92.dp, 128.dp, 110.dp))
        // sul tablet la manopola della IR sta al centro sotto le due del modello
        Row(
            Modifier.widthIn(min = d.of(0.dp, 216.dp, 0.dp)),
            horizontalArrangement = Arrangement.spacedBy(d.of(5.dp, 14.dp, 10.dp), Alignment.CenterHorizontally),
        ) { knobs(d.of(56.dp, 82.dp, 86.dp)) }
    }
}

/** L'ultima riga di un pannello: che cosa si sceglie e la scelta. */
@Composable
private fun AmpChoice(title: String, content: @Composable RowScope.() -> Unit) = Row(
    Modifier.fillMaxWidth().padding(top = wd.air), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(wd.of(7.dp, 12.dp, 9.dp)),
) {
    WLabel(title, size = wd.of(14.5f, 18f, 16.5f))
    content()
}

// ------------------------------------------------------------------------------------------
// Modello, IR, collegamento
// ------------------------------------------------------------------------------------------

/**
 * Il modello di un NAM: file, Drive e Volume, dimensione. Le manopole di un NAM parametrico si aggiungono sotto e la parte scorre.
 * [narrow] = colonna accanto alla libreria del tablet.
 */
@Composable
private fun ModelPanel(host: PlayerHost, slot: Int, modifier: Modifier, onLibrary: () -> Unit, narrow: Boolean = false) {
    val d = wd
    val s = host.slots[slot]
    val on = ampOn(host, slot)
    val info = s.pnam
    val title = T.s(R.string.nam_model_0, slot + 1)
    AmpPanel(on, modifier) {
        AmpHead(
            title, fileTitle(s.fileName) ?: T.s(R.string.no_model_loaded), s.info, s.fileName != null, { AmpSwitch(host, slot, title) },
            if (info == null) Modifier.weight(1f, fill = false) else Modifier,
        )
        val files = listOf(
            AmpKey(T.s(if (s.loading) R.string.wait else R.string.load_nam), !s.loading, primary = true) { host.pickModel(slot) },
            AmpKey(T.s(R.string.library), !s.loading, onClick = onLibrary),
            AmpKey("TONE3000", !s.loading) { host.tone3000Url = ModelDownload.NAM_URL; host.tone3000Slot = slot },
            AmpKey(T.s(R.string.remove), s.fileName != null) { host.clearSlot(slot) },
        )
        val controls: @Composable () -> Unit = {
            AmpControls(files, narrow) { size ->
                ParamKnob(host, Specs.ampIn(slot), size = size, enabled = on)
                ParamKnob(host, Specs.ampOut(slot), size = size, enabled = on)
            }
        }
        val sizes: @Composable () -> Unit = {
            val hint = !d.phone && !d.small && !narrow
            AmpChoice(T.s(if (info != null) R.string.pnam_size else R.string.a2_size)) {
                if (!hint) Spacer(Modifier.weight(1f))
                PageInk { WSegments(listOf("A2-Lite", "A2-Full"), if (s.full) 1 else 0, { host.setSlotSize(slot, it == 1) }, Modifier.width(d.of(190.dp, 230.dp))) }
                if (hint) WText(
                    T.s(if (s.full) R.string.maximum_fidelity_more_cpu else R.string.low_cpu_latency), 16f, Modifier.weight(1f), FontWeight.SemiBold, line = 19f, maxLines = 2,
                )
            }
        }
        if (info == null) {
            controls()
            if (s.slimmable) sizes() else Spacer(Modifier.height(d.miniH + d.air)) // stesso posto: i pulsanti restano in fila con quelli della IR
        } else WScroll(Modifier.weight(1f).padding(top = 6.dp), gap = 12.dp) {
            controls()
            PnamControls(host, info, slot, on)
            if (s.slimmable) sizes()
        }
    }
}

/** La IR (cassa) subito dopo il modello: file, livello, lunghezza. Senza IR il pannello è spento. */
@Composable
private fun IrPanel(host: PlayerHost, slot: Int, modifier: Modifier, onLibrary: () -> Unit, narrow: Boolean = false) {
    val d = wd
    val s = host.slots[slot]
    val on = irOn(host, slot)
    val loaded = s.irName != null
    val ready = s.fileName != null // la IR filtra l'uscita del modello: senza modello non fa nulla
    val switch: @Composable () -> Unit = { IrSwitch(host, slot) }
    AmpPanel(on, modifier) {
        AmpHead(
            T.s(R.string.ir_cabinet), fileTitle(s.irName) ?: T.s(if (ready) R.string.no_ir_loaded else R.string.ir_goes_right_after_model), s.irInfo, loaded,
            if (loaded) switch else null, Modifier.weight(1f, fill = false),
        )
        val files = listOf(
            AmpKey(T.s(if (s.irLoading) R.string.wait else R.string.load_ir_wav), !s.irLoading && ready) { host.pickIr(slot) },
            AmpKey(T.s(R.string.ir_library), !s.irLoading, onClick = onLibrary),
            AmpKey("TONE3000", !s.irLoading && ready) { host.tone3000Url = ModelDownload.IR_URL; host.tone3000Slot = slot },
            AmpKey(T.s(R.string.remove_ir), loaded) { host.clearIr(slot) },
        )
        AmpControls(files, narrow) { size -> ParamKnob(host, Specs.irLevel(slot), size = size, enabled = on) }
        AmpChoice(T.s(R.string.ir_length)) {
            val id = Param.irLen(slot)
            val options = listOf(T.s(R.string.ir_len_natural)) + Param.IR_LEN_SAMPLES.map { it.toString() }
            val wide = !d.phone && !d.small && !narrow
            PageInk {
                WSegments(
                    options, host.params[id].roundToInt().coerceIn(0, options.lastIndex), { host.setParam(id, it.toFloat()) },
                    if (wide) Modifier.width(330.dp) else Modifier.weight(1f), size = d.of(15f, 20f, 18f),
                )
            }
        }
    }
}

/** Interruttore di un NAM. */
@Composable
private fun AmpSwitch(host: PlayerHost, slot: Int, title: String) =
    WSwitch(ampOn(host, slot), title, { host.setParam(if (slot == 0) Param.AMP1_ON else Param.AMP2_ON, if (it) 1f else 0f) })

/** Interruttore della IR; se il profilo ha già la cassa, accendendola lo dice. */
@Composable
private fun IrSwitch(host: PlayerHost, slot: Int) {
    val id = if (slot == 0) Param.AMP1_IR_ON else Param.AMP2_IR_ON
    WSwitch(host.params[id] > 0.5f, T.s(R.string.ir_cabinet), {
        host.setParam(id, if (it) 1f else 0f)
        if (it && host.slots[slot].hasCab) host.message = T.s(R.string.cab_included_ir_on)
    })
}

/** Collegamento e normalizza: una riga sotto i NAM, o tutta la pagina nella scheda del telefono. */
@Composable
private fun LinkRow(host: PlayerHost, modifier: Modifier) {
    val d = wd
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(d.gap)) {
        if (linkable(host)) LinkPart(host, Modifier.weight(d.of(1.45f, 1.75f, 1.9f)).fillMaxHeight())
        NormalizePart(host, Modifier.weight(1f).fillMaxHeight())
    }
}

/** Serie o parallelo fra i due NAM, col blend. */
@Composable
private fun LinkPart(host: PlayerHost, modifier: Modifier) {
    val d = wd
    val first = Blocks.firstNam(host.chainOrder)
    val second = if (first == Block.NAM1) Block.NAM2 else Block.NAM1
    val n1 = Blocks.def(first).name
    val n2 = Blocks.def(second).name
    val parallel = host.params[Param.AMP_ROUTING] > 0.5f
    val spec = Specs.ampParallelBlendNamed(n1, n2)
    AmpPanel(true, modifier, Arrangement.Center, vPad = d.of(10.dp, 4.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            BoxWithConstraints(Modifier.weight(1f)) {
                val title = T.s(R.string.link_0_1, n1, n2)
                val size = fitText(title.uppercase(), maxWidth - 2.dp, d.of(20f, 23f, 19f), 14f, FontWeight.ExtraBold, NeuFonts.display, 0.035f)
                Column(verticalArrangement = Arrangement.spacedBy(d.of(12.dp, 8.dp, 6.dp))) {
                    WCard(title, size = size)
                    PageInk {
                        WSegments(
                            listOf(T.s(R.string.series_0_1, n1, n2), T.s(R.string.parallel)), if (parallel) 1 else 0, { host.setParam(Param.AMP_ROUTING, it.toFloat()) },
                            Modifier.widthIn(max = 420.dp).fillMaxWidth(), height = d.of(40.dp, 44.dp, 40.dp), size = d.of(17f, 20f, 17f),
                            weights = listOf(1.6f, 1f), stacked = d.phone,
                        )
                    }
                }
            }
            if (parallel) {
                if (d.phone) ParamKnob(host, spec, size = 104.dp)
                else {
                    val v = host.params[spec.id]
                    NeuKnob(
                        knobLabel(spec.label), spec.format(v), KnobMath.toFraction(v, spec.min, spec.max, false),
                        { host.setParam(spec.id, KnobMath.fromFraction(it, spec.min, spec.max, false)) }, size = d.of(104.dp, 84.dp, 74.dp), showText = false,
                        onReset = { host.setParam(spec.id, Param.DEFAULTS[spec.id]) },
                    )
                    Column {
                        WLabel(knobLabel(spec.label))
                        WText(spec.format(v), d.of(17f, 21f, 19f), weight = FontWeight.Bold, reserve = listOf("100 / 100"))
                    }
                }
            }
        }
    }
}

/** Normalizza il volume dei modelli. */
@Composable
private fun NormalizePart(host: PlayerHost, modifier: Modifier) {
    val d = wd
    val title = T.s(R.string.normalize_model_volume)
    val on = host.params[Param.AMP_NORMALIZE] > 0.5f
    AmpPanel(on, modifier, Arrangement.Center, vPad = d.of(10.dp, 4.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(d.of(10.dp, 14.dp, 10.dp))) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(d.of(6.dp, 1.dp))) {
                WText(title, d.of(17f, 18f, 16f), weight = FontWeight.Bold, line = d.of(20f, 21f, 18f), maxLines = 2)
                WText(T.s(R.string.aligns_loudness_nam_files_18), d.of(14f, 16f, 15f), weight = FontWeight.SemiBold, line = d.of(17f, 19f, 17f), maxLines = 2)
            }
            PageInk { WSwitch(on, title, { host.setParam(Param.AMP_NORMALIZE, if (it) 1f else 0f) }) }
        }
    }
}

// ------------------------------------------------------------------------------------------
// Libreria
// ------------------------------------------------------------------------------------------

/** La libreria dalla pagina Amp: a sinistra il NAM che riceve i file (e l'altro, per passarci), a destra l'elenco. */
@Composable
private fun LibraryPage(host: PlayerHost, slot: Int, ir: Boolean, onSlot: (Int) -> Unit, onClose: () -> Unit) {
    val d = wd
    val roomy = !d.phone && !d.small
    val other = 1 - slot
    val o = host.slots[other]
    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(d.of(9.dp, 14.dp, 10.dp))) {
        Column(Modifier.width(d.of(212.dp, 414.dp, 236.dp)).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(d.of(8.dp, 12.dp, 10.dp))) {
            val rest = Modifier.fillMaxWidth().weight(1f)
            if (!roomy) SidePanel(host, slot, ir, rest)
            else {
                if (ir) IrPanel(host, slot, rest, onClose, narrow = true) else ModelPanel(host, slot, rest, onClose, narrow = true)
                TwinPanel(host, slot, model = ir)
            }
            Row(
                Modifier.fillMaxWidth().height(d.of(60.dp, 78.dp, 66.dp)).wPanel().padding(start = d.of(14.dp, 18.dp, 14.dp), end = d.of(9.dp, 18.dp, 11.dp)),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(d.of(8.dp, 12.dp, 8.dp)),
            ) {
                Column(Modifier.weight(1f)) {
                    WCard("NAM ${other + 1}", size = d.of(18f, 23f, 19f))
                    WMeta(fileTitle(if (ir) o.irName else o.fileName) ?: T.s(R.string.empty))
                }
                if (roomy) WBtn(T.s(if (ir) R.string.ir_library else R.string.library), { onSlot(other) }, hPad = 17.dp)
                else WRound(NavKind.SWAP, T.s(R.string.switch_to_0, "NAM ${other + 1}"), { onSlot(other) }, size = 42.dp)
            }
        }
        key(slot, ir) { LibraryList(host, slot, ir, onClose, Modifier.weight(1f).fillMaxHeight().wPanel()) }
    }
}

/** Telefono e tablet piccolo: il NAM (o la sua IR) che riceve i file, stretto accanto all'elenco. */
@Composable
private fun SidePanel(host: PlayerHost, slot: Int, ir: Boolean, modifier: Modifier) {
    val d = wd
    val s = host.slots[slot]
    val on = if (ir) irOn(host, slot) else ampOn(host, slot)
    val file = if (ir) s.irName else s.fileName
    val title = "NAM ${slot + 1}"
    val switch: @Composable () -> Unit = { if (ir) IrSwitch(host, slot) else AmpSwitch(host, slot, title) }
    AmpPanel(on, modifier) {
        AmpHead(
            title, fileTitle(file) ?: T.s(if (ir) R.string.no_ir_loaded else R.string.no_model_loaded), if (ir) s.irInfo else s.info, file != null,
            if (ir && file == null) null else switch, Modifier.weight(1f, fill = false), stacked = true,
        )
        if (ir) Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { ParamKnob(host, Specs.irLevel(slot), size = d.of(84.dp, 92.dp), enabled = on) }
        else {
            if (s.slimmable) PageInk {
                WSegments(listOf("A2-Lite", "A2-Full"), if (s.full) 1 else 0, { host.setSlotSize(slot, it == 1) }, Modifier.padding(top = d.air).fillMaxWidth(), height = d.of(38.dp, 44.dp))
            }
            Row(Modifier.fillMaxWidth().padding(top = d.air), horizontalArrangement = Arrangement.SpaceAround) {
                ParamKnob(host, Specs.ampIn(slot), size = 72.dp, enabled = on)
                ParamKnob(host, Specs.ampOut(slot), size = 72.dp, enabled = on)
            }
        }
    }
}

/** Tablet: l'altra metà dello stesso NAM (la IR accanto al modello, o il modello accanto alla IR), solo nome e interruttore. */
@Composable
private fun TwinPanel(host: PlayerHost, slot: Int, model: Boolean) {
    val s = host.slots[slot]
    val file = if (model) s.fileName else s.irName
    val title = if (model) T.s(R.string.nam_model_0, slot + 1) else T.s(R.string.ir_cabinet)
    AmpPanel(if (model) ampOn(host, slot) else irOn(host, slot), Modifier.fillMaxWidth().height(78.dp), Arrangement.Center, vPad = 4.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                WLabel(title, size = 18f)
                BoxWithConstraints {
                    val name = fileTitle(file) ?: T.s(if (model) R.string.no_model_loaded else R.string.no_ir_loaded)
                    WText(name, fitText(name, maxWidth - 2.dp, 18f, 14f, FontWeight.Bold, NeuFonts.sans, 0f), weight = FontWeight.Bold)
                }
            }
            if (file != null) PageInk { if (model) AmpSwitch(host, slot, title) else IrSwitch(host, slot) }
        }
    }
}

/** La libreria di un pedale (IR o NAM parametrico) aperta dai suoi controlli: solo l'elenco, a tutto schermo. */
@Composable
internal fun WideLibraryDialog(host: PlayerHost, slot: Int, ir: Boolean, onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        WideRoot {
            Box(Modifier.fillMaxSize().background(LocalNeu.current.bg).skinTexture()) {
                WideWindow(emptyList()) { LibraryList(host, slot, ir, onDismiss, Modifier.fillMaxSize().wPanel()) }
            }
        }
    }
}

/** L'elenco dei file salvati: ricerca, filtri, cartelle. Tocco = carica (l'elenco resta aperto), ✕ due volte = elimina. */
@Composable
private fun LibraryList(host: PlayerHost, slot: Int, ir: Boolean, onClose: () -> Unit, modifier: Modifier) {
    val d = wd
    val t = LocalNeu.current
    val roomy = !d.phone && !d.small
    var files by remember { mutableStateOf(host.libraryItems(ir)) }
    var confirm by remember { mutableStateOf<String?>(null) } // la riga che aspetta il secondo tocco sulla ✕
    var expanded by remember { mutableStateOf(emptySet<String>()) }
    var filter by remember { mutableStateOf<Any?>(null) }
    var query by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf<List<LibItem>?>(null) }
    var renaming by remember { mutableStateOf<LibRow.Folder?>(null) }
    val inUse = libraryInUse(host, slot, ir)
    val ready = libraryReady(host, slot, ir)
    val rows = remember(files, filter, query, expanded) { libraryRows(files, filter, query, expanded) }
    val title = T.s(if (ir) R.string.library_irs_title else R.string.library_models_title)
    val search: @Composable (Modifier) -> Unit = { m -> SearchField(query, { query = it.take(60) }, T.s(if (roomy) R.string.library_search else R.string.search), m) }
    Column(
        modifier.padding(start = d.of(14.dp, 18.dp, 14.dp), end = d.of(10.dp, 18.dp, 12.dp), top = d.of(9.dp, 14.dp, 10.dp)),
        verticalArrangement = Arrangement.spacedBy(d.of(8.dp, 10.dp, 9.dp)),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(d.of(10.dp, 12.dp, 10.dp))) {
            if (roomy) Column(Modifier.weight(1f)) {
                WTitle(title, size = 42f)
                val hint = if (ready) libraryHint(slot, ir) else T.s(R.string.ir_goes_right_after_model)
                if (hint.isNotEmpty()) WMeta(hint)
            } else {
                WTitle(title, size = 29f)
                search(Modifier.weight(1f))
            }
            WRound(NavKind.CLOSE, T.s(R.string.close), onClose, size = d.of(42.dp, 48.dp, 44.dp))
        }
        if (roomy) search(Modifier.fillMaxWidth())
        WScrollRow(Modifier.fillMaxWidth(), gap = 7.dp) {
            libraryFilters().forEach { (k, label) ->
                WChip(label, filter == k, { filter = k }, height = d.of(38.dp, 44.dp, 40.dp), size = d.of(15f, 16f), hPad = d.of(13.dp, 14.dp))
            }
        }
        if (files.isEmpty() || rows.isEmpty()) WText(
            T.s(if (files.isEmpty()) R.string.library_empty else R.string.library_no_results), d.base, Modifier.padding(horizontal = 6.dp, vertical = 4.dp), color = t.ink2,
        )
        val list = rememberLazyListState()
        LazyColumn(Modifier.weight(1f).fillMaxWidth().imePadding().fadeScroll(list, vertical = true), list, contentPadding = PaddingValues(bottom = 16.dp)) {
            items(rows, key = { it.key }) { row ->
                val used: Boolean
                val name: String
                val sub: String
                val tags: List<LibItem>
                val open: () -> Unit
                val delete: () -> Unit
                when (row) {
                    is LibRow.Folder -> {
                        used = inUse != null && row.members.any { it.name == inUse }
                        name = row.title
                        sub = T.s(R.string.library_count_0, row.members.size)
                        tags = row.members
                        open = { expanded = if (row.name in expanded) expanded - row.name else expanded + row.name }
                        delete = { host.deleteGroupFromLibrary(row.members); files = host.libraryItems(ir) }
                    }
                    is LibRow.File -> {
                        used = inUse != null && row.item.name == inUse
                        name = row.label
                        sub = if (row.item.legacy) T.s(R.string.library_from_older_version) else ""
                        tags = listOf(row.item)
                        open = { if (ready) host.loadFromLibrary(slot, ir, row.item) }
                        delete = { host.deleteFromLibrary(row.item); files = host.libraryItems(ir) }
                    }
                }
                LibraryLine(
                    name, sub, categoryText(tags.flatMap { it.categories }.toSet()).removePrefix(" · "), used, if (slot in 0..1) slot else -1, row, confirm == row.key, ready || row is LibRow.Folder, ir,
                    onOpen = open, onTag = { editing = tags }, onRename = if (row is LibRow.Folder && !row.legacy) ({ renaming = row }) else null,
                    onDelete = { if (confirm == row.key) { delete(); confirm = null } else confirm = row.key },
                )
            }
        }
    }
    editing?.let { l ->
        CategoryEditor(l, { cats -> host.setLibraryCategories(l, cats); files = host.libraryItems(ir); editing = null }, { editing = null })
    }
    renaming?.let { f ->
        PresetNameDialog(f.title, T.s(R.string.library_rename_title), { renaming = null }, label = T.s(R.string.new_name)) { text ->
            if (host.renameLibraryGroup(ir, f.name, text)) { files = host.libraryItems(ir); expanded = emptySet() }
            else host.message = T.s(R.string.library_rename_failed)
            renaming = null
        }
    }
}

/** Una riga dell'elenco: miniatura, nome, tag, e i pulsanti in fondo. */
@Composable
private fun LibraryLine(
    name: String, sub: String, tags: String, used: Boolean, slot: Int, row: LibRow, confirming: Boolean, enabled: Boolean, ir: Boolean,
    onOpen: () -> Unit, onTag: () -> Unit, onRename: (() -> Unit)?, onDelete: () -> Unit,
) {
    val d = wd
    val t = LocalNeu.current
    val roomy = !d.phone && !d.small
    val h = d.of(52.dp, 57.dp, 54.dp)
    val folder = row as? LibRow.Folder
    val file = row as? LibRow.File
    val inUse = if (!used) "" else if (slot >= 0) T.s(R.string.library_in_use_on_0, "NAM ${slot + 1}") else T.s(R.string.library_in_use)
    val note = if (roomy) listOf(sub, inUse) else listOf(tags, sub, inUse)
    Column {
        Row(
            Modifier.fillMaxWidth().height(h).then(if (used) Modifier.background(t.wash, RoundedCornerShape(if (roomy) 0.dp else 10.dp)) else Modifier)
                .padding(start = if (roomy) 10.dp else 6.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(d.of(8.dp, 7.dp, 7.dp)),
        ) {
            Row(
                Modifier.weight(1f).fillMaxHeight().clickable(enabled = enabled, role = Role.Button, onClickLabel = T.s(if (folder != null) R.string.open else R.string.load), onClick = onOpen),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(d.of(11.dp, 13.dp, 11.dp)),
            ) {
                val pic = d.of(40.dp, 46.dp, 42.dp)
                // i file di una cartella rientrano sotto il suo nome: l'immagine è quella della cartella
                if (file?.indent == true) Spacer(Modifier.width(pic))
                else LibThumb(folder?.members?.firstNotNullOfOrNull { it.image } ?: file?.item?.image, pic) { EmptyThumb(pic, folder != null, ir) }
                Column(Modifier.weight(1f).alpha(if (enabled) 1f else 0.5f)) {
                    WText(name, d.of(17f, 18f, 17f), weight = FontWeight.SemiBold, color = if (used) t.primary else t.ink, line = d.of(21f, 22f, 21f))
                    val line = if (confirming) T.s(if (folder != null) R.string.library_tap_again_delete_folder else R.string.library_tap_again_delete)
                    else note.filter { it.isNotEmpty() }.joinToString(" · ")
                    if (line.isNotEmpty()) WText(line, d.of(14f, 15f), color = if (confirming) ClipRed else if (used) t.primary else t.ink2, line = d.of(17f, 18f))
                }
                if (folder != null) NavIcon(if (folder.open) NavKind.CHEVRON_UP else NavKind.CHEVRON_DOWN, Modifier.size(16.dp), t.ink2)
                if (roomy) WText(tags, 16f, Modifier.width(220.dp), color = t.ink2)
            }
            val b = d.of(40.dp, 44.dp, 40.dp)
            if (onRename != null) WRound(NavKind.EDIT, T.s(R.string.library_rename) + " " + name, onRename, size = b)
            WRound(NavKind.TAG, T.s(R.string.category) + " " + name, onTag, size = b)
            WRound(NavKind.CLOSE, T.s(R.string.delete) + " " + name, onDelete, size = b, color = if (confirming) ClipRed else null)
        }
        WHair()
    }
}

/** Al posto della miniatura che manca: ampli, cartella o altoparlante. */
@Composable
private fun EmptyThumb(size: Dp, folder: Boolean, ir: Boolean) {
    val t = LocalNeu.current
    Box(Modifier.size(size).background(t.track, RoundedCornerShape(9.dp)), contentAlignment = Alignment.Center) {
        if (folder) Canvas(Modifier.size(size * 0.62f)) {
            val s = this.size.width / 24f
            val p = Path().apply {
                moveTo(2f * s, 6f * s); lineTo(2f * s, 19f * s); lineTo(22f * s, 19f * s); lineTo(22f * s, 8f * s); lineTo(12f * s, 8f * s); lineTo(9.5f * s, 5f * s)
                lineTo(3f * s, 5f * s); close()
            }
            drawPath(p, t.primary, style = Stroke(2.2f * s, join = StrokeJoin.Round))
        } else NavIcon(if (ir) NavKind.AUDIO else NavKind.AMP, Modifier.size(size * 0.58f), t.ink2)
    }
}

/** Campo di ricerca: lente e testo su un binario scuro. */
@Composable
private fun SearchField(value: String, onChange: (String) -> Unit, hint: String, modifier: Modifier) {
    val d = wd
    val t = LocalNeu.current
    val h = d.of(40.dp, 48.dp, 44.dp)
    val focus = LocalFocusManager.current
    val style = wStyle(d.of(16f, 17f), d.of(20f, 22f), FontWeight.Normal).copy(color = t.ink)
    BasicTextField(
        value, onChange, modifier.height(h).wTrack(h / 2).border(1.dp, t.edge, RoundedCornerShape(h / 2)).semantics { contentDescription = hint },
        singleLine = true, textStyle = style, cursorBrush = SolidColor(t.primary),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
        decorationBox = { field ->
            Row(Modifier.padding(horizontal = d.of(13.dp, 17.dp)), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(d.of(8.dp, 11.dp))) {
                NavIcon(NavKind.SEARCH, Modifier.size(d.of(19.dp, 22.dp)), t.ink2)
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) WText(hint, d.of(16f, 17f), color = t.ink2.copy(alpha = 0.7f))
                    field()
                }
                if (value.isNotEmpty()) Box(
                    Modifier.size(30.dp).clip(CircleShape).clickable(role = Role.Button) { onChange("") }.semantics { contentDescription = T.s(R.string.delete) },
                    contentAlignment = Alignment.Center,
                ) { NavIcon(NavKind.CLOSE, Modifier.size(16.dp), t.ink2) }
            }
        },
    )
}

package org.nama2.android.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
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
import org.nama2.android.tone.ModelDownload
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/*
 * Amp in orizzontale (§7z56): modello e IR di ogni NAM. Sul tablet i due NAM stanno affiancati, col collegamento sotto; sul
 * telefono si scelgono con le schede. La libreria si apre al posto della pagina e resta aperta mentre si provano i file.
 */

/** La pagina Amp. [slot] = il NAM scelto (telefono). */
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
                    for (s in 0..1) Column(
                        Modifier.weight(1f).fillMaxHeight().wPanel().padding(horizontal = 20.dp, vertical = 15.dp), verticalArrangement = Arrangement.SpaceBetween,
                    ) {
                        ModelPart(host, s) { openLibrary(s, false) }
                        WHair()
                        IrPart(host, s) { openLibrary(s, true) }
                    }
                }
                Row(Modifier.fillMaxWidth().height(104.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    if (linkable(host)) LinkPart(host, Modifier.width(716.dp).fillMaxHeight().wPanel().padding(horizontal = 20.dp))
                    NormalizePart(host, Modifier.weight(1f).fillMaxHeight().wPanel().padding(horizontal = 20.dp))
                }
            }
            return@WidePage
        }
        var link by rememberSaveable { mutableStateOf(false) }
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            WTabs(
                listOf(0, 1).map { WTab("NAM ${it + 1}", host.slots[it].fileName?.removeSuffix(".nam")?.removeSuffix(".pnam") ?: T.s(R.string.empty)) } +
                    WTab(T.s(R.string.amp_link)),
                if (link) 2 else slot, { if (it == 2) link = true else { link = false; onSlot(it) } }, Modifier.fillMaxWidth(), height = d.of(44.dp, 50.dp),
            )
            Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(d.gap)) {
                val pad = Modifier.padding(horizontal = d.of(12.dp, 16.dp, 14.dp), vertical = d.of(10.dp, 14.dp, 12.dp))
                if (link) {
                    if (linkable(host)) LinkPart(host, Modifier.weight(1.35f).fillMaxHeight().wPanel().then(pad))
                    NormalizePart(host, Modifier.weight(1f).fillMaxHeight().wPanel().then(pad))
                } else key(slot) {
                    Column(Modifier.weight(1f).fillMaxHeight().wPanel().then(pad), verticalArrangement = Arrangement.SpaceBetween) {
                        ModelPart(host, slot) { openLibrary(slot, false) }
                    }
                    Column(Modifier.weight(1f).fillMaxHeight().wPanel().then(pad), verticalArrangement = Arrangement.SpaceBetween) {
                        IrPart(host, slot) { openLibrary(slot, true) }
                    }
                }
            }
        }
    }
}

/** Serie e parallelo si scelgono solo con i due NAM vicini nella catena e senza split. */
private fun linkable(host: PlayerHost) = !host.topology.split && Blocks.namAdjacent(host.chainOrder)

/** Due pulsanti in fila. */
@Composable
private fun BtnRow(content: @Composable RowScope.() -> Unit) = Row(horizontalArrangement = Arrangement.spacedBy(wd.of(6.dp, 9.dp, 8.dp)), content = content)

/** Il modello di un NAM: file, manopole, dimensione. Le manopole di un NAM parametrico si aggiungono sotto e la parte scorre. */
@Composable
private fun ColumnScope.ModelPart(host: PlayerHost, slot: Int, onLibrary: () -> Unit) {
    val d = wd
    val t = LocalNeu.current
    val s = host.slots[slot]
    val roomy = !d.phone && !d.small
    val onId = if (slot == 0) Param.AMP1_ON else Param.AMP2_ON
    val on = host.params[onId] > 0.5f
    val title = T.s(R.string.nam_model_0, slot + 1)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(d.of(8.dp, 12.dp, 9.dp))) {
        if (roomy) NavIcon(NavKind.AMP, Modifier.size(30.dp), t.primary)
        WCard(title, Modifier.weight(1f))
        WLabel(T.s(if (on) R.string.on else R.string.off), align = TextAlign.End, reserve = listOf(T.s(R.string.on), T.s(R.string.off)))
        WSwitch(on, title, { host.setParam(onId, if (it) 1f else 0f) })
    }
    val name: @Composable () -> Unit = {
        Column {
            WText(s.fileName ?: T.s(R.string.no_model_loaded), d.of(16f, 21f, 18f), weight = FontWeight.Bold, line = d.of(20f, 27f, 23f))
            if (s.info.isNotEmpty()) WMeta(s.info)
        }
    }
    val pad = d.of(8.dp, 17.dp, 11.dp)
    val size = d.of(14f, 17f, 15.5f)
    val buttons: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(d.of(8.dp, 10.dp, 9.dp))) {
            BtnRow {
                WBtn(
                    if (s.loading) T.s(R.string.loading) else T.s(R.string.load_nam), { host.pickModel(slot) }, primary = true, enabled = !s.loading,
                    hPad = pad, size = size, reserve = listOf(T.s(R.string.loading), T.s(R.string.load_nam)),
                )
                WBtn(T.s(R.string.library), onLibrary, enabled = !s.loading, hPad = pad, size = size)
            }
            BtnRow {
                WBtn("TONE3000", { host.tone3000Url = ModelDownload.NAM_URL; host.tone3000Slot = slot }, enabled = !s.loading, hPad = pad, size = size)
                WBtn(T.s(R.string.remove), { host.clearSlot(slot) }, enabled = s.fileName != null, hPad = pad, size = size)
            }
        }
    }
    val knob = d.of(56.dp, 100.dp, 74.dp)
    val knobs: @Composable () -> Unit = {
        Row(horizontalArrangement = Arrangement.spacedBy(d.of(7.dp, 12.dp, 10.dp))) {
            ParamKnob(host, Specs.ampIn(slot), size = knob, enabled = on)
            ParamKnob(host, Specs.ampOut(slot), size = knob, enabled = on)
        }
    }
    val body: @Composable () -> Unit = {
        if (roomy) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) { name(); buttons() }
            knobs()
        } else Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { buttons() }
            knobs()
        }
    }
    val sizes: @Composable () -> Unit = {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(d.of(6.dp, 10.dp, 8.dp))) {
            WSub(T.s(if (s.pnam != null) R.string.pnam_size else R.string.a2_size), if (roomy) Modifier else Modifier.weight(1f))
            for (full in listOf(false, true)) {
                val label = if (full) "A2-Full" else "A2-Lite"
                if (roomy) WChip(label, s.full == full, { host.setSlotSize(slot, full) }) else WMini(label, s.full == full, { host.setSlotSize(slot, full) }, size = d.of(15f, 16f))
            }
            if (roomy) WMeta(T.s(if (s.full) R.string.maximum_fidelity_more_cpu else R.string.low_cpu_latency), Modifier.weight(1f), maxLines = 2, line = 19f)
        }
    }
    val info = s.pnam
    if (!roomy) name()
    if (info == null) {
        body()
        if (s.slimmable) sizes() else if (!roomy) Spacer(Modifier.height(1.dp))
    } else WScroll(Modifier.weight(1f).padding(top = 6.dp), gap = 12.dp) {
        body()
        PnamControls(host, info, slot, on)
        if (s.slimmable) sizes()
    }
}

/** La IR (cassa) subito dopo il modello: file, livello, lunghezza. */
@Composable
private fun ColumnScope.IrPart(host: PlayerHost, slot: Int, onLibrary: () -> Unit) {
    val d = wd
    val s = host.slots[slot]
    val roomy = !d.phone && !d.small
    val id = if (slot == 0) Param.AMP1_IR_ON else Param.AMP2_IR_ON
    val on = host.params[id] > 0.5f
    val ready = s.fileName != null // la IR filtra l'uscita del modello: senza modello non fa nulla
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(d.of(8.dp, 12.dp, 9.dp))) {
        if (roomy) WSub(T.s(R.string.ir_cabinet), Modifier.weight(1f), size = 22f, color = LocalNeu.current.ink) else WCard(T.s(R.string.ir_cabinet), Modifier.weight(1f))
        if (s.irName != null) {
            WLabel(T.s(if (on) R.string.on_2 else R.string.off_2), align = TextAlign.End, reserve = listOf(T.s(R.string.on_2), T.s(R.string.off_2)))
            IrSwitch(host, slot)
        }
    }
    val name: @Composable () -> Unit = {
        Column {
            WText(
                s.irName ?: T.s(if (ready) R.string.no_ir_loaded else R.string.ir_goes_right_after_model), d.of(16f, 19f, 17f),
                weight = if (s.irName != null) FontWeight.Bold else FontWeight.Medium, line = d.of(20f, 25f, 22f), maxLines = if (s.irName != null) 1 else 2,
            )
            if (s.irInfo.isNotEmpty()) WMeta(s.irInfo)
        }
    }
    val pad = d.of(8.dp, 17.dp, 11.dp)
    val size = d.of(14f, 17f, 15.5f)
    val buttons: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(d.of(8.dp, 10.dp, 9.dp))) {
            BtnRow {
                WBtn(
                    if (s.irLoading) T.s(R.string.loading) else T.s(R.string.load_ir_wav), { host.pickIr(slot) }, enabled = !s.irLoading && ready,
                    hPad = pad, size = size, reserve = listOf(T.s(R.string.loading), T.s(R.string.load_ir_wav)),
                )
                WBtn(T.s(R.string.ir_library), onLibrary, enabled = !s.irLoading, hPad = pad, size = size)
            }
            BtnRow {
                WBtn("TONE3000", { host.tone3000Url = ModelDownload.IR_URL; host.tone3000Slot = slot }, enabled = !s.irLoading && ready, hPad = pad, size = size)
                WBtn(T.s(R.string.remove_ir), { host.clearIr(slot) }, enabled = s.irName != null, hPad = pad, size = size)
            }
        }
    }
    if (!roomy) name()
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = if (roomy) Alignment.Top else Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) { if (roomy) name(); buttons() }
        Box(Modifier.widthIn(min = d.of(84.dp, 150.dp, 110.dp)), contentAlignment = Alignment.Center) {
            ParamKnob(host, Specs.irLevel(slot), size = d.of(56.dp, 100.dp, 74.dp), enabled = on && s.irName != null)
        }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(d.of(3.dp, 10.dp, 5.dp))) {
        WLabel(T.s(R.string.ir_length), if (roomy) Modifier else Modifier.weight(1f), size = d.of(13f, 17f, 14f))
        IrLengths(host, slot, if (roomy) null else d.of(44.dp, 52.dp, 50.dp))
    }
}

/** Interruttore della IR; se il profilo ha già la cassa, accendendola lo dice. */
@Composable
private fun IrSwitch(host: PlayerHost, slot: Int) {
    val id = if (slot == 0) Param.AMP1_IR_ON else Param.AMP2_IR_ON
    WSwitch(host.params[id] > 0.5f, T.s(R.string.ir_cabinet), {
        host.setParam(id, if (it) 1f else 0f)
        if (it && host.slots[slot].hasCab) host.message = T.s(R.string.cab_included_ir_on)
    })
}

@Composable
private fun IrLengths(host: PlayerHost, slot: Int, width: Dp?) {
    val id = Param.irLen(slot)
    val options = listOf(T.s(R.string.ir_len_natural)) + Param.IR_LEN_SAMPLES.map { it.toString() }
    WMinis(options, host.params[id].roundToInt().coerceIn(0, options.lastIndex), { host.setParam(id, it.toFloat()) }, width = width, gap = wd.of(3.dp, 7.dp, 4.dp))
}

/** Serie o parallelo fra i due NAM, col blend. */
@Composable
private fun LinkPart(host: PlayerHost, modifier: Modifier) {
    val d = wd
    val roomy = !d.phone && !d.small
    val first = Blocks.firstNam(host.chainOrder)
    val second = if (first == Block.NAM1) Block.NAM2 else Block.NAM1
    val n1 = Blocks.def(first).name
    val n2 = Blocks.def(second).name
    val parallel = host.params[Param.AMP_ROUTING] > 0.5f
    val series: @Composable () -> Unit = { WChip(T.s(R.string.series_0_1, n1, n2), !parallel, { host.setParam(Param.AMP_ROUTING, 0f) }) }
    val both: @Composable () -> Unit = { WChip(T.s(R.string.parallel), parallel, { host.setParam(Param.AMP_ROUTING, 1f) }) }
    val spec = Specs.ampParallelBlendNamed(n1, n2)
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(d.of(12.dp, 9.dp, 12.dp))) {
            WCard(T.s(R.string.link_0_1, n1, n2), size = d.of(20f, 23f, 22f), maxLines = 2)
            if (roomy) Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) { series(); both() } else { series(); both() }
        }
        if (parallel) {
            if (roomy) {
                val v = host.params[spec.id]
                NeuKnob(
                    knobLabel(spec.label), spec.format(v), KnobMath.toFraction(v, spec.min, spec.max, false),
                    { host.setParam(spec.id, KnobMath.fromFraction(it, spec.min, spec.max, false)) }, size = 92.dp, showText = false,
                    onReset = { host.setParam(spec.id, Param.DEFAULTS[spec.id]) },
                )
                Column {
                    WLabel(knobLabel(spec.label))
                    WText(spec.format(v), 21f, weight = FontWeight.SemiBold, reserve = listOf("100 / 100"))
                }
            } else ParamKnob(host, spec, size = 104.dp)
        }
    }
}

@Composable
private fun NormalizePart(host: PlayerHost, modifier: Modifier) {
    val d = wd
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Column(Modifier.weight(1f)) {
            WText(T.s(R.string.normalize_model_volume), d.of(16f, 17f), weight = FontWeight.Medium, line = d.of(20f, 23f), maxLines = 2)
            WMeta(T.s(R.string.aligns_loudness_nam_files_18), maxLines = 2)
        }
        WSwitch(host.params[Param.AMP_NORMALIZE] > 0.5f, T.s(R.string.normalize_model_volume), { host.setParam(Param.AMP_NORMALIZE, if (it) 1f else 0f) })
    }
}

// ------------------------------------------------------------------------------------------
// Libreria
// ------------------------------------------------------------------------------------------

/** La libreria dalla pagina Amp: a sinistra il NAM che riceve i file (e l'altro, per passarci), a destra l'elenco. */
@Composable
private fun LibraryPage(host: PlayerHost, slot: Int, ir: Boolean, onSlot: (Int) -> Unit, onClose: () -> Unit) {
    val d = wd
    val t = LocalNeu.current
    val roomy = !d.phone && !d.small
    val s = host.slots[slot]
    val other = 1 - slot
    val o = host.slots[other]
    val edge = Modifier.border(2.dp, t.washEdge, RoundedCornerShape(d.panelR))
    val onId = if (slot == 0) Param.AMP1_ON else Param.AMP2_ON
    val irId = if (slot == 0) Param.AMP1_IR_ON else Param.AMP2_IR_ON
    val on = host.params[onId] > 0.5f
    val file: @Composable () -> Unit = {
        Column {
            WText(
                (if (ir) s.irName ?: T.s(R.string.no_ir_loaded) else s.fileName ?: T.s(R.string.no_model_loaded)), d.of(16f, 21f, 17f),
                weight = FontWeight.Bold, line = d.of(20f, 27f, 21f),
            )
            WMeta(if (ir) s.irInfo else s.info)
        }
    }
    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(d.of(9.dp, 14.dp, 10.dp))) {
        if (roomy) Column(Modifier.width(414.dp).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Column(Modifier.fillMaxWidth().weight(1f).wPanel().then(edge).padding(horizontal = 20.dp, vertical = 16.dp), verticalArrangement = Arrangement.SpaceBetween) {
                if (ir) {
                    WCard(T.s(R.string.nam_model_0, slot + 1))
                    WMeta(s.fileName ?: T.s(R.string.no_model_loaded))
                    WHair()
                    IrPart(host, slot, onClose)
                } else {
                    ModelPart(host, slot, onClose)
                    WHair()
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            WSub(T.s(R.string.ir_cabinet))
                            WText(s.irName ?: T.s(R.string.no_ir_loaded), 17f, weight = FontWeight.SemiBold)
                        }
                        if (s.irName != null) IrSwitch(host, slot)
                    }
                }
            }
            Row(Modifier.fillMaxWidth().height(90.dp).wPanel().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                NavIcon(NavKind.AMP, Modifier.size(30.dp), t.ink2)
                Column(Modifier.weight(1f)) {
                    WCard(T.s(R.string.nam_model_0, other + 1), size = 23f)
                    WMeta((if (ir) o.irName else o.fileName) ?: T.s(R.string.empty))
                }
                WBtn(T.s(if (ir) R.string.ir_library else R.string.library), { onSlot(other) }, hPad = 17.dp)
            }
        } else Column(
            Modifier.width(d.of(212.dp, 236.dp)).fillMaxHeight().wPanel().then(edge).padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NavIcon(NavKind.AMP, Modifier.size(23.dp), t.primary)
                WCard("NAM ${slot + 1}", Modifier.weight(1f), size = 22f)
                if (ir) { if (s.irName != null) IrSwitch(host, slot) } else WSwitch(on, "NAM ${slot + 1}", { host.setParam(onId, if (it) 1f else 0f) })
            }
            file()
            if (ir) Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                ParamKnob(host, Specs.irLevel(slot), size = d.of(84.dp, 92.dp), enabled = host.params[irId] > 0.5f && s.irName != null)
            } else {
                if (s.slimmable) WMinis(listOf("A2-Lite", "A2-Full"), if (s.full) 1 else 0, { host.setSlotSize(slot, it == 1) }, Modifier.fillMaxWidth(), gap = 7.dp, height = 40.dp, size = 15f, fill = true)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceAround) {
                    ParamKnob(host, Specs.ampIn(slot), size = 72.dp, enabled = on)
                    ParamKnob(host, Specs.ampOut(slot), size = 72.dp, enabled = on)
                }
            }
            WHair()
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) {
                    WCard("NAM ${other + 1}", size = 18f)
                    WMeta((if (ir) o.irName else o.fileName) ?: T.s(R.string.empty))
                }
                WRound(NavKind.SWAP, T.s(R.string.switch_to_0, "NAM ${other + 1}"), { onSlot(other) }, size = 42.dp)
            }
        }
        key(slot, ir) { LibraryList(host, slot, ir, onClose, Modifier.weight(1f).fillMaxHeight().wPanel()) }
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

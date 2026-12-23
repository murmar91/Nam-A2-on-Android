@file:OptIn(ExperimentalLayoutApi::class)

package org.nama2.android.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import org.nama2.android.Block
import org.nama2.android.Choices
import org.nama2.android.Param
import org.nama2.android.Specs
import org.nama2.android.rig.Blocks
import org.nama2.android.rig.PresetKind
import org.nama2.android.rig.Topology
import kotlin.math.roundToInt
import org.nama2.android.R
import org.nama2.android.T

/** Identificatori degli effetti editabili (indice nella barra di selezione della pagina Effetti). */
object FxId {
    const val GATE = 0
    const val COMP = 1
    const val BOOST = 2
    const val DRIVE = 3
    const val EQ = 4
    const val CHORUS = 5
    const val PHASER = 6
    const val DELAY = 7
    const val REVERB = 8
    const val IR = 9
    const val PNAM = 10
    const val TREMOLO = 11
    const val WAH = 12
    const val PITCH = 13
    const val ROTARY = 14
    const val PAD = 15

    /** Split (7z31): la pagina del secondo esemplare dell'effetto f è SECOND + f (stesso ordine di Block.FX_KINDS). */
    const val SECOND = 16

    /** Blocco della pedalboard corrispondente all'effetto. */
    fun toBlock(fx: Int): Int = if (fx >= SECOND) Block.B2_BASE + (fx - SECOND) else when (fx) {
        GATE -> Block.GATE; COMP -> Block.COMP; BOOST -> Block.BOOST; DRIVE -> Block.DRIVE; EQ -> Block.EQ
        CHORUS -> Block.CHORUS; PHASER -> Block.PHASER; DELAY -> Block.DELAY; IR -> Block.IR; PNAM -> Block.PNAM; TREMOLO -> Block.TREMOLO; WAH -> Block.WAH; PITCH -> Block.PITCH; ROTARY -> Block.ROTARY; PAD -> Block.PAD; else -> Block.REVERB
    }

    /** Effetto corrispondente al blocco, -1 per i NAM. */
    fun ofBlock(b: Int): Int = if (b in Block.B2_BASE until Block.ALL) SECOND + (b - Block.B2_BASE) else when (b) {
        Block.GATE -> GATE; Block.COMP -> COMP; Block.BOOST -> BOOST; Block.DRIVE -> DRIVE; Block.EQ -> EQ
        Block.CHORUS -> CHORUS; Block.PHASER -> PHASER; Block.DELAY -> DELAY; Block.REVERB -> REVERB; Block.IR -> IR; Block.PNAM -> PNAM; Block.TREMOLO -> TREMOLO; Block.WAH -> WAH; Block.PITCH -> PITCH; Block.ROTARY -> ROTARY; Block.PAD -> PAD; else -> -1
    }
}

class FxDef(val id: Int, private val label: String, val onParam: Int, private val nameRes: Int = 0, private val suffix: String = "") {
    val name: String get() = (if (nameRes != 0) T.s(nameRes) else label) + suffix
    fun withSuffix(id: Int, onParam: Int, suffix: String) = FxDef(id, label, onParam, nameRes, suffix)
}

val FxDefs = listOf(
    FxDef(FxId.GATE, "Gate", Param.GATE_ON),
    FxDef(FxId.COMP, "Comp", Param.COMP_ON),
    FxDef(FxId.BOOST, "Boost", Param.BOOST_ON),
    FxDef(FxId.DRIVE, "Drive", Param.DRIVE_ON),
    FxDef(FxId.EQ, "EQ", Param.EQ_ON),
    FxDef(FxId.CHORUS, "Chorus", Param.CHORUS_ON),
    FxDef(FxId.PHASER, "Phaser", Param.PHASER_ON),
    FxDef(FxId.DELAY, "Delay", Param.DELAY_ON),
    FxDef(FxId.REVERB, "Reverb", Param.REVERB_ON),
    FxDef(FxId.IR, "IR", Param.IR_FX_ON),
    FxDef(FxId.PNAM, "Parametric NAM Pedal", Param.PNAM_FX_ON, R.string.block_pnam),
    FxDef(FxId.TREMOLO, "Tremolo", Param.TREMOLO_ON),
    FxDef(FxId.WAH, "Wah", Param.WAH_ON),
    FxDef(FxId.PITCH, "Pitch", Param.PITCH_ON),
    FxDef(FxId.ROTARY, "Rotary", Param.ROTARY_ON),
    FxDef(FxId.PAD, "Pad", Param.PAD_ON),
)

/** Effetti nell'ordine della pedalboard (per la barra della pagina Effetti). */
fun fxDefsInChainOrder(order: List<Int>, topo: Topology): List<FxDef> = order.mapNotNull { b ->
    val f = FxId.ofBlock(b)
    when {
        f < 0 -> null
        f >= FxId.SECOND -> FxDefs[f - FxId.SECOND].let { d -> d.withSuffix(f, Param.fx2(d.onParam), Blocks.suffix(b, topo)) }
        else -> FxDefs[f].let { d -> Blocks.suffix(b, topo).let { s -> if (s.isEmpty()) d else d.withSuffix(d.id, d.onParam, s) } }
    }
}

private fun idx(host: PlayerHost, p: Int, max: Int) = host.params[p].roundToInt().coerceIn(0, max)

/** Sottotitolo del pedale: l'impostazione più significativa. */
fun fxSub(host: PlayerHost, id: Int): String = when (id) {
    FxId.GATE -> "%.0f dB".format(host.params[Param.GATE_THRESHOLD_DB])
    FxId.COMP -> Choices.compMode[idx(host, Param.COMP_MODE, Choices.compMode.lastIndex)]
    FxId.BOOST -> Choices.boostType[idx(host, Param.BOOST_TYPE, Choices.boostType.lastIndex)]
    FxId.DRIVE -> Choices.driveType[idx(host, Param.DRIVE_TYPE, Choices.driveType.lastIndex)]
    FxId.EQ -> Choices.eqMode[idx(host, Param.EQ_MODE, 1)]
    FxId.CHORUS -> Choices.chorusMode[idx(host, Param.CHORUS_MODE, Choices.chorusMode.lastIndex)]
    FxId.PHASER -> Choices.phaserStages[idx(host, Param.PHASER_STAGES, Choices.phaserStages.lastIndex)]
    FxId.DELAY -> Choices.delayModel[idx(host, Param.DELAY_MODEL, Choices.delayModel.lastIndex)]
    FxId.REVERB -> Choices.reverbType[idx(host, Param.REVERB_TYPE, Choices.reverbType.lastIndex)]
    FxId.IR -> host.irFx.irName?.removeSuffix(".wav") ?: T.s(R.string.empty)
    FxId.PNAM -> host.pnamFx.fileName?.removeSuffix(".nam")?.removeSuffix(".pnam") ?: T.s(R.string.empty)
    FxId.TREMOLO -> Choices.tremoloWave[idx(host, Param.TREMOLO_WAVE, Choices.tremoloWave.lastIndex)]
    FxId.WAH -> Choices.wahMode[idx(host, Param.WAH_MODE, Choices.wahMode.lastIndex)]
    FxId.PITCH -> Choices.pitchMode[idx(host, Param.PITCH_MODE, Choices.pitchMode.lastIndex)]
    FxId.ROTARY -> Choices.rotarySpeed[idx(host, Param.ROTARY_SPEED, Choices.rotarySpeed.lastIndex)]
    FxId.PAD -> Choices.padMode[idx(host, Param.PAD_MODE, Choices.padMode.lastIndex)]
    else -> ""
}

internal fun slotOf(block: Int) = if (block == Block.NAM1) 0 else 1

/** Nome del modello caricato nel NAM [block] (o "vuoto"). */
private fun namModelName(host: PlayerHost, block: Int): String =
    host.slots[slotOf(block)].fileName?.removeSuffix(".nam") ?: T.s(R.string.no_model)


private fun pct(v: Float) = "${(v * 100).roundToInt()}%"

/** Tipo del pedale (seconda riga del riquadro). */
fun fxKind(host: PlayerHost, id: Int): String = when (id) {
    FxId.GATE -> T.s(R.string.threshold)
    FxId.COMP -> Choices.compMode[idx(host, Param.COMP_MODE, Choices.compMode.lastIndex)]
    FxId.EQ -> Choices.eqMode[idx(host, Param.EQ_MODE, 1)]
    else -> fxSub(host, id)
}

/** Impostazione principale del pedale (terza riga del riquadro). */
fun fxValue(host: PlayerHost, id: Int): String = when (id) {
    FxId.GATE -> "%.0f dB".format(host.params[Param.GATE_THRESHOLD_DB])
    FxId.COMP -> if (idx(host, Param.COMP_MODE, 2) != 1) "Sustain ${pct(host.params[Param.COMP_SUSTAIN])}"
    else "%.1f : 1".format(host.params[Param.COMP_RATIO])
    FxId.BOOST -> "%+.0f dB".format(host.params[Param.BOOST_GAIN_DB])
    FxId.DRIVE -> "Gain ${(host.params[Param.DRIVE_GAIN] * 10f).roundToInt()}"
    FxId.EQ -> if (idx(host, Param.EQ_MODE, 1) == 1) "%.0f Hz %+.0f dB".format(host.params[Param.EQ_P1_HZ], host.params[Param.EQ_P1_DB])
    else T.s(R.string.mids_0f_db).format(host.params[Param.EQ_MID_DB])
    FxId.CHORUS -> "Mix ${pct(host.params[Param.CHORUS_MIX])}"
    FxId.PHASER -> "Mix ${pct(host.params[Param.PHASER_MIX])}"
    // hold attivo (7z20): un loop senza fine deve vedersi anche sul riquadro, in Board e in Live
    FxId.DELAY -> if (host.delayHold) "∞ HOLD" else "%.0f ms".format(host.params[Param.DELAY_TIME_MS])
    FxId.REVERB -> T.s(R.string.level_0, pct(host.params[Param.REVERB_MIX]))
    FxId.IR -> "Mix ${pct(host.params[Param.IR_FX_MIX])}"
    FxId.PNAM -> host.pnamFx.pnam?.let { p -> p.controls.firstOrNull()?.let { c -> "${c.name} %.1f".format(host.params[Param.PNAM_FX_C0]) } } ?: ""
    FxId.TREMOLO -> "%.1f Hz".format(host.params[Param.TREMOLO_RATE_HZ])
    FxId.WAH -> (if (idx(host, Param.WAH_VOICE, 1) == 1) "${Choices.wahVoice[1]} · " else "") +
        if (idx(host, Param.WAH_MODE, 2) == 2) "Freq ${pct(host.params[Param.WAH_FREQ])}" else "Sens ${pct(host.params[Param.WAH_SENS])}"
    FxId.PITCH -> if (idx(host, Param.PITCH_MODE, 4) == 4) "%+.0f st".format(host.params[Param.PITCH_SHIFT]) else "Dry ${pct(host.params[Param.PITCH_DRY])}"
    FxId.ROTARY -> "Drive ${(host.params[Param.ROTARY_DRIVE] * 10f).roundToInt()}"
    // il congelato che suona, con il numero di strati; altrimenti la manopola Velocità/Strati del modo
    FxId.PAD -> padLayers(host).let { n ->
        if (n > 0) "❄ ×$n"
        else Specs.padSpeed(idx(host, Param.PAD_MODE, 2), host.params[Param.PAD_AUTO_ATTACK] > 0.5f).let { s -> s.format(host.params[Param.PAD_SPEED]) }
    }
    else -> ""
}

/** Le scritte di un blocco della catena: nome, tipo e impostazione principale. */
internal class BlockFace(val name: String, val kind: String, val value: String, val on: Boolean)

@Composable
internal fun blockFace(host: PlayerHost, block: Int): BlockFace {
    val d = Blocks.def(block)
    val on = host.params[d.onParam] > 0.5f
    if (d.isNam) {
        val s = host.slots[slotOf(block)]
        return BlockFace(
            name = d.name,
            kind = when {
                s.fileName == null -> "—"
                !s.slimmable -> T.s(R.string.fixed)
                s.full -> "A2-Full"
                else -> "A2-Lite"
            },
            value = s.fileName?.removeSuffix(".nam") ?: T.s(R.string.empty),
            on = on,
        )
    }
    val id = FxId.ofBlock(block)
    // secondo esemplare (split): stesse scritte, lette dai suoi parametri
    val second = remember(host) { InstanceHost(host, 1) }
    val h = if (id >= FxId.SECOND) second else host
    val k = id % FxId.SECOND
    return BlockFace(Blocks.shownName(block, host.topology), fxKind(h, k), fxValue(h, k), on)
}

/** Riquadro di un blocco della catena: pedale o NAM. Solo disegno: i tocchi li gestisce la griglia della scheda. */
@Composable
private fun BlockTile(host: PlayerHost, block: Int, modifier: Modifier) {
    val f = blockFace(host, block)
    BoardTile(name = f.name, kind = f.kind, value = f.value, on = f.on, modifier = modifier)
}

/** Barra del preset globale: nome, precedente/successivo (come un pedale), gestione. */
@Composable
fun GlobalPresetBar(host: PlayerHost, modifier: Modifier = Modifier, onManage: () -> Unit) {
    val t = LocalNeu.current
    val list = host.presets(PresetKind.GLOBAL)
    val i = list.indexOfFirst { it.id == host.activeGlobalId }
    NeuPanel(modifier, radius = 22.dp) {
        Row(Modifier.padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SmallButton("◀", T.s(R.string.previous_preset), enabled = list.isNotEmpty()) { host.stepPreset(-1) }
            Column(
                Modifier.weight(1f).clickable(role = Role.Button, onClickLabel = T.s(R.string.manage_presets), onClick = onManage),
                verticalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                NeuMeta(if (i >= 0) T.s(R.string.preset_0_1, i + 1, list.size) else T.s(R.string.global_preset))
                NeuName(
                    if (i >= 0) list[i].name else if (list.isEmpty()) T.s(R.string.no_preset_tap_save) else T.s(R.string.modified_not_saved),
                    color = if (i >= 0) t.title else t.ink,
                )
            }
            SmallButton("▶", T.s(R.string.next_preset), enabled = list.isNotEmpty()) { host.stepPreset(1) }
            NeuButton("Preset", onManage, height = 40.dp)
        }
    }
}

/** Pulsantino tondo con un simbolo di testo (frecce di spostamento, precedente/successivo). */
@Composable
fun SmallButton(symbol: String, description: String, modifier: Modifier = Modifier, enabled: Boolean = true, size: androidx.compose.ui.unit.Dp = 38.dp, onClick: () -> Unit) {
    Box(
        modifier
            .size(size)
            .neuSurface(size / 2, small = true, pad = true, border = true)
            .clickable(enabled = enabled, role = Role.Button, onClickLabel = description, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        NeuText(symbol, size = 15, weight = FontWeight.SemiBold, alpha = if (enabled) 1f else 0.35f, maxLines = 1)
    }
}

/** Collegamento fra i due NAM affiancati: serie o parallelo, con blend. */
@Composable
fun NamLinkPanel(host: PlayerHost, modifier: Modifier = Modifier) {
    val order = host.chainOrder
    // NAM separati da altri blocchi: lavorano in serie, non c'è niente da scegliere.
    if (!Blocks.namAdjacent(order)) return
    NeuWell(modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            run {
            val first = Blocks.firstNam(order)
            val second = if (first == Block.NAM1) Block.NAM2 else Block.NAM1
            val parallel = host.params[Param.AMP_ROUTING] > 0.5f
            val n1 = Blocks.def(first).name
            val n2 = Blocks.def(second).name
            NeuCardTitle(T.s(R.string.link_0_1, n1, n2))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                NeuChip(T.s(R.string.series_0_1, n1, n2), !parallel, { host.setParam(Param.AMP_ROUTING, 0f) })
                NeuChip(T.s(R.string.parallel), parallel, { host.setParam(Param.AMP_ROUTING, 1f) })
            }
            if (parallel) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    ParamKnob(host, Specs.ampParallelBlendNamed(n1, n2), size = 84.dp)
                }
            }
            }
        }
    }
}

/** Nome della scheda e frase sotto le schede. */
internal val sectionNames = listOf("Pre", "Amp", "Post")

/**
 * Pagina Board: preset globale e tre schede — Pre (prima dei NAM), Amp (i due NAM e il loro
 * collegamento), Post (dopo i NAM, più il livello di uscita). Ogni scheda è una griglia a due colonne
 * di riquadri uguali. Tocco = acceso/spento, doppio tocco = apre i controlli, tocco lungo = il riquadro si solleva e
 * si sposta dentro la sua scheda (cambia l'ordine della catena). «Setup» mostra tutta la catena: lì un blocco si toglie,
 * si rimette e si sposta anche da una scheda all'altra (le schede seguono la posizione dei NAM).
 */
@Composable
fun RigScreen(
    host: PlayerHost,
    onEditFx: (Int) -> Unit,
    onEditAmp: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    var editing by remember { mutableStateOf(false) }
    var presetDialog by remember { mutableStateOf<PresetKind?>(null) }
    var section by rememberSaveable { mutableIntStateOf(0) }
    val topo = host.topology
    val split = topo.split
    val isOn: (Int) -> Boolean = { b -> host.params[Blocks.def(b).onParam] > 0.5f }
    // split spento: la catena in fila, schede Pre/Amp/Post secondo i NAM. Split acceso (7z31): Prima, Sinistra, Destra, Mix
    val chain = topo.chain()
    val visible = (if (split) topo.blocks else chain).filter { host.isBlockPresent(it) }
    val visibleSet = visible.toSet()
    val lists: List<List<Int>> =
        if (split) listOf(Topology.PRE, Topology.LEFT, Topology.RIGHT, Topology.POST).map { sec -> topo.section(sec).filter { it in visibleSet } }
        else Blocks.sections(visible).let { listOf(it.pre, it.amp, it.post) }
    val names =
        if (split) listOf(T.s(R.string.tab_before_split), T.s(R.string.tab_left), T.s(R.string.tab_right), T.s(R.string.tab_mix))
        else sectionNames
    val last = lists.lastIndex
    val sel = section.coerceIn(0, last)
    // scorrimento orizzontale = scheda precedente / successiva (i comandi che usano già il trascinamento hanno la precedenza)
    val swipeMin = with(LocalDensity.current) { 64.dp.toPx() }

    Column(modifier.fillMaxSize().padding(horizontal = 2.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        GlobalPresetBar(host, Modifier.fillMaxWidth()) { presetDialog = PresetKind.GLOBAL }
        // scene del preset: anche qui si sceglie quale si modifica
        SceneStrip(host)

        if (editing) {
            // la pagina del Setup scorre da sola quando si trascina un pedale vicino ai bordi (ChainSetup)
            val setupScroll = rememberScrollState()
            var viewport by remember { mutableStateOf(Rect.Zero) }
            Column(
                Modifier.weight(1f).fillMaxWidth().onGloballyPositioned { viewport = it.boundsInRoot() }.verticalScroll(setupScroll),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        NeuSection(T.s(R.string.chain_order), topGap = 0.dp)
                    }
                    NeuChip(T.s(R.string.done), true, { editing = false })
                }
                // split (7z31): due lati indipendenti e un mixer
                NeuSwitchRow(T.s(R.string.split_title), split, { host.setSplit(it) }, Modifier.padding(horizontal = 4.dp))
                // split acceso: due rami L e R fra SPLIT e MIX; spento: la catena divisa in Pre, Amp e Post
                ChainSetup(host, setupScroll) { viewport }
                if (!split) NeuText(
                    T.s(R.string.nams_work_in_mono_for) + T.s(R.string.delay_reverb_mono_block_after),
                    Modifier.padding(horizontal = 4.dp), size = 12, alpha = 0.65f,
                )
                SecondPedals(host)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    NeuButton(T.s(R.string.default_order), { host.resetChainOrder() }, enabled = topo != Topology.DEFAULT)
                }
            }
        } else {
            SectionTabs(
                tabs = lists.mapIndexed { i, l -> SectionTab(names[i], "${l.count(isOn)}/${l.size}") },
                selected = sel,
                onSelect = { section = it },
            )
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NeuSection(names[sel], Modifier.weight(1f), topGap = 0.dp)
                NeuChip(T.s(R.string.board_setup), false, { editing = true })
            }
            Column(
                Modifier.weight(1f).fillMaxWidth()
                    .pointerInput(sel, last) {
                        var dx = 0f
                        detectHorizontalDragGestures(
                            onDragStart = { dx = 0f },
                            onDragEnd = {
                                if (dx <= -swipeMin) section = (sel + 1).coerceAtMost(last)
                                else if (dx >= swipeMin) section = (sel - 1).coerceAtLeast(0)
                            },
                            onDragCancel = { dx = 0f },
                            onHorizontalDrag = { _, d -> dx += d },
                        )
                    }
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // scheda Mix: i due lati del mixer, poi i pedali comuni dopo il mixer e l'uscita
                if (split && sel == last) MixerPanel(host)
                val shown = lists[sel]
                if (shown.isEmpty() && sel != last) {
                    NeuText(
                        T.s(R.string.no_blocks_in_this_tab),
                        Modifier.padding(horizontal = 6.dp, vertical = 8.dp), size = 13, alpha = 0.7f,
                    )
                } else {
                    // la scheda è una sezione della catena: il riquadro sollevato si sposta solo fra i suoi blocchi
                    val open: (Int) -> Unit = { b -> if (Block.isNam(b)) onEditAmp(slotOf(b)) else onEditFx(FxId.ofBlock(b)) }
                    val moved: (Int, Int) -> Topology? = { from, to ->
                        if (split) topo.moveAmong(shown, shown[from], to)
                        else Blocks.moveWithinSection(chain, visibleSet, shown, shown[from], to)?.let { topo.reorder(it) }
                    }
                    DragGrid(
                        count = shown.size,
                        keyOf = { shown[it] },
                        columns = 2,
                        cell = Modifier.height(boardTileHeight()),
                        draggable = true,
                        onMove = { from, to -> moved(from, to)?.let { host.applyTopology(it) } },
                        onTap = { i -> host.toggleBlock(shown[i]) },
                        onDoubleTap = { i -> open(shown[i]) },
                        tapLabel = { i -> switchLabel(host, shown[i], Blocks.shownName(shown[i], host.topology)) },
                        doubleTapLabel = { i -> T.s(R.string.open_0, Blocks.shownName(shown[i], host.topology)) },
                        canMove = { from, to -> moved(from, to) != null },
                        trailing = if (sel == last) listOf<@Composable (Modifier) -> Unit>({ m -> MasterTile(host, m) }) else emptyList(),
                    ) { i, m -> BlockTile(host, shown[i], m) }
                }
                if (!split && sel == 1) NamLinkPanel(host)
            }
        }
    }

    presetDialog?.let { kind -> PresetDialog(host, kind, onDismiss = { presetDialog = null }) }
}

/** Mixer dello split (7z31): per ogni lato livello, pan e mono/stereo. */
@Composable
private fun MixerPanel(host: PlayerHost) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            MixStrip(host, T.s(R.string.mixer_left), Param.SPLIT_LEVEL_L, Param.SPLIT_PAN_L, Param.SPLIT_STEREO_L, Modifier.weight(1f))
            MixStrip(host, T.s(R.string.mixer_right), Param.SPLIT_LEVEL_R, Param.SPLIT_PAN_R, Param.SPLIT_STEREO_R, Modifier.weight(1f))
        }
        NeuSection(T.s(R.string.after_mixer), Modifier.padding(horizontal = 4.dp))
    }
}

/** Livello di un lato del mixer: tutto a sinistra = muto. */
internal fun mixLevelSpec(id: Int) = org.nama2.android.SliderSpec(id, T.s(R.string.mix_level), -40f, 6f) { v ->
    if (v <= -39.95f) T.s(R.string.mix_muted) else "%+.1f dB".format(v)
}

/** Pan di un lato del mixer. */
internal fun mixPanSpec(id: Int) = org.nama2.android.SliderSpec(id, T.s(R.string.mix_pan), -1f, 1f) { v -> panText(v) }

/** Un lato del mixer: livello (in fondo = muto), pan a bilanciamento, stereo o mono. */
@Composable
private fun MixStrip(host: PlayerHost, title: String, level: Int, pan: Int, stereo: Int, modifier: Modifier) {
    val levelSpec = mixLevelSpec(level)
    val panSpec = mixPanSpec(pan)
    NeuWell(modifier) {
        Column(
            Modifier.fillMaxWidth().padding(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            NeuCardTitle(title)
            ParamKnob(host, levelSpec, size = 76.dp)
            // doppio tocco sul pan: dal lato di partenza al centro, poi all'altro lato, poi di nuovo al lato di partenza
            val home = org.nama2.android.Param.DEFAULTS[pan]
            ParamKnob(host, panSpec, size = 76.dp, onDoubleTap = { host.setParam(pan, panDoubleTap(host.params[pan], home)) })
            NeuChoiceRow(
                listOf(T.s(R.string.mix_stereo), T.s(R.string.mix_mono)),
                if (host.params[stereo] > 0.5f) 0 else 1,
                { i -> host.setParam(stereo, if (i == 0) 1f else 0f) },
            )
        }
    }
}

/** Il valore del pan dopo un doppio tocco: casa → centro → lato opposto → casa; da qualsiasi altro valore, al centro. */
internal fun panDoubleTap(now: Float, home: Float): Float = when {
    kotlin.math.abs(now - home) < 0.005f -> 0f
    kotlin.math.abs(now) < 0.005f -> -home
    kotlin.math.abs(now + home) < 0.005f -> home
    else -> 0f
}

/** Pan: «L 100» … «Centro» … «R 100». */
internal fun panText(v: Float): String {
    val n = (kotlin.math.abs(v) * 100f).roundToInt()
    return when {
        n == 0 -> T.s(R.string.pan_center)
        v < 0f -> T.s(R.string.pan_left_0, n)
        else -> T.s(R.string.pan_right_0, n)
    }
}

/** Secondi esemplari degli effetti non ancora sulla Board (split, 7z31): un tocco li aggiunge. */
@Composable
private fun SecondPedals(host: PlayerHost) {
    val missing = Blocks.counterparts(host.topology) { host.isBlockPresent(it) }
    if (missing.isEmpty()) return
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        NeuSection(T.s(R.string.second_pedals), Modifier.padding(horizontal = 4.dp))
        FlowRow(
            Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            missing.forEach { c ->
                val name = Blocks.def(Block.kindOf(c.block)).name + if (host.topology.split) (if (c.section == Topology.LEFT) " L" else " R") else " 2"
                NeuChip("+ $name", false, { host.addSecond(c.block, c.section) })
            }
        }
    }
}

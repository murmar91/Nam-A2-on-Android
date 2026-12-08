@file:OptIn(ExperimentalLayoutApi::class)

package org.nama2.android.ui

import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.zIndex
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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

    /** Blocco della pedalboard corrispondente all'effetto. */
    fun toBlock(fx: Int): Int = when (fx) {
        GATE -> Block.GATE; COMP -> Block.COMP; BOOST -> Block.BOOST; DRIVE -> Block.DRIVE; EQ -> Block.EQ
        CHORUS -> Block.CHORUS; PHASER -> Block.PHASER; DELAY -> Block.DELAY; IR -> Block.IR; PNAM -> Block.PNAM; TREMOLO -> Block.TREMOLO; WAH -> Block.WAH; PITCH -> Block.PITCH; ROTARY -> Block.ROTARY; PAD -> Block.PAD; else -> Block.REVERB
    }

    /** Effetto corrispondente al blocco, -1 per i NAM. */
    fun ofBlock(b: Int): Int = when (b) {
        Block.GATE -> GATE; Block.COMP -> COMP; Block.BOOST -> BOOST; Block.DRIVE -> DRIVE; Block.EQ -> EQ
        Block.CHORUS -> CHORUS; Block.PHASER -> PHASER; Block.DELAY -> DELAY; Block.REVERB -> REVERB; Block.IR -> IR; Block.PNAM -> PNAM; Block.TREMOLO -> TREMOLO; Block.WAH -> WAH; Block.PITCH -> PITCH; Block.ROTARY -> ROTARY; Block.PAD -> PAD; else -> -1
    }
}

class FxDef(val id: Int, val name: String, val onParam: Int)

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
    FxDef(FxId.PNAM, "NAM Pedal", Param.PNAM_FX_ON),
    FxDef(FxId.TREMOLO, "Tremolo", Param.TREMOLO_ON),
    FxDef(FxId.WAH, "Wah", Param.WAH_ON),
    FxDef(FxId.PITCH, "Pitch", Param.PITCH_ON),
    FxDef(FxId.ROTARY, "Rotary", Param.ROTARY_ON),
    FxDef(FxId.PAD, "Pad", Param.PAD_ON),
)

/** Effetti nell'ordine della pedalboard (per la barra della pagina Effetti). */
fun fxDefsInChainOrder(order: List<Int>): List<FxDef> = order.mapNotNull { b -> FxId.ofBlock(b).takeIf { it >= 0 }?.let { FxDefs[it] } }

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

private fun slotOf(block: Int) = if (block == Block.NAM1) 0 else 1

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

/** Riquadro di un blocco della catena: pedale o NAM. Solo disegno: i tocchi li gestisce la griglia della scheda. */
@Composable
private fun BlockTile(host: PlayerHost, block: Int, modifier: Modifier) {
    val d = Blocks.def(block)
    val on = host.params[d.onParam] > 0.5f
    if (d.isNam) {
        val s = host.slots[slotOf(block)]
        BoardTile(
            name = d.name,
            kind = when {
                s.fileName == null -> "—"
                !s.slimmable -> T.s(R.string.fixed)
                s.full -> "A2-Full"
                else -> "A2-Lite"
            },
            value = s.fileName?.removeSuffix(".nam") ?: T.s(R.string.empty),
            on = on, modifier = modifier,
        )
    } else {
        val id = FxId.ofBlock(block)
        BoardTile(name = d.name, kind = fxKind(host, id), value = fxValue(host, id), on = on, modifier = modifier)
    }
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
    NeuWell(modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (!Blocks.namAdjacent(order)) {
                NeuCardTitle(T.s(R.string.nam_1_nam_2))
                NeuText(
                    T.s(R.string.they_are_separated_by_other) +
                        T.s(R.string.order_arrows_use_them_in),
                    size = 12, alpha = 0.7f,
                )
            } else {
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
                    ParamKnob(host, Specs.ampParallelBlend, size = 84.dp)
                    NeuText(
                        T.s(R.string.left_only_0_center_both, n1, n2),
                        Modifier.weight(1f), size = 12, alpha = 0.7f,
                    )
                }
            } else {
                NeuText(T.s(R.string.s_0_feeds_into_1, n1, n2), size = 12, alpha = 0.7f)
            }
            }
        }
    }
}

/**
 * Modalità "Riordina" in stile pedalboard: i blocchi della catena sono pedali compatti (stessi colori
 * dello smalto) disposti nell'ordine del segnale, da sinistra a destra e dall'alto in basso. Si tiene
 * premuto un pedale e lo si trascina: una barra mostra dove verrà inserito, al rilascio la catena si
 * riordina. I NAM hanno il bordo evidenziato.
 */
@Composable
private fun ChainReorder(host: PlayerHost, order: List<Int>, stereo: List<Boolean>, columns: Int) {
    val t = LocalNeu.current
    val classic = t.skin.classic
    val bounds = remember { mutableStateMapOf<Int, Rect>() }
    var dragged by remember { mutableStateOf<Int?>(null) }
    var pointer by remember { mutableStateOf(Offset.Zero) }
    var insert by remember { mutableIntStateOf(-1) }
    var boxOrigin by remember { mutableStateOf(Offset.Zero) }
    // un tocco lungo che diventa trascinamento non deve anche accendere/spegnere il blocco
    var pressAt by remember { mutableStateOf(0L) }
    var dragAt by remember { mutableStateOf(0L) }
    val curOrder by rememberUpdatedState(order)
    val density = LocalDensity.current

    /** Posizione (0..n) davanti alla quale inserire, per il puntatore [p] in coordinate della finestra. */
    fun insertAt(p: Offset): Int {
        val ord = curOrder
        var best = -1
        var bestD = Float.MAX_VALUE
        ord.forEachIndexed { i, b ->
            val r = bounds[b] ?: return@forEachIndexed
            val dx = p.x - r.center.x
            val dy = p.y - r.center.y
            // la riga conta più della colonna
            val d = dx * dx + dy * dy * 4f
            if (d < bestD) { bestD = d; best = i }
        }
        if (best < 0) return -1
        val r = bounds[ord[best]] ?: return -1
        return if (p.x < r.center.x) best else best + 1
    }

    Box(Modifier.fillMaxWidth().onGloballyPositioned { boxOrigin = it.positionInRoot() }) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            order.chunked(columns).forEachIndexed { rowIdx, row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    row.forEachIndexed { colIdx, b ->
                        val i = rowIdx * columns + colIdx
                        val d = Blocks.def(b)
                        val on = host.params[d.onParam] > 0.5f
                        val present = host.isBlockPresent(b)
                        val (base, fg) = enamel(t.skin, d.name)
                        val shape = RoundedCornerShape(12.dp)
                        val isDrag = dragged == b
                        Box(
                            Modifier
                                .weight(1f)
                                .height(64.dp)
                                // tolto dalla catena: colore spento
                                .alpha(if (isDrag) 0.3f else if (present) 1f else 0.32f)
                                .onGloballyPositioned { bounds[b] = it.boundsInRoot() }
                                .then(
                                    if (!present) Modifier.background(t.ink.copy(alpha = 0.10f), shape).border(1.dp, t.ink.copy(alpha = 0.35f), shape)
                                    else if (classic) Modifier.enamelBody(d.name, on) else Modifier.background(t.surfaceVar, shape),
                                )
                                .then(if (d.isNam && present) Modifier.border(2.dp, t.primary, shape) else Modifier)
                                .pointerInput(b, present) {
                                    detectTapGestures(
                                        onPress = { pressAt = System.currentTimeMillis() },
                                        onTap = { if (dragAt < pressAt) host.setBlockPresent(b, !present) },
                                    )
                                }
                                .pointerInput(b) {
                                    detectDragGesturesAfterLongPress(
                                        onDragStart = { off ->
                                            val r = bounds[b] ?: return@detectDragGesturesAfterLongPress
                                            dragAt = System.currentTimeMillis()
                                            dragged = b
                                            pointer = r.topLeft + off
                                            insert = insertAt(pointer)
                                        },
                                        onDrag = { change, amount ->
                                            change.consume()
                                            pointer += amount
                                            insert = insertAt(pointer)
                                        },
                                        onDragEnd = {
                                            val from = curOrder.indexOf(b)
                                            var to = insert
                                            if (to >= 0 && from >= 0) {
                                                if (to > from) to -= 1
                                                val n = Blocks.moveTo(curOrder, b, to)
                                                if (n != curOrder) host.applyOrder(n)
                                            }
                                            dragged = null; insert = -1
                                        },
                                        onDragCancel = { dragged = null; insert = -1 },
                                    )
                                }
                                .semantics { contentDescription = d.name; stateDescription = if (present) T.s(R.string.in_chain) else T.s(R.string.removed_from_chain) },
                        ) {
                            PedalFace(d.name, if (classic && present) fg else t.ink, d.isNam, stereo[i], i + 1, on && present)
                            // barra di inserimento davanti a questo pedale (o dopo l'ultimo)
                            if (dragged != null && insert == i) {
                                Box(Modifier.align(Alignment.CenterStart).offset(x = (-7).dp).width(4.dp).fillMaxHeight().background(t.primary, RoundedCornerShape(2.dp)))
                            }
                            if (dragged != null && insert == order.size && i == order.lastIndex) {
                                Box(Modifier.align(Alignment.CenterEnd).offset(x = 7.dp).width(4.dp).fillMaxHeight().background(t.primary, RoundedCornerShape(2.dp)))
                            }
                        }
                    }
                    repeat(columns - row.size) { Box(Modifier.weight(1f)) }
                }
            }
        }
        // pedale sollevato che segue il dito
        dragged?.let { b ->
            val r = bounds[b]
            if (r != null) {
                val d = Blocks.def(b)
                val on = host.params[d.onParam] > 0.5f
                val shape = RoundedCornerShape(12.dp)
                val (_, fg) = enamel(t.skin, d.name)
                val w = with(density) { r.width.toDp() }
                val h = with(density) { r.height.toDp() }
                Box(
                    Modifier
                        .offset { IntOffset((pointer.x - boxOrigin.x - r.width / 2).roundToInt(), (pointer.y - boxOrigin.y - r.height / 2).roundToInt()) }
                        .size(w, h)
                        .zIndex(10f)
                        .graphicsLayer { scaleX = 1.06f; scaleY = 1.06f; shadowElevation = 24f }
                        .then(if (classic) Modifier.enamelBody(d.name, on) else Modifier.background(t.surfaceVar, shape))
                        .then(if (d.isNam) Modifier.border(2.dp, t.primary, shape) else Modifier),
                ) {
                    val idx = order.indexOf(b)
                    PedalFace(d.name, if (classic) fg else t.ink, d.isNam, stereo.getOrElse(idx) { false }, idx + 1, on)
                }
            }
        }
    }
}

/** Contenuto compatto di un pedale nella modalità Riordina: numero, nome, mono/stereo. */
@Composable
private fun PedalFace(name: String, fg: androidx.compose.ui.graphics.Color, isNam: Boolean, stereo: Boolean, number: Int, on: Boolean) {
    Column(
        Modifier.fillMaxSize().padding(horizontal = 6.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        NeuText("$number", size = 10, alpha = 0.7f, maxLines = 1, color = fg)
        NeuTileName(name, color = fg, alpha = if (on) 1f else 0.65f, size = 16)
        NeuText(if (stereo) "stereo" else "mono", size = 10, alpha = 0.7f, maxLines = 1, color = fg)
    }
}

/** Nome della scheda e frase sotto le schede. */
private val sectionNames = listOf("Pre", "Amp", "Post")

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
    landscape: Boolean,
    onEditFx: (Int) -> Unit,
    onEditAmp: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    var editing by remember { mutableStateOf(false) }
    var presetDialog by remember { mutableStateOf<PresetKind?>(null) }
    var section by rememberSaveable { mutableIntStateOf(0) }
    val order = host.chainOrder
    val stereo = Blocks.stereoAfter(order) { b -> host.params[Blocks.def(b).onParam] > 0.5f }
    // i blocchi tolti nella vista Setup non compaiono nelle schede
    val visible = order.filter { host.isBlockPresent(it) }
    val visibleSet = visible.toSet()
    val sec = Blocks.sections(visible)
    val lists = listOf(sec.pre, sec.amp, sec.post)
    val sel = section.coerceIn(0, 2)
    // scorrimento orizzontale = scheda precedente / successiva (i comandi che usano già il trascinamento hanno la precedenza)
    val swipeMin = with(LocalDensity.current) { 64.dp.toPx() }

    Column(modifier.fillMaxSize().padding(horizontal = 2.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        GlobalPresetBar(host, Modifier.fillMaxWidth()) { presetDialog = PresetKind.GLOBAL }
        // scene del preset: anche qui si sceglie quale si modifica
        SceneStrip(host)

        if (editing) {
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        NeuSection(T.s(R.string.chain_order), topGap = 0.dp)
                        NeuText(T.s(R.string.arrows_move_nams_are_highlighted), size = 11, alpha = 0.7f, maxLines = 3)
                    }
                    NeuChip(T.s(R.string.done), true, { editing = false })
                }
                ChainReorder(host, order, stereo, if (landscape) 4 else 3)
                NeuText(
                    T.s(R.string.nams_work_in_mono_for) +
                        T.s(R.string.delay_reverb_mono_block_after),
                    Modifier.padding(horizontal = 4.dp), size = 12, alpha = 0.65f,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    NeuButton(T.s(R.string.default_order), { host.resetChainOrder() }, enabled = order != Block.DEFAULT_ORDER)
                }
            }
        } else {
            SectionTabs(
                tabs = lists.mapIndexed { i, l ->
                    SectionTab(sectionNames[i], "${l.count { b -> host.params[Blocks.def(b).onParam] > 0.5f }}/${l.size}")
                },
                selected = sel,
                onSelect = { section = it },
            )
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NeuSection(sectionNames[sel], Modifier.weight(1f), topGap = 0.dp)
                NeuChip(T.s(R.string.board_setup), false, { editing = true })
            }
            Column(
                Modifier.weight(1f).fillMaxWidth()
                    .pointerInput(sel) {
                        var dx = 0f
                        detectHorizontalDragGestures(
                            onDragStart = { dx = 0f },
                            onDragEnd = {
                                if (dx <= -swipeMin) section = (sel + 1).coerceAtMost(2)
                                else if (dx >= swipeMin) section = (sel - 1).coerceAtLeast(0)
                            },
                            onDragCancel = { dx = 0f },
                            onHorizontalDrag = { _, d -> dx += d },
                        )
                    }
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val shown = lists[sel]
                if (shown.isEmpty() && sel != 2) {
                    NeuText(
                        T.s(R.string.no_blocks_in_this_tab),
                        Modifier.padding(horizontal = 6.dp, vertical = 8.dp), size = 13, alpha = 0.7f,
                    )
                } else {
                    // la scheda è una sezione della catena: il riquadro sollevato si sposta solo fra i suoi blocchi
                    val open: (Int) -> Unit = { b -> if (Block.isNam(b)) onEditAmp(slotOf(b)) else onEditFx(FxId.ofBlock(b)) }
                    DragGrid(
                        count = shown.size,
                        keyOf = { shown[it] },
                        columns = 2,
                        cell = Modifier.height(if (landscape) 120.dp else if (LocalNeu.current.skin.classic) 148.dp else 136.dp),
                        draggable = true,
                        onMove = { from, to -> Blocks.moveWithinSection(order, visibleSet, shown, shown[from], to)?.let { host.applyOrder(it) } },
                        onTap = { i -> host.toggleBlock(shown[i]) },
                        onDoubleTap = { i -> open(shown[i]) },
                        tapLabel = { i -> switchLabel(host, shown[i], Blocks.def(shown[i]).name) },
                        doubleTapLabel = { i -> T.s(R.string.open_0, Blocks.def(shown[i]).name) },
                        canMove = { from, to -> Blocks.moveWithinSection(order, visibleSet, shown, shown[from], to) != null },
                        trailing = if (sel == 2) listOf<@Composable (Modifier) -> Unit>({ m -> MasterTile(host, m) }) else emptyList(),
                    ) { i, m -> BlockTile(host, shown[i], m) }
                }
                if (sel == 1) NamLinkPanel(host)
            }
        }
    }

    presetDialog?.let { kind -> PresetDialog(host, kind, onDismiss = { presetDialog = null }) }
}

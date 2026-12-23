@file:OptIn(ExperimentalLayoutApi::class)

package org.nama2.android.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.nama2.android.Block
import org.nama2.android.Choices
import org.nama2.android.rig.EqResponse
import org.nama2.android.Param
import org.nama2.android.Specs
import org.nama2.android.Stat
import org.nama2.android.rig.Blocks
import org.nama2.android.rig.GateCalibration
import org.nama2.android.rig.PresetKind
import org.nama2.android.pad.PadMode
import kotlin.math.abs
import kotlin.math.roundToInt
import org.nama2.android.R
import org.nama2.android.T

/** Dimensione delle manopole in base a quante ne servono e all'orientamento. */
private fun knobSize(count: Int, landscape: Boolean): Dp = when {
    landscape -> if (count <= 3) 96.dp else 84.dp
    else -> if (count <= 3) 104.dp else 80.dp
}

@Composable
private fun KnobGrid(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    FlowRow(
        modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) { content() }
}

/**
 * Cornice comune di un effetto: intestazione con interruttore, colonna "scelte" e area manopole.
 * In verticale tutto in colonna (scorre la pagina); in orizzontale due colonne affiancate.
 */
@Composable
private fun FxFrame(
    host: PlayerHost,
    title: String,
    onParam: Int?,
    landscape: Boolean,
    left: @Composable ColumnScope.() -> Unit,
    knobs: @Composable () -> Unit,
) {
    val on = onParam?.let { host.params[it] > 0.5f } ?: true
    val block = Blocks.all.firstOrNull { it.onParam == onParam }?.id
    // split (7z31): secondo esemplare, e la copia delle impostazioni sull'altro (se l'altro c'è sulla Board)
    val inst = host.inst
    val second = block?.let { Block.secondOf(it) }?.takeIf { it in Blocks.SECOND_READY }
    val copyTo = when {
        second == null -> null
        inst == 1 -> block
        host.isBlockPresent(second) -> second
        else -> null
    }
    var presets by remember { mutableStateOf(false) }
    if (presets && block != null) PresetDialog(host, PresetKind.EFFECT, block, onDismiss = { presets = false })
    // Titolo della pagina su una riga tutta sua (§7z30): grande, non si tronca più accanto a Preset e all'interruttore
    val head: @Composable () -> Unit = {
        Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            NeuPageTitle(title + (block?.let { Blocks.suffix(if (inst == 1) Block.secondOf(it) else it, host.topology) } ?: ""), Modifier.fillMaxWidth(), size = if (landscape) 32 else 40)
            if (block != null || onParam != null) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (block != null) NeuChip("Preset", false, { presets = true })
                    if (block != null && copyTo != null) {
                        NeuChip(T.s(R.string.copy_to_0, Blocks.shownName(copyTo, host.topology)), false, { host.copyEffect(block, inst) })
                    }
                    Spacer(Modifier.weight(1f))
                    if (onParam != null) {
                        // stessa larghezza acceso o spento: la spia dell'interruttore non si sposta
                        NeuLabel(
                            if (on) T.s(R.string.on) else T.s(R.string.off), alpha = 0.7f, textAlign = TextAlign.End,
                            reserve = listOf(T.s(R.string.on), T.s(R.string.off)),
                        )
                        NeuSwitch(on, { host.setParam(onParam, if (it) 1f else 0f) })
                    }
                }
            }
        }
    }
    if (landscape) {
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Column(
                Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) { head(); left() }
            Box(
                Modifier.weight(1.15f).fillMaxHeight().verticalScroll(rememberScrollState()),
                contentAlignment = Alignment.Center,
            ) { knobs() }
        }
    } else {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            head(); left(); knobs()
        }
    }
}

/** Spiegazione piccola. Con [reserve] (le altre spiegazioni che quel posto può mostrare) ha sempre l'altezza della più lunga. */
@Composable
private fun Hint(text: String, reserve: List<String> = emptyList()) =
    NeuText(text, Modifier.padding(horizontal = 4.dp), size = 12, alpha = 0.65f, reserve = reserve, reserveAlign = Alignment.TopStart)

@Composable
private fun choiceRow(host: PlayerHost, options: List<String>, param: Int, onChanged: () -> Unit = {}) {
    NeuChoiceRow(options, host.params[param].roundToInt().coerceIn(0, options.lastIndex), { i ->
        host.setParam(param, i.toFloat()); onChanged()
    })
}

/** Pannello dell'effetto [selected] (senza barra di selezione): lo usa anche la modalità Live. */
@Composable
internal fun FxPage(host: PlayerHost, selected: Int, landscape: Boolean) {
    // secondo esemplare (split, 7z31): la stessa pagina, con i parametri dell'altro esemplare
    if (selected >= FxId.SECOND) {
        val second = remember(host) { InstanceHost(host, 1) }
        FxPage(second, selected - FxId.SECOND, landscape)
        return
    }
    when (selected) {
        FxId.GATE -> GatePage(host, landscape)
        FxId.COMP -> CompPage(host, landscape)
        FxId.BOOST -> BoostPage(host, landscape)
        FxId.DRIVE -> DrivePage(host, landscape)
        FxId.EQ -> EqPage(host, landscape)
        FxId.CHORUS -> ChorusPage(host, landscape)
        FxId.PHASER -> PhaserPage(host, landscape)
        FxId.DELAY -> DelayPage(host, landscape)
        FxId.REVERB -> ReverbPage(host, landscape)
        FxId.IR -> IrPage(host, landscape)
        FxId.PNAM -> PnamPage(host, landscape)
        FxId.TREMOLO -> TremoloPage(host, landscape)
        FxId.WAH -> WahPage(host, landscape)
        FxId.PITCH -> PitchPage(host, landscape)
        FxId.ROTARY -> RotaryPage(host, landscape)
        FxId.PAD -> PadPage(host, landscape)
    }
}

/** Pagina Effetti: barra di selezione + pannello dell'effetto scelto. */
@Composable
fun FxScreen(
    host: PlayerHost,
    selected: Int,
    onSelect: (Int) -> Unit,
    landscape: Boolean,
    modifier: Modifier = Modifier,
) {
    val body: @Composable () -> Unit = { FxPage(host, selected, landscape) }
    Column(modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 2.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            fxDefsInChainOrder(host.topology.blocks.filter { it < Block.COUNT || host.isBlockPresent(it) }, host.topology)
                .forEach { d -> NeuChip(d.name, selected == d.id, { onSelect(d.id) }) }
        }
        if (landscape) Box(Modifier.weight(1f).fillMaxWidth()) { body() }
        else Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) { body() }
    }
}

// ---------------------------------------------------------------------------------------- pagine

@Composable
private fun GatePage(host: PlayerHost, landscape: Boolean) {
    val on = host.params[Param.GATE_ON] > 0.5f
    val open = host.stats[Stat.GATE_OPEN] > 0.5f
    val ks = knobSize(3, landscape)
    var calibrating by remember { mutableStateOf(false) }
    if (calibrating) GateCalibrationDialog(host) { calibrating = false }
    FxFrame(host, "Noise Gate", Param.GATE_ON, landscape,
        left = {
            Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Led(open && on, size = 10.dp)
                NeuText(if (!on) T.s(R.string.gate_off) else if (open) T.s(R.string.gate_open) else T.s(R.string.gate_closed), size = 14, weight = FontWeight.Medium, maxLines = 1)
            }
            NeuButton(T.s(R.string.gate_auto), { calibrating = true }, enabled = host.running)
            Hint(
                if (host.running) T.s(R.string.gate_auto_start_hint) else T.s(R.string.gate_auto_needs_engine),
                listOf(T.s(R.string.gate_auto_start_hint), T.s(R.string.gate_auto_needs_engine)),
            )
        },
        knobs = {
            KnobGrid {
                ParamKnob(host, Specs.inputGain, size = ks)
                ParamKnob(host, Specs.gateThreshold, size = ks, enabled = on)
                ParamKnob(host, Specs.gateRelease, size = ks, enabled = on)
            }
        })
}

@Composable
private fun CompPage(host: PlayerHost, landscape: Boolean) {
    val on = host.params[Param.COMP_ON] > 0.5f
    val mode = host.params[Param.COMP_MODE].roundToInt().coerceIn(0, Choices.compMode.lastIndex)
    val advanced = mode == 1
    FxFrame(host, T.s(R.string.compressor), Param.COMP_ON, landscape,
        left = {
            choiceRow(host, Choices.compMode, Param.COMP_MODE)
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NeuLabel("GR", Modifier.width(30.dp))
                NeuBar((host.grLevel / 24f).coerceIn(0f, 1f), Modifier.weight(1f))
                NeuText("−%.1f dB".format(host.grLevel), Modifier.width(66.dp), size = 12, maxLines = 1, textAlign = TextAlign.End)
            }
            if (!advanced) {
                if (mode == 2) Hint(T.s(R.string.dcomp_pick_attack_comes_through))
            } else {
                CompCurve(host)
            }
        },
        knobs = {
            KnobGrid {
                if (!advanced) {
                    val ks = knobSize(3, landscape)
                    ParamKnob(host, Specs.compSustain, size = ks, enabled = on)
                    ParamKnob(host, Specs.compLevel, size = ks, enabled = on)
                    ParamKnob(host, Specs.compBlend, size = ks, enabled = on)
                } else {
                    val ks = if (landscape) 72.dp else 78.dp
                    listOf(
                        Specs.compThreshold, Specs.compRatio, Specs.compAttack, Specs.compRelease,
                        Specs.compKnee, Specs.compMakeup, Specs.compMix, Specs.compScHpf,
                    ).forEach { ParamKnob(host, it, size = ks, enabled = on) }
                }
            }
        })
}

/** Curva di trasferimento del compressore (ingresso/uscita in dB, -60..0). */
@Composable
private fun CompCurve(host: PlayerHost) {
    val t = LocalNeu.current
    val thr = host.params[Param.COMP_THRESHOLD_DB]
    val ratio = host.params[Param.COMP_RATIO]
    val knee = host.params[Param.COMP_KNEE_DB]
    NeuWell(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Canvas(Modifier.size(110.dp).background(t.bg, RoundedCornerShape(14.dp))) {
                val w = size.width
                val h = size.height
                fun y(db: Float) = h - ((db + 60f) / 60f).coerceIn(0f, 1f) * h
                fun x(db: Float) = ((db + 60f) / 60f) * w
                drawLine(
                    t.secondary.copy(alpha = 0.6f), Offset(0f, h), Offset(w, 0f), 1.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 4.dp.toPx())),
                )
                val path = Path()
                for (i in 0..60) {
                    val xin = -60f + i
                    val out = compressorOutDb(xin, thr, ratio, knee)
                    if (i == 0) path.moveTo(x(xin), y(out)) else path.lineTo(x(xin), y(out))
                }
                drawPath(path, t.primary, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                NeuSubTitle(T.s(R.string.curve))
                NeuText(T.s(R.string.threshold_0f_db).format(thr), size = 13)
                NeuText(if (ratio >= 29.5f) T.s(R.string.ratio_1) else T.s(R.string.ratio_1f_1).format(ratio), size = 13)
                NeuText(T.s(R.string.knee_0f_db).format(knee), size = 13)
            }
        }
    }
}

/** Uscita statica di un compressore con ginocchio morbido (Giannoulis et al.). */
internal fun compressorOutDb(x: Float, thr: Float, ratio: Float, knee: Float): Float {
    val over = x - thr
    return when {
        2f * over < -knee -> x
        knee > 0f && 2f * abs(over) <= knee -> x + (1f / ratio - 1f) * (over + knee / 2f) * (over + knee / 2f) / (2f * knee)
        else -> thr + over / ratio
    }
}

@Composable
private fun BoostPage(host: PlayerHost, landscape: Boolean) {
    FxFrame(host, "Boost", Param.BOOST_ON, landscape,
        left = {
            choiceRow(host, Choices.boostType, Param.BOOST_TYPE)
            Hint(T.s(R.string.clean_clean_gain_treble_lifts))
        },
        knobs = { KnobGrid { ParamKnob(host, Specs.boostGain, size = knobSize(1, landscape), enabled = host.params[Param.BOOST_ON] > 0.5f) } })
}

@Composable
private fun DrivePage(host: PlayerHost, landscape: Boolean) {
    val on = host.params[Param.DRIVE_ON] > 0.5f
    val ks = knobSize(4, landscape)
    FxFrame(host, T.s(R.string.drive_saturation), Param.DRIVE_ON, landscape,
        left = {
            choiceRow(host, Choices.driveType, Param.DRIVE_TYPE)
        },
        knobs = {
            KnobGrid {
                ParamKnob(host, Specs.driveGain, size = ks, enabled = on)
                ParamKnob(host, Specs.driveTone, size = ks, enabled = on)
                ParamKnob(host, Specs.driveLevel, size = ks, enabled = on)
                ParamKnob(host, Specs.driveMix, size = ks, enabled = on)
            }
        })
}

@Composable
private fun EqPage(host: PlayerHost, landscape: Boolean) {
    val on = host.params[Param.EQ_ON] > 0.5f
    val parametric = host.params[Param.EQ_MODE] > 0.5f
    val ks = knobSize(4, landscape)
    FxFrame(host, T.s(R.string.equalizer), Param.EQ_ON, landscape,
        left = {
            choiceRow(host, Choices.eqMode, Param.EQ_MODE)
            if (parametric) {
                EqCurve(host, on)
            } else Hint(T.s(R.string.bass_at_120_hz_mids))
        },
        knobs = {
            if (!parametric) KnobGrid {
                ParamKnob(host, Specs.eqBass, size = ks, enabled = on)
                ParamKnob(host, Specs.eqMid, size = ks, enabled = on)
                ParamKnob(host, Specs.eqMidHz, size = ks, enabled = on)
                ParamKnob(host, Specs.eqTreble, size = ks, enabled = on)
            } else Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                KnobGrid {
                    ParamKnob(host, Specs.eqHpf, size = ks, enabled = on)
                    ParamKnob(host, Specs.eqLsDb, size = ks, enabled = on)
                    ParamKnob(host, Specs.eqLsHz, size = ks, enabled = on)
                    ParamKnob(host, Specs.eqLevel, size = ks, enabled = on)
                }
                KnobGrid {
                    ParamKnob(host, Specs.eqP1Db, size = ks, enabled = on)
                    ParamKnob(host, Specs.eqP1Hz, size = ks, enabled = on)
                    ParamKnob(host, Specs.eqP1Q, size = ks, enabled = on)
                }
                KnobGrid {
                    ParamKnob(host, Specs.eqP2Db, size = ks, enabled = on)
                    ParamKnob(host, Specs.eqP2Hz, size = ks, enabled = on)
                    ParamKnob(host, Specs.eqP2Q, size = ks, enabled = on)
                }
                KnobGrid {
                    ParamKnob(host, Specs.eqHsDb, size = ks, enabled = on)
                    ParamKnob(host, Specs.eqHsHz, size = ks, enabled = on)
                    ParamKnob(host, Specs.eqLpf, size = ks, enabled = on)
                }
            }
        })
}

/** Curva di risposta dell'EQ parametrico (20 Hz–20 kHz in scala log, ±18 dB). */
@Composable
private fun EqCurve(host: PlayerHost, on: Boolean) {
    val t = LocalNeu.current
    val q = host.params
    val settings = EqResponse.Settings(
        q[Param.EQ_HPF_HZ], q[Param.EQ_LPF_HZ], q[Param.EQ_LS_HZ], q[Param.EQ_LS_DB],
        q[Param.EQ_P1_HZ], q[Param.EQ_P1_DB], q[Param.EQ_P1_Q], q[Param.EQ_P2_HZ], q[Param.EQ_P2_DB], q[Param.EQ_P2_Q],
        q[Param.EQ_HS_HZ], q[Param.EQ_HS_DB], q[Param.EQ_LEVEL_DB],
    )
    val pts = EqResponse.curve(settings)
    NeuWell(Modifier.fillMaxWidth()) {
        Canvas(Modifier.fillMaxWidth().height(110.dp).padding(8.dp)) {
            val w = size.width
            val h = size.height
            fun y(db: Float) = h / 2f - (db.coerceIn(-18f, 18f) / 18f) * (h / 2f)
            drawLine(t.secondary.copy(alpha = 0.6f), Offset(0f, y(0f)), Offset(w, y(0f)), 1.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 4.dp.toPx())))
            val path = Path()
            pts.forEachIndexed { i, db ->
                val x = w * i / (pts.size - 1f)
                if (i == 0) path.moveTo(x, y(db)) else path.lineTo(x, y(db))
            }
            drawPath(path, if (on) t.primary else t.secondary, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

@Composable
private fun PitchPage(host: PlayerHost, landscape: Boolean) {
    val on = host.params[Param.PITCH_ON] > 0.5f
    val mode = host.params[Param.PITCH_MODE].roundToInt().coerceIn(0, Choices.pitchMode.lastIndex)
    val ks = knobSize(5, landscape)
    FxFrame(host, "Pitch", Param.PITCH_ON, landscape,
        left = {
            choiceRow(host, Choices.pitchMode, Param.PITCH_MODE)
            Hint(T.s(listOf(R.string.pitch_hint_poly, R.string.pitch_hint_octave, R.string.pitch_hint_classic, R.string.pitch_hint_drive, R.string.pitch_hint_shifter)[mode]))
            // Poly: il pulito può passare da Attack e Filter (come il tasto Dry FX dei generatori polifonici)
            if (mode == 0) choiceRow(host, Choices.pitchDryFx, Param.PITCH_DRY_FX)
        },
        knobs = {
            KnobGrid {
                if (mode != 4) ParamKnob(host, Specs.pitchDry, size = ks, enabled = on)
                if (mode == 0) ParamKnob(host, Specs.pitchP2, size = ks, enabled = on)
                if (mode == 0) ParamKnob(host, Specs.pitchP1, size = ks, enabled = on)
                if (mode != 4) ParamKnob(host, Specs.pitchM1, size = ks, enabled = on)
                if (mode != 4) ParamKnob(host, Specs.pitchM2, size = ks, enabled = on)
                if (mode == 3) ParamKnob(host, Specs.pitchDrive, size = ks, enabled = on)
                if (mode == 4) ParamKnob(host, Specs.pitchShift, size = ks, enabled = on)
                if (mode == 4) ParamKnob(host, Specs.pitchShiftMix, size = ks, enabled = on)
                if (mode == 0 || mode == 4) ParamKnob(host, Specs.pitchDetune, size = ks, enabled = on)
                if (mode == 0 || mode == 1 || mode == 3) ParamKnob(host, Specs.pitchAttack, size = ks, enabled = on)
                ParamKnob(host, Specs.pitchFilter, size = ks, enabled = on)
                if (mode == 0) ParamKnob(host, Specs.pitchQ, size = ks, enabled = on && host.params[Param.PITCH_FILTER] < 0.99f)
            }
        })
}

@Composable
private fun WahPage(host: PlayerHost, landscape: Boolean) {
    val on = host.params[Param.WAH_ON] > 0.5f
    val mode = host.params[Param.WAH_MODE].roundToInt().coerceIn(0, Choices.wahMode.lastIndex)
    val ks = knobSize(4, landscape)
    FxFrame(host, "Wah", Param.WAH_ON, landscape,
        left = {
            choiceRow(host, Choices.wahVoice, Param.WAH_VOICE)
            choiceRow(host, Choices.wahMode, Param.WAH_MODE)
            Hint(T.s(listOf(R.string.wah_hint_envelope, R.string.wah_hint_lfo, R.string.wah_hint_manual)[mode]))
            choiceRow(host, Choices.wahType, Param.WAH_TYPE)
            if (mode != 2) choiceRow(host, Choices.wahDirection, Param.WAH_DIRECTION)
        },
        knobs = {
            KnobGrid {
                ParamKnob(host, Specs.wahFreq, size = ks, enabled = on)
                if (mode != 2) ParamKnob(host, Specs.wahRange, size = ks, enabled = on)
                if (mode == 0) ParamKnob(host, Specs.wahSens, size = ks, enabled = on)
                if (mode == 0) ParamKnob(host, Specs.wahAttack, size = ks, enabled = on)
                if (mode == 0) ParamKnob(host, Specs.wahDecay, size = ks, enabled = on)
                if (mode == 1) ParamKnob(host, Specs.wahRate, size = ks, enabled = on)
                ParamKnob(host, Specs.wahQ, size = ks, enabled = on)
                ParamKnob(host, Specs.wahMix, size = ks, enabled = on)
            }
        })
}

@Composable
private fun ChorusPage(host: PlayerHost, landscape: Boolean) {
    val on = host.params[Param.CHORUS_ON] > 0.5f
    val ks = knobSize(3, landscape)
    FxFrame(host, "Chorus", Param.CHORUS_ON, landscape,
        left = { choiceRow(host, Choices.chorusMode, Param.CHORUS_MODE) },
        knobs = {
            KnobGrid {
                ParamKnob(host, Specs.chorusRate, size = ks, enabled = on)
                ParamKnob(host, Specs.chorusDepth, size = ks, enabled = on)
                ParamKnob(host, Specs.chorusMix, size = ks, enabled = on)
            }
        })
}

@Composable
private fun PhaserPage(host: PlayerHost, landscape: Boolean) {
    val on = host.params[Param.PHASER_ON] > 0.5f
    val ks = knobSize(4, landscape)
    FxFrame(host, "Phaser", Param.PHASER_ON, landscape,
        left = { choiceRow(host, Choices.phaserStages, Param.PHASER_STAGES) },
        knobs = {
            KnobGrid {
                ParamKnob(host, Specs.phaserRate, size = ks, enabled = on)
                ParamKnob(host, Specs.phaserDepth, size = ks, enabled = on)
                ParamKnob(host, Specs.phaserFeedback, size = ks, enabled = on)
                ParamKnob(host, Specs.phaserMix, size = ks, enabled = on)
            }
        })
}

@Composable
private fun TremoloPage(host: PlayerHost, landscape: Boolean) {
    val on = host.params[Param.TREMOLO_ON] > 0.5f
    val mode = host.params[Param.TREMOLO_MODE].roundToInt().coerceIn(0, Choices.tremoloMode.lastIndex)
    val wave = host.params[Param.TREMOLO_WAVE].roundToInt().coerceIn(0, Choices.tremoloWave.lastIndex)
    val bpm = host.params[Param.DELAY_BPM]
    val ks = knobSize(5, landscape)
    FxFrame(host, "Tremolo", Param.TREMOLO_ON, landscape,
        left = {
            choiceRow(host, Choices.tremoloMode, Param.TREMOLO_MODE)
            Hint(T.s(listOf(R.string.tremolo_hint_classic, R.string.tremolo_hint_harmonic, R.string.tremolo_hint_pan)[mode]))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Choices.tremoloWave.forEachIndexed { i, name ->
                    NeuChip(name, i == wave, { host.setParam(Param.TREMOLO_WAVE, i.toFloat()) })
                }
            }
            // tempo battuto (anche dal MIDI) o tolto: spiegazione e suddivisioni restano al loro posto, le suddivisioni spente
            // finché non c'è un tempo
            Hint(
                if (bpm > 0f) T.s(R.string.tremolo_sync_hint).format(bpm) else T.s(R.string.tremolo_sync_none),
                listOf(digitsToZero(T.s(R.string.tremolo_sync_hint).format(888f)), T.s(R.string.tremolo_sync_none)),
            )
            Row(
                Modifier.horizontalScroll(rememberScrollState()).alpha(if (bpm > 0f) 1f else 0.4f),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Choices.delaySubdiv.forEachIndexed { i, name ->
                    NeuChip(name, false, { if (bpm > 0f) host.setParam(Param.TREMOLO_RATE_HZ, Choices.tremoloSyncRate(bpm, i)) })
                }
            }
        },
        knobs = {
            KnobGrid {
                ParamKnob(host, Specs.tremoloRate, size = ks, enabled = on)
                ParamKnob(host, Specs.tremoloDepth, size = ks, enabled = on)
                ParamKnob(host, Specs.tremoloSmooth, size = ks, enabled = on && Choices.tremoloWaveHasEdges(wave))
                ParamKnob(host, Specs.tremoloDuty, size = ks, enabled = on)
                ParamKnob(host, Specs.tremoloStereo, size = ks, enabled = on && mode != 2)
            }
        })
}

/**
 * Rotary (Leslie): selettore a tre posizioni Fast · Brake · Slow (i rotori ci arrivano con la loro inerzia: la tromba in circa
 * un secondo, il tamburo in 3–4 s), Drive e Volume dell'ampli a valvole del mobile, Balance fra tromba e tamburo.
 */
@Composable
private fun RotaryPage(host: PlayerHost, landscape: Boolean) {
    val on = host.params[Param.ROTARY_ON] > 0.5f
    val speed = host.params[Param.ROTARY_SPEED].roundToInt().coerceIn(0, Choices.rotarySpeed.lastIndex)
    val ks = knobSize(3, landscape)
    FxFrame(host, "Rotary", Param.ROTARY_ON, landscape,
        left = {
            RotarySpeedSwitch(speed) { host.setParam(Param.ROTARY_SPEED, it.toFloat()) }
            // la velocità cambia anche dal MIDI: la spiegazione ha l'altezza della più lunga e le manopole non saltano
            val speedHints = listOf(R.string.rotary_hint_slow, R.string.rotary_hint_brake, R.string.rotary_hint_fast).map { T.s(it) }
            Hint(speedHints[speed], speedHints)
            Hint(T.s(R.string.rotary_hint))
            Hint(T.s(R.string.rotary_midi_hint))
        },
        knobs = {
            KnobGrid {
                ParamKnob(host, Specs.rotaryDrive, size = ks, enabled = on)
                ParamKnob(host, Specs.rotaryVolume, size = ks, enabled = on)
                ParamKnob(host, Specs.rotaryBalance, size = ks, enabled = on)
                ParamKnob(host, Specs.rotaryMix, size = ks, enabled = on)
            }
        })
}

/** Tre pulsanti grandi (si toccano anche suonando): quello scelto è incavato, con il testo verde. */
@Composable
private fun RotarySpeedSwitch(speed: Int, onSelect: (Int) -> Unit) {
    val t = LocalNeu.current
    val shape = RoundedCornerShape(16.dp)
    Row(Modifier.fillMaxWidth().padding(horizontal = 2.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Choices.rotarySpeedButtons.forEach { v ->
            val sel = v == speed
            Box(
                Modifier
                    .weight(1f)
                    .height(60.dp)
                    .then(
                        if (sel) Modifier.background(t.bg, shape).neuSunken(16.dp, small = true)
                        else Modifier.neuSurface(16.dp, small = true, pad = true, border = true)
                    )
                    .clickable(role = Role.RadioButton) { onSelect(v) }
                    .semantics { stateDescription = if (sel) "selezionato" else T.s(R.string.not_selected) },
                contentAlignment = Alignment.Center,
            ) {
                NeuText(Choices.rotarySpeed[v], size = 16, weight = FontWeight.SemiBold, color = if (sel) t.primary else t.ink, maxLines = 1)
            }
        }
    }
}

/**
 * Pad (freeze alla Deep Freeze, DECISIONI 7z21): modo (Latch verde, Moment arancione, Auto rosso), il footswitch FREEZE,
 * «Svuota» e «Togli ultimo»; le quattro manopole del pedale (Dry, Effetto, Velocità/Strati, Gliss) e quattro avanzate
 * (Sensibilità, Memoria, Carattere, Tono) che, ai valori di partenza, lo fanno comportare come il Deep Freeze. Le manopole
 * restano attive anche a Pad spento: il congelato può suonare ancora (coda dopo un cambio di preset).
 */
@Composable
private fun PadPage(host: PlayerHost, landscape: Boolean) {
    val mode = host.params[Param.PAD_MODE].roundToInt().coerceIn(0, Choices.padMode.lastIndex)
    val autoAttack = host.params[Param.PAD_AUTO_ATTACK] > 0.5f
    val layers = padLayers(host)
    val ks = knobSize(4, landscape)
    FxFrame(host, "Pad", Param.PAD_ON, landscape,
        left = {
            choiceRow(host, Choices.padMode, Param.PAD_MODE)
            Hint(T.s(listOf(R.string.pad_hint_latch, R.string.pad_hint_moment, R.string.pad_hint_auto)[mode]))
            FreezeButton(host)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                NeuButton(T.s(R.string.pad_clear), { host.padClear() }, Modifier.weight(1f), enabled = padSounding(host))
                NeuButton(T.s(R.string.pad_undo), { host.padUndo() }, Modifier.weight(1f), enabled = layers > 0)
            }
            // Mute on bypass (7z51): sempre visibile; con Auto si esclude (resta spento e fermo)
            val auto = mode == PadMode.AUTO
            NeuSwitchRow(
                T.s(R.string.pad_mute_off), !auto && host.params[Param.PAD_MUTE] > 0.5f,
                { if (!auto) host.setParam(Param.PAD_MUTE, if (it) 1f else 0f) },
                Modifier.padding(horizontal = 4.dp).alpha(if (auto) 0.4f else 1f),
            )
            // Solo pad (7z32): con lo split acceso e il Pad in un ramo; con Auto si esclude (resta spento e fermo)
            val padBlock = if (host.inst == 1) Block.secondOf(Block.PAD) else Block.PAD
            val topo = host.topology
            val inBranch = topo.sectionOf(padBlock).let { it == org.nama2.android.rig.Topology.LEFT || it == org.nama2.android.rig.Topology.RIGHT }
            if (topo.split && inBranch) {
                NeuSwitchRow(
                    T.s(R.string.pad_solo), !auto && host.params[Param.PAD_SOLO] > 0.5f,
                    { if (!auto) host.setParam(Param.PAD_SOLO, if (it) 1f else 0f) },
                    Modifier.padding(horizontal = 4.dp).alpha(if (auto) 0.4f else 1f),
                )
            }
            if (mode == PadMode.AUTO) {
                // al posto dei 2 s sul tasto Mode del pedale: un interruttore che si vede
                NeuSubTitle(T.s(R.string.pad_speed_is), Modifier.padding(horizontal = 4.dp))
                choiceRow(host, listOf(T.s(R.string.pad_decay), T.s(R.string.pad_attack)), Param.PAD_AUTO_ATTACK)
            }
            if ((if (host.inst == 1) Block.secondOf(Block.PAD) else Block.PAD) in host.hiddenBlocks) Hint(T.s(R.string.pad_hint_hidden))
            Hint(T.s(R.string.pad_hint_midi))
        },
        knobs = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                KnobGrid {
                    ParamKnob(host, Specs.padDry, size = ks)
                    ParamKnob(host, Specs.padEffect, size = ks)
                    ParamKnob(host, Specs.padSpeed(mode, autoAttack), size = ks)
                    ParamKnob(host, Specs.padGliss, size = ks, enabled = mode != PadMode.MOMENT)
                }
                NeuSection(T.s(R.string.pad_advanced), Modifier.padding(horizontal = 4.dp))
                KnobGrid {
                    ParamKnob(host, Specs.padSens, size = ks, enabled = mode == PadMode.AUTO)
                    ParamKnob(host, Specs.padMemory, size = ks, enabled = mode != PadMode.AUTO)
                    ParamKnob(host, Specs.padCharacter, size = ks)
                    ParamKnob(host, Specs.padTone, size = ks)
                }
            }
        })
}

@Composable
private fun DelayPage(host: PlayerHost, landscape: Boolean) {
    val t = LocalNeu.current
    val on = host.params[Param.DELAY_ON] > 0.5f
    val ks = knobSize(9, landscape)
    val multi = host.params[Param.DELAY_MULTI] > 0.5f
    val reverse = host.params[Param.DELAY_MODEL].roundToInt() == 3
    FxFrame(host, "Delay", Param.DELAY_ON, landscape,
        left = {
            choiceRow(host, Choices.delayModel, Param.DELAY_MODEL)
            Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                NeuButton("TAP", { host.tapTempo() }, Modifier.width(104.dp), primary = true, height = 56.dp)
                HoldButton(host, Modifier.width(104.dp))
                val bpm = host.params[Param.DELAY_BPM]
                NeuText(
                    if (bpm > 0f) "%.1f BPM".format(bpm) else T.s(R.string.free_tempo),
                    size = 18, weight = FontWeight.Medium, color = if (bpm > 0f) t.primary else t.ink, alpha = if (bpm > 0f) 1f else 0.6f,
                )
            }
            NeuSection(T.s(R.string.subdivision), Modifier.padding(horizontal = 4.dp))
            choiceRow(host, Choices.delaySubdiv, Param.DELAY_SUBDIV) { host.applyTempo() }
            NeuSwitchRow(T.s(R.string.ping_pong_l_r_bounce), host.params[Param.DELAY_PING_PONG] > 0.5f,
                { host.setParam(Param.DELAY_PING_PONG, if (it) 1f else 0f) }, Modifier.padding(horizontal = 4.dp))
            NeuSwitchRow("Multi-testina", multi,
                { host.setParam(Param.DELAY_MULTI, if (it) 1f else 0f) }, Modifier.padding(horizontal = 4.dp))
            if (multi) {
                choiceRow(host, Choices.delayPattern, Param.DELAY_PATTERN)
            }
            if (reverse) Hint(T.s(R.string.reverse_fragments_as_long_as))
            // con l'hold acceso la riga c'è sempre (vuota finché non serve): quando compare non sposta le manopole
            // (il Delay 2 dello split non ha valori in attesa: entrano subito)
            if (host.delayHold && host.inst == 0) NeuText(
                T.s(R.string.delay_hold_pending), Modifier.padding(horizontal = 4.dp).shownIf(host.delayHoldPending), size = 12, alpha = 0.65f,
            )
            NeuSwitchRow(T.s(R.string.delay_hold_elastic), host.delayHoldElastic, { host.chooseDelayHoldElastic(it) },
                Modifier.padding(horizontal = 4.dp), caption = T.s(R.string.delay_hold_elastic_caption))
            Hint(T.s(R.string.delay_hold_hint))
        },
        knobs = {
            KnobGrid {
                // muovere il tempo a mano = tempo libero (azzera il BPM del tap)
                ParamKnob(host, Specs.delayTime, size = ks, enabled = on, onUserChange = { host.setParam(Param.DELAY_BPM, 0f) })
                ParamKnob(host, Specs.delayFeedback, size = ks, enabled = on)
                ParamKnob(host, Specs.delayMix, size = ks, enabled = on)
                ParamKnob(host, Specs.delayBlend, size = ks, enabled = on)
                ParamKnob(host, Specs.delayTone, size = ks, enabled = on)
                ParamKnob(host, Specs.delayMod, size = ks, enabled = on)
                ParamKnob(host, Specs.delayShimmer, size = ks, enabled = on)
                ParamKnob(host, Specs.delayDuck, size = ks, enabled = on)
                ParamKnob(host, Specs.delayDuckRelease, size = ks, enabled = on && host.params[Param.DELAY_DUCK] > 0.001f)
            }
        })
}

/**
 * Pulsante HOLD del delay (7z20), logica Auto come i tasti effetto del Kemper: tocco = resta acceso, tenuto = acceso finché
 * tieni. Agisce alla pressione (nessuna attesa). Acceso è incavato con la scritta nel colore principale, come un chip scelto.
 * Con TalkBack il doppio tocco vale come tocco (accende o spegne).
 */
@Composable
private fun HoldButton(host: PlayerHost, modifier: Modifier = Modifier) {
    val t = LocalNeu.current
    val on = host.delayHold
    val h = 56.dp
    val shape = RoundedCornerShape(h / 2)
    val state = if (on) T.s(R.string.on) else T.s(R.string.off)
    Box(
        modifier
            .height(h)
            .then(
                if (on) Modifier.background(t.bg, shape).neuSunken(h / 2, small = true)
                else Modifier.neuSurface(h / 2, small = true, pad = true, border = true)
            )
            .semantics {
                role = Role.Button
                contentDescription = "Hold"
                stateDescription = state
                onClick { host.delayHoldPress(); host.delayHoldRelease(); true }
            }
            .pointerInput(host) {
                detectTapGestures(onPress = {
                    host.delayHoldPress()
                    tryAwaitRelease()
                    host.delayHoldRelease()
                })
            },
        contentAlignment = Alignment.Center,
    ) {
        // «HOLD» resta fermo: il «∞» compare alla sua sinistra, nello spazio già riservato
        NeuText(
            if (on) "∞ HOLD" else "HOLD", size = 14, weight = FontWeight.SemiBold, color = if (on) t.primary else t.ink, maxLines = 1,
            textAlign = TextAlign.End, reserve = listOf("∞ HOLD"),
        )
    }
}

/**
 * Pedale IR: una risposta all'impulso libera, da mettere dove si vuole nella catena. Dopo il modello è una cassa o il corpo
 * di uno strumento acustico (mix 100 %); in fondo è un riverbero a convoluzione (mix 20–40 %). Segue il segnale mono o stereo.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun IrPage(host: PlayerHost, landscape: Boolean) {
    val on = host.params[Param.IR_FX_ON] > 0.5f
    val s = host.irFx
    val ks = knobSize(2, landscape)
    var library by remember { mutableStateOf(false) }
    if (library) LibraryDialog(host, org.nama2.android.IR_FX_SLOT, true) { library = false }
    FxFrame(host, T.s(R.string.ir_pedal_title), Param.IR_FX_ON, landscape,
        left = {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                NeuButton(
                    if (s.irLoading) T.s(R.string.loading) else T.s(R.string.load_ir_wav), { host.pickIr(org.nama2.android.IR_FX_SLOT) }, enabled = !s.irLoading,
                    reserve = listOf(T.s(R.string.loading), T.s(R.string.load_ir_wav)),
                )
                NeuButton(T.s(R.string.ir_library), { library = true }, enabled = !s.irLoading)
                if (s.irName != null) NeuButton(T.s(R.string.remove_ir), { host.clearIr(org.nama2.android.IR_FX_SLOT) })
            }
            if (s.irName != null) {
                NeuText(s.irName ?: "", size = 14, weight = FontWeight.SemiBold, maxLines = 2)
                if (s.irInfo.isNotEmpty()) Hint(s.irInfo)
                IrLengthChoice(host, org.nama2.android.IR_FX_SLOT)
            } else Hint(T.s(R.string.ir_pedal_empty))
            Hint(T.s(R.string.ir_pedal_hint))
        },
        knobs = {
            KnobGrid {
                ParamKnob(host, Specs.irFxMix, size = ks, enabled = on)
                ParamKnob(host, Specs.irFxLevel, size = ks, enabled = on)
            }
        })
}

/**
 * Pedale NAM parametrico: una cattura di pedale (.pnam) con le sue manopole. Quante sono e di che tipo (manopole o interruttori)
 * lo decide il file: il sistema le riconosce da solo e le mostra sempre tutte insieme, anche con due, tre o più potenziometri.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PnamPage(host: PlayerHost, landscape: Boolean) {
    val on = host.params[Param.PNAM_FX_ON] > 0.5f
    val s = host.pnamFx
    val info = s.pnam
    var library by remember { mutableStateOf(false) }
    if (library) LibraryDialog(host, org.nama2.android.PNAM_FX_SLOT, false) { library = false }
    FxFrame(host, T.s(R.string.pnam_pedal_title), Param.PNAM_FX_ON, landscape,
        left = {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                NeuButton(
                    if (s.loading) T.s(R.string.loading) else T.s(R.string.load_pnam), { host.pickModel(org.nama2.android.PNAM_FX_SLOT) }, enabled = !s.loading, primary = true,
                    reserve = listOf(T.s(R.string.loading), T.s(R.string.load_pnam)),
                )
                NeuButton("TONE3000", { host.tone3000Url = org.nama2.android.tone.ModelDownload.NAM_URL; host.tone3000Slot = org.nama2.android.PNAM_FX_SLOT }, enabled = !s.loading)
                NeuButton(T.s(R.string.library), { library = true }, enabled = !s.loading)
                if (s.fileName != null) NeuButton(T.s(R.string.remove), { host.clearSlot(org.nama2.android.PNAM_FX_SLOT) })
            }
            if (s.fileName != null) {
                NeuText(info?.name?.ifBlank { null } ?: s.fileName ?: "", size = 14, weight = FontWeight.SemiBold, maxLines = 2)
                if (s.info.isNotEmpty()) Hint(s.info)
                if (s.fileName != null && info == null && !s.loading) Hint(T.s(R.string.pnam_not_parametric))
            } else Hint(T.s(R.string.pnam_pedal_empty))
            if (s.slimmable) {
                NeuSubTitle(T.s(R.string.pnam_size))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    NeuChip("Lite", !s.full, { host.setSlotSize(org.nama2.android.PNAM_FX_SLOT, false) })
                    NeuChip("Full", s.full, { host.setSlotSize(org.nama2.android.PNAM_FX_SLOT, true) })
                }
                Hint(
                    if (s.full) T.s(R.string.maximum_fidelity_more_cpu) else T.s(R.string.low_cpu_latency),
                    listOf(T.s(R.string.maximum_fidelity_more_cpu), T.s(R.string.low_cpu_latency)),
                )
            }
        },
        knobs = {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                if (info != null) PnamControls(host, info, org.nama2.android.rig.PnamInfo.PEDAL_INSTANCE, on, landscape)
                val ks = knobSize(2, landscape)
                KnobGrid {
                    ParamKnob(host, Specs.pnamFxIn, size = ks, enabled = on)
                    ParamKnob(host, Specs.pnamFxOut, size = ks, enabled = on)
                }
            }
        })
}

@Composable
private fun ReverbPage(host: PlayerHost, landscape: Boolean) {
    val on = host.params[Param.REVERB_ON] > 0.5f
    val shimmer = host.params[Param.REVERB_TYPE].roundToInt() == 4
    val ks = knobSize(if (shimmer) 9 else 6, landscape)
    FxFrame(host, T.s(R.string.reverb), Param.REVERB_ON, landscape,
        left = {
            choiceRow(host, Choices.reverbType, Param.REVERB_TYPE)
            if (shimmer) {
                NeuSection(T.s(R.string.shimmer_interval), Modifier.padding(horizontal = 4.dp))
                choiceRow(host, Choices.reverbInterval, Param.REVERB_INTERVAL)
                Hint(T.s(R.string.shimmer_hint))
            }
        },
        knobs = {
            KnobGrid {
                ParamKnob(host, Specs.reverbMix, size = ks, enabled = on)
                ParamKnob(host, Specs.reverbBlend, size = ks, enabled = on)
                ParamKnob(host, Specs.reverbDecay, size = ks, enabled = on)
                ParamKnob(host, Specs.reverbSize, size = ks, enabled = on)
                ParamKnob(host, Specs.reverbDamp, size = ks, enabled = on)
                ParamKnob(host, Specs.reverbPredelay, size = ks, enabled = on)
                if (shimmer) ParamKnob(host, Specs.reverbShimmer, size = ks, enabled = on)
                if (shimmer) ParamKnob(host, Specs.reverbSwell, size = ks, enabled = on)
                if (shimmer) ParamKnob(host, Specs.reverbMod, size = ks, enabled = on)
            }
        })
}


/**
 * Regolazione automatica del gate: un secondo di attesa (i meter hanno ancora in coda il segnale di prima), tre secondi
 * di misura del picco massimo d'ingresso, poi soglia = picco + 5 dB. Se il picco è troppo alto per essere rumore
 * (si stava suonando) non cambia nulla.
 */
@Composable
private fun GateCalibrationDialog(host: PlayerHost, onClose: () -> Unit) {
    var elapsed by remember { mutableStateOf(0) }
    var peak by remember { mutableStateOf(0f) }
    var done by remember { mutableStateOf(false) }
    var ok by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        val total = GateCalibration.SETTLE_MS + GateCalibration.MEASURE_MS
        while (elapsed < total) {
            kotlinx.coroutines.delay(GateCalibration.STEP_MS.toLong())
            elapsed += GateCalibration.STEP_MS
            if (elapsed > GateCalibration.SETTLE_MS) peak = maxOf(peak, host.inLevel)
        }
        ok = GateCalibration.isNoise(peak)
        if (ok) {
            host.setParam(Param.GATE_THRESHOLD_DB, GateCalibration.threshold(peak))
            host.setParam(Param.GATE_ON, 1f)
        }
        done = true
    }
    val noiseDb = GateCalibration.peakDb(peak)
    AlertDialog(
        onDismissRequest = { if (done) onClose() },
        title = { DialogTitle(T.s(R.string.gate_auto_title)) },
        text = {
            // la finestra resta della stessa misura dall'attesa al risultato: il testo ha lo spazio della frase più lunga
            // e la barra resta al suo posto (vuota) anche alla fine
            val phrases = listOf(
                T.s(R.string.gate_auto_wait), T.s(R.string.gate_auto_still),
                T.s(R.string.gate_auto_done).format(-88f, -88f), T.s(R.string.gate_auto_loud).format(-88f),
            )
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Reserve(
                    ghosts = { phrases.forEach { Text(it, Modifier.clearAndSetSemantics { }) } },
                    alignment = Alignment.TopStart,
                ) {
                    Text(
                        when {
                            !done && elapsed <= GateCalibration.SETTLE_MS -> T.s(R.string.gate_auto_wait)
                            !done -> T.s(R.string.gate_auto_still)
                            ok -> T.s(R.string.gate_auto_done).format(noiseDb, GateCalibration.threshold(peak))
                            else -> T.s(R.string.gate_auto_loud).format(noiseDb)
                        },
                    )
                }
                NeuBar(
                    elapsed / (GateCalibration.SETTLE_MS + GateCalibration.MEASURE_MS).toFloat(), Modifier.fillMaxWidth().shownIf(!done),
                )
            }
        },
        confirmButton = { TextButton(onClick = onClose, enabled = done) { Text(T.s(R.string.gate_auto_close)) } },
        dismissButton = if (done) null else ({ TextButton(onClick = onClose) { Text(T.s(R.string.cancel)) } }),
    )
}

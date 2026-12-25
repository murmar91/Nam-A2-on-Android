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
import androidx.compose.runtime.DisposableEffect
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

/**
 * Cornice comune di un effetto: intestazione con interruttore, colonna "scelte" e area manopole.
 * In verticale tutto in colonna (scorre la pagina); in orizzontale [WideFxFrame].
 * Le manopole stanno in un pannello dello stesso colore del pedale ([KnobPanel], §7z55).
 */
@Composable
private fun FxFrame(
    host: PlayerHost,
    title: String,
    onParam: Int?,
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
    // il blocco com'è nella fila: il primo esemplare o il secondo
    val shown = block?.let { if (inst == 1) Block.secondOf(it) else it }
    if (LocalWide.current != null) {
        // in orizzontale: comandi a sinistra, manopole a destra (§7z56)
        WideFxFrame(host, shown?.let { Blocks.shownName(it, host.topology) } ?: title, on, onParam, block, shown, copyTo, left, knobs)
        return
    }
    var presets by remember { mutableStateOf(false) }
    if (presets && block != null) PresetDialog(host, PresetKind.EFFECT, block, onDismiss = { presets = false })
    // con «Copia su…» la riga è piena: chip più stretti, altrimenti l'interruttore si schiaccia (§7z55)
    val tight = copyTo != null
    val chipPad = if (tight) 12.dp else 14.dp
    // Titolo della pagina su una riga tutta sua (§7z30): grande, non si tronca più accanto a Preset e all'interruttore
    val head: @Composable () -> Unit = {
        Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            NeuPageTitle(
                title + (shown?.let { Blocks.suffix(it, host.topology) } ?: ""), Modifier.fillMaxWidth(),
                // «Drive / Saturazione» a 40 non entra per 2 dp in un telefono largo 360
                size = if (block == Block.DRIVE) 39 else 40,
            )
            if (block != null || onParam != null) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (tight) 8.dp else 10.dp)) {
                    if (block != null) NeuChip("Preset", false, { presets = true }, sidePadding = chipPad)
                    if (block != null && copyTo != null) {
                        NeuChip(T.s(R.string.copy_to_0, Blocks.shownName(copyTo, host.topology)), false, { host.copyEffect(block, inst) }, sidePadding = chipPad)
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
    val panel: @Composable () -> Unit = {
        if (shown == null) knobs() else KnobPanel(LocalPedalEnamel.current(shown), on) { knobs() }
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        head(); left(); panel()
    }
}

/** Spiegazione piccola. Con [reserve] (le altre spiegazioni che quel posto può mostrare) ha sempre l'altezza della più lunga. */
@Composable
private fun Hint(text: String, reserve: List<String> = emptyList()) {
    // in orizzontale le spiegazioni stanno dietro la «i» accanto al titolo
    val hints = LocalFxHints.current
    if (hints != null) {
        DisposableEffect(text) {
            hints.add(text)
            onDispose { hints.remove(text) }
        }
        return
    }
    NeuText(text, Modifier.padding(horizontal = 4.dp), size = 12, alpha = 0.65f, reserve = reserve, reserveAlign = Alignment.TopStart)
}

/** Titolo di un gruppo di comandi: sezione in verticale, sottotitolo piccolo nel riquadro dell'orizzontale. */
@Composable
private fun FxSection(text: String) {
    if (LocalWide.current != null) WSub(text) else NeuSection(text, Modifier.padding(horizontal = 4.dp))
}

@Composable
private fun choiceRow(host: PlayerHost, options: List<String>, param: Int, onChanged: () -> Unit = {}) {
    val now = host.params[param].roundToInt().coerceIn(0, options.lastIndex)
    val choose: (Int) -> Unit = { i -> host.setParam(param, i.toFloat()); onChanged() }
    if (LocalWide.current != null) WChoices(options, now, choose) else NeuChoiceRow(options, now, choose)
}

/** Pannello dell'effetto [selected] (senza barra di selezione): lo usa anche la modalità Live. */
@Composable
internal fun FxPage(host: PlayerHost, selected: Int) {
    // secondo esemplare (split, 7z31): la stessa pagina, con i parametri dell'altro esemplare
    if (selected >= FxId.SECOND) {
        val second = remember(host) { InstanceHost(host, 1) }
        FxPage(second, selected - FxId.SECOND)
        return
    }
    when (selected) {
        FxId.GATE -> GatePage(host)
        FxId.COMP -> CompPage(host)
        FxId.BOOST -> BoostPage(host)
        FxId.DRIVE -> DrivePage(host)
        FxId.EQ -> EqPage(host)
        FxId.CHORUS -> ChorusPage(host)
        FxId.PHASER -> PhaserPage(host)
        FxId.DELAY -> DelayPage(host)
        FxId.REVERB -> ReverbPage(host)
        FxId.IR -> IrPage(host)
        FxId.PNAM -> PnamPage(host)
        FxId.TREMOLO -> TremoloPage(host)
        FxId.WAH -> WahPage(host)
        FxId.PITCH -> PitchPage(host)
        FxId.ROTARY -> RotaryPage(host)
        FxId.PAD -> PadPage(host)
    }
}

/** Pagina Effetti: barra di selezione + pannello dell'effetto scelto. */
@Composable
fun FxScreen(
    host: PlayerHost,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 2.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            fxDefsInChainOrder(host.topology.blocks.filter { it < Block.COUNT || host.isBlockPresent(it) }, host.topology)
                .forEach { d -> NeuChip(d.name, selected == d.id, { onSelect(d.id) }) }
        }
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) { FxPage(host, selected) }
    }
}

// ---------------------------------------------------------------------------------------- pagine

@Composable
private fun GatePage(host: PlayerHost) {
    val on = host.params[Param.GATE_ON] > 0.5f
    val open = host.stats[Stat.GATE_OPEN] > 0.5f
    var calibrating by remember { mutableStateOf(false) }
    if (calibrating) GateCalibrationDialog(host) { calibrating = false }
    FxFrame(host, "Noise Gate", Param.GATE_ON,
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
            KnobGrid(host) {
                knob(Specs.inputGain)
                knob(Specs.gateThreshold, on)
                knob(Specs.gateRelease, on)
            }
        })
}

@Composable
private fun CompPage(host: PlayerHost) {
    val on = host.params[Param.COMP_ON] > 0.5f
    val mode = host.params[Param.COMP_MODE].roundToInt().coerceIn(0, Choices.compMode.lastIndex)
    val advanced = mode == 1
    FxFrame(host, T.s(R.string.compressor), Param.COMP_ON,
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
            KnobGrid(host) {
                if (!advanced) {
                    knob(Specs.compSustain, on)
                    knob(Specs.compLevel, on)
                    knob(Specs.compBlend, on)
                } else {
                    listOf(
                        Specs.compThreshold, Specs.compRatio, Specs.compAttack, Specs.compRelease,
                        Specs.compKnee, Specs.compMakeup, Specs.compMix, Specs.compScHpf,
                    ).forEach { knob(it, on) }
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
private fun BoostPage(host: PlayerHost) {
    FxFrame(host, "Boost", Param.BOOST_ON,
        left = {
            choiceRow(host, Choices.boostType, Param.BOOST_TYPE)
            Hint(T.s(R.string.clean_clean_gain_treble_lifts))
        },
        knobs = { KnobGrid(host) { knob(Specs.boostGain, host.params[Param.BOOST_ON] > 0.5f) } })
}

@Composable
private fun DrivePage(host: PlayerHost) {
    val on = host.params[Param.DRIVE_ON] > 0.5f
    FxFrame(host, T.s(R.string.drive_saturation), Param.DRIVE_ON,
        left = {
            choiceRow(host, Choices.driveType, Param.DRIVE_TYPE)
        },
        knobs = {
            KnobGrid(host) {
                knob(Specs.driveGain, on)
                knob(Specs.driveTone, on)
                knob(Specs.driveLevel, on)
                knob(Specs.driveMix, on)
            }
        })
}

@Composable
private fun EqPage(host: PlayerHost) {
    val on = host.params[Param.EQ_ON] > 0.5f
    val parametric = host.params[Param.EQ_MODE] > 0.5f
    val flat = LocalWide.current?.phone == false // tablet: tredici manopole su due righe
    FxFrame(host, T.s(R.string.equalizer), Param.EQ_ON,
        left = {
            choiceRow(host, Choices.eqMode, Param.EQ_MODE)
            if (parametric) {
                EqCurve(host, on)
            } else Hint(T.s(R.string.bass_at_120_hz_mids))
        },
        knobs = {
            if (!parametric) KnobGrid(host) {
                knob(Specs.eqBass, on)
                knob(Specs.eqMid, on)
                knob(Specs.eqMidHz, on)
                knob(Specs.eqTreble, on)
            } else KnobGrid(host, rows = { if (flat) listOf(7, 6) else listOf(4, 3, 3, 3) }, spread = !flat) {
                listOf(
                    Specs.eqHpf, Specs.eqLsDb, Specs.eqLsHz, Specs.eqLevel,
                    Specs.eqP1Db, Specs.eqP1Hz, Specs.eqP1Q,
                    Specs.eqP2Db, Specs.eqP2Hz, Specs.eqP2Q,
                    Specs.eqHsDb, Specs.eqHsHz, Specs.eqLpf,
                ).forEach { knob(it, on) }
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
private fun PitchPage(host: PlayerHost) {
    val on = host.params[Param.PITCH_ON] > 0.5f
    val mode = host.params[Param.PITCH_MODE].roundToInt().coerceIn(0, Choices.pitchMode.lastIndex)
    FxFrame(host, "Pitch", Param.PITCH_ON,
        left = {
            choiceRow(host, Choices.pitchMode, Param.PITCH_MODE)
            Hint(T.s(listOf(R.string.pitch_hint_poly, R.string.pitch_hint_octave, R.string.pitch_hint_classic, R.string.pitch_hint_drive, R.string.pitch_hint_shifter)[mode]))
            // Poly: il pulito può passare da Attack e Filter (come il tasto Dry FX dei generatori polifonici)
            if (mode == 0) choiceRow(host, Choices.pitchDryFx, Param.PITCH_DRY_FX)
        },
        knobs = {
            KnobGrid(host) {
                if (mode != 4) knob(Specs.pitchDry, on)
                if (mode == 0) knob(Specs.pitchP2, on)
                if (mode == 0) knob(Specs.pitchP1, on)
                if (mode != 4) knob(Specs.pitchM1, on)
                if (mode != 4) knob(Specs.pitchM2, on)
                if (mode == 3) knob(Specs.pitchDrive, on)
                if (mode == 4) knob(Specs.pitchShift, on)
                if (mode == 4) knob(Specs.pitchShiftMix, on)
                if (mode == 0 || mode == 4) knob(Specs.pitchDetune, on)
                if (mode == 0 || mode == 1 || mode == 3) knob(Specs.pitchAttack, on)
                knob(Specs.pitchFilter, on)
                if (mode == 0) knob(Specs.pitchQ, on && host.params[Param.PITCH_FILTER] < 0.99f)
            }
        })
}

@Composable
private fun WahPage(host: PlayerHost) {
    val on = host.params[Param.WAH_ON] > 0.5f
    val mode = host.params[Param.WAH_MODE].roundToInt().coerceIn(0, Choices.wahMode.lastIndex)
    FxFrame(host, "Wah", Param.WAH_ON,
        left = {
            choiceRow(host, Choices.wahVoice, Param.WAH_VOICE)
            choiceRow(host, Choices.wahMode, Param.WAH_MODE)
            Hint(T.s(listOf(R.string.wah_hint_envelope, R.string.wah_hint_lfo, R.string.wah_hint_manual)[mode]))
            choiceRow(host, Choices.wahType, Param.WAH_TYPE)
            if (mode != 2) choiceRow(host, Choices.wahDirection, Param.WAH_DIRECTION)
        },
        knobs = {
            KnobGrid(host) {
                knob(Specs.wahFreq, on)
                if (mode != 2) knob(Specs.wahRange, on)
                if (mode == 0) knob(Specs.wahSens, on)
                if (mode == 0) knob(Specs.wahAttack, on)
                if (mode == 0) knob(Specs.wahDecay, on)
                if (mode == 1) knob(Specs.wahRate, on)
                knob(Specs.wahQ, on)
                knob(Specs.wahMix, on)
            }
        })
}

@Composable
private fun ChorusPage(host: PlayerHost) {
    val on = host.params[Param.CHORUS_ON] > 0.5f
    FxFrame(host, "Chorus", Param.CHORUS_ON,
        left = { choiceRow(host, Choices.chorusMode, Param.CHORUS_MODE) },
        knobs = {
            KnobGrid(host) {
                knob(Specs.chorusRate, on)
                knob(Specs.chorusDepth, on)
                knob(Specs.chorusMix, on)
            }
        })
}

@Composable
private fun PhaserPage(host: PlayerHost) {
    val on = host.params[Param.PHASER_ON] > 0.5f
    FxFrame(host, "Phaser", Param.PHASER_ON,
        left = { choiceRow(host, Choices.phaserStages, Param.PHASER_STAGES) },
        knobs = {
            KnobGrid(host) {
                knob(Specs.phaserRate, on)
                knob(Specs.phaserDepth, on)
                knob(Specs.phaserFeedback, on)
                knob(Specs.phaserMix, on)
            }
        })
}

@Composable
private fun TremoloPage(host: PlayerHost) {
    val on = host.params[Param.TREMOLO_ON] > 0.5f
    val mode = host.params[Param.TREMOLO_MODE].roundToInt().coerceIn(0, Choices.tremoloMode.lastIndex)
    val wave = host.params[Param.TREMOLO_WAVE].roundToInt().coerceIn(0, Choices.tremoloWave.lastIndex)
    val bpm = host.params[Param.DELAY_BPM]
    FxFrame(host, "Tremolo", Param.TREMOLO_ON,
        left = {
            choiceRow(host, Choices.tremoloMode, Param.TREMOLO_MODE)
            Hint(T.s(listOf(R.string.tremolo_hint_classic, R.string.tremolo_hint_harmonic, R.string.tremolo_hint_pan)[mode]))
            if (LocalWide.current != null) WChoices(Choices.tremoloWave, wave) { host.setParam(Param.TREMOLO_WAVE, it.toFloat()) }
            else FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
            KnobGrid(host) {
                knob(Specs.tremoloRate, on)
                knob(Specs.tremoloDepth, on)
                knob(Specs.tremoloSmooth, on && Choices.tremoloWaveHasEdges(wave))
                knob(Specs.tremoloDuty, on)
                knob(Specs.tremoloStereo, on && mode != 2)
            }
        })
}

/**
 * Rotary (Leslie): selettore a tre posizioni Fast · Brake · Slow (i rotori ci arrivano con la loro inerzia: la tromba in circa
 * un secondo, il tamburo in 3–4 s), Drive e Volume dell'ampli a valvole del mobile, Balance fra tromba e tamburo.
 */
@Composable
private fun RotaryPage(host: PlayerHost) {
    val on = host.params[Param.ROTARY_ON] > 0.5f
    val speed = host.params[Param.ROTARY_SPEED].roundToInt().coerceIn(0, Choices.rotarySpeed.lastIndex)
    FxFrame(host, "Rotary", Param.ROTARY_ON,
        left = {
            RotarySpeedSwitch(speed) { host.setParam(Param.ROTARY_SPEED, it.toFloat()) }
            // la velocità cambia anche dal MIDI: la spiegazione ha l'altezza della più lunga e le manopole non saltano
            val speedHints = listOf(R.string.rotary_hint_slow, R.string.rotary_hint_brake, R.string.rotary_hint_fast).map { T.s(it) }
            Hint(speedHints[speed], speedHints)
            Hint(T.s(R.string.rotary_hint))
            Hint(T.s(R.string.rotary_midi_hint))
        },
        knobs = {
            KnobGrid(host) {
                knob(Specs.rotaryDrive, on)
                knob(Specs.rotaryVolume, on)
                knob(Specs.rotaryBalance, on)
                knob(Specs.rotaryMix, on)
            }
        })
}

/** Tre pulsanti grandi (si toccano anche suonando): quello scelto è incavato, con il testo verde. */
@Composable
private fun RotarySpeedSwitch(speed: Int, onSelect: (Int) -> Unit) {
    val t = LocalNeu.current
    val shape = RoundedCornerShape(16.dp)
    val height = LocalWide.current?.of(52.dp, 72.dp, 60.dp) ?: 60.dp
    Row(Modifier.fillMaxWidth().padding(horizontal = 2.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Choices.rotarySpeedButtons.forEach { v ->
            val sel = v == speed
            Box(
                Modifier
                    .weight(1f)
                    .height(height)
                    .then(
                        if (sel) Modifier.background(t.bg, shape).neuSunken(16.dp, small = true)
                        else Modifier.neuSurface(16.dp, small = true, pad = true, border = true)
                    )
                    .clickable(role = Role.RadioButton) { onSelect(v) }
                    .semantics { stateDescription = T.s(if (sel) R.string.selected else R.string.not_selected) },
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
private fun PadPage(host: PlayerHost) {
    val mode = host.params[Param.PAD_MODE].roundToInt().coerceIn(0, Choices.padMode.lastIndex)
    val autoAttack = host.params[Param.PAD_AUTO_ATTACK] > 0.5f
    val layers = padLayers(host)
    FxFrame(host, "Pad", Param.PAD_ON,
        left = {
            choiceRow(host, Choices.padMode, Param.PAD_MODE)
            Hint(T.s(listOf(R.string.pad_hint_latch, R.string.pad_hint_moment, R.string.pad_hint_auto)[mode]))
            FreezeButton(host, height = LocalWide.current?.of(66.dp, 88.dp, 72.dp) ?: 88.dp)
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
            // in orizzontale tutte insieme, su due righe da quattro
            if (LocalWide.current != null) KnobGrid(host) {
                knob(Specs.padDry)
                knob(Specs.padEffect)
                knob(Specs.padSpeed(mode, autoAttack))
                knob(Specs.padGliss, mode != PadMode.MOMENT)
                knob(Specs.padSens, mode == PadMode.AUTO)
                knob(Specs.padMemory, mode != PadMode.AUTO)
                knob(Specs.padCharacter)
                knob(Specs.padTone)
            } else Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                KnobGrid(host) {
                    knob(Specs.padDry)
                    knob(Specs.padEffect)
                    knob(Specs.padSpeed(mode, autoAttack))
                    knob(Specs.padGliss, mode != PadMode.MOMENT)
                }
                NeuCardTitle(T.s(R.string.pad_advanced), Modifier.padding(start = 8.dp, end = 8.dp, top = 4.dp))
                KnobGrid(host) {
                    knob(Specs.padSens, mode == PadMode.AUTO)
                    knob(Specs.padMemory, mode != PadMode.AUTO)
                    knob(Specs.padCharacter)
                    knob(Specs.padTone)
                }
            }
        })
}

@Composable
private fun DelayPage(host: PlayerHost) {
    val t = LocalNeu.current
    val on = host.params[Param.DELAY_ON] > 0.5f
    val multi = host.params[Param.DELAY_MULTI] > 0.5f
    val reverse = host.params[Param.DELAY_MODEL].roundToInt() == 3
    val wide = LocalWide.current != null
    FxFrame(host, "Delay", Param.DELAY_ON,
        left = {
            choiceRow(host, Choices.delayModel, Param.DELAY_MODEL)
            if (wide) WideDelayControls(host, multi) else {
            Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                NeuButton("TAP", { host.tapTempo() }, Modifier.width(104.dp), primary = true, height = 56.dp)
                HoldButton(host, Modifier.width(104.dp))
                val bpm = host.params[Param.DELAY_BPM]
                NeuText(
                    if (bpm > 0f) "%.1f BPM".format(bpm) else T.s(R.string.free_tempo),
                    size = 18, weight = FontWeight.Medium, color = if (bpm > 0f) t.primary else t.ink, alpha = if (bpm > 0f) 1f else 0.6f,
                )
            }
            FxSection(T.s(R.string.subdivision))
            choiceRow(host, Choices.delaySubdiv, Param.DELAY_SUBDIV) { host.applyTempo() }
            NeuSwitchRow(T.s(R.string.ping_pong_l_r_bounce), host.params[Param.DELAY_PING_PONG] > 0.5f,
                { host.setParam(Param.DELAY_PING_PONG, if (it) 1f else 0f) }, Modifier.padding(horizontal = 4.dp))
            NeuSwitchRow(T.s(R.string.multi_head), multi,
                { host.setParam(Param.DELAY_MULTI, if (it) 1f else 0f) }, Modifier.padding(horizontal = 4.dp))
            }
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
            KnobGrid(host) {
                // muovere il tempo a mano = tempo libero (azzera il BPM del tap)
                knob(Specs.delayTime, on) { host.setParam(Param.DELAY_BPM, 0f) }
                knob(Specs.delayFeedback, on)
                knob(Specs.delayMix, on)
                knob(Specs.delayBlend, on)
                knob(Specs.delayTone, on)
                knob(Specs.delayMod, on)
                knob(Specs.delayShimmer, on)
                knob(Specs.delayDuck, on)
                knob(Specs.delayDuckRelease, on && host.params[Param.DELAY_DUCK] > 0.001f)
            }
        })
}

/**
 * Pulsante HOLD del delay (7z20), logica Auto come i tasti effetto del Kemper: tocco = resta acceso, tenuto = acceso finché
 * tieni. Agisce alla pressione (nessuna attesa). Acceso è incavato con la scritta nel colore principale, come un chip scelto.
 * Con TalkBack il doppio tocco vale come tocco (accende o spegne).
 */
@Composable
internal fun HoldButton(host: PlayerHost, modifier: Modifier = Modifier, h: Dp = 56.dp) {
    val t = LocalNeu.current
    val on = host.delayHold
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
private fun IrPage(host: PlayerHost) {
    val on = host.params[Param.IR_FX_ON] > 0.5f
    val s = host.irFx
    var library by remember { mutableStateOf(false) }
    if (library) LibraryDialog(host, org.nama2.android.IR_FX_SLOT, true) { library = false }
    FxFrame(host, T.s(R.string.ir_pedal_title), Param.IR_FX_ON,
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
            KnobGrid(host) {
                knob(Specs.irFxMix, on)
                knob(Specs.irFxLevel, on)
            }
        })
}

/**
 * Pedale NAM parametrico: una cattura di pedale (.pnam) con le sue manopole. Quante sono e di che tipo (manopole o interruttori)
 * lo decide il file: il sistema le riconosce da solo e le mostra sempre tutte insieme, anche con due, tre o più potenziometri.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PnamPage(host: PlayerHost) {
    val on = host.params[Param.PNAM_FX_ON] > 0.5f
    val s = host.pnamFx
    val info = s.pnam
    var library by remember { mutableStateOf(false) }
    if (library) LibraryDialog(host, org.nama2.android.PNAM_FX_SLOT, false) { library = false }
    FxFrame(host, T.s(R.string.pnam_pedal_title), Param.PNAM_FX_ON,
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
            // gli interruttori a posizioni del file sono tasti: fuori dal pannello, come i tipi degli altri effetti
            if (info != null) PnamSwitches(host, info, org.nama2.android.rig.PnamInfo.PEDAL_INSTANCE, on)
        },
        knobs = {
            // una riga sua per ingresso e uscita, sotto le manopole del file
            KnobGrid(host, rows = if (LocalWide.current != null) null else ({ n -> knobRows(n - 2) + 2 })) {
                if (info != null) pnamKnobs(host, info, org.nama2.android.rig.PnamInfo.PEDAL_INSTANCE, on)
                knob(Specs.pnamFxIn, on)
                knob(Specs.pnamFxOut, on)
            }
        })
}

@Composable
private fun ReverbPage(host: PlayerHost) {
    val on = host.params[Param.REVERB_ON] > 0.5f
    val shimmer = host.params[Param.REVERB_TYPE].roundToInt() == 4
    FxFrame(host, T.s(R.string.reverb), Param.REVERB_ON,
        left = {
            choiceRow(host, Choices.reverbType, Param.REVERB_TYPE)
            if (shimmer) {
                FxSection(T.s(R.string.shimmer_interval))
                choiceRow(host, Choices.reverbInterval, Param.REVERB_INTERVAL)
                Hint(T.s(R.string.shimmer_hint))
            }
        },
        knobs = {
            KnobGrid(host) {
                knob(Specs.reverbMix, on)
                knob(Specs.reverbBlend, on)
                knob(Specs.reverbDecay, on)
                knob(Specs.reverbSize, on)
                knob(Specs.reverbDamp, on)
                knob(Specs.reverbPredelay, on)
                if (shimmer) knob(Specs.reverbShimmer, on)
                if (shimmer) knob(Specs.reverbSwell, on)
                if (shimmer) knob(Specs.reverbMod, on)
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

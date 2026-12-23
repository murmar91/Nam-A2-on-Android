package org.nama2.android.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.nama2.android.R
import org.nama2.android.T
import org.nama2.android.loop.LoopStation
import org.nama2.android.loop.LoopSwitches
import org.nama2.android.midi.MidiActionKind
import org.nama2.android.midi.MidiTrigger
import org.nama2.android.midi.PedalKey
import org.nama2.android.playalong.Metronome
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** Arancio dell'overdub e viola di Sostituisci: segnali come il rosso della registrazione, uguali in tutte le skin. */
private val OverdubAmber = Color(0xFFE8A23A)
private val ReplaceViolet = Color(0xFFA07CE0)

/**
 * Loop station (DECISIONI §7z43): la pagina sopra le altre, aperta dal tasto LOOP, da REC/PLAY a pagina chiusa, dal ⟳ della
 * barra in alto o da Studio. In alto il loop (anello con il giro, stato, tempo, layer, battiti) e i comandi a schermo; sotto
 * volume, tasti MIDI e impostazioni salvate. Il ✕, il tasto indietro e la barra di navigazione escono come LOOP tenuto.
 */
@Composable
internal fun LoopStationScreen(host: PlayerHost, modifier: Modifier = Modifier) {
    val ls = host.loopStation
    BackHandler { ls.exit() }
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        LoopHeader(ls)
        LoopDeck(ls, ringSize = 210.dp)
        LoopExtras(host, ls)
    }
}

@Composable
private fun LoopHeader(ls: LoopStation) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(Modifier.weight(1f)) {
            NeuCardTitle(T.s(R.string.loop_station), maxLines = 1)
            NeuMeta(T.s(R.string.loop_station_gestures), maxLines = 2)
        }
        SmallButton("✕", T.s(R.string.loop_exit)) { ls.exit() }
    }
}

/** Nome dello stato, in grande dentro l'anello. */
internal fun loopStateLabel(ls: LoopStation): String = when {
    ls.state == LoopStation.COUNT_IN -> "${ls.countInLeft}"
    ls.state == LoopStation.REC -> T.s(R.string.loop_state_rec)
    ls.state == LoopStation.PLAY && ls.recording == 1 -> T.s(R.string.loop_state_overdub)
    ls.state == LoopStation.PLAY && ls.recording == 2 -> T.s(R.string.loop_state_one_pass)
    ls.state == LoopStation.PLAY && ls.recording == 3 -> T.s(R.string.loop_state_replace)
    ls.state == LoopStation.PLAY -> T.s(R.string.loop_state_play)
    ls.state == LoopStation.STOPPED -> T.s(R.string.loop_state_stopped)
    else -> T.s(R.string.loop_state_empty)
}

@Composable
internal fun loopStateColor(ls: LoopStation): Color = when {
    ls.state == LoopStation.COUNT_IN || ls.state == LoopStation.REC -> RecRed
    ls.state == LoopStation.PLAY && ls.recording == 3 -> ReplaceViolet
    ls.state == LoopStation.PLAY && ls.recording != 0 -> OverdubAmber
    ls.state == LoopStation.PLAY -> LocalNeu.current.primary
    else -> LocalNeu.current.ink.copy(alpha = 0.55f)
}

/** Scritta del pulsante grande: cosa farà REC/PLAY adesso. */
internal fun recPlayLabel(ls: LoopStation): String = when {
    ls.state == LoopStation.EMPTY -> T.s(R.string.loop_btn_rec)
    ls.state == LoopStation.COUNT_IN -> T.s(R.string.loop_btn_cancel)
    ls.state == LoopStation.REC -> T.s(R.string.loop_btn_play)
    ls.state == LoopStation.PLAY && ls.recording != 0 -> T.s(R.string.loop_btn_play)
    ls.state == LoopStation.PLAY -> when (ls.mode) {
        LoopStation.MODE_ONE_PASS -> T.s(R.string.loop_state_one_pass)
        LoopStation.MODE_REPLACE -> T.s(R.string.loop_state_replace)
        else -> T.s(R.string.loop_state_overdub)
    }
    else -> T.s(R.string.loop_btn_play)
}

private fun clock(frames: Long, rate: Int): String {
    val s = frames.toDouble() / rate.coerceAtLeast(1)
    val m = (s / 60).toInt()
    val r = s - m * 60
    return "%d:%04.1f".format(m, r)
}

/** Punto del giro e lunghezza, «0:05,7 / 0:09,1»; il conteggio; vuoto senza loop. */
internal fun loopTimeText(ls: LoopStation): String = when {
    ls.state == LoopStation.EMPTY -> ""
    ls.state == LoopStation.COUNT_IN -> T.s(R.string.loop_count_in)
    ls.lengthFrames <= 0 -> clock(ls.position, ls.rate)
    else -> clock(ls.position, ls.rate) + " / " + clock(ls.lengthFrames, ls.rate)
}

/** Battute, tempo, layer, e se il giro sta per chiudersi. */
internal fun loopDetails(ls: LoopStation): List<String> = buildList {
    if (ls.bars > 0) add(if (ls.bars == 1) T.s(R.string.loop_one_bar) else T.s(R.string.loop_bars_0, ls.bars))
    if (ls.loopBpm > 0 && ls.lengthFrames > 0) add("${ls.loopBpm.roundToInt()} BPM")
    // i layer solo a giro chiuso: mentre il primo giro aspetta la fine della battuta non ce ne sono
    if (ls.lengthFrames > 0 && ls.state != LoopStation.REC) add(if (ls.layers == 1) T.s(R.string.loop_one_layer) else T.s(R.string.loop_layers_0, ls.layers))
    if (ls.closingFrames > 0) add(T.s(R.string.loop_closing))
}

/** Anello, stato e comandi: la parte che si guarda suonando. */
@Composable
private fun LoopDeck(ls: LoopStation, ringSize: Dp) {
    val color = loopStateColor(ls)
    NeuWell(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(14.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(ringSize), contentAlignment = Alignment.Center) {
                LoopRing(ls, color, Modifier.fillMaxSize())
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    NeuText(loopStateLabel(ls), size = if (ls.state == LoopStation.COUNT_IN) 52 else 26, weight = FontWeight.Bold, color = color, maxLines = 1, textAlign = TextAlign.Center)
                    val time = loopTimeText(ls)
                    if (time.isNotEmpty()) NeuText(time, size = 15, weight = FontWeight.Medium, maxLines = 1, textAlign = TextAlign.Center, reserve = listOf("0:00.0 / 0:00.0"))
                    val detail = loopDetails(ls).joinToString(" · ")
                    if (detail.isNotEmpty()) NeuText(detail, size = 12, alpha = 0.7f, maxLines = 2, textAlign = TextAlign.Center)
                }
            }
            if (ls.loopMeter > 0 && ls.beat >= 0) BeatDots(ls.loopMeter, ls.beat, color)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                BigLoopButton(recPlayLabel(ls), recording = ls.state == LoopStation.EMPTY || (ls.state == LoopStation.PLAY && ls.recording == 0),
                    Modifier.weight(1f)) { ls.recPlay() }
                NeuIconButton(NavKind.STOP, { ls.stop() }, size = 64.dp, description = T.s(R.string.loop_btn_stop),
                    enabled = ls.state != LoopStation.EMPTY && ls.state != LoopStation.STOPPED)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                val canUndo = ls.recording != 0 || ls.undo != 0
                NeuButton(
                    T.s(if (ls.recording == 0 && ls.undo == 2) R.string.loop_redo else R.string.loop_undo), { ls.undoLast() },
                    Modifier.weight(1f), enabled = canUndo, reserve = listOf(T.s(R.string.loop_undo), T.s(R.string.loop_redo)),
                )
                HoldButton(T.s(R.string.loop_clear), T.s(R.string.loop_clear_hint), Modifier.weight(1f), enabled = ls.state != LoopStation.EMPTY) {
                    ls.clear()
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                NeuLabel(T.s(R.string.loop_volume), Modifier.width(64.dp))
                NeuSlider(
                    fraction = ls.level / LoopStation.LEVEL_MAX, onPreview = { ls.chooseLevel(it * LoopStation.LEVEL_MAX, false) },
                    onCommit = { ls.chooseLevel(it * LoopStation.LEVEL_MAX, true) }, modifier = Modifier.weight(1f),
                    description = T.s(R.string.loop_volume), valueText = "${(ls.level * 100).roundToInt()}%",
                )
                NeuText("${(ls.level * 100).roundToInt()}%", Modifier.width(48.dp), size = 13, maxLines = 1, textAlign = TextAlign.End, reserve = listOf("150%"))
            }
            if (ls.flags and LoopStation.FLAG_OVERDUB_WAITING != 0) NeuText(T.s(R.string.loop_overdub_waiting), size = 12, alpha = 0.7f)
        }
    }
}

/** L'anello: il giro (avanzamento nel loop), il conteggio, la registrazione del primo giro. */
@Composable
internal fun LoopRing(ls: LoopStation, color: Color, modifier: Modifier) {
    val t = LocalNeu.current
    val track = t.ink.copy(alpha = 0.12f)
    Canvas(modifier) {
        val stroke = size.minDimension * 0.07f
        val d = size.minDimension - stroke
        val tl = Offset((size.width - d) / 2f, (size.height - d) / 2f)
        val arcSize = Size(d, d)
        drawArc(track, 0f, 360f, false, tl, arcSize, style = Stroke(stroke))
        when {
            ls.state == LoopStation.COUNT_IN && ls.loopMeter > 0 -> {
                // battuta di conteggio: un settore per battito
                val n = ls.loopMeter
                val done = (n - ls.countInLeft).coerceIn(0, n)
                for (i in 0 until done) drawArc(color, -90f + i * 360f / n + 3f, 360f / n - 6f, false, tl, arcSize, style = Stroke(stroke, cap = StrokeCap.Butt))
            }
            ls.state == LoopStation.REC && ls.lengthFrames <= 0 -> {
                // primo giro senza lunghezza: un punto che gira una volta ogni due secondi (o battuta)
                val period = if (ls.loopBpm > 0) ls.rate * 60.0 / ls.loopBpm * ls.loopMeter else 2.0 * ls.rate
                val a = ((ls.position % period) / period * 360.0 - 90.0) * PI / 180.0
                drawArc(color.copy(alpha = 0.35f), 0f, 360f, false, tl, arcSize, style = Stroke(stroke))
                val r = d / 2f
                val c = Offset(size.width / 2f, size.height / 2f)
                drawCircle(color, stroke * 0.9f, Offset(c.x + r * cos(a).toFloat(), c.y + r * sin(a).toFloat()))
            }
            ls.lengthFrames > 0 -> {
                val f = (ls.position.toFloat() / ls.lengthFrames).coerceIn(0f, 1f)
                drawArc(color, -90f, 360f * f, false, tl, arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
                // tacche delle battute del loop sul metronomo
                if (ls.bars > 1) {
                    val r = d / 2f
                    val c = Offset(size.width / 2f, size.height / 2f)
                    for (i in 0 until ls.bars) {
                        val a = (i * 2.0 * PI / ls.bars) - PI / 2
                        val p1 = Offset(c.x + (r - stroke) * cos(a).toFloat(), c.y + (r - stroke) * sin(a).toFloat())
                        val p2 = Offset(c.x + (r + stroke) * cos(a).toFloat(), c.y + (r + stroke) * sin(a).toFloat())
                        drawLine(t.ink.copy(alpha = 0.45f), p1, p2, strokeWidth = stroke * 0.18f)
                    }
                }
            }
        }
    }
}

/** I battiti della battuta: il battere più grande, quello che suona acceso. */
@Composable
internal fun BeatDots(meter: Int, beat: Int, color: Color, size: Dp = 10.dp) {
    val t = LocalNeu.current
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        for (i in 0 until meter) {
            val sz = if (i == 0) size * 1.4f else size
            Box(Modifier.size(sz).background(if (i == beat) color else t.ink.copy(alpha = if (LocalWide.current != null) 0.28f else 0.18f), CircleShape))
        }
    }
}

/** Il pulsante grande REC/PLAY: rosso quando la pressione registra. */
@Composable
private fun BigLoopButton(text: String, recording: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val t = LocalNeu.current
    Box(
        modifier
            .height(64.dp)
            .neuSurface(32.dp, small = true, pad = true, border = true)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = text },
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (recording) Box(Modifier.size(14.dp).background(RecRed, CircleShape))
            NeuText(text.uppercase(), size = 18, weight = FontWeight.Bold, color = if (recording) RecRed else t.primary, maxLines = 1)
        }
    }
}

/** Pulsante che agisce solo tenuto premuto (Cancella): il tocco dice di tenerlo. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun HoldButton(text: String, hint: String, modifier: Modifier, enabled: Boolean, height: Dp = 44.dp, onHold: () -> Unit) {
    var told by rememberSaveable { mutableStateOf(false) }
    Box(
        modifier
            .alpha(if (enabled) 1f else 0.45f)
            .height(height)
            .neuSurface(height / 2, small = true, pad = true, border = true)
            .combinedClickable(enabled = enabled, role = Role.Button, onClick = { told = true }, onLongClick = { told = false; onHold() })
            .semantics { contentDescription = "$text. $hint" },
        contentAlignment = Alignment.Center,
    ) {
        NeuText(if (told && enabled) hint else text, size = if (told && enabled) 12 else 14, weight = FontWeight.Bold, maxLines = 1)
    }
}

internal fun canSaveLoop(ls: LoopStation): Boolean =
    !ls.saving && ls.lengthFrames > 0 && ls.recording == 0 && (ls.state == LoopStation.PLAY || ls.state == LoopStation.STOPPED)

/** Tasti MIDI, impostazioni salvate e salvataggio come sessione. */
@Composable
private fun ColumnScope.LoopExtras(host: PlayerHost, ls: LoopStation) {
    NeuWell(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            NeuSubTitle(T.s(R.string.loop_switches))
            LoopKeyRows(host, ls)
        }
    }
    LoopSettings(host, ls)
    // salva come sessione di Studio: il loop come si sente (senza il clic, che non è nel loop)
    NeuButton(
        T.s(if (ls.saving) R.string.loop_saving else R.string.loop_save_session), { ls.saveAsSession() }, Modifier.fillMaxWidth(),
        enabled = canSaveLoop(ls),
        reserve = listOf(T.s(R.string.loop_saving), T.s(R.string.loop_save_session)),
    )
}

/**
 * Gli switch. LOOP e il looper a 1 switch (§7z47) sono assegnazioni MIDI (tasti dedicati: valgono anche nella Performance),
 * con «Impara». REC/PLAY e STOP (§7z47, facoltativo) si scelgono qui fra i tasti della pedaliera (A, B, C…: un tocco apre
 * la scelta del ruolo) o premendoli: mentre la loop station è aperta fanno solo quello e la loro funzione normale torna
 * uscendo. Senza scelta REC/PLAY è il primo tasto, il secondo se il primo è LOOP; STOP il primo libero.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LoopKeyRows(host: PlayerHost, ls: LoopStation) {
    val midi = host.midi
    @Suppress("UNUSED_VARIABLE") val perfVersion = host.perfVersion // pedaliera rifatta: si ricompone
    val keys = host.perf.keys
    val perfMaps = host.perf.modes.flatMap { it.mappings }
    val loopMap = midi.mappings.firstOrNull { it.action == MidiActionKind.LOOP_STATION }
    val oneMap = midi.mappings.firstOrNull { it.action == MidiActionKind.LOOP_ONE }
    val loopOnly = (midi.mappings + perfMaps).filter { it.action == MidiActionKind.LOOP_STATION }.map { it.trigger }
    val oneTriggers = (midi.mappings + perfMaps).filter { it.action == MidiActionKind.LOOP_ONE }.map { it.trigger }
    val reserved = loopOnly + oneTriggers
    val rec = LoopSwitches.recSwitch(ls.recKey, keys, reserved, ls.stopKey.takeIf { !ls.stopNone })
    val stop = LoopSwitches.stopSwitch(ls.stopKey, ls.stopNone, keys, reserved, rec)
    fun named(t: MidiTrigger): String {
        val i = keys.indexOfFirst { LoopSwitches.sameKey(it.trigger, t) }
        return if (i >= 0) PedalKey.letter(i) + " \u00b7 " + t.label() else t.label()
    }
    val loopLearning = midi.learning?.action == MidiActionKind.LOOP_STATION
    val oneLearning = midi.learning?.action == MidiActionKind.LOOP_ONE
    val capturing = midi.switchCapture
    // quale dei due «Impara» degli switch è in corso (la cattura del MIDI è una sola)
    var captureStop by remember { mutableStateOf(false) }
    val perfLoop = perfMaps.firstOrNull { it.action == MidiActionKind.LOOP_STATION }
    SwitchRow(
        "LOOP",
        when {
            loopLearning -> T.s(R.string.loop_key_press_now)
            loopMap != null -> named(loopMap.trigger)
            perfLoop != null -> named(perfLoop.trigger) + T.s(R.string.loop_key_in_performance)
            else -> T.s(R.string.loop_key_none)
        },
        dim = loopMap == null && perfLoop == null && !loopLearning, learning = loopLearning,
        onLearn = { if (loopLearning) midi.cancelLearn() else { midi.cancelSwitchCapture(); midi.startLearn(MidiActionKind.LOOP_STATION, -1) } },
    )
    SwitchRow(
        "REC/PLAY",
        when {
            capturing && !captureStop -> T.s(R.string.loop_key_press_now)
            rec != null -> named(rec.trigger) + if (ls.recKey == null) T.s(R.string.loop_switch_default) else ""
            else -> T.s(R.string.loop_key_none)
        },
        dim = rec == null && !(capturing && !captureStop), learning = capturing && !captureStop,
        onLearn = {
            if (capturing && !captureStop) midi.cancelSwitchCapture()
            else { midi.cancelLearn(); captureStop = false; midi.startSwitchCapture { ls.chooseRecKey(it) } }
        },
    )
    // STOP (§7z47): tocco ferma, tenuto cancella; ✕ = nessuno
    SwitchRow(
        "STOP",
        when {
            capturing && captureStop -> T.s(R.string.loop_key_press_now)
            stop != null -> named(stop.trigger) + if (ls.stopKey == null) T.s(R.string.loop_switch_default) else ""
            ls.stopNone -> T.s(R.string.loop_stop_none)
            else -> T.s(R.string.loop_key_none)
        },
        dim = stop == null && !(capturing && captureStop), learning = capturing && captureStop,
        onLearn = {
            if (capturing && captureStop) midi.cancelSwitchCapture()
            else { midi.cancelLearn(); captureStop = true; midi.startSwitchCapture { ls.chooseStopKey(it) } }
        },
        onRemove = if (stop != null) ({ ls.chooseNoStop() }) else null,
    )
    // looper a 1 switch (§7z47): lavora senza aprire questa pagina, con queste impostazioni
    val perfOne = perfMaps.firstOrNull { it.action == MidiActionKind.LOOP_ONE }
    SwitchRow(
        "1 SWITCH",
        when {
            oneLearning -> T.s(R.string.loop_key_press_now)
            oneMap != null -> named(oneMap.trigger)
            perfOne != null -> named(perfOne.trigger) + T.s(R.string.loop_key_in_performance)
            else -> T.s(R.string.loop_key_none)
        },
        dim = oneMap == null && perfOne == null && !oneLearning, learning = oneLearning,
        onLearn = { if (oneLearning) midi.cancelLearn() else { midi.cancelSwitchCapture(); midi.startLearn(MidiActionKind.LOOP_ONE, -1) } },
    )
    if (keys.isNotEmpty()) {
        // gli switch della pedaliera (A, B, C… come nella Performance), ciascuno col suo ruolo: LOOP e 1 SWITCH non si
        // possono scegliere; un tocco sugli altri apre la scelta fra REC/PLAY e STOP
        NeuLabel(T.s(R.string.loop_switch_keys))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            keys.forEachIndexed { i, k ->
                val isLoop = loopOnly.any { LoopSwitches.sameKey(it, k.trigger) }
                val isOne = !isLoop && oneTriggers.any { LoopSwitches.sameKey(it, k.trigger) }
                val isRec = rec != null && LoopSwitches.sameKey(rec.trigger, k.trigger)
                val isStop = stop != null && LoopSwitches.sameKey(stop.trigger, k.trigger)
                val letter = PedalKey.letter(i)
                var menu by remember(i) { mutableStateOf(false) }
                Box {
                    val text = when {
                        isLoop -> "$letter = LOOP"; isOne -> "$letter = 1 SWITCH"
                        isRec -> "$letter = REC/PLAY"; isStop -> "$letter = STOP"; else -> letter
                    }
                    val role = T.s(R.string.loop_switch_role_0, letter)
                    val free = !isLoop && !isOne
                    val wide = LocalWide.current
                    if (wide != null) WMini(
                        text, isRec || isStop, { menu = true }, Modifier.widthIn(min = wide.of(42.dp, 46.dp)), height = wide.of(38.dp, 44.dp), hPad = 12.dp,
                        enabled = free, description = role,
                    )
                    else MiniChip(text, isRec || isStop, { menu = true }, 34.dp, enabled = free, hPadding = 12.dp, description = role)
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text("REC/PLAY") }, onClick = { ls.chooseRecKey(k); menu = false })
                        DropdownMenuItem(text = { Text("STOP") }, onClick = { ls.chooseStopKey(k); menu = false })
                    }
                }
            }
        }
    } else {
        NeuText(T.s(R.string.loop_switches_no_pedalboard), size = 12, alpha = 0.6f)
    }
}

/** Una riga degli switch: ruolo, tasto (o «premi il tasto»), ✕ facoltativo, «Impara» / Annulla. */
@Composable
private fun SwitchRow(name: String, text: String, dim: Boolean, learning: Boolean, onLearn: () -> Unit, onRemove: (() -> Unit)? = null) {
    val learn = T.s(if (learning) R.string.cancel else R.string.loop_key_learn)
    LocalWide.current?.let { d ->
        // in orizzontale: nome e tasto uno sotto l'altro, in un riquadro
        Row(
            Modifier.fillMaxWidth().heightIn(min = d.of(52.dp, 68.dp, 60.dp)).wWell(d.of(12.dp, 14.dp)).padding(start = d.of(13.dp, 14.dp), end = d.of(6.dp, 9.dp)),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Column(Modifier.weight(1f)) {
                WText(name, d.of(16f, 17f), weight = FontWeight.Bold, line = d.of(19f, 22f))
                WText(text, d.of(14f, 15f), color = if (learning) LocalNeu.current.primary else LocalNeu.current.ink2, line = d.of(17f, 19f), maxLines = 2)
            }
            if (onRemove != null) WRound(NavKind.CLOSE, T.s(R.string.loop_stop_remove), onRemove, size = d.of(40.dp, 44.dp))
            WBtn(learn, onLearn, height = d.of(40.dp, 44.dp), hPad = 15.dp, size = d.of(15f, 16f), description = "$learn $name")
        }
        return
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        NeuText(name, Modifier.width(84.dp), size = 14, weight = FontWeight.Bold, maxLines = 1)
        NeuText(text, Modifier.weight(1f), size = 13, alpha = if (dim) 0.6f else 1f, maxLines = 2)
        if (onRemove != null) {
            NeuButton(
                "\u2715", onRemove, Modifier.semantics { contentDescription = T.s(R.string.loop_stop_remove) },
                height = 36.dp, textSize = 13, hPadding = 10.dp,
            )
        }
        NeuButton(learn, onLearn, height = 36.dp, textSize = 13, hPadding = 14.dp)
    }
}

@Composable
private fun LoopSettings(host: PlayerHost, ls: LoopStation) {
    val m = host.recorder.metronome
    var open by rememberSaveable { mutableStateOf(true) }
    NeuWell(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            NeuFoldHeader(
                T.s(R.string.loop_settings), open, { open = !open },
                summary = if (open) null else listOf(
                    if (ls.metronome) "${m.bpm} BPM" else T.s(R.string.loop_free),
                    listOf(T.s(R.string.loop_state_overdub), T.s(R.string.loop_state_one_pass), T.s(R.string.loop_state_replace))[ls.mode],
                ).joinToString(" · "),
            )
            if (open) LoopSettingRows(host, ls)
        }
    }
}

/** Le impostazioni salvate, una sotto l'altra. */
@Composable
internal fun LoopSettingRows(host: PlayerHost, ls: LoopStation) {
    val m = host.recorder.metronome
    val wide = LocalWide.current != null
    NeuSwitchRow(T.s(R.string.loop_metronome), ls.metronome, { ls.chooseMetronome(it) })
    if (ls.metronome) {
        Stepper("−", "+", { m.stepBpm(-1); ls.push() }, { m.stepBpm(1); ls.push() }, T.s(R.string.metronome_slower), T.s(R.string.metronome_faster), true) {
            NeuText("${m.bpm} BPM", size = 24, weight = FontWeight.Bold, maxLines = 1, textAlign = TextAlign.Center)
            NeuText(T.s(R.string.metronome_beats_0, m.meter), size = 12, alpha = 0.7f, maxLines = 1, textAlign = TextAlign.Center)
        }
        Row(Modifier.fillMaxWidth(), if (wide) Arrangement.SpaceBetween else Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            NeuButton(T.s(R.string.metronome_tap), { m.tap(); ls.push() }, hPadding = if (wide) 10.dp else 20.dp)
            if (!wide) NeuLabel(T.s(R.string.metronome_beats))
            NeuMiniChoice(Metronome.METERS.map { "$it" }, Metronome.METERS.indexOf(m.meter).coerceAtLeast(0), { m.chooseMeter(Metronome.METERS[it]); ls.push() })
        }
        NeuSwitchRow(T.s(R.string.loop_count_in_bar), ls.countIn, { ls.chooseCountIn(it) })
        NeuSwitchRow(T.s(R.string.loop_click_on_loop), ls.clickOnLoop, { ls.chooseClickOnLoop(it) })
        if (ls.lengthFrames > 0 && ls.loopBpm <= 0) NeuText(T.s(R.string.loop_metronome_next), size = 12, alpha = 0.6f)
    }
    NeuLabel(T.s(R.string.loop_new_press))
    NeuChoiceRow(
        listOf(T.s(R.string.loop_state_overdub), T.s(R.string.loop_state_one_pass), T.s(R.string.loop_state_replace)), ls.mode, { ls.chooseMode(it) },
    )
    if (wide) Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        NeuLabel(T.s(R.string.loop_exit_label))
        WInfo(T.s(R.string.loop_exit_label), T.s(R.string.loop_exit_stop) + ": " + T.s(R.string.loop_exit_stop_hint) + "\n\n" + T.s(R.string.loop_exit_keep) + ": " + T.s(R.string.loop_exit_keep_hint))
    } else NeuLabel(T.s(R.string.loop_exit_label))
    NeuChoiceRow(listOf(T.s(R.string.loop_exit_stop), T.s(R.string.loop_exit_keep)), if (ls.exitKeepsPlaying) 1 else 0, { ls.chooseExitKeepsPlaying(it == 1) })
    if (!wide) NeuText(T.s(if (ls.exitKeepsPlaying) R.string.loop_exit_keep_hint else R.string.loop_exit_stop_hint), size = 12, alpha = 0.6f)
    NeuSwitchRow(T.s(R.string.loop_undo_hold), ls.undoHold, { ls.chooseUndoHold(it) })
}

/**
 * Il ⟳ della barra in alto: c'è un loop (che suona, fermo o in registrazione) e la pagina è chiusa. Il tocco la riapre.
 * Verde se suona, rosso se registra, grigio se fermo.
 */
@Composable
internal fun LoopTopButton(host: PlayerHost) {
    val ls = host.loopStation
    if (ls.isOpen || !ls.active) return
    val t = LocalNeu.current
    val color = when {
        ls.state == LoopStation.REC || ls.state == LoopStation.COUNT_IN -> RecRed
        ls.state == LoopStation.PLAY && ls.recording != 0 -> OverdubAmber
        ls.state == LoopStation.PLAY -> t.primary
        else -> t.ink.copy(alpha = 0.55f)
    }
    Box(
        Modifier
            .size(44.dp)
            .neuSurface(14.dp, small = true, pad = true)
            .clickable(role = Role.Button) { host.tunerOpen = false; host.padOpen = false; ls.open() }
            .semantics { contentDescription = T.s(R.string.loop_station) },
        contentAlignment = Alignment.Center,
    ) {
        NavIcon(NavKind.LOOP, color = color)
        if (ls.layers > 0) NeuText("${ls.layers + 1}", Modifier.align(Alignment.BottomEnd).padding(end = 4.dp), size = 10, weight = FontWeight.Bold, color = t.ink, maxLines = 1)
    }
}

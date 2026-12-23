@file:OptIn(ExperimentalLayoutApi::class)

package org.nama2.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.nama2.android.SliderSpec
import org.nama2.android.Specs
import org.nama2.android.midi.MidiActionKind
import org.nama2.android.midi.MidiMapper
import org.nama2.android.midi.MidiMapping
import org.nama2.android.midi.MidiOutcome
import org.nama2.android.midi.SwitchMode
import org.nama2.android.rig.Blocks
import org.nama2.android.rig.HoldMode
import org.nama2.android.R
import org.nama2.android.T

/** Gruppi di manopole comandabili dal pedale d'espressione. */
internal fun expressionGroups(): List<Pair<String, List<SliderSpec>>> {
    val general = listOf(Specs.master, Specs.inputGain, Specs.ampParallelBlend)
    val perBlock = Blocks.all.map { d ->
        d.name to Specs.all.filter { it.id in d.params }.distinctBy { it.id }
    }.filter { it.second.isNotEmpty() }
    return listOf(T.s(R.string.general) to general) + perBlock
}

/** Nome leggibile del parametro (con il blocco di appartenenza). */
internal fun paramName(id: Int): String {
    val spec = Specs.byId(id) ?: return T.s(R.string.parameter_0, id)
    val owner = Blocks.all.firstOrNull { id in it.params }?.name
    return if (owner != null) "$owner · ${knobLabel(spec.label)}" else knobLabel(spec.label)
}

internal fun actionText(m: MidiMapping): String = when (m.action) {
    MidiActionKind.TOGGLE_BLOCK -> "On/off " + (Blocks.all.getOrNull(m.target)?.name ?: "?")
    MidiActionKind.BLOCK_HOLD -> T.s(R.string.pedal_on_hold_0, Blocks.all.getOrNull(m.target)?.name ?: "?")
    MidiActionKind.EXPRESSION -> T.s(R.string.expression) + paramName(m.target)
    MidiActionKind.SELECT_SLOT -> m.action.label + " ${m.target + 1}"
    else -> m.action.label
}

/** I messaggi più lunghi che la riga «Ultimo messaggio» può mostrare (ogni tipo di messaggio con l'esito più lungo). */
internal fun lastMessageReserve(): List<String> {
    val outcome = listOf(
        T.s(R.string.midi_outcome_held), T.s(R.string.midi_outcome_no_short), T.s(R.string.midi_outcome_cancelled),
        T.s(R.string.midi_outcome_mode_aborted), T.s(R.string.midi_outcome_pc_off), T.s(R.string.midi_outcome_unassigned),
        T.s(R.string.midi_outcome_very_long_aborted), T.s(R.string.midi_outcome_tap_ended),
    ).maxByOrNull { it.length } ?: ""
    return listOf(
        T.s(R.string.cc_0_1_channel_2, 127, 127, 16),
        T.s(R.string.program_change_0_channel_1, 128, 16),
        T.s(R.string.note_0_1_channel_2, 127, T.s(R.string.note_released), 16),
    ).map { T.s(R.string.last_message_0, "$it → $outcome") }
}

/** Che cosa ha fatto l'ultimo messaggio, da mettere dopo il messaggio: «→ On/off Drive», «→ global preset 2»… */
internal fun outcomeText(o: MidiOutcome?): String = when (o) {
    null, MidiOutcome.Learn -> ""
    is MidiOutcome.Assigned -> " → " + actionText(o.mapping) +
        if (o.mapping.veryLong) T.s(R.string.very_long_suffix) else if (o.mapping.hold) T.s(R.string.long_suffix) else ""
    is MidiOutcome.Held -> " → " + T.s(R.string.midi_outcome_held)
    is MidiOutcome.NoShort -> " → " + T.s(R.string.midi_outcome_no_short)
    is MidiOutcome.Cancelled -> " → " + T.s(R.string.midi_outcome_cancelled)
    is MidiOutcome.ModeAborted -> " → " + T.s(R.string.midi_outcome_mode_aborted)
    is MidiOutcome.VeryLongAborted -> " → " + T.s(R.string.midi_outcome_very_long_aborted)
    is MidiOutcome.TapEnded -> " → " + T.s(R.string.midi_outcome_tap_ended)
    is MidiOutcome.Slot -> " → " + if (o.scene) T.s(R.string.scene_0, o.index + 1) else T.s(R.string.midi_global_preset_0, o.index + 1)
    MidiOutcome.ProgramOff -> " → " + T.s(R.string.midi_outcome_pc_off)
    MidiOutcome.Unassigned -> " → " + T.s(R.string.midi_outcome_unassigned)
    is MidiOutcome.LoopSwitch -> " → " + T.s(if (o.stop) R.string.loop_stop_switch_outcome else R.string.loop_switch_outcome)
}

/** Il tasto di un'assegnazione, a parole, e se il suo modo si può cambiare. */
internal class MappingKey(host: PlayerHost, m: MidiMapping) {
    // lo stesso tasto ha anche la pressione lunga: la breve agisce al rilascio, il modo del tasto non conta
    private val keyHasHold = !m.hold && host.midi.mappings.any { it.hold && it.trigger == m.trigger }
    // Program Change: un messaggio per pressione, il modo del tasto non c'è; pressione lunga: tasto momentaneo
    val hasMode = !m.action.continuous && !m.action.momentary && !m.trigger.isProgram && !m.hold && !keyHasHold
    // Hold del delay con un tasto momentaneo: il ⇄ sceglie il comportamento (Auto, Momentaneo, Fisso)
    val holdKey = hasMode && m.action == MidiActionKind.DELAY_HOLD && m.mode == SwitchMode.PRESS
    val text = m.trigger.label() + when {
        m.hold -> " · " + T.s(R.string.long_press_lower)
        keyHasHold -> " · " + T.s(R.string.short_on_release)
        holdKey -> " · " + m.holdMode.label
        hasMode -> " · " + m.mode.label
        else -> ""
    }
    /** «PAD freeze» senza rilascio: il Moment fa come il Latch e in Auto non c'è la tenuta. */
    val padNoRelease = m.action == MidiActionKind.PAD_FREEZE && (m.trigger.isProgram || m.mode == SwitchMode.EVERY)
}

/** Il ⇄ di un'assegnazione: il modo successivo del tasto, o dell'hold del delay. */
internal fun nextKeyMode(host: PlayerHost, m: MidiMapping, holdKey: Boolean) {
    if (holdKey) { host.midi.update(m, m.copy(holdMode = m.holdMode.next())); return }
    val modes = SwitchMode.entries
    host.midi.update(m, m.copy(mode = modes[(modes.indexOf(m.mode) + 1) % modes.size]))
}

@Composable
private fun MappingRow(host: PlayerHost, m: MidiMapping) {
    val t = LocalNeu.current
    var confirm by remember { mutableStateOf(false) }
    val k = MappingKey(host, m)
    Row(
        Modifier.fillMaxWidth().background(t.surfaceVar, RoundedCornerShape(14.dp)).padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f)) {
            NeuText(actionText(m), size = 14, weight = FontWeight.Medium, maxLines = 1)
            val trigger = k.text
            // «tocca di nuovo» prende il posto del tasto, nello spazio del più lungo dei due: la riga non cresce e la ✕ da
            // toccare la seconda volta resta dov'era
            NeuText(
                if (confirm) T.s(R.string.tap_again_delete) else trigger,
                size = 11, alpha = if (confirm) 1f else 0.65f, color = if (confirm) ClipRed else t.ink, maxLines = 2,
                reserve = listOf(trigger, T.s(R.string.tap_again_delete)), reserveAlign = Alignment.TopStart,
            )
            if (k.padNoRelease) NeuText(T.s(R.string.midi_pad_no_release), size = 11, alpha = 0.65f, maxLines = 2)
        }
        if (m.action.continuous) {
            NeuChip(
                if (m.invert) T.s(R.string.inverted) else T.s(R.string.normal), m.invert, { host.midi.update(m, m.copy(invert = !m.invert)) },
                reserve = listOf(T.s(R.string.inverted), T.s(R.string.normal)),
            )
        } else if (k.hasMode) {
            // cambia il modo del tasto (se l'apprendimento ha scelto quello sbagliato)
            SmallButton("⇄", T.s(if (k.holdKey) R.string.hold_behavior else R.string.change_key_mode), size = 34.dp) { nextKeyMode(host, m, k.holdKey) }
        }
        SmallButton("✕", T.s(R.string.delete_assignment), size = 34.dp) { if (confirm) host.midi.remove(m) else confirm = true }
    }
}

/** Nuova assegnazione: azione → bersaglio → "premi il tasto" (MIDI learn). */
@Composable
internal fun LearnDialog(host: PlayerHost, onDismiss: () -> Unit) {
    val midi = host.midi
    var action by remember { mutableStateOf<MidiActionKind?>(null) }
    var target by remember { mutableIntStateOf(-1) }
    var group by remember { mutableIntStateOf(0) }
    var holdMode by remember { mutableStateOf(HoldMode.AUTO) }
    var listening by remember { mutableStateOf(false) }
    // pressione lunga del tasto (non per il pedale d'espressione)
    var hold by remember { mutableStateOf(false) }
    val needsTarget = action == MidiActionKind.TOGGLE_BLOCK || action == MidiActionKind.BLOCK_HOLD || action == MidiActionKind.EXPRESSION
    // Chiuso in qualunque modo (Annulla, indietro, tocco fuori) smette di ascoltare. Prima indietro e tocco fuori lasciavano
    // l'apprendimento acceso: ogni messaggio finiva lì e i tasti del controller non facevano più niente.
    val close = { midi.cancelLearn(); onDismiss() }

    // appresa l'assegnazione (learning torna null) il dialogo si chiude da solo
    LaunchedEffect(listening, midi.learning) { if (listening && midi.learning == null) onDismiss() }

    AlertDialog(
        onDismissRequest = close,
        title = { DialogTitle(if (listening) T.s(R.string.press_key) else T.s(R.string.new_midi_assignment)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (listening) {
                    NeuText(
                        when {
                            action == MidiActionKind.EXPRESSION -> T.s(R.string.move_controllers_expression_pedal_or)
                            action?.momentary == true -> T.s(R.string.press_hold_release_key)
                            hold -> T.s(R.string.press_release_hold_key)
                            else -> T.s(R.string.press_release_controller_key_you)
                        },
                        size = 14,
                    )
                    // sempre due righe: i messaggi che arrivano non fanno cambiare misura alla finestra
                    NeuText(
                        midi.learnHeard ?: midi.lastEvent?.let { T.s(R.string.last_message_0, it) } ?: T.s(R.string.listening),
                        size = 12, alpha = 0.7f, minLines = 2,
                    )
                } else {
                NeuSubTitle(T.s(R.string.action))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    MidiActionKind.entries.filter { it != MidiActionKind.SELECT_SLOT && !it.perfOnly }.forEach { a ->
                        // non ancora pronte (Delay hold, Shimmer): visibili e spente, non si scelgono
                        if (a.ready) NeuChip(a.label, action == a, { action = a; target = -1 })
                        else NeuChip(T.s(R.string.coming_soon_0, a.label), false, {}, Modifier.alpha(0.4f))
                    }
                }
                // breve o lunga: un tasto può avere un'azione per ognuna (la lunga solo con tasti momentanei a CC o note)
                if (action?.continuous == false && action?.ownsKey == false) {
                    NeuSubTitle(T.s(R.string.gesture_label))
                    NeuChoiceRow(listOf(T.s(R.string.gesture_short), T.s(R.string.gesture_long)), if (hold) 1 else 0, { hold = it == 1 })
                }
                // split (7z31): FREEZE, svuota e togli strato del Pad, hold e tap del Delay, Leslie del secondo esemplare
                val stateKind = when (action) {
                    MidiActionKind.PAD_FREEZE, MidiActionKind.PAD_CLEAR, MidiActionKind.PAD_UNDO -> org.nama2.android.Block.PAD
                    MidiActionKind.DELAY_HOLD, MidiActionKind.TAP_TEMPO, MidiActionKind.TAP_MODE -> org.nama2.android.Block.DELAY
                    MidiActionKind.ROTARY_SPEED, MidiActionKind.ROTARY_HOLD -> org.nama2.android.Block.ROTARY
                    else -> -1
                }
                val stateSecond = if (stateKind >= 0) org.nama2.android.Block.secondOf(stateKind) else -1
                if (stateSecond >= 0 && host.isBlockPresent(stateSecond)) {
                    NeuSubTitle(T.s(R.string.effect))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        NeuChip(Blocks.shownName(stateKind, host.topology), target != stateSecond, { target = -1 })
                        NeuChip(Blocks.shownName(stateSecond, host.topology), target == stateSecond, { target = stateSecond })
                    }
                }
                when (action) {
                    MidiActionKind.TOGGLE_BLOCK, MidiActionKind.BLOCK_HOLD -> {
                        NeuSubTitle(T.s(R.string.effect))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            // anche i secondi esemplari sulla Board (split): ognuno ha le sue assegnazioni
                            host.topology.blocks.filter { it < org.nama2.android.Block.COUNT || host.isBlockPresent(it) }
                                .forEach { b -> NeuChip(Blocks.shownName(b, host.topology), target == b, { target = b }) }
                        }
                    }
                    MidiActionKind.EXPRESSION -> {
                        val groups = expressionGroups()
                        NeuSubTitle(T.s(R.string.knob_control))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            groups.forEachIndexed { i, g -> NeuChip(g.first, group == i, { group = i }) }
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            groups.getOrNull(group)?.second?.forEach { s -> NeuChip(knobLabel(s.label), target == s.id, { target = s.id }) }
                        }
                        NeuText(T.s(R.string.same_pedal_will_be_used), size = 11, alpha = 0.6f)
                    }
                    // il tasto fa da footswitch del Pad: il comportamento lo decide il modo del Pad, non l'assegnazione
                    MidiActionKind.PAD_FREEZE -> NeuText(T.s(R.string.midi_pad_freeze_hint), size = 11, alpha = 0.6f)
                    // loop station (§7z43): i tocchi del tasto li decide la loop station
                    MidiActionKind.LOOP_STATION -> NeuText(T.s(R.string.midi_loop_station_hint), size = 11, alpha = 0.6f)
                    // looper a 1 switch (§7z47): non apre la pagina, ne usa le impostazioni salvate
                    MidiActionKind.LOOP_ONE -> NeuText(T.s(R.string.midi_loop_one_hint), size = 11, alpha = 0.6f)
                    MidiActionKind.DELAY_HOLD -> {
                        NeuSubTitle(T.s(R.string.hold_behavior))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            HoldMode.entries.forEach { h -> NeuChip(h.label, holdMode == h, { holdMode = h }) }
                        }
                        NeuText(T.s(R.string.hold_behavior_hint), size = 11, alpha = 0.6f)
                    }
                    else -> {}
                }
                }
            }
        },
        confirmButton = {
            if (!listening) {
                TextButton(
                    onClick = { action?.let { midi.startLearn(it, target, hold && !it.continuous && !it.ownsKey, holdMode); listening = true } },
                    enabled = action != null && (!needsTarget || target >= 0),
                ) { Text(T.s(R.string.listen_controller)) }
            }
        },
        dismissButton = { TextButton(onClick = close) { Text(T.s(R.string.cancel)) } },
    )
}

/** Sezione MIDI della pagina Audio: collegamento, Program Change, assegnazioni. */
@Composable
fun MidiPanel(host: PlayerHost, modifier: Modifier = Modifier) {
    val midi = host.midi
    var adding by remember { mutableStateOf(false) }
    NeuWell(modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            NeuCardTitle(T.s(R.string.midi_controllers))
            if (!midi.available) {
                NeuText(T.s(R.string.this_phone_doesnt_support_midi), size = 12, alpha = 0.75f)
            } else {
            // il controller in uso, con la freccia che apre e chiude l'elenco dei dispositivi (più sotto)
            MidiActiveRow(midi)
            // anche che cosa ha fatto: un tasto non assegnato si vede subito
            // Riga sempre presente, con lo spazio del messaggio più lungo: ogni tasto premuto la cambia, ma la pagina sotto
            // (ricerca, assegnazioni) non si sposta. Prima compariva al primo messaggio e andava a capo secondo l'esito.
            NeuText(
                T.s(R.string.last_message_0, midi.lastEvent?.let { it + outcomeText(midi.lastOutcome) } ?: "—"),
                size = 12, alpha = 0.6f, reserveAlign = Alignment.TopStart, reserve = lastMessageReserve(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                NeuButton(
                    if (midi.scanning) T.s(R.string.searching) else T.s(R.string.search_bluetooth), { host.scanBluetoothMidi() },
                    enabled = !midi.scanning, primary = true, reserve = listOf(T.s(R.string.searching), T.s(R.string.search_bluetooth)),
                )
                midi.savedBle?.let { NeuButton(T.s(R.string.forget_0, it.name), { midi.forgetBle() }) }
            }
            MidiFoundList(midi)
            NeuSwitchRow(
                T.s(R.string.program_change_global_presets), midi.programChange, { midi.enableProgramChange(it) },
                caption = T.s(R.string.pc_1_first_preset_in),
            )
            NeuSubTitle(T.s(R.string.assignments))
            if (midi.mappings.isEmpty()) {
                NeuText(T.s(R.string.none_examples_key_turn_drive), size = 12, alpha = 0.6f)
            }
            midi.mappings.forEach { MappingRow(host, it) }
            NeuButton(T.s(R.string.add_assignment), { adding = true })
            // soglia della pressione lunga
            NeuSubTitle(T.s(R.string.long_press_after))
            val holdChoices = MidiMapper.HOLD_CHOICES_MS
            NeuChoiceRow(holdChoices.map { "$it ms" }, holdChoices.indexOf(midi.holdMs), { midi.chooseHoldMs(holdChoices[it]) })
            }
        }
    }
    if (adding) LearnDialog(host, onDismiss = { adding = false })
}

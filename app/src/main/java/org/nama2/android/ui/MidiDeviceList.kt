package org.nama2.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.nama2.android.R
import org.nama2.android.T
import org.nama2.android.midi.ActiveMidi
import org.nama2.android.midi.BleMidiDevice
import org.nama2.android.midi.BleMidiLogic
import org.nama2.android.midi.MidiController

/*
 * Dispositivi della sezione MIDI, in due pezzi:
 *  - MidiActiveRow, in alto: i controller in uso (USB e Bluetooth) e la freccia che apre e chiude l'elenco.
 *    Chiuso resta visibile solo quello in uso.
 *  - MidiFoundList, sotto i pulsanti: lo stato del collegamento (sempre) e, aperto, l'elenco della ricerca: controller
 *    MIDI, associati o già collegati al telefono e, sotto, gli altri dispositivi vicini con un nome, per le pedaliere che
 *    non annunciano il MIDI.
 * L'elenco si apre da solo con una ricerca e si chiude quando riesce il collegamento scelto (MidiController.listOpen).
 */

/** Dispositivi trovati che non sono in uso: quelli in uso stanno nella riga in alto. */
private fun listed(midi: MidiController): List<BleMidiDevice> = midi.found.filter { it.address !in midi.connectedBt }

/** Consiglio dopo una ricerca senza MIDI; con una pedaliera Bluetooth già in uso non serve più. */
private fun noMidiHint(midi: MidiController): Boolean = !midi.scanning && midi.scanFoundNoMidi && midi.connectedBt.isEmpty()

/** Aprendo l'elenco si vede qualcosa: ricerca in corso, risultati o il consiglio di una ricerca senza MIDI. */
private fun canOpen(midi: MidiController): Boolean = midi.scanning || listed(midi).isNotEmpty() || noMidiHint(midi)

/** Controller in uso, con la freccia dell'elenco. Senza controller e senza elenco: solo «Nessun controller». */
@Composable
fun MidiActiveRow(midi: MidiController) {
    val active = midi.active
    val openable = canOpen(midi)
    if (active.isEmpty() && !openable) {
        NeuText(T.s(R.string.no_controller_usb_pedalboards_connect), size = 12, alpha = 0.75f)
        return
    }
    val open = midi.listOpen && openable
    val t = LocalNeu.current
    Row(
        Modifier
            .fillMaxWidth()
            .background(t.surfaceVar, RoundedCornerShape(14.dp))
            .then(
                if (openable) Modifier.clickable(
                    onClickLabel = T.s(if (open) R.string.midi_list_hide else R.string.midi_list_show),
                    role = Role.Button,
                ) { midi.listOpen = !open }
                else Modifier
            )
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (active.isEmpty()) NeuText(T.s(R.string.no_controller_usb_pedalboards_connect), size = 14, alpha = 0.75f, maxLines = 1)
            active.forEach { a ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Led(true)
                    Column {
                        NeuText(a.name, size = 14, weight = FontWeight.Medium, maxLines = 1)
                        NeuText(kindText(a.kind) + " · " + T.s(R.string.ble_tag_in_use), size = 11, alpha = 0.6f, maxLines = 1)
                    }
                }
            }
        }
        if (openable) NeuText(if (open) "▴" else "▾", size = 16, alpha = 0.6f)
    }
}

/** Stato del collegamento e, a elenco aperto, i dispositivi della ricerca. */
@Composable
fun MidiFoundList(midi: MidiController) {
    val name = midi.connecting
    if (name != null) {
        val text = if (midi.connectingStep == 0) T.s(R.string.connecting_0, name) else T.s(R.string.ble_checking_0, name)
        NeuText(text, size = 12, alpha = 0.75f)
    } else {
        midi.waitingFor?.let { NeuText(T.s(R.string.ble_waiting_0, it), size = 12, alpha = 0.6f) }
    }
    if (!midi.listOpen || !canOpen(midi)) return
    val busy = name != null
    val list = listed(midi)
    val primary = list.filter { it.primary }
    val others = list.filter { !it.primary }
    if (midi.scanning && midi.found.none { it.primary && it.midi }) {
        NeuText(
            T.s(R.string.turn_pedalboard_on_in_bluetooth) +
                if (android.os.Build.VERSION.SDK_INT < 31) T.s(R.string.on_android_10_11_location) else "",
            size = 12, alpha = 0.6f,
        )
    }
    if (noMidiHint(midi)) NeuText(T.s(R.string.ble_no_midi_found), size = 12, alpha = 0.6f)
    primary.forEach { BleRow(midi, it, busy) }
    if (others.isNotEmpty()) {
        NeuSubTitle(T.s(R.string.ble_other_devices))
        NeuText(T.s(R.string.ble_other_devices_hint), size = 11, alpha = 0.6f)
        others.forEach { BleRow(midi, it, busy) }
    }
}

private fun kindText(k: ActiveMidi.Kind): String = when (k) {
    ActiveMidi.Kind.USB -> "USB"
    ActiveMidi.Kind.BLUETOOTH -> "Bluetooth"
    ActiveMidi.Kind.VIRTUAL -> T.s(R.string.midi_kind_virtual)
}

@Composable
private fun BleRow(midi: MidiController, d: BleMidiDevice, busy: Boolean) {
    val inUse = d.address in midi.connectedBt
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(Modifier.weight(1f)) {
            NeuText(bleName(d), size = 14, weight = FontWeight.Medium, maxLines = 1)
            NeuText(bleTags(d, inUse), size = 11, alpha = 0.6f, maxLines = 1)
        }
        if (!inUse) NeuButton(T.s(R.string.connect), { midi.connectBle(d.address) }, enabled = !busy, primary = d.primary, height = 36.dp)
    }
}

private fun bleName(d: BleMidiDevice): String =
    if (d.name == d.address) T.s(R.string.ble_unnamed_0, BleMidiLogic.mask(d.address)) else d.name

private fun bleTags(d: BleMidiDevice, inUse: Boolean): String = listOfNotNull(
    if (inUse) T.s(R.string.ble_tag_in_use) else null,
    if (d.midi) T.s(R.string.ble_tag_midi) else null,
    if (d.bonded) T.s(R.string.ble_tag_bonded) else null,
    if (d.linked && !inUse) T.s(R.string.ble_tag_linked) else null,
    if (!d.primary) T.s(R.string.ble_tag_no_midi) else null,
).joinToString(" · ")

package org.nama2.android.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.nama2.android.AudioDev
import org.nama2.android.AudioDevices
import org.nama2.android.Stat
import org.nama2.android.adpfText
import kotlin.math.max
import kotlin.math.roundToInt
import org.nama2.android.R
import org.nama2.android.T

@Composable
private fun DeviceDropdown(
    label: String,
    devices: List<AudioDev>,
    selected: AudioDev,
    enabled: Boolean,
    onSelect: (AudioDev) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        NeuSection(label, Modifier.padding(horizontal = 4.dp))
        Box {
            Row(
                Modifier
                    .fillMaxWidth()
                    .neuSurface(22.dp, small = true, pad = true, border = true)
                    .clickable(enabled = enabled) { open = true }
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                NeuText(selected.name, Modifier.weight(1f), size = 14, weight = FontWeight.Medium, maxLines = 1)
                NeuText("▾", size = 14, alpha = 0.6f)
            }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                devices.forEach { d ->
                    DropdownMenuItem(
                        text = { Text(d.name) },
                        onClick = { open = false; if (d.id != selected.id) onSelect(d) },
                    )
                }
            }
        }
    }
}

/** Pagina Audio: permesso, scheda USB, canale, buffer, skin, controller MIDI. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AudioScreen(host: PlayerHost, landscape: Boolean, modifier: Modifier = Modifier) {
    val devices: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            if (!host.hasMicPermission) {
                NeuWell(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        NeuCardTitle(T.s(R.string.audio_permission))
                        NeuText(
                            T.s(R.string.android_treats_input_usb_interface) +
                                T.s(R.string.record_audio_required_audio_processed),
                            size = 12, alpha = 0.75f,
                        )
                        NeuButton(T.s(R.string.grant_permission), { host.requestMic() }, primary = true)
                    }
                }
            }
            DeviceDropdown(T.s(R.string.input), host.inputs, host.inputDev, !host.busy) { host.selectInput(it) }
            DeviceDropdown(T.s(R.string.output), host.outputs, host.outputDev, !host.busy) { host.selectOutput(it) }
            // driver USB dell'app: da solo per le schede che Android non vede, a scelta per le altre
            host.usbDriverStatus?.let { NeuText(it, Modifier.padding(horizontal = 4.dp), size = 12, alpha = 0.75f) }
            Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                NeuChip(T.s(R.string.usb_driver_all), host.usbDriverAll, { if (!host.busy) host.selectUsbDriverAll(!host.usbDriverAll) })
            }
            val channels = if (host.inputDev.id == AudioDevices.NONE_ID) 1 else AudioDevices.selectableChannels(host.inputDev)
            if (channels >= 2) {
                NeuSection(T.s(R.string.guitar_channel), Modifier.padding(horizontal = 4.dp))
                // schede multicanale: tutti gli ingressi (IN3, IN4… prima non si potevano scegliere)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    // un canale salvato con un'altra scheda (es. IN4) che questa non ha: il motore usa l'ultimo disponibile
                    val shown = host.inputChannel.coerceAtMost(channels - 1)
                    for (ch in 0 until channels) NeuChip("IN ${ch + 1}", shown == ch, { if (host.inputChannel != ch) host.selectChannel(ch) })
                }
                // il segnale di ogni canale (a motore acceso). Sempre presenti, anche a motore spento, così la pagina non salta.
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (c in 0 until channels) NeuMeter("IN${c + 1}", host.channelLevels.getOrElse(c) { 0f }, host.running, barHeight = 6.dp)
                }
            }
            MidiPanel(host)
        }
    }

    val engine: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            NeuWell(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    NeuCardTitle(T.s(R.string.input_output_levels))
                    InputMeter(host)
                    NeuMeter("OUT", host.outLevel, host.running)
                }
            }
            NeuSection(T.s(R.string.mode), Modifier.padding(horizontal = 4.dp))
            NeuChoiceRow(listOf(T.s(R.string.expert), "Live"), if (host.easy) 1 else 0, { host.chooseEasy(it == 1) })
            NeuSection(T.s(R.string.sample_rate), Modifier.padding(horizontal = 4.dp))
            NeuChoiceRow(
                listOf(T.s(R.string.rate_auto), "44,1 kHz", "48 kHz"),
                when (host.sampleRatePref) { 44100 -> 1; 48000 -> 2; else -> 0 },
                { host.selectSampleRate(when (it) { 1 -> 44100; 2 -> 48000; else -> 0 }) },
            )
            NeuSection(T.s(R.string.output_buffer), Modifier.padding(horizontal = 4.dp))
            NeuChoiceRow(
                listOf(T.s(R.string.buffer_auto), "1", "2", "3", "4"),
                if (host.minLatency || host.bufferAuto) 0 else host.bufferBursts,
                { if (!host.minLatency) { if (it == 0) host.selectBufferAuto() else host.selectBufferBursts(it) } },
                Modifier.alpha(if (host.minLatency) 0.5f else 1f),
            )
            Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                NeuChip(T.s(R.string.minimum_latency), host.minLatency, { host.selectMinLatency(!host.minLatency) })
                if (host.minLatency) NeuText(T.s(R.string.min_latency_from_minimum), size = 12, alpha = 0.7f, maxLines = 1)
            }
            NeuSection(T.s(R.string.appearance), Modifier.padding(horizontal = 4.dp))
            // solo le skin offerte (Classic M e Classic F, §7z29)
            val skins = Skin.choices
            NeuChoiceRow(skins.map { it.label }, skins.indexOf(host.skin), { host.chooseSkin(skins[it]) })
            BackupCard(host)
            if (host.running) {
                val s = host.stats
                NeuWell(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        NeuCardTitle(T.s(R.string.engine))
                        // Righe aggiornate dieci volte al secondo: ognuna riserva lo spazio (anche su due righe) della sua
                        // versione con i numeri più lunghi, così le cifre che cambiano non fanno saltare la pagina sotto.
                        val auto = if (s[Stat.BUFFER_AUTO] > 0.5f) " · " + T.s(R.string.buffer_auto) else ""
                        NeuText(
                            "%d Hz · buffer %d (burst %d)".format(s[Stat.SAMPLE_RATE].toInt(), s[Stat.BUFFER_FRAMES].toInt(), s[Stat.FRAMES_PER_BURST].toInt()) + auto,
                            size = 13, reserveAlign = Alignment.TopStart, reserve = listOf("00000 Hz · buffer 00000 (burst 0000)$auto"),
                        )
                        val usbDirect = s[Stat.USB_DIRECT] > 0.5f
                        val mode = if (usbDirect) "USB" else if (s[Stat.EXCLUSIVE] > 0.5f) T.s(R.string.exclusive_mmap) else if (s[Stat.MMAP_OUT] > 0.5f) T.s(R.string.shared_mmap) else T.s(R.string.shared)
                        NeuText(
                            mode + (if (s[Stat.LATENCY_MS] > 0f) " · ~${s[Stat.LATENCY_MS].roundToInt()} ms" else "") + " · xrun ${s[Stat.XRUNS].toInt()}",
                            size = 13, reserveAlign = Alignment.TopStart, reserve = listOf("$mode · ~000 ms · xrun 000000"),
                        )
                        val rate = max(1f, s[Stat.SAMPLE_RATE])
                        if (usbDirect) {
                            // scheda col driver dell'app: niente ponte (stesso clock). Contano le interruzioni del flusso (il telefono ha
                            // tenuto fermo il thread USB più a lungo della coda) e la coda, che dopo un'interruzione il driver allunga da solo
                            val thread = T.s(if (s[Stat.USB_REALTIME] > 0.5f) R.string.usb_thread_realtime else R.string.usb_thread_normal)
                            NeuText(
                                T.s(R.string.usb_driver_engine_0_1_2_3, thread, s[Stat.USB_INTERRUPTIONS].toInt(), "%.1f".format(s[Stat.USB_LONGEST_GAP_MS]),
                                    s[Stat.USB_QUEUE_MS].roundToInt()),
                                size = 12, alpha = 0.7f, reserveAlign = Alignment.TopStart,
                                reserve = listOf(T.s(R.string.usb_driver_engine_0_1_2_3, thread, "000000", digitsToZero("%.1f".format(999.9f)), "00")),
                            )
                        } else NeuText(
                            T.s(
                                R.string.input_bridge_0_1_2,
                                "%.1f".format(1000f * s[Stat.BRIDGE_MARGIN] / rate),
                                "%+.0f".format(s[Stat.BRIDGE_DRIFT]),
                                s[Stat.INPUT_UNDERRUNS].toInt(),
                            ),
                            size = 12, alpha = 0.7f, reserveAlign = Alignment.TopStart,
                            reserve = listOf(T.s(R.string.input_bridge_0_1_2, digitsToZero("%.1f".format(999.9f)), "+0000", "000000")),
                        )
                        val adpf = "ADPF " + adpfText(s[Stat.ADPF].toInt())
                        NeuText(
                            "$adpf · CPU ${(s[Stat.CPU_LOAD] * 100).roundToInt()} %",
                            size = 12, alpha = 0.7f, reserveAlign = Alignment.TopStart, reserve = listOf("$adpf · CPU 000 %"),
                        )
                        // ultima riga della scheda: compare solo quando la scheda lavora a un'altra frequenza (nulla sotto si sposta)
                        val engineRate = s[Stat.SAMPLE_RATE].toInt()
                        val cardOut = s[Stat.OUT_STREAM_RATE].toInt()
                        val cardIn = s[Stat.IN_STREAM_RATE].toInt()
                        val hwOut = s[Stat.OUT_HW_RATE].toInt()
                        val hwIn = s[Stat.IN_HW_RATE].toInt()
                        if (cardOut > 0 && (cardOut != engineRate || (cardIn > 0 && cardIn != engineRate))) {
                            NeuText(
                                T.s(R.string.engine_converts_0_1, if (cardOut != engineRate) cardOut else cardIn, engineRate),
                                size = 12, alpha = 0.7f,
                            )
                        }
                        if ((hwOut > 0 && hwOut != cardOut) || (hwIn > 0 && hwIn != cardIn)) {
                            NeuText(
                                T.s(R.string.android_converts_0, if (hwOut > 0 && hwOut != cardOut) hwOut else hwIn),
                                size = 12, alpha = 0.7f,
                            )
                        }
                    }
                }
            }
            NeuWell(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    NeuCardTitle(T.s(R.string.diagnostics))
                    NeuText(T.s(R.string.if_problems_send_report), size = 12, alpha = 0.75f)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        NeuButton(T.s(R.string.send_report), { host.sendDiagnosticReport() }, primary = true)
                        NeuButton(T.s(R.string.save_diagnostic_report), { host.saveDiagnosticReport() })
                    }
                }
            }
        }
    }

    if (landscape) {
        Row(modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Box(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState())) { devices() }
            Box(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState())) { engine() }
        }
    } else {
        Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            devices(); engine()
        }
    }
}

package org.nama2.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.nama2.android.AudioDev
import org.nama2.android.AudioDevices
import org.nama2.android.InputLevel
import org.nama2.android.R
import org.nama2.android.T
import org.nama2.android.midi.MidiMapper
import org.nama2.android.midi.MidiMapping
import org.nama2.android.rig.PresetKind
import kotlin.math.log10
import kotlin.math.max

/*
 * Impostazioni in orizzontale (§7z56). Telefono: elenco delle sezioni a sinistra e una sezione alla volta a destra. Tablet:
 * tutte insieme su tre colonne. Le spiegazioni lunghe stanno dietro la «i».
 */

@Composable
internal fun WideSettings(host: PlayerHost, onPresets: () -> Unit) {
    val d = wd
    val state = LocalWideState.current
    BackupDialogs(host)
    WidePage(host, { PlateMain(host, onPresets) }) {
        if (state?.presets == true && !d.phone) {
            PresetPage(host, PresetKind.GLOBAL, -1, if (d.small) 2 else 3, { state.presets = false })
            return@WidePage
        }
        if (d.phone || d.small) SettingsList(host) else SettingsColumns(host)
    }
}

/** Telefono: elenco e sezione scelta. */
@Composable
private fun SettingsList(host: PlayerHost) {
    val d = wd
    val t = LocalNeu.current
    var open by rememberSaveable { mutableIntStateOf(0) }
    val names = listOf(
        R.string.set_cards, R.string.set_levels, R.string.set_rate, R.string.set_look, R.string.midi_controllers, R.string.set_backup,
    ).map { T.s(it) }
    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(d.gap)) {
        Column(Modifier.width(d.of(174.dp, 210.dp)).fillMaxHeight().wPanel().padding(5.dp), verticalArrangement = if (d.phone) Arrangement.SpaceBetween else Arrangement.spacedBy(4.dp)) {
            names.forEachIndexed { i, name ->
                val sel = i == open
                val shape = RoundedCornerShape(12.dp)
                Box(
                    Modifier.fillMaxWidth().height(d.of(45.dp, 52.dp))
                        .then(if (sel) Modifier.background(t.wash, shape).border(1.dp, t.washEdge, shape) else Modifier)
                        .clip(shape).selectable(sel, role = Role.Tab, onClick = { open = i }).padding(horizontal = 12.dp),
                    contentAlignment = Alignment.CenterStart,
                ) { WText(name, d.of(15f, 16f), weight = if (sel) FontWeight.Bold else FontWeight.SemiBold, color = if (sel) t.primary else t.ink) }
            }
        }
        key(open) {
            WScroll(
                // «Backup e diagnosi» è più fitta sul telefono: ci sta anche «Supportaci» senza scorrere
                Modifier.weight(1f).fillMaxHeight().wPanel(), gap = if (open == 5) d.of(8.dp, 18.dp) else d.of(14.dp, 18.dp),
                padding = PaddingValues(start = 16.dp, end = 16.dp, top = if (open == 5) 10.dp else 12.dp, bottom = if (open == 5) 10.dp else 16.dp),
            ) {
                when (open) {
                    0 -> CardsPart(host)
                    1 -> { LevelsPart(host); WHair(); EnginePart(host) }
                    2 -> RatePart(host)
                    3 -> LookPart(host, false)
                    4 -> MidiPart(host)
                    else -> { BackupPart(host); WSupportStrip(host) }
                }
            }
        }
    }
}

/** Tablet: tre colonne, ognuna scorre se non ci sta. */
@Composable
private fun SettingsColumns(host: PlayerHost) {
    @Composable
    fun panel(gap: Dp = 13.dp, content: @Composable ColumnScope.() -> Unit) =
        Column(Modifier.fillMaxWidth().wPanel().padding(horizontal = 18.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(gap), content = content)
    val pad = PaddingValues(2.dp)
    // «Supportaci» sotto le tre colonne, che scorrono nello spazio che resta
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            WScroll(Modifier.width(338.dp).fillMaxHeight(), gap = 12.dp, padding = pad) {
                panel { CardsPart(host) }
                panel { LevelsPart(host) }
                panel(6.dp) { EnginePart(host) }
            }
            WScroll(Modifier.width(396.dp).fillMaxHeight(), gap = 12.dp, padding = pad) {
                panel { LookPart(host, true) }
                panel { RatePart(host) }
                panel { BackupPart(host) }
            }
            WScroll(Modifier.weight(1f).fillMaxHeight(), padding = pad) { panel { MidiPart(host) } }
        }
        WSupportStrip(host, Modifier.padding(horizontal = 2.dp), panel = true)
    }
}

/** Titolo di un gruppo, con la «i» a destra se c'è una spiegazione. */
@Composable
private fun Head(text: String, info: String? = null) = Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    WSub(text, Modifier.weight(1f))
    if (info != null) WInfo(text, info)
}

/** Scheda d'ingresso o d'uscita: il nome, e toccandolo l'elenco. */
@Composable
private fun CardChoice(label: String, devices: List<AudioDev>, selected: AudioDev, enabled: Boolean, modifier: Modifier = Modifier, onSelect: (AudioDev) -> Unit) {
    val d = wd
    val t = LocalNeu.current
    var open by remember { mutableStateOf(false) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        WSub(label)
        Box {
            WPill({ open = true }, Modifier.fillMaxWidth(), d.of(44.dp, 48.dp, 46.dp), hPad = 16.dp, enabled = enabled, description = "$label: ${selected.name}") {
                WText(selected.name, d.of(16f, 17f), Modifier.weight(1f), FontWeight.SemiBold)
                WArrow(14.dp)
            }
            DropdownMenu(open, { open = false }, containerColor = t.surfaceVar) {
                devices.forEach { dev -> DropdownMenuItem(text = { Text(dev.name) }, onClick = { open = false; if (dev.id != selected.id) onSelect(dev) }) }
            }
        }
    }
}

/** Una riga di livello: nome (o scelta del canale), barra, dB. */
@Composable
private fun LevelRow(name: @Composable () -> Unit, peak: Float, running: Boolean, color: Color? = null, marker: Float? = null) {
    val db = 20f * log10(max(peak, 1e-6f))
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        name()
        NeuBar(if (running) ((db + 60f) / 60f).coerceIn(0f, 1f) else 0f, Modifier.weight(1f), wd.of(13.dp, 14.dp), clip = running && peak >= 0.98f, color = color, marker = marker)
        WText(
            if (running && peak > 1e-5f) "%.0f dB".format(db) else "−∞", wd.of(15f, 16f), Modifier.width(wd.of(58.dp, 64.dp)), align = TextAlign.End,
        )
    }
}

@Composable
private fun ColumnScope.CardsPart(host: PlayerHost) {
    val d = wd
    if (!host.hasMicPermission) {
        WText(T.s(R.string.audio_permission), d.of(16f, 17f), weight = FontWeight.Bold)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            WBtn(T.s(R.string.grant_permission), { host.requestMic() }, primary = true)
            Spacer(Modifier.weight(1f))
            WInfo(T.s(R.string.audio_permission), T.s(R.string.android_treats_input_usb_interface) + T.s(R.string.record_audio_required_audio_processed))
        }
        WHair()
    }
    val input: @Composable (Modifier) -> Unit = { m -> CardChoice(T.s(R.string.input), host.inputs, host.inputDev, !host.busy, m) { host.selectInput(it) } }
    val output: @Composable (Modifier) -> Unit = { m -> CardChoice(T.s(R.string.output), host.outputs, host.outputDev, !host.busy, m) { host.selectOutput(it) } }
    if (d.phone || d.small) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) { input(Modifier.weight(1f)); output(Modifier.weight(1f)) }
    else { input(Modifier.fillMaxWidth()); output(Modifier.fillMaxWidth()) }
    val channels = if (host.inputDev.id == AudioDevices.NONE_ID) 1 else AudioDevices.selectableChannels(host.inputDev)
    if (channels >= 2) {
        WSub(T.s(R.string.guitar_channel))
        // un canale salvato con un'altra scheda (es. IN4) che questa non ha: il motore usa l'ultimo disponibile
        val shown = host.inputChannel.coerceAtMost(channels - 1)
        for (ch in 0 until channels) LevelRow(
            { WChip("IN ${ch + 1}", shown == ch, { if (host.inputChannel != ch) host.selectChannel(ch) }, Modifier.width(d.of(76.dp, 78.dp)), height = d.of(40.dp, 44.dp), hPad = 0.dp) },
            host.channelLevels.getOrElse(ch) { 0f }, host.running,
        )
    }
    WSwitchRow(T.s(R.string.auto_start), host.autoStart, { host.selectAutoStart(it) })
    // driver USB dell'app: da solo per le schede che Android non vede, a scelta per le altre
    WSwitchRow(T.s(R.string.usb_driver_all), host.usbDriverAll, { if (!host.busy) host.selectUsbDriverAll(it) }, enabled = !host.busy)
    host.usbDriverStatus?.let { WMeta(it, maxLines = 3) }
}

@Composable
private fun ColumnScope.LevelsPart(host: PlayerHost) {
    var guide by remember { mutableStateOf(false) }
    if (guide) InputGuideDialog(host) { guide = false }
    WCard(T.s(R.string.input_output_levels), size = wd.of(20f, 24f, 22f))
    val name: @Composable (String) -> Unit = { WLabel(it, Modifier.width(wd.of(36.dp, 40.dp)), size = wd.of(15f, 17f, 16f)) }
    val hold = remember { InputLevel.Holder() }
    val peak = if (host.running) host.inLevel else 0f
    LaunchedEffect(peak) { hold.update(peak, System.currentTimeMillis()) }
    LevelRow({ name("IN") }, peak, host.running, inputColor(peak), if (host.running) InputLevel.fraction(hold.peakHold) else null)
    LevelRow({ name("OUT") }, host.outLevel, host.running)
    WBtn(T.s(R.string.ig_title), { guide = true })
}

@Composable
private fun ColumnScope.EnginePart(host: PlayerHost) {
    WCard(T.s(R.string.engine), size = wd.of(20f, 24f, 22f))
    if (host.running) EngineInfo(host) else WText(T.s(R.string.engine_stopped), wd.of(16f, 17f), color = LocalNeu.current.ink2)
}

@Composable
private fun ColumnScope.RatePart(host: PlayerHost) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Head(T.s(R.string.sample_rate), T.s(R.string.rate_info))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(0 to T.s(R.string.rate_auto), 44100 to "44,1 kHz", 48000 to "48 kHz").forEach { (r, s) -> WChip(s, host.sampleRatePref == r, { host.selectSampleRate(r) }) }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Head(T.s(R.string.output_buffer), T.s(R.string.buffer_info))
        Row(Modifier.alpha(if (host.minLatency) 0.5f else 1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            WChip(T.s(R.string.buffer_auto), host.minLatency || host.bufferAuto, { host.selectBufferAuto() }, enabled = !host.minLatency)
            for (b in 1..4) WChip("$b", !host.minLatency && !host.bufferAuto && host.bufferBursts == b, { host.selectBufferBursts(b) }, Modifier.widthIn(min = 46.dp), enabled = !host.minLatency)
        }
    }
    WChip(T.s(R.string.minimum_latency), host.minLatency, { host.selectMinLatency(!host.minLatency) })
}

@Composable
private fun ColumnScope.LookPart(host: PlayerHost, row: Boolean) {
    val h = wd.of(44.dp, 46.dp)
    val pad = if (row) 10.dp else 22.dp
    val mode: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            WSub(T.s(R.string.mode))
            Row(horizontalArrangement = Arrangement.spacedBy(if (row) 6.dp else 8.dp)) {
                WChip(T.s(R.string.expert), !host.easy, { host.chooseEasy(false) }, height = h, hPad = pad)
                WChip("Live", host.easy, { host.chooseEasy(true) }, height = h, hPad = pad)
            }
        }
    }
    val look: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            WSub(T.s(R.string.appearance))
            Row(horizontalArrangement = Arrangement.spacedBy(if (row) 6.dp else 8.dp)) {
                Skin.choices.forEach { s -> WChip(s.label, host.skin == s, { host.chooseSkin(s) }, height = h, hPad = pad) }
            }
        }
    }
    if (row) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { mode(); look() } else { mode(); look() }
    WHair()
    Column {
        WCard(T.s(R.string.tutorial_title), size = wd.of(20f, 24f, 22f))
        WMeta(T.s(R.string.tutorial_hint), maxLines = 2)
    }
    WBtn(T.s(R.string.tutorial_open), { host.tutorialOpen = true })
}

@Composable
private fun ColumnScope.BackupPart(host: PlayerHost) {
    val title = wd.of(20f, 24f, 22f)
    Column {
        WCard(T.s(R.string.backup_title), size = title)
        WMeta(T.s(R.string.backup_hint), maxLines = 2)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
        WBtn(T.s(R.string.backup_export), { host.exportBackup() }, enabled = !host.backupBusy)
        WBtn(T.s(R.string.backup_restore), { host.importBackup() }, enabled = !host.backupBusy)
    }
    WHair()
    Column {
        WCard(T.s(R.string.diagnostics), size = title)
        WMeta(T.s(R.string.if_problems_send_report), maxLines = 2)
    }
    WFlow(gap = 9.dp) {
        WBtn(T.s(R.string.send_report), { host.sendDiagnosticReport() }, primary = true)
        WBtn(T.s(R.string.save_report), { host.saveDiagnosticReport() })
    }
}

/** Controller MIDI: quello in uso e la ricerca, Program Change, assegnazioni, soglia della pressione lunga. */
@Composable
private fun ColumnScope.MidiPart(host: PlayerHost) {
    val d = wd
    val t = LocalNeu.current
    val midi = host.midi
    val roomy = !d.phone && !d.small
    var adding by remember { mutableStateOf(false) }
    if (adding) LearnDialog(host) { adding = false }
    if (roomy) WCard(T.s(R.string.midi_controllers), size = 24f)
    if (!midi.available) {
        WText(T.s(R.string.this_phone_doesnt_support_midi), d.base, maxLines = 3)
        return
    }
    val h = d.of(44.dp, 48.dp, 46.dp)
    val search: @Composable () -> Unit = {
        WBtn(
            T.s(if (midi.scanning) R.string.searching else if (roomy) R.string.search_bluetooth else R.string.search), { host.scanBluetoothMidi() }, primary = true,
            enabled = !midi.scanning, height = if (roomy) 46.dp else h,
            reserve = listOf(T.s(R.string.searching), T.s(if (roomy) R.string.search_bluetooth else R.string.search)),
        )
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val active = midi.active
        val text = active.joinToString(", ") { it.name + " · " + kindText(it.kind) }.ifEmpty { T.s(R.string.no_controller_usb_pedalboards_connect) }
        WPill(
            { if (canOpen(midi)) midi.listOpen = !midi.listOpen }, Modifier.weight(1f), h, hPad = 14.dp, gap = 10.dp, description = text,
        ) {
            Led(active.isNotEmpty(), size = d.of(15.dp, 17.dp))
            WText(text, d.of(16f, 17f), Modifier.weight(1f), FontWeight.SemiBold, if (active.isEmpty()) t.ink2 else t.ink)
            if (canOpen(midi)) WArrow(14.dp)
        }
        if (!roomy) search()
    }
    if (roomy || midi.lastEvent != null) WMeta(
        T.s(R.string.last_message_0, midi.lastEvent?.let { it + outcomeText(midi.lastOutcome) } ?: "—"), maxLines = 2, reserve = if (roomy) lastMessageReserve() else emptyList(),
    )
    if (roomy || midi.savedBle != null) Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
        if (roomy) search()
        midi.savedBle?.let { WBtn(T.s(R.string.forget_0, it.name), { midi.forgetBle() }, height = if (roomy) 46.dp else 38.dp, size = d.of(14f, 17f, 16f)) }
    }
    MidiFoundList(midi)
    WSwitchRow(T.s(R.string.program_change_global_presets), midi.programChange, { midi.enableProgramChange(it) }, info = T.s(R.string.pc_1_first_preset_in))
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        WSub(T.s(R.string.assignments), Modifier.weight(1f))
        WBtn(T.s(if (roomy) R.string.add_pedal else R.string.add_assignment), { adding = true }, height = d.of(38.dp, 44.dp, 42.dp), size = d.of(14f, 17f, 16f), hPad = d.of(14.dp, 17.dp))
    }
    if (midi.mappings.isEmpty()) WMeta(T.s(R.string.none_examples_key_turn_drive), maxLines = 3)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) { midi.mappings.forEach { m -> key(m) { AssignmentRow(host, m) } } }
    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
        WSub(T.s(R.string.long_press_after), size = d.of(15f, 18f, 16f))
        val choices = MidiMapper.HOLD_CHOICES_MS
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            WMinis(choices.map { "$it" }, choices.indexOf(midi.holdMs), { midi.chooseHoldMs(choices[it]) }, width = d.of(52.dp, 57.dp))
            WMeta("ms")
        }
    }
}

/** Un'assegnazione: che cosa fa, con quale tasto, e i suoi pulsanti. */
@Composable
private fun AssignmentRow(host: PlayerHost, m: MidiMapping) {
    val d = wd
    val t = LocalNeu.current
    var confirm by remember { mutableStateOf(false) }
    val k = MappingKey(host, m)
    val b = d.of(40.dp, 44.dp)
    Row(
        Modifier.fillMaxWidth().heightIn(min = d.of(50.dp, 56.dp)).wWell().padding(start = 14.dp, end = 6.dp, top = 3.dp, bottom = 3.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Column(Modifier.weight(1f)) {
            WText(actionText(m), d.of(16f, 17f), weight = FontWeight.SemiBold)
            WText(if (confirm) T.s(R.string.tap_again_delete) else k.text, d.of(14f, 15f), color = if (confirm) ClipRed else t.ink2)
            if (k.padNoRelease) WText(T.s(R.string.midi_pad_no_release), d.of(13f, 15f), color = t.ink2, maxLines = 2)
        }
        if (m.action.continuous) WChip(
            T.s(if (m.invert) R.string.inverted else R.string.normal), m.invert, { host.midi.update(m, m.copy(invert = !m.invert)) }, height = b,
            reserve = listOf(T.s(R.string.inverted), T.s(R.string.normal)),
        ) else if (k.hasMode) WRound(NavKind.SWAP, T.s(if (k.holdKey) R.string.hold_behavior else R.string.change_key_mode), { nextKeyMode(host, m, k.holdKey) }, size = b)
        WRound(NavKind.CLOSE, T.s(R.string.delete_assignment), { if (confirm) host.midi.remove(m) else confirm = true }, size = b, color = if (confirm) ClipRed else null)
    }
}

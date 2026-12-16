package org.nama2.android.ui

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.clickable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import org.nama2.android.NativeEngine
import org.nama2.android.Stat
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlin.math.roundToInt
import org.nama2.android.R
import org.nama2.android.midi.MidiActionKind
import org.nama2.android.T

private object Tab {
    const val RIG = 0
    const val AMP = 1
    const val FX = 2
    const val STUDIO = 3
    /** Pagina Impostazioni (si chiamava «Audio»): in Setup e, dal 2/12, anche in Live. */
    const val AUDIO = 4
    /** Modalità Live: pagina delle scene. */
    const val SCENE = 6
    /** Modalità Live: vista Performance, la pedaliera sullo schermo (2/12). */
    const val PERFORMANCE = 7
}

private fun statusLine(host: PlayerHost): String {
    if (!host.running) return T.s(R.string.engine_stopped)
    val s = host.stats
    val sr = s[Stat.SAMPLE_RATE].toInt()
    val rate = if (sr % 1000 == 0) "${sr / 1000} kHz" else "%.1f kHz".format(sr / 1000f)
    val lat = s[Stat.LATENCY_MS]
    val latText = if (lat > 0f) " · ~${lat.roundToInt()} ms" else ""
    val mode = if (s[Stat.EXCLUSIVE] > 0.5f) "MMAP" else "condiviso"
    return "$rate · buffer ${s[Stat.BUFFER_FRAMES].toInt()}$latText · $mode"
}

/**
 * Barra superiore: accensione motore, titolo, accordatore, CPU. La riga di stato (frequenza, buffer, latenza) e i meter
 * IN/OUT stanno sotto (verticale) o dentro (orizzontale) solo nella pagina Impostazioni; nelle altre la barra è ridotta
 * ([compact], dal 14/12 anche in Amp, effetti e Studio).
 */
@Composable
private fun TopBar(host: PlayerHost, landscape: Boolean, tunerOpen: Boolean, compact: Boolean, onTuner: () -> Unit) {
    val t = LocalNeu.current
    val cpu = host.stats[Stat.CPU_LOAD]
    val classic = t.skin.classic
    val easy = host.easy
    // Live + MIDI learn acceso (e accordatore chiuso): il tasto dell'accordatore serve ad assegnarlo
    val learnTuner = easy && host.live.learn && !tunerOpen

    val power: @Composable () -> Unit = {
        val tt = LocalNeu.current
        val shape = RoundedCornerShape(14.dp)
        Box(
            Modifier
                .size(44.dp)
                .then(
                    if (classic) Modifier
                    else if (host.running) Modifier.background(tt.bg, shape).neuSunken(14.dp, small = true)
                    else Modifier.neuSurface(14.dp, small = true, pad = true)
                )
                .clickable(enabled = !host.busy, role = Role.Switch) { host.togglePower() }
                .semantics {
                    contentDescription = T.s(R.string.audio_engine)
                    stateDescription = if (host.running) "acceso" else "spento"
                },
            contentAlignment = Alignment.Center,
        ) {
            if (classic) Led(host.running, size = 18.dp)
            else NavIcon(NavKind.POWER, color = if (host.running) tt.primary else tt.ink)
        }
    }
    val tunerButton: @Composable () -> Unit = {
        val tt = LocalNeu.current
        val shape = RoundedCornerShape(14.dp)
        Box(
            Modifier
                .size(44.dp)
                .then(
                    if (classic) Modifier
                    else if (tunerOpen) Modifier.background(tt.bg, shape).neuSunken(14.dp, small = true)
                    else Modifier.neuSurface(14.dp, small = true, pad = true)
                )
                .clickable(role = Role.Switch) {
                    // Live + MIDI learn: il tocco assegna un tasto del controller all'accordatore (apre e chiude)
                    if (learnTuner) host.midi.startLearn(MidiActionKind.TUNER, 0, host.live.learnHold) else onTuner()
                }
                .semantics {
                    contentDescription = T.s(R.string.tuner)
                    stateDescription = if (tunerOpen) "aperto" else "chiuso"
                },
            contentAlignment = Alignment.Center,
        ) {
            // nelle skin classiche il pulsante è senza fondo (sul pannello metallico): aperto = in grassetto sottolineato dal LED
            NavIcon(NavKind.TUNER, color = if (tunerOpen && !classic) tt.primary else tt.ink)
            if (learnTuner) {
                // il tasto della pressione scelta nel MIDI learn (breve o lunga)
                val assigned = host.midi.mappings.firstOrNull { it.action == MidiActionKind.TUNER && it.hold == host.live.learnHold }
                val waiting = host.midi.learning?.action == MidiActionKind.TUNER
                TriggerBadge(assigned?.let(::shortTrigger), waiting, Modifier.align(Alignment.TopEnd))
            }
        }
    }
    // Tasto per cambiare modalità: sempre nello stesso posto (sotto il titolo), in Live («Setup») e in Setup («Live»)
    val modeButton: @Composable () -> Unit = {
        val tt = LocalNeu.current
        val label = if (easy) T.s(R.string.mode_setup) else T.s(R.string.mode_live)
        val desc = if (easy) T.s(R.string.switch_expert_mode) else T.s(R.string.switch_live_mode)
        if (classic) {
            Box(
                Modifier
                    .height(30.dp)
                    .border(1.dp, tt.ink.copy(alpha = 0.6f), RoundedCornerShape(6.dp))
                    .clickable(role = Role.Button, onClickLabel = desc) { host.chooseEasy(!easy) }
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                // come la scritta di un tasto della pedaliera: Big Shoulders stretto e spaziato (§7z30)
                Text(
                    label.uppercase(), color = tt.ink, maxLines = 1, softWrap = false,
                    style = TextStyle(fontFamily = NeuFonts.condensed, fontSize = 13.5.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.1.em),
                )
            }
        } else {
            NeuButton(label, { host.chooseEasy(!easy) }, height = 34.dp)
        }
    }
    val titleBlock: @Composable (Modifier) -> Unit = { m ->
        Column(m, verticalArrangement = Arrangement.spacedBy(2.dp), horizontalAlignment = Alignment.Start) {
            NeuText(if (host.busy) T.s(R.string.wait) else "NAM A2 on Android", size = 14, weight = FontWeight.Bold, maxLines = 1)
            Box(Modifier.padding(top = 4.dp)) { modeButton() }
        }
    }
    val cpuBlock: @Composable (Modifier) -> Unit = { m ->
        // larga sempre come «100 %»: il numero che cambia non sposta l'accordatore e gli altri pulsanti della barra
        Column(m, horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            NeuLabel("CPU")
            NeuText(
                if (host.running) "${(cpu * 100).roundToInt()} %" else "—", size = 16, weight = FontWeight.Medium,
                color = if (host.running && cpu > 0.8f) ClipRed else LocalNeu.current.ink, maxLines = 1,
                textAlign = TextAlign.End, reserve = listOf("100 %"),
            )
        }
    }

    if (landscape) {
        SkinPlate(Modifier.fillMaxWidth()) {
            Row(Modifier.padding(start = 8.dp, end = 14.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                power()
                tunerButton()
                // il posto del ❄ resta anche vuoto: quando il Pad comincia a suonare titolo e meter non si spostano
                PadTopButton(host, keepPlace = true)
                LoopTopButton(host)
                titleBlock(if (compact) Modifier.weight(1f) else Modifier.width(176.dp))
                if (!compact) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        InputMeter(host, barHeight = 9.dp)
                        NeuMeter("OUT", host.outLevel, host.running, barHeight = 9.dp)
                    }
                }
                cpuBlock(Modifier.width(52.dp))
            }
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            SkinPlate(Modifier.fillMaxWidth()) {
                Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    power()
                    titleBlock(Modifier.weight(1f))
                    // il ❄ e il ⟳ del loop compaiono a sinistra dell'accordatore: prendono posto al titolo, accordatore e CPU restano fermi
                    PadTopButton(host); LoopTopButton(host); tunerButton(); cpuBlock(Modifier)
                }
            }
            if (!compact) {
                Column(Modifier.padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    // stato del motore su nastro, con la spia: non è un titolo (§7z30)
                    NeuStatus(statusLine(host), host.running)
                    InputMeter(host)
                    NeuMeter("OUT", host.outLevel, host.running)
                }
            }
        }
    }
}

/** Voci della modalità Setup (stesso ordine dei disegni). La pagina «Audio» si chiama Impostazioni dal 2/12. */
private fun setupNav(): List<Triple<Int, NavKind, String>> = listOf(
    Triple(Tab.RIG, NavKind.RIG, "Board"),
    Triple(Tab.AMP, NavKind.AMP, "Amp"),
    Triple(Tab.STUDIO, NavKind.STUDIO, "Studio"),
    Triple(Tab.AUDIO, NavKind.AUDIO, T.s(R.string.nav_settings)),
)

/** Voci della modalità Live: Rig (suono e pedali), Scene, Performance, Accordatore, Studio, Impostazioni. */
private enum class EasyNav(val kind: NavKind) {
    RIG(NavKind.RIG), SCENE(NavKind.SCENE), PERFORMANCE(NavKind.MIDI), TUNER(NavKind.TUNER), STUDIO(NavKind.STUDIO), SETTINGS(NavKind.AUDIO);

    /** Nome nella lingua corrente (letto a ogni uso: non si congela all'avvio). */
    val label: String
        get() = when (this) {
            RIG -> "Rig"
            SCENE -> "Scene"
            PERFORMANCE -> "Performance"
            TUNER -> T.s(R.string.tuner)
            STUDIO -> "Studio"
            SETTINGS -> T.s(R.string.nav_settings)
        }
}

/** Una voce della barra di navigazione. */
private class NavEntry(val kind: NavKind, val label: String, val selected: Boolean, val onClick: () -> Unit)

/**
 * In verticale la scritta della voce scelta compare accanto all'icona solo se c'è posto: con le cinque voci della modalità
 * Live «Impostazioni» o «Accordatore» non entrano nella larghezza di un telefono e resta l'icona nella pillola.
 */
@Composable
private fun navLabelFits(label: String?, count: Int, width: Dp): Boolean {
    val measurer = rememberTextMeasurer()
    if (label == null) return true
    val textWidth = with(LocalDensity.current) { measurer.measure(label.uppercase(), navLabelStyle(), maxLines = 1).size.width.toDp() }
    // come in NavItem: voce scelta = 16 + icona 22 + 8 + scritta + 16, le altre almeno 48
    return 48.dp * (count - 1) + 62.dp + textWidth <= width
}

/** Radice dell'interfaccia: skin, layout per orientamento, navigazione, dialoghi e snackbar. */
@Composable
fun NamApp(host: PlayerHost) {
    val skin = host.skin
    NeuTheme(skin) {
        val t = LocalNeu.current
        val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
        var tab by rememberSaveable { mutableIntStateOf(Tab.RIG) }
        var fx by rememberSaveable { mutableIntStateOf(FxId.DELAY) }
        var slot by rememberSaveable { mutableIntStateOf(0) }
        val tunerOpen = host.tunerOpen
        val snackbar = remember { SnackbarHostState() }

        LaunchedEffect(skin) { host.applySystemBars(skin.dark) }
        // Accordatore: analisi e mute attivi solo mentre la pagina è aperta
        LaunchedEffect(tunerOpen) { if (tunerOpen) host.tuner.open() else host.tuner.close() }
        DisposableEffect(Unit) { onDispose { host.tuner.close() } }
        // loop station aperta (anche dal tasto LOOP): via la pagina del Pad e l'accordatore, che tace l'uscita e coprirebbe il loop
        LaunchedEffect(host.loopStation.isOpen) { if (host.loopStation.isOpen) { host.padOpen = false; host.tunerOpen = false } }
        // cambiare pagina esce anche dalla loop station (come LOOP tenuto: il loop si ferma o continua secondo l'impostazione)
        val selectTab: (Int) -> Unit = { host.tunerOpen = false; host.padOpen = false; host.loopStation.exit(); tab = it }
        // Program Change e tasti «scena/preset»: scelgono la scena solo con la pagina Scene aperta
        LaunchedEffect(host.easy) { if (!host.easy && (tab == Tab.SCENE || tab == Tab.PERFORMANCE)) tab = Tab.RIG }
        // vista Performance aperta (anche con l'accordatore aperto da lì): i tasti fanno solo quello che mostra
        LaunchedEffect(host.easy, tab) { host.setPerformanceOpen(host.easy && tab == Tab.PERFORMANCE) }
        LaunchedEffect(host.easy, tunerOpen, tab) { host.live.scenePage = host.easy && !tunerOpen && tab == Tab.SCENE }
        LaunchedEffect(host.message) {
            host.message?.let { snackbar.showSnackbar(it); host.message = null }
        }
        // Statistiche e meter a ~10 Hz (lettura lock-free dal motore). In secondo piano solo col motore acceso (scheda
        // staccata, riavvio, avvisi, registrazione): col motore spento niente, Android chiudeva l'app sul tablet per la CPU
        // usata in background (10/11: 9,6 s in 5 minuti a motore spento)
        val pollOn = host.foreground || host.running
        LaunchedEffect(pollOn) {
            while (isActive && pollOn) { host.poll(); delay(100) }
        }

        val content: @Composable (Modifier) -> Unit = { m ->
            // pagina del Pad aperta dal ❄ della barra in alto (il Pad suona fuori dalla Board)
            if (host.padOpen) PadOverlay(host, landscape, onClose = { host.padOpen = false }, modifier = m)
            else if (tunerOpen) TunerScreen(host, landscape, onClose = { host.tunerOpen = false }, modifier = m)
            // loop station (§7z43): sopra le pagine, aperta dal tasto LOOP, dal ⟳ della barra in alto o da Studio
            else if (host.loopStation.isOpen) LoopStationScreen(host, landscape, m)
            else if (host.easy) {
                when (tab) {
                    Tab.STUDIO -> RecScreen(host, landscape, m)
                    Tab.SCENE -> LiveScreen(host, LivePage.SCENE, landscape, m)
                    Tab.PERFORMANCE -> PerformanceScreen(host, landscape, m)
                    Tab.AUDIO -> AudioScreen(host, landscape, m)
                    else -> LiveScreen(host, LivePage.RIG, landscape, m)
                }
            } else when (tab) {
                Tab.RIG -> RigScreen(host, landscape, onEditFx = { fx = it; selectTab(Tab.FX) }, onEditAmp = { slot = it; selectTab(Tab.AMP) }, modifier = m)
                Tab.AMP -> AmpScreen(host, slot, { slot = it }, landscape, m)
                Tab.FX -> FxScreen(host, fx, { fx = it }, landscape, m)
                Tab.STUDIO -> RecScreen(host, landscape, m)
                else -> AudioScreen(host, landscape, m)
            }
        }

        // barra superiore ridotta ovunque tranne in Impostazioni: frequenza, latenza e meter IN/OUT si vedono solo lì (14/12)
        val compact = tab != Tab.AUDIO
        // Live a schermo intero: niente barra in alto, tranne in Studio e Impostazioni
        val topBar = !(host.easy && host.live.fullScreen && !tunerOpen && tab != Tab.STUDIO && tab != Tab.AUDIO)
        val entries: List<NavEntry> = if (host.easy) {
            EasyNav.entries.map { e ->
                val selected = when (e) {
                    EasyNav.RIG -> !tunerOpen && tab != Tab.STUDIO && tab != Tab.SCENE && tab != Tab.AUDIO && tab != Tab.PERFORMANCE
                    EasyNav.SCENE -> !tunerOpen && tab == Tab.SCENE
                    EasyNav.PERFORMANCE -> !tunerOpen && tab == Tab.PERFORMANCE
                    EasyNav.TUNER -> tunerOpen
                    EasyNav.STUDIO -> !tunerOpen && tab == Tab.STUDIO
                    EasyNav.SETTINGS -> !tunerOpen && tab == Tab.AUDIO
                }
                NavEntry(e.kind, e.label, selected) {
                    when (e) {
                        EasyNav.RIG -> selectTab(Tab.RIG)
                        EasyNav.SCENE -> selectTab(Tab.SCENE)
                        EasyNav.PERFORMANCE -> selectTab(Tab.PERFORMANCE)
                        EasyNav.TUNER -> if (host.live.learn && !tunerOpen) host.midi.startLearn(MidiActionKind.TUNER, 0, host.live.learnHold) else host.tunerOpen = true
                        EasyNav.STUDIO -> selectTab(Tab.STUDIO)
                        EasyNav.SETTINGS -> selectTab(Tab.AUDIO)
                    }
                }
            }
        } else {
            setupNav().map { (id, kind, label) -> NavEntry(kind, label, !tunerOpen && (tab == id || (id == Tab.RIG && tab == Tab.FX))) { selectTab(id) } }
        }
        val navEntries: @Composable (Boolean) -> Unit = { showLabel ->
            entries.forEach { e -> NavItem(e.kind, e.label, e.selected, e.onClick, showLabel = showLabel) }
        }

        Box(Modifier.fillMaxSize().background(t.bg).skinTexture().windowInsetsPadding(WindowInsets.safeDrawing)) {
            if (landscape) {
                Row(Modifier.fillMaxSize().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    NeuPanel(Modifier.width(64.dp).fillMaxHeight(), radius = 30.dp) {
                        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically), horizontalAlignment = Alignment.CenterHorizontally) {
                            navEntries(false)
                        }
                    }
                    Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (topBar) TopBar(host, landscape = true, tunerOpen = tunerOpen, compact = compact) { host.padOpen = false; host.tunerOpen = !tunerOpen }
                        content(Modifier.weight(1f).fillMaxWidth())
                    }
                }
            } else {
                Column(Modifier.fillMaxSize().padding(start = 12.dp, end = 12.dp, top = 14.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    if (topBar) TopBar(host, landscape = false, tunerOpen = tunerOpen, compact = compact) { host.padOpen = false; host.tunerOpen = !tunerOpen }
                    content(Modifier.weight(1f).fillMaxWidth())
                    NeuPanel(Modifier.fillMaxWidth().padding(horizontal = 4.dp), radius = 30.dp) {
                        BoxWithConstraints(Modifier.fillMaxWidth().padding(8.dp)) {
                            val showLabel = navLabelFits(entries.firstOrNull { it.selected }?.label, entries.size, maxWidth)
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                navEntries(showLabel)
                            }
                        }
                    }
                }
            }
            SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = if (landscape) 8.dp else 96.dp))
        }

        host.errorDetail?.let { raw ->
            val clipboard = LocalClipboardManager.current
            val system = raw.startsWith(NativeEngine.SYSTEM_TAG)
            val detail = raw.removePrefix(NativeEngine.SYSTEM_TAG).trim()
            AlertDialog(
                onDismissRequest = { host.errorDetail = null },
                title = { DialogTitle(if (system) T.s(R.string.usb_interface_isnt_responding) else T.s(R.string.audio_start_failed)) },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (system) {
                            Text(
                                T.s(R.string.androids_audio_service_froze_while) +
                                    T.s(R.string.apps_cant_fix_usually_only)
                            )
                            Text(T.s(R.string.s_1_unplug_interface_2_restart), fontWeight = FontWeight.Bold)
                            Text(T.s(R.string.if_happens_often_save_report))
                        } else {
                            Text(
                                T.s(R.string.try_powered_interface_or_one) +
                                    T.s(R.string.other_audio_apps_closed_if)
                            )
                        }
                        SelectionContainer { Text(detail, fontSize = 12.sp) }
                    }
                },
                confirmButton = {
                    Row {
                        TextButton(onClick = { host.errorDetail = null; host.sendDiagnosticReport() }) { Text(T.s(R.string.send_report)) }
                        TextButton(onClick = { clipboard.setText(AnnotatedString(detail)); host.message = T.s(R.string.report_copied) }) { Text(T.s(R.string.copy)) }
                        TextButton(onClick = { host.errorDetail = null; host.saveDiagnosticReport() }) { Text(T.s(R.string.save_report)) }
                    }
                },
                dismissButton = { TextButton(onClick = { host.errorDetail = null }) { Text(T.s(R.string.close)) } },
            )
        }

        host.engineStuck?.let { stage ->
            AlertDialog(
                onDismissRequest = {},
                title = { DialogTitle(T.s(R.string.audio_engine_isnt_responding)) },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(T.s(R.string.android_isnt_completing_operation_0, stage))
                        Text(
                            T.s(R.string.usually_happens_when_usb_interface) +
                                T.s(R.string.save_report_helps_understand_reason) +
                                T.s(R.string.reopen_if_that_isnt_enough)
                        )
                    }
                },
                confirmButton = {
                    Row {
                        TextButton(onClick = { host.sendDiagnosticReport() }) { Text(T.s(R.string.send_report)) }
                        TextButton(onClick = { host.saveDiagnosticReport() }) { Text(T.s(R.string.save_report)) }
                        TextButton(onClick = { host.closeApp() }) { Text(T.s(R.string.close_app)) }
                    }
                },
                dismissButton = { TextButton(onClick = { host.engineStuck = null }) { Text(T.s(R.string.wait_2)) } },
            )
        }

        if (host.tone3000Slot >= 0) Tone3000Dialog(host, host.tone3000Slot)

        if (host.showSettingsDialog) {
            AlertDialog(
                onDismissRequest = { host.showSettingsDialog = false },
                title = { DialogTitle(T.s(R.string.audio_permission_required)) },
                text = {
                    Text(
                        T.s(R.string.play_through_usb_audio_interface) +
                            T.s(R.string.permission_was_denied_enable_in)
                    )
                },
                confirmButton = { TextButton(onClick = { host.showSettingsDialog = false; host.openAppSettings() }) { Text(T.s(R.string.open_settings)) } },
                dismissButton = { TextButton(onClick = { host.showSettingsDialog = false }) { Text(T.s(R.string.cancel)) } },
            )
        }
    }
}

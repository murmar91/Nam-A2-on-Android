package org.nama2.android.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.nama2.android.Block
import org.nama2.android.R
import org.nama2.android.Stat
import org.nama2.android.T
import org.nama2.android.loop.LoopStation
import org.nama2.android.midi.MidiActionKind
import org.nama2.android.rig.PresetKind
import kotlin.math.roundToInt

/*
 * Cornice dell'interfaccia orizzontale (§7z56): barra laterale con le voci, targa di metallo in alto, corpo della pagina. La
 * targa è diversa da pagina a pagina ([WidePage]): dove si suona porta il preset, in Studio la sessione, nell'accordatore i
 * suoi comandi.
 */

/** Voci della barra laterale, uguali in tutte le pagine. */
internal val LocalWideNav = compositionLocalOf<List<NavEntry>> { emptyList() }

/**
 * La finestra: margini del disegno, più larghi dalla parte della fotocamera. Le barre di Android sono nascoste e non contano
 * (tornano quando si apre una finestra di dialogo: la pagina non deve spostarsi), tranne con due app affiancate, dove restano.
 */
@Composable
internal fun WideWindow(entries: List<NavEntry>, content: @Composable () -> Unit) {
    val d = wd
    val side = d.of(10.dp, 12.dp, 10.dp)
    val edge = d.of(8.dp, 12.dp, 10.dp)
    val shared = LocalActivity.current?.isInMultiWindowMode == true
    val safe = (if (shared) WindowInsets.displayCutout.union(WindowInsets.systemBars) else WindowInsets.displayCutout).asPaddingValues()
    val dir = LocalLayoutDirection.current
    CompositionLocalProvider(LocalWideNav provides entries) {
        Box(
            Modifier.fillMaxSize().padding(
                start = safe.calculateStartPadding(dir).coerceAtLeast(side), end = safe.calculateEndPadding(dir).coerceAtLeast(side),
                top = safe.calculateTopPadding().coerceAtLeast(edge), bottom = safe.calculateBottomPadding().coerceAtLeast(edge),
            ),
        ) { content() }
    }
}

/** Una pagina: barra laterale (se non è a tutto schermo), targa e corpo. */
@Composable
internal fun WidePage(
    host: PlayerHost,
    plate: (@Composable RowScope.() -> Unit)?,
    nav: Boolean = true,
    plateHeight: Dp = wd.plateH,
    content: @Composable BoxScope.() -> Unit,
) {
    val gap = wd.of(8.dp, 12.dp, 10.dp)
    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(gap)) {
        if (nav) WideNav(host, LocalWideNav.current)
        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(wd.gap)) {
            if (plate != null) WidePlate(plateHeight, plate)
            Box(Modifier.weight(1f).fillMaxWidth(), content = content)
        }
    }
}

@Composable
private fun WideNav(host: PlayerHost, entries: List<NavEntry>) {
    val d = wd
    val t = LocalNeu.current
    val shape = RoundedCornerShape(d.of(15.dp, 20.dp, 17.dp))
    // Live con MIDI learn acceso: la voce dell'accordatore si tocca per assegnarle un tasto
    val learn = host.easy && host.live.learn && !host.tunerOpen
    Column(
        Modifier.width(d.sideW).fillMaxHeight().wPanel(d.of(22.dp, 28.dp, 24.dp)).padding(vertical = d.of(6.dp, 10.dp, 8.dp)),
        verticalArrangement = Arrangement.spacedBy(d.of(2.dp, 8.dp, 5.dp)), horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        entries.forEach { e ->
            Box {
                Column(
                    Modifier
                        .size(d.of(78.dp, 98.dp, 88.dp), d.of(53.dp, 76.dp, 66.dp))
                        .then(if (e.selected) Modifier.background(t.wash, shape).border(1.dp, t.washEdge, shape) else Modifier)
                        .clip(shape)
                        .selectable(e.selected, role = Role.Tab, onClick = e.onClick),
                    verticalArrangement = Arrangement.spacedBy(d.of(3.dp, 5.dp, 4.dp), Alignment.CenterVertically),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    NavIcon(e.kind, Modifier.size(d.of(23.dp, 29.dp, 26.dp)), if (e.selected) t.primary else t.ink2)
                    WText(
                        e.label.uppercase(), d.of(13f, 15.5f, 15f), weight = FontWeight.ExtraBold, line = d.of(14f, 18f, 16f),
                        family = NeuFonts.condensed,
                    )
                }
                if (learn && e.kind == NavKind.TUNER) TunerLearnBadge(host, Modifier.align(Alignment.TopEnd))
            }
        }
    }
}

/** Il tasto MIDI dell'accordatore, per la pressione scelta nel MIDI learn (breve o lunga). */
@Composable
internal fun TunerLearnBadge(host: PlayerHost, modifier: Modifier = Modifier) {
    val assigned = host.midi.mappings.firstOrNull { it.action == MidiActionKind.TUNER && it.hold == host.live.learnHold }
    TriggerBadge(assigned?.let(::shortTrigger), host.midi.learning?.action == MidiActionKind.TUNER, modifier)
}

// ------------------------------------------------------------------------------------------
// Targa
// ------------------------------------------------------------------------------------------

/** La targa di metallo in alto; dentro, le scritte prendono il suo inchiostro. */
@Composable
internal fun WidePlate(height: Dp = wd.plateH, content: @Composable RowScope.() -> Unit) {
    val d = wd
    val t = LocalNeu.current
    val classic = t.skin.classic
    val r = if (!d.phone) 9.dp else if (t.skin == Skin.CLASSIC_F) 10.dp else 13.dp
    val shape = RoundedCornerShape(r)
    Row(
        Modifier
            .fillMaxWidth()
            .height(height)
            .neuRaised(r, small = true, fill = if (classic) t.plateMid else t.padBottom)
            .wMetal(shape)
            .border(1.5.dp, if (classic) t.pipe else t.edge, shape)
            .padding(start = d.of(3.dp, 6.dp, 4.dp), end = d.of(10.dp, 20.dp, 15.dp)),
        horizontalArrangement = Arrangement.spacedBy(d.of(2.dp, 4.dp)), verticalAlignment = Alignment.CenterVertically,
    ) {
        CompositionLocalProvider(
            LocalNeu provides if (classic) t.copy(ink = t.plateInk, primary = t.plateInk, title = t.plateInk, secondary = t.plateInk) else t,
        ) { content() }
    }
}

/** Pulsante della targa senza fondo (spia, diapason, frecce); [active] = pagina aperta. */
@Composable
internal fun PlateIcon(
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    width: Dp = wd.of(42.dp, 50.dp, 46.dp),
    height: Dp = wd.of(44.dp, 50.dp, 46.dp),
    active: Boolean = false,
    enabled: Boolean = true,
    state: String? = null,
    role: Role = Role.Button,
    content: @Composable BoxScope.() -> Unit,
) {
    val t = LocalNeu.current
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier
            .size(width, height)
            .then(if (active) Modifier.background(t.ink.copy(alpha = 0.14f), shape).border(1.5.dp, t.ink, shape) else Modifier)
            .clip(shape)
            .clickable(enabled = enabled, role = role, onClickLabel = description, onClick = onClick)
            .semantics {
                contentDescription = description
                if (state != null) stateDescription = state
            },
        contentAlignment = Alignment.Center, content = content,
    )
}

/** Pulsante della targa col filetto. [selected] = pieno, con la scritta nel colore del metallo. */
@Composable
internal fun PlateKey(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    enabled: Boolean = true,
    description: String? = null,
    height: Dp = wd.of(38.dp, 44.dp, 40.dp),
    hPad: Dp = wd.of(10.dp, 16.dp, 13.dp),
    content: @Composable RowScope.(Color) -> Unit,
) {
    val t = LocalNeu.current
    val shape = RoundedCornerShape(8.dp)
    Row(
        modifier
            .alpha(if (enabled) 1f else 0.45f)
            .height(height)
            .then(if (selected) Modifier.background(t.ink, shape) else Modifier)
            .border(1.5.dp, t.ink, shape)
            .clip(shape)
            .clickable(enabled = enabled, role = Role.Button, onClickLabel = description, onClick = onClick)
            .semantics {
                if (description != null) contentDescription = description
                this.selected = selected
            }
            .padding(horizontal = hPad),
        horizontalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically,
    ) { content(if (selected) (if (t.skin.classic) t.plateTop else t.bg) else t.ink) }
}

/** Pulsante della targa con una scritta («Sessioni», «Concerto», «LED»). */
@Composable
internal fun PlateText(
    text: String, onClick: () -> Unit, modifier: Modifier = Modifier, selected: Boolean = false, enabled: Boolean = true, arrow: Boolean = false,
    reserve: List<String> = emptyList(),
) = PlateKey(onClick, modifier, selected, enabled) { ink ->
    WText(text, wd.of(15f, 17f, 16f), weight = FontWeight.Bold, color = ink, align = TextAlign.Center, reserve = reserve)
    if (arrow) WArrow(12.dp, ink)
}

/** Pulsante della targa con un'icona. */
@Composable
internal fun PlateGlyph(
    kind: NavKind, description: String, onClick: () -> Unit, modifier: Modifier = Modifier, selected: Boolean = false, enabled: Boolean = true,
    width: Dp = wd.of(40.dp, 48.dp, 44.dp), height: Dp = wd.of(38.dp, 44.dp, 40.dp), icon: Dp = wd.of(22.dp, 25.dp, 23.dp),
) = PlateKey(onClick, modifier.width(width), selected, enabled, description, height, 0.dp) { ink -> NavIcon(kind, Modifier.size(icon), ink) }

/** LIVE MODE / SETUP MODE. */
@Composable
internal fun PlateMode(host: PlayerHost, height: Dp = wd.of(38.dp, 44.dp, 40.dp)) {
    val label = T.s(if (host.easy) R.string.mode_setup else R.string.mode_live)
    PlateKey(
        { host.chooseEasy(!host.easy) }, description = T.s(if (host.easy) R.string.switch_expert_mode else R.string.switch_live_mode), height = height,
    ) { ink ->
        WText(
            label.uppercase(), wd.of(15f, 17f, 16f), weight = FontWeight.ExtraBold, color = ink, family = NeuFonts.condensed, spacing = 0.07f,
        )
    }
}

/** La spia: accende e spegne il motore audio. */
@Composable
internal fun PlatePower(host: PlayerHost, width: Dp = wd.of(42.dp, 50.dp, 46.dp), height: Dp = wd.of(44.dp, 50.dp, 46.dp), led: Dp = wd.of(22.dp, 26.dp, 24.dp)) =
    PlateIcon(
        T.s(R.string.audio_engine), { host.togglePower() }, width = width, height = height, enabled = !host.busy, role = Role.Switch,
        state = T.s(if (host.running) R.string.on else R.string.off),
    ) { Led(host.running, size = led) }

/** Il diapason: apre e chiude l'accordatore. In Live con MIDI learn acceso il tocco gli assegna un tasto. */
@Composable
internal fun PlateTuner(host: PlayerHost) {
    val open = host.tunerOpen
    val learn = host.easy && host.live.learn && !open
    PlateIcon(
        T.s(R.string.tuner),
        {
            if (learn) host.midi.startLearn(MidiActionKind.TUNER, 0, host.live.learnHold)
            else { host.padOpen = false; host.tunerOpen = !open }
        },
        active = open, role = Role.Switch, state = T.s(if (open) R.string.on else R.string.off),
    ) {
        NavIcon(NavKind.TUNER, Modifier.size(wd.of(25.dp, 28.dp, 26.dp)))
        if (learn) TunerLearnBadge(host, Modifier.align(Alignment.TopEnd))
    }
}

/** ❄ e ⟳: compaiono quando il Pad suona fuori dalla Board e quando il loop gira mentre si è in un'altra pagina. */
@Composable
internal fun PlateSignals(host: PlayerHost, loop: Boolean = host.loopStation.active || host.loopStation.isOpen) {
    if (padSounding(host) && !host.isBlockPresent(Block.PAD)) {
        PlateIcon(T.s(R.string.pad_open_page), { host.tunerOpen = false; host.padOpen = true }, active = host.padOpen) {
            WText("❄", wd.of(22f, 25f, 23f))
            val layers = padLayers(host)
            if (layers > 1) WText("$layers", 13f, Modifier.align(Alignment.BottomEnd).padding(end = 4.dp), FontWeight.Bold)
        }
    }
    if (loop) PlateLoop(host)
}

/** La loop station: apre e chiude la pagina; un puntino dice che sta registrando o suonando. */
@Composable
internal fun PlateLoop(host: PlayerHost) {
    val ls = host.loopStation
    PlateIcon(
        T.s(R.string.loop_station), { if (ls.isOpen) ls.exit() else { host.tunerOpen = false; host.padOpen = false; ls.open() } }, active = ls.isOpen,
    ) {
        NavIcon(NavKind.LOOP, Modifier.size(wd.of(24.dp, 27.dp, 25.dp)))
        val dot = when {
            ls.state == LoopStation.REC || ls.state == LoopStation.COUNT_IN || (ls.state == LoopStation.PLAY && ls.recording != 0) -> Color(0xFFC4161C)
            ls.state == LoopStation.PLAY -> LocalNeu.current.ink
            else -> null
        }
        if (dot != null) Box(Modifier.align(Alignment.TopEnd).padding(6.dp).size(8.dp).background(dot, CircleShape))
    }
}

@Composable
internal fun PlateCpu(host: PlayerHost) {
    val d = wd
    val cpu = host.stats[Stat.CPU_LOAD]
    val text = if (host.running) "${(cpu * 100).roundToInt()} %" else "—"
    val color = if (host.running && cpu > 0.8f) Color(0xFFA31515) else LocalNeu.current.ink
    if (d.phone) Column(Modifier.padding(start = 6.dp), horizontalAlignment = Alignment.End) {
        WLabel("CPU", size = 13f, line = 14f)
        WText(text, 16f, weight = FontWeight.SemiBold, color = color, line = 18f, align = TextAlign.End, reserve = listOf("100 %"))
    } else Row(Modifier.padding(start = 12.dp), horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.CenterVertically) {
        WLabel("CPU")
        WText(text, 21f, weight = FontWeight.SemiBold, color = color, align = TextAlign.End, reserve = listOf("100 %"))
    }
}

/** Il preset globale in uso, a parole: [name], «Preset 2 di 36» ([note]) o solo «2 di 36» ([place]). In Live si parla di suoni. */
internal class PresetNow(val name: String, val note: String, val place: String, val known: Boolean, val any: Boolean)

@Composable
internal fun presetNow(host: PlayerHost, live: Boolean = host.easy): PresetNow {
    host.presetsVersion // ricompone quando cambiano i preset
    val list = host.presets(PresetKind.GLOBAL)
    val i = list.indexOfFirst { it.id == host.activeGlobalId }
    val place = if (i >= 0) T.s(R.string.place_0_1, i + 1, list.size) else ""
    return if (live) PresetNow(
        name = if (i >= 0) list[i].name else T.s(if (list.isEmpty()) R.string.no_sound else R.string.modified_sound),
        note = if (i >= 0) T.s(R.string.sound_0_1, i + 1, list.size) else T.s(if (list.isEmpty()) R.string.global_preset else R.string.pick_sound_with_arrows),
        place = place, known = i >= 0, any = list.isNotEmpty(),
    ) else PresetNow(
        name = if (i >= 0) list[i].name else T.s(if (list.isEmpty()) R.string.no_global_preset_saved else R.string.modified_not_saved),
        note = if (i >= 0) T.s(R.string.preset_0_1, i + 1, list.size) else T.s(R.string.global_preset),
        place = place, known = i >= 0, any = list.isNotEmpty(),
    )
}

/** Corpi con cui si prova il nome del preset nella targa: grande su una riga, i nomi lunghi interi su due (§7z58). */
private val PlateNames =
    listOf(TextFit(26f, 1), TextFit(24f, 1), TextFit(22f, 1), TextFit(20f, 1), TextFit(18f, 2), TextFit(16f, 2), TextFit(14f, 2))

/** Il preset sulla targa del telefono: frecce e nome, grande quanto c'è posto; il nome apre l'elenco. [big] = pagina Rig della Live. */
@Composable
internal fun PlatePreset(host: PlayerHost, onOpen: () -> Unit, modifier: Modifier = Modifier, big: Boolean = false) {
    val p = presetNow(host)
    val t = LocalNeu.current
    val h = if (big) 52.dp else 42.dp
    val shape = RoundedCornerShape(if (big) 12.dp else 11.dp)
    val w = if (big) 54.dp else 42.dp
    val icon = if (big) 24.dp else 17.dp
    Row(
        modifier.height(h).background(Color.Black.copy(alpha = 0.1f), shape).border(1.dp, Color.Black.copy(alpha = 0.14f), shape),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PlateIcon(T.s(if (host.easy) R.string.previous_sound else R.string.previous_preset), { host.stepPreset(-1) }, width = w, height = h, enabled = p.any) {
            NavIcon(NavKind.PREV, Modifier.size(icon))
        }
        BoxWithConstraints(
            Modifier.weight(1f).fillMaxHeight().clip(shape).clickable(role = Role.Button, onClickLabel = T.s(R.string.manage_presets), onClick = onOpen),
            contentAlignment = Alignment.Center,
        ) {
            val room = maxWidth
            // una riga di testo non è mai più bassa del suo font: le due righe si avvicinano, o la seconda finisce sul bordo
            if (big) Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy((-4).dp)) {
                WName(p.name, fitText(p.name, room, 31f, 31f * 0.72f, spacing = 0.02f), color = t.ink, line = 31f)
                WText(p.note, 14f, weight = FontWeight.SemiBold, color = t.ink, line = 16f)
            } else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                BoxWithConstraints(Modifier.weight(1f, fill = false)) {
                    val fit = fitLines(p.name, maxWidth, PlateNames, FontWeight.ExtraBold, NeuFonts.heading, 0.02f)
                    WName(p.name, fit.size, color = t.ink, line = fit.size, maxLines = fit.lines, align = TextAlign.Center)
                }
                // con le spie del Pad e del loop accese il posto è poco: resta solo il nome
                if (p.place.isNotEmpty() && room >= 215.dp) WText(p.place, 14f, weight = FontWeight.SemiBold, color = t.ink)
            }
        }
        PlateIcon(T.s(if (host.easy) R.string.next_sound else R.string.next_preset), { host.stepPreset(1) }, width = w, height = h, enabled = p.any) {
            NavIcon(NavKind.NEXT, Modifier.size(icon))
        }
    }
}

/** Titolo sulla targa (sessione, accordatore, loop station) con una riga sotto. */
@Composable
internal fun RowScope.PlateTitle(title: String, note: String, modifier: Modifier = Modifier, upper: Boolean = true) {
    val d = wd
    val size = d.of(21f, 25f, 22f)
    Column(modifier.weight(1f).padding(start = d.of(7.dp, 10.dp, 7.dp))) {
        if (upper) WCard(title, size = size) else WName(title, d.of(25f, 27f, 25f), color = LocalNeu.current.ink)
        if (note.isNotEmpty()) WText(note, d.of(if (upper) 13f else 14f, 16f, 15f), weight = FontWeight.SemiBold, line = d.of(if (upper) 15f else 16f, 19f, 17f))
    }
}

/** La targa delle pagine senza comandi propri: preset sul telefono, nome dell'app sul tablet. */
@Composable
internal fun RowScope.PlateMain(host: PlayerHost, onPresets: () -> Unit, extra: @Composable RowScope.() -> Unit = {}) {
    val d = wd
    PlatePower(host)
    if (!(d.phone && host.easy)) PlateTuner(host) // in Live sul telefono l'accordatore è già nella barra laterale
    PlateSignals(host)
    extra()
    if (d.phone) {
        PlatePreset(host, onPresets, Modifier.weight(1f).padding(start = 4.dp, end = 8.dp))
    } else {
        WText(
            if (host.busy) T.s(R.string.wait) else APP_TITLE, d.of(19f, 21f, 19f), Modifier.padding(start = 8.dp, end = 10.dp), FontWeight.Bold,
            reserve = listOf(APP_TITLE),
        )
        PlateMode(host)
        Spacer(Modifier.weight(1f))
    }
    if (d.phone) PlateMode(host)
    PlateCpu(host)
}

/** Riquadro aperto sopra la pagina, a destra, che scorre: ✕ o indietro lo chiudono. [head] = comandi accanto al titolo. */
@Composable
internal fun BoxScope.WSheet(
    title: String, onClose: () -> Unit, width: Dp = wd.of(330.dp, 460.dp, 380.dp), head: @Composable RowScope.() -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    val d = wd
    BackHandler(onBack = onClose)
    val side = d.of(14.dp, 20.dp, 16.dp)
    val edge = d.of(8.dp, 14.dp, 10.dp)
    Column(
        // i tocchi sul fondo del riquadro non arrivano alla pagina sotto
        Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(width).pointerInput(Unit) { detectTapGestures { } }.wPanel()
            .border(1.dp, LocalNeu.current.edge, RoundedCornerShape(d.panelR)),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = side, end = edge, top = edge), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            WCard(title, Modifier.weight(1f))
            head()
            WRound(NavKind.CLOSE, T.s(R.string.close), onClose)
        }
        WScroll(Modifier.weight(1f).fillMaxWidth(), gap = d.of(12.dp, 16.dp), padding = PaddingValues(start = side, end = side, top = 10.dp, bottom = 16.dp), content = content)
    }
}

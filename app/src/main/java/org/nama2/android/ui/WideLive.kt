package org.nama2.android.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.nama2.android.Block
import org.nama2.android.Param
import org.nama2.android.R
import org.nama2.android.T
import org.nama2.android.midi.MidiActionKind
import org.nama2.android.rig.Blocks
import org.nama2.android.rig.EasyMacros
import org.nama2.android.rig.PresetKind
import org.nama2.android.rig.Scene
import org.nama2.android.rig.SceneSet

/*
 * Modalità Live in orizzontale (§7z56): pagina Rig (suono, scene, le targhe dei NAM con tre manopole, i pedali grandi) e
 * pagina Scene. Sul telefono Editor e MIDI learn stanno nel ⋯ della targa.
 */

/** Editor e MIDI learn, uno alla volta. */
private class LiveTools(private val host: PlayerHost, val edit: Boolean, private val onEdit: (Boolean) -> Unit) {
    val learn: Boolean get() = host.live.learn

    fun toggleEdit() {
        if (!edit) { host.live.learn = false; host.midi.cancelLearn() }
        onEdit(!edit)
    }

    fun toggleLearn() {
        val on = !learn
        host.live.learn = on
        if (on) onEdit(false) else { host.midi.cancelLearn(); host.live.learnHold = false }
    }
}

@Composable
internal fun WideLive(host: PlayerHost, page: LivePage, onPresets: () -> Unit) {
    val d = wd
    val live = host.live
    val midi = host.midi
    var edit by rememberSaveable { mutableStateOf(false) }
    // pedale o NAM aperto per la modifica (-1 = nessuno): si apre col doppio tocco, si chiude con «Fatto»
    var editing by rememberSaveable { mutableIntStateOf(-1) }
    val tools = LiveTools(host, edit) { edit = it }
    // uscendo dalla pagina quello che aspettava un tasto MIDI smette di aspettarlo, come in verticale
    DisposableEffect(Unit) { onDispose { if (midi.learning != null) midi.cancelLearn() } }
    if (page == LivePage.RIG && editing >= 0 && (editing in live.pedals || (Block.isNam(editing) && host.isBlockPresent(editing)))) {
        LiveEdit(host, editing, { editing = it }, { editing = -1 }, onPresets)
        return
    }
    val state = LocalWideState.current
    val big = d.phone && page == LivePage.RIG
    val hidden = live.fullScreen
    val plate: @Composable RowScope.() -> Unit = { if (big) RigPlate(host, tools, onPresets) else PlateMain(host, onPresets) }
    WidePage(host, if (hidden) null else plate, plateHeight = if (big) 60.dp else d.plateH) {
        if (state?.presets == true && !d.phone) {
            PresetPage(host, PresetKind.GLOBAL, -1, if (d.small) 2 else 3, { state.presets = false })
            return@WidePage
        }
        Column(Modifier.fillMaxSize()) {
            if (hidden) WMenuHandle { live.fullScreen = false }
            if (page == LivePage.RIG) RigBody(host, tools, onPresets) { editing = it } else SceneBody(host, tools)
        }
    }
}

/** Col menu nascosto resta una linguetta in alto per farlo tornare. */
@Composable
internal fun WMenuHandle(onShow: () -> Unit) = Box(
    Modifier.fillMaxWidth().height(wd.of(20.dp, 28.dp, 24.dp)).clickable(role = Role.Button, onClickLabel = T.s(R.string.show_menu), onClick = onShow)
        .semantics { contentDescription = T.s(R.string.show_menu) },
    contentAlignment = Alignment.Center,
) { Box(Modifier.size(64.dp, 6.dp).background(LocalNeu.current.ink.copy(alpha = 0.3f), RoundedCornerShape(3.dp))) }

/** Targa alta del telefono: il suono in grande, e il ⋯ con Editor, MIDI learn e «nascondi il menu». */
@Composable
private fun RowScope.RigPlate(host: PlayerHost, tools: LiveTools, onPresets: () -> Unit) {
    PlatePower(host, 46.dp, 54.dp, 24.dp)
    PlateSignals(host)
    PlatePreset(host, onPresets, Modifier.weight(1f).padding(start = 2.dp, end = 8.dp), big = true)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        Box {
            var menu by remember { mutableStateOf(false) }
            PlateGlyph(NavKind.DOTS, T.s(R.string.more_options), { menu = true }, selected = tools.edit || tools.learn, width = 44.dp, height = 44.dp)
            val on = { text: String, active: Boolean -> if (active) "✓ $text" else text }
            WMenu(
                menu, listOf(
                    WMenuItem(on("Editor", tools.edit)) { tools.toggleEdit() },
                    WMenuItem(on("MIDI learn", tools.learn)) { tools.toggleLearn() },
                    WMenuItem(T.s(R.string.hide_menu)) { host.live.fullScreen = true },
                ),
            ) { menu = false }
        }
        PlateMode(host, 44.dp)
    }
    PlateCpu(host)
}

/** Pulsante squadrato (Editor, MIDI learn, nascondi il menu); acceso prende il velo del colore principale. */
@Composable
private fun WTool(
    kind: NavKind, label: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, height: Dp = wd.of(40.dp, 50.dp, 48.dp),
    text: Boolean = true,
) {
    val d = wd
    val t = LocalNeu.current
    val r = d.of(13.dp, 16.dp, 15.dp)
    val shape = RoundedCornerShape(r)
    Row(
        modifier.height(height)
            .then(if (selected) Modifier.background(t.wash, shape).border(1.dp, t.washEdge, shape) else Modifier.neuSurface(r, small = true, pad = true, border = true))
            .clip(shape).clickable(role = Role.Switch, onClickLabel = label, onClick = onClick)
            .semantics { contentDescription = label; stateDescription = T.s(if (selected) R.string.on else R.string.off) }
            .padding(horizontal = if (text) d.of(13.dp, 18.dp, 14.dp) else 0.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(d.of(8.dp, 12.dp, 9.dp), Alignment.CenterHorizontally),
    ) {
        NavIcon(kind, Modifier.size(d.of(18.dp, 23.dp, 21.dp)), if (selected) t.primary else t.ink)
        if (text) WText(label, d.of(15f, 18f, 16f), weight = FontWeight.Bold, color = if (selected) t.primary else t.ink)
    }
}

/** MIDI learn acceso: pressione breve o lunga, che cosa toccare (o il tasto arrivato), e «Fatto». */
@Composable
private fun LearnRow(host: PlayerHost, tools: LiveTools, page: LivePage) {
    val d = wd
    val live = host.live
    Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(d.of(10.dp, 16.dp, 12.dp))) {
        // vale per il prossimo tocco: cambiando scelta un tocco già fatto smette di aspettare il tasto
        WMinis(
            listOf(T.s(R.string.gesture_short), T.s(R.string.gesture_long)), if (live.learnHold) 1 else 0,
            { live.learnHold = it == 1; host.midi.cancelLearn() },
        )
        WText(
            learnHint(host, page), d.of(14f, 17f, 15f), Modifier.weight(1f), FontWeight.SemiBold, line = d.of(17f, 21f, 18f), maxLines = 2,
            color = if (host.midi.learning != null) LocalNeu.current.primary else LocalNeu.current.ink,
        )
        WBtn(T.s(R.string.done), { tools.toggleLearn() }, primary = true)
    }
}

// ------------------------------------------------------------------------------------------
// Rig
// ------------------------------------------------------------------------------------------

@Composable
private fun ColumnScope.RigBody(host: PlayerHost, tools: LiveTools, onPresets: () -> Unit, onOpen: (Int) -> Unit) {
    val d = wd
    var adding by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    if (adding) AddPedalDialog(host) { adding = false }
    if (saving) SaveSoundDialog(host) { saving = false }
    if (!d.phone) SoundPanel(host, tools, onPresets)
    val row = d.of(44.dp, 60.dp, 50.dp)
    Box(Modifier.fillMaxWidth().padding(top = d.of(0.dp, 13.dp, 10.dp)).height(row)) {
        when {
            tools.learn -> LearnRow(host, tools, LivePage.RIG)
            tools.edit -> Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                WTool(NavKind.SNAPSHOT, T.s(R.string.save_preset), false, { saving = true })
                WTool(NavKind.PLUS, T.s(R.string.add_pedal), false, { adding = true })
                Spacer(Modifier.weight(1f))
                WBtn(T.s(R.string.done), { tools.toggleEdit() }, primary = true)
            }
            else -> WSceneChips(host, row, d.of(17f, 21f, 18f), share = true, editAll = !d.phone && !d.small)
        }
    }
    Row(Modifier.fillMaxWidth().weight(1f).padding(top = d.of(8.dp, 14.dp, 10.dp)), horizontalArrangement = Arrangement.spacedBy(d.of(8.dp, 15.dp, 11.dp))) {
        AmpPlates(host, tools.edit, onOpen, if (d.phone) Modifier.width(316.dp) else Modifier.weight(1f))
        PedalArea(host, tools, onOpen, Modifier.weight(1f))
    }
}

/** Scelta del suono sul tablet: strumenti, frecce grandi e il nome. */
@Composable
private fun SoundPanel(host: PlayerHost, tools: LiveTools, onPresets: () -> Unit) {
    val d = wd
    val t = LocalNeu.current
    val p = presetNow(host)
    val hidden = host.live.fullScreen
    val arrow = d.of(62.dp, 80.dp, 62.dp)
    val name: @Composable (Modifier) -> Unit = { m ->
        BoxWithConstraints(m.clip(RoundedCornerShape(16.dp)).clickable(role = Role.Button, onClickLabel = T.s(R.string.manage_presets), onClick = onPresets)) {
            val room = maxWidth
            val max = if (d.small) 46f else 62f
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(if (d.small) 0.dp else 4.dp)) {
                if (!d.small) WLabel(T.s(R.string.choose_sound), size = 18f, color = t.secondary)
                WName(p.name, fitText(p.name, room, max, max * 0.45f, spacing = 0.02f), color = if (p.known) t.title else t.ink, line = max)
                WText(p.note, if (d.small) 16f else 18f, weight = FontWeight.Medium, color = t.ink2, line = if (d.small) 20f else 23f)
            }
        }
    }
    val prev: @Composable () -> Unit = { WRound(NavKind.PREV, T.s(R.string.previous_sound), { host.stepPreset(-1) }, size = arrow, icon = arrow * 0.4f, enabled = p.any) }
    val next: @Composable () -> Unit = { WRound(NavKind.NEXT, T.s(R.string.next_sound), { host.stepPreset(1) }, size = arrow, icon = arrow * 0.4f, enabled = p.any) }
    val hide: @Composable () -> Unit = {
        if (!hidden) WTool(NavKind.CHEVRON_UP, T.s(R.string.hide_menu), false, { host.live.fullScreen = true }, Modifier.width(d.of(40.dp, 50.dp, 48.dp)), text = false)
    }
    if (d.small) Row(
        Modifier.fillMaxWidth().height(92.dp).wPanel().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (!hidden) {
            WTool(NavKind.EDIT, "Editor", tools.edit, { tools.toggleEdit() }, Modifier.width(48.dp), text = false)
            WTool(NavKind.MIDI, "MIDI learn", tools.learn, { tools.toggleLearn() }, Modifier.width(48.dp), text = false)
        }
        prev()
        name(Modifier.weight(1f))
        next()
        hide()
    } else Row(
        Modifier.fillMaxWidth().height(156.dp).wPanel().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(Modifier.width(164.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (!hidden) {
                WTool(NavKind.EDIT, "Editor", tools.edit, { tools.toggleEdit() }, Modifier.fillMaxWidth())
                WTool(NavKind.MIDI, "MIDI learn", tools.learn, { tools.toggleLearn() }, Modifier.fillMaxWidth())
            }
        }
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterHorizontally)) {
            prev()
            name(Modifier.width(500.dp))
            next()
        }
        Box(Modifier.width(164.dp), contentAlignment = Alignment.CenterEnd) { hide() }
    }
}

/** Le targhe degli ampli: una per ogni NAM presente; senza NAM resta una targa sola con le tre manopole. */
@Composable
private fun AmpPlates(host: PlayerHost, edit: Boolean, onOpen: (Int) -> Unit, modifier: Modifier) {
    val amps = listOf(Block.NAM1, Block.NAM2).filter { host.isBlockPresent(it) }
    Column(modifier.fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(wd.of(8.dp, 13.dp, 10.dp))) {
        if (amps.isEmpty()) AmpPlate(host, -1, -1, false, onOpen, Modifier.weight(1f))
        amps.forEach { b -> key(b) { AmpPlate(host, b, if (amps.size > 1) slotOf(b) else -1, edit, onOpen, Modifier.weight(1f)) } }
    }
}

/**
 * Drive, Tono e Volume (scala 0–10) su una targa di metallo. [macro] = il NAM su cui agisce il Drive (-1 = tutti). Con
 * l'Editor un tocco apre il NAM e il cestino lo toglie.
 */
@Composable
private fun AmpPlate(host: PlayerHost, block: Int, macro: Int, edit: Boolean, onOpen: (Int) -> Unit, modifier: Modifier) {
    val d = wd
    val on = block < 0 || host.params[Blocks.def(block).onParam] > 0.5f
    val title = if (block < 0) null else "NAM ${slotOf(block) + 1} · " + (host.slots[slotOf(block)].fileName ?: T.s(R.string.no_model_loaded))
    Box(modifier.fillMaxWidth()) {
        WAmpPlate(on, Modifier.fillMaxSize()) {
            if (title != null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (!d.phone) NavIcon(NavKind.AMP, Modifier.size(27.dp))
                WTile(title, d.of(20f, 26f), Modifier.weight(1f).padding(end = if (edit) 44.dp else 0.dp), spacing = 0.02f, line = d.of(22f, 29f))
            }
            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                val w = maxWidth
                val h = maxHeight
                val side = h < d.of(100.dp, 90.dp, 80.dp) // poca altezza: valore e nome di fianco alla manopola
                val value = d.of(21f, 25f, 20f)
                val under = with(LocalDensity.current) { (value * 1.18f).sp.toDp() + d.labelLine.sp.toDp() } + 2.dp
                // di fianco: le tre manopole si stringono quanto serve perché valore e nome stiano per intero (non «VOL…»)
                val fit = if (!side) 0.dp else {
                    val measurer = rememberTextMeasurer()
                    val number = wStyle(19f, 19f * 1.1f, FontWeight.Bold)
                    val caption = wStyle(13.5f, 13.5f * 1.17f, FontWeight.Bold, NeuFonts.condensed, 0.02f)
                    with(LocalDensity.current) {
                        fun width(text: String, style: TextStyle) = measurer.measure(text, style, softWrap = false, maxLines = 1).size.width
                        val widest = width(EasyMacros.scaleText(1f), number)
                        val columns = (0 until EasyMacros.COUNT).sumOf { maxOf(widest, width(EasyMacros.names[it].uppercase(), caption)) }
                        (w - columns.toDp()) / EasyMacros.COUNT - 5.dp
                    }
                }
                val size = if (side) minOf(h - 6.dp, fit).coerceIn(40.dp, 58.dp) else minOf(h - under, w / EasyMacros.COUNT - 12.dp).coerceIn(48.dp, d.of(112.dp, 150.dp, 112.dp))
                val read: (Int) -> Float = { host.params[it] }
                Row(Modifier.fillMaxWidth(), if (side) Arrangement.SpaceBetween else Arrangement.SpaceAround, Alignment.CenterVertically) {
                    for (m in 0 until EasyMacros.COUNT) {
                        val f = EasyMacros.fraction(m, read, macro)
                        val name = EasyMacros.names[m]
                        val text = EasyMacros.scaleText(f)
                        val set: (Float) -> Unit = { nf -> EasyMacros.changes(m, nf, macro).forEach { (id, v) -> host.setParam(id, v) } }
                        val reset = { set(EasyMacros.fraction(m, { Param.DEFAULTS[it] }, macro)) }
                        if (side) WSideKnob(name, text, f, set, reset, size, 19f, 13.5f, reserve = listOf(EasyMacros.scaleText(1f)))
                        else Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            NeuKnob(name, text, f, set, size = size, onReset = reset, showText = false)
                            WText(text, value, weight = FontWeight.Bold, line = value * 1.18f, align = TextAlign.Center, reserve = listOf(EasyMacros.scaleText(1f)))
                            WLabel(name)
                        }
                    }
                }
            }
        }
        if (edit && block >= 0) {
            // con l'Editor le manopole non si girano: un tocco sulla targa apre il NAM
            Box(Modifier.matchParentSize().clickable(role = Role.Button) { onOpen(block) }.semantics { contentDescription = T.s(R.string.open_0, title ?: "NAM") })
            WRound(
                NavKind.TRASH, T.s(R.string.remove) + " NAM ${slotOf(block) + 1}", { host.setBlockPresent(block, false) },
                Modifier.align(Alignment.TopEnd).padding(6.dp), size = d.of(38.dp, 44.dp), icon = 20.dp,
            )
        }
    }
}

/** I pedali grandi, tre per riga e alti quanto c'è posto; sotto, il SUSTAIN del Pad se è sulla Board. */
@Composable
private fun PedalArea(host: PlayerHost, tools: LiveTools, onOpen: (Int) -> Unit, modifier: Modifier) {
    val d = wd
    val gap = d.of(8.dp, 15.dp, 11.dp)
    val pad = host.isBlockPresent(Block.PAD)
    Column(modifier.fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(gap)) {
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
            val rows = ((LivePedals(host).blocks.size + 2) / 3).coerceAtLeast(2)
            val cell = ((maxHeight - gap * (rows - 1)) / rows).coerceAtLeast(d.of(70.dp, 110.dp, 86.dp))
            val scroll = rememberScrollState()
            Column(Modifier.fillMaxSize().fadeScroll(scroll, vertical = true, size = 12.dp).verticalScroll(scroll)) {
                LivePedalGrid(
                    host, tools.edit, tools.learn, Modifier.height(cell), {}, onOpen, spacing = gap, addRow = false, trashAt = Alignment.BottomStart,
                ) { b, on, m -> WLivePedal(pedalName(b), pedalEnamel(b), on, m) }
            }
        }
        if (pad) LiveFreezeBar(host, tools.learn, height = d.of(56.dp, 72.dp, 62.dp))
    }
}

/** Un pedale aperto: i suoi controlli (o il NAM) al posto della pagina; «Fatto» torna indietro. */
@Composable
private fun LiveEdit(host: PlayerHost, block: Int, onBlock: (Int) -> Unit, onClose: () -> Unit, onPresets: () -> Unit) {
    BackHandler(onBack = onClose)
    val name = if (Block.isNam(block)) "NAM ${slotOf(block) + 1}" else pedalName(block)
    val plate: @Composable RowScope.() -> Unit = { DonePlate(host, name, presetNow(host).name, onClose) }
    if (Block.isNam(block)) {
        WideAmp(host, slotOf(block), { onBlock(if (it == 0) Block.NAM1 else Block.NAM2) }, onPresets, plate)
        return
    }
    WidePage(host, plate) {
        // manopole nel colore del pedale della Live (il Chorus qui è viola)
        CompositionLocalProvider(LocalPedalEnamel provides ::pedalEnamel) { PedalPanel(host, FxId.ofBlock(block), Modifier.fillMaxSize()) }
    }
}

/** Targa delle pagine che si chiudono con «Fatto»: spia, che cosa si modifica e dentro quale suono. */
@Composable
internal fun RowScope.DonePlate(host: PlayerHost, title: String, note: String, onDone: () -> Unit) {
    PlatePower(host)
    if (!(wd.phone && host.easy)) PlateTuner(host)
    PlateSignals(host)
    PlateTitle(title, note)
    PlateKey(onDone, selected = true, description = T.s(R.string.done)) { ink ->
        NavIcon(NavKind.CHECK, Modifier.size(wd.of(20.dp, 23.dp, 21.dp)), ink)
        WText(T.s(R.string.done), wd.of(15f, 17f, 16f), weight = FontWeight.Bold, color = ink)
    }
    PlateCpu(host)
}

// ------------------------------------------------------------------------------------------
// Scene
// ------------------------------------------------------------------------------------------

@Composable
private fun ColumnScope.SceneBody(host: PlayerHost, tools: LiveTools) {
    val d = wd
    host.scenesVersion // ricompone quando cambiano le scene
    val set = host.scenes
    val scenes = set.scenes.toList()
    val hidden = host.live.fullScreen
    var naming by remember { mutableStateOf<Scene?>(null) }
    Row(
        Modifier.fillMaxWidth().height(d.of(40.dp, 50.dp, 48.dp)), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(d.of(8.dp, 11.dp, 9.dp)),
    ) {
        if (tools.learn) Box(Modifier.weight(1f)) { LearnRow(host, tools, LivePage.SCENE) }
        else {
            if (tools.edit) {
                if (set.size < SceneSet.MAX) WTool(NavKind.PLUS, T.s(R.string.add_scene), false, { host.addScene() })
            } else if (scenes.size > 1) {
                // dove vanno le modifiche fatte sullo schermo
                val h = d.of(40.dp, 50.dp, 46.dp)
                WChip(T.s(R.string.scenes_edit_this), !set.editAll, { host.setSceneEditAll(false) }, height = h, hPad = d.of(13.dp, 20.dp, 16.dp))
                WChip(T.s(R.string.scenes_edit_all), set.editAll, { host.setSceneEditAll(true) }, height = h, hPad = d.of(13.dp, 20.dp, 16.dp))
            }
            if (tools.edit || scenes.size == 1 || set.editAll) WInfo("Scene", T.s(R.string.scenes_hint) + "\n\n" + T.s(R.string.scenes_edit_all) + ": " + T.s(R.string.scenes_edit_all_on))
            Spacer(Modifier.weight(1f))
            if (!hidden) {
                WTool(NavKind.EDIT, "Editor", tools.edit, { tools.toggleEdit() })
                WTool(NavKind.MIDI, "MIDI learn", false, { tools.toggleLearn() })
                if (!d.phone) WTool(NavKind.CHEVRON_UP, T.s(R.string.hide_menu), false, { host.live.fullScreen = true }, Modifier.width(d.of(40.dp, 50.dp, 48.dp)), text = false)
            }
        }
    }
    val gap = d.of(8.dp, 15.dp, 11.dp)
    BoxWithConstraints(Modifier.fillMaxWidth().weight(1f).padding(top = d.of(8.dp, 14.dp, 10.dp))) {
        // fino a quattro in due colonne, come nel disegno; di più su tre o quattro, sempre due righe
        val columns = if (scenes.size <= 4) 2 else (scenes.size + 1) / 2
        val cell = (maxHeight - gap) / 2
        DragGrid(
            count = scenes.size,
            keyOf = { System.identityHashCode(scenes[it]) },
            columns = columns,
            cell = Modifier.height(cell),
            draggable = tools.edit, // le scene si spostano solo nell'Editor; il tocco lo gestisce il riquadro
            onMove = { a, b -> host.moveScene(a, b) },
            spacing = gap,
            edit = tools.edit,
            onDelete = { host.removeScene(it) },
            addRow = false,
            trashAt = Alignment.TopCenter,
        ) { i, m ->
            SceneCard(host, i, scenes[i], set.active == i, tools.learn, cell, m) {
                when {
                    tools.edit -> naming = scenes[i]
                    tools.learn -> host.midi.startLearn(MidiActionKind.SELECT_SLOT, i, host.live.learnHold)
                    else -> host.selectScene(i)
                }
            }
        }
    }
    naming?.let { s ->
        val i = scenes.indexOf(s)
        if (i >= 0) SceneDialog(host, s, i) { naming = null }
    }
}

/** Una scena: colore pieno e bordo chiaro se è quella che si sente, colore scurito le altre. */
@Composable
private fun SceneCard(host: PlayerHost, i: Int, scene: Scene, active: Boolean, learn: Boolean, height: Dp, modifier: Modifier, onClick: () -> Unit) {
    val d = wd
    val t = LocalNeu.current
    val color = sceneColor(scene)
    val ink = if (active) sceneInk(color) else Color(0xFFFBF6E8)
    val r = d.of(16.dp, 24.dp, 19.dp)
    val shape = RoundedCornerShape(r)
    val title = sceneTitle(scene, i)
    Box(
        modifier
            .background(if (active) color else mix(color, Color.Black, 0.5f), shape)
            .then(if (active) Modifier.border(d.of(4.dp, 6.dp, 5.dp), t.ink, shape) else Modifier)
            .clip(shape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = title; stateDescription = if (active) T.s(R.string.active) else "" },
    ) {
        BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = d.of(17.dp, 30.dp, 21.dp), vertical = d.of(11.dp, 26.dp, 15.dp))) {
            val w = maxWidth
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(d.of(8.dp, 12.dp, 10.dp))) {
                    val dot = d.of(12.dp, 17.dp, 14.dp)
                    // il pallino di quella attiva sta nella targhetta «attiva»
                    if (!active) Box(Modifier.size(dot).background(color, CircleShape))
                    WLabel(T.s(R.string.scene_0, i + 1), Modifier.weight(1f), size = d.of(17f, 25f, 20f), color = ink)
                    if (active) Row(
                        Modifier.height(d.of(24.dp, 38.dp, 29.dp)).background(Color(0xFF15110A), CircleShape).padding(start = d.of(8.dp, 13.dp, 10.dp), end = d.of(10.dp, 17.dp, 13.dp)),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(d.of(6.dp, 9.dp, 7.dp)),
                    ) {
                        Box(Modifier.size(d.of(9.dp, 13.dp, 11.dp)).background(color, CircleShape))
                        WText(T.s(R.string.active), d.of(14f, 18f, 15f), weight = FontWeight.Bold, color = Color(0xFFF3ECD8))
                    }
                }
                val name = scene.name ?: "${i + 1}"
                val max = minOf(d.of(44f, 88f, 60f), height.value * 0.4f)
                WName(name, fitText(name, w, max, max * 0.4f, spacing = 0.02f), color = ink, line = max)
                WText(scenePedals(host, scene, active), d.of(15f, 22f, 17f), weight = FontWeight.SemiBold, color = ink, line = d.of(19f, 28f, 22f), maxLines = d.of(1, 2))
            }
        }
        if (learn) SceneLearnBadge(host, i)
    }
}

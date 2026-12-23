package org.nama2.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.nama2.android.Block
import org.nama2.android.Param
import org.nama2.android.R
import org.nama2.android.T
import org.nama2.android.midi.MidiActionKind
import org.nama2.android.midi.MidiMapping
import org.nama2.android.midi.TriggerKind
import org.nama2.android.rig.Blocks
import org.nama2.android.rig.EasyMacros
import org.nama2.android.rig.PresetKind
import org.nama2.android.rig.Scene

/** Le due pagine della modalità Live. */
enum class LivePage { RIG, SCENE }

/** Nome di un pedale grande (il Drive si presenta come Overdrive). */
internal fun pedalName(block: Int): String = when (block) {
    Block.DRIVE -> "Overdrive"
    else -> Blocks.def(block).name
}

/** Smalto: il Chorus prende il viola del phaser, così Eco (crema), Riverbero (azzurro) e Chorus sono tre colori ben distinti. */
internal fun pedalEnamel(block: Int): String = if (block == Block.CHORUS) "phaser" else Blocks.def(block).name

/** Scritta breve di un tasto MIDI su un pedale o una scena (Program Change contati da 1, come nella pagina MIDI). */
internal fun shortTrigger(m: MidiMapping): String = when (m.trigger.kind) {
    TriggerKind.CC -> "CC ${m.trigger.number}"
    TriggerKind.NOTE -> "N ${m.trigger.number}"
    TriggerKind.PROGRAM -> "PC ${m.trigger.number + 1}"
}

/** Scelta del suono: i preset globali, uno alla volta, con frecce grandi e puntini. */
@Composable
private fun SoundChooser(host: PlayerHost, modifier: Modifier = Modifier) {
    val t = LocalNeu.current
    val classic = t.skin.classic
    val list = host.presets(PresetKind.GLOBAL)
    val i = list.indexOfFirst { it.id == host.activeGlobalId }
    val name = when {
        i >= 0 -> list[i].name
        list.isEmpty() -> T.s(R.string.no_sound)
        else -> T.s(R.string.modified_sound)
    }
    val note = when {
        i >= 0 -> T.s(R.string.sound_0_1, i + 1, list.size)
        list.isEmpty() -> T.s(R.string.save_them_from_expert_mode)
        else -> T.s(R.string.pick_sound_with_arrows)
    }
    val body: @Composable () -> Unit = {
        val tt = LocalNeu.current
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            NeuSection(T.s(R.string.choose_sound), topGap = 0.dp, textAlign = TextAlign.Center)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SmallButton("◀", T.s(R.string.previous_sound), enabled = list.isNotEmpty(), size = 56.dp) { host.stepPreset(-1) }
                // Nome e nota hanno sempre lo spazio di due righe ciascuno: passando a un nome più lungo, o a «Suono modificato»
                // girando una manopola, la pagina sotto (manopole e pedali) non scende e non sale.
                Reserve(
                    ghosts = {
                        Column {
                            NeuName("M\nM", size = 32, maxLines = 2)
                            NeuText("M\nM", size = 14, maxLines = 2)
                        }
                    },
                    modifier = Modifier.weight(1f),
                    alignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        // nome del suono in Big Shoulders, nel colore dei titoli della skin (oro / alluminio) (§7z30)
                        NeuName(name, size = 32, maxLines = 2, textAlign = TextAlign.Center, color = if (i >= 0) tt.title else tt.ink)
                        NeuText(note, size = 14, alpha = 0.7f, maxLines = 2, textAlign = TextAlign.Center)
                    }
                }
                SmallButton("▶", T.s(R.string.next_sound), enabled = list.isNotEmpty(), size = 56.dp) { host.stepPreset(1) }
            }
            if (list.size in 2..12) {
                Row(Modifier.height(8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    list.forEachIndexed { k, _ ->
                        val cur = k == i
                        Box(
                            Modifier
                                .then(if (cur) Modifier.width(22.dp).height(8.dp) else Modifier.size(8.dp))
                                .background(if (cur) tt.primary else tt.ink.copy(alpha = 0.3f), CircleShape),
                        )
                    }
                }
            }
        }
    }
    // nelle skin classiche la scelta del suono sta direttamente sul fondo (testo crema), come nei disegni
    if (classic) Box(modifier.fillMaxWidth()) { body() }
    else NeuPanel(modifier.fillMaxWidth(), radius = 28.dp) { body() }
}

/**
 * Tre manopole: Drive, Tono, Volume (scala 0–10). Con [amp] (0 o 1) il Drive è quello di quel solo NAM
 * e sopra compare la tab dell'ampli: con l'Editor aperto ([onOpen]) un tocco sul riquadro apre subito la pagina del NAM.
 */
@Composable
private fun EasyKnobs(
    host: PlayerHost, modifier: Modifier = Modifier, amp: Int = -1, title: String? = null,
    onOpen: (() -> Unit)? = null, onRemove: (() -> Unit)? = null,
) {
    val t = LocalNeu.current
    val classic = t.skin.classic
    val read: (Int) -> Float = { host.params[it] }
    val body: @Composable () -> Unit = {
        Box {
            Column {
                if (title != null) Row(
                    Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp, top = 8.dp).height(44.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    NavIcon(NavKind.AMP, color = t.ink.copy(alpha = 0.8f))
                    NeuCardTitle(title, Modifier.weight(1f), maxLines = 1)
                    if (onRemove != null) Spacer(Modifier.size(44.dp)) // posto del cestino
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 14.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                    for (m in 0 until EasyMacros.COUNT) {
                        val f = EasyMacros.fraction(m, read, amp)
                        Column(Modifier.width(104.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            NeuKnob(
                                label = EasyMacros.names[m], valueText = EasyMacros.scaleText(f), size = 92.dp,
                                fraction = f,
                                onFraction = { nf -> EasyMacros.changes(m, nf, amp).forEach { (id, v) -> host.setParam(id, v) } },
                                onReset = { EasyMacros.changes(m, EasyMacros.fraction(m, { Param.DEFAULTS[it] }, amp), amp).forEach { (id, v) -> host.setParam(id, v) } },
                            )
                        }
                    }
                }
            }
            // con l'Editor aperto basta un tocco sul riquadro per aprire il NAM (le manopole non si girano)
            if (onOpen != null) Box(
                Modifier.matchParentSize().clickable(role = Role.Button, onClick = onOpen)
                    .semantics { contentDescription = title ?: "NAM" },
            )
            if (onRemove != null) Box(
                Modifier.align(Alignment.TopEnd).padding(top = 8.dp, end = 6.dp).size(44.dp).clip(CircleShape)
                    .clickable(role = Role.Button, onClick = onRemove)
                    .semantics { contentDescription = T.s(R.string.remove) },
                contentAlignment = Alignment.Center,
            ) { NavIcon(NavKind.TRASH, color = t.ink.copy(alpha = 0.8f)) }
        }
    }
    if (classic) SkinPlate(modifier.fillMaxWidth(), radius = 8.dp) { body() }
    else NeuWell(modifier.fillMaxWidth(), radius = 28.dp) { body() }
}

/**
 * Gli ampli della pagina Rig: una tab con le manopole per ogni NAM presente (impilate se sono due).
 * Con l'Editor aperto un tocco sulla tab apre il NAM (profilo e IR); il cestino lo toglie.
 * Senza ampli restano le sole manopole.
 */
@Composable
private fun AmpStack(host: PlayerHost, edit: Boolean, onOpen: (Int) -> Unit, modifier: Modifier = Modifier) {
    val amps = listOf(Block.NAM1, Block.NAM2).filter { host.isBlockPresent(it) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (amps.isEmpty()) EasyKnobs(host)
        amps.forEach { b ->
            val slot = if (b == Block.NAM1) 0 else 1
            EasyKnobs(
                host,
                amp = if (amps.size > 1) slot else -1,
                title = if (edit || amps.size > 1) "NAM ${slot + 1} · " + (host.slots[slot].fileName ?: T.s(R.string.no_model_loaded)) else null,
                onOpen = if (edit) ({ onOpen(b) }) else null,
                onRemove = if (edit) ({ host.setBlockPresent(b, false) }) else null,
            )
        }
    }
}

/** Freccetta a destra del menu: lo nasconde. */
@Composable
private fun NavArrowButton(onClick: () -> Unit) {
    val t = LocalNeu.current
    Box(
        Modifier
            .size(46.dp)
            .neuSurface(16.dp, small = true, pad = true, border = true)
            .clip(RoundedCornerShape(16.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = T.s(R.string.hide_menu) },
        contentAlignment = Alignment.Center,
    ) { NavIcon(NavKind.CHEVRON_UP, color = t.ink.copy(alpha = 0.8f)) }
}

/** Con il menu nascosto resta solo una piccola linguetta per farlo ricomparire. */
@Composable
private fun MenuHandle(onShow: () -> Unit) {
    val t = LocalNeu.current
    Box(
        Modifier.fillMaxWidth().height(28.dp).clickable(role = Role.Button, onClick = onShow)
            .semantics { contentDescription = T.s(R.string.show_menu) },
        contentAlignment = Alignment.Center,
    ) { Box(Modifier.width(56.dp).height(6.dp).clip(RoundedCornerShape(3.dp)).background(t.ink.copy(alpha = 0.25f))) }
}

/** Pulsante della riga Editor / MIDI learn (icona e scritta, acceso quando la modalità è attiva). */
@Composable
private fun LiveToolButton(kind: NavKind, label: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val t = LocalNeu.current
    val shape = RoundedCornerShape(16.dp)
    Row(
        modifier
            .height(46.dp)
            .then(
                if (selected) Modifier.background(t.primaryNav, shape).border(1.dp, t.primary.copy(alpha = 0.45f), shape)
                else Modifier.neuSurface(16.dp, small = true, pad = true, border = true)
            )
            .clip(shape)
            .clickable(role = Role.Switch, onClick = onClick)
            .semantics { contentDescription = label; stateDescription = if (selected) T.s(R.string.on) else T.s(R.string.off) },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
    ) {
        NavIcon(kind, color = if (selected) t.primary else t.ink.copy(alpha = 0.75f))
        NeuText(label, size = 14, weight = FontWeight.SemiBold, maxLines = 1, color = if (selected) t.primary else t.ink)
    }
}

/** Etichetta piccola del tasto MIDI assegnato, nell'angolo del riquadro (solo in MIDI learn). */
@Composable
internal fun TriggerBadge(text: String?, learning: Boolean, modifier: Modifier = Modifier) {
    val t = LocalNeu.current
    if (text == null && !learning) return
    Box(
        modifier
            .padding(6.dp)
            .background(if (learning) t.primary else Color.Black.copy(alpha = 0.55f), RoundedCornerShape(8.dp))
            .padding(horizontal = 7.dp, vertical = 3.dp),
    ) { NeuText(text ?: "…", size = 11, weight = FontWeight.Bold, color = if (learning) t.onPrimary else Color.White, maxLines = 1) }
}

/** Hold del delay attivo (7z20): sul pedale Delay della modalità Live, così il loop senza fine si vede. */
@Composable
internal fun HoldBadge(modifier: Modifier = Modifier) {
    val t = LocalNeu.current
    Box(
        modifier
            .padding(6.dp)
            .background(t.primary, RoundedCornerShape(8.dp))
            .padding(horizontal = 7.dp, vertical = 3.dp),
    ) { NeuText("∞ HOLD", size = 11, weight = FontWeight.Bold, color = t.onPrimary, maxLines = 1) }
}

/** La lettera del ramo (L o R) in un angolo del pedale, come nella vista Setup. */
@Composable
private fun BranchBadge(letter: String, modifier: Modifier = Modifier) {
    val t = LocalNeu.current
    Box(
        modifier
            .padding(6.dp)
            .background(t.bg, RoundedCornerShape(6.dp))
            .padding(horizontal = 7.dp, vertical = 2.dp),
    ) { NeuText(letter, size = 12, weight = FontWeight.Bold, color = t.primary, maxLines = 1) }
}

/** I pedali grandi della Live nell'ordine della catena, e come si spostano: solo dentro la loro sezione (Pre / Amp / Post). */
internal class LivePedals(private val host: PlayerHost) {
    private val order = host.chainOrder
    // blocchi che contano per le sezioni: quelli nella catena più i pedali grandi
    private val visible = order.filter { host.isBlockPresent(it) || it in host.live.pedals }
    private val visibleSet = visible.toSet()
    val blocks: List<Int> = visible.filter { it in host.live.pedals }
    fun sectionOf(i: Int): Int = Blocks.sectionIndex(visible, blocks[i])
    /** L'ordine della catena dopo lo spostamento; null se non cambia o non si può. */
    fun moved(from: Int, to: Int): List<Int>? = Blocks.moveWithinSection(order, visibleSet, blocks, blocks[from], to)
}

/** Le targhette negli angoli di un pedale: ∞ HOLD del delay, ramo dello split, tasto MIDI assegnato (solo in MIDI learn). */
@Composable
private fun BoxScope.PedalBadges(host: PlayerHost, b: Int, learn: Boolean) {
    if (b == Block.DELAY && host.delayHold) HoldBadge(Modifier.align(Alignment.TopStart))
    // con lo split acceso, il pedale di un ramo porta la sua lettera (L o R); quelli in comune niente
    if (host.topology.split) when (host.topology.sectionOf(b)) {
        org.nama2.android.rig.Topology.LEFT -> BranchBadge("L", Modifier.align(Alignment.BottomEnd))
        org.nama2.android.rig.Topology.RIGHT -> BranchBadge("R", Modifier.align(Alignment.BottomEnd))
    }
    if (!learn) return
    val midi = host.midi
    // il tasto della pressione scelta nel MIDI learn (breve o lunga)
    val assigned = midi.mappings.firstOrNull { it.action == MidiActionKind.TOGGLE_BLOCK && it.target == b && it.hold == host.live.learnHold }
    val waiting = midi.learning?.let { it.action == MidiActionKind.TOGGLE_BLOCK && it.target == b } == true
    TriggerBadge(assigned?.let(::shortTrigger), waiting, Modifier.align(Alignment.TopEnd))
}

/**
 * I pedali grandi della Live: tocco = acceso/spento (in MIDI learn: assegna il tasto), doppio tocco = modifica ([onOpen]),
 * tocco lungo = il pedale si solleva e si sposta. Con l'Editor ([edit]) si trascina nel cestino e il + ne aggiunge. [tile]
 * disegna un pedale.
 */
@Composable
internal fun LivePedalGrid(
    host: PlayerHost, edit: Boolean, learn: Boolean, cell: Modifier, onAdd: () -> Unit, onOpen: (Int) -> Unit, modifier: Modifier = Modifier,
    spacing: Dp = 12.dp, addRow: Boolean = true, trashAt: Alignment? = null, tile: @Composable (block: Int, on: Boolean, modifier: Modifier) -> Unit,
) {
    val live = host.live
    val row = LivePedals(host)
    val pedals = row.blocks
    DragGrid(
        count = pedals.size,
        keyOf = { pedals[it] },
        columns = 3,
        cell = cell,
        modifier = modifier,
        spacing = spacing,
        // in MIDI learn il tocco assegna il tasto: niente spostamenti e niente doppio tocco (così il tocco arriva subito)
        draggable = !learn,
        onMove = { from, to -> row.moved(from, to)?.let { host.applyOrder(it) } },
        edit = edit,
        addLabel = T.s(R.string.add_pedal),
        onAdd = onAdd,
        onDelete = { live.removePedal(pedals[it]) },
        onTap = { i -> if (learn) host.midi.startLearn(MidiActionKind.TOGGLE_BLOCK, pedals[i], live.learnHold) else host.toggleBlock(pedals[i]) },
        onDoubleTap = if (learn) null else ({ i -> onOpen(pedals[i]) }),
        tapLabel = if (learn) null else ({ i -> switchLabel(host, pedals[i], pedalName(pedals[i])) }),
        doubleTapLabel = { i -> T.s(R.string.open_0, pedalName(pedals[i])) },
        sectionOf = { i -> row.sectionOf(i) },
        canMove = { from, to -> row.moved(from, to) != null },
        addRow = addRow,
        trashAt = trashAt,
    ) { i, m ->
        val b = pedals[i]
        Box(m) {
            tile(b, host.params[Blocks.def(b).onParam] > 0.5f, Modifier.fillMaxSize())
            PedalBadges(host, b, learn)
        }
    }
}

/** «Salva preset» dalla Live: stesso nome del preset attivo = lo aggiorna, altrimenti ne crea uno nuovo. */
@Composable
internal fun SaveSoundDialog(host: PlayerHost, onDismiss: () -> Unit) {
    val list = host.presets(PresetKind.GLOBAL)
    val active = list.firstOrNull { it.id == host.activeGlobalId }
    PresetNameDialog(initial = active?.name ?: T.s(R.string.preset_n_0, list.size + 1), title = T.s(R.string.save_preset), onDismiss = onDismiss) { name ->
        onDismiss()
        host.savePreset(PresetKind.GLOBAL, name, replaceId = active?.takeIf { it.name == name }?.id)
    }
}

/**
 * Pagina Rig della modalità Live in verticale: suono, tre manopole e i pedali grandi ([LivePedalGrid]). L'Editor aggiunge ed
 * elimina i pedali e salva il preset.
 */
@Composable
private fun LiveRig(host: PlayerHost, edit: Boolean, learn: Boolean, modifier: Modifier) {
    val classic = LocalNeu.current.skin.classic
    val live = host.live
    var adding by remember { mutableStateOf(false) }
    var savingPreset by remember { mutableStateOf(false) }
    // pedale aperto per la modifica (-1 = nessuno): si apre col doppio tocco, si chiude con la spunta
    var editing by rememberSaveable { mutableIntStateOf(-1) }
    if (editing >= 0 && (editing in live.pedals || (Block.isNam(editing) && host.isBlockPresent(editing)))) {
        // modifica del pedale: il pannello dell'effetto prende il posto della pagina; la spunta torna indietro
        Box(modifier.fillMaxSize()) {
            if (Block.isNam(editing)) {
                // blocco NAM: scelta del profilo e della IR (la stessa pagina Amp della modalità Setup)
                AmpScreen(
                    host, if (editing == Block.NAM1) 0 else 1, { editing = if (it == 0) Block.NAM1 else Block.NAM2 },
                    Modifier.fillMaxSize().padding(bottom = 76.dp),
                )
            } else {
                val fx = FxId.ofBlock(editing)
                // pannello delle manopole nel colore del pedale della Live (il Chorus qui è viola)
                CompositionLocalProvider(LocalPedalEnamel provides ::pedalEnamel) {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 76.dp)) { FxPage(host, fx) }
                }
            }
            Box(
                Modifier
                    .align(Alignment.BottomEnd)
                    .padding(8.dp)
                    .size(60.dp)
                    .background(LocalNeu.current.primary, CircleShape)
                    .clip(CircleShape)
                    .clickable(role = Role.Button) { editing = -1 }
                    .semantics { contentDescription = T.s(R.string.done) },
                contentAlignment = Alignment.Center,
            ) { NavIcon(NavKind.CHECK, color = LocalNeu.current.onPrimary) }
        }
    } else {
        Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            SoundChooser(host)
            SceneStrip(host)
            AmpStack(host, edit, { editing = it })
            if (edit) LiveToolButton(NavKind.SNAPSHOT, T.s(R.string.save_preset), false, { savingPreset = true }, Modifier.fillMaxWidth())
            LivePedalGrid(host, edit, learn, Modifier.height(if (classic) 132.dp else 96.dp), { adding = true }, { editing = it }) { b, on, m ->
                EasyFxTile(pedalName(b), on, m, enamelName = pedalEnamel(b))
            }
            // il footswitch FREEZE del Pad, quando il Pad è sulla Board (sul riquadro i tocchi sono già usati)
            if (host.isBlockPresent(Block.PAD)) LiveFreezeBar(host, learn)
        }
    }
    if (adding) AddPedalDialog(host, onDismiss = { adding = false })
    if (savingPreset) SaveSoundDialog(host) { savingPreset = false }
}

/** Per TalkBack: «Accendi X» o «Spegni X», secondo lo stato del pedale. */
internal fun switchLabel(host: PlayerHost, block: Int, name: String): String =
    if (host.params[Blocks.def(block).onParam] > 0.5f) T.s(R.string.turn_off_0, name) else T.s(R.string.turn_on_0, name)

/**
 * Nome di un preset: «Salva preset» in Live (gli snapshot non ci sono più: un preset è tutto il suono), «Salva nuovo» e
 * «Rinomina» nella pagina dei preset ([PresetDialog]). Vuoto = resta [initial]. [focus]: si può scrivere subito.
 */
@Composable
internal fun PresetNameDialog(
    initial: String, title: String, onDismiss: () -> Unit, label: String = T.s(R.string.new_preset_name),
    confirm: String = T.s(R.string.save), focus: Boolean = false, onSave: (String) -> Unit,
) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { DialogTitle(title) },
        text = {
            val field = remember { FocusRequester() }
            if (focus) LaunchedEffect(Unit) { field.requestFocus() }
            androidx.compose.material3.OutlinedTextField(
                value = text, onValueChange = { text = it.take(40) }, singleLine = true,
                label = { Text(label) }, modifier = Modifier.fillMaxWidth().focusRequester(field),
            )
        },
        confirmButton = {
            TextButton(enabled = text.isNotBlank() || initial.isNotEmpty(), onClick = { onSave(text.trim().ifEmpty { initial }) }) { Text(confirm) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(T.s(R.string.cancel)) } },
    )
}

/** Quale pedale aggiungere ai pedali grandi (quelli non ancora presenti, NAM esclusi). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AddPedalDialog(host: PlayerHost, onDismiss: () -> Unit) {
    // i NAM non sono pedali: si aggiungono come tab ampli (solo quelli non presenti)
    val amps = listOf(Block.NAM1, Block.NAM2).filter { !host.isBlockPresent(it) }
    val choices = Blocks.all.filter { it.id !in host.live.pedals && !Block.isNam(it.id) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { DialogTitle(T.s(R.string.add_pedal)) },
        text = {
            if (choices.isEmpty() && amps.isEmpty()) Text(T.s(R.string.all_pedals_already_there))
            else FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                amps.forEach { b ->
                    NeuChip("NAM ${if (b == Block.NAM1) 1 else 2}", false, { host.setBlockPresent(b, true); onDismiss() })
                }
                choices.forEach { d ->
                    NeuChip(pedalName(d.id), false, {
                        host.live.addPedal(d.id)
                        if (!host.isBlockPresent(d.id)) host.setBlockPresent(d.id, true) // torna anche nella catena
                        onDismiss()
                    })
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(T.s(R.string.cancel)) } },
    )
}

/** I pedali grandi accesi in una scena, nell'ordine della catena (in quella che si sente, [active]: adesso). */
internal fun scenePedals(host: PlayerHost, scene: Scene, active: Boolean): String = host.chainOrder.filter { b ->
    val on = Blocks.def(b).onParam
    b in host.live.pedals && (if (active) host.params[on] else scene.value(on)) > 0.5f
}.joinToString(" · ") { pedalName(it) }.ifEmpty { T.s(R.string.pedals_off) }

/** Il tasto MIDI della scena [i], per la pressione scelta nel MIDI learn (breve o lunga). */
@Composable
internal fun BoxScope.SceneLearnBadge(host: PlayerHost, i: Int) {
    val midi = host.midi
    val assigned = midi.mappings.firstOrNull { it.action == MidiActionKind.SELECT_SLOT && it.target == i && it.hold == host.live.learnHold }
    val waiting = midi.learning?.let { it.action == MidiActionKind.SELECT_SLOT && it.target == i } == true
    TriggerBadge(assigned?.let(::shortTrigger), waiting, Modifier.align(Alignment.TopEnd))
}

/** Che cosa fare nel MIDI learn, e il tasto quando arriva. */
internal fun learnHint(host: PlayerHost, page: LivePage): String = when {
    host.midi.learning != null -> host.midi.learnHeard ?: T.s(R.string.press_controller_key)
    host.live.learnHold -> T.s(R.string.learn_hold_hint)
    page == LivePage.RIG -> T.s(R.string.learn_tap_pedal) + " " + T.s(R.string.learn_tuner_hint)
    else -> T.s(R.string.learn_tap_scene) + " " + T.s(R.string.learn_tuner_hint)
}

/**
 * Pagina Scene della modalità Live: le scene del preset (2/12), riquadri grandi colorati. Tocco = la scena; Editor: + (copia
 * della scena che si sente), trascinamento (ordine e cestino), tocco = nome e colore; MIDI learn: tocco = il tasto.
 */
@Composable
private fun LiveScenes(host: PlayerHost, edit: Boolean, learn: Boolean, modifier: Modifier) {
    val live = host.live
    val midi = host.midi
    host.scenesVersion // ricompone quando cambiano le scene
    val set = host.scenes
    val scenes = set.scenes.toList()
    var naming by remember { mutableStateOf<Scene?>(null) }
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        // dove vanno le modifiche fatte sullo schermo: nella scena che si sente o in tutte
        if (!learn && scenes.size > 1) {
            NeuChoiceRow(
                listOf(T.s(R.string.scenes_edit_this), T.s(R.string.scenes_edit_all)), if (set.editAll) 1 else 0,
                { host.setSceneEditAll(it == 1) },
            )
            if (set.editAll) NeuText(
                T.s(R.string.scenes_edit_all_on), Modifier.fillMaxWidth().padding(horizontal = 6.dp),
                size = 12, weight = FontWeight.SemiBold, color = LocalNeu.current.primary, maxLines = 2,
            )
        }
        if (!learn && (edit || scenes.size == 1)) NeuText(
            T.s(R.string.scenes_hint), Modifier.fillMaxWidth().padding(horizontal = 6.dp), size = 12, alpha = 0.75f, maxLines = 2,
        )
        DragGrid(
            count = scenes.size,
            keyOf = { System.identityHashCode(scenes[it]) },
            columns = 2,
            cell = Modifier.aspectRatio(1f),
            draggable = edit, // le scene si spostano solo nell'Editor; il tocco lo gestisce il riquadro
            onMove = { a, b -> host.moveScene(a, b) },
            edit = edit,
            addLabel = T.s(R.string.add_scene),
            onAdd = { host.addScene() },
            onDelete = { host.removeScene(it) },
        ) { i, m ->
            val sc = scenes[i]
            val color = sceneColor(sc)
            val ink = sceneInk(color)
            val active = set.active == i
            val shape = RoundedCornerShape(22.dp)
            Box(
                m
                    .background(color.copy(alpha = if (active) 1f else 0.78f), shape)
                    .then(if (active) Modifier.border(4.dp, LocalNeu.current.ink, shape) else Modifier)
                    .clip(shape)
                    .clickable(role = Role.Button) {
                        when {
                            edit -> { naming = sc }
                            learn -> midi.startLearn(MidiActionKind.SELECT_SLOT, i, live.learnHold)
                            else -> host.selectScene(i)
                        }
                    }
                    .semantics { contentDescription = sceneTitle(sc, i); stateDescription = if (active) T.s(R.string.active) else "" },
            ) {
                Column(Modifier.fillMaxSize().padding(14.dp), verticalArrangement = Arrangement.SpaceBetween) {
                    NeuLabel(T.s(R.string.scene_0, i + 1), color = ink, alpha = 0.85f)
                    val name = sc.name
                    if (name != null) NeuName(name, size = 26, color = ink, maxLines = 2)
                    else NeuName("${i + 1}", size = 52, color = ink)
                    // sempre lo spazio di due righe, con il testo in basso: accendendo e spegnendo i pedali (anche dal MIDI)
                    // l'elenco passa da una a due righe senza spostare il nome della scena
                    NeuText(
                        scenePedals(host, sc, active),
                        size = 12, color = ink, alpha = 0.85f, maxLines = 2,
                        reserve = listOf("M\nM"), reserveAlign = Alignment.BottomStart,
                    )
                }
                if (learn) SceneLearnBadge(host, i)
            }
        }
    }
    naming?.let { s ->
        val i = scenes.indexOf(s)
        if (i >= 0) SceneDialog(host, s, i) { naming = null }
    }
}

/**
 * Modalità Live (prima Easy) in verticale: pagina Rig (suono, tre manopole, pedali grandi) e pagina Scene.
 * Sotto la barra superiore: Editor (aggiunge ed elimina pedali e scene, sposta le scene, salva il preset) e MIDI learn
 * (tocchi un pedale o una scena e premi il tasto del controller). I pedali si spostano anche fuori dall'Editor.
 */
@Composable
fun LiveScreen(host: PlayerHost, page: LivePage, modifier: Modifier = Modifier) {
    var edit by rememberSaveable { mutableStateOf(false) }
    // menu Editor / MIDI learn nascosto: resta una linguetta per farlo tornare (come nell'app di finger drumming)
    val midi = host.midi
    val live = host.live
    var learn by live::learn // anche la barra in alto lo legge (accordatore)
    // Uscendo dalla pagina un pedale o una scena toccati per il MIDI learn smettono di aspettare il tasto: altrimenti il
    // primo messaggio del controller, ricevuto altrove, finirebbe lì senza che si veda.
    DisposableEffect(Unit) { onDispose { if (midi.learning != null) midi.cancelLearn() } }
    Column(modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (live.fullScreen) MenuHandle { live.fullScreen = false }
        else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            LiveToolButton(NavKind.EDIT, "Editor", edit, {
                edit = !edit
                if (edit) { learn = false; midi.cancelLearn() }
            }, Modifier.weight(1f))
            LiveToolButton(NavKind.MIDI, "MIDI learn", learn, {
                learn = !learn
                if (learn) edit = false else { midi.cancelLearn(); live.learnHold = false }
            }, Modifier.weight(1f))
            NavArrowButton { live.fullScreen = true }
        }
        if (learn && !live.fullScreen) {
            // breve o lunga: vale per il prossimo tocco; cambiando scelta un tocco già fatto smette di aspettare il tasto
            NeuChoiceRow(
                listOf(T.s(R.string.gesture_short), T.s(R.string.gesture_long)), if (live.learnHold) 1 else 0,
                { live.learnHold = it == 1; midi.cancelLearn() },
            )
            NeuText(
                learnHint(host, page),
                Modifier.fillMaxWidth().padding(horizontal = 6.dp), size = 13, alpha = 0.8f, textAlign = TextAlign.Center, maxLines = 3,
                // l'altezza della spiegazione più lunga: quando arriva il tasto, o si sceglie breve/lunga, i pedali non saltano
                reserve = listOf(
                    T.s(R.string.press_controller_key), T.s(R.string.learn_hold_hint),
                    T.s(R.string.learn_tap_pedal) + " " + T.s(R.string.learn_tuner_hint),
                    T.s(R.string.learn_tap_scene) + " " + T.s(R.string.learn_tuner_hint),
                ),
            )
        }
        when (page) {
            LivePage.RIG -> LiveRig(host, edit, learn, Modifier.weight(1f).fillMaxWidth())
            LivePage.SCENE -> LiveScenes(host, edit, learn, Modifier.weight(1f).fillMaxWidth())
        }
    }
}

package org.nama2.android.ui

import androidx.compose.animation.core.animateIntOffsetAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.zIndex
import org.nama2.android.R
import org.nama2.android.T
import org.nama2.android.rig.Blocks
import org.nama2.android.rig.DragSlots
import org.nama2.android.rig.Preset
import org.nama2.android.rig.PresetKind
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/** Corpo e interlinea del nome di un preset (sp): una riga dell'elenco ne contiene sempre due righe. */
private const val NAME_SIZE = 22
private const val NAME_LINE = 23f
private val ROW_GAP = 5.dp
private val COLUMN_GAP = 8.dp
private val SIDE = 12.dp

/** Larghezza del pulsante ⋮ in fondo a una riga. */
private val MORE_WIDTH = 44.dp

/**
 * Pagina dei preset, a tutto schermo come la Libreria (DECISIONI §7z52): il nome si legge per intero e i comandi di ogni
 * preset stanno nel suo menu ⋮ (rinomina, elimina). La stessa pagina per i global preset e per quelli del singolo effetto.
 *
 * - Global preset: numero (è il Program Change), spia accesa e targa su quello attivo. Tocco = carica; tocco lungo = la riga
 *   si solleva e si sposta; «Aggiorna attivo» lo riscrive con il suono di adesso.
 * - Preset di un effetto: tocco = carica e chiude. Niente numero, spia né ordine.
 */
@Composable
fun PresetDialog(host: PlayerHost, kind: PresetKind, block: Int = -1, onDismiss: () -> Unit) {
    val t = LocalNeu.current
    val global = kind == PresetKind.GLOBAL
    val list = host.presets(kind, block)
    val active = if (global) list.firstOrNull { it.id == host.activeGlobalId } else null
    var saving by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<Preset?>(null) }
    // il messaggio dell'app («Aggiornato: …») resta dietro la pagina: lo dice per un attimo il pulsante, senza allargarsi
    var updated by remember { mutableStateOf(false) }
    LaunchedEffect(updated) {
        if (updated) {
            delay(1500)
            updated = false
        }
    }

    // con i caratteri ingranditi dalle impostazioni del telefono le due scritte crescono fin dove ci stanno per intero
    val fontScale = LocalDensity.current.fontScale
    val buttonText = minOf(15, (15 * 1.3f / fontScale).toInt())
    val buttons: @Composable (Modifier, Modifier, Dp) -> Unit = { saveModifier, updateModifier, height ->
        NeuButton(T.s(R.string.save_new), { saving = true }, saveModifier, primary = true, height = height, textSize = buttonText, hPadding = 12.dp)
        if (global) {
            NeuButton(
                if (updated) T.s(R.string.preset_updated) else T.s(R.string.update_active),
                { if (active != null) { host.savePreset(kind, active.name, block, replaceId = active.id); updated = true } },
                updateModifier, enabled = active != null, height = height, textSize = buttonText, hPadding = 12.dp,
                reserve = listOf(T.s(R.string.update_active), T.s(R.string.preset_updated)),
            )
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        BoxWithConstraints(
            Modifier.fillMaxSize().background(t.bg).skinTexture()
                .windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout)),
        ) {
            val columns = if (maxWidth >= 600.dp) 2 else 1
            val low = maxHeight < 480.dp // telefono in orizzontale: i pulsanti salgono accanto al titolo
            Column(Modifier.fillMaxSize().padding(vertical = if (low) 6.dp else 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    Modifier.fillMaxWidth().padding(start = SIDE + 2.dp, end = SIDE),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        if (global) NeuPageTitle(kind.label, size = 36)
                        else {
                            NeuPageTitle(T.s(R.string.presets_0, Blocks.def(block).name), size = 30, maxLines = 2)
                            NeuText(T.s(R.string.only_settings_0_doesnt_turn, Blocks.def(block).name), size = 12, alpha = 0.7f)
                        }
                    }
                    if (low) buttons(Modifier, Modifier, 44.dp)
                    NeuIconButton(NavKind.CLOSE, onDismiss, size = 44.dp, description = T.s(R.string.close))
                }
                if (list.isEmpty()) {
                    NeuText(T.s(R.string.no_presets_saved), Modifier.weight(1f).padding(horizontal = SIDE + 2.dp), size = 15, alpha = 0.8f)
                } else {
                    PresetList(
                        host, list, active?.id, global, columns,
                        onLoad = { p -> host.loadPreset(p); if (!global) onDismiss() },
                        onRename = { renaming = it },
                        modifier = Modifier.weight(1f).zIndex(1f), // la riga sollevata passa sopra i pulsanti
                    )
                }
                if (!low) {
                    val longer = if (fontScale > 1.1f) 1.25f else 1f // uguali, finché la scritta più lunga ci sta
                    Row(Modifier.fillMaxWidth().padding(horizontal = SIDE), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        buttons(Modifier.weight(1f), Modifier.weight(longer), 48.dp)
                    }
                }
            }
        }
    }

    if (saving) {
        PresetNameDialog(initial = "", title = T.s(R.string.save_new), onDismiss = { saving = false }, focus = true) { name ->
            saving = false
            host.savePreset(kind, name, block)
        }
    }
    renaming?.let { p ->
        PresetNameDialog(
            initial = p.name, title = T.s(R.string.rename), onDismiss = { renaming = null },
            label = T.s(R.string.new_name), confirm = T.s(R.string.rename), focus = true,
        ) { name ->
            renaming = null
            host.renamePreset(p, name)
        }
    }
}

/**
 * La stessa pagina dentro l'interfaccia orizzontale (§7z56): a tutto schermo sul telefono, al posto del corpo sul tablet, o nel
 * riquadro dei controlli di un pedale. Titolo e pulsanti su una riga, sotto l'elenco su [columns] colonne.
 */
@Composable
internal fun PresetPage(host: PlayerHost, kind: PresetKind, block: Int, columns: Int, onClose: () -> Unit, modifier: Modifier = Modifier) {
    host.presetsVersion // ricompone quando cambiano i preset
    val d = wd
    val global = kind == PresetKind.GLOBAL
    val list = host.presets(kind, block)
    val active = if (global) list.firstOrNull { it.id == host.activeGlobalId } else null
    var saving by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<Preset?>(null) }
    var updated by remember { mutableStateOf(false) }
    LaunchedEffect(updated) {
        if (updated) {
            delay(1500)
            updated = false
        }
    }
    val h = d.of(44.dp, 48.dp)
    Column(modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(d.of(8.dp, 12.dp, 10.dp))) {
        Row(
            Modifier.fillMaxWidth().padding(start = 2.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(d.of(10.dp, 14.dp, 10.dp)),
        ) {
            val title = if (global) kind.label else T.s(R.string.presets_0, Blocks.def(block).name)
            WTitle(title, size = d.of(36f, 48f, 38f))
            if (global) Box(Modifier.weight(1f))
            else WMeta(T.s(R.string.only_settings_0_doesnt_turn, Blocks.def(block).name), Modifier.weight(1f), maxLines = 2)
            WBtn(T.s(R.string.save_new), { saving = true }, primary = true, height = h)
            if (global) WBtn(
                if (updated) T.s(R.string.preset_updated) else T.s(R.string.update_active),
                { if (active != null) { host.savePreset(kind, active.name, block, replaceId = active.id); updated = true } },
                enabled = active != null, height = h, color = if (updated) LocalNeu.current.primary else null,
                reserve = listOf(T.s(R.string.update_active), T.s(R.string.preset_updated)),
            )
            WRound(NavKind.CLOSE, T.s(R.string.close), onClose, size = h)
        }
        if (list.isEmpty()) WText(T.s(R.string.no_presets_saved), d.base, Modifier.padding(horizontal = 4.dp))
        else PresetList(
            host, list, active?.id, global, columns,
            onLoad = { p -> host.loadPreset(p); if (!global) onClose() },
            onRename = { renaming = it },
            modifier = Modifier.weight(1f).zIndex(1f), side = 0.dp, nameSize = d.of(22, 25, 23), nameLine = d.of(23f, 26f, 24f),
        )
    }
    if (saving) PresetNameDialog(initial = "", title = T.s(R.string.save_new), onDismiss = { saving = false }, focus = true) { name ->
        saving = false
        host.savePreset(kind, name, block)
    }
    renaming?.let { p ->
        PresetNameDialog(
            initial = p.name, title = T.s(R.string.rename), onDismiss = { renaming = null },
            label = T.s(R.string.new_name), confirm = T.s(R.string.rename), focus = true,
        ) { name ->
            renaming = null
            host.renamePreset(p, name)
        }
    }
}

/** La riga sollevata: da che posto parte, dove andrebbe a finire, il dito nel riquadro dell'elenco e il punto in cui l'ha presa. */
private class LiftedRow(val id: String, val from: Int, val grab: Offset, finger: Offset) {
    var finger by mutableStateOf(finger)
    var to by mutableIntStateOf(from)
}

/**
 * L'elenco. Le righe sono tutte uguali e ognuna sta nel suo posto ([DragSlots]): mentre una si sposta, le altre si fanno largo
 * e i numeri si aggiornano. Vicino ai bordi l'elenco scorre da solo, come nel Setup della catena.
 */
@Composable
private fun PresetList(
    host: PlayerHost,
    list: List<Preset>,
    activeId: String?,
    global: Boolean,
    columns: Int,
    onLoad: (Preset) -> Unit,
    onRename: (Preset) -> Unit,
    modifier: Modifier = Modifier,
    side: Dp = SIDE,
    nameSize: Int = NAME_SIZE,
    nameLine: Float = NAME_LINE,
) {
    val t = LocalNeu.current
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val shape = rowShape(t)
    var lifted by remember { mutableStateOf<LiftedRow?>(null) }
    var menu by remember { mutableStateOf<String?>(null) }

    BoxWithConstraints(modifier.fillMaxWidth()) {
        // nella riga stanno sempre due righe di nome. Si parte dal corpo del nome: con i caratteri ingranditi dalle impostazioni
        // del telefono Android fa crescere di meno le misure grandi, e l'interlinea segue il corpo
        val rowHeight = with(density) { 10.dp + nameSize.sp.toDp() * (2 * nameLine / nameSize) }
        val rowWidth = (maxWidth - side * 2 - COLUMN_GAP * (columns - 1)) / columns
        val pitchX = with(density) { (rowWidth + COLUMN_GAP).toPx() }
        val pitchY = with(density) { (rowHeight + ROW_GAP).toPx() }
        val viewHeight = constraints.maxHeight.toFloat()
        val lines = (list.size + columns - 1) / columns
        fun place(k: Int) = IntOffset(((k % columns) * pitchX).roundToInt(), ((k / columns) * pitchY).roundToInt())

        // si apre sul preset attivo, quando è più in basso di quello che si vede
        val activeLine = list.indexOfFirst { it.id == activeId }.coerceAtLeast(0) / columns
        val scroll = rememberScrollState(if ((activeLine + 1) * pitchY <= viewHeight) 0 else ((activeLine - 2) * pitchY).roundToInt())
        // un preset nuovo finisce in fondo: l'elenco scorre fin lì
        val known = remember { intArrayOf(list.size) }
        LaunchedEffect(list.size) {
            val grown = list.size > known[0]
            known[0] = list.size
            if (grown) {
                repeat(2) { withFrameNanos { } } // la riga nuova dev'essere già misurata
                scroll.animateScrollTo(scroll.maxValue)
            }
        }

        // i gesti restano attivi fra una ricomposizione e l'altra: elenco sempre aggiornato
        val curList by rememberUpdatedState(list)

        /** Il posto della riga sollevata, secondo dove si trova adesso nell'elenco scorso. */
        fun slotOf(l: LiftedRow): Int = DragSlots.slotAt(
            l.finger.x - l.grab.x, l.finger.y - l.grab.y + scroll.value, pitchX, pitchY, columns, curList.size,
        )

        // trascinando vicino al bordo alto o basso l'elenco scorre da solo, più veloce quanto più il dito è vicino al bordo
        LaunchedEffect(lifted != null, pitchY) {
            if (lifted == null) return@LaunchedEffect
            val edge = with(density) { 64.dp.toPx() }
            val speed = with(density) { 1100.dp.toPx() } // al secondo, col dito sul bordo
            var last = withFrameNanos { it }
            while (true) {
                val now = withFrameNanos { it }
                val dt = ((now - last) / 1_000_000_000f).coerceIn(0f, 0.05f)
                last = now
                val l = lifted ?: break
                val y = l.finger.y
                val f = when {
                    viewHeight <= 2 * edge -> 0f
                    y < edge -> -((edge - y) / edge).coerceIn(0f, 1f)
                    y > viewHeight - edge -> ((y - (viewHeight - edge)) / edge).coerceIn(0f, 1f)
                    else -> 0f
                }
                if (f != 0f) scroll.scrollBy(f * speed * dt)
                l.to = slotOf(l) // anche col dito fermo, mentre l'elenco gli scorre sotto
            }
        }

        fun Modifier.liftable(p: Preset): Modifier = pointerInput(p.id, columns, pitchX, pitchY) {
            // il dito nel riquadro dell'elenco: la riga presa resta al suo posto (invisibile), quindi fa da riferimento
            fun finger(from: Int, at: Offset): Offset {
                val o = place(from)
                return Offset(o.x + at.x, o.y + at.y - scroll.value)
            }
            detectDragGesturesAfterLongPress(
                onDragStart = { at ->
                    val i = curList.indexOfFirst { it.id == p.id }
                    if (i >= 0) {
                        lifted = LiftedRow(p.id, i, at, finger(i, at))
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress) // la vibrazione dice che la riga è in mano
                    }
                },
                onDrag = { change, _ ->
                    change.consume()
                    lifted?.let { l ->
                        l.finger = finger(l.from, change.position)
                        l.to = slotOf(l)
                    }
                },
                onDragEnd = {
                    val l = lifted
                    lifted = null
                    if (l != null && l.to != l.from) curList.firstOrNull { it.id == l.id }?.let { host.movePreset(it, l.to - l.from) }
                },
                onDragCancel = { lifted = null },
            )
        }

        // con un lettore di schermo il trascinamento diventa due azioni: su e giù
        fun moves(p: Preset, i: Int): List<CustomAccessibilityAction> = listOfNotNull(
            CustomAccessibilityAction(T.s(R.string.move_up)) { host.movePreset(p, -1); true }.takeIf { i > 0 },
            CustomAccessibilityAction(T.s(R.string.move_down)) { host.movePreset(p, 1); true }.takeIf { i < list.lastIndex },
        )

        val digits = maxOf(2, list.size.toString().length)
        Box(Modifier.fillMaxSize().fadeBottom(26.dp).verticalScroll(scroll).padding(horizontal = side)) {
            Box(Modifier.fillMaxWidth().height((rowHeight + ROW_GAP) * lines + 17.dp)) {
                list.forEachIndexed { i, p ->
                    key(p.id) {
                        val l = lifted
                        val mine = l?.id == p.id
                        val k = if (l == null) i else DragSlots.shownAt(i, l.from, l.to)
                        val target = place(if (mine) i else k)
                        // mentre una riga si sposta le altre scivolano al posto nuovo; quando si posa sono già lì
                        val sliding by animateIntOffsetAsState(target, tween(140), label = "posto")
                        Box(Modifier.offset { if (l == null || mine) target else sliding }.size(rowWidth, rowHeight).alpha(if (mine) 0f else 1f)) {
                            PresetRow(
                                p.name, if (global) k + 1 else 0, digits, active = p.id == activeId,
                                modifier = Modifier.fillMaxSize(), marked = menu == p.id, nameSize = nameSize, nameLine = nameLine,
                            )
                            // sopra il disegno, le due zone da toccare: la riga e il suo menu
                            Box(
                                Modifier
                                    .fillMaxSize()
                                    .padding(end = MORE_WIDTH)
                                    .clip(shape)
                                    .clickable(role = Role.Button, onClickLabel = T.s(R.string.load)) { onLoad(p) }
                                    .then(if (global) Modifier.liftable(p) else Modifier)
                                    .semantics {
                                        contentDescription = if (global) "${i + 1}, ${p.name}" else p.name
                                        if (global) {
                                            selected = p.id == activeId
                                            customActions = moves(p, i)
                                        }
                                    },
                            )
                            Box(
                                Modifier
                                    .align(Alignment.CenterEnd)
                                    .width(MORE_WIDTH)
                                    .fillMaxHeight()
                                    .clip(shape)
                                    .clickable(role = Role.Button) { menu = p.id }
                                    .semantics { contentDescription = T.s(R.string.preset_menu_0, p.name) },
                            ) {
                                if (menu == p.id) {
                                    PresetMenu(
                                        onClose = { menu = null },
                                        onRename = { menu = null; onRename(p) },
                                        onDelete = { menu = null; host.deletePreset(p) },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // la riga sollevata segue il dito; su una colonna sola si muove solo in verticale
        lifted?.let { l ->
            val p = list.firstOrNull { it.id == l.id } ?: return@let
            PresetRow(
                p.name, l.to + 1, digits, active = p.id == activeId, lifted = true, nameSize = nameSize, nameLine = nameLine,
                modifier = Modifier
                    .padding(horizontal = side)
                    .offset {
                        val h = rowHeight.toPx()
                        IntOffset(
                            if (columns == 1) 0 else (l.finger.x - l.grab.x).roundToInt(),
                            (l.finger.y - l.grab.y).coerceIn(-h * 0.3f, maxOf(0f, viewHeight - h * 0.7f)).roundToInt(),
                        )
                    }
                    .size(rowWidth, rowHeight)
                    .graphicsLayer { scaleX = 1.02f; scaleY = 1.02f; shadowElevation = 16.dp.toPx(); this.shape = shape },
            )
        }
    }
}

/** Angoli delle righe: gli stessi della targa di quella attiva ([SkinPlate]). */
private fun rowShape(t: NeuTokens) = RoundedCornerShape(if (t.skin == Skin.CLASSIC_F) 6.dp else 8.dp)

/**
 * Una riga dell'elenco, solo il disegno: spia e numero ([number] > 0: i global preset), il nome su una o due righe, ⋮. La riga
 * attiva è una targa di metallo con la spia accesa; [marked] = il suo menu è aperto; [lifted] = sta seguendo il dito.
 */
@Composable
private fun PresetRow(
    name: String, number: Int, digits: Int, active: Boolean, modifier: Modifier = Modifier, marked: Boolean = false, lifted: Boolean = false,
    nameSize: Int = NAME_SIZE, nameLine: Float = NAME_LINE,
) {
    val t = LocalNeu.current
    val body: @Composable () -> Unit = {
        val ink = LocalNeu.current.ink // sulla targa è l'inchiostro scuro della targa
        val quiet = if (active) ink else t.secondary
        Row(Modifier.fillMaxSize().padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (number > 0) {
                Led(active, size = 15.dp)
                NeuName(
                    "$number", Modifier.padding(start = 7.dp, end = 11.dp), size = nameSize - 3, color = quiet, textAlign = TextAlign.End,
                    reserve = listOf("0".repeat(digits)),
                )
            }
            // un nome lungo va a capo in due righe pari, non con una parola sola nella seconda
            ProvideTextStyle(TextStyle(lineBreak = LineBreak.Heading)) {
                NeuName(name, Modifier.weight(1f), size = nameSize, color = ink, maxLines = 2, lineHeight = nameLine)
            }
            Box(Modifier.width(MORE_WIDTH).fillMaxHeight(), contentAlignment = Alignment.Center) { NavIcon(NavKind.MORE, color = quiet) }
        }
    }
    // chi legge lo schermo sente la zona da toccare, non il disegno
    val quietModifier = modifier.clearAndSetSemantics { }
    if (active) {
        SkinPlate(quietModifier, radius = 8.dp) { body() }
    } else {
        val shape = rowShape(t)
        Box(
            quietModifier
                .background(if (lifted) lerp(t.surfaceVar, t.ink, 0.12f) else t.surfaceVar, shape)
                .then(if (lifted || marked) Modifier.border(1.5.dp, t.primary, shape) else Modifier),
        ) { body() }
    }
}

/** Menu ⋮ di un preset: rinomina ed elimina. «Elimina» vuole un secondo tocco, nello stesso punto. */
@Composable
private fun PresetMenu(onClose: () -> Unit, onRename: () -> Unit, onDelete: () -> Unit) {
    val t = LocalNeu.current
    var sure by remember { mutableStateOf(false) }
    DropdownMenu(
        expanded = true, onDismissRequest = onClose,
        modifier = Modifier.width(206.dp * LocalDensity.current.fontScale.coerceIn(1f, 1.4f)),
        shape = RoundedCornerShape(14.dp), containerColor = lerp(t.surfaceVar, t.ink, 0.07f),
        border = BorderStroke(1.dp, lerp(t.surfaceVar, t.ink, 0.25f)),
    ) {
        MenuLine(NavKind.EDIT, T.s(R.string.rename), onClick = onRename)
        MenuLine(NavKind.TRASH, if (sure) T.s(R.string.tap_again_delete_line) else T.s(R.string.delete), alarm = sure) {
            if (sure) onDelete() else sure = true
        }
    }
}

/** Una voce del menu. [alarm] = rossa come il cestino, la conferma di un'eliminazione. */
@Composable
private fun MenuLine(kind: NavKind, text: String, alarm: Boolean = false, onClick: () -> Unit) {
    val t = LocalNeu.current
    val shape = RoundedCornerShape(10.dp)
    val ink = if (alarm) Color(0xFFF3ECD8) else t.ink
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 5.dp)
            .height(with(LocalDensity.current) { 10.dp + 14.sp.toDp() * 2.75f }) // due righe di testo: con la conferma non cambia misura
            .then(if (alarm) Modifier.background(Color(0xFF3A1A17), shape).border(1.5.dp, RecRed, shape) else Modifier)
            .clip(shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        NavIcon(kind, color = ink)
        NeuText(text, size = if (alarm) 14 else 16, weight = FontWeight.SemiBold, color = ink, maxLines = 2)
    }
}

/** Gli ultimi [height] dell'elenco sfumano nel fondo: si vede che continua. */
private fun Modifier.fadeBottom(height: Dp): Modifier = this
    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        val h = height.toPx()
        drawRect(
            Brush.verticalGradient(listOf(Color.Black, Color.Transparent), startY = size.height - h, endY = size.height),
            topLeft = Offset(0f, size.height - h), size = Size(size.width, h), blendMode = BlendMode.DstIn,
        )
    }

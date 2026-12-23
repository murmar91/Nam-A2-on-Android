package org.nama2.android.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.nama2.android.Block
import org.nama2.android.Param
import org.nama2.android.R
import org.nama2.android.Specs
import org.nama2.android.T
import org.nama2.android.rig.Blocks
import org.nama2.android.rig.PresetKind
import org.nama2.android.rig.Scene
import org.nama2.android.rig.SceneSet
import org.nama2.android.rig.Topology
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/*
 * Board in orizzontale (§7z56). La catena sta tutta su una fila che scorre di lato, con l'uscita sempre ferma a destra. Tocco
 * su un pedale = i suoi controlli, tocco sulla cupola = acceso o spento, tenuto premuto = si sposta nella sua sezione. Sul
 * telefono i controlli prendono il posto della Board e la catena si stringe in alto; sul tablet stanno sempre sotto.
 */

/** Una sezione della catena: Pre, Amp e Post, oppure le quattro parti con lo split acceso. */
internal class ChainPart(val name: String, val blocks: List<Int>)

/** Le sezioni con i blocchi presenti sulla Board, nell'ordine della catena. */
@Composable
internal fun chainParts(host: PlayerHost): List<ChainPart> {
    val topo = host.topology
    if (topo.split) return listOf(
        T.s(R.string.tab_before_split) to Topology.PRE, T.s(R.string.tab_left) to Topology.LEFT,
        T.s(R.string.tab_right) to Topology.RIGHT, T.s(R.string.tab_mix) to Topology.POST,
    ).map { (name, sec) -> ChainPart(name, topo.section(sec).filter { host.isBlockPresent(it) }) }
    val s = Blocks.sections(topo.chain().filter { host.isBlockPresent(it) })
    return listOf(ChainPart(sectionNames[0], s.pre), ChainPart(sectionNames[1], s.amp), ChainPart(sectionNames[2], s.post))
}

/** La catena dopo aver spostato [from] in [to] fra i blocchi [shown] di una sezione; null se non cambia o non si può. */
private fun movedInPart(host: PlayerHost, shown: List<Int>, from: Int, to: Int): Topology? {
    val topo = host.topology
    if (from !in shown.indices) return null
    if (topo.split) return topo.moveAmong(shown, shown[from], to)
    val chain = topo.chain()
    val visible = chain.filter { host.isBlockPresent(it) }.toSet()
    return Blocks.moveWithinSection(chain, visible, shown, shown[from], to)?.let { topo.reorder(it) }
}

private fun isOn(host: PlayerHost, b: Int) = host.params[Blocks.def(b).onParam] > 0.5f

private fun countText(host: PlayerHost, p: ChainPart) = "${p.blocks.count { isOn(host, it) }}/${p.blocks.size}"

/**
 * Le scene del preset. Tocco = la scena, tocco su quella che si sente = nome e colore, + = una copia. Con [share] si dividono
 * la larghezza (Live); altrimenti sono larghe quanto il nome e «Tutte le scene» sta in fondo a destra.
 */
@Composable
internal fun WSceneChips(host: PlayerHost, height: Dp, size: Float, modifier: Modifier = Modifier, share: Boolean = false, editAll: Boolean = true) {
    host.scenesVersion // ricompone quando cambiano le scene
    val set = host.scenes
    val scenes = set.scenes.toList()
    val t = LocalNeu.current
    val d = wd
    var naming by remember { mutableStateOf<Scene?>(null) }
    val chip: @Composable RowScope.(Int, Scene, Modifier) -> Unit = { i, s, m ->
        val active = i == set.active
        val color = sceneColor(s)
        WPill(
            { if (active) naming = s else host.selectScene(i) }, m.widthIn(min = height), height, hPad = d.of(13.dp, 12.dp, 13.dp),
            description = sceneTitle(s, i), state = if (active) T.s(R.string.active) else "",
            fill = if (active) color else null, stroke = t.ink, strokeWidth = if (share) d.of(2.5.dp, 3.dp) else 2.dp,
        ) {
            val dot = d.of(if (share) 12.dp else 11.dp, if (share) 15.dp else 12.dp, if (share) 13.dp else 11.dp)
            Box(Modifier.size(dot).background(if (active) sceneInk(color) else color, CircleShape))
            WText(
                s.name?.let { "${i + 1} · $it" } ?: "${i + 1}", size, weight = if (active || share) FontWeight.Bold else FontWeight.SemiBold,
                color = if (active) sceneInk(color) else t.ink,
            )
        }
    }
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (share) d.of(7.dp, 11.dp, 9.dp) else 8.dp)) {
        val add: @Composable RowScope.() -> Unit = {
            if (set.size < SceneSet.MAX) WPill({ host.addScene() }, Modifier.width(height), height, hPad = 0.dp, description = T.s(R.string.add_scene)) {
                NavIcon(NavKind.PLUS, Modifier.size(height * 0.45f))
            }
        }
        if (share && scenes.size <= 5) {
            scenes.forEachIndexed { i, s -> chip(i, s, Modifier.weight(1f)) }
            add()
        } else WScrollRow(Modifier.weight(1f), gap = 8.dp) {
            scenes.forEachIndexed { i, s -> chip(i, s, Modifier) }
            add()
        }
        if (editAll && set.size > 1) WChip(T.s(R.string.scenes_edit_all), set.editAll, { host.setSceneEditAll(!set.editAll) }, height = height, size = size)
    }
    naming?.let { s ->
        val i = set.scenes.indexOf(s)
        if (i >= 0) SceneDialog(host, s, i) { naming = null }
    }
}

/** L'uscita: volume generale, sempre in vista in fondo alla catena. */
@Composable
internal fun WOutput(host: PlayerHost, modifier: Modifier) {
    val d = wd
    val t = LocalNeu.current
    val shape = RoundedCornerShape(12.dp)
    val spec = Specs.master
    val v = host.params[spec.id]
    Column(
        modifier.background(Color(0xFF0A0908), shape).neuSunken(12.dp, small = true).border(1.dp, t.edge, shape),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        WTile(T.s(R.string.output), d.of(21f, 23f), color = t.title)
        WLabel("Master", size = d.of(13f, 16f, 15f))
        Spacer(Modifier.height(d.of(5.dp, 6.dp, 5.dp)))
        NeuKnob(
            label = T.s(R.string.output) + ", Master", valueText = spec.format(v), showText = false, size = d.of(66.dp, 82.dp, 74.dp),
            fraction = KnobMath.toFraction(v, spec.min, spec.max, false),
            onFraction = { host.setParam(spec.id, KnobMath.fromFraction(it, spec.min, spec.max, false)) },
            onReset = { host.setParam(spec.id, Param.DEFAULTS[spec.id]) },
        )
        Spacer(Modifier.height(3.dp))
        WText(spec.format(v), d.of(16f, 18f, 17f), weight = FontWeight.SemiBold, align = TextAlign.Center, reserve = listOf("+00,0 dB", "−00,0 dB"))
    }
}

/** Il triangolo che lega il pedale scelto ai suoi controlli; [x] = il suo centro. */
@Composable
private fun Pointer(x: () -> Float, width: Dp, modifier: Modifier = Modifier) {
    val color = LocalNeu.current.ink
    Canvas(modifier.fillMaxWidth().height(width / 2)) {
        val c = x()
        val w = width.toPx() / 2f
        if (c < w || c > size.width - w) return@Canvas // il pedale è fuori dalla parte visibile
        val p = Path().apply { moveTo(c - w, 0f); lineTo(c + w, 0f); lineTo(c, size.height); close() }
        drawPath(p, color)
    }
}

/**
 * La catena in fila, divisa in sezioni su binari neri. [current] = blocco scelto (anello attorno), [onCenter] il suo centro
 * nella finestra. Con [titles] ogni sezione ha sopra nome e conteggio (tablet).
 */
@Composable
private fun ChainRow(
    host: PlayerHost, parts: List<ChainPart>, scroll: ScrollState, starts: SnapshotStateList<Int>, pedalW: Dp, height: Dp, gap: Dp, titles: Boolean,
    current: Int, onCenter: (Float) -> Unit, onOpen: (Int) -> Unit, modifier: Modifier = Modifier,
) {
    val d = wd
    val t = LocalNeu.current
    val density = LocalDensity.current
    val foot = with(density) { d.pedalFoot.toPx() }
    var viewport by remember { mutableStateOf(Rect.Zero) }
    Row(
        modifier.onGloballyPositioned { viewport = it.boundsInRoot() }.fadeScroll(scroll).horizontalScroll(scroll),
        horizontalArrangement = Arrangement.spacedBy(gap),
    ) {
        parts.forEachIndexed { k, part ->
            key(k) {
                val shown = part.blocks
                Column(
                    Modifier.onGloballyPositioned {
                        val x = it.positionInParent().x.roundToInt()
                        if (k < starts.size && starts[k] != x) starts[k] = x
                    },
                ) {
                    if (titles) Row(
                        Modifier.height(46.dp).padding(horizontal = 9.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(11.dp),
                    ) {
                        WTile(part.name, 26f, color = t.title, spacing = 0.07f)
                        WText(countText(host, part), 17f, weight = FontWeight.SemiBold, color = t.ink2, reserve = listOf("00/00"))
                    }
                    Box(Modifier.height(height).widthIn(min = pedalW * 0.6f).wTrack(d.of(12.dp, 14.dp)).padding(6.dp), contentAlignment = Alignment.CenterStart) {
                        DragRow(
                            count = shown.size, keyOf = { shown[it] }, width = pedalW, height = height - 12.dp, gap = 8.dp,
                            onMove = { from, to -> movedInPart(host, shown, from, to)?.let { host.applyTopology(it) } },
                            canMove = { from, to -> movedInPart(host, shown, from, to) != null },
                            onTap = { i, at, size -> if (at.y > size.height - foot) host.toggleBlock(shown[i]) else onOpen(shown[i]) },
                            label = { Blocks.shownName(shown[it], host.topology) },
                            main = { i -> T.s(R.string.open_0, Blocks.shownName(shown[i], host.topology)) to { onOpen(shown[i]) } },
                            actions = { i -> listOf(switchLabel(host, shown[i], Blocks.shownName(shown[i], host.topology)) to { host.toggleBlock(shown[i]) }) },
                            scroll = scroll, viewport = { viewport },
                        ) { i ->
                            val b = shown[i]
                            val f = blockFace(host, b)
                            val cur = b == current
                            WPedal(
                                f.name, Blocks.def(b).name, f.kind, f.value, f.on, cur,
                                Modifier.fillMaxSize().then(
                                    if (cur) Modifier.onGloballyPositioned { onCenter(it.positionInRoot().x + it.size.width / 2f) } else Modifier
                                ),
                                pedalW,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Dove comincia ogni sezione nella fila, in pixel; finché non è misurata, oltre il fondo. */
@Composable
private fun rememberStarts(count: Int) = remember(count) { mutableStateListOf<Int>().apply { repeat(count) { add(Int.MAX_VALUE) } } }

/** Quando cambia il pedale scelto ([key]) la fila scorre finché il suo centro è dentro [view]. */
@Composable
private fun ShowCurrent(key: Any, scroll: ScrollState, center: () -> Float, view: () -> Rect) {
    val margin = with(LocalDensity.current) { 50.dp.toPx() }
    LaunchedEffect(key) {
        repeat(2) { withFrameNanos { } } // la fila dev'essere già misurata
        val v = view()
        val c = center()
        if (c < 0f || v.width <= 0f) return@LaunchedEffect
        val by = if (c > v.right - margin) c - v.right + v.width / 3f else if (c < v.left + margin) c - v.left - v.width / 3f else 0f
        if (by != 0f) scroll.animateScrollTo((scroll.value + by).roundToInt().coerceAtLeast(0))
    }
}

/** La Board del telefono: scene, sezioni e catena. */
@Composable
internal fun WideBoardPhone(host: PlayerHost, onFx: (Int) -> Unit, onAmp: (Int) -> Unit, onPresets: () -> Unit) {
    var setup by rememberSaveable { mutableStateOf(false) }
    WidePage(host, { PlateMain(host, onPresets) }) {
        if (setup) {
            WideChain(host) { setup = false }
            return@WidePage
        }
        val parts = chainParts(host)
        val scroll = rememberScrollState()
        val scope = rememberCoroutineScope()
        val starts = rememberStarts(parts.size)
        val ahead = with(LocalDensity.current) { 60.dp.roundToPx() }
        // la sezione che si vede da sinistra; in fondo alla fila vale l'ultima
        val seen by remember(starts, ahead) {
            derivedStateOf { if (scroll.maxValue in 1..scroll.value) starts.lastIndex else starts.indices.lastOrNull { starts[it] <= scroll.value + ahead } ?: 0 }
        }
        // scheda toccata: resta scelta anche se la fila non può arrivare fin lì, finché non la si scorre col dito
        var asked by remember { mutableIntStateOf(-1) }
        val swiped by scroll.interactionSource.collectIsDraggedAsState()
        LaunchedEffect(swiped) { if (swiped) asked = -1 }
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val chainH = (maxHeight - 96.dp).coerceIn(150.dp, 250.dp)
            Column(Modifier.fillMaxSize()) {
                WSceneChips(host, 40.dp, 15f, Modifier.height(40.dp))
                Row(Modifier.padding(top = 7.dp).height(42.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    WTabs(
                        parts.map { WTab(it.name, countText(host, it)) }, if (asked in parts.indices) asked else seen,
                        { i -> asked = i; scope.launch { scroll.animateScrollTo(starts[i].coerceAtMost(scroll.maxValue)) } }, Modifier.weight(1f), smallReserve = listOf("00/00"),
                    )
                    WChip(T.s(R.string.board_setup), false, { setup = true })
                }
                Row(Modifier.padding(top = 7.dp).height(chainH), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ChainRow(
                        host, parts, scroll, starts, 96.dp, chainH, 8.dp, titles = false, current = -1, onCenter = {},
                        onOpen = { b -> if (Block.isNam(b)) onAmp(slotOf(b)) else onFx(FxId.ofBlock(b)) }, modifier = Modifier.weight(1f),
                    )
                    WOutput(host, Modifier.width(92.dp).fillMaxHeight())
                }
            }
        }
    }
}

/** Controlli di un pedale sul telefono: la catena stretta in alto, sotto le scelte e le manopole. */
@Composable
internal fun WidePedalPhone(host: PlayerHost, fx: Int, onFx: (Int) -> Unit, onAmp: (Int) -> Unit, onBack: () -> Unit, onPresets: () -> Unit) {
    BackHandler(onBack = onBack)
    WidePage(host, { PlateMain(host, onPresets) }) {
        val parts = chainParts(host).filter { it.blocks.isNotEmpty() }
        val current = FxId.toBlock(fx)
        val scroll = rememberScrollState()
        var center by remember { mutableFloatStateOf(-1f) }
        var left by remember { mutableFloatStateOf(0f) }
        var view by remember { mutableStateOf(Rect.Zero) }
        ShowCurrent(fx, scroll, { center }, { view })
        Column(Modifier.fillMaxSize().onGloballyPositioned { left = it.positionInRoot().x }) {
            Row(Modifier.fillMaxWidth().height(52.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                WRound(NavKind.CHEVRON_DOWN, T.s(R.string.back_to_board), onBack, size = 40.dp, icon = 21.dp, radius = 13.dp)
                BoxWithConstraints(Modifier.weight(1f).onGloballyPositioned { view = it.boundsInRoot() }) {
                    // i gruppi si dividono lo spazio che avanza; se i pedali sono tanti la fila scorre
                    Row(
                        Modifier.horizontalScroll(scroll).widthIn(min = maxWidth).padding(horizontal = 5.dp, vertical = 5.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        parts.forEachIndexed { k, p ->
                            Row(Modifier.padding(start = if (k > 0) 8.dp else 0.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                p.blocks.forEach { b ->
                                    val cur = b == current
                                    WMiniPedal(
                                        Blocks.shownName(b, host.topology), Blocks.def(b).name, isOn(host, b), cur,
                                        { if (Block.isNam(b)) onAmp(slotOf(b)) else onFx(FxId.ofBlock(b)) },
                                        if (cur) Modifier.onGloballyPositioned { center = it.positionInRoot().x + it.size.width / 2f } else Modifier,
                                    )
                                }
                            }
                        }
                    }
                }
            }
            Pointer({ center - left }, 18.dp)
            PedalPanel(host, fx, Modifier.fillMaxWidth().weight(1f))
        }
    }
}

/** La Board del tablet: preset e scene, tutta la catena, sotto i controlli del pedale scelto (o i suoi preset). */
@Composable
internal fun WideBoardTablet(host: PlayerHost, fx: Int, onFx: (Int) -> Unit, onAmp: (Int) -> Unit, onPresets: () -> Unit) {
    val d = wd
    var setup by rememberSaveable { mutableStateOf(false) }
    val state = LocalWideState.current
    WidePage(host, { PlateMain(host, onPresets) }) {
        if (state?.presets == true) {
            PresetPage(host, PresetKind.GLOBAL, -1, if (d.small) 2 else 3, { state.presets = false })
            return@WidePage
        }
        if (setup) {
            WideChain(host) { setup = false }
            return@WidePage
        }
        val parts = chainParts(host)
        // il pedale scelto, se è sulla Board; altrimenti il primo che c'è
        val present = parts.flatMap { it.blocks }.filter { !Block.isNam(it) }
        val current = FxId.toBlock(fx).takeIf { it in present } ?: present.firstOrNull() ?: -1
        val scroll = rememberScrollState()
        val starts = rememberStarts(parts.size)
        var center by remember { mutableFloatStateOf(-1f) }
        var left by remember { mutableFloatStateOf(0f) }
        var view by remember { mutableStateOf(Rect.Zero) }
        ShowCurrent(current, scroll, { center }, { view })
        val open: (Int) -> Unit = { b ->
            state?.fx = null
            if (Block.isNam(b)) onAmp(slotOf(b)) else onFx(FxId.ofBlock(b))
        }
        BoxWithConstraints(Modifier.fillMaxSize().onGloballyPositioned { left = it.positionInRoot().x }) {
            val gap = d.of(8.dp, 12.dp, 10.dp)
            val outW = 102.dp
            // sul tablet i pedali si allargano per riempire la fila, entro misura; sul piccolo la fila scorre
            val count = parts.sumOf { it.blocks.size }.coerceAtLeast(1)
            val free = maxWidth - outW - gap * parts.size - 12.dp * parts.size - 8.dp * (count - parts.size).coerceAtLeast(0)
            val pedalW = if (d.small) 92.dp else (free / count).coerceIn(91.dp, 112.dp)
            val chainH = d.of(192.dp, 202.dp, 190.dp)
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().height(d.of(50.dp, 62.dp, 50.dp)), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(d.of(10.dp, 14.dp, 10.dp))) {
                    WPresetBar(host, onPresets)
                    WSceneChips(host, d.of(46.dp, 48.dp, 46.dp), d.of(16f, 17f, 16f), Modifier.weight(1f))
                    if (d.small) WChip(T.s(R.string.board_setup), false, { setup = true })
                }
                Row(Modifier.padding(top = if (d.small) 10.dp else 5.dp), horizontalArrangement = Arrangement.spacedBy(gap)) {
                    ChainRow(
                        host, parts, scroll, starts, pedalW, chainH, gap, titles = !d.small, current = current,
                        onCenter = { center = it }, onOpen = open, modifier = Modifier.weight(1f).onGloballyPositioned { view = it.boundsInRoot() },
                    )
                    Column(Modifier.width(outW)) {
                        if (!d.small) Box(Modifier.height(46.dp).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                            WChip(T.s(R.string.board_setup), false, { setup = true }, Modifier.fillMaxWidth(), height = 42.dp, hPad = 0.dp)
                        }
                        WOutput(host, Modifier.fillMaxWidth().height(chainH))
                    }
                }
                Pointer({ center - left }, 26.dp, Modifier.padding(top = 4.dp))
                if (current >= 0) PedalPanel(host, FxId.ofBlock(current), Modifier.fillMaxWidth().weight(1f))
            }
        }
    }
}

/** I controlli di un pedale nel loro riquadro; sul tablet, se aperti, i suoi preset (sul telefono prendono tutto lo schermo). */
@Composable
internal fun PedalPanel(host: PlayerHost, fx: Int, modifier: Modifier) {
    val d = wd
    val state = LocalWideState.current
    val presets = state?.fx
    Box(modifier.wPanel()) {
        if (presets != null && !d.phone) PresetPage(
            presets.host, PresetKind.EFFECT, presets.block, if (d.small) 2 else 3, { state.fx = null },
            Modifier.padding(start = d.of(12.dp, 22.dp, 15.dp), end = d.of(12.dp, 20.dp, 12.dp), top = 14.dp),
        )
        else key(fx) { FxPage(host, fx) }
    }
}

/** Preset globale sul tablet: frecce, numero e nome; il tocco apre l'elenco. */
@Composable
internal fun WPresetBar(host: PlayerHost, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val d = wd
    val p = presetNow(host)
    val t = LocalNeu.current
    val h = d.of(50.dp, 62.dp, 50.dp)
    val btn = d.of(42.dp, 48.dp, 42.dp)
    Row(
        modifier.width(d.of(262.dp, 400.dp, 262.dp)).height(h).wPanel(h / 2).padding(horizontal = d.of(4.dp, 7.dp, 4.dp)),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(d.of(8.dp, 12.dp, 8.dp)),
    ) {
        val center = d.small
        WRound(NavKind.PREV, T.s(if (host.easy) R.string.previous_sound else R.string.previous_preset), { host.stepPreset(-1) }, size = btn, enabled = p.any)
        BoxWithConstraints(Modifier.weight(1f).clickable(role = Role.Button, onClickLabel = T.s(R.string.manage_presets), onClick = onOpen)) {
            val room = maxWidth
            Column(Modifier.fillMaxWidth(), horizontalAlignment = if (center) Alignment.CenterHorizontally else Alignment.Start) {
                val color = if (p.known) t.title else t.ink
                val max = d.of(23f, 28f, 23f)
                if (!center) WMeta(p.note, line = 19f)
                WName(p.name, fitText(p.name, room, max, max * 0.7f, spacing = 0.02f), color = color, line = d.of(23f, 30f, 23f))
                if (center) WMeta(p.note, size = 15f, line = 17f)
            }
        }
        WRound(NavKind.NEXT, T.s(if (host.easy) R.string.next_sound else R.string.next_preset), { host.stepPreset(1) }, size = btn, enabled = p.any)
        if (!d.small) WBtn("Preset", onOpen)
    }
}

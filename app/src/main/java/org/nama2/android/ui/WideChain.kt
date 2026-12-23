package org.nama2.android.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import org.nama2.android.Block
import org.nama2.android.Param
import org.nama2.android.R
import org.nama2.android.T
import org.nama2.android.rig.Blocks
import org.nama2.android.rig.SetupAreas
import org.nama2.android.rig.Topology
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive

/*
 * Ordine della catena in orizzontale (§7z56): il segnale va da sinistra a destra. Con lo split i due rami corrono uno sopra
 * l'altro fra SPLIT e MIX. Tenuto premuto, un pedale si solleva e va dove lo si lascia; un tocco lo toglie, e lo si rimette
 * da «Aggiungi pedali». Il mixer dei due rami sta sotto (tablet) o si apre toccando MIX (telefono).
 */

/** Dove andrà il pedale trascinato: zona di [SetupAreas] e posto fra i suoi pedali. */
private data class Landing(val area: Int, val index: Int)

/** Le posizioni di pedali, nodi e linee nel riquadro della catena, in dp dall'angolo del contenuto. */
private class ChainGeo(d: WideDims, setup: SetupAreas, val split: Boolean, viewW: Dp, viewH: Dp) {
    class Group(val x: Dp, val y: Dp, val blocks: List<Int>, val width: Dp)

    val w = d.of(50.dp, 84.dp, 64.dp)
    val h = d.of(74.dp, 128.dp, 98.dp)
    val nodeH = d.of(34.dp, 48.dp, 42.dp)
    val splitW = d.of(54.dp, 88.dp, 72.dp)
    val mixW = d.of(48.dp, 76.dp, 62.dp)
    val titleH = d.of(17.dp, 32.dp, 25.dp)
    val gap = d.of(5.dp, 11.dp, 7.dp)
    private val step = w + gap
    private val pitch = titleH + h + d.of(3.dp, 18.dp, 8.dp)

    val groups: List<Group>
    val splitX: Dp
    val mixX: Dp
    val forkX: Dp
    val joinX: Dp
    val mid: Dp
    val upper: Dp
    val lower: Dp
    val width: Dp

    private fun span(n: Int): Dp = step * n.coerceAtLeast(1) - gap

    init {
        val pad = d.of(10.dp, 14.dp, 12.dp)
        val lists = setup.areas.map { it.blocks }
        if (split) {
            val top = ((viewH - pitch - titleH - h) / 2).coerceAtLeast(0.dp) + titleH
            upper = top + h / 2
            lower = upper + pitch
            mid = (upper + lower) / 2
            val fork = d.of(16.dp, 40.dp, 26.dp)
            val s = pad + span(lists[0].size) + d.of(6.dp, 14.dp, 9.dp)
            val b = s + splitW + fork
            val branch = span(maxOf(lists[1].size, lists[2].size))
            val join = d.of(14.dp, 38.dp, 24.dp)
            val m = b + branch + join
            val p = m + mixW + d.of(8.dp, 20.dp, 12.dp)
            val total = p + span(lists[3].size) + pad
            val shift = ((viewW - total) / 2).coerceAtLeast(0.dp)
            width = maxOf(total, viewW)
            splitX = s + shift
            mixX = m + shift
            forkX = b - fork / 2 + shift
            joinX = b + branch + join / 2 + shift
            groups = listOf(
                Group(pad + shift, mid - h / 2, lists[0], span(lists[0].size)),
                Group(b + shift, upper - h / 2, lists[1], branch),
                Group(b + shift, lower - h / 2, lists[2], branch),
                Group(p + shift, mid - h / 2, lists[3], span(lists[3].size)),
            )
        } else {
            mid = viewH / 2 + titleH / 2
            upper = mid
            lower = mid
            splitX = 0.dp; mixX = 0.dp; forkX = 0.dp; joinX = 0.dp
            val between = d.of(24.dp, 44.dp, 30.dp)
            val total = pad * 2 + between * (lists.size - 1) + lists.fold(0.dp) { sum, l -> sum + span(l.size) }
            width = maxOf(total, viewW)
            var x = pad + ((viewW - total) / 2).coerceAtLeast(0.dp)
            groups = lists.map { l -> Group(x, mid - h / 2, l, span(l.size)).also { x += it.width + between } }
        }
    }

    fun tileX(area: Int, i: Int): Dp = groups[area].x + step * i

    /** Zona e posto per il dito in ([x], [y]). */
    fun landing(x: Dp, y: Dp): Landing {
        val a = if (split) when {
            x < forkX -> 0
            x > mixX + mixW / 2 -> 3
            y < mid -> 1
            else -> 2
        } else groups.indices.minBy { g -> groups[g].let { if (x < it.x) it.x - x else if (x > it.x + it.width) x - it.x - it.width else 0.dp }.value }
        val g = groups[a]
        return Landing(a, g.blocks.indices.count { tileX(a, it) + w / 2 < x })
    }
}

/** La pagina intera: titolo, split, ordine predefinito, catena, mixer e pedali da aggiungere. */
@Composable
internal fun WideChain(host: PlayerHost, onDone: () -> Unit) {
    BackHandler(onBack = onDone)
    val d = wd
    val topo = host.topology
    var mixer by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(d.of(6.dp, 10.dp, 8.dp))) {
        Row(
            Modifier.fillMaxWidth().height(d.of(40.dp, 48.dp, 44.dp)).padding(start = 3.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(d.of(8.dp, 14.dp, 10.dp)),
        ) {
            WSection(T.s(R.string.chain_order), Modifier.weight(1f))
            WLabel(T.s(R.string.split_title), size = d.of(16f, 19f, 17f))
            WSwitch(topo.split, T.s(R.string.split_title), { mixer = false; host.setSplit(it) })
            Spacer(Modifier.width(2.dp))
            WBtn(T.s(if (d.phone) R.string.default_order_short else R.string.default_order), { host.resetChainOrder() }, enabled = topo != Topology.DEFAULT)
            WBtn(T.s(R.string.done), onDone, primary = true)
        }
        if (d.phone) {
            if (topo.split && mixer) Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ChainMap(host, Modifier.width(300.dp).fillMaxHeight(), mixer = true) { mixer = false }
                Row(Modifier.weight(1f).fillMaxHeight().wPanel().padding(10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MixSide(host, false, Modifier.weight(1f).fillMaxHeight().wWell())
                    MixSide(host, true, Modifier.weight(1f).fillMaxHeight().wWell())
                }
            } else {
                ChainMap(host, Modifier.fillMaxWidth().weight(1f), mixer = false) { mixer = true }
                Row(Modifier.fillMaxWidth().height(44.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    WLabel(T.s(R.string.second_pedals), Modifier.padding(start = 4.dp).width(68.dp), size = 15f, line = 17f, maxLines = 2)
                    WScrollRow(Modifier.weight(1f)) { MissingPedals(host) }
                }
            }
        } else {
            ChainMap(host, Modifier.fillMaxWidth().weight(1.24f), mixer = false, onMix = null)
            Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(d.gap)) {
                if (topo.split) {
                    MixSide(host, false, Modifier.width(d.of(318.dp, 318.dp, 236.dp)).fillMaxHeight().wPanel())
                    MixSide(host, true, Modifier.width(d.of(318.dp, 318.dp, 236.dp)).fillMaxHeight().wPanel())
                }
                Column(Modifier.weight(1f).fillMaxHeight().wPanel().padding(15.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    WCard(T.s(R.string.second_pedals))
                    WScroll(Modifier.weight(1f)) { WFlow(Modifier.padding(2.dp), gap = 8.dp, line = d.of(8.dp, 12.dp, 8.dp)) { MissingPedals(host) } }
                }
            }
        }
    }
}

/** I pedali che si possono rimettere o aggiungere: un tocco li mette nella catena. */
@Composable
private fun MissingPedals(host: PlayerHost) {
    val topo = host.topology
    val skin = LocalNeu.current.skin
    @Composable
    fun chip(b: Int, name: String, add: () -> Unit) = WPill(add, hPad = 12.dp, description = T.s(R.string.add_0, name)) {
        val shape = RoundedCornerShape(4.dp)
        Box(Modifier.size(wd.of(14.dp, 16.dp), wd.of(19.dp, 21.dp)).background(enamel(skin, Blocks.def(b).name).first, shape).border(1.dp, Color.Black, shape))
        WText("+ $name", wd.chipText, weight = FontWeight.SemiBold)
    }
    fun here(b: Int) = b >= 0 && host.isBlockPresent(b)
    Blocks.all.filter { !here(it.id) && !here(Block.secondOf(it.id)) }.forEach { d ->
        key(d.id) { chip(d.id, d.name) { host.setBlockPresent(d.id, true) } }
    }
    // l'altro esemplare di un effetto già presente: nel ramo opposto, o dopo il primo a split spento
    Blocks.counterparts(topo) { host.isBlockPresent(it) }.filter { c -> Block.kindOf(c.block).let { here(it) || here(Block.secondOf(it)) } }.forEach { c ->
        val name = Blocks.def(Block.kindOf(c.block)).name + if (topo.split) (if (c.section == Topology.LEFT) " L" else " R") else " 2"
        key(c.block) { chip(c.block, name) { host.addSecond(c.block, c.section) } }
    }
}

/** Un lato del mixer: livello, pan, stereo o mono. */
@Composable
private fun MixSide(host: PlayerHost, right: Boolean, modifier: Modifier) {
    val d = wd
    val title = T.s(if (right) R.string.tab_right else R.string.tab_left)
    val level = if (right) Param.SPLIT_LEVEL_R else Param.SPLIT_LEVEL_L
    val pan = if (right) Param.SPLIT_PAN_R else Param.SPLIT_PAN_L
    val stereo = if (right) Param.SPLIT_STEREO_R else Param.SPLIT_STEREO_L
    val size = d.of(68.dp, 112.dp, 88.dp)
    val out: @Composable (Modifier, Boolean) -> Unit = { m, fill ->
        WMinis(
            listOf(T.s(R.string.mix_stereo), T.s(R.string.mix_mono)), if (host.params[stereo] > 0.5f) 0 else 1,
            { host.setParam(stereo, if (it == 0) 1f else 0f) }, m, gap = 6.dp, fill = fill,
        )
    }
    Column(modifier.padding(horizontal = d.of(10.dp, 18.dp, 12.dp), vertical = d.of(9.dp, 13.dp, 10.dp)), verticalArrangement = Arrangement.SpaceBetween) {
        if (d.phone) WCard(title)
        else Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            WCard(title, Modifier.weight(1f))
            out(Modifier, false)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceAround) {
            ParamKnob(host, mixLevelSpec(level), size = size)
            // doppio tocco sul pan: dal lato di partenza al centro, poi all'altro lato, poi di nuovo al lato di partenza
            ParamKnob(host, mixPanSpec(pan), size = size, onDoubleTap = { host.setParam(pan, panDoubleTap(host.params[pan], Param.DEFAULTS[pan])) })
        }
        if (d.phone) out(Modifier.fillMaxWidth(), true)
    }
}

/** La catena disegnata, che scorre di lato. [onMix] = tocco sul nodo MIX (null: il mixer è già in vista); [mixer] = aperto. */
@Composable
private fun ChainMap(host: PlayerHost, modifier: Modifier, mixer: Boolean, onMix: (() -> Unit)?) {
    val d = wd
    val t = LocalNeu.current
    val density = LocalDensity.current
    val topo = host.topology
    val setup = SetupAreas(topo) { host.isBlockPresent(it) }
    val flags = topo.stereoFlags { b ->
        val def = Blocks.def(b)
        if (def.keepsStereo || host.params[def.onParam] <= 0.5f) null else def.stereo
    }
    val scroll = rememberScrollState()
    var dragged by remember { mutableStateOf<Int?>(null) }
    var finger by remember { mutableStateOf(Offset.Zero) } // nel contenuto, che può scorrere sotto il dito
    val times = remember { longArrayOf(0L, 0L) }
    LaunchedEffect(mixer) { if (mixer) { withFrameNanos { }; scroll.scrollTo(scroll.maxValue) } }

    BoxWithConstraints(modifier.wPanel().clip(RoundedCornerShape(d.panelR))) {
        val tall = maxHeight
        val geo = ChainGeo(d, setup, topo.split, maxWidth, tall)
        val curGeo by rememberUpdatedState(geo)
        val curSetup by rememberUpdatedState(setup)
        val view = constraints.maxWidth.toFloat()
        val land by remember { derivedStateOf { if (dragged == null) null else with(density) { curGeo.landing(finger.x.toDp(), finger.y.toDp()) } } }

        // vicino ai lati la catena scorre da sola
        LaunchedEffect(dragged != null) {
            if (dragged == null) return@LaunchedEffect
            val edge = with(density) { 44.dp.toPx() }
            while (isActive) {
                withFrameNanos { }
                val x = finger.x - scroll.value
                val by = if (x > view - edge) (x - view + edge) / 4f else if (x < edge) (x - edge) / 4f else 0f
                if (by != 0f) finger += Offset(scroll.scrollBy(by.coerceIn(-26f, 26f)), 0f)
            }
        }

        Box(Modifier.fillMaxSize().fadeScroll(scroll).horizontalScroll(scroll)) {
            Box(
                Modifier.size(geo.width, tall).drawBehind {
                    val c = t.primary
                    val s = d.of(2.dp, 3.dp, 2.5.dp).toPx()
                    val m = geo.mid.toPx()
                    if (!topo.split) {
                        drawLine(c, Offset(0f, m), Offset(size.width, m), s)
                        return@drawBehind
                    }
                    val u = geo.upper.toPx()
                    val l = geo.lower.toPx()
                    val a = geo.forkX.toPx()
                    val b = geo.joinX.toPx()
                    drawLine(c, Offset(0f, m), Offset(a, m), s)
                    drawLine(c, Offset(b, m), Offset(size.width, m), s)
                    for (y in floatArrayOf(u, l)) drawLine(c, Offset(a - s / 2, y), Offset(b + s / 2, y), s)
                    for (x in floatArrayOf(a, b)) drawLine(c, Offset(x, u), Offset(x, l), s)
                },
            ) {
                val names = if (topo.split) listOf(
                    T.s(R.string.setup_before_split), T.s(R.string.branch_left), T.s(R.string.branch_right), T.s(R.string.setup_after_mix),
                ) else sectionNames
                geo.groups.forEachIndexed { a, g ->
                    val wide = maxOf(g.width, d.of(118.dp, 226.dp, 150.dp))
                    val x = (g.x + g.width / 2 - wide / 2).coerceIn(0.dp, (geo.width - wide).coerceAtLeast(0.dp))
                    Box(Modifier.offset(x, g.y - geo.titleH).size(wide, geo.titleH - 1.dp), contentAlignment = Alignment.Center) {
                        WSub(names[a], size = d.of(15f, 21f, 17f), color = if (topo.split && (a == 1 || a == 2)) t.primary else t.ink)
                    }
                    if (g.blocks.isEmpty()) EmptyPlace(land?.area == a, Modifier.offset(g.x, g.y).size(geo.w, geo.h))
                    g.blocks.forEachIndexed { i, b ->
                        key(b) {
                            val name = Blocks.shownName(b, topo)
                            ChainTile(
                                host, b, setup.label(b), badge = setup.isBranch(a), stereo = flags.getOrElse(topo.items.indexOf(b)) { false }, geo = geo,
                                modifier = Modifier
                                    .offset(geo.tileX(a, i), g.y)
                                    .alpha(if (dragged == b) 0.3f else 1f)
                                    .pointerInput(b) {
                                        detectTapGestures(
                                            onPress = { times[0] = System.nanoTime() },
                                            onTap = { if (times[1] < times[0]) host.setBlockPresent(b, false) },
                                        )
                                    }
                                    .pointerInput(b) {
                                        detectDragGesturesAfterLongPress(
                                            onDragStart = { at ->
                                                times[1] = System.nanoTime()
                                                val s = curSetup.areas.indexOfFirst { b in it.blocks }
                                                if (s < 0) return@detectDragGesturesAfterLongPress
                                                val o = curGeo.tileX(s, curSetup.areas[s].blocks.indexOf(b))
                                                finger = Offset(o.toPx(), curGeo.groups[s].y.toPx()) + at
                                                dragged = b
                                            },
                                            onDrag = { change, by -> change.consume(); finger += by },
                                            onDragEnd = {
                                                val to = land
                                                dragged = null
                                                if (to != null) curSetup.move(b, to.area, to.index)?.let { host.applyTopology(it) }
                                            },
                                            onDragCancel = { dragged = null },
                                        )
                                    }
                                    .semantics(mergeDescendants = true) {
                                        contentDescription = name
                                        role = Role.Button
                                        onClick(T.s(R.string.remove)) { host.setBlockPresent(b, false); true }
                                        customActions = listOfNotNull(
                                            setup.move(b, a, i - 1)?.takeIf { i > 0 }?.let { to -> CustomAccessibilityAction(T.s(R.string.move_0_toward_input, name)) { host.applyTopology(to); true } },
                                            setup.move(b, a, i + 2)?.takeIf { i < g.blocks.lastIndex }?.let { to -> CustomAccessibilityAction(T.s(R.string.move_0_toward_output, name)) { host.applyTopology(to); true } },
                                        )
                                    },
                            )
                        }
                    }
                }
                if (topo.split) {
                    Node(T.s(R.string.mark_split), geo, false, null, Modifier.offset(geo.splitX, geo.mid - geo.nodeH / 2).width(geo.splitW))
                    Node(T.s(R.string.mark_mix), geo, mixer, onMix, Modifier.offset(geo.mixX, geo.mid - geo.nodeH / 2).width(geo.mixW))
                }
                // barra dove finirà il pedale, e il pedale sotto il dito
                land?.let { to ->
                    val g = geo.groups[to.area]
                    if (g.blocks.isNotEmpty()) {
                        val x = geo.tileX(to.area, to.index) - geo.gap / 2 - 2.dp
                        Box(Modifier.offset(x, g.y - 3.dp).size(4.dp, geo.h + 6.dp).background(t.ink, RoundedCornerShape(2.dp)))
                    }
                }
                dragged?.let { b ->
                    ChainTile(
                        host, b, setup.label(b), badge = setup.isBranch(setup.areas.indexOfFirst { b in it.blocks }),
                        stereo = flags.getOrElse(topo.items.indexOf(b)) { false }, geo = geo,
                        modifier = Modifier
                            .offset { IntOffset((finger.x - geo.w.toPx() / 2).roundToInt(), (finger.y - geo.h.toPx() / 2).roundToInt()) }
                            .zIndex(2f)
                            .graphicsLayer { scaleX = 1.08f; scaleY = 1.08f },
                    )
                }
            }
        }
        // split spento: i pedali del lato destro restano fermi e non suonano
        if (setup.silent.isNotEmpty()) WMeta(
            T.s(R.string.right_silent_title) + ": " + setup.silent.joinToString(", ") { Blocks.shownName(it, topo) },
            Modifier.align(Alignment.BottomStart).padding(horizontal = 12.dp, vertical = 5.dp),
        )
    }
}

/** SPLIT e MIX sulla linea del segnale. */
@Composable
private fun Node(text: String, geo: ChainGeo, open: Boolean, onClick: (() -> Unit)?, modifier: Modifier) {
    val t = LocalNeu.current
    val shape = RoundedCornerShape(geo.nodeH / 2)
    Box(
        modifier.height(geo.nodeH).background(if (open) t.primary else t.surface, shape).border(2.dp, t.primary, shape).clip(shape)
            .then(if (onClick == null) Modifier else Modifier.clickable(role = Role.Button, onClickLabel = T.s(R.string.mixer_open), onClick = onClick)),
        contentAlignment = Alignment.Center,
    ) { WTile(text, wd.of(17f, 23f, 20f), color = if (open) t.onPrimary else t.primary) }
}

/** Zona vuota: ci si può lasciare un pedale. */
@Composable
private fun EmptyPlace(active: Boolean, modifier: Modifier) {
    val t = LocalNeu.current
    val color = if (active) t.primary else t.ink.copy(alpha = 0.35f)
    Box(
        modifier.background(t.surface, RoundedCornerShape(9.dp)).drawBehind {
            drawRoundRect(
                color, cornerRadius = CornerRadius(9.dp.toPx(), 9.dp.toPx()),
                style = Stroke(width = (if (active) 2.dp else 1.5.dp).toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f))),
            )
        },
    )
}

/** Un pedale della catena: numero (o ramo), nome, mono o stereo e i puntini della presa. */
@Composable
private fun ChainTile(host: PlayerHost, b: Int, label: String, badge: Boolean, stereo: Boolean, geo: ChainGeo, modifier: Modifier) {
    val d = wd
    val t = LocalNeu.current
    val def = Blocks.def(b)
    val on = host.params[def.onParam] > 0.5f
    val c = pedalColors(t, def.name, on)
    val r = d.of(9.dp, 12.dp, 10.dp)
    Column(
        modifier.size(geo.w, geo.h).wEnamel(c, pedalRadius(t, r, 7.dp), stroke = 2.dp, edge = if (def.isNam) t.pipe else Color.Black)
            .padding(top = d.of(5.dp, 9.dp, 7.dp), bottom = d.of(6.dp, 11.dp, 8.dp)),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Box(
            Modifier.widthIn(min = d.of(22.dp, 32.dp, 26.dp)).background(Color(0xFF14110C), RoundedCornerShape(6.dp)).padding(horizontal = d.of(5.dp, 8.dp, 6.dp)),
            contentAlignment = Alignment.Center,
        ) {
            WText(
                label, d.of(14f, 17f, 15f), weight = FontWeight.ExtraBold, color = if (badge) Color(0xFFE3C47A) else Color(0xFFF3ECD8),
                line = d.of(18f, 26f, 21f), family = NeuFonts.condensed,
            )
        }
        val name = def.name
        WTile(name, fitText(name.uppercase(), geo.w - 6.dp, d.of(16.5f, 24f, 20f), 9f, spacing = 0.01f), color = c.ink, spacing = 0.01f)
        WText(if (stereo) "stereo" else "mono", d.of(13f, 15f, 14f), weight = FontWeight.SemiBold, color = c.ink, line = d.of(14f, 19f, 16f))
        Canvas(Modifier.size(d.of(18.dp, 24.dp, 20.dp), d.of(8.dp, 11.dp, 9.dp))) {
            val s = size.width / 22f
            for (x in floatArrayOf(3f, 11f, 19f)) for (y in floatArrayOf(2f, 8f)) drawCircle(c.ink.copy(alpha = 0.75f), 1.6f * s, Offset(x * s, y * s))
        }
    }
}

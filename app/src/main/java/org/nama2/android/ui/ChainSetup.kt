package org.nama2.android.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.zIndex
import org.nama2.android.Block
import org.nama2.android.Param
import org.nama2.android.R
import org.nama2.android.T
import org.nama2.android.rig.Blocks
import org.nama2.android.rig.SetupAreas
import kotlin.math.roundToInt

/** Dove andrà il pedale trascinato: zona di [SetupAreas] e posizione fra i suoi pedali. */
private data class Drop(val area: Int, val index: Int)

/** Barra d'inserimento sul riquadro: davanti o dopo in griglia, sopra o sotto nei rami. */
private enum class Bar { BEFORE, AFTER, ABOVE, BELOW }

/** Chiavi delle zone vuote («trascina qui») fra i riquadri misurati: ZONE + indice della zona. */
private const val ZONE = 100_000

private val TILE_H = 64.dp
private val GRID_GAP = 10.dp
private val BRANCH_GAP = 12.dp
private val LINK = 14.dp

/**
 * Setup della catena (DECISIONI 7z31). Split acceso: la parte comune prima dello split in griglia, poi i due rami L e R che
 * scendono affiancati e si riuniscono nel MIX, poi la parte comune dopo il MIX; nei rami il numero in cima al pedale diventa
 * L o R. Split spento: la stessa grafica con la catena divisa in Pre, Amp e Post (come le schede della Board) e il lato
 * destro, che non suona, elencato a parte.
 *
 * Tocco = pedale tolto o rimesso; tocco lungo = il pedale si solleva e va dove lo si lascia, anche in un'altra zona. Vicino al
 * bordo alto o basso della pagina ([scroll], visibile in [viewport], coordinate della finestra) la pagina scorre da sola.
 */
@Composable
internal fun ChainSetup(host: PlayerHost, landscape: Boolean, scroll: ScrollState, viewport: () -> Rect) {
    val t = LocalNeu.current
    val topo = host.topology
    val setup = SetupAreas(topo) { b -> b < Block.COUNT || host.isBlockPresent(b) }
    val flags = topo.stereoFlags { b ->
        val d = Blocks.def(b)
        if (d.keepsStereo || host.params[d.onParam] <= 0.5f) null else d.stereo
    }
    val stereoOf: (Int) -> Boolean = { b -> flags.getOrElse(topo.items.indexOf(b)) { false } }
    val columns = if (landscape) 4 else 3

    // riquadri misurati nella finestra (senza ritaglio: valgono anche fuori dallo schermo); letti solo dai gesti
    val bounds = remember { HashMap<Int, Rect>() }
    var dragged by remember { mutableStateOf<Int?>(null) }
    var lifted by remember { mutableStateOf(Rect.Zero) }
    var pointer by remember { mutableStateOf(Offset.Zero) }
    var drop by remember { mutableStateOf<Drop?>(null) }
    var origin by remember { mutableStateOf(Offset.Zero) }
    // un tocco lungo che diventa trascinamento non deve anche togliere o rimettere il pedale
    var pressAt by remember { mutableStateOf(0L) }
    var dragAt by remember { mutableStateOf(0L) }
    val cur by rememberUpdatedState(setup)
    val curHost by rememberUpdatedState(host)
    val curViewport by rememberUpdatedState(viewport)
    val density = LocalDensity.current

    /** Zona e posizione d'arrivo per il dito in [p]: decide il riquadro più vicino (in griglia la riga conta di più). */
    fun dropAt(p: Offset): Drop? {
        val s = cur
        var best: Drop? = null
        var bestD = Float.MAX_VALUE
        s.areas.forEachIndexed outer@{ a, area ->
            val column = s.isBranch(a)
            fun dist(r: Rect): Float {
                val dx = p.x - r.center.x
                val dy = p.y - r.center.y
                return dx * dx + dy * dy * (if (column) 1f else 4f)
            }
            if (area.blocks.isEmpty()) {
                val r = bounds[ZONE + a] ?: return@outer
                val v = dist(r)
                if (v < bestD) { bestD = v; best = Drop(a, 0) }
                return@outer
            }
            area.blocks.forEachIndexed inner@{ i, b ->
                val r = bounds[b] ?: return@inner
                val v = dist(r)
                if (v < bestD) {
                    bestD = v
                    val before = if (column) p.y < r.center.y else p.x < r.center.x
                    best = Drop(a, if (before) i else i + 1)
                }
            }
        }
        return best
    }

    // trascinando vicino al bordo alto o basso la pagina scorre da sola, più veloce quanto più il dito è vicino al bordo
    LaunchedEffect(dragged != null) {
        if (dragged == null) return@LaunchedEffect
        val edge = with(density) { 80.dp.toPx() }
        val speed = with(density) { 1100.dp.toPx() } // al secondo, col dito sul bordo
        var last = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            val dt = ((now - last) / 1_000_000_000f).coerceIn(0f, 0.05f)
            last = now
            val vp = curViewport()
            val y = pointer.y
            val f = when {
                vp.height <= 2 * edge -> 0f
                y < vp.top + edge -> -((vp.top + edge - y) / edge).coerceIn(0f, 1f)
                y > vp.bottom - edge -> ((y - (vp.bottom - edge)) / edge).coerceIn(0f, 1f)
                else -> 0f
            }
            if (f != 0f) scroll.scrollBy(f * speed * dt)
            // i riquadri si spostano con la pagina: la posizione d'arrivo si ricalcola anche col dito fermo
            drop = dropAt(pointer)
        }
    }

    /** Gesti di un pedale: tocco = tolto o rimesso, tocco lungo e trascinamento = spostato dove lo si lascia. */
    fun Modifier.gestures(b: Int, present: Boolean): Modifier = this
        .onGloballyPositioned { bounds[b] = Rect(it.positionInRoot(), it.size.toSize()) }
        .pointerInput(b, present) {
            detectTapGestures(
                onPress = { pressAt = System.currentTimeMillis() },
                onTap = { if (dragAt < pressAt) curHost.setBlockPresent(b, !present) },
            )
        }
        .pointerInput(b) {
            detectDragGesturesAfterLongPress(
                onDragStart = { off ->
                    val r = bounds[b] ?: return@detectDragGesturesAfterLongPress
                    dragAt = System.currentTimeMillis()
                    lifted = r
                    dragged = b
                    pointer = r.topLeft + off
                    drop = dropAt(pointer)
                },
                onDrag = { change, _ ->
                    change.consume()
                    // il dito nella finestra, dal riquadro di partenza com'è ora: giusto anche mentre la pagina scorre
                    val r = bounds[b] ?: return@detectDragGesturesAfterLongPress
                    pointer = r.topLeft + change.position
                    drop = dropAt(pointer)
                },
                onDragEnd = {
                    val d = drop
                    dragged = null
                    drop = null
                    if (d != null) cur.move(b, d.area, d.index)?.let { curHost.applyTopology(it) }
                },
                onDragCancel = { dragged = null; drop = null },
            )
        }

    fun barFor(a: Int, i: Int, count: Int, column: Boolean): Bar? {
        val d = drop ?: return null
        if (dragged == null || d.area != a) return null
        return when {
            d.index == i -> if (column) Bar.ABOVE else Bar.BEFORE
            d.index == count && i == count - 1 -> if (column) Bar.BELOW else Bar.AFTER
            else -> null
        }
    }

    val tile: @Composable (Int, Int, Int, Modifier) -> Unit = { a, b, i, m ->
        val column = setup.isBranch(a)
        SetupTile(
            host, b, setup.label(b), badge = column, stereo = stereoOf(b), lifted = dragged == b,
            bar = barFor(a, i, setup.areas[a].blocks.size, column),
            modifier = m.gestures(b, host.isBlockPresent(b)),
        )
    }
    val zone: @Composable (Int, Modifier) -> Unit = { a, m ->
        DropZone(
            active = dragged != null && drop?.area == a,
            modifier = m.onGloballyPositioned { bounds[ZONE + a] = Rect(it.positionInRoot(), it.size.toSize()) },
        )
    }
    val areaBody: @Composable (Int) -> Unit = { a ->
        val blocks = setup.areas[a].blocks
        if (blocks.isEmpty()) zone(a, Modifier.fillMaxWidth())
        else AreaGrid(blocks, columns) { b, i, m -> tile(a, b, i, m) }
    }

    Box(Modifier.fillMaxWidth().onGloballyPositioned { origin = it.positionInRoot() }) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            if (topo.split) {
                AreaTitle(T.s(R.string.setup_before_split))
                Spacer(Modifier.height(8.dp))
                areaBody(0)
                Link(16.dp)
                Node(T.s(R.string.mark_split))
                Link(LINK)
                Fork(merge = false)
                // i due rami alti uguali: la linea del più corto scende fino al MIX
                fun body(n: Int): Dp = if (n == 0) TILE_H else TILE_H * n + LINK * (n - 1)
                val h = 20.dp + 8.dp + maxOf(body(setup.areas[1].blocks.size), body(setup.areas[2].blocks.size)) + LINK
                Row(Modifier.fillMaxWidth().height(h), horizontalArrangement = Arrangement.spacedBy(BRANCH_GAP)) {
                    Branch(T.s(R.string.branch_left), setup.areas[1].blocks, Modifier.weight(1f).fillMaxHeight(), { m -> zone(1, m) }) { b, i, m -> tile(1, b, i, m) }
                    Branch(T.s(R.string.branch_right), setup.areas[2].blocks, Modifier.weight(1f).fillMaxHeight(), { m -> zone(2, m) }) { b, i, m -> tile(2, b, i, m) }
                }
                Fork(merge = true)
                Link(LINK)
                MixRow(host)
                Link(16.dp)
                AreaTitle(T.s(R.string.setup_after_mix))
                Spacer(Modifier.height(8.dp))
                areaBody(3)
            } else {
                sectionNames.forEachIndexed { a, name ->
                    if (a > 0) Link(16.dp)
                    AreaTitle(name)
                    Spacer(Modifier.height(8.dp))
                    areaBody(a)
                }
                if (setup.silent.isNotEmpty()) {
                    Spacer(Modifier.height(14.dp))
                    SilentBox(setup.silent)
                }
            }
        }

        // pedale sollevato che segue il dito
        dragged?.let { b ->
            val r = lifted
            val d = Blocks.def(b)
            val shape = RoundedCornerShape(12.dp)
            val (_, fg) = enamel(t.skin, d.name)
            val on = host.params[d.onParam] > 0.5f
            val branch = setup.isBranch(setup.areas.indexOfFirst { b in it.blocks })
            Box(
                Modifier
                    .offset { IntOffset((pointer.x - origin.x - r.width / 2).roundToInt(), (pointer.y - origin.y - r.height / 2).roundToInt()) }
                    .size(with(density) { r.width.toDp() }, with(density) { r.height.toDp() })
                    .zIndex(10f)
                    .graphicsLayer { scaleX = 1.06f; scaleY = 1.06f; shadowElevation = 24f }
                    .then(if (t.skin.classic) Modifier.enamelBody(d.name, on) else Modifier.background(t.surfaceVar, shape))
                    .then(if (d.isNam) Modifier.border(2.dp, t.primary, shape) else Modifier),
            ) {
                PedalFace(Blocks.shownName(b, host.topology), if (t.skin.classic) fg else t.ink, stereoOf(b), setup.label(b), branch, on)
            }
        }
    }
}

/** Griglia dei pedali di una zona, nell'ordine della catena (da sinistra a destra, dall'alto in basso). */
@Composable
private fun AreaGrid(blocks: List<Int>, columns: Int, tile: @Composable (Int, Int, Modifier) -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(GRID_GAP)) {
        blocks.chunked(columns).forEachIndexed { r, row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(GRID_GAP)) {
                row.forEachIndexed { c, b -> key(b) { tile(b, r * columns + c, Modifier.weight(1f).height(TILE_H)) } }
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** Un ramo dello split: titolo, i pedali in colonna uniti dalla linea, e la linea che scende fino al MIX. */
@Composable
private fun Branch(
    title: String,
    blocks: List<Int>,
    modifier: Modifier,
    empty: @Composable (Modifier) -> Unit,
    tile: @Composable (Int, Int, Modifier) -> Unit,
) {
    val t = LocalNeu.current
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.height(20.dp), contentAlignment = Alignment.Center) { NeuTileName(title, color = t.primary, size = 14) }
        Link(8.dp)
        if (blocks.isEmpty()) empty(Modifier.fillMaxWidth())
        else blocks.forEachIndexed { i, b ->
            if (i > 0) Link(LINK)
            key(b) { tile(b, i, Modifier.fillMaxWidth().height(TILE_H)) }
        }
        Box(Modifier.weight(1f).width(2.dp).background(t.primary))
    }
}

/** Tratto della linea del segnale, al centro. */
@Composable
private fun Link(h: Dp) {
    Box(Modifier.width(2.dp).height(h).background(LocalNeu.current.primary))
}

/** La linea che si divide nei due rami (sotto lo SPLIT) o che li riunisce ([merge], sopra il MIX). */
@Composable
private fun Fork(merge: Boolean) {
    val c = LocalNeu.current.primary
    Canvas(Modifier.fillMaxWidth().height(16.dp)) {
        val sw = 2.dp.toPx()
        // centri dei due rami: stessa larghezza e stesso spazio della riga dei rami
        val l = (size.width - BRANCH_GAP.toPx()) / 4f
        val r = size.width - l
        val y = if (merge) size.height - sw / 2 else sw / 2
        drawLine(c, Offset(l - sw / 2, y), Offset(r + sw / 2, y), sw)
        drawLine(c, Offset(l, 0f), Offset(l, size.height), sw)
        drawLine(c, Offset(r, 0f), Offset(r, size.height), sw)
    }
}

/** SPLIT e MIX: fermi, al centro della linea. */
@Composable
private fun Node(text: String) {
    val t = LocalNeu.current
    val shape = RoundedCornerShape(20.dp)
    Box(
        Modifier.height(40.dp).background(t.surface, shape).border(2.dp, t.primary, shape).padding(horizontal = 22.dp),
        contentAlignment = Alignment.Center,
    ) { NeuTileName(text, color = t.primary, size = 18) }
}

/** Il MIX con, ai lati, livello e pan dei due lati. */
@Composable
private fun MixRow(host: PlayerHost) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        NeuText(
            "L  " + mixSummary(host, Param.SPLIT_LEVEL_L, Param.SPLIT_PAN_L), Modifier.weight(1f),
            size = 12, alpha = 0.7f, maxLines = 1, textAlign = TextAlign.End,
        )
        Node(T.s(R.string.mark_mix))
        NeuText("R  " + mixSummary(host, Param.SPLIT_LEVEL_R, Param.SPLIT_PAN_R), Modifier.weight(1f), size = 12, alpha = 0.7f, maxLines = 1)
    }
}

/** «0 dB · S 100»: livello (o Muto) e pan di un lato del mixer. */
private fun mixSummary(host: PlayerHost, level: Int, pan: Int): String {
    val v = host.params[level]
    val lv = if (v <= -39.95f) T.s(R.string.mix_muted) else v.roundToInt().let { if (it > 0) "+$it dB" else "$it dB" }
    return "$lv · ${panText(host.params[pan])}"
}

/** Titolo di una zona: «Prima dello split · comune», «Pre»… */
@Composable
private fun AreaTitle(text: String) {
    NeuTileName(text, color = LocalNeu.current.ink, alpha = 0.75f, size = 14)
}

/** Zona vuota (riquadro tratteggiato): ci si può lasciare un pedale. [active] = il pedale trascinato andrà qui. */
@Composable
private fun DropZone(active: Boolean, modifier: Modifier) {
    val t = LocalNeu.current
    val color = if (active) t.primary else t.ink.copy(alpha = 0.35f)
    Box(
        modifier.height(TILE_H).drawBehind {
            drawRoundRect(
                color, cornerRadius = CornerRadius(12.dp.toPx()),
                style = Stroke(width = (if (active) 2.dp else 1.5.dp).toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f))),
            )
        },
    )
}

/** Split spento: i pedali del lato destro restano fermi e non suonano. */
@Composable
private fun SilentBox(blocks: List<Int>) {
    val t = LocalNeu.current
    val c = t.ink.copy(alpha = 0.35f)
    Column(
        Modifier
            .fillMaxWidth()
            .drawBehind {
                drawRoundRect(
                    c, cornerRadius = CornerRadius(12.dp.toPx()),
                    style = Stroke(width = 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f))),
                )
            }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        AreaTitle(T.s(R.string.right_silent_title))
        NeuText(blocks.joinToString(", ") { Blocks.def(it).name }, size = 12, alpha = 0.7f)
    }
}

/** Un pedale del Setup, con la barra d'inserimento se il pedale trascinato andrà lì. */
@Composable
private fun SetupTile(
    host: PlayerHost, b: Int, label: String, badge: Boolean, stereo: Boolean, lifted: Boolean, bar: Bar?, modifier: Modifier,
) {
    val t = LocalNeu.current
    val classic = t.skin.classic
    val d = Blocks.def(b)
    val on = host.params[d.onParam] > 0.5f
    val present = host.isBlockPresent(b)
    val (_, fg) = enamel(t.skin, d.name)
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier.semantics {
            contentDescription = Blocks.shownName(b, host.topology)
            stateDescription = if (present) T.s(R.string.in_chain) else T.s(R.string.removed_from_chain)
        },
    ) {
        Box(
            Modifier
                .matchParentSize()
                // tolto dalla catena: colore spento; sollevato: ne resta l'impronta
                .alpha(if (lifted) 0.3f else if (present) 1f else 0.32f)
                .then(
                    if (!present) Modifier.background(t.ink.copy(alpha = 0.10f), shape).border(1.dp, t.ink.copy(alpha = 0.35f), shape)
                    else if (classic) Modifier.enamelBody(d.name, on) else Modifier.background(t.surfaceVar, shape),
                )
                .then(if (d.isNam && present) Modifier.border(2.dp, t.primary, shape) else Modifier),
        ) {
            PedalFace(Blocks.shownName(b, host.topology), if (classic && present) fg else t.ink, stereo, label, badge, on && present)
        }
        val barShape = RoundedCornerShape(2.dp)
        when (bar) {
            Bar.BEFORE -> Box(Modifier.align(Alignment.CenterStart).offset(x = (-7).dp).width(4.dp).fillMaxHeight().background(t.primary, barShape))
            Bar.AFTER -> Box(Modifier.align(Alignment.CenterEnd).offset(x = 7.dp).width(4.dp).fillMaxHeight().background(t.primary, barShape))
            Bar.ABOVE -> Box(Modifier.align(Alignment.TopCenter).offset(y = (-9).dp).fillMaxWidth().height(4.dp).background(t.primary, barShape))
            Bar.BELOW -> Box(Modifier.align(Alignment.BottomCenter).offset(y = 9.dp).fillMaxWidth().height(4.dp).background(t.primary, barShape))
            null -> {}
        }
    }
}

/** Faccia di un pedale del Setup: in cima il numero (o L/R nei rami), il nome, mono/stereo. */
@Composable
private fun PedalFace(name: String, fg: Color, stereo: Boolean, label: String, badge: Boolean, on: Boolean) {
    val t = LocalNeu.current
    Column(
        Modifier.fillMaxSize().padding(horizontal = 6.dp, vertical = 5.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        if (badge) {
            Box(Modifier.background(t.bg, RoundedCornerShape(5.dp)).padding(horizontal = 7.dp)) {
                NeuTileName(label, color = t.primary, size = 12)
            }
        } else {
            NeuText(label, size = 10, alpha = 0.7f, maxLines = 1, color = fg)
        }
        NeuTileName(name, color = fg, alpha = if (on) 1f else 0.65f, size = 16)
        NeuText(if (stereo) "stereo" else "mono", size = 10, alpha = 0.7f, maxLines = 1, color = fg)
    }
}

package org.nama2.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.zIndex
import org.nama2.android.R
import org.nama2.android.T
import kotlin.math.roundToInt

/**
 * Griglia di riquadri che si spostano col dito: pedali della Board (modalità Setup) e della modalità Live, scene.
 *
 * - [draggable]: si tiene premuto un riquadro, si solleva e segue il dito; una barra mostra dove andrà, al rilascio
 *   [onMove] riceve la posizione di partenza e quella finale (indice dell'elenco riordinato).
 * - [onTap] / [onDoubleTap]: se ci sono, i tocchi li gestisce la griglia (i riquadri non devono essere cliccabili). Un tocco
 *   lungo diventato trascinamento non vale come tocco. Con il doppio tocco il tocco singolo arriva dopo l'attesa del
 *   secondo (quella di Android, circa 0,3 s): è il prezzo per distinguerli.
 * - [sectionOf]: i riquadri di sezioni diverse (Pre / Amp / Post) non si scavalcano. Durante il trascinamento quelli delle
 *   altre sezioni si attenuano e la barra resta dentro la sezione del riquadro sollevato.
 * - [canMove]: l'ultima parola su uno spostamento (false = la barra non compare e al rilascio non succede niente).
 * - [edit]: in fondo il pulsante + ([onAdd]); durante il trascinamento il + diventa un cestino fisso in basso ([onDelete]).
 * - [trailing]: riquadri fissi in coda, che non si spostano (l'Uscita nella scheda Post).
 * - [addRow]: la riga del + in fondo; senza, il + sta altrove (in orizzontale). [trashAt]: da che parte dello schermo compare
 *   il cestino; null = in basso al centro, sopra la barra di navigazione.
 */
@Composable
internal fun DragGrid(
    count: Int,
    keyOf: (Int) -> Any,
    columns: Int,
    cell: Modifier,
    draggable: Boolean,
    onMove: (from: Int, to: Int) -> Unit,
    modifier: Modifier = Modifier,
    spacing: Dp = 12.dp,
    edit: Boolean = false,
    addLabel: String = "",
    onAdd: () -> Unit = {},
    onDelete: (Int) -> Unit = {},
    onTap: ((Int) -> Unit)? = null,
    onDoubleTap: ((Int) -> Unit)? = null,
    /** Per TalkBack: cosa fa il tocco e cosa il doppio tocco sul riquadro [Int]. */
    tapLabel: ((Int) -> String)? = null,
    doubleTapLabel: ((Int) -> String)? = null,
    sectionOf: ((Int) -> Int)? = null,
    canMove: (from: Int, to: Int) -> Boolean = { _, _ -> true },
    trailing: List<@Composable (Modifier) -> Unit> = emptyList(),
    addRow: Boolean = true,
    trashAt: Alignment? = null,
    tile: @Composable (index: Int, modifier: Modifier) -> Unit,
) {
    val t = LocalNeu.current
    val density = LocalDensity.current
    val bounds = remember { mutableStateMapOf<Any, Rect>() }
    var dragged by remember { mutableStateOf<Any?>(null) }
    var pointer by remember { mutableStateOf(Offset.Zero) }
    var insert by remember { mutableIntStateOf(-1) }
    // un tocco lungo che diventa trascinamento non deve anche valere come tocco (stessa regola della vista Setup)
    var pressAt by remember { mutableLongStateOf(0L) }
    var dragAt by remember { mutableLongStateOf(0L) }
    // cestino fisso in fondo allo schermo mentre si trascina: resta visibile anche se la pagina è scorsa
    val trashBox = remember { arrayOf(Rect.Zero) }
    val trashH = with(density) { 72.dp.roundToPx() }
    val trashW = with(density) { 340.dp.roundToPx() }
    val trashMargin = with(density) { 96.dp.roundToPx() } // sopra la barra di navigazione
    val trashEdge = with(density) { 10.dp.roundToPx() }
    val trashPos = remember(trashW, trashH, trashMargin, trashAt) {
        object : PopupPositionProvider {
            override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
                val w = minOf(trashW, windowSize.width - 24)
                val at = trashAt?.align(IntSize(w, trashH), IntSize(windowSize.width - trashEdge * 2, windowSize.height - trashEdge * 2), LayoutDirection.Ltr)
                val x = if (at != null) at.x + trashEdge else (windowSize.width - w) / 2
                val y = if (at != null) at.y + trashEdge else windowSize.height - trashH - trashMargin
                trashBox[0] = Rect(x.toFloat(), y.toFloat(), (x + w).toFloat(), (y + trashH).toFloat())
                return IntOffset(x, y)
            }
        }
    }
    var origin by remember { mutableStateOf(Offset.Zero) }
    val keys = List(count) { keyOf(it) }
    // i gesti restano attivi fra una ricomposizione e l'altra: dati e azioni sempre aggiornati (dopo uno spostamento gli indici cambiano)
    val curKeys by rememberUpdatedState(keys)
    val curMove by rememberUpdatedState(onMove)
    val curDelete by rememberUpdatedState(onDelete)
    val curTap by rememberUpdatedState(onTap)
    val curDoubleTap by rememberUpdatedState(onDoubleTap)
    val curSection by rememberUpdatedState(sectionOf)
    val curCanMove by rememberUpdatedState(canMove)
    val curEdit by rememberUpdatedState(edit)
    val overTrash = edit && dragged != null && trashBox[0].contains(pointer)
    val dragIndex = dragged?.let { keys.indexOf(it) } ?: -1
    val dragSection = if (dragIndex >= 0) sectionOf?.invoke(dragIndex) else null

    /** Posizione (0..count) davanti alla quale inserire il riquadro [from], per il puntatore [p]; dentro la sua sezione. */
    fun insertAt(p: Offset, from: Int): Int {
        var best = -1
        var bestD = Float.MAX_VALUE
        curKeys.forEachIndexed { i, k ->
            val r = bounds[k] ?: return@forEachIndexed
            val dx = p.x - r.center.x
            val dy = p.y - r.center.y
            val d = dx * dx + dy * dy * 4f // la riga conta più della colonna
            if (d < bestD) { bestD = d; best = i }
        }
        if (best < 0) return -1
        val r = bounds[curKeys[best]] ?: return -1
        val raw = if (p.x < r.center.x) best else best + 1
        val sec = curSection ?: return raw
        if (from < 0) return raw
        val mine = sec(from)
        val same = curKeys.indices.filter { sec(it) == mine }
        return if (same.isEmpty()) raw else raw.coerceIn(same.first(), same.last() + 1)
    }

    /** Indice finale del riquadro [from] lasciato davanti alla posizione [ins]; -1 se non cambia niente o non si può. */
    fun target(from: Int, ins: Int): Int {
        if (from < 0 || ins < 0) return -1
        val to = if (ins > from) ins - 1 else ins
        return if (to != from && curCanMove(from, to)) to else -1
    }

    val showBar = dragged != null && !overTrash && target(dragIndex, insert) >= 0

    Box(modifier.fillMaxWidth().onGloballyPositioned { origin = it.positionInRoot() }) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(spacing)) {
            (0 until count + trailing.size).chunked(columns).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(spacing)) {
                    row.forEach { i ->
                        if (i >= count) {
                            Box(Modifier.weight(1f).then(cell)) { trailing[i - count](Modifier.fillMaxSize()) }
                        } else {
                            val k = keys[i]
                            val otherSection = dragSection != null && sectionOf?.invoke(i) != dragSection
                            Box(
                                Modifier
                                    .weight(1f)
                                    .then(cell)
                                    .alpha(if (dragged == k) 0.3f else if (otherSection) 0.35f else 1f)
                                    .onGloballyPositioned { bounds[k] = it.boundsInRoot() }
                                    .then(
                                        if (onTap == null && onDoubleTap == null) Modifier
                                        else Modifier
                                            .pointerInput(k, onDoubleTap != null) {
                                                detectTapGestures(
                                                    onPress = { pressAt = System.currentTimeMillis() },
                                                    onDoubleTap = if (onDoubleTap == null) null else { _ ->
                                                        val j = curKeys.indexOf(k)
                                                        if (dragAt < pressAt && j >= 0) curDoubleTap?.invoke(j)
                                                    },
                                                    onTap = {
                                                        val j = curKeys.indexOf(k)
                                                        if (dragAt < pressAt && j >= 0) curTap?.invoke(j)
                                                    },
                                                )
                                            }
                                            // TalkBack: il tocco come azione principale, il doppio tocco come azione in più
                                            .semantics(mergeDescendants = true) {
                                                if (onTap != null) onClick(label = tapLabel?.invoke(i)) { onTap(i); true }
                                                if (onDoubleTap != null && doubleTapLabel != null) {
                                                    customActions = listOf(CustomAccessibilityAction(doubleTapLabel(i)) { onDoubleTap(i); true })
                                                }
                                            },
                                    )
                                    .then(
                                        if (!draggable) Modifier
                                        else Modifier.pointerInput(k, count) {
                                            detectDragGesturesAfterLongPress(
                                                onDragStart = { off ->
                                                    val r = bounds[k] ?: return@detectDragGesturesAfterLongPress
                                                    dragAt = System.currentTimeMillis()
                                                    dragged = k
                                                    pointer = r.topLeft + off
                                                    insert = insertAt(pointer, curKeys.indexOf(k))
                                                },
                                                onDrag = { change, amount ->
                                                    change.consume()
                                                    pointer += amount
                                                    insert = insertAt(pointer, curKeys.indexOf(k))
                                                },
                                                onDragEnd = {
                                                    val from = curKeys.indexOf(k)
                                                    if (from >= 0) {
                                                        if (curEdit && trashBox[0].contains(pointer)) curDelete(from)
                                                        else target(from, insert).takeIf { it >= 0 }?.let { curMove(from, it) }
                                                    }
                                                    dragged = null; insert = -1
                                                },
                                                onDragCancel = { dragged = null; insert = -1 },
                                            )
                                        },
                                    ),
                            ) {
                                tile(i, Modifier.fillMaxSize())
                                // barra d'inserimento: davanti a questo riquadro, o dopo di lui se è l'ultimo della sua sezione
                                val sameAsDragged = sectionOf == null || sectionOf(i) == dragSection
                                if (showBar && insert == i && sameAsDragged) {
                                    Box(Modifier.align(Alignment.CenterStart).offset(x = (-8).dp).width(4.dp).fillMaxHeight().background(t.primary, RoundedCornerShape(2.dp)))
                                }
                                val lastOfSection = i == count - 1 || (sectionOf != null && sectionOf(i + 1) != dragSection)
                                if (showBar && insert == i + 1 && sameAsDragged && lastOfSection) {
                                    Box(Modifier.align(Alignment.CenterEnd).offset(x = 8.dp).width(4.dp).fillMaxHeight().background(t.primary, RoundedCornerShape(2.dp)))
                                }
                            }
                        }
                    }
                    repeat(columns - row.size) { Box(Modifier.weight(1f)) }
                }
            }
            if (edit) {
                // stesso posto e stessa altezza: durante il trascinamento il + diventa il cestino (la pagina non salta)
                val shape = RoundedCornerShape(20.dp)
                if (dragged != null) {
                    if (addRow) Box(Modifier.fillMaxWidth().height(64.dp)) // il posto del + resta libero: la pagina non salta
                    Popup(popupPositionProvider = trashPos, properties = PopupProperties(focusable = false, clippingEnabled = false)) {
                        val ink = if (overTrash) Color.White else t.ink
                        Row(
                            Modifier
                                .width(with(density) { trashW.toDp() })
                                .height(with(density) { trashH.toDp() })
                                .background(if (overTrash) Color(0xFFE5484D) else Color(0xFF3A1A17), shape)
                                .border(1.5.dp, Color(0xFFE5484D), shape),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                        ) {
                            NavIcon(NavKind.TRASH, color = ink)
                            NeuText(T.s(R.string.drag_here_to_delete), size = 14, weight = FontWeight.SemiBold, color = ink, maxLines = 1)
                        }
                    }
                } else if (addRow) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .height(64.dp)
                            .neuSurface(20.dp, pad = true, border = true)
                            .clip(shape)
                            .clickable(role = Role.Button, onClick = onAdd)
                            .semantics { contentDescription = addLabel },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                    ) {
                        NavIcon(NavKind.PLUS, color = t.primary)
                        NeuText(addLabel, size = 14, weight = FontWeight.SemiBold, color = t.primary, maxLines = 1)
                    }
                }
            }
        }
        // riquadro sollevato che segue il dito
        dragged?.let { k ->
            val i = keys.indexOf(k)
            val r = bounds[k]
            if (i >= 0 && r != null) {
                Box(
                    Modifier
                        .offset { IntOffset((pointer.x - origin.x - r.width / 2).roundToInt(), (pointer.y - origin.y - r.height / 2).roundToInt()) }
                        .size(with(density) { r.width.toDp() }, with(density) { r.height.toDp() })
                        .zIndex(10f)
                        .graphicsLayer { scaleX = 1.06f; scaleY = 1.06f; shadowElevation = 24f; alpha = if (overTrash) 0.55f else 1f },
                ) { tile(i, Modifier.fillMaxSize()) }
            }
        }
    }
}

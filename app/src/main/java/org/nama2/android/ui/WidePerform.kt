package org.nama2.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.nama2.android.R
import org.nama2.android.T
import org.nama2.android.midi.PerformanceSetup
import org.nama2.android.rig.PresetKind
import kotlinx.coroutines.flow.first

/*
 * Performance in orizzontale (§7z56): la pedaliera sullo schermo su due righe. Sul telefono scena, preset, modalità e la barra
 * del tasto tenuto premuto stanno nella targa; sul tablet hanno una riga loro.
 */

@Composable
internal fun WidePerformance(host: PlayerHost, onPresets: () -> Unit) {
    val d = wd
    host.perfVersion // ricompone a ogni modifica della configurazione
    val scan = host.midi.pedalScan
    var edit by rememberSaveable { mutableStateOf(false) }
    var settings by remember { mutableStateOf(false) }
    var editingKey by remember { mutableIntStateOf(-1) }
    var naming by remember { mutableIntStateOf(-1) }
    var expression by remember { mutableStateOf(false) }
    val state = LocalWideState.current
    val hidden = host.live.fullScreen
    val board = scan == null && host.perf.configured
    val plate: @Composable RowScope.() -> Unit = {
        if (d.phone && board) PerfPlate(host, edit, { edit = it; settings = false }, { settings = true }, { naming = it }) else PlateMain(host, onPresets)
    }
    WidePage(host, if (hidden) null else plate) {
        if (state?.presets == true && !d.phone) {
            PresetPage(host, PresetKind.GLOBAL, -1, if (d.small) 2 else 3, { state.presets = false })
            return@WidePage
        }
        if (!board) {
            Box(Modifier.fillMaxSize().wPanel().padding(horizontal = d.of(12.dp, 24.dp, 16.dp), vertical = d.of(10.dp, 20.dp, 14.dp))) {
                if (scan != null) PedalScanPanel(host, scan, Modifier) else PerfIntro(host, Modifier)
            }
            return@WidePage
        }
        Column(Modifier.fillMaxSize()) {
            if (hidden) WMenuHandle { host.live.fullScreen = false }
            if (!d.phone) PerfHead(host, edit, { edit = it; settings = false }, { settings = true }, { naming = it })
            KeyBoard(host, edit, { editingKey = it }, Modifier.weight(1f))
        }
        rememberModeFlash(host)?.let { ModeFlash(it, Modifier.align(Alignment.Center)) }
        if (settings) WSheet(T.s(R.string.loop_settings), { settings = false }) { PerfSettings(host) { expression = true } }
    }
    if (editingKey >= 0) KeyEditorDialog(host, editingKey) { editingKey = -1 }
    if (naming >= 0) ModeDialog(host, naming) { naming = -1 }
    if (expression) ExpressionDialog(host) { expression = false }
}

/** Le modalità: tocco = sceglie; in «Modifica» tocco su quella in uso = nome ed elimina, + = nuova. */
@Composable
private fun ModeKeys(host: PlayerHost, edit: Boolean, onName: (Int) -> Unit, key: @Composable (text: String, on: Boolean, onClick: () -> Unit) -> Unit) {
    host.perfVersion
    val perf = host.perf
    if (perf.modes.size <= 1 && !edit) return
    perf.modes.indices.forEach { i ->
        key(perf.modeName(i), i == perf.current) {
            if (edit && i == perf.current) onName(i) else { perf.selectMode(i); host.perfChanged() }
        }
    }
    if (edit && perf.modes.size < PerformanceSetup.MAX_MODES) key("+", false) { perf.addMode(); host.perfChanged() }
}

/** Targa del telefono: scena e modalità, oppure il tasto tenuto premuto con la sua barra, oppure il tap tempo. */
@Composable
private fun RowScope.PerfPlate(host: PlayerHost, edit: Boolean, onEdit: (Boolean) -> Unit, onSettings: () -> Unit, onName: (Int) -> Unit) {
    PlatePower(host)
    PlateSignals(host, loop = false)
    PlateLoop(host)
    val hold = rememberPerfHold(host)?.takeIf { it.progress >= 0f }
    val tap = perfTap(host)
    if (tap != null) {
        PlateTitle(tap.first, tap.second)
        PlateText(T.s(R.string.perf_tap_exit), { host.midi.endTapMode() }, selected = true)
        return
    }
    if (hold != null) {
        val ink = LocalNeu.current.ink
        Column(Modifier.weight(1f).padding(start = 7.dp, end = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            WText(hold.text, 18f, weight = FontWeight.Bold, line = 22f)
            Box(Modifier.fillMaxWidth().height(9.dp).background(Color.Black.copy(alpha = 0.22f), RoundedCornerShape(5.dp))) {
                Box(Modifier.fillMaxWidth(hold.progress).fillMaxHeight().background(ink, RoundedCornerShape(5.dp)))
            }
        }
        PlateMode(host)
        return
    }
    val (scene, preset) = perfNow(host)
    if (edit) PlateTitle(T.s(R.string.perf_edit), T.s(R.string.perf_touch_to_edit)) else PlateTitle(scene, preset, upper = false)
    Row(
        Modifier.widthIn(max = 280.dp).horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) { ModeKeys(host, edit, onName) { text, on, onClick -> PlateText(text, onClick, selected = on) } }
    Spacer(Modifier.width(4.dp))
    if (edit) {
        PlateGlyph(NavKind.DOTS, T.s(R.string.loop_settings), onSettings)
        Spacer(Modifier.width(3.dp))
        PlateText(T.s(R.string.done), { onEdit(false) }, selected = true)
    } else {
        PlateGlyph(NavKind.EDIT, T.s(R.string.perf_edit), { onEdit(true) }, icon = 20.dp)
        Spacer(Modifier.width(3.dp))
        PlateMode(host)
    }
}

/** Intestazione del tablet: scena e preset, modalità, «Modifica»; sotto, la barra del tasto tenuto premuto. */
@Composable
private fun PerfHead(host: PlayerHost, edit: Boolean, onEdit: (Boolean) -> Unit, onSettings: () -> Unit, onName: (Int) -> Unit) {
    val d = wd
    val t = LocalNeu.current
    val h = d.of(40.dp, 50.dp, 46.dp)
    val pad = d.of(13.dp, 22.dp, 17.dp)
    val size = d.of(15f, 18f, 16f)
    val tap = perfTap(host)
    val (scene, preset) = perfNow(host)
    Row(
        Modifier.fillMaxWidth().height(d.of(50.dp, 70.dp, 56.dp)).padding(start = 6.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(d.of(8.dp, 16.dp, 11.dp)),
    ) {
        Column(Modifier.weight(1f)) {
            WName(tap?.first ?: scene, d.of(30f, 46f, 34f), color = if (tap != null) t.primary else t.ink)
            WText(tap?.second ?: preset, d.of(15f, 18f, 16f), weight = FontWeight.Medium, color = t.ink2, line = d.of(18f, 24f, 20f))
        }
        if (tap != null) WBtn(T.s(R.string.perf_tap_exit), { host.midi.endTapMode() }, primary = true, height = h)
        else {
            Row(
                Modifier.widthIn(max = d.of(300.dp, 640.dp, 440.dp)).horizontalScroll(rememberScrollState()).padding(2.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) { ModeKeys(host, edit, onName) { text, on, onClick -> WChip(text, on, onClick, height = h, hPad = pad, size = size) } }
            Box(Modifier.size(1.dp, 34.dp).background(t.hair))
            if (edit) {
                WBtn(T.s(R.string.loop_settings), onSettings, height = h, hPad = pad, size = size)
                WBtn(T.s(R.string.done), { onEdit(false) }, primary = true, height = h, hPad = pad, size = size)
            } else WBtn(T.s(R.string.perf_edit), { onEdit(true) }, height = h, hPad = pad, size = size)
        }
    }
    PerfHoldRow(host)
}

/** La barra del tablet: se può servire il suo posto c'è sempre, così i tasti non si spostano (§7z26). */
@Composable
private fun PerfHoldRow(host: PlayerHost) {
    val hold = rememberPerfHold(host) ?: return
    val d = wd
    val t = LocalNeu.current
    Column(Modifier.fillMaxWidth().padding(start = 6.dp, end = 6.dp, top = d.of(4.dp, 9.dp, 5.dp)).shownIf(hold.progress >= 0f)) {
        val size = d.of(16f, 20f, 17f)
        WText(hold.text, size, weight = FontWeight.Bold, color = t.primary, line = size * 1.3f)
        Box(Modifier.padding(top = 5.dp).fillMaxWidth().height(d.of(9.dp, 15.dp, 11.dp)).background(t.surfaceVar, RoundedCornerShape(8.dp))) {
            Box(Modifier.fillMaxWidth(hold.progress.coerceAtLeast(0f)).fillMaxHeight().background(t.primary, RoundedCornerShape(8.dp)))
        }
    }
}

/** I tasti su due righe (una sola fino a quattro), come sulla pedaliera. */
@Composable
private fun KeyBoard(host: PlayerHost, edit: Boolean, onEditKey: (Int) -> Unit, modifier: Modifier) {
    host.perfVersion
    val d = wd
    val n = host.perf.keys.size
    val columns = if (n <= 4) n.coerceAtLeast(1) else (n + 1) / 2
    val gap = d.of(8.dp, 14.dp, 11.dp)
    Column(modifier.fillMaxWidth().padding(top = d.of(0.dp, 16.dp, 10.dp)), verticalArrangement = Arrangement.spacedBy(gap)) {
        (0 until n).chunked(columns).forEach { row ->
            Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(gap)) {
                row.forEach { i -> key(i) { KeyPad(host, i, edit, Modifier.weight(1f).fillMaxHeight()) { onEditKey(i) } } }
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** Un tasto della pedaliera: lettera e LED, che cosa fa in grande, sotto la lunga e la molto lunga. */
@Composable
private fun KeyPad(host: PlayerHost, index: Int, edit: Boolean, modifier: Modifier, onEdit: () -> Unit) {
    val d = wd
    val t = LocalNeu.current
    val f = keyFace(host, index) ?: return
    val r = d.of(15.dp, 22.dp, 18.dp)
    val shape = RoundedCornerShape(r)
    BoxWithConstraints(
        modifier
            .alpha(if (f.dim) 0.55f else 1f)
            .then(
                if (f.lit) Modifier.background(mix(t.bg, t.primary, if (t.skin.dark) 0.27f else 0.2f), shape).border(3.dp, t.primary, shape)
                else Modifier.neuSurface(r, small = true, pad = true).border(2.dp, t.edge, shape)
            )
            .then(if (f.pressed) Modifier.border(4.dp, t.ink, shape) else Modifier)
            .clip(shape)
            .keyTouch(host, index, f, edit, onEdit)
            .padding(horizontal = d.of(12.dp, 20.dp, 15.dp), vertical = d.of(9.dp, 16.dp, 12.dp)),
    ) {
        val room = maxWidth
        val note = d.of(14.5f, 18.5f, 16f)
        val noteLine = d.of(17f, 24f, 20f)
        val big = d.of(27f, 37f, 31f)
        Column(Modifier.fillMaxSize(), verticalArrangement = if (d.phone) Arrangement.Top else Arrangement.SpaceBetween) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                val size = d.of(20f, 28f, 23f)
                WText(f.letter, size, Modifier.weight(1f), FontWeight.ExtraBold, line = size * 1.1f)
                Led(f.lit, size = d.of(19.dp, 26.dp, 22.dp))
            }
            // il corpo scende finché la parola più lunga ci sta su una riga; i nomi di più parole vanno a capo
            val word = f.main.split(' ').maxBy { it.length }
            val size = fitText(word, room, big, big * 0.55f, FontWeight.ExtraBold, NeuFonts.sans, -0.015f)
            WText(
                f.main, size, Modifier.padding(top = d.of(8.dp, 0.dp)), FontWeight.ExtraBold, if (f.empty) t.ink.copy(alpha = 0.45f) else t.ink, size * 1.14f,
                maxLines = 2, spacing = -0.015f,
            )
            if (d.phone) Spacer(Modifier.weight(1f))
            val both = f.second != null && f.third != null
            Column(Modifier.heightIn(min = if (d.phone) 0.dp else with(LocalDensity.current) { (noteLine * 2).sp.toDp() }), verticalArrangement = Arrangement.Bottom) {
                val color = if (f.lit) t.ink else t.ink2
                if (f.second != null) WText(f.second, note, color = color, line = noteLine, maxLines = if (both) 1 else 2)
                if (f.third != null) WText(f.third, note, color = color, line = noteLine, maxLines = if (d.phone) 2 else 1)
                if (f.modeHint != null && !both) WText(f.modeHint, note, color = color, line = noteLine, maxLines = 2)
            }
        }
    }
}

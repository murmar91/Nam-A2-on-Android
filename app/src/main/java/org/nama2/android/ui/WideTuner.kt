package org.nama2.android.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import org.nama2.android.R
import org.nama2.android.T
import org.nama2.android.tuner.TunerController
import org.nama2.android.tuner.noteName
import org.nama2.android.tuner.noteOctave
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

/*
 * Accordatore cromatico in orizzontale (§7z56). Telefono: la nota riempie la pagina e i comandi stanno nella targa. Tablet:
 * nota a sinistra, comandi a destra.
 */

@Composable
internal fun WideTuner(host: PlayerHost, onPresets: () -> Unit) {
    val d = wd
    val tc = host.tuner
    val roomy = !d.phone && !d.small
    val visible = host.foreground // in secondo piano nessuno guarda l'accordatore
    LaunchedEffect(tc, visible) { while (isActive && visible) { tc.poll(); delay(33) } }
    LaunchedEffect(tc.recordingReady) { if (tc.recordingReady) host.saveTunerRecording() }
    var diagnostics by remember { mutableStateOf(false) }
    val close = { host.tunerOpen = false }
    BackHandler(onBack = close)
    WidePage(host, { if (roomy) PlateMain(host, onPresets) else TunerPlate(host, tc, close) { diagnostics = true } }) {
        if (roomy) Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(Modifier.weight(1f).fillMaxHeight().wPanel().padding(start = 14.dp, end = 14.dp, top = 14.dp, bottom = 12.dp)) { TunerView(host, tc) }
            Column(Modifier.width(414.dp).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(13.dp)) {
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().wPanel()) {
                    val room = maxHeight - 31.dp
                    WScroll(Modifier.fillMaxSize(), padding = PaddingValues(start = 18.dp, end = 18.dp, top = 15.dp, bottom = 16.dp)) {
                        Column(Modifier.fillMaxWidth().heightIn(min = room.coerceAtLeast(0.dp)), verticalArrangement = Arrangement.SpaceBetween) { TunerPanel(tc, close) }
                    }
                }
                Row(
                    Modifier.fillMaxWidth().height(66.dp).wPanel().clip(RoundedCornerShape(d.panelR)).clickable(role = Role.Button) { diagnostics = true }
                        .padding(horizontal = 20.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    WCard(T.s(R.string.diagnostics), Modifier.weight(1f), size = 24f)
                    WMeta(T.s(R.string.level_0, if (tc.levelDb > -200f) "%.0f dB".format(tc.levelDb).replace('-', '−') else "—"))
                    WArrow(16.dp)
                }
            }
        }
        else Box(Modifier.fillMaxSize().wPanel().padding(horizontal = d.of(5.dp, 12.dp), vertical = d.of(0.dp, 12.dp))) { TunerView(host, tc) }
        if (diagnostics) WSheet(T.s(R.string.diagnostics), { diagnostics = false }) { DiagnosticsRows(host, tc) }
    }
}

// ------------------------------------------------------------------------------------ comandi

/** La targa del telefono: La4, scala o stroboscopio, uscita muta. Il titolo apre la diagnosi. */
@Composable
private fun RowScope.TunerPlate(host: PlayerHost, tc: TunerController, onClose: () -> Unit, onDiagnostics: () -> Unit) {
    PlatePower(host)
    PlateTitle(
        T.s(R.string.tuner), T.s(R.string.chromatic),
        Modifier.clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button, onClickLabel = T.s(R.string.diagnostics), onClick = onDiagnostics),
    )
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        Box {
            var menu by remember { mutableStateOf(false) }
            val page = LocalPageNeu.current ?: LocalNeu.current
            PlateText(T.s(R.string.a4_name) + " ${tc.a4.roundToInt()} Hz", { menu = true }, arrow = true)
            DropdownMenu(menu, { menu = false }, containerColor = page.surfaceVar) {
                CompositionLocalProvider(LocalNeu provides page) { A4Keys(tc, Modifier.padding(horizontal = 14.dp, vertical = 6.dp).width(236.dp)) }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            PlateText(T.s(R.string.display_led), { tc.chooseDisplayStyle(TunerController.STYLE_LED) }, selected = !tc.strobe)
            PlateText(T.s(R.string.display_strobe_short), { tc.chooseDisplayStyle(TunerController.STYLE_STROBE) }, selected = tc.strobe)
        }
        PlateGlyph(NavKind.MUTED, T.s(R.string.mute_output), { tc.chooseMute(!tc.mute) }, selected = tc.mute)
        PlateGlyph(NavKind.CLOSE, T.s(R.string.close_tuner), onClose, icon = 20.dp)
    }
    if (!wd.phone) PlateCpu(host)
}

/** Il La di riferimento: − e + ripetono tenendoli premuti; fuori da 440 un tocco sul 440 lo rimette. */
@Composable
private fun A4Keys(tc: TunerController, modifier: Modifier) = Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    val hz = tc.a4.roundToInt()
    WStepper(
        "$hz Hz", "", "−", "+", T.s(R.string.a4_lower), T.s(R.string.a4_higher), { tc.chooseA4(tc.a4 - 1f) }, { tc.chooseA4(tc.a4 + 1f) }, Modifier.weight(1f),
        btnW = wd.of(48.dp, 58.dp), btnH = wd.of(42.dp, 48.dp), size = wd.of(17f, 21f),
    )
    if (hz != 440) WSmall("440", { tc.chooseA4(440f) })
}

/** I comandi del tablet, uno sotto l'altro. */
@Composable
private fun ColumnScope.TunerPanel(tc: TunerController, onClose: () -> Unit) {
    Row(Modifier.fillMaxWidth()) {
        Column(Modifier.weight(1f)) {
            WTitle(T.s(R.string.tuner), size = 44f)
            WMeta(T.s(R.string.chromatic) + " · " + T.s(R.string.a4_name) + " ${tc.a4.roundToInt()} Hz")
        }
        WRound(NavKind.CLOSE, T.s(R.string.close_tuner), onClose, size = 48.dp)
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        WSub(T.s(R.string.indicator), Modifier.weight(1f))
        WChip(T.s(R.string.display_led), !tc.strobe, { tc.chooseDisplayStyle(TunerController.STYLE_LED) }, hPad = 15.dp)
        WChip(T.s(R.string.display_strobe), tc.strobe, { tc.chooseDisplayStyle(TunerController.STYLE_STROBE) }, hPad = 15.dp)
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        WText(T.s(R.string.a4_name), 20f, Modifier.weight(1f), FontWeight.Bold, LocalNeu.current.secondary, family = NeuFonts.heading, spacing = 0.05f)
        A4Keys(tc, Modifier.width(if (tc.a4.roundToInt() == 440) 222.dp else 290.dp))
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Column(Modifier.weight(1f)) {
            WText(T.s(R.string.mute_output), 17f, weight = FontWeight.Medium)
            WMeta(T.s(R.string.guitar_backing_are_not_heard), maxLines = 2)
        }
        WSwitch(tc.mute, T.s(R.string.mute_output), { tc.chooseMute(it) })
    }
}

// ------------------------------------------------------------------------------------ nota

@Composable
private fun TunerView(host: PlayerHost, tc: TunerController) {
    if (host.running) NoteView(tc)
    else Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        WBtn(T.s(if (host.busy) R.string.wait else R.string.turn_audio_on), { host.togglePower() }, enabled = !host.busy, primary = true)
    }
}

/** La nota: la lettera grande e la scala in cent, o la ruota dello stroboscopio. */
@Composable
private fun NoteView(tc: TunerController) {
    val d = wd
    val t = LocalNeu.current
    val r = tc.mono()
    val shown = r?.takeIf { it.age < 3f }
    val live = r?.live == true
    val inTune = shown != null && TunerController.inTune(shown.cents)
    val ink = if (inTune && live) TuneGreen else t.ink
    val alpha = if (live) 1f else 0.4f
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val w = maxWidth
        val h = maxHeight
        val flat = h < 340.dp // telefono: nota a sinistra e scala a destra, altrimenti una sotto l'altra
        val note: @Composable (Int, Modifier) -> Unit = { size, m ->
            NoteReadout(
                shown?.let { noteName(it.midi) } ?: "—", shown?.let { noteOctave(it.midi) }, size = size, octaveSize = size * 3 / 10, octaveLift = (size * 0.22f).dp,
                color = ink, alpha = alpha, octaveAlpha = alpha * 0.7f, modifier = m,
            )
        }
        val scale: @Composable (Modifier) -> Unit = { m ->
            Column(m, verticalArrangement = Arrangement.spacedBy(d.of(10.dp, 16.dp, 12.dp))) {
                // scarto in uno spazio fisso, con le cifre allineate a destra: i numeri non ballano
                Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    WText(
                        shown?.let { T.s(R.string.s_0_cents, centsText(it.cents)) } ?: "—", d.of(26f, 34f, 28f), weight = FontWeight.Bold, color = ink.copy(alpha = alpha),
                        align = TextAlign.End, reserve = centsWithUnitReserve(),
                    )
                    WLabel(tuneWord(shown?.cents), size = d.of(17f, 21f, 18f), color = if (inTune && live) TuneGreen else t.ink2, align = TextAlign.End, reserve = tuneWords())
                }
                CentsMeter(shown?.cents, live, height = d.of(84.dp, 100.dp, 90.dp))
                Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    WMeta(T.s(R.string.flat))
                    WMeta(shown?.let { "%.2f Hz".format(it.freq).replace('.', ',') } ?: "", align = TextAlign.End, reserve = listOf("0000,00 Hz"))
                    WMeta(T.s(R.string.sharp))
                }
            }
        }
        if (tc.strobe) StrobeWheel(r, minOf(w, h) - 16.dp)
        else if (flat) Row(Modifier.fillMaxSize().padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            note(140, Modifier.weight(1f))
            scale(Modifier.weight(1.5f))
        }
        else Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(d.of(12.dp, 30.dp, 18.dp))) {
            note(d.of(110, 160, 120), Modifier)
            scale(Modifier.fillMaxWidth())
        }
    }
}

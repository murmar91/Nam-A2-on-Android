package org.nama2.android.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.nama2.android.R
import org.nama2.android.T
import org.nama2.android.loop.LoopStation
import kotlin.math.roundToInt

/*
 * Loop station in orizzontale (§7z56). Telefono: l'anello a sinistra e, a destra, i comandi oppure gli switch o le
 * impostazioni (dai pulsanti della targa). Tablet: tutto insieme, su tre colonne.
 */

@Composable
internal fun WideLoop(host: PlayerHost, onPresets: () -> Unit) {
    val d = wd
    val ls = host.loopStation
    val roomy = !d.phone && !d.small
    // a destra sul telefono: 0 = comandi, 1 = switch, 2 = impostazioni
    var side by rememberSaveable { mutableIntStateOf(0) }
    BackHandler { if (side != 0 && !roomy) side = 0 else ls.exit() }
    val plate: @Composable RowScope.() -> Unit = {
        if (roomy) PlateMain(host, onPresets)
        else {
            PlatePower(host)
            if (!(d.phone && host.easy)) PlateTuner(host)
            PlateSignals(host)
            PlateTitle(T.s(R.string.loop_station), "")
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                PlateText(T.s(R.string.loop_switches), { side = if (side == 1) 0 else 1 }, selected = side == 1)
                PlateText(T.s(R.string.loop_settings), { side = if (side == 2) 0 else 2 }, selected = side == 2)
                PlateGlyph(NavKind.CLOSE, T.s(R.string.loop_exit), { ls.exit() }, icon = 20.dp)
            }
            if (!d.phone) PlateCpu(host)
        }
    }
    WidePage(host, plate) {
        if (roomy) Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Column(
                Modifier.width(452.dp).fillMaxHeight().wPanel().padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.SpaceBetween, horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Column(Modifier.weight(1f)) {
                        WSection(T.s(R.string.loop_station), size = 32f)
                        WMeta(T.s(R.string.loop_station_gestures), size = 15f, maxLines = 2)
                    }
                    WRound(NavKind.CLOSE, T.s(R.string.loop_exit), { ls.exit() }, size = 48.dp)
                }
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
                    LoopDial(ls, minOf(maxWidth, maxHeight, 380.dp))
                }
                LoopKeysBlock(ls, 78.dp, 50.dp, 14.dp)
            }
            Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(13.dp)) {
                Column(Modifier.weight(1f).fillMaxWidth().wPanel()) {
                    WCard(T.s(R.string.loop_switches), Modifier.padding(start = 16.dp, top = 14.dp))
                    WScroll(Modifier.weight(1f).fillMaxWidth(), gap = 8.dp, padding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 16.dp)) { LoopKeyRows(host, ls) }
                }
                SaveLoop(ls, 58.dp)
            }
            Column(Modifier.width(352.dp).fillMaxHeight().wPanel()) {
                WCard(T.s(R.string.loop_settings), Modifier.padding(start = 18.dp, top = 14.dp))
                WScroll(Modifier.weight(1f).fillMaxWidth(), gap = 18.dp, padding = PaddingValues(start = 18.dp, end = 18.dp, top = 14.dp, bottom = 16.dp)) { LoopSettingRows(host, ls) }
            }
        }
        else BoxWithConstraints(Modifier.fillMaxSize()) {
            val left = minOf(maxHeight, maxWidth * 0.45f)
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(d.gap)) {
                Box(Modifier.width(left).fillMaxHeight().wPanel(), contentAlignment = Alignment.Center) { LoopDial(ls, left - 20.dp) }
                Column(Modifier.weight(1f).fillMaxHeight().wPanel()) {
                    if (side == 0) Column(
                        Modifier.fillMaxSize().padding(start = 13.dp, end = 13.dp, top = 11.dp, bottom = 12.dp), verticalArrangement = Arrangement.SpaceBetween,
                    ) {
                        WMeta(T.s(R.string.loop_station_gestures), Modifier.fillMaxWidth(), size = d.of(13.5f, 15f), align = TextAlign.Center)
                        LoopKeysBlock(ls, d.of(72.dp, 84.dp), d.of(44.dp, 52.dp), d.of(12.dp, 22.dp))
                        SaveLoop(ls, d.of(44.dp, 52.dp))
                    } else key(side) {
                        WScroll(
                            Modifier.fillMaxSize(), gap = d.of(if (side == 1) 6.dp else 11.dp, 12.dp),
                            padding = PaddingValues(horizontal = d.of(if (side == 1) 11.dp else 14.dp, 16.dp), vertical = d.of(9.dp, 13.dp)),
                        ) { if (side == 1) LoopKeyRows(host, ls) else LoopSettingRows(host, ls) }
                    }
                }
            }
        }
    }
}

/** L'anello con dentro stato, tempo, battute e battiti; [size] = il suo diametro. */
@Composable
private fun LoopDial(ls: LoopStation, size: Dp) {
    val color = loopStateColor(ls)
    val k = size.value / 268f // le scritte seguono l'anello
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        LoopRing(ls, color, Modifier.fillMaxSize())
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            val counting = ls.state == LoopStation.COUNT_IN
            val label = loopStateLabel(ls)
            val big = if (counting) 72f * k else fitText(label.uppercase(), size * 0.7f, 46f * k, 18f * k, FontWeight.ExtraBold, NeuFonts.sans, 0f)
            WText(if (counting) label else label.uppercase(), big, weight = FontWeight.ExtraBold, color = color, line = big * 1.06f, align = TextAlign.Center)
            WText(loopTimeText(ls), 20f * k, weight = FontWeight.SemiBold, align = TextAlign.Center, reserve = listOf("0:00,0 / 0:00,0"))
            // battute e tempo su una riga, layer e chiusura del giro sull'altra
            val details = loopDetails(ls)
            val size2 = 15f * k
            WText(details.take(2).joinToString(" · "), size2, color = LocalNeu.current.ink2, line = size2 * 1.33f, align = TextAlign.Center)
            WText(details.drop(2).joinToString(" · "), size2, color = LocalNeu.current.ink2, line = size2 * 1.33f, align = TextAlign.Center)
            Box(Modifier.padding(top = 5.dp).height(22.dp * k), contentAlignment = Alignment.Center) {
                if (ls.loopMeter > 0 && ls.beat >= 0) BeatDots(ls.loopMeter, ls.beat, color, 12.dp * k)
            }
        }
    }
}

/** REC/PLAY e STOP grandi, Annulla e Cancella, volume. */
@Composable
private fun LoopKeysBlock(ls: LoopStation, big: Dp, small: Dp, gap: Dp) {
    val d = wd
    val t = LocalNeu.current
    val space = d.of(9.dp, 12.dp)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(gap)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(space), verticalAlignment = Alignment.CenterVertically) {
            // rosso quando la pressione registra
            val records = ls.state == LoopStation.EMPTY || (ls.state == LoopStation.PLAY && ls.recording == 0)
            val label = recPlayLabel(ls)
            WPill({ ls.recPlay() }, Modifier.weight(1f), big, description = label, gap = 12.dp) {
                if (records) Box(Modifier.size(19.dp).background(RecRed, CircleShape))
                WText(label.uppercase(), d.of(25f, 26f), weight = FontWeight.ExtraBold, color = if (records) mix(RecRed, Color.White, if (t.skin.dark) 0.3f else 0f) else t.primary)
            }
            WRound(
                NavKind.STOP, T.s(R.string.loop_btn_stop), { ls.stop() }, size = big, icon = big * 0.47f, color = RecRed,
                enabled = ls.state != LoopStation.EMPTY && ls.state != LoopStation.STOPPED,
            )
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(space)) {
            val words = listOf(T.s(R.string.loop_undo), T.s(R.string.loop_redo))
            WBtn(
                if (ls.recording == 0 && ls.undo == 2) words[1] else words[0], { ls.undoLast() }, Modifier.weight(1f), enabled = ls.recording != 0 || ls.undo != 0,
                height = small, size = d.of(16f, 17f), reserve = words,
            )
            HoldButton(T.s(R.string.loop_clear), T.s(R.string.loop_clear_hint), Modifier.weight(1f), enabled = ls.state != LoopStation.EMPTY, height = small) { ls.clear() }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(d.of(12.dp, 14.dp))) {
            WLabel(T.s(R.string.loop_volume), size = d.of(15f, 17f))
            val text = "${(ls.level * 100).roundToInt()}%"
            NeuSlider(
                fraction = ls.level / LoopStation.LEVEL_MAX, onPreview = { ls.chooseLevel(it * LoopStation.LEVEL_MAX, false) },
                onCommit = { ls.chooseLevel(it * LoopStation.LEVEL_MAX, true) }, modifier = Modifier.weight(1f), description = T.s(R.string.loop_volume), valueText = text,
            )
            WText(text, d.of(16f, 17f), weight = FontWeight.SemiBold, align = TextAlign.End, reserve = listOf("150%"))
        }
        if (ls.flags and LoopStation.FLAG_OVERDUB_WAITING != 0) WMeta(T.s(R.string.loop_overdub_waiting))
    }
}

/** Salva il loop come sessione di Studio, come si sente (senza il clic, che non è nel loop). */
@Composable
private fun SaveLoop(ls: LoopStation, height: Dp) {
    val words = listOf(T.s(R.string.loop_saving), T.s(R.string.loop_save_session))
    WBtn(
        if (ls.saving) words[0] else words[1], { ls.saveAsSession() }, Modifier.fillMaxWidth(), primary = true, enabled = canSaveLoop(ls), height = height,
        size = wd.of(16f, 18f, 17f), reserve = words,
    )
}

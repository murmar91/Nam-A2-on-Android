package org.nama2.android.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import org.nama2.android.rig.PresetKind

/*
 * L'app in orizzontale (§7z56): quale pagina si vede. Le regole sono quelle del verticale (Pad, accordatore e loop station
 * stanno sopra le altre); in più i preset, che sul telefono prendono tutto lo schermo e sul tablet il corpo della pagina.
 */

@Composable
internal fun WideApp(
    host: PlayerHost, entries: List<NavEntry>, tab: Int, onTab: (Int) -> Unit, fx: Int, onFx: (Int) -> Unit, slot: Int, onSlot: (Int) -> Unit,
) = WideRoot {
    val state = remember { WideState() }
    // cambiando pagina o modalità gli elenchi dei preset si chiudono; anche toccando la voce della pagina in cui si è
    LaunchedEffect(tab, host.easy) { state.close() }
    val nav = entries.map { e -> NavEntry(e.kind, e.label, e.selected) { state.close(); e.onClick() } }
    CompositionLocalProvider(LocalWideState provides state) {
        WideWindow(nav) { WidePages(host, state, tab, onTab, fx, onFx, slot, onSlot) }
    }
}

@Composable
private fun WidePages(
    host: PlayerHost, state: WideState, tab: Int, onTab: (Int) -> Unit, fx: Int, onFx: (Int) -> Unit, slot: Int, onSlot: (Int) -> Unit,
) {
    val d = wd
    val presets = { state.presets = true }
    val openFx: (Int) -> Unit = { onFx(it); if (d.phone) onTab(Tab.FX) }
    val openAmp: (Int) -> Unit = { onSlot(it); onTab(Tab.AMP) }
    val list = state.fx
    when {
        d.phone && (state.presets || list != null) -> {
            BackHandler { state.close() }
            WidePage(host, null, nav = false) {
                if (state.presets || list == null) PresetPage(host, PresetKind.GLOBAL, -1, 2, { state.presets = false })
                else PresetPage(list.host, PresetKind.EFFECT, list.block, 2, { state.fx = null })
            }
        }
        // il Pad suona fuori dalla Board: la sua pagina si apre dal ❄ della targa
        host.padOpen -> {
            val close = { host.padOpen = false }
            BackHandler(onBack = close)
            WidePage(host, { DonePlate(host, "Pad", presetNow(host).name, close) }) { PedalPanel(host, FxId.PAD, Modifier.fillMaxSize()) }
        }
        host.tunerOpen -> WideTuner(host, presets)
        host.loopStation.isOpen -> WideLoop(host, presets)
        tab == Tab.STUDIO -> WideStudio(host, presets)
        tab == Tab.AUDIO -> WideSettings(host, presets)
        host.easy -> when (tab) {
            Tab.SCENE -> WideLive(host, LivePage.SCENE, presets)
            Tab.PERFORMANCE -> WidePerformance(host, presets)
            else -> WideLive(host, LivePage.RIG, presets)
        }
        tab == Tab.AMP -> WideAmp(host, slot, onSlot, presets)
        !d.phone -> WideBoardTablet(host, fx, openFx, openAmp, presets)
        tab == Tab.FX -> WidePedalPhone(host, fx, openFx, openAmp, { onTab(Tab.RIG) }, presets)
        else -> WideBoardPhone(host, openFx, openAmp, presets)
    }
}

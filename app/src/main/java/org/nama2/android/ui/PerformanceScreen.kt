package org.nama2.android.ui

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import org.nama2.android.Block
import org.nama2.android.Param
import org.nama2.android.R
import org.nama2.android.T
import org.nama2.android.midi.MidiActionKind
import org.nama2.android.midi.MidiMapper
import org.nama2.android.midi.MidiMapping
import org.nama2.android.midi.PedalKey
import org.nama2.android.midi.PedalScan
import org.nama2.android.midi.PerfGesture
import org.nama2.android.midi.PerfResult
import org.nama2.android.midi.PerformanceSetup
import org.nama2.android.rig.Blocks
import org.nama2.android.rig.HoldMode
import org.nama2.android.rig.PresetKind
import org.nama2.android.rig.SceneSet
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Vista Performance (2/12): la pedaliera sullo schermo. Un riquadro per tasto con quello che fa adesso (breve in grande, lunga,
 * molto lunga o «tenuto premuto» sotto), acceso come un LED; in alto scena, preset e modalità; le barre del tasto della modalità
 * e della molto lunga; il tap tempo a tasto. Con la pagina aperta (anche con l'accordatore aperto da qui) i tasti fanno solo
 * quello che si vede: un tasto non configurato non fa niente. «Modifica»: tocco sul riquadro = che cosa fa; modalità; tasto
 * della modalità; molto lunga; pedale d'espressione; configurazione.
 *
 * La configurazione ([PlayerHost.perf]) e le scene non sono stato di Compose: ogni composable che le legge legge anche
 * [PlayerHost.perfVersion] (e [PlayerHost.scenesVersion]). Con lo «strong skipping» del compilatore Compose un figlio con gli
 * stessi parametri (lo stesso host) non si ricompone quando cambia solo il genitore: leggerle solo in cima lasciava le
 * impostazioni ferme fino all'uscita da «Modifica» (5/12).
 */
@Composable
fun PerformanceScreen(host: PlayerHost, landscape: Boolean, modifier: Modifier = Modifier) {
    host.perfVersion // ricompone a ogni modifica della configurazione
    val scan = host.midi.pedalScan
    when {
        scan != null -> PedalScanPanel(host, scan, modifier)
        !host.perf.configured -> PerfIntro(host, modifier)
        else -> PerfBoard(host, landscape, modifier)
    }
}

/** Prima volta: che cos'è e il pulsante per configurare la pedaliera. */
@Composable
private fun PerfIntro(host: PlayerHost, modifier: Modifier) {
    val t = LocalNeu.current
    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 6.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        NeuPageTitle("Performance")
        NeuText(T.s(R.string.perf_intro), size = 14, alpha = 0.85f)
        if (host.midi.active.isEmpty()) NeuText(T.s(R.string.perf_connect_first), size = 13, weight = FontWeight.SemiBold, color = t.primary)
        NeuButton(T.s(R.string.perf_configure), { host.midi.startPedalScan() }, Modifier.fillMaxWidth(), primary = true)
    }
}

/** Configurazione: si premono i tasti uno alla volta; l'elenco cresce a ogni tasto nuovo. */
@Composable
private fun PedalScanPanel(host: PlayerHost, scan: PedalScan, modifier: Modifier) {
    val t = LocalNeu.current
    val midi = host.midi
    midi.pedalScanVersion // ricompone a ogni messaggio della pedaliera
    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 6.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        NeuPageTitle(T.s(R.string.perf_scan_title), size = 32, maxLines = 2)
        NeuText(T.s(R.string.perf_scan_hint), size = 14, alpha = 0.85f)
        if (scan.keys.isEmpty()) NeuText(T.s(R.string.perf_scan_waiting), size = 13, alpha = 0.7f)
        scan.keys.forEachIndexed { i, f ->
            val shape = RoundedCornerShape(14.dp)
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(if (i == scan.last) t.primary.copy(alpha = 0.18f) else t.surfaceVar, shape)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                NeuText(PedalKey.letter(i), size = 22, weight = FontWeight.Bold, color = t.primary)
                Column(Modifier.weight(1f)) {
                    NeuText(f.trigger.label(), size = 14, weight = FontWeight.SemiBold, maxLines = 1)
                    NeuText(
                        if (f.release) T.s(R.string.perf_key_momentary) else T.s(R.string.perf_key_no_release),
                        size = 12, alpha = 0.7f, maxLines = 2,
                    )
                }
            }
        }
        scan.expression?.let { NeuText(T.s(R.string.perf_expression_found_0, it.label()), size = 14, weight = FontWeight.SemiBold) }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            NeuButton(T.s(R.string.cancel), { midi.stopPedalScan() }, Modifier.weight(1f))
            NeuButton(T.s(R.string.perf_scan_restart), { midi.startPedalScan() }, Modifier.weight(1f))
            NeuButton(
                T.s(R.string.perf_scan_done), {
                    val s = midi.stopPedalScan()
                    if (s != null && s.keys.isNotEmpty()) {
                        host.perf.setProfile(s.result(), s.expression)
                        host.perfChanged()
                    }
                },
                Modifier.weight(1f), enabled = scan.keys.isNotEmpty(), primary = true,
            )
        }
    }
}

/** La pedaliera configurata: riquadri dei tasti, modalità, barra dei 3 s; in «Modifica» le impostazioni. */
@Composable
private fun PerfBoard(host: PlayerHost, landscape: Boolean, modifier: Modifier) {
    val perf = host.perf
    host.scenesVersion // scena attiva e nomi delle scene
    var edit by rememberSaveable { mutableStateOf(false) }
    var editingKey by remember { mutableIntStateOf(-1) }
    var naming by remember { mutableIntStateOf(-1) }
    var choosingExpression by remember { mutableStateOf(false) }
    var flash by remember { mutableStateOf<String?>(null) }
    // cambio di modalità col piede: il nome della nuova in grande per un attimo
    LaunchedEffect(host.perfModeSwitches) {
        if (host.perfModeSwitches > 0) {
            flash = perf.modeName(perf.current)
            delay(MODE_FLASH_MS)
            flash = null
        }
    }
    Box(modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            PerfHeader(host, edit) { edit = it }
            ModeRow(host, edit) { i -> naming = i }
            HoldBar(host)
            KeyGrid(host, landscape, edit) { editingKey = it }
            if (edit) NeuText(
                T.s(R.string.perf_touch_to_edit),
                Modifier.fillMaxWidth().padding(horizontal = 6.dp), size = 12, alpha = 0.7f, textAlign = TextAlign.Center, maxLines = 3,
            )
            if (edit) PerfSettings(host) { choosingExpression = true }
        }
        TapBanner(host, Modifier.align(Alignment.TopCenter))
        flash?.let { ModeFlash(it, Modifier.align(Alignment.Center)) }
    }
    if (editingKey >= 0) KeyEditorDialog(host, editingKey) { editingKey = -1 }
    if (naming >= 0) ModeDialog(host, naming) { naming = -1 }
    if (choosingExpression) ExpressionDialog(host) { choosingExpression = false }
}

/** Scena e preset di adesso, e «Modifica». */
@Composable
private fun PerfHeader(host: PlayerHost, edit: Boolean, onEdit: (Boolean) -> Unit) {
    host.scenesVersion // scena cambiata dal piede o dallo schermo
    val sc = host.scenes
    val scene = sc.activeScene()?.let { sceneTitle(it, sc.active) } ?: ""
    val preset = host.presets(PresetKind.GLOBAL).firstOrNull { it.id == host.activeGlobalId }?.name ?: "—"
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            NeuName(scene, size = 26)
            NeuMeta(preset)
        }
        NeuChip(T.s(R.string.perf_edit), edit, { onEdit(!edit) })
    }
}

/** Modalità: tocco = sceglie; in «Modifica» tocco su quella attiva = nome ed elimina, + = nuova. */
@Composable
private fun ModeRow(host: PlayerHost, edit: Boolean, onName: (Int) -> Unit) {
    host.perfVersion
    val perf = host.perf
    if (perf.modes.size <= 1 && !edit) return
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 2.dp, horizontal = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        perf.modes.indices.forEach { i ->
            NeuChip(perf.modeName(i), i == perf.current, {
                if (edit && i == perf.current) onName(i)
                else { perf.selectMode(i); host.perfChanged() }
            })
        }
        if (edit && perf.modes.size < PerformanceSetup.MAX_MODES) NeuChip("+", false, {
            perf.addMode()
            host.perfChanged()
        })
    }
}

/**
 * Barra del tasto tenuto premuto: il tasto della modalità (fino al cambio) o un tasto con la molto lunga (dalla soglia della
 * lunga fino alla molto lunga; se il tasto ha anche la lunga dice che cosa fa se lo rilasci adesso). Se c'è un tasto della
 * modalità o una molto lunga, in qualunque modalità, la riga c'è sempre, invisibile finché non serve: tenendo un tasto o
 * cambiando modalità i riquadri non scendono (§7z26). La molto lunga si mostra solo dopo la soglia della lunga: un tocco non
 * fa lampeggiare niente.
 */
@Composable
private fun HoldBar(host: PlayerHost) {
    host.perfVersion
    val perf = host.perf
    val midi = host.midi
    val modeStart = midi.modeHoldStart
    val vlHold = midi.veryLongHold
    val modeKeyOn = perf.modeKey >= 0 && perf.modes.size > 1
    val anyVeryLong = perf.modes.any { m -> m.mappings.any { it.veryLong } }
    if (modeStart == null && vlHold == null && !modeKeyOn && !anyVeryLong) return
    val t = LocalNeu.current
    val holdMs = midi.holdMs
    val vlKey = vlHold?.let { held -> perf.keys.indexOfFirst { it.trigger == held.first } } ?: -1
    val vlFun = if (vlKey >= 0) perf.functions(vlKey) else null
    val vl = vlFun?.veryLong
    val vlLong = vlFun?.long
    val start = modeStart ?: vlHold?.second?.takeIf { vl != null }
    val from = if (modeStart != null) 0L else holdMs
    val total = if (modeStart != null) perf.modeHoldMs else MidiMapper.veryLongAt(holdMs, perf.veryLongMs)
    var progress by remember(start) { mutableFloatStateOf(-1f) } // -1 = da non mostrare (ancora)
    LaunchedEffect(start) {
        if (start == null) return@LaunchedEffect
        while (true) {
            val elapsed = SystemClock.uptimeMillis() - start
            progress = if (elapsed < from) -1f else ((elapsed - from).toFloat() / (total - from).coerceAtLeast(1L)).coerceIn(0f, 1f)
            if (progress >= 1f) break
            delay(16)
        }
    }
    val text = when {
        modeStart != null -> T.s(R.string.perf_hold_for_mode_0, perf.modeName(if (perf.modes.isEmpty()) 0 else (perf.current + 1) % perf.modes.size))
        vl != null && vlLong != null -> T.s(R.string.perf_release_or_hold_0_1, perfActionLabel(host, vlLong), perfActionLabel(host, vl))
        vl != null -> T.s(R.string.perf_hold_for_mode_0, perfActionLabel(host, vl))
        else -> T.s(R.string.perf_hold_for_mode_0, "") // invisibile: tiene solo l'altezza della riga
    }
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 4.dp).shownIf(start != null && progress >= 0f),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        NeuText(text, size = 13, weight = FontWeight.SemiBold, color = t.primary, maxLines = 1)
        Box(Modifier.fillMaxWidth().height(10.dp).background(t.surfaceVar, RoundedCornerShape(5.dp))) {
            Box(Modifier.fillMaxWidth(progress.coerceAtLeast(0f)).fillMaxHeight().background(t.primary, RoundedCornerShape(5.dp)))
        }
    }
}

/**
 * Tap tempo a tasto acceso: quale tasto batte il tempo, i BPM del delay, «Esci». In sovrimpressione sopra l'intestazione (che
 * intanto non cambia: i tasti battono il tempo e basta), così i riquadri dei tasti non si spostano (§7z26).
 */
@Composable
private fun TapBanner(host: PlayerHost, modifier: Modifier) {
    val tk = host.midi.perfTapKey ?: return
    host.perfVersion
    val t = LocalNeu.current
    val shape = RoundedCornerShape(16.dp)
    val i = host.perf.keys.indexOfFirst { it.trigger == tk }
    val bpm = host.params.getOrNull(Param.DELAY_BPM)?.roundToInt() ?: 0
    Row(
        modifier
            .fillMaxWidth()
            .background(t.bg, shape) // opaco: copre l'intestazione
            .background(t.primary.copy(alpha = 0.18f), shape)
            .border(2.dp, t.primary, shape)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(Modifier.weight(1f)) {
            NeuCardTitle(T.s(R.string.perf_tap_title_0, if (bpm > 0) bpm.toString() else "—"), maxLines = 1)
            NeuText(T.s(R.string.perf_tap_hint_0, if (i >= 0) PedalKey.letter(i) else tk.label()), size = 12, alpha = 0.8f, maxLines = 2)
        }
        NeuButton(T.s(R.string.perf_tap_exit), { host.midi.endTapMode() }, primary = true)
    }
}

/** I riquadri dei tasti, come sulla pedaliera: in verticale due per riga, in orizzontale fino a quattro. */
@Composable
private fun KeyGrid(host: PlayerHost, landscape: Boolean, edit: Boolean, onEditKey: (Int) -> Unit) {
    host.perfVersion
    val n = host.perf.keys.size
    val cols = if (landscape) min(n, if (n <= 4) 4 else (n + 1) / 2).coerceAtLeast(1) else if (n <= 1) 1 else 2
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        (0 until n).chunked(cols).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEach { i ->
                    KeyTile(host, i, edit, Modifier.weight(1f).aspectRatio(if (landscape) 1.3f else 1.05f)) { onEditKey(i) }
                }
                repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/**
 * Un tasto: lettera, breve in grande, lunga, molto lunga o «tenuto» sotto; acceso se la sua azione è attiva (pedale acceso,
 * scena in uso, accordatore aperto…), bordo quando il tasto è premuto. Tocco = la breve, tocco lungo = la lunga, tenuto =
 * «tenuto premuto»; su un tasto con la molto lunga conta quanto si tiene il dito, come col piede. Con il tap tempo a tasto il
 * riquadro del tasto batte il tempo e gli altri lo chiudono. In «Modifica» il tocco apre le impostazioni del tasto.
 */
@Composable
private fun KeyTile(host: PlayerHost, index: Int, edit: Boolean, modifier: Modifier, onEdit: () -> Unit) {
    host.perfVersion; host.scenesVersion // senza queste letture il riquadro resterebbe com'era (vedi PerformanceScreen)
    val t = LocalNeu.current
    val perf = host.perf
    val midi = host.midi
    val key = perf.keys.getOrNull(index) ?: return
    val f = perf.functions(index)
    val own = f.own
    val long = f.long
    val veryLong = f.veryLong
    val main = own ?: f.short
    val tapping = midi.perfTapKey
    val isTapKey = tapping == key.trigger
    val lit = isTapKey || isLit(host, main)
    val pressed = key.trigger in midi.perfDown
    val isModeKey = perf.modeKey == index && perf.modes.size > 1
    val shape = RoundedCornerShape(22.dp)
    val mainText = when {
        isTapKey -> T.s(R.string.perf_tap_here)
        main != null -> perfActionLabel(host, main)
        else -> T.s(R.string.perf_none)
    }
    val second = when {
        own != null && own.action.momentary -> T.s(R.string.perf_while_held)
        long != null -> T.s(R.string.perf_long_0, perfActionLabel(host, long))
        else -> null
    }
    val third = veryLong?.let { T.s(R.string.perf_very_long_0, perfActionLabel(host, it)) }
    // con tutte e due le righe piccole una riga ciascuna, se no il riquadro in orizzontale non basta
    val smallLines = if (second != null && third != null) 1 else 2
    Box(
        modifier
            .alpha(if (tapping != null && !isTapKey) 0.55f else 1f)
            .then(
                if (lit) Modifier.background(t.primary.copy(alpha = 0.22f), shape).border(2.dp, t.primary, shape)
                else Modifier.neuSurface(22.dp, pad = true, border = true)
            )
            .then(if (pressed) Modifier.border(4.dp, t.ink, shape) else Modifier)
            .clip(shape)
            .pointerInput(index, edit) {
                // il gesto l'ha già fatto onPress (tap tempo a tasto, «tenuto premuto», tasto con la molto lunga)
                var byPress = false
                detectTapGestures(
                    onPress = {
                        byPress = false
                        if (edit) return@detectTapGestures
                        val trig = perf.keys.getOrNull(index)?.trigger ?: return@detectTapGestures
                        if (midi.perfTapKey != null) {
                            byPress = true
                            midi.touchTapMode(trig) // subito, alla pressione: il tempo lo dà il dito
                            return@detectTapGestures
                        }
                        val fx = perf.functions(index)
                        val ownNow = fx.own
                        val vl = fx.veryLong
                        if (ownNow != null) {
                            // «tenuto premuto» anche col dito: acceso finché si tiene il riquadro
                            byPress = true
                            midi.touchOwn(ownNow, true)
                            tryAwaitRelease()
                            midi.touchOwn(ownNow, false)
                        } else if (vl != null) {
                            // breve, lunga e molto lunga secondo quanto si tiene il dito, con le soglie dei tasti
                            byPress = true
                            val startMs = SystemClock.uptimeMillis()
                            val released = withTimeoutOrNull(MidiMapper.veryLongAt(midi.holdMs, perf.veryLongMs)) { tryAwaitRelease() }
                            if (released == null) {
                                midi.performTouch(vl)
                                tryAwaitRelease()
                            } else if (released) {
                                val heldMs = SystemClock.uptimeMillis() - startMs
                                (if (heldMs >= midi.holdMs) fx.long else fx.short)?.let { midi.performTouch(it) }
                            }
                        }
                    },
                    onTap = {
                        when {
                            edit -> onEdit()
                            byPress || midi.perfTapKey != null || perf.functions(index).veryLong != null -> {}
                            else -> perf.functions(index).short?.let { midi.performTouch(it) }
                        }
                    },
                    onLongPress = {
                        when {
                            edit -> onEdit()
                            byPress || midi.perfTapKey != null || perf.functions(index).veryLong != null -> {}
                            else -> perf.functions(index).long?.let { midi.performTouch(it) }
                        }
                    },
                )
            }
            .semantics {
                contentDescription = T.s(R.string.perf_key_0, PedalKey.letter(index)) + ": " + mainText +
                    (second?.let { ", $it" } ?: "") + (third?.let { ", $it" } ?: "")
                stateDescription = if (lit) T.s(R.string.active) else ""
                onClick {
                    when {
                        edit -> onEdit()
                        midi.perfTapKey != null -> midi.touchTapMode(key.trigger)
                        else -> perf.functions(index).short?.let { midi.performTouch(it) }
                    }
                    true
                }
            }
            .padding(12.dp),
    ) {
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                NeuText(PedalKey.letter(index), size = 15, weight = FontWeight.Bold, alpha = 0.75f)
                Spacer(Modifier.weight(1f))
                Led(lit, size = 12.dp)
            }
            NeuText(
                mainText, size = 20, weight = FontWeight.Bold, maxLines = 2,
                color = if (main == null && !isTapKey) t.ink.copy(alpha = 0.45f) else t.ink,
            )
            Column {
                if (second != null) NeuText(second, size = 12, alpha = 0.75f, maxLines = smallLines)
                if (third != null) NeuText(third, size = 12, alpha = 0.75f, maxLines = smallLines)
                if (isModeKey) NeuText(T.s(R.string.perf_mode_key_hint_0, secs(perf.modeHoldMs)), size = 11, alpha = 0.6f, maxLines = 2)
            }
        }
    }
}

/** L'azione è «accesa» adesso: pedale acceso, scena in uso, accordatore aperto, hold del delay, Leslie veloce. */
private fun isLit(host: PlayerHost, m: MidiMapping?): Boolean {
    if (m == null) return false
    return when (m.action) {
        MidiActionKind.TOGGLE_BLOCK, MidiActionKind.BLOCK_HOLD ->
            m.target in 0 until Block.ALL && host.params[Blocks.def(m.target).onParam] > 0.5f
        MidiActionKind.SELECT_SLOT -> host.scenes.active == m.target
        MidiActionKind.TUNER -> host.tunerOpen
        // split (7z31): il bersaglio può essere il secondo esemplare
        MidiActionKind.DELAY_HOLD -> if (m.target == Block.secondOf(Block.DELAY)) host.delayHold2 else host.delayHold
        MidiActionKind.ROTARY_SPEED, MidiActionKind.ROTARY_HOLD ->
            host.params[Param.fx(Param.ROTARY_SPEED, if (m.target == Block.secondOf(Block.ROTARY)) 1 else 0)].roundToInt() == 2
        MidiActionKind.PAD_FREEZE -> padSounding(if (m.target == Block.secondOf(Block.PAD)) InstanceHost(host, 1) else host)
        // loop station: LOOP acceso con la pagina aperta; il looper a 1 switch (§7z47) mentre registra o suona
        MidiActionKind.LOOP_STATION -> host.loopStation.isOpen
        MidiActionKind.LOOP_ONE -> host.loopStation.state.let {
            it == org.nama2.android.loop.LoopStation.COUNT_IN || it == org.nama2.android.loop.LoopStation.REC || it == org.nama2.android.loop.LoopStation.PLAY
        }
        else -> false
    }
}

/** Nome breve di un'azione, per i riquadri e le scelte. */
internal fun perfActionLabel(host: PlayerHost, m: MidiMapping): String = perfActionLabelBase(host, m) +
    // azioni con stato del secondo esemplare (split, 7z31): «… 2»
    if (m.action != MidiActionKind.TOGGLE_BLOCK && m.action != MidiActionKind.BLOCK_HOLD && m.target in Block.B2_BASE until Block.ALL) Blocks.suffix(m.target, host.topology) else ""

private fun perfActionLabelBase(host: PlayerHost, m: MidiMapping): String = when (m.action) {
    MidiActionKind.SELECT_SLOT -> host.scenes.scenes.getOrNull(m.target)?.let { sceneTitle(it, m.target) } ?: T.s(R.string.scene_0, m.target + 1)
    MidiActionKind.TOGGLE_BLOCK -> if (m.target in 0 until Block.ALL) Blocks.shownName(m.target, host.topology) else "?"
    MidiActionKind.BLOCK_HOLD -> if (m.target in 0 until Block.ALL) Blocks.shownName(m.target, host.topology) else "?"
    MidiActionKind.SCENE_NEXT -> T.s(R.string.perf_scene_plus)
    MidiActionKind.SCENE_PREV -> T.s(R.string.perf_scene_minus)
    MidiActionKind.PRESET_NEXT -> T.s(R.string.perf_preset_plus)
    MidiActionKind.PRESET_PREV -> T.s(R.string.perf_preset_minus)
    MidiActionKind.ROTARY_HOLD -> T.s(R.string.perf_leslie_fast)
    MidiActionKind.DELAY_HOLD -> T.s(R.string.perf_dly_hold_0, holdModeShort(m.holdMode))
    MidiActionKind.LOOP_STATION -> "LOOP"
    MidiActionKind.LOOP_ONE -> "LOOPER"
    else -> m.action.label
}

private fun holdModeShort(h: HoldMode): String = when (h) {
    HoldMode.AUTO -> T.s(R.string.perf_hold_auto)
    HoldMode.MOMENT -> T.s(R.string.perf_hold_moment)
    HoldMode.LATCH -> T.s(R.string.perf_hold_latch)
}

/** Il nome della modalità nuova, in grande, dopo il cambio col piede. */
@Composable
private fun ModeFlash(name: String, modifier: Modifier) {
    val t = LocalNeu.current
    Box(
        modifier
            .background(t.primary, RoundedCornerShape(26.dp))
            .padding(horizontal = 32.dp, vertical = 22.dp),
        contentAlignment = Alignment.Center,
    ) {
        NeuName(name, size = 36, color = t.onPrimary, maxLines = 2, textAlign = TextAlign.Center)
    }
}

/**
 * «Modifica»: tasto della modalità e quanto tenerlo, dopo quanto la molto lunga, pedale d'espressione, configurazione della
 * pedaliera.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PerfSettings(host: PlayerHost, onExpression: () -> Unit) {
    host.perfVersion // il tasto o il tempo scelti si vedono subito (prima solo uscendo e rientrando in «Modifica»)
    val perf = host.perf
    var confirmForget by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        NeuSection(T.s(R.string.perf_mode_key))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            NeuChip(T.s(R.string.perf_mode_key_none), perf.modeKey < 0, { perf.setModeKey(-1); host.perfChanged() })
            perf.keys.forEachIndexed { i, k ->
                NeuChip(PedalKey.letter(i), perf.modeKey == i, {
                    val r = perf.setModeKey(i)
                    if (r == PerfResult.OK) host.perfChanged() else host.message = resultText(r)
                }, if (k.release) Modifier else Modifier.alpha(0.4f))
            }
        }
        if (perf.modeKey >= 0) {
            NeuSection(T.s(R.string.perf_mode_hold_time))
            val choices = MidiMapper.MODE_HOLD_CHOICES_MS
            NeuChoiceRow(choices.map { "${secs(it)} s" }, choices.indexOfFirst { it == perf.modeHoldMs }, {
                perf.modeHoldMs = choices[it]
                host.perfChanged()
            })
            if (perf.modes.size <= 1) NeuText(T.s(R.string.perf_one_mode_hint), size = 12, alpha = 0.7f, maxLines = 3)
        }
        // pressione molto lunga, uguale per tutti i tasti (non il tasto della modalità); serve un tasto con il rilascio
        if (perf.keys.any { it.release }) {
            NeuSection(T.s(R.string.perf_very_long_time))
            val vlChoices = MidiMapper.VERY_LONG_CHOICES_MS
            NeuChoiceRow(vlChoices.map { "${secs(it)} s" }, vlChoices.indexOfFirst { it == perf.veryLongMs }, {
                perf.veryLongMs = vlChoices[it]
                host.perfChanged()
            })
            val holdMs = host.midi.holdMs
            val vlAt = MidiMapper.veryLongAt(holdMs, perf.veryLongMs)
            if (vlAt != perf.veryLongMs) NeuText(
                T.s(R.string.perf_very_long_adjusted_0_1, secs(holdMs), secs(vlAt)),
                size = 12, alpha = 0.7f, maxLines = 3,
            )
        }
        NeuSection(T.s(R.string.perf_expression))
        val ex = perf.expression
        if (ex == null) NeuText(T.s(R.string.perf_expression_none), size = 13, alpha = 0.7f, maxLines = 2)
        else NeuButton(
            ex.label() + " → " + (if (perf.expressionTarget >= 0) paramName(perf.expressionTarget) else T.s(R.string.perf_none)),
            onExpression, Modifier.fillMaxWidth(),
        )
        NeuButton(T.s(R.string.perf_reconfigure), { host.midi.startPedalScan() }, Modifier.fillMaxWidth())
        NeuButton(
            if (confirmForget) T.s(R.string.perf_forget_confirm) else T.s(R.string.perf_forget), {
                if (confirmForget) {
                    perf.reset()
                    host.perfChanged()
                    confirmForget = false
                } else confirmForget = true
            },
            Modifier.fillMaxWidth(),
        )
    }
}

private fun resultText(r: PerfResult): String = when (r) {
    PerfResult.NEEDS_RELEASE -> T.s(R.string.perf_needs_release)
    PerfResult.MODE_KEY -> T.s(R.string.perf_mode_key_conflict)
    PerfResult.MODE_KEY_VERY_LONG -> T.s(R.string.perf_mode_key_very_long)
    else -> T.s(R.string.perf_not_possible)
}

/** Secondi per le scelte e le spiegazioni: «1», «1,5» (con la virgola o il punto della lingua del telefono). */
private fun secs(ms: Long): String = if (ms % 1000L == 0L) (ms / 1000L).toString() else "%.1f".format(ms / 1000f)

/**
 * Impostazioni di un tasto nella modalità in uso: Breve, Lunga, Molto lunga, Tasto dedicato; tocco su una riga = scegli
 * l'azione. Sul tasto della modalità la riga della molto lunga dice che lì tenuto a lungo cambia modalità.
 */
@Composable
private fun KeyEditorDialog(host: PlayerHost, key: Int, onDismiss: () -> Unit) {
    host.perfVersion
    val perf = host.perf
    val k = perf.keys.getOrNull(key) ?: return
    var picking by remember(key) { mutableStateOf<PerfGesture?>(null) }
    val g = picking
    if (g != null) {
        ActionPickerDialog(host, key, g) { picking = null }
        return
    }
    val f = perf.functions(key)
    val isModeKey = perf.modeKey == key
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { DialogTitle(T.s(R.string.perf_key_0, PedalKey.letter(key)) + " · " + k.trigger.label()) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                NeuText(perf.modeName(perf.current), size = 13, weight = FontWeight.SemiBold, maxLines = 1)
                NeuText(if (k.release) T.s(R.string.perf_key_momentary) else T.s(R.string.perf_key_no_release), size = 12, alpha = 0.7f, maxLines = 3)
                GestureRow(T.s(R.string.gesture_short), f.short?.let { perfActionLabel(host, it) }, f.own == null) { picking = PerfGesture.SHORT }
                if (k.release) {
                    GestureRow(T.s(R.string.gesture_long), f.long?.let { perfActionLabel(host, it) }, f.own == null) { picking = PerfGesture.LONG }
                    if (isModeKey) {
                        val modeText = if (perf.modes.size > 1) T.s(R.string.perf_mode_key_hint_0, secs(perf.modeHoldMs)) else T.s(R.string.perf_mode_key)
                        GestureRow(T.s(R.string.gesture_very_long), modeText, false) {}
                    } else {
                        GestureRow(T.s(R.string.gesture_very_long), f.veryLong?.let { perfActionLabel(host, it) }, f.own == null) { picking = PerfGesture.VERY_LONG }
                    }
                }
                GestureRow(T.s(R.string.perf_gesture_own), f.own?.let { perfActionLabel(host, it) }, true) { picking = PerfGesture.OWN }
                if (f.own != null) NeuText(T.s(R.string.perf_own_excludes), size = 12, alpha = 0.7f, maxLines = 3)
                if (f.veryLong != null) {
                    val holdMs = host.midi.holdMs
                    NeuText(
                        T.s(R.string.perf_gesture_times_0_1, secs(holdMs), secs(MidiMapper.veryLongAt(holdMs, perf.veryLongMs))),
                        size = 12, alpha = 0.7f, maxLines = 3,
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(T.s(R.string.done)) } },
    )
}

/** Una riga del tasto: gesto e azione scelta; spenta se un «tenuto premuto» la esclude. */
@Composable
private fun GestureRow(label: String, value: String?, enabled: Boolean, onClick: () -> Unit) {
    val t = LocalNeu.current
    val shape = RoundedCornerShape(14.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else 0.4f)
            .background(t.surfaceVar, shape)
            .clip(shape)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        NeuText(label, Modifier.width(110.dp), size = 13, weight = FontWeight.SemiBold, maxLines = 1)
        NeuText(value ?: T.s(R.string.perf_none), Modifier.weight(1f), size = 14, alpha = if (value == null) 0.5f else 1f, maxLines = 2)
    }
}

/** Una scelta d'azione per un tasto. */
private class PerfChoice(val group: String, val label: String, val action: MidiActionKind, val target: Int = -1, val holdMode: HoldMode = HoldMode.AUTO)

/** Le azioni che un tasto può fare con quel gesto (senza rilascio niente lunga e niente momentaneo, l'hold del delay sì). */
private fun perfChoices(host: PlayerHost, gesture: PerfGesture, key: PedalKey): List<PerfChoice> {
    val out = ArrayList<PerfChoice>()
    val pedals = host.topology.blocks.filter { host.isBlockPresent(it) } // secondi esemplari compresi (split)
    val delay2 = Block.secondOf(Block.DELAY)
    val pad2 = Block.secondOf(Block.PAD)
    val rotary2 = Block.secondOf(Block.ROTARY)
    if (gesture == PerfGesture.OWN) {
        if (key.release) {
            val g = T.s(R.string.perf_group_while_held)
            pedals.forEach { b -> out.add(PerfChoice(g, Blocks.shownName(b, host.topology), MidiActionKind.BLOCK_HOLD, b)) }
            out.add(PerfChoice(g, T.s(R.string.perf_leslie_fast), MidiActionKind.ROTARY_HOLD))
            HoldMode.entries.forEach { h -> out.add(PerfChoice("DLY" + Blocks.suffix(Block.DELAY, host.topology) + " hold", holdModeShort(h), MidiActionKind.DELAY_HOLD, -1, h)) }
            if (delay2 in pedals) HoldMode.entries.forEach { h -> out.add(PerfChoice("DLY" + Blocks.suffix(delay2, host.topology) + " hold", holdModeShort(h), MidiActionKind.DELAY_HOLD, delay2, h)) }
        } else {
            out.add(PerfChoice("DLY" + Blocks.suffix(Block.DELAY, host.topology) + " hold", T.s(R.string.perf_hold_latch), MidiActionKind.DELAY_HOLD, -1, HoldMode.LATCH))
            if (delay2 in pedals) out.add(PerfChoice("DLY" + Blocks.suffix(delay2, host.topology) + " hold", T.s(R.string.perf_hold_latch), MidiActionKind.DELAY_HOLD, delay2, HoldMode.LATCH))
        }
        // il footswitch FREEZE del Pad: pressione, tenuta e doppio tocco seguono il modo del Pad
        out.add(PerfChoice("Pad" + Blocks.suffix(Block.PAD, host.topology), MidiActionKind.PAD_FREEZE.label, MidiActionKind.PAD_FREEZE))
        if (pad2 in pedals) out.add(PerfChoice("Pad" + Blocks.suffix(pad2, host.topology), MidiActionKind.PAD_FREEZE.label, MidiActionKind.PAD_FREEZE, pad2))
        // loop station (§7z43): il tasto LOOP, con tocchi e tenute suoi (anche senza rilascio, con meno gesti). Lo switch di
        // REC/PLAY non si assegna qui: si sceglie nella loop station e fa REC/PLAY solo mentre è aperta
        out.add(PerfChoice(T.s(R.string.loop_station), "LOOP", MidiActionKind.LOOP_STATION))
        // looper a 1 switch (§7z47): lavora senza aprire la loop station, così gli altri tasti restano quello che sono
        out.add(PerfChoice(T.s(R.string.midi_loop_one), "LOOPER", MidiActionKind.LOOP_ONE))
        return out
    }
    val scenes = T.s(R.string.perf_group_scenes)
    for (i in 0 until SceneSet.MAX) {
        val label = host.scenes.scenes.getOrNull(i)?.let { sceneTitle(it, i) } ?: T.s(R.string.scene_0, i + 1)
        out.add(PerfChoice(scenes, label, MidiActionKind.SELECT_SLOT, i))
    }
    out.add(PerfChoice(scenes, T.s(R.string.perf_scene_plus), MidiActionKind.SCENE_NEXT))
    out.add(PerfChoice(scenes, T.s(R.string.perf_scene_minus), MidiActionKind.SCENE_PREV))
    val presets = T.s(R.string.perf_group_presets)
    out.add(PerfChoice(presets, T.s(R.string.perf_preset_plus), MidiActionKind.PRESET_NEXT))
    out.add(PerfChoice(presets, T.s(R.string.perf_preset_minus), MidiActionKind.PRESET_PREV))
    val pg = T.s(R.string.perf_group_pedals)
    pedals.forEach { b -> out.add(PerfChoice(pg, Blocks.shownName(b, host.topology), MidiActionKind.TOGGLE_BLOCK, b)) }
    val other = T.s(R.string.perf_group_other)
    out.add(PerfChoice(other, MidiActionKind.TAP_TEMPO.label, MidiActionKind.TAP_TEMPO))
    out.add(PerfChoice(other, MidiActionKind.TAP_MODE.label, MidiActionKind.TAP_MODE))
    out.add(PerfChoice(other, MidiActionKind.TUNER.label, MidiActionKind.TUNER))
    out.add(PerfChoice(other, MidiActionKind.ROTARY_SPEED.label, MidiActionKind.ROTARY_SPEED))
    out.add(PerfChoice("Pad" + Blocks.suffix(Block.PAD, host.topology), MidiActionKind.PAD_CLEAR.label, MidiActionKind.PAD_CLEAR))
    out.add(PerfChoice("Pad" + Blocks.suffix(Block.PAD, host.topology), MidiActionKind.PAD_UNDO.label, MidiActionKind.PAD_UNDO))
    // split (7z31): le stesse azioni per i secondi esemplari sulla Board
    if (delay2 in pedals) {
        out.add(PerfChoice("Delay" + Blocks.suffix(delay2, host.topology), MidiActionKind.TAP_TEMPO.label, MidiActionKind.TAP_TEMPO, delay2))
        out.add(PerfChoice("Delay" + Blocks.suffix(delay2, host.topology), MidiActionKind.TAP_MODE.label, MidiActionKind.TAP_MODE, delay2))
    }
    if (rotary2 in pedals) out.add(PerfChoice("Rotary" + Blocks.suffix(rotary2, host.topology), MidiActionKind.ROTARY_SPEED.label, MidiActionKind.ROTARY_SPEED, rotary2))
    if (pad2 in pedals) {
        out.add(PerfChoice("Pad" + Blocks.suffix(pad2, host.topology), MidiActionKind.PAD_CLEAR.label, MidiActionKind.PAD_CLEAR, pad2))
        out.add(PerfChoice("Pad" + Blocks.suffix(pad2, host.topology), MidiActionKind.PAD_UNDO.label, MidiActionKind.PAD_UNDO, pad2))
    }
    return out
}

/** Scelta dell'azione per un gesto del tasto, a gruppi; «Niente» la toglie. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ActionPickerDialog(host: PlayerHost, key: Int, gesture: PerfGesture, onClose: () -> Unit) {
    host.perfVersion
    val perf = host.perf
    val k = perf.keys.getOrNull(key) ?: return
    val f = perf.functions(key)
    val current = when (gesture) {
        PerfGesture.SHORT -> f.short
        PerfGesture.LONG -> f.long
        PerfGesture.VERY_LONG -> f.veryLong
        PerfGesture.OWN -> f.own
    }
    val choices = perfChoices(host, gesture, k)
    val title = when (gesture) {
        PerfGesture.SHORT -> T.s(R.string.gesture_short)
        PerfGesture.LONG -> T.s(R.string.gesture_long)
        PerfGesture.VERY_LONG -> T.s(R.string.gesture_very_long)
        PerfGesture.OWN -> T.s(R.string.perf_gesture_own)
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { DialogTitle(T.s(R.string.perf_key_0, PedalKey.letter(key)) + " · " + title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                choices.groupBy { it.group }.forEach { (group, list) ->
                    NeuSubTitle(group)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        list.forEach { c ->
                            val selected = current != null && current.action == c.action && current.target == c.target &&
                                (c.action != MidiActionKind.DELAY_HOLD || current.holdMode == c.holdMode)
                            NeuChip(c.label, selected, {
                                val r = perf.assign(perf.current, key, gesture, c.action, c.target, c.holdMode)
                                if (r == PerfResult.OK) { host.perfChanged(); onClose() } else host.message = resultText(r)
                            })
                        }
                    }
                }
                if (gesture == PerfGesture.OWN) NeuText(T.s(R.string.perf_own_hint), size = 12, alpha = 0.7f, maxLines = 7)
                else NeuText(T.s(R.string.perf_tap_mode_hint), size = 12, alpha = 0.7f, maxLines = 3)
            }
        },
        confirmButton = {
            if (current != null) TextButton(onClick = {
                perf.clear(perf.current, key, gesture)
                host.perfChanged()
                onClose()
            }) { Text(T.s(R.string.perf_none), color = Color(0xFFE5484D)) }
        },
        dismissButton = { TextButton(onClick = onClose) { Text(T.s(R.string.cancel)) } },
    )
}

/** Nome ed eliminazione di una modalità. */
@Composable
private fun ModeDialog(host: PlayerHost, index: Int, onDismiss: () -> Unit) {
    host.perfVersion
    val perf = host.perf
    var name by remember(index) { mutableStateOf(perf.modes.getOrNull(index)?.name ?: "") }
    var confirmDelete by remember(index) { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { DialogTitle(perf.modeName(index)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = name, onValueChange = { name = it.take(PerformanceSetup.NAME_MAX) }, singleLine = true,
                    label = { Text(T.s(R.string.perf_mode_name)) },
                    placeholder = { Text(T.s(R.string.mode_0, index + 1)) },
                    modifier = Modifier.fillMaxWidth(),
                )
                if (perf.modes.size > 1) TextButton(onClick = {
                    if (confirmDelete) {
                        perf.removeMode(index)
                        host.perfChanged()
                        onDismiss()
                    } else confirmDelete = true
                }) {
                    Text(if (confirmDelete) T.s(R.string.perf_delete_mode_confirm) else T.s(R.string.perf_delete_mode), color = Color(0xFFE5484D))
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                perf.renameMode(index, name)
                host.perfChanged()
                onDismiss()
            }) { Text(T.s(R.string.save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(T.s(R.string.cancel)) } },
    )
}

/** Manopola del pedale d'espressione (uguale in tutte le modalità). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ExpressionDialog(host: PlayerHost, onDismiss: () -> Unit) {
    host.perfVersion
    val perf = host.perf
    val groups = remember { expressionGroups() }
    var group by remember { mutableIntStateOf(0) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { DialogTitle(T.s(R.string.perf_expression)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    groups.forEachIndexed { i, g -> NeuChip(g.first, group == i, { group = i }) }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    groups.getOrNull(group)?.second?.forEach { s ->
                        NeuChip(knobLabel(s.label), perf.expressionTarget == s.id, {
                            perf.setExpressionTarget(s.id)
                            host.perfChanged()
                            onDismiss()
                        })
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                perf.setExpressionTarget(-1)
                host.perfChanged()
                onDismiss()
            }) { Text(T.s(R.string.perf_none)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(T.s(R.string.cancel)) } },
    )
}

/** Quanto resta in grande il nome della modalità nuova. */
private const val MODE_FLASH_MS = 1500L

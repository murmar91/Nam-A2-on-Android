package org.nama2.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.nama2.android.InputLevel
import org.nama2.android.InputLevel.Zone
import org.nama2.android.Param
import org.nama2.android.R
import org.nama2.android.T
import kotlinx.coroutines.delay

private val HotOrange = Color(0xFFE59A3A)

private fun zoneColor(z: Zone): Color? = when (z) {
    Zone.CLIP -> ClipRed
    Zone.HOT -> HotOrange
    else -> null
}

/** Colore della barra dell'ingresso secondo il livello: basso attenuato, alto arancione, clip rosso; null = quello di sempre. */
@Composable
internal fun inputColor(peak: Float): Color? = when (val z = InputLevel.zone(peak)) {
    Zone.LOW -> LocalNeu.current.primary.copy(alpha = 0.45f)
    else -> zoneColor(z)
}

/**
 * Meter dell'ingresso: la barra cambia colore con il livello (arancione = alto, rosso = clip), una tacca segna il picco
 * massimo, un LED resta acceso dopo un clip. Toccandolo si apre la procedura guidata [InputGuideDialog].
 */
@Composable
fun InputMeter(host: PlayerHost, modifier: Modifier = Modifier, barHeight: Dp = 10.dp) {
    val holder = remember { InputLevel.Holder() }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var open by remember { mutableStateOf(false) }
    val peak = if (host.running) host.inLevel else 0f
    LaunchedEffect(peak) { now = System.currentTimeMillis(); holder.update(peak, now) }
    LaunchedEffect(Unit) { while (true) { delay(250); now = System.currentTimeMillis() } }
    val clipping = holder.clipping(now)
    val db = InputLevel.db(peak)
    val zone = InputLevel.zone(peak)
    val t = LocalNeu.current
    Row(
        modifier.clickable(role = Role.Button, onClickLabel = T.s(R.string.ig_title)) { open = true },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        NeuLabel("IN", Modifier.width(30.dp))
        NeuBar(
            InputLevel.fraction(peak).let { if (host.running) it else 0f }, Modifier.weight(1f), barHeight,
            color = if (zone == Zone.LOW) t.primary.copy(alpha = 0.45f) else zoneColor(zone),
            marker = if (host.running) InputLevel.fraction(holder.peakHold) else null,
        )
        Box10(if (clipping) ClipRed else t.ink.copy(alpha = 0.18f))
        NeuText(
            if (host.running && peak > 1e-5f) "%.0f dB".format(db) else "−∞",
            Modifier.width(46.dp), size = 12, textAlign = TextAlign.End, maxLines = 1,
        )
    }
    if (open) InputGuideDialog(host) { open = false }
}

@Composable
private fun Box10(c: Color) {
    Box(Modifier.size(8.dp).background(c, CircleShape))
}

/** Procedura guidata: suoni forte per 5 secondi, l'app misura il picco e propone di quanto cambiare il gain di ingresso. */
@Composable
fun InputGuideDialog(host: PlayerHost, onDismiss: () -> Unit) {
    var phase by remember { mutableIntStateOf(0) } // 0 pronto · 1 ascolto · 2 risultato
    var listener by remember { mutableStateOf(InputLevel.Listener()) }
    var progress by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(phase) {
        if (phase != 1) return@LaunchedEffect
        val l = InputLevel.Listener()
        listener = l
        var last = System.nanoTime()
        while (!l.done) {
            delay(50)
            val n = System.nanoTime()
            l.feed(host.inLevel, (n - last) / 1_000_000L)
            last = n
            progress = l.progress
        }
        phase = 2
    }
    val peak = listener.maxPeak
    val zone = InputLevel.zone(peak)
    val gain = host.params[Param.INPUT_GAIN_DB]
    val suggested = InputLevel.suggestedGainDb(peak, gain)
    val delta = suggested?.let { it - gain }
    val canApply = phase == 2 && delta != null && kotlin.math.abs(delta) >= 1.5f
    // il pulsante a destra ha sempre la stessa larghezza; durante l'ascolto resta, spento: «Chiudi» accanto non si sposta
    val label = when {
        !host.running -> T.s(R.string.close)
        phase <= 1 -> T.s(R.string.ig_start)
        canApply -> T.s(R.string.ig_apply_0, "%+.0f".format(delta))
        else -> T.s(R.string.ig_retry)
    }
    val action: (() -> Unit)? = when {
        !host.running -> onDismiss
        phase == 0 -> ({ progress = 0f; phase = 1 })
        phase == 1 -> null
        canApply -> ({ host.setParam(Param.INPUT_GAIN_DB, suggested!!); phase = 0 })
        else -> ({ phase = 0 })
    }
    val labels = listOf(T.s(R.string.close), T.s(R.string.ig_start), T.s(R.string.ig_apply_0, "+00"), T.s(R.string.ig_retry))
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { DialogTitle(T.s(R.string.ig_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                NeuBar(InputLevel.fraction(host.inLevel), Modifier.fillMaxWidth(), 12.dp, color = zoneColor(InputLevel.zone(host.inLevel)))
                // la finestra ha la stessa misura in tutti i passi (pronto, ascolto, risultato): il testo ha lo spazio del più
                // lungo e la barra dell'ascolto resta al suo posto (vuota) prima e dopo
                Reserve(
                    ghosts = {
                        listOf(T.s(R.string.ig_engine_off), T.s(R.string.ig_prompt), T.s(R.string.ig_listening)).forEach {
                            NeuText(it, Modifier.clearAndSetSemantics { }, size = 14)
                        }
                        Zone.entries.forEach { z ->
                            Column(Modifier.clearAndSetSemantics { }, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                NeuText(zoneText(z), size = 16)
                                NeuText(T.s(R.string.ig_check_interface), size = 12)
                            }
                        }
                    },
                    alignment = Alignment.TopStart,
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        when {
                            !host.running -> NeuText(T.s(R.string.ig_engine_off), size = 14)
                            phase == 0 -> NeuText(T.s(R.string.ig_prompt), size = 14)
                            phase == 1 -> NeuText(T.s(R.string.ig_listening), size = 14)
                            else -> {
                                NeuText(zoneText(zone), size = 16)
                                if (zone == Zone.SILENT || zone == Zone.CLIP) NeuText(T.s(R.string.ig_check_interface), size = 12, alpha = 0.7f)
                            }
                        }
                    }
                }
                NeuBar(progress, Modifier.fillMaxWidth().shownIf(host.running && phase == 1), 6.dp)
            }
        },
        confirmButton = {
            TextButton(onClick = { action?.invoke() }, enabled = action != null) {
                Reserve(ghosts = { labels.forEach { Text(it, Modifier.clearAndSetSemantics { }) } }, alignment = Alignment.Center) {
                    Text(label)
                }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(T.s(R.string.close)) } },
    )
}

private fun zoneText(z: Zone): String = when (z) {
    Zone.SILENT -> T.s(R.string.ig_silent)
    Zone.LOW -> T.s(R.string.ig_low)
    Zone.GOOD -> T.s(R.string.ig_ok)
    Zone.HOT -> T.s(R.string.ig_hot)
    Zone.CLIP -> T.s(R.string.ig_clip)
}

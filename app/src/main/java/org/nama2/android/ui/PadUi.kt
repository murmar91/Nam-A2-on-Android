package org.nama2.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.nama2.android.Block
import org.nama2.android.Param
import org.nama2.android.R
import org.nama2.android.Stat
import org.nama2.android.T
import org.nama2.android.midi.MidiActionKind
import org.nama2.android.pad.PadFlag
import org.nama2.android.pad.PadMode
import kotlin.math.roundToInt

/** Colore del LED del modo, come il tasto Mode del Deep Freeze: Latch verde, Moment arancione, Auto rosso. */
internal fun padModeColor(mode: Int): Color = when (mode) {
    PadMode.MOMENT -> Color(0xFFFF9800)
    PadMode.AUTO -> Color(0xFFE53935)
    else -> Color(0xFF43A047)
}

internal fun padMode(host: PlayerHost): Int = host.params[Param.PAD_MODE].roundToInt().coerceIn(0, 2)
internal fun padLayers(host: PlayerHost): Int = host.stats.getOrElse(Stat.PAD_LAYERS) { 0f }.toInt()
internal fun padFlags(host: PlayerHost): Int = host.stats.getOrElse(Stat.PAD_FLAGS) { 0f }.toInt()

/** Il Pad suona (anche a Pad spento: una coda dopo un cambio di preset). */
internal fun padSounding(host: PlayerHost): Boolean = padFlags(host) and PadFlag.FROZEN != 0

/** Stato del Pad in parole (sotto «FREEZE» e per TalkBack). */
internal fun padStateText(host: PlayerHost): String {
    val layers = padLayers(host)
    val flags = padFlags(host)
    val on = host.params[Param.PAD_ON] > 0.5f
    return when {
        flags and PadFlag.HELD != 0 -> T.s(R.string.pad_state_held)
        flags and PadFlag.CAPTURING != 0 -> T.s(R.string.pad_state_capturing)
        layers == 1 -> T.s(R.string.pad_state_one_layer)
        layers > 1 -> T.s(R.string.pad_state_layers_0, layers)
        flags and PadFlag.FROZEN != 0 -> T.s(R.string.pad_state_fading)
        on && padMode(host) == PadMode.AUTO -> T.s(R.string.pad_state_auto)
        on -> T.s(R.string.pad_state_ready)
        else -> T.s(R.string.pad_state_off)
    }
}

/**
 * Il footswitch FREEZE: si preme e si rilascia come il pedale (tenuto in Moment e per la tenuta dell'Auto, doppio tocco per
 * svuotare e spegnere: la logica dei tocchi segue il modo del Pad). LED nel colore del modo, acceso a Pad acceso; un puntino
 * per strato. In MIDI learn il tocco assegna il tasto del controller a «PAD freeze».
 */
@Composable
internal fun FreezeButton(
    host: PlayerHost,
    modifier: Modifier = Modifier,
    height: Dp = 88.dp,
    learn: Boolean = false,
    onLearn: () -> Unit = {},
) {
    val t = LocalNeu.current
    val mode = padMode(host)
    val color = padModeColor(mode)
    val on = host.params[Param.PAD_ON] > 0.5f
    val layers = padLayers(host)
    val state = padStateText(host)
    var down by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(20.dp)
    Box(
        modifier
            .fillMaxWidth()
            .height(height)
            .then(
                if (down) Modifier.background(t.bg, shape).neuSunken(20.dp)
                else Modifier.neuSurface(20.dp, pad = true, border = true)
            )
            .pointerInput(learn) {
                detectTapGestures(onPress = {
                    if (learn) onLearn()
                    else {
                        down = true
                        host.padPress()
                        try { tryAwaitRelease() } finally {
                            down = false
                            host.padRelease()
                        }
                    }
                })
            }
            .semantics {
                role = Role.Button
                contentDescription = "Sustain"
                stateDescription = state
                onClick { if (learn) onLearn() else { host.padPress(); host.padRelease() }; true }
            },
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.size(14.dp).background(if (on) color else color.copy(alpha = 0.25f), CircleShape))
                NeuText("SUSTAIN", size = if (height >= 80.dp) 22 else 18, weight = FontWeight.Bold, color = if (down) t.primary else t.ink, maxLines = 1)
            }
            NeuText(state, size = 12, alpha = 0.7f, maxLines = 1)
            // la fila dei puntini c'è sempre (vuota senza strati): al primo strato «FREEZE» non sale
            Row(Modifier.height(7.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                repeat(minOf(layers, 8)) { Box(Modifier.size(7.dp).background(color, CircleShape)) }
            }
        }
    }
}

/** Barra FREEZE della modalità Live (quando il Pad è sulla Board): sul riquadro tocco, doppio tocco e tocco lungo sono già usati. */
@Composable
internal fun LiveFreezeBar(host: PlayerHost, learn: Boolean, modifier: Modifier = Modifier) {
    val midi = host.midi
    Box(modifier.fillMaxWidth()) {
        FreezeButton(host, height = 68.dp, learn = learn, onLearn = { midi.startLearn(MidiActionKind.PAD_FREEZE, -1) })
        if (learn) {
            val assigned = midi.mappings.firstOrNull { it.action == MidiActionKind.PAD_FREEZE }
            val waiting = midi.learning?.action == MidiActionKind.PAD_FREEZE
            TriggerBadge(assigned?.let(::shortTrigger), waiting, Modifier.align(Alignment.TopEnd).padding(6.dp))
        }
    }
}

/**
 * ❄ nella barra in alto: il Pad suona ma non è sulla Board (niente riquadro da guardare). Tocco = pagina del Pad.
 * Con [keepPlace] il suo posto resta (vuoto) anche quando non c'è: quando il Pad comincia a suonare non si sposta niente.
 */
@Composable
internal fun PadTopButton(host: PlayerHost, keepPlace: Boolean = false) {
    if (!padSounding(host) || host.isBlockPresent(Block.PAD)) {
        if (keepPlace) Box(Modifier.size(44.dp))
        return
    }
    val t = LocalNeu.current
    Box(
        Modifier
            .size(44.dp)
            .neuSurface(14.dp, small = true, pad = true)
            .clickable(role = Role.Button) { host.tunerOpen = false; host.padOpen = true }
            .semantics { contentDescription = T.s(R.string.pad_open_page) },
        contentAlignment = Alignment.Center,
    ) {
        NeuText("❄", size = 20, color = padModeColor(padMode(host)), maxLines = 1)
        val layers = padLayers(host)
        if (layers > 1) NeuText("$layers", Modifier.align(Alignment.BottomEnd).padding(end = 4.dp), size = 10, weight = FontWeight.Bold, color = t.ink, maxLines = 1)
    }
}

/** La pagina del Pad sopra tutto (aperta dal ❄): come la modifica di un pedale in Live, si chiude con la spunta. */
@Composable
internal fun PadOverlay(host: PlayerHost, landscape: Boolean, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val t = LocalNeu.current
    Box(modifier.fillMaxSize()) {
        if (landscape) Box(Modifier.fillMaxSize()) { FxPage(host, FxId.PAD, true) }
        else Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 76.dp)) { FxPage(host, FxId.PAD, false) }
        Box(
            Modifier
                .align(Alignment.BottomEnd)
                .padding(8.dp)
                .size(60.dp)
                .background(t.primary, CircleShape)
                .clip(CircleShape)
                .clickable(role = Role.Button) { onClose() }
                .semantics { contentDescription = T.s(R.string.done) },
            contentAlignment = Alignment.Center,
        ) { NavIcon(NavKind.CHECK, color = t.onPrimary) }
    }
}

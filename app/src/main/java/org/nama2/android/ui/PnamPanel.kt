package org.nama2.android.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.nama2.android.Param
import org.nama2.android.rig.PnamControl
import org.nama2.android.rig.PnamInfo
import kotlin.math.roundToInt

/** Dimensione delle manopole in funzione di quante sono: tutte devono stare sullo schermo insieme. */
fun pnamKnobSize(count: Int): Dp = when {
    count <= 3 -> 104.dp
    count <= 6 -> 88.dp
    count <= 9 -> 76.dp
    else -> 68.dp
}

/**
 * Tutti i controlli di un NAM parametrico, sempre visibili insieme: una manopola per ogni potenziometro (con il suo nome e
 * i suoi limiti, come dichiarati nel file) e una fila di tasti per ogni interruttore a posizioni. Nessuna pagina da girare:
 * con più controlli le manopole si restringono e vanno a capo. [instance]: 0 = NAM 1, 1 = NAM 2, 2 = pedale.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PnamControls(host: PlayerHost, info: PnamInfo, instance: Int, enabled: Boolean, modifier: Modifier = Modifier) {
    val knobs = info.controls.withIndex().filter { !it.value.isSwitch }
    val switches = info.controls.withIndex().filter { it.value.isSwitch }
    val size = pnamKnobSize(knobs.size) * (if (LocalWide.current?.phone == true) 0.85f else 1f)
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        if (knobs.isNotEmpty()) {
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                for ((i, c) in knobs) PnamKnob(host, c, Param.pnamControl(instance, i), size, enabled)
            }
        }
        for ((i, c) in switches) PnamSwitch(host, c, Param.pnamControl(instance, i), enabled)
    }
}

/** Le manopole del file nel pannello del pedale (§7z55), insieme a ingresso e uscita. */
internal fun KnobSet.pnamKnobs(host: PlayerHost, info: PnamInfo, instance: Int, enabled: Boolean) {
    info.controls.forEachIndexed { i, c ->
        val id = Param.pnamControl(instance, i)
        if (!c.isSwitch) item(id) { size -> PnamKnob(host, c, id, size, enabled) }
    }
}

/** Gli interruttori a posizioni del file, da soli (nel pedale stanno sopra il pannello delle manopole). */
@Composable
internal fun PnamSwitches(host: PlayerHost, info: PnamInfo, instance: Int, enabled: Boolean) {
    info.controls.forEachIndexed { i, c -> if (c.isSwitch) PnamSwitch(host, c, Param.pnamControl(instance, i), enabled) }
}

@Composable
private fun PnamKnob(host: PlayerHost, c: PnamControl, id: Int, size: Dp, enabled: Boolean) {
    val v = host.params[id].coerceIn(c.min, c.max)
    val log = KnobMath.useLog(c.min, c.max)
    // spazio fisso per il valore: girando la manopola le altre della fila non si spostano
    val reserve = remember(c.min, c.max, java.util.Locale.getDefault()) { valueTemplates(c.min, c.max, log) { "%.1f".format(it) } }
    NeuKnob(
        label = c.name,
        valueText = "%.1f".format(v),
        valueReserve = reserve,
        fraction = KnobMath.toFraction(v, c.min, c.max, log),
        onFraction = { f -> host.setParam(id, KnobMath.fromFraction(f.coerceIn(0f, 1f), c.min, c.max, log)) },
        size = size,
        enabled = enabled,
        onReset = { host.setParam(id, c.default) }, // doppio tocco: il valore predefinito scritto nel file
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PnamSwitch(host: PlayerHost, c: PnamControl, id: Int, enabled: Boolean) {
    val cur = host.params[id].roundToInt().coerceIn(c.min.roundToInt(), c.max.roundToInt())
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        NeuSubTitle(c.name)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            c.positions.forEachIndexed { k, name ->
                val pos = c.min.roundToInt() + k
                // nella pagina Amp i tasti stanno sul pannello di metallo: tornano ai colori della pagina
                PageInk { NeuChip(name, pos == cur, { if (enabled) host.setParam(id, pos.toFloat()) }) }
            }
        }
    }
}

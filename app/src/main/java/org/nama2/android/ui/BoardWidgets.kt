package org.nama2.android.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.nama2.android.R
import org.nama2.android.T

/*
 * Pezzi della Board a schede (Pre / Amp / Post) e della modalità Live: riquadri tutti uguali. I tocchi li gestisce la
 * griglia ([DragGrid]): tocco = acceso/spento, doppio tocco = modifica, tocco lungo = si sposta nella sua sezione.
 */

private fun cornerOf(t: NeuTokens): Dp = when (t.skin) {
    Skin.CLASSIC_M -> 12.dp
    Skin.CLASSIC_F -> 8.dp
    else -> 24.dp
}

/**
 * Altezza di un riquadro della Board (§7z49). Quello classic (spia e ON/OFF, nome, tipo, valore, interruttore da 44 dp,
 * margini) chiede circa 140 dp con il testo al 100 %: 148 dp anche in orizzontale, più quanto crescono le quattro righe di
 * testo (circa 69 sp) con il carattere di sistema ingrandito. In orizzontale era 120 dp: l'interruttore, misurato per
 * ultimo, restava schiacciato e con il carattere grande arrivava a zero (crash del 18/12). Le altre skin come prima.
 */
@Composable
fun boardTileHeight(landscape: Boolean): Dp {
    if (!LocalNeu.current.skin.classic) return if (landscape) 120.dp else 136.dp
    return 148.dp + 69.dp * (LocalDensity.current.fontScale - 1f).coerceAtLeast(0f)
}

/** Cupola cromata dei pulsanti delle skin classiche. */
@Composable
private fun ChromeDome(size: Dp = 34.dp) {
    Canvas(Modifier.size(size)) {
        val r = this.size.minDimension / 2f
        val inner = r - 2.dp.toPx()
        // cupola schiacciata a meno di 4 dp dal riquadro: non si disegna. RadialGradient vuole un raggio > 0 e altrimenti
        // lancia un'eccezione a ogni disegno (crash del 18/12, §7z49)
        if (inner <= 0f) return@Canvas
        drawCircle(Color(0xFF1A1712), r)
        drawCircle(
            Brush.radialGradient(
                listOf(Color.White, Color(0xFFD4D4CE), Color(0xFF7D7F7C), Color(0xFF3D3E3C)),
                center = Offset(this.size.width * 0.38f, this.size.height * 0.30f),
                radius = inner * 1.5f,
            ),
            inner,
        )
    }
}

/**
 * Interruttore disegnato su un riquadro: cupola cromata nelle skin classiche; nelle altre un tondo
 * (in rilievo = spento, incavato = acceso) con un pallino. Solo disegno: il tocco sul riquadro accende e spegne.
 */
@Composable
fun TileSwitch(on: Boolean, modifier: Modifier = Modifier) {
    val t = LocalNeu.current
    val classic = t.skin.classic
    Box(
        modifier.size(width = if (classic) 56.dp else 44.dp, height = 44.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (classic) ChromeDome()
        else Box(
            Modifier
                .size(30.dp)
                .then(
                    if (on) Modifier.background(t.bg, CircleShape).neuSunken(15.dp, small = true)
                    else Modifier.neuSurface(15.dp, small = true, pad = true)
                ),
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.size(9.dp).background(if (on) t.primary else t.led, CircleShape))
        }
    }
}

/**
 * Riquadro di un blocco della catena (effetto o NAM). Solo disegno: i tocchi li gestisce la griglia (tocco = acceso/spento,
 * doppio tocco = controlli, tocco lungo = sposta). Acceso = in rilievo (o smalto pieno), spento = incavato (smalto scuro).
 * [kind] è il tipo (Soglia, Overdrive, A2-Lite…), [value] l'impostazione principale.
 */
@Composable
fun BoardTile(
    name: String,
    kind: String,
    value: String,
    on: Boolean,
    modifier: Modifier = Modifier,
) {
    val t0 = LocalNeu.current
    val classic = t0.skin.classic
    val fg = if (classic) enamel(t0.skin, name).second else t0.ink
    val r = cornerOf(t0)
    val shape = RoundedCornerShape(r)
    CompositionLocalProvider(LocalNeu provides if (classic) t0.copy(ink = fg, primary = fg) else t0) {
        val body = when {
            classic -> Modifier.enamelBody(name, on)
            on -> Modifier.neuSurface(r, pad = true, border = true)
            else -> Modifier.background(t0.surfaceVar, shape)
        }
        Box(
            modifier
                .then(body)
                .clip(shape)
                .semantics { contentDescription = name; stateDescription = if (on) T.s(R.string.on) else T.s(R.string.off) },
        ) {
            if (classic) {
                // spia e stato, nome, tipo, valore, pulsante cromato in basso
                Column(
                    Modifier.fillMaxSize().padding(start = 6.dp, end = 6.dp, top = 9.dp, bottom = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    // ON e OFF nello stesso spazio: la spia non si sposta accendendo e spegnendo
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        Led(on, size = 14.dp)
                        NeuLabel(if (on) "ON" else "OFF", alpha = 0.9f, reserve = listOf("ON", "OFF"))
                    }
                    NeuTileName(name)
                    NeuText(kind, size = 11, weight = FontWeight.SemiBold, alpha = 0.8f, maxLines = 1)
                    NeuText(value, size = 13, weight = FontWeight.Bold, maxLines = 1)
                    Spacer(Modifier.weight(1f))
                    TileSwitch(on)
                }
            } else {
                Column(
                    Modifier.fillMaxSize().padding(start = 16.dp, end = 12.dp, top = 10.dp, bottom = 14.dp),
                    verticalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        NeuTileName(name, Modifier.weight(1f).padding(top = 8.dp), alpha = if (on) 1f else 0.6f)
                        TileSwitch(on)
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        NeuLabel(kind)
                        NeuText(
                            if (on) value else T.s(R.string.off), size = 15, weight = FontWeight.Medium,
                            alpha = if (on) 1f else 0.5f, maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

/**
 * Riquadro "Uscita" (master) dell'ultima scheda: stessa misura degli altri, incassato (tela a griglia
 * nelle skin classiche), con la manopola del volume generale.
 */
@Composable
fun MasterTile(host: PlayerHost, modifier: Modifier = Modifier) {
    val t = LocalNeu.current
    val classic = t.skin.classic
    val r = cornerOf(t)
    val shape = RoundedCornerShape(r)
    val spec = org.nama2.android.Specs.master
    val v = host.params[spec.id]
    Row(
        modifier
            .then(
                if (classic) Modifier.background(Color(0xFF0A0908), shape).neuSunken(r, small = true).border(1.dp, t.edge, shape)
                else Modifier.background(t.bg, shape).neuSunken(r, small = true)
            )
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        NeuKnob(
            label = T.s(R.string.output), valueText = spec.format(v), showText = false, size = 70.dp,
            fraction = KnobMath.toFraction(v, spec.min, spec.max, false),
            onFraction = { host.setParam(spec.id, KnobMath.fromFraction(it, spec.min, spec.max, false)) },
            onReset = { host.setParam(spec.id, org.nama2.android.Param.DEFAULTS[spec.id]) },
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            NeuTileName(T.s(R.string.output), color = if (classic) t.title else t.ink)
            NeuLabel("Master")
            NeuText(spec.format(v), size = 15, weight = FontWeight.Medium, maxLines = 1)
        }
    }
}

/** Una voce di [SectionTabs]: nome e conteggio ("2/4": accesi su totale). */
class SectionTab(val name: String, val count: String)

/** Schede Pre / Amp / Post: binario incavato con la scheda scelta in rilievo (metallo nelle skin classiche). */
@Composable
fun SectionTabs(tabs: List<SectionTab>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    val t = LocalNeu.current
    val classic = t.skin.classic
    val outer = if (classic) 11.dp else 26.dp
    val inner = if (classic) 8.dp else 22.dp
    Row(
        modifier
            .fillMaxWidth()
            .background(if (classic) Color(0xFF0D0B08) else t.surfaceVar, RoundedCornerShape(outer))
            .then(if (classic) Modifier.neuSunken(outer, small = true) else Modifier)
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        tabs.forEachIndexed { i, tab ->
            val sel = i == selected
            val shape = RoundedCornerShape(inner)
            Row(
                Modifier
                    .weight(1f)
                    .height(44.dp)
                    .then(
                        when {
                            sel && classic -> Modifier
                                .background(Brush.verticalGradient(listOf(t.plateTop, t.plateMid, t.plateBottom)), shape)
                            sel -> Modifier.neuSurface(inner, small = true, pad = true, border = true)
                            else -> Modifier
                        }
                    )
                    .clip(shape)
                    .clickable(role = Role.Tab, onClick = { onSelect(i) })
                    .semantics { this.selected = sel; contentDescription = T.s(R.string.s_0_1_on, tab.name, tab.count) },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            ) {
                val ink = if (sel && classic) t.plateInk else t.ink
                NeuTileName(tab.name, color = ink, alpha = if (sel) 1f else 0.7f, size = 17)
                // il conteggio ha sempre lo spazio di «00/00» (tante cifre quante il totale): il nome della scheda non balla
                val zeros = "0".repeat(tab.count.substringAfter('/').length.coerceAtLeast(1))
                NeuText(
                    tab.count, size = 12, weight = FontWeight.Medium, color = ink, alpha = if (sel) 0.9f else 0.6f, maxLines = 1,
                    reserve = listOf("$zeros/$zeros"),
                )
            }
        }
    }
}

/** Pedale grande della modalità Live. Solo disegno: i tocchi li gestisce la griglia (tocco = acceso/spento, doppio tocco = modifica, tocco lungo = sposta). */
@Composable
fun EasyFxTile(name: String, on: Boolean, modifier: Modifier = Modifier, enamelName: String = name) {
    val t0 = LocalNeu.current
    val classic = t0.skin.classic
    val fg = if (classic) enamel(t0.skin, enamelName).second else t0.ink
    val r = if (classic) cornerOf(t0) else 24.dp
    val shape = RoundedCornerShape(r)
    CompositionLocalProvider(LocalNeu provides if (classic) t0.copy(ink = fg, primary = fg) else t0) {
        val body = when {
            classic -> Modifier.enamelBody(enamelName, on)
            on -> Modifier.background(t0.surfaceVar, shape).neuSunken(r, small = true)
            else -> Modifier.neuSurface(r, pad = true, border = true)
        }
        Column(
            modifier
                .then(body)
                .clip(shape)
                .semantics { contentDescription = name; stateDescription = if (on) T.s(R.string.on) else T.s(R.string.off) }
                .padding(horizontal = 8.dp, vertical = if (classic) 9.dp else 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = if (classic) Arrangement.Top else Arrangement.Center,
        ) {
            if (classic) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    Led(on, size = 14.dp)
                    NeuLabel(if (on) "ON" else "OFF", alpha = 0.9f, reserve = listOf("ON", "OFF"))
                }
                NeuTileName(name, Modifier.padding(top = 2.dp), size = 22)
                Spacer(Modifier.weight(1f))
                ChromeDome() // il pulsante a pedale (disegno: preme tutto il riquadro)
            } else {
                NeuTileName(name, size = 21)
                Row(
                    Modifier.padding(top = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(Modifier.size(9.dp).background(if (on) t0.primary else t0.led, CircleShape))
                    // «Acceso» e «Spento» nello stesso spazio: il pallino non si sposta
                    NeuText(
                        if (on) T.s(R.string.on) else T.s(R.string.off), size = 13, weight = FontWeight.Medium, maxLines = 1,
                        reserve = listOf(T.s(R.string.on), T.s(R.string.off)),
                    )
                }
            }
        }
    }
}

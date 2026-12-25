package org.nama2.android.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.nama2.android.R
import org.nama2.android.T

/*
 * «Supportaci» in fondo alle Impostazioni: apre PayPal.Me nel browser. Solo un invito: non sblocca niente nell'app.
 * Verticale: [SupportCard]. Orizzontale (telefono e tablet): [WSupportStrip].
 */

private const val SUPPORT_URL = "https://paypal.me/murmar91"

/** Tazza di caffè, nel riquadro 24 × 24 delle altre icone. */
private const val CUP = "M4 9h13v5a5 5 0 0 1-5 5H9a5 5 0 0 1-5-5V9zM17 10h1.5a2.5 2.5 0 0 1 0 5H17M8 3v3M12 3v3"

/** Apre il link; senza un browser mostra l'indirizzo, da scrivere a mano. */
@Composable
private fun supportOpener(host: PlayerHost): () -> Unit {
    val uri = LocalUriHandler.current
    return { runCatching { uri.openUri(SUPPORT_URL) }.onFailure { host.message = SUPPORT_URL } }
}

/** Il logo su una tessera chiara: il blu scuro si perderebbe sul fondo dell'app. */
@Composable
private fun PayPalTile(size: Dp) = Box(
    Modifier.size(size).background(Color(0xFFF7F5EF), RoundedCornerShape(size / 4)),
    contentAlignment = Alignment.Center,
) {
    Image(painterResource(R.drawable.paypal), "PayPal", Modifier.width(size * 0.6f).height(size * 0.72f))
}

@Composable
private fun CupIcon(color: Color) {
    val path = remember { PathParser().parsePathString(CUP).toPath() }
    Canvas(Modifier.size(22.dp)) {
        scale(size.minDimension / 24f, pivot = Offset.Zero) {
            drawPath(path, color, style = Stroke(2f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

/** Verticale: riquadro con logo e titolo, sotto il pulsante largo. */
@Composable
internal fun SupportCard(host: PlayerHost) {
    val t = LocalNeu.current
    val open = supportOpener(host)
    NeuWell(Modifier.fillMaxWidth().border(1.dp, t.washEdge, RoundedCornerShape(22.dp))) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PayPalTile(44.dp)
                NeuCardTitle(T.s(R.string.support_title))
            }
            Row(
                Modifier.fillMaxWidth().height(50.dp).neuSurface(25.dp, small = true, pad = true, border = true)
                    .clip(RoundedCornerShape(25.dp)).clickable(role = Role.Button, onClick = open),
                horizontalArrangement = Arrangement.spacedBy(9.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CupIcon(t.primary)
                NeuText(T.s(R.string.support_coffee), size = 14, weight = FontWeight.Bold, color = t.primary, maxLines = 1)
            }
        }
    }
}

/** Orizzontale: una striscia con logo, titolo e pulsante vicini, al centro. [panel]: sta da sola sulla pagina (tablet). */
@Composable
internal fun WSupportStrip(host: PlayerHost, modifier: Modifier = Modifier, panel: Boolean = false) {
    val d = wd
    val t = LocalNeu.current
    val open = supportOpener(host)
    val radius = if (panel) d.panelR else 16.dp
    Row(
        modifier.fillMaxWidth().height(d.of(50.dp, 62.dp, 56.dp))
            .then(if (panel) Modifier.wPanel() else Modifier)
            .border(1.dp, t.washEdge, RoundedCornerShape(radius)),
        horizontalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PayPalTile(d.of(36.dp, 44.dp, 40.dp))
        WCard(T.s(R.string.support_title), size = d.of(20f, 24f, 22f))
        WPill(open, height = d.btnH, hPad = d.btnPad) {
            CupIcon(t.primary)
            WText(T.s(R.string.support_coffee), d.btnText, weight = FontWeight.Bold, color = t.primary)
        }
    }
}

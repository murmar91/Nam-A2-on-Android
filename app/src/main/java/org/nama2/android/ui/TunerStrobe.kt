package org.nama2.android.ui

import android.provider.Settings
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.nama2.android.R
import org.nama2.android.T
import org.nama2.android.tuner.MonoReading
import org.nama2.android.tuner.TunerController
import org.nama2.android.tuner.noteName
import org.nama2.android.tuner.noteOctave
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive

/*
 * Indicatore a stroboscopio: come in un accordatore stroboscopico il disegno gira in un verso se la nota è crescente,
 * nell'altro se è calante, e si FERMA quando è intonata. La velocità è proporzionale allo scarto. Legge gli stessi campi
 * della scala: cambia solo il disegno.
 */

/** gradi al secondo per ogni cent di scarto, sulla ruota del cromatico. */
private const val WHEEL_DEG_PER_CENT = 0.65f
/** Oltre questo scarto la velocità non aumenta più (la lettura è comunque «oltre 20 cent»). */
private const val MAX_CENTS = 30f

/** Animazioni di sistema spente (Impostazioni › Accessibilità › Rimuovi animazioni): il disegno resta fermo. */
@Composable
private fun rememberReduceMotion(): Boolean {
    val ctx = LocalContext.current
    return remember(ctx) {
        runCatching { Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }.getOrDefault(false)
    }
}

/**
 * Fase che avanza a [speed] unità al secondo, riportata in [0, period). Restituisce uno State da leggere solo
 * dentro il disegno: a ogni fotogramma si ridisegna il Canvas, non si ricompone la schermata.
 */
@Composable
private fun rememberPhase(period: Float, speed: Float): State<Float> {
    val phase = remember { mutableFloatStateOf(0f) }
    val v = rememberUpdatedState(speed)
    LaunchedEffect(period) {
        while (isActive) {
            // fermo (corda intonata o non suonata): si aspetta senza chiedere fotogrammi
            snapshotFlow { v.value }.first { it != 0f }
            var last = 0L
            while (isActive && v.value != 0f) {
                withFrameNanos { t ->
                    if (last != 0L) {
                        val dt = (t - last) / 1e9f
                        phase.floatValue = (((phase.floatValue + v.value * dt) % period) + period) % period
                    }
                    last = t
                }
            }
        }
    }
    return phase
}

private fun word(cents: Float, inTune: Boolean) = when {
    inTune -> T.s(R.string.strobe_in_tune)
    cents > 0f -> T.s(R.string.strobe_sharp)
    else -> T.s(R.string.strobe_flat)
}

/** Cromatico a stroboscopio: ruota con due anelli che girano in versi opposti; la nota sta al centro. */
@Composable
fun StrobeWheel(r: MonoReading?, size: Dp, modifier: Modifier = Modifier) {
    val t = LocalNeu.current
    val reduce = rememberReduceMotion()
    val shown = r != null && r.age < 3f
    val live = r?.live == true
    val inTune = shown && TunerController.inTune(r!!.cents)
    val c = if (shown) r!!.cents.coerceIn(-MAX_CENTS, MAX_CENTS) else 0f
    val moving = shown && !inTune && !reduce
    val outer = rememberPhase(12f, if (moving) c * WHEEL_DEG_PER_CENT else 0f)
    val inner = rememberPhase(30f, if (moving) -c * WHEEL_DEG_PER_CENT * 2.5f else 0f)
    val col = when {
        !shown -> t.ink.copy(alpha = 0.25f)
        inTune -> t.primary
        else -> t.ink.copy(alpha = if (live) 0.95f else 0.5f)
    }
    val noteText = if (shown) T.s(R.string.string_0_1, noteName(r!!.midi), noteOctave(r.midi)) + ", " + T.s(R.string.s_0_cents, centsText(r.cents)) else T.s(R.string.no_note)
    Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Box(Modifier.size(size).semantics { contentDescription = noteText }, contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                val ringW = this.size.minDimension * 0.085f
                val centre = Offset(this.size.width / 2f, this.size.height / 2f)
                // anello esterno: 30 settori, 6° accesi ogni 12°
                val r1 = this.size.minDimension / 2f - ringW / 2f
                val a1 = outer.value
                for (k in 0 until 30) {
                    drawArc(col, startAngle = -90f + a1 + k * 12f, sweepAngle = 6f, useCenter = false,
                        topLeft = Offset(centre.x - r1, centre.y - r1), size = Size(2 * r1, 2 * r1), style = Stroke(ringW))
                }
                // anello interno: 12 settori, 15° accesi ogni 30°
                val r2 = r1 - ringW * 1.35f
                val a2 = inner.value
                for (k in 0 until 12) {
                    drawArc(col.copy(alpha = col.alpha * 0.85f), startAngle = -90f + a2 + k * 30f, sweepAngle = 15f, useCenter = false,
                        topLeft = Offset(centre.x - r2, centre.y - r2), size = Size(2 * r2, 2 * r2), style = Stroke(ringW))
                }
            }
            // Le tre righe ci sono sempre, con la stessa altezza: la nota non sale e non scende quando arriva o finisce un
            // suono. La lettera sta sempre al centro; lo scarto ha uno spazio fisso con le cifre allineate a destra.
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                NoteReadout(
                    if (shown) noteName(r!!.midi) else "—", if (shown) noteOctave(r!!.midi) else null,
                    size = (size.value * 0.26f).toInt().coerceIn(36, 80), octaveSize = 16, octaveLift = 6.dp, octaveGap = 3.dp,
                    color = if (inTune) t.primary else t.ink, alpha = if (live || !shown) 1f else 0.5f, octaveAlpha = 0.7f,
                )
                val cent = T.s(R.string.strobe_cent)
                NeuText(
                    if (shown) centsText(r!!.cents) + " " + cent else T.s(R.string.strobe_play_note),
                    size = 13, weight = FontWeight.Medium, maxLines = 1, color = if (inTune) t.primary else t.ink,
                    textAlign = if (shown) TextAlign.End else TextAlign.Center,
                    reserve = if (shown) CENTS_RESERVE.map { "$it $cent" } else emptyList(),
                )
                NeuText(
                    if (shown) word(r!!.cents, inTune) else "", size = 10, maxLines = 1, alpha = 0.8f, textAlign = TextAlign.Center,
                    reserve = listOf(T.s(R.string.strobe_in_tune), T.s(R.string.strobe_sharp), T.s(R.string.strobe_flat)),
                )
            }
        }
    }
}

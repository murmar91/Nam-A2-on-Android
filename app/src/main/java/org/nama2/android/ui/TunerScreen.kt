package org.nama2.android.ui

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.nama2.android.tuner.TunerController
import org.nama2.android.tuner.noteName
import org.nama2.android.tuner.noteOctave
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlin.math.abs
import kotlin.math.roundToInt
import org.nama2.android.R
import org.nama2.android.T

internal fun centsText(c: Float): String {
    val r = (c * 10f).roundToInt() / 10f
    return when {
        c > 50f -> "> +50"
        c < -50f -> "< −50"
        r == 0f -> "0,0"
        else -> (if (r > 0) "+" else "−") + "%.1f".format(abs(r)).replace('.', ',')
    }
}

/** Le scritte più larghe di [centsText] (cifre come «0»): lo spazio riservato allo scarto. */
internal val CENTS_RESERVE = listOf("−00,0", "< −50")

/** Lo spazio dello scarto seguito dall'unità ([R.string.s_0_cents]: «+1,2 cent»). */
internal fun centsWithUnitReserve(): List<String> = CENTS_RESERVE.map { T.s(R.string.s_0_cents, it) }

/**
 * Nome della nota con la lettera sempre nello stesso punto, al centro: diesis o bemolle e ottava stanno alla sua destra e
 * non la spostano (prima la riga si ricentrava a ogni nota, così «E» e «F♯» cadevano in punti diversi). L'ottava sta in
 * basso, sollevata di [octaveLift]. Occupa tutta la larghezza disponibile; l'altezza è quella della lettera.
 */
@Composable
internal fun NoteReadout(
    name: String,
    octave: Int?,
    size: Int,
    octaveSize: Int,
    octaveLift: Dp,
    color: androidx.compose.ui.graphics.Color,
    alpha: Float,
    octaveAlpha: Float,
    modifier: Modifier = Modifier,
    octaveGap: Dp = 4.dp,
) {
    val letter = name.take(1)
    val accidental = name.drop(1)
    Layout(
        content = {
            NeuText(letter, size = size, weight = FontWeight.SemiBold, color = color, alpha = alpha, maxLines = 1)
            NeuText(accidental, size = size, weight = FontWeight.SemiBold, color = color, alpha = alpha, maxLines = 1)
            NeuText(octave?.toString() ?: "", size = octaveSize, weight = FontWeight.Medium, alpha = octaveAlpha, maxLines = 1)
        },
        modifier = modifier.fillMaxWidth().semantics(mergeDescendants = true) { },
    ) { measurables, constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val (l, a, o) = measurables.map { it.measure(loose) }
        val gap = octaveGap.roundToPx()
        val lift = octaveLift.roundToPx()
        val w = if (constraints.hasBoundedWidth) constraints.maxWidth else l.width + a.width + gap + o.width
        val h = l.height.coerceIn(constraints.minHeight, constraints.maxHeight)
        layout(w, h) {
            val x0 = (w - l.width) / 2
            l.place(x0, 0)
            a.place(x0 + l.width, 0)
            o.place(x0 + l.width + a.width + gap, h - o.height - lift)
        }
    }
}

// ------------------------------------------------------------------------------------ comandi

@Composable
private fun ReferenceStepper(tc: TunerController) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        NeuLabel("La4", Modifier.padding(end = 2.dp))
        NeuButton("−", { tc.chooseA4(tc.a4 - 1f) }, enabled = tc.a4 > TunerController.A4_MIN, height = 40.dp)
        NeuText("${tc.a4.roundToInt()} Hz", size = 15, weight = FontWeight.SemiBold, maxLines = 1, modifier = Modifier.width(64.dp), textAlign = TextAlign.Center)
        NeuButton("+", { tc.chooseA4(tc.a4 + 1f) }, enabled = tc.a4 < TunerController.A4_MAX, height = 40.dp)
        if (tc.a4.roundToInt() != 440) NeuChip("440", false, { tc.chooseA4(440f) })
    }
}

// ------------------------------------------------------------------------------------ cromatico

/** Scala orizzontale −50…+50 cent con indicatore; zona centrale verde = intonata (±2 cent). */
@Composable
private fun CentsMeter(cents: Float?, live: Boolean, modifier: Modifier = Modifier) {
    val t = LocalNeu.current
    val target = (cents ?: 0f).coerceIn(-55f, 55f)
    val anim by animateFloatAsState(target, spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow), label = "cents")
    val inTune = cents != null && TunerController.inTune(cents)
    Canvas(
        modifier
            .fillMaxWidth()
            .height(72.dp)
            .background(t.bg, RoundedCornerShape(20.dp))
            .neuSunken(20.dp)
            .semantics { contentDescription = if (cents == null) T.s(R.string.no_note) else T.s(R.string.offset_0_cents, centsText(cents)) },
    ) {
        val padX = 22.dp.toPx()
        val w = size.width - 2 * padX
        val cy = size.height / 2f
        fun x(c: Float) = padX + (c + 50f) / 100f * w
        // tacche ogni 5 cent, più lunghe ogni 10 e al centro
        for (c in -50..50 step 5) {
            val major = c % 10 == 0
            val h = when { c == 0 -> 24.dp.toPx(); major -> 14.dp.toPx(); else -> 8.dp.toPx() }
            drawLine(t.ink.copy(alpha = if (c == 0) 0.55f else 0.22f), Offset(x(c.toFloat()), cy - h / 2), Offset(x(c.toFloat()), cy + h / 2),
                strokeWidth = (if (c == 0) 2.dp else 1.dp).toPx(), cap = StrokeCap.Round)
        }
        // zona d'intonazione
        drawRoundRect(t.primary.copy(alpha = 0.18f), Offset(x(-TunerController.IN_TUNE_CENTS), cy - 15.dp.toPx()),
            androidx.compose.ui.geometry.Size(x(TunerController.IN_TUNE_CENTS) - x(-TunerController.IN_TUNE_CENTS), 30.dp.toPx()),
            androidx.compose.ui.geometry.CornerRadius(4.dp.toPx()))
        if (cents != null) {
            val cx = x(anim.coerceIn(-50f, 50f))
            val r = 9.dp.toPx()
            if (inTune && live) {
                drawIntoCanvas { c -> c.nativeCanvas.glowCircle(cx, cy, r, t.flash.toArgb(), t.glow.toArgb(), 14.dp.toPx()) }
            } else {
                drawCircle(t.ink.copy(alpha = if (live) 0.9f else 0.35f), r, Offset(cx, cy))
            }
        }
    }
}

@Composable
private fun MonoDisplay(tc: TunerController, compact: Boolean) {
    val t = LocalNeu.current
    val r = tc.mono()
    val shown = r != null && r.age < 3f
    val live = r?.live == true
    val alpha = if (live) 1f else 0.4f
    val inTune = shown && TunerController.inTune(r!!.cents)
    if (tc.strobe) {
        // stroboscopio: la ruota al posto di nota e scala (stesso ingombro in altezza)
        StrobeWheel(r, if (compact) 230.dp else 280.dp)
        return
    }
    val ink = if (inTune && live) t.primary else t.ink
    // Ogni riga c'è sempre e ha sempre la stessa misura: mentre si suona non si sposta niente.
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        NoteReadout(
            if (shown) noteName(r!!.midi) else "—", if (shown) noteOctave(r!!.midi) else null,
            size = if (compact) 64 else 88, octaveSize = if (compact) 22 else 28, octaveLift = if (compact) 14.dp else 20.dp,
            color = ink, alpha = alpha, octaveAlpha = alpha * 0.7f,
        )
        CentsMeter(if (shown) r!!.cents else null, live)
        // calante | scarto | crescente: le due scritte ai lati hanno metà spazio ciascuna, così lo scarto sta sempre al
        // centro; ha uno spazio fisso con le cifre allineate a destra (le unità restano ferme)
        Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            NeuLabel(T.s(R.string.flat), Modifier.weight(1f))
            NeuText(
                if (shown) T.s(R.string.s_0_cents, centsText(r!!.cents)) else "—",
                size = 14, weight = FontWeight.Medium, alpha = if (shown) alpha else 0.6f, maxLines = 1, color = ink,
                textAlign = if (shown) TextAlign.End else TextAlign.Center, reserve = centsWithUnitReserve(),
            )
            NeuLabel(T.s(R.string.sharp), Modifier.weight(1f), textAlign = TextAlign.End)
        }
        // stato (suona una nota / intonata / crescente / calante) e frequenza: due righe sempre presenti
        NeuLabel(
            when {
                !shown -> T.s(R.string.strobe_play_note)
                inTune -> T.s(R.string.strobe_in_tune)
                r!!.cents > 0f -> T.s(R.string.strobe_sharp)
                else -> T.s(R.string.strobe_flat)
            },
            alpha = if (inTune && live) 1f else 0.55f, color = ink, textAlign = TextAlign.Center,
            reserve = listOf(T.s(R.string.strobe_play_note), T.s(R.string.strobe_in_tune), T.s(R.string.strobe_sharp), T.s(R.string.strobe_flat)),
        )
        NeuLabel(
            if (shown) "%.2f Hz".format(r!!.freq).replace('.', ',') else "",
            alpha = 0.45f * alpha, textAlign = TextAlign.End, reserve = listOf("0000,00 Hz"),
        )
    }
}

// ------------------------------------------------------------------------------------ pagina

@Composable
private fun TunerHeader(tc: TunerController, onClose: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            NeuPageTitle(T.s(R.string.tuner))
            NeuMeta(T.s(R.string.chromatic) + " · La4 ${tc.a4.roundToInt()} Hz")
        }
        NeuIconButton(NavKind.CLOSE, onClose, size = 44.dp, description = T.s(R.string.close_tuner))
    }
}

@Composable
private fun EngineOff(host: PlayerHost) {
    NeuWell(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            NeuText(T.s(R.string.tuner_listens_interface_input_turn), size = 14)
            NeuButton(if (host.busy) T.s(R.string.wait) else T.s(R.string.turn_audio_on), { host.togglePower() }, enabled = !host.busy, primary = true)
        }
    }
}

@Composable
private fun TunerControls(tc: TunerController) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        NeuSection(T.s(R.string.indicator), Modifier.padding(start = 4.dp))
        NeuChoiceRow(listOf(T.s(R.string.display_led), T.s(R.string.display_strobe)), tc.displayStyle, { tc.chooseDisplayStyle(it) })
        ReferenceStepper(tc)
        NeuSwitchRow(T.s(R.string.mute_output), tc.mute, { tc.chooseMute(it) }, caption = T.s(R.string.guitar_backing_are_not_heard))
    }
}

private fun fmt(v: Float, digits: Int) = "%.${digits}f".format(v).replace('.', ',')

/**
 * Diagnosi: cosa riceve e cosa calcola il motore, più la registrazione di 10 s dell'ingresso grezzo
 * (il file permette di riprodurre sul PC esattamente quello che succede sul telefono).
 */
@Composable
private fun TunerDiagnostics(host: PlayerHost, tc: TunerController) {
    var expanded by rememberSaveable { mutableStateOf(true) }
    val d = tc.diag()
    LaunchedEffect(tc.recordingReady) { if (tc.recordingReady) host.saveTunerRecording() }
    NeuWell(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                Modifier.fillMaxWidth().clickable(role = Role.Button) { expanded = !expanded },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                NeuCardTitle(T.s(R.string.diagnostics), Modifier.weight(1f))
                NeuText(if (expanded) "▴" else "▾", size = 14, alpha = 0.6f)
            }
            if (expanded) {
                // Righe con numeri che cambiano più volte al secondo: ognuna riserva lo spazio della sua versione più lunga
                // (anche su due righe), così il pannello non cambia altezza a ogni analisi.
                NeuText(
                    T.s(R.string.level_0_db, if (tc.levelDb > -200f) fmt(tc.levelDb, 0) else "—") +
                        (if (d.sampleRate > 0f) "${fmt(d.sampleRate / 1000f, 1)} kHz · " else "") +
                        T.s(R.string.audio_0_s_1_analyses, fmt(d.bufferSec, 2), fmt(d.analysesPerSec, 0), fmt(d.analysisMs, 1)),
                    size = 12, alpha = 0.75f, reserveAlign = Alignment.TopStart,
                    reserve = listOf(
                        T.s(R.string.level_0_db, "−000") + "00,0 kHz · " + T.s(R.string.audio_0_s_1_analyses, "00,00", "000", "000,0"),
                    ),
                )
                val rec = d.record
                if (tc.recording) {
                    NeuText(
                        T.s(R.string.recording_0_play_as_usual, ((rec.coerceIn(0f, 1f)) * 100).roundToInt()), size = 13, weight = FontWeight.Medium,
                        reserveAlign = Alignment.TopStart, reserve = listOf(T.s(R.string.recording_0_play_as_usual, 100)),
                    )
                } else {
                    NeuButton(
                        T.s(R.string.record_0_s_input, TunerController.RECORD_SECONDS.roundToInt()),
                        { tc.startRecording() }, enabled = host.running,
                    )
                    NeuText(
                        "Per la diagnosi: suona una corda alla volta. Il file contiene solo il segnale della chitarra che arriva dalla scheda.",
                        size = 11, alpha = 0.6f,
                    )
                }
            }
        }
    }
}

/** Accordatore cromatico: una nota alla volta. L'analisi è attiva solo finché questa pagina è aperta. */
@Composable
fun TunerScreen(host: PlayerHost, landscape: Boolean, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val tc = host.tuner
    val visible = host.foreground // in secondo piano nessuno guarda l'accordatore
    LaunchedEffect(tc, visible) { while (isActive && visible) { tc.poll(); delay(33) } }

    // Niente scritte che compaiono o spariscono: l'altezza della pagina non cambia mai mentre si suona.
    val display: @Composable (Boolean) -> Unit = { compact ->
        if (!host.running) EngineOff(host)
        else MonoDisplay(tc, compact)
    }

    if (landscape) {
        Row(modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            NeuPanel(Modifier.weight(1.35f).fillMaxHeight()) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    display(true)
                }
            }
            Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                TunerHeader(tc, onClose)
                TunerControls(tc)
                TunerDiagnostics(host, tc)
            }
        }
    } else {
        Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            TunerHeader(tc, onClose)
            NeuPanel(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { display(false) }
            }
            TunerControls(tc)
            TunerDiagnostics(host, tc)
        }
    }
}

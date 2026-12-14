package org.nama2.android.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import org.nama2.android.R
import org.nama2.android.T
import org.nama2.android.playalong.Metronome
import org.nama2.android.rec.RecordingController
import kotlin.math.roundToInt

/**
 * Metronomo (DECISIONI §7z39): acceso o spento, tempo (−/+, Tap, cursore), battiti per battuta, suono, volume, accento,
 * «segui il brano». Senza brano e senza niente di registrato: il loop sul metronomo per Rec (conteggio e N battute).
 */
@Composable
internal fun MetronomeCard(rc: RecordingController) {
    val m = rc.metronome
    // a scomparsa (14/12): chiusa mostra il tempo, e se Rec partirebbe dal loop sul metronomo
    var open by rememberSaveable { mutableStateOf(false) }
    var more by rememberSaveable { mutableStateOf(false) }
    val following = m.following
    val span = (Metronome.MAX_BPM - Metronome.MIN_BPM).toFloat()
    val bpm = if (following) m.followBpm else m.bpm.toDouble()
    val meter = if (following && m.followMeter > 0) m.followMeter else m.meter
    val sessionPlays = rc.session?.isEmpty == false && !rc.playerPass
    val detail = when {
        !following -> T.s(R.string.metronome_beats_0, meter)
        sessionPlays -> T.s(R.string.metronome_follows_session)
        else -> T.s(R.string.metronome_follows_song)
    }
    val bars = if (m.loopBars == 1) T.s(R.string.metronome_one_bar) else T.s(R.string.metronome_bars_0, m.loopBars)
    val loopReady = rc.metronomeLoopAvailable && m.loopBars > 0
    NeuWell(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            NeuFoldHeader(
                T.s(R.string.metronome), open, { open = !open },
                summary = if (open) null else "${bpm.roundToInt()} BPM \u00b7 " + if (loopReady) T.s(R.string.metronome_summary_loop, bars) else detail,
            ) {
                NeuSwitch(m.on, { m.toggle() })
            }
            if (open) {
                Stepper("\u2212", "+", { m.stepBpm(-1) }, { m.stepBpm(1) }, T.s(R.string.metronome_slower), T.s(R.string.metronome_faster), !following) {
                    NeuText("${bpm.roundToInt()} BPM", size = 26, weight = FontWeight.Bold, maxLines = 1, textAlign = TextAlign.Center)
                    NeuText(detail, size = 12, alpha = 0.7f, maxLines = 2, textAlign = TextAlign.Center)
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    NeuButton(T.s(R.string.metronome_tap), { m.tap() }, enabled = !following)
                    Box(Modifier.weight(1f))
                    NeuButton(T.s(if (more) R.string.metronome_less else R.string.metronome_more), { more = !more }, height = 36.dp)
                }
                if (more) {
                    NeuSlider(
                        fraction = (m.bpm - Metronome.MIN_BPM) / span,
                        onPreview = { m.chooseBpm(Metronome.MIN_BPM + (it * span).roundToInt()) },
                        onCommit = { m.chooseBpm(Metronome.MIN_BPM + (it * span).roundToInt()) },
                        modifier = Modifier.fillMaxWidth(), enabled = !following, description = T.s(R.string.metronome_tempo), valueText = "${m.bpm} BPM",
                    )
                    Row(Modifier.alpha(if (following) 0.45f else 1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        NeuLabel(T.s(R.string.metronome_beats), Modifier.width(80.dp))
                        NeuMiniChoice(Metronome.METERS.map { "$it" }, Metronome.METERS.indexOf(m.meter).coerceAtLeast(0), { m.chooseMeter(Metronome.METERS[it]) })
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        NeuLabel(T.s(R.string.metronome_sound), Modifier.width(80.dp))
                        NeuMiniChoice(
                            listOf(T.s(R.string.metronome_click), T.s(R.string.metronome_wood), T.s(R.string.metronome_hat)), m.sound, { m.chooseSound(it) },
                        )
                    }
                    NeuSlider(
                        fraction = m.volume, onPreview = { m.chooseVolume(it, false) }, onCommit = { m.chooseVolume(it, true) },
                        modifier = Modifier.fillMaxWidth(), description = T.s(R.string.metronome_volume), valueText = "${(m.volume * 100).roundToInt()}%",
                    )
                    NeuSwitchRow(T.s(R.string.metronome_accent), m.accent, { m.chooseAccent(it) })
                    NeuSwitchRow(T.s(R.string.metronome_follow), m.followSong, { m.chooseFollow(it) }, caption = T.s(R.string.metronome_follow_hint))
                }
                // loop sul metronomo: senza brano e con la sessione ancora vuota (§7z39)
                if (rc.metronomeLoopAvailable) {
                    NeuLabel(T.s(R.string.metronome_loop))
                    NeuMiniChoice(
                        Metronome.LOOP_BARS.map { if (it == 0) "\u2014" else "$it" }, Metronome.LOOP_BARS.indexOf(m.loopBars).coerceAtLeast(0),
                        { if (!rc.recording) m.chooseLoopBars(Metronome.LOOP_BARS[it]) },
                    )
                    NeuText(if (m.loopBars > 0) T.s(R.string.metronome_loop_hint, bars) else T.s(R.string.metronome_loop_off_hint), size = 12, alpha = 0.6f)
                    if (m.loopBars > 0) {
                        NeuChoiceRow(listOf(T.s(R.string.loop_rec_one), T.s(R.string.loop_rec_overdub)), rc.loopRecMode, { if (!rc.recording) rc.chooseLoopRecMode(it) })
                    }
                }
            }
        }
    }
}

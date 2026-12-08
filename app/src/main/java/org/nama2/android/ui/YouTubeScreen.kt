package org.nama2.android.ui

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import org.nama2.android.playalong.YouTubeController
import org.nama2.android.playalong.YouTubeLink
import org.nama2.android.playalong.formatTime
import kotlin.math.roundToInt
import org.nama2.android.R
import org.nama2.android.T

private val YtSkipSteps = listOf(1, 3, 5, 10)

/** Finestra per incollare il link di un video YouTube. */
@Composable
fun YouTubeLinkDialog(onOpen: (String) -> Unit, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    var text by remember { mutableStateOf("") }
    val valid = YouTubeLink.videoId(text) != null
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { DialogTitle(T.s(R.string.youtube_video)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = text, onValueChange = { text = it.take(300) },
                    label = { Text(T.s(R.string.paste_link)) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    isError = text.isNotBlank() && !valid,
                )
                NeuButton(T.s(R.string.paste_from_clipboard), {
                    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    text = cm?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(ctx)?.toString().orEmpty().take(300)
                })
                Text(
                    T.s(R.string.official_youtube_player_used_play) +
                        T.s(R.string.key_waveform_mixing_with_effects),
                    fontSize = 12.sp,
                )
            }
        },
        confirmButton = { TextButton(onClick = { onOpen(text) }, enabled = valid) { Text(T.s(R.string.open)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(T.s(R.string.cancel)) } },
    )
}

/** Pagina Player in modalità YouTube: lettore ufficiale incorporato + comandi dell'API. */
@Composable
fun YouTubeMode(host: PlayerHost, landscape: Boolean, modifier: Modifier = Modifier) {
    val yt = host.youtube
    var asking by remember { mutableStateOf(false) }
    if (asking) YouTubeLinkDialog(onOpen = { if (yt.open(it)) asking = false }, onDismiss = { asking = false })

    val video: @Composable (Modifier) -> Unit = { m ->
        Box(m.clip(RoundedCornerShape(14.dp))) {
            AndroidView(factory = { ctx -> yt.view(ctx) }, modifier = Modifier.fillMaxSize())
        }
    }
    val header: @Composable () -> Unit = {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f)) {
                NeuCardTitle("YouTube", maxLines = 1)
                NeuMeta(yt.error ?: if (!yt.ready) T.s(R.string.loading) else if (yt.buffering) T.s(R.string.waiting_for_data_2) else T.s(R.string.official_player))
            }
            NeuButton(T.s(R.string.change_link), { asking = true })
            NeuButton(T.s(R.string.tracks), { yt.close() })
        }
    }
    // se il lettore non parte: cosa è successo e due vie d'uscita
    val problem: @Composable () -> Unit = {
        if (yt.error != null) {
            NeuWell(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    NeuText(yt.error ?: "", size = 13, weight = FontWeight.Medium, textAlign = TextAlign.Start)
                    if (yt.detail.isNotBlank()) NeuText(yt.detail, size = 11, alpha = 0.6f, textAlign = TextAlign.Start)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        NeuButton(T.s(R.string.retry), { yt.retry() })
                        NeuButton(T.s(R.string.open_in_youtube), { yt.openExternally() })
                    }
                }
            }
        }
    }
    val controls: @Composable () -> Unit = {
        YtPosition(yt)
        YtTransport(yt)
        NeuWell(Modifier.fillMaxWidth()) { Box(Modifier.padding(14.dp)) { YtLoop(yt) } }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            NeuSection(T.s(R.string.speed), Modifier.padding(start = 4.dp))
            NeuChoiceRow(yt.rates.map { "${(it * 100).roundToInt()} %" }, yt.rates.indexOfFirst { it == yt.rate }.coerceAtLeast(0), { yt.chooseRate(yt.rates[it]) })
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            NeuLabel("Volume", Modifier.padding(start = 4.dp))
            NeuSlider(
                fraction = yt.volume / 100f, onPreview = { yt.chooseVolume((it * 100).roundToInt()) }, onCommit = { yt.chooseVolume((it * 100).roundToInt()) },
                modifier = Modifier.weight(1f), description = "Volume", valueText = "${yt.volume} %",
            )
        }
        NeuText(
            T.s(R.string.video_comes_out_phone_with) +
                T.s(R.string.arent_available_because_youtube_doesnt) +
                T.s(R.string.may_click_when_jumps_back),
            Modifier.padding(horizontal = 4.dp), size = 12, alpha = 0.6f, textAlign = TextAlign.Start,
        )
    }

    if (landscape) {
        Row(modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                header()
                video(Modifier.fillMaxWidth().aspectRatio(16f / 9f))
                problem()
            }
            Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) { controls() }
        }
    } else {
        Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            header()
            video(Modifier.fillMaxWidth().aspectRatio(16f / 9f))
            problem()
            controls()
        }
    }
}

@Composable
private fun YtPosition(yt: YouTubeController) {
    var preview by remember { mutableStateOf<Float?>(null) }
    val total = yt.duration
    val frac = preview ?: if (total > 0) (yt.position / total).toFloat().coerceIn(0f, 1f) else 0f
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        NeuSlider(
            fraction = frac, onPreview = { preview = it }, onCommit = { preview = null; yt.seek(it * total) },
            enabled = yt.ready && total > 0, description = T.s(R.string.position_in_video), valueText = formatTime(yt.position, false),
        )
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
            NeuText(formatTime(if (preview != null) preview!! * total else yt.position), Modifier.weight(1f), size = 13, weight = FontWeight.Medium)
            NeuText(formatTime(total, false), size = 13, alpha = 0.6f)
        }
    }
}

@Composable
private fun YtTransport(yt: YouTubeController) {
    val has = yt.ready
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            NeuButton("−${yt.skipStep} s", { yt.skip(-1) }, Modifier.width(92.dp), enabled = has)
            NeuIconButton(
                if (yt.playing) NavKind.PAUSE else NavKind.PLAY, { yt.togglePlay() },
                size = 60.dp, description = if (yt.playing) T.s(R.string.pause) else "Play", active = yt.playing, enabled = has,
            )
            NeuButton("+${yt.skipStep} s", { yt.skip(1) }, Modifier.width(92.dp), enabled = has)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            NeuLabel(T.s(R.string.skip), Modifier.padding(end = 10.dp))
            NeuChoiceRow(YtSkipSteps.map { "$it s" }, YtSkipSteps.indexOf(yt.skipStep).coerceAtLeast(0), { yt.chooseSkipStep(YtSkipSteps[it]) }, Modifier.width(260.dp))
        }
    }
}

@Composable
private fun YtLoop(yt: YouTubeController) {
    val has = yt.ready
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            NeuButton("A", { yt.markA() }, Modifier.width(52.dp), enabled = has, primary = yt.loopA != null)
            NeuButton("B", { yt.markB() }, Modifier.width(52.dp), enabled = has && yt.loopA != null, primary = yt.loopB != null)
            NeuIconButton(NavKind.LOOP, { yt.toggleLoop() }, size = 44.dp, description = "Loop A-B",
                active = yt.loopOn, enabled = yt.loopA != null && yt.loopB != null)
            Column(Modifier.weight(1f)) {
                NeuLabel("Loop A-B")
                NeuText(
                    if (yt.loopA == null && yt.loopB == null) T.s(R.string.press_b_while_listening)
                    else "${yt.loopA?.let { formatTime(it) } ?: "—"} → ${yt.loopB?.let { formatTime(it) } ?: "—"}",
                    size = 13, maxLines = 1,
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            NeuButton(T.s(R.string.go), { yt.goToA() }, enabled = yt.loopA != null)
            NeuButton(T.s(R.string.clear), { yt.clearLoop() }, enabled = yt.loopA != null || yt.loopB != null)
        }
    }
}

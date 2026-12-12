package org.nama2.android.ui

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.nama2.android.playalong.YouTubeAudio
import org.nama2.android.playalong.YouTubeLink
import org.nama2.android.R
import org.nama2.android.T

/**
 * Finestra per incollare il link di un video YouTube: il video passa dal motore del Player come un brano importato
 * (tonalità, velocità, onda, loop A-B). Una casella chiede se scaricare anche le immagini (mute, al passo del motore) e
 * una se tenerne una copia nell'app; sotto, le basi già salvate
 * (si riaprono anche offline) con «Elimina».
 */
@Composable
fun YouTubeLinkDialog(
    onOpen: (link: String, save: Boolean, video: Boolean) -> Unit,
    onOpenSaved: (id: String, hasVideo: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val ctx = LocalContext.current
    var text by remember { mutableStateOf("") }
    var save by remember { mutableStateOf(true) }
    var video by remember { mutableStateOf(true) }
    var saved by remember { mutableStateOf(YouTubeAudio.saved(ctx)) }
    val valid = YouTubeLink.videoId(text) != null
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { DialogTitle(T.s(R.string.youtube_video)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = text, onValueChange = { text = it.take(300) },
                    label = { Text(T.s(R.string.paste_link)) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    isError = text.isNotBlank() && !valid,
                )
                NeuButton(T.s(R.string.paste_from_clipboard), {
                    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    text = cm?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(ctx)?.toString().orEmpty().take(300)
                })
                Text(T.s(R.string.youtube_engine_note), fontSize = 12.sp)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = save, onCheckedChange = { save = it })
                    Text(T.s(R.string.youtube_keep_copy), fontSize = 13.sp)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = video, onCheckedChange = { video = it })
                    Text(T.s(R.string.youtube_with_video), fontSize = 13.sp)
                }
                if (saved.isNotEmpty()) {
                    Text(T.s(R.string.youtube_saved_tracks), fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    for (b in saved) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = { onOpenSaved(b.id, b.hasVideo) }, modifier = Modifier.weight(1f)) {
                                Text(b.title + if (b.hasVideo) " · " + T.s(R.string.youtube_saved_with_video) else "", maxLines = 1, fontSize = 13.sp)
                            }
                            TextButton(onClick = { YouTubeAudio.deleteSaved(ctx, b.id); saved = YouTubeAudio.saved(ctx) }) {
                                Text(T.s(R.string.delete))
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onOpen(text, save, video) }, enabled = valid) { Text(T.s(R.string.youtube_open_in_player)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(T.s(R.string.cancel)) } },
    )
}

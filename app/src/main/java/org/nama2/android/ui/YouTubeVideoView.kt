package org.nama2.android.ui

import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import org.nama2.android.playalong.PlayerController
import org.nama2.android.playalong.VideoFollower

/** Immagini mute della base da YouTube, al passo del motore (velocità, salti e loop compresi). Niente se non c'è video. */
@Composable
fun YouTubeVideoView(pc: PlayerController, modifier: Modifier = Modifier) {
    val file = pc.videoFile ?: return
    val follower = remember(file) { VideoFollower(file) }
    DisposableEffect(follower) { onDispose { follower.release() } }
    LaunchedEffect(follower) {
        while (isActive) {
            follower.sync(pc.position, pc.playingNative && !pc.buffering && !pc.complete, pc.speed)
            delay(100)
        }
    }
    AndroidView(
        factory = { ctx -> follower.createView(ctx) },
        modifier = modifier.fillMaxWidth().aspectRatio(follower.ratio),
    )
}

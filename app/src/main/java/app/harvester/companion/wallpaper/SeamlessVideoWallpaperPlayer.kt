package app.harvester.companion.wallpaper

import android.net.Uri
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import app.harvester.companion.UHLog

/**
 * Hardware-accelerated single-player motion wallpaper surface.
 *
 * Uses native `Player.REPEAT_MODE_ONE` on a single hardware decoder so loops execute at full
 * display cadence without concurrent MediaCodec contention, coroutine loop polling, or seek stalls.
 */
@Composable
fun SeamlessVideoWallpaperPlayer(
    mediaUri: Uri,
    clipBounds: VideoClipBounds? = null,
    isPlaying: Boolean = true,
    transform: WallpaperTransform = WallpaperTransform.Identity,
    initialVideoWidth: Int = 0,
    initialVideoHeight: Int = 0,
    initialRotationDegrees: Int = 0,
    @Suppress("UNUSED_PARAMETER")
    enableCrossfadeLoop: Boolean = false,
    modifier: Modifier = Modifier,
    onVideoAspectResolved: ((Float) -> Unit)? = null,
    onFirstFrameRendered: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val latestOnFirstFrame by rememberUpdatedState(onFirstFrameRendered)
    val latestOnAspect by rememberUpdatedState(onVideoAspectResolved)

    val mediaItem = remember(mediaUri, clipBounds) {
        WallpaperPlaybackController.buildMediaItem(mediaUri, clipBounds)
    }

    val player = remember(mediaUri, clipBounds) {
        WallpaperPlaybackController.createWallpaperExoPlayer(
            context = context,
            repeatOne = true,
        )
    }

    DisposableEffect(player, mediaItem) {
        val listener = object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                UHLog.e("video", "Wallpaper video player error: ${error.message}")
            }
        }
        player.addListener(listener)
        player.setMediaItem(mediaItem)
        player.prepare()

        onDispose {
            player.removeListener(listener)
            player.stop()
            player.release()
        }
    }

    // Play only while Home is visible and active; pause instantaneously off Home or when editing.
    LaunchedEffect(player, isPlaying) {
        if (isPlaying) {
            player.repeatMode = Player.REPEAT_MODE_ONE
            player.playWhenReady = true
            player.play()
        } else {
            player.playWhenReady = false
            player.pause()
        }
    }

    WallpaperVideoSurface(
        exoPlayer = player,
        contentScale = ContentScale.Crop,
        transform = transform,
        initialVideoWidth = initialVideoWidth,
        initialVideoHeight = initialVideoHeight,
        initialRotationDegrees = initialRotationDegrees,
        onVideoAspectResolved = { aspect -> latestOnAspect?.invoke(aspect) },
        onFirstFrameRendered = { latestOnFirstFrame?.invoke() },
        modifier = modifier.fillMaxSize(),
    )
}

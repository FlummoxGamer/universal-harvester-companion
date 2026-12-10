package app.harvester.companion.wallpaper

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.PowerManager
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import app.harvester.companion.UHLog
import java.io.File

// --- Section: SeamlessVideoWallpaperPlayer ---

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

// --- Section: WallpaperPlaybackController ---

/**
 * Playback & power-management utilities for motion wallpapers:
 * - Always silent with audio & text tracks disabled in TrackSelectionParameters (zero audio-clock
 *   sync jitter and zero audio-focus stealing so music/podcasts keep playing).
 * - Native frame cadence without artificial 30fps pulldown override so playback stays butter-smooth
 *   across 60Hz/90Hz/120Hz displays.
 * - Non-destructive MediaItem.ClippingConfiguration support for trimmed clips.
 * - Real-time Battery Saver observer (`PowerManager.isPowerSaveMode`).
 */
object WallpaperPlaybackController {

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    fun createWallpaperExoPlayer(
        context: Context,
        scalingMode: Int = C.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING,
        repeatOne: Boolean = true,
    ): ExoPlayer {
        val renderersFactory = DefaultRenderersFactory(context)
            .setEnableDecoderFallback(true)
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                /* minBufferMs = */ 3000,
                /* maxBufferMs = */ 12000,
                /* bufferForPlaybackMs = */ 120,
                /* bufferForPlaybackAfterRebufferMs = */ 300,
            )
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()

        return ExoPlayer.Builder(context, renderersFactory)
            .setLoadControl(loadControl)
            .setAudioAttributes(AudioAttributes.DEFAULT, /* handleAudioFocus = */ false)
            .setPauseAtEndOfMediaItems(false)
            .setVideoChangeFrameRateStrategy(C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_ONLY_IF_SEAMLESS)
            .build()
            .apply {
                volume = 0f
                repeatMode = if (repeatOne) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
                videoScalingMode = scalingMode
                trackSelectionParameters = trackSelectionParameters
                    .buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                    .build()
            }
    }

    /**
     * Builds an ExoPlayer [MediaItem], applying non-destructive [clipBounds] when trimmed.
     */
    fun buildMediaItem(uri: Uri, clipBounds: VideoClipBounds? = null): MediaItem {
        val builder = MediaItem.Builder().setUri(uri)
        if (clipBounds != null && clipBounds.isValid) {
            builder.setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder()
                    .setStartPositionMs(clipBounds.startMs.coerceAtLeast(0L))
                    .setEndPositionMs(clipBounds.endMs)
                    .build()
            )
        }
        return builder.build()
    }

    fun isPowerSaveMode(context: Context): Boolean {
        return try {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            pm?.isPowerSaveMode == true
        } catch (_: Exception) {
            false
        }
    }
}

/**
 * Observes Android Battery Saver state in real time so motion wallpapers pause seamlessly
 * into their crisp static poster frame while Power Save mode is active.
 */
@Composable
fun rememberPowerSaveMode(): State<Boolean> {
    val context = LocalContext.current
    val state = remember(context) {
        mutableStateOf(WallpaperPlaybackController.isPowerSaveMode(context))
    }

    DisposableEffect(context) {
        state.value = WallpaperPlaybackController.isPowerSaveMode(context)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                state.value = WallpaperPlaybackController.isPowerSaveMode(context)
            }
        }
        val filter = IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
        try {
            ContextCompat.registerReceiver(
                context,
                receiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
        } catch (_: Exception) {
        }
        onDispose {
            try {
                context.unregisterReceiver(receiver)
            } catch (_: Exception) {
            }
        }
    }

    return state
}

// --- Section: WallpaperVideoProbeHelper ---

internal object WallpaperVideoProbeHelper {

    val SUPPORTED_VIDEO_EXTENSIONS = setOf("mp4", "webm", "mkv", "mov", "avi", "3gp", "m4v")

    fun probeVideo(path: String): WallpaperMediaProcessor.VideoProbe {
        var width = 0
        var height = 0
        var rotation = 0
        var durationSec = 15f
        var fps = 30f
        var bitrate = 0L
        var hasVideoTrack = false

        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(path)
            width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            val durMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 15_000L
            durationSec = (durMs / 1000f).coerceAtLeast(1f)
            bitrate = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toLongOrNull() ?: 0L
            fps = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE)?.toFloatOrNull() ?: 30f
            if (width > 0 && height > 0) hasVideoTrack = true
        } catch (_: Exception) {
        } finally {
            try { retriever.release() } catch (_: Exception) {}
        }

        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(path)
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val trackMime = format.getString(MediaFormat.KEY_MIME).orEmpty().lowercase()
                if (trackMime.startsWith("video/")) {
                    hasVideoTrack = true
                    if (format.containsKey(MediaFormat.KEY_FRAME_RATE)) {
                        val extractedFps = try {
                            format.getInteger(MediaFormat.KEY_FRAME_RATE).toFloat()
                        } catch (_: Exception) {
                            try { format.getFloat(MediaFormat.KEY_FRAME_RATE) } catch (_: Exception) { fps }
                        }
                        if (extractedFps > 0f) fps = extractedFps
                    }
                    if (width == 0 && format.containsKey(MediaFormat.KEY_WIDTH)) {
                        width = format.getInteger(MediaFormat.KEY_WIDTH)
                    }
                    if (height == 0 && format.containsKey(MediaFormat.KEY_HEIGHT)) {
                        height = format.getInteger(MediaFormat.KEY_HEIGHT)
                    }
                    if (rotation == 0 && format.containsKey(MediaFormat.KEY_ROTATION)) {
                        rotation = format.getInteger(MediaFormat.KEY_ROTATION)
                    }
                    break
                }
            }
        } catch (_: Exception) {
        } finally {
            try { extractor.release() } catch (_: Exception) {}
        }

        return WallpaperMediaProcessor.VideoProbe(
            width = width,
            height = height,
            rotationDegrees = rotation,
            durationSec = durationSec,
            fps = fps,
            bitrateBps = bitrate,
            hasVideoTrack = hasVideoTrack,
        )
    }

    fun readRotationDegrees(ctx: Context, uri: Uri, format: MediaFormat): Int {
        if (format.containsKey(MediaFormat.KEY_ROTATION)) {
            return try {
                format.getInteger(MediaFormat.KEY_ROTATION)
            } catch (_: Exception) {
                0
            }
        }
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(ctx, uri)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
        } catch (_: Exception) {
            0
        } finally {
            try { retriever.release() } catch (_: Exception) {}
        }
    }

    fun queryUriSize(ctx: Context, uri: Uri): Long {
        return try {
            ctx.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
        } catch (_: Exception) {
            -1L
        }
    }

    fun hasVideoMagicBytes(file: File): Boolean {
        return try {
            val header = ByteArray(16)
            val count = file.inputStream().use { it.read(header) }
            if (count < 12) return false
            if (header[4] == 'f'.code.toByte() && header[5] == 't'.code.toByte() &&
                header[6] == 'y'.code.toByte() && header[7] == 'p'.code.toByte()
            ) {
                val brand = String(header, 8, 4, Charsets.US_ASCII).lowercase()
                return brand !in setOf("heic", "heix", "hevc", "hevx", "mif1", "msf1", "avif", "avis")
            }
            if (header[0] == 0x1A.toByte() && header[1] == 0x45.toByte() &&
                header[2] == 0xDF.toByte() && header[3] == 0xA3.toByte()
            ) {
                return true
            }
            header[0] == 'R'.code.toByte() && header[1] == 'I'.code.toByte() &&
                header[2] == 'F'.code.toByte() && header[3] == 'F'.code.toByte() &&
                header[8] == 'A'.code.toByte() && header[9] == 'V'.code.toByte() &&
                header[10] == 'I'.code.toByte()
        } catch (_: Exception) {
            false
        }
    }

    fun detectVideoExtensionFromMagicBytes(file: File, fallback: String): String {
        val safeFallback = fallback.lowercase().takeIf { it in SUPPORTED_VIDEO_EXTENSIONS } ?: "mp4"
        return try {
            val h = ByteArray(64)
            val n = file.inputStream().use { it.read(h) }
            if (n < 12) return safeFallback
            if (h[4] == 'f'.code.toByte() && h[5] == 't'.code.toByte() &&
                h[6] == 'y'.code.toByte() && h[7] == 'p'.code.toByte()
            ) {
                val brand = String(h, 8, 4, Charsets.US_ASCII).lowercase()
                return when {
                    brand.startsWith("qt") -> "mov"
                    brand.startsWith("3gp") -> "3gp"
                    brand.startsWith("m4v") -> "m4v"
                    else -> "mp4"
                }
            }
            if (h[0] == 0x1A.toByte() && h[1] == 0x45.toByte() &&
                h[2] == 0xDF.toByte() && h[3] == 0xA3.toByte()
            ) {
                val ascii = String(h, 0, n, Charsets.ISO_8859_1).lowercase()
                return if (ascii.contains("webm")) "webm" else "mkv"
            }
            if (h[0] == 'R'.code.toByte() && h[1] == 'I'.code.toByte() &&
                h[2] == 'F'.code.toByte() && h[3] == 'F'.code.toByte() &&
                h[8] == 'A'.code.toByte() && h[9] == 'V'.code.toByte() &&
                h[10] == 'I'.code.toByte()
            ) {
                return "avi"
            }
            safeFallback
        } catch (_: Exception) {
            safeFallback
        }
    }

    fun guessVideoExtensionFromUri(ctx: Context, uri: Uri): String {
        val mime = ctx.contentResolver.getType(uri).orEmpty().lowercase()
        return when {
            mime.contains("mp4") -> "mp4"
            mime.contains("webm") -> "webm"
            mime.contains("x-matroska") || mime.contains("mkv") -> "mkv"
            mime.contains("quicktime") -> "mov"
            mime.contains("3gpp") -> "3gp"
            mime.contains("avi") -> "avi"
            else -> {
                val pathExt = uri.lastPathSegment?.substringAfterLast('.', "")?.lowercase().orEmpty()
                if (pathExt in SUPPORTED_VIDEO_EXTENSIONS) pathExt else "mp4"
            }
        }
    }

    fun generateVideoPosterBitmap(videoPath: String, timeMs: Long = 0L): Bitmap? {
        val retriever = MediaMetadataRetriever()
        val timeUs = (timeMs.coerceAtLeast(0L)) * 1000L
        return try {
            retriever.setDataSource(videoPath)
            retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: retriever.getFrameAtTime(timeUs + 500_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: retriever.getFrameAtTime(0L)
        } catch (_: Exception) {
            null
        } finally {
            try { retriever.release() } catch (_: Exception) {}
        }
    }
}

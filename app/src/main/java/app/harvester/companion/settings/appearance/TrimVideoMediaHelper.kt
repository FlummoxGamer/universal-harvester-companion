package app.harvester.companion.settings.appearance

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Handler
import app.harvester.companion.UHLog
import app.harvester.companion.WallpaperStore
import app.harvester.companion.wallpaper.WallpaperMediaProcessor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class VideoMeta(
    val durationSec: Float,
    val width: Int,
    val height: Int,
    val rotationDegrees: Int,
)

internal fun readVideoMeta(context: Context, uri: Uri): VideoMeta {
    val retriever = MediaMetadataRetriever()
    try {
        retriever.setDataSource(context, uri)
        val durMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        val w = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
        val h = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
        val rot = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
        return VideoMeta((durMs / 1000f).coerceAtLeast(1f), w, h, rot)
    } catch (_: Exception) {
        return VideoMeta(15f, 0, 0, 0)
    } finally {
        try {
            retriever.release()
        } catch (_: Exception) {
        }
    }
}

internal fun extractTrimWindowFrames(
    context: Context,
    uri: Uri,
    windowStartSec: Float,
    windowSpanSec: Float,
): List<Bitmap> {
    val frames = mutableListOf<Bitmap>()
    val retriever = MediaMetadataRetriever()
    try {
        retriever.setDataSource(context, uri)
        val numFrames = 12
        val interval = (windowSpanSec / numFrames).coerceAtLeast(0.25f)
        for (i in 0 until numFrames) {
            val timeUs = ((windowStartSec + i * interval) * 1_000_000f).toLong().coerceAtLeast(0L)
            val bmp = retriever.getScaledFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 144, 144)
            if (bmp != null) frames.add(bmp)
        }
    } catch (_: Exception) {
    } finally {
        try {
            retriever.release()
        } catch (_: Exception) {
        }
    }
    return frames
}

internal fun launchTrimVideoSave(
    context: Context,
    scope: CoroutineScope,
    mainHandler: Handler,
    videoUri: Uri,
    startSec: Float?,
    clipDuration: Float?,
    loopMode: app.harvester.companion.wallpaper.WallpaperLoopMode = app.harvester.companion.wallpaper.WallpaperLoopMode.STANDARD,
    cancelToken: WallpaperMediaProcessor.TrimCancellationToken,
    onProgress: (Float) -> Unit,
    onStageChanged: (String) -> Unit,
    onComplete: (finalPath: String?, errorMessage: String?) -> Unit,
): Job {
    return scope.launch(Dispatchers.IO) {
        try {
            val finalPath = WallpaperStore.saveLocalVideo(
                ctx = context,
                uri = videoUri,
                startSec = startSec,
                durationSec = clipDuration,
                loopMode = loopMode,
                onProgress = { pct ->
                    mainHandler.post {
                        if (!cancelToken.isCancelled) {
                            onProgress(pct.coerceIn(0.08f, 1f))
                        }
                    }
                },
                onStageChanged = { stage ->
                    mainHandler.post {
                        if (!cancelToken.isCancelled) {
                            onStageChanged(stage)
                        }
                    }
                },
                cancelToken = cancelToken,
            )
            withContext(Dispatchers.Main) {
                val err = if (finalPath == null && !cancelToken.isCancelled) {
                    "Could not trim this video"
                } else null
                onComplete(finalPath, err)
            }
        } catch (e: Exception) {
            UHLog.e("video", "Trim import exception: ${e.message}")
            withContext(Dispatchers.Main) {
                val err = if (!cancelToken.isCancelled) "Error trimming video" else null
                onComplete(null, err)
            }
        }
    }
}

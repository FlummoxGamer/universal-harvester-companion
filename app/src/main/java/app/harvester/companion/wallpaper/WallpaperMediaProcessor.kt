package app.harvester.companion.wallpaper

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import app.harvester.companion.UHLog
import com.arthenica.ffmpegkit.FFmpegKit
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.max

enum class WallpaperLoopMode {
    STANDARD,
    SEAMLESS_FADE,
    BOOMERANG,
}

/**
 * Zero-reencode, zero-loss media pipeline facade for static and motion wallpapers.
 */
object WallpaperMediaProcessor {

    data class VideoProbe(
        val width: Int,
        val height: Int,
        val rotationDegrees: Int,
        val durationSec: Float,
        val fps: Float,
        val bitrateBps: Long,
        val hasVideoTrack: Boolean,
    ) {
        val maxDim: Int get() = max(width, height)

        val displayWidth: Int
            get() = if (rotationDegrees == 90 || rotationDegrees == 270) height else width

        val displayHeight: Int
            get() = if (rotationDegrees == 90 || rotationDegrees == 270) width else height

        val aspectRatio: Float
            get() = if (displayWidth > 0 && displayHeight > 0) {
                displayWidth.toFloat() / displayHeight.toFloat()
            } else 0f
    }

    data class TrimmedVideoResult(
        val file: File,
        val fineClipBounds: VideoClipBounds? = null,
    )

    class TrimCancellationToken {
        private val cancelled = AtomicBoolean(false)
        private val activeSessionId = AtomicLong(-1L)

        val isCancelled: Boolean
            get() = cancelled.get()

        internal fun attachSession(sessionId: Long) {
            activeSessionId.set(sessionId)
            if (cancelled.get()) {
                try { FFmpegKit.cancel(sessionId) } catch (_: Exception) {}
            }
        }

        internal fun clearSession(sessionId: Long) {
            activeSessionId.compareAndSet(sessionId, -1L)
        }

        fun cancel() {
            if (cancelled.compareAndSet(false, true)) {
                val sid = activeSessionId.getAndSet(-1L)
                if (sid >= 0L) {
                    try { FFmpegKit.cancel(sid) } catch (_: Exception) {}
                }
            }
        }
    }

    val SUPPORTED_VIDEO_EXTENSIONS = WallpaperVideoProbeHelper.SUPPORTED_VIDEO_EXTENSIONS

    fun importLocalImageLossless(ctx: Context, uri: Uri, destDir: File): File? =
        WallpaperImageProcessor.importLocalImageLossless(ctx, uri, destDir)

    fun finalizeRemoteImageLossless(
        srcFile: File,
        destDir: File,
        hash: String,
        contentType: String = "",
        url: String = "",
    ): File? = WallpaperImageProcessor.finalizeRemoteImageLossless(srcFile, destDir, hash, contentType, url)

    fun importLocalVideoVerbatim(
        ctx: Context,
        uri: Uri,
        destDir: File,
        onProgress: ((Float) -> Unit)? = null,
        cancelToken: TrimCancellationToken? = null,
    ): File? = WallpaperVideoMuxer.importLocalVideoVerbatim(ctx, uri, destDir, onProgress, cancelToken)

    fun importLocalVideoTrimmedLossless(
        ctx: Context,
        uri: Uri,
        destDir: File,
        startMs: Long,
        endMs: Long,
        loopMode: WallpaperLoopMode = WallpaperLoopMode.STANDARD,
        onProgress: ((Float) -> Unit)? = null,
        onStageChanged: ((String) -> Unit)? = null,
        cancelToken: TrimCancellationToken? = null,
    ): TrimmedVideoResult? {
        val safeStartMs = startMs.coerceAtLeast(0L)
        val safeEndMs = endMs.coerceAtLeast(safeStartMs + 500L)
        if (cancelToken?.isCancelled == true) return null

        if (loopMode != WallpaperLoopMode.STANDARD) {
            val stageTitle = when (loopMode) {
                WallpaperLoopMode.SEAMLESS_FADE -> "Baking seamless loop…"
                WallpaperLoopMode.BOOMERANG -> "Baking boomerang loop…"
                WallpaperLoopMode.STANDARD -> "Cutting lossless clip…"
            }
            onStageChanged?.invoke(stageTitle)
            onProgress?.invoke(0.14f)
            WallpaperVideoFfmpegTrimmer.bakeLoopFromUriAsync(
                ctx = ctx,
                uri = uri,
                destDir = destDir,
                startMs = safeStartMs,
                endMs = safeEndMs,
                loopMode = loopMode,
                onProgress = onProgress,
                cancelToken = cancelToken,
            )?.let { baked ->
                if (cancelToken?.isCancelled == true) {
                    baked.delete()
                    return null
                }
                onProgress?.invoke(0.95f)
                return TrimmedVideoResult(file = baked, fineClipBounds = null)
            }
            if (cancelToken?.isCancelled == true) return null
            UHLog.w("video_warn", "Loop bake skipped/failed for $loopMode; falling back to standard clip import.")
        }

        onStageChanged?.invoke("Cutting lossless clip…")
        onProgress?.invoke(0.12f)

        WallpaperVideoMuxer.muxTrimFromUri(ctx, uri, destDir, safeStartMs, safeEndMs, onProgress, cancelToken)?.let { result ->
            if (cancelToken?.isCancelled == true) {
                result.file.delete()
                return null
            }
            onProgress?.invoke(0.95f)
            return result
        }
        if (cancelToken?.isCancelled == true) return null

        UHLog.w("video_warn", "Tier 1 MediaMuxer trim skipped/unsupported; running Tier 2 lossless stream-copy.")
        onStageChanged?.invoke("Fast lossless stream-copy…")
        onProgress?.invoke(0.16f)
        WallpaperVideoFfmpegTrimmer.streamCopyTrimFromUriAsync(
            ctx, uri, destDir, safeStartMs, safeEndMs, onProgress, cancelToken,
        )?.let { file ->
            if (cancelToken?.isCancelled == true) {
                file.delete()
                return null
            }
            onProgress?.invoke(0.95f)
            return TrimmedVideoResult(file = file, fineClipBounds = null)
        }
        if (cancelToken?.isCancelled == true) return null

        UHLog.w("video_warn", "Tier 2 stream-copy failed; running Tier 3 ultrafast compatibility encode.")
        onStageChanged?.invoke("Optimizing video format…")
        onProgress?.invoke(0.18f)
        WallpaperVideoFfmpegTrimmer.reencodeTrimFromUriAsync(
            ctx, uri, destDir, safeStartMs, safeEndMs, onProgress, cancelToken,
        )?.let { file ->
            if (cancelToken?.isCancelled == true) {
                file.delete()
                return null
            }
            onProgress?.invoke(0.95f)
            return TrimmedVideoResult(file = file, fineClipBounds = null)
        }

        return null
    }

    fun finalizeRemoteVideoVerbatim(
        srcFile: File,
        destDir: File,
        hash: String,
        url: String = "",
    ): File? = WallpaperVideoMuxer.finalizeRemoteVideoVerbatim(srcFile, destDir, hash, url)

    fun getImageAspectRatio(path: String): Float = WallpaperImageProcessor.getImageAspectRatio(path)

    fun probeVideo(path: String): VideoProbe = WallpaperVideoProbeHelper.probeVideo(path)

    fun isValidImageFile(file: File): Boolean = WallpaperImageProcessor.isValidImageFile(file)

    fun hasVideoMagicBytes(file: File): Boolean = WallpaperVideoProbeHelper.hasVideoMagicBytes(file)

    fun detectImageExtensionFromMagicBytes(file: File): String? =
        WallpaperImageProcessor.detectImageExtensionFromMagicBytes(file)

    fun guessImageExtensionFromUri(ctx: Context, uri: Uri): String =
        WallpaperImageProcessor.guessImageExtensionFromUri(ctx, uri)

    fun guessImageExtensionFromMeta(contentType: String, urlOrPath: String): String =
        WallpaperImageProcessor.guessImageExtensionFromMeta(contentType, urlOrPath)

    fun guessVideoExtensionFromUri(ctx: Context, uri: Uri): String =
        WallpaperVideoProbeHelper.guessVideoExtensionFromUri(ctx, uri)

    fun webpPosterFormat(): Bitmap.CompressFormat = WallpaperImageProcessor.webpPosterFormat()

    fun generateVideoPosterBitmap(videoPath: String, timeMs: Long = 0L): Bitmap? =
        WallpaperVideoProbeHelper.generateVideoPosterBitmap(videoPath, timeMs)
}

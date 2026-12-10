package app.harvester.companion.wallpaper

import android.content.Context
import android.net.Uri
import app.harvester.companion.UHLog
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.FFmpegKitConfig
import com.arthenica.ffmpegkit.ReturnCode
import java.io.File
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

internal object WallpaperVideoFfmpegTrimmer {

    fun streamCopyTrimFromUriAsync(
        ctx: Context,
        uri: Uri,
        destDir: File,
        startMs: Long,
        endMs: Long,
        onProgress: ((Float) -> Unit)?,
        cancelToken: WallpaperMediaProcessor.TrimCancellationToken?,
    ): File? {
        val ext = WallpaperVideoProbeHelper.guessVideoExtensionFromUri(ctx, uri)
            .takeIf { it in setOf("mp4", "mkv", "webm", "mov", "m4v") } ?: "mp4"
        val outFile = File(destDir, "motion_${System.currentTimeMillis()}.$ext")
        val targetDurationMs = (endMs - startMs).coerceAtLeast(500L).toDouble()
        val safInput = try {
            FFmpegKitConfig.getSafParameterForRead(ctx, uri)
        } catch (_: Exception) {
            null
        } ?: return null

        val startStr = "%.3f".format(Locale.US, startMs / 1000.0)
        val durStr = "%.3f".format(Locale.US, targetDurationMs / 1000.0)
        val faststart = if (ext == "mp4" || ext == "mov" || ext == "m4v") "-movflags +faststart " else ""
        val cmd = "-y -noaccurate_seek -ss $startStr -i \"$safInput\" -t $durStr -map 0:v:0 -c:v copy -an -fflags +genpts -avoid_negative_ts make_zero $faststart\"${outFile.absolutePath}\""

        return runFfmpegAsyncWithProgress(
            cmd = cmd,
            outFile = outFile,
            targetDurationMs = targetDurationMs,
            basePct = 0.16f,
            maxPct = 0.92f,
            timeoutSeconds = 25L,
            onProgress = onProgress,
            cancelToken = cancelToken,
            verifyTrack = true,
        )
    }

    private const val HW_ENCODER_ARGS = "-c:v h264_mediacodec -b:v 6M"
    private const val SW_FALLBACK_ENCODER_ARGS = "-c:v mpeg4 -q:v 4"

    fun reencodeTrimFromUriAsync(
        ctx: Context,
        uri: Uri,
        destDir: File,
        startMs: Long,
        endMs: Long,
        onProgress: ((Float) -> Unit)?,
        cancelToken: WallpaperMediaProcessor.TrimCancellationToken?,
    ): File? {
        val outFile = File(destDir, "motion_${System.currentTimeMillis()}.mp4")
        val targetDurationMs = (endMs - startMs).coerceAtLeast(500L).toDouble()
        val safInput = try {
            FFmpegKitConfig.getSafParameterForRead(ctx, uri)
        } catch (_: Exception) {
            null
        } ?: return null

        val startStr = "%.3f".format(Locale.US, startMs / 1000.0)
        val durStr = "%.3f".format(Locale.US, targetDurationMs / 1000.0)
        val scaleFilter = "scale='min(1920,iw)':'min(1920,ih)':force_original_aspect_ratio=decrease,scale=trunc(iw/2)*2:trunc(ih/2)*2"
        val buildCmd: (String) -> String = { encoderArgs ->
            "-y -ss $startStr -i \"$safInput\" -t $durStr -map 0:v:0 $encoderArgs -pix_fmt yuv420p -vf \"$scaleFilter\" -an -movflags +faststart \"${outFile.absolutePath}\""
        }

        return runWithEncoderFallback(
            buildCmd = buildCmd,
            outFile = outFile,
            targetDurationMs = targetDurationMs,
            basePct = 0.18f,
            maxPct = 0.92f,
            timeoutSeconds = 45L,
            onProgress = onProgress,
            cancelToken = cancelToken,
        )
    }

    fun bakeLoopFromUriAsync(
        ctx: Context,
        uri: Uri,
        destDir: File,
        startMs: Long,
        endMs: Long,
        loopMode: WallpaperLoopMode,
        onProgress: ((Float) -> Unit)?,
        cancelToken: WallpaperMediaProcessor.TrimCancellationToken?,
    ): File? {
        if (loopMode == WallpaperLoopMode.STANDARD) return null
        val safInput = try {
            FFmpegKitConfig.getSafParameterForRead(ctx, uri)
        } catch (_: Exception) {
            null
        } ?: return null

        val outFile = File(destDir, "motion_${System.currentTimeMillis()}.mp4")
        val rawDurSec = ((endMs - startMs).coerceAtLeast(1000L)) / 1000.0
        val startStr = "%.3f".format(Locale.US, startMs.coerceAtLeast(0L) / 1000.0)

        val (buildCmd, targetDurationMs) = when (loopMode) {
            WallpaperLoopMode.SEAMLESS_FADE -> {
                if (rawDurSec < 1.4) return null
                val durStr = "%.3f".format(Locale.US, rawDurSec)
                val fadeSec = (rawDurSec * 0.18).coerceIn(0.35, 0.65)
                val offsetSec = (rawDurSec - 2.0 * fadeSec).coerceAtLeast(0.20)
                val fadeStr = "%.3f".format(Locale.US, fadeSec)
                val offsetStr = "%.3f".format(Locale.US, offsetSec)
                val filter = "[0:v]scale='min(1920,iw)':'min(1920,ih)':force_original_aspect_ratio=decrease," +
                    "scale=trunc(iw/2)*2:trunc(ih/2)*2,fps=30,setpts=PTS-STARTPTS,split[v1][v2];" +
                    "[v1]trim=start=$fadeStr,setpts=PTS-STARTPTS[main];" +
                    "[v2]trim=start=0:duration=$fadeStr,setpts=PTS-STARTPTS[head];" +
                    "[main][head]xfade=transition=fade:duration=$fadeStr:offset=$offsetStr,format=yuv420p[out]"
                val builder: (String) -> String = { encoderArgs ->
                    "-y -ss $startStr -t $durStr -i \"$safInput\" -filter_complex \"$filter\" " +
                        "-map \"[out]\" $encoderArgs -an -movflags +faststart \"${outFile.absolutePath}\""
                }
                builder to ((rawDurSec - fadeSec).coerceAtLeast(0.5) * 1000.0)
            }
            WallpaperLoopMode.BOOMERANG -> {
                val cappedHalfSec = rawDurSec.coerceIn(1.0, 10.0)
                val durStr = "%.3f".format(Locale.US, cappedHalfSec)
                val filter = "[0:v]scale='min(1280,iw)':'min(1280,ih)':force_original_aspect_ratio=decrease," +
                    "scale=trunc(iw/2)*2:trunc(ih/2)*2,fps=30,setpts=PTS-STARTPTS,split[f][r];" +
                    "[r]reverse,setpts=PTS-STARTPTS[rev];" +
                    "[f][rev]concat=n=2:v=1:a=0,format=yuv420p[out]"
                val builder: (String) -> String = { encoderArgs ->
                    "-y -ss $startStr -t $durStr -i \"$safInput\" -filter_complex \"$filter\" " +
                        "-map \"[out]\" $encoderArgs -an -movflags +faststart \"${outFile.absolutePath}\""
                }
                builder to (cappedHalfSec * 2.0 * 1000.0)
            }
            WallpaperLoopMode.STANDARD -> return null
        }

        return runWithEncoderFallback(
            buildCmd = buildCmd,
            outFile = outFile,
            targetDurationMs = targetDurationMs,
            basePct = 0.14f,
            maxPct = 0.93f,
            timeoutSeconds = 60L,
            onProgress = onProgress,
            cancelToken = cancelToken,
        )
    }

    private fun runWithEncoderFallback(
        buildCmd: (String) -> String,
        outFile: File,
        targetDurationMs: Double,
        basePct: Float,
        maxPct: Float,
        timeoutSeconds: Long,
        onProgress: ((Float) -> Unit)?,
        cancelToken: WallpaperMediaProcessor.TrimCancellationToken?,
    ): File? {
        val hwResult = runFfmpegAsyncWithProgress(
            cmd = buildCmd(HW_ENCODER_ARGS),
            outFile = outFile,
            targetDurationMs = targetDurationMs,
            basePct = basePct,
            maxPct = maxPct,
            timeoutSeconds = timeoutSeconds,
            onProgress = onProgress,
            cancelToken = cancelToken,
            verifyTrack = true,
        )
        if (hwResult != null || cancelToken?.isCancelled == true) return hwResult

        UHLog.w("video_warn", "Hardware h264_mediacodec encode failed; retrying with mpeg4 fallback.")
        outFile.delete()
        return runFfmpegAsyncWithProgress(
            cmd = buildCmd(SW_FALLBACK_ENCODER_ARGS),
            outFile = outFile,
            targetDurationMs = targetDurationMs,
            basePct = basePct,
            maxPct = maxPct,
            timeoutSeconds = timeoutSeconds,
            onProgress = onProgress,
            cancelToken = cancelToken,
            verifyTrack = true,
        )
    }

    private fun runFfmpegAsyncWithProgress(
        cmd: String,
        outFile: File,
        targetDurationMs: Double,
        basePct: Float,
        maxPct: Float,
        timeoutSeconds: Long,
        onProgress: ((Float) -> Unit)?,
        cancelToken: WallpaperMediaProcessor.TrimCancellationToken?,
        verifyTrack: Boolean,
    ): File? {
        if (cancelToken?.isCancelled == true) return null
        val latch = CountDownLatch(1)
        val succeeded = AtomicBoolean(false)
        var lastPct = basePct

        val session = try {
            FFmpegKit.executeAsync(
                cmd,
                { completed ->
                    val ok = ReturnCode.isSuccess(completed.returnCode) &&
                        cancelToken?.isCancelled != true &&
                        outFile.exists() &&
                        outFile.length() > 1024L
                    succeeded.set(ok)
                    cancelToken?.clearSession(completed.sessionId)
                    latch.countDown()
                },
                null,
                { stats ->
                    val currentMs = stats.time
                    if (currentMs > 0.0 && targetDurationMs > 0.0) {
                        val frac = (currentMs / targetDurationMs).coerceIn(0.0, 1.0).toFloat()
                        val pct = (basePct + frac * (maxPct - basePct)).coerceIn(basePct, maxPct)
                        if (pct - lastPct >= 0.02f) {
                            lastPct = pct
                            onProgress?.invoke(pct)
                        }
                    }
                },
            )
        } catch (e: Exception) {
            UHLog.w("video_warn", "FFmpegKit executeAsync launch failed: ${e.message}")
            outFile.delete()
            return null
        }

        cancelToken?.attachSession(session.sessionId)

        val finishedInTime = try {
            latch.await(timeoutSeconds, TimeUnit.SECONDS)
        } catch (_: InterruptedException) {
            try { FFmpegKit.cancel(session.sessionId) } catch (_: Exception) {}
            cancelToken?.clearSession(session.sessionId)
            outFile.delete()
            return null
        }

        if (!finishedInTime) {
            UHLog.w("video_warn", "FFmpeg trim timed out after ${timeoutSeconds}s; cancelling session.")
            try { FFmpegKit.cancel(session.sessionId) } catch (_: Exception) {}
            cancelToken?.clearSession(session.sessionId)
            outFile.delete()
            return null
        }

        if (!succeeded.get() || cancelToken?.isCancelled == true) {
            outFile.delete()
            return null
        }

        if (verifyTrack) {
            val probe = WallpaperVideoProbeHelper.probeVideo(outFile.absolutePath)
            if (!probe.hasVideoTrack && probe.width <= 0 && probe.height <= 0) {
                UHLog.w("video_warn", "FFmpeg trimmed output had no valid video track; discarding.")
                outFile.delete()
                return null
            }
        }

        return outFile
    }
}

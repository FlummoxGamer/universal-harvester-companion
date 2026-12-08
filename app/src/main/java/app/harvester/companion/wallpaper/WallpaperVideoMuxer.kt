package app.harvester.companion.wallpaper

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import app.harvester.companion.UHLog
import java.io.File
import java.nio.ByteBuffer

internal object WallpaperVideoMuxer {

    fun importLocalVideoVerbatim(
        ctx: Context,
        uri: Uri,
        destDir: File,
        onProgress: ((Float) -> Unit)? = null,
        cancelToken: WallpaperMediaProcessor.TrimCancellationToken? = null,
    ): File? {
        val guessedExt = WallpaperVideoProbeHelper.guessVideoExtensionFromUri(ctx, uri)
        val tmpFile = File(destDir, "motion_${System.currentTimeMillis()}.tmp")
        return try {
            onProgress?.invoke(0.15f)
            val totalBytes = WallpaperVideoProbeHelper.queryUriSize(ctx, uri)
            ctx.contentResolver.openInputStream(uri)?.use { input ->
                tmpFile.outputStream().use { output ->
                    val buffer = ByteArray(128 * 1024)
                    var copied = 0L
                    var read: Int
                    var lastReported = 0.15f
                    while (input.read(buffer).also { read = it } != -1) {
                        if (cancelToken?.isCancelled == true) {
                            tmpFile.delete()
                            return null
                        }
                        output.write(buffer, 0, read)
                        copied += read
                        if (totalBytes > 0L) {
                            val pct = (0.15f + (copied.toFloat() / totalBytes) * 0.75f).coerceIn(0.15f, 0.90f)
                            if (pct - lastReported >= 0.03f) {
                                lastReported = pct
                                onProgress?.invoke(pct)
                            }
                        }
                    }
                }
            } ?: return null

            if (cancelToken?.isCancelled == true || !tmpFile.exists() || tmpFile.length() < 1024L) {
                tmpFile.delete()
                return null
            }

            val finalExt = WallpaperVideoProbeHelper.detectVideoExtensionFromMagicBytes(tmpFile, guessedExt)
            val destFile = File(destDir, "motion_${System.currentTimeMillis()}.$finalExt")
            if (!tmpFile.renameTo(destFile)) {
                tmpFile.copyTo(destFile, overwrite = true)
                tmpFile.delete()
            }

            val probe = WallpaperVideoProbeHelper.probeVideo(destFile.absolutePath)
            if (!probe.hasVideoTrack && probe.width <= 0 && probe.height <= 0) {
                UHLog.w("wallpaper_warn", "Imported file had no recognizable video track: ${destFile.name}")
                destFile.delete()
                return null
            }

            onProgress?.invoke(0.95f)
            destFile.takeIf { it.exists() && it.length() > 1024L }
        } catch (e: Exception) {
            UHLog.e("wallpaper_error", "importLocalVideoVerbatim failed: ${e.message}")
            tmpFile.delete()
            null
        }
    }

    fun finalizeRemoteVideoVerbatim(
        srcFile: File,
        destDir: File,
        hash: String,
        url: String = "",
    ): File? {
        if (!srcFile.exists() || srcFile.length() < 1024L) return null
        val urlExt = url.substringBefore('?').substringAfterLast('.', "").lowercase()
            .takeIf { it in WallpaperVideoProbeHelper.SUPPORTED_VIDEO_EXTENSIONS } ?: "mp4"
        val ext = WallpaperVideoProbeHelper.detectVideoExtensionFromMagicBytes(srcFile, urlExt)
        val destFile = File(destDir, "motion_$hash.$ext")
        return try {
            if (srcFile.absolutePath != destFile.absolutePath) {
                srcFile.copyTo(destFile, overwrite = true)
            }
            destFile.takeIf { it.exists() && it.length() > 1024L }
        } catch (e: Exception) {
            UHLog.e("wallpaper_error", "finalizeRemoteVideoVerbatim failed: ${e.message}")
            destFile.delete()
            null
        }
    }

    fun muxTrimFromUri(
        ctx: Context,
        uri: Uri,
        destDir: File,
        startMs: Long,
        endMs: Long,
        onProgress: ((Float) -> Unit)?,
        cancelToken: WallpaperMediaProcessor.TrimCancellationToken?,
    ): WallpaperMediaProcessor.TrimmedVideoResult? {
        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        var wroteSamples = false
        var outFile: File? = null

        return try {
            extractor.setDataSource(ctx, uri, null)

            var videoTrackIndex = -1
            var videoFormat: MediaFormat? = null
            var videoMime = ""
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty().lowercase()
                if (mime.startsWith("video/")) {
                    videoTrackIndex = i
                    videoFormat = fmt
                    videoMime = mime
                    break
                }
            }
            if (videoTrackIndex < 0 || videoFormat == null) return null

            extractor.selectTrack(videoTrackIndex)
            val startUs = startMs * 1000L
            val endUs = endMs * 1000L
            val targetDurationUs = (endUs - startUs).coerceAtLeast(500_000L)

            extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            val landedUs = extractor.sampleTime
            if (landedUs < 0L) return null
            if (startUs > 15_000_000L && (startUs - landedUs) > 12_000_000L) {
                UHLog.w("video_warn", "Tier 1 seek landed ${(startUs - landedUs) / 1_000_000L}s early; delegating to Tier 2.")
                return null
            }

            val isWebmCodec = videoMime == MediaFormat.MIMETYPE_VIDEO_VP8 ||
                videoMime == MediaFormat.MIMETYPE_VIDEO_VP9
            val outputFormat = if (isWebmCodec) {
                MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM
            } else {
                MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4
            }
            val outputExt = if (isWebmCodec) "webm" else "mp4"

            outFile = File(destDir, "motion_${System.currentTimeMillis()}.$outputExt")
            muxer = MediaMuxer(outFile.absolutePath, outputFormat)

            val rotation = WallpaperVideoProbeHelper.readRotationDegrees(ctx, uri, videoFormat)
            if (rotation in setOf(0, 90, 180, 270)) {
                muxer.setOrientationHint(rotation)
            }

            val muxerTrackIndex = muxer.addTrack(videoFormat)
            muxer.start()
            muxerStarted = true

            val initialCap = if (videoFormat.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                videoFormat.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE).coerceIn(512 * 1024, 8 * 1024 * 1024)
            } else {
                2 * 1024 * 1024
            }
            var buffer = ByteBuffer.allocate(initialCap)
            val bufferInfo = MediaCodec.BufferInfo()

            var basePtsUs = -1L
            var lastReportedPct = 0.12f
            var writtenFrames = 0
            val maxSafeFrames = 4500
            val muxStartWallMs = System.currentTimeMillis()
            val maxMuxWallMs = 12_000L

            while (true) {
                if (cancelToken?.isCancelled == true) {
                    outFile.delete()
                    return null
                }
                if (System.currentTimeMillis() - muxStartWallMs > maxMuxWallMs) {
                    UHLog.w("video_warn", "Tier 1 MediaMuxer trim exceeded 12s wall-clock guard; delegating to Tier 2.")
                    outFile.delete()
                    return null
                }

                val sampleSize = try {
                    extractor.readSampleData(buffer, 0)
                } catch (_: IllegalArgumentException) {
                    if (buffer.capacity() >= 16 * 1024 * 1024) break
                    buffer = ByteBuffer.allocate(buffer.capacity() * 2)
                    extractor.readSampleData(buffer, 0)
                }

                if (sampleSize < 0) break
                val sampleTimeUs = extractor.sampleTime
                if (sampleTimeUs < 0L) break

                if (basePtsUs >= 0L && sampleTimeUs > endUs + 50_000L) break

                if (basePtsUs < 0L) {
                    basePtsUs = sampleTimeUs
                } else if (sampleTimeUs < basePtsUs) {
                    if (!extractor.advance()) break
                    continue
                }

                val sampleFlags = extractor.sampleFlags
                var muxFlags = 0
                if ((sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                    muxFlags = muxFlags or MediaCodec.BUFFER_FLAG_KEY_FRAME
                }
                if ((sampleFlags and MediaExtractor.SAMPLE_FLAG_PARTIAL_FRAME) != 0) {
                    muxFlags = muxFlags or MediaCodec.BUFFER_FLAG_PARTIAL_FRAME
                }

                bufferInfo.offset = 0
                bufferInfo.size = sampleSize
                bufferInfo.presentationTimeUs = (sampleTimeUs - basePtsUs).coerceAtLeast(0L)
                bufferInfo.flags = muxFlags

                muxer.writeSampleData(muxerTrackIndex, buffer, bufferInfo)
                wroteSamples = true
                writtenFrames++

                if (writtenFrames > maxSafeFrames) {
                    UHLog.w("video_warn", "Tier 1 exceeded safe frame bound ($writtenFrames); delegating to Tier 2.")
                    outFile.delete()
                    return null
                }

                val spanUs = (endUs - basePtsUs).coerceAtLeast(targetDurationUs)
                val progressUs = (sampleTimeUs - basePtsUs).coerceAtLeast(0L)
                val pct = (0.14f + (progressUs.toFloat() / spanUs) * 0.78f).coerceIn(0.14f, 0.92f)
                if (pct - lastReportedPct >= 0.03f) {
                    lastReportedPct = pct
                    onProgress?.invoke(pct)
                }

                if (!extractor.advance()) break
            }

            if (muxerStarted) {
                muxer.stop()
                muxerStarted = false
            }
            muxer.release()
            muxer = null

            if (cancelToken?.isCancelled == true || !wroteSamples || !outFile.exists() || outFile.length() < 1024L) {
                outFile.delete()
                return null
            }

            val preRollMs = if (basePtsUs >= 0L) ((startUs - basePtsUs) / 1000L).coerceAtLeast(0L) else 0L
            val fineClip = if (preRollMs > 150L) {
                val clippedEndMs = ((endUs - basePtsUs) / 1000L).coerceAtLeast(preRollMs + 500L)
                VideoClipBounds(preRollMs, clippedEndMs).takeIf { it.isValid }
            } else null

            WallpaperMediaProcessor.TrimmedVideoResult(file = outFile, fineClipBounds = fineClip)
        } catch (e: Exception) {
            UHLog.w("video_warn", "Tier 1 MediaMuxer trim failed: ${e.message}")
            outFile?.delete()
            null
        } finally {
            try {
                if (muxer != null) {
                    if (muxerStarted && wroteSamples) {
                        try { muxer.stop() } catch (_: Exception) {}
                    }
                    muxer.release()
                }
            } catch (_: Exception) {}
            try { extractor.release() } catch (_: Exception) {}
        }
    }
}

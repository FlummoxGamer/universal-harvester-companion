package app.harvester.companion.update

import android.content.Context
import app.harvester.companion.UHLog
import app.harvester.companion.core.downloads.UhDownloadEstimator
import app.harvester.companion.core.network.UhHttpClient
import kotlinx.coroutines.delay
import mozilla.components.support.utils.DefaultDateTimeProvider
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

internal sealed class DownloadOutcome {
    data class Completed(val apkFile: File) : DownloadOutcome()
    data object Cancelled : DownloadOutcome()
    data class Paused(
        val bytesDownloaded: Long,
        val totalBytes: Long,
        val reason: String,
        val waitingForPolicy: Boolean,
    ) : DownloadOutcome()
    data class Failed(val reason: String) : DownloadOutcome()
}

/**
 * Handles resumable byte-range APK downloads with transient retry-before-wipe
 * and automatic mirror failover.
 */
internal class UpdateDownloadEngine(
    private val context: Context,
    private val pauseRequested: AtomicBoolean,
    private val cancelRequested: AtomicBoolean,
    private val onProgress: (
        copied: Long,
        totalBytes: Long,
        speedBps: Long?,
        etaSec: Long?,
        mirrorLabel: String,
        startedAtMs: Long,
    ) -> Unit,
) {
    companion object {
        private const val PROGRESS_INTERVAL_MS = 350L
        private const val MAX_RETRIES_PER_MIRROR = 2
    }

    private val estimator = UhDownloadEstimator(DefaultDateTimeProvider())

    private val downloadClient by lazy {
        UhHttpClient.client.newBuilder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .callTimeout(0, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    suspend fun execute(
        versionName: String,
        versionCode: Int,
        apkUrl: String,
        isAutoDownload: Boolean,
    ): DownloadOutcome = executeFile(
        downloadId = "update_$versionCode",
        url = apkUrl,
        targetFile = UpdateCacheManager.apkFile(context, versionName),
        partFile = UpdateCacheManager.partFile(context, versionName),
        metaFile = UpdateCacheManager.metaFile(context, versionName),
        isAutoDownload = isAutoDownload,
        requireZipHeader = true,
    )

    suspend fun executeFile(
        downloadId: String,
        url: String,
        targetFile: File,
        partFile: File,
        metaFile: File,
        isAutoDownload: Boolean,
        requireZipHeader: Boolean,
    ): DownloadOutcome {
        val preferredPrefix = UpdatePrefs.getLastGoodMirrorPrefix(context)
        val candidates = UpdateMirrorResolver.apkCandidateUrls(url, preferredPrefix)
        if (candidates.isEmpty()) {
            return DownloadOutcome.Failed("No update download URL available")
        }

        val startedAtMs = System.currentTimeMillis()
        estimator.clear(downloadId)

        var lastError = "Download failed"
        var guardPausedReason: String? = null
        var succeeded = false

        mirrorLoop@ for (candidate in candidates) {
            if (pauseRequested.get() || cancelRequested.get()) break
            val mirrorLabel = UpdateMirrorResolver.mirrorLabelForUrl(candidate)

            for (attempt in 1..MAX_RETRIES_PER_MIRROR) {
                if (pauseRequested.get() || cancelRequested.get()) break@mirrorLoop
                val streamResult = streamWithByteRange(
                    downloadId = downloadId,
                    startedAtMs = startedAtMs,
                    url = candidate,
                    mirrorLabel = mirrorLabel,
                    part = partFile,
                    meta = metaFile,
                    isAutoDownload = isAutoDownload,
                    onGuardPause = { reason -> guardPausedReason = reason },
                )

                val headerValid = if (requireZipHeader) {
                    UpdateIntegrityVerifier.isValidZipHeader(partFile)
                } else {
                    partFile.exists() && partFile.length() >= 20L
                }

                if (streamResult == null && headerValid) {
                    if (targetFile.exists()) targetFile.delete()
                    if (partFile.renameTo(targetFile)) {
                        runCatching { metaFile.delete() }
                        UpdatePrefs.setLastGoodMirrorPrefix(
                            context,
                            UpdateMirrorResolver.proxyPrefixForUrl(candidate),
                        )
                        succeeded = true
                        break@mirrorLoop
                    } else {
                        lastError = "Unable to save update package"
                    }
                } else {
                    if (pauseRequested.get() || cancelRequested.get() || guardPausedReason != null) {
                        break@mirrorLoop
                    }
                    lastError = streamResult ?: "Downloaded file is corrupted or incomplete"
                    val isHardHttpError = streamResult?.startsWith("HTTP 4") == true
                    val isCorruptComplete = streamResult == null
                    UHLog.w("update", "Mirror $mirrorLabel attempt $attempt failed: $lastError")

                    if (isCorruptComplete || streamResult == "HTTP 416 range mismatch") {
                        runCatching { partFile.delete(); metaFile.delete() }
                    }
                    if (isHardHttpError && streamResult != "HTTP 416 range mismatch") {
                        break
                    }
                    if (attempt < MAX_RETRIES_PER_MIRROR) {
                        delay(200L * attempt)
                    }
                }
            }
        }

        estimator.clear(downloadId)

        if (cancelRequested.get()) {
            runCatching { partFile.delete(); metaFile.delete() }
            return DownloadOutcome.Cancelled
        }

        if (pauseRequested.get() || guardPausedReason != null) {
            val copied = if (partFile.exists()) partFile.length() else 0L
            val knownTotal = readTotalFromMeta(metaFile)
            val reason = guardPausedReason ?: "Paused"
            return DownloadOutcome.Paused(
                bytesDownloaded = copied,
                totalBytes = knownTotal,
                reason = reason,
                waitingForPolicy = guardPausedReason != null,
            )
        }

        return if (succeeded) {
            DownloadOutcome.Completed(targetFile)
        } else {
            DownloadOutcome.Failed(lastError)
        }
    }

    private fun streamWithByteRange(
        downloadId: String,
        startedAtMs: Long,
        url: String,
        mirrorLabel: String,
        part: File,
        meta: File,
        isAutoDownload: Boolean,
        onGuardPause: (String) -> Unit,
    ): String? {
        return try {
            val savedMeta = readMeta(meta)
            val existingBytes = if (part.exists()) part.length() else 0L
            val canAttemptRange = existingBytes > 0L

            val reqBuilder = Request.Builder()
                .url(url)
                .header("User-Agent", "UH-Browser-Updater/2.1 (Android)")
            if (canAttemptRange) {
                reqBuilder.header("Range", "bytes=$existingBytes-")
                if (savedMeta != null && savedMeta.etag.isNotBlank() && savedMeta.url == url) {
                    reqBuilder.header("If-Range", savedMeta.etag)
                }
            }

            downloadClient.newCall(reqBuilder.build()).execute().use { resp ->
                if (resp.code == 416) {
                    val rangeHeader = resp.header("Content-Range").orEmpty()
                    val serverTotal = Regex("""bytes\s+\*/(\d+)""", RegexOption.IGNORE_CASE)
                        .find(rangeHeader)?.groupValues?.getOrNull(1)?.toLongOrNull()
                        ?: savedMeta?.totalBytes
                        ?: -1L
                    return if (serverTotal > 0L && existingBytes == serverTotal) {
                        null
                    } else {
                        "HTTP 416 range mismatch"
                    }
                }
                if (!resp.isSuccessful && resp.code != 206) {
                    return "HTTP ${resp.code}"
                }
                val isPartial = resp.code == 206
                val body = resp.body ?: return "Empty response body"
                val contentLength = body.contentLength()
                val totalBytes = when {
                    isPartial && contentLength > 0L -> existingBytes + contentLength
                    contentLength > 0L -> contentLength
                    else -> savedMeta?.totalBytes ?: -1L
                }
                val etag = resp.header("ETag") ?: resp.header("Last-Modified") ?: ""
                writeMeta(meta, url, etag, totalBytes)

                val appendMode = isPartial && existingBytes > 0L
                var copied = if (appendMode) existingBytes else 0L
                onProgress(copied, totalBytes, null, null, mirrorLabel, startedAtMs)
                var lastUiAt = System.currentTimeMillis()
                val buf = ByteArray(128 * 1024)

                body.byteStream().use { input ->
                    FileOutputStream(part, appendMode).use { output ->
                        while (true) {
                            if (pauseRequested.get() || cancelRequested.get()) {
                                output.flush()
                                return "Paused"
                            }
                            if (isAutoDownload) {
                                val block = UpdateGuards.autoDownloadBlockReason(
                                    context,
                                    UpdatePrefs.getNetworkPolicy(context),
                                )
                                if (block != null) {
                                    onGuardPause(block)
                                    output.flush()
                                    return block
                                }
                            }
                            val read = input.read(buf)
                            if (read <= 0) break
                            output.write(buf, 0, read)
                            copied += read
                            estimator.recordProgress(downloadId, copied)

                            val now = System.currentTimeMillis()
                            if (now - lastUiAt >= PROGRESS_INTERVAL_MS) {
                                lastUiAt = now
                                val speed = estimator.currentSpeedBytesPerSec(downloadId, startedAtMs, copied)
                                val eta = if (totalBytes > 0L) {
                                    estimator.estimatedRemainingTime(downloadId, startedAtMs, copied, totalBytes)
                                } else null
                                onProgress(copied, totalBytes, speed, eta, mirrorLabel, startedAtMs)
                            }
                        }
                        output.flush()
                    }
                }
                null
            }
        } catch (e: Exception) {
            e.message ?: "Network error"
        }
    }

    private data class SavedPartMeta(val url: String, val etag: String, val totalBytes: Long)

    private fun writeMeta(file: File, url: String, etag: String, totalBytes: Long) {
        runCatching { file.writeText("$url\n$etag\n$totalBytes") }
    }

    private fun readMeta(file: File): SavedPartMeta? {
        if (!file.exists()) return null
        return runCatching {
            val lines = file.readLines()
            if (lines.size < 3) return null
            SavedPartMeta(lines[0], lines[1], lines[2].toLongOrNull() ?: -1L)
        }.getOrNull()
    }

    fun readTotalFromMeta(file: File): Long = readMeta(file)?.totalBytes ?: -1L
}

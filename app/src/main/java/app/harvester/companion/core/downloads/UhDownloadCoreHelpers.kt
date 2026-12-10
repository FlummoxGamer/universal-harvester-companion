package app.harvester.companion.core.downloads

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.text.format.Formatter
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import app.harvester.companion.HomeActivity
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import mozilla.components.browser.state.state.content.DownloadState
import mozilla.components.support.utils.DateTimeProvider

// --- Section: UhFileSizeFormatter ---

interface UhFileSizeFormatter {
    fun formatSizeInBytes(sizeInBytes: Long): String
}

class UhDefaultFileSizeFormatter(private val context: Context) : UhFileSizeFormatter {
    override fun formatSizeInBytes(sizeInBytes: Long): String = Formatter.formatFileSize(context, sizeInBytes)
}

// --- Section: DownloadStartOptionsRegistry ---

/**
 * Thread-safe handoff registry between the UI download prompt and [UhDownloadService].
 * Ensures "Start Over (From 0%)" never silently resumes a partial file and moves
 * cross-folder partial file adoption off the Main Thread onto the worker IO dispatcher.
 */
object DownloadStartOptionsRegistry {

    private const val ENTRY_TTL_MS = 60_000L

    data class StartOption(
        val forceStartNew: Boolean = false,
        val adoptedCandidate: PartialDownloadScanner.PartialCandidate? = null,
        val createdAtMs: Long = System.currentTimeMillis(),
    )

    private val byDownloadId = ConcurrentHashMap<String, StartOption>()
    private val byUrlAndName = ConcurrentHashMap<String, StartOption>()

    fun registerResume(
        download: DownloadState,
        candidate: PartialDownloadScanner.PartialCandidate,
    ) {
        pruneExpired()
        val option = StartOption(forceStartNew = false, adoptedCandidate = candidate)
        byDownloadId[download.id] = option
        byUrlAndName[fallbackKey(download.url, download.fileName)] = option
    }

    fun registerStartNew(download: DownloadState) {
        pruneExpired()
        val option = StartOption(forceStartNew = true, adoptedCandidate = null)
        byDownloadId[download.id] = option
        byUrlAndName[fallbackKey(download.url, download.fileName)] = option
    }

    fun consume(download: DownloadState): StartOption? {
        pruneExpired()
        val key = fallbackKey(download.url, download.fileName)
        val fromId = byDownloadId.remove(download.id)
        val fromKey = byUrlAndName.remove(key)
        return fromId ?: fromKey
    }

    private fun fallbackKey(url: String, fileName: String?): String =
        "${url.trim()}|${fileName?.trim().orEmpty()}"

    private fun pruneExpired() {
        val now = System.currentTimeMillis()
        byDownloadId.entries.removeIf { now - it.value.createdAtMs > ENTRY_TTL_MS }
        byUrlAndName.entries.removeIf { now - it.value.createdAtMs > ENTRY_TTL_MS }
    }
}

// --- Section: UhDownloadOpenIntentBuilder ---

/**
 * Builds a clickable PendingIntent for completed browser download notifications that opens the
 * downloaded file via SAF or FileProvider, falling back gracefully to launching the app.
 */
internal object UhDownloadOpenIntentBuilder {

    fun buildOpenIntent(context: Context, download: DownloadState): PendingIntent {
        val appCtx = context.applicationContext
        val fileName = download.fileName.orEmpty()
        val mime = resolveMimeType(fileName, download.contentType)
        val openIntent = buildDirectFileIntent(appCtx, download, fileName, mime)
            ?: Intent(appCtx, HomeActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }

        val requestCode = (download.id.hashCode() xor 0x51A7) and 0x7fffffff
        return PendingIntent.getActivity(
            appCtx,
            requestCode,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    internal fun buildDirectFileIntent(
        context: Context,
        directoryPath: String,
        fileName: String,
        mime: String?,
    ): Intent? {
        if (fileName.isBlank()) return null
        val resolvedMime = resolveMimeType(fileName, mime)

        if (directoryPath.startsWith("content://")) {
            val safUri = runCatching {
                DownloadLocationResolver.findSafFileUri(context, directoryPath, fileName)
            }.getOrNull()
            if (safUri != null) {
                return Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(safUri, resolvedMime)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
            }
            return null
        }

        val file = File(directoryPath, fileName)
        if (!file.exists() || !file.isFile) return null
        return runCatching {
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                file,
            )
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, resolvedMime)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }.getOrNull()
    }

    private fun buildDirectFileIntent(
        context: Context,
        download: DownloadState,
        fileName: String,
        mime: String,
    ): Intent? = buildDirectFileIntent(context, download.directoryPath, fileName, mime)

    private fun resolveMimeType(fileName: String, rawContentType: String?): String {
        val cleaned = rawContentType?.substringBefore(';')?.trim().orEmpty()
        if (cleaned.isNotBlank() && cleaned != "application/octet-stream") {
            return cleaned
        }
        val ext = fileName.substringAfterLast('.', "").lowercase()
        if (ext == "apk") return "application/vnd.android.package-archive"
        if (ext.isNotBlank()) {
            MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)?.let { return it }
        }
        return cleaned.ifBlank { "*/*" }
    }
}

// --- Section: UhDownloadEstimator ---

private const val NUM_MS_IN_SEC = 1000f
private const val SPEED_WINDOW_MS = 4500L
private const val MIN_SAMPLE_INTERVAL_MS = 220L

class UhDownloadEstimator(private val dateTimeProvider: DateTimeProvider) {

    private data class SpeedSample(
        val timestampMs: Long,
        val bytesCopied: Long,
    )

    private data class TrackerState(
        val samples: ArrayDeque<SpeedSample> = ArrayDeque(),
        var smoothedBytesPerSec: Double = 0.0,
        var lastBytesCopied: Long = -1L,
    )

    private val trackers = ConcurrentHashMap<String, TrackerState>()

    fun recordProgress(downloadId: String, bytesDownloaded: Long) {
        if (downloadId.isBlank() || bytesDownloaded <= 0L) return
        val now = dateTimeProvider.currentTimeMillis()
        val state = trackers.getOrPut(downloadId) { TrackerState() }
        synchronized(state) {
            if (state.lastBytesCopied > bytesDownloaded) {
                state.samples.clear()
                state.smoothedBytesPerSec = 0.0
            }
            state.lastBytesCopied = bytesDownloaded
            val last = state.samples.lastOrNull()
            if (last == null || now - last.timestampMs >= MIN_SAMPLE_INTERVAL_MS) {
                state.samples.addLast(SpeedSample(now, bytesDownloaded))
            }
            while (state.samples.size > 2 && now - state.samples.first().timestampMs > SPEED_WINDOW_MS) {
                state.samples.removeFirst()
            }
            val oldest = state.samples.firstOrNull()
            val newest = state.samples.lastOrNull()
            if (oldest != null && newest != null && newest.timestampMs > oldest.timestampMs) {
                val deltaBytes = (newest.bytesCopied - oldest.bytesCopied).coerceAtLeast(0L)
                val deltaSecs = (newest.timestampMs - oldest.timestampMs) / NUM_MS_IN_SEC
                if (deltaSecs > 0.05f && deltaBytes > 0L) {
                    val instantSpeed = (deltaBytes / deltaSecs).toDouble()
                    state.smoothedBytesPerSec = if (state.smoothedBytesPerSec <= 0.0) {
                        instantSpeed
                    } else {
                        (state.smoothedBytesPerSec * 0.65) + (instantSpeed * 0.35)
                    }
                }
            }
        }
    }

    fun clear(downloadId: String) {
        trackers.remove(downloadId)
    }

    fun currentSpeedBytesPerSec(
        downloadId: String?,
        startTime: Long,
        bytesDownloaded: Long,
    ): Long? {
        if (bytesDownloaded <= 0L) return null
        if (!downloadId.isNullOrBlank()) {
            recordProgress(downloadId, bytesDownloaded)
            val state = trackers[downloadId]
            if (state != null) {
                val smoothed = synchronized(state) { state.smoothedBytesPerSec.toLong() }
                if (smoothed > 0L) return smoothed
            }
        }
        val elapsedMs = (dateTimeProvider.currentTimeMillis() - startTime).coerceAtLeast(1L)
        if (elapsedMs > 600_000L) return null
        val timeDeltaInSecs: Float = elapsedMs / NUM_MS_IN_SEC
        if (timeDeltaInSecs > 0f) {
            val bps = (bytesDownloaded / timeDeltaInSecs).toLong()
            if (bps > 0L) return bps
        }
        return null
    }

    fun estimatedRemainingTime(
        downloadId: String?,
        startTime: Long,
        bytesDownloaded: Long,
        totalBytes: Long,
    ): Long? {
        if (bytesDownloaded <= 0L || totalBytes <= 0L || totalBytes < bytesDownloaded) return null
        val bps = currentSpeedBytesPerSec(downloadId, startTime, bytesDownloaded) ?: return null
        if (bps <= 0L) return null
        return ((totalBytes - bytesDownloaded) / bps).coerceAtLeast(1L)
    }

    fun estimatedRemainingTime(
        startTime: Long,
        bytesDownloaded: Long,
        totalBytes: Long,
    ): Long? = estimatedRemainingTime(
        downloadId = null,
        startTime = startTime,
        bytesDownloaded = bytesDownloaded,
        totalBytes = totalBytes,
    )
}

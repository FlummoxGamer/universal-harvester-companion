package app.harvester.companion.core.downloads

import java.util.concurrent.ConcurrentHashMap
import mozilla.components.support.utils.DateTimeProvider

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

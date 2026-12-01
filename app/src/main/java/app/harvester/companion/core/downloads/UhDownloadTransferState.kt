package app.harvester.companion.core.downloads

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

enum class TransferStage {
    QUEUED,
    CONNECTING,
    DOWNLOADING,
    WAITING_FOR_NETWORK,
    RETRYING,
    PAUSED,
    MERGING,
    COMPLETED,
    FAILED,
}

data class TransferMetrics(
    val downloadId: String,
    val stage: TransferStage = TransferStage.QUEUED,
    val bytesDownloaded: Long = 0L,
    val totalBytes: Long = -1L,
    val speedBytesPerSec: Long = 0L,
    val etaSeconds: Long? = null,
    val retryAttempt: Int = 0,
    val maxRetries: Int = 3,
    val activeParts: Int = 1,
    val statusDetail: String? = null,
    val errorReason: String? = null,
    val updatedAtMs: Long = System.currentTimeMillis(),
)

data class PartialTransferMeta(
    val downloadId: String,
    val url: String,
    val fileName: String,
    val directoryPath: String,
    val totalBytes: Long = -1L,
    val etag: String? = null,
    val lastModified: String? = null,
    val acceptRanges: Boolean = false,
    val replaceExistingOnCommit: Boolean = false,
    val partCount: Int = 1,
    val chunkRanges: List<Pair<Long, Long>> = emptyList(),
)

object UhDownloadTransferState {

    private const val PREFS_NAME = "uh_download_transfer_meta"
    private const val KEY_PREFIX = "meta_"

    private val _metrics = MutableStateFlow<Map<String, TransferMetrics>>(emptyMap())
    val metricsFlow: StateFlow<Map<String, TransferMetrics>> = _metrics.asStateFlow()

    fun get(downloadId: String): TransferMetrics? = _metrics.value[downloadId]

    fun update(downloadId: String, transform: (TransferMetrics) -> TransferMetrics) {
        _metrics.update { current ->
            val base = current[downloadId] ?: TransferMetrics(downloadId = downloadId)
            val next = transform(base).copy(updatedAtMs = System.currentTimeMillis())
            current + (downloadId to next)
        }
    }

    fun put(metrics: TransferMetrics) {
        _metrics.update { it + (metrics.downloadId to metrics) }
    }

    fun remove(downloadId: String) {
        _metrics.update { it - downloadId }
    }

    fun isWaitingForNetwork(downloadId: String): Boolean =
        _metrics.value[downloadId]?.stage == TransferStage.WAITING_FOR_NETWORK

    fun saveMeta(context: Context, meta: PartialTransferMeta) {
        try {
            val obj = JSONObject().apply {
                put("downloadId", meta.downloadId)
                put("url", meta.url)
                put("fileName", meta.fileName)
                put("directoryPath", meta.directoryPath)
                put("totalBytes", meta.totalBytes)
                put("etag", meta.etag ?: "")
                put("lastModified", meta.lastModified ?: "")
                put("acceptRanges", meta.acceptRanges)
                put("replaceExistingOnCommit", meta.replaceExistingOnCommit)
                put("partCount", meta.partCount)
                val rangesArr = JSONArray()
                for ((start, end) in meta.chunkRanges) {
                    rangesArr.put(JSONObject().put("s", start).put("e", end))
                }
                put("chunkRanges", rangesArr)
            }
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_PREFIX + meta.downloadId, obj.toString())
                .apply()
        } catch (_: Exception) {}
    }

    fun loadMeta(context: Context, downloadId: String): PartialTransferMeta? {
        return try {
            val raw = context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_PREFIX + downloadId, null)
                ?: return null
            val obj = JSONObject(raw)
            val rangesArr = obj.optJSONArray("chunkRanges")
            val ranges = ArrayList<Pair<Long, Long>>(rangesArr?.length() ?: 0)
            if (rangesArr != null) {
                for (i in 0 until rangesArr.length()) {
                    val item = rangesArr.optJSONObject(i) ?: continue
                    ranges.add(item.optLong("s", 0L) to item.optLong("e", -1L))
                }
            }
            PartialTransferMeta(
                downloadId = obj.optString("downloadId", downloadId),
                url = obj.optString("url", ""),
                fileName = obj.optString("fileName", "download"),
                directoryPath = obj.optString("directoryPath", ""),
                totalBytes = obj.optLong("totalBytes", -1L),
                etag = obj.optString("etag", "").ifBlank { null },
                lastModified = obj.optString("lastModified", "").ifBlank { null },
                acceptRanges = obj.optBoolean("acceptRanges", false),
                replaceExistingOnCommit = obj.optBoolean("replaceExistingOnCommit", false),
                partCount = obj.optInt("partCount", 1).coerceIn(1, 4),
                chunkRanges = ranges,
            )
        } catch (_: Exception) {
            null
        }
    }

    fun clearMeta(context: Context, downloadId: String) {
        try {
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .remove(KEY_PREFIX + downloadId)
                .apply()
        } catch (_: Exception) {}
    }

    fun formatSpeed(bytesPerSec: Long): String {
        if (bytesPerSec <= 0L) return ""
        return when {
            bytesPerSec >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB/s", bytesPerSec / (1024.0 * 1024.0))
            bytesPerSec >= 1024L -> String.format(Locale.US, "%.0f KB/s", bytesPerSec / 1024.0)
            else -> "$bytesPerSec B/s"
        }
    }

    fun formatEta(seconds: Long?): String {
        if (seconds == null || seconds < 0L) return ""
        return when {
            seconds < 60L -> "${seconds}s left"
            seconds < 3600L -> {
                val mins = seconds / 60L
                val secs = seconds % 60L
                if (secs > 0L) "${mins}m ${secs}s left" else "${mins}m left"
            }
            else -> {
                val hrs = seconds / 3600L
                val mins = (seconds % 3600L) / 60L
                if (mins > 0L) "${hrs}h ${mins}m left" else "${hrs}h left"
            }
        }
    }
}

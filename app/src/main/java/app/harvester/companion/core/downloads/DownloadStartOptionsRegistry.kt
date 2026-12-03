package app.harvester.companion.core.downloads

import mozilla.components.browser.state.state.content.DownloadState
import java.util.concurrent.ConcurrentHashMap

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

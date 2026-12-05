package app.harvester.companion.privacy

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class LiveNavigationTarget(
    val url: String,
    val host: String,
    val updatedAtMs: Long = System.currentTimeMillis(),
)

/**
 * Tracks active main-frame destination URLs ahead of delayed location callbacks so the
 * address bar stays immediately accurate during redirects and slow handshakes.
 */
object UhNavigationCompatState {

    private const val LIVE_TARGET_MAX_AGE_MS = 45_000L

    private val BENIGN_ABORT_TOKENS = listOf(
        "NS_BINDING_ABORTED",
        "NS_BINDING_CANCELLED_OLD_LOAD",
        "NS_ERROR_ABORT",
        "2152398850",
        "0x804b0002",
        "2147500036",
        "0x80004004",
    )

    private val _liveNavigationTarget = MutableStateFlow<LiveNavigationTarget?>(null)
    val liveNavigationTarget: StateFlow<LiveNavigationTarget?> = _liveNavigationTarget.asStateFlow()

    fun isBenignNavigationAbort(errorCode: String?): Boolean {
        val clean = errorCode.orEmpty().trim()
        if (clean.isBlank()) return true
        return BENIGN_ABORT_TOKENS.any { clean.contains(it, ignoreCase = true) }
    }

    private fun isSearchRedirectWrapper(url: String): Boolean {
        val lower = url.lowercase()
        return lower.contains("/go/") && lower.contains("search.") ||
            lower.contains("google.com/url?") ||
            lower.contains("l.facebook.com/l.php") ||
            lower.contains("out.reddit.com/")
    }

    fun onMainFrameNavigating(url: String, host: String) {
        val cleanUrl = url.trim()
        val isHttp = cleanUrl.startsWith("http://", ignoreCase = true) ||
            cleanUrl.startsWith("https://", ignoreCase = true)
        val cleanHost = UhShieldEngine.normalizeHost(host.ifBlank { cleanUrl })
        if (!isHttp || cleanHost.isBlank()) return
        if (isSearchRedirectWrapper(cleanUrl)) return

        _liveNavigationTarget.value = LiveNavigationTarget(
            url = cleanUrl,
            host = cleanHost,
            updatedAtMs = System.currentTimeMillis(),
        )
    }

    fun onMainFrameCommitted(url: String, host: String) {
        val cleanHost = UhShieldEngine.normalizeHost(host.ifBlank { url })
        val cur = _liveNavigationTarget.value ?: return
        if (cleanHost.isNotBlank() && cleanHost == cur.host) {
            _liveNavigationTarget.value = null
        }
    }

    fun clearLiveNavigationTarget() {
        _liveNavigationTarget.value = null
    }

    fun resolveEffectiveDisplayUrl(
        rawTabUrl: String,
        isPageLoading: Boolean,
        pendingUrl: String,
        liveTarget: LiveNavigationTarget?,
    ): String {
        val freshTarget = liveTarget?.takeIf {
            it.url.isNotBlank() &&
                (System.currentTimeMillis() - it.updatedAtMs) < LIVE_TARGET_MAX_AGE_MS
        }
        val cleanPending = pendingUrl.trim().takeIf {
            it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true)
        }.orEmpty()

        if (rawTabUrl.isBlank() || rawTabUrl == "about:blank") {
            return freshTarget?.url ?: cleanPending
        }
        if (isPageLoading && freshTarget != null && !freshTarget.url.equals(rawTabUrl, ignoreCase = true)) {
            return freshTarget.url
        }
        return rawTabUrl
    }
}

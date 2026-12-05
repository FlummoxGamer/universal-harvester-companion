package app.harvester.companion.privacy

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

data class LiveNavigationTarget(
    val url: String,
    val host: String,
    val updatedAtMs: Long = System.currentTimeMillis(),
    val failedError: String? = null,
    val failedAtMs: Long = 0L,
)

data class CompatibilityModeEvent(
    val id: Long,
    val tabId: String,
    val host: String,
    val url: String,
    val pausedShield: Boolean,
    val allowedHttp: Boolean,
)

/**
 * Tracks active main-frame destination URLs (ahead of GeckoView's delayed onLocationChange),
 * failed pre-commit targets so the address bar never reverts to search-engine redirect URLs,
 * and sticky per-tab / per-host Compatibility Mode state.
 */
object UhNavigationCompatState {

    private const val LIVE_TARGET_MAX_AGE_MS = 60_000L

    private val eventIds = AtomicLong(0L)
    private val autoCompatHosts: MutableSet<String> = Collections.newSetFromMap(ConcurrentHashMap())
    private val autoCompatTabHosts: ConcurrentHashMap<String, MutableSet<String>> = ConcurrentHashMap()

    private val _liveNavigationTarget = MutableStateFlow<LiveNavigationTarget?>(null)
    val liveNavigationTarget: StateFlow<LiveNavigationTarget?> = _liveNavigationTarget.asStateFlow()

    private val _compatibilityEvent = MutableStateFlow<CompatibilityModeEvent?>(null)
    val compatibilityEvent: StateFlow<CompatibilityModeEvent?> = _compatibilityEvent.asStateFlow()

    private fun isSearchRedirectWrapper(url: String): Boolean {
        val lower = url.lowercase()
        return lower.contains("search.brave.com/go/") ||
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

        val existing = _liveNavigationTarget.value
        if (existing != null && existing.failedError != null && isSearchRedirectWrapper(cleanUrl)) {
            return
        }
        _liveNavigationTarget.value = LiveNavigationTarget(
            url = cleanUrl,
            host = cleanHost,
            updatedAtMs = System.currentTimeMillis(),
            failedError = null,
            failedAtMs = 0L,
        )
    }

    fun onMainFrameCommitted(url: String, host: String) {
        val cleanHost = UhShieldEngine.normalizeHost(host.ifBlank { url })
        val cur = _liveNavigationTarget.value ?: return
        if (cleanHost.isNotBlank() && cleanHost == cur.host && cur.failedError != null) {
            _liveNavigationTarget.value = cur.copy(failedError = null, failedAtMs = 0L)
        }
    }

    fun reportNavigationError(url: String, errorCode: String) {
        val cleanUrl = url.trim()
        val cleanErr = errorCode.trim()
        if (cleanErr.isBlank() || cleanErr == "NS_BINDING_ABORTED") return
        val existing = _liveNavigationTarget.value
        val candidateUrl = when {
            existing != null && !isSearchRedirectWrapper(existing.url) &&
                (isSearchRedirectWrapper(cleanUrl) || cleanUrl.isBlank() || cleanUrl == "about:blank") -> existing.url
            cleanUrl.startsWith("http://", ignoreCase = true) ||
                cleanUrl.startsWith("https://", ignoreCase = true) -> cleanUrl
            else -> existing?.url.orEmpty()
        }
        val targetHost = UhShieldEngine.normalizeHost(candidateUrl)
        if (candidateUrl.isBlank() || targetHost.isBlank() || isSearchRedirectWrapper(candidateUrl)) return

        markHostAutoCompat(targetHost)
        _liveNavigationTarget.value = LiveNavigationTarget(
            url = candidateUrl,
            host = targetHost,
            updatedAtMs = existing?.updatedAtMs ?: System.currentTimeMillis(),
            failedError = cleanErr,
            failedAtMs = System.currentTimeMillis(),
        )
    }

    fun clearNavigationError() {
        val cur = _liveNavigationTarget.value ?: return
        if (cur.failedError != null) {
            _liveNavigationTarget.value = null
        }
    }

    fun clearLiveNavigationTarget(force: Boolean = false) {
        val cur = _liveNavigationTarget.value ?: return
        if (!force && cur.failedError != null) return
        _liveNavigationTarget.value = null
    }

    /**
     * Resolves the freshest user-facing URL while a tab is loading OR holding a failed pre-commit
     * navigation target so searches/redirects never snap back to Brave/Google bounce URLs.
     */
    fun resolveEffectiveDisplayUrl(
        rawTabUrl: String,
        isPageLoading: Boolean,
        pendingUrl: String,
        liveTarget: LiveNavigationTarget?,
    ): String {
        val freshLoadingTarget = liveTarget?.takeIf {
            it.url.isNotBlank() &&
                it.failedError == null &&
                isPageLoading &&
                (System.currentTimeMillis() - it.updatedAtMs) < LIVE_TARGET_MAX_AGE_MS
        }
        val lockedErrorTarget = liveTarget?.takeIf {
            it.url.isNotBlank() && it.failedError != null
        }
        val preferredTarget = lockedErrorTarget ?: freshLoadingTarget

        if (rawTabUrl.isBlank() || rawTabUrl == "about:blank") {
            return preferredTarget?.url ?: pendingUrl
        }
        if (preferredTarget != null && !preferredTarget.url.equals(rawTabUrl, ignoreCase = true)) {
            return preferredTarget.url
        }
        return rawTabUrl
    }

    fun isHostAutoCompat(host: String): Boolean {
        val clean = UhShieldEngine.normalizeHost(host)
        return clean.isNotBlank() && clean in autoCompatHosts
    }

    fun markHostAutoCompat(host: String) {
        val clean = UhShieldEngine.normalizeHost(host)
        if (clean.isNotBlank()) autoCompatHosts.add(clean)
    }

    fun markTabAutoCompat(tabId: String, host: String) {
        val clean = UhShieldEngine.normalizeHost(host)
        if (clean.isBlank()) return
        autoCompatHosts.add(clean)
        if (tabId.isNotBlank()) {
            autoCompatTabHosts.computeIfAbsent(tabId) {
                Collections.newSetFromMap(ConcurrentHashMap())
            }.add(clean)
        }
    }

    fun isTabInAutoCompat(tabId: String): Boolean =
        tabId.isNotBlank() && autoCompatTabHosts.containsKey(tabId)

    fun clearHostAutoCompat(host: String) {
        val clean = UhShieldEngine.normalizeHost(host)
        if (clean.isNotBlank()) autoCompatHosts.remove(clean)
    }

    fun clearTabAutoCompat(tabId: String) {
        if (tabId.isBlank()) return
        val hosts = autoCompatTabHosts.remove(tabId) ?: return
        for (h in hosts) {
            val stillInAnotherTab = autoCompatTabHosts.values.any { h in it }
            if (!stillInAnotherTab) {
                autoCompatHosts.remove(h)
            }
        }
    }

    fun showCompatibilityMode(
        tabId: String,
        host: String,
        url: String,
        pausedShield: Boolean,
        allowedHttp: Boolean,
    ): CompatibilityModeEvent {
        val event = CompatibilityModeEvent(
            id = eventIds.incrementAndGet(),
            tabId = tabId,
            host = host,
            url = url,
            pausedShield = pausedShield,
            allowedHttp = allowedHttp,
        )
        _compatibilityEvent.value = event
        return event
    }

    fun dismissCompatibilityMode(eventId: Long? = null) {
        val cur = _compatibilityEvent.value ?: return
        if (eventId == null || cur.id == eventId) {
            _compatibilityEvent.value = null
        }
    }
}

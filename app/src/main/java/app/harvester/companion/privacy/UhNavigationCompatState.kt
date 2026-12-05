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
 * Tracks active main-frame destination URLs (ahead of GeckoView's delayed onLocationChange)
 * and reversible Compatibility Mode auto-recovery notifications with 1-tap Revert.
 */
object UhNavigationCompatState {

    private const val LIVE_TARGET_MAX_AGE_MS = 45_000L

    private val eventIds = AtomicLong(0L)
    private val autoCompatHosts: MutableSet<String> = Collections.newSetFromMap(ConcurrentHashMap())

    private val _liveNavigationTarget = MutableStateFlow<LiveNavigationTarget?>(null)
    val liveNavigationTarget: StateFlow<LiveNavigationTarget?> = _liveNavigationTarget.asStateFlow()

    private val _compatibilityEvent = MutableStateFlow<CompatibilityModeEvent?>(null)
    val compatibilityEvent: StateFlow<CompatibilityModeEvent?> = _compatibilityEvent.asStateFlow()

    fun onMainFrameNavigating(url: String, host: String) {
        val cleanUrl = url.trim()
        val isHttp = cleanUrl.startsWith("http://", ignoreCase = true) ||
            cleanUrl.startsWith("https://", ignoreCase = true)
        val cleanHost = UhShieldEngine.normalizeHost(host.ifBlank { cleanUrl })
        if (!isHttp || cleanHost.isBlank()) return
        _liveNavigationTarget.value = LiveNavigationTarget(
            url = cleanUrl,
            host = cleanHost,
            updatedAtMs = System.currentTimeMillis(),
        )
    }

    fun clearLiveNavigationTarget() {
        if (_liveNavigationTarget.value != null) {
            _liveNavigationTarget.value = null
        }
    }

    /**
     * Resolves the freshest user-facing URL while a tab is loading: uses destination main-frame
     * URL before GeckoView finishes response headers so searches never look stuck on Google/search URLs.
     */
    fun resolveEffectiveDisplayUrl(
        rawTabUrl: String,
        isPageLoading: Boolean,
        pendingUrl: String,
        liveTarget: LiveNavigationTarget?,
    ): String {
        val freshTarget = liveTarget?.takeIf {
            isPageLoading &&
                it.url.isNotBlank() &&
                (System.currentTimeMillis() - it.updatedAtMs) < LIVE_TARGET_MAX_AGE_MS
        }
        if (rawTabUrl.isBlank() || rawTabUrl == "about:blank") {
            return freshTarget?.url ?: pendingUrl
        }
        if (freshTarget != null && !freshTarget.url.equals(rawTabUrl, ignoreCase = true)) {
            return freshTarget.url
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

    fun clearHostAutoCompat(host: String) {
        val clean = UhShieldEngine.normalizeHost(host)
        if (clean.isNotBlank()) autoCompatHosts.remove(clean)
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

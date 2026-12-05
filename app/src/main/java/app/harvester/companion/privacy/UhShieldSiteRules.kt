package app.harvester.companion.privacy

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap

/**
 * Manages per-site shield overrides: smart JavaScript allowlists, HTTPS-Only
 * HTTP fallback exceptions, and blocked ad-redirect / popunder allow-once controls.
 */
internal class UhShieldSiteRules(
    private val onRulesChanged: () -> Unit,
    private val onLightweightConfigChanged: () -> Unit,
) {
    private val jsBlockedByHost = ConcurrentHashMap<String, JsBlockedPageState>()
    private val _jsBlockedTick = MutableStateFlow(0L)
    val jsBlockedTick: StateFlow<Long> = _jsBlockedTick.asStateFlow()

    val jsAllowOnceHosts: MutableSet<String> = Collections.newSetFromMap(ConcurrentHashMap())
    private val _jsAllowAlwaysHosts = MutableStateFlow<Set<String>>(emptySet())
    val jsAllowAlwaysHosts: StateFlow<Set<String>> = _jsAllowAlwaysHosts.asStateFlow()

    private val _httpExceptionHosts = MutableStateFlow<Set<String>>(emptySet())
    val httpExceptionHosts: StateFlow<Set<String>> = _httpExceptionHosts.asStateFlow()

    val redirectAllowOnceHosts: MutableSet<String> = Collections.newSetFromMap(ConcurrentHashMap())
    private val _mutedRedirectHosts = MutableStateFlow<Set<String>>(emptySet())
    val mutedRedirectHosts: StateFlow<Set<String>> = _mutedRedirectHosts.asStateFlow()

    private val _blockedRedirectEvent = MutableStateFlow<BlockedRedirectEvent?>(null)
    val blockedRedirectEvent: StateFlow<BlockedRedirectEvent?> = _blockedRedirectEvent.asStateFlow()

    fun seedFromPrefs(
        jsAlways: Set<String>,
        httpExceptions: Set<String>,
        mutedRedirectHosts: Set<String> = emptySet(),
    ) {
        _jsAllowAlwaysHosts.value = jsAlways
        _httpExceptionHosts.value = httpExceptions
        _mutedRedirectHosts.value = mutedRedirectHosts
    }

    fun clearTransientForHost(host: String) {
        if (host.isNotBlank() && jsBlockedByHost.remove(host) != null) {
            _jsBlockedTick.value = System.nanoTime()
        }
    }

    fun reportJsBlocked(pageHost: String, totalBlocked: Int, blockedDomains: Map<String, Int>) {
        val host = UhShieldUrlCleaner.normalizeHost(pageHost)
        if (host.isBlank()) return
        if (totalBlocked <= 0) {
            jsBlockedByHost.remove(host)
        } else {
            jsBlockedByHost[host] = JsBlockedPageState(
                host = host,
                totalBlocked = totalBlocked,
                blockedDomains = blockedDomains,
                updatedAtMs = System.currentTimeMillis(),
            )
        }
        _jsBlockedTick.value = System.nanoTime()
    }

    fun clearJsBlockedForHost(urlOrHost: String) {
        clearTransientForHost(UhShieldUrlCleaner.normalizeHost(urlOrHost))
    }

    fun getJsBlockedState(urlOrHost: String): JsBlockedPageState? {
        val host = UhShieldUrlCleaner.normalizeHost(urlOrHost)
        if (host.isBlank()) return null
        val st = jsBlockedByHost[host] ?: return null
        return if (st.totalBlocked > 0) st else null
    }

    fun allowJsOnce(urlOrHost: String) {
        val host = UhShieldUrlCleaner.normalizeHost(urlOrHost)
        if (host.isBlank()) return
        jsAllowOnceHosts.add(host)
        jsBlockedByHost.remove(host)
        _jsBlockedTick.value = System.nanoTime()
        onRulesChanged()
    }

    fun allowJsAlways(ctx: Context, urlOrHost: String) {
        val host = UhShieldUrlCleaner.normalizeHost(urlOrHost)
        if (host.isBlank()) return
        val next = _jsAllowAlwaysHosts.value + host
        UhShieldStorage.prefs(ctx).edit().putStringSet(UhShieldStorage.KEY_JS_ALLOW_HOSTS, next).apply()
        _jsAllowAlwaysHosts.value = next
        jsBlockedByHost.remove(host)
        _jsBlockedTick.value = System.nanoTime()
        onRulesChanged()
    }

    fun revokeJsAlways(ctx: Context, host: String) {
        val clean = UhShieldUrlCleaner.normalizeHost(host)
        jsAllowOnceHosts.remove(clean)
        val next = _jsAllowAlwaysHosts.value - clean
        UhShieldStorage.prefs(ctx).edit().putStringSet(UhShieldStorage.KEY_JS_ALLOW_HOSTS, next).apply()
        _jsAllowAlwaysHosts.value = next
        _jsBlockedTick.value = System.nanoTime()
        onRulesChanged()
    }

    fun isJsAllowedForHost(urlOrHost: String): Boolean {
        val host = UhShieldUrlCleaner.normalizeHost(urlOrHost)
        if (host.isBlank()) return false
        return host in jsAllowOnceHosts || host in _jsAllowAlwaysHosts.value
    }

    fun isHttpException(urlOrHost: String): Boolean {
        val host = UhShieldUrlCleaner.normalizeHost(urlOrHost)
        if (host.isBlank()) return false
        return host in _httpExceptionHosts.value
    }

    fun addHttpException(ctx: Context, urlOrHost: String) {
        val host = UhShieldUrlCleaner.normalizeHost(urlOrHost)
        if (host.isBlank()) return
        val next = _httpExceptionHosts.value + host
        UhShieldStorage.prefs(ctx).edit().putStringSet(UhShieldStorage.KEY_HTTP_EXCEPTION_HOSTS, next).apply()
        _httpExceptionHosts.value = next
    }

    fun removeHttpException(ctx: Context, host: String) {
        val clean = UhShieldUrlCleaner.normalizeHost(host)
        val next = _httpExceptionHosts.value - clean
        UhShieldStorage.prefs(ctx).edit().putStringSet(UhShieldStorage.KEY_HTTP_EXCEPTION_HOSTS, next).apply()
        _httpExceptionHosts.value = next
    }

    fun isRedirectToastMuted(urlOrHost: String): Boolean {
        val host = UhShieldUrlCleaner.normalizeHost(urlOrHost)
        return host.isNotBlank() && host in _mutedRedirectHosts.value
    }

    fun muteRedirectToastForHost(ctx: Context, urlOrHost: String) {
        val host = UhShieldUrlCleaner.normalizeHost(urlOrHost)
        if (host.isBlank()) return
        val next = _mutedRedirectHosts.value + host
        UhShieldStorage.prefs(ctx).edit().putStringSet(UhShieldStorage.KEY_MUTED_REDIRECT_HOSTS, next).apply()
        _mutedRedirectHosts.value = next
        _blockedRedirectEvent.value = null
    }

    fun unmuteRedirectToastForHost(ctx: Context, host: String) {
        val clean = UhShieldUrlCleaner.normalizeHost(host)
        val next = _mutedRedirectHosts.value - clean
        UhShieldStorage.prefs(ctx).edit().putStringSet(UhShieldStorage.KEY_MUTED_REDIRECT_HOSTS, next).apply()
        _mutedRedirectHosts.value = next
    }

    fun reportBlockedRedirect(sourceHost: String, targetUrl: String, isPopupTab: Boolean = false) {
        val cleanSource = UhShieldUrlCleaner.normalizeHost(sourceHost)
        if (cleanSource.isNotBlank() && cleanSource in _mutedRedirectHosts.value) return
        val cleanTarget = UhShieldUrlCleaner.normalizeHost(targetUrl)
        if (cleanTarget.isBlank() && targetUrl.isBlank()) return
        val prev = _blockedRedirectEvent.value
        val nextCount = if (prev != null && prev.sourceHost == cleanSource) prev.blockedCount + 1 else 1
        _blockedRedirectEvent.value = BlockedRedirectEvent(
            id = System.nanoTime(),
            sourceHost = cleanSource,
            targetUrl = targetUrl,
            targetHost = cleanTarget.ifBlank { targetUrl.take(40) },
            isPopupTab = isPopupTab,
            blockedCount = nextCount,
        )
    }

    fun dismissBlockedRedirect(eventId: Long? = null) {
        if (eventId == null || _blockedRedirectEvent.value?.id == eventId) {
            _blockedRedirectEvent.value = null
        }
    }

    fun allowRedirectOnce(urlOrHost: String) {
        val host = UhShieldUrlCleaner.normalizeHost(urlOrHost)
        if (host.isBlank()) return
        redirectAllowOnceHosts.add(host)
        _blockedRedirectEvent.value = null
        onLightweightConfigChanged()
    }
}

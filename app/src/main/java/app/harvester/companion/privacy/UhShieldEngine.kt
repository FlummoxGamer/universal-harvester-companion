package app.harvester.companion.privacy

import android.content.Context
import app.harvester.companion.SettingsPrefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.net.URI
import java.security.SecureRandom
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * UH Shield public facade — coordinates network/cosmetic/native protection layers
 * across [UhShieldStatsTracker], [UhShieldSiteRules], [UhShieldListSyncManager],
 * [UhShieldStorage], [UhShieldPayloadBuilder], and [UhShieldUrlCleaner].
 */
object UhShieldEngine {

    val BUILT_IN_LISTS: List<FilterListDef>
        get() = UhShieldCatalog.BUILT_IN_LISTS

    val FILTER_CATEGORIES: List<FilterCategoryDef>
        get() = UhShieldCatalog.FILTER_CATEGORIES

    data class State(
        val level: ShieldLevel = ShieldLevel.AGGRESSIVE,
        val pausedHosts: Set<String> = emptySet(),
        val lifetimeStats: ShieldStatsSnapshot = ShieldStatsSnapshot(),
        val lists: List<FilterListStatus> = emptyList(),
        val categories: List<FilterCategoryStatus> = emptyList(),
        val customUserRules: String = "",
        val totalCompiledRules: Int = 0,
        val isSyncing: Boolean = false,
        val lastSyncMs: Long = 0L,
        val lastSyncError: String? = null,
    )

    private val initialized = AtomicBoolean(false)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var appContext: Context? = null

    @Volatile
    var onCompiledRulesUpdated: (() -> Unit)? = null

    @Volatile
    var onLightweightConfigUpdated: (() -> Unit)? = null

    @Volatile
    var onCnameBlockedDiscovered: ((subdomain: String, target: String, isTracker: Boolean) -> Unit)? = null

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    val fpSessionSalt: String = run {
        val bytes = ByteArray(16)
        SecureRandom().nextBytes(bytes)
        bytes.joinToString("") { "%02x".format(it) }
    }

    private val siteRules = UhShieldSiteRules(
        onRulesChanged = { onCompiledRulesUpdated?.invoke() },
        onLightweightConfigChanged = {
            val lightCb = onLightweightConfigUpdated
            if (lightCb != null) lightCb.invoke() else onCompiledRulesUpdated?.invoke()
        },
    )

    private val statsTracker = UhShieldStatsTracker(
        onLifetimeStatsUpdated = { snapshot ->
            _state.update { it.copy(lifetimeStats = snapshot) }
        },
        onTabHostCleared = { host ->
            siteRules.clearTransientForHost(host)
        },
    )

    private val listSyncManager = UhShieldListSyncManager(
        scope = scope,
        stateFlow = _state,
        onCompiledUpdated = { onCompiledRulesUpdated?.invoke() },
    )

    private val listCoordinator = UhShieldListCoordinator(
        stateFlow = _state,
        listSyncManager = listSyncManager,
    )

    val hostStatsTick: StateFlow<Long> get() = statsTracker.hostStatsTick
    val requestLogTick: StateFlow<Long> get() = statsTracker.requestLogTick
    val jsBlockedTick: StateFlow<Long> get() = siteRules.jsBlockedTick
    val jsAllowAlwaysHosts: StateFlow<Set<String>> get() = siteRules.jsAllowAlwaysHosts
    val httpExceptionHosts: StateFlow<Set<String>> get() = siteRules.httpExceptionHosts
    val blockedRedirectEvent: StateFlow<BlockedRedirectEvent?> get() = siteRules.blockedRedirectEvent

    fun init(ctx: Context) {
        if (!initialized.compareAndSet(false, true)) return
        val app = ctx.applicationContext
        appContext = app

        val prefs = UhShieldStorage.prefs(app)
        val level = ShieldLevel.fromCode(SettingsPrefs.getInt(app, SettingsPrefs.K_PG_SHIELD_LEVEL, ShieldLevel.AGGRESSIVE.code))
        val paused = prefs.getStringSet(UhShieldStorage.KEY_PAUSED_HOSTS, emptySet())?.toSet() ?: emptySet()
        val jsAlways = prefs.getStringSet(UhShieldStorage.KEY_JS_ALLOW_HOSTS, emptySet())?.toSet() ?: emptySet()
        val httpExc = prefs.getStringSet(UhShieldStorage.KEY_HTTP_EXCEPTION_HOSTS, emptySet())?.toSet() ?: emptySet()
        val mutedRedirects = prefs.getStringSet(UhShieldStorage.KEY_MUTED_REDIRECT_HOSTS, emptySet())?.toSet() ?: emptySet()
        val ads = prefs.getLong(UhShieldStorage.KEY_STATS_ADS, 0L)
        val trackers = prefs.getLong(UhShieldStorage.KEY_STATS_TRACKERS, 0L)
        val savedMs = prefs.getLong(UhShieldStorage.KEY_STATS_SAVED_MS, 0L)
        val lastSync = prefs.getLong(UhShieldStorage.KEY_LAST_SYNC_MS, 0L)
        val userRules = prefs.getString(UhShieldStorage.KEY_CUSTOM_RULES, "") ?: ""

        siteRules.seedFromPrefs(jsAlways, httpExc, mutedRedirects)
        statsTracker.seedLifetime(ads, trackers, savedMs)

        val enabledIds = UhShieldStorage.getEnabledListIds(app)
        _state.value = State(
            level = level,
            pausedHosts = paused,
            lifetimeStats = ShieldStatsSnapshot(ads, trackers, savedMs),
            customUserRules = userRules,
            lastSyncMs = lastSync,
        )

        scope.launch {
            listSyncManager.seedBootstrapIfEnabled(enabledIds)
            val statuses = UhShieldStorage.loadListStatuses(app)
            val cats = listSyncManager.buildCategoryStatuses(statuses)
            _state.update { cur ->
                cur.copy(
                    lists = statuses,
                    categories = cats,
                    totalCompiledRules = listSyncManager.estimateActiveRules(
                        statuses,
                        cur.customUserRules,
                        listSyncManager.compiledSet.totalRules,
                    ),
                )
            }
            listSyncManager.recompileFromDisk(app)
            val activeIds = UhShieldStorage.getEnabledListIds(app)
            val stale = (System.currentTimeMillis() - lastSync) > TimeUnit.HOURS.toMillis(24)
            val anyMissingOnDisk = activeIds.any { id ->
                val f = UhShieldStorage.listCacheFile(app, id)
                !f.exists() || f.length() < 64L
            }
            if (activeIds.isNotEmpty() && (stale || anyMissingOnDisk)) {
                syncEnabledLists(force = false)
            }
            delay(2_000L)
            listSyncManager.schedulePeriodicSync(app)
        }
    }

    fun setLevel(level: ShieldLevel) {
        val ctx = appContext ?: return
        SettingsPrefs.setInt(ctx, SettingsPrefs.K_PG_SHIELD_LEVEL, level.code)
        SettingsPrefs.setBool(ctx, SettingsPrefs.K_PG_ADS, level != ShieldLevel.OFF)
        _state.update { it.copy(level = level) }
        onCompiledRulesUpdated?.invoke()
    }

    fun isSitePaused(urlOrHost: String): Boolean {
        val host = normalizeHost(urlOrHost)
        return host.isNotBlank() && host in _state.value.pausedHosts
    }

    fun toggleSitePaused(urlOrHost: String): Boolean {
        val host = normalizeHost(urlOrHost)
        val ctx = appContext ?: return false
        if (host.isBlank()) return false
        val next = _state.value.pausedHosts.toMutableSet()
        val paused = if (host in next) {
            next.remove(host)
            false
        } else {
            next.add(host)
            true
        }
        UhShieldStorage.prefs(ctx).edit().putStringSet(UhShieldStorage.KEY_PAUSED_HOSTS, next).apply()
        _state.update { it.copy(pausedHosts = next) }
        onCompiledRulesUpdated?.invoke()
        return paused
    }

    fun pauseSite(urlOrHost: String): Boolean {
        val host = normalizeHost(urlOrHost)
        val ctx = appContext ?: return false
        if (host.isBlank()) return false
        if (host in _state.value.pausedHosts) return false
        val next = _state.value.pausedHosts + host
        UhShieldStorage.prefs(ctx).edit().putStringSet(UhShieldStorage.KEY_PAUSED_HOSTS, next).apply()
        _state.update { it.copy(pausedHosts = next) }
        onCompiledRulesUpdated?.invoke()
        return true
    }

    fun removePausedHost(host: String) {
        val clean = normalizeHost(host)
        val ctx = appContext ?: return
        val next = _state.value.pausedHosts - clean
        UhShieldStorage.prefs(ctx).edit().putStringSet(UhShieldStorage.KEY_PAUSED_HOSTS, next).apply()
        _state.update { it.copy(pausedHosts = next) }
        onCompiledRulesUpdated?.invoke()
    }

    // ─── Per-Site JS / HTTP / Redirect Overrides ────────────────────────────

    fun reportJsBlocked(pageHost: String, totalBlocked: Int, blockedDomains: Map<String, Int>) =
        siteRules.reportJsBlocked(pageHost, totalBlocked, blockedDomains)

    fun clearJsBlockedForHost(urlOrHost: String) = siteRules.clearJsBlockedForHost(urlOrHost)

    fun getJsBlockedState(urlOrHost: String): JsBlockedPageState? = siteRules.getJsBlockedState(urlOrHost)

    fun allowJsOnce(urlOrHost: String) = siteRules.allowJsOnce(urlOrHost)

    fun allowJsAlways(urlOrHost: String) {
        val ctx = appContext ?: return
        siteRules.allowJsAlways(ctx, urlOrHost)
    }

    fun revokeJsAlways(host: String) {
        val ctx = appContext ?: return
        siteRules.revokeJsAlways(ctx, host)
    }

    fun isJsAllowedForHost(urlOrHost: String): Boolean = siteRules.isJsAllowedForHost(urlOrHost)

    fun isHttpException(urlOrHost: String): Boolean = siteRules.isHttpException(urlOrHost)

    fun addHttpException(urlOrHost: String) {
        val ctx = appContext ?: return
        siteRules.addHttpException(ctx, urlOrHost)
    }

    fun removeHttpException(host: String) {
        val ctx = appContext ?: return
        siteRules.removeHttpException(ctx, host)
    }

    fun reportBlockedRedirect(sourceHost: String, targetUrl: String, isPopupTab: Boolean = false) =
        siteRules.reportBlockedRedirect(sourceHost, targetUrl, isPopupTab)

    fun dismissBlockedRedirect(eventId: Long? = null) = siteRules.dismissBlockedRedirect(eventId)

    fun allowRedirectOnce(urlOrHost: String) = siteRules.allowRedirectOnce(urlOrHost)

    fun muteRedirectToastForHost(urlOrHost: String) {
        val ctx = appContext ?: return
        siteRules.muteRedirectToastForHost(ctx, urlOrHost)
    }

    fun unmuteRedirectToastForHost(host: String) {
        val ctx = appContext ?: return
        siteRules.unmuteRedirectToastForHost(ctx, host)
    }

    // ─── Request Inspector, CNAME Unmasking & Stats ─────────────────────────

    fun recordRequestLogBatch(entries: List<RequestLogEntry>) = statsTracker.recordRequestLogBatch(entries)

    fun getRequestLogForHost(urlOrHost: String): List<RequestLogEntry> = statsTracker.getRequestLogForHost(urlOrHost)

    fun clearRequestLogForHost(urlOrHost: String) = statsTracker.clearRequestLogForHost(urlOrHost)

    fun resolveCnameAsync(subdomain: String) {
        val clean = normalizeHost(subdomain)
        if (clean.isBlank()) return
        scope.launch {
            val target = UhCnameUnmasker.resolveCnameBlocking(clean)
            if (target.isBlank()) return@launch
            val set = listSyncManager.compiledSet
            if (UhShieldUrlCleaner.matchesDomainSet(target, set.exceptionDomains)) return@launch
            val isAd = UhShieldUrlCleaner.matchesDomainSet(target, set.adDomains) ||
                UhShieldUrlCleaner.matchesDomainSet(target, set.thirdPartyAdDomains)
            val isTracker = !isAd && (
                UhShieldUrlCleaner.matchesDomainSet(target, set.trackerDomains) ||
                    UhShieldUrlCleaner.matchesDomainSet(target, set.thirdPartyTrackerDomains)
                )
            if (isAd || isTracker) {
                onCnameBlockedDiscovered?.invoke(clean, target, isTracker)
            }
        }
    }

    fun getHostStats(urlOrHost: String): ShieldStatsSnapshot = statsTracker.getHostStats(urlOrHost)

    fun resetHostStats(urlOrHost: String) = statsTracker.resetHostStats(urlOrHost)

    fun onTabNavigated(tabId: String, newUrl: String) = statsTracker.onTabNavigated(tabId, newUrl)

    fun recordGeckoEtpTrackers(tabId: String, pageUrl: String, currentGeckoCount: Int, isLoading: Boolean = false) =
        statsTracker.recordGeckoEtpTrackers(appContext, tabId, pageUrl, currentGeckoCount, isLoading)

    fun recordBlockedEvent(pageHost: String, isTracker: Boolean, count: Int = 1) =
        statsTracker.recordBlockedEvent(appContext, pageHost, isTracker, count)

    fun resetLifetimeStats() {
        val ctx = appContext ?: return
        statsTracker.resetLifetimeStats(ctx)
    }

    // ─── Filter Lists & Custom Rules ────────────────────────────────────────

    fun setCategoryEnabled(categoryId: String, enabled: Boolean) {
        val ctx = appContext ?: return
        listCoordinator.setCategoryEnabled(ctx, categoryId, enabled)
    }

    fun setListEnabled(listId: String, enabled: Boolean) {
        val ctx = appContext ?: return
        listCoordinator.setListEnabled(ctx, listId, enabled)
    }

    fun addCustomFilterList(name: String, url: String): Boolean {
        val ctx = appContext ?: return false
        return listCoordinator.addCustomFilterList(ctx, name, url)
    }

    fun removeCustomFilterList(listId: String) {
        val ctx = appContext ?: return
        listCoordinator.removeCustomFilterList(ctx, listId)
    }

    fun saveCustomUserRules(rulesText: String) {
        val ctx = appContext ?: return
        listCoordinator.saveCustomUserRules(ctx, rulesText)
    }

    fun appendCustomRule(ruleLine: String): Boolean {
        val ctx = appContext ?: return false
        return listCoordinator.appendCustomRule(ctx, ruleLine)
    }

    fun syncEnabledLists(force: Boolean = true) {
        val ctx = appContext ?: return
        if (_state.value.isSyncing && !force) return
        scope.launch {
            listSyncManager.syncEnabledListsSuspend(ctx)
        }
    }

    internal suspend fun syncEnabledListsSuspend(ctx: Context): Boolean =
        listSyncManager.syncEnabledListsSuspend(ctx)

    // ─── Request Classification & WebExtension Payload Builders ─────────────

    fun classifyRequest(requestUrl: String, pageUrl: String, isThirdParty: Boolean): Int {
        val st = _state.value
        if (st.level == ShieldLevel.OFF) return 0
        val pageHost = normalizeHost(pageUrl)
        if (pageHost.isNotBlank() && pageHost in st.pausedHosts) return 0

        val reqHost = normalizeHost(requestUrl)
        if (reqHost.isBlank()) return 0

        val set = listSyncManager.compiledSet
        if (UhShieldUrlCleaner.matchesDomainSet(reqHost, set.exceptionDomains)) return 0
        if (isThirdParty && UhShieldUrlCleaner.matchesDomainSet(reqHost, set.thirdPartyExceptionDomains)) return 0
        if (st.level == ShieldLevel.STANDARD && !isThirdParty) return 0

        if (UhShieldUrlCleaner.matchesDomainSet(reqHost, set.adDomains)) return 1
        if (UhShieldUrlCleaner.matchesDomainSet(reqHost, set.trackerDomains)) return 2
        if (isThirdParty) {
            if (UhShieldUrlCleaner.matchesDomainSet(reqHost, set.thirdPartyAdDomains)) return 1
            if (UhShieldUrlCleaner.matchesDomainSet(reqHost, set.thirdPartyTrackerDomains)) return 2
        }
        return 0
    }

    fun buildExtensionRuntimePayload(ctx: Context): JSONObject =
        UhShieldPayloadBuilder.buildExtensionRuntimePayload(
            ctx = ctx,
            state = _state.value,
            compiledSet = listSyncManager.compiledSet,
            jsAllowOnceHosts = siteRules.jsAllowOnceHosts,
            jsAllowAlwaysHosts = siteRules.jsAllowAlwaysHosts.value,
            redirectAllowOnceHosts = siteRules.redirectAllowOnceHosts,
            fpSessionSalt = fpSessionSalt,
        )

    fun buildChunkedRuntimeMessages(ctx: Context): List<JSONObject> =
        UhShieldPayloadBuilder.buildChunkedRuntimeMessages(
            ctx = ctx,
            state = _state.value,
            compiledSet = listSyncManager.compiledSet,
            jsAllowOnceHosts = siteRules.jsAllowOnceHosts,
            jsAllowAlwaysHosts = siteRules.jsAllowAlwaysHosts.value,
            redirectAllowOnceHosts = siteRules.redirectAllowOnceHosts,
            fpSessionSalt = fpSessionSalt,
        )

    fun getCosmeticSelectorsForHost(pageUrl: String): List<String> =
        UhShieldPayloadBuilder.getCosmeticSelectorsForHost(
            pageUrl = pageUrl,
            state = _state.value,
            compiledSet = listSyncManager.compiledSet,
        )

    fun buildPageProtectPayload(ctx: Context, pageUrl: String): JSONObject =
        UhShieldPayloadBuilder.buildPageProtectPayload(
            ctx = ctx,
            pageUrl = pageUrl,
            state = _state.value,
            compiledSet = listSyncManager.compiledSet,
            fpSessionSalt = fpSessionSalt,
        )

    fun cleanTrackingUrl(rawUrl: String, stripTrackers: Boolean = true, deAmp: Boolean = true): String =
        UhShieldUrlCleaner.cleanTrackingUrl(rawUrl, stripTrackers, deAmp)

    fun normalizeHost(urlOrHost: String): String =
        UhShieldUrlCleaner.normalizeHost(urlOrHost)
}

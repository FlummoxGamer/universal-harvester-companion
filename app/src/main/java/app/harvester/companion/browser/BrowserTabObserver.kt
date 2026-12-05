package app.harvester.companion.browser

import android.view.View
import androidx.core.view.ViewCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.fragment.NavHostFragment
import app.harvester.companion.R
import app.harvester.companion.ThemePrefs
import app.harvester.companion.UHLog
import app.harvester.companion.browser.reader.ReaderModeManager
import app.harvester.companion.browser.tabs.TabPreviewCache
import app.harvester.companion.components.Components
import app.harvester.companion.privacy.ShieldLevel
import app.harvester.companion.privacy.UhNavigationCompatState
import app.harvester.companion.privacy.UhPrivacyController
import app.harvester.companion.privacy.UhShieldEngine
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import mozilla.components.browser.state.selector.selectedTab
import mozilla.components.concept.engine.Engine
import mozilla.components.concept.engine.EngineView

/**
 * Observes browser store state changes + live navigation destination URLs for active tab navigation,
 * auto-shred on tab close, empty-tab home navigation, native tracker delta syncing, compositor cover
 * updates, and 10s target-host stall recovery into reversible Compatibility Mode.
 */
internal object BrowserTabObserver {

    private const val HTTPS_STALL_WATCHDOG_MS = 4_500L
    private const val STALL_WATCHDOG_MS = 10_000L

    fun observe(
        fragment: Fragment,
        components: Components,
        viewModel: BrowserViewModel,
        initialUrl: String?,
        browserLayoutProvider: () -> View?,
        engineViewProvider: () -> EngineView?,
        compositorHelper: BrowserGeckoCompositorHelper,
        schedulePreviewCapture: (Long) -> Unit,
    ) {
        var lastTabId: String? = null
        var lastNormalizedHost: String? = null
        var lastTabPrivate: Boolean? = null
        var lastTabLoading = false
        var lastFullScreen = false
        var lastProgressBucket = -1
        var hadSelectedTab = components.store.state.selectedTab != null
        var navigatedHomeOnEmpty = false
        var prevTabUrls = mapOf<String, String>()
        var httpsStallWatchdogJob: Job? = null
        var httpsStallWatchdogKey: String? = null
        var stallWatchdogJob: Job? = null
        var stallWatchdogKey: String? = null

        fragment.viewLifecycleOwner.lifecycleScope.launch {
            fragment.viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                combine(
                    components.store.stateFlow,
                    UhNavigationCompatState.liveNavigationTarget,
                ) { state, liveTarget ->
                    state to liveTarget
                }.collect { (state, liveTarget) ->
                    val currentTabUrls = state.tabs.associate { it.id to it.content.url }
                    if (prevTabUrls.isNotEmpty()) {
                        val remainingUrls = currentTabUrls.values.toList()
                        val ctx = fragment.context
                        if (ctx != null) {
                            for ((closedId, closedUrl) in prevTabUrls) {
                                if (closedId !in currentTabUrls && closedUrl.isNotBlank()) {
                                    UhPrivacyController.onTabClosedCheckAutoShred(ctx, closedUrl, remainingUrls)
                                }
                            }
                        }
                    }
                    prevTabUrls = currentTabUrls

                    val tab = state.selectedTab
                    if (tab == null) {
                        httpsStallWatchdogJob?.cancel()
                        httpsStallWatchdogJob = null
                        httpsStallWatchdogKey = null
                        stallWatchdogJob?.cancel()
                        stallWatchdogJob = null
                        stallWatchdogKey = null
                        UhNavigationCompatState.clearLiveNavigationTarget()
                        if (hadSelectedTab || initialUrl.isNullOrBlank()) {
                            TabPreviewCache.setLastActiveBitmap(null)
                            try {
                                engineViewProvider()?.release()
                            } catch (_: Exception) {}
                            if (!navigatedHomeOnEmpty && fragment.isAdded) {
                                navigatedHomeOnEmpty = true
                                val nav = try {
                                    NavHostFragment.findNavController(fragment)
                                } catch (_: Exception) {
                                    null
                                }
                                if (nav != null && nav.currentDestination?.id == R.id.browserFragment) {
                                    if (!nav.popBackStack(R.id.homeFragment, false)) {
                                        nav.navigate(R.id.homeFragment)
                                    }
                                }
                            }
                        }
                        return@collect
                    }

                    hadSelectedTab = true
                    navigatedHomeOnEmpty = false

                    val content = tab.content
                    viewModel.refreshBookmarkState(content.url)

                    if (content.fullScreen != lastFullScreen) {
                        lastFullScreen = content.fullScreen
                        browserLayoutProvider()?.let { ViewCompat.requestApplyInsets(it) }
                    }

                    val tabChanged = tab.id != lastTabId
                    if (tabChanged && lastTabId != null) {
                        UhNavigationCompatState.clearLiveNavigationTarget()
                    }
                    val committedHost = UhShieldEngine.normalizeHost(content.url)
                    if (!content.loading && liveTarget != null &&
                        (committedHost == liveTarget.host || (System.currentTimeMillis() - liveTarget.updatedAtMs) > 1_200L)
                    ) {
                        UhNavigationCompatState.clearLiveNavigationTarget()
                    }

                    val effectiveUrl = UhNavigationCompatState.resolveEffectiveDisplayUrl(
                        rawTabUrl = content.url,
                        isPageLoading = content.loading,
                        pendingUrl = viewModel.pendingUrl.value,
                        liveTarget = liveTarget,
                    )
                    val effectiveHost = UhShieldEngine.normalizeHost(effectiveUrl).ifBlank { committedHost }
                    val hostChanged = effectiveHost != lastNormalizedHost

                    if (tabChanged || hostChanged || tab.content.private != lastTabPrivate) {
                        lastTabId = tab.id
                        lastNormalizedHost = effectiveHost
                        lastTabPrivate = tab.content.private
                        lastProgressBucket = -1
                        UHLog.setPrivateModeActive(tab.content.private)
                        viewModel.setToolbarAutoHidden(false)
                        UhShieldEngine.onTabNavigated(tab.id, effectiveUrl)
                        if (effectiveUrl.startsWith("http", ignoreCase = true)) {
                            UHLog.i(
                                "nav_diag",
                                "tab=${tab.id} target=$effectiveUrl raw=${content.url} loading=${content.loading} prog=${content.progress}% compat=${UhNavigationCompatState.isHostAutoCompat(effectiveHost)}",
                            )
                        }
                        fragment.context?.let { ctx ->
                            UhPrivacyController.syncPerSiteEngineProtections(
                                ctx = ctx,
                                url = effectiveUrl,
                                isPrivate = tab.content.private,
                            )
                            if (!ReaderModeManager.state.value.isActive) {
                                val bg = ThemePrefs.resolveBackgroundColorInt(ctx)
                                compositorHelper.applyClearColor(tab, bg)
                                if ((tabChanged || hostChanged) && content.loading) {
                                    compositorHelper.applyCoverColor(engineViewProvider()?.asView(), bg)
                                }
                            }
                        }
                        if (tabChanged && !content.loading && content.url.isNotBlank() && content.url != "about:blank") {
                            schedulePreviewCapture(350L)
                        }
                    }

                    val progressBucket = when {
                        !content.loading && content.progress >= 99 -> 100
                        content.progress >= 80 -> 80
                        content.progress >= 50 -> 50
                        content.progress >= 20 -> 25
                        content.loading -> 0
                        else -> -1
                    }
                    if (progressBucket >= 0 && progressBucket != lastProgressBucket && effectiveUrl.startsWith("http", ignoreCase = true)) {
                        lastProgressBucket = progressBucket
                        UHLog.i(
                            "nav_diag",
                            "progress=${content.progress}% loading=${content.loading} host=$effectiveHost raw=${content.url}",
                        )
                    }

                    if (!lastTabLoading && content.loading && content.progress < 25) {
                        compositorHelper.applyNativeCover(
                            context = fragment.context,
                            selectedTab = tab,
                            forceCoverUntilPaint = true,
                        )
                    }

                    if (lastTabLoading && !content.loading && content.url.isNotBlank() && content.url != "about:blank") {
                        schedulePreviewCapture(280L)
                    }
                    lastTabLoading = content.loading

                    val isWebUrl = effectiveUrl.startsWith("http://", ignoreCase = true) ||
                        effectiveUrl.startsWith("https://", ignoreCase = true)
                    if (!content.loading || content.progress >= 90 || !isWebUrl || effectiveHost.isBlank() || content.private) {
                        if (httpsStallWatchdogJob != null) {
                            httpsStallWatchdogJob?.cancel()
                            httpsStallWatchdogJob = null
                            httpsStallWatchdogKey = null
                        }
                        if (stallWatchdogJob != null) {
                            stallWatchdogJob?.cancel()
                            stallWatchdogJob = null
                            stallWatchdogKey = null
                        }
                    } else {
                        // A) 25% HTTPS stall detection (TLS/HTTPS-Only hang) -> fast HTTP + Clean Compatibility Mode fallback
                        val isHttps = effectiveUrl.startsWith("https://", ignoreCase = true)
                        if (isHttps && content.progress <= 40 && !UhShieldEngine.isHttpException(effectiveUrl)) {
                            val httpsKey = "${tab.id}|$effectiveHost|https"
                            if (httpsKey != httpsStallWatchdogKey) {
                                httpsStallWatchdogJob?.cancel()
                                httpsStallWatchdogKey = httpsKey
                                val watchedTabId = tab.id
                                val watchedHost = effectiveHost
                                val watchedUrl = effectiveUrl
                                httpsStallWatchdogJob = launch {
                                    delay(HTTPS_STALL_WATCHDOG_MS)
                                    val ctx = fragment.context ?: return@launch
                                    val latestTab = components.store.state.selectedTab ?: return@launch
                                    if (latestTab.id != watchedTabId) return@launch
                                    val latestEffectiveUrl = UhNavigationCompatState.resolveEffectiveDisplayUrl(
                                        rawTabUrl = latestTab.content.url,
                                        isPageLoading = latestTab.content.loading,
                                        pendingUrl = viewModel.pendingUrl.value,
                                        liveTarget = UhNavigationCompatState.liveNavigationTarget.value,
                                    )
                                    val latestEffectiveHost = UhShieldEngine.normalizeHost(latestEffectiveUrl)
                                    if (latestEffectiveHost != watchedHost) return@launch
                                    if (!latestTab.content.loading || latestTab.content.progress > 40) return@launch
                                    if (!latestEffectiveUrl.startsWith("https://", ignoreCase = true)) return@launch

                                    val httpUrl = "http://" + latestEffectiveUrl.substring(8)
                                    val shieldActive = UhShieldEngine.state.value.level != ShieldLevel.OFF &&
                                        !UhShieldEngine.isSitePaused(httpUrl)
                                    UhPrivacyController.enableTabCompatibilityMode(
                                        ctx = ctx,
                                        components = components,
                                        tabId = watchedTabId,
                                        urlOrHost = httpUrl,
                                        pauseShield = shieldActive,
                                        allowHttp = true,
                                    )
                                    UHLog.w(
                                        "nav_diag",
                                        "HTTPS stall at ${latestTab.content.progress}% for $watchedHost after ${HTTPS_STALL_WATCHDOG_MS}ms; switching to $httpUrl with Clean Compatibility Mode",
                                    )
                                    UhNavigationCompatState.showCompatibilityMode(
                                        tabId = watchedTabId,
                                        host = watchedHost,
                                        url = httpUrl,
                                        pausedShield = shieldActive,
                                        allowedHttp = true,
                                    )
                                    viewModel.setPendingUrl(httpUrl)
                                    UhNavigationCompatState.onMainFrameNavigating(httpUrl, watchedHost)
                                    components.useCases.sessionUseCases.loadUrl(httpUrl, watchedTabId)
                                }
                            }
                        } else if (httpsStallWatchdogJob != null) {
                            httpsStallWatchdogJob?.cancel()
                            httpsStallWatchdogJob = null
                            httpsStallWatchdogKey = null
                        }

                        // B) General 10s target-host stall recovery into reversible Clean Compatibility Mode
                        val key = "${tab.id}|$effectiveHost"
                        if (key != stallWatchdogKey && !UhNavigationCompatState.isHostAutoCompat(effectiveHost)) {
                            stallWatchdogJob?.cancel()
                            stallWatchdogKey = key
                            val watchedTabId = tab.id
                            val watchedHost = effectiveHost
                            val watchedUrl = effectiveUrl
                            stallWatchdogJob = launch {
                                delay(STALL_WATCHDOG_MS)
                                val ctx = fragment.context ?: return@launch
                                val latestTab = components.store.state.selectedTab ?: return@launch
                                if (latestTab.id != watchedTabId) return@launch
                                val latestEffectiveUrl = UhNavigationCompatState.resolveEffectiveDisplayUrl(
                                    rawTabUrl = latestTab.content.url,
                                    isPageLoading = latestTab.content.loading,
                                    pendingUrl = viewModel.pendingUrl.value,
                                    liveTarget = UhNavigationCompatState.liveNavigationTarget.value,
                                )
                                val latestEffectiveHost = UhShieldEngine.normalizeHost(latestEffectiveUrl)
                                if (latestEffectiveHost != watchedHost) return@launch
                                if (!latestTab.content.loading || latestTab.content.progress >= 85) return@launch

                                val shieldActive = UhShieldEngine.state.value.level != ShieldLevel.OFF &&
                                    !UhShieldEngine.isSitePaused(watchedUrl)
                                val httpsOnlyActive = UhPrivacyController.buildHttpsOnlyMode(ctx) == Engine.HttpsOnlyMode.ENABLED &&
                                    !UhShieldEngine.isHttpException(watchedUrl)
                                UHLog.w(
                                    "nav_diag",
                                    "10s stall detected host=$watchedHost prog=${latestTab.content.progress}% raw=${latestTab.content.url} target=$latestEffectiveUrl shieldActive=$shieldActive httpsOnly=$httpsOnlyActive etpTrackers=${latestTab.trackingProtection.blockedTrackers.size}",
                                )

                                UhPrivacyController.enableTabCompatibilityMode(
                                    ctx = ctx,
                                    components = components,
                                    tabId = watchedTabId,
                                    urlOrHost = latestEffectiveUrl,
                                    pauseShield = shieldActive,
                                    allowHttp = httpsOnlyActive,
                                )
                                UHLog.i(
                                    "nav_compat",
                                    "Auto-recovering stalled host=$watchedHost progress=${latestTab.content.progress}% pausedShield=$shieldActive allowedHttp=$httpsOnlyActive url=$latestEffectiveUrl",
                                )
                                UhNavigationCompatState.showCompatibilityMode(
                                    tabId = watchedTabId,
                                    host = watchedHost,
                                    url = latestEffectiveUrl,
                                    pausedShield = shieldActive,
                                    allowedHttp = httpsOnlyActive,
                                )
                                viewModel.setPendingUrl(latestEffectiveUrl)
                                val latestCommittedHost = UhShieldEngine.normalizeHost(latestTab.content.url)
                                if (latestCommittedHost == watchedHost) {
                                    components.useCases.sessionUseCases.reload(watchedTabId)
                                } else {
                                    components.useCases.sessionUseCases.loadUrl(latestEffectiveUrl, watchedTabId)
                                }
                            }
                        }
                    }

                    val engineBlocked = tab.trackingProtection.blockedTrackers.size
                    if (engineBlocked > 0 && committedHost.isNotBlank()) {
                        UhShieldEngine.recordGeckoEtpTrackers(
                            tabId = tab.id,
                            pageUrl = content.url,
                            currentGeckoCount = engineBlocked,
                            isLoading = content.loading,
                        )
                    }
                }
            }
        }
    }
}

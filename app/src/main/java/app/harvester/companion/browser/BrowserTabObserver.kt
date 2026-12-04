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
import app.harvester.companion.components.appstate.AppAction
import app.harvester.companion.privacy.ShieldLevel
import app.harvester.companion.privacy.UhPrivacyController
import app.harvester.companion.privacy.UhShieldEngine
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import mozilla.components.browser.state.selector.selectedTab
import mozilla.components.concept.engine.Engine
import mozilla.components.concept.engine.EngineView

/**
 * Observes browser store state changes for active tab navigation, auto-shred on tab close,
 * empty-tab home navigation, native tracker delta syncing, compositor cover updates,
 * and automatic per-site stall recovery into reversible Compatibility Mode.
 */
internal object BrowserTabObserver {

    private const val STALL_WATCHDOG_MS = 11_000L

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
        var hadSelectedTab = components.store.state.selectedTab != null
        var navigatedHomeOnEmpty = false
        var prevTabUrls = mapOf<String, String>()
        var stallWatchdogJob: Job? = null
        var stallWatchdogKey: String? = null
        val autoRecoveredHosts = mutableSetOf<String>()

        fragment.viewLifecycleOwner.lifecycleScope.launch {
            fragment.viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                components.store.stateFlow.collect { state ->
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
                        stallWatchdogJob?.cancel()
                        stallWatchdogJob = null
                        stallWatchdogKey = null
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

                    val host = UhShieldEngine.normalizeHost(content.url)
                    val tabChanged = tab.id != lastTabId
                    val hostChanged = host != lastNormalizedHost
                    if (tabChanged || hostChanged || tab.content.private != lastTabPrivate) {
                        lastTabId = tab.id
                        lastNormalizedHost = host
                        lastTabPrivate = tab.content.private
                        UHLog.setPrivateModeActive(tab.content.private)
                        viewModel.setToolbarAutoHidden(false)
                        UhShieldEngine.onTabNavigated(tab.id, content.url)
                        fragment.context?.let { ctx ->
                            UhPrivacyController.syncPerSiteEngineProtections(
                                ctx = ctx,
                                url = content.url,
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

                    // Automatic per-site stall detection & reversible Compatibility Mode fallback
                    val isWebUrl = content.url.startsWith("http://", ignoreCase = true) ||
                        content.url.startsWith("https://", ignoreCase = true)
                    if (!content.loading || content.progress >= 90 || !isWebUrl || host.isBlank() || content.private) {
                        if (stallWatchdogJob != null) {
                            stallWatchdogJob?.cancel()
                            stallWatchdogJob = null
                            stallWatchdogKey = null
                        }
                    } else {
                        val key = "${tab.id}|$host"
                        if (key != stallWatchdogKey && host !in autoRecoveredHosts) {
                            stallWatchdogJob?.cancel()
                            stallWatchdogKey = key
                            val watchedTabId = tab.id
                            val watchedHost = host
                            val watchedUrl = content.url
                            stallWatchdogJob = launch {
                                delay(STALL_WATCHDOG_MS)
                                val ctx = fragment.context ?: return@launch
                                val latestTab = components.store.state.selectedTab ?: return@launch
                                if (latestTab.id != watchedTabId) return@launch
                                val latestHost = UhShieldEngine.normalizeHost(latestTab.content.url)
                                if (latestHost != watchedHost) return@launch
                                if (!latestTab.content.loading || latestTab.content.progress >= 85) return@launch

                                val shieldActive = UhShieldEngine.state.value.level != ShieldLevel.OFF &&
                                    !UhShieldEngine.isSitePaused(watchedUrl)
                                val httpsOnlyActive = UhPrivacyController.buildHttpsOnlyMode(ctx) == Engine.HttpsOnlyMode.ENABLED &&
                                    !UhShieldEngine.isHttpException(watchedUrl)
                                if (!shieldActive && !httpsOnlyActive) return@launch

                                autoRecoveredHosts.add(watchedHost)
                                if (shieldActive) {
                                    UhShieldEngine.pauseSite(watchedUrl)
                                }
                                if (httpsOnlyActive) {
                                    UhPrivacyController.allowHttpFallbackForSite(ctx, watchedUrl)
                                }
                                UhPrivacyController.syncPerSiteEngineProtections(
                                    ctx = ctx,
                                    url = watchedUrl,
                                    isPrivate = false,
                                )
                                components.appStore.dispatch(
                                    AppAction.SnackbarAction.ShowSnackbar("Reloading $watchedHost in Compatibility Mode"),
                                )
                                components.useCases.sessionUseCases.reload(watchedTabId)
                            }
                        }
                    }

                    val engineBlocked = tab.trackingProtection.blockedTrackers.size
                    if (engineBlocked > 0 && host.isNotBlank()) {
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

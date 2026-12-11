package app.harvester.companion.browser

import android.view.View
import androidx.core.view.ViewCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.fragment.NavHostFragment
import app.harvester.companion.GeckoWebExtensionBridge
import app.harvester.companion.R
import app.harvester.companion.ThemePrefs
import app.harvester.companion.UHLog
import app.harvester.companion.browser.reader.ReaderModeManager
import app.harvester.companion.browser.tabs.TabPreviewCache
import app.harvester.companion.components.Components
import app.harvester.companion.core.lifecycle.AppSleepManager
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
 * Observes browser store state changes + live navigation destination URLs for active tab sync,
 * auto-shred on tab close, empty-tab home navigation, tracker delta syncing, compositor covers,
 * and silent non-destructive HTTPS-Only fallback without disabling ad-blocking.
 */
internal object BrowserTabObserver {

    private const val SILENT_TLS_RECOVERY_MS = 8_500L

    fun observe(
        fragment: Fragment,
        components: Components,
        viewModel: BrowserViewModel,
        initialUrl: String?,
        browserLayoutProvider: () -> View?,
        previewOverlayProvider: () -> android.widget.ImageView? = { null },
        engineViewProvider: () -> EngineView?,
        compositorHelper: BrowserGeckoCompositorHelper,
        snapshotController: BrowserSnapshotTransitionController? = null,
        scrollCoordinator: BrowserScrollCoordinator? = null,
        surfaceHelper: BrowserSurfaceLifecycleHelper? = null,
        schedulePreviewCapture: (Long) -> Unit,
        isHostVisibleProvider: () -> Boolean = { true },
    ) {
        var lastTabId: String? = null
        var lastNormalizedHost: String? = null
        var lastTabPrivate: Boolean? = null
        var lastTabLoading = false
        var lastFullScreen = false
        var hadSelectedTab = components.store.state.selectedTab != null
        var navigatedHomeOnEmpty = false
        var prevTabUrls = mapOf<String, String>()
        var tlsRecoveryJob: Job? = null
        var tlsRecoveryKey: String? = null
        var observedSession: mozilla.components.concept.engine.EngineSession? = null
        var observedSessionListener: mozilla.components.concept.engine.EngineSession.Observer? = null

        fun detachSessionObserver() {
            val session = observedSession
            val listener = observedSessionListener
            if (session != null && listener != null) {
                runCatching { session.unregister(listener) }
            }
            observedSession = null
            observedSessionListener = null
        }

        fragment.viewLifecycleOwner.lifecycleScope.launch {
            try {
                fragment.viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                    try {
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
                                detachSessionObserver()
                                tlsRecoveryJob?.cancel()
                                tlsRecoveryJob = null
                                tlsRecoveryKey = null
                                UhNavigationCompatState.clearLiveNavigationTarget()
                                if (AppSleepManager.isRestoringSnapshot()) {
                                    return@collect
                                }
                                if (hadSelectedTab || initialUrl.isNullOrBlank()) {
                                    TabPreviewCache.setLastActiveBitmap(null)
                                    scrollCoordinator?.attachToSession(null)
                                    surfaceHelper?.setEngineViewportVisible(
                                        visible = false,
                                        compositor = compositorHelper,
                                        engineSession = null,
                                    )
                                    runCatching { engineViewProvider()?.release() }
                                    if (!navigatedHomeOnEmpty && fragment.isAdded) {
                                        navigatedHomeOnEmpty = true
                                        val nav = (fragment.activity as? app.harvester.companion.HomeActivity)
                                            ?.resolveActivityNavController()
                                            ?: runCatching { NavHostFragment.findNavController(fragment) }.getOrNull()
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

                            val currentSession = tab.engineState.engineSession
                            if (currentSession !== observedSession) {
                                detachSessionObserver()
                                scrollCoordinator?.attachToSession(currentSession)
                                if (currentSession != null) {
                                    val watchedTabId = tab.id
                                    val listener = object : mozilla.components.concept.engine.EngineSession.Observer {
                                        override fun onCrash() {
                                            val latest = components.store.state.selectedTab ?: return
                                            if (latest.id == watchedTabId) {
                                                compositorHelper.recoverTabProcess(
                                                    components = components,
                                                    tab = latest,
                                                    reason = "engine_onCrash",
                                                    context = fragment.context,
                                                    surfaceHelper = surfaceHelper,
                                                    scrollCoordinator = scrollCoordinator,
                                                )
                                            }
                                        }

                                        override fun onProcessKilled() {
                                            val latest = components.store.state.selectedTab ?: return
                                            if (latest.id == watchedTabId) {
                                                compositorHelper.recoverTabProcess(
                                                    components = components,
                                                    tab = latest,
                                                    reason = "engine_onProcessKilled",
                                                    context = fragment.context,
                                                    surfaceHelper = surfaceHelper,
                                                    scrollCoordinator = scrollCoordinator,
                                                )
                                            }
                                        }
                                    }
                                    currentSession.register(listener)
                                    observedSession = currentSession
                                    observedSessionListener = listener
                                }
                            }

                            if (tab.engineState.crashed || AppSleepManager.peekTabNeedsRecovery(tab.id)) {
                                compositorHelper.recoverTabProcess(
                                    components = components,
                                    tab = tab,
                                    reason = if (tab.engineState.crashed) "state_crashed" else "bg_process_killed",
                                    context = fragment.context,
                                    surfaceHelper = surfaceHelper,
                                    scrollCoordinator = scrollCoordinator,
                                )
                            }

                            val content = tab.content
                            viewModel.refreshBookmarkState(content.url)

                            if (content.fullScreen != lastFullScreen) {
                                lastFullScreen = content.fullScreen
                                browserLayoutProvider()?.let { ViewCompat.requestApplyInsets(it) }
                            }

                            val tabChanged = tab.id != lastTabId
                            val isSwitchBetweenTabs = tabChanged && lastTabId != null
                            if (isSwitchBetweenTabs) {
                                UhNavigationCompatState.clearLiveNavigationTarget()
                                if (!viewModel.isEditing.value && !fragment.isHidden && isHostVisibleProvider()) {
                                    snapshotController?.holdSnapshot(
                                        overlay = previewOverlayProvider(),
                                        tabId = tab.id,
                                        isPrivate = tab.content.private,
                                        fallbackToLastActive = false,
                                    )
                                }
                            }
                            val committedHost = UhShieldEngine.normalizeHost(content.url)
                            if (liveTarget != null && !content.loading) {
                                val age = System.currentTimeMillis() - liveTarget.updatedAtMs
                                if (committedHost == liveTarget.host || age > 30_000L) {
                                    UhNavigationCompatState.clearLiveNavigationTarget()
                                }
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
                                UHLog.setPrivateModeActive(tab.content.private)
                                if (tabChanged || hostChanged) {
                                    GeckoWebExtensionBridge.resetPageScrollable()
                                    GeckoWebExtensionBridge.resetPageThemeColor()
                                    scrollCoordinator?.resetBaseline()
                                    viewModel.snapToolbarProgress(hide = false, animate = false)
                                }
                                viewModel.setToolbarAutoHidden(false)
                                UhShieldEngine.onTabNavigated(tab.id, effectiveUrl)
                                fragment.context?.let { ctx ->
                                    UhPrivacyController.syncPerSiteEngineProtections(
                                        ctx = ctx,
                                        url = effectiveUrl,
                                        isPrivate = tab.content.private,
                                    )
                                    if (!ReaderModeManager.state.value.isActive) {
                                        val bg = ThemePrefs.resolveBackgroundColorInt(ctx)
                                        compositorHelper.applyClearColor(tab, bg)
                                        if (tabChanged && content.loading && content.progress < 15) {
                                            compositorHelper.applyCoverColor(engineViewProvider()?.asView(), bg)
                                        }
                                    }
                                }
                                if (tabChanged) {
                                    val visibleNow = isHostVisibleProvider() && !fragment.isHidden && !viewModel.isEditing.value
                                    compositorHelper.setSessionActive(currentSession, visibleNow)
                                    if (isSwitchBetweenTabs && visibleNow) {
                                        snapshotController?.releaseAfterFirstPaint(
                                            overlay = previewOverlayProvider(),
                                            engineView = engineViewProvider(),
                                            engineSession = currentSession,
                                        )
                                    }
                                }
                                if (tabChanged && isHostVisibleProvider() && !content.loading &&
                                    content.url.isNotBlank() && content.url != "about:blank"
                                ) {
                                    schedulePreviewCapture(350L)
                                }
                            }

                            if (!content.loading) {
                                compositorHelper.clearCover(engineViewProvider())
                                if (content.url.isNotBlank() && content.url != "about:blank") {
                                    viewModel.clearPendingUrl()
                                }
                            }

                            if (lastTabLoading && !content.loading && content.url.isNotBlank() && content.url != "about:blank") {
                                schedulePreviewCapture(280L)
                            }
                            lastTabLoading = content.loading

                    // Silent non-destructive HTTPS-Only recovery: only triggers if HTTPS-Only is enabled
                    // and a host stalls before TLS completion. Never disables ad-blocking or shows banners.
                    val ctxForTls = fragment.context
                    val httpsOnlyOn = ctxForTls != null &&
                        UhPrivacyController.buildHttpsOnlyMode(ctxForTls) == Engine.HttpsOnlyMode.ENABLED
                    val isHttps = effectiveUrl.startsWith("https://", ignoreCase = true)
                    if (!content.loading || content.progress > 25 || !isHttps || !httpsOnlyOn ||
                        content.private || effectiveHost.isBlank() || UhShieldEngine.isHttpException(effectiveUrl)
                    ) {
                        if (tlsRecoveryJob != null) {
                            tlsRecoveryJob?.cancel()
                            tlsRecoveryJob = null
                            tlsRecoveryKey = null
                        }
                    } else {
                        val recoveryKey = "${tab.id}|$effectiveHost"
                        if (recoveryKey != tlsRecoveryKey) {
                            tlsRecoveryJob?.cancel()
                            tlsRecoveryKey = recoveryKey
                            val watchedTabId = tab.id
                            val watchedHost = effectiveHost
                            tlsRecoveryJob = launch {
                                delay(SILENT_TLS_RECOVERY_MS)
                                val ctx = fragment.context ?: return@launch
                                val latestTab = components.store.state.selectedTab ?: return@launch
                                if (latestTab.id != watchedTabId) return@launch
                                val latestUrl = UhNavigationCompatState.resolveEffectiveDisplayUrl(
                                    rawTabUrl = latestTab.content.url,
                                    isPageLoading = latestTab.content.loading,
                                    pendingUrl = viewModel.pendingUrl.value,
                                    liveTarget = UhNavigationCompatState.liveNavigationTarget.value,
                                )
                                if (UhShieldEngine.normalizeHost(latestUrl) != watchedHost) return@launch
                                if (!latestTab.content.loading || latestTab.content.progress > 25) return@launch
                                if (!latestUrl.startsWith("https://", ignoreCase = true)) return@launch

                                val httpUrl = "http://" + latestUrl.substring(8)
                                UhPrivacyController.allowHttpFallbackForSite(ctx, httpUrl)
                                UHLog.w("nav_diag", "Silent HTTPS-Only fallback for $watchedHost after ${SILENT_TLS_RECOVERY_MS}ms (Shield remains active)")
                                viewModel.setPendingUrl(httpUrl)
                                UhNavigationCompatState.onMainFrameNavigating(httpUrl, watchedHost)
                                components.useCases.sessionUseCases.loadUrl(httpUrl, watchedTabId)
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
                    } finally {
                        detachSessionObserver()
                    }
                }
            } finally {
                detachSessionObserver()
            }
        }
    }
}

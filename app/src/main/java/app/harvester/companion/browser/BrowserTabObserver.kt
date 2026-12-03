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
import app.harvester.companion.privacy.UhPrivacyController
import app.harvester.companion.privacy.UhShieldEngine
import kotlinx.coroutines.launch
import mozilla.components.browser.state.selector.selectedTab
import mozilla.components.concept.engine.EngineView

/**
 * Observes browser store state changes for active tab navigation, auto-shred on tab close,
 * empty-tab home navigation, native tracker delta syncing, and compositor cover updates.
 */
internal object BrowserTabObserver {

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

                    val engineBlocked = tab.trackingProtection.blockedTrackers.size
                    if (engineBlocked > 0 && host.isNotBlank()) {
                        UhShieldEngine.recordGeckoEtpTrackers(
                            tabId = tab.id,
                            pageUrl = content.url,
                            currentGeckoCount = engineBlocked,
                            isLoading = content.loading,
                        )
                    }

                    if (content.url.isBlank() && content.loading) {
                        UHLog.w("web_warn", "Selected tab is loading a blank URL.")
                    }
                }
            }
        }
    }
}

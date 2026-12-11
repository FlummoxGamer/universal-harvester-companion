package app.harvester.companion.home.host

import android.content.Intent
import android.view.View
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.os.bundleOf
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import androidx.lifecycle.lifecycleScope
import app.harvester.companion.HomeActivity
import app.harvester.companion.ThemePrefs
import app.harvester.companion.UHApp
import app.harvester.companion.UHLog
import app.harvester.companion.browser.BrowserFragment
import app.harvester.companion.browser.BrowserViewModel
import app.harvester.companion.browser.tabs.TabMetaStore
import app.harvester.companion.home.HomeFragment
import app.harvester.companion.safemode.SafeModeActivity
import app.harvester.companion.startup.StartupSessionState
import app.harvester.companion.utils.CrashChecker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import mozilla.components.concept.engine.EngineSession
import java.util.concurrent.atomic.AtomicLong

// --- Section: UhRoute & UhAppRouter ---

/**
 * Pure Kotlin/Compose route hierarchy replacing legacy XML navigation and NavHostFragment.
 */
sealed interface UhRoute {
    data object Home : UhRoute
    data class Browser(
        val initialUrl: String? = null,
        val navigationToken: Long = 0L,
        val deferRevealUntilFirstPaint: Boolean = false,
        val targetTabId: String? = null,
    ) : UhRoute
    data object Downloads : UhRoute
    data object DownloadSettings : UhRoute
    data object History : UhRoute
    data object Bookmarks : UhRoute
}

/**
 * Stable pure-Kotlin View IDs inside Android's valid dynamic ID space (1..0x00FFFFFF),
 * replacing legacy res/values/styles.xml `<item type="id"/>` declarations.
 */
object UhHostViewIds {
    const val PERSISTENT_HOME_CONTAINER: Int = 0x00F01001
    const val PERSISTENT_BROWSER_CONTAINER: Int = 0x00F01002
}

/**
 * Single-source-of-truth Compose navigation router for [HomeActivity].
 * Owns an explicit typed back stack with zero hidden FragmentManager back-stack callbacks.
 */
class UhAppRouter {
    private val tokenCounter = AtomicLong(1L)
    private val _backStack = MutableStateFlow<List<UhRoute>>(listOf(UhRoute.Home))
    val backStack: StateFlow<List<UhRoute>> = _backStack.asStateFlow()

    val currentRoute: UhRoute
        get() = _backStack.value.lastOrNull() ?: UhRoute.Home

    fun navigateToHome() {
        _backStack.value = listOf(UhRoute.Home)
    }

    fun navigateToBrowser(
        url: String? = null,
        deferRevealUntilFirstPaint: Boolean = false,
        targetTabId: String? = null,
    ) {
        val next = UhRoute.Browser(
            initialUrl = url,
            navigationToken = tokenCounter.getAndIncrement(),
            deferRevealUntilFirstPaint = deferRevealUntilFirstPaint,
            targetTabId = targetTabId,
        )
        _backStack.value = listOf(UhRoute.Home, next)
    }

    fun openLibrary(route: UhRoute) {
        if (route is UhRoute.Home) {
            navigateToHome()
            return
        }
        if (route is UhRoute.Browser) {
            navigateToBrowser(
                url = route.initialUrl,
                deferRevealUntilFirstPaint = route.deferRevealUntilFirstPaint,
                targetTabId = route.targetTabId,
            )
            return
        }
        val stack = _backStack.value
        if (stack.lastOrNull()?.let { it::class == route::class } == true) return
        val deduplicated = stack.filterNot { it::class == route::class }
        _backStack.value = deduplicated + route
    }

    fun popBack(): Boolean {
        val stack = _backStack.value
        if (stack.size <= 1) return false
        _backStack.value = stack.dropLast(1)
        return true
    }
}

// --- Section: HomeActivityNavHelper ---

/**
 * Coordinates the persistent zero-teardown [HomeFragment] and [BrowserFragment] layers
 * alongside Compose Library routes so Web <-> Home switches happen atomically with
 * zero black-surface flash or SurfaceView teardown.
 */
internal class HomeActivityNavHelper(
    private val activity: AppCompatActivity,
    private val router: UhAppRouter,
    private val browserViewModel: BrowserViewModel,
    private val onSnapshotChanged: (route: UhRoute, isBrowserVisible: Boolean) -> Unit,
) {
    private var registered = false
    private var lastConsumedNavigationToken: Long = -1L
    private var pendingHideBrowserRunnable: Runnable? = null
    private var pendingHideHostView: View? = null

    private var firstPaintWaitJob: Job? = null
    private var firstPaintFailsafeJob: Job? = null
    private var firstPaintHoldToken: Long = 0L
    private var observedFcpSession: EngineSession? = null
    private var observedFcpObserver: EngineSession.Observer? = null

    private fun cancelPendingBrowserHide() {
        val r = pendingHideBrowserRunnable
        val host = pendingHideHostView
        if (r != null && host != null) {
            host.removeCallbacks(r)
        }
        pendingHideBrowserRunnable = null
        pendingHideHostView = null
    }

    private fun detachFcpObserver() {
        val session = observedFcpSession
        val observer = observedFcpObserver
        if (session != null && observer != null) {
            runCatching { session.unregister(observer) }
        }
        observedFcpSession = null
        observedFcpObserver = null
    }

    private fun cancelFirstPaintHold(resetFlag: Boolean = true) {
        firstPaintHoldToken++
        firstPaintWaitJob?.cancel()
        firstPaintWaitJob = null
        firstPaintFailsafeJob?.cancel()
        firstPaintFailsafeJob = null
        detachFcpObserver()
        if (resetFlag && browserViewModel.isHoldingHomeForFirstPaint.value) {
            browserViewModel.setHoldingHomeForFirstPaint(false)
        }
    }

    private val fragmentVisibilityCallbacks = object : FragmentManager.FragmentLifecycleCallbacks() {
        override fun onFragmentStarted(fm: FragmentManager, f: Fragment) {
            if (f is BrowserFragment || f is HomeFragment) syncSnapshot()
        }

        override fun onFragmentResumed(fm: FragmentManager, f: Fragment) {
            if (f is BrowserFragment || f is HomeFragment) syncSnapshot()
        }

        override fun onFragmentStopped(fm: FragmentManager, f: Fragment) {
            if (f is BrowserFragment || f is HomeFragment) syncSnapshot()
        }

        override fun onFragmentDestroyed(fm: FragmentManager, f: Fragment) {
            if (f is BrowserFragment || f is HomeFragment) syncSnapshot()
        }
    }

    fun register() {
        if (!registered) {
            registered = true
            activity.supportFragmentManager.registerFragmentLifecycleCallbacks(fragmentVisibilityCallbacks, false)
        }
    }

    fun unregister() {
        cancelPendingBrowserHide()
        cancelFirstPaintHold()
        if (registered) {
            registered = false
            activity.supportFragmentManager.unregisterFragmentLifecycleCallbacks(fragmentVisibilityCallbacks)
        }
    }

    fun findPersistentBrowserFragment(): BrowserFragment? {
        val fm = activity.supportFragmentManager
        return (fm.findFragmentById(UhHostViewIds.PERSISTENT_BROWSER_CONTAINER) as? BrowserFragment)
            ?: (fm.findFragmentByTag(PERSISTENT_BROWSER_TAG) as? BrowserFragment)
    }

    fun isBrowserFragmentAttachedAndVisible(): Boolean {
        val frag = findPersistentBrowserFragment() ?: return false
        return frag.isHostLayerVisible()
    }

    fun ensurePersistentHomeCreated() {
        if (activity.isFinishing || activity.isDestroyed) return
        val container = activity.findViewById<View>(UhHostViewIds.PERSISTENT_HOME_CONTAINER) ?: return
        val fm = activity.supportFragmentManager
        if (fm.isStateSaved) return
        val existing = fm.findFragmentById(UhHostViewIds.PERSISTENT_HOME_CONTAINER)
            ?: fm.findFragmentByTag(PERSISTENT_HOME_TAG)
        if (existing == null) {
            runCatching {
                fm.beginTransaction()
                    .replace(UhHostViewIds.PERSISTENT_HOME_CONTAINER, HomeFragment(), PERSISTENT_HOME_TAG)
                    .commitNowAllowingStateLoss()
            }.onFailure { e ->
                UHLog.throwable("ui_error", "Failed to mount persistent HomeFragment", e)
            }
        }
        val current = router.currentRoute
        if (current is UhRoute.Home || browserViewModel.isHoldingHomeForFirstPaint.value) {
            container.visibility = View.VISIBLE
        }
    }

    fun prewarmHiddenBrowserIfNeeded() {
        if (activity.isFinishing || activity.isDestroyed) return
        if (router.currentRoute !is UhRoute.Home) return
        if (findPersistentBrowserFragment() != null) return
        val app = activity.application as? UHApp ?: return
        if (!app.isCoreInitialized()) return
        val browserContainer = activity.findViewById<View>(UhHostViewIds.PERSISTENT_BROWSER_CONTAINER) ?: return
        val fm = activity.supportFragmentManager
        if (fm.isStateSaved) return
        runCatching {
            val prewarmed = BrowserFragment().apply {
                arguments = bundleOf(
                    "url" to null,
                    BrowserFragment.KEY_START_VISIBLE to false,
                )
            }
            browserContainer.visibility = View.INVISIBLE
            fm.beginTransaction()
                .replace(UhHostViewIds.PERSISTENT_BROWSER_CONTAINER, prewarmed, PERSISTENT_BROWSER_TAG)
                .commitNowAllowingStateLoss()
        }.onFailure { e ->
            UHLog.w("perf", "Hidden BrowserFragment prewarm skipped: ${e.message}")
        }
    }

    private fun ensurePersistentBrowserCreated(initialUrl: String?): BrowserFragment? {
        if (activity.isFinishing || activity.isDestroyed) return null
        activity.findViewById<View>(UhHostViewIds.PERSISTENT_BROWSER_CONTAINER) ?: return null
        val fm = activity.supportFragmentManager
        val existing = findPersistentBrowserFragment()
        if (existing != null) return existing
        if (fm.isStateSaved) return null
        return runCatching {
            val created = BrowserFragment().apply {
                arguments = bundleOf(
                    "url" to initialUrl,
                    BrowserFragment.KEY_START_VISIBLE to true,
                )
            }
            fm.beginTransaction()
                .replace(UhHostViewIds.PERSISTENT_BROWSER_CONTAINER, created, PERSISTENT_BROWSER_TAG)
                .commitNowAllowingStateLoss()
            created
        }.onFailure { e ->
            UHLog.throwable("ui_error", "Failed to mount persistent BrowserFragment", e)
        }.getOrNull()
    }

    /**
     * Frame-synchronizes visibility across the persistent host layers:
     * 1. `persistent_browser_container` (bottom, hardware SurfaceView)
     * 2. `persistent_home_container` (middle, warm opaque Compose Home)
     * 3. Compose Library routes rendered above both when active.
     *
     * On fresh-tab searches from Home (`deferRevealUntilFirstPaint = true`), keeps Home
     * visible while GeckoView warms and paints Frame 1 behind it, eliminating black screens.
     */
    fun syncPersistentHostLayers(route: UhRoute) {
        val homeContainer = activity.findViewById<View>(UhHostViewIds.PERSISTENT_HOME_CONTAINER)
        val browserContainer = activity.findViewById<View>(UhHostViewIds.PERSISTENT_BROWSER_CONTAINER)

        when (route) {
            is UhRoute.Home -> {
                cancelPendingBrowserHide()
                cancelFirstPaintHold()
                ensurePersistentHomeCreated()
                homeContainer?.setBackgroundColor(ThemePrefs.resolveBackgroundColorInt(activity))
                homeContainer?.visibility = View.VISIBLE
                browserViewModel.setHomeLayerActive(true)
                onSnapshotChanged(route, false)

                val hideBrowserNow = Runnable {
                    pendingHideBrowserRunnable = null
                    pendingHideHostView = null
                    if (activity.isFinishing || activity.isDestroyed) return@Runnable
                    if (router.currentRoute is UhRoute.Browser) return@Runnable
                    findPersistentBrowserFragment()?.setHostVisible(false)
                    browserContainer?.visibility = View.INVISIBLE
                }

                if (homeContainer != null && homeContainer.isAttachedToWindow && browserContainer?.visibility == View.VISIBLE) {
                    val afterCommit = Runnable {
                        if (pendingHideBrowserRunnable == null) return@Runnable
                        pendingHideBrowserRunnable = hideBrowserNow
                        homeContainer.post(hideBrowserNow)
                    }
                    pendingHideHostView = homeContainer
                    pendingHideBrowserRunnable = afterCommit
                    homeContainer.postOnAnimation(afterCommit)
                } else {
                    hideBrowserNow.run()
                }
            }

            is UhRoute.Browser -> {
                cancelPendingBrowserHide()
                val existedBefore = findPersistentBrowserFragment() != null
                val browser = ensurePersistentBrowserCreated(initialUrl = route.initialUrl)
                val cleanUrl = route.initialUrl?.trim().orEmpty()
                val isNewNavigation = route.navigationToken != lastConsumedNavigationToken
                if (isNewNavigation) {
                    lastConsumedNavigationToken = route.navigationToken
                    if (cleanUrl.isNotBlank() && existedBefore) {
                        browser?.loadExternalNavigationUrl(cleanUrl)
                    }
                }

                browserContainer?.visibility = View.VISIBLE
                browser?.setHostVisible(true)

                val shouldDeferReveal = isNewNavigation &&
                    route.deferRevealUntilFirstPaint &&
                    homeContainer != null &&
                    homeContainer.visibility == View.VISIBLE

                if (shouldDeferReveal) {
                    startHomeHoldUntilFirstPaint(
                        route = route,
                        homeContainer = homeContainer,
                        browser = browser,
                    )
                } else if (!browserViewModel.isHoldingHomeForFirstPaint.value) {
                    cancelFirstPaintHold()
                    homeContainer?.visibility = View.INVISIBLE
                    browserViewModel.setHomeLayerActive(false)
                    onSnapshotChanged(route, browser != null)
                }
            }

            is UhRoute.Downloads,
            is UhRoute.DownloadSettings,
            is UhRoute.History,
            is UhRoute.Bookmarks,
            -> {
                cancelPendingBrowserHide()
                cancelFirstPaintHold()
                browserViewModel.setHomeLayerActive(false)
                findPersistentBrowserFragment()?.setHostVisible(false)
                browserContainer?.visibility = View.INVISIBLE
                homeContainer?.visibility = View.INVISIBLE
                onSnapshotChanged(route, false)
            }
        }
    }

    private fun startHomeHoldUntilFirstPaint(
        route: UhRoute.Browser,
        homeContainer: View,
        browser: BrowserFragment?,
    ) {
        cancelFirstPaintHold(resetFlag = false)
        val holdToken = ++firstPaintHoldToken
        browserViewModel.setHoldingHomeForFirstPaint(true)
        browserViewModel.setHomeLayerActive(true)
        homeContainer.visibility = View.VISIBLE
        onSnapshotChanged(route, false)

        val revealBrowserNow = {
            if (holdToken == firstPaintHoldToken) {
                if (!activity.isFinishing && !activity.isDestroyed && router.currentRoute is UhRoute.Browser) {
                    cancelFirstPaintHold(resetFlag = true)
                    homeContainer.visibility = View.INVISIBLE
                    browserViewModel.setHomeLayerActive(false)
                    onSnapshotChanged(router.currentRoute, browser != null)
                } else {
                    cancelFirstPaintHold(resetFlag = true)
                }
            }
        }

        val app = activity.application as? UHApp
        if (app == null || !app.isCoreInitialized()) {
            revealBrowserNow()
            return
        }
        val store = app.components.store
        val watchedTabId = route.targetTabId ?: store.state.selectedTabId

        val revealAfterTwoFrames = {
            if (holdToken == firstPaintHoldToken) {
                if (!activity.isFinishing && !activity.isDestroyed && router.currentRoute is UhRoute.Browser) {
                    homeContainer.postOnAnimation {
                        if (holdToken != firstPaintHoldToken) return@postOnAnimation
                        homeContainer.postOnAnimation {
                            if (holdToken != firstPaintHoldToken) return@postOnAnimation
                            revealBrowserNow()
                        }
                    }
                } else {
                    cancelFirstPaintHold(resetFlag = true)
                }
            }
        }

        // Failsafe ensures slow or stalled pages never remain hidden behind Home indefinitely.
        firstPaintFailsafeJob = activity.lifecycleScope.launch(Dispatchers.Main) {
            delay(FIRST_PAINT_HOLD_MAX_MS)
            revealBrowserNow()
        }

        firstPaintWaitJob = activity.lifecycleScope.launch(Dispatchers.Main) {
            var revealed = false
            store.stateFlow.collect { state ->
                if (revealed) return@collect
                if (router.currentRoute !is UhRoute.Browser) {
                    cancelFirstPaintHold()
                    return@collect
                }
                val tab = (if (!watchedTabId.isNullOrBlank()) {
                    state.tabs.firstOrNull { it.id == watchedTabId }
                } else {
                    null
                }) ?: state.tabs.firstOrNull { it.id == state.selectedTabId }
                    ?: return@collect

                val session = tab.engineState.engineSession
                if (session != null && session !== observedFcpSession) {
                    detachFcpObserver()
                    val observer = object : EngineSession.Observer {
                        override fun onFirstContentfulPaint() {
                            activity.runOnUiThread {
                                if (!revealed) {
                                    revealed = true
                                    // Wait 2 VSync frames so WebRender swaps the painted buffer cleanly before Home hides.
                                    revealAfterTwoFrames()
                                }
                            }
                        }
                    }
                    runCatching { session.register(observer) }
                    observedFcpSession = session
                    observedFcpObserver = observer
                }

                val url = tab.content.url
                val hasRealUrl = url.isNotBlank() && !url.equals("about:blank", ignoreCase = true)
                val loadCompletedFallback = hasRealUrl && !tab.content.loading && tab.content.progress >= 95
                if (loadCompletedFallback && !revealed) {
                    revealed = true
                    revealAfterTwoFrames()
                }
            }
        }
    }

    fun syncSnapshot() {
        val current = router.currentRoute
        val visible = current is UhRoute.Browser &&
            !browserViewModel.isHoldingHomeForFirstPaint.value &&
            isBrowserFragmentAttachedAndVisible()
        onSnapshotChanged(current, visible)
    }

    companion object {
        const val PERSISTENT_HOME_TAG = "uh_persistent_home"
        const val PERSISTENT_BROWSER_TAG = "uh_persistent_browser"
        private const val FIRST_PAINT_HOLD_MAX_MS = 2_400L
    }
}

// --- Section: HomeBackNavigator ---

/**
 * Single deterministic back-navigation owner across overlays, Library screens,
 * active web page history, child tabs, and Home. Because NavHostFragment is removed,
 * no hidden childFragmentManager callback can preempt this dispatcher.
 */
internal class HomeBackNavigator(
    private val activity: HomeActivity,
    private val browserViewModel: BrowserViewModel,
    private val router: UhAppRouter,
    private val persistentBrowserProvider: () -> BrowserFragment?,
) {
    fun register() {
        activity.onBackPressedDispatcher.addCallback(activity, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (browserViewModel.isEditing.value) {
                    browserViewModel.exitEditMode()
                    return
                }
                if (browserViewModel.wasEditModeRecentlyDismissed()) {
                    return
                }
                if (browserViewModel.isImmersiveFullscreen.value) {
                    browserViewModel.setImmersiveFullscreen(false)
                    return
                }
                if (browserViewModel.showFindInPage.value) {
                    browserViewModel.closeFindInPage()
                    return
                }
                if (browserViewModel.showZoomBar.value) {
                    browserViewModel.closeZoomBar()
                    return
                }

                when (router.currentRoute) {
                    is UhRoute.Browser -> {
                        val activeBrowser = persistentBrowserProvider()?.takeIf { it.isHostLayerVisible() }
                        if (activeBrowser != null && activeBrowser.onBackPressed()) {
                            return
                        }
                        // No web history or parent tab remains: close unpinned tabs automatically before returning to Home.
                        val app = activity.application as? UHApp
                        if (app != null && app.isCoreInitialized()) {
                            val store = app.components.store
                            val selected = store.state.tabs.firstOrNull { it.id == store.state.selectedTabId }
                            if (selected != null && (selected.content.private || !TabMetaStore.isPinned(selected.id))) {
                                app.components.useCases.tabsUseCases.removeTab(selected.id)
                            }
                        }
                        router.navigateToHome()
                        return
                    }

                    is UhRoute.Downloads,
                    is UhRoute.DownloadSettings,
                    is UhRoute.History,
                    is UhRoute.Bookmarks,
                    -> {
                        if (!router.popBack()) {
                            router.navigateToHome()
                        }
                        return
                    }

                    is UhRoute.Home -> {
                        isEnabled = false
                        activity.onBackPressedDispatcher.onBackPressed()
                        isEnabled = true
                    }
                }
            }
        })
    }
}

// --- Section: HomeStartupController ---

/**
 * Coordinates safe-mode launch routing, direct-intent classification, and cold-only splash policy.
 */
internal object HomeStartupController {

    fun shouldRedirectToSafeMode(activity: HomeActivity): Boolean {
        val app = activity.application as? UHApp
        if (app != null && app.safeModeEvaluated) {
            return app.safeModeTriggeredOnLaunch
        }
        return CrashChecker.shouldEnterSafeModeOnLaunch(activity)
    }

    fun redirectToSafeMode(activity: HomeActivity) {
        activity.startActivity(
            Intent(activity, SafeModeActivity::class.java).apply {
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TASK or
                        Intent.FLAG_ACTIVITY_NO_ANIMATION
                )
            }
        )
        activity.finish()
    }

    fun hasDirectActionIntent(intent: Intent?): Boolean {
        if (intent == null) return false
        if (!intent.getStringExtra(HomeActivity.EXTRA_SELECT_TAB_ID).isNullOrBlank()) return true
        val url = intent.data?.toString()?.trim() ?: return false
        return url.startsWith("http://", ignoreCase = true) ||
            url.startsWith("https://", ignoreCase = true)
    }

    fun shouldShowColdSplash(app: UHApp?, intent: Intent?): Boolean {
        if (!StartupSessionState.shouldShowColdSplash()) return false
        if (app?.isCoreInitialized() == true) {
            StartupSessionState.markColdSplashShown()
            return false
        }
        if (hasDirectActionIntent(intent)) {
            StartupSessionState.markColdSplashShown()
            return false
        }
        return true
    }
}

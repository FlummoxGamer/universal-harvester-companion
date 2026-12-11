package app.harvester.companion.home.host

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.os.bundleOf
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import androidx.navigation.NavController
import androidx.navigation.fragment.NavHostFragment
import app.harvester.companion.HomeActivity
import app.harvester.companion.R
import app.harvester.companion.UHApp
import app.harvester.companion.UHLog
import app.harvester.companion.browser.BrowserFragment
import app.harvester.companion.browser.BrowserViewModel
import app.harvester.companion.home.HomeFragment
import app.harvester.companion.safemode.SafeModeActivity
import app.harvester.companion.startup.StartupSessionState
import app.harvester.companion.utils.CrashChecker

// --- Section: HostRouteAnchorFragment ---

/**
 * Lightweight zero-UI route anchor used by [nav_graph.xml] for `homeFragment` and
 * `browserFragment` destinations so the real [HomeFragment] and [BrowserFragment]
 * remain persistently mounted in dedicated sibling containers with zero teardown.
 */
class HostRouteAnchorFragment : Fragment() {
    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View = View(requireContext()).apply {
        layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        )
        isClickable = false
        isFocusable = false
    }
}

// --- Section: HomeActivityNavHelper ---

/**
 * Coordinates the persistent zero-teardown [HomeFragment] and [BrowserFragment] layers
 * alongside the overlay [NavHostFragment] for Library destinations so Web <-> Home
 * switches happen atomically in a single frame with zero flash or SurfaceView teardown.
 */
internal class HomeActivityNavHelper(
    private val activity: AppCompatActivity,
    private val browserViewModel: BrowserViewModel,
    private val onSnapshotChanged: (trackedDestId: Int?, isBrowserVisible: Boolean) -> Unit,
) {
    private var attachedNavController: NavController? = null
    private var registered = false
    private var lastConsumedBrowserEntryId: String? = null
    private var pendingHideBrowserRunnable: Runnable? = null
    private var pendingHideHostView: View? = null

    private fun cancelPendingBrowserHide() {
        val r = pendingHideBrowserRunnable
        val host = pendingHideHostView
        if (r != null && host != null) {
            host.removeCallbacks(r)
        }
        pendingHideBrowserRunnable = null
        pendingHideHostView = null
    }

    private val navDestinationListener =
        NavController.OnDestinationChangedListener { controller, destination, arguments ->
            if (controller !== attachedNavController) {
                attachedNavController = controller
            }
            controller.enableOnBackPressed(false)
            val entryId = controller.currentBackStackEntry?.id
            val argUrl = arguments?.getString("url")
            syncPersistentHostLayers(
                destId = destination.id,
                browserArgUrl = argUrl,
                entryId = entryId,
            )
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
        attachedNavController?.removeOnDestinationChangedListener(navDestinationListener)
        attachedNavController = null
        if (registered) {
            registered = false
            activity.supportFragmentManager.unregisterFragmentLifecycleCallbacks(fragmentVisibilityCallbacks)
        }
    }

    fun findPersistentBrowserFragment(): BrowserFragment? {
        val fm = activity.supportFragmentManager
        return (fm.findFragmentById(R.id.persistent_browser_container) as? BrowserFragment)
            ?: (fm.findFragmentByTag(PERSISTENT_BROWSER_TAG) as? BrowserFragment)
    }

    fun isBrowserFragmentAttachedAndVisible(): Boolean {
        val frag = findPersistentBrowserFragment() ?: return false
        return frag.isHostLayerVisible()
    }

    fun ensurePersistentHomeCreated() {
        if (activity.isFinishing || activity.isDestroyed) return
        val container = activity.findViewById<View>(R.id.persistent_home_container) ?: return
        val fm = activity.supportFragmentManager
        if (fm.isStateSaved) return
        val existing = fm.findFragmentById(R.id.persistent_home_container)
            ?: fm.findFragmentByTag(PERSISTENT_HOME_TAG)
        if (existing == null) {
            runCatching {
                fm.beginTransaction()
                    .replace(R.id.persistent_home_container, HomeFragment(), PERSISTENT_HOME_TAG)
                    .commitNowAllowingStateLoss()
            }.onFailure { e ->
                UHLog.throwable("ui_error", "Failed to mount persistent HomeFragment", e)
            }
        }
        val destId = attachedNavController?.currentDestination?.id
        if (destId == null || destId == R.id.homeFragment) {
            container.visibility = View.VISIBLE
        }
    }

    private fun ensurePersistentBrowserCreated(initialUrl: String?): BrowserFragment? {
        if (activity.isFinishing || activity.isDestroyed) return null
        activity.findViewById<View>(R.id.persistent_browser_container) ?: return null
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
                .replace(R.id.persistent_browser_container, created, PERSISTENT_BROWSER_TAG)
                .commitNowAllowingStateLoss()
            created
        }.onFailure { e ->
            UHLog.throwable("ui_error", "Failed to mount persistent BrowserFragment", e)
        }.getOrNull()
    }

    /**
     * Frame-synchronizes visibility across the 3 stacked host layers:
     * 1. `persistent_browser_container` (bottom, hardware SurfaceView)
     * 2. `persistent_home_container` (middle, warm opaque Compose Home)
     * 3. `nav_host_fragment` (top, GONE on Home/Browser, VISIBLE on Library destinations)
     *
     * On Web -> Home, reveals opaque Home first and defers SurfaceView hide by 1 VSYNC
     * commit so SurfaceFlinger never tears down the hardware surface before Home draws.
     */
    fun syncPersistentHostLayers(
        destId: Int?,
        browserArgUrl: String? = null,
        entryId: String? = null,
    ) {
        val homeContainer = activity.findViewById<View>(R.id.persistent_home_container)
        val browserContainer = activity.findViewById<View>(R.id.persistent_browser_container)
        val navContainer = activity.findViewById<View>(R.id.nav_host_fragment)

        val effectiveDest = destId ?: R.id.homeFragment
        when (effectiveDest) {
            R.id.homeFragment -> {
                cancelPendingBrowserHide()
                ensurePersistentHomeCreated()
                homeContainer?.setBackgroundColor(app.harvester.companion.ThemePrefs.resolveBackgroundColorInt(activity))
                homeContainer?.visibility = View.VISIBLE
                navContainer?.visibility = View.GONE
                browserViewModel.setHomeLayerActive(true)
                onSnapshotChanged(R.id.homeFragment, false)

                val hideBrowserNow = Runnable {
                    pendingHideBrowserRunnable = null
                    pendingHideHostView = null
                    if (activity.isFinishing || activity.isDestroyed) return@Runnable
                    if (attachedNavController?.currentDestination?.id == R.id.browserFragment) return@Runnable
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

            R.id.browserFragment -> {
                cancelPendingBrowserHide()
                val existedBefore = findPersistentBrowserFragment() != null
                val browser = ensurePersistentBrowserCreated(initialUrl = browserArgUrl)
                val cleanUrl = browserArgUrl?.trim().orEmpty()
                if (cleanUrl.isNotBlank() && entryId != null && entryId != lastConsumedBrowserEntryId) {
                    lastConsumedBrowserEntryId = entryId
                    if (existedBefore) {
                        browser?.loadExternalNavigationUrl(cleanUrl)
                    }
                }
                browserContainer?.visibility = View.VISIBLE
                browser?.setHostVisible(true)
                homeContainer?.visibility = View.INVISIBLE
                navContainer?.visibility = View.GONE
                browserViewModel.setHomeLayerActive(false)
                onSnapshotChanged(R.id.browserFragment, browser != null)
            }

            else -> {
                cancelPendingBrowserHide()
                navContainer?.visibility = View.VISIBLE
                browserViewModel.setHomeLayerActive(false)
                findPersistentBrowserFragment()?.setHostVisible(false)
                browserContainer?.visibility = View.INVISIBLE
                homeContainer?.visibility = View.INVISIBLE
                onSnapshotChanged(effectiveDest, false)
            }
        }
    }

    fun syncSnapshot(controller: NavController? = attachedNavController) {
        val destId = controller?.currentDestination?.id
        val visible = if (destId != null) {
            destId == R.id.browserFragment && isBrowserFragmentAttachedAndVisible()
        } else {
            isBrowserFragmentAttachedAndVisible()
        }
        onSnapshotChanged(destId, visible)
    }

    fun attachNavController(controller: NavController) {
        if (attachedNavController !== controller) {
            attachedNavController?.removeOnDestinationChangedListener(navDestinationListener)
            controller.addOnDestinationChangedListener(navDestinationListener)
            attachedNavController = controller
        }
        // Keep NavHostFragment's LIFO back callback disabled so HomeBackNavigator
        // deterministically owns overlays -> webpage history -> child tab -> Home.
        controller.enableOnBackPressed(false)
        val entry = controller.currentBackStackEntry
        syncPersistentHostLayers(
            destId = controller.currentDestination?.id,
            browserArgUrl = entry?.arguments?.getString("url"),
            entryId = entry?.id,
        )
    }

    fun resolveNavController(): NavController? {
        val fm = activity.supportFragmentManager
        return attachedNavController
            ?: (fm.findFragmentById(R.id.nav_host_fragment) as? NavHostFragment)?.navController
            ?: (fm.findFragmentByTag(NAV_HOST_TAG) as? NavHostFragment)?.navController
    }

    fun ensureNavHostCreated(): NavController? {
        return try {
            val fm = activity.supportFragmentManager
            val existing = (fm.findFragmentById(R.id.nav_host_fragment) as? NavHostFragment)
                ?: (fm.findFragmentByTag(NAV_HOST_TAG) as? NavHostFragment)
            val host = existing ?: NavHostFragment.create(R.navigation.nav_graph).also { created ->
                fm.beginTransaction()
                    .replace(R.id.nav_host_fragment, created, NAV_HOST_TAG)
                    .setPrimaryNavigationFragment(created)
                    .commitNowAllowingStateLoss()
            }
            val navCtrl = host.navController
            navCtrl.enableOnBackPressed(false)
            attachNavController(navCtrl)
            navCtrl
        } catch (e: Exception) {
            UHLog.throwable("ui_error", "Failed to initialize NavHostFragment/NavController", e)
            null
        }
    }

    companion object {
        const val NAV_HOST_TAG = "uh_nav_host"
        const val PERSISTENT_HOME_TAG = "uh_persistent_home"
        const val PERSISTENT_BROWSER_TAG = "uh_persistent_browser"
    }
}

// --- Section: HomeBackNavigator ---

/**
 * Registers deterministic back-navigation precedence across overlays, active web page history, and destinations.
 */
internal class HomeBackNavigator(
    private val activity: HomeActivity,
    private val browserViewModel: BrowserViewModel,
    private val navControllerProvider: () -> NavController?,
    private val persistentBrowserProvider: () -> BrowserFragment?,
) {
    fun register() {
        activity.onBackPressedDispatcher.addCallback(activity, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val controller = navControllerProvider()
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
                val isOnBrowser = controller?.currentDestination?.id == R.id.browserFragment
                val activeBrowser = if (isOnBrowser) {
                    persistentBrowserProvider()?.takeIf { it.isHostLayerVisible() }
                } else {
                    null
                }
                if (activeBrowser != null) {
                    if (activeBrowser.onBackPressed()) return
                    if (controller != null && controller.currentDestination?.id != R.id.homeFragment) {
                        if (!controller.popBackStack(R.id.homeFragment, false)) {
                            runCatching { controller.navigate(R.id.homeFragment) }
                        }
                        return
                    }
                }
                if (controller != null && controller.currentDestination?.id != null &&
                    controller.currentDestination?.id != R.id.homeFragment
                ) {
                    if (controller.popBackStack()) return
                    runCatching { controller.navigate(R.id.homeFragment) }
                    return
                }
                isEnabled = false
                activity.onBackPressedDispatcher.onBackPressed()
                isEnabled = true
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

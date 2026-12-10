package app.harvester.companion.home.host

import android.content.Intent
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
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
import app.harvester.companion.safemode.SafeModeActivity
import app.harvester.companion.startup.StartupSessionState
import app.harvester.companion.utils.CrashChecker

// --- Section: HomeActivityNavHelper ---

/**
 * Isolates NavHostFragment lifecycle attachment, destination snapshots,
 * and BrowserFragment visibility checks away from HomeActivity.
 */
internal class HomeActivityNavHelper(
    private val activity: AppCompatActivity,
    private val onSnapshotChanged: (trackedDestId: Int?, isBrowserVisible: Boolean) -> Unit,
) {
    private var attachedNavController: NavController? = null
    private var registered = false

    private val navDestinationListener =
        NavController.OnDestinationChangedListener { controller, destination, _ ->
            if (destination.id != R.id.browserFragment) {
                hideExitingBrowserSurface()
            }
            val visible = destination.id == R.id.browserFragment && isBrowserFragmentAttachedAndVisible()
            onSnapshotChanged(destination.id, visible)
            if (controller !== attachedNavController) {
                attachedNavController = controller
            }
        }

    private fun hideExitingBrowserSurface() {
        val fm = activity.supportFragmentManager
        val navHost = fm.findFragmentById(R.id.nav_host_fragment)
            ?: fm.findFragmentByTag(NAV_HOST_TAG)
            ?: return
        navHost.childFragmentManager.fragments.forEach { frag ->
            if (frag is BrowserFragment && frag.isAdded) {
                frag.prepareForExitTransition()
            }
        }
    }

    private val fragmentVisibilityCallbacks = object : FragmentManager.FragmentLifecycleCallbacks() {
        override fun onFragmentStarted(fm: FragmentManager, f: Fragment) = syncSnapshot()
        override fun onFragmentResumed(fm: FragmentManager, f: Fragment) = syncSnapshot()
        override fun onFragmentStopped(fm: FragmentManager, f: Fragment) = syncSnapshot()
        override fun onFragmentDestroyed(fm: FragmentManager, f: Fragment) = syncSnapshot()
    }

    fun register() {
        if (!registered) {
            registered = true
            activity.supportFragmentManager.registerFragmentLifecycleCallbacks(fragmentVisibilityCallbacks, true)
        }
    }

    fun unregister() {
        attachedNavController?.removeOnDestinationChangedListener(navDestinationListener)
        attachedNavController = null
        if (registered) {
            registered = false
            activity.supportFragmentManager.unregisterFragmentLifecycleCallbacks(fragmentVisibilityCallbacks)
        }
    }

    fun isBrowserFragmentAttachedAndVisible(): Boolean {
        val fm = activity.supportFragmentManager
        val navHost = fm.findFragmentById(R.id.nav_host_fragment)
            ?: fm.findFragmentByTag(NAV_HOST_TAG)
            ?: return false
        return navHost.childFragmentManager.fragments.any { frag ->
            frag is BrowserFragment && frag.isAdded && !frag.isHidden && !frag.isRemoving && frag.isResumed
        }
    }

    fun syncSnapshot(controller: NavController? = attachedNavController) {
        val destId = controller?.currentDestination?.id
        val visible = if (destId != null) {
            destId == R.id.browserFragment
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
        syncSnapshot(controller)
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
            attachNavController(navCtrl)
            navCtrl
        } catch (e: Exception) {
            UHLog.throwable("ui_error", "Failed to initialize NavHostFragment/NavController", e)
            null
        }
    }

    companion object {
        const val NAV_HOST_TAG = "uh_nav_host"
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
                val navHost = activity.supportFragmentManager.findFragmentById(R.id.nav_host_fragment)
                    ?: activity.supportFragmentManager.findFragmentByTag("uh_nav_host")
                val activeBrowser = navHost?.childFragmentManager?.fragments
                    ?.firstOrNull { it is BrowserFragment && it.isAdded && !it.isHidden } as? BrowserFragment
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

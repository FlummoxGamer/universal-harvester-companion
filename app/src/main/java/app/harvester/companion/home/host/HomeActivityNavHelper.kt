package app.harvester.companion.home.host

import androidx.appcompat.app.AppCompatActivity
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import androidx.navigation.NavController
import androidx.navigation.fragment.NavHostFragment
import app.harvester.companion.R
import app.harvester.companion.UHLog
import app.harvester.companion.browser.BrowserFragment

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
            val visible = destination.id == R.id.browserFragment && isBrowserFragmentAttachedAndVisible()
            onSnapshotChanged(destination.id, visible)
            if (controller !== attachedNavController) {
                attachedNavController = controller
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

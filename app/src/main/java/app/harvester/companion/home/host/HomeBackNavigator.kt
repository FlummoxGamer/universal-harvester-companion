package app.harvester.companion.home.host

import androidx.activity.OnBackPressedCallback
import androidx.navigation.NavController
import app.harvester.companion.HomeActivity
import app.harvester.companion.R
import app.harvester.companion.browser.BrowserFragment
import app.harvester.companion.browser.BrowserViewModel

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

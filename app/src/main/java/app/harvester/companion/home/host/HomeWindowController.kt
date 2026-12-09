package app.harvester.companion.home.host

import android.view.WindowManager
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.LifecycleCoroutineScope
import app.harvester.companion.HomeActivity
import app.harvester.companion.SettingsPrefs
import app.harvester.companion.UHApp
import app.harvester.companion.UHLog
import app.harvester.companion.browser.BrowserViewModel
import app.harvester.companion.browser.reader.ReaderModeManager
import app.harvester.companion.browser.tabs.TabHistoryStore
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import mozilla.components.browser.state.selector.selectedTab

/**
 * Manages system bars immersion, private tab FLAG_SECURE enforcement, and active tab access logging.
 */
internal class HomeWindowController(
    private val activity: HomeActivity,
    private val browserViewModel: BrowserViewModel,
) {
    private var privacyObserverStarted = false

    fun observeImmersiveFullscreen(scope: LifecycleCoroutineScope) {
        scope.launch {
            combine(
                browserViewModel.isImmersiveFullscreen,
                ReaderModeManager.state,
            ) { swipeFs, readerSt ->
                swipeFs || (readerSt.isActive && readerSt.prefs.isFullscreen)
            }
                .distinctUntilChanged()
                .collect { immersive ->
                    applySystemBarsImmersive(immersive)
                }
        }
    }

    fun applyActiveTabSecureFlag(isPrivateTab: Boolean) {
        UHLog.setPrivateModeActive(isPrivateTab)
        val blockScreenshots = SettingsPrefs.getBool(
            activity,
            SettingsPrefs.K_TAB_PRIVATE_SECURE_SCREEN,
            true,
        )
        runCatching {
            if (isPrivateTab && blockScreenshots) {
                activity.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            } else {
                activity.window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
        }
    }

    fun observeActiveTabPrivacyAndAccess(scope: LifecycleCoroutineScope) {
        if (privacyObserverStarted) return
        val store = (activity.application as? UHApp)?.components?.store ?: return
        privacyObserverStarted = true
        scope.launch {
            store.stateFlow
                .map { state ->
                    val tab = state.selectedTab
                    tab?.id to (tab?.content?.private == true)
                }
                .distinctUntilChanged()
                .collect { (tabId, isPrivate) ->
                    applyActiveTabSecureFlag(isPrivate)
                    if (tabId != null && !isPrivate) {
                        TabHistoryStore.recordTabAccess(tabId)
                    }
                }
        }
    }

    private fun applySystemBarsImmersive(immersive: Boolean) {
        runCatching {
            val controller = WindowInsetsControllerCompat(activity.window, activity.window.decorView)
            controller.show(WindowInsetsCompat.Type.statusBars())
            if (immersive) {
                controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                controller.hide(WindowInsetsCompat.Type.navigationBars())
            } else {
                controller.show(WindowInsetsCompat.Type.navigationBars())
            }
        }
    }
}

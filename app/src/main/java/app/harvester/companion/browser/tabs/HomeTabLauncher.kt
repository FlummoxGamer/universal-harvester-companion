package app.harvester.companion.browser.tabs

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.navigation.NavController
import app.harvester.companion.R
import app.harvester.companion.SettingsPrefs
import app.harvester.companion.UHApp
import app.harvester.companion.UHLog
import app.harvester.companion.browser.BrowserViewModel
import mozilla.components.browser.state.selector.selectedTab

/**
 * Centralizes Home-to-Browser navigation so searches, shortcuts, and external links
 * launched from Home ALWAYS open in a new tab instead of overwriting an existing restored tab.
 */
object HomeTabLauncher {

    fun openUrlFromHome(
        context: Context,
        navController: NavController,
        viewModel: BrowserViewModel,
        url: String,
        isPrivate: Boolean? = null,
    ) {
        if (url.isBlank()) return
        viewModel.exitEditMode()
        val app = context.applicationContext as? UHApp ?: return
        if (!app.isCoreInitialized()) {
            app.ensureCoreInitialized(startedActivityCount = 1)
        }
        val components = app.components
        val currentTab = components.store.state.selectedTab
        val effectivePrivate = isPrivate ?: (currentTab?.content?.private == true)

        viewModel.setPendingUrl(url)

        val canReuseBlankTab = currentTab != null &&
            currentTab.content.private == effectivePrivate &&
            (currentTab.content.url.isBlank() || currentTab.content.url == "about:blank")

        if (currentTab != null && canReuseBlankTab) {
            components.useCases.sessionUseCases.loadUrl(url, currentTab.id)
            if (!effectivePrivate) {
                TabHistoryStore.recordTabAccess(currentTab.id)
            }
        } else {
            val anchorId = if (SettingsPrefs.getBool(context, SettingsPrefs.K_TAB_OPEN_NEXT_TO_CURRENT, true)) {
                currentTab?.takeIf { it.content.private == effectivePrivate }?.id
            } else {
                null
            }
            val newTabId = components.useCases.tabsUseCases.addTab(
                url = url,
                selectTab = true,
                private = effectivePrivate,
            )
            if (anchorId != null) {
                TabGroupStore.insertTabAfter(newTabId, anchorId, effectivePrivate)
            }
            if (!effectivePrivate) {
                TabHistoryStore.recordTabAccess(newTabId)
            }
        }

        // Release the pre-warmed idle session shortly after the real tab attaches to the content process.
        Handler(Looper.getMainLooper()).postDelayed({
            components.releaseWarmPreloadSession()
        }, 1_500L)

        try {
            val currentDest = navController.currentDestination?.id
            if (currentDest != R.id.browserFragment) {
                if (currentDest == R.id.homeFragment) {
                    navController.navigate(R.id.action_homeFragment_to_browserFragment)
                } else {
                    navController.navigate(R.id.browserFragment)
                }
            }
        } catch (e: Exception) {
            UHLog.throwable("ui_error", "Failed to navigate from Home to Browser for $url", e)
        }
    }

    fun openContinueItemFromHome(
        context: Context,
        navController: NavController,
        viewModel: BrowserViewModel,
        url: String,
        existingTabId: String? = null,
        isPrivate: Boolean? = null,
    ) {
        if (!existingTabId.isNullOrBlank()) {
            val app = context.applicationContext as? UHApp
            val tabExists = app?.isCoreInitialized() == true &&
                app.components.store.state.tabs.any { it.id == existingTabId && !it.content.private }
            if (tabExists && app != null) {
                viewModel.exitEditMode()
                app.components.useCases.tabsUseCases.selectTab(existingTabId)
                TabHistoryStore.recordTabAccess(existingTabId)
                try {
                    val currentDest = navController.currentDestination?.id
                    if (currentDest != R.id.browserFragment) {
                        if (currentDest == R.id.homeFragment) {
                            navController.navigate(R.id.action_homeFragment_to_browserFragment)
                        } else {
                            navController.navigate(R.id.browserFragment)
                        }
                    }
                } catch (e: Exception) {
                    UHLog.throwable("ui_error", "Failed to resume existing tab $existingTabId", e)
                }
                return
            }
        }
        openUrlFromHome(
            context = context,
            navController = navController,
            viewModel = viewModel,
            url = url,
            isPrivate = isPrivate,
        )
    }
}

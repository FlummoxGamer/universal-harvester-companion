package app.harvester.companion.browser.toolbar

import android.content.Context
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.navigation.NavController
import app.harvester.companion.R
import app.harvester.companion.SettingsPrefs
import app.harvester.companion.UHLog
import app.harvester.companion.browser.BrowserViewModel
import app.harvester.companion.browser.menu.MainMenuDialogFragment
import app.harvester.companion.browser.tabs.ClosedTabRecord
import app.harvester.companion.browser.tabs.HomeTabLauncher
import app.harvester.companion.browser.tabs.PrivateSessionNotificationManager
import app.harvester.companion.browser.tabs.TabGroupStore
import app.harvester.companion.browser.tabs.TabHistoryStore
import app.harvester.companion.browser.tabs.TabMetaStore
import app.harvester.companion.browser.tabs.TabPreviewCache
import app.harvester.companion.browser.tabs.TabsTrayDialogFragment
import app.harvester.companion.components.Components
import app.harvester.companion.search.PrivateSearchHistoryStore
import app.harvester.companion.search.UhSearchViewModel
import app.harvester.companion.settings.trustpanel.TrustPanelFragment
import mozilla.components.browser.state.action.TabListAction
import mozilla.components.browser.state.selector.selectedTab
import mozilla.components.browser.state.state.BrowserState
import mozilla.components.browser.state.state.TabSessionState

internal class UhToolbarActions(
    val openTrustPanel: () -> Unit,
    val openMainMenu: () -> Unit,
    val openTabsTray: () -> Unit,
    val onSearchSubmit: (String) -> Unit,
    val onOpenSearchTargetInNewTab: (String, Boolean) -> Unit,
    val onFillUrl: (String) -> Unit,
    val onReloadStop: () -> Unit,
    val navigateToHomeSafe: () -> Unit,
    val navigateToBrowserSafe: () -> Unit,
    val openNewModeTab: (Boolean) -> Unit,
    val selectStripTab: (String) -> Unit,
    val closeStripTab: (String) -> Unit,
    val quickDuplicateCurrentTab: () -> Unit,
    val quickTogglePinCurrentTab: () -> Unit,
    val quickToggleMuteCurrentTab: () -> Unit,
    val quickCloseAllModeTabs: () -> Unit,
)

internal fun buildUhToolbarActions(
    context: Context,
    components: Components,
    viewModel: BrowserViewModel,
    searchViewModel: UhSearchViewModel,
    navController: NavController,
    browserState: BrowserState,
    selectedTab: TabSessionState?,
    isBrowser: Boolean,
    isBarBottom: Boolean,
    isPrivateMode: Boolean,
    isPageLoading: Boolean,
): UhToolbarActions {
    val openTrustPanel = {
        val activity = context as? AppCompatActivity
        val tab = components.store.state.selectedTab
        if (activity != null && tab != null) {
            try {
                TrustPanelFragment.newInstance(
                    sessionId = tab.id,
                    url = tab.content.url,
                    title = tab.content.title,
                    isSecured = tab.content.securityInfo.isSecure,
                    certificate = tab.content.securityInfo.certificate
                ).show(activity.supportFragmentManager, "TrustPanel")
            } catch (e: Exception) {
                UHLog.throwable("ui_error", "Failed to show TrustPanel", e)
            }
        }
    }

    val openMainMenu = {
        viewModel.setToolbarAutoHidden(false)
        val activity = context as? AppCompatActivity
        if (activity != null) {
            try {
                MainMenuDialogFragment.newInstance(!isBrowser).show(activity.supportFragmentManager, "MainMenu")
            } catch (e: Exception) {
                UHLog.throwable("ui_error", "Failed to show MainMenu", e)
            }
        }
    }

    val openTabsTray = {
        viewModel.setToolbarAutoHidden(false)
        viewModel.requestPreviewCapture()
        val activity = context as? AppCompatActivity
        if (activity != null) {
            try {
                TabsTrayDialogFragment.newInstance().show(
                    activity.supportFragmentManager,
                    TabsTrayDialogFragment.TAG
                )
            } catch (e: Exception) {
                UHLog.throwable("ui_error", "Failed to show TabsTray", e)
            }
        }
    }

    val onSearchSubmit: (String) -> Unit = { query ->
        val target = viewModel.normalize(query)
        if (target.isNotBlank()) {
            if (isPrivateMode) {
                PrivateSearchHistoryStore.record(query)
            }
            try {
                viewModel.exitEditMode()
                val liveDestId = navController.currentDestination?.id
                val onBrowserNow = isBrowser && liveDestId == R.id.browserFragment
                if (onBrowserNow) {
                    viewModel.setPendingUrl(target)
                    components.useCases.sessionUseCases.loadUrl(target)
                } else {
                    HomeTabLauncher.openUrlFromHome(
                        context = context,
                        navController = navController,
                        viewModel = viewModel,
                        url = target,
                        isPrivate = isPrivateMode,
                    )
                }
            } catch (e: Exception) {
                UHLog.throwable("ui_error", "Failed to submit address bar query", e)
            }
        }
    }

    val onOpenSearchTargetInNewTab: (String, Boolean) -> Unit = { query, openPrivate ->
        val target = viewModel.normalize(query)
        if (target.isNotBlank()) {
            if (openPrivate) {
                PrivateSearchHistoryStore.record(query)
            }
            try {
                viewModel.exitEditMode()
                viewModel.setPendingUrl(target)
                val newId = components.useCases.tabsUseCases.addTab(
                    url = target,
                    selectTab = true,
                    private = openPrivate,
                )
                if (!openPrivate) TabHistoryStore.recordTabAccess(newId)
                if (navController.currentDestination?.id != R.id.browserFragment) {
                    runCatching { navController.navigate(R.id.action_homeFragment_to_browserFragment) }
                }
            } catch (e: Exception) {
                UHLog.throwable("ui_error", "Failed to open search item in new tab", e)
            }
        }
    }

    val onFillUrl: (String) -> Unit = { url ->
        viewModel.onTextChanged(url)
        searchViewModel.onQueryChanged(url, isBarBottom, showCurrentTab = isBrowser)
    }

    val onReloadStop: () -> Unit = {
        selectedTab?.let { tab ->
            if (isPageLoading) {
                components.useCases.sessionUseCases.stopLoading(tab.id)
            } else {
                components.useCases.sessionUseCases.reload(tab.id)
            }
        }
    }

    val navigateToHomeSafe: () -> Unit = {
        viewModel.clearPendingUrl()
        if (navController.currentDestination?.id != R.id.homeFragment) {
            try {
                navController.popBackStack(R.id.homeFragment, false)
            } catch (_: Exception) {}
        }
    }

    val navigateToBrowserSafe: () -> Unit = {
        if (navController.currentDestination?.id != R.id.browserFragment) {
            try {
                navController.navigate(R.id.action_homeFragment_to_browserFragment)
            } catch (_: Exception) {}
        }
    }

    val openNewModeTab: (Boolean) -> Unit = { priv ->
        viewModel.setToolbarAutoHidden(false)
        viewModel.clearPendingUrl()
        viewModel.exitEditMode()
        val runOpen = {
            val anchorId = if (SettingsPrefs.getBool(context, SettingsPrefs.K_TAB_OPEN_NEXT_TO_CURRENT, true)) {
                selectedTab?.takeIf { it.content.private == priv }?.id
            } else null
            val newId = components.useCases.tabsUseCases.addTab(
                url = "about:blank",
                selectTab = true,
                private = priv
            )
            if (anchorId != null) TabGroupStore.insertTabAfter(newId, anchorId, priv)
            if (!priv) TabHistoryStore.recordTabAccess(newId)
            navigateToHomeSafe()
        }
        if (isBrowser) viewModel.capturePreviewThen(runOpen) else runOpen()
    }

    val selectStripTab: (String) -> Unit = { tabId ->
        viewModel.setToolbarAutoHidden(false)
        val runSelect = {
            val target = browserState.tabs.firstOrNull { it.id == tabId }
            components.useCases.tabsUseCases.selectTab(tabId)
            if (target != null && !target.content.private) {
                TabHistoryStore.recordTabAccess(tabId)
            }
            if (target != null && (target.content.url.isBlank() || target.content.url == "about:blank")) {
                navigateToHomeSafe()
            } else {
                navigateToBrowserSafe()
            }
        }
        if (isBrowser && tabId != selectedTab?.id) {
            viewModel.capturePreviewThen(runSelect)
        } else {
            runSelect()
        }
    }

    val closeStripTab: (String) -> Unit = { tabId ->
        val target = browserState.tabs.firstOrNull { it.id == tabId }
        if (target != null) {
            val pos = TabGroupStore.captureOrderSnapshot(tabId, target.content.private)
            val rec = ClosedTabRecord(
                url = target.content.url.ifBlank { "about:blank" },
                title = target.content.title,
                isPrivate = target.content.private,
                groupSnapshot = TabGroupStore.groupForTab(tabId),
                originalOrderIndex = pos.orderIndex,
                originalTrayIndex = pos.trayIndex,
                originalGroupTabIndex = pos.groupMemberIndex,
                wasPinned = !target.content.private && TabMetaStore.isPinned(tabId),
            )
            TabGroupStore.removeTabFromGroups(tabId)
            TabMetaStore.unpinTab(tabId)
            TabPreviewCache.remove(tabId)
            val jumpToParent = SettingsPrefs.getBool(context, SettingsPrefs.K_TAB_JUMP_TO_PARENT, true)
            components.useCases.tabsUseCases.removeTab(tabId, selectParentIfExists = jumpToParent)
            TabHistoryStore.recordClosedBatch("Tab closed", listOf(rec), target.content.private, allowUndo = true)
            if (browserState.tabs.count { it.content.private == target.content.private } <= 1) {
                navigateToHomeSafe()
            }
        }
    }

    val quickDuplicateCurrentTab: () -> Unit = {
        selectedTab?.let { tab ->
            val dupId = components.useCases.tabsUseCases.addTab(
                url = tab.content.url.ifBlank { "about:blank" },
                selectTab = true,
                private = tab.content.private
            )
            TabGroupStore.insertTabAfter(dupId, tab.id, tab.content.private)
            TabGroupStore.groupForTab(tab.id)?.let { grp ->
                TabGroupStore.addTabToGroup(grp.id, dupId)
            }
            if (!tab.content.private) TabHistoryStore.recordTabAccess(dupId)
            Toast.makeText(context, "Tab duplicated", Toast.LENGTH_SHORT).show()
        }
    }

    val quickTogglePinCurrentTab: () -> Unit = {
        selectedTab?.let { tab ->
            if (!tab.content.private) {
                val nowPinned = TabMetaStore.togglePin(tab.id)
                Toast.makeText(context, if (nowPinned) "Tab pinned" else "Tab unpinned", Toast.LENGTH_SHORT).show()
            }
        }
    }

    val quickToggleMuteCurrentTab: () -> Unit = {
        selectedTab?.let { tab ->
            val nowMuted = TabMetaStore.toggleMute(tab)
            Toast.makeText(context, if (nowMuted) "Tab muted" else "Tab unmuted", Toast.LENGTH_SHORT).show()
        }
    }

    val quickCloseAllModeTabs: () -> Unit = {
        if (isPrivateMode) {
            PrivateSessionNotificationManager.closeAllPrivateTabs(context, components)
            navigateToHomeSafe()
        } else {
            val pinnedSet = TabMetaStore.pinnedIdsFlow.value.toSet()
            val normalTargets = browserState.tabs.filter { !it.content.private && it.id !in pinnedSet }
            if (normalTargets.isEmpty()) {
                Toast.makeText(context, "Pinned tabs are protected", Toast.LENGTH_SHORT).show()
            } else {
                val ids = normalTargets.map { it.id }
                val records = normalTargets.map { t ->
                    val pos = TabGroupStore.captureOrderSnapshot(t.id, isPrivate = false)
                    ClosedTabRecord(
                        url = t.content.url.ifBlank { "about:blank" },
                        title = t.content.title,
                        isPrivate = false,
                        groupSnapshot = TabGroupStore.groupForTab(t.id),
                        originalOrderIndex = pos.orderIndex,
                        originalTrayIndex = pos.trayIndex,
                        originalGroupTabIndex = pos.groupMemberIndex,
                    )
                }
                ids.forEach {
                    TabGroupStore.removeTabFromGroups(it)
                    TabPreviewCache.remove(it)
                }
                components.store.dispatch(TabListAction.RemoveTabsAction(ids))
                TabHistoryStore.recordClosedBatch("Closed ${ids.size} tabs", records, false, allowUndo = true)
                if (pinnedSet.isEmpty()) navigateToHomeSafe()
            }
        }
    }

    return UhToolbarActions(
        openTrustPanel = openTrustPanel,
        openMainMenu = openMainMenu,
        openTabsTray = openTabsTray,
        onSearchSubmit = onSearchSubmit,
        onOpenSearchTargetInNewTab = onOpenSearchTargetInNewTab,
        onFillUrl = onFillUrl,
        onReloadStop = onReloadStop,
        navigateToHomeSafe = navigateToHomeSafe,
        navigateToBrowserSafe = navigateToBrowserSafe,
        openNewModeTab = openNewModeTab,
        selectStripTab = selectStripTab,
        closeStripTab = closeStripTab,
        quickDuplicateCurrentTab = quickDuplicateCurrentTab,
        quickTogglePinCurrentTab = quickTogglePinCurrentTab,
        quickToggleMuteCurrentTab = quickToggleMuteCurrentTab,
        quickCloseAllModeTabs = quickCloseAllModeTabs,
    )
}

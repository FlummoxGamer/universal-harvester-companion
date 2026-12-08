package app.harvester.companion.browser.tabs

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.LifecycleCoroutineScope
import androidx.navigation.fragment.NavHostFragment
import app.harvester.companion.R
import app.harvester.companion.UHLog
import app.harvester.companion.browser.BrowserViewModel
import app.harvester.companion.components.Components
import app.harvester.companion.privacy.UhShieldEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mozilla.appservices.places.BookmarkRoot
import mozilla.components.browser.state.action.TabListAction
import mozilla.components.browser.state.state.TabSessionState

internal object TabsTrayBatchOperations {

    fun closeAllTabsForMode(
        ctx: Context,
        act: FragmentActivity?,
        components: Components,
        browserViewModel: BrowserViewModel,
        tabs: List<TabSessionState>,
        selectedTabId: String?,
        isPrivate: Boolean,
    ) {
        if (isPrivate) {
            val remaining = tabs.filter { !it.content.private }
            val wasSelectedPrivate = tabs.any { it.id == selectedTabId && it.content.private }
            PrivateSessionNotificationManager.closeAllPrivateTabs(ctx, components)
            handlePostCloseNavigation(act, browserViewModel, remaining, wasSelectedPrivate, true)
            return
        }
        val pinnedSet = TabMetaStore.pinnedIdsFlow.value.toSet()
        val normalTargets = tabs.filter { !it.content.private && it.id !in pinnedSet }
        if (normalTargets.isEmpty()) {
            if (tabs.any { !it.content.private && it.id in pinnedSet }) {
                Toast.makeText(ctx, "Pinned tabs are protected from Close All", Toast.LENGTH_SHORT).show()
            }
            return
        }
        val ids = normalTargets.map { it.id }
        val closedSet = ids.toSet()
        val remaining = tabs.filter { it.id !in closedSet }
        val wasSelected = selectedTabId != null && selectedTabId in closedSet
        val records = normalTargets.map { t ->
            ClosedTabRecord(
                url = t.content.url.ifBlank { "about:blank" },
                title = t.content.title,
                isPrivate = false,
                groupSnapshot = TabGroupStore.groupForTab(t.id),
            )
        }
        ids.forEach {
            TabGroupStore.removeTabFromGroups(it)
            TabPreviewCache.remove(it)
        }
        components.store.dispatch(TabListAction.RemoveTabsAction(ids))
        TabHistoryStore.recordClosedBatch(
            label = "Closed ${ids.size} ${if (ids.size == 1) "tab" else "tabs"}",
            records = records,
            wasPrivate = false,
            allowUndo = true,
        )
        handlePostCloseNavigation(act, browserViewModel, remaining, wasSelected, false)
    }

    fun shareSelectedTabs(ctx: Context, tabs: List<TabSessionState>, selectedIds: Collection<String>) {
        val selectedUrls = tabs.filter { it.id in selectedIds }
            .map { it.content.url }
            .filter { it.isNotBlank() && it != "about:blank" }
            .map { UhShieldEngine.cleanTrackingUrl(rawUrl = it, stripTrackers = true, deAmp = true) }
        if (selectedUrls.isNotEmpty()) {
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, selectedUrls.joinToString("\n"))
            }
            ctx.startActivity(Intent.createChooser(intent, "Share Tabs"))
        } else {
            Toast.makeText(ctx, "No shareable URLs selected", Toast.LENGTH_SHORT).show()
        }
    }

    fun bookmarkSelectedTabs(
        ctx: Context,
        components: Components,
        lifecycleScope: LifecycleCoroutineScope,
        tabs: List<TabSessionState>,
        selectedIds: Collection<String>,
    ) {
        val targets = tabs.filter {
            it.id in selectedIds && !it.content.private &&
                it.content.url.isNotBlank() && it.content.url != "about:blank"
        }
        if (targets.isEmpty()) {
            Toast.makeText(ctx, "No bookmarkable pages selected", Toast.LENGTH_SHORT).show()
            return
        }
        lifecycleScope.launch(Dispatchers.IO) {
            var saved = 0
            for (t in targets) {
                try {
                    val existing = components.placesBookmarksStorage
                        .getBookmarksWithUrl(t.content.url).getOrNull().orEmpty()
                    if (existing.isEmpty()) {
                        components.placesBookmarksStorage.addItem(
                            BookmarkRoot.Mobile.id,
                            t.content.url,
                            t.content.title.ifBlank { t.content.url },
                            null,
                        )
                        saved++
                    }
                } catch (e: Exception) {
                    UHLog.w("bookmark", "Batch bookmark skipped: ${e.message}")
                }
            }
            withContext(Dispatchers.Main) {
                val msg = if (saved > 0) {
                    "Bookmarked $saved ${if (saved == 1) "tab" else "tabs"}"
                } else {
                    "Already bookmarked"
                }
                Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun undoLastClosedBatch(components: Components) {
        TabHistoryStore.consumeUndo()?.let { batch ->
            val restoredByGroup = linkedMapOf<String, Pair<TabGroup, MutableList<String>>>()
            batch.tabs.forEachIndexed { idx, rec ->
                val newId = components.useCases.tabsUseCases.addTab(
                    url = rec.url.ifBlank { "about:blank" },
                    selectTab = idx == batch.tabs.lastIndex,
                    private = rec.isPrivate,
                )
                if (!rec.isPrivate) TabHistoryStore.recordTabAccess(newId)
                rec.groupSnapshot?.let { grpSnap ->
                    restoredByGroup.getOrPut(grpSnap.id) { grpSnap to mutableListOf() }.second.add(newId)
                }
            }
            for ((_, pair) in restoredByGroup) {
                TabGroupStore.restoreGroup(pair.first, pair.second)
            }
        }
    }

    fun handlePostCloseNavigation(
        act: FragmentActivity?,
        browserViewModel: BrowserViewModel,
        remainingTabs: List<TabSessionState>,
        wasSelectedClosed: Boolean,
        wasPrivateClosed: Boolean,
    ) {
        if (wasSelectedClosed || remainingTabs.isEmpty()) {
            TabPreviewCache.setLastActiveBitmap(null)
        }
        val remainingPrivateCount = remainingTabs.count { it.content.private }
        if (remainingTabs.isEmpty() || (wasSelectedClosed && wasPrivateClosed && remainingPrivateCount == 0)) {
            browserViewModel.exitEditMode()
            navigateToHome(act)
        }
    }

    fun navigateToHome(act: FragmentActivity?) {
        val navHostFragment = act?.supportFragmentManager?.findFragmentById(R.id.nav_host_fragment) as? NavHostFragment
        val controller = navHostFragment?.navController ?: return
        if (controller.currentDestination?.id != R.id.homeFragment) {
            try {
                controller.popBackStack(R.id.homeFragment, false)
            } catch (e: Exception) {
                UHLog.throwable("ui_error", "Failed navigating to home from TabsTray", e)
            }
        }
    }

    fun navigateToBrowserIfNeeded(act: FragmentActivity?) {
        val navHostFragment = act?.supportFragmentManager?.findFragmentById(R.id.nav_host_fragment) as? NavHostFragment
        val controller = navHostFragment?.navController ?: return
        if (controller.currentDestination?.id != R.id.browserFragment) {
            try {
                controller.navigate(R.id.action_homeFragment_to_browserFragment)
            } catch (e: Exception) {
                UHLog.throwable("ui_error", "Failed navigating to browser from TabsTray", e)
            }
        }
    }
}

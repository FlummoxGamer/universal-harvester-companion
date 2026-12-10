package app.harvester.companion.browser.tabs

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.LifecycleCoroutineScope
import app.harvester.companion.SettingsPrefs
import app.harvester.companion.browser.BrowserViewModel
import app.harvester.companion.components.Components
import app.harvester.companion.settings.appearance.TabSettingsActivity
import mozilla.components.browser.state.action.TabListAction
import mozilla.components.browser.state.state.TabSessionState

internal object TabsTrayActionFactory {

    fun build(
        ctx: Context,
        activityProvider: () -> FragmentActivity?,
        components: Components,
        browserViewModel: BrowserViewModel,
        lifecycleScope: LifecycleCoroutineScope,
        tabs: List<TabSessionState>,
        selectedTabId: String?,
        onDismiss: () -> Unit,
        onPrivateSectionVisible: (Boolean) -> Unit,
        onPrivateSecurePrefChanged: (Boolean) -> Unit,
    ): TabsTrayActions = TabsTrayActions(
        onSelectTab = { tabId ->
            onDismiss()
            browserViewModel.exitEditMode()
            components.useCases.tabsUseCases.selectTab(tabId)
            val targetTab = tabs.firstOrNull { it.id == tabId }
            if (targetTab != null && !targetTab.content.private) {
                TabHistoryStore.recordTabAccess(tabId)
            }
            if (targetTab != null && (targetTab.content.url.isBlank() || targetTab.content.url == "about:blank")) {
                TabsTrayBatchOperations.navigateToHome(activityProvider())
            } else {
                TabsTrayBatchOperations.navigateToBrowserIfNeeded(activityProvider())
            }
        },
        onCloseTab = { tabId ->
            val target = tabs.firstOrNull { it.id == tabId }
            if (target != null) {
                val grp = TabGroupStore.groupForTab(tabId)
                val pos = TabGroupStore.captureOrderSnapshot(tabId, target.content.private)
                val record = ClosedTabRecord(
                    url = target.content.url.ifBlank { "about:blank" },
                    title = target.content.title,
                    isPrivate = target.content.private,
                    groupSnapshot = grp,
                    originalOrderIndex = pos.orderIndex,
                    originalTrayIndex = pos.trayIndex,
                    originalGroupTabIndex = pos.groupMemberIndex,
                    wasPinned = !target.content.private && TabMetaStore.isPinned(tabId),
                )
                val remaining = tabs.filter { it.id != tabId }
                val wasSelected = tabId == selectedTabId
                TabGroupStore.removeTabFromGroups(tabId)
                TabMetaStore.unpinTab(tabId)
                TabPreviewCache.remove(tabId)
                val jumpToParent = SettingsPrefs.getBool(ctx, SettingsPrefs.K_TAB_JUMP_TO_PARENT, true)
                components.useCases.tabsUseCases.removeTab(tabId, selectParentIfExists = jumpToParent)
                TabHistoryStore.recordClosedBatch(
                    label = "Tab closed",
                    records = listOf(record),
                    wasPrivate = target.content.private,
                    allowUndo = true,
                )
                TabsTrayBatchOperations.handlePostCloseNavigation(
                    activityProvider(), browserViewModel, remaining, wasSelected, target.content.private,
                )
            }
        },
        onCloseTabsBatch = { tabIds, label, isPrivate ->
            if (tabIds.isNotEmpty()) {
                val closedSet = tabIds.toSet()
                val targetMap = tabs.associateBy { it.id }
                val records = tabIds.mapNotNull { id ->
                    val t = targetMap[id] ?: return@mapNotNull null
                    val pos = TabGroupStore.captureOrderSnapshot(id, t.content.private)
                    ClosedTabRecord(
                        url = t.content.url.ifBlank { "about:blank" },
                        title = t.content.title,
                        isPrivate = t.content.private,
                        groupSnapshot = TabGroupStore.groupForTab(id),
                        originalOrderIndex = pos.orderIndex,
                        originalTrayIndex = pos.trayIndex,
                        originalGroupTabIndex = pos.groupMemberIndex,
                        wasPinned = !t.content.private && TabMetaStore.isPinned(id),
                    )
                }
                val remaining = tabs.filter { it.id !in closedSet }
                val wasSelected = selectedTabId != null && selectedTabId in closedSet
                tabIds.forEach {
                    TabGroupStore.removeTabFromGroups(it)
                    TabMetaStore.unpinTab(it)
                    TabPreviewCache.remove(it)
                }
                components.store.dispatch(TabListAction.RemoveTabsAction(tabIds))
                TabHistoryStore.recordClosedBatch(label = label, records = records, wasPrivate = isPrivate, allowUndo = true)
                TabsTrayBatchOperations.handlePostCloseNavigation(
                    activityProvider(), browserViewModel, remaining, wasSelected, isPrivate,
                )
            }
        },
        onCloseAllTabs = { isPrivate ->
            TabsTrayBatchOperations.closeAllTabsForMode(
                ctx, activityProvider(), components, browserViewModel, tabs, selectedTabId, isPrivate,
            )
        },
        onNewTab = { isPrivate ->
            onDismiss()
            browserViewModel.exitEditMode()
            val anchorId = if (SettingsPrefs.getBool(ctx, SettingsPrefs.K_TAB_OPEN_NEXT_TO_CURRENT, true)) {
                selectedTabId
            } else null
            val newId = components.useCases.tabsUseCases.addTab(url = "about:blank", selectTab = true, private = isPrivate)
            if (anchorId != null) TabGroupStore.insertTabAfter(newId, anchorId, isPrivate)
            if (!isPrivate) TabHistoryStore.recordTabAccess(newId)
            TabsTrayBatchOperations.navigateToHome(activityProvider())
        },
        onNewTabInGroup = { groupId, isPrivate ->
            onDismiss()
            browserViewModel.exitEditMode()
            val newId = components.useCases.tabsUseCases.addTab(url = "about:blank", selectTab = true, private = isPrivate)
            TabGroupStore.addTabToGroup(groupId, newId)
            if (!isPrivate) TabHistoryStore.recordTabAccess(newId)
            TabsTrayBatchOperations.navigateToHome(activityProvider())
        },
        onDuplicateTab = { sourceTab ->
            val targetUrl = sourceTab.content.url.ifBlank { "about:blank" }
            val dupId = components.useCases.tabsUseCases.addTab(
                url = targetUrl,
                selectTab = false,
                private = sourceTab.content.private,
            )
            TabGroupStore.insertTabAfter(dupId, sourceTab.id, sourceTab.content.private)
            TabGroupStore.groupForTab(sourceTab.id)?.let { grp -> TabGroupStore.addTabToGroup(grp.id, dupId) }
            if (!sourceTab.content.private) TabHistoryStore.recordTabAccess(dupId)
            Toast.makeText(ctx, "Tab duplicated", Toast.LENGTH_SHORT).show()
        },
        onTogglePinTab = { tab ->
            if (!tab.content.private) {
                val nowPinned = TabMetaStore.togglePin(tab.id)
                Toast.makeText(ctx, if (nowPinned) "Tab pinned" else "Tab unpinned", Toast.LENGTH_SHORT).show()
            }
        },
        onToggleMuteTab = { tab ->
            val nowMuted = TabMetaStore.toggleMute(tab)
            Toast.makeText(ctx, if (nowMuted) "Tab muted" else "Tab unmuted", Toast.LENGTH_SHORT).show()
        },
        onShareTabs = { selectedIds -> TabsTrayBatchOperations.shareSelectedTabs(ctx, tabs, selectedIds) },
        onBookmarkTabs = { selectedIds ->
            TabsTrayBatchOperations.bookmarkSelectedTabs(ctx, components, lifecycleScope, tabs, selectedIds)
        },
        onCreateGroup = { name, colorArgb, tabIds, isPrivate ->
            val finalIds = if (tabIds.isNotEmpty()) {
                tabIds
            } else {
                val createdId = components.useCases.tabsUseCases.addTab(
                    url = "about:blank",
                    selectTab = false,
                    private = isPrivate,
                )
                if (!isPrivate) TabHistoryStore.recordTabAccess(createdId)
                listOf(createdId)
            }
            TabGroupStore.createGroup(name = name, colorArgb = colorArgb, tabIds = finalIds, isPrivate = isPrivate)
        },
        onAddTabsToGroup = { groupId, tabIds ->
            tabIds.forEach { TabMetaStore.unpinTab(it) }
            TabGroupStore.addTabsToGroup(groupId, tabIds)
        },
        onMergeGroups = { sourceGroupId, targetGroupId -> TabGroupStore.mergeGroups(sourceGroupId, targetGroupId) },
        onRemoveTabFromGroup = { tabId -> TabGroupStore.removeTabFromGroups(tabId) },
        onRenameGroup = { groupId, name, colorArgb -> TabGroupStore.renameAndRecolor(groupId, name, colorArgb) },
        onUngroup = { groupId -> TabGroupStore.ungroup(groupId) },
        onCloseGroupTabs = { group ->
            val memberTabs = tabs.filter { it.id in group.tabIds }
            val ids = memberTabs.map { it.id }
            val closedSet = ids.toSet()
            val remaining = tabs.filter { it.id !in closedSet }
            val wasSelected = selectedTabId != null && selectedTabId in closedSet
            val records = memberTabs.map { t ->
                val pos = TabGroupStore.captureOrderSnapshot(t.id, t.content.private)
                ClosedTabRecord(
                    url = t.content.url.ifBlank { "about:blank" },
                    title = t.content.title,
                    isPrivate = t.content.private,
                    groupSnapshot = group,
                    originalOrderIndex = pos.orderIndex,
                    originalTrayIndex = pos.trayIndex,
                    originalGroupTabIndex = pos.groupMemberIndex,
                )
            }
            TabGroupStore.ungroup(group.id)
            ids.forEach { TabPreviewCache.remove(it) }
            if (ids.isNotEmpty()) components.store.dispatch(TabListAction.RemoveTabsAction(ids))
            TabHistoryStore.recordClosedBatch(
                label = "Closed group \"${group.name}\"",
                records = records,
                wasPrivate = group.isPrivate,
                allowUndo = true,
            )
            TabsTrayBatchOperations.handlePostCloseNavigation(
                activityProvider(), browserViewModel, remaining, wasSelected, group.isPrivate,
            )
        },
        onAutoGroupByDomain = { isPrivate -> TabsTrayAutoGrouper.autoGroupByDomain(ctx, tabs, isPrivate) },
        onReorderGroupMembers = { groupId, orderedTabIds -> TabGroupStore.reorderGroupMembers(groupId, orderedTabIds) },
        onReorderGroupsDirectory = { orderedGroupIds, isPrivate ->
            TabGroupStore.reorderGroupsDirectory(orderedGroupIds, isPrivate)
        },
        onOpenTabSettings = { ctx.startActivity(Intent(ctx, TabSettingsActivity::class.java)) },
        onUndoClose = { TabsTrayBatchOperations.undoLastClosedBatch(components) },
        onRestoreRecentlyClosed = { rec ->
            TabHistoryStore.removeRecentlyClosed(rec.id)
            val newId = components.useCases.tabsUseCases.addTab(url = rec.url, selectTab = true, private = false)
            TabHistoryStore.recordTabAccess(newId)
            onDismiss()
            browserViewModel.exitEditMode()
            TabsTrayBatchOperations.navigateToBrowserIfNeeded(activityProvider())
        },
        onRestoreAllRecentlyClosed = {
            val list = TabHistoryStore.recentlyClosedFlow.value.toList()
            if (list.isNotEmpty()) {
                TabHistoryStore.clearRecentlyClosed()
                list.reversed().forEachIndexed { idx, rec ->
                    val newId = components.useCases.tabsUseCases.addTab(
                        url = rec.url,
                        selectTab = idx == list.lastIndex,
                        private = false,
                    )
                    TabHistoryStore.recordTabAccess(newId)
                }
            }
        },
        onClearRecentlyClosed = { TabHistoryStore.clearRecentlyClosed() },
        onUnlockPrivate = {
            activityProvider()?.let { act ->
                PrivateLockManager.promptUnlock(
                    context = act,
                    onError = { msg -> Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show() },
                )
            }
        },
        onPrivateSectionVisible = onPrivateSectionVisible,
        onPrivateSecurePrefChanged = onPrivateSecurePrefChanged,
        onDismiss = onDismiss,
    )
}

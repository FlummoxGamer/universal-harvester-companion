package app.harvester.companion.browser.tabs

import android.content.Context
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import app.harvester.companion.SettingsPrefs
import mozilla.components.browser.state.state.TabSessionState

@Composable
internal fun BoxScope.TabsTrayBottomOverlay(
    context: Context,
    activeSection: TraySection,
    isMultiSelect: Boolean,
    selectedIds: Set<String>,
    isListView: Boolean,
    sortMode: TabSortMode,
    groupStripEnabled: Boolean,
    recentlyClosedCount: Int,
    activeDuplicates: List<TabSessionState>,
    activeModeTabs: List<TabSessionState>,
    normalTabs: List<TabSessionState>,
    isPrivateLocked: Boolean,
    showOverflowMenu: Boolean,
    activeUndo: UndoTabBatch?,
    palette: TabsTrayPalette,
    actions: TabsTrayActions,
    onToggleOverflowMenu: (Boolean) -> Unit,
    onOpenSearch: () -> Unit,
    onStartMultiSelect: () -> Unit,
    onClearMultiSelect: () -> Unit,
    onUpdateAddToGroup: (Pair<List<String>, Boolean>) -> Unit,
    onOpenCreateGroupDraft: (CreateGroupDraft) -> Unit,
    onOpenSortSheet: () -> Unit,
    onOpenRecentlyClosed: () -> Unit,
) {
    Column(
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .fillMaxWidth(),
    ) {
        TabsUndoSnackbar(
            batch = activeUndo,
            palette = palette,
            onUndo = actions.onUndoClose,
            onDismiss = { TabHistoryStore.dismissUndo() },
        )

        if (isMultiSelect) {
            val isPrivateMulti = activeSection == TraySection.PRIVATE
            MultiSelectBottomDock(
                selectedCount = selectedIds.size,
                isPrivate = isPrivateMulti,
                palette = palette,
                onGroupSelected = {
                    val ids = selectedIds.toList()
                    if (ids.isNotEmpty()) {
                        onUpdateAddToGroup(ids to isPrivateMulti)
                        onClearMultiSelect()
                    }
                },
                onBookmarkSelected = {
                    val ids = selectedIds.toList()
                    if (ids.isNotEmpty()) {
                        actions.onBookmarkTabs(ids)
                        onClearMultiSelect()
                    }
                },
                onShareSelected = {
                    val ids = selectedIds.toList()
                    if (ids.isNotEmpty()) {
                        actions.onShareTabs(ids)
                        onClearMultiSelect()
                    }
                },
                onCloseSelected = {
                    val ids = selectedIds.toList()
                    if (ids.isNotEmpty()) {
                        actions.onCloseTabsBatch(
                            ids,
                            "Closed ${ids.size} ${if (ids.size == 1) "tab" else "tabs"}",
                            isPrivateMulti,
                        )
                        onClearMultiSelect()
                    }
                },
            )
        } else {
            TabsTrayBottomDock(
                activeSection = activeSection,
                isListView = isListView,
                sortMode = sortMode,
                groupStripEnabled = groupStripEnabled,
                recentlyClosedCount = recentlyClosedCount,
                duplicateCount = activeDuplicates.size,
                hasModeTabs = activeModeTabs.isNotEmpty(),
                isPrivateLocked = isPrivateLocked,
                showOverflowMenu = showOverflowMenu,
                palette = palette,
                onToggleOverflowMenu = onToggleOverflowMenu,
                onOpenSearch = onOpenSearch,
                onToggleViewMode = {
                    SettingsPrefs.setInt(context, SettingsPrefs.K_TAB_VIEW_MODE, if (isListView) 0 else 1)
                },
                onPrimaryCta = {
                    when (activeSection) {
                        TraySection.NORMAL -> actions.onNewTab(false)
                        TraySection.PRIVATE -> {
                            if (isPrivateLocked) actions.onUnlockPrivate() else actions.onNewTab(true)
                        }
                        TraySection.GROUPS -> {
                            onOpenCreateGroupDraft(CreateGroupDraft(tabIds = emptyList(), isPrivate = false))
                        }
                    }
                },
                onStartMultiSelect = onStartMultiSelect,
                onOpenNewGroupDialog = {
                    onOpenCreateGroupDraft(
                        CreateGroupDraft(
                            tabIds = emptyList(),
                            isPrivate = activeSection == TraySection.PRIVATE,
                        )
                    )
                },
                onAutoGroupByDomain = {
                    actions.onAutoGroupByDomain(activeSection == TraySection.PRIVATE)
                },
                onOpenSortSheet = onOpenSortSheet,
                onToggleGroupStrip = { enabled ->
                    SettingsPrefs.setBool(context, SettingsPrefs.K_TAB_GROUP_STRIP_ENABLED, enabled)
                },
                onOpenRecentlyClosed = onOpenRecentlyClosed,
                onBookmarkAllModeTabs = { actions.onBookmarkTabs(normalTabs.map { it.id }) },
                onShareAllModeTabs = { actions.onShareTabs(activeModeTabs.map { it.id }) },
                onCloseDuplicates = {
                    val ids = activeDuplicates.map { it.id }
                    if (ids.isNotEmpty()) {
                        actions.onCloseTabsBatch(
                            ids,
                            "Closed ${ids.size} duplicate ${if (ids.size == 1) "tab" else "tabs"}",
                            activeSection == TraySection.PRIVATE,
                        )
                    }
                },
                onOpenSettings = actions.onOpenTabSettings,
                onCloseAllInSection = {
                    actions.onCloseAllTabs(activeSection == TraySection.PRIVATE)
                },
            )
        }
    }
}

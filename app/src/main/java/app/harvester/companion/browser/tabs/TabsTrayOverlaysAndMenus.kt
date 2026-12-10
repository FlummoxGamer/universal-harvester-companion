package app.harvester.companion.browser.tabs

import android.content.Context
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.harvester.companion.R
import app.harvester.companion.SettingsPrefs
import mozilla.components.browser.state.state.TabSessionState

// --- Section: TabGroupOverflowMenu ---

@Composable
internal fun GroupCardOverflowMenu(
    expanded: Boolean,
    isPrivate: Boolean,
    onDismiss: () -> Unit,
    onOpenGroup: () -> Unit,
    onAddNewTabInGroup: () -> Unit,
    onEditGroup: () -> Unit,
    onBookmarkGroup: () -> Unit,
    onShareGroup: () -> Unit,
    onUngroup: () -> Unit,
    onCloseGroup: () -> Unit,
) {
    val menuBg = if (isPrivate) Color(0xFF1A142D) else MaterialTheme.colorScheme.background
    val itemColor = if (isPrivate) Color(0xFFF3EEFF) else MaterialTheme.colorScheme.onSurface
    val dangerColor = if (isPrivate) Color(0xFFF87171) else MaterialTheme.colorScheme.error

    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        containerColor = menuBg,
        shape = RoundedCornerShape(18.dp),
    ) {
        DropdownMenuItem(
            text = { Text("Open group", color = itemColor, fontSize = 14.sp, fontWeight = FontWeight.Medium) },
            leadingIcon = { Icon(painterResource(id = R.drawable.uh_ic_tab_groups_24), null, tint = itemColor, modifier = Modifier.size(18.dp)) },
            onClick = {
                onDismiss()
                onOpenGroup()
            },
        )
        DropdownMenuItem(
            text = { Text("Add new tab", color = itemColor, fontSize = 14.sp, fontWeight = FontWeight.Medium) },
            leadingIcon = { Icon(painterResource(id = R.drawable.uh_ic_plus_24), null, tint = itemColor, modifier = Modifier.size(18.dp)) },
            onClick = {
                onDismiss()
                onAddNewTabInGroup()
            },
        )
        DropdownMenuItem(
            text = { Text("Edit name & color", color = itemColor, fontSize = 14.sp, fontWeight = FontWeight.Medium) },
            leadingIcon = { Icon(painterResource(id = R.drawable.uh_ic_edit_24), null, tint = itemColor, modifier = Modifier.size(18.dp)) },
            onClick = {
                onDismiss()
                onEditGroup()
            },
        )
        if (!isPrivate) {
            DropdownMenuItem(
                text = { Text("Bookmark group", color = itemColor, fontSize = 14.sp, fontWeight = FontWeight.Medium) },
                leadingIcon = { Icon(painterResource(id = R.drawable.uh_ic_bookmark_24), null, tint = itemColor, modifier = Modifier.size(18.dp)) },
                onClick = {
                    onDismiss()
                    onBookmarkGroup()
                },
            )
        }
        DropdownMenuItem(
            text = { Text("Share group", color = itemColor, fontSize = 14.sp, fontWeight = FontWeight.Medium) },
            leadingIcon = { Icon(painterResource(id = R.drawable.uh_ic_share_24), null, tint = itemColor, modifier = Modifier.size(18.dp)) },
            onClick = {
                onDismiss()
                onShareGroup()
            },
        )
        DropdownMenuItem(
            text = { Text("Ungroup tabs", color = itemColor, fontSize = 14.sp, fontWeight = FontWeight.Medium) },
            leadingIcon = { Icon(painterResource(id = R.drawable.ic_arrow_out), null, tint = itemColor, modifier = Modifier.size(18.dp)) },
            onClick = {
                onDismiss()
                onUngroup()
            },
        )
        HorizontalDivider(modifier = Modifier.padding(vertical = 3.dp))
        DropdownMenuItem(
            text = {
                Text(
                    "Close group",
                    color = dangerColor,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            },
            leadingIcon = {
                Icon(
                    painterResource(id = R.drawable.uh_ic_delete_24),
                    null,
                    tint = dangerColor,
                    modifier = Modifier.size(18.dp),
                )
            },
            onClick = {
                onDismiss()
                onCloseGroup()
            },
        )
    }
}

// --- Section: TabsTrayModals ---

/**
 * Host container for Tabs Tray bottom sheets and dialogs so [TabsTrayScreen] remains a clean coordinator.
 */
@androidx.compose.runtime.Composable
internal fun TabsTrayModals(
    context: Context,
    groups: List<TabGroup>,
    tabsById: Map<String, TabSessionState>,
    selectedTabId: String?,
    pinnedIdSet: Set<String>,
    mutedIdSet: Set<String>,
    isListView: Boolean,
    isDark: Boolean,
    sortMode: TabSortMode,
    recentlyClosed: List<ClosedTabRecord>,
    recentlyClosedEnabled: Boolean,
    activeGroupDetailId: String?,
    onDismissGroupDetail: () -> Unit,
    addToGroupTabIds: Pair<List<String>, Boolean>?,
    onUpdateAddToGroup: (Pair<List<String>, Boolean>?) -> Unit,
    createGroupDraft: CreateGroupDraft?,
    onUpdateCreateGroupDraft: (CreateGroupDraft?) -> Unit,
    showSortSheet: Boolean,
    onDismissSortSheet: () -> Unit,
    showRecentlyClosed: Boolean,
    onDismissRecentlyClosed: () -> Unit,
    actions: TabsTrayActions,
) {
    val detailGroup = activeGroupDetailId?.let { id -> groups.firstOrNull { it.id == id } }
    if (detailGroup != null) {
        val members = detailGroup.tabIds.mapNotNull { tabsById[it] }
        if (members.isEmpty()) {
            onDismissGroupDetail()
        } else {
            val detailPalette = rememberTabsTrayPalette(isDark = isDark, isPrivateSection = detailGroup.isPrivate)
            GroupDetailSheet(
                group = detailGroup,
                members = members,
                selectedTabId = selectedTabId,
                pinnedIdSet = pinnedIdSet,
                mutedIdSet = mutedIdSet,
                initialIsListView = isListView,
                palette = detailPalette,
                actions = actions,
                onEditGroup = {
                    onUpdateCreateGroupDraft(
                        CreateGroupDraft(
                            tabIds = detailGroup.tabIds,
                            isPrivate = detailGroup.isPrivate,
                            editingGroup = detailGroup,
                        )
                    )
                },
                onMoveTabToGroup = { tab ->
                    onUpdateAddToGroup(listOf(tab.id) to detailGroup.isPrivate)
                },
                onRequestMergeCreateGroup = { ids, isPriv ->
                    onUpdateCreateGroupDraft(CreateGroupDraft(tabIds = ids, isPrivate = isPriv))
                },
                onDismiss = onDismissGroupDetail,
            )
        }
    }

    addToGroupTabIds?.let { (tabIds, isPriv) ->
        val sameModeGroups = groups.filter { it.isPrivate == isPriv }
        AddToGroupSheet(
            groups = sameModeGroups,
            isPrivate = isPriv,
            tabCount = tabIds.size,
            onSelectExistingGroup = { targetGroup ->
                actions.onAddTabsToGroup(targetGroup.id, tabIds)
                onUpdateAddToGroup(null)
            },
            onCreateNewGroup = {
                onUpdateAddToGroup(null)
                onUpdateCreateGroupDraft(CreateGroupDraft(tabIds = tabIds, isPrivate = isPriv))
            },
            onDismiss = { onUpdateAddToGroup(null) },
        )
    }

    createGroupDraft?.let { draft ->
        val editing = draft.editingGroup
        CreateOrEditGroupDialog(
            initialName = editing?.name ?: "",
            initialColorArgb = editing?.colorArgb ?: TabGroupStore.GROUP_COLORS.first(),
            isEditing = editing != null,
            isPrivate = draft.isPrivate,
            onConfirm = { name, colorArgb ->
                if (editing != null) {
                    actions.onRenameGroup(editing.id, name, colorArgb)
                } else {
                    actions.onCreateGroup(name, colorArgb, draft.tabIds, draft.isPrivate)
                }
                onUpdateCreateGroupDraft(null)
            },
            onDismiss = { onUpdateCreateGroupDraft(null) },
        )
    }

    if (showSortSheet) {
        TabSortSheet(
            currentMode = sortMode,
            onSelectMode = { mode -> TabMetaStore.setSortMode(context, mode) },
            onDismiss = onDismissSortSheet,
        )
    }

    if (showRecentlyClosed) {
        RecentlyClosedSheet(
            records = recentlyClosed,
            isEnabled = recentlyClosedEnabled,
            onToggleEnabled = { enabled ->
                SettingsPrefs.setBool(context, SettingsPrefs.K_TAB_RECENTLY_CLOSED_ENABLED, enabled)
            },
            onRestoreRecord = { rec ->
                onDismissRecentlyClosed()
                actions.onRestoreRecentlyClosed(rec)
            },
            onRestoreAll = actions.onRestoreAllRecentlyClosed,
            onClearAll = actions.onClearRecentlyClosed,
            onDismiss = onDismissRecentlyClosed,
        )
    }
}

// --- Section: TabsTrayOverlayHost ---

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

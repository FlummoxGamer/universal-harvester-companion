package app.harvester.companion.browser.tabs

import android.content.Context
import app.harvester.companion.SettingsPrefs
import mozilla.components.browser.state.state.TabSessionState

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

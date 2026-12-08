package app.harvester.companion.browser.tabs

import android.content.Context
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import mozilla.components.browser.state.state.TabSessionState

@Composable
internal fun TabsTrayPagerContent(
    context: Context,
    pagerState: PagerState,
    activeSection: TraySection,
    isDark: Boolean,
    isListView: Boolean,
    isPrivateLocked: Boolean,
    isMultiSelect: Boolean,
    selectedIds: Set<String>,
    hasUndoBar: Boolean,
    sortMode: TabSortMode,
    searchQuery: String,
    normalData: TabCollectionData,
    privateData: TabCollectionData,
    groups: List<TabGroup>,
    tabsById: Map<String, TabSessionState>,
    selectedTabId: String?,
    pinnedIdSet: Set<String>,
    mutedIdSet: Set<String>,
    autoFocusedKeys: Set<String>,
    actions: TabsTrayActions,
    onMarkAutoFocused: (String) -> Unit,
    onToggleSelectId: (String) -> Unit,
    onOpenGroupDetail: (String) -> Unit,
    onOpenEditGroup: (TabGroup) -> Unit,
    onRequestAddToGroup: (List<String>, Boolean) -> Unit,
    onRequestCreateGroup: (List<String>, Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    HorizontalPager(
        state = pagerState,
        userScrollEnabled = !isMultiSelect,
        modifier = modifier,
    ) { pageIndex ->
        when (TraySection.entries[pageIndex]) {
            TraySection.NORMAL -> {
                val normalPalette = rememberTabsTrayPalette(isDark = isDark, isPrivateSection = false)
                val focusKey = "normal_${isListView}"
                TabCollectionPage(
                    isPrivate = false,
                    isPrivateLocked = false,
                    isListView = isListView,
                    sortMode = sortMode,
                    searchQuery = searchQuery,
                    pinnedTabs = normalData.pinnedTabs,
                    trayItems = normalData.trayItems,
                    inactiveTabs = normalData.inactiveTabs,
                    selectedTabId = selectedTabId,
                    pinnedIdSet = pinnedIdSet,
                    mutedIdSet = mutedIdSet,
                    isMultiSelect = isMultiSelect && activeSection == TraySection.NORMAL,
                    selectedIds = selectedIds,
                    hasUndoBar = hasUndoBar,
                    hasAutoFocusedThisTray = focusKey in autoFocusedKeys,
                    onMarkAutoFocused = { onMarkAutoFocused(focusKey) },
                    palette = normalPalette,
                    actions = actions,
                    onToggleSelectId = onToggleSelectId,
                    onOpenGroupDetail = { onOpenGroupDetail(it.id) },
                    onEditGroup = onOpenEditGroup,
                    onRequestAddTabToGroup = { tab -> onRequestAddToGroup(listOf(tab.id), false) },
                    onRequestMergeCreateGroup = onRequestCreateGroup,
                    onCloseAllInactive = {
                        val ids = normalData.inactiveTabs.map { it.id }
                        if (ids.isNotEmpty()) {
                            actions.onCloseTabsBatch(
                                ids,
                                "Closed ${ids.size} inactive ${if (ids.size == 1) "tab" else "tabs"}",
                                false,
                            )
                        }
                    },
                    onResetSortToManual = {
                        TabMetaStore.setSortMode(context, TabSortMode.MANUAL)
                    },
                )
            }

            TraySection.PRIVATE -> {
                val privatePalette = rememberTabsTrayPalette(isDark = isDark, isPrivateSection = true)
                val focusKey = "private_${isListView}"
                TabCollectionPage(
                    isPrivate = true,
                    isPrivateLocked = isPrivateLocked,
                    isListView = isListView,
                    sortMode = sortMode,
                    searchQuery = searchQuery,
                    pinnedTabs = emptyList(),
                    trayItems = privateData.trayItems,
                    inactiveTabs = emptyList(),
                    selectedTabId = selectedTabId,
                    pinnedIdSet = emptySet(),
                    mutedIdSet = mutedIdSet,
                    isMultiSelect = isMultiSelect && activeSection == TraySection.PRIVATE,
                    selectedIds = selectedIds,
                    hasUndoBar = hasUndoBar,
                    hasAutoFocusedThisTray = focusKey in autoFocusedKeys,
                    onMarkAutoFocused = { onMarkAutoFocused(focusKey) },
                    palette = privatePalette,
                    actions = actions,
                    onToggleSelectId = onToggleSelectId,
                    onOpenGroupDetail = { onOpenGroupDetail(it.id) },
                    onEditGroup = onOpenEditGroup,
                    onRequestAddTabToGroup = { tab -> onRequestAddToGroup(listOf(tab.id), true) },
                    onRequestMergeCreateGroup = onRequestCreateGroup,
                    onCloseAllInactive = {},
                    onResetSortToManual = {
                        TabMetaStore.setSortMode(context, TabSortMode.MANUAL)
                    },
                )
            }

            TraySection.GROUPS -> {
                val groupsPalette = rememberTabsTrayPalette(isDark = isDark, isPrivateSection = false)
                GroupsDirectoryPage(
                    groups = groups,
                    tabsById = tabsById,
                    selectedTabId = selectedTabId,
                    isListView = isListView,
                    isPrivateLocked = isPrivateLocked,
                    searchQuery = searchQuery,
                    palette = groupsPalette,
                    actions = actions,
                    onOpenGroupDetail = { onOpenGroupDetail(it.id) },
                    onEditGroup = onOpenEditGroup,
                )
            }
        }
    }
}

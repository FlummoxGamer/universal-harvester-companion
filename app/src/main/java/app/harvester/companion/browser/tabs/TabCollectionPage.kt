package app.harvester.companion.browser.tabs

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import mozilla.components.browser.state.state.TabSessionState

/**
 * Slim page host for Normal and Private tab collections.
 * Drag gestures live in [TabCollectionDragController] and list/grid layouts in [TabCollectionViews].
 */
@Composable
internal fun TabCollectionPage(
    isPrivate: Boolean,
    isPrivateLocked: Boolean,
    isListView: Boolean,
    sortMode: TabSortMode,
    searchQuery: String,
    pinnedTabs: List<TabSessionState>,
    trayItems: List<TrayItem>,
    inactiveTabs: List<TabSessionState>,
    selectedTabId: String?,
    pinnedIdSet: Set<String>,
    mutedIdSet: Set<String>,
    isMultiSelect: Boolean,
    selectedIds: Set<String>,
    blockPrivateScreenshots: Boolean,
    palette: TabsTrayPalette,
    actions: TabsTrayActions,
    onToggleSelectId: (String) -> Unit,
    onOpenGroupDetail: (TabGroup) -> Unit,
    onEditGroup: (TabGroup) -> Unit,
    onRequestAddTabToGroup: (TabSessionState) -> Unit,
    onRequestMergeCreateGroup: (List<String>, Boolean) -> Unit,
    onCloseAllInactive: () -> Unit,
    onResetSortToManual: () -> Unit,
) {
    val backgroundGlowModifier = if (isPrivate) {
        Modifier.background(
            Brush.radialGradient(
                colors = listOf(
                    PrivateAccentStrongColor.copy(alpha = 0.16f),
                    Color.Transparent
                ),
                radius = 900f
            )
        )
    } else {
        Modifier
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .then(backgroundGlowModifier)
    ) {
        if (isPrivate && isPrivateLocked) {
            PrivateLockGate(
                privateTabCount = trayItems.sumOf {
                    when (it) {
                        is TrayItem.GroupCardItem -> it.members.size
                        is TrayItem.SingleTabItem -> 1
                    }
                },
                palette = palette,
                onUnlock = actions.onUnlockPrivate,
                onCloseAllPrivate = { actions.onCloseAllTabs(true) }
            )
            return@Box
        }

        val hasAnyContent = pinnedTabs.isNotEmpty() || trayItems.isNotEmpty() || inactiveTabs.isNotEmpty()
        if (!hasAnyContent) {
            EmptyTabsState(
                isPrivate = isPrivate,
                isSearchActive = searchQuery.isNotBlank(),
                palette = palette
            )
            return@Box
        }

        val screenWidthDp = LocalConfiguration.current.screenWidthDp
        val gridColumns = remember(screenWidthDp) {
            when {
                screenWidthDp >= 840 -> 4
                screenWidthDp >= 600 -> 3
                else -> 2
            }
        }

        var inactiveExpanded by remember { mutableStateOf(false) }
        var contextMenuTabId by remember { mutableStateOf<String?>(null) }
        var contextMenuGroupId by remember { mutableStateOf<String?>(null) }

        val gridState = rememberLazyGridState()
        val listState = rememberLazyListState()

        val dragController = rememberTabCollectionDragController(
            isPrivate = isPrivate,
            isListView = isListView,
            gridState = gridState,
            listState = listState,
            trayItems = trayItems,
            sortMode = sortMode,
            actions = actions,
            onRequestMergeCreateGroup = onRequestMergeCreateGroup,
            onResetSortToManual = onResetSortToManual,
            onOpenTabContextMenu = { contextMenuTabId = it },
            onOpenGroupContextMenu = { contextMenuGroupId = it },
        )

        if (isListView) {
            TabCollectionListView(
                listState = listState,
                pinnedTabs = pinnedTabs,
                trayItems = trayItems,
                inactiveTabs = inactiveTabs,
                inactiveExpanded = inactiveExpanded,
                onToggleInactiveExpanded = { inactiveExpanded = !inactiveExpanded },
                selectedTabId = selectedTabId,
                pinnedIdSet = pinnedIdSet,
                mutedIdSet = mutedIdSet,
                isMultiSelect = isMultiSelect,
                selectedIds = selectedIds,
                palette = palette,
                actions = actions,
                dragController = dragController,
                contextMenuTabId = contextMenuTabId,
                contextMenuGroupId = contextMenuGroupId,
                onDismissTabContextMenu = { contextMenuTabId = null },
                onDismissGroupContextMenu = { contextMenuGroupId = null },
                onToggleSelectId = onToggleSelectId,
                onOpenGroupDetail = onOpenGroupDetail,
                onEditGroup = onEditGroup,
                onRequestAddTabToGroup = onRequestAddTabToGroup,
                onCloseAllInactive = onCloseAllInactive,
            )
        } else {
            TabCollectionGridView(
                gridState = gridState,
                gridColumns = gridColumns,
                pinnedTabs = pinnedTabs,
                trayItems = trayItems,
                inactiveTabs = inactiveTabs,
                inactiveExpanded = inactiveExpanded,
                onToggleInactiveExpanded = { inactiveExpanded = !inactiveExpanded },
                selectedTabId = selectedTabId,
                pinnedIdSet = pinnedIdSet,
                mutedIdSet = mutedIdSet,
                isMultiSelect = isMultiSelect,
                selectedIds = selectedIds,
                palette = palette,
                actions = actions,
                dragController = dragController,
                contextMenuTabId = contextMenuTabId,
                contextMenuGroupId = contextMenuGroupId,
                onDismissTabContextMenu = { contextMenuTabId = null },
                onDismissGroupContextMenu = { contextMenuGroupId = null },
                onToggleSelectId = onToggleSelectId,
                onOpenGroupDetail = onOpenGroupDetail,
                onEditGroup = onEditGroup,
                onRequestAddTabToGroup = onRequestAddTabToGroup,
                onCloseAllInactive = onCloseAllInactive,
            )
        }
    }
}

package app.harvester.companion.browser.tabs

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import mozilla.components.browser.state.state.TabSessionState

@Composable
internal fun TabCollectionListView(
    listState: LazyListState,
    pinnedRowState: LazyListState,
    pinnedTabs: List<TabSessionState>,
    trayItems: List<TrayItem>,
    inactiveTabs: List<TabSessionState>,
    inactiveExpanded: Boolean,
    onToggleInactiveExpanded: () -> Unit,
    selectedTabId: String?,
    pinnedIdSet: Set<String>,
    mutedIdSet: Set<String>,
    isMultiSelect: Boolean,
    selectedIds: Set<String>,
    palette: TabsTrayPalette,
    actions: TabsTrayActions,
    dragController: TabCollectionDragController,
    contextMenuTabId: String?,
    contextMenuGroupId: String?,
    onDismissTabContextMenu: () -> Unit,
    onDismissGroupContextMenu: () -> Unit,
    onToggleSelectId: (String) -> Unit,
    onOpenGroupDetail: (TabGroup) -> Unit,
    onEditGroup: (TabGroup) -> Unit,
    onRequestAddTabToGroup: (TabSessionState) -> Unit,
    onCloseAllInactive: () -> Unit,
) {
    LazyColumn(
        state = listState,
        userScrollEnabled = dragController.draggingKey == null,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 104.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (pinnedTabs.isNotEmpty()) {
            item(key = "pinned_strip") {
                PinnedTabsStrip(
                    pinnedTabs = pinnedTabs,
                    selectedTabId = selectedTabId,
                    mutedIdSet = mutedIdSet,
                    palette = palette,
                    pinnedRowState = pinnedRowState,
                    onSelect = actions.onSelectTab,
                    onUnpin = actions.onTogglePinTab,
                    onClose = actions.onCloseTab
                )
            }
        }

        items(trayItems, key = { it.key }) { item ->
            val isDraggingThis = dragController.draggingKey == item.key
            val isArmedDropTarget = dragController.armedMergeTargetKey == item.key
            val isReorderTarget = dragController.pendingReorderKey == item.key
            val rowScale by animateFloatAsState(
                targetValue = when {
                    isDraggingThis -> 0.96f
                    isArmedDropTarget -> 1.025f
                    else -> 1f
                },
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMediumLow
                ),
                label = "tabListDragScale"
            )

            Box(
                modifier = Modifier
                    .then(if (!isDraggingThis) Modifier.animateItem() else Modifier)
                    .zIndex(if (isDraggingThis) 12f else 0f)
                    .graphicsLayer {
                        if (isDraggingThis) {
                            val curInfo = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == item.key }
                            if (curInfo != null) {
                                val desiredTop = dragController.dragPointerViewport.y - dragController.dragTouchOffsetInCard.y
                                translationY = desiredTop - curInfo.offset.toFloat()
                            }
                            alpha = 0.94f
                        }
                        scaleX = rowScale
                        scaleY = rowScale
                    }
                    .then(
                        dragController.listDragModifier(
                            itemKey = item.key,
                            isMultiSelect = isMultiSelect,
                            canMergeIntoOthers = true,
                            listState = listState,
                        )
                    )
            ) {
                when (item) {
                    is TrayItem.GroupCardItem -> {
                        TabGroupListCard(
                            group = item.group,
                            members = item.members,
                            selectedTabId = selectedTabId,
                            palette = palette,
                            isDropTarget = isArmedDropTarget,
                            isReorderTarget = isReorderTarget,
                            onOpenGroup = { onOpenGroupDetail(item.group) },
                            onAddNewTabInGroup = { actions.onNewTabInGroup(item.group.id, item.group.isPrivate) },
                            onEditGroup = { onEditGroup(item.group) },
                            onBookmarkGroup = {
                                if (!item.group.isPrivate) actions.onBookmarkTabs(item.group.tabIds)
                            },
                            onShareGroup = { actions.onShareTabs(item.group.tabIds) },
                            onUngroup = { actions.onUngroup(item.group.id) },
                            onCloseGroup = { actions.onCloseGroupTabs(item.group) },
                            isBeingDragged = isDraggingThis,
                            showContextMenu = contextMenuGroupId == item.group.id,
                            onDismissContextMenu = onDismissGroupContextMenu
                        )
                    }
                    is TrayItem.SingleTabItem -> {
                        val tab = item.tab
                        SwipeToCloseTabBox(
                            enabled = !isMultiSelect && dragController.draggingKey == null,
                            onClose = { actions.onCloseTab(tab.id) }
                        ) {
                            TabListRow(
                                tab = tab,
                                group = null,
                                palette = palette,
                                isSelected = tab.id == selectedTabId,
                                isPinned = tab.id in pinnedIdSet,
                                isMuted = tab.id in mutedIdSet,
                                isSleeping = TabMetaStore.isTabSleeping(tab, selectedTabId),
                                isMultiSelect = isMultiSelect,
                                isChecked = tab.id in selectedIds,
                                isDropTarget = isArmedDropTarget,
                                isBeingDragged = isDraggingThis,
                                isReorderTarget = isReorderTarget,
                                showContextMenu = contextMenuTabId == tab.id,
                                onDismissContextMenu = onDismissTabContextMenu,
                                onClick = {
                                    if (isMultiSelect) onToggleSelectId(tab.id)
                                    else actions.onSelectTab(tab.id)
                                },
                                onClose = { actions.onCloseTab(tab.id) },
                                onToggleMute = { actions.onToggleMuteTab(tab) },
                                onTogglePin = { actions.onTogglePinTab(tab) },
                                onAddToGroup = { onRequestAddTabToGroup(tab) },
                                onRemoveFromGroup = null,
                                onBookmark = { actions.onBookmarkTabs(listOf(tab.id)) },
                                onDuplicate = { actions.onDuplicateTab(tab) },
                                onShare = { actions.onShareTabs(listOf(tab.id)) }
                            )
                        }
                    }
                }
            }
        }

        if (inactiveTabs.isNotEmpty()) {
            item(key = "inactive_section") {
                InactiveTabsAccordion(
                    inactiveTabs = inactiveTabs,
                    expanded = inactiveExpanded,
                    palette = palette,
                    onToggleExpand = onToggleInactiveExpanded,
                    onSelectTab = actions.onSelectTab,
                    onCloseTab = actions.onCloseTab,
                    onCloseAllInactive = onCloseAllInactive
                )
            }
        }
    }
}

@Composable
internal fun TabCollectionGridView(
    gridState: LazyGridState,
    pinnedRowState: LazyListState,
    gridColumns: Int,
    pinnedTabs: List<TabSessionState>,
    trayItems: List<TrayItem>,
    inactiveTabs: List<TabSessionState>,
    inactiveExpanded: Boolean,
    onToggleInactiveExpanded: () -> Unit,
    selectedTabId: String?,
    pinnedIdSet: Set<String>,
    mutedIdSet: Set<String>,
    isMultiSelect: Boolean,
    selectedIds: Set<String>,
    palette: TabsTrayPalette,
    actions: TabsTrayActions,
    dragController: TabCollectionDragController,
    contextMenuTabId: String?,
    contextMenuGroupId: String?,
    onDismissTabContextMenu: () -> Unit,
    onDismissGroupContextMenu: () -> Unit,
    onToggleSelectId: (String) -> Unit,
    onOpenGroupDetail: (TabGroup) -> Unit,
    onEditGroup: (TabGroup) -> Unit,
    onRequestAddTabToGroup: (TabSessionState) -> Unit,
    onCloseAllInactive: () -> Unit,
) {
    LazyVerticalGrid(
        state = gridState,
        columns = GridCells.Fixed(gridColumns),
        userScrollEnabled = dragController.draggingKey == null,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 104.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (pinnedTabs.isNotEmpty()) {
            item(key = "pinned_strip", span = { GridItemSpan(maxLineSpan) }) {
                PinnedTabsStrip(
                    pinnedTabs = pinnedTabs,
                    selectedTabId = selectedTabId,
                    mutedIdSet = mutedIdSet,
                    palette = palette,
                    pinnedRowState = pinnedRowState,
                    onSelect = actions.onSelectTab,
                    onUnpin = actions.onTogglePinTab,
                    onClose = actions.onCloseTab
                )
            }
        }

        items(trayItems, key = { it.key }) { item ->
            val isDraggingThis = dragController.draggingKey == item.key
            val isArmedDropTarget = dragController.armedMergeTargetKey == item.key
            val isReorderTarget = dragController.pendingReorderKey == item.key
            val dragScale by animateFloatAsState(
                targetValue = when {
                    isDraggingThis -> 0.88f
                    isArmedDropTarget -> 1.035f
                    else -> 1f
                },
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMediumLow
                ),
                label = "tabDragScale"
            )

            Box(
                modifier = Modifier
                    .then(if (!isDraggingThis) Modifier.animateItem() else Modifier)
                    .zIndex(if (isDraggingThis) 12f else 0f)
                    .graphicsLayer {
                        if (isDraggingThis) {
                            val curInfo = gridState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == item.key }
                            if (curInfo != null) {
                                val desiredTopLeft = dragController.dragPointerViewport - dragController.dragTouchOffsetInCard
                                translationX = desiredTopLeft.x - curInfo.offset.x.toFloat()
                                translationY = desiredTopLeft.y - curInfo.offset.y.toFloat()
                            }
                            alpha = 0.94f
                        }
                        scaleX = dragScale
                        scaleY = dragScale
                    }
                    .then(
                        dragController.gridDragModifier(
                            itemKey = item.key,
                            isMultiSelect = isMultiSelect,
                            canMergeIntoOthers = true,
                            gridState = gridState,
                        )
                    )
            ) {
                when (item) {
                    is TrayItem.GroupCardItem -> {
                        TabGroupGridCard(
                            group = item.group,
                            members = item.members,
                            selectedTabId = selectedTabId,
                            palette = palette,
                            isDropTarget = isArmedDropTarget,
                            isReorderTarget = isReorderTarget,
                            onOpenGroup = { onOpenGroupDetail(item.group) },
                            onAddNewTabInGroup = { actions.onNewTabInGroup(item.group.id, item.group.isPrivate) },
                            onEditGroup = { onEditGroup(item.group) },
                            onBookmarkGroup = {
                                if (!item.group.isPrivate) actions.onBookmarkTabs(item.group.tabIds)
                            },
                            onShareGroup = { actions.onShareTabs(item.group.tabIds) },
                            onUngroup = { actions.onUngroup(item.group.id) },
                            onCloseGroup = { actions.onCloseGroupTabs(item.group) },
                            isBeingDragged = isDraggingThis,
                            showContextMenu = contextMenuGroupId == item.group.id,
                            onDismissContextMenu = onDismissGroupContextMenu
                        )
                    }
                    is TrayItem.SingleTabItem -> {
                        val tab = item.tab
                        SwipeToCloseTabBox(
                            enabled = !isMultiSelect && dragController.draggingKey == null,
                            onClose = { actions.onCloseTab(tab.id) }
                        ) {
                            TabGridCard(
                                tab = tab,
                                group = null,
                                palette = palette,
                                isSelected = tab.id == selectedTabId,
                                isPinned = tab.id in pinnedIdSet,
                                isMuted = tab.id in mutedIdSet,
                                isSleeping = TabMetaStore.isTabSleeping(tab, selectedTabId),
                                isMultiSelect = isMultiSelect,
                                isChecked = tab.id in selectedIds,
                                isDropTarget = isArmedDropTarget,
                                isBeingDragged = isDraggingThis,
                                isReorderTarget = isReorderTarget,
                                showContextMenu = contextMenuTabId == tab.id,
                                onDismissContextMenu = onDismissTabContextMenu,
                                onClick = {
                                    if (isMultiSelect) onToggleSelectId(tab.id)
                                    else actions.onSelectTab(tab.id)
                                },
                                onClose = { actions.onCloseTab(tab.id) },
                                onToggleMute = { actions.onToggleMuteTab(tab) },
                                onTogglePin = { actions.onTogglePinTab(tab) },
                                onAddToGroup = { onRequestAddTabToGroup(tab) },
                                onRemoveFromGroup = null,
                                onBookmark = { actions.onBookmarkTabs(listOf(tab.id)) },
                                onDuplicate = { actions.onDuplicateTab(tab) },
                                onShare = { actions.onShareTabs(listOf(tab.id)) }
                            )
                        }
                    }
                }
            }
        }

        if (inactiveTabs.isNotEmpty()) {
            item(key = "inactive_section", span = { GridItemSpan(maxLineSpan) }) {
                InactiveTabsAccordion(
                    inactiveTabs = inactiveTabs,
                    expanded = inactiveExpanded,
                    palette = palette,
                    onToggleExpand = onToggleInactiveExpanded,
                    onSelectTab = actions.onSelectTab,
                    onCloseTab = actions.onCloseTab,
                    onCloseAllInactive = onCloseAllInactive
                )
            }
        }
    }
}

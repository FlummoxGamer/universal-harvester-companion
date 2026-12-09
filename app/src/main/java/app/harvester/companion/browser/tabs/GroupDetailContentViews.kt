package app.harvester.companion.browser.tabs

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import mozilla.components.browser.state.state.TabSessionState

@Composable
internal fun GroupDetailListBody(
    group: TabGroup,
    members: List<TabSessionState>,
    listState: LazyListState,
    selectedTabId: String?,
    pinnedIdSet: Set<String>,
    mutedIdSet: Set<String>,
    sheetPalette: TabsTrayPalette,
    actions: TabsTrayActions,
    dragController: GroupDetailDragController,
    contextMenuTabId: String?,
    onDismissContextMenu: () -> Unit,
    onMoveTabToGroup: (TabSessionState) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        state = listState,
        userScrollEnabled = dragController.draggingTabId == null,
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier
            .fillMaxWidth()
            .onGloballyPositioned { coords ->
                dragController.containerTopLeftWindow = coords.boundsInWindow().topLeft
            }
    ) {
        items(members, key = { it.id }) { tab ->
            val isDraggingThis = dragController.draggingTabId == tab.id
            val isArmedDropTarget = dragController.armedMergeTargetId == tab.id
            val isReorderTarget = dragController.pendingReorderTabId == tab.id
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
                label = "groupListDragScale"
            )

            Box(
                modifier = Modifier
                    .then(if (!isDraggingThis) Modifier.animateItem() else Modifier)
                    .zIndex(if (isDraggingThis) 10f else 0f)
                    .graphicsLayer {
                        if (isDraggingThis) {
                            val curInfo = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == tab.id }
                            if (curInfo != null) {
                                val desiredTop = dragController.dragPointerViewport.y - dragController.dragTouchOffsetInCard.y
                                translationY = desiredTop - curInfo.offset.toFloat()
                            }
                            alpha = 0.94f
                        }
                        scaleX = rowScale
                        scaleY = rowScale
                    }
                    .pointerInput(tab.id) {
                        detectDragGesturesAfterLongPress(
                            onDragStart = { downOffset ->
                                val info = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == tab.id }
                                val initialPtr = if (info != null) {
                                    Offset(downOffset.x, info.offset.toFloat() + downOffset.y)
                                } else downOffset
                                dragController.startDrag(tab.id, downOffset, initialPtr)
                            },
                            onDragCancel = { dragController.clearDragState() },
                            onDragEnd = { dragController.finishDrag(tab) },
                            onDrag = { change, dragAmount ->
                                change.consume()
                                dragController.handleListDrag(tab.id, dragAmount, listState)
                            }
                        )
                    }
            ) {
                SwipeToCloseTabBox(
                    enabled = dragController.draggingTabId == null,
                    onClose = { actions.onCloseTab(tab.id) }
                ) {
                    TabListRow(
                        tab = tab,
                        group = group,
                        palette = sheetPalette,
                        isSelected = tab.id == selectedTabId,
                        isPinned = tab.id in pinnedIdSet,
                        isMuted = tab.id in mutedIdSet,
                        isSleeping = TabMetaStore.isTabSleeping(tab, selectedTabId),
                        isMultiSelect = false,
                        isChecked = false,
                        isDropTarget = isArmedDropTarget,
                        isBeingDragged = isDraggingThis,
                        isReorderTarget = isReorderTarget,
                        showContextMenu = contextMenuTabId == tab.id,
                        onDismissContextMenu = onDismissContextMenu,
                        onClick = {
                            onDismiss()
                            actions.onSelectTab(tab.id)
                        },
                        onClose = { actions.onCloseTab(tab.id) },
                        onToggleMute = { actions.onToggleMuteTab(tab) },
                        onTogglePin = { actions.onTogglePinTab(tab) },
                        onAddToGroup = { onMoveTabToGroup(tab) },
                        onRemoveFromGroup = { actions.onRemoveTabFromGroup(tab.id) },
                        onBookmark = { actions.onBookmarkTabs(listOf(tab.id)) },
                        onDuplicate = { actions.onDuplicateTab(tab) },
                        onShare = { actions.onShareTabs(listOf(tab.id)) },
                        showGroupAccent = false
                    )
                }
            }
        }
    }
}

@Composable
internal fun GroupDetailGridBody(
    group: TabGroup,
    members: List<TabSessionState>,
    gridState: LazyGridState,
    selectedTabId: String?,
    pinnedIdSet: Set<String>,
    mutedIdSet: Set<String>,
    sheetPalette: TabsTrayPalette,
    actions: TabsTrayActions,
    dragController: GroupDetailDragController,
    contextMenuTabId: String?,
    onDismissContextMenu: () -> Unit,
    onMoveTabToGroup: (TabSessionState) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyVerticalGrid(
        state = gridState,
        columns = GridCells.Fixed(2),
        userScrollEnabled = dragController.draggingTabId == null,
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = modifier
            .fillMaxWidth()
            .onGloballyPositioned { coords ->
                dragController.containerTopLeftWindow = coords.boundsInWindow().topLeft
            }
    ) {
        items(members, key = { it.id }) { tab ->
            val isDraggingThis = dragController.draggingTabId == tab.id
            val isArmedDropTarget = dragController.armedMergeTargetId == tab.id
            val isReorderTarget = dragController.pendingReorderTabId == tab.id
            val dragScale by animateFloatAsState(
                targetValue = when {
                    isDraggingThis -> 0.90f
                    isArmedDropTarget -> 1.035f
                    else -> 1f
                },
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMediumLow
                ),
                label = "groupGridDragScale"
            )

            Box(
                modifier = Modifier
                    .then(if (!isDraggingThis) Modifier.animateItem() else Modifier)
                    .zIndex(if (isDraggingThis) 10f else 0f)
                    .graphicsLayer {
                        if (isDraggingThis) {
                            val curInfo = gridState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == tab.id }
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
                    .pointerInput(tab.id) {
                        detectDragGesturesAfterLongPress(
                            onDragStart = { downOffset ->
                                val info = gridState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == tab.id }
                                val initialPtr = if (info != null) {
                                    Offset(
                                        info.offset.x.toFloat() + downOffset.x,
                                        info.offset.y.toFloat() + downOffset.y
                                    )
                                } else downOffset
                                dragController.startDrag(tab.id, downOffset, initialPtr)
                            },
                            onDragCancel = { dragController.clearDragState() },
                            onDragEnd = { dragController.finishDrag(tab) },
                            onDrag = { change, dragAmount ->
                                change.consume()
                                dragController.handleGridDrag(tab.id, dragAmount, gridState)
                            }
                        )
                    }
            ) {
                SwipeToCloseTabBox(
                    enabled = dragController.draggingTabId == null,
                    onClose = { actions.onCloseTab(tab.id) }
                ) {
                    TabGridCard(
                        tab = tab,
                        group = group,
                        palette = sheetPalette,
                        isSelected = tab.id == selectedTabId,
                        isPinned = tab.id in pinnedIdSet,
                        isMuted = tab.id in mutedIdSet,
                        isSleeping = TabMetaStore.isTabSleeping(tab, selectedTabId),
                        isMultiSelect = false,
                        isChecked = false,
                        isDropTarget = isArmedDropTarget,
                        isBeingDragged = isDraggingThis,
                        isReorderTarget = isReorderTarget,
                        showContextMenu = contextMenuTabId == tab.id,
                        onDismissContextMenu = onDismissContextMenu,
                        onClick = {
                            onDismiss()
                            actions.onSelectTab(tab.id)
                        },
                        onClose = { actions.onCloseTab(tab.id) },
                        onToggleMute = { actions.onToggleMuteTab(tab) },
                        onTogglePin = { actions.onTogglePinTab(tab) },
                        onAddToGroup = { onMoveTabToGroup(tab) },
                        onRemoveFromGroup = { actions.onRemoveTabFromGroup(tab.id) },
                        onBookmark = { actions.onBookmarkTabs(listOf(tab.id)) },
                        onDuplicate = { actions.onDuplicateTab(tab) },
                        onShare = { actions.onShareTabs(listOf(tab.id)) },
                        showGroupAccent = false
                    )
                }
            }
        }
    }
}

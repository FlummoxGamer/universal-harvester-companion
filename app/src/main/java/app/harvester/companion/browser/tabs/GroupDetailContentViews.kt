package app.harvester.companion.browser.tabs

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import app.harvester.companion.R
import mozilla.components.browser.state.state.TabSessionState

@Composable
internal fun GroupDetailHeader(
    group: TabGroup,
    memberCount: Int,
    groupColor: Color,
    chipBg: Color,
    sheetPalette: TabsTrayPalette,
    isGroupListView: Boolean,
    dragController: GroupDetailDragController,
    onToggleListView: () -> Unit,
    onNewTabInGroup: () -> Unit,
    onEditGroup: () -> Unit,
    onUngroup: () -> Unit,
    onCloseAll: () -> Unit,
    onDismiss: () -> Unit,
    onVerticalDrag: (Float) -> Unit,
    onVerticalDragEnd: () -> Unit,
    onVerticalDragCancel: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .pointerInput(Unit) {
                detectVerticalDragGestures(
                    onDragEnd = onVerticalDragEnd,
                    onDragCancel = onVerticalDragCancel,
                    onVerticalDrag = { _, dragAmount -> onVerticalDrag(dragAmount) }
                )
            }
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 10.dp, bottom = 6.dp),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .size(width = 36.dp, height = 4.dp)
                    .clip(CircleShape)
                    .background(sheetPalette.onSurfaceSubtle.copy(alpha = 0.42f))
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(14.dp)
                    .clip(CircleShape)
                    .background(groupColor)
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = group.name,
                    color = sheetPalette.onSurface,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = when {
                        dragController.isOverUngroupZone -> "Release to remove from group"
                        dragController.isOverMoveGroupZone -> "Release to move to another group"
                        dragController.armedMergeTargetId != null -> "Release to split into a new group"
                        dragController.draggingTabId != null -> "Hold edge to reorder · Center to split"
                        else -> "$memberCount ${if (memberCount == 1) "tab" else "tabs"} • Drag to reorder or group"
                    },
                    color = when {
                        dragController.isOverUngroupZone -> Color(0xFFF87171)
                        dragController.isOverMoveGroupZone || dragController.armedMergeTargetId != null -> sheetPalette.accent
                        else -> sheetPalette.onSurfaceSubtle
                    },
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            IconButton(onClick = onToggleListView) {
                Icon(
                    painter = painterResource(
                        id = if (isGroupListView) R.drawable.uh_ic_tab_groups_24 else R.drawable.uh_ic_list_view_24
                    ),
                    contentDescription = if (isGroupListView) "Switch to grid view" else "Switch to list view",
                    tint = sheetPalette.onSurfaceSubtle,
                    modifier = Modifier.size(20.dp)
                )
            }
            IconButton(onClick = onNewTabInGroup) {
                Icon(
                    painter = painterResource(id = R.drawable.uh_ic_plus_24),
                    contentDescription = "New tab in group",
                    tint = groupColor,
                    modifier = Modifier.size(22.dp)
                )
            }
            IconButton(onClick = onDismiss) {
                Icon(
                    painter = painterResource(id = R.drawable.uh_ic_close_24),
                    contentDescription = "Close group sheet",
                    tint = sheetPalette.onSurfaceSubtle,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        GroupActionChip(
            label = "Edit",
            iconRes = R.drawable.uh_ic_edit_24,
            tint = sheetPalette.onSurface,
            bgColor = chipBg,
            onClick = onEditGroup,
            modifier = Modifier.weight(1f)
        )
        GroupActionChip(
            label = "Ungroup",
            iconRes = R.drawable.uh_ic_tab_groups_24,
            tint = sheetPalette.onSurface,
            bgColor = chipBg,
            onClick = onUngroup,
            modifier = Modifier.weight(1f)
        )
        GroupActionChip(
            label = "Close All",
            iconRes = R.drawable.uh_ic_delete_24,
            tint = Color(0xFFF87171),
            bgColor = chipBg,
            onClick = onCloseAll,
            modifier = Modifier.weight(1f)
        )
    }
}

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

@Composable
internal fun GroupDetailBottomDragDock(
    dragController: GroupDetailDragController,
    sheetPalette: TabsTrayPalette,
    chipBg: Color,
) {
    AnimatedVisibility(
        visible = dragController.draggingTabId != null,
        enter = fadeIn() + slideInVertically { it / 2 },
        exit = fadeOut() + slideOutVertically { it / 2 }
    ) {
        val isOverUngroup = dragController.isOverUngroupZone
        val isOverMove = dragController.isOverMoveGroupZone
        val ungroupTint = if (isOverUngroup) Color(0xFFF87171) else sheetPalette.onSurfaceSubtle
        val ungroupBg = if (isOverUngroup) Color(0xFFF87171).copy(alpha = 0.16f) else chipBg
        val moveTint = if (isOverMove) sheetPalette.accent else sheetPalette.onSurfaceSubtle
        val moveBg = if (isOverMove) sheetPalette.accent.copy(alpha = 0.16f) else chipBg

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .onGloballyPositioned { dragController.ungroupDockRect = it.boundsInWindow() }
                    .clip(RoundedCornerShape(16.dp))
                    .background(ungroupBg)
                    .border(
                        width = if (isOverUngroup) 1.5.dp else 1.dp,
                        color = if (isOverUngroup) Color(0xFFF87171) else sheetPalette.subtleBorder,
                        shape = RoundedCornerShape(16.dp)
                    )
                    .padding(horizontal = 10.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    painter = painterResource(id = R.drawable.uh_ic_close_24),
                    contentDescription = null,
                    tint = ungroupTint,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = if (isOverUngroup) "Release" else "Ungroup",
                    color = ungroupTint,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Row(
                modifier = Modifier
                    .weight(1f)
                    .onGloballyPositioned { dragController.moveGroupDockRect = it.boundsInWindow() }
                    .clip(RoundedCornerShape(16.dp))
                    .background(moveBg)
                    .border(
                        width = if (isOverMove) 1.5.dp else 1.dp,
                        color = if (isOverMove) sheetPalette.accent else sheetPalette.subtleBorder,
                        shape = RoundedCornerShape(16.dp)
                    )
                    .padding(horizontal = 10.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    painter = painterResource(id = R.drawable.uh_ic_tab_groups_24),
                    contentDescription = null,
                    tint = moveTint,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = if (isOverMove) "Release" else "Move to group",
                    color = moveTint,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun GroupActionChip(
    label: String,
    iconRes: Int,
    tint: Color,
    bgColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = bgColor,
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(
                painter = painterResource(id = iconRes),
                contentDescription = label,
                tint = tint,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = label,
                color = tint,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

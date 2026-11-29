package app.harvester.companion.browser.tabs

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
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
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.zIndex
import app.harvester.companion.R
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import mozilla.components.browser.state.state.TabSessionState
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Group Detail Window with Grid/List toggle, instant magnetic drag-to-reorder,
 * trailing last-position drop slot, hold-to-split into new group, and dual
 * bottom drag dock (Drop to ungroup | Move to group).
 */
@Composable
internal fun GroupDetailSheet(
    group: TabGroup,
    members: List<TabSessionState>,
    selectedTabId: String?,
    pinnedIdSet: Set<String>,
    mutedIdSet: Set<String>,
    initialIsListView: Boolean,
    palette: TabsTrayPalette,
    actions: TabsTrayActions,
    onEditGroup: () -> Unit,
    onMoveTabToGroup: (TabSessionState) -> Unit,
    onRequestMergeCreateGroup: (List<String>, Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val screenHeightDp = LocalConfiguration.current.screenHeightDp.dp
    val maxSheetHeight = (screenHeightDp * 0.82f).coerceAtLeast(360.dp)

    val groupColor = Color(group.colorArgb)
    val sheetPalette = rememberTabsTrayPalette(isDark = palette.isDark, isPrivateSection = group.isPrivate)
    val sheetContainerColor = if (group.isPrivate) Color(0xFF120D22) else MaterialTheme.colorScheme.background
    val chipBg = if (group.isPrivate) Color(0xFF1C1633) else MaterialTheme.colorScheme.surface

    val dismissThresholdPx = with(density) { 120.dp.toPx() }
    val sheetOffsetY = remember { Animatable(0f) }

    var isGroupListView by remember(group.id) { mutableStateOf(initialIsListView) }
    var contextMenuTabId by remember { mutableStateOf<String?>(null) }

    val gridState = rememberLazyGridState()
    val listState = rememberLazyListState()
    val latestMembers by rememberUpdatedState(members)

    var containerTopLeftWindow by remember { mutableStateOf(Offset.Zero) }
    var ungroupDockRect by remember { mutableStateOf<Rect?>(null) }
    var moveGroupDockRect by remember { mutableStateOf<Rect?>(null) }

    var draggingTabId by remember { mutableStateOf<String?>(null) }
    var dragPointerViewport by remember { mutableStateOf(Offset.Zero) }
    var dragTouchOffsetInCard by remember { mutableStateOf(Offset.Zero) }
    var dragMovedDistance by remember { mutableFloatStateOf(0f) }
    var didLiveReorder by remember { mutableStateOf(false) }
    var lastReorderAtMs by remember { mutableLongStateOf(0L) }

    var pendingMergeTabId by remember { mutableStateOf<String?>(null) }
    var armedMergeTargetId by remember { mutableStateOf<String?>(null) }
    var isOverTrailingEnd by remember { mutableStateOf(false) }
    var isOverUngroupZone by remember { mutableStateOf(false) }
    var isOverMoveGroupZone by remember { mutableStateOf(false) }
    var dwellJob by remember { mutableStateOf<Job?>(null) }

    val minReorderDistancePx = with(density) { 10.dp.toPx() }
    val mergeEdgeRatio = 0.22f
    val mergeHoldDelayMs = 210L
    val reorderCooldownMs = 110L
    val fastDragSpeedPx = 11f

    fun cancelDwell() {
        dwellJob?.cancel()
        dwellJob = null
        pendingMergeTabId = null
        armedMergeTargetId = null
    }

    fun armDwellFor(targetId: String) {
        if (armedMergeTargetId == targetId) return
        if (pendingMergeTabId == targetId && dwellJob?.isActive == true) return
        dwellJob?.cancel()
        pendingMergeTabId = targetId
        armedMergeTargetId = null
        dwellJob = scope.launch {
            delay(mergeHoldDelayMs)
            if (draggingTabId != null && pendingMergeTabId == targetId) {
                armedMergeTargetId = targetId
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            }
        }
    }

    fun performMemberReorder(dragId: String, targetId: String) {
        if (dragMovedDistance < minReorderDistancePx) return
        val now = System.currentTimeMillis()
        if (now - lastReorderAtMs < reorderCooldownMs) return
        val ids = latestMembers.map { it.id }.toMutableList()
        val fromIdx = ids.indexOf(dragId)
        val toIdx = ids.indexOf(targetId)
        if (fromIdx in ids.indices && toIdx in ids.indices && fromIdx != toIdx) {
            val moved = ids.removeAt(fromIdx)
            ids.add(toIdx, moved)
            actions.onReorderGroupMembers(group.id, ids)
            lastReorderAtMs = now
            didLiveReorder = true
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }

    fun performMemberMoveToEnd(dragId: String) {
        if (dragMovedDistance < minReorderDistancePx) return
        val now = System.currentTimeMillis()
        if (now - lastReorderAtMs < reorderCooldownMs) return
        val ids = latestMembers.map { it.id }.toMutableList()
        val fromIdx = ids.indexOf(dragId)
        if (fromIdx in 0 until ids.lastIndex) {
            val moved = ids.removeAt(fromIdx)
            ids.add(moved)
            actions.onReorderGroupMembers(group.id, ids)
            lastReorderAtMs = now
            didLiveReorder = true
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }

    fun updateBottomDockHitZones(pointerViewport: Offset): Boolean {
        val pointerWindow = containerTopLeftWindow + pointerViewport
        val hitUngroup = ungroupDockRect?.contains(pointerWindow) == true
        val hitMove = !hitUngroup && moveGroupDockRect?.contains(pointerWindow) == true
        if ((hitUngroup && !isOverUngroupZone) || (hitMove && !isOverMoveGroupZone)) {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        }
        isOverUngroupZone = hitUngroup
        isOverMoveGroupZone = hitMove
        return hitUngroup || hitMove
    }

    fun clearDragState() {
        cancelDwell()
        draggingTabId = null
        dragMovedDistance = 0f
        didLiveReorder = false
        isOverTrailingEnd = false
        isOverUngroupZone = false
        isOverMoveGroupZone = false
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.48f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss
                ),
            contentAlignment = Alignment.BottomCenter
        ) {
            Surface(
                shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                color = sheetContainerColor,
                shadowElevation = 18.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = maxSheetHeight)
                    .offset { IntOffset(0, sheetOffsetY.value.roundToInt().coerceAtLeast(0)) }
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {}
                    )
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(bottom = 14.dp)
                ) {
                    // Dedicated swipe-down handle + header
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .pointerInput(Unit) {
                                detectVerticalDragGestures(
                                    onDragEnd = {
                                        if (sheetOffsetY.value > dismissThresholdPx) {
                                            onDismiss()
                                        } else {
                                            scope.launch {
                                                sheetOffsetY.animateTo(
                                                    0f,
                                                    spring(stiffness = Spring.StiffnessMediumLow)
                                                )
                                            }
                                        }
                                    },
                                    onDragCancel = {
                                        scope.launch {
                                            sheetOffsetY.animateTo(
                                                0f,
                                                spring(stiffness = Spring.StiffnessMediumLow)
                                            )
                                        }
                                    },
                                    onVerticalDrag = { _, dragAmount ->
                                        val next = (sheetOffsetY.value + dragAmount).coerceAtLeast(0f)
                                        scope.launch { sheetOffsetY.snapTo(next) }
                                    }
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

                        // Group Header with Grid/List toggle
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
                                        isOverUngroupZone -> "Release to remove from group"
                                        isOverMoveGroupZone -> "Release to move to another group"
                                        armedMergeTargetId != null -> "Release to split into a new group"
                                        draggingTabId != null -> "Drag to reorder • Hold on tab to split"
                                        else -> "${members.size} ${if (members.size == 1) "tab" else "tabs"} • Drag to reorder or group"
                                    },
                                    color = when {
                                        isOverUngroupZone -> Color(0xFFF87171)
                                        isOverMoveGroupZone || armedMergeTargetId != null -> sheetPalette.accent
                                        else -> sheetPalette.onSurfaceSubtle
                                    },
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            IconButton(
                                onClick = { isGroupListView = !isGroupListView }
                            ) {
                                Icon(
                                    painter = painterResource(
                                        id = if (isGroupListView) R.drawable.uh_ic_tab_groups_24 else R.drawable.uh_ic_list_view_24
                                    ),
                                    contentDescription = if (isGroupListView) "Switch to grid view" else "Switch to list view",
                                    tint = sheetPalette.onSurfaceSubtle,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            IconButton(
                                onClick = {
                                    onDismiss()
                                    actions.onNewTabInGroup(group.id, group.isPrivate)
                                }
                            ) {
                                Icon(
                                    painter = painterResource(id = R.drawable.uh_ic_plus_24),
                                    contentDescription = "New tab in group",
                                    tint = groupColor,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                            IconButton(onClick = onDismiss) {
                                Icon(
                                    painter = painterResource(id = R.drawable.fx_ic_close_24),
                                    contentDescription = "Close group sheet",
                                    tint = sheetPalette.onSurfaceSubtle,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }

                    // Quick Action Row
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        GroupActionChip(
                            label = "Edit",
                            iconRes = R.drawable.fx_ic_edit_24,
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
                            onClick = {
                                actions.onUngroup(group.id)
                                onDismiss()
                            },
                            modifier = Modifier.weight(1f)
                        )
                        GroupActionChip(
                            label = "Close All",
                            iconRes = R.drawable.fx_ic_delete_24,
                            tint = Color(0xFFF87171),
                            bgColor = chipBg,
                            onClick = {
                                actions.onCloseGroupTabs(group)
                                onDismiss()
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }

                    val showTrailingSlot = draggingTabId != null &&
                        members.size > 1 &&
                        members.lastOrNull()?.id != draggingTabId

                    if (isGroupListView) {
                        LazyColumn(
                            state = listState,
                            userScrollEnabled = draggingTabId == null,
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f, fill = false)
                                .onGloballyPositioned { coords ->
                                    containerTopLeftWindow = coords.boundsInWindow().topLeft
                                }
                        ) {
                            items(members, key = { it.id }) { tab ->
                                val isDraggingThis = draggingTabId == tab.id
                                val isArmedDropTarget = armedMergeTargetId == tab.id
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
                                                val curInfo = listState.layoutInfo.visibleItemsInfo
                                                    .firstOrNull { it.key == tab.id }
                                                if (curInfo != null) {
                                                    val desiredTop = dragPointerViewport.y - dragTouchOffsetInCard.y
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
                                                    val info = listState.layoutInfo.visibleItemsInfo
                                                        .firstOrNull { it.key == tab.id }
                                                    dragTouchOffsetInCard = downOffset
                                                    dragPointerViewport = if (info != null) {
                                                        Offset(downOffset.x, info.offset.toFloat() + downOffset.y)
                                                    } else downOffset
                                                    draggingTabId = tab.id
                                                    dragMovedDistance = 0f
                                                    didLiveReorder = false
                                                    isOverTrailingEnd = false
                                                    isOverUngroupZone = false
                                                    isOverMoveGroupZone = false
                                                    cancelDwell()
                                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                },
                                                onDragCancel = { clearDragState() },
                                                onDragEnd = {
                                                    val armedTarget = armedMergeTargetId
                                                    val moved = dragMovedDistance
                                                    val reordered = didLiveReorder
                                                    val droppedEnd = isOverTrailingEnd
                                                    val shouldUngroup = isOverUngroupZone
                                                    val shouldMoveGroup = isOverMoveGroupZone
                                                    clearDragState()
                                                    when {
                                                        shouldUngroup -> {
                                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                            actions.onRemoveTabFromGroup(tab.id)
                                                            if (latestMembers.size <= 1) onDismiss()
                                                        }
                                                        shouldMoveGroup -> {
                                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                            onMoveTabToGroup(tab)
                                                        }
                                                        armedTarget != null -> {
                                                            onRequestMergeCreateGroup(listOf(armedTarget, tab.id), group.isPrivate)
                                                        }
                                                        droppedEnd -> {
                                                            performMemberMoveToEnd(tab.id)
                                                        }
                                                        !reordered && moved < 26f -> {
                                                            contextMenuTabId = tab.id
                                                        }
                                                    }
                                                },
                                                onDrag = { change, dragAmount ->
                                                    change.consume()
                                                    dragPointerViewport += dragAmount
                                                    val stepDist = hypot(dragAmount.x, dragAmount.y)
                                                    dragMovedDistance += stepDist

                                                    if (updateBottomDockHitZones(dragPointerViewport)) {
                                                        cancelDwell()
                                                        isOverTrailingEnd = false
                                                        return@detectDragGesturesAfterLongPress
                                                    }

                                                    val layoutInfo = listState.layoutInfo
                                                    val pointerY = dragPointerViewport.y
                                                    val trailingInfo = layoutInfo.visibleItemsInfo.firstOrNull {
                                                        it.key == "trailing_drop_slot"
                                                    }
                                                    val lastMemberId = latestMembers.lastOrNull()?.id
                                                    val lastMemberInfo = layoutInfo.visibleItemsInfo.lastOrNull { info ->
                                                        val key = info.key as? String ?: return@lastOrNull false
                                                        key != "trailing_drop_slot"
                                                    }
                                                    val overTrailing = trailingInfo != null &&
                                                        pointerY in trailingInfo.offset.toFloat()..(trailingInfo.offset.toFloat() + trailingInfo.size)
                                                    val pastLast = lastMemberInfo != null &&
                                                        lastMemberInfo.key == lastMemberId &&
                                                        lastMemberInfo.key != tab.id &&
                                                        pointerY > (lastMemberInfo.offset.toFloat() + lastMemberInfo.size.toFloat() * 0.85f)

                                                    if (overTrailing || pastLast) {
                                                        cancelDwell()
                                                        isOverTrailingEnd = true
                                                        performMemberMoveToEnd(tab.id)
                                                        return@detectDragGesturesAfterLongPress
                                                    }
                                                    isOverTrailingEnd = false

                                                    val target = layoutInfo.visibleItemsInfo.firstOrNull { item ->
                                                        val key = item.key as? String ?: return@firstOrNull false
                                                        if (key == tab.id || key == "trailing_drop_slot") return@firstOrNull false
                                                        val top = item.offset.toFloat()
                                                        pointerY in top..(top + item.size)
                                                    }
                                                    val targetId = target?.key as? String
                                                    if (targetId == null) {
                                                        cancelDwell()
                                                        return@detectDragGesturesAfterLongPress
                                                    }
                                                    val top = target.offset.toFloat()
                                                    val height = target.size.toFloat().coerceAtLeast(1f)
                                                    val padY = height * mergeEdgeRatio
                                                    val inCenter = pointerY in (top + padY)..(top + height - padY)
                                                    if (inCenter && stepDist < fastDragSpeedPx) {
                                                        armDwellFor(targetId)
                                                    } else {
                                                        if (!inCenter) {
                                                            cancelDwell()
                                                            performMemberReorder(tab.id, targetId)
                                                        } else if (armedMergeTargetId != targetId && stepDist >= fastDragSpeedPx) {
                                                            cancelDwell()
                                                            performMemberReorder(tab.id, targetId)
                                                        }
                                                    }
                                                }
                                            )
                                        }
                                ) {
                                    SwipeToCloseTabBox(
                                        enabled = draggingTabId == null,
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
                                            showContextMenu = contextMenuTabId == tab.id,
                                            onDismissContextMenu = { contextMenuTabId = null },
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

                            if (showTrailingSlot) {
                                item(key = "trailing_drop_slot") {
                                    TrailingEndDropSlot(
                                        isList = true,
                                        isHighlighted = isOverTrailingEnd,
                                        palette = sheetPalette
                                    )
                                }
                            }
                        }
                    } else {
                        LazyVerticalGrid(
                            state = gridState,
                            columns = GridCells.Fixed(2),
                            userScrollEnabled = draggingTabId == null,
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f, fill = false)
                                .onGloballyPositioned { coords ->
                                    containerTopLeftWindow = coords.boundsInWindow().topLeft
                                }
                        ) {
                            items(members, key = { it.id }) { tab ->
                                val isDraggingThis = draggingTabId == tab.id
                                val isArmedDropTarget = armedMergeTargetId == tab.id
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
                                                val curInfo = gridState.layoutInfo.visibleItemsInfo
                                                    .firstOrNull { it.key == tab.id }
                                                if (curInfo != null) {
                                                    val desiredTopLeft = dragPointerViewport - dragTouchOffsetInCard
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
                                                    val info = gridState.layoutInfo.visibleItemsInfo
                                                        .firstOrNull { it.key == tab.id }
                                                    dragTouchOffsetInCard = downOffset
                                                    dragPointerViewport = if (info != null) {
                                                        Offset(
                                                            info.offset.x.toFloat() + downOffset.x,
                                                            info.offset.y.toFloat() + downOffset.y
                                                        )
                                                    } else downOffset
                                                    draggingTabId = tab.id
                                                    dragMovedDistance = 0f
                                                    didLiveReorder = false
                                                    isOverTrailingEnd = false
                                                    isOverUngroupZone = false
                                                    isOverMoveGroupZone = false
                                                    cancelDwell()
                                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                },
                                                onDragCancel = { clearDragState() },
                                                onDragEnd = {
                                                    val armedTarget = armedMergeTargetId
                                                    val moved = dragMovedDistance
                                                    val reordered = didLiveReorder
                                                    val droppedEnd = isOverTrailingEnd
                                                    val shouldUngroup = isOverUngroupZone
                                                    val shouldMoveGroup = isOverMoveGroupZone
                                                    clearDragState()
                                                    when {
                                                        shouldUngroup -> {
                                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                            actions.onRemoveTabFromGroup(tab.id)
                                                            if (latestMembers.size <= 1) onDismiss()
                                                        }
                                                        shouldMoveGroup -> {
                                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                            onMoveTabToGroup(tab)
                                                        }
                                                        armedTarget != null -> {
                                                            onRequestMergeCreateGroup(listOf(armedTarget, tab.id), group.isPrivate)
                                                        }
                                                        droppedEnd -> {
                                                            performMemberMoveToEnd(tab.id)
                                                        }
                                                        !reordered && moved < 26f -> {
                                                            contextMenuTabId = tab.id
                                                        }
                                                    }
                                                },
                                                onDrag = { change, dragAmount ->
                                                    change.consume()
                                                    dragPointerViewport += dragAmount
                                                    val stepDist = hypot(dragAmount.x, dragAmount.y)
                                                    dragMovedDistance += stepDist

                                                    if (updateBottomDockHitZones(dragPointerViewport)) {
                                                        cancelDwell()
                                                        isOverTrailingEnd = false
                                                        return@detectDragGesturesAfterLongPress
                                                    }

                                                    val layoutInfo = gridState.layoutInfo
                                                    val trailingInfo = layoutInfo.visibleItemsInfo.firstOrNull {
                                                        it.key == "trailing_drop_slot"
                                                    }
                                                    val lastMemberId = latestMembers.lastOrNull()?.id
                                                    val lastMemberInfo = layoutInfo.visibleItemsInfo.lastOrNull { info ->
                                                        val key = info.key as? String ?: return@lastOrNull false
                                                        key != "trailing_drop_slot"
                                                    }
                                                    val overTrailing = trailingInfo != null && run {
                                                        val left = trailingInfo.offset.x.toFloat()
                                                        val top = trailingInfo.offset.y.toFloat()
                                                        dragPointerViewport.x in left..(left + trailingInfo.size.width) &&
                                                            dragPointerViewport.y in top..(top + trailingInfo.size.height)
                                                    }
                                                    val pastLastCard = lastMemberInfo != null &&
                                                        lastMemberInfo.key == lastMemberId &&
                                                        lastMemberInfo.key != tab.id &&
                                                        run {
                                                            val lastTop = lastMemberInfo.offset.y.toFloat()
                                                            val lastBottom = lastTop + lastMemberInfo.size.height.toFloat()
                                                            val lastRight = lastMemberInfo.offset.x.toFloat() + lastMemberInfo.size.width.toFloat()
                                                            val belowLast = dragPointerViewport.y > lastBottom - (lastMemberInfo.size.height * 0.15f)
                                                            val rightOfLast = dragPointerViewport.y in lastTop..lastBottom &&
                                                                dragPointerViewport.x > lastRight
                                                            belowLast || rightOfLast
                                                        }

                                                    if (overTrailing || pastLastCard) {
                                                        cancelDwell()
                                                        isOverTrailingEnd = true
                                                        performMemberMoveToEnd(tab.id)
                                                        return@detectDragGesturesAfterLongPress
                                                    }
                                                    isOverTrailingEnd = false

                                                    val target = layoutInfo.visibleItemsInfo.firstOrNull { item ->
                                                        val key = item.key as? String ?: return@firstOrNull false
                                                        if (key == tab.id || key == "trailing_drop_slot") return@firstOrNull false
                                                        val left = item.offset.x.toFloat()
                                                        val top = item.offset.y.toFloat()
                                                        dragPointerViewport.x in left..(left + item.size.width) &&
                                                            dragPointerViewport.y in top..(top + item.size.height)
                                                    }
                                                    val targetId = target?.key as? String
                                                    if (targetId == null) {
                                                        cancelDwell()
                                                        return@detectDragGesturesAfterLongPress
                                                    }
                                                    val left = target.offset.x.toFloat()
                                                    val top = target.offset.y.toFloat()
                                                    val width = target.size.width.toFloat().coerceAtLeast(1f)
                                                    val height = target.size.height.toFloat().coerceAtLeast(1f)
                                                    val padX = width * mergeEdgeRatio
                                                    val padY = height * mergeEdgeRatio
                                                    val inCenter = dragPointerViewport.x in (left + padX)..(left + width - padX) &&
                                                        dragPointerViewport.y in (top + padY)..(top + height - padY)
                                                    if (inCenter && stepDist < fastDragSpeedPx) {
                                                        armDwellFor(targetId)
                                                    } else {
                                                        if (!inCenter) {
                                                            cancelDwell()
                                                            performMemberReorder(tab.id, targetId)
                                                        } else if (armedMergeTargetId != targetId && stepDist >= fastDragSpeedPx) {
                                                            cancelDwell()
                                                            performMemberReorder(tab.id, targetId)
                                                        }
                                                    }
                                                }
                                            )
                                        }
                                ) {
                                    SwipeToCloseTabBox(
                                        enabled = draggingTabId == null,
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
                                            showContextMenu = contextMenuTabId == tab.id,
                                            onDismissContextMenu = { contextMenuTabId = null },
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

                            if (showTrailingSlot) {
                                item(key = "trailing_drop_slot") {
                                    TrailingEndDropSlot(
                                        isList = false,
                                        isHighlighted = isOverTrailingEnd,
                                        palette = sheetPalette
                                    )
                                }
                            }
                        }
                    }

                    // Dual drag dock: Ungroup | Move to group
                    AnimatedVisibility(
                        visible = draggingTabId != null,
                        enter = fadeIn() + slideInVertically { it / 2 },
                        exit = fadeOut() + slideOutVertically { it / 2 }
                    ) {
                        val ungroupTint = if (isOverUngroupZone) Color(0xFFF87171) else sheetPalette.onSurfaceSubtle
                        val ungroupBg = if (isOverUngroupZone) {
                            Color(0xFFF87171).copy(alpha = 0.16f)
                        } else chipBg
                        val moveTint = if (isOverMoveGroupZone) sheetPalette.accent else sheetPalette.onSurfaceSubtle
                        val moveBg = if (isOverMoveGroupZone) {
                            sheetPalette.accent.copy(alpha = 0.16f)
                        } else chipBg

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .onGloballyPositioned { ungroupDockRect = it.boundsInWindow() }
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(ungroupBg)
                                    .border(
                                        width = if (isOverUngroupZone) 1.5.dp else 1.dp,
                                        color = if (isOverUngroupZone) Color(0xFFF87171) else sheetPalette.subtleBorder,
                                        shape = RoundedCornerShape(16.dp)
                                    )
                                    .padding(horizontal = 10.dp, vertical = 12.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    painter = painterResource(id = R.drawable.fx_ic_close_24),
                                    contentDescription = null,
                                    tint = ungroupTint,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = if (isOverUngroupZone) "Release" else "Ungroup",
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
                                    .onGloballyPositioned { moveGroupDockRect = it.boundsInWindow() }
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(moveBg)
                                    .border(
                                        width = if (isOverMoveGroupZone) 1.5.dp else 1.dp,
                                        color = if (isOverMoveGroupZone) sheetPalette.accent else sheetPalette.subtleBorder,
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
                                    text = if (isOverMoveGroupZone) "Release" else "Move to group",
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
    modifier: Modifier = Modifier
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

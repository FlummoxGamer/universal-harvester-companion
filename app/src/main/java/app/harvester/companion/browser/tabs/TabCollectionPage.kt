package app.harvester.companion.browser.tabs

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import app.harvester.companion.R
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import mozilla.components.browser.state.state.TabSessionState
import kotlin.math.hypot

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
    onResetSortToManual: () -> Unit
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

        val scope = rememberCoroutineScope()
        val density = LocalDensity.current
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
        val latestTrayItems by rememberUpdatedState(trayItems)
        val latestSortMode by rememberUpdatedState(sortMode)

        // Calm drag-to-reorder (320ms edge dwell + 580ms cooldown) & wide center-75% merge magnet, zero haptics
        var draggingKey by remember { mutableStateOf<String?>(null) }
        var dragPointerViewport by remember { mutableStateOf(Offset.Zero) }
        var dragTouchOffsetInCard by remember { mutableStateOf(Offset.Zero) }
        var dragMovedDistance by remember { mutableFloatStateOf(0f) }
        var didLiveReorder by remember { mutableStateOf(false) }
        var lastReorderAtMs by remember { mutableLongStateOf(0L) }

        var pendingMergeKey by remember { mutableStateOf<String?>(null) }
        var armedMergeTargetKey by remember { mutableStateOf<String?>(null) }
        var pendingReorderKey by remember { mutableStateOf<String?>(null) }
        var isOverTrailingEnd by remember { mutableStateOf(false) }
        var dwellJob by remember { mutableStateOf<Job?>(null) }
        var reorderDwellJob by remember { mutableStateOf<Job?>(null) }
        var autoScrollSpeed by remember { mutableFloatStateOf(0f) }

        val edgeThresholdPx = with(density) { 74.dp.toPx() }
        val minReorderDistancePx = with(density) { 12.dp.toPx() }
        val mergeEdgeRatio = 0.125f // Wide center 75% merge glow; outer 12.5% edges trigger calm dwell reorder
        val mergeHoldDelayMs = 95L
        val reorderDwellDelayMs = 320L
        val reorderCooldownMs = 580L

        // Smooth edge auto-scroll while dragging near top or bottom of Grid or List
        LaunchedEffect(draggingKey, autoScrollSpeed, isListView) {
            while (draggingKey != null && autoScrollSpeed != 0f) {
                if (isListView) {
                    listState.scrollBy(autoScrollSpeed)
                } else {
                    gridState.scrollBy(autoScrollSpeed)
                }
                delay(16L)
            }
        }

        fun cancelMergeDwell() {
            dwellJob?.cancel()
            dwellJob = null
            pendingMergeKey = null
            armedMergeTargetKey = null
        }

        fun cancelReorderDwell() {
            reorderDwellJob?.cancel()
            reorderDwellJob = null
            pendingReorderKey = null
        }

        fun cancelDwell() {
            cancelMergeDwell()
            cancelReorderDwell()
        }

        fun armDwellFor(targetKey: String, isGroupTarget: Boolean) {
            cancelReorderDwell()
            if (armedMergeTargetKey == targetKey) return
            if (pendingMergeKey == targetKey && dwellJob?.isActive == true) return
            dwellJob?.cancel()
            pendingMergeKey = targetKey
            armedMergeTargetKey = null
            val dwellMs = if (isGroupTarget) 85L else mergeHoldDelayMs
            dwellJob = scope.launch {
                delay(dwellMs)
                if (draggingKey != null && pendingMergeKey == targetKey) {
                    armedMergeTargetKey = targetKey
                }
            }
        }

        fun performLiveReorder(fromKey: String, toKey: String) {
            if (dragMovedDistance < minReorderDistancePx) return
            val now = System.currentTimeMillis()
            if (now - lastReorderAtMs < reorderCooldownMs) return
            val keys = latestTrayItems.map { it.key }.toMutableList()
            val fromIdx = keys.indexOf(fromKey)
            val toIdx = keys.indexOf(toKey)
            if (fromIdx in keys.indices && toIdx in keys.indices && fromIdx != toIdx) {
                val moved = keys.removeAt(fromIdx)
                keys.add(toIdx, moved)
                if (latestSortMode != TabSortMode.MANUAL) {
                    onResetSortToManual()
                }
                TabGroupStore.setExactTrayOrder(keys, isPrivate)
                lastReorderAtMs = now
                didLiveReorder = true
            }
        }

        fun performMoveToEnd(fromKey: String) {
            if (dragMovedDistance < minReorderDistancePx) return
            val now = System.currentTimeMillis()
            if (now - lastReorderAtMs < reorderCooldownMs) return
            val keys = latestTrayItems.map { it.key }.toMutableList()
            val fromIdx = keys.indexOf(fromKey)
            if (fromIdx in 0 until keys.lastIndex) {
                val moved = keys.removeAt(fromIdx)
                keys.add(moved)
                if (latestSortMode != TabSortMode.MANUAL) {
                    onResetSortToManual()
                }
                TabGroupStore.setExactTrayOrder(keys, isPrivate)
                lastReorderAtMs = now
                didLiveReorder = true
            }
        }

        fun armReorderDwellFor(fromKey: String, toKey: String) {
            cancelMergeDwell()
            if (dragMovedDistance < minReorderDistancePx) return
            if (pendingReorderKey == toKey && reorderDwellJob?.isActive == true) return
            reorderDwellJob?.cancel()
            pendingReorderKey = toKey
            reorderDwellJob = scope.launch {
                val elapsed = System.currentTimeMillis() - lastReorderAtMs
                val waitMs = maxOf(reorderDwellDelayMs, (reorderCooldownMs - elapsed).coerceAtLeast(0L))
                delay(waitMs)
                if (draggingKey == fromKey && pendingReorderKey == toKey) {
                    pendingReorderKey = null
                    performLiveReorder(fromKey, toKey)
                }
            }
        }

        fun armTrailingEndReorder(fromKey: String) {
            cancelMergeDwell()
            if (dragMovedDistance < minReorderDistancePx) return
            if (pendingReorderKey == "__end__" && reorderDwellJob?.isActive == true) return
            reorderDwellJob?.cancel()
            pendingReorderKey = "__end__"
            reorderDwellJob = scope.launch {
                val elapsed = System.currentTimeMillis() - lastReorderAtMs
                val waitMs = maxOf(reorderDwellDelayMs, (reorderCooldownMs - elapsed).coerceAtLeast(0L))
                delay(waitMs)
                if (draggingKey == fromKey && pendingReorderKey == "__end__") {
                    pendingReorderKey = null
                    performMoveToEnd(fromKey)
                }
            }
        }

        fun commitDropMerge(dragKey: String, armedTarget: String) {
            when {
                dragKey.startsWith("tab_") && armedTarget.startsWith("grp_") -> {
                    val grpId = armedTarget.removePrefix("grp_")
                    val tabId = dragKey.removePrefix("tab_")
                    actions.onAddTabsToGroup(grpId, listOf(tabId))
                }
                dragKey.startsWith("tab_") && armedTarget.startsWith("tab_") -> {
                    val otherTabId = armedTarget.removePrefix("tab_")
                    val tabId = dragKey.removePrefix("tab_")
                    onRequestMergeCreateGroup(listOf(otherTabId, tabId), isPrivate)
                }
                dragKey.startsWith("grp_") && armedTarget.startsWith("grp_") -> {
                    val srcGrpId = dragKey.removePrefix("grp_")
                    val dstGrpId = armedTarget.removePrefix("grp_")
                    actions.onMergeGroups(srcGrpId, dstGrpId)
                }
                dragKey.startsWith("grp_") && armedTarget.startsWith("tab_") -> {
                    val srcGrpId = dragKey.removePrefix("grp_")
                    val targetTabId = armedTarget.removePrefix("tab_")
                    actions.onAddTabsToGroup(srcGrpId, listOf(targetTabId))
                }
            }
        }

        fun Modifier.trayCardDragModifier(itemKey: String, canMergeIntoOthers: Boolean): Modifier {
            if (isMultiSelect) return this
            return this.pointerInput(itemKey, isPrivate, canMergeIntoOthers) {
                detectDragGesturesAfterLongPress(
                    onDragStart = { downOffset ->
                        val visibleInfo = gridState.layoutInfo.visibleItemsInfo
                            .firstOrNull { it.key == itemKey }
                        dragTouchOffsetInCard = downOffset
                        dragPointerViewport = if (visibleInfo != null) {
                            Offset(
                                visibleInfo.offset.x.toFloat() + downOffset.x,
                                visibleInfo.offset.y.toFloat() + downOffset.y
                            )
                        } else downOffset

                        draggingKey = itemKey
                        dragMovedDistance = 0f
                        didLiveReorder = false
                        isOverTrailingEnd = false
                        autoScrollSpeed = 0f
                        cancelDwell()
                    },
                    onDragCancel = {
                        draggingKey = null
                        dragMovedDistance = 0f
                        didLiveReorder = false
                        isOverTrailingEnd = false
                        autoScrollSpeed = 0f
                        cancelDwell()
                    },
                    onDragEnd = {
                        val armedTarget = armedMergeTargetKey
                        val droppedAtEnd = isOverTrailingEnd
                        val moved = dragMovedDistance
                        val reordered = didLiveReorder

                        cancelDwell()
                        draggingKey = null
                        dragMovedDistance = 0f
                        didLiveReorder = false
                        isOverTrailingEnd = false
                        autoScrollSpeed = 0f

                        when {
                            canMergeIntoOthers && armedTarget != null -> {
                                commitDropMerge(itemKey, armedTarget)
                            }
                            droppedAtEnd -> {
                                performMoveToEnd(itemKey)
                            }
                            !reordered && moved < 26f -> {
                                if (itemKey.startsWith("tab_")) {
                                    contextMenuTabId = itemKey.removePrefix("tab_")
                                } else if (itemKey.startsWith("grp_")) {
                                    contextMenuGroupId = itemKey.removePrefix("grp_")
                                }
                            }
                        }
                    },
                    onDrag = { change, dragAmount ->
                        change.consume()
                        dragPointerViewport += dragAmount
                        val stepDist = hypot(dragAmount.x, dragAmount.y)
                        dragMovedDistance += stepDist

                        val pointerViewport = dragPointerViewport
                        val layoutInfo = gridState.layoutInfo
                        val vpStart = layoutInfo.viewportStartOffset.toFloat()
                        val vpEnd = layoutInfo.viewportEndOffset.toFloat()

                        // Edge auto-scroll
                        autoScrollSpeed = when {
                            pointerViewport.y < vpStart + edgeThresholdPx -> -18f
                            pointerViewport.y > vpEnd - edgeThresholdPx -> 18f
                            else -> 0f
                        }

                        // Detect coordinate space past/right of last tray item so dropping at the end works without visible placeholder UI
                        val lastTrayKey = latestTrayItems.lastOrNull()?.key
                        val lastTrayInfo = layoutInfo.visibleItemsInfo.lastOrNull { info ->
                            val key = info.key as? String ?: return@lastOrNull false
                            key.startsWith("tab_") || key.startsWith("grp_")
                        }
                        val pastLastTrayCard = lastTrayInfo != null &&
                            lastTrayInfo.key == lastTrayKey &&
                            lastTrayInfo.key != itemKey &&
                            run {
                                val lastTop = lastTrayInfo.offset.y.toFloat()
                                val lastBottom = lastTop + lastTrayInfo.size.height.toFloat()
                                val lastRight = lastTrayInfo.offset.x.toFloat() + lastTrayInfo.size.width.toFloat()
                                val belowLastRow = pointerViewport.y > lastBottom - (lastTrayInfo.size.height * 0.12f)
                                val rightOfLastOnRow = pointerViewport.y in lastTop..lastBottom &&
                                    pointerViewport.x > lastRight
                                belowLastRow || rightOfLastOnRow
                            }

                        if (pastLastTrayCard) {
                            isOverTrailingEnd = true
                            armTrailingEndReorder(itemKey)
                            return@detectDragGesturesAfterLongPress
                        }
                        isOverTrailingEnd = false

                        // Hit-test directly against real-time LazyGridState viewport items
                        val hoveredItem = layoutInfo.visibleItemsInfo.firstOrNull { info ->
                            val key = info.key as? String ?: return@firstOrNull false
                            if (key == itemKey) return@firstOrNull false
                            if (!key.startsWith("tab_") && !key.startsWith("grp_")) return@firstOrNull false
                            val left = info.offset.x.toFloat()
                            val top = info.offset.y.toFloat()
                            pointerViewport.x in left..(left + info.size.width) &&
                                pointerViewport.y in top..(top + info.size.height)
                        }

                        if (hoveredItem == null) {
                            cancelDwell()
                            return@detectDragGesturesAfterLongPress
                        }

                        val targetKey = hoveredItem.key as String
                        val left = hoveredItem.offset.x.toFloat()
                        val top = hoveredItem.offset.y.toFloat()
                        val width = hoveredItem.size.width.toFloat().coerceAtLeast(1f)
                        val height = hoveredItem.size.height.toFloat().coerceAtLeast(1f)

                        if (canMergeIntoOthers) {
                            val padX = width * mergeEdgeRatio
                            val padY = height * mergeEdgeRatio
                            val inCenterMagnet = pointerViewport.x in (left + padX)..(left + width - padX) &&
                                pointerViewport.y in (top + padY)..(top + height - padY)
                            if (inCenterMagnet) {
                                armDwellFor(targetKey, isGroupTarget = targetKey.startsWith("grp_"))
                            } else {
                                armReorderDwellFor(itemKey, targetKey)
                            }
                        } else {
                            armReorderDwellFor(itemKey, targetKey)
                        }
                    }
                )
            }
        }

        fun Modifier.trayListDragModifier(itemKey: String, canMergeIntoOthers: Boolean): Modifier {
            if (isMultiSelect) return this
            return this.pointerInput(itemKey, isPrivate, canMergeIntoOthers) {
                detectDragGesturesAfterLongPress(
                    onDragStart = { downOffset ->
                        val visibleInfo = listState.layoutInfo.visibleItemsInfo
                            .firstOrNull { it.key == itemKey }
                        dragTouchOffsetInCard = downOffset
                        dragPointerViewport = if (visibleInfo != null) {
                            Offset(
                                downOffset.x,
                                visibleInfo.offset.toFloat() + downOffset.y
                            )
                        } else downOffset

                        draggingKey = itemKey
                        dragMovedDistance = 0f
                        didLiveReorder = false
                        isOverTrailingEnd = false
                        autoScrollSpeed = 0f
                        cancelDwell()
                    },
                    onDragCancel = {
                        draggingKey = null
                        dragMovedDistance = 0f
                        didLiveReorder = false
                        isOverTrailingEnd = false
                        autoScrollSpeed = 0f
                        cancelDwell()
                    },
                    onDragEnd = {
                        val armedTarget = armedMergeTargetKey
                        val droppedAtEnd = isOverTrailingEnd
                        val moved = dragMovedDistance
                        val reordered = didLiveReorder

                        cancelDwell()
                        draggingKey = null
                        dragMovedDistance = 0f
                        didLiveReorder = false
                        isOverTrailingEnd = false
                        autoScrollSpeed = 0f

                        when {
                            canMergeIntoOthers && armedTarget != null -> {
                                commitDropMerge(itemKey, armedTarget)
                            }
                            droppedAtEnd -> {
                                performMoveToEnd(itemKey)
                            }
                            !reordered && moved < 26f -> {
                                if (itemKey.startsWith("tab_")) {
                                    contextMenuTabId = itemKey.removePrefix("tab_")
                                } else if (itemKey.startsWith("grp_")) {
                                    contextMenuGroupId = itemKey.removePrefix("grp_")
                                }
                            }
                        }
                    },
                    onDrag = { change, dragAmount ->
                        change.consume()
                        dragPointerViewport += dragAmount
                        val stepDist = hypot(dragAmount.x, dragAmount.y)
                        dragMovedDistance += stepDist

                        val pointerY = dragPointerViewport.y
                        val layoutInfo = listState.layoutInfo
                        val vpStart = layoutInfo.viewportStartOffset.toFloat()
                        val vpEnd = layoutInfo.viewportEndOffset.toFloat()

                        autoScrollSpeed = when {
                            pointerY < vpStart + edgeThresholdPx -> -16f
                            pointerY > vpEnd - edgeThresholdPx -> 16f
                            else -> 0f
                        }

                        val lastTrayKey = latestTrayItems.lastOrNull()?.key
                        val lastTrayInfo = layoutInfo.visibleItemsInfo.lastOrNull { info ->
                            val key = info.key as? String ?: return@lastOrNull false
                            key.startsWith("tab_") || key.startsWith("grp_")
                        }
                        val pastLastRow = lastTrayInfo != null &&
                            lastTrayInfo.key == lastTrayKey &&
                            lastTrayInfo.key != itemKey &&
                            pointerY > (lastTrayInfo.offset.toFloat() + lastTrayInfo.size.toFloat() * 0.85f)

                        if (pastLastRow) {
                            isOverTrailingEnd = true
                            armTrailingEndReorder(itemKey)
                            return@detectDragGesturesAfterLongPress
                        }
                        isOverTrailingEnd = false

                        val hoveredItem = layoutInfo.visibleItemsInfo.firstOrNull { info ->
                            val key = info.key as? String ?: return@firstOrNull false
                            if (key == itemKey) return@firstOrNull false
                            if (!key.startsWith("tab_") && !key.startsWith("grp_")) return@firstOrNull false
                            val top = info.offset.toFloat()
                            pointerY in top..(top + info.size)
                        }

                        if (hoveredItem == null) {
                            cancelDwell()
                            return@detectDragGesturesAfterLongPress
                        }

                        val targetKey = hoveredItem.key as String
                        val top = hoveredItem.offset.toFloat()
                        val height = hoveredItem.size.toFloat().coerceAtLeast(1f)

                        if (canMergeIntoOthers) {
                            val padY = height * mergeEdgeRatio
                            val inCenter = pointerY in (top + padY)..(top + height - padY)
                            if (inCenter) {
                                armDwellFor(targetKey, isGroupTarget = targetKey.startsWith("grp_"))
                            } else {
                                armReorderDwellFor(itemKey, targetKey)
                            }
                        } else {
                            armReorderDwellFor(itemKey, targetKey)
                        }
                    }
                )
            }
        }

        if (isListView) {
            LazyColumn(
                state = listState,
                userScrollEnabled = draggingKey == null,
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
                            onSelect = actions.onSelectTab,
                            onUnpin = actions.onTogglePinTab,
                            onClose = actions.onCloseTab
                        )
                    }
                }

                items(trayItems, key = { it.key }) { item ->
                    val isDraggingThis = draggingKey == item.key
                    val isArmedDropTarget = armedMergeTargetKey == item.key
                    val isReorderTarget = pendingReorderKey == item.key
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

                    when (item) {
                        is TrayItem.GroupCardItem -> {
                            Box(
                                modifier = Modifier
                                    .then(if (!isDraggingThis) Modifier.animateItem() else Modifier)
                                    .zIndex(if (isDraggingThis) 12f else 0f)
                                    .graphicsLayer {
                                        if (isDraggingThis) {
                                            val curInfo = listState.layoutInfo.visibleItemsInfo
                                                .firstOrNull { it.key == item.key }
                                            if (curInfo != null) {
                                                val desiredTop = dragPointerViewport.y - dragTouchOffsetInCard.y
                                                translationY = desiredTop - curInfo.offset.toFloat()
                                            }
                                            alpha = 0.94f
                                        }
                                        scaleX = rowScale
                                        scaleY = rowScale
                                    }
                                    .trayListDragModifier(itemKey = item.key, canMergeIntoOthers = true)
                            ) {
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
                                    onDismissContextMenu = { contextMenuGroupId = null }
                                )
                            }
                        }
                        is TrayItem.SingleTabItem -> {
                            val tab = item.tab
                            Box(
                                modifier = Modifier
                                    .then(if (!isDraggingThis) Modifier.animateItem() else Modifier)
                                    .zIndex(if (isDraggingThis) 12f else 0f)
                                    .graphicsLayer {
                                        if (isDraggingThis) {
                                            val curInfo = listState.layoutInfo.visibleItemsInfo
                                                .firstOrNull { it.key == item.key }
                                            if (curInfo != null) {
                                                val desiredTop = dragPointerViewport.y - dragTouchOffsetInCard.y
                                                translationY = desiredTop - curInfo.offset.toFloat()
                                            }
                                            alpha = 0.94f
                                        }
                                        scaleX = rowScale
                                        scaleY = rowScale
                                    }
                                    .trayListDragModifier(itemKey = item.key, canMergeIntoOthers = true)
                            ) {
                                SwipeToCloseTabBox(
                                    enabled = !isMultiSelect && draggingKey == null,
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
                                        onDismissContextMenu = { contextMenuTabId = null },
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
                            onToggleExpand = { inactiveExpanded = !inactiveExpanded },
                            onSelectTab = actions.onSelectTab,
                            onCloseTab = actions.onCloseTab,
                            onCloseAllInactive = onCloseAllInactive
                        )
                    }
                }
            }
        } else {
            LazyVerticalGrid(
                state = gridState,
                columns = GridCells.Fixed(gridColumns),
                userScrollEnabled = draggingKey == null,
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
                            onSelect = actions.onSelectTab,
                            onUnpin = actions.onTogglePinTab,
                            onClose = actions.onCloseTab
                        )
                    }
                }

                items(trayItems, key = { it.key }) { item ->
                    val isDraggingThis = draggingKey == item.key
                    val isArmedDropTarget = armedMergeTargetKey == item.key
                    val isReorderTarget = pendingReorderKey == item.key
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

                    when (item) {
                        is TrayItem.GroupCardItem -> {
                            Box(
                                modifier = Modifier
                                    .then(if (!isDraggingThis) Modifier.animateItem() else Modifier)
                                    .zIndex(if (isDraggingThis) 12f else 0f)
                                    .graphicsLayer {
                                        if (isDraggingThis) {
                                            val curInfo = gridState.layoutInfo.visibleItemsInfo
                                                .firstOrNull { it.key == item.key }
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
                                    .trayCardDragModifier(itemKey = item.key, canMergeIntoOthers = true)
                            ) {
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
                                    onDismissContextMenu = { contextMenuGroupId = null }
                                )
                            }
                        }

                        is TrayItem.SingleTabItem -> {
                            val tab = item.tab
                            Box(
                                modifier = Modifier
                                    .then(if (!isDraggingThis) Modifier.animateItem() else Modifier)
                                    .zIndex(if (isDraggingThis) 12f else 0f)
                                    .graphicsLayer {
                                        if (isDraggingThis) {
                                            val curInfo = gridState.layoutInfo.visibleItemsInfo
                                                .firstOrNull { it.key == item.key }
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
                                    .trayCardDragModifier(itemKey = item.key, canMergeIntoOthers = true)
                            ) {
                                SwipeToCloseTabBox(
                                    enabled = !isMultiSelect && draggingKey == null,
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
                                        onDismissContextMenu = { contextMenuTabId = null },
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
                            onToggleExpand = { inactiveExpanded = !inactiveExpanded },
                            onSelectTab = actions.onSelectTab,
                            onCloseTab = actions.onCloseTab,
                            onCloseAllInactive = onCloseAllInactive
                        )
                    }
                }
            }
        }
    }
}

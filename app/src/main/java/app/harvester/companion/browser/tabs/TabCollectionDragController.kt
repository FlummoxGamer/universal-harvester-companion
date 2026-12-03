package app.harvester.companion.browser.tabs

import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.hypot

/**
 * Coordinates tray drag-to-reorder, edge auto-scroll, trailing-end drop, and
 * center-75% merge-to-group dwell gestures for both grid and list tab layouts.
 */
@Stable
internal class TabCollectionDragController(
    private val isPrivate: Boolean,
    private val scope: CoroutineScope,
    private val edgeThresholdPx: Float,
    private val minReorderDistancePx: Float,
    private val trayItemsProvider: () -> List<TrayItem>,
    private val sortModeProvider: () -> TabSortMode,
    private val onAddTabsToGroup: (String, List<String>) -> Unit,
    private val onMergeGroups: (String, String) -> Unit,
    private val onRequestMergeCreateGroup: (List<String>, Boolean) -> Unit,
    private val onResetSortToManual: () -> Unit,
    private val onOpenTabContextMenu: (String) -> Unit,
    private val onOpenGroupContextMenu: (String) -> Unit,
) {
    companion object {
        private const val MERGE_EDGE_RATIO = 0.125f
        private const val MERGE_HOLD_DELAY_MS = 95L
        private const val REORDER_DWELL_DELAY_MS = 320L
        private const val REORDER_COOLDOWN_MS = 580L
    }

    var draggingKey by mutableStateOf<String?>(null)
        private set
    var dragPointerViewport by mutableStateOf(Offset.Zero)
        private set
    var dragTouchOffsetInCard by mutableStateOf(Offset.Zero)
        private set
    var armedMergeTargetKey by mutableStateOf<String?>(null)
        private set
    var pendingReorderKey by mutableStateOf<String?>(null)
        private set
    var autoScrollSpeed by mutableFloatStateOf(0f)
        private set

    private var dragMovedDistance by mutableFloatStateOf(0f)
    private var didLiveReorder by mutableStateOf(false)
    private var lastReorderAtMs by mutableLongStateOf(0L)
    private var pendingMergeKey by mutableStateOf<String?>(null)
    private var isOverTrailingEnd by mutableStateOf(false)
    private var dwellJob: Job? = null
    private var reorderDwellJob: Job? = null

    fun gridDragModifier(
        itemKey: String,
        isMultiSelect: Boolean,
        canMergeIntoOthers: Boolean,
        gridState: LazyGridState,
    ): Modifier {
        if (isMultiSelect) return Modifier
        return Modifier.pointerInput(itemKey, isPrivate, canMergeIntoOthers) {
            detectDragGesturesAfterLongPress(
                onDragStart = { downOffset ->
                    val visibleInfo = gridState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == itemKey }
                    val initialPtr = if (visibleInfo != null) {
                        Offset(
                            visibleInfo.offset.x.toFloat() + downOffset.x,
                            visibleInfo.offset.y.toFloat() + downOffset.y
                        )
                    } else downOffset
                    startDrag(itemKey, downOffset, initialPtr)
                },
                onDragCancel = { resetDragState() },
                onDragEnd = { finishDrag(itemKey, canMergeIntoOthers) },
                onDrag = { change, dragAmount ->
                    change.consume()
                    handleGridDrag(itemKey, dragAmount, canMergeIntoOthers, gridState)
                }
            )
        }
    }

    fun listDragModifier(
        itemKey: String,
        isMultiSelect: Boolean,
        canMergeIntoOthers: Boolean,
        listState: LazyListState,
    ): Modifier {
        if (isMultiSelect) return Modifier
        return Modifier.pointerInput(itemKey, isPrivate, canMergeIntoOthers) {
            detectDragGesturesAfterLongPress(
                onDragStart = { downOffset ->
                    val visibleInfo = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == itemKey }
                    val initialPtr = if (visibleInfo != null) {
                        Offset(downOffset.x, visibleInfo.offset.toFloat() + downOffset.y)
                    } else downOffset
                    startDrag(itemKey, downOffset, initialPtr)
                },
                onDragCancel = { resetDragState() },
                onDragEnd = { finishDrag(itemKey, canMergeIntoOthers) },
                onDrag = { change, dragAmount ->
                    change.consume()
                    handleListDrag(itemKey, dragAmount, canMergeIntoOthers, listState)
                }
            )
        }
    }

    private fun startDrag(itemKey: String, downOffset: Offset, initialPointerViewport: Offset) {
        dragTouchOffsetInCard = downOffset
        dragPointerViewport = initialPointerViewport
        draggingKey = itemKey
        dragMovedDistance = 0f
        didLiveReorder = false
        isOverTrailingEnd = false
        autoScrollSpeed = 0f
        cancelDwell()
    }

    private fun resetDragState() {
        cancelDwell()
        draggingKey = null
        dragMovedDistance = 0f
        didLiveReorder = false
        isOverTrailingEnd = false
        autoScrollSpeed = 0f
    }

    private fun finishDrag(itemKey: String, canMergeIntoOthers: Boolean) {
        val armedTarget = armedMergeTargetKey
        val droppedAtEnd = isOverTrailingEnd
        val moved = dragMovedDistance
        val reordered = didLiveReorder
        resetDragState()

        when {
            canMergeIntoOthers && armedTarget != null -> commitDropMerge(itemKey, armedTarget)
            droppedAtEnd -> performMoveToEnd(itemKey)
            !reordered && moved < 26f -> {
                if (itemKey.startsWith("tab_")) {
                    onOpenTabContextMenu(itemKey.removePrefix("tab_"))
                } else if (itemKey.startsWith("grp_")) {
                    onOpenGroupContextMenu(itemKey.removePrefix("grp_"))
                }
            }
        }
    }

    private fun handleGridDrag(
        itemKey: String,
        dragAmount: Offset,
        canMergeIntoOthers: Boolean,
        gridState: LazyGridState,
    ) {
        dragPointerViewport += dragAmount
        dragMovedDistance += hypot(dragAmount.x, dragAmount.y)

        val pointerViewport = dragPointerViewport
        val layoutInfo = gridState.layoutInfo
        val vpStart = layoutInfo.viewportStartOffset.toFloat()
        val vpEnd = layoutInfo.viewportEndOffset.toFloat()

        autoScrollSpeed = when {
            pointerViewport.y < vpStart + edgeThresholdPx -> -18f
            pointerViewport.y > vpEnd - edgeThresholdPx -> 18f
            else -> 0f
        }

        val lastTrayKey = trayItemsProvider().lastOrNull()?.key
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
                val rightOfLastOnRow = pointerViewport.y in lastTop..lastBottom && pointerViewport.x > lastRight
                belowLastRow || rightOfLastOnRow
            }

        if (pastLastTrayCard) {
            isOverTrailingEnd = true
            armTrailingEndReorder(itemKey)
            return
        }
        isOverTrailingEnd = false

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
            return
        }

        val targetKey = hoveredItem.key as String
        val left = hoveredItem.offset.x.toFloat()
        val top = hoveredItem.offset.y.toFloat()
        val width = hoveredItem.size.width.toFloat().coerceAtLeast(1f)
        val height = hoveredItem.size.height.toFloat().coerceAtLeast(1f)

        if (canMergeIntoOthers) {
            val padX = width * MERGE_EDGE_RATIO
            val padY = height * MERGE_EDGE_RATIO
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

    private fun handleListDrag(
        itemKey: String,
        dragAmount: Offset,
        canMergeIntoOthers: Boolean,
        listState: LazyListState,
    ) {
        dragPointerViewport += dragAmount
        dragMovedDistance += hypot(dragAmount.x, dragAmount.y)

        val pointerY = dragPointerViewport.y
        val layoutInfo = listState.layoutInfo
        val vpStart = layoutInfo.viewportStartOffset.toFloat()
        val vpEnd = layoutInfo.viewportEndOffset.toFloat()

        autoScrollSpeed = when {
            pointerY < vpStart + edgeThresholdPx -> -16f
            pointerY > vpEnd - edgeThresholdPx -> 16f
            else -> 0f
        }

        val lastTrayKey = trayItemsProvider().lastOrNull()?.key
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
            return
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
            return
        }

        val targetKey = hoveredItem.key as String
        val top = hoveredItem.offset.toFloat()
        val height = hoveredItem.size.toFloat().coerceAtLeast(1f)

        if (canMergeIntoOthers) {
            val padY = height * MERGE_EDGE_RATIO
            if (pointerY in (top + padY)..(top + height - padY)) {
                armDwellFor(targetKey, isGroupTarget = targetKey.startsWith("grp_"))
            } else {
                armReorderDwellFor(itemKey, targetKey)
            }
        } else {
            armReorderDwellFor(itemKey, targetKey)
        }
    }

    private fun cancelMergeDwell() {
        dwellJob?.cancel()
        dwellJob = null
        pendingMergeKey = null
        armedMergeTargetKey = null
    }

    private fun cancelReorderDwell() {
        reorderDwellJob?.cancel()
        reorderDwellJob = null
        pendingReorderKey = null
    }

    private fun cancelDwell() {
        cancelMergeDwell()
        cancelReorderDwell()
    }

    private fun armDwellFor(targetKey: String, isGroupTarget: Boolean) {
        cancelReorderDwell()
        if (armedMergeTargetKey == targetKey) return
        if (pendingMergeKey == targetKey && dwellJob?.isActive == true) return
        dwellJob?.cancel()
        pendingMergeKey = targetKey
        armedMergeTargetKey = null
        val dwellMs = if (isGroupTarget) 85L else MERGE_HOLD_DELAY_MS
        dwellJob = scope.launch {
            delay(dwellMs)
            if (draggingKey != null && pendingMergeKey == targetKey) {
                armedMergeTargetKey = targetKey
            }
        }
    }

    private fun performLiveReorder(fromKey: String, toKey: String) {
        if (dragMovedDistance < minReorderDistancePx) return
        val now = System.currentTimeMillis()
        if (now - lastReorderAtMs < REORDER_COOLDOWN_MS) return
        val keys = trayItemsProvider().map { it.key }.toMutableList()
        val fromIdx = keys.indexOf(fromKey)
        val toIdx = keys.indexOf(toKey)
        if (fromIdx in keys.indices && toIdx in keys.indices && fromIdx != toIdx) {
            val moved = keys.removeAt(fromIdx)
            keys.add(toIdx, moved)
            if (sortModeProvider() != TabSortMode.MANUAL) onResetSortToManual()
            TabGroupStore.setExactTrayOrder(keys, isPrivate)
            lastReorderAtMs = now
            didLiveReorder = true
        }
    }

    private fun performMoveToEnd(fromKey: String) {
        if (dragMovedDistance < minReorderDistancePx) return
        val now = System.currentTimeMillis()
        if (now - lastReorderAtMs < REORDER_COOLDOWN_MS) return
        val keys = trayItemsProvider().map { it.key }.toMutableList()
        val fromIdx = keys.indexOf(fromKey)
        if (fromIdx in 0 until keys.lastIndex) {
            val moved = keys.removeAt(fromIdx)
            keys.add(moved)
            if (sortModeProvider() != TabSortMode.MANUAL) onResetSortToManual()
            TabGroupStore.setExactTrayOrder(keys, isPrivate)
            lastReorderAtMs = now
            didLiveReorder = true
        }
    }

    private fun armReorderDwellFor(fromKey: String, toKey: String) {
        cancelMergeDwell()
        if (dragMovedDistance < minReorderDistancePx) return
        if (pendingReorderKey == toKey && reorderDwellJob?.isActive == true) return
        reorderDwellJob?.cancel()
        pendingReorderKey = toKey
        reorderDwellJob = scope.launch {
            val elapsed = System.currentTimeMillis() - lastReorderAtMs
            val waitMs = maxOf(REORDER_DWELL_DELAY_MS, (REORDER_COOLDOWN_MS - elapsed).coerceAtLeast(0L))
            delay(waitMs)
            if (draggingKey == fromKey && pendingReorderKey == toKey) {
                pendingReorderKey = null
                performLiveReorder(fromKey, toKey)
            }
        }
    }

    private fun armTrailingEndReorder(fromKey: String) {
        cancelMergeDwell()
        if (dragMovedDistance < minReorderDistancePx) return
        if (pendingReorderKey == "__end__" && reorderDwellJob?.isActive == true) return
        reorderDwellJob?.cancel()
        pendingReorderKey = "__end__"
        reorderDwellJob = scope.launch {
            val elapsed = System.currentTimeMillis() - lastReorderAtMs
            val waitMs = maxOf(REORDER_DWELL_DELAY_MS, (REORDER_COOLDOWN_MS - elapsed).coerceAtLeast(0L))
            delay(waitMs)
            if (draggingKey == fromKey && pendingReorderKey == "__end__") {
                pendingReorderKey = null
                performMoveToEnd(fromKey)
            }
        }
    }

    private fun commitDropMerge(dragKey: String, armedTarget: String) {
        when {
            dragKey.startsWith("tab_") && armedTarget.startsWith("grp_") -> {
                onAddTabsToGroup(armedTarget.removePrefix("grp_"), listOf(dragKey.removePrefix("tab_")))
            }
            dragKey.startsWith("tab_") && armedTarget.startsWith("tab_") -> {
                onRequestMergeCreateGroup(
                    listOf(armedTarget.removePrefix("tab_"), dragKey.removePrefix("tab_")),
                    isPrivate,
                )
            }
            dragKey.startsWith("grp_") && armedTarget.startsWith("grp_") -> {
                onMergeGroups(dragKey.removePrefix("grp_"), armedTarget.removePrefix("grp_"))
            }
            dragKey.startsWith("grp_") && armedTarget.startsWith("tab_") -> {
                onAddTabsToGroup(dragKey.removePrefix("grp_"), listOf(armedTarget.removePrefix("tab_")))
            }
        }
    }
}

@Composable
internal fun rememberTabCollectionDragController(
    isPrivate: Boolean,
    isListView: Boolean,
    gridState: LazyGridState,
    listState: LazyListState,
    trayItems: List<TrayItem>,
    sortMode: TabSortMode,
    actions: TabsTrayActions,
    onRequestMergeCreateGroup: (List<String>, Boolean) -> Unit,
    onResetSortToManual: () -> Unit,
    onOpenTabContextMenu: (String) -> Unit,
    onOpenGroupContextMenu: (String) -> Unit,
): TabCollectionDragController {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val edgeThresholdPx = with(density) { 74.dp.toPx() }
    val minReorderDistancePx = with(density) { 12.dp.toPx() }
    val latestItems by rememberUpdatedState(trayItems)
    val latestSort by rememberUpdatedState(sortMode)
    val latestActions by rememberUpdatedState(actions)
    val latestMergeCreate by rememberUpdatedState(onRequestMergeCreateGroup)
    val latestResetSort by rememberUpdatedState(onResetSortToManual)
    val latestOpenTabMenu by rememberUpdatedState(onOpenTabContextMenu)
    val latestOpenGroupMenu by rememberUpdatedState(onOpenGroupContextMenu)

    val controller = remember(isPrivate, edgeThresholdPx, minReorderDistancePx) {
        TabCollectionDragController(
            isPrivate = isPrivate,
            scope = scope,
            edgeThresholdPx = edgeThresholdPx,
            minReorderDistancePx = minReorderDistancePx,
            trayItemsProvider = { latestItems },
            sortModeProvider = { latestSort },
            onAddTabsToGroup = { gid, tids -> latestActions.onAddTabsToGroup(gid, tids) },
            onMergeGroups = { src, dst -> latestActions.onMergeGroups(src, dst) },
            onRequestMergeCreateGroup = { ids, priv -> latestMergeCreate(ids, priv) },
            onResetSortToManual = { latestResetSort() },
            onOpenTabContextMenu = { tid -> latestOpenTabMenu(tid) },
            onOpenGroupContextMenu = { gid -> latestOpenGroupMenu(gid) },
        )
    }

    LaunchedEffect(controller.draggingKey, controller.autoScrollSpeed, isListView) {
        while (controller.draggingKey != null && controller.autoScrollSpeed != 0f) {
            if (isListView) {
                listState.scrollBy(controller.autoScrollSpeed)
            } else {
                gridState.scrollBy(controller.autoScrollSpeed)
            }
            delay(16L)
        }
    }

    return controller
}

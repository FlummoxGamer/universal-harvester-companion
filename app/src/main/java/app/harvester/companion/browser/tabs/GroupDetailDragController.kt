package app.harvester.companion.browser.tabs

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import mozilla.components.browser.state.state.TabSessionState
import kotlin.math.hypot

/**
 * Coordinates long-press drag reorder, center-hold split-group dwell, trailing-end drop,
 * and dual bottom-dock (Ungroup / Move to group) hit-testing inside [GroupDetailSheet].
 */
@Stable
internal class GroupDetailDragController(
    private val groupId: String,
    private val isPrivate: Boolean,
    private val scope: CoroutineScope,
    private val minReorderDistancePx: Float,
    private val membersProvider: () -> List<TabSessionState>,
    private val onReorderMembers: (String, List<String>) -> Unit,
    private val onRemoveFromGroup: (String) -> Unit,
    private val onMoveTabToGroup: (TabSessionState) -> Unit,
    private val onRequestMergeCreateGroup: (List<String>, Boolean) -> Unit,
    private val onOpenContextMenu: (String) -> Unit,
    private val onDismissSheet: () -> Unit,
) {
    companion object {
        private const val MERGE_EDGE_RATIO = 0.125f
        private const val MERGE_HOLD_DELAY_MS = 95L
        private const val REORDER_DWELL_DELAY_MS = 320L
        private const val REORDER_COOLDOWN_MS = 580L
    }

    var containerTopLeftWindow by mutableStateOf(Offset.Zero)
    var ungroupDockRect by mutableStateOf<Rect?>(null)
    var moveGroupDockRect by mutableStateOf<Rect?>(null)

    var draggingTabId by mutableStateOf<String?>(null)
        private set
    var dragPointerViewport by mutableStateOf(Offset.Zero)
        private set
    var dragTouchOffsetInCard by mutableStateOf(Offset.Zero)
        private set

    var pendingMergeTabId by mutableStateOf<String?>(null)
        private set
    var armedMergeTargetId by mutableStateOf<String?>(null)
        private set
    var pendingReorderTabId by mutableStateOf<String?>(null)
        private set
    var isOverTrailingEnd by mutableStateOf(false)
        private set
    var isOverUngroupZone by mutableStateOf(false)
        private set
    var isOverMoveGroupZone by mutableStateOf(false)
        private set

    private var dragMovedDistance by mutableFloatStateOf(0f)
    private var didLiveReorder by mutableStateOf(false)
    private var lastReorderAtMs by mutableLongStateOf(0L)
    private var dwellJob: Job? = null
    private var reorderDwellJob: Job? = null

    fun startDrag(tabId: String, downOffset: Offset, initialPointerViewport: Offset) {
        dragTouchOffsetInCard = downOffset
        dragPointerViewport = initialPointerViewport
        draggingTabId = tabId
        dragMovedDistance = 0f
        didLiveReorder = false
        isOverTrailingEnd = false
        isOverUngroupZone = false
        isOverMoveGroupZone = false
        cancelDwell()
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

    fun finishDrag(tab: TabSessionState) {
        val armedTarget = armedMergeTargetId
        val moved = dragMovedDistance
        val reordered = didLiveReorder
        val droppedEnd = isOverTrailingEnd
        val shouldUngroup = isOverUngroupZone
        val shouldMoveGroup = isOverMoveGroupZone
        clearDragState()
        when {
            shouldUngroup -> {
                onRemoveFromGroup(tab.id)
                if (membersProvider().size <= 1) onDismissSheet()
            }
            shouldMoveGroup -> onMoveTabToGroup(tab)
            armedTarget != null -> onRequestMergeCreateGroup(listOf(armedTarget, tab.id), isPrivate)
            droppedEnd -> performMemberMoveToEnd(tab.id)
            !reordered && moved < 26f -> onOpenContextMenu(tab.id)
        }
    }

    fun handleListDrag(tabId: String, dragAmount: Offset, listState: LazyListState) {
        dragPointerViewport += dragAmount
        dragMovedDistance += hypot(dragAmount.x, dragAmount.y)

        if (updateBottomDockHitZones(dragPointerViewport)) {
            cancelDwell()
            isOverTrailingEnd = false
            return
        }

        val layoutInfo = listState.layoutInfo
        val pointerY = dragPointerViewport.y
        val lastMemberId = membersProvider().lastOrNull()?.id
        val lastMemberInfo = layoutInfo.visibleItemsInfo.lastOrNull { it.key is String }
        val pastLast = lastMemberInfo != null &&
            lastMemberInfo.key == lastMemberId &&
            lastMemberInfo.key != tabId &&
            pointerY > (lastMemberInfo.offset.toFloat() + lastMemberInfo.size.toFloat() * 0.85f)

        if (pastLast) {
            isOverTrailingEnd = true
            armMemberTrailingEnd(tabId)
            return
        }
        isOverTrailingEnd = false

        val target = layoutInfo.visibleItemsInfo.firstOrNull { item ->
            val key = item.key as? String ?: return@firstOrNull false
            if (key == tabId) return@firstOrNull false
            val top = item.offset.toFloat()
            pointerY in top..(top + item.size)
        }
        val targetId = target?.key as? String
        if (targetId == null) {
            cancelDwell()
            return
        }
        val top = target.offset.toFloat()
        val height = target.size.toFloat().coerceAtLeast(1f)
        val padY = height * MERGE_EDGE_RATIO
        if (pointerY in (top + padY)..(top + height - padY)) {
            armDwellFor(targetId)
        } else {
            armMemberReorderDwellFor(tabId, targetId)
        }
    }

    fun handleGridDrag(tabId: String, dragAmount: Offset, gridState: LazyGridState) {
        dragPointerViewport += dragAmount
        dragMovedDistance += hypot(dragAmount.x, dragAmount.y)

        if (updateBottomDockHitZones(dragPointerViewport)) {
            cancelDwell()
            isOverTrailingEnd = false
            return
        }

        val layoutInfo = gridState.layoutInfo
        val lastMemberId = membersProvider().lastOrNull()?.id
        val lastMemberInfo = layoutInfo.visibleItemsInfo.lastOrNull { it.key is String }
        val pastLastCard = lastMemberInfo != null &&
            lastMemberInfo.key == lastMemberId &&
            lastMemberInfo.key != tabId &&
            run {
                val lastTop = lastMemberInfo.offset.y.toFloat()
                val lastBottom = lastTop + lastMemberInfo.size.height.toFloat()
                val lastRight = lastMemberInfo.offset.x.toFloat() + lastMemberInfo.size.width.toFloat()
                val belowLast = dragPointerViewport.y > lastBottom - (lastMemberInfo.size.height * 0.12f)
                val rightOfLast = dragPointerViewport.y in lastTop..lastBottom &&
                    dragPointerViewport.x > lastRight
                belowLast || rightOfLast
            }

        if (pastLastCard) {
            isOverTrailingEnd = true
            armMemberTrailingEnd(tabId)
            return
        }
        isOverTrailingEnd = false

        val target = layoutInfo.visibleItemsInfo.firstOrNull { item ->
            val key = item.key as? String ?: return@firstOrNull false
            if (key == tabId) return@firstOrNull false
            val left = item.offset.x.toFloat()
            val top = item.offset.y.toFloat()
            dragPointerViewport.x in left..(left + item.size.width) &&
                dragPointerViewport.y in top..(top + item.size.height)
        }
        val targetId = target?.key as? String
        if (targetId == null) {
            cancelDwell()
            return
        }
        val left = target.offset.x.toFloat()
        val top = target.offset.y.toFloat()
        val width = target.size.width.toFloat().coerceAtLeast(1f)
        val height = target.size.height.toFloat().coerceAtLeast(1f)
        val padX = width * MERGE_EDGE_RATIO
        val padY = height * MERGE_EDGE_RATIO
        val inCenter = dragPointerViewport.x in (left + padX)..(left + width - padX) &&
            dragPointerViewport.y in (top + padY)..(top + height - padY)
        if (inCenter) {
            armDwellFor(targetId)
        } else {
            armMemberReorderDwellFor(tabId, targetId)
        }
    }

    private fun cancelMergeDwell() {
        dwellJob?.cancel()
        dwellJob = null
        pendingMergeTabId = null
        armedMergeTargetId = null
    }

    private fun cancelReorderDwell() {
        reorderDwellJob?.cancel()
        reorderDwellJob = null
        pendingReorderTabId = null
    }

    private fun cancelDwell() {
        cancelMergeDwell()
        cancelReorderDwell()
    }

    private fun armDwellFor(targetId: String) {
        cancelReorderDwell()
        if (armedMergeTargetId == targetId) return
        if (pendingMergeTabId == targetId && dwellJob?.isActive == true) return
        dwellJob?.cancel()
        pendingMergeTabId = targetId
        armedMergeTargetId = null
        dwellJob = scope.launch {
            delay(MERGE_HOLD_DELAY_MS)
            if (draggingTabId != null && pendingMergeTabId == targetId) {
                armedMergeTargetId = targetId
            }
        }
    }

    private fun performMemberReorder(dragId: String, targetId: String) {
        if (dragMovedDistance < minReorderDistancePx) return
        val now = System.currentTimeMillis()
        if (now - lastReorderAtMs < REORDER_COOLDOWN_MS) return
        val ids = membersProvider().map { it.id }.toMutableList()
        val fromIdx = ids.indexOf(dragId)
        val toIdx = ids.indexOf(targetId)
        if (fromIdx in ids.indices && toIdx in ids.indices && fromIdx != toIdx) {
            val moved = ids.removeAt(fromIdx)
            ids.add(toIdx, moved)
            onReorderMembers(groupId, ids)
            lastReorderAtMs = now
            didLiveReorder = true
        }
    }

    private fun performMemberMoveToEnd(dragId: String) {
        if (dragMovedDistance < minReorderDistancePx) return
        val now = System.currentTimeMillis()
        if (now - lastReorderAtMs < REORDER_COOLDOWN_MS) return
        val ids = membersProvider().map { it.id }.toMutableList()
        val fromIdx = ids.indexOf(dragId)
        if (fromIdx in 0 until ids.lastIndex) {
            val moved = ids.removeAt(fromIdx)
            ids.add(moved)
            onReorderMembers(groupId, ids)
            lastReorderAtMs = now
            didLiveReorder = true
        }
    }

    private fun armMemberReorderDwellFor(dragId: String, targetId: String) {
        cancelMergeDwell()
        if (dragMovedDistance < minReorderDistancePx) return
        if (pendingReorderTabId == targetId && reorderDwellJob?.isActive == true) return
        reorderDwellJob?.cancel()
        pendingReorderTabId = targetId
        reorderDwellJob = scope.launch {
            val elapsed = System.currentTimeMillis() - lastReorderAtMs
            val waitMs = maxOf(REORDER_DWELL_DELAY_MS, (REORDER_COOLDOWN_MS - elapsed).coerceAtLeast(0L))
            delay(waitMs)
            if (draggingTabId == dragId && pendingReorderTabId == targetId) {
                pendingReorderTabId = null
                performMemberReorder(dragId, targetId)
            }
        }
    }

    private fun armMemberTrailingEnd(dragId: String) {
        cancelMergeDwell()
        if (dragMovedDistance < minReorderDistancePx) return
        if (pendingReorderTabId == "__end__" && reorderDwellJob?.isActive == true) return
        reorderDwellJob?.cancel()
        pendingReorderTabId = "__end__"
        reorderDwellJob = scope.launch {
            val elapsed = System.currentTimeMillis() - lastReorderAtMs
            val waitMs = maxOf(REORDER_DWELL_DELAY_MS, (REORDER_COOLDOWN_MS - elapsed).coerceAtLeast(0L))
            delay(waitMs)
            if (draggingTabId == dragId && pendingReorderTabId == "__end__") {
                pendingReorderTabId = null
                performMemberMoveToEnd(dragId)
            }
        }
    }

    private fun updateBottomDockHitZones(pointerViewport: Offset): Boolean {
        val pointerWindow = containerTopLeftWindow + pointerViewport
        val hitUngroup = ungroupDockRect?.contains(pointerWindow) == true
        val hitMove = !hitUngroup && moveGroupDockRect?.contains(pointerWindow) == true
        isOverUngroupZone = hitUngroup
        isOverMoveGroupZone = hitMove
        return hitUngroup || hitMove
    }
}

@Composable
internal fun rememberGroupDetailDragController(
    group: TabGroup,
    members: List<TabSessionState>,
    actions: TabsTrayActions,
    onMoveTabToGroup: (TabSessionState) -> Unit,
    onRequestMergeCreateGroup: (List<String>, Boolean) -> Unit,
    onOpenContextMenu: (String) -> Unit,
    onDismissSheet: () -> Unit,
): GroupDetailDragController {
    val scope = rememberCoroutineScope()
    val minReorderDistancePx = with(LocalDensity.current) { 12.dp.toPx() }
    val latestMembers by rememberUpdatedState(members)
    val latestActions by rememberUpdatedState(actions)
    val latestMoveToGroup by rememberUpdatedState(onMoveTabToGroup)
    val latestMergeCreate by rememberUpdatedState(onRequestMergeCreateGroup)
    val latestOpenMenu by rememberUpdatedState(onOpenContextMenu)
    val latestDismiss by rememberUpdatedState(onDismissSheet)

    return remember(group.id, group.isPrivate, minReorderDistancePx) {
        GroupDetailDragController(
            groupId = group.id,
            isPrivate = group.isPrivate,
            scope = scope,
            minReorderDistancePx = minReorderDistancePx,
            membersProvider = { latestMembers },
            onReorderMembers = { gid, ids -> latestActions.onReorderGroupMembers(gid, ids) },
            onRemoveFromGroup = { tid -> latestActions.onRemoveTabFromGroup(tid) },
            onMoveTabToGroup = { tab -> latestMoveToGroup(tab) },
            onRequestMergeCreateGroup = { ids, priv -> latestMergeCreate(ids, priv) },
            onOpenContextMenu = { tid -> latestOpenMenu(tid) },
            onDismissSheet = { latestDismiss() },
        )
    }
}

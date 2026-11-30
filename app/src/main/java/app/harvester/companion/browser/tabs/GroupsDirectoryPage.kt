package app.harvester.companion.browser.tabs

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import app.harvester.companion.R
import mozilla.components.browser.state.state.TabSessionState
import kotlin.math.hypot

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalDensity
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Tab Groups Directory following the user's Grid/List view setting,
 * featuring calm reorder, coordinate-only last-position drop, and easy center-hold merging.
 */
@Composable
internal fun GroupsDirectoryPage(
    groups: List<TabGroup>,
    tabsById: Map<String, TabSessionState>,
    selectedTabId: String?,
    isListView: Boolean,
    isPrivateLocked: Boolean,
    searchQuery: String,
    palette: TabsTrayPalette,
    actions: TabsTrayActions,
    onOpenGroupDetail: (TabGroup) -> Unit,
    onEditGroup: (TabGroup) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val configuration = LocalConfiguration.current
    val columns = if (configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) 3 else 2

    val visibleGroups = groups.filter { g ->
        if (g.isPrivate && isPrivateLocked) return@filter false
        val members = g.tabIds.mapNotNull { tabsById[it] }
        if (members.isEmpty()) return@filter false
        if (searchQuery.isBlank()) return@filter true
        val q = searchQuery.trim().lowercase()
        g.name.lowercase().contains(q) || members.any {
            it.content.title.lowercase().contains(q) || it.content.url.lowercase().contains(q)
        }
    }

    val normalGroups = visibleGroups.filter { !it.isPrivate }
    val privateGroups = visibleGroups.filter { it.isPrivate }

    val latestNormalGroups by rememberUpdatedState(normalGroups)
    val latestPrivateGroups by rememberUpdatedState(privateGroups)

    val slotBounds = remember { mutableStateMapOf<String, Rect>() }
    var draggingGroupId by remember { mutableStateOf<String?>(null) }
    var draggingIsPrivate by remember { mutableStateOf(false) }
    var dragOriginCenter by remember { mutableStateOf(Offset.Zero) }
    var dragPointerDelta by remember { mutableStateOf(Offset.Zero) }
    var dragMovedDistance by remember { mutableFloatStateOf(0f) }
    var didLiveReorder by remember { mutableStateOf(false) }
    var lastReorderAtMs by remember { mutableLongStateOf(0L) }
    var lastLongPressAtMs by remember { mutableLongStateOf(0L) }
    var contextMenuGroupId by remember { mutableStateOf<String?>(null) }

    var pendingMergeGroupId by remember { mutableStateOf<String?>(null) }
    var armedMergeGroupId by remember { mutableStateOf<String?>(null) }
    var pendingReorderGroupId by remember { mutableStateOf<String?>(null) }
    var isOverTrailingEnd by remember { mutableStateOf(false) }
    var dwellJob by remember { mutableStateOf<Job?>(null) }
    var reorderDwellJob by remember { mutableStateOf<Job?>(null) }

    val minReorderDistPx = with(density) { 12.dp.toPx() }
    val reorderCooldownMs = 580L
    val reorderDwellDelayMs = 320L
    val mergeHoldDelayMs = 95L
    val mergeEdgeRatio = 0.125f

    fun cancelMergeDwell() {
        dwellJob?.cancel()
        dwellJob = null
        pendingMergeGroupId = null
        armedMergeGroupId = null
    }

    fun cancelReorderDwell() {
        reorderDwellJob?.cancel()
        reorderDwellJob = null
        pendingReorderGroupId = null
    }

    fun cancelDwell() {
        cancelMergeDwell()
        cancelReorderDwell()
    }

    fun armDwellFor(targetId: String) {
        cancelReorderDwell()
        if (armedMergeGroupId == targetId) return
        if (pendingMergeGroupId == targetId && dwellJob?.isActive == true) return
        dwellJob?.cancel()
        pendingMergeGroupId = targetId
        armedMergeGroupId = null
        dwellJob = scope.launch {
            delay(mergeHoldDelayMs)
            if (draggingGroupId != null && pendingMergeGroupId == targetId) {
                armedMergeGroupId = targetId
            }
        }
    }

    if (visibleGroups.isEmpty()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 36.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(74.dp)
                        .clip(CircleShape)
                        .background(palette.accent.copy(alpha = 0.12f))
                        .border(1.2.dp, palette.subtleBorder, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        painter = painterResource(id = R.drawable.uh_ic_tab_groups_24),
                        contentDescription = null,
                        tint = palette.accent,
                        modifier = Modifier.size(32.dp)
                    )
                }
                Text(
                    text = if (searchQuery.isBlank()) "No Tab Groups Yet" else "No matching groups",
                    color = palette.onSurface,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Tap + below to create a group, or drag and hold one tab over another.",
                    color = palette.onSurfaceSubtle,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    textAlign = TextAlign.Center
                )
            }
        }
        return
    }

    fun performGroupReorder(dragId: String, targetId: String, isPrivate: Boolean) {
        if (dragMovedDistance < minReorderDistPx) return
        val now = System.currentTimeMillis()
        if (now - lastReorderAtMs < reorderCooldownMs) return
        val list = (if (isPrivate) latestPrivateGroups else latestNormalGroups).map { it.id }.toMutableList()
        val fromIdx = list.indexOf(dragId)
        val toIdx = list.indexOf(targetId)
        if (fromIdx in list.indices && toIdx in list.indices && fromIdx != toIdx) {
            val moved = list.removeAt(fromIdx)
            list.add(toIdx, moved)
            actions.onReorderGroupsDirectory(list, isPrivate)
            lastReorderAtMs = now
            didLiveReorder = true
        }
    }

    fun performGroupMoveToEnd(dragId: String, isPrivate: Boolean) {
        if (dragMovedDistance < minReorderDistPx) return
        val now = System.currentTimeMillis()
        if (now - lastReorderAtMs < reorderCooldownMs) return
        val list = (if (isPrivate) latestPrivateGroups else latestNormalGroups).map { it.id }.toMutableList()
        val fromIdx = list.indexOf(dragId)
        if (fromIdx in 0 until list.lastIndex) {
            val moved = list.removeAt(fromIdx)
            list.add(moved)
            actions.onReorderGroupsDirectory(list, isPrivate)
            lastReorderAtMs = now
            didLiveReorder = true
        }
    }

    fun armGroupReorderDwellFor(dragId: String, targetId: String, isPrivate: Boolean) {
        cancelMergeDwell()
        if (dragMovedDistance < minReorderDistPx) return
        if (pendingReorderGroupId == targetId && reorderDwellJob?.isActive == true) return
        reorderDwellJob?.cancel()
        pendingReorderGroupId = targetId
        reorderDwellJob = scope.launch {
            val elapsed = System.currentTimeMillis() - lastReorderAtMs
            val waitMs = maxOf(reorderDwellDelayMs, (reorderCooldownMs - elapsed).coerceAtLeast(0L))
            delay(waitMs)
            if (draggingGroupId == dragId && pendingReorderGroupId == targetId) {
                pendingReorderGroupId = null
                performGroupReorder(dragId, targetId, isPrivate)
            }
        }
    }

    fun armGroupTrailingEnd(dragId: String, isPrivate: Boolean) {
        cancelMergeDwell()
        if (dragMovedDistance < minReorderDistPx) return
        if (pendingReorderGroupId == "__end__" && reorderDwellJob?.isActive == true) return
        reorderDwellJob?.cancel()
        pendingReorderGroupId = "__end__"
        reorderDwellJob = scope.launch {
            val elapsed = System.currentTimeMillis() - lastReorderAtMs
            val waitMs = maxOf(reorderDwellDelayMs, (reorderCooldownMs - elapsed).coerceAtLeast(0L))
            delay(waitMs)
            if (draggingGroupId == dragId && pendingReorderGroupId == "__end__") {
                pendingReorderGroupId = null
                performGroupMoveToEnd(dragId, isPrivate)
            }
        }
    }

    fun groupDragModifier(group: TabGroup): Modifier {
        val isDraggingThis = draggingGroupId == group.id
        return Modifier
            .onGloballyPositioned { coords ->
                slotBounds[group.id] = coords.boundsInWindow()
            }
            .zIndex(if (isDraggingThis) 12f else 0f)
            .graphicsLayer {
                if (isDraggingThis) {
                    val liveCenter = dragOriginCenter + dragPointerDelta
                    val currentSlotCenter = slotBounds[group.id]?.center ?: dragOriginCenter
                    translationX = liveCenter.x - currentSlotCenter.x
                    translationY = liveCenter.y - currentSlotCenter.y
                    scaleX = 1.035f
                    scaleY = 1.035f
                    alpha = 0.95f
                }
            }
            .then(
                if (searchQuery.isBlank()) {
                    Modifier.pointerInput(group.id, group.isPrivate) {
                        detectDragGesturesAfterLongPress(
                            onDragStart = {
                                cancelDwell()
                                draggingGroupId = group.id
                                draggingIsPrivate = group.isPrivate
                                dragOriginCenter = slotBounds[group.id]?.center ?: Offset.Zero
                                dragPointerDelta = Offset.Zero
                                dragMovedDistance = 0f
                                didLiveReorder = false
                                isOverTrailingEnd = false
                            },
                            onDrag = { change, dragAmount ->
                                change.consume()
                                dragPointerDelta += dragAmount
                                val stepDist = hypot(dragAmount.x, dragAmount.y)
                                dragMovedDistance += stepDist
                                if (dragMovedDistance <= minReorderDistPx) return@detectDragGesturesAfterLongPress

                                val liveCenter = dragOriginCenter + dragPointerDelta
                                val sameModeList = if (group.isPrivate) latestPrivateGroups else latestNormalGroups
                                val lastSameModeId = sameModeList.lastOrNull()?.id
                                val lastRect = lastSameModeId?.let { slotBounds[it] }

                                val pastLast = lastSameModeId != null &&
                                    lastSameModeId != group.id &&
                                    lastRect != null &&
                                    run {
                                        val belowLast = liveCenter.y > lastRect.bottom - lastRect.height * 0.15f
                                        val rightOfLast = liveCenter.y in lastRect.top..lastRect.bottom &&
                                            liveCenter.x > lastRect.right
                                        belowLast || rightOfLast
                                    }

                                if (pastLast) {
                                    isOverTrailingEnd = true
                                    armGroupTrailingEnd(group.id, group.isPrivate)
                                    return@detectDragGesturesAfterLongPress
                                }
                                isOverTrailingEnd = false

                                val sameModeIds = sameModeList.map { it.id }.toSet()
                                var matchedId: String? = null
                                var matchedRect: Rect? = null
                                for ((candidateId, rect) in slotBounds.entries) {
                                    if (candidateId == group.id || candidateId !in sameModeIds) continue
                                    if (rect.contains(liveCenter)) {
                                        matchedId = candidateId
                                        matchedRect = rect
                                        break
                                    }
                                }

                                if (matchedId == null || matchedRect == null) {
                                    cancelDwell()
                                    return@detectDragGesturesAfterLongPress
                                }

                                val padX = matchedRect.width * mergeEdgeRatio
                                val padY = matchedRect.height * mergeEdgeRatio
                                val inCenter = liveCenter.x in (matchedRect.left + padX)..(matchedRect.right - padX) &&
                                    liveCenter.y in (matchedRect.top + padY)..(matchedRect.bottom - padY)

                                if (inCenter) {
                                    armDwellFor(matchedId)
                                } else {
                                    armGroupReorderDwellFor(group.id, matchedId, group.isPrivate)
                                }
                            },
                            onDragEnd = {
                                lastLongPressAtMs = System.currentTimeMillis()
                                val armedTarget = armedMergeGroupId
                                val droppedEnd = isOverTrailingEnd
                                val moved = dragMovedDistance
                                val reordered = didLiveReorder
                                cancelDwell()
                                draggingGroupId = null
                                dragPointerDelta = Offset.Zero
                                dragMovedDistance = 0f
                                didLiveReorder = false
                                isOverTrailingEnd = false
                                when {
                                    armedTarget != null -> {
                                        actions.onMergeGroups(group.id, armedTarget)
                                    }
                                    droppedEnd -> {
                                        performGroupMoveToEnd(group.id, group.isPrivate)
                                    }
                                    !reordered && moved < 24f -> {
                                        contextMenuGroupId = group.id
                                    }
                                }
                            },
                            onDragCancel = {
                                lastLongPressAtMs = System.currentTimeMillis()
                                cancelDwell()
                                draggingGroupId = null
                                dragPointerDelta = Offset.Zero
                                dragMovedDistance = 0f
                                didLiveReorder = false
                                isOverTrailingEnd = false
                            }
                        )
                    }
                } else {
                    Modifier
                }
            )
    }

    if (isListView) {
        LazyColumn(
            userScrollEnabled = draggingGroupId == null,
            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 104.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            if (normalGroups.isNotEmpty()) {
                item(key = "hdr_normal_groups") {
                    Text(
                        text = "TAB GROUPS (${normalGroups.size})",
                        color = palette.onSurfaceSubtle,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.6.sp,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                    )
                }
                items(normalGroups, key = { "dir_l_${it.id}" }) { group ->
                    val members = group.tabIds.mapNotNull { tabsById[it] }
                    val isDraggingThis = draggingGroupId == group.id
                    val isDropTarget = armedMergeGroupId == group.id
                    val isReorderTarget = pendingReorderGroupId == group.id
                    val scale by animateFloatAsState(
                        targetValue = if (isDropTarget) 1.025f else 1f,
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioNoBouncy,
                            stiffness = Spring.StiffnessMediumLow
                        ),
                        label = "dirListScale"
                    )
                    TabGroupListCard(
                        group = group,
                        members = members,
                        selectedTabId = selectedTabId,
                        palette = palette,
                        isDropTarget = isDropTarget,
                        isReorderTarget = isReorderTarget,
                        isBeingDragged = isDraggingThis,
                        showContextMenu = contextMenuGroupId == group.id,
                        onDismissContextMenu = { contextMenuGroupId = null },
                        onOpenGroup = {
                            if (System.currentTimeMillis() - lastLongPressAtMs >= 350L) {
                                onOpenGroupDetail(group)
                            }
                        },
                        onAddNewTabInGroup = { actions.onNewTabInGroup(group.id, false) },
                        onEditGroup = { onEditGroup(group) },
                        onBookmarkGroup = { actions.onBookmarkTabs(group.tabIds) },
                        onShareGroup = { actions.onShareTabs(group.tabIds) },
                        onUngroup = { actions.onUngroup(group.id) },
                        onCloseGroup = { actions.onCloseGroupTabs(group) },
                        modifier = Modifier
                            .then(if (!isDraggingThis) Modifier.animateItem() else Modifier)
                            .graphicsLayer { scaleX = scale; scaleY = scale }
                            .then(groupDragModifier(group))
                    )
                }
            }

            if (privateGroups.isNotEmpty()) {
                item(key = "hdr_private_groups") {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "PRIVATE GROUPS (${privateGroups.size})",
                        color = PrivateAccentColor,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.6.sp,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                    )
                }
                items(privateGroups, key = { "dir_lp_${it.id}" }) { group ->
                    val members = group.tabIds.mapNotNull { tabsById[it] }
                    val isDraggingThis = draggingGroupId == group.id
                    val isDropTarget = armedMergeGroupId == group.id
                    val isReorderTarget = pendingReorderGroupId == group.id
                    val scale by animateFloatAsState(
                        targetValue = if (isDropTarget) 1.025f else 1f,
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioNoBouncy,
                            stiffness = Spring.StiffnessMediumLow
                        ),
                        label = "dirListPrivScale"
                    )
                    TabGroupListCard(
                        group = group,
                        members = members,
                        selectedTabId = selectedTabId,
                        palette = palette,
                        isDropTarget = isDropTarget,
                        isReorderTarget = isReorderTarget,
                        isBeingDragged = isDraggingThis,
                        showContextMenu = contextMenuGroupId == group.id,
                        onDismissContextMenu = { contextMenuGroupId = null },
                        onOpenGroup = {
                            if (System.currentTimeMillis() - lastLongPressAtMs >= 350L) {
                                onOpenGroupDetail(group)
                            }
                        },
                        onAddNewTabInGroup = { actions.onNewTabInGroup(group.id, true) },
                        onEditGroup = { onEditGroup(group) },
                        onBookmarkGroup = {},
                        onShareGroup = { actions.onShareTabs(group.tabIds) },
                        onUngroup = { actions.onUngroup(group.id) },
                        onCloseGroup = { actions.onCloseGroupTabs(group) },
                        modifier = Modifier
                            .then(if (!isDraggingThis) Modifier.animateItem() else Modifier)
                            .graphicsLayer { scaleX = scale; scaleY = scale }
                            .then(groupDragModifier(group))
                    )
                }
            }
        }
    } else {
        LazyVerticalGrid(
            columns = GridCells.Fixed(columns),
            userScrollEnabled = draggingGroupId == null,
            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 104.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            if (normalGroups.isNotEmpty()) {
                item(key = "hdr_normal_groups", span = { GridItemSpan(maxLineSpan) }) {
                    Text(
                        text = "TAB GROUPS (${normalGroups.size})",
                        color = palette.onSurfaceSubtle,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.6.sp,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                    )
                }
                items(normalGroups, key = { "dir_g_${it.id}" }) { group ->
                    val members = group.tabIds.mapNotNull { tabsById[it] }
                    val isDraggingThis = draggingGroupId == group.id
                    val isDropTarget = armedMergeGroupId == group.id
                    val isReorderTarget = pendingReorderGroupId == group.id
                    val scale by animateFloatAsState(
                        targetValue = if (isDropTarget) 1.035f else 1f,
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioNoBouncy,
                            stiffness = Spring.StiffnessMediumLow
                        ),
                        label = "dirGridScale"
                    )
                    TabGroupGridCard(
                        group = group,
                        members = members,
                        selectedTabId = selectedTabId,
                        palette = palette,
                        isDropTarget = isDropTarget,
                        isReorderTarget = isReorderTarget,
                        isBeingDragged = isDraggingThis,
                        showContextMenu = contextMenuGroupId == group.id,
                        onDismissContextMenu = { contextMenuGroupId = null },
                        onOpenGroup = {
                            if (System.currentTimeMillis() - lastLongPressAtMs >= 350L) {
                                onOpenGroupDetail(group)
                            }
                        },
                        onAddNewTabInGroup = { actions.onNewTabInGroup(group.id, false) },
                        onEditGroup = { onEditGroup(group) },
                        onBookmarkGroup = { actions.onBookmarkTabs(group.tabIds) },
                        onShareGroup = { actions.onShareTabs(group.tabIds) },
                        onUngroup = { actions.onUngroup(group.id) },
                        onCloseGroup = { actions.onCloseGroupTabs(group) },
                        modifier = Modifier
                            .then(if (!isDraggingThis) Modifier.animateItem() else Modifier)
                            .graphicsLayer { scaleX = scale; scaleY = scale }
                            .then(groupDragModifier(group))
                    )
                }
            }

            if (privateGroups.isNotEmpty()) {
                item(key = "hdr_private_groups", span = { GridItemSpan(maxLineSpan) }) {
                    Text(
                        text = "PRIVATE GROUPS (${privateGroups.size})",
                        color = PrivateAccentColor,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.6.sp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 4.dp, end = 4.dp, top = 8.dp, bottom = 2.dp)
                    )
                }
                items(privateGroups, key = { "dir_gp_${it.id}" }) { group ->
                    val members = group.tabIds.mapNotNull { tabsById[it] }
                    val isDraggingThis = draggingGroupId == group.id
                    val isDropTarget = armedMergeGroupId == group.id
                    val isReorderTarget = pendingReorderGroupId == group.id
                    val scale by animateFloatAsState(
                        targetValue = if (isDropTarget) 1.035f else 1f,
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioNoBouncy,
                            stiffness = Spring.StiffnessMediumLow
                        ),
                        label = "dirGridPrivScale"
                    )
                    TabGroupGridCard(
                        group = group,
                        members = members,
                        selectedTabId = selectedTabId,
                        palette = palette,
                        isDropTarget = isDropTarget,
                        isReorderTarget = isReorderTarget,
                        isBeingDragged = isDraggingThis,
                        showContextMenu = contextMenuGroupId == group.id,
                        onDismissContextMenu = { contextMenuGroupId = null },
                        onOpenGroup = {
                            if (System.currentTimeMillis() - lastLongPressAtMs >= 350L) {
                                onOpenGroupDetail(group)
                            }
                        },
                        onAddNewTabInGroup = { actions.onNewTabInGroup(group.id, true) },
                        onEditGroup = { onEditGroup(group) },
                        onBookmarkGroup = {},
                        onShareGroup = { actions.onShareTabs(group.tabIds) },
                        onUngroup = { actions.onUngroup(group.id) },
                        onCloseGroup = { actions.onCloseGroupTabs(group) },
                        modifier = Modifier
                            .then(if (!isDraggingThis) Modifier.animateItem() else Modifier)
                            .graphicsLayer { scaleX = scale; scaleY = scale }
                            .then(groupDragModifier(group))
                    )
                }
            }
        }
    }
}

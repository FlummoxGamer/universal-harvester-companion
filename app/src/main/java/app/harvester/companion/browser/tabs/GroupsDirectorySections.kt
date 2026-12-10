package app.harvester.companion.browser.tabs

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import app.harvester.companion.theme.uhIconPainter
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import mozilla.components.browser.state.state.TabSessionState
import app.harvester.companion.theme.UhIconId

@Composable
internal fun GroupsDirectoryEmptyState(
    searchQuery: String,
    palette: TabsTrayPalette,
) {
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
                    painter = uhIconPainter(id = UhIconId.UH_IC_TAB_GROUPS_24),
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
}

@Composable
internal fun GroupsDirectoryListContent(
    normalGroups: List<TabGroup>,
    privateGroups: List<TabGroup>,
    tabsById: Map<String, TabSessionState>,
    selectedTabId: String?,
    palette: TabsTrayPalette,
    actions: TabsTrayActions,
    draggingGroupId: String?,
    armedMergeGroupId: String?,
    pendingReorderGroupId: String?,
    contextMenuGroupId: String?,
    onDismissContextMenu: () -> Unit,
    canOpenGroupClick: () -> Boolean,
    onOpenGroupDetail: (TabGroup) -> Unit,
    onEditGroup: (TabGroup) -> Unit,
    groupDragModifier: (TabGroup) -> Modifier,
) {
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
                    onDismissContextMenu = onDismissContextMenu,
                    onOpenGroup = { if (canOpenGroupClick()) onOpenGroupDetail(group) },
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
                    onDismissContextMenu = onDismissContextMenu,
                    onOpenGroup = { if (canOpenGroupClick()) onOpenGroupDetail(group) },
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

@Composable
internal fun GroupsDirectoryGridContent(
    columns: Int,
    normalGroups: List<TabGroup>,
    privateGroups: List<TabGroup>,
    tabsById: Map<String, TabSessionState>,
    selectedTabId: String?,
    palette: TabsTrayPalette,
    actions: TabsTrayActions,
    draggingGroupId: String?,
    armedMergeGroupId: String?,
    pendingReorderGroupId: String?,
    contextMenuGroupId: String?,
    onDismissContextMenu: () -> Unit,
    canOpenGroupClick: () -> Boolean,
    onOpenGroupDetail: (TabGroup) -> Unit,
    onEditGroup: (TabGroup) -> Unit,
    groupDragModifier: (TabGroup) -> Modifier,
) {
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
                    onDismissContextMenu = onDismissContextMenu,
                    onOpenGroup = { if (canOpenGroupClick()) onOpenGroupDetail(group) },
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
                    onDismissContextMenu = onDismissContextMenu,
                    onOpenGroup = { if (canOpenGroupClick()) onOpenGroupDetail(group) },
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

package app.harvester.companion.browser.tabs

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import app.harvester.companion.theme.uhIconPainter
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.harvester.companion.R
import app.harvester.companion.theme.UhIconId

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
                    painter = uhIconPainter(
                        id = if (isGroupListView) UhIconId.UH_IC_TAB_GROUPS_24 else UhIconId.UH_IC_LIST_VIEW_24
                    ),
                    contentDescription = if (isGroupListView) "Switch to grid view" else "Switch to list view",
                    tint = sheetPalette.onSurfaceSubtle,
                    modifier = Modifier.size(20.dp)
                )
            }
            IconButton(onClick = onNewTabInGroup) {
                Icon(
                    painter = uhIconPainter(id = UhIconId.UH_IC_PLUS_24),
                    contentDescription = "New tab in group",
                    tint = groupColor,
                    modifier = Modifier.size(22.dp)
                )
            }
            IconButton(onClick = onDismiss) {
                Icon(
                    painter = uhIconPainter(id = R.drawable.uh_ic_close_24),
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
            iconRes = UhIconId.UH_IC_EDIT_24,
            tint = sheetPalette.onSurface,
            bgColor = chipBg,
            onClick = onEditGroup,
            modifier = Modifier.weight(1f)
        )
        GroupActionChip(
            label = "Ungroup",
            iconRes = UhIconId.UH_IC_TAB_GROUPS_24,
            tint = sheetPalette.onSurface,
            bgColor = chipBg,
            onClick = onUngroup,
            modifier = Modifier.weight(1f)
        )
        GroupActionChip(
            label = "Close All",
            iconRes = UhIconId.UH_IC_DELETE_24,
            tint = Color(0xFFF87171),
            bgColor = chipBg,
            onClick = onCloseAll,
            modifier = Modifier.weight(1f)
        )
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
                    painter = uhIconPainter(id = R.drawable.uh_ic_close_24),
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
                    painter = uhIconPainter(id = UhIconId.UH_IC_TAB_GROUPS_24),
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
                painter = uhIconPainter(id = iconRes),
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

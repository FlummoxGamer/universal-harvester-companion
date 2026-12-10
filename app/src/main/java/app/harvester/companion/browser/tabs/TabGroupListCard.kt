package app.harvester.companion.browser.tabs

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import app.harvester.companion.theme.uhIconPainter
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import mozilla.components.browser.state.state.TabSessionState
import app.harvester.companion.theme.UhIconId

@Composable
internal fun TabGroupListCard(
    group: TabGroup,
    members: List<TabSessionState>,
    selectedTabId: String?,
    palette: TabsTrayPalette,
    isDropTarget: Boolean,
    onOpenGroup: () -> Unit,
    onAddNewTabInGroup: () -> Unit,
    onEditGroup: () -> Unit,
    onBookmarkGroup: () -> Unit,
    onShareGroup: () -> Unit,
    onUngroup: () -> Unit,
    onCloseGroup: () -> Unit,
    isBeingDragged: Boolean = false,
    isReorderTarget: Boolean = false,
    showContextMenu: Boolean = false,
    onDismissContextMenu: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val groupColor = Color(group.colorArgb)
    val containsSelected = members.any { it.id == selectedTabId }
    var showLocalOverflow by remember(group.id) { mutableStateOf(false) }
    val menuExpanded = showLocalOverflow || showContextMenu
    val rowShape = RoundedCornerShape(18.dp)
    val activeTint = if (containsSelected) {
        groupColor.copy(alpha = if (palette.isDark) 0.22f else 0.13f)
    } else {
        Color.Transparent
    }

    Surface(
        shape = rowShape,
        color = palette.cardBg,
        shadowElevation = if (isBeingDragged) 12.dp else if (containsSelected) 5.dp else 1.dp,
        modifier = modifier
            .fillMaxWidth()
            .border(
                width = if (isDropTarget || isReorderTarget || containsSelected) 2.dp else 1.dp,
                color = when {
                    isDropTarget || containsSelected -> groupColor
                    isReorderTarget -> palette.accent.copy(alpha = 0.72f)
                    else -> groupColor.copy(alpha = 0.45f)
                },
                shape = rowShape,
            )
            .clip(rowShape)
            .clickable(onClick = onOpenGroup),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(activeTint),
        ) {
            if (containsSelected) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.5.dp)
                        .background(groupColor),
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(groupColor.copy(alpha = 0.18f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = uhIconPainter(id = UhIconId.UH_IC_TAB_GROUPS_24),
                    contentDescription = null,
                    tint = groupColor,
                    modifier = Modifier.size(19.dp),
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = group.name,
                        color = palette.onSurface,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (containsSelected) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(groupColor)
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                        ) {
                            Text(
                                text = "Active",
                                color = Color.White,
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                    if (group.isPrivate) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(PrivateAccentColor.copy(alpha = 0.18f))
                                .padding(horizontal = 5.dp, vertical = 1.dp),
                        ) {
                            Text(
                                text = "Private",
                                color = PrivateAccentColor,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
                val previewTitles = members.take(3).joinToString(" · ") { t ->
                    t.content.title.ifBlank { extractHostLabel(t.content.url).ifBlank { "Tab" } }
                }
                Text(
                    text = "${members.size} ${if (members.size == 1) "tab" else "tabs"}" +
                        if (previewTitles.isNotBlank()) " — $previewTitles" else "",
                    color = palette.onSurfaceSubtle,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Box {
                IconButton(onClick = { showLocalOverflow = true }, modifier = Modifier.size(48.dp)) {
                    Icon(
                        painter = uhIconPainter(id = UhIconId.UH_IC_MORE_24),
                        contentDescription = "Group options",
                        tint = palette.onSurfaceSubtle,
                        modifier = Modifier.size(18.dp),
                    )
                }
                GroupCardOverflowMenu(
                    expanded = menuExpanded,
                    isPrivate = group.isPrivate,
                    onDismiss = {
                        showLocalOverflow = false
                        onDismissContextMenu()
                    },
                    onOpenGroup = onOpenGroup,
                    onAddNewTabInGroup = onAddNewTabInGroup,
                    onEditGroup = onEditGroup,
                    onBookmarkGroup = onBookmarkGroup,
                    onShareGroup = onShareGroup,
                    onUngroup = onUngroup,
                    onCloseGroup = onCloseGroup,
                )
            }
        }
        }
    }
}

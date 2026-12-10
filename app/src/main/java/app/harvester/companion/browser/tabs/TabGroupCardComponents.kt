package app.harvester.companion.browser.tabs

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import app.harvester.companion.theme.uhIconPainter
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import mozilla.components.browser.state.state.TabSessionState
import app.harvester.companion.theme.UhIconId

/**
 * 2x2 collage Tab Group Grid card. List card and overflow menu live in [TabGroupListCard] and [TabGroupOverflowMenu].
 */
@Composable
internal fun TabGroupGridCard(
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

    val borderColor = when {
        isDropTarget -> groupColor
        isReorderTarget -> palette.accent.copy(alpha = 0.72f)
        containsSelected -> groupColor
        else -> groupColor.copy(alpha = 0.48f)
    }
    val cardShape = RoundedCornerShape(20.dp)
    val isActiveGroup = containsSelected && !isDropTarget
    val headerBg = if (isActiveGroup) groupColor else palette.headerFrostBg
    val headerFg = if (isActiveGroup) Color.White else if (isDropTarget) groupColor else palette.onSurface
    val badgeBg = if (isActiveGroup) Color.White.copy(alpha = 0.24f) else groupColor.copy(alpha = 0.18f)
    val badgeFg = if (isActiveGroup) Color.White else groupColor

    Box(modifier = modifier.fillMaxWidth()) {
        Surface(
            shape = cardShape,
            color = palette.cardBg,
            shadowElevation = if (isBeingDragged) 16.dp else if (isDropTarget || containsSelected) 7.dp else 2.dp,
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(0.78f)
                .border(if (isDropTarget || isReorderTarget || containsSelected) 2.dp else 1.dp, borderColor, cardShape)
                .clip(cardShape)
                .clickable(onClick = onOpenGroup),
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .background(groupColor),
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(headerBg)
                        .padding(start = 10.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(9.dp)
                            .clip(CircleShape)
                            .background(if (isActiveGroup) Color.White else groupColor),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (isDropTarget) "Add to ${group.name}" else group.name,
                        color = headerFg,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(badgeBg)
                            .padding(horizontal = 6.dp, vertical = 1.dp),
                    ) {
                        Text(
                            text = "${members.size}",
                            color = badgeFg,
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.ExtraBold,
                        )
                    }
                    Box {
                        IconButton(
                            onClick = { showLocalOverflow = true },
                            modifier = Modifier.size(24.dp),
                        ) {
                            Icon(
                                painter = uhIconPainter(id = UhIconId.UH_IC_MORE_24),
                                contentDescription = "Group options",
                                tint = if (isActiveGroup) Color.White.copy(alpha = 0.92f) else palette.onSurfaceSubtle,
                                modifier = Modifier.size(14.dp),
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
                HorizontalDivider(
                    thickness = if (isActiveGroup) 0.dp else 0.6.dp,
                    color = if (isActiveGroup) Color.Transparent else palette.subtleBorder.copy(alpha = 0.65f),
                )

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(6.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(groupColor.copy(alpha = if (isDropTarget) 0.20f else if (palette.isDark) 0.10f else 0.06f))
                        .padding(5.dp),
                ) {
                    val previewSlots = members.take(4)
                    Column(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            GroupMiniTile(
                                tab = previewSlots.getOrNull(0),
                                isSelected = previewSlots.getOrNull(0)?.id == selectedTabId,
                                groupColor = groupColor,
                                palette = palette,
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight(),
                            )
                            GroupMiniTile(
                                tab = previewSlots.getOrNull(1),
                                isSelected = previewSlots.getOrNull(1)?.id == selectedTabId,
                                groupColor = groupColor,
                                palette = palette,
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight(),
                            )
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            GroupMiniTile(
                                tab = previewSlots.getOrNull(2),
                                isSelected = previewSlots.getOrNull(2)?.id == selectedTabId,
                                groupColor = groupColor,
                                palette = palette,
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight(),
                            )
                            if (members.size > 4) {
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxHeight()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(groupColor.copy(alpha = 0.22f)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = "+${members.size - 3}",
                                        color = groupColor,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                    )
                                }
                            } else {
                                GroupMiniTile(
                                    tab = previewSlots.getOrNull(3),
                                    isSelected = previewSlots.getOrNull(3)?.id == selectedTabId,
                                    groupColor = groupColor,
                                    palette = palette,
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxHeight(),
                                )
                            }
                        }
                    }

                    if (isDropTarget) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .clip(RoundedCornerShape(12.dp))
                                .background(groupColor.copy(alpha = 0.28f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = groupColor,
                                shadowElevation = 6.dp,
                            ) {
                                Text(
                                    text = "Add to ${group.name}",
                                    color = Color.White,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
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
private fun GroupMiniTile(
    tab: TabSessionState?,
    isSelected: Boolean,
    groupColor: Color,
    palette: TabsTrayPalette,
    modifier: Modifier = Modifier,
) {
    val previewVersion by TabPreviewCache.versionFlow.collectAsState()
    val tileShape = RoundedCornerShape(10.dp)
    Box(
        modifier = modifier
            .clip(tileShape)
            .background(palette.previewBg)
            .border(
                width = if (isSelected) 1.5.dp else 0.5.dp,
                color = if (isSelected) groupColor else palette.subtleBorder.copy(alpha = 0.4f),
                shape = tileShape,
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (tab != null) {
            val isBlank = tab.content.url.isBlank() || tab.content.url == "about:blank"
            val bmp = remember(tab.id, tab.content.url, isBlank, previewVersion) {
                when {
                    isBlank && !tab.content.private -> TabPreviewCache.getHomeSnapshotAsync()
                    isBlank -> null
                    else -> TabPreviewCache.getOrLoadAsync(tab.id, isPrivate = tab.content.private)
                }
            }
            if (bmp != null && !bmp.isRecycled) {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    alignment = Alignment.TopCenter,
                    modifier = Modifier.fillMaxSize(),
                )
            } else if (isBlank) {
                BlankTabMiniPreview(
                    isPrivate = tab.content.private,
                    palette = palette,
                    compact = true,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                TabFaviconBox(tab = tab, accentColor = groupColor, sizeDp = 22)
            }
        }
    }
}

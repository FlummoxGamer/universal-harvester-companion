package app.harvester.companion.browser.tabs

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.harvester.companion.R
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Floating frosted pill dock: Search (left) | + icon-only (center) | 3-dot Menu (right).
 */
@Composable
internal fun TabsTrayBottomDock(
    activeSection: TraySection,
    isListView: Boolean,
    sortMode: TabSortMode,
    groupStripEnabled: Boolean,
    recentlyClosedCount: Int,
    duplicateCount: Int,
    hasModeTabs: Boolean,
    isPrivateLocked: Boolean,
    showOverflowMenu: Boolean,
    palette: TabsTrayPalette,
    onToggleOverflowMenu: (Boolean) -> Unit,
    onOpenSearch: () -> Unit,
    onToggleViewMode: () -> Unit,
    onPrimaryCta: () -> Unit,
    onStartMultiSelect: () -> Unit,
    onOpenNewGroupDialog: () -> Unit,
    onAutoGroupByDomain: () -> Unit,
    onOpenSortSheet: () -> Unit,
    onToggleGroupStrip: (Boolean) -> Unit,
    onOpenRecentlyClosed: () -> Unit,
    onBookmarkAllModeTabs: () -> Unit,
    onShareAllModeTabs: () -> Unit,
    onCloseDuplicates: () -> Unit,
    onOpenSettings: () -> Unit,
    onCloseAllInSection: () -> Unit
) {
    val menuBg = if (palette.isPrivateTheme) Color(0xFF1A142D) else MaterialTheme.colorScheme.background
    val menuText = palette.onSurface
    val menuSubtle = palette.onSurfaceSubtle

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 24.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            color = palette.chromeBg,
            shape = CircleShape,
            shadowElevation = if (palette.isDark) 14.dp else 8.dp,
            modifier = Modifier
                .border(
                    width = 1.dp,
                    brush = Brush.verticalGradient(
                        listOf(palette.glassHighlight, palette.subtleBorder)
                    ),
                    shape = CircleShape
                )
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                IconButton(
                    onClick = onOpenSearch,
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                ) {
                    Icon(
                        painter = painterResource(id = R.drawable.fx_ic_search_24),
                        contentDescription = "Search tabs",
                        tint = palette.onSurface,
                        modifier = Modifier.size(20.dp)
                    )
                }

                Surface(
                    shape = CircleShape,
                    color = palette.accentStrong,
                    shadowElevation = 4.dp,
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onPrimaryCta)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            painter = painterResource(id = R.drawable.uh_ic_plus_24),
                            contentDescription = when (activeSection) {
                                TraySection.NORMAL -> "New tab"
                                TraySection.PRIVATE -> "New private tab"
                                TraySection.GROUPS -> "New group"
                            },
                            tint = palette.onAccent,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }

                Box {
                    IconButton(
                        onClick = { onToggleOverflowMenu(true) },
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                    ) {
                        Icon(
                            painter = painterResource(id = R.drawable.fx_ic_more_24),
                            contentDescription = "Tab options",
                            tint = palette.onSurface,
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    DropdownMenu(
                        expanded = showOverflowMenu,
                        onDismissRequest = { onToggleOverflowMenu(false) },
                        containerColor = menuBg,
                        shape = RoundedCornerShape(18.dp)
                    ) {
                        val isPrivate = activeSection == TraySection.PRIVATE
                        val canOperateOnTabs = hasModeTabs && !(isPrivate && isPrivateLocked)

                        if (activeSection != TraySection.GROUPS && canOperateOnTabs) {
                            DropdownMenuItem(
                                text = { Text("Select tabs", color = menuText, fontSize = 14.sp, fontWeight = FontWeight.Medium) },
                                leadingIcon = {
                                    Icon(
                                        painter = painterResource(id = R.drawable.fx_ic_check_24),
                                        contentDescription = null,
                                        tint = menuText,
                                        modifier = Modifier.size(18.dp)
                                    )
                                },
                                onClick = {
                                    onToggleOverflowMenu(false)
                                    onStartMultiSelect()
                                }
                            )
                        }

                        if (!(isPrivate && isPrivateLocked)) {
                            DropdownMenuItem(
                                text = { Text("New tab group", color = menuText, fontSize = 14.sp, fontWeight = FontWeight.Medium) },
                                leadingIcon = {
                                    Icon(
                                        painter = painterResource(id = R.drawable.uh_ic_tab_groups_24),
                                        contentDescription = null,
                                        tint = menuText,
                                        modifier = Modifier.size(18.dp)
                                    )
                                },
                                onClick = {
                                    onToggleOverflowMenu(false)
                                    onOpenNewGroupDialog()
                                }
                            )
                        }

                        if (activeSection != TraySection.GROUPS && canOperateOnTabs) {
                            DropdownMenuItem(
                                text = { Text("Auto-group by domain", color = menuText, fontSize = 14.sp, fontWeight = FontWeight.Medium) },
                                leadingIcon = {
                                    Icon(
                                        painter = painterResource(id = R.drawable.uh_ic_tab_groups_24),
                                        contentDescription = null,
                                        tint = palette.accent,
                                        modifier = Modifier.size(18.dp)
                                    )
                                },
                                onClick = {
                                    onToggleOverflowMenu(false)
                                    onAutoGroupByDomain()
                                }
                            )
                        }

                        if (activeSection != TraySection.GROUPS) {
                            DropdownMenuItem(
                                text = {
                                    Column {
                                        Text("Sort tabs", color = menuText, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                        Text(
                                            text = sortMode.label,
                                            fontSize = 11.sp,
                                            color = menuSubtle
                                        )
                                    }
                                },
                                leadingIcon = {
                                    Icon(
                                        painter = painterResource(id = R.drawable.uh_ic_sort_24),
                                        contentDescription = null,
                                        tint = menuText,
                                        modifier = Modifier.size(18.dp)
                                    )
                                },
                                onClick = {
                                    onToggleOverflowMenu(false)
                                    onOpenSortSheet()
                                }
                            )
                        }

                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = if (isListView) "Grid view" else "List view",
                                    color = menuText,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    painter = painterResource(
                                        id = if (isListView) R.drawable.uh_ic_tab_groups_24 else R.drawable.uh_ic_list_view_24
                                    ),
                                    contentDescription = null,
                                    tint = menuText,
                                    modifier = Modifier.size(18.dp)
                                )
                            },
                            onClick = {
                                onToggleOverflowMenu(false)
                                onToggleViewMode()
                            }
                        )

                        DropdownMenuItem(
                            text = {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Column(modifier = Modifier.weight(1f, fill = false)) {
                                        Text("Group tab strip", color = menuText, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                        Text(
                                            text = if (groupStripEnabled) "Shown near address bar" else "Hidden",
                                            fontSize = 11.sp,
                                            color = menuSubtle
                                        )
                                    }
                                    Switch(
                                        checked = groupStripEnabled,
                                        onCheckedChange = { onToggleGroupStrip(it) },
                                        modifier = Modifier.scale(0.8f)
                                    )
                                }
                            },
                            leadingIcon = {
                                Icon(
                                    painter = painterResource(id = R.drawable.uh_ic_tab_modern_24),
                                    contentDescription = null,
                                    tint = menuText,
                                    modifier = Modifier.size(18.dp)
                                )
                            },
                            onClick = { onToggleGroupStrip(!groupStripEnabled) }
                        )

                        HorizontalDivider(color = palette.subtleBorder, modifier = Modifier.padding(vertical = 4.dp))

                        if (!isPrivate) {
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = if (recentlyClosedCount > 0) "Recently closed ($recentlyClosedCount)" else "Recently closed",
                                        color = menuText,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                },
                                leadingIcon = {
                                    Icon(
                                        painter = painterResource(id = R.drawable.ic_history),
                                        contentDescription = null,
                                        tint = menuText,
                                        modifier = Modifier.size(18.dp)
                                    )
                                },
                                onClick = {
                                    onToggleOverflowMenu(false)
                                    onOpenRecentlyClosed()
                                }
                            )
                        }

                        if (activeSection == TraySection.NORMAL && hasModeTabs) {
                            DropdownMenuItem(
                                text = { Text("Bookmark all tabs", color = menuText, fontSize = 14.sp, fontWeight = FontWeight.Medium) },
                                leadingIcon = {
                                    Icon(
                                        painter = painterResource(id = R.drawable.uh_ic_bookmark_24),
                                        contentDescription = null,
                                        tint = menuText,
                                        modifier = Modifier.size(18.dp)
                                    )
                                },
                                onClick = {
                                    onToggleOverflowMenu(false)
                                    onBookmarkAllModeTabs()
                                }
                            )
                        }

                        if (activeSection != TraySection.GROUPS && canOperateOnTabs) {
                            DropdownMenuItem(
                                text = { Text("Share all tabs", color = menuText, fontSize = 14.sp, fontWeight = FontWeight.Medium) },
                                leadingIcon = {
                                    Icon(
                                        painter = painterResource(id = R.drawable.uh_ic_share_24),
                                        contentDescription = null,
                                        tint = menuText,
                                        modifier = Modifier.size(18.dp)
                                    )
                                },
                                onClick = {
                                    onToggleOverflowMenu(false)
                                    onShareAllModeTabs()
                                }
                            )
                        }

                        if (activeSection != TraySection.GROUPS && duplicateCount > 0 && canOperateOnTabs) {
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = "Close $duplicateCount duplicate ${if (duplicateCount == 1) "tab" else "tabs"}",
                                        color = menuText,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                },
                                leadingIcon = {
                                    Icon(
                                        painter = painterResource(id = R.drawable.uh_ic_copy_24),
                                        contentDescription = null,
                                        tint = menuText,
                                        modifier = Modifier.size(18.dp)
                                    )
                                },
                                onClick = {
                                    onToggleOverflowMenu(false)
                                    onCloseDuplicates()
                                }
                            )
                        }

                        DropdownMenuItem(
                            text = { Text("Tab settings", color = menuText, fontSize = 14.sp, fontWeight = FontWeight.Medium) },
                            leadingIcon = {
                                Icon(
                                    painter = painterResource(id = R.drawable.fx_ic_settings_24),
                                    contentDescription = null,
                                    tint = menuText,
                                    modifier = Modifier.size(18.dp)
                                )
                            },
                            onClick = {
                                onToggleOverflowMenu(false)
                                onOpenSettings()
                            }
                        )

                        if (activeSection != TraySection.GROUPS && hasModeTabs) {
                            HorizontalDivider(color = palette.subtleBorder, modifier = Modifier.padding(vertical = 4.dp))
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = if (isPrivate) "Close all private tabs" else "Close all tabs",
                                        color = Color(0xFFF87171),
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                },
                                leadingIcon = {
                                    Icon(
                                        painter = painterResource(id = R.drawable.fx_ic_delete_24),
                                        contentDescription = null,
                                        tint = Color(0xFFF87171),
                                        modifier = Modifier.size(18.dp)
                                    )
                                },
                                onClick = {
                                    onToggleOverflowMenu(false)
                                    onCloseAllInSection()
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun TabsUndoSnackbar(
    batch: UndoTabBatch?,
    palette: TabsTrayPalette,
    onUndo: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    AnimatedVisibility(
        visible = batch != null,
        enter = slideInVertically { it / 2 } + fadeIn(),
        exit = slideOutVertically { it / 2 } + fadeOut(),
        modifier = modifier
    ) {
        if (batch != null) {
            val scope = rememberCoroutineScope()
            val density = LocalDensity.current
            val swipeDismissPx = with(density) { 88.dp.toPx() }
            val dragOffsetX = remember(batch.batchId) { Animatable(0f) }
            val accentTint = if (batch.wasPrivate) PrivateAccentColor else Color(0xFF7DD3FC)
            val glassTint = if (palette.isDark) {
                Color(0xFF191528).copy(alpha = 0.78f)
            } else {
                Color(0xFF181C24).copy(alpha = 0.80f)
            }
            val capsuleShape = RoundedCornerShape(26.dp)

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center
            ) {
                Surface(
                    shape = capsuleShape,
                    color = glassTint,
                    shadowElevation = 8.dp,
                    modifier = Modifier
                        .wrapContentWidth()
                        .widthIn(min = 210.dp, max = 328.dp)
                        .offset { IntOffset(dragOffsetX.value.roundToInt(), 0) }
                        .graphicsLayer {
                            val ratio = (abs(dragOffsetX.value) / (swipeDismissPx * 1.4f)).coerceIn(0f, 0.82f)
                            alpha = 1f - ratio
                        }
                        .pointerInput(batch.batchId) {
                            detectHorizontalDragGestures(
                                onHorizontalDrag = { change, dragAmount ->
                                    change.consume()
                                    scope.launch { dragOffsetX.snapTo(dragOffsetX.value + dragAmount) }
                                },
                                onDragEnd = {
                                    if (abs(dragOffsetX.value) >= swipeDismissPx) {
                                        onDismiss()
                                    } else {
                                        scope.launch {
                                            dragOffsetX.animateTo(
                                                0f,
                                                spring(stiffness = Spring.StiffnessMediumLow)
                                            )
                                        }
                                    }
                                },
                                onDragCancel = {
                                    scope.launch {
                                        dragOffsetX.animateTo(
                                            0f,
                                            spring(stiffness = Spring.StiffnessMediumLow)
                                        )
                                    }
                                }
                            )
                        }
                        .border(1.dp, Color.White.copy(alpha = 0.16f), capsuleShape)
                ) {
                    Row(
                        modifier = Modifier.padding(start = 14.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = batch.label,
                            color = Color.White.copy(alpha = 0.94f),
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(16.dp))
                                .background(accentTint.copy(alpha = 0.18f))
                                .clickable(onClick = onUndo)
                                .padding(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = "UNDO",
                                color = accentTint,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.3.sp
                            )
                        }
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .clickable(onClick = onDismiss),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                painter = painterResource(id = R.drawable.fx_ic_close_24),
                                contentDescription = "Dismiss",
                                tint = Color.White.copy(alpha = 0.62f),
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

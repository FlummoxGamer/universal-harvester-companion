package app.harvester.companion.browser.tabs

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import app.harvester.companion.theme.uhIconPainter
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.harvester.companion.theme.UhIconId

@Composable
internal fun TabsTrayOverflowDropdown(
    expanded: Boolean,
    activeSection: TraySection,
    isListView: Boolean,
    sortMode: TabSortMode,
    groupStripEnabled: Boolean,
    recentlyClosedCount: Int,
    duplicateCount: Int,
    hasModeTabs: Boolean,
    isPrivateLocked: Boolean,
    palette: TabsTrayPalette,
    onDismiss: () -> Unit,
    onStartMultiSelect: () -> Unit,
    onOpenNewGroupDialog: () -> Unit,
    onAutoGroupByDomain: () -> Unit,
    onOpenSortSheet: () -> Unit,
    onToggleViewMode: () -> Unit,
    onToggleGroupStrip: (Boolean) -> Unit,
    onOpenRecentlyClosed: () -> Unit,
    onBookmarkAllModeTabs: () -> Unit,
    onShareAllModeTabs: () -> Unit,
    onCloseDuplicates: () -> Unit,
    onOpenSettings: () -> Unit,
    onCloseAllInSection: () -> Unit,
) {
    val menuBg = if (palette.isPrivateTheme) Color(0xFF1A142D) else MaterialTheme.colorScheme.background
    val menuText = palette.onSurface
    val menuSubtle = palette.onSurfaceSubtle

    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        containerColor = menuBg,
        shape = RoundedCornerShape(18.dp),
    ) {
        val isPrivate = activeSection == TraySection.PRIVATE
        val canOperateOnTabs = hasModeTabs && !(isPrivate && isPrivateLocked)

        if (activeSection != TraySection.GROUPS && canOperateOnTabs) {
            DropdownMenuItem(
                text = { Text("Select tabs", color = menuText, fontSize = 14.sp, fontWeight = FontWeight.Medium) },
                leadingIcon = {
                    Icon(
                        painter = uhIconPainter(id = UhIconId.UH_IC_CHECK_24),
                        contentDescription = null,
                        tint = menuText,
                        modifier = Modifier.size(18.dp),
                    )
                },
                onClick = {
                    onDismiss()
                    onStartMultiSelect()
                },
            )
        }

        if (!(isPrivate && isPrivateLocked)) {
            DropdownMenuItem(
                text = { Text("New tab group", color = menuText, fontSize = 14.sp, fontWeight = FontWeight.Medium) },
                leadingIcon = {
                    Icon(
                        painter = uhIconPainter(id = UhIconId.UH_IC_TAB_GROUPS_24),
                        contentDescription = null,
                        tint = menuText,
                        modifier = Modifier.size(18.dp),
                    )
                },
                onClick = {
                    onDismiss()
                    onOpenNewGroupDialog()
                },
            )
        }

        if (activeSection != TraySection.GROUPS && canOperateOnTabs) {
            DropdownMenuItem(
                text = { Text("Auto-group by domain", color = menuText, fontSize = 14.sp, fontWeight = FontWeight.Medium) },
                leadingIcon = {
                    Icon(
                        painter = uhIconPainter(id = UhIconId.UH_IC_TAB_GROUPS_24),
                        contentDescription = null,
                        tint = palette.accent,
                        modifier = Modifier.size(18.dp),
                    )
                },
                onClick = {
                    onDismiss()
                    onAutoGroupByDomain()
                },
            )
        }

        if (activeSection != TraySection.GROUPS) {
            DropdownMenuItem(
                text = {
                    Column {
                        Text("Sort tabs", color = menuText, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        Text(text = sortMode.label, fontSize = 11.sp, color = menuSubtle)
                    }
                },
                leadingIcon = {
                    Icon(
                        painter = uhIconPainter(id = UhIconId.UH_IC_SORT_24),
                        contentDescription = null,
                        tint = menuText,
                        modifier = Modifier.size(18.dp),
                    )
                },
                onClick = {
                    onDismiss()
                    onOpenSortSheet()
                },
            )
        }

        DropdownMenuItem(
            text = {
                Text(
                    text = if (isListView) "Grid view" else "List view",
                    color = menuText,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                )
            },
            leadingIcon = {
                Icon(
                    painter = uhIconPainter(
                        id = if (isListView) UhIconId.UH_IC_TAB_GROUPS_24 else UhIconId.UH_IC_LIST_VIEW_24
                    ),
                    contentDescription = null,
                    tint = menuText,
                    modifier = Modifier.size(18.dp),
                )
            },
            onClick = {
                onDismiss()
                onToggleViewMode()
            },
        )

        DropdownMenuItem(
            text = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Column(modifier = Modifier.weight(1f, fill = false)) {
                        Text("Group tab strip", color = menuText, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        Text(
                            text = if (groupStripEnabled) "Shown near address bar" else "Hidden",
                            fontSize = 11.sp,
                            color = menuSubtle,
                        )
                    }
                    Switch(
                        checked = groupStripEnabled,
                        onCheckedChange = { onToggleGroupStrip(it) },
                        modifier = Modifier.scale(0.8f),
                    )
                }
            },
            leadingIcon = {
                Icon(
                    painter = uhIconPainter(id = UhIconId.UH_IC_TAB_MODERN_24),
                    contentDescription = null,
                    tint = menuText,
                    modifier = Modifier.size(18.dp),
                )
            },
            onClick = { onToggleGroupStrip(!groupStripEnabled) },
        )

        HorizontalDivider(color = palette.subtleBorder, modifier = Modifier.padding(vertical = 4.dp))

        if (!isPrivate) {
            DropdownMenuItem(
                text = {
                    Text(
                        text = if (recentlyClosedCount > 0) "Recently closed ($recentlyClosedCount)" else "Recently closed",
                        color = menuText,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                    )
                },
                leadingIcon = {
                    Icon(
                        painter = uhIconPainter(id = UhIconId.IC_HISTORY),
                        contentDescription = null,
                        tint = menuText,
                        modifier = Modifier.size(18.dp),
                    )
                },
                onClick = {
                    onDismiss()
                    onOpenRecentlyClosed()
                },
            )
        }

        if (activeSection == TraySection.NORMAL && hasModeTabs) {
            DropdownMenuItem(
                text = { Text("Bookmark all tabs", color = menuText, fontSize = 14.sp, fontWeight = FontWeight.Medium) },
                leadingIcon = {
                    Icon(
                        painter = uhIconPainter(id = UhIconId.UH_IC_BOOKMARK_24),
                        contentDescription = null,
                        tint = menuText,
                        modifier = Modifier.size(18.dp),
                    )
                },
                onClick = {
                    onDismiss()
                    onBookmarkAllModeTabs()
                },
            )
        }

        if (activeSection != TraySection.GROUPS && canOperateOnTabs) {
            DropdownMenuItem(
                text = { Text("Share all tabs", color = menuText, fontSize = 14.sp, fontWeight = FontWeight.Medium) },
                leadingIcon = {
                    Icon(
                        painter = uhIconPainter(id = UhIconId.UH_IC_SHARE_24),
                        contentDescription = null,
                        tint = menuText,
                        modifier = Modifier.size(18.dp),
                    )
                },
                onClick = {
                    onDismiss()
                    onShareAllModeTabs()
                },
            )
        }

        if (activeSection != TraySection.GROUPS && duplicateCount > 0 && canOperateOnTabs) {
            DropdownMenuItem(
                text = {
                    Text(
                        text = "Close $duplicateCount duplicate ${if (duplicateCount == 1) "tab" else "tabs"}",
                        color = menuText,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                    )
                },
                leadingIcon = {
                    Icon(
                        painter = uhIconPainter(id = UhIconId.UH_IC_COPY_24),
                        contentDescription = null,
                        tint = menuText,
                        modifier = Modifier.size(18.dp),
                    )
                },
                onClick = {
                    onDismiss()
                    onCloseDuplicates()
                },
            )
        }

        DropdownMenuItem(
            text = { Text("Tab settings", color = menuText, fontSize = 14.sp, fontWeight = FontWeight.Medium) },
            leadingIcon = {
                Icon(
                    painter = uhIconPainter(id = UhIconId.UH_IC_SETTINGS_24),
                    contentDescription = null,
                    tint = menuText,
                    modifier = Modifier.size(18.dp),
                )
            },
            onClick = {
                onDismiss()
                onOpenSettings()
            },
        )

        if (activeSection != TraySection.GROUPS && hasModeTabs) {
            HorizontalDivider(color = palette.subtleBorder, modifier = Modifier.padding(vertical = 4.dp))
            DropdownMenuItem(
                text = {
                    Text(
                        text = if (isPrivate) "Close all private tabs" else "Close all tabs",
                        color = Color(0xFFF87171),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                },
                leadingIcon = {
                    Icon(
                        painter = uhIconPainter(id = UhIconId.UH_IC_DELETE_24),
                        contentDescription = null,
                        tint = Color(0xFFF87171),
                        modifier = Modifier.size(18.dp),
                    )
                },
                onClick = {
                    onDismiss()
                    onCloseAllInSection()
                },
            )
        }
    }
}

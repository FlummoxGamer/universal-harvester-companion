package app.harvester.companion.browser.tabs

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import app.harvester.companion.R

/**
 * Floating frosted pill dock: Search (left) | + icon-only (center) | 3-dot Menu (right).
 * Overflow menu lives in [TabsTrayOverflowMenu.kt] and undo bar in [TabsTrayUndoSnackbar.kt].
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
    onCloseAllInSection: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 24.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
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
                    shape = CircleShape,
                ),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                IconButton(
                    onClick = onOpenSearch,
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape),
                ) {
                    Icon(
                        painter = painterResource(id = R.drawable.fx_ic_search_24),
                        contentDescription = "Search tabs",
                        tint = palette.onSurface,
                        modifier = Modifier.size(20.dp),
                    )
                }

                Surface(
                    shape = CircleShape,
                    color = palette.accentStrong,
                    shadowElevation = 4.dp,
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onPrimaryCta),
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
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }

                Box {
                    IconButton(
                        onClick = { onToggleOverflowMenu(true) },
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape),
                    ) {
                        Icon(
                            painter = painterResource(id = R.drawable.fx_ic_more_24),
                            contentDescription = "Tab options",
                            tint = palette.onSurface,
                            modifier = Modifier.size(20.dp),
                        )
                    }

                    TabsTrayOverflowDropdown(
                        expanded = showOverflowMenu,
                        activeSection = activeSection,
                        isListView = isListView,
                        sortMode = sortMode,
                        groupStripEnabled = groupStripEnabled,
                        recentlyClosedCount = recentlyClosedCount,
                        duplicateCount = duplicateCount,
                        hasModeTabs = hasModeTabs,
                        isPrivateLocked = isPrivateLocked,
                        palette = palette,
                        onDismiss = { onToggleOverflowMenu(false) },
                        onStartMultiSelect = onStartMultiSelect,
                        onOpenNewGroupDialog = onOpenNewGroupDialog,
                        onAutoGroupByDomain = onAutoGroupByDomain,
                        onOpenSortSheet = onOpenSortSheet,
                        onToggleViewMode = onToggleViewMode,
                        onToggleGroupStrip = onToggleGroupStrip,
                        onOpenRecentlyClosed = onOpenRecentlyClosed,
                        onBookmarkAllModeTabs = onBookmarkAllModeTabs,
                        onShareAllModeTabs = onShareAllModeTabs,
                        onCloseDuplicates = onCloseDuplicates,
                        onOpenSettings = onOpenSettings,
                        onCloseAllInSection = onCloseAllInSection,
                    )
                }
            }
        }
    }
}

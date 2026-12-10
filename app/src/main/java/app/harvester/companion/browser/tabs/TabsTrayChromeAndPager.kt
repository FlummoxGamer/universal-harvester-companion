package app.harvester.companion.browser.tabs

import android.content.Context
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import app.harvester.companion.theme.uhIconPainter
import androidx.compose.ui.unit.dp
import mozilla.components.browser.state.state.TabSessionState
import app.harvester.companion.theme.UhIconId

// --- Section: TabsTrayChrome ---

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
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                IconButton(
                    onClick = onOpenSearch,
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape),
                ) {
                    Icon(
                        painter = uhIconPainter(id = UhIconId.UH_IC_SEARCH_24),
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
                            painter = uhIconPainter(id = UhIconId.UH_IC_PLUS_24),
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
                            .size(48.dp)
                            .clip(CircleShape),
                    ) {
                        Icon(
                            painter = uhIconPainter(id = UhIconId.UH_IC_MORE_24),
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

// --- Section: TabsTrayPagerContent ---

@Composable
internal fun TabsTrayPagerContent(
    context: Context,
    pagerState: PagerState,
    activeSection: TraySection,
    isDark: Boolean,
    isListView: Boolean,
    isPrivateLocked: Boolean,
    isMultiSelect: Boolean,
    selectedIds: Set<String>,
    hasUndoBar: Boolean,
    sortMode: TabSortMode,
    searchQuery: String,
    normalData: TabCollectionData,
    privateData: TabCollectionData,
    groups: List<TabGroup>,
    tabsById: Map<String, TabSessionState>,
    selectedTabId: String?,
    pinnedIdSet: Set<String>,
    mutedIdSet: Set<String>,
    autoFocusedKeys: Set<String>,
    actions: TabsTrayActions,
    onMarkAutoFocused: (String) -> Unit,
    onToggleSelectId: (String) -> Unit,
    onOpenGroupDetail: (String) -> Unit,
    onOpenEditGroup: (TabGroup) -> Unit,
    onRequestAddToGroup: (List<String>, Boolean) -> Unit,
    onRequestCreateGroup: (List<String>, Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    HorizontalPager(
        state = pagerState,
        userScrollEnabled = !isMultiSelect,
        modifier = modifier,
    ) { pageIndex ->
        when (TraySection.entries[pageIndex]) {
            TraySection.NORMAL -> {
                val normalPalette = rememberTabsTrayPalette(isDark = isDark, isPrivateSection = false)
                val focusKey = "normal_${isListView}"
                TabCollectionPage(
                    isPrivate = false,
                    isPrivateLocked = false,
                    isListView = isListView,
                    sortMode = sortMode,
                    searchQuery = searchQuery,
                    pinnedTabs = normalData.pinnedTabs,
                    trayItems = normalData.trayItems,
                    inactiveTabs = normalData.inactiveTabs,
                    selectedTabId = selectedTabId,
                    pinnedIdSet = pinnedIdSet,
                    mutedIdSet = mutedIdSet,
                    isMultiSelect = isMultiSelect && activeSection == TraySection.NORMAL,
                    selectedIds = selectedIds,
                    hasUndoBar = hasUndoBar,
                    hasAutoFocusedThisTray = focusKey in autoFocusedKeys,
                    onMarkAutoFocused = { onMarkAutoFocused(focusKey) },
                    palette = normalPalette,
                    actions = actions,
                    onToggleSelectId = onToggleSelectId,
                    onOpenGroupDetail = { onOpenGroupDetail(it.id) },
                    onEditGroup = onOpenEditGroup,
                    onRequestAddTabToGroup = { tab -> onRequestAddToGroup(listOf(tab.id), false) },
                    onRequestMergeCreateGroup = onRequestCreateGroup,
                    onCloseAllInactive = {
                        val ids = normalData.inactiveTabs.map { it.id }
                        if (ids.isNotEmpty()) {
                            actions.onCloseTabsBatch(
                                ids,
                                "Closed ${ids.size} inactive ${if (ids.size == 1) "tab" else "tabs"}",
                                false,
                            )
                        }
                    },
                    onResetSortToManual = {
                        TabMetaStore.setSortMode(context, TabSortMode.MANUAL)
                    },
                )
            }

            TraySection.PRIVATE -> {
                val privatePalette = rememberTabsTrayPalette(isDark = isDark, isPrivateSection = true)
                val focusKey = "private_${isListView}"
                TabCollectionPage(
                    isPrivate = true,
                    isPrivateLocked = isPrivateLocked,
                    isListView = isListView,
                    sortMode = sortMode,
                    searchQuery = searchQuery,
                    pinnedTabs = emptyList(),
                    trayItems = privateData.trayItems,
                    inactiveTabs = emptyList(),
                    selectedTabId = selectedTabId,
                    pinnedIdSet = emptySet(),
                    mutedIdSet = mutedIdSet,
                    isMultiSelect = isMultiSelect && activeSection == TraySection.PRIVATE,
                    selectedIds = selectedIds,
                    hasUndoBar = hasUndoBar,
                    hasAutoFocusedThisTray = focusKey in autoFocusedKeys,
                    onMarkAutoFocused = { onMarkAutoFocused(focusKey) },
                    palette = privatePalette,
                    actions = actions,
                    onToggleSelectId = onToggleSelectId,
                    onOpenGroupDetail = { onOpenGroupDetail(it.id) },
                    onEditGroup = onOpenEditGroup,
                    onRequestAddTabToGroup = { tab -> onRequestAddToGroup(listOf(tab.id), true) },
                    onRequestMergeCreateGroup = onRequestCreateGroup,
                    onCloseAllInactive = {},
                    onResetSortToManual = {
                        TabMetaStore.setSortMode(context, TabSortMode.MANUAL)
                    },
                )
            }

            TraySection.GROUPS -> {
                val groupsPalette = rememberTabsTrayPalette(isDark = isDark, isPrivateSection = false)
                GroupsDirectoryPage(
                    groups = groups,
                    tabsById = tabsById,
                    selectedTabId = selectedTabId,
                    isListView = isListView,
                    isPrivateLocked = isPrivateLocked,
                    searchQuery = searchQuery,
                    palette = groupsPalette,
                    actions = actions,
                    onOpenGroupDetail = { onOpenGroupDetail(it.id) },
                    onEditGroup = onOpenEditGroup,
                )
            }
        }
    }
}

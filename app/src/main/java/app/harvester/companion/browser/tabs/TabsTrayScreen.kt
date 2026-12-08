package app.harvester.companion.browser.tabs

import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.harvester.companion.SettingsPrefs
import app.harvester.companion.ThemePrefs
import kotlinx.coroutines.launch
import mozilla.components.browser.state.state.TabSessionState

@Composable
fun TabsTrayScreen(
    tabs: List<TabSessionState>,
    groups: List<TabGroup>,
    selectedTabId: String?,
    actions: TabsTrayActions,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    val themeMode by ThemePrefs.modeFlow(context).collectAsState()
    val systemDark = isSystemInDarkTheme()
    val isDark = when (themeMode) {
        ThemePrefs.MODE_DARK -> true
        ThemePrefs.MODE_LIGHT -> false
        else -> systemDark
    }

    val initialPrivate = remember { tabs.find { it.id == selectedTabId }?.content?.private ?: false }
    val pagerState = rememberPagerState(
        initialPage = if (initialPrivate) TraySection.PRIVATE.ordinal else TraySection.NORMAL.ordinal,
        pageCount = { TraySection.entries.size },
    )
    val activeSection = TraySection.entries[pagerState.currentPage]
    val palette = rememberTabsTrayPalette(
        isDark = isDark,
        isPrivateSection = activeSection == TraySection.PRIVATE,
    )

    val pinnedIds by TabMetaStore.pinnedIdsFlow.collectAsState()
    val pinnedIdSet = remember(pinnedIds) { pinnedIds.toSet() }
    val sortMode by TabMetaStore.sortModeFlow.collectAsState()
    val mutedIdSet by TabMetaStore.mutedTabIdsFlow.collectAsState()
    val isPrivateLocked by PrivateLockManager.isLockedFlow.collectAsState()

    val normalOrder by TabGroupStore.normalOrderFlow.collectAsState()
    val privateOrder by TabGroupStore.privateOrderFlow.collectAsState()
    val normalTrayOrder by TabGroupStore.normalTrayOrderFlow.collectAsState()
    val privateTrayOrder by TabGroupStore.privateTrayOrderFlow.collectAsState()
    val lastAccessedMap by TabHistoryStore.lastAccessedFlow.collectAsState()
    val recentlyClosed by TabHistoryStore.recentlyClosedFlow.collectAsState()
    val activeUndo by TabHistoryStore.activeUndoFlow.collectAsState()

    val tabViewMode by SettingsPrefs.tabViewModeFlow(context).collectAsState()
    val isListView = tabViewMode == 1
    val groupStripEnabled by SettingsPrefs.tabGroupStripFlow(context).collectAsState()
    val recentlyClosedEnabled by SettingsPrefs.tabRecentlyClosedEnabledFlow(context).collectAsState()

    var inactiveDays by remember {
        mutableIntStateOf(SettingsPrefs.getInt(context, SettingsPrefs.K_TAB_INACTIVE_DAYS, 14))
    }
    var blockPrivateScreenshots by remember {
        mutableStateOf(SettingsPrefs.getBool(context, SettingsPrefs.K_TAB_PRIVATE_SECURE_SCREEN, true))
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                inactiveDays = SettingsPrefs.getInt(context, SettingsPrefs.K_TAB_INACTIVE_DAYS, 14)
                val secureNow = SettingsPrefs.getBool(context, SettingsPrefs.K_TAB_PRIVATE_SECURE_SCREEN, true)
                if (secureNow != blockPrivateScreenshots) {
                    blockPrivateScreenshots = secureNow
                    actions.onPrivateSecurePrefChanged(secureNow)
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    var isSearchOpen by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var isMultiSelect by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var showOverflowMenu by remember { mutableStateOf(false) }
    var autoFocusedKeys by remember { mutableStateOf<Set<String>>(emptySet()) }

    var activeGroupDetailId by remember { mutableStateOf<String?>(null) }
    var createGroupDraft by remember { mutableStateOf<CreateGroupDraft?>(null) }
    var addToGroupTabIds by remember { mutableStateOf<Pair<List<String>, Boolean>?>(null) }
    var showSortSheet by remember { mutableStateOf(false) }
    var showRecentlyClosed by remember { mutableStateOf(false) }

    val normalTabs = remember(tabs) { tabs.filter { !it.content.private } }
    val privateTabs = remember(tabs) { tabs.filter { it.content.private } }
    val tabsById = remember(tabs) { tabs.associateBy { it.id } }

    LaunchedEffect(normalTabs, privateTabs) {
        val validNormal = normalTabs.map { it.id }.toSet()
        val validPrivate = privateTabs.map { it.id }.toSet()
        TabGroupStore.syncOrderWithTabs(normalTabs.map { it.id }, isPrivate = false)
        TabGroupStore.syncOrderWithTabs(privateTabs.map { it.id }, isPrivate = true)
        TabGroupStore.cleanupOrphanedTabs(validNormal, validPrivate)
        TabMetaStore.prunePinned(validNormal)
        TabMetaStore.pruneMuted(validNormal + validPrivate)
        TabHistoryStore.ensureTracked(validNormal)
        TabHistoryStore.pruneAccessToValid(validNormal)
    }

    LaunchedEffect(activeSection) {
        actions.onPrivateSectionVisible(activeSection == TraySection.PRIVATE)
        if (isMultiSelect) {
            isMultiSelect = false
            selectedIds = emptySet()
        }
    }

    val normalData = remember(
        normalTabs, groups, normalOrder, normalTrayOrder, pinnedIds, pinnedIdSet,
        sortMode, lastAccessedMap, inactiveDays, selectedTabId, searchQuery
    ) {
        buildCollectionData(
            modeTabs = normalTabs,
            modeGroups = groups.filter { !it.isPrivate },
            manualOrder = normalOrder,
            trayOrder = normalTrayOrder,
            pinnedOrder = pinnedIds,
            pinnedSet = pinnedIdSet,
            sortMode = sortMode,
            lastAccessedMap = lastAccessedMap,
            inactiveDays = inactiveDays,
            selectedTabId = selectedTabId,
            searchQuery = searchQuery,
            isPrivate = false,
        )
    }

    val privateData = remember(
        privateTabs, groups, privateOrder, privateTrayOrder, sortMode, lastAccessedMap, selectedTabId, searchQuery
    ) {
        buildCollectionData(
            modeTabs = privateTabs,
            modeGroups = groups.filter { it.isPrivate },
            manualOrder = privateOrder,
            trayOrder = privateTrayOrder,
            pinnedOrder = emptyList(),
            pinnedSet = emptySet(),
            sortMode = sortMode,
            lastAccessedMap = lastAccessedMap,
            inactiveDays = 0,
            selectedTabId = selectedTabId,
            searchQuery = searchQuery,
            isPrivate = true,
        )
    }

    val activeModeTabs = if (activeSection == TraySection.PRIVATE) privateTabs else normalTabs
    val activeDuplicates = remember(activeModeTabs, pinnedIdSet, selectedTabId) {
        findDuplicateTabs(activeModeTabs, pinnedIdSet, selectedTabId)
    }
    val visibleGroupsCount = remember(groups, tabsById, isPrivateLocked) {
        groups.count { g ->
            (!g.isPrivate || !isPrivateLocked) && g.tabIds.any { it in tabsById }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(palette.pageBg),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            when {
                isMultiSelect -> {
                    val selectableIds = remember(activeSection, normalData, privateData) {
                        val items = if (activeSection == TraySection.PRIVATE) privateData.trayItems else normalData.trayItems
                        items.filterIsInstance<TrayItem.SingleTabItem>().map { it.tab.id }
                    }
                    MultiSelectTopBar(
                        selectedCount = selectedIds.size,
                        totalSelectableCount = selectableIds.size,
                        palette = palette,
                        onSelectAll = { selectedIds = selectableIds.toSet() },
                        onClearSelection = { selectedIds = emptySet() },
                        onDone = {
                            isMultiSelect = false
                            selectedIds = emptySet()
                        },
                    )
                }
                isSearchOpen -> {
                    TabsSearchTopBar(
                        query = searchQuery,
                        palette = palette,
                        onQueryChange = { searchQuery = it },
                        onCloseSearch = {
                            searchQuery = ""
                            isSearchOpen = false
                        },
                    )
                }
                else -> {
                    TabsTrayTopHeader(
                        activeSection = activeSection,
                        normalCount = normalTabs.size,
                        privateCount = privateTabs.size,
                        groupsCount = visibleGroupsCount,
                        palette = palette,
                        onSelectSection = { section ->
                            scope.launch { pagerState.animateScrollToPage(section.ordinal) }
                        },
                    )
                }
            }

            TabsTrayPagerContent(
                context = context,
                pagerState = pagerState,
                activeSection = activeSection,
                isDark = isDark,
                isListView = isListView,
                isPrivateLocked = isPrivateLocked,
                isMultiSelect = isMultiSelect,
                selectedIds = selectedIds,
                hasUndoBar = activeUndo != null,
                sortMode = sortMode,
                searchQuery = searchQuery,
                normalData = normalData,
                privateData = privateData,
                groups = groups,
                tabsById = tabsById,
                selectedTabId = selectedTabId,
                pinnedIdSet = pinnedIdSet,
                mutedIdSet = mutedIdSet,
                autoFocusedKeys = autoFocusedKeys,
                actions = actions,
                onMarkAutoFocused = { key -> autoFocusedKeys = autoFocusedKeys + key },
                onToggleSelectId = { id ->
                    selectedIds = if (id in selectedIds) selectedIds - id else selectedIds + id
                },
                onOpenGroupDetail = { activeGroupDetailId = it },
                onOpenEditGroup = { grp ->
                    createGroupDraft = CreateGroupDraft(
                        tabIds = grp.tabIds,
                        isPrivate = grp.isPrivate,
                        editingGroup = grp,
                    )
                },
                onRequestAddToGroup = { ids, isPriv -> addToGroupTabIds = ids to isPriv },
                onRequestCreateGroup = { ids, isPriv ->
                    createGroupDraft = CreateGroupDraft(tabIds = ids, isPrivate = isPriv)
                },
                modifier = Modifier.weight(1f),
            )
        }

        TabsTrayBottomOverlay(
            context = context,
            activeSection = activeSection,
            isMultiSelect = isMultiSelect,
            selectedIds = selectedIds,
            isListView = isListView,
            sortMode = sortMode,
            groupStripEnabled = groupStripEnabled,
            recentlyClosedCount = recentlyClosed.size,
            activeDuplicates = activeDuplicates,
            activeModeTabs = activeModeTabs,
            normalTabs = normalTabs,
            isPrivateLocked = isPrivateLocked,
            showOverflowMenu = showOverflowMenu,
            activeUndo = activeUndo,
            palette = palette,
            actions = actions,
            onToggleOverflowMenu = { showOverflowMenu = it },
            onOpenSearch = { isSearchOpen = true },
            onStartMultiSelect = {
                isMultiSelect = true
                selectedIds = emptySet()
            },
            onClearMultiSelect = {
                isMultiSelect = false
                selectedIds = emptySet()
            },
            onUpdateAddToGroup = { addToGroupTabIds = it },
            onOpenCreateGroupDraft = { createGroupDraft = it },
            onOpenSortSheet = { showSortSheet = true },
            onOpenRecentlyClosed = { showRecentlyClosed = true },
        )
    }

    TabsTrayModals(
        context = context,
        groups = groups,
        tabsById = tabsById,
        selectedTabId = selectedTabId,
        pinnedIdSet = pinnedIdSet,
        mutedIdSet = mutedIdSet,
        isListView = isListView,
        isDark = isDark,
        sortMode = sortMode,
        recentlyClosed = recentlyClosed,
        recentlyClosedEnabled = recentlyClosedEnabled,
        activeGroupDetailId = activeGroupDetailId,
        onDismissGroupDetail = { activeGroupDetailId = null },
        addToGroupTabIds = addToGroupTabIds,
        onUpdateAddToGroup = { addToGroupTabIds = it },
        createGroupDraft = createGroupDraft,
        onUpdateCreateGroupDraft = { createGroupDraft = it },
        showSortSheet = showSortSheet,
        onDismissSortSheet = { showSortSheet = false },
        showRecentlyClosed = showRecentlyClosed,
        onDismissRecentlyClosed = { showRecentlyClosed = false },
        actions = actions,
    )
}

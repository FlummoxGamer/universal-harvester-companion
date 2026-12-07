package app.harvester.companion.browser.toolbar

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import app.harvester.companion.SearchEnginePrefs
import app.harvester.companion.browser.BrowserViewModel
import app.harvester.companion.browser.reader.ReaderModeManager
import app.harvester.companion.browser.tabs.InBrowserGroupTabStrip
import app.harvester.companion.browser.tabs.LandscapeTopTabStrip
import app.harvester.companion.browser.tabs.TabGroup
import app.harvester.companion.browser.tabs.TabGroupStore
import app.harvester.companion.browser.tabs.TabHistoryStore
import app.harvester.companion.browser.translate.UhTranslateStatusPill
import app.harvester.companion.browser.translate.UhTranslationManager
import app.harvester.companion.components.Components
import app.harvester.companion.search.UhSearchViewModel
import mozilla.components.browser.state.state.BrowserState
import mozilla.components.browser.state.state.TabSessionState

/**
 * Floating docked toolbar stack synchronized 1:1 with GeckoView viewport metrics.
 * Persistent dock height is measured excluding system insets and transient floating pills.
 */
@Composable
internal fun UhToolbarDockStack(
    viewModel: BrowserViewModel,
    searchViewModel: UhSearchViewModel,
    components: Components,
    browserState: BrowserState,
    selectedTab: TabSessionState?,
    allGroups: List<TabGroup>,
    pinnedTabIds: List<String>,
    activeGroup: TabGroup?,
    activeGroupMembers: List<TabSessionState>,
    actions: UhToolbarActions,
    isBrowser: Boolean,
    isHome: Boolean,
    isBarBottom: Boolean,
    isPrivateMode: Boolean,
    isPageLoading: Boolean,
    isDesktopMode: Boolean,
    isCurrentTabPinned: Boolean,
    isCurrentTabMuted: Boolean,
    isReaderActive: Boolean,
    isReaderEligible: Boolean,
    isSwipeFullscreenEnabled: Boolean,
    showLandscapeStrip: Boolean,
    showGroupStrip: Boolean,
    showFindInPage: Boolean,
    showZoomBar: Boolean,
    findQuery: String,
    findCurrent: Int,
    findTotal: Int,
    findMatchCase: Boolean,
    findWholeWord: Boolean,
    zoomPercent: Int,
    displayUrl: String,
    editText: String,
    pageProgress: Int,
    modeTabCount: Int,
    iconState: Int,
    scriptMatchCount: Int,
    isCaptureActive: Boolean,
    isTabTranslateBusy: Boolean,
    translateState: UhTranslationManager.State,
    searchEngine: SearchEnginePrefs.Entry,
    toolbarHideProgress: Float,
    onOpenSearchEnginePicker: () -> Unit,
) {
    val measuredDockHeightPx by viewModel.measuredToolbarHeightPx.collectAsState()
    val insetPaddingModifier = if (isBarBottom) Modifier.navigationBarsPadding() else Modifier.statusBarsPadding()

    @Composable
    fun persistentDockContent() {
        val dir = if (isBarBottom) 1f else -1f
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clipToBounds()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .onSizeChanged { size ->
                        if (isBrowser && !isHome) {
                            viewModel.updateMeasuredToolbarHeightPx(size.height)
                        }
                    }
                    .graphicsLayer {
                        translationY = dir * size.height * toolbarHideProgress
                        alpha = (1f - toolbarHideProgress * 0.96f).coerceIn(0f, 1f)
                    },
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                if (showLandscapeStrip && !isBarBottom && !isReaderActive) {
                    LandscapeTopTabStrip(
                        tabs = browserState.tabs,
                        groups = allGroups,
                        pinnedIds = pinnedTabIds,
                        selectedTabId = selectedTab?.id,
                        isPrivate = isPrivateMode,
                        applyStatusBarPadding = false,
                        onSelectTab = actions.selectStripTab,
                        onCloseTab = actions.closeStripTab,
                        onNewTab = { actions.openNewModeTab(isPrivateMode) }
                    )
                }

                if (showGroupStrip && isBarBottom && activeGroup != null) {
                    InBrowserGroupTabStrip(
                        group = activeGroup,
                        members = activeGroupMembers,
                        selectedTabId = selectedTab?.id,
                        onSelectTab = actions.selectStripTab,
                        onCloseTab = actions.closeStripTab,
                        onAddTabInGroup = {
                            val newId = components.useCases.tabsUseCases.addTab(
                                url = "about:blank",
                                selectTab = true,
                                private = activeGroup.isPrivate
                            )
                            TabGroupStore.addTabToGroup(activeGroup.id, newId)
                            if (!activeGroup.isPrivate) TabHistoryStore.recordTabAccess(newId)
                            actions.navigateToHomeSafe()
                        }
                    )
                }

                UHAddressBar(
                    url = displayUrl,
                    isEditing = false,
                    tabCount = modeTabCount,
                    iconState = iconState,
                    isWallpaperActive = isHome,
                    editText = editText,
                    progress = pageProgress,
                    isLoading = isPageLoading,
                    scriptMatchCount = scriptMatchCount,
                    isCaptureActive = isCaptureActive,
                    isDesktopMode = isDesktopMode,
                    isPrivate = isPrivateMode,
                    isCurrentTabPinned = isCurrentTabPinned,
                    isCurrentTabMuted = isCurrentTabMuted,
                    zoomPercent = zoomPercent,
                    isReaderEligible = isBrowser && isReaderEligible,
                    isReaderActive = isBrowser && isReaderActive,
                    isBarBottom = isBarBottom,
                    swipeFullscreenEnabled = isBrowser && isSwipeFullscreenEnabled && !isReaderActive,
                    onEnterImmersiveFullscreen = { viewModel.setImmersiveFullscreen(true) },
                    onEditTextChanged = { viewModel.onTextChanged(it) },
                    onSubmit = actions.onSearchSubmit,
                    onEditStart = {
                        viewModel.enterEditMode("")
                        searchViewModel.onQueryChanged("", isBarBottom, showCurrentTab = isBrowser)
                    },
                    onClear = {},
                    onSearchEngineClick = onOpenSearchEnginePicker,
                    onLockClick = actions.openTrustPanel,
                    onScriptMenuClick = { viewModel.openScriptsSheet() },
                    onReaderClick = { ReaderModeManager.toggleReader() },
                    onModeBadgeClick = { viewModel.openZoomBar() },
                    onReloadStopClick = actions.onReloadStop,
                    onMenuClick = actions.openMainMenu,
                    onTabCountClick = actions.openTabsTray,
                    onQuickNewTab = { actions.openNewModeTab(false) },
                    onQuickNewPrivateTab = { actions.openNewModeTab(true) },
                    onQuickDuplicateTab = actions.quickDuplicateCurrentTab,
                    onQuickTogglePinTab = actions.quickTogglePinCurrentTab,
                    onQuickToggleMuteTab = actions.quickToggleMuteCurrentTab,
                    onQuickCloseCurrentTab = { selectedTab?.let { actions.closeStripTab(it.id) } },
                    onQuickCloseAllTabs = actions.quickCloseAllModeTabs,
                    searchEngine = searchEngine,
                )

                if (showGroupStrip && !isBarBottom && activeGroup != null) {
                    InBrowserGroupTabStrip(
                        group = activeGroup,
                        members = activeGroupMembers,
                        selectedTabId = selectedTab?.id,
                        onSelectTab = actions.selectStripTab,
                        onCloseTab = actions.closeStripTab,
                        onAddTabInGroup = {
                            val runAdd = {
                                val newId = components.useCases.tabsUseCases.addTab(
                                    url = "about:blank",
                                    selectTab = true,
                                    private = activeGroup.isPrivate
                                )
                                TabGroupStore.addTabToGroup(activeGroup.id, newId)
                                if (!activeGroup.isPrivate) TabHistoryStore.recordTabAccess(newId)
                                actions.navigateToHomeSafe()
                            }
                            if (isBrowser) viewModel.capturePreviewThen(runAdd) else runAdd()
                        }
                    )
                }
            }
        }
    }

    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = if (isBarBottom) Alignment.BottomCenter else Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(insetPaddingModifier),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            val floatingShiftModifier = Modifier.graphicsLayer {
                val dir = if (isBarBottom) 1f else -1f
                translationY = dir * measuredDockHeightPx.toFloat() * toolbarHideProgress
            }

            if (isBarBottom) {
                if (isBrowser && !showFindInPage && !showZoomBar) {
                    Box(modifier = floatingShiftModifier) {
                        UhTranslateStatusPill(
                            mgrState = translateState,
                            isTabBusy = isTabTranslateBusy,
                            onOpenTranslateSheet = { viewModel.openTranslateSheet() },
                            onRetry = { UhTranslationManager.retryLastTranslation() },
                            onDismiss = { UhTranslationManager.dismissPill() },
                            onCancel = { UhTranslationManager.cancelActiveTranslation() },
                        )
                    }
                }
                if (isBrowser && showFindInPage) {
                    FindInPageBar(
                        query = findQuery,
                        current = findCurrent,
                        total = findTotal,
                        matchCase = findMatchCase,
                        wholeWord = findWholeWord,
                        onQueryChange = { viewModel.runFindInPage(it, true, selectedTab?.id) },
                        onToggleMatchCase = { viewModel.toggleFindMatchCase(selectedTab?.id) },
                        onToggleWholeWord = { viewModel.toggleFindWholeWord(selectedTab?.id) },
                        onPrev = { viewModel.runFindInPage(findQuery, false, selectedTab?.id) },
                        onNext = { viewModel.runFindInPage(findQuery, true, selectedTab?.id) },
                        onClose = { viewModel.closeFindInPage(selectedTab?.id) },
                        modifier = Modifier.imePadding()
                    )
                }
                if (isBrowser && showZoomBar) {
                    ZoomAdjustBar(
                        zoomPercent = zoomPercent,
                        onChange = { viewModel.setPageZoom(it) },
                        onDone = { viewModel.closeZoomBar() }
                    )
                }
                persistentDockContent()
            } else {
                persistentDockContent()
                if (isBrowser && showFindInPage) {
                    FindInPageBar(
                        query = findQuery,
                        current = findCurrent,
                        total = findTotal,
                        matchCase = findMatchCase,
                        wholeWord = findWholeWord,
                        onQueryChange = { viewModel.runFindInPage(it, true, selectedTab?.id) },
                        onToggleMatchCase = { viewModel.toggleFindMatchCase(selectedTab?.id) },
                        onToggleWholeWord = { viewModel.toggleFindWholeWord(selectedTab?.id) },
                        onPrev = { viewModel.runFindInPage(findQuery, false, selectedTab?.id) },
                        onNext = { viewModel.runFindInPage(findQuery, true, selectedTab?.id) },
                        onClose = { viewModel.closeFindInPage(selectedTab?.id) }
                    )
                }
                if (isBrowser && showZoomBar) {
                    ZoomAdjustBar(
                        zoomPercent = zoomPercent,
                        onChange = { viewModel.setPageZoom(it) },
                        onDone = { viewModel.closeZoomBar() }
                    )
                }
                if (isBrowser && !showFindInPage && !showZoomBar) {
                    Box(modifier = floatingShiftModifier) {
                        UhTranslateStatusPill(
                            mgrState = translateState,
                            isTabBusy = isTabTranslateBusy,
                            onOpenTranslateSheet = { viewModel.openTranslateSheet() },
                            onRetry = { UhTranslationManager.retryLastTranslation() },
                            onDismiss = { UhTranslationManager.dismissPill() },
                            onCancel = { UhTranslationManager.cancelActiveTranslation() },
                        )
                    }
                }
            }
        }
    }
}

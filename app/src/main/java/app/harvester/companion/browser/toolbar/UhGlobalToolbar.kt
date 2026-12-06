package app.harvester.companion.browser.toolbar

import android.content.res.Configuration
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import androidx.navigation.compose.currentBackStackEntryAsState
import app.harvester.companion.R
import app.harvester.companion.SessionRecorder
import app.harvester.companion.SettingsPrefs
import app.harvester.companion.UHApp
import app.harvester.companion.UserscriptManager
import app.harvester.companion.browser.BrowserViewModel
import app.harvester.companion.browser.reader.ReaderModeManager
import app.harvester.companion.browser.tabs.GROUP_STRIP_HEIGHT_DP
import app.harvester.companion.browser.tabs.InBrowserGroupTabStrip
import app.harvester.companion.browser.tabs.InBrowserPrivateLockOverlay
import app.harvester.companion.browser.tabs.LANDSCAPE_TAB_STRIP_HEIGHT_DP
import app.harvester.companion.browser.tabs.LandscapeTopTabStrip
import app.harvester.companion.browser.tabs.PrivateLockManager
import app.harvester.companion.browser.tabs.PrivateSessionNotificationManager
import app.harvester.companion.browser.tabs.TabGroupStore
import app.harvester.companion.browser.tabs.TabHistoryStore
import app.harvester.companion.browser.tabs.TabMetaStore
import app.harvester.companion.browser.translate.TranslateCornerOfferButton
import app.harvester.companion.browser.translate.TranslatePillPhase
import app.harvester.companion.browser.translate.UhTranslateStatusPill
import app.harvester.companion.browser.translate.UhTranslationManager
import app.harvester.companion.privacy.UhNavigationCompatState
import app.harvester.companion.search.UhSearchViewModel
import app.harvester.companion.search.ui.UhSearchScreen
import mozilla.components.browser.state.selector.selectedTab
import java.net.URI

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UhGlobalToolbar(
    viewModel: BrowserViewModel,
    navController: NavController,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val components = (context.applicationContext as UHApp).components
    val isEditing by viewModel.isEditing.collectAsState()
    val isBarBottom by viewModel.isBarBottom.collectAsState()
    val searchEngine by viewModel.searchEngine.collectAsState()
    val editText by viewModel.editText.collectAsState()
    val showFindInPage by viewModel.showFindInPage.collectAsState()
    val findQuery by viewModel.findQuery.collectAsState()
    val findCurrent by viewModel.findCurrent.collectAsState()
    val findTotal by viewModel.findTotal.collectAsState()
    val findMatchCase by viewModel.findMatchCase.collectAsState()
    val findWholeWord by viewModel.findWholeWord.collectAsState()
    val showZoomBar by viewModel.showZoomBar.collectAsState()
    val zoomPercent by viewModel.pageZoomPercent.collectAsState()
    val showScriptsSheet by viewModel.showScriptsSheet.collectAsState()
    val translateState by UhTranslationManager.state.collectAsState()

    val lifecycleOwner = LocalLifecycleOwner.current
    var isHostResumed by remember(lifecycleOwner) {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, _ ->
            isHostResumed = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val browserState by components.store.stateFlow.collectAsState()
    val selectedTab = browserState.selectedTab
    val allGroups by TabGroupStore.groupsFlow.collectAsState()
    val pinnedTabIds by TabMetaStore.pinnedIdsFlow.collectAsState()
    val mutedTabIds by TabMetaStore.mutedTabIdsFlow.collectAsState()
    val isPrivateLocked by PrivateLockManager.isLockedFlow.collectAsState()
    val groupStripEnabled by SettingsPrefs.tabGroupStripFlow(context).collectAsState()
    val landscapeStripEnabled by SettingsPrefs.tabLandscapeStripFlow(context).collectAsState()
    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE

    val activePopupExtension = browserState.extensions.values.firstOrNull { it.popupSession != null }
    val searchViewModel: UhSearchViewModel = viewModel()
    var showSearchEnginePicker by remember { mutableStateOf(false) }

    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentDestinationId = backStackEntry?.destination?.id
    val isHome = currentDestinationId == R.id.homeFragment || currentDestinationId == null
    val isBrowser = currentDestinationId == R.id.browserFragment

    LaunchedEffect(selectedTab?.id, selectedTab?.content?.url, selectedTab?.translationsState) {
        UhTranslationManager.syncFromGeckoTabState(
            tabId = selectedTab?.id,
            tabUrl = selectedTab?.content?.url,
            tabState = selectedTab?.translationsState,
        )
    }

    LaunchedEffect(isEditing, searchEngine.id, isBrowser) {
        if (isEditing) {
            searchViewModel.onQueryChanged(editText, isBarBottom, showCurrentTab = isBrowser)
        }
    }

    androidx.activity.compose.BackHandler(enabled = isEditing) {
        onDismiss()
    }

    if (!isHome && !isBrowser && !isEditing) {
        return
    }

    val pendingUrl by viewModel.pendingUrl.collectAsState()
    val liveNavTarget by UhNavigationCompatState.liveNavigationTarget.collectAsState()
    val rawTabUrl = selectedTab?.content?.url.orEmpty()
    val isPageLoading = isBrowser && (selectedTab?.content?.loading == true)
    val displayUrl = if (isBrowser) {
        UhNavigationCompatState.resolveEffectiveDisplayUrl(rawTabUrl, isPageLoading, pendingUrl, liveNavTarget)
    } else ""
    val pageTitle = if (isBrowser) (selectedTab?.content?.title ?: "") else ""
    val pageProgress = if (isBrowser) (selectedTab?.content?.progress ?: 0) else 0
    val isDesktopMode = isBrowser && (selectedTab?.content?.desktopMode == true)
    val isPrivateMode = selectedTab?.content?.private == true
    val modeTabCount = browserState.tabs.count { it.content.private == isPrivateMode }
    val isCurrentTabPinned = selectedTab != null && !isPrivateMode && (selectedTab.id in pinnedTabIds)
    val isCurrentTabMuted = selectedTab != null && (TabMetaStore.isTabMuted(selectedTab) || selectedTab.id in mutedTabIds)
    val activeGroup = remember(selectedTab?.id, allGroups) {
        val sid = selectedTab?.id ?: return@remember null
        allGroups.firstOrNull { sid in it.tabIds }
    }
    val activeGroupMembers = remember(activeGroup, browserState.tabs) {
        val grp = activeGroup ?: return@remember emptyList()
        val byId = browserState.tabs.associateBy { it.id }
        grp.tabIds.mapNotNull { byId[it] }
    }
    val showGroupStrip = isBrowser && groupStripEnabled && activeGroup != null && activeGroupMembers.isNotEmpty() && selectedTab?.content?.fullScreen != true
    val showLandscapeStrip = isLandscape && landscapeStripEnabled && browserState.tabs.any { it.content.private == isPrivateMode } && selectedTab?.content?.fullScreen != true

    LaunchedEffect(isBrowser, isBarBottom, showLandscapeStrip, showGroupStrip) {
        if (!isBrowser) {
            viewModel.updateChromeExtraDp(0, 0)
        } else {
            val topExtra = (if (showLandscapeStrip) LANDSCAPE_TAB_STRIP_HEIGHT_DP else 0) +
                (if (showGroupStrip && !isBarBottom) GROUP_STRIP_HEIGHT_DP else 0)
            val bottomExtra = if (showGroupStrip && isBarBottom) GROUP_STRIP_HEIGHT_DP else 0
            viewModel.updateChromeExtraDp(topExtra, bottomExtra)
        }
    }

    val currentHost = remember(displayUrl) {
        try {
            URI(displayUrl).host?.removePrefix("www.").orEmpty()
        } catch (_: Exception) {
            ""
        }
    }
    val scriptMatchCount = remember(displayUrl, showScriptsSheet) {
        if (isBrowser && displayUrl.isNotBlank() && displayUrl != "about:blank") {
            UserscriptManager.matchingEnabledCount(context, displayUrl)
        } else 0
    }
    val isCaptureActive = SessionRecorder.isActive()
    val readerState by ReaderModeManager.state.collectAsState()
    val isAutoHideEnabled by viewModel.isAutoHideBarEnabled.collectAsState()
    val isSwipeFullscreenEnabled by viewModel.isSwipeFullscreenEnabled.collectAsState()
    val isToolbarAutoHidden by viewModel.isToolbarAutoHidden.collectAsState()
    val isImmersiveFullscreen by viewModel.isImmersiveFullscreen.collectAsState()
    val isReaderFullscreen = isBrowser && readerState.isActive && readerState.prefs.isFullscreen
    val isAnyBrowserFullscreen = isBrowser && (isImmersiveFullscreen || isReaderFullscreen || selectedTab?.content?.fullScreen == true)
    val shouldHideToolbar = isBrowser && !isEditing && !showFindInPage && !showZoomBar && (
        isAnyBrowserFullscreen || (isAutoHideEnabled && isToolbarAutoHidden)
    )
    val toolbarHideProgress by animateFloatAsState(
        targetValue = if (shouldHideToolbar) 1f else 0f,
        animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
        label = "toolbarAutoHide"
    )
    val isTabSecure = selectedTab?.content?.securityInfo?.isSecure == true

    LaunchedEffect(isBrowser, isEditing, showFindInPage, showZoomBar) {
        if (!isBrowser || isEditing || showFindInPage || showZoomBar) {
            viewModel.setToolbarAutoHidden(false)
            if (!isBrowser) viewModel.setImmersiveFullscreen(false)
        }
    }
    LaunchedEffect(isSwipeFullscreenEnabled) {
        if (!isSwipeFullscreenEnabled && isImmersiveFullscreen) {
            viewModel.setImmersiveFullscreen(false)
        }
    }
    LaunchedEffect(Unit) {
        ReaderModeManager.openTranslateEvents.collect {
            viewModel.openTranslateSheet()
        }
    }

    val iconState = if (isBrowser) {
        when {
            displayUrl.startsWith("http://", ignoreCase = true) -> 2
            displayUrl.startsWith("https://", ignoreCase = true) && !isPageLoading && !isTabSecure -> 2
            displayUrl.startsWith("https://", ignoreCase = true) -> 1
            else -> 0
        }
    } else 0

    val actions = buildUhToolbarActions(
        context = context,
        components = components,
        viewModel = viewModel,
        searchViewModel = searchViewModel,
        navController = navController,
        browserState = browserState,
        selectedTab = selectedTab,
        isBrowser = isBrowser,
        isBarBottom = isBarBottom,
        isPrivateMode = isPrivateMode,
        isPageLoading = isPageLoading,
    )

    Box(modifier = modifier) {
        if (isEditing) {
            UhSearchScreen(
                viewModel = searchViewModel,
                isBarBottom = isBarBottom,
                addressBarContent = {
                    UHAddressBar(
                        url = displayUrl,
                        isEditing = true,
                        tabCount = modeTabCount,
                        iconState = iconState,
                        isWallpaperActive = false,
                        editText = editText,
                        isPrivate = isPrivateMode,
                        progress = 0,
                        isLoading = false,
                        scriptMatchCount = scriptMatchCount,
                        isCaptureActive = isCaptureActive,
                        onEditTextChanged = {
                            viewModel.onTextChanged(it)
                            searchViewModel.onQueryChanged(it, isBarBottom, showCurrentTab = isBrowser)
                        },
                        onSubmit = actions.onSearchSubmit,
                        onEditStart = {},
                        onClear = {
                            viewModel.onTextChanged("")
                            searchViewModel.clearQuery(isBarBottom, showCurrentTab = isBrowser)
                        },
                        onSearchEngineClick = { showSearchEnginePicker = true },
                        onLockClick = actions.openTrustPanel,
                        onScriptMenuClick = { viewModel.openScriptsSheet() },
                        onMenuClick = actions.openMainMenu,
                        onTabCountClick = actions.openTabsTray,
                        searchEngine = searchEngine
                    )
                },
                onDismiss = onDismiss,
                onSubmit = actions.onSearchSubmit,
                onFillUrl = actions.onFillUrl
            )
        } else {
            val barPositionModifier = when {
                isBarBottom -> Modifier.navigationBarsPadding()
                showLandscapeStrip -> Modifier
                else -> Modifier.statusBarsPadding()
            }
            val isTabTranslateBusy = selectedTab?.translationsState?.isTranslateProcessing == true ||
                selectedTab?.translationsState?.isRestoreProcessing == true
            val statusBarBackingColor = if (readerState.isActive) {
                Color(readerState.prefs.theme.bgColorInt)
            } else {
                MaterialTheme.colorScheme.background
            }

            if (showLandscapeStrip && isBarBottom && !readerState.isActive) {
                LandscapeTopTabStrip(
                    tabs = browserState.tabs,
                    groups = allGroups,
                    pinnedIds = pinnedTabIds,
                    selectedTabId = selectedTab?.id,
                    isPrivate = isPrivateMode,
                    applyStatusBarPadding = true,
                    onSelectTab = actions.selectStripTab,
                    onCloseTab = actions.closeStripTab,
                    onNewTab = { actions.openNewModeTab(isPrivateMode) },
                    modifier = Modifier.align(Alignment.TopCenter)
                )
            } else if (
                isBrowser &&
                selectedTab?.content?.fullScreen != true &&
                (isBarBottom || isImmersiveFullscreen || readerState.isActive)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .background(statusBarBackingColor)
                        .statusBarsPadding()
                )
            }
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = if (isBarBottom) Alignment.BottomCenter else Alignment.TopCenter
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .graphicsLayer {
                            val dir = if (isBarBottom) 1f else -1f
                            translationY = dir * size.height * toolbarHideProgress
                            alpha = (1f - toolbarHideProgress * 0.92f).coerceIn(0f, 1f)
                        },
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    if (showLandscapeStrip && !isBarBottom && !readerState.isActive) {
                        LandscapeTopTabStrip(
                            tabs = browserState.tabs,
                            groups = allGroups,
                            pinnedIds = pinnedTabIds,
                            selectedTabId = selectedTab?.id,
                            isPrivate = isPrivateMode,
                            applyStatusBarPadding = true,
                            onSelectTab = actions.selectStripTab,
                            onCloseTab = actions.closeStripTab,
                            onNewTab = { actions.openNewModeTab(isPrivateMode) }
                        )
                    }
                    if (isBrowser && isBarBottom && !showFindInPage && !showZoomBar) {
                        UhTranslateStatusPill(
                            mgrState = translateState,
                            isTabBusy = isTabTranslateBusy,
                            onOpenTranslateSheet = { viewModel.openTranslateSheet() },
                            onRetry = { UhTranslationManager.retryLastTranslation() },
                            onDismiss = { UhTranslationManager.dismissPill() },
                            onCancel = { UhTranslationManager.cancelActiveTranslation() },
                        )
                    }
                    if (isBrowser && showFindInPage && isBarBottom) {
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
                    if (isBrowser && showZoomBar && isBarBottom) {
                        ZoomAdjustBar(
                            zoomPercent = zoomPercent,
                            onChange = { viewModel.setPageZoom(it) },
                            onDone = { viewModel.closeZoomBar() }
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
                        isReaderEligible = isBrowser && readerState.isEligible,
                        isReaderActive = isBrowser && readerState.isActive,
                        isBarBottom = isBarBottom,
                        swipeFullscreenEnabled = isBrowser && isSwipeFullscreenEnabled && !readerState.isActive,
                        onEnterImmersiveFullscreen = { viewModel.setImmersiveFullscreen(true) },
                        onEditTextChanged = { viewModel.onTextChanged(it) },
                        onSubmit = actions.onSearchSubmit,
                        onEditStart = {
                            viewModel.enterEditMode("")
                            searchViewModel.onQueryChanged("", isBarBottom, showCurrentTab = isBrowser)
                        },
                        onClear = {},
                        onSearchEngineClick = { showSearchEnginePicker = true },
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
                        modifier = barPositionModifier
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
                    if (isBrowser && showFindInPage && !isBarBottom) {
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
                    if (isBrowser && showZoomBar && !isBarBottom) {
                        ZoomAdjustBar(
                            zoomPercent = zoomPercent,
                            onChange = { viewModel.setPageZoom(it) },
                            onDone = { viewModel.closeZoomBar() }
                        )
                    }
                    if (isBrowser && !isBarBottom && !showFindInPage && !showZoomBar) {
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

            val showCornerTranslateOffer = isBrowser &&
                !isEditing &&
                !isAnyBrowserFullscreen &&
                !readerState.isActive &&
                !showFindInPage &&
                !showZoomBar &&
                translateState.autoOfferEnabled &&
                !translateState.barVisible &&
                translateState.pillPhase == TranslatePillPhase.OFFER

            TranslateCornerOfferButton(
                visible = showCornerTranslateOffer,
                onClick = { UhTranslationManager.acceptTranslateOffer() },
                modifier = Modifier
                    .align(if (isBarBottom) Alignment.BottomEnd else Alignment.TopEnd)
                    .then(if (isBarBottom) Modifier.navigationBarsPadding() else Modifier.statusBarsPadding())
                    .padding(
                        end = 14.dp,
                        bottom = if (isBarBottom) 72.dp else 0.dp,
                        top = if (!isBarBottom) 72.dp else 0.dp
                    )
            )

            if (isBrowser && isImmersiveFullscreen && !isReaderFullscreen && !isEditing) {
                ImmersiveSwipeExitEdgeZone(
                    isBarBottom = isBarBottom,
                    onExitFullscreen = { viewModel.setImmersiveFullscreen(false) },
                    modifier = Modifier.align(if (isBarBottom) Alignment.BottomCenter else Alignment.TopCenter)
                )
            }

            if (isPrivateMode && isPrivateLocked) {
                InBrowserPrivateLockOverlay(
                    onUnlock = {
                        val activity = context as? AppCompatActivity
                        if (activity != null) {
                            PrivateLockManager.promptUnlock(
                                context = activity,
                                onError = { msg -> Toast.makeText(context, msg, Toast.LENGTH_SHORT).show() }
                            )
                        }
                    },
                    onCloseAllPrivate = {
                        PrivateSessionNotificationManager.closeAllPrivateTabs(context, components)
                        actions.navigateToHomeSafe()
                    }
                )
            }
        }

        if (isBrowser && readerState.isActive && readerState.dimmerOverlayAlpha > 0.005f) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = readerState.dimmerOverlayAlpha))
            )
        }
    }

    UhGlobalToolbarModals(
        viewModel = viewModel,
        components = components,
        navController = navController,
        selectedTab = selectedTab,
        displayUrl = displayUrl,
        pageTitle = pageTitle,
        currentHost = currentHost,
        isBrowser = isBrowser,
        isHostResumed = isHostResumed,
        showSearchEnginePicker = showSearchEnginePicker,
        onDismissSearchEnginePicker = { showSearchEnginePicker = false },
        showScriptsSheet = showScriptsSheet,
        activePopupExtension = activePopupExtension,
    )
}

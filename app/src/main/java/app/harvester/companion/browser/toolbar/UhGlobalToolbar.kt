package app.harvester.companion.browser.toolbar

import android.content.res.Configuration
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import androidx.navigation.compose.currentBackStackEntryAsState
import app.harvester.companion.GeckoWebExtensionBridge
import app.harvester.companion.R
import app.harvester.companion.SessionRecorder
import app.harvester.companion.SettingsPrefs
import app.harvester.companion.UHApp
import app.harvester.companion.UserscriptManager
import app.harvester.companion.browser.BrowserViewModel
import app.harvester.companion.browser.reader.ReaderModeManager
import app.harvester.companion.browser.tabs.GROUP_STRIP_HEIGHT_DP
import app.harvester.companion.browser.tabs.LANDSCAPE_TAB_STRIP_HEIGHT_DP
import app.harvester.companion.browser.tabs.PrivateLockManager
import app.harvester.companion.browser.tabs.TabGroupStore
import app.harvester.companion.browser.tabs.TabMetaStore
import app.harvester.companion.browser.translate.UhTranslationManager
import app.harvester.companion.privacy.UhNavigationCompatState
import app.harvester.companion.search.UhSearchViewModel
import app.harvester.companion.search.ui.UhSearchScreen
import app.harvester.companion.search.ui.rememberSearchShortcutLaunchers
import mozilla.components.browser.state.selector.selectedTab
import java.net.URI

/**
 * Slim global toolbar host coordinating search mode, docked toolbar stack ([UhToolbarDockStack]),
 * fullscreen exit controls ([ImmersiveFullscreenExitPill], [ImmersiveSwipeExitEdgeZone]),
 * and modal overlays ([UhGlobalToolbarModals]).
 */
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
    var listenerDestId by remember(navController) {
        mutableStateOf(navController.currentDestination?.id)
    }
    DisposableEffect(navController) {
        val listener = NavController.OnDestinationChangedListener { _, destination, _ ->
            listenerDestId = destination.id
        }
        navController.addOnDestinationChangedListener(listener)
        listenerDestId = navController.currentDestination?.id
        onDispose { navController.removeOnDestinationChangedListener(listener) }
    }
    val currentDestinationId = backStackEntry?.destination?.id ?: listenerDestId
    val hasVisibleBrowserFragment = remember(backStackEntry, listenerDestId, isHostResumed) {
        val activity = context as? AppCompatActivity
        val navHost = activity?.supportFragmentManager?.findFragmentById(R.id.nav_host_fragment)
            ?: activity?.supportFragmentManager?.findFragmentByTag("uh_nav_host")
        navHost?.childFragmentManager?.fragments?.any { frag ->
            frag is app.harvester.companion.browser.BrowserFragment &&
                frag.isAdded && !frag.isHidden && !frag.isRemoving && frag.isResumed
        } == true
    }
    val effectiveDestinationId = currentDestinationId
        ?: if (hasVisibleBrowserFragment) R.id.browserFragment else R.id.homeFragment
    val isBrowser = effectiveDestinationId == R.id.browserFragment
    val isHome = !isBrowser && effectiveDestinationId == R.id.homeFragment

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
    val spaNavigatedTick by GeckoWebExtensionBridge.spaNavigatedTick.collectAsState()
    val scriptMatchCount = remember(displayUrl, showScriptsSheet, spaNavigatedTick) {
        if (isBrowser && displayUrl.isNotBlank() && displayUrl != "about:blank") {
            UserscriptManager.matchingEnabledCount(context, displayUrl)
        } else 0
    }
    val isCaptureActive = SessionRecorder.isActive()
    val readerState by ReaderModeManager.state.collectAsState()
    val isAutoHideEnabled by viewModel.isAutoHideBarEnabled.collectAsState()
    val isSwipeFullscreenEnabled by viewModel.isSwipeFullscreenEnabled.collectAsState()
    val liveHideProgress by viewModel.toolbarHideProgress.collectAsState()
    val isImmersiveFullscreen by viewModel.isImmersiveFullscreen.collectAsState()
    val isReaderFullscreen = isBrowser && readerState.isActive && readerState.prefs.isFullscreen
    val isAnyBrowserFullscreen = isBrowser && (isImmersiveFullscreen || isReaderFullscreen || selectedTab?.content?.fullScreen == true)
    val toolbarHideProgress = when {
        !isBrowser || isEditing || showFindInPage || showZoomBar -> 0f
        isAnyBrowserFullscreen -> 1f
        isAutoHideEnabled -> liveHideProgress.coerceIn(0f, 1f)
        else -> 0f
    }
    val isTabSecure = selectedTab?.content?.securityInfo?.isSecure == true
    val securityHostPresent = !selectedTab?.content?.securityInfo?.host.isNullOrBlank()
    val hasLiveEngineSession = selectedTab?.engineState?.engineSession != null
    val hasCommittedPageUrl = isBrowser &&
        rawTabUrl.isNotBlank() &&
        !rawTabUrl.equals("about:blank", ignoreCase = true) &&
        (rawTabUrl.startsWith("http://", ignoreCase = true) ||
            rawTabUrl.startsWith("https://", ignoreCase = true))
    val hasPendingSwitch = liveNavTarget != null ||
        (pendingUrl.isNotBlank() && !rawTabUrl.equals(pendingUrl, ignoreCase = true))

    LaunchedEffect(isBrowser, isEditing, showFindInPage, showZoomBar, isAutoHideEnabled) {
        if (!isBrowser || isEditing || showFindInPage || showZoomBar || !isAutoHideEnabled) {
            viewModel.snapToolbarProgress(hide = false, animate = false)
            if (!isBrowser) {
                viewModel.setImmersiveFullscreen(false)
                viewModel.clearPendingUrl()
            }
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

    // Show the search engine icon on Home, empty tabs, while typing/loading/pending,
    // or before a restored tab has resolved live security status.
    val iconState = if (!isBrowser || isEditing || isPageLoading || !hasCommittedPageUrl || hasPendingSwitch) {
        0
    } else when {
        rawTabUrl.startsWith("http://", ignoreCase = true) -> 2
        rawTabUrl.startsWith("https://", ignoreCase = true) && isTabSecure -> 1
        rawTabUrl.startsWith("https://", ignoreCase = true) &&
            (hasLiveEngineSession || securityHostPresent) -> 2
        else -> 0
    }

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

    val searchShortcuts = rememberSearchShortcutLaunchers(
        onVoiceResult = { spoken -> actions.onSearchSubmit(spoken) },
        onQrResult = { scanned -> actions.onSearchSubmit(scanned) },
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
                        iconState = 0,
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
                        onVoiceSearchClick = searchShortcuts.launchVoiceSearch,
                        onQrScanClick = searchShortcuts.launchQrScanner,
                        searchEngine = searchEngine
                    )
                },
                onDismiss = onDismiss,
                onSubmit = actions.onSearchSubmit,
                onFillUrl = actions.onFillUrl,
                onOpenInNewTab = actions.onOpenSearchTargetInNewTab,
            )
        } else {
            val isTabTranslateBusy = selectedTab?.translationsState?.isTranslateProcessing == true ||
                selectedTab?.translationsState?.isRestoreProcessing == true

            UhToolbarSystemChrome(
                components = components,
                browserState = browserState,
                selectedTab = selectedTab,
                allGroups = allGroups,
                pinnedTabIds = pinnedTabIds,
                actions = actions,
                isBrowser = isBrowser,
                isBarBottom = isBarBottom,
                isPrivateMode = isPrivateMode,
                isPrivateLocked = isPrivateLocked,
                isReaderActive = readerState.isActive,
                isReaderFullscreen = isReaderFullscreen,
                isImmersiveFullscreen = isImmersiveFullscreen,
                isAnyBrowserFullscreen = isAnyBrowserFullscreen,
                showLandscapeStrip = showLandscapeStrip,
                showFindInPage = showFindInPage,
                showZoomBar = showZoomBar,
                readerBgColorInt = readerState.prefs.theme.bgColorInt,
                translateState = translateState,
                onExitImmersiveFullscreen = { viewModel.setImmersiveFullscreen(false) },
            )

            UhToolbarDockStack(
                viewModel = viewModel,
                searchViewModel = searchViewModel,
                components = components,
                browserState = browserState,
                selectedTab = selectedTab,
                allGroups = allGroups,
                pinnedTabIds = pinnedTabIds,
                activeGroup = activeGroup,
                activeGroupMembers = activeGroupMembers,
                actions = actions,
                isBrowser = isBrowser,
                isHome = isHome,
                isBarBottom = isBarBottom,
                isPrivateMode = isPrivateMode,
                isPageLoading = isPageLoading,
                isDesktopMode = isDesktopMode,
                isCurrentTabPinned = isCurrentTabPinned,
                isCurrentTabMuted = isCurrentTabMuted,
                isReaderActive = readerState.isActive,
                isReaderEligible = readerState.isEligible,
                isSwipeFullscreenEnabled = isSwipeFullscreenEnabled,
                showLandscapeStrip = showLandscapeStrip,
                showGroupStrip = showGroupStrip,
                showFindInPage = showFindInPage,
                showZoomBar = showZoomBar,
                findQuery = findQuery,
                findCurrent = findCurrent,
                findTotal = findTotal,
                findMatchCase = findMatchCase,
                findWholeWord = findWholeWord,
                zoomPercent = zoomPercent,
                displayUrl = displayUrl,
                editText = editText,
                pageProgress = pageProgress,
                modeTabCount = modeTabCount,
                iconState = iconState,
                scriptMatchCount = scriptMatchCount,
                isCaptureActive = isCaptureActive,
                isTabTranslateBusy = isTabTranslateBusy,
                translateState = translateState,
                searchEngine = searchEngine,
                toolbarHideProgress = toolbarHideProgress,
                onOpenSearchEnginePicker = { showSearchEnginePicker = true },
            )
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

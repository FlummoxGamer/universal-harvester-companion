package app.harvester.companion.browser

import android.app.Application
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import android.widget.Toast
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.harvester.companion.GeckoWebExtensionBridge
import app.harvester.companion.SearchEnginePrefs
import app.harvester.companion.SettingsPrefs
import app.harvester.companion.Shortcut
import app.harvester.companion.ShortcutStore
import app.harvester.companion.UHApp
import app.harvester.companion.browser.browsingmode.BrowsingMode
import app.harvester.companion.browser.browsingmode.UhBrowsingModeManager
import app.harvester.companion.browser.tabs.TabGroupStore
import app.harvester.companion.browser.tools.PdfPrintHelper
import app.harvester.companion.browser.viewmodel.BrowserBookmarkController
import app.harvester.companion.browser.viewmodel.BrowserExternalAppController
import app.harvester.companion.browser.viewmodel.BrowserFindInPageController
import app.harvester.companion.browser.viewmodel.BrowserGeckoSessionLookup
import app.harvester.companion.browser.viewmodel.BrowserSearchController
import app.harvester.companion.browser.viewmodel.BrowserToolbarMotionController
import app.harvester.companion.components.Components
import app.harvester.companion.privacy.UhPrivacyController
import app.harvester.companion.privacy.UhShieldEngine
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import mozilla.components.browser.state.selector.selectedTab
import java.util.concurrent.atomic.AtomicBoolean

data class ExternalAppPrompt(
    val appName: String,
    val packageName: String,
    val activityName: String,
    val appIcon: Bitmap?,
    val targetUrl: String,
    val host: String,
)

data class BrowserChromeExtraDp(
    val topDp: Int = 0,
    val bottomDp: Int = 0,
)

/**
 * Slim ViewModel host for browser chrome, overlays, and feature delegates.
 * Never touches [Components] or [BrowserStore] during construction so Frame 1 renders immediately.
 */
class BrowserViewModel(application: Application) : AndroidViewModel(application) {
    private val app: UHApp = application as UHApp
    val context: Context = application.applicationContext
    val components: Components get() = app.components

    val browsingModeManager = UhBrowsingModeManager()

    private val searchController = BrowserSearchController(
        context = context,
        scope = viewModelScope,
        componentsProvider = { components },
        isCoreReadyProvider = { app.isCoreInitialized() },
        browsingModeManager = browsingModeManager,
    )
    private val findController = BrowserFindInPageController(componentsProvider = { components })
    private val externalAppController = BrowserExternalAppController()
    private val bookmarkController = BrowserBookmarkController(
        context = context,
        scope = viewModelScope,
        componentsProvider = { components },
    )

    private val _isEditing = MutableStateFlow(false)
    val isEditing: StateFlow<Boolean> = _isEditing

    private val _pendingUrl = MutableStateFlow("")
    val pendingUrl: StateFlow<String> = _pendingUrl.asStateFlow()

    private val _isInPipMode = MutableStateFlow(false)
    val isInPipMode: StateFlow<Boolean> = _isInPipMode.asStateFlow()

    private val _isHomeLayerActive = MutableStateFlow(true)
    val isHomeLayerActive: StateFlow<Boolean> = _isHomeLayerActive.asStateFlow()

    private val _isHoldingHomeForFirstPaint = MutableStateFlow(false)
    val isHoldingHomeForFirstPaint: StateFlow<Boolean> = _isHoldingHomeForFirstPaint.asStateFlow()

    val isBarBottom: StateFlow<Boolean> = SettingsPrefs.addressBarBottomFlow(context)
    val isAutoHideBarEnabled: StateFlow<Boolean> = SettingsPrefs.autoHideBarFlow(context)
    val isSwipeFullscreenEnabled: StateFlow<Boolean> = SettingsPrefs.swipeFullscreenFlow(context)
    val searchEngine: StateFlow<SearchEnginePrefs.Entry> = SearchEnginePrefs.activeEngineFlow(context)

    private val toolbarMotion = BrowserToolbarMotionController(
        isAutoHideEnabledProvider = { isAutoHideBarEnabled.value },
        isEditingProvider = { _isEditing.value },
        isFindOpenProvider = { showFindInPage.value },
        isZoomOpenProvider = { _showZoomBar.value },
    )

    val isToolbarAutoHidden: StateFlow<Boolean> get() = toolbarMotion.isToolbarAutoHidden
    val toolbarHideProgress: StateFlow<Float> get() = toolbarMotion.toolbarHideProgress
    val measuredToolbarHeightPx: StateFlow<Int> get() = toolbarMotion.measuredToolbarHeightPx
    val isPageScrollable: StateFlow<Boolean> get() = toolbarMotion.isPageScrollable
    val isImmersiveFullscreen: StateFlow<Boolean> get() = toolbarMotion.isImmersiveFullscreen
    val chromeExtraDp: StateFlow<BrowserChromeExtraDp> get() = toolbarMotion.chromeExtraDp

    private val _capturePreviewSignal = MutableSharedFlow<(() -> Unit)?>(extraBufferCapacity = 4)
    val capturePreviewSignal: SharedFlow<(() -> Unit)?> = _capturePreviewSignal.asSharedFlow()

    private val _geckoCoverSignal = MutableSharedFlow<Unit>(extraBufferCapacity = 4)
    val geckoCoverSignal: SharedFlow<Unit> = _geckoCoverSignal.asSharedFlow()

    val editText: StateFlow<String> get() = searchController.editText
    val suggestions: StateFlow<List<String>> get() = searchController.suggestions

    val showFindInPage: StateFlow<Boolean> get() = findController.showFindInPage
    val findQuery: StateFlow<String> get() = findController.findQuery
    val findCurrent: StateFlow<Int> get() = findController.findCurrent
    val findTotal: StateFlow<Int> get() = findController.findTotal
    val findMatchCase: StateFlow<Boolean> get() = findController.findMatchCase
    val findWholeWord: StateFlow<Boolean> get() = findController.findWholeWord

    private val _pageZoomPercent = MutableStateFlow(
        SettingsPrefs.getInt(context, SettingsPrefs.K_TEXT_SCALE, 100).coerceIn(50, 300)
    )
    val pageZoomPercent: StateFlow<Int> = _pageZoomPercent

    private val _showZoomBar = MutableStateFlow(false)
    val showZoomBar: StateFlow<Boolean> = _showZoomBar

    val isBookmarked: StateFlow<Boolean> get() = bookmarkController.isBookmarked

    private val _devToolsActiveTabIds = MutableStateFlow<Set<String>>(emptySet())
    val devToolsActiveTabIds: StateFlow<Set<String>> = _devToolsActiveTabIds.asStateFlow()

    private val _showScriptsSheet = MutableStateFlow(false)
    val showScriptsSheet: StateFlow<Boolean> = _showScriptsSheet

    private val _showCaptureQuickSheet = MutableStateFlow(false)
    val showCaptureQuickSheet: StateFlow<Boolean> = _showCaptureQuickSheet

    private val _showAddToHomeDialog = MutableStateFlow(false)
    val showAddToHomeDialog: StateFlow<Boolean> = _showAddToHomeDialog

    private val _showExtensionsSheet = MutableStateFlow(false)
    val showExtensionsSheet: StateFlow<Boolean> = _showExtensionsSheet

    private val _showTranslateSheet = MutableStateFlow(false)
    val showTranslateSheet: StateFlow<Boolean> = _showTranslateSheet.asStateFlow()

    private val _showSavePdfSheet = MutableStateFlow(false)
    val showSavePdfSheet: StateFlow<Boolean> = _showSavePdfSheet.asStateFlow()

    val pendingExternalAppPrompt: StateFlow<ExternalAppPrompt?>
        get() = externalAppController.pendingExternalAppPrompt

    init {
        // Gate store observation behind coreReadyFlow so cold launch never initializes GeckoRuntime on Frame 0.
        viewModelScope.launch {
            app.coreReadyFlow.first { it }
            GeckoWebExtensionBridge.devToolsVisible.collect { visible ->
                val tabId = components.store.state.selectedTab?.id ?: return@collect
                _devToolsActiveTabIds.update { set ->
                    if (visible) set + tabId else set - tabId
                }
            }
        }
        viewModelScope.launch {
            GeckoWebExtensionBridge.pageScrollable.collect { scrollable ->
                toolbarMotion.setPageScrollable(scrollable)
            }
        }
    }

    internal fun attachScrollTouchListener(listener: BrowserToolbarMotionController.ScrollTouchListener) =
        toolbarMotion.attachScrollTouchListener(listener)
    internal fun detachScrollTouchListener(listener: BrowserToolbarMotionController.ScrollTouchListener) =
        toolbarMotion.detachScrollTouchListener(listener)
    fun setUserTouchActive(active: Boolean) = toolbarMotion.setUserTouchActive(active)
    fun completeUserTouch(velocityPxPerSec: Float, density: Float) =
        toolbarMotion.completeUserTouch(velocityPxPerSec, density)
    fun isUserTouchActive(): Boolean = toolbarMotion.isUserTouchActive
    fun reportEngineScrollActivity() = toolbarMotion.reportEngineScrollActivity()
    fun hasRecentEngineScroll(): Boolean = toolbarMotion.hasRecentEngineScroll()
    fun updateMeasuredToolbarHeightPx(heightPx: Int) = toolbarMotion.updateMeasuredToolbarHeightPx(heightPx)
    fun setPageScrollable(scrollable: Boolean) = toolbarMotion.setPageScrollable(scrollable)
    fun dragToolbarProgressBy(deltaProgress: Float, scheduleSettle: Boolean = false) =
        toolbarMotion.dragToolbarProgressBy(deltaProgress, scheduleSettle)
    fun finishToolbarDrag(hide: Boolean) = toolbarMotion.finishToolbarDrag(hide)
    fun snapToolbarProgress(hide: Boolean, animate: Boolean = true) =
        toolbarMotion.snapToolbarProgress(hide, animate)
    fun setToolbarAutoHidden(hidden: Boolean) = toolbarMotion.snapToolbarProgress(hide = hidden, animate = true)
    fun setImmersiveFullscreen(fullscreen: Boolean) = toolbarMotion.setImmersiveFullscreen(fullscreen)
    fun updateChromeExtraDp(topDp: Int, bottomDp: Int) = toolbarMotion.updateChromeExtraDp(topDp, bottomDp)

    fun requestPreviewCapture() { _capturePreviewSignal.tryEmit(null) }
    fun requestNativeGeckoCover() { _geckoCoverSignal.tryEmit(Unit) }

    fun capturePreviewThen(onReady: () -> Unit) {
        val fired = AtomicBoolean(false)
        val mainHandler = Handler(Looper.getMainLooper())
        val done = {
            if (fired.compareAndSet(false, true)) mainHandler.post(onReady)
        }
        if (!_capturePreviewSignal.tryEmit(done)) {
            done()
        } else {
            mainHandler.postDelayed({ done() }, 110L)
        }
    }

    fun setPendingUrl(url: String) { _pendingUrl.value = url }
    fun clearPendingUrl() { _pendingUrl.value = "" }
    fun setPipMode(inPip: Boolean) { _isInPipMode.value = inPip }
    fun setHomeLayerActive(active: Boolean) { _isHomeLayerActive.value = active }
    fun setHoldingHomeForFirstPaint(holding: Boolean) { _isHoldingHomeForFirstPaint.value = holding }

    fun enterEditMode(currentUrl: String) {
        toolbarMotion.setImmersiveFullscreen(false)
        toolbarMotion.snapToolbarProgress(hide = false, animate = false)
        findController.hideFlagOnly()
        _showZoomBar.value = false
        _isEditing.value = true
        searchController.onEnterEditMode(currentUrl)
    }

    @Volatile
    private var lastEditDismissedAtMs: Long = 0L

    fun exitEditMode() {
        if (_isEditing.value) {
            lastEditDismissedAtMs = android.os.SystemClock.elapsedRealtime()
        }
        _isEditing.value = false
        searchController.onExitEditMode()
    }

    fun wasEditModeRecentlyDismissed(windowMs: Long = 350L): Boolean {
        val ts = lastEditDismissedAtMs
        return ts > 0L && (android.os.SystemClock.elapsedRealtime() - ts) < windowMs
    }

    fun onTextChanged(text: String) = searchController.onTextChanged(text)
    fun updateBarPosition(isBottom: Boolean) = searchController.updateBarPosition(isBottom)
    fun normalize(input: String): String = searchController.normalize(input)

    fun openFindInPage() {
        _showZoomBar.value = false
        snapToolbarProgress(hide = false, animate = true)
        findController.open()
    }

    fun closeFindInPage(tabId: String? = null) = findController.close(tabId)
    fun toggleFindMatchCase(tabId: String? = null) = findController.toggleMatchCase(tabId)
    fun toggleFindWholeWord(tabId: String? = null) = findController.toggleWholeWord(tabId)
    fun runFindInPage(query: String, forward: Boolean = true, tabId: String? = null) =
        findController.run(query, forward, tabId)

    fun openZoomBar() {
        findController.hideFlagOnly()
        snapToolbarProgress(hide = false, animate = true)
        _showZoomBar.value = true
    }

    fun closeZoomBar() { _showZoomBar.value = false }

    fun setPageZoom(percent: Int) {
        val clamped = percent.coerceIn(50, 200)
        _pageZoomPercent.value = clamped
        SettingsPrefs.setTextScale(context, clamped, auto = false)
        UhPrivacyController.applyTextScale(context)
    }

    fun toggleDevTools(tabId: String?, darkTheme: Boolean = true) {
        GeckoWebExtensionBridge.toggleDevTools(darkTheme)
        if (!tabId.isNullOrBlank()) {
            _devToolsActiveTabIds.update { set -> if (tabId in set) set - tabId else set + tabId }
        }
    }

    fun saveCurrentPageAsPdf(activityContext: Context, title: String) {
        PdfPrintHelper.saveSessionAsPdf(activityContext, BrowserGeckoSessionLookup.findSession(components, null), title)
    }

    fun printCurrentPage(activityContext: Context, title: String = "UH Page") {
        PdfPrintHelper.printSession(activityContext, BrowserGeckoSessionLookup.findSession(components, null), title)
    }

    fun copyLink(url: String, isPrivate: Boolean = false) {
        if (url.isBlank() || url == "about:blank") return
        val cleanUrl = UhShieldEngine.cleanTrackingUrl(rawUrl = url, stripTrackers = true, deAmp = true)
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val clip = ClipData.newPlainText("URL", cleanUrl)
        if (isPrivate && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            clip.description.extras = PersistableBundle().apply {
                putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
            }
        }
        cm?.setPrimaryClip(clip)
        Toast.makeText(context, if (cleanUrl != url) "Clean link copied" else "Link copied", Toast.LENGTH_SHORT).show()
    }

    fun openInExternalApp(activityContext: Context, url: String) =
        externalAppController.openInExternalApp(activityContext, url)

    fun confirmOpenExternalApp(activityContext: Context) =
        externalAppController.confirmOpen(activityContext)

    fun dismissExternalAppPrompt() = externalAppController.dismiss()

    fun openNewPrivateTab() {
        val currentTab = components.store.state.selectedTab
        val anchorId = currentTab?.takeIf { it.content.private }?.id
        browsingModeManager.mode = BrowsingMode.Private
        val newId = components.useCases.tabsUseCases.addTab("about:blank", selectTab = true, private = true)
        if (anchorId != null && SettingsPrefs.getBool(context, SettingsPrefs.K_TAB_OPEN_NEXT_TO_CURRENT, true)) {
            TabGroupStore.insertTabAfter(newId, anchorId, isPrivate = true)
        }
        exitEditMode()
    }

    fun refreshBookmarkState(url: String?) = bookmarkController.refreshState(url)
    fun toggleBookmark(url: String, title: String) = bookmarkController.toggle(url, title)

    fun openScriptsSheet() { _showScriptsSheet.value = true }
    fun closeScriptsSheet() { _showScriptsSheet.value = false }
    fun openCaptureQuickSheet() { _showCaptureQuickSheet.value = true }
    fun closeCaptureQuickSheet() { _showCaptureQuickSheet.value = false }
    fun openAddToHomeDialog() { _showAddToHomeDialog.value = true }
    fun closeAddToHomeDialog() { _showAddToHomeDialog.value = false }
    fun openExtensionsSheet() { _showExtensionsSheet.value = true }
    fun closeExtensionsSheet() { _showExtensionsSheet.value = false }
    fun openTranslateSheet() { _showTranslateSheet.value = true }
    fun closeTranslateSheet() { _showTranslateSheet.value = false }
    fun openSavePdfSheet() { _showSavePdfSheet.value = true }
    fun closeSavePdfSheet() { _showSavePdfSheet.value = false }

    fun addToUhHomeGrid(url: String, title: String): Boolean {
        if (url.isBlank() || url == "about:blank") return false
        val name = ShortcutStore.shortNameFor(url, title).take(24)
        ShortcutStore.add(
            context,
            Shortcut(name = name, url = url, iconUrl = ShortcutStore.iconUrlFor(url))
        )
        Toast.makeText(context, "Added to UH Home", Toast.LENGTH_SHORT).show()
        return true
    }
}

package app.harvester.companion.browser

import android.graphics.Bitmap
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.ViewCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.lifecycleScope
import app.harvester.companion.ThemePrefs
import app.harvester.companion.UHApp
import app.harvester.companion.UHLog
import app.harvester.companion.browser.reader.ReaderModeManager
import app.harvester.companion.theme.UHTheme
import kotlinx.coroutines.Job
import mozilla.components.browser.state.selector.selectedTab
import mozilla.components.concept.engine.EngineView

/**
 * Persistent Compose-hosted browser viewport Fragment coordinating the hardware SurfaceView
 * GeckoView engine, Compose overlays, and zero-teardown Home <-> Web visibility transitions.
 */
class BrowserFragment : Fragment() {

    companion object {
        private const val KEY_HAS_LOADED_INITIAL_URL = "has_loaded_initial_url"
        private const val KEY_HOST_VISIBLE = "uh_host_visible"
        const val KEY_START_VISIBLE = "uh_start_visible"
    }

    private var _viewport: BrowserViewportViews? = null
    private val viewport get() = _viewport!!

    private val viewModel: BrowserViewModel by activityViewModels()
    private val downloadCoordinator = BrowserDownloadCoordinator(this)
    private val featureHost = BrowserFeatureHost(this)

    private var initialUrl: String? = null
    private var hasLoadedInitialUrl = false
    private var engineViewRef: EngineView? = null
    private var loadCaptureJob: Job? = null
    private var compositorHelper: BrowserGeckoCompositorHelper? = null
    private var snapshotController: BrowserSnapshotTransitionController? = null
    private var scrollCoordinator: BrowserScrollCoordinator? = null
    private var surfaceHelper: BrowserSurfaceLifecycleHelper? = null
    private var isExitingDestination = false
    private var isHostVisible = true

    internal fun isTransitioningOut(): Boolean =
        isExitingDestination || !isHostVisible || isRemoving || isDetached

    fun isHostLayerVisible(): Boolean =
        isHostVisible && isAdded && !isHidden && !isRemoving

    fun prepareForExitTransition() {
        setHostVisible(false)
    }

    /**
     * Synchronously toggles the persistent browser layer without tearing down the Fragment,
     * EngineView, or SurfaceView. Called on the same UI frame as persistent Home visibility
     * flips so Home <-> Web transitions never flash or distort.
     */
    fun setHostVisible(visible: Boolean) {
        val vp = _viewport
        val components = (context?.applicationContext as? UHApp)?.components
        val selectedTab = components?.store?.state?.selectedTab
        val session = selectedTab?.engineState?.engineSession

        if (!visible) {
            isHostVisible = false
            isExitingDestination = true
            snapshotController?.clearImmediately(vp?.tabPreviewOverlay)
            surfaceHelper?.setEngineViewportVisible(
                visible = false,
                compositor = compositorHelper,
                engineSession = session,
            )
            vp?.swipeRefresh?.visibility = View.INVISIBLE
            BrowserWindowController.updateKeepScreenOn(activity, false)
            BrowserWindowController.updateReaderBrightness(activity, -1f)
            return
        }

        val wasVisible = isHostVisible
        isHostVisible = true
        isExitingDestination = false
        vp?.swipeRefresh?.visibility = View.VISIBLE
        if (!isAdded || vp == null) return

        app.harvester.companion.core.lifecycle.AppSleepManager.ensureSelectedTabAwake()
        syncRootBackground()
        if (vp.browserLayout.paddingTop == 0 && vp.browserLayout.paddingBottom == 0) {
            ViewCompat.requestApplyInsets(vp.browserLayout)
        }

        val readerState = ReaderModeManager.state.value
        BrowserWindowController.updateKeepScreenOn(
            activity = activity,
            keepOn = readerState.isActive || readerState.ttsPlaying,
        )
        BrowserWindowController.updateReaderBrightness(
            activity = activity,
            brightness = if (readerState.isActive) readerState.prefs.brightness else -1f,
        )

        if (!viewModel.isEditing.value && !isHidden) {
            if (!wasVisible && selectedTab != null) {
                snapshotController?.holdSnapshot(
                    overlay = vp.tabPreviewOverlay,
                    tabId = selectedTab.id,
                    isPrivate = selectedTab.content.private,
                    fallbackToLastActive = true,
                )
            }
            surfaceHelper?.setEngineViewportVisible(
                visible = true,
                compositor = compositorHelper,
                engineSession = session,
            )
            recoverCompositorSurface(forceRender = true)
        } else {
            snapshotController?.clearImmediately(vp.tabPreviewOverlay)
            surfaceHelper?.setEngineViewportVisible(
                visible = false,
                compositor = compositorHelper,
                engineSession = session,
            )
        }
    }

    /**
     * Loads a URL navigated to via a route argument while the persistent BrowserFragment is
     * already mounted (e.g., opening a History or Bookmark item).
     */
    fun loadExternalNavigationUrl(url: String) {
        val cleanUrl = url.trim()
        if (cleanUrl.isBlank()) return
        val components = (context?.applicationContext as? UHApp)?.components ?: return
        viewModel.setPendingUrl(cleanUrl)
        val ctx = context
        val activeTab = components.store.state.selectedTab
        val canReuseBlank = activeTab != null &&
            (activeTab.content.url.isBlank() || activeTab.content.url == "about:blank")
        if (ctx != null) {
            compositorHelper?.applyCoverColor(
                engineViewRef?.asView(),
                ThemePrefs.resolveBackgroundColorInt(ctx),
            )
        }
        if (activeTab != null && canReuseBlank) {
            components.useCases.sessionUseCases.loadUrl(cleanUrl, activeTab.id)
        } else {
            components.useCases.tabsUseCases.addTab(
                url = cleanUrl,
                selectTab = true,
                private = activeTab?.content?.private == true,
            )
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        initialUrl = arguments?.getString("url")
        hasLoadedInitialUrl = savedInstanceState?.getBoolean(KEY_HAS_LOADED_INITIAL_URL, false) ?: false
        isHostVisible = savedInstanceState?.getBoolean(KEY_HOST_VISIBLE)
            ?: arguments?.getBoolean(KEY_START_VISIBLE, true)
            ?: true
        isExitingDestination = !isHostVisible
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_HAS_LOADED_INITIAL_URL, hasLoadedInitialUrl)
        outState.putBoolean(KEY_HOST_VISIBLE, isHostVisible)
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        val ctx = requireContext()
        val createdViewport = createBrowserViewportViews(ctx).also { _viewport = it }
        return ComposeView(ctx).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                Box(modifier = Modifier.fillMaxSize()) {
                    AndroidView(
                        factory = { createdViewport.root },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val context = requireContext()
        val components = (context.applicationContext as UHApp).components

        val compositor = BrowserGeckoCompositorHelper(
            scope = viewLifecycleOwner.lifecycleScope,
            engineViewProvider = { engineViewRef },
        ).also { compositorHelper = it }
        val snapshots = BrowserSnapshotTransitionController(
            scope = viewLifecycleOwner.lifecycleScope,
            compositorHelper = compositor,
        ).also { snapshotController = it }

        downloadCoordinator.attach(view = view, components = components)

        val engineView = components.engine.createView(context, null)
        engineViewRef = engineView
        val surface = BrowserSurfaceLifecycleHelper(engineView).also { surfaceHelper = it }
        val scroller = BrowserScrollCoordinator(resources, viewModel).also {
            scrollCoordinator = it
            viewModel.attachScrollTouchListener(it)
        }
        val engineAndroidView = engineView.asView()
        viewport.swipeRefresh.addView(engineAndroidView)
        if (!isHostVisible || viewModel.isEditing.value || isHidden) {
            viewport.swipeRefresh.visibility = if (isHostVisible) View.VISIBLE else View.INVISIBLE
            surface.setEngineViewportVisible(
                visible = false,
                compositor = compositor,
                engineSession = components.store.state.selectedTab?.engineState?.engineSession,
            )
        }

        val initialBg = ThemePrefs.resolveBackgroundColorInt(context)
        viewport.swipeRefresh.setBackgroundColor(initialBg)
        engineAndroidView.setBackgroundColor(android.graphics.Color.TRANSPARENT)
        val initialTab = components.store.state.selectedTab
        compositor.applyClearColor(initialTab, initialBg)
        compositor.applyCoverColor(engineAndroidView, initialBg)

        val overlayComposeView = ComposeView(context).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            setContent {
                UHTheme(applySystemBars = false) {
                    BrowserOverlays(
                        components = components,
                        isBarBottomFlow = viewModel.isBarBottom,
                        pendingUrlFlow = viewModel.pendingUrl,
                        onBeforeNavigation = {
                            compositor.applyClearColor(
                                components.store.state.selectedTab,
                                ThemePrefs.resolveBackgroundColorInt(context),
                            )
                        },
                        downloadAlertFlow = downloadCoordinator.alertState,
                        onDismissDownloadAlert = { downloadCoordinator.dismissAlert() },
                        renamePromptFlow = downloadCoordinator.renamePromptState,
                        onDismissRenamePrompt = { downloadCoordinator.dismissRenamePrompt() },
                    )
                }
            }
        }
        viewport.browserLayout.addView(overlayComposeView)

        featureHost.setup(
            rootView = viewport.root,
            swipeRefresh = viewport.swipeRefresh,
            components = components,
            engineView = engineView,
        )

        if (!hasLoadedInitialUrl) {
            hasLoadedInitialUrl = true
            val urlToLoad = initialUrl?.takeIf { it.isNotBlank() }
            if (urlToLoad != null) {
                loadExternalNavigationUrl(urlToLoad)
            } else if (components.store.state.selectedTab == null) {
                UHLog.w("web_warn", "BrowserFragment created without an initial URL or selected tab.")
            }
        }

        syncRootBackground()

        BrowserTabObserver.observe(
            fragment = this,
            components = components,
            viewModel = viewModel,
            initialUrl = initialUrl,
            browserLayoutProvider = { _viewport?.browserLayout },
            previewOverlayProvider = { _viewport?.tabPreviewOverlay },
            engineViewProvider = { engineViewRef },
            compositorHelper = compositor,
            snapshotController = snapshots,
            scrollCoordinator = scroller,
            surfaceHelper = surface,
            schedulePreviewCapture = ::schedulePreviewCapture,
            isHostVisibleProvider = { isHostVisible },
        )

        BrowserWindowController.installWindowInsets(
            browserLayout = viewport.browserLayout,
            viewModel = viewModel,
            components = components,
            isExitingProvider = ::isTransitioningOut,
        )

        BrowserLifecycleObservers.bind(
            fragment = this,
            context = context,
            components = components,
            viewModel = viewModel,
            viewportProvider = { _viewport },
            engineViewProvider = { engineViewRef },
            compositor = compositor,
            snapshotController = snapshots,
            surfaceHelper = surface,
            scrollCoordinator = scroller,
            syncRootBackground = ::syncRootBackground,
            captureCurrentTabPreview = ::captureCurrentTabPreview,
            isExitingProvider = ::isTransitioningOut,
            isHostVisibleProvider = { isHostVisible },
        )
    }

    private fun syncRootBackground() {
        val ctx = context ?: return
        val vp = _viewport ?: return
        val compositor = compositorHelper ?: return
        val components = (ctx.applicationContext as? UHApp)?.components ?: return
        val selected = components.store.state.selectedTab
        compositor.syncBackground(
            context = ctx,
            root = vp.root,
            browserLayout = vp.browserLayout,
            swipeRefresh = vp.swipeRefresh,
            selectedTab = selected,
        )
    }

    private fun schedulePreviewCapture(delayMs: Long) {
        if (!isHostVisible) return
        loadCaptureJob = BrowserPreviewCapture.schedulePreviewCapture(
            scope = viewLifecycleOwner.lifecycleScope,
            existingJob = loadCaptureJob,
            delayMs = delayMs,
            tabProvider = { (context?.applicationContext as? UHApp)?.components?.store?.state?.selectedTab },
            engineViewProvider = { engineViewRef },
        )
    }

    private fun captureCurrentTabPreview(onComplete: ((Bitmap?) -> Unit)? = null) {
        if (!isAdded || _viewport == null || !isHostVisible) {
            onComplete?.invoke(null)
            return
        }
        val currentTab = (requireContext().applicationContext as? UHApp)?.components?.store?.state?.selectedTab
        BrowserPreviewCapture.captureCurrentTabPreview(
            tab = currentTab,
            engineView = engineViewRef,
            onComplete = onComplete,
        )
    }

    fun onBackPressed(): Boolean {
        if (!isAdded || isDetached || context == null || !isHostVisible) return false
        if (ReaderModeManager.state.value.isActive) {
            ReaderModeManager.exitReader()
            viewModel.setToolbarAutoHidden(false)
            return true
        }
        val components = (requireContext().applicationContext as UHApp).components
        val state = components.store.state.selectedTab
        if (featureHost.onBackPressed()) {
            return true
        }
        if (state != null && state.content.canGoBack) {
            components.useCases.sessionUseCases.goBack.invoke(state.id)
            return true
        }
        val parentId = state?.parentId
        if (parentId != null && components.store.state.tabs.any { it.id == parentId }) {
            components.useCases.tabsUseCases.removeTab(state.id, selectParentIfExists = true)
            return true
        }
        return false
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        val components = (context?.applicationContext as? UHApp)?.components
        val selectedTab = components?.store?.state?.selectedTab
        val session = selectedTab?.engineState?.engineSession
        val shouldShow = !hidden && isHostVisible && !viewModel.isEditing.value
        if (!shouldShow) {
            snapshotController?.clearImmediately(_viewport?.tabPreviewOverlay)
        } else if (isResumed && selectedTab != null) {
            snapshotController?.holdSnapshot(
                overlay = _viewport?.tabPreviewOverlay,
                tabId = selectedTab.id,
                isPrivate = selectedTab.content.private,
                fallbackToLastActive = true,
            )
        }
        surfaceHelper?.setEngineViewportVisible(
            visible = shouldShow,
            compositor = compositorHelper,
            engineSession = session,
        )
        if (shouldShow && isResumed) {
            recoverCompositorSurface(forceRender = true)
        }
    }

    override fun onResume() {
        super.onResume()
        val components = (context?.applicationContext as? UHApp)?.components
        val selectedTab = components?.store?.state?.selectedTab
        if (!isHostVisible) {
            isExitingDestination = true
            _viewport?.swipeRefresh?.visibility = View.INVISIBLE
            snapshotController?.clearImmediately(_viewport?.tabPreviewOverlay)
            surfaceHelper?.setEngineViewportVisible(
                visible = false,
                compositor = compositorHelper,
                engineSession = selectedTab?.engineState?.engineSession,
            )
            return
        }
        isExitingDestination = false
        _viewport?.swipeRefresh?.visibility = View.VISIBLE
        app.harvester.companion.core.lifecycle.AppSleepManager.ensureSelectedTabAwake()
        syncRootBackground()
        if (!viewModel.isEditing.value && !isHidden) {
            if (selectedTab != null) {
                snapshotController?.holdSnapshot(
                    overlay = _viewport?.tabPreviewOverlay,
                    tabId = selectedTab.id,
                    isPrivate = selectedTab.content.private,
                    fallbackToLastActive = true,
                )
            }
            recoverCompositorSurface(forceRender = true)
        } else {
            snapshotController?.clearImmediately(_viewport?.tabPreviewOverlay)
            surfaceHelper?.setEngineViewportVisible(
                visible = false,
                compositor = compositorHelper,
                engineSession = selectedTab?.engineState?.engineSession,
            )
        }
    }

    override fun onPause() {
        BrowserWindowController.updateKeepScreenOn(activity, false)
        BrowserWindowController.updateReaderBrightness(activity, -1f)
        if (isHostVisible) {
            captureCurrentTabPreview()
        }
        val inPip = activity?.isInPictureInPictureMode == true
        if (!inPip && (isRemoving || isHidden || !isHostVisible)) {
            setHostVisible(false)
        }
        super.onPause()
    }

    override fun onStart() {
        super.onStart()
        if (isHostVisible) {
            app.harvester.companion.core.lifecycle.AppSleepManager.ensureSelectedTabAwake()
        }
        downloadCoordinator.onStart()
    }

    override fun onStop() {
        super.onStop()
        downloadCoordinator.onStop()
    }

    private fun recoverCompositorSurface(forceRender: Boolean = false) {
        if (!isHostVisible) return
        val ctx = context ?: return
        val components = (ctx.applicationContext as? UHApp)?.components ?: return
        val compositor = compositorHelper ?: return
        val ev = engineViewRef ?: return
        compositor.ensureSessionActiveAndRendered(
            context = ctx,
            components = components,
            engineView = ev,
            surfaceHelper = surfaceHelper,
            scrollCoordinator = scrollCoordinator,
            forceRender = forceRender,
            onFrameRendered = { session ->
                snapshotController?.releaseAfterFirstPaint(
                    overlay = _viewport?.tabPreviewOverlay,
                    engineView = engineViewRef,
                    engineSession = session,
                )
            },
        )
    }

    override fun onDestroyView() {
        snapshotController?.cancel()
        snapshotController = null
        BrowserDynamicToolbarHelper.resetCache()
        surfaceHelper?.detach()
        surfaceHelper = null
        scrollCoordinator?.let { viewModel.detachScrollTouchListener(it) }
        scrollCoordinator?.attachToSession(null)
        scrollCoordinator = null
        compositorHelper?.cancel()
        compositorHelper = null
        loadCaptureJob?.cancel()
        loadCaptureJob = null
        runCatching { engineViewRef?.release() }
        runCatching { engineViewRef?.onDestroy() }
        engineViewRef = null
        _viewport = null
        super.onDestroyView()
    }
}

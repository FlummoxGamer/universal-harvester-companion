package app.harvester.companion.browser

import android.graphics.Bitmap
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.lifecycleScope
import app.harvester.companion.ThemePrefs
import app.harvester.companion.UHApp
import app.harvester.companion.UHLog
import app.harvester.companion.browser.reader.ReaderModeManager
import app.harvester.companion.databinding.FragmentBrowserBinding
import app.harvester.companion.theme.UHTheme
import kotlinx.coroutines.Job
import mozilla.components.browser.state.selector.selectedTab
import mozilla.components.concept.engine.EngineView

/**
 * Slim host Fragment coordinating the web engine viewport, Compose overlays,
 * and modular browser feature delegates.
 */
class BrowserFragment : Fragment() {

    companion object {
        private const val KEY_HAS_LOADED_INITIAL_URL = "has_loaded_initial_url"
    }

    private var _binding: FragmentBrowserBinding? = null
    private val binding get() = _binding!!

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

    internal fun isTransitioningOut(): Boolean = isExitingDestination || isRemoving || isDetached

    fun prepareForExitTransition() {
        if (isExitingDestination) return
        isExitingDestination = true
        snapshotController?.clearImmediately(_binding?.tabPreviewOverlay)
        val session = (context?.applicationContext as? UHApp)?.components?.store?.state?.selectedTab?.engineState?.engineSession
        surfaceHelper?.setEngineViewportVisible(
            visible = false,
            compositor = compositorHelper,
            engineSession = session,
        )
        _binding?.swipeRefresh?.visibility = View.INVISIBLE
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        initialUrl = arguments?.getString("url")
        hasLoadedInitialUrl = savedInstanceState?.getBoolean(KEY_HAS_LOADED_INITIAL_URL, false) ?: false
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_HAS_LOADED_INITIAL_URL, hasLoadedInitialUrl)
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentBrowserBinding.inflate(inflater, container, false)
        return binding.root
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
        binding.swipeRefresh.addView(engineAndroidView)
        if (viewModel.isEditing.value || isHidden) {
            surface.setEngineViewportVisible(
                visible = false,
                compositor = compositor,
                engineSession = components.store.state.selectedTab?.engineState?.engineSession,
            )
        }

        val initialBg = ThemePrefs.resolveBackgroundColorInt(context)
        binding.swipeRefresh.setBackgroundColor(initialBg)
        engineAndroidView.setBackgroundColor(android.graphics.Color.TRANSPARENT)
        val initialTab = components.store.state.selectedTab
        compositor.applyClearColor(initialTab, initialBg)
        compositor.clearCover(engineView)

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
        binding.browserLayout.addView(overlayComposeView)

        featureHost.setup(
            rootView = binding.root,
            swipeRefresh = binding.swipeRefresh,
            components = components,
            engineView = engineView,
        )

        if (!hasLoadedInitialUrl) {
            hasLoadedInitialUrl = true
            val urlToLoad = initialUrl?.takeIf { it.isNotBlank() }
            if (urlToLoad != null) {
                viewModel.setPendingUrl(urlToLoad)
                val activeTab = components.store.state.selectedTab
                val canReuseBlank = activeTab != null &&
                    (activeTab.content.url.isBlank() || activeTab.content.url == "about:blank")
                if (activeTab != null && canReuseBlank) {
                    components.useCases.sessionUseCases.loadUrl(urlToLoad, activeTab.id)
                } else {
                    components.useCases.tabsUseCases.addTab(
                        url = urlToLoad,
                        selectTab = true,
                        private = activeTab?.content?.private == true,
                    )
                }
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
            browserLayoutProvider = { _binding?.browserLayout },
            previewOverlayProvider = { _binding?.tabPreviewOverlay },
            engineViewProvider = { engineViewRef },
            compositorHelper = compositor,
            snapshotController = snapshots,
            scrollCoordinator = scroller,
            surfaceHelper = surface,
            schedulePreviewCapture = ::schedulePreviewCapture,
        )

        BrowserWindowController.installWindowInsets(
            browserLayout = binding.browserLayout,
            viewModel = viewModel,
            components = components,
            isExitingProvider = ::isTransitioningOut,
        )

        BrowserWindowController.installBackPressedCallback(
            fragment = this,
            viewModel = viewModel,
            components = components,
            onHandlePageBack = ::onBackPressed,
        )

        BrowserLifecycleObservers.bind(
            fragment = this,
            context = context,
            components = components,
            viewModel = viewModel,
            bindingProvider = { _binding },
            engineViewProvider = { engineViewRef },
            compositor = compositor,
            snapshotController = snapshots,
            surfaceHelper = surface,
            scrollCoordinator = scroller,
            syncRootBackground = ::syncRootBackground,
            captureCurrentTabPreview = ::captureCurrentTabPreview,
            isExitingProvider = ::isTransitioningOut,
        )
    }

    private fun syncRootBackground() {
        val ctx = context ?: return
        val b = _binding ?: return
        val compositor = compositorHelper ?: return
        val components = (ctx.applicationContext as? UHApp)?.components ?: return
        val selected = components.store.state.selectedTab
        compositor.syncBackground(
            context = ctx,
            root = b.root,
            browserLayout = b.browserLayout,
            swipeRefresh = b.swipeRefresh,
            selectedTab = selected,
        )
    }

    private fun schedulePreviewCapture(delayMs: Long) {
        loadCaptureJob = BrowserPreviewCapture.schedulePreviewCapture(
            scope = viewLifecycleOwner.lifecycleScope,
            existingJob = loadCaptureJob,
            delayMs = delayMs,
            tabProvider = { (context?.applicationContext as? UHApp)?.components?.store?.state?.selectedTab },
            engineViewProvider = { engineViewRef },
        )
    }

    private fun captureCurrentTabPreview(onComplete: ((Bitmap?) -> Unit)? = null) {
        if (!isAdded || _binding == null) {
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
        if (!isAdded || isDetached || context == null) return false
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
        if (hidden) {
            snapshotController?.clearImmediately(_binding?.tabPreviewOverlay)
        } else if (isResumed && !viewModel.isEditing.value && selectedTab != null) {
            snapshotController?.holdSnapshot(
                overlay = _binding?.tabPreviewOverlay,
                tabId = selectedTab.id,
                isPrivate = selectedTab.content.private,
                fallbackToLastActive = true,
            )
        }
        surfaceHelper?.setEngineViewportVisible(
            visible = !hidden && !viewModel.isEditing.value,
            compositor = compositorHelper,
            engineSession = session,
        )
        if (!hidden && isResumed && !viewModel.isEditing.value) {
            recoverCompositorSurface(forceRender = true)
        }
    }

    override fun onResume() {
        super.onResume()
        isExitingDestination = false
        _binding?.swipeRefresh?.visibility = View.VISIBLE
        app.harvester.companion.core.lifecycle.AppSleepManager.ensureSelectedTabAwake()
        syncRootBackground()
        val components = (context?.applicationContext as? UHApp)?.components
        val selectedTab = components?.store?.state?.selectedTab
        if (!viewModel.isEditing.value && !isHidden) {
            if (selectedTab != null) {
                snapshotController?.holdSnapshot(
                    overlay = _binding?.tabPreviewOverlay,
                    tabId = selectedTab.id,
                    isPrivate = selectedTab.content.private,
                    fallbackToLastActive = true,
                )
            }
            recoverCompositorSurface(forceRender = true)
        } else {
            snapshotController?.clearImmediately(_binding?.tabPreviewOverlay)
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
        captureCurrentTabPreview()
        val inPip = activity?.isInPictureInPictureMode == true
        if (!inPip && (isRemoving || isHidden)) {
            prepareForExitTransition()
        }
        super.onPause()
    }

    override fun onStart() {
        super.onStart()
        app.harvester.companion.core.lifecycle.AppSleepManager.ensureSelectedTabAwake()
        downloadCoordinator.onStart()
    }

    override fun onStop() {
        super.onStop()
        downloadCoordinator.onStop()
    }

    private fun recoverCompositorSurface(forceRender: Boolean = false) {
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
                    overlay = _binding?.tabPreviewOverlay,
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
        _binding = null
        super.onDestroyView()
    }
}

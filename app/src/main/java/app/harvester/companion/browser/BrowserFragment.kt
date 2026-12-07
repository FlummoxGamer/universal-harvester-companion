package app.harvester.companion.browser

import android.graphics.Bitmap
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.view.ViewCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.harvester.companion.SettingsPrefs
import app.harvester.companion.ThemePrefs
import app.harvester.companion.UHApp
import app.harvester.companion.UHLog
import app.harvester.companion.browser.reader.ReaderModeManager
import app.harvester.companion.databinding.FragmentBrowserBinding
import app.harvester.companion.theme.UHTheme
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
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

        downloadCoordinator.attach(view = view, components = components)

        val engineView = components.engine.createView(context, null)
        engineViewRef = engineView
        val engineAndroidView = engineView.asView()
        binding.swipeRefresh.addView(engineAndroidView)

        val initialBg = ThemePrefs.resolveBackgroundColorInt(context)
        binding.swipeRefresh.setBackgroundColor(initialBg)
        engineAndroidView.setBackgroundColor(android.graphics.Color.TRANSPARENT)
        val initialTab = components.store.state.selectedTab
        compositor.applyClearColor(initialTab, initialBg)
        val shouldCoverInitially = !ReaderModeManager.state.value.isActive &&
            (initialTab == null || (initialTab.content.loading && initialTab.content.progress < 32))
        if (shouldCoverInitially) {
            compositor.applyCoverColor(engineAndroidView, initialBg)
        }

        val overlayComposeView = ComposeView(context).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            setContent {
                UHTheme {
                    BrowserOverlays(
                        components = components,
                        isBarBottomFlow = viewModel.isBarBottom,
                        pendingUrlFlow = viewModel.pendingUrl,
                        onBeforeNavigation = {
                            compositor.applyNativeCover(
                                context = context,
                                selectedTab = components.store.state.selectedTab,
                                forceCoverUntilPaint = true,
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
                if (canReuseBlank) {
                    components.useCases.sessionUseCases.loadUrl(urlToLoad, activeTab!!.id)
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
            engineViewProvider = { engineViewRef },
            compositorHelper = compositor,
            schedulePreviewCapture = ::schedulePreviewCapture,
        )

        BrowserWindowController.installWindowInsets(
            browserLayout = binding.browserLayout,
            viewModel = viewModel,
            components = components,
        )

        BrowserWindowController.installBackPressedCallback(
            fragment = this,
            viewModel = viewModel,
            components = components,
            onHandlePageBack = ::onBackPressed,
        )

        fun syncDynamicToolbar() {
            val isHtml5Fs = components.store.state.selectedTab?.content?.fullScreen == true
            BrowserDynamicToolbarHelper.applyDynamicToolbarMetrics(
                engineView = engineViewRef,
                swipeRefresh = _binding?.swipeRefresh,
                viewModel = viewModel,
                isHtml5Fullscreen = isHtml5Fs,
            )
        }
        syncDynamicToolbar()

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.isBarBottom.collect {
                        _binding?.browserLayout?.let { ViewCompat.requestApplyInsets(it) }
                        syncDynamicToolbar()
                    }
                }
                launch {
                    viewModel.isAutoHideBarEnabled.collect { enabled ->
                        if (!enabled) viewModel.snapToolbarProgress(hide = false, animate = false)
                        _binding?.browserLayout?.let { ViewCompat.requestApplyInsets(it) }
                        syncDynamicToolbar()
                    }
                }
                launch {
                    viewModel.toolbarHideProgress.collect {
                        // Never call requestApplyInsets here: resizing SurfaceView mid-scroll causes white frames
                        syncDynamicToolbar()
                    }
                }
                launch {
                    viewModel.measuredToolbarHeightPx.collect {
                        if (!viewModel.isAutoHideBarEnabled.value) {
                            _binding?.browserLayout?.let { ViewCompat.requestApplyInsets(it) }
                        }
                        syncDynamicToolbar()
                    }
                }
                launch {
                    viewModel.isPageScrollable.collect {
                        syncDynamicToolbar()
                    }
                }
                launch {
                    viewModel.chromeExtraDp.collect {
                        _binding?.browserLayout?.let { ViewCompat.requestApplyInsets(it) }
                        syncDynamicToolbar()
                    }
                }
                launch {
                    viewModel.capturePreviewSignal.collect { onDone ->
                        captureCurrentTabPreview { onDone?.invoke() }
                    }
                }
                launch {
                    viewModel.geckoCoverSignal.collect {
                        compositor.applyNativeCover(
                            context = context,
                            selectedTab = components.store.state.selectedTab,
                            forceCoverUntilPaint = true,
                        )
                    }
                }
                launch {
                    viewModel.isImmersiveFullscreen.collect {
                        _binding?.browserLayout?.let { ViewCompat.requestApplyInsets(it) }
                        syncDynamicToolbar()
                    }
                }
                launch {
                    ReaderModeManager.state.collect { readerState ->
                        BrowserWindowController.updateKeepScreenOn(
                            activity = activity,
                            keepOn = readerState.isActive || readerState.ttsPlaying,
                        )
                        BrowserWindowController.updateReaderBrightness(
                            activity = activity,
                            brightness = if (readerState.isActive) readerState.prefs.brightness else -1f,
                        )
                        syncRootBackground()
                        _binding?.swipeRefresh?.isEnabled = !viewModel.isInPipMode.value && !readerState.isActive
                        _binding?.browserLayout?.let { ViewCompat.requestApplyInsets(it) }
                        syncDynamicToolbar()
                    }
                }
                launch {
                    viewModel.isInPipMode.collect { inPip ->
                        val readerActive = ReaderModeManager.state.value.isActive
                        _binding?.swipeRefresh?.isEnabled = !inPip && !readerActive
                        _binding?.browserLayout?.let { ViewCompat.requestApplyInsets(it) }
                        syncDynamicToolbar()
                    }
                }
                launch {
                    ThemePrefs.modeFlow(context).collect { syncRootBackground() }
                }
                launch {
                    SettingsPrefs.enhanceDarkFlow(context).collect { syncRootBackground() }
                }
            }
        }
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
        if (selected?.content?.loading == true && selected.content.progress < 32) {
            compositor.applyNativeCover(
                context = ctx,
                selectedTab = selected,
                forceCoverUntilPaint = true,
            )
        }
    }

    private fun schedulePreviewCapture(delayMs: Long) {
        loadCaptureJob?.cancel()
        loadCaptureJob = viewLifecycleOwner.lifecycleScope.launch {
            delay(delayMs)
            captureCurrentTabPreview()
        }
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
        if (state != null && state.content.canGoBack) {
            compositorHelper?.applyNativeCover(
                context = context,
                selectedTab = state,
                forceCoverUntilPaint = true,
            )
        }
        if (featureHost.onBackPressed()) {
            return true
        }
        if (state != null && state.content.canGoBack) {
            compositorHelper?.applyNativeCover(
                context = context,
                selectedTab = state,
                forceCoverUntilPaint = true,
            )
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

    override fun onResume() {
        super.onResume()
        app.harvester.companion.core.lifecycle.AppSleepManager.ensureSelectedTabAwake()
        syncRootBackground()
        recoverCompositorSurface()
        _binding?.let { b ->
            b.tabPreviewOverlay.animate().cancel()
            b.tabPreviewOverlay.setImageDrawable(null)
            b.tabPreviewOverlay.visibility = View.GONE
            b.tabPreviewOverlay.alpha = 1f
        }
    }

    override fun onPause() {
        BrowserWindowController.updateKeepScreenOn(activity, false)
        BrowserWindowController.updateReaderBrightness(activity, -1f)
        captureCurrentTabPreview()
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

    private fun recoverCompositorSurface() {
        val ctx = context ?: return
        val components = (ctx.applicationContext as? UHApp)?.components ?: return
        val compositor = compositorHelper ?: return
        val ev = engineViewRef ?: return
        compositor.ensureSessionActiveAndRendered(ctx, components, ev)
    }

    override fun onDestroyView() {
        compositorHelper?.cancel()
        compositorHelper = null
        loadCaptureJob?.cancel()
        loadCaptureJob = null
        engineViewRef = null
        _binding = null
        super.onDestroyView()
    }
}

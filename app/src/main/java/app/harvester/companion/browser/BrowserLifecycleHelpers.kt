package app.harvester.companion.browser

import android.content.Context
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import androidx.core.view.ViewCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.harvester.companion.GeckoWebExtensionBridge
import app.harvester.companion.SettingsPrefs
import app.harvester.companion.ThemePrefs
import app.harvester.companion.browser.reader.ReaderModeManager
import app.harvester.companion.components.Components
import app.harvester.companion.databinding.FragmentBrowserBinding
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import mozilla.components.browser.state.selector.selectedTab
import mozilla.components.concept.engine.EngineSession
import mozilla.components.concept.engine.EngineView

// --- Section: BrowserSurfaceLifecycleHelper ---

/**
 * Monitors the internal [SurfaceView] backing [EngineView], defers compositor rendering
 * until [SurfaceHolder] owns a valid surface, and toggles viewport visibility using
 * [View.INVISIBLE] rather than [View.GONE] so layout geometry stays intact across overlays.
 */
internal class BrowserSurfaceLifecycleHelper(
    private val engineView: EngineView,
) {
    private var trackedSurfaceView: SurfaceView? = findSurfaceView(engineView.asView())
    private var surfaceReady: Boolean = trackedSurfaceView?.holder?.surface?.isValid == true
    private var pendingReadyAction: (() -> Unit)? = null
    private var fallbackPostRunnable: Runnable? = null

    private val surfaceCallback = object : SurfaceHolder.Callback {
        override fun surfaceCreated(holder: SurfaceHolder) {
            surfaceReady = holder.surface?.isValid == true
            if (surfaceReady) flushPendingAction()
        }

        override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
            surfaceReady = width > 0 && height > 0 && holder.surface?.isValid == true
            if (surfaceReady) flushPendingAction()
        }

        override fun surfaceDestroyed(holder: SurfaceHolder) {
            surfaceReady = false
        }
    }

    init {
        trackedSurfaceView?.holder?.addCallback(surfaceCallback)
    }

    private fun resolveSurfaceView(): SurfaceView? {
        val current = findSurfaceView(engineView.asView())
        if (current !== trackedSurfaceView) {
            runCatching { trackedSurfaceView?.holder?.removeCallback(surfaceCallback) }
            trackedSurfaceView = current
            current?.holder?.addCallback(surfaceCallback)
        }
        return current
    }

    fun isSurfaceReady(): Boolean {
        val evView = engineView.asView()
        if (evView.visibility != View.VISIBLE) return false
        val sv = resolveSurfaceView() ?: return evView.isAttachedToWindow && evView.width > 0 && evView.height > 0
        val valid = sv.visibility == View.VISIBLE && sv.holder?.surface?.isValid == true
        surfaceReady = valid
        return valid
    }

    fun runWhenSurfaceReady(action: () -> Unit) {
        val view = engineView.asView()
        if (view.visibility != View.VISIBLE) {
            view.visibility = View.VISIBLE
        }
        resolveSurfaceView()?.let { sv ->
            if (sv.visibility != View.VISIBLE) {
                sv.visibility = View.VISIBLE
            }
        }
        if (isSurfaceReady()) {
            cancelPendingAction()
            action()
            return
        }
        pendingReadyAction = action
        view.requestLayout()
        scheduleSurfaceCheck(attempt = 0)
    }

    private fun scheduleSurfaceCheck(attempt: Int) {
        val view = engineView.asView()
        fallbackPostRunnable?.let { view.removeCallbacks(it) }
        val delayMs = if (attempt == 0) 60L else 220L
        val check = Runnable {
            fallbackPostRunnable = null
            if (isSurfaceReady()) {
                flushPendingAction()
            } else if (attempt == 0 && pendingReadyAction != null) {
                scheduleSurfaceCheck(attempt = 1)
            } else if (pendingReadyAction != null && view.isAttachedToWindow && view.visibility == View.VISIBLE) {
                // Ensure the render action still executes if GeckoView uses a non-SurfaceView backing child.
                flushPendingAction()
            }
        }
        fallbackPostRunnable = check
        view.postDelayed(check, delayMs)
    }

    fun setEngineViewportVisible(
        visible: Boolean,
        compositor: BrowserGeckoCompositorHelper?,
        engineSession: EngineSession?,
    ) {
        val evView = engineView.asView()
        val sv = resolveSurfaceView()
        if (!visible) {
            cancelPendingAction()
            compositor?.clearCover(engineView)
            compositor?.setSessionActive(engineSession, false)
            if (evView.visibility != View.INVISIBLE) {
                evView.visibility = View.INVISIBLE
            }
            if (sv != null && sv.visibility != View.INVISIBLE) {
                sv.visibility = View.INVISIBLE
            }
        } else {
            if (evView.visibility != View.VISIBLE) {
                evView.visibility = View.VISIBLE
            }
            if (sv != null && sv.visibility != View.VISIBLE) {
                sv.visibility = View.VISIBLE
            }
        }
    }

    fun detach() {
        cancelPendingAction()
        runCatching { trackedSurfaceView?.holder?.removeCallback(surfaceCallback) }
        trackedSurfaceView = null
    }

    private fun flushPendingAction() {
        val action = pendingReadyAction ?: return
        pendingReadyAction = null
        fallbackPostRunnable?.let { engineView.asView().removeCallbacks(it) }
        fallbackPostRunnable = null
        action()
    }

    private fun cancelPendingAction() {
        pendingReadyAction = null
        fallbackPostRunnable?.let { engineView.asView().removeCallbacks(it) }
        fallbackPostRunnable = null
    }

    private fun findSurfaceView(root: View?): SurfaceView? {
        if (root == null) return null
        if (root is SurfaceView) return root
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                findSurfaceView(root.getChildAt(i))?.let { return it }
            }
        }
        return null
    }
}

// --- Section: BrowserLifecycleObservers ---

/**
 * Registers reactive UI, toolbar, surface isolation, reader mode, and theme observers
 * for [BrowserFragment] to keep the Fragment host slim and modular.
 */
internal object BrowserLifecycleObservers {

    fun bind(
        fragment: Fragment,
        context: Context,
        components: Components,
        viewModel: BrowserViewModel,
        bindingProvider: () -> FragmentBrowserBinding?,
        engineViewProvider: () -> EngineView?,
        compositor: BrowserGeckoCompositorHelper,
        snapshotController: BrowserSnapshotTransitionController,
        surfaceHelper: BrowserSurfaceLifecycleHelper,
        scrollCoordinator: BrowserScrollCoordinator,
        syncRootBackground: () -> Unit,
        captureCurrentTabPreview: ((android.graphics.Bitmap?) -> Unit) -> Unit,
        isExitingProvider: () -> Boolean = { false },
    ) {
        fun syncDynamicToolbar() {
            if (isExitingProvider()) return
            val b = bindingProvider() ?: return
            val isHtml5Fs = components.store.state.selectedTab?.content?.fullScreen == true
            BrowserDynamicToolbarHelper.applyDynamicToolbarMetrics(
                engineView = engineViewProvider(),
                swipeRefresh = b.swipeRefresh,
                viewModel = viewModel,
                isHtml5Fullscreen = isHtml5Fs,
            )
        }
        syncDynamicToolbar()

        fragment.viewLifecycleOwner.lifecycleScope.launch {
            fragment.viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.isBarBottom.collect {
                        bindingProvider()?.browserLayout?.let { ViewCompat.requestApplyInsets(it) }
                        syncDynamicToolbar()
                    }
                }
                launch {
                    viewModel.isAutoHideBarEnabled.collect { enabled ->
                        if (!enabled) viewModel.snapToolbarProgress(hide = false, animate = false)
                        bindingProvider()?.browserLayout?.let { ViewCompat.requestApplyInsets(it) }
                        syncDynamicToolbar()
                    }
                }
                launch {
                    viewModel.toolbarHideProgress.collect {
                        syncDynamicToolbar()
                    }
                }
                launch {
                    viewModel.measuredToolbarHeightPx.collect {
                        if (!viewModel.isAutoHideBarEnabled.value) {
                            bindingProvider()?.browserLayout?.let { ViewCompat.requestApplyInsets(it) }
                        }
                        syncDynamicToolbar()
                    }
                }
                launch {
                    combine(
                        GeckoWebExtensionBridge.pageScrollable,
                        GeckoWebExtensionBridge.pageAtBottom,
                        GeckoWebExtensionBridge.pageAtTop,
                    ) { scrollable, atBottom, atTop ->
                        Triple(scrollable, atBottom, atTop)
                    }.collect { (scrollable, atBottom, atTop) ->
                        scrollCoordinator.onPageScrollMetrics(scrollable, atBottom, atTop)
                        syncDynamicToolbar()
                    }
                }
                launch {
                    viewModel.isPageScrollable.collect {
                        syncDynamicToolbar()
                    }
                }
                launch {
                    var wasEditing = viewModel.isEditing.value
                    viewModel.isEditing.collect { editing ->
                        if (isExitingProvider()) return@collect
                        val tab = components.store.state.selectedTab
                        val ev = engineViewProvider()
                        val overlay = bindingProvider()?.tabPreviewOverlay
                        if (editing) {
                            snapshotController.clearImmediately(overlay)
                        } else if (wasEditing && !fragment.isHidden && tab != null) {
                            snapshotController.holdSnapshot(
                                overlay = overlay,
                                tabId = tab.id,
                                isPrivate = tab.content.private,
                                fallbackToLastActive = true,
                            )
                        }
                        wasEditing = editing

                        surfaceHelper.setEngineViewportVisible(
                            visible = !editing && !fragment.isHidden,
                            compositor = compositor,
                            engineSession = tab?.engineState?.engineSession,
                        )
                        if (!editing && !fragment.isHidden && ev != null) {
                            compositor.ensureSessionActiveAndRendered(
                                context = context,
                                components = components,
                                engineView = ev,
                                surfaceHelper = surfaceHelper,
                                scrollCoordinator = scrollCoordinator,
                                forceRender = true,
                                onFrameRendered = { session ->
                                    snapshotController.releaseAfterFirstPaint(
                                        overlay = bindingProvider()?.tabPreviewOverlay,
                                        engineView = engineViewProvider(),
                                        engineSession = session,
                                    )
                                },
                            )
                        }
                    }
                }
                launch {
                    viewModel.chromeExtraDp.collect {
                        if (isExitingProvider()) return@collect
                        bindingProvider()?.browserLayout?.let { ViewCompat.requestApplyInsets(it) }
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
                        bindingProvider()?.browserLayout?.let { ViewCompat.requestApplyInsets(it) }
                        syncDynamicToolbar()
                    }
                }
                launch {
                    ReaderModeManager.state.collect { readerState ->
                        BrowserWindowController.updateKeepScreenOn(
                            activity = fragment.activity,
                            keepOn = readerState.isActive || readerState.ttsPlaying,
                        )
                        BrowserWindowController.updateReaderBrightness(
                            activity = fragment.activity,
                            brightness = if (readerState.isActive) readerState.prefs.brightness else -1f,
                        )
                        syncRootBackground()
                        bindingProvider()?.swipeRefresh?.isEnabled =
                            !viewModel.isInPipMode.value && !readerState.isActive
                        bindingProvider()?.browserLayout?.let { ViewCompat.requestApplyInsets(it) }
                        syncDynamicToolbar()
                    }
                }
                launch {
                    viewModel.isInPipMode.collect { inPip ->
                        val readerActive = ReaderModeManager.state.value.isActive
                        bindingProvider()?.swipeRefresh?.isEnabled = !inPip && !readerActive
                        bindingProvider()?.browserLayout?.let { ViewCompat.requestApplyInsets(it) }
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
}

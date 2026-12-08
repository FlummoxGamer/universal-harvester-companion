package app.harvester.companion.browser

import android.content.Context
import android.view.View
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
import mozilla.components.concept.engine.EngineView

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
        surfaceHelper: BrowserSurfaceLifecycleHelper,
        scrollCoordinator: BrowserScrollCoordinator,
        syncRootBackground: () -> Unit,
        captureCurrentTabPreview: ((android.graphics.Bitmap?) -> Unit) -> Unit,
    ) {
        fun syncDynamicToolbar() {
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
                var lastTopAutoHideSettledShown: Boolean? = null
                launch {
                    viewModel.toolbarHideProgress.collect { progress ->
                        syncDynamicToolbar()
                        if (!viewModel.isBarBottom.value && viewModel.isAutoHideBarEnabled.value) {
                            val settledShown = when {
                                !viewModel.isPageScrollable.value || progress <= 0.05f -> true
                                progress >= 0.95f -> false
                                else -> null
                            }
                            if (settledShown != null && settledShown != lastTopAutoHideSettledShown) {
                                lastTopAutoHideSettledShown = settledShown
                                bindingProvider()?.browserLayout?.let { ViewCompat.requestApplyInsets(it) }
                            }
                        } else {
                            lastTopAutoHideSettledShown = null
                        }
                    }
                }
                launch {
                    viewModel.measuredToolbarHeightPx.collect {
                        if (!viewModel.isAutoHideBarEnabled.value || !viewModel.isBarBottom.value) {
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
                    viewModel.isPageScrollable.collect { scrollable ->
                        if (!viewModel.isBarBottom.value && viewModel.isAutoHideBarEnabled.value && !scrollable) {
                            lastTopAutoHideSettledShown = true
                            bindingProvider()?.browserLayout?.let { ViewCompat.requestApplyInsets(it) }
                        }
                        syncDynamicToolbar()
                    }
                }
                launch {
                    viewModel.isEditing.collect { editing ->
                        val tab = components.store.state.selectedTab
                        val ev = engineViewProvider()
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
                            )
                        }
                    }
                }
                launch {
                    viewModel.chromeExtraDp.collect {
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

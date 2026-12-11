package app.harvester.companion.browser

import android.content.res.Configuration
import android.view.View
import android.view.WindowManager
import androidx.activity.OnBackPressedCallback
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentActivity
import androidx.navigation.fragment.NavHostFragment
import app.harvester.companion.R
import app.harvester.companion.browser.reader.ReaderModeManager
import app.harvester.companion.components.Components
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import mozilla.components.browser.state.selector.selectedTab
import mozilla.components.concept.engine.EngineView

// --- Section: BrowserOverlayTracker ---

/**
 * Ref-counted tracker signaling when any native bottom sheet, dialog, or modal overlay
 * is displayed above the browser viewport so auto-hide toolbar gestures pause cleanly.
 */
object BrowserOverlayTracker {
    private val activeCount = AtomicInteger(0)
    private val _hasBlockingOverlay = MutableStateFlow(false)
    val hasBlockingOverlay: StateFlow<Boolean> = _hasBlockingOverlay.asStateFlow()

    fun acquire() {
        val next = activeCount.incrementAndGet()
        if (next > 0 && !_hasBlockingOverlay.value) {
            _hasBlockingOverlay.value = true
        }
    }

    fun release() {
        while (true) {
            val cur = activeCount.get()
            if (cur <= 0) {
                if (_hasBlockingOverlay.value) _hasBlockingOverlay.value = false
                return
            }
            val next = cur - 1
            if (activeCount.compareAndSet(cur, next)) {
                if (next == 0 && _hasBlockingOverlay.value) {
                    _hasBlockingOverlay.value = false
                }
                return
            }
        }
    }
}

@Composable
fun TrackBrowserBlockingOverlay() {
    DisposableEffect(Unit) {
        BrowserOverlayTracker.acquire()
        onDispose { BrowserOverlayTracker.release() }
    }
}

// --- Section: BrowserDynamicToolbarHelper ---

/**
 * Synchronizes [EngineView] dynamic toolbar metrics cleanly for both top and bottom bar modes.
 *
 * GeckoView computes fixed-bottom viewport positioning as:
 *   fixedBottomY = SurfaceHeight - dynamicToolbarMaxHeight - verticalClipping
 *
 * - Bottom Auto-Hide ON:
 *     surface translationY = 0
 *     maxHeight = H, verticalClipping = -hiddenPx (0 visible -> -H hidden)
 *     -> fixed-bottom website navbars sit flush above UH bottom bar when shown,
 *        glide 1:1 during scroll, and sit flush at screen bottom when hidden.
 * - Top Auto-Hide ON:
 *     surface translationY = +visiblePx (+H visible -> 0 hidden)
 *     maxHeight = H, verticalClipping = -hiddenPx (0 visible -> -H hidden)
 *     -> webpage top tracks UH top bar 1:1 with zero layout/insets resize jumps,
 *        while fixed-bottom elements remain anchored flush at screen bottom.
 */
internal object BrowserDynamicToolbarHelper {

    private var lastEngineIdentity: Int = 0
    private var lastMaxHeight: Int = Int.MIN_VALUE
    private var lastVerticalClipping: Int = Int.MIN_VALUE

    fun resetCache() {
        lastEngineIdentity = 0
        lastMaxHeight = Int.MIN_VALUE
        lastVerticalClipping = Int.MIN_VALUE
    }

    fun resolvePersistentToolbarHeightPx(view: View, viewModel: BrowserViewModel): Int {
        val measured = viewModel.measuredToolbarHeightPx.value
        if (measured > 0) return measured
        val density = view.resources.displayMetrics.density
        val isLandscape = view.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val basePx = ((if (isLandscape) 50f else 58f) * density).roundToInt()
        val extra = viewModel.chromeExtraDp.value
        val isBottom = viewModel.isBarBottom.value
        val extraSideDp = if (isBottom) extra.bottomDp else extra.topDp
        return basePx + (extraSideDp * density).roundToInt()
    }

    fun applyDynamicToolbarMetrics(
        engineView: EngineView?,
        swipeRefresh: View?,
        viewModel: BrowserViewModel,
        isHtml5Fullscreen: Boolean,
    ) {
        val ev = engineView ?: return
        val sr = swipeRefresh ?: return
        val readerState = ReaderModeManager.state.value
        val isReaderFs = readerState.isActive && readerState.prefs.isFullscreen
        val inFullscreen = viewModel.isInPipMode.value ||
            isHtml5Fullscreen ||
            viewModel.isImmersiveFullscreen.value ||
            isReaderFs

        val isAutoHide = viewModel.isAutoHideBarEnabled.value
        val isBottom = viewModel.isBarBottom.value
        val totalBarPx = resolvePersistentToolbarHeightPx(sr, viewModel).coerceAtLeast(0)

        if (inFullscreen || !isAutoHide || totalBarPx <= 0) {
            setTranslationIfChanged(sr, 0f)
            applyGeckoMetricsDeduped(ev, maxHeight = 0, verticalClipping = 0)
            return
        }

        val rawHideProgress = if (viewModel.isPageScrollable.value) {
            viewModel.toolbarHideProgress.value.coerceIn(0f, 1f)
        } else {
            0f
        }
        val hideProgress = when {
            rawHideProgress >= 0.995f -> 1f
            rawHideProgress <= 0.005f -> 0f
            else -> rawHideProgress
        }

        val hiddenPx = (totalBarPx * hideProgress).roundToInt().coerceIn(0, totalBarPx)
        val visiblePx = (totalBarPx - hiddenPx).coerceIn(0, totalBarPx)

        if (isBottom) {
            setTranslationIfChanged(sr, 0f)
            applyGeckoMetricsDeduped(ev, maxHeight = totalBarPx, verticalClipping = -hiddenPx)
        } else {
            // Top auto-hide: GPU-translate the surface downward by visiblePx while keeping
            // fixed-bottom elements anchored at screen bottom via matching negative clipping.
            setTranslationIfChanged(sr, visiblePx.toFloat())
            applyGeckoMetricsDeduped(ev, maxHeight = totalBarPx, verticalClipping = -hiddenPx)
        }
    }

    private fun setTranslationIfChanged(view: View, targetY: Float) {
        if (abs(view.translationY - targetY) > 0.25f) {
            view.animate().cancel()
            view.translationY = targetY
        }
    }

    private fun applyGeckoMetricsDeduped(ev: EngineView, maxHeight: Int, verticalClipping: Int) {
        val identity = System.identityHashCode(ev)
        val sameEngine = identity == lastEngineIdentity
        if (sameEngine && maxHeight == lastMaxHeight && verticalClipping == lastVerticalClipping) {
            return
        }
        runCatching {
            if (!sameEngine || maxHeight != lastMaxHeight) {
                ev.setDynamicToolbarMaxHeight(maxHeight)
            }
            if (!sameEngine || verticalClipping != lastVerticalClipping) {
                ev.setVerticalClipping(verticalClipping)
            }
            lastEngineIdentity = identity
            lastMaxHeight = maxHeight
            lastVerticalClipping = verticalClipping
        }
    }
}

// --- Section: BrowserWindowController ---

/**
 * Manages edge-to-edge window insets, back-navigation fallback, keep-screen-on,
 * and Reader Mode hardware brightness overrides for [BrowserFragment].
 */
internal object BrowserWindowController {

    fun installWindowInsets(
        browserLayout: View,
        viewModel: BrowserViewModel,
        components: Components,
        isExitingProvider: () -> Boolean = { false },
    ) {
        ViewCompat.setOnApplyWindowInsetsListener(browserLayout) { v, insets ->
            if (isExitingProvider()) {
                return@setOnApplyWindowInsetsListener insets
            }
            val inPip = viewModel.isInPipMode.value
            val isHtml5VideoFullScreen = components.store.state.selectedTab?.content?.fullScreen == true
            if (inPip || isHtml5VideoFullScreen) {
                v.setPadding(0, 0, 0, 0)
                return@setOnApplyWindowInsetsListener insets
            }
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.statusBars() or
                    WindowInsetsCompat.Type.displayCutout() or
                    WindowInsetsCompat.Type.navigationBars(),
            )
            val readerStateNow = ReaderModeManager.state.value
            val isReaderFs = readerStateNow.isActive && readerStateNow.prefs.isFullscreen
            if (viewModel.isImmersiveFullscreen.value || isReaderFs) {
                v.setPadding(bars.left, bars.top, bars.right, 0)
                return@setOnApplyWindowInsetsListener insets
            }
            val density = v.resources.displayMetrics.density
            val isAutoHide = viewModel.isAutoHideBarEnabled.value
            val isBottom = viewModel.isBarBottom.value
            val extra = viewModel.chromeExtraDp.value
            val persistentPx = BrowserDynamicToolbarHelper.resolvePersistentToolbarHeightPx(v, viewModel)
            val dockedTopPx = if (!isBottom && !isAutoHide) persistentPx else 0
            val dockedBottomPx = if (isBottom && !isAutoHide) persistentPx else 0
            val extraTopStripPx = if (isBottom) kotlin.math.round(extra.topDp * density).toInt() else 0
            val topPadding = bars.top + extraTopStripPx + dockedTopPx
            val bottomPadding = bars.bottom + dockedBottomPx
            if (v.paddingLeft != bars.left || v.paddingTop != topPadding ||
                v.paddingRight != bars.right || v.paddingBottom != bottomPadding
            ) {
                v.setPadding(bars.left, topPadding, bars.right, bottomPadding)
            }
            insets
        }
        ViewCompat.requestApplyInsets(browserLayout)
    }

    fun installBackPressedCallback(
        fragment: Fragment,
        viewModel: BrowserViewModel,
        components: Components,
        onHandlePageBack: () -> Boolean,
    ) {
        val backCallback = object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (viewModel.isEditing.value) {
                    viewModel.exitEditMode()
                    return
                }
                if (viewModel.wasEditModeRecentlyDismissed()) {
                    return
                }
                if (viewModel.showFindInPage.value) {
                    viewModel.closeFindInPage(components.store.state.selectedTabId)
                    return
                }
                if (viewModel.showZoomBar.value) {
                    viewModel.closeZoomBar()
                    return
                }
                if (onHandlePageBack()) {
                    return
                }
                val nav = (fragment.activity as? app.harvester.companion.HomeActivity)
                    ?.resolveActivityNavController()
                    ?: runCatching { NavHostFragment.findNavController(fragment) }.getOrNull()
                if (nav != null && nav.currentDestination?.id == R.id.browserFragment) {
                    if (!nav.popBackStack(R.id.homeFragment, false)) {
                        runCatching { nav.navigate(R.id.homeFragment) }
                    }
                    return
                }
                isEnabled = false
                fragment.requireActivity().onBackPressedDispatcher.onBackPressed()
                isEnabled = true
            }
        }
        fragment.requireActivity().onBackPressedDispatcher.addCallback(fragment.viewLifecycleOwner, backCallback)
    }

    fun updateKeepScreenOn(activity: FragmentActivity?, keepOn: Boolean) {
        val window = activity?.window ?: return
        if (keepOn) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    fun updateReaderBrightness(activity: FragmentActivity?, brightness: Float) {
        val window = activity?.window ?: return
        val computed = ReaderModeManager.computeWindowBrightness(brightness)
        val target = if (computed < 0f) {
            WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        } else {
            computed.coerceIn(0.01f, 1.0f)
        }
        val lp = window.attributes
        if (abs(lp.screenBrightness - target) > 0.005f) {
            lp.screenBrightness = target
            window.attributes = lp
        }
    }
}

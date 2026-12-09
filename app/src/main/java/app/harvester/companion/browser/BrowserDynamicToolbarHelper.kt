package app.harvester.companion.browser

import android.content.res.Configuration
import android.view.View
import app.harvester.companion.browser.reader.ReaderModeManager
import mozilla.components.concept.engine.EngineView
import kotlin.math.abs
import kotlin.math.roundToInt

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

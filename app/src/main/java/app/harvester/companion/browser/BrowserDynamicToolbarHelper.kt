package app.harvester.companion.browser

import android.content.res.Configuration
import android.view.View
import app.harvester.companion.browser.reader.ReaderModeManager
import mozilla.components.concept.engine.EngineView
import kotlin.math.roundToInt

/**
 * Synchronizes [EngineView] dynamic toolbar metrics, positive bottom clipping,
 * and GPU-only top translation with the continuous [BrowserViewModel.toolbarHideProgress]
 * and exact measured Compose dock height.
 */
internal object BrowserDynamicToolbarHelper {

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
        val totalBarPx = resolvePersistentToolbarHeightPx(sr, viewModel)

        if (inFullscreen || !isAutoHide) {
            runCatching {
                ev.setDynamicToolbarMaxHeight(0)
                ev.setVerticalClipping(0)
            }
            sr.animate().cancel()
            if (sr.translationY != 0f) {
                sr.translationY = 0f
            }
            return
        }

        // Keep short pages locked visible, otherwise track continuous 0f..1f hide progress 1:1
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
        val visibleFraction = (1f - hideProgress).coerceIn(0f, 1f)
        val visiblePx = if (visibleFraction == 0f) {
            0
        } else {
            (totalBarPx * visibleFraction).roundToInt().coerceIn(0, totalBarPx)
        }

        // GeckoView expects non-negative visible bottom clipping in both top and bottom modes:
        // - Bottom mode: bottom bar covers `visiblePx` at bottom of EngineView.
        // - Top mode: swipeRefresh shifts EngineView down by `+visiblePx`, clipping `visiblePx` at bottom.
        runCatching {
            ev.setDynamicToolbarMaxHeight(totalBarPx)
            ev.setVerticalClipping(visiblePx)
        }

        val targetY = if (!isBottom) totalBarPx * visibleFraction else 0f
        sr.animate().cancel()
        if (sr.translationY != targetY) {
            sr.translationY = targetY
        }
    }
}

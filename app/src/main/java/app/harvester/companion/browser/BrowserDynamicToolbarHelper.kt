package app.harvester.companion.browser

import android.content.res.Configuration
import android.view.View
import app.harvester.companion.browser.reader.ReaderModeManager
import mozilla.components.concept.engine.EngineView
import kotlin.math.roundToInt

/**
 * Synchronizes [EngineView] dynamic toolbar metrics cleanly for both top and bottom bar modes.
 * Bottom clipping is applied exclusively when the toolbar is docked at the bottom so top-bar
 * auto-hide never pushes fixed-bottom website navbars upward or clips bottom sheet content.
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

    /**
     * Resolves settled top inset height when the toolbar is anchored at the top with Auto-Hide ON.
     * Avoids resizing the surface during active mid-scroll drags while ensuring settled states
     * never overlap site headers or push viewport content below the bottom screen edge.
     */
    fun resolveTopAutoHideSettledPadPx(view: View, viewModel: BrowserViewModel): Int {
        if (viewModel.isBarBottom.value || !viewModel.isAutoHideBarEnabled.value) return 0
        if (!viewModel.isPageScrollable.value) return resolvePersistentToolbarHeightPx(view, viewModel)
        val progress = viewModel.toolbarHideProgress.value.coerceIn(0f, 1f)
        return when {
            progress <= 0.1f -> resolvePersistentToolbarHeightPx(view, viewModel)
            progress >= 0.9f -> 0
            else -> resolvePersistentToolbarHeightPx(view, viewModel)
        }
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

        if (sr.translationY != 0f) {
            sr.animate().cancel()
            sr.translationY = 0f
        }

        // GeckoView treats positive verticalClipping strictly as bottom overhang clipping.
        // Only apply bottom dynamic clipping when the address bar itself is at the bottom.
        if (inFullscreen || !isAutoHide || !isBottom) {
            runCatching {
                ev.setDynamicToolbarMaxHeight(0)
                ev.setVerticalClipping(0)
            }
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
        val visibleFraction = (1f - hideProgress).coerceIn(0f, 1f)
        val visiblePx = if (visibleFraction == 0f) {
            0
        } else {
            (totalBarPx * visibleFraction).roundToInt().coerceIn(0, totalBarPx)
        }

        runCatching {
            ev.setDynamicToolbarMaxHeight(totalBarPx)
            ev.setVerticalClipping(visiblePx)
        }
    }
}

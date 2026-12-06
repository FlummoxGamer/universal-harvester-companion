package app.harvester.companion.browser

import android.content.res.Configuration
import android.view.View
import android.view.animation.DecelerateInterpolator
import app.harvester.companion.browser.reader.ReaderModeManager
import mozilla.components.concept.engine.EngineView

/**
 * Applies dynamic toolbar height and vertical clipping directly to [EngineView]
 * (plus GPU-only translation for top-docked auto-hide) so scrolling never resizes
 * the underlying engine SurfaceView or triggers compositor blanking.
 */
internal object BrowserDynamicToolbarHelper {

    private val interpolator = DecelerateInterpolator()

    fun resolveToolbarHeightPx(view: View): Int {
        val density = view.resources.displayMetrics.density
        val isLandscape = view.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        return ((if (isLandscape) 50f else 58f) * density).toInt()
    }

    fun applyDynamicToolbarMetrics(
        engineView: EngineView?,
        swipeRefresh: View?,
        viewModel: BrowserViewModel,
        isHtml5Fullscreen: Boolean,
        animate: Boolean = true,
    ) {
        val ev = engineView ?: return
        val sr = swipeRefresh ?: return
        val density = sr.resources.displayMetrics.density
        val readerState = ReaderModeManager.state.value
        val isReaderFs = readerState.isActive && readerState.prefs.isFullscreen
        val inFullscreen = viewModel.isInPipMode.value ||
            isHtml5Fullscreen ||
            viewModel.isImmersiveFullscreen.value ||
            isReaderFs

        val isAutoHide = viewModel.isAutoHideBarEnabled.value
        val isBottom = viewModel.isBarBottom.value
        val isHidden = viewModel.isToolbarAutoHidden.value && isAutoHide
        val extra = viewModel.chromeExtraDp.value
        val toolbarPx = resolveToolbarHeightPx(sr)
        val totalBarPx = toolbarPx + ((if (isBottom) extra.bottomDp else extra.topDp) * density).toInt()

        if (inFullscreen || !isAutoHide) {
            runCatching {
                ev.setDynamicToolbarMaxHeight(0)
                ev.setVerticalClipping(0)
            }
            applyTopTranslation(sr, targetY = 0f, animate = animate)
            return
        }

        // Dynamic auto-hide mode: keep SurfaceView dimensions invariant and use engine clipping
        val clipPx = when {
            isHidden -> 0
            isBottom -> -totalBarPx
            else -> totalBarPx
        }
        runCatching {
            ev.setDynamicToolbarMaxHeight(totalBarPx)
            ev.setVerticalClipping(clipPx)
        }

        // For top-docked auto-hide, shift container via GPU transform (never resizes SurfaceView)
        val targetTranslationY = if (!isBottom && !isHidden) totalBarPx.toFloat() else 0f
        applyTopTranslation(sr, targetY = targetTranslationY, animate = animate)
    }

    private fun applyTopTranslation(view: View, targetY: Float, animate: Boolean) {
        if (!animate) {
            view.animate().cancel()
            if (view.translationY != targetY) {
                view.translationY = targetY
            }
            return
        }
        if (kotlin.math.abs(view.translationY - targetY) < 0.5f) return
        view.animate()
            .translationY(targetY)
            .setDuration(200L)
            .setInterpolator(interpolator)
            .start()
    }
}

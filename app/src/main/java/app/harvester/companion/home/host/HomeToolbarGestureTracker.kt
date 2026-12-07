package app.harvester.companion.home.host

import android.content.res.Configuration
import android.content.res.Resources
import android.view.MotionEvent
import app.harvester.companion.R
import app.harvester.companion.browser.BrowserViewModel
import app.harvester.companion.browser.reader.ReaderModeManager
import kotlin.math.abs

/**
 * Finger-tracked vertical scroll tracker driving [BrowserViewModel.toolbarHideProgress] 1:1.
 * Locks the toolbar visible on short non-scrollable pages and yields cleanly on horizontal drags.
 */
internal class HomeToolbarGestureTracker(
    private val resources: Resources,
    private val browserViewModel: BrowserViewModel,
) {
    companion object {
        private const val AXIS_LOCK_RATIO = 1.25f
        private const val FLING_VELOCITY_DP_PER_SEC = 420f
    }

    private var startX = 0f
    private var startY = 0f
    private var lastY = 0f
    private var lastEventTimeMs = 0L
    private var velocityPxPerSec = 0f // > 0 means scrolling down (hiding toolbar), < 0 means scrolling up (revealing)
    private var tracking = false
    private var axisLockedVertical = false

    fun onTouchEvent(
        ev: MotionEvent,
        currentDestinationId: Int?,
        isInPipMode: Boolean,
    ) {
        val onBrowser = currentDestinationId == R.id.browserFragment
        val readerActive = ReaderModeManager.state.value.isActive
        if (!onBrowser ||
            !browserViewModel.isAutoHideBarEnabled.value ||
            !browserViewModel.isPageScrollable.value ||
            browserViewModel.isEditing.value ||
            browserViewModel.isImmersiveFullscreen.value ||
            browserViewModel.showFindInPage.value ||
            browserViewModel.showZoomBar.value ||
            readerActive ||
            isInPipMode
        ) {
            resetTracking()
            return
        }

        if (ev.pointerCount > 1) {
            settleIfDragging()
            resetTracking()
            return
        }

        val density = resources.displayMetrics.density
        val isLandscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val measuredBarPx = browserViewModel.measuredToolbarHeightPx.value
        val fallbackBarPx = ((if (isLandscape) 50f else 58f) * density).toInt()
        val effectiveBarPx = (if (measuredBarPx > 0) measuredBarPx else fallbackBarPx).coerceAtLeast(1)
        val toolbarZonePx = effectiveBarPx + (28f * density)
        val screenH = resources.displayMetrics.heightPixels.toFloat()
        val isBottom = browserViewModel.isBarBottom.value

        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val y = ev.rawY
                val inToolbarZone = if (isBottom) y > (screenH - toolbarZonePx) else y < toolbarZonePx
                tracking = !inToolbarZone
                startX = ev.rawX
                startY = y
                lastY = y
                lastEventTimeMs = ev.eventTime
                velocityPxPerSec = 0f
                axisLockedVertical = false
            }

            MotionEvent.ACTION_MOVE -> {
                if (!tracking) return
                val dy = ev.rawY - lastY
                val dtMs = (ev.eventTime - lastEventTimeMs).coerceAtLeast(1L)
                lastY = ev.rawY
                lastEventTimeMs = ev.eventTime

                val totalDx = abs(ev.rawX - startX)
                val totalDy = abs(ev.rawY - startY)
                val touchSlopPx = 8f * density

                if (!axisLockedVertical) {
                    if (totalDx > touchSlopPx && totalDx > totalDy * 1.05f) {
                        resetTracking()
                        return
                    }
                    if (totalDy >= touchSlopPx && totalDy > totalDx * AXIS_LOCK_RATIO) {
                        axisLockedVertical = true
                    } else {
                        return
                    }
                }

                if (abs(dy) < 0.25f) return

                val instantVel = (-dy / dtMs.toFloat()) * 1000f
                velocityPxPerSec = (velocityPxPerSec * 0.4f) + (instantVel * 0.6f)
                val deltaProgress = -dy / effectiveBarPx.toFloat()
                browserViewModel.dragToolbarProgressBy(deltaProgress)
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                settleIfDragging()
                resetTracking()
            }
        }
    }

    private fun settleIfDragging() {
        if (!axisLockedVertical) return
        val density = resources.displayMetrics.density
        val flingThreshold = FLING_VELOCITY_DP_PER_SEC * density
        val progress = browserViewModel.toolbarHideProgress.value
        val shouldHide = when {
            !browserViewModel.isPageScrollable.value -> false
            velocityPxPerSec > flingThreshold -> true
            velocityPxPerSec < -flingThreshold -> false
            else -> progress >= 0.45f
        }
        browserViewModel.finishToolbarDrag(hide = shouldHide)
    }

    private fun resetTracking() {
        tracking = false
        axisLockedVertical = false
        velocityPxPerSec = 0f
    }
}

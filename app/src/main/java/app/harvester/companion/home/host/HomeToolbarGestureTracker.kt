package app.harvester.companion.home.host

import android.content.res.Configuration
import android.content.res.Resources
import android.view.MotionEvent
import app.harvester.companion.R
import app.harvester.companion.browser.BrowserViewModel
import app.harvester.companion.browser.reader.ReaderModeManager
import kotlin.math.abs

/**
 * Lightweight touch coordinator paired with [app.harvester.companion.browser.BrowserScrollCoordinator]:
 * tracks active finger state for crisp rest-snapping and provides fallback tracking only for
 * nested inner-div scrollers where root engine ScrollDelegate stays stationary.
 */
internal class HomeToolbarGestureTracker(
    private val resources: Resources,
    private val browserViewModel: BrowserViewModel,
    private val hasRecentEngineScroll: () -> Boolean = { false },
) {
    companion object {
        private const val AXIS_LOCK_RATIO = 1.25f
        private const val FLING_VELOCITY_DP_PER_SEC = 380f
    }

    private var startX = 0f
    private var startY = 0f
    private var lastY = 0f
    private var lastEventTimeMs = 0L
    private var velocityPxPerSec = 0f
    private var tracking = false
    private var axisLockedVertical = false
    private var fallbackDriven = false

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
            browserViewModel.setUserTouchActive(false)
            resetTracking()
            return
        }

        if (ev.pointerCount > 1) {
            browserViewModel.setUserTouchActive(false)
            settleIfNeeded()
            resetTracking()
            return
        }

        val density = resources.displayMetrics.density
        val isLandscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val measuredBarPx = browserViewModel.measuredToolbarHeightPx.value
        val fallbackBarPx = ((if (isLandscape) 50f else 58f) * density).toInt()
        val effectiveBarPx = (if (measuredBarPx > 0) measuredBarPx else fallbackBarPx).coerceAtLeast(1)
        val visibleRatio = (1f - browserViewModel.toolbarHideProgress.value).coerceIn(0f, 1f)
        val activeBarZonePx = effectiveBarPx * visibleRatio
        val screenH = resources.displayMetrics.heightPixels.toFloat()
        val isBottom = browserViewModel.isBarBottom.value

        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val y = ev.rawY
                val inVisibleBar = activeBarZonePx > 4f &&
                    if (isBottom) y > (screenH - activeBarZonePx) else y < activeBarZonePx
                tracking = !inVisibleBar
                browserViewModel.setUserTouchActive(tracking)
                startX = ev.rawX
                startY = y
                lastY = y
                lastEventTimeMs = ev.eventTime
                velocityPxPerSec = 0f
                axisLockedVertical = false
                fallbackDriven = false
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

                // Defer primary driving to GeckoSession.ScrollDelegate whenever engine scroll is firing
                if (!hasRecentEngineScroll()) {
                    fallbackDriven = true
                    val deltaProgress = -dy / effectiveBarPx.toFloat()
                    browserViewModel.dragToolbarProgressBy(deltaProgress)
                } else {
                    fallbackDriven = false
                }
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                browserViewModel.setUserTouchActive(false)
                settleIfNeeded()
                resetTracking()
            }
        }
    }

    private fun settleIfNeeded() {
        if (!axisLockedVertical) return
        val progress = browserViewModel.toolbarHideProgress.value
        val needsSettle = fallbackDriven || (progress > 0.005f && progress < 0.995f)
        if (!needsSettle) return
        val density = resources.displayMetrics.density
        val flingThreshold = FLING_VELOCITY_DP_PER_SEC * density
        val shouldHide = when {
            !browserViewModel.isPageScrollable.value -> false
            velocityPxPerSec > flingThreshold -> true
            velocityPxPerSec < -flingThreshold -> false
            else -> progress >= 0.42f
        }
        browserViewModel.finishToolbarDrag(hide = shouldHide)
    }

    private fun resetTracking() {
        tracking = false
        axisLockedVertical = false
        fallbackDriven = false
        velocityPxPerSec = 0f
    }
}

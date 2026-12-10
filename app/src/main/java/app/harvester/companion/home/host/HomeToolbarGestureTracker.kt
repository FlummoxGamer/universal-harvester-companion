package app.harvester.companion.home.host

import android.content.res.Configuration
import android.content.res.Resources
import android.view.MotionEvent
import app.harvester.companion.R
import app.harvester.companion.browser.BrowserOverlayTracker
import app.harvester.companion.browser.BrowserViewModel
import app.harvester.companion.browser.reader.ReaderModeManager
import kotlin.math.abs

/**
 * Tracks active finger axis/velocity above the browser viewport so auto-hide toolbar
 * transitions commit strictly on finger lift and never hijack inner HTML sheets or dialogs.
 */
internal class HomeToolbarGestureTracker(
    private val resources: Resources,
    private val browserViewModel: BrowserViewModel,
) {
    companion object {
        private const val AXIS_LOCK_RATIO = 1.25f
    }

    private var startX = 0f
    private var startY = 0f
    private var lastY = 0f
    private var lastEventTimeMs = 0L
    private var velocityPxPerSec = 0f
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
            BrowserOverlayTracker.hasBlockingOverlay.value ||
            readerActive ||
            isInPipMode
        ) {
            browserViewModel.setUserTouchActive(false)
            resetTracking()
            return
        }

        val density = resources.displayMetrics.density
        if (ev.pointerCount > 1) {
            if (tracking) {
                browserViewModel.completeUserTouch(velocityPxPerSec = 0f, density = density)
            } else {
                browserViewModel.setUserTouchActive(false)
            }
            resetTracking()
            return
        }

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
                        browserViewModel.setUserTouchActive(false)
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
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (tracking) {
                    val releaseVel = if (axisLockedVertical) velocityPxPerSec else 0f
                    browserViewModel.completeUserTouch(velocityPxPerSec = releaseVel, density = density)
                } else {
                    browserViewModel.setUserTouchActive(false)
                }
                resetTracking()
            }
        }
    }

    private fun resetTracking() {
        tracking = false
        axisLockedVertical = false
        velocityPxPerSec = 0f
    }
}

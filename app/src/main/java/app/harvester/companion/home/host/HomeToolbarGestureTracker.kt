package app.harvester.companion.home.host

import android.content.res.Resources
import android.view.MotionEvent
import app.harvester.companion.R
import app.harvester.companion.browser.BrowserViewModel
import app.harvester.companion.browser.reader.ReaderModeManager
import kotlin.math.abs

/**
 * Tracks vertical touch gestures on the browser surface to auto-hide or reveal the floating toolbar.
 */
internal class HomeToolbarGestureTracker(
    private val resources: Resources,
    private val browserViewModel: BrowserViewModel,
) {
    private var startX = 0f
    private var lastY = 0f
    private var accumDy = 0f
    private var tracking = false

    fun onTouchEvent(
        ev: MotionEvent,
        currentDestinationId: Int?,
        isInPipMode: Boolean,
    ) {
        val onBrowser = currentDestinationId == R.id.browserFragment
        val readerActive = ReaderModeManager.state.value.isActive
        if (!onBrowser ||
            !browserViewModel.isAutoHideBarEnabled.value ||
            browserViewModel.isEditing.value ||
            browserViewModel.isImmersiveFullscreen.value ||
            browserViewModel.showFindInPage.value ||
            browserViewModel.showZoomBar.value ||
            readerActive ||
            isInPipMode
        ) {
            tracking = false
            return
        }

        val density = resources.displayMetrics.density
        val toolbarZonePx = 74f * density
        val screenH = resources.displayMetrics.heightPixels.toFloat()
        val isBottom = browserViewModel.isBarBottom.value

        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val y = ev.rawY
                val inToolbarZone = if (isBottom) y > (screenH - toolbarZonePx) else y < toolbarZonePx
                tracking = !inToolbarZone
                startX = ev.rawX
                lastY = y
                accumDy = 0f
            }
            MotionEvent.ACTION_MOVE -> {
                if (!tracking) return
                val dy = ev.rawY - lastY
                val dx = abs(ev.rawX - startX)
                lastY = ev.rawY
                accumDy = if ((dy < 0f && accumDy > 0f) || (dy > 0f && accumDy < 0f)) dy else accumDy + dy
                val hideThreshold = 38f * density
                val revealThreshold = 20f * density
                if (abs(accumDy) > dx * 0.9f) {
                    if (accumDy < -hideThreshold) {
                        browserViewModel.setToolbarAutoHidden(true)
                        accumDy = 0f
                    } else if (accumDy > revealThreshold) {
                        browserViewModel.setToolbarAutoHidden(false)
                        accumDy = 0f
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                tracking = false
                accumDy = 0f
            }
        }
    }
}

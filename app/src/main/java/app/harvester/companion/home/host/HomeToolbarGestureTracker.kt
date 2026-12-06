package app.harvester.companion.home.host

import android.content.res.Resources
import android.os.SystemClock
import android.view.MotionEvent
import app.harvester.companion.R
import app.harvester.companion.browser.BrowserViewModel
import app.harvester.companion.browser.reader.ReaderModeManager
import kotlin.math.abs

/**
 * Hysteresis-stabilized vertical scroll tracker for floating toolbar auto-hide.
 * Uses directional deadbands, axis locking, velocity gating, and a transition cooldown
 * so rapid back-and-forth scrolling never causes toolbar open/close jitter.
 */
internal class HomeToolbarGestureTracker(
    private val resources: Resources,
    private val browserViewModel: BrowserViewModel,
) {
    companion object {
        private const val TRANSITION_COOLDOWN_MS = 280L
        private const val AXIS_LOCK_RATIO = 1.35f
    }

    private var startX = 0f
    private var startY = 0f
    private var lastY = 0f
    private var lastEventTimeMs = 0L
    private var accumDy = 0f
    private var reversalAccum = 0f
    private var lockedDirection = 0 // -1 = scroll down (hide), +1 = scroll up (reveal), 0 = none
    private var tracking = false
    private var axisLockedVertical = false
    private var lastTransitionAtMs = 0L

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
            resetTracking()
            return
        }

        // Ignore pinch-zoom or multi-finger gestures
        if (ev.pointerCount > 1) {
            resetTracking()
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
                startY = y
                lastY = y
                lastEventTimeMs = ev.eventTime
                accumDy = 0f
                reversalAccum = 0f
                lockedDirection = 0
                axisLockedVertical = false
            }

            MotionEvent.ACTION_MOVE -> {
                if (!tracking) return
                val now = SystemClock.elapsedRealtime()
                val dy = ev.rawY - lastY
                val dtMs = (ev.eventTime - lastEventTimeMs).coerceAtLeast(1L)
                lastY = ev.rawY
                lastEventTimeMs = ev.eventTime

                if (abs(dy) < 0.5f) return

                val totalDx = abs(ev.rawX - startX)
                val totalDy = abs(ev.rawY - startY)
                val touchSlopPx = 10f * density
                if (!axisLockedVertical) {
                    if (totalDx > touchSlopPx && totalDx > totalDy * 1.1f) {
                        // Horizontal swipe (carousel/tab gesture) — abort auto-hide for this touch
                        resetTracking()
                        return
                    }
                    if (totalDy >= touchSlopPx && totalDy > totalDx * AXIS_LOCK_RATIO) {
                        axisLockedVertical = true
                    } else {
                        return
                    }
                }

                // Enforce post-toggle cooldown to prevent frantic rapid-scroll oscillation
                if ((now - lastTransitionAtMs) < TRANSITION_COOLDOWN_MS) {
                    accumDy = 0f
                    reversalAccum = 0f
                    return
                }

                val stepDir = if (dy < 0f) -1 else 1
                val reversalDeadbandPx = 16f * density
                if (lockedDirection != 0 && stepDir != lockedDirection) {
                    reversalAccum += abs(dy)
                    if (reversalAccum < reversalDeadbandPx) {
                        return
                    }
                    // Confirmed deliberate direction reversal
                    lockedDirection = stepDir
                    accumDy = dy
                    reversalAccum = 0f
                } else {
                    lockedDirection = stepDir
                    reversalAccum = 0f
                    accumDy += dy
                }

                val velocityPxPerSec = (abs(dy) / dtMs.toFloat()) * 1000f
                val isFastFlick = velocityPxPerSec > (950f * density)
                val hideThreshold = (if (isFastFlick) 32f else 52f) * density
                val revealThreshold = (if (isFastFlick) 22f else 34f) * density
                val currentlyHidden = browserViewModel.isToolbarAutoHidden.value

                if (!currentlyHidden && accumDy <= -hideThreshold) {
                    browserViewModel.setToolbarAutoHidden(true)
                    lastTransitionAtMs = now
                    accumDy = 0f
                } else if (currentlyHidden && accumDy >= revealThreshold) {
                    browserViewModel.setToolbarAutoHidden(false)
                    lastTransitionAtMs = now
                    accumDy = 0f
                }
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                resetTracking()
            }
        }
    }

    private fun resetTracking() {
        tracking = false
        axisLockedVertical = false
        accumDy = 0f
        reversalAccum = 0f
        lockedDirection = 0
    }
}

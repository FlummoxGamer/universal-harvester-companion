package app.harvester.companion.browser.viewmodel

import android.animation.ValueAnimator
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.animation.DecelerateInterpolator
import app.harvester.companion.browser.BrowserChromeExtraDp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.abs

/**
 * Coordinates smooth 1:1 dynamic toolbar motion state driven by engine scroll deltas,
 * bottom-of-page reveal transitions, gentle up-scroll reveal, and crisp rest snapping.
 */
internal class BrowserToolbarMotionController(
    private val isAutoHideEnabledProvider: () -> Boolean,
    private val isEditingProvider: () -> Boolean,
    private val isFindOpenProvider: () -> Boolean,
    private val isZoomOpenProvider: () -> Boolean,
) {
    private val _isToolbarAutoHidden = MutableStateFlow(false)
    val isToolbarAutoHidden: StateFlow<Boolean> = _isToolbarAutoHidden.asStateFlow()

    private val _toolbarHideProgress = MutableStateFlow(0f)
    val toolbarHideProgress: StateFlow<Float> = _toolbarHideProgress.asStateFlow()

    private val _measuredToolbarHeightPx = MutableStateFlow(0)
    val measuredToolbarHeightPx: StateFlow<Int> = _measuredToolbarHeightPx.asStateFlow()

    private val _isPageScrollable = MutableStateFlow(true)
    val isPageScrollable: StateFlow<Boolean> = _isPageScrollable.asStateFlow()

    private val _isImmersiveFullscreen = MutableStateFlow(false)
    val isImmersiveFullscreen: StateFlow<Boolean> = _isImmersiveFullscreen.asStateFlow()

    private val _chromeExtraDp = MutableStateFlow(BrowserChromeExtraDp())
    val chromeExtraDp: StateFlow<BrowserChromeExtraDp> = _chromeExtraDp.asStateFlow()

    private var toolbarProgressAnimator: ValueAnimator? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private var settleRunnable: Runnable? = null

    @Volatile
    var isUserTouchActive: Boolean = false
        private set

    @Volatile
    private var lastEngineScrollAtMs: Long = 0L

    fun reportEngineScrollActivity() {
        lastEngineScrollAtMs = SystemClock.elapsedRealtime()
    }

    fun hasRecentEngineScroll(windowMs: Long = 220L): Boolean {
        val ts = lastEngineScrollAtMs
        return ts > 0L && (SystemClock.elapsedRealtime() - ts) < windowMs
    }

    fun setUserTouchActive(active: Boolean) {
        isUserTouchActive = active
        if (!active) {
            scheduleIdleSettle(110L)
        } else {
            cancelScheduledSettle()
        }
    }

    fun updateMeasuredToolbarHeightPx(heightPx: Int) {
        val clamped = heightPx.coerceAtLeast(0)
        if (_measuredToolbarHeightPx.value != clamped) {
            _measuredToolbarHeightPx.value = clamped
        }
    }

    fun setPageScrollable(scrollable: Boolean) {
        _isPageScrollable.value = scrollable
        if (!scrollable && _toolbarHideProgress.value > 0f) {
            snapToolbarProgress(hide = false, animate = true)
        }
    }

    fun canAutoHideNow(): Boolean {
        return isAutoHideEnabledProvider() &&
            _isPageScrollable.value &&
            !isEditingProvider() &&
            !isFindOpenProvider() &&
            !isZoomOpenProvider() &&
            !_isImmersiveFullscreen.value
    }

    fun dragToolbarProgressBy(deltaProgress: Float, scheduleSettle: Boolean = false) {
        if (!canAutoHideNow()) {
            snapToolbarProgress(hide = false, animate = false)
            return
        }
        toolbarProgressAnimator?.cancel()
        toolbarProgressAnimator = null
        val next = (_toolbarHideProgress.value + deltaProgress).coerceIn(0f, 1f)
        val normalized = when {
            next >= 0.996f -> 1f
            next <= 0.004f -> 0f
            else -> next
        }
        if (_toolbarHideProgress.value != normalized) {
            _toolbarHideProgress.value = normalized
        }
        val hiddenNow = normalized >= 0.5f
        if (_isToolbarAutoHidden.value != hiddenNow) {
            _isToolbarAutoHidden.value = hiddenNow
        }
        if (scheduleSettle && normalized > 0f && normalized < 1f) {
            scheduleIdleSettle(150L)
        } else if (normalized == 0f || normalized == 1f) {
            cancelScheduledSettle()
        }
    }

    fun finishToolbarDrag(hide: Boolean) {
        cancelScheduledSettle()
        snapToolbarProgress(hide = hide && _isPageScrollable.value, animate = true)
    }

    fun snapToolbarProgress(hide: Boolean, animate: Boolean = true) {
        cancelScheduledSettle()
        val allowedHide = hide && canAutoHideNow()
        val target = if (allowedHide) 1f else 0f
        if (_isToolbarAutoHidden.value != allowedHide) {
            _isToolbarAutoHidden.value = allowedHide
        }
        val current = _toolbarHideProgress.value
        if (!animate || abs(current - target) < 0.005f) {
            toolbarProgressAnimator?.cancel()
            toolbarProgressAnimator = null
            if (current != target) _toolbarHideProgress.value = target
            return
        }
        toolbarProgressAnimator?.cancel()
        toolbarProgressAnimator = ValueAnimator.ofFloat(current, target).apply {
            duration = (180f * abs(target - current)).toLong().coerceIn(75L, 180L)
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                _toolbarHideProgress.value = (anim.animatedValue as Float).coerceIn(0f, 1f)
            }
            start()
        }
    }

    fun setImmersiveFullscreen(fullscreen: Boolean) {
        val next = fullscreen && !isEditingProvider() && !isFindOpenProvider() && !isZoomOpenProvider()
        if (_isImmersiveFullscreen.value != next) {
            _isImmersiveFullscreen.value = next
            if (next) snapToolbarProgress(hide = false, animate = false)
        }
    }

    fun updateChromeExtraDp(topDp: Int, bottomDp: Int) {
        val next = BrowserChromeExtraDp(topDp = topDp.coerceAtLeast(0), bottomDp = bottomDp.coerceAtLeast(0))
        if (_chromeExtraDp.value != next) _chromeExtraDp.value = next
    }

    fun settleMidTransitionIfIdle() {
        val p = _toolbarHideProgress.value
        if (p > 0.004f && p < 0.996f && !isUserTouchActive && toolbarProgressAnimator?.isRunning != true) {
            snapToolbarProgress(hide = p >= 0.42f, animate = true)
        }
    }

    private fun scheduleIdleSettle(delayMs: Long) {
        cancelScheduledSettle()
        val task = Runnable {
            settleRunnable = null
            settleMidTransitionIfIdle()
        }
        settleRunnable = task
        mainHandler.postDelayed(task, delayMs)
    }

    private fun cancelScheduledSettle() {
        settleRunnable?.let { mainHandler.removeCallbacks(it) }
        settleRunnable = null
    }
}

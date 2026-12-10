package app.harvester.companion.browser

import android.content.res.Resources
import android.os.SystemClock
import app.harvester.companion.browser.viewmodel.BrowserToolbarMotionController
import mozilla.components.browser.engine.gecko.GeckoEngineSession
import mozilla.components.concept.engine.EngineSession
import org.mozilla.geckoview.GeckoSession
import java.lang.reflect.Field
import java.util.WeakHashMap
import kotlin.math.abs

/**
 * Coordinates smooth dynamic toolbar hide/reveal tracking directly from GeckoView's
 * [GeckoSession.ScrollDelegate], committing toolbar transitions cleanly on finger lift
 * so continuous up/down thumb movement never jitters the toolbar and modal sheets stay isolated.
 */
internal class BrowserScrollCoordinator(
    private val resources: Resources,
    private val viewModel: BrowserViewModel,
) : BrowserToolbarMotionController.ScrollTouchListener {

    companion object {
        private const val TOP_LOCK_PX = 4
        private const val MIN_HIDE_DRAG_DP = 18f
        private const val MIN_SHOW_DRAG_DP = 10f
        private const val INERTIAL_SHOW_DP = 22f
        private const val INERTIAL_HIDE_DP = 32f
        private const val FLING_VELOCITY_DP_PER_SEC = 340f
        private const val POST_TOUCH_COOLDOWN_MS = 140L
        private const val ENGINE_SCROLL_RECENT_MS = 220L

        private val geckoSessionField: Field? by lazy {
            runCatching {
                GeckoEngineSession::class.java.getDeclaredField("geckoSession").apply {
                    isAccessible = true
                }
            }.getOrNull()
        }
    }

    private inner class ChainedScrollDelegate(
        val previous: GeckoSession.ScrollDelegate?,
    ) : GeckoSession.ScrollDelegate {
        override fun onScrollChanged(session: GeckoSession, scrollX: Int, scrollY: Int) {
            previous?.onScrollChanged(session, scrollX, scrollY)
            handleEngineScrollChanged(session, scrollY)
        }
    }

    private val attachedDelegates = WeakHashMap<GeckoSession, ChainedScrollDelegate>()
    private var currentSession: GeckoSession? = null
    private var lastScrollY: Int = -1
    private var touchNetDeltaPx = 0f
    private var touchSawEngineScroll = false
    private var inertialDownPx = 0f
    private var inertialUpPx = 0f
    private var lastAtBottom = false
    private var lastTouchEndAtMs = 0L
    private var lastTouchEndDidReveal = false

    @Volatile
    var lastEngineScrollAtMs: Long = 0L
        private set

    fun attachToSession(engineSession: EngineSession?) {
        val geckoSession = unwrapGeckoSession(engineSession)
        if (geckoSession == null) {
            currentSession = null
            resetBaseline()
            return
        }
        if (currentSession !== geckoSession) {
            currentSession = geckoSession
            resetBaseline()
        }
        if (geckoSession.scrollDelegate !is ChainedScrollDelegate) {
            val previous = geckoSession.scrollDelegate
            val wrapped = ChainedScrollDelegate(previous)
            attachedDelegates[geckoSession] = wrapped
            geckoSession.scrollDelegate = wrapped
        }
    }

    fun resetBaseline() {
        lastScrollY = -1
        touchNetDeltaPx = 0f
        touchSawEngineScroll = false
        inertialDownPx = 0f
        inertialUpPx = 0f
        lastAtBottom = false
    }

    override fun onTouchStarted() {
        touchNetDeltaPx = 0f
        touchSawEngineScroll = false
        inertialDownPx = 0f
        inertialUpPx = 0f
    }

    override fun onTouchEnded(velocityPxPerSec: Float, density: Float) {
        val scrolled = touchSawEngineScroll
        val netDelta = touchNetDeltaPx
        touchSawEngineScroll = false
        touchNetDeltaPx = 0f
        inertialDownPx = 0f
        inertialUpPx = 0f
        lastTouchEndAtMs = SystemClock.elapsedRealtime()
        lastTouchEndDidReveal = false

        if (!canProcessAutoHide() || !scrolled) {
            return
        }

        if (lastScrollY in 0..TOP_LOCK_PX || !viewModel.isPageScrollable.value) {
            if (viewModel.toolbarHideProgress.value > 0f) {
                viewModel.snapToolbarProgress(hide = false, animate = true)
                lastTouchEndDidReveal = true
            }
            return
        }

        val flingThreshold = FLING_VELOCITY_DP_PER_SEC * density
        val minHidePx = MIN_HIDE_DRAG_DP * density
        val minShowPx = MIN_SHOW_DRAG_DP * density

        val hideNow = viewModel.toolbarHideProgress.value >= 0.5f
        when {
            velocityPxPerSec > flingThreshold || (!hideNow && netDelta >= minHidePx) -> {
                viewModel.snapToolbarProgress(hide = true, animate = true)
            }
            velocityPxPerSec < -flingThreshold || (hideNow && netDelta <= -minShowPx) -> {
                viewModel.snapToolbarProgress(hide = false, animate = true)
                lastTouchEndDidReveal = true
            }
        }
    }

    fun onPageScrollMetrics(scrollable: Boolean, atBottom: Boolean, atTop: Boolean) {
        if (BrowserOverlayTracker.hasBlockingOverlay.value) {
            return
        }
        viewModel.setPageScrollable(scrollable)
        if (!scrollable) {
            lastAtBottom = false
            return
        }
        if (viewModel.isUserTouchActive()) {
            lastAtBottom = atBottom
            return
        }
        val progress = viewModel.toolbarHideProgress.value
        if (atTop && progress > 0f) {
            viewModel.snapToolbarProgress(hide = false, animate = true)
        } else if (atBottom && !lastAtBottom && progress > 0f) {
            viewModel.snapToolbarProgress(hide = false, animate = true)
        }
        lastAtBottom = atBottom
    }

    fun hasRecentEngineScroll(): Boolean {
        return (SystemClock.elapsedRealtime() - lastEngineScrollAtMs) < ENGINE_SCROLL_RECENT_MS
    }

    private fun canProcessAutoHide(): Boolean {
        return viewModel.isAutoHideBarEnabled.value &&
            !viewModel.isEditing.value &&
            !viewModel.showFindInPage.value &&
            !viewModel.showZoomBar.value &&
            !viewModel.isImmersiveFullscreen.value &&
            !BrowserOverlayTracker.hasBlockingOverlay.value
    }

    private fun handleEngineScrollChanged(session: GeckoSession, scrollY: Int) {
        if (session !== currentSession) return
        val y = scrollY.coerceAtLeast(0)
        val prev = lastScrollY
        lastScrollY = y
        lastEngineScrollAtMs = SystemClock.elapsedRealtime()
        viewModel.reportEngineScrollActivity()

        if (prev < 0) return
        if (!canProcessAutoHide()) {
            touchNetDeltaPx = 0f
            inertialDownPx = 0f
            inertialUpPx = 0f
            return
        }

        val viewportH = resources.displayMetrics.heightPixels.coerceAtLeast(480)
        val dy = y - prev
        if (abs(dy) > (viewportH * 0.72f).toInt()) {
            touchNetDeltaPx = 0f
            inertialDownPx = 0f
            inertialUpPx = 0f
            if (y <= TOP_LOCK_PX && !viewModel.isUserTouchActive()) {
                viewModel.snapToolbarProgress(hide = false, animate = true)
            }
            return
        }

        if (!viewModel.isPageScrollable.value && dy > 0) {
            viewModel.setPageScrollable(true)
        }

        if (viewModel.isUserTouchActive()) {
            touchSawEngineScroll = true
            touchNetDeltaPx += dy.toFloat()
            return
        }

        if (y <= TOP_LOCK_PX) {
            inertialDownPx = 0f
            inertialUpPx = 0f
            if (viewModel.toolbarHideProgress.value > 0f) {
                viewModel.snapToolbarProgress(hide = false, animate = true)
            }
            return
        }

        val density = resources.displayMetrics.density
        val hideNow = viewModel.toolbarHideProgress.value >= 0.5f
        val sinceTouchEnd = SystemClock.elapsedRealtime() - lastTouchEndAtMs
        if (sinceTouchEnd < POST_TOUCH_COOLDOWN_MS && lastTouchEndDidReveal && dy > 0) {
            return
        }

        if (dy > 0) {
            inertialUpPx = 0f
            inertialDownPx += dy.toFloat()
            if (!hideNow && inertialDownPx >= INERTIAL_HIDE_DP * density) {
                inertialDownPx = 0f
                viewModel.snapToolbarProgress(hide = true, animate = true)
            }
        } else if (dy < 0) {
            inertialDownPx = 0f
            inertialUpPx += (-dy).toFloat()
            if (hideNow && inertialUpPx >= INERTIAL_SHOW_DP * density) {
                inertialUpPx = 0f
                viewModel.snapToolbarProgress(hide = false, animate = true)
            }
        }
    }

    private fun unwrapGeckoSession(engineSession: EngineSession?): GeckoSession? {
        val wrapper = engineSession as? GeckoEngineSession ?: return null
        return runCatching { geckoSessionField?.get(wrapper) as? GeckoSession }.getOrNull()
    }
}

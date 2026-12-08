package app.harvester.companion.browser

import android.content.res.Configuration
import android.content.res.Resources
import android.os.SystemClock
import mozilla.components.browser.engine.gecko.GeckoEngineSession
import mozilla.components.concept.engine.EngineSession
import org.mozilla.geckoview.GeckoSession
import java.lang.reflect.Field
import java.util.WeakHashMap
import kotlin.math.abs

/**
 * Coordinates 1:1 dynamic toolbar hide/reveal tracking directly from GeckoView's
 * [GeckoSession.ScrollDelegate], supporting gentle up-scroll reveal, page-bottom reveal,
 * and automatic reset on navigation or tab changes without breaking existing delegates.
 */
internal class BrowserScrollCoordinator(
    private val resources: Resources,
    private val viewModel: BrowserViewModel,
) {
    companion object {
        private const val DOWN_SLOP_DP = 5f
        private const val GENTLE_UP_SLOP_DP = 10f
        private const val GENTLE_UP_SNAP_DP = 24f
        private const val TOP_LOCK_PX = 4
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
    private var downAccumPx = 0f
    private var upAccumPx = 0f
    private var lastAtBottom = false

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
        downAccumPx = 0f
        upAccumPx = 0f
        lastAtBottom = false
    }

    fun onPageScrollMetrics(scrollable: Boolean, atBottom: Boolean, atTop: Boolean) {
        viewModel.setPageScrollable(scrollable)
        if (!scrollable) {
            lastAtBottom = false
            return
        }
        val progress = viewModel.toolbarHideProgress.value
        if (atTop && progress > 0f) {
            viewModel.snapToolbarProgress(hide = false, animate = true)
        } else if (atBottom && !lastAtBottom && progress > 0f) {
            // Reveal cleanly on reaching page bottom so footer controls and navbars remain accessible
            viewModel.snapToolbarProgress(hide = false, animate = true)
        }
        lastAtBottom = atBottom
    }

    fun hasRecentEngineScroll(): Boolean {
        return (SystemClock.elapsedRealtime() - lastEngineScrollAtMs) < ENGINE_SCROLL_RECENT_MS
    }

    private fun handleEngineScrollChanged(session: GeckoSession, scrollY: Int) {
        if (session !== currentSession) return
        val y = scrollY.coerceAtLeast(0)
        val prev = lastScrollY
        lastScrollY = y
        lastEngineScrollAtMs = SystemClock.elapsedRealtime()
        viewModel.reportEngineScrollActivity()

        if (prev < 0) return
        if (!viewModel.isAutoHideBarEnabled.value ||
            viewModel.isEditing.value ||
            viewModel.showFindInPage.value ||
            viewModel.showZoomBar.value ||
            viewModel.isImmersiveFullscreen.value
        ) {
            downAccumPx = 0f
            upAccumPx = 0f
            return
        }

        val viewportH = resources.displayMetrics.heightPixels.coerceAtLeast(480)
        val dy = y - prev
        // Ignore large programmatic anchor/restoration jumps that shouldn't snap Chrome unexpectedly
        if (abs(dy) > (viewportH * 0.72f).toInt()) {
            downAccumPx = 0f
            upAccumPx = 0f
            if (y <= TOP_LOCK_PX) {
                viewModel.snapToolbarProgress(hide = false, animate = true)
            }
            return
        }

        if (!viewModel.isPageScrollable.value && dy > 0) {
            viewModel.setPageScrollable(true)
        }

        if (y <= TOP_LOCK_PX) {
            downAccumPx = 0f
            upAccumPx = 0f
            if (viewModel.toolbarHideProgress.value > 0f) {
                viewModel.snapToolbarProgress(hide = false, animate = true)
            }
            return
        }

        val density = resources.displayMetrics.density
        val effectiveBarPx = resolveEffectiveBarPx(density)
        val downSlop = DOWN_SLOP_DP * density
        val upSlop = GENTLE_UP_SLOP_DP * density
        val gentleSnap = GENTLE_UP_SNAP_DP * density

        if (dy > 0) {
            upAccumPx = 0f
            downAccumPx += dy.toFloat()
            if (downAccumPx >= downSlop && viewModel.toolbarHideProgress.value < 1f) {
                val effectiveDelta = if (downAccumPx - dy < downSlop) {
                    (downAccumPx - downSlop).coerceAtLeast(0f)
                } else {
                    dy.toFloat()
                }
                if (effectiveDelta > 0f) {
                    viewModel.dragToolbarProgressBy(
                        deltaProgress = effectiveDelta / effectiveBarPx.toFloat(),
                        scheduleSettle = true,
                    )
                }
            }
        } else if (dy < 0) {
            downAccumPx = 0f
            upAccumPx += (-dy).toFloat()
            val progress = viewModel.toolbarHideProgress.value
            if (progress > 0f && upAccumPx >= upSlop) {
                if (upAccumPx >= gentleSnap && !viewModel.isUserTouchActive()) {
                    // Gentle upward scroll reveal without forcing the user to drag the full bar height
                    viewModel.snapToolbarProgress(hide = false, animate = true)
                } else {
                    val effectiveUp = if (upAccumPx - (-dy) < upSlop) {
                        (upAccumPx - upSlop).coerceAtLeast(0f)
                    } else {
                        (-dy).toFloat()
                    }
                    if (effectiveUp > 0f) {
                        viewModel.dragToolbarProgressBy(
                            deltaProgress = -effectiveUp / (effectiveBarPx * 0.85f),
                            scheduleSettle = true,
                        )
                    }
                }
            }
        }
    }

    private fun resolveEffectiveBarPx(density: Float): Int {
        val measured = viewModel.measuredToolbarHeightPx.value
        if (measured > 0) return measured.coerceAtLeast(1)
        val isLandscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val fallbackDp = if (isLandscape) 50f else 58f
        return (fallbackDp * density).toInt().coerceAtLeast(1)
    }

    private fun unwrapGeckoSession(engineSession: EngineSession?): GeckoSession? {
        val wrapper = engineSession as? GeckoEngineSession ?: return null
        return runCatching { geckoSessionField?.get(wrapper) as? GeckoSession }.getOrNull()
    }
}

package app.harvester.companion.browser

import android.graphics.Bitmap
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.ImageView
import app.harvester.companion.browser.tabs.TabPreviewCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import mozilla.components.concept.engine.EngineSession
import mozilla.components.concept.engine.EngineView
import org.mozilla.geckoview.GeckoSession

/**
 * Eliminates white/black surface flashes during tab switches, overlay dismissals, and
 * background-to-foreground resumes by holding a frozen cached tab snapshot over the
 * GeckoView surface until the live compositor paints a fresh frame, then crossfading cleanly.
 */
internal class BrowserSnapshotTransitionController(
    private val scope: CoroutineScope,
    private val compositorHelper: BrowserGeckoCompositorHelper,
) {
    companion object {
        private const val FAILSAFE_TIMEOUT_MS = 280L
        private const val POST_RENDER_SETTLE_MS = 48L
        private const val FADE_DURATION_MS = 105L
    }

    private var failsafeJob: Job? = null
    private var settleRunnable: Runnable? = null
    private var settleHostView: View? = null
    private var activeOverlay: ImageView? = null
    private var activeCompositorController: Any? = null
    private var activeDrawCallback: Runnable? = null
    private var transitionGeneration: Long = 0L

    /**
     * Freezes [overlay] with the cached bitmap for [tabId] (or last active non-private tab
     * bitmap when [fallbackToLastActive] is enabled). Returns true if a snapshot was displayed.
     */
    fun holdSnapshot(
        overlay: ImageView?,
        tabId: String?,
        isPrivate: Boolean = false,
        fallbackToLastActive: Boolean = false,
    ): Boolean {
        if (overlay == null) return false
        val bitmap = resolveSnapshotBitmap(tabId, isPrivate, fallbackToLastActive)
        if (bitmap == null || bitmap.isRecycled) {
            return false
        }

        detachPendingCallbacks()
        transitionGeneration += 1L
        val gen = transitionGeneration
        activeOverlay = overlay

        overlay.animate().cancel()
        overlay.scaleType = ImageView.ScaleType.CENTER_CROP
        overlay.setImageBitmap(bitmap)
        overlay.alpha = 1f
        if (overlay.visibility != View.VISIBLE) {
            overlay.visibility = View.VISIBLE
        }

        // Hard failsafe ensures the frozen overlay can never get stuck on screen.
        failsafeJob = scope.launch(Dispatchers.Main) {
            delay(FAILSAFE_TIMEOUT_MS)
            fadeOut(overlay, gen)
        }
        return true
    }

    /**
     * Releases the held snapshot after the compositor reports a live frame draw or after
     * two animation ticks + settle window following render dispatch, whichever arrives first.
     */
    fun releaseAfterFirstPaint(
        overlay: ImageView?,
        engineView: EngineView?,
        engineSession: EngineSession?,
    ) {
        if (overlay == null || overlay.visibility != View.VISIBLE) return
        val gen = transitionGeneration
        val hostView = engineView?.asView() ?: overlay

        detachDrawCallback()
        attachOneShotCompositorDrawCallback(
            geckoSession = compositorHelper.unwrapGeckoSession(engineSession),
            overlay = overlay,
            hostView = hostView,
            expectedGen = gen,
        )

        clearSettleRunnable()
        settleHostView = hostView
        val secondTick = Runnable {
            settleRunnable = null
            fadeOut(overlay, gen)
        }
        val firstTick = Runnable {
            if (gen != transitionGeneration) return@Runnable
            settleRunnable = secondTick
            hostView.postDelayed(secondTick, POST_RENDER_SETTLE_MS)
        }
        settleRunnable = firstTick
        hostView.postOnAnimation(firstTick)
    }

    fun clearImmediately(overlay: ImageView? = activeOverlay) {
        transitionGeneration += 1L
        detachPendingCallbacks()
        if (overlay != null) {
            overlay.animate().cancel()
            overlay.visibility = View.GONE
            overlay.setImageDrawable(null)
            overlay.alpha = 1f
        }
        if (overlay === activeOverlay) {
            activeOverlay = null
        }
    }

    fun cancel() {
        transitionGeneration += 1L
        detachPendingCallbacks()
        activeOverlay?.animate()?.cancel()
        activeOverlay = null
    }

    private fun resolveSnapshotBitmap(
        tabId: String?,
        isPrivate: Boolean,
        fallbackToLastActive: Boolean,
    ): Bitmap? {
        if (!tabId.isNullOrBlank()) {
            val direct = TabPreviewCache.get(tabId)
            if (direct != null && !direct.isRecycled) return direct
        }
        if (!isPrivate && fallbackToLastActive) {
            val fallback = TabPreviewCache.getLastActiveBitmap()
            if (fallback != null && !fallback.isRecycled) return fallback
        }
        return null
    }

    private fun attachOneShotCompositorDrawCallback(
        geckoSession: GeckoSession?,
        overlay: ImageView,
        hostView: View,
        expectedGen: Long,
    ) {
        if (geckoSession == null) return
        try {
            val cc = geckoSession.compositorController
            val addMethod = cc.javaClass.methods.firstOrNull {
                it.name == "addDrawCallback" &&
                    it.parameterTypes.size == 1 &&
                    it.parameterTypes[0] == Runnable::class.java
            } ?: return

            lateinit var drawRunnable: Runnable
            drawRunnable = Runnable {
                hostView.post {
                    detachDrawCallback()
                    fadeOut(overlay, expectedGen)
                }
            }
            activeCompositorController = cc
            activeDrawCallback = drawRunnable
            addMethod.invoke(cc, drawRunnable)
        } catch (_: Throwable) {
            activeCompositorController = null
            activeDrawCallback = null
        }
    }

    private fun fadeOut(overlay: ImageView, expectedGen: Long) {
        if (expectedGen != transitionGeneration) return
        transitionGeneration += 1L
        detachPendingCallbacks()

        if (overlay.visibility != View.VISIBLE) {
            overlay.setImageDrawable(null)
            overlay.alpha = 1f
            return
        }

        overlay.animate().cancel()
        overlay.animate()
            .alpha(0f)
            .setDuration(FADE_DURATION_MS)
            .setInterpolator(DecelerateInterpolator())
            .withEndAction {
                if (overlay.alpha <= 0.05f) {
                    overlay.visibility = View.GONE
                    overlay.setImageDrawable(null)
                    overlay.alpha = 1f
                }
            }
            .start()
    }

    private fun detachPendingCallbacks() {
        failsafeJob?.cancel()
        failsafeJob = null
        clearSettleRunnable()
        detachDrawCallback()
    }

    private fun clearSettleRunnable() {
        val r = settleRunnable
        val host = settleHostView
        if (r != null && host != null) {
            host.removeCallbacks(r)
        }
        settleRunnable = null
        settleHostView = null
    }

    private fun detachDrawCallback() {
        val cc = activeCompositorController
        val cb = activeDrawCallback
        activeCompositorController = null
        activeDrawCallback = null
        if (cc != null && cb != null) {
            try {
                val removeMethod = cc.javaClass.methods.firstOrNull {
                    it.name == "removeDrawCallback" &&
                        it.parameterTypes.size == 1 &&
                        it.parameterTypes[0] == Runnable::class.java
                }
                removeMethod?.invoke(cc, cb)
            } catch (_: Throwable) {}
        }
    }
}

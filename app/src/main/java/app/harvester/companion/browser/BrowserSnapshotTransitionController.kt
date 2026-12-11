package app.harvester.companion.browser

import android.graphics.Bitmap
import android.graphics.Matrix
import android.view.View
import android.widget.ImageView
import app.harvester.companion.ThemePrefs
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
 * Eliminates white/black surface flashes and aspect-ratio shape morphing ("dimorph") during
 * tab switches, overlay dismissals, and background-to-foreground resumes by holding a
 * pixel-aligned top-width-matched snapshot over GeckoView until WebRender paints Frame 1,
 * then releasing cleanly with zero zoom/crop distortion.
 */
internal class BrowserSnapshotTransitionController(
    private val scope: CoroutineScope,
    private val compositorHelper: BrowserGeckoCompositorHelper,
) {
    companion object {
        private const val FAILSAFE_TIMEOUT_MS = 320L
        private const val POST_RENDER_SETTLE_MS = 32L
    }

    private var failsafeJob: Job? = null
    private var settleRunnable: Runnable? = null
    private var settleHostView: View? = null
    private var activeOverlay: ImageView? = null
    private var activeLayoutListener: View.OnLayoutChangeListener? = null
    private var activeCompositorController: Any? = null
    private var activeDrawCallback: Runnable? = null
    private var transitionGeneration: Long = 0L

    /**
     * Freezes [overlay] with a top-aligned, width-matched cached bitmap for [tabId] so
     * thumbnail aspect-ratio differences never zoom or warp the page shape.
     */
    fun holdSnapshot(
        overlay: ImageView?,
        tabId: String?,
        isPrivate: Boolean = false,
        fallbackToLastActive: Boolean = false,
    ): Boolean {
        if (overlay == null) return false
        val bitmap = resolveSnapshotBitmap(tabId, isPrivate, fallbackToLastActive)
        if (bitmap == null || bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) {
            return false
        }

        detachPendingCallbacks()
        transitionGeneration += 1L
        val gen = transitionGeneration
        activeOverlay = overlay

        overlay.animate().cancel()
        overlay.setBackgroundColor(ThemePrefs.resolveBackgroundColorInt(overlay.context))
        overlay.scaleType = ImageView.ScaleType.MATRIX
        overlay.setImageBitmap(bitmap)
        applyTopWidthAlignedMatrix(overlay, bitmap)
        overlay.alpha = 1f
        if (overlay.visibility != View.VISIBLE) {
            overlay.visibility = View.VISIBLE
        }

        if (overlay.width <= 0) {
            val listener = View.OnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
                if (v.width > 0 && !bitmap.isRecycled) {
                    applyTopWidthAlignedMatrix(overlay, bitmap)
                    detachLayoutListener()
                }
            }
            activeLayoutListener = listener
            overlay.addOnLayoutChangeListener(listener)
        }

        // Hard failsafe ensures the frozen overlay can never get stuck on screen.
        failsafeJob = scope.launch(Dispatchers.Main) {
            delay(FAILSAFE_TIMEOUT_MS)
            releaseNow(overlay, gen)
        }
        return true
    }

    /**
     * Releases the held snapshot cleanly once the compositor reports a live frame draw or
     * after two animation ticks + settle window following render dispatch, whichever arrives first.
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
            releaseNow(overlay, gen)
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

    private fun applyTopWidthAlignedMatrix(overlay: ImageView, bitmap: Bitmap) {
        val viewW = overlay.width
        val bmpW = bitmap.width
        if (viewW <= 0 || bmpW <= 0) return
        val scale = viewW.toFloat() / bmpW.toFloat()
        val matrix = Matrix().apply {
            setScale(scale, scale)
        }
        overlay.imageMatrix = matrix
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
                    releaseNow(overlay, expectedGen)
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

    private fun releaseNow(overlay: ImageView, expectedGen: Long) {
        if (expectedGen != transitionGeneration) return
        transitionGeneration += 1L
        detachPendingCallbacks()
        overlay.animate().cancel()
        overlay.visibility = View.GONE
        overlay.setImageDrawable(null)
        overlay.alpha = 1f
    }

    private fun detachPendingCallbacks() {
        failsafeJob?.cancel()
        failsafeJob = null
        clearSettleRunnable()
        detachDrawCallback()
        detachLayoutListener()
    }

    private fun detachLayoutListener() {
        val listener = activeLayoutListener
        val overlay = activeOverlay
        if (listener != null && overlay != null) {
            overlay.removeOnLayoutChangeListener(listener)
        }
        activeLayoutListener = null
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

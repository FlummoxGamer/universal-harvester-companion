package app.harvester.companion.browser

import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import mozilla.components.concept.engine.EngineSession
import mozilla.components.concept.engine.EngineView

/**
 * Monitors the internal [SurfaceView] backing [EngineView], defers compositor rendering
 * until [SurfaceHolder] owns a valid surface, and hides [EngineView] when overlays like
 * Search or Home cover the viewport so hardware surfaces never bleed solid white frames.
 */
internal class BrowserSurfaceLifecycleHelper(
    private val engineView: EngineView,
) {
    private val surfaceView: SurfaceView? = findSurfaceView(engineView.asView())
    private var surfaceReady: Boolean = surfaceView?.holder?.surface?.isValid == true
    private var pendingReadyAction: (() -> Unit)? = null
    private var fallbackPostRunnable: Runnable? = null

    private val surfaceCallback = object : SurfaceHolder.Callback {
        override fun surfaceCreated(holder: SurfaceHolder) {
            surfaceReady = holder.surface?.isValid == true
            if (surfaceReady) flushPendingAction()
        }

        override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
            surfaceReady = width > 0 && height > 0 && holder.surface?.isValid == true
            if (surfaceReady) flushPendingAction()
        }

        override fun surfaceDestroyed(holder: SurfaceHolder) {
            surfaceReady = false
            cancelPendingAction()
        }
    }

    init {
        surfaceView?.holder?.addCallback(surfaceCallback)
    }

    fun isSurfaceReady(): Boolean {
        val sv = surfaceView ?: return engineView.asView().isAttachedToWindow
        val valid = sv.holder?.surface?.isValid == true
        surfaceReady = valid
        return valid
    }

    fun runWhenSurfaceReady(action: () -> Unit) {
        val view = engineView.asView()
        if (view.visibility != View.VISIBLE) {
            view.visibility = View.VISIBLE
        }
        surfaceView?.let { sv ->
            if (sv.visibility != View.VISIBLE) {
                sv.visibility = View.VISIBLE
            }
        }
        if (isSurfaceReady()) {
            cancelPendingAction()
            action()
            return
        }
        pendingReadyAction = action
        fallbackPostRunnable?.let { view.removeCallbacks(it) }
        val fallback = Runnable {
            fallbackPostRunnable = null
            if (isSurfaceReady()) {
                flushPendingAction()
            }
        }
        fallbackPostRunnable = fallback
        view.postDelayed(fallback, 280L)
    }

    fun setEngineViewportVisible(
        visible: Boolean,
        compositor: BrowserGeckoCompositorHelper?,
        engineSession: EngineSession?,
    ) {
        val evView = engineView.asView()
        if (!visible) {
            cancelPendingAction()
            compositor?.clearCover(engineView)
            compositor?.setSessionActive(engineSession, false)
            if (evView.visibility != View.GONE) {
                evView.visibility = View.GONE
            }
            surfaceView?.let { sv ->
                if (sv.visibility != View.GONE) sv.visibility = View.GONE
            }
        } else {
            if (evView.visibility != View.VISIBLE) {
                evView.visibility = View.VISIBLE
            }
            surfaceView?.let { sv ->
                if (sv.visibility != View.VISIBLE) sv.visibility = View.VISIBLE
            }
        }
    }

    fun detach() {
        cancelPendingAction()
        runCatching { surfaceView?.holder?.removeCallback(surfaceCallback) }
    }

    private fun flushPendingAction() {
        val action = pendingReadyAction ?: return
        pendingReadyAction = null
        fallbackPostRunnable?.let { engineView.asView().removeCallbacks(it) }
        fallbackPostRunnable = null
        action()
    }

    private fun cancelPendingAction() {
        pendingReadyAction = null
        fallbackPostRunnable?.let { engineView.asView().removeCallbacks(it) }
        fallbackPostRunnable = null
    }

    private fun findSurfaceView(root: View?): SurfaceView? {
        if (root == null) return null
        if (root is SurfaceView) return root
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                findSurfaceView(root.getChildAt(i))?.let { return it }
            }
        }
        return null
    }
}

package app.harvester.companion.browser

import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import mozilla.components.concept.engine.EngineSession
import mozilla.components.concept.engine.EngineView

/**
 * Monitors the internal [SurfaceView] backing [EngineView], defers compositor rendering
 * until [SurfaceHolder] owns a valid surface, and toggles viewport visibility using
 * [View.INVISIBLE] rather than [View.GONE] so layout geometry stays intact across overlays.
 */
internal class BrowserSurfaceLifecycleHelper(
    private val engineView: EngineView,
) {
    private var trackedSurfaceView: SurfaceView? = findSurfaceView(engineView.asView())
    private var surfaceReady: Boolean = trackedSurfaceView?.holder?.surface?.isValid == true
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
        }
    }

    init {
        trackedSurfaceView?.holder?.addCallback(surfaceCallback)
    }

    private fun resolveSurfaceView(): SurfaceView? {
        val current = findSurfaceView(engineView.asView())
        if (current !== trackedSurfaceView) {
            runCatching { trackedSurfaceView?.holder?.removeCallback(surfaceCallback) }
            trackedSurfaceView = current
            current?.holder?.addCallback(surfaceCallback)
        }
        return current
    }

    fun isSurfaceReady(): Boolean {
        val evView = engineView.asView()
        if (evView.visibility != View.VISIBLE) return false
        val sv = resolveSurfaceView() ?: return evView.isAttachedToWindow && evView.width > 0 && evView.height > 0
        val valid = sv.visibility == View.VISIBLE && sv.holder?.surface?.isValid == true
        surfaceReady = valid
        return valid
    }

    fun runWhenSurfaceReady(action: () -> Unit) {
        val view = engineView.asView()
        if (view.visibility != View.VISIBLE) {
            view.visibility = View.VISIBLE
        }
        resolveSurfaceView()?.let { sv ->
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
        view.requestLayout()
        scheduleSurfaceCheck(attempt = 0)
    }

    private fun scheduleSurfaceCheck(attempt: Int) {
        val view = engineView.asView()
        fallbackPostRunnable?.let { view.removeCallbacks(it) }
        val delayMs = if (attempt == 0) 60L else 220L
        val check = Runnable {
            fallbackPostRunnable = null
            if (isSurfaceReady()) {
                flushPendingAction()
            } else if (attempt == 0 && pendingReadyAction != null) {
                scheduleSurfaceCheck(attempt = 1)
            } else if (pendingReadyAction != null && view.isAttachedToWindow && view.visibility == View.VISIBLE) {
                // Ensure the render action still executes if GeckoView uses a non-SurfaceView backing child.
                flushPendingAction()
            }
        }
        fallbackPostRunnable = check
        view.postDelayed(check, delayMs)
    }

    fun setEngineViewportVisible(
        visible: Boolean,
        compositor: BrowserGeckoCompositorHelper?,
        engineSession: EngineSession?,
    ) {
        val evView = engineView.asView()
        val sv = resolveSurfaceView()
        if (!visible) {
            cancelPendingAction()
            compositor?.clearCover(engineView)
            compositor?.setSessionActive(engineSession, false)
            if (evView.visibility != View.INVISIBLE) {
                evView.visibility = View.INVISIBLE
            }
            if (sv != null && sv.visibility != View.INVISIBLE) {
                sv.visibility = View.INVISIBLE
            }
        } else {
            if (evView.visibility != View.VISIBLE) {
                evView.visibility = View.VISIBLE
            }
            if (sv != null && sv.visibility != View.VISIBLE) {
                sv.visibility = View.VISIBLE
            }
        }
    }

    fun detach() {
        cancelPendingAction()
        runCatching { trackedSurfaceView?.holder?.removeCallback(surfaceCallback) }
        trackedSurfaceView = null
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

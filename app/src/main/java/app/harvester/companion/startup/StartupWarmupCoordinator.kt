package app.harvester.companion.startup

import android.view.Choreographer
import app.harvester.companion.HomeActivity
import app.harvester.companion.UHApp

/**
 * Coordinates two-stage visual-completeness startup: Frame 1 paints the splash cleanly,
 * then NavHost mounts, and finally engine/store/subsystems warm off the UI critical path.
 */
class StartupWarmupCoordinator(
    private val activity: HomeActivity,
    private val onFirstFramePainted: () -> Unit,
    private val onCoreReady: () -> Unit,
) {
    private var started = false
    private var coreQueued = false
    private var readyNotified = false

    fun scheduleWarmupAfterFirstDraw() {
        if (started || activity.isFinishing || activity.isDestroyed) return
        started = true
        val app = activity.application as? UHApp ?: return

        app.preloadStartupCachesAsync()

        if (app.isCoreInitialized()) {
            onFirstFramePainted()
            notifyReadyOnce()
            app.visualCompletenessQueue.markVisuallyComplete()
            scheduleDeferredSubsystems(app)
            return
        }

        enqueueCoreWarmup(app)

        Choreographer.getInstance().postFrameCallback {
            if (activity.isFinishing || activity.isDestroyed) return@postFrameCallback
            val decor = activity.window?.decorView
            if (decor != null) {
                decor.post {
                    if (!activity.isFinishing && !activity.isDestroyed) {
                        onFirstFramePainted()
                    }
                }
            } else {
                onFirstFramePainted()
            }
        }
    }

    /** Signals that the Home surface is attached so queued engine and subsystem tasks can run. */
    fun markHomeVisuallyReady() {
        if (activity.isFinishing || activity.isDestroyed) return
        val app = activity.application as? UHApp ?: return
        enqueueCoreWarmup(app)
        app.visualCompletenessQueue.markVisuallyComplete()
    }

    fun warmImmediatelyIfNeeded() {
        if (activity.isFinishing || activity.isDestroyed) return
        val app = activity.application as? UHApp ?: return
        onFirstFramePainted()
        app.preloadStartupCachesAsync()
        app.ensureCoreInitialized(startedActivityCount = 1)
        app.visualCompletenessQueue.markVisuallyComplete()
        app.runDeferredPostStartupInit()
        notifyReadyOnce()
    }

    private fun enqueueCoreWarmup(app: UHApp) {
        if (coreQueued) return
        coreQueued = true
        app.visualCompletenessQueue.enqueue {
            if (activity.isFinishing || activity.isDestroyed) return@enqueue
            app.ensureCoreInitialized(startedActivityCount = 1)
            app.components.warmIdleContentProcess()
            notifyReadyOnce()
            scheduleDeferredSubsystems(app)
        }
    }

    private fun scheduleDeferredSubsystems(app: UHApp) {
        val decor = activity.window?.decorView
        if (decor != null) {
            decor.postDelayed({
                if (!activity.isFinishing && !activity.isDestroyed) {
                    app.runDeferredPostStartupInit()
                }
            }, 140L)
        } else {
            app.runDeferredPostStartupInit()
        }
    }

    private fun notifyReadyOnce() {
        if (readyNotified) return
        readyNotified = true
        onCoreReady()
    }
}

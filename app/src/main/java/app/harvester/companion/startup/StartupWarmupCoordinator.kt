package app.harvester.companion.startup

import android.view.Choreographer
import app.harvester.companion.HomeActivity
import app.harvester.companion.UHApp

/**
 * Orchestrates staged first-frame-friendly startup so the Home shell renders immediately
 * while disk-backed stores preload on IO threads and GeckoRuntime/BrowserStore attach off-frame.
 */
class StartupWarmupCoordinator(
    private val activity: HomeActivity,
    private val onCoreReady: () -> Unit,
) {
    private var started = false
    private var readyNotified = false

    fun scheduleWarmupAfterFirstDraw() {
        if (started || activity.isFinishing || activity.isDestroyed) return
        started = true
        val app = activity.application as? UHApp ?: return
        app.preloadStartupCachesAsync()

        if (app.isCoreInitialized()) {
            notifyReadyOnce()
            scheduleDeferredSubsystems(app)
            return
        }

        Choreographer.getInstance().postFrameCallback {
            if (activity.isFinishing || activity.isDestroyed) return@postFrameCallback
            val decor = activity.window?.decorView
            if (decor != null) {
                decor.postOnAnimation {
                    if (activity.isFinishing || activity.isDestroyed) return@postOnAnimation
                    app.ensureCoreInitialized(startedActivityCount = 1)
                    notifyReadyOnce()
                    scheduleDeferredSubsystems(app)
                }
            } else {
                app.ensureCoreInitialized(startedActivityCount = 1)
                notifyReadyOnce()
                scheduleDeferredSubsystems(app)
            }
        }
    }

    fun warmImmediatelyIfNeeded() {
        if (activity.isFinishing || activity.isDestroyed) return
        val app = activity.application as? UHApp ?: return
        app.preloadStartupCachesAsync()
        app.ensureCoreInitialized(startedActivityCount = 1)
        app.runDeferredPostStartupInit()
        notifyReadyOnce()
    }

    private fun scheduleDeferredSubsystems(app: UHApp) {
        val decor = activity.window?.decorView
        if (decor != null) {
            decor.postDelayed({
                if (!activity.isFinishing && !activity.isDestroyed) {
                    app.runDeferredPostStartupInit()
                }
            }, 120L)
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

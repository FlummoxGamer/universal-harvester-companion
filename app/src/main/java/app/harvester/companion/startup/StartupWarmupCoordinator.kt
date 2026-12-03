package app.harvester.companion.startup

import android.view.Choreographer
import app.harvester.companion.HomeActivity
import app.harvester.companion.UHApp

/**
 * Orchestrates staged first-frame-friendly app startup so the animated splash screen
 * renders immediately while GeckoRuntime, extensions, and BrowserStore initialize
 * cleanly without freezing cold launch frames.
 */
class StartupWarmupCoordinator(
    private val activity: HomeActivity,
    private val onCoreReady: () -> Unit,
) {
    private var started = false

    fun scheduleWarmupAfterFirstDraw() {
        if (started || activity.isFinishing || activity.isDestroyed) return
        started = true
        Choreographer.getInstance().postFrameCallback {
            if (activity.isFinishing || activity.isDestroyed) return@postFrameCallback
            activity.window?.decorView?.postDelayed({
                if (activity.isFinishing || activity.isDestroyed) return@postDelayed
                val app = activity.application as? UHApp ?: return@postDelayed
                app.ensureCoreInitialized(startedActivityCount = 1)
                onCoreReady()
            }, 24L)
        }
    }

    fun warmImmediatelyIfNeeded() {
        if (activity.isFinishing || activity.isDestroyed) return
        val app = activity.application as? UHApp ?: return
        app.ensureCoreInitialized(startedActivityCount = 1)
        onCoreReady()
    }
}

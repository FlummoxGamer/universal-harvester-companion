package app.harvester.companion

import android.app.Application
import app.harvester.companion.diagnostics.UhLeakWatcher

/**
 * Installs UH's lightweight zero-freeze WeakReference leak watcher in Stable builds.
 */
object LeakCanarySetup {
    fun setup(application: Application) {
        UhLeakWatcher.install(application)
    }
}

package app.harvester.companion

import android.app.Application
import java.util.concurrent.TimeUnit
import leakcanary.AppWatcher
import leakcanary.EventListener
import leakcanary.EventListener.Event
import leakcanary.LeakCanary
import shark.HeapAnalysisSuccess

/**
 * Installs LeakCanary safely in dev builds without exposing the standalone launcher icon
 * or triggering uninitialized InternalLeakCanary state crashes.
 */
object LeakCanarySetup {

    @Volatile
    private var initialized = false

    fun setup(application: Application) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            runCatching {
                if (!AppWatcher.isInstalled) {
                    AppWatcher.manualInstall(
                        application = application,
                        retainedDelayMillis = TimeUnit.SECONDS.toMillis(5),
                        watchersToInstall = AppWatcher.appDefaultWatchers(application),
                    )
                }

                LeakCanary.showLeakDisplayActivityLauncherIcon(false)

                val currentConfig = LeakCanary.config
                LeakCanary.config = currentConfig.copy(
                    showNotifications = false,
                    dumpHeap = true,
                    eventListeners = currentConfig.eventListeners + EventListener { event ->
                        if (event is Event.HeapAnalysisDone<*>) {
                            val heapAnalysis = event.heapAnalysis
                            if (heapAnalysis is HeapAnalysisSuccess) {
                                val realLeaks = heapAnalysis.allLeaks.filter { leak ->
                                    val className = leak.leakTraces.firstOrNull()?.leakingObject?.className ?: ""
                                    !className.contains("GeckoView") &&
                                        !className.contains("androidx.") &&
                                        !className.startsWith("android.") &&
                                        !className.contains("java.lang.ref")
                                }
                                if (realLeaks.count() > 0) {
                                    val trace = realLeaks.first().leakTraces.firstOrNull()
                                    val leakingObjectName = trace?.leakingObject?.className ?: "Unknown"
                                    val holder = trace?.referencePath?.firstOrNull()?.owningClassName ?: "Unknown"
                                    UHLog.writeLeakLog("MEMORY LEAK: $leakingObjectName held by $holder")
                                }
                            }
                        }
                    },
                )
                initialized = true
            }.onFailure { err ->
                UHLog.w("leakcanary", "Dev LeakCanary setup skipped: ${err.message}")
            }
        }
    }
}

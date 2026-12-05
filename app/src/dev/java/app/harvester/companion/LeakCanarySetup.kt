package app.harvester.companion

import android.app.Application
import java.util.concurrent.TimeUnit
import leakcanary.AppWatcher
import leakcanary.EventListener
import leakcanary.EventListener.Event
import leakcanary.LeakCanary
import shark.HeapAnalysisSuccess

object LeakCanarySetup {
    fun setup(application: Application) {
        runCatching {
            if (AppWatcher.isInstalled) return

            LeakCanary.config = LeakCanary.config.copy(showNotifications = false)

            AppWatcher.manualInstall(
                application = application,
                retainedDelayMillis = TimeUnit.SECONDS.toMillis(5),
                watchersToInstall = AppWatcher.appDefaultWatchers(application),
            )

            LeakCanary.showLeakDisplayActivityLauncherIcon(false)

            val currentConfig = LeakCanary.config
            LeakCanary.config = currentConfig.copy(
                showNotifications = false,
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
        }.onFailure { err ->
            UHLog.w("leakcanary", "Manual LeakCanary setup skipped: ${err.message}")
        }
    }
}

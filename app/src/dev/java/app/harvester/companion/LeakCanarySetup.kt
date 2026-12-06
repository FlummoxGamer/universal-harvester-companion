package app.harvester.companion

import android.app.Application
import java.util.concurrent.TimeUnit
import leakcanary.AppWatcher
import leakcanary.EventListener
import leakcanary.EventListener.Event
import leakcanary.LeakCanary
import shark.HeapAnalysisSuccess
import shark.Leak

/**
 * Installs LeakCanary silently in Dev builds (UI activities removed via manifest)
 * and streams every real leak with retained size and reference path into [UHLog.reportLeak].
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

                runCatching { LeakCanary.showLeakDisplayActivityLauncherIcon(false) }

                val currentConfig = LeakCanary.config
                LeakCanary.config = currentConfig.copy(
                    showNotifications = false,
                    dumpHeap = true,
                    eventListeners = currentConfig.eventListeners + EventListener { event ->
                        if (event is Event.HeapAnalysisDone<*>) {
                            val heapAnalysis = event.heapAnalysis
                            if (heapAnalysis is HeapAnalysisSuccess) {
                                reportAllRealLeaks(heapAnalysis.allLeaks)
                            }
                        }
                    },
                )
                initialized = true
            }.onFailure { err ->
                UHLog.w("leak", "Dev LeakCanary setup skipped: ${err.message}")
            }
        }
    }

    private fun reportAllRealLeaks(allLeaks: Sequence<Leak>) {
        allLeaks.forEach { leak ->
            val trace = leak.leakTraces.firstOrNull() ?: return@forEach
            val leakingClass = trace.leakingObject.className
            if (isKnownThirdPartyOrFrameworkLeak(leakingClass)) return@forEach

            val shortTarget = leakingClass.substringAfterLast('.')
            val holder = trace.referencePath.firstOrNull()?.owningClassName?.substringAfterLast('.') ?: "Unknown"
            val retainedBytes = leak.totalRetainedHeapByteSize ?: trace.retainedHeapByteSize
            val sizeLabel = formatBytes(retainedBytes)
            val chain = trace.referencePath.take(5).joinToString(" -> ") { ref ->
                "${ref.owningClassName.substringAfterLast('.')}.${ref.referenceName}"
            }

            UHLog.reportLeak(
                source = "LeakCanary",
                signature = "lc:${leak.signature}",
                summary = "$shortTarget held by $holder$sizeLabel",
                detail = buildString {
                    appendLine("Target: $leakingClass")
                    if (chain.isNotBlank()) appendLine("Path: $chain")
                    append("Instances: ${leak.leakTraces.size}")
                },
            )
        }
    }

    private fun isKnownThirdPartyOrFrameworkLeak(className: String): Boolean {
        return className.contains("GeckoView") ||
            className.contains("androidx.") ||
            className.startsWith("android.") ||
            className.contains("java.lang.ref")
    }

    private fun formatBytes(bytes: Int?): String {
        if (bytes == null || bytes <= 0) return ""
        return when {
            bytes >= 1024 * 1024 -> " (${String.format("%.1f", bytes / (1024.0 * 1024.0))} MB)"
            bytes >= 1024 -> " (${bytes / 1024} KB)"
            else -> " ($bytes B)"
        }
    }
}

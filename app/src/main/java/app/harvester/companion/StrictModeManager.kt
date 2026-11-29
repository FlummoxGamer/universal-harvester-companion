package app.harvester.companion

import android.os.Looper
import android.os.StrictMode

object StrictModeManager {
    fun enableStrictMode(isDebug: Boolean) {
        if (!isDebug) return
        if (Looper.myLooper() != Looper.getMainLooper()) return

        val vmBuilder = StrictMode.VmPolicy.Builder()
            .detectLeakedSqlLiteObjects()
            .detectLeakedClosableObjects()
            .detectLeakedRegistrationObjects()
            .penaltyListener(java.util.concurrent.Executors.newSingleThreadExecutor()) { violation ->
                val cls = violation.javaClass.simpleName
                if (cls == "InstanceCountViolation") return@penaltyListener
                val stackLines = violation.stackTrace.map { it.toString() }
                val isFrameworkSurfaceLeak = stackLines.any { line ->
                    line.contains("DisplayEventReceiver") ||
                        line.contains("Choreographer") ||
                        line.contains("BlastBufferQueue") ||
                        line.contains("SurfaceSyncGroup") ||
                        line.contains("ThreadedRenderer")
                }
                if (isFrameworkSurfaceLeak) return@penaltyListener

                val oldPolicy = StrictMode.allowThreadDiskWrites()
                try {
                    val trace = stackLines.joinToString("\n") { "  at $it" }
                    UHLog.writeLeakLog("STRICTMODE LEAK: $cls\n$trace")
                } finally {
                    StrictMode.setThreadPolicy(oldPolicy)
                }
            }

        StrictMode.setVmPolicy(vmBuilder.build())
    }
}

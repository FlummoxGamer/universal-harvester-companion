package app.harvester.companion

import android.os.Build
import android.os.Looper
import android.os.StrictMode
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Enables non-blocking StrictMode VM leak detection across Dev and Stable builds
 * using a single shared background executor and deduplicated reporting.
 */
object StrictModeManager {

    private val installed = AtomicBoolean(false)
    private val listenerExecutor by lazy {
        Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "uh-strictmode-vm").apply { isDaemon = true }
        }
    }

    fun enableStrictMode(enabled: Boolean = true) {
        if (!enabled) return
        if (Looper.myLooper() != Looper.getMainLooper()) return
        if (!installed.compareAndSet(false, true)) return

        val vmBuilder = StrictMode.VmPolicy.Builder()
            .detectLeakedSqlLiteObjects()
            .detectLeakedClosableObjects()
            .detectLeakedRegistrationObjects()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            vmBuilder.penaltyListener(listenerExecutor) { violation ->
                val cls = violation.javaClass.simpleName
                if (cls == "InstanceCountViolation") return@penaltyListener
                val stackLines = violation.stackTrace.map { it.toString() }
                if (isFrameworkSurfaceFalsePositive(stackLines)) return@penaltyListener

                val topAppFrame = stackLines.firstOrNull { it.contains("app.harvester.companion") }
                    ?: stackLines.firstOrNull().orEmpty()
                val oldPolicy = StrictMode.allowThreadDiskWrites()
                try {
                    UHLog.reportLeak(
                        source = "StrictMode",
                        signature = "sm:$cls:$topAppFrame",
                        summary = "$cls at ${topAppFrame.substringAfterLast('.').ifBlank { "VM" }}",
                        detail = stackLines.take(8).joinToString("\n") { "at $it" },
                    )
                } finally {
                    StrictMode.setThreadPolicy(oldPolicy)
                }
            }
        } else {
            vmBuilder.penaltyLog()
        }

        StrictMode.setVmPolicy(vmBuilder.build())
    }

    private fun isFrameworkSurfaceFalsePositive(stackLines: List<String>): Boolean {
        return stackLines.any { line ->
            line.contains("DisplayEventReceiver") ||
                line.contains("Choreographer") ||
                line.contains("BlastBufferQueue") ||
                line.contains("SurfaceSyncGroup") ||
                line.contains("ThreadedRenderer")
        }
    }
}

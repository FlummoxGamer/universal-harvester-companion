package app.harvester.companion.utils

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import androidx.annotation.RequiresApi
import java.io.File

object CrashChecker {
    private const val PREFS_GATE = "uh_crash_gate"
    private const val KEY_ACK_EXIT_TS = "ack_exit_ts"

    /**
     * Runs first in the isolated :gate launcher process before any browser/Gecko component initializes.
     * Detects crash markers from XCrash as well as unacknowledged OS ApplicationExitInfo crashes/ANRs.
     */
    fun shouldEnterSafeModeOnLaunch(context: Context): Boolean {
        return try {
            val filesDir = context.filesDir
            val safeFlag = File(filesDir, "safe_mode.flag")
            val lastCrash = File(filesDir, "last_crash.txt")

            if (lastCrash.exists() && !safeFlag.exists()) {
                runCatching { safeFlag.createNewFile() }
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                checkNativeCrashes(context)
            }

            safeFlag.exists() || lastCrash.exists()
        } catch (_: Throwable) {
            false
        }
    }

    fun checkNativeCrashes(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            checkApi30(context)
        }
    }

    fun acknowledgeLatestExit(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        try {
            val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return
            val exits = activityManager.getHistoricalProcessExitReasons(context.packageName, 0, 10)
            val mainProcess = context.packageName
            val latestTs = exits
                .filter { it.processName == mainProcess }
                .maxOfOrNull { it.timestamp }
                ?: System.currentTimeMillis()
            context.getSharedPreferences(PREFS_GATE, Context.MODE_PRIVATE)
                .edit()
                .putLong(KEY_ACK_EXIT_TS, latestTs)
                .commit()
        } catch (_: Exception) {}
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun checkApi30(context: Context) {
        try {
            val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return
            val exitInfoList = activityManager.getHistoricalProcessExitReasons(context.packageName, 0, 10)
            if (exitInfoList.isEmpty()) return

            val prefs = context.getSharedPreferences(PREFS_GATE, Context.MODE_PRIVATE)
            val ackTs = prefs.getLong(KEY_ACK_EXIT_TS, 0L)
            val mainProcessName = context.packageName

            val latestCrash = exitInfoList
                .asSequence()
                .filter { it.processName == mainProcessName && it.timestamp > ackTs }
                .firstOrNull { isFatalExitReason(it) }
                ?: return

            val crashDir = File(context.filesDir, "crashes").apply { mkdirs() }
            val crashFile = File(context.filesDir, "last_crash.txt")
            val archivedFile = File(crashDir, "crash_exit_${latestCrash.timestamp}.txt")

            val traceText = try {
                latestCrash.traceInputStream?.bufferedReader()?.use { reader ->
                    reader.readText().take(24_000)
                }
            } catch (_: Exception) {
                null
            }

            val description = latestCrash.description?.takeIf { it.isNotBlank() } ?: "No system description"
            val summary = buildString {
                appendLine("Process Exit Detected")
                appendLine("Process: ${latestCrash.processName}")
                appendLine("Reason: ${reasonLabel(latestCrash.reason)} (${latestCrash.reason})")
                appendLine("Importance: ${latestCrash.importance}")
                appendLine("Description: $description")
                if (!traceText.isNullOrBlank()) {
                    appendLine()
                    appendLine("Trace:")
                    append(traceText)
                }
            }

            if (!crashFile.exists()) {
                crashFile.writeText(summary)
            }
            if (!archivedFile.exists()) {
                archivedFile.writeText(summary)
            }
            File(context.filesDir, "safe_mode.flag").createNewFile()
            prefs.edit().putLong(KEY_ACK_EXIT_TS, latestCrash.timestamp).commit()
        } catch (_: Exception) {}
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun isFatalExitReason(info: ApplicationExitInfo): Boolean {
        return when (info.reason) {
            ApplicationExitInfo.REASON_CRASH,
            ApplicationExitInfo.REASON_CRASH_NATIVE,
            ApplicationExitInfo.REASON_ANR -> true
            ApplicationExitInfo.REASON_LOW_MEMORY ->
                info.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE
            else -> false
        }
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun reasonLabel(reason: Int): String = when (reason) {
        ApplicationExitInfo.REASON_CRASH -> "CRASH"
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "CRASH_NATIVE"
        ApplicationExitInfo.REASON_ANR -> "ANR"
        ApplicationExitInfo.REASON_LOW_MEMORY -> "LOW_MEMORY_FOREGROUND"
        else -> "CODE_$reason"
    }
}

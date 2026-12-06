package app.harvester.companion.diagnostics

import android.content.Context
import android.os.Environment
import app.harvester.companion.BuildConfig
import java.io.File

/**
 * Manages bounded UH diagnostic log files, crash-session preservation, rotation,
 * and automatic pruning of old session logs under app-scoped storage.
 */
internal class UhLogFileWriter {

    companion object {
        private const val MAX_LOG_BYTES = 256L * 1024L // 256 KB rolling cap per active file
        private const val MAX_RETAINED_SESSIONS = 6
        private const val LOG_FOLDER = "UH_Logs"
    }

    @Volatile
    private var activeLogFile: File? = null

    @Volatile
    private var activeLeakFile: File? = null

    private fun resolveLogDir(ctx: Context): File {
        val base = ctx.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS) ?: ctx.filesDir
        return File(base, LOG_FOLDER).apply { mkdirs() }
    }

    fun setupFiles(ctx: Context, sessionId: String) {
        runCatching {
            val dir = resolveLogDir(ctx)
            val id = sessionId.ifBlank { "session" }
            val mainFile = File(dir, "uh_${id}.log")
            val leakFile = File(dir, "uh_${id}_leaks.log")
            if (!mainFile.exists()) {
                mainFile.writeText(
                    "=== UH Browser ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) ===\n",
                    Charsets.UTF_8,
                )
            }
            activeLogFile = mainFile
            activeLeakFile = leakFile
        }
    }

    fun renameCrashFiles(ctx: Context, previousSessionId: String) {
        if (previousSessionId.isBlank()) return
        runCatching {
            val dir = resolveLogDir(ctx)
            val prevMain = File(dir, "uh_${previousSessionId}.log")
            if (prevMain.isFile && prevMain.length() > 0L) {
                val crashTarget = File(dir, "uh_${previousSessionId}_crash.log")
                if (!crashTarget.exists()) prevMain.renameTo(crashTarget)
            }
        }
    }

    fun renameSessionFiles() {
        runCatching {
            val cur = activeLogFile ?: return
            if (cur.isFile && cur.name.endsWith(".log") && !cur.name.endsWith("_closed.log")) {
                val closed = File(cur.parentFile, cur.name.removeSuffix(".log") + "_closed.log")
                if (cur.renameTo(closed)) {
                    activeLogFile = closed
                }
            }
        }
    }

    fun pruneOldSessions(ctx: Context) {
        runCatching {
            val dir = resolveLogDir(ctx)
            val files = dir.listFiles()
                ?.filter { it.isFile && it.name.endsWith(".log") }
                ?.sortedByDescending { it.lastModified() }
                ?: return
            files.drop(MAX_RETAINED_SESSIONS * 2).forEach { file ->
                if (file != activeLogFile && file != activeLeakFile) {
                    runCatching { file.delete() }
                }
            }
        }
    }

    fun appendLine(ctx: Context?, currentSession: String, tag: String, line: String) {
        if (activeLogFile == null && ctx != null) {
            setupFiles(ctx, currentSession)
        }
        val mainFile = activeLogFile ?: return
        runCatching {
            rotateIfOversized(mainFile)
            mainFile.appendText(line, Charsets.UTF_8)
            if (tag == "leak") {
                val lf = activeLeakFile
                if (lf != null) {
                    rotateIfOversized(lf)
                    lf.appendText(line, Charsets.UTF_8)
                }
            }
        }
    }

    fun readSnapshot(): String {
        val mainFile = activeLogFile ?: return ""
        return runCatching {
            if (!mainFile.isFile) return ""
            mainFile.readText(Charsets.UTF_8)
        }.getOrDefault("")
    }

    fun currentFileSize(): Long {
        val mainFile = activeLogFile ?: return 0L
        return runCatching { if (mainFile.isFile) mainFile.length() else 0L }.getOrDefault(0L)
    }

    fun clearAndReinit(ctx: Context?, currentSession: String) {
        runCatching {
            activeLogFile?.writeText("", Charsets.UTF_8)
            activeLeakFile?.writeText("", Charsets.UTF_8)
            if (ctx != null) {
                setupFiles(ctx, currentSession)
            }
        }
    }

    private fun rotateIfOversized(file: File) {
        if (!file.isFile || file.length() <= MAX_LOG_BYTES) return
        val content = runCatching { file.readText(Charsets.UTF_8) }.getOrDefault("")
        val keepFrom = (content.length - (MAX_LOG_BYTES / 2).toInt()).coerceAtLeast(0)
        val trimmed = content.substring(keepFrom).substringAfter('\n', "")
        file.writeText("... [rotated earlier entries] ...\n$trimmed", Charsets.UTF_8)
    }
}

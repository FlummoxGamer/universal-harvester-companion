package app.harvester.companion

import android.content.Context
import android.util.Log
import app.harvester.companion.diagnostics.UhLeakReporter
import app.harvester.companion.diagnostics.UhLogFileWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Slim application diagnostics host delegating log file management to [UhLogFileWriter]
 * and deduplicated memory-leak reporting/notifications to [UhLeakReporter].
 */
object UHLog {
    private const val TAG = "UH"
    private const val PREFS = "uh_session"
    private const val KEY_SESSION_ID = "session_id"
    private const val KEY_ACTIVE = "session_active"
    private const val KEY_LAST_PAUSE = "last_pause_ts"
    private const val KEY_CRASHED = "was_crashed"
    private const val MAX_EARLY_BUFFER_LINES = 128

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val fileMutex = Mutex()
    private val fileWriter = UhLogFileWriter()
    private val earlyBufferLock = Any()
    private val earlyBuffer = ArrayDeque<Pair<String, String>>()

    @Volatile private var appContext: Context? = null
    @Volatile private var initialized = false
    @Volatile var sessionId: String = ""
        private set
    @Volatile private var verbose = false
    @Volatile private var privateModeMuted = false

    private val listeners = CopyOnWriteArrayList<(String) -> Unit>()
    private val timeFormat = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    /** Fast, zero-I/O context attachment called early in Application.onCreate(). */
    fun attachContext(ctx: Context) {
        if (appContext == null) {
            appContext = ctx.applicationContext
        }
    }

    fun init(ctx: Context) {
        val appCtx = ctx.applicationContext
        appContext = appCtx
        verbose = DebugPrefs.verboseLogging(appCtx)

        val prefs = appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val wasCrashed = prefs.getBoolean(KEY_CRASHED, false)
        if (wasCrashed) {
            fileWriter.renameCrashFiles(appCtx, prefs.getString(KEY_SESSION_ID, "") ?: "")
            prefs.edit().putBoolean(KEY_CRASHED, false).apply()
        }

        val prevId = prefs.getString(KEY_SESSION_ID, null)
        val prevActive = prefs.getBoolean(KEY_ACTIVE, false)
        val lastPause = prefs.getLong(KEY_LAST_PAUSE, 0L)
        val now = System.currentTimeMillis()

        sessionId = if (prevActive && prevId != null && (now - lastPause) < 60_000L) prevId else newSessionId(now)

        prefs.edit()
            .putString(KEY_SESSION_ID, sessionId)
            .putBoolean(KEY_ACTIVE, true)
            .putLong(KEY_LAST_PAUSE, now)
            .apply()

        val currentSession = sessionId
        val buffered: List<Pair<String, String>> = synchronized(earlyBufferLock) {
            initialized = true
            val drained = earlyBuffer.toList()
            earlyBuffer.clear()
            drained
        }

        scope.launch {
            fileMutex.withLock {
                fileWriter.setupFiles(appCtx, currentSession)
                buffered.forEach { (tag, line) ->
                    fileWriter.appendLine(appCtx, currentSession, tag, line)
                }
            }
        }

        d("boot", "UH ${BuildConfig.VERSION_NAME} (code ${BuildConfig.VERSION_CODE})")
        d("boot", "Android ${android.os.Build.VERSION.RELEASE} · SDK ${android.os.Build.VERSION.SDK_INT}")
        d("boot", "Device ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}")
        d("boot", "session=$sessionId")
    }

    fun endSession(ctx: Context) {
        val appCtx = ctx.applicationContext
        scope.launch {
            fileMutex.withLock {
                fileWriter.renameSessionFiles()
            }
            appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_ACTIVE, false)
                .putBoolean(KEY_CRASHED, false)
                .apply()
            fileWriter.pruneOldSessions(appCtx)
        }
    }

    fun onActivityPause(ctx: Context) {
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putLong(KEY_LAST_PAUSE, System.currentTimeMillis())
            .putBoolean(KEY_CRASHED, true)
            .apply()
    }

    fun markCleanExit(ctx: Context) {
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_CRASHED, false)
            .apply()
    }

    private fun newSessionId(now: Long): String =
        SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(now))

    fun addListener(fn: (String) -> Unit) { listeners.add(fn) }
    fun removeListener(fn: (String) -> Unit) { listeners.remove(fn) }

    fun isVerbose(): Boolean = verbose

    fun setVerbose(on: Boolean) {
        verbose = on
        appContext?.let { DebugPrefs.setVerboseLogging(it, on) }
    }

    fun setPrivateModeActive(active: Boolean) {
        privateModeMuted = active
    }

    fun netNav(method: String, url: String) {
        if (privateModeMuted || !verbose) return
        write("net", "NAV $method $url")
    }

    fun netError(url: String, code: Int) {
        if (privateModeMuted) return
        write("net", "ERROR $code $url")
    }

    private fun write(tag: String, msg: String) {
        if (privateModeMuted) return
        val ts = synchronized(timeFormat) { timeFormat.format(Date()) }
        val line = "$ts [$tag] $msg\n"

        for (l in listeners) {
            try { l(line) } catch (_: Exception) {}
        }
        if (BuildConfig.ENABLE_DEV_DIAGNOSTICS || BuildConfig.DEBUG) {
            try { Log.d(TAG, line) } catch (_: Exception) {}
        }

        if (!initialized) {
            var bufferedEarly = false
            synchronized(earlyBufferLock) {
                if (!initialized) {
                    if (earlyBuffer.size >= MAX_EARLY_BUFFER_LINES) {
                        earlyBuffer.removeFirst()
                    }
                    earlyBuffer.addLast(tag to line)
                    bufferedEarly = true
                }
            }
            if (bufferedEarly) return
        }

        val currentSession = sessionId
        val ctx = appContext
        scope.launch {
            fileMutex.withLock {
                fileWriter.appendLine(ctx, currentSession, tag, line)
            }
        }
    }

    fun d(tag: String, msg: String) = write(tag, msg)
    fun i(tag: String, msg: String) = write(tag, "INFO: $msg")
    fun e(tag: String, msg: String) = write(tag, "ERROR: $msg")
    fun w(tag: String, msg: String) = write(tag, "WARN: $msg")
    fun section(title: String) = write("---", "───── $title ─────")

    fun throwable(tag: String, msg: String, t: Throwable) {
        write(tag, "ERROR: $msg: ${t.javaClass.simpleName}: ${t.message}")
        t.stackTrace.take(25).forEach { write(tag, "  at $it") }
    }

    fun snapshot(): String = fileWriter.readSnapshot()
    fun size(): Int = snapshot().lines().size
    fun fileSize(): Long = fileWriter.currentFileSize()

    fun clear() {
        val currentSession = sessionId
        val ctx = appContext
        scope.launch {
            fileMutex.withLock {
                fileWriter.clearAndReinit(ctx, currentSession)
            }
        }
    }

    fun writeLeakLog(msg: String) {
        if (privateModeMuted) return
        val clean = msg.replace("\n", " ").trim()
        reportLeak(
            source = "Leak",
            signature = clean.take(120),
            summary = clean,
            detail = null,
        )
    }

    fun reportLeak(
        source: String,
        signature: String,
        summary: String,
        detail: String? = null,
    ) {
        if (privateModeMuted) return
        UhLeakReporter.recordAndNotify(
            context = appContext,
            source = source,
            signature = signature,
            summary = summary,
            detail = detail,
            writeLine = { entry -> write("leak", "ERROR: $entry") },
        )
    }
}

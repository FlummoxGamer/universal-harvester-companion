package app.harvester.companion.diagnostics

import android.Manifest
import android.app.Activity
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Environment
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentActivity
import androidx.fragment.app.FragmentManager
import app.harvester.companion.BuildConfig
import app.harvester.companion.R
import app.harvester.companion.UHLog
import app.harvester.companion.settings.tools.LogsActivity
import java.io.File
import java.lang.ref.ReferenceQueue
import java.lang.ref.WeakReference
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

// --- Section: UhLeakReporter ---

/**
 * Deduplicates memory leak signatures across Dev (LeakCanary) and Stable (UhLeakWatcher / StrictMode)
 * so logs never bloat, and dispatches throttled tap-to-open diagnostic notifications.
 */
internal object UhLeakReporter {

    private const val CHANNEL_ID = "uh_leak_diagnostics"
    private const val CHANNEL_NAME = "Memory Leak Diagnostics"
    private const val LOG_COOLDOWN_MS = 60_000L
    private const val NOTIFY_COOLDOWN_MS = 180_000L
    private const val MAX_TRACKED_SIGNATURES = 128

    private data class LeakEntry(
        val occurrences: AtomicInteger = AtomicInteger(0),
        @Volatile var lastLoggedAtMs: Long = 0L,
        @Volatile var lastNotifiedAtMs: Long = 0L,
    )

    private val seen = ConcurrentHashMap<String, LeakEntry>()

    fun recordAndNotify(
        context: Context?,
        source: String,
        signature: String,
        summary: String,
        detail: String?,
        writeLine: (String) -> Unit,
    ) {
        val normSig = signature.trim().ifBlank { summary.take(96) }
        val now = System.currentTimeMillis()
        if (seen.size >= MAX_TRACKED_SIGNATURES && !seen.containsKey(normSig)) {
            pruneOldest()
        }
        val entry = seen.computeIfAbsent(normSig) { LeakEntry() }
        val count = entry.occurrences.incrementAndGet()

        val shouldLog = entry.lastLoggedAtMs == 0L || (now - entry.lastLoggedAtMs) >= LOG_COOLDOWN_MS
        if (shouldLog) {
            entry.lastLoggedAtMs = now
            val repeatTag = if (count > 1) " [x$count]" else ""
            writeLine("[$source]$repeatTag $summary")
            if (!detail.isNullOrBlank() && count == 1) {
                detail.lineSequence()
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .take(6)
                    .forEach { line -> writeLine("  $line") }
            }
        }

        if (context != null &&
            (entry.lastNotifiedAtMs == 0L || (now - entry.lastNotifiedAtMs) >= NOTIFY_COOLDOWN_MS)
        ) {
            entry.lastNotifiedAtMs = now
            postLeakNotification(context.applicationContext, source, normSig, summary, count)
        }
    }

    private fun postLeakNotification(
        ctx: Context,
        source: String,
        signature: String,
        summary: String,
        count: Int,
    ) {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val granted = ContextCompat.checkSelfPermission(
                    ctx,
                    Manifest.permission.POST_NOTIFICATIONS,
                ) == PackageManager.PERMISSION_GRANTED
                if (!granted) return
            }

            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && nm.getNotificationChannel(CHANNEL_ID) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(CHANNEL_ID, CHANNEL_NAME, NotificationManager.IMPORTANCE_DEFAULT).apply {
                        description = "Alerts when a retained object or resource leak is captured in UH logs"
                    }
                )
            }

            val openLogsIntent = Intent(ctx, LogsActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val notifId = 42_000 + (signature.hashCode() and 0x0FFF)
            val pi = PendingIntent.getActivity(
                ctx,
                notifId,
                openLogsIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

            val title = if (count > 1) {
                "Memory Leak Detected ($source · x$count)"
            } else {
                "Memory Leak Detected ($source)"
            }

            val notification = NotificationCompat.Builder(ctx, CHANNEL_ID)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle(title)
                .setContentText(summary.take(160))
                .setStyle(NotificationCompat.BigTextStyle().bigText(summary.take(400)))
                .setAutoCancel(true)
                .setContentIntent(pi)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .build()

            nm.notify(notifId, notification)
        }
    }

    private fun pruneOldest() {
        val oldestKey = seen.entries.minByOrNull { it.value.lastLoggedAtMs }?.key
        if (oldestKey != null) {
            seen.remove(oldestKey)
        }
    }
}

// --- Section: UhLeakWatcher ---

/**
 * Lightweight, zero-freeze native retained-object watcher for Stable builds.
 * Monitors destroyed Activities and Fragments via WeakReference + ReferenceQueue
 * without ever performing blocking heap dumps or adding launcher/App-Info UI.
 */
object UhLeakWatcher {

    private const val FIRST_CHECK_DELAY_SEC = 10L
    private const val CONFIRM_CHECK_DELAY_SEC = 6L
    private const val MAX_WATCHED = 64

    private val installed = AtomicBoolean(false)
    private val keySeq = AtomicLong(0L)
    private val refQueue = ReferenceQueue<Any>()
    private val watched = ConcurrentHashMap<Long, KeyedWeakRef>()

    private val scheduler by lazy {
        Executors.newSingleThreadScheduledExecutor { runnable ->
            Thread(runnable, "uh-leak-watcher").apply {
                isDaemon = true
                priority = Thread.MIN_PRIORITY
            }
        }
    }

    private class KeyedWeakRef(
        val key: Long,
        val className: String,
        val kind: String,
        val destroyedAtMs: Long,
        referent: Any,
        queue: ReferenceQueue<Any>,
    ) : WeakReference<Any>(referent, queue)

    fun install(application: Application) {
        if (!installed.compareAndSet(false, true)) return

        val fragmentCallbacks = object : FragmentManager.FragmentLifecycleCallbacks() {
            override fun onFragmentDestroyed(fm: FragmentManager, f: Fragment) {
                if (!f.javaClass.name.startsWith("app.harvester.companion")) return
                watch(f, "Fragment")
            }
        }

        application.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
                if (activity is FragmentActivity) {
                    runCatching {
                        activity.supportFragmentManager.registerFragmentLifecycleCallbacks(
                            fragmentCallbacks,
                            true,
                        )
                    }
                }
            }

            override fun onActivityDestroyed(activity: Activity) {
                if (!activity.javaClass.name.startsWith("app.harvester.companion")) return
                watch(activity, "Activity")
            }

            override fun onActivityStarted(activity: Activity) {}
            override fun onActivityResumed(activity: Activity) {}
            override fun onActivityPaused(activity: Activity) {}
            override fun onActivityStopped(activity: Activity) {}
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
        })
    }

    private fun watch(target: Any, kind: String) {
        drainQueue()
        if (watched.size >= MAX_WATCHED) {
            val oldest = watched.entries.minByOrNull { it.value.destroyedAtMs }?.key
            if (oldest != null) watched.remove(oldest)
        }
        val key = keySeq.incrementAndGet()
        val className = target.javaClass.name
        val ref = KeyedWeakRef(
            key = key,
            className = className,
            kind = kind,
            destroyedAtMs = System.currentTimeMillis(),
            referent = target,
            queue = refQueue,
        )
        watched[key] = ref

        scheduler.schedule(
            {
                drainQueue()
                val firstPass = watched[key]
                if (firstPass == null || firstPass.get() == null) {
                    watched.remove(key)
                    return@schedule
                }
                // Wait a second natural GC window before confirming retention (no blocking heap dump)
                scheduler.schedule(
                    {
                        drainQueue()
                        val confirmed = watched.remove(key) ?: return@schedule
                        if (confirmed.get() != null) {
                            val shortName = confirmed.className.substringAfterLast('.')
                            val retainedSec = ((System.currentTimeMillis() - confirmed.destroyedAtMs) / 1000L)
                                .coerceAtLeast(1L)
                            UHLog.reportLeak(
                                source = "UhLeakWatcher",
                                signature = "uw:${confirmed.kind}:${confirmed.className}",
                                summary = "$shortName (${confirmed.kind}) retained ${retainedSec}s after destroy",
                                detail = "Class: ${confirmed.className}\nType: ${confirmed.kind}",
                            )
                        }
                    },
                    CONFIRM_CHECK_DELAY_SEC,
                    TimeUnit.SECONDS,
                )
            },
            FIRST_CHECK_DELAY_SEC,
            TimeUnit.SECONDS,
        )
    }

    private fun drainQueue() {
        while (true) {
            val polled = refQueue.poll() as? KeyedWeakRef ?: break
            watched.remove(polled.key)
        }
    }
}

// --- Section: UhLogFileWriter ---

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

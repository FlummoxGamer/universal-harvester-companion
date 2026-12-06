package app.harvester.companion.diagnostics

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import app.harvester.companion.R
import app.harvester.companion.settings.tools.LogsActivity
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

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

        val shouldNotify = context != null &&
            (entry.lastNotifiedAtMs == 0L || (now - entry.lastNotifiedAtMs) >= NOTIFY_COOLDOWN_MS)
        if (shouldNotify && context != null) {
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

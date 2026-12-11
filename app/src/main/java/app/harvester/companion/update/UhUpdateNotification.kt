package app.harvester.companion.update

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import app.harvester.companion.R
import app.harvester.companion.UHLog
import app.harvester.companion.core.downloads.UhDefaultFileSizeFormatter
import app.harvester.companion.core.downloads.formatShortEta
import app.harvester.companion.settings.update.SystemUpdateActivity
import app.harvester.companion.theme.UhIconId
import app.harvester.companion.theme.UhSystemIconHelper

/**
 * Rich, expanded update notifications matching our custom download notification layout:
 * silent IMPORTANCE_DEFAULT progress channel so notifications stay expanded cleanly in the shade
 * with live percentage, size, transfer speed, ETA, and Pause/Cancel/Resume/Install actions.
 */
internal object UhUpdateNotification {

    private const val PROGRESS_CHANNEL_ID = "uh_updates_progress_v2"
    private const val ALERT_CHANNEL_ID = "uh_updates"
    const val NOTIFICATION_ID = 9001
    const val READY_NOTIFICATION_ID = 9002
    const val UPDATED_NOTIFICATION_ID = 9003

    @Volatile
    private var channelsCreated = false

    fun ensureChannels(context: Context): NotificationManager {
        val nm: NotificationManager = checkNotNull(context.applicationContext.getSystemService()) {
            "NotificationManager system service unavailable"
        }
        if (!channelsCreated) {
            val progressChannel = NotificationChannel(
                PROGRESS_CHANNEL_ID,
                "System Update Progress",
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = "Live progress while downloading and staging updates"
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
            }
            val alertChannel = NotificationChannel(
                ALERT_CHANNEL_ID,
                "System Updates",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = "Alerts when an update is ready, installed, or fails"
            }
            nm.createNotificationChannel(progressChannel)
            nm.createNotificationChannel(alertChannel)
            channelsCreated = true
        }
        return nm
    }

    fun canPostNotifications(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        return true
    }

    fun safeNotify(context: Context, id: Int, notification: Notification) {
        if (!canPostNotifications(context)) return
        runCatching {
            ensureChannels(context).notify(id, notification)
        }.onFailure { e ->
            UHLog.w("update", "Failed posting notification $id: ${e.message}")
        }
    }

    fun createProgressNotification(
        context: Context,
        versionName: String,
        bytesDownloaded: Long,
        totalBytes: Long,
        speedBps: Long?,
        etaSeconds: Long?,
        mirrorLabel: String,
        startedAtMs: Long = System.currentTimeMillis(),
        isDelta: Boolean = false,
    ): Notification {
        ensureChannels(context)
        val formatter = UhDefaultFileSizeFormatter(context)
        val hasTotal = totalBytes > 0L
        val pct = if (hasTotal) ((bytesDownloaded * 100L) / totalBytes).toInt().coerceIn(0, 100) else 0
        val downloadedPart = formatter.formatSizeInBytes(bytesDownloaded)
        val sizePart = if (hasTotal) "$downloadedPart / ${formatter.formatSizeInBytes(totalBytes)}" else downloadedPart
        val speedPart = speedBps?.takeIf { it > 0L }?.let { "${formatter.formatSizeInBytes(it)}/s" }
        val etaPart = etaSeconds?.takeIf { it > 0L }?.let { formatShortEta(it) }
        val summary = listOfNotNull(
            if (isDelta) "Smart Delta" else null,
            sizePart,
            speedPart,
            etaPart,
            mirrorLabel.takeIf { it.isNotBlank() && it != "Direct" },
        ).joinToString(" • ")

        val title = "System Update v$versionName"
        return NotificationCompat.Builder(context, PROGRESS_CHANNEL_ID)
            .setStyle(
                NotificationCompat.BigTextStyle()
                    .setBigContentTitle(title)
                    .bigText(summary)
                    .setSummaryText(if (hasTotal) "$pct% downloaded" else "Downloading"),
            )
            .setSmallIcon(UhSystemIconHelper.notificationSmallIconRes(UhIconId.UH_IC_DOWNLOAD_ONGOING_24))
            .setColor(ContextCompat.getColor(context, R.color.accent))
            .setContentTitle(title)
            .setContentText(summary)
            .setSubText(if (hasTotal) "$pct%" else "Downloading")
            .setWhen(startedAtMs)
            .setShowWhen(true)
            .setContentIntent(openSystemUpdateIntent(context, triggerInstall = false))
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setProgress(100, pct, !hasTotal)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .addAction(UhSystemIconHelper.notificationAction(context, UhIconId.UH_IC_MEDIA_PAUSE_24, "Pause", serviceActionIntent(context, UhUpdateService.ACTION_PAUSE)))
            .addAction(UhSystemIconHelper.notificationAction(context, UhIconId.IC_CLOSE, "Cancel", serviceActionIntent(context, UhUpdateService.ACTION_CANCEL)))
            .build()
    }

    fun createPausedNotification(
        context: Context,
        versionName: String,
        bytesDownloaded: Long,
        totalBytes: Long,
        reason: String,
    ): Notification {
        ensureChannels(context)
        val formatter = UhDefaultFileSizeFormatter(context)
        val hasTotal = totalBytes > 0L
        val pct = if (hasTotal) ((bytesDownloaded * 100L) / totalBytes).toInt().coerceIn(0, 100) else 0
        val progressText = if (hasTotal) {
            "${formatter.formatSizeInBytes(bytesDownloaded)} / ${formatter.formatSizeInBytes(totalBytes)}"
        } else {
            formatter.formatSizeInBytes(bytesDownloaded)
        }
        val body = "$progressText • $reason"
        val title = "Update Paused (v$versionName)"
        return NotificationCompat.Builder(context, PROGRESS_CHANNEL_ID)
            .setStyle(NotificationCompat.BigTextStyle().setBigContentTitle(title).bigText(body).setSummaryText("Paused"))
            .setSmallIcon(UhSystemIconHelper.notificationSmallIconRes(UhIconId.UH_IC_FILE_DOWNLOAD_24))
            .setColor(ContextCompat.getColor(context, R.color.accent))
            .setContentTitle(title)
            .setContentText(body)
            .setSubText(if (hasTotal) "$pct% • Paused" else "Paused")
            .setWhen(System.currentTimeMillis())
            .setShowWhen(true)
            .setContentIntent(openSystemUpdateIntent(context, triggerInstall = false))
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setProgress(100, pct, !hasTotal)
            .setOngoing(false)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .addAction(UhSystemIconHelper.notificationAction(context, UhIconId.UH_IC_MEDIA_PLAY_24, "Resume", serviceActionIntent(context, UhUpdateService.ACTION_RESUME, foreground = true)))
            .addAction(UhSystemIconHelper.notificationAction(context, UhIconId.IC_CLOSE, "Cancel", serviceActionIntent(context, UhUpdateService.ACTION_CANCEL)))
            .build()
    }

    fun createPatchingNotification(context: Context, versionName: String, progressPct: Int): Notification {
        ensureChannels(context)
        val pct = progressPct.coerceIn(0, 100)
        val title = "Applying Smart Delta v$versionName"
        val body = "Rebuilding verified update package locally ($pct%)…"
        return NotificationCompat.Builder(context, PROGRESS_CHANNEL_ID)
            .setStyle(NotificationCompat.BigTextStyle().setBigContentTitle(title).bigText(body))
            .setSmallIcon(UhSystemIconHelper.notificationSmallIconRes(UhIconId.UH_IC_DOWNLOAD_ONGOING_24))
            .setColor(ContextCompat.getColor(context, R.color.accent))
            .setContentTitle(title)
            .setContentText(body)
            .setSubText("$pct%")
            .setProgress(100, pct, false)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
    }

    fun createVerifyingNotification(context: Context, versionName: String): Notification {
        ensureChannels(context)
        val title = "Verifying Update v$versionName"
        val body = "Checking APK SHA-256 checksum and signing certificate…"
        return NotificationCompat.Builder(context, PROGRESS_CHANNEL_ID)
            .setStyle(NotificationCompat.BigTextStyle().setBigContentTitle(title).bigText(body))
            .setSmallIcon(UhSystemIconHelper.notificationSmallIconRes(UhIconId.UH_IC_DOWNLOAD_ONGOING_24))
            .setColor(ContextCompat.getColor(context, R.color.accent))
            .setContentTitle(title)
            .setContentText(body)
            .setSubText("Verifying")
            .setProgress(100, 0, true)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
    }

    fun createInstallingNotification(
        context: Context,
        versionName: String,
        progressPct: Int = -1,
    ): Notification {
        ensureChannels(context)
        val hasProgress = progressPct in 0..100
        val title = "Installing Update v$versionName"
        val body = if (hasProgress) {
            "Installing verified update in the background ($progressPct%)…"
        } else {
            "Installing verified update in the background…"
        }
        return NotificationCompat.Builder(context, PROGRESS_CHANNEL_ID)
            .setStyle(NotificationCompat.BigTextStyle().setBigContentTitle(title).bigText(body))
            .setSmallIcon(UhSystemIconHelper.notificationSmallIconRes(UhIconId.UH_IC_UPDATE_24))
            .setColor(ContextCompat.getColor(context, R.color.accent))
            .setContentTitle(title)
            .setContentText(body)
            .setSubText(if (hasProgress) "$progressPct%" else "Installing")
            .setContentIntent(openSystemUpdateIntent(context, triggerInstall = true))
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setProgress(100, if (hasProgress) progressPct else 0, !hasProgress)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
    }

    fun createReadyNotification(context: Context, versionName: String): Notification {
        ensureChannels(context)
        val title = "Update Ready (v$versionName)"
        val body = "Verified SHA-256 & signature. Tap to finish installing update."
        return NotificationCompat.Builder(context, ALERT_CHANNEL_ID)
            .setStyle(NotificationCompat.BigTextStyle().setBigContentTitle(title).bigText(body).setSummaryText("Ready to install"))
            .setSmallIcon(UhSystemIconHelper.notificationSmallIconRes(UhIconId.UH_IC_DOWNLOAD_COMPLETE_24))
            .setColor(ContextCompat.getColor(context, R.color.accent))
            .setContentTitle(title)
            .setContentText(body)
            .setSubText("Ready to install")
            .setWhen(System.currentTimeMillis())
            .setShowWhen(true)
            .setContentIntent(openSystemUpdateIntent(context, triggerInstall = true))
            .setAutoCancel(true)
            .setOngoing(false)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .addAction(UhSystemIconHelper.notificationAction(context, UhIconId.UH_IC_UPDATE_24, "Install Now", openSystemUpdateIntent(context, triggerInstall = true)))
            .build()
    }

    fun createUpdatedNotification(context: Context, versionName: String): Notification {
        ensureChannels(context)
        val title = "Updated to v$versionName"
        val body = "UH Browser is up to date. Tap to open."
        val openHomeIntent = Intent(context.applicationContext, app.harvester.companion.HomeActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val openPi = PendingIntent.getActivity(
            context.applicationContext,
            9103,
            openHomeIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(context, ALERT_CHANNEL_ID)
            .setSmallIcon(UhSystemIconHelper.notificationSmallIconRes(UhIconId.UH_IC_DOWNLOAD_COMPLETE_24))
            .setColor(ContextCompat.getColor(context, R.color.accent))
            .setContentTitle(title)
            .setContentText(body)
            .setWhen(System.currentTimeMillis())
            .setShowWhen(true)
            .setContentIntent(openPi)
            .setAutoCancel(true)
            .setOngoing(false)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()
    }

    fun createFailedNotification(context: Context, reason: String): Notification {
        ensureChannels(context)
        val title = "System Update Failed"
        return NotificationCompat.Builder(context, ALERT_CHANNEL_ID)
            .setStyle(NotificationCompat.BigTextStyle().setBigContentTitle(title).bigText(reason))
            .setSmallIcon(UhSystemIconHelper.notificationSmallIconRes(UhIconId.UH_IC_DOWNLOAD_FAILED_24))
            .setColor(ContextCompat.getColor(context, R.color.accent))
            .setContentTitle(title)
            .setContentText(reason)
            .setWhen(System.currentTimeMillis())
            .setShowWhen(true)
            .setContentIntent(openSystemUpdateIntent(context, triggerInstall = false))
            .setCategory(NotificationCompat.CATEGORY_ERROR)
            .setAutoCancel(true)
            .setOngoing(false)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .addAction(UhSystemIconHelper.notificationAction(context, UhIconId.AC_IC_ARROW_COUNTER_CLOCKWISE_24, "Retry", serviceActionIntent(context, UhUpdateService.ACTION_RESUME, foreground = true)))
            .addAction(UhSystemIconHelper.notificationAction(context, UhIconId.IC_CLOSE, "Cancel", serviceActionIntent(context, UhUpdateService.ACTION_CANCEL)))
            .build()
    }

    fun cancelProgress(context: Context) {
        ensureChannels(context).cancel(NOTIFICATION_ID)
    }

    fun cancelAll(context: Context) {
        val nm = ensureChannels(context)
        nm.cancel(NOTIFICATION_ID)
        nm.cancel(READY_NOTIFICATION_ID)
    }

    private fun openSystemUpdateIntent(context: Context, triggerInstall: Boolean): PendingIntent {
        val appCtx = context.applicationContext
        val intent = Intent(appCtx, SystemUpdateActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            if (triggerInstall) {
                putExtra(SystemUpdateActivity.EXTRA_TRIGGER_INSTALL, true)
            }
        }
        val code = if (triggerInstall) 9102 else 9101
        return PendingIntent.getActivity(
            appCtx,
            code,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun serviceActionIntent(
        context: Context,
        action: String,
        foreground: Boolean = false,
    ): PendingIntent {
        val appCtx = context.applicationContext
        val intent = Intent(appCtx, UhUpdateService::class.java).apply {
            this.action = action
        }
        val code = (action.hashCode() and 0x7fffffff)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        return if (foreground) {
            PendingIntent.getForegroundService(appCtx, code, intent, flags)
        } else {
            PendingIntent.getService(appCtx, code, intent, flags)
        }
    }
}

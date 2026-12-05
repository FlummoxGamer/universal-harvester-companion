package app.harvester.companion.update

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import app.harvester.companion.R
import app.harvester.companion.core.downloads.UhDefaultFileSizeFormatter
import app.harvester.companion.core.downloads.formatShortEta
import app.harvester.companion.settings.update.SystemUpdateActivity

internal object UhUpdateNotification {

    private const val PROGRESS_CHANNEL_ID = "uh_updates_progress"
    private const val ALERT_CHANNEL_ID = "uh_updates"
    const val NOTIFICATION_ID = 9001
    const val READY_NOTIFICATION_ID = 9002

    @Volatile
    private var channelsCreated = false

    fun ensureChannels(context: Context): NotificationManager {
        val nm: NotificationManager = context.getSystemService()!!
        if (!channelsCreated) {
            val progressChannel = NotificationChannel(
                PROGRESS_CHANNEL_ID,
                "System Update Progress",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "Live progress while downloading application updates"
                setShowBadge(false)
            }
            val alertChannel = NotificationChannel(
                ALERT_CHANNEL_ID,
                "System Updates",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = "Alerts when an update is ready to install or fails"
            }
            nm.createNotificationChannel(progressChannel)
            nm.createNotificationChannel(alertChannel)
            channelsCreated = true
        }
        return nm
    }

    fun createProgressNotification(
        context: Context,
        versionName: String,
        bytesDownloaded: Long,
        totalBytes: Long,
        speedBps: Long?,
        etaSeconds: Long?,
        mirrorLabel: String,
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
            if (hasTotal) "$pct%" else null,
            sizePart,
            speedPart,
            etaPart,
            mirrorLabel.takeIf { it.isNotBlank() && it != "Direct" },
        ).joinToString(" • ")

        val title = "Downloading v$versionName"
        return NotificationCompat.Builder(context, PROGRESS_CHANNEL_ID)
            .setStyle(NotificationCompat.BigTextStyle().setBigContentTitle(title).bigText(summary))
            .setSmallIcon(R.drawable.ic_uh_download_ongoing)
            .setColor(ContextCompat.getColor(context, R.color.accent))
            .setContentTitle(title)
            .setContentText(summary)
            .setContentIntent(openSystemUpdateIntent(context, triggerInstall = false))
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setProgress(100, pct, !hasTotal)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(R.drawable.ic_uh_media_pause, "Pause", serviceActionIntent(context, UhUpdateService.ACTION_PAUSE))
            .addAction(R.drawable.ic_uh_close, "Cancel", serviceActionIntent(context, UhUpdateService.ACTION_CANCEL))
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
        val progressText = if (totalBytes > 0L) {
            "${formatter.formatSizeInBytes(bytesDownloaded)} / ${formatter.formatSizeInBytes(totalBytes)}"
        } else {
            formatter.formatSizeInBytes(bytesDownloaded)
        }
        val body = "$progressText • $reason"
        val title = "Update Paused (v$versionName)"
        return NotificationCompat.Builder(context, PROGRESS_CHANNEL_ID)
            .setStyle(NotificationCompat.BigTextStyle().setBigContentTitle(title).bigText(body))
            .setSmallIcon(R.drawable.ic_uh_file_download)
            .setColor(ContextCompat.getColor(context, R.color.accent))
            .setContentTitle(title)
            .setContentText(body)
            .setContentIntent(openSystemUpdateIntent(context, triggerInstall = false))
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setOngoing(false)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(R.drawable.ic_uh_media_play, "Resume", serviceActionIntent(context, UhUpdateService.ACTION_RESUME, foreground = true))
            .addAction(R.drawable.ic_uh_close, "Cancel", serviceActionIntent(context, UhUpdateService.ACTION_CANCEL))
            .build()
    }

    fun createVerifyingNotification(context: Context, versionName: String): Notification {
        ensureChannels(context)
        return NotificationCompat.Builder(context, PROGRESS_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_uh_download_ongoing)
            .setColor(ContextCompat.getColor(context, R.color.accent))
            .setContentTitle("Verifying v$versionName")
            .setContentText("Checking APK signature and SHA-256 integrity…")
            .setProgress(100, 0, true)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    fun createReadyNotification(context: Context, versionName: String): Notification {
        ensureChannels(context)
        val title = "Update Ready (v$versionName)"
        val body = "Verified and staged. Tap to install UH now."
        return NotificationCompat.Builder(context, ALERT_CHANNEL_ID)
            .setStyle(NotificationCompat.BigTextStyle().setBigContentTitle(title).bigText(body))
            .setSmallIcon(R.drawable.ic_uh_download_complete)
            .setColor(ContextCompat.getColor(context, R.color.accent))
            .setContentTitle(title)
            .setContentText(body)
            .setContentIntent(openSystemUpdateIntent(context, triggerInstall = true))
            .setAutoCancel(true)
            .setOngoing(false)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .addAction(R.drawable.fx_ic_update_24, "Install", openSystemUpdateIntent(context, triggerInstall = true))
            .build()
    }

    fun createFailedNotification(context: Context, reason: String): Notification {
        ensureChannels(context)
        val title = "System Update Failed"
        return NotificationCompat.Builder(context, ALERT_CHANNEL_ID)
            .setStyle(NotificationCompat.BigTextStyle().setBigContentTitle(title).bigText(reason))
            .setSmallIcon(R.drawable.ic_uh_download_failed)
            .setColor(ContextCompat.getColor(context, R.color.accent))
            .setContentTitle(title)
            .setContentText(reason)
            .setContentIntent(openSystemUpdateIntent(context, triggerInstall = false))
            .setCategory(NotificationCompat.CATEGORY_ERROR)
            .setAutoCancel(true)
            .setOngoing(false)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .addAction(R.drawable.ic_uh_retry, "Retry", serviceActionIntent(context, UhUpdateService.ACTION_RESUME, foreground = true))
            .addAction(R.drawable.ic_uh_close, "Cancel", serviceActionIntent(context, UhUpdateService.ACTION_CANCEL))
            .build()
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

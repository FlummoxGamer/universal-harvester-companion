package app.harvester.companion.core.downloads

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat.IMPORTANCE_NONE
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import kotlin.random.Random
import mozilla.components.browser.state.state.content.DownloadState
import mozilla.components.feature.downloads.AbstractFetchDownloadService.Companion.ACTION_CANCEL
import mozilla.components.feature.downloads.AbstractFetchDownloadService.Companion.ACTION_DISMISS
import mozilla.components.feature.downloads.AbstractFetchDownloadService.Companion.ACTION_PAUSE
import mozilla.components.feature.downloads.AbstractFetchDownloadService.Companion.ACTION_RESUME
import mozilla.components.feature.downloads.AbstractFetchDownloadService.Companion.ACTION_TRY_AGAIN
import app.harvester.companion.R
import app.harvester.companion.UHApp
import app.harvester.companion.theme.UhIconId
import app.harvester.companion.theme.UhSystemIconHelper
import app.harvester.companion.utils.truncateMiddle

internal object UhDownloadNotification {

    private const val NOTIFICATION_CHANNEL_ID = "uh_downloads_channel"
    private const val NOTIFICATION_GROUP_KEY = "uh_downloads_group"
    internal const val NOTIFICATION_DOWNLOAD_GROUP_ID = 100
    internal const val PERCENTAGE_MULTIPLIER = 100
    private const val MAX_FILENAME_LENGTH = 25
    @Volatile
    private var channelCreated = false

    internal fun createDownloadGroupNotification(
        context: Context,
        fileSizeFormatter: UhFileSizeFormatter,
        notifications: List<DownloadState>,
        notificationAccentColor: Int,
    ): Notification {
        val allDownloadsHaveFinished = notifications.all { it.status != DownloadState.Status.DOWNLOADING }
        val iconId = if (allDownloadsHaveFinished) UhIconId.UH_IC_DOWNLOAD_COMPLETE_24 else UhIconId.UH_IC_DOWNLOAD_ONGOING_24

        val summaryList = getSummaryList(context, fileSizeFormatter, notifications)
        val summaryLine1 = summaryList.firstOrNull() ?: ""
        val summaryLine2 = if (summaryList.size > 1) summaryList[1] else ""

        return NotificationCompat.Builder(context, ensureChannelExists(context))
            .setSmallIcon(UhSystemIconHelper.notificationIcon(context, iconId))
            .setColor(ContextCompat.getColor(context, notificationAccentColor))
            .setContentTitle(context.getString(R.string.app_name))
            .setContentText(summaryList.joinToString("\n"))
            .setStyle(NotificationCompat.InboxStyle().addLine(summaryLine1).addLine(summaryLine2))
            .setGroup(NOTIFICATION_GROUP_KEY)
            .setGroupSummary(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()
    }

    internal fun notificationIdFor(download: DownloadState): Int {
        val id = download.notificationId ?: download.id.hashCode()
        return if (id == 0 || id == NOTIFICATION_DOWNLOAD_GROUP_ID) {
            (download.id.hashCode() and 0x7fffffff).coerceAtLeast(1000)
        } else {
            id
        }
    }

    fun createOngoingDownloadNotification(
        context: Context,
        downloadState: DownloadState,
        fileSizeFormatter: UhFileSizeFormatter,
        notificationAccentColor: Int,
        downloadEstimator: UhDownloadEstimator,
    ): Notification {
        val isIndeterminate = downloadState.isIndeterminate()
        val percentCopied = downloadState.getPercent() ?: -1
        val fileName = downloadState.fileName?.truncateMiddle(MAX_FILENAME_LENGTH).orEmpty()
        val progressSummary = downloadState.getFormattedProgressWithSpeedAndEta(
            fileSizeFormatter = fileSizeFormatter,
            downloadEstimator = downloadEstimator,
        )

        return NotificationCompat.Builder(context, ensureChannelExists(context))
            .setStyle(NotificationCompat.BigTextStyle().setBigContentTitle(fileName).bigText(progressSummary))
            .setSmallIcon(UhSystemIconHelper.notificationIcon(context, UhIconId.UH_IC_DOWNLOAD_ONGOING_24))
            .setContentTitle(fileName)
            .setContentText(progressSummary)
            .setColor(ContextCompat.getColor(context, notificationAccentColor))
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setProgress(PERCENTAGE_MULTIPLIER, percentCopied, isIndeterminate)
            .setOngoing(true)
            .setWhen(downloadState.createdTime)
            .setOnlyAlertOnce(true)
            .addAction(UhSystemIconHelper.notificationAction(context, UhIconId.UH_IC_MEDIA_PAUSE_24, "Pause", getAction(context, ACTION_PAUSE, downloadState.id)))
            .addAction(UhSystemIconHelper.notificationAction(context, UhIconId.IC_CLOSE, "Cancel", getAction(context, ACTION_CANCEL, downloadState.id)))
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setGroup(NOTIFICATION_GROUP_KEY)
            .build()
    }

    fun createPausedDownloadNotification(
        context: Context,
        downloadState: DownloadState,
        createdTime: Long,
        notificationAccentColor: Int,
    ): Notification {
        val fileName = downloadState.fileName?.truncateMiddle(MAX_FILENAME_LENGTH).orEmpty()
        val waitingForNetwork = (context.applicationContext as? UHApp)
            ?.components
            ?.waitingForNetworkIds
            ?.value
            ?.contains(downloadState.id) == true
        val statusText = if (waitingForNetwork) {
            context.getString(R.string.download_waiting_for_network_status)
        } else {
            context.getString(R.string.mozac_feature_downloads_paused_notification_text)
        }

        return NotificationCompat.Builder(context, ensureChannelExists(context))
            .setSmallIcon(UhSystemIconHelper.notificationIcon(context, UhIconId.UH_IC_FILE_DOWNLOAD_24))
            .setContentTitle(fileName)
            .setContentText(statusText)
            .setColor(ContextCompat.getColor(context, notificationAccentColor))
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setOngoing(false)
            .setWhen(createdTime)
            .setOnlyAlertOnce(true)
            .addAction(UhSystemIconHelper.notificationAction(context, UhIconId.UH_IC_MEDIA_PLAY_24, "Resume", getAction(context, ACTION_RESUME, downloadState.id)))
            .addAction(UhSystemIconHelper.notificationAction(context, UhIconId.IC_CLOSE, "Cancel", getAction(context, ACTION_CANCEL, downloadState.id)))
            .setDeleteIntent(createDismissPendingIntent(context, downloadState.id))
            .setGroup(NOTIFICATION_GROUP_KEY)
            .build()
    }

    fun createDownloadCompletedNotification(
        context: Context,
        downloadState: DownloadState,
        createdTime: Long,
        notificationAccentColor: Int,
        contentIntent: PendingIntent?,
    ): Notification {
        val fileName = downloadState.fileName?.truncateMiddle(MAX_FILENAME_LENGTH).orEmpty()

        val builder = NotificationCompat.Builder(context, ensureChannelExists(context))
            .setSmallIcon(UhSystemIconHelper.notificationIcon(context, UhIconId.UH_IC_DOWNLOAD_COMPLETE_24))
            .setContentTitle(fileName)
            .setWhen(createdTime)
            .setOnlyAlertOnce(true)
            .setContentText(context.getString(R.string.mozac_feature_downloads_completed_notification_text2))
            .setColor(ContextCompat.getColor(context, notificationAccentColor))
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setAutoCancel(true)
            .setDeleteIntent(createDismissPendingIntent(context, downloadState.id))
            .setGroup(NOTIFICATION_GROUP_KEY)
        if (contentIntent != null) {
            builder.setContentIntent(contentIntent)
        }
        return builder.build()
    }

    fun createDownloadFailedNotification(
        context: Context,
        downloadState: DownloadState,
        createdTime: Long,
        notificationAccentColor: Int,
    ): Notification {
        val fileName = downloadState.fileName?.truncateMiddle(MAX_FILENAME_LENGTH).orEmpty()

        return NotificationCompat.Builder(context, ensureChannelExists(context))
            .setSmallIcon(UhSystemIconHelper.notificationIcon(context, UhIconId.UH_IC_DOWNLOAD_FAILED_24))
            .setContentTitle(fileName)
            .setContentText(context.getString(R.string.mozac_feature_downloads_failed_notification_text2))
            .setColor(ContextCompat.getColor(context, notificationAccentColor))
            .setCategory(NotificationCompat.CATEGORY_ERROR)
            .addAction(UhSystemIconHelper.notificationAction(context, UhIconId.AC_IC_ARROW_COUNTER_CLOCKWISE_24, "Try Again", getAction(context, ACTION_TRY_AGAIN, downloadState.id)))
            .addAction(UhSystemIconHelper.notificationAction(context, UhIconId.IC_CLOSE, "Cancel", getAction(context, ACTION_CANCEL, downloadState.id)))
            .setWhen(createdTime)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setDeleteIntent(createDismissPendingIntent(context, downloadState.id))
            .setGroup(NOTIFICATION_GROUP_KEY)
            .build()
    }

    internal fun getSummaryList(
        context: Context,
        fileSizeFormatter: UhFileSizeFormatter,
        notifications: List<DownloadState>,
    ): List<String> {
        return notifications.take(2).map { downloadState ->
            val fileName = downloadState.fileName.orEmpty().truncateMiddle(MAX_FILENAME_LENGTH)
            "$fileName ${downloadState.getStatusDescription(context, fileSizeFormatter)}"
        }
    }

    fun isChannelEnabled(context: Context): Boolean {
        val notificationManager: NotificationManager = context.applicationContext.getSystemService() ?: return false
        if (!notificationManager.areNotificationsEnabled()) return false
        val channel = notificationManager.getNotificationChannel(ensureChannelExists(context)) ?: return true
        return channel.importance != IMPORTANCE_NONE
    }

    private fun ensureChannelExists(context: Context): String {
        if (!channelCreated) {
            val notificationManager: NotificationManager? = context.applicationContext.getSystemService()
            if (notificationManager != null) {
                val channel = NotificationChannel(NOTIFICATION_CHANNEL_ID, "Downloads", NotificationManager.IMPORTANCE_LOW)
                notificationManager.createNotificationChannel(channel)
                channelCreated = true
            }
        }
        return NOTIFICATION_CHANNEL_ID
    }

    private fun getAction(context: Context, action: String, downloadStateId: String): PendingIntent {
        val appCtx = context.applicationContext
        if (action == ACTION_RESUME || action == ACTION_TRY_AGAIN || action == ACTION_PAUSE || action == ACTION_CANCEL) {
            val serviceIntent = Intent(appCtx, UhDownloadService::class.java).apply {
                this.action = action
                putExtra("downloadId", downloadStateId)
                putExtra(android.app.DownloadManager.EXTRA_DOWNLOAD_ID, downloadStateId)
                putExtra("INTENT_EXTRA_DOWNLOAD_ID", downloadStateId)
            }
            val requestCode = (downloadStateId.hashCode() xor action.hashCode()) and 0x7fffffff
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            return if (action == ACTION_RESUME || action == ACTION_TRY_AGAIN) {
                PendingIntent.getForegroundService(appCtx, requestCode, serviceIntent, flags)
            } else {
                PendingIntent.getService(appCtx, requestCode, serviceIntent, flags)
            }
        }
        val intent = Intent(action).apply {
            setPackage(appCtx.packageName)
            putExtra("downloadId", downloadStateId)
            putExtra(android.app.DownloadManager.EXTRA_DOWNLOAD_ID, downloadStateId)
            putExtra("INTENT_EXTRA_DOWNLOAD_ID", downloadStateId)
        }
        return PendingIntent.getBroadcast(
            appCtx,
            Random.nextInt(),
            intent,
            PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun createDismissPendingIntent(context: Context, downloadStateId: String): PendingIntent {
        return getAction(context, ACTION_DISMISS, downloadStateId)
    }
}

private fun DownloadState.getPercent(): Int? {
    val total = contentLength?.takeIf { it > 0L } ?: return progress?.let { (UhDownloadNotification.PERCENTAGE_MULTIPLIER * it).toInt() }
    return ((currentBytesCopied.toDouble() / total.toDouble()) * UhDownloadNotification.PERCENTAGE_MULTIPLIER)
        .toInt()
        .coerceIn(0, 100)
}

internal fun DownloadState.getProgress(fileSizeFormatter: UhFileSizeFormatter): String {
    val total = contentLength?.takeIf { it > 0L }
    return if (total == null) {
        fileSizeFormatter.formatSizeInBytes(currentBytesCopied)
    } else {
        "${fileSizeFormatter.formatSizeInBytes(currentBytesCopied)} / ${fileSizeFormatter.formatSizeInBytes(total)}"
    }
}

internal fun DownloadState.getFormattedProgressWithSpeedAndEta(
    fileSizeFormatter: UhFileSizeFormatter,
    downloadEstimator: UhDownloadEstimator,
): String {
    val baseProgress = getProgress(fileSizeFormatter)
    val speedBps = downloadEstimator.currentSpeedBytesPerSec(
        downloadId = id,
        startTime = createdTime,
        bytesDownloaded = currentBytesCopied,
    )
    val speedPart = speedBps?.takeIf { it > 0L }?.let { "${fileSizeFormatter.formatSizeInBytes(it)}/s" }
    val total = contentLength?.takeIf { it > 0L }
    val etaPart = if (total != null) {
        downloadEstimator.estimatedRemainingTime(
            downloadId = id,
            startTime = createdTime,
            bytesDownloaded = currentBytesCopied,
            totalBytes = total,
        )?.let { secs -> formatShortEta(secs) }
    } else {
        null
    }
    return listOfNotNull(baseProgress, speedPart, etaPart).joinToString(" • ")
}

internal fun formatShortEta(seconds: Long): String {
    val s = seconds.coerceAtLeast(1L)
    return when {
        s < 60L -> "${s}s left"
        s < 3600L -> {
            val m = s / 60L
            val remS = s % 60L
            if (remS == 0L) "${m}m left" else "${m}m ${remS}s left"
        }
        else -> {
            val h = s / 3600L
            val remM = (s % 3600L) / 60L
            if (remM == 0L) "${h}h left" else "${h}h ${remM}m left"
        }
    }
}

private fun DownloadState.isIndeterminate(): Boolean = contentLength == null || contentLength == 0L

internal fun DownloadState.getStatusDescription(
    context: Context,
    fileSizeFormatter: UhFileSizeFormatter,
): String {
    val waitingForNetwork = (context.applicationContext as? UHApp)
        ?.components
        ?.waitingForNetworkIds
        ?.value
        ?.contains(this.id) == true
    return when (this.status) {
        DownloadState.Status.DOWNLOADING -> getProgress(fileSizeFormatter)
        DownloadState.Status.PAUSED -> if (waitingForNetwork) "Waiting for network" else "Paused"
        DownloadState.Status.COMPLETED -> "Complete"
        DownloadState.Status.FAILED -> if (waitingForNetwork) "Waiting for network" else "Failed"
        DownloadState.Status.CANCELLED, DownloadState.Status.INITIATED -> ""
    }
}

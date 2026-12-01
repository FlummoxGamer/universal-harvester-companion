package app.harvester.companion.core.downloads

import android.app.DownloadManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat.IMPORTANCE_NONE
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.content.getSystemService
import app.harvester.companion.R
import app.harvester.companion.UHApp
import app.harvester.companion.utils.truncateMiddle
import mozilla.components.browser.state.state.content.DownloadState
import mozilla.components.support.utils.DownloadFileUtils
import java.io.File

internal object UhDownloadNotification {

    private const val NOTIFICATION_CHANNEL_ID = "uh_downloads_channel"
    private const val NOTIFICATION_GROUP_KEY = "uh_downloads_group"
    internal const val NOTIFICATION_DOWNLOAD_GROUP_ID = 100
    internal const val PERCENTAGE_MULTIPLIER = 100
    private const val MAX_FILENAME_LENGTH = 28

    fun createOngoingDownloadNotification(
        context: Context,
        downloadState: DownloadState,
        fileSizeFormatter: UhFileSizeFormatter,
        notificationAccentColor: Int,
        metrics: TransferMetrics? = null,
    ): Notification {
        val isIndeterminate = downloadState.isIndeterminate() ||
            metrics?.stage == TransferStage.CONNECTING ||
            metrics?.stage == TransferStage.MERGING ||
            metrics?.stage == TransferStage.RETRYING
        val percentCopied = downloadState.getPercent() ?: 0
        val fileName = downloadState.fileName?.truncateMiddle(MAX_FILENAME_LENGTH).orEmpty()
        val contentText = buildOngoingSubtitle(downloadState, fileSizeFormatter, metrics)

        return NotificationCompat.Builder(context, ensureChannelExists(context))
            .setStyle(NotificationCompat.BigTextStyle().setBigContentTitle(fileName).bigText(contentText))
            .setSmallIcon(R.drawable.ic_uh_download_ongoing)
            .setContentTitle(fileName)
            .setContentText(contentText)
            .setColor(ContextCompat.getColor(context, notificationAccentColor))
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setProgress(PERCENTAGE_MULTIPLIER, percentCopied, isIndeterminate)
            .setOngoing(true)
            .setWhen(downloadState.createdTime)
            .setOnlyAlertOnce(true)
            .addAction(
                R.drawable.ic_uh_media_pause,
                "Pause",
                serviceActionIntent(context, UhDownloadService.ACTION_UH_PAUSE, downloadState.id),
            )
            .addAction(
                R.drawable.ic_uh_close,
                "Cancel",
                serviceActionIntent(context, UhDownloadService.ACTION_UH_CANCEL, downloadState.id),
            )
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setGroup(NOTIFICATION_GROUP_KEY)
            .build()
    }

    fun createPausedDownloadNotification(
        context: Context,
        downloadState: DownloadState,
        fileSizeFormatter: UhFileSizeFormatter,
        createdTime: Long,
        notificationAccentColor: Int,
        waitingForNetworkOverride: Boolean? = null,
    ): Notification {
        val fileName = downloadState.fileName?.truncateMiddle(MAX_FILENAME_LENGTH).orEmpty()
        val waitingForNetwork = waitingForNetworkOverride ?: (
            UhDownloadTransferState.isWaitingForNetwork(downloadState.id) ||
                (context.applicationContext as? UHApp)
                    ?.components
                    ?.waitingForNetworkIds
                    ?.value
                    ?.contains(downloadState.id) == true
            )
        val statusPrefix = if (waitingForNetwork) {
            context.getString(R.string.download_waiting_for_network_status)
        } else {
            context.getString(R.string.mozac_feature_downloads_paused_notification_text)
        }
        val progressText = downloadState.getProgress(fileSizeFormatter)
        val bodyText = if (progressText.isNotBlank()) "$statusPrefix • $progressText" else statusPrefix
        val percent = downloadState.getPercent()

        val builder = NotificationCompat.Builder(context, ensureChannelExists(context))
            .setSmallIcon(R.drawable.ic_uh_file_download)
            .setContentTitle(fileName)
            .setContentText(bodyText)
            .setColor(ContextCompat.getColor(context, notificationAccentColor))
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setOngoing(waitingForNetwork)
            .setWhen(createdTime)
            .setOnlyAlertOnce(true)
            .addAction(
                R.drawable.ic_uh_media_play,
                "Resume",
                serviceActionIntent(context, UhDownloadService.ACTION_UH_RESUME, downloadState.id),
            )
            .addAction(
                R.drawable.ic_uh_close,
                "Cancel",
                serviceActionIntent(context, UhDownloadService.ACTION_UH_CANCEL, downloadState.id),
            )
            .setDeleteIntent(serviceActionIntent(context, UhDownloadService.ACTION_UH_DISMISS, downloadState.id))
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setGroup(NOTIFICATION_GROUP_KEY)

        if (percent != null && !downloadState.isIndeterminate()) {
            builder.setProgress(PERCENTAGE_MULTIPLIER, percent, false)
        }
        return builder.build()
    }

    fun createDownloadCompletedNotification(
        context: Context,
        downloadState: DownloadState,
        fileSizeFormatter: UhFileSizeFormatter,
        createdTime: Long,
        notificationAccentColor: Int,
        @Suppress("UNUSED_PARAMETER") downloadFileUtils: DownloadFileUtils,
        contentIntent: PendingIntent? = null,
    ): Notification {
        val fileName = downloadState.fileName?.truncateMiddle(MAX_FILENAME_LENGTH).orEmpty()
        val sizeBytes = downloadState.contentLength?.takeIf { it > 0L } ?: downloadState.currentBytesCopied
        val completeLabel = context.getString(R.string.mozac_feature_downloads_completed_notification_text2)
        val bodyText = if (sizeBytes > 0L) {
            "$completeLabel • ${fileSizeFormatter.formatSizeInBytes(sizeBytes)}"
        } else {
            completeLabel
        }

        val resolvedContentIntent = contentIntent ?: buildOpenFilePendingIntent(context, downloadState)

        val builder = NotificationCompat.Builder(context, ensureChannelExists(context))
            .setSmallIcon(R.drawable.ic_uh_download_complete)
            .setContentTitle(fileName)
            .setContentText(bodyText)
            .setWhen(createdTime)
            .setOnlyAlertOnce(true)
            .setColor(ContextCompat.getColor(context, notificationAccentColor))
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setAutoCancel(true)
            .setDeleteIntent(serviceActionIntent(context, UhDownloadService.ACTION_UH_DISMISS, downloadState.id))
            .setGroup(NOTIFICATION_GROUP_KEY)
        if (resolvedContentIntent != null) {
            builder.setContentIntent(resolvedContentIntent)
        }
        return builder.build()
    }

    fun createDownloadFailedNotification(
        context: Context,
        downloadState: DownloadState,
        createdTime: Long,
        notificationAccentColor: Int,
        errorReason: String? = null,
    ): Notification {
        val fileName = downloadState.fileName?.truncateMiddle(MAX_FILENAME_LENGTH).orEmpty()
        val baseLabel = context.getString(R.string.mozac_feature_downloads_failed_notification_text2)
        val bodyText = if (!errorReason.isNullOrBlank()) "$baseLabel • $errorReason" else baseLabel

        return NotificationCompat.Builder(context, ensureChannelExists(context))
            .setSmallIcon(R.drawable.ic_uh_download_failed)
            .setContentTitle(fileName)
            .setContentText(bodyText)
            .setColor(ContextCompat.getColor(context, notificationAccentColor))
            .setCategory(NotificationCompat.CATEGORY_ERROR)
            .addAction(
                R.drawable.ic_uh_retry,
                "Try Again",
                serviceActionIntent(context, UhDownloadService.ACTION_UH_RETRY, downloadState.id),
            )
            .addAction(
                R.drawable.ic_uh_close,
                "Cancel",
                serviceActionIntent(context, UhDownloadService.ACTION_UH_CANCEL, downloadState.id),
            )
            .setWhen(createdTime)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setDeleteIntent(serviceActionIntent(context, UhDownloadService.ACTION_UH_DISMISS, downloadState.id))
            .setGroup(NOTIFICATION_GROUP_KEY)
            .build()
    }

    fun isChannelEnabled(context: Context): Boolean {
        val notificationManager: NotificationManager = context.getSystemService() ?: return false
        if (!notificationManager.areNotificationsEnabled()) return false
        val channel = notificationManager.getNotificationChannel(ensureChannelExists(context))
        return channel?.importance != IMPORTANCE_NONE
    }

    private fun buildOngoingSubtitle(
        downloadState: DownloadState,
        fileSizeFormatter: UhFileSizeFormatter,
        metrics: TransferMetrics?,
    ): String {
        if (metrics != null) {
            when (metrics.stage) {
                TransferStage.CONNECTING -> return "Connecting…"
                TransferStage.RETRYING -> return metrics.statusDetail ?: "Retrying…"
                TransferStage.MERGING -> return metrics.statusDetail ?: "Finalizing file…"
                else -> {}
            }
        }
        val parts = ArrayList<String>(4)
        parts.add(downloadState.getProgress(fileSizeFormatter))
        val speedStr = UhDownloadTransferState.formatSpeed(metrics?.speedBytesPerSec ?: 0L)
        if (speedStr.isNotBlank()) parts.add(speedStr)
        val etaStr = UhDownloadTransferState.formatEta(metrics?.etaSeconds)
        if (etaStr.isNotBlank()) parts.add(etaStr)
        if ((metrics?.activeParts ?: 1) > 1) {
            parts.add("${metrics!!.activeParts} parts")
        }
        return parts.joinToString(" • ")
    }

    private fun buildOpenFilePendingIntent(context: Context, downloadState: DownloadState): PendingIntent? {
        return try {
            val fileName = downloadState.fileName ?: return null
            val mimeType = downloadState.contentType?.ifBlank { null } ?: "*/*"
            val uri = if (downloadState.directoryPath.startsWith("content://")) {
                DownloadLocationResolver.findSafFileUri(context, downloadState.directoryPath, fileName)
            } else {
                val file = File(downloadState.directoryPath, fileName)
                if (file.exists()) {
                    FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                } else {
                    null
                }
            } ?: return null

            val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mimeType)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            PendingIntent.getActivity(
                context.applicationContext,
                ("open_" + downloadState.id).hashCode(),
                viewIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun ensureChannelExists(context: Context): String {
        val notificationManager: NotificationManager = context.getSystemService()!!
        val channel = NotificationChannel(NOTIFICATION_CHANNEL_ID, "Downloads", NotificationManager.IMPORTANCE_LOW)
        notificationManager.createNotificationChannel(channel)
        return NOTIFICATION_CHANNEL_ID
    }

    private fun serviceActionIntent(context: Context, action: String, downloadStateId: String): PendingIntent {
        val appCtx = context.applicationContext
        val intent = Intent(appCtx, UhDownloadService::class.java).apply {
            this.action = action
            putExtra("downloadId", downloadStateId)
            putExtra(DownloadManager.EXTRA_DOWNLOAD_ID, downloadStateId)
            putExtra("INTENT_EXTRA_DOWNLOAD_ID", downloadStateId)
        }
        val requestCode = ("$action:$downloadStateId").hashCode()
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val needsForeground = action == UhDownloadService.ACTION_UH_RESUME ||
            action == UhDownloadService.ACTION_UH_RETRY
        return if (needsForeground && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            PendingIntent.getForegroundService(appCtx, requestCode, intent, flags)
        } else {
            PendingIntent.getService(appCtx, requestCode, intent, flags)
        }
    }
}

private fun DownloadState.getPercent(): Int? {
    val total = contentLength?.takeIf { it > 0L }
        ?: return progress?.let { (UhDownloadNotification.PERCENTAGE_MULTIPLIER * it).toInt() }
    return ((currentBytesCopied.toDouble() / total.toDouble()) * UhDownloadNotification.PERCENTAGE_MULTIPLIER)
        .toInt()
        .coerceIn(0, 100)
}

internal fun DownloadState.getProgress(fileSizeFormatter: UhFileSizeFormatter): String {
    return if (isIndeterminate()) {
        fileSizeFormatter.formatSizeInBytes(currentBytesCopied)
    } else {
        "${fileSizeFormatter.formatSizeInBytes(currentBytesCopied)} / ${fileSizeFormatter.formatSizeInBytes(contentLength!!)}"
    }
}

private fun DownloadState.isIndeterminate(): Boolean = contentLength == null || contentLength == 0L

package app.harvester.companion.core.downloads

import android.app.DownloadManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.content.ContextCompat
import app.harvester.companion.R
import app.harvester.companion.UHApp
import mozilla.components.browser.state.state.content.DownloadState
import mozilla.components.browser.state.store.BrowserStore
import mozilla.components.concept.fetch.Client
import mozilla.components.feature.downloads.AbstractFetchDownloadService
import mozilla.components.feature.downloads.DefaultPackageNameProvider
import mozilla.components.feature.downloads.DownloadEstimator
import mozilla.components.feature.downloads.FileSizeFormatter
import mozilla.components.feature.downloads.PackageNameProvider
import mozilla.components.feature.downloads.filewriter.DownloadFileWriter
import mozilla.components.support.base.android.NotificationsDelegate
import mozilla.components.support.utils.DefaultDownloadFileUtils
import mozilla.components.support.utils.DownloadFileUtils

/**
 * Single foreground owner for all browser downloads.
 * Retains AbstractFetchDownloadService inheritance solely for manager type compatibility
 * while handling 100% of transfer, retry, network-standby, and notification logic directly.
 */
class UhDownloadService : AbstractFetchDownloadService() {

    companion object {
        const val ACTION_UH_START = "app.harvester.companion.downloads.START"
        const val ACTION_UH_PAUSE = "app.harvester.companion.downloads.PAUSE"
        const val ACTION_UH_RESUME = "app.harvester.companion.downloads.RESUME"
        const val ACTION_UH_RETRY = "app.harvester.companion.downloads.RETRY"
        const val ACTION_UH_CANCEL = "app.harvester.companion.downloads.CANCEL"
        const val ACTION_UH_DISMISS = "app.harvester.companion.downloads.DISMISS"
        const val ACTION_UH_PAUSE_ALL = "app.harvester.companion.downloads.PAUSE_ALL"
        const val ACTION_UH_RESUME_ALL = "app.harvester.companion.downloads.RESUME_ALL"
        const val ACTION_UH_NETWORK_LOST = "app.harvester.companion.downloads.NETWORK_LOST"
        const val ACTION_UH_NETWORK_AVAILABLE = "app.harvester.companion.downloads.NETWORK_AVAILABLE"

        fun dispatchAction(
            context: Context,
            action: String,
            downloadId: String? = null,
            useForeground: Boolean = false,
        ) {
            val appCtx = context.applicationContext
            val intent = Intent(appCtx, UhDownloadService::class.java).apply {
                this.action = action
                if (!downloadId.isNullOrBlank()) {
                    putExtra("downloadId", downloadId)
                    putExtra(DownloadManager.EXTRA_DOWNLOAD_ID, downloadId)
                    putExtra("INTENT_EXTRA_DOWNLOAD_ID", downloadId)
                }
            }
            try {
                if (useForeground) {
                    ContextCompat.startForegroundService(appCtx, intent)
                } else {
                    appCtx.startService(intent)
                }
            } catch (_: Exception) {
                try {
                    ContextCompat.startForegroundService(appCtx, intent)
                } catch (_: Exception) {}
            }
        }
    }

    override val httpClient: Client by lazy { (application as UHApp).components.client }
    override val store: BrowserStore by lazy { (application as UHApp).components.store }
    override val style: Style by lazy { Style(R.color.accent) }
    override val notificationsDelegate: NotificationsDelegate by lazy { (application as UHApp).components.notificationsDelegate }
    override val fileSizeFormatter: FileSizeFormatter by lazy { (application as UHApp).components.fileSizeFormatter }
    override val downloadEstimator: DownloadEstimator by lazy { (application as UHApp).components.downloadEstimator }
    override val packageNameProvider: PackageNameProvider by lazy { DefaultPackageNameProvider(applicationContext) }
    override val downloadFileUtils: DownloadFileUtils by lazy {
        DefaultDownloadFileUtils(
            context = applicationContext,
            downloadLocation = { DownloadLocationResolver.resolveTargetDirectory(applicationContext) },
        )
    }
    private val uhFileWriter by lazy { UhDownloadFileWriter(applicationContext) }
    override val downloadFileWriter: DownloadFileWriter by lazy { uhFileWriter }
    private val uhFormatter by lazy { UhDefaultFileSizeFormatter(applicationContext) }

    @Volatile
    private var foregroundNotifId: Int? = null

    private val transferEngine by lazy {
        UhDownloadTransferEngine(
            context = applicationContext,
            store = store,
            httpClient = httpClient,
            components = (application as UHApp).components,
            fileWriter = uhFileWriter,
            onStateChanged = { download, metrics, promoteForeground ->
                postDownloadNotification(download, metrics, promoteForeground)
            },
            onNotificationCancel = { download ->
                cancelNotificationFor(download)
            },
            onIdleCheck = {
                releaseForegroundIfIdle()
            },
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        val downloadId = intent?.getStringExtra("downloadId")
            ?: intent?.getStringExtra(DownloadManager.EXTRA_DOWNLOAD_ID)
            ?: intent?.getStringExtra("INTENT_EXTRA_DOWNLOAD_ID")

        when (action) {
            ACTION_UH_PAUSE_ALL -> {
                transferEngine.pauseAll()
            }
            ACTION_UH_RESUME_ALL -> {
                promotePlaceholderForegroundIfNeeded(downloadId)
                transferEngine.resumeAll()
            }
            ACTION_UH_NETWORK_LOST -> {
                transferEngine.onNetworkLost()
            }
            ACTION_UH_NETWORK_AVAILABLE -> {
                transferEngine.onNetworkAvailable()
            }
            ACTION_UH_PAUSE, ACTION_PAUSE -> {
                if (!downloadId.isNullOrBlank()) transferEngine.pause(downloadId, waitingForNetwork = false)
            }
            ACTION_UH_RESUME, ACTION_RESUME -> {
                if (!downloadId.isNullOrBlank()) {
                    promotePlaceholderForegroundIfNeeded(downloadId)
                    transferEngine.startOrResume(downloadId, isManualRetry = false)
                }
            }
            ACTION_UH_RETRY, ACTION_TRY_AGAIN -> {
                if (!downloadId.isNullOrBlank()) {
                    promotePlaceholderForegroundIfNeeded(downloadId)
                    transferEngine.startOrResume(downloadId, isManualRetry = true)
                }
            }
            ACTION_UH_CANCEL, ACTION_CANCEL -> {
                if (!downloadId.isNullOrBlank()) transferEngine.cancel(downloadId)
            }
            ACTION_UH_DISMISS, ACTION_DISMISS, ACTION_REMOVE_PRIVATE_DOWNLOAD -> {
                if (!downloadId.isNullOrBlank()) {
                    store.state.downloads[downloadId]?.let { cancelNotificationFor(it) }
                }
                releaseForegroundIfIdle()
            }
            ACTION_UH_START, null -> {
                if (!downloadId.isNullOrBlank()) {
                    promotePlaceholderForegroundIfNeeded(downloadId)
                    transferEngine.startOrResume(downloadId, isManualRetry = false)
                } else {
                    releaseForegroundIfIdle()
                }
            }
            else -> {
                releaseForegroundIfIdle()
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        transferEngine.destroy()
        super.onDestroy()
    }

    private fun promotePlaceholderForegroundIfNeeded(downloadId: String?) {
        val target = downloadId?.let { store.state.downloads[it] }
            ?: store.state.downloads.values.firstOrNull {
                it.status == DownloadState.Status.DOWNLOADING ||
                    it.status == DownloadState.Status.INITIATED ||
                    it.status == DownloadState.Status.PAUSED
            } ?: return
        val metrics = UhDownloadTransferState.get(target.id)
            ?: TransferMetrics(downloadId = target.id, stage = TransferStage.CONNECTING)
        postDownloadNotification(target.copy(status = DownloadState.Status.DOWNLOADING), metrics, promoteForeground = true)
    }

    private fun notificationIdFor(download: DownloadState): Int {
        val id = download.notificationId ?: download.id.hashCode()
        return if (id == 0 || id == UhDownloadNotification.NOTIFICATION_DOWNLOAD_GROUP_ID) {
            (download.id.hashCode() and 0x7fffffff).coerceAtLeast(1000)
        } else {
            id
        }
    }

    private fun postDownloadNotification(
        download: DownloadState,
        metrics: TransferMetrics,
        promoteForeground: Boolean,
    ) {
        val notifId = notificationIdFor(download)
        val waitingForNet = metrics.stage == TransferStage.WAITING_FOR_NETWORK
        val notification = when {
            waitingForNet -> UhDownloadNotification.createPausedDownloadNotification(
                context = applicationContext,
                downloadState = download,
                fileSizeFormatter = uhFormatter,
                createdTime = download.createdTime,
                notificationAccentColor = R.color.accent,
                waitingForNetworkOverride = true,
            )
            download.status == DownloadState.Status.DOWNLOADING || download.status == DownloadState.Status.INITIATED -> {
                UhDownloadNotification.createOngoingDownloadNotification(
                    context = applicationContext,
                    downloadState = download,
                    fileSizeFormatter = uhFormatter,
                    notificationAccentColor = R.color.accent,
                    metrics = metrics,
                )
            }
            download.status == DownloadState.Status.PAUSED -> {
                UhDownloadNotification.createPausedDownloadNotification(
                    context = applicationContext,
                    downloadState = download,
                    fileSizeFormatter = uhFormatter,
                    createdTime = download.createdTime,
                    notificationAccentColor = R.color.accent,
                    waitingForNetworkOverride = false,
                )
            }
            download.status == DownloadState.Status.COMPLETED -> {
                UhDownloadNotification.createDownloadCompletedNotification(
                    context = applicationContext,
                    downloadState = download,
                    fileSizeFormatter = uhFormatter,
                    createdTime = download.createdTime,
                    notificationAccentColor = R.color.accent,
                    downloadFileUtils = downloadFileUtils,
                )
            }
            download.status == DownloadState.Status.FAILED -> {
                UhDownloadNotification.createDownloadFailedNotification(
                    context = applicationContext,
                    downloadState = download,
                    createdTime = download.createdTime,
                    notificationAccentColor = R.color.accent,
                    errorReason = metrics.errorReason,
                )
            }
            else -> return
        }

        val isOngoing = download.status == DownloadState.Status.DOWNLOADING ||
            download.status == DownloadState.Status.INITIATED

        if (isOngoing && (promoteForeground || foregroundNotifId == null)) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    startForeground(notifId, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
                } else {
                    startForeground(notifId, notification)
                }
                foregroundNotifId = notifId
                return
            } catch (_: Exception) {}
        }

        if (!isOngoing && foregroundNotifId == notifId) {
            try {
                stopForeground(STOP_FOREGROUND_DETACH)
            } catch (_: Exception) {}
            foregroundNotifId = null
        }

        notificationsDelegate.notify(notificationId = notifId, notification = notification)
    }

    private fun cancelNotificationFor(download: DownloadState) {
        val notifId = notificationIdFor(download)
        if (foregroundNotifId == notifId) {
            try {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } catch (_: Exception) {}
            foregroundNotifId = null
        }
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            nm?.cancel(notifId)
        } catch (_: Exception) {}
    }

    private fun releaseForegroundIfIdle() {
        if (!transferEngine.hasActiveJobs()) {
            if (foregroundNotifId != null) {
                try {
                    stopForeground(STOP_FOREGROUND_DETACH)
                } catch (_: Exception) {}
                foregroundNotifId = null
            }
            stopSelf()
        }
    }
}

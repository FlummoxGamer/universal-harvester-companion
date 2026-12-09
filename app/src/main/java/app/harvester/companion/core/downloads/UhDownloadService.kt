package app.harvester.companion.core.downloads

import android.app.DownloadManager
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import app.harvester.companion.R
import app.harvester.companion.UHApp
import mozilla.components.browser.state.action.DownloadAction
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
 * Foreground download service host.
 * Routes HTTP/HTTPS downloads (fresh starts, resumes, retries, adopted partials)
 * through [UhByteRangeDownloadWorker] backed by OkHttp, avoiding GeckoView session stream drops.
 */
class UhDownloadService : AbstractFetchDownloadService() {
    override val httpClient: Client by lazy { (application as UHApp).components.client }
    override val store: BrowserStore by lazy { (application as UHApp).components.store }
    override val style: Style by lazy { Style(R.color.accent) }
    override val notificationsDelegate: NotificationsDelegate by lazy { (application as UHApp).components.notificationsDelegate }
    override val fileSizeFormatter: FileSizeFormatter by lazy { (application as UHApp).components.fileSizeFormatter }
    override val downloadEstimator: DownloadEstimator by lazy { (application as UHApp).components.downloadEstimator }
    override val packageNameProvider: PackageNameProvider by lazy {
        DefaultPackageNameProvider(applicationContext)
    }
    override val downloadFileUtils: DownloadFileUtils by lazy {
        DefaultDownloadFileUtils(
            context = applicationContext,
            downloadLocation = {
                DownloadLocationResolver.resolveTargetDirectory(applicationContext)
            },
        )
    }

    private val uhFormatter by lazy { UhDefaultFileSizeFormatter(applicationContext) }
    private val uhEstimator by lazy { (application as UHApp).components.uhDownloadEstimator }
    private val uhWriter by lazy { UhDownloadFileWriter(applicationContext) }
    private val byteRangeWorker by lazy {
        val components = (application as UHApp).components
        UhByteRangeDownloadWorker(
            context = applicationContext,
            store = store,
            networkCoordinator = components.downloadNetworkCoordinator,
            uhWriter = uhWriter,
            uhEstimator = uhEstimator,
            onPostNotification = { dl, fg -> postNotification(dl, fg) },
            onDetachForeground = { detachForegroundSafely() },
        )
    }

    override val downloadFileWriter: DownloadFileWriter
        get() = uhWriter

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val downloadId = intent?.getStringExtra("downloadId")
            ?: intent?.getStringExtra(DownloadManager.EXTRA_DOWNLOAD_ID)
            ?: intent?.getStringExtra("INTENT_EXTRA_DOWNLOAD_ID")

        val action = intent?.action
        if (!downloadId.isNullOrBlank()) {
            intent?.putExtra(DownloadManager.EXTRA_DOWNLOAD_ID, downloadId)
            val download = store.state.downloads[downloadId]
            val components = (application as UHApp).components

            when (action) {
                ACTION_PAUSE -> {
                    byteRangeWorker.cancelActiveTransfer(downloadId, clearMetadata = false)
                    sendParentControlBroadcast(ACTION_PAUSE, downloadId)
                    if (download != null) {
                        val pausedState = download.copy(status = DownloadState.Status.PAUSED)
                        store.dispatch(DownloadAction.UpdateDownloadAction(pausedState))
                        detachForegroundSafely()
                        postNotification(pausedState, isForeground = false)
                    }
                    return START_NOT_STICKY
                }
                ACTION_CANCEL -> {
                    byteRangeWorker.cancelActiveTransfer(downloadId, clearMetadata = true)
                    components.clearWaitingForNetwork(downloadId)
                    sendParentControlBroadcast(ACTION_CANCEL, downloadId)
                    if (download != null) {
                        val cancelledState = download.copy(status = DownloadState.Status.CANCELLED)
                        store.dispatch(DownloadAction.UpdateDownloadAction(cancelledState))
                        notificationsDelegate.notificationManagerCompat.cancel(notificationIdFor(download))
                    }
                    detachForegroundSafely()
                    return START_NOT_STICKY
                }
                ACTION_RESUME, ACTION_TRY_AGAIN -> {
                    if (download != null && isHttpUrl(download.url)) {
                        if (byteRangeWorker.isActive(downloadId)) {
                            return START_STICKY
                        }
                        components.clearWaitingForNetwork(downloadId)
                        runCatching { download.response?.close() }
                        val ongoingPreview = download.copy(response = null, status = DownloadState.Status.DOWNLOADING)
                        postNotification(ongoingPreview, isForeground = true)
                        byteRangeWorker.startOrResume(downloadId, isFreshStart = false)
                        return START_STICKY
                    }
                }
                null -> {
                    if (download != null && isHttpUrl(download.url)) {
                        if (byteRangeWorker.isActive(downloadId)) {
                            return START_STICKY
                        }
                        components.clearWaitingForNetwork(downloadId)
                        runCatching { download.response?.close() }
                        val startingState = download.copy(response = null, status = DownloadState.Status.DOWNLOADING)
                        store.dispatch(DownloadAction.UpdateDownloadAction(startingState))
                        postNotification(startingState, isForeground = true)
                        byteRangeWorker.startOrResume(downloadId, isFreshStart = true)
                        return START_STICKY
                    }
                }
            }
        }
        return super.onStartCommand(intent, flags, startId)
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        val activeIds = store.state.downloads.values
            .filter { it.status == DownloadState.Status.DOWNLOADING || it.status == DownloadState.Status.INITIATED }
            .map { it.id }
        activeIds.forEach { id ->
            byteRangeWorker.cancelActiveTransfer(id, clearMetadata = false)
            val dl = store.state.downloads[id]
            if (dl != null) {
                val paused = dl.copy(status = DownloadState.Status.PAUSED)
                store.dispatch(DownloadAction.UpdateDownloadAction(paused))
                postNotification(paused, isForeground = false)
            }
        }
        detachForegroundSafely()
        stopSelf(startId)
    }

    override fun onDestroy() {
        byteRangeWorker.shutdown()
        super.onDestroy()
    }

    private fun isHttpUrl(url: String): Boolean =
        url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true)

    private fun detachForegroundSafely() {
        try {
            stopForeground(STOP_FOREGROUND_DETACH)
        } catch (_: Exception) {}
    }

    private fun sendParentControlBroadcast(action: String, downloadId: String) {
        try {
            val b = Intent(action).apply {
                setPackage(applicationContext.packageName)
                putExtra("downloadId", downloadId)
                putExtra(DownloadManager.EXTRA_DOWNLOAD_ID, downloadId)
                putExtra("INTENT_EXTRA_DOWNLOAD_ID", downloadId)
            }
            applicationContext.sendBroadcast(b)
        } catch (_: Exception) {}
    }

    private fun notificationIdFor(download: DownloadState): Int =
        UhDownloadNotification.notificationIdFor(download)

    private fun postNotification(download: DownloadState, isForeground: Boolean) {
        val notifId = notificationIdFor(download)
        val rawNotifId = download.notificationId
        if (rawNotifId != null && rawNotifId != notifId) {
            notificationsDelegate.notificationManagerCompat.cancel(rawNotifId)
        }
        val notification = when (download.status) {
            DownloadState.Status.DOWNLOADING, DownloadState.Status.INITIATED -> {
                UhDownloadNotification.createOngoingDownloadNotification(
                    context = applicationContext,
                    downloadState = download,
                    fileSizeFormatter = uhFormatter,
                    notificationAccentColor = R.color.accent,
                    downloadEstimator = uhEstimator,
                )
            }
            DownloadState.Status.PAUSED -> {
                UhDownloadNotification.createPausedDownloadNotification(
                    context = applicationContext,
                    downloadState = download,
                    createdTime = download.createdTime,
                    notificationAccentColor = R.color.accent,
                )
            }
            DownloadState.Status.COMPLETED -> {
                UhDownloadNotification.createDownloadCompletedNotification(
                    context = applicationContext,
                    downloadState = download,
                    createdTime = download.createdTime,
                    notificationAccentColor = R.color.accent,
                    contentIntent = UhDownloadOpenIntentBuilder.buildOpenIntent(applicationContext, download),
                )
            }
            DownloadState.Status.FAILED -> {
                UhDownloadNotification.createDownloadFailedNotification(
                    context = applicationContext,
                    downloadState = download,
                    createdTime = download.createdTime,
                    notificationAccentColor = R.color.accent,
                )
            }
            DownloadState.Status.CANCELLED -> return
        }

        if (isForeground) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    startForeground(
                        notifId,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
                    )
                } else {
                    startForeground(notifId, notification)
                }
            } catch (_: Exception) {
                notificationsDelegate.notify(notificationId = notifId, notification = notification)
            }
        } else {
            notificationsDelegate.notify(notificationId = notifId, notification = notification)
        }
    }
}

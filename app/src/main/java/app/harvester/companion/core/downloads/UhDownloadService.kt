package app.harvester.companion.core.downloads

import android.app.DownloadManager
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import app.harvester.companion.R
import app.harvester.companion.UHApp
import app.harvester.companion.UHLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import mozilla.components.browser.state.action.DownloadAction
import mozilla.components.browser.state.state.content.DownloadState
import mozilla.components.browser.state.store.BrowserStore
import mozilla.components.concept.fetch.Client
import mozilla.components.concept.fetch.MutableHeaders
import mozilla.components.concept.fetch.Request
import mozilla.components.feature.downloads.AbstractFetchDownloadService
import mozilla.components.feature.downloads.DefaultPackageNameProvider
import mozilla.components.feature.downloads.DownloadEstimator
import mozilla.components.feature.downloads.FileSizeFormatter
import mozilla.components.feature.downloads.PackageNameProvider
import mozilla.components.feature.downloads.filewriter.DownloadFileWriter
import mozilla.components.support.base.android.NotificationsDelegate
import mozilla.components.support.utils.DefaultDateTimeProvider
import mozilla.components.support.utils.DefaultDownloadFileUtils
import mozilla.components.support.utils.DownloadFileUtils
import java.util.concurrent.ConcurrentHashMap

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
    private data class HttpValidator(
        val etag: String?,
        val lastModified: String?,
    )

    private val resumeScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeRangeJobs = ConcurrentHashMap<String, Job>()
    private val validators = ConcurrentHashMap<String, HttpValidator>()
    private val uhFormatter by lazy { UhDefaultFileSizeFormatter(applicationContext) }
    private val uhEstimator by lazy { (application as UHApp).components.uhDownloadEstimator }
    private val uhWriter by lazy { UhDownloadFileWriter(applicationContext) }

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
                    activeRangeJobs.remove(downloadId)?.cancel()
                    // Tell parent service to pause if it was running the initial job
                    sendParentControlBroadcast(ACTION_PAUSE, downloadId)
                    if (download != null) {
                        val pausedState = download.copy(status = DownloadState.Status.PAUSED)
                        store.dispatch(DownloadAction.UpdateDownloadAction(pausedState))
                        try {
                            stopForeground(STOP_FOREGROUND_DETACH)
                        } catch (_: Exception) {}
                        postNotification(pausedState, isForeground = false)
                    }
                    return START_NOT_STICKY
                }
                ACTION_CANCEL -> {
                    activeRangeJobs.remove(downloadId)?.cancel()
                    uhEstimator.clear(downloadId)
                    validators.remove(downloadId)
                    components.clearWaitingForNetwork(downloadId)
                    sendParentControlBroadcast(ACTION_CANCEL, downloadId)
                    if (download != null) {
                        val cancelledState = download.copy(status = DownloadState.Status.CANCELLED)
                        store.dispatch(DownloadAction.UpdateDownloadAction(cancelledState))
                        notificationsDelegate.notificationManagerCompat.cancel(notificationIdFor(download))
                    }
                    try {
                        stopForeground(STOP_FOREGROUND_DETACH)
                    } catch (_: Exception) {}
                    return START_NOT_STICKY
                }
                ACTION_RESUME, ACTION_TRY_AGAIN -> {
                    if (download != null) {
                        if (activeRangeJobs[downloadId]?.isActive == true) {
                            return START_STICKY
                        }
                        components.clearWaitingForNetwork(downloadId)
                        // Always handle retries and resumes (including 0-byte retries) in resumeDownloadWithRange
                        // so UhDownloadFileWriter reuses the exact same file entry without appending (1) (2).
                        val ongoingPreview = download.copy(status = DownloadState.Status.DOWNLOADING)
                        postNotification(ongoingPreview, isForeground = true)
                        resumeDownloadWithRange(downloadId)
                        return START_STICKY
                    }
                }
                null -> {
                    // Fresh download start: check if an existing partial file already exists on disk (e.g. from a
                    // prior failed download or external partial file) and seamlessly continue from its byte offset!
                    if (download != null && activeRangeJobs[downloadId]?.isActive != true) {
                        val shouldScoped = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                            !download.directoryPath.startsWith("content://")
                        val existingPartialBytes = if (download.currentBytesCopied > 0L) {
                            download.currentBytesCopied
                        } else {
                            uhWriter.inspectExistingPartialBytes(download, shouldScoped)
                        }
                        if (existingPartialBytes > 0L) {
                            try { download.response?.close() } catch (_: Exception) {}
                            val adopted = download.copy(
                                response = null,
                                currentBytesCopied = existingPartialBytes,
                                status = DownloadState.Status.DOWNLOADING,
                            )
                            store.dispatch(DownloadAction.UpdateDownloadAction(adopted))
                            postNotification(adopted, isForeground = true)
                            resumeDownloadWithRange(downloadId)
                            return START_STICKY
                        }
                    }
                }
            }
        }
        return super.onStartCommand(intent, flags, startId)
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
                    downloadFileUtils = downloadFileUtils,
                    contentIntent = null,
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
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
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

    private fun resumeDownloadWithRange(downloadId: String) {
        activeRangeJobs[downloadId]?.cancel()
        val job = resumeScope.launch {
            val initial = store.state.downloads[downloadId] ?: return@launch
            val components = (application as UHApp).components
            val shouldScoped = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                !initial.directoryPath.startsWith("content://")

            val diskBytes = uhWriter.inspectExistingPartialBytes(initial, shouldScoped)
            var currentOffset = maxOf(initial.currentBytesCopied, diskBytes)
            var latestState = initial.copy(
                currentBytesCopied = currentOffset,
                status = DownloadState.Status.DOWNLOADING,
            )
            store.dispatch(DownloadAction.UpdateDownloadAction(latestState))

            val backoffDelaysMs = longArrayOf(0L, 1200L, 2500L, 5000L)
            var attempt = 0

            while (attempt < backoffDelaysMs.size) {
                val delayMs = backoffDelaysMs[attempt]
                if (delayMs > 0L) {
                    kotlinx.coroutines.delay(delayMs)
                }
                attempt++

                val latestCheck = store.state.downloads[downloadId]?.status
                if (latestCheck == DownloadState.Status.PAUSED || latestCheck == DownloadState.Status.CANCELLED) {
                    activeRangeJobs.remove(downloadId)
                    return@launch
                }

                if (!components.isNetworkAvailable()) {
                    components.markWaitingForNetwork(downloadId)
                    val waiting = latestState.copy(
                        currentBytesCopied = currentOffset,
                        status = DownloadState.Status.PAUSED,
                    )
                    store.dispatch(DownloadAction.UpdateDownloadAction(waiting))
                    try {
                        stopForeground(STOP_FOREGROUND_DETACH)
                    } catch (_: Exception) {}
                    postNotification(waiting, isForeground = false)
                    activeRangeJobs.remove(downloadId)
                    return@launch
                }

                try {
                    val headers = MutableHeaders()
                    if (currentOffset > 0L) {
                        headers.set("Range", "bytes=$currentOffset-")
                        val savedValidator = validators[downloadId]
                        val ifRangeToken = savedValidator?.etag?.takeIf { !it.startsWith("W/", ignoreCase = true) }
                            ?: savedValidator?.lastModified
                        if (!ifRangeToken.isNullOrBlank()) {
                            headers.set("If-Range", ifRangeToken)
                        }
                    }

                    val response = httpClient.fetch(
                        Request(
                            url = initial.url,
                            method = Request.Method.GET,
                            headers = headers,
                        )
                    )

                    if (response.status in 500..599 && attempt < backoffDelaysMs.size) {
                        response.close()
                        continue
                    }
                    if (response.status == 416 && currentOffset > 0L) {
                        // Range Not Satisfiable: either file is already complete on disk or changed on server
                        response.close()
                        val expected = latestState.contentLength
                        if (expected != null && currentOffset >= expected) {
                            val completed = latestState.copy(
                                currentBytesCopied = currentOffset,
                                contentLength = expected,
                                status = DownloadState.Status.COMPLETED,
                            )
                            store.dispatch(DownloadAction.UpdateDownloadAction(completed))
                            uhWriter.finalizeCompletedFile(completed, shouldScoped)
                            components.clearWaitingForNetwork(downloadId)
                            uhEstimator.clear(downloadId)
                            validators.remove(downloadId)
                            try {
                                stopForeground(STOP_FOREGROUND_DETACH)
                            } catch (_: Exception) {}
                            postNotification(completed, isForeground = false)
                            activeRangeJobs.remove(downloadId)
                            return@launch
                        } else {
                            // Server file shrank or changed; restart from byte 0 on next loop iteration
                            currentOffset = 0L
                            validators.remove(downloadId)
                            continue
                        }
                    }
                    if (response.status !in 200..299) {
                        response.close()
                        throw IllegalStateException("HTTP ${response.status}")
                    }

                    val respEtag = response.headers["ETag"]?.trim()?.ifBlank { null }
                    val respLastMod = response.headers["Last-Modified"]?.trim()?.ifBlank { null }
                    if (respEtag != null || respLastMod != null) {
                        validators[downloadId] = HttpValidator(respEtag, respLastMod)
                    }

                    val isPartial = response.status == 206
                    val append = currentOffset > 0L && isPartial
                    var totalCopied = if (append) currentOffset else 0L
                    val contentRangeLen = response.headers["Content-Length"]?.toLongOrNull()
                    val totalLength = latestState.contentLength
                        ?: contentRangeLen?.let { if (append) currentOffset + it else it }

                    uhEstimator.recordProgress(downloadId, totalCopied)
                    latestState = latestState.copy(
                        currentBytesCopied = totalCopied,
                        contentLength = totalLength,
                        status = DownloadState.Status.DOWNLOADING,
                    )
                    store.dispatch(DownloadAction.UpdateDownloadAction(latestState))
                    postNotification(latestState, isForeground = true)

                    downloadFileWriter.useFileStream(
                        download = latestState,
                        append = append,
                        shouldUseScopedStorage = shouldScoped,
                        onUpdateState = { updated ->
                            latestState = updated
                            store.dispatch(DownloadAction.UpdateDownloadAction(updated))
                        },
                    ) { outStream ->
                        response.body.useStream { input ->
                            val buffer = ByteArray(32 * 1024)
                            var lastUiUpdate = 0L
                            while (true) {
                                val currentStatus = store.state.downloads[downloadId]?.status
                                if (currentStatus == DownloadState.Status.PAUSED ||
                                    currentStatus == DownloadState.Status.CANCELLED
                                ) {
                                    return@useStream
                                }
                                if (!components.isNetworkAvailable()) {
                                    components.markWaitingForNetwork(downloadId)
                                    currentOffset = totalCopied
                                    latestState = latestState.copy(
                                        currentBytesCopied = totalCopied,
                                        status = DownloadState.Status.PAUSED,
                                    )
                                    store.dispatch(DownloadAction.UpdateDownloadAction(latestState))
                                    try {
                                        stopForeground(STOP_FOREGROUND_DETACH)
                                    } catch (_: Exception) {}
                                    postNotification(latestState, isForeground = false)
                                    return@useStream
                                }
                                val read = input.read(buffer)
                                if (read == -1) break
                                outStream.write(buffer, 0, read)
                                totalCopied += read
                                currentOffset = totalCopied
                                val now = System.currentTimeMillis()
                                if (now - lastUiUpdate >= 300L) {
                                    lastUiUpdate = now
                                    uhEstimator.recordProgress(downloadId, totalCopied)
                                    latestState = latestState.copy(
                                        currentBytesCopied = totalCopied,
                                        contentLength = totalLength,
                                        status = DownloadState.Status.DOWNLOADING,
                                    )
                                    store.dispatch(DownloadAction.UpdateDownloadAction(latestState))
                                    postNotification(latestState, isForeground = false)
                                }
                            }
                        }
                    }

                    val currentAfter = store.state.downloads[downloadId] ?: latestState
                    if (currentAfter.status == DownloadState.Status.DOWNLOADING) {
                        val finalTotal = totalLength ?: totalCopied
                        val completed = currentAfter.copy(
                            currentBytesCopied = totalCopied,
                            contentLength = finalTotal,
                            status = DownloadState.Status.COMPLETED,
                        )
                        store.dispatch(DownloadAction.UpdateDownloadAction(completed))
                        uhWriter.finalizeCompletedFile(completed, shouldScoped)
                        components.clearWaitingForNetwork(downloadId)
                        uhEstimator.clear(downloadId)
                        validators.remove(downloadId)
                        try {
                            stopForeground(STOP_FOREGROUND_DETACH)
                        } catch (_: Exception) {}
                        postNotification(completed, isForeground = false)
                    }
                    activeRangeJobs.remove(downloadId)
                    return@launch
                } catch (ce: CancellationException) {
                    val latest = store.state.downloads[downloadId] ?: latestState
                    if (latest.status == DownloadState.Status.DOWNLOADING) {
                        val paused = latest.copy(
                            currentBytesCopied = currentOffset,
                            status = DownloadState.Status.PAUSED,
                        )
                        store.dispatch(DownloadAction.UpdateDownloadAction(paused))
                        postNotification(paused, isForeground = false)
                    }
                    activeRangeJobs.remove(downloadId)
                    throw ce
                } catch (e: Exception) {
                    UHLog.w("download_warn", "Download attempt $attempt interrupted for $downloadId: ${e.message}")
                    if (!components.isNetworkAvailable()) {
                        components.markWaitingForNetwork(downloadId)
                        val waiting = latestState.copy(
                            currentBytesCopied = currentOffset,
                            status = DownloadState.Status.PAUSED,
                        )
                        store.dispatch(DownloadAction.UpdateDownloadAction(waiting))
                        try {
                            stopForeground(STOP_FOREGROUND_DETACH)
                        } catch (_: Exception) {}
                        postNotification(waiting, isForeground = false)
                        activeRangeJobs.remove(downloadId)
                        return@launch
                    }
                    // If we still have exponential backoff retries remaining, loop and resume from currentOffset
                    if (attempt < backoffDelaysMs.size) {
                        continue
                    }
                    val latest = store.state.downloads[downloadId] ?: latestState
                    try {
                        stopForeground(STOP_FOREGROUND_DETACH)
                    } catch (_: Exception) {}
                    if (latest.status != DownloadState.Status.PAUSED &&
                        latest.status != DownloadState.Status.CANCELLED
                    ) {
                        val failed = latest.copy(
                            currentBytesCopied = currentOffset,
                            status = DownloadState.Status.FAILED,
                        )
                        store.dispatch(DownloadAction.UpdateDownloadAction(failed))
                        postNotification(failed, isForeground = false)
                    }
                }
            }
            activeRangeJobs.remove(downloadId)
        }
        activeRangeJobs[downloadId] = job
    }
}

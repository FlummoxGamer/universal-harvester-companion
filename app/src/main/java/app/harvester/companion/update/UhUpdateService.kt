package app.harvester.companion.update

import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import app.harvester.companion.UHLog
import app.harvester.companion.core.downloads.UhDownloadEstimator
import app.harvester.companion.core.network.UhHttpClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import mozilla.components.support.utils.DefaultDateTimeProvider
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Foreground dataSync service downloading update APKs with multi-mirror failover,
 * byte-range resume (`Range` / `If-Range`), live speed & ETA estimation, and expanded notifications.
 */
class UhUpdateService : Service() {

    companion object {
        const val ACTION_START = "app.harvester.companion.update.ACTION_START"
        const val ACTION_PAUSE = "app.harvester.companion.update.ACTION_PAUSE"
        const val ACTION_RESUME = "app.harvester.companion.update.ACTION_RESUME"
        const val ACTION_CANCEL = "app.harvester.companion.update.ACTION_CANCEL"

        const val EXTRA_VERSION_NAME = "extra_version_name"
        const val EXTRA_VERSION_CODE = "extra_version_code"
        const val EXTRA_APK_URL = "extra_apk_url"
        const val EXTRA_SHA256 = "extra_sha256"
        const val EXTRA_IS_AUTO = "extra_is_auto"

        private const val PROGRESS_INTERVAL_MS = 350L
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var downloadJob: Job? = null
    private val estimator = UhDownloadEstimator(DefaultDateTimeProvider())

    private val pauseRequested = AtomicBoolean(false)
    private val cancelRequested = AtomicBoolean(false)

    private val downloadClient by lazy {
        UhHttpClient.client.newBuilder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .callTimeout(0, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val versionName = intent.getStringExtra(EXTRA_VERSION_NAME).orEmpty()
                val versionCode = intent.getIntExtra(EXTRA_VERSION_CODE, 0)
                val apkUrl = intent.getStringExtra(EXTRA_APK_URL).orEmpty()
                val sha256 = intent.getStringExtra(EXTRA_SHA256).orEmpty()
                val isAuto = intent.getBooleanExtra(EXTRA_IS_AUTO, false)
                beginOrRestartDownload(versionName, versionCode, apkUrl, sha256, isAuto)
            }

            ACTION_RESUME -> {
                val versionName = UpdatePrefs.activeVersionName(this)
                val versionCode = UpdatePrefs.activeVersionCode(this)
                val apkUrl = UpdatePrefs.activeUrl(this)
                val sha256 = UpdatePrefs.activeSha256(this)
                val isAuto = UpdatePrefs.activeIsAuto(this)
                if (apkUrl.isNotBlank() && versionName.isNotBlank()) {
                    beginOrRestartDownload(versionName, versionCode, apkUrl, sha256, isAuto)
                } else {
                    stopSelf()
                }
            }

            ACTION_PAUSE -> {
                pauseRequested.set(true)
                if (downloadJob?.isActive != true) {
                    val vName = UpdatePrefs.activeVersionName(this)
                    val vCode = UpdatePrefs.activeVersionCode(this)
                    val part = partFile(vName)
                    val copied = if (part.exists()) part.length() else 0L
                    UpdateRepository.onProgressUpdate(
                        UpdateDownloadState.Paused(
                            versionName = vName,
                            versionCode = vCode,
                            bytesDownloaded = copied,
                            totalBytes = -1L,
                            reason = "Paused by user",
                        )
                    )
                    UhUpdateNotification.ensureChannels(this).notify(
                        UhUpdateNotification.NOTIFICATION_ID,
                        UhUpdateNotification.createPausedNotification(this, vName, copied, -1L, "Paused by user"),
                    )
                    stopForeground(STOP_FOREGROUND_DETACH)
                    stopSelf()
                }
            }

            ACTION_CANCEL -> {
                cancelRequested.set(true)
                pauseRequested.set(false)
                downloadJob?.cancel()
                val vName = UpdatePrefs.activeVersionName(this)
                if (vName.isNotBlank()) {
                    runCatching { partFile(vName).delete() }
                    runCatching { metaFile(vName).delete() }
                }
                UpdatePrefs.clearActiveDownloadMeta(this)
                UpdateRepository.onProgressUpdate(UpdateDownloadState.Idle)
                UpdateRepository.refreshCacheSize(this)
                UhUpdateNotification.cancelAll(this)
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun beginOrRestartDownload(
        versionName: String,
        versionCode: Int,
        apkUrl: String,
        sha256: String,
        isAutoDownload: Boolean,
    ) {
        if (apkUrl.isBlank() || versionName.isBlank()) {
            stopSelf()
            return
        }
        pauseRequested.set(false)
        cancelRequested.set(false)
        promoteForeground(
            UhUpdateNotification.createProgressNotification(
                context = this,
                versionName = versionName,
                bytesDownloaded = 0L,
                totalBytes = -1L,
                speedBps = null,
                etaSeconds = null,
                mirrorLabel = "",
            )
        )

        if (downloadJob?.isActive == true) return

        downloadJob = serviceScope.launch {
            executeDownload(versionName, versionCode, apkUrl, sha256, isAutoDownload)
        }
    }

    private fun executeDownload(
        versionName: String,
        versionCode: Int,
        apkUrl: String,
        sha256: String,
        isAutoDownload: Boolean,
    ) {
        val candidates = UpdateMirrorResolver.apkCandidateUrls(apkUrl)
        if (candidates.isEmpty()) {
            finishWithError("No update download URL available")
            return
        }

        val targetApk = apkFile(versionName)
        val part = partFile(versionName)
        val meta = metaFile(versionName)
        val downloadId = "update_$versionCode"
        val startedAtMs = System.currentTimeMillis()
        estimator.clear(downloadId)

        var lastError = "Download failed"
        var guardPausedReason: String? = null
        var succeeded = false

        for (candidate in candidates) {
            if (pauseRequested.get() || cancelRequested.get()) break
            val mirrorLabel = UpdateMirrorResolver.mirrorLabelForUrl(candidate)
            val result = streamWithByteRange(
                downloadId = downloadId,
                startedAtMs = startedAtMs,
                versionName = versionName,
                versionCode = versionCode,
                url = candidate,
                mirrorLabel = mirrorLabel,
                part = part,
                meta = meta,
                isAutoDownload = isAutoDownload,
                onGuardPause = { reason -> guardPausedReason = reason },
            )
            if (result == null && UpdateIntegrityVerifier.isValidZipHeader(part)) {
                if (targetApk.exists()) targetApk.delete()
                if (part.renameTo(targetApk)) {
                    runCatching { meta.delete() }
                    succeeded = true
                    break
                } else {
                    lastError = "Unable to save update package"
                }
            } else {
                if (pauseRequested.get() || cancelRequested.get() || guardPausedReason != null) break
                lastError = result ?: "Downloaded file is corrupted or incomplete"
                UHLog.w("update", "Mirror $mirrorLabel failed: $lastError")
                runCatching {
                    part.delete()
                    meta.delete()
                }
            }
        }

        estimator.clear(downloadId)

        if (cancelRequested.get()) {
            runCatching { part.delete(); meta.delete() }
            UhUpdateNotification.cancelAll(this)
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }

        if (pauseRequested.get() || guardPausedReason != null) {
            val copied = if (part.exists()) part.length() else 0L
            val knownTotal = readTotalFromMeta(meta)
            val reason = guardPausedReason ?: "Paused"
            UpdateRepository.onProgressUpdate(
                UpdateDownloadState.Paused(
                    versionName = versionName,
                    versionCode = versionCode,
                    bytesDownloaded = copied,
                    totalBytes = knownTotal,
                    reason = reason,
                    waitingForPolicy = guardPausedReason != null,
                )
            )
            stopForeground(STOP_FOREGROUND_DETACH)
            UhUpdateNotification.ensureChannels(this).notify(
                UhUpdateNotification.NOTIFICATION_ID,
                UhUpdateNotification.createPausedNotification(this, versionName, copied, knownTotal, reason),
            )
            UpdateRepository.refreshCacheSize(this)
            stopSelf()
            return
        }

        if (!succeeded) {
            finishWithError(lastError)
            return
        }

        UpdateRepository.onProgressUpdate(UpdateDownloadState.Verifying(versionName, versionCode))
        UhUpdateNotification.ensureChannels(this).notify(
            UhUpdateNotification.NOTIFICATION_ID,
            UhUpdateNotification.createVerifyingNotification(this, versionName),
        )

        val verification = UpdateIntegrityVerifier.verifyApk(this, targetApk, sha256)
        if (!verification.isValid) {
            runCatching { targetApk.delete() }
            finishWithError(verification.errorReason ?: "APK verification failed")
            return
        }

        stopForeground(STOP_FOREGROUND_DETACH)
        UpdateRepository.onProgressUpdate(UpdateDownloadState.Installing(versionName))
        UhUpdateNotification.ensureChannels(this).notify(
            UhUpdateNotification.NOTIFICATION_ID,
            UhUpdateNotification.createInstallingNotification(this, versionName),
        )
        UpdateRepository.refreshCacheSize(this)

        PackageInstallerStager.stageApk(
            context = this,
            apkFile = targetApk,
            versionName = versionName,
            versionCode = versionCode,
            sha256Verified = verification.sha256Checked,
            sha256Digest = verification.sha256Hex,
            signatureVerified = verification.signatureVerified,
        )
        stopSelf()
    }

    private fun streamWithByteRange(
        downloadId: String,
        startedAtMs: Long,
        versionName: String,
        versionCode: Int,
        url: String,
        mirrorLabel: String,
        part: File,
        meta: File,
        isAutoDownload: Boolean,
        onGuardPause: (String) -> Unit,
    ): String? {
        return try {
            val savedMeta = readMeta(meta)
            val existingBytes = if (part.exists()) part.length() else 0L
            val canAttemptRange = existingBytes > 0L

            val reqBuilder = Request.Builder()
                .url(url)
                .header("User-Agent", "Harvester-Updater/2.0 (Android)")
            if (canAttemptRange) {
                reqBuilder.header("Range", "bytes=$existingBytes-")
                if (savedMeta != null && savedMeta.etag.isNotBlank() && savedMeta.url == url) {
                    reqBuilder.header("If-Range", savedMeta.etag)
                }
            }

            downloadClient.newCall(reqBuilder.build()).execute().use { resp ->
                if (resp.code == 416 && existingBytes > 0L) {
                    return null
                }
                if (!resp.isSuccessful && resp.code != 206) {
                    return "HTTP ${resp.code}"
                }
                val isPartial = resp.code == 206
                val body = resp.body ?: return "Empty response body"
                val contentLength = body.contentLength()
                val totalBytes = when {
                    isPartial && contentLength > 0L -> existingBytes + contentLength
                    contentLength > 0L -> contentLength
                    else -> savedMeta?.totalBytes ?: -1L
                }
                val etag = resp.header("ETag") ?: resp.header("Last-Modified") ?: ""
                writeMeta(meta, url, etag, totalBytes)

                val appendMode = isPartial && existingBytes > 0L
                var copied = if (appendMode) existingBytes else 0L
                var lastUiAt = 0L
                val buf = ByteArray(32 * 1024)

                body.byteStream().use { input ->
                    FileOutputStream(part, appendMode).use { output ->
                        while (true) {
                            if (pauseRequested.get() || cancelRequested.get()) {
                                output.flush()
                                return "Paused"
                            }
                            if (isAutoDownload) {
                                val block = UpdateGuards.autoDownloadBlockReason(this, UpdatePrefs.getNetworkPolicy(this))
                                if (block != null) {
                                    onGuardPause(block)
                                    output.flush()
                                    return block
                                }
                            }
                            val read = input.read(buf)
                            if (read <= 0) break
                            output.write(buf, 0, read)
                            copied += read
                            estimator.recordProgress(downloadId, copied)

                            val now = System.currentTimeMillis()
                            if (now - lastUiAt >= PROGRESS_INTERVAL_MS) {
                                lastUiAt = now
                                val speed = estimator.currentSpeedBytesPerSec(downloadId, startedAtMs, copied)
                                val eta = if (totalBytes > 0L) {
                                    estimator.estimatedRemainingTime(downloadId, startedAtMs, copied, totalBytes)
                                } else null
                                publishProgress(versionName, versionCode, copied, totalBytes, speed, eta, mirrorLabel, isAutoDownload, startedAtMs)
                            }
                        }
                        output.flush()
                    }
                }
                null
            }
        } catch (e: Exception) {
            e.message ?: "Network error"
        }
    }

    private fun publishProgress(
        versionName: String,
        versionCode: Int,
        copied: Long,
        totalBytes: Long,
        speedBps: Long?,
        etaSec: Long?,
        mirrorLabel: String,
        isAutoDownload: Boolean,
        startedAtMs: Long,
    ) {
        UpdateRepository.onProgressUpdate(
            UpdateDownloadState.Downloading(
                versionName = versionName,
                versionCode = versionCode,
                bytesDownloaded = copied,
                totalBytes = totalBytes,
                speedBps = speedBps,
                etaSeconds = etaSec,
                mirrorLabel = mirrorLabel,
                isAutoDownload = isAutoDownload,
            )
        )
        UhUpdateNotification.ensureChannels(this).notify(
            UhUpdateNotification.NOTIFICATION_ID,
            UhUpdateNotification.createProgressNotification(
                context = this,
                versionName = versionName,
                bytesDownloaded = copied,
                totalBytes = totalBytes,
                speedBps = speedBps,
                etaSeconds = etaSec,
                mirrorLabel = mirrorLabel,
                startedAtMs = startedAtMs,
            ),
        )
    }

    private fun finishWithError(reason: String) {
        UpdateRepository.onProgressUpdate(UpdateDownloadState.Error(reason, canRetry = true))
        stopForeground(STOP_FOREGROUND_DETACH)
        UhUpdateNotification.ensureChannels(this).notify(
            UhUpdateNotification.NOTIFICATION_ID,
            UhUpdateNotification.createFailedNotification(this, reason),
        )
        UpdateRepository.refreshCacheSize(this)
        stopSelf()
    }

    private fun promoteForeground(notification: android.app.Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                UhUpdateNotification.NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        } else {
            startForeground(UhUpdateNotification.NOTIFICATION_ID, notification)
        }
    }

    private fun apkFile(versionName: String): File =
        File(UpdateRepository.updatesDir(this), "uh_update_${UpdateRepository.safeVersionTag(versionName)}.apk")

    private fun partFile(versionName: String): File =
        File(UpdateRepository.updatesDir(this), "uh_update_${UpdateRepository.safeVersionTag(versionName)}.apk.part")

    private fun metaFile(versionName: String): File =
        File(UpdateRepository.updatesDir(this), "uh_update_${UpdateRepository.safeVersionTag(versionName)}.meta")

    private data class SavedPartMeta(val url: String, val etag: String, val totalBytes: Long)

    private fun writeMeta(file: File, url: String, etag: String, totalBytes: Long) {
        runCatching { file.writeText("$url\n$etag\n$totalBytes") }
    }

    private fun readMeta(file: File): SavedPartMeta? {
        if (!file.exists()) return null
        return runCatching {
            val lines = file.readLines()
            if (lines.size < 3) return null
            SavedPartMeta(lines[0], lines[1], lines[2].toLongOrNull() ?: -1L)
        }.getOrNull()
    }

    private fun readTotalFromMeta(file: File): Long = readMeta(file)?.totalBytes ?: -1L

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }
}

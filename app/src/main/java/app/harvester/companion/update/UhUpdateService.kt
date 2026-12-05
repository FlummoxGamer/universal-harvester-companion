package app.harvester.companion.update

import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Slim foreground dataSync service coordinating update downloads, version switching,
 * verification, and PackageInstaller staging.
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
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var downloadJob: Job? = null
    @Volatile
    private var activeTargetKey: String = ""

    private val pauseRequested = AtomicBoolean(false)
    private val cancelRequested = AtomicBoolean(false)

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
                    val copied = UpdateCacheManager.partialBytesForVersion(this, vName)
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
                activeTargetKey = ""
                downloadJob?.cancel()
                val vName = UpdatePrefs.activeVersionName(this)
                if (vName.isNotBlank()) {
                    runCatching { UpdateCacheManager.partFile(this, vName).delete() }
                    runCatching { UpdateCacheManager.metaFile(this, vName).delete() }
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

        val targetKey = "$versionCode:$apkUrl"
        if (downloadJob?.isActive == true) {
            if (activeTargetKey == targetKey) return
            // User requested a different build; cleanly cancel the stale download first.
            cancelRequested.set(true)
            downloadJob?.cancel()
        }

        activeTargetKey = targetKey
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

        downloadJob = serviceScope.launch {
            runDownloadAndStage(versionName, versionCode, apkUrl, sha256, isAutoDownload)
        }
    }

    private fun runDownloadAndStage(
        versionName: String,
        versionCode: Int,
        apkUrl: String,
        sha256: String,
        isAutoDownload: Boolean,
    ) {
        val engine = UpdateDownloadEngine(
            context = this,
            pauseRequested = pauseRequested,
            cancelRequested = cancelRequested,
            onProgress = { copied, totalBytes, speed, eta, mirrorLabel, startedAtMs ->
                publishProgress(
                    versionName = versionName,
                    versionCode = versionCode,
                    copied = copied,
                    totalBytes = totalBytes,
                    speedBps = speed,
                    etaSec = eta,
                    mirrorLabel = mirrorLabel,
                    isAutoDownload = isAutoDownload,
                    startedAtMs = startedAtMs,
                )
            },
        )

        when (val outcome = engine.execute(versionName, versionCode, apkUrl, isAutoDownload)) {
            DownloadOutcome.Cancelled -> {
                if (activeTargetKey == "$versionCode:$apkUrl") {
                    UhUpdateNotification.cancelAll(this)
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }

            is DownloadOutcome.Paused -> {
                UpdateRepository.onProgressUpdate(
                    UpdateDownloadState.Paused(
                        versionName = versionName,
                        versionCode = versionCode,
                        bytesDownloaded = outcome.bytesDownloaded,
                        totalBytes = outcome.totalBytes,
                        reason = outcome.reason,
                        waitingForPolicy = outcome.waitingForPolicy,
                    )
                )
                stopForeground(STOP_FOREGROUND_DETACH)
                UhUpdateNotification.ensureChannels(this).notify(
                    UhUpdateNotification.NOTIFICATION_ID,
                    UhUpdateNotification.createPausedNotification(
                        this,
                        versionName,
                        outcome.bytesDownloaded,
                        outcome.totalBytes,
                        outcome.reason,
                    ),
                )
                UpdateRepository.refreshCacheSize(this)
                stopSelf()
            }

            is DownloadOutcome.Failed -> finishWithError(outcome.reason)

            is DownloadOutcome.Completed -> verifyAndStage(
                targetApk = outcome.apkFile,
                versionName = versionName,
                versionCode = versionCode,
                sha256 = sha256,
            )
        }
    }

    private fun verifyAndStage(
        targetApk: java.io.File,
        versionName: String,
        versionCode: Int,
        sha256: String,
    ) {
        UpdateRepository.onProgressUpdate(UpdateDownloadState.Verifying(versionName, versionCode))
        UhUpdateNotification.ensureChannels(this).notify(
            UhUpdateNotification.NOTIFICATION_ID,
            UhUpdateNotification.createVerifyingNotification(this, versionName),
        )

        val verification = UpdateIntegrityVerifier.verifyApk(this, targetApk, sha256)
        if (!verification.isValid) {
            runCatching { targetApk.delete() }
            finishWithError(verification.errorReason ?: "Package verification failed")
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

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }
}

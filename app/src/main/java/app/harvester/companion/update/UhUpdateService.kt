package app.harvester.companion.update

import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import app.harvester.companion.UHLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Slim foreground dataSync service coordinating Smart Delta patching (with automatic
 * full-APK fallback), resumable downloads, verification, and full foreground-alive
 * PackageInstaller session staging.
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
        const val EXTRA_DELTA_URL = "extra_delta_url"
        const val EXTRA_DELTA_SHA256 = "extra_delta_sha256"
        const val EXTRA_DELTA_FROM_SHA256 = "extra_delta_from_sha256"
        const val EXTRA_DELTA_SIZE = "extra_delta_size"
    }

    private data class UpdateRequest(
        val versionName: String,
        val versionCode: Int,
        val apkUrl: String,
        val sha256: String,
        val isAutoDownload: Boolean,
        val deltaUrl: String,
        val deltaSha256: String,
        val deltaFromSha256: String,
        val deltaSizeBytes: Long,
    ) {
        fun hasDelta(): Boolean =
            deltaUrl.isNotBlank() && deltaSha256.length == 64 && deltaFromSha256.length == 64
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var downloadJob: Job? = null
    @Volatile
    private var activeTargetKey: String = ""
    @Volatile
    private var isForegroundPromoted: Boolean = false

    private val pauseRequested = AtomicBoolean(false)
    private val cancelRequested = AtomicBoolean(false)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val req = UpdateRequest(
                    versionName = intent.getStringExtra(EXTRA_VERSION_NAME).orEmpty(),
                    versionCode = intent.getIntExtra(EXTRA_VERSION_CODE, 0),
                    apkUrl = intent.getStringExtra(EXTRA_APK_URL).orEmpty(),
                    sha256 = intent.getStringExtra(EXTRA_SHA256).orEmpty(),
                    isAutoDownload = intent.getBooleanExtra(EXTRA_IS_AUTO, false),
                    deltaUrl = intent.getStringExtra(EXTRA_DELTA_URL).orEmpty(),
                    deltaSha256 = intent.getStringExtra(EXTRA_DELTA_SHA256).orEmpty(),
                    deltaFromSha256 = intent.getStringExtra(EXTRA_DELTA_FROM_SHA256).orEmpty(),
                    deltaSizeBytes = intent.getLongExtra(EXTRA_DELTA_SIZE, 0L),
                )
                ensureForegroundContract(req.versionName.ifBlank { UpdatePrefs.activeVersionName(this) })
                beginOrRestartDownload(req)
            }

            ACTION_RESUME -> {
                val req = UpdateRequest(
                    versionName = UpdatePrefs.activeVersionName(this),
                    versionCode = UpdatePrefs.activeVersionCode(this),
                    apkUrl = UpdatePrefs.activeUrl(this),
                    sha256 = UpdatePrefs.activeSha256(this),
                    isAutoDownload = UpdatePrefs.activeIsAuto(this),
                    deltaUrl = UpdatePrefs.activeDeltaUrl(this),
                    deltaSha256 = UpdatePrefs.activeDeltaSha256(this),
                    deltaFromSha256 = UpdatePrefs.activeDeltaFromSha256(this),
                    deltaSizeBytes = UpdatePrefs.activeDeltaSizeBytes(this),
                )
                ensureForegroundContract(req.versionName)
                if (req.apkUrl.isNotBlank() && req.versionName.isNotBlank()) {
                    beginOrRestartDownload(req)
                } else {
                    stopForegroundSafely(removeNotification = true)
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
                    stopForegroundSafely(removeNotification = false)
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
                    runCatching { UpdateCacheManager.patchFile(this, vName).delete() }
                    runCatching { UpdateCacheManager.patchPartFile(this, vName).delete() }
                    runCatching { UpdateCacheManager.patchMetaFile(this, vName).delete() }
                }
                UpdatePrefs.clearActiveDownloadMeta(this)
                UpdateRepository.onProgressUpdate(UpdateDownloadState.Idle)
                UpdateRepository.refreshCacheSize(this)
                UhUpdateNotification.cancelAll(this)
                stopForegroundSafely(removeNotification = true)
                stopSelf()
            }

            else -> {
                ensureForegroundContract(UpdatePrefs.activeVersionName(this))
                stopForegroundSafely(removeNotification = true)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun beginOrRestartDownload(req: UpdateRequest) {
        if (req.apkUrl.isBlank() || req.versionName.isBlank()) {
            stopForegroundSafely(removeNotification = true)
            stopSelf()
            return
        }

        val targetKey = "${req.versionCode}:${req.apkUrl}"
        if (downloadJob?.isActive == true) {
            if (activeTargetKey == targetKey) return
            cancelRequested.set(true)
            downloadJob?.cancel()
        }

        activeTargetKey = targetKey
        pauseRequested.set(false)
        cancelRequested.set(false)
        promoteForeground(
            UhUpdateNotification.createProgressNotification(
                context = this,
                versionName = req.versionName,
                bytesDownloaded = 0L,
                totalBytes = if (req.hasDelta() && req.deltaSizeBytes > 0L) req.deltaSizeBytes else -1L,
                speedBps = null,
                etaSeconds = null,
                mirrorLabel = "",
                isDelta = req.hasDelta(),
            )
        )

        downloadJob = serviceScope.launch {
            runDownloadAndStage(req, targetKey)
        }
    }

    private suspend fun runDownloadAndStage(req: UpdateRequest, targetKey: String) {
        // Phase 1: Try verified Smart Delta patch when base APK matches byte-for-byte.
        if (req.hasDelta() && UpdateDeltaPatcher.verifyBaseApkMatches(this, req.deltaFromSha256)) {
            val deltaOutcome = attemptSmartDelta(req)
            when (deltaOutcome) {
                is SmartDeltaOutcome.ReadyApk -> {
                    verifyAndStage(deltaOutcome.apkFile, req, allowFullFallback = true)
                    return
                }
                SmartDeltaOutcome.Cancelled -> {
                    if (activeTargetKey == targetKey) {
                        UhUpdateNotification.cancelAll(this)
                        stopForegroundSafely(removeNotification = true)
                        stopSelf()
                    }
                    return
                }
                is SmartDeltaOutcome.Paused -> {
                    handlePausedOutcome(req, deltaOutcome.outcome)
                    return
                }
                is SmartDeltaOutcome.FallbackToFull -> {
                    UHLog.w("update", "Smart Delta skipped (${deltaOutcome.reason}); downloading full APK")
                    runCatching {
                        UpdateCacheManager.patchFile(this, req.versionName).delete()
                        UpdateCacheManager.patchPartFile(this, req.versionName).delete()
                        UpdateCacheManager.patchMetaFile(this, req.versionName).delete()
                    }
                }
            }
        }

        // Phase 2: Full APK download (direct or transparent fallback).
        runFullApkDownload(req, targetKey)
    }

    private sealed class SmartDeltaOutcome {
        data class ReadyApk(val apkFile: File) : SmartDeltaOutcome()
        data object Cancelled : SmartDeltaOutcome()
        data class Paused(val outcome: DownloadOutcome.Paused) : SmartDeltaOutcome()
        data class FallbackToFull(val reason: String) : SmartDeltaOutcome()
    }

    private suspend fun attemptSmartDelta(req: UpdateRequest): SmartDeltaOutcome {
        val baseApk = UpdateDeltaPatcher.getInstalledBaseApk(this)
            ?: return SmartDeltaOutcome.FallbackToFull("Base APK unreadable")

        val patchTarget = UpdateCacheManager.patchFile(this, req.versionName)
        val patchPart = UpdateCacheManager.patchPartFile(this, req.versionName)
        val patchMeta = UpdateCacheManager.patchMetaFile(this, req.versionName)

        val engine = UpdateDownloadEngine(
            context = this,
            pauseRequested = pauseRequested,
            cancelRequested = cancelRequested,
            onProgress = { copied, totalBytes, speed, eta, mirrorLabel, startedAtMs ->
                publishProgress(
                    req = req,
                    copied = copied,
                    totalBytes = totalBytes,
                    speedBps = speed,
                    etaSec = eta,
                    mirrorLabel = mirrorLabel,
                    startedAtMs = startedAtMs,
                    isDelta = true,
                )
            },
        )

        val dlOutcome = engine.executeFile(
            downloadId = "update_delta_${req.versionCode}",
            url = req.deltaUrl,
            targetFile = patchTarget,
            partFile = patchPart,
            metaFile = patchMeta,
            isAutoDownload = req.isAutoDownload,
            requireZipHeader = false,
        )

        when (dlOutcome) {
            DownloadOutcome.Cancelled -> return SmartDeltaOutcome.Cancelled
            is DownloadOutcome.Paused -> return SmartDeltaOutcome.Paused(dlOutcome)
            is DownloadOutcome.Failed -> return SmartDeltaOutcome.FallbackToFull(dlOutcome.reason)
            is DownloadOutcome.Completed -> {
                val actualPatchSha = runCatching { UpdateIntegrityVerifier.computeSha256(dlOutcome.apkFile) }
                    .getOrDefault("")
                if (!actualPatchSha.equals(req.deltaSha256, ignoreCase = true)) {
                    runCatching { dlOutcome.apkFile.delete() }
                    return SmartDeltaOutcome.FallbackToFull("Patch SHA-256 mismatch")
                }

                UpdateRepository.onProgressUpdate(
                    UpdateDownloadState.Patching(req.versionName, req.versionCode, 0f)
                )
                UhUpdateNotification.ensureChannels(this).notify(
                    UhUpdateNotification.NOTIFICATION_ID,
                    UhUpdateNotification.createPatchingNotification(this, req.versionName, 0),
                )

                val rebuiltApk = UpdateCacheManager.apkFile(this, req.versionName)
                val patchResult = UpdateDeltaPatcher.applyPatch(
                    oldApk = baseApk,
                    patchFile = dlOutcome.apkFile,
                    outputApk = rebuiltApk,
                    onProgress = { frac ->
                        UpdateRepository.onProgressUpdate(
                            UpdateDownloadState.Patching(req.versionName, req.versionCode, frac)
                        )
                        UhUpdateNotification.ensureChannels(this).notify(
                            UhUpdateNotification.NOTIFICATION_ID,
                            UhUpdateNotification.createPatchingNotification(
                                this,
                                req.versionName,
                                (frac * 100f).toInt(),
                            ),
                        )
                    },
                )
                runCatching { dlOutcome.apkFile.delete() }

                return patchResult.fold(
                    onSuccess = { SmartDeltaOutcome.ReadyApk(it) },
                    onFailure = { SmartDeltaOutcome.FallbackToFull(it.message ?: "Patch apply failed") },
                )
            }
        }
    }

    private suspend fun runFullApkDownload(req: UpdateRequest, targetKey: String) {
        val engine = UpdateDownloadEngine(
            context = this,
            pauseRequested = pauseRequested,
            cancelRequested = cancelRequested,
            onProgress = { copied, totalBytes, speed, eta, mirrorLabel, startedAtMs ->
                publishProgress(
                    req = req,
                    copied = copied,
                    totalBytes = totalBytes,
                    speedBps = speed,
                    etaSec = eta,
                    mirrorLabel = mirrorLabel,
                    startedAtMs = startedAtMs,
                    isDelta = false,
                )
            },
        )

        when (val outcome = engine.execute(req.versionName, req.versionCode, req.apkUrl, req.isAutoDownload)) {
            DownloadOutcome.Cancelled -> {
                if (activeTargetKey == targetKey) {
                    UhUpdateNotification.cancelAll(this)
                    stopForegroundSafely(removeNotification = true)
                    stopSelf()
                }
            }

            is DownloadOutcome.Paused -> handlePausedOutcome(req, outcome)

            is DownloadOutcome.Failed -> finishWithError(outcome.reason)

            is DownloadOutcome.Completed -> verifyAndStage(
                targetApk = outcome.apkFile,
                req = req,
                allowFullFallback = false,
            )
        }
    }

    private fun handlePausedOutcome(req: UpdateRequest, outcome: DownloadOutcome.Paused) {
        UpdateRepository.onProgressUpdate(
            UpdateDownloadState.Paused(
                versionName = req.versionName,
                versionCode = req.versionCode,
                bytesDownloaded = outcome.bytesDownloaded,
                totalBytes = outcome.totalBytes,
                reason = outcome.reason,
                waitingForPolicy = outcome.waitingForPolicy,
            )
        )
        stopForegroundSafely(removeNotification = false)
        UhUpdateNotification.ensureChannels(this).notify(
            UhUpdateNotification.NOTIFICATION_ID,
            UhUpdateNotification.createPausedNotification(
                this,
                req.versionName,
                outcome.bytesDownloaded,
                outcome.totalBytes,
                outcome.reason,
            ),
        )
        UpdateRepository.refreshCacheSize(this)
        stopSelf()
    }

    private suspend fun verifyAndStage(
        targetApk: File,
        req: UpdateRequest,
        allowFullFallback: Boolean,
    ) {
        UpdateRepository.onProgressUpdate(UpdateDownloadState.Verifying(req.versionName, req.versionCode))
        UhUpdateNotification.ensureChannels(this).notify(
            UhUpdateNotification.NOTIFICATION_ID,
            UhUpdateNotification.createVerifyingNotification(this, req.versionName),
        )

        val verification = UpdateIntegrityVerifier.verifyApk(this, targetApk, req.sha256)
        if (!verification.isValid) {
            runCatching { targetApk.delete() }
            if (allowFullFallback) {
                UHLog.w(
                    "update",
                    "Reconstructed delta APK failed verification (${verification.errorReason}); downloading full APK",
                )
                runFullApkDownload(req, "${req.versionCode}:${req.apkUrl}")
                return
            }
            finishWithError(verification.errorReason ?: "Package verification failed")
            return
        }

        UpdateRepository.refreshCacheSize(this)

        // Keep foreground service alive until PackageInstaller session write + commit finishes!
        PackageInstallerStager.stageApkSuspending(
            context = this,
            apkFile = targetApk,
            versionName = req.versionName,
            versionCode = req.versionCode,
            sha256Verified = verification.sha256Checked,
            sha256Digest = verification.sha256Hex,
            signatureVerified = verification.signatureVerified,
            userInitiatedInstall = false,
        )

        stopForegroundSafely(removeNotification = false)
        stopSelf()
    }

    private fun publishProgress(
        req: UpdateRequest,
        copied: Long,
        totalBytes: Long,
        speedBps: Long?,
        etaSec: Long?,
        mirrorLabel: String,
        startedAtMs: Long,
        isDelta: Boolean,
    ) {
        UpdateRepository.onProgressUpdate(
            UpdateDownloadState.Downloading(
                versionName = req.versionName,
                versionCode = req.versionCode,
                bytesDownloaded = copied,
                totalBytes = totalBytes,
                speedBps = speedBps,
                etaSeconds = etaSec,
                mirrorLabel = mirrorLabel,
                isAutoDownload = req.isAutoDownload,
                isDelta = isDelta,
            )
        )
        UhUpdateNotification.ensureChannels(this).notify(
            UhUpdateNotification.NOTIFICATION_ID,
            UhUpdateNotification.createProgressNotification(
                context = this,
                versionName = req.versionName,
                bytesDownloaded = copied,
                totalBytes = totalBytes,
                speedBps = speedBps,
                etaSeconds = etaSec,
                mirrorLabel = mirrorLabel,
                startedAtMs = startedAtMs,
                isDelta = isDelta,
            ),
        )
    }

    private fun finishWithError(reason: String) {
        UpdateRepository.onProgressUpdate(UpdateDownloadState.Error(reason, canRetry = true))
        stopForegroundSafely(removeNotification = false)
        UhUpdateNotification.ensureChannels(this).notify(
            UhUpdateNotification.NOTIFICATION_ID,
            UhUpdateNotification.createFailedNotification(this, reason),
        )
        UpdateRepository.refreshCacheSize(this)
        stopSelf()
    }

    private fun ensureForegroundContract(versionName: String) {
        if (isForegroundPromoted) return
        val label = versionName.ifBlank { UpdatePrefs.activeVersionName(this) }.ifBlank { "latest" }
        promoteForeground(
            UhUpdateNotification.createProgressNotification(
                context = this,
                versionName = label,
                bytesDownloaded = 0L,
                totalBytes = -1L,
                speedBps = null,
                etaSeconds = null,
                mirrorLabel = "",
            )
        )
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
        isForegroundPromoted = true
    }

    private fun stopForegroundSafely(removeNotification: Boolean) {
        if (!isForegroundPromoted) return
        isForegroundPromoted = false
        runCatching {
            stopForeground(if (removeNotification) STOP_FOREGROUND_REMOVE else STOP_FOREGROUND_DETACH)
        }
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        pauseRequested.set(true)
        downloadJob?.cancel()
        val vName = UpdatePrefs.activeVersionName(this)
        val vCode = UpdatePrefs.activeVersionCode(this)
        val copied = if (vName.isNotBlank()) UpdateCacheManager.partialBytesForVersion(this, vName) else 0L
        if (vName.isNotBlank()) {
            UpdateRepository.onProgressUpdate(
                UpdateDownloadState.Paused(
                    versionName = vName,
                    versionCode = vCode,
                    bytesDownloaded = copied,
                    totalBytes = -1L,
                    reason = "Paused due to system background time limit",
                )
            )
            runCatching {
                UhUpdateNotification.ensureChannels(this).notify(
                    UhUpdateNotification.NOTIFICATION_ID,
                    UhUpdateNotification.createPausedNotification(
                        this,
                        vName,
                        copied,
                        -1L,
                        "Tap to resume update",
                    ),
                )
            }
        }
        stopForegroundSafely(removeNotification = false)
        stopSelf(startId)
    }

    override fun onDestroy() {
        isForegroundPromoted = false
        serviceScope.cancel()
        super.onDestroy()
    }
}

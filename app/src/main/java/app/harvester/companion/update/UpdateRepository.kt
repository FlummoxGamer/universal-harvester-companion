package app.harvester.companion.update

import android.content.Context
import android.content.Intent
import android.os.Build
import app.harvester.companion.BuildConfig
import app.harvester.companion.UHLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Slim coordinator for update availability, Smart Delta eligibility, release history,
 * badge visibility, launch-sheet gating, and download/install lifecycle transitions.
 */
internal object UpdateRepository {

    const val UPDATES_SUBDIR = UpdateCacheManager.UPDATES_SUBDIR

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val checkInFlight = AtomicBoolean(false)
    private val releaseDownloadStarting = AtomicBoolean(false)

    private val _manifest = MutableStateFlow<UpdateManifestInfo?>(null)
    val manifest: StateFlow<UpdateManifestInfo?> = _manifest.asStateFlow()

    private val _releaseHistory = MutableStateFlow<List<ReleaseHistoryItem>>(emptyList())
    val releaseHistory: StateFlow<List<ReleaseHistoryItem>> = _releaseHistory.asStateFlow()

    private val _downloadState = MutableStateFlow<UpdateDownloadState>(UpdateDownloadState.Idle)
    val downloadState: StateFlow<UpdateDownloadState> = _downloadState.asStateFlow()

    private val _updateBadgeVisible = MutableStateFlow(false)
    val updateBadgeVisible: StateFlow<Boolean> = _updateBadgeVisible.asStateFlow()

    private val _showLaunchSheet = MutableStateFlow(false)
    val showLaunchSheet: StateFlow<Boolean> = _showLaunchSheet.asStateFlow()

    private val _lastCheckedMs = MutableStateFlow(0L)
    val lastCheckedMs: StateFlow<Long> = _lastCheckedMs.asStateFlow()

    private val _cacheSizeBytes = MutableStateFlow(0L)
    val cacheSizeBytes: StateFlow<Long> = _cacheSizeBytes.asStateFlow()

    private val _installedFingerprint = MutableStateFlow("")
    val installedFingerprint: StateFlow<String> = _installedFingerprint.asStateFlow()

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var launchSheetPromptedCode: Int = 0

    fun init(context: Context) {
        val appCtx = context.applicationContext
        appContext = appCtx
        _lastCheckedMs.value = UpdatePrefs.getLastCheckedMs(appCtx)
        if (_installedFingerprint.value.isBlank()) {
            _installedFingerprint.value = UpdateIntegrityVerifier.getInstalledSigningFingerprint(appCtx)
        }
        val prevKnownCode = UpdatePrefs.getLastKnownVersionCode(appCtx)
        val prevNotifiedUpgradeCode = UpdatePrefs.getLastUpgradeNotifiedCode(appCtx)
        if (prevKnownCode == 0 && prevNotifiedUpgradeCode == 0) {
            UpdatePrefs.setLastUpgradeNotifiedCode(appCtx, BuildConfig.VERSION_CODE)
        } else if (
            prevKnownCode in 1 until BuildConfig.VERSION_CODE ||
            (prevNotifiedUpgradeCode in 1 until BuildConfig.VERSION_CODE)
        ) {
            UpdatePrefs.setLastUpgradeNotifiedCode(appCtx, BuildConfig.VERSION_CODE)
            UhUpdateNotification.safeNotify(
                appCtx,
                UhUpdateNotification.UPDATED_NOTIFICATION_ID,
                UhUpdateNotification.createUpdatedNotification(appCtx, BuildConfig.VERSION_NAME),
            )
        }
        UpdateCacheManager.cleanStaleApkAfterUpgrade(appCtx)
        refreshCacheSize(appCtx)
        val cur = _downloadState.value
        val alreadyActive = cur is UpdateDownloadState.Downloading ||
            cur is UpdateDownloadState.Patching ||
            cur is UpdateDownloadState.Verifying ||
            cur is UpdateDownloadState.Installing ||
            cur is UpdateDownloadState.ReadyToInstall
        if (!alreadyActive) {
            UpdateCacheManager.restoreVerifiedReadyState(appCtx)?.let { ready ->
                _downloadState.value = ready
                _updateBadgeVisible.value = true
            }
        }
    }

    fun needsNotificationPermissionPrompt(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
        return !UhUpdateNotification.canPostNotifications(context) &&
            !UpdatePrefs.hasPromptedNotificationPermission(context)
    }

    fun checkForUpdatesOnLaunch(context: Context) {
        val appCtx = context.applicationContext
        init(appCtx)
        if (!UpdatePrefs.isAutoCheckEnabled(appCtx)) return
        checkForUpdates(appCtx, userInitiated = false)
    }

    fun checkForUpdates(
        context: Context,
        userInitiated: Boolean = true,
        channelOverride: UpdateChannel? = null,
    ) {
        val appCtx = context.applicationContext
        if (!checkInFlight.compareAndSet(false, true)) return

        val channel = channelOverride ?: UpdatePrefs.getChannel(appCtx)
        if (channelOverride != null) {
            UpdatePrefs.setChannel(appCtx, channelOverride)
        }

        val currentState = _downloadState.value
        val isDownloadBusy = currentState is UpdateDownloadState.Downloading ||
            currentState is UpdateDownloadState.Patching ||
            currentState is UpdateDownloadState.Verifying ||
            currentState is UpdateDownloadState.Installing
        val hasReadyPackage = currentState is UpdateDownloadState.ReadyToInstall

        if (!isDownloadBusy && (!hasReadyPackage || userInitiated)) {
            if (!hasReadyPackage) {
                _downloadState.value = UpdateDownloadState.Checking
            }
        }

        scope.launch {
            try {
                val (fetchedReleases, rawManifest) = coroutineScope {
                    val releasesDeferred = async { UpdateManifestClient.fetchReleaseHistory(appCtx) }
                    val manifestDeferred = async { UpdateManifestClient.fetchManifest(channel) }
                    releasesDeferred.await() to manifestDeferred.await()
                }
                if (fetchedReleases.isNotEmpty()) {
                    _releaseHistory.value = fetchedReleases
                }

                val releaseFallback = UpdateManifestClient.synthesizeManifestFromReleases(channel, fetchedReleases)
                var fetchedManifest = when {
                    rawManifest == null -> releaseFallback
                    releaseFallback != null && releaseFallback.versionCode > rawManifest.versionCode -> releaseFallback
                    else -> rawManifest
                }
                if (fetchedManifest != null) {
                    fetchedManifest = UpdateManifestClient.enrichManifestFromReleases(fetchedManifest, fetchedReleases)
                    if (fetchedManifest.apkSizeBytes <= 0L && fetchedManifest.selectedApkUrl.isNotBlank()) {
                        val probedSize = UpdateManifestClient.probeApkSize(fetchedManifest.selectedApkUrl)
                        if (probedSize > 0L) {
                            fetchedManifest = fetchedManifest.copy(apkSizeBytes = probedSize)
                        }
                    }
                    fetchedManifest = evaluateDeltaEligibility(appCtx, fetchedManifest)
                    _manifest.value = fetchedManifest
                    val now = System.currentTimeMillis()
                    UpdatePrefs.setLastCheckedMs(appCtx, now)
                    _lastCheckedMs.value = now
                }

                recomputeBadge(appCtx, fetchedManifest)
                handlePostCheckState(appCtx, fetchedManifest, channel, userInitiated, isDownloadBusy)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                UHLog.throwable("update", "Update check error", e)
                if (!isDownloadBusy && _downloadState.value !is UpdateDownloadState.ReadyToInstall) {
                    _downloadState.value = UpdateDownloadState.Error(
                        message = e.message ?: "Unable to check for updates",
                        canRetry = true,
                    )
                }
            } finally {
                checkInFlight.set(false)
                refreshCacheSize(appCtx)
            }
        }
    }

    private fun evaluateDeltaEligibility(
        context: Context,
        manifest: UpdateManifestInfo,
    ): UpdateManifestInfo {
        val delta = manifest.deltaPatch ?: return manifest.copy(deltaEligible = false)
        if (manifest.versionCode <= BuildConfig.VERSION_CODE) {
            return manifest.copy(deltaEligible = false)
        }
        if (delta.fromVersionCode != BuildConfig.VERSION_CODE) {
            return manifest.copy(deltaEligible = false)
        }
        if (manifest.channel != UpdateMirrorResolver.defaultChannel()) {
            return manifest.copy(deltaEligible = false)
        }
        val matchesInstalled = UpdateDeltaPatcher.verifyBaseApkMatches(context, delta.fromSha256)
        return manifest.copy(deltaEligible = matchesInstalled)
    }

    private fun maybeShowLaunchSheetOnce(
        context: Context,
        info: UpdateManifestInfo,
        channel: UpdateChannel,
        userInitiated: Boolean,
    ) {
        if (userInitiated) return
        if (UpdatePrefs.isVersionSkipped(context, info.versionCode, channel)) return
        if (launchSheetPromptedCode == info.versionCode) return
        launchSheetPromptedCode = info.versionCode
        _showLaunchSheet.value = true
    }

    private fun handlePostCheckState(
        context: Context,
        info: UpdateManifestInfo?,
        channel: UpdateChannel,
        userInitiated: Boolean,
        isDownloadBusy: Boolean,
    ) {
        if (info == null) {
            if (!isDownloadBusy && _downloadState.value !is UpdateDownloadState.ReadyToInstall) {
                _downloadState.value = UpdateDownloadState.Error(
                    message = "Could not reach the update server. Check your connection and retry.",
                    canRetry = true,
                )
            }
            return
        }

        val isNewer = info.versionCode > BuildConfig.VERSION_CODE
        if (!isNewer) {
            if (!isDownloadBusy) {
                _downloadState.value = UpdateDownloadState.UpToDate(System.currentTimeMillis())
            }
            _showLaunchSheet.value = false
            return
        }

        val existingApk = UpdateCacheManager.findCachedApkForVersion(context, info.versionName)
        if (existingApk != null && UpdateIntegrityVerifier.isValidZipHeader(existingApk)) {
            val verified = UpdateIntegrityVerifier.verifyApk(context, existingApk, info.sha256)
            if (verified.isValid) {
                _downloadState.value = UpdateDownloadState.ReadyToInstall(
                    versionName = info.versionName,
                    versionCode = info.versionCode,
                    apkPath = existingApk.absolutePath,
                    sha256Verified = verified.sha256Checked,
                    sha256Digest = verified.sha256Hex,
                    signatureVerified = verified.signatureVerified,
                    stagedSessionId = null,
                )
                maybeShowLaunchSheetOnce(context, info, channel, userInitiated)
                return
            }
        }

        val cur = _downloadState.value
        val preserveReady = cur is UpdateDownloadState.ReadyToInstall && cur.versionCode >= info.versionCode
        if (!isDownloadBusy && !preserveReady && cur !is UpdateDownloadState.Paused) {
            _downloadState.value = UpdateDownloadState.Idle
        }

        val isSkipped = UpdatePrefs.isVersionSkipped(context, info.versionCode, channel)
        if (!userInitiated && !isSkipped) {
            maybeShowLaunchSheetOnce(context, info, channel, userInitiated = false)
            if (UpdatePrefs.isAutoDownloadEnabled(context) && !isDownloadBusy && !preserveReady) {
                val guardReason = UpdateGuards.autoDownloadBlockReason(context, UpdatePrefs.getNetworkPolicy(context))
                if (guardReason == null) {
                    startDownload(context, info, isAutoDownload = true)
                }
            }
        }
    }

    fun startReleaseDownload(
        context: Context,
        item: ReleaseHistoryItem,
        selectedApkUrl: String,
    ) {
        val cur = _downloadState.value
        val isBusy = cur is UpdateDownloadState.Downloading ||
            cur is UpdateDownloadState.Patching ||
            cur is UpdateDownloadState.Verifying ||
            cur is UpdateDownloadState.Installing
        if (isBusy || !releaseDownloadStarting.compareAndSet(false, true)) return

        val appCtx = context.applicationContext
        val releaseVersionName = item.versionName.ifBlank { item.tagName }
        _downloadState.value = UpdateDownloadState.Downloading(
            versionName = releaseVersionName,
            versionCode = item.versionCode,
            bytesDownloaded = UpdateCacheManager.partialBytesForVersion(appCtx, releaseVersionName),
            totalBytes = item.apkSizeBytes.takeIf { it > 0L } ?: -1L,
            speedBps = null,
            etaSeconds = null,
            mirrorLabel = "Connecting…",
            isAutoDownload = false,
            isDelta = false,
        )
        scope.launch {
            try {
                val channel = if (item.isPrerelease) UpdateChannel.DEV else UpdateChannel.STABLE
                val currentManifest = _manifest.value
                val matchingManifestDelta = if (
                    currentManifest != null &&
                    currentManifest.versionCode == item.versionCode &&
                    currentManifest.channel == channel &&
                    currentManifest.deltaPatch != null
                ) {
                    currentManifest.deltaPatch
                } else {
                    null
                }

                val prefersArm64 = UpdateMirrorResolver.primaryAbi().startsWith("arm64", ignoreCase = true)
                val historyDeltaUrl = if (prefersArm64) item.deltaUrlArm64 else item.deltaUrlArm32
                val historyDelta = if (
                    matchingManifestDelta == null &&
                    item.deltaFromVersionCode == BuildConfig.VERSION_CODE &&
                    historyDeltaUrl.isNotBlank() &&
                    item.deltaSha256.length == 64 &&
                    item.deltaSizeBytes > 0L
                ) {
                    val baseRelease = _releaseHistory.value.firstOrNull {
                        it.versionCode == item.deltaFromVersionCode &&
                            it.isPrerelease == item.isPrerelease &&
                            it.sha256.length == 64
                    }
                    baseRelease?.let { prev ->
                        UpdateDeltaPatchInfo(
                            fromVersionCode = item.deltaFromVersionCode,
                            fromSha256 = prev.sha256,
                            patchUrl = historyDeltaUrl,
                            patchSizeBytes = item.deltaSizeBytes,
                            patchSha256 = item.deltaSha256,
                        )
                    }
                } else {
                    null
                }

                val rawInfo = UpdateManifestInfo(
                    versionCode = item.versionCode,
                    versionName = item.versionName.ifBlank { item.tagName },
                    apkUrlArm64 = item.apkUrlArm64,
                    apkUrlArm32 = item.apkUrlArm32,
                    apkUrl = selectedApkUrl,
                    selectedApkUrl = selectedApkUrl,
                    sha256 = item.sha256,
                    changelog = item.notes,
                    builtAt = item.publishedAt,
                    apkSizeBytes = item.apkSizeBytes,
                    channel = channel,
                    deltaPatch = matchingManifestDelta ?: historyDelta,
                )
                val evaluated = evaluateDeltaEligibility(appCtx, rawInfo)
                startDownload(
                    context = appCtx,
                    info = evaluated,
                    isAutoDownload = false,
                    ignoreNetworkPolicy = true,
                )
            } finally {
                releaseDownloadStarting.set(false)
            }
        }
    }

    fun startDownload(
        context: Context,
        info: UpdateManifestInfo,
        isAutoDownload: Boolean = false,
        ignoreNetworkPolicy: Boolean = false,
    ) {
        val appCtx = context.applicationContext
        val policy = UpdatePrefs.getNetworkPolicy(appCtx)
        val delta = if (info.hasUsableDelta()) info.deltaPatch else null
        val plannedSize = info.effectiveDownloadSizeBytes().coerceAtLeast(-1L)

        if (!ignoreNetworkPolicy) {
            val blocked = if (isAutoDownload) {
                UpdateGuards.autoDownloadBlockReason(appCtx, policy)
            } else {
                UpdateGuards.networkBlockReason(appCtx, policy)
            }
            if (blocked != null) {
                val copied = UpdateCacheManager.partialBytesForVersion(appCtx, info.versionName)
                _downloadState.value = UpdateDownloadState.Paused(
                    versionName = info.versionName,
                    versionCode = info.versionCode,
                    bytesDownloaded = copied,
                    totalBytes = plannedSize,
                    reason = blocked,
                    waitingForPolicy = true,
                )
                UhUpdateNotification.safeNotify(
                    appCtx,
                    UhUpdateNotification.NOTIFICATION_ID,
                    UhUpdateNotification.createPausedNotification(
                        context = appCtx,
                        versionName = info.versionName,
                        bytesDownloaded = copied,
                        totalBytes = plannedSize,
                        reason = blocked,
                    ),
                )
                return
            }
        }

        UpdatePrefs.saveActiveDownloadMeta(
            ctx = appCtx,
            versionCode = info.versionCode,
            versionName = info.versionName,
            apkUrl = info.selectedApkUrl,
            sha256 = info.sha256,
            isAutoDownload = isAutoDownload,
            deltaUrl = delta?.patchUrl.orEmpty(),
            deltaSha256 = delta?.patchSha256.orEmpty(),
            deltaFromSha256 = delta?.fromSha256.orEmpty(),
            deltaSizeBytes = delta?.patchSizeBytes ?: 0L,
        )

        _downloadState.value = UpdateDownloadState.Downloading(
            versionName = info.versionName,
            versionCode = info.versionCode,
            bytesDownloaded = UpdateCacheManager.partialBytesForVersion(appCtx, info.versionName),
            totalBytes = plannedSize,
            speedBps = null,
            etaSeconds = null,
            mirrorLabel = "Connecting…",
            isAutoDownload = isAutoDownload,
            isDelta = delta != null,
        )

        val intent = Intent(appCtx, UhUpdateService::class.java).apply {
            action = UhUpdateService.ACTION_START
            putExtra(UhUpdateService.EXTRA_VERSION_NAME, info.versionName)
            putExtra(UhUpdateService.EXTRA_VERSION_CODE, info.versionCode)
            putExtra(UhUpdateService.EXTRA_APK_URL, info.selectedApkUrl)
            putExtra(UhUpdateService.EXTRA_SHA256, info.sha256)
            putExtra(UhUpdateService.EXTRA_IS_AUTO, isAutoDownload)
            if (delta != null) {
                putExtra(UhUpdateService.EXTRA_DELTA_URL, delta.patchUrl)
                putExtra(UhUpdateService.EXTRA_DELTA_SHA256, delta.patchSha256)
                putExtra(UhUpdateService.EXTRA_DELTA_FROM_SHA256, delta.fromSha256)
                putExtra(UhUpdateService.EXTRA_DELTA_SIZE, delta.patchSizeBytes)
            }
        }
        if (!app.harvester.companion.safeStartForegroundService(appCtx, intent, "update")) {
            _downloadState.value = UpdateDownloadState.Paused(
                versionName = info.versionName,
                versionCode = info.versionCode,
                bytesDownloaded = UpdateCacheManager.partialBytesForVersion(appCtx, info.versionName),
                totalBytes = info.effectiveDownloadSizeBytes(),
                reason = "Paused until app returns to foreground",
                waitingForPolicy = true,
            )
        }
    }

    fun pauseDownload(context: Context) {
        val appCtx = context.applicationContext
        runCatching {
            appCtx.startService(Intent(appCtx, UhUpdateService::class.java).apply {
                action = UhUpdateService.ACTION_PAUSE
            })
        }
    }

    fun resumeDownload(context: Context, ignoreNetworkPolicy: Boolean = false) {
        val appCtx = context.applicationContext
        val policy = UpdatePrefs.getNetworkPolicy(appCtx)
        if (!ignoreNetworkPolicy) {
            val blocked = UpdateGuards.networkBlockReason(appCtx, policy)
            if (blocked != null) {
                val activeName = UpdatePrefs.activeVersionName(appCtx)
                val activeCode = UpdatePrefs.activeVersionCode(appCtx)
                val deltaSize = UpdatePrefs.activeDeltaSizeBytes(appCtx)
                val expectedTotal = if (deltaSize > 0L) deltaSize else (_manifest.value?.apkSizeBytes ?: -1L)
                _downloadState.value = UpdateDownloadState.Paused(
                    versionName = activeName,
                    versionCode = activeCode,
                    bytesDownloaded = UpdateCacheManager.partialBytesForVersion(appCtx, activeName),
                    totalBytes = expectedTotal,
                    reason = blocked,
                    waitingForPolicy = true,
                )
                return
            }
        }
        val resumeIntent = Intent(appCtx, UhUpdateService::class.java).apply {
            action = UhUpdateService.ACTION_RESUME
        }
        if (!app.harvester.companion.safeStartForegroundService(appCtx, resumeIntent, "update")) {
            val activeName = UpdatePrefs.activeVersionName(appCtx)
            val activeCode = UpdatePrefs.activeVersionCode(appCtx)
            val deltaSize = UpdatePrefs.activeDeltaSizeBytes(appCtx)
            val expectedTotal = if (deltaSize > 0L) deltaSize else (_manifest.value?.apkSizeBytes ?: -1L)
            _downloadState.value = UpdateDownloadState.Paused(
                versionName = activeName,
                versionCode = activeCode,
                bytesDownloaded = UpdateCacheManager.partialBytesForVersion(appCtx, activeName),
                totalBytes = expectedTotal,
                reason = "Paused until app returns to foreground",
                waitingForPolicy = true,
            )
        }
    }

    fun cancelDownload(context: Context) {
        val appCtx = context.applicationContext
        runCatching {
            appCtx.startService(Intent(appCtx, UhUpdateService::class.java).apply {
                action = UhUpdateService.ACTION_CANCEL
            })
        }
        UpdatePrefs.clearActiveDownloadMeta(appCtx)
        UhUpdateNotification.cancelAll(appCtx)
        UpdateCacheManager.deletePartialFiles(appCtx)
        _downloadState.value = UpdateDownloadState.Idle
        refreshCacheSize(appCtx)
    }

    fun dismissLaunchSheet() {
        _showLaunchSheet.value = false
    }

    fun skipCurrentVersion(context: Context) {
        val info = _manifest.value ?: return
        UpdatePrefs.setSkippedVersion(context.applicationContext, info.versionCode, info.channel)
        _showLaunchSheet.value = false
        recomputeBadge(context.applicationContext, info)
    }

    fun onProgressUpdate(state: UpdateDownloadState) {
        _downloadState.value = state
    }

    fun onReadyStateUpdated(state: UpdateDownloadState.ReadyToInstall) {
        if (state.versionCode <= BuildConfig.VERSION_CODE) return
        _downloadState.value = state
        _updateBadgeVisible.value = true
        (appContext ?: PackageInstallerStager.currentForegroundActivity())?.let { refreshCacheSize(it) }
    }

    fun onInstallError(context: Context, message: String) {
        _downloadState.value = UpdateDownloadState.Error(message = message, canRetry = true)
        UhUpdateNotification.safeNotify(
            context,
            UhUpdateNotification.READY_NOTIFICATION_ID,
            UhUpdateNotification.createFailedNotification(context, message),
        )
    }

    fun clearUpdateCache(context: Context) {
        val appCtx = context.applicationContext
        UpdateCacheManager.clearAllCachedFiles(appCtx)
        if (_downloadState.value is UpdateDownloadState.ReadyToInstall ||
            _downloadState.value is UpdateDownloadState.Paused
        ) {
            _downloadState.value = UpdateDownloadState.Idle
        }
        refreshCacheSize(appCtx)
    }

    suspend fun verifyCachedApk(context: Context): ApkVerificationResult? = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val apk = UpdateCacheManager.latestCachedApk(appCtx) ?: return@withContext null
        val expectedSha = _manifest.value?.sha256.orEmpty().ifBlank { UpdatePrefs.activeSha256(appCtx) }
        UpdateIntegrityVerifier.verifyApk(appCtx, apk, expectedSha)
    }

    fun refreshCacheSize(context: Context) {
        _cacheSizeBytes.value = UpdateCacheManager.computeCacheSizeBytes(context)
    }

    fun updatesDir(context: Context): File = UpdateCacheManager.updatesDir(context)

    fun safeVersionTag(versionName: String): String = UpdateCacheManager.safeVersionTag(versionName)

    private fun recomputeBadge(context: Context, info: UpdateManifestInfo?) {
        val ready = _downloadState.value is UpdateDownloadState.ReadyToInstall
        val availableAndUnskipped = info != null &&
            info.versionCode > BuildConfig.VERSION_CODE &&
            !UpdatePrefs.isVersionSkipped(context, info.versionCode, info.channel)
        _updateBadgeVisible.value = ready || availableAndUnskipped
    }
}

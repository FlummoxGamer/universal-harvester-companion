package app.harvester.companion.update

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import app.harvester.companion.BuildConfig
import app.harvester.companion.DebugPrefs
import app.harvester.companion.InstallReceiver
import app.harvester.companion.UHLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Single source of truth for update availability, GitHub release history, badge visibility,
 * background APK caching, and download/install lifecycle coordination.
 */
internal object UpdateRepository {

    const val UPDATES_SUBDIR = "updates"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val checkInFlight = AtomicBoolean(false)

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

    fun init(context: Context) {
        val appCtx = context.applicationContext
        appContext = appCtx
        _lastCheckedMs.value = UpdatePrefs.getLastCheckedMs(appCtx)
        if (_installedFingerprint.value.isBlank()) {
            _installedFingerprint.value = UpdateIntegrityVerifier.getInstalledSigningFingerprint(appCtx)
        }
        cleanStaleApkAfterUpgrade(appCtx)
        refreshCacheSize(appCtx)
        restoreExistingReadyOrPartialState(appCtx)
    }

    fun checkForUpdatesOnLaunch(context: Context) {
        val appCtx = context.applicationContext
        init(appCtx)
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
            currentState is UpdateDownloadState.Verifying ||
            currentState is UpdateDownloadState.Installing

        if (!isDownloadBusy) {
            _downloadState.value = UpdateDownloadState.Checking
        }

        scope.launch {
            try {
                val fetchedReleases = UpdateManifestClient.fetchReleaseHistory()
                if (fetchedReleases.isNotEmpty()) {
                    _releaseHistory.value = fetchedReleases
                }

                var fetchedManifest = UpdateManifestClient.fetchManifest(channel)
                if (fetchedManifest != null) {
                    fetchedManifest = UpdateManifestClient.enrichManifestFromReleases(fetchedManifest, fetchedReleases)
                    if (fetchedManifest.apkSizeBytes <= 0L && fetchedManifest.selectedApkUrl.isNotBlank()) {
                        val probedSize = UpdateManifestClient.probeApkSize(fetchedManifest.selectedApkUrl)
                        if (probedSize > 0L) {
                            fetchedManifest = fetchedManifest.copy(apkSizeBytes = probedSize)
                        }
                    }
                    _manifest.value = fetchedManifest
                    val now = System.currentTimeMillis()
                    UpdatePrefs.setLastCheckedMs(appCtx, now)
                    _lastCheckedMs.value = now
                }

                recomputeBadge(appCtx, fetchedManifest)
                handlePostCheckState(appCtx, fetchedManifest, channel, userInitiated, isDownloadBusy)
            } catch (e: Exception) {
                UHLog.throwable("update", "Update check error", e)
                if (!isDownloadBusy) {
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

    private fun handlePostCheckState(
        context: Context,
        info: UpdateManifestInfo?,
        channel: UpdateChannel,
        userInitiated: Boolean,
        isDownloadBusy: Boolean,
    ) {
        if (info == null) {
            if (!isDownloadBusy) {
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

        val existingApk = findCachedApkForVersion(context, info.versionName)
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
                if (!userInitiated && !UpdatePrefs.isVersionSkipped(context, info.versionCode, channel)) {
                    _showLaunchSheet.value = true
                }
                return
            }
        }

        if (!isDownloadBusy && _downloadState.value !is UpdateDownloadState.Paused) {
            _downloadState.value = UpdateDownloadState.Idle
        }

        val isSkipped = UpdatePrefs.isVersionSkipped(context, info.versionCode, channel)
        if (!userInitiated && !isSkipped) {
            _showLaunchSheet.value = true
            if (UpdatePrefs.isAutoDownloadEnabled(context) && !isDownloadBusy) {
                val guardReason = UpdateGuards.autoDownloadBlockReason(context, UpdatePrefs.getNetworkPolicy(context))
                if (guardReason == null) {
                    startDownload(context, info, isAutoDownload = true)
                }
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
        if (!ignoreNetworkPolicy) {
            val blocked = if (isAutoDownload) {
                UpdateGuards.autoDownloadBlockReason(appCtx, policy)
            } else {
                UpdateGuards.networkBlockReason(appCtx, policy)
            }
            if (blocked != null) {
                _downloadState.value = UpdateDownloadState.Paused(
                    versionName = info.versionName,
                    versionCode = info.versionCode,
                    bytesDownloaded = partialBytesForVersion(appCtx, info.versionName),
                    totalBytes = info.apkSizeBytes.coerceAtLeast(-1L),
                    reason = blocked,
                    waitingForPolicy = true,
                )
                UhUpdateNotification.ensureChannels(appCtx).notify(
                    UhUpdateNotification.NOTIFICATION_ID,
                    UhUpdateNotification.createPausedNotification(
                        context = appCtx,
                        versionName = info.versionName,
                        bytesDownloaded = partialBytesForVersion(appCtx, info.versionName),
                        totalBytes = info.apkSizeBytes.coerceAtLeast(-1L),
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
        )

        val intent = Intent(appCtx, UhUpdateService::class.java).apply {
            action = UhUpdateService.ACTION_START
            putExtra(UhUpdateService.EXTRA_VERSION_NAME, info.versionName)
            putExtra(UhUpdateService.EXTRA_VERSION_CODE, info.versionCode)
            putExtra(UhUpdateService.EXTRA_APK_URL, info.selectedApkUrl)
            putExtra(UhUpdateService.EXTRA_SHA256, info.sha256)
            putExtra(UhUpdateService.EXTRA_IS_AUTO, isAutoDownload)
        }
        ContextCompat.startForegroundService(appCtx, intent)
    }

    fun pauseDownload(context: Context) {
        val appCtx = context.applicationContext
        val intent = Intent(appCtx, UhUpdateService::class.java).apply {
            action = UhUpdateService.ACTION_PAUSE
        }
        appCtx.startService(intent)
    }

    fun resumeDownload(context: Context, ignoreNetworkPolicy: Boolean = false) {
        val appCtx = context.applicationContext
        val policy = UpdatePrefs.getNetworkPolicy(appCtx)
        if (!ignoreNetworkPolicy) {
            val blocked = UpdateGuards.networkBlockReason(appCtx, policy)
            if (blocked != null) {
                val activeName = UpdatePrefs.activeVersionName(appCtx)
                val activeCode = UpdatePrefs.activeVersionCode(appCtx)
                _downloadState.value = UpdateDownloadState.Paused(
                    versionName = activeName,
                    versionCode = activeCode,
                    bytesDownloaded = partialBytesForVersion(appCtx, activeName),
                    totalBytes = _manifest.value?.apkSizeBytes ?: -1L,
                    reason = blocked,
                    waitingForPolicy = true,
                )
                return
            }
        }
        val intent = Intent(appCtx, UhUpdateService::class.java).apply {
            action = UhUpdateService.ACTION_RESUME
        }
        ContextCompat.startForegroundService(appCtx, intent)
    }

    fun cancelDownload(context: Context) {
        val appCtx = context.applicationContext
        val intent = Intent(appCtx, UhUpdateService::class.java).apply {
            action = UhUpdateService.ACTION_CANCEL
        }
        runCatching { appCtx.startService(intent) }
        UpdatePrefs.clearActiveDownloadMeta(appCtx)
        UhUpdateNotification.cancelAll(appCtx)
        val dir = updatesDir(appCtx)
        dir.listFiles()?.forEach { f ->
            if (f.name.endsWith(".part") || f.name.endsWith(".meta")) {
                f.delete()
            }
        }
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
        _downloadState.value = state
        _updateBadgeVisible.value = true
        (appContext ?: PackageInstallerStager.currentForegroundActivity())?.let { refreshCacheSize(it) }
    }

    fun onInstallError(context: Context, message: String) {
        _downloadState.value = UpdateDownloadState.Error(message = message, canRetry = true)
        UhUpdateNotification.ensureChannels(context).notify(
            UhUpdateNotification.READY_NOTIFICATION_ID,
            UhUpdateNotification.createFailedNotification(context, message),
        )
    }

    fun clearUpdateCache(context: Context) {
        val appCtx = context.applicationContext
        UhUpdateNotification.cancelAll(appCtx)
        runCatching {
            PackageInstallerStager.abandonStaleSessions(appCtx.packageManager.packageInstaller)
        }
        runCatching {
            val dir = updatesDir(appCtx)
            if (dir.exists()) {
                dir.listFiles()?.forEach { f ->
                    if (f.isFile) f.delete()
                }
            }
        }
        UpdatePrefs.clearActiveDownloadMeta(appCtx)
        DebugPrefs.setPendingApk(appCtx, null)
        PackageInstallerStager.clearPending()
        if (_downloadState.value is UpdateDownloadState.ReadyToInstall ||
            _downloadState.value is UpdateDownloadState.Paused
        ) {
            _downloadState.value = UpdateDownloadState.Idle
        }
        refreshCacheSize(appCtx)
    }

    suspend fun verifyCachedApk(context: Context): ApkVerificationResult? = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val apk = latestCachedApk(appCtx) ?: return@withContext null
        val expectedSha = _manifest.value?.sha256.orEmpty().ifBlank { UpdatePrefs.activeSha256(appCtx) }
        UpdateIntegrityVerifier.verifyApk(appCtx, apk, expectedSha)
    }

    fun refreshCacheSize(context: Context) {
        val dir = updatesDir(context.applicationContext)
        val bytes = dir.listFiles()?.filter { it.isFile }?.sumOf { it.length() } ?: 0L
        _cacheSizeBytes.value = bytes
    }

    fun updatesDir(context: Context): File =
        File(context.applicationContext.cacheDir, UPDATES_SUBDIR).apply { mkdirs() }

    fun safeVersionTag(versionName: String): String =
        versionName.replace(Regex("""[^A-Za-z0-9._-]"""), "_").ifBlank { "latest" }

    private fun findCachedApkForVersion(context: Context, versionName: String): File? {
        val safe = safeVersionTag(versionName)
        val file = File(updatesDir(context), "uh_update_$safe.apk")
        return file.takeIf { it.exists() && it.length() > 0L }
    }

    private fun latestCachedApk(context: Context): File? {
        return updatesDir(context)
            .listFiles()
            ?.filter { it.isFile && it.name.endsWith(".apk") }
            ?.maxByOrNull { it.lastModified() }
    }

    private fun partialBytesForVersion(context: Context, versionName: String): Long {
        if (versionName.isBlank()) return 0L
        val safe = safeVersionTag(versionName)
        val part = File(updatesDir(context), "uh_update_$safe.apk.part")
        return if (part.exists()) part.length() else 0L
    }

    private fun restoreExistingReadyOrPartialState(context: Context) {
        val activeCode = UpdatePrefs.activeVersionCode(context)
        val activeName = UpdatePrefs.activeVersionName(context)
        if (activeCode > BuildConfig.VERSION_CODE && activeName.isNotBlank()) {
            val cachedApk = findCachedApkForVersion(context, activeName)
            if (cachedApk != null && UpdateIntegrityVerifier.isValidZipHeader(cachedApk)) {
                val res = UpdateIntegrityVerifier.verifyApk(context, cachedApk, UpdatePrefs.activeSha256(context))
                if (res.isValid) {
                    _downloadState.value = UpdateDownloadState.ReadyToInstall(
                        versionName = activeName,
                        versionCode = activeCode,
                        apkPath = cachedApk.absolutePath,
                        sha256Verified = res.sha256Checked,
                        sha256Digest = res.sha256Hex,
                        signatureVerified = res.signatureVerified,
                        stagedSessionId = null,
                    )
                    _updateBadgeVisible.value = true
                }
            }
        }
    }

    private fun cleanStaleApkAfterUpgrade(context: Context) {
        val activeCode = UpdatePrefs.activeVersionCode(context)
        if (activeCode in 1..BuildConfig.VERSION_CODE) {
            clearUpdateCache(context)
            UpdatePrefs.clearSkippedVersion(context)
            InstallReceiver.cleanLegacyDownloadApks(context)
            return
        }
        // Clean orphaned APKs whose versionCode <= installed BuildConfig.VERSION_CODE
        val pm = context.packageManager
        runCatching {
            updatesDir(context).listFiles()?.forEach { f ->
                if (f.isFile && f.name.endsWith(".apk")) {
                    val pkgInfo = pm.getPackageArchiveInfo(f.absolutePath, 0)
                    val code = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                        pkgInfo?.longVersionCode ?: 0L
                    } else {
                        @Suppress("DEPRECATION")
                        (pkgInfo?.versionCode ?: 0).toLong()
                    }
                    if (pkgInfo == null || code <= BuildConfig.VERSION_CODE.toLong()) {
                        f.delete()
                    }
                }
            }
        }
    }

    private fun recomputeBadge(context: Context, info: UpdateManifestInfo?) {
        val ready = _downloadState.value is UpdateDownloadState.ReadyToInstall
        val availableAndUnskipped = info != null &&
            info.versionCode > BuildConfig.VERSION_CODE &&
            !UpdatePrefs.isVersionSkipped(context, info.versionCode, info.channel)
        _updateBadgeVisible.value = ready || availableAndUnskipped
    }
}

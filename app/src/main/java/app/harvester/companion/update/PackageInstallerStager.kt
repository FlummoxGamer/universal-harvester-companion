package app.harvester.companion.update

import android.app.Activity
import android.app.Application
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import app.harvester.companion.BuildConfig
import app.harvester.companion.DebugPrefs
import app.harvester.companion.UHLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Pure native Android [PackageInstaller] session coordinator.
 *
 * - Android 12+ (API 31+): sets `USER_ACTION_NOT_REQUIRED` + `setAppPackageName` for zero-tap
 *   silent self-updates once UH Browser is the installer of record and Auto-Install is enabled.
 * - Android 8-11 (API 26-30) and initial migration installs: commits directly through the native
 *   [PackageInstaller] session so Android shows a single direct system Update dialog with ZERO
 *   third-party "Select installer" chooser drawer.
 * - Background completion: maintains an ongoing "Installing Update" notification via
 *   [PackageInstaller.SessionCallback] across both silent and user-confirmed installs until complete.
 */
internal object PackageInstallerStager {

    @Volatile
    private var callbacksRegistered = false

    @Volatile
    private var sessionCallbackRegistered = false

    @Volatile
    private var resumedActivityRef: WeakReference<Activity>? = null

    @Volatile
    private var pendingConfirmIntent: Intent? = null

    @Volatile
    private var pendingApkFile: File? = null

    @Volatile
    private var pendingVersionName: String = ""

    @Volatile
    private var activeInstallSessionId: Int = -1

    @Volatile
    private var activeInstallVersionName: String = ""

    @Volatile
    private var lastReportedInstallPct: Int = -1

    @Volatile
    private var autoPromptedApkKey: String = ""

    @Volatile
    private var awaitingInstallPermissionForKey: String = ""

    @Volatile
    private var installPermissionDialogShowing: Boolean = false

    private val stagingInFlight = AtomicBoolean(false)

    private val stagingScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun apkKeyFor(file: File?): String =
        if (file == null) "" else "${file.absolutePath}|${file.length()}|${file.lastModified()}"

    fun registerLifecycle(app: Application) {
        if (callbacksRegistered) return
        callbacksRegistered = true
        ensureSessionCallbackRegistered(app)
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityResumed(activity: Activity) {
                resumedActivityRef = WeakReference(activity)
            }

            override fun onActivityPaused(activity: Activity) {
                if (resumedActivityRef?.get() === activity) {
                    resumedActivityRef = null
                }
            }

            override fun onActivityCreated(a: Activity, b: Bundle?) = Unit
            override fun onActivityStarted(a: Activity) = Unit
            override fun onActivityStopped(a: Activity) = Unit
            override fun onActivitySaveInstanceState(a: Activity, out: Bundle) = Unit
            override fun onActivityDestroyed(a: Activity) = Unit
        })
    }

    private fun ensureSessionCallbackRegistered(context: Context) {
        if (sessionCallbackRegistered) return
        val appCtx = context.applicationContext
        runCatching {
            val installer = appCtx.packageManager.packageInstaller
            installer.registerSessionCallback(
                object : PackageInstaller.SessionCallback() {
                    override fun onCreated(sessionId: Int) = Unit

                    override fun onBadgingChanged(sessionId: Int) = Unit

                    override fun onActiveChanged(sessionId: Int, active: Boolean) {
                        if (sessionId != activeInstallSessionId || !active) return
                        val label = activeInstallVersionName.ifBlank { pendingVersionName }
                        if (label.isBlank()) return
                        val pct = lastReportedInstallPct.takeIf { it in 0..99 } ?: -1
                        UpdateRepository.onProgressUpdate(UpdateDownloadState.Installing(label))
                        runCatching { UhUpdateNotification.ensureChannels(appCtx).cancel(UhUpdateNotification.READY_NOTIFICATION_ID) }
                        UhUpdateNotification.safeNotify(
                            appCtx,
                            UhUpdateNotification.NOTIFICATION_ID,
                            UhUpdateNotification.createInstallingNotification(appCtx, label, pct),
                        )
                    }

                    override fun onProgressChanged(sessionId: Int, progress: Float) {
                        if (sessionId != activeInstallSessionId) return
                        val label = activeInstallVersionName.ifBlank { pendingVersionName }
                        if (label.isBlank()) return
                        val pct = (progress * 100f).toInt().coerceIn(0, 99)
                        if (pct != lastReportedInstallPct && (pct - lastReportedInstallPct >= 4 || lastReportedInstallPct < 0)) {
                            lastReportedInstallPct = pct
                            UpdateRepository.onProgressUpdate(UpdateDownloadState.Installing(label))
                            runCatching { UhUpdateNotification.ensureChannels(appCtx).cancel(UhUpdateNotification.READY_NOTIFICATION_ID) }
                            UhUpdateNotification.safeNotify(
                                appCtx,
                                UhUpdateNotification.NOTIFICATION_ID,
                                UhUpdateNotification.createInstallingNotification(appCtx, label, pct),
                            )
                        }
                    }

                    override fun onFinished(sessionId: Int, success: Boolean) {
                        if (sessionId != activeInstallSessionId) return
                        activeInstallSessionId = -1
                        lastReportedInstallPct = -1
                        if (!success) {
                            UhUpdateNotification.cancelProgress(appCtx)
                        }
                    }
                },
                Handler(Looper.getMainLooper()),
            )
            sessionCallbackRegistered = true
        }
    }

    fun currentForegroundActivity(): Activity? =
        resumedActivityRef?.get()?.takeIf { !it.isFinishing && !it.isDestroyed }

    fun canAutoInstallSilently(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false
        return runCatching {
            val info = context.packageManager.getInstallSourceInfo(context.packageName)
            info.installingPackageName == context.packageName
        }.getOrDefault(false)
    }

    fun stageApk(
        context: Context,
        apkFile: File,
        versionName: String,
        versionCode: Int,
        sha256Verified: Boolean,
        sha256Digest: String,
        signatureVerified: Boolean,
        userInitiatedInstall: Boolean = false,
    ) {
        stagingScope.launch {
            stageApkSuspending(
                context = context,
                apkFile = apkFile,
                versionName = versionName,
                versionCode = versionCode,
                sha256Verified = sha256Verified,
                sha256Digest = sha256Digest,
                signatureVerified = signatureVerified,
                userInitiatedInstall = userInitiatedInstall,
            )
        }
    }

    suspend fun stageApkSuspending(
        context: Context,
        apkFile: File,
        versionName: String,
        versionCode: Int,
        sha256Verified: Boolean,
        sha256Digest: String,
        signatureVerified: Boolean,
        userInitiatedInstall: Boolean = false,
    ) = withContext(Dispatchers.IO) {
        if (!stagingInFlight.compareAndSet(false, true)) {
            return@withContext
        }
        try {
            val appCtx = context.applicationContext
            ensureSessionCallbackRegistered(appCtx)
            pendingApkFile = apkFile
            pendingVersionName = versionName
            DebugPrefs.setPendingApk(appCtx, apkFile.absolutePath)

            val apkKey = apkKeyFor(apkFile)
            val installer = appCtx.packageManager.packageInstaller
            if (!userInitiatedInstall) {
                if (autoPromptedApkKey == apkKey) {
                    return@withContext
                }
                val liveSessionId = activeInstallSessionId
                if (liveSessionId != -1 && runCatching { installer.getSessionInfo(liveSessionId) != null }.getOrDefault(false)) {
                    return@withContext
                }
            }

            val autoInstall = UpdatePrefs.isAutoInstallEnabled(appCtx)
            if (!userInitiatedInstall && !autoInstall) {
                UhUpdateNotification.cancelProgress(appCtx)
                UpdateRepository.onReadyStateUpdated(
                    UpdateDownloadState.ReadyToInstall(
                        versionName = versionName,
                        versionCode = versionCode,
                        apkPath = apkFile.absolutePath,
                        sha256Verified = sha256Verified,
                        sha256Digest = sha256Digest,
                        signatureVerified = signatureVerified,
                        stagedSessionId = null,
                    )
                )
                UhUpdateNotification.safeNotify(
                    appCtx,
                    UhUpdateNotification.READY_NOTIFICATION_ID,
                    UhUpdateNotification.createReadyNotification(appCtx, versionName),
                )
                return@withContext
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                !appCtx.packageManager.canRequestPackageInstalls()
            ) {
                UhUpdateNotification.cancelProgress(appCtx)
                UpdateRepository.onReadyStateUpdated(
                    UpdateDownloadState.ReadyToInstall(
                        versionName = versionName,
                        versionCode = versionCode,
                        apkPath = apkFile.absolutePath,
                        sha256Verified = sha256Verified,
                        sha256Digest = sha256Digest,
                        signatureVerified = signatureVerified,
                        stagedSessionId = null,
                    )
                )
                UhUpdateNotification.safeNotify(
                    appCtx,
                    UhUpdateNotification.READY_NOTIFICATION_ID,
                    UhUpdateNotification.createReadyNotification(appCtx, versionName),
                )
                currentForegroundActivity()?.let { host ->
                    host.runOnUiThread { promptInstallPermission(host, apkFile) }
                }
                return@withContext
            }

            pendingConfirmIntent = null
            UpdateRepository.onProgressUpdate(UpdateDownloadState.Installing(versionName))
            runCatching { UhUpdateNotification.ensureChannels(appCtx).cancel(UhUpdateNotification.READY_NOTIFICATION_ID) }
            UhUpdateNotification.safeNotify(
                appCtx,
                UhUpdateNotification.NOTIFICATION_ID,
                UhUpdateNotification.createInstallingNotification(appCtx, versionName, progressPct = 0),
            )

            var session: PackageInstaller.Session? = null
            try {
                abandonStaleSessions(installer)

                val totalBytes = apkFile.length().coerceAtLeast(1L)
                val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                    setSize(totalBytes)
                    setAppPackageName(appCtx.packageName)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        val mode = if (autoInstall || userInitiatedInstall) {
                            PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED
                        } else {
                            PackageInstaller.SessionParams.USER_ACTION_REQUIRED
                        }
                        setRequireUserAction(mode)
                    }
                }
                val sessionId = installer.createSession(params)
                activeInstallSessionId = sessionId
                activeInstallVersionName = versionName
                lastReportedInstallPct = 0
                session = installer.openSession(sessionId)

                val buf = ByteArray(128 * 1024)
                var written = 0L
                var lastStagePct = -1
                session.openWrite("base.apk", 0L, totalBytes).use { out ->
                    apkFile.inputStream().use { input ->
                        while (true) {
                            val read = input.read(buf)
                            if (read <= 0) break
                            out.write(buf, 0, read)
                            written += read
                            val stageFrac = (written.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                            val stagePct = (stageFrac * 50f).toInt().coerceIn(0, 50)
                            if (stagePct - lastStagePct >= 5) {
                                lastStagePct = stagePct
                                lastReportedInstallPct = stagePct
                                runCatching { session.setStagingProgress(stageFrac * 0.5f) }
                                UhUpdateNotification.safeNotify(
                                    appCtx,
                                    UhUpdateNotification.NOTIFICATION_ID,
                                    UhUpdateNotification.createInstallingNotification(appCtx, versionName, stagePct),
                                )
                            }
                        }
                    }
                    session.fsync(out)
                }

                lastReportedInstallPct = 55
                UhUpdateNotification.safeNotify(
                    appCtx,
                    UhUpdateNotification.NOTIFICATION_ID,
                    UhUpdateNotification.createInstallingNotification(appCtx, versionName, progressPct = 55),
                )

                val callbackIntent = Intent(appCtx, UpdateInstallStatusReceiver::class.java).apply {
                    action = UpdateInstallStatusReceiver.ACTION_INSTALL_STATUS
                    putExtra(UpdateInstallStatusReceiver.EXTRA_VERSION_NAME, versionName)
                    putExtra(UpdateInstallStatusReceiver.EXTRA_APK_PATH, apkFile.absolutePath)
                }
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
                val pi = PendingIntent.getBroadcast(appCtx, sessionId, callbackIntent, flags)
                session.commit(pi.intentSender)
                session.close()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                runCatching { session?.abandon() }
                activeInstallSessionId = -1
                lastReportedInstallPct = -1
                UHLog.throwable("update", "PackageInstaller session commit failed", e)
                UhUpdateNotification.cancelProgress(appCtx)
                UpdateRepository.onReadyStateUpdated(
                    UpdateDownloadState.ReadyToInstall(
                        versionName = versionName,
                        versionCode = versionCode,
                        apkPath = apkFile.absolutePath,
                        sha256Verified = sha256Verified,
                        sha256Digest = sha256Digest,
                        signatureVerified = signatureVerified,
                        stagedSessionId = null,
                    )
                )
                UhUpdateNotification.safeNotify(
                    appCtx,
                    UhUpdateNotification.READY_NOTIFICATION_ID,
                    UhUpdateNotification.createReadyNotification(appCtx, versionName),
                )
            }
        } finally {
            stagingInFlight.set(false)
        }
    }

    fun onPendingUserAction(context: Context, confirmIntent: Intent?, versionName: String, apkPath: String?) {
        val appCtx = context.applicationContext
        ensureSessionCallbackRegistered(appCtx)
        val file = apkPath?.takeIf { it.isNotBlank() }?.let(::File) ?: pendingApkFile
        if (file != null) {
            pendingApkFile = file
        }
        val apkKey = apkKeyFor(file)
        val label = versionName.ifBlank { pendingVersionName }
        activeInstallVersionName = label
        // Reset last reported pct so the very next SessionCallback progress tick after user approval posts the notification.
        lastReportedInstallPct = -1
        val activeHost = currentForegroundActivity()
        if (activeHost != null && confirmIntent != null) {
            pendingConfirmIntent = null
            if (apkKey.isNotBlank()) {
                autoPromptedApkKey = apkKey
            }
            UhUpdateNotification.cancelProgress(appCtx)
            activeHost.runOnUiThread {
                runCatching {
                    activeHost.startActivity(confirmIntent)
                }.onFailure { e ->
                    UHLog.w("update", "Direct PackageInstaller confirmation failed (${e.message})")
                    pendingConfirmIntent = confirmIntent
                    autoPromptedApkKey = ""
                    UhUpdateNotification.safeNotify(
                        appCtx,
                        UhUpdateNotification.READY_NOTIFICATION_ID,
                        UhUpdateNotification.createReadyNotification(appCtx, label),
                    )
                }
            }
        } else {
            pendingConfirmIntent = confirmIntent
            UhUpdateNotification.cancelProgress(appCtx)
            UhUpdateNotification.safeNotify(
                appCtx,
                UhUpdateNotification.READY_NOTIFICATION_ID,
                UhUpdateNotification.createReadyNotification(appCtx, label),
            )
        }
    }

    fun onSessionAbortedOrFailed() {
        activeInstallSessionId = -1
        lastReportedInstallPct = -1
        pendingConfirmIntent = null
    }

    fun installOrPrompt(activity: Activity, apkFile: File, versionName: String) {
        if (!apkFile.exists() || apkFile.length() == 0L) {
            UpdateRepository.onInstallError(activity, "Cached update file is missing. Please download again.")
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !activity.packageManager.canRequestPackageInstalls()
        ) {
            pendingApkFile = apkFile
            pendingVersionName = versionName
            DebugPrefs.setPendingApk(activity, apkFile.absolutePath)
            promptInstallPermission(activity, apkFile)
            return
        }

        val apkKey = apkKeyFor(apkFile)
        awaitingInstallPermissionForKey = ""
        autoPromptedApkKey = ""

        val staged = pendingConfirmIntent
        if (staged != null) {
            pendingConfirmIntent = null
            autoPromptedApkKey = apkKey
            val launched = runCatching { activity.startActivity(staged) }.isSuccess
            if (launched) return
            autoPromptedApkKey = ""
        }

        if (stagingInFlight.get()) return

        val state = UpdateRepository.downloadState.value
        val readyVersionCode = (state as? UpdateDownloadState.ReadyToInstall)?.versionCode
            ?: UpdatePrefs.activeVersionCode(activity)
        val readyShaOk = (state as? UpdateDownloadState.ReadyToInstall)?.sha256Verified ?: true
        val readyDigest = (state as? UpdateDownloadState.ReadyToInstall)?.sha256Digest
            ?: UpdatePrefs.activeSha256(activity)
        val readySigOk = (state as? UpdateDownloadState.ReadyToInstall)?.signatureVerified ?: true

        stageApk(
            context = activity,
            apkFile = apkFile,
            versionName = versionName,
            versionCode = readyVersionCode,
            sha256Verified = readyShaOk,
            sha256Digest = readyDigest,
            signatureVerified = readySigOk,
            userInitiatedInstall = true,
        )
    }

    fun resumePendingInstallIfPossible(activity: Activity, forcePrompt: Boolean = false) {
        UpdateCacheManager.cleanStaleApkAfterUpgrade(activity)
        if (stagingInFlight.get()) return

        val path = DebugPrefs.pendingApk(activity) ?: return
        val apk = File(path)
        if (!apk.exists() || apk.length() == 0L) {
            UpdateCacheManager.clearAllCachedFiles(activity)
            return
        }
        val archiveCode = UpdateIntegrityVerifier.getArchiveVersionCode(activity.packageManager, apk.absolutePath)
        if (archiveCode == null || archiveCode <= BuildConfig.VERSION_CODE.toLong()) {
            UpdateCacheManager.clearAllCachedFiles(activity)
            return
        }

        val apkKey = apkKeyFor(apk)
        val hasPermission = Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
            activity.packageManager.canRequestPackageInstalls()
        if (!hasPermission) {
            if (forcePrompt) promptInstallPermission(activity, apk)
            return
        }

        val returnedFromPermissionSettings = awaitingInstallPermissionForKey == apkKey
        val staged = pendingConfirmIntent
        if (staged != null && (forcePrompt || returnedFromPermissionSettings || (UpdatePrefs.isAutoInstallEnabled(activity) && autoPromptedApkKey != apkKey))) {
            pendingConfirmIntent = null
            awaitingInstallPermissionForKey = ""
            autoPromptedApkKey = apkKey
            val launched = runCatching { activity.startActivity(staged) }.isSuccess
            if (launched) return
            autoPromptedApkKey = ""
        }

        if (!forcePrompt && !returnedFromPermissionSettings) {
            // Normal onResume() should never re-stage or spawn a second confirmation prompt.
            return
        }

        if (!forcePrompt && !UpdatePrefs.isAutoInstallEnabled(activity)) {
            return
        }

        awaitingInstallPermissionForKey = ""
        if (forcePrompt) {
            autoPromptedApkKey = ""
        } else if (autoPromptedApkKey == apkKey) {
            return
        }

        val activeName = UpdatePrefs.activeVersionName(activity).ifBlank { pendingVersionName }
        val activeCode = UpdatePrefs.activeVersionCode(activity)
        val expectedSha = UpdatePrefs.activeSha256(activity)
        if (activeCode in 1..BuildConfig.VERSION_CODE || expectedSha.isBlank()) {
            UpdateCacheManager.clearAllCachedFiles(activity)
            return
        }
        val appCtx = activity.applicationContext
        stagingScope.launch {
            val postCleanupCode = UpdateIntegrityVerifier.getArchiveVersionCode(appCtx.packageManager, apk.absolutePath)
            if (!apk.exists() || postCleanupCode == null || postCleanupCode <= BuildConfig.VERSION_CODE.toLong()) {
                UpdateCacheManager.clearAllCachedFiles(appCtx)
                return@launch
            }
            val verified = UpdateIntegrityVerifier.verifyApk(appCtx, apk, expectedSha)
            if (!verified.isValid) {
                UpdateCacheManager.clearAllCachedFiles(appCtx)
                UpdateRepository.onInstallError(
                    appCtx,
                    verified.errorReason ?: "Package verification failed",
                )
                return@launch
            }
            stageApkSuspending(
                context = appCtx,
                apkFile = apk,
                versionName = activeName,
                versionCode = activeCode,
                sha256Verified = verified.sha256Checked,
                sha256Digest = verified.sha256Hex,
                signatureVerified = verified.signatureVerified,
                userInitiatedInstall = forcePrompt,
            )
        }
    }

    fun abandonStaleSessions(installer: PackageInstaller) {
        runCatching {
            for (info in installer.mySessions) {
                runCatching { installer.abandonSession(info.sessionId) }
            }
        }
    }

    fun clearPending() {
        pendingConfirmIntent = null
        pendingApkFile = null
        pendingVersionName = ""
        activeInstallSessionId = -1
        lastReportedInstallPct = -1
        autoPromptedApkKey = ""
        awaitingInstallPermissionForKey = ""
        installPermissionDialogShowing = false
    }

    private fun promptInstallPermission(activity: Activity, apk: File) {
        if (activity.isFinishing || activity.isDestroyed || installPermissionDialogShowing) return
        val apkKey = apkKeyFor(apk)
        DebugPrefs.setPendingApk(activity, apk.absolutePath)
        awaitingInstallPermissionForKey = apkKey
        installPermissionDialogShowing = true
        MaterialAlertDialogBuilder(activity)
            .setTitle("Install Permission Needed")
            .setMessage(
                "Allow UH Browser to install updates from this source. Once enabled, return to finish updating automatically."
            )
            .setPositiveButton("Open Settings") { _, _ ->
                val intent = Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${activity.packageName}"),
                )
                activity.startActivity(intent)
            }
            .setNegativeButton("Later") { _, _ ->
                awaitingInstallPermissionForKey = ""
            }
            .setOnDismissListener {
                installPermissionDialogShowing = false
            }
            .show()
    }
}

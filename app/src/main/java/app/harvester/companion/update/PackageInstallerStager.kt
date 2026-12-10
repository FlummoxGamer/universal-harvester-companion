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
import android.provider.Settings
import androidx.core.content.FileProvider
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import app.harvester.companion.DebugPrefs
import app.harvester.companion.UHLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import java.lang.ref.WeakReference

/**
 * Stages verified update APKs in a background [PackageInstaller] session and delivers
 * an instant install confirmation prompt when the app is visible (or on return from
 * Unknown App Sources permission settings).
 */
internal object PackageInstallerStager {

    @Volatile
    private var callbacksRegistered = false

    @Volatile
    private var resumedActivityRef: WeakReference<Activity>? = null

    @Volatile
    private var pendingConfirmIntent: Intent? = null

    @Volatile
    private var pendingApkFile: File? = null

    private val stagingScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var pendingVersionName: String = ""

    fun registerLifecycle(app: Application) {
        if (callbacksRegistered) return
        callbacksRegistered = true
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

    fun currentForegroundActivity(): Activity? =
        resumedActivityRef?.get()?.takeIf { !it.isFinishing && !it.isDestroyed }

    fun stageApk(
        context: Context,
        apkFile: File,
        versionName: String,
        versionCode: Int,
        sha256Verified: Boolean,
        sha256Digest: String,
        signatureVerified: Boolean,
    ) {
        val appCtx = context.applicationContext
        pendingApkFile = apkFile
        pendingVersionName = versionName
        DebugPrefs.setPendingApk(appCtx, apkFile.absolutePath)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !appCtx.packageManager.canRequestPackageInstalls()
        ) {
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
            UhUpdateNotification.ensureChannels(appCtx)
                .notify(UhUpdateNotification.READY_NOTIFICATION_ID, UhUpdateNotification.createReadyNotification(appCtx, versionName))
            val host = currentForegroundActivity()
            if (host != null) {
                host.runOnUiThread { promptInstallPermission(host, apkFile) }
            }
            return
        }

        UpdateRepository.onProgressUpdate(UpdateDownloadState.Installing(versionName))
        UhUpdateNotification.ensureChannels(appCtx).notify(
            UhUpdateNotification.NOTIFICATION_ID,
            UhUpdateNotification.createInstallingNotification(appCtx, versionName),
        )

        stagingScope.launch {
            var session: PackageInstaller.Session? = null
            try {
                val installer = appCtx.packageManager.packageInstaller
                abandonStaleSessions(installer)

                val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                    setSize(apkFile.length())
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
                    }
                }
                val sessionId = installer.createSession(params)
                session = installer.openSession(sessionId)

                session.openWrite("base.apk", 0L, apkFile.length()).use { out ->
                    apkFile.inputStream().use { input ->
                        input.copyTo(out, 64 * 1024)
                    }
                    session.fsync(out)
                }

                UpdateRepository.onReadyStateUpdated(
                    UpdateDownloadState.ReadyToInstall(
                        versionName = versionName,
                        versionCode = versionCode,
                        apkPath = apkFile.absolutePath,
                        sha256Verified = sha256Verified,
                        sha256Digest = sha256Digest,
                        signatureVerified = signatureVerified,
                        stagedSessionId = sessionId,
                    )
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
            } catch (e: Exception) {
                runCatching { session?.abandon() }
                UHLog.throwable("update", "PackageInstaller staging failed; falling back to FileProvider", e)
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
                UhUpdateNotification.ensureChannels(appCtx)
                    .notify(UhUpdateNotification.READY_NOTIFICATION_ID, UhUpdateNotification.createReadyNotification(appCtx, versionName))
                currentForegroundActivity()?.let { host ->
                    host.runOnUiThread { launchFileProviderInstaller(host, apkFile) }
                }
            }
        }
    }

    fun onPendingUserAction(context: Context, confirmIntent: Intent?, versionName: String, apkPath: String?) {
        val appCtx = context.applicationContext
        UhUpdateNotification.cancelProgress(appCtx)
        pendingConfirmIntent = confirmIntent
        if (!apkPath.isNullOrBlank()) {
            pendingApkFile = File(apkPath)
        }
        val activeHost = currentForegroundActivity()
        if (activeHost != null && confirmIntent != null) {
            pendingConfirmIntent = null
            activeHost.runOnUiThread {
                try {
                    activeHost.startActivity(confirmIntent)
                } catch (e: Exception) {
                    UHLog.w("update", "Instant prompt launch failed (${e.message}), trying FileProvider fallback")
                    val fallbackFile = pendingApkFile ?: apkPath?.let { File(it) }
                    if (fallbackFile != null && fallbackFile.exists()) {
                        launchFileProviderInstaller(activeHost, fallbackFile)
                    }
                }
            }
        } else {
            UhUpdateNotification.ensureChannels(appCtx)
                .notify(
                    UhUpdateNotification.READY_NOTIFICATION_ID,
                    UhUpdateNotification.createReadyNotification(appCtx, versionName.ifBlank { pendingVersionName }),
                )
        }
    }

    fun installOrPrompt(activity: Activity, apkFile: File, versionName: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !activity.packageManager.canRequestPackageInstalls()
        ) {
            pendingApkFile = apkFile
            pendingVersionName = versionName
            DebugPrefs.setPendingApk(activity, apkFile.absolutePath)
            promptInstallPermission(activity, apkFile)
            return
        }

        val staged = pendingConfirmIntent
        if (staged != null) {
            pendingConfirmIntent = null
            try {
                activity.startActivity(staged)
                return
            } catch (_: Exception) {}
        }

        val state = UpdateRepository.downloadState.value
        if (state is UpdateDownloadState.ReadyToInstall && state.stagedSessionId == null) {
            stageApk(
                context = activity,
                apkFile = apkFile,
                versionName = state.versionName,
                versionCode = state.versionCode,
                sha256Verified = state.sha256Verified,
                sha256Digest = state.sha256Digest,
                signatureVerified = state.signatureVerified,
            )
            return
        }

        launchFileProviderInstaller(activity, apkFile)
    }

    fun resumePendingInstallIfPossible(activity: Activity) {
        UpdateCacheManager.cleanStaleApkAfterUpgrade(activity)
        val staged = pendingConfirmIntent
        if (staged != null) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || activity.packageManager.canRequestPackageInstalls()) {
                pendingConfirmIntent = null
                val launched = runCatching { activity.startActivity(staged) }.isSuccess
                if (launched) return
            }
        }
        val path = DebugPrefs.pendingApk(activity) ?: return
        val apk = File(path)
        if (!apk.exists() || apk.length() == 0L) {
            UpdateCacheManager.clearAllCachedFiles(activity)
            return
        }
        val archiveCode = UpdateIntegrityVerifier.getArchiveVersionCode(activity.packageManager, apk.absolutePath)
        if (archiveCode == null || archiveCode <= app.harvester.companion.BuildConfig.VERSION_CODE.toLong()) {
            UpdateCacheManager.clearAllCachedFiles(activity)
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !activity.packageManager.canRequestPackageInstalls()) {
            return
        }
        val activeName = UpdatePrefs.activeVersionName(activity).ifBlank { pendingVersionName }
        val activeCode = UpdatePrefs.activeVersionCode(activity)
        val expectedSha = UpdatePrefs.activeSha256(activity)
        if (activeCode in 1..app.harvester.companion.BuildConfig.VERSION_CODE || expectedSha.isBlank()) {
            UpdateCacheManager.clearAllCachedFiles(activity)
            return
        }
        val state = UpdateRepository.downloadState.value
        if (state is UpdateDownloadState.ReadyToInstall && state.stagedSessionId != null) {
            launchFileProviderInstaller(activity, apk)
        } else {
            val appCtx = activity.applicationContext
            stagingScope.launch {
                val postCleanupCode = UpdateIntegrityVerifier.getArchiveVersionCode(appCtx.packageManager, apk.absolutePath)
                if (!apk.exists() || postCleanupCode == null || postCleanupCode <= app.harvester.companion.BuildConfig.VERSION_CODE.toLong()) {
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
                stageApk(
                    context = appCtx,
                    apkFile = apk,
                    versionName = activeName,
                    versionCode = activeCode,
                    sha256Verified = verified.sha256Checked,
                    sha256Digest = verified.sha256Hex,
                    signatureVerified = verified.signatureVerified,
                )
            }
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
    }

    private fun promptInstallPermission(activity: Activity, apk: File) {
        if (activity.isFinishing || activity.isDestroyed) return
        DebugPrefs.setPendingApk(activity, apk.absolutePath)
        MaterialAlertDialogBuilder(activity)
            .setTitle("Install Permission Needed")
            .setMessage(
                "Allow this browser to install updates from this source. Once enabled, return to resume installation automatically."
            )
            .setPositiveButton("Open Settings") { _, _ ->
                val intent = Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${activity.packageName}"),
                )
                activity.startActivity(intent)
            }
            .setNegativeButton("Later", null)
            .show()
    }

    internal fun launchFileProviderInstaller(activity: Activity, apk: File) {
        try {
            val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.fileprovider", apk)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            activity.startActivity(intent)
        } catch (e: Exception) {
            UHLog.throwable("update", "Installer launch failed", e)
            MaterialAlertDialogBuilder(activity)
                .setTitle("Install Failed")
                .setMessage(e.message ?: "Unable to launch package installer.")
                .setPositiveButton("OK", null)
                .show()
        }
    }
}

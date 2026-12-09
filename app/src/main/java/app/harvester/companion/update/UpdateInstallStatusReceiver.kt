package app.harvester.companion.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import androidx.core.content.IntentCompat
import app.harvester.companion.UHLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File

class UpdateInstallStatusReceiver : BroadcastReceiver() {

    companion object {
        const val ACTION_INSTALL_STATUS = "app.harvester.companion.action.UPDATE_INSTALL_STATUS"
        const val EXTRA_VERSION_NAME = "extra_version_name"
        const val EXTRA_APK_PATH = "extra_apk_path"

        private val receiverScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_INSTALL_STATUS) return
        val appCtx = context.applicationContext
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val statusMessage = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()
        val versionName = intent.getStringExtra(EXTRA_VERSION_NAME).orEmpty()
        val apkPath = intent.getStringExtra(EXTRA_APK_PATH).orEmpty()

        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirmIntent = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
                PackageInstallerStager.onPendingUserAction(appCtx, confirmIntent, versionName, apkPath)
            }

            PackageInstaller.STATUS_SUCCESS -> {
                UpdateRepository.clearUpdateCache(appCtx)
                PackageInstallerStager.clearPending()
            }

            PackageInstaller.STATUS_FAILURE_ABORTED -> {
                UhUpdateNotification.cancelProgress(appCtx)
                UHLog.w("update", "Update install cancelled by user")
                val file = apkPath.takeIf { it.isNotBlank() }?.let { File(it) }
                if (file != null && file.exists()) {
                    val pendingResult = goAsync()
                    receiverScope.launch {
                        try {
                            val digest = runCatching { UpdateIntegrityVerifier.computeSha256(file) }.getOrDefault("")
                            val expected = UpdatePrefs.activeSha256(appCtx)
                            val shaOk = expected.length == 64 && digest.equals(expected, ignoreCase = true)
                            UpdateRepository.onReadyStateUpdated(
                                UpdateDownloadState.ReadyToInstall(
                                    versionName = versionName,
                                    versionCode = UpdatePrefs.activeVersionCode(appCtx),
                                    apkPath = file.absolutePath,
                                    sha256Verified = shaOk,
                                    sha256Digest = digest,
                                    signatureVerified = true,
                                    stagedSessionId = null,
                                )
                            )
                        } finally {
                            pendingResult.finish()
                        }
                    }
                }
            }

            else -> {
                UhUpdateNotification.cancelProgress(appCtx)
                UHLog.w("update", "PackageInstaller failed ($status): $statusMessage")
                val err = statusMessage.ifBlank { "Package installation failed (code $status)" }
                UpdateRepository.onInstallError(appCtx, err)
            }
        }
    }
}

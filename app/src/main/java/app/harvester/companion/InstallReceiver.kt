package app.harvester.companion

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import androidx.documentfile.provider.DocumentFile
import app.harvester.companion.update.PackageInstallerStager
import app.harvester.companion.update.UhUpdateNotification
import app.harvester.companion.update.UpdatePrefs
import app.harvester.companion.update.UpdateRepository
import app.harvester.companion.utils.CrashChecker
import java.io.File

class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            CrashChecker.resetOnPackageUpgrade(context)
            UpdatePrefs.setLastKnownVersionCode(context, BuildConfig.VERSION_CODE)
            UpdatePrefs.setLastUpgradeNotifiedCode(context, BuildConfig.VERSION_CODE)
            UhUpdateNotification.cancelAll(context)
            runCatching {
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.cancel(UhUpdateNotification.NOTIFICATION_ID)
                nm.cancel(UhUpdateNotification.READY_NOTIFICATION_ID)
            }
            UpdateRepository.clearUpdateCache(context)
            PackageInstallerStager.clearPending()
            UpdatePrefs.clearSkippedVersion(context)
            DebugPrefs.setPendingApk(context, null)
            cleanLegacyDownloadApks(context)

            UhUpdateNotification.safeNotify(
                context,
                UhUpdateNotification.UPDATED_NOTIFICATION_ID,
                UhUpdateNotification.createUpdatedNotification(context, BuildConfig.VERSION_NAME),
            )
        }
    }

    companion object {
        fun cleanLegacyDownloadApks(context: Context) {
            val customUriStr = SettingsPrefs.getString(context, "custom_download_uri", "")
            if (customUriStr.isNotBlank()) {
                try {
                    val treeUri = Uri.parse(customUriStr)
                    val parent = DocumentFile.fromTreeUri(context, treeUri)
                    parent?.listFiles()?.forEach { file ->
                        val name = file.name ?: return@forEach
                        if (file.isFile && name.endsWith(".apk") &&
                            (name.startsWith("uh_update_") ||
                                name.startsWith("uh-browser-") ||
                                name.startsWith("uh-companion-"))
                        ) {
                            file.delete()
                        }
                    }
                } catch (_: Exception) {}
            } else {
                runCatching {
                    @Suppress("DEPRECATION")
                    val downloadDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                    downloadDir?.listFiles()?.forEach { file: File ->
                        if (file.isFile && file.name.endsWith(".apk") &&
                            (file.name.startsWith("uh_update_") ||
                                file.name.startsWith("uh-browser-") ||
                                file.name.startsWith("uh-companion-"))
                        ) {
                            file.delete()
                        }
                    }
                }
            }
        }
    }
}

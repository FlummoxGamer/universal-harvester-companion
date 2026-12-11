package app.harvester.companion

import android.Manifest
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import androidx.core.content.ContextCompat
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

            val canPostNotif = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
            if (canPostNotif) {
                runCatching {
                    UhUpdateNotification.ensureChannels(context).notify(
                        UhUpdateNotification.UPDATED_NOTIFICATION_ID,
                        UhUpdateNotification.createUpdatedNotification(context, BuildConfig.VERSION_NAME),
                    )
                }
            }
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

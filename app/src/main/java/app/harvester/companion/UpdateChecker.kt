package app.harvester.companion

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.content.FileProvider
import app.harvester.companion.core.network.UhHttpClient
import app.harvester.companion.update.UpdateDownloadManager
import app.harvester.companion.update.UpdateMirrorResolver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.lang.ref.WeakReference
import java.util.concurrent.TimeUnit

/**
 * Slim host coordinating in-app update checks, ABI-aware mirror selection, private-cache APK
 * downloading, and automatic Package Installer launch.
 */
object UpdateChecker {

    private val manifestClient by lazy {
        UhHttpClient.client.newBuilder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .callTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    fun checkAndPrompt(activity: Activity) {
        UHLog.section("UPDATE")
        UHLog.d("update", "check started")
        val activityRef = WeakReference(activity)
        CoroutineScope(Dispatchers.IO).launch {
            val info = fetchManifest()
            UHLog.d(
                "update",
                "manifest ${if (info == null) "unreachable" else "v${info.versionName} (${info.versionCode})"}"
            )
            withContext(Dispatchers.Main) {
                val host = activityRef.get()?.takeIf { !it.isFinishing && !it.isDestroyed } ?: return@withContext
                if (info == null) {
                    AlertDialog.Builder(host)
                        .setTitle("Update check")
                        .setMessage("Could not reach the update server.")
                        .setPositiveButton("OK", null)
                        .show()
                    return@withContext
                }
                if (info.versionCode <= BuildConfig.VERSION_CODE) {
                    AlertDialog.Builder(host)
                        .setTitle("Up to date")
                        .setMessage("You're on v${BuildConfig.VERSION_NAME}.")
                        .setPositiveButton("OK", null)
                        .show()
                    return@withContext
                }
                AlertDialog.Builder(host)
                    .setTitle("Update available")
                    .setMessage(
                        "New: v${info.versionName} (${info.versionCode})\n" +
                            "Installed: v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})\n\n" +
                            "Download and install?"
                    )
                    .setPositiveButton("Install") { _, _ -> downloadAndInstall(host, info) }
                    .setNegativeButton("Later", null)
                    .show()
            }
        }
    }

    fun resumePendingInstallIfPossible(activity: Activity) {
        val path = DebugPrefs.pendingApk(activity) ?: return
        val apk = File(path)
        if (!apk.exists() || apk.length() == 0L) {
            DebugPrefs.setPendingApk(activity, null)
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !activity.packageManager.canRequestPackageInstalls()
        ) {
            return
        }
        DebugPrefs.setPendingApk(activity, null)
        installApk(activity, apk)
    }

    private fun fetchManifest(): Manifest? {
        for (url in UpdateMirrorResolver.manifestCandidateUrls()) {
            try {
                val req = Request.Builder()
                    .url(url)
                    .header("User-Agent", "Harvester-Updater/1.0 (Android)")
                    .build()
                manifestClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use
                    val body = resp.body?.string().orEmpty().trim()
                    if (!body.startsWith("{")) return@use
                    val o = JSONObject(body)
                    val versionCode = o.optInt("versionCode", 0)
                    val versionName = o.optString("versionName", "")
                    val apkUrl = UpdateMirrorResolver.selectAbiApkUrl(
                        apkUrlArm64 = o.optString("apkUrlArm64", ""),
                        apkUrlArm32 = o.optString("apkUrlArm32", ""),
                        fallbackApkUrl = o.optString("apkUrl", ""),
                    )
                    if (versionCode > 0 && apkUrl.isNotBlank()) {
                        return Manifest(
                            versionCode = versionCode,
                            versionName = versionName,
                            apkUrl = apkUrl,
                            changelog = o.optString("changelog", ""),
                        )
                    }
                }
            } catch (e: Exception) {
                UHLog.w("update", "manifest mirror failed ($url): ${e.message}")
            }
        }
        return null
    }

    private fun downloadAndInstall(activity: Activity, info: Manifest) {
        val activityRef = WeakReference(activity)
        val candidates = UpdateMirrorResolver.apkCandidateUrls(info.apkUrl)
        if (UpdateDownloadManager.isDownloading()) {
            Toast.makeText(activity, "Update download already in progress", Toast.LENGTH_SHORT).show()
            return
        }
        Toast.makeText(activity, "Downloading update v${info.versionName}…", Toast.LENGTH_LONG).show()
        UpdateDownloadManager.startDownload(
            context = activity.applicationContext,
            versionName = info.versionName,
            candidateUrls = candidates,
            onProgressMessage = { msg ->
                activityRef.get()?.takeIf { !it.isFinishing && !it.isDestroyed }?.let { host ->
                    Toast.makeText(host, msg, Toast.LENGTH_SHORT).show()
                }
            },
            onComplete = { apkFile ->
                val host = activityRef.get()?.takeIf { !it.isFinishing && !it.isDestroyed }
                if (host != null) {
                    installApk(host, apkFile)
                }
            },
            onError = { err ->
                activityRef.get()?.takeIf { !it.isFinishing && !it.isDestroyed }?.let { host ->
                    Toast.makeText(host, "Update failed: $err", Toast.LENGTH_LONG).show()
                }
            },
        )
    }

    internal fun installApk(activity: Activity, apk: File) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !activity.packageManager.canRequestPackageInstalls()
        ) {
            DebugPrefs.setPendingApk(activity, apk.absolutePath)
            AlertDialog.Builder(activity)
                .setTitle("Permission needed")
                .setMessage(
                    "Allow this app to install unknown apps. " +
                        "After enabling it in Settings, come back here — the " +
                        "install will continue automatically."
                )
                .setPositiveButton("Open settings") { _, _ ->
                    val i = Intent(
                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:${activity.packageName}")
                    )
                    activity.startActivity(i)
                }
                .setNegativeButton("Cancel") { _, _ ->
                    DebugPrefs.setPendingApk(activity, null)
                }
                .show()
            return
        }

        val uri = FileProvider.getUriForFile(
            activity,
            "${activity.packageName}.fileprovider",
            apk
        )

        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            activity.startActivity(intent)
            UHLog.d("update", "handed APK to installer")
        } catch (e: Exception) {
            UHLog.throwable("update", "installer launch failed", e)
            AlertDialog.Builder(activity)
                .setTitle("Install failed")
                .setMessage(e.message ?: "unknown error")
                .setPositiveButton("OK", null)
                .show()
        }
    }

    private data class Manifest(
        val versionCode: Int,
        val versionName: String,
        val apkUrl: String,
        val changelog: String,
    )
}

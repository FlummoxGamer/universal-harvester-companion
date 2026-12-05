package app.harvester.companion.update

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.FileProvider
import app.harvester.companion.R
import app.harvester.companion.UHLog
import app.harvester.companion.core.network.UhHttpClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Streams in-app update APKs into private `cacheDir/updates/` (FileProvider-mapped), validates the
 * APK ZIP signature so proxy HTML pages are rejected, posts live progress and a clickable
 * "Update Ready" notification, and triggers immediate package installer launch on completion.
 */
internal object UpdateDownloadManager {

    private const val CHANNEL_ID = "uh_updates"
    const val NOTIFICATION_ID = 9001
    private const val UPDATES_SUBDIR = "updates"
    private const val MIN_VALID_APK_BYTES = 128 * 1024L

    private val downloadInFlight = AtomicBoolean(false)

    private val downloadClient by lazy {
        UhHttpClient.client.newBuilder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .callTimeout(0, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    fun isDownloading(): Boolean = downloadInFlight.get()

    fun clearCachedUpdates(context: Context) {
        runCatching {
            val dir = File(context.applicationContext.cacheDir, UPDATES_SUBDIR)
            if (dir.exists()) {
                dir.listFiles()?.forEach { f ->
                    if (f.isFile && (f.name.endsWith(".apk") || f.name.endsWith(".part"))) {
                        f.delete()
                    }
                }
            }
        }
    }

    fun startDownload(
        context: Context,
        versionName: String,
        candidateUrls: List<String>,
        onProgressMessage: (String) -> Unit = {},
        onComplete: (File) -> Unit,
        onError: (String) -> Unit,
    ) {
        if (candidateUrls.isEmpty()) {
            onError("No update download URL available")
            return
        }
        if (!downloadInFlight.compareAndSet(false, true)) {
            onProgressMessage("Update download already in progress")
            return
        }

        val appCtx = context.applicationContext
        val safeVersion = versionName.replace(Regex("""[^A-Za-z0-9._-]"""), "_").ifBlank { "latest" }
        val updatesDir = File(appCtx.cacheDir, UPDATES_SUBDIR).apply { mkdirs() }

        CoroutineScope(Dispatchers.IO).launch {
            try {
                clearCachedUpdates(appCtx)
                postProgressNotification(appCtx, versionName, copiedBytes = 0L, totalBytes = -1L)

                val targetApk = File(updatesDir, "uh_update_$safeVersion.apk")
                val tempPart = File(updatesDir, "uh_update_$safeVersion.apk.part")

                var lastErr = "Download failed"
                var downloaded = false

                for (url in candidateUrls) {
                    runCatching { tempPart.delete() }
                    val result = downloadFromUrl(appCtx, versionName, url, tempPart)
                    if (result == null && isValidApkFile(tempPart)) {
                        if (targetApk.exists()) targetApk.delete()
                        if (tempPart.renameTo(targetApk)) {
                            downloaded = true
                            break
                        } else {
                            lastErr = "Could not finalize APK file"
                        }
                    } else {
                        lastErr = result ?: "Downloaded file is not a valid APK"
                        UHLog.w("update", "Mirror failed ($url): $lastErr")
                    }
                }

                if (!downloaded) {
                    runCatching { tempPart.delete() }
                    postFailedNotification(appCtx, lastErr)
                    withContext(Dispatchers.Main) { onError(lastErr) }
                    return@launch
                }

                postReadyNotification(appCtx, versionName, targetApk)
                withContext(Dispatchers.Main) { onComplete(targetApk) }
            } catch (e: Exception) {
                UHLog.throwable("update", "Update download failed", e)
                val msg = e.message ?: "Download failed"
                postFailedNotification(appCtx, msg)
                withContext(Dispatchers.Main) { onError(msg) }
            } finally {
                downloadInFlight.set(false)
            }
        }
    }

    private fun downloadFromUrl(
        context: Context,
        versionName: String,
        url: String,
        destPart: File,
    ): String? {
        return try {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "Harvester-Updater/1.0 (Android)")
                .build()

            downloadClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return "HTTP ${resp.code}"
                }
                val body = resp.body ?: return "Empty response body"
                val totalBytes = body.contentLength()
                val buf = ByteArray(32 * 1024)
                var copied = 0L
                var lastNotifiedAt = 0L

                body.byteStream().use { input ->
                    FileOutputStream(destPart).use { output ->
                        while (true) {
                            val read = input.read(buf)
                            if (read <= 0) break
                            output.write(buf, 0, read)
                            copied += read
                            val now = System.currentTimeMillis()
                            if (now - lastNotifiedAt >= 450L) {
                                lastNotifiedAt = now
                                postProgressNotification(context, versionName, copied, totalBytes)
                            }
                        }
                        output.flush()
                    }
                }
                null
            }
        } catch (e: Exception) {
            e.message ?: "Network error"
        }
    }

    private fun isValidApkFile(file: File): Boolean {
        if (!file.exists() || file.length() < MIN_VALID_APK_BYTES) return false
        return try {
            val header = ByteArray(4)
            file.inputStream().use { it.read(header) }
            header[0] == 0x50.toByte() &&
                header[1] == 0x4B.toByte() &&
                header[2] == 0x03.toByte() &&
                header[3] == 0x04.toByte()
        } catch (_: Exception) {
            false
        }
    }

    private fun ensureChannel(context: Context): NotificationManager {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "App Updates",
                NotificationManager.IMPORTANCE_HIGH,
            )
            nm.createNotificationChannel(channel)
        }
        return nm
    }

    private fun postProgressNotification(
        context: Context,
        versionName: String,
        copiedBytes: Long,
        totalBytes: Long,
    ) {
        val nm = ensureChannel(context)
        val hasTotal = totalBytes > 0L
        val pct = if (hasTotal) ((copiedBytes * 100L) / totalBytes).toInt().coerceIn(0, 100) else 0
        val copiedMb = String.format("%.1f MB", copiedBytes / (1024.0 * 1024.0))
        val text = if (hasTotal) {
            val totalMb = String.format("%.1f MB", totalBytes / (1024.0 * 1024.0))
            "$copiedMb / $totalMb ($pct%)"
        } else {
            "Downloaded $copiedMb…"
        }

        val notif = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_downloads)
            .setContentTitle("Downloading UH v$versionName")
            .setContentText(text)
            .setProgress(100, pct, !hasTotal)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
        nm.notify(NOTIFICATION_ID, notif)
    }

    private fun postReadyNotification(context: Context, versionName: String, apkFile: File) {
        val nm = ensureChannel(context)
        val apkUri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile,
        )
        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(apkUri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val pi = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID,
            installIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notif = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_downloads)
            .setContentTitle("Update Ready (v$versionName)")
            .setContentText("Tap to install UH")
            .setContentIntent(pi)
            .setAutoCancel(true)
            .setOngoing(false)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()
        nm.notify(NOTIFICATION_ID, notif)
    }

    private fun postFailedNotification(context: Context, reason: String) {
        val nm = ensureChannel(context)
        val notif = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_downloads)
            .setContentTitle("Update download failed")
            .setContentText(reason)
            .setAutoCancel(true)
            .setOngoing(false)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
        nm.notify(NOTIFICATION_ID, notif)
    }
}

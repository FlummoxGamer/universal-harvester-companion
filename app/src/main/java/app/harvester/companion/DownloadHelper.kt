package app.harvester.companion

import android.app.DownloadManager
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.webkit.CookieManager
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object DownloadHelper {

    const val HARVESTER_DIR = "Harvester"

    fun getCurrentDownloadLocation(ctx: android.content.Context): String {
        val customUri = SettingsPrefs.getString(ctx, "custom_download_uri", "")
        return if (customUri.isNotBlank()) {
            customUri.replace("content://com.android.externalstorage.documents/tree/primary%3A", "/storage/emulated/0/").replace("%2F", "/")
        } else {
            "/storage/emulated/0/Download"
        }
    }
    
    fun saveFromUrl(ctx: Context, url: String, mime: String?) {
        saveFromUrlWithCookies(ctx, url, null, mime, null)
    }

    fun saveFromUrlWithCookies(
        ctx: Context,
        url: String,
        suggestedName: String?,
        mime: String?,
        userAgent: String?
    ): Long {
        return try {
            val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val ext = guessExt(url, mime)
            val filename = sanitizeFilename(
                suggestedName?.takeIf { it.isNotBlank() }
                    ?: "uh_$ts.$ext"
            )
            val req = DownloadManager.Request(Uri.parse(url))
            req.setTitle(filename)
            req.setMimeType(mime)
            req.setNotificationVisibility(
               DownloadManager.Request.VISIBILITY_HIDDEN
            )
            req.setDestinationInExternalPublicDir(
                Environment.DIRECTORY_DOWNLOADS,
                filename
            )
            try {
                val cookie = CookieManager.getInstance().getCookie(url)
                if (!cookie.isNullOrBlank()) req.addRequestHeader("Cookie", cookie)
            } catch (_: Exception) {}
            if (!userAgent.isNullOrBlank()) {
                req.addRequestHeader("User-Agent", userAgent)
            }
            val dm = ctx.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            val id = dm.enqueue(req)
            id
        } catch (_: Exception) { -1L }
    }

    private fun guessExt(url: String, mime: String?): String {
        val fromUrl = url.substringBefore('?').substringBefore('#').substringAfterLast('.', "")
        if (fromUrl.length in 1..5 && fromUrl.all { it.isLetterOrDigit() }) return fromUrl.lowercase()
        return when {
            mime?.contains("json", true) == true -> "json"
            mime?.contains("video/mp4", true) == true -> "mp4"
            mime?.contains("video/", true) == true -> "mkv"
            mime?.contains("image/png", true) == true -> "png"
            mime?.contains("image/jpeg", true) == true -> "jpg"
            mime?.contains("image/", true) == true -> "jpg"
            mime?.contains("pdf", true) == true -> "pdf"
            mime?.contains("zip", true) == true -> "zip"
            mime?.contains("text/plain", true) == true -> "txt"
            else -> "bin"
        }
    }

    private fun sanitizeFilename(name: String): String {
        return name
            .replace(Regex("""[\\/:*?"<>|]"""), "_")
            .take(120)
            .ifBlank { "download_${System.currentTimeMillis()}" }
    }

    fun saveTextToDownloads(
        ctx: Context,
        filename: String,
        content: String,
        subfolder: String? = HARVESTER_DIR
    ): Boolean = saveBytesToDownloads(
        ctx, filename, content.toByteArray(Charsets.UTF_8), "application/json", subfolder
    )

fun saveBytesToDownloads(
    ctx: Context,
    filename: String,
    bytes: ByteArray,
    mime: String = "application/octet-stream",
    subfolder: String? = HARVESTER_DIR
): Boolean {
    return try {
        val customUriStr = SettingsPrefs.getString(ctx, "custom_download_uri", "")
        if (customUriStr.isNotBlank()) {
            val treeUri = android.net.Uri.parse(customUriStr)
            val parent = androidx.documentfile.provider.DocumentFile.fromTreeUri(ctx, treeUri)
            if (parent != null) {
                var harvesterDir = parent.findFile(HARVESTER_DIR)
                if (harvesterDir == null || !harvesterDir.isDirectory) {
                    harvesterDir = parent.createDirectory(HARVESTER_DIR)
                }
                var subDir = harvesterDir
                if (!subfolder.isNullOrBlank() && subfolder != HARVESTER_DIR) {
                    subDir = harvesterDir?.findFile(subfolder)
                    if (subDir == null || !subDir.isDirectory) {
                        subDir = harvesterDir?.createDirectory(subfolder)
                    }
                }
                var fileDoc = subDir?.findFile(filename)
                if (fileDoc != null) fileDoc.delete()
                fileDoc = subDir?.createFile(mime, filename)
                if (fileDoc != null) {
                    ctx.contentResolver.openOutputStream(fileDoc.uri)?.use { os -> os.write(bytes) }
                    return true
                }
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val relPath = if (subfolder.isNullOrBlank()) Environment.DIRECTORY_DOWNLOADS
                          else "${Environment.DIRECTORY_DOWNLOADS}/$subfolder"
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, filename)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, relPath)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = ctx.contentResolver.insert(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI, values
            ) ?: return false
            ctx.contentResolver.openOutputStream(uri)?.use { os -> os.write(bytes) }
            val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
            ctx.contentResolver.update(uri, done, null, null)
            true
        } else {
            @Suppress("DEPRECATION")
            val publicRoot = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            val baseDir = if ((publicRoot.exists() || publicRoot.mkdirs()) && publicRoot.canWrite()) {
                publicRoot
            } else {
                ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: ctx.filesDir
            }
            val targetDir = if (subfolder.isNullOrBlank()) baseDir else File(baseDir, subfolder)
            targetDir.mkdirs()
            File(targetDir, filename).outputStream().use { os -> os.write(bytes) }
            true
        }
    } catch (_: Exception) { false }
}
}

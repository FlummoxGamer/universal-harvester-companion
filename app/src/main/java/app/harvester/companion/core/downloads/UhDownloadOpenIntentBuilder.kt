package app.harvester.companion.core.downloads

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import app.harvester.companion.HomeActivity
import mozilla.components.browser.state.state.content.DownloadState
import java.io.File

/**
 * Builds a clickable PendingIntent for completed browser download notifications that opens the
 * downloaded file via SAF or FileProvider, falling back gracefully to launching the app.
 */
internal object UhDownloadOpenIntentBuilder {

    fun buildOpenIntent(context: Context, download: DownloadState): PendingIntent {
        val appCtx = context.applicationContext
        val fileName = download.fileName.orEmpty()
        val mime = resolveMimeType(fileName, download.contentType)
        val openIntent = buildDirectFileIntent(appCtx, download, fileName, mime)
            ?: Intent(appCtx, HomeActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }

        val requestCode = (download.id.hashCode() xor 0x51A7) and 0x7fffffff
        return PendingIntent.getActivity(
            appCtx,
            requestCode,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    internal fun buildDirectFileIntent(
        context: Context,
        directoryPath: String,
        fileName: String,
        mime: String?,
    ): Intent? {
        if (fileName.isBlank()) return null
        val resolvedMime = resolveMimeType(fileName, mime)

        if (directoryPath.startsWith("content://")) {
            val safUri = runCatching {
                DownloadLocationResolver.findSafFileUri(context, directoryPath, fileName)
            }.getOrNull()
            if (safUri != null) {
                return Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(safUri, resolvedMime)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
            }
            return null
        }

        val file = File(directoryPath, fileName)
        if (!file.exists() || !file.isFile) return null
        return runCatching {
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                file,
            )
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, resolvedMime)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }.getOrNull()
    }

    private fun buildDirectFileIntent(
        context: Context,
        download: DownloadState,
        fileName: String,
        mime: String,
    ): Intent? = buildDirectFileIntent(context, download.directoryPath, fileName, mime)

    private fun resolveMimeType(fileName: String, rawContentType: String?): String {
        val cleaned = rawContentType?.substringBefore(';')?.trim().orEmpty()
        if (cleaned.isNotBlank() && cleaned != "application/octet-stream") {
            return cleaned
        }
        val ext = fileName.substringAfterLast('.', "").lowercase()
        if (ext == "apk") return "application/vnd.android.package-archive"
        if (ext.isNotBlank()) {
            MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)?.let { return it }
        }
        return cleaned.ifBlank { "*/*" }
    }
}

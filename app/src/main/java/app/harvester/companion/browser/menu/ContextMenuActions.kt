package app.harvester.companion.browser.menu

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.MimeTypeMap
import android.widget.Toast
import app.harvester.companion.ImagePreviewActivity
import app.harvester.companion.UHLog
import app.harvester.companion.core.downloads.UhDownloadPromptController
import app.harvester.companion.core.network.UhHttpClient
import app.harvester.companion.privacy.UhShieldEngine
import java.net.URI
import java.net.URLEncoder
import java.util.Locale

/**
 * Slim action & URL helpers powering the Long-Press Context Menu and Fullscreen Image Previewer.
 * Heavy bitmap fetching, FileProvider sharing, and OCR live in [ContextMenuMediaHelper].
 */
object ContextMenuActions {

    fun copyText(
        context: Context,
        label: String,
        text: String,
        toastMessage: String = "Copied to clipboard",
        isPrivate: Boolean = false,
    ) {
        try {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val clip = ClipData.newPlainText(label, text)
            if (isPrivate && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                clip.description.extras = android.os.PersistableBundle().apply {
                    putBoolean(android.content.ClipDescription.EXTRA_IS_SENSITIVE, true)
                }
            }
            cm.setPrimaryClip(clip)
            Toast.makeText(context, toastMessage, Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            UHLog.w("context", "copyText failed: ${e.message}")
        }
    }

    fun copyCleanLink(
        context: Context,
        label: String,
        rawUrl: String,
        isPrivate: Boolean = false,
        defaultToast: String = "Link copied",
    ) {
        val clean = UhShieldEngine.cleanTrackingUrl(
            rawUrl = rawUrl,
            stripTrackers = true,
            deAmp = true,
        )
        val toastMsg = if (clean != rawUrl) "Clean link copied" else defaultToast
        copyText(
            context = context,
            label = label,
            text = clean,
            toastMessage = toastMsg,
            isPrivate = isPrivate,
        )
    }

    fun shareText(context: Context, text: String, title: String = "Share link") {
        try {
            val clean = UhShieldEngine.cleanTrackingUrl(text, stripTrackers = true, deAmp = true)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, clean)
            }
            context.startActivity(Intent.createChooser(intent, title))
        } catch (e: Exception) {
            UHLog.w("context", "shareText failed: ${e.message}")
        }
    }

    fun openFullscreenPreview(context: Context, imageUrl: String, referer: String?, title: String?) {
        try {
            val intent = Intent(context, ImagePreviewActivity::class.java).apply {
                putExtra("url", imageUrl)
                if (!referer.isNullOrBlank()) putExtra("referer", referer)
                if (!title.isNullOrBlank()) putExtra("title", title)
            }
            context.startActivity(intent)
        } catch (e: Exception) {
            UHLog.w("context", "openFullscreenPreview failed: ${e.message}")
        }
    }

    fun buildGoogleLensUrl(imageUrl: String): String {
        val encoded = try {
            URLEncoder.encode(imageUrl, "UTF-8")
        } catch (_: Exception) {
            imageUrl
        }
        return "https://lens.google.com/uploadbyurl?url=$encoded"
    }

    fun urlsMatch(a: String?, b: String?): Boolean {
        val na = normalizeUrlForCompare(a) ?: return false
        val nb = normalizeUrlForCompare(b) ?: return false
        return na == nb
    }

    private fun normalizeUrlForCompare(raw: String?): String? {
        val trimmed = raw?.trim()?.takeIf { it.isNotBlank() } ?: return null
        val cleaned = UhShieldEngine.cleanTrackingUrl(trimmed, stripTrackers = true, deAmp = true)
        return cleaned.substringBefore('#').trimEnd('/').lowercase(Locale.ROOT)
    }

    fun resolveDisplayFilename(url: String, title: String?, fallbackPrefix: String, defaultExt: String): String {
        val cleanedTitle = title?.trim()?.takeIf { it.isNotBlank() && !it.startsWith("http") }
        if (cleanedTitle != null && cleanedTitle.length <= 48) {
            return cleanedTitle
        }
        if (url.startsWith("data:") || url.startsWith("blob:")) {
            val ext = guessExtensionFromUrlOrMime(url, null, defaultExt)
            return "${fallbackPrefix}_${System.currentTimeMillis()}.$ext"
        }
        val decodedSegment = try {
            Uri.decode(url.substringBefore('?').substringBefore('#').substringAfterLast('/'))
        } catch (_: Exception) {
            ""
        }.trim()

        if (decodedSegment.isNotBlank() && decodedSegment.length in 3..64 && decodedSegment.contains('.')) {
            return sanitizeFilename(decodedSegment)
        }
        val ext = guessExtensionFromUrlOrMime(url, null, defaultExt)
        return "${fallbackPrefix}_${System.currentTimeMillis()}.$ext"
    }

    fun extractHostLabel(url: String): String {
        if (url.startsWith("data:")) return "Embedded image"
        if (url.startsWith("blob:")) return "Page media"
        return try {
            URI(url).host?.removePrefix("www.")?.takeIf { it.isNotBlank() } ?: url.take(40)
        } catch (_: Exception) {
            url.take(40)
        }
    }

    fun enqueueSmartDownload(
        context: Context,
        url: String,
        title: String? = null,
        fallbackPrefix: String = "download",
        defaultMime: String = "application/octet-stream",
        defaultExt: String = "bin",
        isPrivate: Boolean = false,
        referer: String? = null,
    ) {
        try {
            val ext = guessExtensionFromUrlOrMime(url, defaultMime, defaultExt)
            val mime = guessMimeType(ext, defaultMime)
            var fileName = resolveDisplayFilename(url, title, fallbackPrefix, ext)
            if (!fileName.contains('.')) {
                fileName = "$fileName.$ext"
            }
            UhDownloadPromptController.requestDownload(
                context = context,
                request = UhDownloadPromptController.PendingDownloadRequest(
                    url = url,
                    fileName = sanitizeFilename(fileName),
                    contentType = mime,
                    isPrivate = isPrivate,
                    referer = referer,
                    userAgent = UhHttpClient.DEFAULT_USER_AGENT,
                ),
            )
        } catch (e: Exception) {
            UHLog.e("context", "enqueueSmartDownload failed: ${e.message}")
            Toast.makeText(context, "Failed to start download", Toast.LENGTH_SHORT).show()
        }
    }

    suspend fun copyImageBitmapToClipboard(context: Context, imageUrl: String, referer: String?): Boolean =
        ContextMenuMediaHelper.copyImageBitmapToClipboard(context, imageUrl, referer)

    suspend fun shareImageFile(context: Context, imageUrl: String, referer: String?): Boolean =
        ContextMenuMediaHelper.shareImageFile(context, imageUrl, referer)

    suspend fun extractTextFromImage(imageUrl: String, referer: String?): Result<String> =
        ContextMenuMediaHelper.extractTextFromImage(imageUrl, referer)

    fun guessExtensionFromUrlOrMime(url: String, mime: String?, fallback: String): String {
        val m = mime?.lowercase(Locale.ROOT).orEmpty()
        when {
            m.contains("png") -> return "png"
            m.contains("webp") -> return "webp"
            m.contains("gif") -> return "gif"
            m.contains("avif") -> return "avif"
            m.contains("svg") -> return "svg"
            m.contains("jpeg") || m.contains("jpg") -> return "jpg"
            m.contains("mp4") -> return "mp4"
            m.contains("webm") -> return "webm"
            m.contains("mpeg") && m.startsWith("audio") -> return "mp3"
            m.contains("ogg") -> return "ogg"
            m.contains("wav") -> return "wav"
            m.contains("pdf") -> return "pdf"
        }
        val urlExt = url.substringBefore('?').substringBefore('#').substringAfterLast('.', "").lowercase(Locale.ROOT)
        if (urlExt.length in 2..5 && urlExt.all { it.isLetterOrDigit() }) {
            return if (urlExt == "jpeg") "jpg" else urlExt
        }
        return fallback
    }

    fun guessMimeType(ext: String, fallback: String): String {
        val fromMap = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext.lowercase(Locale.ROOT))
        if (!fromMap.isNullOrBlank()) return fromMap
        return when (ext.lowercase(Locale.ROOT)) {
            "webp" -> "image/webp"
            "avif" -> "image/avif"
            "png" -> "image/png"
            "gif" -> "image/gif"
            "jpg", "jpeg" -> "image/jpeg"
            "mp4" -> "video/mp4"
            "webm" -> "video/webm"
            "mp3" -> "audio/mpeg"
            else -> fallback
        }
    }

    private fun sanitizeFilename(name: String): String {
        return name
            .replace(Regex("""[\\/:*?"<>|]"""), "_")
            .trim()
            .take(100)
            .ifBlank { "uh_media_${System.currentTimeMillis()}" }
    }
}

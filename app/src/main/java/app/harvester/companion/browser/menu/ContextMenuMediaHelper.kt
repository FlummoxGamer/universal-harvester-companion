package app.harvester.companion.browser.menu

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import android.widget.Toast
import androidx.core.content.FileProvider
import app.harvester.companion.UHLog
import app.harvester.companion.core.network.UhHttpClient
import app.harvester.companion.startup.MlKitLazyInit
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

/**
 * Fetches images (http/https or data: URIs) off-thread via OkHttp, decodes bitmaps safely,
 * copies image files to the clipboard, shares images via FileProvider, and runs ML Kit OCR.
 */
internal object ContextMenuMediaHelper {

    private const val SHARED_MEDIA_DIR = "shared_media"
    private const val MAX_IMAGE_BYTES = 20 * 1024 * 1024 // 20 MB safety bound

    data class FetchedMedia(
        val bytes: ByteArray,
        val mimeType: String,
        val extension: String,
    )

    suspend fun copyImageBitmapToClipboard(context: Context, imageUrl: String, referer: String?): Boolean {
        return withContext(Dispatchers.IO) {
            try {
                val file = fetchImageToCacheFile(context, imageUrl, referer, prefix = "clip") ?: return@withContext false
                val uri = FileProvider.getUriForFile(
                    context,
                    "${context.packageName}.fileprovider",
                    file,
                )
                withContext(Dispatchers.Main) {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    val clip = ClipData.newUri(context.contentResolver, "Image", uri)
                    cm.setPrimaryClip(clip)
                    Toast.makeText(context, "Image copied to clipboard", Toast.LENGTH_SHORT).show()
                }
                true
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                UHLog.e("context", "copyImageBitmapToClipboard failed: ${e.message}")
                withContext(Dispatchers.Main) {
                    Toast.makeText(context, "Could not copy image", Toast.LENGTH_SHORT).show()
                }
                false
            }
        }
    }

    suspend fun shareImageFile(context: Context, imageUrl: String, referer: String?): Boolean {
        return withContext(Dispatchers.IO) {
            try {
                val file = fetchImageToCacheFile(context, imageUrl, referer, prefix = "share") ?: return@withContext false
                val uri = FileProvider.getUriForFile(
                    context,
                    "${context.packageName}.fileprovider",
                    file,
                )
                val mime = ContextMenuActions.guessMimeType(file.extension, "image/*")
                withContext(Dispatchers.Main) {
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = mime
                        putExtra(Intent.EXTRA_STREAM, uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    context.startActivity(Intent.createChooser(intent, "Share image"))
                }
                true
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                UHLog.e("context", "shareImageFile failed: ${e.message}")
                withContext(Dispatchers.Main) {
                    Toast.makeText(context, "Could not share image", Toast.LENGTH_SHORT).show()
                }
                false
            }
        }
    }

    suspend fun extractTextFromImage(imageUrl: String, referer: String?): Result<String> {
        return withContext(Dispatchers.IO) {
            try {
                val fetched = fetchMediaBytes(imageUrl, referer)
                    ?: return@withContext Result.failure(IllegalStateException("Unable to fetch image"))
                val bitmap = decodeScaledBitmap(fetched.bytes, maxDim = 2048)
                    ?: return@withContext Result.failure(IllegalStateException("Unsupported image format"))
                try {
                    val text = runMlKitOcr(bitmap)
                    Result.success(text.trim())
                } finally {
                    bitmap.recycle()
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                UHLog.e("context", "extractTextFromImage failed: ${e.message}")
                Result.failure(e)
            }
        }
    }

    private suspend fun runMlKitOcr(bitmap: Bitmap): String = suspendCancellableCoroutine { cont ->
        if (!MlKitLazyInit.ensureInitialized()) {
            if (cont.isActive) cont.resume("")
            return@suspendCancellableCoroutine
        }
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        val closed = AtomicBoolean(false)
        val closeOnce = {
            if (closed.compareAndSet(false, true)) {
                try { recognizer.close() } catch (_: Exception) {}
            }
        }
        cont.invokeOnCancellation { closeOnce() }

        val input = InputImage.fromBitmap(bitmap, 0)
        recognizer.process(input)
            .addOnSuccessListener { visionText ->
                closeOnce()
                if (cont.isActive) cont.resume(visionText.text.orEmpty())
            }
            .addOnFailureListener { err ->
                closeOnce()
                if (cont.isActive) cont.resume("")
                UHLog.w("context", "ML Kit OCR failed: ${err.message}")
            }
            .addOnCanceledListener {
                closeOnce()
                if (cont.isActive) cont.resume("")
            }
    }

    private fun fetchImageToCacheFile(
        context: Context,
        imageUrl: String,
        referer: String?,
        prefix: String,
    ): File? {
        val fetched = fetchMediaBytes(imageUrl, referer) ?: return null
        val dir = File(context.applicationContext.cacheDir, SHARED_MEDIA_DIR)
        if (!dir.exists()) dir.mkdirs()
        pruneOldSharedFiles(dir)

        val ext = fetched.extension.ifBlank { "png" }
        val file = File(dir, "${prefix}_${System.currentTimeMillis()}.$ext")
        // Re-encode webp/avif/unknown formats to PNG for broad clipboard compatibility
        if (prefix == "clip" && ext !in setOf("png", "jpg", "jpeg", "gif")) {
            val bmp = BitmapFactory.decodeByteArray(fetched.bytes, 0, fetched.bytes.size)
            if (bmp != null) {
                val pngFile = File(dir, "${prefix}_${System.currentTimeMillis()}.png")
                try {
                    pngFile.outputStream().use { out ->
                        bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
                    }
                    return pngFile
                } finally {
                    bmp.recycle()
                }
            }
        }
        file.writeBytes(fetched.bytes)
        return file
    }

    private fun pruneOldSharedFiles(dir: File) {
        try {
            val cutoff = System.currentTimeMillis() - 15 * 60 * 1000L
            dir.listFiles()?.forEach { f ->
                if (f.isFile && f.lastModified() < cutoff) f.delete()
            }
        } catch (_: Exception) {}
    }

    private fun fetchMediaBytes(url: String, referer: String?): FetchedMedia? {
        if (url.startsWith("data:", ignoreCase = true)) {
            val comma = url.indexOf(',')
            if (comma <= 0) return null
            val meta = url.substring(5, comma).lowercase(Locale.ROOT)
            val mime = meta.substringBefore(';').ifBlank { "image/png" }
            val payload = url.substring(comma + 1)
            val bytes = if (meta.contains(";base64")) {
                Base64.decode(payload, Base64.DEFAULT)
            } else {
                Uri.decode(payload).toByteArray(Charsets.UTF_8)
            }
            val ext = ContextMenuActions.guessExtensionFromUrlOrMime(url, mime, "png")
            return FetchedMedia(bytes, mime, ext)
        }

        if (!url.startsWith("http://") && !url.startsWith("https://")) return null

        val reqBuilder = Request.Builder()
            .url(url)
            .header("User-Agent", UhHttpClient.DEFAULT_USER_AGENT)
            .header("Accept", "image/avif,image/webp,image/png,image/jpeg,*/*;q=0.8")
        if (!referer.isNullOrBlank() && (referer.startsWith("http://") || referer.startsWith("https://"))) {
            reqBuilder.header("Referer", referer)
        }

        UhHttpClient.client.newCall(reqBuilder.build()).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val body = resp.body ?: return null
            val len = body.contentLength()
            if (len > MAX_IMAGE_BYTES) return null
            val bytes = body.bytes()
            if (bytes.isEmpty() || bytes.size > MAX_IMAGE_BYTES) return null
            val contentType = resp.header("Content-Type")?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT).orEmpty()
            val ext = detectImageExtension(bytes) ?: ContextMenuActions.guessExtensionFromUrlOrMime(url, contentType, "jpg")
            val mime = contentType.ifBlank { ContextMenuActions.guessMimeType(ext, "image/jpeg") }
            return FetchedMedia(bytes, mime, ext)
        }
    }

    private fun decodeScaledBitmap(bytes: ByteArray, maxDim: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / sample > maxDim || bounds.outHeight / sample > maxDim) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    }

    private fun detectImageExtension(b: ByteArray): String? {
        if (b.size < 12) return null
        return when {
            b[0] == 0xFF.toByte() && b[1] == 0xD8.toByte() && b[2] == 0xFF.toByte() -> "jpg"
            b[0] == 0x89.toByte() && b[1] == 0x50.toByte() && b[2] == 0x4E.toByte() && b[3] == 0x47.toByte() -> "png"
            b[0] == 'G'.code.toByte() && b[1] == 'I'.code.toByte() && b[2] == 'F'.code.toByte() -> "gif"
            b[0] == 'R'.code.toByte() && b[1] == 'I'.code.toByte() && b[2] == 'F'.code.toByte() && b[3] == 'F'.code.toByte() &&
                b[8] == 'W'.code.toByte() && b[9] == 'E'.code.toByte() && b[10] == 'B'.code.toByte() && b[11] == 'P'.code.toByte() -> "webp"
            else -> null
        }
    }
}

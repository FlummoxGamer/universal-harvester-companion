package app.harvester.companion.wallpaper

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import app.harvester.companion.UHLog
import java.io.File

internal object WallpaperImageProcessor {

    fun importLocalImageLossless(ctx: Context, uri: Uri, destDir: File): File? {
        return try {
            val ext = guessImageExtensionFromUri(ctx, uri)
            val tmpFile = File(destDir, "wall_${System.currentTimeMillis()}.tmp")
            ctx.contentResolver.openInputStream(uri)?.use { input ->
                tmpFile.outputStream().use { output -> input.copyTo(output) }
            } ?: return null

            if (!isValidImageFile(tmpFile)) {
                tmpFile.delete()
                return null
            }

            val detectedExt = detectImageExtensionFromMagicBytes(tmpFile) ?: ext
            val destFile = File(destDir, "wall_${System.currentTimeMillis()}.$detectedExt")
            if (!tmpFile.renameTo(destFile)) {
                tmpFile.copyTo(destFile, overwrite = true)
                tmpFile.delete()
            }
            destFile.takeIf { it.exists() && it.length() > 64L }
        } catch (e: Exception) {
            UHLog.e("wallpaper_error", "importLocalImageLossless failed: ${e.message}")
            null
        }
    }

    fun finalizeRemoteImageLossless(
        srcFile: File,
        destDir: File,
        hash: String,
        contentType: String = "",
        url: String = "",
    ): File? {
        if (!isValidImageFile(srcFile)) return null
        val ext = detectImageExtensionFromMagicBytes(srcFile)
            ?: guessImageExtensionFromMeta(contentType, url)
        val destFile = File(destDir, "wall_$hash.$ext")
        if (destFile.exists()) destFile.delete()
        if (!srcFile.renameTo(destFile)) {
            srcFile.copyTo(destFile, overwrite = true)
            srcFile.delete()
        }
        return destFile.takeIf { it.exists() && it.length() > 64L }
    }

    fun getImageAspectRatio(path: String): Float {
        return try {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, opts)
            val rawW = opts.outWidth
            val rawH = opts.outHeight
            if (rawW <= 0 || rawH <= 0) return 0f
            val orientation = try {
                ExifInterface(path).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL,
                )
            } catch (_: Exception) {
                ExifInterface.ORIENTATION_NORMAL
            }
            val rotated = orientation == ExifInterface.ORIENTATION_ROTATE_90 ||
                orientation == ExifInterface.ORIENTATION_ROTATE_270 ||
                orientation == ExifInterface.ORIENTATION_TRANSPOSE ||
                orientation == ExifInterface.ORIENTATION_TRANSVERSE
            val w = if (rotated) rawH else rawW
            val h = if (rotated) rawW else rawH
            if (h > 0) w.toFloat() / h.toFloat() else 0f
        } catch (_: Exception) {
            0f
        }
    }

    fun isValidImageFile(file: File): Boolean {
        if (!file.exists() || file.length() < 64L) return false
        return try {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, opts)
            opts.outWidth > 0 && opts.outHeight > 0
        } catch (_: Exception) {
            false
        }
    }

    fun detectImageExtensionFromMagicBytes(file: File): String? {
        return try {
            val h = ByteArray(16)
            val n = file.inputStream().use { it.read(h) }
            if (n < 12) return null
            when {
                h[0] == 0xFF.toByte() && h[1] == 0xD8.toByte() && h[2] == 0xFF.toByte() -> "jpg"
                h[0] == 0x89.toByte() && h[1] == 0x50.toByte() && h[2] == 0x4E.toByte() && h[3] == 0x47.toByte() -> "png"
                h[0] == 'R'.code.toByte() && h[1] == 'I'.code.toByte() && h[2] == 'F'.code.toByte() && h[3] == 'F'.code.toByte() &&
                    h[8] == 'W'.code.toByte() && h[9] == 'E'.code.toByte() && h[10] == 'B'.code.toByte() && h[11] == 'P'.code.toByte() -> "webp"
                h[0] == 'G'.code.toByte() && h[1] == 'I'.code.toByte() && h[2] == 'F'.code.toByte() -> "gif"
                h[4] == 'f'.code.toByte() && h[5] == 't'.code.toByte() && h[6] == 'y'.code.toByte() && h[7] == 'p'.code.toByte() -> {
                    val brand = String(h, 8, 4, Charsets.US_ASCII).lowercase()
                    when {
                        brand.startsWith("avif") || brand.startsWith("avis") -> "avif"
                        brand.startsWith("hei") || brand == "mif1" || brand == "msf1" -> "heic"
                        else -> null
                    }
                }
                else -> null
            }
        } catch (_: Exception) {
            null
        }
    }

    fun guessImageExtensionFromUri(ctx: Context, uri: Uri): String {
        val mime = ctx.contentResolver.getType(uri).orEmpty().lowercase()
        return guessImageExtensionFromMeta(mime, uri.lastPathSegment.orEmpty())
    }

    fun guessImageExtensionFromMeta(contentType: String, urlOrPath: String): String {
        val mime = contentType.lowercase()
        return when {
            mime.contains("png") -> "png"
            mime.contains("webp") -> "webp"
            mime.contains("avif") -> "avif"
            mime.contains("heic") || mime.contains("heif") -> "heic"
            mime.contains("gif") -> "gif"
            mime.contains("jpeg") || mime.contains("jpg") -> "jpg"
            else -> {
                val ext = urlOrPath.substringBefore('?').substringAfterLast('.', "").lowercase()
                if (ext in setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "avif", "gif")) {
                    if (ext == "jpeg") "jpg" else ext
                } else "jpg"
            }
        }
    }

    @Suppress("DEPRECATION")
    fun webpPosterFormat(): Bitmap.CompressFormat =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Bitmap.CompressFormat.WEBP_LOSSY
        else Bitmap.CompressFormat.WEBP
}

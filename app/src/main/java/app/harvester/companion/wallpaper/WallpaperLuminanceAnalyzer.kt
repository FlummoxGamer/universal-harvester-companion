package app.harvester.companion.wallpaper

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.core.graphics.ColorUtils

/**
 * Computes top/bottom strip luminance for wallpaper system-bar contrast adaptation
 * and provides memory-safe subsampled bitmap decoding.
 */
internal object WallpaperLuminanceAnalyzer {

    data class StripLuminance(
        val isTopDark: Boolean,
        val isBottomDark: Boolean,
    )

    fun computeStripLuminance(
        ctx: Context,
        path: String,
        isVideo: Boolean,
        dimAlpha: Float,
    ): StripLuminance? {
        val clipStart = if (isVideo) WallpaperPrefsCodec.getVideoClipBounds(ctx, path)?.startMs ?: 0L else 0L
        if (isVideo) WallpaperStorageManager.ensureVideoPoster(path, clipStart)
        val poster = if (isVideo) WallpaperStorageManager.posterFileFor(path) else null
        val bmp = when {
            poster != null && poster.exists() -> getSampledBitmap(poster.absolutePath, 240, 420)
            isVideo -> WallpaperMediaProcessor.generateVideoPosterBitmap(path, clipStart)
            else -> getSampledBitmap(path, 240, 420)
        } ?: return null

        return try {
            StripLuminance(
                isTopDark = isStripDark(bmp, topRatioStart = 0f, topRatioEnd = 0.14f, dimAlpha = dimAlpha),
                isBottomDark = isStripDark(bmp, topRatioStart = 0.86f, topRatioEnd = 1.0f, dimAlpha = dimAlpha),
            )
        } finally {
            bmp.recycle()
        }
    }

    fun isStripDark(
        bmp: Bitmap,
        topRatioStart: Float,
        topRatioEnd: Float,
        dimAlpha: Float = 0f,
    ): Boolean {
        val w = bmp.width
        val h = bmp.height
        if (w <= 0 || h <= 0) return true
        val startY = (h * topRatioStart).toInt().coerceIn(0, h - 1)
        val endY = (h * topRatioEnd).toInt().coerceIn(startY + 1, h)
        val stepX = (w / 16).coerceAtLeast(1)
        val stepY = ((endY - startY) / 6).coerceAtLeast(1)
        val safeDim = dimAlpha.coerceIn(0f, 1f)
        var lumSum = 0.0
        var count = 0
        var y = startY
        while (y < endY) {
            var x = 0
            while (x < w) {
                val rawPixel = bmp.getPixel(x, y)
                val blended = if (safeDim > 0.01f) {
                    ColorUtils.blendARGB(rawPixel, Color.BLACK, safeDim)
                } else rawPixel
                lumSum += ColorUtils.calculateLuminance(blended)
                count++
                x += stepX
            }
            y += stepY
        }
        val avgLum = if (count > 0) lumSum / count else 0.0
        return avgLum < 0.5
    }

    fun getSampledBitmap(path: String, reqWidth: Int, reqHeight: Int): Bitmap? {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, options)
        options.inSampleSize = calculateInSampleSize(options, reqWidth, reqHeight)
        options.inJustDecodeBounds = false
        return BitmapFactory.decodeFile(path, options)
    }

    private fun calculateInSampleSize(options: BitmapFactory.Options, reqWidth: Int, reqHeight: Int): Int {
        val (height: Int, width: Int) = options.run { outHeight to outWidth }
        var inSampleSize = 1
        if (height > reqHeight || width > reqWidth) {
            val halfHeight = height / 2
            val halfWidth = width / 2
            while (halfHeight / inSampleSize >= reqHeight && halfWidth / inSampleSize >= reqWidth) {
                inSampleSize *= 2
            }
        }
        return inSampleSize
    }
}

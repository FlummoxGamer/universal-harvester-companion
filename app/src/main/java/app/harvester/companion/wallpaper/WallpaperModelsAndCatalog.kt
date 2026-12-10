package app.harvester.companion.wallpaper

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.os.Build
import android.view.WindowManager
import androidx.core.graphics.ColorUtils
import java.net.URLEncoder
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// --- Section: WallpaperModels ---

/**
 * Non-destructive playback clip window for a trimmed local motion wallpaper.
 * The original video file stays 100% untouched on disk (zero re-encoding, zero quality loss)
 * and ExoPlayer loops strictly inside [startMs]..[endMs].
 */
data class VideoClipBounds(
    val startMs: Long,
    val endMs: Long,
) {
    val isValid: Boolean
        get() = startMs >= 0L && endMs > startMs + 250L

    val durationMs: Long
        get() = (endMs - startMs).coerceAtLeast(0L)
}

/**
 * Unified normalized framing transform shared identically between
 * Preview (WallpaperZoomableViewport) and Home (WallpaperBackground) for BOTH images and videos.
 *
 * - [scale]: 1f..4f zoom factor applied over natural ContentScale.Crop sizing.
 * - [offsetXFraction]: horizontal translation as a fraction of viewport width (0f = centered).
 * - [offsetYFraction]: vertical translation as a fraction of viewport height (0f = centered).
 */
data class WallpaperTransform(
    val scale: Float = 1f,
    val offsetXFraction: Float = 0f,
    val offsetYFraction: Float = 0f,
) {
    val isIdentity: Boolean
        get() = scale <= 1.01f &&
            abs(offsetXFraction) < 0.002f &&
            abs(offsetYFraction) < 0.002f

    /**
     * Storage-safe clamp preserving 1.0x aspect-overflow pan offsets (e.g., wide 16:9 media
     * framed on a portrait screen) while bounding extreme invalid values.
     */
    fun clamped(): WallpaperTransform {
        val safeScale = scale.coerceIn(1f, MAX_SCALE)
        return WallpaperTransform(
            scale = safeScale,
            offsetXFraction = offsetXFraction.coerceIn(-MAX_OFFSET_FRACTION, MAX_OFFSET_FRACTION),
            offsetYFraction = offsetYFraction.coerceIn(-MAX_OFFSET_FRACTION, MAX_OFFSET_FRACTION),
        )
    }

    /**
     * Exact pixel-boundary clamp for a concrete media aspect ratio and viewport aspect ratio
     * so neither photos nor videos can ever expose black background edges.
     */
    fun clampedForAspect(mediaAspect: Float, viewportAspect: Float): WallpaperTransform {
        val safeScale = scale.coerceIn(1f, MAX_SCALE)
        val (maxX, maxY) = computeMaxPanFractions(safeScale, mediaAspect, viewportAspect)
        return WallpaperTransform(
            scale = safeScale,
            offsetXFraction = offsetXFraction.coerceIn(-maxX, maxX),
            offsetYFraction = offsetYFraction.coerceIn(-maxY, maxY),
        )
    }

    companion object {
        const val MAX_SCALE = 4f
        const val MAX_OFFSET_FRACTION = 4f
        val Identity = WallpaperTransform(1f, 0f, 0f)

        /**
         * Returns `(cropFactorX, cropFactorY)` representing how much wider/taller the media is
         * than the viewport under `ContentScale.Crop` at `scale = 1.0f`.
         */
        fun computeCropFactors(mediaAspect: Float, viewportAspect: Float): Pair<Float, Float> {
            if (mediaAspect <= 0.01f || viewportAspect <= 0.01f) {
                return 1f to 1f
            }
            return if (mediaAspect > viewportAspect) {
                (mediaAspect / viewportAspect) to 1f
            } else {
                1f to (viewportAspect / mediaAspect)
            }
        }

        /**
         * Maximum valid `(offsetXFraction, offsetYFraction)` before any black edge would appear.
         * Allows full panning across hidden cropped edges even at `scale == 1.0f`.
         */
        fun computeMaxPanFractions(
            scale: Float,
            mediaAspect: Float,
            viewportAspect: Float,
        ): Pair<Float, Float> {
            val safeScale = scale.coerceIn(1f, MAX_SCALE)
            val (cropX, cropY) = computeCropFactors(mediaAspect, viewportAspect)
            val maxX = ((cropX * safeScale - 1f) / 2f).coerceAtLeast(0f)
            val maxY = ((cropY * safeScale - 1f) / 2f).coerceAtLeast(0f)
            return maxX to maxY
        }
    }
}

// --- Section: WallpaperDisplayMetrics ---

/**
 * Physical display resolution metrics without artificial downscaling ceilings.
 */
data class ScreenResolution(
    val widthPx: Int,
    val heightPx: Int,
) {
    val longEdge: Int get() = max(widthPx, heightPx)
    val shortEdge: Int get() = min(widthPx, heightPx)
}

/**
 * Resolves exact physical display bounds without artificial downscale caps,
 * ensuring wallpapers decode at the maximum native resolution the device screen can show.
 */
object WallpaperDisplayMetrics {

    /** Safe hardware GPU max bitmap/texture edge to avoid Canvas/GLES OOM on extreme photos. */
    const val GPU_MAX_TEXTURE_EDGE = 4096

    fun getNativeScreenResolution(ctx: Context): ScreenResolution {
        return try {
            val dm = ctx.resources.displayMetrics
            var w = dm.widthPixels
            var h = dm.heightPixels
            val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
            if (wm != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val bounds = wm.currentWindowMetrics.bounds
                w = max(w, bounds.width())
                h = max(h, bounds.height())
            }
            ScreenResolution(
                widthPx = w.coerceAtLeast(1080),
                heightPx = h.coerceAtLeast(1080),
            )
        } catch (_: Exception) {
            ScreenResolution(1080, 2400)
        }
    }

    /**
     * Computes exact pixel decode dimensions for Coil so images render at full native
     * display clarity (including crisp headroom when zoomed), safely clamped to GPU max texture.
     */
    fun getDecodeTargetSize(ctx: Context, zoomFactor: Float = 1f): Pair<Int, Int> {
        val screen = getNativeScreenResolution(ctx)
        val factor = zoomFactor.coerceIn(1f, 2.25f)
        val targetW = (screen.widthPx * factor).toInt().coerceIn(screen.widthPx, GPU_MAX_TEXTURE_EDGE)
        val targetH = (screen.heightPx * factor).toInt().coerceIn(screen.heightPx, GPU_MAX_TEXTURE_EDGE)
        return targetW to targetH
    }
}

// --- Section: WallpaperLuminanceAnalyzer ---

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

// --- Section: WallpaperCatalog ---

/**
 * Curated wallpaper catalog with verified Motion assets, deduplicated collections,
 * and dynamic full-screen-resolution photo URL resolution (q=100, no 2000px cap).
 */
object WallpaperCatalog {

    private const val REPO_CDN_BASE =
        "https://cdn.jsdelivr.net/gh/FlummoxGamer/UH-Browser@wallpaper"

    val categorizedWallpapers: Map<String, List<String>> = linkedMapOf(
        "Motion" to listOf(
            "$REPO_CDN_BASE/Motion/motion_1.mp4",
            "$REPO_CDN_BASE/Motion/motion_4.mp4",
            "$REPO_CDN_BASE/Motion/motion_5.mp4",
            "$REPO_CDN_BASE/Motion/motion_6.mp4",
            "$REPO_CDN_BASE/Motion/motion_8.mp4",
            "$REPO_CDN_BASE/Motion/motion_9.mp4",
            "$REPO_CDN_BASE/Motion/motion_10.mp4",
        ),
        "Anime" to listOf(
            "$REPO_CDN_BASE/Anime/anime_1.webp",
            "$REPO_CDN_BASE/Anime/anime_2.webp",
            "$REPO_CDN_BASE/Anime/anime_3.webp",
            "$REPO_CDN_BASE/Anime/anime_4.webp",
            "$REPO_CDN_BASE/Anime/anime_5.webp",
            "$REPO_CDN_BASE/Anime/anime_6.webp",
            "$REPO_CDN_BASE/Anime/anime_7.webp",
            "$REPO_CDN_BASE/Anime/anime_8.webp",
            "$REPO_CDN_BASE/Anime/anime_9.webp",
            "$REPO_CDN_BASE/Anime/anime_10.webp",
            "$REPO_CDN_BASE/Anime/anime_11.webp",
            "$REPO_CDN_BASE/Anime/anime_12.webp",
            "$REPO_CDN_BASE/Anime/anime_13.webp",
        ),
        "Cinematic" to listOf(
            "https://images.unsplash.com/photo-1519681393784-d120267933ba",
            "https://images.unsplash.com/photo-1531366936337-7c912a4589a7",
            "https://images.unsplash.com/photo-1748739550781-44dbf5fe0cdd",
            "https://images.unsplash.com/photo-1752486345389-ed3b299f34af",
            "https://images.unsplash.com/photo-1464822759023-fed622ff2c3b",
            "https://images.unsplash.com/photo-1509316975850-ff9c5deb0cd9",
            "https://images.unsplash.com/photo-1498084393753-b411b2d26b34",
            "https://images.unsplash.com/photo-1444703686981-a3abbc4d4fe3",
            "https://images.unsplash.com/photo-1677357623576-7c8aab08da22",
            "https://images.unsplash.com/photo-1506744038136-46273834b3fb",
            "https://images.unsplash.com/photo-1505118380757-91f5f5632de0",
            "https://images.unsplash.com/photo-1756738767692-be676b941656",
        ),
        "Abstract" to listOf(
            "https://images.unsplash.com/photo-1635776062360-af423602aff3",
            "https://images.unsplash.com/photo-1633547136812-6c4baeebbeda",
            "https://images.unsplash.com/photo-1548159417-f283998827c1",
            "https://images.unsplash.com/photo-1758843425923-9cad18eb2b7a",
            "https://images.unsplash.com/photo-1765046255505-083da4b856c8",
            "https://images.unsplash.com/photo-1604871000636-074fa5117945",
            "https://images.unsplash.com/photo-1567095761054-7a02e69e5c43",
            "https://images.unsplash.com/photo-1541701494587-cb58502866ab",
            "https://images.unsplash.com/photo-1558591710-4b4a1ae0f04d",
            "https://images.unsplash.com/photo-1618005182384-a83a8bd57fbe",
            "https://images.unsplash.com/photo-1620121692029-d088224ddc74",
            "https://images.unsplash.com/photo-1634017839464-5c339ebe3cb4",
        ),
        "Liquid Metal" to listOf(
            "https://images.unsplash.com/photo-1786800185510-ee94f5d27f9b",
            "https://images.unsplash.com/photo-1794797744217-b94562a8e8df",
            "https://images.unsplash.com/photo-1786870376519-7987d1c29755",
            "https://images.unsplash.com/photo-1793426558383-8da395cdd1bc",
            "https://images.unsplash.com/photo-1792121797014-7254bc236e08",
            "https://images.unsplash.com/photo-1784784760818-a014040d9003",
            "https://images.unsplash.com/photo-1793630723863-a6c98975d5be",
            "https://images.unsplash.com/photo-1793463191782-bf1350d2a408",
            "https://images.unsplash.com/photo-1594896733292-9a77b5809c63",
        ),
    )

    private const val REPO_RAW_BASE =
        "https://raw.githubusercontent.com/FlummoxGamer/UH-Browser/wallpaper"

    fun canonicalSourceKey(url: String): String = url.substringBefore('?').trim()

    fun isUnsplashUrl(url: String): Boolean = url.contains("images.unsplash.com", ignoreCase = true)

    fun isRepoImageUrl(url: String): Boolean {
        val base = url.substringBefore('?').lowercase()
        val isRepo = url.startsWith(REPO_CDN_BASE) || url.startsWith(REPO_RAW_BASE)
        return isRepo && !base.endsWith(".mp4") && !base.endsWith(".webm")
    }

    fun fallbackMirrorUrl(rawUrl: String): String? {
        return when {
            rawUrl.startsWith(REPO_CDN_BASE) -> REPO_RAW_BASE + rawUrl.removePrefix(REPO_CDN_BASE)
            rawUrl.startsWith(REPO_RAW_BASE) -> REPO_CDN_BASE + rawUrl.removePrefix(REPO_RAW_BASE)
            else -> null
        }
    }

    fun candidateUrls(rawUrl: String): List<String> {
        val fallback = fallbackMirrorUrl(rawUrl)
        return if (fallback != null && fallback != rawUrl) listOf(rawUrl, fallback) else listOf(rawUrl)
    }

    /**
     * Ordered thumbnail URL candidates for scrolling grids:
     * - Unsplash: server-resized query variant.
     * - GitHub-hosted images: edge-resized WebP via wsrv.nl (~20 KB), falling back to direct CDN and raw mirror.
     */
    fun thumbnailCandidates(rawUrl: String, widthPx: Int = 360): List<String> {
        val clampedWidth = widthPx.coerceIn(240, 900)
        if (isUnsplashUrl(rawUrl)) {
            val base = rawUrl.substringBefore('?')
            return listOf("$base?q=85&w=$clampedWidth&auto=format&fit=crop")
        }
        if (isRepoImageUrl(rawUrl)) {
            val encoded = runCatching { URLEncoder.encode(rawUrl, "UTF-8") }.getOrNull()
            val out = ArrayList<String>(3)
            if (!encoded.isNullOrBlank()) {
                out.add("https://wsrv.nl/?url=$encoded&w=$clampedWidth&output=webp&q=75")
            }
            out.add(rawUrl)
            fallbackMirrorUrl(rawUrl)?.takeIf { it != rawUrl }?.let { out.add(it) }
            return out
        }
        return candidateUrls(rawUrl)
    }

    /**
     * Lightweight crisp thumbnail URL for scrolling grids (fast loading, minimal bandwidth).
     */
    fun thumbnailUrl(rawUrl: String, widthPx: Int = 540): String {
        return thumbnailCandidates(rawUrl, widthPx).firstOrNull() ?: rawUrl
    }

    /**
     * Full native screen-max URL (q=100, dynamically sized to device long edge with zoom headroom).
     */
    fun fullResolutionUrl(ctx: Context, rawUrl: String): String {
        if (!isUnsplashUrl(rawUrl)) return rawUrl
        val base = rawUrl.substringBefore('?')
        val screen = WallpaperDisplayMetrics.getNativeScreenResolution(ctx)
        val requestedEdge = (screen.longEdge * 1.5f).roundToInt()
            .coerceIn(2160, WallpaperDisplayMetrics.GPU_MAX_TEXTURE_EDGE)
        return "$base?q=100&w=$requestedEdge&auto=format&fit=crop"
    }
}

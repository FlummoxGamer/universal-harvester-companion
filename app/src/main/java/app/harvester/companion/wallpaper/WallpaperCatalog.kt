package app.harvester.companion.wallpaper

import android.content.Context
import kotlin.math.roundToInt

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
     * Lightweight crisp thumbnail URL for scrolling grids (fast loading, minimal bandwidth).
     */
    fun thumbnailUrl(rawUrl: String, widthPx: Int = 540): String {
        if (!isUnsplashUrl(rawUrl)) return rawUrl
        val base = rawUrl.substringBefore('?')
        return "$base?q=85&w=${widthPx.coerceIn(320, 900)}&auto=format&fit=crop"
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

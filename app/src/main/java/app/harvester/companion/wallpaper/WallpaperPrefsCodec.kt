package app.harvester.companion.wallpaper

import android.content.Context
import android.content.SharedPreferences
import app.harvester.companion.WallpaperStore
import java.io.File

/**
 * SharedPreferences codec for active wallpaper selection, transforms, video clip bounds,
 * and drag-reordered recents ordering.
 */
internal object WallpaperPrefsCodec {
    private const val PREFS_NAME = "uh_wallpapers"
    const val KEY_CURRENT = "current_wallpaper_path"
    const val KEY_SOURCE_URL = "current_wallpaper_source_url"
    const val KEY_TEXT_COLOR = "wallpaper_text_color"
    const val KEY_IS_VIDEO = "wallpaper_is_video"
    const val KEY_DIM_ALPHA = "wallpaper_dim_alpha"
    const val KEY_TOP_DARK = "wallpaper_top_dark"
    const val KEY_BOTTOM_DARK = "wallpaper_bottom_dark"
    const val KEY_TRANSFORM_V2 = "wallpaper_transform_v2"
    const val KEY_ZOOM_PORTRAIT = "wallpaper_zoom_portrait"
    const val KEY_PAN_X_PORTRAIT = "wallpaper_pan_x_portrait"
    const val KEY_PAN_Y_PORTRAIT = "wallpaper_pan_y_portrait"
    const val KEY_ZOOM_LANDSCAPE = "wallpaper_zoom_landscape"
    const val KEY_PAN_X_LANDSCAPE = "wallpaper_pan_x_landscape"
    const val KEY_PAN_Y_LANDSCAPE = "wallpaper_pan_y_landscape"
    private const val KEY_RECENTS_ORDER = "wallpaper_recents_order"
    private const val KEY_CLIP_BOUNDS_PREFIX = "video_clip_"

    fun getPrefs(ctx: Context): SharedPreferences =
        ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun readState(ctx: Context): WallpaperStore.WallpaperState {
        val prefs = getPrefs(ctx)
        var path = prefs.getString(KEY_CURRENT, null)
        var isVideo = prefs.getBoolean(KEY_IS_VIDEO, false)
        var textColor = prefs.getInt(KEY_TEXT_COLOR, 0)
        var sourceUrl = prefs.getString(KEY_SOURCE_URL, null)
        var dimAlpha = prefs.getFloat(KEY_DIM_ALPHA, 0f).coerceIn(0f, WallpaperStore.MAX_DIM_ALPHA)

        if (!path.isNullOrBlank() && path != "default" && !path.startsWith("http") && !path.startsWith("content://")) {
            val file = File(path)
            if (!file.exists() || file.length() == 0L) {
                path = "default"
                isVideo = false
                textColor = 0
                sourceUrl = null
                dimAlpha = 0f
                prefs.edit()
                    .putString(KEY_CURRENT, "default")
                    .remove(KEY_SOURCE_URL)
                    .putBoolean(KEY_IS_VIDEO, false)
                    .putInt(KEY_TEXT_COLOR, 0)
                    .putFloat(KEY_DIM_ALPHA, 0f)
                    .putInt(KEY_TOP_DARK, -1)
                    .putInt(KEY_BOTTOM_DARK, -1)
                    .apply()
            }
        }

        val hasCustom = !path.isNullOrBlank() && path != "default"
        val topInt = if (hasCustom) prefs.getInt(KEY_TOP_DARK, -1) else -1
        val bottomInt = if (hasCustom) prefs.getInt(KEY_BOTTOM_DARK, -1) else -1
        return WallpaperStore.WallpaperState(
            path = path,
            sourceUrl = if (hasCustom) sourceUrl else null,
            isVideo = isVideo,
            textColor = textColor,
            dimAlpha = if (hasCustom) dimAlpha else 0f,
            isTopDark = when (topInt) { 1 -> true; 0 -> false; else -> null },
            isBottomDark = when (bottomInt) { 1 -> true; 0 -> false; else -> null },
            portraitTransform = readTransform(prefs, isLandscape = false),
            landscapeTransform = readTransform(prefs, isLandscape = true),
            clipBounds = if (hasCustom && isVideo) getVideoClipBounds(ctx, path) else null,
        )
    }

    fun readTransform(prefs: SharedPreferences, isLandscape: Boolean): WallpaperTransform {
        if (!prefs.getBoolean(KEY_TRANSFORM_V2, false)) {
            return WallpaperTransform.Identity
        }
        val zoomKey = if (isLandscape) KEY_ZOOM_LANDSCAPE else KEY_ZOOM_PORTRAIT
        val panXKey = if (isLandscape) KEY_PAN_X_LANDSCAPE else KEY_PAN_X_PORTRAIT
        val panYKey = if (isLandscape) KEY_PAN_Y_LANDSCAPE else KEY_PAN_Y_PORTRAIT
        return WallpaperTransform(
            scale = prefs.getFloat(zoomKey, 1f),
            offsetXFraction = prefs.getFloat(panXKey, 0f),
            offsetYFraction = prefs.getFloat(panYKey, 0f),
        ).clamped()
    }

    fun writeTransform(ctx: Context, isLandscape: Boolean, clamped: WallpaperTransform) {
        val zoomKey = if (isLandscape) KEY_ZOOM_LANDSCAPE else KEY_ZOOM_PORTRAIT
        val panXKey = if (isLandscape) KEY_PAN_X_LANDSCAPE else KEY_PAN_X_PORTRAIT
        val panYKey = if (isLandscape) KEY_PAN_Y_LANDSCAPE else KEY_PAN_Y_PORTRAIT
        getPrefs(ctx).edit()
            .putBoolean(KEY_TRANSFORM_V2, true)
            .putFloat(zoomKey, clamped.scale)
            .putFloat(panXKey, clamped.offsetXFraction)
            .putFloat(panYKey, clamped.offsetYFraction)
            .apply()
    }

    fun resetTransforms(ctx: Context) {
        getPrefs(ctx).edit()
            .putBoolean(KEY_TRANSFORM_V2, true)
            .putFloat(KEY_ZOOM_PORTRAIT, 1f)
            .putFloat(KEY_PAN_X_PORTRAIT, 0f)
            .putFloat(KEY_PAN_Y_PORTRAIT, 0f)
            .putFloat(KEY_ZOOM_LANDSCAPE, 1f)
            .putFloat(KEY_PAN_X_LANDSCAPE, 0f)
            .putFloat(KEY_PAN_Y_LANDSCAPE, 0f)
            .apply()
    }

    fun writeVideoClipBounds(ctx: Context, videoPath: String, bounds: VideoClipBounds?) {
        val name = File(videoPath).name
        if (name.isBlank()) return
        val key = KEY_CLIP_BOUNDS_PREFIX + name
        val editor = getPrefs(ctx).edit()
        if (bounds != null && bounds.isValid) {
            editor.putString(key, "${bounds.startMs}:${bounds.endMs}")
        } else {
            editor.remove(key)
        }
        editor.apply()
    }

    fun getVideoClipBounds(ctx: Context, videoPath: String?): VideoClipBounds? {
        if (videoPath.isNullOrBlank() || videoPath.startsWith("http")) return null
        val name = File(videoPath).name
        if (name.isBlank()) return null
        val raw = getPrefs(ctx).getString(KEY_CLIP_BOUNDS_PREFIX + name, null) ?: return null
        val parts = raw.split(":")
        if (parts.size != 2) return null
        val startMs = parts[0].toLongOrNull() ?: return null
        val endMs = parts[1].toLongOrNull() ?: return null
        return VideoClipBounds(startMs, endMs).takeIf { it.isValid }
    }

    fun readSavedOrder(ctx: Context): List<String> {
        val raw = getPrefs(ctx).getString(KEY_RECENTS_ORDER, null).orEmpty()
        if (raw.isBlank()) return emptyList()
        return raw.split('\n').filter { it.isNotBlank() }
    }

    fun writeSavedOrder(ctx: Context, fileNames: List<String>) {
        val distinct = fileNames.filter { it.isNotBlank() }.distinct().take(WallpaperStore.MAX_RECENT_ITEMS * 2)
        getPrefs(ctx).edit().putString(KEY_RECENTS_ORDER, distinct.joinToString("\n")).apply()
    }

    fun prependToRecentOrder(ctx: Context, fileName: String) {
        val current = readSavedOrder(ctx).toMutableList()
        current.remove(fileName)
        current.add(0, fileName)
        writeSavedOrder(ctx, current)
    }

    fun removeFromRecentOrder(ctx: Context, fileName: String) {
        val current = readSavedOrder(ctx).toMutableList()
        if (current.remove(fileName)) {
            writeSavedOrder(ctx, current)
        }
    }
}

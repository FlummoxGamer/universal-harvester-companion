package app.harvester.companion

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.core.graphics.ColorUtils
import app.harvester.companion.wallpaper.VideoClipBounds
import app.harvester.companion.wallpaper.WallpaperCatalog
import app.harvester.companion.wallpaper.WallpaperLuminanceAnalyzer
import app.harvester.companion.wallpaper.WallpaperMediaCache
import app.harvester.companion.wallpaper.WallpaperMediaProcessor
import app.harvester.companion.wallpaper.WallpaperPrefsCodec
import app.harvester.companion.wallpaper.WallpaperStorageManager
import app.harvester.companion.wallpaper.WallpaperTransform
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File

/**
 * Public facade for Home wallpaper state, delegating persistence to [WallpaperPrefsCodec],
 * luminance analysis to [WallpaperLuminanceAnalyzer], and media I/O to [WallpaperStorageManager].
 */
object WallpaperStore {
    const val MAX_RECENT_ITEMS = 30
    const val MAX_DIM_ALPHA = 0.65f

    data class WallpaperState(
        val path: String?,
        val sourceUrl: String? = null,
        val isVideo: Boolean = false,
        val textColor: Int = 0,
        val dimAlpha: Float = 0f,
        val isTopDark: Boolean? = null,
        val isBottomDark: Boolean? = null,
        val portraitTransform: WallpaperTransform = WallpaperTransform.Identity,
        val landscapeTransform: WallpaperTransform = WallpaperTransform.Identity,
        val clipBounds: VideoClipBounds? = null,
    )

    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _stateFlow = MutableStateFlow<WallpaperState?>(null)

    fun wallpaperFlow(ctx: Context): StateFlow<WallpaperState> {
        val current = _stateFlow.value
        if (current == null) {
            val loaded = WallpaperPrefsCodec.readState(ctx)
            _stateFlow.value = loaded
            if (!loaded.path.isNullOrBlank() && loaded.path != "default" && loaded.isTopDark == null) {
                computeAndPersistLuminanceAsync(
                    ctx = ctx.applicationContext,
                    path = loaded.path,
                    isVideo = loaded.isVideo,
                    dimAlpha = loaded.dimAlpha,
                )
            }
        }
        @Suppress("UNCHECKED_CAST")
        return _stateFlow.asStateFlow() as StateFlow<WallpaperState>
    }

    fun getWallpaperDir(ctx: Context): File = WallpaperStorageManager.getWallpaperDir(ctx)

    fun posterFileFor(videoPath: String): File = WallpaperStorageManager.posterFileFor(videoPath)

    fun isVideoFileOrUrl(value: String): Boolean = WallpaperStorageManager.isVideoFileOrUrl(value)

    fun setVideoClipBounds(ctx: Context, videoPath: String, bounds: VideoClipBounds?) {
        WallpaperPrefsCodec.writeVideoClipBounds(ctx, videoPath, bounds)
        val prev = _stateFlow.value
        if (prev != null && prev.path == videoPath) {
            _stateFlow.value = prev.copy(clipBounds = bounds?.takeIf { it.isValid })
        }
    }

    fun getVideoClipBounds(ctx: Context, videoPath: String?): VideoClipBounds? =
        WallpaperPrefsCodec.getVideoClipBounds(ctx, videoPath)

    fun saveRecentOrder(ctx: Context, orderedPaths: List<String>) {
        WallpaperPrefsCodec.writeSavedOrder(ctx, orderedPaths.map { File(it).name })
    }

    fun saveWallpaper(ctx: Context, uri: Uri): String? = WallpaperStorageManager.saveWallpaper(ctx, uri)

    fun saveLocalVideo(
        ctx: Context,
        uri: Uri,
        startSec: Float? = null,
        durationSec: Float? = null,
        loopMode: app.harvester.companion.wallpaper.WallpaperLoopMode = app.harvester.companion.wallpaper.WallpaperLoopMode.STANDARD,
        onProgress: ((Float) -> Unit)? = null,
        onStageChanged: ((String) -> Unit)? = null,
        cancelToken: WallpaperMediaProcessor.TrimCancellationToken? = null,
    ): String? = WallpaperStorageManager.saveLocalVideo(
        ctx = ctx,
        uri = uri,
        startSec = startSec,
        durationSec = durationSec,
        loopMode = loopMode,
        onProgress = onProgress,
        onStageChanged = onStageChanged,
        cancelToken = cancelToken,
        onClipBoundsUpdated = { path, bounds -> setVideoClipBounds(ctx, path, bounds) },
    )

    suspend fun downloadAndPrepareWallpaper(
        ctx: Context,
        rawUrl: String,
        onStageChanged: ((isDownloading: Boolean) -> Unit)? = null,
    ): String? = WallpaperStorageManager.downloadAndPrepareWallpaper(ctx, rawUrl, onStageChanged)

    fun hasSavedRemoteWallpaper(ctx: Context, rawUrl: String): Boolean =
        WallpaperStorageManager.hasSavedRemoteWallpaper(ctx, rawUrl)

    fun isRemoteUrlActive(ctx: Context, rawUrl: String, state: WallpaperState): Boolean {
        val activePath = state.path
        if (activePath.isNullOrBlank() || activePath == "default") return false
        val canonical = WallpaperCatalog.canonicalSourceKey(rawUrl)
        if (!state.sourceUrl.isNullOrBlank() && state.sourceUrl == canonical) return true
        val hash = WallpaperMediaCache.urlHash(rawUrl)
        val activeName = File(activePath).name
        return activeName.startsWith("motion_$hash.") || activeName.startsWith("wall_$hash.")
    }

    fun ensureVideoPoster(videoPath: String, timeMs: Long = 0L, forceRegenerate: Boolean = false) =
        WallpaperStorageManager.ensureVideoPoster(videoPath, timeMs, forceRegenerate)

    fun generateVideoThumbnail(videoPath: String, timeMs: Long = 0L): Bitmap? =
        WallpaperMediaProcessor.generateVideoPosterBitmap(videoPath, timeMs)

    fun setCurrentWallpaper(
        ctx: Context,
        path: String?,
        textColor: Int,
        isVideo: Boolean = false,
        sourceUrl: String? = null,
        dimAlpha: Float = 0f,
    ) {
        val appCtx = ctx.applicationContext
        val prefs = WallpaperPrefsCodec.getPrefs(appCtx)
        val isCustom = !path.isNullOrBlank() && path != "default"
        val safeDim = if (isCustom) dimAlpha.coerceIn(0f, MAX_DIM_ALPHA) else 0f
        val canonicalSource = if (isCustom && !sourceUrl.isNullOrBlank()) {
            WallpaperCatalog.canonicalSourceKey(sourceUrl)
        } else null

        val editor = prefs.edit()
            .putString(WallpaperPrefsCodec.KEY_CURRENT, path)
            .putString(WallpaperPrefsCodec.KEY_SOURCE_URL, canonicalSource)
            .putInt(WallpaperPrefsCodec.KEY_TEXT_COLOR, if (isCustom) textColor else 0)
            .putBoolean(WallpaperPrefsCodec.KEY_IS_VIDEO, isCustom && isVideo)
            .putFloat(WallpaperPrefsCodec.KEY_DIM_ALPHA, safeDim)

        if (!isCustom) {
            editor.putInt(WallpaperPrefsCodec.KEY_TOP_DARK, -1)
                .putInt(WallpaperPrefsCodec.KEY_BOTTOM_DARK, -1)
                .putBoolean(WallpaperPrefsCodec.KEY_TRANSFORM_V2, true)
                .putFloat(WallpaperPrefsCodec.KEY_ZOOM_PORTRAIT, 1f)
                .putFloat(WallpaperPrefsCodec.KEY_PAN_X_PORTRAIT, 0f)
                .putFloat(WallpaperPrefsCodec.KEY_PAN_Y_PORTRAIT, 0f)
                .putFloat(WallpaperPrefsCodec.KEY_ZOOM_LANDSCAPE, 1f)
                .putFloat(WallpaperPrefsCodec.KEY_PAN_X_LANDSCAPE, 0f)
                .putFloat(WallpaperPrefsCodec.KEY_PAN_Y_LANDSCAPE, 0f)
                .apply()
            _stateFlow.value = WallpaperState(path = path)
            return
        }

        val estDark = if (safeDim >= 0.35f) {
            true
        } else if (textColor != 0) {
            ColorUtils.calculateLuminance(textColor) > 0.5
        } else {
            true
        }

        editor.putInt(WallpaperPrefsCodec.KEY_TOP_DARK, if (estDark) 1 else 0)
            .putInt(WallpaperPrefsCodec.KEY_BOTTOM_DARK, if (estDark) 1 else 0)
            .apply()

        val portraitTransform = WallpaperPrefsCodec.readTransform(prefs, isLandscape = false)
        val landscapeTransform = WallpaperPrefsCodec.readTransform(prefs, isLandscape = true)
        val activeClipBounds = if (isVideo) getVideoClipBounds(appCtx, path) else null
        _stateFlow.value = WallpaperState(
            path = path,
            sourceUrl = canonicalSource,
            isVideo = isVideo,
            textColor = textColor,
            dimAlpha = safeDim,
            isTopDark = estDark,
            isBottomDark = estDark,
            portraitTransform = portraitTransform,
            landscapeTransform = landscapeTransform,
            clipBounds = activeClipBounds,
        )

        computeAndPersistLuminanceAsync(appCtx, path, isVideo, safeDim)
    }

    private fun computeAndPersistLuminanceAsync(
        ctx: Context,
        path: String,
        isVideo: Boolean,
        dimAlpha: Float,
    ) {
        ioScope.launch {
            try {
                val lum = WallpaperLuminanceAnalyzer.computeStripLuminance(ctx, path, isVideo, dimAlpha)
                    ?: return@launch
                val prefs = WallpaperPrefsCodec.getPrefs(ctx)
                if (prefs.getString(WallpaperPrefsCodec.KEY_CURRENT, null) == path) {
                    prefs.edit()
                        .putInt(WallpaperPrefsCodec.KEY_TOP_DARK, if (lum.isTopDark) 1 else 0)
                        .putInt(WallpaperPrefsCodec.KEY_BOTTOM_DARK, if (lum.isBottomDark) 1 else 0)
                        .apply()
                    val prev = _stateFlow.value ?: WallpaperPrefsCodec.readState(ctx)
                    _stateFlow.value = prev.copy(
                        isTopDark = lum.isTopDark,
                        isBottomDark = lum.isBottomDark,
                    )
                }
            } catch (e: Exception) {
                UHLog.w("wallpaper_warn", "Failed calculating wallpaper strip luminance: ${e.message}")
            }
        }
    }

    fun isStripDark(
        bmp: Bitmap,
        topRatioStart: Float,
        topRatioEnd: Float,
        dimAlpha: Float = 0f,
    ): Boolean = WallpaperLuminanceAnalyzer.isStripDark(bmp, topRatioStart, topRatioEnd, dimAlpha)

    fun getCurrentWallpaper(ctx: Context): String? =
        WallpaperPrefsCodec.getPrefs(ctx).getString(WallpaperPrefsCodec.KEY_CURRENT, null)

    fun isCurrentVideo(ctx: Context): Boolean =
        WallpaperPrefsCodec.getPrefs(ctx).getBoolean(WallpaperPrefsCodec.KEY_IS_VIDEO, false)

    fun getTextColor(ctx: Context): Int =
        WallpaperPrefsCodec.getPrefs(ctx).getInt(WallpaperPrefsCodec.KEY_TEXT_COLOR, 0)

    fun getDimAlpha(ctx: Context): Float =
        WallpaperPrefsCodec.getPrefs(ctx).getFloat(WallpaperPrefsCodec.KEY_DIM_ALPHA, 0f).coerceIn(0f, MAX_DIM_ALPHA)

    fun setWallpaperTransform(ctx: Context, isLandscape: Boolean, transform: WallpaperTransform) {
        val clamped = transform.clamped()
        WallpaperPrefsCodec.writeTransform(ctx, isLandscape, clamped)
        val prev = _stateFlow.value
        if (prev != null) {
            _stateFlow.value = if (isLandscape) {
                prev.copy(landscapeTransform = clamped)
            } else {
                prev.copy(portraitTransform = clamped)
            }
        }
    }

    fun resetWallpaperTransforms(ctx: Context) {
        WallpaperPrefsCodec.resetTransforms(ctx)
        val prev = _stateFlow.value
        if (prev != null) {
            _stateFlow.value = prev.copy(
                portraitTransform = WallpaperTransform.Identity,
                landscapeTransform = WallpaperTransform.Identity,
            )
        }
    }

    fun getWallpaperTransform(ctx: Context, isLandscape: Boolean): WallpaperTransform =
        WallpaperPrefsCodec.readTransform(WallpaperPrefsCodec.getPrefs(ctx), isLandscape)

    fun getRecent(ctx: Context): List<String> = WallpaperStorageManager.getRecent(ctx)

    fun deleteWallpaper(ctx: Context, path: String) {
        try {
            val isDeletingActive = getCurrentWallpaper(ctx) == path
            val file = File(path)
            file.delete()
            posterFileFor(path).delete()
            setVideoClipBounds(ctx, path, null)
            WallpaperPrefsCodec.removeFromRecentOrder(ctx, file.name)
            if (isDeletingActive) {
                setCurrentWallpaper(ctx, "default", 0, isVideo = false, sourceUrl = null, dimAlpha = 0f)
            }
        } catch (_: Exception) {}
    }

    fun clearAll(ctx: Context) {
        try {
            getWallpaperDir(ctx).listFiles()?.forEach {
                if (it.name != ".nomedia") it.delete()
            }
            WallpaperMediaCache.clearCache(ctx)
            WallpaperPrefsCodec.getPrefs(ctx).edit().clear().apply()
            _stateFlow.value = WallpaperState(path = null)
        } catch (_: Exception) {}
    }

    fun getSampledBitmap(path: String, reqWidth: Int, reqHeight: Int): Bitmap? =
        WallpaperLuminanceAnalyzer.getSampledBitmap(path, reqWidth, reqHeight)
}

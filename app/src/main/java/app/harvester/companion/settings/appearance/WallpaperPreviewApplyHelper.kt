package app.harvester.companion.settings.appearance

import android.content.Context
import android.graphics.Color as AndroidColor
import android.os.Handler
import android.os.Looper
import androidx.core.graphics.ColorUtils
import androidx.palette.graphics.Palette
import app.harvester.companion.UHLog
import app.harvester.companion.WallpaperStore
import app.harvester.companion.wallpaper.WallpaperMediaCache
import app.harvester.companion.wallpaper.WallpaperTransform
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

import java.util.concurrent.atomic.AtomicBoolean

internal object WallpaperPreviewApplyHelper {

    private val mainHandler = Handler(Looper.getMainLooper())

    fun startApply(
        context: Context,
        scope: CoroutineScope,
        selectedUri: String,
        isVideo: Boolean,
        isLandscape: Boolean,
        storedPath: String?,
        rawTransform: WallpaperTransform,
        mediaAspect: Float,
        viewAspect: Float,
        dimAlpha: Float,
        onStageChanged: (Int) -> Unit,
        onError: (String) -> Unit,
        onCompleted: () -> Unit,
    ) {
        if (selectedUri == "default") {
            WallpaperStore.setCurrentWallpaper(context, "default", 0, false)
            onCompleted()
            return
        }

        val transformToSave = rawTransform.clampedForAspect(mediaAspect, viewAspect)
        val appliedDim = dimAlpha.coerceIn(0f, WallpaperStore.MAX_DIM_ALPHA)
        val isRemote = selectedUri.startsWith("http")
        val alreadyAvailableLocally = !isRemote ||
            WallpaperStore.hasSavedRemoteWallpaper(context, selectedUri) ||
            WallpaperMediaCache.isRemoteAssetCached(context, selectedUri, isVideo)

        // Show "Setting up..." when cached/local; only "Downloading..." if genuinely transferring
        onStageChanged(if (alreadyAvailableLocally) 1 else 2)

        scope.launch(Dispatchers.IO) {
            val applyFinished = AtomicBoolean(false)
            try {
                var finalPath = selectedUri
                if (isRemote) {
                    val downloaded = withTimeoutOrNull(36_000L) {
                        WallpaperStore.downloadAndPrepareWallpaper(
                            ctx = context,
                            rawUrl = selectedUri,
                            onStageChanged = { downloading ->
                                mainHandler.post {
                                    if (!applyFinished.get()) {
                                        onStageChanged(if (downloading) 2 else 1)
                                    }
                                }
                            },
                        )
                    }
                    if (downloaded == null) {
                        WallpaperMediaCache.cancelInFlightVideo(selectedUri)
                        applyFinished.set(true)
                        withContext(Dispatchers.Main) {
                            onError("Timed out or failed downloading wallpaper. Tap to retry.")
                        }
                        return@launch
                    }
                    finalPath = downloaded
                }

                mainHandler.post {
                    if (!applyFinished.get()) onStageChanged(1)
                }

                val resolvedIsVideo = isVideo || WallpaperStore.isVideoFileOrUrl(finalPath)
                val clipStartMs = if (resolvedIsVideo) {
                    WallpaperStore.getVideoClipBounds(context, finalPath)?.startMs ?: 0L
                } else {
                    0L
                }

                // Bound thumbnail/palette extraction strictly so unusual codecs never stall Apply
                val textColor = withTimeoutOrNull(4_500L) {
                    val bitmap = if (resolvedIsVideo) {
                        val poster = WallpaperStore.posterFileFor(finalPath)
                        if (poster.exists() && poster.length() > 256L) {
                            WallpaperStore.getSampledBitmap(poster.absolutePath, 240, 420)
                        } else {
                            WallpaperStore.generateVideoThumbnail(finalPath, clipStartMs)
                        }
                    } else {
                        WallpaperStore.getSampledBitmap(finalPath, 240, 420)
                    }

                    if (bitmap != null) {
                        val palette = Palette.from(bitmap).generate()
                        val rawDom = palette.getDominantColor(AndroidColor.DKGRAY)
                        val blended = if (appliedDim > 0.01f) {
                            ColorUtils.blendARGB(rawDom, AndroidColor.BLACK, appliedDim)
                        } else {
                            rawDom
                        }
                        val lum = ColorUtils.calculateLuminance(blended)
                        bitmap.recycle()
                        if (lum > 0.5) AndroidColor.BLACK else AndroidColor.WHITE
                    } else {
                        AndroidColor.WHITE
                    }
                } ?: AndroidColor.WHITE

                applyFinished.set(true)
                withContext(Dispatchers.Main) {
                    val switchingWallpaper = storedPath != finalPath
                    if (switchingWallpaper) {
                        WallpaperStore.resetWallpaperTransforms(context)
                    }
                    WallpaperStore.setWallpaperTransform(context, isLandscape, transformToSave)
                    WallpaperStore.setCurrentWallpaper(
                        ctx = context,
                        path = finalPath,
                        textColor = textColor,
                        isVideo = resolvedIsVideo,
                        sourceUrl = if (isRemote) selectedUri else null,
                        dimAlpha = appliedDim,
                    )
                    onCompleted()
                }
            } catch (e: Exception) {
                applyFinished.set(true)
                UHLog.e("wallpaper_error", "Preview apply failed: ${e.message}")
                withContext(Dispatchers.Main) {
                    onError("Could not apply wallpaper")
                }
            }
        }
    }
}

package app.harvester.companion.settings.appearance

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.palette.graphics.Palette
import app.harvester.companion.Shortcut
import app.harvester.companion.WallpaperStore
import app.harvester.companion.wallpaper.SeamlessVideoWallpaperPlayer
import app.harvester.companion.wallpaper.VideoClipBounds
import app.harvester.companion.wallpaper.WallpaperCatalog
import app.harvester.companion.wallpaper.WallpaperDisplayMetrics
import app.harvester.companion.wallpaper.WallpaperMediaCache
import app.harvester.companion.wallpaper.WallpaperMediaProcessor
import app.harvester.companion.wallpaper.WallpaperTransform
import app.harvester.companion.wallpaper.WallpaperZoomableViewport
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.request.videoFrameMillis
import coil.size.Precision
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

@Composable
internal fun WallpaperPreviewPage(
    item: String,
    isVideo: Boolean,
    isPageActive: Boolean,
    isLandscape: Boolean,
    dimAlpha: Float,
    overlayAlpha: Float,
    shortcuts: List<Shortcut>,
    titleColorInt: Int,
    transform: WallpaperTransform,
    mediaAspect: Float,
    onMediaAspectResolved: (Float) -> Unit,
    onImageLoadingChanged: (Boolean) -> Unit,
    onTransformChange: (WallpaperTransform) -> Unit,
    onInteractionChanged: (Boolean) -> Unit,
    onDetectedDominantColor: (Int) -> Unit,
) {
    val context = LocalContext.current
    val titleColor = if (item == "default") MaterialTheme.colorScheme.onBackground else Color(titleColorInt)
    val shadowColor = if (titleColorInt == AndroidColor.BLACK) Color.White else Color.Black

    Box(modifier = Modifier.fillMaxSize()) {
        when {
            item == "default" -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background),
                )
            }
            isVideo -> {
                val clipBounds = remember(item) {
                    if (!item.startsWith("http")) WallpaperStore.getVideoClipBounds(context, item) else null
                }
                WallpaperZoomableViewport(
                    transform = transform,
                    mediaAspectRatio = mediaAspect,
                    applyGraphicsLayerToContent = false,
                    onTransformChange = onTransformChange,
                    onInteractionChanged = onInteractionChanged,
                    modifier = Modifier.fillMaxSize(),
                ) { liveTransform ->
                    PreviewVideoLayer(
                        item = item,
                        clipBounds = clipBounds,
                        isPageActive = isPageActive,
                        transform = liveTransform,
                        mediaAspect = mediaAspect,
                        onAspectResolved = onMediaAspectResolved,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
            else -> {
                val isRemoteImage = item.startsWith("http")
                val resolvedUrl = remember(item) {
                    if (isRemoteImage) WallpaperCatalog.fullResolutionUrl(context, item) else item
                }
                val thumbUrl = remember(item) {
                    if (isRemoteImage) WallpaperCatalog.thumbnailUrl(item) else null
                }
                val imageModel: Any = remember(resolvedUrl) {
                    if (resolvedUrl.startsWith("http")) resolvedUrl else File(resolvedUrl)
                }

                LaunchedEffect(resolvedUrl) {
                    if (!resolvedUrl.startsWith("http")) {
                        val (aspect, dom) = withContext(Dispatchers.IO) {
                            val a = WallpaperMediaProcessor.getImageAspectRatio(resolvedUrl)
                            val c = try {
                                val bmp = WallpaperStore.getSampledBitmap(resolvedUrl, 160, 280)
                                if (bmp != null) {
                                    val color = Palette.from(bmp).generate().getDominantColor(AndroidColor.DKGRAY)
                                    bmp.recycle()
                                    color
                                } else AndroidColor.DKGRAY
                            } catch (_: Exception) {
                                AndroidColor.DKGRAY
                            }
                            a to c
                        }
                        if (aspect > 0.01f) onMediaAspectResolved(aspect)
                        onDetectedDominantColor(dom)
                        onImageLoadingChanged(false)
                    }
                }

                val thumbRequest = remember(context, thumbUrl) {
                    thumbUrl?.let {
                        ImageRequest.Builder(context)
                            .data(it)
                            .size(480, 720)
                            .crossfade(false)
                            .build()
                    }
                }

                val imageRequest = remember(context, imageModel, transform.scale) {
                    val (targetW, targetH) = WallpaperDisplayMetrics.getDecodeTargetSize(context, transform.scale)
                    ImageRequest.Builder(context)
                        .data(imageModel)
                        .size(targetW, targetH)
                        .precision(Precision.INEXACT)
                        .bitmapConfig(Bitmap.Config.ARGB_8888)
                        .allowHardware(true)
                        .crossfade(if (isRemoteImage) 160 else 0)
                        .build()
                }

                WallpaperZoomableViewport(
                    transform = transform,
                    mediaAspectRatio = mediaAspect,
                    applyGraphicsLayerToContent = true,
                    onTransformChange = onTransformChange,
                    onInteractionChanged = onInteractionChanged,
                    modifier = Modifier.fillMaxSize(),
                ) { _ ->
                    Box(modifier = Modifier.fillMaxSize()) {
                        if (thumbRequest != null) {
                            AsyncImage(
                                model = thumbRequest,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                onSuccess = { state ->
                                    if (mediaAspect <= 0.01f) {
                                        val d = state.result.drawable
                                        if (d.intrinsicWidth > 0 && d.intrinsicHeight > 0) {
                                            onMediaAspectResolved(d.intrinsicWidth.toFloat() / d.intrinsicHeight.toFloat())
                                        }
                                    }
                                },
                                modifier = Modifier.fillMaxSize(),
                            )
                        }

                        AsyncImage(
                            model = imageRequest,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            onLoading = {
                                if (isRemoteImage) onImageLoadingChanged(true)
                            },
                            onSuccess = { state ->
                                onImageLoadingChanged(false)
                                val d = state.result.drawable
                                if (d.intrinsicWidth > 0 && d.intrinsicHeight > 0) {
                                    onMediaAspectResolved(d.intrinsicWidth.toFloat() / d.intrinsicHeight.toFloat())
                                }
                            },
                            onError = {
                                onImageLoadingChanged(false)
                            },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        }

        if (item != "default" && dimAlpha > 0.005f) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = dimAlpha)),
            )
        }

        if (overlayAlpha > 0.01f) {
            PreviewHomeOverlay(
                overlayAlpha = overlayAlpha,
                isLandscape = isLandscape,
                hasCustomBg = item != "default",
                shortcuts = shortcuts,
                titleColor = titleColor,
                shadowColor = shadowColor,
            )
        }
    }
}

/**
 * Zero-flash motion preview layer that keeps the local WebP/poster base layer mounted under the active player.
 */
@Composable
internal fun PreviewVideoLayer(
    item: String,
    clipBounds: VideoClipBounds?,
    isPageActive: Boolean,
    transform: WallpaperTransform,
    mediaAspect: Float,
    onAspectResolved: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    var probe by remember(item) { mutableStateOf<WallpaperMediaProcessor.VideoProbe?>(null) }

    val cachedTick by WallpaperMediaCache.cachedVideoTick.collectAsState()
    val cachedLocalFile = remember(item, isPageActive, cachedTick) {
        if (item.startsWith("http")) WallpaperMediaCache.getCachedVideoFile(context, item) else null
    }
    var remoteThumbFile by remember(item) {
        mutableStateOf(
            if (item.startsWith("http")) WallpaperMediaCache.getCachedMotionThumb(context, item) else null,
        )
    }
    val localPosterFile = remember(item) {
        if (!item.startsWith("http")) {
            WallpaperStore.posterFileFor(item).takeIf { it.exists() && it.length() > 0L }
        } else null
    }

    LaunchedEffect(item, cachedLocalFile) {
        val localPath = when {
            !item.startsWith("http") -> item
            cachedLocalFile != null -> cachedLocalFile.absolutePath
            else -> null
        }
        if (item.startsWith("http") && remoteThumbFile == null && cachedLocalFile != null) {
            remoteThumbFile = WallpaperMediaCache.getOrExtractMotionThumb(context, item)
        }
        if (localPath != null) {
            val p = withContext(Dispatchers.IO) { WallpaperMediaProcessor.probeVideo(localPath) }
            probe = p
            if (p.aspectRatio > 0.01f) onAspectResolved(p.aspectRatio)
        }
    }

    LaunchedEffect(item, isPageActive) {
        if (isPageActive && item.startsWith("http") && cachedLocalFile == null) {
            WallpaperMediaCache.prefetchVideoAsync(context, item)
        }
    }

    val posterFile = localPosterFile ?: remoteThumbFile
    val posterRequest = remember(context, item, posterFile, cachedLocalFile, clipBounds) {
        val data: Any? = posterFile
            ?: cachedLocalFile
            ?: if (!item.startsWith("http")) File(item) else null
        data?.let {
            ImageRequest.Builder(context)
                .data(it)
                .apply {
                    if (posterFile == null) {
                        videoFrameMillis(clipBounds?.startMs ?: 0L)
                    }
                }
                .crossfade(false)
                .build()
        }
    }

    BoxWithConstraints(
        contentAlignment = Alignment.Center,
        modifier = modifier.fillMaxSize().clipToBounds(),
    ) {
        val viewW = constraints.maxWidth.toFloat()
        val viewH = constraints.maxHeight.toFloat()
        val viewAspect = if (viewW > 0f && viewH > 0f) viewW / viewH else 0f
        val effectiveAspect = mediaAspect.takeIf { it > 0.01f } ?: (probe?.aspectRatio ?: 0f)

        if (posterRequest != null) {
            val posterModifier = if (!transform.isIdentity && viewW > 0f && viewH > 0f && effectiveAspect > 0.01f) {
                val (cropX, cropY) = WallpaperTransform.computeCropFactors(effectiveAspect, viewAspect)
                val exact = transform.clampedForAspect(effectiveAspect, viewAspect)
                val contentW = with(density) { (viewW * cropX).toDp() }
                val contentH = with(density) { (viewH * cropY).toDp() }
                Modifier
                    .requiredSize(contentW, contentH)
                    .graphicsLayer {
                        scaleX = exact.scale
                        scaleY = exact.scale
                        translationX = exact.offsetXFraction * viewW
                        translationY = exact.offsetYFraction * viewH
                    }
            } else {
                Modifier.fillMaxSize()
            }

            AsyncImage(
                model = posterRequest,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                onSuccess = { state ->
                    if (effectiveAspect <= 0.01f) {
                        val d = state.result.drawable
                        if (d.intrinsicWidth > 0 && d.intrinsicHeight > 0) {
                            onAspectResolved(d.intrinsicWidth.toFloat() / d.intrinsicHeight.toFloat())
                        }
                    }
                },
                modifier = posterModifier,
            )
        }

        val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
        var isLifecycleResumed by remember(lifecycleOwner) {
            mutableStateOf(
                lifecycleOwner.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)
            )
        }
        androidx.compose.runtime.DisposableEffect(lifecycleOwner) {
            isLifecycleResumed =
                lifecycleOwner.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)
            val obs = androidx.lifecycle.LifecycleEventObserver { _, event ->
                when (event) {
                    androidx.lifecycle.Lifecycle.Event.ON_RESUME -> isLifecycleResumed = true
                    androidx.lifecycle.Lifecycle.Event.ON_PAUSE,
                    androidx.lifecycle.Lifecycle.Event.ON_STOP -> isLifecycleResumed = false
                    else -> Unit
                }
            }
            lifecycleOwner.lifecycle.addObserver(obs)
            onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
        }
        val playableLocalUri = remember(item, cachedLocalFile) {
            when {
                !item.startsWith("http") -> Uri.fromFile(File(item))
                cachedLocalFile != null -> Uri.fromFile(cachedLocalFile)
                else -> null
            }
        }
        if (isPageActive && playableLocalUri != null) {
            SeamlessVideoWallpaperPlayer(
                mediaUri = playableLocalUri,
                clipBounds = clipBounds,
                isPlaying = isLifecycleResumed,
                transform = transform,
                initialVideoWidth = probe?.width ?: 0,
                initialVideoHeight = probe?.height ?: 0,
                initialRotationDegrees = probe?.rotationDegrees ?: 0,
                onVideoAspectResolved = { aspect ->
                    if (aspect > 0.01f) onAspectResolved(aspect)
                },
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

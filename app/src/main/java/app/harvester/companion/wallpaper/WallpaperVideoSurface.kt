package app.harvester.companion.wallpaper

import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.view.TextureView
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer

/**
 * Hardware-accelerated TextureView surface for motion wallpapers and video trimming.
 *
 * Rebinds [exoPlayer] cleanly whenever the active wallpaper player changes (zero app restart),
 * crossfades smoothly from the cached poster to live video on first rendered frame, and
 * recomputes the aspect-preserving Matrix across orientation and layout changes.
 */
@Composable
fun WallpaperVideoSurface(
    exoPlayer: ExoPlayer,
    contentScale: ContentScale = ContentScale.Crop,
    transform: WallpaperTransform = WallpaperTransform.Identity,
    initialVideoWidth: Int = 0,
    initialVideoHeight: Int = 0,
    initialRotationDegrees: Int = 0,
    revealImmediately: Boolean = false,
    modifier: Modifier = Modifier,
    onVideoAspectResolved: ((Float) -> Unit)? = null,
    onFirstFrameRendered: (() -> Unit)? = null,
) {
    val latestPlayer by rememberUpdatedState(exoPlayer)
    val latestOnAspect by rememberUpdatedState(onVideoAspectResolved)
    val latestOnFirstFrame by rememberUpdatedState(onFirstFrameRendered)
    val latestTransform by rememberUpdatedState(transform)
    val latestContentScale by rememberUpdatedState(contentScale)

    val initRotated = (initialRotationDegrees % 180) != 0
    val initDispW = if (initRotated) initialVideoHeight else initialVideoWidth
    val initDispH = if (initRotated) initialVideoWidth else initialVideoHeight
    val initAspect = if (initDispW > 0 && initDispH > 0) initDispW.toFloat() / initDispH.toFloat() else 0f

    var videoAspect by remember(exoPlayer) { mutableFloatStateOf(initAspect) }
    var viewWidth by remember { mutableIntStateOf(0) }
    var viewHeight by remember { mutableIntStateOf(0) }
    var firstFrameReady by remember(exoPlayer, revealImmediately) { mutableStateOf(revealImmediately) }
    var textureViewRef by remember { mutableStateOf<TextureView?>(null) }

    LaunchedEffect(initAspect) {
        if (initAspect > 0.01f && videoAspect <= 0.01f) {
            videoAspect = initAspect
            latestOnAspect?.invoke(initAspect)
        }
    }

    fun applyVideoMatrix(tv: TextureView?) {
        val view = tv ?: return
        val vw = view.width.toFloat()
        val vh = view.height.toFloat()
        val vAspect = videoAspect
        if (vw <= 0f || vh <= 0f || vAspect <= 0.01f) return

        val viewAspect = vw / vh
        val baseScaleX: Float
        val baseScaleY: Float
        if (latestContentScale == ContentScale.Fit) {
            if (vAspect > viewAspect) {
                baseScaleX = 1f
                baseScaleY = viewAspect / vAspect
            } else {
                baseScaleX = vAspect / viewAspect
                baseScaleY = 1f
            }
        } else {
            if (vAspect > viewAspect) {
                baseScaleX = vAspect / viewAspect
                baseScaleY = 1f
            } else {
                baseScaleX = 1f
                baseScaleY = viewAspect / vAspect
            }
        }

        val clamped = if (latestContentScale == ContentScale.Fit) {
            WallpaperTransform.Identity
        } else {
            latestTransform.clampedForAspect(vAspect, viewAspect)
        }

        val finalScaleX = baseScaleX * clamped.scale
        val finalScaleY = baseScaleY * clamped.scale
        val matrix = Matrix().apply {
            setScale(finalScaleX, finalScaleY, vw / 2f, vh / 2f)
            if (latestContentScale != ContentScale.Fit) {
                postTranslate(clamped.offsetXFraction * vw, clamped.offsetYFraction * vh)
            }
        }
        view.setTransform(matrix)
    }

    // Bind every new ExoPlayer instance directly to the live TextureView immediately
    DisposableEffect(exoPlayer, textureViewRef) {
        val tv = textureViewRef
        val currentSize = exoPlayer.videoSize
        if (currentSize.width > 0 && currentSize.height > 0) {
            val aspect = resolveDisplayAspect(currentSize)
            if (aspect > 0.01f) {
                videoAspect = aspect
                latestOnAspect?.invoke(aspect)
            }
        }

        val listener = object : Player.Listener {
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width > 0 && videoSize.height > 0) {
                    val aspect = resolveDisplayAspect(videoSize)
                    if (aspect > 0.01f) {
                        videoAspect = aspect
                        latestOnAspect?.invoke(aspect)
                        applyVideoMatrix(textureViewRef)
                    }
                }
            }

            override fun onRenderedFirstFrame() {
                if (firstFrameReady) return
                firstFrameReady = true
                val activeTv = textureViewRef
                applyVideoMatrix(activeTv)
                if (activeTv != null && !revealImmediately) {
                    activeTv.animate().cancel()
                    activeTv.animate()
                        .alpha(1f)
                        .setDuration(220L)
                        .withEndAction { latestOnFirstFrame?.invoke() }
                        .start()
                } else {
                    activeTv?.alpha = 1f
                    latestOnFirstFrame?.invoke()
                }
            }
        }

        exoPlayer.addListener(listener)

        if (tv != null) {
            tv.animate().cancel()
            tv.alpha = if (firstFrameReady) 1f else 0f
            try {
                exoPlayer.setVideoTextureView(tv)
            } catch (_: Exception) {
            }
            applyVideoMatrix(tv)
        }

        onDispose {
            exoPlayer.removeListener(listener)
            tv?.let { view ->
                view.animate().cancel()
                try {
                    exoPlayer.clearVideoTextureView(view)
                } catch (_: Exception) {
                }
            }
        }
    }

    LaunchedEffect(transform, contentScale, videoAspect, viewWidth, viewHeight) {
        applyVideoMatrix(textureViewRef)
    }

    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            TextureView(ctx).apply {
                isOpaque = false
                alpha = if (firstFrameReady) 1f else 0f
                surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, w: Int, h: Int) {
                        viewWidth = w
                        viewHeight = h
                        try {
                            latestPlayer.setVideoTextureView(this@apply)
                        } catch (_: Exception) {
                        }
                        applyVideoMatrix(this@apply)
                    }

                    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, w: Int, h: Int) {
                        viewWidth = w
                        viewHeight = h
                        applyVideoMatrix(this@apply)
                    }

                    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                        try {
                            latestPlayer.clearVideoTextureView(this@apply)
                        } catch (_: Exception) {
                        }
                        return true
                    }

                    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit
                }
                addOnLayoutChangeListener(
                    View.OnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
                        val nw = right - left
                        val nh = bottom - top
                        val ow = oldRight - oldLeft
                        val oh = oldBottom - oldTop
                        if (nw != ow || nh != oh) {
                            viewWidth = nw
                            viewHeight = nh
                            applyVideoMatrix(this)
                        }
                    }
                )
                textureViewRef = this
            }
        },
        update = { tv ->
            if (textureViewRef !== tv) {
                textureViewRef = tv
            }
            if (tv.width > 0 && tv.height > 0) {
                if (tv.width != viewWidth || tv.height != viewHeight) {
                    viewWidth = tv.width
                    viewHeight = tv.height
                }
                applyVideoMatrix(tv)
            }
        },
    )
}

private fun resolveDisplayAspect(videoSize: VideoSize): Float {
    if (videoSize.width <= 0 || videoSize.height <= 0) return 0f
    val pixelRatio = if (videoSize.pixelWidthHeightRatio > 0f) videoSize.pixelWidthHeightRatio else 1f
    val rotated = (videoSize.unappliedRotationDegrees % 180) != 0
    return if (rotated) {
        videoSize.height.toFloat() / (videoSize.width.toFloat() * pixelRatio)
    } else {
        (videoSize.width.toFloat() * pixelRatio) / videoSize.height.toFloat()
    }
}

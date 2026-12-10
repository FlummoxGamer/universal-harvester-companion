package app.harvester.companion.settings.appearance

import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import app.harvester.companion.UHLog
import app.harvester.companion.theme.UHTheme
import app.harvester.companion.wallpaper.WallpaperLoopMode
import app.harvester.companion.wallpaper.WallpaperMediaProcessor
import app.harvester.companion.wallpaper.WallpaperPlaybackController
import app.harvester.companion.wallpaper.WallpaperVideoSurface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.min

class TrimVideoActivity : AppCompatActivity() {

    private companion object {
        const val MAX_CLIP_DURATION_SEC = 30f
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
        )

        val uriString = intent.getStringExtra("videoUri")
        if (uriString == null) {
            finish()
            return
        }
        val videoUri = Uri.parse(uriString)
        val meta = readVideoMeta(this, videoUri)
        val durationSec = meta.durationSec

        setContent {
            UHTheme(
                lightStatusBarOverride = false,
                lightNavigationBarOverride = false,
            ) {
                val context = LocalContext.current
                val scope = rememberCoroutineScope()
                val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE

                // Always keep the fine trim bar at most 30 seconds wide so handles never squeeze on long videos.
                val isLongVideo = durationSec > MAX_CLIP_DURATION_SEC + 0.05f
                val windowSpanSec = min(durationSec, MAX_CLIP_DURATION_SEC)
                val maxWindowStartSec = (durationSec - windowSpanSec).coerceAtLeast(0f)

                var windowStartSec by remember { mutableFloatStateOf(0f) }
                var localRange by remember { mutableStateOf(0f..min(windowSpanSec, 15f)) }

                val absStartSec = (windowStartSec + localRange.start).coerceIn(0f, durationSec)
                val absEndSec = (windowStartSec + localRange.endInclusive).coerceIn(
                    min(durationSec, absStartSec + 1f),
                    durationSec,
                )

                val mainHandler = remember { Handler(Looper.getMainLooper()) }
                var frames by remember { mutableStateOf<List<Bitmap>>(emptyList()) }
                var isPlaying by remember { mutableStateOf(true) }
                var selectedLoopMode by remember { mutableStateOf(WallpaperLoopMode.STANDARD) }
                var currentPlayheadSec by remember { mutableFloatStateOf(0f) }
                var isProcessing by remember { mutableStateOf(false) }
                var processingLabel by remember { mutableStateOf("Cutting lossless clip…") }
                var progressFraction by remember { mutableFloatStateOf(0f) }
                var activeTrimJob by remember { mutableStateOf<Job?>(null) }
                var activeCancelToken by remember { mutableStateOf<WallpaperMediaProcessor.TrimCancellationToken?>(null) }
                val animatedProgress by animateFloatAsState(targetValue = progressFraction, label = "trim_progress")

                val exoPlayer = remember(videoUri) {
                    WallpaperPlaybackController.createWallpaperExoPlayer(
                        context = context,
                        scalingMode = C.VIDEO_SCALING_MODE_SCALE_TO_FIT,
                    ).apply {
                        addListener(object : Player.Listener {
                            override fun onPlayerError(error: PlaybackException) {
                                UHLog.e("video", "Trim preview error: ${error.message}")
                                Toast.makeText(
                                    context,
                                    "Could not preview this video format",
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                        })
                        setMediaItem(MediaItem.fromUri(videoUri))
                        prepare()
                        play()
                    }
                }

                LaunchedEffect(exoPlayer, absStartSec, absEndSec, isPlaying, isProcessing) {
                    if (isProcessing) return@LaunchedEffect
                    while (isActive) {
                        val posSec = exoPlayer.currentPosition / 1000f
                        currentPlayheadSec = posSec
                        if (isPlaying && (posSec >= absEndSec || posSec < absStartSec - 0.5f)) {
                            exoPlayer.seekTo((absStartSec * 1000f).toLong())
                        }
                        delay(50)
                    }
                }

                DisposableEffect(exoPlayer) {
                    onDispose {
                        activeCancelToken?.cancel()
                        activeTrimJob?.cancel()
                        exoPlayer.stop()
                        exoPlayer.release()
                    }
                }

                LaunchedEffect(videoUri, windowStartSec, windowSpanSec, isProcessing) {
                    if (isProcessing) return@LaunchedEffect
                    if (frames.isNotEmpty()) {
                        delay(180)
                    }
                    frames = withContext(Dispatchers.IO) {
                        extractTrimWindowFrames(this@TrimVideoActivity, videoUri, windowStartSec, windowSpanSec)
                    }
                }

                fun cancelActiveTrim() {
                    activeCancelToken?.cancel()
                    activeTrimJob?.cancel()
                    activeCancelToken = null
                    activeTrimJob = null
                    isProcessing = false
                    progressFraction = 0f
                    if (isPlaying) exoPlayer.play()
                }

                fun processAndOpenPreview(useFullShortVideo: Boolean) {
                    if (isProcessing) return
                    val allowFullVerbatim = selectedLoopMode == WallpaperLoopMode.STANDARD &&
                        !isLongVideo && (
                            useFullShortVideo ||
                                (absStartSec <= 0.15f && (durationSec - absEndSec) <= 0.25f)
                            )

                    val startSec = when {
                        allowFullVerbatim -> null
                        useFullShortVideo && !isLongVideo -> 0f
                        else -> absStartSec.coerceAtLeast(0f)
                    }
                    val clipDuration = when {
                        allowFullVerbatim -> null
                        useFullShortVideo && !isLongVideo -> durationSec.coerceIn(1f, MAX_CLIP_DURATION_SEC)
                        else -> (absEndSec - absStartSec).coerceIn(1f, MAX_CLIP_DURATION_SEC)
                    }

                    processingLabel = when {
                        allowFullVerbatim -> "Saving untouched original…"
                        selectedLoopMode == WallpaperLoopMode.SEAMLESS_FADE -> "Baking seamless loop…"
                        selectedLoopMode == WallpaperLoopMode.BOOMERANG -> "Baking boomerang loop…"
                        else -> "Cutting lossless ${"%.1f".format(Locale.US, clipDuration ?: 0f)}s clip…"
                    }
                    isProcessing = true
                    progressFraction = 0.08f
                    exoPlayer.pause()

                    val cancelToken = WallpaperMediaProcessor.TrimCancellationToken()
                    activeCancelToken = cancelToken

                    activeTrimJob = launchTrimVideoSave(
                        context = this@TrimVideoActivity,
                        scope = scope,
                        mainHandler = mainHandler,
                        videoUri = videoUri,
                        startSec = startSec,
                        clipDuration = clipDuration,
                        loopMode = selectedLoopMode,
                        cancelToken = cancelToken,
                        onProgress = { pct -> progressFraction = pct },
                        onStageChanged = { stage -> processingLabel = stage },
                        onComplete = { finalPath, errorMessage ->
                            activeCancelToken = null
                            activeTrimJob = null
                            isProcessing = false
                            if (cancelToken.isCancelled) {
                                if (isPlaying) exoPlayer.play()
                                return@launchTrimVideoSave
                            }
                            if (finalPath != null) {
                                startActivity(
                                    Intent(this@TrimVideoActivity, WallpaperPreviewActivity::class.java).apply {
                                        putExtra("imagePath", finalPath)
                                        putExtra("isCustom", true)
                                        putExtra("isVideo", true)
                                    },
                                )
                                finish()
                            } else {
                                if (isPlaying) exoPlayer.play()
                                if (errorMessage != null) {
                                    Toast.makeText(this@TrimVideoActivity, errorMessage, Toast.LENGTH_SHORT).show()
                                }
                            }
                        },
                    )
                }

                val onTogglePlay = {
                    isPlaying = !isPlaying
                    if (isPlaying) exoPlayer.play() else exoPlayer.pause()
                }
                val onWindowStartChange: (Float) -> Unit = { newStart ->
                    windowStartSec = newStart.coerceIn(0f, maxWindowStartSec)
                    exoPlayer.seekTo(((windowStartSec + localRange.start) * 1000f).toLong())
                }
                val onLocalRangeChange: (ClosedFloatingPointRange<Float>) -> Unit = { updated ->
                    localRange = updated
                    exoPlayer.seekTo(((windowStartSec + updated.start) * 1000f).toLong())
                }
                val onPresetDuration: (Float) -> Unit = { sec ->
                    val targetLen = min(windowSpanSec, sec)
                    val end = min(windowSpanSec, localRange.start + targetLen)
                    val start = (end - targetLen).coerceAtLeast(0f)
                    localRange = start..end
                    exoPlayer.seekTo(((windowStartSec + start) * 1000f).toLong())
                }
                val srcMetaLabel = if (meta.width > 0) "${meta.width}x${meta.height}" else "Video"
                val selectedDurationSec = (absEndSec - absStartSec).coerceAtLeast(1f)

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0xFF0A0A0E)),
                ) {
                    if (isLandscape) {
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .statusBarsPadding()
                                .navigationBarsPadding()
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .weight(1.3f)
                                    .fillMaxHeight()
                                    .clip(RoundedCornerShape(20.dp))
                                    .background(Color.Black)
                                    .clickable(onClick = onTogglePlay),
                            ) {
                                WallpaperVideoSurface(
                                    exoPlayer = exoPlayer,
                                    contentScale = ContentScale.Fit,
                                    initialVideoWidth = meta.width,
                                    initialVideoHeight = meta.height,
                                    initialRotationDegrees = meta.rotationDegrees,
                                    modifier = Modifier.fillMaxSize(),
                                )
                                PlayPauseBadge(isPlaying = isPlaying, modifier = Modifier.align(Alignment.Center))
                                TrimTopBarControls(
                                    onClose = { finish() },
                                    selectedDurationSec = selectedDurationSec,
                                    srcMeta = srcMetaLabel,
                                    onTrimAndUse = { processAndOpenPreview(useFullShortVideo = false) },
                                    isProcessing = isProcessing,
                                    modifier = Modifier
                                        .align(Alignment.TopCenter)
                                        .fillMaxWidth()
                                        .padding(10.dp),
                                )
                            }

                            TrimControlsPanel(
                                localRange = localRange,
                                windowStartSec = windowStartSec,
                                windowSpanSec = windowSpanSec,
                                totalDurationSec = durationSec,
                                maxWindowStartSec = maxWindowStartSec,
                                isLongVideo = isLongVideo,
                                currentPlayheadSec = currentPlayheadSec,
                                frames = frames,
                                isPlaying = isPlaying,
                                selectedLoopMode = selectedLoopMode,
                                onLoopModeChange = { selectedLoopMode = it },
                                onTogglePlay = onTogglePlay,
                                onWindowStartChange = onWindowStartChange,
                                onLocalRangeChange = onLocalRangeChange,
                                onPresetDuration = onPresetDuration,
                                onUseFullVideo = { processAndOpenPreview(useFullShortVideo = true) },
                                isProcessing = isProcessing,
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight(),
                            )
                        }
                    } else {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .statusBarsPadding()
                                .navigationBarsPadding(),
                        ) {
                            TrimTopBarControls(
                                onClose = { finish() },
                                selectedDurationSec = selectedDurationSec,
                                srcMeta = srcMetaLabel,
                                onTrimAndUse = { processAndOpenPreview(useFullShortVideo = false) },
                                isProcessing = isProcessing,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                            )

                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp)
                                    .clip(RoundedCornerShape(22.dp))
                                    .background(Color.Black)
                                    .clickable(onClick = onTogglePlay),
                            ) {
                                WallpaperVideoSurface(
                                    exoPlayer = exoPlayer,
                                    contentScale = ContentScale.Fit,
                                    initialVideoWidth = meta.width,
                                    initialVideoHeight = meta.height,
                                    initialRotationDegrees = meta.rotationDegrees,
                                    modifier = Modifier.fillMaxSize(),
                                )
                                PlayPauseBadge(isPlaying = isPlaying, modifier = Modifier.align(Alignment.Center))
                            }

                            Spacer(modifier = Modifier.height(10.dp))

                            TrimControlsPanel(
                                localRange = localRange,
                                windowStartSec = windowStartSec,
                                windowSpanSec = windowSpanSec,
                                totalDurationSec = durationSec,
                                maxWindowStartSec = maxWindowStartSec,
                                isLongVideo = isLongVideo,
                                currentPlayheadSec = currentPlayheadSec,
                                frames = frames,
                                isPlaying = isPlaying,
                                selectedLoopMode = selectedLoopMode,
                                onLoopModeChange = { selectedLoopMode = it },
                                onTogglePlay = onTogglePlay,
                                onWindowStartChange = onWindowStartChange,
                                onLocalRangeChange = onLocalRangeChange,
                                onPresetDuration = onPresetDuration,
                                onUseFullVideo = { processAndOpenPreview(useFullShortVideo = true) },
                                isProcessing = isProcessing,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 8.dp),
                            )
                        }
                    }

                    if (isProcessing) {
                        TrimProcessingOverlay(
                            isLandscape = isLandscape,
                            animatedProgress = animatedProgress,
                            processingLabel = processingLabel,
                            onCancel = { cancelActiveTrim() },
                        )
                    }
                }
            }
        }
    }
}

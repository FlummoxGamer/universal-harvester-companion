package app.harvester.companion.settings.appearance

import android.content.res.Configuration
import android.graphics.Color as AndroidColor
import android.os.Bundle
import android.widget.Toast
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.graphics.ColorUtils
import app.harvester.companion.ShortcutStore
import app.harvester.companion.WallpaperStore
import app.harvester.companion.theme.UHTheme
import app.harvester.companion.wallpaper.WallpaperMediaCache
import app.harvester.companion.wallpaper.WallpaperTransform

class WallpaperPreviewActivity : AppCompatActivity() {

    @OptIn(ExperimentalFoundationApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT),
        )

        val initialPath = intent.getStringExtra("imagePath")
        val initialUrl = intent.getStringExtra("imageUrl")
        val catalogUrls = intent.getStringArrayListExtra("catalogUrls")
        val isCustom = intent.getBooleanExtra("isCustom", true)
        val forceVideo = intent.getBooleanExtra("isVideo", false)

        val uris = buildList {
            if (isCustom) {
                val recents = WallpaperStore.getRecent(this@WallpaperPreviewActivity).toMutableList()
                if (initialPath != null) {
                    recents.remove(initialPath)
                    recents.add(0, initialPath)
                }
                addAll(recents)
            } else if (!catalogUrls.isNullOrEmpty()) {
                addAll(catalogUrls)
            } else {
                add(initialUrl ?: "default")
            }
            if (isEmpty()) add("default")
        }

        val initialKey = if (isCustom) initialPath else initialUrl
        val initialIndex = uris.indexOf(initialKey).coerceAtLeast(0)

        setContent {
            UHTheme(
                lightStatusBarOverride = false,
                lightNavigationBarOverride = false,
            ) {
                val context = LocalContext.current
                val scope = rememberCoroutineScope()
                val configuration = LocalConfiguration.current
                val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
                val shortcuts = remember { ShortcutStore.list(context).take(8) }
                val storedState by WallpaperStore.wallpaperFlow(context).collectAsState()
                val activeDownloads by WallpaperMediaCache.downloadProgress.collectAsState()

                val pagerState = rememberPagerState(initialPage = initialIndex) { uris.size }
                val previewDominantColors = remember { mutableStateMapOf<Int, Int>() }
                val pageTransforms = remember { mutableStateMapOf<Int, WallpaperTransform>() }
                val pageMediaAspects = remember { mutableStateMapOf<Int, Float>() }
                val pageImageLoading = remember { mutableStateMapOf<Int, Boolean>() }
                var viewportSize by remember { mutableStateOf(IntSize.Zero) }

                // Seed transform & dim slider if previewing the currently active wallpaper
                val initialIsCurrent = remember(initialKey, storedState.path, storedState.sourceUrl) {
                    initialKey != null && (
                        initialKey == storedState.path ||
                            WallpaperStore.isRemoteUrlActive(context, initialKey, storedState)
                        )
                }
                LaunchedEffect(initialIsCurrent, isLandscape) {
                    if (initialIsCurrent && pageTransforms[initialIndex] == null) {
                        val saved = if (isLandscape) storedState.landscapeTransform else storedState.portraitTransform
                        pageTransforms[initialIndex] = saved
                    }
                }

                var dimAlpha by remember {
                    mutableFloatStateOf(if (initialIsCurrent) storedState.dimAlpha else 0f)
                }
                var showHomeOverlay by remember { mutableStateOf(true) }
                var isGesturing by remember { mutableStateOf(false) }
                // 0 = idle, 1 = Setting up..., 2 = Downloading...
                var isApplying by remember { mutableIntStateOf(0) }

                val currentPage = pagerState.currentPage.coerceIn(0, (uris.size - 1).coerceAtLeast(0))
                val currentItem = uris[currentPage]
                val currentIsVideo = WallpaperStore.isVideoFileOrUrl(currentItem) ||
                    (forceVideo && !isCustom) ||
                    (forceVideo && currentPage == initialIndex)
                val currentTransform = pageTransforms[currentPage] ?: WallpaperTransform.Identity
                val currentMediaAspect = pageMediaAspects[currentPage] ?: 0f
                val viewAspect = if (viewportSize.width > 0 && viewportSize.height > 0) {
                    viewportSize.width.toFloat() / viewportSize.height.toFloat()
                } else 0f
                val (maxFracX, maxFracY) = WallpaperTransform.computeMaxPanFractions(
                    scale = currentTransform.scale,
                    mediaAspect = currentMediaAspect,
                    viewportAspect = viewAspect,
                )

                val overlayAlpha by animateFloatAsState(
                    targetValue = if (showHomeOverlay && !isGesturing) 1f else 0f,
                    animationSpec = tween(durationMillis = 200),
                    label = "home_overlay_alpha",
                )

                // Keep Dim + Pan/Pinch dock stacked cleanly ABOVE the bottom mock Address Bar
                val dockBottomPadding by animateDpAsState(
                    targetValue = if (showHomeOverlay) 72.dp else 14.dp,
                    animationSpec = tween(durationMillis = 200),
                    label = "dock_bottom_clearance",
                )

                // Live download status for compact floating pill
                val currentUrlHash = remember(currentItem) {
                    if (currentItem.startsWith("http")) WallpaperMediaCache.urlHash(currentItem) else null
                }
                val videoDownloadProgress = currentUrlHash?.let { activeDownloads[it] }
                val isCurrentImageDownloading = !currentIsVideo &&
                    currentItem.startsWith("http") &&
                    (pageImageLoading[currentPage] == true)
                val showDownloadPill = !isGesturing && isApplying == 0 &&
                    (videoDownloadProgress != null || isCurrentImageDownloading)

                fun nudgeTransform(dxFrac: Float, dyFrac: Float) {
                    val base = pageTransforms[currentPage] ?: WallpaperTransform.Identity
                    val updated = base.copy(
                        offsetXFraction = (base.offsetXFraction + dxFrac).coerceIn(-maxFracX, maxFracX),
                        offsetYFraction = (base.offsetYFraction + dyFrac).coerceIn(-maxFracY, maxFracY),
                    ).clampedForAspect(currentMediaAspect, viewAspect)
                    pageTransforms[currentPage] = updated
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background)
                        .onSizeChanged { viewportSize = it },
                ) {
                    HorizontalPager(
                        state = pagerState,
                        modifier = Modifier.fillMaxSize(),
                    ) { page ->
                        val item = uris[page]
                        val isVideo = WallpaperStore.isVideoFileOrUrl(item) ||
                            (forceVideo && !isCustom) ||
                            (forceVideo && page == initialIndex)
                        val isPageActive = page == pagerState.currentPage
                        val dominantArgb = previewDominantColors[page] ?: AndroidColor.DKGRAY
                        val effectiveColor = if (dimAlpha > 0.01f) {
                            ColorUtils.blendARGB(dominantArgb, AndroidColor.BLACK, dimAlpha)
                        } else dominantArgb
                        val titleColorInt = if (ColorUtils.calculateLuminance(effectiveColor) > 0.5) {
                            AndroidColor.BLACK
                        } else {
                            AndroidColor.WHITE
                        }

                        WallpaperPreviewPage(
                            item = item,
                            isVideo = isVideo,
                            isPageActive = isPageActive,
                            isLandscape = isLandscape,
                            dimAlpha = dimAlpha,
                            overlayAlpha = overlayAlpha,
                            shortcuts = shortcuts,
                            titleColorInt = titleColorInt,
                            transform = pageTransforms[page] ?: WallpaperTransform.Identity,
                            mediaAspect = pageMediaAspects[page] ?: 0f,
                            onMediaAspectResolved = { aspect ->
                                if (aspect > 0.01f) pageMediaAspects[page] = aspect
                            },
                            onImageLoadingChanged = { loading ->
                                pageImageLoading[page] = loading
                            },
                            onTransformChange = { updated -> pageTransforms[page] = updated },
                            onInteractionChanged = { active -> isGesturing = active },
                            onDetectedDominantColor = { dom -> previewDominantColors[page] = dom },
                        )
                    }

                    PreviewTopControlsBar(
                        showHomeOverlay = showHomeOverlay,
                        isApplying = isApplying,
                        showDownloadPill = showDownloadPill,
                        videoDownloadProgress = videoDownloadProgress,
                        onCloseClick = { finish() },
                        onToggleOverlayClick = { showHomeOverlay = !showHomeOverlay },
                        onApplyClick = {
                            if (currentPage !in uris.indices) return@PreviewTopControlsBar
                            val selectedUri = uris[currentPage]
                            WallpaperPreviewApplyHelper.startApply(
                                context = context,
                                scope = scope,
                                selectedUri = selectedUri,
                                isVideo = currentIsVideo,
                                isLandscape = isLandscape,
                                storedPath = storedState.path,
                                rawTransform = pageTransforms[currentPage] ?: WallpaperTransform.Identity,
                                mediaAspect = currentMediaAspect,
                                viewAspect = viewAspect,
                                dimAlpha = dimAlpha,
                                onStageChanged = { stage ->
                                    if (isApplying != 0 || stage != 0) isApplying = stage
                                },
                                onError = { message ->
                                    isApplying = 0
                                    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                                },
                                onCompleted = {
                                    isApplying = 0
                                    finish()
                                },
                            )
                        },
                    )

                    if (currentItem != "default") {
                        PreviewFramingAndDimDock(
                            isGesturing = isGesturing,
                            maxFracX = maxFracX,
                            maxFracY = maxFracY,
                            currentTransform = currentTransform,
                            dimAlpha = dimAlpha,
                            dockBottomPadding = dockBottomPadding,
                            onNudge = ::nudgeTransform,
                            onResetTransform = { pageTransforms[currentPage] = WallpaperTransform.Identity },
                            onDimAlphaChange = { dimAlpha = it },
                            modifier = Modifier.align(Alignment.BottomCenter),
                        )
                    }
                }
            }
        }
    }
}

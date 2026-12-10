package app.harvester.companion.home

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.Paint
import android.graphics.RectF
import android.media.MediaMetadataRetriever
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.fragment.app.viewModels
import androidx.navigation.NavController
import androidx.navigation.fragment.findNavController
import app.harvester.companion.R
import app.harvester.companion.ThemePrefs
import app.harvester.companion.UHApp
import app.harvester.companion.WallpaperStore
import app.harvester.companion.browser.BrowserViewModel
import app.harvester.companion.browser.tabs.HomeTabLauncher
import app.harvester.companion.browser.tabs.PrivateSessionNotificationManager
import app.harvester.companion.browser.tabs.TabPreviewCache
import app.harvester.companion.search.PrivateSearchHistoryStore
import app.harvester.companion.theme.UHTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import mozilla.components.browser.state.selector.selectedTab

class HomeFragment : Fragment() {
    private val browserViewModel: BrowserViewModel by activityViewModels()
    private val homeViewModel: HomeViewModel by viewModels()

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View = ComposeView(requireContext()).apply {
        setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        setBackgroundColor(ThemePrefs.resolveBackgroundColorInt(requireContext()))
        setContent {
            val app = requireActivity().application as UHApp
            val isCoreReady by app.coreReadyFlow.collectAsState()
            val browserState = if (isCoreReady) {
                app.components.store.stateFlow.collectAsState().value
            } else {
                null
            }
            val selectedTab = browserState?.selectedTab
            val isPrivateHome = selectedTab?.content?.private == true
            val privateTabCount = remember(browserState?.tabs) {
                browserState?.tabs?.count { it.content.private } ?: 0
            }
            val tempPrivateQueries by PrivateSearchHistoryStore.queriesFlow.collectAsState()

            val wallpaperState by homeViewModel.wallpaperState.collectAsState()
            val isEditing by browserViewModel.isEditing.collectAsState()
            val shortcuts by homeViewModel.shortcuts.collectAsState()
            val recentVisits by homeViewModel.recentVisits.collectAsState()

            val lightStatusOverride = when {
                isEditing -> null
                isPrivateHome -> false
                else -> wallpaperState.isTopDark?.let { !it }
            }
            val lightNavOverride = when {
                isEditing -> null
                isPrivateHome -> false
                else -> wallpaperState.isBottomDark?.let { !it }
            }

            // Track whether HomeFragment is the active top destination so motion video pauses off Home
            var isHomeDestination by remember { mutableStateOf(true) }
            DisposableEffect(this@HomeFragment) {
                val navController = try {
                    findNavController()
                } catch (_: Exception) {
                    null
                }
                val listener = NavController.OnDestinationChangedListener { _, destination, _ ->
                    isHomeDestination = destination.id == R.id.homeFragment
                }
                navController?.let {
                    isHomeDestination = it.currentDestination?.id == R.id.homeFragment
                    it.addOnDestinationChangedListener(listener)
                }
                onDispose {
                    navController?.removeOnDestinationChangedListener(listener)
                }
            }

            LaunchedEffect(isHomeDestination, browserState?.tabs?.size, selectedTab?.content?.url) {
                if (isHomeDestination) {
                    homeViewModel.refresh()
                }
            }

            // Capture an authentic live Home screen snapshot whenever wallpaper or shortcuts change
            val hostView = LocalView.current
            LaunchedEffect(
                isCoreReady,
                isHomeDestination,
                isPrivateHome,
                isEditing,
                wallpaperState.path,
                wallpaperState.isVideo,
                wallpaperState.dimAlpha,
                wallpaperState.textColor,
                shortcuts
            ) {
                if (isCoreReady && isHomeDestination && !isPrivateHome && !isEditing) {
                    delay(550L)
                    captureRealHomeSnapshot(hostView, wallpaperState)
                }
            }

            UHTheme(
                lightStatusBarOverride = lightStatusOverride,
                lightNavigationBarOverride = lightNavOverride,
                applySystemBars = isHomeDestination,
            ) {
                if (isPrivateHome) {
                    PrivateHomeScreen(
                        privateTabCount = privateTabCount,
                        hasTempSearches = tempPrivateQueries.isNotEmpty(),
                        onClearPrivateSession = {
                            if (isCoreReady) {
                                PrivateSessionNotificationManager.closeAllPrivateTabs(requireContext(), app.components)
                                Toast.makeText(requireContext(), "Private session cleared", Toast.LENGTH_SHORT).show()
                            }
                        }
                    )
                } else {
                    HomeScreen(
                        shortcuts = shortcuts,
                        recentVisits = recentVisits,
                        wallpaperState = wallpaperState,
                        isWallpaperPlaybackActive = isHomeDestination && !isEditing,
                        onShortcutOpen = { url ->
                            HomeTabLauncher.openUrlFromHome(
                                context = requireContext(),
                                navController = findNavController(),
                                viewModel = browserViewModel,
                                url = url,
                                isPrivate = isPrivateHome,
                            )
                        },
                        onContinueItemOpen = { item ->
                            HomeTabLauncher.openContinueItemFromHome(
                                context = requireContext(),
                                navController = findNavController(),
                                viewModel = browserViewModel,
                                url = item.url,
                                existingTabId = item.openTabId,
                                isPrivate = isPrivateHome,
                            )
                        },
                        onContinueItemPin = { item ->
                            val added = homeViewModel.pinContinueItemToShortcuts(item)
                            Toast.makeText(
                                requireContext(),
                                if (added) "Pinned ${item.siteName} to Shortcuts" else "Already pinned to Shortcuts",
                                Toast.LENGTH_SHORT,
                            ).show()
                        },
                        onContinueItemOpenInNewTab = { item ->
                            HomeTabLauncher.openUrlFromHome(
                                context = requireContext(),
                                navController = findNavController(),
                                viewModel = browserViewModel,
                                url = item.url,
                                isPrivate = isPrivateHome,
                            )
                        },
                        onContinueItemDismiss = { item ->
                            homeViewModel.dismissContinueItem(item)
                        },
                        onMoveShortcut = { from, to -> homeViewModel.moveShortcut(from, to) },
                        onAddShortcut = { homeViewModel.addShortcut(it) },
                        onRemoveShortcut = { homeViewModel.removeShortcut(it) },
                        onUpdateShortcut = { old, new -> homeViewModel.updateShortcut(old, new) }
                    )
                }
            }
        }
    }

    private var cachedVideoFramePath: String? = null
    private var cachedVideoFrameBitmap: Bitmap? = null

    private suspend fun captureRealHomeSnapshot(view: View, wallpaperState: WallpaperStore.WallpaperState) {
        val w = view.width
        val h = view.height
        if (w <= 0 || h <= 0 || !view.isLaidOut) return
        try {
            val scale = (540f / w.toFloat()).coerceAtMost(1f)
            val targetW = (w * scale).toInt().coerceAtLeast(1)
            val targetH = (h * scale).toInt().coerceAtLeast(1)

            // For live video wallpapers (TextureView), extract a crisp scaled frame off the main thread
            // so we NEVER stall ExoPlayer playback and NEVER capture a black video background.
            val videoBackdrop: Bitmap? = if (wallpaperState.isVideo && !wallpaperState.path.isNullOrBlank()) {
                getOrExtractVideoFrame(
                    path = wallpaperState.path,
                    startMs = wallpaperState.clipBounds?.startMs ?: 0L,
                    targetW = targetW,
                    targetH = targetH
                )
            } else null

            val bmp = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)

            if (videoBackdrop != null && !videoBackdrop.isRecycled) {
                drawCenterCrop(canvas, videoBackdrop, targetW.toFloat(), targetH.toFloat())
                if (wallpaperState.dimAlpha > 0.01f) {
                    val dimPaint = Paint().apply {
                        color = AndroidColor.argb((wallpaperState.dimAlpha.coerceIn(0f, 0.85f) * 255f).toInt(), 0, 0, 0)
                    }
                    canvas.drawRect(0f, 0f, targetW.toFloat(), targetH.toFloat(), dimPaint)
                }
            }

            canvas.save()
            canvas.scale(scale, scale)
            view.draw(canvas)
            canvas.restore()

            TabPreviewCache.putHomeSnapshot(bmp)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
        }
    }

    private suspend fun getOrExtractVideoFrame(
        path: String,
        startMs: Long,
        targetW: Int,
        targetH: Int
    ): Bitmap? {
        val existing = cachedVideoFrameBitmap
        if (cachedVideoFramePath == path && existing != null && !existing.isRecycled) {
            return existing
        }
        return withContext(Dispatchers.IO) {
            val retriever = MediaMetadataRetriever()
            try {
                if (path.startsWith("content://")) {
                    val ctx = context ?: return@withContext null
                    retriever.setDataSource(ctx, android.net.Uri.parse(path))
                } else {
                    retriever.setDataSource(path)
                }
                val timeUs = (startMs.coerceAtLeast(0L)) * 1000L
                val frame = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O_MR1) {
                    retriever.getScaledFrameAtTime(
                        timeUs,
                        MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                        targetW,
                        targetH
                    )
                } else {
                    retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                }
                if (frame != null) {
                    cachedVideoFramePath = path
                    cachedVideoFrameBitmap = frame
                }
                frame
            } catch (_: Exception) {
                null
            } finally {
                try { retriever.release() } catch (_: Exception) {}
            }
        }
    }

    private fun drawCenterCrop(canvas: Canvas, src: Bitmap, dstW: Float, dstH: Float) {
        val srcW = src.width.toFloat().coerceAtLeast(1f)
        val srcH = src.height.toFloat().coerceAtLeast(1f)
        val scale = maxOf(dstW / srcW, dstH / srcH)
        val scaledW = srcW * scale
        val scaledH = srcH * scale
        val left = (dstW - scaledW) / 2f
        val top = (dstH - scaledH) / 2f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(src, null, RectF(left, top, left + scaledW, top + scaledH), paint)
    }

    override fun onResume() {
        super.onResume()
        homeViewModel.refresh()
    }
}

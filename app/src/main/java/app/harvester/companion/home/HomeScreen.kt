package app.harvester.companion.home

import android.content.Intent
import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.graphics.ColorUtils
import app.harvester.companion.SettingsPrefs
import app.harvester.companion.Shortcut
import app.harvester.companion.WallpaperStore
import app.harvester.companion.privacy.HomeProtectionStatsBar
import app.harvester.companion.privacy.UhShieldEngine
import app.harvester.companion.settings.privacy.PrivacyGuardActivity
import app.harvester.companion.utils.reorderable.rememberReorderableLazyGridState

@Composable
fun HomeScreen(
    shortcuts: List<Shortcut>,
    recentVisits: List<RecentVisitItem> = emptyList(),
    wallpaperState: WallpaperStore.WallpaperState,
    isWallpaperPlaybackActive: Boolean = true,
    onShortcutOpen: (String) -> Unit,
    onContinueItemOpen: ((RecentVisitItem) -> Unit)? = null,
    onContinueItemPin: ((RecentVisitItem) -> Unit)? = null,
    onContinueItemOpenInNewTab: ((RecentVisitItem) -> Unit)? = null,
    onContinueItemDismiss: ((RecentVisitItem) -> Unit)? = null,
    onMoveShortcut: (Int, Int) -> Unit,
    onAddShortcut: (Shortcut) -> Unit,
    onRemoveShortcut: (Shortcut) -> Unit,
    onUpdateShortcut: (Shortcut, Shortcut) -> Unit,
) {
    var isAdding by remember { mutableStateOf(false) }
    var shortcutToEdit by remember { mutableStateOf<Shortcut?>(null) }
    var popupForShortcut by remember { mutableStateOf<Shortcut?>(null) }

    if (isAdding || shortcutToEdit != null) {
        ShortcutDialog(
            existing = shortcutToEdit,
            onDismiss = { isAdding = false; shortcutToEdit = null },
            onSave = { updated ->
                val editing = shortcutToEdit
                if (editing != null) {
                    onUpdateShortcut(editing, updated)
                } else {
                    onAddShortcut(updated)
                }
                isAdding = false
                shortcutToEdit = null
            },
        )
    }

    val wallpaperPath = wallpaperState.path
    val textColorInt = wallpaperState.textColor
    val hasWallpaper = !wallpaperPath.isNullOrBlank() && wallpaperPath != "default"
    val textColor = if (textColorInt == 0 || !hasWallpaper) {
        MaterialTheme.colorScheme.onBackground
    } else {
        Color(textColorInt)
    }
    val luminance = ColorUtils.calculateLuminance(textColor.toArgb())
    val shadowColor = if (luminance > 0.5) Color.Black.copy(alpha = 0.72f) else Color.White.copy(alpha = 0.72f)

    val context = LocalContext.current
    val showHomeStats by SettingsPrefs.homeStatsEnabledFlow(context).collectAsState()
    val showContinueReading by SettingsPrefs.homeContinueReadingEnabledFlow(context).collectAsState()
    val isAddressBarBottom by SettingsPrefs.addressBarBottomFlow(context).collectAsState()
    val shieldState by UhShieldEngine.state.collectAsState()

    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE

    val gridState = rememberLazyGridState()
    val reorderableState = rememberReorderableLazyGridState(gridState) { from, to ->
        onMoveShortcut(from.index, to.index)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(if (!hasWallpaper) MaterialTheme.colorScheme.background else Color.Transparent),
    ) {
        WallpaperBackground(
            path = wallpaperState.path,
            isVideo = wallpaperState.isVideo,
            dimAlpha = wallpaperState.dimAlpha,
            portraitTransform = wallpaperState.portraitTransform,
            landscapeTransform = wallpaperState.landscapeTransform,
            clipBounds = wallpaperState.clipBounds,
            isPlaybackActive = isWallpaperPlaybackActive,
        )

        if (isLandscape) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .displayCutoutPadding()
                    .padding(
                        start = 24.dp,
                        end = 24.dp,
                        top = if (!isAddressBarBottom) 56.dp else 22.dp,
                        bottom = if (isAddressBarBottom) 60.dp else 14.dp,
                    ),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(22.dp),
            ) {
                Box(
                    modifier = Modifier
                        .weight(0.32f)
                        .padding(top = 4.dp),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    if (showHomeStats) {
                        HomeProtectionStatsBar(
                            stats = shieldState.lifetimeStats,
                            textColor = textColor,
                            hasWallpaper = hasWallpaper,
                            compact = true,
                            onClick = {
                                context.startActivity(Intent(context, PrivacyGuardActivity::class.java))
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    } else {
                        UhWordmarkLockup(
                            textColor = textColor,
                            shadowColor = shadowColor,
                            hasWallpaper = hasWallpaper,
                            compact = true,
                        )
                    }
                }

                Column(
                    modifier = Modifier
                        .weight(0.68f)
                        .fillMaxHeight(),
                    verticalArrangement = Arrangement.Top,
                ) {
                    val hasStrip = showContinueReading && recentVisits.isNotEmpty()
                    BoxWithConstraints(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false),
                        contentAlignment = Alignment.TopCenter,
                    ) {
                        val containerMaxHeight = (maxHeight * if (hasStrip) 0.92f else 0.96f).coerceAtLeast(116.dp)
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = containerMaxHeight)
                                .background(Color.Transparent)
                                .clipToBounds(),
                        ) {
                            ShortcutsGrid(
                                shortcuts = shortcuts,
                                columns = 5,
                                gridState = gridState,
                                reorderableState = reorderableState,
                                textColor = textColor,
                                shadowColor = shadowColor,
                                hasWallpaper = hasWallpaper,
                                popupForShortcut = popupForShortcut,
                                onPopupChange = { popupForShortcut = it },
                                onShortcutOpen = onShortcutOpen,
                                onEditShortcut = { shortcutToEdit = it },
                                onRemoveShortcut = onRemoveShortcut,
                                onAddClick = { isAdding = true },
                            )
                        }
                    }

                    if (hasStrip) {
                        Spacer(modifier = Modifier.height(14.dp))
                        ContinueReadingStrip(
                            items = recentVisits,
                            textColor = textColor,
                            shadowColor = shadowColor,
                            hasWallpaper = hasWallpaper,
                            compact = true,
                            onOpenUrl = onShortcutOpen,
                            onOpenItem = onContinueItemOpen,
                            onPinItem = onContinueItemPin,
                            onOpenInNewTab = onContinueItemOpenInNewTab,
                            onDismissItem = onContinueItemDismiss,
                        )
                    }
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(
                        top = if (!isAddressBarBottom) 68.dp else 18.dp,
                        bottom = if (isAddressBarBottom) 76.dp else 18.dp,
                    ),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Spacer(modifier = Modifier.weight(0.08f))

                if (showHomeStats) {
                    HomeProtectionStatsBar(
                        stats = shieldState.lifetimeStats,
                        textColor = textColor,
                        hasWallpaper = hasWallpaper,
                        compact = false,
                        onClick = {
                            context.startActivity(Intent(context, PrivacyGuardActivity::class.java))
                        },
                        modifier = Modifier
                            .widthIn(max = 360.dp)
                            .padding(horizontal = 24.dp),
                    )
                } else {
                    UhWordmarkLockup(
                        textColor = textColor,
                        shadowColor = shadowColor,
                        hasWallpaper = hasWallpaper,
                        compact = false,
                    )
                }

                Spacer(modifier = Modifier.height(18.dp))

                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .padding(horizontal = 20.dp),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    val boundedHeight = maxHeight.coerceIn(180.dp, 380.dp)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = boundedHeight)
                            .background(Color.Transparent)
                            .clipToBounds(),
                    ) {
                        ShortcutsGrid(
                            shortcuts = shortcuts,
                            columns = 4,
                            gridState = gridState,
                            reorderableState = reorderableState,
                            textColor = textColor,
                            shadowColor = shadowColor,
                            hasWallpaper = hasWallpaper,
                            popupForShortcut = popupForShortcut,
                            onPopupChange = { popupForShortcut = it },
                            onShortcutOpen = onShortcutOpen,
                            onEditShortcut = { shortcutToEdit = it },
                            onRemoveShortcut = onRemoveShortcut,
                            onAddClick = { isAdding = true },
                        )
                    }
                }

                if (showContinueReading && recentVisits.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(18.dp))
                    ContinueReadingStrip(
                        items = recentVisits,
                        textColor = textColor,
                        shadowColor = shadowColor,
                        hasWallpaper = hasWallpaper,
                        compact = false,
                        onOpenUrl = onShortcutOpen,
                        onOpenItem = onContinueItemOpen,
                        onPinItem = onContinueItemPin,
                        onOpenInNewTab = onContinueItemOpenInNewTab,
                        onDismissItem = onContinueItemDismiss,
                    )
                }

                Spacer(modifier = Modifier.weight(0.28f))
            }
        }
    }
}

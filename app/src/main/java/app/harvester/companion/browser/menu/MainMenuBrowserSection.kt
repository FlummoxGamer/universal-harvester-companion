package app.harvester.companion.browser.menu

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.harvester.companion.R
import app.harvester.companion.theme.UhIconId

@Composable
internal fun MainMenuBrowserContent(
    canGoBack: Boolean,
    canGoForward: Boolean,
    isLoading: Boolean,
    isDesktopMode: Boolean,
    isBookmarked: Boolean,
    isPwaInstallable: Boolean,
    isTranslated: Boolean,
    isDevToolsActive: Boolean,
    isCaptureActive: Boolean,
    isReaderActive: Boolean,
    zoomPercent: Int,
    showUpdateBadge: Boolean = false,
    onBack: () -> Unit,
    onForward: () -> Unit,
    onReloadOrStop: () -> Unit,
    onBookmark: () -> Unit,
    onShare: () -> Unit,
    onHistory: () -> Unit,
    onDownloads: () -> Unit,
    onBookmarks: () -> Unit,
    onNewPrivateTab: () -> Unit,
    onTranslate: () -> Unit,
    onToggleDesktop: () -> Unit,
    onFindInPage: () -> Unit,
    onZoomClick: () -> Unit,
    onZoomStep: (Int) -> Unit,
    onAddToHome: () -> Unit,
    onSavePdfPrint: () -> Unit,
    onToggleReaderMode: () -> Unit,
    onCopyLink: () -> Unit,
    onOpenInExternalApp: () -> Unit,
    onExtensions: () -> Unit,
    onScripts: () -> Unit,
    onDevTools: () -> Unit,
    onCaptureTools: () -> Unit,
    onSettings: () -> Unit,
) {
    val desktopIconRes = if (isDesktopMode) UhIconId.UH_IC_DEVICE_MOBILE_24 else UhIconId.UH_IC_DEVICE_DESKTOP_24
    val desktopLabel = if (isDesktopMode) "Mobile" else "Desktop"
    val addToHomeLabel = if (isPwaInstallable) "Install App" else "Add to Home"

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Row 1: 4-Tile Quick Library Strip
        MenuQuickStripRow(
            onHistory = onHistory,
            onDownloads = onDownloads,
            onBookmarks = onBookmarks,
            onNewPrivateTab = onNewPrivateTab
        )

        // Row 2: Full-Width Settings Pill directly below top 4 icons
        MenuSettingsPillFooter(
            showUpdateBadge = showUpdateBadge,
            onClick = onSettings,
        )

        // Row 3: Compact 4x2 Action Grid
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surface,
            border = menuCardBorder(),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    MenuCompactGridTile(
                        iconRes = UhIconId.UH_IC_TRANSLATE_24,
                        label = "UH Translate",
                        isActive = isTranslated,
                        modifier = Modifier.weight(1f),
                        onClick = onTranslate
                    )
                    MenuCompactGridTile(
                        iconRes = UhIconId.UH_IC_SEARCH_24,
                        label = "Find",
                        modifier = Modifier.weight(1f),
                        onClick = onFindInPage
                    )
                    MenuCompactGridTile(
                        iconRes = desktopIconRes,
                        label = desktopLabel,
                        isActive = isDesktopMode,
                        modifier = Modifier.weight(1f),
                        onClick = onToggleDesktop
                    )
                    MenuCompactGridTile(
                        iconRes = UhIconId.UH_IC_PLUS_24,
                        label = addToHomeLabel,
                        isActive = false,
                        modifier = Modifier.weight(1f),
                        onClick = onAddToHome
                    )
                }

                HorizontalDivider(
                    modifier = Modifier.padding(horizontal = 14.dp),
                    thickness = 0.75.dp,
                    color = MaterialTheme.colorScheme.outline.copy(alpha = 0.12f)
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    MenuCompactGridTile(
                        iconRes = UhIconId.UH_IC_EXTENSIONS_24,
                        label = "Extensions",
                        modifier = Modifier.weight(1f),
                        onClick = onExtensions
                    )
                    MenuCompactGridTile(
                        iconRes = UhIconId.UH_IC_SCRIPTS_24,
                        label = "Scripts",
                        modifier = Modifier.weight(1f),
                        onClick = onScripts
                    )
                    MenuCompactGridTile(
                        iconRes = UhIconId.UH_IC_DEVTOOLS_24,
                        label = "DevTools",
                        isActive = isDevToolsActive,
                        modifier = Modifier.weight(1f),
                        onClick = onDevTools
                    )
                    MenuCompactGridTile(
                        iconRes = UhIconId.IC_TOOLS,
                        label = "Capture",
                        isActive = isCaptureActive,
                        isErrorTint = isCaptureActive,
                        modifier = Modifier.weight(1f),
                        onClick = onCaptureTools
                    )
                }
            }
        }

        // Row 4: Slim Utility Bar
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface,
            border = menuCardBorder(),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                MenuFooterActionButton(
                    iconRes = UhIconId.UH_IC_PRINT_24,
                    label = "Print / PDF",
                    modifier = Modifier.weight(1f),
                    onClick = onSavePdfPrint
                )
                MenuFooterDivider()
                MenuFooterActionButton(
                    iconRes = R.drawable.uh_ic_reader_mode_24,
                    label = if (isReaderActive) "Exit Reader" else "UH Reader",
                    tint = if (isReaderActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                    onClick = onToggleReaderMode
                )
                MenuFooterDivider()
                MenuFooterActionButton(
                    iconRes = UhIconId.UH_IC_COPY_24,
                    label = "Copy Link",
                    modifier = Modifier.weight(1f),
                    onClick = onCopyLink
                )
                MenuFooterDivider()
                MenuFooterActionButton(
                    iconRes = UhIconId.UH_IC_OPEN_IN_APP_24,
                    label = "Open App",
                    modifier = Modifier.weight(1f),
                    onClick = onOpenInExternalApp
                )
            }
        }

        // Row 5 (Bottom Thumb Bar): Existing Compact Nav + Inline Zoom Strip moved intact
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surface,
            border = menuCardBorder(),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                MenuNavIconBtn(
                    iconRes = UhIconId.UH_IC_BACK_24,
                    contentDesc = "Back",
                    enabled = canGoBack,
                    onClick = onBack,
                    modifier = Modifier.weight(1f)
                )
                MenuNavIconBtn(
                    iconRes = UhIconId.UH_IC_FORWARD_24,
                    contentDesc = "Forward",
                    enabled = canGoForward,
                    onClick = onForward,
                    modifier = Modifier.weight(1f)
                )
                MenuNavIconBtn(
                    iconRes = if (isLoading) R.drawable.uh_ic_close_24 else UhIconId.UH_IC_RELOAD_24,
                    contentDesc = if (isLoading) "Stop" else "Reload",
                    enabled = true,
                    onClick = onReloadOrStop,
                    modifier = Modifier.weight(1f)
                )
                MenuNavIconBtn(
                    iconRes = if (isBookmarked) UhIconId.UH_IC_BOOKMARK_FILL_24 else UhIconId.UH_IC_BOOKMARK_24,
                    contentDesc = if (isBookmarked) "Remove Bookmark" else "Bookmark",
                    enabled = true,
                    tint = if (isBookmarked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    onClick = onBookmark,
                    modifier = Modifier.weight(1f)
                )
                MenuNavIconBtn(
                    iconRes = UhIconId.UH_IC_SHARE_24,
                    contentDesc = "Share",
                    enabled = true,
                    onClick = onShare,
                    modifier = Modifier.weight(1f)
                )

                Box(
                    modifier = Modifier
                        .padding(horizontal = 4.dp)
                        .width(1.dp)
                        .height(22.dp)
                        .background(MaterialTheme.colorScheme.outline.copy(alpha = 0.16f))
                )

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.background)
                        .padding(horizontal = 3.dp, vertical = 2.dp)
                ) {
                    MenuInlineZoomButton("−") { onZoomStep(-10) }
                    Text(
                        text = "$zoomPercent%",
                        color = if (zoomPercent != 100) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable(onClick = onZoomClick)
                            .padding(horizontal = 4.dp, vertical = 4.dp)
                    )
                    MenuInlineZoomButton("+") { onZoomStep(10) }
                }
            }
        }
    }
}

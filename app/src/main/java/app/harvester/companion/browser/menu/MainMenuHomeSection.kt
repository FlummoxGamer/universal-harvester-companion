package app.harvester.companion.browser.menu

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.harvester.companion.theme.UhIconId

@Composable
internal fun MainMenuHomeContent(
    isCaptureActive: Boolean,
    showUpdateBadge: Boolean = false,
    onHistory: () -> Unit,
    onDownloads: () -> Unit,
    onBookmarks: () -> Unit,
    onNewPrivateTab: () -> Unit,
    onCaptureTools: () -> Unit,
    onSettings: () -> Unit,
    onWallpaper: () -> Unit,
    onExtensions: () -> Unit,
    onScripts: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        MenuQuickStripRow(
            onHistory = onHistory,
            onDownloads = onDownloads,
            onBookmarks = onBookmarks,
            onNewPrivateTab = onNewPrivateTab
        )

        MenuSettingsPillFooter(
            showUpdateBadge = showUpdateBadge,
            onClick = onSettings,
        )

        Surface(
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surface,
            border = menuCardBorder(),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                MenuCompactGridTile(
                    iconRes = UhIconId.UH_IC_APPEARANCE_24,
                    label = "Wallpaper",
                    modifier = Modifier.weight(1f),
                    onClick = onWallpaper
                )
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
}

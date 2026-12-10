package app.harvester.companion.settings.addons.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.harvester.companion.R
import app.harvester.companion.userscript.UserscriptTemplateCatalog
import app.harvester.companion.theme.UhIconId

@Composable
internal fun UserscriptEditorHeaderBar(
    palette: EditorPalette,
    title: String,
    primaryActionLabel: String,
    hasUnsavedChanges: Boolean,
    isFullscreen: Boolean,
    canTogglePresentationMode: Boolean,
    showFindHud: Boolean,
    showConsole: Boolean,
    showTemplates: Boolean,
    errorLogCount: Int,
    hasReloadAction: Boolean,
    onBackClick: () -> Unit,
    onToggleFind: () -> Unit,
    onToggleConsole: () -> Unit,
    onToggleTemplates: () -> Unit,
    onReloadClick: () -> Unit,
    onTogglePresentationMode: () -> Unit,
    onPrimaryClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(palette.hudSurface)
            .border(1.dp, palette.hudBorder, RoundedCornerShape(12.dp))
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        HudIconAction(
            palette = palette,
            iconRes = if (isFullscreen && !canTogglePresentationMode) UhIconId.UH_IC_BACK_24 else R.drawable.uh_ic_close_24,
            contentDescription = "Back",
            onClick = onBackClick,
        )

        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            if (hasUnsavedChanges) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(palette.accent),
                )
            }
            Text(
                text = title,
                color = palette.textPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        HudIconAction(
            palette = palette,
            iconRes = UhIconId.UH_IC_SEARCH_24,
            contentDescription = "Find and replace",
            active = showFindHud,
            onClick = onToggleFind,
        )

        HudConsoleAction(
            palette = palette,
            active = showConsole,
            errorCount = errorLogCount,
            onClick = onToggleConsole,
        )

        HudTextAction(
            palette = palette,
            label = "Templates",
            active = showTemplates,
            onClick = onToggleTemplates,
        )

        if (hasReloadAction) {
            HudIconAction(
                palette = palette,
                iconRes = UhIconId.UH_IC_RELOAD_24,
                contentDescription = "Reload from disk",
                onClick = onReloadClick,
            )
        }

        if (canTogglePresentationMode) {
            HudIconAction(
                palette = palette,
                iconRes = if (isFullscreen) UhIconId.UH_IC_FULLSCREEN_EXIT_24 else UhIconId.UH_IC_FULLSCREEN_24,
                contentDescription = if (isFullscreen) "Compact popup" else "Fullscreen",
                active = isFullscreen,
                onClick = onTogglePresentationMode,
            )
        }

        Box(
            modifier = Modifier
                .height(30.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(palette.accent)
                .clickable(onClick = onPrimaryClick)
                .padding(horizontal = 11.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = primaryActionLabel,
                color = palette.primaryButtonText,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

@Composable
internal fun UserscriptTemplatesRail(
    palette: EditorPalette,
    onSelectTemplate: (String) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        UserscriptTemplateCatalog.templates.forEach { tpl ->
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(9.dp))
                    .background(palette.hudElevated)
                    .border(1.dp, palette.hudBorder, RoundedCornerShape(9.dp))
                    .clickable { onSelectTemplate(tpl.code) }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            ) {
                Text(
                    text = tpl.title,
                    color = palette.accent,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

@Composable
internal fun WindowNavigatorStrip(
    palette: EditorPalette,
    window: EditorDocumentWindow,
    onPrevWindow: () -> Unit,
    onNextWindow: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(palette.hudSurface)
            .border(1.dp, palette.hudBorder, RoundedCornerShape(10.dp))
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        WindowNavButton(
            palette = palette,
            label = "‹ Prev",
            enabled = window.windowIndex > 0,
            onClick = onPrevWindow,
        )
        Text(
            text = "Lines ${window.startLine1Based}–${window.endLine1Based} of ${window.totalLines} · Page ${window.windowIndex + 1}/${window.windowCount}",
            color = palette.textPrimary,
            fontFamily = FontFamily.Monospace,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        WindowNavButton(
            palette = palette,
            label = "Next ›",
            enabled = window.windowIndex + 1 < window.windowCount,
            onClick = onNextWindow,
        )
    }
}

@Composable
private fun WindowNavButton(
    palette: EditorPalette,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(7.dp))
            .background(if (enabled) palette.hudElevated else palette.hudElevated.copy(alpha = 0.45f))
            .border(
                1.dp,
                if (enabled) palette.accent.copy(alpha = 0.45f) else palette.hudBorder.copy(alpha = 0.4f),
                RoundedCornerShape(7.dp),
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
        Text(
            text = label,
            color = if (enabled) palette.accent else palette.textMuted.copy(alpha = 0.45f),
            fontFamily = FontFamily.Monospace,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

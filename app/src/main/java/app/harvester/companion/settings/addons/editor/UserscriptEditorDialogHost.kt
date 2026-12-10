package app.harvester.companion.settings.addons.editor

import android.graphics.drawable.ColorDrawable
import android.view.ViewGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import app.harvester.companion.theme.UHTheme

/**
 * Popup host wrapper that toggles seamlessly between a compact floating editor dialog
 * and a true edge-to-edge fullscreen view respecting the app theme.
 */
@Composable
fun UnifiedUserscriptEditorDialog(
    title: String,
    initialCode: String = "",
    primaryActionLabel: String = "Install",
    onPrimaryAction: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var mode by remember { mutableStateOf(EditorPresentationMode.COMPACT_POPUP) }
    val isFullscreen = mode == EditorPresentationMode.EDGE_TO_EDGE_FULLSCREEN

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        UHTheme {
            val palette = rememberUserscriptEditorPalette()
            val view = LocalView.current
            SideEffect {
                val window = (view.parent as? DialogWindowProvider)?.window ?: return@SideEffect
                WindowCompat.setDecorFitsSystemWindows(window, false)
                window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                window.setBackgroundDrawable(ColorDrawable(android.graphics.Color.TRANSPARENT))
                window.setDimAmount(if (isFullscreen) 0f else if (palette.isDark) 0.58f else 0.42f)
            }

            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                val containerMod = if (isFullscreen) {
                    Modifier.fillMaxSize()
                } else {
                    Modifier
                        .padding(horizontal = 14.dp, vertical = 22.dp)
                        .fillMaxWidth()
                        .widthIn(max = 560.dp)
                        .heightIn(min = 440.dp, max = 620.dp)
                        .imePadding()
                        .clip(RoundedCornerShape(20.dp))
                        .border(1.dp, palette.hudBorder, RoundedCornerShape(20.dp))
                }

                UnifiedUserscriptEditorHost(
                    title = title,
                    initialCode = initialCode,
                    primaryActionLabel = primaryActionLabel,
                    presentationMode = mode,
                    canTogglePresentationMode = true,
                    onTogglePresentationMode = {
                        mode = if (isFullscreen) EditorPresentationMode.COMPACT_POPUP
                        else EditorPresentationMode.EDGE_TO_EDGE_FULLSCREEN
                    },
                    onPrimaryAction = { code, _ -> onPrimaryAction(code) },
                    onBackOrDismiss = { onDismiss() },
                    modifier = containerMod,
                )
            }
        }
    }
}

@Composable
internal fun HudIconAction(
    palette: EditorPalette,
    iconRes: Int,
    contentDescription: String,
    active: Boolean = false,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(30.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(if (active) palette.accent.copy(alpha = 0.16f) else palette.hudElevated)
            .border(
                1.dp,
                if (active) palette.accent.copy(alpha = 0.5f) else palette.hudBorder,
                RoundedCornerShape(8.dp),
            )
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = contentDescription,
            tint = if (active) palette.accent else palette.textPrimary,
            modifier = Modifier.size(16.dp),
        )
    }
}

@Composable
internal fun HudTextAction(
    palette: EditorPalette,
    label: String,
    active: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .height(30.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(if (active) palette.secondaryAccent.copy(alpha = 0.18f) else palette.hudElevated)
            .border(
                1.dp,
                if (active) palette.secondaryAccent.copy(alpha = 0.55f) else palette.hudBorder,
                RoundedCornerShape(8.dp),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (active) palette.accent else palette.textPrimary,
            fontFamily = FontFamily.SansSerif,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
internal fun HudConsoleAction(
    palette: EditorPalette,
    active: Boolean,
    errorCount: Int,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .height(30.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(if (active) palette.accent.copy(alpha = 0.16f) else palette.hudElevated)
            .border(
                1.dp,
                when {
                    errorCount > 0 -> palette.errorColor.copy(alpha = 0.65f)
                    active -> palette.accent.copy(alpha = 0.5f)
                    else -> palette.hudBorder
                },
                RoundedCornerShape(8.dp),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = if (errorCount > 0) ">_ $errorCount" else ">_",
            color = when {
                errorCount > 0 -> palette.errorColor
                active -> palette.accent
                else -> palette.textPrimary
            },
            fontFamily = FontFamily.Monospace,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}

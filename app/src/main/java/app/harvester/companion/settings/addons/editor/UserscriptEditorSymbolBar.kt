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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val QUICK_SYMBOLS = listOf(
    EditorSymbol("TAB", "  "),
    EditorSymbol("{ }", "{", "}"),
    EditorSymbol("( )", "(", ")"),
    EditorSymbol("[ ]", "[", "]"),
    EditorSymbol("=>", " => "),
    EditorSymbol(";", ";"),
    EditorSymbol("' '", "'", "'"),
    EditorSymbol("\" \"", "\"", "\""),
    EditorSymbol("` `", "`", "`"),
    EditorSymbol("=", " = "),
    EditorSymbol("!==", " !== "),
    EditorSymbol("//", "// "),
    EditorSymbol("GM_", "GM_"),
    EditorSymbol("fn()", "() => {\n  ", "\n}"),
)

@Composable
internal fun UserscriptEditorSymbolBar(
    palette: EditorPalette,
    canUndo: Boolean,
    canRedo: Boolean,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onInsertSymbol: (EditorSymbol) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(palette.hudSurface)
            .border(1.dp, palette.hudBorder, RoundedCornerShape(10.dp))
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 6.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SymbolPill(
            palette = palette,
            label = "↶",
            tint = if (canUndo) palette.accent else palette.textMuted.copy(alpha = 0.4f),
            enabled = canUndo,
            onClick = onUndo,
        )
        SymbolPill(
            palette = palette,
            label = "↷",
            tint = if (canRedo) palette.accent else palette.textMuted.copy(alpha = 0.4f),
            enabled = canRedo,
            onClick = onRedo,
        )

        QUICK_SYMBOLS.forEach { sym ->
            SymbolPill(
                palette = palette,
                label = sym.label,
                tint = if (sym.label == "GM_" || sym.label == "TAB") palette.secondaryAccent else palette.textPrimary,
                enabled = true,
                onClick = { onInsertSymbol(sym) },
            )
        }
    }
}

@Composable
private fun SymbolPill(
    palette: EditorPalette,
    label: String,
    tint: Color,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .height(28.dp)
            .clip(RoundedCornerShape(7.dp))
            .background(palette.hudElevated.copy(alpha = if (enabled) 1f else 0.45f))
            .border(
                1.dp,
                if (enabled) palette.hudBorder else palette.hudBorder.copy(alpha = 0.35f),
                RoundedCornerShape(7.dp),
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 9.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = tint,
            fontFamily = FontFamily.Monospace,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

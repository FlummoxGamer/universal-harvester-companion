package app.harvester.companion.settings.addons.editor

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import app.harvester.companion.ThemePrefs

internal data class EditorPalette(
    val isDark: Boolean,
    val isAmoled: Boolean,
    val canvasBg: Color,
    val gutterBg: Color,
    val hudSurface: Color,
    val hudElevated: Color,
    val hudBorder: Color,
    val accent: Color,
    val secondaryAccent: Color,
    val primaryButtonText: Color,
    val textPrimary: Color,
    val textMuted: Color,
    val activeLineBg: Color,
    val okColor: Color,
    val warnColor: Color,
    val errorColor: Color,
    val tokenKeyword: Color,
    val tokenString: Color,
    val tokenComment: Color,
    val tokenNumber: Color,
    val tokenBuiltin: Color,
    val tokenMetaBanner: Color,
    val tokenMetaKey: Color,
    val tokenMetaVal: Color,
    val tokenOperator: Color,
    val matchBg: Color,
    val activeMatchBg: Color,
    val activeMatchText: Color,
)

@Composable
internal fun rememberUserscriptEditorPalette(): EditorPalette {
    val context = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    val isDark = scheme.background.luminance() < 0.5f
    val isAmoled = remember(context, isDark) { isDark && ThemePrefs.isAmoled(context) }

    return remember(scheme, isDark, isAmoled) {
        when {
            !isDark -> EditorPalette(
                isDark = false,
                isAmoled = false,
                canvasBg = Color(0xFFFAFBFD),
                gutterBg = Color(0xFFF1F4F9),
                hudSurface = Color(0xFFFFFFFF),
                hudElevated = Color(0xFFEEF2F7),
                hudBorder = Color(0xFFD5DCE6),
                accent = scheme.primary,
                secondaryAccent = Color(0xFF4F46E5),
                primaryButtonText = scheme.onPrimary,
                textPrimary = Color(0xFF0F172A),
                textMuted = Color(0xFF64748B),
                activeLineBg = scheme.primary.copy(alpha = 0.08f),
                okColor = Color(0xFF047857),
                warnColor = Color(0xFFB45309),
                errorColor = Color(0xFFDC2626),
                tokenKeyword = Color(0xFF7C3AED),
                tokenString = Color(0xFF047857),
                tokenComment = Color(0xFF64748B),
                tokenNumber = Color(0xFFB45309),
                tokenBuiltin = Color(0xFF0369A1),
                tokenMetaBanner = Color(0xFF0E7490),
                tokenMetaKey = Color(0xFF4338CA),
                tokenMetaVal = Color(0xFF0F766E),
                tokenOperator = Color(0xFF475569),
                matchBg = Color(0x55F59E0B),
                activeMatchBg = Color(0xFFD97706),
                activeMatchText = Color(0xFFFFFFFF),
            )
            isAmoled -> EditorPalette(
                isDark = true,
                isAmoled = true,
                canvasBg = Color(0xFF000000),
                gutterBg = Color(0xFF080A0F),
                hudSurface = Color(0xFF0B0E14),
                hudElevated = Color(0xFF141923),
                hudBorder = Color(0xFF232B3A),
                accent = scheme.primary,
                secondaryAccent = Color(0xFF93A5FD),
                primaryButtonText = scheme.onPrimary,
                textPrimary = Color(0xFFE6EDF6),
                textMuted = Color(0xFF7C8AA0),
                activeLineBg = Color(0xFF121826),
                okColor = Color(0xFF34D399),
                warnColor = Color(0xFFFBBF24),
                errorColor = Color(0xFFFB7185),
                tokenKeyword = Color(0xFFC4B5FD),
                tokenString = Color(0xFF6EE7B7),
                tokenComment = Color(0xFF6B7B93),
                tokenNumber = Color(0xFFFCD34D),
                tokenBuiltin = Color(0xFF7DD3FC),
                tokenMetaBanner = Color(0xFF38BDF8),
                tokenMetaKey = Color(0xFFA5B4FC),
                tokenMetaVal = Color(0xFF5EEAD4),
                tokenOperator = Color(0xFF94A3B8),
                matchBg = Color(0x55FBBF24),
                activeMatchBg = Color(0xFF38BDF8),
                activeMatchText = Color(0xFF04101B),
            )
            else -> EditorPalette(
                isDark = true,
                isAmoled = false,
                canvasBg = scheme.background,
                gutterBg = Color(0xFF111726),
                hudSurface = scheme.surfaceContainer,
                hudElevated = scheme.surfaceContainerHigh,
                hudBorder = scheme.outlineVariant.copy(alpha = 0.55f),
                accent = scheme.primary,
                secondaryAccent = scheme.secondary,
                primaryButtonText = scheme.onPrimary,
                textPrimary = scheme.onSurface,
                textMuted = scheme.onSurfaceVariant,
                activeLineBg = scheme.surfaceContainerHigh.copy(alpha = 0.65f),
                okColor = Color(0xFF34D399),
                warnColor = Color(0xFFFBBF24),
                errorColor = Color(0xFFFB7185),
                tokenKeyword = Color(0xFFC4B5FD),
                tokenString = Color(0xFF6EE7B7),
                tokenComment = Color(0xFF7A8BA3),
                tokenNumber = Color(0xFFFCD34D),
                tokenBuiltin = Color(0xFF7DD3FC),
                tokenMetaBanner = Color(0xFF38BDF8),
                tokenMetaKey = Color(0xFFA5B4FC),
                tokenMetaVal = Color(0xFF5EEAD4),
                tokenOperator = Color(0xFF94A3B8),
                matchBg = Color(0x55FBBF24),
                activeMatchBg = Color(0xFF38BDF8),
                activeMatchText = Color(0xFF04101B),
            )
        }
    }
}

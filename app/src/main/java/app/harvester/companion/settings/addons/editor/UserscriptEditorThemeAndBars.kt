package app.harvester.companion.settings.addons.editor

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.harvester.companion.ThemePrefs
import app.harvester.companion.userscript.UserscriptSyntaxChecker

// --- Section: UserscriptEditorPrefs ---

internal object UserscriptEditorPrefs {
    private const val PREFS_NAME = "uh_userscript_editor_prefs"
    private const val KEY_FONT_SIZE = "font_size_sp"
    private const val KEY_WORD_WRAP = "word_wrap"
    private const val KEY_CONSOLE_FILTER = "console_filter"

    const val MIN_FONT_SIZE = 10f
    const val MAX_FONT_SIZE = 20f
    const val DEFAULT_FONT_SIZE = 13f

    private fun prefs(ctx: Context) =
        ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getFontSizeSp(ctx: Context): Float =
        prefs(ctx).getFloat(KEY_FONT_SIZE, DEFAULT_FONT_SIZE)
            .coerceIn(MIN_FONT_SIZE, MAX_FONT_SIZE)

    fun setFontSizeSp(ctx: Context, sp: Float) {
        prefs(ctx).edit()
            .putFloat(KEY_FONT_SIZE, sp.coerceIn(MIN_FONT_SIZE, MAX_FONT_SIZE))
            .apply()
    }

    fun isWordWrapEnabled(ctx: Context): Boolean =
        prefs(ctx).getBoolean(KEY_WORD_WRAP, false)

    fun setWordWrapEnabled(ctx: Context, enabled: Boolean) {
        prefs(ctx).edit().putBoolean(KEY_WORD_WRAP, enabled).apply()
    }

    fun getConsoleFilter(ctx: Context): String =
        prefs(ctx).getString(KEY_CONSOLE_FILTER, "ALL") ?: "ALL"

    fun setConsoleFilter(ctx: Context, filter: String) {
        prefs(ctx).edit().putString(KEY_CONSOLE_FILTER, filter).apply()
    }
}

// --- Section: UserscriptEditorTheme ---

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

// --- Section: UserscriptEditorSymbolBar ---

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

// --- Section: UserscriptEditorTelemetryStrip ---

@Composable
internal fun EditorTelemetryStrip(
    palette: EditorPalette,
    syntaxIssues: List<UserscriptSyntaxChecker.SyntaxIssue>,
    cursorLine: Int,
    cursorCol: Int,
    lineCount: Int,
    fontSizeSp: Float,
    wordWrap: Boolean,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    onFontSizeDelta: (Float) -> Unit,
    onToggleWordWrap: () -> Unit,
) {
    val hasErrors = syntaxIssues.any { it.severity == UserscriptSyntaxChecker.Severity.ERROR }
    val hasWarnings = !hasErrors && syntaxIssues.isNotEmpty()
    val statusColor = when {
        hasErrors -> palette.errorColor
        hasWarnings -> palette.warnColor
        else -> palette.okColor
    }
    val statusText = when {
        syntaxIssues.isEmpty() -> "OK"
        syntaxIssues.size == 1 -> "L${syntaxIssues.first().line}: ${syntaxIssues.first().message}"
        else -> "L${syntaxIssues.first().line}: ${syntaxIssues.first().message} (+${syntaxIssues.size - 1})"
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(palette.hudSurface)
            .border(1.dp, statusColor.copy(alpha = 0.3f), RoundedCornerShape(10.dp))
            .clickable(enabled = syntaxIssues.size > 1, onClick = onToggleExpanded)
            .padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = "● $statusText",
                color = statusColor,
                fontFamily = FontFamily.Monospace,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "Ln $cursorLine:$cursorCol · ${lineCount}L",
                color = palette.accent,
                fontFamily = FontFamily.Monospace,
                fontSize = 10.sp,
            )
            MiniToggleChip(palette = palette, label = "WRAP", active = wordWrap, onClick = onToggleWordWrap)
            MiniToggleChip(palette = palette, label = "A-", active = false, onClick = { onFontSizeDelta(-1f) })
            MiniToggleChip(palette = palette, label = "${fontSizeSp.toInt()}", active = false, onClick = { onFontSizeDelta(1f) })
        }

        if (expanded && syntaxIssues.size > 1) {
            Spacer(modifier = Modifier.height(4.dp))
            syntaxIssues.drop(1).take(6).forEach { issue ->
                Text(
                    text = "L${issue.line}: ${issue.message}",
                    color = palette.textPrimary.copy(alpha = 0.9f),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 10.5.sp,
                )
            }
        }
    }
}

@Composable
private fun MiniToggleChip(
    palette: EditorPalette,
    label: String,
    active: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(if (active) palette.accent.copy(alpha = 0.16f) else palette.hudElevated)
            .border(
                1.dp,
                if (active) palette.accent.copy(alpha = 0.55f) else palette.hudBorder,
                RoundedCornerShape(6.dp),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        Text(
            text = label,
            color = if (active) palette.accent else palette.textPrimary,
            fontFamily = FontFamily.Monospace,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

package app.harvester.companion.settings.addons.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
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
import app.harvester.companion.userscript.UserscriptSyntaxChecker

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

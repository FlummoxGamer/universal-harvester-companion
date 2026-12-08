package app.harvester.companion.settings.addons

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.harvester.companion.userscript.UserscriptSyntaxChecker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext

/**
 * High-performance userscript code editor backed by [TextFieldState] with:
 * - Zero string-reallocation lag even when editing or pasting thousands of lines
 * - Windowed Canvas line-number gutter synchronized with vertical scroll (renders only visible rows)
 * - Horizontal scrolling so lines never wrap and line numbers stay 1:1 aligned
 * - Debounced off-main-thread syntax validation on [Dispatchers.Default]
 */
@Composable
internal fun UserscriptCodeEditor(
    textState: TextFieldState,
    placeholder: String,
    modifier: Modifier = Modifier,
    showStatusHeader: Boolean = true,
    onIssuesUpdated: (List<UserscriptSyntaxChecker.SyntaxIssue>) -> Unit = {},
) {
    var syntaxIssues by remember { mutableStateOf<List<UserscriptSyntaxChecker.SyntaxIssue>>(emptyList()) }
    var lineCount by remember { mutableIntStateOf(countLinesFast(textState.text)) }
    var showAllIssues by remember { mutableStateOf(false) }

    LaunchedEffect(textState) {
        snapshotFlow { textState.text }
            .collectLatest { chars ->
                lineCount = countLinesFast(chars)
                if (chars.isBlank()) {
                    syntaxIssues = emptyList()
                    onIssuesUpdated(emptyList())
                    return@collectLatest
                }
                delay(220L)
                val snapshot = chars.toString()
                val issues = withContext(Dispatchers.Default) {
                    UserscriptSyntaxChecker.analyze(snapshot)
                }
                syntaxIssues = issues
                onIssuesUpdated(issues)
            }
    }

    val vScroll = rememberScrollState()
    val hScroll = rememberScrollState()
    val textMeasurer = rememberTextMeasurer(cacheSize = 256)
    val density = LocalDensity.current

    val codeFontSize = 12.5.sp
    val codeLineHeight = 19.sp
    val verticalPad = 10.dp
    val lineHeightPx = with(density) { codeLineHeight.toPx() }
    val verticalPadPx = with(density) { verticalPad.toPx() }

    val digits = lineCount.coerceAtLeast(1).toString().length.coerceAtLeast(2)
    val gutterWidth = (digits * 8 + 18).dp

    val errorLines = remember(syntaxIssues) {
        syntaxIssues.filter { it.severity == UserscriptSyntaxChecker.Severity.ERROR }
            .map { it.line }
            .toSet()
    }

    Column(modifier = modifier) {
        if (showStatusHeader) {
            UserscriptEditorStatusHeader(
                syntaxIssues = syntaxIssues,
                lineCount = lineCount,
                expanded = showAllIssues,
                onToggleExpanded = { showAllIssues = !showAllIssues },
            )
            Spacer(modifier = Modifier.height(8.dp))
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.colorScheme.surface)
                .border(
                    1.dp,
                    MaterialTheme.colorScheme.outline.copy(alpha = 0.22f),
                    RoundedCornerShape(16.dp),
                ),
        ) {
            val normalGutterColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
            val errorGutterColor = MaterialTheme.colorScheme.error
            val gutterBgColor = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.35f)
            val dividerColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
            val gutterStyle = TextStyle(
                fontFamily = FontFamily.Monospace,
                fontSize = 11.5.sp,
                lineHeight = codeLineHeight,
            )

            // Virtualized Canvas gutter draws only visible line numbers regardless of script length.
            Canvas(
                modifier = Modifier
                    .width(gutterWidth)
                    .fillMaxHeight()
                    .background(gutterBgColor)
                    .clipToBounds(),
            ) {
                drawLine(
                    color = dividerColor,
                    start = Offset(size.width - 1f, 0f),
                    end = Offset(size.width - 1f, size.height),
                    strokeWidth = 1f,
                )

                val scrollOffset = vScroll.value.toFloat()
                val firstLine = ((scrollOffset - verticalPadPx) / lineHeightPx).toInt().coerceAtLeast(0)
                val visibleRows = (size.height / lineHeightPx).toInt() + 3
                val lastLine = (firstLine + visibleRows).coerceAtMost((lineCount - 1).coerceAtLeast(0))

                for (idx in firstLine..lastLine) {
                    val lineNum = idx + 1
                    val yPos = verticalPadPx + (idx * lineHeightPx) - scrollOffset
                    if (yPos + lineHeightPx < 0f || yPos > size.height) continue

                    val label = lineNum.toString()
                    val layout = textMeasurer.measure(label, style = gutterStyle)
                    val xPos = (size.width - layout.size.width - 8f).coerceAtLeast(4f)
                    val color = if (lineNum in errorLines) errorGutterColor else normalGutterColor
                    drawText(
                        textLayoutResult = layout,
                        color = color,
                        topLeft = Offset(xPos, yPos + ((lineHeightPx - layout.size.height) / 2f)),
                    )
                }
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .padding(horizontal = 10.dp),
            ) {
                if (textState.text.isEmpty() && placeholder.isNotBlank()) {
                    Text(
                        text = placeholder,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                        fontFamily = FontFamily.Monospace,
                        fontSize = codeFontSize,
                        lineHeight = codeLineHeight,
                        modifier = Modifier.padding(vertical = verticalPad),
                    )
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .horizontalScroll(hScroll),
                ) {
                    BasicTextField(
                        state = textState,
                        scrollState = vScroll,
                        lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = 6),
                        textStyle = TextStyle(
                            color = MaterialTheme.colorScheme.onSurface,
                            fontFamily = FontFamily.Monospace,
                            fontSize = codeFontSize,
                            lineHeight = codeLineHeight,
                        ),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        modifier = Modifier
                            .fillMaxHeight()
                            .padding(vertical = verticalPad)
                            .width(4000.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun UserscriptEditorStatusHeader(
    syntaxIssues: List<UserscriptSyntaxChecker.SyntaxIssue>,
    lineCount: Int,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
) {
    val hasErrors = syntaxIssues.any { it.severity == UserscriptSyntaxChecker.Severity.ERROR }
    val hasWarnings = !hasErrors && syntaxIssues.isNotEmpty()
    val statusBg = when {
        hasErrors -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.65f)
        hasWarnings -> MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.55f)
        else -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f)
    }
    val statusFg = when {
        hasErrors -> MaterialTheme.colorScheme.error
        hasWarnings -> MaterialTheme.colorScheme.tertiary
        else -> MaterialTheme.colorScheme.primary
    }
    val statusText = when {
        syntaxIssues.isEmpty() -> "Syntax & header OK"
        syntaxIssues.size == 1 -> "Line ${syntaxIssues.first().line}: ${syntaxIssues.first().message}"
        else -> "Line ${syntaxIssues.first().line}: ${syntaxIssues.first().message} (+${syntaxIssues.size - 1})"
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(statusBg)
            .clickable(enabled = syntaxIssues.size > 1, onClick = onToggleExpanded)
            .padding(horizontal = 12.dp, vertical = 7.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = statusText,
                color = statusFg,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "$lineCount lines",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 11.sp,
            )
        }
        if (expanded && syntaxIssues.size > 1) {
            Spacer(modifier = Modifier.height(4.dp))
            syntaxIssues.drop(1).forEach { issue ->
                Text(
                    text = "Line ${issue.line}: ${issue.message}",
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 11.sp,
                )
            }
        }
    }
}

private fun countLinesFast(chars: CharSequence): Int {
    var count = 1
    for (i in 0 until chars.length) {
        if (chars[i] == '\n') count++
    }
    return count
}

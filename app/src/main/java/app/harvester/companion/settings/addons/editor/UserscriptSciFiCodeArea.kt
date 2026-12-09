package app.harvester.companion.settings.addons.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.harvester.companion.userscript.UserscriptSyntaxChecker

@Composable
internal fun UserscriptSciFiCodeArea(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    placeholder: String,
    fontSizeSp: Float,
    wordWrap: Boolean,
    syntaxIssues: List<UserscriptSyntaxChecker.SyntaxIssue>,
    findMatches: List<IntRange>,
    activeMatchIndex: Int,
    vScroll: ScrollState,
    cursorLine: Int,
    cursorCol: Int,
    lineCount: Int,
    onFontSizeDelta: (Float) -> Unit,
    onToggleWordWrap: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val hScroll = rememberScrollState()
    val density = LocalDensity.current
    val textMeasurer = rememberTextMeasurer(cacheSize = 256)
    var textLayout by remember { mutableStateOf<TextLayoutResult?>(null) }
    var showAllIssues by remember { mutableStateOf(false) }

    val codeFontSize = fontSizeSp.sp
    val codeLineHeight = (fontSizeSp * 1.52f).sp
    val verticalPad = 10.dp
    val lineHeightPx = with(density) { codeLineHeight.toPx() }
    val verticalPadPx = with(density) { verticalPad.toPx() }

    val digits = lineCount.coerceAtLeast(1).toString().length.coerceAtLeast(2)
    val gutterWidth = (digits * (fontSizeSp * 0.62f) + 22f).dp

    val errorLines = remember(syntaxIssues) {
        syntaxIssues.filter { it.severity == UserscriptSyntaxChecker.Severity.ERROR }
            .map { it.line }
            .toSet()
    }

    val lineStartOffsets = remember(value.text, wordWrap) {
        if (!wordWrap) IntArray(0)
        else computeLineStartOffsets(value.text)
    }

    val visualTransformation = remember(findMatches, activeMatchIndex) {
        UserscriptVisualTransformation(findMatches, activeMatchIndex)
    }

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        // Sci-fi telemetry & diagnostics header bar
        SciFiTelemetryStrip(
            syntaxIssues = syntaxIssues,
            cursorLine = cursorLine,
            cursorCol = cursorCol,
            lineCount = lineCount,
            fontSizeSp = fontSizeSp,
            wordWrap = wordWrap,
            expanded = showAllIssues,
            onToggleExpanded = { showAllIssues = !showAllIssues },
            onFontSizeDelta = onFontSizeDelta,
            onToggleWordWrap = onToggleWordWrap,
        )

        // Deep obsidian code viewport + glowing cyan hairline
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(RoundedCornerShape(14.dp))
                .background(SciFiEditorColors.CanvasBg)
                .border(1.dp, SciFiEditorColors.CyanAccent.copy(alpha = 0.24f), RoundedCornerShape(14.dp)),
        ) {
            val gutterStyle = TextStyle(
                fontFamily = FontFamily.Monospace,
                fontSize = (fontSizeSp - 1.2f).coerceAtLeast(9.5f).sp,
                lineHeight = codeLineHeight,
            )

            // Virtualized sci-fi line number gutter (supports both wrapped & unwrapped lines)
            Canvas(
                modifier = Modifier
                    .width(gutterWidth)
                    .fillMaxHeight()
                    .background(SciFiEditorColors.GutterBg)
                    .clipToBounds(),
            ) {
                // Glowing cyan-tinted gutter divider
                drawLine(
                    color = SciFiEditorColors.CyanAccent.copy(alpha = 0.22f),
                    start = Offset(size.width - 1f, 0f),
                    end = Offset(size.width - 1f, size.height),
                    strokeWidth = 1f,
                )

                val scrollOffset = vScroll.value.toFloat()
                val layout = textLayout

                if (wordWrap && layout != null && lineStartOffsets.isNotEmpty()) {
                    for (idx in lineStartOffsets.indices) {
                        val safeOff = lineStartOffsets[idx].coerceIn(0, layout.layoutInput.text.length)
                        val visualLine = layout.getLineForOffset(safeOff)
                        val yTop = verticalPadPx + layout.getLineTop(visualLine) - scrollOffset
                        val yBot = verticalPadPx + layout.getLineBottom(visualLine) - scrollOffset
                        if (yBot < 0f) continue
                        if (yTop > size.height) break
                        val lineNum = idx + 1
                        drawGutterRow(
                            lineNum = lineNum,
                            yTop = yTop,
                            rowHeight = (yBot - yTop).coerceAtLeast(lineHeightPx),
                            isActive = lineNum == cursorLine,
                            isError = lineNum in errorLines,
                            gutterStyle = gutterStyle,
                            textMeasurer = textMeasurer,
                        )
                    }
                } else {
                    val firstLine = ((scrollOffset - verticalPadPx) / lineHeightPx).toInt().coerceAtLeast(0)
                    val visibleRows = (size.height / lineHeightPx).toInt() + 3
                    val lastLine = (firstLine + visibleRows).coerceAtMost((lineCount - 1).coerceAtLeast(0))

                    for (idx in firstLine..lastLine) {
                        val lineNum = idx + 1
                        val yTop = verticalPadPx + (idx * lineHeightPx) - scrollOffset
                        if (yTop + lineHeightPx < 0f || yTop > size.height) continue
                        drawGutterRow(
                            lineNum = lineNum,
                            yTop = yTop,
                            rowHeight = lineHeightPx,
                            isActive = lineNum == cursorLine,
                            isError = lineNum in errorLines,
                            gutterStyle = gutterStyle,
                            textMeasurer = textMeasurer,
                        )
                    }
                }
            }

            // Code input pane with active-line scan highlight
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
            ) {
                // Subtle active-line scanner highlight
                Canvas(modifier = Modifier.fillMaxSize().clipToBounds()) {
                    val scrollOffset = vScroll.value.toFloat()
                    val layout = textLayout
                    val activeTop: Float
                    val activeHeight: Float
                    if (wordWrap && layout != null && cursorLine - 1 in lineStartOffsets.indices) {
                        val off = value.selection.start.coerceIn(0, layout.layoutInput.text.length)
                        val vLine = layout.getLineForOffset(off)
                        activeTop = verticalPadPx + layout.getLineTop(vLine) - scrollOffset
                        activeHeight = (layout.getLineBottom(vLine) - layout.getLineTop(vLine)).coerceAtLeast(lineHeightPx)
                    } else {
                        activeTop = verticalPadPx + ((cursorLine - 1) * lineHeightPx) - scrollOffset
                        activeHeight = lineHeightPx
                    }
                    if (activeTop + activeHeight >= 0f && activeTop <= size.height) {
                        drawRect(
                            color = SciFiEditorColors.ActiveLineBg.copy(alpha = 0.65f),
                            topLeft = Offset(0f, activeTop),
                            size = Size(size.width, activeHeight),
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 10.dp)
                        .verticalScroll(vScroll)
                        .then(if (wordWrap) Modifier else Modifier.horizontalScroll(hScroll)),
                ) {
                    if (value.text.isEmpty() && placeholder.isNotBlank()) {
                        Text(
                            text = placeholder,
                            color = SciFiEditorColors.TextMuted.copy(alpha = 0.55f),
                            fontFamily = FontFamily.Monospace,
                            fontSize = codeFontSize,
                            lineHeight = codeLineHeight,
                            modifier = Modifier.padding(vertical = verticalPad),
                        )
                    }

                    BasicTextField(
                        value = value,
                        onValueChange = onValueChange,
                        visualTransformation = visualTransformation,
                        textStyle = TextStyle(
                            color = SciFiEditorColors.TextPrimary,
                            fontFamily = FontFamily.Monospace,
                            fontSize = codeFontSize,
                            lineHeight = codeLineHeight,
                        ),
                        cursorBrush = SolidColor(SciFiEditorColors.CyanAccent),
                        onTextLayout = { textLayout = it },
                        modifier = Modifier
                            .then(if (wordWrap) Modifier.fillMaxWidth() else Modifier.width(3600.dp))
                            .padding(vertical = verticalPad),
                    )
                }
            }
        }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawGutterRow(
    lineNum: Int,
    yTop: Float,
    rowHeight: Float,
    isActive: Boolean,
    isError: Boolean,
    gutterStyle: TextStyle,
    textMeasurer: androidx.compose.ui.text.TextMeasurer,
) {
    if (isActive) {
        drawRect(
            color = SciFiEditorColors.CyanAccent.copy(alpha = 0.12f),
            topLeft = Offset(0f, yTop),
            size = Size(size.width - 1f, rowHeight),
        )
        drawRect(
            color = SciFiEditorColors.CyanAccent,
            topLeft = Offset(0f, yTop + 2f),
            size = Size(2.5f, (rowHeight - 4f).coerceAtLeast(4f)),
        )
    }
    if (isError) {
        drawCircle(
            color = SciFiEditorColors.Crimson,
            radius = 3f,
            center = Offset(7f, yTop + rowHeight / 2f),
        )
    }
    val label = lineNum.toString()
    val layout = textMeasurer.measure(label, style = gutterStyle)
    val xPos = (size.width - layout.size.width - 8f).coerceAtLeast(10f)
    val textColor = when {
        isError -> SciFiEditorColors.Crimson
        isActive -> SciFiEditorColors.CyanAccent
        else -> SciFiEditorColors.TextMuted.copy(alpha = 0.72f)
    }
    drawText(
        textLayoutResult = layout,
        color = textColor,
        topLeft = Offset(xPos, yTop + ((rowHeight - layout.size.height) / 2f)),
    )
}

@Composable
private fun SciFiTelemetryStrip(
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
        hasErrors -> SciFiEditorColors.Crimson
        hasWarnings -> SciFiEditorColors.Amber
        else -> SciFiEditorColors.Emerald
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
            .background(SciFiEditorColors.HudSurface)
            .border(1.dp, statusColor.copy(alpha = 0.28f), RoundedCornerShape(10.dp))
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
                color = SciFiEditorColors.CyanAccent.copy(alpha = 0.9f),
                fontFamily = FontFamily.Monospace,
                fontSize = 10.sp,
            )
            MiniToggleChip(label = "WRAP", active = wordWrap, onClick = onToggleWordWrap)
            MiniToggleChip(label = "A-", active = false, onClick = { onFontSizeDelta(-1f) })
            MiniToggleChip(label = "${fontSizeSp.toInt()}", active = false, onClick = { onFontSizeDelta(1f) })
        }

        if (expanded && syntaxIssues.size > 1) {
            Spacer(modifier = Modifier.height(4.dp))
            syntaxIssues.drop(1).take(6).forEach { issue ->
                Text(
                    text = "L${issue.line}: ${issue.message}",
                    color = SciFiEditorColors.TextPrimary.copy(alpha = 0.88f),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 10.5.sp,
                )
            }
        }
    }
}

@Composable
private fun MiniToggleChip(
    label: String,
    active: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(if (active) SciFiEditorColors.CyanAccent.copy(alpha = 0.2f) else SciFiEditorColors.HudElevated)
            .border(
                1.dp,
                if (active) SciFiEditorColors.CyanAccent.copy(alpha = 0.55f) else SciFiEditorColors.HudBorder,
                RoundedCornerShape(6.dp),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        Text(
            text = label,
            color = if (active) SciFiEditorColors.CyanAccent else SciFiEditorColors.TextPrimary,
            fontFamily = FontFamily.Monospace,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

private fun computeLineStartOffsets(text: String): IntArray {
    var lines = 1
    for (i in text.indices) {
        if (text[i] == '\n') lines++
    }
    val starts = IntArray(lines)
    starts[0] = 0
    var idx = 1
    for (i in text.indices) {
        if (text[i] == '\n' && idx < lines) {
            starts[idx++] = i + 1
        }
    }
    return starts
}

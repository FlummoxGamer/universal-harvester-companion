package app.harvester.companion.settings.addons.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.harvester.companion.userscript.UserscriptSyntaxChecker

@Composable
internal fun UserscriptSciFiCodeArea(
    palette: EditorPalette,
    value: TextFieldValue,
    highlightedText: AnnotatedString?,
    onValueChange: (TextFieldValue) -> Unit,
    placeholder: String,
    fontSizeSp: Float,
    wordWrap: Boolean,
    syntaxIssues: List<UserscriptSyntaxChecker.SyntaxIssue>,
    vScroll: ScrollState,
    cursorLine: Int,
    cursorCol: Int,
    startLineNumber: Int,
    windowLineCount: Int,
    totalLineCount: Int,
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

    val digits = totalLineCount.coerceAtLeast(1).toString().length.coerceAtLeast(2)
    val gutterWidth = (digits * (fontSizeSp * 0.62f) + 22f).dp

    val errorLines = remember(syntaxIssues) {
        syntaxIssues.filter { it.severity == UserscriptSyntaxChecker.Severity.ERROR }
            .map { it.line }
            .toSet()
    }

    val lineStartOffsets = remember(value.text, wordWrap) {
        if (!wordWrap) IntArray(0)
        else UserscriptDocumentWindowController.computeLineStarts(value.text)
    }

    val visualTransformation = remember(highlightedText) {
        PreHighlightedVisualTransformation(highlightedText)
    }

    val localCursorLineIdx = (cursorLine - startLineNumber).coerceIn(0, (windowLineCount - 1).coerceAtLeast(0))

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        EditorTelemetryStrip(
            palette = palette,
            syntaxIssues = syntaxIssues,
            cursorLine = cursorLine,
            cursorCol = cursorCol,
            lineCount = totalLineCount,
            fontSizeSp = fontSizeSp,
            wordWrap = wordWrap,
            expanded = showAllIssues,
            onToggleExpanded = { showAllIssues = !showAllIssues },
            onFontSizeDelta = onFontSizeDelta,
            onToggleWordWrap = onToggleWordWrap,
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(RoundedCornerShape(14.dp))
                .background(palette.canvasBg)
                .border(1.dp, palette.hudBorder, RoundedCornerShape(14.dp)),
        ) {
            val gutterStyle = TextStyle(
                fontFamily = FontFamily.Monospace,
                fontSize = (fontSizeSp - 1.2f).coerceAtLeast(9.5f).sp,
                lineHeight = codeLineHeight,
            )

            Canvas(
                modifier = Modifier
                    .width(gutterWidth)
                    .fillMaxHeight()
                    .background(palette.gutterBg)
                    .clipToBounds(),
            ) {
                drawLine(
                    color = palette.hudBorder,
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
                        val lineNum = startLineNumber + idx
                        drawGutterRow(
                            palette = palette,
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
                    val firstIdx = ((scrollOffset - verticalPadPx) / lineHeightPx).toInt().coerceAtLeast(0)
                    val visibleRows = (size.height / lineHeightPx).toInt() + 3
                    val lastIdx = (firstIdx + visibleRows).coerceAtMost((windowLineCount - 1).coerceAtLeast(0))

                    for (idx in firstIdx..lastIdx) {
                        val lineNum = startLineNumber + idx
                        val yTop = verticalPadPx + (idx * lineHeightPx) - scrollOffset
                        if (yTop + lineHeightPx < 0f || yTop > size.height) continue
                        drawGutterRow(
                            palette = palette,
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

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
            ) {
                Canvas(modifier = Modifier.fillMaxSize().clipToBounds()) {
                    val scrollOffset = vScroll.value.toFloat()
                    val layout = textLayout
                    val activeTop: Float
                    val activeHeight: Float
                    if (wordWrap && layout != null && localCursorLineIdx in lineStartOffsets.indices) {
                        val off = value.selection.start.coerceIn(0, layout.layoutInput.text.length)
                        val vLine = layout.getLineForOffset(off)
                        activeTop = verticalPadPx + layout.getLineTop(vLine) - scrollOffset
                        activeHeight = (layout.getLineBottom(vLine) - layout.getLineTop(vLine)).coerceAtLeast(lineHeightPx)
                    } else {
                        activeTop = verticalPadPx + (localCursorLineIdx * lineHeightPx) - scrollOffset
                        activeHeight = lineHeightPx
                    }
                    if (activeTop + activeHeight >= 0f && activeTop <= size.height) {
                        drawRect(
                            color = palette.activeLineBg,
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
                            color = palette.textMuted.copy(alpha = 0.55f),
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
                            color = palette.textPrimary,
                            fontFamily = FontFamily.Monospace,
                            fontSize = codeFontSize,
                            lineHeight = codeLineHeight,
                        ),
                        cursorBrush = SolidColor(palette.accent),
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
    palette: EditorPalette,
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
            color = palette.accent.copy(alpha = 0.12f),
            topLeft = Offset(0f, yTop),
            size = Size(size.width - 1f, rowHeight),
        )
        drawRect(
            color = palette.accent,
            topLeft = Offset(0f, yTop + 2f),
            size = Size(2.5f, (rowHeight - 4f).coerceAtLeast(4f)),
        )
    }
    if (isError) {
        drawCircle(
            color = palette.errorColor,
            radius = 3f,
            center = Offset(7f, yTop + rowHeight / 2f),
        )
    }
    val label = lineNum.toString()
    val layout = textMeasurer.measure(label, style = gutterStyle)
    val xPos = (size.width - layout.size.width - 8f).coerceAtLeast(10f)
    val textColor = when {
        isError -> palette.errorColor
        isActive -> palette.accent
        else -> palette.textMuted.copy(alpha = 0.72f)
    }
    drawText(
        textLayoutResult = layout,
        color = textColor,
        topLeft = Offset(xPos, yTop + ((rowHeight - layout.size.height) / 2f)),
    )
}

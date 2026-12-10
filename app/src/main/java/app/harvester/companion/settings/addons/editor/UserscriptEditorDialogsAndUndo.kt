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
import app.harvester.companion.theme.uhIconPainter
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import app.harvester.companion.theme.UHTheme

// --- Section: UserscriptEditorDialogHost ---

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
            painter = uhIconPainter(iconRes),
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

// --- Section: UserscriptEditorUndoManager ---

internal data class EditorSymbol(
    val label: String,
    val insert: String,
    val closing: String = "",
    val cursorOffsetFromInsert: Int = insert.length,
)

internal class UserscriptEditorUndoManager(initial: TextFieldValue) {
    private val undoStack = ArrayDeque<TextFieldValue>()
    private val redoStack = ArrayDeque<TextFieldValue>()
    private var lastPushMs: Long = 0L

    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()

    private var lastCommitted: TextFieldValue = initial

    fun recordChange(previous: TextFieldValue, next: TextFieldValue, forceBreak: Boolean = false) {
        if (previous.text == next.text) return
        val now = System.currentTimeMillis()
        val delta = kotlin.math.abs(next.text.length - previous.text.length)
        val shouldPush = forceBreak ||
            undoStack.isEmpty() ||
            delta > 1 ||
            (now - lastPushMs) > COALESCE_MS ||
            next.text.contains('\n') && !previous.text.contains('\n')

        if (shouldPush) {
            val cap = if (previous.text.length > LARGE_BUFFER_THRESHOLD) LARGE_MAX_HISTORY else MAX_HISTORY
            undoStack.addLast(previous)
            while (undoStack.size > cap) undoStack.removeFirst()
            lastPushMs = now
        }
        redoStack.clear()
        lastCommitted = next
    }

    fun undo(current: TextFieldValue): TextFieldValue? {
        if (undoStack.isEmpty()) return null
        val prev = undoStack.removeLast()
        val cap = if (current.text.length > LARGE_BUFFER_THRESHOLD) LARGE_MAX_HISTORY else MAX_HISTORY
        redoStack.addLast(current)
        while (redoStack.size > cap) redoStack.removeFirst()
        lastCommitted = prev
        return prev
    }

    fun redo(current: TextFieldValue): TextFieldValue? {
        if (redoStack.isEmpty()) return null
        val next = redoStack.removeLast()
        val cap = if (current.text.length > LARGE_BUFFER_THRESHOLD) LARGE_MAX_HISTORY else MAX_HISTORY
        undoStack.addLast(current)
        while (undoStack.size > cap) undoStack.removeFirst()
        lastCommitted = next
        return next
    }

    fun reset(value: TextFieldValue) {
        undoStack.clear()
        redoStack.clear()
        lastCommitted = value
        lastPushMs = 0L
    }

    companion object {
        private const val MAX_HISTORY = 100
        private const val LARGE_MAX_HISTORY = 24
        private const val LARGE_BUFFER_THRESHOLD = 32_000
        private const val COALESCE_MS = 450L
    }
}

internal object UserscriptSmartEdit {

    private val AUTO_CLOSE_PAIRS = mapOf(
        '{' to '}',
        '(' to ')',
        '[' to ']',
        '"' to '"',
        '\'' to '\'',
        '`' to '`',
    )

    /**
     * Applies smart auto-indent on Enter and auto-closing for brackets/quotes
     * without interfering with multi-character pastes or deletions.
     */
    fun apply(previous: TextFieldValue, incoming: TextFieldValue): TextFieldValue {
        if (incoming.text.length != previous.text.length + 1) return incoming
        val cursor = incoming.selection.start
        if (!incoming.selection.collapsed || cursor <= 0 || cursor > incoming.text.length) return incoming

        val inserted = incoming.text[cursor - 1]
        val beforeInsert = incoming.text.substring(0, cursor - 1)
        val afterInsert = incoming.text.substring(cursor)

        // Ensure edit really was a single-char insertion at cursor-1
        if (beforeInsert + afterInsert != previous.text) return incoming

        if (inserted == '\n') {
            return applyAutoIndent(beforeInsert, afterInsert)
        }

        val closing = AUTO_CLOSE_PAIRS[inserted] ?: return incoming
        val nextChar = afterInsert.firstOrNull()
        val canAutoClose = nextChar == null ||
            nextChar.isWhitespace() ||
            nextChar == ')' || nextChar == ']' || nextChar == '}' || nextChar == ',' || nextChar == ';'
        if (!canAutoClose) return incoming

        // Avoid doubling quotes right after an identifier char (e.g. don't -> don't')
        if ((inserted == '\'' || inserted == '"') && beforeInsert.lastOrNull()?.isLetterOrDigit() == true) {
            return incoming
        }

        val newText = beforeInsert + inserted + closing + afterInsert
        return TextFieldValue(
            text = newText,
            selection = TextRange(cursor),
        )
    }

    private fun applyAutoIndent(before: String, after: String): TextFieldValue {
        val lineStart = before.lastIndexOf('\n') + 1
        val currentLine = before.substring(lineStart)
        val baseIndent = buildString {
            for (ch in currentLine) {
                if (ch == ' ' || ch == '\t') append(ch) else break
            }
        }
        val trimmedLine = currentLine.trimEnd()
        val lastChar = trimmedLine.lastOrNull()
        val opensBlock = lastChar == '{' || lastChar == '(' || lastChar == '['
        val nextChar = after.firstOrNull()

        return if (opensBlock && (nextChar == '}' || nextChar == ')' || nextChar == ']')) {
            val innerIndent = "$baseIndent  "
            val insertion = "\n$innerIndent\n$baseIndent"
            val newText = before + insertion + after
            val newCursor = before.length + 1 + innerIndent.length
            TextFieldValue(text = newText, selection = TextRange(newCursor))
        } else {
            val indent = if (opensBlock) "$baseIndent  " else baseIndent
            val newText = before + "\n" + indent + after
            val newCursor = before.length + 1 + indent.length
            TextFieldValue(text = newText, selection = TextRange(newCursor))
        }
    }

    fun insertSymbol(current: TextFieldValue, symbol: EditorSymbol): TextFieldValue {
        val text = current.text
        val start = current.selection.min.coerceIn(0, text.length)
        val end = current.selection.max.coerceIn(start, text.length)
        val selected = text.substring(start, end)

        return if (selected.isNotEmpty() && symbol.closing.isNotEmpty()) {
            val wrapped = symbol.insert + selected + symbol.closing
            val newText = text.substring(0, start) + wrapped + text.substring(end)
            val newStart = start + symbol.insert.length
            TextFieldValue(newText, TextRange(newStart, newStart + selected.length))
        } else {
            val payload = symbol.insert + symbol.closing
            val newText = text.substring(0, start) + payload + text.substring(end)
            val newCursor = (start + symbol.cursorOffsetFromInsert).coerceIn(0, newText.length)
            TextFieldValue(newText, TextRange(newCursor))
        }
    }

    fun computeCursorLineCol(text: String, offset: Int): Pair<Int, Int> {
        val safe = offset.coerceIn(0, text.length)
        var line = 1
        var col = 1
        for (i in 0 until safe) {
            if (text[i] == '\n') {
                line++
                col = 1
            } else {
                col++
            }
        }
        return line to col
    }

    fun offsetForLine(text: String, targetLine: Int): Int {
        if (targetLine <= 1) return 0
        var line = 1
        for (i in text.indices) {
            if (text[i] == '\n') {
                line++
                if (line == targetLine) return (i + 1).coerceAtMost(text.length)
            }
        }
        return text.length
    }

    fun countLinesFast(text: String): Int {
        var count = 1
        for (i in text.indices) {
            if (text[i] == '\n') count++
        }
        return count
    }
}

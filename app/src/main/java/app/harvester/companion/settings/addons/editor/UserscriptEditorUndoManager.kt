package app.harvester.companion.settings.addons.editor

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue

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

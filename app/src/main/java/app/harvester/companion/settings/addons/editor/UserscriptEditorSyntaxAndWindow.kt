package app.harvester.companion.settings.addons.editor

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation

// --- Section: UserscriptSyntaxHighlighter ---

internal object UserscriptSyntaxHighlighter {

    private const val MAX_HIGHLIGHT_CHARS = 70_000

    private val KEYWORDS = hashSetOf(
        "async", "await", "break", "case", "catch", "class", "const", "continue",
        "debugger", "default", "delete", "do", "else", "export", "extends",
        "false", "finally", "for", "from", "function", "if", "import", "in",
        "instanceof", "let", "new", "null", "of", "return", "static", "super",
        "switch", "this", "throw", "true", "try", "typeof", "undefined", "var",
        "void", "while", "with", "yield",
    )

    private val BUILTINS = hashSetOf(
        "window", "document", "console", "navigator", "location", "history",
        "localStorage", "sessionStorage", "fetch", "Promise", "Array", "Object",
        "Map", "Set", "RegExp", "JSON", "Math", "Date", "MutationObserver",
        "URL", "URLSearchParams", "CustomEvent", "Event", "unsafeWindow", "GM",
        "GM_info", "GM_getValue", "GM_setValue", "GM_deleteValue", "GM_listValues",
        "GM_addStyle", "GM_addElement", "GM_xmlhttpRequest", "GM_openInTab",
        "GM_notification", "GM_setClipboard", "GM_registerMenuCommand",
        "GM_unregisterMenuCommand", "GM_getResourceText", "GM_getResourceURL",
        "GM_download", "GM_cookie", "GM_log", "cloneInto", "exportFunction",
    )

    fun highlight(
        code: String,
        palette: EditorPalette,
        matches: List<IntRange> = emptyList(),
        activeMatchIndex: Int = -1,
    ): AnnotatedString {
        if (code.isEmpty()) return AnnotatedString("")
        val limit = code.length.coerceAtMost(MAX_HIGHLIGHT_CHARS)

        val keywordStyle = SpanStyle(color = palette.tokenKeyword, fontWeight = FontWeight.SemiBold)
        val stringStyle = SpanStyle(color = palette.tokenString)
        val commentStyle = SpanStyle(color = palette.tokenComment, fontStyle = FontStyle.Italic)
        val numberStyle = SpanStyle(color = palette.tokenNumber)
        val builtinStyle = SpanStyle(color = palette.tokenBuiltin)
        val metaBannerStyle = SpanStyle(color = palette.tokenMetaBanner, fontWeight = FontWeight.Bold)
        val metaKeyStyle = SpanStyle(color = palette.tokenMetaKey, fontWeight = FontWeight.SemiBold)
        val metaValStyle = SpanStyle(color = palette.tokenMetaVal)
        val operatorStyle = SpanStyle(color = palette.tokenOperator)
        val matchStyle = SpanStyle(background = palette.matchBg)
        val activeMatchStyle = SpanStyle(background = palette.activeMatchBg, color = palette.activeMatchText)

        return buildAnnotatedString {
            append(code)
            var i = 0
            var inMetaBlock = false

            while (i < limit) {
                val c = code[i]

                if (c == '/' && i + 1 < limit && code[i + 1] == '/') {
                    val lineEnd = findLineEnd(code, i, limit)
                    val lineSlice = code.substring(i, lineEnd)
                    val trimmed = lineSlice.trim()
                    when {
                        trimmed == "// ==UserScript==" -> {
                            inMetaBlock = true
                            addStyle(metaBannerStyle, i, lineEnd)
                        }
                        trimmed == "// ==/UserScript==" -> {
                            inMetaBlock = false
                            addStyle(metaBannerStyle, i, lineEnd)
                        }
                        inMetaBlock -> {
                            val atIdx = lineSlice.indexOf('@')
                            if (atIdx >= 0) {
                                val keyStart = i + atIdx
                                var keyEnd = keyStart + 1
                                while (keyEnd < lineEnd && !code[keyEnd].isWhitespace()) keyEnd++
                                addStyle(commentStyle, i, keyStart)
                                addStyle(metaKeyStyle, keyStart, keyEnd)
                                if (keyEnd < lineEnd) {
                                    addStyle(metaValStyle, keyEnd, lineEnd)
                                }
                            } else {
                                addStyle(commentStyle, i, lineEnd)
                            }
                        }
                        else -> addStyle(commentStyle, i, lineEnd)
                    }
                    i = lineEnd
                    continue
                }

                if (c == '/' && i + 1 < limit && code[i + 1] == '*') {
                    val end = code.indexOf("*/", i + 2)
                    val stop = if (end in 0 until limit) (end + 2).coerceAtMost(limit) else limit
                    addStyle(commentStyle, i, stop)
                    i = stop
                    continue
                }

                if (c == '"' || c == '\'' || c == '`') {
                    val start = i
                    i++
                    while (i < limit) {
                        val ch = code[i]
                        if (ch == '\\') {
                            i = (i + 2).coerceAtMost(limit)
                            continue
                        }
                        if (ch == c) {
                            i++
                            break
                        }
                        if (ch == '\n' && c != '`') break
                        i++
                    }
                    addStyle(stringStyle, start, i)
                    continue
                }

                if (c.isDigit()) {
                    val start = i
                    i++
                    while (i < limit && (code[i].isLetterOrDigit() || code[i] == '.' || code[i] == '_')) {
                        i++
                    }
                    addStyle(numberStyle, start, i)
                    continue
                }

                if (isIdentStart(c)) {
                    val start = i
                    i++
                    while (i < limit && isIdentPart(code[i])) i++
                    val word = code.substring(start, i)
                    when {
                        word in KEYWORDS -> addStyle(keywordStyle, start, i)
                        word in BUILTINS || word.startsWith("GM_") -> addStyle(builtinStyle, start, i)
                    }
                    continue
                }

                if (c == '{' || c == '}' || c == '(' || c == ')' || c == '[' || c == ']' ||
                    c == '=' || c == '>' || c == '<' || c == '!' || c == '&' || c == '|' || c == ';'
                ) {
                    addStyle(operatorStyle, i, i + 1)
                }
                i++
            }

            matches.forEachIndexed { idx, range ->
                val s = range.first.coerceIn(0, code.length)
                val e = (range.last + 1).coerceIn(s, code.length)
                if (e > s) {
                    addStyle(if (idx == activeMatchIndex) activeMatchStyle else matchStyle, s, e)
                }
            }
        }
    }

    private fun findLineEnd(code: String, from: Int, limit: Int): Int {
        var idx = from
        while (idx < limit && code[idx] != '\n') idx++
        return idx
    }

    private fun isIdentStart(c: Char): Boolean =
        c == '_' || c == '$' || (c in 'a'..'z') || (c in 'A'..'Z')

    private fun isIdentPart(c: Char): Boolean =
        isIdentStart(c) || (c in '0'..'9')
}

/**
 * Zero-cost visual transformation backed by an asynchronously pre-highlighted AnnotatedString.
 */
internal class PreHighlightedVisualTransformation(
    private val preHighlighted: AnnotatedString?,
) : VisualTransformation {

    override fun filter(text: AnnotatedString): TransformedText {
        val result = if (preHighlighted != null && preHighlighted.text == text.text) {
            preHighlighted
        } else {
            text
        }
        return TransformedText(result, OffsetMapping.Identity)
    }
}

// --- Section: UserscriptDocumentWindowController ---

internal data class EditorDocumentWindow(
    val windowIndex: Int,
    val windowCount: Int,
    val startLine1Based: Int,
    val endLine1Based: Int,
    val totalLines: Int,
    val globalStartOffset: Int,
    val globalEndOffsetExclusive: Int,
    val windowText: String,
    val isPaged: Boolean,
)

internal data class WindowMatchSlice(
    val localMatches: List<IntRange>,
    val activeLocalIndex: Int,
)

/**
 * Slices huge userscripts (e.g. 13k+ lines) into fast 300-line editable windows so Compose
 * text layout and editing remain smooth while preserving global line numbers, full-file
 * search/replace, and zero-loss round-trip saving.
 */
internal object UserscriptDocumentWindowController {

    const val WINDOW_LINES = 300
    private const val PAGED_THRESHOLD_LINES = 360
    private const val PAGED_THRESHOLD_CHARS = 24_000

    fun shouldUsePaging(text: String, lineStarts: IntArray = computeLineStarts(text)): Boolean {
        return lineStarts.size > PAGED_THRESHOLD_LINES || text.length > PAGED_THRESHOLD_CHARS
    }

    fun computeLineStarts(text: String): IntArray {
        var count = 1
        for (i in text.indices) {
            if (text[i] == '\n') count++
        }
        val starts = IntArray(count)
        starts[0] = 0
        var idx = 1
        for (i in text.indices) {
            if (text[i] == '\n' && idx < count) {
                starts[idx++] = i + 1
            }
        }
        return starts
    }

    fun sliceWindow(fullText: String, requestedWindowIdx: Int): EditorDocumentWindow {
        val lineStarts = computeLineStarts(fullText)
        val totalLines = lineStarts.size
        if (!shouldUsePaging(fullText, lineStarts)) {
            return EditorDocumentWindow(
                windowIndex = 0,
                windowCount = 1,
                startLine1Based = 1,
                endLine1Based = totalLines,
                totalLines = totalLines,
                globalStartOffset = 0,
                globalEndOffsetExclusive = fullText.length,
                windowText = fullText,
                isPaged = false,
            )
        }

        val windowCount = ((totalLines + WINDOW_LINES - 1) / WINDOW_LINES).coerceAtLeast(1)
        val safeIdx = requestedWindowIdx.coerceIn(0, windowCount - 1)
        val firstLineIdx = safeIdx * WINDOW_LINES
        val nextWindowLineIdx = ((safeIdx + 1) * WINDOW_LINES).coerceAtMost(totalLines)

        val globalStart = lineStarts[firstLineIdx]
        val globalEnd = if (nextWindowLineIdx < totalLines) {
            // Exclude trailing '\n' right before the next window starts so joining preserves exact newlines.
            (lineStarts[nextWindowLineIdx] - 1).coerceAtLeast(globalStart)
        } else {
            fullText.length
        }

        return EditorDocumentWindow(
            windowIndex = safeIdx,
            windowCount = windowCount,
            startLine1Based = firstLineIdx + 1,
            endLine1Based = nextWindowLineIdx,
            totalLines = totalLines,
            globalStartOffset = globalStart,
            globalEndOffsetExclusive = globalEnd,
            windowText = fullText.substring(globalStart, globalEnd),
            isPaged = true,
        )
    }

    fun spliceWindowEdit(
        fullText: String,
        window: EditorDocumentWindow,
        editedWindowText: String,
    ): String {
        if (!window.isPaged) return editedWindowText
        if (editedWindowText == window.windowText) return fullText
        val start = window.globalStartOffset.coerceIn(0, fullText.length)
        val end = window.globalEndOffsetExclusive.coerceIn(start, fullText.length)
        return buildString(fullText.length - (end - start) + editedWindowText.length) {
            append(fullText, 0, start)
            append(editedWindowText)
            append(fullText, end, fullText.length)
        }
    }

    fun locateLine(fullText: String, targetLine1Based: Int): Pair<Int, Int> {
        val lineStarts = computeLineStarts(fullText)
        val clampedLineIdx = (targetLine1Based - 1).coerceIn(0, lineStarts.lastIndex)
        if (!shouldUsePaging(fullText, lineStarts)) {
            return 0 to lineStarts[clampedLineIdx]
        }
        val windowIdx = clampedLineIdx / WINDOW_LINES
        val windowFirstLineIdx = windowIdx * WINDOW_LINES
        val localOffset = (lineStarts[clampedLineIdx] - lineStarts[windowFirstLineIdx]).coerceAtLeast(0)
        return windowIdx to localOffset
    }

    fun locateGlobalOffset(fullText: String, globalOffset: Int): Pair<Int, Int> {
        val safeGlobal = globalOffset.coerceIn(0, fullText.length)
        val lineStarts = computeLineStarts(fullText)
        if (!shouldUsePaging(fullText, lineStarts)) {
            return 0 to safeGlobal
        }
        var lineIdx = 0
        var lo = 0
        var hi = lineStarts.lastIndex
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (lineStarts[mid] <= safeGlobal) {
                lineIdx = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        val windowIdx = lineIdx / WINDOW_LINES
        val windowFirstLineIdx = windowIdx * WINDOW_LINES
        val localOffset = (safeGlobal - lineStarts[windowFirstLineIdx]).coerceAtLeast(0)
        return windowIdx to localOffset
    }

    fun mapMatchesToWindow(
        globalMatches: List<IntRange>,
        activeGlobalIndex: Int,
        windowStartOffset: Int,
        windowLength: Int,
    ): WindowMatchSlice {
        if (globalMatches.isEmpty() || windowLength <= 0) {
            return WindowMatchSlice(emptyList(), -1)
        }
        val windowEnd = windowStartOffset + windowLength
        val local = ArrayList<IntRange>()
        var localActive = -1
        for (i in globalMatches.indices) {
            val r = globalMatches[i]
            if (r.last < windowStartOffset) continue
            if (r.first >= windowEnd) break
            val ls = (r.first - windowStartOffset).coerceIn(0, windowLength)
            val le = (r.last - windowStartOffset).coerceIn(ls, windowLength - 1)
            if (i == activeGlobalIndex) localActive = local.size
            local.add(ls..le)
        }
        return WindowMatchSlice(local, localActive)
    }

    fun replaceSingleMatch(
        fullText: String,
        range: IntRange,
        replacement: String,
    ): Triple<String, EditorDocumentWindow, Int> {
        val replaced = fullText.substring(0, range.first) + replacement + fullText.substring(range.last + 1)
        val globalCursor = (range.first + replacement.length).coerceAtMost(replaced.length)
        val (wIdx, localCursor) = locateGlobalOffset(replaced, globalCursor)
        val nextWindow = sliceWindow(replaced, wIdx)
        return Triple(replaced, nextWindow, localCursor.coerceIn(0, nextWindow.windowText.length))
    }

    fun replaceAllMatches(
        fullText: String,
        matches: List<IntRange>,
        replacement: String,
        preferredWindowIdx: Int,
    ): Pair<String, EditorDocumentWindow> {
        val sb = StringBuilder(fullText.length)
        var cursor = 0
        for (r in matches) {
            sb.append(fullText, cursor, r.first)
            sb.append(replacement)
            cursor = r.last + 1
        }
        sb.append(fullText, cursor, fullText.length)
        val replaced = sb.toString()
        return replaced to sliceWindow(replaced, preferredWindowIdx)
    }
}

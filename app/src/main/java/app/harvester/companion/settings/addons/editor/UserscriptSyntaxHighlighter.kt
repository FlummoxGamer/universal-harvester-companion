package app.harvester.companion.settings.addons.editor

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation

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

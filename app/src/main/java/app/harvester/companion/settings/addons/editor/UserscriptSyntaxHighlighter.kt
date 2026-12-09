package app.harvester.companion.settings.addons.editor

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation

internal object SciFiEditorColors {
    val CanvasBg = Color(0xFF070B14)
    val GutterBg = Color(0xFF0B1120)
    val HudSurface = Color(0xFF0D1526)
    val HudElevated = Color(0xFF131F38)
    val HudBorder = Color(0xFF1E3A5F)
    val CyanAccent = Color(0xFF22D3EE)
    val IndigoAccent = Color(0xFF818CF8)
    val Emerald = Color(0xFF34D399)
    val Amber = Color(0xFFFBBF24)
    val Crimson = Color(0xFFFB7185)
    val TextPrimary = Color(0xFFE2E8F0)
    val TextMuted = Color(0xFF64748B)
    val ActiveLineBg = Color(0xFF16243D)

    val TokenKeyword = Color(0xFFC084FC)
    val TokenString = Color(0xFF34D399)
    val TokenComment = Color(0xFF64748B)
    val TokenNumber = Color(0xFFFBBF24)
    val TokenBuiltin = Color(0xFF38BDF8)
    val TokenMetaBanner = Color(0xFF22D3EE)
    val TokenMetaKey = Color(0xFF818CF8)
    val TokenMetaVal = Color(0xFF6EE7B7)
    val TokenOperator = Color(0xFF94A3B8)
    val MatchBg = Color(0x55FBBF24)
    val ActiveMatchBg = Color(0xAA22D3EE)
}

internal object UserscriptSyntaxHighlighter {

    private const val MAX_HIGHLIGHT_CHARS = 45_000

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
        "GM_addStyle", "GM_xmlhttpRequest", "GM_openInTab", "GM_notification",
        "GM_setClipboard", "GM_registerMenuCommand", "GM_unregisterMenuCommand",
        "GM_getResourceText", "GM_getResourceURL", "GM_log",
    )

    private val keywordStyle = SpanStyle(color = SciFiEditorColors.TokenKeyword, fontWeight = FontWeight.SemiBold)
    private val stringStyle = SpanStyle(color = SciFiEditorColors.TokenString)
    private val commentStyle = SpanStyle(color = SciFiEditorColors.TokenComment, fontStyle = FontStyle.Italic)
    private val numberStyle = SpanStyle(color = SciFiEditorColors.TokenNumber)
    private val builtinStyle = SpanStyle(color = SciFiEditorColors.TokenBuiltin)
    private val metaBannerStyle = SpanStyle(color = SciFiEditorColors.TokenMetaBanner, fontWeight = FontWeight.Bold)
    private val metaKeyStyle = SpanStyle(color = SciFiEditorColors.TokenMetaKey, fontWeight = FontWeight.SemiBold)
    private val metaValStyle = SpanStyle(color = SciFiEditorColors.TokenMetaVal)
    private val operatorStyle = SpanStyle(color = SciFiEditorColors.TokenOperator)
    private val matchStyle = SpanStyle(background = SciFiEditorColors.MatchBg)
    private val activeMatchStyle = SpanStyle(background = SciFiEditorColors.ActiveMatchBg, color = Color(0xFF04101B))

    fun highlight(
        code: String,
        matches: List<IntRange> = emptyList(),
        activeMatchIndex: Int = -1,
    ): AnnotatedString {
        if (code.isEmpty()) return AnnotatedString("")
        val limit = code.length.coerceAtMost(MAX_HIGHLIGHT_CHARS)

        return buildAnnotatedString {
            append(code)
            var i = 0
            var inMetaBlock = false

            while (i < limit) {
                val c = code[i]

                // Line comment or UserScript metadata line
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

                // Block comment
                if (c == '/' && i + 1 < limit && code[i + 1] == '*') {
                    val end = code.indexOf("*/", i + 2)
                    val stop = if (end in 0 until limit) (end + 2).coerceAtMost(limit) else limit
                    addStyle(commentStyle, i, stop)
                    i = stop
                    continue
                }

                // String / template literals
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

                // Numbers
                if (c.isDigit()) {
                    val start = i
                    i++
                    while (i < limit && (code[i].isLetterOrDigit() || code[i] == '.' || code[i] == '_')) {
                        i++
                    }
                    addStyle(numberStyle, start, i)
                    continue
                }

                // Identifiers / keywords / builtins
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

                // Punctuation & operators
                if (c == '{' || c == '}' || c == '(' || c == ')' || c == '[' || c == ']' ||
                    c == '=' || c == '>' || c == '<' || c == '!' || c == '&' || c == '|' || c == ';'
                ) {
                    addStyle(operatorStyle, i, i + 1)
                }
                i++
            }

            // Overlay search match highlights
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

internal class UserscriptVisualTransformation(
    private val matches: List<IntRange>,
    private val activeMatchIndex: Int,
) : VisualTransformation {

    private var cachedRaw: String? = null
    private var cachedResult: AnnotatedString? = null

    override fun filter(text: AnnotatedString): TransformedText {
        val raw = text.text
        val highlighted = if (cachedRaw === raw && cachedResult != null) {
            cachedResult!!
        } else {
            UserscriptSyntaxHighlighter.highlight(raw, matches, activeMatchIndex).also {
                cachedRaw = raw
                cachedResult = it
            }
        }
        return TransformedText(highlighted, OffsetMapping.Identity)
    }
}

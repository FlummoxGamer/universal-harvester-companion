package app.harvester.companion.userscript

/**
 * Lightweight live validator for userscript metadata headers and JavaScript
 * delimiter/comment/string integrity inside the built-in editor.
 */
object UserscriptSyntaxChecker {

    enum class Severity { ERROR, WARNING }

    data class SyntaxIssue(
        val line: Int,
        val severity: Severity,
        val message: String,
    )

    private data class OpenToken(val ch: Char, val line: Int)

    fun analyze(source: String): List<SyntaxIssue> {
        val issues = mutableListOf<SyntaxIssue>()
        if (source.isBlank()) {
            issues += SyntaxIssue(1, Severity.ERROR, "Script is empty")
            return issues
        }

        // 1. Metadata header checks
        val hasStart = source.contains("==UserScript==")
        val hasEnd = source.contains("==/UserScript==")
        if (!hasStart || !hasEnd) {
            issues += SyntaxIssue(1, Severity.WARNING, "Missing ==UserScript== / ==/UserScript== metadata block")
        } else {
            val block = source.substringAfter("==UserScript==").substringBefore("==/UserScript==")
            val hasName = Regex("""^\s*//\s*@name\s+\S+""", RegexOption.MULTILINE).containsMatchIn(block)
            val hasPattern = Regex("""^\s*//\s*@(match|include)\s+\S+""", RegexOption.MULTILINE).containsMatchIn(block)
            if (!hasName) {
                issues += SyntaxIssue(1, Severity.WARNING, "Header is missing @name")
            }
            if (!hasPattern) {
                issues += SyntaxIssue(1, Severity.WARNING, "Header has no @match or @include rule")
            }
        }

        // 2. Lexical JavaScript delimiter & literal balance pass (regex-aware)
        val stack = ArrayDeque<OpenToken>()
        var i = 0
        var line = 1
        var inSingle = false
        var inDouble = false
        var inTemplate = false
        var inLineComment = false
        var inBlockComment = false
        var inRegex = false
        var inRegexClass = false
        var canStartRegex = true
        var blockCommentStartLine = 1
        var stringStartLine = 1
        var escaped = false

        val len = source.length
        while (i < len) {
            val c = source[i]
            val next = if (i + 1 < len) source[i + 1] else '\u0000'

            if (c == '\n') {
                if (inSingle || inDouble || inRegex) {
                    if (inSingle || inDouble) {
                        issues += SyntaxIssue(stringStartLine, Severity.ERROR, "Unterminated string literal")
                    }
                    inSingle = false
                    inDouble = false
                    inRegex = false
                    inRegexClass = false
                }
                inLineComment = false
                escaped = false
                canStartRegex = true
                line++
                i++
                continue
            }

            if (inLineComment) {
                i++
                continue
            }

            if (inBlockComment) {
                if (c == '*' && next == '/') {
                    inBlockComment = false
                    i += 2
                    continue
                }
                i++
                continue
            }

            if (inRegex) {
                if (escaped) {
                    escaped = false
                } else if (c == '\\') {
                    escaped = true
                } else if (c == '[') {
                    inRegexClass = true
                } else if (c == ']' && inRegexClass) {
                    inRegexClass = false
                } else if (c == '/' && !inRegexClass) {
                    inRegex = false
                    canStartRegex = false
                }
                i++
                continue
            }

            if (inSingle || inDouble || inTemplate) {
                if (escaped) {
                    escaped = false
                    i++
                    continue
                }
                if (c == '\\') {
                    escaped = true
                    i++
                    continue
                }
                if (inSingle && c == '\'') {
                    inSingle = false
                    canStartRegex = false
                } else if (inDouble && c == '"') {
                    inDouble = false
                    canStartRegex = false
                } else if (inTemplate && c == '`') {
                    inTemplate = false
                    canStartRegex = false
                }
                i++
                continue
            }

            if (c == '/' && next == '/') {
                inLineComment = true
                i += 2
                continue
            }
            if (c == '/' && next == '*') {
                inBlockComment = true
                blockCommentStartLine = line
                i += 2
                continue
            }
            if (c == '/' && canStartRegex) {
                inRegex = true
                inRegexClass = false
                escaped = false
                i++
                continue
            }

            when (c) {
                '\'' -> {
                    inSingle = true
                    stringStartLine = line
                    canStartRegex = false
                }
                '"' -> {
                    inDouble = true
                    stringStartLine = line
                    canStartRegex = false
                }
                '`' -> {
                    inTemplate = true
                    stringStartLine = line
                    canStartRegex = false
                }
                '(', '{', '[' -> {
                    stack.addLast(OpenToken(c, line))
                    canStartRegex = true
                }
                ')', '}', ']' -> {
                    val expected = when (c) {
                        ')' -> '('
                        '}' -> '{'
                        else -> '['
                    }
                    if (stack.isEmpty()) {
                        issues += SyntaxIssue(line, Severity.ERROR, "Unexpected '$c'")
                    } else {
                        val top = stack.last()
                        if (top.ch != expected) {
                            issues += SyntaxIssue(line, Severity.ERROR, "Mismatched '$c' (opened '${top.ch}' on line ${top.line})")
                        } else {
                            stack.removeLast()
                        }
                    }
                    canStartRegex = (c == '}')
                }
                '=', ',', ':', ';', '!', '?', '&', '|', '+', '-', '*', '%', '^', '~', '<', '>' -> {
                    canStartRegex = true
                }
                else -> {
                    if (!c.isWhitespace()) {
                        canStartRegex = false
                    }
                }
            }
            i++
        }

        if (inBlockComment) {
            issues += SyntaxIssue(blockCommentStartLine, Severity.ERROR, "Unclosed block comment /* ... */")
        }
        if (inSingle || inDouble || inTemplate) {
            issues += SyntaxIssue(stringStartLine, Severity.ERROR, "Unclosed string or template literal")
        }
        for (unclosed in stack) {
            issues += SyntaxIssue(unclosed.line, Severity.ERROR, "Unclosed '${unclosed.ch}'")
        }

        return issues.distinctBy { "${it.line}:${it.message}" }.take(8)
    }
}

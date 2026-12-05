package app.harvester.companion.browser.translate

/**
 * Structured HTML anchor batch codec (`<a i=N>text</a>`) that packs multiple DOM segments
 * into a single HTTP translation payload while preserving boundaries across Latin, CJK, and RTL scripts.
 */
internal object HtmlBatchCodec {

    data class UnpackResult(
        val translations: List<String>,
        val matchedCount: Int,
        val totalCount: Int,
    ) {
        val isComplete: Boolean get() = matchedCount == totalCount && totalCount > 0
        val isAcceptable: Boolean get() = matchedCount > 0 && matchedCount >= ((totalCount * 3 + 3) / 4)
    }

    private val ANCHOR_TAG_REGEX = Regex(
        """<a\b[^>]*\bi\s*=\s*["']?(\d+)["']?[^>]*>([\s\S]*?)</a>""",
        RegexOption.IGNORE_CASE,
    )
    private val STRAY_TAG_REGEX = Regex("""<[^>]+>""")
    private val NUMERIC_ENTITY_REGEX = Regex("""&#(\d+);""")
    private val HEX_ENTITY_REGEX = Regex("""&#x([0-9a-fA-F]+);""")

    fun pack(segments: List<String>): String {
        val estimated = segments.sumOf { it.length + 18 }
        val sb = StringBuilder(estimated)
        for (i in segments.indices) {
            if (i > 0) sb.append('\n')
            sb.append("<a i=").append(i).append('>')
            sb.append(escapeHtml(segments[i]))
            sb.append("</a>")
        }
        return sb.toString()
    }

    fun unpack(translatedHtml: String, originals: List<String>): UnpackResult {
        if (originals.isEmpty()) {
            return UnpackResult(emptyList(), 0, 0)
        }
        if (originals.size == 1 && !translatedHtml.contains("<a", ignoreCase = true)) {
            val clean = unescapeHtml(STRAY_TAG_REGEX.replace(translatedHtml, "")).trim()
            return if (clean.isNotEmpty()) {
                UnpackResult(listOf(clean), 1, 1)
            } else {
                UnpackResult(originals, 0, 1)
            }
        }

        val out = originals.toMutableList()
        val matched = HashSet<Int>(originals.size)
        for (match in ANCHOR_TAG_REGEX.findAll(translatedHtml)) {
            val idx = match.groupValues.getOrNull(1)?.toIntOrNull() ?: continue
            if (idx !in originals.indices) continue
            val innerRaw = match.groupValues.getOrNull(2).orEmpty()
            val cleaned = unescapeHtml(STRAY_TAG_REGEX.replace(innerRaw, "")).trim()
            if (cleaned.isNotEmpty()) {
                out[idx] = cleaned
                matched.add(idx)
            }
        }

        if (matched.isEmpty()) {
            val lines = translatedHtml
                .lines()
                .map { unescapeHtml(STRAY_TAG_REGEX.replace(it, "")).trim() }
                .filter { it.isNotEmpty() }
            if (lines.size == originals.size) {
                return UnpackResult(lines, originals.size, originals.size)
            }
        }

        return UnpackResult(
            translations = out,
            matchedCount = matched.size,
            totalCount = originals.size,
        )
    }

    fun escapeHtml(input: String): String {
        val sb = StringBuilder(input.length + 16)
        for (ch in input) {
            when (ch) {
                '&' -> sb.append("&amp;")
                '<' -> sb.append("&lt;")
                '>' -> sb.append("&gt;")
                '\r', '\n' -> sb.append(' ')
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    fun unescapeHtml(input: String): String {
        var result = input
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace("&nbsp;", " ")
        if (result.contains("&#")) {
            result = NUMERIC_ENTITY_REGEX.replace(result) { m ->
                val cp = m.groupValues[1].toIntOrNull()
                if (cp != null && cp in 32..0x10FFFF) String(Character.toChars(cp)) else m.value
            }
            result = HEX_ENTITY_REGEX.replace(result) { m ->
                val cp = m.groupValues[1].toIntOrNull(16)
                if (cp != null && cp in 32..0x10FFFF) String(Character.toChars(cp)) else m.value
            }
        }
        return result
    }
}

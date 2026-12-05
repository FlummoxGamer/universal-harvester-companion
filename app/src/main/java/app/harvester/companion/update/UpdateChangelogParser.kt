package app.harvester.companion.update

internal data class ChangelogSection(
    val title: String,
    val items: List<String>,
)

internal data class ParsedChangelog(
    val bannerNote: String,
    val sections: List<ChangelogSection>,
)

/**
 * Parses release notes formatted either as categorized markdown sections
 * (`### Features & Improvements`, `### Bug Fixes`, `### Performance & Stability`)
 * or flat bullet/commit lines, stripping merge/bump/CI noise and auto-grouping
 * entries cleanly for display in System Update cards and sheets.
 */
internal object UpdateChangelogParser {

    private val NOISE_PREFIX_RE = Regex(
        """^(merge\s+(pull request|branch|tag)|bump\s+version|chore\(release\)|update\s+version(-dev)?\.json|\[skip ci\]|ci:\s*release|release\s+v\d|build\s+\d+\.\d+)""",
        RegexOption.IGNORE_CASE,
    )
    private val COMMIT_SHA_PREFIX_RE = Regex("""^[0-9a-f]{7,12}\s+[-–:]\s*""", RegexOption.IGNORE_CASE)
    private val LEADING_BULLET_RE = Regex("""^([•\-\*]|\d+\.)\s*""")
    private val SECTION_HEADER_RE = Regex("""^#{1,4}\s*(.+?):?\s*$""")

    private const val SEC_FEATURES = "Features & Improvements"
    private const val SEC_FIXES = "Bug Fixes"
    private const val SEC_PERF = "Performance & Stability"

    fun parse(rawNotes: String?): ParsedChangelog {
        val raw = rawNotes.orEmpty().trim()
        if (raw.isBlank()) {
            return ParsedChangelog(bannerNote = "", sections = emptyList())
        }

        val lines = raw.lines()
        val sectionsMap = linkedMapOf<String, MutableList<String>>(
            SEC_FEATURES to mutableListOf(),
            SEC_FIXES to mutableListOf(),
            SEC_PERF to mutableListOf(),
        )
        var currentHeader: String? = null
        val bannerLines = mutableListOf<String>()

        for (rawLine in lines) {
            val line = rawLine.trim()
            if (line.isBlank()) continue

            if (line.startsWith("⚠️") || line.startsWith("Automated Stable", ignoreCase = true)) {
                bannerLines += line
                continue
            }
            if (line.equals("Changes:", ignoreCase = true)) continue

            val headerMatch = SECTION_HEADER_RE.matchEntire(line)
            if (headerMatch != null) {
                currentHeader = normalizeSectionTitle(headerMatch.groupValues[1])
                sectionsMap.getOrPut(currentHeader) { mutableListOf() }
                continue
            }

            if (line.endsWith(":") && line.length <= 36 && !line.startsWith("-") && !line.startsWith("•")) {
                currentHeader = normalizeSectionTitle(line.removeSuffix(":"))
                sectionsMap.getOrPut(currentHeader) { mutableListOf() }
                continue
            }

            val stripped = cleanBulletLine(line)
            if (stripped.isBlank() || isNoiseLine(stripped)) continue

            val targetSection = currentHeader ?: classifyLine(stripped)
            val list = sectionsMap.getOrPut(targetSection) { mutableListOf() }
            if (stripped !in list) {
                list += stripped
            }
        }

        val nonEmpty = sectionsMap
            .filter { it.value.isNotEmpty() }
            .map { ChangelogSection(title = it.key, items = it.value) }

        return ParsedChangelog(
            bannerNote = bannerLines.joinToString("\n"),
            sections = nonEmpty,
        )
    }

    private fun cleanBulletLine(line: String): String {
        var s = line.replace(LEADING_BULLET_RE, "").trim()
        s = s.replace(COMMIT_SHA_PREFIX_RE, "").trim()
        return s.replace(Regex("""\s{2,}"""), " ")
    }

    private fun isNoiseLine(text: String): Boolean {
        if (text.length < 4) return true
        return NOISE_PREFIX_RE.containsMatchIn(text)
    }

    private fun normalizeSectionTitle(rawHeader: String): String {
        val lower = rawHeader.lowercase()
        return when {
            "fix" in lower || "bug" in lower || "hotfix" in lower -> SEC_FIXES
            "perf" in lower || "stabil" in lower || "refactor" in lower || "speed" in lower || "clean" in lower -> SEC_PERF
            "feat" in lower || "improv" in lower || "add" in lower || "new" in lower || "ui" in lower -> SEC_FEATURES
            else -> rawHeader.trim()
        }
    }

    private fun classifyLine(text: String): String {
        val lower = text.lowercase()
        return when {
            lower.startsWith("fix") ||
                "bug" in lower ||
                "crash" in lower ||
                "broken" in lower ||
                "issue" in lower ||
                "resolve" in lower ||
                "repair" in lower ||
                "prevent" in lower -> SEC_FIXES

            lower.startsWith("perf") ||
                "speed" in lower ||
                "faster" in lower ||
                "optimiz" in lower ||
                "refactor" in lower ||
                "memory" in lower ||
                "stability" in lower ||
                "cleanup" in lower ||
                "split" in lower ||
                "cache" in lower -> SEC_PERF

            else -> SEC_FEATURES
        }
    }
}

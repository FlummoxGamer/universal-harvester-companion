package app.harvester.companion.utils

/**
 * Rebrands raw native crash tombstones and diagnostic summaries to UH Crash Guard
 * while keeping stacktraces, registers, memory stats, and FD diagnostics intact.
 */
object CrashSanitizer {

    private val TOMBSTONE_MAKER_RE = Regex("""Tombstone maker:\s*'[^']*'""", RegexOption.IGNORE_CASE)
    private val XCRASH_FILE_EXT_RE = Regex("""\.xcrash\b""", RegexOption.IGNORE_CASE)
    private val XCRASH_TOKEN_RE = Regex("""\bxcrash\b""", RegexOption.IGNORE_CASE)

    fun sanitize(raw: String): String {
        if (raw.isBlank()) return raw
        var out = TOMBSTONE_MAKER_RE.replace(raw, "Tombstone maker: 'UH Crash Guard'")
        out = XCRASH_FILE_EXT_RE.replace(out, ".uhcrash")
        out = XCRASH_TOKEN_RE.replace(out, "UHCrashGuard")
        return out
    }
}

package app.harvester.companion.userscript

import android.content.Context
import app.harvester.companion.UserscriptManager
import java.net.URI
import java.util.concurrent.ConcurrentHashMap

/**
 * Full @match, @include, @exclude-match, and @exclude URL matcher.
 * Handles WebExtension match patterns (including wildcard subdomain rules matching apex hosts),
 * @include regex literals, .tld wildcards, and glob wildcards.
 */
object UserscriptMatcher {

    private val MATCH_PATTERN_RE = Regex("""^(\*|https?|file|ftp)://([^/]+)(/.*)?$""", RegexOption.IGNORE_CASE)
    private val REGEX_LITERAL_RE = Regex("""^/(.+)/([gimsuy]*)$""")
    private val compiledRegexCache = ConcurrentHashMap<String, Regex>()

    private data class ParsedUrl(
        val raw: String,
        val scheme: String,
        val host: String,
        val hostPort: String,
        val pathAndQuery: String,
    )

    fun matchesScript(ctx: Context, script: UserscriptManager.Script, url: String): Boolean {
        val parsed = parseUrl(url) ?: return false
        val cfg = UserscriptSettingsStore.getScript(ctx, script.name)
        val patterns = UserscriptSettingsStore.effectivePatterns(script, cfg)
        val excludes = UserscriptSettingsStore.effectiveExcludes(script, cfg)
        if (patterns.isEmpty()) return false
        val included = patterns.any { matchPattern(it, parsed) || includePattern(it, parsed) }
        if (!included) return false
        val excluded = excludes.any { matchPattern(it, parsed) || includePattern(it, parsed) }
        return !excluded
    }

    fun matchesScript(script: UserscriptManager.Script, url: String): Boolean {
        val parsed = parseUrl(url) ?: return false

        val hasExplicitMatchOrInclude = script.matches.isNotEmpty() || script.includes.isNotEmpty()
        val included = if (hasExplicitMatchOrInclude) {
            script.matches.any { matchPattern(it, parsed) } ||
                script.includes.any { includePattern(it, parsed) }
        } else {
            script.patterns.any { matchPattern(it, parsed) || includePattern(it, parsed) }
        }
        if (!included) return false

        val excluded = script.excludeMatches.any { matchPattern(it, parsed) } ||
            script.rawExcludes.any { includePattern(it, parsed) }
        return !excluded
    }

    fun matchPattern(pattern: String, url: String): Boolean {
        val parsed = parseUrl(url) ?: return false
        return matchPattern(pattern, parsed)
    }

    private fun matchPattern(rawPattern: String, url: ParsedUrl): Boolean {
        val pattern = rawPattern.trim()
        if (pattern.isEmpty()) return false
        if (pattern == "<all_urls>" || pattern == "*") {
            return url.scheme == "http" || url.scheme == "https"
        }

        val m = MATCH_PATTERN_RE.matchEntire(pattern) ?: return includePattern(pattern, url)
        val patScheme = m.groupValues[1].lowercase()
        val patHostRaw = m.groupValues[2].lowercase()
        val patPath = m.groupValues[3].ifEmpty { "/*" }

        // 1. Scheme check
        val schemeOk = when (patScheme) {
            "*" -> url.scheme == "http" || url.scheme == "https"
            else -> url.scheme == patScheme
        }
        if (!schemeOk) return false

        // 2. Host check (strip optional port if pattern doesn't specify one)
        val patHasPort = patHostRaw.contains(':') && !patHostRaw.startsWith('[')
        val patHost = if (patHasPort) patHostRaw.substringBefore(':') else patHostRaw
        val targetHost = if (patHasPort) url.hostPort else url.host
        val hostOk = matchHost(patHostRaw, patHost, url.host, targetHost, patHasPort)
        if (!hostOk) return false

        // 3. Path + query + fragment check
        if (patPath == "/*" || patPath == "*") return true
        return globMatch(patPath, url.pathAndQuery)
    }

    private fun matchHost(
        patHostRaw: String,
        patHost: String,
        urlHost: String,
        urlHostMaybePort: String,
        patHasPort: Boolean,
    ): Boolean {
        if (patHost == "*") return true
        if (patHasPort) {
            return globMatch(patHostRaw, urlHostMaybePort)
        }
        if (patHost.startsWith("*.")) {
            val base = patHost.substring(2)
            if (base.isEmpty()) return true
            if (base.endsWith(".*") || base.endsWith(".tld")) {
                val prefix = base.substringBeforeLast('.')
                return matchesTldHost(prefix, urlHost, allowSubdomains = true)
            }
            return urlHost == base || urlHost.endsWith(".$base")
        }
        if (patHost.endsWith(".*") || patHost.endsWith(".tld")) {
            val prefix = patHost.substringBeforeLast('.')
            return matchesTldHost(prefix, urlHost, allowSubdomains = false)
        }
        return if (patHost.contains('*')) globMatch(patHost, urlHost) else urlHost == patHost
    }

    private fun matchesTldHost(prefix: String, host: String, allowSubdomains: Boolean): Boolean {
        if (prefix.isEmpty()) return false
        val idx = host.indexOf("$prefix.")
        if (idx < 0) return false
        if (!allowSubdomains && idx != 0) return false
        if (idx > 0 && host[idx - 1] != '.') return false
        val after = host.substring(idx + prefix.length + 1)
        return after.isNotEmpty() && after.all { it.isLetterOrDigit() || it == '.' || it == '-' }
    }

    private fun includePattern(rawPattern: String, url: ParsedUrl): Boolean {
        val pattern = rawPattern.trim()
        if (pattern.isEmpty()) return false
        if (pattern == "*" || pattern == "<all_urls>") {
            return url.scheme == "http" || url.scheme == "https"
        }

        // /regex/flags syntax
        val regexMatch = REGEX_LITERAL_RE.matchEntire(pattern)
        if (regexMatch != null) {
            val body = regexMatch.groupValues[1]
            val flags = regexMatch.groupValues[2]
            val compiled = compileCachedRegex(body, flags) ?: return false
            return compiled.containsMatchIn(url.raw)
        }

        // Magic .tld expansion in @include (e.g., https://*.google.tld/*)
        if (pattern.contains(".tld")) {
            val expanded = buildTldRegex(pattern)
            if (expanded != null) return expanded.matches(url.raw)
        }

        return globMatch(pattern, url.raw)
    }

    private fun compileCachedRegex(body: String, flags: String): Regex? {
        val key = "$flags::$body"
        compiledRegexCache[key]?.let { return it }
        return try {
            val options = mutableSetOf<RegexOption>()
            if ('i' in flags) options.add(RegexOption.IGNORE_CASE)
            if ('m' in flags) options.add(RegexOption.MULTILINE)
            if ('s' in flags) options.add(RegexOption.DOT_MATCHES_ALL)
            val regex = Regex(body, options)
            if (compiledRegexCache.size < 256) compiledRegexCache[key] = regex
            regex
        } catch (_: Exception) {
            null
        }
    }

    private fun buildTldRegex(pattern: String): Regex? {
        val key = "tld::$pattern"
        compiledRegexCache[key]?.let { return it }
        return try {
            val sb = StringBuilder("^")
            var i = 0
            while (i < pattern.length) {
                if (pattern.startsWith(".tld", i)) {
                    sb.append("""\.[a-z0-9-]+(?:\.[a-z0-9-]+)?""")
                    i += 4
                } else {
                    val ch = pattern[i]
                    if (ch == '*') sb.append(".*")
                    else sb.append(Regex.escape(ch.toString()))
                    i++
                }
            }
            sb.append("$")
            val regex = Regex(sb.toString(), RegexOption.IGNORE_CASE)
            if (compiledRegexCache.size < 256) compiledRegexCache[key] = regex
            regex
        } catch (_: Exception) {
            null
        }
    }

    private fun parseUrl(url: String): ParsedUrl? {
        if (url.isBlank()) return null
        return try {
            val uri = URI(url)
            val scheme = uri.scheme?.lowercase() ?: return null
            val host = uri.host?.lowercase() ?: return null
            val hostPort = if (uri.port > 0) "$host:${uri.port}" else host
            val path = uri.rawPath.orEmpty().ifEmpty { "/" }
            val query = uri.rawQuery?.let { "?$it" }.orEmpty()
            val frag = uri.rawFragment?.let { "#$it" }.orEmpty()
            ParsedUrl(
                raw = url,
                scheme = scheme,
                host = host,
                hostPort = hostPort,
                pathAndQuery = "$path$query$frag",
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun globMatch(pattern: String, text: String): Boolean {
        var pi = 0
        var ti = 0
        var star = -1
        var mark = 0
        while (ti < text.length) {
            when {
                pi < pattern.length && pattern[pi] == text[ti] -> {
                    pi++
                    ti++
                }
                pi < pattern.length && pattern[pi] == '*' -> {
                    star = pi++
                    mark = ti
                }
                star >= 0 -> {
                    pi = star + 1
                    ti = ++mark
                }
                else -> return false
            }
        }
        while (pi < pattern.length && pattern[pi] == '*') pi++
        return pi == pattern.length
    }
}

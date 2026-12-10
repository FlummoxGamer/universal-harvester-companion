package app.harvester.companion.utils

import android.content.Context
import android.net.Uri
import app.harvester.companion.SearchEnginePrefs

object SearchHistoryUtils {
    private val SEARCH_QUERY_PARAMS = listOf(
        "q", "p", "text", "query", "search_query", "wd", "keyword", "k", "s", "terms"
    )

    private val ENGINE_SUFFIXES = listOf(
        " - Google Search",
        " - Google",
        " at DuckDuckGo",
        " — DuckDuckGo",
        " - DuckDuckGo",
        " - Brave Search",
        " - Brave",
        " - Bing",
        " - Search",
        " - Yahoo Search Results",
        " - Yahoo Search",
        " - Yahoo",
        " — Yandex",
        " - Yandex",
        " - Startpage",
        " - Ecosia",
        " - Qwant",
        " - Kagi Search",
        " - Perplexity"
    )

    private val KNOWN_SEARCH_HOST_REGEX = Regex(
        "^(?:www\\.|m\\.|mobile\\.|search\\.|r\\.|images\\.|video\\.|news\\.)?" +
            "(?:google\\.[a-z.]{2,}|bing\\.com|cn\\.bing\\.com|duckduckgo\\.com|html\\.duckduckgo\\.com|lite\\.duckduckgo\\.com|" +
            "search\\.yahoo\\.[a-z.]{2,}|[a-z]{2}\\.search\\.yahoo\\.com|search\\.brave\\.com|" +
            "yandex\\.[a-z.]{2,}|ya\\.ru|ecosia\\.org|startpage\\.com|qwant\\.com|kagi\\.com|" +
            "baidu\\.com|m\\.baidu\\.com|ask\\.com|search\\.aol\\.com|dogpile\\.com|swisscows\\.com|mojeek\\.com|searx\\.[a-z.]{2,})$",
        RegexOption.IGNORE_CASE
    )

    private val SERP_PATH_PREFIXES = listOf(
        "/search", "/webhp", "/url", "/yhs/search", "/s", "/images", "/vid", "/news/search"
    )

    fun isSearchUrl(context: Context, url: String): Boolean {
        return try {
            val uri = Uri.parse(url)
            val host = uri.host?.lowercase()?.removePrefix("www.") ?: return false
            val path = (uri.path ?: "").lowercase()
            val queryPresent = !uri.query.isNullOrBlank()
            val hasSearchParam = SEARCH_QUERY_PARAMS.any { !uri.getQueryParameter(it).isNullOrBlank() }

            if (KNOWN_SEARCH_HOST_REGEX.matches(host)) {
                return true
            }
            if (host.startsWith("google.") || host.startsWith("www.google.")) {
                if (SERP_PATH_PREFIXES.any { path.startsWith(it) } || hasSearchParam || path == "/" || path.isEmpty()) {
                    return true
                }
            }
            if (host == "perplexity.ai" && (path.startsWith("/search") || hasSearchParam)) {
                return true
            }

            val engines = SearchEnginePrefs.all(context)
            engines.any { engine ->
                val engineHost = engine.host.lowercase().removePrefix("www.")
                (host == engineHost || host.endsWith(".$engineHost")) &&
                    (queryPresent || hasSearchParam || path == "/" || path.isEmpty() || path.contains("search"))
            }
        } catch (_: Exception) {
            false
        }
    }

    private val DERIVED_ENGINE_LABELS: Set<String> by lazy {
        ENGINE_SUFFIXES
            .map {
                it.removePrefix(" - ")
                    .removePrefix(" — ")
                    .removePrefix(" at ")
                    .trim()
                    .lowercase()
            }
            .filter { it.isNotEmpty() }
            .toSet() + setOf("search", "search results")
    }

    fun isBareEngineLabel(context: Context, text: String?): Boolean {
        val candidate = text?.trim()?.lowercase()?.ifBlank { null } ?: return true
        if (candidate.startsWith("http://") || candidate.startsWith("https://")) return true
        if (candidate in DERIVED_ENGINE_LABELS) return true
        return runCatching {
            SearchEnginePrefs.all(context).any { engine ->
                val name = engine.name.trim().lowercase()
                name.isNotEmpty() && (
                    candidate == name ||
                        candidate == "$name search" ||
                        candidate == "$name search results"
                    )
            }
        }.getOrDefault(false)
    }

    fun isSearchTitle(title: String?): Boolean {
        val t = title?.trim()?.ifBlank { null } ?: return false
        return ENGINE_SUFFIXES.any { t.endsWith(it, ignoreCase = true) }
    }

    fun extractSearchQuery(context: Context, url: String, fallbackTitle: String? = null): String? {
        try {
            val uri = Uri.parse(url)
            for (param in SEARCH_QUERY_PARAMS) {
                val value = uri.getQueryParameter(param)?.trim()
                if (!value.isNullOrBlank()) {
                    val cleanedParam = stripEngineSuffix(value).trim()
                    if (!isBareEngineLabel(context, cleanedParam)) {
                        return cleanedParam
                    }
                }
            }
        } catch (_: Exception) {
        }
        if (isSearchTitle(fallbackTitle)) {
            val cleanedTitle = fallbackTitle?.let { stripEngineSuffix(it) }?.trim()
            if (!cleanedTitle.isNullOrBlank() && !isBareEngineLabel(context, cleanedTitle)) {
                return cleanedTitle
            }
        }
        return null
    }

    fun stripEngineSuffix(rawTitle: String): String {
        var result = rawTitle.trim()
        for (suffix in ENGINE_SUFFIXES) {
            if (result.endsWith(suffix, ignoreCase = true)) {
                result = result.removeRange(result.length - suffix.length, result.length).trim()
            }
        }
        return result
    }
}


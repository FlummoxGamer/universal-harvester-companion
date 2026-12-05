package app.harvester.companion.browser

import java.net.URI
import java.util.Locale

internal enum class SkeletonArchetype {
    SEARCH,
    VIDEO,
    ARTICLE,
    DEFAULT,
}

internal fun classifyUrlArchetype(rawUrl: String): Pair<String, SkeletonArchetype> {
    if (rawUrl.isBlank()) return "" to SkeletonArchetype.DEFAULT
    return try {
        val uri = URI(rawUrl)
        val host = uri.host?.lowercase(Locale.ROOT)?.removePrefix("www.")?.removePrefix("m.").orEmpty()
        val path = uri.path?.lowercase(Locale.ROOT).orEmpty()
        val query = uri.rawQuery?.lowercase(Locale.ROOT).orEmpty()

        val isSearch = (
            host.startsWith("google.") ||
                host == "bing.com" ||
                host == "duckduckgo.com" ||
                host == "search.brave.com" ||
                host == "search.yahoo.com" ||
                host == "yandex.com" ||
                host == "yandex.ru" ||
                host == "startpage.com" ||
                host == "kagi.com" ||
                host == "ecosia.org"
            ) && (
            path.contains("/search") ||
                path == "/results" ||
                query.contains("q=") ||
                query.contains("p=") ||
                query.contains("text=")
            )
        if (isSearch) return host to SkeletonArchetype.SEARCH

        val isVideo = host == "youtube.com" ||
            host == "youtu.be" ||
            host == "vimeo.com" ||
            host == "twitch.tv" ||
            host == "dailymotion.com" ||
            host == "kick.com" ||
            host == "rumble.com" ||
            host == "bilibili.com" ||
            host == "tiktok.com" ||
            host == "netflix.com" ||
            host == "primevideo.com" ||
            host == "hotstar.com" ||
            path.contains("/watch") ||
            path.contains("/video") ||
            path.contains("/movie") ||
            path.contains("/film") ||
            path.contains("/episode") ||
            path.contains("/stream") ||
            host.contains("movie") ||
            host.contains("cinema") ||
            host.contains("mlsbd") ||
            host.contains("tube")
        if (isVideo) return host to SkeletonArchetype.VIDEO

        val isArticle = host.endsWith("wikipedia.org") ||
            host.endsWith("medium.com") ||
            host.endsWith("substack.com") ||
            host == "github.com" ||
            host == "stackoverflow.com" ||
            host == "reddit.com" ||
            host == "news.ycombinator.com" ||
            host == "dev.to" ||
            host.startsWith("docs.") ||
            host.startsWith("developer.") ||
            host.contains("news") ||
            host.contains("bbc.") ||
            host.contains("nytimes.") ||
            host.contains("theguardian.") ||
            host.contains("reuters.") ||
            host.contains("arstechnica.") ||
            host.contains("theverge.") ||
            host.contains("techcrunch.") ||
            path.contains("/wiki/") ||
            path.contains("/article/") ||
            path.contains("/blog/") ||
            path.contains("/news/") ||
            path.contains("/post/") ||
            path.contains("/story/") ||
            path.contains("/docs/") ||
            path.contains("/guide/") ||
            Regex("""/20\d{2}/""").containsMatchIn(path)
        if (isArticle) return host to SkeletonArchetype.ARTICLE

        host to SkeletonArchetype.DEFAULT
    } catch (_: Exception) {
        "" to SkeletonArchetype.DEFAULT
    }
}

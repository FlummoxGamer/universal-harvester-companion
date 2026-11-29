package app.harvester.companion.browser.webapp

import mozilla.components.concept.engine.manifest.WebAppManifest
import java.net.URI
import java.util.Locale

/**
 * Resolves clean, human-readable website/app names from web manifests, page titles,
 * and domain structure with multi-part TLD and acronym-aware capitalization.
 */
object SiteNameResolver {

    private val MULTI_PART_TLDS = setOf(
        "co.uk", "org.uk", "gov.uk", "ac.uk", "me.uk", "net.uk",
        "com.au", "net.au", "org.au", "edu.au", "gov.au",
        "co.jp", "ne.jp", "or.jp", "ac.jp", "go.jp",
        "co.in", "net.in", "org.in", "gov.in", "ac.in", "nic.in",
        "com.br", "org.br", "net.br", "gov.br",
        "co.kr", "or.kr", "go.kr", "ne.kr",
        "com.cn", "net.cn", "org.cn", "gov.cn",
        "com.tw", "org.tw", "gov.tw",
        "com.hk", "org.hk", "edu.hk",
        "com.sg", "org.sg", "gov.sg",
        "co.nz", "org.nz", "govt.nz",
        "co.za", "org.za", "gov.za",
        "com.mx", "org.mx", "gob.mx",
        "com.tr", "org.tr", "gov.tr",
        "com.ar", "com.co", "com.pe", "com.ua", "com.pl", "com.es", "com.my", "com.ph", "com.vn",
    )

    private val NOISE_SUBDOMAINS = setOf(
        "www", "www2", "www3", "m", "mobile", "amp", "touch", "wap",
        "en", "us", "uk", "de", "fr", "es", "ja", "zh", "ko", "pt", "ru", "hi", "it",
        "app", "web", "old", "new", "beta", "alpha", "next", "lite", "go", "my", "home",
    )

    private val MEANINGFUL_SUBDOMAINS = mapOf(
        "news" to "News",
        "mail" to "Mail",
        "maps" to "Maps",
        "music" to "Music",
        "docs" to "Docs",
        "drive" to "Drive",
        "translate" to "Translate",
        "sports" to "Sports",
        "sport" to "Sport",
        "finance" to "Finance",
        "store" to "Store",
        "shop" to "Shop",
        "play" to "Play",
        "tv" to "TV",
        "blog" to "Blog",
        "forum" to "Forum",
        "chat" to "Chat",
        "cloud" to "Cloud",
        "video" to "Video",
        "videos" to "Videos",
        "images" to "Images",
        "search" to "Search",
        "developer" to "Developer",
        "developers" to "Developers",
        "support" to "Support",
        "wiki" to "Wiki",
    )

    private val UPPERCASE_ACRONYMS = setOf(
        "bbc", "cnn", "ign", "npr", "mdn", "espn", "nasa", "imdb", "ibm", "hp", "lg",
        "ai", "tv", "ui", "ux", "uk", "us", "eu", "it", "io", "os", "pc", "vr", "ar",
        "abc", "nbc", "cbs", "fox", "pbs", "hbo", "nfl", "nba", "mlb", "ufc", "f1",
        "mit", "acm", "ieee", "w3c", "aws", "gcp", "sdk", "api", "dev", "diy", "faq",
    )

    private val KNOWN_BRAND_CASING = mapOf(
        "github" to "GitHub",
        "gitlab" to "GitLab",
        "youtube" to "YouTube",
        "linkedin" to "LinkedIn",
        "whatsapp" to "WhatsApp",
        "tiktok" to "TikTok",
        "soundcloud" to "SoundCloud",
        "stackoverflow" to "Stack Overflow",
        "stackexchange" to "Stack Exchange",
        "duckduckgo" to "DuckDuckGo",
        "openstreetmap" to "OpenStreetMap",
        "wordpress" to "WordPress",
        "playstore" to "Play Store",
        "icloud" to "iCloud",
        "ebay" to "eBay",
        "paypal" to "PayPal",
        "onedrive" to "OneDrive",
        "sharepoint" to "SharePoint",
        "mastercard" to "Mastercard",
        "substack" to "Substack",
        "protonmail" to "Proton Mail",
        "aliexpress" to "AliExpress",
        "booking" to "Booking",
        "airbnb" to "Airbnb",
        "imdb" to "IMDb",
        "xbox" to "Xbox",
        "playstation" to "PlayStation",
        "openai" to "OpenAI",
        "deepseek" to "DeepSeek",
        "huggingface" to "Hugging Face",
    )

    private val GENERIC_TITLES = setOf(
        "home", "homepage", "home page", "index", "welcome", "login", "log in", "sign in",
        "signin", "sign up", "signup", "register", "dashboard", "untitled", "new tab",
        "page not found", "404", "403", "error", "loading", "just a moment", "attention required",
        "access denied", "redirecting", "watch", "search", "explore", "feed",
    )

    private val NOTIFICATION_PREFIX_RE = Regex("^\\s*[(\\[{]\\s*\\d+\\+?\\s*[)\\]}]\\s*")
    private val TITLE_SPLIT_RE = Regex("\\s+(?:\\||—|–|-|·|•|::|:|»|«)\\s+")

    fun resolve(
        url: String,
        pageTitle: String = "",
        manifest: WebAppManifest? = null,
    ): String {
        val manifestCandidate = manifest?.shortName?.trim()?.takeIf { isCleanBrandCandidate(it) }
            ?: manifest?.name?.trim()?.takeIf { isCleanBrandCandidate(it) && it.length <= 24 }
        if (!manifestCandidate.isNullOrBlank()) {
            return normalizeSpacing(manifestCandidate)
        }

        val domainInfo = extractDomainInfo(url)
        val domainName = formatDomainInfo(domainInfo)

        val titleCandidate = extractSiteNameFromTitle(pageTitle, domainInfo.rootLabel)
        if (!titleCandidate.isNullOrBlank()) {
            return titleCandidate
        }

        return domainName.ifBlank { "Website" }
    }

    fun fromUrl(targetUrl: String): String {
        val info = extractDomainInfo(targetUrl)
        return formatDomainInfo(info).ifBlank { "Website" }
    }

    private data class DomainInfo(
        val rootLabel: String,
        val meaningfulSubdomain: String?,
    )

    private fun extractDomainInfo(rawUrl: String): DomainInfo {
        val host = try {
            val trimmed = rawUrl.trim()
            val normalized = if (trimmed.contains("://")) trimmed else "https://$trimmed"
            URI(normalized).host?.lowercase(Locale.ROOT).orEmpty()
        } catch (_: Exception) {
            rawUrl.trim()
                .removePrefix("https://")
                .removePrefix("http://")
                .substringBefore("/")
                .substringBefore("?")
                .substringBefore("#")
                .substringBefore(":")
                .lowercase(Locale.ROOT)
        }.trim('.')

        if (host.isBlank()) return DomainInfo("", null)

        // Raw IP address fallback
        if (host.all { it.isDigit() || it == '.' || it == ':' }) {
            return DomainInfo(host, null)
        }

        val labels = host.split('.').filter { it.isNotBlank() }
        if (labels.size == 1) return DomainInfo(labels[0], null)

        val lastTwo = "${labels[labels.size - 2]}.${labels[labels.size - 1]}"
        val tldCount = if (labels.size >= 3 && lastTwo in MULTI_PART_TLDS) 2 else 1
        val rootIndex = (labels.size - 1 - tldCount).coerceAtLeast(0)
        val rootLabel = labels[rootIndex]

        val subLabels = labels.subList(0, rootIndex)
            .filterNot { it in NOISE_SUBDOMAINS || (it.length <= 2 && it !in MEANINGFUL_SUBDOMAINS) }
        val meaningfulSub = subLabels.firstNotNullOfOrNull { MEANINGFUL_SUBDOMAINS[it] }

        return DomainInfo(rootLabel = rootLabel, meaningfulSubdomain = meaningfulSub)
    }

    private fun formatDomainInfo(info: DomainInfo): String {
        if (info.rootLabel.isBlank()) return ""
        val rootFormatted = formatToken(info.rootLabel)
        val sub = info.meaningfulSubdomain
        return if (sub != null && !rootFormatted.contains(sub, ignoreCase = true)) {
            "$rootFormatted $sub"
        } else {
            rootFormatted
        }
    }

    private fun extractSiteNameFromTitle(rawTitle: String, domainRoot: String): String? {
        val cleaned = rawTitle
            .replace(NOTIFICATION_PREFIX_RE, "")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (cleaned.isBlank()) return null

        val segments = cleaned.split(TITLE_SPLIT_RE)
            .map { it.trim() }
            .filter { it.isNotBlank() }

        val normDomain = domainRoot.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]"), "")

        // Prefer a title segment that matches the domain name cleanly
        if (normDomain.length >= 2) {
            val matching = segments.filter { seg ->
                val normSeg = seg.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]"), "")
                normSeg.isNotBlank() &&
                    seg.length <= 26 &&
                    !isGenericTitle(seg) &&
                    (normSeg == normDomain || normSeg.contains(normDomain) || normDomain.contains(normSeg))
            }
            val bestMatch = matching.minByOrNull { it.length }
            if (bestMatch != null) {
                return cleanBrandSegment(bestMatch)
            }
        }

        // If title itself is already a short clean brand name with no SEO separator
        if (segments.size == 1 && cleaned.length <= 22 && isCleanBrandCandidate(cleaned)) {
            return cleanBrandSegment(cleaned)
        }

        // Many sites put the brand in the trailing segment ("Article Title - Site Name")
        if (segments.size >= 2) {
            val tail = segments.last()
            if (tail.length in 2..22 && isCleanBrandCandidate(tail) && tail.split(' ').size <= 3) {
                return cleanBrandSegment(tail)
            }
            val head = segments.first()
            if (head.length in 2..20 && isCleanBrandCandidate(head) && head.split(' ').size <= 2) {
                return cleanBrandSegment(head)
            }
        }

        return null
    }

    private fun cleanBrandSegment(segment: String): String {
        val withoutDomainTld = segment.replace(
            Regex("\\.(com|org|net|io|co|ai|app|dev|tv|me|gg|news|edu|gov)$", RegexOption.IGNORE_CASE),
            ""
        ).trim()
        val base = withoutDomainTld.ifBlank { segment }
        val lower = base.lowercase(Locale.ROOT)
        KNOWN_BRAND_CASING[lower]?.let { return it }

        // Preserve deliberate mixed-case site names
        val hasInternalCaps = base.drop(1).any { it.isUpperCase() } && base.any { it.isLowerCase() }
        if (hasInternalCaps) return normalizeSpacing(base)

        return base.split(' ', '-', '_')
            .filter { it.isNotBlank() }
            .joinToString(" ") { formatToken(it) }
    }

    private fun formatToken(raw: String): String {
        val lower = raw.lowercase(Locale.ROOT)
        KNOWN_BRAND_CASING[lower]?.let { return it }
        if (lower in UPPERCASE_ACRONYMS) return lower.uppercase(Locale.ROOT)

        if (raw.contains('-') || raw.contains('_')) {
            return raw.split('-', '_')
                .filter { it.isNotBlank() }
                .joinToString(" ") { formatToken(it) }
        }
        return lower.replaceFirstChar {
            if (it.isLowerCase()) it.titlecase(Locale.ROOT) else it.toString()
        }
    }

    private fun isCleanBrandCandidate(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.length < 2 || trimmed.length > 28) return false
        if (trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true)) {
            return false
        }
        if (isGenericTitle(trimmed)) return false
        return true
    }

    private fun isGenericTitle(text: String): Boolean {
        val lower = text.lowercase(Locale.ROOT).trim().trimEnd('.', '!', '?')
        return lower in GENERIC_TITLES
    }

    private fun normalizeSpacing(text: String): String =
        text.replace(Regex("\\s+"), " ").trim()
}

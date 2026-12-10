package app.harvester.companion.utils

import android.content.Context
import android.net.Uri
import app.harvester.companion.SearchEnginePrefs
import app.harvester.companion.SettingsPrefs
import app.harvester.companion.settings.PhoneFeature
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import mozilla.components.feature.sitepermissions.SitePermissionsRules

// --- Section: CrashSanitizer ---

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

// --- Section: SearchHistoryUtils ---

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

// --- Section: SitePermissionRules ---

class SitePermissionRules(val context: Context) {
    val isLnaFeatureEnabled: Boolean get() = false

    private val _rulesFlow = MutableStateFlow(getSitePermissionsCustomSettingsRules())
    val rulesFlow: StateFlow<SitePermissionsRules> = _rulesFlow.asStateFlow()

    fun notifyRulesChanged() {
        _rulesFlow.value = getSitePermissionsCustomSettingsRules()
    }

    fun getSitePermissionsCustomSettingsRules(): SitePermissionsRules {
        val allowAutoplay = SettingsPrefs.getBool(context, SettingsPrefs.K_AUTOPLAY, false)
        return SitePermissionsRules(
            notification = getAction(PhoneFeature.NOTIFICATION),
            microphone = getAction(PhoneFeature.MICROPHONE),
            location = getAction(PhoneFeature.LOCATION),
            camera = getAction(PhoneFeature.CAMERA),
            autoplayAudible = if (allowAutoplay) {
                SitePermissionsRules.AutoplayAction.ALLOWED
            } else {
                SitePermissionsRules.AutoplayAction.BLOCKED
            },
            autoplayInaudible = SitePermissionsRules.AutoplayAction.ALLOWED,
            persistentStorage = getAction(PhoneFeature.PERSISTENT_STORAGE),
            crossOriginStorageAccess = getAction(PhoneFeature.CROSS_ORIGIN_STORAGE_ACCESS),
            mediaKeySystemAccess = getAction(PhoneFeature.MEDIA_KEY_SYSTEM_ACCESS),
            localDeviceAccess = getAction(PhoneFeature.LOCAL_DEVICE_ACCESS),
            localNetworkAccess = getAction(PhoneFeature.LOCAL_NETWORK_ACCESS),
        )
    }

    fun getAutoplayUserSetting(): Int {
        val allowAutoplay = SettingsPrefs.getBool(context, SettingsPrefs.K_AUTOPLAY, false)
        return if (allowAutoplay) 1 else SettingsPrefs.getInt(context, "autoplay_user_setting", 3)
    }

    private fun getAction(feature: PhoneFeature): SitePermissionsRules.Action {
        val key = "site_perm_${feature.name.lowercase()}"
        return when (SettingsPrefs.getInt(context, key, 1)) {
            0 -> SitePermissionsRules.Action.BLOCKED
            2 -> SitePermissionsRules.Action.ALLOWED
            else -> SitePermissionsRules.Action.ASK_TO_ALLOW
        }
    }
}

// --- Section: UhStringUtils ---

private const val REPLACEMENT_CHAR = '\uFFFD'

fun String.toWellFormed(): String {
    var result: StringBuilder? = null
    var i = 0
    while (i < length) {
        val c = this[i]
        if (i + 1 < length && Character.isSurrogatePair(c, this[i + 1])) {
            result?.append(c)?.append(this[i + 1])
            i += 2
            continue
        }
        if (c.isSurrogate()) {
            if (result == null) {
                result = StringBuilder(length).append(this, 0, i)
            }
            result.append(REPLACEMENT_CHAR)
        } else {
            result?.append(c)
        }
        i++
    }
    return result?.toString() ?: this
}

fun String.truncateMiddle(maxLength: Int, ellipsis: String = "…"): String {
    if (length <= maxLength) {
        return this
    }
    if (maxLength <= ellipsis.length) {
        return take(maxLength)
    }
    val half = (maxLength - ellipsis.length) / 2
    val start = take(half)
    val end = takeLast(maxLength - ellipsis.length - half)
    return "$start$ellipsis$end"
}

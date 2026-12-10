package app.harvester.companion.privacy

import java.net.URI
import java.net.URLDecoder
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

// --- Section: UhAdblockRuleCompiler ---

/**
 * Host facade for compiling standard filter lists into domain sets, structured network rules,
 * CSS cosmetics, procedural filters, and domain-scoped scriptlets.
 */
object UhAdblockRuleCompiler {

    const val TYPE_SCRIPT = 1 shl 0
    const val TYPE_IMAGE = 1 shl 1
    const val TYPE_STYLESHEET = 1 shl 2
    const val TYPE_SUBDOCUMENT = 1 shl 3
    const val TYPE_XHR = 1 shl 4
    const val TYPE_MEDIA = 1 shl 5
    const val TYPE_FONT = 1 shl 6
    const val TYPE_PING = 1 shl 7
    const val TYPE_OBJECT = 1 shl 8
    const val TYPE_OTHER = 1 shl 9
    const val TYPE_DOCUMENT = 1 shl 10
    const val TYPE_POPUP = 1 shl 11

    typealias CompiledNetworkRule = app.harvester.companion.privacy.CompiledNetworkRule
    typealias ProceduralCosmeticRule = app.harvester.companion.privacy.ProceduralCosmeticRule
    typealias ScriptletRule = app.harvester.companion.privacy.ScriptletRule
    typealias StyleCosmeticRule = app.harvester.companion.privacy.StyleCosmeticRule
    typealias RemoveParamRule = app.harvester.companion.privacy.RemoveParamRule
    typealias Builder = AdblockFilterSetBuilder
    typealias CompiledFilterSet = app.harvester.companion.privacy.CompiledFilterSet

    fun mergeSets(sets: List<CompiledFilterSet>): CompiledFilterSet =
        UhAdblockRuleSetMerger.mergeSets(sets)

    fun parseLines(
        lines: Sequence<String>,
        isTrackerList: Boolean,
        builder: Builder,
    ) {
        for (rawLine in lines) {
            val line = rawLine.trim()
            if (line.length < 3) continue
            val first = line[0]
            if (first == '!' || first == '[') continue
            if (first == '#' && !line.startsWith("##") && !line.startsWith("#@#") && !line.startsWith("#?#")) continue

            if (UhAdblockNetworkParser.parseHostsLine(line, isTrackerList, builder)) continue

            val excCosIdx = line.indexOf("#@#")
            if (excCosIdx >= 0) {
                UhAdblockCosmeticParser.parseCosmeticException(line, excCosIdx, builder)
                continue
            }

            val extCosIdx = line.indexOf("#?#")
            if (extCosIdx >= 0) {
                UhAdblockCosmeticParser.parseProceduralCosmetic(line, extCosIdx, 3, builder)
                continue
            }

            val cosIdx = line.indexOf("##")
            if (cosIdx >= 0) {
                val domainsPart = line.substring(0, cosIdx)
                val body = line.substring(cosIdx + 2).trim()
                if (body.startsWith("+js(") && body.endsWith(")")) {
                    UhAdblockCosmeticParser.parseScriptletRule(domainsPart, body, builder)
                } else if (body.contains(":style(") || body.endsWith(":remove()")) {
                    UhAdblockCosmeticParser.parseStyleOrRemoveCosmetic(domainsPart, body, builder)
                } else if (body.contains(":has-text(") || body.contains(":-abp-contains(")) {
                    UhAdblockCosmeticParser.parseProceduralCosmetic(line, cosIdx, 2, builder)
                } else {
                    UhAdblockCosmeticParser.parseStandardCosmetic(domainsPart, body, builder)
                }
                continue
            }

            val extScriptIdx = line.indexOf("#%#")
            if (extScriptIdx >= 0) {
                val domainsPart = line.substring(0, extScriptIdx)
                val body = line.substring(extScriptIdx + 3).trim()
                if (body.startsWith("//scriptlet(") && body.endsWith(")")) {
                    UhAdblockCosmeticParser.parseExtendedScriptletRule(domainsPart, body, builder)
                }
                continue
            }

            if (line.contains("#$#") || line.contains("$$") || line.contains("$@#")) {
                continue
            }

            UhAdblockNetworkParser.parseNetworkRule(line, isTrackerList, builder)
        }
    }

    fun isValidDomain(dom: String): Boolean =
        UhAdblockNetworkParser.isValidDomain(dom)
}

// --- Section: UhAdblockModels ---

internal object UhAdblockRuleCaps {
    const val MAX_STRUCTURED_RULES = 140_000
    const val MAX_GLOBAL_COSMETICS = 4_500
    const val MAX_DOMAIN_COSMETICS_PER_HOST = 200
    const val MAX_GLOBAL_PROCEDURAL = 250
    const val MAX_DOMAIN_PROCEDURAL_PER_HOST = 40
    const val MAX_SCRIPTLETS_PER_HOST = 32
    const val MAX_STYLE_RULES_PER_HOST = 40
    const val MAX_REMOVE_RULES_PER_HOST = 40
    const val MAX_REMOVE_PARAM_RULES = 3_000
    const val MAX_CSP_RULES = 4_000
}

data class CompiledNetworkRule(
    val pattern: String,
    val anchorDomain: String? = null,
    val isRegex: Boolean = false,
    val isException: Boolean = false,
    val isTracker: Boolean = false,
    val thirdPartyOnly: Boolean = false,
    val firstPartyOnly: Boolean = false,
    val includeTypes: Int = 0,
    val excludeTypes: Int = 0,
    val includeDomains: List<String> = emptyList(),
    val excludeDomains: List<String> = emptyList(),
    val isPopup: Boolean = false,
    val important: Boolean = false,
    val redirect: String? = null,
    val denyAllowDomains: List<String> = emptyList(),
) {
    /** Canonical signature used by $badfilter to cancel a matching block rule. */
    fun badFilterSignature(): String =
        "$pattern|$includeTypes|$excludeTypes|$thirdPartyOnly|$firstPartyOnly|${includeDomains.sorted()}|${excludeDomains.sorted()}"

    /**
     * Compact wire format sent to uh_bridge WebExtension:
     * [pattern, flags, anchorDomain, includeTypes, excludeTypes, includeDomains, excludeDomains, redirect, denyAllowDomains]
     */
    fun toWireJson(): JSONArray {
        var flags = 0
        if (isRegex) flags = flags or 1
        if (isException) flags = flags or 2
        if (isTracker) flags = flags or 4
        if (thirdPartyOnly) flags = flags or 8
        if (firstPartyOnly) flags = flags or 16
        if (isPopup) flags = flags or 32
        if (important) flags = flags or 64

        return JSONArray().apply {
            put(pattern)
            put(flags)
            put(anchorDomain ?: "")
            put(includeTypes)
            put(excludeTypes)
            if (includeDomains.isNotEmpty()) {
                put(JSONArray().apply { includeDomains.forEach { put(it) } })
            } else {
                put(JSONObject.NULL)
            }
            if (excludeDomains.isNotEmpty()) {
                put(JSONArray().apply { excludeDomains.forEach { put(it) } })
            } else {
                put(JSONObject.NULL)
            }
            put(redirect ?: "")
            if (denyAllowDomains.isNotEmpty()) {
                put(JSONArray().apply { denyAllowDomains.forEach { put(it) } })
            } else {
                put(JSONObject.NULL)
            }
        }
    }
}

data class CspNetworkRule(
    val pattern: String,
    val anchorDomain: String? = null,
    val cspValue: String,
    val isException: Boolean = false,
    val includeDomains: List<String> = emptyList(),
    val excludeDomains: List<String> = emptyList(),
) {
    fun toWireJson(): JSONArray = JSONArray().apply {
        put(pattern)
        put(anchorDomain ?: "")
        put(cspValue)
        put(if (isException) 1 else 0)
        if (includeDomains.isNotEmpty()) {
            put(JSONArray().apply { includeDomains.forEach { put(it) } })
        } else {
            put(JSONObject.NULL)
        }
        if (excludeDomains.isNotEmpty()) {
            put(JSONArray().apply { excludeDomains.forEach { put(it) } })
        } else {
            put(JSONObject.NULL)
        }
    }
}

data class ProceduralCosmeticRule(
    val baseSelector: String,
    val textMatch: String,
    val isRegex: Boolean = false,
    val upwardLevel: Int = 0,
) {
    fun toWireJson(): JSONObject = JSONObject().apply {
        put("sel", baseSelector)
        put("text", textMatch)
        if (isRegex) put("re", true)
        if (upwardLevel > 0) put("up", upwardLevel)
    }
}

data class ScriptletRule(
    val name: String,
    val args: List<String>,
) {
    fun toWireJson(): JSONObject = JSONObject().apply {
        put("name", name)
        put("args", JSONArray().apply { args.forEach { put(it) } })
    }
}

data class StyleCosmeticRule(
    val selector: String,
    val cssDecl: String,
) {
    fun toWireJson(): JSONObject = JSONObject().apply {
        put("sel", selector)
        put("css", cssDecl)
    }
}

data class RemoveParamRule(
    val pattern: String,
    val param: String,
    val isRegexParam: Boolean = false,
    val includeDomains: List<String> = emptyList(),
    val excludeDomains: List<String> = emptyList(),
) {
    fun toWireJson(): JSONArray = JSONArray().apply {
        put(pattern)
        put(param)
        put(if (isRegexParam) 1 else 0)
        if (includeDomains.isNotEmpty()) {
            put(JSONArray().apply { includeDomains.forEach { put(it) } })
        } else {
            put(JSONObject.NULL)
        }
        if (excludeDomains.isNotEmpty()) {
            put(JSONArray().apply { excludeDomains.forEach { put(it) } })
        } else {
            put(JSONObject.NULL)
        }
    }
}

data class CompiledFilterSet(
    val adDomains: Set<String> = emptySet(),
    val trackerDomains: Set<String> = emptySet(),
    val thirdPartyAdDomains: Set<String> = emptySet(),
    val thirdPartyTrackerDomains: Set<String> = emptySet(),
    val popupDomains: Set<String> = emptySet(),
    val exceptionDomains: Set<String> = emptySet(),
    val thirdPartyExceptionDomains: Set<String> = emptySet(),
    val networkRules: List<CompiledNetworkRule> = emptyList(),
    val cspRules: List<CspNetworkRule> = emptyList(),
    val badFilterSignatures: Set<String> = emptySet(),
    val badFilterDomains: Set<String> = emptySet(),
    val generichideHosts: Set<String> = emptySet(),
    val elemhideHosts: Set<String> = emptySet(),
    val globalCosmetics: List<String> = emptyList(),
    val globalCosmeticExceptions: Set<String> = emptySet(),
    val domainCosmetics: Map<String, List<String>> = emptyMap(),
    val domainCosmeticExceptions: Map<String, Set<String>> = emptyMap(),
    val excludedDomainCosmetics: Map<String, Set<String>> = emptyMap(),
    val globalProcedural: List<ProceduralCosmeticRule> = emptyList(),
    val domainProcedural: Map<String, List<ProceduralCosmeticRule>> = emptyMap(),
    val domainScriptlets: Map<String, List<ScriptletRule>> = emptyMap(),
    val domainStyleRules: Map<String, List<StyleCosmeticRule>> = emptyMap(),
    val domainRemoveRules: Map<String, List<String>> = emptyMap(),
    val removeParamRules: List<RemoveParamRule> = emptyList(),
    val totalRules: Int = 0,
) {
    companion object {
        val EMPTY = CompiledFilterSet()
    }
}

// --- Section: UhShieldUrlCleaner ---

/**
 * Cloudflare-safe ClearURLs parameter stripper, redirect unwrapper,
 * Auto De-AMP resolver, and domain/host matching utilities for UH Shield.
 */
internal object UhShieldUrlCleaner {

    private val TRACKING_PARAMS: Set<String> = setOf(
        "fbclid", "gclid", "dclid", "gbraid", "wbraid", "msclkid", "twclid",
        "yclid", "ymclid", "igshid", "igsh", "si", "ref_src", "ref_url",
        "oly_anon_id", "oly_enc_id", "vero_id", "wickedid",
        "_hsenc", "_hsmi", "hsctatracking", "mkt_tok", "trk", "trkid",
        "spm", "scm", "aff_id", "aff_sub", "click_id", "clickid", "irclickid",
        "s_cid", "s_kwcid", "ef_id", "icid", "ncid", "sr_share", "share_id",
        "guccounter", "guce_referrer", "guce_referrer_sig",
        "nb", "ei", "ved", "uact", "oq", "gs_lcp", "sclient",
        "is_from_webapp", "sender_device", "sender_web_id",
        "rb_clickid", "scid", "sscid", "ttclid", "li_fat_id",
        "epik", "ndclid", "oborigurl", "dicbo", "ad_id", "adset_id", "campaign_id",
        "ref_", "qid", "sr", "dib", "dib_tag", "ascsubtag", "linkcode", "linkid",
        "cxt", "cn", "ref_campaign", "ref_source", "share_source",
    )

    fun cleanTrackingUrl(rawUrl: String, stripTrackers: Boolean = true, deAmp: Boolean = true): String {
        if (!rawUrl.startsWith("http://") && !rawUrl.startsWith("https://")) return rawUrl
        var current = rawUrl.trim()
        // Never mutate Cloudflare / WAF challenge URLs (preserves Turnstile & __cf_chl_* redirects)
        if (current.contains("/cdn-cgi/") || current.contains("__cf_chl")) return current

        if (stripTrackers) {
            current = unwrapRedirectUrl(current)
        }
        if (deAmp) {
            current = unwrapAmpUrl(current)
        }
        if (!stripTrackers) return current

        return try {
            val qIdx = current.indexOf('?')
            if (qIdx < 0) return current
            val hashIdx = current.indexOf('#', qIdx)
            val base = current.substring(0, qIdx)
            val query = if (hashIdx >= 0) current.substring(qIdx + 1, hashIdx) else current.substring(qIdx + 1)
            val frag = if (hashIdx >= 0) current.substring(hashIdx) else ""
            if (query.isBlank()) return current

            val kept = query.split('&').filter { pair ->
                if (pair.isBlank()) return@filter false
                val key = pair.substringBefore('=').lowercase(Locale.ROOT)
                !isTrackingQueryParam(key)
            }
            if (kept.isEmpty()) base + frag else "$base?${kept.joinToString("&")}$frag"
        } catch (_: Exception) {
            current
        }
    }

    fun normalizeHost(urlOrHost: String): String {
        val raw = urlOrHost.trim()
        if (raw.isBlank()) return ""
        return try {
            val host = if (raw.contains("://")) URI(raw).host else raw.substringBefore('/').substringBefore(':')
            host.orEmpty().lowercase(Locale.ROOT).removePrefix("www.")
        } catch (_: Exception) {
            raw.lowercase(Locale.ROOT).removePrefix("www.").substringBefore('/')
        }
    }

    fun matchesDomainSet(host: String, set: Set<String>): Boolean {
        if (set.isEmpty()) return false
        var candidate = host
        while (true) {
            if (candidate in set) return true
            val dot = candidate.indexOf('.')
            if (dot < 0 || dot >= candidate.length - 1) return false
            candidate = candidate.substring(dot + 1)
        }
    }

    private fun unwrapRedirectUrl(url: String): String {
        return try {
            val uri = URI(url)
            val host = (uri.host ?: return url).lowercase(Locale.ROOT)
            val path = (uri.path ?: "").lowercase(Locale.ROOT)
            val rawQuery = uri.rawQuery ?: return url

            val targetParam = when {
                (host.contains("google.") && path == "/url") -> extractQueryParam(rawQuery, "q")
                    ?: extractQueryParam(rawQuery, "url")
                (host == "l.facebook.com" || host == "lm.facebook.com" || host == "l.messenger.com") && path.startsWith("/l.php") ->
                    extractQueryParam(rawQuery, "u")
                host == "l.instagram.com" -> extractQueryParam(rawQuery, "u")
                host == "out.reddit.com" -> extractQueryParam(rawQuery, "url")
                host == "away.vk.com" && path.startsWith("/away.php") -> extractQueryParam(rawQuery, "to")
                host == "steamcommunity.com" && path.startsWith("/linkfilter") ->
                    extractQueryParam(rawQuery, "u") ?: extractQueryParam(rawQuery, "url")
                host == "exit.sc" -> extractQueryParam(rawQuery, "url")
                host == "href.li" && rawQuery.startsWith("http") -> rawQuery
                else -> null
            } ?: return url

            val decoded = URLDecoder.decode(targetParam, "UTF-8").trim()
            if (decoded.startsWith("https://") || decoded.startsWith("http://")) decoded else url
        } catch (_: Exception) {
            url
        }
    }

    private fun extractQueryParam(rawQuery: String, key: String): String? {
        for (part in rawQuery.split('&')) {
            val eq = part.indexOf('=')
            if (eq > 0 && part.substring(0, eq).equals(key, ignoreCase = true)) {
                return part.substring(eq + 1)
            }
        }
        return null
    }

    private fun unwrapAmpUrl(url: String): String {
        return try {
            val lower = url.lowercase(Locale.ROOT)
            val ampSIdx = lower.indexOf("/amp/s/")
            if (ampSIdx > 0 && (lower.contains(".google.") || lower.contains("ampproject.org"))) {
                val target = url.substring(ampSIdx + 7)
                if (target.contains('.')) {
                    return "https://${URLDecoder.decode(target, "UTF-8").removePrefix("https://").removePrefix("http://")}"
                }
            }
            val ampIdx = lower.indexOf("/amp/")
            if (ampIdx > 0 && lower.contains(".google.")) {
                val target = url.substring(ampIdx + 5)
                if (target.contains('.') && !target.startsWith("s/")) {
                    return "https://${URLDecoder.decode(target, "UTF-8").removePrefix("https://").removePrefix("http://")}"
                }
            }
            url
        } catch (_: Exception) {
            url
        }
    }

    private fun isTrackingQueryParam(key: String): Boolean {
        if (key.startsWith("utm_") ||
            key.startsWith("hsa_") ||
            key.startsWith("mtm_") ||
            key.startsWith("pk_") ||
            key.startsWith("pd_rd_") ||
            key.startsWith("pf_rd_") ||
            key.startsWith("ga_") ||
            key.startsWith("mc_")
        ) {
            return true
        }
        return key in TRACKING_PARAMS
    }
}

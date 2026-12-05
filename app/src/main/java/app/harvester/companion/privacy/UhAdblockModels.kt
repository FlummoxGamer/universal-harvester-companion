package app.harvester.companion.privacy

import org.json.JSONArray
import org.json.JSONObject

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

package app.harvester.companion.userscript

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI

data class SensitiveSiteDecision(
    val isPaused: Boolean,
    val category: SensitiveSiteCategory? = null,
    val matchedRule: String = "",
    val host: String = "",
    val isExplicitlyAllowed: Boolean = false,
)

/**
 * Evaluates whether user-added scripts should automatically pause on a URL.
 * Applies strictly to user-added scripts and never affects built-in browser features.
 */
object UserscriptSensitiveSiteEngine {

    fun normalizeHostInput(raw: String): String {
        val trimmed = raw.trim().lowercase()
        if (trimmed.isEmpty()) return ""
        val extracted = if (trimmed.contains("://")) {
            try {
                URI(trimmed).host?.lowercase().orEmpty()
            } catch (_: Exception) {
                trimmed.substringAfter("://").substringBefore("/").substringBefore(":")
            }
        } else {
            trimmed.substringBefore("/").substringBefore(":")
        }
        return extracted.removePrefix("*.").removePrefix("www.").trim('.')
    }

    fun evaluate(ctx: Context, url: String?): SensitiveSiteDecision {
        val settings = UserscriptSettingsStore.getGlobal(ctx.applicationContext)
        return evaluate(url, settings)
    }

    fun evaluate(url: String?, settings: UserscriptGlobalSettings): SensitiveSiteDecision {
        if (url.isNullOrBlank()) return SensitiveSiteDecision(isPaused = false)
        val uri = try {
            URI(url.trim())
        } catch (_: Exception) {
            return SensitiveSiteDecision(isPaused = false)
        }
        val scheme = uri.scheme?.lowercase().orEmpty()
        if (scheme != "http" && scheme != "https") return SensitiveSiteDecision(isPaused = false)

        val fullHost = uri.host?.lowercase().orEmpty()
        val host = fullHost.removePrefix("www.")
        if (host.isBlank()) return SensitiveSiteDecision(isPaused = false)
        val path = (uri.path ?: "/").lowercase()

        if (!settings.sensitiveSiteProtectionEnabled) {
            return SensitiveSiteDecision(isPaused = false, host = host)
        }

        // Explicit user allowlist always takes precedence so user can unblock any site in 1 tap.
        if (matchesHostList(host, settings.allowedSensitiveSites)) {
            val underlying = matchSensitiveReason(fullHost, host, path, settings)
            return SensitiveSiteDecision(
                isPaused = false,
                category = underlying?.first,
                matchedRule = underlying?.second.orEmpty(),
                host = host,
                isExplicitlyAllowed = underlying != null,
            )
        }

        val hit = matchSensitiveReason(fullHost, host, path, settings)
        return if (hit != null) {
            SensitiveSiteDecision(
                isPaused = true,
                category = hit.first,
                matchedRule = hit.second,
                host = host,
            )
        } else {
            SensitiveSiteDecision(isPaused = false, host = host)
        }
    }

    private fun matchSensitiveReason(
        fullHost: String,
        host: String,
        path: String,
        settings: UserscriptGlobalSettings,
    ): Pair<SensitiveSiteCategory, String>? {
        val customHit = findMatchingRule(host, settings.customSensitiveSites)
        if (customHit != null) {
            return SensitiveSiteCategory.CUSTOM to customHit
        }

        val disabled = settings.disabledSensitiveCategories

        if (SensitiveSiteCategory.BANKING_PAYMENTS.id !in disabled) {
            findMatchingDomain(host, UserscriptSensitiveSiteCatalog.bankingDomains)?.let {
                return SensitiveSiteCategory.BANKING_PAYMENTS to it
            }
            UserscriptSensitiveSiteCatalog.bankingTldSuffixes.firstOrNull { host.endsWith(it) }?.let {
                return SensitiveSiteCategory.BANKING_PAYMENTS to "*$it"
            }
            UserscriptSensitiveSiteCatalog.bankingHostTokens.firstOrNull { fullHost.startsWith(it) }?.let {
                return SensitiveSiteCategory.BANKING_PAYMENTS to "${it}*"
            }
        }

        if (SensitiveSiteCategory.CRYPTO_WALLETS.id !in disabled) {
            findMatchingDomain(host, UserscriptSensitiveSiteCatalog.cryptoDomains)?.let {
                return SensitiveSiteCategory.CRYPTO_WALLETS to it
            }
        }

        if (SensitiveSiteCategory.AUTH_PASSWORDS.id !in disabled) {
            findMatchingDomain(host, UserscriptSensitiveSiteCatalog.authPasswordDomains)?.let {
                return SensitiveSiteCategory.AUTH_PASSWORDS to it
            }
            UserscriptSensitiveSiteCatalog.authHostPrefixes.firstOrNull { fullHost.startsWith(it) }?.let {
                return SensitiveSiteCategory.AUTH_PASSWORDS to "${it}*"
            }
        }

        if (SensitiveSiteCategory.GOV_HEALTH_TAX.id !in disabled) {
            findMatchingDomain(host, UserscriptSensitiveSiteCatalog.govHealthTaxDomains)?.let {
                return SensitiveSiteCategory.GOV_HEALTH_TAX to it
            }
            UserscriptSensitiveSiteCatalog.govTldSuffixes.firstOrNull { host.endsWith(it) }?.let {
                return SensitiveSiteCategory.GOV_HEALTH_TAX to "*$it"
            }
        }

        if (SensitiveSiteCategory.CHECKOUT_BILLING.id !in disabled) {
            UserscriptSensitiveSiteCatalog.checkoutPathHints.firstOrNull { hint ->
                path == hint || path.startsWith("$hint/") || path.startsWith("$hint?") || path.contains(hint)
            }?.let {
                return SensitiveSiteCategory.CHECKOUT_BILLING to it
            }
        }

        return null
    }

    fun allowHost(ctx: Context, rawHost: String) {
        val host = normalizeHostInput(rawHost)
        if (host.isBlank()) return
        val cur = UserscriptSettingsStore.getGlobal(ctx)
        val updatedAllowed = (cur.allowedSensitiveSites + host).distinct()
        val updatedCustom = cur.customSensitiveSites.filterNot { normalizeHostInput(it) == host }
        UserscriptSettingsStore.setGlobal(
            ctx,
            cur.copy(allowedSensitiveSites = updatedAllowed, customSensitiveSites = updatedCustom),
        )
    }

    fun revokeAllowedHost(ctx: Context, rawHost: String) {
        val host = normalizeHostInput(rawHost)
        if (host.isBlank()) return
        val cur = UserscriptSettingsStore.getGlobal(ctx)
        UserscriptSettingsStore.setGlobal(
            ctx,
            cur.copy(allowedSensitiveSites = cur.allowedSensitiveSites.filterNot { normalizeHostInput(it) == host }),
        )
    }

    fun addCustomSite(ctx: Context, rawHost: String): Boolean {
        val host = normalizeHostInput(rawHost)
        if (host.isBlank() || !host.contains('.')) return false
        val cur = UserscriptSettingsStore.getGlobal(ctx)
        val updatedCustom = (cur.customSensitiveSites + host).distinct()
        val updatedAllowed = cur.allowedSensitiveSites.filterNot { normalizeHostInput(it) == host }
        UserscriptSettingsStore.setGlobal(
            ctx,
            cur.copy(customSensitiveSites = updatedCustom, allowedSensitiveSites = updatedAllowed),
        )
        return true
    }

    fun removeCustomSite(ctx: Context, rawHost: String) {
        val host = normalizeHostInput(rawHost)
        val cur = UserscriptSettingsStore.getGlobal(ctx)
        UserscriptSettingsStore.setGlobal(
            ctx,
            cur.copy(customSensitiveSites = cur.customSensitiveSites.filterNot { normalizeHostInput(it) == host }),
        )
    }

    /**
     * Serializes the active sensitive-site shield rules to JSON for zero-latency
     * synchronous evaluation inside the content-script userscript wrapper.
     */
    fun buildBridgePolicyJson(settings: UserscriptGlobalSettings): JSONObject {
        val disabled = settings.disabledSensitiveCategories
        val domains = linkedSetOf<String>()
        val hostPrefixes = linkedSetOf<String>()
        val tldSuffixes = linkedSetOf<String>()
        val pathHints = linkedSetOf<String>()

        if (settings.sensitiveSiteProtectionEnabled) {
            domains.addAll(settings.customSensitiveSites.map(::normalizeHostInput).filter { it.isNotBlank() })

            if (SensitiveSiteCategory.BANKING_PAYMENTS.id !in disabled) {
                domains.addAll(UserscriptSensitiveSiteCatalog.bankingDomains)
                tldSuffixes.addAll(UserscriptSensitiveSiteCatalog.bankingTldSuffixes)
                hostPrefixes.addAll(UserscriptSensitiveSiteCatalog.bankingHostTokens)
            }
            if (SensitiveSiteCategory.CRYPTO_WALLETS.id !in disabled) {
                domains.addAll(UserscriptSensitiveSiteCatalog.cryptoDomains)
            }
            if (SensitiveSiteCategory.AUTH_PASSWORDS.id !in disabled) {
                domains.addAll(UserscriptSensitiveSiteCatalog.authPasswordDomains)
                hostPrefixes.addAll(UserscriptSensitiveSiteCatalog.authHostPrefixes)
            }
            if (SensitiveSiteCategory.GOV_HEALTH_TAX.id !in disabled) {
                domains.addAll(UserscriptSensitiveSiteCatalog.govHealthTaxDomains)
                tldSuffixes.addAll(UserscriptSensitiveSiteCatalog.govTldSuffixes)
            }
            if (SensitiveSiteCategory.CHECKOUT_BILLING.id !in disabled) {
                pathHints.addAll(UserscriptSensitiveSiteCatalog.checkoutPathHints)
            }
        }

        return JSONObject().apply {
            put("enabled", settings.sensitiveSiteProtectionEnabled)
            put("sensitiveInputGuard", settings.sensitiveInputGuardEnabled)
            put("allowedHosts", JSONArray(settings.allowedSensitiveSites.map(::normalizeHostInput).filter { it.isNotBlank() }))
            put("domains", JSONArray(domains.toList()))
            put("hostPrefixes", JSONArray(hostPrefixes.toList()))
            put("tldSuffixes", JSONArray(tldSuffixes.toList()))
            put("pathHints", JSONArray(pathHints.toList()))
        }
    }

    private fun matchesHostList(host: String, list: List<String>): Boolean =
        findMatchingRule(host, list) != null

    private fun findMatchingRule(host: String, list: List<String>): String? {
        for (raw in list) {
            val rule = normalizeHostInput(raw)
            if (rule.isNotEmpty() && (host == rule || host.endsWith(".$rule"))) return rule
        }
        return null
    }

    private fun findMatchingDomain(host: String, domains: Set<String>): String? {
        if (host in domains) return host
        var idx = host.indexOf('.')
        while (idx > 0 && idx < host.length - 1) {
            val parent = host.substring(idx + 1)
            if (parent in domains) return parent
            idx = host.indexOf('.', idx + 1)
        }
        return null
    }
}

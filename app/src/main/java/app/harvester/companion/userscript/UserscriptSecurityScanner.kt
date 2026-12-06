package app.harvester.companion.userscript

import app.harvester.companion.UserscriptManager
import java.net.URI

/**
 * Static and update-diff security scanner for userscripts.
 * Produces plain-language capability groups for simple user consent and flags
 * suspicious code patterns or unexpected permission/domain escalations on updates.
 */
object UserscriptSecurityScanner {

    const val CAP_NETWORK = "network"
    const val CAP_STORAGE = "storage"
    const val CAP_COOKIES = "cookies"
    const val CAP_CLIPBOARD = "clipboard"
    const val CAP_TABS = "tabs"
    const val CAP_NOTIFICATIONS = "notifications"
    const val CAP_WINDOW = "window"

    val CAPABILITY_GRANT_MAP: Map<String, Set<String>> = mapOf(
        CAP_NETWORK to setOf(
            "GM_xmlhttpRequest", "GM.xmlHttpRequest", "GM_download", "GM.download",
        ),
        CAP_STORAGE to setOf(
            "GM_getValue", "GM_setValue", "GM_deleteValue", "GM_listValues",
            "GM_getValues", "GM_setValues", "GM_deleteValues",
            "GM_addValueChangeListener", "GM_removeValueChangeListener",
            "GM.getValue", "GM.setValue", "GM.deleteValue", "GM.listValues",
            "GM.getValues", "GM.setValues", "GM.deleteValues",
            "GM.addValueChangeListener", "GM.removeValueChangeListener",
        ),
        CAP_COOKIES to setOf("GM_cookie", "GM.cookie"),
        CAP_CLIPBOARD to setOf("GM_setClipboard", "GM.setClipboard"),
        CAP_TABS to setOf(
            "GM_openInTab", "GM.openInTab", "GM_getTab", "GM.getTab",
            "GM_saveTab", "GM.saveTab", "GM_getTabs", "GM.getTabs",
        ),
        CAP_NOTIFICATIONS to setOf("GM_notification", "GM.notification"),
        CAP_WINDOW to setOf("window.close", "window.focus", "window.onurlchange"),
    )

    private val OBFUSCATED_EVAL_RE = Regex(
        """\b(?:eval|Function)\s*\(\s*(?:atob|decodeURIComponent|unescape|String\.fromCharCode)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val HEX_OBFUSCATION_RE = Regex("""\b_0x[a-f0-9]{4,}\b""", RegexOption.IGNORE_CASE)
    private val PASSWORD_ACCESS_RE = Regex(
        """type\s*=\s*['"]?password['"]?|input\[name\*=['"]?pass""",
        RegexOption.IGNORE_CASE,
    )
    private val COOKIE_READ_RE = Regex("""document\.cookie""", RegexOption.IGNORE_CASE)
    private val NETWORK_EXFIL_RE = Regex(
        """\b(?:GM_xmlhttpRequest|GM\.xmlHttpRequest|navigator\.sendBeacon|fetch\s*\()""",
        RegexOption.IGNORE_CASE,
    )
    private val WALLET_PROBE_RE = Regex(
        """\b(?:eth_sendTransaction|seed\s*phrase|mnemonic|solana\.signTransaction)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val KEYLOGGER_RE = Regex(
        """addEventListener\s*\(\s*['"]key(?:down|press|up)['"]""",
        RegexOption.IGNORE_CASE,
    )
    private val RAW_IP_HOST_RE = Regex("""^\d{1,3}(?:\.\d{1,3}){3}$""")

    fun scanInstall(
        script: UserscriptManager.Script,
        existingScript: UserscriptManager.Script? = null,
    ): UserscriptRiskReport {
        val findings = mutableListOf<UserscriptRiskFinding>()
        val groups = buildCapabilityGroups(script)
        val body = script.body
        val lowerGrants = script.grants.map { it.lowercase() }.toSet()
        val hasNetwork = groups.any { it.id == CAP_NETWORK }
        val hasCookies = groups.any { it.id == CAP_COOKIES }
        val runsOnAllSites = isAllSitesScope(script)

        // 1. Obfuscated dynamic code execution
        if (OBFUSCATED_EVAL_RE.containsMatchIn(body)) {
            findings.add(
                UserscriptRiskFinding(
                    title = "Obfuscated dynamic execution",
                    detail = "Decodes and executes hidden JavaScript at runtime (eval/Function with encoded strings).",
                    level = UserscriptRiskLevel.HIGH,
                )
            )
        }

        val hexMatches = HEX_OBFUSCATION_RE.findAll(body).take(14).count()
        if (hexMatches >= 12) {
            findings.add(
                UserscriptRiskFinding(
                    title = "Heavily obfuscated code",
                    detail = "Script source appears obfuscated, making its behavior harder to inspect.",
                    level = UserscriptRiskLevel.MEDIUM,
                )
            )
        }

        // 2. Credential / cookie / wallet exfiltration heuristics
        val hasNetCode = hasNetwork || NETWORK_EXFIL_RE.containsMatchIn(body)
        if (hasNetCode && PASSWORD_ACCESS_RE.containsMatchIn(body) && runsOnAllSites) {
            findings.add(
                UserscriptRiskFinding(
                    title = "Password field access with network permission",
                    detail = "Runs across all websites and accesses password fields while able to send network requests.",
                    level = UserscriptRiskLevel.HIGH,
                )
            )
        }
        if (hasCookies && runsOnAllSites) {
            findings.add(
                UserscriptRiskFinding(
                    title = "Broad site cookie access",
                    detail = "Requests cookie access while matching all websites, which could access active login sessions.",
                    level = UserscriptRiskLevel.HIGH,
                )
            )
        } else if (COOKIE_READ_RE.containsMatchIn(body) && hasNetwork && script.connects.any { it.trim() == "*" } && runsOnAllSites) {
            findings.add(
                UserscriptRiskFinding(
                    title = "Cookie access with unrestricted network",
                    detail = "Reads page cookies and can connect to any external domain across all sites.",
                    level = UserscriptRiskLevel.MEDIUM,
                )
            )
        }
        if (hasNetCode && WALLET_PROBE_RE.containsMatchIn(body)) {
            findings.add(
                UserscriptRiskFinding(
                    title = "Sensitive crypto wallet pattern",
                    detail = "References wallet transaction or recovery phrases alongside network requests.",
                    level = UserscriptRiskLevel.HIGH,
                )
            )
        }
        if (hasNetCode && KEYLOGGER_RE.containsMatchIn(body) && runsOnAllSites && script.connects.any { it.trim() == "*" }) {
            findings.add(
                UserscriptRiskFinding(
                    title = "Global keyboard listener with unrestricted network",
                    detail = "Listens to keyboard input on all sites while allowed to connect to any domain.",
                    level = UserscriptRiskLevel.MEDIUM,
                )
            )
        }

        // 3. Insecure or raw-IP remote @require libraries
        val insecureRequires = script.requires.filter { it.trim().startsWith("http://", ignoreCase = true) }
        if (insecureRequires.isNotEmpty()) {
            findings.add(
                UserscriptRiskFinding(
                    title = "Unencrypted external library",
                    detail = "Loads ${insecureRequires.size} external @require script(s) over plain HTTP.",
                    level = UserscriptRiskLevel.HIGH,
                )
            )
        }
        val ipRequires = script.requires.filter { req ->
            val host = extractHostOrNull(req)
            host != null && RAW_IP_HOST_RE.matches(host)
        }
        if (ipRequires.isNotEmpty()) {
            findings.add(
                UserscriptRiskFinding(
                    title = "Raw IP external library",
                    detail = "Loads external code directly from an IP address instead of a named domain.",
                    level = UserscriptRiskLevel.HIGH,
                )
            )
        }

        if (runsOnAllSites && script.connects.any { it.trim() == "*" } && "gm_xmlhttprequest" in lowerGrants) {
            findings.add(
                UserscriptRiskFinding(
                    title = "Unrestricted web & network scope",
                    detail = "Runs on every website and can make background requests to any external server.",
                    level = UserscriptRiskLevel.MEDIUM,
                )
            )
        }

        // 4. Update-diff permission & domain escalation check
        val addedCapabilities = mutableListOf<String>()
        val addedHosts = mutableListOf<String>()
        if (existingScript != null) {
            val oldCapIds = buildCapabilityGroups(existingScript).map { it.id }.toSet()
            for (g in groups) {
                if (g.id !in oldCapIds && g.id in setOf(CAP_NETWORK, CAP_COOKIES, CAP_CLIPBOARD, CAP_TABS)) {
                    addedCapabilities.add(g.title)
                }
            }
            val oldConnects = existingScript.connects.map { it.trim().lowercase() }.toSet()
            for (c in script.connects) {
                val norm = c.trim().lowercase()
                if (norm.isNotEmpty() && norm !in oldConnects) {
                    addedHosts.add(c.trim())
                }
            }
            val oldReqHosts = existingScript.requires.mapNotNull { extractHostOrNull(it) }.toSet()
            for (r in script.requires) {
                val host = extractHostOrNull(r)
                if (host != null && host !in oldReqHosts) {
                    addedHosts.add(host)
                }
            }
            if (!isAllSitesScope(existingScript) && runsOnAllSites) {
                findings.add(
                    UserscriptRiskFinding(
                        title = "Expanded to all websites",
                        detail = "Previous version only ran on specific sites, but this update requests access to all websites.",
                        level = UserscriptRiskLevel.HIGH,
                    )
                )
            }
            if (addedCapabilities.isNotEmpty()) {
                val escalatedHigh = groups.any { it.id == CAP_COOKIES && it.id !in oldCapIds }
                findings.add(
                    UserscriptRiskFinding(
                        title = "New permissions requested on update",
                        detail = "Added: ${addedCapabilities.joinToString(", ")}.",
                        level = if (escalatedHigh) UserscriptRiskLevel.HIGH else UserscriptRiskLevel.MEDIUM,
                    )
                )
            }
            if (addedHosts.isNotEmpty()) {
                val addedWildcard = addedHosts.any { it == "*" }
                findings.add(
                    UserscriptRiskFinding(
                        title = "New external domains on update",
                        detail = "Added: ${addedHosts.take(4).joinToString(", ")}${if (addedHosts.size > 4) " (+${addedHosts.size - 4} more)" else ""}.",
                        level = if (addedWildcard) UserscriptRiskLevel.HIGH else UserscriptRiskLevel.MEDIUM,
                    )
                )
            }
        }

        val highestLevel = when {
            findings.any { it.level == UserscriptRiskLevel.HIGH } -> UserscriptRiskLevel.HIGH
            findings.any { it.level == UserscriptRiskLevel.MEDIUM } -> UserscriptRiskLevel.MEDIUM
            else -> UserscriptRiskLevel.LOW
        }

        return UserscriptRiskReport(
            level = highestLevel,
            findings = findings,
            capabilityGroups = groups,
            addedCapabilities = addedCapabilities,
            addedHosts = addedHosts,
        )
    }

    fun buildCapabilityGroups(script: UserscriptManager.Script): List<UserscriptCapabilityGroup> {
        val groups = mutableListOf<UserscriptCapabilityGroup>()
        val grants = script.grants.filterNot { it.equals("none", ignoreCase = true) }
        val lowerToOrig = grants.associateBy { it.lowercase() }

        // Always summarize site access in plain language
        val siteSummary = summarizeSites(script)
        groups.add(
            UserscriptCapabilityGroup(
                id = "sites",
                title = "Read and modify websites",
                summary = siteSummary,
            )
        )

        fun matchGrants(capId: String): List<String> {
            val keys = CAPABILITY_GRANT_MAP[capId].orEmpty()
            return keys.mapNotNull { lowerToOrig[it.lowercase()] }
        }

        val netGrants = matchGrants(CAP_NETWORK)
        if (netGrants.isNotEmpty()) {
            val connectSummary = when {
                script.connects.isEmpty() -> "Can fetch data from external websites"
                script.connects.any { it.trim() == "*" } -> "Can connect to any website in the background"
                else -> "Connects to ${script.connects.take(3).joinToString(", ")}${if (script.connects.size > 3) " +${script.connects.size - 3} more" else ""}"
            }
            groups.add(UserscriptCapabilityGroup(CAP_NETWORK, "Access the internet", connectSummary, netGrants))
        }

        val cookieGrants = matchGrants(CAP_COOKIES)
        if (cookieGrants.isNotEmpty()) {
            groups.add(UserscriptCapabilityGroup(CAP_COOKIES, "Read & edit site cookies", "Can read or modify cookies on matched sites", cookieGrants))
        }

        val storageGrants = matchGrants(CAP_STORAGE)
        if (storageGrants.isNotEmpty()) {
            groups.add(UserscriptCapabilityGroup(CAP_STORAGE, "Save settings & data", "Stores preferences locally on your device", storageGrants))
        }

        val clipGrants = matchGrants(CAP_CLIPBOARD)
        if (clipGrants.isNotEmpty()) {
            groups.add(UserscriptCapabilityGroup(CAP_CLIPBOARD, "Copy to clipboard", "Can place text into your system clipboard", clipGrants))
        }

        val tabGrants = matchGrants(CAP_TABS)
        if (tabGrants.isNotEmpty()) {
            groups.add(UserscriptCapabilityGroup(CAP_TABS, "Open & manage tabs", "Can open links in new browser tabs", tabGrants))
        }

        val notifGrants = matchGrants(CAP_NOTIFICATIONS)
        if (notifGrants.isNotEmpty()) {
            groups.add(UserscriptCapabilityGroup(CAP_NOTIFICATIONS, "Show notifications", "Can display status notifications", notifGrants))
        }

        val remoteRequires = script.requires.filter { it.trim().startsWith("http", ignoreCase = true) }
        if (remoteRequires.isNotEmpty()) {
            groups.add(
                UserscriptCapabilityGroup(
                    id = "libraries",
                    title = "Load external libraries",
                    summary = "${remoteRequires.size} external helper script${if (remoteRequires.size == 1) "" else "s"}",
                    rawGrants = remoteRequires,
                )
            )
        }

        return groups
    }

    fun isAllSitesScope(script: UserscriptManager.Script): Boolean =
        script.patterns.any { p ->
            val t = p.trim().lowercase()
            t == "*" || t == "<all_urls>" || t == "*://*/*" || t == "http://*/*" || t == "https://*/*"
        }

    fun summarizeSites(script: UserscriptManager.Script): String {
        if (isAllSitesScope(script)) return "Runs on all websites"
        val cleanHosts = script.patterns.mapNotNull { pat ->
            val t = pat.trim()
            val m = Regex("""^(?:\*|https?)://([^/]+)""", RegexOption.IGNORE_CASE).find(t)
            m?.groupValues?.getOrNull(1)?.removePrefix("*.")?.removePrefix("www.")
        }.distinct()
        return when {
            cleanHosts.isEmpty() -> "${script.patterns.size} site rule${if (script.patterns.size == 1) "" else "s"}"
            cleanHosts.size == 1 -> "Runs on ${cleanHosts[0]}"
            cleanHosts.size <= 3 -> "Runs on ${cleanHosts.joinToString(", ")}"
            else -> "Runs on ${cleanHosts.take(2).joinToString(", ")} +${cleanHosts.size - 2} more"
        }
    }

    private fun extractHostOrNull(url: String): String? {
        val trimmed = url.trim().substringBefore('#')
        if (!trimmed.startsWith("http://", ignoreCase = true) && !trimmed.startsWith("https://", ignoreCase = true)) {
            return null
        }
        return try {
            URI(trimmed).host?.lowercase()?.takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            null
        }
    }
}

package app.harvester.companion.userscript

import java.net.InetAddress
import java.net.URI

/**
 * APK-side security boundary for userscript native bridge calls.
 * Preserves full web scripting capability while preventing local file access,
 * intent injection, LAN exfiltration from remote pages, executable drops, and storage OOM.
 */
object UserscriptSecurityGuard {

    const val MAX_GM_VALUE_BYTES = 2 * 1024 * 1024 // 2 MB per key
    const val MAX_GM_KEYS_PER_SCRIPT = 500
    const val MAX_BLOB_BYTES = 50 * 1024 * 1024 // 50 MB decoded download cap

    private val DANGEROUS_EXTENSIONS = setOf(
        "apk", "apks", "xapk", "dex", "so", "jar", "sh", "bat", "cmd", "exe", "msi", "obb"
    )
    private val UNSAFE_FILENAME_CHARS = Regex("""[\\/:*?"<>|\u0000-\u001F]""")

    fun extractHost(url: String?): String {
        if (url.isNullOrBlank()) return ""
        return try {
            URI(url.trim()).host?.lowercase()?.removePrefix("www.").orEmpty()
        } catch (_: Exception) {
            ""
        }
    }

    fun isHttpOrHttps(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        return try {
            val scheme = URI(url.trim()).scheme?.lowercase()
            scheme == "http" || scheme == "https"
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Validates URLs for GM_xmlhttpRequest, GM_openInTab, and GM_download.
     * Blocks non-HTTP(S) schemes and prevents remote websites from probing loopback/private LAN hosts.
     */
    fun isAllowedNetworkUrl(targetUrl: String?, pageUrl: String? = null): Boolean {
        val cleanTarget = targetUrl?.trim() ?: return false
        if (!isHttpOrHttps(cleanTarget)) return false
        val targetHost = try {
            URI(cleanTarget).host?.lowercase().orEmpty()
        } catch (_: Exception) {
            return false
        }
        if (targetHost.isBlank()) return false

        if (isPrivateOrLoopbackHost(targetHost)) {
            val pageHost = try {
                pageUrl?.let { URI(it.trim()).host?.lowercase() }.orEmpty()
            } catch (_: Exception) {
                ""
            }
            // Allow local/LAN requests only if the user is already browsing that same local host
            return pageHost.isNotBlank() && pageHost == targetHost
        }
        return true
    }

    /**
     * Enforces @connect declarations.
     * - When explicit @connect rules are declared, strictly enforces them.
     * - When no @connect rules are declared and [strictMode] is true, allows only
     *   same-site destinations (same host or shared registrable domain).
     */
    fun isAllowedByConnect(
        targetUrl: String,
        pageUrl: String?,
        connects: List<String>,
        strictMode: Boolean = false,
    ): Boolean {
        if (!isAllowedNetworkUrl(targetUrl, pageUrl)) return false

        val targetHost = try {
            URI(targetUrl.trim()).host?.lowercase().orEmpty()
        } catch (_: Exception) {
            return false
        }
        val pageHost = try {
            pageUrl?.let { URI(it.trim()).host?.lowercase() }.orEmpty()
        } catch (_: Exception) {
            ""
        }

        if (connects.isEmpty()) {
            if (!strictMode) return true
            if (pageHost.isBlank()) return false
            return isSameSite(targetHost, pageHost)
        }

        for (raw in connects) {
            val rule = raw.trim().lowercase()
            if (rule == "*") return true
            if (rule == "self" && pageHost.isNotBlank() && targetHost == pageHost) return true
            if (rule == "localhost" && (targetHost == "localhost" || targetHost == "127.0.0.1")) return true
            if (rule == targetHost) return true
            if (rule.isNotEmpty() && !rule.contains('*') && targetHost.endsWith(".$rule")) return true
        }
        return false
    }

    private fun isSameSite(a: String, b: String): Boolean {
        if (a == b) return true
        val regA = baseRegistrableDomain(a)
        val regB = baseRegistrableDomain(b)
        return regA.isNotEmpty() && regA == regB
    }

    private fun baseRegistrableDomain(host: String): String {
        val parts = host.trim('.').split('.').filter { it.isNotEmpty() }
        if (parts.size <= 2) return parts.joinToString(".")
        val last = parts.last()
        val secondLast = parts[parts.size - 2]
        val isMultiPartTld = last.length == 2 && secondLast in setOf("co", "com", "org", "net", "gov", "ac", "edu")
        return if (isMultiPartTld && parts.size >= 3) {
            parts.takeLast(3).joinToString(".")
        } else {
            parts.takeLast(2).joinToString(".")
        }
    }

    fun sanitizeFilename(rawName: String?): String {
        val base = rawName.orEmpty()
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .replace("..", "_")
            .replace(UNSAFE_FILENAME_CHARS, "_")
            .trim()
            .trimStart('.')
            .take(120)
            .ifBlank { "download_${System.currentTimeMillis()}.bin" }

        val ext = base.substringAfterLast('.', "").lowercase()
        return if (ext in DANGEROUS_EXTENSIONS) "$base.txt" else base
    }

    private fun isPrivateOrLoopbackHost(host: String): Boolean {
        val clean = host.trim('[', ']')
        if (clean == "localhost" || clean.endsWith(".localhost") || clean.endsWith(".local")) {
            return true
        }
        // Fast literal IP check without triggering DNS lookup on public hostnames
        val looksLikeIp = clean.all { it.isDigit() || it == '.' || it == ':' || it in 'a'..'f' }
        if (!looksLikeIp) return false
        return try {
            val addr = InetAddress.getByName(clean)
            addr.isLoopbackAddress ||
                addr.isAnyLocalAddress ||
                addr.isLinkLocalAddress ||
                addr.isSiteLocalAddress ||
                addr.isMulticastAddress
        } catch (_: Exception) {
            false
        }
    }
}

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
     * IO-thread network URL validator that resolves DNS hostnames and rejects
     * private, loopback, link-local, ULA, and CGNAT IP targets from remote pages.
     */
    fun isAllowedNetworkUrlWithDns(targetUrl: String?, pageUrl: String? = null): Boolean {
        if (!isAllowedNetworkUrl(targetUrl, pageUrl)) return false
        val cleanTarget = targetUrl?.trim() ?: return false
        val targetHost = try {
            URI(cleanTarget).host?.lowercase()?.trim('[', ']').orEmpty()
        } catch (_: Exception) {
            return false
        }
        if (targetHost.isBlank()) return false

        val pageHost = try {
            pageUrl?.let { URI(it.trim()).host?.lowercase()?.trim('[', ']') }.orEmpty()
        } catch (_: Exception) {
            ""
        }
        if (pageHost.isNotBlank() && pageHost == targetHost) return true

        val resolved = try {
            InetAddress.getAllByName(targetHost)
        } catch (_: Exception) {
            return false
        }
        if (resolved.isEmpty()) return false
        return resolved.none { isPrivateOrLoopbackAddress(it) }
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
        return matchesConnectPolicy(targetUrl, pageUrl, connects, strictMode)
    }

    /**
     * IO-thread @connect validator that combines connect policy with DNS IP validation.
     */
    fun isAllowedByConnectWithDns(
        targetUrl: String,
        pageUrl: String?,
        connects: List<String>,
        strictMode: Boolean = false,
    ): Boolean {
        if (!isAllowedNetworkUrlWithDns(targetUrl, pageUrl)) return false
        return matchesConnectPolicy(targetUrl, pageUrl, connects, strictMode)
    }

    private fun matchesConnectPolicy(
        targetUrl: String,
        pageUrl: String?,
        connects: List<String>,
        strictMode: Boolean,
    ): Boolean {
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
            if (rule == "localhost" && (targetHost == "localhost" || targetHost == "127.0.0.1" || targetHost == "[::1]" || targetHost == "::1")) return true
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
        if (clean == "localhost" || clean.endsWith(".localhost") || clean.endsWith(".local") || clean.endsWith(".internal")) {
            return true
        }
        // Fast literal IP check without triggering DNS lookup on main-thread callers
        val looksLikeIp = clean.all { it.isDigit() || it == '.' || it == ':' || it in 'a'..'f' }
        if (!looksLikeIp) return false
        return try {
            isPrivateOrLoopbackAddress(InetAddress.getByName(clean))
        } catch (_: Exception) {
            true
        }
    }

    private fun isPrivateOrLoopbackAddress(addr: InetAddress): Boolean {
        if (addr.isLoopbackAddress ||
            addr.isAnyLocalAddress ||
            addr.isLinkLocalAddress ||
            addr.isSiteLocalAddress ||
            addr.isMulticastAddress
        ) {
            return true
        }
        val bytes = addr.address ?: return true
        if (bytes.size == 4) {
            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
            // 100.64.0.0/10 carrier-grade NAT & 0.0.0.0/8 & 192.0.0.0/24
            if (b0 == 0) return true
            if (b0 == 100 && (b1 and 0xC0) == 64) return true
            if (b0 == 169 && b1 == 254) return true
            if (b0 == 127) return true
        } else if (bytes.size == 16) {
            val b0 = bytes[0].toInt() and 0xFF
            // IPv6 Unique Local Address (fc00::/7)
            if ((b0 and 0xFE) == 0xFC) return true
            // IPv4-mapped IPv6 (::ffff:0:0/96)
            val isV4Mapped = (0 until 10).all { bytes[it].toInt() == 0 } &&
                (bytes[10].toInt() and 0xFF) == 0xFF &&
                (bytes[11].toInt() and 0xFF) == 0xFF
            if (isV4Mapped) {
                val v4 = byteArrayOf(bytes[12], bytes[13], bytes[14], bytes[15])
                return runCatching { isPrivateOrLoopbackAddress(InetAddress.getByAddress(v4)) }.getOrDefault(true)
            }
        }
        return false
    }
}

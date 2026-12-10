package app.harvester.companion.privacy

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import app.harvester.companion.SettingsPrefs
import app.harvester.companion.UHLog
import app.harvester.companion.core.network.UhHttpClient
import java.net.IDN
import java.net.URI
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.Request
import org.json.JSONObject

// --- Section: UhHomographDetector ---

/**
 * Detects suspicious Punycode (xn--) and mixed-script IDN homograph spoofing domains
 * (e.g., Cyrillic/Greek lookalike characters posing as Latin brand names).
 */
object UhHomographDetector {

    private val CONFUSABLE_SCRIPTS = setOf(
        Character.UnicodeScript.CYRILLIC,
        Character.UnicodeScript.GREEK,
        Character.UnicodeScript.CHEROKEE,
        Character.UnicodeScript.ARMENIAN,
    )

    fun inspectUrl(urlStr: String): HomographWarning? {
        if (urlStr.isBlank() || (!urlStr.startsWith("http://") && !urlStr.startsWith("https://"))) {
            return null
        }
        val rawHost = try {
            URI(urlStr).host?.lowercase(Locale.ROOT)?.trim()?.removeSuffix(".") ?: return null
        } catch (_: Exception) {
            return null
        }
        if (rawHost.isBlank()) return null

        val asciiHost = try {
            IDN.toASCII(rawHost).lowercase(Locale.ROOT)
        } catch (_: Exception) {
            rawHost
        }
        val unicodeHost = try {
            IDN.toUnicode(asciiHost).lowercase(Locale.ROOT)
        } catch (_: Exception) {
            rawHost
        }

        val hasPunycode = asciiHost.split('.').any { it.startsWith("xn--") }
        val hasNonAscii = unicodeHost.any { it.code > 127 }
        if (!hasPunycode && !hasNonAscii) return null

        val labels = unicodeHost.split('.')
        for (label in labels) {
            if (label.isEmpty()) continue
            var hasLatin = false
            var hasConfusable = false
            var hasOtherNonLatin = false
            var confusableCount = 0

            var i = 0
            while (i < label.length) {
                val cp = label.codePointAt(i)
                i += Character.charCount(cp)
                if (cp in '0'.code..'9'.code || cp == '-'.code) continue
                val script = Character.UnicodeScript.of(cp)
                when {
                    script == Character.UnicodeScript.LATIN -> hasLatin = true
                    script in CONFUSABLE_SCRIPTS -> {
                        hasConfusable = true
                        confusableCount++
                    }
                    script != Character.UnicodeScript.COMMON && script != Character.UnicodeScript.INHERITED -> {
                        hasOtherNonLatin = true
                    }
                }
            }

            // 1) Mixed Latin + Cyrillic/Greek/Cherokee/Armenian inside the same label (classic spoof)
            if (hasLatin && hasConfusable) {
                return HomographWarning(
                    asciiHost = asciiHost,
                    unicodeHost = unicodeHost,
                    reason = "Mixed lookalike characters detected in domain name",
                )
            }

            // 2) Whole-label confusable Cyrillic/Greek/Cherokee under a Latin TLD (.com/.net/.org/.io/.co)
            val tld = labels.lastOrNull().orEmpty()
            val latinTld = tld in setOf("com", "net", "org", "io", "co", "app", "dev", "gov", "edu", "bank", "pay")
            if (latinTld && hasConfusable && !hasOtherNonLatin && confusableCount >= 2 && label != tld) {
                return HomographWarning(
                    asciiHost = asciiHost,
                    unicodeHost = unicodeHost,
                    reason = "Internationalized lookalike domain ($asciiHost)",
                )
            }
        }
        return null
    }
}

// --- Section: UhCnameUnmasker ---

/**
 * Non-blocking cached DoH CNAME cloaking resolver.
 * Resolves first-party subdomains asynchronously against DNS-over-HTTPS (JSON API)
 * and caches canonical CNAME targets for 12 hours so zero latency is ever added to page loads.
 */
object UhCnameUnmasker {

    private const val CACHE_TTL_MS = 12L * 60L * 60L * 1000L
    private const val MAX_CACHE_ENTRIES = 1200

    data class CnameCacheEntry(
        val canonicalTarget: String, // empty string means "no CNAME / clean"
        val resolvedAtMs: Long,
    )

    private val cache = ConcurrentHashMap<String, CnameCacheEntry>()
    private val inFlight = ConcurrentHashMap.newKeySet<String>()

    fun getCachedTarget(host: String): String? {
        val clean = host.trim().lowercase(Locale.ROOT)
        val entry = cache[clean] ?: return null
        if (System.currentTimeMillis() - entry.resolvedAtMs > CACHE_TTL_MS) {
            cache.remove(clean)
            return null
        }
        return entry.canonicalTarget
    }

    /**
     * Resolves a subdomain's canonical CNAME target via DoH JSON API (Cloudflare 1.1.1.1).
     * Returns the canonical target hostname (lowercase, no trailing dot), or "" if none/failed.
     */
    fun resolveCnameBlocking(host: String): String {
        val clean = host.trim().lowercase(Locale.ROOT).removeSuffix(".")
        if (!isEligibleSubdomain(clean)) return ""

        getCachedTarget(clean)?.let { return it }
        if (!inFlight.add(clean)) return ""

        return try {
            val encoded = URLEncoder.encode(clean, "UTF-8")
            val url = "https://cloudflare-dns.com/dns-query?name=$encoded&type=CNAME"
            val req = Request.Builder()
                .url(url)
                .header("Accept", "application/dns-json")
                .header("User-Agent", UhHttpClient.DEFAULT_USER_AGENT)
                .build()

            var canonical = ""
            UhHttpClient.client.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val body = resp.body?.string().orEmpty()
                    if (body.isNotBlank()) {
                        val json = JSONObject(body)
                        val answers = json.optJSONArray("Answer")
                        if (answers != null) {
                            // Follow chain to the final CNAME record (type == 5)
                            for (i in 0 until answers.length()) {
                                val rec = answers.optJSONObject(i) ?: continue
                                if (rec.optInt("type", 0) == 5) {
                                    val data = rec.optString("data", "")
                                        .trim()
                                        .lowercase(Locale.ROOT)
                                        .removeSuffix(".")
                                    if (data.contains('.') && data != clean) {
                                        canonical = data
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (cache.size > MAX_CACHE_ENTRIES) {
                val now = System.currentTimeMillis()
                cache.entries.removeIf { now - it.value.resolvedAtMs > CACHE_TTL_MS }
                if (cache.size > MAX_CACHE_ENTRIES) cache.clear()
            }
            cache[clean] = CnameCacheEntry(canonical, System.currentTimeMillis())
            canonical
        } catch (e: Exception) {
            UHLog.w("cname", "DoH CNAME lookup skipped for $clean: ${e.message}")
            ""
        } finally {
            inFlight.remove(clean)
        }
    }

    private fun isEligibleSubdomain(host: String): Boolean {
        if (host.length < 6 || host.length > 220) return false
        val parts = host.split('.')
        // Only subdomains (3+ labels) can be CNAME-cloaked per RFC 1034
        if (parts.size < 3) return false
        if (parts[0] == "www" && parts.size == 3) return false
        // Skip IP literals
        if (host.all { it in '0'..'9' || it == '.' || it == ':' }) return false
        return true
    }
}

// --- Section: VpnNetworkMonitor ---

/**
 * Monitors active Android VPN tunnels and system Private DNS so Secure DNS
 * automatically yields to VPN/system resolvers and re-engages when disconnected.
 */
object VpnNetworkMonitor {

    private val registered = AtomicBoolean(false)

    @Volatile
    private var lastYieldActive: Boolean = false

    @Volatile
    private var vpnCallback: ConnectivityManager.NetworkCallback? = null

    @Volatile
    private var defaultCallback: ConnectivityManager.NetworkCallback? = null

    fun init(ctx: Context) {
        if (!registered.compareAndSet(false, true)) return
        val appCtx = ctx.applicationContext
        lastYieldActive = isVpnOrPrivateDnsActive(appCtx)

        val cm = appCtx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        if (cm == null) {
            registered.set(false)
            return
        }

        val vpnCb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = onNetworkChanged(appCtx)
            override fun onLost(network: Network) = onNetworkChanged(appCtx)
        }
        val defCb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = onNetworkChanged(appCtx)
            override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) =
                onNetworkChanged(appCtx)
            override fun onLost(network: Network) = onNetworkChanged(appCtx)
        }

        runCatching {
            val vpnRequest = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_VPN)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                .build()
            cm.registerNetworkCallback(vpnRequest, vpnCb)
            vpnCallback = vpnCb
            cm.registerDefaultNetworkCallback(defCb)
            defaultCallback = defCb
        }.onFailure { err ->
            vpnCallback?.let { cb -> runCatching { cm.unregisterNetworkCallback(cb) } }
            defaultCallback?.let { cb -> runCatching { cm.unregisterNetworkCallback(cb) } }
            vpnCallback = null
            defaultCallback = null
            registered.set(false)
            UHLog.w("dns", "Network monitor callback unavailable: ${err.message}")
        }
    }

    fun unregister(ctx: Context) {
        if (!registered.compareAndSet(true, false)) return
        val cm = ctx.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        if (cm != null) {
            vpnCallback?.let { cb -> runCatching { cm.unregisterNetworkCallback(cb) } }
            defaultCallback?.let { cb -> runCatching { cm.unregisterNetworkCallback(cb) } }
        }
        vpnCallback = null
        defaultCallback = null
    }

    private fun onNetworkChanged(appCtx: Context) {
        val nowYield = isVpnOrPrivateDnsActive(appCtx)
        if (nowYield == lastYieldActive) return
        lastYieldActive = nowYield

        val dohCode = SettingsPrefs.getInt(appCtx, SettingsPrefs.K_ADV_DOH_PROVIDER, DohProvider.DEFAULT_PROVIDER.code)
        if (dohCode != DohProvider.OFF.code || IspBlockRecoveryState.isSessionDohActive()) {
            UHLog.d("dns", "VPN/PrivateDNS yield state changed (yield=$nowYield); refreshing DoH")
            UhDohConfig.resetFailover()
            UhPrivacyController.applyAllToEngine(appCtx)
        }
    }

    /**
     * Returns true if Android currently routes through a VPN tunnel or active system Private DNS.
     */
    fun isVpnOrPrivateDnsActive(ctx: Context): Boolean {
        return try {
            val cm = ctx.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return false
            val activeNet = cm.activeNetwork
            if (activeNet != null) {
                val caps = cm.getNetworkCapabilities(activeNet)
                if (caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
                    return true
                }
                val lp = cm.getLinkProperties(activeNet)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && lp != null && lp.isPrivateDnsActive) {
                    return true
                }
            }
            @Suppress("DEPRECATION")
            cm.allNetworks.any { net ->
                cm.getNetworkCapabilities(net)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
            }
        } catch (_: Exception) {
            false
        }
    }
}

// --- Section: UhNavigationCompatState ---

data class LiveNavigationTarget(
    val url: String,
    val host: String,
    val updatedAtMs: Long = System.currentTimeMillis(),
)

/**
 * Tracks active main-frame destination URLs ahead of delayed location callbacks so the
 * address bar stays immediately accurate during redirects and slow handshakes.
 */
object UhNavigationCompatState {

    private const val LIVE_TARGET_MAX_AGE_MS = 45_000L

    private val BENIGN_ABORT_TOKENS = listOf(
        "NS_BINDING_ABORTED",
        "NS_BINDING_CANCELLED_OLD_LOAD",
        "NS_ERROR_ABORT",
        "2152398850",
        "0x804b0002",
        "2147500036",
        "0x80004004",
    )

    private val _liveNavigationTarget = MutableStateFlow<LiveNavigationTarget?>(null)
    val liveNavigationTarget: StateFlow<LiveNavigationTarget?> = _liveNavigationTarget.asStateFlow()

    fun isBenignNavigationAbort(errorCode: String?): Boolean {
        val clean = errorCode.orEmpty().trim()
        if (clean.isBlank()) return true
        return BENIGN_ABORT_TOKENS.any { clean.contains(it, ignoreCase = true) }
    }

    private fun isSearchRedirectWrapper(url: String): Boolean {
        val lower = url.lowercase()
        return lower.contains("/go/") && lower.contains("search.") ||
            lower.contains("google.com/url?") ||
            lower.contains("l.facebook.com/l.php") ||
            lower.contains("out.reddit.com/")
    }

    fun onMainFrameNavigating(url: String, host: String) {
        val cleanUrl = url.trim()
        val isHttp = cleanUrl.startsWith("http://", ignoreCase = true) ||
            cleanUrl.startsWith("https://", ignoreCase = true)
        val cleanHost = UhShieldEngine.normalizeHost(host.ifBlank { cleanUrl })
        if (!isHttp || cleanHost.isBlank()) return
        if (isSearchRedirectWrapper(cleanUrl)) return

        _liveNavigationTarget.value = LiveNavigationTarget(
            url = cleanUrl,
            host = cleanHost,
            updatedAtMs = System.currentTimeMillis(),
        )
    }

    fun onMainFrameCommitted(url: String, host: String) {
        val cleanHost = UhShieldEngine.normalizeHost(host.ifBlank { url })
        val cur = _liveNavigationTarget.value ?: return
        if (cleanHost.isNotBlank() && cleanHost == cur.host) {
            _liveNavigationTarget.value = null
        }
    }

    fun clearLiveNavigationTarget() {
        _liveNavigationTarget.value = null
    }

    fun resolveEffectiveDisplayUrl(
        rawTabUrl: String,
        isPageLoading: Boolean,
        pendingUrl: String,
        liveTarget: LiveNavigationTarget?,
    ): String {
        val freshTarget = liveTarget?.takeIf {
            it.url.isNotBlank() &&
                (System.currentTimeMillis() - it.updatedAtMs) < LIVE_TARGET_MAX_AGE_MS
        }
        val cleanPending = pendingUrl.trim().takeIf {
            it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true)
        }.orEmpty()

        if (rawTabUrl.isBlank() || rawTabUrl == "about:blank") {
            return freshTarget?.url ?: cleanPending
        }
        if (isPageLoading && freshTarget != null && !freshTarget.url.equals(rawTabUrl, ignoreCase = true)) {
            return freshTarget.url
        }
        return rawTabUrl
    }
}

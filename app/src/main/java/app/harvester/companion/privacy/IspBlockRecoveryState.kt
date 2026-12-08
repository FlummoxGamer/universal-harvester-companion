package app.harvester.companion.privacy

import android.content.Context
import android.os.Handler
import android.os.Looper
import app.harvester.companion.SettingsPrefs
import app.harvester.companion.UHApp
import app.harvester.companion.UHLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.InetAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Near-instant silent ISP-block detector and session-level DoH auto-recovery.
 * When Secure DNS is OFF and an ISP blackholes, sinkholes, or resets a navigation,
 * verifies reachability via fast parallel DoH probe (~150-300ms) and silently enables
 * session DoH + reloads the tab with zero UI pill clutter.
 */
object IspBlockRecoveryState {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val sessionDohEnabled = AtomicBoolean(false)

    private val sessionBlockedHosts = ConcurrentHashMap.newKeySet<String>()
    private val activeWatchdogs = ConcurrentHashMap<String, Job>()
    private val recentlyReloadedHosts = ConcurrentHashMap<String, Long>()

    private val probeClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(1200L, TimeUnit.MILLISECONDS)
            .readTimeout(1200L, TimeUnit.MILLISECONDS)
            .callTimeout(1800L, TimeUnit.MILLISECONDS)
            .retryOnConnectionFailure(false)
            .build()
    }

    private val ISP_BLOCK_ERROR_TOKENS = listOf(
        "UNKNOWN_HOST",
        "CONNECTION_REFUSED",
        "NET_RESET",
        "NET_INTERRUPT",
        "NET_TIMEOUT",
        "SSL_ERROR_BAD_CERT_DOMAIN",
        "SEC_ERROR_UNKNOWN_ISSUER",
        "NS_ERROR_PROXY_CONNECTION_REFUSED",
        "ERROR_UNKNOWN_HOST",
        "ERROR_CONNECTION_REFUSED",
        "ERROR_NET_RESET",
        "ERROR_NET_TIMEOUT",
        "PR_CONNECT_RESET_ERROR",
        "PR_END_OF_FILE_ERROR",
    )

    private val DOH_PROBE_ENDPOINTS = listOf(
        "https://1.1.1.1/dns-query?name=%s&type=A",
        "https://9.9.9.9:5053/dns-query?name=%s&type=A",
        "https://8.8.8.8/resolve?name=%s&type=A",
    )

    fun isSessionDohActive(): Boolean = sessionDohEnabled.get()

    fun clearSessionOverride() {
        sessionDohEnabled.set(false)
        sessionBlockedHosts.clear()
        activeWatchdogs.values.forEach { it.cancel() }
        activeWatchdogs.clear()
    }

    /**
     * Called as soon as a main-frame navigation starts. If Secure DNS is OFF, runs a fast
     * non-blocking 750ms stall watchdog so ISP blackhole drops don't wait 30+ seconds.
     */
    fun onMainFrameStarted(ctx: Context, url: String) {
        if (!isHttpUrl(url)) return
        val host = UhShieldEngine.normalizeHost(url)
        if (host.isBlank() || isPrivateOrLocalHost(host)) return

        val appCtx = ctx.applicationContext
        val dohCode = SettingsPrefs.getInt(appCtx, SettingsPrefs.K_ADV_DOH_PROVIDER, DohProvider.DEFAULT_PROVIDER.code)
        if (dohCode != DohProvider.OFF.code || sessionDohEnabled.get()) return
        if (VpnNetworkMonitor.isVpnOrPrivateDnsActive(appCtx)) return

        activeWatchdogs.remove(host)?.cancel()
        val job = scope.launch {
            delay(750L)
            if (sessionDohEnabled.get()) return@launch
            val osIps = resolveOsIpsFast(host)
            val osSuspicious = osIps.isEmpty() || osIps.any { isSinkholeIp(it) }
            if (osSuspicious && probeDohReachable(host)) {
                activateSilentSessionDohAndReload(appCtx, host, url, "fast-watchdog")
            }
        }
        activeWatchdogs[host] = job
    }

    fun onHostCommitted(host: String) {
        if (host.isBlank()) return
        activeWatchdogs.remove(host.lowercase())?.cancel()
    }

    fun onMainFrameError(ctx: Context, url: String, error: String) {
        if (!isHttpUrl(url)) return
        val upperErr = error.uppercase()
        if (ISP_BLOCK_ERROR_TOKENS.none { upperErr.contains(it) }) return

        val appCtx = ctx.applicationContext
        if (VpnNetworkMonitor.isVpnOrPrivateDnsActive(appCtx)) return

        val host = UhShieldEngine.normalizeHost(url)
        if (host.isBlank() || isPrivateOrLocalHost(host)) return
        activeWatchdogs.remove(host)?.cancel()

        val dohCode = SettingsPrefs.getInt(appCtx, SettingsPrefs.K_ADV_DOH_PROVIDER, DohProvider.DEFAULT_PROVIDER.code)
        // If DoH is already active (configured or session) and still hitting DNS/timeout failure,
        // auto-failover to a healthy secondary DoH resolver instead of leaking to ISP DNS.
        if (dohCode != DohProvider.OFF.code || sessionDohEnabled.get()) {
            if (upperErr.contains("UNKNOWN_HOST") || upperErr.contains("NET_TIMEOUT") || upperErr.contains("NET_RESET")) {
                UhDohConfig.advanceFailover(appCtx) {
                    reloadCurrentTab(appCtx, url)
                }
            }
            return
        }

        // Secure DNS is OFF: verify via fast DoH probe and silently activate session DoH
        scope.launch {
            if (probeDohReachable(host)) {
                activateSilentSessionDohAndReload(appCtx, host, url, error.take(48))
            }
        }
    }

    private fun activateSilentSessionDohAndReload(ctx: Context, host: String, url: String, reason: String) {
        val now = System.currentTimeMillis()
        val prevReload = recentlyReloadedHosts[host] ?: 0L
        if (now - prevReload < 6_000L) return
        recentlyReloadedHosts[host] = now

        sessionBlockedHosts.add(host)
        val firstActivation = sessionDohEnabled.compareAndSet(false, true)
        UHLog.i("dns", "Silent ISP-block recovery ($reason) for $host -> session DoH active (first=$firstActivation)")
        UhPrivacyController.applyAllToEngine(ctx) {
            reloadCurrentTab(ctx, url)
        }
    }

    private fun reloadCurrentTab(ctx: Context, fallbackUrl: String) {
        mainHandler.postDelayed({
            try {
                val components = (ctx.applicationContext as? UHApp)?.components ?: return@postDelayed
                val selectedId = components.store.state.selectedTabId
                if (!selectedId.isNullOrBlank()) {
                    components.useCases.sessionUseCases.reload(selectedId)
                } else if (fallbackUrl.isNotBlank()) {
                    components.useCases.sessionUseCases.loadUrl(fallbackUrl)
                }
            } catch (e: Exception) {
                UHLog.w("dns", "Auto-reload after DoH switch skipped: ${e.message}")
            }
        }, 220L)
    }

    private fun resolveOsIpsFast(host: String): List<String> {
        return try {
            InetAddress.getAllByName(host).mapNotNull { it.hostAddress }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun probeDohReachable(host: String): Boolean {
        for (template in DOH_PROBE_ENDPOINTS) {
            try {
                val req = Request.Builder()
                    .url(String.format(template, host))
                    .header("Accept", "application/dns-json")
                    .get()
                    .build()
                probeClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) continue
                    val body = resp.body?.string().orEmpty()
                    if (body.isBlank()) continue
                    val json = JSONObject(body)
                    if (json.optInt("Status", -1) != 0) continue
                    val answers = json.optJSONArray("Answer") ?: continue
                    for (i in 0 until answers.length()) {
                        val data = answers.optJSONObject(i)?.optString("data").orEmpty()
                        if (data.isNotBlank() && !isSinkholeIp(data)) {
                            return true
                        }
                    }
                }
            } catch (_: Exception) {
                // Try next DoH probe endpoint
            }
        }
        return false
    }

    private fun isHttpUrl(url: String): Boolean =
        url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true)

    private fun isPrivateOrLocalHost(host: String): Boolean {
        val h = host.lowercase()
        return h == "localhost" ||
            h.endsWith(".local") ||
            h.endsWith(".lan") ||
            h.endsWith(".internal") ||
            isSinkholeIp(h)
    }

    private fun isSinkholeIp(ip: String): Boolean {
        return ip == "0.0.0.0" ||
            ip == "127.0.0.1" ||
            ip == "::" ||
            ip == "::1" ||
            ip.startsWith("10.") ||
            ip.startsWith("192.168.") ||
            ip.startsWith("169.254.") ||
            ip.startsWith("100.64.") ||
            (ip.startsWith("172.") && ip.split(".").getOrNull(1)?.toIntOrNull() in 16..31)
    }
}

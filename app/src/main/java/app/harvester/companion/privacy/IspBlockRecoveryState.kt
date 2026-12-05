package app.harvester.companion.privacy

import android.content.Context
import app.harvester.companion.SettingsPrefs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicLong

data class IspBlockEvent(
    val id: Long,
    val host: String,
    val url: String,
    val errorCode: String,
)

/**
 * Tracks main-frame DNS/reset load failures when Secure DNS is OFF and no VPN is active,
 * surfacing a 1-tap Smart DNS unblock action for ISP-restricted websites.
 */
object IspBlockRecoveryState {

    private val seq = AtomicLong(1L)
    private val _event = MutableStateFlow<IspBlockEvent?>(null)
    val event: StateFlow<IspBlockEvent?> = _event.asStateFlow()

    @Volatile
    private var dismissedHosts: Set<String> = emptySet()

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
    )

    fun onMainFrameError(ctx: Context, url: String, error: String) {
        if (url.isBlank() || (!url.startsWith("http://") && !url.startsWith("https://"))) return
        val upperErr = error.uppercase()
        if (ISP_BLOCK_ERROR_TOKENS.none { upperErr.contains(it) }) return

        val dohCode = SettingsPrefs.getInt(ctx, SettingsPrefs.K_ADV_DOH_PROVIDER, DohProvider.OFF.code)
        if (dohCode != DohProvider.OFF.code) return
        if (VpnNetworkMonitor.isVpnOrPrivateDnsActive(ctx)) return

        val host = UhShieldEngine.normalizeHost(url)
        if (host.isBlank() || host in dismissedHosts) return

        _event.value = IspBlockEvent(
            id = seq.incrementAndGet(),
            host = host,
            url = url,
            errorCode = error.take(80),
        )
    }

    fun onHostCommitted(host: String) {
        val current = _event.value ?: return
        if (host.isNotBlank() && current.host.equals(host, ignoreCase = true)) {
            _event.value = null
        }
    }

    fun dismiss(host: String? = null) {
        if (!host.isNullOrBlank()) {
            dismissedHosts = dismissedHosts + host.lowercase()
        }
        _event.value = null
    }

    fun clearAll() {
        _event.value = null
    }
}

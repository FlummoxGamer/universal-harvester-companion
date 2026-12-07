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
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Monitors active Android VPN tunnels and system Private DNS so Secure DNS
 * automatically yields to VPN/system resolvers and re-engages when disconnected.
 */
object VpnNetworkMonitor {

    private val registered = AtomicBoolean(false)

    @Volatile
    private var lastYieldActive: Boolean = false

    fun init(ctx: Context) {
        if (!registered.compareAndSet(false, true)) return
        val appCtx = ctx.applicationContext
        lastYieldActive = isVpnOrPrivateDnsActive(appCtx)

        runCatching {
            val cm = appCtx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
            val vpnRequest = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_VPN)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                .build()
            cm.registerNetworkCallback(
                vpnRequest,
                object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) = onNetworkChanged(appCtx)
                    override fun onLost(network: Network) = onNetworkChanged(appCtx)
                },
            )
            cm.registerDefaultNetworkCallback(
                object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) = onNetworkChanged(appCtx)
                    override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) =
                        onNetworkChanged(appCtx)
                    override fun onLost(network: Network) = onNetworkChanged(appCtx)
                },
            )
        }.onFailure { err ->
            UHLog.w("dns", "Network monitor callback unavailable: ${err.message}")
        }
    }

    private fun onNetworkChanged(appCtx: Context) {
        UhGeoIpSyncManager.onNetworkChanged(appCtx)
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

package app.harvester.companion.privacy

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import app.harvester.companion.SettingsPrefs
import app.harvester.companion.UHLog
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Monitors active Android VPN tunnels and system Private DNS so Smart Auto Secure DNS
 * automatically yields to VPN/system resolvers and re-engages cleanly when VPN disconnects.
 */
object VpnNetworkMonitor {

    private val registered = AtomicBoolean(false)

    @Volatile
    private var lastVpnActive: Boolean = false

    fun init(ctx: Context) {
        if (!registered.compareAndSet(false, true)) return
        val appCtx = ctx.applicationContext
        lastVpnActive = isVpnOrPrivateDnsActive(appCtx)

        runCatching {
            val cm = appCtx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
            val request = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_VPN)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                .build()
            cm.registerNetworkCallback(
                request,
                object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) {
                        onNetworkChanged(appCtx)
                    }

                    override fun onLost(network: Network) {
                        onNetworkChanged(appCtx)
                    }
                },
            )
        }.onFailure { err ->
            UHLog.w("dns", "VPN monitor callback unavailable: ${err.message}")
        }
    }

    private fun onNetworkChanged(appCtx: Context) {
        val nowVpn = isVpnOrPrivateDnsActive(appCtx)
        if (nowVpn == lastVpnActive) return
        lastVpnActive = nowVpn

        val dohCode = SettingsPrefs.getInt(appCtx, SettingsPrefs.K_ADV_DOH_PROVIDER, DohProvider.OFF.code)
        if (dohCode == DohProvider.SMART_AUTO.code) {
            UHLog.d("dns", "VPN state changed (active=$nowVpn); refreshing Smart Auto DoH")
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
                if (lp != null && lp.isPrivateDnsActive) {
                    return true
                }
            }
            // Fallback check across all networks for split-tunnel VPNs
            @Suppress("DEPRECATION")
            cm.allNetworks.any { net ->
                cm.getNetworkCapabilities(net)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
            }
        } catch (_: Exception) {
            false
        }
    }
}

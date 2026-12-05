package app.harvester.companion.update

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager

/**
 * Evaluates connectivity, network-policy, and battery constraints for automatic and manual update downloads.
 */
internal object UpdateGuards {

    private const val LOW_BATTERY_THRESHOLD_PCT = 15

    fun isNetworkConnected(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    fun isOnWifi(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    }

    fun isOnCellular(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
    }

    fun isMeteredConnection(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        return cm.isActiveNetworkMetered
    }

    fun isBatteryLowAndUnplugged(context: Context, thresholdPct: Int = LOW_BATTERY_THRESHOLD_PCT): Boolean {
        val batteryIntent = runCatching {
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull() ?: return false
        val status = batteryIntent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
        if (isCharging) return false
        val level = batteryIntent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = batteryIntent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        if (level < 0 || scale <= 0) return false
        val pct = (level * 100f) / scale
        return pct <= thresholdPct
    }

    fun networkBlockReason(context: Context, policy: UpdateNetworkPolicy): String? {
        if (!isNetworkConnected(context)) return "No internet connection"
        return when (policy) {
            UpdateNetworkPolicy.ANY -> null
            UpdateNetworkPolicy.WIFI_ONLY -> {
                if (!isOnWifi(context) || isMeteredConnection(context)) {
                    "Waiting for unmetered Wi-Fi"
                } else null
            }
            UpdateNetworkPolicy.MOBILE_DATA -> {
                if (!isOnCellular(context)) "Waiting for mobile data" else null
            }
        }
    }

    fun autoDownloadBlockReason(context: Context, policy: UpdateNetworkPolicy): String? {
        networkBlockReason(context, policy)?.let { return it }
        if (isBatteryLowAndUnplugged(context)) {
            return "Paused while battery is low (≤ $LOW_BATTERY_THRESHOLD_PCT%)"
        }
        return null
    }
}

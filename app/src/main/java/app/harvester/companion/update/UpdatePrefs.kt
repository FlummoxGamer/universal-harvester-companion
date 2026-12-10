package app.harvester.companion.update

import android.content.Context
import app.harvester.companion.SettingsPrefs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

internal object UpdatePrefs {

    private const val K_AUTO_CHECK = "update_auto_check"
    private const val K_AUTO_DOWNLOAD = "update_auto_download"
    private const val K_NETWORK_POLICY = "update_network_policy"
    private const val K_CHANNEL = "update_channel"
    private const val K_SKIPPED_CODE = "update_skipped_version_code"
    private const val K_SKIPPED_CHANNEL = "update_skipped_channel"
    private const val K_LAST_CHECKED_MS = "update_last_checked_ms"
    private const val K_ACTIVE_CODE = "update_active_version_code"
    private const val K_ACTIVE_NAME = "update_active_version_name"
    private const val K_ACTIVE_URL = "update_active_url"
    private const val K_ACTIVE_SHA256 = "update_active_sha256"
    private const val K_ACTIVE_AUTO = "update_active_auto"
    private const val K_LAST_KNOWN_VERSION_CODE = "update_last_known_version_code"

    private val _channelFlow = MutableStateFlow<UpdateChannel?>(null)
    private val _autoCheckFlow = MutableStateFlow<Boolean?>(null)
    private val _autoDownloadFlow = MutableStateFlow<Boolean?>(null)
    private val _networkPolicyFlow = MutableStateFlow<UpdateNetworkPolicy?>(null)

    fun channelFlow(ctx: Context): StateFlow<UpdateChannel> {
        if (_channelFlow.value == null) {
            _channelFlow.value = getChannel(ctx)
        }
        @Suppress("UNCHECKED_CAST")
        return _channelFlow.asStateFlow() as StateFlow<UpdateChannel>
    }

    fun autoCheckFlow(ctx: Context): StateFlow<Boolean> {
        if (_autoCheckFlow.value == null) {
            _autoCheckFlow.value = isAutoCheckEnabled(ctx)
        }
        @Suppress("UNCHECKED_CAST")
        return _autoCheckFlow.asStateFlow() as StateFlow<Boolean>
    }

    fun autoDownloadFlow(ctx: Context): StateFlow<Boolean> {
        if (_autoDownloadFlow.value == null) {
            _autoDownloadFlow.value = isAutoDownloadEnabled(ctx)
        }
        @Suppress("UNCHECKED_CAST")
        return _autoDownloadFlow.asStateFlow() as StateFlow<Boolean>
    }

    fun networkPolicyFlow(ctx: Context): StateFlow<UpdateNetworkPolicy> {
        if (_networkPolicyFlow.value == null) {
            _networkPolicyFlow.value = getNetworkPolicy(ctx)
        }
        @Suppress("UNCHECKED_CAST")
        return _networkPolicyFlow.asStateFlow() as StateFlow<UpdateNetworkPolicy>
    }

    fun getChannel(ctx: Context): UpdateChannel {
        val raw = SettingsPrefs.getString(ctx, K_CHANNEL, "")
        return if (raw.isBlank()) UpdateMirrorResolver.defaultChannel() else UpdateChannel.fromId(raw)
    }

    fun setChannel(ctx: Context, channel: UpdateChannel) {
        SettingsPrefs.setString(ctx, K_CHANNEL, channel.id)
        _channelFlow.value = channel
    }

    fun isAutoCheckEnabled(ctx: Context): Boolean =
        SettingsPrefs.getBool(ctx, K_AUTO_CHECK, true)

    fun setAutoCheckEnabled(ctx: Context, enabled: Boolean) {
        SettingsPrefs.setBool(ctx, K_AUTO_CHECK, enabled)
        _autoCheckFlow.value = enabled
    }

    fun isAutoDownloadEnabled(ctx: Context): Boolean =
        SettingsPrefs.getBool(ctx, K_AUTO_DOWNLOAD, false)

    fun setAutoDownloadEnabled(ctx: Context, enabled: Boolean) {
        SettingsPrefs.setBool(ctx, K_AUTO_DOWNLOAD, enabled)
        _autoDownloadFlow.value = enabled
    }

    fun getNetworkPolicy(ctx: Context): UpdateNetworkPolicy =
        UpdateNetworkPolicy.fromId(SettingsPrefs.getString(ctx, K_NETWORK_POLICY, UpdateNetworkPolicy.WIFI_ONLY.id))

    fun setNetworkPolicy(ctx: Context, policy: UpdateNetworkPolicy) {
        SettingsPrefs.setString(ctx, K_NETWORK_POLICY, policy.id)
        _networkPolicyFlow.value = policy
    }

    fun getSkippedVersionCode(ctx: Context): Int = SettingsPrefs.getInt(ctx, K_SKIPPED_CODE, 0)

    fun getSkippedChannel(ctx: Context): String = SettingsPrefs.getString(ctx, K_SKIPPED_CHANNEL, "")

    fun isVersionSkipped(ctx: Context, versionCode: Int, channel: UpdateChannel): Boolean {
        return getSkippedVersionCode(ctx) == versionCode &&
            getSkippedChannel(ctx).equals(channel.id, ignoreCase = true)
    }

    fun setSkippedVersion(ctx: Context, versionCode: Int, channel: UpdateChannel) {
        SettingsPrefs.setInt(ctx, K_SKIPPED_CODE, versionCode)
        SettingsPrefs.setString(ctx, K_SKIPPED_CHANNEL, channel.id)
    }

    fun clearSkippedVersion(ctx: Context) {
        SettingsPrefs.setInt(ctx, K_SKIPPED_CODE, 0)
        SettingsPrefs.setString(ctx, K_SKIPPED_CHANNEL, "")
    }

    fun getLastCheckedMs(ctx: Context): Long =
        SettingsPrefs.getString(ctx, K_LAST_CHECKED_MS, "0").toLongOrNull() ?: 0L

    fun setLastCheckedMs(ctx: Context, ts: Long) {
        SettingsPrefs.setString(ctx, K_LAST_CHECKED_MS, ts.toString())
    }

    fun saveActiveDownloadMeta(
        ctx: Context,
        versionCode: Int,
        versionName: String,
        apkUrl: String,
        sha256: String,
        isAutoDownload: Boolean,
    ) {
        SettingsPrefs.setInt(ctx, K_ACTIVE_CODE, versionCode)
        SettingsPrefs.setString(ctx, K_ACTIVE_NAME, versionName)
        SettingsPrefs.setString(ctx, K_ACTIVE_URL, apkUrl)
        SettingsPrefs.setString(ctx, K_ACTIVE_SHA256, sha256)
        SettingsPrefs.setBool(ctx, K_ACTIVE_AUTO, isAutoDownload)
    }

    fun clearActiveDownloadMeta(ctx: Context) {
        SettingsPrefs.setInt(ctx, K_ACTIVE_CODE, 0)
        SettingsPrefs.setString(ctx, K_ACTIVE_NAME, "")
        SettingsPrefs.setString(ctx, K_ACTIVE_URL, "")
        SettingsPrefs.setString(ctx, K_ACTIVE_SHA256, "")
        SettingsPrefs.setBool(ctx, K_ACTIVE_AUTO, false)
    }

    fun activeVersionCode(ctx: Context): Int = SettingsPrefs.getInt(ctx, K_ACTIVE_CODE, 0)
    fun activeVersionName(ctx: Context): String = SettingsPrefs.getString(ctx, K_ACTIVE_NAME, "")
    fun activeUrl(ctx: Context): String = SettingsPrefs.getString(ctx, K_ACTIVE_URL, "")
    fun activeSha256(ctx: Context): String = SettingsPrefs.getString(ctx, K_ACTIVE_SHA256, "")
    fun activeIsAuto(ctx: Context): Boolean = SettingsPrefs.getBool(ctx, K_ACTIVE_AUTO, false)

    fun getLastKnownVersionCode(ctx: Context): Int = SettingsPrefs.getInt(ctx, K_LAST_KNOWN_VERSION_CODE, 0)
    fun setLastKnownVersionCode(ctx: Context, code: Int) {
        SettingsPrefs.setInt(ctx, K_LAST_KNOWN_VERSION_CODE, code)
    }
}

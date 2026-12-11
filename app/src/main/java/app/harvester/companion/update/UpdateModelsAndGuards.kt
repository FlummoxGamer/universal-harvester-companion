package app.harvester.companion.update

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import app.harvester.companion.BuildConfig
import java.io.File
import okhttp3.OkHttpClient
import okhttp3.Request

// --- Section: UpdateModels ---

enum class UpdateChannel(
    val id: String,
    val label: String,
    val branch: String,
    val jsonFile: String,
) {
    STABLE("stable", "Stable", "builds", "version.json"),
    DEV("dev", "Dev", "builds-dev", "version-dev.json");

    companion object {
        fun fromId(id: String?): UpdateChannel =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: STABLE
    }
}

enum class UpdateNetworkPolicy(
    val id: String,
    val label: String,
    val summary: String,
) {
    ANY("any", "Any Network", "Download over Wi-Fi or mobile data"),
    WIFI_ONLY("wifi", "Wi-Fi Only", "Wait for unmetered Wi-Fi before downloading"),
    MOBILE_DATA("mobile", "Mobile Data", "Download only when connected to cellular data");

    companion object {
        fun fromId(id: String?): UpdateNetworkPolicy =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: WIFI_ONLY
    }
}

data class UpdateDeltaPatchInfo(
    val fromVersionCode: Int,
    val fromSha256: String,
    val patchUrl: String,
    val patchSizeBytes: Long,
    val patchSha256: String,
)

data class UpdateManifestInfo(
    val versionCode: Int,
    val versionName: String,
    val apkUrlArm64: String,
    val apkUrlArm32: String,
    val apkUrl: String,
    val selectedApkUrl: String,
    val sha256: String,
    val changelog: String,
    val builtAt: String,
    val apkSizeBytes: Long,
    val channel: UpdateChannel,
    val deltaPatch: UpdateDeltaPatchInfo? = null,
    val deltaEligible: Boolean = false,
) {
    fun hasUsableDelta(): Boolean =
        deltaEligible &&
            deltaPatch != null &&
            deltaPatch.patchUrl.isNotBlank() &&
            deltaPatch.patchSha256.length == 64 &&
            deltaPatch.fromSha256.length == 64 &&
            deltaPatch.patchSizeBytes > 0L

    fun effectiveDownloadSizeBytes(): Long {
        val patch = deltaPatch
        return if (hasUsableDelta() && patch != null) patch.patchSizeBytes else apkSizeBytes
    }

    fun deltaBytesSaved(): Long {
        val patch = deltaPatch
        return if (hasUsableDelta() && patch != null && apkSizeBytes > patch.patchSizeBytes) {
            apkSizeBytes - patch.patchSizeBytes
        } else {
            0L
        }
    }
}

data class ReleaseHistoryItem(
    val tagName: String,
    val title: String,
    val versionName: String,
    val versionCode: Int,
    val notes: String,
    val publishedAt: String,
    val isPrerelease: Boolean,
    val apkUrlArm64: String,
    val apkUrlArm32: String,
    val apkUrlUniversal: String = "",
    val apkSizeBytes: Long,
    val sha256: String = "",
    val deltaUrlArm64: String = "",
    val deltaUrlArm32: String = "",
    val deltaFromVersionCode: Int = 0,
    val deltaSizeBytes: Long = 0L,
    val deltaSha256: String = "",
) {
    fun hasDownloadableApk(): Boolean =
        apkUrlArm64.isNotBlank() || apkUrlArm32.isNotBlank() || apkUrlUniversal.isNotBlank()
}

sealed class UpdateDownloadState {
    data object Idle : UpdateDownloadState()
    data object Checking : UpdateDownloadState()
    data class UpToDate(val checkedAtMs: Long) : UpdateDownloadState()

    data class Downloading(
        val versionName: String,
        val versionCode: Int,
        val bytesDownloaded: Long,
        val totalBytes: Long,
        val speedBps: Long?,
        val etaSeconds: Long?,
        val mirrorLabel: String,
        val isAutoDownload: Boolean,
        val isDelta: Boolean = false,
    ) : UpdateDownloadState()

    data class Paused(
        val versionName: String,
        val versionCode: Int,
        val bytesDownloaded: Long,
        val totalBytes: Long,
        val reason: String,
        val waitingForPolicy: Boolean = false,
    ) : UpdateDownloadState()

    data class Patching(
        val versionName: String,
        val versionCode: Int,
        val progressFraction: Float,
    ) : UpdateDownloadState()

    data class Verifying(
        val versionName: String,
        val versionCode: Int,
    ) : UpdateDownloadState()

    data class ReadyToInstall(
        val versionName: String,
        val versionCode: Int,
        val apkPath: String,
        val sha256Verified: Boolean,
        val sha256Digest: String,
        val signatureVerified: Boolean,
        val stagedSessionId: Int?,
    ) : UpdateDownloadState()

    data class Installing(val versionName: String) : UpdateDownloadState()

    data class Error(
        val message: String,
        val canRetry: Boolean = true,
    ) : UpdateDownloadState()
}

// --- Section: UpdateReleaseCache ---

/**
 * Persistent ETag + response disk cache for release API endpoints.
 * Prevents exhausting unauthenticated API rate limits via conditional 304 requests.
 */
internal object UpdateReleaseCache {

    private const val CACHE_DIR = "updates_api_cache"

    fun fetchWithEtag(
        context: Context?,
        client: OkHttpClient,
        cacheKey: String,
        url: String,
    ): String? {
        val dir = context?.applicationContext?.let { File(it.cacheDir, CACHE_DIR).apply { mkdirs() } }
        val etagFile = dir?.let { File(it, "$cacheKey.etag") }
        val bodyFile = dir?.let { File(it, "$cacheKey.json") }

        val savedEtag = etagFile?.takeIf { it.exists() }?.runCatching { readText().trim() }?.getOrNull().orEmpty()
        val cachedBody = bodyFile?.takeIf { it.exists() }?.runCatching { readText() }?.getOrNull()

        val reqBuilder = Request.Builder()
            .url(url)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "UH-Browser-Updater/2.1 (Android)")
        if (savedEtag.isNotBlank() && !cachedBody.isNullOrBlank()) {
            reqBuilder.header("If-None-Match", savedEtag)
        }

        return try {
            client.newCall(reqBuilder.build()).execute().use { resp ->
                when {
                    resp.code == 304 && !cachedBody.isNullOrBlank() -> cachedBody
                    resp.isSuccessful -> {
                        val text = resp.body?.string().orEmpty()
                        if (text.isNotBlank() && bodyFile != null && etagFile != null) {
                            runCatching {
                                bodyFile.writeText(text)
                                val newEtag = resp.header("ETag").orEmpty().trim()
                                if (newEtag.isNotBlank()) etagFile.writeText(newEtag)
                            }
                        }
                        text
                    }
                    else -> cachedBody
                }
            }
        } catch (_: Exception) {
            cachedBody
        }
    }
}

// --- Section: UpdateGuards ---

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

// --- Section: UpdateMirrorResolver ---

/**
 * Resolves ordered mirror URLs (direct primary -> proxy mirrors) and ABI-matched
 * APK release URLs for both stable and dev channels.
 */
internal object UpdateMirrorResolver {

    private const val REPO_PATH = "FlummoxGamer/UH-Browser"
    private val KNOWN_PROXY_PREFIXES = listOf(
        "https://gh-proxy.com/",
        "https://ghfast.top/",
        "https://mirror.ghproxy.com/",
    )

    fun isFlavorDev(): Boolean =
        BuildConfig.VERSION_NAME.contains("-dev", ignoreCase = true) ||
            BuildConfig.APPLICATION_ID.endsWith(".dev")

    fun defaultChannel(): UpdateChannel =
        if (isFlavorDev()) UpdateChannel.DEV else UpdateChannel.STABLE

    fun manifestCandidateUrls(channel: UpdateChannel = defaultChannel()): List<String> {
        val directRaw = "https://raw.githubusercontent.com/$REPO_PATH/${channel.branch}/${channel.jsonFile}"
        return listOf(
            directRaw,
            "https://gh-proxy.com/$directRaw",
            "https://ghfast.top/$directRaw",
        )
    }

    const val DELTA_STORAGE_TAG = "uh-delta-storage"

    fun releasesApiUrl(perPage: Int = 100, page: Int = 1): String =
        "https://api.github.com/repos/$REPO_PATH/releases?per_page=$perPage&page=$page"

    fun latestReleaseApiUrl(): String =
        "https://api.github.com/repos/$REPO_PATH/releases/latest"

    fun releaseByTagApiUrl(tag: String): String =
        "https://api.github.com/repos/$REPO_PATH/releases/tags/$tag"

    fun primaryAbi(): String =
        Build.SUPPORTED_ABIS.orEmpty().firstOrNull() ?: "arm64-v8a"

    fun selectAbiApkUrl(
        apkUrlArm64: String,
        apkUrlArm32: String,
        fallbackApkUrl: String,
    ): String {
        val abis = Build.SUPPORTED_ABIS.orEmpty()
        val prefersArm64 = abis.any { it.startsWith("arm64", ignoreCase = true) }
        val prefersArm32 = abis.any { it.startsWith("armeabi", ignoreCase = true) }
        return when {
            prefersArm64 && apkUrlArm64.isNotBlank() -> apkUrlArm64
            !prefersArm64 && prefersArm32 && apkUrlArm32.isNotBlank() -> apkUrlArm32
            apkUrlArm64.isNotBlank() -> apkUrlArm64
            apkUrlArm32.isNotBlank() -> apkUrlArm32
            else -> fallbackApkUrl
        }
    }

    fun apkCandidateUrls(
        rawOrProxiedUrl: String,
        preferredPrefix: String = "",
    ): List<String> {
        val trimmed = rawOrProxiedUrl.trim()
        if (trimmed.isBlank()) return emptyList()
        val canonical = stripKnownProxyPrefix(trimmed)
        val isGitHubAsset = canonical.startsWith("https://github.com/") ||
            canonical.startsWith("https://raw.githubusercontent.com/")
        val candidates = linkedSetOf<String>()

        if (isGitHubAsset && preferredPrefix.isNotBlank() && preferredPrefix in KNOWN_PROXY_PREFIXES) {
            candidates.add("$preferredPrefix$canonical")
        }
        candidates.add(canonical)
        if (isGitHubAsset) {
            candidates.add("https://gh-proxy.com/$canonical")
            candidates.add("https://ghfast.top/$canonical")
            candidates.add("https://mirror.ghproxy.com/$canonical")
        }
        if (trimmed != canonical) {
            candidates.add(trimmed)
        }
        return candidates.toList()
    }

    fun proxyPrefixForUrl(url: String): String {
        for (prefix in KNOWN_PROXY_PREFIXES) {
            if (url.startsWith(prefix, ignoreCase = true)) {
                return prefix
            }
        }
        return ""
    }

    fun mirrorLabelForUrl(url: String): String = when {
        url.startsWith("https://gh-proxy.com/", ignoreCase = true) -> "Mirror 1"
        url.startsWith("https://ghfast.top/", ignoreCase = true) -> "Mirror 2"
        url.startsWith("https://mirror.ghproxy.com/", ignoreCase = true) -> "Mirror 3"
        else -> "Direct"
    }

    private fun stripKnownProxyPrefix(url: String): String {
        for (prefix in KNOWN_PROXY_PREFIXES) {
            if (url.startsWith(prefix, ignoreCase = true)) {
                val inner = url.substring(prefix.length)
                if (inner.startsWith("https://") || inner.startsWith("http://")) {
                    return inner
                }
            }
        }
        return url
    }
}

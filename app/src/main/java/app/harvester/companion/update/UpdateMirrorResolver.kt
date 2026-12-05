package app.harvester.companion.update

import android.os.Build
import app.harvester.companion.BuildConfig

/**
 * Resolves ordered mirror URLs (direct primary -> proxy mirrors) and ABI-matched
 * APK release URLs for both stable and dev channels.
 */
internal object UpdateMirrorResolver {

    private const val REPO_PATH = "FlummoxGamer/universal-harvester-companion"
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

    fun releasesApiUrl(perPage: Int = 100, page: Int = 1): String =
        "https://api.github.com/repos/$REPO_PATH/releases?per_page=$perPage&page=$page"

    fun latestReleaseApiUrl(): String =
        "https://api.github.com/repos/$REPO_PATH/releases/latest"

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

    fun apkCandidateUrls(rawOrProxiedUrl: String): List<String> {
        val trimmed = rawOrProxiedUrl.trim()
        if (trimmed.isBlank()) return emptyList()
        val canonical = stripKnownProxyPrefix(trimmed)
        val candidates = linkedSetOf<String>()
        candidates.add(canonical)
        if (canonical.startsWith("https://github.com/") || canonical.startsWith("https://raw.githubusercontent.com/")) {
            candidates.add("https://gh-proxy.com/$canonical")
            candidates.add("https://ghfast.top/$canonical")
        }
        if (trimmed != canonical) {
            candidates.add(trimmed)
        }
        return candidates.toList()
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

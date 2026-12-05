package app.harvester.companion.update

import android.os.Build
import app.harvester.companion.BuildConfig

/**
 * Resolves ordered mirror URLs (direct GitHub primary -> gh-proxy -> ghfast) and ABI-matched
 * APK release URLs for both stable and dev channels.
 */
internal object UpdateMirrorResolver {

    private const val REPO_PATH = "FlummoxGamer/universal-harvester-companion"
    private val KNOWN_PROXY_PREFIXES = listOf(
        "https://gh-proxy.com/",
        "https://ghfast.top/",
        "https://mirror.ghproxy.com/",
    )

    fun isDevChannel(): Boolean =
        BuildConfig.VERSION_NAME.contains("-dev", ignoreCase = true) ||
            BuildConfig.APPLICATION_ID.endsWith(".dev")

    fun manifestCandidateUrls(): List<String> {
        val dev = isDevChannel()
        val branch = if (dev) "builds-dev" else "builds"
        val file = if (dev) "version-dev.json" else "version.json"
        val directRaw = "https://raw.githubusercontent.com/$REPO_PATH/$branch/$file"
        return listOf(
            directRaw,
            "https://gh-proxy.com/$directRaw",
            "https://ghfast.top/$directRaw",
        )
    }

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

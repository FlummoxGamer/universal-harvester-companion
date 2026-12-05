package app.harvester.companion.update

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
)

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
    ) : UpdateDownloadState()

    data class Paused(
        val versionName: String,
        val versionCode: Int,
        val bytesDownloaded: Long,
        val totalBytes: Long,
        val reason: String,
        val waitingForPolicy: Boolean = false,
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

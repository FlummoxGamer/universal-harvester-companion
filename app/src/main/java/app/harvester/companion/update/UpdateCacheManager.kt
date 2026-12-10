package app.harvester.companion.update

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.pm.PackageInfoCompat
import app.harvester.companion.BuildConfig
import app.harvester.companion.DebugPrefs
import app.harvester.companion.InstallReceiver
import java.io.File

/**
 * Manages cached update APKs, partial download files, post-upgrade cleanup,
 * and restoration of verified ready-to-install packages.
 */
internal object UpdateCacheManager {

    const val UPDATES_SUBDIR = "updates"

    fun updatesDir(context: Context): File =
        File(context.applicationContext.cacheDir, UPDATES_SUBDIR).apply { mkdirs() }

    fun safeVersionTag(versionName: String): String =
        versionName.replace(Regex("""[^A-Za-z0-9._-]"""), "_").ifBlank { "latest" }

    fun apkFile(context: Context, versionName: String): File =
        File(updatesDir(context), "uh_update_${safeVersionTag(versionName)}.apk")

    fun partFile(context: Context, versionName: String): File =
        File(updatesDir(context), "uh_update_${safeVersionTag(versionName)}.apk.part")

    fun metaFile(context: Context, versionName: String): File =
        File(updatesDir(context), "uh_update_${safeVersionTag(versionName)}.meta")

    fun findCachedApkForVersion(context: Context, versionName: String): File? {
        val file = apkFile(context, versionName)
        return file.takeIf { it.exists() && it.length() > 0L }
    }

    fun latestCachedApk(context: Context): File? =
        updatesDir(context)
            .listFiles()
            ?.filter { it.isFile && it.name.endsWith(".apk") }
            ?.maxByOrNull { it.lastModified() }

    fun partialBytesForVersion(context: Context, versionName: String): Long {
        if (versionName.isBlank()) return 0L
        val part = partFile(context, versionName)
        return if (part.exists()) part.length() else 0L
    }

    fun computeCacheSizeBytes(context: Context): Long =
        updatesDir(context).listFiles()?.filter { it.isFile }?.sumOf { it.length() } ?: 0L

    fun deletePartialFiles(context: Context) {
        updatesDir(context).listFiles()?.forEach { f ->
            if (f.name.endsWith(".part") || f.name.endsWith(".meta")) {
                f.delete()
            }
        }
    }

    fun clearAllCachedFiles(context: Context) {
        val appCtx = context.applicationContext
        UhUpdateNotification.cancelAll(appCtx)
        runCatching {
            PackageInstallerStager.abandonStaleSessions(appCtx.packageManager.packageInstaller)
        }
        runCatching {
            val dir = updatesDir(appCtx)
            if (dir.exists()) {
                dir.listFiles()?.forEach { f -> if (f.isFile) f.delete() }
            }
        }
        UpdatePrefs.clearActiveDownloadMeta(appCtx)
        DebugPrefs.setPendingApk(appCtx, null)
        PackageInstallerStager.clearPending()
    }

    fun cleanStaleApkAfterUpgrade(context: Context) {
        val appCtx = context.applicationContext
        val currentCode = BuildConfig.VERSION_CODE
        val lastKnownCode = UpdatePrefs.getLastKnownVersionCode(appCtx)
        val justUpgraded = lastKnownCode in 1 until currentCode
        val activeCode = UpdatePrefs.activeVersionCode(appCtx)

        if (justUpgraded || (activeCode in 1..currentCode)) {
            clearAllCachedFiles(appCtx)
            UpdatePrefs.clearSkippedVersion(appCtx)
            InstallReceiver.cleanLegacyDownloadApks(appCtx)
            UpdatePrefs.setLastKnownVersionCode(appCtx, currentCode)
            return
        }

        val pm = appCtx.packageManager
        val pendingPath = DebugPrefs.pendingApk(appCtx)
        if (!pendingPath.isNullOrBlank()) {
            val pendingFile = File(pendingPath)
            val pendingVersionCode = if (pendingFile.exists() && pendingFile.length() > 0L) {
                getArchivePackageInfoCompat(pm, pendingFile.absolutePath)
                    ?.let { PackageInfoCompat.getLongVersionCode(it) }
                    ?: 0L
            } else {
                0L
            }
            if (!pendingFile.exists() || pendingVersionCode <= currentCode.toLong()) {
                clearAllCachedFiles(appCtx)
                UpdatePrefs.setLastKnownVersionCode(appCtx, currentCode)
                return
            }
        }

        runCatching {
            updatesDir(appCtx).listFiles()?.forEach { f ->
                if (f.isFile && f.name.endsWith(".apk")) {
                    val pkgInfo = getArchivePackageInfoCompat(pm, f.absolutePath)
                    val code = pkgInfo?.let { PackageInfoCompat.getLongVersionCode(it) } ?: 0L
                    if (pkgInfo == null || code <= currentCode.toLong()) {
                        f.delete()
                    }
                }
            }
        }
        UpdatePrefs.setLastKnownVersionCode(appCtx, currentCode)
    }

    private fun getArchivePackageInfoCompat(pm: PackageManager, apkPath: String) =
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageArchiveInfo(apkPath, PackageManager.PackageInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageArchiveInfo(apkPath, 0)
            }
        }.getOrNull()

    fun restoreVerifiedReadyState(context: Context): UpdateDownloadState.ReadyToInstall? {
        val activeCode = UpdatePrefs.activeVersionCode(context)
        val activeName = UpdatePrefs.activeVersionName(context)
        if (activeCode <= BuildConfig.VERSION_CODE || activeName.isBlank()) return null
        val cachedApk = findCachedApkForVersion(context, activeName) ?: return null
        if (!UpdateIntegrityVerifier.isValidZipHeader(cachedApk)) return null
        val res = UpdateIntegrityVerifier.verifyApk(context, cachedApk, UpdatePrefs.activeSha256(context))
        if (!res.isValid) return null
        return UpdateDownloadState.ReadyToInstall(
            versionName = activeName,
            versionCode = activeCode,
            apkPath = cachedApk.absolutePath,
            sha256Verified = res.sha256Checked,
            sha256Digest = res.sha256Hex,
            signatureVerified = res.signatureVerified,
            stagedSessionId = null,
        )
    }
}

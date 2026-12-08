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
        val activeCode = UpdatePrefs.activeVersionCode(context)
        if (activeCode in 1..BuildConfig.VERSION_CODE) {
            clearAllCachedFiles(context)
            UpdatePrefs.clearSkippedVersion(context)
            InstallReceiver.cleanLegacyDownloadApks(context)
            return
        }
        val pm = context.packageManager
        runCatching {
            updatesDir(context).listFiles()?.forEach { f ->
                if (f.isFile && f.name.endsWith(".apk")) {
                    val pkgInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        pm.getPackageArchiveInfo(f.absolutePath, PackageManager.PackageInfoFlags.of(0L))
                    } else {
                        @Suppress("DEPRECATION")
                        pm.getPackageArchiveInfo(f.absolutePath, 0)
                    }
                    val code = pkgInfo?.let { PackageInfoCompat.getLongVersionCode(it) } ?: 0L
                    if (pkgInfo == null || code <= BuildConfig.VERSION_CODE.toLong()) {
                        f.delete()
                    }
                }
            }
        }
    }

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

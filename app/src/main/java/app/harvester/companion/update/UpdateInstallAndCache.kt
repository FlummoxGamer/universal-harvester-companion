package app.harvester.companion.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.IntentCompat
import androidx.core.content.pm.PackageInfoCompat
import app.harvester.companion.BuildConfig
import app.harvester.companion.DebugPrefs
import app.harvester.companion.InstallReceiver
import app.harvester.companion.UHLog
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

// --- Section: UpdateInstallStatusReceiver ---

class UpdateInstallStatusReceiver : BroadcastReceiver() {

    companion object {
        const val ACTION_INSTALL_STATUS = "app.harvester.companion.action.UPDATE_INSTALL_STATUS"
        const val EXTRA_VERSION_NAME = "extra_version_name"
        const val EXTRA_APK_PATH = "extra_apk_path"

        private val receiverScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_INSTALL_STATUS) return
        val appCtx = context.applicationContext
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val statusMessage = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()
        val versionName = intent.getStringExtra(EXTRA_VERSION_NAME).orEmpty()
        val apkPath = intent.getStringExtra(EXTRA_APK_PATH).orEmpty()

        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirmIntent = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
                PackageInstallerStager.onPendingUserAction(appCtx, confirmIntent, versionName, apkPath)
            }

            PackageInstaller.STATUS_SUCCESS -> {
                UpdateRepository.clearUpdateCache(appCtx)
                PackageInstallerStager.clearPending()
            }

            PackageInstaller.STATUS_FAILURE_ABORTED -> {
                PackageInstallerStager.onSessionAbortedOrFailed()
                UhUpdateNotification.cancelProgress(appCtx)
                UHLog.w("update", "Update install cancelled by user")
                val file = apkPath.takeIf { it.isNotBlank() }?.let { File(it) }
                if (file != null && file.exists()) {
                    val pendingResult = goAsync()
                    receiverScope.launch {
                        try {
                            val digest = runCatching { UpdateIntegrityVerifier.computeSha256(file) }.getOrDefault("")
                            val expected = UpdatePrefs.activeSha256(appCtx)
                            val shaOk = expected.length == 64 && digest.equals(expected, ignoreCase = true)
                            UpdateRepository.onReadyStateUpdated(
                                UpdateDownloadState.ReadyToInstall(
                                    versionName = versionName,
                                    versionCode = UpdatePrefs.activeVersionCode(appCtx),
                                    apkPath = file.absolutePath,
                                    sha256Verified = shaOk,
                                    sha256Digest = digest,
                                    signatureVerified = true,
                                    stagedSessionId = null,
                                )
                            )
                        } finally {
                            pendingResult.finish()
                        }
                    }
                }
            }

            else -> {
                PackageInstallerStager.onSessionAbortedOrFailed()
                UhUpdateNotification.cancelProgress(appCtx)
                UHLog.w("update", "PackageInstaller failed ($status): $statusMessage")
                val err = statusMessage.ifBlank { "Package installation failed (code $status)" }
                UpdateRepository.onInstallError(appCtx, err)
            }
        }
    }
}

// --- Section: UpdateChangelogParser ---

internal data class ChangelogSection(
    val title: String,
    val items: List<String>,
)

internal data class ParsedChangelog(
    val bannerNote: String,
    val sections: List<ChangelogSection>,
)

/**
 * Parses release notes formatted either as categorized markdown sections
 * (`### Features & Improvements`, `### Bug Fixes`, `### Performance & Stability`)
 * or flat bullet/commit lines, stripping merge/bump/CI noise and auto-grouping
 * entries cleanly for display in System Update cards and sheets.
 */
internal object UpdateChangelogParser {

    private val NOISE_PREFIX_RE = Regex(
        """^(merge\s+(pull request|branch|tag)|bump\s+version|chore\(release\)|update\s+version(-dev)?\.json|\[skip ci\]|ci:\s*release|release\s+v\d|build\s+\d+\.\d+)""",
        RegexOption.IGNORE_CASE,
    )
    private val COMMIT_SHA_PREFIX_RE = Regex("""^[0-9a-f]{7,12}\s+[-–:]\s*""", RegexOption.IGNORE_CASE)
    private val LEADING_BULLET_RE = Regex("""^([•\-\*]|\d+\.)\s*""")
    private val SECTION_HEADER_RE = Regex("""^#{1,4}\s*(.+?):?\s*$""")

    private const val SEC_FEATURES = "Features & Improvements"
    private const val SEC_FIXES = "Bug Fixes"
    private const val SEC_PERF = "Performance & Stability"

    fun parse(rawNotes: String?): ParsedChangelog {
        val raw = rawNotes.orEmpty().trim()
        if (raw.isBlank()) {
            return ParsedChangelog(bannerNote = "", sections = emptyList())
        }

        val lines = raw.lines()
        val sectionsMap = linkedMapOf<String, MutableList<String>>(
            SEC_FEATURES to mutableListOf(),
            SEC_FIXES to mutableListOf(),
            SEC_PERF to mutableListOf(),
        )
        var currentHeader: String? = null
        val bannerLines = mutableListOf<String>()

        for (rawLine in lines) {
            val line = rawLine.trim()
            if (line.isBlank()) continue

            if (line.startsWith("⚠️") || line.startsWith("Automated Stable", ignoreCase = true)) {
                bannerLines += line
                continue
            }
            if (line.equals("Changes:", ignoreCase = true)) continue

            val headerMatch = SECTION_HEADER_RE.matchEntire(line)
            if (headerMatch != null) {
                val rawHeader = headerMatch.groupValues[1].trim()
                if (rawHeader.contains("download guide", ignoreCase = true) ||
                    rawHeader.contains("which file", ignoreCase = true)
                ) {
                    break
                }
                currentHeader = normalizeSectionTitle(rawHeader)
                sectionsMap.getOrPut(currentHeader) { mutableListOf() }
                continue
            }

            if (line.endsWith(":") && line.length <= 36 && !line.startsWith("-") && !line.startsWith("•")) {
                currentHeader = normalizeSectionTitle(line.removeSuffix(":"))
                sectionsMap.getOrPut(currentHeader) { mutableListOf() }
                continue
            }

            val stripped = cleanBulletLine(line)
            if (stripped.isBlank() || isNoiseLine(stripped)) continue

            val targetSection = currentHeader ?: classifyLine(stripped)
            val list = sectionsMap.getOrPut(targetSection) { mutableListOf() }
            if (stripped !in list) {
                list += stripped
            }
        }

        val nonEmpty = sectionsMap
            .filter { it.value.isNotEmpty() }
            .map { ChangelogSection(title = it.key, items = it.value) }

        return ParsedChangelog(
            bannerNote = bannerLines.joinToString("\n"),
            sections = nonEmpty,
        )
    }

    private fun cleanBulletLine(line: String): String {
        var s = line.replace(LEADING_BULLET_RE, "").trim()
        s = s.replace(COMMIT_SHA_PREFIX_RE, "").trim()
        return s.replace(Regex("""\s{2,}"""), " ")
    }

    private fun isNoiseLine(text: String): Boolean {
        if (text.length < 4) return true
        return NOISE_PREFIX_RE.containsMatchIn(text)
    }

    private fun normalizeSectionTitle(rawHeader: String): String {
        val lower = rawHeader.lowercase()
        return when {
            "fix" in lower || "bug" in lower || "hotfix" in lower -> SEC_FIXES
            "perf" in lower || "stabil" in lower || "refactor" in lower || "speed" in lower || "clean" in lower -> SEC_PERF
            "feat" in lower || "improv" in lower || "add" in lower || "new" in lower || "ui" in lower -> SEC_FEATURES
            else -> rawHeader.trim()
        }
    }

    private fun classifyLine(text: String): String {
        val lower = text.lowercase()
        return when {
            lower.startsWith("fix") ||
                "bug" in lower ||
                "crash" in lower ||
                "broken" in lower ||
                "issue" in lower ||
                "resolve" in lower ||
                "repair" in lower ||
                "prevent" in lower -> SEC_FIXES

            lower.startsWith("perf") ||
                "speed" in lower ||
                "faster" in lower ||
                "optimiz" in lower ||
                "refactor" in lower ||
                "memory" in lower ||
                "stability" in lower ||
                "cleanup" in lower ||
                "split" in lower ||
                "cache" in lower -> SEC_PERF

            else -> SEC_FEATURES
        }
    }
}

// --- Section: UpdateCacheManager ---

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

    fun patchFile(context: Context, versionName: String): File =
        File(updatesDir(context), "uh_update_${safeVersionTag(versionName)}.uhp1")

    fun patchPartFile(context: Context, versionName: String): File =
        File(updatesDir(context), "uh_update_${safeVersionTag(versionName)}.uhp1.part")

    fun patchMetaFile(context: Context, versionName: String): File =
        File(updatesDir(context), "uh_update_${safeVersionTag(versionName)}.uhp1.meta")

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
        val patchPart = patchPartFile(context, versionName)
        if (patchPart.exists() && patchPart.length() > 0L) return patchPart.length()
        val part = partFile(context, versionName)
        return if (part.exists()) part.length() else 0L
    }

    fun computeCacheSizeBytes(context: Context): Long =
        updatesDir(context).listFiles()?.filter { it.isFile }?.sumOf { it.length() } ?: 0L

    fun deletePartialFiles(context: Context) {
        updatesDir(context).listFiles()?.forEach { f ->
            if (f.name.endsWith(".part") ||
                f.name.endsWith(".meta") ||
                f.name.endsWith(".uhp1") ||
                f.name.endsWith(".patching")
            ) {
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

    private val cleanupLock = Any()

    fun cleanStaleApkAfterUpgrade(context: Context) = synchronized(cleanupLock) {
        val curState = UpdateRepository.downloadState.value
        if (curState is UpdateDownloadState.Downloading ||
            curState is UpdateDownloadState.Patching ||
            curState is UpdateDownloadState.Verifying ||
            curState is UpdateDownloadState.Installing
        ) {
            return@synchronized
        }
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
            return@synchronized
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
                return@synchronized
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

package app.harvester.companion.update

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.os.Build
import app.harvester.companion.BuildConfig
import java.io.File
import java.security.MessageDigest

internal data class ApkVerificationResult(
    val isValid: Boolean,
    val sha256Hex: String,
    val sha256Checked: Boolean,
    val signatureVerified: Boolean,
    val archivePackageName: String,
    val errorReason: String? = null,
)

/**
 * Verifies APK binary header, streaming SHA-256 checksum (when provided by release metadata),
 * archive metadata, and signing certificate continuity against the installed app.
 */
internal object UpdateIntegrityVerifier {

    private const val MIN_VALID_APK_BYTES = 128 * 1024L
    private val ALLOWED_PACKAGE_IDS = setOf(
        "app.harvester.companion",
        "app.harvester.companion.dev",
    )

    fun isValidZipHeader(file: File): Boolean {
        if (!file.exists() || file.length() < MIN_VALID_APK_BYTES) return false
        return try {
            val header = ByteArray(4)
            file.inputStream().use { input ->
                if (input.read(header) != 4) return false
            }
            header[0] == 0x50.toByte() &&
                header[1] == 0x4B.toByte() &&
                header[2] == 0x03.toByte() &&
                header[3] == 0x04.toByte()
        } catch (_: Exception) {
            false
        }
    }

    fun computeSha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(64 * 1024)
        file.inputStream().use { input ->
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                digest.update(buf, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun verifyApk(
        context: Context,
        apkFile: File,
        expectedSha256: String,
    ): ApkVerificationResult {
        if (!apkFile.exists() || apkFile.length() < MIN_VALID_APK_BYTES) {
            return ApkVerificationResult(
                isValid = false,
                sha256Hex = "",
                sha256Checked = false,
                signatureVerified = false,
                archivePackageName = "",
                errorReason = "APK file is missing or incomplete",
            )
        }
        if (!isValidZipHeader(apkFile)) {
            return ApkVerificationResult(
                isValid = false,
                sha256Hex = "",
                sha256Checked = false,
                signatureVerified = false,
                archivePackageName = "",
                errorReason = "Downloaded file is corrupted or not an APK",
            )
        }

        val actualSha = runCatching { computeSha256(apkFile) }.getOrDefault("")
        val cleanExpected = expectedSha256.trim().lowercase()
        val hasValidExpectedSha = cleanExpected.length == 64 &&
            cleanExpected.all { it in '0'..'9' || it in 'a'..'f' }
        if (!hasValidExpectedSha) {
            return ApkVerificationResult(
                isValid = false,
                sha256Hex = actualSha,
                sha256Checked = false,
                signatureVerified = false,
                archivePackageName = "",
                errorReason = "Missing SHA-256 checksum in update metadata",
            )
        }
        if (actualSha.isBlank() || actualSha != cleanExpected) {
            return ApkVerificationResult(
                isValid = false,
                sha256Hex = actualSha,
                sha256Checked = true,
                signatureVerified = false,
                archivePackageName = "",
                errorReason = "SHA-256 checksum mismatch — download may be corrupted",
            )
        }

        val pm = context.packageManager
        val archiveInfo = getArchivePackageInfo(pm, apkFile.absolutePath)
            ?: return ApkVerificationResult(
                isValid = false,
                sha256Hex = actualSha,
                sha256Checked = true,
                signatureVerified = false,
                archivePackageName = "",
                errorReason = "Could not parse APK package manifest",
            )

        val archivePkg = archiveInfo.packageName.orEmpty()
        if (archivePkg != context.packageName && archivePkg !in ALLOWED_PACKAGE_IDS) {
            return ApkVerificationResult(
                isValid = false,
                sha256Hex = actualSha,
                sha256Checked = true,
                signatureVerified = false,
                archivePackageName = archivePkg,
                errorReason = "Unexpected package identifier: $archivePkg",
            )
        }

        val installedCerts = getInstalledCertDigests(pm, context.packageName)
        val archiveCerts = extractCertDigests(archiveInfo)
        val certMatched = installedCerts.isNotEmpty() &&
            archiveCerts.isNotEmpty() &&
            archiveCerts.any { it in installedCerts }

        if (!certMatched && !BuildConfig.DEBUG) {
            val reason = when {
                archiveCerts.isEmpty() -> "Could not read APK signing certificate"
                installedCerts.isEmpty() -> "Could not verify installed app signing certificate"
                else -> "Signing certificate does not match installed app"
            }
            return ApkVerificationResult(
                isValid = false,
                sha256Hex = actualSha,
                sha256Checked = true,
                signatureVerified = false,
                archivePackageName = archivePkg,
                errorReason = reason,
            )
        }

        return ApkVerificationResult(
            isValid = true,
            sha256Hex = actualSha,
            sha256Checked = true,
            signatureVerified = certMatched,
            archivePackageName = archivePkg,
            errorReason = null,
        )
    }

    fun getInstalledSigningFingerprint(context: Context): String {
        val digest = getInstalledCertDigests(context.packageManager, context.packageName).firstOrNull()
            ?: return ""
        return digest.take(16).uppercase().chunked(4).joinToString(":")
    }

    fun getArchiveVersionCode(pm: PackageManager, apkPath: String): Long? {
        val info = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageArchiveInfo(apkPath, PackageManager.PackageInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageArchiveInfo(apkPath, 0)
            }
        }.getOrNull() ?: return null
        return androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(info)
    }

    @Suppress("DEPRECATION")
    private fun getArchivePackageInfo(pm: PackageManager, apkPath: String): PackageInfo? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val modern = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.getPackageArchiveInfo(
                        apkPath,
                        PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()),
                    )
                } else {
                    pm.getPackageArchiveInfo(apkPath, PackageManager.GET_SIGNING_CERTIFICATES)
                }
            }.getOrNull()
            if (modern != null) {
                val hasCerts = modern.signingInfo?.let {
                    !it.apkContentsSigners.isNullOrEmpty() || !it.signingCertificateHistory.isNullOrEmpty()
                } == true
                if (hasCerts) return modern
            }
        }
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageArchiveInfo(
                    apkPath,
                    PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNATURES.toLong()),
                )
            } else {
                pm.getPackageArchiveInfo(apkPath, PackageManager.GET_SIGNATURES)
            }
        }.getOrNull() ?: runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageArchiveInfo(apkPath, PackageManager.PackageInfoFlags.of(0L))
            } else {
                pm.getPackageArchiveInfo(apkPath, 0)
            }
        }.getOrNull()
    }

    @Suppress("DEPRECATION")
    private fun getInstalledCertDigests(pm: PackageManager, pkg: String): Set<String> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val modernDigests = runCatching {
                val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.getPackageInfo(
                        pkg,
                        PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()),
                    )
                } else {
                    pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES)
                }
                extractCertDigests(info)
            }.getOrNull().orEmpty()
            if (modernDigests.isNotEmpty()) return modernDigests
        }
        return runCatching {
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(
                    pkg,
                    PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNATURES.toLong()),
                )
            } else {
                pm.getPackageInfo(pkg, PackageManager.GET_SIGNATURES)
            }
            extractCertDigests(info)
        }.getOrDefault(emptySet())
    }

    @Suppress("DEPRECATION")
    private fun extractCertDigests(info: PackageInfo): Set<String> {
        val signatures = ArrayList<Signature>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.signingInfo?.let { signing ->
                signing.apkContentsSigners?.let { signatures.addAll(it) }
                signing.signingCertificateHistory?.let { signatures.addAll(it) }
            }
        }
        if (signatures.isEmpty()) {
            info.signatures?.let { signatures.addAll(it) }
        }
        if (signatures.isEmpty()) return emptySet()
        val digests = linkedSetOf<String>()
        for (sig in signatures) {
            runCatching {
                val md = MessageDigest.getInstance("SHA-256")
                md.digest(sig.toByteArray()).joinToString("") { "%02x".format(it) }
            }.getOrNull()?.let { digests.add(it) }
        }
        return digests
    }
}

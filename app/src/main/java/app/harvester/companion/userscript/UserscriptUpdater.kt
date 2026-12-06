package app.harvester.companion.userscript

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import app.harvester.companion.UHLog
import app.harvester.companion.UserscriptManager
import app.harvester.companion.core.network.UhHttpClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request

/**
 * Checks and installs userscript updates via `@updateURL` and `@downloadURL`
 * (or per-script custom URLs), honoring auto-update cadence, Wi-Fi-only policy,
 * and security-scan / permission-escalation confirmation gates.
 */
object UserscriptUpdater {

    private const val PREF_LAST_AUTO_UPDATE_MS = "userscript_last_auto_update_ms"
    private const val MAX_REMOTE_SCRIPT_BYTES = 4 * 1024 * 1024

    suspend fun autoUpdateIfDue(ctx: Context) = withContext(Dispatchers.IO) {
        val global = UserscriptSettingsStore.getGlobal(ctx)
        if (!global.autoUpdateEnabled || global.autoUpdateIntervalHours <= 0) return@withContext
        if (global.updateOnWifiOnly && !isOnWifi(ctx)) return@withContext

        val prefs = ctx.getSharedPreferences("uh_userscript_updater", Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val intervalMs = global.autoUpdateIntervalHours.toLong() * 60L * 60L * 1000L
        val last = prefs.getLong(PREF_LAST_AUTO_UPDATE_MS, 0L)
        if (now - last < intervalMs) return@withContext
        prefs.edit().putLong(PREF_LAST_AUTO_UPDATE_MS, now).apply()

        val scripts = UserscriptManager.loadScripts(ctx).filter { s ->
            val cfg = UserscriptSettingsStore.getScript(ctx, s.name)
            cfg.autoUpdateMode != "off" && (
                cfg.customUpdateUrl.isNotBlank() ||
                    cfg.customDownloadUrl.isNotBlank() ||
                    s.updateUrl.isNotBlank() ||
                    s.downloadUrl.isNotBlank()
                )
        }
        val results = scripts.map { checkAndUpdateScript(ctx, it, isBackgroundAuto = true) }
        val updatedCount = results.count { it.updated }
        val flagged = results.firstOrNull { it.needsConfirmation && !it.pendingCode.isNullOrBlank() }
        if (flagged != null && flagged.pendingCode != null) {
            UserscriptInstallCoordinator.requestInstall(ctx, flagged.sourceUrl, flagged.pendingCode)
        }
        if (updatedCount > 0) {
            UHLog.i("userscript", "Auto-updated $updatedCount userscript(s)")
        }
    }

    suspend fun checkAllUpdates(ctx: Context): List<UserscriptUpdateResult> = withContext(Dispatchers.IO) {
        val scripts = UserscriptManager.loadScripts(ctx)
        scripts.filter { s ->
            val cfg = UserscriptSettingsStore.getScript(ctx, s.name)
            cfg.customUpdateUrl.isNotBlank() ||
                cfg.customDownloadUrl.isNotBlank() ||
                s.updateUrl.isNotBlank() ||
                s.downloadUrl.isNotBlank()
        }.map { checkAndUpdateScript(ctx, it, isBackgroundAuto = false) }
    }

    suspend fun checkAndUpdateScript(
        ctx: Context,
        script: UserscriptManager.Script,
        isBackgroundAuto: Boolean = false,
        forceApplyFlagged: Boolean = false,
    ): UserscriptUpdateResult = withContext(Dispatchers.IO) {
        val global = UserscriptSettingsStore.getGlobal(ctx)
        val cfg = UserscriptSettingsStore.getScript(ctx, script.name)
        val metaUrl = cfg.customUpdateUrl.ifBlank { script.updateUrl }.ifBlank {
            cfg.customDownloadUrl.ifBlank { script.downloadUrl }
        }
        val codeUrl = cfg.customDownloadUrl.ifBlank { script.downloadUrl }.ifBlank {
            cfg.customUpdateUrl.ifBlank { script.updateUrl }
        }

        if (metaUrl.isBlank() || !UserscriptSecurityGuard.isAllowedNetworkUrl(metaUrl)) {
            return@withContext UserscriptUpdateResult(
                scriptName = script.name,
                displayName = script.displayName,
                currentVersion = script.version,
                latestVersion = script.version,
                updated = false,
                error = "No valid update URL",
            )
        }

        try {
            val metaText = fetchText(metaUrl)
                ?: return@withContext UserscriptUpdateResult(
                    script.name, script.displayName, script.version, script.version, false, "Fetch failed"
                )
            val remoteMeta = UserscriptParser.parse(script.name, metaText)
            val remoteVersion = remoteMeta.version

            if (remoteVersion.isBlank() || !isNewerVersion(remoteVersion, script.version)) {
                return@withContext UserscriptUpdateResult(
                    scriptName = script.name,
                    displayName = script.displayName,
                    currentVersion = script.version,
                    latestVersion = remoteVersion.ifBlank { script.version },
                    updated = false,
                )
            }

            val fullCode = if (codeUrl == metaUrl && metaText.length > 400 && !metaUrl.endsWith(".meta.js", true)) {
                metaText
            } else {
                if (!UserscriptSecurityGuard.isAllowedNetworkUrl(codeUrl)) {
                    return@withContext UserscriptUpdateResult(
                        script.name, script.displayName, script.version, remoteVersion, false, "Blocked download URL"
                    )
                }
                fetchText(codeUrl)
                    ?: return@withContext UserscriptUpdateResult(
                        script.name, script.displayName, script.version, remoteVersion, false, "Download failed"
                    )
            }

            // Security & permission-escalation scan before applying update
            val parsedNew = UserscriptParser.parse(script.name, fullCode, fullCode.toByteArray().size.toLong())
            val riskReport = UserscriptSecurityScanner.scanInstall(parsedNew, script)
            val shouldGate = !forceApplyFlagged && (
                (global.securityScanEnabled && riskReport.level != UserscriptRiskLevel.LOW) ||
                    (global.warnOnUpdateEscalation && (riskReport.addedCapabilities.isNotEmpty() || riskReport.addedHosts.isNotEmpty()))
                )

            if (shouldGate) {
                UHLog.w(
                    "userscript",
                    "Held update for ${script.name} (v$remoteVersion): security risk=${riskReport.level}, findings=${riskReport.findings.size}"
                )
                return@withContext UserscriptUpdateResult(
                    scriptName = script.name,
                    displayName = script.displayName,
                    currentVersion = script.version,
                    latestVersion = remoteVersion,
                    updated = false,
                    needsConfirmation = true,
                    riskReport = riskReport,
                    pendingCode = fullCode,
                    sourceUrl = codeUrl,
                    error = if (isBackgroundAuto) "Update requires security review" else null,
                )
            }

            val ok = UserscriptManager.install(ctx, script.name, fullCode)
            UserscriptUpdateResult(
                scriptName = script.name,
                displayName = script.displayName,
                currentVersion = script.version,
                latestVersion = remoteVersion,
                updated = ok,
                error = if (ok) null else "Install failed",
            )
        } catch (e: Exception) {
            UHLog.w("userscript", "Update failed for ${script.name}: ${e.message}")
            UserscriptUpdateResult(
                scriptName = script.name,
                displayName = script.displayName,
                currentVersion = script.version,
                latestVersion = script.version,
                updated = false,
                error = e.message ?: "Update error",
            )
        }
    }

    private fun isOnWifi(ctx: Context): Boolean {
        return try {
            val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
            val net = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(net) ?: return false
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
        } catch (_: Exception) {
            true
        }
    }

    private fun fetchText(url: String): String? {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", UhHttpClient.DEFAULT_USER_AGENT)
            .build()
        return UhHttpClient.client.newCall(req).execute().use respUse@{ resp ->
            if (!resp.isSuccessful) return@respUse null
            val body = resp.body ?: return@respUse null
            val contentLen = body.contentLength()
            if (contentLen > MAX_REMOTE_SCRIPT_BYTES) return@respUse null
            val bytes = body.source().use srcUse@{ src ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(8192)
                var total = 0
                while (true) {
                    val read = src.read(buf)
                    if (read <= 0) break
                    total += read
                    if (total > MAX_REMOTE_SCRIPT_BYTES) return@srcUse null
                    out.write(buf, 0, read)
                }
                out.toByteArray()
            } ?: return@respUse null
            String(bytes, Charsets.UTF_8)
        }
    }

    fun isNewerVersion(remote: String, local: String): Boolean {
        val r = remote.trim()
        val l = local.trim()
        if (r.isEmpty()) return false
        if (l.isEmpty()) return true
        if (r == l) return false

        val rParts = r.split('.', '-', '_').filter { it.isNotEmpty() }
        val lParts = l.split('.', '-', '_').filter { it.isNotEmpty() }
        val maxLen = maxOf(rParts.size, lParts.size)
        for (i in 0 until maxLen) {
            val rp = rParts.getOrNull(i) ?: "0"
            val lp = lParts.getOrNull(i) ?: "0"
            val rn = rp.toLongOrNull()
            val ln = lp.toLongOrNull()
            if (rn != null && ln != null) {
                if (rn != ln) return rn > ln
            } else {
                val cmp = rp.compareTo(lp, ignoreCase = true)
                if (cmp != 0) return cmp > 0
            }
        }
        return false
    }
}

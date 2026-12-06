package app.harvester.companion.userscript

import android.content.Context
import android.net.Uri
import app.harvester.companion.GeckoWebExtensionBridge
import app.harvester.companion.UHLog
import app.harvester.companion.UserscriptManager
import app.harvester.companion.UserscriptStore
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Exports and restores installed userscripts, settings, enabled states, and GM storage
 * as a single portable `.zip` archive via Android SAF.
 */
object UserscriptBackupManager {

    private const val MAX_ENTRY_BYTES = 8 * 1024 * 1024
    private const val MAX_TOTAL_BYTES = 48 * 1024 * 1024

    data class RestoreSummary(
        val scriptsRestored: Int,
        val settingsRestored: Boolean,
    )

    fun exportToUri(ctx: Context, uri: Uri): Int {
        val scripts = UserscriptManager.loadScripts(ctx)
        val out = ctx.contentResolver.openOutputStream(uri) ?: return -1
        out.use { stream ->
            ZipOutputStream(stream).use { zip ->
                for (script in scripts) {
                    val safeName = UserscriptDependencyCache.sanitizeScriptId(script.name)
                    zip.putNextEntry(ZipEntry("scripts/$safeName.user.js"))
                    zip.write(script.body.toByteArray(Charsets.UTF_8))
                    zip.closeEntry()
                }

                val enabledMap = JSONObject()
                for (script in scripts) {
                    enabledMap.put(script.name, UserscriptStore.isEnabled(ctx, script.name))
                }
                val meta = JSONObject().apply {
                    put("formatVersion", 1)
                    put("exportedAtMs", System.currentTimeMillis())
                    put("enabled", enabledMap)
                    put("settings", UserscriptSettingsStore.exportAllAsJson(ctx))
                }
                zip.putNextEntry(ZipEntry("settings.json"))
                zip.write(meta.toString(2).toByteArray(Charsets.UTF_8))
                zip.closeEntry()

                val gmPrefs = ctx.getSharedPreferences("uh_gm", Context.MODE_PRIVATE)
                val gmJson = JSONObject()
                for ((k, v) in gmPrefs.all) {
                    if (v != null) gmJson.put(k, v.toString())
                }
                zip.putNextEntry(ZipEntry("gm_storage.json"))
                zip.write(gmJson.toString().toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }
        return scripts.size
    }

    fun restoreFromUri(ctx: Context, uri: Uri): RestoreSummary? {
        val input = ctx.contentResolver.openInputStream(uri) ?: return null
        var restoredScripts = 0
        var restoredSettings = false
        var totalBytes = 0L

        return try {
            input.use { stream ->
                ZipInputStream(stream).use { zip ->
                    var entry = zip.nextEntry
                    while (entry != null) {
                        val name = entry.name.replace('\\', '/').trimStart('/')
                        if (!entry.isDirectory && !name.contains("..")) {
                            val bytes = readBounded(zip, MAX_ENTRY_BYTES)
                            if (bytes != null) {
                                totalBytes += bytes.size
                                if (totalBytes > MAX_TOTAL_BYTES) break
                                when {
                                    name.startsWith("scripts/") && name.endsWith(".js", true) -> {
                                        val rawCode = String(bytes, Charsets.UTF_8)
                                        if (rawCode.isNotBlank()) {
                                            val base = name.substringAfterLast('/')
                                                .removeSuffix(".user.js")
                                                .removeSuffix(".js")
                                            if (UserscriptManager.install(ctx, base, rawCode)) {
                                                restoredScripts++
                                            }
                                        }
                                    }
                                    name == "settings.json" -> {
                                        runCatching {
                                            val meta = JSONObject(String(bytes, Charsets.UTF_8))
                                            meta.optJSONObject("settings")?.let {
                                                UserscriptSettingsStore.importAllFromJson(ctx, it)
                                                restoredSettings = true
                                            }
                                            meta.optJSONObject("enabled")?.let { en ->
                                                for (sn in en.keys()) {
                                                    UserscriptStore.setEnabled(ctx, sn, en.optBoolean(sn, true))
                                                }
                                            }
                                        }
                                    }
                                    name == "gm_storage.json" -> {
                                        runCatching {
                                            val gmJson = JSONObject(String(bytes, Charsets.UTF_8))
                                            val ed = ctx.getSharedPreferences("uh_gm", Context.MODE_PRIVATE).edit()
                                            for (k in gmJson.keys()) {
                                                ed.putString(k, gmJson.optString(k))
                                            }
                                            ed.apply()
                                        }
                                    }
                                }
                            }
                        }
                        zip.closeEntry()
                        entry = zip.nextEntry
                    }
                }
            }
            UserscriptManager.invalidateCache()
            GeckoWebExtensionBridge.syncUserscriptsRegistry()
            RestoreSummary(restoredScripts, restoredSettings)
        } catch (e: Exception) {
            UHLog.w("userscript", "Backup restore failed: ${e.message}")
            null
        }
    }

    private fun readBounded(zip: ZipInputStream, maxBytes: Int): ByteArray? {
        val baos = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (true) {
            val read = zip.read(buf)
            if (read <= 0) break
            total += read
            if (total > maxBytes) return null
            baos.write(buf, 0, read)
        }
        return baos.toByteArray()
    }
}

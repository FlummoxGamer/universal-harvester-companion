package app.harvester.companion.userscript

import android.content.Context
import android.util.Base64
import app.harvester.companion.UHLog
import app.harvester.companion.UserscriptManager
import app.harvester.companion.core.network.UhHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/**
 * Disk cache for userscript @require libraries and @resource payloads with strict
 * URL boundary validation and size caps so offline/CSP-strict execution is instant.
 */
internal object UserscriptDependencyCache {

    private const val MAX_DEPENDENCY_BYTES = 5 * 1024 * 1024 // 5 MB cap per @require or @resource

    fun sanitizeScriptId(name: String): String {
        val cleaned = name.trim()
            .replace(Regex("""[^a-zA-Z0-9._-]"""), "_")
            .replace(Regex("""_+"""), "_")
            .trim('_', '.')
            .take(80)
        return cleaned.ifBlank { "script_${System.currentTimeMillis()}" }
    }

    private fun requiresDir(ctx: Context, scriptName: String): File =
        File(File(ctx.filesDir, "script_requires"), sanitizeScriptId(scriptName))

    private fun resourcesDir(ctx: Context, scriptName: String): File =
        File(File(ctx.filesDir, "script_resources"), sanitizeScriptId(scriptName))

    private fun sha256Short(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return digest.take(12).joinToString("") { "%02x".format(it) }
    }

    fun cacheRequires(ctx: Context, script: UserscriptManager.Script) {
        if (script.requires.isEmpty()) return
        val dir = requiresDir(ctx, script.name).apply { mkdirs() }
        for (url in script.requires) {
            if (!UserscriptSecurityGuard.isAllowedNetworkUrl(url)) continue
            val outFile = File(dir, "${sha256Short(url)}.js")
            if (outFile.isFile && outFile.length() > 0L) continue
            try {
                val req = Request.Builder()
                    .url(url)
                    .header("User-Agent", UhHttpClient.DEFAULT_USER_AGENT)
                    .build()
                UhHttpClient.client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use
                    val bytes = resp.body?.bytes() ?: return@use
                    if (bytes.isEmpty() || bytes.size > MAX_DEPENDENCY_BYTES) return@use
                    outFile.writeBytes(bytes)
                }
            } catch (e: Exception) {
                UHLog.w("userscript", "Failed caching @require $url: ${e.message}")
            }
        }
    }

    fun loadCachedRequires(ctx: Context, script: UserscriptManager.Script): List<String> {
        if (script.requires.isEmpty()) return emptyList()
        val dir = requiresDir(ctx, script.name)
        if (!dir.isDirectory) return emptyList()
        val out = mutableListOf<String>()
        for (url in script.requires) {
            val file = File(dir, "${sha256Short(url)}.js")
            if (file.isFile && file.length() in 1L..MAX_DEPENDENCY_BYTES.toLong()) {
                runCatching { out.add(file.readText(Charsets.UTF_8)) }
            }
        }
        return out
    }

    fun prefetchResourcesSync(ctx: Context, script: UserscriptManager.Script) {
        if (script.resources.isEmpty()) return
        val dir = resourcesDir(ctx, script.name).apply { mkdirs() }
        for ((resName, url) in script.resources) {
            if (resName.isBlank() || !UserscriptSecurityGuard.isAllowedNetworkUrl(url)) continue
            val outFile = File(dir, "${sha256Short("$resName::$url")}.json")
            if (outFile.isFile && outFile.length() > 0L) continue
            try {
                val req = Request.Builder()
                    .url(url)
                    .header("User-Agent", UhHttpClient.DEFAULT_USER_AGENT)
                    .build()
                UhHttpClient.client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use
                    val bytes = resp.body?.bytes() ?: return@use
                    if (bytes.size > MAX_DEPENDENCY_BYTES) return@use
                    val mime = resp.header("Content-Type")
                        ?.substringBefore(';')
                        ?.trim()
                        .orEmpty()
                        .ifBlank { "application/octet-stream" }
                    val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
                    val entry = JSONObject().apply {
                        put("text", String(bytes, Charsets.UTF_8))
                        put("url", "data:$mime;base64,$b64")
                    }
                    outFile.writeText(entry.toString(), Charsets.UTF_8)
                }
            } catch (e: Exception) {
                UHLog.w("userscript", "Failed caching @resource $resName: ${e.message}")
            }
        }
    }

    fun loadCachedResources(ctx: Context, script: UserscriptManager.Script): JSONObject {
        val out = JSONObject()
        if (script.resources.isEmpty()) return out
        val dir = resourcesDir(ctx, script.name)
        if (!dir.isDirectory) return out
        for ((resName, url) in script.resources) {
            val file = File(dir, "${sha256Short("$resName::$url")}.json")
            if (file.isFile && file.length() > 0L) {
                runCatching {
                    out.put(resName, JSONObject(file.readText(Charsets.UTF_8)))
                }
            }
        }
        return out
    }

    fun deleteRequires(ctx: Context, scriptName: String) {
        runCatching { requiresDir(ctx, scriptName).deleteRecursively() }
        runCatching { resourcesDir(ctx, scriptName).deleteRecursively() }
    }
}

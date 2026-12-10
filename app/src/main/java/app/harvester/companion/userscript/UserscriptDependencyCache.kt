package app.harvester.companion.userscript

import android.content.Context
import android.util.Base64
import app.harvester.companion.UHLog
import app.harvester.companion.UserscriptManager
import app.harvester.companion.core.network.UhHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.net.URLDecoder
import java.security.MessageDigest

/**
 * Disk cache for userscript @require libraries (including data: URIs and SRI hash verification)
 * and @resource payloads with strict URL boundary validation and size caps.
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

    /** Decodes inline `data:` URI `@require` libraries (base64 or UTF-8 percent-encoded). */
    fun decodeDataUri(rawUri: String): ByteArray? {
        if (!rawUri.startsWith("data:", ignoreCase = true)) return null
        val comma = rawUri.indexOf(',')
        if (comma < 5) return null
        val meta = rawUri.substring(5, comma)
        val payload = rawUri.substring(comma + 1)
        val bytes = try {
            if (meta.contains(";base64", ignoreCase = true)) {
                Base64.decode(payload, Base64.DEFAULT)
            } else {
                URLDecoder.decode(payload.replace("+", "%2B"), "UTF-8").toByteArray(Charsets.UTF_8)
            }
        } catch (_: Exception) {
            return null
        }
        return if (bytes.isNotEmpty() && bytes.size <= MAX_DEPENDENCY_BYTES) bytes else null
    }

    /** Strips optional SRI hash fragment (`#sha256=...` or `#sha256-...`) and verifies bytes if present. */
    private fun splitSriUrl(rawUrl: String): Pair<String, String?> {
        val hashIdx = rawUrl.indexOf('#')
        if (hashIdx < 0) return rawUrl to null
        val fragment = rawUrl.substring(hashIdx + 1).trim()
        val isSri = fragment.startsWith("sha256", true) ||
            fragment.startsWith("sha384", true) ||
            fragment.startsWith("sha512", true) ||
            fragment.startsWith("md5", true)
        return if (isSri) rawUrl.substring(0, hashIdx) to fragment else rawUrl to null
    }

    private fun verifySri(bytes: ByteArray, sriFragment: String?): Boolean {
        if (sriFragment.isNullOrBlank()) return true
        val tokens = sriFragment.split(',', ';', ' ').map { it.trim() }.filter { it.isNotEmpty() }
        for (tok in tokens) {
            val sep = tok.indexOfFirst { it == '=' || it == '-' }
            if (sep <= 0) continue
            val algoRaw = tok.substring(0, sep).lowercase()
            val expected = tok.substring(sep + 1).trim()
            val algo = when (algoRaw) {
                "sha256" -> "SHA-256"
                "sha384" -> "SHA-384"
                "sha512" -> "SHA-512"
                "md5" -> "MD5"
                else -> continue
            }
            val digest = MessageDigest.getInstance(algo).digest(bytes)
            val hex = digest.joinToString("") { "%02x".format(it) }
            val b64 = Base64.encodeToString(digest, Base64.NO_WRAP)
            if (!expected.equals(hex, ignoreCase = true) && expected != b64) {
                return false
            }
        }
        return true
    }

    fun ensureCachedSync(ctx: Context, script: UserscriptManager.Script) {
        if (script.requires.isNotEmpty()) {
            cacheRequires(ctx, script)
        }
        if (script.resources.isNotEmpty()) {
            prefetchResourcesSync(ctx, script)
        }
    }

    fun cacheRequires(ctx: Context, script: UserscriptManager.Script) {
        if (script.requires.isEmpty()) return
        val dir = requiresDir(ctx, script.name).apply { mkdirs() }
        for (rawUrl in script.requires) {
            val outFile = File(dir, "${sha256Short(rawUrl)}.js")
            if (outFile.isFile && outFile.length() > 0L) continue

            if (rawUrl.startsWith("data:", ignoreCase = true)) {
                val decoded = decodeDataUri(rawUrl)
                if (decoded != null) {
                    runCatching { outFile.writeBytes(decoded) }
                }
                continue
            }

            val (fetchUrl, sri) = splitSriUrl(rawUrl)
            if (!UserscriptSecurityGuard.isAllowedNetworkUrl(fetchUrl)) continue
            try {
                val req = Request.Builder()
                    .url(fetchUrl)
                    .header("User-Agent", UhHttpClient.DEFAULT_USER_AGENT)
                    .build()
                UhHttpClient.client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use
                    val bytes = resp.body?.bytes() ?: return@use
                    if (bytes.isEmpty() || bytes.size > MAX_DEPENDENCY_BYTES) return@use
                    if (!verifySri(bytes, sri)) {
                        UHLog.w("userscript", "SRI hash mismatch for @require $fetchUrl")
                        return@use
                    }
                    outFile.writeBytes(bytes)
                }
            } catch (e: Exception) {
                UHLog.w("userscript", "Failed caching @require $fetchUrl: ${e.message}")
            }
        }
    }

    fun loadCachedRequires(ctx: Context, script: UserscriptManager.Script): List<String> {
        if (script.requires.isEmpty()) return emptyList()
        val dir = requiresDir(ctx, script.name)
        val out = mutableListOf<String>()
        for (rawUrl in script.requires) {
            val file = File(dir, "${sha256Short(rawUrl)}.js")
            if (file.isFile && file.length() in 1L..MAX_DEPENDENCY_BYTES.toLong()) {
                runCatching { out.add(file.readText(Charsets.UTF_8)) }
                continue
            }
            // Instant on-the-fly decode for data: URI @require even before background cache completes
            if (rawUrl.startsWith("data:", ignoreCase = true)) {
                decodeDataUri(rawUrl)?.let { bytes ->
                    out.add(String(bytes, Charsets.UTF_8))
                }
            }
        }
        return out
    }

    fun prefetchResourcesSync(ctx: Context, script: UserscriptManager.Script) {
        if (script.resources.isEmpty()) return
        val dir = resourcesDir(ctx, script.name).apply { mkdirs() }
        for ((resName, rawUrl) in script.resources) {
            if (resName.isBlank()) continue
            val outFile = File(dir, "${sha256Short("$resName::$rawUrl")}.json")
            if (outFile.isFile && outFile.length() > 0L) continue

            if (rawUrl.startsWith("data:", ignoreCase = true)) {
                val decoded = decodeDataUri(rawUrl)
                if (decoded != null) {
                    val entry = JSONObject().apply {
                        put("text", String(decoded, Charsets.UTF_8))
                        put("url", rawUrl)
                    }
                    runCatching { outFile.writeText(entry.toString(), Charsets.UTF_8) }
                }
                continue
            }

            val (fetchUrl, sri) = splitSriUrl(rawUrl)
            if (!UserscriptSecurityGuard.isAllowedNetworkUrl(fetchUrl)) continue
            try {
                val req = Request.Builder()
                    .url(fetchUrl)
                    .header("User-Agent", UhHttpClient.DEFAULT_USER_AGENT)
                    .build()
                UhHttpClient.client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use
                    val bytes = resp.body?.bytes() ?: return@use
                    if (bytes.size > MAX_DEPENDENCY_BYTES) return@use
                    if (!verifySri(bytes, sri)) {
                        UHLog.w("userscript", "SRI hash mismatch for @resource $resName")
                        return@use
                    }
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
        for ((resName, rawUrl) in script.resources) {
            val file = File(dir, "${sha256Short("$resName::$rawUrl")}.json")
            if (file.isFile && file.length() > 0L) {
                runCatching { out.put(resName, JSONObject(file.readText(Charsets.UTF_8))) }
                continue
            }
            if (rawUrl.startsWith("data:", ignoreCase = true)) {
                decodeDataUri(rawUrl)?.let { decoded ->
                    out.put(
                        resName,
                        JSONObject().apply {
                            put("text", String(decoded, Charsets.UTF_8))
                            put("url", rawUrl)
                        }
                    )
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

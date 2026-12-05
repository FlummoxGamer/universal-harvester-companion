package app.harvester.companion

import android.content.Context
import android.net.Uri
import android.util.Base64
import app.harvester.companion.core.network.UhHttpClient
import app.harvester.companion.userscript.UserscriptLogStore
import app.harvester.companion.userscript.UserscriptMatcher
import app.harvester.companion.userscript.UserscriptParser
import app.harvester.companion.userscript.UserscriptSecurityGuard
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.zip.ZipInputStream

/**
 * Modular host facade for UH Userscript storage, matching, background `@require`/`@resource`
 * caching, and CSP-proof sandbox payload assembly.
 * Delegates parsing, matching, security, logging, and updates to `app.harvester.companion.userscript.*`.
 */
object UserscriptManager {

    private var cachedScripts: List<Script>? = null
    private val hookCache = ConcurrentHashMap<String, String>()
    private val bgExecutor = Executors.newFixedThreadPool(2)

    fun invalidateCache() {
        cachedScripts = null
    }

    data class Script(
        val name: String,
        val displayName: String,
        val namespace: String,
        val description: String,
        val version: String,
        val author: String,
        val homepage: String,
        val icon: String,
        val patterns: List<String>,
        val excludes: List<String>,
        val grants: List<String>,
        val connects: List<String>,
        val requires: List<String>,
        val resources: Map<String, String>,
        val runAt: String,
        val body: String,
        val usesSystemjs: Boolean,
        val noFrames: Boolean,
        val fileSize: Long,
        val iconUrl: String,
        val matches: List<String> = emptyList(),
        val includes: List<String> = emptyList(),
        val excludeMatches: List<String> = emptyList(),
        val rawExcludes: List<String> = emptyList(),
        val updateUrl: String = "",
        val downloadUrl: String = "",
        val supportUrl: String = "",
    )

    fun loadScripts(ctx: Context): List<Script> {
        cachedScripts?.let { return it }
        val dir = File(ctx.filesDir, "scripts")
        val list = if (!dir.isDirectory) emptyList() else dir.listFiles()
            ?.filter { it.isFile && it.extension.equals("js", true) }
            ?.mapNotNull { f ->
                try {
                    parse(f.nameWithoutExtension, f.readText(), f.length())
                } catch (_: Exception) {
                    null
                }
            }
            ?.sortedBy { it.displayName.lowercase() }
            ?: emptyList()
        cachedScripts = list
        return list
    }

    fun loadScript(ctx: Context, name: String): Script? {
        val f = File(File(ctx.filesDir, "scripts"), "$name.js")
        if (!f.isFile) return null
        return try {
            parse(name, f.readText(), f.length())
        } catch (_: Exception) {
            null
        }
    }

    fun matchingScripts(ctx: Context, url: String): List<Script> {
        if (isBadUrl(url)) return emptyList()
        return loadScripts(ctx).filter { UserscriptMatcher.matchesScript(it, url) }
    }

    fun matchingEnabledCount(ctx: Context, url: String): Int {
        val host = UserscriptSecurityGuard.extractHost(url)
        return matchingScripts(ctx, url).count { UserscriptStore.isEnabledForHost(ctx, it.name, host) }
    }

    fun parse(name: String, body: String, fileSize: Long = 0L): Script =
        UserscriptParser.parse(name, body, fileSize)

    fun install(ctx: Context, name: String, body: String): Boolean {
        invalidateCache()
        return try {
            val dir = File(ctx.filesDir, "scripts").apply { mkdirs() }
            val safe = sanitizeScriptId(name)
            File(dir, "$safe.js").writeText(body)
            val parsed = parse(safe, body, body.toByteArray().size.toLong())
            val appCtx = ctx.applicationContext
            // Always prefetch @require and @resource on background IO threads (never block UI)
            bgExecutor.execute {
                try {
                    cacheRequires(appCtx, parsed)
                    prefetchResourcesSync(appCtx, parsed)
                } catch (e: Exception) {
                    UHLog.w("userscript", "Background dependency prefetch failed: ${e.message}")
                }
            }
            UserscriptStore.markDirty(ctx)
            true
        } catch (e: Exception) {
            UHLog.throwable("userscript", "install failed", e)
            false
        }
    }

    fun installFromText(ctx: Context, body: String): Boolean {
        if (body.isBlank()) return false
        val parsed = parse("script_" + System.currentTimeMillis(), body)
        return install(ctx, parsed.displayName.ifBlank { parsed.name }, body)
    }

    fun installFromUrl(ctx: Context, url: String, callback: (Boolean) -> Unit) {
        if (!UserscriptSecurityGuard.isAllowedNetworkUrl(url)) {
            callback(false)
            return
        }
        val appCtx = ctx.applicationContext
        bgExecutor.execute {
            try {
                val req = Request.Builder()
                    .url(url)
                    .header("User-Agent", UhHttpClient.DEFAULT_USER_AGENT)
                    .build()
                UhHttpClient.client.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val body = resp.body?.string() ?: ""
                        if (body.isBlank()) {
                            callback(false)
                            return@use
                        }
                        val parsed = parse("script_" + System.currentTimeMillis(), body)
                        val ok = install(appCtx, parsed.displayName.ifBlank { parsed.name }, body)
                        callback(ok)
                    } else {
                        callback(false)
                    }
                }
            } catch (e: Exception) {
                UHLog.throwable("userscript", "install url failed", e)
                callback(false)
            }
        }
    }

    fun installFromUri(ctx: Context, uri: Uri): Boolean {
        return try {
            val input = ctx.contentResolver.openInputStream(uri) ?: return false
            val bytes = input.use { it.readBytes() }
            if (bytes.size >= 4 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte()) {
                installFromZipBytes(ctx, bytes)
            } else {
                val text = String(bytes, Charsets.UTF_8)
                val parsed = parse("script_" + System.currentTimeMillis(), text)
                install(ctx, parsed.displayName.ifBlank { parsed.name }, text)
            }
        } catch (e: Exception) {
            UHLog.throwable("userscript", "install uri failed", e)
            false
        }
    }

    private fun installFromZipBytes(ctx: Context, bytes: ByteArray): Boolean {
        return try {
            var n: String? = null
            var b: String? = null
            ZipInputStream(bytes.inputStream()).use { zip ->
                var entry = zip.nextEntry
                while (entry != null && b == null) {
                    val en = entry.name.lowercase()
                    if (en.endsWith(".user.js") || en.endsWith(".js")) {
                        n = File(entry.name).nameWithoutExtension
                        b = zip.bufferedReader().use { it.readText() }
                    }
                    entry = zip.nextEntry
                }
            }
            val nn = n
            val bb = b
            if (nn != null && bb != null) {
                val parsed = parse(nn, bb)
                install(ctx, parsed.displayName.ifBlank { parsed.name }, bb)
            } else false
        } catch (_: Exception) {
            false
        }
    }

    fun uninstall(ctx: Context, name: String): Boolean {
        invalidateCache()
        return try {
            val safe = sanitizeScriptId(name)
            File(ctx.filesDir, "requires/$safe").deleteRecursively()
            File(File(ctx.filesDir, "scripts"), "$name.js").delete().also {
                UserscriptStore.forget(ctx, name)
                MenuCommandStore.clearScript(name)
                UserscriptLogStore.clearScript(name)
            }
        } catch (_: Exception) {
            false
        }
    }

    fun saveEdited(ctx: Context, name: String, body: String): Boolean {
        invalidateCache()
        MenuCommandStore.clearScript(name)
        return install(ctx, name, body)
    }

    fun prefetchResources(ctx: Context, script: Script) {
        if (script.resources.isEmpty()) return
        val appCtx = ctx.applicationContext
        bgExecutor.execute { prefetchResourcesSync(appCtx, script) }
    }

    private fun prefetchResourcesSync(ctx: Context, script: Script) {
        for ((name, url) in script.resources) {
            if (!UserscriptSecurityGuard.isHttpOrHttps(url)) continue
            try {
                ResourceStore.ensureFetched(ctx, script.name, name, url)
            } catch (_: Exception) {}
        }
    }

    /**
     * Builds the structured payload consumed by `bg_userscript_injector.js` and `cs_userscript_gm.js`.
     * Runs on `Dispatchers.IO` via [app.harvester.companion.bridge.BridgeUserscriptDelegate].
     */
    fun buildGeckoScriptPayload(ctx: Context, url: String, isTopFrame: Boolean): JSONObject {
        val out = JSONObject()
        if (isBadUrl(url)) return out

        val host = UserscriptSecurityGuard.extractHost(url)
        val matched = matchingScripts(ctx, url).filter { s ->
            UserscriptStore.isEnabledForHost(ctx, s.name, host) && (!s.noFrames || isTopFrame)
        }

        // Capture hooks only when SessionRecorder has enabled categories (page-world hooks)
        if (isTopFrame) {
            val enabledHooks = SessionRecorder.ALL_CATEGORIES.filter { SessionRecorder.isEnabled(it) }
            if (enabledHooks.isNotEmpty()) {
                val bootSb = StringBuilder()
                for (hook in enabledHooks) {
                    val body = loadHook(ctx, hook)
                    if (body.isNotBlank()) bootSb.append(body).append("\n")
                }
                if (bootSb.isNotEmpty()) out.put("bootPayload", bootSb.toString())
            }
        }

        val gmData = buildGmDataJson(ctx, matched)
        val resData = buildResourceDataJson(ctx, matched)
        val packets = JSONArray()

        for (script in matched) {
            ensureRequiresCachedOnIo(ctx, script)
            val requiresArr = loadCachedRequiresArray(ctx, script)
            val packet = JSONObject().apply {
                put("name", script.name)
                put("displayName", script.displayName)
                put("runAt", script.runAt)
                put("code", script.body)
                put("requires", requiresArr)
                put("grants", JSONArray(script.grants))
                put("connects", JSONArray(script.connects))
                put("usesSystemjs", script.usesSystemjs)
                put("meta", buildScriptMetaJson(script))
            }
            packets.put(packet)
        }

        out.put("gmData", gmData)
        out.put("resources", resData)
        out.put("packets", packets)
        return out
    }

    private fun ensureRequiresCachedOnIo(ctx: Context, script: Script) {
        if (script.requires.isEmpty()) return
        val dir = requiresDir(ctx, script.name)
        val existing = dir.listFiles { f -> f.isFile && f.name.startsWith("req_") }?.size ?: 0
        if (existing < script.requires.size) {
            cacheRequires(ctx, script)
        }
    }

    private fun requiresDir(ctx: Context, scriptName: String): File {
        val safe = sanitizeScriptId(scriptName)
        return File(ctx.filesDir, "requires/$safe").apply { mkdirs() }
    }

    private fun cacheRequires(ctx: Context, script: Script) {
        val dir = requiresDir(ctx, script.name)
        try { dir.listFiles()?.forEach { it.delete() } } catch (_: Exception) {}
        script.requires.forEachIndexed { idx, url ->
            val target = File(dir, "req_${idx.toString().padStart(3, '0')}.js")
            try {
                if (url.startsWith("data:")) {
                    val decoded = decodeDataUrl(url) ?: return@forEachIndexed
                    target.writeText(decoded)
                } else if (UserscriptSecurityGuard.isAllowedNetworkUrl(url)) {
                    val req = Request.Builder()
                        .url(url)
                        .header("User-Agent", UhHttpClient.DEFAULT_USER_AGENT)
                        .build()
                    UhHttpClient.client.newCall(req).execute().use { resp ->
                        if (resp.isSuccessful && resp.body != null) {
                            resp.body!!.byteStream().use { input ->
                                target.outputStream().use { input.copyTo(it) }
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                UHLog.w("userscript", "require fetch failed idx=$idx url=$url: ${e.message}")
            }
        }
    }

    private fun loadCachedRequiresArray(ctx: Context, script: Script): JSONArray {
        val arr = JSONArray()
        if (script.requires.isEmpty()) return arr
        val dir = requiresDir(ctx, script.name)
        val files = dir.listFiles { f -> f.isFile && f.name.startsWith("req_") }
            ?.sortedBy { it.name } ?: return arr
        for (f in files) {
            try {
                val txt = f.readText()
                if (txt.isNotBlank()) arr.put(txt)
            } catch (_: Exception) {}
        }
        return arr
    }

    private fun decodeDataUrl(url: String): String? = try {
        val comma = url.indexOf(',')
        if (comma < 0) null else {
            val meta = url.substring(5, comma)
            val data = url.substring(comma + 1)
            if (meta.contains("base64", ignoreCase = true)) {
                String(Base64.decode(data, Base64.DEFAULT), Charsets.UTF_8)
            } else {
                java.net.URLDecoder.decode(data, "UTF-8")
            }
        }
    } catch (_: Exception) {
        null
    }

    private fun buildGmDataJson(ctx: Context, scripts: List<Script>): JSONObject {
        val root = JSONObject()
        if (scripts.isEmpty()) return root
        val allowedNames = scripts.map { it.name }.toSet()
        val prefs = ctx.getSharedPreferences("uh_gm", Context.MODE_PRIVATE)
        for ((k, v) in prefs.all) {
            val parts = k.split("::", limit = 2)
            if (parts.size == 2 && parts[0] in allowedNames) {
                val script = parts[0]
                val key = parts[1]
                if (!root.has(script)) root.put(script, JSONObject())
                root.getJSONObject(script).put(key, v?.toString() ?: "")
            }
        }
        return root
    }

    private fun buildResourceDataJson(ctx: Context, scripts: List<Script>): JSONObject {
        val root = JSONObject()
        for (s in scripts) {
            if (s.resources.isEmpty()) continue
            val sObj = JSONObject()
            for ((resName, resUrl) in s.resources) {
                var txt = ResourceStore.getText(ctx, s.name, resName)
                var url = ResourceStore.getUrl(ctx, s.name, resName)
                if (txt == null && url == null && UserscriptSecurityGuard.isHttpOrHttps(resUrl)) {
                    try {
                        ResourceStore.ensureFetched(ctx, s.name, resName, resUrl)
                        txt = ResourceStore.getText(ctx, s.name, resName)
                        url = ResourceStore.getUrl(ctx, s.name, resName)
                    } catch (_: Exception) {}
                }
                val entry = JSONObject()
                if (txt != null) entry.put("text", txt)
                if (url != null) entry.put("url", url)
                sObj.put(resName, entry)
            }
            root.put(s.name, sObj)
        }
        return root
    }

    private fun buildScriptMetaJson(script: Script): JSONObject = JSONObject().apply {
        put("name", script.name)
        put("displayName", script.displayName)
        put("namespace", script.namespace)
        put("description", script.description)
        put("version", script.version)
        put("author", script.author)
        put("homepage", script.homepage)
        put("homepageURL", script.homepage)
        put("supportURL", script.supportUrl)
        put("updateURL", script.updateUrl)
        put("downloadURL", script.downloadUrl)
        put("icon", script.icon)
        put("runAt", script.runAt)
        put("matches", JSONArray(script.patterns))
        put("includes", JSONArray(script.includes))
        put("excludes", JSONArray(script.excludes))
        put("grants", JSONArray(script.grants))
        put("connects", JSONArray(script.connects))
        put("resources", JSONObject(script.resources))
    }

    private fun sanitizeScriptId(name: String): String =
        name.replace(Regex("""[^a-zA-Z0-9_\-]"""), "_").take(80).ifBlank { "script_${System.currentTimeMillis()}" }

    private fun isBadUrl(url: String): Boolean {
        if (url.isBlank() || url == "about:blank") return true
        return url.startsWith("chrome-error://") ||
            url.startsWith("chrome://") ||
            url.startsWith("moz-extension://") ||
            url.startsWith("data:") ||
            url.startsWith("blob:") ||
            url.startsWith("javascript:")
    }

    private fun loadAsset(ctx: Context, path: String): String {
        hookCache[path]?.let { return it }
        val body = try {
            ctx.assets.open(path).bufferedReader().use { it.readText() }
        } catch (_: Exception) {
            ""
        }
        if (body.isNotBlank()) hookCache[path] = body
        return body
    }

    private fun loadHook(ctx: Context, name: String): String = loadAsset(ctx, "hooks/$name.js")
}

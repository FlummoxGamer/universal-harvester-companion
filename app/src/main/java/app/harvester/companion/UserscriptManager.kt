package app.harvester.companion

import android.content.Context
import android.net.Uri
import app.harvester.companion.core.network.UhHttpClient
import app.harvester.companion.userscript.UserscriptDependencyCache
import app.harvester.companion.userscript.UserscriptLogStore
import app.harvester.companion.userscript.UserscriptMatcher
import app.harvester.companion.userscript.UserscriptParser
import app.harvester.companion.userscript.UserscriptRegistryBuilder
import app.harvester.companion.userscript.UserscriptSecurityGuard
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors
import java.util.zip.ZipInputStream

/**
 * Slim host facade for UH Userscript storage, lifecycle, and native Gecko registry synchronization.
 * Delegates dependency caching to [UserscriptDependencyCache] and payload assembly to [UserscriptRegistryBuilder].
 */
object UserscriptManager {

    @Volatile
    private var cachedScripts: List<Script>? = null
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
        val injectInto: String = "auto",
        val sandbox: String = "",
        val unwrap: Boolean = false,
        val scriptMetaStr: String = "",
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
        if (UserscriptRegistryBuilder.isBadUrl(url)) return emptyList()
        return loadScripts(ctx).filter { script ->
            runCatching { UserscriptMatcher.matchesScript(ctx, script, url) }.getOrDefault(false)
        }
    }

    fun matchingEnabledCount(ctx: Context, url: String): Int {
        return matchingScripts(ctx, url).count { UserscriptStore.isEnabled(ctx, it.name) }
    }

    fun parse(name: String, body: String, fileSize: Long = 0L): Script =
        UserscriptParser.parse(name, body, fileSize)

    fun install(ctx: Context, name: String, body: String): Boolean {
        invalidateCache()
        return try {
            val dir = File(ctx.filesDir, "scripts").apply { mkdirs() }
            val safe = UserscriptDependencyCache.sanitizeScriptId(name)
            File(dir, "$safe.js").writeText(body)
            val parsed = parse(safe, body, body.toByteArray().size.toLong())
            val appCtx = ctx.applicationContext
            UserscriptStore.markDirty(appCtx)
            bgExecutor.execute {
                try {
                    UserscriptDependencyCache.cacheRequires(appCtx, parsed)
                    UserscriptDependencyCache.prefetchResourcesSync(appCtx, parsed)
                } catch (e: Exception) {
                    UHLog.w("userscript", "Background dependency prefetch failed: ${e.message}")
                } finally {
                    GeckoWebExtensionBridge.syncUserscriptsRegistry()
                }
            }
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
            UserscriptDependencyCache.deleteRequires(ctx, name)
            val deleted = File(File(ctx.filesDir, "scripts"), "$name.js").delete()
            UserscriptStore.forget(ctx, name)
            app.harvester.companion.userscript.UserscriptSettingsStore.forgetScript(ctx, name)
            MenuCommandStore.clearScript(name)
            UserscriptLogStore.clearScript(name)
            GeckoWebExtensionBridge.syncUserscriptsRegistry()
            deleted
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
        bgExecutor.execute {
            UserscriptDependencyCache.prefetchResourcesSync(appCtx, script)
            GeckoWebExtensionBridge.syncUserscriptsRegistry()
        }
    }

    fun buildFullRegistryPayload(ctx: Context): JSONObject =
        UserscriptRegistryBuilder.buildFullRegistryPayload(ctx)

    fun buildRegistryManifest(ctx: Context): JSONObject =
        UserscriptRegistryBuilder.buildManifest(ctx)

    fun buildSingleScriptBundle(ctx: Context, name: String): JSONObject? =
        UserscriptRegistryBuilder.buildSingleScriptBundle(ctx, name)

    fun buildMatchingScriptNames(ctx: Context, url: String, isTopFrame: Boolean): JSONObject =
        UserscriptRegistryBuilder.buildMatchingScriptNames(ctx, url, isTopFrame)

    fun buildBootHooksPayload(ctx: Context): JSONObject =
        UserscriptRegistryBuilder.buildBootHooksPayload(ctx)

    fun buildGeckoScriptPayload(ctx: Context, url: String, isTopFrame: Boolean): JSONObject =
        UserscriptRegistryBuilder.buildPerUrlPayload(ctx, url, isTopFrame)
}

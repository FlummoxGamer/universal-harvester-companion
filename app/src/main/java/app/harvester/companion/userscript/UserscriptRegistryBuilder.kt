package app.harvester.companion.userscript

import android.content.Context
import app.harvester.companion.SessionRecorder
import app.harvester.companion.UserscriptManager
import app.harvester.companion.UserscriptStore
import org.json.JSONArray
import org.json.JSONObject

/**
 * Compiles full native-registration bundles and per-URL manual-run payloads
 * for the UH Bridge background userscript engine.
 */
internal object UserscriptRegistryBuilder {

    fun isBadUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return true
        val lower = url.trim().lowercase()
        return !(lower.startsWith("http://") || lower.startsWith("https://"))
    }

    fun buildFullRegistryPayload(ctx: Context): JSONObject {
        val appCtx = ctx.applicationContext
        val allScripts = UserscriptManager.loadScripts(appCtx)
        val enabledScripts = allScripts.filter { UserscriptStore.isEnabled(appCtx, it.name) }

        val scriptsArray = JSONArray()
        val resourcesRoot = JSONObject()
        val gmDataRoot = loadGmDataForScripts(appCtx, enabledScripts.map { it.name }.toSet())

        for (script in enabledScripts) {
            scriptsArray.put(buildPacket(appCtx, script))
            val resObj = UserscriptDependencyCache.loadCachedResources(appCtx, script)
            if (resObj.length() > 0) {
                resourcesRoot.put(script.name, resObj)
            }
        }

        return JSONObject().apply {
            put("scripts", scriptsArray)
            put("gmData", gmDataRoot)
            put("resources", resourcesRoot)
        }
    }

    fun buildPerUrlPayload(ctx: Context, url: String, isTopFrame: Boolean): JSONObject {
        val appCtx = ctx.applicationContext
        val packetsArray = JSONArray()
        val resourcesRoot = JSONObject()
        val matchedNames = mutableSetOf<String>()

        if (!isBadUrl(url)) {
            val host = UserscriptSecurityGuard.extractHost(url)
            val matched = UserscriptManager.matchingScripts(appCtx, url).filter { script ->
                UserscriptStore.isEnabledForHost(appCtx, script.name, host) &&
                    (isTopFrame || !script.noFrames)
            }
            for (script in matched) {
                matchedNames.add(script.name)
                packetsArray.put(buildPacket(appCtx, script))
                val resObj = UserscriptDependencyCache.loadCachedResources(appCtx, script)
                if (resObj.length() > 0) {
                    resourcesRoot.put(script.name, resObj)
                }
            }
        }

        val gmDataRoot = loadGmDataForScripts(appCtx, matchedNames)
        val out = JSONObject().apply {
            put("packets", packetsArray)
            put("gmData", gmDataRoot)
            put("resources", resourcesRoot)
        }

        if (isTopFrame && SessionRecorder.isActive()) {
            val boot = buildCaptureBootPayload(appCtx)
            if (boot.isNotBlank()) {
                out.put("bootPayload", boot)
            }
        }
        return out
    }

    private fun buildPacket(ctx: Context, script: UserscriptManager.Script): JSONObject {
        val patterns = (script.matches + script.includes).ifEmpty { script.patterns }
        val excludes = (script.excludeMatches + script.rawExcludes).ifEmpty { script.excludes }
        val disabledHosts = UserscriptStore.getDisabledHosts(ctx, script.name)
        val requires = UserscriptDependencyCache.loadCachedRequires(ctx, script)
        val grantNone = script.grants.isEmpty() ||
            (script.grants.size == 1 && script.grants[0].equals("none", ignoreCase = true))

        val meta = JSONObject().apply {
            put("name", script.name)
            put("displayName", script.displayName)
            put("namespace", script.namespace)
            put("description", script.description)
            put("version", script.version)
            put("author", script.author)
            put("homepage", script.homepage)
            put("icon", script.icon)
            put("run-at", script.runAt)
            put("matches", JSONArray(script.matches))
            put("includes", JSONArray(script.includes))
            put("excludes", JSONArray(excludes))
            put("grant", JSONArray(script.grants))
        }

        return JSONObject().apply {
            put("name", script.name)
            put("code", script.body)
            put("runAt", script.runAt)
            put("noFrames", script.noFrames)
            put("grantNone", grantNone)
            put("grants", JSONArray(script.grants))
            put("connects", JSONArray(script.connects))
            put("requires", JSONArray(requires))
            put("patterns", JSONArray(patterns))
            put("excludes", JSONArray(excludes))
            put("disabledHosts", JSONArray(disabledHosts.toList()))
            put("meta", meta)
        }
    }

    private fun loadGmDataForScripts(ctx: Context, scriptNames: Set<String>): JSONObject {
        val root = JSONObject()
        if (scriptNames.isEmpty()) return root
        val prefs = ctx.getSharedPreferences("uh_gm", Context.MODE_PRIVATE)
        val all = prefs.all
        for ((fullKey, rawVal) in all) {
            val sep = fullKey.indexOf("::")
            if (sep <= 0) continue
            val scriptName = fullKey.substring(0, sep)
            if (scriptName !in scriptNames) continue
            val key = fullKey.substring(sep + 2)
            if (key.isEmpty()) continue
            val bucket = root.optJSONObject(scriptName) ?: JSONObject().also { root.put(scriptName, it) }
            bucket.put(key, rawVal?.toString() ?: "")
        }
        return root
    }

    private fun buildCaptureBootPayload(ctx: Context): String {
        val sb = StringBuilder()
        fun appendAsset(path: String) {
            runCatching {
                ctx.assets.open(path).bufferedReader().use { r ->
                    sb.append(r.readText()).append("\n;\n")
                }
            }
        }
        appendAsset("hooks/bridge.js")
        for (cat in SessionRecorder.ALL_CATEGORIES) {
            if (cat != "header" && SessionRecorder.isEnabled(cat)) {
                appendAsset("hooks/$cat.js")
            }
        }
        return sb.toString()
    }
}

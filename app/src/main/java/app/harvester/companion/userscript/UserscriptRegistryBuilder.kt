package app.harvester.companion.userscript

import android.content.Context
import app.harvester.companion.BuildConfig
import app.harvester.companion.SessionRecorder
import app.harvester.companion.UserscriptManager
import app.harvester.companion.UserscriptStore
import org.json.JSONArray
import org.json.JSONObject

/**
 * Compiles chunked registry manifests, per-script execution bundles, and per-URL
 * matching lists for the UH Bridge background userscript engine.
 */
internal object UserscriptRegistryBuilder {

    fun isBadUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return true
        val lower = url.trim().lowercase()
        return !(lower.startsWith("http://") || lower.startsWith("https://"))
    }

    fun buildManifest(ctx: Context): JSONObject {
        val appCtx = ctx.applicationContext
        val globalCfg = UserscriptSettingsStore.getGlobal(appCtx)
        val enabledScripts = UserscriptManager.loadScripts(appCtx)
            .filter { script ->
                UserscriptStore.isEnabled(appCtx, script.name) &&
                    UserscriptSettingsStore.effectivePatterns(
                        script,
                        UserscriptSettingsStore.getScript(appCtx, script.name),
                    ).isNotEmpty()
            }

        val namesArray = JSONArray()
        for (script in enabledScripts) {
            namesArray.put(script.name)
        }

        return JSONObject().apply {
            put("scriptNames", namesArray)
            put("gmData", JSONObject())
            put("resources", JSONObject())
            put("allowInPrivateTabs", globalCfg.allowInPrivateTabs)
            put("securityPolicy", UserscriptSensitiveSiteEngine.buildBridgePolicyJson(globalCfg))
        }
    }

    fun buildSingleScriptBundle(ctx: Context, name: String): JSONObject? {
        if (name.isBlank()) return null
        val appCtx = ctx.applicationContext
        if (!UserscriptStore.isEnabled(appCtx, name)) return null
        val script = UserscriptManager.loadScript(appCtx, name) ?: return null
        UserscriptDependencyCache.ensureCachedSync(appCtx, script)
        val globalCfg = UserscriptSettingsStore.getGlobal(appCtx)
        val packet = buildPacket(appCtx, script, globalCfg) ?: return null
        val resourcesRoot = JSONObject()
        val resObj = UserscriptDependencyCache.loadCachedResources(appCtx, script)
        if (resObj.length() > 0) {
            resourcesRoot.put(script.name, resObj)
        }
        val gmDataRoot = loadGmDataForScripts(appCtx, setOf(script.name))
        return JSONObject().apply {
            put("packet", packet)
            put("gmData", gmDataRoot)
            put("resources", resourcesRoot)
            put("allowInPrivateTabs", globalCfg.allowInPrivateTabs)
            put("securityPolicy", UserscriptSensitiveSiteEngine.buildBridgePolicyJson(globalCfg))
        }
    }

    fun buildMatchingScriptNames(ctx: Context, url: String, isTopFrame: Boolean): JSONObject {
        val appCtx = ctx.applicationContext
        val globalCfg = UserscriptSettingsStore.getGlobal(appCtx)
        val sensitiveDecision = UserscriptSensitiveSiteEngine.evaluate(url, globalCfg)
        val namesArray = JSONArray()
        if (!isBadUrl(url) && !sensitiveDecision.isPaused) {
            UserscriptManager.matchingScripts(appCtx, url)
                .filter { script ->
                    if (!UserscriptStore.isEnabled(appCtx, script.name)) return@filter false
                    val cfg = UserscriptSettingsStore.getScript(appCtx, script.name)
                    if (UserscriptSettingsStore.effectivePatterns(script, cfg).isEmpty()) return@filter false
                    isTopFrame || !resolveNoFrames(script, cfg)
                }
                .forEach { namesArray.put(it.name) }
        }
        return JSONObject().apply {
            put("names", namesArray)
            put("allowInPrivateTabs", globalCfg.allowInPrivateTabs)
            put("pausedBySensitiveShield", sensitiveDecision.isPaused)
            put("securityPolicy", UserscriptSensitiveSiteEngine.buildBridgePolicyJson(globalCfg))
            if (isTopFrame && SessionRecorder.isActive()) {
                val boot = buildCaptureBootPayload(appCtx)
                if (boot.isNotBlank()) put("bootPayload", boot)
            }
        }
    }

    fun buildBootHooksPayload(ctx: Context): JSONObject {
        val appCtx = ctx.applicationContext
        val boot = if (SessionRecorder.isActive()) buildCaptureBootPayload(appCtx) else ""
        return JSONObject().apply {
            put("bootPayload", boot)
        }
    }

    fun buildFullRegistryPayload(ctx: Context): JSONObject {
        val appCtx = ctx.applicationContext
        val globalCfg = UserscriptSettingsStore.getGlobal(appCtx)
        val enabledScripts = UserscriptManager.loadScripts(appCtx)
            .filter { UserscriptStore.isEnabled(appCtx, it.name) }

        val scriptsArray = JSONArray()
        val resourcesRoot = JSONObject()
        val gmDataRoot = loadGmDataForScripts(appCtx, enabledScripts.map { it.name }.toSet())

        for (script in enabledScripts) {
            val packet = buildPacket(appCtx, script, globalCfg) ?: continue
            scriptsArray.put(packet)
            val resObj = UserscriptDependencyCache.loadCachedResources(appCtx, script)
            if (resObj.length() > 0) {
                resourcesRoot.put(script.name, resObj)
            }
        }

        return JSONObject().apply {
            put("scripts", scriptsArray)
            put("gmData", gmDataRoot)
            put("resources", resourcesRoot)
            put("allowInPrivateTabs", globalCfg.allowInPrivateTabs)
            put("securityPolicy", UserscriptSensitiveSiteEngine.buildBridgePolicyJson(globalCfg))
        }
    }

    fun buildPerUrlPayload(ctx: Context, url: String, isTopFrame: Boolean): JSONObject {
        val appCtx = ctx.applicationContext
        val globalCfg = UserscriptSettingsStore.getGlobal(appCtx)
        val sensitiveDecision = UserscriptSensitiveSiteEngine.evaluate(url, globalCfg)
        val packetsArray = JSONArray()
        val resourcesRoot = JSONObject()
        val matchedNames = mutableSetOf<String>()

        if (!isBadUrl(url) && !sensitiveDecision.isPaused) {
            val matched = UserscriptManager.matchingScripts(appCtx, url).filter { script ->
                if (!UserscriptStore.isEnabled(appCtx, script.name)) return@filter false
                val cfg = UserscriptSettingsStore.getScript(appCtx, script.name)
                isTopFrame || !resolveNoFrames(script, cfg)
            }
            for (script in matched) {
                val packet = buildPacket(appCtx, script, globalCfg) ?: continue
                matchedNames.add(script.name)
                packetsArray.put(packet)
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
            put("allowInPrivateTabs", globalCfg.allowInPrivateTabs)
            put("pausedBySensitiveShield", sensitiveDecision.isPaused)
            put("securityPolicy", UserscriptSensitiveSiteEngine.buildBridgePolicyJson(globalCfg))
        }

        if (isTopFrame && SessionRecorder.isActive()) {
            val boot = buildCaptureBootPayload(appCtx)
            if (boot.isNotBlank()) {
                out.put("bootPayload", boot)
            }
        }
        return out
    }

    private fun resolveNoFrames(script: UserscriptManager.Script, cfg: UserscriptScriptSettings): Boolean =
        when (cfg.frameMode) {
            "top" -> true
            "all" -> false
            else -> script.noFrames
        }

    private fun buildPacket(
        ctx: Context,
        script: UserscriptManager.Script,
        globalCfg: UserscriptGlobalSettings,
    ): JSONObject? {
        val cfg = UserscriptSettingsStore.getScript(ctx, script.name)
        val patterns = UserscriptSettingsStore.effectivePatterns(script, cfg)
        if (patterns.isEmpty()) return null
        val excludes = UserscriptSettingsStore.effectiveExcludes(script, cfg)
        val effectiveGrants = UserscriptSettingsStore.effectiveGrants(script, cfg)
        val effectiveConnects = UserscriptSettingsStore.effectiveConnects(script, cfg)
        val requires = if (script.requires.isEmpty()) {
            emptyList()
        } else {
            val loaded = UserscriptDependencyCache.loadCachedRequires(ctx, script)
            if (loaded.size < script.requires.size) {
                UserscriptDependencyCache.cacheRequires(ctx, script)
                UserscriptDependencyCache.loadCachedRequires(ctx, script)
            } else {
                loaded
            }
        }
        val effectiveRunAt = cfg.runAtOverride.ifBlank { script.runAt }
        val effectiveInjectInto = cfg.injectIntoOverride.ifBlank {
            if (script.injectInto != "auto") script.injectInto else globalCfg.defaultInjectInto
        }
        val effectiveNoFrames = resolveNoFrames(script, cfg)
        val grantNone = effectiveGrants.isEmpty() ||
            (effectiveGrants.size == 1 && effectiveGrants[0].equals("none", ignoreCase = true))

        val meta = JSONObject().apply {
            put("name", script.name)
            put("displayName", script.displayName)
            put("namespace", script.namespace)
            put("description", script.description)
            put("version", script.version)
            put("author", script.author)
            put("homepage", script.homepage)
            put("icon", script.icon)
            put("run-at", effectiveRunAt)
            put("inject-into", effectiveInjectInto)
            put("matches", JSONArray(script.matches))
            put("includes", JSONArray(script.includes))
            put("excludes", JSONArray(excludes))
            put("grant", JSONArray(effectiveGrants))
            put("unwrap", script.unwrap)
        }

        return JSONObject().apply {
            put("name", script.name)
            put("appVersion", BuildConfig.VERSION_NAME)
            put("code", script.body)
            put("runAt", effectiveRunAt)
            put("injectInto", effectiveInjectInto)
            put("sandbox", script.sandbox)
            put("unwrap", script.unwrap)
            put("noFrames", effectiveNoFrames)
            put("grantNone", grantNone)
            put("grants", JSONArray(effectiveGrants))
            put("connects", JSONArray(effectiveConnects))
            put("requires", JSONArray(requires))
            put("patterns", JSONArray(patterns))
            put("excludes", JSONArray(excludes))
            put("disabledHosts", JSONArray())
            put("compatHandlerAlias", cfg.compatHandlerAlias)
            put("allowInPrivateTabs", globalCfg.allowInPrivateTabs)
            put("scriptMetaStr", script.scriptMetaStr)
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

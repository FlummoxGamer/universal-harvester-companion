package app.harvester.companion.userscript

import android.content.Context
import app.harvester.companion.UserscriptManager
import app.harvester.companion.UserscriptStore
import org.json.JSONArray
import org.json.JSONObject

/**
 * Persistent storage for Default Userscript Settings and Per-Script Settings overrides.
 * Also provides storage inspection/cleanup helpers for script GM key-value data.
 */
object UserscriptSettingsStore {

    private const val PREF_NAME = "uh_userscript_settings"
    private const val KEY_GLOBAL = "global_settings_json"
    private const val KEY_SCRIPT_PREFIX = "script_cfg_"

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    fun getGlobal(ctx: Context): UserscriptGlobalSettings {
        val raw = prefs(ctx).getString(KEY_GLOBAL, null) ?: return UserscriptGlobalSettings()
        return try {
            val o = JSONObject(raw)
            UserscriptGlobalSettings(
                autoUpdateEnabled = o.optBoolean("autoUpdateEnabled", true),
                autoUpdateIntervalHours = o.optInt("autoUpdateIntervalHours", 24),
                updateOnWifiOnly = o.optBoolean("updateOnWifiOnly", false),
                defaultInjectInto = o.optString("defaultInjectInto", "auto").ifBlank { "auto" },
                allowInPrivateTabs = o.optBoolean("allowInPrivateTabs", false),
                securityScanEnabled = o.optBoolean("securityScanEnabled", true),
                warnOnUpdateEscalation = o.optBoolean("warnOnUpdateEscalation", true),
                sensitiveSiteProtectionEnabled = o.optBoolean("sensitiveSiteProtectionEnabled", true),
                disabledSensitiveCategories = jsonArrayToList(o.optJSONArray("disabledSensitiveCategories")).toSet(),
                customSensitiveSites = jsonArrayToList(o.optJSONArray("customSensitiveSites")),
                allowedSensitiveSites = jsonArrayToList(o.optJSONArray("allowedSensitiveSites")),
                strictConnectEnforcement = o.optBoolean("strictConnectEnforcement", true),
                sensitiveInputGuardEnabled = o.optBoolean("sensitiveInputGuardEnabled", true),
            )
        } catch (_: Exception) {
            UserscriptGlobalSettings()
        }
    }

    fun setGlobal(ctx: Context, settings: UserscriptGlobalSettings) {
        val o = JSONObject().apply {
            put("autoUpdateEnabled", settings.autoUpdateEnabled)
            put("autoUpdateIntervalHours", settings.autoUpdateIntervalHours)
            put("updateOnWifiOnly", settings.updateOnWifiOnly)
            put("defaultInjectInto", settings.defaultInjectInto)
            put("allowInPrivateTabs", settings.allowInPrivateTabs)
            put("securityScanEnabled", settings.securityScanEnabled)
            put("warnOnUpdateEscalation", settings.warnOnUpdateEscalation)
            put("sensitiveSiteProtectionEnabled", settings.sensitiveSiteProtectionEnabled)
            put("disabledSensitiveCategories", JSONArray(settings.disabledSensitiveCategories.toList()))
            put("customSensitiveSites", JSONArray(settings.customSensitiveSites))
            put("allowedSensitiveSites", JSONArray(settings.allowedSensitiveSites))
            put("strictConnectEnforcement", settings.strictConnectEnforcement)
            put("sensitiveInputGuardEnabled", settings.sensitiveInputGuardEnabled)
        }
        prefs(ctx).edit().putString(KEY_GLOBAL, o.toString()).apply()
        UserscriptStore.markDirty(ctx)
    }

    fun getScript(ctx: Context, scriptName: String): UserscriptScriptSettings {
        val raw = prefs(ctx).getString(KEY_SCRIPT_PREFIX + scriptName, null)
            ?: return UserscriptScriptSettings()
        return parseScriptJson(raw)
    }

    fun setScript(ctx: Context, scriptName: String, settings: UserscriptScriptSettings) {
        prefs(ctx).edit()
            .putString(KEY_SCRIPT_PREFIX + scriptName, encodeScriptJson(settings).toString())
            .apply()
        UserscriptStore.markDirty(ctx)
    }

    fun forgetScript(ctx: Context, scriptName: String) {
        prefs(ctx).edit().remove(KEY_SCRIPT_PREFIX + scriptName).apply()
        clearScriptStorage(ctx, scriptName)
    }

    fun exportAllAsJson(ctx: Context): JSONObject {
        val root = JSONObject()
        val p = prefs(ctx)
        p.getString(KEY_GLOBAL, null)?.let { raw ->
            runCatching { root.put("global", JSONObject(raw)) }
        }
        val perScript = JSONObject()
        for ((k, v) in p.all) {
            if (k.startsWith(KEY_SCRIPT_PREFIX) && v is String) {
                val sn = k.removePrefix(KEY_SCRIPT_PREFIX)
                runCatching { perScript.put(sn, JSONObject(v)) }
            }
        }
        root.put("scripts", perScript)
        return root
    }

    fun importAllFromJson(ctx: Context, root: JSONObject) {
        val ed = prefs(ctx).edit()
        root.optJSONObject("global")?.let { ed.putString(KEY_GLOBAL, it.toString()) }
        root.optJSONObject("scripts")?.let { scriptsObj ->
            for (sn in scriptsObj.keys()) {
                val cfg = scriptsObj.optJSONObject(sn) ?: continue
                ed.putString(KEY_SCRIPT_PREFIX + sn, cfg.toString())
            }
        }
        ed.apply()
    }

    /** Returns grants allowed after applying per-script disabled capability groups. */
    fun effectiveGrants(script: UserscriptManager.Script, cfg: UserscriptScriptSettings): List<String> {
        if (cfg.disabledCapabilities.isEmpty()) return script.grants
        val blockedLower = buildSet {
            for (capId in cfg.disabledCapabilities) {
                UserscriptSecurityScanner.CAPABILITY_GRANT_MAP[capId]?.forEach { add(it.lowercase()) }
            }
        }
        if (blockedLower.isEmpty()) return script.grants
        return script.grants.filterNot { it.lowercase() in blockedLower }
    }

    fun effectiveConnects(script: UserscriptManager.Script, cfg: UserscriptScriptSettings): List<String> {
        if (cfg.customConnects.isEmpty()) return script.connects
        return (script.connects + cfg.customConnects)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
    }

    fun effectivePatterns(script: UserscriptManager.Script, cfg: UserscriptScriptSettings): List<String> {
        val base = if (cfg.useOriginalMatches) {
            (script.matches + script.includes).ifEmpty { script.patterns }
        } else {
            emptyList()
        }
        val combined = (base + cfg.customMatches).map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        return combined.ifEmpty { if (cfg.useOriginalMatches) listOf("*://*/*") else emptyList() }
    }

    fun effectiveExcludes(script: UserscriptManager.Script, cfg: UserscriptScriptSettings): List<String> {
        val base = (script.excludeMatches + script.rawExcludes).ifEmpty { script.excludes }
        return (base + cfg.customExcludes).map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    }

    fun getScriptStorageStats(ctx: Context, scriptName: String): Pair<Int, Long> {
        val gmPrefs = ctx.getSharedPreferences("uh_gm", Context.MODE_PRIVATE)
        val prefix = "$scriptName::"
        var count = 0
        var bytes = 0L
        for ((k, v) in gmPrefs.all) {
            if (k.startsWith(prefix)) {
                count++
                bytes += (v?.toString()?.toByteArray(Charsets.UTF_8)?.size ?: 0)
            }
        }
        return count to bytes
    }

    fun clearScriptStorage(ctx: Context, scriptName: String) {
        val gmPrefs = ctx.getSharedPreferences("uh_gm", Context.MODE_PRIVATE)
        val prefix = "$scriptName::"
        val ed = gmPrefs.edit()
        var changed = false
        for (k in gmPrefs.all.keys) {
            if (k.startsWith(prefix)) {
                ed.remove(k)
                changed = true
            }
        }
        if (changed) ed.apply()
    }

    fun clearAllScriptStorage(ctx: Context) {
        ctx.getSharedPreferences("uh_gm", Context.MODE_PRIVATE).edit().clear().apply()
        UserscriptStore.markDirty(ctx)
    }

    private fun parseScriptJson(raw: String): UserscriptScriptSettings = try {
        val o = JSONObject(raw)
        UserscriptScriptSettings(
            autoUpdateMode = o.optString("autoUpdateMode", "default").ifBlank { "default" },
            customUpdateUrl = o.optString("customUpdateUrl", ""),
            customDownloadUrl = o.optString("customDownloadUrl", ""),
            runAtOverride = o.optString("runAtOverride", ""),
            injectIntoOverride = o.optString("injectIntoOverride", ""),
            frameMode = o.optString("frameMode", "default").ifBlank { "default" },
            compatHandlerAlias = o.optBoolean("compatHandlerAlias", false),
            useOriginalMatches = o.optBoolean("useOriginalMatches", true),
            customMatches = jsonArrayToList(o.optJSONArray("customMatches")),
            customExcludes = jsonArrayToList(o.optJSONArray("customExcludes")),
            disabledCapabilities = jsonArrayToList(o.optJSONArray("disabledCapabilities")).toSet(),
            customConnects = jsonArrayToList(o.optJSONArray("customConnects")),
        )
    } catch (_: Exception) {
        UserscriptScriptSettings()
    }

    private fun encodeScriptJson(s: UserscriptScriptSettings): JSONObject = JSONObject().apply {
        put("autoUpdateMode", s.autoUpdateMode)
        put("customUpdateUrl", s.customUpdateUrl)
        put("customDownloadUrl", s.customDownloadUrl)
        put("runAtOverride", s.runAtOverride)
        put("injectIntoOverride", s.injectIntoOverride)
        put("frameMode", s.frameMode)
        put("compatHandlerAlias", s.compatHandlerAlias)
        put("useOriginalMatches", s.useOriginalMatches)
        put("customMatches", JSONArray(s.customMatches))
        put("customExcludes", JSONArray(s.customExcludes))
        put("disabledCapabilities", JSONArray(s.disabledCapabilities.toList()))
        put("customConnects", JSONArray(s.customConnects))
    }

    private fun jsonArrayToList(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        val out = mutableListOf<String>()
        for (i in 0 until arr.length()) {
            val s = arr.optString(i).trim()
            if (s.isNotEmpty()) out.add(s)
        }
        return out
    }
}

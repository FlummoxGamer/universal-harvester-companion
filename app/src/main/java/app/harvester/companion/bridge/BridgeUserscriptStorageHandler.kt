package app.harvester.companion.bridge

import android.content.Context
import app.harvester.companion.userscript.UserscriptLogLevel
import app.harvester.companion.userscript.UserscriptLogStore
import app.harvester.companion.userscript.UserscriptSecurityGuard
import org.json.JSONObject
import org.mozilla.geckoview.GeckoResult

/**
 * Handles quota-enforced GM_* key-value storage operations for [BridgeUserscriptDelegate].
 */
internal object BridgeUserscriptStorageHandler {

    private const val PREF_GM = "uh_gm"

    fun handleSetValue(ctx: Context, json: JSONObject): GeckoResult<Any> {
        val script = json.optString("script")
        val key = json.optString("key")
        val value = json.optString("value")
        if (script.isNotBlank() && key.isNotBlank()) {
            val valueBytes = value.toByteArray(Charsets.UTF_8).size
            if (valueBytes <= UserscriptSecurityGuard.MAX_GM_VALUE_BYTES) {
                val prefs = ctx.getSharedPreferences(PREF_GM, Context.MODE_PRIVATE)
                val prefix = "$script::"
                val fullKey = "$prefix$key"
                val existingKeys = prefs.all.keys.count { it.startsWith(prefix) }
                if (prefs.contains(fullKey) || existingKeys < UserscriptSecurityGuard.MAX_GM_KEYS_PER_SCRIPT) {
                    prefs.edit().putString(fullKey, value).apply()
                } else {
                    UserscriptLogStore.record(script, UserscriptLogLevel.WARN, "GM_setValue key quota reached")
                }
            } else {
                UserscriptLogStore.record(script, UserscriptLogLevel.WARN, "GM_setValue value exceeds 2 MB limit")
            }
        }
        return GeckoResult.fromValue(true)
    }

    fun handleDeleteValue(ctx: Context, json: JSONObject): GeckoResult<Any> {
        val script = json.optString("script")
        val key = json.optString("key")
        if (script.isNotBlank() && key.isNotBlank()) {
            ctx.getSharedPreferences(PREF_GM, Context.MODE_PRIVATE)
                .edit().remove("$script::$key").apply()
        }
        return GeckoResult.fromValue(true)
    }

    fun handleSetValues(ctx: Context, json: JSONObject): GeckoResult<Any> {
        val script = json.optString("script")
        val values = json.optJSONObject("values")
        if (script.isNotBlank() && values != null) {
            val prefs = ctx.getSharedPreferences(PREF_GM, Context.MODE_PRIVATE)
            val prefix = "$script::"
            var existingKeys = prefs.all.keys.count { it.startsWith(prefix) }
            val editor = prefs.edit()
            val keys = values.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                if (key.isBlank()) continue
                val value = values.optString(key, "null")
                val valueBytes = value.toByteArray(Charsets.UTF_8).size
                if (valueBytes > UserscriptSecurityGuard.MAX_GM_VALUE_BYTES) {
                    UserscriptLogStore.record(
                        script,
                        UserscriptLogLevel.WARN,
                        "GM_setValues value for '$key' exceeds 2 MB limit",
                    )
                    continue
                }
                val fullKey = "$prefix$key"
                if (prefs.contains(fullKey) || existingKeys < UserscriptSecurityGuard.MAX_GM_KEYS_PER_SCRIPT) {
                    if (!prefs.contains(fullKey)) existingKeys++
                    editor.putString(fullKey, value)
                } else {
                    UserscriptLogStore.record(script, UserscriptLogLevel.WARN, "GM_setValues key quota reached")
                    break
                }
            }
            editor.apply()
        }
        return GeckoResult.fromValue(true)
    }

    fun handleDeleteValues(ctx: Context, json: JSONObject): GeckoResult<Any> {
        val script = json.optString("script")
        val keysArr = json.optJSONArray("keys")
        if (script.isNotBlank() && keysArr != null && keysArr.length() > 0) {
            val editor = ctx.getSharedPreferences(PREF_GM, Context.MODE_PRIVATE).edit()
            for (i in 0 until keysArr.length()) {
                val key = keysArr.optString(i)
                if (key.isNotBlank()) editor.remove("$script::$key")
            }
            editor.apply()
        }
        return GeckoResult.fromValue(true)
    }
}

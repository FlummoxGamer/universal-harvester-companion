package app.harvester.companion.browser.tabs

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

internal object TabGroupPersistence {

    private const val PREFS_NAME = "uh_tab_groups"
    private const val KEY_GROUPS = "groups_json"
    private const val KEY_NORMAL_ORDER = "normal_tab_order_json"
    private const val KEY_NORMAL_TRAY_KEYS = "normal_tray_keys_json"

    fun readGroups(ctx: Context, defaultColor: Long): List<TabGroup> {
        val raw = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_GROUPS, null) ?: return emptyList()
        try {
            val arr = JSONArray(raw)
            val list = mutableListOf<TabGroup>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("id")
                val name = obj.optString("name").ifBlank { "Group" }
                val color = obj.optLong("colorArgb", defaultColor)
                val collapsed = obj.optBoolean("isCollapsed", false)
                val createdAt = obj.optLong("createdAt", System.currentTimeMillis())
                val idsJson = obj.optJSONArray("tabIds")
                val tabIds = mutableListOf<String>()
                if (idsJson != null) {
                    for (j in 0 until idsJson.length()) {
                        val tid = idsJson.optString(j)
                        if (tid.isNotBlank()) tabIds.add(tid)
                    }
                }
                if (id.isNotBlank() && tabIds.isNotEmpty()) {
                    list.add(
                        TabGroup(
                            id = id,
                            name = name,
                            colorArgb = color,
                            isPrivate = false,
                            isCollapsed = collapsed,
                            tabIds = tabIds,
                            createdAt = createdAt
                        )
                    )
                }
            }
            return list
        } catch (_: Exception) {
            return emptyList()
        }
    }

    fun readNormalOrder(ctx: Context): List<String> = readStringList(ctx, KEY_NORMAL_ORDER)

    fun readNormalTrayKeys(ctx: Context): List<String> = readStringList(ctx, KEY_NORMAL_TRAY_KEYS)

    fun writeGroups(ctx: Context, groups: List<TabGroup>) {
        val arr = JSONArray()
        for (g in groups) {
            val obj = JSONObject().apply {
                put("id", g.id)
                put("name", g.name)
                put("colorArgb", g.colorArgb)
                put("isCollapsed", g.isCollapsed)
                put("createdAt", g.createdAt)
                put("tabIds", JSONArray(g.tabIds))
            }
            arr.put(obj)
        }
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_GROUPS, arr.toString())
            .apply()
    }

    fun writeNormalOrder(ctx: Context, order: List<String>) {
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_NORMAL_ORDER, JSONArray(order).toString())
            .apply()
    }

    fun writeNormalTrayKeys(ctx: Context, keys: List<String>) {
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_NORMAL_TRAY_KEYS, JSONArray(keys).toString())
            .apply()
    }

    private fun readStringList(ctx: Context, key: String): List<String> {
        val raw = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(key, null) ?: return emptyList()
        try {
            val arr = JSONArray(raw)
            val list = mutableListOf<String>()
            for (i in 0 until arr.length()) {
                val id = arr.optString(i)
                if (id.isNotBlank()) list.add(id)
            }
            return list
        } catch (_: Exception) {
            return emptyList()
        }
    }
}

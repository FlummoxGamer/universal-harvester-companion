package app.harvester.companion

import android.content.Context
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

// --- Section: Shortcut ---

data class Shortcut(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val url: String,
    val iconUrl: String
)

// --- Section: ShortcutStore ---

object ShortcutStore {

    private const val NAME = "uh_shortcuts"
    private const val KEY = "items"

    fun list(ctx: Context): MutableList<Shortcut> {
        val raw = ctx.getSharedPreferences(NAME, Context.MODE_PRIVATE)
            .getString(KEY, null)
        if (raw.isNullOrBlank()) return defaultList()
        
        val parsed = try {
            val arr = JSONArray(raw)
            val out = mutableListOf<Shortcut>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                out.add(Shortcut(o.optString("id", java.util.UUID.randomUUID().toString()), o.optString("name"), o.optString("url"), o.optString("iconUrl")))
            }
            out
        } catch (_: Exception) { mutableListOf() }

        if (parsed.size == 1 && parsed[0].name == "DuckDuckGo") {
            val defaults = defaultList()
            save(ctx, defaults)
            return defaults
        }

        var migrated = false
        val finalList = parsed.map { s ->
            if (!s.iconUrl.contains("google.com/s2/favicons")) {
                migrated = true
                s.copy(iconUrl = iconUrlFor(s.url))
            } else s
        }.toMutableList()

        if (migrated) save(ctx, finalList)
        return finalList
    }

    fun clear(ctx: Context) {
        ctx.getSharedPreferences(NAME, Context.MODE_PRIVATE).edit().clear().apply()
        app.harvester.companion.home.ShortcutIconCache.clearAll(ctx)
    }

    fun save(ctx: Context, list: List<Shortcut>) {
        val arr = JSONArray()
        for (s in list) {
            val o = JSONObject()
            o.put("id", s.id)
            o.put("name", s.name)
            o.put("url", s.url)
            o.put("iconUrl", s.iconUrl)
            arr.put(o)
        }
        ctx.getSharedPreferences(NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY, arr.toString()).apply()
    }
    
    fun shortNameFor(targetUrl: String, pageTitle: String = ""): String =
        if (pageTitle.isNotBlank()) {
            app.harvester.companion.browser.webapp.SiteNameResolver.resolve(
                url = targetUrl,
                pageTitle = pageTitle,
            )
        } else {
            app.harvester.companion.browser.webapp.SiteNameResolver.fromUrl(targetUrl)
        }

    fun add(ctx: Context, s: Shortcut) {
        val current = list(ctx)
        current.add(s)
        save(ctx, current)
    }

    fun remove(ctx: Context, url: String) {
        val current = list(ctx)
        current.removeAll { it.url == url }
        save(ctx, current)
        app.harvester.companion.home.ShortcutIconCache.invalidate(ctx, url)
    }

    fun iconUrlFor(targetUrl: String): String {
        val host = try {
            java.net.URI(targetUrl).host
        } catch (_: Exception) { null }
        if (host.isNullOrBlank()) return ""
        val clean = host.removePrefix("www.")
        return "https://www.google.com/s2/favicons?domain=$clean&sz=128"
    }

    private fun defaultList(): MutableList<Shortcut> = mutableListOf(
        Shortcut(name = "Duck AI", url = "https://duck.ai", iconUrl = iconUrlFor("https://duck.ai")),
        Shortcut(name = "YouTube", url = "https://m.youtube.com", iconUrl = iconUrlFor("https://m.youtube.com")),
        Shortcut(name = "Calmly", url = "https://www.calmlywriter.com/online/", iconUrl = iconUrlFor("https://www.calmlywriter.com")),
        Shortcut(name = "Cobalt", url = "https://cobalt.tools", iconUrl = iconUrlFor("https://cobalt.tools"))
   )
}

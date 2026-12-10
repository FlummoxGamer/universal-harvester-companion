package app.harvester.companion.privacy

import android.content.Context
import android.content.SharedPreferences
import java.io.BufferedReader
import java.io.File
import java.io.StringReader
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

// --- Section: UhShieldStorage ---

/**
 * Disk cache and SharedPreferences persistence helpers for UH Shield filter lists and overrides.
 */
internal object UhShieldStorage {

    const val PREFS_NAME = "uh_shield_v2"
    const val KEY_PAUSED_HOSTS = "paused_hosts"
    const val KEY_JS_ALLOW_HOSTS = "js_allow_hosts"
    const val KEY_HTTP_EXCEPTION_HOSTS = "http_exception_hosts"
    const val KEY_MUTED_REDIRECT_HOSTS = "muted_redirect_hosts"
    const val KEY_ENABLED_LISTS = "enabled_list_ids"
    const val KEY_CUSTOM_LISTS_JSON = "custom_lists_json"
    const val KEY_CUSTOM_RULES = "custom_user_rules"
    const val KEY_STATS_ADS = "stats_ads_blocked"
    const val KEY_STATS_TRACKERS = "stats_trackers_blocked"
    const val KEY_STATS_SAVED_MS = "stats_time_saved_ms"
    const val KEY_LAST_SYNC_MS = "last_sync_ms"
    const val KEY_LIST_META_JSON = "list_meta_json"
    const val KEY_CATALOG_VERSION = "list_catalog_version"
    const val CURRENT_CATALOG_VERSION = 6

    fun prefs(ctx: Context): SharedPreferences =
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun listCacheFile(ctx: Context, listId: String): File {
        val safe = listId.replace(Regex("[^a-zA-Z0-9_.-]"), "_")
        return File(File(ctx.filesDir, "uh_shield_lists"), "$safe.txt")
    }

    fun getEnabledListIds(ctx: Context): Set<String> {
        val p = prefs(ctx)
        val saved = p.getStringSet(KEY_ENABLED_LISTS, null)
        val savedVersion = p.getInt(KEY_CATALOG_VERSION, 1)
        if (saved != null) {
            if (savedVersion < CURRENT_CATALOG_VERSION) {
                val migrated = saved.toMutableSet()
                if (migrated.isNotEmpty()) {
                    if (savedVersion < 2) {
                        migrated.addAll(UhShieldCatalog.CATALOG_V2_NEW_DEFAULTS)
                    }
                    if (savedVersion < 3) {
                        migrated.addAll(UhShieldCatalog.CATALOG_V3_NEW_DEFAULTS)
                    }
                    if (savedVersion < 4) {
                        migrated.addAll(UhShieldCatalog.CATALOG_V4_NEW_DEFAULTS)
                        migrated.removeAll(UhShieldCatalog.CATALOG_V4_RETIRED_CORE_DEFAULTS)
                    }
                    if (savedVersion < 5) {
                        migrated.addAll(UhShieldCatalog.CATALOG_V5_NEW_DEFAULTS)
                        migrated.removeAll(UhShieldCatalog.CATALOG_V5_RETIRED_IDS)
                    }
                    if (savedVersion < 6) {
                        migrated.addAll(UhShieldCatalog.CATALOG_V6_NEW_DEFAULTS)
                        migrated.removeAll(UhShieldCatalog.CATALOG_V6_RETIRED_IDS)
                    }
                }
                p.edit()
                    .putStringSet(KEY_ENABLED_LISTS, migrated)
                    .putInt(KEY_CATALOG_VERSION, CURRENT_CATALOG_VERSION)
                    .apply()
                return migrated
            }
            return saved.toSet()
        }
        val defaults = UhShieldCatalog.BUILT_IN_LISTS.filter { it.defaultEnabled }.map { it.id }.toSet()
        p.edit()
            .putStringSet(KEY_ENABLED_LISTS, defaults)
            .putInt(KEY_CATALOG_VERSION, CURRENT_CATALOG_VERSION)
            .apply()
        return defaults
    }

    fun loadCustomListDefs(ctx: Context): List<FilterListDef> {
        val raw = prefs(ctx).getString(KEY_CUSTOM_LISTS_JSON, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val obj = arr.optJSONObject(i) ?: return@mapNotNull null
                val id = obj.optString("id")
                val name = obj.optString("name")
                val url = obj.optString("url")
                if (id.isBlank() || url.isBlank()) null
                else FilterListDef(id, name.ifBlank { url }, url, url, FilterPackTier.CUSTOM, true, false)
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun saveCustomListDefs(ctx: Context, defs: List<FilterListDef>) {
        val arr = JSONArray()
        defs.forEach { d ->
            arr.put(JSONObject().apply {
                put("id", d.id)
                put("name", d.name)
                put("url", d.url)
            })
        }
        prefs(ctx).edit().putString(KEY_CUSTOM_LISTS_JSON, arr.toString()).apply()
    }

    fun saveListMeta(ctx: Context, listId: String, ruleCount: Int, updatedMs: Long, error: String?) {
        val p = prefs(ctx)
        val root = try {
            JSONObject(p.getString(KEY_LIST_META_JSON, "{}") ?: "{}")
        } catch (_: Exception) {
            JSONObject()
        }
        root.put(listId, JSONObject().apply {
            put("count", ruleCount)
            put("updated", updatedMs)
            if (error != null) put("error", error)
        })
        p.edit().putString(KEY_LIST_META_JSON, root.toString()).apply()
    }

    fun saveListMetaErrorPreservingCount(ctx: Context, listId: String, error: String) {
        val p = prefs(ctx)
        val root = try {
            JSONObject(p.getString(KEY_LIST_META_JSON, "{}") ?: "{}")
        } catch (_: Exception) {
            JSONObject()
        }
        val prev = root.optJSONObject(listId)
        val prevCount = prev?.optInt("count", 0) ?: 0
        val prevUpdated = prev?.optLong("updated", 0L) ?: 0L
        root.put(listId, JSONObject().apply {
            put("count", prevCount)
            put("updated", prevUpdated)
            put("error", error)
        })
        p.edit().putString(KEY_LIST_META_JSON, root.toString()).apply()
    }

    fun loadListStatuses(ctx: Context): List<FilterListStatus> {
        val enabledIds = getEnabledListIds(ctx)
        val meta = try {
            JSONObject(prefs(ctx).getString(KEY_LIST_META_JSON, "{}") ?: "{}")
        } catch (_: Exception) {
            JSONObject()
        }
        val allDefs = UhShieldCatalog.BUILT_IN_LISTS + loadCustomListDefs(ctx)
        return allDefs.map { def ->
            val obj = meta.optJSONObject(def.id)
            FilterListStatus(
                def = def,
                enabled = def.id in enabledIds,
                ruleCount = obj?.optInt("count", 0) ?: 0,
                lastUpdatedMs = obj?.optLong("updated", 0L) ?: 0L,
                lastError = obj?.optString("error")?.ifBlank { null },
            )
        }
    }

    fun countEffectiveRules(text: String): Int {
        var count = 0
        BufferedReader(StringReader(text)).useLines { lines ->
            for (raw in lines) {
                val l = raw.trim()
                if (l.isNotEmpty() && !l.startsWith("!") && !l.startsWith("[") &&
                    !(l.startsWith("#") && !l.startsWith("##") && !l.startsWith("#@#") && !l.startsWith("#?#"))
                ) {
                    count++
                }
            }
        }
        return count
    }
}

// --- Section: UhShieldSiteRules ---

/**
 * Manages per-site shield overrides: smart JavaScript allowlists, HTTPS-Only
 * HTTP fallback exceptions, and blocked ad-redirect / popunder allow-once controls.
 */
internal class UhShieldSiteRules(
    private val onRulesChanged: () -> Unit,
    private val onLightweightConfigChanged: () -> Unit,
) {
    private val jsBlockedByHost = ConcurrentHashMap<String, JsBlockedPageState>()
    private val _jsBlockedTick = MutableStateFlow(0L)
    val jsBlockedTick: StateFlow<Long> = _jsBlockedTick.asStateFlow()

    val jsAllowOnceHosts: MutableSet<String> = Collections.newSetFromMap(ConcurrentHashMap())
    private val _jsAllowAlwaysHosts = MutableStateFlow<Set<String>>(emptySet())
    val jsAllowAlwaysHosts: StateFlow<Set<String>> = _jsAllowAlwaysHosts.asStateFlow()

    private val _httpExceptionHosts = MutableStateFlow<Set<String>>(emptySet())
    val httpExceptionHosts: StateFlow<Set<String>> = _httpExceptionHosts.asStateFlow()

    val redirectAllowOnceHosts: MutableSet<String> = Collections.newSetFromMap(ConcurrentHashMap())
    private val _mutedRedirectHosts = MutableStateFlow<Set<String>>(emptySet())
    val mutedRedirectHosts: StateFlow<Set<String>> = _mutedRedirectHosts.asStateFlow()

    private val _blockedRedirectEvent = MutableStateFlow<BlockedRedirectEvent?>(null)
    val blockedRedirectEvent: StateFlow<BlockedRedirectEvent?> = _blockedRedirectEvent.asStateFlow()

    fun seedFromPrefs(
        jsAlways: Set<String>,
        httpExceptions: Set<String>,
        mutedRedirectHosts: Set<String> = emptySet(),
    ) {
        _jsAllowAlwaysHosts.value = jsAlways
        _httpExceptionHosts.value = httpExceptions
        _mutedRedirectHosts.value = mutedRedirectHosts
    }

    fun clearTransientForHost(host: String) {
        if (host.isNotBlank() && jsBlockedByHost.remove(host) != null) {
            _jsBlockedTick.value = System.nanoTime()
        }
    }

    fun reportJsBlocked(pageHost: String, totalBlocked: Int, blockedDomains: Map<String, Int>) {
        val host = UhShieldUrlCleaner.normalizeHost(pageHost)
        if (host.isBlank()) return
        if (totalBlocked <= 0) {
            jsBlockedByHost.remove(host)
        } else {
            jsBlockedByHost[host] = JsBlockedPageState(
                host = host,
                totalBlocked = totalBlocked,
                blockedDomains = blockedDomains,
                updatedAtMs = System.currentTimeMillis(),
            )
        }
        _jsBlockedTick.value = System.nanoTime()
    }

    fun clearJsBlockedForHost(urlOrHost: String) {
        clearTransientForHost(UhShieldUrlCleaner.normalizeHost(urlOrHost))
    }

    fun getJsBlockedState(urlOrHost: String): JsBlockedPageState? {
        val host = UhShieldUrlCleaner.normalizeHost(urlOrHost)
        if (host.isBlank()) return null
        val st = jsBlockedByHost[host] ?: return null
        return if (st.totalBlocked > 0) st else null
    }

    fun allowJsOnce(urlOrHost: String) {
        val host = UhShieldUrlCleaner.normalizeHost(urlOrHost)
        if (host.isBlank()) return
        jsAllowOnceHosts.add(host)
        jsBlockedByHost.remove(host)
        _jsBlockedTick.value = System.nanoTime()
        onRulesChanged()
    }

    fun allowJsAlways(ctx: Context, urlOrHost: String) {
        val host = UhShieldUrlCleaner.normalizeHost(urlOrHost)
        if (host.isBlank()) return
        val next = _jsAllowAlwaysHosts.value + host
        UhShieldStorage.prefs(ctx).edit().putStringSet(UhShieldStorage.KEY_JS_ALLOW_HOSTS, next).apply()
        _jsAllowAlwaysHosts.value = next
        jsBlockedByHost.remove(host)
        _jsBlockedTick.value = System.nanoTime()
        onRulesChanged()
    }

    fun revokeJsAlways(ctx: Context, host: String) {
        val clean = UhShieldUrlCleaner.normalizeHost(host)
        jsAllowOnceHosts.remove(clean)
        val next = _jsAllowAlwaysHosts.value - clean
        UhShieldStorage.prefs(ctx).edit().putStringSet(UhShieldStorage.KEY_JS_ALLOW_HOSTS, next).apply()
        _jsAllowAlwaysHosts.value = next
        _jsBlockedTick.value = System.nanoTime()
        onRulesChanged()
    }

    fun isJsAllowedForHost(urlOrHost: String): Boolean {
        val host = UhShieldUrlCleaner.normalizeHost(urlOrHost)
        if (host.isBlank()) return false
        return host in jsAllowOnceHosts || host in _jsAllowAlwaysHosts.value
    }

    fun isHttpException(urlOrHost: String): Boolean {
        val host = UhShieldUrlCleaner.normalizeHost(urlOrHost)
        if (host.isBlank()) return false
        return host in _httpExceptionHosts.value
    }

    fun addHttpException(ctx: Context, urlOrHost: String) {
        val host = UhShieldUrlCleaner.normalizeHost(urlOrHost)
        if (host.isBlank()) return
        val next = _httpExceptionHosts.value + host
        UhShieldStorage.prefs(ctx).edit().putStringSet(UhShieldStorage.KEY_HTTP_EXCEPTION_HOSTS, next).apply()
        _httpExceptionHosts.value = next
    }

    fun removeHttpException(ctx: Context, host: String) {
        val clean = UhShieldUrlCleaner.normalizeHost(host)
        val next = _httpExceptionHosts.value - clean
        UhShieldStorage.prefs(ctx).edit().putStringSet(UhShieldStorage.KEY_HTTP_EXCEPTION_HOSTS, next).apply()
        _httpExceptionHosts.value = next
    }

    fun isRedirectToastMuted(urlOrHost: String): Boolean {
        val host = UhShieldUrlCleaner.normalizeHost(urlOrHost)
        return host.isNotBlank() && host in _mutedRedirectHosts.value
    }

    fun muteRedirectToastForHost(ctx: Context, urlOrHost: String) {
        val host = UhShieldUrlCleaner.normalizeHost(urlOrHost)
        if (host.isBlank()) return
        val next = _mutedRedirectHosts.value + host
        UhShieldStorage.prefs(ctx).edit().putStringSet(UhShieldStorage.KEY_MUTED_REDIRECT_HOSTS, next).apply()
        _mutedRedirectHosts.value = next
        _blockedRedirectEvent.value = null
    }

    fun unmuteRedirectToastForHost(ctx: Context, host: String) {
        val clean = UhShieldUrlCleaner.normalizeHost(host)
        val next = _mutedRedirectHosts.value - clean
        UhShieldStorage.prefs(ctx).edit().putStringSet(UhShieldStorage.KEY_MUTED_REDIRECT_HOSTS, next).apply()
        _mutedRedirectHosts.value = next
    }

    fun reportBlockedRedirect(sourceHost: String, targetUrl: String, isPopupTab: Boolean = false) {
        val cleanSource = UhShieldUrlCleaner.normalizeHost(sourceHost)
        if (cleanSource.isNotBlank() && cleanSource in _mutedRedirectHosts.value) return
        val cleanTarget = UhShieldUrlCleaner.normalizeHost(targetUrl)
        if (cleanTarget.isBlank() && targetUrl.isBlank()) return
        val prev = _blockedRedirectEvent.value
        val nextCount = if (prev != null && prev.sourceHost == cleanSource) prev.blockedCount + 1 else 1
        _blockedRedirectEvent.value = BlockedRedirectEvent(
            id = System.nanoTime(),
            sourceHost = cleanSource,
            targetUrl = targetUrl,
            targetHost = cleanTarget.ifBlank { targetUrl.take(40) },
            isPopupTab = isPopupTab,
            blockedCount = nextCount,
        )
    }

    fun dismissBlockedRedirect(eventId: Long? = null) {
        if (eventId == null || _blockedRedirectEvent.value?.id == eventId) {
            _blockedRedirectEvent.value = null
        }
    }

    fun allowRedirectOnce(urlOrHost: String) {
        val host = UhShieldUrlCleaner.normalizeHost(urlOrHost)
        if (host.isBlank()) return
        redirectAllowOnceHosts.add(host)
        _blockedRedirectEvent.value = null
        onLightweightConfigChanged()
    }
}

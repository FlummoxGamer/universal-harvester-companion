package app.harvester.companion.home

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.harvester.companion.Shortcut
import app.harvester.companion.ShortcutStore
import app.harvester.companion.UHApp
import app.harvester.companion.WallpaperStore
import app.harvester.companion.browser.reader.ReaderProgressStore
import app.harvester.companion.browser.tabs.TabHistoryStore
import app.harvester.companion.browser.webapp.SiteNameResolver
import app.harvester.companion.privacy.UhShieldEngine
import app.harvester.companion.utils.SearchHistoryUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import mozilla.components.concept.storage.VisitType
import org.json.JSONObject

// --- Section: HomeViewModel ---

class HomeViewModel(application: Application) : AndroidViewModel(application) {
    private val context = application.applicationContext

    private val _shortcuts = MutableStateFlow(ShortcutStore.list(context))
    val shortcuts: StateFlow<List<Shortcut>> = _shortcuts

    private val _wallpaperState = MutableStateFlow(WallpaperStore.wallpaperFlow(context).value)
    val wallpaperState: StateFlow<WallpaperStore.WallpaperState> = _wallpaperState

    private val _recentVisits = MutableStateFlow<List<RecentVisitItem>>(emptyList())
    val recentVisits: StateFlow<List<RecentVisitItem>> = _recentVisits

    init {
        viewModelScope.launch {
            WallpaperStore.wallpaperFlow(context).collect { wp ->
                _wallpaperState.value = wp
            }
        }
        val uhApp = getApplication<Application>() as? UHApp
        if (uhApp != null) {
            viewModelScope.launch {
                uhApp.coreReadyFlow.collect { ready ->
                    if (ready) {
                        refreshRecentVisits()
                    }
                }
            }
        }
    }

    fun refresh() {
        _shortcuts.value = ShortcutStore.list(context)
        _wallpaperState.value = WallpaperStore.wallpaperFlow(context).value
        refreshRecentVisits()
    }

    private fun refreshRecentVisits() {
        val uhApp = getApplication<Application>() as? UHApp ?: return
        if (!uhApp.isCoreInitialized()) return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val items = ContinueBrowsingRepository.loadItems(context, uhApp)
                _recentVisits.value = items
            } catch (_: Exception) {
                // Keep previous snapshot on transient storage read errors
            }
        }
    }

    fun dismissContinueItem(item: RecentVisitItem) {
        val domainKey = item.domainKey.ifBlank { ContinueBrowsingRepository.registrableDomainKey(item.url) }
        if (domainKey.isNotEmpty()) {
            ContinueBrowsingDismissStore.dismiss(context, domainKey)
            _recentVisits.value = _recentVisits.value.filterNot {
                val key = it.domainKey.ifBlank { ContinueBrowsingRepository.registrableDomainKey(it.url) }
                key == domainKey
            }
        } else {
            _recentVisits.value = _recentVisits.value.filterNot { it.url == item.url }
        }
        refreshRecentVisits()
    }

    fun pinContinueItemToShortcuts(item: RecentVisitItem): Boolean {
        val targetDomain = item.domainKey.ifBlank { ContinueBrowsingRepository.registrableDomainKey(item.url) }
        val existing = ShortcutStore.list(context)
        val alreadyPinned = existing.any { sc ->
            sc.url.equals(item.url, ignoreCase = true) ||
                (targetDomain.isNotEmpty() && ContinueBrowsingRepository.registrableDomainKey(sc.url) == targetDomain)
        }
        if (alreadyPinned) return false
        val label = item.siteName.ifBlank { ShortcutStore.shortNameFor(item.url, item.title) }
        ShortcutStore.add(
            context,
            Shortcut(
                name = label,
                url = item.url,
                iconUrl = ShortcutStore.iconUrlFor(item.url),
            ),
        )
        _shortcuts.value = ShortcutStore.list(context)
        return true
    }

    fun moveShortcut(from: Int, to: Int) {
        val list = _shortcuts.value.toMutableList()
        if (from in list.indices && to in list.indices) {
            if (from < to) {
                for (i in from until to) {
                    java.util.Collections.swap(list, i, i + 1)
                }
            } else {
                for (i in from downTo to + 1) {
                    java.util.Collections.swap(list, i, i - 1)
                }
            }
            _shortcuts.value = list
            ShortcutStore.save(context, list)
        }
    }

    fun addShortcut(shortcut: Shortcut) {
        ShortcutStore.add(context, shortcut)
        refresh()
    }

    fun removeShortcut(shortcut: Shortcut) {
        ShortcutStore.remove(context, shortcut.url)
        refresh()
    }

    fun updateShortcut(old: Shortcut, new: Shortcut) {
        ShortcutStore.remove(context, old.url)
        ShortcutStore.add(context, new)
        refresh()
    }
}

// --- Section: ContinueBrowsingDismissStore ---

private object ContinueBrowsingDismissStore {
    private const val PREF_NAME = "uh_continue_browsing_dismiss"
    private const val KEY_MAP = "dismissed_domains_ms"
    private const val RETENTION_MS = 30L * 24L * 60L * 60L * 1000L

    fun loadDismissedMap(context: Context, nowMs: Long): Map<String, Long> {
        val raw = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getString(KEY_MAP, null) ?: return emptyMap()
        return try {
            val obj = JSONObject(raw)
            val result = LinkedHashMap<String, Long>()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val ts = obj.optLong(k, 0L)
                if (ts > 0L && (nowMs - ts) <= RETENTION_MS) {
                    result[k] = ts
                }
            }
            result
        } catch (_: Exception) {
            emptyMap()
        }
    }

    fun dismiss(context: Context, domainKey: String) {
        val nowMs = System.currentTimeMillis()
        val current = loadDismissedMap(context, nowMs).toMutableMap()
        current[domainKey] = nowMs
        val obj = JSONObject()
        for ((k, v) in current) {
            obj.put(k, v)
        }
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_MAP, obj.toString())
            .apply()
    }
}

// --- Section: ContinueBrowsingRepository ---

/**
 * Aggregates domain-collapsed "Continue Browsing" candidates in priority order:
 * 1) Active non-private tabs with meaningful non-search pages (at most 1 card per registrable domain)
 * 2) In-progress article reads (via [ReaderProgressStore])
 * 3) Meaningful recent browsing history (excluding redirects, SERPs, auth/checkout portals, and dismissed domains)
 */
internal object ContinueBrowsingRepository {

    private val EXCLUDED_VISIT_TYPES = listOf(
        VisitType.REDIRECT_PERMANENT,
        VisitType.REDIRECT_TEMPORARY,
        VisitType.DOWNLOAD,
        VisitType.EMBED,
        VisitType.FRAMED_LINK,
    )

    private val AUTH_AND_BOUNCE_PATH_MARKERS = listOf(
        "/oauth", "/signin", "/sign-in", "/login", "/log-in", "/sso", "/auth/",
        "/authorize", "/callback", "/logout", "/signout", "/challenge", "/captcha",
        "/consent", "/verify", "/checkpoint", "/redirect",
    )

    private val MULTI_PART_SUFFIXES = setOf(
        "co.uk", "org.uk", "gov.uk", "ac.uk", "me.uk",
        "com.au", "net.au", "org.au", "edu.au",
        "co.jp", "ne.jp", "or.jp",
        "co.in", "net.in", "org.in", "gov.in", "ac.in",
        "com.br", "org.br", "net.br",
        "com.cn", "com.hk", "com.tw", "com.sg", "com.my",
        "co.kr", "co.nz", "co.za", "co.id",
        "com.mx", "com.ar", "com.co", "com.tr", "com.ua", "com.pk",
    )

    suspend fun loadItems(context: Context, uhApp: UHApp): List<RecentVisitItem> {
        if (!uhApp.isCoreInitialized()) return emptyList()

        val components = uhApp.components
        val browserState = components.store.state
        val lastAccessed = TabHistoryStore.lastAccessedFlow.value
        val now = System.currentTimeMillis()
        val dismissedDomains = ContinueBrowsingDismissStore.loadDismissedMap(context, now)

        val seenDomains = LinkedHashSet<String>()
        val openTabCandidates = ArrayList<Pair<Long, RecentVisitItem>>(6)
        val historyCandidates = ArrayList<Pair<Long, RecentVisitItem>>(10)

        // 1) Active non-private tabs (prioritized first, collapsed to 1 card per registrable domain)
        val openTabs = browserState.tabs
            .asSequence()
            .filter { !it.content.private }
            .sortedByDescending { tab ->
                lastAccessed[tab.id] ?: if (tab.id == browserState.selectedTabId) now else 0L
            }
            .toList()

        for ((idx, tab) in openTabs.withIndex()) {
            val rawUrl = tab.content.url.trim()
            val cleanTitle = tab.content.title.trim()
            if (!isMeaningfulWebUrl(context, rawUrl, cleanTitle, requireCleanTitle = false)) continue
            val domainKey = registrableDomainKey(rawUrl)
            if (domainKey.isEmpty()) continue

            val baseTime = lastAccessed[tab.id] ?: (now - idx * 1_000L)
            val dismissedAt = dismissedDomains[domainKey]
            if (dismissedAt != null && baseTime <= dismissedAt) continue
            if (!seenDomains.add(domainKey)) continue

            val siteName = SiteNameResolver.resolve(url = rawUrl, pageTitle = cleanTitle)
            val progress = ReaderProgressStore.get(context, rawUrl)
            val ratio = progress?.scrollRatio?.takeIf { it in 0.03f..0.96f } ?: 0f
            val priorityScore = baseTime + (if (ratio > 0f) 4_000L else 0L)

            openTabCandidates.add(
                priorityScore to RecentVisitItem(
                    url = rawUrl,
                    title = cleanTitle.ifBlank { siteName },
                    siteName = siteName,
                    domainKey = domainKey,
                    visitedAtMs = baseTime,
                    openTabId = tab.id,
                    readProgress = ratio,
                    isInProgressArticle = ratio > 0f,
                )
            )
            if (openTabCandidates.size >= 5) break
        }

        // 2) Meaningful recent browsing history (domain-collapsed, redirects excluded)
        try {
            val since = (now - 14L * 24L * 60L * 60L * 1000L).coerceAtLeast(0L)
            val visits = components.placesHistoryStorage.getDetailedVisits(
                start = since,
                end = now,
                excludeTypes = EXCLUDED_VISIT_TYPES,
            )
            for (visit in visits.sortedByDescending { it.visitTime }) {
                val rawUrl = visit.url.trim()
                val rawTitle = visit.title?.trim().orEmpty()
                if (!isMeaningfulWebUrl(context, rawUrl, rawTitle, requireCleanTitle = true)) continue

                val domainKey = registrableDomainKey(rawUrl)
                if (domainKey.isEmpty()) continue
                val dismissedAt = dismissedDomains[domainKey]
                if (dismissedAt != null && visit.visitTime <= dismissedAt) continue
                if (!seenDomains.add(domainKey)) continue

                val siteName = SiteNameResolver.resolve(url = rawUrl, pageTitle = rawTitle)
                val progress = ReaderProgressStore.get(context, rawUrl)
                val ratio = progress?.scrollRatio?.takeIf { it in 0.03f..0.96f } ?: 0f
                val priorityScore = visit.visitTime + (if (ratio > 0f) 3_600_000L else 0L)

                historyCandidates.add(
                    priorityScore to RecentVisitItem(
                        url = rawUrl,
                        title = rawTitle.ifBlank { siteName },
                        siteName = siteName,
                        domainKey = domainKey,
                        visitedAtMs = visit.visitTime,
                        openTabId = null,
                        readProgress = ratio,
                        isInProgressArticle = ratio > 0f,
                    )
                )
                if (openTabCandidates.size + historyCandidates.size >= 10) break
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            // Preserve active-tab items if history storage read throws transiently
        }

        val prioritizedOpen = openTabCandidates.sortedByDescending { it.first }.map { it.second }
        val prioritizedHistory = historyCandidates.sortedByDescending { it.first }.map { it.second }
        return (prioritizedOpen + prioritizedHistory).take(8)
    }

    internal fun registrableDomainKey(rawUrl: String): String {
        val cleaned = runCatching { UhShieldEngine.cleanTrackingUrl(rawUrl) }.getOrDefault(rawUrl)
        val parsed = runCatching { Uri.parse(cleaned) }.getOrNull() ?: return ""
        val rawHost = parsed.host?.lowercase()?.trimEnd('.')?.trim().orEmpty()
        if (rawHost.isEmpty()) return ""
        if (rawHost == "localhost" || rawHost.all { it.isDigit() || it == '.' } || rawHost.contains(':')) {
            return rawHost
        }
        val stripped = rawHost
            .removePrefix("www.")
            .removePrefix("m.")
            .removePrefix("mobile.")
        val parts = stripped.split('.').filter { it.isNotEmpty() }
        if (parts.size <= 2) return stripped
        val lastTwo = "${parts[parts.size - 2]}.${parts[parts.size - 1]}"
        return if (lastTwo in MULTI_PART_SUFFIXES && parts.size >= 3) {
            "${parts[parts.size - 3]}.$lastTwo"
        } else {
            lastTwo
        }
    }

    private fun isMeaningfulWebUrl(
        context: Context,
        url: String,
        title: String?,
        requireCleanTitle: Boolean,
    ): Boolean {
        if (url.isBlank()) return false
        if (!url.startsWith("http://") && !url.startsWith("https://")) return false
        if (SearchHistoryUtils.isSearchUrl(context, url)) return false
        val trimmedTitle = title?.trim().orEmpty()
        if (trimmedTitle.isNotEmpty()) {
            if (SearchHistoryUtils.isSearchTitle(trimmedTitle)) return false
            if (SearchHistoryUtils.isBareEngineLabel(context, trimmedTitle)) return false
        } else if (requireCleanTitle) {
            return false
        }
        if (requireCleanTitle && (trimmedTitle.startsWith("http://") || trimmedTitle.startsWith("https://"))) {
            return false
        }
        val parsed = runCatching { Uri.parse(url) }.getOrNull() ?: return false
        val host = parsed.host?.lowercase().orEmpty()
        if (host.isEmpty()) return false
        if (host.startsWith("accounts.") || host.startsWith("auth.") || host.startsWith("login.") ||
            host.startsWith("sso.") || host.startsWith("id.") || host.startsWith("consent.")
        ) {
            return false
        }
        val path = parsed.path?.lowercase().orEmpty()
        if (AUTH_AND_BOUNCE_PATH_MARKERS.any { path.contains(it) }) return false
        return true
    }
}

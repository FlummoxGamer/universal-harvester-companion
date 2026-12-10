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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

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

// --- Section: ContinueBrowsingRepository ---

/**
 * Aggregates "Continue Browsing" candidates in priority order:
 * 1) Active non-private tabs with real non-search pages (switch-in-place, no duplicates)
 * 2) In-progress article reads (via [ReaderProgressStore])
 * 3) Meaningful recent browsing history (excluding search engine SERPs and transient auth portals)
 */
internal object ContinueBrowsingRepository {

    private val AUTH_PATH_MARKERS = listOf(
        "/oauth", "/signin", "/sign-in", "/login", "/log-in", "/sso", "/auth/", "/authorize", "/callback",
    )

    suspend fun loadItems(context: Context, uhApp: UHApp): List<RecentVisitItem> {
        if (!uhApp.isCoreInitialized()) return emptyList()

        val components = uhApp.components
        val browserState = components.store.state
        val lastAccessed = TabHistoryStore.lastAccessedFlow.value
        val now = System.currentTimeMillis()

        val seenKeys = LinkedHashSet<String>()
        val scoredCandidates = ArrayList<Pair<Long, RecentVisitItem>>(16)

        // 1) Active non-private tabs (most recently used first, excluding selected Home-blank tabs)
        val openTabs = browserState.tabs
            .asSequence()
            .filter { !it.content.private }
            .sortedByDescending { tab ->
                lastAccessed[tab.id] ?: if (tab.id == browserState.selectedTabId) now else 0L
            }
            .toList()

        for ((idx, tab) in openTabs.withIndex()) {
            val rawUrl = tab.content.url.trim()
            if (!isMeaningfulWebUrl(context, rawUrl, tab.content.title)) continue
            val dedupKey = canonicalDedupKey(rawUrl)
            if (dedupKey.isEmpty() || !seenKeys.add(dedupKey)) continue

            val cleanTitle = tab.content.title.trim()
            val siteName = SiteNameResolver.resolve(url = rawUrl, pageTitle = cleanTitle)
            val progress = ReaderProgressStore.get(context, rawUrl)
            val ratio = progress?.scrollRatio?.takeIf { it in 0.03f..0.96f } ?: 0f
            val baseTime = lastAccessed[tab.id] ?: (now - idx * 1_000L)
            val priorityScore = baseTime + (if (ratio > 0f) 4_000L else 0L)

            scoredCandidates.add(
                priorityScore to RecentVisitItem(
                    url = rawUrl,
                    title = cleanTitle.ifBlank { siteName },
                    siteName = siteName,
                    visitedAtMs = baseTime,
                    openTabId = tab.id,
                    readProgress = ratio,
                    isInProgressArticle = ratio > 0f,
                )
            )
            if (scoredCandidates.size >= 4) break
        }

        // 2) Recent meaningful browsing history (enriched with reading progress)
        try {
            val since = (now - 14L * 24L * 60L * 60L * 1000L).coerceAtLeast(0L)
            val visits = components.placesHistoryStorage.getDetailedVisits(since, now)
            for (visit in visits.sortedByDescending { it.visitTime }) {
                val rawUrl = visit.url.trim()
                val rawTitle = visit.title?.trim().orEmpty()
                if (!isMeaningfulWebUrl(context, rawUrl, rawTitle)) continue

                val dedupKey = canonicalDedupKey(rawUrl)
                if (dedupKey.isEmpty() || !seenKeys.add(dedupKey)) continue

                val siteName = SiteNameResolver.resolve(url = rawUrl, pageTitle = rawTitle)
                val progress = ReaderProgressStore.get(context, rawUrl)
                val ratio = progress?.scrollRatio?.takeIf { it in 0.03f..0.96f } ?: 0f
                val priorityScore = visit.visitTime - 60_000L + (if (ratio > 0f) 3_600_000L else 0L)

                scoredCandidates.add(
                    priorityScore to RecentVisitItem(
                        url = rawUrl,
                        title = rawTitle.ifBlank { siteName },
                        siteName = siteName,
                        visitedAtMs = visit.visitTime,
                        openTabId = null,
                        readProgress = ratio,
                        isInProgressArticle = ratio > 0f,
                    )
                )
                if (scoredCandidates.size >= 12) break
            }
        } catch (_: Exception) {
            // Preserve active-tab items if history storage read throws transiently
        }

        return scoredCandidates
            .sortedByDescending { it.first }
            .map { it.second }
            .take(8)
    }

    private fun isMeaningfulWebUrl(context: Context, url: String, title: String?): Boolean {
        if (url.isBlank()) return false
        if (!url.startsWith("http://") && !url.startsWith("https://")) return false
        if (SearchHistoryUtils.isSearchUrl(context, url)) return false
        if (!title.isNullOrBlank()) {
            if (SearchHistoryUtils.isSearchTitle(title)) return false
            if (SearchHistoryUtils.isBareEngineLabel(context, title)) return false
        }
        val parsed = runCatching { Uri.parse(url) }.getOrNull() ?: return false
        val host = parsed.host?.lowercase().orEmpty()
        if (host.startsWith("accounts.") || host.startsWith("auth.") || host.startsWith("login.")) {
            return false
        }
        val path = parsed.path?.lowercase().orEmpty()
        if (AUTH_PATH_MARKERS.any { path.contains(it) }) return false
        return true
    }

    private fun canonicalDedupKey(rawUrl: String): String {
        val cleaned = runCatching { UhShieldEngine.cleanTrackingUrl(rawUrl) }.getOrDefault(rawUrl)
        return cleaned.substringBefore('#').trimEnd('/').lowercase()
    }
}

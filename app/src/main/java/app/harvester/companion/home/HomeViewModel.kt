package app.harvester.companion.home

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.harvester.companion.Shortcut
import app.harvester.companion.ShortcutStore
import app.harvester.companion.UHApp
import app.harvester.companion.WallpaperStore
import app.harvester.companion.browser.webapp.SiteNameResolver
import app.harvester.companion.utils.SearchHistoryUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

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
                val now = System.currentTimeMillis()
                val since = (now - 30L * 24L * 60L * 60L * 1000L).coerceAtLeast(0L)
                val visits = uhApp.components.placesHistoryStorage.getDetailedVisits(since, now)
                if (visits.isEmpty()) {
                    _recentVisits.value = emptyList()
                    return@launch
                }

                val seen = LinkedHashSet<String>()
                val resolved = ArrayList<RecentVisitItem>(6)

                for (visit in visits.sortedByDescending { it.visitTime }) {
                    val url = visit.url.trim()
                    if (url.isBlank()) continue
                    if (!url.startsWith("http://") && !url.startsWith("https://")) continue
                    if (SearchHistoryUtils.isSearchUrl(context, url)) continue

                    val cleanTitle = visit.title?.trim().orEmpty()
                    if (SearchHistoryUtils.isSearchTitle(cleanTitle)) continue

                    val dedupKey = url.substringBefore('#').trimEnd('/').lowercase()
                    if (!seen.add(dedupKey)) continue

                    val siteName = SiteNameResolver.resolve(url = url, pageTitle = cleanTitle)
                    resolved.add(
                        RecentVisitItem(
                            url = url,
                            title = cleanTitle.ifBlank { siteName },
                            siteName = siteName,
                            visitedAtMs = visit.visitTime,
                        )
                    )
                    if (resolved.size >= 6) break
                }

                _recentVisits.value = resolved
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

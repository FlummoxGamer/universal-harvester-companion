package app.harvester.companion.search

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.harvester.companion.UHApp
import app.harvester.companion.UHLog
import app.harvester.companion.search.model.SearchHeaderClearKind
import app.harvester.companion.search.model.SuggestionType
import app.harvester.companion.search.model.UhSearchListItem
import app.harvester.companion.utils.SearchHistoryUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mozilla.components.lib.state.Action
import mozilla.components.lib.state.Middleware
import mozilla.components.lib.state.State
import mozilla.components.lib.state.Store

// --- Section: UhSearchAction ---

sealed class UhSearchAction : Action {
    data class UpdateQuery(val query: String) : UhSearchAction()
    data class UpdateResults(
        val items: List<UhSearchListItem>,
        val clipboardUrl: String?,
        val currentTab: UhSearchListItem.CurrentTab?,
    ) : UhSearchAction()
    data class HideItem(val stableKey: String) : UhSearchAction()
    data class RestoreItem(val stableKey: String) : UhSearchAction()
    data object ClearHidden : UhSearchAction()
    data object ClearQuery : UhSearchAction()
}

// --- Section: UhSearchState ---

data class UhSearchState(
    val query: String = "",
    val items: List<UhSearchListItem> = emptyList(),
    val hiddenKeys: Set<String> = emptySet(),
    val clipboardUrl: String? = null,
    val currentTab: UhSearchListItem.CurrentTab? = null,
    val isLoading: Boolean = false,
) : State {
    val visibleItems: List<UhSearchListItem>
        get() {
            if (hiddenKeys.isEmpty()) return items
            val filtered = items.filterNot { it.stableKey() in hiddenKeys }
            // Prune orphaned section headers when all items under them were hidden
            return buildList(filtered.size) {
                for (i in filtered.indices) {
                    val cur = filtered[i]
                    if (cur is UhSearchListItem.Header) {
                        val next = filtered.getOrNull(i + 1)
                        if (next == null || next is UhSearchListItem.Header) continue
                    }
                    add(cur)
                }
            }
        }
}

// --- Section: UhSearchStore ---

class UhSearchStore(
    initialState: UhSearchState = UhSearchState(),
    middleware: List<Middleware<UhSearchState, UhSearchAction>> = emptyList(),
) : Store<UhSearchState, UhSearchAction>(
    initialState = initialState,
    reducer = ::reduce,
    middleware = middleware,
)

private fun reduce(state: UhSearchState, action: UhSearchAction): UhSearchState {
    return when (action) {
        is UhSearchAction.UpdateQuery -> state.copy(query = action.query)
        is UhSearchAction.UpdateResults -> state.copy(
            items = action.items,
            clipboardUrl = action.clipboardUrl,
            currentTab = action.currentTab,
        )
        is UhSearchAction.HideItem -> state.copy(
            hiddenKeys = state.hiddenKeys + action.stableKey,
        )
        is UhSearchAction.RestoreItem -> state.copy(
            hiddenKeys = state.hiddenKeys - action.stableKey,
        )
        is UhSearchAction.ClearHidden -> state.copy(
            hiddenKeys = emptySet(),
        )
        is UhSearchAction.ClearQuery -> state.copy(
            query = "",
            items = emptyList(),
            hiddenKeys = emptySet(),
            clipboardUrl = null,
            currentTab = null,
        )
    }
}

// --- Section: UhSearchViewModel ---

class UhSearchViewModel(application: Application) : AndroidViewModel(application) {
    private val store = UhSearchStore()
    val state: StateFlow<UhSearchState> = store.stateFlow
    private var fetchJob: Job? = null
    private var lastIsBarBottom: Boolean = true
    private var lastShowCurrentTab: Boolean = false

    fun onQueryChanged(query: String, isBarBottom: Boolean, showCurrentTab: Boolean = false) {
        lastIsBarBottom = isBarBottom
        lastShowCurrentTab = showCurrentTab
        store.dispatch(UhSearchAction.UpdateQuery(query))
        fetchJob?.cancel()
        fetchJob = viewModelScope.launch {
            try {
                val result = UhSearchDataProvider.fetchData(getApplication(), query, includeCurrentTab = showCurrentTab)
                store.dispatch(UhSearchAction.UpdateResults(result.items, result.clipboardUrl, result.currentTab))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                UHLog.throwable("search_error", "Failed updating search results", e)
            }
        }
    }

    fun clearQuery(isBarBottom: Boolean, showCurrentTab: Boolean = false) {
        onQueryChanged("", isBarBottom, showCurrentTab)
    }

    fun optimisticallyHide(item: UhSearchListItem) {
        store.dispatch(UhSearchAction.HideItem(item.stableKey()))
    }

    fun restoreHidden(item: UhSearchListItem) {
        store.dispatch(UhSearchAction.RestoreItem(item.stableKey()))
    }

    fun commitDelete(item: UhSearchListItem) {
        viewModelScope.launch {
            UhSearchHistoryRepository.deleteItem(getApplication(), item)
            store.dispatch(UhSearchAction.RestoreItem(item.stableKey()))
            refresh()
        }
    }

    fun clearSection(clearKind: SearchHeaderClearKind) {
        if (clearKind == SearchHeaderClearKind.NONE) return
        viewModelScope.launch {
            UhSearchHistoryRepository.clearSection(getApplication(), clearKind)
            store.dispatch(UhSearchAction.ClearHidden)
            refresh()
        }
    }

    fun refresh() {
        onQueryChanged(state.value.query, lastIsBarBottom, lastShowCurrentTab)
    }
}

// --- Section: PrivateSearchHistoryStore ---

/**
 * Volatile RAM-only search history for the active Private session.
 * Never written to disk and wiped automatically whenever all Private tabs close
 * or the user taps "Clear Private Session".
 */
object PrivateSearchHistoryStore {
    private const val MAX_ITEMS = 25

    private val _queries = MutableStateFlow<List<String>>(emptyList())
    val queriesFlow: StateFlow<List<String>> = _queries.asStateFlow()

    @Synchronized
    fun record(rawQuery: String) {
        val clean = rawQuery.trim()
        if (clean.isBlank()) return
        if (clean.startsWith("http://", ignoreCase = true) ||
            clean.startsWith("https://", ignoreCase = true) ||
            clean == "about:blank"
        ) return
        val updated = buildList {
            add(clean)
            _queries.value.forEach { existing ->
                if (!existing.equals(clean, ignoreCase = true) && size < MAX_ITEMS) {
                    add(existing)
                }
            }
        }
        _queries.value = updated
    }

    fun recent(limit: Int = 8): List<String> = _queries.value.take(limit)

    fun matching(query: String, limit: Int = 5): List<String> {
        val q = query.trim()
        if (q.isBlank()) return recent(limit)
        return _queries.value.filter { it.contains(q, ignoreCase = true) }.take(limit)
    }

    @Synchronized
    fun remove(query: String) {
        val clean = query.trim()
        if (clean.isBlank()) return
        _queries.value = _queries.value.filterNot { it.equals(clean, ignoreCase = true) }
    }

    @Synchronized
    fun snapshot(): List<String> = _queries.value.toList()

    @Synchronized
    fun restoreAll(items: List<String>) {
        _queries.value = items.take(MAX_ITEMS)
    }

    @Synchronized
    fun clear() {
        _queries.value = emptyList()
    }
}

// --- Section: UhSearchHistoryRepository ---

/**
 * Handles targeted single-item and section-level history deletion for the Search Window.
 */
internal object UhSearchHistoryRepository {

    suspend fun deleteItem(context: Context, item: UhSearchListItem) = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val components = (appCtx as UHApp).components
        try {
            when (item) {
                is UhSearchListItem.History -> {
                    components.placesHistoryStorage.deleteVisitsFor(item.url)
                    components.placesHistoryStorage.deleteHistoryMetadataForUrl(item.url)
                }
                is UhSearchListItem.Suggestion -> {
                    if (item.type != SuggestionType.HISTORY) return@withContext
                    if (item.isPrivate) {
                        PrivateSearchHistoryStore.remove(item.title)
                    } else {
                        components.placesHistoryStorage.deleteHistoryMetadata(item.title)
                        item.sourceUrls.forEach { url ->
                            components.placesHistoryStorage.deleteVisitsFor(url)
                            components.placesHistoryStorage.deleteHistoryMetadataForUrl(url)
                        }
                        // Sweep any remaining search visits matching this exact query term
                        val since = System.currentTimeMillis() - 30L * 24 * 60 * 60 * 1000
                        val visits = components.placesHistoryStorage.getDetailedVisits(since, System.currentTimeMillis())
                        visits.asSequence()
                            .filter { SearchHistoryUtils.isSearchUrl(appCtx, it.url) }
                            .filter { visit ->
                                SearchHistoryUtils.extractSearchQuery(appCtx, visit.url, visit.title)
                                    .equals(item.title, ignoreCase = true)
                            }
                            .map { it.url }
                            .distinct()
                            .forEach { url ->
                                components.placesHistoryStorage.deleteVisitsFor(url)
                            }
                    }
                }
                else -> Unit
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            UHLog.e("search_error", "Failed deleting search history item: ${e.message}")
        }
    }

    suspend fun clearSection(context: Context, kind: SearchHeaderClearKind) = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val components = (appCtx as UHApp).components
        try {
            when (kind) {
                SearchHeaderClearKind.PRIVATE_SESSION -> {
                    PrivateSearchHistoryStore.clear()
                }
                SearchHeaderClearKind.RECENT_SEARCHES -> {
                    val since = System.currentTimeMillis() - 30L * 24 * 60 * 60 * 1000
                    val metadata = components.placesHistoryStorage.getHistoryMetadataSince(since)
                    metadata.asSequence()
                        .mapNotNull { it.key.searchTerm?.takeIf { t -> t.isNotBlank() } }
                        .distinct()
                        .forEach { term ->
                            components.placesHistoryStorage.deleteHistoryMetadata(term)
                        }
                    val visits = components.placesHistoryStorage.getDetailedVisits(since, System.currentTimeMillis())
                    visits.asSequence()
                        .filter { SearchHistoryUtils.isSearchUrl(appCtx, it.url) }
                        .map { it.url }
                        .distinct()
                        .forEach { url ->
                            components.placesHistoryStorage.deleteVisitsFor(url)
                        }
                }
                SearchHeaderClearKind.HISTORY -> {
                    components.placesHistoryStorage.deleteEverything()
                }
                SearchHeaderClearKind.NONE -> Unit
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            UHLog.e("search_error", "Failed clearing search section $kind: ${e.message}")
        }
    }
}

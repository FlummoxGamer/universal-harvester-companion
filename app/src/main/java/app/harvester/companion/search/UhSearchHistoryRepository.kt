package app.harvester.companion.search

import android.content.Context
import app.harvester.companion.UHApp
import app.harvester.companion.UHLog
import app.harvester.companion.search.model.SearchHeaderClearKind
import app.harvester.companion.search.model.SuggestionType
import app.harvester.companion.search.model.UhSearchListItem
import app.harvester.companion.utils.SearchHistoryUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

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
        } catch (e: Exception) {
            UHLog.e("search_error", "Failed clearing search section $kind: ${e.message}")
        }
    }
}

package app.harvester.companion.search

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.harvester.companion.UHLog
import app.harvester.companion.search.model.SearchHeaderClearKind
import app.harvester.companion.search.model.UhSearchListItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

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

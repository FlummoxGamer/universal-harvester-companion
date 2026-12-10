package app.harvester.companion.components.appstate.search

import app.harvester.companion.components.appstate.AppAction
import app.harvester.companion.components.appstate.AppState
import app.harvester.companion.components.appstate.MetricsUtils
import mozilla.components.browser.state.search.SearchEngine

// --- Section: SearchState ---

data class SearchState(
    val isSearchActive: Boolean,
    val selectedSearchEngine: SelectedSearchEngine?,
    val sourceTabId: String?,
    val searchAccessPoint: MetricsUtils.Source,
) {
    companion object {
        val EMPTY = SearchState(
            isSearchActive = false,
            selectedSearchEngine = null,
            sourceTabId = null,
            searchAccessPoint = MetricsUtils.Source.NONE,
        )
    }
}

data class SelectedSearchEngine(
    val searchEngine: SearchEngine,
    val isUserSelected: Boolean,
)

// --- Section: SearchStateReducer ---

object SearchStateReducer {
    fun reduce(state: AppState, action: AppAction.SearchAction): AppState =
        when (action) {
            is AppAction.SearchAction.SearchStarted ->
                state.copy(
                    searchState = state.searchState.copy(
                        isSearchActive = true,
                        sourceTabId = action.tabId,
                        searchAccessPoint = action.source,
                    )
                )
            is AppAction.SearchAction.SearchEnded ->
                state.copy(searchState = SearchState.EMPTY)
            is AppAction.SearchAction.SearchEngineSelected ->
                state.copy(
                    searchState = state.searchState.copy(
                        selectedSearchEngine = SelectedSearchEngine(
                            searchEngine = action.searchEngine,
                            isUserSelected = action.isUserSelected,
                        )
                    )
                )
        }
}

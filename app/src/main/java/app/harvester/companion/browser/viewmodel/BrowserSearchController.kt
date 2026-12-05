package app.harvester.companion.browser.viewmodel

import android.content.Context
import app.harvester.companion.SearchEnginePrefs
import app.harvester.companion.SettingsPrefs
import app.harvester.companion.UHLog
import app.harvester.companion.browser.browsingmode.BrowsingMode
import app.harvester.companion.browser.browsingmode.UhBrowsingModeManager
import app.harvester.companion.browser.search.SearchSuggestionClient
import app.harvester.companion.components.Components
import app.harvester.companion.components.appstate.AppAction
import app.harvester.companion.privacy.UhShieldEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mozilla.components.browser.state.selector.selectedTab

/**
 * Owns address-bar text editing, local history + remote suggestions, private-mode zero-leak
 * filtering, and URL/query normalization without touching browser store until interaction.
 */
internal class BrowserSearchController(
    private val context: Context,
    private val scope: CoroutineScope,
    private val componentsProvider: () -> Components,
    private val isCoreReadyProvider: () -> Boolean,
    private val browsingModeManager: UhBrowsingModeManager,
) {
    private val suggestionClient by lazy { SearchSuggestionClient() }

    private val _editText = MutableStateFlow("")
    val editText: StateFlow<String> = _editText

    private val _suggestions = MutableStateFlow<List<String>>(emptyList())
    val suggestions: StateFlow<List<String>> = _suggestions

    private var suggestJob: Job? = null

    fun onEnterEditMode(currentUrl: String) {
        _editText.value = currentUrl
        componentsProvider().appStore.dispatch(AppAction.SearchAction.SearchStarted())
        refreshSuggestions(currentUrl)
    }

    fun onExitEditMode() {
        suggestJob?.cancel()
        _editText.value = ""
        _suggestions.value = emptyList()
        if (isCoreReadyProvider()) {
            componentsProvider().appStore.dispatch(AppAction.SearchAction.SearchEnded)
        }
    }

    fun onTextChanged(text: String) {
        _editText.value = text
        refreshSuggestions(text)
    }

    fun updateBarPosition(isBottom: Boolean) {
        val target = if (isBottom) 1 else 0
        if (SettingsPrefs.getInt(context, SettingsPrefs.K_ADDRESS_BAR_POSITION, 1) != target) {
            SettingsPrefs.setInt(context, SettingsPrefs.K_ADDRESS_BAR_POSITION, target)
        }
    }

    fun normalize(input: String): String {
        val t = input.trim()
        if (t.isEmpty()) return ""
        if (t.startsWith("http://") || t.startsWith("https://") || t.startsWith("about:") || t.startsWith("file:")) {
            return t
        }
        if (t.contains(".") && !t.contains(" ")) {
            val scheme = if (UhShieldEngine.isHttpException(t)) "http" else "https"
            return "$scheme://$t"
        }
        return SearchEnginePrefs.getSearchUrl(context, t)
    }

    private fun refreshSuggestions(typed: String) {
        suggestJob?.cancel()
        suggestJob = scope.launch {
            val components = componentsProvider()
            val isPrivate = browsingModeManager.mode == BrowsingMode.Private ||
                (isCoreReadyProvider() && components.store.state.selectedTab?.content?.private == true)
            if (isPrivate) {
                _suggestions.value = emptyList()
                return@launch
            }
            if (!SettingsPrefs.getBool(context, SettingsPrefs.K_SEARCH_SUGGESTIONS, true)) {
                _suggestions.value = emptyList()
                return@launch
            }

            val isUrl = typed.contains(".") && !typed.contains(" ")
            val showHistory = SettingsPrefs.getBool(context, SettingsPrefs.K_SEARCH_HISTORY, true)
            val showRemote = SettingsPrefs.getBool(context, SettingsPrefs.K_SEARCH_REMOTE, true)

            val pages = if (showHistory && typed.isNotBlank()) withContext(Dispatchers.IO) {
                try {
                    val now = System.currentTimeMillis()
                    val visits = components.placesHistoryStorage.getDetailedVisits(
                        now - 30L * 24 * 60 * 60 * 1000L,
                        now
                    )
                    visits.filter {
                        it.url.contains(typed, ignoreCase = true) ||
                            (it.title?.contains(typed, ignoreCase = true) == true)
                    }
                        .sortedByDescending { it.visitTime }
                        .take(10)
                        .map { it.url }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (e: Exception) {
                    UHLog.w("search_warn", "Failed querying local history suggestions: ${e.message}")
                    emptyList()
                }
            } else emptyList()

            var combined = pages
            if (!isUrl && typed.length >= 2 && showRemote) {
                try {
                    val engine = SearchEnginePrefs.currentEntry(context)
                    val remote = suggestionClient.getSuggestions(engine.id, engine.suggestionsUrl, typed)
                    if (remote != null) {
                        combined = remote + combined
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (e: Exception) {
                    UHLog.w("search_warn", "Remote suggestion fetch failed: ${e.message}")
                }
            }

            _suggestions.value = combined.distinct().take(8)
        }
    }
}

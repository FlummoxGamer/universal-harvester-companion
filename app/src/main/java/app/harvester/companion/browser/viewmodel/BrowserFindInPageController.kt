package app.harvester.companion.browser.viewmodel

import app.harvester.companion.components.Components
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.mozilla.geckoview.GeckoSession

/**
 * Coordinates in-page text search state and GeckoSession finder operations.
 */
internal class BrowserFindInPageController(
    private val componentsProvider: () -> Components,
) {
    private val _showFindInPage = MutableStateFlow(false)
    val showFindInPage: StateFlow<Boolean> = _showFindInPage

    private val _findQuery = MutableStateFlow("")
    val findQuery: StateFlow<String> = _findQuery

    private val _findCurrent = MutableStateFlow(0)
    val findCurrent: StateFlow<Int> = _findCurrent

    private val _findTotal = MutableStateFlow(0)
    val findTotal: StateFlow<Int> = _findTotal

    private val _findMatchCase = MutableStateFlow(false)
    val findMatchCase: StateFlow<Boolean> = _findMatchCase.asStateFlow()

    private val _findWholeWord = MutableStateFlow(false)
    val findWholeWord: StateFlow<Boolean> = _findWholeWord.asStateFlow()

    fun open() {
        _showFindInPage.value = true
    }

    fun hideFlagOnly() {
        _showFindInPage.value = false
    }

    fun close(tabId: String? = null) {
        _showFindInPage.value = false
        _findQuery.value = ""
        _findCurrent.value = 0
        _findTotal.value = 0
        BrowserGeckoSessionLookup.findSession(componentsProvider(), tabId)?.finder?.clear()
    }

    fun toggleMatchCase(tabId: String? = null) {
        _findMatchCase.value = !_findMatchCase.value
        val q = _findQuery.value
        if (q.isNotBlank()) run(q, forward = true, tabId = tabId)
    }

    fun toggleWholeWord(tabId: String? = null) {
        _findWholeWord.value = !_findWholeWord.value
        val q = _findQuery.value
        if (q.isNotBlank()) run(q, forward = true, tabId = tabId)
    }

    fun run(query: String, forward: Boolean = true, tabId: String? = null) {
        _findQuery.value = query
        val session = BrowserGeckoSessionLookup.findSession(componentsProvider(), tabId) ?: return
        if (query.isBlank()) {
            session.finder.clear()
            _findCurrent.value = 0
            _findTotal.value = 0
            return
        }
        var flags = if (forward) GeckoSession.FINDER_FIND_FORWARD else GeckoSession.FINDER_FIND_BACKWARDS
        if (_findMatchCase.value) flags = flags or GeckoSession.FINDER_FIND_MATCH_CASE
        if (_findWholeWord.value) flags = flags or GeckoSession.FINDER_FIND_WHOLE_WORD
        try {
            session.finder.displayFlags =
                GeckoSession.FINDER_DISPLAY_HIGHLIGHT_ALL or GeckoSession.FINDER_DISPLAY_DIM_PAGE
            session.finder.find(query, flags).accept({ res ->
                if (res != null) {
                    _findCurrent.value = if (res.total > 0) res.current else 0
                    _findTotal.value = res.total
                }
            }, { _ ->
                _findCurrent.value = 0
                _findTotal.value = 0
            })
        } catch (_: Exception) {}
    }
}

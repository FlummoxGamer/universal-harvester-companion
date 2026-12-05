package app.harvester.companion.browser.viewmodel

import app.harvester.companion.components.Components
import mozilla.components.browser.engine.gecko.GeckoEngineSession
import mozilla.components.browser.state.selector.findTab
import mozilla.components.browser.state.selector.selectedTab
import org.mozilla.geckoview.GeckoSession

/**
 * Resolves the underlying [GeckoSession] for a tab ID (or the currently selected tab)
 * without forcing callers to duplicate engine-session reflection.
 */
internal object BrowserGeckoSessionLookup {

    fun findSession(components: Components, tabId: String?): GeckoSession? {
        val tab = if (tabId != null) {
            components.store.state.findTab(tabId)
        } else {
            components.store.state.selectedTab
        } ?: return null
        val engineSession = tab.engineState.engineSession as? GeckoEngineSession ?: return null
        return try {
            val field = GeckoEngineSession::class.java.getDeclaredField("geckoSession")
            field.isAccessible = true
            field.get(engineSession) as? GeckoSession
        } catch (_: Exception) {
            null
        }
    }
}

package app.harvester.companion.core.lifecycle

import android.app.Application
import app.harvester.companion.SettingsPrefs
import app.harvester.companion.browser.tabs.ClosedTabRecord
import app.harvester.companion.browser.tabs.TabGroupStore
import app.harvester.companion.browser.tabs.TabHistoryStore
import app.harvester.companion.browser.tabs.TabMetaStore
import app.harvester.companion.browser.tabs.TabPreviewCache
import app.harvester.companion.components.Components
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import mozilla.components.browser.state.action.TabListAction

/**
 * Automates child-tab group inheritance and age-based expiration sweeps for inactive normal tabs.
 */
internal class TabLifecycleAutomations(
    private val app: Application,
    private val components: Components,
    private val scope: CoroutineScope,
) {
    private var groupChildObserverJob: Job? = null

    fun startAutoGroupChildTabObserver() {
        groupChildObserverJob?.cancel()
        groupChildObserverJob = scope.launch(Dispatchers.Default) {
            val seenIds = components.store.state.tabs.map { it.id }.toMutableSet()
            components.store.stateFlow.collect { state ->
                val currentIds = HashSet<String>(state.tabs.size)
                for (tab in state.tabs) {
                    currentIds.add(tab.id)
                    if (seenIds.add(tab.id)) {
                        val parentId = tab.parentId
                        if (!parentId.isNullOrBlank()) {
                            val parentGroup = TabGroupStore.groupForTab(parentId)
                            if (parentGroup != null &&
                                parentGroup.isPrivate == tab.content.private &&
                                TabGroupStore.groupForTab(tab.id) == null
                            ) {
                                TabGroupStore.addTabToGroup(parentGroup.id, tab.id)
                            }
                        }
                    }
                }
                seenIds.retainAll(currentIds)
            }
        }
    }

    fun sweepAutoCloseOldTabs() {
        val days = SettingsPrefs.getInt(app, SettingsPrefs.K_TAB_AUTO_CLOSE_DAYS, 0)
        if (days <= 0) return
        val state = components.store.state
        val selectedId = state.selectedTabId
        val pinnedSet = TabMetaStore.pinnedIdsFlow.value.toSet()
        val groupedSet = TabGroupStore.groupsFlow.value.flatMap { it.tabIds }.toSet()
        val lastAccessed = TabHistoryStore.lastAccessedFlow.value
        val nowMs = System.currentTimeMillis()
        val thresholdMs = days * 86_400_000L

        val expired = state.tabs.filter { tab ->
            !tab.content.private &&
                tab.id != selectedId &&
                tab.id !in pinnedSet &&
                tab.id !in groupedSet &&
                (nowMs - (lastAccessed[tab.id] ?: tab.createdAt)) >= thresholdMs
        }
        if (expired.isEmpty()) return

        val ids = expired.map { it.id }
        val records = expired.map { t ->
            ClosedTabRecord(
                url = t.content.url.ifBlank { "about:blank" },
                title = t.content.title,
                isPrivate = false,
                groupSnapshot = null
            )
        }
        ids.forEach { TabPreviewCache.remove(it) }
        components.store.dispatch(TabListAction.RemoveTabsAction(ids))
        TabHistoryStore.recordClosedBatch(
            label = "Auto-closed ${ids.size} old ${if (ids.size == 1) "tab" else "tabs"}",
            records = records,
            wasPrivate = false,
            allowUndo = false
        )
    }
}

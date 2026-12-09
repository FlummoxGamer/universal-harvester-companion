package app.harvester.companion.search

import app.harvester.companion.search.model.UhSearchListItem
import mozilla.components.lib.state.State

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

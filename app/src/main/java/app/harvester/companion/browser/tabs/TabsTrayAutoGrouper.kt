package app.harvester.companion.browser.tabs

import android.content.Context
import android.widget.Toast
import mozilla.components.browser.state.state.TabSessionState

internal object TabsTrayAutoGrouper {

    /**
     * Groups ungrouped, unpinned tabs of the active mode that share a host (2+ tabs per domain).
     */
    fun autoGroupByDomain(ctx: Context, tabs: List<TabSessionState>, isPrivate: Boolean) {
        val pinnedSet = if (isPrivate) emptySet() else TabMetaStore.pinnedIdsFlow.value.toSet()
        val alreadyGrouped = TabGroupStore.groupsFlow.value
            .filter { it.isPrivate == isPrivate }
            .flatMap { it.tabIds }
            .toSet()

        val candidates = tabs.filter { t ->
            t.content.private == isPrivate && t.id !in pinnedSet && t.id !in alreadyGrouped
        }

        val byHost = linkedMapOf<String, MutableList<TabSessionState>>()
        for (tab in candidates) {
            val host = extractHostLabel(tab.content.url).lowercase()
            if (host.isBlank() || host == "about:blank") continue
            byHost.getOrPut(host) { mutableListOf() }.add(tab)
        }

        val existingCount = TabGroupStore.groupsFlow.value.count { it.isPrivate == isPrivate }
        var createdGroups = 0
        var groupedTabs = 0

        for ((host, bucket) in byHost) {
            if (bucket.size < 2) continue
            val cleanName = host.substringBeforeLast('.')
                .takeIf { it.length >= 2 && '.' !in it }
                ?.replaceFirstChar { it.uppercase() }
                ?: host.replaceFirstChar { it.uppercase() }
            val color = TabGroupStore.GROUP_COLORS[(existingCount + createdGroups) % TabGroupStore.GROUP_COLORS.size]
            TabGroupStore.createGroup(
                name = cleanName,
                colorArgb = color,
                tabIds = bucket.map { it.id },
                isPrivate = isPrivate,
            )
            createdGroups++
            groupedTabs += bucket.size
        }

        val msg = if (createdGroups > 0) {
            "Grouped $groupedTabs tabs into $createdGroups ${if (createdGroups == 1) "group" else "groups"}"
        } else {
            "No ungrouped tabs share a domain"
        }
        Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
    }
}

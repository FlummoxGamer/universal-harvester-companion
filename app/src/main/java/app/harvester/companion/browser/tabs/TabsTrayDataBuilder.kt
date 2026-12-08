package app.harvester.companion.browser.tabs

import mozilla.components.browser.state.state.TabSessionState

internal data class TabCollectionData(
    val pinnedTabs: List<TabSessionState>,
    val trayItems: List<TrayItem>,
    val inactiveTabs: List<TabSessionState>,
)

internal enum class ActiveTabLocationKind {
    PINNED,
    MAIN_ITEM,
    INACTIVE,
}

internal data class ActiveTabTarget(
    val flatIndex: Int,
    val itemKey: String,
    val kind: ActiveTabLocationKind,
    val pinnedRowIndex: Int = -1,
)

internal fun locateActiveTabTarget(
    selectedTabId: String?,
    pinnedTabs: List<TabSessionState>,
    trayItems: List<TrayItem>,
    inactiveTabs: List<TabSessionState>,
): ActiveTabTarget? {
    if (selectedTabId.isNullOrBlank()) return null

    val pinnedIdx = pinnedTabs.indexOfFirst { it.id == selectedTabId }
    if (pinnedIdx >= 0) {
        return ActiveTabTarget(
            flatIndex = 0,
            itemKey = "pinned_strip",
            kind = ActiveTabLocationKind.PINNED,
            pinnedRowIndex = pinnedIdx,
        )
    }

    val mainOffset = if (pinnedTabs.isNotEmpty()) 1 else 0
    trayItems.forEachIndexed { idx, item ->
        val matches = when (item) {
            is TrayItem.SingleTabItem -> item.tab.id == selectedTabId
            is TrayItem.GroupCardItem -> item.members.any { it.id == selectedTabId }
        }
        if (matches) {
            return ActiveTabTarget(
                flatIndex = mainOffset + idx,
                itemKey = item.key,
                kind = ActiveTabLocationKind.MAIN_ITEM,
            )
        }
    }

    if (inactiveTabs.any { it.id == selectedTabId }) {
        return ActiveTabTarget(
            flatIndex = mainOffset + trayItems.size,
            itemKey = "inactive_section",
            kind = ActiveTabLocationKind.INACTIVE,
        )
    }

    return null
}

internal fun buildCollectionData(
    modeTabs: List<TabSessionState>,
    modeGroups: List<TabGroup>,
    manualOrder: List<String>,
    trayOrder: List<String>,
    pinnedOrder: List<String>,
    pinnedSet: Set<String>,
    sortMode: TabSortMode,
    lastAccessedMap: Map<String, Long>,
    inactiveDays: Int,
    selectedTabId: String?,
    searchQuery: String,
    isPrivate: Boolean,
): TabCollectionData {
    val tabsById = modeTabs.associateBy { it.id }
    val q = searchQuery.trim().lowercase()

    fun matchesQuery(tab: TabSessionState): Boolean {
        if (q.isEmpty()) return true
        return tab.content.title.lowercase().contains(q) || tab.content.url.lowercase().contains(q)
    }

    val pinnedTabs = if (isPrivate) {
        emptyList()
    } else {
        pinnedOrder.mapNotNull { tabsById[it] }.filter { matchesQuery(it) }
    }

    val groupedTabIds = modeGroups.flatMap { it.tabIds }.toSet()
    val nowMs = System.currentTimeMillis()
    val inactiveThresholdMs = if (!isPrivate && inactiveDays > 0) inactiveDays * 86_400_000L else Long.MAX_VALUE

    val inactiveTabs = mutableListOf<TabSessionState>()
    val activeUngrouped = mutableListOf<TabSessionState>()

    for (tab in modeTabs) {
        if (tab.id in pinnedSet || tab.id in groupedTabIds) continue
        if (!isPrivate && q.isEmpty() && inactiveDays > 0 && tab.id != selectedTabId) {
            val lastAccess = lastAccessedMap[tab.id] ?: nowMs
            if (nowMs - lastAccess >= inactiveThresholdMs) {
                inactiveTabs.add(tab)
                continue
            }
        }
        if (matchesQuery(tab)) {
            activeUngrouped.add(tab)
        }
    }

    val groupItems = modeGroups.mapNotNull { grp ->
        val members = grp.tabIds.mapNotNull { tabsById[it] }
        if (members.isEmpty()) return@mapNotNull null
        if (q.isNotEmpty() && !grp.name.lowercase().contains(q) && members.none { matchesQuery(it) }) {
            return@mapNotNull null
        }
        TrayItem.GroupCardItem(group = grp, members = members)
    }

    val orderIndex = manualOrder.withIndex().associate { (i, id) -> id to i }
    val trayOrderIndex = trayOrder.withIndex().associate { (i, key) -> key to i }

    val orderedTrayItems: List<TrayItem> = when (sortMode) {
        TabSortMode.MANUAL -> {
            val singleItems = activeUngrouped.map { TrayItem.SingleTabItem(it) }
            (singleItems + groupItems).sortedWith(
                compareBy<TrayItem>(
                    { trayOrderIndex[it.key] ?: Int.MAX_VALUE },
                    {
                        when (it) {
                            is TrayItem.SingleTabItem -> orderIndex[it.tab.id] ?: Int.MAX_VALUE
                            is TrayItem.GroupCardItem -> Int.MAX_VALUE
                        }
                    },
                )
            )
        }
        TabSortMode.RECENT -> {
            val sortedSingles = activeUngrouped.sortedByDescending { lastAccessedMap[it.id] ?: it.createdAt }
            val sortedGroups = groupItems.sortedByDescending { grp ->
                grp.members.maxOfOrNull { lastAccessedMap[it.id] ?: it.createdAt } ?: 0L
            }
            sortedGroups + sortedSingles.map { TrayItem.SingleTabItem(it) }
        }
        TabSortMode.OLDEST -> {
            val sortedSingles = activeUngrouped.sortedBy { it.createdAt }
            val sortedGroups = groupItems.sortedBy { grp ->
                grp.members.minOfOrNull { it.createdAt } ?: Long.MAX_VALUE
            }
            sortedGroups + sortedSingles.map { TrayItem.SingleTabItem(it) }
        }
        TabSortMode.TITLE_AZ -> {
            val sortedSingles = activeUngrouped.sortedBy {
                it.content.title.ifBlank { extractHostLabel(it.content.url) }.lowercase()
            }
            val sortedGroups = groupItems.sortedBy { it.group.name.lowercase() }
            sortedGroups + sortedSingles.map { TrayItem.SingleTabItem(it) }
        }
        TabSortMode.DOMAIN -> {
            val sortedSingles = activeUngrouped.sortedBy {
                extractHostLabel(it.content.url).lowercase().ifBlank { "zzz" }
            }
            val sortedGroups = groupItems.sortedBy { grp ->
                grp.members.firstOrNull()?.let { extractHostLabel(it.content.url).lowercase() } ?: "zzz"
            }
            sortedGroups + sortedSingles.map { TrayItem.SingleTabItem(it) }
        }
    }

    return TabCollectionData(
        pinnedTabs = pinnedTabs,
        trayItems = orderedTrayItems,
        inactiveTabs = inactiveTabs,
    )
}

internal fun findDuplicateTabs(
    modeTabs: List<TabSessionState>,
    pinnedSet: Set<String>,
    selectedTabId: String?,
): List<TabSessionState> {
    val byNormalized = linkedMapOf<String, MutableList<TabSessionState>>()
    for (tab in modeTabs) {
        val norm = normalizeUrlForDedup(tab.content.url)
        if (norm.isBlank()) continue
        byNormalized.getOrPut(norm) { mutableListOf() }.add(tab)
    }
    val duplicates = mutableListOf<TabSessionState>()
    for ((_, list) in byNormalized) {
        if (list.size <= 1) continue
        val keeper = list.firstOrNull { it.id == selectedTabId }
            ?: list.firstOrNull { it.id in pinnedSet }
            ?: list.last()
        for (t in list) {
            if (t.id != keeper.id && t.id !in pinnedSet) {
                duplicates.add(t)
            }
        }
    }
    return duplicates
}

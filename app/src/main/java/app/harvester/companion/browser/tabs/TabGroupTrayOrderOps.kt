package app.harvester.companion.browser.tabs

internal object TabGroupTrayOrderOps {

    fun placeNewGroupInTray(
        currentKeys: List<String>,
        memberTabIds: List<String>,
        newGroupId: String,
    ): List<String> {
        val next = currentKeys.toMutableList()
        val memberKeys = memberTabIds.map { TabGroupStore.tabKey(it) }.toSet()
        val anchorIdx = next.indexOfFirst { it in memberKeys }
        next.removeAll(memberKeys)
        val newGrpKey = TabGroupStore.groupKey(newGroupId)
        if (anchorIdx >= 0 && anchorIdx <= next.size) {
            next.add(anchorIdx, newGrpKey)
        } else {
            next.add(newGrpKey)
        }
        return next
    }

    fun expandGroupIntoTray(
        currentKeys: List<String>,
        groupId: String,
        memberTabIds: List<String>,
    ): List<String> {
        val keys = currentKeys.toMutableList()
        val idx = keys.indexOf(TabGroupStore.groupKey(groupId))
        val expanded = memberTabIds.map { TabGroupStore.tabKey(it) }
        if (idx >= 0) {
            keys.removeAt(idx)
            keys.addAll(idx, expanded)
        } else {
            keys.addAll(expanded)
        }
        return keys
    }

    fun insertTabKeyBesideGroupIfMissing(
        currentKeys: List<String>,
        groupId: String,
        tabId: String,
    ): List<String>? {
        val tk = TabGroupStore.tabKey(tabId)
        if (tk in currentKeys) return null
        val keys = currentKeys.toMutableList()
        val gIdx = keys.indexOf(TabGroupStore.groupKey(groupId))
        if (gIdx >= 0) keys.add((gIdx + 1).coerceAtMost(keys.size), tk) else keys.add(tk)
        return keys
    }

    fun mergeGroupsInList(
        list: List<TabGroup>,
        sourceGroupId: String,
        targetGroupId: String,
    ): List<TabGroup>? {
        val source = list.firstOrNull { it.id == sourceGroupId } ?: return null
        val target = list.firstOrNull { it.id == targetGroupId } ?: return null
        if (source.isPrivate != target.isPrivate) return null
        val combinedIds = (target.tabIds + source.tabIds).distinct()
        return list.mapNotNull { g ->
            when (g.id) {
                targetGroupId -> g.copy(tabIds = combinedIds)
                sourceGroupId -> null
                else -> g
            }
        }
    }

    fun pruneOrphanedGroups(
        groups: List<TabGroup>,
        validTabIds: Set<String>,
    ): List<TabGroup> {
        return groups.map { g ->
            g.copy(tabIds = g.tabIds.filter { it in validTabIds })
        }.filter { it.tabIds.isNotEmpty() }
    }

    fun syncTabOrder(current: List<String>, validTabIds: List<String>): List<String> {
        val validSet = validTabIds.toSet()
        val next = current.filter { it in validSet }.toMutableList()
        for (id in validTabIds) {
            if (id !in next) next.add(id)
        }
        return next
    }

    fun syncTrayOrder(
        currentTray: List<String>,
        syncedTabOrder: List<String>,
        validTabIds: Set<String>,
        modeGroups: List<TabGroup>,
    ): List<String> {
        val groupedTabIds = modeGroups.flatMap { it.tabIds }.toSet()
        val validGroupKeys = modeGroups
            .filter { g -> g.tabIds.any { it in validTabIds } }
            .map { TabGroupStore.groupKey(it.id) }
            .toSet()
        val validTabKeys = syncedTabOrder.filterNot { it in groupedTabIds }.map { TabGroupStore.tabKey(it) }.toSet()
        val allValidKeys = validGroupKeys + validTabKeys

        val nextTray = currentTray.filter { it in allValidKeys }.toMutableList()
        for (gk in validGroupKeys) {
            if (gk !in nextTray) nextTray.add(gk)
        }
        for (id in syncedTabOrder) {
            val tk = TabGroupStore.tabKey(id)
            if (tk in validTabKeys && tk !in nextTray) {
                nextTray.add(tk)
            }
        }
        return nextTray
    }

    fun insertIdAfterAnchor(current: List<String>, newId: String, anchorId: String?): List<String> {
        val list = current.filterNot { it == newId }.toMutableList()
        val anchorIdx = if (!anchorId.isNullOrBlank()) list.indexOf(anchorId) else -1
        if (anchorIdx >= 0) {
            list.add(anchorIdx + 1, newId)
        } else {
            list.add(newId)
        }
        return list
    }

    fun insertKeyAfterAnchor(
        currentTray: List<String>,
        newTabId: String,
        anchorTabId: String?,
        anchorGroup: TabGroup?,
    ): List<String> {
        val newKey = TabGroupStore.tabKey(newTabId)
        val trayList = currentTray.filterNot { it == newKey }.toMutableList()
        val anchorKey = if (!anchorTabId.isNullOrBlank()) {
            if (anchorGroup != null) TabGroupStore.groupKey(anchorGroup.id) else TabGroupStore.tabKey(anchorTabId)
        } else null
        val trayAnchorIdx = if (anchorKey != null) trayList.indexOf(anchorKey) else -1
        if (trayAnchorIdx >= 0) {
            trayList.add(trayAnchorIdx + 1, newKey)
        } else {
            trayList.add(newKey)
        }
        return trayList
    }

    fun insertAtExactIndex(current: List<String>, item: String, targetIndex: Int): List<String> {
        val next = current.filterNot { it == item }.toMutableList()
        if (targetIndex in 0..next.size) {
            next.add(targetIndex, item)
        } else if (targetIndex > next.size) {
            next.add(item)
        } else {
            next.add(item)
        }
        return next
    }

    fun mergeGroupMembersAtPositions(
        existingIds: List<String>,
        restoredPairs: List<Pair<Int, String>>,
    ): List<String> {
        val next = existingIds.filterNot { id -> restoredPairs.any { it.second == id } }.toMutableList()
        for ((idx, newId) in restoredPairs.sortedBy { if (it.first >= 0) it.first else Int.MAX_VALUE }) {
            if (idx in 0..next.size) {
                next.add(idx, newId)
            } else {
                next.add(newId)
            }
        }
        return next.distinct()
    }
}

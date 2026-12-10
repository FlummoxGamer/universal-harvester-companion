package app.harvester.companion.browser.tabs

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

data class TabGroup(
    val id: String,
    val name: String,
    val colorArgb: Long,
    val isPrivate: Boolean = false,
    val isCollapsed: Boolean = false,
    val tabIds: List<String> = emptyList(),
    val createdAt: Long = System.currentTimeMillis()
)

data class TabPositionSnapshot(
    val orderIndex: Int = -1,
    val trayIndex: Int = -1,
    val groupMemberIndex: Int = -1,
)

object TabGroupStore {
    val GROUP_COLORS: List<Long> = listOf(
        0xFF3B82F6, // Cobalt
        0xFF14B8A6, // Teal
        0xFF8B5CF6, // Violet
        0xFFF97316, // Tangerine
        0xFFEAB308, // Amber
        0xFFEC4899, // Rose
        0xFF22C55E, // Emerald
        0xFF38BDF8  // Sky
    )

    @Volatile
    private var appContext: Context? = null
    private val lock = Any()

    // Normal groups persist to disk; Private groups live strictly in RAM
    private var normalGroups: List<TabGroup> = emptyList()
    private var privateGroups: List<TabGroup> = emptyList()

    private val _groupsFlow = MutableStateFlow<List<TabGroup>>(emptyList())
    val groupsFlow: StateFlow<List<TabGroup>> = _groupsFlow.asStateFlow()

    private val _normalOrderFlow = MutableStateFlow<List<String>>(emptyList())
    val normalOrderFlow: StateFlow<List<String>> = _normalOrderFlow.asStateFlow()

    private val _privateOrderFlow = MutableStateFlow<List<String>>(emptyList())
    val privateOrderFlow: StateFlow<List<String>> = _privateOrderFlow.asStateFlow()

    // Unified natural tray order storing mixed "tab_<id>" and "grp_<id>" keys so groups stay in-place
    private val _normalTrayOrderFlow = MutableStateFlow<List<String>>(emptyList())
    val normalTrayOrderFlow: StateFlow<List<String>> = _normalTrayOrderFlow.asStateFlow()

    private val _privateTrayOrderFlow = MutableStateFlow<List<String>>(emptyList())
    val privateTrayOrderFlow: StateFlow<List<String>> = _privateTrayOrderFlow.asStateFlow()

    fun tabKey(tabId: String): String = "tab_$tabId"
    fun groupKey(groupId: String): String = "grp_$groupId"

    fun init(ctx: Context) {
        synchronized(lock) {
            if (appContext == null) {
                val app = ctx.applicationContext
                appContext = app
                normalGroups = TabGroupPersistence.readGroups(app, GROUP_COLORS[0])
                _normalOrderFlow.value = TabGroupPersistence.readNormalOrder(app)
                val savedTray = TabGroupPersistence.readNormalTrayKeys(app)
                _normalTrayOrderFlow.value = if (savedTray.isNotEmpty()) {
                    savedTray
                } else {
                    _normalOrderFlow.value.map { tabKey(it) } + normalGroups.map { groupKey(it.id) }
                }
                emitCombinedGroupsLocked()
            }
        }
    }

    private fun emitCombinedGroupsLocked() {
        _groupsFlow.value = normalGroups + privateGroups
    }

    private fun updateModeGroupsLocked(isPrivate: Boolean, transform: (List<TabGroup>) -> List<TabGroup>) {
        if (isPrivate) {
            privateGroups = transform(privateGroups).filter { it.tabIds.isNotEmpty() && it.isPrivate }
        } else {
            normalGroups = transform(normalGroups).filter { it.tabIds.isNotEmpty() && !it.isPrivate }
            appContext?.let { TabGroupPersistence.writeGroups(it, normalGroups) }
        }
        emitCombinedGroupsLocked()
    }

    private fun updateTabOrderLocked(order: List<String>, isPrivate: Boolean) {
        if (isPrivate) {
            _privateOrderFlow.value = order
        } else {
            _normalOrderFlow.value = order
            appContext?.let { TabGroupPersistence.writeNormalOrder(it, order) }
        }
    }

    private fun setTrayOrderLocked(keys: List<String>, isPrivate: Boolean) {
        val clean = keys.distinct().filter { it.isNotBlank() }
        if (isPrivate) {
            _privateTrayOrderFlow.value = clean
        } else {
            _normalTrayOrderFlow.value = clean
            appContext?.let { TabGroupPersistence.writeNormalTrayKeys(it, clean) }
        }
    }

    private fun trayKeysFor(isPrivate: Boolean): List<String> =
        if (isPrivate) _privateTrayOrderFlow.value else _normalTrayOrderFlow.value

    private fun modeGroupsFor(isPrivate: Boolean): List<TabGroup> =
        if (isPrivate) privateGroups else normalGroups

    fun groupForTab(tabId: String): TabGroup? = _groupsFlow.value.firstOrNull { tabId in it.tabIds }

    fun groupById(groupId: String): TabGroup? = _groupsFlow.value.firstOrNull { it.id == groupId }

    fun createGroup(
        name: String,
        colorArgb: Long,
        tabIds: List<String>,
        isPrivate: Boolean = false
    ): TabGroup {
        val uniqueIds = tabIds.distinct().filter { it.isNotBlank() }
        val group = TabGroup(
            id = (if (isPrivate) "pgrp_" else "grp_") + UUID.randomUUID().toString().take(8),
            name = name.trim().ifBlank { "Tab Group" },
            colorArgb = colorArgb,
            isPrivate = isPrivate,
            isCollapsed = false,
            tabIds = uniqueIds
        )
        synchronized(lock) {
            val updatedKeys = TabGroupTrayOrderOps.placeNewGroupInTray(trayKeysFor(isPrivate), uniqueIds, group.id)
            setTrayOrderLocked(updatedKeys, isPrivate)
            updateModeGroupsLocked(isPrivate) { list ->
                list.map { it.copy(tabIds = it.tabIds.filterNot { id -> id in uniqueIds }) } + group
            }
        }
        return group
    }

    fun restoreGroup(group: TabGroup, newTabIds: List<String>) {
        val ordered = newTabIds.mapIndexed { idx, id -> idx to id }
        restoreGroupAtPositions(group, ordered, trayIndex = -1)
    }

    fun restoreGroupAtPositions(
        group: TabGroup,
        orderedMembers: List<Pair<Int, String>>,
        trayIndex: Int = -1,
    ) {
        val cleanMembers = orderedMembers.filter { it.second.isNotBlank() }.distinctBy { it.second }
        if (cleanMembers.isEmpty()) return
        val cleanIds = cleanMembers.map { it.second }
        synchronized(lock) {
            val existing = modeGroupsFor(group.isPrivate).firstOrNull { it.id == group.id }
            if (existing != null) {
                val merged = TabGroupTrayOrderOps.mergeGroupMembersAtPositions(existing.tabIds, cleanMembers)
                updateModeGroupsLocked(group.isPrivate) { list ->
                    list.map { if (it.id == group.id) it.copy(tabIds = merged) else it }
                }
                setTrayOrderLocked(trayKeysFor(group.isPrivate).filterNot { it in cleanIds.map(::tabKey) }, group.isPrivate)
            } else {
                val sortedIds = cleanMembers.sortedBy { if (it.first >= 0) it.first else Int.MAX_VALUE }.map { it.second }
                val restored = group.copy(tabIds = sortedIds)
                updateModeGroupsLocked(group.isPrivate) { it + restored }
                val keysWithoutMembers = trayKeysFor(group.isPrivate).filterNot { it in cleanIds.map(::tabKey) }
                val gk = groupKey(restored.id)
                val nextKeys = if (trayIndex >= 0) {
                    TabGroupTrayOrderOps.insertAtExactIndex(keysWithoutMembers, gk, trayIndex)
                } else if (gk !in keysWithoutMembers) {
                    keysWithoutMembers + gk
                } else {
                    keysWithoutMembers
                }
                setTrayOrderLocked(nextKeys, group.isPrivate)
            }
        }
    }

    fun addTabToGroup(groupId: String, tabId: String) {
        if (tabId.isBlank()) return
        synchronized(lock) {
            val isPrivTarget = privateGroups.any { it.id == groupId }
            val isNormTarget = normalGroups.any { it.id == groupId }
            if (!isPrivTarget && !isNormTarget) return

            setTrayOrderLocked(trayKeysFor(isPrivTarget).filterNot { it == tabKey(tabId) }, isPrivTarget)
            updateModeGroupsLocked(isPrivTarget) { list ->
                list.map { g ->
                    when {
                        g.id == groupId -> g.copy(tabIds = if (tabId in g.tabIds) g.tabIds else g.tabIds + tabId)
                        tabId in g.tabIds -> g.copy(tabIds = g.tabIds.filterNot { it == tabId })
                        else -> g
                    }
                }
            }
        }
    }

    fun mergeGroups(sourceGroupId: String, targetGroupId: String) {
        if (sourceGroupId.isBlank() || targetGroupId.isBlank() || sourceGroupId == targetGroupId) return
        synchronized(lock) {
            val isPriv = privateGroups.any { it.id == targetGroupId }
            val updated = TabGroupTrayOrderOps.mergeGroupsInList(
                list = modeGroupsFor(isPriv),
                sourceGroupId = sourceGroupId,
                targetGroupId = targetGroupId,
            ) ?: return
            setTrayOrderLocked(trayKeysFor(isPriv).filterNot { it == groupKey(sourceGroupId) }, isPriv)
            updateModeGroupsLocked(isPriv) { updated }
        }
    }

    fun addTabsToGroup(groupId: String, tabIds: List<String>) {
        tabIds.forEach { addTabToGroup(groupId, it) }
    }

    fun removeTabFromGroups(tabId: String) {
        synchronized(lock) {
            listOf(false, true).forEach { isPriv ->
                val target = modeGroupsFor(isPriv).firstOrNull { tabId in it.tabIds }
                if (target != null) {
                    TabGroupTrayOrderOps.insertTabKeyBesideGroupIfMissing(
                        currentKeys = trayKeysFor(isPriv),
                        groupId = target.id,
                        tabId = tabId,
                    )?.let { setTrayOrderLocked(it, isPriv) }
                    updateModeGroupsLocked(isPriv) { list ->
                        list.map { g -> if (tabId in g.tabIds) g.copy(tabIds = g.tabIds.filterNot { it == tabId }) else g }
                    }
                }
            }
        }
    }

    fun reorderGroupMembers(groupId: String, orderedMemberIds: List<String>) {
        synchronized(lock) {
            val clean = orderedMemberIds.distinct().filter { it.isNotBlank() }
            if (clean.isEmpty()) return
            updateGroupLocked(groupId) { it.copy(tabIds = clean) }
        }
    }

    fun reorderGroupsDirectory(orderedGroupIds: List<String>, isPrivate: Boolean) {
        synchronized(lock) {
            val idxMap = orderedGroupIds.withIndex().associate { (i, id) -> id to i }
            updateModeGroupsLocked(isPrivate) { list ->
                list.sortedBy { idxMap[it.id] ?: Int.MAX_VALUE }
            }
        }
    }

    fun renameAndRecolor(groupId: String, newName: String, newColorArgb: Long) {
        synchronized(lock) {
            updateGroupLocked(groupId) { g ->
                g.copy(name = newName.trim().ifBlank { g.name }, colorArgb = newColorArgb)
            }
        }
    }

    fun toggleCollapsed(groupId: String) {
        synchronized(lock) {
            updateGroupLocked(groupId) { it.copy(isCollapsed = !it.isCollapsed) }
        }
    }

    fun setCollapsed(groupId: String, collapsed: Boolean) {
        synchronized(lock) {
            updateGroupLocked(groupId) { it.copy(isCollapsed = collapsed) }
        }
    }

    private fun updateGroupLocked(groupId: String, transform: (TabGroup) -> TabGroup) {
        val isPriv = privateGroups.any { it.id == groupId }
        val isNorm = !isPriv && normalGroups.any { it.id == groupId }
        if (!isPriv && !isNorm) return
        updateModeGroupsLocked(isPriv) { list ->
            list.map { if (it.id == groupId) transform(it) else it }
        }
    }

    fun ungroup(groupId: String) {
        synchronized(lock) {
            val privTarget = privateGroups.firstOrNull { it.id == groupId }
            val isPriv = privTarget != null
            val target = privTarget ?: normalGroups.firstOrNull { it.id == groupId } ?: return
            val expanded = TabGroupTrayOrderOps.expandGroupIntoTray(trayKeysFor(isPriv), groupId, target.tabIds)
            setTrayOrderLocked(expanded, isPriv)
            updateModeGroupsLocked(isPriv) { list -> list.filterNot { it.id == groupId } }
        }
    }

    fun clearPrivateGroups() {
        synchronized(lock) {
            privateGroups = emptyList()
            _privateOrderFlow.value = emptyList()
            _privateTrayOrderFlow.value = emptyList()
            emitCombinedGroupsLocked()
        }
    }

    fun syncOrderWithTabs(tabIds: List<String>, isPrivate: Boolean) {
        synchronized(lock) {
            val current = if (isPrivate) _privateOrderFlow.value else _normalOrderFlow.value
            val next = TabGroupTrayOrderOps.syncTabOrder(current, tabIds)
            if (next != current) updateTabOrderLocked(next, isPrivate)

            val currentTray = trayKeysFor(isPrivate)
            val nextTray = TabGroupTrayOrderOps.syncTrayOrder(
                currentTray = currentTray,
                syncedTabOrder = next,
                validTabIds = tabIds.toSet(),
                modeGroups = modeGroupsFor(isPrivate),
            )
            if (nextTray != currentTray) setTrayOrderLocked(nextTray, isPrivate)
        }
    }

    fun moveTrayKey(fromKey: String, toKey: String, isPrivate: Boolean): Boolean {
        if (fromKey == toKey) return false
        synchronized(lock) {
            val list = trayKeysFor(isPrivate).toMutableList()
            val fromIdx = list.indexOf(fromKey)
            val toIdx = list.indexOf(toKey)
            if (fromIdx in list.indices && toIdx in list.indices && fromIdx != toIdx) {
                val moved = list.removeAt(fromIdx)
                list.add(toIdx, moved)
                setTrayOrderLocked(list, isPrivate)

                val singleIds = list.filter { it.startsWith("tab_") }.map { it.removePrefix("tab_") }
                val existing = if (isPrivate) _privateOrderFlow.value else _normalOrderFlow.value
                updateTabOrderLocked(existing.filterNot { it in singleIds } + singleIds, isPrivate)
                return true
            }
            return false
        }
    }

    fun setExactTrayOrder(orderedKeys: List<String>, isPrivate: Boolean) {
        synchronized(lock) {
            setTrayOrderLocked(orderedKeys.distinct().filter { it.isNotBlank() }, isPrivate)
        }
    }

    fun moveTabOrder(fromId: String, toId: String, isPrivate: Boolean) {
        moveTrayKey(tabKey(fromId), tabKey(toId), isPrivate)
    }

    fun setExactOrder(orderedIds: List<String>, isPrivate: Boolean) {
        val clean = orderedIds.distinct().filter { it.isNotBlank() }
        synchronized(lock) {
            updateTabOrderLocked(clean, isPrivate)
        }
    }

    fun insertTabAfter(newTabId: String, anchorTabId: String?, isPrivate: Boolean) {
        if (newTabId.isBlank()) return
        synchronized(lock) {
            val current = if (isPrivate) _privateOrderFlow.value else _normalOrderFlow.value
            updateTabOrderLocked(TabGroupTrayOrderOps.insertIdAfterAnchor(current, newTabId, anchorTabId), isPrivate)

            val anchorGroup = if (!anchorTabId.isNullOrBlank()) groupForTab(anchorTabId) else null
            val trayList = TabGroupTrayOrderOps.insertKeyAfterAnchor(
                currentTray = trayKeysFor(isPrivate),
                newTabId = newTabId,
                anchorTabId = anchorTabId,
                anchorGroup = anchorGroup,
            )
            setTrayOrderLocked(trayList, isPrivate)
        }
    }

    fun captureOrderSnapshot(tabId: String, isPrivate: Boolean): TabPositionSnapshot {
        synchronized(lock) {
            val orderList = if (isPrivate) _privateOrderFlow.value else _normalOrderFlow.value
            val orderIdx = orderList.indexOf(tabId)
            val grp = modeGroupsFor(isPrivate).firstOrNull { tabId in it.tabIds }
            val trayKeys = trayKeysFor(isPrivate)
            val trayIdx = if (grp != null) {
                trayKeys.indexOf(groupKey(grp.id))
            } else {
                trayKeys.indexOf(tabKey(tabId))
            }
            val groupMemberIdx = grp?.tabIds?.indexOf(tabId) ?: -1
            return TabPositionSnapshot(
                orderIndex = orderIdx,
                trayIndex = trayIdx,
                groupMemberIndex = groupMemberIdx,
            )
        }
    }

    fun restoreTabAtPosition(
        newTabId: String,
        isPrivate: Boolean,
        orderIndex: Int,
        trayIndex: Int,
    ) {
        if (newTabId.isBlank()) return
        synchronized(lock) {
            if (orderIndex >= 0) {
                val currentOrder = if (isPrivate) _privateOrderFlow.value else _normalOrderFlow.value
                updateTabOrderLocked(
                    TabGroupTrayOrderOps.insertAtExactIndex(currentOrder, newTabId, orderIndex),
                    isPrivate,
                )
            }
            if (trayIndex >= 0) {
                val currentTray = trayKeysFor(isPrivate)
                setTrayOrderLocked(
                    TabGroupTrayOrderOps.insertAtExactIndex(currentTray, tabKey(newTabId), trayIndex),
                    isPrivate,
                )
            }
        }
    }

    fun cleanupOrphanedTabs(validNormalTabIds: Set<String>, validPrivateTabIds: Set<String>? = null) {
        synchronized(lock) {
            val updatedNormal = TabGroupTrayOrderOps.pruneOrphanedGroups(normalGroups, validNormalTabIds)
            if (updatedNormal != normalGroups) {
                updateModeGroupsLocked(false) { updatedNormal }
            }
            if (validPrivateTabIds != null) {
                if (validPrivateTabIds.isEmpty()) {
                    if (privateGroups.isNotEmpty()) updateModeGroupsLocked(true) { emptyList() }
                    if (_privateTrayOrderFlow.value.isNotEmpty()) _privateTrayOrderFlow.value = emptyList()
                } else {
                    val updatedPriv = TabGroupTrayOrderOps.pruneOrphanedGroups(privateGroups, validPrivateTabIds)
                    if (updatedPriv != privateGroups) {
                        updateModeGroupsLocked(true) { updatedPriv }
                    }
                }
            }
        }
    }
}

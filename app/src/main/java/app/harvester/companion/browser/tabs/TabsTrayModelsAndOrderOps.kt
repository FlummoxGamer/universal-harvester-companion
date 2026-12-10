package app.harvester.companion.browser.tabs

import android.content.Context
import android.widget.Toast
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import mozilla.components.browser.state.state.TabSessionState
import org.json.JSONArray
import org.json.JSONObject

// --- Section: TabsTrayModels ---

internal enum class TraySection { NORMAL, PRIVATE, GROUPS }

internal sealed interface TrayItem {
    val key: String

    data class GroupCardItem(
        val group: TabGroup,
        val members: List<TabSessionState>
    ) : TrayItem {
        override val key: String get() = "grp_${group.id}"
    }

    data class SingleTabItem(
        val tab: TabSessionState
    ) : TrayItem {
        override val key: String get() = "tab_${tab.id}"
    }
}

internal data class CreateGroupDraft(
    val tabIds: List<String>,
    val isPrivate: Boolean,
    val editingGroup: TabGroup? = null
)

@Immutable
internal data class TabsTrayPalette(
    val isDark: Boolean,
    val isPrivateTheme: Boolean,
    val pageBg: Color,
    val chromeBg: Color,
    val cardBg: Color,
    val previewBg: Color,
    val headerFrostBg: Color,
    val accent: Color,
    val accentStrong: Color,
    val onAccent: Color,
    val onSurface: Color,
    val onSurfaceSubtle: Color,
    val subtleBorder: Color,
    val glassHighlight: Color,
)

internal val PrivateAccentColor = Color(0xFFA78BFA)
internal val PrivateAccentStrongColor = Color(0xFF7C3AED)
internal val PrivateObsidianBg = Color(0xFF090711)

@Composable
internal fun rememberTabsTrayPalette(
    isDark: Boolean,
    isPrivateSection: Boolean
): TabsTrayPalette {
    val scheme = MaterialTheme.colorScheme
    return if (isPrivateSection) {
        // Always Deep Obsidian + subtle violet stealth glow for Private Browsing
        TabsTrayPalette(
            isDark = true,
            isPrivateTheme = true,
            pageBg = PrivateObsidianBg,
            chromeBg = Color(0xEE140F24),
            cardBg = Color(0xFF140F24),
            previewBg = Color(0xFF0E0A1B),
            headerFrostBg = Color(0xFF18122B),
            accent = PrivateAccentColor,
            accentStrong = PrivateAccentStrongColor,
            onAccent = Color.White,
            onSurface = Color(0xFFF3EEFF),
            onSurfaceSubtle = Color(0xFFA89BC8),
            subtleBorder = PrivateAccentColor.copy(alpha = 0.24f),
            glassHighlight = Color(0xFFC4B5FD).copy(alpha = 0.14f),
        )
    } else {
        TabsTrayPalette(
            isDark = isDark,
            isPrivateTheme = false,
            pageBg = scheme.background,
            chromeBg = scheme.background.copy(alpha = 0.96f),
            cardBg = scheme.surface,
            previewBg = scheme.surfaceVariant,
            headerFrostBg = scheme.background,
            accent = scheme.primary,
            accentStrong = scheme.primary,
            onAccent = scheme.onPrimary,
            onSurface = scheme.onSurface,
            onSurfaceSubtle = scheme.onSurfaceVariant,
            subtleBorder = scheme.outline.copy(alpha = if (isDark) 0.22f else 0.16f),
            glassHighlight = if (isDark) Color.White.copy(alpha = 0.08f) else Color.White.copy(alpha = 0.65f),
        )
    }
}

@Immutable
data class TabsTrayActions(
    val onSelectTab: (String) -> Unit,
    val onCloseTab: (String) -> Unit,
    val onCloseTabsBatch: (tabIds: List<String>, label: String, isPrivate: Boolean) -> Unit,
    val onCloseAllTabs: (isPrivate: Boolean) -> Unit,
    val onNewTab: (isPrivate: Boolean) -> Unit,
    val onNewTabInGroup: (groupId: String, isPrivate: Boolean) -> Unit,
    val onDuplicateTab: (TabSessionState) -> Unit,
    val onTogglePinTab: (TabSessionState) -> Unit,
    val onToggleMuteTab: (TabSessionState) -> Unit,
    val onShareTabs: (List<String>) -> Unit,
    val onBookmarkTabs: (List<String>) -> Unit,
    val onCreateGroup: (name: String, colorArgb: Long, tabIds: List<String>, isPrivate: Boolean) -> Unit,
    val onAddTabsToGroup: (groupId: String, tabIds: List<String>) -> Unit,
    val onMergeGroups: (sourceGroupId: String, targetGroupId: String) -> Unit,
    val onRemoveTabFromGroup: (String) -> Unit,
    val onRenameGroup: (groupId: String, name: String, colorArgb: Long) -> Unit,
    val onUngroup: (groupId: String) -> Unit,
    val onCloseGroupTabs: (group: TabGroup) -> Unit,
    val onAutoGroupByDomain: (isPrivate: Boolean) -> Unit,
    val onReorderGroupMembers: (groupId: String, orderedTabIds: List<String>) -> Unit,
    val onReorderGroupsDirectory: (orderedGroupIds: List<String>, isPrivate: Boolean) -> Unit,
    val onUndoClose: () -> Unit,
    val onRestoreRecentlyClosed: (ClosedTabRecord) -> Unit,
    val onRestoreAllRecentlyClosed: () -> Unit,
    val onClearRecentlyClosed: () -> Unit,
    val onUnlockPrivate: () -> Unit,
    val onPrivateSectionVisible: (Boolean) -> Unit,
    val onPrivateSecurePrefChanged: (Boolean) -> Unit,
    val onOpenTabSettings: () -> Unit,
    val onDismiss: () -> Unit
)

// --- Section: TabsTrayAutoGrouper ---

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

// --- Section: TabGroupPersistence ---

internal object TabGroupPersistence {

    private const val PREFS_NAME = "uh_tab_groups"
    private const val KEY_GROUPS = "groups_json"
    private const val KEY_NORMAL_ORDER = "normal_tab_order_json"
    private const val KEY_NORMAL_TRAY_KEYS = "normal_tray_keys_json"

    fun readGroups(ctx: Context, defaultColor: Long): List<TabGroup> {
        val raw = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_GROUPS, null) ?: return emptyList()
        try {
            val arr = JSONArray(raw)
            val list = mutableListOf<TabGroup>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("id")
                val name = obj.optString("name").ifBlank { "Group" }
                val color = obj.optLong("colorArgb", defaultColor)
                val collapsed = obj.optBoolean("isCollapsed", false)
                val createdAt = obj.optLong("createdAt", System.currentTimeMillis())
                val idsJson = obj.optJSONArray("tabIds")
                val tabIds = mutableListOf<String>()
                if (idsJson != null) {
                    for (j in 0 until idsJson.length()) {
                        val tid = idsJson.optString(j)
                        if (tid.isNotBlank()) tabIds.add(tid)
                    }
                }
                if (id.isNotBlank() && tabIds.isNotEmpty()) {
                    list.add(
                        TabGroup(
                            id = id,
                            name = name,
                            colorArgb = color,
                            isPrivate = false,
                            isCollapsed = collapsed,
                            tabIds = tabIds,
                            createdAt = createdAt
                        )
                    )
                }
            }
            return list
        } catch (_: Exception) {
            return emptyList()
        }
    }

    fun readNormalOrder(ctx: Context): List<String> = readStringList(ctx, KEY_NORMAL_ORDER)

    fun readNormalTrayKeys(ctx: Context): List<String> = readStringList(ctx, KEY_NORMAL_TRAY_KEYS)

    fun writeGroups(ctx: Context, groups: List<TabGroup>) {
        val arr = JSONArray()
        for (g in groups) {
            val obj = JSONObject().apply {
                put("id", g.id)
                put("name", g.name)
                put("colorArgb", g.colorArgb)
                put("isCollapsed", g.isCollapsed)
                put("createdAt", g.createdAt)
                put("tabIds", JSONArray(g.tabIds))
            }
            arr.put(obj)
        }
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_GROUPS, arr.toString())
            .apply()
    }

    fun writeNormalOrder(ctx: Context, order: List<String>) {
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_NORMAL_ORDER, JSONArray(order).toString())
            .apply()
    }

    fun writeNormalTrayKeys(ctx: Context, keys: List<String>) {
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_NORMAL_TRAY_KEYS, JSONArray(keys).toString())
            .apply()
    }

    private fun readStringList(ctx: Context, key: String): List<String> {
        val raw = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(key, null) ?: return emptyList()
        try {
            val arr = JSONArray(raw)
            val list = mutableListOf<String>()
            for (i in 0 until arr.length()) {
                val id = arr.optString(i)
                if (id.isNotBlank()) list.add(id)
            }
            return list
        } catch (_: Exception) {
            return emptyList()
        }
    }
}

// --- Section: TabGroupTrayOrderOps ---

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

package app.harvester.companion.privacy

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import java.net.URI

/**
 * Manages filter list & category toggles, custom filter list subscriptions,
 * and custom user rules on behalf of [UhShieldEngine].
 */
internal class UhShieldListCoordinator(
    private val stateFlow: MutableStateFlow<UhShieldEngine.State>,
    private val listSyncManager: UhShieldListSyncManager,
) {

    fun setCategoryEnabled(ctx: Context, categoryId: String, enabled: Boolean) {
        val cat = UhShieldCatalog.FILTER_CATEGORIES.firstOrNull { it.id == categoryId } ?: return
        val currentEnabled = UhShieldStorage.getEnabledListIds(ctx).toMutableSet()
        if (enabled) currentEnabled.addAll(cat.listIds) else currentEnabled.removeAll(cat.listIds.toSet())
        UhShieldStorage.prefs(ctx).edit().putStringSet(UhShieldStorage.KEY_ENABLED_LISTS, currentEnabled).apply()

        stateFlow.update { st ->
            val updatedLists = st.lists.map {
                if (it.def.id in cat.listIds) it.copy(enabled = enabled) else it
            }
            st.copy(
                lists = updatedLists,
                categories = listSyncManager.buildCategoryStatuses(updatedLists),
                totalCompiledRules = listSyncManager.estimateActiveRules(updatedLists, st.customUserRules),
            )
        }
        listSyncManager.scheduleDebouncedRecompile(ctx, listsToEnsureDownloaded = if (enabled) cat.listIds else emptyList())
    }

    fun setListEnabled(ctx: Context, listId: String, enabled: Boolean) {
        val currentEnabled = UhShieldStorage.getEnabledListIds(ctx).toMutableSet()
        if (enabled) currentEnabled.add(listId) else currentEnabled.remove(listId)
        UhShieldStorage.prefs(ctx).edit().putStringSet(UhShieldStorage.KEY_ENABLED_LISTS, currentEnabled).apply()

        stateFlow.update { st ->
            val updatedLists = st.lists.map {
                if (it.def.id == listId) it.copy(enabled = enabled) else it
            }
            st.copy(
                lists = updatedLists,
                categories = listSyncManager.buildCategoryStatuses(updatedLists),
                totalCompiledRules = listSyncManager.estimateActiveRules(updatedLists, st.customUserRules),
            )
        }
        listSyncManager.scheduleDebouncedRecompile(ctx, listsToEnsureDownloaded = if (enabled) listOf(listId) else emptyList())
    }

    fun addCustomFilterList(ctx: Context, name: String, url: String): Boolean {
        val cleanUrl = url.trim()
        if (!cleanUrl.startsWith("https://") && !cleanUrl.startsWith("http://")) return false
        val cleanName = name.trim().ifBlank {
            try { URI(cleanUrl).host?.removePrefix("www.") ?: "Custom List" } catch (_: Exception) { "Custom List" }
        }
        val id = "custom_${System.currentTimeMillis()}"
        val customs = UhShieldStorage.loadCustomListDefs(ctx).toMutableList()
        if (customs.any { it.url.equals(cleanUrl, ignoreCase = true) }) return false
        customs.add(
            FilterListDef(
                id = id,
                name = cleanName,
                description = cleanUrl,
                url = cleanUrl,
                tier = FilterPackTier.CUSTOM,
                defaultEnabled = true,
                isTrackerList = false,
            )
        )
        UhShieldStorage.saveCustomListDefs(ctx, customs)

        val enabledSet = UhShieldStorage.getEnabledListIds(ctx).toMutableSet()
        enabledSet.add(id)
        UhShieldStorage.prefs(ctx).edit().putStringSet(UhShieldStorage.KEY_ENABLED_LISTS, enabledSet).apply()

        val statuses = UhShieldStorage.loadListStatuses(ctx)
        stateFlow.update {
            it.copy(
                lists = statuses,
                categories = listSyncManager.buildCategoryStatuses(statuses),
                totalCompiledRules = listSyncManager.estimateActiveRules(statuses, it.customUserRules),
            )
        }
        listSyncManager.scheduleDebouncedRecompile(ctx, listsToEnsureDownloaded = listOf(id))
        return true
    }

    fun removeCustomFilterList(ctx: Context, listId: String) {
        val customs = UhShieldStorage.loadCustomListDefs(ctx).filterNot { it.id == listId }
        UhShieldStorage.saveCustomListDefs(ctx, customs)
        listSyncManager.invalidateParsedList(listId)
        UhShieldStorage.listCacheFile(ctx, listId).delete()
        val enabledSet = UhShieldStorage.getEnabledListIds(ctx) - listId
        UhShieldStorage.prefs(ctx).edit().putStringSet(UhShieldStorage.KEY_ENABLED_LISTS, enabledSet).apply()
        val statuses = UhShieldStorage.loadListStatuses(ctx)
        stateFlow.update {
            it.copy(
                lists = statuses,
                categories = listSyncManager.buildCategoryStatuses(statuses),
                totalCompiledRules = listSyncManager.estimateActiveRules(statuses, it.customUserRules),
            )
        }
        listSyncManager.scheduleDebouncedRecompile(ctx)
    }

    fun saveCustomUserRules(ctx: Context, rulesText: String) {
        UhShieldStorage.prefs(ctx).edit().putString(UhShieldStorage.KEY_CUSTOM_RULES, rulesText).apply()
        stateFlow.update {
            it.copy(
                customUserRules = rulesText,
                totalCompiledRules = listSyncManager.estimateActiveRules(it.lists, rulesText),
            )
        }
        listSyncManager.scheduleDebouncedRecompile(ctx)
    }

    fun appendCustomRule(ctx: Context, ruleLine: String): Boolean {
        val clean = ruleLine.trim()
        if (clean.length < 4 || clean.length > 320) return false
        val current = stateFlow.value.customUserRules
        val existingLines = current.lineSequence().map { it.trim() }.toSet()
        if (clean in existingLines) return false
        val updated = if (current.isBlank()) clean else "${current.trimEnd()}\n$clean"
        saveCustomUserRules(ctx, updated)
        return true
    }
}

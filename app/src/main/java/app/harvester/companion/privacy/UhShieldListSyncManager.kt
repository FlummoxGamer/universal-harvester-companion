package app.harvester.companion.privacy

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import app.harvester.companion.UHLog
import app.harvester.companion.core.network.UhHttpClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.Request
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Handles filter list downloading, disk caching, in-memory per-list compiled cache,
 * periodic WorkManager scheduling, and debounced rule recompilation.
 */
internal class UhShieldListSyncManager(
    private val scope: CoroutineScope,
    private val stateFlow: MutableStateFlow<UhShieldEngine.State>,
    private val onCompiledUpdated: () -> Unit,
) {
    companion object {
        private const val WORK_NAME = "uh_shield_filter_sync"
    }

    @Volatile
    private var recompileJob: Job? = null

    private val parsedListCache = ConcurrentHashMap<String, UhAdblockRuleCompiler.CompiledFilterSet>()

    @Volatile
    var compiledSet: UhAdblockRuleCompiler.CompiledFilterSet = UhAdblockRuleCompiler.CompiledFilterSet.EMPTY
        private set

    fun seedBootstrapIfEnabled(enabledIds: Set<String>) {
        if (enabledIds.isNotEmpty()) {
            compiledSet = UhShieldBootstrapRules.buildBootstrapFilterSet()
        }
    }

    fun invalidateParsedList(listId: String) {
        parsedListCache.remove(listId)
    }

    fun schedulePeriodicSync(ctx: Context) {
        try {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val req = PeriodicWorkRequestBuilder<UhShieldUpdateWorker>(24, TimeUnit.HOURS)
                .setConstraints(constraints)
                .build()
            WorkManager.getInstance(ctx).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                req,
            )
        } catch (e: Exception) {
            UHLog.w("shield", "Failed scheduling periodic filter sync: ${e.message}")
        }
    }

    fun scheduleDebouncedRecompile(ctx: Context, listsToEnsureDownloaded: List<String> = emptyList()) {
        recompileJob?.cancel()
        recompileJob = scope.launch {
            delay(160L)
            if (listsToEnsureDownloaded.isNotEmpty()) {
                val missing = listsToEnsureDownloaded.filter { id ->
                    val file = UhShieldStorage.listCacheFile(ctx, id)
                    !file.exists() || file.length() < 64L
                }
                if (missing.isNotEmpty()) {
                    stateFlow.update { it.copy(isSyncing = true) }
                    try {
                        for (id in missing) {
                            syncSingleList(ctx, id)
                        }
                    } finally {
                        stateFlow.update { it.copy(isSyncing = false) }
                    }
                }
            }
            recompileFromDisk(ctx)
        }
    }

    suspend fun syncEnabledListsSuspend(ctx: Context): Boolean {
        if (stateFlow.value.isSyncing) return true
        stateFlow.update { it.copy(isSyncing = true, lastSyncError = null) }
        val failedFeeds = mutableListOf<String>()
        try {
            val enabledIds = UhShieldStorage.getEnabledListIds(ctx)
            val allDefs = UhShieldCatalog.BUILT_IN_LISTS + UhShieldStorage.loadCustomListDefs(ctx)
            val targets = allDefs.filter { it.id in enabledIds }
            for (def in targets) {
                val err = syncSingleList(ctx, def.id)
                if (err != null) {
                    failedFeeds.add("${def.name} ($err)")
                }
            }
            val now = System.currentTimeMillis()
            UhShieldStorage.prefs(ctx).edit().putLong(UhShieldStorage.KEY_LAST_SYNC_MS, now).apply()
            recompileFromDisk(ctx)
            val statuses = UhShieldStorage.loadListStatuses(ctx)
            val errorSummary = when {
                failedFeeds.isEmpty() -> null
                failedFeeds.size == 1 -> failedFeeds.first()
                else -> "${failedFeeds.first()} +${failedFeeds.size - 1} more"
            }
            stateFlow.update {
                it.copy(
                    isSyncing = false,
                    lastSyncMs = now,
                    lastSyncError = errorSummary,
                    lists = statuses,
                    categories = buildCategoryStatuses(statuses),
                )
            }
            return failedFeeds.isEmpty()
        } catch (ce: CancellationException) {
            stateFlow.update { it.copy(isSyncing = false) }
            throw ce
        } catch (e: Exception) {
            UHLog.w("shield", "Filter list sync error: ${e.message}")
            stateFlow.update { it.copy(isSyncing = false, lastSyncError = e.message ?: "Sync failed") }
            return false
        }
    }

    private fun syncSingleList(ctx: Context, listId: String): String? {
        val allDefs = UhShieldCatalog.BUILT_IN_LISTS + UhShieldStorage.loadCustomListDefs(ctx)
        val def = allDefs.firstOrNull { it.id == listId } ?: return null
        val candidates = (listOf(def.url) + def.fallbackUrls).filter { it.startsWith("https://") }.distinct()
        var lastErr = "Empty response"

        for (candidateUrl in candidates) {
            try {
                val req = Request.Builder()
                    .url(candidateUrl)
                    .header("User-Agent", UhHttpClient.DEFAULT_USER_AGENT)
                    .header("Accept", "text/plain, */*;q=0.8")
                    .build()
                UhHttpClient.client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        lastErr = "HTTP ${resp.code}"
                        return@use
                    }
                    val body = resp.body?.string().orEmpty()
                    val count = if (body.length >= 32) UhShieldStorage.countEffectiveRules(body) else 0
                    if (body.length < 32 || count <= 0) {
                        lastErr = "Empty response"
                        return@use
                    }
                    val out = UhShieldStorage.listCacheFile(ctx, listId)
                    out.parentFile?.mkdirs()
                    val tmp = java.io.File(out.parentFile, "${out.name}.tmp")
                    tmp.writeText(body)
                    if (!tmp.renameTo(out)) {
                        out.writeText(body)
                        tmp.delete()
                    }
                    parsedListCache.remove(listId)
                    UhShieldStorage.saveListMeta(ctx, listId, count, System.currentTimeMillis(), null)
                    return null
                }
            } catch (e: Exception) {
                lastErr = e.message?.take(50) ?: "Network error"
            }
        }

        // Preserve any previously cached rules & rule counts instead of wiping to zero on transient failures
        UhShieldStorage.saveListMetaErrorPreservingCount(ctx, listId, lastErr)
        UHLog.w("shield", "Feed ${def.id} failed all ${candidates.size} mirror(s): $lastErr")
        return lastErr
    }

    fun buildCategoryStatuses(statuses: List<FilterListStatus>): List<FilterCategoryStatus> {
        val byId = statuses.associateBy { it.def.id }
        return UhShieldCatalog.FILTER_CATEGORIES.map { cat ->
            val members = cat.listIds.mapNotNull { byId[it] }
            val enabled = members.any { it.enabled }
            val rules = members.sumOf { st ->
                val cached = parsedListCache[st.def.id]?.totalRules ?: 0
                if (cached > 0) cached else st.ruleCount
            }
            FilterCategoryStatus(def = cat, enabled = enabled, ruleCount = rules)
        }
    }

    fun estimateActiveRules(
        statuses: List<FilterListStatus>,
        customRules: String,
        fallbackBootstrapCount: Int = 0,
    ): Int {
        val enabled = statuses.filter { it.enabled }
        val customCount = if (customRules.isBlank()) 0 else customRules.lineSequence().count {
            val t = it.trim()
            t.length >= 3 && !t.startsWith("!") && !(t.startsWith("#") && !t.startsWith("##") && !t.startsWith("#@#") && !t.startsWith("#?#"))
        }
        if (enabled.isEmpty() && customCount == 0) return 0
        var sum = 0
        for (st in enabled) {
            val cached = parsedListCache[st.def.id]?.totalRules ?: 0
            sum += if (cached > 0) cached else st.ruleCount
        }
        if (sum == 0 && enabled.isNotEmpty()) {
            sum = if (fallbackBootstrapCount > 0) fallbackBootstrapCount else UhShieldBootstrapRules.fallbackRuleCount
        }
        return sum + customCount
    }

    fun recompileFromDisk(ctx: Context) {
        val enabledIds = UhShieldStorage.getEnabledListIds(ctx)
        val customRules = UhShieldStorage.prefs(ctx).getString(UhShieldStorage.KEY_CUSTOM_RULES, "") ?: ""

        if (enabledIds.isEmpty() && customRules.isBlank()) {
            compiledSet = UhAdblockRuleCompiler.CompiledFilterSet.EMPTY
            val statuses = UhShieldStorage.loadListStatuses(ctx)
            stateFlow.update {
                it.copy(
                    totalCompiledRules = 0,
                    lists = statuses,
                    categories = buildCategoryStatuses(statuses),
                )
            }
            onCompiledUpdated()
            return
        }

        val allDefs = UhShieldCatalog.BUILT_IN_LISTS + UhShieldStorage.loadCustomListDefs(ctx)
        val setsToMerge = ArrayList<UhAdblockRuleCompiler.CompiledFilterSet>(enabledIds.size + 1)
        var parsedAnyDiskList = false

        for (def in allDefs) {
            if (def.id !in enabledIds) continue
            val cached = parsedListCache[def.id]
            if (cached != null) {
                setsToMerge.add(cached)
                parsedAnyDiskList = true
                continue
            }
            val file = UhShieldStorage.listCacheFile(ctx, def.id)
            if (!file.exists() || file.length() < 32L) continue
            try {
                val singleBuilder = UhAdblockRuleCompiler.Builder()
                file.bufferedReader().useLines { lines ->
                    UhAdblockRuleCompiler.parseLines(
                        lines = lines,
                        isTrackerList = def.isTrackerList,
                        builder = singleBuilder,
                    )
                }
                val singleCompiled = singleBuilder.build()
                parsedListCache[def.id] = singleCompiled
                setsToMerge.add(singleCompiled)
                parsedAnyDiskList = true
            } catch (e: Exception) {
                UHLog.w("shield", "Failed parsing cached list ${def.id}: ${e.message}")
            }
        }

        // Only apply offline bootstrap when lists are enabled but none are cached on disk yet.
        if (enabledIds.isNotEmpty() && !parsedAnyDiskList) {
            setsToMerge.add(UhShieldBootstrapRules.buildBootstrapFilterSet())
        }

        if (customRules.isNotBlank()) {
            val customBuilder = UhAdblockRuleCompiler.Builder()
            UhAdblockRuleCompiler.parseLines(
                lines = customRules.lineSequence(),
                isTrackerList = false,
                builder = customBuilder,
            )
            setsToMerge.add(customBuilder.build())
        }

        val compiled = UhAdblockRuleCompiler.mergeSets(setsToMerge)
        compiledSet = compiled

        val statuses = UhShieldStorage.loadListStatuses(ctx)
        stateFlow.update {
            it.copy(
                totalCompiledRules = compiled.totalRules,
                lists = statuses,
                categories = buildCategoryStatuses(statuses),
            )
        }
        onCompiledUpdated()
    }
}

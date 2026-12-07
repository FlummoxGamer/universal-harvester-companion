package app.harvester.companion.core.lifecycle

import android.app.Application
import android.os.Looper
import app.harvester.companion.UHLog
import app.harvester.companion.browser.tabs.TabGroupStore
import app.harvester.companion.browser.tabs.TabMetaStore
import app.harvester.companion.browser.tabs.TabPreviewCache
import app.harvester.companion.components.Components
import coil.Coil
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mozilla.components.browser.session.storage.SessionStorage
import mozilla.components.browser.state.action.EngineAction
import mozilla.components.browser.state.action.TabListAction

/**
 * Handles non-blocking session restore, periodic autosave, and deadlock-free task-removal persistence.
 */
internal class SessionSnapshotManager(
    private val app: Application,
    private val components: Components,
    private val sessionStorage: SessionStorage,
    private val scope: CoroutineScope,
    private val isSleepingProvider: () -> Boolean,
    private val setGeckoActive: (mozilla.components.concept.engine.EngineSession?, Boolean) -> Unit,
) {
    companion object {
        private const val AUTOSAVE_INTERVAL_MS = 30_000L
    }

    @Volatile
    private var didRestore = false
    @Volatile
    var isRestoring: Boolean = false
        private set
    private var autoSaveJob: Job? = null

    fun restoreIfNeeded() {
        if (didRestore) return
        didRestore = true
        isRestoring = true
        scope.launch(Dispatchers.IO) {
            try {
                if (components.store.state.tabs.isEmpty()) {
                    val recovered = sessionStorage.restore()
                    if (recovered != null && recovered.tabs.isNotEmpty()) {
                        val normalTabs = recovered.tabs.filter { !it.state.private }
                        if (normalTabs.isNotEmpty()) {
                            val validIds = normalTabs.map { it.state.id }.toSet()
                            val selectedId = recovered.selectedTabId?.takeIf { it in validIds }
                                ?: normalTabs.lastOrNull()?.state?.id
                            withContext(Dispatchers.Main) {
                                if (components.store.state.tabs.isEmpty()) {
                                    components.store.dispatch(
                                        TabListAction.RestoreAction(
                                            tabs = normalTabs,
                                            selectedTabId = selectedId,
                                            restoreLocation = TabListAction.RestoreAction.RestoreLocation.BEGINNING,
                                            tabPartitions = emptyMap(),
                                        )
                                    )
                                    TabGroupStore.cleanupOrphanedTabs(validIds)
                                    TabMetaStore.prunePinned(validIds)
                                    TabPreviewCache.pruneToValidIds(validIds)
                                }
                            }
                        } else {
                            TabGroupStore.cleanupOrphanedTabs(emptySet())
                            TabMetaStore.prunePinned(emptySet())
                            TabPreviewCache.clear()
                        }
                    }
                }
            } catch (e: Exception) {
                UHLog.throwable("lifecycle_warn", "Failed restoring session snapshot", e)
            } finally {
                isRestoring = false
            }
        }
    }

    fun startAutoSaveLoop() {
        autoSaveJob?.cancel()
        autoSaveJob = scope.launch(Dispatchers.IO) {
            while (isActive) {
                delay(AUTOSAVE_INTERVAL_MS)
                if (!isSleepingProvider() && components.store.state.tabs.any { !it.content.private }) {
                    saveNormalSnapshot(flushEngine = false)
                }
            }
        }
    }

    fun persistNow() {
        scope.launch(Dispatchers.IO) {
            saveNormalSnapshot(flushEngine = true)
        }
    }

    /**
     * Deadlock-free task teardown: performs store/engine dispatches directly when invoked on Main
     * (never calling runBlocking(Dispatchers.Main)) and persists the snapshot asynchronously on IO.
     */
    fun onTaskRemoved() {
        try {
            val performMainCleanup = {
                val state = components.store.state
                val hasPrivate = state.tabs.any { it.content.private }
                if (hasPrivate) {
                    components.store.dispatch(TabListAction.RemoveAllPrivateTabsAction)
                    runCatching {
                        components.runtime.storageController.clearDataForSessionContext("private")
                    }
                }
                val normalTabs = components.store.state.tabs.filter { !it.content.private }
                normalTabs.forEach { tab ->
                    setGeckoActive(tab.engineState.engineSession, false)
                    if (tab.engineState.engineSession != null) {
                        components.store.dispatch(EngineAction.FlushEngineSessionStateAction(tab.id))
                    }
                }
                val validIds = normalTabs.map { it.id }.toSet()
                TabGroupStore.cleanupOrphanedTabs(validIds)
                TabPreviewCache.pruneToValidIds(validIds)
            }

            if (Looper.myLooper() == Looper.getMainLooper()) {
                performMainCleanup()
            } else {
                scope.launch(Dispatchers.Main.immediate) { performMainCleanup() }
            }

            val snapshotState = components.store.state.copy(
                tabs = components.store.state.tabs.filter { !it.content.private },
                selectedTabId = components.store.state.selectedTabId?.takeIf { sid ->
                    components.store.state.tabs.any { it.id == sid && !it.content.private }
                } ?: components.store.state.tabs.lastOrNull { !it.content.private }?.id
            )

            scope.launch(Dispatchers.IO + NonCancellable) {
                runCatching { sessionStorage.save(snapshotState) }
                withContext(Dispatchers.Main) {
                    components.store.state.tabs.forEach { tab ->
                        if (tab.engineState.engineSession != null) {
                            components.store.dispatch(EngineAction.SuspendEngineSessionAction(tab.id))
                        }
                    }
                    TabPreviewCache.trimMemory()
                    runCatching { Coil.imageLoader(app).memoryCache?.clear() }
                }
            }
        } catch (e: Exception) {
            UHLog.w("lifecycle_warn", "onTaskRemoved cleanup issue: ${e.message}")
        }
    }

    suspend fun saveNormalSnapshot(flushEngine: Boolean) {
        try {
            val state = components.store.state
            val normalTabs = state.tabs.filter { !it.content.private }
            if (flushEngine && normalTabs.isNotEmpty()) {
                withContext(Dispatchers.Main) {
                    normalTabs.forEach { tab ->
                        if (tab.engineState.engineSession != null) {
                            components.store.dispatch(EngineAction.FlushEngineSessionStateAction(tab.id))
                        }
                    }
                }
                delay(180L)
            }
            val latest = components.store.state
            val normalOnlyState = latest.copy(
                tabs = latest.tabs.filter { !it.content.private },
                selectedTabId = latest.selectedTabId?.takeIf { sid ->
                    latest.tabs.any { it.id == sid && !it.content.private }
                } ?: latest.tabs.lastOrNull { !it.content.private }?.id
            )
            sessionStorage.save(normalOnlyState)
            TabGroupStore.cleanupOrphanedTabs(normalTabs.map { it.id }.toSet())
        } catch (e: Exception) {
            UHLog.w("lifecycle_warn", "Session snapshot save skipped: ${e.message}")
        }
    }
}

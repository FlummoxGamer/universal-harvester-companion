package app.harvester.companion.core.lifecycle

import android.app.Activity
import android.app.Application
import android.content.ComponentCallbacks2
import android.content.res.Configuration
import android.os.Bundle
import android.os.Looper
import app.harvester.companion.SessionRecorder
import app.harvester.companion.SessionService
import app.harvester.companion.SettingsPrefs
import app.harvester.companion.UHLog
import app.harvester.companion.browser.tabs.ClosedTabRecord
import app.harvester.companion.browser.tabs.PrivateLockManager
import app.harvester.companion.browser.tabs.TabGroupStore
import app.harvester.companion.browser.tabs.TabHistoryStore
import app.harvester.companion.browser.tabs.TabMetaStore
import app.harvester.companion.browser.tabs.TabPreviewCache
import app.harvester.companion.components.Components
import coil.Coil
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mozilla.components.browser.session.storage.SessionStorage
import mozilla.components.browser.state.action.EngineAction
import mozilla.components.browser.state.action.TabListAction

// --- Section: TabLifecycleAutomations ---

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

// --- Section: AppSleepManager ---

/**
 * Slim application lifecycle host delegating session persistence, tab sleep/memory trimming,
 * and tab automation rules to focused modules.
 */
object AppSleepManager : Application.ActivityLifecycleCallbacks, ComponentCallbacks2 {

    private val initialized = AtomicBoolean(false)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private lateinit var app: Application
    private lateinit var components: Components
    private lateinit var snapshotManager: SessionSnapshotManager
    private lateinit var sleepController: TabSleepController
    private lateinit var automations: TabLifecycleAutomations

    @Volatile
    private var startedActivities = 0

    fun init(application: Application, appComponents: Components, initialStartedActivities: Int = 0) {
        if (!initialized.compareAndSet(false, true)) return
        app = application
        components = appComponents
        startedActivities = initialStartedActivities.coerceAtLeast(0)

        val sessionStorage = SessionStorage(application, appComponents.engine)
        TabPreviewCache.init(application)
        TabGroupStore.init(application)
        TabHistoryStore.init(application)
        TabMetaStore.init(application)

        automations = TabLifecycleAutomations(application, appComponents, scope)

        var controllerRef: TabSleepController? = null
        snapshotManager = SessionSnapshotManager(
            app = application,
            components = appComponents,
            sessionStorage = sessionStorage,
            scope = scope,
            isSleepingProvider = { controllerRef?.isSleeping == true },
            setGeckoActive = { session, active -> controllerRef?.setGeckoSessionActive(session, active) },
        )
        sleepController = TabSleepController(
            app = application,
            components = appComponents,
            scope = scope,
            snapshotManager = snapshotManager,
            onWakeAutomations = { automations.sweepAutoCloseOldTabs() },
        ).also { controllerRef = it }

        application.registerActivityLifecycleCallbacks(this)
        application.registerComponentCallbacks(this)

        sleepController.startProcessKillObserver()
        snapshotManager.restoreIfNeeded()
        automations.startAutoGroupChildTabObserver()
        snapshotManager.startAutoSaveLoop()

        if (startedActivities > 0) {
            sleepController.wakeFromSleepMode()
        }
    }

    fun isRestoringSnapshot(): Boolean {
        return initialized.get() && snapshotManager.isRestoring
    }

    fun peekTabNeedsRecovery(tabId: String): Boolean {
        return initialized.get() && sleepController.peekTabNeedsRecovery(tabId)
    }

    fun consumeTabNeedsRecovery(tabId: String): Boolean {
        return initialized.get() && sleepController.consumeTabNeedsRecovery(tabId)
    }

    fun clearTabNeedsRecovery(tabId: String) {
        if (!initialized.get()) return
        sleepController.clearTabNeedsRecovery(tabId)
    }

    fun ensureSelectedTabAwake() {
        if (!initialized.get()) return
        sleepController.ensureSelectedTabAwake()
    }

    fun persistNow() {
        if (!initialized.get()) return
        snapshotManager.persistNow()
    }

    fun onTaskRemoved() {
        if (!initialized.get()) return
        snapshotManager.onTaskRemoved()
    }

    override fun onActivityStarted(activity: Activity) {
        val prev = startedActivities
        startedActivities = prev + 1
        if (initialized.get()) {
            if (prev == 0) {
                sleepController.wakeFromSleepMode()
            }
        }
    }

    override fun onActivityStopped(activity: Activity) {
        val next = (startedActivities - 1).coerceAtLeast(0)
        startedActivities = next
        if (next == 0 && initialized.get()) {
            val state = components.store.state
            val hasTabs = state.tabs.isNotEmpty()
            val hasPrivateTabs = state.tabs.any { it.content.private }
            PrivateLockManager.onAppBackgrounded(app, hasPrivateTabs)
            SessionService.startOrUpdate(
                context = app,
                isSleeping = false,
                hasTabs = hasTabs,
                isForeground = false,
            )
            scope.launch(Dispatchers.IO) {
                snapshotManager.saveNormalSnapshot(flushEngine = true)
            }
            sleepController.scheduleSleepIfEnabled { startedActivities }
        }
    }

    override fun onTrimMemory(level: Int) {
        if (!initialized.get()) return
        sleepController.handleTrimMemory(level, startedActivities)
    }

    @Deprecated("Deprecated in Java")
    override fun onLowMemory() {
        onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {}
    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
    override fun onActivityResumed(activity: Activity) {
        if (initialized.get()) {
            sleepController.ensureSelectedTabAwake()
        }
    }
    override fun onActivityPaused(activity: Activity) {
        if (SessionRecorder.isActive()) {
            runCatching { SessionRecorder.save(app) }
        }
    }
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
    override fun onActivityDestroyed(activity: Activity) {}
}

// --- Section: SessionSnapshotManager ---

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
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            UHLog.w("lifecycle_warn", "Session snapshot save skipped: ${e.message}")
        }
    }
}

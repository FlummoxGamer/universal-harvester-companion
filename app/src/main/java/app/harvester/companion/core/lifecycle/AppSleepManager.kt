package app.harvester.companion.core.lifecycle

import android.app.Activity
import android.app.Application
import android.content.ComponentCallbacks2
import android.content.res.Configuration
import android.os.Bundle
import app.harvester.companion.SessionRecorder
import app.harvester.companion.SessionService
import app.harvester.companion.browser.tabs.PrivateLockManager
import app.harvester.companion.browser.tabs.TabGroupStore
import app.harvester.companion.browser.tabs.TabHistoryStore
import app.harvester.companion.browser.tabs.TabMetaStore
import app.harvester.companion.browser.tabs.TabPreviewCache
import app.harvester.companion.components.Components
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import mozilla.components.browser.session.storage.SessionStorage
import java.util.concurrent.atomic.AtomicBoolean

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
            } else {
                sleepController.ensureSelectedTabAwake()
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

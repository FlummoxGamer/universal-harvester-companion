package app.harvester.companion.core.lifecycle

import android.app.Application
import android.content.ComponentCallbacks2
import android.os.Build
import android.os.SystemClock
import app.harvester.companion.GeckoWebExtensionBridge
import app.harvester.companion.SessionService
import app.harvester.companion.SettingsPrefs
import app.harvester.companion.UHLog
import app.harvester.companion.browser.tabs.TabPreviewCache
import app.harvester.companion.components.Components
import coil.Coil
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mozilla.components.browser.engine.gecko.GeckoEngineSession
import mozilla.components.browser.state.action.EngineAction
import mozilla.components.concept.engine.EngineSession
import java.util.IdentityHashMap
import java.util.concurrent.ConcurrentHashMap

/**
 * Manages background tab sleep timers, Gecko session activation, memory-pressure trimming,
 * and application-wide child-process kill tracking while the UI is backgrounded.
 */
internal class TabSleepController(
    private val app: Application,
    private val components: Components,
    private val scope: CoroutineScope,
    private val snapshotManager: SessionSnapshotManager,
    private val onWakeAutomations: () -> Unit,
) {
    companion object {
        private const val DEFAULT_SLEEP_DELAY_SEC = 90
        private const val PROLONGED_BG_RECOVERY_MS = 10 * 60_000L
    }

    @Volatile
    var isSleeping: Boolean = false
        private set

    @Volatile
    private var backgroundedAtMs: Long = 0L

    @Volatile
    private var trimOccurredInBackground: Boolean = false

    private var sleepJob: Job? = null
    private var processKillMonitorJob: Job? = null
    private val pendingRecoveryTabIds = ConcurrentHashMap.newKeySet<String>()
    private val watchedSessions = IdentityHashMap<EngineSession, Pair<String, EngineSession.Observer>>()

    fun startProcessKillObserver() {
        if (processKillMonitorJob?.isActive == true) return
        processKillMonitorJob = scope.launch(Dispatchers.Main) {
            components.store.stateFlow.collect { state ->
                val activeSessions = IdentityHashMap<EngineSession, String>()
                state.tabs.forEach { tab ->
                    val session = tab.engineState.engineSession
                    if (session != null) {
                        activeSessions[session] = tab.id
                    }
                    if (tab.engineState.crashed) {
                        pendingRecoveryTabIds.add(tab.id)
                    }
                }

                // Prune observers for closed tabs or replaced sessions.
                val iterator = watchedSessions.entries.iterator()
                while (iterator.hasNext()) {
                    val entry = iterator.next()
                    val session = entry.key
                    val (watchedTabId, observer) = entry.value
                    val currentOwner = activeSessions[session]
                    if (currentOwner != watchedTabId) {
                        runCatching { session.unregister(observer) }
                        iterator.remove()
                    }
                }

                // Prune recovery flags for tabs that no longer exist.
                val liveTabIds = state.tabs.mapTo(HashSet(state.tabs.size)) { it.id }
                pendingRecoveryTabIds.retainAll(liveTabIds)

                // Register process-kill observers for any newly attached EngineSessions.
                activeSessions.forEach { (session, tabId) ->
                    if (!watchedSessions.containsKey(session)) {
                        val observer = object : EngineSession.Observer {
                            override fun onCrash() {
                                UHLog.w("gecko_recover", "Recorded background/active onCrash for tab $tabId")
                                pendingRecoveryTabIds.add(tabId)
                            }

                            override fun onProcessKilled() {
                                UHLog.w("gecko_recover", "Recorded background/active onProcessKilled for tab $tabId")
                                pendingRecoveryTabIds.add(tabId)
                            }
                        }
                        runCatching { session.register(observer) }
                        watchedSessions[session] = tabId to observer
                    }
                }
            }
        }
    }

    fun peekTabNeedsRecovery(tabId: String): Boolean = pendingRecoveryTabIds.contains(tabId)

    fun consumeTabNeedsRecovery(tabId: String): Boolean = pendingRecoveryTabIds.remove(tabId)

    fun clearTabNeedsRecovery(tabId: String) {
        pendingRecoveryTabIds.remove(tabId)
    }

    fun setGeckoSessionActive(engineSession: EngineSession?, active: Boolean) {
        val geckoWrapper = engineSession as? GeckoEngineSession ?: return
        try {
            val field = GeckoEngineSession::class.java.getDeclaredField("geckoSession")
            field.isAccessible = true
            val session = field.get(geckoWrapper) as? org.mozilla.geckoview.GeckoSession
            session?.setActive(active)
        } catch (_: Exception) {}
    }

    fun scheduleSleepIfEnabled(startedActivitiesProvider: () -> Int) {
        if (backgroundedAtMs == 0L) {
            backgroundedAtMs = SystemClock.elapsedRealtime()
        }
        val sleepSec = SettingsPrefs.getInt(app, SettingsPrefs.K_TAB_SLEEP_SECONDS, DEFAULT_SLEEP_DELAY_SEC)
        sleepJob?.cancel()
        if (sleepSec > 0) {
            sleepJob = scope.launch {
                delay(sleepSec * 1000L)
                enterSleepMode(startedActivitiesProvider())
            }
        }
    }

    fun enterSleepMode(startedActivities: Int) {
        if (startedActivities > 0 || isSleeping) return
        isSleeping = true
        if (backgroundedAtMs == 0L) {
            backgroundedAtMs = SystemClock.elapsedRealtime()
        }
        scope.launch {
            snapshotManager.saveNormalSnapshot(flushEngine = true)
            withContext(Dispatchers.Main) {
                val state = components.store.state
                val selectedId = state.selectedTabId
                state.tabs.forEach { tab ->
                    setGeckoSessionActive(tab.engineState.engineSession, false)
                    if (tab.id != selectedId && tab.engineState.engineSession != null) {
                        components.store.dispatch(EngineAction.SuspendEngineSessionAction(tab.id))
                    }
                }
                runCatching { Coil.imageLoader(app).memoryCache?.clear() }
            }
        }
    }

    fun wakeFromSleepMode() {
        sleepJob?.cancel()
        sleepJob = null
        val elapsedBg = if (backgroundedAtMs > 0L) SystemClock.elapsedRealtime() - backgroundedAtMs else 0L
        val prolongedWake = elapsedBg >= PROLONGED_BG_RECOVERY_MS || trimOccurredInBackground || isSleeping
        backgroundedAtMs = 0L
        trimOccurredInBackground = false
        isSleeping = false
        scope.launch(Dispatchers.Main) {
            GeckoWebExtensionBridge.ensureExtensionsHealthy(components.runtime)
            val state = components.store.state
            val selectedTab = state.tabs.firstOrNull { it.id == state.selectedTabId }
            if (selectedTab != null && (prolongedWake || selectedTab.engineState.engineSession == null)) {
                pendingRecoveryTabIds.add(selectedTab.id)
            }
            setGeckoSessionActive(selectedTab?.engineState?.engineSession, true)
            onWakeAutomations()
            SessionService.startOrUpdate(
                context = app,
                isSleeping = false,
                hasTabs = components.store.state.tabs.isNotEmpty(),
                isForeground = true,
            )
            components.resumePendingNetworkDownloads()
        }
    }

    fun ensureSelectedTabAwake() {
        sleepJob?.cancel()
        sleepJob = null
        backgroundedAtMs = 0L
        trimOccurredInBackground = false
        isSleeping = false
        GeckoWebExtensionBridge.ensureExtensionsHealthy(components.runtime)
        val state = components.store.state
        val selectedTab = state.tabs.firstOrNull { it.id == state.selectedTabId }
        setGeckoSessionActive(selectedTab?.engineState?.engineSession, true)
    }

    fun handleTrimMemory(level: Int, startedActivities: Int) {
        val isUiHidden = level == ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN
        val isBackgroundPressure = level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND
        @Suppress("DEPRECATION")
        val isLegacyRunningPressure = Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE && (
            level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ||
                level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL
            )

        when {
            isBackgroundPressure || isLegacyRunningPressure -> {
                if (startedActivities == 0) {
                    trimOccurredInBackground = true
                }
                runCatching {
                    Coil.imageLoader(app).memoryCache?.clear()
                    TabPreviewCache.trimMemory(level)
                }
                if (startedActivities == 0) {
                    sleepJob?.cancel()
                    enterSleepMode(startedActivities)
                } else {
                    scope.launch(Dispatchers.Main) {
                        val state = components.store.state
                        val selectedId = state.selectedTabId
                        state.tabs
                            .filter { it.id != selectedId && it.engineState.engineSession != null }
                            .forEach {
                                components.store.dispatch(EngineAction.SuspendEngineSessionAction(it.id))
                            }
                    }
                }
            }
            isUiHidden -> {
                runCatching { TabPreviewCache.trimMemory(level) }
                if (startedActivities == 0) {
                    scope.launch(Dispatchers.IO) {
                        snapshotManager.saveNormalSnapshot(flushEngine = true)
                    }
                }
            }
        }
    }
}

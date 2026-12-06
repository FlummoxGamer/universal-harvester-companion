package app.harvester.companion.core.lifecycle

import android.app.Application
import android.content.ComponentCallbacks2
import app.harvester.companion.SessionService
import app.harvester.companion.SettingsPrefs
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

/**
 * Manages background tab sleep timers, Gecko session activation, and memory-pressure trimming.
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
    }

    @Volatile
    var isSleeping: Boolean = false
        private set

    private var sleepJob: Job? = null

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
        isSleeping = false
        scope.launch(Dispatchers.Main) {
            val state = components.store.state
            val selectedTab = state.tabs.firstOrNull { it.id == state.selectedTabId }
            setGeckoSessionActive(selectedTab?.engineState?.engineSession, true)
            onWakeAutomations()
            SessionService.startOrUpdate(app, isSleeping = false, hasTabs = components.store.state.tabs.isNotEmpty())
            components.resumePendingNetworkDownloads()
        }
    }

    fun ensureSelectedTabAwake() {
        sleepJob?.cancel()
        sleepJob = null
        isSleeping = false
        val state = components.store.state
        val selectedTab = state.tabs.firstOrNull { it.id == state.selectedTabId }
        setGeckoSessionActive(selectedTab?.engineState?.engineSession, true)
    }

    @Suppress("DEPRECATION")
    fun handleTrimMemory(level: Int, startedActivities: Int) {
        when (level) {
            ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW,
            ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL,
            ComponentCallbacks2.TRIM_MEMORY_MODERATE,
            ComponentCallbacks2.TRIM_MEMORY_COMPLETE -> {
                runCatching {
                    Coil.imageLoader(app).memoryCache?.clear()
                    TabPreviewCache.trimMemory()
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
            ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN -> {
                if (startedActivities == 0) {
                    scope.launch(Dispatchers.IO) {
                        snapshotManager.saveNormalSnapshot(flushEngine = true)
                    }
                }
            }
        }
    }
}

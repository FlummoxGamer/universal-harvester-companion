package app.harvester.companion.core.startup

import android.os.SystemClock
import app.harvester.companion.UHApp
import app.harvester.companion.UHLog
import app.harvester.companion.browser.tabs.TabGroupStore
import app.harvester.companion.browser.tabs.TabHistoryStore
import app.harvester.companion.browser.tabs.TabMetaStore
import app.harvester.companion.browser.tabs.TabPreviewCache
import app.harvester.companion.privacy.UhShieldEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Coordinates lazy post-first-frame browser engine initialization so Home renders
 * immediately without blocking the UI thread on GeckoRuntime creation.
 */
object UhStartupCoordinator {

    private val warmDispatched = AtomicBoolean(false)
    private val engineReadyFlag = AtomicBoolean(false)

    private val _isEngineReady = MutableStateFlow(false)
    val isEngineReady: StateFlow<Boolean> = _isEngineReady.asStateFlow()

    fun isReady(): Boolean = engineReadyFlag.get()

    /**
     * Pre-warms disk/storage subsystems off the main thread, then completes UI-thread
     * GeckoView engine + BrowserStore initialization once Home's first frame has settled.
     */
    fun warmEngineAsync(app: UHApp) {
        if (engineReadyFlag.get()) return
        if (!warmDispatched.compareAndSet(false, true)) return

        val startedAt = SystemClock.elapsedRealtime()
        app.applicationScope.launch(Dispatchers.IO) {
            try {
                // Phase 1 (Background IO): Warm non-Gecko stores & filter lists off main thread
                val ctx = app.applicationContext
                try { app.components.initPlacesStorageAsync() } catch (_: Throwable) {}
                try { UhShieldEngine.init(ctx) } catch (_: Throwable) {}
                try { TabPreviewCache.init(ctx) } catch (_: Throwable) {}
                try { TabGroupStore.init(ctx) } catch (_: Throwable) {}
                try { TabHistoryStore.init(ctx) } catch (_: Throwable) {}
                try { TabMetaStore.init(ctx) } catch (_: Throwable) {}

                // Allow Home & splash entrance animation to render smoothly before UI-thread Gecko init
                delay(180L)

                // Phase 2 (Main Thread): GeckoRuntime & BrowserStore must initialize on UI thread
                withContext(Dispatchers.Main) {
                    if (!engineReadyFlag.get()) {
                        app.ensureCoreInitialized(startedActivityCount = 1)
                        engineReadyFlag.set(true)
                        _isEngineReady.value = true
                    }
                }
                val elapsed = SystemClock.elapsedRealtime() - startedAt
                UHLog.d("perf", "Async startup warm completed in ${elapsed}ms")
            } catch (t: Throwable) {
                warmDispatched.set(false)
                UHLog.throwable("perf", "Async startup warm failed", t)
            }
        }
    }

    /**
     * Immediately ensures GeckoRuntime & BrowserStore are initialized on the calling main thread
     * when a user navigates directly to a webpage or external URL before async warm completes.
     */
    fun ensureEngineReadySync(app: UHApp) {
        if (engineReadyFlag.get()) return
        app.ensureCoreInitialized(startedActivityCount = 1)
        engineReadyFlag.set(true)
        _isEngineReady.value = true
    }
}

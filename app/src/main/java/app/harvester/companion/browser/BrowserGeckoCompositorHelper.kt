package app.harvester.companion.browser

import android.content.Context
import android.graphics.Color
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import app.harvester.companion.ThemePrefs
import app.harvester.companion.UHLog
import app.harvester.companion.browser.reader.ReaderModeManager
import app.harvester.companion.components.Components
import app.harvester.companion.core.lifecycle.AppSleepManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import mozilla.components.browser.engine.gecko.GeckoEngineSession
import mozilla.components.browser.state.action.CrashAction
import mozilla.components.browser.state.action.EngineAction
import mozilla.components.browser.state.selector.selectedTab
import mozilla.components.browser.state.state.TabSessionState
import mozilla.components.concept.engine.EngineSession
import mozilla.components.concept.engine.EngineView
import org.mozilla.geckoview.GeckoSession
import java.lang.reflect.Field

/**
 * Synchronizes native engine clear-color, clears stuck covers, waits cleanly for pending
 * EngineSessions, and runs atomic compositor recovery only after verified crashes/kills.
 */
internal class BrowserGeckoCompositorHelper(
    private val scope: CoroutineScope,
    private val engineViewProvider: () -> EngineView?,
) {
    companion object {
        private const val COVER_FAILSAFE_MS = 900L
        private const val RECOVERY_COOLDOWN_MS = 2_500L
        private const val RENDER_COALESCE_MS = 60L
        private const val PENDING_SESSION_GRACE_MS = 1_200L
        private const val SESSION_WAIT_TIMEOUT_MS = 4_000L

        private val geckoSessionField: Field? by lazy {
            runCatching {
                GeckoEngineSession::class.java.getDeclaredField("geckoSession").apply {
                    isAccessible = true
                }
            }.getOrNull()
        }
    }

    private var coverClearJob: Job? = null
    private var pendingSessionWaitJob: Job? = null
    private var recoveryJob: Job? = null
    private var lastRecoveredTabId: String? = null
    private var lastRecoveryAtMs: Long = 0L
    private var lastRenderedTabId: String? = null
    private var lastRenderedSession: EngineSession? = null
    private var lastEnsureAtMs: Long = 0L

    fun resolveEffectiveBgColor(context: Context): Int {
        val readerState = ReaderModeManager.state.value
        return if (readerState.isActive) {
            readerState.prefs.theme.bgColorInt
        } else {
            ThemePrefs.resolveBackgroundColorInt(context)
        }
    }

    fun syncBackground(
        context: Context,
        root: View,
        browserLayout: View,
        swipeRefresh: View,
        selectedTab: TabSessionState?,
    ) {
        val bg = resolveEffectiveBgColor(context)
        root.setBackgroundColor(bg)
        browserLayout.setBackgroundColor(bg)
        swipeRefresh.setBackgroundColor(bg)
        applyClearColor(selectedTab, bg)
        engineViewProvider()?.asView()?.setBackgroundColor(Color.TRANSPARENT)
    }

    fun applyClearColor(tab: TabSessionState?, colorInt: Int) {
        val session = unwrapGeckoSession(tab?.engineState?.engineSession) ?: return
        try {
            val cc = session.compositorController
            val method = cc.javaClass.methods.firstOrNull {
                it.name == "setClearColor" && it.parameterTypes.size == 1
            }
            method?.invoke(cc, colorInt)
        } catch (_: Throwable) {}
    }

    fun applyCoverColor(rootView: View?, colorInt: Int) {
        if (rootView == null || colorInt == Color.TRANSPARENT) return
        if (ReaderModeManager.state.value.isActive) return
        val applied = invokeCoverUntilFirstPaint(rootView, colorInt)
        if (applied) {
            coverClearJob?.cancel()
            coverClearJob = scope.launch {
                delay(COVER_FAILSAFE_MS)
                clearCover(engineViewProvider())
            }
        }
    }

    fun clearCover(engineView: EngineView?) {
        coverClearJob?.cancel()
        coverClearJob = null
        val view = engineView?.asView() ?: return
        view.setBackgroundColor(Color.TRANSPARENT)
        invokeCoverUntilFirstPaint(view, Color.TRANSPARENT)
    }

    fun applyNativeCover(
        context: Context?,
        selectedTab: TabSessionState?,
        forceCoverUntilPaint: Boolean = false,
    ) {
        val ctx = context ?: return
        val bg = resolveEffectiveBgColor(ctx)
        applyClearColor(selectedTab, bg)
        val evView = engineViewProvider()?.asView()
        evView?.setBackgroundColor(Color.TRANSPARENT)
        if (forceCoverUntilPaint) {
            applyCoverColor(evView, bg)
        }
    }

    /**
     * Ensures the active GeckoSession renders on screen without prematurely tearing down
     * brand-new tabs whose EngineSession is still binding asynchronously.
     */
    fun ensureSessionActiveAndRendered(
        context: Context?,
        components: Components,
        engineView: EngineView?,
        surfaceHelper: BrowserSurfaceLifecycleHelper? = null,
        scrollCoordinator: BrowserScrollCoordinator? = null,
        forceRender: Boolean = false,
        onFrameRendered: ((EngineSession?) -> Unit)? = null,
    ) {
        val ev = engineView ?: engineViewProvider() ?: return
        app.harvester.companion.GeckoWebExtensionBridge.ensureExtensionsHealthy(components.runtime)

        val androidView = ev.asView()
        if (androidView.visibility != View.VISIBLE) {
            androidView.visibility = View.VISIBLE
        }
        androidView.setBackgroundColor(Color.TRANSPARENT)

        val tab = components.store.state.selectedTab ?: run {
            onFrameRendered?.invoke(null)
            return
        }
        if (context != null) {
            val bg = resolveEffectiveBgColor(context)
            applyClearColor(tab, bg)
            if (forceRender) {
                applyCoverColor(androidView, bg)
            }
        }

        val needsPendingRecovery = AppSleepManager.peekTabNeedsRecovery(tab.id)
        val hasRealUrl = tab.content.url.isNotBlank() && tab.content.url != "about:blank"

        if (tab.engineState.crashed || needsPendingRecovery) {
            pendingSessionWaitJob?.cancel()
            recoverTabProcess(
                components = components,
                tab = tab,
                reason = if (tab.engineState.crashed) "resume_crashed" else "resume_bg_killed",
                context = context,
                forceReload = hasRealUrl,
                surfaceHelper = surfaceHelper,
                scrollCoordinator = scrollCoordinator,
                onFrameRendered = onFrameRendered,
            )
            return
        }

        val engineSession = tab.engineState.engineSession
        if (engineSession == null) {
            if (hasRealUrl) {
                waitAndRenderPendingSession(
                    context = context,
                    components = components,
                    tabId = tab.id,
                    surfaceHelper = surfaceHelper,
                    scrollCoordinator = scrollCoordinator,
                    onFrameRendered = onFrameRendered,
                )
            } else {
                onFrameRendered?.invoke(null)
            }
            return
        }

        pendingSessionWaitJob?.cancel()
        val now = SystemClock.elapsedRealtime()
        val sameRendered = lastRenderedTabId == tab.id && lastRenderedSession === engineSession
        if (!forceRender &&
            sameRendered &&
            (now - lastEnsureAtMs) < RENDER_COALESCE_MS &&
            surfaceHelper?.isSurfaceReady() == true
        ) {
            onFrameRendered?.invoke(engineSession)
            return
        }
        lastRenderedTabId = tab.id
        lastRenderedSession = engineSession
        lastEnsureAtMs = now

        scrollCoordinator?.attachToSession(engineSession)
        val renderTask: () -> Unit = {
            setSessionActive(engineSession, true)
            runCatching { ev.render(engineSession) }
            if (androidView.width <= 0 || androidView.height <= 0) {
                androidView.requestLayout()
            }
            androidView.invalidate()
            onFrameRendered?.invoke(engineSession)
        }
        if (surfaceHelper != null) {
            surfaceHelper.runWhenSurfaceReady(renderTask)
        } else {
            renderTask()
        }
    }

    private fun waitAndRenderPendingSession(
        context: Context?,
        components: Components,
        tabId: String,
        surfaceHelper: BrowserSurfaceLifecycleHelper?,
        scrollCoordinator: BrowserScrollCoordinator?,
        onFrameRendered: ((EngineSession?) -> Unit)? = null,
    ) {
        if (pendingSessionWaitJob?.isActive == true) return
        pendingSessionWaitJob = scope.launch(Dispatchers.Main) {
            val attachedSession = withTimeoutOrNull(PENDING_SESSION_GRACE_MS) {
                components.store.stateFlow
                    .map { state -> state.tabs.firstOrNull { it.id == tabId }?.engineState?.engineSession }
                    .firstOrNull { it != null }
            }
            val latestTab = components.store.state.tabs.firstOrNull { it.id == tabId } ?: return@launch
            if (components.store.state.selectedTabId != tabId) return@launch

            if (attachedSession != null && !latestTab.engineState.crashed) {
                if (context != null) applyClearColor(latestTab, resolveEffectiveBgColor(context))
                scrollCoordinator?.attachToSession(attachedSession)
                val renderTask = {
                    engineViewProvider()?.let { ev ->
                        val androidView = ev.asView()
                        androidView.visibility = View.VISIBLE
                        androidView.setBackgroundColor(Color.TRANSPARENT)
                        setSessionActive(attachedSession, true)
                        runCatching { ev.render(attachedSession) }
                        if (androidView.width <= 0 || androidView.height <= 0) {
                            androidView.requestLayout()
                        }
                        androidView.invalidate()
                    }
                    onFrameRendered?.invoke(attachedSession)
                    Unit
                }
                if (surfaceHelper != null) {
                    surfaceHelper.runWhenSurfaceReady(renderTask)
                } else {
                    renderTask()
                }
                lastRenderedTabId = tabId
                lastRenderedSession = attachedSession
                lastEnsureAtMs = SystemClock.elapsedRealtime()
            } else {
                recoverTabProcess(
                    components = components,
                    tab = latestTab,
                    reason = if (latestTab.engineState.crashed) "pending_crashed" else "resume_missing_session",
                    context = context,
                    forceReload = true,
                    surfaceHelper = surfaceHelper,
                    scrollCoordinator = scrollCoordinator,
                    onFrameRendered = onFrameRendered,
                )
            }
        }
    }

    fun recoverTabProcess(
        components: Components,
        tab: TabSessionState,
        reason: String,
        context: Context? = null,
        forceReload: Boolean = true,
        surfaceHelper: BrowserSurfaceLifecycleHelper? = null,
        scrollCoordinator: BrowserScrollCoordinator? = null,
        onFrameRendered: ((EngineSession?) -> Unit)? = null,
    ) {
        val now = SystemClock.elapsedRealtime()
        val tabId = tab.id
        val pendingFlag = AppSleepManager.peekTabNeedsRecovery(tabId)
        val missingSession = tab.engineState.engineSession == null
        if (lastRecoveredTabId == tabId &&
            (now - lastRecoveryAtMs) < RECOVERY_COOLDOWN_MS &&
            (recoveryJob?.isActive == true || (!pendingFlag && !missingSession && !tab.engineState.crashed))
        ) {
            return
        }

        lastRecoveredTabId = tabId
        lastRecoveryAtMs = now
        AppSleepManager.consumeTabNeedsRecovery(tabId)
        UHLog.w("gecko_recover", "Auto-recovering compositor/session ($reason) for tab $tabId")
        app.harvester.companion.GeckoWebExtensionBridge.ensureExtensionsHealthy(components.runtime)

        val wasCrashed = tab.engineState.crashed
        val shouldReloadAfterAttach = forceReload || wasCrashed || tab.engineState.engineSessionState == null

        recoveryJob?.cancel()
        recoveryJob = scope.launch(Dispatchers.Main) {
            if (wasCrashed) {
                engineViewProvider()?.let { ev ->
                    clearCover(ev)
                    runCatching { ev.release() }
                }
                components.store.dispatch(CrashAction.RestoreCrashedSessionAction(tabId))
            }

            val latestBeforeCreate = components.store.state.tabs.firstOrNull { it.id == tabId }
            if (latestBeforeCreate != null && latestBeforeCreate.engineState.engineSession == null) {
                components.store.dispatch(EngineAction.CreateEngineSessionAction(tabId))
            }

            val resolvedSession = components.store.state.tabs
                .firstOrNull { it.id == tabId }
                ?.engineState
                ?.engineSession
                ?: withTimeoutOrNull(SESSION_WAIT_TIMEOUT_MS) {
                    components.store.stateFlow
                        .map { state -> state.tabs.firstOrNull { it.id == tabId }?.engineState?.engineSession }
                        .firstOrNull { it != null }
                }

            if (resolvedSession == null) {
                UHLog.w("gecko_recover", "Timed out waiting for EngineSession on tab $tabId")
                return@launch
            }

            val latestTab = components.store.state.tabs.firstOrNull { it.id == tabId }
            if (context != null) {
                applyClearColor(latestTab, resolveEffectiveBgColor(context))
            }
            scrollCoordinator?.attachToSession(resolvedSession)
            scrollCoordinator?.resetBaseline()

            val attachAndReload: () -> Unit = {
                engineViewProvider()?.let { ev ->
                    val androidView = ev.asView()
                    androidView.visibility = View.VISIBLE
                    androidView.setBackgroundColor(Color.TRANSPARENT)
                    setSessionActive(resolvedSession, true)
                    runCatching { ev.render(resolvedSession) }
                    if (androidView.width <= 0 || androidView.height <= 0) {
                        androidView.requestLayout()
                    }
                    androidView.invalidate()
                }
                lastRenderedTabId = tabId
                lastRenderedSession = resolvedSession
                lastEnsureAtMs = SystemClock.elapsedRealtime()
                val currentLatest = components.store.state.tabs.firstOrNull { it.id == tabId }
                val targetUrl = currentLatest?.content?.url.orEmpty()
                val canSilentlyReload = shouldReloadAfterAttach &&
                    targetUrl.isNotBlank() &&
                    targetUrl != "about:blank" &&
                    currentLatest?.content?.loading != true
                if (canSilentlyReload) {
                    components.useCases.sessionUseCases.reload(tabId)
                }
                onFrameRendered?.invoke(resolvedSession)
            }

            if (surfaceHelper != null) {
                surfaceHelper.runWhenSurfaceReady(attachAndReload)
            } else {
                attachAndReload()
            }
        }
    }

    fun setSessionActive(engineSession: EngineSession?, active: Boolean) {
        runCatching { unwrapGeckoSession(engineSession)?.setActive(active) }
    }

    fun cancel() {
        coverClearJob?.cancel()
        coverClearJob = null
        pendingSessionWaitJob?.cancel()
        pendingSessionWaitJob = null
        recoveryJob?.cancel()
        recoveryJob = null
    }

    internal fun unwrapGeckoSession(engineSession: EngineSession?): GeckoSession? {
        val wrapper = engineSession as? GeckoEngineSession ?: return null
        return runCatching { geckoSessionField?.get(wrapper) as? GeckoSession }.getOrNull()
    }

    private fun invokeCoverUntilFirstPaint(rootView: View?, colorInt: Int): Boolean {
        if (rootView == null) return false
        try {
            val method = rootView.javaClass.methods.firstOrNull {
                it.name == "coverUntilFirstPaint" && it.parameterTypes.size == 1
            }
            if (method != null) {
                method.invoke(rootView, colorInt)
                return true
            }
        } catch (_: Throwable) {}
        if (rootView is ViewGroup) {
            for (i in 0 until rootView.childCount) {
                if (invokeCoverUntilFirstPaint(rootView.getChildAt(i), colorInt)) return true
            }
        }
        return false
    }
}

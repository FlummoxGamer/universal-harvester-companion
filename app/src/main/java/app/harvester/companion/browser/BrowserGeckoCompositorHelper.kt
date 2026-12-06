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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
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
 * Synchronizes native engine clear-color, bounded first-paint covers, and deterministic
 * compositor/surface recovery after background sleep or child-process termination.
 */
internal class BrowserGeckoCompositorHelper(
    private val scope: CoroutineScope,
    private val engineViewProvider: () -> EngineView?,
) {
    companion object {
        private const val COVER_FAILSAFE_MS = 350L
        private const val RECOVERY_COOLDOWN_MS = 3_000L
        private const val RESUME_COALESCE_MS = 350L

        private val geckoSessionField: Field? by lazy {
            runCatching {
                GeckoEngineSession::class.java.getDeclaredField("geckoSession").apply {
                    isAccessible = true
                }
            }.getOrNull()
        }
    }

    private var coverClearJob: Job? = null
    private var lastRecoveredTabId: String? = null
    private var lastRecoveryAtMs: Long = 0L
    private var lastEnsureAtMs: Long = 0L
    private var lastSessionCreateTabId: String? = null
    private var lastSessionCreateAtMs: Long = 0L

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
        // Keep EngineView wrapper transparent so it never paints a solid curtain over its SurfaceView
        engineViewProvider()?.asView()?.setBackgroundColor(Color.TRANSPARENT)
    }

    fun applyClearColor(tab: TabSessionState?, colorInt: Int) {
        val session = unwrapGeckoSession(tab?.engineState?.engineSession) ?: return
        try {
            val cc = session.compositorController ?: return
            val method = cc.javaClass.methods.firstOrNull {
                it.name == "setClearColor" && it.parameterTypes.size == 1
            }
            method?.invoke(cc, colorInt)
        } catch (_: Throwable) {}
    }

    fun applyCoverColor(rootView: View?, colorInt: Int) {
        if (rootView == null) return
        if (ReaderModeManager.state.value.isActive) return
        val applied = invokeCoverUntilFirstPaint(rootView, colorInt)
        if (applied && colorInt != Color.TRANSPARENT) {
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
        forceCoverUntilPaint: Boolean,
    ) {
        val ctx = context ?: return
        val readerActive = ReaderModeManager.state.value.isActive
        val bg = resolveEffectiveBgColor(ctx)
        applyClearColor(selectedTab, bg)
        engineViewProvider()?.asView()?.let { ev ->
            ev.setBackgroundColor(Color.TRANSPARENT)
            if (forceCoverUntilPaint && !readerActive) {
                applyCoverColor(ev, bg)
            }
        }
    }

    /**
     * Single-flight foreground wake for the active GeckoSession: clears stuck covers,
     * wakes compositor rendering without resizing or duplicating EngineSession creation.
     */
    fun ensureSessionActiveAndRendered(
        context: Context?,
        components: Components,
        engineView: EngineView?,
    ) {
        val now = SystemClock.elapsedRealtime()
        if ((now - lastEnsureAtMs) < RESUME_COALESCE_MS) return
        lastEnsureAtMs = now

        val ev = engineView ?: engineViewProvider() ?: return
        val androidView = ev.asView()
        if (androidView.visibility != View.VISIBLE) {
            androidView.visibility = View.VISIBLE
        }
        androidView.setBackgroundColor(Color.TRANSPARENT)

        val tab = components.store.state.selectedTab ?: return
        if (context != null) {
            applyClearColor(tab, resolveEffectiveBgColor(context))
        }

        if (!tab.content.loading || tab.content.progress >= 25) {
            clearCover(ev)
        }

        if (tab.engineState.crashed) {
            recoverTabProcess(components, tab, reason = "resume_crashed")
            return
        }

        val engineSession = tab.engineState.engineSession
        if (engineSession == null) {
            if (tab.content.url.isNotBlank() && tab.content.url != "about:blank") {
                if (lastSessionCreateTabId == tab.id && (now - lastSessionCreateAtMs) < RECOVERY_COOLDOWN_MS) {
                    return
                }
                lastSessionCreateTabId = tab.id
                lastSessionCreateAtMs = now
                UHLog.w("gecko_recover", "Selected tab missing EngineSession on resume; recreating for ${tab.id}")
                components.store.dispatch(EngineAction.CreateEngineSessionAction(tab.id))
                components.useCases.sessionUseCases.reload(tab.id)
            }
            return
        }

        setSessionActive(engineSession, true)
        runCatching { ev.render(engineSession) }
        androidView.invalidate()
    }

    fun recoverTabProcess(
        components: Components,
        tab: TabSessionState,
        reason: String,
    ) {
        val now = SystemClock.elapsedRealtime()
        if (lastRecoveredTabId == tab.id && (now - lastRecoveryAtMs) < RECOVERY_COOLDOWN_MS) {
            return
        }
        lastRecoveredTabId = tab.id
        lastRecoveryAtMs = now
        UHLog.w("gecko_recover", "Auto-recovering engine session ($reason) for tab ${tab.id}")
        clearCover(engineViewProvider())
        if (tab.engineState.crashed) {
            components.store.dispatch(CrashAction.RestoreCrashedSessionAction(tab.id))
        }
        tab.engineState.engineSession?.let { session ->
            setSessionActive(session, true)
            runCatching { engineViewProvider()?.render(session) }
        }
        if (tab.content.url.isNotBlank() && tab.content.url != "about:blank") {
            components.useCases.sessionUseCases.reload(tab.id)
        }
    }

    fun setSessionActive(engineSession: EngineSession?, active: Boolean) {
        runCatching { unwrapGeckoSession(engineSession)?.setActive(active) }
    }

    fun cancel() {
        coverClearJob?.cancel()
        coverClearJob = null
    }

    private fun unwrapGeckoSession(engineSession: EngineSession?): GeckoSession? {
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

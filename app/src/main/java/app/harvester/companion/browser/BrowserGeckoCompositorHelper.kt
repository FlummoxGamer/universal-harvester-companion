package app.harvester.companion.browser

import android.content.Context
import android.graphics.Color
import android.view.View
import android.view.ViewGroup
import app.harvester.companion.ThemePrefs
import app.harvester.companion.browser.reader.ReaderModeManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import mozilla.components.browser.engine.gecko.GeckoEngineSession
import mozilla.components.browser.state.state.TabSessionState
import mozilla.components.concept.engine.EngineView
import org.mozilla.geckoview.GeckoSession

/**
 * Synchronizes native engine clear-color and first-paint cover curtains with active theme
 * or Reader Mode backgrounds to prevent white flashes during navigation.
 */
internal class BrowserGeckoCompositorHelper(
    private val scope: CoroutineScope,
    private val engineViewProvider: () -> EngineView?,
) {
    private var coverClearJob: Job? = null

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
        engineViewProvider()?.asView()?.setBackgroundColor(bg)
    }

    fun applyClearColor(tab: TabSessionState?, colorInt: Int) {
        val engineWrapper = tab?.engineState?.engineSession as? GeckoEngineSession ?: return
        try {
            val field = GeckoEngineSession::class.java.getDeclaredField("geckoSession")
            field.isAccessible = true
            val session = field.get(engineWrapper) as? GeckoSession ?: return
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
                delay(520L)
                engineViewProvider()?.asView()?.let { ev ->
                    invokeCoverUntilFirstPaint(ev, Color.TRANSPARENT)
                }
            }
        }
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
            ev.setBackgroundColor(bg)
            if (forceCoverUntilPaint && !readerActive) {
                applyCoverColor(ev, bg)
            }
        }
    }

    fun cancel() {
        coverClearJob?.cancel()
        coverClearJob = null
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

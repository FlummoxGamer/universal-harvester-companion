package app.harvester.companion.browser.viewmodel

import android.animation.ValueAnimator
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.animation.PathInterpolator
import app.harvester.companion.SearchEnginePrefs
import app.harvester.companion.SettingsPrefs
import app.harvester.companion.UHLog
import app.harvester.companion.browser.BrowserChromeExtraDp
import app.harvester.companion.browser.BrowserOverlayTracker
import app.harvester.companion.browser.browsingmode.BrowsingMode
import app.harvester.companion.browser.browsingmode.UhBrowsingModeManager
import app.harvester.companion.browser.search.SearchSuggestionClient
import app.harvester.companion.components.Components
import app.harvester.companion.components.appstate.AppAction
import app.harvester.companion.privacy.UhShieldEngine
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mozilla.components.browser.state.selector.selectedTab

// --- Section: BrowserSearchController ---

/**
 * Owns address-bar text editing, local history + remote suggestions, private-mode zero-leak
 * filtering, and URL/query normalization without touching browser store until interaction.
 */
internal class BrowserSearchController(
    private val context: Context,
    private val scope: CoroutineScope,
    private val componentsProvider: () -> Components,
    private val isCoreReadyProvider: () -> Boolean,
    private val browsingModeManager: UhBrowsingModeManager,
) {
    private val suggestionClient by lazy { SearchSuggestionClient() }

    private val _editText = MutableStateFlow("")
    val editText: StateFlow<String> = _editText

    private val _suggestions = MutableStateFlow<List<String>>(emptyList())
    val suggestions: StateFlow<List<String>> = _suggestions

    private var suggestJob: Job? = null

    fun onEnterEditMode(currentUrl: String) {
        _editText.value = currentUrl
        componentsProvider().appStore.dispatch(AppAction.SearchAction.SearchStarted())
        refreshSuggestions(currentUrl)
    }

    fun onExitEditMode() {
        suggestJob?.cancel()
        _editText.value = ""
        _suggestions.value = emptyList()
        if (isCoreReadyProvider()) {
            componentsProvider().appStore.dispatch(AppAction.SearchAction.SearchEnded)
        }
    }

    fun onTextChanged(text: String) {
        _editText.value = text
        refreshSuggestions(text)
    }

    fun updateBarPosition(isBottom: Boolean) {
        val target = if (isBottom) 1 else 0
        if (SettingsPrefs.getInt(context, SettingsPrefs.K_ADDRESS_BAR_POSITION, 1) != target) {
            SettingsPrefs.setInt(context, SettingsPrefs.K_ADDRESS_BAR_POSITION, target)
        }
    }

    fun normalize(input: String): String {
        val t = input.trim()
        if (t.isEmpty()) return ""
        if (t.startsWith("http://") || t.startsWith("https://") || t.startsWith("about:") || t.startsWith("file:")) {
            return t
        }
        if (t.contains(".") && !t.contains(" ")) {
            val scheme = if (UhShieldEngine.isHttpException(t)) "http" else "https"
            return "$scheme://$t"
        }
        return SearchEnginePrefs.getSearchUrl(context, t)
    }

    private fun refreshSuggestions(typed: String) {
        suggestJob?.cancel()
        suggestJob = scope.launch {
            val components = componentsProvider()
            val isPrivate = browsingModeManager.mode == BrowsingMode.Private ||
                (isCoreReadyProvider() && components.store.state.selectedTab?.content?.private == true)
            if (isPrivate) {
                _suggestions.value = emptyList()
                return@launch
            }
            if (!SettingsPrefs.getBool(context, SettingsPrefs.K_SEARCH_SUGGESTIONS, true)) {
                _suggestions.value = emptyList()
                return@launch
            }

            val isUrl = typed.contains(".") && !typed.contains(" ")
            val showHistory = SettingsPrefs.getBool(context, SettingsPrefs.K_SEARCH_HISTORY, true)
            val showRemote = SettingsPrefs.getBool(context, SettingsPrefs.K_SEARCH_REMOTE, true)

            val pages = if (showHistory && typed.isNotBlank()) withContext(Dispatchers.IO) {
                try {
                    val now = System.currentTimeMillis()
                    val visits = components.placesHistoryStorage.getDetailedVisits(
                        now - 30L * 24 * 60 * 60 * 1000L,
                        now
                    )
                    visits.filter {
                        it.url.contains(typed, ignoreCase = true) ||
                            (it.title?.contains(typed, ignoreCase = true) == true)
                    }
                        .sortedByDescending { it.visitTime }
                        .take(10)
                        .map { it.url }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (e: Exception) {
                    UHLog.w("search_warn", "Failed querying local history suggestions: ${e.message}")
                    emptyList()
                }
            } else emptyList()

            var combined = pages
            if (!isUrl && typed.length >= 2 && showRemote) {
                try {
                    val engine = SearchEnginePrefs.currentEntry(context)
                    val remote = suggestionClient.getSuggestions(engine.suggestionsUrl, typed)
                    if (remote != null) {
                        combined = remote + combined
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (e: Exception) {
                    UHLog.w("search_warn", "Remote suggestion fetch failed: ${e.message}")
                }
            }

            _suggestions.value = combined.distinct().take(8)
        }
    }
}

// --- Section: BrowserToolbarMotionController ---

/**
 * Coordinates smooth dynamic toolbar motion state driven by engine scroll deltas,
 * finger-lift commit transitions, bottom-of-page reveal transitions, and crisp snapping.
 */
internal class BrowserToolbarMotionController(
    private val isAutoHideEnabledProvider: () -> Boolean,
    private val isEditingProvider: () -> Boolean,
    private val isFindOpenProvider: () -> Boolean,
    private val isZoomOpenProvider: () -> Boolean,
) {
    interface ScrollTouchListener {
        fun onTouchStarted()
        fun onTouchEnded(velocityPxPerSec: Float, density: Float)
    }

    companion object {
        private val EMPHASIZED_DECEL = PathInterpolator(0.22f, 1f, 0.36f, 1f)
    }

    private val _isToolbarAutoHidden = MutableStateFlow(false)
    val isToolbarAutoHidden: StateFlow<Boolean> = _isToolbarAutoHidden.asStateFlow()

    private val _toolbarHideProgress = MutableStateFlow(0f)
    val toolbarHideProgress: StateFlow<Float> = _toolbarHideProgress.asStateFlow()

    private val _measuredToolbarHeightPx = MutableStateFlow(0)
    val measuredToolbarHeightPx: StateFlow<Int> = _measuredToolbarHeightPx.asStateFlow()

    private val _isPageScrollable = MutableStateFlow(true)
    val isPageScrollable: StateFlow<Boolean> = _isPageScrollable.asStateFlow()

    private val _isImmersiveFullscreen = MutableStateFlow(false)
    val isImmersiveFullscreen: StateFlow<Boolean> = _isImmersiveFullscreen.asStateFlow()

    private val _chromeExtraDp = MutableStateFlow(BrowserChromeExtraDp())
    val chromeExtraDp: StateFlow<BrowserChromeExtraDp> = _chromeExtraDp.asStateFlow()

    private var toolbarProgressAnimator: ValueAnimator? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private var settleRunnable: Runnable? = null
    private var scrollTouchListener: ScrollTouchListener? = null

    @Volatile
    var isUserTouchActive: Boolean = false
        private set

    @Volatile
    private var lastEngineScrollAtMs: Long = 0L

    fun attachScrollTouchListener(listener: ScrollTouchListener) {
        scrollTouchListener = listener
    }

    fun detachScrollTouchListener(listener: ScrollTouchListener) {
        if (scrollTouchListener === listener) {
            scrollTouchListener = null
        }
    }

    fun reportEngineScrollActivity() {
        lastEngineScrollAtMs = SystemClock.elapsedRealtime()
    }

    fun hasRecentEngineScroll(windowMs: Long = 220L): Boolean {
        val ts = lastEngineScrollAtMs
        return ts > 0L && (SystemClock.elapsedRealtime() - ts) < windowMs
    }

    fun setUserTouchActive(active: Boolean) {
        val wasActive = isUserTouchActive
        isUserTouchActive = active
        if (active && !wasActive) {
            cancelScheduledSettle()
            scrollTouchListener?.onTouchStarted()
        } else if (!active && wasActive) {
            scheduleIdleSettle(110L)
        }
    }

    fun completeUserTouch(velocityPxPerSec: Float, density: Float) {
        isUserTouchActive = false
        cancelScheduledSettle()
        scrollTouchListener?.onTouchEnded(velocityPxPerSec = velocityPxPerSec, density = density)
    }

    fun updateMeasuredToolbarHeightPx(heightPx: Int) {
        val clamped = heightPx.coerceAtLeast(0)
        if (_measuredToolbarHeightPx.value != clamped) {
            _measuredToolbarHeightPx.value = clamped
        }
    }

    fun setPageScrollable(scrollable: Boolean) {
        _isPageScrollable.value = scrollable
        if (!scrollable && _toolbarHideProgress.value > 0f) {
            snapToolbarProgress(hide = false, animate = true)
        }
    }

    fun canAutoHideNow(): Boolean {
        return isAutoHideEnabledProvider() &&
            _isPageScrollable.value &&
            !isEditingProvider() &&
            !isFindOpenProvider() &&
            !isZoomOpenProvider() &&
            !_isImmersiveFullscreen.value &&
            !BrowserOverlayTracker.hasBlockingOverlay.value
    }

    fun dragToolbarProgressBy(deltaProgress: Float, scheduleSettle: Boolean = false) {
        if (!canAutoHideNow()) {
            snapToolbarProgress(hide = false, animate = false)
            return
        }
        toolbarProgressAnimator?.cancel()
        toolbarProgressAnimator = null
        val next = (_toolbarHideProgress.value + deltaProgress).coerceIn(0f, 1f)
        val normalized = when {
            next >= 0.996f -> 1f
            next <= 0.004f -> 0f
            else -> next
        }
        if (_toolbarHideProgress.value != normalized) {
            _toolbarHideProgress.value = normalized
        }
        val hiddenNow = normalized >= 0.5f
        if (_isToolbarAutoHidden.value != hiddenNow) {
            _isToolbarAutoHidden.value = hiddenNow
        }
        if (scheduleSettle && normalized > 0f && normalized < 1f) {
            scheduleIdleSettle(150L)
        } else if (normalized == 0f || normalized == 1f) {
            cancelScheduledSettle()
        }
    }

    fun finishToolbarDrag(hide: Boolean) {
        cancelScheduledSettle()
        snapToolbarProgress(hide = hide && _isPageScrollable.value, animate = true)
    }

    fun snapToolbarProgress(hide: Boolean, animate: Boolean = true) {
        cancelScheduledSettle()
        val allowedHide = hide && canAutoHideNow()
        val target = if (allowedHide) 1f else 0f
        if (_isToolbarAutoHidden.value != allowedHide) {
            _isToolbarAutoHidden.value = allowedHide
        }
        val current = _toolbarHideProgress.value
        if (!animate || abs(current - target) < 0.005f) {
            toolbarProgressAnimator?.cancel()
            toolbarProgressAnimator = null
            if (current != target) _toolbarHideProgress.value = target
            return
        }
        toolbarProgressAnimator?.cancel()
        toolbarProgressAnimator = ValueAnimator.ofFloat(current, target).apply {
            val baseDuration = if (allowedHide) 210f else 190f
            duration = (baseDuration * abs(target - current)).toLong().coerceIn(85L, 220L)
            interpolator = EMPHASIZED_DECEL
            addUpdateListener { anim ->
                _toolbarHideProgress.value = (anim.animatedValue as Float).coerceIn(0f, 1f)
            }
            start()
        }
    }

    fun setImmersiveFullscreen(fullscreen: Boolean) {
        val next = fullscreen && !isEditingProvider() && !isFindOpenProvider() && !isZoomOpenProvider()
        if (_isImmersiveFullscreen.value != next) {
            _isImmersiveFullscreen.value = next
            if (next) snapToolbarProgress(hide = false, animate = false)
        }
    }

    fun updateChromeExtraDp(topDp: Int, bottomDp: Int) {
        val next = BrowserChromeExtraDp(topDp = topDp.coerceAtLeast(0), bottomDp = bottomDp.coerceAtLeast(0))
        if (_chromeExtraDp.value != next) _chromeExtraDp.value = next
    }

    fun settleMidTransitionIfIdle() {
        val p = _toolbarHideProgress.value
        if (p > 0.004f && p < 0.996f && !isUserTouchActive && toolbarProgressAnimator?.isRunning != true) {
            snapToolbarProgress(hide = p >= 0.42f, animate = true)
        }
    }

    private fun scheduleIdleSettle(delayMs: Long) {
        cancelScheduledSettle()
        val task = Runnable {
            settleRunnable = null
            settleMidTransitionIfIdle()
        }
        settleRunnable = task
        mainHandler.postDelayed(task, delayMs)
    }

    private fun cancelScheduledSettle() {
        settleRunnable?.let { mainHandler.removeCallbacks(it) }
        settleRunnable = null
    }
}

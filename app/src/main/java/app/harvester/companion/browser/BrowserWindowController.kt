package app.harvester.companion.browser

import android.content.res.Configuration
import android.view.View
import android.view.WindowManager
import androidx.activity.OnBackPressedCallback
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentActivity
import androidx.navigation.fragment.NavHostFragment
import app.harvester.companion.R
import app.harvester.companion.browser.reader.ReaderModeManager
import app.harvester.companion.components.Components
import mozilla.components.browser.state.selector.selectedTab
import kotlin.math.abs

/**
 * Manages edge-to-edge window insets, back-navigation fallback, keep-screen-on,
 * and Reader Mode hardware brightness overrides for [BrowserFragment].
 */
internal object BrowserWindowController {

    fun installWindowInsets(
        browserLayout: View,
        viewModel: BrowserViewModel,
        components: Components,
    ) {
        ViewCompat.setOnApplyWindowInsetsListener(browserLayout) { v, insets ->
            val inPip = viewModel.isInPipMode.value
            val isHtml5VideoFullScreen = components.store.state.selectedTab?.content?.fullScreen == true
            if (inPip || isHtml5VideoFullScreen) {
                v.setPadding(0, 0, 0, 0)
                return@setOnApplyWindowInsetsListener insets
            }
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.statusBars() or
                    WindowInsetsCompat.Type.displayCutout() or
                    WindowInsetsCompat.Type.navigationBars(),
            )
            val readerStateNow = ReaderModeManager.state.value
            val isReaderFs = readerStateNow.isActive && readerStateNow.prefs.isFullscreen
            if (viewModel.isImmersiveFullscreen.value || isReaderFs) {
                v.setPadding(bars.left, bars.top, bars.right, 0)
                return@setOnApplyWindowInsetsListener insets
            }
            val density = v.resources.displayMetrics.density
            val isLandscape = v.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
            val isAutoHide = viewModel.isAutoHideBarEnabled.value
            val isBottom = viewModel.isBarBottom.value
            val extra = viewModel.chromeExtraDp.value
            // Keep SurfaceView dimensions constant when auto-hide is enabled (EngineView handles clipping)
            val toolbarClearancePx = if (isAutoHide) 0 else ((if (isLandscape) 50f else 58f) * density).toInt()
            val extraTopPx = if (isAutoHide && !isBottom) 0 else (extra.topDp * density).toInt()
            val extraBottomPx = if (isAutoHide && isBottom) 0 else (extra.bottomDp * density).toInt()
            val topPadding = bars.top + (if (!isBottom) toolbarClearancePx else 0) + extraTopPx
            val bottomPadding = bars.bottom + (if (isBottom) toolbarClearancePx else 0) + extraBottomPx
            if (v.paddingLeft != bars.left || v.paddingTop != topPadding ||
                v.paddingRight != bars.right || v.paddingBottom != bottomPadding
            ) {
                v.setPadding(bars.left, topPadding, bars.right, bottomPadding)
            }
            insets
        }
        ViewCompat.requestApplyInsets(browserLayout)
    }

    fun installBackPressedCallback(
        fragment: Fragment,
        viewModel: BrowserViewModel,
        components: Components,
        onHandlePageBack: () -> Boolean,
    ) {
        val backCallback = object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (viewModel.isEditing.value) {
                    viewModel.exitEditMode()
                    return
                }
                if (viewModel.wasEditModeRecentlyDismissed()) {
                    return
                }
                if (viewModel.showFindInPage.value) {
                    viewModel.closeFindInPage(components.store.state.selectedTabId)
                    return
                }
                if (viewModel.showZoomBar.value) {
                    viewModel.closeZoomBar()
                    return
                }
                if (onHandlePageBack()) {
                    return
                }
                val nav = try {
                    NavHostFragment.findNavController(fragment)
                } catch (_: Exception) {
                    null
                }
                if (nav != null && nav.currentDestination?.id == R.id.browserFragment) {
                    if (!nav.popBackStack(R.id.homeFragment, false)) {
                        runCatching { nav.navigate(R.id.homeFragment) }
                    }
                    return
                }
                isEnabled = false
                fragment.requireActivity().onBackPressedDispatcher.onBackPressed()
                isEnabled = true
            }
        }
        fragment.requireActivity().onBackPressedDispatcher.addCallback(fragment.viewLifecycleOwner, backCallback)
    }

    fun updateKeepScreenOn(activity: FragmentActivity?, keepOn: Boolean) {
        val window = activity?.window ?: return
        if (keepOn) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    fun updateReaderBrightness(activity: FragmentActivity?, brightness: Float) {
        val window = activity?.window ?: return
        val computed = ReaderModeManager.computeWindowBrightness(brightness)
        val target = if (computed < 0f) {
            WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        } else {
            computed.coerceIn(0.01f, 1.0f)
        }
        val lp = window.attributes
        if (abs(lp.screenBrightness - target) > 0.005f) {
            lp.screenBrightness = target
            window.attributes = lp
        }
    }
}

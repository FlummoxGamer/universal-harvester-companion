package app.harvester.companion.home.host

import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.core.graphics.ColorUtils
import app.harvester.companion.GeckoWebExtensionBridge
import app.harvester.companion.R
import app.harvester.companion.SettingsPrefs
import app.harvester.companion.UHApp
import app.harvester.companion.WallpaperStore
import app.harvester.companion.browser.reader.ReaderModeManager
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import mozilla.components.browser.state.selector.selectedTab

internal data class HomeSystemBarOverrides(
    val lightStatusBar: Boolean?,
    val lightNavigationBar: Boolean?,
)

@Composable
internal fun resolveHomeSystemBarOverrides(
    context: android.content.Context,
    mountNavHost: Boolean,
    isCoreReady: Boolean,
    showComposeSplash: Boolean,
    currentDestId: Int?,
    isBrowserFragmentVisible: Boolean,
    isEditing: Boolean,
): HomeSystemBarOverrides {
    val wallpaperState = if (mountNavHost) {
        WallpaperStore.wallpaperFlow(context).collectAsState().value
    } else {
        null
    }
    val readerState = if (mountNavHost) {
        ReaderModeManager.state.collectAsState().value
    } else {
        null
    }
    val isOnBrowser = (currentDestId == R.id.browserFragment || isBrowserFragmentVisible) && !isEditing
    val isOnHome = !isOnBrowser && (currentDestId == R.id.homeFragment || currentDestId == null) && !isEditing
    val isInReader = isOnBrowser && readerState?.isActive == true

    val pageThemeState by GeckoWebExtensionBridge.pageThemeColor.collectAsState()
    val app = context.applicationContext as? UHApp
    val activeTabUrl = if (mountNavHost && isCoreReady && app != null) {
        val tabUrlFlow = remember(app) {
            app.components.store.stateFlow
                .map { state -> state.selectedTab?.content?.url.orEmpty() }
                .distinctUntilChanged()
        }
        tabUrlFlow.collectAsState(initial = "").value
    } else {
        ""
    }
    val isBarBottom = if (mountNavHost) SettingsPrefs.addressBarBottomFlow(context).collectAsState().value else false
    val landscapeStripEnabled = if (mountNavHost) SettingsPrefs.tabLandscapeStripFlow(context).collectAsState().value else false
    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val showingTopLandscapeStrip = isLandscape && landscapeStripEnabled && isBarBottom
    val matchedPageColor = if (isOnBrowser && !isInReader && !showingTopLandscapeStrip) {
        GeckoWebExtensionBridge.resolveMatchedPageThemeColor(pageThemeState, activeTabUrl)
    } else {
        null
    }

    val lightStatusOverride = when {
        showComposeSplash -> null
        isInReader -> !readerState.prefs.theme.isDark
        isOnBrowser && matchedPageColor != null -> ColorUtils.calculateLuminance(matchedPageColor) > 0.48
        isOnHome -> wallpaperState?.isTopDark?.let { !it }
        else -> null
    }
    val lightNavOverride = when {
        showComposeSplash -> null
        isInReader -> !readerState.prefs.theme.isDark
        isOnHome -> wallpaperState?.isBottomDark?.let { !it }
        else -> null
    }
    return HomeSystemBarOverrides(
        lightStatusBar = lightStatusOverride,
        lightNavigationBar = lightNavOverride,
    )
}

package app.harvester.companion.home.host

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import app.harvester.companion.R
import app.harvester.companion.WallpaperStore
import app.harvester.companion.browser.reader.ReaderModeManager

internal data class HomeSystemBarOverrides(
    val lightStatusBar: Boolean?,
    val lightNavigationBar: Boolean?,
)

@Composable
internal fun resolveHomeSystemBarOverrides(
    context: android.content.Context,
    mountNavHost: Boolean,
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

    val lightStatusOverride = when {
        showComposeSplash -> null
        isInReader -> readerState?.prefs?.theme?.isDark?.let { !it }
        isOnHome -> wallpaperState?.isTopDark?.let { !it }
        else -> null
    }
    val lightNavOverride = when {
        showComposeSplash -> null
        isInReader -> readerState?.prefs?.theme?.isDark?.let { !it }
        isOnHome -> wallpaperState?.isBottomDark?.let { !it }
        else -> null
    }
    return HomeSystemBarOverrides(
        lightStatusBar = lightStatusOverride,
        lightNavigationBar = lightNavOverride,
    )
}

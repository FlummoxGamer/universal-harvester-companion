package app.harvester.companion.browser.toolbar

import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.harvester.companion.GeckoWebExtensionBridge
import app.harvester.companion.browser.tabs.InBrowserPrivateLockOverlay
import app.harvester.companion.browser.tabs.LandscapeTopTabStrip
import app.harvester.companion.browser.tabs.PrivateLockManager
import app.harvester.companion.browser.tabs.PrivateSessionNotificationManager
import app.harvester.companion.browser.tabs.TabGroup
import app.harvester.companion.browser.translate.TranslateCornerOfferButton
import app.harvester.companion.browser.translate.TranslatePillPhase
import app.harvester.companion.browser.translate.UhTranslationManager
import app.harvester.companion.components.Components
import mozilla.components.browser.state.state.BrowserState
import mozilla.components.browser.state.state.TabSessionState

/**
 * Secondary system chrome overlays extracted from [UhGlobalToolbar]:
 * status-bar backing, top landscape strip (when bar is bottom), corner translate offer,
 * immersive fullscreen exit controls, and private lock scrim.
 */
@Composable
internal fun BoxScope.UhToolbarSystemChrome(
    components: Components,
    browserState: BrowserState,
    selectedTab: TabSessionState?,
    allGroups: List<TabGroup>,
    pinnedTabIds: List<String>,
    actions: UhToolbarActions,
    isBrowser: Boolean,
    isBarBottom: Boolean,
    isPrivateMode: Boolean,
    isPrivateLocked: Boolean,
    isReaderActive: Boolean,
    isReaderFullscreen: Boolean,
    isImmersiveFullscreen: Boolean,
    isAnyBrowserFullscreen: Boolean,
    showLandscapeStrip: Boolean,
    showFindInPage: Boolean,
    showZoomBar: Boolean,
    readerBgColorInt: Int,
    translateState: UhTranslationManager.State,
    onExitImmersiveFullscreen: () -> Unit,
) {
    val context = LocalContext.current
    val pageThemeState by GeckoWebExtensionBridge.pageThemeColor.collectAsState()
    val matchedPageColorInt = if (isBrowser && !isReaderActive) {
        GeckoWebExtensionBridge.resolveMatchedPageThemeColor(pageThemeState, selectedTab?.content?.url)
    } else {
        null
    }
    val targetBackingColor = when {
        isReaderActive -> Color(readerBgColorInt)
        matchedPageColorInt != null -> Color(matchedPageColorInt)
        else -> MaterialTheme.colorScheme.background
    }
    val statusBarBackingColor by animateColorAsState(
        targetValue = targetBackingColor,
        animationSpec = tween(durationMillis = 220),
        label = "status_bar_theme_color",
    )

    if (showLandscapeStrip && isBarBottom && !isReaderActive) {
        LandscapeTopTabStrip(
            tabs = browserState.tabs,
            groups = allGroups,
            pinnedIds = pinnedTabIds,
            selectedTabId = selectedTab?.id,
            isPrivate = isPrivateMode,
            applyStatusBarPadding = true,
            onSelectTab = actions.selectStripTab,
            onCloseTab = actions.closeStripTab,
            onNewTab = { actions.openNewModeTab(isPrivateMode) },
            modifier = Modifier.align(Alignment.TopCenter),
        )
    } else if (isBrowser && selectedTab?.content?.fullScreen != true) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .background(statusBarBackingColor)
                .statusBarsPadding(),
        )
    }

    val showCornerTranslateOffer = isBrowser &&
        !isAnyBrowserFullscreen &&
        !isReaderActive &&
        !showFindInPage &&
        !showZoomBar &&
        translateState.autoOfferEnabled &&
        !translateState.barVisible &&
        translateState.pillPhase == TranslatePillPhase.OFFER

    TranslateCornerOfferButton(
        visible = showCornerTranslateOffer,
        onClick = { UhTranslationManager.acceptTranslateOffer() },
        modifier = Modifier
            .align(if (isBarBottom) Alignment.BottomEnd else Alignment.TopEnd)
            .then(if (isBarBottom) Modifier.navigationBarsPadding() else Modifier.statusBarsPadding())
            .padding(
                end = 14.dp,
                bottom = if (isBarBottom) 72.dp else 0.dp,
                top = if (!isBarBottom) 72.dp else 0.dp,
            ),
    )

    if (isBrowser && isImmersiveFullscreen && !isReaderFullscreen) {
        ImmersiveSwipeExitEdgeZone(
            isBarBottom = isBarBottom,
            onExitFullscreen = onExitImmersiveFullscreen,
            modifier = Modifier.align(if (isBarBottom) Alignment.BottomCenter else Alignment.TopCenter),
        )
        ImmersiveFullscreenExitPill(
            isBarBottom = isBarBottom,
            onExitFullscreen = onExitImmersiveFullscreen,
            modifier = Modifier.align(if (isBarBottom) Alignment.BottomEnd else Alignment.TopEnd),
        )
    }

    if (isPrivateMode && isPrivateLocked) {
        InBrowserPrivateLockOverlay(
            onUnlock = {
                val activity = context as? AppCompatActivity
                if (activity != null) {
                    PrivateLockManager.promptUnlock(
                        context = activity,
                        onError = { msg -> Toast.makeText(context, msg, Toast.LENGTH_SHORT).show() },
                    )
                }
            },
            onCloseAllPrivate = {
                PrivateSessionNotificationManager.closeAllPrivateTabs(context, components)
                actions.navigateToHomeSafe()
            },
        )
    }
}

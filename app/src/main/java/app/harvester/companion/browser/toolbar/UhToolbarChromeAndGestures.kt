package app.harvester.companion.browser.toolbar

import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import app.harvester.companion.theme.uhIconPainter
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
import kotlin.math.abs
import kotlinx.coroutines.delay
import mozilla.components.browser.state.state.BrowserState
import mozilla.components.browser.state.state.TabSessionState
import app.harvester.companion.theme.UhIconId

// --- Section: UhAddressBarGestures ---

/**
 * Directional Swipe-for-Fullscreen gesture on the address bar:
 * - Bottom address bar: swipe DOWN to hide into fullscreen.
 * - Top address bar: swipe UP to hide into fullscreen (exact inverse).
 */
internal fun Modifier.swipeForFullscreenGesture(
    enabled: Boolean,
    isBarBottom: Boolean,
    swipeThresholdPx: Float,
    haptic: HapticFeedback,
    onEnterImmersiveFullscreen: () -> Unit,
): Modifier {
    if (!enabled) return this
    return pointerInput(isBarBottom, enabled, swipeThresholdPx) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val startPos = down.position
            var triggered = false
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                if (!change.pressed) break
                val dx = change.position.x - startPos.x
                val dy = change.position.y - startPos.y
                if (!triggered && abs(dy) > abs(dx) * 1.2f) {
                    val shouldEnter = if (isBarBottom) {
                        dy > swipeThresholdPx
                    } else {
                        dy < -swipeThresholdPx
                    }
                    if (shouldEnter) {
                        triggered = true
                        change.consume()
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        onEnterImmersiveFullscreen()
                        break
                    }
                }
            }
        }
    }
}

// --- Section: UhToolbarSystemChrome ---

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
    val fallbackBgInt = app.harvester.companion.ThemePrefs.resolveBackgroundColorInt(context)
    val resolvedBrowserBarColorInt = if (isBrowser && !isReaderActive) {
        app.harvester.companion.home.host.resolveBrowserStatusBarColorInt(
            pageThemeState = pageThemeState,
            tabUrl = selectedTab?.content?.url,
            fallbackBgColorInt = fallbackBgInt,
        )
    } else {
        fallbackBgInt
    }
    val targetBackingColor = when {
        isReaderActive -> Color(readerBgColorInt)
        isBrowser -> Color(resolvedBrowserBarColorInt)
        else -> MaterialTheme.colorScheme.background
    }
    val statusBarBackingColor by animateColorAsState(
        targetValue = targetBackingColor,
        animationSpec = tween(durationMillis = 180),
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

// --- Section: UhFullscreenExitControls ---

/**
 * Invisible directional edge zone to exit Swipe-for-Fullscreen by swiping back inward
 * (swipe UP from bottom edge for bottom bar; swipe DOWN from top edge for top bar).
 */
@Composable
internal fun ImmersiveSwipeExitEdgeZone(
    isBarBottom: Boolean,
    onExitFullscreen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val swipeExitThresholdPx = with(LocalDensity.current) { 24.dp.toPx() }
    Box(
        modifier = modifier
            .then(if (!isBarBottom) Modifier.statusBarsPadding() else Modifier)
            .fillMaxWidth()
            .height(38.dp)
            .pointerInput(isBarBottom) {
                awaitEachGesture {
                    val down = awaitFirstDown(
                        requireUnconsumed = false,
                        pass = PointerEventPass.Initial
                    )
                    val startX = down.position.x
                    val startY = down.position.y
                    var triggered = false
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break
                        val dx = change.position.x - startX
                        val dy = change.position.y - startY
                        if (!triggered && abs(dy) > abs(dx) * 1.15f) {
                            val shouldExit = if (isBarBottom) {
                                dy < -swipeExitThresholdPx || dy > swipeExitThresholdPx
                            } else {
                                dy > swipeExitThresholdPx
                            }
                            if (shouldExit) {
                                triggered = true
                                change.consume()
                                onExitFullscreen()
                                break
                            }
                        }
                    }
                }
            }
    )
}

/**
 * Compact floating corner exit icon shown in immersive fullscreen.
 * Briefly displays a "Tap to exit fullscreen" label on entry that smoothly collapses
 * after ~2.8 seconds (or immediately when tapped), leaving an unobtrusive mini icon.
 */
@Composable
internal fun ImmersiveFullscreenExitPill(
    isBarBottom: Boolean,
    onExitFullscreen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var showHintLabel by remember { mutableStateOf(true) }

    LaunchedEffect(Unit) {
        delay(2_800L)
        showHintLabel = false
    }

    val safeModifier = if (isBarBottom) {
        modifier
            .navigationBarsPadding()
            .padding(end = 14.dp, bottom = 14.dp)
    } else {
        modifier
            .statusBarsPadding()
            .padding(end = 14.dp, top = 14.dp)
    }

    Surface(
        shape = RoundedCornerShape(999.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.86f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)),
        shadowElevation = 4.dp,
        modifier = safeModifier
            .clip(RoundedCornerShape(999.dp))
            .clickable {
                showHintLabel = false
                onExitFullscreen()
            }
    ) {
        Row(
            modifier = Modifier.padding(
                horizontal = if (showHintLabel) 11.dp else 8.dp,
                vertical = 7.dp
            ),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                painter = uhIconPainter(id = UhIconId.UH_IC_FULLSCREEN_EXIT_24),
                contentDescription = "Exit fullscreen",
                tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.9f),
                modifier = Modifier.size(16.dp)
            )
            AnimatedVisibility(
                visible = showHintLabel,
                enter = fadeIn() + expandHorizontally(),
                exit = fadeOut() + shrinkHorizontally()
            ) {
                Text(
                    text = "Tap to exit fullscreen",
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.9f),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(start = 7.dp)
                )
            }
        }
    }
}

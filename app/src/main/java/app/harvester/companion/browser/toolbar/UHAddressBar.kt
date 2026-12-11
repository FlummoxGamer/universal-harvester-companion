package app.harvester.companion.browser.toolbar

import android.content.res.Configuration
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.placeCursorAtEnd
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import app.harvester.companion.theme.uhIconPainter
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.harvester.companion.SearchEnginePrefs
import app.harvester.companion.SettingsPrefs
import kotlinx.coroutines.flow.distinctUntilChanged
import app.harvester.companion.theme.UhIconId

/**
 * Slim host composable for the UH address bar pill.
 * Delegates swipe-for-fullscreen gestures to [swipeForFullscreenGesture],
 * leading/trailing controls to [UhAddressBarLeadingIcons]/[UhAddressBarTrailingActions],
 * and the tab counter / quick-tab menu to [UhAddressBarTabBadge].
 */
@Composable
fun UHAddressBar(
    url: String,
    isEditing: Boolean,
    tabCount: Int,
    iconState: Int,
    isWallpaperActive: Boolean,
    editText: String,
    progress: Int = 0,
    isLoading: Boolean = false,
    scriptMatchCount: Int = 0,
    isCaptureActive: Boolean = false,
    isDesktopMode: Boolean = false,
    isPrivate: Boolean = false,
    isCurrentTabPinned: Boolean = false,
    isCurrentTabMuted: Boolean = false,
    zoomPercent: Int = 100,
    isReaderEligible: Boolean = false,
    isReaderActive: Boolean = false,
    isBarBottom: Boolean = true,
    swipeFullscreenEnabled: Boolean = false,
    onEnterImmersiveFullscreen: () -> Unit = {},
    onEditTextChanged: (String) -> Unit,
    onSubmit: (String) -> Unit,
    onEditStart: () -> Unit,
    onClear: () -> Unit,
    onSearchEngineClick: () -> Unit,
    onLockClick: () -> Unit,
    onScriptMenuClick: () -> Unit,
    onModeBadgeClick: () -> Unit = {},
    onReaderClick: () -> Unit = {},
    onReloadStopClick: () -> Unit = {},
    onMenuClick: () -> Unit,
    onTabCountClick: () -> Unit,
    onQuickNewTab: () -> Unit = {},
    onQuickNewPrivateTab: () -> Unit = {},
    onQuickDuplicateTab: () -> Unit = {},
    onQuickTogglePinTab: () -> Unit = {},
    onQuickToggleMuteTab: () -> Unit = {},
    onQuickCloseCurrentTab: () -> Unit = {},
    onQuickCloseAllTabs: () -> Unit = {},
    onVoiceSearchClick: (() -> Unit)? = null,
    onQrScanClick: (() -> Unit)? = null,
    searchEngine: SearchEnginePrefs.Entry,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val barHeight = if (isLandscape) 50.dp else 58.dp
    val pillHeight = if (isLandscape) 40.dp else 46.dp
    val showFullUrl = SettingsPrefs.getBool(context, SettingsPrefs.K_SHOW_FULL_URL, false)
    val keyboardController = LocalSoftwareKeyboardController.current

    fun formatUrl(rawUrl: String): String {
        var cleanUrl = rawUrl
        if (cleanUrl.startsWith("https://")) cleanUrl = cleanUrl.removePrefix("https://")
        if (cleanUrl.startsWith("http://")) cleanUrl = cleanUrl.removePrefix("http://")
        if (!showFullUrl) {
            if (cleanUrl.startsWith("www.")) cleanUrl = cleanUrl.removePrefix("www.")
            cleanUrl = cleanUrl.substringBefore("/")
        }
        return cleanUrl
    }

    val textState = rememberTextFieldState()
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(url, isEditing, editText) {
        val targetText = if (!isEditing) formatUrl(url) else editText
        if (textState.text.toString() != targetText) {
            textState.edit {
                replace(0, length, targetText)
                placeCursorAtEnd()
            }
        }
    }

    LaunchedEffect(isEditing) {
        if (isEditing) {
            kotlinx.coroutines.delay(80)
            try {
                focusRequester.requestFocus()
                keyboardController?.show()
            } catch (_: Exception) {
            }
        }
    }

    LaunchedEffect(textState) {
        snapshotFlow { textState.text.toString() }
            .distinctUntilChanged()
            .collect { typed ->
                if (isEditing && typed != editText) {
                    onEditTextChanged(typed)
                }
            }
    }

    val pillShape = RoundedCornerShape(14.dp)
    val pillBackground = if (isWallpaperActive) {
        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.88f)
    } else {
        MaterialTheme.colorScheme.surfaceVariant
    }
    val outerBarColor = if (isWallpaperActive || isEditing) Color.Transparent else MaterialTheme.colorScheme.background
    val hasPageUrl = !isWallpaperActive && url.isNotBlank() && url != "about:blank"
    val pillBorderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)
    val swipeThresholdPx = with(LocalDensity.current) { 22.dp.toPx() }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(outerBarColor)
            .then(modifier)
            .swipeForFullscreenGesture(
                enabled = swipeFullscreenEnabled && !isEditing && hasPageUrl,
                isBarBottom = isBarBottom,
                swipeThresholdPx = swipeThresholdPx,
                haptic = haptic,
                onEnterImmersiveFullscreen = onEnterImmersiveFullscreen,
            )
            .height(barHeight)
            .padding(horizontal = if (isLandscape) 12.dp else 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .height(pillHeight)
                .clip(pillShape)
                .background(pillBackground)
                .border(1.dp, pillBorderColor, pillShape)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(pillHeight)
                    .padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                UhAddressBarLeadingIcons(
                    isEditing = isEditing,
                    iconState = iconState,
                    scriptMatchCount = scriptMatchCount,
                    isCaptureActive = isCaptureActive,
                    searchEngine = searchEngine,
                    onScriptMenuClick = onScriptMenuClick,
                    onSearchEngineClick = onSearchEngineClick,
                    onLockClick = onLockClick,
                )

                Spacer(modifier = Modifier.width(2.dp))

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(pillHeight),
                    contentAlignment = Alignment.CenterStart
                ) {
                    if (isEditing) {
                        val cursorAccent = MaterialTheme.colorScheme.primary
                        val showVoiceShortcut = textState.text.isEmpty() &&
                            onVoiceSearchClick != null &&
                            SettingsPrefs.getBool(context, SettingsPrefs.K_SEARCH_VOICE, true)
                        val showQrShortcut = textState.text.isEmpty() && onQrScanClick != null
                        val trailingReserveDp = when {
                            textState.text.isNotEmpty() -> 40.dp
                            showVoiceShortcut && showQrShortcut -> 74.dp
                            showVoiceShortcut || showQrShortcut -> 38.dp
                            else -> 4.dp
                        }
                        CompositionLocalProvider(
                            LocalTextSelectionColors provides TextSelectionColors(
                                handleColor = cursorAccent,
                                backgroundColor = cursorAccent.copy(alpha = 0.28f)
                            )
                        ) {
                            BasicTextField(
                                state = textState,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(end = trailingReserveDp)
                                    .focusRequester(focusRequester)
                                    .background(Color.Transparent),
                                textStyle = TextStyle(color = MaterialTheme.colorScheme.onSurface, fontSize = 14.sp),
                                cursorBrush = SolidColor(cursorAccent),
                                lineLimits = TextFieldLineLimits.SingleLine,
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                                onKeyboardAction = KeyboardActionHandler {
                                    if (textState.text.isNotBlank()) onSubmit(textState.text.toString())
                                },
                                decorator = { innerTextField ->
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(pillHeight),
                                        contentAlignment = Alignment.CenterStart
                                    ) {
                                        if (textState.text.isEmpty()) {
                                            Text(
                                                "Search or type URL",
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                fontSize = 14.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        innerTextField()
                                    }
                                }
                            )
                        }
                        if (textState.text.isNotEmpty()) {
                            IconButton(
                                onClick = {
                                    textState.edit {
                                        replace(0, length, "")
                                        placeCursorAtEnd()
                                    }
                                    onClear()
                                },
                                modifier = Modifier
                                    .align(Alignment.CenterEnd)
                                    .width(38.dp)
                                    .height(pillHeight)
                            ) {
                                Icon(
                                    painter = uhIconPainter(id = UhIconId.IC_CLOSE),
                                    contentDescription = "Clear",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        } else if (showVoiceShortcut || showQrShortcut) {
                            Row(
                                modifier = Modifier.align(Alignment.CenterEnd),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (showVoiceShortcut) {
                                    IconButton(
                                        onClick = { onVoiceSearchClick() },
                                        modifier = Modifier
                                            .width(36.dp)
                                            .height(pillHeight),
                                    ) {
                                        Icon(
                                            painter = uhIconPainter(id = UhIconId.UH_IC_MICROPHONE_24),
                                            contentDescription = "Voice search",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                }
                                if (showQrShortcut) {
                                    IconButton(
                                        onClick = { onQrScanClick() },
                                        modifier = Modifier
                                            .width(36.dp)
                                            .height(pillHeight),
                                    ) {
                                        Icon(
                                            painter = uhIconPainter(id = UhIconId.UH_IC_QR_CODE_24),
                                            contentDescription = "Scan QR code",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                }
                            }
                        }
                    } else {
                        Text(
                            text = if (url.isBlank() || url == "about:blank") "Search or type URL" else formatUrl(url),
                            color = if (url.isBlank() || url == "about:blank") {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                            fontSize = 14.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 4.dp)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null
                                ) { onEditStart() }
                        )
                    }
                }

                UhAddressBarTrailingActions(
                    tabCount = tabCount,
                    isEditing = isEditing,
                    hasPageUrl = hasPageUrl,
                    isLoading = isLoading,
                    isDesktopMode = isDesktopMode,
                    isPrivate = isPrivate,
                    isCurrentTabPinned = isCurrentTabPinned,
                    isCurrentTabMuted = isCurrentTabMuted,
                    zoomPercent = zoomPercent,
                    isReaderEligible = isReaderEligible,
                    isReaderActive = isReaderActive,
                    onModeBadgeClick = onModeBadgeClick,
                    onReaderClick = onReaderClick,
                    onReloadStopClick = onReloadStopClick,
                    onTabCountClick = onTabCountClick,
                    onMenuClick = onMenuClick,
                    onQuickNewTab = onQuickNewTab,
                    onQuickNewPrivateTab = onQuickNewPrivateTab,
                    onQuickDuplicateTab = onQuickDuplicateTab,
                    onQuickTogglePinTab = onQuickTogglePinTab,
                    onQuickToggleMuteTab = onQuickToggleMuteTab,
                    onQuickCloseCurrentTab = onQuickCloseCurrentTab,
                    onQuickCloseAllTabs = onQuickCloseAllTabs,
                )
            }

            val activeLoad = !isEditing && isLoading && progress in 1..99
            var showProgressTrack by remember { mutableStateOf(activeLoad) }
            LaunchedEffect(activeLoad) {
                if (activeLoad) {
                    showProgressTrack = true
                } else if (showProgressTrack) {
                    kotlinx.coroutines.delay(180L)
                    showProgressTrack = false
                }
            }
            if (showProgressTrack) {
                val targetFraction = if (activeLoad) (progress / 100f).coerceIn(0.06f, 0.96f) else 1f
                val animatedFraction by animateFloatAsState(
                    targetValue = targetFraction,
                    animationSpec = tween(durationMillis = 160, easing = FastOutSlowInEasing),
                    label = "uh_bar_progress",
                )
                val barAlpha by animateFloatAsState(
                    targetValue = if (activeLoad) 1f else 0f,
                    animationSpec = tween(durationMillis = 160, easing = FastOutSlowInEasing),
                    label = "uh_bar_progress_alpha",
                )
                LinearProgressIndicator(
                    progress = { animatedFraction },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(2.5.dp)
                        .alpha(barAlpha),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = Color.Transparent,
                )
            }
        }
    }
}

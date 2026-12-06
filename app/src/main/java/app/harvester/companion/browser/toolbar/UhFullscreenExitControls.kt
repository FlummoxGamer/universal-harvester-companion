package app.harvester.companion.browser.toolbar

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.harvester.companion.R
import kotlinx.coroutines.delay
import kotlin.math.abs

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
                painter = painterResource(id = R.drawable.uh_ic_fullscreen_exit_24),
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

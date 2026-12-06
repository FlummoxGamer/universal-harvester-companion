package app.harvester.companion.browser.toolbar

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import kotlin.math.abs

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

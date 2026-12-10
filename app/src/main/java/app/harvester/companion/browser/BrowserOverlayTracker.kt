package app.harvester.companion.browser

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicInteger

/**
 * Ref-counted tracker signaling when any native bottom sheet, dialog, or modal overlay
 * is displayed above the browser viewport so auto-hide toolbar gestures pause cleanly.
 */
object BrowserOverlayTracker {
    private val activeCount = AtomicInteger(0)
    private val _hasBlockingOverlay = MutableStateFlow(false)
    val hasBlockingOverlay: StateFlow<Boolean> = _hasBlockingOverlay.asStateFlow()

    fun acquire() {
        val next = activeCount.incrementAndGet()
        if (next > 0 && !_hasBlockingOverlay.value) {
            _hasBlockingOverlay.value = true
        }
    }

    fun release() {
        while (true) {
            val cur = activeCount.get()
            if (cur <= 0) {
                if (_hasBlockingOverlay.value) _hasBlockingOverlay.value = false
                return
            }
            val next = cur - 1
            if (activeCount.compareAndSet(cur, next)) {
                if (next == 0 && _hasBlockingOverlay.value) {
                    _hasBlockingOverlay.value = false
                }
                return
            }
        }
    }
}

@Composable
fun TrackBrowserBlockingOverlay() {
    DisposableEffect(Unit) {
        BrowserOverlayTracker.acquire()
        onDispose { BrowserOverlayTracker.release() }
    }
}

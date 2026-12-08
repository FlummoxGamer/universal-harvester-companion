package app.harvester.companion.media

import android.util.Rational
import mozilla.components.browser.state.state.TabSessionState
import mozilla.components.concept.engine.mediasession.MediaSession
import kotlin.math.roundToInt

internal object UhMediaPipHelper {

    fun hasActivePlayingVideo(selectedTab: TabSessionState?, snap: UhMediaSnapshot): Boolean {
        if (selectedTab == null) return false
        if (selectedTab.content.fullScreen) return true
        val ms = selectedTab.mediaSessionState
        if (ms != null && ms.playbackState == MediaSession.PlaybackState.PLAYING) {
            if (snap.tabId == selectedTab.id && snap.updatedAtMs > 0L) {
                return snap.hasVideo || ms.fullscreen
            }
            return true
        }
        val fresh = (System.currentTimeMillis() - snap.updatedAtMs) < 15_000L
        return fresh && snap.isPlaying && snap.hasVideo && (snap.tabId.isBlank() || snap.tabId == selectedTab.id)
    }

    fun resolveActiveVideoAspectRatio(snap: UhMediaSnapshot): Rational {
        val w = snap.videoWidth
        val h = snap.videoHeight
        if (w <= 0 || h <= 0) return Rational(16, 9)
        val rawRatio = w.toFloat() / h.toFloat()
        val clamped = rawRatio.coerceIn(0.42f, 2.39f)
        val scaledW = (clamped * 1000f).roundToInt().coerceAtLeast(420)
        return Rational(scaledW, 1000)
    }
}

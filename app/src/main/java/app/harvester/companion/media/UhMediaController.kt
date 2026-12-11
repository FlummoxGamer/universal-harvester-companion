package app.harvester.companion.media

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.util.Rational
import androidx.core.content.ContextCompat
import app.harvester.companion.GeckoWebExtensionBridge
import app.harvester.companion.UHLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import mozilla.components.browser.state.selector.selectedTab
import mozilla.components.browser.state.state.TabSessionState
import mozilla.components.browser.state.store.BrowserStore
import mozilla.components.concept.engine.mediasession.MediaSession
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicBoolean

data class UhMediaSnapshot(
    val tabId: String = "",
    val title: String = "",
    val artist: String = "",
    val pageUrl: String = "",
    val artworkUrl: String = "",
    val artworkBitmap: Bitmap? = null,
    val isPrivate: Boolean = false,
    val isPlaying: Boolean = false,
    val isActive: Boolean = false,
    val hasVideo: Boolean = false,
    val durationMs: Long = 0L,
    val positionMs: Long = 0L,
    val playbackRate: Float = 1f,
    val videoWidth: Int = 0,
    val videoHeight: Int = 0,
    val updatedAtMs: Long = 0L,
)

/**
 * Unified Media Playback State & Control Hub for UH Browser.
 */
object UhMediaController {

    private val initialized = AtomicBoolean(false)
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var storeRef: BrowserStore? = null

    @Volatile
    private var activeTabId: String = ""

    @Volatile
    private var webCache = WebMediaCache()

    @Volatile
    private var geckoArtworkBitmap: Bitmap? = null

    @Volatile
    private var geckoArtworkKey: String = ""

    private val _state = MutableStateFlow(UhMediaSnapshot())
    val state: StateFlow<UhMediaSnapshot> = _state.asStateFlow()

    fun init(ctx: Context, store: BrowserStore) {
        if (!initialized.compareAndSet(false, true)) return
        appContext = ctx.applicationContext
        storeRef = store

        ioScope.launch {
            store.stateFlow.collect { browserState ->
                val tabs = browserState.tabs
                val playingTab = tabs.firstOrNull {
                    it.mediaSessionState?.playbackState == MediaSession.PlaybackState.PLAYING
                }
                val pausedTab = tabs.firstOrNull {
                    it.id == activeTabId &&
                        it.mediaSessionState?.playbackState == MediaSession.PlaybackState.PAUSED
                } ?: tabs.firstOrNull {
                    it.mediaSessionState?.playbackState == MediaSession.PlaybackState.PAUSED
                }

                val targetTab = playingTab ?: pausedTab
                if (targetTab != null) {
                    activeTabId = targetTab.id
                    reconcileFromTab(targetTab)
                } else {
                    val sel = browserState.selectedTab
                    val webFresh = (System.currentTimeMillis() - webCache.lastUpdateMs) < 12_000L
                    if (sel != null && webFresh && (webCache.playing || _state.value.isActive)) {
                        activeTabId = sel.id
                        reconcileFromWebOnly(sel)
                    } else if (_state.value.isActive) {
                        clearMediaState()
                    }
                }
            }
        }
    }

    fun onWebMediaState(json: JSONObject) {
        val active = json.optBoolean("active", false)
        if (!active) {
            webCache = webCache.copy(playing = false, hasVideo = false, lastUpdateMs = 0L)
            val tab = findActiveTab()
            val geckoPlaying = tab?.mediaSessionState?.playbackState == MediaSession.PlaybackState.PLAYING
            val geckoPaused = tab?.mediaSessionState?.playbackState == MediaSession.PlaybackState.PAUSED
            if (!geckoPlaying && !geckoPaused) {
                clearMediaState()
            } else {
                reconcileFromTab(tab)
            }
            return
        }

        val durSec = json.optDouble("durationSec", 0.0)
        val posSec = json.optDouble("positionSec", 0.0)
        webCache = WebMediaCache(
            title = json.optString("title", "").trim(),
            artist = json.optString("artist", "").trim(),
            artworkUrl = json.optString("artworkUrl", "").trim(),
            pageUrl = json.optString("pageUrl", "").trim(),
            playing = json.optBoolean("playing", false),
            hasVideo = json.optBoolean("hasVideo", false),
            durationMs = if (durSec.isFinite() && durSec > 0.0) (durSec * 1000.0).toLong() else 0L,
            positionMs = if (posSec.isFinite() && posSec >= 0.0) (posSec * 1000.0).toLong() else 0L,
            videoWidth = json.optInt("videoWidth", 0).coerceAtLeast(0),
            videoHeight = json.optInt("videoHeight", 0).coerceAtLeast(0),
            lastUpdateMs = System.currentTimeMillis(),
        )

        val tab = findActiveTab() ?: storeRef?.state?.selectedTab
        if (tab != null) {
            activeTabId = tab.id
            if (tab.mediaSessionState != null) {
                reconcileFromTab(tab)
            } else {
                reconcileFromWebOnly(tab)
            }
        }
    }

    private fun reconcileFromTab(tab: TabSessionState) {
        val snapshot = UhMediaStateReconciler.buildSnapshotFromTab(
            tab = tab,
            web = webCache,
            geckoArtworkBitmap = geckoArtworkBitmap,
            geckoArtworkKey = geckoArtworkKey,
            ioScope = ioScope,
            onNewArtworkKey = { artKey ->
                geckoArtworkKey = artKey
                geckoArtworkBitmap = null
            },
            onGeckoArtworkLoaded = { artKey, bmp ->
                if (geckoArtworkKey == artKey) {
                    geckoArtworkBitmap = bmp
                    updateArtworkInState(bmp)
                }
            },
            onFetchWebArtwork = ::fetchArtworkAsync,
        )
        if (snapshot == null) {
            clearMediaState()
        } else {
            publishSnapshot(snapshot)
        }
    }

    private fun reconcileFromWebOnly(tab: TabSessionState) {
        publishSnapshot(
            UhMediaStateReconciler.buildSnapshotFromWebOnly(
                tab = tab,
                web = webCache,
                onFetchWebArtwork = ::fetchArtworkAsync,
            ),
        )
    }

    private fun publishSnapshot(snapshot: UhMediaSnapshot) {
        val prev = _state.value
        _state.value = snapshot
        val ctx = appContext ?: return
        try {
            val useForegroundStart = snapshot.isPlaying && !prev.isPlaying
            val intent = Intent(ctx, UhMediaSessionService::class.java).apply {
                action = UhMediaSessionService.ACTION_SYNC_STATE
                putExtra(UhMediaSessionService.EXTRA_STARTED_IN_FOREGROUND, useForegroundStart)
            }
            if (useForegroundStart) {
                app.harvester.companion.safeStartForegroundService(ctx, intent, "media")
            } else {
                ctx.startService(intent)
            }
        } catch (e: Exception) {
            UHLog.w("media", "Failed notifying UhMediaSessionService: ${e.message}")
        }
    }

    private fun updateArtworkInState(bitmap: Bitmap) {
        val cur = _state.value
        if (!cur.isActive || cur.isPrivate) return
        _state.update { it.copy(artworkBitmap = bitmap, updatedAtMs = System.currentTimeMillis()) }
        val ctx = appContext ?: return
        try {
            ctx.startService(Intent(ctx, UhMediaSessionService::class.java).apply {
                action = UhMediaSessionService.ACTION_SYNC_STATE
            })
        } catch (_: Exception) {}
    }

    private fun fetchArtworkAsync(url: String) {
        ioScope.launch {
            val bmp = UhMediaMetadataHelper.fetchArtworkSync(url) ?: return@launch
            if (_state.value.artworkUrl == url) {
                updateArtworkInState(bmp)
            }
        }
    }

    private fun clearMediaState() {
        val wasActive = _state.value.isActive
        _state.value = UhMediaSnapshot()
        activeTabId = ""
        geckoArtworkBitmap = null
        geckoArtworkKey = ""
        if (wasActive) {
            val ctx = appContext ?: return
            try {
                ctx.stopService(Intent(ctx, UhMediaSessionService::class.java))
            } catch (_: Exception) {}
        }
    }

    fun play() {
        mainHandler.post { try { findActiveTab()?.mediaSessionState?.controller?.play() } catch (_: Exception) {} }
        GeckoWebExtensionBridge.sendMediaControlAction("PLAY")
        _state.update { if (it.isActive) it.copy(isPlaying = true, playbackRate = 1f) else it }
    }

    fun pause() {
        mainHandler.post { try { findActiveTab()?.mediaSessionState?.controller?.pause() } catch (_: Exception) {} }
        GeckoWebExtensionBridge.sendMediaControlAction("PAUSE")
        _state.update { if (it.isActive) it.copy(isPlaying = false, playbackRate = 0f) else it }
    }

    fun togglePlayPause() {
        if (_state.value.isPlaying) pause() else play()
    }

    fun seekRelative(deltaSec: Long) {
        val cur = _state.value
        val curSec = (cur.positionMs / 1000.0).coerceAtLeast(0.0)
        val durSec = if (cur.durationMs > 0L) cur.durationMs / 1000.0 else Double.MAX_VALUE
        val targetSec = (curSec + deltaSec).coerceIn(0.0, durSec)

        mainHandler.post {
            try { findActiveTab()?.mediaSessionState?.controller?.seekTo(targetSec, fast = false) } catch (_: Exception) {}
        }
        GeckoWebExtensionBridge.sendMediaControlAction("SEEK_RELATIVE", deltaSec = deltaSec.toDouble())
        _state.update { it.copy(positionMs = (targetSec * 1000.0).toLong(), updatedAtMs = System.currentTimeMillis()) }
    }

    fun seekTo(positionMs: Long) {
        val safeMs = positionMs.coerceAtLeast(0L)
        val targetSec = safeMs / 1000.0
        mainHandler.post {
            try { findActiveTab()?.mediaSessionState?.controller?.seekTo(targetSec, fast = false) } catch (_: Exception) {}
        }
        GeckoWebExtensionBridge.sendMediaControlAction("SEEK_TO", positionSec = targetSec)
        _state.update { it.copy(positionMs = safeMs, updatedAtMs = System.currentTimeMillis()) }
    }

    fun nextTrack() {
        mainHandler.post { try { findActiveTab()?.mediaSessionState?.controller?.nextTrack() } catch (_: Exception) {} }
        GeckoWebExtensionBridge.sendMediaControlAction("NEXT")
    }

    fun previousTrack() {
        mainHandler.post { try { findActiveTab()?.mediaSessionState?.controller?.previousTrack() } catch (_: Exception) {} }
        GeckoWebExtensionBridge.sendMediaControlAction("PREV")
    }

    fun stopAndDismiss() {
        mainHandler.post {
            try {
                val ctrl = findActiveTab()?.mediaSessionState?.controller
                ctrl?.pause()
                ctrl?.stop()
            } catch (_: Exception) {}
        }
        GeckoWebExtensionBridge.sendMediaControlAction("PAUSE")
        clearMediaState()
    }

    fun hasActivePlayingVideo(selectedTab: TabSessionState?): Boolean =
        UhMediaPipHelper.hasActivePlayingVideo(selectedTab, _state.value)

    fun resolveActiveVideoAspectRatio(): Rational =
        UhMediaPipHelper.resolveActiveVideoAspectRatio(_state.value)

    private fun findActiveTab(): TabSessionState? {
        val st = storeRef?.state ?: return null
        if (activeTabId.isNotBlank()) {
            st.tabs.firstOrNull { it.id == activeTabId }?.let { return it }
        }
        return st.tabs.firstOrNull {
            it.mediaSessionState?.playbackState == MediaSession.PlaybackState.PLAYING
        } ?: st.selectedTab
    }
}

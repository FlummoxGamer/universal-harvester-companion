package app.harvester.companion.media

import android.graphics.Bitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import mozilla.components.browser.state.state.TabSessionState
import mozilla.components.concept.engine.mediasession.MediaSession

internal data class WebMediaCache(
    val title: String = "",
    val artist: String = "",
    val artworkUrl: String = "",
    val pageUrl: String = "",
    val playing: Boolean = false,
    val hasVideo: Boolean = false,
    val durationMs: Long = 0L,
    val positionMs: Long = 0L,
    val videoWidth: Int = 0,
    val videoHeight: Int = 0,
    val lastUpdateMs: Long = 0L,
)

internal object UhMediaStateReconciler {

    fun buildSnapshotFromTab(
        tab: TabSessionState,
        web: WebMediaCache,
        geckoArtworkBitmap: Bitmap?,
        geckoArtworkKey: String,
        ioScope: CoroutineScope,
        onNewArtworkKey: (String) -> Unit,
        onGeckoArtworkLoaded: (artKey: String, bitmap: Bitmap) -> Unit,
        onFetchWebArtwork: (String) -> Unit,
    ): UhMediaSnapshot? {
        val ms = tab.mediaSessionState ?: return null
        val isPrivate = tab.content.private
        val pageUrl = tab.content.url.ifBlank { web.pageUrl }
        val isPlaying = ms.playbackState == MediaSession.PlaybackState.PLAYING
        val isPaused = ms.playbackState == MediaSession.PlaybackState.PAUSED
        if (!isPlaying && !isPaused) return null

        val rawTitle = UhMediaMetadataHelper.pickCleanTitle(
            ms.metadata?.title,
            web.title,
            tab.content.title,
            pageUrl,
        )
        val rawArtist = UhMediaMetadataHelper.pickCleanArtist(
            ms.metadata?.artist,
            ms.metadata?.album,
            web.artist,
            pageUrl,
        )

        val geckoDur = ms.positionState?.duration ?: 0.0
        val geckoPos = ms.positionState?.position ?: 0.0
        val durationMs = when {
            geckoDur.isFinite() && geckoDur > 0.0 -> (geckoDur * 1000.0).toLong()
            web.durationMs > 0L -> web.durationMs
            else -> 0L
        }
        val positionMs = when {
            geckoPos.isFinite() && geckoPos >= 0.0 -> (geckoPos * 1000.0).toLong()
            web.positionMs > 0L -> web.positionMs
            else -> 0L
        }
        val rate = (ms.positionState?.playbackRate ?: 1.0).toFloat().coerceIn(0.25f, 4f)

        val artKey = "${tab.id}|$rawTitle|$pageUrl"
        if (!isPrivate && geckoArtworkKey != artKey) {
            onNewArtworkKey(artKey)
            val getter = ms.metadata?.getArtwork
            if (getter != null) {
                ioScope.launch {
                    try {
                        val bmp = getter.invoke()
                        if (bmp != null && !bmp.isRecycled) {
                            onGeckoArtworkLoaded(artKey, bmp)
                        }
                    } catch (_: Exception) {}
                }
            }
        }

        val cachedArt = if (isPrivate) {
            null
        } else {
            geckoArtworkBitmap ?: UhMediaMetadataHelper.getCachedArtwork(web.artworkUrl)
        }

        if (!isPrivate && cachedArt == null && web.artworkUrl.isNotBlank()) {
            onFetchWebArtwork(web.artworkUrl)
        }

        return UhMediaSnapshot(
            tabId = tab.id,
            title = if (isPrivate) "Private Media" else rawTitle,
            artist = if (isPrivate) "Private Browsing" else rawArtist,
            pageUrl = pageUrl,
            artworkUrl = if (isPrivate) "" else web.artworkUrl,
            artworkBitmap = cachedArt,
            isPrivate = isPrivate,
            isPlaying = isPlaying,
            isActive = true,
            hasVideo = web.hasVideo || tab.content.fullScreen || ms.fullscreen,
            durationMs = durationMs,
            positionMs = positionMs,
            playbackRate = if (isPlaying) rate else 0f,
            videoWidth = web.videoWidth,
            videoHeight = web.videoHeight,
            updatedAtMs = System.currentTimeMillis(),
        )
    }

    fun buildSnapshotFromWebOnly(
        tab: TabSessionState,
        web: WebMediaCache,
        onFetchWebArtwork: (String) -> Unit,
    ): UhMediaSnapshot {
        val isPrivate = tab.content.private
        val pageUrl = tab.content.url.ifBlank { web.pageUrl }
        val rawTitle = UhMediaMetadataHelper.pickCleanTitle(web.title, tab.content.title, null, pageUrl)
        val rawArtist = UhMediaMetadataHelper.pickCleanArtist(web.artist, null, null, pageUrl)
        val cachedArt = if (isPrivate) null else UhMediaMetadataHelper.getCachedArtwork(web.artworkUrl)
        if (!isPrivate && cachedArt == null && web.artworkUrl.isNotBlank()) {
            onFetchWebArtwork(web.artworkUrl)
        }

        return UhMediaSnapshot(
            tabId = tab.id,
            title = if (isPrivate) "Private Media" else rawTitle,
            artist = if (isPrivate) "Private Browsing" else rawArtist,
            pageUrl = pageUrl,
            artworkUrl = if (isPrivate) "" else web.artworkUrl,
            artworkBitmap = cachedArt,
            isPrivate = isPrivate,
            isPlaying = web.playing,
            isActive = true,
            hasVideo = web.hasVideo || tab.content.fullScreen,
            durationMs = web.durationMs,
            positionMs = web.positionMs,
            playbackRate = if (web.playing) 1f else 0f,
            videoWidth = web.videoWidth,
            videoHeight = web.videoHeight,
            updatedAtMs = System.currentTimeMillis(),
        )
    }
}

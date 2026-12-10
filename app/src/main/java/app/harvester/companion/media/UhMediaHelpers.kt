package app.harvester.companion.media

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import android.util.Rational
import app.harvester.companion.core.network.UhHttpClient
import java.net.URI
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import mozilla.components.browser.state.state.TabSessionState
import mozilla.components.concept.engine.mediasession.MediaSession
import okhttp3.Request

// --- Section: UhMediaMetadataHelper ---

internal object UhMediaMetadataHelper {

    private val artworkCache = object : LruCache<String, Bitmap>(12) {}

    fun getCachedArtwork(url: String): Bitmap? =
        url.takeIf { it.isNotBlank() }?.let { artworkCache.get(it) }

    fun fetchArtworkSync(url: String): Bitmap? {
        if (!url.startsWith("http://") && !url.startsWith("https://")) return null
        artworkCache.get(url)?.let { return it }
        return try {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", UhHttpClient.DEFAULT_USER_AGENT)
                .build()
            UhHttpClient.client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val bytes = resp.body?.bytes() ?: return@use null
                if (bytes.isEmpty() || bytes.size > 4 * 1024 * 1024) return@use null

                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                var sample = 1
                while (bounds.outWidth / sample > 512 || bounds.outHeight / sample > 512) {
                    sample *= 2
                }
                val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return@use null
                artworkCache.put(url, bmp)
                bmp
            }
        } catch (_: Exception) {
            null
        }
    }

    fun pickCleanTitle(vararg candidates: String?): String {
        val url = candidates.lastOrNull().orEmpty()
        for (i in 0 until candidates.size - 1) {
            val raw = candidates[i]?.trim().orEmpty()
            if (raw.isNotBlank() && !looksLikeUrl(raw)) {
                return raw
                    .replace(Regex("\\s*-\\s*YouTube\\s*$", RegexOption.IGNORE_CASE), "")
                    .trim()
                    .ifBlank { raw }
            }
        }
        return friendlySiteName(url)
    }

    fun pickCleanArtist(vararg candidates: String?): String {
        val url = candidates.lastOrNull().orEmpty()
        for (i in 0 until candidates.size - 1) {
            val raw = candidates[i]?.trim().orEmpty()
            if (raw.isNotBlank() && !looksLikeUrl(raw)) {
                return raw
            }
        }
        return cleanHost(url).ifBlank { "UH Browser" }
    }

    private fun looksLikeUrl(value: String?): Boolean {
        val t = value?.trim().orEmpty()
        if (t.isBlank()) return true
        if (t.startsWith("http://", ignoreCase = true) ||
            t.startsWith("https://", ignoreCase = true) ||
            t.startsWith("about:", ignoreCase = true) ||
            t.startsWith("blob:", ignoreCase = true)
        ) return true
        if (!t.contains(' ') && t.contains('.') && t.contains('/')) return true
        return false
    }

    private fun cleanHost(url: String): String {
        if (url.isBlank()) return ""
        return try {
            val h = URI(url).host.orEmpty().lowercase(Locale.ROOT)
            h.removePrefix("www.").removePrefix("m.")
        } catch (_: Exception) {
            url.removePrefix("https://").removePrefix("http://")
                .substringBefore('/')
                .lowercase(Locale.ROOT)
                .removePrefix("www.")
                .removePrefix("m.")
        }
    }

    private fun friendlySiteName(url: String): String {
        val host = cleanHost(url)
        if (host.isBlank()) return "Playing Media"
        return when {
            host == "youtube.com" || host == "youtu.be" || host.endsWith(".youtube.com") -> "YouTube"
            host == "music.youtube.com" -> "YouTube Music"
            host == "twitch.tv" || host.endsWith(".twitch.tv") -> "Twitch"
            host == "vimeo.com" -> "Vimeo"
            host == "spotify.com" || host.endsWith(".spotify.com") -> "Spotify"
            host == "soundcloud.com" -> "SoundCloud"
            host == "dailymotion.com" -> "Dailymotion"
            else -> host.substringBefore('.').replaceFirstChar {
                if (it.isLowerCase()) it.titlecase(Locale.ROOT) else it.toString()
            }.ifBlank { host }
        }
    }
}

// --- Section: UhMediaPipHelper ---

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

// --- Section: UhMediaStateReconciler ---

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

        val geckoDur = ms.positionState.duration
        val geckoPos = ms.positionState.position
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
        val rate = ms.positionState.playbackRate.toFloat().coerceIn(0.25f, 4f)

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

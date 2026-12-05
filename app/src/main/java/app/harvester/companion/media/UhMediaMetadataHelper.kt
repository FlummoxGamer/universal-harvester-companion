package app.harvester.companion.media

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import app.harvester.companion.core.network.UhHttpClient
import okhttp3.Request
import java.net.URI
import java.util.Locale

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

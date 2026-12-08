package app.harvester.companion.browser.reader

import android.content.Context
import app.harvester.companion.core.network.UhHttpClient
import okhttp3.FormBody
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Multi-voice online HTTP TTS fallback.
 * Primary path uses web session SSML synthesis so every selectable neural voice retains
 * its distinct vocal identity over HTTPS even if WebSockets return 403.
 * Secondary paths route through voice-mapped HTTP speech synthesis and language TTS.
 */
internal object NeuralTtsHttpFallback {

    private data class WebTtsSession(
        val ig: String,
        val iid: String,
        val key: String,
        val token: String,
        val cookieHeader: String,
        val fetchedAtMs: Long,
        val expiryIntervalMs: Long,
        val counter: AtomicInteger = AtomicInteger(1),
    ) {
        fun isExpired(): Boolean =
            (System.currentTimeMillis() - fetchedAtMs) > (expiryIntervalMs - 60_000L).coerceAtLeast(120_000L)
    }

    private const val WEB_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/143.0.0.0 Safari/537.36"

    private val sessionLock = Any()

    @Volatile
    private var cachedSession: WebTtsSession? = null

    private val igRegex = Regex("""IG:"([A-Za-z0-9_-]{8,64})"""")
    private val iidRegex = Regex("""data-iid="([^"]+)"""")
    private val paramsRegex = Regex("""params_AbusePreventionHelper\s*=\s*\[(\d+)\s*,\s*"([^"]+)"\s*,\s*(\d+)\]""")

    private val ttsHttpClient by lazy {
        UhHttpClient.client.newBuilder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(9, TimeUnit.SECONDS)
            .callTimeout(12, TimeUnit.SECONDS)
            .build()
    }

    fun synthesize(
        ctx: Context,
        rawText: String,
        voiceShortName: String,
        ssmlLang: String,
        ratePct: Int,
    ): SynthesizedChunk? {
        val cleanText = rawText.replace(Regex("\\s+"), " ").trim()
        if (cleanText.isEmpty()) return null

        // 1. Primary multi-voice neural HTTPS path (exact voiceShortName via SSML)
        val neuralBytes = synthesizeViaWebSsml(cleanText, voiceShortName, ssmlLang, ratePct)
        if (neuralBytes != null && NeuralTtsEndpointConfig.isValidAudioBytes(neuralBytes)) {
            return writeCachedChunk(ctx, neuralBytes, playbackSpeed = 1.0f)
        }

        // 2. Secondary per-voice HTTP fallback (mapped voice IDs, then language TTS)
        val segments = splitForHttpTts(cleanText)
        if (segments.isEmpty()) return null
        val tl = NeuralTtsVoiceCatalog.normalizeBaseLang(ssmlLang).ifBlank { "en" }
        val spec = NeuralTtsVoiceCatalog.findSpecByShortName(voiceShortName)
        val httpVoiceId = NeuralTtsVoiceCatalog.resolveHttpVoiceId(
            voiceShortName = voiceShortName,
            baseLang = tl,
            gender = spec?.gender ?: ReaderVoiceGender.MALE
        )
        val speedFactor = (1.0f + ratePct / 100f).coerceIn(0.6f, 2.0f)
        val merged = ByteArrayOutputStream(24 * 1024)

        for (seg in segments) {
            val encoded = runCatching { URLEncoder.encode(seg, "UTF-8") }.getOrNull() ?: continue
            val urls = NeuralTtsEndpointConfig.buildMultiVoiceHttpUrls(httpVoiceId, tl, encoded)
            var fetched: ByteArray? = null
            for (u in urls) {
                val req = NeuralTtsEndpointConfig.buildHttpFallbackRequest(u)
                try {
                    ttsHttpClient.newCall(req).execute().use { resp ->
                        if (resp.isSuccessful) {
                            val bytes = resp.body?.bytes()
                            if (NeuralTtsEndpointConfig.isValidAudioBytes(bytes)) {
                                fetched = bytes
                            }
                        }
                    }
                } catch (_: Exception) {}
                if (fetched != null) break
            }
            if (fetched == null) return null
            merged.write(fetched)
        }

        val allBytes = merged.toByteArray()
        if (!NeuralTtsEndpointConfig.isValidAudioBytes(allBytes)) return null
        return writeCachedChunk(ctx, allBytes, playbackSpeed = speedFactor)
    }

    private fun synthesizeViaWebSsml(
        text: String,
        voiceShortName: String,
        ssmlLang: String,
        ratePct: Int,
    ): ByteArray? {
        val segments = splitForHttpTts(text, maxLen = 600)
        if (segments.isEmpty()) return null
        val merged = ByteArrayOutputStream(28 * 1024)

        for (seg in segments) {
            var bytes = postWebSsmlOnce(seg, voiceShortName, ssmlLang, ratePct, forceRefresh = false)
            if (!NeuralTtsEndpointConfig.isValidAudioBytes(bytes)) {
                bytes = postWebSsmlOnce(seg, voiceShortName, ssmlLang, ratePct, forceRefresh = true)
            }
            if (bytes == null || !NeuralTtsEndpointConfig.isValidAudioBytes(bytes)) {
                return null
            }
            merged.write(bytes)
        }
        val out = merged.toByteArray()
        return if (NeuralTtsEndpointConfig.isValidAudioBytes(out)) out else null
    }

    private fun postWebSsmlOnce(
        text: String,
        voiceShortName: String,
        ssmlLang: String,
        ratePct: Int,
        forceRefresh: Boolean,
    ): ByteArray? {
        val session = obtainSession(forceRefresh) ?: return null
        val ssml = NeuralTtsEndpointConfig.buildSsml(text, voiceShortName, ssmlLang, ratePct)
        val seq = session.counter.getAndIncrement()
        val url = "https://www.bing.com/tfettts?isVertical=1&&IG=${session.ig}&IID=${session.iid}.$seq"
        val body = FormBody.Builder()
            .add("ssml", ssml)
            .add("token", session.token)
            .add("key", session.key)
            .build()

        val req = Request.Builder()
            .url(url)
            .post(body)
            .header("User-Agent", WEB_UA)
            .header("Origin", "https://www.bing.com")
            .header("Referer", "https://www.bing.com/translator")
            .header("Accept", "audio/mpeg, audio/*;q=0.9, */*;q=0.5")
            .apply {
                if (session.cookieHeader.isNotBlank()) {
                    header("Cookie", session.cookieHeader)
                }
            }
            .build()

        return try {
            ttsHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    if (resp.code == 401 || resp.code == 403 || resp.code == 429) {
                        invalidateSession(session)
                    }
                    return null
                }
                val bytes = resp.body?.bytes()
                if (NeuralTtsEndpointConfig.isValidAudioBytes(bytes)) bytes else null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun obtainSession(forceRefresh: Boolean): WebTtsSession? {
        val existing = cachedSession
        if (!forceRefresh && existing != null && !existing.isExpired()) {
            return existing
        }
        synchronized(sessionLock) {
            val recheck = cachedSession
            if (!forceRefresh && recheck != null && !recheck.isExpired()) {
                return recheck
            }
            val fresh = fetchWebSession()
            if (fresh != null) {
                cachedSession = fresh
            }
            return fresh
        }
    }

    private fun invalidateSession(stale: WebTtsSession) {
        synchronized(sessionLock) {
            if (cachedSession === stale) {
                cachedSession = null
            }
        }
    }

    private fun fetchWebSession(): WebTtsSession? {
        val req = Request.Builder()
            .url("https://www.bing.com/translator")
            .header("User-Agent", WEB_UA)
            .header("Accept-Language", "en-US,en;q=0.9")
            .build()

        return try {
            ttsHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val html = resp.body?.string().orEmpty()
                if (html.isBlank()) return null

                val ig = igRegex.find(html)?.groupValues?.getOrNull(1) ?: return null
                val iid = iidRegex.find(html)?.groupValues?.getOrNull(1) ?: "translator.5028"
                val params = paramsRegex.find(html) ?: return null
                val key = params.groupValues[1]
                val token = params.groupValues[2]
                val expiry = params.groupValues[3].toLongOrNull() ?: 3_600_000L

                val cookies = resp.headers("Set-Cookie")
                    .mapNotNull { raw -> raw.substringBefore(';').trim().takeIf { it.contains('=') } }
                    .joinToString("; ")

                WebTtsSession(
                    ig = ig,
                    iid = iid,
                    key = key,
                    token = token,
                    cookieHeader = cookies,
                    fetchedAtMs = System.currentTimeMillis(),
                    expiryIntervalMs = expiry,
                )
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun splitForHttpTts(text: String, maxLen: Int = 180): List<String> {
        val clean = text.replace(Regex("\\s+"), " ").trim()
        if (clean.length <= maxLen) return if (clean.isEmpty()) emptyList() else listOf(clean)
        val out = ArrayList<String>(4)
        var start = 0
        while (start < clean.length) {
            var end = (start + maxLen).coerceAtMost(clean.length)
            if (end < clean.length) {
                val space = clean.lastIndexOf(' ', end)
                if (space > start + 40) end = space
            }
            val piece = clean.substring(start, end).trim()
            if (piece.isNotEmpty()) out.add(piece)
            start = end
            while (start < clean.length && clean[start] == ' ') start++
        }
        return out
    }

    private fun writeCachedChunk(ctx: Context, bytes: ByteArray, playbackSpeed: Float): SynthesizedChunk? {
        return try {
            val dir = File(ctx.cacheDir, NeuralTtsEndpointConfig.CACHE_DIR_NAME).apply { mkdirs() }
            val file = File(dir, "http_${UUID.randomUUID().toString().replace("-", "")}.mp3")
            file.writeBytes(bytes)
            SynthesizedChunk(file, emptyList(), playbackSpeed = playbackSpeed)
        } catch (_: Exception) {
            null
        }
    }
}

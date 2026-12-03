package app.harvester.companion.browser.reader

import android.content.Context
import app.harvester.companion.UHLog
import app.harvester.companion.core.network.UhHttpClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

data class SynthesizedChunk(
    val audioFile: File,
    val words: List<WordMark>,
    val playbackSpeed: Float = 1.0f
)

/**
 * Synthesizes spoken audio chunks over WebSocket (with clock-skew retry and HTTP fallback)
 * and manages bounded lookahead prefetch caching.
 */
internal class NeuralTtsSynthesizer(
    private val scope: CoroutineScope,
) {
    private val prefetchCache = ConcurrentHashMap<String, CompletableDeferred<SynthesizedChunk?>>()
    private val ws403Logged = AtomicBoolean(false)

    @Volatile
    private var wsCooldownUntilMs = 0L

    fun resetWsCooldown() {
        wsCooldownUntilMs = 0L
    }

    fun cacheKey(text: String, voice: String, ratePct: Int): String =
        "$voice|$ratePct|${text.hashCode()}|${text.length}"

    fun putCachedChunk(text: String, voiceShortName: String, ratePct: Int, chunk: SynthesizedChunk) {
        val key = cacheKey(text, voiceShortName, ratePct)
        prefetchCache[key] = CompletableDeferred(chunk)
    }

    fun prefetch(ctx: Context, text: String, voiceShortName: String, ssmlLang: String, ratePct: Int) {
        val key = cacheKey(text, voiceShortName, ratePct)
        if (prefetchCache.containsKey(key)) return
        val deferred = CompletableDeferred<SynthesizedChunk?>()
        if (prefetchCache.putIfAbsent(key, deferred) != null) return
        if (prefetchCache.size > 8) {
            val oldest = prefetchCache.keys.firstOrNull { it != key }
            if (oldest != null) {
                prefetchCache.remove(oldest)?.let { d ->
                    if (d.isCompleted) {
                        runCatching { d.getCompleted()?.audioFile?.delete() }
                    }
                }
            }
        }
        scope.launch {
            val res = synthesizeWithSkewRetry(ctx, text, voiceShortName, ssmlLang, ratePct)
            deferred.complete(res)
        }
    }

    suspend fun fetchOrSynthesize(
        ctx: Context,
        text: String,
        voiceShortName: String,
        ssmlLang: String,
        ratePct: Int
    ): SynthesizedChunk? {
        val key = cacheKey(text, voiceShortName, ratePct)
        val existing = prefetchCache.remove(key)
        if (existing != null) {
            val cached = withTimeoutOrNull(NeuralTtsEndpointConfig.SYNTH_TIMEOUT_MS) { existing.await() }
            if (cached != null && cached.audioFile.exists() && cached.audioFile.length() >= 64L) {
                return cached
            }
        }
        return synthesizeWithSkewRetry(ctx, text, voiceShortName, ssmlLang, ratePct)
    }

    fun clearPrefetchCache() {
        val entries = prefetchCache.values.toList()
        prefetchCache.clear()
        entries.forEach { d ->
            if (d.isCompleted) {
                runCatching { d.getCompleted()?.audioFile?.delete() }
            } else {
                d.cancel()
            }
        }
    }

    suspend fun synthesizeWithSkewRetry(
        ctx: Context,
        rawText: String,
        voiceShortName: String,
        ssmlLang: String,
        ratePct: Int
    ): SynthesizedChunk? {
        val now = System.currentTimeMillis()
        if (now >= wsCooldownUntilMs) {
            val first = synthesizeOnce(ctx, rawText, voiceShortName, ssmlLang, ratePct)
            if (first.first != null) {
                wsCooldownUntilMs = 0L
                return first.first
            }
            if (first.second) {
                val second = synthesizeOnce(ctx, rawText, voiceShortName, ssmlLang, ratePct)
                if (second.first != null) {
                    wsCooldownUntilMs = 0L
                    return second.first
                }
            }
            wsCooldownUntilMs = System.currentTimeMillis() + NeuralTtsEndpointConfig.WS_COOLDOWN_MS
        }
        return synthesizeViaOnlineHttpTts(ctx, rawText, voiceShortName, ssmlLang, ratePct)
    }

    private suspend fun synthesizeOnce(
        ctx: Context,
        rawText: String,
        voiceShortName: String,
        ssmlLang: String,
        ratePct: Int
    ): Pair<SynthesizedChunk?, Boolean> {
        val text = rawText.trim()
        if (text.isEmpty()) return null to false

        val resultDeferred = CompletableDeferred<Pair<SynthesizedChunk?, Boolean>>()
        val connId = UUID.randomUUID().toString().replace("-", "")
        val reqId = UUID.randomUUID().toString().replace("-", "")
        val request = NeuralTtsEndpointConfig.buildWebSocketRequest(connId)
        val audioBuffer = ByteArrayOutputStream(28 * 1024)
        val words = mutableListOf<WordMark>()
        val ssml = NeuralTtsEndpointConfig.buildSsml(text, voiceShortName, ssmlLang, ratePct)

        var ws: WebSocket? = null
        try {
            ws = UhHttpClient.client.newWebSocket(request, object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    val ts = NeuralTtsEndpointConfig.utcTimestamp()
                    webSocket.send(NeuralTtsEndpointConfig.buildSpeechConfigMessage(ts))
                    webSocket.send(NeuralTtsEndpointConfig.buildSsmlMessage(reqId, ts, ssml))
                }

                override fun onMessage(webSocket: WebSocket, textMsg: String) {
                    if (textMsg.contains("Path:audio.metadata")) {
                        val idx = textMsg.indexOf("\r\n\r\n")
                        if (idx >= 0) {
                            NeuralTtsWordTracker.parseWordMetadata(textMsg.substring(idx + 4), words)
                        }
                    } else if (textMsg.contains("Path:turn.end")) {
                        val bytes = audioBuffer.toByteArray()
                        if (bytes.size >= 64) {
                            val dir = File(ctx.cacheDir, NeuralTtsEndpointConfig.CACHE_DIR_NAME).apply { mkdirs() }
                            val file = File(dir, "chunk_${reqId}.mp3")
                            runCatching { file.writeBytes(bytes) }
                            val aligned = NeuralTtsWordTracker.alignWordOffsetsToText(words, text)
                            resultDeferred.complete(SynthesizedChunk(file, aligned) to false)
                        } else {
                            resultDeferred.complete(null to false)
                        }
                        runCatching { webSocket.close(1000, "done") }
                    }
                }

                override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                    val arr = bytes.toByteArray()
                    if (arr.size < 2) return
                    val headerLen = ((arr[0].toInt() and 0xFF) shl 8) or (arr[1].toInt() and 0xFF)
                    val audioStart = 2 + headerLen
                    if (audioStart < arr.size) {
                        val headerStr = String(arr, 2, headerLen.coerceAtMost(arr.size - 2), Charsets.UTF_8)
                        if (headerStr.contains("Path:audio")) {
                            audioBuffer.write(arr, audioStart, arr.size - audioStart)
                        }
                    }
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    var skewUpdated = false
                    if (response?.code == 403) {
                        val dateHdr = response.header("Date")
                        if (!dateHdr.isNullOrBlank()) {
                            skewUpdated = NeuralTtsEndpointConfig.updateClockSkewFromHeader(dateHdr)
                        }
                    }
                    if (ws403Logged.compareAndSet(false, true)) {
                        UHLog.w(
                            "reader_tts",
                            "Neural TTS WS switched to online HTTP fallback (${response?.code}): ${t.message}"
                        )
                    }
                    if (!resultDeferred.isCompleted) resultDeferred.complete(null to skewUpdated)
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    if (!resultDeferred.isCompleted) resultDeferred.complete(null to false)
                }
            })

            val out = withTimeoutOrNull(NeuralTtsEndpointConfig.SYNTH_TIMEOUT_MS) { resultDeferred.await() }
            if (out == null) {
                runCatching { ws.cancel() }
                return null to false
            }
            return out
        } catch (e: Exception) {
            if (ws403Logged.compareAndSet(false, true)) {
                UHLog.w("reader_tts", "Neural TTS WS fallback engaged: ${e.message}")
            }
            runCatching { ws?.cancel() }
            return null to false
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

    private fun synthesizeViaOnlineHttpTts(
        ctx: Context,
        rawText: String,
        voiceShortName: String,
        langTag: String,
        ratePct: Int
    ): SynthesizedChunk? {
        val segments = splitForHttpTts(rawText)
        if (segments.isEmpty()) return null
        val tl = NeuralTtsVoiceCatalog.normalizeBaseLang(langTag).ifBlank { "en" }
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
                    UhHttpClient.client.newCall(req).execute().use { resp ->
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
        if (allBytes.size < 256) return null
        return try {
            val dir = File(ctx.cacheDir, NeuralTtsEndpointConfig.CACHE_DIR_NAME).apply { mkdirs() }
            val file = File(dir, "http_${UUID.randomUUID().toString().replace("-", "")}.mp3")
            file.writeBytes(allBytes)
            SynthesizedChunk(file, emptyList(), playbackSpeed = speedFactor)
        } catch (_: Exception) {
            null
        }
    }
}

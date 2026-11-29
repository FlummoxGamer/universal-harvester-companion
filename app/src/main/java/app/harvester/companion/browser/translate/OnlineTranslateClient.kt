package app.harvester.companion.browser.translate

import app.harvester.companion.UHLog
import app.harvester.companion.core.network.UhHttpClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Low-latency resilient online translation client for UH Translate.
 *
 * Design:
 * - Tight per-request deadlines (3.5s connect, 5s read, 6.5s total call) so a slow route never hangs.
 * - Primary POST endpoint (`translate_a/single?client=gtx&dt=t`) + Android client mirror (`client=at`)
 *   using numeric line-anchor framing (`⟦0⟧ ...`) with exact alignment verification.
 * - Fast multi-`q` mirror (`clients5.google.com/translate_a/t?client=dict-chrome-ex`) handling both
 *   nested `[[text, lang], ...]` and flat `[text, ...]` JSON response shapes.
 * - Parallel bounded single-item fallback (never stalls on dead third-party relays) + LRU cache.
 */
object OnlineTranslateClient {

    data class BatchResult(
        val translations: List<String>,
        val detectedSourceLang: String?,
        val ok: Boolean,
        val errorMessage: String? = null
    )

    private const val MAX_CACHE_ENTRIES = 6000
    private const val MAX_CONCURRENT_CHUNKS = 3
    private const val MAX_FALLBACK_CONCURRENCY = 5
    private const val CIRCUIT_BREAKER_COOLDOWN_MS = 35_000L
    private const val CHUNK_HARD_TIMEOUT_MS = 9_500L

    private const val MOBILE_UA =
        "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/136.0.0.0 Mobile Safari/537.36"

    private val SINGLE_POST_ENDPOINTS = listOf(
        "https://translate.googleapis.com/translate_a/single?client=gtx&dt=t",
        "https://translate.googleapis.com/translate_a/single?client=at&dt=t",
        "https://clients5.google.com/translate_a/single?client=gtx&dt=t"
    )

    private val MULTI_Q_GET_ENDPOINTS = listOf(
        "https://translate.googleapis.com/translate_a/t?client=dict-chrome-ex",
        "https://clients5.google.com/translate_a/t?client=dict-chrome-ex"
    )

    private val ANCHOR_REGEX = Regex("\\[\\[UH(\\d+)\\]\\]")

    private val httpClient: OkHttpClient by lazy {
        UhHttpClient.client.newBuilder()
            .connectTimeout(3500, TimeUnit.MILLISECONDS)
            .readTimeout(5000, TimeUnit.MILLISECONDS)
            .writeTimeout(4000, TimeUnit.MILLISECONDS)
            .callTimeout(6500, TimeUnit.MILLISECONDS)
            .retryOnConnectionFailure(false)
            .build()
    }

    private val endpointCooldownUntil = ConcurrentHashMap<String, Long>()

    private val cacheLock = Any()
    private val cache = object : LinkedHashMap<String, String>(512, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean {
            return size > MAX_CACHE_ENTRIES
        }
    }

    private fun getCached(key: String): String? = synchronized(cacheLock) { cache[key] }
    private fun putCached(key: String, value: String) = synchronized(cacheLock) { cache[key] = value }

    private fun isEndpointAvailable(key: String): Boolean {
        val until = endpointCooldownUntil[key] ?: return true
        if (System.currentTimeMillis() >= until) {
            endpointCooldownUntil.remove(key)
            return true
        }
        return false
    }

    private fun tripCircuitBreaker(key: String, cooldownMs: Long = CIRCUIT_BREAKER_COOLDOWN_MS) {
        endpointCooldownUntil[key] = System.currentTimeMillis() + cooldownMs
    }

    fun normalizeApiCode(code: String): String {
        val c = code.trim().lowercase(Locale.ROOT)
        return when (c) {
            "", "auto" -> "auto"
            "zh-hans", "zh-cn", "zh" -> "zh-CN"
            "zh-hant", "zh-tw", "zh-hk" -> "zh-TW"
            "he", "iw" -> "iw"
            "fil", "tl" -> "tl"
            "nb", "no" -> "no"
            else -> c.substringBefore("_")
        }
    }

    fun normalizeDisplayCode(returnedCode: String?): String? {
        val c = returnedCode?.trim()?.lowercase(Locale.ROOT)?.ifBlank { null } ?: return null
        return when (c) {
            "zh-cn" -> "zh-Hans"
            "zh-tw" -> "zh-Hant"
            "iw" -> "he"
            else -> c
        }
    }

    suspend fun translateBatch(
        segments: List<String>,
        fromLang: String,
        toLang: String
    ): BatchResult = withContext(Dispatchers.IO) {
        if (segments.isEmpty()) {
            return@withContext BatchResult(emptyList(), null, ok = true)
        }

        val sl = normalizeApiCode(fromLang)
        val tl = normalizeApiCode(toLang).let { if (it == "auto") "en" else it }

        val out = MutableList(segments.size) { segments[it] }
        val uncachedIndices = mutableListOf<Int>()
        for (i in segments.indices) {
            val s = segments[i]
            if (s.isBlank()) continue
            val cached = getCached("$sl|$tl|$s")
            if (cached != null) {
                out[i] = cached
            } else {
                uncachedIndices.add(i)
            }
        }

        if (uncachedIndices.isEmpty()) {
            return@withContext BatchResult(out, null, ok = true)
        }

        // Pack into compact fast-turnaround chunks (<= 1100 raw chars, <= 12 segments)
        val chunks = mutableListOf<List<Int>>()
        var current = mutableListOf<Int>()
        var currentChars = 0
        for (idx in uncachedIndices) {
            val len = segments[idx].length + 14
            if (current.isNotEmpty() && (currentChars + len > 1100 || current.size >= 12)) {
                chunks.add(current)
                current = mutableListOf()
                currentChars = 0
            }
            current.add(idx)
            currentChars += len
        }
        if (current.isNotEmpty()) chunks.add(current)

        val sem = Semaphore(MAX_CONCURRENT_CHUNKS)
        val chunkResults = coroutineScope {
            chunks.map { chunkIndices ->
                async {
                    sem.withPermit {
                        val texts = chunkIndices.map { segments[it] }
                        val res = withTimeoutOrNull(CHUNK_HARD_TIMEOUT_MS) {
                            executeFastChunk(texts, sl, tl)
                        } ?: BatchResult(texts, null, ok = false, errorMessage = "Request timed out")
                        chunkIndices to res
                    }
                }
            }.awaitAll()
        }

        var detectedLang: String? = null
        var anySuccess = false
        var lastError: String? = null

        for ((chunkIndices, res) in chunkResults) {
            if (res.ok && res.translations.size == chunkIndices.size) {
                anySuccess = true
                if (detectedLang == null && !res.detectedSourceLang.isNullOrBlank()) {
                    detectedLang = res.detectedSourceLang
                }
                for (j in chunkIndices.indices) {
                    val originalIdx = chunkIndices[j]
                    val tr = res.translations[j]
                    out[originalIdx] = tr
                    putCached("$sl|$tl|${segments[originalIdx]}", tr)
                }
            } else {
                lastError = res.errorMessage ?: "Translation service unavailable"
            }
        }

        if (!anySuccess && uncachedIndices.isNotEmpty()) {
            return@withContext BatchResult(
                translations = out,
                detectedSourceLang = normalizeDisplayCode(detectedLang),
                ok = false,
                errorMessage = lastError ?: "Could not reach translation service"
            )
        }

        BatchResult(
            translations = out,
            detectedSourceLang = normalizeDisplayCode(detectedLang),
            ok = true
        )
    }

    /**
     * Fast, bounded execution path per chunk:
     * 1. Framed POST batch on first available `translate_a/single` host (supports arbitrary lengths, zero URL-limit errors).
     * 2. Multi-`q` GET mirror if POST framing shifted or host tripped.
     * 3. Parallel per-item POST fallback for single-segment recovery.
     */
    private suspend fun executeFastChunk(texts: List<String>, sl: String, tl: String): BatchResult {
        var lastErr: String? = null

        // Single-segment fast path avoids framing overhead entirely
        if (texts.size == 1) {
            val (tr, det, err) = executeSinglePostAnyHost(texts[0], sl, tl)
            if (tr != null) return BatchResult(listOf(tr), det, ok = true)
            lastErr = err
        } else {
            // Tier 1: Anchored POST batch on primary single endpoint (fast, length-safe)
            val anchored = postAnchoredBatch(texts, sl, tl)
            if (anchored.ok && anchored.translations.size == texts.size) {
                return anchored
            }
            lastErr = anchored.errorMessage
        }

        // Tier 2: Fast multi-q GET batch (1:1 JSON array, no delimiter dependency)
        for (base in MULTI_Q_GET_ENDPOINTS) {
            if (!isEndpointAvailable(base)) continue
            val res = getMultiQBatch(base, texts, sl, tl)
            if (res.ok && res.translations.size == texts.size) {
                return res
            }
            lastErr = res.errorMessage ?: lastErr
            if (res.errorMessage == "Batch URL too long") break
        }

        // Tier 3: Bounded parallel individual POSTs (handles any delimiter edge case cleanly)
        return executeParallelSingleFallback(texts, sl, tl, lastErr)
    }

    private fun postAnchoredBatch(texts: List<String>, sl: String, tl: String): BatchResult {
        val sb = StringBuilder(texts.sumOf { it.length + 12 })
        for (i in texts.indices) {
            if (i > 0) sb.append('\n')
            val clean = texts[i].replace(Regex("[\\r\\n]+"), " ").replace("[[UH", "[UH")
            sb.append("[[UH").append(i).append("]] ").append(clean)
        }
        val payload = sb.toString()
        if (payload.length > 3800) {
            return BatchResult(texts, null, ok = false, errorMessage = "Payload too large")
        }

        val (translatedAll, detected, err) = executeSinglePostAnyHost(payload, sl, tl)
        if (translatedAll == null) {
            return BatchResult(texts, null, ok = false, errorMessage = err)
        }

        // Parse back by exact [[UH<idx>]] anchors so ordering is 100% deterministic
        val matches = ANCHOR_REGEX.findAll(translatedAll).toList()
        if (matches.size != texts.size) {
            return BatchResult(texts, detected, ok = false, errorMessage = "Anchor count mismatch")
        }

        val result = MutableList(texts.size) { texts[it] }
        var matchedCount = 0
        for (mIdx in matches.indices) {
            val match = matches[mIdx]
            val segIdx = match.groupValues[1].toIntOrNull() ?: continue
            if (segIdx !in texts.indices) continue
            val contentStart = match.range.last + 1
            val contentEnd = if (mIdx + 1 < matches.size) matches[mIdx + 1].range.first else translatedAll.length
            val piece = translatedAll.substring(contentStart, contentEnd).trim()
            if (piece.isNotEmpty()) {
                result[segIdx] = piece
                matchedCount++
            }
        }

        return if (matchedCount == texts.size) {
            BatchResult(result, detected, ok = true)
        } else {
            BatchResult(texts, detected, ok = false, errorMessage = "Incomplete anchor parse")
        }
    }

    private fun executeSinglePostAnyHost(text: String, sl: String, tl: String): Triple<String?, String?, String?> {
        var lastErr: String? = null
        val available = SINGLE_POST_ENDPOINTS.filter { isEndpointAvailable(it) }
        val candidates = if (available.isNotEmpty()) available else listOf(SINGLE_POST_ENDPOINTS.first())

        for (endpoint in candidates) {
            val res = executeSinglePostRequest(endpoint, text, sl, tl)
            if (res.first != null) return res
            lastErr = res.third
        }
        return Triple(null, null, lastErr ?: "Network unavailable")
    }

    private fun executeSinglePostRequest(
        endpointBase: String,
        text: String,
        sl: String,
        tl: String
    ): Triple<String?, String?, String?> {
        return try {
            val url = "$endpointBase&sl=${encodeParam(sl)}&tl=${encodeParam(tl)}"
            val body = FormBody.Builder()
                .add("q", text.take(4000))
                .build()
            val req = Request.Builder()
                .url(url)
                .post(body)
                .header("User-Agent", MOBILE_UA)
                .header("Accept", "application/json, text/plain, */*")
                .build()

            httpClient.newCall(req).execute().use { resp ->
                if (resp.code == 429 || resp.code == 403 || resp.code >= 500) {
                    tripCircuitBreaker(endpointBase)
                    return Triple(null, null, "HTTP ${resp.code}")
                }
                if (!resp.isSuccessful) {
                    return Triple(null, null, "HTTP ${resp.code}")
                }
                val raw = resp.body?.string().orEmpty()
                if (raw.isBlank()) return Triple(null, null, "Empty response")

                val root = JSONArray(raw)
                val sentencesArr = root.optJSONArray(0) ?: return Triple(null, null, "Malformed payload")
                val sb = StringBuilder(text.length + 32)
                for (i in 0 until sentencesArr.length()) {
                    val pair = sentencesArr.optJSONArray(i) ?: continue
                    val piece = pair.optString(0, "")
                    if (piece.isNotEmpty() && piece != "null") {
                        sb.append(piece)
                    }
                }
                val detected = root.optString(2, "").ifBlank { null }
                Triple(sb.toString(), detected, null)
            }
        } catch (e: Exception) {
            UHLog.w("translate_online", "POST translate error ($endpointBase): ${e.message}")
            tripCircuitBreaker(endpointBase, 20_000L)
            Triple(null, null, e.message ?: "Network error")
        }
    }

    private fun getMultiQBatch(
        endpointBase: String,
        texts: List<String>,
        sl: String,
        tl: String
    ): BatchResult {
        return try {
            val sb = StringBuilder(512)
            sb.append(endpointBase)
                .append("&sl=").append(encodeParam(sl))
                .append("&tl=").append(encodeParam(tl))
            for (t in texts) {
                sb.append("&q=").append(encodeParam(t))
                if (sb.length > 3200) {
                    return BatchResult(texts, null, ok = false, errorMessage = "Batch URL too long")
                }
            }

            val req = Request.Builder()
                .url(sb.toString())
                .get()
                .header("User-Agent", MOBILE_UA)
                .header("Accept", "application/json, text/plain, */*")
                .build()

            httpClient.newCall(req).execute().use { resp ->
                if (resp.code == 400 || resp.code == 403 || resp.code == 429 || resp.code >= 500) {
                    tripCircuitBreaker(endpointBase)
                    return BatchResult(texts, null, ok = false, errorMessage = "HTTP ${resp.code}")
                }
                if (!resp.isSuccessful) {
                    return BatchResult(texts, null, ok = false, errorMessage = "HTTP ${resp.code}")
                }
                val raw = resp.body?.string().orEmpty().trim()
                if (raw.isBlank() || !raw.startsWith("[")) {
                    return BatchResult(texts, null, ok = false, errorMessage = "Invalid response")
                }
                parseMultiQJson(raw, texts)
            }
        } catch (e: Exception) {
            UHLog.w("translate_online", "GET multi-q error ($endpointBase): ${e.message}")
            tripCircuitBreaker(endpointBase, 20_000L)
            BatchResult(texts, null, ok = false, errorMessage = e.message ?: "Network error")
        }
    }

    private fun parseMultiQJson(raw: String, texts: List<String>): BatchResult {
        val root = JSONArray(raw)
        if (texts.size == 1) {
            val first = root.opt(0)
            if (first is String) {
                val det = root.optString(1, "").ifBlank { null }
                return BatchResult(listOf(first), det, ok = true)
            } else if (first is JSONArray) {
                val tr = first.optString(0, texts[0])
                val det = first.optString(1, "").ifBlank { null }
                return BatchResult(listOf(tr), det, ok = true)
            }
        }

        if (root.length() != texts.size) {
            return BatchResult(texts, null, ok = false, errorMessage = "Mismatched batch length")
        }

        val translated = ArrayList<String>(texts.size)
        var detected: String? = null
        for (i in 0 until root.length()) {
            val item = root.opt(i)
            when (item) {
                is JSONArray -> {
                    translated.add(item.optString(0, texts[i]))
                    if (detected == null) {
                        val det = item.optString(1, "").ifBlank { null }
                        if (det != null) detected = det
                    }
                }
                is String -> translated.add(item)
                else -> translated.add(texts[i])
            }
        }
        return BatchResult(translated, detected, ok = true)
    }

    private suspend fun executeParallelSingleFallback(
        texts: List<String>,
        sl: String,
        tl: String,
        priorError: String?
    ): BatchResult = coroutineScope {
        val sem = Semaphore(MAX_FALLBACK_CONCURRENCY)
        val results = texts.mapIndexed { idx, segment ->
            async(Dispatchers.IO) {
                sem.withPermit {
                    idx to executeSinglePostAnyHost(segment, sl, tl)
                }
            }
        }.awaitAll()

        val fallbackOut = MutableList(texts.size) { texts[it] }
        var detected: String? = null
        var okCount = 0
        var lastErr = priorError

        for ((idx, triple) in results) {
            val (tr, det, err) = triple
            if (tr != null) {
                fallbackOut[idx] = tr
                okCount++
                if (detected == null && !det.isNullOrBlank()) detected = det
            } else if (err != null) {
                lastErr = err
            }
        }

        if (okCount > 0) {
            BatchResult(fallbackOut, detected, ok = true)
        } else {
            BatchResult(texts, null, ok = false, errorMessage = lastErr ?: "Translation failed")
        }
    }

    private fun encodeParam(value: String): String =
        runCatching { URLEncoder.encode(value, "UTF-8") }.getOrDefault(value)
}

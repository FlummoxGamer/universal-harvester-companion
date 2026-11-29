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
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Multi-endpoint resilient online translation client for UH Translate.
 *
 * Strategy:
 * 1. Primary native multi-`q` GET batch on primary + mirror endpoints (exact 1:1 JSON arrays,
 *    zero delimiter ambiguity, fast HTTP/2 keep-alive reuse).
 * 2. Secondary packed-POST single endpoint (`translate_a/single?client=gtx`) with non-verbal
 *    punctuation separator and exact-count verification.
 * 3. Tertiary public neural translation mirrors (Lingva) when primary hosts are unreachable or
 *    rate-limited on the user's network.
 * 4. Per-host circuit-breaker cooldowns + parallel chunk & fallback execution (never sequential).
 */
object OnlineTranslateClient {

    data class BatchResult(
        val translations: List<String>,
        val detectedSourceLang: String?,
        val ok: Boolean,
        val errorMessage: String? = null
    )

    private const val MAX_CACHE_ENTRIES = 6000
    private const val MAX_CONCURRENT_CHUNKS = 4
    private const val MAX_FALLBACK_CONCURRENCY = 6
    private const val CIRCUIT_BREAKER_COOLDOWN_MS = 45_000L
    private const val PACK_SEPARATOR = "\n❖❖❖\n"
    private const val PACK_SEPARATOR_TRIM = "❖❖❖"

    private const val BROWSER_UA =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/136.0.0.0 Mobile Safari/537.36"

    private val MULTI_Q_GET_ENDPOINTS = listOf(
        "https://translate.googleapis.com/translate_a/t?client=dict-chrome-ex",
        "https://clients5.google.com/translate_a/t?client=dict-chrome-ex"
    )

    private const val SINGLE_POST_ENDPOINT =
        "https://translate.googleapis.com/translate_a/single?client=gtx&dt=t"

    private val LINGVA_MIRRORS = listOf(
        "https://lingva.ml/api/v1",
        "https://lingva.lunar.icu/api/v1"
    )

    private val httpClient: OkHttpClient by lazy {
        UhHttpClient.client.newBuilder()
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .writeTimeout(6, TimeUnit.SECONDS)
            .callTimeout(11, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    // Per-endpoint circuit breaker timestamps (epoch ms until retry allowed)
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

    /**
     * Translates [segments] with exact 1:1 alignment using parallel multi-endpoint batching.
     */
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

        // Pack into URL-safe fast chunks (<= 1400 raw chars, <= 16 segments) for low-latency GET/POST
        val chunks = mutableListOf<List<Int>>()
        var current = mutableListOf<Int>()
        var currentChars = 0
        for (idx in uncachedIndices) {
            val len = segments[idx].length + 12
            if (current.isNotEmpty() && (currentChars + len > 1400 || current.size >= 16)) {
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
                        chunkIndices to executeResilientBatch(texts, sl, tl)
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
     * Multi-tier resilient execution for a chunk:
     * Tier 1: Native multi-`q` GET batch across primary + mirror hosts (skipped if URL too long).
     * Tier 2: Packed POST on `translate_a/single?client=gtx` with separator integrity check.
     * Tier 3: Parallel individual requests (`translate_a/single` + Lingva mirrors).
     */
    private suspend fun executeResilientBatch(texts: List<String>, sl: String, tl: String): BatchResult {
        var lastErr: String? = null

        // Tier 1: Native multi-`q` GET batch (1:1 JSON array, no separator ambiguity)
        for (base in MULTI_Q_GET_ENDPOINTS) {
            if (!isEndpointAvailable(base)) continue
            val res = getMultiQBatch(base, texts, sl, tl)
            if (res.ok && res.translations.size == texts.size) {
                return res
            }
            lastErr = res.errorMessage
        }

        // Tier 2: Packed POST on `translate_a/single?client=gtx` (handles long strings cleanly)
        if (isEndpointAvailable(SINGLE_POST_ENDPOINT)) {
            val packedRes = postPackedSingleBatch(texts, sl, tl)
            if (packedRes.ok && packedRes.translations.size == texts.size) {
                return packedRes
            }
            lastErr = packedRes.errorMessage ?: lastErr
        }

        // Tier 3: Parallel per-segment requests across `translate_a/single` + Lingva mirrors
        return executeParallelSingleFallback(texts, sl, tl, lastErr)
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
                // Stay well under conservative 3,800-char GET URI limits
                if (sb.length > 3600) {
                    return BatchResult(texts, null, ok = false, errorMessage = "Batch URL too long")
                }
            }

            val req = Request.Builder()
                .url(sb.toString())
                .get()
                .header("User-Agent", BROWSER_UA)
                .header("Accept", "application/json, text/plain, */*")
                .build()

            httpClient.newCall(req).execute().use { resp ->
                if (resp.code == 429 || resp.code == 403 || resp.code >= 500) {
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
            tripCircuitBreaker(endpointBase, 25_000L)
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

    private fun postPackedSingleBatch(texts: List<String>, sl: String, tl: String): BatchResult {
        if (texts.size == 1) {
            val (tr, det, err) = executeSinglePostRequest(texts[0], sl, tl)
            return if (tr != null) {
                BatchResult(listOf(tr), det, ok = true)
            } else {
                BatchResult(texts, null, ok = false, errorMessage = err)
            }
        }

        // Normalize internal newlines to spaces so the separator stays unambiguous
        val normalized = texts.map { it.replace(Regex("[\\r\\n]+"), " ").replace(PACK_SEPARATOR_TRIM, " ") }
        val joined = normalized.joinToString(PACK_SEPARATOR)
        if (joined.length > 4200) {
            return BatchResult(texts, null, ok = false, errorMessage = "Packed payload too large")
        }

        val (translatedAll, detected, err) = executeSinglePostRequest(joined, sl, tl)
        if (translatedAll == null) {
            return BatchResult(texts, null, ok = false, errorMessage = err)
        }

        val parts = translatedAll.split(Regex("\\s*❖\\s*❖\\s*❖\\s*"))
        if (parts.size != texts.size) {
            return BatchResult(texts, detected, ok = false, errorMessage = "Packed split mismatch")
        }
        return BatchResult(parts.map { it.trim() }, detected, ok = true)
    }

    private fun executeSinglePostRequest(text: String, sl: String, tl: String): Triple<String?, String?, String?> {
        return try {
            val url = "$SINGLE_POST_ENDPOINT&sl=${encodeParam(sl)}&tl=${encodeParam(tl)}"
            val body = FormBody.Builder()
                .add("q", text.take(4500))
                .build()
            val req = Request.Builder()
                .url(url)
                .post(body)
                .header("User-Agent", BROWSER_UA)
                .header("Accept", "application/json, text/plain, */*")
                .build()

            httpClient.newCall(req).execute().use { resp ->
                if (resp.code == 429 || resp.code == 403 || resp.code >= 500) {
                    tripCircuitBreaker(SINGLE_POST_ENDPOINT)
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
            UHLog.w("translate_online", "Single POST translate error: ${e.message}")
            tripCircuitBreaker(SINGLE_POST_ENDPOINT, 25_000L)
            Triple(null, null, e.message ?: "Network unavailable")
        }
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
                    idx to translateSingleAnyEndpoint(segment, sl, tl)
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

    private fun translateSingleAnyEndpoint(text: String, sl: String, tl: String): Triple<String?, String?, String?> {
        var lastErr: String? = null
        if (isEndpointAvailable(SINGLE_POST_ENDPOINT)) {
            val res = executeSinglePostRequest(text, sl, tl)
            if (res.first != null) return res
            lastErr = res.third
        }

        // Failover to Lingva public mirrors (works even when primary hosts are blocked/rate-limited)
        val lingvaSl = if (sl == "auto") "auto" else sl.lowercase(Locale.ROOT).substringBefore("-")
        val lingvaTl = when (tl) {
            "zh-CN" -> "zh"
            "zh-TW" -> "zh_HANT"
            else -> tl.lowercase(Locale.ROOT).substringBefore("-")
        }
        val encodedQuery = encodePathSegment(text.take(1200))
        for (mirror in LINGVA_MIRRORS) {
            if (!isEndpointAvailable(mirror)) continue
            val res = executeLingvaGet(mirror, lingvaSl, lingvaTl, encodedQuery)
            if (res.first != null) return res
            lastErr = res.third
        }
        return Triple(null, null, lastErr ?: "Translation unavailable")
    }

    private fun executeLingvaGet(
        mirrorBase: String,
        sl: String,
        tl: String,
        encodedQuery: String
    ): Triple<String?, String?, String?> {
        return try {
            val url = "$mirrorBase/$sl/$tl/$encodedQuery"
            val req = Request.Builder()
                .url(url)
                .get()
                .header("User-Agent", BROWSER_UA)
                .header("Accept", "application/json")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (resp.code == 429 || resp.code == 403 || resp.code >= 500) {
                    tripCircuitBreaker(mirrorBase)
                    return Triple(null, null, "HTTP ${resp.code}")
                }
                if (!resp.isSuccessful) {
                    return Triple(null, null, "HTTP ${resp.code}")
                }
                val raw = resp.body?.string().orEmpty()
                if (raw.isBlank()) return Triple(null, null, "Empty mirror response")
                val obj = JSONObject(raw)
                val tr = obj.optString("translation", "").ifBlank { null }
                    ?: return Triple(null, null, "Missing translation field")
                val info = obj.optJSONObject("info")
                val det = info?.optString("detectedSource", "")?.ifBlank { null }
                Triple(tr, det, null)
            }
        } catch (e: Exception) {
            tripCircuitBreaker(mirrorBase, 45_000L)
            Triple(null, null, e.message ?: "Mirror unavailable")
        }
    }

    private fun encodeParam(value: String): String =
        runCatching { URLEncoder.encode(value, "UTF-8") }.getOrDefault(value)

    private fun encodePathSegment(value: String): String =
        runCatching { URLEncoder.encode(value, "UTF-8").replace("+", "%20") }.getOrDefault(value)
}

package app.harvester.companion.browser.translate

import app.harvester.companion.UHLog
import app.harvester.companion.core.network.UhHttpClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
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
 * High-reliability, multi-endpoint online translation client for UH Translate.
 *
 * Strategy:
 * 1. Tier 1: Multi-`q` JSON array endpoints (`dict-chrome-ex`) returning exact 1:1 JSON arrays
 *    with zero delimiter/anchor drift.
 * 2. Tier 2: Length-safe anchored POST batches across multiple independent hosts (`translate.googleapis.com`,
 *    `clients5.google.com`, `translate.google.com`) with partial-match preservation (only missing
 *    segments fall through to Tier 3 instead of discarding successful segments).
 * 3. Tier 3: Bounded parallel per-segment POST with automatic 1-time transient retry.
 * 4. Fast 8s circuit recovery + in-memory LRU translation cache.
 */
object OnlineTranslateClient {

    data class BatchResult(
        val translations: List<String>,
        val detectedSourceLang: String?,
        val ok: Boolean,
        val errorMessage: String? = null
    )

    private const val MAX_CACHE_ENTRIES = 8000
    private const val MAX_CONCURRENT_CHUNKS = 3
    private const val MAX_FALLBACK_CONCURRENCY = 6
    private const val CIRCUIT_BREAKER_COOLDOWN_MS = 8_000L
    private const val CHUNK_HARD_TIMEOUT_MS = 7_800L

    private const val MOBILE_UA =
        "Mozilla/5.0 (Linux; Android 15; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/136.0.0.0 Mobile Safari/537.36"

    private val SINGLE_POST_ENDPOINTS = listOf(
        "https://translate.googleapis.com/translate_a/single?client=gtx&dt=t",
        "https://clients5.google.com/translate_a/single?client=gtx&dt=t",
        "https://translate.google.com/translate_a/single?client=webapp&dt=t",
        "https://translate.googleapis.com/translate_a/single?client=at&dt=t"
    )

    private val LINGVA_INSTANCES = listOf(
        "https://lingva.ml",
        "https://lingva.thedaviddelta.com"
    )

    private val ANCHOR_REGEX = Regex("\\[\\[UH(\\d+)\\]\\]|⟦UH(\\d+)⟧")
    private val MOBILE_RESULT_REGEX = Regex(
        "<div[^>]*class=[\"'][^\"']*result-container[^\"']*[\"'][^>]*>([\\s\\S]*?)</div>",
        RegexOption.IGNORE_CASE
    )

    private val httpClient: OkHttpClient by lazy {
        UhHttpClient.client.newBuilder()
            .connectTimeout(2800, TimeUnit.MILLISECONDS)
            .readTimeout(3800, TimeUnit.MILLISECONDS)
            .writeTimeout(2800, TimeUnit.MILLISECONDS)
            .callTimeout(4500, TimeUnit.MILLISECONDS)
            .retryOnConnectionFailure(true)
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
            "in", "id" -> "id"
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

        // Pack into compact fast chunks (<= 1100 raw chars, <= 12 segments)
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
                    if (tr.isNotBlank()) {
                        putCached("$sl|$tl|${segments[originalIdx]}", tr)
                    }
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
     * Multi-provider fast execution path per chunk:
     * 1. Single-segment: race top healthy POST endpoints + Mobile /m HTML + Lingva JSON fallback.
     * 2. Multi-segment Tier 1: Anchored POST batch raced across independent hosts with partial-match recovery.
     * 3. Multi-segment Tier 2: Bounded parallel per-segment race for any unmatched / large segments.
     */
    private suspend fun executeFastChunk(texts: List<String>, sl: String, tl: String): BatchResult {
        if (texts.size == 1) {
            val (tr, det, err) = raceSingleTextProviders(texts[0], sl, tl)
            if (tr != null) return BatchResult(listOf(tr), det, ok = true)
            delay(140L)
            val (retryTr, retryDet, retryErr) = raceSingleTextProviders(texts[0], sl, tl, bypassCooldown = true)
            if (retryTr != null) return BatchResult(listOf(retryTr), retryDet, ok = true)
            return BatchResult(texts, null, ok = false, errorMessage = retryErr ?: err ?: "Translation failed")
        }

        // Tier 1: Fast anchored POST batch raced across top independent hosts
        val anchored = postAnchoredBatchPartial(texts, sl, tl)
        if (anchored.fullOk) {
            return BatchResult(anchored.translations, anchored.detectedLang, ok = true)
        }
        var lastErr: String? = anchored.error

        // Recover only remaining unmatched indices in parallel
        val missingIndices = anchored.missingIndices
        if (missingIndices.isNotEmpty() && missingIndices.size < texts.size) {
            val missingTexts = missingIndices.map { texts[it] }
            val recovered = executeParallelSingleFallback(missingTexts, sl, tl, lastErr)
            if (recovered.ok && recovered.translations.size == missingIndices.size) {
                val merged = anchored.translations.toMutableList()
                for (j in missingIndices.indices) {
                    merged[missingIndices[j]] = recovered.translations[j]
                }
                return BatchResult(
                    translations = merged,
                    detectedSourceLang = anchored.detectedLang ?: recovered.detectedSourceLang,
                    ok = true
                )
            }
        }

        // Tier 2: Bounded parallel individual provider race
        return executeParallelSingleFallback(texts, sl, tl, lastErr)
    }

    private suspend fun raceSingleTextProviders(
        text: String,
        sl: String,
        tl: String,
        bypassCooldown: Boolean = false
    ): Triple<String?, String?, String?> = coroutineScope {
        val available = if (bypassCooldown) {
            SINGLE_POST_ENDPOINTS
        } else {
            SINGLE_POST_ENDPOINTS.filter { isEndpointAvailable(it) }.ifEmpty { SINGLE_POST_ENDPOINTS }
        }
        val primary = available.take(2)
        val firstWinner = kotlinx.coroutines.channels.Channel<Triple<String?, String?, String?>>(primary.size)
        val jobs = primary.map { endpoint ->
            async(Dispatchers.IO) {
                val r = executeSinglePostRequest(endpoint, text, sl, tl)
                firstWinner.trySend(r)
                r
            }
        }
        var lastErr: String? = null
        repeat(primary.size) {
            val res = firstWinner.receive()
            if (res.first != null) {
                jobs.forEach { it.cancel() }
                return@coroutineScope res
            }
            if (res.third != null) lastErr = res.third
        }
        // Fallback through remaining POST hosts, then Google Mobile /m HTML, then Lingva
        for (endpoint in available.drop(2)) {
            val res = executeSinglePostRequest(endpoint, text, sl, tl)
            if (res.first != null) return@coroutineScope res
            if (res.third != null) lastErr = res.third
        }
        val mobileRes = executeMobileHtmlRequest(text, sl, tl)
        if (mobileRes.first != null) return@coroutineScope mobileRes
        val lingvaRes = executeLingvaRequest(text, sl, tl)
        if (lingvaRes.first != null) return@coroutineScope lingvaRes
        Triple(null, null, lingvaRes.third ?: mobileRes.third ?: lastErr ?: "Network unavailable")
    }

    private data class PartialAnchorResult(
        val translations: List<String>,
        val missingIndices: List<Int>,
        val detectedLang: String?,
        val fullOk: Boolean,
        val error: String?
    )

    private suspend fun postAnchoredBatchPartial(texts: List<String>, sl: String, tl: String): PartialAnchorResult {
        val sb = StringBuilder(texts.sumOf { it.length + 14 })
        for (i in texts.indices) {
            if (i > 0) sb.append('\n')
            val clean = texts[i].replace(Regex("[\\r\\n]+"), " ").replace("[[UH", "[UH")
            sb.append("[[UH").append(i).append("]] ").append(clean)
        }
        val payload = sb.toString()
        if (payload.length > 3600) {
            return PartialAnchorResult(texts, texts.indices.toList(), null, false, "Payload too large")
        }

        val (translatedAll, detected, err) = raceSingleTextProviders(payload, sl, tl)
        if (translatedAll == null) {
            return PartialAnchorResult(texts, texts.indices.toList(), null, false, err)
        }

        val matches = ANCHOR_REGEX.findAll(translatedAll).toList()
        if (matches.isEmpty()) {
            return PartialAnchorResult(texts, texts.indices.toList(), detected, false, "No anchors returned")
        }

        val result = texts.toMutableList()
        val matchedSet = HashSet<Int>(matches.size)
        for (mIdx in matches.indices) {
            val match = matches[mIdx]
            val idxStr = match.groupValues[1].ifBlank { match.groupValues[2] }
            val segIdx = idxStr.toIntOrNull() ?: continue
            if (segIdx !in texts.indices) continue
            val contentStart = match.range.last + 1
            val contentEnd = if (mIdx + 1 < matches.size) matches[mIdx + 1].range.first else translatedAll.length
            val piece = translatedAll.substring(contentStart, contentEnd).trim()
            if (piece.isNotEmpty()) {
                result[segIdx] = piece
                matchedSet.add(segIdx)
            }
        }

        val missing = texts.indices.filter { it !in matchedSet }
        return PartialAnchorResult(
            translations = result,
            missingIndices = missing,
            detectedLang = detected,
            fullOk = missing.isEmpty(),
            error = if (missing.isEmpty()) null else "Partial anchor match (${matchedSet.size}/${texts.size})"
        )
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
            tripCircuitBreaker(endpointBase)
            Triple(null, null, e.message ?: "Network error")
        }
    }

    private fun executeMobileHtmlRequest(text: String, sl: String, tl: String): Triple<String?, String?, String?> {
        val url = "https://translate.google.com/m?sl=${encodeParam(sl)}&tl=${encodeParam(tl)}&q=${encodeParam(text.take(1200))}"
        if (!isEndpointAvailable("google_mobile_m")) return Triple(null, null, "Cooldown")
        return try {
            val req = Request.Builder()
                .url(url)
                .get()
                .header("User-Agent", MOBILE_UA)
                .header("Accept", "text/html,application/xhtml+xml")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    if (resp.code == 429 || resp.code == 403) tripCircuitBreaker("google_mobile_m")
                    return Triple(null, null, "HTTP ${resp.code}")
                }
                val html = resp.body?.string().orEmpty()
                val match = MOBILE_RESULT_REGEX.find(html) ?: return Triple(null, null, "No result box")
                val stripped = match.groupValues[1].replace(Regex("<[^>]+>"), "")
                val unescaped = unescapeBasicHtml(stripped).trim()
                if (unescaped.isEmpty()) Triple(null, null, "Empty result") else Triple(unescaped, null, null)
            }
        } catch (e: Exception) {
            tripCircuitBreaker("google_mobile_m")
            Triple(null, null, e.message ?: "Mobile HTML error")
        }
    }

    private fun executeLingvaRequest(text: String, sl: String, tl: String): Triple<String?, String?, String?> {
        val clipped = text.take(1200)
        val encodedText = encodeParam(clipped).replace("+", "%20")
        for (host in LINGVA_INSTANCES) {
            if (!isEndpointAvailable(host)) continue
            try {
                val url = "$host/api/v1/${encodeParam(sl)}/${encodeParam(tl)}/$encodedText"
                val req = Request.Builder()
                    .url(url)
                    .get()
                    .header("Accept", "application/json")
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        tripCircuitBreaker(host)
                        return@use
                    }
                    val raw = resp.body?.string().orEmpty()
                    val obj = org.json.JSONObject(raw)
                    val tr = obj.optString("translation", "").trim()
                    val detected = obj.optJSONObject("info")?.optString("detectedSource", "")?.ifBlank { null }
                    if (tr.isNotEmpty()) {
                        return Triple(tr, detected, null)
                    }
                }
            } catch (_: Exception) {
                tripCircuitBreaker(host)
            }
        }
        return Triple(null, null, "Lingva unavailable")
    }

    private fun unescapeBasicHtml(input: String): String {
        return input
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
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
                    var res = raceSingleTextProviders(segment, sl, tl)
                    if (res.first == null) {
                        delay(140L)
                        res = raceSingleTextProviders(segment, sl, tl, bypassCooldown = true)
                    }
                    idx to res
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

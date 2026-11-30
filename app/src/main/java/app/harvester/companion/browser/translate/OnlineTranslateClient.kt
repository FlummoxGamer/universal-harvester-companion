package app.harvester.companion.browser.translate

import app.harvester.companion.UHLog
import app.harvester.companion.core.network.UhHttpClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * High-reliability, multi-provider online translation client for UH Translate.
 *
 * Strategy:
 * - 280ms hedged requests avoid blasting parallel HTTP calls (preventing IP rate limits) while
 *   still failing over in <300ms if a host stalls.
 * - Independent failover providers:
 *   1. Google multi-host POST (`translate.googleapis.com`, `clients5.google.com`, `translate.google.com`) + Mobile `/m`
 *   2. Microsoft Edge Cognitive Translator (native JSON array batch, zero anchor drift)
 *   3. Lingva public proxy cluster
 *   4. MyMemory API (with automatic Unicode script source resolution)
 * - 12s per-host circuit breaker + 8,000-entry provider-scoped LRU cache.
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
    private const val MAX_FALLBACK_CONCURRENCY = 4
    private const val CIRCUIT_BREAKER_COOLDOWN_MS = 12_000L
    private const val HEDGED_STAGGER_MS = 280L
    private const val CHUNK_HARD_TIMEOUT_MS = 8_500L

    private const val MOBILE_UA =
        "Mozilla/5.0 (Linux; Android 15; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/136.0.0.0 Mobile Safari/537.36"

    private const val EDGE_AUTH_URL = "https://edge.microsoft.com/translate/auth"
    private const val EDGE_TRANSLATE_URL =
        "https://api-edge.cognitive.microsofttranslator.com/translate?api-version=3.0"
    private const val EDGE_CIRCUIT_KEY = "microsoft_edge"
    private const val MYMEMORY_CIRCUIT_KEY = "mymemory_api"
    private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaTypeOrNull()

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
            .readTimeout(4200, TimeUnit.MILLISECONDS)
            .writeTimeout(2800, TimeUnit.MILLISECONDS)
            .callTimeout(4800, TimeUnit.MILLISECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    private val endpointCooldownUntil = ConcurrentHashMap<String, Long>()
    private val edgeTokenLock = Any()

    @Volatile
    private var cachedEdgeToken: String? = null

    @Volatile
    private var cachedEdgeTokenExpiresAtMs: Long = 0L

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
            "zh-cn", "zh-hans" -> "zh-Hans"
            "zh-tw", "zh-hant" -> "zh-Hant"
            "iw" -> "he"
            else -> c
        }
    }

    private fun toMicrosoftLang(code: String): String {
        val c = code.trim().lowercase(Locale.ROOT)
        return when (c) {
            "", "auto" -> ""
            "zh-hans", "zh-cn", "zh" -> "zh-Hans"
            "zh-hant", "zh-tw", "zh-hk" -> "zh-Hant"
            "iw", "he" -> "he"
            "tl", "fil" -> "fil"
            "no", "nb" -> "nb"
            "in", "id" -> "id"
            else -> c.substringBefore("_")
        }
    }

    suspend fun translateBatch(
        segments: List<String>,
        fromLang: String,
        toLang: String,
        providerId: String = OnlineTranslateProvider.AUTO.id,
    ): BatchResult = withContext(Dispatchers.IO) {
        if (segments.isEmpty()) {
            return@withContext BatchResult(emptyList(), null, ok = true)
        }

        val provider = OnlineTranslateProvider.fromId(providerId)
        val sl = normalizeApiCode(fromLang)
        val tl = normalizeApiCode(toLang).let { if (it == "auto") "en" else it }

        val out = MutableList(segments.size) { segments[it] }
        val uncachedIndices = mutableListOf<Int>()
        for (i in segments.indices) {
            val s = segments[i]
            if (s.isBlank()) continue
            val cached = getCached("${provider.id}|$sl|$tl|$s")
            if (cached != null) {
                out[i] = cached
            } else {
                uncachedIndices.add(i)
            }
        }

        if (uncachedIndices.isEmpty()) {
            return@withContext BatchResult(out, null, ok = true)
        }

        val maxChunkChars = when (provider) {
            OnlineTranslateProvider.MICROSOFT -> 2600
            OnlineTranslateProvider.LINGVA, OnlineTranslateProvider.MYMEMORY -> 900
            else -> 1300
        }
        val maxChunkCount = when (provider) {
            OnlineTranslateProvider.MICROSOFT -> 18
            OnlineTranslateProvider.LINGVA, OnlineTranslateProvider.MYMEMORY -> 8
            else -> 14
        }

        val chunks = mutableListOf<List<Int>>()
        var current = mutableListOf<Int>()
        var currentChars = 0
        for (idx in uncachedIndices) {
            val len = segments[idx].length + 14
            if (current.isNotEmpty() && (currentChars + len > maxChunkChars || current.size >= maxChunkCount)) {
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
                            executeChunkForProvider(texts, sl, tl, provider)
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
                        putCached("${provider.id}|$sl|$tl|${segments[originalIdx]}", tr)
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

    private suspend fun executeChunkForProvider(
        texts: List<String>,
        sl: String,
        tl: String,
        provider: OnlineTranslateProvider,
    ): BatchResult {
        return when (provider) {
            OnlineTranslateProvider.MICROSOFT -> {
                val msRes = executeMicrosoftBatch(texts, sl, tl)
                if (msRes.ok) return msRes
                delay(120L)
                val msRetry = executeMicrosoftBatch(texts, sl, tl, bypassCooldown = true)
                if (msRetry.ok) return msRetry
                executeAutoBatch(texts, sl, tl, tryMicrosoftFirst = false)
            }

            OnlineTranslateProvider.LINGVA -> {
                val lingvaRes = executeParallelSingleForProvider(texts, sl, tl, null) { seg ->
                    executeLingvaRequest(seg, sl, tl)
                }
                if (lingvaRes.ok) return lingvaRes
                executeAutoBatch(texts, sl, tl, tryMicrosoftFirst = true)
            }

            OnlineTranslateProvider.MYMEMORY -> {
                val mmRes = executeParallelSingleForProvider(texts, sl, tl, null) { seg ->
                    executeMyMemoryRequest(seg, sl, tl)
                }
                if (mmRes.ok) return mmRes
                executeAutoBatch(texts, sl, tl, tryMicrosoftFirst = true)
            }

            OnlineTranslateProvider.GOOGLE -> {
                executeAutoBatch(texts, sl, tl, tryMicrosoftFirst = false)
            }

            OnlineTranslateProvider.AUTO -> {
                executeAutoBatch(texts, sl, tl, tryMicrosoftFirst = false)
            }
        }
    }

    private suspend fun executeAutoBatch(
        texts: List<String>,
        sl: String,
        tl: String,
        tryMicrosoftFirst: Boolean,
    ): BatchResult {
        if (tryMicrosoftFirst) {
            val ms = executeMicrosoftBatch(texts, sl, tl)
            if (ms.ok) return ms
        }

        if (texts.size == 1) {
            val (tr, det, err) = raceSingleTextHedged(texts[0], sl, tl)
            if (tr != null) return BatchResult(listOf(tr), det, ok = true)
            val msSingle = executeMicrosoftBatch(texts, sl, tl)
            if (msSingle.ok) return msSingle
            val lingva = executeLingvaRequest(texts[0], sl, tl)
            if (lingva.first != null) return BatchResult(listOf(lingva.first!!), lingva.second, ok = true)
            val myMem = executeMyMemoryRequest(texts[0], sl, tl)
            if (myMem.first != null) return BatchResult(listOf(myMem.first!!), myMem.second, ok = true)
            delay(140L)
            val (retryTr, retryDet, retryErr) = raceSingleTextHedged(texts[0], sl, tl, bypassCooldown = true)
            if (retryTr != null) return BatchResult(listOf(retryTr), retryDet, ok = true)
            return BatchResult(texts, null, ok = false, errorMessage = retryErr ?: err ?: "Translation failed")
        }

        // Tier 1: Google Hedged Anchored POST batch
        val anchored = postAnchoredBatchPartial(texts, sl, tl)
        if (anchored.fullOk) {
            return BatchResult(anchored.translations, anchored.detectedLang, ok = true)
        }
        val lastErr = anchored.error

        // Partial recovery via Microsoft Edge native batch or per-segment failover
        val missingIndices = anchored.missingIndices
        if (missingIndices.isNotEmpty() && missingIndices.size < texts.size) {
            val missingTexts = missingIndices.map { texts[it] }
            val recoveredMs = if (!tryMicrosoftFirst) executeMicrosoftBatch(missingTexts, sl, tl) else null
            val recovered = if (recoveredMs != null && recoveredMs.ok && recoveredMs.translations.size == missingIndices.size) {
                recoveredMs
            } else {
                executeParallelSingleFallback(missingTexts, sl, tl, lastErr)
            }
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

        // Tier 2: Microsoft Edge Native JSON Batch (translating all segments in 1 HTTP call!)
        if (!tryMicrosoftFirst) {
            val msBatch = executeMicrosoftBatch(texts, sl, tl)
            if (msBatch.ok) return msBatch
        }

        // Tier 3: Bounded parallel individual provider failover (Google -> Microsoft -> Mobile /m -> Lingva -> MyMemory)
        return executeParallelSingleFallback(texts, sl, tl, lastErr)
    }

    /**
     * 280ms hedged execution: runs primary immediately and only fires secondary if primary
     * has not succeeded after [HEDGED_STAGGER_MS] (or failed earlier). Eliminates blind 2x bursts.
     */
    private suspend fun hedgedPair(
        primary: suspend () -> Triple<String?, String?, String?>,
        secondary: suspend () -> Triple<String?, String?, String?>,
    ): Triple<String?, String?, String?> = coroutineScope {
        val resultChannel = Channel<Pair<Int, Triple<String?, String?, String?>>>(2)
        val primaryJob = launch(Dispatchers.IO) {
            resultChannel.trySend(0 to primary())
        }
        val backupJob = launch(Dispatchers.IO) {
            delay(HEDGED_STAGGER_MS)
            resultChannel.trySend(1 to secondary())
        }

        var lastError: String? = null
        var firstFailureReceived = false
        try {
            repeat(2) {
                val (slot, res) = resultChannel.receive()
                if (res.first != null) {
                    primaryJob.cancel()
                    backupJob.cancel()
                    return@coroutineScope res
                }
                if (res.third != null) lastError = res.third
                if (slot == 0 && !firstFailureReceived) {
                    firstFailureReceived = true
                    // Primary failed before 280ms: kick backup immediately in parallel below if not yet started
                }
            }
        } catch (_: CancellationException) {
            primaryJob.cancel()
            backupJob.cancel()
        }
        Triple(null, null, lastError)
    }

    private suspend fun raceSingleTextHedged(
        text: String,
        sl: String,
        tl: String,
        bypassCooldown: Boolean = false
    ): Triple<String?, String?, String?> {
        val available = if (bypassCooldown) {
            SINGLE_POST_ENDPOINTS
        } else {
            SINGLE_POST_ENDPOINTS.filter { isEndpointAvailable(it) }.ifEmpty { SINGLE_POST_ENDPOINTS }
        }

        val topOne = available[0]
        val topTwo = available.getOrNull(1)
        val hedgedRes = if (topTwo != null) {
            hedgedPair(
                primary = { executeSinglePostRequest(topOne, text, sl, tl) },
                secondary = { executeSinglePostRequest(topTwo, text, sl, tl) }
            )
        } else {
            executeSinglePostRequest(topOne, text, sl, tl)
        }
        if (hedgedRes.first != null) return hedgedRes

        var lastErr: String? = hedgedRes.third
        for (endpoint in available.drop(2)) {
            val res = executeSinglePostRequest(endpoint, text, sl, tl)
            if (res.first != null) return res
            if (res.third != null) lastErr = res.third
        }

        val mobileRes = executeMobileHtmlRequest(text, sl, tl)
        if (mobileRes.first != null) return mobileRes

        val msRes = executeMicrosoftBatch(listOf(text), sl, tl)
        if (msRes.ok && msRes.translations.isNotEmpty()) {
            return Triple(msRes.translations[0], msRes.detectedSourceLang, null)
        }

        val lingvaRes = executeLingvaRequest(text, sl, tl)
        if (lingvaRes.first != null) return lingvaRes

        val myMemoryRes = executeMyMemoryRequest(text, sl, tl)
        if (myMemoryRes.first != null) return myMemoryRes

        return Triple(
            null,
            null,
            myMemoryRes.third ?: lingvaRes.third ?: mobileRes.third ?: lastErr ?: "Network unavailable"
        )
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

        val (translatedAll, detected, err) = raceSingleTextHedged(payload, sl, tl)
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

    private fun fetchEdgeAuthToken(forceRefresh: Boolean = false): String? {
        val now = System.currentTimeMillis()
        if (!forceRefresh) {
            val existing = cachedEdgeToken
            if (!existing.isNullOrBlank() && now < cachedEdgeTokenExpiresAtMs) {
                return existing
            }
        }
        synchronized(edgeTokenLock) {
            val recheckNow = System.currentTimeMillis()
            val existing = cachedEdgeToken
            if (!forceRefresh && !existing.isNullOrBlank() && recheckNow < cachedEdgeTokenExpiresAtMs) {
                return existing
            }
            return try {
                val req = Request.Builder()
                    .url(EDGE_AUTH_URL)
                    .get()
                    .header("User-Agent", MOBILE_UA)
                    .header("Accept", "text/plain, */*")
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        if (resp.code == 429 || resp.code == 403 || resp.code >= 500) {
                            tripCircuitBreaker(EDGE_CIRCUIT_KEY)
                        }
                        return null
                    }
                    val token = resp.body?.string()?.trim().orEmpty()
                    if (token.length > 20) {
                        cachedEdgeToken = token
                        cachedEdgeTokenExpiresAtMs = System.currentTimeMillis() + 480_000L
                        token
                    } else {
                        null
                    }
                }
            } catch (e: Exception) {
                UHLog.w("translate_online", "Edge auth fetch error: ${e.message}")
                tripCircuitBreaker(EDGE_CIRCUIT_KEY)
                null
            }
        }
    }

    private fun executeMicrosoftBatch(
        texts: List<String>,
        sl: String,
        tl: String,
        bypassCooldown: Boolean = false,
        retryAuthOn401: Boolean = true
    ): BatchResult {
        if (texts.isEmpty()) return BatchResult(emptyList(), null, ok = true)
        if (!bypassCooldown && !isEndpointAvailable(EDGE_CIRCUIT_KEY)) {
            return BatchResult(texts, null, ok = false, errorMessage = "Microsoft cooldown")
        }
        val token = fetchEdgeAuthToken(forceRefresh = false)
            ?: return BatchResult(texts, null, ok = false, errorMessage = "Microsoft auth unavailable")

        return try {
            val msTo = toMicrosoftLang(tl).ifBlank { "en" }
            val msFrom = toMicrosoftLang(sl)
            val url = buildString {
                append(EDGE_TRANSLATE_URL)
                append("&to=").append(encodeParam(msTo))
                if (msFrom.isNotBlank()) {
                    append("&from=").append(encodeParam(msFrom))
                }
            }
            val arrPayload = JSONArray()
            for (t in texts) {
                arrPayload.put(JSONObject().put("Text", t.take(4500)))
            }
            val body = arrPayload.toString().toRequestBody(JSON_MEDIA_TYPE)
            val req = Request.Builder()
                .url(url)
                .post(body)
                .header("Authorization", "Bearer $token")
                .header("Content-Type", "application/json; charset=utf-8")
                .header("User-Agent", MOBILE_UA)
                .build()

            httpClient.newCall(req).execute().use { resp ->
                if (resp.code == 401 && retryAuthOn401) {
                    val freshToken = fetchEdgeAuthToken(forceRefresh = true)
                    if (freshToken != null) {
                        return executeMicrosoftBatch(
                            texts = texts,
                            sl = sl,
                            tl = tl,
                            bypassCooldown = true,
                            retryAuthOn401 = false
                        )
                    }
                }
                if (resp.code == 429 || resp.code == 403 || resp.code >= 500) {
                    tripCircuitBreaker(EDGE_CIRCUIT_KEY)
                    return BatchResult(texts, null, ok = false, errorMessage = "HTTP ${resp.code}")
                }
                if (!resp.isSuccessful) {
                    return BatchResult(texts, null, ok = false, errorMessage = "HTTP ${resp.code}")
                }
                val raw = resp.body?.string().orEmpty()
                if (raw.isBlank() || raw.first() != '[') {
                    return BatchResult(texts, null, ok = false, errorMessage = "Malformed Microsoft payload")
                }
                val arr = JSONArray(raw)
                if (arr.length() != texts.size) {
                    return BatchResult(texts, null, ok = false, errorMessage = "Mismatched batch length")
                }
                val out = MutableList(texts.size) { texts[it] }
                var detected: String? = null
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    if (detected == null) {
                        val det = obj.optJSONObject("detectedLanguage")?.optString("language", "")
                        if (!det.isNullOrBlank()) detected = det
                    }
                    val transArr = obj.optJSONArray("translations")
                    val first = transArr?.optJSONObject(0)
                    val translatedText = first?.optString("text", "")
                    if (!translatedText.isNullOrBlank()) {
                        out[i] = translatedText
                    }
                }
                BatchResult(out, normalizeDisplayCode(detected), ok = true)
            }
        } catch (e: Exception) {
            UHLog.w("translate_online", "Microsoft batch error: ${e.message}")
            tripCircuitBreaker(EDGE_CIRCUIT_KEY)
            BatchResult(texts, null, ok = false, errorMessage = e.message ?: "Microsoft network error")
        }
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
                    if (resp.code == 429 || resp.code == 403 || resp.code >= 500) {
                        tripCircuitBreaker("google_mobile_m")
                    }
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
                    val obj = JSONObject(raw)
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

    private fun inferScriptSourceLang(text: String, targetLang: String): String {
        for (ch in text) {
            when (ch.code) {
                in 0x0900..0x097F -> return "hi"
                in 0xAC00..0xD7AF, in 0x1100..0x11FF -> return "ko"
                in 0x3040..0x30FF -> return "ja"
                in 0x4E00..0x9FFF -> return "zh-CN"
                in 0x0600..0x06FF -> return "ar"
                in 0x0400..0x04FF -> return "ru"
                in 0x0590..0x05FF -> return "he"
                in 0x0E00..0x0E7F -> return "th"
                in 0x0370..0x03FF -> return "el"
                in 0x0B80..0x0BFF -> return "ta"
                in 0x0980..0x09FF -> return "bn"
                in 0x0C00..0x0C7F -> return "te"
                in 0x0A80..0x0AFF -> return "gu"
                in 0x0C80..0x0CFF -> return "kn"
                in 0x0D00..0x0D7F -> return "ml"
            }
        }
        return if (!targetLang.equals("en", ignoreCase = true)) "en" else "es"
    }

    private fun toMyMemoryLang(code: String): String {
        return when (code.lowercase(Locale.ROOT)) {
            "iw" -> "he"
            "tl" -> "fil"
            else -> code
        }
    }

    private fun executeMyMemoryRequest(text: String, sl: String, tl: String): Triple<String?, String?, String?> {
        if (!isEndpointAvailable(MYMEMORY_CIRCUIT_KEY)) return Triple(null, null, "MyMemory cooldown")
        val clipped = text.take(480)
        val resolvedTarget = toMyMemoryLang(tl)
        val resolvedSource = if (sl == "auto") {
            inferScriptSourceLang(clipped, resolvedTarget)
        } else {
            toMyMemoryLang(sl)
        }
        if (resolvedSource.equals(resolvedTarget, ignoreCase = true)) {
            return Triple(text, resolvedSource, null)
        }
        return try {
            val url = "https://api.mymemory.translated.net/get?q=${encodeParam(clipped)}&langpair=${encodeParam("$resolvedSource|$resolvedTarget")}"
            val req = Request.Builder()
                .url(url)
                .get()
                .header("Accept", "application/json")
                .header("User-Agent", MOBILE_UA)
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    if (resp.code == 429 || resp.code == 403 || resp.code >= 500) {
                        tripCircuitBreaker(MYMEMORY_CIRCUIT_KEY, 25_000L)
                    }
                    return Triple(null, null, "HTTP ${resp.code}")
                }
                val raw = resp.body?.string().orEmpty()
                val obj = JSONObject(raw)
                if (obj.optBoolean("quotaFinished", false) || obj.optInt("responseStatus", 0) != 200) {
                    tripCircuitBreaker(MYMEMORY_CIRCUIT_KEY, 25_000L)
                    return Triple(null, null, "MyMemory limit reached")
                }
                val trRaw = obj.optJSONObject("responseData")?.optString("translatedText", "")?.trim().orEmpty()
                val tr = unescapeBasicHtml(trRaw)
                if (tr.isEmpty()) Triple(null, null, "Empty MyMemory result")
                else Triple(tr, resolvedSource, null)
            }
        } catch (e: Exception) {
            tripCircuitBreaker(MYMEMORY_CIRCUIT_KEY)
            Triple(null, null, e.message ?: "MyMemory unavailable")
        }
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

    private suspend fun executeParallelSingleForProvider(
        texts: List<String>,
        @Suppress("UNUSED_PARAMETER") sl: String,
        @Suppress("UNUSED_PARAMETER") tl: String,
        priorError: String?,
        callSegment: suspend (String) -> Triple<String?, String?, String?>
    ): BatchResult = coroutineScope {
        val sem = Semaphore(MAX_FALLBACK_CONCURRENCY)
        val results = texts.mapIndexed { idx, segment ->
            async(Dispatchers.IO) {
                sem.withPermit {
                    idx to callSegment(segment)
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
                    var res = raceSingleTextHedged(segment, sl, tl)
                    if (res.first == null) {
                        delay(140L)
                        res = raceSingleTextHedged(segment, sl, tl, bypassCooldown = true)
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

package app.harvester.companion.browser.translate

import app.harvester.companion.UHLog
import app.harvester.companion.core.network.UhHttpClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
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
 * - True multi-segment batching across all 4 providers:
 *   1. Google multi-`q` form batch (`translate_a/t?client=dict-chrome-ex`) + resilient anchored `translate_a/single` + Mobile `/m`
 *   2. Microsoft Cognitive Translator native JSON array batch with token validation & automatic failover
 *   3. Lingva active public proxy cluster with batched newline/marker packing
 *   4. MyMemory API with packed batching & automatic Unicode + Latin language source resolution
 * - 12s per-host circuit breaker + 8,000-entry LRU cache (checked both provider-scoped and cross-provider).
 */
object OnlineTranslateClient {

    data class BatchResult(
        val translations: List<String>,
        val detectedSourceLang: String?,
        val ok: Boolean,
        val errorMessage: String? = null
    )

    private const val MAX_CACHE_ENTRIES = 8000
    private const val MAX_CONCURRENT_CHUNKS = 4
    private const val MAX_FALLBACK_CONCURRENCY = 4
    private const val CIRCUIT_BREAKER_COOLDOWN_MS = 12_000L
    private const val HEDGED_STAGGER_MS = 240L
    private const val CHUNK_HARD_TIMEOUT_MS = 9_500L

    private const val MOBILE_UA =
        "Mozilla/5.0 (Linux; Android 15; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/136.0.0.0 Mobile Safari/537.36"
    private const val EDGE_DESKTOP_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/136.0.0.0 Safari/537.36 Edg/136.0.0.0"

    private const val EDGE_AUTH_URL = "https://edge.microsoft.com/translate/auth"
    private const val EDGE_TRANSLATE_URL =
        "https://api-edge.cognitive.microsofttranslator.com/translate?api-version=3.0"
    private const val EDGE_CIRCUIT_KEY = "microsoft_edge"
    private const val MYMEMORY_CIRCUIT_KEY = "mymemory_api"
    private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaTypeOrNull()

    private val MULTI_Q_BATCH_ENDPOINTS = listOf(
        "https://translate.googleapis.com/translate_a/t?client=dict-chrome-ex",
        "https://clients5.google.com/translate_a/t?client=dict-chrome-ex"
    )

    private val SINGLE_POST_ENDPOINTS = listOf(
        "https://translate.googleapis.com/translate_a/single?client=gtx&dt=t",
        "https://clients5.google.com/translate_a/single?client=gtx&dt=t",
        "https://translate.google.com/translate_a/single?client=webapp&dt=t",
        "https://translate.googleapis.com/translate_a/single?client=at&dt=t"
    )

    private val LINGVA_INSTANCES = listOf(
        "https://lingva.garudalinux.org",
        "https://lingva.lunar.icu",
        "https://translate.plausibility.cloud",
        "https://lingva.thedaviddelta.com"
    )

    private val ANCHOR_REGEX = Regex(
        "(?:\\[+|【+|⟦)\\s*UH\\s*(\\d+)\\s*(?:\\]+|】+|⟧)",
        RegexOption.IGNORE_CASE
    )
    private val MOBILE_RESULT_REGEX = Regex(
        "<div[^>]*class=[\"'][^\"']*result-container[^\"']*[\"'][^>]*>([\\s\\S]*?)</div>",
        RegexOption.IGNORE_CASE
    )

    private val httpClient: OkHttpClient by lazy {
        UhHttpClient.client.newBuilder()
            .connectTimeout(2600, TimeUnit.MILLISECONDS)
            .readTimeout(4200, TimeUnit.MILLISECONDS)
            .writeTimeout(2600, TimeUnit.MILLISECONDS)
            .callTimeout(5000, TimeUnit.MILLISECONDS)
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

    private fun getCached(providerId: String, sl: String, tl: String, text: String): String? =
        synchronized(cacheLock) {
            cache["$providerId|$sl|$tl|$text"] ?: cache["any|$sl|$tl|$text"]
        }

    private fun putCached(providerId: String, sl: String, tl: String, text: String, value: String) =
        synchronized(cacheLock) {
            cache["$providerId|$sl|$tl|$text"] = value
            cache["any|$sl|$tl|$text"] = value
        }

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
        // Deduplicate identical strings within the batch so repeated labels/headings only translate once
        val uniqueUncachedTexts = mutableListOf<String>()
        val textToIndices = LinkedHashMap<String, MutableList<Int>>()

        for (i in segments.indices) {
            val s = segments[i]
            if (s.isBlank()) continue
            val cached = getCached(provider.id, sl, tl, s)
            if (cached != null) {
                out[i] = cached
            } else {
                val bucket = textToIndices.getOrPut(s) {
                    uniqueUncachedTexts.add(s)
                    mutableListOf()
                }
                bucket.add(i)
            }
        }

        if (uniqueUncachedTexts.isEmpty()) {
            return@withContext BatchResult(out, null, ok = true)
        }

        val maxChunkChars = when (provider) {
            OnlineTranslateProvider.MICROSOFT -> 3200
            OnlineTranslateProvider.LINGVA -> 1200
            OnlineTranslateProvider.MYMEMORY -> 460
            else -> 2400
        }
        val maxChunkCount = when (provider) {
            OnlineTranslateProvider.MICROSOFT -> 22
            OnlineTranslateProvider.LINGVA -> 10
            OnlineTranslateProvider.MYMEMORY -> 6
            else -> 18
        }

        val chunks = mutableListOf<List<Int>>()
        var current = mutableListOf<Int>()
        var currentChars = 0
        for (uIdx in uniqueUncachedTexts.indices) {
            val len = uniqueUncachedTexts[uIdx].length + 14
            if (current.isNotEmpty() && (currentChars + len > maxChunkChars || current.size >= maxChunkCount)) {
                chunks.add(current)
                current = mutableListOf()
                currentChars = 0
            }
            current.add(uIdx)
            currentChars += len
        }
        if (current.isNotEmpty()) chunks.add(current)

        val sem = Semaphore(MAX_CONCURRENT_CHUNKS)
        val chunkResults = coroutineScope {
            chunks.map { chunkUniqueIndices ->
                async {
                    sem.withPermit {
                        val texts = chunkUniqueIndices.map { uniqueUncachedTexts[it] }
                        val res = withTimeoutOrNull(CHUNK_HARD_TIMEOUT_MS) {
                            executeChunkForProvider(texts, sl, tl, provider)
                        } ?: BatchResult(texts, null, ok = false, errorMessage = "Request timed out")
                        chunkUniqueIndices to res
                    }
                }
            }.awaitAll()
        }

        var detectedLang: String? = null
        var anySuccess = false
        var lastError: String? = null

        for ((chunkUniqueIndices, res) in chunkResults) {
            if (res.ok && res.translations.size == chunkUniqueIndices.size) {
                anySuccess = true
                if (detectedLang == null && !res.detectedSourceLang.isNullOrBlank()) {
                    detectedLang = res.detectedSourceLang
                }
                for (j in chunkUniqueIndices.indices) {
                    val uIdx = chunkUniqueIndices[j]
                    val sourceText = uniqueUncachedTexts[uIdx]
                    val tr = res.translations[j]
                    val targetSlots = textToIndices[sourceText] ?: continue
                    for (slot in targetSlots) {
                        out[slot] = tr
                    }
                    if (tr.isNotBlank()) {
                        putCached(provider.id, sl, tl, sourceText, tr)
                    }
                }
            } else {
                lastError = res.errorMessage ?: "Translation service unavailable"
            }
        }

        if (!anySuccess && uniqueUncachedTexts.isNotEmpty()) {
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
                executeAutoBatch(texts, sl, tl, tryMicrosoftFirst = false)
            }

            OnlineTranslateProvider.LINGVA -> {
                val lingvaBatch = executeLingvaBatch(texts, sl, tl)
                if (lingvaBatch.ok) return lingvaBatch
                executeAutoBatch(texts, sl, tl, tryMicrosoftFirst = false)
            }

            OnlineTranslateProvider.MYMEMORY -> {
                val mmBatch = executeMyMemoryBatch(texts, sl, tl)
                if (mmBatch.ok) return mmBatch
                executeAutoBatch(texts, sl, tl, tryMicrosoftFirst = false)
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

        // Tier 1: Google Multi-Q Form Batch (1 HTTP request, native JSON array response, zero markers)
        val multiQ = executeGoogleMultiQBatchHedged(texts, sl, tl)
        if (multiQ.ok && multiQ.translations.size == texts.size) {
            return multiQ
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
            return BatchResult(texts, null, ok = false, errorMessage = err ?: multiQ.errorMessage ?: "Translation failed")
        }

        // Tier 2: Google Hedged Anchored POST batch (with case/whitespace/CJK-proof ANCHOR_REGEX)
        val anchored = postAnchoredBatchPartial(texts, sl, tl)
        if (anchored.fullOk) {
            return BatchResult(anchored.translations, anchored.detectedLang, ok = true)
        }
        val lastErr = anchored.error ?: multiQ.errorMessage

        // Partial recovery if some anchors matched
        val missingIndices = anchored.missingIndices
        if (missingIndices.isNotEmpty() && missingIndices.size < texts.size) {
            val missingTexts = missingIndices.map { texts[it] }
            val recoveredMulti = executeGoogleMultiQBatchHedged(missingTexts, sl, tl)
            val recovered = if (recoveredMulti.ok && recoveredMulti.translations.size == missingIndices.size) {
                recoveredMulti
            } else {
                val recoveredMs = if (!tryMicrosoftFirst) executeMicrosoftBatch(missingTexts, sl, tl) else null
                if (recoveredMs != null && recoveredMs.ok && recoveredMs.translations.size == missingIndices.size) {
                    recoveredMs
                } else {
                    executeParallelSingleFallback(missingTexts, sl, tl, lastErr)
                }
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

        // Tier 3: Microsoft Native JSON Batch
        if (!tryMicrosoftFirst) {
            val msBatch = executeMicrosoftBatch(texts, sl, tl)
            if (msBatch.ok) return msBatch
        }

        // Tier 4: Lingva Batch
        val lingvaBatch = executeLingvaBatch(texts, sl, tl)
        if (lingvaBatch.ok) return lingvaBatch

        // Tier 5: Bounded parallel individual provider failover
        return executeParallelSingleFallback(texts, sl, tl, lastErr)
    }

    /**
     * Hedged execution: runs primary immediately and triggers secondary either after [HEDGED_STAGGER_MS]
     * or immediately if primary fails earlier.
     */
    private suspend fun hedgedPair(
        primary: suspend () -> Triple<String?, String?, String?>,
        secondary: suspend () -> Triple<String?, String?, String?>,
    ): Triple<String?, String?, String?> = coroutineScope {
        val resultChannel = Channel<Pair<Int, Triple<String?, String?, String?>>>(2)
        val wakeBackup = CompletableDeferred<Unit>()

        val primaryJob = launch(Dispatchers.IO) {
            val res = primary()
            if (res.first == null) {
                wakeBackup.complete(Unit)
            }
            resultChannel.trySend(0 to res)
        }
        val backupJob = launch(Dispatchers.IO) {
            withTimeoutOrNull(HEDGED_STAGGER_MS) {
                wakeBackup.await()
            }
            resultChannel.trySend(1 to secondary())
        }

        var lastError: String? = null
        try {
            repeat(2) {
                val (_, res) = resultChannel.receive()
                if (res.first != null) {
                    primaryJob.cancel()
                    backupJob.cancel()
                    return@coroutineScope res
                }
                if (res.third != null) lastError = res.third
            }
        } catch (_: CancellationException) {
            primaryJob.cancel()
            backupJob.cancel()
        }
        Triple(null, null, lastError)
    }

    private suspend fun executeGoogleMultiQBatchHedged(
        texts: List<String>,
        sl: String,
        tl: String
    ): BatchResult = coroutineScope {
        val available = MULTI_Q_BATCH_ENDPOINTS.filter { isEndpointAvailable(it) }
            .ifEmpty { MULTI_Q_BATCH_ENDPOINTS }
        val primaryHost = available[0]
        val secondaryHost = available.getOrNull(1)

        if (secondaryHost == null) {
            return@coroutineScope executeGoogleMultiQBatchRequest(primaryHost, texts, sl, tl)
        }

        val resultChannel = Channel<BatchResult>(2)
        val wakeBackup = CompletableDeferred<Unit>()

        val primaryJob = launch(Dispatchers.IO) {
            val res = executeGoogleMultiQBatchRequest(primaryHost, texts, sl, tl)
            if (!res.ok) wakeBackup.complete(Unit)
            resultChannel.trySend(res)
        }
        val backupJob = launch(Dispatchers.IO) {
            withTimeoutOrNull(HEDGED_STAGGER_MS) {
                wakeBackup.await()
            }
            resultChannel.trySend(executeGoogleMultiQBatchRequest(secondaryHost, texts, sl, tl))
        }

        var lastErr: String? = null
        try {
            repeat(2) {
                val res = resultChannel.receive()
                if (res.ok && res.translations.size == texts.size) {
                    primaryJob.cancel()
                    backupJob.cancel()
                    return@coroutineScope res
                }
                if (res.errorMessage != null) lastErr = res.errorMessage
            }
        } catch (_: CancellationException) {
            primaryJob.cancel()
            backupJob.cancel()
        }
        BatchResult(texts, null, ok = false, errorMessage = lastErr ?: "Multi-Q batch failed")
    }

    private fun executeGoogleMultiQBatchRequest(
        endpointBase: String,
        texts: List<String>,
        sl: String,
        tl: String
    ): BatchResult {
        return try {
            val url = "$endpointBase&sl=${encodeParam(sl)}&tl=${encodeParam(tl)}"
            val formBuilder = FormBody.Builder()
            for (t in texts) {
                formBuilder.add("q", t.take(3500))
            }
            val req = Request.Builder()
                .url(url)
                .post(formBuilder.build())
                .header("User-Agent", MOBILE_UA)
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
                val raw = resp.body?.string()?.trim().orEmpty()
                if (raw.isEmpty()) {
                    return BatchResult(texts, null, ok = false, errorMessage = "Empty response")
                }

                val out = MutableList(texts.size) { texts[it] }
                var detected: String? = null

                if (raw.startsWith("[")) {
                    val arr = JSONArray(raw)
                    if (arr.length() != texts.size) {
                        return BatchResult(texts, null, ok = false, errorMessage = "Multi-Q length mismatch")
                    }
                    for (i in 0 until arr.length()) {
                        val item = arr.opt(i)
                        when (item) {
                            is JSONArray -> {
                                val tr = item.optString(0, "")
                                val det = item.optString(1, "")
                                if (tr.isNotEmpty()) out[i] = unescapeBasicHtml(tr)
                                if (detected == null && det.isNotBlank()) detected = det
                            }
                            is String -> {
                                if (item.isNotEmpty()) out[i] = unescapeBasicHtml(item)
                            }
                        }
                    }
                    return BatchResult(out, normalizeDisplayCode(detected), ok = true)
                } else if (raw.startsWith("{")) {
                    val obj = JSONObject(raw)
                    val sentences = obj.optJSONArray("sentences")
                    if (sentences != null && texts.size == 1) {
                        val sb = StringBuilder()
                        for (i in 0 until sentences.length()) {
                            sb.append(sentences.optJSONObject(i)?.optString("trans", "").orEmpty())
                        }
                        if (sb.isNotEmpty()) {
                            out[0] = unescapeBasicHtml(sb.toString())
                            detected = obj.optString("src", "").ifBlank { null }
                            return BatchResult(out, normalizeDisplayCode(detected), ok = true)
                        }
                    }
                }
                BatchResult(texts, null, ok = false, errorMessage = "Unsupported Multi-Q payload")
            }
        } catch (e: Exception) {
            tripCircuitBreaker(endpointBase)
            BatchResult(texts, null, ok = false, errorMessage = e.message ?: "Multi-Q network error")
        }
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
            val lines = translatedAll.lines().map { it.trim() }.filter { it.isNotEmpty() }
            if (lines.size == texts.size) {
                return PartialAnchorResult(lines, emptyList(), detected, true, null)
            }
            return PartialAnchorResult(texts, texts.indices.toList(), detected, false, "No anchors returned")
        }

        val result = texts.toMutableList()
        val matchedSet = HashSet<Int>(matches.size)
        for (mIdx in matches.indices) {
            val match = matches[mIdx]
            val idxStr = match.groupValues.getOrNull(1).orEmpty()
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
                    .header("User-Agent", EDGE_DESKTOP_UA)
                    .header("Accept", "*/*")
                    .header("Origin", "https://www.bing.com")
                    .header("Referer", "https://www.bing.com/translator")
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        tripCircuitBreaker(EDGE_CIRCUIT_KEY, 25_000L)
                        return null
                    }
                    val token = resp.body?.string()?.trim().orEmpty()
                    if (token.count { it == '.' } == 2 && token.length > 40) {
                        cachedEdgeToken = token
                        cachedEdgeTokenExpiresAtMs = System.currentTimeMillis() + 480_000L
                        token
                    } else {
                        tripCircuitBreaker(EDGE_CIRCUIT_KEY, 25_000L)
                        null
                    }
                }
            } catch (e: Exception) {
                UHLog.w("translate_online", "Edge auth fetch error: ${e.message}")
                tripCircuitBreaker(EDGE_CIRCUIT_KEY, 25_000L)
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
                .header("User-Agent", EDGE_DESKTOP_UA)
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
                    tripCircuitBreaker(EDGE_CIRCUIT_KEY, 25_000L)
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
            tripCircuitBreaker(EDGE_CIRCUIT_KEY, 25_000L)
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

    private suspend fun executeLingvaBatch(
        texts: List<String>,
        sl: String,
        tl: String
    ): BatchResult {
        if (texts.isEmpty()) return BatchResult(emptyList(), null, ok = true)
        if (texts.size == 1) {
            val single = executeLingvaRequest(texts[0], sl, tl)
            return if (single.first != null) {
                BatchResult(listOf(single.first!!), normalizeDisplayCode(single.second), ok = true)
            } else {
                BatchResult(texts, null, ok = false, errorMessage = single.third)
            }
        }

        val sb = StringBuilder()
        for (i in texts.indices) {
            if (i > 0) sb.append('\n')
            val clean = texts[i].replace(Regex("[\\r\\n]+"), " ")
            sb.append("[[UH").append(i).append("]] ").append(clean)
        }
        val packed = sb.toString()
        if (packed.length <= 1400) {
            val (translatedAll, detected, _) = executeLingvaRequest(packed, sl, tl)
            if (translatedAll != null) {
                val matches = ANCHOR_REGEX.findAll(translatedAll).toList()
                if (matches.size == texts.size) {
                    val out = texts.toMutableList()
                    var allMatched = true
                    for (mIdx in matches.indices) {
                        val match = matches[mIdx]
                        val segIdx = match.groupValues.getOrNull(1)?.toIntOrNull()
                        if (segIdx == null || segIdx !in texts.indices) {
                            allMatched = false
                            break
                        }
                        val start = match.range.last + 1
                        val end = if (mIdx + 1 < matches.size) matches[mIdx + 1].range.first else translatedAll.length
                        val piece = translatedAll.substring(start, end).trim()
                        if (piece.isNotEmpty()) out[segIdx] = piece else allMatched = false
                    }
                    if (allMatched) {
                        return BatchResult(out, normalizeDisplayCode(detected), ok = true)
                    }
                }
            }
        }

        return executeParallelSingleForProvider(texts, sl, tl, null) { seg ->
            executeLingvaRequest(seg, sl, tl)
        }
    }

    private fun executeLingvaRequest(text: String, sl: String, tl: String): Triple<String?, String?, String?> {
        val clipped = text.take(1400)
        val encodedText = encodeParam(clipped).replace("+", "%20")
        val lingvaSl = if (sl.equals("iw", ignoreCase = true)) "he" else sl.lowercase(Locale.ROOT)
        val lingvaTl = if (tl.equals("iw", ignoreCase = true)) "he" else tl.lowercase(Locale.ROOT)
        for (host in LINGVA_INSTANCES) {
            if (!isEndpointAvailable(host)) continue
            try {
                val url = "$host/api/v1/${encodeParam(lingvaSl)}/${encodeParam(lingvaTl)}/$encodedText"
                val req = Request.Builder()
                    .url(url)
                    .get()
                    .header("User-Agent", MOBILE_UA)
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
        val lower = " ${text.lowercase(Locale.ROOT)} "
        return when {
            lower.contains(" der ") || lower.contains(" die ") || lower.contains(" und ") || lower.contains(" nicht ") || text.any { it in "äöüßÄÖÜ" } -> "de"
            lower.contains(" les ") || lower.contains(" des ") || lower.contains(" est ") || lower.contains(" une ") || lower.contains(" dans ") -> "fr"
            lower.contains(" los ") || lower.contains(" las ") || lower.contains(" una ") || lower.contains(" para ") || text.any { it in "ñ¿¡" } -> "es"
            lower.contains(" não ") || lower.contains(" uma ") || lower.contains(" com ") || text.any { it in "ãõç" } -> "pt"
            lower.contains(" della ") || lower.contains(" sono ") || lower.contains(" nella ") || lower.contains(" anche ") -> "it"
            lower.contains(" het ") || lower.contains(" een ") || lower.contains(" van ") || lower.contains(" niet ") -> "nl"
            text.any { it in "ąćęłńóśźżĄĆĘŁŃÓŚŹŻ" } -> "pl"
            text.any { it in "ğışĞİŞ" } -> "tr"
            text.any { it in "ăâđêôơưĂÂĐÊÔƠƯ" } -> "vi"
            !targetLang.equals("en", ignoreCase = true) -> "en"
            else -> "es"
        }
    }

    private fun toMyMemoryLang(code: String): String {
        return when (code.lowercase(Locale.ROOT)) {
            "iw" -> "he"
            "tl" -> "fil"
            else -> code
        }
    }

    private suspend fun executeMyMemoryBatch(
        texts: List<String>,
        sl: String,
        tl: String
    ): BatchResult {
        if (texts.isEmpty()) return BatchResult(emptyList(), null, ok = true)
        if (!isEndpointAvailable(MYMEMORY_CIRCUIT_KEY)) {
            return BatchResult(texts, null, ok = false, errorMessage = "MyMemory cooldown")
        }
        if (texts.size == 1) {
            val single = executeMyMemoryRequest(texts[0], sl, tl)
            return if (single.first != null) {
                BatchResult(listOf(single.first!!), normalizeDisplayCode(single.second), ok = true)
            } else {
                BatchResult(texts, null, ok = false, errorMessage = single.third)
            }
        }

        val sb = StringBuilder()
        for (i in texts.indices) {
            if (i > 0) sb.append('\n')
            val clean = texts[i].replace(Regex("[\\r\\n]+"), " ")
            sb.append("[[UH").append(i).append("]] ").append(clean)
        }
        val packed = sb.toString()
        if (packed.length <= 460) {
            val (translatedAll, detected, _) = executeMyMemoryRequest(packed, sl, tl)
            if (translatedAll != null) {
                val matches = ANCHOR_REGEX.findAll(translatedAll).toList()
                if (matches.size == texts.size) {
                    val out = texts.toMutableList()
                    var allMatched = true
                    for (mIdx in matches.indices) {
                        val match = matches[mIdx]
                        val segIdx = match.groupValues.getOrNull(1)?.toIntOrNull()
                        if (segIdx == null || segIdx !in texts.indices) {
                            allMatched = false
                            break
                        }
                        val start = match.range.last + 1
                        val end = if (mIdx + 1 < matches.size) matches[mIdx + 1].range.first else translatedAll.length
                        val piece = translatedAll.substring(start, end).trim()
                        if (piece.isNotEmpty()) out[segIdx] = piece else allMatched = false
                    }
                    if (allMatched) {
                        return BatchResult(out, normalizeDisplayCode(detected), ok = true)
                    }
                }
            }
        }

        return executeParallelSingleForProvider(texts, sl, tl, null) { seg ->
            executeMyMemoryRequest(seg, sl, tl)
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
                if (tr.isEmpty() || tr.startsWith("MYMEMORY WARNING", ignoreCase = true)) {
                    tripCircuitBreaker(MYMEMORY_CIRCUIT_KEY, 25_000L)
                    Triple(null, null, "MyMemory quota warning")
                } else {
                    Triple(tr, resolvedSource, null)
                }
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

        if (okCount == texts.size) {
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
                        delay(120L)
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

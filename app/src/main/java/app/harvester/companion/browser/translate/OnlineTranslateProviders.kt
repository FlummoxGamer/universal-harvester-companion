package app.harvester.companion.browser.translate

import app.harvester.companion.UHLog
import app.harvester.companion.browser.translate.OnlineTranslateClient.BatchResult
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
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.FormBody
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * Provider-specific network transports for Google, Microsoft, Lingva, and MyMemory
 * with multi-segment batching and automatic failover.
 */
internal object OnlineTranslateProviders {

    private const val EDGE_AUTH_URL = "https://edge.microsoft.com/translate/auth"
    private const val EDGE_TRANSLATE_URL =
        "https://api-edge.cognitive.microsofttranslator.com/translate?api-version=3.0"
    private const val EDGE_CIRCUIT_KEY = "microsoft_edge"
    private const val MYMEMORY_CIRCUIT_KEY = "mymemory_api"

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

    private val edgeTokenLock = Any()

    @Volatile
    private var cachedEdgeToken: String? = null

    @Volatile
    private var cachedEdgeTokenExpiresAtMs: Long = 0L

    data class PartialAnchorResult(
        val translations: List<String>,
        val missingIndices: List<Int>,
        val detectedLang: String?,
        val fullOk: Boolean,
        val error: String?
    )

    suspend fun executeGoogleMultiQBatchHedged(
        texts: List<String>,
        sl: String,
        tl: String
    ): BatchResult = coroutineScope {
        val available = MULTI_Q_BATCH_ENDPOINTS.filter { OnlineTranslateCore.isEndpointAvailable(it) }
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
            withTimeoutOrNull(OnlineTranslateCore.HEDGED_STAGGER_MS) { wakeBackup.await() }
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
            val url = "$endpointBase&sl=${OnlineTranslateCore.encodeParam(sl)}&tl=${OnlineTranslateCore.encodeParam(tl)}"
            val formBuilder = FormBody.Builder()
            for (t in texts) {
                formBuilder.add("q", t.take(3500))
            }
            val req = Request.Builder()
                .url(url)
                .post(formBuilder.build())
                .header("User-Agent", OnlineTranslateCore.MOBILE_UA)
                .header("Accept", "application/json, text/plain, */*")
                .build()

            OnlineTranslateCore.httpClient.newCall(req).execute().use { resp ->
                if (resp.code == 429 || resp.code == 403 || resp.code >= 500) {
                    OnlineTranslateCore.tripCircuitBreaker(endpointBase)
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
                                if (tr.isNotEmpty()) out[i] = OnlineTranslateCore.unescapeBasicHtml(tr)
                                if (detected == null && det.isNotBlank()) detected = det
                            }
                            is String -> {
                                if (item.isNotEmpty()) out[i] = OnlineTranslateCore.unescapeBasicHtml(item)
                            }
                        }
                    }
                    return BatchResult(out, OnlineTranslateCore.normalizeDisplayCode(detected), ok = true)
                } else if (raw.startsWith("{")) {
                    val obj = JSONObject(raw)
                    val sentences = obj.optJSONArray("sentences")
                    if (sentences != null && texts.size == 1) {
                        val sb = StringBuilder()
                        for (i in 0 until sentences.length()) {
                            sb.append(sentences.optJSONObject(i)?.optString("trans", "").orEmpty())
                        }
                        if (sb.isNotEmpty()) {
                            out[0] = OnlineTranslateCore.unescapeBasicHtml(sb.toString())
                            detected = obj.optString("src", "").ifBlank { null }
                            return BatchResult(out, OnlineTranslateCore.normalizeDisplayCode(detected), ok = true)
                        }
                    }
                }
                BatchResult(texts, null, ok = false, errorMessage = "Unsupported Multi-Q payload")
            }
        } catch (e: Exception) {
            OnlineTranslateCore.tripCircuitBreaker(endpointBase)
            BatchResult(texts, null, ok = false, errorMessage = e.message ?: "Multi-Q network error")
        }
    }

    suspend fun raceSingleTextHedged(
        text: String,
        sl: String,
        tl: String,
        bypassCooldown: Boolean = false
    ): Triple<String?, String?, String?> {
        val available = if (bypassCooldown) {
            SINGLE_POST_ENDPOINTS
        } else {
            SINGLE_POST_ENDPOINTS.filter { OnlineTranslateCore.isEndpointAvailable(it) }.ifEmpty { SINGLE_POST_ENDPOINTS }
        }

        val topOne = available[0]
        val topTwo = available.getOrNull(1)
        val hedgedRes = if (topTwo != null) {
            OnlineTranslateCore.hedgedPair(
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

    suspend fun postAnchoredBatchPartial(texts: List<String>, sl: String, tl: String): PartialAnchorResult {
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

        val matches = OnlineTranslateCore.ANCHOR_REGEX.findAll(translatedAll).toList()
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
            val segIdx = match.groupValues.getOrNull(1)?.toIntOrNull() ?: continue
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
            if (!existing.isNullOrBlank() && now < cachedEdgeTokenExpiresAtMs) return existing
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
                    .header("User-Agent", OnlineTranslateCore.EDGE_DESKTOP_UA)
                    .header("Accept", "*/*")
                    .header("Origin", "https://www.bing.com")
                    .header("Referer", "https://www.bing.com/translator")
                    .build()
                OnlineTranslateCore.httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        OnlineTranslateCore.tripCircuitBreaker(EDGE_CIRCUIT_KEY, 25_000L)
                        return null
                    }
                    val token = resp.body?.string()?.trim().orEmpty()
                    if (token.count { it == '.' } == 2 && token.length > 40) {
                        cachedEdgeToken = token
                        cachedEdgeTokenExpiresAtMs = System.currentTimeMillis() + 480_000L
                        token
                    } else {
                        OnlineTranslateCore.tripCircuitBreaker(EDGE_CIRCUIT_KEY, 25_000L)
                        null
                    }
                }
            } catch (e: Exception) {
                UHLog.w("translate_online", "Edge auth fetch error: ${e.message}")
                OnlineTranslateCore.tripCircuitBreaker(EDGE_CIRCUIT_KEY, 25_000L)
                null
            }
        }
    }

    fun executeMicrosoftBatch(
        texts: List<String>,
        sl: String,
        tl: String,
        bypassCooldown: Boolean = false,
        retryAuthOn401: Boolean = true
    ): BatchResult {
        if (texts.isEmpty()) return BatchResult(emptyList(), null, ok = true)
        if (!bypassCooldown && !OnlineTranslateCore.isEndpointAvailable(EDGE_CIRCUIT_KEY)) {
            return BatchResult(texts, null, ok = false, errorMessage = "Microsoft cooldown")
        }
        val token = fetchEdgeAuthToken(forceRefresh = false)
            ?: return BatchResult(texts, null, ok = false, errorMessage = "Microsoft auth unavailable")

        return try {
            val msTo = OnlineTranslateCore.toMicrosoftLang(tl).ifBlank { "en" }
            val msFrom = OnlineTranslateCore.toMicrosoftLang(sl)
            val url = buildString {
                append(EDGE_TRANSLATE_URL)
                append("&to=").append(OnlineTranslateCore.encodeParam(msTo))
                if (msFrom.isNotBlank()) append("&from=").append(OnlineTranslateCore.encodeParam(msFrom))
            }
            val arrPayload = JSONArray()
            for (t in texts) arrPayload.put(JSONObject().put("Text", t.take(4500)))
            val body = arrPayload.toString().toRequestBody(OnlineTranslateCore.JSON_MEDIA_TYPE)
            val req = Request.Builder()
                .url(url)
                .post(body)
                .header("Authorization", "Bearer $token")
                .header("Content-Type", "application/json; charset=utf-8")
                .header("User-Agent", OnlineTranslateCore.EDGE_DESKTOP_UA)
                .build()

            OnlineTranslateCore.httpClient.newCall(req).execute().use { resp ->
                if (resp.code == 401 && retryAuthOn401) {
                    val freshToken = fetchEdgeAuthToken(forceRefresh = true)
                    if (freshToken != null) {
                        return executeMicrosoftBatch(texts, sl, tl, bypassCooldown = true, retryAuthOn401 = false)
                    }
                }
                if (resp.code == 429 || resp.code == 403 || resp.code >= 500) {
                    OnlineTranslateCore.tripCircuitBreaker(EDGE_CIRCUIT_KEY, 25_000L)
                    return BatchResult(texts, null, ok = false, errorMessage = "HTTP ${resp.code}")
                }
                if (!resp.isSuccessful) return BatchResult(texts, null, ok = false, errorMessage = "HTTP ${resp.code}")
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
                    val translatedText = obj.optJSONArray("translations")?.optJSONObject(0)?.optString("text", "")
                    if (!translatedText.isNullOrBlank()) out[i] = translatedText
                }
                BatchResult(out, OnlineTranslateCore.normalizeDisplayCode(detected), ok = true)
            }
        } catch (e: Exception) {
            UHLog.w("translate_online", "Microsoft batch error: ${e.message}")
            OnlineTranslateCore.tripCircuitBreaker(EDGE_CIRCUIT_KEY, 25_000L)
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
            val url = "$endpointBase&sl=${OnlineTranslateCore.encodeParam(sl)}&tl=${OnlineTranslateCore.encodeParam(tl)}"
            val body = FormBody.Builder().add("q", text.take(4000)).build()
            val req = Request.Builder()
                .url(url)
                .post(body)
                .header("User-Agent", OnlineTranslateCore.MOBILE_UA)
                .header("Accept", "application/json, text/plain, */*")
                .build()

            OnlineTranslateCore.httpClient.newCall(req).execute().use { resp ->
                if (resp.code == 429 || resp.code == 403 || resp.code >= 500) {
                    OnlineTranslateCore.tripCircuitBreaker(endpointBase)
                    return Triple(null, null, "HTTP ${resp.code}")
                }
                if (!resp.isSuccessful) return Triple(null, null, "HTTP ${resp.code}")
                val raw = resp.body?.string().orEmpty()
                if (raw.isBlank()) return Triple(null, null, "Empty response")

                val root = JSONArray(raw)
                val sentencesArr = root.optJSONArray(0) ?: return Triple(null, null, "Malformed payload")
                val sb = StringBuilder(text.length + 32)
                for (i in 0 until sentencesArr.length()) {
                    val piece = sentencesArr.optJSONArray(i)?.optString(0, "").orEmpty()
                    if (piece.isNotEmpty() && piece != "null") sb.append(piece)
                }
                val detected = root.optString(2, "").ifBlank { null }
                Triple(sb.toString(), detected, null)
            }
        } catch (e: Exception) {
            UHLog.w("translate_online", "POST translate error ($endpointBase): ${e.message}")
            OnlineTranslateCore.tripCircuitBreaker(endpointBase)
            Triple(null, null, e.message ?: "Network error")
        }
    }

    private fun executeMobileHtmlRequest(text: String, sl: String, tl: String): Triple<String?, String?, String?> {
        val url = "https://translate.google.com/m?sl=${OnlineTranslateCore.encodeParam(sl)}&tl=${OnlineTranslateCore.encodeParam(tl)}&q=${OnlineTranslateCore.encodeParam(text.take(1200))}"
        if (!OnlineTranslateCore.isEndpointAvailable("google_mobile_m")) return Triple(null, null, "Cooldown")
        return try {
            val req = Request.Builder()
                .url(url)
                .get()
                .header("User-Agent", OnlineTranslateCore.MOBILE_UA)
                .header("Accept", "text/html,application/xhtml+xml")
                .build()
            OnlineTranslateCore.httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    if (resp.code == 429 || resp.code == 403 || resp.code >= 500) {
                        OnlineTranslateCore.tripCircuitBreaker("google_mobile_m")
                    }
                    return Triple(null, null, "HTTP ${resp.code}")
                }
                val html = resp.body?.string().orEmpty()
                val match = OnlineTranslateCore.MOBILE_RESULT_REGEX.find(html) ?: return Triple(null, null, "No result box")
                val stripped = match.groupValues[1].replace(Regex("<[^>]+>"), "")
                val unescaped = OnlineTranslateCore.unescapeBasicHtml(stripped).trim()
                if (unescaped.isEmpty()) Triple(null, null, "Empty result") else Triple(unescaped, null, null)
            }
        } catch (e: Exception) {
            OnlineTranslateCore.tripCircuitBreaker("google_mobile_m")
            Triple(null, null, e.message ?: "Mobile HTML error")
        }
    }

    suspend fun executeLingvaBatch(texts: List<String>, sl: String, tl: String): BatchResult {
        if (texts.isEmpty()) return BatchResult(emptyList(), null, ok = true)
        if (texts.size == 1) {
            val single = executeLingvaRequest(texts[0], sl, tl)
            return if (single.first != null) {
                BatchResult(listOf(single.first!!), OnlineTranslateCore.normalizeDisplayCode(single.second), ok = true)
            } else {
                BatchResult(texts, null, ok = false, errorMessage = single.third)
            }
        }
        val packed = packWithAnchors(texts)
        if (packed.length <= 1400) {
            val (translatedAll, detected, _) = executeLingvaRequest(packed, sl, tl)
            val unpacked = translatedAll?.let { unpackExactAnchors(it, texts) }
            if (unpacked != null) {
                return BatchResult(unpacked, OnlineTranslateCore.normalizeDisplayCode(detected), ok = true)
            }
        }
        return executeParallelSingleForProvider(texts, null) { seg -> executeLingvaRequest(seg, sl, tl) }
    }

    fun executeLingvaRequest(text: String, sl: String, tl: String): Triple<String?, String?, String?> {
        val clipped = text.take(1400)
        val encodedText = OnlineTranslateCore.encodeParam(clipped).replace("+", "%20")
        val lingvaSl = if (sl.equals("iw", ignoreCase = true)) "he" else sl.lowercase(Locale.ROOT)
        val lingvaTl = if (tl.equals("iw", ignoreCase = true)) "he" else tl.lowercase(Locale.ROOT)
        for (host in LINGVA_INSTANCES) {
            if (!OnlineTranslateCore.isEndpointAvailable(host)) continue
            try {
                val url = "$host/api/v1/${OnlineTranslateCore.encodeParam(lingvaSl)}/${OnlineTranslateCore.encodeParam(lingvaTl)}/$encodedText"
                val req = Request.Builder()
                    .url(url)
                    .get()
                    .header("User-Agent", OnlineTranslateCore.MOBILE_UA)
                    .header("Accept", "application/json")
                    .build()
                OnlineTranslateCore.httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        OnlineTranslateCore.tripCircuitBreaker(host)
                        return@use
                    }
                    val obj = JSONObject(resp.body?.string().orEmpty())
                    val tr = obj.optString("translation", "").trim()
                    val detected = obj.optJSONObject("info")?.optString("detectedSource", "")?.ifBlank { null }
                    if (tr.isNotEmpty()) return Triple(tr, detected, null)
                }
            } catch (_: Exception) {
                OnlineTranslateCore.tripCircuitBreaker(host)
            }
        }
        return Triple(null, null, "Lingva unavailable")
    }

    suspend fun executeMyMemoryBatch(texts: List<String>, sl: String, tl: String): BatchResult {
        if (texts.isEmpty()) return BatchResult(emptyList(), null, ok = true)
        if (!OnlineTranslateCore.isEndpointAvailable(MYMEMORY_CIRCUIT_KEY)) {
            return BatchResult(texts, null, ok = false, errorMessage = "MyMemory cooldown")
        }
        if (texts.size == 1) {
            val single = executeMyMemoryRequest(texts[0], sl, tl)
            return if (single.first != null) {
                BatchResult(listOf(single.first!!), OnlineTranslateCore.normalizeDisplayCode(single.second), ok = true)
            } else {
                BatchResult(texts, null, ok = false, errorMessage = single.third)
            }
        }
        val packed = packWithAnchors(texts)
        if (packed.length <= 460) {
            val (translatedAll, detected, _) = executeMyMemoryRequest(packed, sl, tl)
            val unpacked = translatedAll?.let { unpackExactAnchors(it, texts) }
            if (unpacked != null) {
                return BatchResult(unpacked, OnlineTranslateCore.normalizeDisplayCode(detected), ok = true)
            }
        }
        return executeParallelSingleForProvider(texts, null) { seg -> executeMyMemoryRequest(seg, sl, tl) }
    }

    fun executeMyMemoryRequest(text: String, sl: String, tl: String): Triple<String?, String?, String?> {
        if (!OnlineTranslateCore.isEndpointAvailable(MYMEMORY_CIRCUIT_KEY)) return Triple(null, null, "MyMemory cooldown")
        val clipped = text.take(480)
        val resolvedTarget = OnlineTranslateCore.toMyMemoryLang(tl)
        val resolvedSource = if (sl == "auto") {
            OnlineTranslateCore.inferScriptSourceLang(clipped, resolvedTarget)
        } else {
            OnlineTranslateCore.toMyMemoryLang(sl)
        }
        if (resolvedSource.equals(resolvedTarget, ignoreCase = true)) {
            return Triple(text, resolvedSource, null)
        }
        return try {
            val url = "https://api.mymemory.translated.net/get?q=${OnlineTranslateCore.encodeParam(clipped)}&langpair=${OnlineTranslateCore.encodeParam("$resolvedSource|$resolvedTarget")}"
            val req = Request.Builder()
                .url(url)
                .get()
                .header("Accept", "application/json")
                .header("User-Agent", OnlineTranslateCore.MOBILE_UA)
                .build()
            OnlineTranslateCore.httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    if (resp.code == 429 || resp.code == 403 || resp.code >= 500) {
                        OnlineTranslateCore.tripCircuitBreaker(MYMEMORY_CIRCUIT_KEY, 25_000L)
                    }
                    return Triple(null, null, "HTTP ${resp.code}")
                }
                val obj = JSONObject(resp.body?.string().orEmpty())
                if (obj.optBoolean("quotaFinished", false) || obj.optInt("responseStatus", 0) != 200) {
                    OnlineTranslateCore.tripCircuitBreaker(MYMEMORY_CIRCUIT_KEY, 25_000L)
                    return Triple(null, null, "MyMemory limit reached")
                }
                val trRaw = obj.optJSONObject("responseData")?.optString("translatedText", "")?.trim().orEmpty()
                val tr = OnlineTranslateCore.unescapeBasicHtml(trRaw)
                if (tr.isEmpty() || tr.startsWith("MYMEMORY WARNING", ignoreCase = true)) {
                    OnlineTranslateCore.tripCircuitBreaker(MYMEMORY_CIRCUIT_KEY, 25_000L)
                    Triple(null, null, "MyMemory quota warning")
                } else {
                    Triple(tr, resolvedSource, null)
                }
            }
        } catch (e: Exception) {
            OnlineTranslateCore.tripCircuitBreaker(MYMEMORY_CIRCUIT_KEY)
            Triple(null, null, e.message ?: "MyMemory unavailable")
        }
    }

    private fun packWithAnchors(texts: List<String>): String {
        val sb = StringBuilder()
        for (i in texts.indices) {
            if (i > 0) sb.append('\n')
            val clean = texts[i].replace(Regex("[\\r\\n]+"), " ")
            sb.append("[[UH").append(i).append("]] ").append(clean)
        }
        return sb.toString()
    }

    private fun unpackExactAnchors(translatedAll: String, texts: List<String>): List<String>? {
        val matches = OnlineTranslateCore.ANCHOR_REGEX.findAll(translatedAll).toList()
        if (matches.size != texts.size) return null
        val out = texts.toMutableList()
        for (mIdx in matches.indices) {
            val match = matches[mIdx]
            val segIdx = match.groupValues.getOrNull(1)?.toIntOrNull() ?: return null
            if (segIdx !in texts.indices) return null
            val start = match.range.last + 1
            val end = if (mIdx + 1 < matches.size) matches[mIdx + 1].range.first else translatedAll.length
            val piece = translatedAll.substring(start, end).trim()
            if (piece.isEmpty()) return null
            out[segIdx] = piece
        }
        return out
    }

    suspend fun executeParallelSingleForProvider(
        texts: List<String>,
        priorError: String?,
        callSegment: suspend (String) -> Triple<String?, String?, String?>
    ): BatchResult = coroutineScope {
        val sem = Semaphore(OnlineTranslateCore.MAX_FALLBACK_CONCURRENCY)
        val results = texts.mapIndexed { idx, segment ->
            async(Dispatchers.IO) { sem.withPermit { idx to callSegment(segment) } }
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

    suspend fun executeParallelSingleFallback(
        texts: List<String>,
        sl: String,
        tl: String,
        priorError: String?
    ): BatchResult = coroutineScope {
        val sem = Semaphore(OnlineTranslateCore.MAX_FALLBACK_CONCURRENCY)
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
}

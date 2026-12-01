package app.harvester.companion.browser.translate

import app.harvester.companion.UHLog
import app.harvester.companion.core.network.UhHttpClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Non-blocking, cancellable HTTP adapters for the 4 independent online translation engines.
 * Every network call uses OkHttp async [Call.enqueue] with cancellation wired to [Call.cancel]
 * so timeouts abort sockets immediately instead of blocking coroutine workers.
 */
internal object OnlineTranslateProviders {

    private const val CIRCUIT_COOLDOWN_MS = 12_000L
    private const val REQ_TIMEOUT_MS = 3_600L
    private const val AUTH_TIMEOUT_MS = 2_800L
    private const val PARALLEL_SINGLE_LIMIT = 4

    private const val MOBILE_UA =
        "Mozilla/5.0 (Linux; Android 15; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/136.0.0.0 Mobile Safari/537.36"

    private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaTypeOrNull()

    private val ENGINE1_ARRAY_ENDPOINTS = listOf(
        "https://translate.googleapis.com/translate_a/t?client=dict-chrome-ex",
        "https://clients5.google.com/translate_a/t?client=dict-chrome-ex",
    )

    private val ENGINE1_SINGLE_ENDPOINTS = listOf(
        "https://translate.googleapis.com/translate_a/single?client=gtx&dt=t",
        "https://clients5.google.com/translate_a/single?client=gtx&dt=t",
        "https://translate.google.com/translate_a/single?client=webapp&dt=t",
    )

    private const val ENGINE2_AUTH_URL = "https://edge.microsoft.com/translate/auth"
    private const val ENGINE2_TRANSLATE_URL =
        "https://api-edge.cognitive.microsofttranslator.com/translate?api-version=3.0"
    private const val ENGINE2_CIRCUIT_KEY = "engine2_batch"

    private val ENGINE3_HOSTS = listOf(
        "https://lingva.lunar.icu",
        "https://translate.plausibility.cloud",
        "https://lingva.ml",
        "https://lingva.thedaviddelta.com",
        "https://lingva.dialectapp.org",
    )

    private const val ENGINE4_CIRCUIT_KEY = "engine4_mt"

    private val MOBILE_RESULT_REGEX = Regex(
        "<div[^>]*class=[\"'][^\"']*result-container[^\"']*[\"'][^>]*>([\\s\\S]*?)</div>",
        RegexOption.IGNORE_CASE
    )

    private val httpClient: OkHttpClient by lazy {
        UhHttpClient.client.newBuilder()
            .connectTimeout(2_600, TimeUnit.MILLISECONDS)
            .readTimeout(3_600, TimeUnit.MILLISECONDS)
            .writeTimeout(2_600, TimeUnit.MILLISECONDS)
            .callTimeout(4_200, TimeUnit.MILLISECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    private val cooldownUntil = ConcurrentHashMap<String, Long>()
    private val engine2TokenMutex = Mutex()

    @Volatile
    private var cachedEngine2Token: String? = null

    @Volatile
    private var cachedEngine2TokenExpiresAtMs: Long = 0L

    data class HttpPayload(
        val code: Int,
        val body: String,
        val error: String? = null,
    ) {
        val isSuccess: Boolean get() = error == null && code in 200..299
    }

    fun isAvailable(key: String): Boolean {
        val until = cooldownUntil[key] ?: return true
        if (System.currentTimeMillis() >= until) {
            cooldownUntil.remove(key)
            return true
        }
        return false
    }

    fun tripBreaker(key: String, durationMs: Long = CIRCUIT_COOLDOWN_MS) {
        cooldownUntil[key] = System.currentTimeMillis() + durationMs
    }

    private suspend fun executeAsync(request: Request, timeoutMs: Long = REQ_TIMEOUT_MS): HttpPayload {
        val result = withTimeoutOrNull(timeoutMs) {
            try {
                awaitOkHttp(request)
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                HttpPayload(-1, "", e.message ?: "Network error")
            }
        }
        return result ?: HttpPayload(-1, "", "Request timed out")
    }

    private suspend fun awaitOkHttp(request: Request): HttpPayload = suspendCancellableCoroutine { cont ->
        val call = httpClient.newCall(request)
        cont.invokeOnCancellation {
            runCatching { call.cancel() }
        }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) {
                    cont.resumeWithException(e)
                }
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { resp ->
                    val code = resp.code
                    val text = runCatching { resp.body?.string().orEmpty() }.getOrDefault("")
                    if (cont.isActive) {
                        cont.resume(HttpPayload(code, text, null))
                    }
                }
            }
        })
    }

    // =========================================================================
    // Cloud Engine 1: Native multi-segment JSON array batch + single fallback
    // =========================================================================

    suspend fun translateEngine1(
        texts: List<String>,
        sl: String,
        tl: String,
        bypassCooldown: Boolean = false,
    ): OnlineTranslateClient.BatchResult {
        if (texts.isEmpty()) return OnlineTranslateClient.BatchResult(emptyList(), null, ok = true)

        // Primary path: native multi-q array POST (zero anchor corruption!)
        val arrayEndpoints = if (bypassCooldown) ENGINE1_ARRAY_ENDPOINTS
        else ENGINE1_ARRAY_ENDPOINTS.filter { isAvailable(it) }.ifEmpty { ENGINE1_ARRAY_ENDPOINTS }

        var lastError: String? = null
        for (ep in arrayEndpoints) {
            val res = requestEngine1ArrayBatch(ep, texts, sl, tl)
            if (res.ok) return res
            lastError = res.errorMessage ?: lastError
        }

        // Secondary path: bounded parallel single-segment calls (no anchors required)
        return runParallelSegments(texts, lastError) { seg ->
            requestEngine1Single(seg, sl, tl, bypassCooldown)
        }
    }

    private suspend fun requestEngine1ArrayBatch(
        endpointBase: String,
        texts: List<String>,
        sl: String,
        tl: String,
    ): OnlineTranslateClient.BatchResult {
        val url = "$endpointBase&sl=${encodeParam(sl)}&tl=${encodeParam(tl)}"
        val formBuilder = FormBody.Builder()
        var totalChars = 0
        for (t in texts) {
            val clipped = t.take(2000)
            totalChars += clipped.length
            formBuilder.add("q", clipped)
        }
        if (totalChars > 4800) {
            return OnlineTranslateClient.BatchResult(texts, null, ok = false, errorMessage = "Batch too large")
        }

        val req = Request.Builder()
            .url(url)
            .post(formBuilder.build())
            .header("User-Agent", MOBILE_UA)
            .header("Accept", "application/json, text/plain, */*")
            .build()

        val resp = executeAsync(req, REQ_TIMEOUT_MS)
        if (!resp.isSuccess) {
            if (resp.code == 429 || resp.code == 403 || resp.code >= 500 || resp.code == -1) {
                tripBreaker(endpointBase)
            }
            return OnlineTranslateClient.BatchResult(
                texts, null, ok = false,
                errorMessage = resp.error ?: "HTTP ${resp.code}"
            )
        }

        val raw = resp.body.trim()
        if (raw.isEmpty() || raw.first() != '[') {
            return OnlineTranslateClient.BatchResult(texts, null, ok = false, errorMessage = "Invalid array response")
        }

        return try {
            val root = JSONArray(raw)
            val out = MutableList(texts.size) { texts[it] }
            var detected: String? = null

            if (texts.size == 1) {
                // Single q returns either ["translated"] or [["translated", "src"]]
                val first = root.opt(0)
                when (first) {
                    is JSONArray -> {
                        val tr = first.optString(0, "").trim()
                        val det = first.optString(1, "").ifBlank { null }
                        if (tr.isEmpty()) return OnlineTranslateClient.BatchResult(texts, null, ok = false, errorMessage = "Empty translation")
                        out[0] = tr
                        detected = det
                    }
                    is String -> {
                        val tr = first.trim()
                        if (tr.isEmpty()) return OnlineTranslateClient.BatchResult(texts, null, ok = false, errorMessage = "Empty translation")
                        out[0] = tr
                        val second = root.optString(1, "").ifBlank { null }
                        if (second != null && second.length <= 10) detected = second
                    }
                    else -> return OnlineTranslateClient.BatchResult(texts, null, ok = false, errorMessage = "Unexpected response shape")
                }
                OnlineTranslateClient.BatchResult(out, OnlineTranslateClient.normalizeDisplayCode(detected), ok = true)
            } else {
                if (root.length() != texts.size) {
                    return OnlineTranslateClient.BatchResult(
                        texts, null, ok = false,
                        errorMessage = "Mismatched batch size (${root.length()}/${texts.size})"
                    )
                }
                for (i in 0 until root.length()) {
                    val item = root.opt(i)
                    when (item) {
                        is JSONArray -> {
                            val tr = item.optString(0, "").trim()
                            if (tr.isNotEmpty()) out[i] = tr
                            if (detected == null) {
                                val det = item.optString(1, "").ifBlank { null }
                                if (det != null) detected = det
                            }
                        }
                        is String -> {
                            val tr = item.trim()
                            if (tr.isNotEmpty()) out[i] = tr
                        }
                    }
                }
                OnlineTranslateClient.BatchResult(out, OnlineTranslateClient.normalizeDisplayCode(detected), ok = true)
            }
        } catch (e: Exception) {
            OnlineTranslateClient.BatchResult(texts, null, ok = false, errorMessage = e.message ?: "Parse error")
        }
    }

    private suspend fun requestEngine1Single(
        text: String,
        sl: String,
        tl: String,
        bypassCooldown: Boolean,
    ): Triple<String?, String?, String?> {
        val endpoints = if (bypassCooldown) ENGINE1_SINGLE_ENDPOINTS
        else ENGINE1_SINGLE_ENDPOINTS.filter { isAvailable(it) }.ifEmpty { ENGINE1_SINGLE_ENDPOINTS }

        var lastErr: String? = null
        for (ep in endpoints) {
            val url = "$ep&sl=${encodeParam(sl)}&tl=${encodeParam(tl)}"
            val body = FormBody.Builder().add("q", text.take(3500)).build()
            val req = Request.Builder()
                .url(url)
                .post(body)
                .header("User-Agent", MOBILE_UA)
                .header("Accept", "application/json, text/plain, */*")
                .build()

            val resp = executeAsync(req, REQ_TIMEOUT_MS)
            if (!resp.isSuccess) {
                if (resp.code == 429 || resp.code == 403 || resp.code >= 500 || resp.code == -1) {
                    tripBreaker(ep)
                }
                lastErr = resp.error ?: "HTTP ${resp.code}"
                continue
            }

            try {
                val root = JSONArray(resp.body)
                val sentencesArr = root.optJSONArray(0) ?: continue
                val sb = StringBuilder(text.length + 32)
                for (i in 0 until sentencesArr.length()) {
                    val pair = sentencesArr.optJSONArray(i) ?: continue
                    val piece = pair.optString(0, "")
                    if (piece.isNotEmpty() && piece != "null") sb.append(piece)
                }
                val joined = sb.toString().trim()
                if (joined.isNotEmpty()) {
                    val det = root.optString(2, "").ifBlank { null }
                    return Triple(joined, det, null)
                }
            } catch (e: Exception) {
                lastErr = e.message ?: "Parse error"
            }
        }

        // Compact mobile HTML fallback
        val mobile = requestEngine1MobileHtml(text, sl, tl)
        if (mobile.first != null) return mobile
        return Triple(null, null, mobile.third ?: lastErr ?: "Cloud Engine 1 unavailable")
    }

    private suspend fun requestEngine1MobileHtml(text: String, sl: String, tl: String): Triple<String?, String?, String?> {
        if (!isAvailable("engine1_mobile")) return Triple(null, null, "Cooldown")
        val url = "https://translate.google.com/m?sl=${encodeParam(sl)}&tl=${encodeParam(tl)}&q=${encodeParam(text.take(1100))}"
        val req = Request.Builder()
            .url(url)
            .get()
            .header("User-Agent", MOBILE_UA)
            .header("Accept", "text/html,application/xhtml+xml")
            .build()
        val resp = executeAsync(req, REQ_TIMEOUT_MS)
        if (!resp.isSuccess) {
            if (resp.code == 429 || resp.code == 403 || resp.code >= 500 || resp.code == -1) {
                tripBreaker("engine1_mobile")
            }
            return Triple(null, null, resp.error ?: "HTTP ${resp.code}")
        }
        val match = MOBILE_RESULT_REGEX.find(resp.body) ?: return Triple(null, null, "No translated output")
        val stripped = match.groupValues[1].replace(Regex("<[^>]+>"), "")
        val clean = unescapeBasicHtml(stripped).trim()
        return if (clean.isEmpty()) Triple(null, null, "Empty result") else Triple(clean, null, null)
    }

    // =========================================================================
    // Cloud Engine 2: Native structured JSON neural batch with non-blocking auth
    // =========================================================================

    private suspend fun fetchEngine2Token(forceRefresh: Boolean = false): String? {
        val now = System.currentTimeMillis()
        if (!forceRefresh) {
            val existing = cachedEngine2Token
            if (!existing.isNullOrBlank() && now < cachedEngine2TokenExpiresAtMs) {
                return existing
            }
        }
        return engine2TokenMutex.withLock {
            val recheckNow = System.currentTimeMillis()
            val existing = cachedEngine2Token
            if (!forceRefresh && !existing.isNullOrBlank() && recheckNow < cachedEngine2TokenExpiresAtMs) {
                return@withLock existing
            }
            val req = Request.Builder()
                .url(ENGINE2_AUTH_URL)
                .get()
                .header("User-Agent", MOBILE_UA)
                .header("Accept", "text/plain, */*")
                .build()
            val resp = executeAsync(req, AUTH_TIMEOUT_MS)
            if (!resp.isSuccess) {
                if (resp.code == 429 || resp.code == 403 || resp.code >= 500 || resp.code == -1) {
                    tripBreaker(ENGINE2_CIRCUIT_KEY)
                }
                UHLog.w("translate_online", "Engine 2 auth failed: ${resp.error ?: "HTTP ${resp.code}"}")
                return@withLock null
            }
            val token = resp.body.trim()
            if (token.length > 20) {
                cachedEngine2Token = token
                cachedEngine2TokenExpiresAtMs = System.currentTimeMillis() + 480_000L
                token
            } else {
                null
            }
        }
    }

    suspend fun translateEngine2(
        texts: List<String>,
        sl: String,
        tl: String,
        bypassCooldown: Boolean = false,
        retryAuthOn401: Boolean = true,
    ): OnlineTranslateClient.BatchResult {
        if (texts.isEmpty()) return OnlineTranslateClient.BatchResult(emptyList(), null, ok = true)
        if (!bypassCooldown && !isAvailable(ENGINE2_CIRCUIT_KEY)) {
            return OnlineTranslateClient.BatchResult(texts, null, ok = false, errorMessage = "Cloud Engine 2 cooling down")
        }

        val token = fetchEngine2Token(forceRefresh = false)
            ?: return OnlineTranslateClient.BatchResult(texts, null, ok = false, errorMessage = "Cloud Engine 2 auth unavailable")

        val toCode = toEngine2Lang(tl).ifBlank { "en" }
        val fromCode = toEngine2Lang(sl)
        val url = buildString {
            append(ENGINE2_TRANSLATE_URL)
            append("&to=").append(encodeParam(toCode))
            if (fromCode.isNotBlank()) {
                append("&from=").append(encodeParam(fromCode))
            }
        }

        val arrPayload = JSONArray()
        for (t in texts) {
            arrPayload.put(JSONObject().put("Text", t.take(4000)))
        }
        val req = Request.Builder()
            .url(url)
            .post(arrPayload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .header("Authorization", "Bearer $token")
            .header("Content-Type", "application/json; charset=utf-8")
            .header("User-Agent", MOBILE_UA)
            .build()

        val resp = executeAsync(req, REQ_TIMEOUT_MS + 400L)
        if (resp.code == 401 && retryAuthOn401) {
            val fresh = fetchEngine2Token(forceRefresh = true)
            if (fresh != null) {
                return translateEngine2(texts, sl, tl, bypassCooldown = true, retryAuthOn401 = false)
            }
        }
        if (!resp.isSuccess) {
            if (resp.code == 429 || resp.code == 403 || resp.code >= 500 || resp.code == -1) {
                tripBreaker(ENGINE2_CIRCUIT_KEY)
            }
            return OnlineTranslateClient.BatchResult(
                texts, null, ok = false,
                errorMessage = resp.error ?: "HTTP ${resp.code}"
            )
        }

        val raw = resp.body.trim()
        if (raw.isEmpty() || raw.first() != '[') {
            return OnlineTranslateClient.BatchResult(texts, null, ok = false, errorMessage = "Malformed JSON response")
        }

        return try {
            val arr = JSONArray(raw)
            if (arr.length() != texts.size) {
                return OnlineTranslateClient.BatchResult(texts, null, ok = false, errorMessage = "Mismatched batch length")
            }
            val out = MutableList(texts.size) { texts[it] }
            var detected: String? = null
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                if (detected == null) {
                    val det = obj.optJSONObject("detectedLanguage")?.optString("language", "")
                    if (!det.isNullOrBlank()) detected = det
                }
                val translatedText = obj.optJSONArray("translations")
                    ?.optJSONObject(0)
                    ?.optString("text", "")
                if (!translatedText.isNullOrBlank()) {
                    out[i] = translatedText
                }
            }
            OnlineTranslateClient.BatchResult(out, OnlineTranslateClient.normalizeDisplayCode(detected), ok = true)
        } catch (e: Exception) {
            OnlineTranslateClient.BatchResult(texts, null, ok = false, errorMessage = e.message ?: "Parse error")
        }
    }

    // =========================================================================
    // Cloud Engine 3: Open proxy cluster with safe path escaping
    // =========================================================================

    suspend fun translateEngine3(
        texts: List<String>,
        sl: String,
        tl: String,
        bypassCooldown: Boolean = false,
    ): OnlineTranslateClient.BatchResult {
        if (texts.isEmpty()) return OnlineTranslateClient.BatchResult(emptyList(), null, ok = true)
        return runParallelSegments(texts, null) { seg ->
            requestEngine3Single(seg, sl, tl, bypassCooldown)
        }
    }

    private suspend fun requestEngine3Single(
        text: String,
        sl: String,
        tl: String,
        bypassCooldown: Boolean,
    ): Triple<String?, String?, String?> {
        // Slashes inside path segment break proxy URL routers; normalize safely before encoding
        val sanitized = text.take(1000).replace('/', ' ').replace('\n', ' ').trim()
        if (sanitized.isEmpty()) return Triple(text, null, null)
        val encodedText = encodeParam(sanitized).replace("+", "%20")

        val hosts = if (bypassCooldown) ENGINE3_HOSTS
        else ENGINE3_HOSTS.filter { isAvailable(it) }.ifEmpty { ENGINE3_HOSTS }

        var lastErr: String? = null
        for (host in hosts) {
            val url = "$host/api/v1/${encodeParam(sl)}/${encodeParam(tl)}/$encodedText"
            val req = Request.Builder()
                .url(url)
                .get()
                .header("Accept", "application/json")
                .header("User-Agent", MOBILE_UA)
                .build()
            val resp = executeAsync(req, REQ_TIMEOUT_MS)
            if (!resp.isSuccess) {
                tripBreaker(host)
                lastErr = resp.error ?: "HTTP ${resp.code}"
                continue
            }
            try {
                val obj = JSONObject(resp.body)
                val tr = obj.optString("translation", "").trim()
                val det = obj.optJSONObject("info")?.optString("detectedSource", "")?.ifBlank { null }
                if (tr.isNotEmpty()) return Triple(tr, det, null)
                lastErr = "Empty proxy response"
            } catch (e: Exception) {
                tripBreaker(host)
                lastErr = e.message ?: "Invalid proxy payload"
            }
        }
        return Triple(null, null, lastErr ?: "Cloud Engine 3 unavailable")
    }

    // =========================================================================
    // Cloud Engine 4: Community translation memory with smart source inference
    // =========================================================================

    suspend fun translateEngine4(
        texts: List<String>,
        sl: String,
        tl: String,
        docLangHint: String? = null,
        bypassCooldown: Boolean = false,
    ): OnlineTranslateClient.BatchResult {
        if (texts.isEmpty()) return OnlineTranslateClient.BatchResult(emptyList(), null, ok = true)
        if (!bypassCooldown && !isAvailable(ENGINE4_CIRCUIT_KEY)) {
            return OnlineTranslateClient.BatchResult(texts, null, ok = false, errorMessage = "Cloud Engine 4 cooling down")
        }
        return runParallelSegments(texts, null) { seg ->
            requestEngine4Single(seg, sl, tl, docLangHint, bypassCooldown)
        }
    }

    private suspend fun requestEngine4Single(
        text: String,
        sl: String,
        tl: String,
        docLangHint: String?,
        bypassCooldown: Boolean,
    ): Triple<String?, String?, String?> {
        if (!bypassCooldown && !isAvailable(ENGINE4_CIRCUIT_KEY)) {
            return Triple(null, null, "Cloud Engine 4 cooling down")
        }
        val clipped = text.take(450).trim()
        if (clipped.isEmpty()) return Triple(text, null, null)

        val resolvedTarget = toEngine4Lang(tl)
        val resolvedSource = if (sl == "auto") {
            inferSourceLang(clipped, resolvedTarget, docLangHint)
        } else {
            toEngine4Lang(sl)
        }
        if (resolvedSource.equals(resolvedTarget, ignoreCase = true)) {
            return Triple(text, resolvedSource, null)
        }

        val url = "https://api.mymemory.translated.net/get?q=${encodeParam(clipped)}&langpair=${encodeParam("$resolvedSource|$resolvedTarget")}"
        val req = Request.Builder()
            .url(url)
            .get()
            .header("Accept", "application/json")
            .header("User-Agent", MOBILE_UA)
            .build()

        val resp = executeAsync(req, REQ_TIMEOUT_MS)
        if (!resp.isSuccess) {
            if (resp.code == 429 || resp.code == 403 || resp.code >= 500 || resp.code == -1) {
                tripBreaker(ENGINE4_CIRCUIT_KEY, 20_000L)
            }
            return Triple(null, null, resp.error ?: "HTTP ${resp.code}")
        }

        return try {
            val obj = JSONObject(resp.body)
            val statusInt = obj.optInt("responseStatus", 0)
            if (obj.optBoolean("quotaFinished", false) || (statusInt != 0 && statusInt != 200)) {
                tripBreaker(ENGINE4_CIRCUIT_KEY, 25_000L)
                return Triple(null, null, "Cloud Engine 4 quota reached")
            }
            val trRaw = obj.optJSONObject("responseData")?.optString("translatedText", "")?.trim().orEmpty()
            val tr = unescapeBasicHtml(trRaw)
            if (tr.isEmpty()) Triple(null, null, "Empty translation")
            else Triple(tr, resolvedSource, null)
        } catch (e: Exception) {
            Triple(null, null, e.message ?: "Parse error")
        }
    }

    // =========================================================================
    // Shared Helpers
    // =========================================================================

    private suspend fun runParallelSegments(
        texts: List<String>,
        priorError: String?,
        callSegment: suspend (String) -> Triple<String?, String?, String?>,
    ): OnlineTranslateClient.BatchResult = coroutineScope {
        val sem = Semaphore(PARALLEL_SINGLE_LIMIT)
        val results = texts.mapIndexed { idx, seg ->
            async {
                sem.withPermit {
                    idx to callSegment(seg)
                }
            }
        }.awaitAll()

        val out = MutableList(texts.size) { texts[it] }
        var detected: String? = null
        var okCount = 0
        var lastErr = priorError

        for ((idx, triple) in results) {
            val (tr, det, err) = triple
            if (tr != null) {
                out[idx] = tr
                okCount++
                if (detected == null && !det.isNullOrBlank()) detected = det
            } else if (err != null) {
                lastErr = err
            }
        }

        if (okCount > 0) {
            OnlineTranslateClient.BatchResult(out, OnlineTranslateClient.normalizeDisplayCode(detected), ok = true)
        } else {
            OnlineTranslateClient.BatchResult(texts, null, ok = false, errorMessage = lastErr ?: "Translation failed")
        }
    }

    private fun toEngine2Lang(code: String): String {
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

    private fun toEngine4Lang(code: String): String = when (code.lowercase(Locale.ROOT)) {
        "iw" -> "he"
        "tl" -> "fil"
        else -> code
    }

    private fun inferSourceLang(text: String, targetLang: String, docLangHint: String?): String {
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
        val cleanHint = docLangHint?.trim()?.lowercase(Locale.ROOT)?.substringBefore('-')?.substringBefore('_')
        if (!cleanHint.isNullOrBlank() && cleanHint != "auto" && !cleanHint.equals(targetLang, ignoreCase = true)) {
            return toEngine4Lang(cleanHint)
        }
        val lower = " ${text.lowercase(Locale.ROOT)} "
        if (targetLang.equals("en", ignoreCase = true)) {
            return when {
                lower.contains(" der ") || lower.contains(" die ") || lower.contains(" und ") || lower.contains(" nicht ") -> "de"
                lower.contains(" les ") || lower.contains(" des ") || lower.contains(" une ") || lower.contains(" pour ") -> "fr"
                lower.contains(" que ") || lower.contains(" los ") || lower.contains(" las ") || lower.contains(" para ") -> "es"
                lower.contains(" não ") || lower.contains(" com ") || lower.contains(" uma ") || lower.contains(" para ") -> "pt"
                lower.contains(" della ") || lower.contains(" degli ") || lower.contains(" che ") || lower.contains(" sono ") -> "it"
                lower.contains(" een ") || lower.contains(" het ") || lower.contains(" van ") -> "nl"
                lower.contains(" bir ") || lower.contains(" ve ") || lower.contains(" için ") -> "tr"
                lower.contains(" yang ") || lower.contains(" dan ") || lower.contains(" untuk ") -> "id"
                else -> "es"
            }
        }
        return "en"
    }

    private fun unescapeBasicHtml(input: String): String = input
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&apos;", "'")

    private fun encodeParam(value: String): String =
        runCatching { URLEncoder.encode(value, "UTF-8") }.getOrDefault(value)
}

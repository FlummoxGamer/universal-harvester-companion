package app.harvester.companion.browser.translate

import app.harvester.companion.UHLog
import app.harvester.companion.browser.translate.OnlineTranslateClient.BatchResult
import kotlinx.coroutines.CancellationException
import okhttp3.FormBody
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicInteger

/**
 * Live-verified Bing Translator web session transport with clean newline-batched plain text
 * (no fragile HTML tag markers), preserving geo-redirected hosts and incrementing IID counters.
 */
internal object BingWebSessionTransport {

    private const val BING_HOME_URL = "https://www.bing.com/translator"
    private const val BING_HOST_KEY = "bing_web"
    private const val MAX_PACK_CHARS = 920
    private const val MAX_SUB_BATCHES = 6

    private data class WebSession(
        val host: String,
        val ig: String,
        val iidBase: String,
        val key: String,
        val token: String,
        val cookieHeader: String,
        val expiresAtMs: Long,
        val seq: AtomicInteger = AtomicInteger(1),
    )

    private val sessionLock = Any()

    @Volatile
    private var cachedSession: WebSession? = null

    private val IG_REGEX = Regex("""(?:,?\s*IG\s*:\s*["']([^"']+)["']|"ig"\s*:\s*"([^"]+)")""")
    private val IID_REGEX = Regex("""data-iid\s*=\s*["']([^"']+)["']""")
    private val HELPER_REGEX = Regex("""params_AbusePreventionHelper\s*=\s*\[\s*([^,\]]+)\s*,\s*"([^"]+)"\s*""")
    private val LINE_BREAK_REGEX = Regex("""[\r\n]+""")

    suspend fun executeBatch(
        texts: List<String>,
        sl: String,
        tl: String,
        sessionId: Long = 0L,
    ): BatchResult {
        if (texts.isEmpty()) return BatchResult(emptyList(), null, ok = true)
        if (!OnlineTranslatePacer.isAvailable(BING_HOST_KEY)) {
            return BatchResult(texts, null, ok = false, errorMessage = "Bing cooldown")
        }

        val session = fetchSession(forceRefresh = false, sessionId = sessionId)
            ?: return BatchResult(texts, null, ok = false, errorMessage = "Bing session unavailable")

        val toCode = OnlineTranslateCore.toMicrosoftLang(tl).ifBlank { "en" }
        val fromCode = OnlineTranslateCore.toMicrosoftLang(sl).ifBlank { "auto-detect" }

        val normalizedInputs = texts.map { LINE_BREAK_REGEX.replace(it, " ").trim().take(MAX_PACK_CHARS) }
        val subBatches = packBoundedSubBatches(normalizedInputs).take(MAX_SUB_BATCHES)

        val out = MutableList(texts.size) { texts[it] }
        var detected: String? = null
        var anyTranslated = false
        var lastError: String? = null

        for (indices in subBatches) {
            if (!OnlineTranslateCallRegistry.isSessionActive(sessionId)) {
                throw CancellationException("Translation cancelled")
            }
            OnlineTranslatePacer.awaitSlot(BING_HOST_KEY, sessionId, minSpacingMs = 140L)
            val slice = indices.map { normalizedInputs[it] }
            val payload = slice.joinToString("\n")
            val (translated, det, err) = postSingle(session, payload, fromCode, toCode, sessionId, retryOnAuth = true)
            if (translated == null) {
                lastError = err
                continue
            }
            if (detected == null && !det.isNullOrBlank()) detected = det

            if (slice.size == 1) {
                val clean = translated.trim()
                if (clean.isNotEmpty()) {
                    out[indices[0]] = clean
                    anyTranslated = true
                }
                continue
            }

            val lines = translated.split('\n').map { it.trim() }
            if (lines.size == slice.size) {
                for (k in indices.indices) {
                    val piece = lines[k]
                    if (piece.isNotEmpty()) {
                        out[indices[k]] = piece
                    }
                }
                anyTranslated = true
            } else {
                // Rare line-count drift: fall back to up to 4 small individual translations so nothing corrupts.
                val fallbackLimit = minOf(indices.size, 4)
                for (k in 0 until fallbackLimit) {
                    if (!OnlineTranslateCallRegistry.isSessionActive(sessionId)) {
                        throw CancellationException("Translation cancelled")
                    }
                    OnlineTranslatePacer.awaitSlot(BING_HOST_KEY, sessionId, minSpacingMs = 110L)
                    val (singleTr, singleDet, _) = postSingle(
                        session,
                        slice[k],
                        fromCode,
                        toCode,
                        sessionId,
                        retryOnAuth = false,
                    )
                    if (detected == null && !singleDet.isNullOrBlank()) detected = singleDet
                    if (!singleTr.isNullOrBlank()) {
                        out[indices[k]] = singleTr.trim()
                        anyTranslated = true
                    }
                }
                if (!anyTranslated) {
                    lastError = "Bing line alignment mismatch"
                }
            }
        }

        return if (anyTranslated) {
            OnlineTranslatePacer.recordSuccess(BING_HOST_KEY)
            BatchResult(out, OnlineTranslateCore.normalizeDisplayCode(detected), ok = true)
        } else {
            BatchResult(texts, null, ok = false, errorMessage = lastError ?: "Bing translate failed")
        }
    }

    private fun packBoundedSubBatches(texts: List<String>): List<List<Int>> {
        val result = mutableListOf<List<Int>>()
        var cur = mutableListOf<Int>()
        var curChars = 0
        for (i in texts.indices) {
            val len = texts[i].length + 2
            if (cur.isNotEmpty() && (curChars + len > MAX_PACK_CHARS || cur.size >= 12)) {
                result.add(cur)
                cur = mutableListOf()
                curChars = 0
            }
            cur.add(i)
            curChars += len
        }
        if (cur.isNotEmpty()) result.add(cur)
        return result
    }

    private fun fetchSession(forceRefresh: Boolean, sessionId: Long): WebSession? {
        val now = System.currentTimeMillis()
        if (!forceRefresh) {
            cachedSession?.takeIf { now < it.expiresAtMs }?.let { return it }
        }
        synchronized(sessionLock) {
            val recheck = System.currentTimeMillis()
            if (!forceRefresh) {
                cachedSession?.takeIf { recheck < it.expiresAtMs }?.let { return it }
            }
            if (!OnlineTranslateCallRegistry.isSessionActive(sessionId)) {
                throw CancellationException("Translation cancelled")
            }
            return try {
                val req = Request.Builder()
                    .url(BING_HOME_URL)
                    .get()
                    .header("User-Agent", OnlineTranslateCore.EDGE_DESKTOP_UA)
                    .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                    .header("Accept-Language", "en-US,en;q=0.9")
                    .build()

                OnlineTranslateCallRegistry.executeCancellable(sessionId, OnlineTranslateCore.httpClient, req) { resp ->
                    if (!resp.isSuccessful) {
                        OnlineTranslatePacer.recordFailure(BING_HOST_KEY, resp.code)
                        return@executeCancellable null
                    }
                    val finalHost = resp.request.url.host.ifBlank { "www.bing.com" }
                    val html = resp.body?.string().orEmpty()
                    val helperMatch = HELPER_REGEX.find(html)
                    val key = helperMatch?.groupValues?.getOrNull(1)?.trim().orEmpty()
                    val token = helperMatch?.groupValues?.getOrNull(2)?.trim().orEmpty()
                    if (key.isBlank() || token.isBlank()) {
                        OnlineTranslatePacer.recordFailure(BING_HOST_KEY, resp.code)
                        return@executeCancellable null
                    }
                    val igMatch = IG_REGEX.find(html)
                    val ig = (igMatch?.groupValues?.getOrNull(1)?.ifBlank { null }
                        ?: igMatch?.groupValues?.getOrNull(2)?.ifBlank { null }).orEmpty()
                    val iidRaw = IID_REGEX.find(html)?.groupValues?.getOrNull(1)?.ifBlank { null }
                        ?: "translator.5028"
                    val iidBase = iidRaw.substringBeforeLast('.', iidRaw).ifBlank { "translator.5028" }
                    val cookies = resp.headers("Set-Cookie")
                        .mapNotNull { it.substringBefore(';').trim().takeIf { p -> p.contains('=') } }
                        .joinToString("; ")
                    WebSession(
                        host = finalHost,
                        ig = ig,
                        iidBase = iidBase,
                        key = key,
                        token = token,
                        cookieHeader = cookies,
                        expiresAtMs = System.currentTimeMillis() + 25 * 60 * 1000L,
                    ).also { cachedSession = it }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                UHLog.w("translate_online", "Bing session fetch failed: ${e.message}")
                OnlineTranslatePacer.recordFailure(BING_HOST_KEY, httpCode = 0)
                null
            }
        }
    }

    private fun postSingle(
        session: WebSession,
        text: String,
        fromLang: String,
        toLang: String,
        sessionId: Long,
        retryOnAuth: Boolean,
    ): Triple<String?, String?, String?> {
        return try {
            val iidParam = "${session.iidBase}.${session.seq.getAndIncrement()}"
            val origin = "https://${session.host}"
            val url = buildString {
                append(origin).append("/ttranslatev3?isVertical=1")
                if (session.ig.isNotBlank()) append("&IG=").append(OnlineTranslateCore.encodeParam(session.ig))
                append("&IID=").append(OnlineTranslateCore.encodeParam(iidParam))
            }
            val body = FormBody.Builder()
                .add("fromLang", fromLang)
                .add("to", toLang)
                .add("text", text)
                .add("token", session.token)
                .add("key", session.key)
                .add("tryFetchingGenderDebiasedTranslations", "true")
                .build()
            val reqBuilder = Request.Builder()
                .url(url)
                .post(body)
                .header("User-Agent", OnlineTranslateCore.EDGE_DESKTOP_UA)
                .header("Origin", origin)
                .header("Referer", "$origin/translator")
                .header("Accept", "application/json, text/plain, */*")
            if (session.cookieHeader.isNotBlank()) {
                reqBuilder.header("Cookie", session.cookieHeader)
            }

            OnlineTranslateCallRegistry.executeCancellable(sessionId, OnlineTranslateCore.httpClient, reqBuilder.build()) { resp ->
                if ((resp.code == 401 || resp.code == 403 || resp.code == 429) && retryOnAuth) {
                    val refreshed = fetchSession(forceRefresh = true, sessionId = sessionId)
                    if (refreshed != null) {
                        return@executeCancellable postSingle(refreshed, text, fromLang, toLang, sessionId, retryOnAuth = false)
                    }
                }
                if (!resp.isSuccessful) {
                    if (resp.code == 403 || resp.code == 429 || resp.code >= 500) {
                        val retryAfter = OnlineTranslatePacer.parseRetryAfterSeconds(resp.header("Retry-After"))
                        OnlineTranslatePacer.recordFailure(BING_HOST_KEY, resp.code, retryAfter)
                    }
                    return@executeCancellable Triple(null, null, "Bing HTTP ${resp.code}")
                }
                val raw = resp.body?.string()?.trim().orEmpty()
                if (raw.startsWith("{")) {
                    val obj = JSONObject(raw)
                    if (obj.has("statusCode") && obj.optInt("statusCode", 200) != 200) {
                        if (retryOnAuth) {
                            val refreshed = fetchSession(forceRefresh = true, sessionId = sessionId)
                            if (refreshed != null) {
                                return@executeCancellable postSingle(refreshed, text, fromLang, toLang, sessionId, retryOnAuth = false)
                            }
                        }
                        return@executeCancellable Triple(null, null, obj.optString("errorMessage", "Bing error"))
                    }
                }
                if (!raw.startsWith("[")) {
                    return@executeCancellable Triple(null, null, "Malformed Bing response")
                }
                val arr = JSONArray(raw)
                val first = arr.optJSONObject(0) ?: return@executeCancellable Triple(null, null, "Empty Bing payload")
                val tr = first.optJSONArray("translations")?.optJSONObject(0)?.optString("text", "")?.trim().orEmpty()
                val det = first.optJSONObject("detectedLanguage")?.optString("language", "")?.ifBlank { null }
                if (tr.isEmpty()) Triple(null, null, "Empty Bing text") else Triple(tr, det, null)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            OnlineTranslatePacer.recordFailure(BING_HOST_KEY, httpCode = 0)
            Triple(null, null, e.message ?: "Bing network error")
        }
    }
}

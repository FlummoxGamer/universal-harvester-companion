package app.harvester.companion.browser.translate

import app.harvester.companion.UHLog
import app.harvester.companion.browser.translate.OnlineTranslateClient.BatchResult
import kotlinx.coroutines.CancellationException
import okhttp3.FormBody
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/**
 * Microsoft Edge + Bing Web Session (`ttranslatev3`) transport.
 * Uses Edge cognitive JSON endpoint as fast primary and transparently falls back
 * to live Bing Web session (`IG`/`IID`/`AbusePreventionHelper` token + key + cookies)
 * whenever Edge auth throttles or returns 401/403.
 */
internal object BingWebTranslateTransport {

    private const val EDGE_AUTH_URL = "https://edge.microsoft.com/translate/auth"
    private const val EDGE_TRANSLATE_URL =
        "https://api-edge.cognitive.microsofttranslator.com/translate?api-version=3.0"
    private const val BING_TRANSLATOR_HOME = "https://www.bing.com/translator"
    private const val BING_TRANSLATE_URL = "https://www.bing.com/ttranslatev3"
    private const val EDGE_CIRCUIT_KEY = "microsoft_edge"
    private const val BING_WEB_CIRCUIT_KEY = "bing_web_v3"

    private val edgeTokenLock = Any()
    @Volatile
    private var cachedEdgeToken: String? = null
    @Volatile
    private var cachedEdgeTokenExpiresAtMs: Long = 0L

    private data class BingWebSession(
        val ig: String,
        val iid: String,
        val key: String,
        val token: String,
        val cookieHeader: String,
        val expiresAtMs: Long,
    )

    private val bingSessionLock = Any()
    @Volatile
    private var cachedBingSession: BingWebSession? = null

    private val IG_REGEX = Regex(""",?\s*IG\s*:\s*["']([^"']+)["']|"ig"\s*:\s*"([^"]+)"""")
    private val IID_REGEX = Regex("""data-iid\s*=\s*["']([^"']+)["']""")
    private val HELPER_REGEX = Regex("""params_AbusePreventionHelper\s*=\s*\[\s*([^,\]]+)\s*,\s*"([^"]+)"\s*""")

    fun executeBatch(
        texts: List<String>,
        sl: String,
        tl: String,
        bypassCooldown: Boolean = false,
        sessionId: Long = 0L,
    ): BatchResult {
        if (texts.isEmpty()) return BatchResult(emptyList(), null, ok = true)
        if (!OnlineTranslateCallRegistry.isSessionActive(sessionId)) {
            throw CancellationException("Translation cancelled")
        }

        if (bypassCooldown || OnlineTranslateCore.isEndpointAvailable(EDGE_CIRCUIT_KEY)) {
            val edgeRes = executeEdgeCognitiveBatch(
                texts = texts,
                sl = sl,
                tl = tl,
                retryAuthOn401 = true,
                sessionId = sessionId,
            )
            if (edgeRes.ok) return edgeRes
        }

        if (bypassCooldown || OnlineTranslateCore.isEndpointAvailable(BING_WEB_CIRCUIT_KEY)) {
            val bingRes = executeBingWebSessionBatch(texts, sl, tl, sessionId)
            if (bingRes.ok) return bingRes
            return bingRes
        }

        return BatchResult(texts, null, ok = false, errorMessage = "Microsoft cooldown")
    }

    private fun fetchEdgeAuthToken(forceRefresh: Boolean, sessionId: Long): String? {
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
                OnlineTranslateCallRegistry.executeCancellable(sessionId, OnlineTranslateCore.httpClient, req) { resp ->
                    if (!resp.isSuccessful) {
                        OnlineTranslateCore.tripCircuitBreaker(EDGE_CIRCUIT_KEY, 25_000L)
                        return@executeCancellable null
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
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                UHLog.w("translate_online", "Edge auth fetch error: ${e.message}")
                OnlineTranslateCore.tripCircuitBreaker(EDGE_CIRCUIT_KEY, 25_000L)
                null
            }
        }
    }

    private fun executeEdgeCognitiveBatch(
        texts: List<String>,
        sl: String,
        tl: String,
        retryAuthOn401: Boolean,
        sessionId: Long,
    ): BatchResult {
        val token = fetchEdgeAuthToken(forceRefresh = false, sessionId = sessionId)
            ?: return BatchResult(texts, null, ok = false, errorMessage = "Edge auth unavailable")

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

            OnlineTranslateCallRegistry.executeCancellable(sessionId, OnlineTranslateCore.httpClient, req) { resp ->
                if (resp.code == 401 && retryAuthOn401) {
                    val freshToken = fetchEdgeAuthToken(forceRefresh = true, sessionId = sessionId)
                    if (freshToken != null) {
                        return@executeCancellable executeEdgeCognitiveBatch(
                            texts = texts,
                            sl = sl,
                            tl = tl,
                            retryAuthOn401 = false,
                            sessionId = sessionId,
                        )
                    }
                }
                if (resp.code == 429 || resp.code == 403 || resp.code >= 500) {
                    OnlineTranslateCore.tripCircuitBreaker(EDGE_CIRCUIT_KEY, 25_000L)
                    return@executeCancellable BatchResult(texts, null, ok = false, errorMessage = "Edge HTTP ${resp.code}")
                }
                if (!resp.isSuccessful) {
                    return@executeCancellable BatchResult(texts, null, ok = false, errorMessage = "Edge HTTP ${resp.code}")
                }
                val raw = resp.body?.string().orEmpty()
                if (raw.isBlank() || raw.first() != '[') {
                    return@executeCancellable BatchResult(texts, null, ok = false, errorMessage = "Malformed Edge payload")
                }
                val arr = JSONArray(raw)
                if (arr.length() != texts.size) {
                    return@executeCancellable BatchResult(texts, null, ok = false, errorMessage = "Edge batch length mismatch")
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
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            UHLog.w("translate_online", "Edge batch error: ${e.message}")
            OnlineTranslateCore.tripCircuitBreaker(EDGE_CIRCUIT_KEY, 25_000L)
            BatchResult(texts, null, ok = false, errorMessage = e.message ?: "Edge network error")
        }
    }

    private fun fetchBingWebSession(forceRefresh: Boolean, sessionId: Long): BingWebSession? {
        val now = System.currentTimeMillis()
        if (!forceRefresh) {
            cachedBingSession?.takeIf { now < it.expiresAtMs }?.let { return it }
        }
        synchronized(bingSessionLock) {
            val recheck = System.currentTimeMillis()
            if (!forceRefresh) {
                cachedBingSession?.takeIf { recheck < it.expiresAtMs }?.let { return it }
            }
            return try {
                val req = Request.Builder()
                    .url(BING_TRANSLATOR_HOME)
                    .get()
                    .header("User-Agent", OnlineTranslateCore.EDGE_DESKTOP_UA)
                    .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                    .header("Accept-Language", "en-US,en;q=0.9")
                    .build()
                OnlineTranslateCallRegistry.executeCancellable(sessionId, OnlineTranslateCore.httpClient, req) { resp ->
                    if (!resp.isSuccessful) {
                        OnlineTranslateCore.tripCircuitBreaker(BING_WEB_CIRCUIT_KEY, 25_000L)
                        return@executeCancellable null
                    }
                    val html = resp.body?.string().orEmpty()
                    val helperMatch = HELPER_REGEX.find(html)
                    val key = helperMatch?.groupValues?.getOrNull(1)?.trim().orEmpty()
                    val token = helperMatch?.groupValues?.getOrNull(2)?.trim().orEmpty()
                    if (key.isBlank() || token.isBlank()) {
                        OnlineTranslateCore.tripCircuitBreaker(BING_WEB_CIRCUIT_KEY, 25_000L)
                        return@executeCancellable null
                    }
                    val igMatch = IG_REGEX.find(html)
                    val ig = (igMatch?.groupValues?.getOrNull(1)?.ifBlank { null }
                        ?: igMatch?.groupValues?.getOrNull(2)?.ifBlank { null }).orEmpty()
                    val iid = IID_REGEX.find(html)?.groupValues?.getOrNull(1)?.ifBlank { null }
                        ?: "translator.5028.1"
                    val cookiePairs = resp.headers("Set-Cookie")
                        .mapNotNull { it.substringBefore(';').trim().takeIf { p -> p.contains('=') } }
                    val cookieHeader = cookiePairs.joinToString("; ")
                    BingWebSession(
                        ig = ig,
                        iid = iid,
                        key = key,
                        token = token,
                        cookieHeader = cookieHeader,
                        expiresAtMs = System.currentTimeMillis() + 30 * 60 * 1000L
                    ).also { cachedBingSession = it }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                UHLog.w("translate_online", "Bing web session fetch error: ${e.message}")
                OnlineTranslateCore.tripCircuitBreaker(BING_WEB_CIRCUIT_KEY, 25_000L)
                null
            }
        }
    }

    private fun executeBingWebSessionBatch(
        texts: List<String>,
        sl: String,
        tl: String,
        sessionId: Long,
    ): BatchResult {
        val bingSession = fetchBingWebSession(forceRefresh = false, sessionId = sessionId)
            ?: return BatchResult(texts, null, ok = false, errorMessage = "Bing web session unavailable")

        val toCode = OnlineTranslateCore.toMicrosoftLang(tl).ifBlank { "en" }
        val fromCode = OnlineTranslateCore.toMicrosoftLang(sl).ifBlank { "auto-detect" }

        // Bing ttranslatev3 accepts up to ~1000 chars per request; pack multiple texts using [[UH#]] anchors when small
        if (texts.size > 1) {
            val packed = buildString {
                for (i in texts.indices) {
                    if (i > 0) append('\n')
                    append("[[UH").append(i).append("]] ")
                    append(texts[i].replace(Regex("[\\r\\n]+"), " ").replace("[[UH", "[UH"))
                }
            }
            if (packed.length <= 920) {
                val (tr, det, _) = postBingWebSingle(bingSession, packed, fromCode, toCode, sessionId, retryOnAuth = true)
                if (tr != null) {
                    val unpacked = unpackAnchorsLenient(tr, texts)
                    if (unpacked != null) {
                        return BatchResult(unpacked, OnlineTranslateCore.normalizeDisplayCode(det), ok = true)
                    }
                }
            }
        }

        // Sub-chunk individually in sequential safe packets if > 920 chars or anchor didn't hold
        val out = MutableList(texts.size) { texts[it] }
        var detected: String? = null
        var lastError: String? = null
        for (i in texts.indices) {
            if (!OnlineTranslateCallRegistry.isSessionActive(sessionId)) {
                throw CancellationException("Translation cancelled")
            }
            val (tr, det, err) = postBingWebSingle(bingSession, texts[i].take(950), fromCode, toCode, sessionId, retryOnAuth = true)
            if (tr == null) {
                lastError = err
                return BatchResult(texts, null, ok = false, errorMessage = lastError ?: "Bing translate failed")
            }
            out[i] = tr
            if (detected == null && !det.isNullOrBlank()) detected = det
        }
        return BatchResult(out, OnlineTranslateCore.normalizeDisplayCode(detected), ok = true)
    }

    private fun postBingWebSingle(
        session: BingWebSession,
        text: String,
        fromLang: String,
        toLang: String,
        sessionId: Long,
        retryOnAuth: Boolean,
    ): Triple<String?, String?, String?> {
        return try {
            val url = buildString {
                append(BING_TRANSLATE_URL).append("?isVertical=1")
                if (session.ig.isNotBlank()) append("&IG=").append(OnlineTranslateCore.encodeParam(session.ig))
                append("&IID=").append(OnlineTranslateCore.encodeParam(session.iid))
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
                .header("Origin", "https://www.bing.com")
                .header("Referer", BING_TRANSLATOR_HOME)
                .header("Accept", "application/json, text/plain, */*")
            if (session.cookieHeader.isNotBlank()) {
                reqBuilder.header("Cookie", session.cookieHeader)
            }
            OnlineTranslateCallRegistry.executeCancellable(sessionId, OnlineTranslateCore.httpClient, reqBuilder.build()) { resp ->
                if ((resp.code == 401 || resp.code == 403 || resp.code == 429) && retryOnAuth) {
                    val refreshed = fetchBingWebSession(forceRefresh = true, sessionId = sessionId)
                    if (refreshed != null) {
                        return@executeCancellable postBingWebSingle(refreshed, text, fromLang, toLang, sessionId, retryOnAuth = false)
                    }
                }
                if (!resp.isSuccessful) {
                    if (resp.code == 403 || resp.code == 429 || resp.code >= 500) {
                        OnlineTranslateCore.tripCircuitBreaker(BING_WEB_CIRCUIT_KEY, 25_000L)
                    }
                    return@executeCancellable Triple(null, null, "Bing HTTP ${resp.code}")
                }
                val raw = resp.body?.string()?.trim().orEmpty()
                if (raw.startsWith("{")) {
                    val obj = JSONObject(raw)
                    if (obj.has("statusCode") && obj.optInt("statusCode", 200) != 200) {
                        if (retryOnAuth) {
                            val refreshed = fetchBingWebSession(forceRefresh = true, sessionId = sessionId)
                            if (refreshed != null) {
                                return@executeCancellable postBingWebSingle(refreshed, text, fromLang, toLang, sessionId, retryOnAuth = false)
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
            OnlineTranslateCore.tripCircuitBreaker(BING_WEB_CIRCUIT_KEY, 25_000L)
            Triple(null, null, e.message ?: "Bing network error")
        }
    }

    private fun unpackAnchorsLenient(translatedAll: String, texts: List<String>): List<String>? {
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
}

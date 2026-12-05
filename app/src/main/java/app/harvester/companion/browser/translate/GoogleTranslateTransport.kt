package app.harvester.companion.browser.translate

import app.harvester.companion.UHLog
import app.harvester.companion.browser.translate.OnlineTranslateClient.BatchResult
import kotlinx.coroutines.CancellationException
import okhttp3.FormBody
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

/**
 * Rebuilt Google Translate transport using paced HTML-tag batching (`<a i=N>`)
 * and unified multi-shape JSON decoding with zero speculative burst storms.
 */
internal object GoogleTranslateTransport {

    private data class EndpointSpec(
        val key: String,
        val baseUrl: String,
        val isSingleEndpoint: Boolean,
    )

    private val ENDPOINTS = listOf(
        EndpointSpec(
            key = "g_t_gtx",
            baseUrl = "https://translate.googleapis.com/translate_a/t?client=gtx&format=html",
            isSingleEndpoint = false,
        ),
        EndpointSpec(
            key = "g_single_gtx",
            baseUrl = "https://translate.googleapis.com/translate_a/single?client=gtx&dt=t",
            isSingleEndpoint = true,
        ),
        EndpointSpec(
            key = "g_c5_dict",
            baseUrl = "https://clients5.google.com/translate_a/t?client=dict-chrome-ex&format=html",
            isSingleEndpoint = false,
        ),
        EndpointSpec(
            key = "g_c5_single",
            baseUrl = "https://clients5.google.com/translate_a/single?client=gtx&dt=t",
            isSingleEndpoint = true,
        ),
    )

    suspend fun executeBatch(
        texts: List<String>,
        sl: String,
        tl: String,
        sessionId: Long = 0L,
    ): BatchResult {
        if (texts.isEmpty()) return BatchResult(emptyList(), null, ok = true)
        if (!OnlineTranslateCallRegistry.isSessionActive(sessionId)) {
            throw CancellationException("Translation cancelled")
        }

        val htmlPayload = if (texts.size == 1) texts[0].take(3800) else HtmlBatchCodec.pack(texts)
        val available = ENDPOINTS.filter { OnlineTranslatePacer.isAvailable(it.key) }
            .ifEmpty { ENDPOINTS.take(2) }

        var lastError: String? = null
        // Try at most 2 distinct endpoints per batch so failures remain fast and bounded.
        for (spec in available.take(2)) {
            if (!OnlineTranslateCallRegistry.isSessionActive(sessionId)) {
                throw CancellationException("Translation cancelled")
            }
            OnlineTranslatePacer.awaitSlot(spec.key, sessionId, minSpacingMs = 120L)
            val res = executeHtmlPost(spec, texts, htmlPayload, sl, tl, sessionId)
            if (res.ok && res.translations.size == texts.size) {
                OnlineTranslatePacer.recordSuccess(spec.key)
                return res
            }
            lastError = res.errorMessage ?: lastError
        }

        return BatchResult(texts, null, ok = false, errorMessage = lastError ?: "Google translate unavailable")
    }

    private fun executeHtmlPost(
        spec: EndpointSpec,
        originals: List<String>,
        payload: String,
        sl: String,
        tl: String,
        sessionId: Long,
    ): BatchResult {
        return try {
            val url = "${spec.baseUrl}&sl=${OnlineTranslateCore.encodeParam(sl)}&tl=${OnlineTranslateCore.encodeParam(tl)}"
            val form = FormBody.Builder()
                .add("q", payload)
                .build()
            val req = Request.Builder()
                .url(url)
                .post(form)
                .header("User-Agent", OnlineTranslateCore.MOBILE_UA)
                .header("Accept", "application/json, text/plain, */*")
                .build()

            OnlineTranslateCallRegistry.executeCancellable(sessionId, OnlineTranslateCore.httpClient, req) { resp ->
                if (resp.code == 429 || resp.code == 403 || resp.code >= 500) {
                    val retryAfter = OnlineTranslatePacer.parseRetryAfterSeconds(resp.header("Retry-After"))
                    OnlineTranslatePacer.recordFailure(spec.key, resp.code, retryAfter)
                    return@executeCancellable BatchResult(originals, null, ok = false, errorMessage = "Google HTTP ${resp.code}")
                }
                if (!resp.isSuccessful) {
                    return@executeCancellable BatchResult(originals, null, ok = false, errorMessage = "Google HTTP ${resp.code}")
                }

                val raw = resp.body?.string()?.trim().orEmpty()
                if (raw.isEmpty()) {
                    return@executeCancellable BatchResult(originals, null, ok = false, errorMessage = "Empty Google response")
                }

                val (translatedRaw, detectedLang) = extractTextAndDetectedLang(raw, spec.isSingleEndpoint)
                if (translatedRaw.isNullOrBlank()) {
                    return@executeCancellable BatchResult(originals, null, ok = false, errorMessage = "Unrecognized Google payload")
                }

                if (originals.size == 1) {
                    val clean = HtmlBatchCodec.unescapeHtml(translatedRaw).trim()
                    if (clean.isEmpty()) {
                        return@executeCancellable BatchResult(originals, null, ok = false, errorMessage = "Empty translation")
                    }
                    return@executeCancellable BatchResult(
                        translations = listOf(clean),
                        detectedSourceLang = OnlineTranslateCore.normalizeDisplayCode(detectedLang),
                        ok = true,
                    )
                }

                val unpacked = HtmlBatchCodec.unpack(translatedRaw, originals)
                if (unpacked.isComplete || unpacked.isAcceptable) {
                    BatchResult(
                        translations = unpacked.translations,
                        detectedSourceLang = OnlineTranslateCore.normalizeDisplayCode(detectedLang),
                        ok = true,
                    )
                } else {
                    BatchResult(
                        originals,
                        OnlineTranslateCore.normalizeDisplayCode(detectedLang),
                        ok = false,
                        errorMessage = "Incomplete HTML batch (${unpacked.matchedCount}/${unpacked.totalCount})",
                    )
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            UHLog.w("translate_online", "Google HTML batch error (${spec.key}): ${e.message}")
            OnlineTranslatePacer.recordFailure(spec.key, httpCode = 0)
            BatchResult(originals, null, ok = false, errorMessage = e.message ?: "Google network error")
        }
    }

    /**
     * Handles all known Google Translate JSON response shapes uniformly:
     * - `translate_a/single`: `[[["tr1","src1"],...], null, "detected"]`
     * - `translate_a/t` (`dict-chrome-ex` / `gtx`): `[["tr","detected"]]`, `["tr"]`, or `[[["tr","src"]]]`
     * - Object fallback: `{"sentences":[{"trans":"..."}], "src":"..."}`
     */
    private fun extractTextAndDetectedLang(raw: String, isSingleEndpoint: Boolean): Pair<String?, String?> {
        if (raw.startsWith("{")) {
            val obj = JSONObject(raw)
            val sentences = obj.optJSONArray("sentences")
            if (sentences != null) {
                val sb = StringBuilder()
                for (i in 0 until sentences.length()) {
                    sb.append(sentences.optJSONObject(i)?.optString("trans", "").orEmpty())
                }
                val detected = obj.optString("src", "").ifBlank { null }
                return sb.toString().ifBlank { null } to detected
            }
            return null to null
        }

        if (!raw.startsWith("[")) return null to null
        val root = JSONArray(raw)
        if (root.length() == 0) return null to null

        if (isSingleEndpoint) {
            val sentencesArr = root.optJSONArray(0) ?: return null to null
            val sb = StringBuilder()
            for (i in 0 until sentencesArr.length()) {
                val piece = sentencesArr.optJSONArray(i)?.optString(0, "").orEmpty()
                if (piece.isNotEmpty() && piece != "null") sb.append(piece)
            }
            val detected = root.optString(2, "").ifBlank { null }
            return sb.toString().ifBlank { null } to detected
        }

        val first = root.opt(0)
        return when (first) {
            is String -> {
                val sb = StringBuilder()
                for (i in 0 until root.length()) {
                    val part = root.optString(i, "")
                    if (part.isNotEmpty()) sb.append(part)
                }
                sb.toString().ifBlank { null } to null
            }
            is JSONArray -> {
                val nestedFirst = first.opt(0)
                if (nestedFirst is JSONArray) {
                    val sb = StringBuilder()
                    for (i in 0 until first.length()) {
                        val piece = first.optJSONArray(i)?.optString(0, "").orEmpty()
                        if (piece.isNotEmpty() && piece != "null") sb.append(piece)
                    }
                    val detected = root.optString(2, "").ifBlank { null }
                    sb.toString().ifBlank { null } to detected
                } else {
                    val text = first.optString(0, "").ifBlank { null }
                    val detected = first.optString(1, "").ifBlank { null }
                    text to detected
                }
            }
            else -> null to null
        }
    }
}

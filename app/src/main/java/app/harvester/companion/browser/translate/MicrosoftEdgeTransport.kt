package app.harvester.companion.browser.translate

import app.harvester.companion.UHLog
import app.harvester.companion.browser.translate.OnlineTranslateClient.BatchResult
import kotlinx.coroutines.CancellationException
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/**
 * Microsoft Edge Translator v3 transport supporting single-request HTML-tag batching (`textType=html`)
 * and automatic 401 JWT refresh.
 */
internal object MicrosoftEdgeTransport {

    private const val EDGE_TRANSLATE_URL =
        "https://api-edge.cognitive.microsofttranslator.com/translate?api-version=3.0"

    suspend fun executeBatch(
        texts: List<String>,
        sl: String,
        tl: String,
        sessionId: Long = 0L,
    ): BatchResult {
        if (texts.isEmpty()) return BatchResult(emptyList(), null, ok = true)
        if (!OnlineTranslatePacer.isAvailable(MicrosoftEdgeAuthProvider.EDGE_HOST_KEY)) {
            return BatchResult(texts, null, ok = false, errorMessage = "Microsoft cooldown")
        }
        OnlineTranslatePacer.awaitSlot(MicrosoftEdgeAuthProvider.EDGE_HOST_KEY, sessionId, minSpacingMs = 120L)
        return executeRequest(texts, sl, tl, retryOn401 = true, sessionId = sessionId)
    }

    private fun executeRequest(
        texts: List<String>,
        sl: String,
        tl: String,
        retryOn401: Boolean,
        sessionId: Long,
    ): BatchResult {
        val token = MicrosoftEdgeAuthProvider.getToken(forceRefresh = false, sessionId = sessionId)
            ?: return BatchResult(texts, null, ok = false, errorMessage = "Microsoft auth unavailable")

        return try {
            val msTo = OnlineTranslateCore.toMicrosoftLang(tl).ifBlank { "en" }
            val msFrom = OnlineTranslateCore.toMicrosoftLang(sl)
            val useHtmlPack = texts.size > 1
            val packedHtml = if (useHtmlPack) HtmlBatchCodec.pack(texts) else null
            val sendAsSingleHtml = useHtmlPack && packedHtml != null && packedHtml.length <= 4200

            val url = buildString {
                append(EDGE_TRANSLATE_URL)
                append("&to=").append(OnlineTranslateCore.encodeParam(msTo))
                if (msFrom.isNotBlank()) append("&from=").append(OnlineTranslateCore.encodeParam(msFrom))
                if (sendAsSingleHtml) append("&textType=html")
            }

            val arrPayload = JSONArray()
            if (sendAsSingleHtml) {
                arrPayload.put(JSONObject().put("Text", packedHtml))
            } else {
                for (t in texts) {
                    arrPayload.put(JSONObject().put("Text", t.take(4500)))
                }
            }

            val body = arrPayload.toString().toRequestBody(OnlineTranslateCore.JSON_MEDIA_TYPE)
            val req = Request.Builder()
                .url(url)
                .post(body)
                .header("Authorization", "Bearer $token")
                .header("Content-Type", "application/json; charset=utf-8")
                .header("User-Agent", OnlineTranslateCore.EDGE_DESKTOP_UA)
                .build()

            OnlineTranslateCallRegistry.executeCancellable(sessionId, OnlineTranslateCore.httpClient, req) { resp ->
                if (resp.code == 401 && retryOn401) {
                    MicrosoftEdgeAuthProvider.invalidateToken()
                    val fresh = MicrosoftEdgeAuthProvider.getToken(forceRefresh = true, sessionId = sessionId)
                    if (fresh != null) {
                        return@executeCancellable executeRequest(texts, sl, tl, retryOn401 = false, sessionId = sessionId)
                    }
                }
                if (resp.code == 429 || resp.code == 403 || resp.code >= 500) {
                    val retryAfter = OnlineTranslatePacer.parseRetryAfterSeconds(resp.header("Retry-After"))
                    OnlineTranslatePacer.recordFailure(MicrosoftEdgeAuthProvider.EDGE_HOST_KEY, resp.code, retryAfter)
                    return@executeCancellable BatchResult(texts, null, ok = false, errorMessage = "Microsoft HTTP ${resp.code}")
                }
                if (!resp.isSuccessful) {
                    return@executeCancellable BatchResult(texts, null, ok = false, errorMessage = "Microsoft HTTP ${resp.code}")
                }

                val raw = resp.body?.string()?.trim().orEmpty()
                if (raw.isEmpty() || raw[0] != '[') {
                    return@executeCancellable BatchResult(texts, null, ok = false, errorMessage = "Malformed Microsoft payload")
                }

                val arr = JSONArray(raw)
                if (sendAsSingleHtml) {
                    val firstObj = arr.optJSONObject(0)
                    val detected = firstObj?.optJSONObject("detectedLanguage")?.optString("language", "")?.ifBlank { null }
                    val translatedHtml = firstObj?.optJSONArray("translations")?.optJSONObject(0)?.optString("text", "").orEmpty()
                    if (translatedHtml.isBlank()) {
                        return@executeCancellable BatchResult(texts, null, ok = false, errorMessage = "Empty Microsoft response")
                    }
                    val unpacked = HtmlBatchCodec.unpack(translatedHtml, texts)
                    if (unpacked.isComplete || unpacked.isAcceptable) {
                        OnlineTranslatePacer.recordSuccess(MicrosoftEdgeAuthProvider.EDGE_HOST_KEY)
                        return@executeCancellable BatchResult(
                            translations = unpacked.translations,
                            detectedSourceLang = OnlineTranslateCore.normalizeDisplayCode(detected),
                            ok = true,
                        )
                    }
                    return@executeCancellable BatchResult(
                        texts,
                        OnlineTranslateCore.normalizeDisplayCode(detected),
                        ok = false,
                        errorMessage = "Incomplete Microsoft HTML batch (${unpacked.matchedCount}/${unpacked.totalCount})",
                    )
                }

                if (arr.length() != texts.size) {
                    return@executeCancellable BatchResult(texts, null, ok = false, errorMessage = "Microsoft batch length mismatch")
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
                OnlineTranslatePacer.recordSuccess(MicrosoftEdgeAuthProvider.EDGE_HOST_KEY)
                BatchResult(out, OnlineTranslateCore.normalizeDisplayCode(detected), ok = true)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            UHLog.w("translate_online", "Microsoft Edge batch error: ${e.message}")
            OnlineTranslatePacer.recordFailure(MicrosoftEdgeAuthProvider.EDGE_HOST_KEY, httpCode = 0)
            BatchResult(texts, null, ok = false, errorMessage = e.message ?: "Microsoft network error")
        }
    }
}

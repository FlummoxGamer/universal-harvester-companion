package app.harvester.companion.browser.translate

import app.harvester.companion.UHLog
import app.harvester.companion.browser.translate.OnlineTranslateClient.BatchResult
import kotlinx.coroutines.CancellationException
import okhttp3.FormBody
import okhttp3.Request
import org.json.JSONArray

/**
 * Live-verified Google Translate transport using repeated `q=` form parameters on `translate_a/t`
 * endpoints (`clients5` primary + `translate.googleapis.com` backup) for exact 1-to-1 JSON array
 * responses with zero HTML-tag mangling and zero CAPTCHA-prone `translate_a/single` calls.
 */
internal object GoogleTranslateTransport {

    private data class EndpointSpec(
        val key: String,
        val baseUrl: String,
    )

    private val ENDPOINTS = listOf(
        EndpointSpec(
            key = "g_c5_dict",
            baseUrl = "https://clients5.google.com/translate_a/t?client=dict-chrome-ex",
        ),
        EndpointSpec(
            key = "g_t_gtx",
            baseUrl = "https://translate.googleapis.com/translate_a/t?client=gtx",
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

        val available = ENDPOINTS.filter { OnlineTranslatePacer.isAvailable(it.key) }
            .ifEmpty { ENDPOINTS }

        var lastError: String? = null
        for (spec in available) {
            if (!OnlineTranslateCallRegistry.isSessionActive(sessionId)) {
                throw CancellationException("Translation cancelled")
            }
            OnlineTranslatePacer.awaitSlot(spec.key, sessionId, minSpacingMs = 90L)
            val res = executeMultiQueryPost(spec, texts, sl, tl, sessionId)
            if (res.ok && res.translations.size == texts.size) {
                OnlineTranslatePacer.recordSuccess(spec.key)
                return res
            }
            lastError = res.errorMessage ?: lastError
        }

        return BatchResult(texts, null, ok = false, errorMessage = lastError ?: "Google translate unavailable")
    }

    private fun executeMultiQueryPost(
        spec: EndpointSpec,
        originals: List<String>,
        sl: String,
        tl: String,
        sessionId: Long,
    ): BatchResult {
        return try {
            val url = "${spec.baseUrl}&sl=${OnlineTranslateCore.encodeParam(sl)}&tl=${OnlineTranslateCore.encodeParam(tl)}"
            val formBuilder = FormBody.Builder()
            for (segment in originals) {
                formBuilder.add("q", segment.take(3000))
            }
            val req = Request.Builder()
                .url(url)
                .post(formBuilder.build())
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
                if (raw.isEmpty() || !raw.startsWith("[")) {
                    return@executeCancellable BatchResult(originals, null, ok = false, errorMessage = "Unrecognized Google payload")
                }

                parseMultiQueryArray(raw, originals)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            UHLog.w("translate_online", "Google multi-q error (${spec.key}): ${e.message}")
            OnlineTranslatePacer.recordFailure(spec.key, httpCode = 0)
            BatchResult(originals, null, ok = false, errorMessage = e.message ?: "Google network error")
        }
    }

    /**
     * Decodes exact 1-to-1 `translate_a/t` responses:
     * - `sl=auto`: `[["tr1","lang1"], ["tr2","lang2"], ...]`
     * - explicit `sl`: `["tr1", "tr2", ...]`
     * - single-item compact variant: `["tr1", "lang1"]`
     */
    private fun parseMultiQueryArray(raw: String, originals: List<String>): BatchResult {
        val root = JSONArray(raw)
        if (root.length() == 0) {
            return BatchResult(originals, null, ok = false, errorMessage = "Empty Google response")
        }

        if (originals.size == 1 && root.length() == 2 && root.opt(0) is String && root.opt(1) is String) {
            val translated = root.optString(0, "").trim()
            val detected = root.optString(1, "").ifBlank { null }
            return if (translated.isNotEmpty()) {
                BatchResult(
                    translations = listOf(translated),
                    detectedSourceLang = OnlineTranslateCore.normalizeDisplayCode(detected),
                    ok = true,
                )
            } else {
                BatchResult(originals, null, ok = false, errorMessage = "Empty translation")
            }
        }

        if (root.length() != originals.size) {
            return BatchResult(
                originals,
                null,
                ok = false,
                errorMessage = "Google batch count mismatch (${root.length()}/${originals.size})",
            )
        }

        val results = ArrayList<String>(originals.size)
        var detectedLang: String? = null
        for (i in originals.indices) {
            when (val item = root.opt(i)) {
                is JSONArray -> {
                    val tr = item.optString(0, "").trim()
                    if (detectedLang == null) {
                        detectedLang = item.optString(1, "").ifBlank { null }
                    }
                    results.add(tr.ifEmpty { originals[i] })
                }
                is String -> {
                    results.add(item.trim().ifEmpty { originals[i] })
                }
                else -> {
                    results.add(originals[i])
                }
            }
        }

        return BatchResult(
            translations = results,
            detectedSourceLang = OnlineTranslateCore.normalizeDisplayCode(detectedLang),
            ok = true,
        )
    }
}

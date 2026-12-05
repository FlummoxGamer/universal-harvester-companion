package app.harvester.companion.browser.translate

import app.harvester.companion.UHLog
import app.harvester.companion.browser.translate.OnlineTranslateClient.BatchResult
import kotlinx.coroutines.CancellationException
import okhttp3.FormBody
import okhttp3.Request
import org.json.JSONArray

/**
 * Google Translate transport using:
 * 1) `clients5.google.com/translate_a/t?client=dict-chrome-ex` multi-`q` POST
 * 2) `translate.googleapis.com/translate_a/t?client=gtx` multi-`q` POST
 * 3) `translate.googleapis.com/translate_a/single?client=gtx&dt=t` delimited single POST
 */
internal object GoogleTranslateTransport {

    private const val DELIMITER = "\n|||\n"
    private val SPLIT_RE = Regex("""\s*\|\|\|\s*""")

    private enum class EndpointMode {
        MULTI_Q,
        SINGLE_POST,
    }

    private data class EndpointSpec(
        val key: String,
        val baseUrl: String,
        val mode: EndpointMode,
    )

    private val ENDPOINTS = listOf(
        EndpointSpec(
            key = "g_c5_dict",
            baseUrl = "https://clients5.google.com/translate_a/t?client=dict-chrome-ex",
            mode = EndpointMode.MULTI_Q,
        ),
        EndpointSpec(
            key = "g_t_gtx",
            baseUrl = "https://translate.googleapis.com/translate_a/t?client=gtx",
            mode = EndpointMode.MULTI_Q,
        ),
        EndpointSpec(
            key = "g_single_post",
            baseUrl = "https://translate.googleapis.com/translate_a/single?client=gtx&dt=t",
            mode = EndpointMode.SINGLE_POST,
        ),
    )

    suspend fun executeBatch(
        texts: List<String>,
        sl: String,
        tl: String,
        sessionId: Long = 0L,
        skipIfAllInCooldown: Boolean = false,
    ): BatchResult {
        if (texts.isEmpty()) return BatchResult(emptyList(), null, ok = true)
        if (!OnlineTranslateCallRegistry.isSessionActive(sessionId)) {
            throw CancellationException("Translation cancelled")
        }

        val ready = ENDPOINTS.filter { OnlineTranslatePacer.isAvailable(it.key) }
        if (ready.isEmpty() && skipIfAllInCooldown) {
            val msg = "Google cooled down (429)"
            OnlineTranslateCallRegistry.recordDiagnostic(sessionId, msg)
            return BatchResult(texts, null, ok = false, errorMessage = msg)
        }
        val candidates = ready.ifEmpty { listOf(ENDPOINTS.first(), ENDPOINTS.last()) }

        var lastError: String? = null
        for (spec in candidates) {
            if (!OnlineTranslateCallRegistry.isSessionActive(sessionId)) {
                throw CancellationException("Translation cancelled")
            }
            OnlineTranslatePacer.awaitSlot(spec.key, sessionId, minSpacingMs = 140L)
            val res = when (spec.mode) {
                EndpointMode.MULTI_Q -> executeMultiQueryPost(spec, texts, sl, tl, sessionId)
                EndpointMode.SINGLE_POST -> executeSingleDelimitedPost(spec, texts, sl, tl, sessionId)
            }
            if (res.ok && res.translations.size == texts.size) {
                OnlineTranslatePacer.recordSuccess(spec.key)
                return res
            }
            lastError = res.errorMessage ?: lastError
        }

        val finalErr = lastError ?: "Google unavailable"
        OnlineTranslateCallRegistry.recordDiagnostic(sessionId, finalErr)
        return BatchResult(texts, null, ok = false, errorMessage = finalErr)
    }

    private suspend fun executeMultiQueryPost(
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
                .header("User-Agent", OnlineTranslateCore.CHROME_DESKTOP_UA)
                .header("Accept", "application/json, text/plain, */*")
                .build()

            OnlineTranslateCallRegistry.executeCancellable(sessionId, OnlineTranslateCore.httpClient, req) { resp ->
                if (resp.code == 429 || resp.code == 403 || resp.code >= 500) {
                    val retryAfter = OnlineTranslatePacer.parseRetryAfterSeconds(resp.header("Retry-After"))
                    OnlineTranslatePacer.recordFailure(spec.key, resp.code, retryAfter)
                    val msg = "Google HTTP ${resp.code}"
                    OnlineTranslateCallRegistry.recordDiagnostic(sessionId, msg)
                    return@executeCancellable BatchResult(originals, null, ok = false, errorMessage = msg)
                }
                if (!resp.isSuccessful) {
                    val msg = "Google HTTP ${resp.code}"
                    OnlineTranslateCallRegistry.recordDiagnostic(sessionId, msg)
                    return@executeCancellable BatchResult(originals, null, ok = false, errorMessage = msg)
                }

                val raw = resp.body?.string()?.trim().orEmpty()
                if (raw.isEmpty() || !raw.startsWith("[")) {
                    val msg = "Invalid Google payload"
                    OnlineTranslateCallRegistry.recordDiagnostic(sessionId, msg)
                    return@executeCancellable BatchResult(originals, null, ok = false, errorMessage = msg)
                }

                parseMultiQueryArray(raw, originals)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            val shortErr = "Google ${e.javaClass.simpleName}: ${e.message?.take(32) ?: "error"}"
            UHLog.w("translate_online", "Google multi-q error (${spec.key}): ${e.message}")
            OnlineTranslatePacer.recordFailure(spec.key, httpCode = 0)
            OnlineTranslateCallRegistry.recordDiagnostic(sessionId, shortErr)
            BatchResult(originals, null, ok = false, errorMessage = shortErr)
        }
    }

    private suspend fun executeSingleDelimitedPost(
        spec: EndpointSpec,
        originals: List<String>,
        sl: String,
        tl: String,
        sessionId: Long,
    ): BatchResult {
        return try {
            val url = "${spec.baseUrl}&sl=${OnlineTranslateCore.encodeParam(sl)}&tl=${OnlineTranslateCore.encodeParam(tl)}"
            val safeInputs = originals.map { it.replace("\r", "").replace("|||", "｜").take(3000) }
            val payload = if (safeInputs.size == 1) safeInputs[0] else safeInputs.joinToString(DELIMITER)

            val form = FormBody.Builder()
                .add("q", payload)
                .build()
            val req = Request.Builder()
                .url(url)
                .post(form)
                .header("User-Agent", OnlineTranslateCore.CHROME_DESKTOP_UA)
                .header("Accept", "application/json, text/plain, */*")
                .build()

            OnlineTranslateCallRegistry.executeCancellable(sessionId, OnlineTranslateCore.httpClient, req) { resp ->
                if (resp.code == 429 || resp.code == 403 || resp.code >= 500) {
                    val retryAfter = OnlineTranslatePacer.parseRetryAfterSeconds(resp.header("Retry-After"))
                    OnlineTranslatePacer.recordFailure(spec.key, resp.code, retryAfter)
                    val msg = "Google HTTP ${resp.code}"
                    OnlineTranslateCallRegistry.recordDiagnostic(sessionId, msg)
                    return@executeCancellable BatchResult(originals, null, ok = false, errorMessage = msg)
                }
                if (!resp.isSuccessful) {
                    val msg = "Google HTTP ${resp.code}"
                    OnlineTranslateCallRegistry.recordDiagnostic(sessionId, msg)
                    return@executeCancellable BatchResult(originals, null, ok = false, errorMessage = msg)
                }

                val raw = resp.body?.string()?.trim().orEmpty()
                if (raw.isEmpty() || !raw.startsWith("[")) {
                    val msg = "Invalid Google single payload"
                    OnlineTranslateCallRegistry.recordDiagnostic(sessionId, msg)
                    return@executeCancellable BatchResult(originals, null, ok = false, errorMessage = msg)
                }

                parseSingleDelimitedArray(raw, originals)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            val shortErr = "Google ${e.javaClass.simpleName}: ${e.message?.take(32) ?: "error"}"
            UHLog.w("translate_online", "Google single-post error (${spec.key}): ${e.message}")
            OnlineTranslatePacer.recordFailure(spec.key, httpCode = 0)
            OnlineTranslateCallRegistry.recordDiagnostic(sessionId, shortErr)
            BatchResult(originals, null, ok = false, errorMessage = shortErr)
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
                errorMessage = "Google batch mismatch (${root.length()}/${originals.size})",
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

    /** Decodes `translate_a/single?dt=t` nested array (`root[0][i][0]`, `root[2]` detected lang). */
    private fun parseSingleDelimitedArray(raw: String, originals: List<String>): BatchResult {
        val root = JSONArray(raw)
        val sentences = root.optJSONArray(0)
            ?: return BatchResult(originals, null, ok = false, errorMessage = "Empty Google single response")

        val merged = buildString {
            for (i in 0 until sentences.length()) {
                val seg = sentences.optJSONArray(i) ?: continue
                val piece = seg.optString(0, "")
                if (piece.isNotEmpty()) append(piece)
            }
        }
        if (merged.isBlank()) {
            return BatchResult(originals, null, ok = false, errorMessage = "Empty Google single output")
        }

        val detected = root.optString(2, "").ifBlank { null }
            ?.let { OnlineTranslateCore.normalizeDisplayCode(it) }

        if (originals.size == 1) {
            return BatchResult(
                translations = listOf(merged.trim()),
                detectedSourceLang = detected,
                ok = true,
            )
        }

        val parts = merged.split(SPLIT_RE)
        if (parts.size != originals.size) {
            return BatchResult(
                originals,
                null,
                ok = false,
                errorMessage = "Google delimiter mismatch (${parts.size}/${originals.size})",
            )
        }

        return BatchResult(
            translations = List(originals.size) { idx -> parts[idx].trim().ifEmpty { originals[idx] } },
            detectedSourceLang = detected,
            ok = true,
        )
    }
}

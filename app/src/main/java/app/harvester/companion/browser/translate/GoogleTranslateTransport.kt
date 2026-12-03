package app.harvester.companion.browser.translate

import app.harvester.companion.UHLog
import app.harvester.companion.browser.translate.OnlineTranslateClient.BatchResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.FormBody
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

/**
 * Google Translate multi-host transport (`translate_a/t` multi-q, `translate_a/single` clients,
 * and mobile HTML fallback) with session cancellation and recursive half-splitting on transient failures.
 */
internal object GoogleTranslateTransport {

    private val MULTI_Q_BATCH_ENDPOINTS = listOf(
        "https://translate.googleapis.com/translate_a/t?client=dict-chrome-ex",
        "https://clients5.google.com/translate_a/t?client=dict-chrome-ex",
        "https://translate.googleapis.com/translate_a/t?client=gtx"
    )

    private val SINGLE_POST_ENDPOINTS = listOf(
        "https://translate.googleapis.com/translate_a/single?client=gtx&dt=t",
        "https://clients5.google.com/translate_a/single?client=gtx&dt=t",
        "https://translate.google.com/translate_a/single?client=webapp&dt=t",
        "https://translate.googleapis.com/translate_a/single?client=at&dt=t"
    )

    data class PartialAnchorResult(
        val translations: List<String>,
        val missingIndices: List<Int>,
        val detectedLang: String?,
        val fullOk: Boolean,
        val error: String?,
    )

    suspend fun executeMultiQBatchHedged(
        texts: List<String>,
        sl: String,
        tl: String,
        sessionId: Long = 0L,
    ): BatchResult = coroutineScope {
        if (!OnlineTranslateCallRegistry.isSessionActive(sessionId)) {
            throw CancellationException("Translation cancelled")
        }
        val available = MULTI_Q_BATCH_ENDPOINTS.filter { OnlineTranslateCore.isEndpointAvailable(it) }
            .ifEmpty { MULTI_Q_BATCH_ENDPOINTS }
        val primaryHost = available[0]
        val secondaryHost = available.getOrNull(1)

        if (secondaryHost == null) {
            return@coroutineScope executeMultiQBatchRequest(primaryHost, texts, sl, tl, sessionId)
        }

        val resultChannel = Channel<BatchResult>(2)
        val wakeBackup = CompletableDeferred<Unit>()

        val primaryJob = launch(Dispatchers.IO) {
            val res = executeMultiQBatchRequest(primaryHost, texts, sl, tl, sessionId)
            if (!res.ok) wakeBackup.complete(Unit)
            resultChannel.trySend(res)
        }
        val backupJob = launch(Dispatchers.IO) {
            withTimeoutOrNull(OnlineTranslateCore.HEDGED_STAGGER_MS) { wakeBackup.await() }
            resultChannel.trySend(executeMultiQBatchRequest(secondaryHost, texts, sl, tl, sessionId))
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
        } catch (ce: CancellationException) {
            primaryJob.cancel()
            backupJob.cancel()
            throw ce
        }
        BatchResult(texts, null, ok = false, errorMessage = lastErr ?: "Multi-Q batch failed")
    }

    private fun executeMultiQBatchRequest(
        endpointBase: String,
        texts: List<String>,
        sl: String,
        tl: String,
        sessionId: Long,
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

            OnlineTranslateCallRegistry.executeCancellable(sessionId, OnlineTranslateCore.httpClient, req) { resp ->
                if (resp.code == 429 || resp.code == 403 || resp.code >= 500) {
                    OnlineTranslateCore.tripCircuitBreaker(endpointBase)
                    return@executeCancellable BatchResult(texts, null, ok = false, errorMessage = "HTTP ${resp.code}")
                }
                if (!resp.isSuccessful) {
                    return@executeCancellable BatchResult(texts, null, ok = false, errorMessage = "HTTP ${resp.code}")
                }
                val raw = resp.body?.string()?.trim().orEmpty()
                if (raw.isEmpty()) {
                    return@executeCancellable BatchResult(texts, null, ok = false, errorMessage = "Empty response")
                }

                val out = MutableList(texts.size) { texts[it] }
                var detected: String? = null

                if (raw.startsWith("[")) {
                    val arr = JSONArray(raw)
                    if (arr.length() != texts.size) {
                        return@executeCancellable BatchResult(texts, null, ok = false, errorMessage = "Multi-Q length mismatch")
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
                    return@executeCancellable BatchResult(out, OnlineTranslateCore.normalizeDisplayCode(detected), ok = true)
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
                            return@executeCancellable BatchResult(out, OnlineTranslateCore.normalizeDisplayCode(detected), ok = true)
                        }
                    }
                }
                BatchResult(texts, null, ok = false, errorMessage = "Unsupported Multi-Q payload")
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            OnlineTranslateCore.tripCircuitBreaker(endpointBase)
            BatchResult(texts, null, ok = false, errorMessage = e.message ?: "Multi-Q network error")
        }
    }

    suspend fun raceSingleTextHedged(
        text: String,
        sl: String,
        tl: String,
        bypassCooldown: Boolean = false,
        sessionId: Long = 0L,
    ): Triple<String?, String?, String?> {
        if (!OnlineTranslateCallRegistry.isSessionActive(sessionId)) {
            throw CancellationException("Translation cancelled")
        }
        val available = if (bypassCooldown) {
            SINGLE_POST_ENDPOINTS
        } else {
            SINGLE_POST_ENDPOINTS.filter { OnlineTranslateCore.isEndpointAvailable(it) }.ifEmpty { SINGLE_POST_ENDPOINTS }
        }

        val topOne = available[0]
        val topTwo = available.getOrNull(1)
        val hedgedRes = if (topTwo != null) {
            OnlineTranslateCore.hedgedPair(
                primary = { executeSinglePostRequest(topOne, text, sl, tl, sessionId) },
                secondary = { executeSinglePostRequest(topTwo, text, sl, tl, sessionId) }
            )
        } else {
            executeSinglePostRequest(topOne, text, sl, tl, sessionId)
        }
        if (hedgedRes.first != null) return hedgedRes

        var lastErr: String? = hedgedRes.third
        for (endpoint in available.drop(2)) {
            if (!OnlineTranslateCallRegistry.isSessionActive(sessionId)) {
                throw CancellationException("Translation cancelled")
            }
            val res = executeSinglePostRequest(endpoint, text, sl, tl, sessionId)
            if (res.first != null) return res
            if (res.third != null) lastErr = res.third
        }

        val mobileRes = executeMobileHtmlRequest(text, sl, tl, sessionId)
        if (mobileRes.first != null) return mobileRes

        return Triple(null, null, mobileRes.third ?: lastErr ?: "Google translate unavailable")
    }

    suspend fun postAnchoredBatchPartial(
        texts: List<String>,
        sl: String,
        tl: String,
        sessionId: Long = 0L,
    ): PartialAnchorResult {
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

        val (translatedAll, detected, err) = raceSingleTextHedged(payload, sl, tl, sessionId = sessionId)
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

    private fun executeSinglePostRequest(
        endpointBase: String,
        text: String,
        sl: String,
        tl: String,
        sessionId: Long,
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

            OnlineTranslateCallRegistry.executeCancellable(sessionId, OnlineTranslateCore.httpClient, req) { resp ->
                if (resp.code == 429 || resp.code == 403 || resp.code >= 500) {
                    OnlineTranslateCore.tripCircuitBreaker(endpointBase)
                    return@executeCancellable Triple(null, null, "HTTP ${resp.code}")
                }
                if (!resp.isSuccessful) return@executeCancellable Triple(null, null, "HTTP ${resp.code}")
                val raw = resp.body?.string().orEmpty()
                if (raw.isBlank()) return@executeCancellable Triple(null, null, "Empty response")

                val root = JSONArray(raw)
                val sentencesArr = root.optJSONArray(0)
                    ?: return@executeCancellable Triple(null, null, "Malformed payload")
                val sb = StringBuilder(text.length + 32)
                for (i in 0 until sentencesArr.length()) {
                    val piece = sentencesArr.optJSONArray(i)?.optString(0, "").orEmpty()
                    if (piece.isNotEmpty() && piece != "null") sb.append(piece)
                }
                val detected = root.optString(2, "").ifBlank { null }
                Triple(sb.toString(), detected, null)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            UHLog.w("translate_online", "POST translate error ($endpointBase): ${e.message}")
            OnlineTranslateCore.tripCircuitBreaker(endpointBase)
            Triple(null, null, e.message ?: "Network error")
        }
    }

    private fun executeMobileHtmlRequest(
        text: String,
        sl: String,
        tl: String,
        sessionId: Long,
    ): Triple<String?, String?, String?> {
        val url = "https://translate.google.com/m?sl=${OnlineTranslateCore.encodeParam(sl)}&tl=${OnlineTranslateCore.encodeParam(tl)}&q=${OnlineTranslateCore.encodeParam(text.take(1200))}"
        if (!OnlineTranslateCore.isEndpointAvailable("google_mobile_m")) return Triple(null, null, "Cooldown")
        return try {
            val req = Request.Builder()
                .url(url)
                .get()
                .header("User-Agent", OnlineTranslateCore.MOBILE_UA)
                .header("Accept", "text/html,application/xhtml+xml")
                .build()
            OnlineTranslateCallRegistry.executeCancellable(sessionId, OnlineTranslateCore.httpClient, req) { resp ->
                if (!resp.isSuccessful) {
                    if (resp.code == 429 || resp.code == 403 || resp.code >= 500) {
                        OnlineTranslateCore.tripCircuitBreaker("google_mobile_m")
                    }
                    return@executeCancellable Triple(null, null, "HTTP ${resp.code}")
                }
                val html = resp.body?.string().orEmpty()
                val match = OnlineTranslateCore.MOBILE_RESULT_REGEX.find(html)
                    ?: return@executeCancellable Triple(null, null, "No result box")
                val stripped = match.groupValues[1].replace(Regex("<[^>]+>"), "")
                val unescaped = OnlineTranslateCore.unescapeBasicHtml(stripped).trim()
                if (unescaped.isEmpty()) Triple(null, null, "Empty result") else Triple(unescaped, null, null)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            OnlineTranslateCore.tripCircuitBreaker("google_mobile_m")
            Triple(null, null, e.message ?: "Mobile HTML error")
        }
    }
}

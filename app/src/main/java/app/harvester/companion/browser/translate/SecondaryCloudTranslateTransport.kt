package app.harvester.companion.browser.translate

import app.harvester.companion.UHLog
import app.harvester.companion.browser.translate.OnlineTranslateClient.BatchResult
import kotlinx.coroutines.CancellationException
import okhttp3.FormBody
import okhttp3.Request
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference

/**
 * Secondary mobile JSON cloud translation transport with delimiter-guarded batching
 * and rate-limit cooldown tracking.
 */
internal object SecondaryCloudTranslateTransport {

    private const val HOST_KEY = "cloud_b_mobile"
    private const val DELIMITER = "\n|||\n"
    private val SPLIT_RE = Regex("""\s*\|\|\|\s*""")

    private val sessionUuidRef = AtomicReference(newUuid())

    private fun newUuid(): String = UUID.randomUUID().toString().replace("-", "")

    private fun currentUuid(): String = sessionUuidRef.get()

    private fun rotateUuid() {
        sessionUuidRef.set(newUuid())
    }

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
        if (!OnlineTranslatePacer.isAvailable(HOST_KEY)) {
            val msg = "Engine B cooled down"
            OnlineTranslateCallRegistry.recordDiagnostic(sessionId, msg)
            return BatchResult(texts, null, ok = false, errorMessage = msg)
        }

        OnlineTranslatePacer.awaitSlot(HOST_KEY, sessionId, minSpacingMs = 150L)

        val fromCode = OnlineTranslateCore.toCompactLang(sl)
        val toCode = OnlineTranslateCore.toCompactLang(tl).ifBlank { "en" }
        val langPair = if (fromCode.isBlank() || fromCode == toCode) toCode else "$fromCode-$toCode"

        val safeInputs = texts.map { seg ->
            seg.replace("\r", "").replace("|||", "｜").take(3000)
        }
        val joinedPayload = safeInputs.joinToString(DELIMITER)

        return try {
            val url = "https://translate.yandex.net/api/v1/tr.json/translate?id=${currentUuid()}-0-0&srv=android"
            val body = FormBody.Builder()
                .add("lang", langPair)
                .add("text", joinedPayload)
                .build()

            val req = Request.Builder()
                .url(url)
                .post(body)
                .header("User-Agent", OnlineTranslateCore.CHROME_DESKTOP_UA)
                .header("Accept", "application/json, text/plain, */*")
                .build()

            OnlineTranslateCallRegistry.executeCancellable(sessionId, OnlineTranslateCore.httpClient, req) { resp ->
                if (resp.code == 429 || resp.code == 403 || resp.code >= 500) {
                    val retryAfter = OnlineTranslatePacer.parseRetryAfterSeconds(resp.header("Retry-After"))
                    OnlineTranslatePacer.recordFailure(HOST_KEY, resp.code, retryAfter)
                    rotateUuid()
                    val msg = "Engine B HTTP ${resp.code}"
                    OnlineTranslateCallRegistry.recordDiagnostic(sessionId, msg)
                    return@executeCancellable BatchResult(texts, null, ok = false, errorMessage = msg)
                }
                if (!resp.isSuccessful) {
                    val msg = "Engine B HTTP ${resp.code}"
                    OnlineTranslateCallRegistry.recordDiagnostic(sessionId, msg)
                    return@executeCancellable BatchResult(texts, null, ok = false, errorMessage = msg)
                }

                val raw = resp.body?.string()?.trim().orEmpty()
                if (raw.isEmpty() || !raw.startsWith("{")) {
                    val msg = "Invalid Engine B payload"
                    OnlineTranslateCallRegistry.recordDiagnostic(sessionId, msg)
                    return@executeCancellable BatchResult(texts, null, ok = false, errorMessage = msg)
                }

                val root = JSONObject(raw)
                val apiCode = root.optInt("code", 200)
                if (apiCode != 200) {
                    if (apiCode == 403 || apiCode == 429 || apiCode >= 500) {
                        OnlineTranslatePacer.recordFailure(HOST_KEY, apiCode)
                        rotateUuid()
                    }
                    val apiMsg = root.optString("message", "").trim().take(32)
                    val msg = if (apiMsg.isNotEmpty()) "Engine B $apiCode: $apiMsg" else "Engine B code $apiCode"
                    OnlineTranslateCallRegistry.recordDiagnostic(sessionId, msg)
                    return@executeCancellable BatchResult(texts, null, ok = false, errorMessage = msg)
                }

                val textArr = root.optJSONArray("text")
                if (textArr == null || textArr.length() == 0) {
                    val msg = "Empty Engine B response"
                    OnlineTranslateCallRegistry.recordDiagnostic(sessionId, msg)
                    return@executeCancellable BatchResult(texts, null, ok = false, errorMessage = msg)
                }

                val returnedPair = root.optString("lang", "").trim()
                val detected = returnedPair.substringBefore("-", "").ifBlank { null }
                    ?.let { OnlineTranslateCore.normalizeDisplayCode(it) }

                val translatedList: List<String> = when {
                    textArr.length() == texts.size -> {
                        List(texts.size) { idx ->
                            textArr.optString(idx, "").trim().ifEmpty { texts[idx] }
                        }
                    }
                    texts.size == 1 -> {
                        val single = (0 until textArr.length()).joinToString(" ") { textArr.optString(it, "") }.trim()
                        if (single.isEmpty()) {
                            val msg = "Empty Engine B text"
                            OnlineTranslateCallRegistry.recordDiagnostic(sessionId, msg)
                            return@executeCancellable BatchResult(texts, null, ok = false, errorMessage = msg)
                        }
                        listOf(single)
                    }
                    else -> {
                        val merged = textArr.optString(0, "")
                        val parts = merged.split(SPLIT_RE)
                        if (parts.size != texts.size) {
                            val msg = "Engine B split mismatch (${parts.size}/${texts.size})"
                            OnlineTranslateCallRegistry.recordDiagnostic(sessionId, msg)
                            return@executeCancellable BatchResult(texts, null, ok = false, errorMessage = msg)
                        }
                        List(texts.size) { idx ->
                            parts[idx].trim().ifEmpty { texts[idx] }
                        }
                    }
                }

                OnlineTranslatePacer.recordSuccess(HOST_KEY)
                BatchResult(
                    translations = translatedList,
                    detectedSourceLang = detected,
                    ok = true,
                )
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            val shortErr = "Engine B ${(e.javaClass.simpleName)}: ${e.message?.take(36) ?: "error"}"
            UHLog.w("translate_online", "Engine B transport error: ${e.message}")
            OnlineTranslatePacer.recordFailure(HOST_KEY, httpCode = 0)
            OnlineTranslateCallRegistry.recordDiagnostic(sessionId, shortErr)
            BatchResult(texts, null, ok = false, errorMessage = shortErr)
        }
    }
}

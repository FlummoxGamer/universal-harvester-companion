package app.harvester.companion.browser.translate

import app.harvester.companion.browser.translate.OnlineTranslateClient.BatchResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.Request
import org.json.JSONObject
import java.util.Locale

/**
 * Open-source maintained mirror & community proxy transport (Mozhi, Lingva, SimplyTranslate, and MyMemory).
 */
internal object OpenMirrorTranslateTransport {

    private const val MYMEMORY_CIRCUIT_KEY = "mymemory_api"

    private val MOZHI_INSTANCES = listOf(
        "https://mozhi.aryak.me",
        "https://translate.bus-hit.me",
        "https://mozhi.bloat.cat"
    )

    private val LINGVA_INSTANCES = listOf(
        "https://translate.projectsegfau.lt",
        "https://lingva.garudalinux.org",
        "https://translate.dr460nf1r3.org",
        "https://lingva.lunar.icu"
    )

    suspend fun executeOpenMirrorBatch(
        texts: List<String>,
        sl: String,
        tl: String,
        sessionId: Long = 0L,
    ): BatchResult {
        if (texts.isEmpty()) return BatchResult(emptyList(), null, ok = true)
        if (!OnlineTranslateCallRegistry.isSessionActive(sessionId)) {
            throw CancellationException("Translation cancelled")
        }
        if (texts.size == 1) {
            val single = executeOpenMirrorRequest(texts[0], sl, tl, sessionId)
            return if (single.first != null) {
                BatchResult(listOf(single.first!!), OnlineTranslateCore.normalizeDisplayCode(single.second), ok = true)
            } else {
                BatchResult(texts, null, ok = false, errorMessage = single.third)
            }
        }
        val packed = packWithAnchors(texts)
        if (packed.length <= 1350) {
            val (translatedAll, detected, _) = executeOpenMirrorRequest(packed, sl, tl, sessionId)
            val unpacked = translatedAll?.let { unpackExactAnchors(it, texts) }
            if (unpacked != null) {
                return BatchResult(unpacked, OnlineTranslateCore.normalizeDisplayCode(detected), ok = true)
            }
        }
        return executeParallelSingleForProvider(texts, null) { seg ->
            executeOpenMirrorRequest(seg, sl, tl, sessionId)
        }
    }

    fun executeOpenMirrorRequest(
        text: String,
        sl: String,
        tl: String,
        sessionId: Long = 0L,
    ): Triple<String?, String?, String?> {
        val clipped = text.take(1400)
        val normSl = if (sl.equals("iw", ignoreCase = true)) "he" else sl.lowercase(Locale.ROOT)
        val normTl = if (tl.equals("iw", ignoreCase = true)) "he" else tl.lowercase(Locale.ROOT)

        // 1. Maintained Mozhi instances (Google engine proxy)
        for (host in MOZHI_INSTANCES) {
            if (!OnlineTranslateCallRegistry.isSessionActive(sessionId)) {
                throw CancellationException("Translation cancelled")
            }
            if (!OnlineTranslateCore.isEndpointAvailable(host)) continue
            try {
                val url = "$host/api/translate?engine=google&from=${OnlineTranslateCore.encodeParam(normSl)}" +
                    "&to=${OnlineTranslateCore.encodeParam(normTl)}&text=${OnlineTranslateCore.encodeParam(clipped)}"
                val req = Request.Builder()
                    .url(url)
                    .get()
                    .header("User-Agent", OnlineTranslateCore.MOBILE_UA)
                    .header("Accept", "application/json")
                    .build()
                val res = OnlineTranslateCallRegistry.executeCancellable(sessionId, OnlineTranslateCore.httpClient, req) { resp ->
                    if (!resp.isSuccessful) {
                        OnlineTranslateCore.tripCircuitBreaker(host, 20_000L)
                        return@executeCancellable null
                    }
                    val obj = JSONObject(resp.body?.string().orEmpty())
                    val tr = obj.optString("translated-text", "").ifBlank {
                        obj.optString("translatedText", "")
                    }.trim()
                    val det = obj.optString("source_language", "").ifBlank { null }
                    if (tr.isNotEmpty()) Triple(OnlineTranslateCore.unescapeBasicHtml(tr), det, null) else null
                }
                if (res != null) return res
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {
                OnlineTranslateCore.tripCircuitBreaker(host, 20_000L)
            }
        }

        // 2. Maintained Lingva instances (/api/v1/{sl}/{tl}/{q})
        val encodedText = OnlineTranslateCore.encodeParam(clipped).replace("+", "%20")
        for (host in LINGVA_INSTANCES) {
            if (!OnlineTranslateCallRegistry.isSessionActive(sessionId)) {
                throw CancellationException("Translation cancelled")
            }
            if (!OnlineTranslateCore.isEndpointAvailable(host)) continue
            try {
                val url = "$host/api/v1/${OnlineTranslateCore.encodeParam(normSl)}/${OnlineTranslateCore.encodeParam(normTl)}/$encodedText"
                val req = Request.Builder()
                    .url(url)
                    .get()
                    .header("User-Agent", OnlineTranslateCore.MOBILE_UA)
                    .header("Accept", "application/json")
                    .build()
                val res = OnlineTranslateCallRegistry.executeCancellable(sessionId, OnlineTranslateCore.httpClient, req) { resp ->
                    if (!resp.isSuccessful) {
                        OnlineTranslateCore.tripCircuitBreaker(host, 20_000L)
                        return@executeCancellable null
                    }
                    val obj = JSONObject(resp.body?.string().orEmpty())
                    val tr = obj.optString("translation", "").trim()
                    val detected = obj.optJSONObject("info")?.optString("detectedSource", "")?.ifBlank { null }
                    if (tr.isNotEmpty()) Triple(OnlineTranslateCore.unescapeBasicHtml(tr), detected, null) else null
                }
                if (res != null) return res
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {
                OnlineTranslateCore.tripCircuitBreaker(host, 20_000L)
            }
        }

        return Triple(null, null, "Open mirrors unavailable")
    }

    suspend fun executeMyMemoryBatch(
        texts: List<String>,
        sl: String,
        tl: String,
        sessionId: Long = 0L,
    ): BatchResult {
        if (texts.isEmpty()) return BatchResult(emptyList(), null, ok = true)
        if (!OnlineTranslateCallRegistry.isSessionActive(sessionId)) {
            throw CancellationException("Translation cancelled")
        }
        if (!OnlineTranslateCore.isEndpointAvailable(MYMEMORY_CIRCUIT_KEY)) {
            return BatchResult(texts, null, ok = false, errorMessage = "MyMemory cooldown")
        }
        if (texts.size == 1) {
            val single = executeMyMemoryRequest(texts[0], sl, tl, sessionId)
            return if (single.first != null) {
                BatchResult(listOf(single.first!!), OnlineTranslateCore.normalizeDisplayCode(single.second), ok = true)
            } else {
                BatchResult(texts, null, ok = false, errorMessage = single.third)
            }
        }
        val packed = packWithAnchors(texts)
        if (packed.length <= 460) {
            val (translatedAll, detected, _) = executeMyMemoryRequest(packed, sl, tl, sessionId)
            val unpacked = translatedAll?.let { unpackExactAnchors(it, texts) }
            if (unpacked != null) {
                return BatchResult(unpacked, OnlineTranslateCore.normalizeDisplayCode(detected), ok = true)
            }
        }
        return executeParallelSingleForProvider(texts, null) { seg ->
            executeMyMemoryRequest(seg, sl, tl, sessionId)
        }
    }

    fun executeMyMemoryRequest(
        text: String,
        sl: String,
        tl: String,
        sessionId: Long = 0L,
    ): Triple<String?, String?, String?> {
        if (!OnlineTranslateCore.isEndpointAvailable(MYMEMORY_CIRCUIT_KEY)) {
            return Triple(null, null, "MyMemory cooldown")
        }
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
            OnlineTranslateCallRegistry.executeCancellable(sessionId, OnlineTranslateCore.httpClient, req) { resp ->
                if (!resp.isSuccessful) {
                    if (resp.code == 429 || resp.code == 403 || resp.code >= 500) {
                        OnlineTranslateCore.tripCircuitBreaker(MYMEMORY_CIRCUIT_KEY, 25_000L)
                    }
                    return@executeCancellable Triple(null, null, "HTTP ${resp.code}")
                }
                val obj = JSONObject(resp.body?.string().orEmpty())
                if (obj.optBoolean("quotaFinished", false) || obj.optInt("responseStatus", 0) != 200) {
                    OnlineTranslateCore.tripCircuitBreaker(MYMEMORY_CIRCUIT_KEY, 25_000L)
                    return@executeCancellable Triple(null, null, "MyMemory limit reached")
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
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            OnlineTranslateCore.tripCircuitBreaker(MYMEMORY_CIRCUIT_KEY)
            Triple(null, null, e.message ?: "MyMemory unavailable")
        }
    }

    suspend fun executeParallelSingleFallback(
        texts: List<String>,
        sl: String,
        tl: String,
        priorError: String?,
        sessionId: Long = 0L,
    ): BatchResult = coroutineScope {
        val sem = Semaphore(OnlineTranslateCore.MAX_FALLBACK_CONCURRENCY)
        val results = texts.mapIndexed { idx, segment ->
            async(Dispatchers.IO) {
                sem.withPermit {
                    if (!OnlineTranslateCallRegistry.isSessionActive(sessionId)) {
                        throw CancellationException("Translation cancelled")
                    }
                    var res = GoogleTranslateTransport.raceSingleTextHedged(segment, sl, tl, sessionId = sessionId)
                    if (res.first == null) {
                        val ms = BingWebTranslateTransport.executeBatch(listOf(segment), sl, tl, sessionId = sessionId)
                        if (ms.ok && ms.translations.isNotEmpty()) {
                            res = Triple(ms.translations[0], ms.detectedSourceLang, null)
                        }
                    }
                    if (res.first == null) {
                        res = executeOpenMirrorRequest(segment, sl, tl, sessionId)
                    }
                    if (res.first == null) {
                        delay(120L)
                        res = GoogleTranslateTransport.raceSingleTextHedged(segment, sl, tl, bypassCooldown = true, sessionId = sessionId)
                    }
                    if (res.first == null) {
                        res = executeMyMemoryRequest(segment, sl, tl, sessionId)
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

        val requiredOk = if (texts.size <= 2) texts.size else kotlin.math.ceil(texts.size * 0.75).toInt()
        if (okCount >= requiredOk) {
            BatchResult(fallbackOut, detected, ok = true)
        } else {
            BatchResult(texts, null, ok = false, errorMessage = lastErr ?: "Partial translation failed ($okCount/${texts.size})")
        }
    }

    private suspend fun executeParallelSingleForProvider(
        texts: List<String>,
        priorError: String?,
        callSegment: suspend (String) -> Triple<String?, String?, String?>,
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
            BatchResult(texts, null, ok = false, errorMessage = lastErr ?: "Mirror failed ($okCount/${texts.size})")
        }
    }

    private fun packWithAnchors(texts: List<String>): String {
        val sb = StringBuilder()
        for (i in texts.indices) {
            if (i > 0) sb.append('\n')
            val clean = texts[i].replace(Regex("[\\r\\n]+"), " ").replace("[[UH", "[UH")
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
}

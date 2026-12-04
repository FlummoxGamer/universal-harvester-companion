package app.harvester.companion.browser.translate

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Host facade for fast online translation exclusively backed by Google Translate
 * and Microsoft Edge/Bing with flat, single-hop failover and strict session cancellation.
 */
object OnlineTranslateClient {

    data class BatchResult(
        val translations: List<String>,
        val detectedSourceLang: String?,
        val ok: Boolean,
        val errorMessage: String? = null,
    )

    fun normalizeApiCode(code: String): String = OnlineTranslateCore.normalizeApiCode(code)

    fun normalizeDisplayCode(returnedCode: String?): String? =
        OnlineTranslateCore.normalizeDisplayCode(returnedCode)

    suspend fun translateBatch(
        segments: List<String>,
        fromLang: String,
        toLang: String,
        providerId: String = OnlineTranslateProvider.AUTO.id,
        sessionId: Long = 0L,
    ): BatchResult = withContext(Dispatchers.IO) {
        if (segments.isEmpty()) {
            return@withContext BatchResult(emptyList(), null, ok = true)
        }
        if (!OnlineTranslateCallRegistry.isSessionActive(sessionId)) {
            throw CancellationException("Translation cancelled")
        }

        val provider = OnlineTranslateProvider.fromId(providerId)
        val sl = OnlineTranslateCore.normalizeApiCode(fromLang)
        val tl = OnlineTranslateCore.normalizeApiCode(toLang).let { if (it == "auto") "en" else it }

        val out = MutableList(segments.size) { segments[it] }
        val uniqueUncachedTexts = mutableListOf<String>()
        val textToIndices = LinkedHashMap<String, MutableList<Int>>()

        for (i in segments.indices) {
            val s = segments[i]
            if (s.isBlank()) continue
            val cached = OnlineTranslateCore.getCached(provider.id, sl, tl, s)
            if (cached != null) {
                out[i] = cached
            } else {
                val bucket = textToIndices.getOrPut(s) {
                    uniqueUncachedTexts.add(s)
                    mutableListOf()
                }
                bucket.add(i)
            }
        }

        if (uniqueUncachedTexts.isEmpty()) {
            return@withContext BatchResult(out, null, ok = true)
        }

        val maxChunkChars = if (provider == OnlineTranslateProvider.MICROSOFT) 2200 else 1900
        val maxChunkCount = if (provider == OnlineTranslateProvider.MICROSOFT) 16 else 14

        val chunks = mutableListOf<List<Int>>()
        var current = mutableListOf<Int>()
        var currentChars = 0
        for (uIdx in uniqueUncachedTexts.indices) {
            val len = uniqueUncachedTexts[uIdx].length + 14
            if (current.isNotEmpty() && (currentChars + len > maxChunkChars || current.size >= maxChunkCount)) {
                chunks.add(current)
                current = mutableListOf()
                currentChars = 0
            }
            current.add(uIdx)
            currentChars += len
        }
        if (current.isNotEmpty()) chunks.add(current)

        val sem = Semaphore(OnlineTranslateCore.MAX_CONCURRENT_CHUNKS)
        val chunkResults = coroutineScope {
            chunks.map { chunkUniqueIndices ->
                async {
                    sem.withPermit {
                        if (!OnlineTranslateCallRegistry.isSessionActive(sessionId)) {
                            throw CancellationException("Translation cancelled")
                        }
                        val texts = chunkUniqueIndices.map { uniqueUncachedTexts[it] }
                        val res = withTimeoutOrNull(OnlineTranslateCore.CHUNK_HARD_TIMEOUT_MS) {
                            executeChunk(texts, sl, tl, provider, sessionId)
                        } ?: BatchResult(texts, null, ok = false, errorMessage = "Request timed out")
                        chunkUniqueIndices to res
                    }
                }
            }.awaitAll()
        }

        var detectedLang: String? = null
        var anySuccess = false
        var lastError: String? = null

        for ((chunkUniqueIndices, res) in chunkResults) {
            if (res.ok && res.translations.size == chunkUniqueIndices.size) {
                anySuccess = true
                if (detectedLang == null && !res.detectedSourceLang.isNullOrBlank()) {
                    detectedLang = res.detectedSourceLang
                }
                for (j in chunkUniqueIndices.indices) {
                    val uIdx = chunkUniqueIndices[j]
                    val sourceText = uniqueUncachedTexts[uIdx]
                    val tr = res.translations[j]
                    val targetSlots = textToIndices[sourceText] ?: continue
                    for (slot in targetSlots) {
                        out[slot] = tr
                    }
                    if (tr.isNotBlank()) {
                        OnlineTranslateCore.putCached(provider.id, sl, tl, sourceText, tr)
                    }
                }
            } else {
                lastError = res.errorMessage ?: "Translation service unavailable"
            }
        }

        if (!anySuccess && uniqueUncachedTexts.isNotEmpty()) {
            return@withContext BatchResult(
                translations = out,
                detectedSourceLang = OnlineTranslateCore.normalizeDisplayCode(detectedLang),
                ok = false,
                errorMessage = lastError ?: "Could not reach translation service"
            )
        }

        BatchResult(
            translations = out,
            detectedSourceLang = OnlineTranslateCore.normalizeDisplayCode(detectedLang),
            ok = true
        )
    }

    /**
     * Flat, bounded execution path (max 1 failover hop) so batches never cascade into
     * multi-layer timeout stalls.
     */
    private suspend fun executeChunk(
        texts: List<String>,
        sl: String,
        tl: String,
        provider: OnlineTranslateProvider,
        sessionId: Long,
    ): BatchResult {
        if (!OnlineTranslateCallRegistry.isSessionActive(sessionId)) {
            throw CancellationException("Translation cancelled")
        }

        return when (provider) {
            OnlineTranslateProvider.MICROSOFT -> {
                val msRes = OnlineTranslateProviders.executeMicrosoftBatch(texts, sl, tl, sessionId = sessionId)
                if (msRes.ok && msRes.translations.size == texts.size) return msRes
                // Clean single failover to Google
                executeGoogleFast(texts, sl, tl, sessionId, msRes.errorMessage)
            }

            OnlineTranslateProvider.GOOGLE -> {
                val googleRes = executeGoogleFast(texts, sl, tl, sessionId, null)
                if (googleRes.ok && googleRes.translations.size == texts.size) return googleRes
                // Clean single failover to Microsoft Edge/Bing
                val msFallback = OnlineTranslateProviders.executeMicrosoftBatch(texts, sl, tl, sessionId = sessionId)
                if (msFallback.ok && msFallback.translations.size == texts.size) return msFallback
                googleRes
            }

            OnlineTranslateProvider.AUTO -> {
                // Fast primary: Google Multi-Q batch (single HTTP round-trip, ~200ms)
                val multiQ = OnlineTranslateProviders.executeGoogleMultiQBatchHedged(texts, sl, tl, sessionId = sessionId)
                if (multiQ.ok && multiQ.translations.size == texts.size) return multiQ

                // Instant secondary failover: Microsoft Edge cognitive JSON batch (with Bing Web backup)
                val msRes = OnlineTranslateProviders.executeMicrosoftBatch(texts, sl, tl, sessionId = sessionId)
                if (msRes.ok && msRes.translations.size == texts.size) return msRes

                // Final Google single/anchored fallback if both multi-q and Edge were transiently throttled
                executeGoogleSingleOrAnchored(texts, sl, tl, sessionId, msRes.errorMessage ?: multiQ.errorMessage)
            }
        }
    }

    private suspend fun executeGoogleFast(
        texts: List<String>,
        sl: String,
        tl: String,
        sessionId: Long,
        priorError: String?,
    ): BatchResult {
        val multiQ = OnlineTranslateProviders.executeGoogleMultiQBatchHedged(texts, sl, tl, sessionId = sessionId)
        if (multiQ.ok && multiQ.translations.size == texts.size) return multiQ
        return executeGoogleSingleOrAnchored(texts, sl, tl, sessionId, multiQ.errorMessage ?: priorError)
    }

    private suspend fun executeGoogleSingleOrAnchored(
        texts: List<String>,
        sl: String,
        tl: String,
        sessionId: Long,
        priorError: String?,
    ): BatchResult {
        if (texts.size == 1) {
            val (tr, det, err) = OnlineTranslateProviders.raceSingleTextHedged(texts[0], sl, tl, sessionId = sessionId)
            return if (tr != null) {
                BatchResult(listOf(tr), det, ok = true)
            } else {
                BatchResult(texts, null, ok = false, errorMessage = err ?: priorError ?: "Translation failed")
            }
        }

        val anchored = OnlineTranslateProviders.postAnchoredBatchPartial(texts, sl, tl, sessionId = sessionId)
        if (anchored.fullOk || anchored.missingIndices.size <= texts.size / 3) {
            return BatchResult(anchored.translations, anchored.detectedLang, ok = true)
        }
        return BatchResult(texts, null, ok = false, errorMessage = anchored.error ?: priorError ?: "Translation failed")
    }
}

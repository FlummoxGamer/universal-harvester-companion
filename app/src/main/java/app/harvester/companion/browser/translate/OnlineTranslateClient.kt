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
 * Host facade for multi-provider online translation.
 * Deduplicates segments, recursively half-splits failed multi-segment batches,
 * honors session cancellation, and routes through modular provider transports.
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

        val maxChunkChars = when (provider) {
            OnlineTranslateProvider.MICROSOFT -> 2200
            OnlineTranslateProvider.LINGVA -> 1100
            OnlineTranslateProvider.MYMEMORY -> 440
            else -> 2000
        }
        val maxChunkCount = when (provider) {
            OnlineTranslateProvider.MICROSOFT -> 16
            OnlineTranslateProvider.LINGVA -> 8
            OnlineTranslateProvider.MYMEMORY -> 5
            else -> 14
        }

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
                            executeChunkWithSplitRecovery(texts, sl, tl, provider, sessionId, depth = 0)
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

    private suspend fun executeChunkWithSplitRecovery(
        texts: List<String>,
        sl: String,
        tl: String,
        provider: OnlineTranslateProvider,
        sessionId: Long,
        depth: Int,
    ): BatchResult {
        if (!OnlineTranslateCallRegistry.isSessionActive(sessionId)) {
            throw CancellationException("Translation cancelled")
        }
        val direct = executeChunkForProvider(texts, sl, tl, provider, sessionId)
        if (direct.ok && direct.translations.size == texts.size) return direct

        // If a multi-segment chunk fails, recursively split in half down to depth 2 so
        // oversized payloads or strict mirrors never stall the whole page progress.
        if (texts.size >= 4 && depth < 2) {
            val mid = texts.size / 2
            val left = texts.subList(0, mid)
            val right = texts.subList(mid, texts.size)
            return coroutineScope {
                val leftDeferred = async { executeChunkWithSplitRecovery(left, sl, tl, provider, sessionId, depth + 1) }
                val rightDeferred = async { executeChunkWithSplitRecovery(right, sl, tl, provider, sessionId, depth + 1) }
                val lRes = leftDeferred.await()
                val rRes = rightDeferred.await()
                if (lRes.ok && rRes.ok) {
                    BatchResult(
                        translations = lRes.translations + rRes.translations,
                        detectedSourceLang = lRes.detectedSourceLang ?: rRes.detectedSourceLang,
                        ok = true
                    )
                } else if (lRes.ok || rRes.ok) {
                    val merged = ArrayList<String>(texts.size)
                    merged.addAll(if (lRes.ok) lRes.translations else left)
                    merged.addAll(if (rRes.ok) rRes.translations else right)
                    BatchResult(
                        translations = merged,
                        detectedSourceLang = lRes.detectedSourceLang ?: rRes.detectedSourceLang,
                        ok = true
                    )
                } else {
                    direct
                }
            }
        }
        return direct
    }

    private suspend fun executeChunkForProvider(
        texts: List<String>,
        sl: String,
        tl: String,
        provider: OnlineTranslateProvider,
        sessionId: Long,
    ): BatchResult {
        return when (provider) {
            OnlineTranslateProvider.MICROSOFT -> {
                val msRes = OnlineTranslateProviders.executeMicrosoftBatch(texts, sl, tl, sessionId = sessionId)
                if (msRes.ok) return msRes
                executeAutoBatch(texts, sl, tl, tryMicrosoftFirst = false, sessionId = sessionId)
            }
            OnlineTranslateProvider.LINGVA -> {
                val lingvaBatch = OnlineTranslateProviders.executeLingvaBatch(texts, sl, tl, sessionId = sessionId)
                if (lingvaBatch.ok) return lingvaBatch
                executeAutoBatch(texts, sl, tl, tryMicrosoftFirst = false, sessionId = sessionId)
            }
            OnlineTranslateProvider.MYMEMORY -> {
                val mmBatch = OnlineTranslateProviders.executeMyMemoryBatch(texts, sl, tl, sessionId = sessionId)
                if (mmBatch.ok) return mmBatch
                executeAutoBatch(texts, sl, tl, tryMicrosoftFirst = false, sessionId = sessionId)
            }
            OnlineTranslateProvider.GOOGLE,
            OnlineTranslateProvider.AUTO -> {
                executeAutoBatch(texts, sl, tl, tryMicrosoftFirst = false, sessionId = sessionId)
            }
        }
    }

    private suspend fun executeAutoBatch(
        texts: List<String>,
        sl: String,
        tl: String,
        tryMicrosoftFirst: Boolean,
        sessionId: Long,
    ): BatchResult {
        if (tryMicrosoftFirst) {
            val ms = OnlineTranslateProviders.executeMicrosoftBatch(texts, sl, tl, sessionId = sessionId)
            if (ms.ok) return ms
        }

        val multiQ = OnlineTranslateProviders.executeGoogleMultiQBatchHedged(texts, sl, tl, sessionId = sessionId)
        if (multiQ.ok && multiQ.translations.size == texts.size) return multiQ

        if (texts.size == 1) {
            val (tr, det, err) = OnlineTranslateProviders.raceSingleTextHedged(texts[0], sl, tl, sessionId = sessionId)
            if (tr != null) return BatchResult(listOf(tr), det, ok = true)
            val msSingle = OnlineTranslateProviders.executeMicrosoftBatch(texts, sl, tl, sessionId = sessionId)
            if (msSingle.ok) return msSingle
            val mirror = OnlineTranslateProviders.executeLingvaRequest(texts[0], sl, tl, sessionId = sessionId)
            if (mirror.first != null) return BatchResult(listOf(mirror.first!!), mirror.second, ok = true)
            val myMem = OnlineTranslateProviders.executeMyMemoryRequest(texts[0], sl, tl, sessionId = sessionId)
            if (myMem.first != null) return BatchResult(listOf(myMem.first!!), myMem.second, ok = true)
            return BatchResult(texts, null, ok = false, errorMessage = err ?: multiQ.errorMessage ?: "Translation failed")
        }

        val anchored = OnlineTranslateProviders.postAnchoredBatchPartial(texts, sl, tl, sessionId = sessionId)
        if (anchored.fullOk) {
            return BatchResult(anchored.translations, anchored.detectedLang, ok = true)
        }
        val lastErr = anchored.error ?: multiQ.errorMessage

        val missingIndices = anchored.missingIndices
        if (missingIndices.isNotEmpty() && missingIndices.size < texts.size) {
            val missingTexts = missingIndices.map { texts[it] }
            val recoveredMulti = OnlineTranslateProviders.executeGoogleMultiQBatchHedged(missingTexts, sl, tl, sessionId = sessionId)
            val recovered = if (recoveredMulti.ok && recoveredMulti.translations.size == missingIndices.size) {
                recoveredMulti
            } else {
                val recoveredMs = if (!tryMicrosoftFirst) {
                    OnlineTranslateProviders.executeMicrosoftBatch(missingTexts, sl, tl, sessionId = sessionId)
                } else null
                if (recoveredMs != null && recoveredMs.ok && recoveredMs.translations.size == missingIndices.size) {
                    recoveredMs
                } else {
                    OnlineTranslateProviders.executeParallelSingleFallback(missingTexts, sl, tl, lastErr, sessionId = sessionId)
                }
            }
            if (recovered.ok && recovered.translations.size == missingIndices.size) {
                val merged = anchored.translations.toMutableList()
                for (j in missingIndices.indices) merged[missingIndices[j]] = recovered.translations[j]
                return BatchResult(merged, anchored.detectedLang ?: recovered.detectedSourceLang, ok = true)
            }
        }

        if (!tryMicrosoftFirst) {
            val msBatch = OnlineTranslateProviders.executeMicrosoftBatch(texts, sl, tl, sessionId = sessionId)
            if (msBatch.ok) return msBatch
        }

        val mirrorBatch = OnlineTranslateProviders.executeLingvaBatch(texts, sl, tl, sessionId = sessionId)
        if (mirrorBatch.ok) return mirrorBatch

        return OnlineTranslateProviders.executeParallelSingleFallback(texts, sl, tl, lastErr, sessionId = sessionId)
    }
}

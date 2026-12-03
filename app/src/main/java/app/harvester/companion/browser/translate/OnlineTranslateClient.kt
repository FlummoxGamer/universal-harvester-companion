package app.harvester.companion.browser.translate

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
 * Deduplicates segments, chunks batches, and routes through [OnlineTranslateProviders]
 * with caching and circuit breakers managed by [OnlineTranslateCore].
 */
object OnlineTranslateClient {

    data class BatchResult(
        val translations: List<String>,
        val detectedSourceLang: String?,
        val ok: Boolean,
        val errorMessage: String? = null
    )

    fun normalizeApiCode(code: String): String = OnlineTranslateCore.normalizeApiCode(code)

    fun normalizeDisplayCode(returnedCode: String?): String? =
        OnlineTranslateCore.normalizeDisplayCode(returnedCode)

    suspend fun translateBatch(
        segments: List<String>,
        fromLang: String,
        toLang: String,
        providerId: String = OnlineTranslateProvider.AUTO.id,
    ): BatchResult = withContext(Dispatchers.IO) {
        if (segments.isEmpty()) {
            return@withContext BatchResult(emptyList(), null, ok = true)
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
            OnlineTranslateProvider.MICROSOFT -> 3200
            OnlineTranslateProvider.LINGVA -> 1200
            OnlineTranslateProvider.MYMEMORY -> 460
            else -> 2400
        }
        val maxChunkCount = when (provider) {
            OnlineTranslateProvider.MICROSOFT -> 22
            OnlineTranslateProvider.LINGVA -> 10
            OnlineTranslateProvider.MYMEMORY -> 6
            else -> 18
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
                        val texts = chunkUniqueIndices.map { uniqueUncachedTexts[it] }
                        val res = withTimeoutOrNull(OnlineTranslateCore.CHUNK_HARD_TIMEOUT_MS) {
                            executeChunkForProvider(texts, sl, tl, provider)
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

    private suspend fun executeChunkForProvider(
        texts: List<String>,
        sl: String,
        tl: String,
        provider: OnlineTranslateProvider,
    ): BatchResult {
        return when (provider) {
            OnlineTranslateProvider.MICROSOFT -> {
                val msRes = OnlineTranslateProviders.executeMicrosoftBatch(texts, sl, tl)
                if (msRes.ok) return msRes
                executeAutoBatch(texts, sl, tl, tryMicrosoftFirst = false)
            }
            OnlineTranslateProvider.LINGVA -> {
                val lingvaBatch = OnlineTranslateProviders.executeLingvaBatch(texts, sl, tl)
                if (lingvaBatch.ok) return lingvaBatch
                executeAutoBatch(texts, sl, tl, tryMicrosoftFirst = false)
            }
            OnlineTranslateProvider.MYMEMORY -> {
                val mmBatch = OnlineTranslateProviders.executeMyMemoryBatch(texts, sl, tl)
                if (mmBatch.ok) return mmBatch
                executeAutoBatch(texts, sl, tl, tryMicrosoftFirst = false)
            }
            OnlineTranslateProvider.GOOGLE,
            OnlineTranslateProvider.AUTO -> {
                executeAutoBatch(texts, sl, tl, tryMicrosoftFirst = false)
            }
        }
    }

    private suspend fun executeAutoBatch(
        texts: List<String>,
        sl: String,
        tl: String,
        tryMicrosoftFirst: Boolean,
    ): BatchResult {
        if (tryMicrosoftFirst) {
            val ms = OnlineTranslateProviders.executeMicrosoftBatch(texts, sl, tl)
            if (ms.ok) return ms
        }

        val multiQ = OnlineTranslateProviders.executeGoogleMultiQBatchHedged(texts, sl, tl)
        if (multiQ.ok && multiQ.translations.size == texts.size) return multiQ

        if (texts.size == 1) {
            val (tr, det, err) = OnlineTranslateProviders.raceSingleTextHedged(texts[0], sl, tl)
            if (tr != null) return BatchResult(listOf(tr), det, ok = true)
            val msSingle = OnlineTranslateProviders.executeMicrosoftBatch(texts, sl, tl)
            if (msSingle.ok) return msSingle
            val lingva = OnlineTranslateProviders.executeLingvaRequest(texts[0], sl, tl)
            if (lingva.first != null) return BatchResult(listOf(lingva.first!!), lingva.second, ok = true)
            val myMem = OnlineTranslateProviders.executeMyMemoryRequest(texts[0], sl, tl)
            if (myMem.first != null) return BatchResult(listOf(myMem.first!!), myMem.second, ok = true)
            return BatchResult(texts, null, ok = false, errorMessage = err ?: multiQ.errorMessage ?: "Translation failed")
        }

        val anchored = OnlineTranslateProviders.postAnchoredBatchPartial(texts, sl, tl)
        if (anchored.fullOk) {
            return BatchResult(anchored.translations, anchored.detectedLang, ok = true)
        }
        val lastErr = anchored.error ?: multiQ.errorMessage

        val missingIndices = anchored.missingIndices
        if (missingIndices.isNotEmpty() && missingIndices.size < texts.size) {
            val missingTexts = missingIndices.map { texts[it] }
            val recoveredMulti = OnlineTranslateProviders.executeGoogleMultiQBatchHedged(missingTexts, sl, tl)
            val recovered = if (recoveredMulti.ok && recoveredMulti.translations.size == missingIndices.size) {
                recoveredMulti
            } else {
                val recoveredMs = if (!tryMicrosoftFirst) OnlineTranslateProviders.executeMicrosoftBatch(missingTexts, sl, tl) else null
                if (recoveredMs != null && recoveredMs.ok && recoveredMs.translations.size == missingIndices.size) {
                    recoveredMs
                } else {
                    OnlineTranslateProviders.executeParallelSingleFallback(missingTexts, sl, tl, lastErr)
                }
            }
            if (recovered.ok && recovered.translations.size == missingIndices.size) {
                val merged = anchored.translations.toMutableList()
                for (j in missingIndices.indices) merged[missingIndices[j]] = recovered.translations[j]
                return BatchResult(merged, anchored.detectedLang ?: recovered.detectedSourceLang, ok = true)
            }
        }

        if (!tryMicrosoftFirst) {
            val msBatch = OnlineTranslateProviders.executeMicrosoftBatch(texts, sl, tl)
            if (msBatch.ok) return msBatch
        }

        val lingvaBatch = OnlineTranslateProviders.executeLingvaBatch(texts, sl, tl)
        if (lingvaBatch.ok) return lingvaBatch

        return OnlineTranslateProviders.executeParallelSingleFallback(texts, sl, tl, lastErr)
    }
}

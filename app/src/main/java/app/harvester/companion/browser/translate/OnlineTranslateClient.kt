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
 * Slim host facade for paced, HTML-batched online translation backed by Google and Microsoft
 * with single-hop failover and immediate session cancellation.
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

        val maxChunkChars = if (provider == OnlineTranslateProvider.MICROSOFT) 920 else 2200
        val maxChunkCount = if (provider == OnlineTranslateProvider.MICROSOFT) 12 else 16

        val chunks = mutableListOf<List<Int>>()
        var current = mutableListOf<Int>()
        var currentChars = 0
        for (uIdx in uniqueUncachedTexts.indices) {
            val len = uniqueUncachedTexts[uIdx].length + 4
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
                errorMessage = lastError ?: "Could not reach translation service",
            )
        }

        BatchResult(
            translations = out,
            detectedSourceLang = OnlineTranslateCore.normalizeDisplayCode(detectedLang),
            ok = true,
        )
    }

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
                val msRes = OnlineTranslateProviders.executeMicrosoftBatch(texts, sl, tl, sessionId)
                if (msRes.ok && msRes.translations.size == texts.size) return msRes
                val gFallback = OnlineTranslateProviders.executeGoogleBatch(texts, sl, tl, sessionId)
                if (gFallback.ok && gFallback.translations.size == texts.size) return gFallback
                msRes
            }
            OnlineTranslateProvider.GOOGLE,
            OnlineTranslateProvider.AUTO -> {
                val gRes = OnlineTranslateProviders.executeGoogleBatch(texts, sl, tl, sessionId)
                if (gRes.ok && gRes.translations.size == texts.size) return gRes
                val msFallback = OnlineTranslateProviders.executeMicrosoftBatch(texts, sl, tl, sessionId)
                if (msFallback.ok && msFallback.translations.size == texts.size) return msFallback
                gRes
            }
        }
    }
}

package app.harvester.companion.browser.translate

import app.harvester.companion.UHLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Slim host facade for parallel online translation with multi-provider racing,
 * concise UI diagnostics, and instant session cancellation.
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

        val maxChunkChars = 3200
        val maxChunkCount = 28

        val chunks = mutableListOf<List<Int>>()
        var current = mutableListOf<Int>()
        var currentChars = 0
        for (uIdx in uniqueUncachedTexts.indices) {
            val len = uniqueUncachedTexts[uIdx].length + 5
            if (current.isNotEmpty() && (currentChars + len > maxChunkChars || current.size >= maxChunkCount)) {
                chunks.add(current)
                current = mutableListOf()
                currentChars = 0
            }
            current.add(uIdx)
            currentChars += len
        }
        if (current.isNotEmpty()) chunks.add(current)

        val semaphore = Semaphore(OnlineTranslateCore.MAX_CONCURRENT_CHUNKS)
        val chunkResults = coroutineScope {
            chunks.map { chunkUniqueIndices ->
                async {
                    semaphore.withPermit {
                        if (!OnlineTranslateCallRegistry.isSessionActive(sessionId)) {
                            throw CancellationException("Translation cancelled")
                        }
                        val texts = chunkUniqueIndices.map { uniqueUncachedTexts[it] }
                        val res = withTimeoutOrNull(OnlineTranslateCore.CHUNK_HARD_TIMEOUT_MS) {
                            executeChunk(texts, sl, tl, provider, sessionId)
                        } ?: run {
                            val diag = OnlineTranslateCallRegistry.getLastDiagnostic(sessionId)
                            val msg = if (!diag.isNullOrBlank()) "Timed out ($diag)" else "Request timed out"
                            BatchResult(texts, null, ok = false, errorMessage = msg)
                        }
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
                errorMessage = lastError ?: "Translation failed",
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
            OnlineTranslateProvider.SECONDARY -> {
                val secRes = OnlineTranslateProviders.executeSecondaryBatch(texts, sl, tl, sessionId)
                if (secRes.ok && secRes.translations.size == texts.size) return secRes
                val priFallback = OnlineTranslateProviders.executePrimaryBatch(texts, sl, tl, sessionId)
                if (priFallback.ok && priFallback.translations.size == texts.size) return priFallback
                combineFailure("Engine B", secRes.errorMessage, "Engine A", priFallback.errorMessage, sessionId, texts)
            }
            OnlineTranslateProvider.PRIMARY -> {
                val priRes = OnlineTranslateProviders.executePrimaryBatch(texts, sl, tl, sessionId)
                if (priRes.ok && priRes.translations.size == texts.size) return priRes
                val secFallback = OnlineTranslateProviders.executeSecondaryBatch(texts, sl, tl, sessionId)
                if (secFallback.ok && secFallback.translations.size == texts.size) return secFallback
                combineFailure("Engine A", priRes.errorMessage, "Engine B", secFallback.errorMessage, sessionId, texts)
            }
            OnlineTranslateProvider.AUTO -> raceEngines(texts, sl, tl, sessionId)
        }
    }

    private suspend fun raceEngines(
        texts: List<String>,
        sl: String,
        tl: String,
        sessionId: Long,
    ): BatchResult = coroutineScope {
        val ch = Channel<Pair<String, BatchResult>>(2)
        val primaryJob = launch {
            val res = runCatching {
                OnlineTranslateProviders.executePrimaryBatch(
                    texts, sl, tl, sessionId, skipIfAllInCooldown = true,
                )
            }.getOrElse { BatchResult(texts, null, ok = false, errorMessage = it.message) }
            ch.trySend("Engine A" to res)
        }
        val secondaryJob = launch {
            val res = runCatching {
                OnlineTranslateProviders.executeSecondaryBatch(texts, sl, tl, sessionId)
            }.getOrElse { BatchResult(texts, null, ok = false, errorMessage = it.message) }
            ch.trySend("Engine B" to res)
        }

        val first = ch.receive()
        if (first.second.ok && first.second.translations.size == texts.size) {
            primaryJob.cancel()
            secondaryJob.cancel()
            ch.close()
            return@coroutineScope first.second
        }

        val second = ch.receive()
        primaryJob.cancel()
        secondaryJob.cancel()
        ch.close()
        if (second.second.ok && second.second.translations.size == texts.size) {
            return@coroutineScope second.second
        }

        val pErr = if (first.first == "Engine A") first.second.errorMessage else second.second.errorMessage
        val sErr = if (first.first == "Engine B") first.second.errorMessage else second.second.errorMessage
        combineFailure("Engine A", pErr, "Engine B", sErr, sessionId, texts)
    }

    private fun combineFailure(
        primaryLabel: String,
        primaryErr: String?,
        fallbackLabel: String,
        fallbackErr: String?,
        sessionId: Long,
        texts: List<String>,
    ): BatchResult {
        val pShort = primaryErr?.removePrefix("$primaryLabel")?.trim()?.trimStart(':')?.trim()?.take(36) ?: "failed"
        val fShort = fallbackErr?.removePrefix("$fallbackLabel")?.trim()?.trimStart(':')?.trim()?.take(36) ?: "failed"
        val combined = "$primaryLabel: $pShort · $fallbackLabel: $fShort"
        OnlineTranslateCallRegistry.recordDiagnostic(sessionId, combined)
        UHLog.w("translate_online", "All providers failed [$combined]")
        return BatchResult(texts, null, ok = false, errorMessage = combined)
    }
}

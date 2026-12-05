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

        val startedMs = System.currentTimeMillis()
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
        UHLog.d(
            "translate_online",
            "[sid=$sessionId] native batch chunks=${chunks.size} uncached=${uniqueUncachedTexts.size} elapsed=${System.currentTimeMillis() - startedMs}ms",
        )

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
            OnlineTranslateProvider.YANDEX -> {
                val yRes = OnlineTranslateProviders.executeYandexBatch(texts, sl, tl, sessionId)
                if (yRes.ok && yRes.translations.size == texts.size) return yRes
                val gFallback = OnlineTranslateProviders.executeGoogleBatch(texts, sl, tl, sessionId)
                if (gFallback.ok && gFallback.translations.size == texts.size) return gFallback
                combineFailure("Yandex", yRes.errorMessage, "Google", gFallback.errorMessage, sessionId, texts)
            }
            OnlineTranslateProvider.GOOGLE -> {
                val gRes = OnlineTranslateProviders.executeGoogleBatch(texts, sl, tl, sessionId)
                if (gRes.ok && gRes.translations.size == texts.size) return gRes
                val yFallback = OnlineTranslateProviders.executeYandexBatch(texts, sl, tl, sessionId)
                if (yFallback.ok && yFallback.translations.size == texts.size) return yFallback
                combineFailure("Google", gRes.errorMessage, "Yandex", yFallback.errorMessage, sessionId, texts)
            }
            OnlineTranslateProvider.AUTO -> raceGoogleAndYandex(texts, sl, tl, sessionId)
        }
    }

    private suspend fun raceGoogleAndYandex(
        texts: List<String>,
        sl: String,
        tl: String,
        sessionId: Long,
    ): BatchResult = coroutineScope {
        val ch = Channel<Pair<String, BatchResult>>(2)
        val googleJob = launch {
            val res = runCatching {
                OnlineTranslateProviders.executeGoogleBatch(
                    texts, sl, tl, sessionId, skipIfAllInCooldown = true
                )
            }.getOrElse { BatchResult(texts, null, ok = false, errorMessage = it.message) }
            ch.trySend("Google" to res)
        }
        val yandexJob = launch {
            val res = runCatching {
                OnlineTranslateProviders.executeYandexBatch(texts, sl, tl, sessionId)
            }.getOrElse { BatchResult(texts, null, ok = false, errorMessage = it.message) }
            ch.trySend("Yandex" to res)
        }

        val first = ch.receive()
        if (first.second.ok && first.second.translations.size == texts.size) {
            googleJob.cancel()
            yandexJob.cancel()
            ch.close()
            return@coroutineScope first.second
        }

        val second = ch.receive()
        googleJob.cancel()
        yandexJob.cancel()
        ch.close()
        if (second.second.ok && second.second.translations.size == texts.size) {
            return@coroutineScope second.second
        }

        val gErr = if (first.first == "Google") first.second.errorMessage else second.second.errorMessage
        val yErr = if (first.first == "Yandex") first.second.errorMessage else second.second.errorMessage
        combineFailure("Google", gErr, "Yandex", yErr, sessionId, texts)
    }

    private fun combineFailure(
        primaryLabel: String,
        primaryErr: String?,
        fallbackLabel: String,
        fallbackErr: String?,
        sessionId: Long,
        texts: List<String>,
    ): BatchResult {
        val pShort = primaryErr?.removePrefix("$primaryLabel ")?.trim()?.take(36) ?: "failed"
        val fShort = fallbackErr?.removePrefix("$fallbackLabel ")?.trim()?.take(36) ?: "failed"
        val combined = "$primaryLabel: $pShort · $fallbackLabel: $fShort"
        OnlineTranslateCallRegistry.recordDiagnostic(sessionId, combined)
        UHLog.w("translate_online", "All providers failed [$combined]")
        return BatchResult(texts, null, ok = false, errorMessage = combined)
    }
}

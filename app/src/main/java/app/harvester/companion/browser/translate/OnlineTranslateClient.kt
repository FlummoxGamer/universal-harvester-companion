package app.harvester.companion.browser.translate

import app.harvester.companion.UHLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale

/**
 * High-speed non-blocking online translation orchestrator.
 * Supports Auto smart failover across 4 independent cloud engines or strict
 * single-engine routing with LRU caching and hard cancellable chunk budgets.
 */
object OnlineTranslateClient {

    data class BatchResult(
        val translations: List<String>,
        val detectedSourceLang: String?,
        val ok: Boolean,
        val errorMessage: String? = null
    )

    private const val MAX_CACHE_ENTRIES = 8000
    private const val MAX_CONCURRENT_CHUNKS = 3
    private const val CHUNK_HARD_TIMEOUT_MS = 7_500L

    private val cacheLock = Any()
    private val cache = object : LinkedHashMap<String, String>(512, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean {
            return size > MAX_CACHE_ENTRIES
        }
    }

    private fun getCached(key: String): String? = synchronized(cacheLock) { cache[key] }
    private fun putCached(key: String, value: String) = synchronized(cacheLock) { cache[key] = value }

    fun normalizeApiCode(code: String): String {
        val c = code.trim().lowercase(Locale.ROOT)
        return when (c) {
            "", "auto" -> "auto"
            "zh-hans", "zh-cn", "zh" -> "zh-CN"
            "zh-hant", "zh-tw", "zh-hk" -> "zh-TW"
            "he", "iw" -> "iw"
            "fil", "tl" -> "tl"
            "nb", "no" -> "no"
            "in", "id" -> "id"
            else -> c.substringBefore("_")
        }
    }

    fun normalizeDisplayCode(returnedCode: String?): String? {
        val c = returnedCode?.trim()?.lowercase(Locale.ROOT)?.ifBlank { null } ?: return null
        return when (c) {
            "zh-cn", "zh-hans" -> "zh-Hans"
            "zh-tw", "zh-hant" -> "zh-Hant"
            "iw" -> "he"
            else -> c
        }
    }

    suspend fun translateBatch(
        segments: List<String>,
        fromLang: String,
        toLang: String,
        providerId: String = OnlineTranslateProvider.AUTO.id,
        docLangHint: String? = null,
    ): BatchResult = withContext(Dispatchers.IO) {
        if (segments.isEmpty()) {
            return@withContext BatchResult(emptyList(), null, ok = true)
        }

        val provider = OnlineTranslateProvider.fromId(providerId)
        val sl = normalizeApiCode(fromLang)
        val tl = normalizeApiCode(toLang).let { if (it == "auto") "en" else it }
        val startedMs = System.currentTimeMillis()

        val out = MutableList(segments.size) { segments[it] }
        val uncachedIndices = mutableListOf<Int>()
        for (i in segments.indices) {
            val s = segments[i]
            if (s.isBlank()) continue
            val cached = getCached("${provider.id}|$sl|$tl|$s")
            if (cached != null) {
                out[i] = cached
            } else {
                uncachedIndices.add(i)
            }
        }

        if (uncachedIndices.isEmpty()) {
            return@withContext BatchResult(out, null, ok = true)
        }

        val maxChunkChars = when (provider) {
            OnlineTranslateProvider.MICROSOFT -> 2800
            OnlineTranslateProvider.GOOGLE, OnlineTranslateProvider.AUTO -> 1800
            OnlineTranslateProvider.LINGVA, OnlineTranslateProvider.MYMEMORY -> 900
        }
        val maxChunkCount = when (provider) {
            OnlineTranslateProvider.MICROSOFT -> 16
            OnlineTranslateProvider.GOOGLE, OnlineTranslateProvider.AUTO -> 12
            OnlineTranslateProvider.LINGVA, OnlineTranslateProvider.MYMEMORY -> 6
        }

        val chunks = mutableListOf<List<Int>>()
        var current = mutableListOf<Int>()
        var currentChars = 0
        for (idx in uncachedIndices) {
            val len = segments[idx].length + 8
            if (current.isNotEmpty() && (currentChars + len > maxChunkChars || current.size >= maxChunkCount)) {
                chunks.add(current)
                current = mutableListOf()
                currentChars = 0
            }
            current.add(idx)
            currentChars += len
        }
        if (current.isNotEmpty()) chunks.add(current)

        val sem = Semaphore(MAX_CONCURRENT_CHUNKS)
        val chunkResults = coroutineScope {
            chunks.map { chunkIndices ->
                async {
                    sem.withPermit {
                        val texts = chunkIndices.map { segments[it] }
                        val res = withTimeoutOrNull(CHUNK_HARD_TIMEOUT_MS) {
                            executeChunkForProvider(texts, sl, tl, provider, docLangHint)
                        } ?: BatchResult(texts, null, ok = false, errorMessage = "Translation timed out")
                        chunkIndices to res
                    }
                }
            }.awaitAll()
        }

        var detectedLang: String? = null
        var anySuccess = false
        var lastError: String? = null

        for ((chunkIndices, res) in chunkResults) {
            if (res.ok && res.translations.size == chunkIndices.size) {
                anySuccess = true
                if (detectedLang == null && !res.detectedSourceLang.isNullOrBlank()) {
                    detectedLang = res.detectedSourceLang
                }
                for (j in chunkIndices.indices) {
                    val originalIdx = chunkIndices[j]
                    val tr = res.translations[j]
                    out[originalIdx] = tr
                    if (tr.isNotBlank()) {
                        putCached("${provider.id}|$sl|$tl|${segments[originalIdx]}", tr)
                    }
                }
            } else {
                lastError = res.errorMessage ?: "Translation service unavailable"
            }
        }

        val elapsedMs = System.currentTimeMillis() - startedMs
        if (!anySuccess && uncachedIndices.isNotEmpty()) {
            UHLog.w("translate_online", "Batch failed [${provider.id}] (${uncachedIndices.size} segs, ${elapsedMs}ms): $lastError")
            return@withContext BatchResult(
                translations = out,
                detectedSourceLang = normalizeDisplayCode(detectedLang),
                ok = false,
                errorMessage = lastError ?: "Could not reach translation engine"
            )
        }

        UHLog.d("translate_online", "Batch ok [${provider.id}] (${uncachedIndices.size} segs, ${elapsedMs}ms)")
        BatchResult(
            translations = out,
            detectedSourceLang = normalizeDisplayCode(detectedLang),
            ok = true
        )
    }

    private suspend fun executeChunkForProvider(
        texts: List<String>,
        sl: String,
        tl: String,
        provider: OnlineTranslateProvider,
        docLangHint: String?,
    ): BatchResult {
        return when (provider) {
            OnlineTranslateProvider.GOOGLE -> {
                val first = OnlineTranslateProviders.translateEngine1(texts, sl, tl)
                if (first.ok) return first
                delay(120L)
                OnlineTranslateProviders.translateEngine1(texts, sl, tl, bypassCooldown = true)
            }

            OnlineTranslateProvider.MICROSOFT -> {
                val first = OnlineTranslateProviders.translateEngine2(texts, sl, tl)
                if (first.ok) return first
                delay(120L)
                OnlineTranslateProviders.translateEngine2(texts, sl, tl, bypassCooldown = true)
            }

            OnlineTranslateProvider.LINGVA -> {
                val first = OnlineTranslateProviders.translateEngine3(texts, sl, tl)
                if (first.ok) return first
                delay(120L)
                OnlineTranslateProviders.translateEngine3(texts, sl, tl, bypassCooldown = true)
            }

            OnlineTranslateProvider.MYMEMORY -> {
                val first = OnlineTranslateProviders.translateEngine4(texts, sl, tl, docLangHint)
                if (first.ok) return first
                delay(120L)
                OnlineTranslateProviders.translateEngine4(texts, sl, tl, docLangHint, bypassCooldown = true)
            }

            OnlineTranslateProvider.AUTO -> {
                executeAutoFailover(texts, sl, tl, docLangHint)
            }
        }
    }

    private suspend fun executeAutoFailover(
        texts: List<String>,
        sl: String,
        tl: String,
        docLangHint: String?,
    ): BatchResult {
        // Tier 1: Cloud Engine 1 (fast native JSON array batch)
        val e1 = OnlineTranslateProviders.translateEngine1(texts, sl, tl)
        if (e1.ok) return e1

        // Tier 2: Cloud Engine 2 (structured JSON neural batch)
        val e2 = OnlineTranslateProviders.translateEngine2(texts, sl, tl)
        if (e2.ok) return e2

        // Tier 3: Cloud Engine 3 (open proxy cluster)
        val e3 = OnlineTranslateProviders.translateEngine3(texts, sl, tl)
        if (e3.ok) return e3

        // Tier 4: Cloud Engine 4 (community translation memory)
        val e4 = OnlineTranslateProviders.translateEngine4(texts, sl, tl, docLangHint)
        if (e4.ok) return e4

        return BatchResult(
            translations = texts,
            detectedSourceLang = null,
            ok = false,
            errorMessage = e1.errorMessage ?: e2.errorMessage ?: e3.errorMessage ?: e4.errorMessage ?: "All engines unreachable"
        )
    }
}

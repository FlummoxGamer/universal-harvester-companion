package app.harvester.companion.browser.translate

import app.harvester.companion.browser.translate.OnlineTranslateClient.BatchResult
import app.harvester.companion.core.network.UhHttpClient
import java.io.IOException
import java.net.URLEncoder
import java.util.Collections
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

// --- Section: OnlineTranslateProviders ---

/**
 * Provider facade routing paced multi-endpoint cloud translation with automatic failover.
 */
internal object OnlineTranslateProviders {

    suspend fun executePrimaryBatch(
        texts: List<String>,
        sl: String,
        tl: String,
        sessionId: Long = 0L,
        skipIfAllInCooldown: Boolean = false,
    ): BatchResult = PrimaryCloudTranslateTransport.executeBatch(texts, sl, tl, sessionId, skipIfAllInCooldown)

    suspend fun executeSecondaryBatch(
        texts: List<String>,
        sl: String,
        tl: String,
        sessionId: Long = 0L,
    ): BatchResult = SecondaryCloudTranslateTransport.executeBatch(texts, sl, tl, sessionId)
}

// --- Section: OnlineTranslatePacer ---

/**
 * Enforces per-host request spacing and exponential rate-limit backoff so online translation
 * never bursts concurrent calls into HTTP 429/403 throttling.
 */
internal object OnlineTranslatePacer {

    private const val BASE_COOLDOWN_MS = 12_000L
    private const val MAX_COOLDOWN_MS = 45_000L

    private val hostLocks = ConcurrentHashMap<String, Any>()
    private val nextAllowedAtMs = ConcurrentHashMap<String, Long>()
    private val cooldownUntilMs = ConcurrentHashMap<String, Long>()
    private val consecutiveFailures = ConcurrentHashMap<String, AtomicInteger>()

    fun isAvailable(hostKey: String): Boolean {
        val until = cooldownUntilMs[hostKey] ?: return true
        if (System.currentTimeMillis() >= until) {
            cooldownUntilMs.remove(hostKey)
            return true
        }
        return false
    }

    suspend fun awaitSlot(hostKey: String, sessionId: Long, minSpacingMs: Long = 120L) {
        if (!OnlineTranslateCallRegistry.isSessionActive(sessionId)) {
            throw CancellationException("Translation cancelled")
        }
        val lock = hostLocks.computeIfAbsent(hostKey) { Any() }
        val waitMs = synchronized(lock) {
            val now = System.currentTimeMillis()
            val scheduled = maxOf(now, nextAllowedAtMs[hostKey] ?: now)
            nextAllowedAtMs[hostKey] = scheduled + minSpacingMs
            (scheduled - now).coerceAtLeast(0L)
        }
        if (waitMs > 0L) {
            delay(waitMs)
            if (!OnlineTranslateCallRegistry.isSessionActive(sessionId)) {
                throw CancellationException("Translation cancelled")
            }
        }
    }

    fun recordSuccess(hostKey: String) {
        consecutiveFailures[hostKey]?.set(0)
        cooldownUntilMs.remove(hostKey)
    }

    fun recordFailure(hostKey: String, httpCode: Int = 0, retryAfterSec: Long? = null) {
        val strikes = consecutiveFailures.computeIfAbsent(hostKey) { AtomicInteger(0) }.incrementAndGet()
        val cooldown = when {
            retryAfterSec != null && retryAfterSec > 0L ->
                (retryAfterSec * 1000L).coerceIn(5_000L, MAX_COOLDOWN_MS)
            httpCode == 429 || httpCode == 403 ->
                (BASE_COOLDOWN_MS * strikes.coerceAtMost(4)).coerceAtMost(MAX_COOLDOWN_MS)
            httpCode >= 500 || httpCode == 0 ->
                (BASE_COOLDOWN_MS * strikes.coerceAtMost(3)).coerceAtMost(30_000L)
            else -> 6_000L
        }
        cooldownUntilMs[hostKey] = System.currentTimeMillis() + cooldown
    }

    fun parseRetryAfterSeconds(headerValue: String?): Long? {
        val trimmed = headerValue?.trim() ?: return null
        return trimmed.toLongOrNull()?.coerceIn(1L, 60L)
    }
}

// --- Section: OnlineTranslateCore ---

/**
 * Shared transport configuration, LRU translation cache, and language code normalization
 * for [OnlineTranslateClient].
 */
internal object OnlineTranslateCore {

    const val MAX_CACHE_ENTRIES = 8000
    const val MAX_CONCURRENT_CHUNKS = 3
    const val CHUNK_HARD_TIMEOUT_MS = 11_000L

    const val MOBILE_UA =
        "Mozilla/5.0 (Linux; Android 15; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/136.0.0.0 Mobile Safari/537.36"
    const val CHROME_DESKTOP_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/136.0.0.0 Safari/537.36"

    val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaTypeOrNull()

    val httpClient: OkHttpClient by lazy {
        UhHttpClient.client.newBuilder()
            .connectTimeout(3500, TimeUnit.MILLISECONDS)
            .readTimeout(7000, TimeUnit.MILLISECONDS)
            .writeTimeout(3500, TimeUnit.MILLISECONDS)
            .callTimeout(9500, TimeUnit.MILLISECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    private val cacheLock = Any()
    private val cache = object : LinkedHashMap<String, String>(512, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean {
            return size > MAX_CACHE_ENTRIES
        }
    }

    fun getCached(providerId: String, sl: String, tl: String, text: String): String? =
        synchronized(cacheLock) {
            cache["$providerId|$sl|$tl|$text"] ?: cache["any|$sl|$tl|$text"]
        }

    fun putCached(providerId: String, sl: String, tl: String, text: String, value: String) =
        synchronized(cacheLock) {
            cache["$providerId|$sl|$tl|$text"] = value
            cache["any|$sl|$tl|$text"] = value
        }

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

    fun toCompactLang(code: String): String {
        val c = code.trim().lowercase(Locale.ROOT)
        return when (c) {
            "", "auto" -> ""
            "zh-hans", "zh-cn", "zh", "zh-hant", "zh-tw", "zh-hk" -> "zh"
            "iw", "he" -> "he"
            "fil", "tl" -> "tl"
            "no", "nb" -> "no"
            "in", "id" -> "id"
            else -> c.substringBefore("-").substringBefore("_")
        }
    }

    fun encodeParam(value: String): String =
        runCatching { URLEncoder.encode(value, "UTF-8") }.getOrDefault(value)
}

// --- Section: OnlineTranslateCallRegistry ---

/**
 * Tracks active translation session IDs, coroutine jobs, in-flight OkHttp calls, and
 * per-session failure diagnostics so timeouts/cancels abort sockets in <1ms and report exact causes.
 */
internal object OnlineTranslateCallRegistry {

    private val latestSessionId = AtomicLong(0L)
    private val cancelledSessions: MutableSet<Long> = Collections.newSetFromMap(ConcurrentHashMap())
    private val callsBySession = ConcurrentHashMap<Long, MutableSet<Call>>()
    private val jobsBySession = ConcurrentHashMap<Long, MutableSet<Job>>()
    private val lastDiagnosticBySession = ConcurrentHashMap<Long, String>()

    fun beginSession(): Long {
        val next = latestSessionId.incrementAndGet()
        lastDiagnosticBySession.remove(next)
        cancelAllExcept(next)
        return next
    }

    fun currentSessionId(): Long = latestSessionId.get()

    fun isSessionActive(sessionId: Long): Boolean {
        if (sessionId <= 0L) return true
        return sessionId >= latestSessionId.get() && sessionId !in cancelledSessions
    }

    fun recordDiagnostic(sessionId: Long, cause: String?) {
        val clean = cause?.trim()?.ifBlank { null } ?: return
        val targetId = if (sessionId > 0L) sessionId else latestSessionId.get()
        if (targetId <= 0L) return
        lastDiagnosticBySession[targetId] = clean.take(96)
        if (lastDiagnosticBySession.size > 32) {
            val cutoff = targetId - 8L
            lastDiagnosticBySession.keys.removeIf { it < cutoff }
        }
    }

    fun getLastDiagnostic(sessionId: Long): String? {
        val targetId = if (sessionId > 0L) sessionId else latestSessionId.get()
        if (targetId <= 0L) return null
        return lastDiagnosticBySession[targetId]
    }

    fun registerJob(sessionId: Long, job: Job) {
        if (sessionId <= 0L) return
        if (!isSessionActive(sessionId)) {
            job.cancel()
            return
        }
        val bucket = jobsBySession.getOrPut(sessionId) {
            Collections.newSetFromMap(ConcurrentHashMap())
        }
        bucket.add(job)
        job.invokeOnCompletion { bucket.remove(job) }
    }

    fun cancelSession(sessionId: Long) {
        if (sessionId > 0L) {
            cancelledSessions.add(sessionId)
            abortSessionResources(sessionId)
        }
        if (sessionId == latestSessionId.get()) {
            latestSessionId.incrementAndGet()
        }
    }

    fun cancelAllActive() {
        val active = latestSessionId.incrementAndGet()
        for (sid in callsBySession.keys.toList()) {
            if (sid < active) {
                cancelledSessions.add(sid)
                abortSessionResources(sid)
            }
        }
        for (sid in jobsBySession.keys.toList()) {
            if (sid < active) {
                cancelledSessions.add(sid)
                abortSessionResources(sid)
            }
        }
    }

    private fun cancelAllExcept(keepSessionId: Long) {
        for (sid in (callsBySession.keys + jobsBySession.keys).distinct()) {
            if (sid < keepSessionId) {
                cancelledSessions.add(sid)
                abortSessionResources(sid)
            }
        }
        while (cancelledSessions.size > 64) {
            val oldest = cancelledSessions.minOrNull() ?: break
            cancelledSessions.remove(oldest)
        }
    }

    private fun abortSessionResources(sessionId: Long) {
        callsBySession.remove(sessionId)?.forEach { call ->
            runCatching { call.cancel() }
        }
        jobsBySession.remove(sessionId)?.forEach { job ->
            runCatching { job.cancel() }
        }
    }

    suspend fun <T> executeCancellable(
        sessionId: Long,
        client: OkHttpClient,
        request: Request,
        block: (Response) -> T,
    ): T {
        if (!isSessionActive(sessionId)) {
            throw CancellationException("Translation cancelled")
        }
        val call = client.newCall(request)
        val bucket = if (sessionId > 0L) {
            callsBySession.getOrPut(sessionId) {
                Collections.newSetFromMap(ConcurrentHashMap())
            }.also { it.add(call) }
        } else null

        if (!isSessionActive(sessionId)) {
            bucket?.remove(call)
            runCatching { call.cancel() }
            throw CancellationException("Translation cancelled")
        }

        return suspendCancellableCoroutine { cont ->
            cont.invokeOnCancellation {
                bucket?.remove(call)
                runCatching { call.cancel() }
            }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    bucket?.remove(call)
                    if (!cont.isActive) return
                    if (call.isCanceled() || !isSessionActive(sessionId)) {
                        cont.resumeWithException(CancellationException("Translation cancelled"))
                    } else {
                        cont.resumeWithException(e)
                    }
                }

                override fun onResponse(call: Call, response: Response) {
                    bucket?.remove(call)
                    try {
                        response.use { resp ->
                            if (!cont.isActive || !isSessionActive(sessionId)) {
                                if (cont.isActive) {
                                    cont.resumeWithException(CancellationException("Translation cancelled"))
                                }
                                return
                            }
                            val parsed = block(resp)
                            if (cont.isActive) {
                                cont.resumeWith(Result.success(parsed))
                            }
                        }
                    } catch (ce: CancellationException) {
                        if (cont.isActive) cont.resumeWithException(ce)
                    } catch (t: Throwable) {
                        if (cont.isActive) cont.resumeWithException(t)
                    }
                }
            })
        }
    }
}

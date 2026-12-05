package app.harvester.companion.browser.translate

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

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

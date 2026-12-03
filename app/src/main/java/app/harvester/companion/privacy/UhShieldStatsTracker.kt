package app.harvester.companion.privacy

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Tracks lifetime & per-host shield block counters, engine ETP deltas,
 * throttled disk persistence, and the bounded per-host request inspector log.
 */
internal class UhShieldStatsTracker(
    private val onLifetimeStatsUpdated: (ShieldStatsSnapshot) -> Unit,
    private val onTabHostCleared: (String) -> Unit,
) {
    companion object {
        private const val AD_TIME_SAVED_MS = 85L
        private const val TRACKER_TIME_SAVED_MS = 45L
    }

    private val hostStatsMap = ConcurrentHashMap<String, ShieldStatsSnapshot>()
    private val _hostStatsTick = MutableStateFlow(0L)
    val hostStatsTick: StateFlow<Long> = _hostStatsTick.asStateFlow()

    private val lastGeckoEtpByTab = ConcurrentHashMap<String, Pair<String, Int>>()

    private val requestLogByHost = ConcurrentHashMap<String, ArrayDeque<RequestLogEntry>>()
    private val _requestLogTick = MutableStateFlow(0L)
    val requestLogTick: StateFlow<Long> = _requestLogTick.asStateFlow()
    private val requestLogSeq = AtomicLong(1L)

    private val lifetimeAds = AtomicLong(0L)
    private val lifetimeTrackers = AtomicLong(0L)
    private val lifetimeSavedMs = AtomicLong(0L)
    private val lastStatsFlushMs = AtomicLong(0L)

    fun seedLifetime(ads: Long, trackers: Long, savedMs: Long) {
        lifetimeAds.set(ads)
        lifetimeTrackers.set(trackers)
        lifetimeSavedMs.set(savedMs)
    }

    fun recordRequestLogBatch(entries: List<RequestLogEntry>) {
        if (entries.isEmpty()) return
        for (raw in entries) {
            val host = UhShieldUrlCleaner.normalizeHost(raw.pageHost)
            if (host.isBlank() || raw.reqHost.isBlank()) continue
            val entry = raw.copy(
                id = requestLogSeq.getAndIncrement(),
                pageHost = host,
                timestampMs = if (raw.timestampMs > 0L) raw.timestampMs else System.currentTimeMillis(),
            )
            val deque = requestLogByHost.computeIfAbsent(host) { ArrayDeque(64) }
            synchronized(deque) {
                if (deque.size >= 150) deque.removeFirst()
                deque.addLast(entry)
            }
        }
        if (requestLogByHost.size > 40) {
            val firstKey = requestLogByHost.keys.firstOrNull()
            if (firstKey != null) requestLogByHost.remove(firstKey)
        }
        _requestLogTick.value = System.nanoTime()
    }

    fun getRequestLogForHost(urlOrHost: String): List<RequestLogEntry> {
        val host = UhShieldUrlCleaner.normalizeHost(urlOrHost)
        if (host.isBlank()) return emptyList()
        val deque = requestLogByHost[host] ?: return emptyList()
        return synchronized(deque) { deque.toList().asReversed() }
    }

    fun clearRequestLogForHost(urlOrHost: String) {
        val host = UhShieldUrlCleaner.normalizeHost(urlOrHost)
        if (host.isNotBlank() && requestLogByHost.remove(host) != null) {
            _requestLogTick.value = System.nanoTime()
        }
    }

    fun getHostStats(urlOrHost: String): ShieldStatsSnapshot {
        val host = UhShieldUrlCleaner.normalizeHost(urlOrHost)
        if (host.isBlank()) return ShieldStatsSnapshot()
        return hostStatsMap[host] ?: ShieldStatsSnapshot()
    }

    fun resetHostStats(urlOrHost: String) {
        val host = UhShieldUrlCleaner.normalizeHost(urlOrHost)
        if (host.isNotBlank()) {
            hostStatsMap.remove(host)
            _hostStatsTick.value = System.nanoTime()
        }
    }

    fun onTabNavigated(tabId: String, newUrl: String) {
        val newHost = UhShieldUrlCleaner.normalizeHost(newUrl)
        val prev = lastGeckoEtpByTab[tabId]
        if (prev == null || prev.first != newHost) {
            if (newHost.isNotBlank()) {
                // Seed -1 sentinel so stale pre-navigation ETP counts are never double-counted.
                lastGeckoEtpByTab[tabId] = newHost to -1
                hostStatsMap.remove(newHost)
                requestLogByHost.remove(newHost)
                onTabHostCleared(newHost)
                _hostStatsTick.value = System.nanoTime()
                _requestLogTick.value = System.nanoTime()
            } else {
                lastGeckoEtpByTab.remove(tabId)
            }
        }
    }

    fun recordGeckoEtpTrackers(
        ctx: Context?,
        tabId: String,
        pageUrl: String,
        currentGeckoCount: Int,
        isLoading: Boolean = false,
    ) {
        val host = UhShieldUrlCleaner.normalizeHost(pageUrl)
        if (host.isBlank() || currentGeckoCount < 0) return
        val prev = lastGeckoEtpByTab[tabId]
        if (prev == null || prev.first != host) {
            lastGeckoEtpByTab[tabId] = host to currentGeckoCount
            return
        }
        val prevCount = prev.second
        if (prevCount < 0) {
            if (currentGeckoCount == 0 || !isLoading) {
                lastGeckoEtpByTab[tabId] = host to currentGeckoCount
                if (!isLoading && currentGeckoCount in 1..25) {
                    recordBlockedEvent(ctx, host, isTracker = true, count = currentGeckoCount)
                }
            }
            return
        }
        lastGeckoEtpByTab[tabId] = host to currentGeckoCount
        val delta = (currentGeckoCount - prevCount).coerceAtMost(12)
        if (delta > 0) {
            recordBlockedEvent(ctx, host, isTracker = true, count = delta)
        }
    }

    fun recordBlockedEvent(ctx: Context?, pageHost: String, isTracker: Boolean, count: Int = 1) {
        if (count <= 0) return
        val adDelta = if (!isTracker) count.toLong() else 0L
        val trackerDelta = if (isTracker) count.toLong() else 0L
        val timeDelta = adDelta * AD_TIME_SAVED_MS + trackerDelta * TRACKER_TIME_SAVED_MS

        val newAds = lifetimeAds.addAndGet(adDelta)
        val newTrackers = lifetimeTrackers.addAndGet(trackerDelta)
        val newSaved = lifetimeSavedMs.addAndGet(timeDelta)

        val cleanHost = UhShieldUrlCleaner.normalizeHost(pageHost)
        if (cleanHost.isNotBlank()) {
            hostStatsMap.compute(cleanHost) { _, existing ->
                val cur = existing ?: ShieldStatsSnapshot()
                cur.copy(
                    adsBlocked = cur.adsBlocked + adDelta,
                    trackersBlocked = cur.trackersBlocked + trackerDelta,
                    estimatedTimeSavedMs = cur.estimatedTimeSavedMs + timeDelta,
                )
            }
            _hostStatsTick.value = System.nanoTime()
        }

        onLifetimeStatsUpdated(ShieldStatsSnapshot(newAds, newTrackers, newSaved))

        val now = System.currentTimeMillis()
        val prev = lastStatsFlushMs.get()
        if (now - prev > 2000L && lastStatsFlushMs.compareAndSet(prev, now)) {
            ctx?.let {
                UhShieldStorage.prefs(it).edit()
                    .putLong(UhShieldStorage.KEY_STATS_ADS, newAds)
                    .putLong(UhShieldStorage.KEY_STATS_TRACKERS, newTrackers)
                    .putLong(UhShieldStorage.KEY_STATS_SAVED_MS, newSaved)
                    .apply()
            }
        }
    }

    fun resetLifetimeStats(ctx: Context) {
        lifetimeAds.set(0L)
        lifetimeTrackers.set(0L)
        lifetimeSavedMs.set(0L)
        hostStatsMap.clear()
        lastGeckoEtpByTab.clear()
        UhShieldStorage.prefs(ctx).edit()
            .putLong(UhShieldStorage.KEY_STATS_ADS, 0L)
            .putLong(UhShieldStorage.KEY_STATS_TRACKERS, 0L)
            .putLong(UhShieldStorage.KEY_STATS_SAVED_MS, 0L)
            .apply()
        onLifetimeStatsUpdated(ShieldStatsSnapshot())
        _hostStatsTick.value = System.nanoTime()
    }
}

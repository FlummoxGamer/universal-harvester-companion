package app.harvester.companion.browser.translate

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Tracks active translation session IDs, coroutine jobs, and in-flight OkHttp calls
 * so cancelling a translation immediately aborts every network socket and prevents stale results.
 */
internal object OnlineTranslateCallRegistry {

    private val latestSessionId = AtomicLong(0L)
    private val cancelledSessions: MutableSet<Long> = Collections.newSetFromMap(ConcurrentHashMap())
    private val callsBySession = ConcurrentHashMap<Long, MutableSet<Call>>()
    private val jobsBySession = ConcurrentHashMap<Long, MutableSet<Job>>()

    fun beginSession(): Long {
        val next = latestSessionId.incrementAndGet()
        cancelAllExcept(next)
        return next
    }

    fun currentSessionId(): Long = latestSessionId.get()

    fun isSessionActive(sessionId: Long): Boolean {
        if (sessionId <= 0L) return true
        return sessionId >= latestSessionId.get() && sessionId !in cancelledSessions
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

    inline fun <T> executeCancellable(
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
            call.cancel()
            throw CancellationException("Translation cancelled")
        }

        return try {
            call.execute().use { resp ->
                if (!isSessionActive(sessionId)) {
                    throw CancellationException("Translation cancelled")
                }
                block(resp)
            }
        } catch (e: IOException) {
            if (call.isCanceled() || !isSessionActive(sessionId)) {
                throw CancellationException("Translation cancelled")
            }
            throw e
        } finally {
            bucket?.remove(call)
        }
    }
}

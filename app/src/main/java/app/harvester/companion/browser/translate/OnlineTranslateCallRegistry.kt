package app.harvester.companion.browser.translate

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resumeWithException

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

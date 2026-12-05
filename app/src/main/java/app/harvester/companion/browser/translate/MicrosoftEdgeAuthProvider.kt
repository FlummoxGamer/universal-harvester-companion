package app.harvester.companion.browser.translate

import android.util.Base64
import app.harvester.companion.UHLog
import kotlinx.coroutines.CancellationException
import okhttp3.Request
import org.json.JSONObject

/**
 * Manages Microsoft Edge Translator JWT acquisition with clean Edge headers and real JWT `exp` decoding.
 */
internal object MicrosoftEdgeAuthProvider {

    private const val EDGE_AUTH_URL = "https://edge.microsoft.com/translate/auth"
    const val EDGE_HOST_KEY = "ms_edge"

    private val tokenLock = Any()

    @Volatile
    private var cachedToken: String? = null

    @Volatile
    private var expiresAtMs: Long = 0L

    fun getToken(forceRefresh: Boolean, sessionId: Long): String? {
        val now = System.currentTimeMillis()
        if (!forceRefresh) {
            val existing = cachedToken
            if (!existing.isNullOrBlank() && now < expiresAtMs) return existing
        }

        synchronized(tokenLock) {
            val recheckNow = System.currentTimeMillis()
            val existing = cachedToken
            if (!forceRefresh && !existing.isNullOrBlank() && recheckNow < expiresAtMs) {
                return existing
            }
            if (!OnlineTranslateCallRegistry.isSessionActive(sessionId)) {
                throw CancellationException("Translation cancelled")
            }

            return try {
                val req = Request.Builder()
                    .url(EDGE_AUTH_URL)
                    .get()
                    .header("User-Agent", OnlineTranslateCore.EDGE_DESKTOP_UA)
                    .header("Accept", "*/*")
                    .build()

                OnlineTranslateCallRegistry.executeCancellable(sessionId, OnlineTranslateCore.httpClient, req) { resp ->
                    if (!resp.isSuccessful) {
                        val retryAfter = OnlineTranslatePacer.parseRetryAfterSeconds(resp.header("Retry-After"))
                        OnlineTranslatePacer.recordFailure(EDGE_HOST_KEY, resp.code, retryAfter)
                        return@executeCancellable null
                    }
                    val token = resp.body?.string()?.trim().orEmpty()
                    if (token.count { it == '.' } == 2 && token.length > 40) {
                        cachedToken = token
                        expiresAtMs = decodeJwtExpiryMs(token)
                        token
                    } else {
                        OnlineTranslatePacer.recordFailure(EDGE_HOST_KEY, resp.code)
                        null
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                UHLog.w("translate_online", "Edge auth fetch failed: ${e.message}")
                OnlineTranslatePacer.recordFailure(EDGE_HOST_KEY, httpCode = 0)
                null
            }
        }
    }

    fun invalidateToken() {
        synchronized(tokenLock) {
            cachedToken = null
            expiresAtMs = 0L
        }
    }

    private fun decodeJwtExpiryMs(jwt: String): Long {
        val fallbackMs = System.currentTimeMillis() + 420_000L
        return try {
            val parts = jwt.split('.')
            if (parts.size < 2) return fallbackMs
            val decoded = Base64.decode(parts[1], Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
            val payload = JSONObject(String(decoded, Charsets.UTF_8))
            val expSec = payload.optLong("exp", 0L)
            if (expSec <= 0L) return fallbackMs
            val safeExpiryMs = (expSec - 45L) * 1000L
            maxOf(System.currentTimeMillis() + 60_000L, safeExpiryMs)
        } catch (_: Exception) {
            fallbackMs
        }
    }
}

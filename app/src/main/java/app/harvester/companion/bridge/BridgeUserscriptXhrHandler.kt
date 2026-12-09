package app.harvester.companion.bridge

import android.content.Context
import android.util.Base64
import app.harvester.companion.core.network.UhHttpClient
import app.harvester.companion.userscript.UserscriptLogLevel
import app.harvester.companion.userscript.UserscriptLogStore
import app.harvester.companion.userscript.UserscriptSecurityGuard
import app.harvester.companion.userscript.UserscriptSettingsStore
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit

/**
 * Executes @connect-guarded cross-origin GM_xmlhttpRequest calls for [BridgeUserscriptDelegate].
 */
internal object BridgeUserscriptXhrHandler {

    fun execute(ctx: Context, params: JSONObject): JSONObject {
        val script = params.optString("script", "userscript")
        val url = params.optString("url")
        val pageUrl = params.optString("pageUrl")
        val method = params.optString("method", "GET").uppercase()
        val headersJson = params.optString("headers")
        val data = params.optString("data")
        val dataBase64 = params.optString("dataBase64")
        val responseType = params.optString("responseType", "text").lowercase()
        val overrideMimeType = params.optString("overrideMimeType")
        val anonymous = params.optBoolean("anonymous", false)
        val explicitCookie = params.optString("cookie")
        val basicUser = params.optString("user")
        val basicPass = params.optString("password")
        val timeoutMs = params.optLong("timeout", 0L).coerceIn(0L, 60_000L)

        val connectsArr = params.optJSONArray("connects")
        val connects = buildList {
            if (connectsArr != null) {
                for (i in 0 until connectsArr.length()) {
                    val c = connectsArr.optString(i).trim()
                    if (c.isNotEmpty()) add(c)
                }
            }
            val cfg = UserscriptSettingsStore.getScript(ctx, script)
            addAll(cfg.customConnects)
        }.distinct()

        val out = JSONObject()
        if (url.isBlank()) {
            out.put("error", "Blank URL")
            return out
        }
        val strictConnect = UserscriptSettingsStore.getGlobal(ctx).strictConnectEnforcement
        if (!UserscriptSecurityGuard.isAllowedByConnect(url, pageUrl, connects, strictMode = strictConnect)) {
            val reason = if (strictConnect && connects.isEmpty()) {
                "Blocked undeclared cross-site request (Strict @connect): $url"
            } else {
                "Blocked by @connect / security guard: $url"
            }
            UserscriptLogStore.record(script, UserscriptLogLevel.WARN, reason, pageUrl)
            out.put("error", reason)
            return out
        }

        return try {
            val builder = Request.Builder().url(url)
            var explicitContentType: String? = null
            var hasAuthHeader = false
            var hasCookieHeader = false
            if (headersJson.isNotBlank()) {
                val hdrs = JSONObject(headersJson)
                for (k in hdrs.keys()) {
                    val v = hdrs.optString(k)
                    if (k.equals("Content-Type", ignoreCase = true)) explicitContentType = v
                    if (k.equals("Authorization", ignoreCase = true)) hasAuthHeader = true
                    if (k.equals("Cookie", ignoreCase = true)) hasCookieHeader = true
                    builder.header(k, v)
                }
            }
            if (!hasAuthHeader && (basicUser.isNotEmpty() || basicPass.isNotEmpty())) {
                val creds = Base64.encodeToString("$basicUser:$basicPass".toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
                builder.header("Authorization", "Basic $creds")
            }
            if (!anonymous && !hasCookieHeader && explicitCookie.isNotBlank()) {
                builder.header("Cookie", explicitCookie)
            }
            if (method in listOf("POST", "PUT", "PATCH", "DELETE")) {
                val mediaType = (explicitContentType ?: "application/x-www-form-urlencoded; charset=utf-8").toMediaTypeOrNull()
                val reqBytes = if (dataBase64.isNotBlank()) {
                    Base64.decode(dataBase64, Base64.DEFAULT)
                } else {
                    data.toByteArray(Charsets.UTF_8)
                }
                builder.method(method, reqBytes.toRequestBody(mediaType))
            } else {
                builder.method(method, null)
            }

            val client = if (timeoutMs > 0L) {
                UhHttpClient.client.newBuilder()
                    .callTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                    .readTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                    .build()
            } else {
                UhHttpClient.client
            }

            client.newCall(builder.build()).execute().use { resp ->
                val headersSb = StringBuilder()
                for (i in 0 until resp.headers.size) {
                    headersSb.append(resp.headers.name(i)).append(": ").append(resp.headers.value(i)).append("\r\n")
                }
                val contentType = overrideMimeType.ifBlank { resp.header("Content-Type").orEmpty() }
                out.put("status", resp.code)
                out.put("statusText", resp.message.ifBlank { resp.code.toString() })
                out.put("contentType", contentType)
                out.put("responseHeaders", headersSb.toString())
                out.put("finalUrl", resp.request.url.toString())

                if (responseType == "arraybuffer" || responseType == "blob") {
                    val bytes = resp.body?.bytes() ?: ByteArray(0)
                    if (bytes.size > UserscriptSecurityGuard.MAX_BLOB_BYTES) {
                        out.put("error", "Response exceeds 50 MB limit")
                    } else {
                        out.put("responseBase64", Base64.encodeToString(bytes, Base64.NO_WRAP))
                        out.put("responseText", "")
                    }
                } else {
                    out.put("responseText", resp.body?.string() ?: "")
                }
            }
            out
        } catch (_: SocketTimeoutException) {
            out.put("error", "Request timed out")
            out.put("timedOut", true)
            out
        } catch (e: Exception) {
            out.put("error", e.message ?: "Request failed")
            out
        }
    }
}

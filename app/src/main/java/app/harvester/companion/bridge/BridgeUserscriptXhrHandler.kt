package app.harvester.companion.bridge

import android.content.Context
import android.util.Base64
import app.harvester.companion.UserscriptManager
import app.harvester.companion.UserscriptStore
import app.harvester.companion.core.network.UhHttpClient
import app.harvester.companion.userscript.UserscriptLogLevel
import app.harvester.companion.userscript.UserscriptLogStore
import app.harvester.companion.userscript.UserscriptSecurityGuard
import app.harvester.companion.userscript.UserscriptSettingsStore
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit

/**
 * Executes @connect-guarded cross-origin GM_xmlhttpRequest calls for [BridgeUserscriptDelegate].
 * Resolves @connect rules natively from installed script storage, validates every redirect hop
 * against DNS and private-network rules, and enforces a streaming 50 MB response cap.
 */
internal object BridgeUserscriptXhrHandler {

    private const val MAX_REDIRECTS = 10
    private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)

    fun execute(ctx: Context, params: JSONObject): JSONObject {
        val script = params.optString("script", "").trim()
        val url = params.optString("url").trim()
        val pageUrl = params.optString("pageUrl")
        val isPrivate = params.optBoolean("isPrivate", false)
        val initialMethod = params.optString("method", "GET").uppercase()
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

        val out = JSONObject()
        if (url.isBlank()) {
            out.put("error", "Blank URL")
            return out
        }

        // Resolve script policy natively rather than trusting caller-supplied connects.
        val installed = resolveInstalledScript(ctx, script)
        if (installed == null || !UserscriptStore.isEnabled(ctx, installed.name)) {
            out.put("error", "Unknown or disabled userscript")
            return out
        }
        val scriptCfg = UserscriptSettingsStore.getScript(ctx, installed.name)
        val effectiveGrants = UserscriptSettingsStore.effectiveGrants(installed, scriptCfg)
            .map { it.trim().lowercase() }
        val enforcesGrants = effectiveGrants.isNotEmpty() && !(effectiveGrants.size == 1 && effectiveGrants.first() == "none")
        if (enforcesGrants && "gm_xmlhttprequest" !in effectiveGrants && "gm.xmlhttprequest" !in effectiveGrants) {
            out.put("error", "Permission denied: GM_xmlhttpRequest not granted")
            return out
        }
        val connects = UserscriptSettingsStore.effectiveConnects(installed, scriptCfg)
        val strictConnect = UserscriptSettingsStore.getGlobal(ctx).strictConnectEnforcement

        if (!UserscriptSecurityGuard.isAllowedByConnectWithDns(url, pageUrl, connects, strictMode = strictConnect)) {
            val reason = if (strictConnect && connects.isEmpty()) {
                "Blocked undeclared cross-site request (Strict @connect): $url"
            } else {
                "Blocked by @connect / security guard: $url"
            }
            if (!isPrivate) {
                UserscriptLogStore.record(installed.name, UserscriptLogLevel.WARN, reason, pageUrl)
            }
            out.put("error", reason)
            return out
        }

        return try {
            val clientBuilder = UhHttpClient.client.newBuilder()
                .followRedirects(false)
                .followSslRedirects(false)
            if (timeoutMs > 0L) {
                clientBuilder
                    .callTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                    .readTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            }
            val client = clientBuilder.build()

            val baseHeaders = linkedMapOf<String, String>()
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
                    baseHeaders[k] = v
                }
            }
            if (!hasAuthHeader && (basicUser.isNotEmpty() || basicPass.isNotEmpty())) {
                val creds = Base64.encodeToString("$basicUser:$basicPass".toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
                baseHeaders["Authorization"] = "Basic $creds"
            }
            if (!anonymous && !hasCookieHeader && explicitCookie.isNotBlank()) {
                baseHeaders["Cookie"] = explicitCookie
            }

            val initialReqBytes = if (initialMethod in listOf("POST", "PUT", "PATCH", "DELETE")) {
                if (dataBase64.isNotBlank()) Base64.decode(dataBase64, Base64.DEFAULT) else data.toByteArray(Charsets.UTF_8)
            } else {
                null
            }
            val initialMediaType = (explicitContentType ?: "application/x-www-form-urlencoded; charset=utf-8").toMediaTypeOrNull()

            var currentUrl = url
            var currentMethod = initialMethod
            var currentBodyBytes = initialReqBytes
            var currentHeaders = baseHeaders.toMutableMap()
            var redirectCount = 0

            while (true) {
                val reqBuilder = Request.Builder().url(currentUrl)
                for ((k, v) in currentHeaders) {
                    reqBuilder.header(k, v)
                }
                if (currentBodyBytes != null && currentMethod in listOf("POST", "PUT", "PATCH", "DELETE")) {
                    reqBuilder.method(currentMethod, currentBodyBytes.toRequestBody(initialMediaType))
                } else {
                    reqBuilder.method(currentMethod, null)
                }

                client.newCall(reqBuilder.build()).execute().use { resp ->
                    val location = resp.header("Location")?.trim()
                    if (resp.code in REDIRECT_CODES && !location.isNullOrBlank()) {
                        if (redirectCount >= MAX_REDIRECTS) {
                            out.put("error", "Too many redirects")
                            return out
                        }
                        val nextHttpUrl = resp.request.url.resolve(location)
                            ?: run {
                                out.put("error", "Invalid redirect URL")
                                return out
                            }
                        val nextUrlStr = nextHttpUrl.toString()
                        if (!UserscriptSecurityGuard.isAllowedByConnectWithDns(nextUrlStr, pageUrl, connects, strictMode = strictConnect)) {
                            val reason = "Blocked redirect by @connect / security guard: $nextUrlStr"
                            if (!isPrivate) {
                                UserscriptLogStore.record(installed.name, UserscriptLogLevel.WARN, reason, pageUrl)
                            }
                            out.put("error", reason)
                            return out
                        }
                        // Strip sensitive credentials when redirecting across origins.
                        val prevHttpUrl = resp.request.url
                        val sameOrigin = prevHttpUrl.scheme.equals(nextHttpUrl.scheme, ignoreCase = true) &&
                            prevHttpUrl.host.equals(nextHttpUrl.host, ignoreCase = true) &&
                            prevHttpUrl.port == nextHttpUrl.port
                        if (!sameOrigin) {
                            currentHeaders = currentHeaders.filterKeys {
                                !it.equals("Authorization", ignoreCase = true) &&
                                    !it.equals("Cookie", ignoreCase = true)
                            }.toMutableMap()
                        }
                        if (resp.code == 303 || ((resp.code == 301 || resp.code == 302) && currentMethod == "POST")) {
                            currentMethod = "GET"
                            currentBodyBytes = null
                            currentHeaders.keys.removeAll {
                                it.equals("Content-Type", ignoreCase = true) ||
                                    it.equals("Content-Length", ignoreCase = true)
                            }
                        }
                        currentUrl = nextUrlStr
                        redirectCount++
                        return@use
                    }

                    writeResponseToJson(resp, overrideMimeType, responseType, out)
                    return out
                }
            }
        } catch (_: SocketTimeoutException) {
            out.put("error", "Request timed out")
            out.put("timedOut", true)
            out
        } catch (e: Exception) {
            out.put("error", e.message ?: "Request failed")
            out
        }
    }

    private fun resolveInstalledScript(ctx: Context, scriptId: String): UserscriptManager.Script? {
        if (scriptId.isBlank()) return null
        return UserscriptManager.loadScript(ctx, scriptId)
            ?: UserscriptManager.loadScripts(ctx).firstOrNull {
                it.name == scriptId || it.displayName == scriptId
            }
    }

    private fun writeResponseToJson(
        resp: Response,
        overrideMimeType: String,
        responseType: String,
        out: JSONObject,
    ) {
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

        val body = resp.body
        val declaredLen = body?.contentLength() ?: -1L
        if (declaredLen > UserscriptSecurityGuard.MAX_BLOB_BYTES) {
            out.put("error", "Response exceeds 50 MB limit")
            return
        }

        val rawBytes = readBoundedBytes(body, UserscriptSecurityGuard.MAX_BLOB_BYTES)
        if (rawBytes == null) {
            out.put("error", "Response exceeds 50 MB limit")
            return
        }

        if (responseType == "arraybuffer" || responseType == "blob") {
            out.put("responseBase64", Base64.encodeToString(rawBytes, Base64.NO_WRAP))
            out.put("responseText", "")
        } else {
            val charset = body?.contentType()?.charset(Charsets.UTF_8) ?: Charsets.UTF_8
            out.put("responseText", String(rawBytes, charset))
        }
    }

    private fun readBoundedBytes(body: okhttp3.ResponseBody?, maxBytes: Int): ByteArray? {
        val stream = body?.byteStream() ?: return ByteArray(0)
        val buffer = ByteArray(16 * 1024)
        val baos = ByteArrayOutputStream()
        var total = 0
        stream.use { input ->
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                total += read
                if (total > maxBytes) return null
                baos.write(buffer, 0, read)
            }
        }
        return baos.toByteArray()
    }
}

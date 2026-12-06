package app.harvester.companion.bridge

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.provider.MediaStore
import android.util.Base64
import android.widget.Toast
import app.harvester.companion.DownloadHelper
import app.harvester.companion.MenuCommandStore
import app.harvester.companion.SessionRecorder
import app.harvester.companion.UHBrand
import app.harvester.companion.UHLog
import app.harvester.companion.UserscriptManager
import app.harvester.companion.components.Components
import app.harvester.companion.core.network.UhHttpClient
import app.harvester.companion.userscript.UserscriptInstallCoordinator
import app.harvester.companion.userscript.UserscriptLogLevel
import app.harvester.companion.userscript.UserscriptLogStore
import app.harvester.companion.userscript.UserscriptSecurityGuard
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import org.mozilla.geckoview.GeckoResult
import java.io.File
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit

/**
 * Handles userscript injection payloads, APK-hardened GM_* APIs, live script error logging,
 * one-click .user.js install prompts, DevTools visibility, blob saves, and capture events.
 */
internal class BridgeUserscriptDelegate(
    private val scope: CoroutineScope,
    private val mainHandler: Handler,
) {
    fun syncUserscriptRegistry(ctx: Context, portProvider: () -> org.mozilla.geckoview.WebExtension.Port?) {
        scope.launch {
            try {
                val payload = UserscriptManager.buildFullRegistryPayload(ctx)
                val port = portProvider() ?: return@launch
                mainHandler.post {
                    try {
                        port.postMessage(JSONObject().apply {
                            put("action", "SYNC_USERSCRIPT_REGISTRY")
                            put("registry", payload)
                        })
                    } catch (e: Exception) {
                        UHLog.w("userscript", "Failed pushing userscript registry: ${e.message}")
                    }
                }
            } catch (e: Exception) {
                UHLog.w("userscript", "Failed compiling userscript registry: ${e.message}")
            }
        }
    }

    fun handleMessage(
        ctx: Context,
        type: String,
        json: JSONObject,
        componentsProvider: () -> Components?,
        onDevToolsState: (Boolean) -> Unit,
    ): GeckoResult<Any>? = when (type) {
        "GET_USERSCRIPT_REGISTRY" -> {
            val result = GeckoResult<Any>()
            scope.launch {
                val payload = UserscriptManager.buildFullRegistryPayload(ctx)
                mainHandler.post { result.complete(payload) }
            }
            result
        }

        "GET_SCRIPTS" -> {
            val result = GeckoResult<Any>()
            scope.launch {
                val url = json.optString("url")
                val isTop = json.optBoolean("isTop", true)
                val payload = UserscriptManager.buildGeckoScriptPayload(ctx, url, isTop)
                mainHandler.post { result.complete(payload) }
            }
            result
        }

        "DEVTOOLS_STATE" -> {
            onDevToolsState(json.optBoolean("visible", false))
            GeckoResult.fromValue(true)
        }

        "GM_setValue" -> {
            val script = json.optString("script")
            val key = json.optString("key")
            val value = json.optString("value")
            if (script.isNotBlank() && key.isNotBlank()) {
                val valueBytes = value.toByteArray(Charsets.UTF_8).size
                if (valueBytes <= UserscriptSecurityGuard.MAX_GM_VALUE_BYTES) {
                    val prefs = ctx.getSharedPreferences("uh_gm", Context.MODE_PRIVATE)
                    val prefix = "$script::"
                    val fullKey = "$prefix$key"
                    val existingKeys = prefs.all.keys.count { it.startsWith(prefix) }
                    if (prefs.contains(fullKey) || existingKeys < UserscriptSecurityGuard.MAX_GM_KEYS_PER_SCRIPT) {
                        prefs.edit().putString(fullKey, value).apply()
                    } else {
                        UserscriptLogStore.record(script, UserscriptLogLevel.WARN, "GM_setValue key quota reached")
                    }
                } else {
                    UserscriptLogStore.record(script, UserscriptLogLevel.WARN, "GM_setValue value exceeds 2 MB limit")
                }
            }
            GeckoResult.fromValue(true)
        }

        "GM_deleteValue" -> {
            val script = json.optString("script")
            val key = json.optString("key")
            if (script.isNotBlank() && key.isNotBlank()) {
                ctx.getSharedPreferences("uh_gm", Context.MODE_PRIVATE)
                    .edit().remove("$script::$key").apply()
            }
            GeckoResult.fromValue(true)
        }

        "GM_setValues" -> {
            val script = json.optString("script")
            val values = json.optJSONObject("values")
            if (script.isNotBlank() && values != null) {
                val prefs = ctx.getSharedPreferences("uh_gm", Context.MODE_PRIVATE)
                val prefix = "$script::"
                var existingKeys = prefs.all.keys.count { it.startsWith(prefix) }
                val editor = prefs.edit()
                val keys = values.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    if (key.isBlank()) continue
                    val value = values.optString(key, "null")
                    val valueBytes = value.toByteArray(Charsets.UTF_8).size
                    if (valueBytes > UserscriptSecurityGuard.MAX_GM_VALUE_BYTES) {
                        UserscriptLogStore.record(script, UserscriptLogLevel.WARN, "GM_setValues value for '$key' exceeds 2 MB limit")
                        continue
                    }
                    val fullKey = "$prefix$key"
                    if (prefs.contains(fullKey) || existingKeys < UserscriptSecurityGuard.MAX_GM_KEYS_PER_SCRIPT) {
                        if (!prefs.contains(fullKey)) existingKeys++
                        editor.putString(fullKey, value)
                    } else {
                        UserscriptLogStore.record(script, UserscriptLogLevel.WARN, "GM_setValues key quota reached")
                        break
                    }
                }
                editor.apply()
            }
            GeckoResult.fromValue(true)
        }

        "GM_deleteValues" -> {
            val script = json.optString("script")
            val keysArr = json.optJSONArray("keys")
            if (script.isNotBlank() && keysArr != null && keysArr.length() > 0) {
                val editor = ctx.getSharedPreferences("uh_gm", Context.MODE_PRIVATE).edit()
                for (i in 0 until keysArr.length()) {
                    val key = keysArr.optString(i)
                    if (key.isNotBlank()) editor.remove("$script::$key")
                }
                editor.apply()
            }
            GeckoResult.fromValue(true)
        }

        "GM_xmlhttpRequest" -> {
            val result = GeckoResult<Any>()
            scope.launch {
                val xhrResult = executeGmXhr(ctx, json)
                mainHandler.post { result.complete(xhrResult) }
            }
            result
        }

        "GM_download" -> {
            val script = json.optString("script")
            val url = json.optString("url")
            val pageUrl = json.optString("pageUrl")
            val rawName = json.optString("name", "download_${System.currentTimeMillis()}.bin")
            val safeName = UserscriptSecurityGuard.sanitizeFilename(rawName)
            val allowed = UserscriptSecurityGuard.isAllowedNetworkUrl(url, pageUrl)
            if (allowed) {
                DownloadHelper.saveFromUrlWithCookies(ctx, url, safeName, null, null)
                mainHandler.post { Toast.makeText(ctx, "Download started", Toast.LENGTH_SHORT).show() }
            } else {
                UserscriptLogStore.record(script, UserscriptLogLevel.WARN, "Blocked GM_download URL: $url", pageUrl)
            }
            GeckoResult.fromValue(allowed)
        }

        "SAVE_BLOB" -> {
            val script = json.optString("script")
            val filename = UserscriptSecurityGuard.sanitizeFilename(json.optString("filename", "download.bin"))
            val mime = json.optString("mime", "application/octet-stream")
            val b64 = json.optString("base64")
            scope.launch {
                saveBase64Blob(ctx, script, filename, mime, b64)
            }
            GeckoResult.fromValue(true)
        }

        "GM_openInTab" -> {
            val script = json.optString("script")
            val url = json.optString("url")
            val pageUrl = json.optString("pageUrl")
            val active = json.optBoolean("active", true)
            if (UserscriptSecurityGuard.isAllowedNetworkUrl(url, pageUrl)) {
                mainHandler.post {
                    componentsProvider()?.useCases?.tabsUseCases?.addTab(url, selectTab = active)
                }
            } else {
                UserscriptLogStore.record(script, UserscriptLogLevel.WARN, "Blocked GM_openInTab URL: $url", pageUrl)
            }
            GeckoResult.fromValue(true)
        }

        "GM_setClipboard" -> {
            val text = json.optString("text")
            mainHandler.post {
                try {
                    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    cm?.setPrimaryClip(ClipData.newPlainText("userscript", text))
                } catch (_: Exception) {}
            }
            GeckoResult.fromValue(true)
        }

        "GM_notification" -> {
            showNotification(ctx, json.optString("title"), json.optString("text"))
            GeckoResult.fromValue(true)
        }

        "GM_registerMenuCommand" -> {
            val script = json.optString("script")
            val name = json.optString("name")
            val id = json.optString("id")
            val accessKey = json.optString("accessKey", "")
            val title = json.optString("title", "")
            val autoClose = json.optBoolean("autoClose", true)
            val checked = if (json.has("checked") && !json.isNull("checked")) {
                json.optBoolean("checked")
            } else {
                null
            }
            if (script.isNotBlank() && id.isNotBlank()) {
                MenuCommandStore.register(
                    script = script,
                    id = id,
                    name = name,
                    accessKey = accessKey,
                    checked = checked,
                    autoClose = autoClose,
                    title = title,
                )
            }
            GeckoResult.fromValue(true)
        }

        "GM_unregisterMenuCommand" -> {
            val script = json.optString("script")
            val id = json.optString("id")
            if (script.isNotBlank() && id.isNotBlank()) {
                MenuCommandStore.unregister(script, id)
            }
            GeckoResult.fromValue(true)
        }

        "GM_log" -> {
            val msg = json.optString("message")
            val script = json.optString("script", "userscript")
            UHLog.d("userscript", msg)
            UserscriptLogStore.record(script, UserscriptLogLevel.INFO, msg, json.optString("pageUrl"))
            GeckoResult.fromValue(true)
        }

        "USERSCRIPT_LOG" -> {
            val script = json.optString("script", "userscript")
            val level = when (json.optString("level").uppercase()) {
                "ERROR" -> UserscriptLogLevel.ERROR
                "WARN" -> UserscriptLogLevel.WARN
                else -> UserscriptLogLevel.INFO
            }
            val msg = json.optString("message")
            val pageUrl = json.optString("url", json.optString("pageUrl"))
            UserscriptLogStore.record(script, level, msg, pageUrl)
            if (level == UserscriptLogLevel.ERROR) {
                UHLog.w("userscript", "[$script] $msg")
            } else {
                UHLog.d("userscript", "[$script] $msg")
            }
            GeckoResult.fromValue(true)
        }

        "USERSCRIPT_INSTALL_PROMPT" -> {
            val url = json.optString("url")
            val code = json.optString("code")
            val accepted = UserscriptInstallCoordinator.requestInstall(ctx, url, code)
            GeckoResult.fromValue(accepted)
        }

        "REPORT" -> {
            val kind = json.optString("kind")
            val url = json.optString("url")
            val detail = json.optString("detail")
            UHLog.d("capture", "$kind $url — $detail")
            if (kind == "userscript_err") {
                UserscriptLogStore.record("userscript", UserscriptLogLevel.ERROR, detail, url)
            }
            GeckoResult.fromValue(true)
        }

        "CAPTURE_EVENT" -> {
            val cat = json.optString("category")
            val data = json.optJSONObject("data") ?: JSONObject()
            if (cat.isNotBlank()) {
                SessionRecorder.record(cat, data)
            }
            GeckoResult.fromValue(true)
        }

        else -> null
    }

    private fun executeGmXhr(ctx: Context, params: JSONObject): JSONObject {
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
            val cfg = app.harvester.companion.userscript.UserscriptSettingsStore.getScript(ctx, script)
            addAll(cfg.customConnects)
        }.distinct()

        val out = JSONObject()
        if (url.isBlank()) {
            out.put("error", "Blank URL")
            return out
        }
        if (!UserscriptSecurityGuard.isAllowedByConnect(url, pageUrl, connects)) {
            val reason = "Blocked by @connect / security guard: $url"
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
        } catch (e: SocketTimeoutException) {
            out.put("error", "Request timed out")
            out.put("timedOut", true)
            out
        } catch (e: Exception) {
            out.put("error", e.message ?: "Request failed")
            out
        }
    }

    private fun saveBase64Blob(ctx: Context, script: String, filename: String, mime: String, b64: String) {
        try {
            val bytes = Base64.decode(b64, Base64.DEFAULT)
            if (bytes.size > UserscriptSecurityGuard.MAX_BLOB_BYTES) {
                UserscriptLogStore.record(script, UserscriptLogLevel.WARN, "Blocked blob save exceeding 50 MB")
                return
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, filename)
                    put(MediaStore.MediaColumns.MIME_TYPE, mime)
                    put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                }
                val uri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                uri?.let { ctx.contentResolver.openOutputStream(it)?.use { os -> os.write(bytes) } }
            } else {
                @Suppress("DEPRECATION")
                val publicRoot = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                val targetDir = if ((publicRoot.exists() || publicRoot.mkdirs()) && publicRoot.canWrite()) {
                    publicRoot
                } else {
                    ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: ctx.filesDir
                }
                targetDir.mkdirs()
                File(targetDir, filename).outputStream().use { os -> os.write(bytes) }
            }
            mainHandler.post { Toast.makeText(ctx, "Saved $filename", Toast.LENGTH_SHORT).show() }
        } catch (e: Exception) {
            UHLog.throwable("blob", "Failed saving blob", e)
        }
    }

    private fun showNotification(ctx: Context, title: String, text: String) {
        try {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val chId = "uh_userscript"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && nm.getNotificationChannel(chId) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(chId, "Userscripts", NotificationManager.IMPORTANCE_DEFAULT)
                )
            }
            val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                android.app.Notification.Builder(ctx, chId)
            } else {
                @Suppress("DEPRECATION") android.app.Notification.Builder(ctx)
            }
            builder.setContentTitle(title.ifBlank { UHBrand.NAME })
                .setContentText(text)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
            nm.notify(System.currentTimeMillis().toInt(), builder.build())
        } catch (_: Exception) {}
    }
}

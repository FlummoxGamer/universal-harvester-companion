package app.harvester.companion.bridge

import android.app.Notification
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
import app.harvester.companion.UHBrand
import app.harvester.companion.UHLog
import app.harvester.companion.browser.menu.ContextMenuActions
import app.harvester.companion.core.downloads.UhDownloadPromptController
import app.harvester.companion.core.network.UhHttpClient
import app.harvester.companion.userscript.UserscriptLogLevel
import app.harvester.companion.userscript.UserscriptLogStore
import app.harvester.companion.userscript.UserscriptSecurityGuard
import java.io.File
import org.json.JSONObject
import org.mozilla.geckoview.GeckoResult

// --- Section: BridgeUserscriptStorageHandler ---

/**
 * Handles quota-enforced GM_* key-value storage operations for [BridgeUserscriptDelegate].
 */
internal object BridgeUserscriptStorageHandler {

    private const val PREF_GM = "uh_gm"

    fun handleSetValue(ctx: Context, json: JSONObject): GeckoResult<Any> {
        val script = json.optString("script")
        val key = json.optString("key")
        val value = json.optString("value")
        if (script.isNotBlank() && key.isNotBlank()) {
            val valueBytes = value.toByteArray(Charsets.UTF_8).size
            if (valueBytes <= UserscriptSecurityGuard.MAX_GM_VALUE_BYTES) {
                val prefs = ctx.getSharedPreferences(PREF_GM, Context.MODE_PRIVATE)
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
        return GeckoResult.fromValue(true)
    }

    fun handleDeleteValue(ctx: Context, json: JSONObject): GeckoResult<Any> {
        val script = json.optString("script")
        val key = json.optString("key")
        if (script.isNotBlank() && key.isNotBlank()) {
            ctx.getSharedPreferences(PREF_GM, Context.MODE_PRIVATE)
                .edit().remove("$script::$key").apply()
        }
        return GeckoResult.fromValue(true)
    }

    fun handleSetValues(ctx: Context, json: JSONObject): GeckoResult<Any> {
        val script = json.optString("script")
        val values = json.optJSONObject("values")
        if (script.isNotBlank() && values != null) {
            val prefs = ctx.getSharedPreferences(PREF_GM, Context.MODE_PRIVATE)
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
                    UserscriptLogStore.record(
                        script,
                        UserscriptLogLevel.WARN,
                        "GM_setValues value for '$key' exceeds 2 MB limit",
                    )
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
        return GeckoResult.fromValue(true)
    }

    fun handleDeleteValues(ctx: Context, json: JSONObject): GeckoResult<Any> {
        val script = json.optString("script")
        val keysArr = json.optJSONArray("keys")
        if (script.isNotBlank() && keysArr != null && keysArr.length() > 0) {
            val editor = ctx.getSharedPreferences(PREF_GM, Context.MODE_PRIVATE).edit()
            for (i in 0 until keysArr.length()) {
                val key = keysArr.optString(i)
                if (key.isNotBlank()) editor.remove("$script::$key")
            }
            editor.apply()
        }
        return GeckoResult.fromValue(true)
    }
}

// --- Section: BridgeUserscriptMediaHandler ---

/**
 * Handles downloads, blob saves, clipboard writes, and notifications for [BridgeUserscriptDelegate].
 */
internal object BridgeUserscriptMediaHandler {

    fun handleDownload(ctx: Context, mainHandler: Handler, script: String, url: String, pageUrl: String, rawName: String): Boolean {
        val safeName = UserscriptSecurityGuard.sanitizeFilename(rawName)
        val allowed = UserscriptSecurityGuard.isAllowedNetworkUrl(url, pageUrl)
        if (allowed) {
            val ext = ContextMenuActions.guessExtensionFromUrlOrMime(url, null, "bin")
            val mime = ContextMenuActions.guessMimeType(ext, "application/octet-stream")
            mainHandler.post {
                UhDownloadPromptController.requestDownload(
                    context = ctx,
                    request = UhDownloadPromptController.PendingDownloadRequest(
                        url = url,
                        fileName = safeName,
                        contentType = mime,
                        referer = pageUrl.takeIf { it.startsWith("http") },
                        userAgent = UhHttpClient.DEFAULT_USER_AGENT,
                    ),
                )
            }
        } else {
            UserscriptLogStore.record(script, UserscriptLogLevel.WARN, "Blocked GM_download URL: $url", pageUrl)
        }
        return allowed
    }

    fun saveBase64Blob(ctx: Context, mainHandler: Handler, script: String, filename: String, mime: String, b64: String) {
        try {
            val safeName = UserscriptSecurityGuard.sanitizeFilename(filename)
            val bytes = Base64.decode(b64, Base64.DEFAULT)
            if (bytes.size > UserscriptSecurityGuard.MAX_BLOB_BYTES) {
                UserscriptLogStore.record(script, UserscriptLogLevel.WARN, "Blocked blob save exceeding 50 MB")
                return
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, safeName)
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
                File(targetDir, safeName).outputStream().use { os -> os.write(bytes) }
            }
            mainHandler.post { Toast.makeText(ctx, "Saved $safeName", Toast.LENGTH_SHORT).show() }
        } catch (e: Exception) {
            UHLog.throwable("blob", "Failed saving blob", e)
        }
    }

    fun setClipboard(ctx: Context, mainHandler: Handler, text: String) {
        mainHandler.post {
            try {
                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cm?.setPrimaryClip(ClipData.newPlainText("userscript", text))
            } catch (_: Exception) {}
        }
    }

    fun showNotification(ctx: Context, title: String, text: String) {
        try {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val chId = "uh_userscript"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && nm.getNotificationChannel(chId) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(chId, "Userscripts", NotificationManager.IMPORTANCE_DEFAULT)
                )
            }
            val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Notification.Builder(ctx, chId)
            } else {
                @Suppress("DEPRECATION") Notification.Builder(ctx)
            }
            builder.setContentTitle(title.ifBlank { UHBrand.NAME })
                .setContentText(text)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
            nm.notify(System.currentTimeMillis().toInt(), builder.build())
        } catch (_: Exception) {}
    }
}

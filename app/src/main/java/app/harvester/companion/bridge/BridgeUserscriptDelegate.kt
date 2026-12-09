package app.harvester.companion.bridge

import android.content.Context
import android.os.Handler
import app.harvester.companion.MenuCommandStore
import app.harvester.companion.SessionRecorder
import app.harvester.companion.UHLog
import app.harvester.companion.UserscriptManager
import app.harvester.companion.components.Components
import app.harvester.companion.userscript.UserscriptInstallCoordinator
import app.harvester.companion.userscript.UserscriptLogLevel
import app.harvester.companion.userscript.UserscriptLogStore
import app.harvester.companion.userscript.UserscriptSecurityGuard
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.WebExtension
import java.util.concurrent.atomic.AtomicLong

/**
 * Slim host coordinating userscript registry chunked sync, GM_* dispatch,
 * install prompts, DevTools toggles, and capture telemetry.
 */
internal class BridgeUserscriptDelegate(
    private val scope: CoroutineScope,
    private val mainHandler: Handler,
) {
    private val syncGeneration = AtomicLong(0L)

    fun syncUserscriptRegistry(ctx: Context, portProvider: () -> WebExtension.Port?) {
        val gen = syncGeneration.incrementAndGet()
        scope.launch {
            try {
                val manifest = UserscriptManager.buildRegistryManifest(ctx)
                val port = portProvider() ?: return@launch
                postPort(
                    port,
                    JSONObject().apply {
                        put("action", "SYNC_USERSCRIPT_BEGIN")
                        put("generation", gen)
                        put("allowInPrivateTabs", manifest.optBoolean("allowInPrivateTabs", false))
                        put("scriptNames", manifest.optJSONArray("scriptNames"))
                        put("gmData", manifest.optJSONObject("gmData") ?: JSONObject())
                        put("resources", manifest.optJSONObject("resources") ?: JSONObject())
                        put("securityPolicy", manifest.optJSONObject("securityPolicy") ?: JSONObject())
                    },
                )

                val names = manifest.optJSONArray("scriptNames")
                if (names != null) {
                    for (i in 0 until names.length()) {
                        if (syncGeneration.get() != gen) return@launch
                        val scriptName = names.optString(i)
                        if (scriptName.isBlank()) continue
                        val bundle = UserscriptManager.buildSingleScriptBundle(ctx, scriptName) ?: continue
                        val currentPort = portProvider() ?: return@launch
                        postPort(
                            currentPort,
                            JSONObject().apply {
                                put("action", "SYNC_USERSCRIPT_ITEM")
                                put("generation", gen)
                                put("name", scriptName)
                                put("packet", bundle.optJSONObject("packet"))
                                put("gmData", bundle.optJSONObject("gmData") ?: JSONObject())
                                put("resources", bundle.optJSONObject("resources") ?: JSONObject())
                                put("allowInPrivateTabs", bundle.optBoolean("allowInPrivateTabs", false))
                            },
                        )
                    }
                }

                if (syncGeneration.get() == gen) {
                    val endPort = portProvider() ?: return@launch
                    postPort(
                        endPort,
                        JSONObject().apply {
                            put("action", "SYNC_USERSCRIPT_END")
                            put("generation", gen)
                        },
                    )
                }
            } catch (e: Exception) {
                UHLog.w("userscript", "Failed syncing userscript registry: ${e.message}")
            }
        }
    }

    private fun postPort(port: WebExtension.Port, message: JSONObject) {
        mainHandler.post {
            try {
                port.postMessage(message)
            } catch (e: Exception) {
                UHLog.w("userscript", "Failed posting userscript port message: ${e.message}")
            }
        }
    }

    private inline fun runSafeAsyncResult(
        crossinline fallbackFactory: () -> Any,
        crossinline block: () -> Any,
    ): GeckoResult<Any> {
        val result = GeckoResult<Any>()
        scope.launch {
            val payload = try {
                block()
            } catch (t: Throwable) {
                UHLog.w("userscript", "Userscript bridge query failed safely: ${t.message}")
                fallbackFactory()
            }
            mainHandler.post { result.complete(payload) }
        }
        return result
    }

    fun handleMessage(
        ctx: Context,
        type: String,
        json: JSONObject,
        componentsProvider: () -> Components?,
        onDevToolsState: (Boolean) -> Unit,
    ): GeckoResult<Any>? = when (type) {
        "GET_USERSCRIPT_MANIFEST" -> runSafeAsyncResult({ JSONObject() }) {
            UserscriptManager.buildRegistryManifest(ctx)
        }

        "GET_USERSCRIPT_ITEM" -> runSafeAsyncResult({ JSONObject() }) {
            val name = json.optString("name")
            UserscriptManager.buildSingleScriptBundle(ctx, name) ?: JSONObject()
        }

        "GET_MATCHING_SCRIPT_NAMES" -> runSafeAsyncResult({ JSONObject().put("names", org.json.JSONArray()) }) {
            val url = json.optString("url")
            val isTop = json.optBoolean("isTop", true)
            UserscriptManager.buildMatchingScriptNames(ctx, url, isTop)
        }

        "GET_BOOT_HOOKS" -> runSafeAsyncResult({ JSONObject().put("bootPayload", "") }) {
            UserscriptManager.buildBootHooksPayload(ctx)
        }

        "GET_USERSCRIPT_REGISTRY" -> runSafeAsyncResult({ JSONObject() }) {
            UserscriptManager.buildFullRegistryPayload(ctx)
        }

        "GET_SCRIPTS" -> runSafeAsyncResult({ JSONObject() }) {
            val url = json.optString("url")
            val isTop = json.optBoolean("isTop", true)
            UserscriptManager.buildGeckoScriptPayload(ctx, url, isTop)
        }

        "DEVTOOLS_STATE" -> {
            onDevToolsState(json.optBoolean("visible", false))
            GeckoResult.fromValue(true)
        }

        "GM_setValue" -> BridgeUserscriptStorageHandler.handleSetValue(ctx, json)
        "GM_deleteValue" -> BridgeUserscriptStorageHandler.handleDeleteValue(ctx, json)
        "GM_setValues" -> BridgeUserscriptStorageHandler.handleSetValues(ctx, json)
        "GM_deleteValues" -> BridgeUserscriptStorageHandler.handleDeleteValues(ctx, json)

        "GM_xmlhttpRequest" -> {
            val result = GeckoResult<Any>()
            scope.launch {
                val xhrResult = BridgeUserscriptXhrHandler.execute(ctx, json)
                mainHandler.post { result.complete(xhrResult) }
            }
            result
        }

        "GM_download" -> {
            val script = json.optString("script")
            val url = json.optString("url")
            val pageUrl = json.optString("pageUrl")
            val rawName = json.optString("name", "download_${System.currentTimeMillis()}.bin")
            GeckoResult.fromValue(
                BridgeUserscriptMediaHandler.handleDownload(ctx, mainHandler, script, url, pageUrl, rawName),
            )
        }

        "SAVE_BLOB" -> {
            val script = json.optString("script")
            val filename = json.optString("filename", "download.bin")
            val mime = json.optString("mime", "application/octet-stream")
            val b64 = json.optString("base64")
            scope.launch {
                BridgeUserscriptMediaHandler.saveBase64Blob(ctx, mainHandler, script, filename, mime, b64)
            }
            GeckoResult.fromValue(true)
        }

        "GM_openInTab" -> {
            val script = json.optString("script")
            val url = json.optString("url")
            val pageUrl = json.optString("pageUrl")
            val isPrivate = json.optBoolean("isPrivate", false)
            val active = json.optBoolean("active", true)
            if (UserscriptSecurityGuard.isAllowedNetworkUrl(url, pageUrl)) {
                mainHandler.post {
                    componentsProvider()?.useCases?.tabsUseCases?.addTab(
                        url = url,
                        selectTab = active,
                        private = isPrivate,
                    )
                }
            } else if (!isPrivate) {
                UserscriptLogStore.record(script, UserscriptLogLevel.WARN, "Blocked GM_openInTab URL: $url", pageUrl)
            }
            GeckoResult.fromValue(true)
        }

        "GM_setClipboard" -> {
            BridgeUserscriptMediaHandler.setClipboard(ctx, mainHandler, json.optString("text"))
            GeckoResult.fromValue(true)
        }

        "GM_notification" -> {
            BridgeUserscriptMediaHandler.showNotification(ctx, json.optString("title"), json.optString("text"))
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
            val isPrivate = json.optBoolean("isPrivate", false)
            if (!isPrivate) {
                UHLog.d("userscript", msg)
                UserscriptLogStore.record(script, UserscriptLogLevel.INFO, msg, json.optString("pageUrl"))
            }
            GeckoResult.fromValue(true)
        }

        "USERSCRIPT_LOG" -> {
            val script = json.optString("script", "userscript")
            val isPrivate = json.optBoolean("isPrivate", false)
            val level = when (json.optString("level").uppercase()) {
                "ERROR" -> UserscriptLogLevel.ERROR
                "WARN" -> UserscriptLogLevel.WARN
                else -> UserscriptLogLevel.INFO
            }
            val msg = json.optString("message")
            val pageUrl = json.optString("url", json.optString("pageUrl"))
            if (!isPrivate) {
                UserscriptLogStore.record(script, level, msg, pageUrl)
                if (level == UserscriptLogLevel.ERROR) {
                    UHLog.w("userscript", "[$script] $msg")
                } else {
                    UHLog.d("userscript", "[$script] $msg")
                }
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
            val isPrivate = json.optBoolean("isPrivate", false)
            if (!isPrivate) {
                UHLog.d("capture", "$kind $url — $detail")
                if (kind == "userscript_err") {
                    UserscriptLogStore.record("userscript", UserscriptLogLevel.ERROR, detail, url)
                }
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
}

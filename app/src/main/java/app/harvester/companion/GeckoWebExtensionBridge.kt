package app.harvester.companion

import android.content.Context
import android.os.Handler
import android.os.Looper
import app.harvester.companion.bridge.BridgePrivacyDelegate
import app.harvester.companion.bridge.BridgeReaderDelegate
import app.harvester.companion.bridge.BridgeTranslationDelegate
import app.harvester.companion.bridge.BridgeUserscriptDelegate
import app.harvester.companion.browser.reader.ReaderModeManager
import app.harvester.companion.components.Components
import app.harvester.companion.media.UhMediaController
import app.harvester.companion.privacy.UhShieldEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.WebExtension
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Slim public host facade for built-in GeckoView WebExtensions (`uh-bridge`, `header-injector`, and `uh-web-dark`).
 * Delegates domain-specific messaging to focused delegates under [app.harvester.companion.bridge].
 */
object GeckoWebExtensionBridge {

    private val installed = AtomicBoolean(false)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())

    private val privacyDelegate = BridgePrivacyDelegate(scope, mainHandler)
    private val translationDelegate = BridgeTranslationDelegate(scope, mainHandler)
    private val readerDelegate = BridgeReaderDelegate(mainHandler)
    private val userscriptDelegate = BridgeUserscriptDelegate(scope, mainHandler)

    @Volatile
    private var appContext: Context? = null
    @Volatile
    private var componentsRef: Components? = null
    @Volatile
    private var activeBridgePort: WebExtension.Port? = null
    @Volatile
    private var headerInjectorPort: WebExtension.Port? = null
    @Volatile
    private var webDarkPort: WebExtension.Port? = null
    private val bridgeInstallInFlight = AtomicBoolean(false)
    private val headerInstallInFlight = AtomicBoolean(false)
    private val webDarkInstallInFlight = AtomicBoolean(false)
    @Volatile
    private var bridgeExtensionRef: WebExtension? = null
    @Volatile
    private var headerExtensionRef: WebExtension? = null
    @Volatile
    private var webDarkExtensionRef: WebExtension? = null

    private val _devToolsVisible = MutableStateFlow(false)
    val devToolsVisible: StateFlow<Boolean> = _devToolsVisible.asStateFlow()

    private val _pageScrollable = MutableStateFlow(true)
    val pageScrollable: StateFlow<Boolean> = _pageScrollable.asStateFlow()

    private val _pageAtBottom = MutableStateFlow(false)
    val pageAtBottom: StateFlow<Boolean> = _pageAtBottom.asStateFlow()

    private val _pageAtTop = MutableStateFlow(true)
    val pageAtTop: StateFlow<Boolean> = _pageAtTop.asStateFlow()

    data class PageThemeColorState(
        val colorInt: Int? = null,
        val url: String = "",
    )

    private val _pageThemeColor = MutableStateFlow(PageThemeColorState())
    val pageThemeColor: StateFlow<PageThemeColorState> = _pageThemeColor.asStateFlow()

    private val _spaNavigatedTick = MutableStateFlow(0L)
    val spaNavigatedTick: StateFlow<Long> = _spaNavigatedTick.asStateFlow()

    fun resetPageScrollable() {
        _pageScrollable.value = true
        _pageAtBottom.value = false
        _pageAtTop.value = true
    }

    fun resetPageThemeColor() {
        _pageThemeColor.value = PageThemeColorState()
    }

    fun resolveMatchedPageThemeColor(state: PageThemeColorState, tabUrl: String?): Int? {
        val color = state.colorInt ?: return null
        val targetUrl = tabUrl.orEmpty()
        if (targetUrl.isBlank() || targetUrl.equals("about:blank", ignoreCase = true)) return null
        val stateHost = UhShieldEngine.normalizeHost(state.url)
        val tabHost = UhShieldEngine.normalizeHost(targetUrl)
        if (stateHost.isBlank() || tabHost.isBlank() || stateHost != tabHost) return null
        return color
    }

    fun isBridgePortAlive(): Boolean = activeBridgePort != null

    fun ensureExtensionsHealthy(runtime: GeckoRuntime) {
        if (activeBridgePort != null && headerInjectorPort != null && webDarkPort != null) return
        mainHandler.post {
            if (activeBridgePort == null) {
                val cached = bridgeExtensionRef
                if (cached != null) {
                    cached.setMessageDelegate(bridgeMessageDelegate, "uhApp")
                    runtime.webExtensionController.setAllowedInPrivateBrowsing(cached, true)
                } else {
                    installBridgeExtension(runtime)
                }
            }
            if (headerInjectorPort == null) {
                val cachedHeader = headerExtensionRef
                if (cachedHeader != null) {
                    cachedHeader.setMessageDelegate(headerMessageDelegate, "uhApp")
                    runtime.webExtensionController.setAllowedInPrivateBrowsing(cachedHeader, true)
                } else {
                    installHeaderInjectorExtension(runtime)
                }
            }
            if (webDarkPort == null) {
                val cachedDark = webDarkExtensionRef
                if (cachedDark != null) {
                    cachedDark.setMessageDelegate(webDarkMessageDelegate, "uhApp")
                    runtime.webExtensionController.setAllowedInPrivateBrowsing(cachedDark, true)
                } else {
                    installWebDarkExtension(runtime)
                }
            }
        }
    }

    fun init(ctx: Context, runtime: GeckoRuntime, components: Components) {
        if (!installed.compareAndSet(false, true)) return
        appContext = ctx.applicationContext
        componentsRef = components
        ReaderModeManager.init(ctx)

        mainHandler.post {
            installBridgeExtension(runtime)
            installHeaderInjectorExtension(runtime)
            installWebDarkExtension(runtime)
        }
    }

    private fun installBridgeExtension(runtime: GeckoRuntime) {
        if (!bridgeInstallInFlight.compareAndSet(false, true)) return
        runtime.webExtensionController
            .ensureBuiltIn("resource://android/assets/web_extensions/uh_bridge/", "uh-bridge@harvester.app")
            .accept({ ext ->
                bridgeInstallInFlight.set(false)
                if (ext != null) {
                    val firstAttach = bridgeExtensionRef == null
                    bridgeExtensionRef = ext
                    mainHandler.post {
                        ext.setMessageDelegate(bridgeMessageDelegate, "uhApp")
                        runtime.webExtensionController.setAllowedInPrivateBrowsing(ext, true)
                    }
                    if (firstAttach) {
                        UHLog.d("ext", "Installed built-in uh-bridge extension")
                    }
                }
            }, { err ->
                bridgeInstallInFlight.set(false)
                UHLog.w("ext", "Failed ensuring uh-bridge extension: ${err?.message}")
            })
    }

    private fun installHeaderInjectorExtension(runtime: GeckoRuntime) {
        if (!headerInstallInFlight.compareAndSet(false, true)) return
        runtime.webExtensionController
            .ensureBuiltIn("resource://android/assets/web_extensions/header_injector/", "header-injector@harvester.app")
            .accept({ ext ->
                headerInstallInFlight.set(false)
                if (ext != null) {
                    val firstAttach = headerExtensionRef == null
                    headerExtensionRef = ext
                    mainHandler.post {
                        ext.setMessageDelegate(headerMessageDelegate, "uhApp")
                        runtime.webExtensionController.setAllowedInPrivateBrowsing(ext, true)
                    }
                    if (firstAttach) {
                        UHLog.d("ext", "Installed built-in header-injector extension")
                    }
                }
            }, { err ->
                headerInstallInFlight.set(false)
                UHLog.w("ext", "Failed ensuring header-injector extension: ${err?.message}")
            })
    }

    private fun installWebDarkExtension(runtime: GeckoRuntime) {
        if (!webDarkInstallInFlight.compareAndSet(false, true)) return
        runtime.webExtensionController
            .ensureBuiltIn("resource://android/assets/web_extensions/uh_dark/", "uh-web-dark@harvester.app")
            .accept({ ext ->
                webDarkInstallInFlight.set(false)
                if (ext != null) {
                    val firstAttach = webDarkExtensionRef == null
                    webDarkExtensionRef = ext
                    mainHandler.post {
                        ext.setMessageDelegate(webDarkMessageDelegate, "uhApp")
                        runtime.webExtensionController.setAllowedInPrivateBrowsing(ext, true)
                    }
                    if (firstAttach) {
                        UHLog.d("ext", "Installed built-in uh-web-dark extension")
                    }
                }
            }, { err ->
                webDarkInstallInFlight.set(false)
                UHLog.w("ext", "Failed ensuring uh-web-dark extension: ${err?.message}")
            })
    }

    fun pushWebDarkConfig(ctx: Context? = appContext) {
        val targetCtx = (ctx ?: appContext)?.applicationContext ?: return
        val port = webDarkPort ?: return
        val isDark = ThemePrefs.isDark(targetCtx)
        val lightEyeComfort = SettingsPrefs.isWebDarkLightEyeComfort(targetCtx)
        val enabled = isDark || lightEyeComfort
        val amoled = isDark && ThemePrefs.isAmoled(targetCtx)
        val payload = JSONObject().apply {
            put("action", "APPLY_WEB_DARK_CONFIG")
            put("enabled", enabled)
            put("mode", if (isDark) 1 else 0)
            put("amoled", amoled)
            put("engine", SettingsPrefs.getWebDarkEngine(targetCtx))
            put("colorScheme", SettingsPrefs.getWebDarkScheme(targetCtx))
            put("customBgHex", SettingsPrefs.getWebDarkCustomBg(targetCtx))
            put("customTextHex", SettingsPrefs.getWebDarkCustomText(targetCtx))
            put("brightness", SettingsPrefs.getWebDarkBrightness(targetCtx))
            put("contrast", SettingsPrefs.getWebDarkContrast(targetCtx))
            put("sepia", SettingsPrefs.getWebDarkSepia(targetCtx))
            put("grayscale", SettingsPrefs.getWebDarkGrayscale(targetCtx))
            put("detectDarkTheme", SettingsPrefs.isWebDarkDetectNative(targetCtx))
            put("useFont", SettingsPrefs.isWebDarkUseFont(targetCtx))
            put("fontFamily", SettingsPrefs.getWebDarkFontFamily(targetCtx))
            put("textStroke", SettingsPrefs.getWebDarkTextStrokeSteps(targetCtx) / 10.0)
            put("enableForPDF", SettingsPrefs.isWebDarkEnablePdf(targetCtx))
            put("immediateModify", SettingsPrefs.isWebDarkImmediateModify(targetCtx))
            put("selectionColor", SettingsPrefs.getWebDarkSelectionColor(targetCtx))
            put("scrollbarColor", SettingsPrefs.getWebDarkScrollbarColor(targetCtx))
        }
        mainHandler.post {
            try {
                port.postMessage(payload)
            } catch (e: Exception) {
                UHLog.w("ext", "Failed pushing APPLY_WEB_DARK_CONFIG: ${e.message}")
            }
        }
    }

    fun runMenuCommand(commandId: String) {
        val port = activeBridgePort ?: return
        try {
            port.postMessage(JSONObject().apply {
                put("action", "RUN_MENU_COMMAND")
                put("commandId", commandId)
            })
        } catch (e: Exception) {
            UHLog.w("ext", "Failed sending RUN_MENU_COMMAND: ${e.message}")
        }
    }

    fun reloadScriptsOnActiveTab() {
        val port = activeBridgePort ?: return
        try {
            port.postMessage(JSONObject().apply {
                put("action", "RELOAD_SCRIPTS")
            })
        } catch (_: Exception) {}
    }

    fun syncUserscriptsRegistry() {
        val ctx = appContext ?: return
        userscriptDelegate.syncUserscriptRegistry(ctx) { activeBridgePort }
    }

    fun toggleDevTools(darkTheme: Boolean = true) {
        val port = activeBridgePort ?: return
        try {
            port.postMessage(JSONObject().apply {
                put("action", "TOGGLE_DEVTOOLS")
                put("darkTheme", darkTheme)
            })
        } catch (e: Exception) {
            UHLog.w("ext", "Failed sending TOGGLE_DEVTOOLS: ${e.message}")
        }
    }

    fun applyGlobalZoom(percent: Int) {
        val port = activeBridgePort ?: return
        try {
            port.postMessage(JSONObject().apply {
                put("action", "APPLY_GLOBAL_ZOOM")
                put("percent", percent.coerceIn(50, 300))
            })
        } catch (e: Exception) {
            UHLog.w("ext", "Failed sending APPLY_GLOBAL_ZOOM: ${e.message}")
        }
    }

    fun triggerOnlinePageTranslation(
        sessionId: Long = 0L,
        fromLang: String,
        toLang: String,
        provider: String = "auto",
    ): Boolean = translationDelegate.triggerOnlinePageTranslation(
        port = activeBridgePort,
        sessionId = sessionId,
        fromLang = fromLang,
        toLang = toLang,
        provider = provider,
    )

    fun cancelOnlinePageTranslation(sessionId: Long = 0L) =
        translationDelegate.cancelOnlinePageTranslation(activeBridgePort, sessionId)

    fun restoreOnlinePageTranslation() =
        translationDelegate.restoreOnlinePageTranslation(activeBridgePort)

    fun pushPrivacyRuntimeConfig(config: JSONObject) =
        privacyDelegate.pushPrivacyRuntimeConfig(activeBridgePort, config)

    fun startElementPicker(): Boolean =
        privacyDelegate.startElementPicker(activeBridgePort)

    fun sendReaderCommand(action: String, prefs: JSONObject? = null) =
        readerDelegate.sendReaderCommand(activeBridgePort, action, prefs)

    fun sendReaderTtsHighlight(index: Int, playing: Boolean = false) =
        readerDelegate.sendReaderTtsHighlight(activeBridgePort, index, playing)

    fun sendReaderTtsWord(index: Int, charOffset: Int, charLength: Int) =
        readerDelegate.sendReaderTtsWord(activeBridgePort, index, charOffset, charLength)

    fun sendReaderTranslatingState(translating: Boolean) =
        readerDelegate.sendReaderTranslatingState(activeBridgePort, translating)

    fun sendReaderOfflineTranslateSweep(targetLang: String) =
        readerDelegate.sendReaderOfflineTranslateSweep(activeBridgePort, targetLang)

    fun pushCnameBlockedHost(subdomain: String, target: String, isTracker: Boolean) =
        privacyDelegate.pushCnameBlockedHost(activeBridgePort, subdomain, target, isTracker)

    fun pushChunkedPrivacyConfig(messages: List<JSONObject>) =
        privacyDelegate.pushChunkedPrivacyConfig({ activeBridgePort }, messages)

    fun setHeaderCaptureEnabled(enabled: Boolean) {
        val port = headerInjectorPort ?: return
        mainHandler.post {
            try {
                port.postMessage(JSONObject().apply {
                    put("action", "SET_HEADER_CAPTURE")
                    put("enabled", enabled)
                })
            } catch (e: Exception) {
                UHLog.w("ext", "Failed toggling header capture: ${e.message}")
            }
        }
    }

    fun setPipVideoIsolation(enabled: Boolean) {
        val port = activeBridgePort ?: return
        mainHandler.post {
            try {
                port.postMessage(JSONObject().apply {
                    put("action", "SET_PIP_ISOLATION")
                    put("enabled", enabled)
                })
            } catch (e: Exception) {
                UHLog.w("media", "Failed toggling PiP video isolation: ${e.message}")
            }
        }
    }

    fun sendMediaControlAction(command: String, deltaSec: Double = 0.0, positionSec: Double = 0.0) {
        val port = activeBridgePort ?: return
        mainHandler.post {
            try {
                port.postMessage(JSONObject().apply {
                    put("action", "MEDIA_CONTROL_ACTION")
                    put("command", command)
                    if (deltaSec != 0.0) put("deltaSec", deltaSec)
                    if (positionSec >= 0.0 && command == "SEEK_TO") put("positionSec", positionSec)
                })
            } catch (e: Exception) {
                UHLog.w("media", "Failed sending MEDIA_CONTROL_ACTION ($command): ${e.message}")
            }
        }
    }

    private val headerMessageDelegate = object : WebExtension.MessageDelegate {
        override fun onConnect(port: WebExtension.Port) {
            headerInjectorPort = port
            port.setDelegate(object : WebExtension.PortDelegate {
                override fun onPortMessage(message: Any, p: WebExtension.Port) {}
                override fun onDisconnect(p: WebExtension.Port) {
                    if (headerInjectorPort === p) headerInjectorPort = null
                }
            })
            setHeaderCaptureEnabled(SessionRecorder.isActive())
        }

        override fun onMessage(
            nativeApp: String,
            message: Any,
            sender: WebExtension.MessageSender,
        ): GeckoResult<Any>? {
            val json = message as? JSONObject ?: return null
            if (json.optString("type") == "HEADER_EVENT") {
                val headersObj = json.optJSONObject("headers")
                if (headersObj != null) {
                    SessionRecorder.record("header") {
                        put("url", json.optString("url"))
                        put("method", json.optString("method"))
                        put("reqType", json.optString("reqType"))
                        put("headers", headersObj)
                    }
                }
            }
            return GeckoResult.fromValue(null)
        }
    }

    private val webDarkMessageDelegate = object : WebExtension.MessageDelegate {
        override fun onConnect(port: WebExtension.Port) {
            webDarkPort = port
            port.setDelegate(object : WebExtension.PortDelegate {
                override fun onPortMessage(message: Any, p: WebExtension.Port) {
                    val json = message as? JSONObject ?: return
                    if (json.optString("type") == "UH_DARK_READY") {
                        pushWebDarkConfig(appContext)
                    }
                }
                override fun onDisconnect(p: WebExtension.Port) {
                    if (webDarkPort === p) webDarkPort = null
                }
            })
            pushWebDarkConfig(appContext)
        }

        override fun onMessage(
            nativeApp: String,
            message: Any,
            sender: WebExtension.MessageSender,
        ): GeckoResult<Any>? = GeckoResult.fromValue(null)
    }

    private val bridgeMessageDelegate = object : WebExtension.MessageDelegate {
        override fun onConnect(port: WebExtension.Port) {
            activeBridgePort = port
            port.setDelegate(object : WebExtension.PortDelegate {
                override fun onPortMessage(message: Any, p: WebExtension.Port) {}
                override fun onDisconnect(p: WebExtension.Port) {
                    if (activeBridgePort === p) activeBridgePort = null
                }
            })
            appContext?.let { ctx ->
                privacyDelegate.syncInitialRules(ctx) { activeBridgePort }
                userscriptDelegate.syncUserscriptRegistry(ctx) { activeBridgePort }
            }
        }

        override fun onMessage(
            nativeApp: String,
            message: Any,
            sender: WebExtension.MessageSender,
        ): GeckoResult<Any>? {
            val ctx = appContext ?: return GeckoResult.fromValue(null)
            val json = message as? JSONObject ?: return GeckoResult.fromValue(null)
            val type = json.optString("type")

            if (type == "MEDIA_STATE_UPDATE") {
                UhMediaController.onWebMediaState(json)
                return GeckoResult.fromValue(true)
            }
            if (type == "PAGE_SCROLL_STATE") {
                _pageScrollable.value = json.optBoolean("scrollable", true)
                _pageAtBottom.value = json.optBoolean("atBottom", false)
                _pageAtTop.value = json.optBoolean("atTop", true)
                return GeckoResult.fromValue(true)
            }
            if (type == "PAGE_THEME_COLOR") {
                val hasColor = json.optBoolean("hasColor", false)
                val colorInt = if (hasColor) json.optInt("color", 0) else null
                val url = json.optString("url", "")
                _pageThemeColor.value = PageThemeColorState(colorInt = colorInt, url = url)
                return GeckoResult.fromValue(true)
            }
            if (type == "PAGE_SPA_NAVIGATED") {
                _spaNavigatedTick.value = System.currentTimeMillis()
                val spaUrl = json.optString("url")
                if (spaUrl.isNotBlank()) {
                    mainHandler.post {
                        app.harvester.companion.privacy.UhNavigationCompatState.onMainFrameNavigating(
                            spaUrl,
                            json.optString("host"),
                        )
                    }
                }
                return GeckoResult.fromValue(true)
            }

            return privacyDelegate.handleMessage(ctx, type, json) { activeBridgePort }
                ?: translationDelegate.handleMessage(ctx, type, json)
                ?: readerDelegate.handleMessage(type, json)
                ?: userscriptDelegate.handleMessage(
                    ctx = ctx,
                    type = type,
                    json = json,
                    componentsProvider = { componentsRef },
                    onDevToolsState = { visible -> _devToolsVisible.value = visible },
                )
                ?: GeckoResult.fromValue(null)
        }
    }
}

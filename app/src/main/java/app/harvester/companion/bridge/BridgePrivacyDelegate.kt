package app.harvester.companion.bridge

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import app.harvester.companion.UHLog
import app.harvester.companion.privacy.RequestLogAction
import app.harvester.companion.privacy.RequestLogEntry
import app.harvester.companion.privacy.UhNavigationCompatState
import app.harvester.companion.privacy.UhPrivacyController
import app.harvester.companion.privacy.UhShieldEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.WebExtension
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Handles privacy, shield telemetry, CNAME unmasking, element picker, and chunked
 * rule synchronization over the GeckoView native bridge.
 */
internal class BridgePrivacyDelegate(
    private val scope: CoroutineScope,
    private val mainHandler: Handler,
) {
    @Volatile
    private var chunkSyncJob: Job? = null
    private val chunkSyncGeneration = AtomicLong(0L)
    private val pendingRuleSyncNeeded = AtomicBoolean(false)

    fun syncInitialRules(ctx: Context, portProvider: () -> WebExtension.Port?) {
        scope.launch {
            try {
                val chunks = UhShieldEngine.buildChunkedRuntimeMessages(ctx)
                pushChunkedPrivacyConfig(portProvider, chunks)
            } catch (e: Exception) {
                UHLog.w("shield", "Initial chunked sync failed: ${e.message}")
            }
        }
    }

    fun pushPrivacyRuntimeConfig(port: WebExtension.Port?, config: JSONObject) {
        val activePort = port ?: return
        mainHandler.post {
            try {
                activePort.postMessage(JSONObject().apply {
                    put("action", "APPLY_PRIVACY_CONFIG")
                    put("config", config)
                })
            } catch (e: Exception) {
                UHLog.w("shield", "Failed pushing APPLY_PRIVACY_CONFIG: ${e.message}")
            }
        }
    }

    fun setTabCompatMode(port: WebExtension.Port?, urlOrHost: String, enabled: Boolean) {
        val activePort = port ?: return
        val host = UhShieldEngine.normalizeHost(urlOrHost)
        val postMsg = {
            try {
                activePort.postMessage(JSONObject().apply {
                    put("action", "SET_TAB_COMPAT")
                    put("enabled", enabled)
                    put("host", host)
                    put("url", urlOrHost)
                })
            } catch (e: Exception) {
                UHLog.w("nav_compat", "Failed pushing SET_TAB_COMPAT: ${e.message}")
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            postMsg()
        } else {
            mainHandler.post { postMsg() }
        }
    }

    fun startElementPicker(port: WebExtension.Port?): Boolean {
        val activePort = port ?: return false
        mainHandler.post {
            try {
                activePort.postMessage(JSONObject().apply {
                    put("action", "START_ELEMENT_PICKER")
                })
            } catch (e: Exception) {
                UHLog.w("shield", "Failed starting visual element picker: ${e.message}")
            }
        }
        return true
    }

    fun pushCnameBlockedHost(port: WebExtension.Port?, subdomain: String, target: String, isTracker: Boolean) {
        val activePort = port ?: return
        mainHandler.post {
            try {
                activePort.postMessage(JSONObject().apply {
                    put("action", "ADD_CNAME_BLOCK")
                    put("subdomain", subdomain)
                    put("target", target)
                    put("isTracker", isTracker)
                })
            } catch (e: Exception) {
                UHLog.w("shield", "Failed pushing ADD_CNAME_BLOCK: ${e.message}")
            }
        }
    }

    /**
     * Streams BEGIN -> CHUNK* -> COMMIT messages over the persistent GeckoView port
     * in paced batches without blocking the UI thread or exceeding Binder IPC limits.
     */
    fun pushChunkedPrivacyConfig(portProvider: () -> WebExtension.Port?, messages: List<JSONObject>) {
        if (messages.isEmpty()) return
        if (portProvider() == null) {
            pendingRuleSyncNeeded.set(true)
            return
        }
        val gen = chunkSyncGeneration.incrementAndGet()
        chunkSyncJob?.cancel()
        chunkSyncJob = scope.launch {
            for (msg in messages) {
                if (chunkSyncGeneration.get() != gen) return@launch
                val port = portProvider()
                if (port == null) {
                    pendingRuleSyncNeeded.set(true)
                    return@launch
                }
                mainHandler.post {
                    if (chunkSyncGeneration.get() != gen) return@post
                    try {
                        port.postMessage(msg)
                    } catch (e: Exception) {
                        UHLog.w("shield", "Failed pushing chunk msg: ${e.message}")
                    }
                }
                delay(4L)
            }
            pendingRuleSyncNeeded.set(false)
        }
    }

    fun handleMessage(
        ctx: Context,
        type: String,
        json: JSONObject,
        portProvider: () -> WebExtension.Port?,
    ): GeckoResult<Any>? = when (type) {
        "GET_PRIVACY_RUNTIME" -> {
            val result = GeckoResult<Any>()
            scope.launch {
                val payload = UhShieldEngine.buildExtensionRuntimePayload(ctx)
                mainHandler.post { result.complete(payload) }
                try {
                    val chunks = UhShieldEngine.buildChunkedRuntimeMessages(ctx)
                    pushChunkedPrivacyConfig(portProvider, chunks)
                } catch (_: Exception) {}
            }
            result
        }

        "GET_PAGE_PROTECT" -> {
            val result = GeckoResult<Any>()
            scope.launch {
                val url = json.optString("url")
                val payload = UhShieldEngine.buildPageProtectPayload(ctx, url)
                mainHandler.post { result.complete(payload) }
            }
            result
        }

        "SHIELD_BLOCKED_BATCH" -> {
            val entries = json.optJSONArray("entries")
            if (entries != null) {
                for (i in 0 until entries.length()) {
                    val item = entries.optJSONObject(i) ?: continue
                    val host = item.optString("host")
                    val ads = item.optInt("ads", 0)
                    val trackers = item.optInt("trackers", 0)
                    if (ads > 0) UhShieldEngine.recordBlockedEvent(host, isTracker = false, count = ads)
                    if (trackers > 0) UhShieldEngine.recordBlockedEvent(host, isTracker = true, count = trackers)
                }
            }
            GeckoResult.fromValue(true)
        }

        "JS_BLOCKED_REPORT" -> {
            val host = json.optString("host")
            val total = json.optInt("totalBlocked", 0)
            val domainsObj = json.optJSONObject("domains")
            val domainCounts = LinkedHashMap<String, Int>()
            if (domainsObj != null) {
                for (key in domainsObj.keys()) {
                    val count = domainsObj.optInt(key, 0)
                    if (key.isNotBlank() && count > 0) {
                        domainCounts[key] = count
                    }
                }
            }
            UhShieldEngine.reportJsBlocked(host, total, domainCounts)
            GeckoResult.fromValue(true)
        }

        "PAGE_NAVIGATED" -> {
            val url = json.optString("url")
            val host = json.optString("host")
            val compat = json.optBoolean("compat", false)
            if (url.isNotBlank() || host.isNotBlank()) {
                UhNavigationCompatState.onMainFrameNavigating(url, host)
            }
            if (compat && host.isNotBlank()) {
                UhNavigationCompatState.markHostAutoCompat(host)
            }
            if (host.isNotBlank()) {
                UhShieldEngine.clearJsBlockedForHost(host)
            }
            GeckoResult.fromValue(true)
        }

        "AD_REDIRECT_BLOCKED" -> {
            val sourceHost = json.optString("sourceHost")
            val targetUrl = json.optString("targetUrl")
            val isPopupTab = json.optBoolean("isPopupTab", false)
            if (targetUrl.isNotBlank()) {
                UhShieldEngine.reportBlockedRedirect(sourceHost, targetUrl, isPopupTab)
            }
            GeckoResult.fromValue(true)
        }

        "REQUEST_LOG_BATCH" -> {
            val arr = json.optJSONArray("entries")
            if (arr != null && arr.length() > 0) {
                val batch = ArrayList<RequestLogEntry>(arr.length())
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val pageHost = o.optString("pageHost")
                    val reqHost = o.optString("reqHost")
                    if (pageHost.isBlank() || reqHost.isBlank()) continue
                    batch.add(
                        RequestLogEntry(
                            pageHost = pageHost,
                            reqHost = reqHost,
                            pathHint = o.optString("pathHint"),
                            resourceType = o.optString("type"),
                            action = RequestLogAction.fromWire(o.optString("action")),
                            ruleSource = o.optString("ruleSource"),
                            timestampMs = o.optLong("ts", System.currentTimeMillis()),
                        )
                    )
                }
                if (batch.isNotEmpty()) {
                    UhShieldEngine.recordRequestLogBatch(batch)
                }
            }
            GeckoResult.fromValue(true)
        }

        "ADD_CUSTOM_RULE" -> {
            val rule = json.optString("rule")
            val added = if (rule.isNotBlank()) UhShieldEngine.appendCustomRule(rule) else false
            if (added) {
                mainHandler.post {
                    Toast.makeText(ctx, "Element rule saved to UH Shield", Toast.LENGTH_SHORT).show()
                }
            }
            GeckoResult.fromValue(added)
        }

        "RESOLVE_CNAME" -> {
            val host = json.optString("host")
            if (host.isNotBlank()) {
                UhShieldEngine.resolveCnameAsync(host)
            }
            GeckoResult.fromValue(true)
        }

        "BOUNCE_TRACKER_EVICT" -> {
            val host = json.optString("host")
            if (host.isNotBlank()) {
                UhPrivacyController.evictBounceTrackerHost(host)
            }
            GeckoResult.fromValue(true)
        }

        "NAV_DIAG_EVENT" -> {
            val stage = json.optString("stage", "UNKNOWN")
            val tabId = json.optInt("tabId", -1)
            val url = json.optString("url", "")
            val reqType = json.optString("reqType", "")
            val error = json.optString("error", "")
            val compat = json.optBoolean("compat", false)
            when (stage) {
                "COMMITTED", "COMPLETED" -> {
                    val host = UhShieldEngine.normalizeHost(url)
                    if (url.isNotBlank() && host.isNotBlank()) {
                        UhNavigationCompatState.onMainFrameCommitted(url, host)
                    }
                }
                "NAV_ERROR" -> {
                    UhNavigationCompatState.reportNavigationError(url, error)
                }
                "REQ_ERROR" -> {
                    if (reqType == "main_frame") {
                        UhNavigationCompatState.reportNavigationError(url, error)
                    }
                }
            }
            if (stage.contains("ERROR")) {
                val msg = "stage=$stage tab=$tabId compat=$compat type=$reqType url=$url" +
                    if (error.isNotBlank()) " info=$error" else ""
                UHLog.w("nav_diag", msg)
            }
            GeckoResult.fromValue(true)
        }

        else -> null
    }
}

package app.harvester.companion.privacy

import android.content.Context
import android.os.Handler
import android.os.Looper
import app.harvester.companion.GeckoWebExtensionBridge
import app.harvester.companion.SettingsPrefs
import app.harvester.companion.ThemePrefs
import app.harvester.companion.UHLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import mozilla.components.browser.engine.gecko.util.EngineDownloadDelegate
import mozilla.components.concept.engine.DefaultSettings
import mozilla.components.concept.engine.Engine
import mozilla.components.concept.engine.EngineSession.SafeBrowsingPolicy
import mozilla.components.concept.engine.EngineSession.TrackingProtectionPolicy
import mozilla.components.concept.engine.history.HistoryTrackingDelegate
import mozilla.components.concept.engine.mediaquery.PreferredColorScheme
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Live Global Privacy, Security, Media & Web Dark Mode Controller.
 * Slim host facade delegating engine settings synthesis to [UhGeckoEngineSettings].
 */
object UhPrivacyController {

    private val initialized = AtomicBoolean(false)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var engineRef: Engine? = null

    @Volatile
    private var activeTabUrl: String = ""

    @Volatile
    private var activeTabIsPrivate: Boolean = false

    fun init(ctx: Context, engine: Engine) {
        appContext = ctx.applicationContext
        engineRef = engine

        if (initialized.compareAndSet(false, true)) {
            UhShieldEngine.onCompiledRulesUpdated = {
                pushRuntimeConfigToExtension()
                appContext?.let { app ->
                    if (activeTabUrl.isNotBlank()) {
                        syncPerSiteEngineProtections(app, activeTabUrl, isPrivate = activeTabIsPrivate)
                    }
                }
            }
            UhShieldEngine.onLightweightConfigUpdated = {
                pushLightweightSettingsToExtension()
            }
            UhShieldEngine.onCnameBlockedDiscovered = { subdomain, target, isTracker ->
                GeckoWebExtensionBridge.pushCnameBlockedHost(subdomain, target, isTracker)
            }
        }
        applyAllToEngine(ctx)
    }

    fun isDarkModeActive(ctx: Context): Boolean = ThemePrefs.isDark(ctx)

    fun buildPreferredColorScheme(ctx: Context): PreferredColorScheme =
        UhGeckoEngineSettings.buildPreferredColorScheme(ctx)

    fun buildHttpsOnlyMode(ctx: Context): Engine.HttpsOnlyMode =
        UhGeckoEngineSettings.buildHttpsOnlyMode(ctx)

    fun buildStrictPrivateTrackingPolicy(): TrackingProtectionPolicy =
        UhGeckoEngineSettings.buildStrictPrivateTrackingPolicy()

    fun buildTrackingProtectionPolicy(ctx: Context): TrackingProtectionPolicy =
        UhGeckoEngineSettings.buildTrackingProtectionPolicy(ctx)

    fun buildSafeBrowsingPolicy(ctx: Context): Array<SafeBrowsingPolicy> =
        UhGeckoEngineSettings.buildSafeBrowsingPolicy(ctx)

    fun buildDohConfig(ctx: Context): Pair<Engine.DohSettingsMode, String> =
        UhGeckoEngineSettings.buildDohConfig(ctx)

    fun buildDefaultSettings(
        ctx: Context,
        downloadDelegate: EngineDownloadDelegate,
        historyDelegate: HistoryTrackingDelegate,
    ): DefaultSettings = UhGeckoEngineSettings.buildDefaultSettings(ctx, downloadDelegate, historyDelegate)

    fun syncPerSiteEngineProtections(ctx: Context, url: String, isPrivate: Boolean = false) {
        activeTabUrl = url
        activeTabIsPrivate = isPrivate
        UhGeckoEngineSettings.syncPerSiteEngineProtections(
            ctx = ctx,
            engine = engineRef,
            mainHandler = mainHandler,
            url = url,
            isPrivate = isPrivate,
        )
    }

    fun allowHttpFallbackForSite(ctx: Context, urlOrHost: String) {
        val app = ctx.applicationContext
        UhShieldEngine.addHttpException(urlOrHost)
        syncPerSiteEngineProtections(app, urlOrHost)
    }

    fun applyAllToEngine(ctx: Context, onApplied: (() -> Unit)? = null) {
        UhGeckoEngineSettings.applyAllToEngine(
            ctx = ctx,
            engine = engineRef,
            mainHandler = mainHandler,
            activeTabUrl = activeTabUrl,
            activeTabIsPrivate = activeTabIsPrivate,
            onApplied = onApplied,
        )
        pushLightweightSettingsToExtension()
        pushRuntimeConfigToExtension()
        GeckoWebExtensionBridge.pushWebDarkConfig(ctx)
    }

    fun applyTextScale(ctx: Context) =
        UhGeckoEngineSettings.applyTextScale(ctx, engineRef, mainHandler)

    fun forgetSiteData(ctx: Context, urlOrHost: String, onComplete: (() -> Unit)? = null) {
        val host = UhShieldEngine.normalizeHost(urlOrHost)
        if (host.isBlank()) {
            onComplete?.invoke()
            return
        }
        UhShieldEngine.resetHostStats(host)
        UhShieldEngine.clearRequestLogForHost(host)
        UhShieldEngine.clearJsBlockedForHost(host)
        mainHandler.post {
            try {
                engineRef?.clearData(
                    data = Engine.BrowsingData.select(
                        Engine.BrowsingData.AUTH_SESSIONS,
                        Engine.BrowsingData.ALL_SITE_DATA,
                    ),
                    host = host,
                    onSuccess = { onComplete?.invoke() },
                    onError = { onComplete?.invoke() },
                ) ?: onComplete?.invoke()
            } catch (_: Exception) {
                onComplete?.invoke()
            }
        }
    }

    fun purgePrivateSessionData(ctx: Context) {
        activeTabIsPrivate = false
        mainHandler.post {
            try {
                engineRef?.clearData(
                    data = Engine.BrowsingData.select(
                        Engine.BrowsingData.AUTH_SESSIONS,
                        Engine.BrowsingData.ALL_CACHES,
                    )
                )
            } catch (e: Exception) {
                UHLog.w("privacy", "Failed purging private session caches: ${e.message}")
            }
        }
        applyAllToEngine(ctx)
    }

    fun evictBounceTrackerHost(hostOrUrl: String) {
        val host = UhShieldEngine.normalizeHost(hostOrUrl)
        if (host.isBlank()) return
        mainHandler.post {
            try {
                engineRef?.clearData(
                    data = Engine.BrowsingData.select(Engine.BrowsingData.ALL_SITE_DATA),
                    host = host,
                )
            } catch (_: Exception) {}
        }
    }

    fun onTabClosedCheckAutoShred(ctx: Context, closedUrl: String, remainingTabUrls: List<String>) {
        if (!SettingsPrefs.getBool(ctx, SettingsPrefs.K_PG_AUTO_SHRED, false)) return
        val closedHost = UhShieldEngine.normalizeHost(closedUrl)
        if (closedHost.isBlank()) return
        val allowList = SettingsPrefs.getStringSet(ctx, SettingsPrefs.K_PG_AUTO_SHRED_ALLOW_HOSTS)
        if (closedHost in allowList) return
        val stillOpen = remainingTabUrls.any { UhShieldEngine.normalizeHost(it) == closedHost }
        if (!stillOpen) {
            forgetSiteData(ctx, closedHost)
        }
    }

    fun pushLightweightSettingsToExtension() {
        val ctx = appContext ?: return
        ioScope.launch {
            try {
                val cfg = UhShieldEngine.buildExtensionRuntimePayload(ctx)
                GeckoWebExtensionBridge.pushPrivacyRuntimeConfig(cfg)
            } catch (e: Exception) {
                UHLog.w("privacy", "Failed pushing lightweight privacy config: ${e.message}")
            }
        }
    }

    fun pushRuntimeConfigToExtension() {
        val ctx = appContext ?: return
        ioScope.launch {
            try {
                val chunks = UhShieldEngine.buildChunkedRuntimeMessages(ctx)
                GeckoWebExtensionBridge.pushChunkedPrivacyConfig(chunks)
            } catch (e: Exception) {
                UHLog.w("privacy", "Failed pushing chunked privacy config to bridge: ${e.message}")
            }
        }
    }
}

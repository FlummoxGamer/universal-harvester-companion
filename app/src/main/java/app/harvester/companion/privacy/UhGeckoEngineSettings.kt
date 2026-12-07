package app.harvester.companion.privacy

import android.content.Context
import android.os.Handler
import app.harvester.companion.SettingsPrefs
import app.harvester.companion.ThemePrefs
import app.harvester.companion.UHApp
import app.harvester.companion.UHLog
import mozilla.components.browser.engine.gecko.util.EngineDownloadDelegate
import mozilla.components.concept.engine.DefaultSettings
import mozilla.components.concept.engine.Engine
import mozilla.components.concept.engine.EngineSession.SafeBrowsingPolicy
import mozilla.components.concept.engine.EngineSession.TrackingProtectionPolicy
import mozilla.components.concept.engine.EngineSession.TrackingProtectionPolicy.CookiePolicy
import mozilla.components.concept.engine.EngineSession.TrackingProtectionPolicy.TrackingCategory
import mozilla.components.concept.engine.history.HistoryTrackingDelegate
import mozilla.components.concept.engine.mediaquery.PreferredColorScheme

/**
 * Slim engine & runtime privacy host delegating DoH resolution to [UhDohConfig]
 * and policy builders to [UhWebRtcAndTrackingPolicy].
 */
internal object UhGeckoEngineSettings {

    fun buildPreferredColorScheme(ctx: Context): PreferredColorScheme =
        UhWebRtcAndTrackingPolicy.buildPreferredColorScheme(ctx)

    fun buildHttpsOnlyMode(ctx: Context): Engine.HttpsOnlyMode =
        UhWebRtcAndTrackingPolicy.buildHttpsOnlyMode(ctx)

    fun buildStrictPrivateTrackingPolicy(): TrackingProtectionPolicy =
        UhWebRtcAndTrackingPolicy.buildStrictPrivateTrackingPolicy()

    fun buildTrackingProtectionPolicy(ctx: Context): TrackingProtectionPolicy =
        UhWebRtcAndTrackingPolicy.buildTrackingProtectionPolicy(ctx)

    fun buildSafeBrowsingPolicy(ctx: Context): Array<SafeBrowsingPolicy> =
        UhWebRtcAndTrackingPolicy.buildSafeBrowsingPolicy(ctx)

    fun buildDohConfig(ctx: Context): Pair<Engine.DohSettingsMode, String> =
        UhDohConfig.buildPair(ctx)

    fun buildDefaultSettings(
        ctx: Context,
        downloadDelegate: EngineDownloadDelegate,
        historyDelegate: HistoryTrackingDelegate,
    ): DefaultSettings {
        val doh = UhDohConfig.resolve(ctx)
        val clearUrls = SettingsPrefs.getBool(ctx, SettingsPrefs.K_PG_CLEAR_URLS, true)
        val backgroundPlay = SettingsPrefs.getBool(ctx, SettingsPrefs.K_BACKGROUND_PLAY, true)
        val gpc = SettingsPrefs.getBool(ctx, SettingsPrefs.K_ADV_GPC, true)
        val nativeFpp = SettingsPrefs.isAntiFingerprintEnabled(ctx)

        return DefaultSettings(
            remoteDebuggingEnabled = false,
            testingModeEnabled = false,
            downloadDelegate = downloadDelegate,
            preferredColorScheme = buildPreferredColorScheme(ctx),
            automaticFontSizeAdjustment = SettingsPrefs.isTextScaleAuto(ctx),
            fontInflationEnabled = SettingsPrefs.isTextScaleAuto(ctx),
            suspendMediaWhenInactive = !backgroundPlay,
            forceUserScalableContent = true,
            loginAutofillEnabled = false,
            enterpriseRootsEnabled = false,
            javascriptEnabled = true,
            trackingProtectionPolicy = buildTrackingProtectionPolicy(ctx),
            httpsOnlyMode = buildHttpsOnlyMode(ctx),
            globalPrivacyControlEnabled = gpc,
            fingerprintingProtection = nativeFpp,
            fingerprintingProtectionPrivateBrowsing = nativeFpp,
            queryParameterStripping = clearUrls,
            queryParameterStrippingPrivateBrowsing = true,
            dohSettingsMode = doh.mode,
            dohProviderUrl = doh.url,
            emailTrackerBlockingPrivateBrowsing = true,
            historyTrackingDelegate = historyDelegate,
        )
    }

    fun syncPerSiteEngineProtections(
        ctx: Context,
        engine: Engine?,
        mainHandler: Handler,
        url: String,
        isPrivate: Boolean,
    ) {
        val app = ctx.applicationContext
        val eng = engine ?: return
        val paused = !isPrivate && url.isNotBlank() && UhShieldEngine.isSitePaused(url)
        val shieldOff = !isPrivate && ShieldLevel.fromCode(
            SettingsPrefs.getInt(app, SettingsPrefs.K_PG_SHIELD_LEVEL, ShieldLevel.AGGRESSIVE.code)
        ) == ShieldLevel.OFF
        val httpExc = !isPrivate && url.isNotBlank() && UhShieldEngine.isHttpException(url)
        val baseClearUrls = SettingsPrefs.getBool(app, SettingsPrefs.K_PG_CLEAR_URLS, true)
        val nativeFpp = SettingsPrefs.isAntiFingerprintEnabled(app)
        val targetFingerprint = if (isPrivate) nativeFpp else (nativeFpp && !paused && !shieldOff)
        val geoIpSynced = targetFingerprint && UhGeoIpSyncManager.currentProfile(app) != null
        val targetQueryStrip = if (isPrivate) true else (baseClearUrls && !paused && !shieldOff)
        val targetHttpsMode = when {
            isPrivate -> Engine.HttpsOnlyMode.ENABLED
            httpExc || paused -> Engine.HttpsOnlyMode.ENABLED_PRIVATE_ONLY
            else -> buildHttpsOnlyMode(app)
        }
        val targetTrackingPolicy = when {
            isPrivate -> buildStrictPrivateTrackingPolicy()
            paused -> TrackingProtectionPolicy.select(
                trackingCategories = arrayOf(TrackingCategory.NONE),
                cookiePolicy = CookiePolicy.ACCEPT_ALL,
                cookiePurging = false,
            )
            else -> buildTrackingProtectionPolicy(app)
        }

        val applyNow = {
            try {
                val s = eng.settings
                if (s.fingerprintingProtection != targetFingerprint) {
                    s.fingerprintingProtection = targetFingerprint
                }
                s.fingerprintingProtectionPrivateBrowsing = nativeFpp
                val runtimeSettings = (app as? UHApp)?.components?.runtime?.settings
                UhAntiFingerprintPolicy.applyOverridesToRuntime(
                    runtimeSettings = runtimeSettings,
                    enabled = targetFingerprint || nativeFpp,
                    geoIpSynced = geoIpSynced,
                )
                if (s.queryParameterStripping != targetQueryStrip) {
                    s.queryParameterStripping = targetQueryStrip
                }
                s.queryParameterStrippingPrivateBrowsing = true
                if (s.httpsOnlyMode != targetHttpsMode) {
                    s.httpsOnlyMode = targetHttpsMode
                }
                s.trackingProtectionPolicy = targetTrackingPolicy
            } catch (e: Exception) {
                UHLog.w("privacy", "Error syncing per-site engine protections: ${e.message}")
            }
        }
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            applyNow()
        } else {
            mainHandler.post { applyNow() }
        }
    }

    fun applyAllToEngine(
        ctx: Context,
        engine: Engine?,
        mainHandler: Handler,
        activeTabUrl: String,
        activeTabIsPrivate: Boolean,
    ) {
        val app = ctx.applicationContext
        val eng = engine ?: return
        UhAntiFingerprintPolicy.stageModeAwareGeckoConfig(app)
        if (UhGeoIpSyncManager.isFeatureActive(app)) {
            UhGeoIpSyncManager.refreshIfEnabled(app)
        } else {
            UhGeoIpSyncManager.clear()
        }
        mainHandler.post {
            try {
                val s = eng.settings
                val doh = UhDohConfig.resolve(app)
                val clearUrls = SettingsPrefs.getBool(app, SettingsPrefs.K_PG_CLEAR_URLS, true)
                val backgroundPlay = SettingsPrefs.getBool(app, SettingsPrefs.K_BACKGROUND_PLAY, true)
                val gpc = SettingsPrefs.getBool(app, SettingsPrefs.K_ADV_GPC, true)
                val nativeFpp = SettingsPrefs.isAntiFingerprintEnabled(app)
                val geoIpSynced = nativeFpp && UhGeoIpSyncManager.currentProfile(app) != null

                val pausedActive = !activeTabIsPrivate && activeTabUrl.isNotBlank() && UhShieldEngine.isSitePaused(activeTabUrl)
                val shieldOffActive = !activeTabIsPrivate && ShieldLevel.fromCode(
                    SettingsPrefs.getInt(app, SettingsPrefs.K_PG_SHIELD_LEVEL, ShieldLevel.AGGRESSIVE.code)
                ) == ShieldLevel.OFF
                val httpExcActive = !activeTabIsPrivate && activeTabUrl.isNotBlank() && UhShieldEngine.isHttpException(activeTabUrl)

                s.trackingProtectionPolicy = when {
                    activeTabIsPrivate -> buildStrictPrivateTrackingPolicy()
                    pausedActive -> TrackingProtectionPolicy.select(
                        trackingCategories = arrayOf(TrackingCategory.NONE),
                        cookiePolicy = CookiePolicy.ACCEPT_ALL,
                        cookiePurging = false,
                    )
                    else -> buildTrackingProtectionPolicy(app)
                }
                s.safeBrowsingPolicy = buildSafeBrowsingPolicy(app)
                s.httpsOnlyMode = when {
                    activeTabIsPrivate -> Engine.HttpsOnlyMode.ENABLED
                    httpExcActive || pausedActive -> Engine.HttpsOnlyMode.ENABLED_PRIVATE_ONLY
                    else -> buildHttpsOnlyMode(app)
                }
                s.globalPrivacyControlEnabled = gpc
                s.fingerprintingProtection = if (activeTabIsPrivate) nativeFpp else (nativeFpp && !pausedActive && !shieldOffActive)
                s.fingerprintingProtectionPrivateBrowsing = nativeFpp
                s.queryParameterStripping = if (activeTabIsPrivate) true else (clearUrls && !pausedActive && !shieldOffActive)
                s.queryParameterStrippingPrivateBrowsing = true
                s.javascriptEnabled = true
                s.suspendMediaWhenInactive = !backgroundPlay
                s.preferredColorScheme = buildPreferredColorScheme(app)
                val runtimeSettings = (app as? UHApp)?.components?.runtime?.settings
                UhAntiFingerprintPolicy.applyOverridesToRuntime(
                    runtimeSettings = runtimeSettings,
                    enabled = nativeFpp,
                    geoIpSynced = geoIpSynced,
                )
                runtimeSettings?.preferredColorScheme = if (ThemePrefs.isDark(app)) {
                    org.mozilla.geckoview.GeckoRuntimeSettings.COLOR_SCHEME_DARK
                } else {
                    org.mozilla.geckoview.GeckoRuntimeSettings.COLOR_SCHEME_LIGHT
                }
                UhDohConfig.applyToEngineAndRuntime(s, runtimeSettings, doh)
                UhWebRtcAndTrackingPolicy.applyContentBlockingRuntimeSettings(app, runtimeSettings)
                applyTextScale(app, eng, mainHandler)
            } catch (e: Exception) {
                UHLog.w("privacy", "Error applying live settings to GeckoEngine: ${e.message}")
            }
        }
    }

    fun applyTextScale(ctx: Context, engine: Engine?, mainHandler: Handler) =
        UhWebRtcAndTrackingPolicy.applyTextScale(ctx, engine, mainHandler)
}

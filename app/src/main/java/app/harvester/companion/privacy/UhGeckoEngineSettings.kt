package app.harvester.companion.privacy

import android.content.Context
import android.os.Handler
import app.harvester.companion.GeckoWebExtensionBridge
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
import mozilla.components.concept.engine.Settings
import mozilla.components.concept.engine.history.HistoryTrackingDelegate
import mozilla.components.concept.engine.mediaquery.PreferredColorScheme

enum class DohProvider(val code: Int, val label: String, val url: String) {
    OFF(0, "Off (System DNS)", ""),
    CLOUDFLARE(1, "Cloudflare (1.1.1.1)", "https://mozilla.cloudflare-dns.com/dns-query"),
    QUAD9(2, "Quad9 (Malware Blocking)", "https://dns.quad9.net/dns-query"),
    ADGUARD(3, "AdGuard DNS (Ad & Tracker)", "https://dns.adguard-dns.com/dns-query"),
    NEXTDNS(4, "NextDNS", "https://dns.nextdns.io/dns-query"),
    CUSTOM(5, "Custom DoH Server", "");

    companion object {
        fun fromCode(code: Int): DohProvider = entries.firstOrNull { it.code == code } ?: OFF
    }
}

enum class WebRtcPolicy(val code: Int, val label: String, val summary: String, val geckoPolicy: String) {
    DEFAULT(0, "Default", "Allow standard WebRTC connections", "default"),
    DISABLE_NON_PROXIED_UDP(
        1,
        "Protect Local IP (Recommended)",
        "Hide local LAN IP on public networks",
        "default_public_interface_only",
    ),
    PROXY_ONLY(
        2,
        "Proxy / Relay Only",
        "Disable non-proxied UDP (best with VPN)",
        "disable_non_proxied_udp",
    ),
    BLOCK_ALL(
        3,
        "Block WebRTC Completely",
        "Disable RTCPeerConnection on all sites",
        "disable_non_proxied_udp",
    );

    companion object {
        fun fromCode(code: Int): WebRtcPolicy = entries.firstOrNull { it.code == code } ?: DISABLE_NON_PROXIED_UDP
    }
}

/**
 * GeckoEngine & GeckoRuntime configuration builder and live synchronizer extracted from [UhPrivacyController].
 * Keeps GeckoView's RFP strict in Private Browsing while relying on uh_bridge hybrid farbling
 * on normal tabs so Cloudflare Turnstile & verification challenges never enter infinite loops.
 */
internal object UhGeckoEngineSettings {

    fun buildPreferredColorScheme(ctx: Context): PreferredColorScheme {
        return if (ThemePrefs.isDark(ctx)) PreferredColorScheme.Dark else PreferredColorScheme.Light
    }

    fun buildHttpsOnlyMode(ctx: Context): Engine.HttpsOnlyMode {
        val rawMode = SettingsPrefs.getInt(ctx, SettingsPrefs.K_PG_HTTPS_MODE, -1)
        val effective = if (rawMode >= 0) {
            rawMode
        } else {
            if (SettingsPrefs.getBool(ctx, SettingsPrefs.K_PG_HTTPS, true)) 2 else 1
        }
        return when (effective) {
            2 -> Engine.HttpsOnlyMode.ENABLED
            else -> Engine.HttpsOnlyMode.ENABLED_PRIVATE_ONLY
        }
    }

    fun buildStrictPrivateTrackingPolicy(): TrackingProtectionPolicy {
        return TrackingProtectionPolicy.select(
            trackingCategories = arrayOf(TrackingCategory.STRICT),
            cookiePolicy = CookiePolicy.ACCEPT_FIRST_PARTY_AND_ISOLATE_OTHERS,
            strictSocialTrackingProtection = true,
            cookiePurging = true,
            allowListBaselineTrackingProtection = true,
            allowListConvenienceTrackingProtection = false,
        )
    }

    fun buildTrackingProtectionPolicy(ctx: Context): TrackingProtectionPolicy {
        val shieldLevel = ShieldLevel.fromCode(
            SettingsPrefs.getInt(ctx, SettingsPrefs.K_PG_SHIELD_LEVEL, ShieldLevel.AGGRESSIVE.code)
        )
        val antiFingerprint = SettingsPrefs.getBool(ctx, SettingsPrefs.K_PG_FINGERPRINT, true)
        val cookieChoice = SettingsPrefs.getInt(ctx, SettingsPrefs.K_PG_COOKIES, 0)
        val cookiePolicy = when (cookieChoice) {
            1 -> CookiePolicy.ACCEPT_ONLY_FIRST_PARTY
            2 -> CookiePolicy.ACCEPT_NONE
            3 -> CookiePolicy.ACCEPT_ALL
            else -> CookiePolicy.ACCEPT_FIRST_PARTY_AND_ISOLATE_OTHERS
        }

        if (shieldLevel == ShieldLevel.OFF && !antiFingerprint) {
            return TrackingProtectionPolicy.select(
                trackingCategories = arrayOf(TrackingCategory.NONE),
                cookiePolicy = cookiePolicy,
                cookiePurging = false,
            )
        }

        val categories = if (shieldLevel == ShieldLevel.AGGRESSIVE) {
            arrayOf(TrackingCategory.STRICT)
        } else {
            arrayOf(TrackingCategory.RECOMMENDED)
        }

        return TrackingProtectionPolicy.select(
            trackingCategories = categories,
            cookiePolicy = cookiePolicy,
            strictSocialTrackingProtection = shieldLevel == ShieldLevel.AGGRESSIVE,
            cookiePurging = true,
            allowListBaselineTrackingProtection = true,
            allowListConvenienceTrackingProtection = shieldLevel != ShieldLevel.AGGRESSIVE,
        )
    }

    fun buildSafeBrowsingPolicy(ctx: Context): Array<SafeBrowsingPolicy> {
        val enabled = SettingsPrefs.getBool(ctx, SettingsPrefs.K_ADV_SAFE_BROWSING, true)
        return if (enabled) arrayOf(SafeBrowsingPolicy.RECOMMENDED) else arrayOf(SafeBrowsingPolicy.NONE)
    }

    fun buildDohConfig(ctx: Context): Pair<Engine.DohSettingsMode, String> {
        val provider = DohProvider.fromCode(SettingsPrefs.getInt(ctx, SettingsPrefs.K_ADV_DOH_PROVIDER, DohProvider.OFF.code))
        if (provider == DohProvider.OFF) {
            return Engine.DohSettingsMode.DEFAULT to ""
        }
        val url = if (provider == DohProvider.CUSTOM) {
            SettingsPrefs.getString(ctx, SettingsPrefs.K_ADV_DOH_CUSTOM_URL, "").trim()
        } else {
            provider.url
        }
        if (!url.startsWith("https://")) {
            return Engine.DohSettingsMode.DEFAULT to ""
        }
        return Engine.DohSettingsMode.INCREASED to url
    }

    fun buildDefaultSettings(
        ctx: Context,
        downloadDelegate: EngineDownloadDelegate,
        historyDelegate: HistoryTrackingDelegate,
    ): DefaultSettings {
        val (dohMode, dohUrl) = buildDohConfig(ctx)
        val clearUrls = SettingsPrefs.getBool(ctx, SettingsPrefs.K_PG_CLEAR_URLS, true)
        val backgroundPlay = SettingsPrefs.getBool(ctx, SettingsPrefs.K_BACKGROUND_PLAY, true)
        val gpc = SettingsPrefs.getBool(ctx, SettingsPrefs.K_ADV_GPC, true)

        // Normal tabs keep GeckoView's RFP disabled so Turnstile/anti-bot checks don't loop on
        // timezone/window-size spoofing while uh_bridge handles hybrid per-origin anti-fingerprinting.
        // Strict Gecko RFP stays enabled in Private Browsing.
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
            fingerprintingProtection = false,
            fingerprintingProtectionPrivateBrowsing = true,
            queryParameterStripping = clearUrls,
            queryParameterStrippingPrivateBrowsing = true,
            dohSettingsMode = dohMode,
            dohProviderUrl = dohUrl,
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
        val host = UhShieldEngine.normalizeHost(url)
        val autoCompat = !isPrivate && host.isNotBlank() && UhNavigationCompatState.isHostAutoCompat(host)
        val paused = !isPrivate && (autoCompat || (url.isNotBlank() && UhShieldEngine.isSitePaused(url)))
        val shieldOff = !isPrivate && ShieldLevel.fromCode(
            SettingsPrefs.getInt(app, SettingsPrefs.K_PG_SHIELD_LEVEL, ShieldLevel.AGGRESSIVE.code)
        ) == ShieldLevel.OFF
        val httpExc = !isPrivate && url.isNotBlank() && UhShieldEngine.isHttpException(url)
        val baseClearUrls = SettingsPrefs.getBool(app, SettingsPrefs.K_PG_CLEAR_URLS, true)
        val targetFingerprint = isPrivate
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
                s.fingerprintingProtectionPrivateBrowsing = true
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
        mainHandler.post {
            try {
                val s = eng.settings
                val (dohMode, dohUrl) = buildDohConfig(app)
                val clearUrls = SettingsPrefs.getBool(app, SettingsPrefs.K_PG_CLEAR_URLS, true)
                val cookieBanners = SettingsPrefs.getBool(app, SettingsPrefs.K_PG_COOKIE_BANNERS, true)
                val backgroundPlay = SettingsPrefs.getBool(app, SettingsPrefs.K_BACKGROUND_PLAY, true)
                val gpc = SettingsPrefs.getBool(app, SettingsPrefs.K_ADV_GPC, true)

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
                s.fingerprintingProtection = activeTabIsPrivate
                s.fingerprintingProtectionPrivateBrowsing = true
                s.queryParameterStripping = if (activeTabIsPrivate) true else (clearUrls && !pausedActive && !shieldOffActive)
                s.queryParameterStrippingPrivateBrowsing = true
                s.javascriptEnabled = true
                s.suspendMediaWhenInactive = !backgroundPlay
                s.preferredColorScheme = buildPreferredColorScheme(app)
                (app as? UHApp)?.components?.runtime?.settings?.preferredColorScheme = if (ThemePrefs.isDark(app)) {
                    org.mozilla.geckoview.GeckoRuntimeSettings.COLOR_SCHEME_DARK
                } else {
                    org.mozilla.geckoview.GeckoRuntimeSettings.COLOR_SCHEME_LIGHT
                }
                s.dohSettingsMode = dohMode
                if (dohUrl.isNotBlank()) {
                    s.dohProviderUrl = dohUrl
                }
                applyNativeCookieBannerModeIfSupported(s, cookieBanners)
                applyNativeEchIfSupported(s, dohUrl.isNotBlank())
                applyTextScale(app, eng, mainHandler)
            } catch (e: Exception) {
                UHLog.w("privacy", "Error applying live settings to GeckoEngine: ${e.message}")
            }
        }
    }

    fun applyTextScale(ctx: Context, engine: Engine?, mainHandler: Handler) {
        val app = ctx.applicationContext
        val isAuto = SettingsPrefs.isTextScaleAuto(app)
        val scalePercent = SettingsPrefs.getTextScale(app)
        val factor = (scalePercent / 100f).coerceIn(0.5f, 2.0f)

        mainHandler.post {
            try {
                if (engine != null) {
                    val s = engine.settings
                    s.forceUserScalableContent = true
                    s.automaticFontSizeAdjustment = isAuto
                    s.fontInflationEnabled = isAuto
                    if (!isAuto) {
                        try {
                            val setFactor = s.javaClass.methods.firstOrNull {
                                it.name == "setFontSizeFactor" && it.parameterTypes.size == 1
                            }
                            setFactor?.invoke(s, factor)
                        } catch (_: Exception) {}
                    }
                }
            } catch (e: Exception) {
                UHLog.w("accessibility", "Error updating engine settings text scale: ${e.message}")
            }

            try {
                val components = (app as? UHApp)?.components
                val runtime = components?.runtime
                if (runtime != null) {
                    val rSettings = runtime.settings
                    try {
                        val setAutoMethod = rSettings.javaClass.getMethod(
                            "setAutomaticFontSizeAdjustment",
                            Boolean::class.javaPrimitiveType,
                        )
                        setAutoMethod.invoke(rSettings, isAuto)
                    } catch (_: Exception) {}

                    if (!isAuto) {
                        try {
                            val setFactorMethod = rSettings.javaClass.getMethod(
                                "setFontSizeFactor",
                                Float::class.javaPrimitiveType,
                            )
                            setFactorMethod.invoke(rSettings, factor)
                        } catch (_: Exception) {}
                    }
                }
            } catch (e: Exception) {
                UHLog.w("accessibility", "Error updating runtime text scale: ${e.message}")
            }

            GeckoWebExtensionBridge.applyGlobalZoom(100)
        }
    }

    private fun applyNativeCookieBannerModeIfSupported(settings: Settings, enabled: Boolean) {
        try {
            val modeClass = Class.forName("mozilla.components.concept.engine.EngineSession\$CookieBannerHandlingMode")
            val constants = modeClass.enumConstants ?: return
            val targetName = if (enabled) "REJECT_OR_ACCEPT_ALL" else "DISABLED"
            val targetValue = constants.firstOrNull { (it as? Enum<*>)?.name == targetName } ?: return

            settings.javaClass.methods
                .firstOrNull { it.name == "setCookieBannerHandlingMode" && it.parameterTypes.size == 1 }
                ?.invoke(settings, targetValue)
            settings.javaClass.methods
                .firstOrNull { it.name == "setCookieBannerHandlingModePrivateBrowsing" && it.parameterTypes.size == 1 }
                ?.invoke(settings, targetValue)
        } catch (_: Throwable) {}
    }

    private fun applyNativeEchIfSupported(settings: Settings, dohActive: Boolean) {
        if (!dohActive) return
        try {
            settings.javaClass.methods
                .firstOrNull { it.name == "setEncryptedClientHelloEnabled" && it.parameterTypes.size == 1 }
                ?.invoke(settings, true)
        } catch (_: Throwable) {}
    }
}

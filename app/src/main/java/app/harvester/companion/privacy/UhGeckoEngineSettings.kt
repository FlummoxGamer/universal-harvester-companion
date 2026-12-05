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

enum class DohTier(val title: String, val subtitle: String) {
    PRIVACY_ADBLOCK("Tier 1 · Privacy, Ads & Malware", "Encrypted DNS with built-in ad, tracker & threat blocking"),
    SECURITY("Tier 2 · Threat & Malware Security", "Blocks malicious & phishing domains without ad filtering"),
    UNFILTERED("Tier 3 · Fast Unfiltered DNS", "Encrypted DNS resolution only, no domain filtering"),
    OTHER("Custom & System", "Custom HTTPS resolver or device network DNS"),
}

enum class DohProvider(
    val code: Int,
    val label: String,
    val summary: String,
    val url: String,
    val tier: DohTier,
    val recommended: Boolean = false,
) {
    SMART_AUTO(
        code = 8,
        label = "AdGuard DNS · Smart Auto",
        summary = "VPN-safe: blocks ads/trackers & ISP blocks, auto-pauses when VPN is active",
        url = "https://dns.adguard-dns.com/dns-query",
        tier = DohTier.PRIVACY_ADBLOCK,
        recommended = true,
    ),
    ADGUARD(
        code = 3,
        label = "AdGuard DNS (Always On)",
        summary = "Always-on encrypted DNS blocking ads, trackers & malware",
        url = "https://dns.adguard-dns.com/dns-query",
        tier = DohTier.PRIVACY_ADBLOCK,
    ),
    CONTROL_D(
        code = 4,
        label = "Control D (Ads & Malware)",
        summary = "Blocks ads, trackers & malicious domains",
        url = "https://freedns.controld.com/p2",
        tier = DohTier.PRIVACY_ADBLOCK,
    ),
    QUAD9(
        code = 2,
        label = "Quad9",
        summary = "Swiss zero-log malware & phishing protection",
        url = "https://dns.quad9.net/dns-query",
        tier = DohTier.SECURITY,
    ),
    CLOUDFLARE_SECURITY(
        code = 6,
        label = "Cloudflare Security",
        summary = "Fast resolver with malware-only protection (no ad blocking)",
        url = "https://security.cloudflare-dns.com/dns-query",
        tier = DohTier.SECURITY,
    ),
    CLOUDFLARE(
        code = 1,
        label = "Cloudflare (Unfiltered)",
        summary = "Ultra-fast encrypted DNS with no ad or malware filtering",
        url = "https://cloudflare-dns.com/dns-query",
        tier = DohTier.UNFILTERED,
    ),
    GOOGLE(
        code = 7,
        label = "Google Public DNS",
        summary = "Global high-reliability unfiltered resolver",
        url = "https://dns.google/dns-query",
        tier = DohTier.UNFILTERED,
    ),
    CUSTOM(
        code = 5,
        label = "Custom DoH Server",
        summary = "Use your own HTTPS DNS endpoint",
        url = "",
        tier = DohTier.OTHER,
    ),
    OFF(
        code = 0,
        label = "Off (System DNS · Default)",
        summary = "Respects device DNS, Private DNS & VPNs with zero conflict",
        url = "",
        tier = DohTier.OTHER,
    );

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
 * Engine & runtime privacy configuration builder and live synchronizer.
 * Keeps strict engine RFP in Private Browsing while relying on per-origin session farbling
 * on normal tabs so verification challenges never loop.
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
        SettingsPrefs.runDefaultsMigrationIfNeeded(ctx)
        val provider = DohProvider.fromCode(
            SettingsPrefs.getInt(ctx, SettingsPrefs.K_ADV_DOH_PROVIDER, DohProvider.OFF.code)
        )
        if (provider == DohProvider.OFF) {
            return Engine.DohSettingsMode.DEFAULT to ""
        }
        if (provider == DohProvider.SMART_AUTO && VpnNetworkMonitor.isVpnOrPrivateDnsActive(ctx)) {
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

        // Normal tabs rely on per-origin session farbling while Private Browsing enables strict engine RFP.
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
        val paused = !isPrivate && url.isNotBlank() && UhShieldEngine.isSitePaused(url)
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
                s.dohProviderUrl = dohUrl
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
        try {
            settings.javaClass.methods
                .firstOrNull { it.name == "setEncryptedClientHelloEnabled" && it.parameterTypes.size == 1 }
                ?.invoke(settings, dohActive)
        } catch (_: Throwable) {}
    }
}

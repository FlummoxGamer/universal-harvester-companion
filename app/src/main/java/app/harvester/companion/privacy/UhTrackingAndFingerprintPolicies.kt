package app.harvester.companion.privacy

import android.content.Context
import android.os.Handler
import app.harvester.companion.SettingsPrefs
import app.harvester.companion.ThemePrefs
import app.harvester.companion.UHLog
import java.io.File
import mozilla.components.concept.engine.Engine
import mozilla.components.concept.engine.EngineSession.SafeBrowsingPolicy
import mozilla.components.concept.engine.EngineSession.TrackingProtectionPolicy
import mozilla.components.concept.engine.EngineSession.TrackingProtectionPolicy.CookiePolicy
import mozilla.components.concept.engine.EngineSession.TrackingProtectionPolicy.TrackingCategory
import mozilla.components.concept.engine.mediaquery.PreferredColorScheme
import org.mozilla.geckoview.GeckoRuntimeSettings

// --- Section: UhAntiFingerprintPolicy ---

/**
 * Coordinates full-strength native GeckoView C++ fingerprinting protection (nsRFPService),
 * automatic native UTC enforcement, network supercookie partitioning, cold-start config
 * staging, and automatic WebRTC Relay Only floor elevation.
 */
object UhAntiFingerprintPolicy {

    // Full C++ FPP including native +JSDateTimeUTC and +CanvasRandomization, while preserving
    // dark theme, Widevine DRM playback, and crowd-blended per-domain UA / screen parity.
    private const val FULL_FPP_OVERRIDES =
        "+AllTargets,+CanvasRandomization,-CanvasImageExtractionPrompt," +
            "-CSSPrefersColorScheme,-HttpUserAgent,-MediaCapabilities," +
            "-WindowOuterSize,-ScreenRect"

    fun isEnabled(ctx: Context): Boolean = SettingsPrefs.isAntiFingerprintEnabled(ctx)

    fun overridesFor(enabled: Boolean): String = if (enabled) FULL_FPP_OVERRIDES else ""

    /**
     * Resolves the active WebRTC IP policy as the stricter of the user's saved choice
     * and the Relay Only floor enforced whenever Anti-Fingerprinting is enabled.
     */
    fun resolveEffectiveWebRtcPolicy(ctx: Context): WebRtcPolicy {
        val savedCode = SettingsPrefs.getInt(
            ctx,
            SettingsPrefs.K_ADV_WEBRTC_POLICY,
            WebRtcPolicy.DISABLE_NON_PROXIED_UDP.code,
        )
        val floorCode = if (isEnabled(ctx)) WebRtcPolicy.RELAY_ONLY.code else WebRtcPolicy.DEFAULT.code
        return WebRtcPolicy.fromCode(maxOf(savedCode, floorCode))
    }

    fun isWebRtcElevatedByAntiFp(ctx: Context): Boolean {
        val savedCode = SettingsPrefs.getInt(
            ctx,
            SettingsPrefs.K_ADV_WEBRTC_POLICY,
            WebRtcPolicy.DISABLE_NON_PROXIED_UDP.code,
        )
        return resolveEffectiveWebRtcPolicy(ctx).code > savedCode
    }

    /** Applies C++ nsRFPService overrides directly onto GeckoRuntimeSettings (startup and live). */
    fun applyOverridesToRuntime(runtimeSettings: GeckoRuntimeSettings?, enabled: Boolean) {
        if (runtimeSettings == null) return
        val overrides = overridesFor(enabled)
        runCatching {
            runtimeSettings.setFingerprintingProtectionOverrides(overrides)
        }.onFailure { err ->
            UHLog.w("privacy", "Failed applying runtime FPP overrides: ${err.message}")
        }
    }

    /**
     * Stages geckoview-config.yaml into filesDir with dynamic C++ prefs matching the user's
     * saved Anti-Fingerprinting toggle so cold launches boot with exact native protections.
     */
    fun stageModeAwareGeckoConfig(appCtx: Context): String? {
        return try {
            val enabled = isEnabled(appCtx)
            val overrides = overridesFor(enabled)
            val fontVisibility = if (enabled) 1 else 3
            val timerMicros = 200
            val effectiveWebRtc = resolveEffectiveWebRtcPolicy(appCtx)
            val forceProxyOnly = effectiveWebRtc.code >= WebRtcPolicy.RELAY_ONLY.code

            val baseYaml = appCtx.assets.open("geckoview-config.yaml")
                .bufferedReader()
                .use { it.readText() }

            val amoledActive = ThemePrefs.isAmoled(appCtx)
            val darkBgHex = if (amoledActive) "\"#000000\"" else "\"#121316\""
            val disableBackdropFilter = SettingsPrefs.getBool(appCtx, SettingsPrefs.K_ADV_DISABLE_BACKDROP_FILTER, false)

            val dynamicOverrides = linkedMapOf(
                "privacy.fingerprintingProtection" to enabled.toString(),
                "privacy.fingerprintingProtection.pbmode" to enabled.toString(),
                "privacy.fingerprintingProtection.overrides" to "\"$overrides\"",
                "privacy.resistFingerprinting.randomization.daily_reset.enabled" to enabled.toString(),
                "privacy.resistFingerprinting.randomization.daily_reset.private.enabled" to enabled.toString(),
                "privacy.partition.network_state.ocsp_cache" to enabled.toString(),
                "privacy.partition.bloburl_per_partition_key" to enabled.toString(),
                "security.tls.enable_0rtt_data" to (!enabled).toString(),
                "network.http.http3.enable_0rtt" to (!enabled).toString(),
                "network.process.enabled" to "true",
                "network.predictor.enabled" to (!enabled).toString(),
                "network.http.speculative-parallel-limit" to if (enabled) "2" else "6",
                "layout.css.font-visibility.standard" to fontVisibility.toString(),
                "layout.css.font-visibility.private" to fontVisibility.toString(),
                "layout.css.font-visibility.resistFingerprinting" to "1",
                "layout.css.backdrop-filter.enabled" to (!disableBackdropFilter).toString(),
                "image.multithreaded_decoding.limit" to "4",
                "apz.frame_delay.enabled" to "false",
                "apz.android.chrome_fling_physics.friction" to "\"0.015\"",
                "browser.display.background_color.dark" to darkBgHex,
                "dom.netinfo.enabled" to (!enabled).toString(),
                "dom.battery.enabled" to "false",
                "dom.gamepad.enabled" to (!enabled).toString(),
                "device.sensors.enabled" to (!enabled).toString(),
                "media.webspeech.synth.enabled" to (!enabled).toString(),
                "privacy.reduceTimerPrecision" to enabled.toString(),
                "privacy.resistFingerprinting.reduceTimerPrecision.microseconds" to timerMicros.toString(),
                "media.peerconnection.ice.default_address_only" to (effectiveWebRtc.code >= 1).toString(),
                "media.peerconnection.ice.no_host" to (effectiveWebRtc.code >= 1).toString(),
                "media.peerconnection.ice.proxy_only_if_behind_proxy" to forceProxyOnly.toString(),
                "media.peerconnection.ice.relay_only" to forceProxyOnly.toString(),
                "media.peerconnection.ice.obfuscate_host_addresses" to (effectiveWebRtc.code >= 1).toString(),
                "geo.enabled" to (!enabled).toString(),
                "network.trr.disable-ECS" to "true",
                "network.http.referer.XOriginPolicy" to "0",
                "network.http.referer.XOriginTrimmingPolicy" to if (enabled) "2" else "0",
            )

            val rendered = mergeYamlPrefs(baseYaml, dynamicOverrides)
            val outFile = File(appCtx.filesDir, "geckoview-config.yaml")
            val bytes = rendered.toByteArray(Charsets.UTF_8)
            if (!outFile.exists() || !outFile.readBytes().contentEquals(bytes)) {
                outFile.writeBytes(bytes)
            }
            outFile.absolutePath
        } catch (e: Exception) {
            UHLog.w("gecko", "Failed staging mode-aware geckoview-config.yaml: ${e.message}")
            null
        }
    }

    private fun mergeYamlPrefs(baseYaml: String, overrides: Map<String, String>): String {
        val seenKeys = HashSet<String>(overrides.size)
        val out = StringBuilder(baseYaml.length + 512)
        for (rawLine in baseYaml.lines()) {
            val trimmed = rawLine.trim()
            val colonIdx = trimmed.indexOf(':')
            if (rawLine.startsWith("  ") && colonIdx > 0 && !trimmed.startsWith("#")) {
                val key = trimmed.substring(0, colonIdx).trim()
                val replacement = overrides[key]
                if (replacement != null) {
                    out.append("  ").append(key).append(": ").append(replacement).append('\n')
                    seenKeys.add(key)
                    continue
                }
            }
            out.append(rawLine).append('\n')
        }
        for ((key, value) in overrides) {
            if (key !in seenKeys) {
                out.append("  ").append(key).append(": ").append(value).append('\n')
            }
        }
        return out.toString()
    }
}

// --- Section: UhWebRtcAndTrackingPolicy ---

/**
 * WebRTC IP-leak hardening policy options exposed in Advanced Settings.
 */
enum class WebRtcPolicy(
    val code: Int,
    val label: String,
    val summary: String,
) {
    DEFAULT(0, "Standard", "Allow standard WebRTC media routing"),
    DISABLE_NON_PROXIED_UDP(1, "Hide Local IP", "Block local LAN IP leaks while keeping calls working"),
    RELAY_ONLY(2, "Relay Only", "Force WebRTC through proxy or relay servers only"),
    BLOCK_ALL(3, "Block WebRTC", "Restrict non-proxied WebRTC peer connections");

    companion object {
        fun fromCode(code: Int): WebRtcPolicy = entries.firstOrNull { it.code == code } ?: DISABLE_NON_PROXIED_UDP
    }
}

/**
 * Builds GeckoView tracking protection, HTTPS-Only, Safe Browsing, color scheme,
 * cookie-banner, and text-scale engine settings.
 */
internal object UhWebRtcAndTrackingPolicy {

    fun buildPreferredColorScheme(ctx: Context): PreferredColorScheme {
        return if (ThemePrefs.isDark(ctx)) {
            PreferredColorScheme.Dark
        } else {
            PreferredColorScheme.Light
        }
    }

    fun buildHttpsOnlyMode(ctx: Context): Engine.HttpsOnlyMode {
        val mode = SettingsPrefs.getInt(ctx, SettingsPrefs.K_PG_HTTPS_MODE, 2)
        val legacy = SettingsPrefs.getBool(ctx, SettingsPrefs.K_PG_HTTPS, true)
        return when {
            !legacy && mode == 0 -> Engine.HttpsOnlyMode.DISABLED
            mode == 0 -> Engine.HttpsOnlyMode.DISABLED
            mode == 1 -> Engine.HttpsOnlyMode.ENABLED_PRIVATE_ONLY
            else -> Engine.HttpsOnlyMode.ENABLED
        }
    }

    fun buildStrictPrivateTrackingPolicy(): TrackingProtectionPolicy {
        return TrackingProtectionPolicy.select(
            trackingCategories = arrayOf(
                TrackingCategory.AD,
                TrackingCategory.ANALYTICS,
                TrackingCategory.SOCIAL,
                TrackingCategory.CRYPTOMINING,
                TrackingCategory.FINGERPRINTING,
                TrackingCategory.SCRIPTS_AND_SUB_RESOURCES,
            ),
            cookiePolicy = CookiePolicy.ACCEPT_FIRST_PARTY_AND_ISOLATE_OTHERS,
            cookiePurging = true,
            strictSocialTrackingProtection = true,
        )
    }

    fun buildTrackingProtectionPolicy(ctx: Context): TrackingProtectionPolicy {
        val level = ShieldLevel.fromCode(
            SettingsPrefs.getInt(ctx, SettingsPrefs.K_PG_SHIELD_LEVEL, ShieldLevel.AGGRESSIVE.code)
        )
        val cookieMode = SettingsPrefs.getInt(ctx, SettingsPrefs.K_PG_COOKIES, 0)
        val antiFp = SettingsPrefs.isAntiFingerprintEnabled(ctx)

        val cookiePolicy = when (cookieMode) {
            1 -> CookiePolicy.ACCEPT_ONLY_FIRST_PARTY
            2 -> CookiePolicy.ACCEPT_NONE
            3 -> CookiePolicy.ACCEPT_ALL
            else -> CookiePolicy.ACCEPT_FIRST_PARTY_AND_ISOLATE_OTHERS
        }

        if (level == ShieldLevel.OFF) {
            return TrackingProtectionPolicy.select(
                trackingCategories = arrayOf(TrackingCategory.NONE),
                cookiePolicy = cookiePolicy,
                cookiePurging = false,
            )
        }

        val categories = mutableListOf(
            TrackingCategory.AD,
            TrackingCategory.ANALYTICS,
            TrackingCategory.SOCIAL,
            TrackingCategory.CRYPTOMINING,
        )
        if (antiFp) {
            categories.add(TrackingCategory.FINGERPRINTING)
        }
        if (level == ShieldLevel.AGGRESSIVE) {
            categories.add(TrackingCategory.SCRIPTS_AND_SUB_RESOURCES)
        }

        return TrackingProtectionPolicy.select(
            trackingCategories = categories.toTypedArray(),
            cookiePolicy = cookiePolicy,
            cookiePurging = true,
            strictSocialTrackingProtection = level == ShieldLevel.AGGRESSIVE,
        )
    }

    fun buildSafeBrowsingPolicy(ctx: Context): Array<SafeBrowsingPolicy> {
        val enabled = SettingsPrefs.getBool(ctx, SettingsPrefs.K_ADV_SAFE_BROWSING, true)
        return if (enabled) {
            arrayOf(SafeBrowsingPolicy.RECOMMENDED)
        } else {
            arrayOf(SafeBrowsingPolicy.NONE)
        }
    }

    /**
     * Applies bounce tracking protection and ETP allowlist toggles onto GeckoView's
     * runtime ContentBlocking settings when supported by the installed engine version.
     */
    fun applyContentBlockingRuntimeSettings(ctx: Context, runtimeSettings: Any?) {
        if (runtimeSettings == null) return
        val level = ShieldLevel.fromCode(
            SettingsPrefs.getInt(ctx, SettingsPrefs.K_PG_SHIELD_LEVEL, ShieldLevel.AGGRESSIVE.code)
        )
        val bounceMode = if (level == ShieldLevel.OFF) 0 else 1
        val useAllowLists = level == ShieldLevel.STANDARD
        runCatching {
            val cb = runtimeSettings.javaClass.getMethod("getContentBlocking").invoke(runtimeSettings)
                ?: return
            runCatching {
                cb.javaClass.getMethod("setBounceTrackingProtectionMode", Int::class.javaPrimitiveType)
                    .invoke(cb, bounceMode)
            }
            runCatching {
                cb.javaClass.getMethod("setAllowListBaselineTrackingProtection", Boolean::class.javaPrimitiveType)
                    .invoke(cb, useAllowLists)
            }
            runCatching {
                cb.javaClass.getMethod("setAllowListConvenienceTrackingProtection", Boolean::class.javaPrimitiveType)
                    .invoke(cb, useAllowLists)
            }
        }
    }

    fun applyTextScale(ctx: Context, engine: Engine?, mainHandler: Handler) {
        val eng = engine ?: return
        val app = ctx.applicationContext
        val auto = SettingsPrefs.isTextScaleAuto(app)
        val scalePercent = SettingsPrefs.getTextScale(app)
        mainHandler.post {
            try {
                val s = eng.settings
                s.automaticFontSizeAdjustment = auto
                s.fontInflationEnabled = auto
                s.fontSizeFactor = if (auto) null else (scalePercent / 100f)
            } catch (e: Exception) {
                UHLog.w("privacy", "Failed applying text scale: ${e.message}")
            }
        }
    }
}

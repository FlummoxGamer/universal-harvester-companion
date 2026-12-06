package app.harvester.companion.privacy

import android.content.Context
import android.os.Handler
import app.harvester.companion.SettingsPrefs
import app.harvester.companion.ThemePrefs
import app.harvester.companion.UHLog
import mozilla.components.concept.engine.Engine
import mozilla.components.concept.engine.EngineSession.SafeBrowsingPolicy
import mozilla.components.concept.engine.EngineSession.TrackingProtectionPolicy
import mozilla.components.concept.engine.EngineSession.TrackingProtectionPolicy.CookiePolicy
import mozilla.components.concept.engine.EngineSession.TrackingProtectionPolicy.TrackingCategory
import mozilla.components.concept.engine.mediaquery.PreferredColorScheme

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
        val antiFp = SettingsPrefs.getBool(ctx, SettingsPrefs.K_PG_FINGERPRINT, true)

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

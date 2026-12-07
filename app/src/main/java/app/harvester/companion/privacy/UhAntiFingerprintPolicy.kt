package app.harvester.companion.privacy

import android.content.Context
import app.harvester.companion.SettingsPrefs
import app.harvester.companion.UHLog
import org.mozilla.geckoview.GeckoRuntimeSettings
import java.io.File

/**
 * Coordinates full-strength native GeckoView C++ fingerprinting protection (nsRFPService),
 * dynamic UTC vs. opt-in exit-IP override switching, cold-start config staging,
 * and automatic WebRTC Relay Only floor enforcement.
 */
object UhAntiFingerprintPolicy {

    const val MODE_OFF = 0
    const val MODE_STRICT = 2

    // Default ON: full C++ FPP including native +JSDateTimeUTC (UTC timezone spoofing)
    // and +CanvasRandomization, while preserving dark theme, DRM playback, and crowd-bucketed
    // screen dimensions / ESR UA managed cleanly without toolbar-height contradictions.
    private const val STRICT_UTC_FPP_OVERRIDES =
        "+AllTargets,+CanvasRandomization,-CanvasImageExtractionPrompt," +
            "-CSSPrefersColorScheme,-HttpUserAgent,-MediaCapabilities," +
            "-WindowOuterSize,-ScreenRect"

    // Opt-in Match IP Timezone & Language override: disables C++ UTC lock so the
    // RAM-only exit-IP timezone and locale align seamlessly across JS, Workers, and HTTP.
    private const val STRICT_GEOIP_FPP_OVERRIDES =
        "$STRICT_UTC_FPP_OVERRIDES,-JSDateTimeUTC"

    fun isEnabled(ctx: Context): Boolean = SettingsPrefs.isAntiFingerprintEnabled(ctx)

    fun isNativeFppEnabled(enabled: Boolean): Boolean = enabled

    fun isNativeFppEnabled(mode: Int): Boolean = mode > MODE_OFF

    fun overridesFor(enabled: Boolean, geoIpSynced: Boolean): String = when {
        !enabled -> ""
        geoIpSynced -> STRICT_GEOIP_FPP_OVERRIDES
        else -> STRICT_UTC_FPP_OVERRIDES
    }

    fun resolveActiveOverrides(ctx: Context, enabled: Boolean = isEnabled(ctx)): String {
        val geoIpSynced = enabled && UhGeoIpSyncManager.currentProfile(ctx) != null
        return overridesFor(enabled = enabled, geoIpSynced = geoIpSynced)
    }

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

    /** Applies live C++ nsRFPService overrides onto ContentBlocking.Settings / GeckoRuntimeSettings. */
    fun applyOverridesToRuntime(runtimeSettings: GeckoRuntimeSettings?, enabled: Boolean, geoIpSynced: Boolean) {
        if (runtimeSettings == null) return
        val overrides = overridesFor(enabled = enabled, geoIpSynced = geoIpSynced)
        val appliedViaCb = runCatching {
            val cb = runtimeSettings.javaClass.getMethod("getContentBlocking").invoke(runtimeSettings)
                ?: return@runCatching false
            cb.javaClass
                .getMethod("setFingerprintingProtectionOverrides", String::class.java)
                .invoke(cb, overrides)
            true
        }.getOrDefault(false)
        if (appliedViaCb) return

        runCatching {
            runtimeSettings.javaClass
                .getMethod("setFingerprintingProtectionOverrides", String::class.java)
                .invoke(runtimeSettings, overrides)
        }.onFailure { err ->
            UHLog.w("privacy", "Runtime FPP overrides setter unavailable: ${err.message}")
        }
    }

    /** Applies initial C++ nsRFPService overrides onto GeckoRuntimeSettings.Builder at cold start. */
    fun applyOverridesToBuilder(builder: GeckoRuntimeSettings.Builder, enabled: Boolean, geoIpSynced: Boolean = false) {
        val overrides = overridesFor(enabled = enabled, geoIpSynced = geoIpSynced)
        runCatching {
            builder.javaClass
                .getMethod("fingerprintingProtectionOverrides", String::class.java)
                .invoke(builder, overrides)
        }
    }

    /**
     * Stages geckoview-config.yaml into filesDir with dynamic C++ prefs matching the user's
     * saved Anti-Fingerprinting toggle so cold launches boot with exact native protections.
     */
    fun stageModeAwareGeckoConfig(appCtx: Context): String? {
        return try {
            val enabled = isEnabled(appCtx)
            val geoIpSynced = enabled && UhGeoIpSyncManager.currentProfile(appCtx) != null
            val overrides = overridesFor(enabled = enabled, geoIpSynced = geoIpSynced)
            val fontVisibility = if (enabled) 1 else 3
            val timerMicros = if (enabled) 2000 else 1000
            val effectiveWebRtc = resolveEffectiveWebRtcPolicy(appCtx)
            val forceProxyOnly = effectiveWebRtc.code >= WebRtcPolicy.RELAY_ONLY.code

            val baseYaml = appCtx.assets.open("geckoview-config.yaml")
                .bufferedReader()
                .use { it.readText() }

            val dynamicOverrides = linkedMapOf(
                "privacy.fingerprintingProtection" to enabled.toString(),
                "privacy.fingerprintingProtection.pbmode" to enabled.toString(),
                "privacy.fingerprintingProtection.overrides" to "\"$overrides\"",
                "privacy.resistFingerprinting.randomization.daily_reset.enabled" to enabled.toString(),
                "privacy.resistFingerprinting.randomization.daily_reset.private.enabled" to enabled.toString(),
                "layout.css.font-visibility.standard" to fontVisibility.toString(),
                "layout.css.font-visibility.private" to fontVisibility.toString(),
                "layout.css.font-visibility.resistFingerprinting" to "1",
                "dom.netinfo.enabled" to (!enabled).toString(),
                "dom.battery.enabled" to "false",
                "device.sensors.enabled" to (!enabled).toString(),
                "media.webspeech.synth.enabled" to (!enabled).toString(),
                "privacy.reduceTimerPrecision" to enabled.toString(),
                "privacy.resistFingerprinting.reduceTimerPrecision.microseconds" to timerMicros.toString(),
                "media.peerconnection.ice.default_address_only" to (effectiveWebRtc.code >= 1).toString(),
                "media.peerconnection.ice.no_host" to (effectiveWebRtc.code >= 1).toString(),
                "media.peerconnection.ice.proxy_only_if_behind_proxy" to forceProxyOnly.toString(),
                // Strip cross-site Referer completely when Anti-Fingerprinting is enabled
                "network.http.referer.XOriginPolicy" to if (enabled) "2" else "0",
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

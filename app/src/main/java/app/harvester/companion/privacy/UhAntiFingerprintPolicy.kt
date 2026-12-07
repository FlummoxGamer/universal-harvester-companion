package app.harvester.companion.privacy

import android.content.Context
import app.harvester.companion.SettingsPrefs
import app.harvester.companion.UHLog
import org.mozilla.geckoview.GeckoRuntimeSettings
import java.io.File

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

    /** Applies live C++ nsRFPService overrides directly onto GeckoRuntimeSettings. */
    fun applyOverridesToRuntime(runtimeSettings: GeckoRuntimeSettings?, enabled: Boolean) {
        if (runtimeSettings == null) return
        val overrides = overridesFor(enabled)
        runCatching {
            runtimeSettings.setFingerprintingProtectionOverrides(overrides)
        }.onFailure { err ->
            UHLog.w("privacy", "Failed applying runtime FPP overrides: ${err.message}")
        }
    }

    /** Applies initial C++ nsRFPService overrides directly onto GeckoRuntimeSettings.Builder. */
    fun applyOverridesToBuilder(builder: GeckoRuntimeSettings.Builder, enabled: Boolean) {
        val overrides = overridesFor(enabled)
        runCatching {
            builder.fingerprintingProtectionOverrides(overrides)
        }.onFailure { err ->
            UHLog.w("privacy", "Failed applying builder FPP overrides: ${err.message}")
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
                "privacy.partition.network_state.ocsp_cache" to enabled.toString(),
                "privacy.partition.bloburl_per_partition_key" to enabled.toString(),
                "security.tls.enable_0rtt_data" to (!enabled).toString(),
                "network.http.http3.enable_0rtt" to (!enabled).toString(),
                "network.predictor.enabled" to (!enabled).toString(),
                "network.http.speculative-parallel-limit" to if (enabled) "0" else "6",
                "layout.css.font-visibility.standard" to fontVisibility.toString(),
                "layout.css.font-visibility.private" to fontVisibility.toString(),
                "layout.css.font-visibility.resistFingerprinting" to "1",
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

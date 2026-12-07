package app.harvester.companion.privacy

import android.content.Context
import app.harvester.companion.SettingsPrefs
import app.harvester.companion.UHLog
import org.mozilla.geckoview.GeckoRuntimeSettings
import java.io.File

/**
 * Coordinates native GeckoView C++ fingerprinting protection (nsRFPService),
 * mode-specific startup config staging, and effective WebRTC IP-leak floors.
 */
object UhAntiFingerprintPolicy {

    const val MODE_OFF = 0
    const val MODE_STANDARD = 1
    const val MODE_STRICT = 2

    // Standard: native C++ canvas/WebGL/font/sensor/CSS protection with zero layout/CAPTCHA breakage.
    private const val STANDARD_FPP_OVERRIDES =
        "+AllTargets,+CanvasRandomization,-CanvasImageExtractionPrompt," +
            "-CSSPrefersColorScheme,-JSDateTimeUTC,-HttpUserAgent," +
            "-MediaCapabilities,-WindowOuterSize,-ScreenRect"

    // Strict: maximum native C++ FPP while preserving dark theme, DRM playback, and UA/TZ parity.
    private const val STRICT_FPP_OVERRIDES =
        "+AllTargets,+CanvasRandomization,-CanvasImageExtractionPrompt," +
            "-CSSPrefersColorScheme,-JSDateTimeUTC,-HttpUserAgent,-MediaCapabilities"

    fun overridesForMode(mode: Int): String = when (mode) {
        MODE_STRICT -> STRICT_FPP_OVERRIDES
        MODE_STANDARD -> STANDARD_FPP_OVERRIDES
        else -> ""
    }

    fun isNativeFppEnabled(mode: Int): Boolean = mode == MODE_STANDARD || mode == MODE_STRICT

    /**
     * Resolves the active WebRTC IP policy as the stricter of the user's saved choice
     * and the minimum floor required by the active Anti-Fingerprinting mode.
     */
    fun resolveEffectiveWebRtcPolicy(ctx: Context): WebRtcPolicy {
        val savedCode = SettingsPrefs.getInt(
            ctx,
            SettingsPrefs.K_ADV_WEBRTC_POLICY,
            WebRtcPolicy.DISABLE_NON_PROXIED_UDP.code,
        )
        val floorCode = minimumWebRtcFloorCode(SettingsPrefs.getAntiFingerprintMode(ctx))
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

    private fun minimumWebRtcFloorCode(fpMode: Int): Int = when (fpMode) {
        MODE_STRICT -> WebRtcPolicy.RELAY_ONLY.code
        MODE_STANDARD -> WebRtcPolicy.DISABLE_NON_PROXIED_UDP.code
        else -> WebRtcPolicy.DEFAULT.code
    }

    /** Applies live C++ nsRFPService overrides onto the active GeckoRuntimeSettings / ContentBlocking.Settings. */
    fun applyOverridesToRuntime(runtimeSettings: GeckoRuntimeSettings?, mode: Int) {
        if (runtimeSettings == null) return
        val overrides = overridesForMode(mode)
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
    fun applyOverridesToBuilder(builder: GeckoRuntimeSettings.Builder, mode: Int) {
        val overrides = overridesForMode(mode)
        runCatching {
            builder.javaClass
                .getMethod("fingerprintingProtectionOverrides", String::class.java)
                .invoke(builder, overrides)
        }
    }

    /**
     * Stages geckoview-config.yaml into filesDir with dynamic C++ prefs matching the user's
     * saved Anti-Fingerprinting mode so cold launches boot with exact native protections.
     */
    fun stageModeAwareGeckoConfig(appCtx: Context): String? {
        return try {
            val mode = SettingsPrefs.getAntiFingerprintMode(appCtx)
            val fppActive = isNativeFppEnabled(mode)
            val strict = mode == MODE_STRICT
            val overrides = overridesForMode(mode)
            val fontVisibility = if (fppActive) 1 else 3
            val timerMicros = when (mode) {
                MODE_STRICT -> 2000
                MODE_STANDARD -> 1000
                else -> 1000
            }
            val blockSensorsAndNetInfo = fppActive
            val effectiveWebRtc = resolveEffectiveWebRtcPolicy(appCtx)
            val forceProxyOnly = effectiveWebRtc.code >= WebRtcPolicy.RELAY_ONLY.code

            val baseYaml = appCtx.assets.open("geckoview-config.yaml")
                .bufferedReader()
                .use { it.readText() }

            val dynamicOverrides = linkedMapOf(
                "privacy.fingerprintingProtection" to fppActive.toString(),
                "privacy.fingerprintingProtection.pbmode" to fppActive.toString(),
                "privacy.fingerprintingProtection.overrides" to "\"$overrides\"",
                "privacy.resistFingerprinting.randomization.daily_reset.enabled" to fppActive.toString(),
                "privacy.resistFingerprinting.randomization.daily_reset.private.enabled" to fppActive.toString(),
                "layout.css.font-visibility.standard" to fontVisibility.toString(),
                "layout.css.font-visibility.private" to fontVisibility.toString(),
                "layout.css.font-visibility.resistFingerprinting" to "1",
                "dom.netinfo.enabled" to (!blockSensorsAndNetInfo).toString(),
                "dom.battery.enabled" to "false",
                "device.sensors.enabled" to (!blockSensorsAndNetInfo).toString(),
                "media.webspeech.synth.enabled" to (!blockSensorsAndNetInfo).toString(),
                "privacy.reduceTimerPrecision" to fppActive.toString(),
                "privacy.resistFingerprinting.reduceTimerPrecision.microseconds" to timerMicros.toString(),
                "media.peerconnection.ice.default_address_only" to (effectiveWebRtc.code >= 1).toString(),
                "media.peerconnection.ice.no_host" to (effectiveWebRtc.code >= 1).toString(),
                "media.peerconnection.ice.proxy_only_if_behind_proxy" to forceProxyOnly.toString(),
                "network.http.referer.XOriginTrimmingPolicy" to if (fppActive || strict) "2" else "0",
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

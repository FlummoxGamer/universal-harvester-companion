package app.harvester.companion.privacy

import android.content.Context
import app.harvester.companion.SettingsPrefs
import app.harvester.companion.UHLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

/**
 * Opt-in, RAM-only exit-IP timezone and locale resolver for VPN/proxy parity.
 * Never performs network lookups unless explicitly enabled by the user.
 */
object UhGeoIpSyncManager {

    data class GeoIpProfile(
        val ianaTimeZone: String,
        // JS Date.prototype.getTimezoneOffset() convention: UTC - local (e.g., UTC+2 => -120).
        val jsTimezoneOffsetMin: Int,
        val primaryLocale: String,
        val acceptLanguageHeader: String,
        val countryCode: String,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .callTimeout(7, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .build()
    }

    private val _profile = MutableStateFlow<GeoIpProfile?>(null)
    val profile: StateFlow<GeoIpProfile?> = _profile.asStateFlow()

    private val _isSyncing = MutableStateFlow(false)
    val isSyncing: StateFlow<Boolean> = _isSyncing.asStateFlow()

    @Volatile
    private var pendingJob: Job? = null

    @Volatile
    private var lastResolvedAtMs: Long = 0L

    fun currentProfile(ctx: Context): GeoIpProfile? {
        if (!isFeatureActive(ctx)) return null
        return _profile.value
    }

    fun isFeatureActive(ctx: Context): Boolean {
        return SettingsPrefs.isAntiFingerprintEnabled(ctx) &&
            SettingsPrefs.isAntiFpGeoIpSyncEnabled(ctx)
    }

    fun clear() {
        pendingJob?.cancel()
        pendingJob = null
        lastResolvedAtMs = 0L
        _isSyncing.value = false
        _profile.value = null
    }

    /** Triggers a debounced GeoIP refresh if the opt-in toggle is active. */
    fun refreshIfEnabled(ctx: Context, force: Boolean = false, debounceMs: Long = 0L) {
        val appCtx = ctx.applicationContext
        if (!isFeatureActive(appCtx)) {
            if (_profile.value != null) clear()
            return
        }
        val now = System.currentTimeMillis()
        if (!force && _profile.value != null && (now - lastResolvedAtMs) < 30_000L) {
            return
        }
        pendingJob?.cancel()
        pendingJob = scope.launch {
            if (debounceMs > 0L) delay(debounceMs)
            if (!isFeatureActive(appCtx)) {
                clear()
                return@launch
            }
            _isSyncing.value = true
            try {
                val resolved = fetchGeoProfile()
                if (resolved != null && isFeatureActive(appCtx)) {
                    val changed = resolved != _profile.value
                    _profile.value = resolved
                    lastResolvedAtMs = System.currentTimeMillis()
                    if (changed) {
                        UHLog.d("privacy", "GeoIP parity synced: tz=${resolved.ianaTimeZone}, locale=${resolved.primaryLocale}")
                        // Update C++ nsRFPService overrides (-JSDateTimeUTC) + push live payload to extension
                        UhPrivacyController.applyAllToEngine(appCtx)
                    }
                }
            } catch (e: Exception) {
                UHLog.w("privacy", "GeoIP parity lookup skipped: ${e.message}")
            } finally {
                _isSyncing.value = false
            }
        }
    }

    fun onNetworkChanged(ctx: Context) {
        val appCtx = ctx.applicationContext
        if (!isFeatureActive(appCtx)) return
        refreshIfEnabled(appCtx, force = true, debounceMs = 1_500L)
    }

    private fun fetchGeoProfile(): GeoIpProfile? {
        return fetchFromIpWhoIs() ?: fetchFromGeoJs()
    }

    private fun fetchFromIpWhoIs(): GeoIpProfile? {
        return runCatching {
            val req = Request.Builder()
                .url("https://ipwho.is/?fields=success,country_code,timezone.id,timezone.offset")
                .header("Accept", "application/json")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val body = resp.body?.string().orEmpty()
                if (body.isBlank()) return@use null
                val json = JSONObject(body)
                if (!json.optBoolean("success", false)) return@use null
                val cc = json.optString("country_code", "").uppercase(Locale.US).trim()
                val tzObj = json.optJSONObject("timezone")
                val tzId = tzObj?.optString("id", "").orEmpty().trim()
                val offsetSec = tzObj?.optInt("offset", Int.MIN_VALUE) ?: Int.MIN_VALUE
                buildProfile(tzId, offsetSec, cc)
            }
        }.getOrNull()
    }

    private fun fetchFromGeoJs(): GeoIpProfile? {
        return runCatching {
            val req = Request.Builder()
                .url("https://get.geojs.io/v1/ip/geo.json")
                .header("Accept", "application/json")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val body = resp.body?.string().orEmpty()
                if (body.isBlank()) return@use null
                val json = JSONObject(body)
                val cc = json.optString("country_code", "").uppercase(Locale.US).trim()
                val tzId = json.optString("timezone", "").trim()
                buildProfile(tzId, Int.MIN_VALUE, cc)
            }
        }.getOrNull()
    }

    private fun buildProfile(rawTzId: String, fallbackOffsetSec: Int, countryCode: String): GeoIpProfile? {
        if (rawTzId.isBlank() || !rawTzId.contains('/')) return null
        val tz = TimeZone.getTimeZone(rawTzId)
        val validTz = tz.id.equals(rawTzId, ignoreCase = true) || rawTzId == "Etc/UTC"
        val offsetMillis = if (validTz) {
            tz.getOffset(System.currentTimeMillis())
        } else if (fallbackOffsetSec != Int.MIN_VALUE) {
            fallbackOffsetSec * 1000
        } else {
            return null
        }
        val jsOffsetMin = -(offsetMillis / 60_000)
        val (primaryLocale, acceptHeader) = mapCountryToLocale(countryCode)
        return GeoIpProfile(
            ianaTimeZone = if (validTz) tz.id else rawTzId,
            jsTimezoneOffsetMin = jsOffsetMin,
            primaryLocale = primaryLocale,
            acceptLanguageHeader = acceptHeader,
            countryCode = countryCode,
        )
    }

    private fun mapCountryToLocale(countryCode: String): Pair<String, String> {
        val locale = COUNTRY_LOCALE_MAP[countryCode] ?: "en-US"
        val base = locale.substringBefore('-').lowercase(Locale.US)
        val header = if (base == "en") {
            if (locale == "en-US") "en-US,en;q=0.5" else "$locale,en-US;q=0.7,en;q=0.3"
        } else {
            "$locale,$base;q=0.8,en-US;q=0.5,en;q=0.3"
        }
        return locale to header
    }

    private val COUNTRY_LOCALE_MAP = mapOf(
        "US" to "en-US",
        "GB" to "en-GB",
        "CA" to "en-CA",
        "AU" to "en-AU",
        "NZ" to "en-NZ",
        "IE" to "en-IE",
        "SG" to "en-SG",
        "IN" to "en-IN",
        "DE" to "de-DE",
        "AT" to "de-AT",
        "CH" to "de-CH",
        "FR" to "fr-FR",
        "BE" to "fr-BE",
        "ES" to "es-ES",
        "MX" to "es-MX",
        "AR" to "es-AR",
        "CO" to "es-CO",
        "IT" to "it-IT",
        "NL" to "nl-NL",
        "PT" to "pt-PT",
        "BR" to "pt-BR",
        "SE" to "sv-SE",
        "NO" to "nb-NO",
        "DK" to "da-DK",
        "FI" to "fi-FI",
        "PL" to "pl-PL",
        "CZ" to "cs-CZ",
        "RO" to "ro-RO",
        "HU" to "hu-HU",
        "TR" to "tr-TR",
        "UA" to "uk-UA",
        "RU" to "ru-RU",
        "JP" to "ja-JP",
        "KR" to "ko-KR",
        "CN" to "zh-CN",
        "TW" to "zh-TW",
        "HK" to "zh-HK",
        "ID" to "id-ID",
        "VN" to "vi-VN",
        "TH" to "th-TH",
        "MY" to "ms-MY",
        "PH" to "en-PH",
        "ZA" to "en-ZA",
        "AE" to "ar-AE",
        "SA" to "ar-SA",
        "IL" to "he-IL",
    )
}

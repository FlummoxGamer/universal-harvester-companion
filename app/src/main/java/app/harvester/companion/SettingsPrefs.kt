package app.harvester.companion

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

object SettingsPrefs {
    private const val NAME = "uh_settings"
    private fun p(ctx: Context) = ctx.applicationContext.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    private val _addressBarBottomFlow = MutableStateFlow<Boolean?>(null)
    private val _autoHideBarFlow = MutableStateFlow<Boolean?>(null)
    private val _swipeFullscreenFlow = MutableStateFlow<Boolean?>(null)
    private val _customDownloadUriFlow = MutableStateFlow<String?>(null)
    private val _homeStatsEnabledFlow = MutableStateFlow<Boolean?>(null)
    private val _homeContinueReadingEnabledFlow = MutableStateFlow<Boolean?>(null)
    private val _enhanceDarkFlow = MutableStateFlow<Boolean?>(null)
    private val _tabGroupStripFlow = MutableStateFlow<Boolean?>(null)
    private val _tabLandscapeStripFlow = MutableStateFlow<Boolean?>(null)
    private val _tabPrivateLockFlow = MutableStateFlow<Boolean?>(null)
    private val _tabViewModeFlow = MutableStateFlow<Int?>(null)
    private val _tabRecentlyClosedEnabledFlow = MutableStateFlow<Boolean?>(null)
    private val _pullToRefreshFlow = MutableStateFlow<Boolean?>(null)
    private val _webDarkTickFlow = MutableStateFlow(0)

    fun webDarkTickFlow(): StateFlow<Int> = _webDarkTickFlow.asStateFlow()

    fun addressBarBottomFlow(ctx: Context): StateFlow<Boolean> {
        if (_addressBarBottomFlow.value == null) {
            _addressBarBottomFlow.value = getInt(ctx, K_ADDRESS_BAR_POSITION, 1) == 1
        }
        @Suppress("UNCHECKED_CAST")
        return _addressBarBottomFlow.asStateFlow() as StateFlow<Boolean>
    }

    fun autoHideBarFlow(ctx: Context): StateFlow<Boolean> {
        runDefaultsMigrationIfNeeded(ctx)
        if (_autoHideBarFlow.value == null) {
            _autoHideBarFlow.value = getBool(ctx, K_AUTO_HIDE_BAR, true)
        }
        @Suppress("UNCHECKED_CAST")
        return _autoHideBarFlow.asStateFlow() as StateFlow<Boolean>
    }

    fun swipeFullscreenFlow(ctx: Context): StateFlow<Boolean> {
        runDefaultsMigrationIfNeeded(ctx)
        if (_swipeFullscreenFlow.value == null) {
            _swipeFullscreenFlow.value = getBool(ctx, K_SWIPE_FULLSCREEN, true)
        }
        @Suppress("UNCHECKED_CAST")
        return _swipeFullscreenFlow.asStateFlow() as StateFlow<Boolean>
    }

    fun runDefaultsMigrationIfNeeded(ctx: Context) {
        val prefs = p(ctx)
        val currentVer = prefs.getInt(K_DEFAULTS_MIGRATION_VER, 0)
        if (currentVer >= CURRENT_DEFAULTS_MIGRATION_VER) return
        val editor = prefs.edit()
        if (currentVer < 1) {
            if (!prefs.getBoolean(K_USER_TOUCHED_AUTO_HIDE, false)) {
                editor.putBoolean(K_AUTO_HIDE_BAR, true)
                _autoHideBarFlow.value = true
            }
            if (!prefs.getBoolean(K_USER_TOUCHED_SWIPE_FULLSCREEN, false)) {
                editor.putBoolean(K_SWIPE_FULLSCREEN, true)
                _swipeFullscreenFlow.value = true
            }
        }
        if (currentVer < 3) {
            if (!prefs.getBoolean(K_USER_TOUCHED_DOH, false)) {
                // Default to Cloudflare DoH (auto-yields to active VPN or Android Private DNS)
                editor.putInt(K_ADV_DOH_PROVIDER, 1)
                editor.putBoolean(K_ADV_SECURE_DNS, true)
            } else if (prefs.getInt(K_ADV_DOH_PROVIDER, 1) == 8) {
                // Migrate removed Smart Auto duplicate to AdGuard DNS
                editor.putInt(K_ADV_DOH_PROVIDER, 3)
            }
        }
        editor.putInt(K_DEFAULTS_MIGRATION_VER, CURRENT_DEFAULTS_MIGRATION_VER)
        editor.apply()
    }

    fun customDownloadUriFlow(ctx: Context): StateFlow<String> {
        if (_customDownloadUriFlow.value == null) {
            _customDownloadUriFlow.value = getString(ctx, "custom_download_uri", "")
        }
        @Suppress("UNCHECKED_CAST")
        return _customDownloadUriFlow.asStateFlow() as StateFlow<String>
    }

    fun homeStatsEnabledFlow(ctx: Context): StateFlow<Boolean> {
        if (_homeStatsEnabledFlow.value == null) {
            _homeStatsEnabledFlow.value = getBool(ctx, K_HOME_SHOW_STATS, true)
        }
        @Suppress("UNCHECKED_CAST")
        return _homeStatsEnabledFlow.asStateFlow() as StateFlow<Boolean>
    }

    fun homeContinueReadingEnabledFlow(ctx: Context): StateFlow<Boolean> {
        if (_homeContinueReadingEnabledFlow.value == null) {
            _homeContinueReadingEnabledFlow.value = getBool(ctx, K_HOME_SHOW_CONTINUE_READING, true)
        }
        @Suppress("UNCHECKED_CAST")
        return _homeContinueReadingEnabledFlow.asStateFlow() as StateFlow<Boolean>
    }

    fun enhanceDarkFlow(ctx: Context): StateFlow<Boolean> {
        if (_enhanceDarkFlow.value == null) {
            _enhanceDarkFlow.value = getBool(ctx, K_ENHANCE_DARK, false)
        }
        @Suppress("UNCHECKED_CAST")
        return _enhanceDarkFlow.asStateFlow() as StateFlow<Boolean>
    }

    fun tabGroupStripFlow(ctx: Context): StateFlow<Boolean> {
        if (_tabGroupStripFlow.value == null) {
            _tabGroupStripFlow.value = getBool(ctx, K_TAB_GROUP_STRIP_ENABLED, true)
        }
        @Suppress("UNCHECKED_CAST")
        return _tabGroupStripFlow.asStateFlow() as StateFlow<Boolean>
    }

    fun tabLandscapeStripFlow(ctx: Context): StateFlow<Boolean> {
        if (_tabLandscapeStripFlow.value == null) {
            _tabLandscapeStripFlow.value = getBool(ctx, K_TAB_LANDSCAPE_STRIP_ENABLED, false)
        }
        @Suppress("UNCHECKED_CAST")
        return _tabLandscapeStripFlow.asStateFlow() as StateFlow<Boolean>
    }

    fun tabPrivateLockFlow(ctx: Context): StateFlow<Boolean> {
        if (_tabPrivateLockFlow.value == null) {
            _tabPrivateLockFlow.value = getBool(ctx, K_TAB_PRIVATE_LOCK_ENABLED, false)
        }
        @Suppress("UNCHECKED_CAST")
        return _tabPrivateLockFlow.asStateFlow() as StateFlow<Boolean>
    }

    fun tabViewModeFlow(ctx: Context): StateFlow<Int> {
        if (_tabViewModeFlow.value == null) {
            _tabViewModeFlow.value = getInt(ctx, K_TAB_VIEW_MODE, 0)
        }
        @Suppress("UNCHECKED_CAST")
        return _tabViewModeFlow.asStateFlow() as StateFlow<Int>
    }

    fun tabRecentlyClosedEnabledFlow(ctx: Context): StateFlow<Boolean> {
        if (_tabRecentlyClosedEnabledFlow.value == null) {
            _tabRecentlyClosedEnabledFlow.value = getBool(ctx, K_TAB_RECENTLY_CLOSED_ENABLED, true)
        }
        @Suppress("UNCHECKED_CAST")
        return _tabRecentlyClosedEnabledFlow.asStateFlow() as StateFlow<Boolean>
    }

    fun pullToRefreshFlow(ctx: Context): StateFlow<Boolean> {
        if (_pullToRefreshFlow.value == null) {
            _pullToRefreshFlow.value = getBool(ctx, K_PULL_TO_REFRESH, true)
        }
        @Suppress("UNCHECKED_CAST")
        return _pullToRefreshFlow.asStateFlow() as StateFlow<Boolean>
    }

    fun getBool(ctx: Context, key: String, def: Boolean = false): Boolean =
        p(ctx).getBoolean(key, def)

    fun setBool(ctx: Context, key: String, v: Boolean) {
        val edit = p(ctx).edit().putBoolean(key, v)
        if (key == K_AUTO_HIDE_BAR) edit.putBoolean(K_USER_TOUCHED_AUTO_HIDE, true)
        if (key == K_SWIPE_FULLSCREEN) edit.putBoolean(K_USER_TOUCHED_SWIPE_FULLSCREEN, true)
        edit.apply()
        when (key) {
            K_AUTO_HIDE_BAR -> _autoHideBarFlow.value = v
            K_SWIPE_FULLSCREEN -> _swipeFullscreenFlow.value = v
            K_HOME_SHOW_STATS -> _homeStatsEnabledFlow.value = v
            K_HOME_SHOW_CONTINUE_READING -> _homeContinueReadingEnabledFlow.value = v
            K_ENHANCE_DARK -> {
                _enhanceDarkFlow.value = v
                try {
                    app.harvester.companion.privacy.UhPrivacyController.applyAllToEngine(ctx)
                } catch (_: Exception) {}
            }
            K_TAB_GROUP_STRIP_ENABLED -> _tabGroupStripFlow.value = v
            K_TAB_LANDSCAPE_STRIP_ENABLED -> _tabLandscapeStripFlow.value = v
            K_TAB_PRIVATE_LOCK_ENABLED -> _tabPrivateLockFlow.value = v
            K_TAB_RECENTLY_CLOSED_ENABLED -> _tabRecentlyClosedEnabledFlow.value = v
            K_PULL_TO_REFRESH -> _pullToRefreshFlow.value = v
        }
    }

    fun getInt(ctx: Context, key: String, def: Int = 0): Int = p(ctx).getInt(key, def)

    fun setInt(ctx: Context, key: String, v: Int) {
        val edit = p(ctx).edit().putInt(key, v)
        if (key == K_ADV_DOH_PROVIDER) edit.putBoolean(K_USER_TOUCHED_DOH, true)
        edit.apply()
        when (key) {
            K_ADDRESS_BAR_POSITION -> _addressBarBottomFlow.value = (v == 1)
            K_TAB_VIEW_MODE -> _tabViewModeFlow.value = v
        }
    }

    fun getString(ctx: Context, key: String, def: String = ""): String =
        p(ctx).getString(key, def) ?: def

    fun setString(ctx: Context, key: String, v: String) {
        p(ctx).edit().putString(key, v).apply()
        if (key == "custom_download_uri") {
            _customDownloadUriFlow.value = v
        }
    }

    fun getStringSet(ctx: Context, key: String): Set<String> =
        p(ctx).getStringSet(key, emptySet())?.toSet() ?: emptySet()

    fun setStringSet(ctx: Context, key: String, values: Set<String>) {
        p(ctx).edit().putStringSet(key, values.toSet()).apply()
    }

    const val K_ENHANCE_DARK = "enhance_dark"
    const val K_AUTOPLAY = "autoplay_videos"
    const val K_BACKGROUND_PLAY = "media_background_play"
    const val K_PIP_ENABLED = "media_pip_enabled"
    const val K_TEXT_SCALE = "text_scale"
    const val K_TEXT_SCALE_AUTO = "text_scale_auto"

    fun getTextScale(ctx: Context): Int =
        getInt(ctx, K_TEXT_SCALE, 100).coerceIn(50, 200)

    fun isTextScaleAuto(ctx: Context): Boolean =
        getBool(ctx, K_TEXT_SCALE_AUTO, false)

    fun setTextScale(ctx: Context, scalePercent: Int, auto: Boolean? = null) {
        val clamped = scalePercent.coerceIn(50, 200)
        setInt(ctx, K_TEXT_SCALE, clamped)
        if (auto != null) {
            setBool(ctx, K_TEXT_SCALE_AUTO, auto)
        }
    }
    const val K_WEB_DARK_ENGINE = "web_dark_engine"
    const val K_WEB_DARK_SCHEME = "web_dark_scheme"
    const val K_WEB_DARK_BRIGHTNESS = "web_dark_brightness"
    const val K_WEB_DARK_CONTRAST = "web_dark_contrast"
    const val K_WEB_DARK_SEPIA = "web_dark_sepia"
    const val K_WEB_DARK_GRAYSCALE = "web_dark_grayscale"
    const val K_WEB_DARK_DETECT_NATIVE = "web_dark_detect_native"
    const val K_WEB_DARK_CUSTOM_BG = "web_dark_custom_bg"
    const val K_WEB_DARK_CUSTOM_TEXT = "web_dark_custom_text"
    const val K_WEB_DARK_USE_FONT = "web_dark_use_font"
    const val K_WEB_DARK_FONT_FAMILY = "web_dark_font_family"
    const val K_WEB_DARK_TEXT_STROKE = "web_dark_text_stroke_steps"
    const val K_WEB_DARK_ENABLE_PDF = "web_dark_enable_pdf"
    const val K_WEB_DARK_IMMEDIATE_MODIFY = "web_dark_immediate_modify"
    const val K_WEB_DARK_LIGHT_EYE_COMFORT = "web_dark_light_eye_comfort"
    const val K_WEB_DARK_SELECTION_COLOR = "web_dark_selection_color"
    const val K_WEB_DARK_SCROLLBAR_COLOR = "web_dark_scrollbar_color"

    private val HEX_COLOR_REGEX = Regex("^#[0-9A-Fa-f]{6}$")

    fun normalizeHexColor(raw: String?, fallback: String): String {
        val cleaned = raw.orEmpty().trim()
        if (cleaned.isEmpty()) return fallback
        val candidate = if (cleaned.startsWith("#")) cleaned else "#$cleaned"
        return if (HEX_COLOR_REGEX.matches(candidate)) candidate.uppercase() else fallback
    }

    fun getWebDarkEngine(ctx: Context): String {
        val raw = getString(ctx, K_WEB_DARK_ENGINE, "dynamic")
        return when (raw) {
            "dynamic", "filter", "filterPlus", "static" -> raw
            else -> "dynamic"
        }
    }

    fun setWebDarkEngine(ctx: Context, engine: String) {
        val normalized = when (engine) {
            "dynamic", "filter", "filterPlus", "static" -> engine
            else -> "dynamic"
        }
        p(ctx).edit().putString(K_WEB_DARK_ENGINE, normalized).apply()
        _webDarkTickFlow.value += 1
        GeckoWebExtensionBridge.pushWebDarkConfig(ctx)
    }

    fun getWebDarkScheme(ctx: Context): String =
        getString(ctx, K_WEB_DARK_SCHEME, "Default").ifBlank { "Default" }

    fun setWebDarkScheme(ctx: Context, scheme: String) {
        p(ctx).edit().putString(K_WEB_DARK_SCHEME, scheme.ifBlank { "Default" }).apply()
        _webDarkTickFlow.value += 1
        GeckoWebExtensionBridge.pushWebDarkConfig(ctx)
    }

    fun getWebDarkCustomBg(ctx: Context): String =
        normalizeHexColor(getString(ctx, K_WEB_DARK_CUSTOM_BG, "#181A1B"), "#181A1B")

    fun getWebDarkCustomText(ctx: Context): String =
        normalizeHexColor(getString(ctx, K_WEB_DARK_CUSTOM_TEXT, "#E8E6E3"), "#E8E6E3")

    fun setWebDarkCustomColors(ctx: Context, bgHex: String, textHex: String, selectCustomScheme: Boolean = true) {
        val bg = normalizeHexColor(bgHex, "#181A1B")
        val text = normalizeHexColor(textHex, "#E8E6E3")
        p(ctx).edit().apply {
            putString(K_WEB_DARK_CUSTOM_BG, bg)
            putString(K_WEB_DARK_CUSTOM_TEXT, text)
            if (selectCustomScheme) putString(K_WEB_DARK_SCHEME, "Custom")
        }.apply()
        _webDarkTickFlow.value += 1
        GeckoWebExtensionBridge.pushWebDarkConfig(ctx)
    }

    fun getWebDarkBrightness(ctx: Context): Int =
        getInt(ctx, K_WEB_DARK_BRIGHTNESS, 100).coerceIn(50, 150)

    fun setWebDarkBrightness(ctx: Context, value: Int) {
        p(ctx).edit().putInt(K_WEB_DARK_BRIGHTNESS, value.coerceIn(50, 150)).apply()
        _webDarkTickFlow.value += 1
        GeckoWebExtensionBridge.pushWebDarkConfig(ctx)
    }

    fun getWebDarkContrast(ctx: Context): Int =
        getInt(ctx, K_WEB_DARK_CONTRAST, 100).coerceIn(50, 150)

    fun setWebDarkContrast(ctx: Context, value: Int) {
        p(ctx).edit().putInt(K_WEB_DARK_CONTRAST, value.coerceIn(50, 150)).apply()
        _webDarkTickFlow.value += 1
        GeckoWebExtensionBridge.pushWebDarkConfig(ctx)
    }

    fun getWebDarkSepia(ctx: Context): Int =
        getInt(ctx, K_WEB_DARK_SEPIA, 0).coerceIn(0, 100)

    fun setWebDarkSepia(ctx: Context, value: Int) {
        p(ctx).edit().putInt(K_WEB_DARK_SEPIA, value.coerceIn(0, 100)).apply()
        _webDarkTickFlow.value += 1
        GeckoWebExtensionBridge.pushWebDarkConfig(ctx)
    }

    fun getWebDarkGrayscale(ctx: Context): Int =
        getInt(ctx, K_WEB_DARK_GRAYSCALE, 0).coerceIn(0, 100)

    fun setWebDarkGrayscale(ctx: Context, value: Int) {
        p(ctx).edit().putInt(K_WEB_DARK_GRAYSCALE, value.coerceIn(0, 100)).apply()
        _webDarkTickFlow.value += 1
        GeckoWebExtensionBridge.pushWebDarkConfig(ctx)
    }

    fun isWebDarkDetectNative(ctx: Context): Boolean =
        getBool(ctx, K_WEB_DARK_DETECT_NATIVE, false)

    fun setWebDarkDetectNative(ctx: Context, enabled: Boolean) {
        p(ctx).edit().putBoolean(K_WEB_DARK_DETECT_NATIVE, enabled).apply()
        _webDarkTickFlow.value += 1
        GeckoWebExtensionBridge.pushWebDarkConfig(ctx)
    }

    fun isWebDarkUseFont(ctx: Context): Boolean =
        getBool(ctx, K_WEB_DARK_USE_FONT, false)

    fun setWebDarkUseFont(ctx: Context, enabled: Boolean) {
        p(ctx).edit().putBoolean(K_WEB_DARK_USE_FONT, enabled).apply()
        _webDarkTickFlow.value += 1
        GeckoWebExtensionBridge.pushWebDarkConfig(ctx)
    }

    fun getWebDarkFontFamily(ctx: Context): String =
        getString(ctx, K_WEB_DARK_FONT_FAMILY, "Open Sans").trim().ifBlank { "Open Sans" }.take(64)

    fun setWebDarkFontFamily(ctx: Context, family: String) {
        val cleaned = family.replace(Regex("[;{}\"'<>]"), "").trim().ifBlank { "Open Sans" }.take(64)
        p(ctx).edit().putString(K_WEB_DARK_FONT_FAMILY, cleaned).apply()
        _webDarkTickFlow.value += 1
        GeckoWebExtensionBridge.pushWebDarkConfig(ctx)
    }

    fun getWebDarkTextStrokeSteps(ctx: Context): Int =
        getInt(ctx, K_WEB_DARK_TEXT_STROKE, 0).coerceIn(0, 10)

    fun setWebDarkTextStrokeSteps(ctx: Context, steps: Int) {
        p(ctx).edit().putInt(K_WEB_DARK_TEXT_STROKE, steps.coerceIn(0, 10)).apply()
        _webDarkTickFlow.value += 1
        GeckoWebExtensionBridge.pushWebDarkConfig(ctx)
    }

    fun isWebDarkEnablePdf(ctx: Context): Boolean =
        getBool(ctx, K_WEB_DARK_ENABLE_PDF, true)

    fun setWebDarkEnablePdf(ctx: Context, enabled: Boolean) {
        p(ctx).edit().putBoolean(K_WEB_DARK_ENABLE_PDF, enabled).apply()
        _webDarkTickFlow.value += 1
        GeckoWebExtensionBridge.pushWebDarkConfig(ctx)
    }

    fun isWebDarkImmediateModify(ctx: Context): Boolean =
        getBool(ctx, K_WEB_DARK_IMMEDIATE_MODIFY, false)

    fun setWebDarkImmediateModify(ctx: Context, enabled: Boolean) {
        p(ctx).edit().putBoolean(K_WEB_DARK_IMMEDIATE_MODIFY, enabled).apply()
        _webDarkTickFlow.value += 1
        GeckoWebExtensionBridge.pushWebDarkConfig(ctx)
    }

    fun isWebDarkLightEyeComfort(ctx: Context): Boolean =
        getBool(ctx, K_WEB_DARK_LIGHT_EYE_COMFORT, false)

    fun setWebDarkLightEyeComfort(ctx: Context, enabled: Boolean) {
        p(ctx).edit().putBoolean(K_WEB_DARK_LIGHT_EYE_COMFORT, enabled).apply()
        _webDarkTickFlow.value += 1
        GeckoWebExtensionBridge.pushWebDarkConfig(ctx)
    }

    fun getWebDarkSelectionColor(ctx: Context): String {
        val raw = getString(ctx, K_WEB_DARK_SELECTION_COLOR, "auto").trim()
        return if (raw.equals("auto", ignoreCase = true)) "auto" else normalizeHexColor(raw, "auto")
    }

    fun setWebDarkSelectionColor(ctx: Context, value: String) {
        val trimmed = value.trim()
        val normalized = if (trimmed.equals("auto", ignoreCase = true)) "auto" else normalizeHexColor(trimmed, "auto")
        p(ctx).edit().putString(K_WEB_DARK_SELECTION_COLOR, normalized).apply()
        _webDarkTickFlow.value += 1
        GeckoWebExtensionBridge.pushWebDarkConfig(ctx)
    }

    fun getWebDarkScrollbarColor(ctx: Context): String {
        val raw = getString(ctx, K_WEB_DARK_SCROLLBAR_COLOR, "").trim()
        return when {
            raw.isEmpty() -> ""
            raw.equals("auto", ignoreCase = true) -> "auto"
            else -> normalizeHexColor(raw, "")
        }
    }

    fun setWebDarkScrollbarColor(ctx: Context, value: String) {
        val trimmed = value.trim()
        val normalized = when {
            trimmed.isEmpty() -> ""
            trimmed.equals("auto", ignoreCase = true) -> "auto"
            else -> normalizeHexColor(trimmed, "")
        }
        p(ctx).edit().putString(K_WEB_DARK_SCROLLBAR_COLOR, normalized).apply()
        _webDarkTickFlow.value += 1
        GeckoWebExtensionBridge.pushWebDarkConfig(ctx)
    }

    fun resetWebDarkDefaults(ctx: Context) {
        p(ctx).edit()
            .putString(K_WEB_DARK_ENGINE, "dynamic")
            .putString(K_WEB_DARK_SCHEME, "Default")
            .putString(K_WEB_DARK_CUSTOM_BG, "#181A1B")
            .putString(K_WEB_DARK_CUSTOM_TEXT, "#E8E6E3")
            .putInt(K_WEB_DARK_BRIGHTNESS, 100)
            .putInt(K_WEB_DARK_CONTRAST, 100)
            .putInt(K_WEB_DARK_SEPIA, 0)
            .putInt(K_WEB_DARK_GRAYSCALE, 0)
            .putBoolean(K_WEB_DARK_DETECT_NATIVE, false)
            .putBoolean(K_WEB_DARK_USE_FONT, false)
            .putString(K_WEB_DARK_FONT_FAMILY, "Open Sans")
            .putInt(K_WEB_DARK_TEXT_STROKE, 0)
            .putBoolean(K_WEB_DARK_ENABLE_PDF, true)
            .putBoolean(K_WEB_DARK_IMMEDIATE_MODIFY, false)
            .putBoolean(K_WEB_DARK_LIGHT_EYE_COMFORT, false)
            .putString(K_WEB_DARK_SELECTION_COLOR, "auto")
            .putString(K_WEB_DARK_SCROLLBAR_COLOR, "")
            .apply()
        _webDarkTickFlow.value += 1
        GeckoWebExtensionBridge.pushWebDarkConfig(ctx)
    }

    const val K_HOME_SHOW_STATS = "home_show_protection_stats"
    const val K_HOME_SHOW_CONTINUE_READING = "home_show_continue_reading"
    const val K_ASK_DL = "ask_before_download"
    const val K_DL_LOCATION = "download_location"
    const val K_DELETE_BEHAVIOR = "delete_download_behavior"

    // Privacy Guard & UH Shield Global Keys
    const val K_PG_ADS = "pg_ads"
    const val K_PG_SHIELD_LEVEL = "pg_shield_level" // 0 = Off, 1 = Standard, 2 = Aggressive (default)
    const val K_PG_HTTPS = "pg_https"               // Boolean legacy + K_PG_HTTPS_MODE: 0=Off, 1=Private, 2=Always
    const val K_PG_HTTPS_MODE = "pg_https_mode"
    const val K_PG_FINGERPRINT = "pg_fingerprint"
    private const val K_PG_FP_LEGACY_MODE = "pg_fingerprint_mode"
    const val K_PG_SCRIPT = "pg_script"             // Global Block JavaScript
    const val K_PG_COOKIES = "pg_cookies"           // 0 = Total Cookie Protection (default), 1 = Block All 3P, 2 = Block All, 3 = Allow All
    const val K_PG_COOKIE_BANNERS = "pg_cookie_banners" // Auto-reject cookie banners
    const val K_PG_REDIRECT = "pg_redirect"         // 0 = Stop redirecting to app, 1 = Ask, 2 = Always allow
    const val K_PG_POPUP_BLOCK = "pg_popup_block"   // Block popups & ad-tab hijacks
    const val K_PG_CLEAR_URLS = "pg_clear_urls"     // Strip tracking URL parameters

    /**
     * Binary Anti-Fingerprinting state (ON by default at full protection).
     * Automatically migrates legacy multi-mode preferences on first read.
     */
    fun isAntiFingerprintEnabled(ctx: Context): Boolean {
        val prefs = p(ctx)
        if (prefs.contains(K_PG_FINGERPRINT)) {
            return prefs.getBoolean(K_PG_FINGERPRINT, true)
        }
        if (prefs.contains(K_PG_FP_LEGACY_MODE)) {
            val migrated = prefs.getInt(K_PG_FP_LEGACY_MODE, 2) > 0
            prefs.edit().putBoolean(K_PG_FINGERPRINT, migrated).remove(K_PG_FP_LEGACY_MODE).apply()
            return migrated
        }
        return true
    }

    fun setAntiFingerprintEnabled(ctx: Context, enabled: Boolean) {
        p(ctx).edit()
            .putBoolean(K_PG_FINGERPRINT, enabled)
            .remove(K_PG_FP_LEGACY_MODE)
            .apply()
    }
    const val K_PG_AUTO_SHRED = "pg_auto_shred"     // Opt-in auto-clear site data when last tab closes
    const val K_PG_AUTO_SHRED_ALLOW_HOSTS = "pg_auto_shred_allow_hosts"
    const val K_PG_LAN_GUARD = "pg_lan_guard"       // Silent public-to-LAN port-scan blocker
    const val K_PG_ANNOYANCES = "pg_annoyances"     // One-Tap, Open-in-App, newsletters, chat bubbles & sponsored cards
    const val K_PG_CNAME_UNMASK = "pg_cname_unmask" // Cached DoH CNAME cloaking & 1st-party tracker unmasking

    // Advanced Privacy Keys
    const val K_ADV_SAFE_BROWSING = "adv_safe_browsing"
    const val K_ADV_DNT = "adv_dnt"
    const val K_ADV_DEAMP = "adv_deamp"
    const val K_ADV_GPC = "adv_gpc"
    const val K_ADV_SECURE_DNS = "adv_secure_dns"
    const val K_ADV_DOH_PROVIDER = "adv_doh_provider" // 0=Off, 1=Cloudflare (default), 2=Quad9, 3=AdGuard, 4=OpenDNS, 5=Custom, 6=CleanBrowsing, 7=Google
    const val K_ADV_DOH_CUSTOM_URL = "adv_doh_custom_url"
    const val K_ADV_WEBRTC_POLICY = "adv_webrtc_policy" // 0=Default, 1=Disable Non-Proxied UDP, 2=Relay Only, 3=Block WebRTC
    const val K_ADV_DISABLE_BACKDROP_FILTER = "adv_disable_backdrop_filter" // Optional heavy CSS blur reducer for slow GPUs

    const val K_ADDRESS_BAR_POSITION = "address_bar_position"
    const val K_AUTO_HIDE_BAR = "auto_hide_bar"
    const val K_SWIPE_FULLSCREEN = "swipe_fullscreen"
    const val K_PULL_TO_REFRESH = "pull_to_refresh"

    const val K_DEFAULTS_MIGRATION_VER = "defaults_migration_ver"
    const val CURRENT_DEFAULTS_MIGRATION_VER = 3
    private const val K_USER_TOUCHED_AUTO_HIDE = "user_touched_auto_hide_bar"
    private const val K_USER_TOUCHED_SWIPE_FULLSCREEN = "user_touched_swipe_fullscreen"
    private const val K_USER_TOUCHED_DOH = "user_touched_doh"

    const val K_SEARCH_SUGGESTIONS = "search_suggestions"
    const val K_SEARCH_SUGGESTIONS_PRIVATE = "search_suggestions_private"
    const val K_SEARCH_HISTORY = "search_history"
    const val K_SEARCH_BOOKMARKS = "search_bookmarks"
    const val K_SEARCH_CLIPBOARD = "search_clipboard"
    const val K_SEARCH_VOICE = "search_voice"
    const val K_SEARCH_AUTOCOMPLETE = "search_autocomplete"
    const val K_SEARCH_REMOTE = "search_remote"
    const val K_SEARCH_TRENDING = "search_trending"
    const val K_SHOW_FULL_URL = "show_full_url"

    const val K_TAB_SLEEP_SECONDS = "tab_sleep_seconds"
    const val K_TAB_CONFIRM_SWIPE = "tab_confirm_swipe"
    const val K_TAB_AUTO_COLLAPSE_GROUPS = "tab_auto_collapse_groups"
    const val K_TAB_VIEW_MODE = "tab_view_mode" // 0 = Grid, 1 = List
    const val K_TAB_INACTIVE_DAYS = "tab_inactive_days" // 0 = Off, 7, 14 (default), 30
    const val K_TAB_PRIVATE_SECURE_SCREEN = "tab_private_secure_screen" // true = FLAG_SECURE in Private mode
    const val K_TAB_GROUP_STRIP_ENABLED = "tab_group_strip_enabled" // true = collapsible group strip near address bar
    const val K_TAB_LANDSCAPE_STRIP_ENABLED = "tab_landscape_strip_enabled" // false = optional landscape horizontal tab strip
    const val K_TAB_PRIVATE_LOCK_ENABLED = "tab_private_lock_enabled" // false = optional biometric/PIN lock on background
    const val K_TAB_SORT_MODE = "tab_sort_mode" // 0=Manual, 1=Recent, 2=Oldest, 3=A-Z, 4=Domain
    const val K_TAB_AUTO_CLOSE_DAYS = "tab_auto_close_days" // 0=Never, 1=1d, 7=1w, 30=1m
    const val K_TAB_JUMP_TO_PARENT = "tab_jump_to_parent" // true = jump to opener/parent tab on close
    const val K_TAB_OPEN_NEXT_TO_CURRENT = "tab_open_next_to_current" // true (default) = next to active tab
    const val K_TAB_RECENTLY_CLOSED_ENABLED = "tab_recently_closed_enabled" // true (default) = save recently closed normal tabs
}

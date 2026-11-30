package app.harvester.companion.browser.reader

import org.json.JSONObject

enum class ReaderTheme(
    val id: String,
    val label: String,
    val bgColorInt: Int,
    val isDark: Boolean
) {
    LIGHT("light", "Paper", 0xFFFAF9F6.toInt(), false),
    SEPIA("sepia", "Sepia", 0xFFF5ECD8.toInt(), false),
    DARK("dark", "Dark", 0xFF17181C.toInt(), true),
    OLED("oled", "OLED", 0xFF000000.toInt(), true)
}

enum class ReaderFont(val id: String, val label: String) {
    SERIF("serif", "Book Serif"),
    EDITORIAL("editorial", "Classic"),
    SANS("sans", "Clean Sans"),
    MONO("mono", "Mono")
}

enum class ReaderLineSpacing(val value: Float, val label: String) {
    COMPACT(1.52f, "Compact"),
    COMFORTABLE(1.78f, "Book"),
    RELAXED(2.08f, "Wide")
}

enum class ReaderMargin(val px: Int, val label: String) {
    NARROW(14, "Narrow"),
    MEDIUM(24, "Book"),
    WIDE(38, "Wide")
}

enum class ReaderVoiceGender(val id: String, val label: String) {
    AUTO("auto", "Auto"),
    FEMALE("female", "Female"),
    MALE("male", "Male")
}

data class ReaderVoiceOption(
    val name: String,
    val label: String,
    val gender: ReaderVoiceGender,
    val langTag: String,
    val quality: Int,
    val isNeural: Boolean = false
)

data class ReaderPrefsState(
    val theme: ReaderTheme = ReaderTheme.SEPIA,
    val font: ReaderFont = ReaderFont.SERIF,
    val fontSizePx: Int = 19,
    val lineSpacing: ReaderLineSpacing = ReaderLineSpacing.COMFORTABLE,
    val margin: ReaderMargin = ReaderMargin.MEDIUM,
    val showImages: Boolean = true,
    val contentFilter: Boolean = false,
    val ttsEnabled: Boolean = true,
    val ttsSpeed: Float = 1.0f,
    val voiceGender: ReaderVoiceGender = ReaderVoiceGender.MALE,
    val voiceName: String = "",
    val pageMode: Boolean = false,
    val isFullscreen: Boolean = false,
    val brightness: Float = -1f,
    val autoReadAloudAll: Boolean = false
) {
    fun toJson(savedProgress: ReaderProgressStore.ArticleProgress? = null): JSONObject = JSONObject().apply {
        put("theme", theme.id)
        put("fontFamily", font.id)
        put("fontSizePx", fontSizePx)
        put("lineHeight", lineSpacing.value.toDouble())
        put("marginPx", margin.px)
        put("showImages", showImages)
        put("contentFilter", contentFilter)
        put("ttsEnabled", ttsEnabled)
        put("pageMode", pageMode)
        put("isFullscreen", isFullscreen)
        if (savedProgress != null) {
            put("savedScrollRatio", savedProgress.scrollRatio.toDouble())
            put("savedPageIndex", savedProgress.pageIndex)
        }
    }
}

data class ReaderUiState(
    val currentUrl: String = "",
    val currentHost: String = "",
    val isEligible: Boolean = false,
    val isActive: Boolean = false,
    val title: String = "",
    val readMins: Int = 0,
    val wordCount: Int = 0,
    val detectedLang: String = "en",
    val sentences: List<String> = emptyList(),
    val availableVoices: List<ReaderVoiceOption> = emptyList(),
    val hasOfflineVoicesForLang: Boolean = false,
    val previewingVoiceName: String? = null,
    val controlsSheetVisible: Boolean = false,
    val autoReadAloudHosts: Set<String> = emptySet(),
    val prefs: ReaderPrefsState = ReaderPrefsState(),
    val ttsPlaying: Boolean = false,
    val ttsIndex: Int = -1
) {
    val isAutoReadAloudForCurrentHost: Boolean
        get() = currentHost.isNotBlank() && currentHost in autoReadAloudHosts

    val dimmerOverlayAlpha: Float
        get() = ReaderModeManager.computeDimmerAlpha(prefs.brightness)
}

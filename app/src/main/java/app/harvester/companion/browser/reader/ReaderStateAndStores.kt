package app.harvester.companion.browser.reader

import android.content.Context
import android.content.SharedPreferences
import app.harvester.companion.privacy.UhShieldEngine
import kotlin.math.abs
import org.json.JSONObject

// --- Section: ReaderModels ---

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
    val contentFilter: Boolean = true,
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

// --- Section: ReaderPrefsStore ---

/**
 * Persistence layer for Reader Mode typography, content filter, theme, voice, and Auto Read Aloud settings.
 */
internal object ReaderPrefsStore {

    private const val PREFS_NAME = "uh_reader_mode_prefs"
    private const val K_THEME = "theme"
    private const val K_FONT = "font"
    private const val K_FONT_SIZE = "font_size"
    private const val K_LINE_SPACING = "line_spacing"
    private const val K_MARGIN = "margin"
    private const val K_SHOW_IMAGES = "show_images"
    private const val K_CONTENT_FILTER = "content_filter"
    private const val K_TTS_ENABLED = "tts_enabled"
    private const val K_TTS_SPEED = "tts_speed"
    private const val K_VOICE_GENDER = "voice_gender"
    private const val K_VOICE_NAME = "voice_name"
    private const val K_PAGE_MODE = "page_mode"
    private const val K_FULLSCREEN = "fullscreen"
    private const val K_BRIGHTNESS = "brightness"
    private const val K_AUTO_READ_ALOUD_HOSTS = "auto_read_aloud_hosts"
    private const val K_AUTO_READ_ALOUD_ALL = "auto_read_aloud_all"

    fun open(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(sp: SharedPreferences): Pair<ReaderPrefsState, Set<String>> {
        val theme = ReaderTheme.entries.firstOrNull { it.id == sp.getString(K_THEME, "sepia") } ?: ReaderTheme.SEPIA
        val savedFontId = sp.getString(K_FONT, null)
        val font = ReaderFont.entries.firstOrNull { it.id == savedFontId } ?: ReaderFont.SERIF
        val size = sp.getInt(K_FONT_SIZE, 19).coerceIn(14, 28)
        val lhVal = sp.getFloat(K_LINE_SPACING, 1.78f)
        val lineSpacing = ReaderLineSpacing.entries.minByOrNull { abs(it.value - lhVal) }
            ?: ReaderLineSpacing.COMFORTABLE
        val marginPx = sp.getInt(K_MARGIN, 24)
        val margin = ReaderMargin.entries.minByOrNull { abs(it.px - marginPx) } ?: ReaderMargin.MEDIUM
        val showImages = sp.getBoolean(K_SHOW_IMAGES, true)
        val contentFilter = sp.getBoolean(K_CONTENT_FILTER, true)
        val ttsEnabled = sp.getBoolean(K_TTS_ENABLED, true)
        val ttsSpeed = sp.getFloat(K_TTS_SPEED, 1.0f).coerceIn(0.75f, 2.0f)
        val voiceGender = ReaderVoiceGender.entries.firstOrNull { it.id == sp.getString(K_VOICE_GENDER, "male") }
            ?: ReaderVoiceGender.MALE
        val voiceName = sp.getString(K_VOICE_NAME, "").orEmpty()
        val pageMode = sp.getBoolean(K_PAGE_MODE, false)
        val isFullscreen = sp.getBoolean(K_FULLSCREEN, false)
        val brightness = sp.getFloat(K_BRIGHTNESS, -1f)
        val autoReadAloudAll = sp.getBoolean(K_AUTO_READ_ALOUD_ALL, false)
        val autoHosts = sp.getStringSet(K_AUTO_READ_ALOUD_HOSTS, emptySet())?.toSet() ?: emptySet()

        val prefs = ReaderPrefsState(
            theme = theme,
            font = font,
            fontSizePx = size,
            lineSpacing = lineSpacing,
            margin = margin,
            showImages = showImages,
            contentFilter = contentFilter,
            ttsEnabled = ttsEnabled,
            ttsSpeed = ttsSpeed,
            voiceGender = voiceGender,
            voiceName = voiceName,
            pageMode = pageMode,
            isFullscreen = isFullscreen,
            brightness = brightness,
            autoReadAloudAll = autoReadAloudAll
        )
        return prefs to autoHosts
    }

    fun savePrefs(sp: SharedPreferences?, p: ReaderPrefsState) {
        sp?.edit()
            ?.putString(K_THEME, p.theme.id)
            ?.putString(K_FONT, p.font.id)
            ?.putInt(K_FONT_SIZE, p.fontSizePx)
            ?.putFloat(K_LINE_SPACING, p.lineSpacing.value)
            ?.putInt(K_MARGIN, p.margin.px)
            ?.putBoolean(K_SHOW_IMAGES, p.showImages)
            ?.putBoolean(K_CONTENT_FILTER, p.contentFilter)
            ?.putBoolean(K_TTS_ENABLED, p.ttsEnabled)
            ?.putFloat(K_TTS_SPEED, p.ttsSpeed)
            ?.putString(K_VOICE_GENDER, p.voiceGender.id)
            ?.putString(K_VOICE_NAME, p.voiceName)
            ?.putBoolean(K_PAGE_MODE, p.pageMode)
            ?.putBoolean(K_FULLSCREEN, p.isFullscreen)
            ?.putFloat(K_BRIGHTNESS, p.brightness)
            ?.putBoolean(K_AUTO_READ_ALOUD_ALL, p.autoReadAloudAll)
            ?.apply()
    }

    fun saveAutoHosts(sp: SharedPreferences?, hosts: Set<String>) {
        sp?.edit()?.putStringSet(K_AUTO_READ_ALOUD_HOSTS, hosts)?.apply()
    }
}

// --- Section: ReaderProgressStore ---

/**
 * Lightweight LRU store remembering per-article Reader Mode scroll ratio and Book Page index
 * so returning to any long article resumes right where the reader left off.
 */
object ReaderProgressStore {

    private const val PREFS_NAME = "uh_reader_progress_lru"
    private const val K_ENTRIES = "entries_json"
    private const val MAX_ENTRIES = 150

    data class ArticleProgress(
        val scrollRatio: Float,
        val pageIndex: Int,
        val updatedAt: Long
    ) {
        fun toJson(): JSONObject = JSONObject().apply {
            put("scrollRatio", scrollRatio.toDouble())
            put("pageIndex", pageIndex)
            put("updatedAt", updatedAt)
        }
    }

    @Volatile
    private var prefs: SharedPreferences? = null

    private fun ensurePrefs(ctx: Context): SharedPreferences {
        prefs?.let { return it }
        return ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).also {
            prefs = it
        }
    }

    private fun normalizeKey(url: String): String {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return ""
        val cleaned = runCatching { UhShieldEngine.cleanTrackingUrl(trimmed) }.getOrDefault(trimmed)
        return cleaned.substringBefore("#").trimEnd('/')
    }

    @Synchronized
    fun save(ctx: Context, url: String, scrollRatio: Float, pageIndex: Int) {
        val key = normalizeKey(url)
        if (key.isEmpty()) return
        val clampedRatio = scrollRatio.coerceIn(0f, 1f)
        val clampedPage = pageIndex.coerceAtLeast(0)
        if (clampedRatio < 0.01f && clampedPage == 0) return

        val sp = ensurePrefs(ctx)
        val root = runCatching { JSONObject(sp.getString(K_ENTRIES, "{}") ?: "{}") }.getOrElse { JSONObject() }
        root.put(
            key,
            ArticleProgress(
                scrollRatio = clampedRatio,
                pageIndex = clampedPage,
                updatedAt = System.currentTimeMillis()
            ).toJson()
        )

        // Trim oldest entries beyond MAX_ENTRIES
        if (root.length() > MAX_ENTRIES) {
            val all = mutableListOf<Pair<String, Long>>()
            val keys = root.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val ts = root.optJSONObject(k)?.optLong("updatedAt", 0L) ?: 0L
                all.add(k to ts)
            }
            all.sortBy { it.second }
            val toDrop = all.size - MAX_ENTRIES
            for (i in 0 until toDrop) {
                root.remove(all[i].first)
            }
        }

        sp.edit().putString(K_ENTRIES, root.toString()).apply()
    }

    @Synchronized
    fun get(ctx: Context, url: String): ArticleProgress? {
        val key = normalizeKey(url)
        if (key.isEmpty()) return null
        val sp = ensurePrefs(ctx)
        val root = runCatching { JSONObject(sp.getString(K_ENTRIES, "{}") ?: "{}") }.getOrNull() ?: return null
        val obj = root.optJSONObject(key) ?: return null
        return ArticleProgress(
            scrollRatio = obj.optDouble("scrollRatio", 0.0).toFloat().coerceIn(0f, 1f),
            pageIndex = obj.optInt("pageIndex", 0).coerceAtLeast(0),
            updatedAt = obj.optLong("updatedAt", 0L)
        )
    }
}

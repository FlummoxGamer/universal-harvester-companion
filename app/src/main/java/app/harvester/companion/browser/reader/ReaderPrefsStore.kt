package app.harvester.companion.browser.reader

import android.content.Context
import android.content.SharedPreferences
import kotlin.math.abs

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
        val contentFilter = sp.getBoolean(K_CONTENT_FILTER, false)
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

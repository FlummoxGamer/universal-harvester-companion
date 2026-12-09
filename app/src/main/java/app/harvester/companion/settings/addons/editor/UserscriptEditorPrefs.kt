package app.harvester.companion.settings.addons.editor

import android.content.Context

internal object UserscriptEditorPrefs {
    private const val PREFS_NAME = "uh_userscript_editor_prefs"
    private const val KEY_FONT_SIZE = "font_size_sp"
    private const val KEY_WORD_WRAP = "word_wrap"
    private const val KEY_CONSOLE_FILTER = "console_filter"

    const val MIN_FONT_SIZE = 10f
    const val MAX_FONT_SIZE = 20f
    const val DEFAULT_FONT_SIZE = 13f

    private fun prefs(ctx: Context) =
        ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getFontSizeSp(ctx: Context): Float =
        prefs(ctx).getFloat(KEY_FONT_SIZE, DEFAULT_FONT_SIZE)
            .coerceIn(MIN_FONT_SIZE, MAX_FONT_SIZE)

    fun setFontSizeSp(ctx: Context, sp: Float) {
        prefs(ctx).edit()
            .putFloat(KEY_FONT_SIZE, sp.coerceIn(MIN_FONT_SIZE, MAX_FONT_SIZE))
            .apply()
    }

    fun isWordWrapEnabled(ctx: Context): Boolean =
        prefs(ctx).getBoolean(KEY_WORD_WRAP, false)

    fun setWordWrapEnabled(ctx: Context, enabled: Boolean) {
        prefs(ctx).edit().putBoolean(KEY_WORD_WRAP, enabled).apply()
    }

    fun getConsoleFilter(ctx: Context): String =
        prefs(ctx).getString(KEY_CONSOLE_FILTER, "ALL") ?: "ALL"

    fun setConsoleFilter(ctx: Context, filter: String) {
        prefs(ctx).edit().putString(KEY_CONSOLE_FILTER, filter).apply()
    }
}

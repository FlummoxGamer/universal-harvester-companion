package app.harvester.companion.browser.translate

import android.content.Context
import java.util.Locale

/**
 * Persistence helpers for UH Translation preferences (preferred target language,
 * auto-offer banner toggle, and offline engine toggle).
 */
internal object TranslationPrefsStore {

    private const val PREFS_NAME = "uh_translation_prefs"
    private const val KEY_PREFERRED_TARGET_LANG = "preferred_target_lang"
    private const val KEY_AUTO_OFFER_PILL = "auto_offer_translate_pill_v2"
    private const val KEY_USE_OFFLINE_ENGINE = "use_offline_translate_engine"

    data class Snapshot(
        val preferredTargetLang: String,
        val autoOfferEnabled: Boolean,
        val useOfflineEngine: Boolean,
    )

    fun load(context: Context): Snapshot {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val savedTarget = prefs.getString(KEY_PREFERRED_TARGET_LANG, null)
            ?.ifBlank { null }
            ?: Locale.getDefault().language.ifBlank { "en" }
        return Snapshot(
            preferredTargetLang = savedTarget,
            autoOfferEnabled = prefs.getBoolean(KEY_AUTO_OFFER_PILL, false),
            useOfflineEngine = prefs.getBoolean(KEY_USE_OFFLINE_ENGINE, false),
        )
    }

    fun setUseOfflineEngine(context: Context?, offline: Boolean) {
        context?.applicationContext
            ?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            ?.edit()?.putBoolean(KEY_USE_OFFLINE_ENGINE, offline)?.apply()
    }

    fun setAutoOfferEnabled(context: Context?, enabled: Boolean) {
        context?.applicationContext
            ?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            ?.edit()?.putBoolean(KEY_AUTO_OFFER_PILL, enabled)?.apply()
    }

    fun setPreferredTargetLanguage(context: Context?, langCode: String) {
        context?.applicationContext
            ?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            ?.edit()?.putString(KEY_PREFERRED_TARGET_LANG, langCode)?.apply()
    }
}

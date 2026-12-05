package app.harvester.companion.browser.translate

import android.content.Context
import java.util.Locale

enum class OnlineTranslateProvider(
    val id: String,
    val label: String,
    val subtitle: String,
) {
    AUTO("auto", "Auto (Dual Cloud)", "Primary cloud translator with automatic failover"),
    PRIMARY("google", "Cloud Engine A", "Multi-query & batch fast translator"),
    SECONDARY("yandex", "Cloud Engine B", "Mobile JSON translator endpoint");

    companion object {
        fun fromId(id: String?): OnlineTranslateProvider {
            if (id.equals("microsoft", ignoreCase = true)) return AUTO
            if (id.equals("primary", ignoreCase = true)) return PRIMARY
            if (id.equals("secondary", ignoreCase = true)) return SECONDARY
            return entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: AUTO
        }
    }
}

/**
 * Persistence helpers for UH Translation preferences (preferred target language,
 * auto-offer banner toggle, offline engine toggle, and online provider).
 */
internal object TranslationPrefsStore {

    private const val PREFS_NAME = "uh_translation_prefs"
    private const val KEY_PREFERRED_TARGET_LANG = "preferred_target_lang"
    private const val KEY_AUTO_OFFER_PILL = "auto_offer_translate_pill_v2"
    private const val KEY_USE_OFFLINE_ENGINE = "use_offline_translate_engine"
    private const val KEY_ONLINE_PROVIDER = "preferred_online_provider"

    data class Snapshot(
        val preferredTargetLang: String,
        val autoOfferEnabled: Boolean,
        val useOfflineEngine: Boolean,
        val preferredOnlineProvider: OnlineTranslateProvider,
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
            preferredOnlineProvider = OnlineTranslateProvider.fromId(
                prefs.getString(KEY_ONLINE_PROVIDER, OnlineTranslateProvider.AUTO.id)
            ),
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

    fun setPreferredOnlineProvider(context: Context?, provider: OnlineTranslateProvider) {
        context?.applicationContext
            ?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            ?.edit()?.putString(KEY_ONLINE_PROVIDER, provider.id)?.apply()
    }
}

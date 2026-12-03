package app.harvester.companion.browser.translate

import mozilla.components.concept.engine.translate.Language
import mozilla.components.concept.engine.translate.LanguageModel
import mozilla.components.concept.engine.translate.LanguageSetting
import java.util.Locale

enum class TranslatePillPhase {
    HIDDEN,
    OFFER,
    DOWNLOADING_MODEL,
    TRANSLATING,
    COMPLETED,
    ERROR,
}

data class TranslationUiState(
    val isEngineSupported: Boolean = true,
    val isLoadingLanguages: Boolean = false,
    val useOfflineEngine: Boolean = false,
    val fromLanguages: List<Language> = TranslationLanguageHelpers.ONLINE_LANGUAGES,
    val toLanguages: List<Language> = TranslationLanguageHelpers.ONLINE_LANGUAGES,
    val languageModels: List<LanguageModel> = emptyList(),
    val languageSettings: Map<String, LanguageSetting> = emptyMap(),
    val neverTranslateSites: List<String> = emptyList(),
    val currentSiteNeverTranslate: Boolean = false,
    val isAutoDetect: Boolean = true,
    val manualFromLang: String? = null,
    val detectedDocLang: String? = null,
    val preferredTargetLang: String = Locale.getDefault().language.ifBlank { "en" },
    val autoOfferEnabled: Boolean = false,
    val preferredOnlineProvider: OnlineTranslateProvider = OnlineTranslateProvider.AUTO,
    val barVisible: Boolean = false,
    val onlineTranslatedTabId: String? = null,
    val onlineTranslatedUrl: String? = null,
    val onlineTranslatedToLang: String? = null,
    val pairDownloadSizeBytes: Long? = null,
    val isBusy: Boolean = false,
    val statusMessage: String? = null,
    val errorMessage: String? = null,
    val lastTranslateMs: Long? = null,
    val offerTabId: String? = null,
    val offerFromLang: String? = null,
    val offerToLang: String? = null,
    val offerHost: String? = null,
    val pillPhase: TranslatePillPhase = TranslatePillPhase.HIDDEN,
    val pillMessage: String = "",
    val pillProgress: Float = 0f,
    val pillTargetLang: String? = null,
    val pillCanRestore: Boolean = false,
    val pillCanRetry: Boolean = false,
) {
    fun effectiveFromCode(): String = if (isAutoDetect) {
        "auto"
    } else {
        manualFromLang?.ifBlank { null } ?: detectedDocLang?.ifBlank { null } ?: "auto"
    }

    fun resolvedSourceLangForRules(): String {
        return if (!isAutoDetect && !manualFromLang.isNullOrBlank()) {
            manualFromLang
        } else {
            detectedDocLang?.ifBlank { null } ?: "es"
        }
    }

    fun sourceTabDisplayLabel(): String {
        return if (isAutoDetect) {
            val det = detectedDocLang?.ifBlank { null }
            if (det != null) "${UhTranslationManager.languageDisplayName(det)} (Auto)"
            else "Auto-detect"
        } else {
            val code = manualFromLang?.ifBlank { null } ?: detectedDocLang ?: "auto"
            if (code == "auto") "Auto-detect" else UhTranslationManager.languageDisplayName(code)
        }
    }

    fun targetTabDisplayLabel(): String {
        val code = preferredTargetLang.ifBlank { "en" }
        return UhTranslationManager.languageDisplayName(code)
    }

    fun activeFromLanguageList(): List<Language> =
        if (useOfflineEngine) fromLanguages else TranslationLanguageHelpers.ONLINE_LANGUAGES

    fun activeToLanguageList(): List<Language> =
        if (useOfflineEngine) toLanguages else TranslationLanguageHelpers.ONLINE_LANGUAGES

    fun isCurrentTabTranslated(tabId: String?, tabUrl: String?, engineTranslated: Boolean): Boolean {
        if (engineTranslated) return true
        return !tabId.isNullOrBlank() &&
            tabId == onlineTranslatedTabId &&
            !tabUrl.isNullOrBlank() &&
            !onlineTranslatedUrl.isNullOrBlank() &&
            tabUrl.substringBefore('#') == onlineTranslatedUrl.substringBefore('#')
    }
}

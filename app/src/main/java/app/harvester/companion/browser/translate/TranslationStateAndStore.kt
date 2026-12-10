package app.harvester.companion.browser.translate

import android.content.Context
import android.os.Handler
import app.harvester.companion.GeckoWebExtensionBridge
import app.harvester.companion.UHLog
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import mozilla.components.concept.engine.translate.Language
import mozilla.components.concept.engine.translate.LanguageModel
import mozilla.components.concept.engine.translate.LanguageSetting

// --- Section: TranslationModels ---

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

    fun isCurrentTabTranslated(tabId: String?, tabUrl: String?, geckoTranslated: Boolean): Boolean {
        if (geckoTranslated) return true
        return !tabId.isNullOrBlank() &&
            tabId == onlineTranslatedTabId &&
            !tabUrl.isNullOrBlank() &&
            !onlineTranslatedUrl.isNullOrBlank() &&
            tabUrl.substringBefore('#') == onlineTranslatedUrl.substringBefore('#')
    }
}

// --- Section: TranslationPrefsStore ---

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

// --- Section: TranslationTimers ---

/**
 * Manages auto-hide timers for the status pill and translation timeout watchdogs.
 */
internal class TranslationTimers(
    private val mainHandler: Handler,
    private val state: MutableStateFlow<TranslationUiState>,
    private val onWatchdogTimedOut: () -> String?,
) {
    private var pillAutoHideRunnable: Runnable? = null
    private var translateWatchdogRunnable: Runnable? = null

    fun cancelPillAutoHide() {
        pillAutoHideRunnable?.let { mainHandler.removeCallbacks(it) }
        pillAutoHideRunnable = null
    }

    fun schedulePillAutoHide(delayMs: Long) {
        cancelPillAutoHide()
        val runnable = Runnable {
            state.update { current ->
                if (current.pillPhase == TranslatePillPhase.COMPLETED || current.pillPhase == TranslatePillPhase.ERROR) {
                    current.copy(
                        barVisible = false,
                        pillPhase = TranslatePillPhase.HIDDEN,
                        pillMessage = "",
                        pillProgress = 0f,
                        pillCanRestore = false,
                        pillCanRetry = false,
                    )
                } else {
                    current
                }
            }
        }
        pillAutoHideRunnable = runnable
        mainHandler.postDelayed(runnable, delayMs)
    }

    fun cancelTranslateWatchdog() {
        translateWatchdogRunnable?.let { mainHandler.removeCallbacks(it) }
        translateWatchdogRunnable = null
    }

    fun scheduleTranslateWatchdog(timeoutMs: Long) {
        cancelTranslateWatchdog()
        val runnable = Runnable {
            val st = state.value
            if (st.isBusy && (
                    st.pillPhase == TranslatePillPhase.DOWNLOADING_MODEL ||
                        st.pillPhase == TranslatePillPhase.TRANSLATING
                    )
            ) {
                val diag = onWatchdogTimedOut()
                val msg = if (st.useOfflineEngine) {
                    "Offline translation timed out — check pack download"
                } else if (!diag.isNullOrBlank()) {
                    "Timed out ($diag)"
                } else {
                    "Translation timed out — check connection or try Offline Mode"
                }
                UHLog.w("translate_online", "Watchdog timeout: $msg")
                state.update {
                    it.copy(
                        isBusy = false,
                        statusMessage = null,
                        errorMessage = msg,
                        pillPhase = TranslatePillPhase.ERROR,
                        pillMessage = msg,
                        pillProgress = 0f,
                        pillCanRestore = false,
                        pillCanRetry = true,
                    )
                }
                GeckoWebExtensionBridge.sendReaderTranslatingState(false)
                schedulePillAutoHide(5500L)
            }
        }
        translateWatchdogRunnable = runnable
        mainHandler.postDelayed(runnable, timeoutMs)
    }
}

// --- Section: TranslationStateReducer ---

/**
 * Pure state-transition reducer for translation preferences, language selection, and pill visibility.
 */
internal class TranslationStateReducer(
    private val state: MutableStateFlow<TranslationUiState>,
    private val contextProvider: () -> Context?,
    private val timers: TranslationTimers,
    private val onOfferDismissed: (tabId: String, host: String?) -> Unit,
) {
    fun applyLoadedPrefs(snapshot: TranslationPrefsStore.Snapshot) {
        state.update {
            it.copy(
                preferredTargetLang = snapshot.preferredTargetLang,
                autoOfferEnabled = snapshot.autoOfferEnabled,
                useOfflineEngine = snapshot.useOfflineEngine,
                preferredOnlineProvider = snapshot.preferredOnlineProvider,
            )
        }
    }

    fun setUseOfflineEngine(offline: Boolean) {
        TranslationPrefsStore.setUseOfflineEngine(contextProvider(), offline)
        state.update { it.copy(useOfflineEngine = offline, errorMessage = null) }
    }

    fun setPreferredOnlineProvider(provider: OnlineTranslateProvider) {
        TranslationPrefsStore.setPreferredOnlineProvider(contextProvider(), provider)
        state.update { it.copy(preferredOnlineProvider = provider, errorMessage = null) }
    }

    fun setAutoOfferEnabled(enabled: Boolean) {
        TranslationPrefsStore.setAutoOfferEnabled(contextProvider(), enabled)
        state.update { cur ->
            val hideOffer = !enabled && cur.pillPhase == TranslatePillPhase.OFFER
            cur.copy(
                autoOfferEnabled = enabled,
                pillPhase = if (hideOffer) TranslatePillPhase.HIDDEN else cur.pillPhase,
                pillMessage = if (hideOffer) "" else cur.pillMessage,
                offerTabId = if (hideOffer) null else cur.offerTabId,
                offerFromLang = if (hideOffer) null else cur.offerFromLang,
                offerToLang = if (hideOffer) null else cur.offerToLang,
            )
        }
    }

    fun setSourceAutoDetect() {
        state.update {
            it.copy(isAutoDetect = true, manualFromLang = null, errorMessage = null)
        }
    }

    fun setManualSourceLanguage(langCode: String) {
        val clean = langCode.trim()
        if (clean.isBlank() || clean.equals("auto", ignoreCase = true)) {
            setSourceAutoDetect()
            return
        }
        state.update {
            it.copy(isAutoDetect = false, manualFromLang = clean, errorMessage = null)
        }
    }

    fun setPreferredTargetLanguage(langCode: String) {
        val clean = langCode.trim()
        if (clean.isBlank()) return
        TranslationPrefsStore.setPreferredTargetLanguage(contextProvider(), clean)
        state.update { it.copy(preferredTargetLang = clean, errorMessage = null) }
    }

    fun swapLanguages() {
        val cur = state.value
        val resolvedFrom = if (cur.isAutoDetect) {
            cur.detectedDocLang?.ifBlank { null } ?: "en"
        } else {
            cur.manualFromLang?.ifBlank { null } ?: cur.detectedDocLang?.ifBlank { null } ?: "en"
        }
        val currentTo = cur.preferredTargetLang.ifBlank { "en" }
        setManualSourceLanguage(currentTo)
        setPreferredTargetLanguage(resolvedFrom)
    }

    fun showTranslateBar() {
        state.update { it.copy(barVisible = true) }
    }

    fun hideTranslateBar() {
        timers.cancelPillAutoHide()
        state.update {
            it.copy(
                barVisible = false,
                pillPhase = if (it.pillPhase == TranslatePillPhase.OFFER) it.pillPhase else TranslatePillPhase.HIDDEN,
                pillMessage = "",
            )
        }
    }

    fun dismissPill() {
        timers.cancelPillAutoHide()
        val cur = state.value
        if (cur.pillPhase == TranslatePillPhase.OFFER && !cur.offerTabId.isNullOrBlank()) {
            onOfferDismissed(cur.offerTabId, cur.offerHost)
        }
        state.update {
            it.copy(
                barVisible = false,
                pillPhase = TranslatePillPhase.HIDDEN,
                pillMessage = "",
                pillProgress = 0f,
                pillCanRestore = false,
                pillCanRetry = false,
                offerTabId = null,
                offerFromLang = null,
                offerToLang = null,
                offerHost = null,
            )
        }
    }
}

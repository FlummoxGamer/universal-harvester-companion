package app.harvester.companion.browser.translate

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/**
 * Pure state-transition reducer for translation preferences, language selection, and pill visibility.
 */
internal class TranslationStateReducer(
    private val state: MutableStateFlow<TranslationUiState>,
    private val contextProvider: () -> Context?,
    private val timers: TranslationTimers,
    private val onOfferDismissed: (tabId: String, host: String?) -> Unit,
) {
    fun applyLoadedPrefs(snapshot: TranslationPrefsStore.PrefsSnapshot) {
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

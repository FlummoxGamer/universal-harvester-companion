package app.harvester.companion.browser.translate

import app.harvester.companion.GeckoWebExtensionBridge
import app.harvester.companion.browser.reader.ReaderModeManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import mozilla.components.browser.state.state.TranslationsState

internal object OfflineTranslationSyncHelper {

    fun handlePendingSync(
        pendingId: String,
        tabId: String?,
        tabState: TranslationsState?,
        cur: TranslationUiState,
        lastRequestedFrom: String,
        lastRequestedTo: String,
        translateStartedAtMs: Long,
        state: MutableStateFlow<TranslationUiState>,
        timers: TranslationTimers,
        packManager: OfflineModelPackManager,
        displayNameProvider: (String) -> String,
        onClearPending: () -> Unit,
    ): Boolean {
        if (tabId == null || tabId != pendingId) {
            onClearPending()
            timers.cancelTranslateWatchdog()
            state.update {
                if (it.pillPhase == TranslatePillPhase.DOWNLOADING_MODEL || it.pillPhase == TranslatePillPhase.TRANSLATING) {
                    it.copy(isBusy = false, statusMessage = null, pillPhase = TranslatePillPhase.HIDDEN, pillMessage = "")
                } else {
                    it
                }
            }
            return false
        }
        if (tabState == null) return false

        if (tabState.isTranslated && !tabState.isTranslateProcessing) {
            onClearPending()
            timers.cancelTranslateWatchdog()
            val elapsed = (System.currentTimeMillis() - translateStartedAtMs).coerceAtLeast(100L)
            val targetCode = tabState.translationEngineState?.requestedTranslationPair?.toLanguage
                ?.ifBlank { null } ?: lastRequestedTo
            val fromCode = tabState.translationEngineState?.requestedTranslationPair?.fromLanguage
                ?.ifBlank { null } ?: lastRequestedFrom
            val targetShort = TranslationLanguageHelpers.languageShortLabel(targetCode)
            val msg = "Translated offline to $targetShort · ${TranslationLanguageHelpers.formatDurationShort(elapsed)}"
            state.update {
                it.copy(
                    isBusy = false,
                    barVisible = true,
                    statusMessage = msg,
                    errorMessage = null,
                    lastTranslateMs = elapsed,
                    pillPhase = TranslatePillPhase.COMPLETED,
                    pillMessage = msg,
                    pillProgress = 1f,
                    pillTargetLang = targetShort,
                    pillCanRestore = true,
                    pillCanRetry = false,
                    offerTabId = null,
                    offerFromLang = null,
                    offerToLang = null,
                    offerHost = null,
                )
            }
            timers.schedulePillAutoHide(1600L)
            GeckoWebExtensionBridge.sendReaderTranslatingState(false)
            if (ReaderModeManager.state.value.isActive) {
                GeckoWebExtensionBridge.sendReaderOfflineTranslateSweep(targetCode)
                ReaderModeManager.onPageTranslationChanged(targetCode, alreadyAppliedInReader = true)
            } else {
                ReaderModeManager.onPageTranslationChanged(targetCode, alreadyAppliedInReader = false)
            }
            packManager.persistOfflinePacksForPair(fromCode, targetCode)
            return true
        }

        if (tabState.isTranslateProcessing) {
            val elapsed = System.currentTimeMillis() - translateStartedAtMs
            if (elapsed > 1500L && cur.pillPhase == TranslatePillPhase.DOWNLOADING_MODEL) {
                val fromName = displayNameProvider(lastRequestedFrom)
                val sizeStr = TranslationLanguageHelpers.formatBytes(cur.pairDownloadSizeBytes)
                val hint = if (sizeStr.isNotBlank()) " ($sizeStr)" else ""
                state.update {
                    it.copy(
                        pillMessage = "Downloading $fromName pack$hint…",
                        statusMessage = "Downloading & setting up $fromName offline pack$hint…",
                    )
                }
            }
            return true
        }

        if (tabState.translationError != null) {
            onClearPending()
            timers.cancelTranslateWatchdog()
            val msg = "Offline translation failed for this page"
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
            timers.schedulePillAutoHide(5500L)
            return true
        }
        return false
    }

    fun clearOfferIfPresent(state: MutableStateFlow<TranslationUiState>) {
        if (state.value.pillPhase == TranslatePillPhase.OFFER) {
            state.update {
                it.copy(
                    pillPhase = TranslatePillPhase.HIDDEN,
                    pillMessage = "",
                    offerTabId = null,
                    offerFromLang = null,
                    offerToLang = null,
                    offerHost = null,
                )
            }
        }
    }
}

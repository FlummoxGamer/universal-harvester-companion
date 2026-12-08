package app.harvester.companion.browser.translate

import android.os.Handler
import app.harvester.companion.GeckoWebExtensionBridge
import app.harvester.companion.UHLog
import app.harvester.companion.browser.reader.ReaderModeManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import mozilla.components.browser.state.state.TranslationsState
import mozilla.components.browser.state.store.BrowserStore
import mozilla.components.concept.engine.Engine
import mozilla.components.concept.engine.EngineSession
import mozilla.components.concept.engine.translate.LanguageSetting
import mozilla.components.concept.engine.translate.ModelOperation
import mozilla.components.concept.engine.translate.TranslationOptions
import java.util.concurrent.ConcurrentHashMap

/**
 * Coordinates on-device offline translation state sync, auto-offer triggers,
 * and delegates pack management to [OfflineModelPackManager].
 */
internal class OfflineTranslationCoordinator(
    private val mainHandler: Handler,
    private val state: MutableStateFlow<TranslationUiState>,
    private val timers: TranslationTimers,
    engineProvider: () -> Engine?,
    storeProvider: () -> BrowserStore?,
    private val displayNameProvider: (String) -> String,
    private val onRequestAutoTranslate: (fromLang: String, toLang: String) -> Unit,
    private val onDismissOffer: () -> Unit,
    private val onUpdateLastRequested: (fromLang: String, toLang: String) -> Unit,
    private val getLastRequested: () -> Pair<String, String>,
) {
    private val packManager = OfflineModelPackManager(
        mainHandler = mainHandler,
        state = state,
        engineProvider = engineProvider,
        storeProvider = storeProvider,
    )

    @Volatile
    private var pendingTabId: String? = null

    @Volatile
    private var translateStartedAtMs: Long = 0L

    private val dismissedOfferKeys = ConcurrentHashMap.newKeySet<String>()
    private val autoTranslatedPageKeys = ConcurrentHashMap.newKeySet<String>()

    fun clearPending() {
        pendingTabId = null
    }

    fun markOfferDismissed(tabId: String, host: String?) {
        dismissedOfferKeys.add("$tabId|${host.orEmpty()}")
    }

    fun syncFromGeckoTabState(tabId: String?, tabUrl: String?, tabState: TranslationsState?) {
        val cur = state.value

        val rawDetected = tabState?.translationEngineState?.detectedLanguages?.documentLangTag
            ?.trim()?.ifBlank { null }
        if (rawDetected != null && rawDetected != cur.detectedDocLang) {
            state.update { it.copy(detectedDocLang = rawDetected) }
        }

        val (lastRequestedFrom, lastRequestedTo) = getLastRequested()
        val pendingId = pendingTabId
        if (pendingId != null && OfflineTranslationSyncHelper.handlePendingSync(
                pendingId = pendingId,
                tabId = tabId,
                tabState = tabState,
                cur = cur,
                lastRequestedFrom = lastRequestedFrom,
                lastRequestedTo = lastRequestedTo,
                translateStartedAtMs = translateStartedAtMs,
                state = state,
                timers = timers,
                packManager = packManager,
                displayNameProvider = displayNameProvider,
                onClearPending = { pendingTabId = null },
            )
        ) {
            return
        }

        if (tabId.isNullOrBlank() || tabState == null || tabUrl.isNullOrBlank() ||
            (!tabUrl.startsWith("http://") && !tabUrl.startsWith("https://"))
        ) {
            OfflineTranslationSyncHelper.clearOfferIfPresent(state)
            return
        }

        val alreadyTranslated = state.value.isCurrentTabTranslated(tabId, tabUrl, tabState.isTranslated)
        if (alreadyTranslated || tabState.isTranslateProcessing || tabState.isRestoreProcessing) {
            OfflineTranslationSyncHelper.clearOfferIfPresent(state)
            return
        }

        if (cur.isBusy ||
            cur.pillPhase == TranslatePillPhase.DOWNLOADING_MODEL ||
            cur.pillPhase == TranslatePillPhase.TRANSLATING ||
            cur.pillPhase == TranslatePillPhase.COMPLETED ||
            cur.pillPhase == TranslatePillPhase.ERROR
        ) {
            return
        }

        val resolvedFrom = rawDetected?.let { packManager.resolveSupportedFromCode(it) ?: it }
        val targetLang = cur.preferredTargetLang.ifBlank { "en" }
        val host = TranslationLanguageHelpers.extractHost(tabUrl)

        if (resolvedFrom == null ||
            TranslationLanguageHelpers.baseLang(resolvedFrom)
                .equals(TranslationLanguageHelpers.baseLang(targetLang), ignoreCase = true)
        ) {
            OfflineTranslationSyncHelper.clearOfferIfPresent(state)
            return
        }

        if (TranslationLanguageHelpers.isHostNeverTranslated(host, tabUrl, cur.neverTranslateSites)) {
            if (cur.pillPhase == TranslatePillPhase.OFFER) onDismissOffer()
            return
        }

        val langRule = cur.languageSettings[resolvedFrom]
            ?: cur.languageSettings[TranslationLanguageHelpers.baseLang(resolvedFrom)]
            ?: LanguageSetting.OFFER

        if (langRule == LanguageSetting.NEVER) {
            if (cur.pillPhase == TranslatePillPhase.OFFER) onDismissOffer()
            return
        }

        if (langRule == LanguageSetting.ALWAYS) {
            val pageKey = "$tabId|$tabUrl"
            if (autoTranslatedPageKeys.add(pageKey)) {
                onRequestAutoTranslate("auto", targetLang)
            }
            return
        }

        if (!cur.autoOfferEnabled) return
        val dismissKey = "$tabId|$host"
        if (dismissKey in dismissedOfferKeys) {
            if (cur.pillPhase == TranslatePillPhase.OFFER) {
                state.update { it.copy(pillPhase = TranslatePillPhase.HIDDEN, pillMessage = "") }
            }
            return
        }

        val shouldOffer = tabState.isExpectedTranslate || !rawDetected.isNullOrBlank()
        if (!shouldOffer) return

        val toShort = TranslationLanguageHelpers.languageShortLabel(targetLang)
        if (cur.pillPhase != TranslatePillPhase.OFFER ||
            cur.offerTabId != tabId ||
            cur.offerFromLang != resolvedFrom ||
            cur.offerHost != host
        ) {
            state.update {
                it.copy(
                    pillPhase = TranslatePillPhase.OFFER,
                    pillMessage = "Translate",
                    pillProgress = 0f,
                    pillTargetLang = toShort,
                    offerTabId = tabId,
                    offerFromLang = resolvedFrom,
                    offerToLang = targetLang,
                    offerHost = host,
                )
            }
        }
    }

    fun translate(
        tabId: String,
        session: EngineSession,
        tabTranslationsState: TranslationsState,
        fromLang: String,
        toLang: String,
    ) {
        if (state.value.onlineTranslatedTabId == tabId) {
            GeckoWebExtensionBridge.restoreOnlinePageTranslation()
            state.update {
                it.copy(onlineTranslatedTabId = null, onlineTranslatedUrl = null, onlineTranslatedToLang = null)
            }
        }

        val cleanTo = packManager.resolveSupportedToCode(toLang) ?: toLang
        val detected = tabTranslationsState.translationEngineState?.detectedLanguages?.documentLangTag
            ?.trim()?.ifBlank { null } ?: state.value.detectedDocLang
        val cleanFromRaw = if (fromLang.isBlank() || fromLang.equals("auto", ignoreCase = true)) {
            detected ?: state.value.fromLanguages.firstOrNull {
                !TranslationLanguageHelpers.baseLang(it.code)
                    .equals(TranslationLanguageHelpers.baseLang(cleanTo), ignoreCase = true)
            }?.code ?: "es"
        } else {
            fromLang
        }
        val cleanFrom = packManager.resolveSupportedFromCode(cleanFromRaw) ?: cleanFromRaw

        if (TranslationLanguageHelpers.baseLang(cleanFrom)
                .equals(TranslationLanguageHelpers.baseLang(cleanTo), ignoreCase = true)
        ) {
            state.update { it.copy(errorMessage = "Source and target languages are the same.") }
            return
        }

        onUpdateLastRequested(cleanFrom, cleanTo)

        val needsDownload = !isModelDownloaded(cleanFrom) || !isModelDownloaded(cleanTo)
        val phase = if (needsDownload) TranslatePillPhase.DOWNLOADING_MODEL else TranslatePillPhase.TRANSLATING
        val sizeStr = TranslationLanguageHelpers.formatBytes(state.value.pairDownloadSizeBytes)
        val sizeSuffix = if (sizeStr.isNotBlank()) " ($sizeStr)" else ""
        val statusMsg = if (needsDownload) {
            "Downloading & setting up ${displayNameProvider(cleanFrom)} pack$sizeSuffix…"
        } else {
            "Translating offline to ${TranslationLanguageHelpers.languageShortLabel(cleanTo)}…"
        }

        pendingTabId = tabId
        translateStartedAtMs = System.currentTimeMillis()
        state.update {
            it.copy(
                isBusy = true,
                barVisible = true,
                statusMessage = statusMsg,
                errorMessage = null,
                pillPhase = phase,
                pillMessage = statusMsg,
                pillProgress = 0f,
                pillTargetLang = TranslationLanguageHelpers.languageShortLabel(cleanTo),
                pillCanRestore = false,
                pillCanRetry = false,
                offerTabId = null,
                offerFromLang = null,
                offerToLang = null,
                offerHost = null,
            )
        }
        GeckoWebExtensionBridge.sendReaderTranslatingState(true)
        timers.scheduleTranslateWatchdog(if (needsDownload) 90000L else 20000L)

        mainHandler.post {
            try {
                if (ReaderModeManager.state.value.isActive) {
                    GeckoWebExtensionBridge.sendReaderOfflineTranslateSweep(cleanTo)
                }
                session.requestTranslate(
                    fromLanguage = cleanFrom,
                    toLanguage = cleanTo,
                    options = TranslationOptions(downloadModel = true),
                )
            } catch (e: Exception) {
                pendingTabId = null
                timers.cancelTranslateWatchdog()
                GeckoWebExtensionBridge.sendReaderTranslatingState(false)
                UHLog.w("translate", "requestTranslate failed: ${e.message}")
                val errMsg = e.message ?: "Offline translation failed."
                state.update {
                    it.copy(
                        isBusy = false,
                        statusMessage = null,
                        errorMessage = errMsg,
                        pillPhase = TranslatePillPhase.ERROR,
                        pillMessage = errMsg,
                        pillProgress = 0f,
                        pillCanRestore = false,
                        pillCanRetry = true,
                    )
                }
                timers.schedulePillAutoHide(5500L)
            }
        }
    }

    fun isModelDownloaded(langCode: String): Boolean = packManager.isModelDownloaded(langCode)

    fun refreshEngineCapabilities() = packManager.refreshEngineCapabilities()

    fun refreshCurrentTabSiteSetting() = packManager.refreshCurrentTabSiteSetting()

    fun fetchPairDownloadSize(fromLang: String, toLang: String) =
        packManager.fetchPairDownloadSize(fromLang, toLang)

    fun setLanguageRule(languageCode: String, setting: LanguageSetting) =
        packManager.setLanguageRule(languageCode, setting)

    fun setNeverTranslateCurrentSite(neverTranslate: Boolean) =
        packManager.setNeverTranslateCurrentSite(neverTranslate)

    fun removeNeverTranslateSite(origin: String) = packManager.removeNeverTranslateSite(origin)

    fun manageLanguageModel(langCode: String, operation: ModelOperation) =
        packManager.manageLanguageModel(langCode, operation)
}

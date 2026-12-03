package app.harvester.companion.browser.translate

import android.os.Handler
import app.harvester.companion.GeckoWebExtensionBridge
import app.harvester.companion.UHLog
import app.harvester.companion.browser.reader.ReaderModeManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import mozilla.components.browser.state.selector.selectedTab
import mozilla.components.browser.state.state.TranslationsState
import mozilla.components.browser.state.store.BrowserStore
import mozilla.components.concept.engine.Engine
import mozilla.components.concept.engine.EngineSession
import mozilla.components.concept.engine.translate.LanguageModel
import mozilla.components.concept.engine.translate.LanguageSetting
import mozilla.components.concept.engine.translate.ModelManagementOptions
import mozilla.components.concept.engine.translate.ModelOperation
import mozilla.components.concept.engine.translate.ModelState
import mozilla.components.concept.engine.translate.OperationLevel
import mozilla.components.concept.engine.translate.TranslationOptions
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Coordinates on-device offline translation, pack downloads, per-language/site rules, and offer triggers.
 */
internal class OfflineTranslationCoordinator(
    private val mainHandler: Handler,
    private val state: MutableStateFlow<TranslationUiState>,
    private val timers: TranslationTimers,
    private val engineProvider: () -> Engine?,
    private val storeProvider: () -> BrowserStore?,
    private val displayNameProvider: (String) -> String,
    private val onRequestAutoTranslate: (fromLang: String, toLang: String) -> Unit,
    private val onDismissOffer: () -> Unit,
    private val onUpdateLastRequested: (fromLang: String, toLang: String) -> Unit,
    private val getLastRequested: () -> Pair<String, String>,
) {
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
        if (pendingId != null) {
            if (tabId == null || tabId != pendingId) {
                pendingTabId = null
                timers.cancelTranslateWatchdog()
                state.update {
                    if (it.pillPhase == TranslatePillPhase.DOWNLOADING_MODEL || it.pillPhase == TranslatePillPhase.TRANSLATING) {
                        it.copy(isBusy = false, statusMessage = null, pillPhase = TranslatePillPhase.HIDDEN, pillMessage = "")
                    } else {
                        it
                    }
                }
            } else if (tabState != null) {
                if (tabState.isTranslated && !tabState.isTranslateProcessing) {
                    pendingTabId = null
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
                    persistOfflinePacksForPair(fromCode, targetCode)
                    return
                } else if (tabState.isTranslateProcessing) {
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
                    return
                } else if (tabState.translationError != null) {
                    pendingTabId = null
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
                    return
                }
            }
        }

        if (tabId.isNullOrBlank() || tabState == null || tabUrl.isNullOrBlank() ||
            (!tabUrl.startsWith("http://") && !tabUrl.startsWith("https://"))
        ) {
            clearOfferIfPresent()
            return
        }

        val alreadyTranslated = state.value.isCurrentTabTranslated(tabId, tabUrl, tabState.isTranslated)
        if (alreadyTranslated || tabState.isTranslateProcessing || tabState.isRestoreProcessing) {
            clearOfferIfPresent()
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

        val resolvedFrom = rawDetected?.let { resolveSupportedFromCode(it) ?: it }
        val targetLang = cur.preferredTargetLang.ifBlank { "en" }
        val host = TranslationLanguageHelpers.extractHost(tabUrl)
        val sameLanguage = resolvedFrom == null ||
            TranslationLanguageHelpers.baseLang(resolvedFrom)
                .equals(TranslationLanguageHelpers.baseLang(targetLang), ignoreCase = true)

        if (sameLanguage || resolvedFrom == null) {
            clearOfferIfPresent()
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

    private fun clearOfferIfPresent() {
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

        val cleanTo = resolveSupportedToCode(toLang) ?: toLang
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
        val cleanFrom = resolveSupportedFromCode(cleanFromRaw) ?: cleanFromRaw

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

    private fun persistOfflinePacksForPair(fromCode: String, toCode: String) {
        val engine = engineProvider() ?: return
        val candidates = listOf(fromCode, toCode)
            .map { it.trim() }
            .filter { it.isNotBlank() && !it.equals("auto", ignoreCase = true) && !it.equals("en", ignoreCase = true) }
            .distinct()

        for (code in candidates) {
            if (!isModelDownloaded(code)) {
                mainHandler.post {
                    try {
                        engine.manageTranslationsLanguageModel(
                            options = ModelManagementOptions(
                                languageToManage = code,
                                operation = ModelOperation.DOWNLOAD,
                                operationLevel = OperationLevel.LANGUAGE,
                            ),
                            onSuccess = { fetchLanguageModels(engine) },
                            onError = { fetchLanguageModels(engine) }
                        )
                    } catch (_: Exception) {
                        fetchLanguageModels(engine)
                    }
                }
            }
        }
        mainHandler.postDelayed({ fetchLanguageModels(engine) }, 800L)
    }

    fun isModelDownloaded(langCode: String): Boolean {
        if (langCode.equals("en", ignoreCase = true)) return true
        val norm = langCode.lowercase(Locale.ROOT)
        return state.value.languageModels.any { model ->
            val code = model.language?.code?.lowercase(Locale.ROOT) ?: return@any false
            (code == norm || TranslationLanguageHelpers.baseLang(code) == TranslationLanguageHelpers.baseLang(norm)) &&
                model.status == ModelState.DOWNLOADED
        }
    }

    fun refreshEngineCapabilities() {
        val engine = engineProvider() ?: return
        mainHandler.post {
            state.update { it.copy(isLoadingLanguages = it.fromLanguages.isEmpty(), errorMessage = null) }
            engine.isTranslationsEngineSupported(
                onSuccess = { supported ->
                    state.update { it.copy(isEngineSupported = supported) }
                    if (supported) {
                        fetchSupportedLanguages(engine)
                        fetchLanguageModels(engine)
                        fetchLanguageSettings(engine)
                        fetchNeverTranslateSites(engine)
                    } else {
                        state.update { it.copy(isLoadingLanguages = false) }
                    }
                },
                onError = { err ->
                    UHLog.w("translate", "isTranslationsEngineSupported error: ${err.message}")
                    state.update { it.copy(isLoadingLanguages = false) }
                    fetchSupportedLanguages(engine)
                }
            )
        }
    }

    fun refreshCurrentTabSiteSetting() {
        val session = storeProvider()?.state?.selectedTab?.engineState?.engineSession ?: return
        mainHandler.post {
            session.getNeverTranslateSiteSetting(
                onResult = { neverTranslate ->
                    state.update { it.copy(currentSiteNeverTranslate = neverTranslate) }
                },
                onException = { err ->
                    UHLog.w("translate", "getNeverTranslateSiteSetting error: ${err.message}")
                }
            )
        }
    }

    fun fetchPairDownloadSize(fromLang: String, toLang: String) {
        if (!state.value.useOfflineEngine) {
            state.update { it.copy(pairDownloadSizeBytes = null) }
            return
        }
        val engine = engineProvider() ?: return
        val effectiveFrom = if (fromLang.equals("auto", ignoreCase = true)) {
            state.value.detectedDocLang ?: return
        } else fromLang
        val resolvedFrom = resolveSupportedFromCode(effectiveFrom) ?: effectiveFrom
        val resolvedTo = resolveSupportedToCode(toLang) ?: toLang
        if (resolvedFrom.isBlank() || resolvedTo.isBlank() ||
            TranslationLanguageHelpers.baseLang(resolvedFrom)
                .equals(TranslationLanguageHelpers.baseLang(resolvedTo), ignoreCase = true)
        ) {
            state.update { it.copy(pairDownloadSizeBytes = null) }
            return
        }
        mainHandler.post {
            engine.getTranslationsPairDownloadSize(
                fromLanguage = resolvedFrom,
                toLanguage = resolvedTo,
                onSuccess = { sizeBytes ->
                    state.update { it.copy(pairDownloadSizeBytes = sizeBytes) }
                },
                onError = {
                    state.update { it.copy(pairDownloadSizeBytes = null) }
                }
            )
        }
    }

    fun setLanguageRule(languageCode: String, setting: LanguageSetting) {
        val engine = engineProvider() ?: return
        if (languageCode.isBlank() || languageCode == "auto") return
        mainHandler.post {
            engine.setLanguageSetting(
                languageCode = languageCode,
                languageSetting = setting,
                onSuccess = { fetchLanguageSettings(engine) },
                onError = { err ->
                    UHLog.w("translate", "setLanguageSetting($languageCode, $setting) failed: ${err.message}")
                    state.update { it.copy(errorMessage = "Could not update language preference.") }
                }
            )
        }
    }

    fun setNeverTranslateCurrentSite(neverTranslate: Boolean) {
        val session = storeProvider()?.state?.selectedTab?.engineState?.engineSession ?: return
        val engine = engineProvider()
        mainHandler.post {
            session.setNeverTranslateSiteSetting(
                setting = neverTranslate,
                onResult = {
                    state.update { it.copy(currentSiteNeverTranslate = neverTranslate) }
                    if (engine != null) fetchNeverTranslateSites(engine)
                },
                onException = { err ->
                    UHLog.w("translate", "setNeverTranslateSiteSetting failed: ${err.message}")
                }
            )
        }
    }

    fun removeNeverTranslateSite(origin: String) {
        val engine = engineProvider() ?: return
        mainHandler.post {
            engine.setNeverTranslateSpecifiedSite(
                origin = origin,
                setting = false,
                onSuccess = {
                    fetchNeverTranslateSites(engine)
                    refreshCurrentTabSiteSetting()
                },
                onError = { err ->
                    UHLog.w("translate", "setNeverTranslateSpecifiedSite failed: ${err.message}")
                }
            )
        }
    }

    fun manageLanguageModel(langCode: String, operation: ModelOperation) {
        val engine = engineProvider() ?: return
        val pendingState = if (operation == ModelOperation.DOWNLOAD) {
            ModelState.DOWNLOAD_IN_PROGRESS
        } else {
            ModelState.DELETION_IN_PROGRESS
        }
        state.update { current ->
            current.copy(
                errorMessage = null,
                languageModels = current.languageModels.map { model ->
                    if (model.language?.code == langCode) model.copy(status = pendingState) else model
                }
            )
        }
        mainHandler.post {
            engine.manageTranslationsLanguageModel(
                options = ModelManagementOptions(
                    languageToManage = langCode,
                    operation = operation,
                    operationLevel = OperationLevel.LANGUAGE,
                ),
                onSuccess = { fetchLanguageModels(engine) },
                onError = { err ->
                    UHLog.w("translate", "manageTranslationsLanguageModel($langCode, $operation) failed: ${err.message}")
                    state.update { it.copy(errorMessage = "Pack ${operation.operation} failed. Check connection.") }
                    fetchLanguageModels(engine)
                }
            )
        }
    }

    private fun fetchSupportedLanguages(engine: Engine) {
        engine.getSupportedTranslationLanguages(
            onSuccess = { support ->
                val fromList = support.fromLanguages.orEmpty()
                    .sortedBy { it.localizedDisplayName ?: it.code }
                    .ifEmpty { TranslationLanguageHelpers.ONLINE_LANGUAGES }
                val toList = support.toLanguages.orEmpty()
                    .sortedBy { it.localizedDisplayName ?: it.code }
                    .ifEmpty { TranslationLanguageHelpers.ONLINE_LANGUAGES }
                state.update {
                    it.copy(
                        isLoadingLanguages = false,
                        fromLanguages = fromList,
                        toLanguages = toList,
                    )
                }
            },
            onError = { err ->
                UHLog.w("translate", "getSupportedTranslationLanguages failed: ${err.message}")
                state.update {
                    it.copy(
                        isLoadingLanguages = false,
                        fromLanguages = it.fromLanguages.ifEmpty { TranslationLanguageHelpers.ONLINE_LANGUAGES },
                        toLanguages = it.toLanguages.ifEmpty { TranslationLanguageHelpers.ONLINE_LANGUAGES },
                    )
                }
            }
        )
    }

    private fun fetchLanguageModels(engine: Engine) {
        engine.getTranslationsModelDownloadStates(
            onSuccess = { models ->
                val sorted = models
                    .filter { it.language != null }
                    .sortedWith(
                        compareByDescending<LanguageModel> { it.status == ModelState.DOWNLOADED }
                            .thenBy { it.language?.localizedDisplayName ?: it.language?.code.orEmpty() }
                    )
                state.update { it.copy(languageModels = sorted) }
            },
            onError = { err ->
                UHLog.w("translate", "getTranslationsModelDownloadStates failed: ${err.message}")
            }
        )
    }

    private fun fetchLanguageSettings(engine: Engine) {
        engine.getLanguageSettings(
            onSuccess = { map ->
                state.update { it.copy(languageSettings = map) }
            },
            onError = { err ->
                UHLog.w("translate", "getLanguageSettings failed: ${err.message}")
            }
        )
    }

    private fun fetchNeverTranslateSites(engine: Engine) {
        engine.getNeverTranslateSiteList(
            onSuccess = { sites ->
                state.update { it.copy(neverTranslateSites = sites) }
            },
            onError = { err ->
                UHLog.w("translate", "getNeverTranslateSiteList failed: ${err.message}")
            }
        )
    }

    private fun resolveSupportedFromCode(raw: String): String? =
        TranslationLanguageHelpers.resolveSupportedCode(raw, state.value.fromLanguages)

    private fun resolveSupportedToCode(raw: String): String? =
        TranslationLanguageHelpers.resolveSupportedCode(raw, state.value.toLanguages)
}

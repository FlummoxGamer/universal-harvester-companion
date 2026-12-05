package app.harvester.companion.browser.translate

import android.os.Handler
import app.harvester.companion.UHLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import mozilla.components.browser.state.selector.selectedTab
import mozilla.components.browser.state.store.BrowserStore
import mozilla.components.concept.engine.Engine
import mozilla.components.concept.engine.translate.LanguageModel
import mozilla.components.concept.engine.translate.LanguageSetting
import mozilla.components.concept.engine.translate.ModelManagementOptions
import mozilla.components.concept.engine.translate.ModelOperation
import mozilla.components.concept.engine.translate.ModelState
import mozilla.components.concept.engine.translate.OperationLevel
import java.util.Locale

/**
 * Manages offline translation language packs, engine capability queries,
 * pair size estimation, and per-language/per-site rules.
 */
internal class OfflineModelPackManager(
    private val mainHandler: Handler,
    private val state: MutableStateFlow<TranslationUiState>,
    private val engineProvider: () -> Engine?,
    private val storeProvider: () -> BrowserStore?,
) {
    fun isModelDownloaded(langCode: String): Boolean {
        if (langCode.equals("en", ignoreCase = true)) return true
        val norm = langCode.lowercase(Locale.ROOT)
        return state.value.languageModels.any { model ->
            val code = model.language?.code?.lowercase(Locale.ROOT) ?: return@any false
            (code == norm || TranslationLanguageHelpers.baseLang(code) == TranslationLanguageHelpers.baseLang(norm)) &&
                model.status == ModelState.DOWNLOADED
        }
    }

    fun persistOfflinePacksForPair(fromCode: String, toCode: String) {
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
                            onError = { fetchLanguageModels(engine) },
                        )
                    } catch (_: Exception) {
                        fetchLanguageModels(engine)
                    }
                }
            }
        }
        mainHandler.postDelayed({ fetchLanguageModels(engine) }, 800L)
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
                },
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
                },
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
        } else {
            fromLang
        }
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
                onSuccess = { sizeBytes -> state.update { it.copy(pairDownloadSizeBytes = sizeBytes) } },
                onError = { state.update { it.copy(pairDownloadSizeBytes = null) } },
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
                },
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
                },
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
                },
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
                },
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
                },
            )
        }
    }

    fun resolveSupportedFromCode(raw: String): String? =
        TranslationLanguageHelpers.resolveSupportedCode(raw, state.value.fromLanguages)

    fun resolveSupportedToCode(raw: String): String? =
        TranslationLanguageHelpers.resolveSupportedCode(raw, state.value.toLanguages)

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
                    it.copy(isLoadingLanguages = false, fromLanguages = fromList, toLanguages = toList)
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
            },
        )
    }

    private fun fetchLanguageModels(engine: Engine) {
        engine.getTranslationsModelDownloadStates(
            onSuccess = { models ->
                val sorted = models
                    .filter { it.language != null }
                    .sortedWith(
                        compareByDescending<LanguageModel> { it.status == ModelState.DOWNLOADED }
                            .thenBy { it.language?.localizedDisplayName ?: it.language?.code.orEmpty() },
                    )
                state.update { it.copy(languageModels = sorted) }
            },
            onError = { err ->
                UHLog.w("translate", "getTranslationsModelDownloadStates failed: ${err.message}")
            },
        )
    }

    private fun fetchLanguageSettings(engine: Engine) {
        engine.getLanguageSettings(
            onSuccess = { map -> state.update { it.copy(languageSettings = map) } },
            onError = { err -> UHLog.w("translate", "getLanguageSettings failed: ${err.message}") },
        )
    }

    private fun fetchNeverTranslateSites(engine: Engine) {
        engine.getNeverTranslateSiteList(
            onSuccess = { sites -> state.update { it.copy(neverTranslateSites = sites) } },
            onError = { err -> UHLog.w("translate", "getNeverTranslateSiteList failed: ${err.message}") },
        )
    }
}

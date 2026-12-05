package app.harvester.companion.browser.translate

import android.content.Context
import android.os.Handler
import android.os.Looper
import app.harvester.companion.GeckoWebExtensionBridge
import app.harvester.companion.UHLog
import app.harvester.companion.browser.reader.ReaderModeManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import mozilla.components.browser.state.selector.selectedTab
import mozilla.components.browser.state.state.TranslationsState
import mozilla.components.browser.state.store.BrowserStore
import mozilla.components.concept.engine.Engine
import mozilla.components.concept.engine.translate.Language
import mozilla.components.concept.engine.translate.LanguageSetting
import mozilla.components.concept.engine.translate.ModelOperation
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Slim host facade for UH Translate delegating state transitions, online HTML-batched workers,
 * and on-device translation packs to focused modules.
 */
object UhTranslationManager {

    typealias State = TranslationUiState

    val ONLINE_LANGUAGES: List<Language> = TranslationLanguageHelpers.ONLINE_LANGUAGES

    private val initialized = AtomicBoolean(false)
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var engineRef: Engine? = null

    @Volatile
    private var storeRef: BrowserStore? = null

    @Volatile
    private var lastRequestedFrom: String = "auto"

    @Volatile
    private var lastRequestedTo: String = "en"

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private lateinit var timers: TranslationTimers
    private lateinit var reducer: TranslationStateReducer
    private lateinit var onlineCoordinator: OnlineTranslationCoordinator
    private lateinit var offlineCoordinator: OfflineTranslationCoordinator

    init {
        timers = TranslationTimers(
            mainHandler = mainHandler,
            state = _state,
            onWatchdogTimedOut = {
                offlineCoordinator.clearPending()
                onlineCoordinator.abortOnTimeout()
            }
        )
        reducer = TranslationStateReducer(
            state = _state,
            contextProvider = { appContext },
            timers = timers,
            onOfferDismissed = { tabId, host -> offlineCoordinator.markOfferDismissed(tabId, host) },
        )
        onlineCoordinator = OnlineTranslationCoordinator(
            mainHandler = mainHandler,
            state = _state,
            timers = timers,
            storeProvider = { storeRef },
            displayNameProvider = { languageDisplayName(it) },
            onClearOfflinePending = { offlineCoordinator.clearPending() },
        )
        offlineCoordinator = OfflineTranslationCoordinator(
            mainHandler = mainHandler,
            state = _state,
            timers = timers,
            engineProvider = { engineRef },
            storeProvider = { storeRef },
            displayNameProvider = { languageDisplayName(it) },
            onRequestAutoTranslate = { from, to -> translateActiveTab(from, to) },
            onDismissOffer = { dismissPill() },
            onUpdateLastRequested = { from, to ->
                lastRequestedFrom = from
                lastRequestedTo = to
            },
            getLastRequested = { lastRequestedFrom to lastRequestedTo },
        )
    }

    fun activeOfflineTargetLanguage(): String? {
        val tab = storeRef?.state?.selectedTab ?: return null
        if (!tab.translationsState.isTranslated) return null
        return tab.translationsState.translationEngineState?.requestedTranslationPair?.toLanguage
            ?.ifBlank { null }
            ?: lastRequestedTo.ifBlank { null }
    }

    fun init(context: Context, engine: Engine, store: BrowserStore) {
        if (!initialized.compareAndSet(false, true)) return
        appContext = context.applicationContext
        engineRef = engine
        storeRef = store
        reducer.applyLoadedPrefs(TranslationPrefsStore.load(context))
        mainHandler.post { refreshEngineCapabilities() }
    }

    fun setUseOfflineEngine(offline: Boolean) {
        reducer.setUseOfflineEngine(offline)
        if (offline) refreshEngineCapabilities()
    }

    fun setPreferredOnlineProvider(provider: OnlineTranslateProvider) =
        reducer.setPreferredOnlineProvider(provider)

    fun setAutoOfferEnabled(enabled: Boolean) = reducer.setAutoOfferEnabled(enabled)

    fun setSourceAutoDetect() = reducer.setSourceAutoDetect()

    fun setManualSourceLanguage(langCode: String) = reducer.setManualSourceLanguage(langCode)

    fun setPreferredTargetLanguage(langCode: String) = reducer.setPreferredTargetLanguage(langCode)

    fun swapLanguages() = reducer.swapLanguages()

    fun showTranslateBar() = reducer.showTranslateBar()

    fun hideTranslateBar() = reducer.hideTranslateBar()

    fun dismissPill() = reducer.dismissPill()

    fun acceptTranslateOffer() {
        val cur = _state.value
        val to = cur.offerToLang?.ifBlank { null } ?: cur.preferredTargetLang.ifBlank { "en" }
        val from = if (cur.isAutoDetect) "auto" else (cur.offerFromLang?.ifBlank { null } ?: "auto")
        _state.update { it.copy(barVisible = true) }
        translateActiveTab(from, to)
    }

    fun retryLastTranslation() = translateActiveTab(lastRequestedFrom, lastRequestedTo)

    fun syncFromGeckoTabState(tabId: String?, tabUrl: String?, tabState: TranslationsState?) {
        onlineCoordinator.clearIfNavigated(tabId, tabUrl)
        offlineCoordinator.syncFromGeckoTabState(tabId, tabUrl, tabState)
    }

    fun isModelDownloaded(langCode: String): Boolean = offlineCoordinator.isModelDownloaded(langCode)

    fun refreshEngineCapabilities() = offlineCoordinator.refreshEngineCapabilities()

    fun refreshCurrentTabSiteSetting() = offlineCoordinator.refreshCurrentTabSiteSetting()

    fun fetchPairDownloadSize(fromLang: String, toLang: String) =
        offlineCoordinator.fetchPairDownloadSize(fromLang, toLang)

    fun translateActiveTab(fromLang: String? = null, toLang: String? = null) {
        val cur = _state.value
        val tab = storeRef?.state?.selectedTab
        val session = tab?.engineState?.engineSession
        if (tab == null || session == null) {
            _state.update {
                it.copy(
                    errorMessage = "No active webpage to translate.",
                    pillPhase = TranslatePillPhase.ERROR,
                    pillMessage = "No active webpage",
                )
            }
            timers.schedulePillAutoHide(3500L)
            return
        }

        val resolvedTo = (toLang ?: cur.preferredTargetLang).trim().ifBlank { "en" }
        val resolvedFrom = (fromLang ?: cur.effectiveFromCode()).trim().ifBlank { "auto" }

        if (!resolvedFrom.equals("auto", ignoreCase = true) &&
            TranslationLanguageHelpers.baseLang(resolvedFrom)
                .equals(TranslationLanguageHelpers.baseLang(resolvedTo), ignoreCase = true)
        ) {
            _state.update { it.copy(errorMessage = "Source and target languages are the same.") }
            return
        }

        lastRequestedFrom = resolvedFrom
        lastRequestedTo = resolvedTo
        setPreferredTargetLanguage(resolvedTo)
        timers.cancelPillAutoHide()

        if (!cur.useOfflineEngine) {
            onlineCoordinator.trigger(tab.id, tab.content.url, resolvedFrom, resolvedTo)
        } else {
            offlineCoordinator.translate(tab.id, session, tab.translationsState, resolvedFrom, resolvedTo)
        }
    }

    fun cancelActiveTranslation() {
        if (!_state.value.useOfflineEngine) {
            onlineCoordinator.cancelActive()
            return
        }
        timers.cancelTranslateWatchdog()
        timers.cancelPillAutoHide()
        offlineCoordinator.clearPending()
        GeckoWebExtensionBridge.sendReaderTranslatingState(false)
        _state.update {
            it.copy(
                isBusy = false,
                barVisible = false,
                statusMessage = null,
                errorMessage = null,
                pillPhase = TranslatePillPhase.HIDDEN,
                pillMessage = "",
                pillProgress = 0f,
                pillCanRetry = false,
            )
        }
    }

    fun onOnlinePageTranslationAck(sessionId: Long = 0L) = onlineCoordinator.onAck(sessionId)

    fun onOnlinePageTranslationProgress(sessionId: Long = 0L, progress: Float) =
        onlineCoordinator.onProgress(sessionId, progress, lastRequestedTo)

    fun onOnlinePageTranslationDone(
        sessionId: Long = 0L,
        ok: Boolean,
        restored: Boolean,
        @Suppress("UNUSED_PARAMETER") translatedCount: Int,
        detectedLang: String?,
        toLang: String?,
        error: String?,
        inReader: Boolean = false
    ) = onlineCoordinator.onDone(sessionId, ok, restored, detectedLang, toLang, error, inReader, lastRequestedTo)

    fun restoreActiveTab() {
        val tab = storeRef?.state?.selectedTab
        val session = tab?.engineState?.engineSession

        timers.cancelTranslateWatchdog()
        timers.cancelPillAutoHide()
        onlineCoordinator.abortOnTimeout()
        offlineCoordinator.clearPending()

        val wasOnline = _state.value.onlineTranslatedTabId != null || !_state.value.useOfflineEngine
        if (wasOnline) {
            GeckoWebExtensionBridge.restoreOnlinePageTranslation()
        }

        _state.update {
            it.copy(
                isBusy = false,
                barVisible = false,
                onlineTranslatedTabId = null,
                onlineTranslatedUrl = null,
                onlineTranslatedToLang = null,
                lastTranslateMs = null,
                statusMessage = "Showing original page",
                errorMessage = null,
                pillPhase = TranslatePillPhase.HIDDEN,
                pillMessage = "",
                pillProgress = 0f,
                pillCanRestore = false,
                pillCanRetry = false,
            )
        }

        if (session != null && tab.translationsState.isTranslated) {
            mainHandler.post {
                try {
                    session.requestTranslationRestore()
                } catch (e: Exception) {
                    UHLog.w("translate", "requestTranslationRestore failed: ${e.message}")
                }
            }
        }
        ReaderModeManager.onPageTranslationChanged(null, alreadyAppliedInReader = wasOnline)
    }

    fun setLanguageRule(languageCode: String, setting: LanguageSetting) =
        offlineCoordinator.setLanguageRule(languageCode, setting)

    fun setNeverTranslateCurrentSite(neverTranslate: Boolean) =
        offlineCoordinator.setNeverTranslateCurrentSite(neverTranslate)

    fun removeNeverTranslateSite(origin: String) =
        offlineCoordinator.removeNeverTranslateSite(origin)

    fun downloadLanguageModel(langCode: String) =
        offlineCoordinator.manageLanguageModel(langCode, ModelOperation.DOWNLOAD)

    fun deleteLanguageModel(langCode: String) =
        offlineCoordinator.manageLanguageModel(langCode, ModelOperation.DELETE)

    fun languageDisplayName(langCode: String): String =
        TranslationLanguageHelpers.languageDisplayName(langCode, _state.value.fromLanguages, _state.value.toLanguages)

    fun formatBytes(bytes: Long?): String = TranslationLanguageHelpers.formatBytes(bytes)
}

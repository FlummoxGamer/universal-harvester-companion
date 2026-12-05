package app.harvester.companion.browser.translate

import android.os.Handler
import app.harvester.companion.GeckoWebExtensionBridge
import app.harvester.companion.UHLog
import app.harvester.companion.browser.reader.ReaderModeManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import mozilla.components.browser.state.selector.selectedTab
import mozilla.components.browser.state.store.BrowserStore

/**
 * Coordinates online full-page translations via the WebExtension worker bridge
 * with strict monotonic session IDs so cancelling or restarting never leaks stale updates.
 */
internal class OnlineTranslationCoordinator(
    private val mainHandler: Handler,
    private val state: MutableStateFlow<TranslationUiState>,
    private val timers: TranslationTimers,
    private val storeProvider: () -> BrowserStore?,
    private val displayNameProvider: (String) -> String,
    private val onClearOfflinePending: () -> Unit,
) {
    @Volatile
    private var pendingOnlineTabId: String? = null

    @Volatile
    private var pendingOnlineTabUrl: String? = null

    @Volatile
    private var translateStartedAtMs: Long = 0L

    @Volatile
    private var activeSessionId: Long = 0L

    fun clearPending() {
        pendingOnlineTabId = null
        pendingOnlineTabUrl = null
    }

    /** Hard-cancels sockets, coroutines, and content-script workers on watchdog timeout and returns any recorded diagnostic. */
    fun abortOnTimeout(): String? {
        val prevId = activeSessionId
        val diagnostic = OnlineTranslateCallRegistry.getLastDiagnostic(prevId)
        activeSessionId = 0L
        clearPending()
        OnlineTranslateCallRegistry.cancelAllActive()
        GeckoWebExtensionBridge.sendReaderTranslatingState(false)
        GeckoWebExtensionBridge.cancelOnlinePageTranslation(prevId)
        return diagnostic
    }

    fun cancelActive() {
        val prevId = activeSessionId
        activeSessionId = 0L
        clearPending()
        timers.cancelTranslateWatchdog()
        timers.cancelPillAutoHide()
        OnlineTranslateCallRegistry.cancelAllActive()
        GeckoWebExtensionBridge.sendReaderTranslatingState(false)
        GeckoWebExtensionBridge.cancelOnlinePageTranslation(prevId)

        state.update { cur ->
            cur.copy(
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

    fun clearIfNavigated(tabId: String?, tabUrl: String?) {
        val cur = state.value
        val cleanCurUrl = cur.onlineTranslatedUrl?.substringBefore('#')
        val cleanNewUrl = tabUrl?.substringBefore('#')
        if (cur.onlineTranslatedTabId != null &&
            (tabId != cur.onlineTranslatedTabId || cleanNewUrl != cleanCurUrl)
        ) {
            state.update {
                it.copy(
                    onlineTranslatedTabId = null,
                    onlineTranslatedUrl = null,
                    onlineTranslatedToLang = null,
                    barVisible = false
                )
            }
        }
    }

    fun trigger(tabId: String, tabUrl: String, fromLang: String, toLang: String) {
        val tab = storeProvider()?.state?.selectedTab
        if (tab != null && tab.translationsState.isTranslated) {
            mainHandler.post {
                runCatching { tab.engineState.engineSession?.requestTranslationRestore() }
            }
        }

        onClearOfflinePending()
        val sessionId = OnlineTranslateCallRegistry.beginSession()
        activeSessionId = sessionId
        pendingOnlineTabId = tabId
        pendingOnlineTabUrl = tabUrl
        translateStartedAtMs = System.currentTimeMillis()
        val toLabel = displayNameProvider(toLang)

        state.update {
            it.copy(
                isBusy = true,
                barVisible = true,
                statusMessage = "Translating to $toLabel…",
                errorMessage = null,
                pillPhase = TranslatePillPhase.TRANSLATING,
                pillMessage = "Translating to $toLabel…",
                pillProgress = 0.05f,
                pillTargetLang = TranslationLanguageHelpers.languageShortLabel(toLang),
                pillCanRestore = false,
                pillCanRetry = false,
                offerTabId = null,
                offerFromLang = null,
                offerToLang = null,
                offerHost = null,
            )
        }
        // Delivery watchdog (14s) extended to 28s once content script ACKs receipt
        UHLog.i("translate_online", "[sid=$sessionId] TRIGGER from=$fromLang to=$toLang provider=${state.value.preferredOnlineProvider.id} url=$tabUrl")
        timers.scheduleTranslateWatchdog(14_000L)
        GeckoWebExtensionBridge.sendReaderTranslatingState(true)

        val dispatched = GeckoWebExtensionBridge.triggerOnlinePageTranslation(
            sessionId = sessionId,
            fromLang = fromLang,
            toLang = toLang,
            provider = state.value.preferredOnlineProvider.id
        )
        if (!dispatched) {
            UHLog.w("translate_online", "[sid=$sessionId] DISPATCH_PORT_NULL bridge port unavailable")
            activeSessionId = 0L
            clearPending()
            timers.cancelTranslateWatchdog()
            OnlineTranslateCallRegistry.cancelSession(sessionId)
            GeckoWebExtensionBridge.sendReaderTranslatingState(false)
            state.update {
                it.copy(
                    isBusy = false,
                    errorMessage = "Translator not ready yet — try again.",
                    pillPhase = TranslatePillPhase.ERROR,
                    pillMessage = "Translator not ready",
                    pillCanRetry = true,
                )
            }
            timers.schedulePillAutoHide(4500L)
        }
    }

    fun onAck(sessionId: Long = 0L) {
        if (sessionId > 0L && sessionId != activeSessionId) return
        val cur = state.value
        if (!cur.isBusy && cur.pillPhase != TranslatePillPhase.TRANSLATING) return
        UHLog.i("translate_online", "[sid=$sessionId] NATIVE_ACK_RECEIVED")
        timers.scheduleTranslateWatchdog(28_000L)
        state.update {
            it.copy(
                pillPhase = TranslatePillPhase.TRANSLATING,
                pillProgress = it.pillProgress.coerceAtLeast(0.08f),
            )
        }
    }

    fun onProgress(sessionId: Long = 0L, progress: Float, lastRequestedTo: String) {
        if (sessionId > 0L && sessionId != activeSessionId) return
        val cur = state.value
        if (!cur.isBusy && cur.pillPhase != TranslatePillPhase.TRANSLATING) return
        val clamped = progress.coerceIn(0.05f, 0.99f)
        timers.scheduleTranslateWatchdog(28_000L)
        val toLabel = displayNameProvider(lastRequestedTo)
        state.update {
            it.copy(
                pillPhase = TranslatePillPhase.TRANSLATING,
                pillMessage = "Translating to $toLabel…",
                pillProgress = clamped,
            )
        }
    }

    fun onDone(
        sessionId: Long = 0L,
        ok: Boolean,
        restored: Boolean,
        detectedLang: String?,
        toLang: String?,
        error: String?,
        inReader: Boolean,
        lastRequestedTo: String,
    ) {
        if (!restored && sessionId > 0L && sessionId != activeSessionId) {
            return
        }
        timers.cancelTranslateWatchdog()
        GeckoWebExtensionBridge.sendReaderTranslatingState(false)
        val selected = storeProvider()?.state?.selectedTab
        val tabId = pendingOnlineTabId ?: selected?.id
        val tabUrl = pendingOnlineTabUrl ?: selected?.content?.url
        pendingOnlineTabId = null
        pendingOnlineTabUrl = null
        activeSessionId = 0L

        if (restored) {
            UHLog.i("translate_online", "[sid=$sessionId] RESTORED")
            state.update {
                it.copy(
                    isBusy = false,
                    barVisible = false,
                    onlineTranslatedTabId = null,
                    onlineTranslatedUrl = null,
                    onlineTranslatedToLang = null,
                    statusMessage = "Showing original page",
                    errorMessage = null,
                    pillPhase = TranslatePillPhase.HIDDEN,
                    pillMessage = "",
                    pillProgress = 0f,
                )
            }
            ReaderModeManager.onPageTranslationChanged(null, alreadyAppliedInReader = inReader)
            return
        }

        if (!ok) {
            val msg = error?.ifBlank { null } ?: "Online translation failed — try Offline Mode"
            UHLog.w("translate_online", "[sid=$sessionId] DONE_ERROR: $msg")
            state.update {
                it.copy(
                    isBusy = false,
                    statusMessage = null,
                    errorMessage = msg,
                    pillPhase = TranslatePillPhase.ERROR,
                    pillMessage = msg,
                    pillCanRetry = true,
                )
            }
            timers.schedulePillAutoHide(5500L)
            return
        }

        val elapsed = (System.currentTimeMillis() - translateStartedAtMs).coerceAtLeast(80L)
        val finalTo = toLang?.ifBlank { null } ?: lastRequestedTo
        val normalizedDetected = detectedLang?.trim()?.ifBlank { null }
        UHLog.i("translate_online", "[sid=$sessionId] DONE_OK detected=$normalizedDetected to=$finalTo elapsed=${elapsed}ms")
        val msg = "Translated to ${TranslationLanguageHelpers.languageShortLabel(finalTo)} · ${
            TranslationLanguageHelpers.formatDurationShort(elapsed)
        }"

        state.update {
            it.copy(
                isBusy = false,
                barVisible = true,
                onlineTranslatedTabId = tabId,
                onlineTranslatedUrl = tabUrl,
                onlineTranslatedToLang = finalTo,
                detectedDocLang = normalizedDetected ?: it.detectedDocLang,
                statusMessage = msg,
                errorMessage = null,
                lastTranslateMs = elapsed,
                pillPhase = TranslatePillPhase.COMPLETED,
                pillMessage = msg,
                pillProgress = 1f,
                pillTargetLang = TranslationLanguageHelpers.languageShortLabel(finalTo),
                pillCanRestore = true,
                pillCanRetry = false,
            )
        }
        timers.schedulePillAutoHide(1600L)
        ReaderModeManager.onPageTranslationChanged(finalTo, alreadyAppliedInReader = inReader)
    }
}

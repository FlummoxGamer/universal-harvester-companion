package app.harvester.companion.browser.translate

import android.os.Handler
import app.harvester.companion.GeckoWebExtensionBridge
import app.harvester.companion.UHLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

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

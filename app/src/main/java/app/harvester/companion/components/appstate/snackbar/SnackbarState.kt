package app.harvester.companion.components.appstate.snackbar

import app.harvester.companion.components.appstate.AppAction
import app.harvester.companion.components.appstate.AppState
import com.google.android.material.snackbar.BaseTransientBottomBar.LENGTH_SHORT
import mozilla.components.browser.state.state.content.DownloadState

// --- Section: SnackbarState ---

sealed class SnackbarState {
    data class None(val previous: SnackbarState? = null) : SnackbarState()

    data class ShowSnackbar(
        val title: String,
        val duration: Int = LENGTH_SHORT,
    ) : SnackbarState()

    data class Dismiss(val previous: SnackbarState? = null) : SnackbarState()

    data class DownloadCompleted(val downloadState: DownloadState) : SnackbarState()
    data class DownloadFailed(val fileName: String?) : SnackbarState()
    data class DownloadInProgress(val downloadId: String) : SnackbarState()
    data class CannotOpenFileError(val downloadState: DownloadState) : SnackbarState()
}

// --- Section: SnackbarStateReducer ---

object SnackbarStateReducer {
    fun reduce(state: AppState, action: AppAction.SnackbarAction): AppState =
        when (action) {
            is AppAction.SnackbarAction.SnackbarDismissed ->
                state.copy(snackbarState = SnackbarState.Dismiss(state.snackbarState))
            is AppAction.SnackbarAction.ShowSnackbar ->
                state.copy(snackbarState = SnackbarState.ShowSnackbar(action.title, action.duration))
            is AppAction.SnackbarAction.SnackbarShown,
            is AppAction.SnackbarAction.Reset ->
                state.copy(snackbarState = SnackbarState.None(state.snackbarState))
        }
}

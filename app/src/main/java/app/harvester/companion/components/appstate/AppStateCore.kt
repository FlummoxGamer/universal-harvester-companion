package app.harvester.companion.components.appstate

import android.content.res.Configuration
import app.harvester.companion.components.appstate.search.SearchState
import app.harvester.companion.components.appstate.search.SearchStateReducer
import app.harvester.companion.components.appstate.snackbar.SnackbarState
import app.harvester.companion.components.appstate.snackbar.SnackbarStateReducer
import com.google.android.material.snackbar.BaseTransientBottomBar.LENGTH_SHORT
import mozilla.components.browser.state.search.SearchEngine
import mozilla.components.lib.state.Action
import mozilla.components.lib.state.State

// --- Section: AppAction ---

sealed class AppAction : Action {
    data class UpdateFirstFrameDrawn(val drawn: Boolean) : AppAction()
    data class BrowsingModeManagerModeChanged(val mode: BrowsingMode) : AppAction()
    data class OrientationChange(val orientation: OrientationMode) : AppAction()
    data class UpdateTabsTrayVisibility(val visible: Boolean) : AppAction()
    data class UpdateStandardSnackbarErrorAction(val standardSnackbarError: StandardSnackbarError?) : AppAction()

    sealed class AppLifecycleAction : AppAction() {
        object StartAction : AppLifecycleAction()
        object ResumeAction : AppLifecycleAction()
        object PauseAction : AppLifecycleAction()
    }

    sealed class SnackbarAction : AppAction() {
        data object SnackbarDismissed : SnackbarAction()
        data object SnackbarShown : SnackbarAction()
        data object Reset : SnackbarAction()
        data class ShowSnackbar(val title: String, val duration: Int = LENGTH_SHORT) : SnackbarAction()
    }

    sealed class SearchAction : AppAction() {
        data class SearchStarted(
            val tabId: String? = null,
            val source: MetricsUtils.Source = MetricsUtils.Source.NONE,
        ) : SearchAction()
        data object SearchEnded : SearchAction()
        data class SearchEngineSelected(
            val searchEngine: SearchEngine,
            val isUserSelected: Boolean,
        ) : SearchAction()
    }

    sealed class MenuNotification : AppAction() {
        data class AddMenuNotification(val notification: SupportedMenuNotifications) : MenuNotification()
        data class RemoveMenuNotification(val notification: SupportedMenuNotifications) : MenuNotification()
    }
}

// --- Section: AppState ---

data class AppState(
    val isForeground: Boolean = true,
    val firstFrameDrawn: Boolean = false,
    val mode: BrowsingMode = BrowsingMode.Normal,
    val orientation: OrientationMode = OrientationMode.Undefined,
    val standardSnackbarError: StandardSnackbarError? = null,
    val snackbarState: SnackbarState = SnackbarState.None(),
    val supportedMenuNotifications: Set<SupportedMenuNotifications> = emptySet(),
    val searchState: SearchState = SearchState.EMPTY,
    val isTabsTrayVisible: Boolean = false,
) : State

// --- Section: AppStoreReducer ---

internal object AppStoreReducer {
    fun reduce(state: AppState, action: AppAction): AppState =
        when (action) {
            is AppAction.UpdateFirstFrameDrawn -> state.copy(firstFrameDrawn = action.drawn)
            is AppAction.BrowsingModeManagerModeChanged -> state.copy(mode = action.mode)
            is AppAction.OrientationChange -> state.copy(orientation = action.orientation)
            is AppAction.UpdateTabsTrayVisibility -> state.copy(isTabsTrayVisible = action.visible)
            is AppAction.UpdateStandardSnackbarErrorAction -> state.copy(standardSnackbarError = action.standardSnackbarError)
            
            is AppAction.AppLifecycleAction.StartAction -> state
            is AppAction.AppLifecycleAction.ResumeAction -> state.copy(isForeground = true)
            is AppAction.AppLifecycleAction.PauseAction -> state.copy(isForeground = false)

            is AppAction.SnackbarAction -> SnackbarStateReducer.reduce(state, action)
            is AppAction.SearchAction -> SearchStateReducer.reduce(state, action)
            
            is AppAction.MenuNotification.AddMenuNotification -> 
                state.copy(supportedMenuNotifications = state.supportedMenuNotifications + action.notification)
            is AppAction.MenuNotification.RemoveMenuNotification -> 
                state.copy(supportedMenuNotifications = state.supportedMenuNotifications - action.notification)
        }
}

// --- Section: BrowsingMode ---

enum class BrowsingMode {
    Normal,
    Private;

    val isPrivate get() = this == Private

    companion object {
        fun fromBoolean(isPrivate: Boolean) = if (isPrivate) Private else Normal
    }
}

// --- Section: MetricsUtils ---

object MetricsUtils {
    enum class Source {
        ACTION,
        SHORTCUT,
        SUGGESTION,
        TOPSITE,
        WIDGET,
        CONTEXT,
        DIGITAL_ASSISTANT,
        NONE,
    }
}

// --- Section: OrientationMode ---

enum class OrientationMode {
    Undefined,
    Portrait,
    Landscape;

    companion object {
        fun fromInteger(orientation: Int): OrientationMode {
            return when (orientation) {
                Configuration.ORIENTATION_UNDEFINED -> Undefined
                Configuration.ORIENTATION_PORTRAIT -> Portrait
                Configuration.ORIENTATION_LANDSCAPE -> Landscape
                else -> Undefined
            }
        }
    }
}

// --- Section: StandardSnakbarError ---

data class StandardSnackbarError(val message: String)

// --- Section: SupportedMenuNotifications ---

sealed class SupportedMenuNotifications {
    object Downloads : SupportedMenuNotifications()
    object OpenInApp : SupportedMenuNotifications()
    object NotDefaultBrowser : SupportedMenuNotifications()
    data object Summarize : SupportedMenuNotifications()
    data object ExtensionUpdate : SupportedMenuNotifications()
}

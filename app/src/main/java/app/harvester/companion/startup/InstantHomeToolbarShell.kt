package app.harvester.companion.startup

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import app.harvester.companion.browser.BrowserViewModel
import app.harvester.companion.browser.toolbar.UHAddressBar

/**
 * Lightweight zero-store toolbar shell shown on Frame 1 before GeckoRuntime and
 * BrowserStore finish warming up, matching UhGlobalToolbar's exact layout to avoid jumps.
 */
@Composable
fun InstantHomeToolbarShell(
    viewModel: BrowserViewModel,
    onRequestWarmAndEdit: () -> Unit,
    onRequestWarmOnly: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isEditing by viewModel.isEditing.collectAsState()
    val isBarBottom by viewModel.isBarBottom.collectAsState()
    val searchEngine by viewModel.searchEngine.collectAsState()
    val barModifier = if (isBarBottom) Modifier.navigationBarsPadding() else Modifier.statusBarsPadding()

    androidx.activity.compose.BackHandler(enabled = isEditing) {
        viewModel.exitEditMode()
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = if (isBarBottom) Alignment.BottomCenter else Alignment.TopCenter,
    ) {
        UHAddressBar(
            url = "",
            isEditing = false,
            tabCount = 0,
            iconState = 0,
            isWallpaperActive = true,
            editText = "",
            isBarBottom = isBarBottom,
            onEditTextChanged = {},
            onSubmit = {},
            onEditStart = onRequestWarmAndEdit,
            onClear = {},
            onSearchEngineClick = onRequestWarmAndEdit,
            onLockClick = onRequestWarmOnly,
            onScriptMenuClick = onRequestWarmOnly,
            onMenuClick = onRequestWarmOnly,
            onTabCountClick = onRequestWarmOnly,
            searchEngine = searchEngine,
            modifier = barModifier,
        )
    }
}

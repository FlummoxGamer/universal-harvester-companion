package app.harvester.companion.search.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import app.harvester.companion.theme.uhIconPainter
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.harvester.companion.search.UhSearchViewModel
import app.harvester.companion.search.model.SearchHeaderClearKind
import app.harvester.companion.search.model.UhSearchListItem as SearchItemModel
import app.harvester.companion.theme.UHTheme
import kotlinx.coroutines.launch
import app.harvester.companion.theme.UhIconId

@Composable
fun UhSearchScreen(
    viewModel: UhSearchViewModel,
    isBarBottom: Boolean,
    addressBarContent: @Composable () -> Unit,
    onDismiss: () -> Unit,
    onSubmit: (String) -> Unit,
    onFillUrl: (String) -> Unit,
    onOpenInNewTab: (target: String, isPrivate: Boolean) -> Unit = { target, _ -> onSubmit(target) },
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val visibleItems = remember(state.items, state.hiddenKeys) { state.visibleItems }
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    var activeMenuKey by remember { mutableStateOf<String?>(null) }
    var pendingClearKind by remember { mutableStateOf<SearchHeaderClearKind?>(null) }

    val requestDeleteWithUndo: (SearchItemModel) -> Unit = { targetItem ->
        viewModel.optimisticallyHide(targetItem)
        scope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            val result = snackbarHostState.showSnackbar(
                message = "Removed from history",
                actionLabel = "Undo",
                duration = SnackbarDuration.Short,
            )
            if (result == SnackbarResult.ActionPerformed) {
                viewModel.restoreHidden(targetItem)
            } else {
                viewModel.commitDelete(targetItem)
            }
        }
    }

    val handleClearHeader: (SearchHeaderClearKind) -> Unit = { kind ->
        if (kind == SearchHeaderClearKind.PRIVATE_SESSION) {
            viewModel.clearSection(kind)
            scope.launch {
                snackbarHostState.currentSnackbarData?.dismiss()
                snackbarHostState.showSnackbar(
                    message = "Private session searches cleared",
                    duration = SnackbarDuration.Short,
                )
            }
        } else {
            pendingClearKind = kind
        }
    }

    // Guarantee single-back dismissal of search overlay regardless of background tab history
    BackHandler(enabled = true) {
        onDismiss()
    }

    UHTheme {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                .navigationBarsPadding()
                .imePadding()
        ) {
            if (!isBarBottom) {
                addressBarContent()

                state.currentTab?.let { currentTab ->
                    UhSearchListItem(
                        item = currentTab,
                        onSubmit = onSubmit,
                        onEditUrl = onFillUrl,
                    )
                }

                SearchResultsArea(
                    items = visibleItems,
                    clipboardUrl = state.clipboardUrl,
                    snackbarHostState = snackbarHostState,
                    activeMenuKey = activeMenuKey,
                    modifier = Modifier.weight(1f),
                    onSubmit = onSubmit,
                    onFillUrl = onFillUrl,
                    onOpenInNewTab = onOpenInNewTab,
                    onDeleteItem = requestDeleteWithUndo,
                    onLongPressItem = { activeMenuKey = it.stableKey() },
                    onDismissMenu = { activeMenuKey = null },
                    onClearHeader = handleClearHeader,
                )
            } else {
                SearchResultsArea(
                    items = visibleItems,
                    clipboardUrl = state.clipboardUrl,
                    snackbarHostState = snackbarHostState,
                    activeMenuKey = activeMenuKey,
                    modifier = Modifier.weight(1f),
                    onSubmit = onSubmit,
                    onFillUrl = onFillUrl,
                    onOpenInNewTab = onOpenInNewTab,
                    onDeleteItem = requestDeleteWithUndo,
                    onLongPressItem = { activeMenuKey = it.stableKey() },
                    onDismissMenu = { activeMenuKey = null },
                    onClearHeader = handleClearHeader,
                )

                state.currentTab?.let { currentTab ->
                    UhSearchListItem(
                        item = currentTab,
                        onSubmit = onSubmit,
                        onEditUrl = onFillUrl,
                    )
                }

                addressBarContent()
            }
        }

        pendingClearKind?.let { kind ->
            ClearHistorySectionDialog(
                clearKind = kind,
                onDismiss = { pendingClearKind = null },
                onConfirm = {
                    val chosen = kind
                    pendingClearKind = null
                    viewModel.clearSection(chosen)
                },
            )
        }
    }
}

@Composable
private fun SearchResultsArea(
    items: List<SearchItemModel>,
    clipboardUrl: String?,
    snackbarHostState: SnackbarHostState,
    activeMenuKey: String?,
    modifier: Modifier = Modifier,
    onSubmit: (String) -> Unit,
    onFillUrl: (String) -> Unit,
    onOpenInNewTab: (target: String, isPrivate: Boolean) -> Unit,
    onDeleteItem: (SearchItemModel) -> Unit,
    onLongPressItem: (SearchItemModel) -> Unit,
    onDismissMenu: () -> Unit,
    onClearHeader: (SearchHeaderClearKind) -> Unit,
) {
    Box(modifier = modifier.fillMaxWidth()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = if (clipboardUrl != null) 66.dp else 10.dp),
        ) {
            items(
                items = items,
                key = { item -> item.stableKey() },
            ) { item ->
                val itemKey = item.stableKey()
                if (item.isDeletableHistory) {
                    SwipeToDeleteSearchRow(
                        onDelete = { onDeleteItem(item) },
                    ) {
                        UhSearchListItem(
                            item = item,
                            onSubmit = onSubmit,
                            onEditUrl = onFillUrl,
                            onLongPressHistory = onLongPressItem,
                            isMenuExpanded = activeMenuKey == itemKey,
                            onDismissMenu = onDismissMenu,
                            onOpenNewTab = onOpenInNewTab,
                            onDeleteHistoryItem = onDeleteItem,
                            onClearHeader = onClearHeader,
                        )
                    }
                } else {
                    UhSearchListItem(
                        item = item,
                        onSubmit = onSubmit,
                        onEditUrl = onFillUrl,
                        onLongPressHistory = null,
                        onClearHeader = onClearHeader,
                    )
                }
            }
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = 12.dp, vertical = 6.dp),
        )

        // Floating rounded-square paste button (zero solid background bar; keeps exact adaptive slot)
        clipboardUrl?.let { url ->
            val tileShape = RoundedCornerShape(12.dp)
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.94f),
                shape = tileShape,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)),
                shadowElevation = 3.dp,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(horizontal = 16.dp, vertical = 10.dp)
                    .clip(tileShape)
                    .clickable { onFillUrl(url) },
            ) {
                Box(
                    modifier = Modifier.size(44.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = uhIconPainter(id = UhIconId.UH_IC_LINK_24),
                        contentDescription = "Paste URL",
                        modifier = Modifier.size(20.dp),
                        tint = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }
    }
}

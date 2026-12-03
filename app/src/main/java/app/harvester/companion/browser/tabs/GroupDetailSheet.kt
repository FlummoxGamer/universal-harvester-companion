package app.harvester.companion.browser.tabs

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.launch
import mozilla.components.browser.state.state.TabSessionState
import kotlin.math.roundToInt

/**
 * Slim dialog host for inspecting and reorganizing a tab group.
 * Drag state lives in [GroupDetailDragController] and UI sections in [GroupDetailContentViews].
 */
@Composable
internal fun GroupDetailSheet(
    group: TabGroup,
    members: List<TabSessionState>,
    selectedTabId: String?,
    pinnedIdSet: Set<String>,
    mutedIdSet: Set<String>,
    initialIsListView: Boolean,
    palette: TabsTrayPalette,
    actions: TabsTrayActions,
    onEditGroup: () -> Unit,
    onMoveTabToGroup: (TabSessionState) -> Unit,
    onRequestMergeCreateGroup: (List<String>, Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val screenHeightDp = LocalConfiguration.current.screenHeightDp.dp
    val maxSheetHeight = (screenHeightDp * 0.82f).coerceAtLeast(360.dp)

    val groupColor = Color(group.colorArgb)
    val sheetPalette = rememberTabsTrayPalette(isDark = palette.isDark, isPrivateSection = group.isPrivate)
    val sheetContainerColor = if (group.isPrivate) Color(0xFF120D22) else MaterialTheme.colorScheme.background
    val chipBg = if (group.isPrivate) Color(0xFF1C1633) else MaterialTheme.colorScheme.surface

    val dismissThresholdPx = with(density) { 120.dp.toPx() }
    val sheetOffsetY = remember { Animatable(0f) }

    var isGroupListView by remember(group.id) { mutableStateOf(initialIsListView) }
    var contextMenuTabId by remember { mutableStateOf<String?>(null) }

    val gridState = rememberLazyGridState()
    val listState = rememberLazyListState()

    val dragController = rememberGroupDetailDragController(
        group = group,
        members = members,
        actions = actions,
        onMoveTabToGroup = onMoveTabToGroup,
        onRequestMergeCreateGroup = onRequestMergeCreateGroup,
        onOpenContextMenu = { contextMenuTabId = it },
        onDismissSheet = onDismiss,
    )

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.48f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss
                ),
            contentAlignment = Alignment.BottomCenter
        ) {
            Surface(
                shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                color = sheetContainerColor,
                shadowElevation = 18.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = maxSheetHeight)
                    .offset { IntOffset(0, sheetOffsetY.value.roundToInt().coerceAtLeast(0)) }
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {}
                    )
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(bottom = 14.dp)
                ) {
                    GroupDetailHeader(
                        group = group,
                        memberCount = members.size,
                        groupColor = groupColor,
                        chipBg = chipBg,
                        sheetPalette = sheetPalette,
                        isGroupListView = isGroupListView,
                        dragController = dragController,
                        onToggleListView = { isGroupListView = !isGroupListView },
                        onNewTabInGroup = {
                            onDismiss()
                            actions.onNewTabInGroup(group.id, group.isPrivate)
                        },
                        onEditGroup = onEditGroup,
                        onUngroup = {
                            actions.onUngroup(group.id)
                            onDismiss()
                        },
                        onCloseAll = {
                            actions.onCloseGroupTabs(group)
                            onDismiss()
                        },
                        onDismiss = onDismiss,
                        onVerticalDrag = { dragAmount ->
                            val next = (sheetOffsetY.value + dragAmount).coerceAtLeast(0f)
                            scope.launch { sheetOffsetY.snapTo(next) }
                        },
                        onVerticalDragEnd = {
                            if (sheetOffsetY.value > dismissThresholdPx) {
                                onDismiss()
                            } else {
                                scope.launch {
                                    sheetOffsetY.animateTo(0f, spring(stiffness = Spring.StiffnessMediumLow))
                                }
                            }
                        },
                        onVerticalDragCancel = {
                            scope.launch {
                                sheetOffsetY.animateTo(0f, spring(stiffness = Spring.StiffnessMediumLow))
                            }
                        },
                    )

                    if (isGroupListView) {
                        GroupDetailListBody(
                            group = group,
                            members = members,
                            listState = listState,
                            selectedTabId = selectedTabId,
                            pinnedIdSet = pinnedIdSet,
                            mutedIdSet = mutedIdSet,
                            sheetPalette = sheetPalette,
                            actions = actions,
                            dragController = dragController,
                            contextMenuTabId = contextMenuTabId,
                            onDismissContextMenu = { contextMenuTabId = null },
                            onMoveTabToGroup = onMoveTabToGroup,
                            onDismiss = onDismiss,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                    } else {
                        GroupDetailGridBody(
                            group = group,
                            members = members,
                            gridState = gridState,
                            selectedTabId = selectedTabId,
                            pinnedIdSet = pinnedIdSet,
                            mutedIdSet = mutedIdSet,
                            sheetPalette = sheetPalette,
                            actions = actions,
                            dragController = dragController,
                            contextMenuTabId = contextMenuTabId,
                            onDismissContextMenu = { contextMenuTabId = null },
                            onMoveTabToGroup = onMoveTabToGroup,
                            onDismiss = onDismiss,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                    }

                    GroupDetailBottomDragDock(
                        dragController = dragController,
                        sheetPalette = sheetPalette,
                        chipBg = chipBg,
                    )
                }
            }
        }
    }
}

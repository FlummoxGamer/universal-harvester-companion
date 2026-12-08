package app.harvester.companion.browser.tabs

import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.first

internal enum class JumpDirection {
    UP,
    DOWN,
}

@Immutable
internal data class ActiveTabViewportStatus(
    val canJump: Boolean,
    val direction: JumpDirection,
)

/**
 * In-memory session scroll store remembering per-section scroll offsets during an app session
 * while guaranteeing newly opened trays auto-center on the active tab cleanly.
 */
internal object TabTrayScrollMemory {
    private data class SavedPosition(
        val firstVisibleIndex: Int,
        val firstVisibleOffset: Int,
    )

    private val positionsBySection = HashMap<String, SavedPosition>(4)

    private fun sectionKey(isPrivate: Boolean, isListView: Boolean): String =
        "${if (isPrivate) "private" else "normal"}_${if (isListView) "list" else "grid"}"

    fun save(isPrivate: Boolean, isListView: Boolean, index: Int, offset: Int) {
        if (index < 0 || offset < 0) return
        positionsBySection[sectionKey(isPrivate, isListView)] = SavedPosition(index, offset)
    }

    fun get(isPrivate: Boolean, isListView: Boolean): Pair<Int, Int>? =
        positionsBySection[sectionKey(isPrivate, isListView)]?.let { it.firstVisibleIndex to it.firstVisibleOffset }

    fun clearAll() {
        positionsBySection.clear()
    }
}

internal suspend fun centerListToTarget(
    listState: LazyListState,
    pinnedRowState: LazyListState,
    target: ActiveTabTarget,
    bottomClearancePx: Float,
    animate: Boolean,
) {
    val layout = listState.layoutInfo
    if (target.flatIndex !in 0 until layout.totalItemsCount) return

    if (target.kind == ActiveTabLocationKind.PINNED && target.pinnedRowIndex >= 0) {
        scrollPinnedRowToTarget(pinnedRowState, target.pinnedRowIndex, animate)
    }

    if (animate) {
        listState.animateScrollToItem(target.flatIndex, 0)
    } else {
        listState.scrollToItem(target.flatIndex, 0)
    }

    withFrameNanos {}

    val measuredLayout = listState.layoutInfo
    val itemInfo = measuredLayout.visibleItemsInfo.firstOrNull { it.key == target.itemKey } ?: return
    val viewportH = (measuredLayout.viewportEndOffset - measuredLayout.viewportStartOffset).toFloat()
    if (viewportH <= 0f) return

    val usableViewportH = (viewportH - bottomClearancePx).coerceAtLeast(itemInfo.size.toFloat())
    val desiredTop = ((usableViewportH - itemInfo.size) / 2f).coerceAtLeast(0f)
    val delta = itemInfo.offset.toFloat() - desiredTop
    if (kotlin.math.abs(delta) > 4f) {
        if (animate) {
            listState.animateScrollBy(delta)
        } else {
            listState.scrollBy(delta)
        }
    }
}

internal suspend fun centerGridToTarget(
    gridState: LazyGridState,
    pinnedRowState: LazyListState,
    target: ActiveTabTarget,
    bottomClearancePx: Float,
    animate: Boolean,
) {
    val layout = gridState.layoutInfo
    if (target.flatIndex !in 0 until layout.totalItemsCount) return

    if (target.kind == ActiveTabLocationKind.PINNED && target.pinnedRowIndex >= 0) {
        scrollPinnedRowToTarget(pinnedRowState, target.pinnedRowIndex, animate)
    }

    if (animate) {
        gridState.animateScrollToItem(target.flatIndex, 0)
    } else {
        gridState.scrollToItem(target.flatIndex, 0)
    }

    withFrameNanos {}

    val measuredLayout = gridState.layoutInfo
    val itemInfo = measuredLayout.visibleItemsInfo.firstOrNull { it.key == target.itemKey } ?: return
    val viewportH = (measuredLayout.viewportEndOffset - measuredLayout.viewportStartOffset).toFloat()
    if (viewportH <= 0f) return

    val usableViewportH = (viewportH - bottomClearancePx).coerceAtLeast(itemInfo.size.height.toFloat())
    val desiredTop = ((usableViewportH - itemInfo.size.height) / 2f).coerceAtLeast(0f)
    val delta = itemInfo.offset.y.toFloat() - desiredTop
    if (kotlin.math.abs(delta) > 4f) {
        if (animate) {
            gridState.animateScrollBy(delta)
        } else {
            gridState.scrollBy(delta)
        }
    }
}

private suspend fun scrollPinnedRowToTarget(
    pinnedRowState: LazyListState,
    pinnedIndex: Int,
    animate: Boolean,
) {
    val count = pinnedRowState.layoutInfo.totalItemsCount
    if (pinnedIndex !in 0 until count) return
    if (animate) {
        pinnedRowState.animateScrollToItem(pinnedIndex, 0)
    } else {
        pinnedRowState.scrollToItem(pinnedIndex, 0)
    }
    withFrameNanos {}
    val rowLayout = pinnedRowState.layoutInfo
    val visible = rowLayout.visibleItemsInfo.firstOrNull { it.index == pinnedIndex } ?: return
    val viewportW = (rowLayout.viewportEndOffset - rowLayout.viewportStartOffset).toFloat()
    if (viewportW <= 0f) return
    val desiredStart = ((viewportW - visible.size) / 2f).coerceAtLeast(0f)
    val delta = visible.offset.toFloat() - desiredStart
    if (kotlin.math.abs(delta) > 4f) {
        if (animate) pinnedRowState.animateScrollBy(delta) else pinnedRowState.scrollBy(delta)
    }
}

@Composable
internal fun rememberActiveTabViewportStatus(
    isListView: Boolean,
    listState: LazyListState,
    gridState: LazyGridState,
    pinnedRowState: LazyListState,
    activeTarget: ActiveTabTarget?,
    enabled: Boolean,
): ActiveTabViewportStatus {
    val density = LocalDensity.current
    val bottomClearancePx = with(density) { 84.dp.toPx() }
    val status by remember(isListView, listState, gridState, pinnedRowState, activeTarget, enabled) {
        derivedStateOf {
            if (!enabled || activeTarget == null) {
                return@derivedStateOf ActiveTabViewportStatus(canJump = false, direction = JumpDirection.DOWN)
            }
            if (isListView) {
                val info = listState.layoutInfo
                if (info.totalItemsCount <= activeTarget.flatIndex || info.viewportSize.height <= 0) {
                    return@derivedStateOf ActiveTabViewportStatus(canJump = false, direction = JumpDirection.DOWN)
                }
                val visible = info.visibleItemsInfo.firstOrNull { it.key == activeTarget.itemKey }
                val edgeStart = info.viewportStartOffset
                val edgeEnd = (info.viewportEndOffset - bottomClearancePx).toInt()
                val fullyClear = visible != null &&
                    visible.offset + (visible.size * 0.45f) >= edgeStart &&
                    visible.offset + (visible.size * 0.55f) <= edgeEnd
                if (fullyClear && activeTarget.kind == ActiveTabLocationKind.PINNED) {
                    val pinVisible = pinnedRowState.layoutInfo.visibleItemsInfo.any {
                        it.index == activeTarget.pinnedRowIndex
                    }
                    if (pinVisible) {
                        return@derivedStateOf ActiveTabViewportStatus(canJump = false, direction = JumpDirection.UP)
                    }
                    return@derivedStateOf ActiveTabViewportStatus(canJump = true, direction = JumpDirection.UP)
                }
                if (fullyClear) {
                    ActiveTabViewportStatus(canJump = false, direction = JumpDirection.DOWN)
                } else {
                    val dir = when {
                        visible != null && visible.offset < edgeStart -> JumpDirection.UP
                        visible != null && visible.offset > edgeEnd -> JumpDirection.DOWN
                        activeTarget.flatIndex <= listState.firstVisibleItemIndex -> JumpDirection.UP
                        else -> JumpDirection.DOWN
                    }
                    ActiveTabViewportStatus(canJump = true, direction = dir)
                }
            } else {
                val info = gridState.layoutInfo
                if (info.totalItemsCount <= activeTarget.flatIndex || info.viewportSize.height <= 0) {
                    return@derivedStateOf ActiveTabViewportStatus(canJump = false, direction = JumpDirection.DOWN)
                }
                val visible = info.visibleItemsInfo.firstOrNull { it.key == activeTarget.itemKey }
                val edgeStart = info.viewportStartOffset
                val edgeEnd = (info.viewportEndOffset - bottomClearancePx).toInt()
                val fullyClear = visible != null &&
                    visible.offset.y + (visible.size.height * 0.45f) >= edgeStart &&
                    visible.offset.y + (visible.size.height * 0.55f) <= edgeEnd
                if (fullyClear && activeTarget.kind == ActiveTabLocationKind.PINNED) {
                    val pinVisible = pinnedRowState.layoutInfo.visibleItemsInfo.any {
                        it.index == activeTarget.pinnedRowIndex
                    }
                    if (pinVisible) {
                        return@derivedStateOf ActiveTabViewportStatus(canJump = false, direction = JumpDirection.UP)
                    }
                    return@derivedStateOf ActiveTabViewportStatus(canJump = true, direction = JumpDirection.UP)
                }
                if (fullyClear) {
                    ActiveTabViewportStatus(canJump = false, direction = JumpDirection.DOWN)
                } else {
                    val dir = when {
                        visible != null && visible.offset.y < edgeStart -> JumpDirection.UP
                        visible != null && visible.offset.y > edgeEnd -> JumpDirection.DOWN
                        activeTarget.flatIndex <= gridState.firstVisibleItemIndex -> JumpDirection.UP
                        else -> JumpDirection.DOWN
                    }
                    ActiveTabViewportStatus(canJump = true, direction = dir)
                }
            }
        }
    }
    return status
}

@Composable
internal fun TabCollectionScrollCoordinator(
    isPrivate: Boolean,
    isListView: Boolean,
    searchQuery: String,
    sortMode: TabSortMode,
    listState: LazyListState,
    gridState: LazyGridState,
    pinnedRowState: LazyListState,
    activeTarget: ActiveTabTarget?,
    hasAutoFocusedThisTray: Boolean,
    onMarkAutoFocused: () -> Unit,
) {
    val density = LocalDensity.current
    val bottomClearancePx = with(density) { 88.dp.toPx() }

    // Initial center-on-active-tab (or restore per-section session offset when revisiting non-active section)
    LaunchedEffect(isPrivate, isListView, sortMode, searchQuery, activeTarget, hasAutoFocusedThisTray) {
        if (searchQuery.isNotBlank()) return@LaunchedEffect

        if (!hasAutoFocusedThisTray && activeTarget != null) {
            if (isListView) {
                snapshotFlow {
                    listState.layoutInfo.viewportSize.height > 0 &&
                        listState.layoutInfo.totalItemsCount > activeTarget.flatIndex
                }.first { it }
                centerListToTarget(
                    listState = listState,
                    pinnedRowState = pinnedRowState,
                    target = activeTarget,
                    bottomClearancePx = bottomClearancePx,
                    animate = false,
                )
            } else {
                snapshotFlow {
                    gridState.layoutInfo.viewportSize.height > 0 &&
                        gridState.layoutInfo.totalItemsCount > activeTarget.flatIndex
                }.first { it }
                centerGridToTarget(
                    gridState = gridState,
                    pinnedRowState = pinnedRowState,
                    target = activeTarget,
                    bottomClearancePx = bottomClearancePx,
                    animate = false,
                )
            }
            onMarkAutoFocused()
        } else {
            val saved = TabTrayScrollMemory.get(isPrivate, isListView) ?: return@LaunchedEffect
            val (idx, offset) = saved
            if (isListView) {
                snapshotFlow {
                    listState.layoutInfo.viewportSize.height > 0 && listState.layoutInfo.totalItemsCount > 0
                }.first { it }
                val total = listState.layoutInfo.totalItemsCount
                val targetIdx = idx.coerceIn(0, total - 1)
                val targetOffset = if (targetIdx == idx) offset else 0
                listState.scrollToItem(targetIdx, targetOffset)
            } else {
                snapshotFlow {
                    gridState.layoutInfo.viewportSize.height > 0 && gridState.layoutInfo.totalItemsCount > 0
                }.first { it }
                val total = gridState.layoutInfo.totalItemsCount
                val targetIdx = idx.coerceIn(0, total - 1)
                val targetOffset = if (targetIdx == idx) offset else 0
                gridState.scrollToItem(targetIdx, targetOffset)
            }
        }
    }

    // Persist section scroll offset continuously after user scrolls settle
    LaunchedEffect(isPrivate, isListView) {
        if (isListView) {
            snapshotFlow {
                Triple(
                    listState.isScrollInProgress,
                    listState.firstVisibleItemIndex,
                    listState.firstVisibleItemScrollOffset,
                )
            }.collect { (scrolling, idx, offset) ->
                if (!scrolling) {
                    TabTrayScrollMemory.save(isPrivate, isListView = true, index = idx, offset = offset)
                }
            }
        } else {
            snapshotFlow {
                Triple(
                    gridState.isScrollInProgress,
                    gridState.firstVisibleItemIndex,
                    gridState.firstVisibleItemScrollOffset,
                )
            }.collect { (scrolling, idx, offset) ->
                if (!scrolling) {
                    TabTrayScrollMemory.save(isPrivate, isListView = false, index = idx, offset = offset)
                }
            }
        }
    }
}

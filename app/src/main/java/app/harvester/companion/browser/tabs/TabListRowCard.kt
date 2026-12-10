package app.harvester.companion.browser.tabs

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import app.harvester.companion.theme.uhIconPainter
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.harvester.companion.R
import mozilla.components.browser.state.state.TabSessionState
import app.harvester.companion.theme.UhIconId

@Composable
internal fun TabListRow(
    tab: TabSessionState,
    group: TabGroup?,
    palette: TabsTrayPalette,
    isSelected: Boolean,
    isPinned: Boolean,
    isMuted: Boolean,
    isSleeping: Boolean,
    isMultiSelect: Boolean,
    isChecked: Boolean,
    isDropTarget: Boolean,
    isBeingDragged: Boolean,
    isReorderTarget: Boolean = false,
    showContextMenu: Boolean,
    onDismissContextMenu: () -> Unit,
    onClick: () -> Unit,
    onClose: () -> Unit,
    onToggleMute: () -> Unit,
    onTogglePin: () -> Unit,
    onAddToGroup: () -> Unit,
    onRemoveFromGroup: (() -> Unit)?,
    onBookmark: () -> Unit,
    onDuplicate: () -> Unit,
    onShare: () -> Unit,
    showGroupAccent: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val host = remember(tab.content.url) { extractHostLabel(tab.content.url) }
    val isBlankTab = tab.content.url.isBlank() || tab.content.url == "about:blank"
    val titleText = tab.content.title.ifBlank {
        host.ifBlank { if (tab.content.private) "Private Tab" else "New Tab" }
    }
    val hasMedia = TabMetaStore.hasMediaSession(tab) || isMuted
    val isLoading = tab.content.loading && tab.content.progress in 1..99
    val groupColor = if (showGroupAccent) group?.colorArgb?.let { Color(it) } else null
    val borderColor = when {
        isDropTarget -> palette.accent
        isReorderTarget -> palette.accent.copy(alpha = 0.72f)
        isChecked || isSelected -> palette.accent
        groupColor != null -> groupColor.copy(alpha = 0.55f)
        else -> palette.subtleBorder
    }
    val rowShape = RoundedCornerShape(18.dp)
    val rowBgTint = if (isSelected) {
        palette.accent.copy(alpha = if (palette.isDark) 0.24f else 0.14f)
    } else {
        Color.Transparent
    }

    Box(modifier = modifier.fillMaxWidth()) {
        Surface(
            shape = rowShape,
            color = palette.cardBg,
            shadowElevation = if (isBeingDragged) 12.dp else if (isSelected) 5.dp else 1.dp,
            modifier = Modifier
                .fillMaxWidth()
                .border(
                    width = if (isSelected || isChecked || isDropTarget || isReorderTarget) 2.dp else 0.9.dp,
                    color = borderColor,
                    shape = rowShape,
                )
                .clip(rowShape)
                .clickable(onClick = onClick),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(rowBgTint),
            ) {
                if (isSelected) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.5.dp)
                            .background(palette.accentStrong),
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TabFaviconBox(tab = tab, accentColor = palette.accent, sizeDp = 28)
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = titleText,
                                color = palette.onSurface,
                                fontSize = 14.sp,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            if (isSelected) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(palette.accentStrong)
                                        .padding(horizontal = 6.dp, vertical = 1.5.dp),
                                ) {
                                    Text(
                                        text = "Active",
                                        color = palette.onAccent,
                                        fontSize = 9.5.sp,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                            }
                            if (isSleeping) {
                                Icon(
                                    painter = uhIconPainter(id = UhIconId.UH_IC_SLEEP_MOON_24),
                                    contentDescription = "Sleeping",
                                    tint = Color(0xFF60A5FA),
                                    modifier = Modifier.size(13.dp),
                                )
                            }
                        }
                        if (host.isNotBlank()) {
                            Text(
                                text = host,
                                color = palette.onSurfaceSubtle,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    if (hasMedia && !isMultiSelect) {
                        IconButton(
                            onClick = onToggleMute,
                            modifier = Modifier.size(48.dp),
                        ) {
                            Icon(
                                painter = uhIconPainter(
                                    id = if (isMuted) UhIconId.UH_IC_VOLUME_OFF_24 else UhIconId.UH_IC_VOLUME_ON_24
                                ),
                                contentDescription = if (isMuted) "Unmute" else "Mute",
                                tint = if (isMuted) palette.onSurfaceSubtle else palette.accent,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }

                    if (isMultiSelect) {
                        Checkbox(
                            checked = isChecked,
                            onCheckedChange = { onClick() },
                            colors = CheckboxDefaults.colors(
                                checkedColor = palette.accent,
                                uncheckedColor = palette.onSurfaceSubtle,
                            ),
                        )
                    } else {
                        IconButton(onClick = onClose, modifier = Modifier.size(48.dp)) {
                            Icon(
                                painter = uhIconPainter(id = R.drawable.uh_ic_close_24),
                                contentDescription = "Close tab",
                                tint = palette.onSurfaceSubtle,
                                modifier = Modifier.size(15.dp),
                            )
                        }
                    }
                }

                if (isLoading) {
                    LinearProgressIndicator(
                        progress = { (tab.content.progress / 100f).coerceIn(0f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.dp),
                        color = palette.accent,
                        trackColor = Color.Transparent,
                    )
                }
            }
        }

        TabCardContextMenu(
            expanded = showContextMenu,
            isPrivate = tab.content.private,
            isPinned = isPinned,
            isMuted = isMuted,
            isGrouped = group != null,
            hasUrl = !isBlankTab,
            onDismiss = onDismissContextMenu,
            onTogglePin = onTogglePin,
            onToggleMute = onToggleMute,
            onAddToGroup = onAddToGroup,
            onRemoveFromGroup = onRemoveFromGroup,
            onBookmark = onBookmark,
            onDuplicate = onDuplicate,
            onShare = onShare,
            onClose = onClose,
        )
    }
}

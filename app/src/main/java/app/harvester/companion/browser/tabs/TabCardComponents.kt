package app.harvester.companion.browser.tabs

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import app.harvester.companion.theme.uhIconPainter
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.harvester.companion.R
import mozilla.components.browser.state.state.TabSessionState
import app.harvester.companion.theme.UhIconId

/**
 * Elevated tab card with live preview, solid top header overlay, Home mini-preview for blank tabs,
 * and refined static active-tab framing. List rows live in [TabListRowCard.kt].
 */
@Composable
internal fun TabGridCard(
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
    val groupColor = if (showGroupAccent) group?.colorArgb?.let { Color(it) } else null
    val borderColor = when {
        isDropTarget -> palette.accent
        isReorderTarget -> palette.accent.copy(alpha = 0.72f)
        isChecked || isSelected -> palette.accent
        groupColor != null -> groupColor.copy(alpha = 0.55f)
        else -> palette.subtleBorder
    }
    val borderWidth = if (isDropTarget || isReorderTarget || isSelected || isChecked) 2.dp else 0.9.dp

    val host = remember(tab.content.url) { extractHostLabel(tab.content.url) }
    val isBlankTab = tab.content.url.isBlank() || tab.content.url == "about:blank"
    val titleText = tab.content.title.ifBlank {
        host.ifBlank { if (tab.content.private) "Private Tab" else "New Tab" }
    }

    val previewVersion by TabPreviewCache.versionFlow.collectAsState()
    val previewBitmap = remember(tab.id, tab.content.url, isBlankTab, previewVersion) {
        when {
            isBlankTab && !tab.content.private -> TabPreviewCache.getHomeSnapshotAsync()
            isBlankTab -> null
            else -> TabPreviewCache.getOrLoadAsync(tab.id, isPrivate = tab.content.private)
        }
    }

    val hasMedia = TabMetaStore.hasMediaSession(tab) || isMuted
    val isPlaying = TabMetaStore.isTabPlayingAudio(tab)
    val isLoading = tab.content.loading && tab.content.progress in 1..99
    val cardShape = RoundedCornerShape(20.dp)
    val isActiveCard = isSelected && !isDropTarget
    val headerBg = if (isActiveCard) palette.accentStrong else palette.headerFrostBg
    val headerTitleColor = when {
        isActiveCard -> palette.onAccent
        isDropTarget -> palette.accent
        else -> palette.onSurface
    }
    val headerCloseTint = if (isActiveCard) palette.onAccent.copy(alpha = 0.92f) else palette.onSurfaceSubtle

    val morphProgress by animateFloatAsState(
        targetValue = if (isDropTarget) 1f else 0f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMedium,
        ),
        label = "tabGroupMorph",
    )

    Box(modifier = modifier.fillMaxWidth()) {
        Surface(
            shape = cardShape,
            color = palette.cardBg,
            shadowElevation = if (isBeingDragged) 18.dp else if (isDropTarget || isSelected) 7.dp else 2.dp,
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(0.78f)
                .graphicsLayer {
                    val targetScale = 1f - (morphProgress * 0.03f)
                    scaleX = targetScale
                    scaleY = targetScale
                }
                .border(borderWidth, borderColor, cardShape)
                .clip(cardShape)
                .clickable(onClick = onClick),
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(headerBg),
                ) {
                    if (groupColor != null) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(3.dp)
                                .background(groupColor),
                        )
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 9.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (isActiveCard) {
                            Box(
                                modifier = Modifier
                                    .size(21.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(palette.onAccent.copy(alpha = 0.18f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                TabFaviconBox(tab = tab, accentColor = palette.onAccent, sizeDp = 15)
                            }
                        } else {
                            TabFaviconBox(tab = tab, accentColor = palette.accent, sizeDp = 17)
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (isDropTarget) "New Group" else titleText,
                            color = headerTitleColor,
                            fontSize = 11.5.sp,
                            fontWeight = if (isSelected || isDropTarget) FontWeight.Bold else FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (isMultiSelect) {
                            Checkbox(
                                checked = isChecked,
                                onCheckedChange = { onClick() },
                                colors = CheckboxDefaults.colors(
                                    checkedColor = if (isActiveCard) palette.onAccent else palette.accent,
                                    uncheckedColor = if (isActiveCard) palette.onAccent.copy(alpha = 0.85f) else palette.onSurfaceSubtle,
                                ),
                                modifier = Modifier.size(24.dp),
                            )
                        } else {
                            IconButton(
                                onClick = onClose,
                                modifier = Modifier.size(24.dp),
                            ) {
                                Icon(
                                    painter = uhIconPainter(id = R.drawable.uh_ic_close_24),
                                    contentDescription = "Close tab",
                                    tint = headerCloseTint,
                                    modifier = Modifier.size(13.dp),
                                )
                            }
                        }
                    }
                    HorizontalDivider(
                        thickness = if (isActiveCard) 0.dp else 0.6.dp,
                        color = if (isActiveCard) Color.Transparent else palette.subtleBorder.copy(alpha = 0.65f),
                    )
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

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .background(palette.previewBg),
                ) {
                    if (isDropTarget) {
                        TabDropTargetCollageOverlay(tab = tab, previewBitmap = previewBitmap, palette = palette)
                    } else {
                        if (previewBitmap != null && !previewBitmap.isRecycled) {
                            Image(
                                bitmap = previewBitmap.asImageBitmap(),
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                alignment = Alignment.TopCenter,
                                modifier = Modifier.fillMaxSize(),
                            )
                        } else if (isBlankTab) {
                            BlankTabMiniPreview(
                                isPrivate = tab.content.private,
                                palette = palette,
                                compact = false,
                                modifier = Modifier.fillMaxSize(),
                            )
                        } else {
                            UnrenderedSitePreview(
                                tab = tab,
                                host = host,
                                palette = palette,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(26.dp)
                                .align(Alignment.BottomCenter)
                                .background(
                                    Brush.verticalGradient(
                                        listOf(
                                            Color.Transparent,
                                            Color.Black.copy(alpha = if (palette.isDark) 0.28f else 0.10f),
                                        )
                                    )
                                ),
                        )
                    }

                    if (hasMedia && !isMultiSelect) {
                        val audioBg = if (isMuted) Color(0xCC27272A) else palette.accentStrong.copy(alpha = 0.92f)
                        val audioIcon = if (isMuted) UhIconId.UH_IC_VOLUME_OFF_24 else UhIconId.UH_IC_VOLUME_ON_24
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(8.dp)
                                .clip(CircleShape)
                                .background(audioBg)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    onClick = onToggleMute,
                                )
                                .padding(horizontal = 7.dp, vertical = 4.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                Icon(
                                    painter = uhIconPainter(id = audioIcon),
                                    contentDescription = if (isMuted) "Unmute tab" else "Mute tab",
                                    tint = Color.White,
                                    modifier = Modifier.size(12.dp),
                                )
                                if (isPlaying && !isMuted) {
                                    Text(
                                        text = "LIVE",
                                        color = Color.White,
                                        fontSize = 8.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                    )
                                }
                            }
                        }
                    }

                    if (isSleeping && !isDropTarget) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .padding(8.dp)
                                .clip(CircleShape)
                                .background(Color(0xC2141222))
                                .padding(horizontal = 7.dp, vertical = 3.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                Icon(
                                    painter = uhIconPainter(id = UhIconId.UH_IC_SLEEP_MOON_24),
                                    contentDescription = "Sleeping tab",
                                    tint = Color(0xFF93C5FD),
                                    modifier = Modifier.size(10.dp),
                                )
                                Text(
                                    text = "Sleep",
                                    color = Color.White.copy(alpha = 0.92f),
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    }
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

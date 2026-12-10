package app.harvester.companion.browser.tabs

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import app.harvester.companion.theme.uhIconPainter
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.harvester.companion.R
import app.harvester.companion.UHBrand
import kotlinx.coroutines.launch
import mozilla.components.browser.state.state.TabSessionState
import kotlin.math.abs
import kotlin.math.roundToInt
import app.harvester.companion.theme.UhIconId

/**
 * Bespoke Home Mini-Preview rendered inside blank/new tab cards and 2x2 group collage tiles
 * instead of a dull fallback globe icon.
 */
@Composable
internal fun BlankTabMiniPreview(
    isPrivate: Boolean,
    palette: TabsTrayPalette,
    compact: Boolean,
    modifier: Modifier = Modifier
) {
    val bgBrush = if (isPrivate) {
        Brush.radialGradient(
            colors = listOf(
                Color(0xFF2D1B54),
                Color(0xFF140D26),
                Color(0xFF0A0714)
            )
        )
    } else if (palette.isDark) {
        Brush.verticalGradient(
            colors = listOf(
                Color(0xFF1A1E2B),
                Color(0xFF11141E)
            )
        )
    } else {
        Brush.verticalGradient(
            colors = listOf(
                Color(0xFFF3F6FC),
                Color(0xFFE6ECF7)
            )
        )
    }

    Box(
        modifier = modifier
            .background(bgBrush)
            .then(
                if (isPrivate) {
                    Modifier.background(
                        Brush.radialGradient(
                            colors = listOf(
                                PrivateAccentStrongColor.copy(alpha = 0.24f),
                                Color.Transparent
                            ),
                            radius = 280f
                        )
                    )
                } else Modifier
            ),
        contentAlignment = Alignment.Center
    ) {
        if (compact) {
            if (isPrivate) {
                Icon(
                    painter = uhIconPainter(id = R.drawable.uh_ic_private_vibe_24),
                    contentDescription = null,
                    tint = PrivateAccentColor.copy(alpha = 0.85f),
                    modifier = Modifier.size(18.dp)
                )
            } else {
                Text(
                    text = UHBrand.NAME,
                    color = palette.accent.copy(alpha = 0.85f),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Black,
                    letterSpacing = 1.sp
                )
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = 42.dp, bottom = 14.dp, start = 14.dp, end = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                if (isPrivate) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(PrivateAccentColor.copy(alpha = 0.16f))
                            .border(1.dp, PrivateAccentColor.copy(alpha = 0.42f), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            painter = uhIconPainter(id = R.drawable.uh_ic_private_vibe_24),
                            contentDescription = null,
                            tint = PrivateAccentColor,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Private Browsing",
                        color = Color(0xFFE9E2FF),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.76f)
                            .height(10.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.08f))
                            .border(0.6.dp, PrivateAccentColor.copy(alpha = 0.30f), CircleShape)
                    )
                } else {
                    Text(
                        text = UHBrand.NAME,
                        color = palette.onSurface.copy(alpha = 0.88f),
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Black,
                        letterSpacing = 1.8.sp
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Box(
                        modifier = Modifier
                            .width(22.dp)
                            .height(2.dp)
                            .clip(CircleShape)
                            .background(palette.accent.copy(alpha = 0.72f))
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    // Mini 4-tile shortcut preview grid
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        repeat(4) { idx ->
                            Box(
                                modifier = Modifier
                                    .size(16.dp)
                                    .clip(RoundedCornerShape(5.dp))
                                    .background(
                                        if (idx == 0) palette.accent.copy(alpha = 0.25f)
                                        else palette.onSurface.copy(alpha = if (palette.isDark) 0.10f else 0.08f)
                                    )
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(14.dp))
                    // Mini pill address bar silhouette
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.78f)
                            .height(12.dp)
                            .clip(CircleShape)
                            .background(palette.onSurface.copy(alpha = if (palette.isDark) 0.10f else 0.08f))
                            .border(0.6.dp, palette.subtleBorder, CircleShape)
                    )
                }
            }
        }
    }
}

@Composable
internal fun UnrenderedSitePreview(
    tab: TabSessionState,
    host: String,
    palette: TabsTrayPalette,
    modifier: Modifier = Modifier
) {
    val bgBrush = if (tab.content.private) {
        Brush.verticalGradient(
            listOf(Color(0xFF1A1230), Color(0xFF0E0A1B))
        )
    } else if (palette.isDark) {
        Brush.verticalGradient(
            listOf(Color(0xFF1C202C), Color(0xFF131620))
        )
    } else {
        Brush.verticalGradient(
            listOf(Color(0xFFF6F8FC), Color(0xFFEAEEF6))
        )
    }

    Column(
        modifier = modifier
            .background(bgBrush)
            .padding(top = 42.dp, start = 12.dp, end = 12.dp, bottom = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(palette.accent.copy(alpha = 0.14f))
                .border(0.8.dp, palette.subtleBorder, RoundedCornerShape(14.dp)),
            contentAlignment = Alignment.Center
        ) {
            TabFaviconBox(
                tab = tab,
                accentColor = palette.accent,
                sizeDp = 28
            )
        }
        if (host.isNotBlank()) {
            Spacer(modifier = Modifier.height(8.dp))
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(palette.onSurface.copy(alpha = 0.06f))
                    .padding(horizontal = 9.dp, vertical = 3.dp)
            ) {
                Text(
                    text = host,
                    color = palette.onSurfaceSubtle,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/**
 * Smooth horizontal swipe-to-close wrapper with spring bounce-back physics.
 * Automatically disabled during multi-select or active drag-to-reorder.
 */
@Composable
internal fun SwipeToCloseTabBox(
    enabled: Boolean,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val dismissThresholdPx = with(density) { 108.dp.toPx() }
    val offsetX = remember { Animatable(0f) }

    Box(
        modifier = modifier
            .offset { IntOffset(offsetX.value.roundToInt(), 0) }
            .graphicsLayer {
                val progress = (abs(offsetX.value) / (dismissThresholdPx * 1.4f)).coerceIn(0f, 1f)
                alpha = 1f - (progress * 0.55f)
            }
            .then(
                if (enabled) {
                    Modifier.pointerInput(onClose) {
                        detectHorizontalDragGestures(
                            onDragEnd = {
                                scope.launch {
                                    if (abs(offsetX.value) >= dismissThresholdPx) {
                                        val target = if (offsetX.value > 0f) dismissThresholdPx * 2.5f else -dismissThresholdPx * 2.5f
                                        offsetX.animateTo(target, spring(stiffness = Spring.StiffnessMediumLow))
                                        onClose()
                                    } else {
                                        offsetX.animateTo(
                                            0f,
                                            spring(
                                                dampingRatio = Spring.DampingRatioMediumBouncy,
                                                stiffness = Spring.StiffnessMedium
                                            )
                                        )
                                    }
                                }
                            },
                            onDragCancel = {
                                scope.launch {
                                    offsetX.animateTo(0f, spring(stiffness = Spring.StiffnessMedium))
                                }
                            },
                            onHorizontalDrag = { _, dragAmount ->
                                scope.launch {
                                    offsetX.snapTo(offsetX.value + dragAmount)
                                }
                            }
                        )
                    }
                } else {
                    Modifier
                }
            )
    ) {
        content()
    }
}

@Composable
internal fun TabCardContextMenu(
    expanded: Boolean,
    isPrivate: Boolean,
    isPinned: Boolean,
    isMuted: Boolean,
    isGrouped: Boolean,
    hasUrl: Boolean,
    onDismiss: () -> Unit,
    onTogglePin: () -> Unit,
    onToggleMute: () -> Unit,
    onAddToGroup: () -> Unit,
    onRemoveFromGroup: (() -> Unit)?,
    onBookmark: () -> Unit,
    onDuplicate: () -> Unit,
    onShare: () -> Unit,
    onClose: () -> Unit
) {
    val menuBg = if (isPrivate) Color(0xFF1A142D) else MaterialTheme.colorScheme.background
    val itemColor = if (isPrivate) Color(0xFFF3EEFF) else MaterialTheme.colorScheme.onSurface
    val dangerColor = if (isPrivate) Color(0xFFF87171) else MaterialTheme.colorScheme.error

    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        containerColor = menuBg,
        shape = RoundedCornerShape(18.dp)
    ) {
        if (!isPrivate) {
            DropdownMenuItem(
                text = { Text(if (isPinned) "Unpin tab" else "Pin tab", color = itemColor, fontSize = 14.sp, fontWeight = FontWeight.Medium) },
                leadingIcon = {
                    Icon(
                        painter = uhIconPainter(id = UhIconId.UH_IC_PIN_24),
                        contentDescription = null,
                        tint = itemColor,
                        modifier = Modifier.size(18.dp)
                    )
                },
                onClick = {
                    onDismiss()
                    onTogglePin()
                }
            )
        }

        DropdownMenuItem(
            text = { Text(if (isMuted) "Unmute tab" else "Mute tab", color = itemColor, fontSize = 14.sp, fontWeight = FontWeight.Medium) },
            leadingIcon = {
                Icon(
                    painter = uhIconPainter(
                        id = if (isMuted) UhIconId.UH_IC_VOLUME_ON_24 else UhIconId.UH_IC_VOLUME_OFF_24
                    ),
                    contentDescription = null,
                    tint = itemColor,
                    modifier = Modifier.size(18.dp)
                )
            },
            onClick = {
                onDismiss()
                onToggleMute()
            }
        )

        DropdownMenuItem(
            text = { Text(if (isGrouped) "Move to another group" else "Add to group", color = itemColor, fontSize = 14.sp, fontWeight = FontWeight.Medium) },
            leadingIcon = {
                Icon(
                    painter = uhIconPainter(id = UhIconId.UH_IC_TAB_GROUPS_24),
                    contentDescription = null,
                    tint = itemColor,
                    modifier = Modifier.size(18.dp)
                )
            },
            onClick = {
                onDismiss()
                onAddToGroup()
            }
        )

        if (isGrouped && onRemoveFromGroup != null) {
            DropdownMenuItem(
                text = { Text("Remove from group", color = itemColor, fontSize = 14.sp, fontWeight = FontWeight.Medium) },
                leadingIcon = {
                    Icon(
                        painter = uhIconPainter(id = UhIconId.IC_ARROW_OUT),
                        contentDescription = null,
                        tint = itemColor,
                        modifier = Modifier.size(18.dp)
                    )
                },
                onClick = {
                    onDismiss()
                    onRemoveFromGroup()
                }
            )
        }

        if (!isPrivate && hasUrl) {
            DropdownMenuItem(
                text = { Text("Bookmark tab", color = itemColor, fontSize = 14.sp, fontWeight = FontWeight.Medium) },
                leadingIcon = {
                    Icon(
                        painter = uhIconPainter(id = UhIconId.UH_IC_BOOKMARK_24),
                        contentDescription = null,
                        tint = itemColor,
                        modifier = Modifier.size(18.dp)
                    )
                },
                onClick = {
                    onDismiss()
                    onBookmark()
                }
            )
        }

        DropdownMenuItem(
            text = { Text("Duplicate tab", color = itemColor, fontSize = 14.sp, fontWeight = FontWeight.Medium) },
            leadingIcon = {
                Icon(
                    painter = uhIconPainter(id = UhIconId.UH_IC_COPY_24),
                    contentDescription = null,
                    tint = itemColor,
                    modifier = Modifier.size(18.dp)
                )
            },
            onClick = {
                onDismiss()
                onDuplicate()
            }
        )

        if (hasUrl) {
            DropdownMenuItem(
                text = { Text("Share tab", color = itemColor, fontSize = 14.sp, fontWeight = FontWeight.Medium) },
                leadingIcon = {
                    Icon(
                        painter = uhIconPainter(id = UhIconId.UH_IC_SHARE_24),
                        contentDescription = null,
                        tint = itemColor,
                        modifier = Modifier.size(18.dp)
                    )
                },
                onClick = {
                    onDismiss()
                    onShare()
                }
            )
        }

        HorizontalDivider(modifier = Modifier.padding(vertical = 3.dp))

        DropdownMenuItem(
            text = {
                Text(
                    text = "Close tab",
                    color = dangerColor,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold
                )
            },
            leadingIcon = {
                Icon(
                    painter = uhIconPainter(id = UhIconId.UH_IC_DELETE_24),
                    contentDescription = null,
                    tint = dangerColor,
                    modifier = Modifier.size(18.dp)
                )
            },
            onClick = {
                onDismiss()
                onClose()
            }
        )
    }
}

@Composable
internal fun TabFaviconBox(
    tab: TabSessionState,
    accentColor: Color,
    sizeDp: Int
) {
    val iconBitmap = tab.content.icon
    Box(
        modifier = Modifier
            .size(sizeDp.dp)
            .clip(RoundedCornerShape((sizeDp / 3).dp))
            .background(accentColor.copy(alpha = 0.14f)),
        contentAlignment = Alignment.Center
    ) {
        if (iconBitmap != null && !iconBitmap.isRecycled) {
            Image(
                bitmap = iconBitmap.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Icon(
                painter = uhIconPainter(
                    id = if (tab.content.private) R.drawable.uh_ic_private_vibe_24 else UhIconId.UH_IC_TAB_MODERN_24
                ),
                contentDescription = null,
                tint = accentColor,
                modifier = Modifier.size((sizeDp * 0.65f).dp)
            )
        }
    }
}

package app.harvester.companion.home

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.harvester.companion.ShortcutStore
import app.harvester.companion.theme.UhIconId
import app.harvester.companion.theme.uhIconPainter

data class RecentVisitItem(
    val url: String,
    val title: String,
    val siteName: String,
    val visitedAtMs: Long,
    val openTabId: String? = null,
    val readProgress: Float = 0f,
    val isInProgressArticle: Boolean = false,
    val domainKey: String = "",
)

/**
 * Compact horizontal Continue Browsing strip showing domain-collapsed cards combining
 * active open tabs, in-progress reads, and recent meaningful sites with long-press actions.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ContinueReadingStrip(
    items: List<RecentVisitItem>,
    textColor: Color,
    shadowColor: Color,
    hasWallpaper: Boolean,
    compact: Boolean = false,
    onOpenUrl: (String) -> Unit,
    onOpenItem: ((RecentVisitItem) -> Unit)? = null,
    onPinItem: ((RecentVisitItem) -> Unit)? = null,
    onOpenInNewTab: ((RecentVisitItem) -> Unit)? = null,
    onDismissItem: ((RecentVisitItem) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    if (items.isEmpty()) return

    val haptics = LocalHapticFeedback.current
    val nowMs = remember(items) { System.currentTimeMillis() }

    val cardBg = if (hasWallpaper) {
        MaterialTheme.colorScheme.surface.copy(alpha = 0.78f)
    } else {
        MaterialTheme.colorScheme.surfaceContainerLow
    }
    val cardBorder = if (hasWallpaper) {
        Color.White.copy(alpha = 0.22f)
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.44f)
    }
    val cardTitleColor = MaterialTheme.colorScheme.onSurface
    val cardSubColor = MaterialTheme.colorScheme.onSurfaceVariant
    val accentColor = MaterialTheme.colorScheme.primary
    val menuBg = MaterialTheme.colorScheme.surfaceContainerHigh
    val iconTileBg = if (hasWallpaper) {
        MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.85f)
    } else {
        MaterialTheme.colorScheme.surfaceContainerHigh
    }

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = if (compact) 4.dp else 20.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                painter = uhIconPainter(id = UhIconId.IC_HISTORY),
                contentDescription = null,
                tint = textColor.copy(alpha = 0.82f),
                modifier = Modifier.size(14.dp),
            )
            Text(
                text = "Continue Browsing",
                color = textColor.copy(alpha = 0.90f),
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.2.sp,
                style = TextStyle(
                    shadow = if (hasWallpaper) {
                        Shadow(color = shadowColor, offset = Offset(0f, 1.5f), blurRadius = 5f)
                    } else null
                ),
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        LazyRow(
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
                .drawWithContent {
                    drawContent()
                    val fadeStartX = size.width * if (compact) 0.84f else 0.86f
                    drawRect(
                        brush = Brush.horizontalGradient(
                            0.0f to Color.Black,
                            (fadeStartX / size.width.coerceAtLeast(1f)) to Color.Black,
                            1.0f to Color.Transparent,
                        ),
                        blendMode = BlendMode.DstIn,
                    )
                },
            contentPadding = PaddingValues(
                start = if (compact) 2.dp else 20.dp,
                end = if (compact) 28.dp else 38.dp,
            ),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(items, key = { "${it.openTabId ?: "h"}_${it.domainKey.ifBlank { it.url }}" }) { item ->
                val shape = RoundedCornerShape(16.dp)
                var menuExpanded by remember(item.url) { mutableStateOf(false) }
                val hasLongPressActions = onPinItem != null || onOpenInNewTab != null || onDismissItem != null
                val relativeTime = formatRelativeVisitTime(item.visitedAtMs, nowMs)
                val displayDomain = item.domainKey.ifBlank { item.siteName }
                val metaLabel = if (relativeTime.isNotEmpty()) "$displayDomain · $relativeTime" else displayDomain
                val statusLabel = when {
                    item.readProgress >= 0.03f -> "${(item.readProgress * 100f).toInt()}%"
                    item.openTabId != null -> "Open"
                    else -> null
                }

                Box {
                    Column(
                        modifier = Modifier
                            .width(if (compact) 208.dp else 228.dp)
                            .clip(shape)
                            .background(cardBg)
                            .border(0.8.dp, cardBorder, shape)
                            .combinedClickable(
                                onClick = {
                                    if (onOpenItem != null) {
                                        onOpenItem(item)
                                    } else {
                                        onOpenUrl(item.url)
                                    }
                                },
                                onLongClick = if (hasLongPressActions) {
                                    {
                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                        menuExpanded = true
                                    }
                                } else null,
                            ),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 11.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(modifier = Modifier.size(34.dp)) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(iconTileBg),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    ShortcutIcon(
                                        iconUrl = ShortcutStore.iconUrlFor(item.url),
                                        pageUrl = item.url,
                                        label = item.siteName,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                }
                                if (item.openTabId != null) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .size(8.dp)
                                            .clip(CircleShape)
                                            .background(accentColor)
                                            .border(1.dp, cardBg, CircleShape),
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.width(10.dp))

                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                ) {
                                    Text(
                                        text = metaLabel,
                                        color = cardSubColor,
                                        fontSize = 10.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false),
                                    )
                                    if (statusLabel != null) {
                                        Text(
                                            text = statusLabel,
                                            color = accentColor,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.height(1.dp))
                                Text(
                                    text = item.title.ifBlank { item.siteName },
                                    color = cardTitleColor,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }

                            Spacer(modifier = Modifier.width(4.dp))

                            Icon(
                                painter = uhIconPainter(id = UhIconId.UH_IC_CHEVRON_RIGHT_24),
                                contentDescription = null,
                                tint = cardSubColor.copy(alpha = 0.65f),
                                modifier = Modifier.size(15.dp),
                            )
                        }

                        if (item.readProgress >= 0.03f) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(2.5.dp)
                                    .background(cardBorder.copy(alpha = 0.35f)),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth(item.readProgress.coerceIn(0.03f, 1f))
                                        .height(2.5.dp)
                                        .background(accentColor),
                                )
                            }
                        }
                    }

                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false },
                        containerColor = menuBg,
                        shape = RoundedCornerShape(18.dp),
                    ) {
                        if (onPinItem != null) {
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = "Pin to Shortcuts",
                                        color = cardTitleColor,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Medium,
                                    )
                                },
                                leadingIcon = {
                                    Icon(
                                        painter = uhIconPainter(id = UhIconId.UH_IC_PIN_24),
                                        contentDescription = null,
                                        tint = cardTitleColor,
                                        modifier = Modifier.size(18.dp),
                                    )
                                },
                                onClick = {
                                    menuExpanded = false
                                    onPinItem(item)
                                },
                            )
                        }
                        if (onOpenInNewTab != null) {
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = "Open in New Tab",
                                        color = cardTitleColor,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Medium,
                                    )
                                },
                                leadingIcon = {
                                    Icon(
                                        painter = uhIconPainter(id = UhIconId.UH_IC_TAB_MODERN_24),
                                        contentDescription = null,
                                        tint = cardTitleColor,
                                        modifier = Modifier.size(18.dp),
                                    )
                                },
                                onClick = {
                                    menuExpanded = false
                                    onOpenInNewTab(item)
                                },
                            )
                        }
                        if (onDismissItem != null) {
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = "Dismiss",
                                        color = MaterialTheme.colorScheme.error,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Medium,
                                    )
                                },
                                leadingIcon = {
                                    Icon(
                                        painter = uhIconPainter(id = UhIconId.IC_CLOSE),
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.error,
                                        modifier = Modifier.size(18.dp),
                                    )
                                },
                                onClick = {
                                    menuExpanded = false
                                    onDismissItem(item)
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun formatRelativeVisitTime(visitedAtMs: Long, nowMs: Long): String {
    if (visitedAtMs <= 0L) return ""
    val diffMs = (nowMs - visitedAtMs).coerceAtLeast(0L)
    val minutes = diffMs / 60_000L
    if (minutes < 1L) return "Now"
    if (minutes < 60L) return "${minutes}m"
    val hours = minutes / 60L
    if (hours < 24L) return "${hours}h"
    val days = hours / 24L
    if (days == 1L) return "1d"
    return "${days}d"
}

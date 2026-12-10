package app.harvester.companion.browser.toolbar

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import app.harvester.companion.theme.uhIconPainter
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.harvester.companion.R
import app.harvester.companion.SearchEnginePrefs
import coil.compose.AsyncImage
import app.harvester.companion.theme.UhIconId

/**
 * Leading icons inside the address bar pill: Userscripts button plus Search Engine / Security Shield.
 */
@Composable
internal fun UhAddressBarLeadingIcons(
    isEditing: Boolean,
    iconState: Int,
    scriptMatchCount: Int,
    isCaptureActive: Boolean,
    searchEngine: SearchEnginePrefs.Entry,
    onScriptMenuClick: () -> Unit,
    onSearchEngineClick: () -> Unit,
    onLockClick: () -> Unit,
) {
    if (!isEditing) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) { onScriptMenuClick() },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = uhIconPainter(id = UhIconId.IC_CODE),
                contentDescription = "Userscripts",
                tint = if (scriptMatchCount > 0 || isCaptureActive) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                modifier = Modifier.size(20.dp),
            )
        }
    }

    Box(
        modifier = Modifier
            .size(32.dp)
            .clip(CircleShape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) { if (iconState == 0) onSearchEngineClick() else onLockClick() },
        contentAlignment = Alignment.Center,
    ) {
        when (iconState) {
            1 -> Icon(
                uhIconPainter(UhIconId.UH_IC_SHIELD_CHECKMARK_24),
                contentDescription = "Secure",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
            2 -> Icon(
                uhIconPainter(UhIconId.UH_IC_SHIELD_SLASH_24),
                contentDescription = "Not Secure",
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(20.dp),
            )
            else -> AsyncImage(
                model = searchEngine.iconUrl,
                contentDescription = searchEngine.name,
                modifier = Modifier
                    .size(20.dp)
                    .clip(CircleShape),
            )
        }
        if (iconState == 0) {
            Icon(
                painter = uhIconPainter(id = UhIconId.IC_TRIANGLE_DOWN),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier
                    .size(9.dp)
                    .align(Alignment.BottomEnd)
                    .padding(end = 2.dp, bottom = 2.dp),
            )
        }
    }
}

/**
 * Trailing action icons inside the address bar pill: Desktop/Zoom badge, Reader toggle,
 * Reload/Stop, Tab Counter badge, and Overflow Menu button.
 */
@Composable
internal fun UhAddressBarTrailingActions(
    tabCount: Int,
    isEditing: Boolean,
    hasPageUrl: Boolean,
    isLoading: Boolean,
    isDesktopMode: Boolean,
    isPrivate: Boolean,
    isCurrentTabPinned: Boolean,
    isCurrentTabMuted: Boolean,
    zoomPercent: Int,
    isReaderEligible: Boolean,
    isReaderActive: Boolean,
    onModeBadgeClick: () -> Unit,
    onReaderClick: () -> Unit,
    onReloadStopClick: () -> Unit,
    onTabCountClick: () -> Unit,
    onMenuClick: () -> Unit,
    onQuickNewTab: () -> Unit,
    onQuickNewPrivateTab: () -> Unit,
    onQuickDuplicateTab: () -> Unit,
    onQuickTogglePinTab: () -> Unit,
    onQuickToggleMuteTab: () -> Unit,
    onQuickCloseCurrentTab: () -> Unit,
    onQuickCloseAllTabs: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (!isEditing && hasPageUrl) {
            if (isDesktopMode || zoomPercent != 100) {
                val badgeLabel = buildString {
                    if (isDesktopMode) append("PC")
                    if (zoomPercent != 100) {
                        if (isNotEmpty()) append("·")
                        append("$zoomPercent%")
                    }
                }
                Box(
                    modifier = Modifier
                        .padding(end = 4.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.16f))
                        .clickable { onModeBadgeClick() }
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = badgeLabel,
                        color = MaterialTheme.colorScheme.primary,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }

            if (isReaderEligible || isReaderActive) {
                Box(
                    modifier = Modifier
                        .size(width = 36.dp, height = 44.dp)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = onReaderClick,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .clip(CircleShape)
                            .background(
                                if (isReaderActive) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
                                else Color.Transparent,
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painter = uhIconPainter(id = R.drawable.uh_ic_reader_mode_24),
                            contentDescription = if (isReaderActive) "Exit Reader Mode" else "Enter Reader Mode",
                            tint = if (isReaderActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }

            IconButton(
                onClick = onReloadStopClick,
                modifier = Modifier.size(width = 36.dp, height = 48.dp),
            ) {
                Icon(
                    painter = uhIconPainter(id = if (isLoading) R.drawable.uh_ic_close_24 else UhIconId.UH_IC_RELOAD_24),
                    contentDescription = if (isLoading) "Stop" else "Reload",
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(18.dp),
                )
            }
        }

        if (!isEditing) {
            UhAddressBarTabBadge(
                tabCount = tabCount,
                isEditing = isEditing,
                hasPageUrl = hasPageUrl,
                isPrivate = isPrivate,
                isCurrentTabPinned = isCurrentTabPinned,
                isCurrentTabMuted = isCurrentTabMuted,
                onTabCountClick = onTabCountClick,
                onQuickNewTab = onQuickNewTab,
                onQuickNewPrivateTab = onQuickNewPrivateTab,
                onQuickDuplicateTab = onQuickDuplicateTab,
                onQuickTogglePinTab = onQuickTogglePinTab,
                onQuickToggleMuteTab = onQuickToggleMuteTab,
                onQuickCloseCurrentTab = onQuickCloseCurrentTab,
                onQuickCloseAllTabs = onQuickCloseAllTabs,
            )

            IconButton(onClick = onMenuClick, modifier = Modifier.size(width = 40.dp, height = 48.dp)) {
                Icon(
                    painter = uhIconPainter(id = UhIconId.IC_MENU),
                    contentDescription = "Menu",
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

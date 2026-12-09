package app.harvester.companion.browser.toolbar

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.harvester.companion.R

/**
 * Tab count badge with long-press quick actions menu extracted from [UHAddressBar].
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun UhAddressBarTabBadge(
    tabCount: Int,
    isEditing: Boolean,
    hasPageUrl: Boolean,
    isPrivate: Boolean,
    isCurrentTabPinned: Boolean,
    isCurrentTabMuted: Boolean,
    onTabCountClick: () -> Unit,
    onQuickNewTab: () -> Unit,
    onQuickNewPrivateTab: () -> Unit,
    onQuickDuplicateTab: () -> Unit,
    onQuickTogglePinTab: () -> Unit,
    onQuickToggleMuteTab: () -> Unit,
    onQuickCloseCurrentTab: () -> Unit,
    onQuickCloseAllTabs: () -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    var showTabQuickMenu by remember { mutableStateOf(false) }
    val tabBadgeColor = MaterialTheme.colorScheme.onSurface

    Box {
        Box(
            modifier = Modifier
                .padding(horizontal = 4.dp)
                .size(23.dp)
                .clip(RoundedCornerShape(7.dp))
                .border(1.8.dp, tabBadgeColor, RoundedCornerShape(7.dp))
                .combinedClickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onTabCountClick,
                    onLongClick = {
                        if (!isEditing) {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            showTabQuickMenu = true
                        }
                    }
                ),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = if (tabCount > 99) "∞" else "$tabCount",
                color = tabBadgeColor,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold
            )
        }

        DropdownMenu(
            expanded = showTabQuickMenu,
            onDismissRequest = { showTabQuickMenu = false },
            containerColor = MaterialTheme.colorScheme.background,
            shape = RoundedCornerShape(16.dp)
        ) {
            DropdownMenuItem(
                text = { Text("New tab", fontSize = 14.sp, fontWeight = FontWeight.Medium) },
                leadingIcon = {
                    Icon(
                        painter = painterResource(id = R.drawable.uh_ic_plus_24),
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                },
                onClick = {
                    showTabQuickMenu = false
                    onQuickNewTab()
                }
            )
            DropdownMenuItem(
                text = { Text("New private tab", fontSize = 14.sp, fontWeight = FontWeight.Medium) },
                leadingIcon = {
                    Icon(
                        painter = painterResource(id = R.drawable.uh_ic_private_vibe_24),
                        contentDescription = null,
                        tint = Color(0xFFA78BFA),
                        modifier = Modifier.size(18.dp)
                    )
                },
                onClick = {
                    showTabQuickMenu = false
                    onQuickNewPrivateTab()
                }
            )
            if (hasPageUrl) {
                DropdownMenuItem(
                    text = { Text("Duplicate tab", fontSize = 14.sp, fontWeight = FontWeight.Medium) },
                    leadingIcon = {
                        Icon(
                            painter = painterResource(id = R.drawable.uh_ic_copy_24),
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    onClick = {
                        showTabQuickMenu = false
                        onQuickDuplicateTab()
                    }
                )
            }
            if (!isPrivate && tabCount > 0) {
                DropdownMenuItem(
                    text = {
                        Text(
                            text = if (isCurrentTabPinned) "Unpin tab" else "Pin tab",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium
                        )
                    },
                    leadingIcon = {
                        Icon(
                            painter = painterResource(id = R.drawable.uh_ic_pin_24),
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    onClick = {
                        showTabQuickMenu = false
                        onQuickTogglePinTab()
                    }
                )
            }
            if (hasPageUrl) {
                DropdownMenuItem(
                    text = {
                        Text(
                            text = if (isCurrentTabMuted) "Unmute tab" else "Mute tab",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium
                        )
                    },
                    leadingIcon = {
                        Icon(
                            painter = painterResource(
                                id = if (isCurrentTabMuted) R.drawable.uh_ic_volume_on_24 else R.drawable.uh_ic_volume_off_24
                            ),
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    onClick = {
                        showTabQuickMenu = false
                        onQuickToggleMuteTab()
                    }
                )
            }
            if (tabCount > 0) {
                HorizontalDivider(modifier = Modifier.padding(vertical = 3.dp))
                DropdownMenuItem(
                    text = { Text("Close current tab", fontSize = 14.sp, fontWeight = FontWeight.Medium) },
                    leadingIcon = {
                        Icon(
                            painter = painterResource(id = R.drawable.uh_ic_close_24),
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    onClick = {
                        showTabQuickMenu = false
                        onQuickCloseCurrentTab()
                    }
                )
                DropdownMenuItem(
                    text = {
                        Text(
                            text = if (isPrivate) "Close all private tabs" else "Close all tabs",
                            color = MaterialTheme.colorScheme.error,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    },
                    leadingIcon = {
                        Icon(
                            painter = painterResource(id = R.drawable.uh_ic_delete_24),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    onClick = {
                        showTabQuickMenu = false
                        onQuickCloseAllTabs()
                    }
                )
            }
        }
    }
}

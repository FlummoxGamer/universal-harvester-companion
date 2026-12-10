package app.harvester.companion.browser.tabs

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import app.harvester.companion.theme.uhIconPainter
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.harvester.companion.R
import mozilla.components.browser.state.state.TabSessionState
import app.harvester.companion.theme.UhIconId

@Composable
internal fun PrivateLockGate(
    privateTabCount: Int,
    palette: TabsTrayPalette,
    onUnlock: () -> Unit,
    onCloseAllPrivate: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 28.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(72.dp)
                    .clip(CircleShape)
                    .background(PrivateAccentStrongColor.copy(alpha = 0.22f))
                    .border(1.2.dp, PrivateAccentColor.copy(alpha = 0.45f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painter = uhIconPainter(id = R.drawable.uh_ic_private_vibe_24),
                    contentDescription = null,
                    tint = PrivateAccentColor,
                    modifier = Modifier.size(34.dp)
                )
            }
            Text(
                text = "Private Tabs Locked",
                color = palette.onSurface,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = if (privateTabCount > 0) {
                    "$privateTabCount private ${if (privateTabCount == 1) "tab is" else "tabs are"} protected. Verify your identity to continue."
                } else {
                    "Verify your identity to access Private Browsing."
                },
                color = palette.onSurfaceSubtle,
                fontSize = 13.sp,
                lineHeight = 19.sp,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(6.dp))
            Button(
                onClick = onUnlock,
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = PrivateAccentStrongColor,
                    contentColor = Color.White
                ),
                contentPadding = PaddingValues(horizontal = 28.dp, vertical = 12.dp)
            ) {
                Text("Unlock Private Tabs", fontSize = 14.sp, fontWeight = FontWeight.Bold)
            }
            if (privateTabCount > 0) {
                TextButton(onClick = onCloseAllPrivate) {
                    Text(
                        text = "Close all private tabs",
                        color = Color(0xFFF87171),
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}

@Composable
internal fun EmptyTabsState(
    isPrivate: Boolean,
    isSearchActive: Boolean,
    palette: TabsTrayPalette
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 32.dp, vertical = 24.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(70.dp)
                    .clip(CircleShape)
                    .background(
                        if (isPrivate) PrivateAccentStrongColor.copy(alpha = 0.22f)
                        else palette.accent.copy(alpha = 0.14f)
                    )
                    .border(
                        width = 1.dp,
                        color = if (isPrivate) PrivateAccentColor.copy(alpha = 0.42f) else palette.subtleBorder,
                        shape = CircleShape
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painter = uhIconPainter(
                        id = if (isPrivate) R.drawable.uh_ic_private_vibe_24 else UhIconId.UH_IC_TAB_MODERN_24
                    ),
                    contentDescription = null,
                    tint = palette.accent,
                    modifier = Modifier.size(32.dp)
                )
            }
            Text(
                text = when {
                    isSearchActive -> "No Matching Tabs"
                    isPrivate -> "No Private Tabs"
                    else -> "No Open Tabs"
                },
                color = palette.onSurface,
                fontSize = 19.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = when {
                    isSearchActive -> "Try a different search keyword."
                    isPrivate -> "Tap + below to open a private tab. Cookies, cache, and history stay isolated."
                    else -> "Tap + below to open a tab. Hold and drag over another tab or group to organize."
                },
                color = palette.onSurfaceSubtle,
                fontSize = 13.sp,
                lineHeight = 19.sp,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
internal fun PinnedTabsStrip(
    pinnedTabs: List<TabSessionState>,
    selectedTabId: String?,
    mutedIdSet: Set<String>,
    palette: TabsTrayPalette,
    pinnedRowState: androidx.compose.foundation.lazy.LazyListState = androidx.compose.foundation.lazy.rememberLazyListState(),
    onSelect: (String) -> Unit,
    onUnpin: (TabSessionState) -> Unit,
    onClose: (String) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 4.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = "PINNED",
            color = palette.onSurfaceSubtle,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.9.sp,
            modifier = Modifier.padding(horizontal = 4.dp)
        )
        LazyRow(
            state = pinnedRowState,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(pinnedTabs, key = { it.id }) { tab ->
                val isSelected = tab.id == selectedTabId
                val host = remember(tab.content.url) { extractHostLabel(tab.content.url) }
                val label = tab.content.title.ifBlank { host.ifBlank { "Tab" } }

                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = if (isSelected) palette.accent.copy(alpha = if (palette.isDark) 0.22f else 0.14f) else palette.cardBg,
                    modifier = Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .border(
                            width = if (isSelected) 1.8.dp else 0.8.dp,
                            color = if (isSelected) palette.accent else palette.subtleBorder,
                            shape = RoundedCornerShape(14.dp)
                        )
                        .clickable { onSelect(tab.id) }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        TabFaviconBox(tab = tab, accentColor = palette.accent, sizeDp = 18)
                        Text(
                            text = label,
                            color = palette.onSurface,
                            fontSize = 12.sp,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.SemiBold,
                            maxLines = 1
                        )
                        if (tab.id in mutedIdSet) {
                            Icon(
                                painter = uhIconPainter(id = UhIconId.UH_IC_VOLUME_OFF_24),
                                contentDescription = "Muted",
                                tint = palette.onSurfaceSubtle,
                                modifier = Modifier.size(13.dp)
                            )
                        }
                        Icon(
                            painter = uhIconPainter(id = R.drawable.uh_ic_close_24),
                            contentDescription = "Close pinned tab",
                            tint = palette.onSurfaceSubtle,
                            modifier = Modifier
                                .size(14.dp)
                                .clip(CircleShape)
                                .clickable {
                                    onUnpin(tab)
                                    onClose(tab.id)
                                }
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun InactiveTabsAccordion(
    inactiveTabs: List<TabSessionState>,
    expanded: Boolean,
    palette: TabsTrayPalette,
    onToggleExpand: () -> Unit,
    onSelectTab: (String) -> Unit,
    onCloseTab: (String) -> Unit,
    onCloseAllInactive: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = palette.cardBg,
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 6.dp)
            .border(0.8.dp, palette.subtleBorder, RoundedCornerShape(18.dp))
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggleExpand)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    painter = uhIconPainter(id = UhIconId.UH_IC_SLEEP_MOON_24),
                    contentDescription = null,
                    tint = palette.onSurfaceSubtle,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = "Inactive Tabs (${inactiveTabs.size})",
                    color = palette.onSurface,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = onCloseAllInactive) {
                    Text(
                        text = "Close all",
                        color = MaterialTheme.colorScheme.error,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 10.dp, end = 10.dp, bottom = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    inactiveTabs.forEach { tab ->
                        val host = remember(tab.content.url) { extractHostLabel(tab.content.url) }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(palette.previewBg)
                                .clickable { onSelectTab(tab.id) }
                                .padding(horizontal = 10.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TabFaviconBox(tab = tab, accentColor = palette.accent, sizeDp = 22)
                            Spacer(modifier = Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = tab.content.title.ifBlank { host.ifBlank { "Tab" } },
                                    color = palette.onSurface,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1
                                )
                                if (host.isNotBlank()) {
                                    Text(
                                        text = host,
                                        color = palette.onSurfaceSubtle,
                                        fontSize = 11.sp,
                                        maxLines = 1
                                    )
                                }
                            }
                            Icon(
                                painter = uhIconPainter(id = R.drawable.uh_ic_close_24),
                                contentDescription = "Close inactive tab",
                                tint = palette.onSurfaceSubtle,
                                modifier = Modifier
                                    .size(18.dp)
                                    .clip(CircleShape)
                                    .clickable { onCloseTab(tab.id) }
                            )
                        }
                    }
                }
            }
        }
    }
}

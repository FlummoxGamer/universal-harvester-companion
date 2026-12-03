package app.harvester.companion.browser.menu

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.harvester.companion.R
import app.harvester.companion.settings.addons.InstalledExtensionItem
import mozilla.components.browser.state.state.WebExtensionState
import mozilla.components.concept.engine.webextension.Action
import mozilla.components.concept.engine.webextension.WebExtension

internal data class ExtensionSheetEntry(
    val id: String,
    val name: String,
    val enabled: Boolean,
    val allowedInPrivateBrowsing: Boolean,
    val action: Action?,
    val meta: InstalledExtensionItem?,
)

internal fun resolveMergedAction(
    globalState: WebExtensionState,
    tabState: WebExtensionState?,
): Action? {
    val mergedBrowserAction = globalState.browserAction?.copyWithOverride(tabState?.browserAction)
        ?: tabState?.browserAction
    if (mergedBrowserAction != null) return mergedBrowserAction

    return globalState.pageAction?.copyWithOverride(tabState?.pageAction)
        ?: tabState?.pageAction
}

@Composable
internal fun ExtensionsListPage(
    entries: List<ExtensionSheetEntry>,
    isPrivateTab: Boolean,
    onRunPopupOrOpenDetails: (ExtensionSheetEntry) -> Unit,
    onOpenDetails: (ExtensionSheetEntry) -> Unit,
    onToggleEnabled: (ExtensionSheetEntry, Boolean) -> Unit,
    onOpenManager: () -> Unit,
) {
    val activeCount = entries.count { it.enabled && (!isPrivateTab || it.allowedInPrivateBrowsing) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp)
            .padding(bottom = 24.dp)
            .navigationBarsPadding()
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Extensions",
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = if (isPrivateTab) {
                        "$activeCount active in Private Browsing · ${entries.size} installed"
                    } else {
                        "$activeCount active · ${entries.size} installed"
                    },
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 12.sp
                )
            }

            FilledTonalButton(
                onClick = onOpenManager,
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Icon(
                    painter = painterResource(id = R.drawable.uh_ic_plus_24),
                    contentDescription = null,
                    modifier = Modifier.size(15.dp)
                )
                Spacer(modifier = Modifier.width(5.dp))
                Text("Add / Manage", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        if (entries.isEmpty()) {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 26.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        painter = painterResource(id = R.drawable.fx_ic_extensions_24),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(30.dp)
                    )
                    Text(
                        text = "No extensions installed",
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "Install extensions from the Extensions Manager to customize browsing.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 12.sp
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Button(
                        onClick = onOpenManager,
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("Open Extensions Manager", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        } else {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(bottom = 6.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 430.dp)
            ) {
                items(entries, key = { it.id }) { entry ->
                    BrowserExtensionUnifiedRow(
                        entry = entry,
                        isPrivateTab = isPrivateTab,
                        onRowClick = { onRunPopupOrOpenDetails(entry) },
                        onDetailsClick = { onOpenDetails(entry) },
                        onToggleEnabled = { checked -> onToggleEnabled(entry, checked) },
                    )
                }
            }
        }
    }
}

@Composable
private fun BrowserExtensionUnifiedRow(
    entry: ExtensionSheetEntry,
    isPrivateTab: Boolean,
    onRowClick: () -> Unit,
    onDetailsClick: () -> Unit,
    onToggleEnabled: (Boolean) -> Unit,
) {
    val action = entry.action
    val badgeText = if (entry.enabled) action?.badgeText?.trim().orEmpty() else ""
    val hasPopupAction = entry.enabled &&
        (!isPrivateTab || entry.allowedInPrivateBrowsing) &&
        action != null &&
        action.enabled != false

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onRowClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ExtensionSheetIcon(
                id = entry.id,
                name = entry.name,
                action = action,
                extensionRef = entry.meta?.extensionRef,
                enabled = entry.enabled,
            )

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = entry.name,
                        color = if (entry.enabled) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )

                    if (badgeText.isNotEmpty()) {
                        val badgeBg = action?.badgeBackgroundColor?.let { Color(it) }
                            ?: MaterialTheme.colorScheme.primary
                        val badgeFg = action?.badgeTextColor?.let { Color(it) }
                            ?: MaterialTheme.colorScheme.onPrimary
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(badgeBg)
                                .padding(horizontal = 6.dp, vertical = 1.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = badgeText.take(6),
                                color = badgeFg,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1
                            )
                        }
                    }

                    if (entry.meta?.updateInfo != null) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.16f))
                                .padding(horizontal = 5.dp, vertical = 1.dp)
                        ) {
                            Text(
                                text = "Update",
                                color = MaterialTheme.colorScheme.primary,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }

                val subtitle = when {
                    !entry.enabled -> "Disabled · Tap for settings"
                    isPrivateTab && !entry.allowedInPrivateBrowsing -> "Blocked in Private Browsing · Tap to allow"
                    hasPopupAction && action != null -> action.title?.takeIf {
                        it.isNotBlank() && !it.equals(entry.name, ignoreCase = true)
                    } ?: "Tap to open popup"
                    !entry.meta?.optionsPageUrl.isNullOrBlank() -> "Active · Tap for settings"
                    else -> "Active"
                }

                Text(
                    text = subtitle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (entry.meta != null) {
                Switch(
                    checked = entry.enabled,
                    onCheckedChange = onToggleEnabled,
                    modifier = Modifier.scale(0.80f),
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = MaterialTheme.colorScheme.background,
                        checkedTrackColor = MaterialTheme.colorScheme.primary
                    )
                )
            }

            IconButton(
                onClick = onDetailsClick,
                modifier = Modifier.size(34.dp)
            ) {
                Icon(
                    painter = painterResource(id = R.drawable.fx_ic_chevron_right_24),
                    contentDescription = "Extension details",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
internal fun ExtensionSheetIcon(
    id: String,
    name: String,
    action: Action?,
    extensionRef: WebExtension?,
    enabled: Boolean,
) {
    val iconBitmap by produceState<Bitmap?>(initialValue = null, key1 = id, key2 = action?.loadIcon, key3 = extensionRef) {
        value = try {
            action?.loadIcon?.invoke(96) ?: extensionRef?.loadIcon(96)
        } catch (_: Exception) {
            null
        }
    }

    Box(
        modifier = Modifier
            .size(38.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.background),
        contentAlignment = Alignment.Center
    ) {
        val bmp = iconBitmap
        if (bmp != null && !bmp.isRecycled) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = name,
                contentScale = ContentScale.Crop,
                alpha = if (enabled) 1f else 0.45f,
                modifier = Modifier
                    .size(32.dp)
                    .clip(RoundedCornerShape(8.dp))
            )
        } else {
            Icon(
                painter = painterResource(id = R.drawable.fx_ic_extensions_24),
                contentDescription = name,
                tint = if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

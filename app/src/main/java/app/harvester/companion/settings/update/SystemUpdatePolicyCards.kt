package app.harvester.companion.settings.update

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import app.harvester.companion.theme.uhIconPainter
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.harvester.companion.settings.components.SettingsSwitchItem
import app.harvester.companion.settings.components.UhSettingsCardGroup
import app.harvester.companion.settings.components.UhSettingsDivider
import app.harvester.companion.update.ReleaseHistoryItem
import app.harvester.companion.update.UpdateChannel
import app.harvester.companion.update.UpdateDownloadState
import app.harvester.companion.update.UpdateNetworkPolicy
import app.harvester.companion.theme.UhIconId

@Composable
internal fun ChannelAndAutomationCard(
    channel: UpdateChannel,
    autoCheck: Boolean,
    autoDownload: Boolean,
    autoInstall: Boolean,
    canSilentInstall: Boolean,
    networkPolicy: UpdateNetworkPolicy,
    onSelectChannel: (UpdateChannel) -> Unit,
    onToggleAutoCheck: (Boolean) -> Unit,
    onToggleAutoDownload: (Boolean) -> Unit,
    onToggleAutoInstall: (Boolean) -> Unit,
    onSelectPolicy: (UpdateNetworkPolicy) -> Unit,
) {
    val autoInstallSubtitle = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && canSilentInstall ->
            "Installs verified updates automatically in the background without prompts"
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            "Installs silently on Android 12+ once updated through UH Browser"
        else ->
            "Opens the native system update prompt automatically after download"
    }

    UhSettingsCardGroup {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
            Text(
                text = "Update Channel",
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
            )
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                UpdateChannel.entries.forEach { option ->
                    SegmentedChoiceChip(
                        label = option.label,
                        selected = option == channel,
                        onClick = { onSelectChannel(option) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("update_channel_${option.id}"),
                    )
                }
            }
        }
        UhSettingsDivider()
        SettingsSwitchItem(
            title = "Check for updates on launch",
            subtitle = "Checks automatically when you open UH Browser",
            checked = autoCheck,
            iconRes = UhIconId.UH_IC_RELOAD_24,
            insideCard = true,
            onCheckedChange = onToggleAutoCheck,
        )
        UhSettingsDivider()
        SettingsSwitchItem(
            title = "Auto-download updates",
            subtitle = "Downloads verified updates automatically in the background",
            checked = autoDownload,
            iconRes = UhIconId.UH_IC_DOWNLOADS_24,
            insideCard = true,
            onCheckedChange = onToggleAutoDownload,
        )
        UhSettingsDivider()
        SettingsSwitchItem(
            title = "Auto-install updates",
            subtitle = autoInstallSubtitle,
            checked = autoInstall,
            iconRes = UhIconId.UH_IC_SHIELD_CHECKMARK_24,
            insideCard = true,
            onCheckedChange = onToggleAutoInstall,
        )
        UhSettingsDivider()
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
            Text(
                text = "Download Network Policy",
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = networkPolicy.summary,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 12.sp,
            )
            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                UpdateNetworkPolicy.entries.forEach { option ->
                    val label = when (option) {
                        UpdateNetworkPolicy.ANY -> "Any"
                        UpdateNetworkPolicy.WIFI_ONLY -> "Wi-Fi"
                        UpdateNetworkPolicy.MOBILE_DATA -> "Data"
                    }
                    SegmentedChoiceChip(
                        label = label,
                        selected = option == networkPolicy,
                        onClick = { onSelectPolicy(option) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("update_policy_${option.id}"),
                    )
                }
            }
        }
    }
}

@Composable
private fun SegmentedChoiceChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val bg = if (selected) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceContainerHighest
    }
    val fg = if (selected) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    Box(
        modifier = modifier
            .heightIn(min = 42.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(bg)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = fg,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun SecurityAndIntegrityCard(
    installedFingerprint: String,
    downloadState: UpdateDownloadState,
) {
    val integrityStatus = when (downloadState) {
        is UpdateDownloadState.ReadyToInstall -> "Verified"
        is UpdateDownloadState.Patching -> "Applying Smart Delta…"
        is UpdateDownloadState.Verifying -> "Verifying…"
        else -> "Automatic"
    }

    UhSettingsCardGroup {
        DetailKeyValueRow("Package Integrity", integrityStatus)
        if (installedFingerprint.isNotBlank()) {
            UhSettingsDivider()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Signing Certificate",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(end = 12.dp),
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    UpdateBadgePill(
                        label = "Verified",
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                    Text(
                        text = formatShortFingerprint(installedFingerprint),
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
internal fun ReleaseHistorySection(
    channel: UpdateChannel,
    releases: List<ReleaseHistoryItem>,
    onSelectRelease: (ReleaseHistoryItem) -> Unit,
) {
    UhSettingsCardGroup {
        if (releases.isEmpty()) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = "No ${channel.label} releases loaded yet",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 13.sp,
                )
            }
        } else {
            releases.forEachIndexed { idx, rel ->
                if (idx > 0) UhSettingsDivider()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onSelectRelease(rel) }
                        .padding(horizontal = 16.dp, vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "v${rel.versionName.ifBlank { rel.tagName }}",
                                color = MaterialTheme.colorScheme.onSurface,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            UpdateChannelChip(
                                channel = if (rel.isPrerelease) UpdateChannel.DEV else UpdateChannel.STABLE,
                            )
                        }
                        Spacer(modifier = Modifier.height(3.dp))
                        val meta = listOfNotNull(
                            if (rel.versionCode > 0) "Build ${rel.versionCode}" else null,
                            rel.publishedAt.takeIf { it.isNotBlank() },
                        ).joinToString(" • ")
                        if (meta.isNotBlank()) {
                            Text(
                                text = meta,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 12.sp,
                            )
                        }
                    }
                    Icon(
                        painter = uhIconPainter(UhIconId.UH_IC_CHEVRON_RIGHT_24),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

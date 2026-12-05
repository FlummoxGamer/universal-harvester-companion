package app.harvester.companion.settings.update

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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.harvester.companion.R
import app.harvester.companion.settings.components.SettingsRow
import app.harvester.companion.settings.components.SettingsSwitchItem
import app.harvester.companion.settings.components.UhSettingsCardGroup
import app.harvester.companion.settings.components.UhSettingsDivider
import app.harvester.companion.update.ApkVerificationResult
import app.harvester.companion.update.ReleaseHistoryItem
import app.harvester.companion.update.UpdateChannel
import app.harvester.companion.update.UpdateNetworkPolicy

@Composable
internal fun ChannelAndAutomationCard(
    channel: UpdateChannel,
    autoCheck: Boolean,
    autoDownload: Boolean,
    networkPolicy: UpdateNetworkPolicy,
    onSelectChannel: (UpdateChannel) -> Unit,
    onToggleAutoCheck: (Boolean) -> Unit,
    onToggleAutoDownload: (Boolean) -> Unit,
    onSelectPolicy: (UpdateNetworkPolicy) -> Unit,
) {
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
            title = "Auto-check on launch",
            subtitle = "Check for new releases every time app opens",
            checked = autoCheck,
            iconRes = R.drawable.uh_ic_reload_24,
            insideCard = true,
            onCheckedChange = onToggleAutoCheck,
        )
        UhSettingsDivider()
        SettingsSwitchItem(
            title = "Auto-download updates",
            subtitle = "Stage updates automatically (pauses on low battery)",
            checked = autoDownload,
            iconRes = R.drawable.fx_ic_downloads_24,
            insideCard = true,
            onCheckedChange = onToggleAutoDownload,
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
    val bg = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant
    val fg = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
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
internal fun IntegrityAndStorageCard(
    cacheSizeBytes: Long,
    verificationResult: ApkVerificationResult?,
    onVerifyApk: () -> Unit,
    onClearCache: () -> Unit,
) {
    val context = LocalContext.current
    val cacheLabel = if (cacheSizeBytes <= 0L) "Empty" else formatUpdateBytes(context, cacheSizeBytes)

    UhSettingsCardGroup {
        SettingsRow(
            title = "Verify Cached APK",
            subtitle = when {
                verificationResult == null -> "Validate SHA-256 hash and signing certificate"
                verificationResult.isValid -> "Verified • SHA-256 ${verificationResult.sha256Hex.take(12)}…"
                else -> verificationResult.errorReason ?: "Verification failed"
            },
            iconRes = R.drawable.uh_ic_shield_checkmark_24,
            insideCard = true,
            onClick = onVerifyApk,
        )
        UhSettingsDivider()
        SettingsRow(
            title = "Clear Update Cache",
            subtitle = "Cached files: $cacheLabel",
            iconRes = R.drawable.fx_ic_delete_24,
            insideCard = true,
            onClick = onClearCache,
        )
    }
}

@Composable
internal fun ReleaseHistorySection(
    releases: List<ReleaseHistoryItem>,
    onSelectRelease: (ReleaseHistoryItem) -> Unit,
) {
    UhSettingsCardGroup {
        if (releases.isEmpty()) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = "No release history loaded yet",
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
                        painter = painterResource(R.drawable.fx_ic_chevron_right_24),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

package app.harvester.companion.settings.update

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.harvester.companion.BuildConfig
import app.harvester.companion.R
import app.harvester.companion.settings.components.UhSettingsCardGroup
import app.harvester.companion.settings.components.UhSettingsDivider
import app.harvester.companion.update.UpdateChannel
import app.harvester.companion.update.UpdateDownloadState
import app.harvester.companion.update.UpdateManifestInfo
import app.harvester.companion.update.UpdateMirrorResolver

@Composable
internal fun HeroUpdateStatusCard(
    manifest: UpdateManifestInfo?,
    downloadState: UpdateDownloadState,
    channel: UpdateChannel,
    lastCheckedMs: Long,
    onCheckNow: () -> Unit,
    onStartDownload: (UpdateManifestInfo) -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onCancel: () -> Unit,
    onInstallReady: (UpdateDownloadState.ReadyToInstall) -> Unit,
) {
    val context = LocalContext.current
    val appIcon = rememberAppIconBitmap()
    val hasUpdate = manifest != null && manifest.versionCode > BuildConfig.VERSION_CODE
    val isCrossChannel = channel != UpdateMirrorResolver.defaultChannel()

    val heroBrush = Brush.verticalGradient(
        colors = listOf(
            MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
            MaterialTheme.colorScheme.surface,
        ),
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(heroBrush)
            .padding(18.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (appIcon != null) {
                Image(
                    bitmap = appIcon,
                    contentDescription = context.getString(R.string.app_name),
                    modifier = Modifier
                        .size(52.dp)
                        .clip(RoundedCornerShape(15.dp)),
                )
                Spacer(modifier = Modifier.width(14.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                val headline = when (downloadState) {
                    is UpdateDownloadState.Checking -> "Checking for Updates…"
                    is UpdateDownloadState.Downloading -> "Downloading v${downloadState.versionName}"
                    is UpdateDownloadState.Paused -> "Update Paused"
                    is UpdateDownloadState.Verifying -> "Verifying Package…"
                    is UpdateDownloadState.ReadyToInstall -> "Ready to Install v${downloadState.versionName}"
                    is UpdateDownloadState.Installing -> "Installing Update…"
                    is UpdateDownloadState.Error -> "Update Check Issue"
                    is UpdateDownloadState.UpToDate -> if (hasUpdate) "Update Available" else "System Is Up to Date"
                    UpdateDownloadState.Idle -> if (hasUpdate) "Update Available" else "v${BuildConfig.VERSION_NAME}"
                }
                Text(
                    text = headline,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(modifier = Modifier.height(3.dp))
                val sub = when {
                    downloadState is UpdateDownloadState.Error -> downloadState.message
                    hasUpdate && manifest != null -> {
                        val sizeStr = if (manifest.apkSizeBytes > 0L) {
                            " • ${formatUpdateBytes(context, manifest.apkSizeBytes)}"
                        } else ""
                        "v${manifest.versionName} (Build ${manifest.versionCode})$sizeStr"
                    }
                    else -> "Installed v${BuildConfig.VERSION_NAME} • Checked ${formatRelativeTimestamp(lastCheckedMs)}"
                }
                Text(
                    text = sub,
                    color = if (downloadState is UpdateDownloadState.Error) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    fontSize = 13.sp,
                )
            }
            UpdateChannelChip(channel = channel)
        }

        if (isCrossChannel) {
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = "Channel differs from installed build. Updates on ${channel.label} install side-by-side.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 12.sp,
            )
        }

        when (downloadState) {
            is UpdateDownloadState.Checking -> {
                Spacer(modifier = Modifier.height(16.dp))
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(999.dp)),
                )
            }

            is UpdateDownloadState.Downloading -> {
                Spacer(modifier = Modifier.height(16.dp))
                val hasTotal = downloadState.totalBytes > 0L
                val frac = if (hasTotal) {
                    (downloadState.bytesDownloaded.toFloat() / downloadState.totalBytes.toFloat()).coerceIn(0f, 1f)
                } else 0f
                val animFrac by animateFloatAsState(targetValue = frac, animationSpec = spring(), label = "hero_dl")
                if (hasTotal) {
                    LinearProgressIndicator(
                        progress = { animFrac },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(7.dp)
                            .clip(RoundedCornerShape(999.dp)),
                    )
                } else {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(7.dp)
                            .clip(RoundedCornerShape(999.dp)),
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                val sizeStr = if (hasTotal) {
                    "${formatUpdateBytes(context, downloadState.bytesDownloaded)} / ${formatUpdateBytes(context, downloadState.totalBytes)}"
                } else {
                    formatUpdateBytes(context, downloadState.bytesDownloaded)
                }
                val stats = listOfNotNull(
                    if (hasTotal) "${(frac * 100).toInt()}%" else null,
                    sizeStr,
                    formatUpdateSpeed(context, downloadState.speedBps),
                    formatUpdateEta(downloadState.etaSeconds),
                    downloadState.mirrorLabel.takeIf { it.isNotBlank() },
                ).joinToString(" • ")
                Text(
                    text = stats,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
                Spacer(modifier = Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(
                        onClick = onPause,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("update_hero_pause_btn"),
                    ) {
                        Text("Pause")
                    }
                    OutlinedButton(
                        onClick = onCancel,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("update_hero_cancel_btn"),
                    ) {
                        Text("Cancel")
                    }
                }
            }

            is UpdateDownloadState.Paused -> {
                Spacer(modifier = Modifier.height(14.dp))
                Text(
                    text = downloadState.reason,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 12.sp,
                )
                Spacer(modifier = Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = onResume,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("update_hero_resume_btn"),
                    ) {
                        Text("Resume Download")
                    }
                    OutlinedButton(
                        onClick = onCancel,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("update_hero_cancel_btn"),
                    ) {
                        Text("Cancel")
                    }
                }
            }

            is UpdateDownloadState.Verifying -> {
                Spacer(modifier = Modifier.height(14.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    Text(
                        text = "Checking SHA-256 and signing certificate…",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 13.sp,
                    )
                }
            }

            is UpdateDownloadState.ReadyToInstall -> {
                Spacer(modifier = Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (downloadState.signatureVerified) {
                        UpdateBadgePill(
                            label = "Signature Verified",
                            containerColor = Color(0xFF10B981).copy(alpha = 0.16f),
                            contentColor = Color(0xFF10B981),
                        )
                    }
                    if (downloadState.sha256Verified) {
                        UpdateBadgePill(
                            label = "SHA-256 Verified",
                            containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                            contentColor = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                Spacer(modifier = Modifier.height(14.dp))
                Button(
                    onClick = { onInstallReady(downloadState) },
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 50.dp)
                        .testTag("update_hero_install_btn"),
                ) {
                    Text("Install Update Now", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                }
            }

            else -> {
                Spacer(modifier = Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (hasUpdate && manifest != null) {
                        Button(
                            onClick = { onStartDownload(manifest) },
                            shape = RoundedCornerShape(16.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("update_hero_download_btn"),
                        ) {
                            Text("Download & Install", fontWeight = FontWeight.SemiBold)
                        }
                        OutlinedButton(
                            onClick = onCheckNow,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("update_hero_recheck_btn"),
                        ) {
                            Text("Refresh")
                        }
                    } else {
                        Button(
                            onClick = onCheckNow,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("update_hero_check_btn"),
                        ) {
                            Text("Check for Updates", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun ExpandableChangelogCard(manifest: UpdateManifestInfo?) {
    var expanded by remember { mutableStateOf(true) }
    val titleVer = manifest?.let { "Release Notes • v${it.versionName}" } ?: "Release Notes"
    val body = manifest?.changelog?.takeIf { it.isNotBlank() }
        ?: "No changelog notes were published for this release yet."

    UhSettingsCardGroup {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expanded = !expanded }
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = titleVer,
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            Icon(
                painter = painterResource(R.drawable.ic_triangle_down),
                contentDescription = if (expanded) "Collapse changelog" else "Expand changelog",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .size(18.dp)
                    .rotate(if (expanded) 180f else 0f),
            )
        }
        AnimatedVisibility(visible = expanded) {
            Column(modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp)) {
                Text(
                    text = body,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                )
                if (!manifest?.builtAt.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Built: ${manifest?.builtAt}",
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                        fontSize = 11.sp,
                    )
                }
            }
        }
    }
}

@Composable
internal fun BuildDetailsCard(channel: UpdateChannel) {
    val buildFlavor = if (UpdateMirrorResolver.isFlavorDev()) "Dev" else "Stable"
    val buildType = if (BuildConfig.DEBUG) "Debug" else "Release"
    val engineVersion = remember { resolveBrowserEngineVersion() }
    val abi = remember { UpdateMirrorResolver.primaryAbi() }

    UhSettingsCardGroup {
        DetailKeyValueRow("Version", "${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE})")
        UhSettingsDivider()
        DetailKeyValueRow("Flavor & Build Type", "$buildFlavor • $buildType")
        UhSettingsDivider()
        DetailKeyValueRow("Active Channel", channel.label)
        UhSettingsDivider()
        DetailKeyValueRow("Device ABI", abi)
        UhSettingsDivider()
        DetailKeyValueRow("Browser Engine", engineVersion)
        UhSettingsDivider()
        DetailKeyValueRow("Package ID", BuildConfig.APPLICATION_ID)
    }
}

@Composable
private fun DetailKeyValueRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 13.sp,
            modifier = Modifier.padding(end = 12.dp),
        )
        Text(
            text = value,
            color = MaterialTheme.colorScheme.onSurface,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

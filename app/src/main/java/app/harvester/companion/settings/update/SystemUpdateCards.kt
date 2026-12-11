package app.harvester.companion.settings.update

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.harvester.companion.BuildConfig
import app.harvester.companion.R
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

    val surfaceColor = if (downloadState is UpdateDownloadState.Error) {
        MaterialTheme.colorScheme.errorContainer
    } else {
        MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val borderColor = when (downloadState) {
        is UpdateDownloadState.Error -> MaterialTheme.colorScheme.error.copy(alpha = 0.45f)
        is UpdateDownloadState.ReadyToInstall -> MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
        else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = surfaceColor,
        tonalElevation = 0.dp,
        border = BorderStroke(1.dp, borderColor),
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (appIcon != null) {
                    Image(
                        bitmap = appIcon,
                        contentDescription = context.getString(R.string.app_name),
                        modifier = Modifier
                            .size(54.dp)
                            .clip(RoundedCornerShape(16.dp)),
                    )
                    Spacer(modifier = Modifier.width(14.dp))
                }
                Column(modifier = Modifier.weight(1f)) {
                    val headline = when (downloadState) {
                        is UpdateDownloadState.Checking -> "Checking for Updates…"
                        is UpdateDownloadState.Downloading -> "Downloading v${downloadState.versionName}"
                        is UpdateDownloadState.Paused -> "Download Paused"
                        is UpdateDownloadState.Patching -> "Applying Smart Delta…"
                        is UpdateDownloadState.Verifying -> "Verifying Update…"
                        is UpdateDownloadState.Installing -> "Preparing Install…"
                        is UpdateDownloadState.ReadyToInstall -> "Ready to Install v${downloadState.versionName}"
                        is UpdateDownloadState.Error -> "Update Check Issue"
                        is UpdateDownloadState.UpToDate -> if (hasUpdate) "Update Available" else "Up to Date"
                        UpdateDownloadState.Idle -> if (hasUpdate) "Update Available" else "v${BuildConfig.VERSION_NAME}"
                    }
                    Text(
                        text = headline,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(modifier = Modifier.height(3.dp))
                    val sub = when {
                        downloadState is UpdateDownloadState.Error -> downloadState.message
                        hasUpdate -> {
                            val effectiveBytes = manifest.effectiveDownloadSizeBytes()
                            val sizeStr = if (effectiveBytes > 0L) {
                                " • ${formatUpdateBytes(context, effectiveBytes)}"
                            } else ""
                            "v${manifest.versionName}$sizeStr"
                        }
                        else -> "Installed v${BuildConfig.VERSION_NAME} • Checked ${formatRelativeTimestamp(lastCheckedMs)}"
                    }
                    Text(
                        text = sub,
                        color = if (downloadState is UpdateDownloadState.Error) {
                            MaterialTheme.colorScheme.onErrorContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        fontSize = 13.sp,
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                UpdateChannelChip(channel = channel)
            }

            if (hasUpdate && manifest.hasUsableDelta()) {
                Spacer(modifier = Modifier.height(10.dp))
                val savedBytes = manifest.deltaBytesSaved()
                val deltaSizeStr = formatUpdateBytes(context, manifest.effectiveDownloadSizeBytes())
                val deltaLabel = if (savedBytes > 0L) {
                    "Smart Delta • $deltaSizeStr (${formatUpdateBytes(context, savedBytes)} saved)"
                } else {
                    "Smart Delta • $deltaSizeStr"
                }
                UpdateBadgePill(
                    label = deltaLabel,
                    containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                    contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                )
            }

            if (isCrossChannel) {
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.secondaryContainer)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Switched to ${channel.label} channel. Updates on this channel install alongside your current app.",
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        fontSize = 12.sp,
                    )
                }
            }

            AnimatedContent(
                targetState = downloadState,
                transitionSpec = { fadeIn() togetherWith fadeOut() },
                contentKey = { state ->
                    when (state) {
                        is UpdateDownloadState.Checking -> "checking"
                        is UpdateDownloadState.Downloading -> "downloading"
                        is UpdateDownloadState.Paused -> "paused"
                        is UpdateDownloadState.Patching -> "patching"
                        is UpdateDownloadState.Verifying -> "verifying"
                        is UpdateDownloadState.Installing -> "installing"
                        is UpdateDownloadState.ReadyToInstall -> "ready"
                        else -> "idle_$hasUpdate"
                    }
                },
                label = "hero_update_body",
            ) { state ->
                Column(modifier = Modifier.fillMaxWidth()) {
                    when (state) {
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
                            val hasTotal = state.totalBytes > 0L
                            val frac = if (hasTotal) {
                                (state.bytesDownloaded.toFloat() / state.totalBytes.toFloat()).coerceIn(0f, 1f)
                            } else 0f
                            val animFrac by animateFloatAsState(
                                targetValue = frac,
                                animationSpec = spring(),
                                label = "hero_dl",
                            )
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
                                "${formatUpdateBytes(context, state.bytesDownloaded)} / ${formatUpdateBytes(context, state.totalBytes)}"
                            } else {
                                formatUpdateBytes(context, state.bytesDownloaded)
                            }
                            val stats = listOfNotNull(
                                if (state.isDelta) "Smart Delta" else null,
                                if (hasTotal) "${(frac * 100).toInt()}%" else null,
                                sizeStr,
                                formatUpdateSpeed(context, state.speedBps),
                                formatUpdateEta(state.etaSeconds),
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
                                text = state.reason,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 12.5.sp,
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

                        is UpdateDownloadState.Patching -> {
                            Spacer(modifier = Modifier.height(16.dp))
                            val animPatch by animateFloatAsState(
                                targetValue = state.progressFraction.coerceIn(0f, 1f),
                                animationSpec = spring(),
                                label = "hero_patch",
                            )
                            val pct = (state.progressFraction.coerceIn(0f, 1f) * 100f).toInt()
                            LinearProgressIndicator(
                                progress = { animPatch },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(7.dp)
                                    .clip(RoundedCornerShape(999.dp)),
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = "Reconstructing verified update package… $pct%",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }

                        is UpdateDownloadState.Verifying,
                        is UpdateDownloadState.Installing -> {
                            Spacer(modifier = Modifier.height(14.dp))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.2.dp)
                                val label = if (state is UpdateDownloadState.Installing) {
                                    "Preparing verified update for install…"
                                } else {
                                    "Verifying package integrity…"
                                }
                                Text(
                                    text = label,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontSize = 13.sp,
                                )
                            }
                        }

                        is UpdateDownloadState.ReadyToInstall -> {
                            Spacer(modifier = Modifier.height(12.dp))
                            if (state.signatureVerified || state.sha256Verified) {
                                UpdateBadgePill(
                                    label = "Verified Package",
                                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                )
                            }
                            Spacer(modifier = Modifier.height(14.dp))
                            Button(
                                onClick = { onInstallReady(state) },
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
                                if (hasUpdate) {
                                    Button(
                                        onClick = { onStartDownload(manifest) },
                                        shape = RoundedCornerShape(16.dp),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = MaterialTheme.colorScheme.primary,
                                        ),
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
        }
    }
}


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

    val surfaceColor = when (downloadState) {
        is UpdateDownloadState.Error -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.42f)
        is UpdateDownloadState.ReadyToInstall -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f)
        is UpdateDownloadState.Downloading,
        is UpdateDownloadState.Verifying,
        is UpdateDownloadState.Installing -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.34f)
        else -> MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val borderColor = when (downloadState) {
        is UpdateDownloadState.Error -> MaterialTheme.colorScheme.error.copy(alpha = 0.35f)
        is UpdateDownloadState.ReadyToInstall -> MaterialTheme.colorScheme.secondary.copy(alpha = 0.35f)
        else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = surfaceColor,
        tonalElevation = 2.dp,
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
                        is UpdateDownloadState.Verifying -> "Verifying Package…"
                        is UpdateDownloadState.Installing -> "Staging Update…"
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
                Spacer(modifier = Modifier.width(8.dp))
                UpdateChannelChip(channel = channel)
            }

            if (isCrossChannel) {
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.55f))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Channel differs from installed build. Updates on ${channel.label} install side-by-side.",
                        color = MaterialTheme.colorScheme.onTertiaryContainer,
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
                                if (hasTotal) "${(frac * 100).toInt()}%" else null,
                                sizeStr,
                                formatUpdateSpeed(context, state.speedBps),
                                formatUpdateEta(state.etaSeconds),
                                state.mirrorLabel.takeIf { it.isNotBlank() },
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

                        is UpdateDownloadState.Verifying,
                        is UpdateDownloadState.Installing -> {
                            Spacer(modifier = Modifier.height(14.dp))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.2.dp)
                                val label = if (state is UpdateDownloadState.Installing) {
                                    "Staging verified APK for automatic install…"
                                } else {
                                    "Verifying SHA-256 hash and signing certificate…"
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
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (state.signatureVerified) {
                                    UpdateBadgePill(
                                        label = "Signature Verified",
                                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                    )
                                }
                                if (state.sha256Verified) {
                                    UpdateBadgePill(
                                        label = "SHA-256 Verified",
                                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                    )
                                }
                            }
                            if (state.sha256Digest.isNotBlank()) {
                                Spacer(modifier = Modifier.height(8.dp))
                                Text(
                                    text = "SHA-256: ${state.sha256Digest.take(20)}…",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontSize = 11.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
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
                                if (hasUpdate && manifest != null) {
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


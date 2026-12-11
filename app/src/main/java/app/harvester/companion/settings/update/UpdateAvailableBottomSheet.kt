package app.harvester.companion.settings.update

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import app.harvester.companion.theme.uhIconPainter
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.harvester.companion.BuildConfig
import app.harvester.companion.R
import app.harvester.companion.browser.TrackBrowserBlockingOverlay
import app.harvester.companion.update.PackageInstallerStager
import app.harvester.companion.update.UpdateDownloadState
import app.harvester.companion.update.UpdateManifestInfo
import app.harvester.companion.update.UpdatePrefs
import app.harvester.companion.update.UpdateRepository
import java.io.File
import app.harvester.companion.theme.UhIconId

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun UpdateAvailableBottomSheet(
    manifest: UpdateManifestInfo,
    downloadState: UpdateDownloadState,
    onDismissLater: () -> Unit,
    onSkipVersion: () -> Unit,
) {
    TrackBrowserBlockingOverlay()
    val context = LocalContext.current
    val activity = context as? Activity
    val appIcon = rememberAppIconBitmap()
    val notifPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
        onResult = {},
    )
    fun maybeRequestUpdateNotifPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            UpdateRepository.needsNotificationPermissionPrompt(context)
        ) {
            UpdatePrefs.setPromptedNotificationPermission(context, true)
            notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    val effectiveState = when (downloadState) {
        is UpdateDownloadState.Downloading ->
            if (downloadState.versionCode == manifest.versionCode) downloadState else UpdateDownloadState.Idle
        is UpdateDownloadState.Paused ->
            if (downloadState.versionCode == manifest.versionCode) downloadState else UpdateDownloadState.Idle
        is UpdateDownloadState.Patching ->
            if (downloadState.versionCode == manifest.versionCode) downloadState else UpdateDownloadState.Idle
        is UpdateDownloadState.Verifying ->
            if (downloadState.versionCode == manifest.versionCode) downloadState else UpdateDownloadState.Idle
        is UpdateDownloadState.ReadyToInstall ->
            if (downloadState.versionCode == manifest.versionCode) downloadState else UpdateDownloadState.Idle
        else -> downloadState
    }

    val isCriticalStage = effectiveState is UpdateDownloadState.Patching ||
        effectiveState is UpdateDownloadState.Verifying ||
        effectiveState is UpdateDownloadState.Installing

    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { !isCriticalStage },
    )

    ModalBottomSheet(
        onDismissRequest = {
            if (!isCriticalStage) onDismissLater()
        },
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .navigationBarsPadding()
                .padding(bottom = 16.dp),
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
                            .size(48.dp)
                            .clip(RoundedCornerShape(14.dp)),
                    )
                    Spacer(modifier = Modifier.width(14.dp))
                }
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "System Update",
                            color = MaterialTheme.colorScheme.onSurface,
                            fontSize = 19.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        UpdateChannelChip(channel = manifest.channel)
                    }
                    Spacer(modifier = Modifier.height(2.dp))
                    val effectiveBytes = manifest.effectiveDownloadSizeBytes()
                    val sizeText = if (effectiveBytes > 0L) {
                        " • ${formatUpdateBytes(context, effectiveBytes)}"
                    } else ""
                    Text(
                        text = "v${BuildConfig.VERSION_NAME} → v${manifest.versionName}$sizeText",
                        color = MaterialTheme.colorScheme.primary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }

            if (manifest.hasUsableDelta()) {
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

            Spacer(modifier = Modifier.height(14.dp))

            ScrollableChangelogBox(
                rawNotes = manifest.changelog,
                minHeight = 72.dp,
                maxHeight = 260.dp,
                containerColor = MaterialTheme.colorScheme.surfaceContainer,
            )

            Spacer(modifier = Modifier.height(16.dp))

            AnimatedContent(
                targetState = effectiveState,
                transitionSpec = { fadeIn() togetherWith fadeOut() },
                contentKey = { state ->
                    when (state) {
                        is UpdateDownloadState.Downloading -> "dl"
                        is UpdateDownloadState.Paused -> "paused"
                        is UpdateDownloadState.Patching -> "patch"
                        is UpdateDownloadState.Verifying -> "verify"
                        is UpdateDownloadState.Installing -> "install"
                        is UpdateDownloadState.ReadyToInstall -> "ready"
                        is UpdateDownloadState.Error -> "err"
                        else -> "idle"
                    }
                },
                label = "sheet_primary_morph",
            ) { state ->
                when (state) {
                    is UpdateDownloadState.Downloading -> {
                        val hasTotal = state.totalBytes > 0L
                        val rawFrac = if (hasTotal) {
                            (state.bytesDownloaded.toFloat() / state.totalBytes.toFloat()).coerceIn(0f, 1f)
                        } else 0f
                        val animProgress by animateFloatAsState(
                            targetValue = rawFrac,
                            animationSpec = spring(),
                            label = "sheet_dl_progress",
                        )
                        val pct = (rawFrac * 100f).toInt()
                        val sizePart = if (hasTotal) {
                            "${formatUpdateBytes(context, state.bytesDownloaded)} / ${formatUpdateBytes(context, state.totalBytes)}"
                        } else {
                            formatUpdateBytes(context, state.bytesDownloaded)
                        }
                        val metaLine = listOfNotNull(
                            if (state.isDelta) "Smart Delta" else null,
                            if (hasTotal) "$pct%" else null,
                            sizePart,
                            formatUpdateSpeed(context, state.speedBps),
                            formatUpdateEta(state.etaSeconds),
                        ).joinToString(" • ")

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(18.dp))
                                .background(MaterialTheme.colorScheme.surface)
                                .padding(14.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = metaLine,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                IconButton(
                                    onClick = { UpdateRepository.pauseDownload(context) },
                                    modifier = Modifier
                                        .size(48.dp)
                                        .testTag("update_sheet_pause_btn"),
                                ) {
                                    Icon(
                                        painter = uhIconPainter(UhIconId.UH_IC_PAUSE_24),
                                        contentDescription = "Pause update download",
                                        tint = MaterialTheme.colorScheme.onSurface,
                                    )
                                }
                                IconButton(
                                    onClick = { UpdateRepository.cancelDownload(context) },
                                    modifier = Modifier
                                        .size(48.dp)
                                        .testTag("update_sheet_cancel_btn"),
                                ) {
                                    Icon(
                                        painter = uhIconPainter(UhIconId.UH_IC_CLOSE_24),
                                        contentDescription = "Cancel update download",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                            if (hasTotal) {
                                LinearProgressIndicator(
                                    progress = { animProgress },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(6.dp)
                                        .clip(RoundedCornerShape(999.dp)),
                                )
                            } else {
                                LinearProgressIndicator(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(6.dp)
                                        .clip(RoundedCornerShape(999.dp)),
                                )
                            }
                            Spacer(modifier = Modifier.height(10.dp))
                            OutlinedButton(
                                onClick = onDismissLater,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("update_sheet_background_btn"),
                            ) {
                                Text("Continue in Background")
                            }
                        }
                    }

                    is UpdateDownloadState.Paused -> {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(18.dp))
                                .background(MaterialTheme.colorScheme.surface)
                                .padding(14.dp),
                        ) {
                            Text(
                                text = state.reason,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 13.sp,
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Button(
                                    onClick = {
                                        maybeRequestUpdateNotifPermission()
                                        UpdateRepository.resumeDownload(context, ignoreNetworkPolicy = true)
                                    },
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("update_sheet_resume_btn"),
                                ) {
                                    Text("Resume Now")
                                }
                                OutlinedButton(
                                    onClick = { UpdateRepository.cancelDownload(context) },
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier.heightIn(min = 48.dp),
                                ) {
                                    Text("Cancel")
                                }
                            }
                        }
                    }

                    is UpdateDownloadState.Patching -> {
                        val animPatch by animateFloatAsState(
                            targetValue = state.progressFraction.coerceIn(0f, 1f),
                            animationSpec = spring(),
                            label = "sheet_patch_progress",
                        )
                        val pct = (state.progressFraction.coerceIn(0f, 1f) * 100f).toInt()
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(18.dp))
                                .background(MaterialTheme.colorScheme.surfaceContainer)
                                .padding(14.dp),
                        ) {
                            Text(
                                text = "Applying Smart Delta patch… $pct%",
                                color = MaterialTheme.colorScheme.onSurface,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            LinearProgressIndicator(
                                progress = { animPatch },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
                                    .clip(RoundedCornerShape(999.dp)),
                            )
                        }
                    }

                    is UpdateDownloadState.Verifying,
                    is UpdateDownloadState.Installing -> {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(18.dp))
                                .background(MaterialTheme.colorScheme.surfaceContainer)
                                .padding(14.dp),
                        ) {
                            Text(
                                text = if (state is UpdateDownloadState.Installing) {
                                    "Preparing verified update for install…"
                                } else {
                                    "Verifying update…"
                                },
                                color = MaterialTheme.colorScheme.onSurface,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            LinearProgressIndicator(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
                                    .clip(RoundedCornerShape(999.dp)),
                            )
                        }
                    }

                    is UpdateDownloadState.ReadyToInstall -> {
                        Button(
                            onClick = {
                                if (activity != null) {
                                    PackageInstallerStager.installOrPrompt(
                                        activity = activity,
                                        apkFile = File(state.apkPath),
                                        versionName = state.versionName,
                                    )
                                }
                            },
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 50.dp)
                                .testTag("update_sheet_install_btn"),
                        ) {
                            Text("Install Update Now", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }

                    else -> {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (state is UpdateDownloadState.Error) {
                                Text(
                                    text = state.message,
                                    color = MaterialTheme.colorScheme.error,
                                    fontSize = 12.sp,
                                )
                            }
                            Button(
                                onClick = {
                                    maybeRequestUpdateNotifPermission()
                                    UpdateRepository.startDownload(
                                        context = context,
                                        info = manifest,
                                        isAutoDownload = false,
                                        ignoreNetworkPolicy = true,
                                    )
                                },
                                shape = RoundedCornerShape(16.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 50.dp)
                                    .testTag("update_sheet_download_btn"),
                            ) {
                                Text("Download & Install", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }

            if (!isCriticalStage) {
                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(
                        onClick = onDismissLater,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("update_sheet_later_btn"),
                    ) {
                        Text("Later", fontSize = 13.sp)
                    }
                    TextButton(
                        onClick = onSkipVersion,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("update_sheet_skip_btn"),
                    ) {
                        Text(
                            "Skip This Version",
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    TextButton(
                        onClick = {
                            onDismissLater()
                            context.startActivity(Intent(context, SystemUpdateActivity::class.java))
                        },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("update_sheet_details_btn"),
                    ) {
                        Text("View Full Details", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

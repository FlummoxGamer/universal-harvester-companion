package app.harvester.companion.settings.update

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import app.harvester.companion.theme.uhIconPainter
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.harvester.companion.BuildConfig
import app.harvester.companion.settings.components.SettingsCategory
import app.harvester.companion.settings.components.UhSettingsScaffold
import app.harvester.companion.theme.UHTheme
import app.harvester.companion.update.PackageInstallerStager
import app.harvester.companion.update.ReleaseHistoryItem
import app.harvester.companion.update.UpdateChannel
import app.harvester.companion.update.UpdateDownloadState
import app.harvester.companion.update.UpdateManifestInfo
import app.harvester.companion.update.UpdateMirrorResolver
import app.harvester.companion.update.UpdatePrefs
import app.harvester.companion.update.UpdateRepository
import java.io.File
import app.harvester.companion.theme.UhIconId

class SystemUpdateActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_TRIGGER_INSTALL = "extra_trigger_install"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
        )
        UpdateRepository.init(this)

        setContent {
            UHTheme {
                val manifest by UpdateRepository.manifest.collectAsState()
                val downloadState by UpdateRepository.downloadState.collectAsState()
                val releaseHistory by UpdateRepository.releaseHistory.collectAsState()
                val lastCheckedMs by UpdateRepository.lastCheckedMs.collectAsState()
                val installedFingerprint by UpdateRepository.installedFingerprint.collectAsState()

                val channel by UpdatePrefs.channelFlow(this).collectAsState()
                val autoCheck by UpdatePrefs.autoCheckFlow(this).collectAsState()
                val autoDownload by UpdatePrefs.autoDownloadFlow(this).collectAsState()
                val autoInstall by UpdatePrefs.autoInstallFlow(this).collectAsState()
                val networkPolicy by UpdatePrefs.networkPolicyFlow(this).collectAsState()
                val canSilentInstall = remember { PackageInstallerStager.canAutoInstallSilently(this) }

                val filteredReleases = remember(releaseHistory, channel) {
                    releaseHistory
                        .filter { it.isPrerelease == (channel == UpdateChannel.DEV) }
                        .take(8)
                }

                var selectedHistoryItem by remember { mutableStateOf<ReleaseHistoryItem?>(null) }

                LaunchedEffect(Unit) {
                    if (intent?.getBooleanExtra(EXTRA_TRIGGER_INSTALL, false) == true) {
                        PackageInstallerStager.resumePendingInstallIfPossible(
                            activity = this@SystemUpdateActivity,
                            forcePrompt = true,
                        )
                    } else if (
                        manifest == null &&
                        downloadState !is UpdateDownloadState.Checking &&
                        downloadState !is UpdateDownloadState.Downloading &&
                        downloadState !is UpdateDownloadState.Patching &&
                        downloadState !is UpdateDownloadState.Verifying &&
                        downloadState !is UpdateDownloadState.Installing &&
                        downloadState !is UpdateDownloadState.ReadyToInstall
                    ) {
                        UpdateRepository.checkForUpdates(this@SystemUpdateActivity, userInitiated = true)
                    }
                }

                UhSettingsScaffold(
                    title = "System Update",
                    onBack = { finish() },
                    actions = {
                        IconButton(
                            onClick = {
                                UpdateRepository.checkForUpdates(this@SystemUpdateActivity, userInitiated = true)
                            },
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("system_update_refresh_btn"),
                        ) {
                            Icon(
                                painter = uhIconPainter(UhIconId.UH_IC_RELOAD_24),
                                contentDescription = "Check for updates",
                                tint = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    },
                ) {
                    HeroUpdateStatusCard(
                        manifest = manifest,
                        downloadState = downloadState,
                        channel = channel,
                        lastCheckedMs = lastCheckedMs,
                        onCheckNow = {
                            UpdateRepository.checkForUpdates(this@SystemUpdateActivity, userInitiated = true)
                        },
                        onStartDownload = { info ->
                            UpdateRepository.startDownload(
                                context = this@SystemUpdateActivity,
                                info = info,
                                isAutoDownload = false,
                                ignoreNetworkPolicy = true,
                            )
                        },
                        onPause = { UpdateRepository.pauseDownload(this@SystemUpdateActivity) },
                        onResume = {
                            UpdateRepository.resumeDownload(this@SystemUpdateActivity, ignoreNetworkPolicy = true)
                        },
                        onCancel = { UpdateRepository.cancelDownload(this@SystemUpdateActivity) },
                        onInstallReady = { ready ->
                            PackageInstallerStager.installOrPrompt(
                                activity = this@SystemUpdateActivity,
                                apkFile = File(ready.apkPath),
                                versionName = ready.versionName,
                            )
                        },
                    )

                    val latestManifest = manifest
                    if (latestManifest != null && latestManifest.versionCode > BuildConfig.VERSION_CODE) {
                        Spacer(modifier = Modifier.height(14.dp))
                        ExpandableChangelogCard(manifest = latestManifest)
                    }

                    SettingsCategory("Version & Engine")
                    BuildDetailsCard(channel = channel)

                    SettingsCategory("Channel & Automation")
                    ChannelAndAutomationCard(
                        channel = channel,
                        autoCheck = autoCheck,
                        autoDownload = autoDownload,
                        autoInstall = autoInstall,
                        canSilentInstall = canSilentInstall,
                        networkPolicy = networkPolicy,
                        onSelectChannel = { chosen ->
                            UpdatePrefs.setChannel(this@SystemUpdateActivity, chosen)
                            UpdateRepository.checkForUpdates(
                                context = this@SystemUpdateActivity,
                                userInitiated = true,
                                channelOverride = chosen,
                            )
                        },
                        onToggleAutoCheck = { enabled ->
                            UpdatePrefs.setAutoCheckEnabled(this@SystemUpdateActivity, enabled)
                        },
                        onToggleAutoDownload = { enabled ->
                            UpdatePrefs.setAutoDownloadEnabled(this@SystemUpdateActivity, enabled)
                        },
                        onToggleAutoInstall = { enabled ->
                            UpdatePrefs.setAutoInstallEnabled(this@SystemUpdateActivity, enabled)
                        },
                        onSelectPolicy = { policy ->
                            UpdatePrefs.setNetworkPolicy(this@SystemUpdateActivity, policy)
                        },
                    )

                    SettingsCategory("Security")
                    SecurityAndIntegrityCard(
                        installedFingerprint = installedFingerprint,
                        downloadState = downloadState,
                    )

                    SettingsCategory("Recent ${channel.label} Releases")
                    ReleaseHistorySection(
                        channel = channel,
                        releases = filteredReleases,
                        onSelectRelease = { selectedHistoryItem = it },
                    )

                    Spacer(modifier = Modifier.height(28.dp))
                }

                selectedHistoryItem?.let { item ->
                    ReleaseDetailDialog(
                        item = item,
                        onDismiss = { selectedHistoryItem = null },
                        onDownload = {
                            selectedHistoryItem = null
                            val selectedUrl = UpdateMirrorResolver.selectAbiApkUrl(
                                apkUrlArm64 = item.apkUrlArm64,
                                apkUrlArm32 = item.apkUrlArm32,
                                fallbackApkUrl = item.apkUrlUniversal
                                    .ifBlank { item.apkUrlArm64.ifBlank { item.apkUrlArm32 } },
                            )
                            if (selectedUrl.isNotBlank()) {
                                val targetInfo = UpdateManifestInfo(
                                    versionCode = item.versionCode,
                                    versionName = item.versionName.ifBlank { item.tagName },
                                    apkUrlArm64 = item.apkUrlArm64,
                                    apkUrlArm32 = item.apkUrlArm32,
                                    apkUrl = selectedUrl,
                                    selectedApkUrl = selectedUrl,
                                    sha256 = item.sha256,
                                    changelog = item.notes,
                                    builtAt = item.publishedAt,
                                    apkSizeBytes = item.apkSizeBytes,
                                    channel = if (item.isPrerelease) UpdateChannel.DEV else UpdateChannel.STABLE,
                                )
                                UpdateRepository.startDownload(
                                    context = this@SystemUpdateActivity,
                                    info = targetInfo,
                                    isAutoDownload = false,
                                    ignoreNetworkPolicy = true,
                                )
                            } else {
                                Toast.makeText(
                                    this@SystemUpdateActivity,
                                    "No compatible APK asset found for this release",
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                        },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(EXTRA_TRIGGER_INSTALL, false)) {
            PackageInstallerStager.resumePendingInstallIfPossible(this, forcePrompt = true)
        }
    }

    override fun onResume() {
        super.onResume()
        PackageInstallerStager.resumePendingInstallIfPossible(this, forcePrompt = false)
        UpdateRepository.refreshCacheSize(this)
    }
}

@androidx.compose.runtime.Composable
private fun ReleaseDetailDialog(
    item: ReleaseHistoryItem,
    onDismiss: () -> Unit,
    onDownload: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = item.title,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f, fill = false),
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                if (item.publishedAt.isNotBlank() || item.versionCode > 0) {
                    Text(
                        text = listOfNotNull(
                            if (item.versionCode > 0) "Build ${item.versionCode}" else null,
                            item.publishedAt.takeIf { it.isNotBlank() },
                        ).joinToString(" • "),
                        color = MaterialTheme.colorScheme.primary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                }
                CategorizedChangelogView(
                    rawNotes = item.notes,
                    fallbackText = "No detailed release notes provided for this build.",
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        },
        confirmButton = {
            if (item.hasDownloadableApk()) {
                Button(onClick = onDownload) {
                    Text("Download & Install")
                }
            }
        },
    )
}

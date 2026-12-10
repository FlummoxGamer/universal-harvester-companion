package app.harvester.companion.settings

import android.content.Intent
import android.os.Bundle
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.harvester.companion.R
import app.harvester.companion.data.downloads.ui.UhDownloadSettingsScreen
import app.harvester.companion.settings.accessibility.AccessibilityActivity
import app.harvester.companion.settings.addons.ExtensionsActivity
import app.harvester.companion.settings.addons.ScriptsActivity
import app.harvester.companion.settings.appearance.AppearanceActivity
import app.harvester.companion.settings.components.SettingsCategory
import app.harvester.companion.settings.components.SettingsRow
import app.harvester.companion.settings.components.UhSettingsCardGroup
import app.harvester.companion.settings.components.UhSettingsDivider
import app.harvester.companion.settings.components.UhSettingsScaffold
import app.harvester.companion.settings.data.ManageDataActivity
import app.harvester.companion.settings.privacy.PrivacyGuardActivity
import app.harvester.companion.settings.tools.LogsActivity
import app.harvester.companion.settings.update.SystemUpdateActivity
import app.harvester.companion.settings.video.VideoOptionsActivity
import app.harvester.companion.theme.UHTheme
import app.harvester.companion.update.PackageInstallerStager
import app.harvester.companion.update.UpdateDownloadState
import app.harvester.companion.update.UpdateRepository
import app.harvester.companion.theme.UhIconId

class SettingsActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
        )
        UpdateRepository.init(this)

        setContent {
            UHTheme {
                val context = LocalContext.current
                var showDownloadSettings by remember { mutableStateOf(false) }
                val updateBadgeVisible by UpdateRepository.updateBadgeVisible.collectAsState()
                val updateManifest by UpdateRepository.manifest.collectAsState()
                val downloadState by UpdateRepository.downloadState.collectAsState()

                if (showDownloadSettings) {
                    UhDownloadSettingsScreen(onBack = { showDownloadSettings = false })
                } else {
                    UhSettingsScaffold(
                        title = "Settings",
                        onBack = { finish() }
                    ) {
                        SettingsCategory("General")
                        UhSettingsCardGroup {
                            SettingsRow(
                                title = "Search Engine",
                                iconRes = UhIconId.UH_IC_SEARCH_24,
                                showChevron = true,
                                insideCard = true,
                                onClick = {
                                    context.startActivity(Intent(context, UHSearchSettingsActivity::class.java))
                                }
                            )
                            UhSettingsDivider()
                            SettingsRow(
                                title = "Appearance",
                                subtitle = "Theme, home wallpaper & address bar",
                                iconRes = UhIconId.UH_IC_APPEARANCE_24,
                                showChevron = true,
                                insideCard = true,
                                onClick = {
                                    context.startActivity(Intent(context, AppearanceActivity::class.java))
                                }
                            )
                            UhSettingsDivider()
                            SettingsRow(
                                title = "Scripts",
                                iconRes = UhIconId.UH_IC_SCRIPTS_24,
                                showChevron = true,
                                insideCard = true,
                                onClick = {
                                    context.startActivity(Intent(context, ScriptsActivity::class.java))
                                }
                            )
                            UhSettingsDivider()
                            SettingsRow(
                                title = "Extensions",
                                iconRes = UhIconId.UH_IC_EXTENSIONS_24,
                                showChevron = true,
                                insideCard = true,
                                onClick = {
                                    context.startActivity(Intent(context, ExtensionsActivity::class.java))
                                }
                            )
                            UhSettingsDivider()
                            SettingsRow(
                                title = "Video Options",
                                iconRes = UhIconId.UH_IC_VIDEO_24,
                                showChevron = true,
                                insideCard = true,
                                onClick = {
                                    context.startActivity(Intent(context, VideoOptionsActivity::class.java))
                                }
                            )
                            UhSettingsDivider()
                            SettingsRow(
                                title = "Download Settings",
                                iconRes = UhIconId.UH_IC_DOWNLOADS_24,
                                showChevron = true,
                                insideCard = true,
                                onClick = { showDownloadSettings = true }
                            )
                            UhSettingsDivider()
                            SettingsRow(
                                title = "Accessibility",
                                iconRes = UhIconId.UH_IC_ACCESSIBILITY_24,
                                showChevron = true,
                                insideCard = true,
                                onClick = {
                                    context.startActivity(Intent(context, AccessibilityActivity::class.java))
                                }
                            )
                        }

                        SettingsCategory("Privacy & Security")
                        UhSettingsCardGroup {
                            SettingsRow(
                                title = "Privacy Guard",
                                iconRes = UhIconId.UH_IC_SHIELD_LOCK_24,
                                showChevron = true,
                                insideCard = true,
                                onClick = {
                                    context.startActivity(Intent(context, PrivacyGuardActivity::class.java))
                                }
                            )
                            UhSettingsDivider()
                            SettingsRow(
                                title = "Manage Personal Data",
                                iconRes = UhIconId.UH_IC_STORAGE_24,
                                showChevron = true,
                                insideCard = true,
                                onClick = {
                                    context.startActivity(Intent(context, ManageDataActivity::class.java))
                                }
                            )
                        }

                        SettingsCategory("About")
                        UhSettingsCardGroup {
                            val latestManifest = updateManifest
                            val systemUpdateSubtitle = when {
                                downloadState is UpdateDownloadState.ReadyToInstall -> "Update ready to install"
                                downloadState is UpdateDownloadState.Downloading -> "Downloading update…"
                                updateBadgeVisible && latestManifest != null -> "Update available • v${latestManifest.versionName}"
                                else -> null
                            }
                            SettingsRow(
                                title = "System Update",
                                subtitle = systemUpdateSubtitle,
                                iconRes = R.drawable.uh_ic_update_24,
                                showChevron = true,
                                showBadgeDot = updateBadgeVisible,
                                insideCard = true,
                                testTagName = "settings_system_update_row",
                                onClick = {
                                    context.startActivity(Intent(context, SystemUpdateActivity::class.java))
                                }
                            )
                            UhSettingsDivider()
                            SettingsRow(
                                title = "Logs",
                                iconRes = UhIconId.UH_IC_LOGS_24,
                                showChevron = true,
                                insideCard = true,
                                onClick = {
                                    context.startActivity(Intent(context, LogsActivity::class.java))
                                }
                            )
                        }

                        Spacer(modifier = Modifier.height(24.dp))
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        PackageInstallerStager.resumePendingInstallIfPossible(this)
    }
}

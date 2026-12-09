package app.harvester.companion.settings.addons

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.harvester.companion.GeckoWebExtensionBridge
import app.harvester.companion.UserscriptManager
import app.harvester.companion.settings.components.UhSettingsDivider
import app.harvester.companion.settings.components.UhSettingsScaffold
import app.harvester.companion.theme.UHTheme
import app.harvester.companion.userscript.UserscriptBackupManager
import app.harvester.companion.userscript.UserscriptGlobalSettings
import app.harvester.companion.userscript.UserscriptLogStore
import app.harvester.companion.userscript.UserscriptSettingsStore
import app.harvester.companion.userscript.UserscriptUpdater
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Full-screen Activity for Default Userscript Settings (updates, default execution
 * environment, Private tab policy, security scanner, and backup/restore).
 */
class UserscriptGlobalSettingsActivity : AppCompatActivity() {

    companion object {
        fun createIntent(context: Context): Intent =
            Intent(context, UserscriptGlobalSettingsActivity::class.java)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
        )

        setContent {
            UHTheme {
                val context = LocalContext.current
                val scope = rememberCoroutineScope()
                var settings by remember { mutableStateOf(UserscriptSettingsStore.getGlobal(context)) }
                var checkingUpdates by remember { mutableStateOf(false) }
                var confirmClearStorage by remember { mutableStateOf(false) }

                fun update(next: UserscriptGlobalSettings) {
                    settings = next
                    UserscriptSettingsStore.setGlobal(context, next)
                }

                val exportLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.CreateDocument("application/zip")
                ) { uri: Uri? ->
                    uri ?: return@rememberLauncherForActivityResult
                    scope.launch {
                        val count = withContext(Dispatchers.IO) { UserscriptBackupManager.exportToUri(context, uri) }
                        Toast.makeText(
                            context,
                            if (count >= 0) "Exported $count script(s)" else "Export failed",
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                }

                val importLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.OpenDocument()
                ) { uri: Uri? ->
                    uri ?: return@rememberLauncherForActivityResult
                    scope.launch {
                        val summary = withContext(Dispatchers.IO) { UserscriptBackupManager.restoreFromUri(context, uri) }
                        if (summary != null) {
                            settings = UserscriptSettingsStore.getGlobal(context)
                            GeckoWebExtensionBridge.reloadScriptsOnActiveTab()
                            Toast.makeText(
                                context,
                                "Restored ${summary.scriptsRestored} script(s)",
                                Toast.LENGTH_SHORT,
                            ).show()
                        } else {
                            Toast.makeText(context, "Invalid backup archive", Toast.LENGTH_SHORT).show()
                        }
                    }
                }

                if (confirmClearStorage) {
                    AlertDialog(
                        onDismissRequest = { confirmClearStorage = false },
                        title = { Text("Clear all script data?", color = MaterialTheme.colorScheme.onSurface) },
                        text = {
                            Text(
                                "This removes stored preferences saved via GM_setValue across all installed userscripts.",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        },
                        confirmButton = {
                            TextButton(
                                onClick = {
                                    confirmClearStorage = false
                                    UserscriptSettingsStore.clearAllScriptStorage(context)
                                    UserscriptLogStore.clearAll()
                                    Toast.makeText(context, "Cleared userscript storage & logs", Toast.LENGTH_SHORT).show()
                                }
                            ) {
                                Text("Clear", color = MaterialTheme.colorScheme.error)
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { confirmClearStorage = false }) {
                                Text("Cancel", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        },
                        containerColor = MaterialTheme.colorScheme.surface,
                        tonalElevation = 0.dp,
                        shape = RoundedCornerShape(20.dp),
                        modifier = Modifier.border(
                            1.dp,
                            MaterialTheme.colorScheme.outline.copy(alpha = 0.45f),
                            RoundedCornerShape(20.dp),
                        ),
                    )
                }

                UhSettingsScaffold(
                    title = "Default Settings",
                    subtitle = "Default userscript behavior and security guardrails",
                    scrollable = true,
                    onBack = { finish() },
                ) {
                    SettingsSectionLabel("Updates")
                    SettingsCardContainer {
                        SettingsToggleRow(
                            title = "Auto-update userscripts",
                            subtitle = "Periodically check installed scripts for new versions",
                            checked = settings.autoUpdateEnabled,
                            onCheckedChange = { update(settings.copy(autoUpdateEnabled = it)) },
                        )
                        UhSettingsDivider()
                        SettingsToggleRow(
                            title = "Update over Wi-Fi only",
                            subtitle = "Skip background update checks on metered cellular connections",
                            checked = settings.updateOnWifiOnly,
                            onCheckedChange = { update(settings.copy(updateOnWifiOnly = it)) },
                        )
                        UhSettingsDivider()
                        SettingsActionRow(
                            title = if (checkingUpdates) "Checking updates…" else "Check all script updates now",
                            subtitle = "Scan all scripts with an update source URL",
                            onClick = {
                                if (checkingUpdates) return@SettingsActionRow
                                checkingUpdates = true
                                scope.launch {
                                    val results = UserscriptUpdater.checkAllUpdates(context)
                                    val updated = results.count { it.updated }
                                    checkingUpdates = false
                                    if (updated > 0) GeckoWebExtensionBridge.reloadScriptsOnActiveTab()
                                    Toast.makeText(
                                        context,
                                        if (updated > 0) "Updated $updated script(s)" else "All scripts up to date",
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                }
                            },
                        )
                    }

                    if (settings.autoUpdateEnabled) {
                        Spacer(modifier = Modifier.height(14.dp))
                        SettingsSectionLabel("Update Cadence")
                        SettingsCardContainer {
                            SettingsOptionRow(
                                title = "Every 24 hours",
                                subtitle = "Daily check while browsing",
                                selected = settings.autoUpdateIntervalHours == 24,
                                onClick = { update(settings.copy(autoUpdateIntervalHours = 24)) },
                            )
                            UhSettingsDivider()
                            SettingsOptionRow(
                                title = "Weekly",
                                subtitle = "Check once every 7 days",
                                selected = settings.autoUpdateIntervalHours == 168,
                                onClick = { update(settings.copy(autoUpdateIntervalHours = 168)) },
                            )
                            UhSettingsDivider()
                            SettingsOptionRow(
                                title = "Manual only",
                                subtitle = "Only update when triggered from Scripts",
                                selected = settings.autoUpdateIntervalHours <= 0,
                                onClick = { update(settings.copy(autoUpdateIntervalHours = 0)) },
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))
                    SettingsSectionLabel("Execution Environment")
                    SettingsCardContainer {
                        SettingsOptionRow(
                            title = "Auto (Recommended)",
                            subtitle = "Run scripts in Page World with full page globals and GM APIs",
                            selected = settings.defaultInjectInto == "auto",
                            onClick = { update(settings.copy(defaultInjectInto = "auto")) },
                        )
                        UhSettingsDivider()
                        SettingsOptionRow(
                            title = "Page World",
                            subtitle = "Always execute directly inside the webpage JavaScript realm",
                            selected = settings.defaultInjectInto == "page",
                            onClick = { update(settings.copy(defaultInjectInto = "page")) },
                        )
                        UhSettingsDivider()
                        SettingsOptionRow(
                            title = "Isolated Sandbox",
                            subtitle = "Isolate page globals unless a script requests direct access",
                            selected = settings.defaultInjectInto == "content",
                            onClick = { update(settings.copy(defaultInjectInto = "content")) },
                        )
                    }

                    Spacer(modifier = Modifier.height(14.dp))
                    SettingsSectionLabel("Privacy & Security")
                    SettingsCardContainer {
                        SettingsToggleRow(
                            title = "Auto-pause on sensitive sites",
                            subtitle = "Pause user-added scripts on banking, crypto, auth, gov & checkout pages",
                            checked = settings.sensitiveSiteProtectionEnabled,
                            onCheckedChange = {
                                update(settings.copy(sensitiveSiteProtectionEnabled = it))
                                GeckoWebExtensionBridge.syncUserscriptsRegistry()
                            },
                        )
                        UhSettingsDivider()
                        SettingsActionRow(
                            title = "Manage sensitive sites & categories",
                            subtitle = "${5 - settings.disabledSensitiveCategories.size}/5 categories · ${settings.customSensitiveSites.size} custom · ${settings.allowedSensitiveSites.size} allowed",
                            onClick = {
                                context.startActivity(UserscriptSensitiveSitesActivity.createIntent(context))
                            },
                        )
                        UhSettingsDivider()
                        SettingsToggleRow(
                            title = "Strict @connect domain enforcement",
                            subtitle = "Block undeclared cross-site requests when a script omits @connect rules",
                            checked = settings.strictConnectEnforcement,
                            onCheckedChange = { update(settings.copy(strictConnectEnforcement = it)) },
                        )
                        UhSettingsDivider()
                        SettingsToggleRow(
                            title = "Password & card input guard",
                            subtitle = "Shield password, OTP, and payment card fields from userscript access",
                            checked = settings.sensitiveInputGuardEnabled,
                            onCheckedChange = {
                                update(settings.copy(sensitiveInputGuardEnabled = it))
                                GeckoWebExtensionBridge.syncUserscriptsRegistry()
                            },
                        )
                        UhSettingsDivider()
                        SettingsToggleRow(
                            title = "Allow scripts in Private tabs",
                            subtitle = "Default is off so Private tabs stay clean and script-free",
                            checked = settings.allowInPrivateTabs,
                            onCheckedChange = { update(settings.copy(allowInPrivateTabs = it)) },
                        )
                        UhSettingsDivider()
                        SettingsToggleRow(
                            title = "Security scanner on install",
                            subtitle = "Warn before installing scripts with risky API or host requests",
                            checked = settings.securityScanEnabled,
                            onCheckedChange = { update(settings.copy(securityScanEnabled = it)) },
                        )
                        UhSettingsDivider()
                        SettingsToggleRow(
                            title = "Confirm permission escalations",
                            subtitle = "Require approval if a script update requests new permissions or domains",
                            checked = settings.warnOnUpdateEscalation,
                            onCheckedChange = { update(settings.copy(warnOnUpdateEscalation = it)) },
                        )
                    }

                    Spacer(modifier = Modifier.height(14.dp))
                    SettingsSectionLabel("Backup & Storage")
                    SettingsCardContainer {
                        SettingsActionRow(
                            title = "Export scripts & settings backup",
                            subtitle = "${UserscriptManager.loadScripts(context).size} script(s) saved as .zip",
                            onClick = {
                                exportLauncher.launch("uh-userscripts-backup.zip")
                            },
                        )
                        UhSettingsDivider()
                        SettingsActionRow(
                            title = "Restore from backup archive",
                            subtitle = "Import scripts, rules, and stored preferences from .zip",
                            onClick = {
                                importLauncher.launch(arrayOf("application/zip", "application/octet-stream", "*/*"))
                            },
                        )
                        UhSettingsDivider()
                        SettingsActionRow(
                            title = "Clear all script data & logs",
                            subtitle = "Erase stored script values and runtime console logs",
                            danger = true,
                            onClick = { confirmClearStorage = true },
                        )
                    }

                    Spacer(modifier = Modifier.height(28.dp))
                }
            }
        }
    }
}

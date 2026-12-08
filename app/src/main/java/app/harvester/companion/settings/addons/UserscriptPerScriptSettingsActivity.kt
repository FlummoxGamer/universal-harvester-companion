package app.harvester.companion.settings.addons

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.harvester.companion.UserscriptManager
import app.harvester.companion.settings.components.UhSettingsDivider
import app.harvester.companion.settings.components.UhSettingsScaffold
import app.harvester.companion.theme.UHTheme
import app.harvester.companion.userscript.UserscriptLogStore
import app.harvester.companion.userscript.UserscriptScriptSettings
import app.harvester.companion.userscript.UserscriptSecurityScanner
import app.harvester.companion.userscript.UserscriptSettingsStore

/**
 * Slim full-screen Activity for Per-Script settings overrides:
 * update URLs, run-at timing, execution realm, frames, neutral handler identity,
 * URL rules, capabilities, and storage management.
 */
class UserscriptPerScriptSettingsActivity : AppCompatActivity() {

    companion object {
        private const val EXTRA_SCRIPT_NAME = "extra_script_name"

        fun createIntent(context: Context, scriptName: String): Intent =
            Intent(context, UserscriptPerScriptSettingsActivity::class.java)
                .putExtra(EXTRA_SCRIPT_NAME, scriptName)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
        )

        val scriptName = intent.getStringExtra(EXTRA_SCRIPT_NAME).orEmpty()
        val script = UserscriptManager.loadScript(this, scriptName)

        setContent {
            UHTheme {
                if (script == null) {
                    UhSettingsScaffold(
                        title = "Script Settings",
                        onBack = { finish() },
                    ) {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text("Script not found", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    return@UHTheme
                }

                val context = LocalContext.current
                var cfg by remember { mutableStateOf(UserscriptSettingsStore.getScript(context, script.name)) }
                var storageTick by remember { mutableIntStateOf(0) }
                val storageStats = remember(storageTick) {
                    UserscriptSettingsStore.getScriptStorageStats(context, script.name)
                }

                var editFieldTitle by remember { mutableStateOf<String?>(null) }
                var editFieldPlaceholder by remember { mutableStateOf("") }
                var editFieldInitial by remember { mutableStateOf("") }
                var editFieldOnSave by remember { mutableStateOf<(String) -> Unit>({}) }
                var confirmReset by remember { mutableStateOf(false) }

                fun update(next: UserscriptScriptSettings) {
                    cfg = next
                    UserscriptSettingsStore.setScript(context, script.name, next)
                }

                if (editFieldTitle != null) {
                    PerScriptEditTextDialog(
                        title = editFieldTitle.orEmpty(),
                        placeholder = editFieldPlaceholder,
                        initialValue = editFieldInitial,
                        onConfirm = { newVal ->
                            editFieldTitle = null
                            editFieldOnSave(newVal)
                        },
                        onDismiss = { editFieldTitle = null },
                    )
                }

                if (confirmReset) {
                    AlertDialog(
                        onDismissRequest = { confirmReset = false },
                        title = { Text("Reset script settings?", color = MaterialTheme.colorScheme.onSurface) },
                        text = {
                            Text(
                                "Restores timing, injection mode, rules, and capability overrides to defaults.",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        },
                        confirmButton = {
                            TextButton(
                                onClick = {
                                    confirmReset = false
                                    update(UserscriptScriptSettings())
                                    Toast.makeText(context, "Reset to defaults", Toast.LENGTH_SHORT).show()
                                }
                            ) {
                                Text("Reset", color = MaterialTheme.colorScheme.error)
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { confirmReset = false }) {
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

                val capGroups = remember(script) {
                    UserscriptSecurityScanner.buildCapabilityGroups(script)
                        .filter { it.id in UserscriptSecurityScanner.CAPABILITY_GRANT_MAP }
                }

                UhSettingsScaffold(
                    title = script.displayName.ifBlank { script.name },
                    subtitle = if (script.version.isNotBlank()) "v${script.version} · Per-script overrides" else "Per-script overrides",
                    scrollable = true,
                    onBack = { finish() },
                ) {
                    PerScriptExecutionAndTimingSections(
                        script = script,
                        cfg = cfg,
                        onUpdate = ::update,
                    )

                    Spacer(modifier = Modifier.height(14.dp))
                    SettingsSectionLabel("Site Matching & Excludes")
                    SettingsCardContainer {
                        SettingsToggleRow(
                            title = "Use script's built-in match rules",
                            subtitle = "${script.patterns.size} default rule(s)",
                            checked = cfg.useOriginalMatches,
                            onCheckedChange = { update(cfg.copy(useOriginalMatches = it)) },
                        )
                        UhSettingsDivider()
                        SettingsActionRow(
                            title = "Custom match patterns",
                            subtitle = if (cfg.customMatches.isEmpty()) "None added" else cfg.customMatches.joinToString(", "),
                            onClick = {
                                editFieldTitle = "Custom match patterns"
                                editFieldPlaceholder = "Comma-separated (e.g. https://example.com/*)"
                                editFieldInitial = cfg.customMatches.joinToString(", ")
                                editFieldOnSave = { raw ->
                                    val list = raw.split(",").map { it.trim() }.filter { it.isNotEmpty() }.distinct()
                                    update(cfg.copy(customMatches = list))
                                }
                            },
                        )
                        UhSettingsDivider()
                        SettingsActionRow(
                            title = "Custom exclude patterns",
                            subtitle = if (cfg.customExcludes.isEmpty()) "None added" else cfg.customExcludes.joinToString(", "),
                            onClick = {
                                editFieldTitle = "Custom exclude patterns"
                                editFieldPlaceholder = "Comma-separated (e.g. https://example.com/login*)"
                                editFieldInitial = cfg.customExcludes.joinToString(", ")
                                editFieldOnSave = { raw ->
                                    val list = raw.split(",").map { it.trim() }.filter { it.isNotEmpty() }.distinct()
                                    update(cfg.copy(customExcludes = list))
                                }
                            },
                        )
                    }

                    if (capGroups.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(14.dp))
                        SettingsSectionLabel("Permissions")
                        SettingsCardContainer {
                            capGroups.forEachIndexed { idx, cap ->
                                if (idx > 0) UhSettingsDivider()
                                val allowed = cap.id !in cfg.disabledCapabilities
                                SettingsToggleRow(
                                    title = cap.title,
                                    subtitle = cap.summary,
                                    checked = allowed,
                                    onCheckedChange = { enable ->
                                        val next = cfg.disabledCapabilities.toMutableSet()
                                        if (enable) next.remove(cap.id) else next.add(cap.id)
                                        update(cfg.copy(disabledCapabilities = next))
                                    },
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))
                    SettingsSectionLabel("Network & Updates")
                    SettingsCardContainer {
                        SettingsActionRow(
                            title = "Allowed @connect domains",
                            subtitle = if (cfg.customConnects.isEmpty()) "Default from script" else cfg.customConnects.joinToString(", "),
                            onClick = {
                                editFieldTitle = "Custom @connect domains"
                                editFieldPlaceholder = "Comma-separated hosts (e.g. api.example.com)"
                                editFieldInitial = cfg.customConnects.joinToString(", ")
                                editFieldOnSave = { raw ->
                                    val list = raw.split(",").map { it.trim() }.filter { it.isNotEmpty() }.distinct()
                                    update(cfg.copy(customConnects = list))
                                }
                            },
                        )
                        UhSettingsDivider()
                        SettingsActionRow(
                            title = "Auto-update mode (${cfg.autoUpdateMode})",
                            subtitle = "Tap to cycle: default → on → off",
                            onClick = {
                                val nextMode = when (cfg.autoUpdateMode) {
                                    "default" -> "on"
                                    "on" -> "off"
                                    else -> "default"
                                }
                                update(cfg.copy(autoUpdateMode = nextMode))
                            },
                        )
                        UhSettingsDivider()
                        SettingsActionRow(
                            title = "Custom update URL",
                            subtitle = cfg.customUpdateUrl.ifBlank { script.updateUrl.ifBlank { "Not set" } },
                            onClick = {
                                editFieldTitle = "Custom update URL"
                                editFieldPlaceholder = "https://example.com/script.meta.js"
                                editFieldInitial = cfg.customUpdateUrl
                                editFieldOnSave = { update(cfg.copy(customUpdateUrl = it.trim())) }
                            },
                        )
                        UhSettingsDivider()
                        SettingsActionRow(
                            title = "Custom download URL",
                            subtitle = cfg.customDownloadUrl.ifBlank { script.downloadUrl.ifBlank { "Not set" } },
                            onClick = {
                                editFieldTitle = "Custom download URL"
                                editFieldPlaceholder = "https://example.com/script.user.js"
                                editFieldInitial = cfg.customDownloadUrl
                                editFieldOnSave = { update(cfg.copy(customDownloadUrl = it.trim())) }
                            },
                        )
                    }

                    Spacer(modifier = Modifier.height(14.dp))
                    SettingsSectionLabel("Storage & Maintenance")
                    SettingsCardContainer {
                        SettingsActionRow(
                            title = "Clear script storage",
                            subtitle = "${storageStats.first} key(s) · ${formatSize(storageStats.second)}",
                            danger = true,
                            onClick = {
                                UserscriptSettingsStore.clearScriptStorage(context, script.name)
                                UserscriptLogStore.clearScript(script.name)
                                storageTick++
                                Toast.makeText(context, "Cleared storage & logs", Toast.LENGTH_SHORT).show()
                            },
                        )
                        UhSettingsDivider()
                        SettingsActionRow(
                            title = "Reset all overrides",
                            subtitle = "Restore default behavior for this script",
                            danger = true,
                            onClick = { confirmReset = true },
                        )
                    }

                    Spacer(modifier = Modifier.height(28.dp))
                }
            }
        }
    }
}

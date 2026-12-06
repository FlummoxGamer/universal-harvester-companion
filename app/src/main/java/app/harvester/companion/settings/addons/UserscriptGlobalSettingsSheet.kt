package app.harvester.companion.settings.addons

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.harvester.companion.userscript.UserscriptBackupManager
import app.harvester.companion.userscript.UserscriptSettingsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Universal Userscript Settings bottom sheet covering auto-updates, default injection mode,
 * private tab policy, security scanner guards, storage cleanup, and zip backup/restore.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UserscriptGlobalSettingsSheet(
    onChanged: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var cfg by remember { mutableStateOf(UserscriptSettingsStore.getGlobal(context)) }
    var showConfirmClear by remember { mutableStateOf(false) }

    fun save(next: app.harvester.companion.userscript.UserscriptGlobalSettings) {
        cfg = next
        UserscriptSettingsStore.setGlobal(context, next)
        onChanged()
    }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip")
    ) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            val count = withContext(Dispatchers.IO) {
                UserscriptBackupManager.exportToUri(context, uri)
            }
            val msg = if (count >= 0) "Backed up $count script(s)" else "Backup failed"
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
        }
    }

    val restoreLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            val summary = withContext(Dispatchers.IO) {
                UserscriptBackupManager.restoreFromUri(context, uri)
            }
            if (summary != null) {
                cfg = UserscriptSettingsStore.getGlobal(context)
                onChanged()
                Toast.makeText(
                    context,
                    "Restored ${summary.scriptsRestored} script(s)",
                    Toast.LENGTH_SHORT,
                ).show()
            } else {
                Toast.makeText(context, "Restore failed", Toast.LENGTH_SHORT).show()
            }
        }
    }

    if (showConfirmClear) {
        AlertDialog(
            onDismissRequest = { showConfirmClear = false },
            title = { Text("Clear all script storage?", color = MaterialTheme.colorScheme.onSurface) },
            text = {
                Text(
                    "Removes saved preferences and data created by installed userscripts. Scripts themselves are kept.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 13.sp,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showConfirmClear = false
                        UserscriptSettingsStore.clearAllScriptStorage(context)
                        Toast.makeText(context, "Script storage cleared", Toast.LENGTH_SHORT).show()
                        onChanged()
                    }
                ) {
                    Text("Clear", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showConfirmClear = false }) {
                    Text("Cancel", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = RoundedCornerShape(20.dp),
        )
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.background,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 6.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "Userscript Settings",
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
            )

            // Updates section
            SettingsSectionLabel("Updates")
            SettingsCardContainer {
                SettingsToggleRow(
                    title = "Auto-update scripts",
                    subtitle = "Automatically check scripts with update URLs",
                    checked = cfg.autoUpdateEnabled,
                    onCheckedChange = { save(cfg.copy(autoUpdateEnabled = it)) },
                )
                SettingsOptionRow(
                    title = "Update frequency",
                    options = listOf(24 to "Daily", 168 to "Weekly", 0 to "Manual"),
                    selected = cfg.autoUpdateIntervalHours,
                    onSelect = { save(cfg.copy(autoUpdateIntervalHours = it)) },
                )
                SettingsToggleRow(
                    title = "Update on Wi-Fi only",
                    subtitle = "Skip background update checks on mobile data",
                    checked = cfg.updateOnWifiOnly,
                    onCheckedChange = { save(cfg.copy(updateOnWifiOnly = it)) },
                )
            }

            // Execution section
            SettingsSectionLabel("Execution")
            SettingsCardContainer {
                SettingsOptionRow(
                    title = "Default injection mode",
                    options = listOf("auto" to "Auto", "page" to "Page", "content" to "Isolated"),
                    selected = cfg.defaultInjectInto,
                    onSelect = { save(cfg.copy(defaultInjectInto = it)) },
                )
                SettingsToggleRow(
                    title = "Allow in Private tabs",
                    subtitle = "Run enabled userscripts inside Private browsing tabs",
                    checked = cfg.allowInPrivateTabs,
                    onCheckedChange = { save(cfg.copy(allowInPrivateTabs = it)) },
                )
            }

            // Security section
            SettingsSectionLabel("Security Guard")
            SettingsCardContainer {
                SettingsToggleRow(
                    title = "Security scan on install & update",
                    subtitle = "Flag obfuscated code, credential scraping, or risky hosts",
                    checked = cfg.securityScanEnabled,
                    onCheckedChange = { save(cfg.copy(securityScanEnabled = it)) },
                )
                SettingsToggleRow(
                    title = "Warn on new permissions on update",
                    subtitle = "Require confirmation if an update adds cookies, network, or new domains",
                    checked = cfg.warnOnUpdateEscalation,
                    onCheckedChange = { save(cfg.copy(warnOnUpdateEscalation = it)) },
                )
            }

            // Backup & Storage section
            SettingsSectionLabel("Backup & Storage")
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = { exportLauncher.launch("uh-userscripts-backup.zip") },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Text("Export Backup", fontSize = 13.sp)
                }
                OutlinedButton(
                    onClick = { restoreLauncher.launch(arrayOf("application/zip", "*/*")) },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Text("Restore Backup", fontSize = 13.sp)
                }
            }
            OutlinedButton(
                onClick = { showConfirmClear = true },
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Clear All Script Data", color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
            }

            Spacer(modifier = Modifier.height(14.dp))
        }
    }
}

@Composable
internal fun SettingsSectionLabel(text: String) {
    Text(
        text = text,
        color = MaterialTheme.colorScheme.primary,
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
    )
}

@Composable
internal fun SettingsCardContainer(content: @Composable () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surface)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        content()
    }
}

@Composable
internal fun SettingsToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
            )
            if (subtitle.isNotBlank()) {
                Text(
                    text = subtitle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 11.sp,
                )
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = MaterialTheme.colorScheme.background,
                checkedTrackColor = MaterialTheme.colorScheme.primary,
            ),
        )
    }
}

@Composable
internal fun <T> SettingsOptionRow(
    title: String,
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = title,
            color = MaterialTheme.colorScheme.onSurface,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            options.forEach { (value, label) ->
                val active = value == selected
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .background(
                            if (active) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.7f)
                        )
                        .clickable { onSelect(value) }
                        .padding(vertical = 7.dp),
                    horizontalArrangement = Arrangement.Center,
                ) {
                    Text(
                        text = label,
                        color = if (active) MaterialTheme.colorScheme.onPrimary
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 11.sp,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                    )
                }
            }
        }
    }
}

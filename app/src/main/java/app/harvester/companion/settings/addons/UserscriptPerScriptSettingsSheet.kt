package app.harvester.companion.settings.addons

import android.widget.Toast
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
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.harvester.companion.GeckoWebExtensionBridge
import app.harvester.companion.UserscriptManager
import app.harvester.companion.userscript.UserscriptSecurityScanner
import app.harvester.companion.userscript.UserscriptSettingsStore

/**
 * Dedicated Per-Script Settings sheet allowing per-script overrides for execution timing,
 * injection mode, frame policy, compatibility handler alias, site rules, plain-language
 * capability permissions, @connect allowlist, update URLs, and script storage cleanup.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UserscriptPerScriptSettingsSheet(
    script: UserscriptManager.Script,
    onChanged: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var cfg by remember(script.name) { mutableStateOf(UserscriptSettingsStore.getScript(context, script.name)) }
    var customMatchesText by remember(script.name) { mutableStateOf(cfg.customMatches.joinToString("\n")) }
    var customExcludesText by remember(script.name) { mutableStateOf(cfg.customExcludes.joinToString("\n")) }
    var customConnectsText by remember(script.name) { mutableStateOf(cfg.customConnects.joinToString("\n")) }
    var customUpdateUrl by remember(script.name) { mutableStateOf(cfg.customUpdateUrl) }
    var customDownloadUrl by remember(script.name) { mutableStateOf(cfg.customDownloadUrl) }
    var storageTick by remember { mutableIntStateOf(0) }

    val storageStats = remember(script.name, storageTick) {
        UserscriptSettingsStore.getScriptStorageStats(context, script.name)
    }

    val capGroups = remember(script.name, script.body) {
        UserscriptSecurityScanner.buildCapabilityGroups(script).filter {
            it.id in UserscriptSecurityScanner.CAPABILITY_GRANT_MAP.keys
        }
    }

    fun persist(next: app.harvester.companion.userscript.UserscriptScriptSettings) {
        cfg = next
        UserscriptSettingsStore.setScript(context, script.name, next)
        onChanged()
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
            Column {
                Text(
                    text = script.displayName.ifBlank { script.name },
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "Script settings",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 12.sp,
                )
            }

            // Execution & Runtime
            SettingsSectionLabel("Execution")
            SettingsCardContainer {
                SettingsOptionRow(
                    title = "Run timing",
                    options = listOf(
                        "" to "Default",
                        "document-start" to "Start",
                        "document-end" to "End",
                        "document-idle" to "Idle",
                    ),
                    selected = cfg.runAtOverride,
                    onSelect = { persist(cfg.copy(runAtOverride = it)) },
                )
                SettingsOptionRow(
                    title = "Injection mode",
                    options = listOf("" to "Default", "auto" to "Auto", "page" to "Page", "content" to "Isolated"),
                    selected = cfg.injectIntoOverride,
                    onSelect = { persist(cfg.copy(injectIntoOverride = it)) },
                )
                SettingsOptionRow(
                    title = "Frames",
                    options = listOf("default" to "Default", "top" to "Top only", "all" to "All frames"),
                    selected = cfg.frameMode,
                    onSelect = { persist(cfg.copy(frameMode = it)) },
                )
                SettingsToggleRow(
                    title = "Compatibility handler alias",
                    subtitle = "Use legacy engine handler identity for scripts that check manager names",
                    checked = cfg.compatHandlerAlias,
                    onCheckedChange = { persist(cfg.copy(compatHandlerAlias = it)) },
                )
            }

            // Plain-language capability permissions
            if (capGroups.isNotEmpty()) {
                SettingsSectionLabel("Permissions")
                SettingsCardContainer {
                    capGroups.forEach { cap ->
                        val allowed = cap.id !in cfg.disabledCapabilities
                        SettingsToggleRow(
                            title = cap.title,
                            subtitle = cap.summary,
                            checked = allowed,
                            onCheckedChange = { on ->
                                val nextDisabled = cfg.disabledCapabilities.toMutableSet()
                                if (on) nextDisabled.remove(cap.id) else nextDisabled.add(cap.id)
                                persist(cfg.copy(disabledCapabilities = nextDisabled))
                            },
                        )
                    }
                }
            }

            // Site Rules
            SettingsSectionLabel("Site Rules")
            SettingsCardContainer {
                SettingsToggleRow(
                    title = "Use script's original site rules",
                    subtitle = UserscriptSecurityScanner.summarizeSites(script),
                    checked = cfg.useOriginalMatches,
                    onCheckedChange = { persist(cfg.copy(useOriginalMatches = it)) },
                )
                OutlinedTextField(
                    value = customMatchesText,
                    onValueChange = { customMatchesText = it },
                    label = { Text("Custom matches (one per line)") },
                    placeholder = { Text("https://example.com/*") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = customExcludesText,
                    onValueChange = { customExcludesText = it },
                    label = { Text("Custom excludes (one per line)") },
                    placeholder = { Text("https://example.com/login*") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            // Updates & Network
            SettingsSectionLabel("Updates & Network")
            SettingsCardContainer {
                SettingsOptionRow(
                    title = "Auto-update",
                    options = listOf("default" to "Global", "on" to "Always", "off" to "Never"),
                    selected = cfg.autoUpdateMode,
                    onSelect = { persist(cfg.copy(autoUpdateMode = it)) },
                )
                OutlinedTextField(
                    value = customConnectsText,
                    onValueChange = { customConnectsText = it },
                    label = { Text("Extra allowed @connect domains") },
                    placeholder = { Text("api.example.com") },
                    minLines = 1,
                    maxLines = 3,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = customUpdateUrl,
                    onValueChange = { customUpdateUrl = it },
                    label = { Text("Custom update URL (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = customDownloadUrl,
                    onValueChange = { customDownloadUrl = it },
                    label = { Text("Custom download URL (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            // Storage
            SettingsSectionLabel("Storage")
            SettingsCardContainer {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "${storageStats.first} saved key(s) · ${formatSize(storageStats.second)}",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 12.sp,
                    )
                }
                OutlinedButton(
                    enabled = storageStats.first > 0,
                    onClick = {
                        UserscriptSettingsStore.clearScriptStorage(context, script.name)
                        storageTick++
                        Toast.makeText(context, "Script data cleared", Toast.LENGTH_SHORT).show()
                        onChanged()
                    },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Clear Script Data", color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
                }
            }

            // Save text fields button
            Button(
                onClick = {
                    val splitLines: (String) -> List<String> = { raw ->
                        raw.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.distinct().toList()
                    }
                    persist(
                        cfg.copy(
                            customMatches = splitLines(customMatchesText),
                            customExcludes = splitLines(customExcludesText),
                            customConnects = splitLines(customConnectsText),
                            customUpdateUrl = customUpdateUrl.trim(),
                            customDownloadUrl = customDownloadUrl.trim(),
                        )
                    )
                    GeckoWebExtensionBridge.reloadScriptsOnActiveTab()
                    Toast.makeText(context, "Script settings saved", Toast.LENGTH_SHORT).show()
                    onDismiss()
                },
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Save Changes", fontWeight = FontWeight.SemiBold)
            }

            Spacer(modifier = Modifier.height(14.dp))
        }
    }
}

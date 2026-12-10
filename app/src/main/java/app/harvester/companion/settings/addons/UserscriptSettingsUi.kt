package app.harvester.companion.settings.addons

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import app.harvester.companion.theme.uhIconPainter
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.harvester.companion.UserscriptManager
import app.harvester.companion.settings.components.SettingsSwitchItem
import app.harvester.companion.settings.components.UhSettingsCardGroup
import app.harvester.companion.settings.components.UhSettingsDivider
import app.harvester.companion.userscript.UserscriptLogLevel
import app.harvester.companion.userscript.UserscriptLogStore
import app.harvester.companion.userscript.UserscriptScriptSettings
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import app.harvester.companion.theme.UhIconId

// --- Section: UserscriptSettingsComponents ---

@Composable
internal fun SettingsSectionLabel(title: String) {
    Text(
        text = title,
        color = MaterialTheme.colorScheme.primary,
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(start = 6.dp, bottom = 6.dp, top = 4.dp),
    )
}

@Composable
internal fun SettingsCardContainer(
    content: @Composable ColumnScope.() -> Unit,
) {
    UhSettingsCardGroup(content = content)
}

@Composable
internal fun SettingsToggleRow(
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    SettingsSwitchItem(
        title = title,
        subtitle = subtitle,
        checked = checked,
        onCheckedChange = onCheckedChange,
        insideCard = true,
    )
}

@Composable
internal fun SettingsOptionRow(
    title: String,
    subtitle: String? = null,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
            Text(
                text = title,
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 12.sp,
                )
            }
        }
        RadioButton(
            selected = selected,
            onClick = onClick,
            colors = RadioButtonDefaults.colors(
                selectedColor = MaterialTheme.colorScheme.primary,
                unselectedColor = MaterialTheme.colorScheme.onSurfaceVariant,
            ),
        )
    }
}

@Composable
internal fun SettingsActionRow(
    title: String,
    subtitle: String? = null,
    danger: Boolean = false,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 12.sp,
                )
            }
        }
        Spacer(modifier = Modifier.width(8.dp))
        Icon(
            painter = uhIconPainter(id = UhIconId.UH_IC_CHEVRON_RIGHT_24),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
        )
    }
}

// --- Section: UserscriptPerScriptSections ---

@Composable
internal fun PerScriptExecutionAndTimingSections(
    script: UserscriptManager.Script,
    cfg: UserscriptScriptSettings,
    onUpdate: (UserscriptScriptSettings) -> Unit,
) {
    SettingsSectionLabel("Execution Realm")
    SettingsCardContainer {
        SettingsOptionRow(
            title = "Default (${script.injectInto})",
            subtitle = "Follow script header or Default setting",
            selected = cfg.injectIntoOverride.isBlank(),
            onClick = { onUpdate(cfg.copy(injectIntoOverride = "")) },
        )
        UhSettingsDivider()
        SettingsOptionRow(
            title = "Page World",
            subtitle = "Run directly in webpage context with full page globals and GM APIs",
            selected = cfg.injectIntoOverride == "page",
            onClick = { onUpdate(cfg.copy(injectIntoOverride = "page")) },
        )
        UhSettingsDivider()
        SettingsOptionRow(
            title = "Isolated Sandbox",
            subtitle = "Separate sandbox globals from webpage scripts",
            selected = cfg.injectIntoOverride == "content",
            onClick = { onUpdate(cfg.copy(injectIntoOverride = "content")) },
        )
    }

    Spacer(modifier = Modifier.height(14.dp))
    SettingsSectionLabel("Injection Timing")
    SettingsCardContainer {
        listOf(
            "" to ("Default (${script.runAt})" to "Use timing declared in script metadata"),
            "document-start" to ("document-start" to "Run immediately before DOM builds"),
            "document-body" to ("document-body" to "Run as soon as document.body exists"),
            "document-end" to ("document-end" to "Run when DOM is interactive"),
            "document-idle" to ("document-idle" to "Run after page finish loading"),
        ).forEachIndexed { idx, (value, labels) ->
            if (idx > 0) UhSettingsDivider()
            SettingsOptionRow(
                title = labels.first,
                subtitle = labels.second,
                selected = cfg.runAtOverride == value,
                onClick = { onUpdate(cfg.copy(runAtOverride = value)) },
            )
        }
    }

    Spacer(modifier = Modifier.height(14.dp))
    SettingsSectionLabel("Frames & Compatibility")
    SettingsCardContainer {
        SettingsOptionRow(
            title = "Default frame scope",
            subtitle = if (script.noFrames) "Top frame only" else "All frames",
            selected = cfg.frameMode == "default",
            onClick = { onUpdate(cfg.copy(frameMode = "default")) },
        )
        UhSettingsDivider()
        SettingsOptionRow(
            title = "Top frame only",
            subtitle = "Skip embedded iframes",
            selected = cfg.frameMode == "top",
            onClick = { onUpdate(cfg.copy(frameMode = "top")) },
        )
        UhSettingsDivider()
        SettingsOptionRow(
            title = "All frames",
            subtitle = "Inject into top page and matching iframes",
            selected = cfg.frameMode == "all",
            onClick = { onUpdate(cfg.copy(frameMode = "all")) },
        )
        UhSettingsDivider()
        SettingsToggleRow(
            title = "Standard compatibility handler name",
            subtitle = "Reports a standard neutral handler name in GM_info instead of UH Browser",
            checked = cfg.compatHandlerAlias,
            onCheckedChange = { onUpdate(cfg.copy(compatHandlerAlias = it)) },
        )
    }
}

@Composable
internal fun PerScriptEditTextDialog(
    title: String,
    placeholder: String,
    initialValue: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var value by remember(initialValue) { mutableStateOf(initialValue) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, color = MaterialTheme.colorScheme.onSurface) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = value,
                    onValueChange = { value = it },
                    placeholder = { Text(placeholder) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(value) }) {
                Text("Save", color = MaterialTheme.colorScheme.primary)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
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

// --- Section: ScriptErrorViewerDialog ---

@Composable
fun ScriptErrorViewerDialog(
    scriptName: String,
    displayName: String,
    onDismiss: () -> Unit,
) {
    val allLogs by UserscriptLogStore.logsFlow.collectAsState()
    val logs = remember(allLogs, scriptName) {
        allLogs.filter { it.scriptName == scriptName }
    }
    val timeFmt = remember { SimpleDateFormat("HH:mm:ss", Locale.US) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = {
            Column {
                Text(
                    text = displayName.ifBlank { scriptName },
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "Live runtime console & errors",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 12.sp,
                )
            }
        },
        text = {
            if (logs.isEmpty()) {
                Text(
                    text = "No runtime errors or GM_log messages recorded for this script yet.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 13.sp,
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 340.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(logs, key = { it.id }) { entry ->
                        val bg = when (entry.level) {
                            UserscriptLogLevel.ERROR -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.65f)
                            UserscriptLogLevel.WARN -> MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.65f)
                            UserscriptLogLevel.INFO -> MaterialTheme.colorScheme.background.copy(alpha = 0.65f)
                        }
                        val accent = when (entry.level) {
                            UserscriptLogLevel.ERROR -> MaterialTheme.colorScheme.error
                            UserscriptLogLevel.WARN -> MaterialTheme.colorScheme.tertiary
                            UserscriptLogLevel.INFO -> MaterialTheme.colorScheme.primary
                        }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(bg)
                                .padding(10.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = entry.level.name,
                                    color = accent,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                                Text(
                                    text = timeFmt.format(Date(entry.timestampMs)),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontSize = 10.sp,
                                )
                            }
                            Spacer(modifier = Modifier.height(3.dp))
                            Text(
                                text = entry.message,
                                color = MaterialTheme.colorScheme.onSurface,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                            )
                            if (entry.pageUrl.isNotBlank()) {
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = entry.pageUrl,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontSize = 10.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Close", color = MaterialTheme.colorScheme.primary)
            }
        },
        dismissButton = if (logs.isNotEmpty()) {
            {
                TextButton(onClick = { UserscriptLogStore.clearScript(scriptName) }) {
                    Text("Clear", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        } else null,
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

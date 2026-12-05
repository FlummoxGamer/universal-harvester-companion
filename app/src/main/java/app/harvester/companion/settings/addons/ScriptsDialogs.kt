package app.harvester.companion.settings.addons

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.harvester.companion.R
import app.harvester.companion.userscript.UserscriptLogLevel
import app.harvester.companion.userscript.UserscriptLogStore
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
internal fun InstallOptionsDialog(
    onFromUrl: () -> Unit,
    onFromFile: () -> Unit,
    onFromText: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Install userscript", color = MaterialTheme.colorScheme.onSurface) },
        text = {
            Column {
                InstallOptionItem("From URL", R.drawable.fx_ic_link_24, onFromUrl)
                InstallOptionItem("From File", R.drawable.fx_ic_folder_24, onFromFile)
                InstallOptionItem("Write / Paste", R.drawable.fx_ic_edit_24, onFromText)
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(20.dp)
    )
}

@Composable
internal fun InstallFromUrlDialog(
    onInstall: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var url by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Install from URL", color = MaterialTheme.colorScheme.onSurface) },
        text = {
            OutlinedTextField(
                value = url,
                onValueChange = { url = it },
                label = { Text("Userscript URL") },
                placeholder = { Text("https://example.com/script.user.js") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            TextButton(onClick = { onInstall(url.trim()) }) {
                Text("Install", color = MaterialTheme.colorScheme.primary)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(20.dp)
    )
}

@Composable
internal fun InstallFromTextDialog(
    onInstall: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var body by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Paste or write userscript", color = MaterialTheme.colorScheme.onSurface) },
        text = {
            OutlinedTextField(
                value = body,
                onValueChange = { body = it },
                placeholder = {
                    Text("// ==UserScript==\n// @name ...\n// @match ...\n// ==/UserScript==\n\n(your script here)")
                },
                minLines = 8,
                maxLines = 14,
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            TextButton(onClick = { onInstall(body) }) {
                Text("Install", color = MaterialTheme.colorScheme.primary)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(20.dp)
    )
}

@Composable
internal fun ScriptInfoDialog(
    row: ScriptRowUi,
    onClearDisabledHosts: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(row.displayName.ifBlank { row.name }, color = MaterialTheme.colorScheme.onSurface) },
        text = {
            Text(
                text = buildInfoText(row),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 13.sp,
                modifier = Modifier.verticalScroll(rememberScrollState())
            )
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("OK", color = MaterialTheme.colorScheme.primary)
            }
        },
        dismissButton = if (row.disabledHosts.isNotEmpty()) {
            {
                TextButton(onClick = onClearDisabledHosts) {
                    Text("Reset site pauses", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        } else null,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(20.dp)
    )
}

@Composable
internal fun DeleteScriptDialog(
    targetName: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Delete $targetName?", color = MaterialTheme.colorScheme.onSurface) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text("Delete", color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(20.dp)
    )
}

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
        title = {
            Column {
                Text(
                    text = displayName.ifBlank { scriptName },
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "Live runtime console & errors",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 12.sp
                )
            }
        },
        text = {
            if (logs.isEmpty()) {
                Text(
                    text = "No runtime errors or GM_log messages recorded for this script yet.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 13.sp
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 340.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(logs, key = { it.id }) { entry ->
                        val bg = when (entry.level) {
                            UserscriptLogLevel.ERROR -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.65f)
                            UserscriptLogLevel.WARN -> MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.65f)
                            UserscriptLogLevel.INFO -> MaterialTheme.colorScheme.surface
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
                                .padding(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = entry.level.name,
                                    color = accent,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = timeFmt.format(Date(entry.timestampMs)),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontSize = 10.sp
                                )
                            }
                            Spacer(modifier = Modifier.height(3.dp))
                            Text(
                                text = entry.message,
                                color = MaterialTheme.colorScheme.onSurface,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp
                            )
                            if (entry.pageUrl.isNotBlank()) {
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = entry.pageUrl,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontSize = 10.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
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
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(20.dp)
    )
}

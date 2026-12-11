package app.harvester.companion.settings.addons.editor

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import app.harvester.companion.theme.uhIconPainter
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.harvester.companion.userscript.UserscriptLogEntry
import app.harvester.companion.userscript.UserscriptLogLevel
import app.harvester.companion.userscript.UserscriptLogStore
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import app.harvester.companion.theme.UhIconId

@Composable
internal fun UserscriptEditorConsoleDrawer(
    palette: EditorPalette,
    scriptName: String?,
    filter: String,
    onFilterChange: (String) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val allLogs by UserscriptLogStore.logsFlow.collectAsState()

    val filteredLogs = remember(allLogs, scriptName, filter) {
        val scoped = if (scriptName.isNullOrBlank()) allLogs
        else allLogs.filter { it.scriptName == scriptName }
        when (filter) {
            "ERROR" -> scoped.filter { it.level == UserscriptLogLevel.ERROR }
            "WARN" -> scoped.filter { it.level == UserscriptLogLevel.WARN }
            "INFO" -> scoped.filter { it.level == UserscriptLogLevel.INFO }
            else -> scoped
        }
    }

    val timeFormat = remember { SimpleDateFormat("HH:mm:ss", Locale.US) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 120.dp, max = 210.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(palette.hudSurface)
            .border(1.dp, palette.hudBorder, RoundedCornerShape(12.dp))
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Text(
                text = "CONSOLE",
                color = palette.accent,
                fontFamily = FontFamily.Monospace,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Bold,
            )

            listOf("ALL", "ERROR", "WARN", "INFO").forEach { level ->
                val selected = filter == level
                val label = if (level == "ERROR") "ERR" else level
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(
                            if (selected) palette.accent.copy(alpha = 0.18f)
                            else palette.hudElevated,
                        )
                        .clickable { onFilterChange(level) }
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = label,
                        color = if (selected) palette.accent else palette.textMuted,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }

            Box(modifier = Modifier.weight(1f))

            ConsoleMiniAction(
                palette = palette,
                label = "Copy",
                enabled = filteredLogs.isNotEmpty(),
                onClick = {
                    val dump = filteredLogs.joinToString("\n") { entry ->
                        "[${timeFormat.format(Date(entry.timestampMs))}] [${entry.level}] ${entry.message}"
                    }
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    cm?.setPrimaryClip(ClipData.newPlainText("Userscript Console", dump))
                    Toast.makeText(context, "Console copied", Toast.LENGTH_SHORT).show()
                },
            )

            ConsoleMiniAction(
                palette = palette,
                label = "Clear",
                enabled = filteredLogs.isNotEmpty(),
                onClick = {
                    if (scriptName.isNullOrBlank()) UserscriptLogStore.clearAll()
                    else UserscriptLogStore.clearScript(scriptName)
                },
            )

            Box(
                modifier = Modifier
                    .size(22.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(palette.hudElevated)
                    .clickable(onClick = onClose),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = uhIconPainter(UhIconId.UH_IC_CLOSE_24),
                    contentDescription = "Close console",
                    tint = palette.textMuted,
                    modifier = Modifier.size(13.dp),
                )
            }
        }

        if (filteredLogs.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 18.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "No runtime output recorded yet.",
                    color = palette.textMuted,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                items(filteredLogs, key = { it.id }) { entry ->
                    ConsoleLogRow(
                        palette = palette,
                        entry = entry,
                        timeText = timeFormat.format(Date(entry.timestampMs)),
                    )
                }
            }
        }
    }
}

@Composable
private fun ConsoleLogRow(
    palette: EditorPalette,
    entry: UserscriptLogEntry,
    timeText: String,
) {
    val accent = when (entry.level) {
        UserscriptLogLevel.ERROR -> palette.errorColor
        UserscriptLogLevel.WARN -> palette.warnColor
        UserscriptLogLevel.INFO -> palette.accent
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(7.dp))
            .background(palette.canvasBg)
            .border(1.dp, accent.copy(alpha = 0.25f), RoundedCornerShape(7.dp))
            .padding(horizontal = 8.dp, vertical = 5.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = entry.level.name,
                color = accent,
                fontFamily = FontFamily.Monospace,
                fontSize = 9.5.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = timeText,
                color = palette.textMuted,
                fontFamily = FontFamily.Monospace,
                fontSize = 9.5.sp,
            )
            if (entry.pageUrl.isNotBlank()) {
                Text(
                    text = entry.pageUrl,
                    color = palette.textMuted.copy(alpha = 0.8f),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 9.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        Text(
            text = entry.message,
            color = palette.textPrimary,
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
            maxLines = 4,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ConsoleMiniAction(
    palette: EditorPalette,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(palette.hudElevated.copy(alpha = if (enabled) 1f else 0.45f))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        Text(
            text = label,
            color = if (enabled) palette.textPrimary else palette.textMuted.copy(alpha = 0.45f),
            fontFamily = FontFamily.Monospace,
            fontSize = 9.5.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

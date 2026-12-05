package app.harvester.companion.settings.addons

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.harvester.companion.R
import coil.compose.AsyncImage

internal data class ScriptRowUi(
    val name: String,
    val displayName: String,
    val description: String,
    val version: String,
    val author: String,
    val homepage: String,
    val updateUrl: String,
    val downloadUrl: String,
    val runAt: String,
    val patterns: List<String>,
    val grants: List<String>,
    val connects: List<String>,
    val requires: List<String>,
    val usesSystemjs: Boolean,
    val fileSize: Long,
    val enabled: Boolean,
    val iconUrl: String,
    val disabledHosts: Set<String>,
    val errorCount: Int,
) {
    val canUpdate: Boolean get() = updateUrl.isNotBlank() || downloadUrl.isNotBlank()
}

@Composable
internal fun InstallOptionItem(label: String, iconRes: Int, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            painter = painterResource(id = iconRes),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(20.dp)
        )
        Spacer(modifier = Modifier.width(12.dp))
        Text(label, color = MaterialTheme.colorScheme.onSurface, fontSize = 15.sp)
    }
}

@Composable
internal fun ScriptCard(
    row: ScriptRowUi,
    onToggle: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onInfo: () -> Unit,
    onLogs: () -> Unit,
    onUpdate: () -> Unit,
    onOpenHomepage: () -> Unit,
    onDelete: () -> Unit,
) {
    val metaLine = remember(row) {
        buildString {
            if (row.version.isNotBlank()) append("v${row.version}")
            if (row.author.isNotBlank()) {
                if (isNotEmpty()) append(" · ")
                append("by ${row.author}")
            }
            if (isNotEmpty()) append(" · ")
            append(row.runAt)
        }
    }
    val patsLine = remember(row.patterns) {
        if (row.patterns.size <= 2) row.patterns.joinToString(" ")
        else row.patterns.take(2).joinToString(" ") + " +${row.patterns.size - 2}"
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(MaterialTheme.colorScheme.surface)
            .padding(16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (row.iconUrl.isNotBlank()) {
                AsyncImage(
                    model = row.iconUrl,
                    contentDescription = null,
                    error = painterResource(id = R.drawable.fx_ic_scripts_24),
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(8.dp))
                )
            } else {
                Icon(
                    painter = painterResource(id = R.drawable.fx_ic_scripts_24),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(28.dp)
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = row.displayName.ifBlank { row.name },
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = metaLine,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Switch(
                checked = row.enabled,
                onCheckedChange = onToggle,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = MaterialTheme.colorScheme.background,
                    checkedTrackColor = MaterialTheme.colorScheme.primary
                )
            )
        }

        if (row.description.isNotBlank()) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = row.description,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 12.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }

        if (patsLine.isNotBlank()) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = patsLine,
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.85f),
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        if (row.disabledHosts.isNotEmpty()) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Paused on ${row.disabledHosts.size} site(s): ${row.disabledHosts.take(3).joinToString(", ")}",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            // Left: live error indicator / console button
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(
                        if (row.errorCount > 0) MaterialTheme.colorScheme.errorContainer
                        else MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.6f)
                    )
                    .clickable(onClick = onLogs)
                    .padding(horizontal = 10.dp, vertical = 5.dp)
            ) {
                Text(
                    text = if (row.errorCount > 0) "${row.errorCount} error(s)" else "Logs",
                    color = if (row.errorCount > 0) MaterialTheme.colorScheme.onErrorContainer
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                if (row.canUpdate) {
                    IconButton(onClick = onUpdate, modifier = Modifier.size(36.dp)) {
                        Icon(
                            painter = painterResource(id = R.drawable.fx_ic_update_24),
                            contentDescription = "Check for update",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                if (row.homepage.isNotBlank()) {
                    IconButton(onClick = onOpenHomepage, modifier = Modifier.size(36.dp)) {
                        Icon(
                            painter = painterResource(id = R.drawable.fx_ic_link_24),
                            contentDescription = "Homepage",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                IconButton(onClick = onInfo, modifier = Modifier.size(36.dp)) {
                    Icon(
                        painter = painterResource(id = R.drawable.fx_ic_info_24),
                        contentDescription = "Script info",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
                IconButton(onClick = onEdit, modifier = Modifier.size(36.dp)) {
                    Icon(
                        painter = painterResource(id = R.drawable.fx_ic_edit_24),
                        contentDescription = "Edit script",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
                IconButton(onClick = onDelete, modifier = Modifier.size(36.dp)) {
                    Icon(
                        painter = painterResource(id = R.drawable.fx_ic_delete_24),
                        contentDescription = "Delete script",
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}

internal fun buildInfoText(row: ScriptRowUi): String {
    val sb = StringBuilder()
    if (row.version.isNotBlank()) sb.append("Version: ").append(row.version).append("\n")
    if (row.author.isNotBlank()) sb.append("Author: ").append(row.author).append("\n")
    sb.append("Run at: ").append(row.runAt).append("\n")
    sb.append("Size: ").append(formatSize(row.fileSize)).append("\n")
    if (row.updateUrl.isNotBlank()) sb.append("Update URL: ").append(row.updateUrl).append("\n")
    if (row.downloadUrl.isNotBlank()) sb.append("Download URL: ").append(row.downloadUrl).append("\n")
    if (row.patterns.isNotEmpty()) {
        sb.append("\nMatches:\n")
        row.patterns.take(10).forEach { sb.append("  ").append(it).append("\n") }
        if (row.patterns.size > 10) sb.append("  …").append(row.patterns.size - 10).append(" more\n")
    }
    if (row.grants.isNotEmpty()) {
        sb.append("\nGrants:\n")
        row.grants.take(15).forEach { sb.append("  ").append(it).append("\n") }
        if (row.grants.size > 15) sb.append("  …").append(row.grants.size - 15).append(" more\n")
    }
    if (row.connects.isNotEmpty()) {
        sb.append("\nConnect:\n")
        row.connects.take(10).forEach { sb.append("  ").append(it).append("\n") }
    }
    if (row.requires.isNotEmpty()) {
        sb.append("\nRequires: ").append(row.requires.size).append(" external script(s)\n")
    }
    if (row.disabledHosts.isNotEmpty()) {
        sb.append("\nDisabled on sites:\n")
        row.disabledHosts.forEach { sb.append("  ").append(it).append("\n") }
    }
    if (row.description.isNotBlank()) {
        sb.append("\n").append(row.description)
    }
    return sb.toString()
}

internal fun formatSize(b: Long): String = when {
    b < 1024 -> "$b B"
    b < 1024 * 1024 -> "%.1f KB".format(b / 1024.0)
    else -> "%.1f MB".format(b / (1024.0 * 1024.0))
}

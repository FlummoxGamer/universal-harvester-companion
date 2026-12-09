package app.harvester.companion.settings.addons

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
    val supportUrl: String,
    val updateUrl: String,
    val downloadUrl: String,
    val siteSummary: String,
    val fileSize: Long,
    val enabled: Boolean,
    val iconUrl: String,
    val errorCount: Int,
    val topFrameOnly: Boolean = false,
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
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(id = iconRes),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(20.dp),
        )
        Spacer(modifier = Modifier.width(12.dp))
        Text(label, color = MaterialTheme.colorScheme.onSurface, fontSize = 15.sp)
    }
}

@Composable
internal fun ScriptCard(
    row: ScriptRowUi,
    onToggle: (Boolean) -> Unit,
    onSettings: () -> Unit,
    onEdit: () -> Unit,
    onInfo: () -> Unit,
    onLogs: () -> Unit,
    onUpdate: () -> Unit,
    onDelete: () -> Unit,
) {
    val metaLine = remember(row) {
        buildString {
            if (row.version.isNotBlank()) append("v${row.version}")
            if (row.author.isNotBlank()) {
                if (isNotEmpty()) append(" · ")
                append(row.author)
            }
            if (row.siteSummary.isNotBlank()) {
                if (isNotEmpty()) append(" · ")
                append(row.siteSummary)
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(MaterialTheme.colorScheme.surface)
            .border(
                width = 1.dp,
                color = MaterialTheme.colorScheme.outline.copy(alpha = if (row.enabled) 0.16f else 0.08f),
                shape = RoundedCornerShape(18.dp),
            )
            .padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(
                        if (row.enabled) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                        else MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.65f)
                    ),
                contentAlignment = Alignment.Center,
            ) {
                if (row.iconUrl.isNotBlank()) {
                    AsyncImage(
                        model = row.iconUrl,
                        contentDescription = null,
                        error = painterResource(id = R.drawable.uh_ic_scripts_24),
                        modifier = Modifier
                            .size(28.dp)
                            .clip(RoundedCornerShape(7.dp)),
                    )
                } else {
                    Icon(
                        painter = painterResource(id = R.drawable.uh_ic_scripts_24),
                        contentDescription = null,
                        tint = if (row.enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = row.displayName.ifBlank { row.name },
                    color = if (row.enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (metaLine.isNotBlank()) {
                    Text(
                        text = metaLine,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(modifier = Modifier.width(8.dp))
            Switch(
                checked = row.enabled,
                onCheckedChange = onToggle,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = MaterialTheme.colorScheme.background,
                    checkedTrackColor = MaterialTheme.colorScheme.primary,
                ),
            )
        }

        if (row.description.isNotBlank()) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = row.description,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 12.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(
                            if (row.errorCount > 0) MaterialTheme.colorScheme.errorContainer
                            else MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.6f)
                        )
                        .clickable(onClick = onLogs)
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                ) {
                    Text(
                        text = if (row.errorCount > 0) "${row.errorCount} error(s)" else "Logs",
                        color = if (row.errorCount > 0) MaterialTheme.colorScheme.onErrorContainer
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.5f))
                        .padding(horizontal = 7.dp, vertical = 5.dp),
                ) {
                    Text(
                        text = if (row.topFrameOnly) "Top Only" else "All Frames",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                if (row.canUpdate) {
                    IconButton(onClick = onUpdate, modifier = Modifier.size(width = 40.dp, height = 48.dp)) {
                        Icon(
                            painter = painterResource(id = R.drawable.uh_ic_script_update_24),
                            contentDescription = "Check for update",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
                IconButton(onClick = onSettings, modifier = Modifier.size(width = 40.dp, height = 48.dp)) {
                    Icon(
                        painter = painterResource(id = R.drawable.uh_ic_settings_24),
                        contentDescription = "Script settings",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
                IconButton(onClick = onInfo, modifier = Modifier.size(width = 40.dp, height = 48.dp)) {
                    Icon(
                        painter = painterResource(id = R.drawable.uh_ic_info_24),
                        contentDescription = "Script info",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
                IconButton(onClick = onEdit, modifier = Modifier.size(width = 40.dp, height = 48.dp)) {
                    Icon(
                        painter = painterResource(id = R.drawable.uh_ic_edit_24),
                        contentDescription = "Edit script",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
                IconButton(onClick = onDelete, modifier = Modifier.size(width = 40.dp, height = 48.dp)) {
                    Icon(
                        painter = painterResource(id = R.drawable.uh_ic_delete_24),
                        contentDescription = "Delete script",
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

internal fun formatSize(b: Long): String = when {
    b < 1024 -> "$b B"
    b < 1024 * 1024 -> "%.1f KB".format(b / 1024.0)
    else -> "%.1f MB".format(b / (1024.0 * 1024.0))
}

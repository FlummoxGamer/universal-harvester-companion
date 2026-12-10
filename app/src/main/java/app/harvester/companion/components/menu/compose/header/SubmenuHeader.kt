package app.harvester.companion.components.menu.compose.header

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import app.harvester.companion.theme.uhIconPainter
import androidx.compose.ui.unit.dp
import app.harvester.companion.theme.UhIconId

@Composable
internal fun SubmenuHeader(title: String, url: String, onClick: () -> Unit) {
    Row(modifier = Modifier.padding(start = 8.dp, end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onClick) {
            Icon(painter = uhIconPainter(id = UhIconId.IC_BACK), contentDescription = "Back")
        }
        Spacer(modifier = Modifier.width(8.dp))
        Column {
            Text(text = title.ifEmpty { url }, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
            if (title.isNotEmpty()) {
                Text(text = url, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

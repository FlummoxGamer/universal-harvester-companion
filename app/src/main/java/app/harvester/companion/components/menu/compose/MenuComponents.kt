package app.harvester.companion.components.menu.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.painter.Painter
import app.harvester.companion.theme.uhIconPainter
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription as semanticsStateDescription
import androidx.compose.ui.unit.dp
import app.harvester.companion.components.menu.store.IPProtectionMenuState
import app.harvester.companion.theme.UhIconId

// --- Section: IPProtectionMenuItem ---

@Composable
internal fun IPProtectionMenuItem(
    state: IPProtectionMenuState,
    onToggle: () -> Unit,
) {
    MenuItem(
        label = "IP Protection",
        beforeIconPainter = uhIconPainter(UhIconId.IC_GLOBE),
        stateDescription = state.status.name,
        onClick = onToggle,
    )
}

// --- Section: MenuGroup ---

@Composable
internal fun MenuGroup(content: @Composable () -> Unit) {
    Column(
        modifier = Modifier.clip(shape = MaterialTheme.shapes.extraLarge).padding(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        content()
    }
}

// --- Section: MenuItem ---

@Composable
internal fun MenuItem(
    label: String,
    beforeIconPainter: Painter,
    modifier: Modifier = Modifier,
    description: String? = null,
    stateDescription: String = "",
    onClick: (() -> Unit)? = null,
    afterContent: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .semantics {
                if (stateDescription.isNotBlank()) {
                    semanticsStateDescription = stateDescription
                }
            }
            .clickable(enabled = onClick != null) { onClick?.invoke() }
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = beforeIconPainter,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Column(modifier = Modifier.weight(1f).padding(start = 16.dp)) {
            Text(text = label, color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyLarge)
            if (description != null) {
                Text(text = description, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            }
        }
        afterContent?.invoke()
    }
}

// --- Section: MenuScaffold ---

@Composable
internal fun MenuScaffold(
    header: @Composable ColumnScope.() -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        header()
        content()
    }
}

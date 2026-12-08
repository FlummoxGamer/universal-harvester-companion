package app.harvester.companion.settings.addons

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.harvester.companion.UserscriptManager
import app.harvester.companion.settings.components.UhSettingsDivider
import app.harvester.companion.userscript.UserscriptScriptSettings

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

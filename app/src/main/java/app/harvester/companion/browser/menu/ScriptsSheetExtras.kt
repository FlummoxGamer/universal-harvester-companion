package app.harvester.companion.browser.menu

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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import app.harvester.companion.theme.uhIconPainter
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.harvester.companion.GeckoWebExtensionBridge
import app.harvester.companion.MenuCommandStore
import app.harvester.companion.R
import app.harvester.companion.settings.addons.editor.UnifiedUserscriptEditorDialog
import app.harvester.companion.userscript.SensitiveSiteDecision
import app.harvester.companion.theme.UhIconId

// --- Section: ScriptsSheetActions ---

@Composable
fun NewScriptTemplateDialog(
    title: String = "New Userscript",
    onReviewInstall: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    UnifiedUserscriptEditorDialog(
        title = title,
        initialCode = "",
        primaryActionLabel = "Install",
        onPrimaryAction = onReviewInstall,
        onDismiss = onDismiss,
    )
}

@Composable
internal fun ScriptsSheetFooterActions(
    hasDomain: Boolean,
    onApply: () -> Unit,
    onNewScript: () -> Unit,
    onManageAll: () -> Unit,
) {
    Spacer(modifier = Modifier.height(14.dp))
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (hasDomain) {
            Button(
                onClick = onApply,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.weight(1f),
            ) {
                Text("Apply", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        OutlinedButton(
            onClick = onNewScript,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.weight(1f),
        ) {
            Text("New Script", fontSize = 13.sp)
        }
        OutlinedButton(
            onClick = onManageAll,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.weight(1f),
        ) {
            Text("Manage All", fontSize = 13.sp)
        }
    }
    Spacer(modifier = Modifier.height(16.dp))
}

// --- Section: ScriptsSheetSensitiveBanner ---

/**
 * Subtle shield notice displayed inside [ScriptsSheet] when user-added scripts are
 * automatically paused on a sensitive site (or explicitly allowed by the user).
 */
@Composable
internal fun ScriptsSheetSensitiveBanner(
    decision: SensitiveSiteDecision,
    onAllowThisSite: () -> Unit,
    onPauseAgain: () -> Unit,
    onManageRules: () -> Unit,
) {
    if (!decision.isPaused && !decision.isExplicitlyAllowed) return

    val accent = if (decision.isPaused) Color(0xFF22D3EE) else Color(0xFFFBBF24)
    val categoryLabel = decision.category?.title ?: "Sensitive Site"

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(accent.copy(alpha = 0.09f))
            .border(1.dp, accent.copy(alpha = 0.34f), RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                painter = uhIconPainter(id = UhIconId.UH_IC_SHIELD_LOCK_24),
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(18.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (decision.isPaused) "Scripts paused · $categoryLabel"
                    else "Sensitive site exception active",
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = if (decision.isPaused) "User-added scripts are paused on ${decision.host}. Built-in features stay active."
                    else "User-added scripts are currently allowed on ${decision.host}.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 11.sp,
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(9.dp))
                    .background(accent.copy(alpha = 0.18f))
                    .border(1.dp, accent.copy(alpha = 0.48f), RoundedCornerShape(9.dp))
                    .clickable(onClick = if (decision.isPaused) onAllowThisSite else onPauseAgain)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            ) {
                Text(
                    text = if (decision.isPaused) "Allow on this site" else "Re-enable shield",
                    color = accent,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }

            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(9.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.25f), RoundedCornerShape(9.dp))
                    .clickable(onClick = onManageRules)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            ) {
                Text(
                    text = "Manage rules",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
    }
    Spacer(modifier = Modifier.height(12.dp))
}

// --- Section: ScriptCommandsModal ---

/**
 * Compact per-script Commands modal supporting both click-only actions and
 * stateful toggles/switches without bloating the main Userscripts sheet.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScriptCommandsModal(
    scriptName: String,
    displayName: String,
    onDismiss: () -> Unit,
    onCloseParentSheet: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var refreshTick by remember { mutableIntStateOf(0) }

    DisposableEffect(scriptName) {
        val prev = MenuCommandStore.listener
        val update: () -> Unit = {
            refreshTick++
            prev?.invoke()
        }
        MenuCommandStore.listener = update
        onDispose {
            if (MenuCommandStore.listener === update) {
                MenuCommandStore.listener = prev
            }
        }
    }

    val commands = remember(scriptName, refreshTick) {
        MenuCommandStore.forScript(scriptName)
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
                .padding(horizontal = 18.dp, vertical = 4.dp)
                .navigationBarsPadding(),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = displayName.ifBlank { scriptName },
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "${commands.size} script command${if (commands.size == 1) "" else "s"}",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 12.sp,
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            if (commands.isEmpty()) {
                Text(
                    text = "No commands registered on this page.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(vertical = 16.dp),
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(commands, key = { it.id }) { cmd ->
                        val isToggle = cmd.checked != null
                        val trigger: () -> Unit = {
                            GeckoWebExtensionBridge.runMenuCommand(cmd.id)
                            if (!isToggle && cmd.autoClose) {
                                onDismiss()
                                onCloseParentSheet()
                            } else {
                                refreshTick++
                            }
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(MaterialTheme.colorScheme.surface)
                                .clickable(onClick = trigger)
                                .padding(horizontal = 14.dp, vertical = if (isToggle) 8.dp else 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                painter = uhIconPainter(
                                    id = if (isToggle) UhIconId.UH_IC_SCRIPT_COMMANDS_24
                                    else R.drawable.uh_ic_lightning_24
                                ),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = cmd.name,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (cmd.title.isNotBlank() && cmd.title != cmd.name) {
                                    Text(
                                        text = cmd.title,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            if (isToggle) {
                                Spacer(modifier = Modifier.width(8.dp))
                                Switch(
                                    checked = cmd.checked == true,
                                    onCheckedChange = { trigger() },
                                    colors = SwitchDefaults.colors(
                                        checkedThumbColor = MaterialTheme.colorScheme.background,
                                        checkedTrackColor = MaterialTheme.colorScheme.primary,
                                    ),
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

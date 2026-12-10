package app.harvester.companion.browser.menu

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.harvester.companion.GeckoWebExtensionBridge
import app.harvester.companion.UserscriptManager
import app.harvester.companion.userscript.PendingUserscriptInstall
import app.harvester.companion.userscript.UserscriptRiskLevel

// --- Section: UserscriptSourcePreview ---

@Composable
internal fun UserscriptTechnicalAndSourcePreview(
    pending: PendingUserscriptInstall,
    script: UserscriptManager.Script,
    showTechnical: Boolean,
    showSource: Boolean,
    onToggleTechnical: () -> Unit,
    onToggleSource: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            text = if (showTechnical) "Hide technical details" else "Technical details",
            color = MaterialTheme.colorScheme.primary,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier
                .clickable(onClick = onToggleTechnical)
                .padding(vertical = 4.dp),
        )
        Text(
            text = if (showSource) "Hide source" else "View source",
            color = MaterialTheme.colorScheme.primary,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier
                .clickable(onClick = onToggleSource)
                .padding(vertical = 4.dp),
        )
    }

    if (showTechnical) {
        Spacer(modifier = Modifier.height(6.dp))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surface)
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = "Matches: ${script.patterns.take(5).joinToString(", ")}" +
                    if (script.patterns.size > 5) " +${script.patterns.size - 5} more" else "",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
            )
            if (script.grants.isNotEmpty()) {
                Text(
                    text = "APIs: ${script.grants.joinToString(", ")}",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                )
            }
            if (script.connects.isNotEmpty()) {
                Text(
                    text = "Connect: ${script.connects.joinToString(", ")}",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                )
            }
            if (pending.sourceUrl.isNotBlank()) {
                Text(
                    text = "Source: ${pending.sourceUrl}",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 10.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }

    if (showSource) {
        Spacer(modifier = Modifier.height(6.dp))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 200.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surface)
                .verticalScroll(rememberScrollState())
                .padding(10.dp),
        ) {
            Text(
                text = pending.rawCode.take(6000),
                color = MaterialTheme.colorScheme.onSurface,
                fontFamily = FontFamily.Monospace,
                fontSize = 10.sp,
            )
        }
    }
}

// --- Section: UserscriptInstallSheet ---

/**
 * Unified Userscript permission consent & security risk report sheet.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UserscriptInstallSheet(
    pending: PendingUserscriptInstall,
    onInstalled: (() -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var showTechnical by remember { mutableStateOf(false) }
    var showSource by remember { mutableStateOf(false) }
    var riskConfirmed by remember { mutableStateOf(false) }

    val script = pending.parsed
    val existing = pending.existingScript
    val isUpdate = existing != null
    val report = pending.riskReport
    val needsRiskAck = report.requiresWarning

    val riskAccent = when (report.level) {
        UserscriptRiskLevel.HIGH -> MaterialTheme.colorScheme.error
        UserscriptRiskLevel.MEDIUM -> Color(0xFFF59E0B)
        UserscriptRiskLevel.LOW -> Color(0xFF22C55E)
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
        ) {
            UserscriptInstallHeader(script = script, existing = existing)
            Spacer(modifier = Modifier.height(14.dp))
            UserscriptRiskReportCard(report = report, riskAccent = riskAccent, needsRiskAck = needsRiskAck)
            Spacer(modifier = Modifier.height(14.dp))
            UserscriptCapabilitiesCard(report = report)
            Spacer(modifier = Modifier.height(10.dp))

            UserscriptTechnicalAndSourcePreview(
                pending = pending,
                script = script,
                showTechnical = showTechnical,
                showSource = showSource,
                onToggleTechnical = { showTechnical = !showTechnical },
                onToggleSource = { showSource = !showSource },
            )

            if (needsRiskAck) {
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { riskConfirmed = !riskConfirmed }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(
                        checked = riskConfirmed,
                        onCheckedChange = { riskConfirmed = it },
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "I trust this source and understand the warnings above",
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = onDismiss,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Text("Cancel")
                }
                val canProceed = !needsRiskAck || riskConfirmed
                Button(
                    enabled = canProceed,
                    onClick = {
                        val targetName = existing?.name ?: script.displayName.ifBlank { script.name }
                        val ok = UserscriptManager.install(context, targetName, pending.rawCode)
                        if (ok) {
                            GeckoWebExtensionBridge.reloadScriptsOnActiveTab()
                            Toast.makeText(
                                context,
                                if (isUpdate) "Userscript updated" else "Userscript installed",
                                Toast.LENGTH_SHORT,
                            ).show()
                            onInstalled?.invoke()
                        } else {
                            Toast.makeText(context, "Install failed", Toast.LENGTH_SHORT).show()
                        }
                        onDismiss()
                    },
                    colors = if (report.level == UserscriptRiskLevel.HIGH) {
                        ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                    } else {
                        ButtonDefaults.buttonColors()
                    },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Text(
                        text = when {
                            isUpdate && needsRiskAck -> "Confirm Update"
                            isUpdate -> "Allow & Update"
                            needsRiskAck -> "Install Anyway"
                            else -> "Allow & Install"
                        },
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

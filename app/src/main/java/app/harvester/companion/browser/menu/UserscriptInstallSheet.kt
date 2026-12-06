package app.harvester.companion.browser.menu

import android.widget.Toast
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.harvester.companion.GeckoWebExtensionBridge
import app.harvester.companion.R
import app.harvester.companion.UserscriptManager
import app.harvester.companion.userscript.PendingUserscriptInstall
import app.harvester.companion.userscript.UserscriptRiskLevel

/**
 * Unified Userscript permission consent & security risk report sheet.
 * Presents plain-language capabilities for quick approval, highlights any
 * security warnings or update permission escalations with explicit confirmation,
 * and keeps technical details tucked in an expandable section.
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
            // Header
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(id = R.drawable.fx_ic_scripts_24),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp),
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = script.displayName.ifBlank { script.name },
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val metaLine = buildString {
                        if (isUpdate && existing?.version?.isNotBlank() == true) {
                            append("v${existing.version} → v${script.version.ifBlank { "?" }}")
                        } else if (script.version.isNotBlank()) {
                            append("v${script.version}")
                        }
                        if (script.author.isNotBlank()) {
                            if (isNotEmpty()) append(" · ")
                            append(script.author)
                        }
                    }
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
            }

            if (script.description.isNotBlank()) {
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = script.description,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 13.sp,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Security Guard status / risk report
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(riskAccent.copy(alpha = 0.11f))
                    .border(1.dp, riskAccent.copy(alpha = 0.35f), RoundedCornerShape(16.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        painter = painterResource(
                            id = if (needsRiskAck) R.drawable.uh_ic_shield_slash_24
                            else R.drawable.uh_ic_shield_checkmark_24
                        ),
                        contentDescription = null,
                        tint = riskAccent,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = when {
                            report.level == UserscriptRiskLevel.HIGH -> "High security risk detected"
                            needsRiskAck -> "Review security & permission changes"
                            else -> "Security check passed"
                        },
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }

                if (report.findings.isEmpty()) {
                    Text(
                        text = "No suspicious patterns or unexpected permission escalations found.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 12.sp,
                    )
                } else {
                    report.findings.forEach { finding ->
                        val dotColor = when (finding.level) {
                            UserscriptRiskLevel.HIGH -> MaterialTheme.colorScheme.error
                            UserscriptRiskLevel.MEDIUM -> Color(0xFFF59E0B)
                            UserscriptRiskLevel.LOW -> Color(0xFF22C55E)
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Box(
                                modifier = Modifier
                                    .padding(top = 6.dp)
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(dotColor)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Column {
                                Text(
                                    text = finding.title,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    text = finding.detail,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontSize = 11.sp,
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Simple plain-language permissions list
            Text(
                text = "This script asks permission to:",
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(modifier = Modifier.height(8.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                report.capabilityGroups.forEach { cap ->
                    Column {
                        Text(
                            text = cap.title,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        Text(
                            text = cap.summary,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 12.sp,
                        )
                    }
                }
                Text(
                    text = "You can customize permissions anytime in script settings.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                    fontSize = 11.sp,
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Optional expandable technical details + source code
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
                        .clickable { showTechnical = !showTechnical }
                        .padding(vertical = 4.dp),
                )
                Text(
                    text = if (showSource) "Hide source" else "View source",
                    color = MaterialTheme.colorScheme.primary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clickable { showSource = !showSource }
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
